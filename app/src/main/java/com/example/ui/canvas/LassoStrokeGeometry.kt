package com.example.ui.canvas

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import com.example.engine.StrokeRenderer
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure geometry and visible-clipping engine for Cut & Stamp Lasso operations:
 * 1. [transformStroke]: Shared 1:1 between live drag/pinch/rotate preview and committed
 *    model mutation so Roller, Pencil, Smudge, and all other brushes render identically
 *    before and after finger lift with zero visual rebound.
 * 2. [clipStrokesForLassoPolygon]: Clips candidate strokes against chronologically
 *    subsequent [BrushTool.ERASER] paths (hard & soft) and the lasso polygon so erased
 *    segments are discarded and never resurrected when moving or stamping.
 */
object LassoStrokeGeometry {

    private const val RESAMPLE_STEP_PX = 4.0f
    private const val MAX_STEPS_PER_SEGMENT = 128
    private const val MAX_RESAMPLED_POINTS = 2048

    data class LassoClipResult(
        val updatedStrokes: List<CanvasStroke>,
        val selectedIds: Set<String>,
        val didModifyStrokes: Boolean,
        val hitOriginalStrokeIds: Set<String> = selectedIds
    )

    private class EraserGeometry(
        val index: Int,
        val radiusPx: Float,
        val radiusSq: Float,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val xs: FloatArray,
        val ys: FloatArray
    )

    private enum class PointClass {
        ERASED,
        SELECTED,
        REMAINING
    }

    /**
     * Applies an aspect-ratio-preserving 2D similarity transform (translate, scale, rotate)
     * around ([pivotX], [pivotY]) to [stroke]. Rotates stylus tilt orientation as well so
     * tilted Pencil side-shading stays aligned across preview and commit.
     */
    fun transformStroke(
        stroke: CanvasStroke,
        dxNorm: Float,
        dyNorm: Float,
        scaleFactor: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
        aspectRatio: Float = 1f
    ): CanvasStroke {
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
        val safeScale = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
        val safeRot = if (rotationRad.isFinite()) rotationRad else 0f
        val safeDx = if (dxNorm.isFinite()) dxNorm else 0f
        val safeDy = if (dyNorm.isFinite()) dyNorm else 0f
        val safePivotX = if (pivotX.isFinite()) pivotX else 0.5f
        val safePivotY = if (pivotY.isFinite()) pivotY else 0.5f
        val cosA = cos(safeRot)
        val sinA = sin(safeRot)
        val shouldRotateOrientation = abs(safeRot) > 1e-5f

        return stroke.copy(
            baseSize = (stroke.baseSize * safeScale).coerceIn(0.5f, 120f),
            points = stroke.points.map { p ->
                val rx = (p.x - safePivotX) * safeAspect * safeScale
                val ry = (p.y - safePivotY) * safeScale
                val nx = (rx * cosA - ry * sinA) / safeAspect + safePivotX + safeDx
                val ny = rx * sinA + ry * cosA + safePivotY + safeDy
                val nextOrientation = if (shouldRotateOrientation && p.tilt > 0.01f) {
                    StrokeRenderer.wrapAngleRad(p.orientation + safeRot)
                } else {
                    p.orientation
                }
                p.copy(x = nx, y = ny, orientation = nextOrientation)
            }
        )
    }

