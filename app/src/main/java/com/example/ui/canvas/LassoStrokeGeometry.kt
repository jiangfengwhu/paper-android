package com.example.ui.canvas

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NormalizedPoint
import com.example.data.model.StrokePoint
import com.example.engine.CollagePhotoRenderer
import com.example.engine.StrokeRenderer
import java.util.UUID
import kotlin.math.PI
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
    internal const val MIN_PHOTO_CROP_AREA_FRACTION = 0.015f
    internal const val MIN_PHOTO_CROP_AREA_PX2 = 400f
    private const val FULL_PHOTO_ENCLOSURE_RATIO = 0.92f
    private const val MAX_CROP_POLYGON_VERTICES = 128
    private const val MAX_OUTLINE_POLYGON_VERTICES = 160

    data class LassoClipResult(
        val updatedStrokes: List<CanvasStroke>,
        val selectedIds: Set<String>,
        val didModifyStrokes: Boolean,
        val hitOriginalStrokeIds: Set<String> = selectedIds
    )

    data class LassoPhotoClipResult(
        val updatedPhotos: List<CollagePhotoItem>,
        val selectedPhotoIds: Set<String>,
        val didModifyPhotos: Boolean,
        val hitOriginalPhotoIds: Set<String> = selectedPhotoIds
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

    /**
     * Converts a canvas normalized coordinate ([nx], [ny]) into [photo]'s local normalized
     * coordinate space where `(0, 0)` is top-left and `(1, 1)` is bottom-right of `innerRect`.
     */
    fun canvasNormToPhotoLocal(
        nx: Float,
        ny: Float,
        photo: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): NormalizedPoint {
        val wF = if (canvasWidth.isFinite() && canvasWidth > 0f) canvasWidth else 1000f
        val hF = if (canvasHeight.isFinite() && canvasHeight > 0f) canvasHeight else 1000f
        val photoW = (photo.widthNorm * wF).coerceAtLeast(1e-3f)
        val photoH = (photoW / CollagePhotoRenderer.sanitizeAspectRatio(photo.aspectRatio)).coerceAtLeast(1e-3f)
        val cx = photo.centerX * wF
        val cy = photo.centerY * hF
        val px = StrokeRenderer.sanitizeCoord(nx) * wF
        val py = StrokeRenderer.sanitizeCoord(ny) * hF
        val dx = px - cx
        val dy = py - cy
        val rad = Math.toRadians(photo.rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val lx = dx * cosR + dy * sinR
        val ly = -dx * sinR + dy * cosR
        return NormalizedPoint(
            x = (lx / photoW) + 0.5f,
            y = (ly / photoH) + 0.5f
        )
    }

    /**
     * Converts a photo-local normalized coordinate ([u], [v]) back into canvas normalized coordinates.
     */
    fun photoLocalToCanvasNorm(
        u: Float,
        v: Float,
        photo: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): NormalizedPoint {
        val wF = if (canvasWidth.isFinite() && canvasWidth > 0f) canvasWidth else 1000f
        val hF = if (canvasHeight.isFinite() && canvasHeight > 0f) canvasHeight else 1000f
        val photoW = (photo.widthNorm * wF).coerceAtLeast(1e-3f)
        val photoH = (photoW / CollagePhotoRenderer.sanitizeAspectRatio(photo.aspectRatio)).coerceAtLeast(1e-3f)
        val cx = photo.centerX * wF
        val cy = photo.centerY * hF
        val lx = (u - 0.5f) * photoW
        val ly = (v - 0.5f) * photoH
        val rad = Math.toRadians(photo.rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val px = cx + lx * cosR - ly * sinR
        val py = cy + lx * sinR + ly * cosR
        return NormalizedPoint(
            x = px / wF,
            y = py / hF
        )
    }

    /**
     * Applies the same aspect-ratio-preserving 2D similarity transform as [transformStroke]
     * to a [CollagePhotoItem] so ink strokes and collage photos stay locked together during
     * live drag/pinch/rotate and after commit.
     */
    fun transformPhoto(
        photo: CollagePhotoItem,
        dxNorm: Float,
        dyNorm: Float,
        scaleFactor: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
        aspectRatio: Float = 1f
    ): CollagePhotoItem {
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
        val safeScale = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
        val safeRot = if (rotationRad.isFinite()) rotationRad else 0f
        val safeDx = if (dxNorm.isFinite()) dxNorm else 0f
        val safeDy = if (dyNorm.isFinite()) dyNorm else 0f
        val safePivotX = if (pivotX.isFinite()) pivotX else 0.5f
        val safePivotY = if (pivotY.isFinite()) pivotY else 0.5f
        val cosA = cos(safeRot)
        val sinA = sin(safeRot)

        val rx = (photo.centerX - safePivotX) * safeAspect * safeScale
        val ry = (photo.centerY - safePivotY) * safeScale
        val nextCx = (rx * cosA - ry * sinA) / safeAspect + safePivotX + safeDx
        val nextCy = rx * sinA + ry * cosA + safePivotY + safeDy
        val nextWidthNorm = (photo.widthNorm * safeScale).coerceIn(
            CollagePhotoRenderer.MIN_FIT_WIDTH_NORM,
            CollagePhotoRenderer.MAX_PHOTO_WIDTH_NORM
        )
        val deltaDeg = Math.toDegrees(safeRot.toDouble()).toFloat()
        return photo.copy(
            centerX = nextCx,
            centerY = nextCy,
            widthNorm = nextWidthNorm,
            rotationDeg = photo.rotationDeg + deltaDeg
        )
    }

    /**
     * Transforms a closed lasso outline polygon in normalized canvas coordinates using the
     * exact same 2D similarity transform as [transformStroke] and [transformPhoto].
     */
    fun transformPolygon(
        polygon: List<NormalizedPoint>,
        dxNorm: Float,
        dyNorm: Float,
        scaleFactor: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
        aspectRatio: Float = 1f
    ): List<NormalizedPoint> {
        if (polygon.isEmpty()) return emptyList()
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
        val safeScale = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
        val safeRot = if (rotationRad.isFinite()) rotationRad else 0f
        val safeDx = if (dxNorm.isFinite()) dxNorm else 0f
        val safeDy = if (dyNorm.isFinite()) dyNorm else 0f
        val safePivotX = if (pivotX.isFinite()) pivotX else 0.5f
        val safePivotY = if (pivotY.isFinite()) pivotY else 0.5f
        val cosA = cos(safeRot)
        val sinA = sin(safeRot)

        return polygon.map { pt ->
            val rx = (pt.x - safePivotX) * safeAspect * safeScale
            val ry = (pt.y - safePivotY) * safeScale
            NormalizedPoint(
                x = (rx * cosA - ry * sinA) / safeAspect + safePivotX + safeDx,
                y = rx * sinA + ry * cosA + safePivotY + safeDy
            )
        }
    }

    /**
     * Normalizes and simplifies a raw hand-drawn lasso stroke into a compact closed polygon
     * in normalized canvas coordinates suitable for real-time lifted paper cutout rendering.
     */
    fun normalizeLassoOutlinePolygon(rawPoints: List<StrokePoint>): List<NormalizedPoint> {
        if (rawPoints.size < 3) return emptyList()
        val raw = ArrayList<NormalizedPoint>(rawPoints.size)
        for (pt in rawPoints) {
            val sx = StrokeRenderer.sanitizeCoord(pt.x)
            val sy = StrokeRenderer.sanitizeCoord(pt.y)
            if (raw.isEmpty() || hypot(sx - raw.last().x, sy - raw.last().y) > 0.0015f) {
                raw.add(NormalizedPoint(sx, sy))
            }
        }
        if (raw.size >= 2 && hypot(raw.first().x - raw.last().x, raw.first().y - raw.last().y) <= 0.002f) {
            raw.removeAt(raw.lastIndex)
        }
        if (raw.size < 3) return emptyList()
        return simplifyClosedPolygon(raw, epsilon = 0.0025f, maxVertices = MAX_OUTLINE_POLYGON_VERTICES)
    }

    /**
     * Hit-tests and freehand-clips [photos] against [lassoPolygon].
     * Photos whose intersection with [lassoPolygon] meets the minimum effective area threshold
     * are either selected as-is (if the lasso encloses nearly the entire existing photo shape)
     * or cropped to [CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON] with normalized local
     * vertices in `cropPolygon`.
     */
    fun clipPhotosForLassoPolygon(
        photos: List<CollagePhotoItem>,
        lassoPolygon: List<StrokePoint>,
        canvasWidth: Float,
        canvasHeight: Float
    ): LassoPhotoClipResult {
        if (photos.isEmpty() || lassoPolygon.size < 3) {
            return LassoPhotoClipResult(photos, emptySet(), didModifyPhotos = false)
        }
        val wF = if (canvasWidth.isFinite() && canvasWidth > 0f) canvasWidth else 1000f
        val hF = if (canvasHeight.isFinite() && canvasHeight > 0f) canvasHeight else 1000f

        val outlineCanvas = normalizeLassoOutlinePolygon(lassoPolygon)
        if (outlineCanvas.size < 3) {
            return LassoPhotoClipResult(photos, emptySet(), didModifyPhotos = false)
        }

        val updatedPhotos = ArrayList<CollagePhotoItem>(photos.size)
        val selectedPhotoIds = LinkedHashSet<String>()
        val hitOriginalPhotoIds = LinkedHashSet<String>()
        var didModifyPhotos = false

        for (photo in photos) {
            val photoW = photo.widthNorm * wF
            val photoH = photoW / CollagePhotoRenderer.sanitizeAspectRatio(photo.aspectRatio)
            if (!photoW.isFinite() || !photoH.isFinite() || photoW <= 1f || photoH <= 1f) {
                updatedPhotos.add(photo)
                continue
            }

            // Map lasso vertices into photo-local [0..1]x[0..1] space
            val lassoLocal = outlineCanvas.map { pt ->
                canvasNormToPhotoLocal(pt.x, pt.y, photo, wF, hF)
            }

            // Fast AABB rejection against [0, 1] x [0, 1]
            var minU = Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (p in lassoLocal) {
                if (p.x < minU) minU = p.x
                if (p.y < minV) minV = p.y
                if (p.x > maxU) maxU = p.x
                if (p.y > maxV) maxV = p.y
            }
            if (maxU <= 0f || minU >= 1f || maxV <= 0f || minV >= 1f) {
                updatedPhotos.add(photo)
                continue
            }

            val existingPoly = buildExistingPhotoLocalPolygon(photo)
            val existingArea = computePolygonArea(existingPoly).coerceAtLeast(1e-5f)

            // Check if the lasso completely encloses the existing photo shape -> select without re-cropping
            val allExistingInsideLasso = existingPoly.all { pt ->
                isPointInsideNormalizedPolygon(pt.x, pt.y, lassoLocal)
            }
            if (allExistingInsideLasso) {
                updatedPhotos.add(photo)
                selectedPhotoIds.add(photo.id)
                hitOriginalPhotoIds.add(photo.id)
                continue
            }

            val clippedRaw = when {
                CollagePhotoRenderer.hasValidFreehandPolygon(photo) -> {
                    val clippedToRect = clipPolygonToUnitSquare(lassoLocal)
                    if (isConvexPolygon(existingPoly)) {
                        clipPolygonAgainstConvex(clippedToRect, existingPoly)
                    } else if (clippedToRect.size >= 3 &&
                        clippedToRect.all { pt -> isPointInsideNormalizedPolygon(pt.x, pt.y, existingPoly) }
                    ) {
                        clippedToRect
                    } else {
                        // General concave-concave overlap: intersect with existing polygon's AABB & validate overlap
                        val existingBounds = computeNormalizedBounds(existingPoly)
                        val clippedToBounds = clipPolygonToRect(
                            clippedToRect,
                            existingBounds[0],
                            existingBounds[1],
                            existingBounds[2],
                            existingBounds[3]
                        )
                        val hasOverlap = clippedToBounds.any { pt ->
                            isPointInsideNormalizedPolygon(pt.x, pt.y, existingPoly)
                        } || existingPoly.any { pt ->
                            isPointInsideNormalizedPolygon(pt.x, pt.y, lassoLocal)
                        }
                        if (hasOverlap) clippedToBounds else emptyList()
                    }
                }
                photo.cropShape == CollagePhotoRenderer.CROP_SHAPE_FREEHAND_OVAL -> {
                    clipPolygonAgainstConvex(clipPolygonToUnitSquare(lassoLocal), existingPoly)
                }
                else -> {
                    clipPolygonToUnitSquare(lassoLocal)
                }
            }

            val clipped = simplifyClosedPolygon(
                clippedRaw.map { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) },
                epsilon = 0.003f,
                maxVertices = MAX_CROP_POLYGON_VERTICES
            )
            if (clipped.size < 3) {
                updatedPhotos.add(photo)
                continue
            }

            val clippedAreaLocal = computePolygonArea(clipped)
            val clippedAreaPx2 = clippedAreaLocal * photoW * photoH
            if (clippedAreaLocal < MIN_PHOTO_CROP_AREA_FRACTION || clippedAreaPx2 < MIN_PHOTO_CROP_AREA_PX2) {
                updatedPhotos.add(photo)
                continue
            }

            val areaRatio = clippedAreaLocal / existingArea
            if (areaRatio >= FULL_PHOTO_ENCLOSURE_RATIO) {
                // Covers almost the entire photo: select in-place preserving existing cropShape
                updatedPhotos.add(photo)
                selectedPhotoIds.add(photo.id)
                hitOriginalPhotoIds.add(photo.id)
            } else {
                val cropped = photo.copy(
                    cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
                    cropPolygon = clipped,
                    preservePolygonInactive = false
                )
                updatedPhotos.add(cropped)
                selectedPhotoIds.add(cropped.id)
                hitOriginalPhotoIds.add(photo.id)
                didModifyPhotos = true
            }
        }

        if (!didModifyPhotos) {
            return LassoPhotoClipResult(
                updatedPhotos = photos,
                selectedPhotoIds = selectedPhotoIds,
                didModifyPhotos = false,
                hitOriginalPhotoIds = hitOriginalPhotoIds
            )
        }
        return LassoPhotoClipResult(
            updatedPhotos = updatedPhotos,
            selectedPhotoIds = selectedPhotoIds,
            didModifyPhotos = true,
            hitOriginalPhotoIds = hitOriginalPhotoIds
        )
    }

    /**
     * Computes the unsigned area of a simple polygon using the Shoelace formula.
     */
    fun computePolygonArea(points: List<NormalizedPoint>): Float {
        val n = points.size
        if (n < 3) return 0f
        var sum = 0.0
        for (i in 0 until n) {
            val a = points[i]
            val b = points[(i + 1) % n]
            sum += a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble()
        }
        return abs(sum * 0.5).toFloat()
    }

    /**
     * Standard even-odd ray-casting point-in-polygon check for [NormalizedPoint] polygons.
     */
    fun isPointInsideNormalizedPolygon(
        px: Float,
        py: Float,
        polygon: List<NormalizedPoint>
    ): Boolean {
        val n = polygon.size
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val xi = polygon[i].x
            val yi = polygon[i].y
            val xj = polygon[j].x
            val yj = polygon[j].y
            val intersects = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).takeIf { abs(it) > 1e-7f } ?: 1e-7f) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private fun buildExistingPhotoLocalPolygon(photo: CollagePhotoItem): List<NormalizedPoint> {
        if (CollagePhotoRenderer.hasValidFreehandPolygon(photo)) {
            return photo.cropPolygon!!.mapNotNull { pt ->
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    NormalizedPoint(pt.x.coerceIn(0f, 1f), pt.y.coerceIn(0f, 1f))
                } else null
            }
        }
        if (photo.cropShape == CollagePhotoRenderer.CROP_SHAPE_FREEHAND_OVAL) {
            val segments = 32
            return List(segments) { idx ->
                val theta = (2.0 * PI * idx) / segments
                NormalizedPoint(
                    x = (0.5 + 0.5 * cos(theta)).toFloat(),
                    y = (0.5 + 0.5 * sin(theta)).toFloat()
                )
            }
        }
        return UNIT_SQUARE_CCW
    }

    private val UNIT_SQUARE_CCW = listOf(
        NormalizedPoint(0f, 0f),
        NormalizedPoint(1f, 0f),
        NormalizedPoint(1f, 1f),
        NormalizedPoint(0f, 1f)
    )

    private fun clipPolygonToUnitSquare(subject: List<NormalizedPoint>): List<NormalizedPoint> =
        clipPolygonToRect(subject, 0f, 0f, 1f, 1f)

    private fun clipPolygonToRect(
        subject: List<NormalizedPoint>,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float
    ): List<NormalizedPoint> {
        if (subject.size < 3) return emptyList()
        val rect = listOf(
            NormalizedPoint(minX, minY),
            NormalizedPoint(maxX, minY),
            NormalizedPoint(maxX, maxY),
            NormalizedPoint(minX, maxY)
        )
        return clipPolygonAgainstConvex(subject, rect)
    }

    /**
     * Sutherland-Hodgman clipping of an arbitrary (convex or concave) [subject] polygon against
     * a convex [clipPolygon].
     */
    internal fun clipPolygonAgainstConvex(
        subject: List<NormalizedPoint>,
        clipPolygon: List<NormalizedPoint>
    ): List<NormalizedPoint> {
        if (subject.size < 3 || clipPolygon.size < 3) return emptyList()
        // Determine clip winding orientation (signed area > 0 means CCW in standard math coords)
        var signedArea2 = 0.0
        for (i in clipPolygon.indices) {
            val a = clipPolygon[i]
            val b = clipPolygon[(i + 1) % clipPolygon.size]
            signedArea2 += a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble()
        }
        if (abs(signedArea2) < 1e-9) return emptyList()
        val windingSign = if (signedArea2 > 0.0) 1.0 else -1.0

        var output = subject
        for (i in clipPolygon.indices) {
            if (output.isEmpty()) return emptyList()
            val edgeStart = clipPolygon[i]
            val edgeEnd = clipPolygon[(i + 1) % clipPolygon.size]
            val input = output
            val next = ArrayList<NormalizedPoint>(input.size + 2)
            var s = input.last()
            var sInside = isInsideClipEdge(s, edgeStart, edgeEnd, windingSign)
            for (e in input) {
                val eInside = isInsideClipEdge(e, edgeStart, edgeEnd, windingSign)
                if (eInside) {
                    if (!sInside) {
                        intersectSegmentWithLine(s, e, edgeStart, edgeEnd)?.let { next.add(it) }
                    }
                    next.add(e)
                } else if (sInside) {
                    intersectSegmentWithLine(s, e, edgeStart, edgeEnd)?.let { next.add(it) }
                }
                s = e
                sInside = eInside
            }
            output = next
        }
        return output
    }

    private fun isInsideClipEdge(
        pt: NormalizedPoint,
        edgeStart: NormalizedPoint,
        edgeEnd: NormalizedPoint,
        windingSign: Double
    ): Boolean {
        val cross = (edgeEnd.x - edgeStart.x).toDouble() * (pt.y - edgeStart.y).toDouble() -
            (edgeEnd.y - edgeStart.y).toDouble() * (pt.x - edgeStart.x).toDouble()
        return cross * windingSign >= -1e-7
    }

    private fun intersectSegmentWithLine(
        s: NormalizedPoint,
        e: NormalizedPoint,
        a: NormalizedPoint,
        b: NormalizedPoint
    ): NormalizedPoint? {
        val dx1 = (e.x - s.x).toDouble()
        val dy1 = (e.y - s.y).toDouble()
        val dx2 = (b.x - a.x).toDouble()
        val dy2 = (b.y - a.y).toDouble()
        val denom = dx1 * dy2 - dy1 * dx2
        if (abs(denom) < 1e-10) return null
        val t = (((a.x - s.x).toDouble() * dy2 - (a.y - s.y).toDouble() * dx2) / denom).coerceIn(0.0, 1.0)
        return NormalizedPoint(
            x = (s.x + dx1 * t).toFloat(),
            y = (s.y + dy1 * t).toFloat()
        )
    }

    private fun isConvexPolygon(points: List<NormalizedPoint>): Boolean {
        val n = points.size
        if (n < 3) return false
        var sign = 0
        for (i in 0 until n) {
            val a = points[i]
            val b = points[(i + 1) % n]
            val c = points[(i + 2) % n]
            val cross = (b.x - a.x).toDouble() * (c.y - b.y).toDouble() -
                (b.y - a.y).toDouble() * (c.x - b.x).toDouble()
            if (abs(cross) > 1e-7) {
                val curSign = if (cross > 0.0) 1 else -1
                if (sign == 0) {
                    sign = curSign
                } else if (sign != curSign) {
                    return false
                }
            }
        }
        return sign != 0
    }

    private fun computeNormalizedBounds(points: List<NormalizedPoint>): FloatArray {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (pt in points) {
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
        }
        return floatArrayOf(minX, minY, maxX, maxY)
    }

    private fun simplifyClosedPolygon(
        points: List<NormalizedPoint>,
        epsilon: Float,
        maxVertices: Int
    ): List<NormalizedPoint> {
        if (points.size <= 3) return points
        // Remove consecutive near-duplicate vertices first
        val deduped = ArrayList<NormalizedPoint>(points.size)
        for (pt in points) {
            if (deduped.isEmpty() || hypot(pt.x - deduped.last().x, pt.y - deduped.last().y) > 1e-4f) {
                deduped.add(pt)
            }
        }
        if (deduped.size >= 2 && hypot(deduped.first().x - deduped.last().x, deduped.first().y - deduped.last().y) <= 1e-4f) {
            deduped.removeAt(deduped.lastIndex)
        }
        if (deduped.size <= 3) return deduped

        // Douglas-Peucker simplification along the closed loop
        var simplified = rdpSimplify(deduped, epsilon)
        if (simplified.size > maxVertices) {
            val step = simplified.size.toFloat() / maxVertices.toFloat()
            simplified = List(maxVertices) { i ->
                simplified[(i * step).toInt().coerceIn(0, simplified.lastIndex)]
            }
        }
        return simplified
    }

    private fun rdpSimplify(points: List<NormalizedPoint>, epsilon: Float): List<NormalizedPoint> {
        if (points.size <= 3) return points
        var maxDist = 0f
        var index = 0
        val first = points.first()
        val last = points.last()
        for (i in 1 until points.lastIndex) {
            val d = kotlin.math.sqrt(
                pointToSegmentDistSq(points[i].x, points[i].y, first.x, first.y, last.x, last.y)
            )
            if (d > maxDist) {
                maxDist = d
                index = i
            }
        }
        return if (maxDist > epsilon) {
            val left = rdpSimplify(points.subList(0, index + 1), epsilon)
            val right = rdpSimplify(points.subList(index, points.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(first, last)
        }
    }
}