    /**
     * Clips [strokes] against [lassoPolygon] and all chronologically subsequent
     * [BrushTool.ERASER] strokes so only truly visible segments inside the lasso
     * are selected/lifted while visible segments outside the lasso remain in place
     * and erased segments are discarded.
     */
    fun clipStrokesForLassoPolygon(
        strokes: List<CanvasStroke>,
        lassoPolygon: List<StrokePoint>,
        canvasWidth: Float,
        canvasHeight: Float
    ): LassoClipResult {
        if (strokes.isEmpty() || lassoPolygon.size < 3) {
            return LassoClipResult(strokes, emptySet(), didModifyStrokes = false)
        }
        val wF = if (canvasWidth.isFinite() && canvasWidth > 0f) canvasWidth else 1000f
        val hF = if (canvasHeight.isFinite() && canvasHeight > 0f) canvasHeight else 1000f
        val scale = (wF / 1000f).coerceAtLeast(0.001f)

        // Precompute lasso polygon pixel-space bounding box for fast AABB rejection
        var polyMinX = Float.MAX_VALUE
        var polyMinY = Float.MAX_VALUE
        var polyMaxX = -Float.MAX_VALUE
        var polyMaxY = -Float.MAX_VALUE
        for (pt in lassoPolygon) {
            val px = StrokeRenderer.sanitizeCoord(pt.x) * wF
            val py = StrokeRenderer.sanitizeCoord(pt.y) * hF
            if (px < polyMinX) polyMinX = px
            if (py < polyMinY) polyMinY = py
            if (px > polyMaxX) polyMaxX = px
            if (py > polyMaxY) polyMaxY = py
        }
        if (polyMinX > polyMaxX || polyMinY > polyMaxY) {
            return LassoClipResult(strokes, emptySet(), didModifyStrokes = false)
        }

        // Precompute geometry for all eraser strokes
        val erasers = ArrayList<EraserGeometry>()
        for (idx in strokes.indices) {
            val s = strokes[idx]
            if (s.tool != BrushTool.ERASER.name || s.points.isEmpty()) continue
            val smoothed = StrokeRenderer.smoothPoints(s.points)
            if (smoothed.isEmpty()) continue
            val avgPressure = smoothed.map { StrokeRenderer.sanitizePressure(it.pressure) }
                .average().toFloat().coerceIn(0.25f, 1f)
            val widthPx = StrokeRenderer.computeEraserWidthPx(s.baseSize, scale, avgPressure)
            val radiusPx = widthPx * 0.5f
            val xs = FloatArray(smoothed.size)
            val ys = FloatArray(smoothed.size)
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (k in smoothed.indices) {
                val ex = StrokeRenderer.sanitizeCoord(smoothed[k].x) * wF
                val ey = StrokeRenderer.sanitizeCoord(smoothed[k].y) * hF
                xs[k] = ex
                ys[k] = ey
                if (ex < minX) minX = ex
                if (ey < minY) minY = ey
                if (ex > maxX) maxX = ex
                if (ey > maxY) maxY = ey
            }
            erasers.add(
                EraserGeometry(
                    index = idx,
                    radiusPx = radiusPx,
                    radiusSq = radiusPx * radiusPx,
                    minX = minX - radiusPx,
                    minY = minY - radiusPx,
                    maxX = maxX + radiusPx,
                    maxY = maxY + radiusPx,
                    xs = xs,
                    ys = ys
                )
            )
        }

        val inPlaceResult = ArrayList<CanvasStroke>(strokes.size + 4)
        val liftedSelected = ArrayList<CanvasStroke>()
        val selectedIds = LinkedHashSet<String>()
        val hitOriginalStrokeIds = LinkedHashSet<String>()
        var didModifyStrokes = false

        for (idx in strokes.indices) {
            val stroke = strokes[idx]
            if (stroke.tool == BrushTool.ERASER.name || stroke.tool == BrushTool.CUT_LASSO.name || stroke.points.isEmpty()) {
                inPlaceResult.add(stroke)
                continue
            }

            // Compute stroke pixel-space AABB
            var sMinX = Float.MAX_VALUE
            var sMinY = Float.MAX_VALUE
            var sMaxX = -Float.MAX_VALUE
            var sMaxY = -Float.MAX_VALUE
            for (pt in stroke.points) {
                val px = StrokeRenderer.sanitizeCoord(pt.x) * wF
                val py = StrokeRenderer.sanitizeCoord(pt.y) * hF
                if (px < sMinX) sMinX = px
                if (py < sMinY) sMinY = py
                if (px > sMaxX) sMaxX = px
                if (py > sMaxY) sMaxY = py
            }

            // Fast AABB rejection against lasso polygon
            if (sMaxX < polyMinX || sMinX > polyMaxX || sMaxY < polyMinY || sMinY > polyMaxY) {
                inPlaceResult.add(stroke)
                continue
            }

            // Gather chronologically subsequent erasers whose AABB overlaps this stroke
            val subsequentErasers = if (erasers.isEmpty()) {
                emptyList()
            } else {
                erasers.filter { e ->
                    e.index > idx &&
                        e.maxX >= sMinX && e.minX <= sMaxX &&
                        e.maxY >= sMinY && e.minY <= sMaxY
                }
            }

            // Fast path: no subsequent overlapping erasers AND every point is inside the lasso polygon
            if (subsequentErasers.isEmpty()) {
                var allInside = true
                var anyInside = false
                for (pt in stroke.points) {
                    if (StrokeRenderer.isPointInsidePolygon(pt.x, pt.y, lassoPolygon)) {
                        anyInside = true
                    } else {
                        allInside = false
                    }
                }
                if (allInside && anyInside) {
                    inPlaceResult.add(stroke)
                    selectedIds.add(stroke.id)
                    hitOriginalStrokeIds.add(stroke.id)
                    continue
                }
                // Check if stroke is a single dot outside lasso
                if (stroke.points.size == 1 && !anyInside) {
                    inPlaceResult.add(stroke)
                    continue
                }
            }

            // Special handling for FILL silhouette strokes (closed area; cannot split into open polylines)
            if (stroke.tool == BrushTool.FILL.name) {
                val visiblePts = if (subsequentErasers.isEmpty()) {
                    stroke.points
                } else {
                    stroke.points.filterNot { pt ->
                        isPointErasedByAny(
                            StrokeRenderer.sanitizeCoord(pt.x) * wF,
                            StrokeRenderer.sanitizeCoord(pt.y) * hF,
                            subsequentErasers
                        )
                    }
                }
                val hasVisibleInside = visiblePts.size >= 3 && visiblePts.any { pt ->
                    StrokeRenderer.isPointInsidePolygon(pt.x, pt.y, lassoPolygon)
                }
                if (!hasVisibleInside) {
                    inPlaceResult.add(stroke)
                } else if (visiblePts.size == stroke.points.size && subsequentErasers.isEmpty()) {
                    inPlaceResult.add(stroke)
                    selectedIds.add(stroke.id)
                    hitOriginalStrokeIds.add(stroke.id)
                } else {
                    val clipped = stroke.copy(
                        id = "s_${UUID.randomUUID()}",
                        points = visiblePts
                    )
                    liftedSelected.add(clipped)
                    selectedIds.add(clipped.id)
                    hitOriginalStrokeIds.add(stroke.id)
                    didModifyStrokes = true
                }
                continue
            }

            // Single-point dot stroke
            if (stroke.points.size == 1) {
                val pt = stroke.points[0]
                val px = StrokeRenderer.sanitizeCoord(pt.x) * wF
                val py = StrokeRenderer.sanitizeCoord(pt.y) * hF
                val erased = subsequentErasers.isNotEmpty() && isPointErasedByAny(px, py, subsequentErasers)
                if (!erased && StrokeRenderer.isPointInsidePolygon(pt.x, pt.y, lassoPolygon)) {
                    hitOriginalStrokeIds.add(stroke.id)
                    if (subsequentErasers.isEmpty()) {
                        inPlaceResult.add(stroke)
                        selectedIds.add(stroke.id)
                    } else {
                        val lifted = stroke.copy(id = "s_${UUID.randomUUID()}")
                        liftedSelected.add(lifted)
                        selectedIds.add(lifted.id)
                        didModifyStrokes = true
                    }
                } else {
                    inPlaceResult.add(stroke)
                }
                continue
            }

            // General path stroke: resample densely so long sparse segments clip accurately
            val resampled = resampleStrokePoints(stroke.points, wF, hF)
            val classes = Array(resampled.size) { k ->
                val pt = resampled[k]
                val px = StrokeRenderer.sanitizeCoord(pt.x) * wF
                val py = StrokeRenderer.sanitizeCoord(pt.y) * hF
                when {
                    subsequentErasers.isNotEmpty() && isPointErasedByAny(px, py, subsequentErasers) -> PointClass.ERASED
                    StrokeRenderer.isPointInsidePolygon(pt.x, pt.y, lassoPolygon) -> PointClass.SELECTED
                    else -> PointClass.REMAINING
                }
            }

            var hasSelected = false
            var hasRemaining = false
            var hasErased = false
            for (c in classes) {
                when (c) {
                    PointClass.SELECTED -> hasSelected = true
                    PointClass.REMAINING -> hasRemaining = true
                    PointClass.ERASED -> hasErased = true
                }
            }

            if (!hasSelected) {
                // Either outside the lasso or the portion inside the lasso was completely erased
                inPlaceResult.add(stroke)
                continue
            }

            if (!hasRemaining && !hasErased && subsequentErasers.isEmpty()) {
                // Entire stroke is visible and inside the lasso with no erasers affecting it
                inPlaceResult.add(stroke)
                selectedIds.add(stroke.id)
                hitOriginalStrokeIds.add(stroke.id)
                continue
            }

            val minFragmentPoints = if (stroke.tool == BrushTool.SMUDGE.name) 2 else 1
            val selectedRuns = extractContiguousRuns(resampled, classes, PointClass.SELECTED, minFragmentPoints)
            if (selectedRuns.isEmpty()) {
                inPlaceResult.add(stroke)
                continue
            }
            hitOriginalStrokeIds.add(stroke.id)
            val remainingRuns = extractContiguousRuns(resampled, classes, PointClass.REMAINING, minFragmentPoints)

            // Keep visible segments outside the lasso in place at original z-order
            for (run in remainingRuns) {
                inPlaceResult.add(
                    stroke.copy(
                        id = "s_${UUID.randomUUID()}",
                        points = run
                    )
                )
            }

            // Place selected visible segments; if subsequent erasers existed, lift selected segments
            // above the erasers so moving/stamping over old erased regions never re-erases them.
            val hasSubsequentErasersOnCanvas = erasers.any { it.index > idx }
            for (run in selectedRuns) {
                val frag = stroke.copy(
                    id = "s_${UUID.randomUUID()}",
                    points = run
                )
                if (hasSubsequentErasersOnCanvas) {
                    liftedSelected.add(frag)
                } else {
                    inPlaceResult.add(frag)
                }
                selectedIds.add(frag.id)
            }
            didModifyStrokes = true
        }

        if (!didModifyStrokes) {
            return LassoClipResult(strokes, selectedIds, didModifyStrokes = false, hitOriginalStrokeIds = hitOriginalStrokeIds)
        }

        if (liftedSelected.isNotEmpty()) {
            inPlaceResult.addAll(liftedSelected)
        }
        return LassoClipResult(
            updatedStrokes = inPlaceResult,
            selectedIds = selectedIds,
            didModifyStrokes = true,
            hitOriginalStrokeIds = hitOriginalStrokeIds
        )
    }

    internal fun resampleStrokePoints(
        rawPoints: List<StrokePoint>,
        wF: Float,
        hF: Float
    ): List<StrokePoint> {
        if (rawPoints.size <= 1) return rawPoints
        val segCount = rawPoints.size - 1
        val segLengths = FloatArray(segCount)
        var totalLengthPx = 0f
        var estimatedPoints = 1
        for (i in 0 until segCount) {
            val a = rawPoints[i]
            val b = rawPoints[i + 1]
            val distPx = hypot(
                (StrokeRenderer.sanitizeCoord(b.x) - StrokeRenderer.sanitizeCoord(a.x)) * wF,
                (StrokeRenderer.sanitizeCoord(b.y) - StrokeRenderer.sanitizeCoord(a.y)) * hF
            )
            segLengths[i] = distPx
            totalLengthPx += distPx
            estimatedPoints += if (distPx > RESAMPLE_STEP_PX) {
                ceil((distPx / RESAMPLE_STEP_PX).toDouble()).toInt().coerceIn(1, MAX_STEPS_PER_SEGMENT)
            } else {
                1
            }
        }

        val adaptiveNeeded = estimatedPoints > MAX_RESAMPLED_POINTS
        val effectiveStepPx = if (!adaptiveNeeded) {
            RESAMPLE_STEP_PX
        } else if (rawPoints.size < MAX_RESAMPLED_POINTS) {
            val interpolationBudget = (MAX_RESAMPLED_POINTS - rawPoints.size).coerceAtLeast(1)
            max(RESAMPLE_STEP_PX, totalLengthPx / interpolationBudget.toFloat())
        } else {
            Float.POSITIVE_INFINITY
        }

        val initialCapacity = min(estimatedPoints, MAX_RESAMPLED_POINTS).coerceAtLeast(rawPoints.size)
        val out = ArrayList<StrokePoint>(initialCapacity)
        out.add(rawPoints[0])
        for (i in 0 until segCount) {
            val a = rawPoints[i]
            val b = rawPoints[i + 1]
            val distPx = segLengths[i]
            val steps = if (distPx > effectiveStepPx) {
                ceil((distPx / effectiveStepPx).toDouble()).toInt().coerceIn(1, MAX_STEPS_PER_SEGMENT)
            } else {
                1
            }
            val remainingSegmentsAfter = (segCount - 1) - i
            val availableSteps = (MAX_RESAMPLED_POINTS - out.size - remainingSegmentsAfter).coerceAtLeast(1)
            val actualSteps = min(steps, availableSteps).coerceAtLeast(1)
            for (s in 1..actualSteps) {
                val t = s.toFloat() / actualSteps
                if (s == actualSteps) {
                    out.add(b)
                } else {
                    out.add(
                        StrokePoint(
                            x = a.x + (b.x - a.x) * t,
                            y = a.y + (b.y - a.y) * t,
                            pressure = a.pressure + (b.pressure - a.pressure) * t,
                            tilt = a.tilt + (b.tilt - a.tilt) * t,
                            orientation = a.orientation + (b.orientation - a.orientation) * t,
                            timestamp = a.timestamp + ((b.timestamp - a.timestamp) * t).toLong()
                        )
                    )
                }
            }
        }
        return out
    }

    private fun extractContiguousRuns(
        points: List<StrokePoint>,
        classes: Array<PointClass>,
        target: PointClass,
        minPoints: Int
    ): List<List<StrokePoint>> {
        val runs = ArrayList<List<StrokePoint>>()
        var current: ArrayList<StrokePoint>? = null
        for (i in points.indices) {
            if (classes[i] == target) {
                if (current == null) current = ArrayList()
                current.add(points[i])
            } else if (current != null) {
                if (current.size >= minPoints) {
                    runs.add(current)
                }
                current = null
            }
        }
        if (current != null && current.size >= minPoints) {
            runs.add(current)
        }
        return runs
    }

    private fun isPointErasedByAny(
        px: Float,
        py: Float,
        erasers: List<EraserGeometry>
    ): Boolean {
        for (i in erasers.indices) {
            val e = erasers[i]
            if (px < e.minX || px > e.maxX || py < e.minY || py > e.maxY) continue
            val n = e.xs.size
            if (n == 1) {
                val dx = px - e.xs[0]
                val dy = py - e.ys[0]
                if (dx * dx + dy * dy <= e.radiusSq) return true
            } else {
                for (k in 0 until n - 1) {
                    if (pointToSegmentDistSq(px, py, e.xs[k], e.ys[k], e.xs[k + 1], e.ys[k + 1]) <= e.radiusSq) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun pointToSegmentDistSq(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val abLenSq = abx * abx + aby * aby
        if (abLenSq <= 1e-6f) {
            val dx = px - ax
            val dy = py - ay
            return dx * dx + dy * dy
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0f, 1f)
        val cx = ax + abx * t
        val cy = ay + aby * t
        val dx = px - cx
        val dy = py - cy
        return dx * dx + dy * dy
    }
}
