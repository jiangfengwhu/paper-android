package com.example.ui.canvas

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NormalizedPoint
import com.example.data.model.NoteBlockStyle
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperNoteLayoutSpec
import com.example.data.model.StrokePoint
import com.example.engine.CollagePhotoRenderer
import com.example.engine.StrokeRenderer
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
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
    internal const val MAX_CUTOUT_HOLE_VERTICES = 64
    internal const val MAX_CUTOUT_HOLES_PER_PHOTO = 24
    private const val MAX_OUTLINE_POLYGON_VERTICES = 160
    private const val MAX_FILL_CLIP_VERTICES = 192
    private const val MAX_FILL_INPUT_VERTICES = 96
    private const val MAX_LASSO_BOOL_VERTICES = 72
    private const val MIN_FILL_AREA_PX2 = 16.0
    private const val FILL_FULL_ENCLOSURE_RATIO = 0.992
    private const val ERASER_CAPSULE_ARC_STEPS = 4
    private const val POLY_EPS = 1e-4
    private const val POLY_QUANT_SCALE = 100.0
    private const val MAX_BOOLEAN_PIECES_BEFORE_STITCH = 240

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
        val radiiPx: FloatArray,
        val maxRadiusPx: Float,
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

        // Precompute per-segment dynamic-width geometry separately for ink erasers and spotlight mask restorers
        val inkErasers = ArrayList<EraserGeometry>()
        val spotlightErasers = ArrayList<EraserGeometry>()
        for (idx in strokes.indices) {
            val s = strokes[idx]
            val isInkEraser = s.tool == BrushTool.ERASER.name
            val isSpotlightRestorer = s.tool == BrushTool.SPOTLIGHT.name && s.spotlightEraseMask
            if ((!isInkEraser && !isSpotlightRestorer) || s.points.isEmpty()) continue
            val smoothed = StrokeRenderer.smoothPoints(s.points)
            if (smoothed.isEmpty()) continue
            val radiiPx = StrokeRenderer.computeEraserPointRadiiPx(
                smoothedPoints = smoothed,
                baseSize = s.baseSize,
                scale = scale,
                width = wF,
                height = hF
            )
            val xs = FloatArray(smoothed.size)
            val ys = FloatArray(smoothed.size)
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxRadiusPx = 0f
            for (k in smoothed.indices) {
                val ex = StrokeRenderer.sanitizeCoord(smoothed[k].x) * wF
                val ey = StrokeRenderer.sanitizeCoord(smoothed[k].y) * hF
                val rk = radiiPx[k]
                xs[k] = ex
                ys[k] = ey
                if (ex - rk < minX) minX = ex - rk
                if (ey - rk < minY) minY = ey - rk
                if (ex + rk > maxX) maxX = ex + rk
                if (ey + rk > maxY) maxY = ey + rk
                if (rk > maxRadiusPx) maxRadiusPx = rk
            }
            val geom = EraserGeometry(
                index = idx,
                radiiPx = radiiPx,
                maxRadiusPx = maxRadiusPx,
                minX = minX,
                minY = minY,
                maxX = maxX,
                maxY = maxY,
                xs = xs,
                ys = ys
            )
            if (isSpotlightRestorer) {
                spotlightErasers.add(geom)
            } else {
                inkErasers.add(geom)
            }
        }

        val inPlaceResult = ArrayList<CanvasStroke>(strokes.size + 4)
        val liftedSelected = ArrayList<CanvasStroke>()
        val selectedIds = LinkedHashSet<String>()
        val hitOriginalStrokeIds = LinkedHashSet<String>()
        var didModifyStrokes = false

        for (idx in strokes.indices) {
            val stroke = strokes[idx]
            if (
                stroke.tool == BrushTool.ERASER.name ||
                stroke.tool == BrushTool.CUT_LASSO.name ||
                stroke.spotlightEraseMask ||
                stroke.points.isEmpty()
            ) {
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

            val relevantErasers = if (stroke.tool == BrushTool.SPOTLIGHT.name) spotlightErasers else inkErasers
            // Gather chronologically subsequent erasers on the same layer whose AABB overlaps this stroke
            val subsequentErasers = if (relevantErasers.isEmpty()) {
                emptyList()
            } else {
                relevantErasers.filter { e ->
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

            // Special handling for FILL silhouette strokes and closed SPOTLIGHT loops:
            // exact 2D polygon boolean clipping (subtract chronologically subsequent erasers,
            // then intersect & subtract lassoPolygon so both selected & remaining regions stay closed).
            if (stroke.tool == BrushTool.FILL.name || isClosedSpotlightStroke(stroke, wF, hF)) {
                val fillResult = clipFillStrokeForLassoPolygon(
                    stroke = stroke,
                    lassoPolygon = lassoPolygon,
                    subsequentErasers = subsequentErasers,
                    wF = wF,
                    hF = hF
                )
                if (!fillResult.hasSelection) {
                    inPlaceResult.add(stroke)
                } else if (fillResult.selectOriginalInPlace) {
                    inPlaceResult.add(stroke)
                    selectedIds.add(stroke.id)
                    hitOriginalStrokeIds.add(stroke.id)
                } else {
                    hitOriginalStrokeIds.add(stroke.id)
                    for (remPoly in fillResult.remainingPolygons) {
                        inPlaceResult.add(
                            stroke.copy(
                                id = "s_${UUID.randomUUID()}",
                                points = remPoly
                            )
                        )
                    }
                    val hasSubsequentErasersOnCanvas = relevantErasers.any { it.index > idx }
                    for (selPoly in fillResult.selectedPolygons) {
                        val frag = stroke.copy(
                            id = "s_${UUID.randomUUID()}",
                            points = selPoly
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
            val hasSubsequentErasersOnCanvas = relevantErasers.any { it.index > idx }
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
                val r = e.radiiPx[0]
                val dx = px - e.xs[0]
                val dy = py - e.ys[0]
                if (dx * dx + dy * dy <= r * r) return true
            } else {
                for (k in 0 until n - 1) {
                    if (isPointInsideVariableCapsule(
                            px = px,
                            py = py,
                            ax = e.xs[k],
                            ay = e.ys[k],
                            r0 = e.radiiPx[k],
                            bx = e.xs[k + 1],
                            by = e.ys[k + 1],
                            r1 = e.radiiPx[k + 1]
                        )
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isPointInsideVariableCapsule(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        r0: Float,
        bx: Float,
        by: Float,
        r1: Float
    ): Boolean {
        val dax = px - ax
        val day = py - ay
        if (dax * dax + day * day <= r0 * r0) return true
        val dbx = px - bx
        val dby = py - by
        if (dbx * dbx + dby * dby <= r1 * r1) return true

        val abx = bx - ax
        val aby = by - ay
        val abLenSq = abx * abx + aby * aby
        if (abLenSq <= 1e-6f) return false

        val t = ((dax * abx + day * aby) / abLenSq).coerceIn(0f, 1f)
        val cx = ax + abx * t
        val cy = ay + aby * t
        val dx = px - cx
        val dy = py - cy
        val rt = r0 + (r1 - r0) * t
        return dx * dx + dy * dy <= rt * rt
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
        val photoH = (photoW / CollagePhotoRenderer.effectiveAspectRatio(photo)).coerceAtLeast(1e-3f)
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
        val photoH = (photoW / CollagePhotoRenderer.effectiveAspectRatio(photo)).coerceAtLeast(1e-3f)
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
            val photoH = photoW / CollagePhotoRenderer.effectiveAspectRatio(photo)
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
            val validHoles = sanitizePhotoCutoutHoles(photo.cutoutHoles)
            val visibleExistingArea = if (validHoles.isEmpty()) {
                computePolygonArea(existingPoly)
            } else {
                computeEffectiveAreaExcludingHoles(existingPoly, validHoles)
            }
            if (visibleExistingArea < MIN_PHOTO_CROP_AREA_FRACTION ||
                visibleExistingArea * photoW * photoH < MIN_PHOTO_CROP_AREA_PX2
            ) {
                updatedPhotos.add(photo)
                continue
            }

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

            val effectiveClippedAreaLocal = if (validHoles.isEmpty()) {
                computePolygonArea(clipped)
            } else {
                computeEffectiveAreaExcludingHoles(clipped, validHoles)
            }
            val effectiveClippedAreaPx2 = effectiveClippedAreaLocal * photoW * photoH
            if (effectiveClippedAreaLocal < MIN_PHOTO_CROP_AREA_FRACTION ||
                effectiveClippedAreaPx2 < MIN_PHOTO_CROP_AREA_PX2
            ) {
                updatedPhotos.add(photo)
                continue
            }

            val areaRatio = effectiveClippedAreaLocal / visibleExistingArea.coerceAtLeast(1e-5f)
            if (areaRatio >= FULL_PHOTO_ENCLOSURE_RATIO) {
                // Covers almost the entire remaining photo: select in-place preserving existing cropShape
                updatedPhotos.add(photo)
                selectedPhotoIds.add(photo.id)
                hitOriginalPhotoIds.add(photo.id)
            } else {
                val holePolygon = simplifyClosedPolygon(
                    clipped,
                    epsilon = 0.004f,
                    maxVertices = MAX_CUTOUT_HOLE_VERTICES
                )
                if (holePolygon.size < 3) {
                    updatedPhotos.add(photo)
                    continue
                }
                val updatedHoles = (validHoles + listOf(holePolygon)).takeLast(MAX_CUTOUT_HOLES_PER_PHOTO)
                val remnant = photo.copy(cutoutHoles = updatedHoles)
                val overlappingHoles = filterOverlappingCutoutHoles(validHoles, clipped)
                val cutout = photo.copy(
                    id = "ph_${UUID.randomUUID()}",
                    cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
                    cropPolygon = clipped,
                    preservePolygonInactive = false,
                    cutoutHoles = overlappingHoles
                )
                updatedPhotos.add(remnant)
                updatedPhotos.add(cutout)
                selectedPhotoIds.add(cutout.id)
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

    private fun sanitizePhotoCutoutHoles(
        holes: List<List<NormalizedPoint>>
    ): List<List<NormalizedPoint>> {
        if (holes.isEmpty()) return emptyList()
        val result = ArrayList<List<NormalizedPoint>>(holes.size)
        for (hole in holes) {
            if (hole.size < 3) continue
            val clean = hole.mapNotNull { pt ->
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    NormalizedPoint(pt.x.coerceIn(0f, 1f), pt.y.coerceIn(0f, 1f))
                } else null
            }
            if (clean.size >= 3 && computePolygonArea(clean) > 1e-5f) {
                result.add(clean)
            }
        }
        return result
    }

    private fun filterOverlappingCutoutHoles(
        holes: List<List<NormalizedPoint>>,
        subject: List<NormalizedPoint>
    ): List<List<NormalizedPoint>> {
        if (holes.isEmpty() || subject.size < 3) return emptyList()
        val sb = computeNormalizedBounds(subject)
        return holes.filter { hole ->
            val hb = computeNormalizedBounds(hole)
            hb[2] > sb[0] && hb[0] < sb[2] && hb[3] > sb[1] && hb[1] < sb[3]
        }
    }

    /**
     * Computes the effective remaining area of [subject] in normalized `[0, 1] x [0, 1]` space
     * after subtracting all [holes]. Uses exact 2D convex-piece boolean subtraction when
     * triangulation succeeds, and falls back to deterministic grid sampling for degenerate or
     * self-intersecting polygons.
     */
    internal fun computeEffectiveAreaExcludingHoles(
        subject: List<NormalizedPoint>,
        holes: List<List<NormalizedPoint>>
    ): Float {
        if (subject.size < 3) return 0f
        val subjectArea = computePolygonArea(subject)
        if (subjectArea <= 1e-6f || holes.isEmpty()) return subjectArea
        val overlappingHoles = filterOverlappingCutoutHoles(holes, subject)
        if (overlappingHoles.isEmpty()) return subjectArea

        val scale = 1000.0
        val subjectVecs = subject.map { Vec2(it.x.toDouble() * scale, it.y.toDouble() * scale) }
        var pieces = triangulateSimplePolygon(ensureCcwVec2(subjectVecs))
        if (pieces.isNotEmpty()) {
            var allHolesTriangulated = true
            for (hole in overlappingHoles) {
                if (pieces.isEmpty()) break
                val holeVecs = hole.map { Vec2(it.x.toDouble() * scale, it.y.toDouble() * scale) }
                val holePieces = triangulateSimplePolygon(ensureCcwVec2(holeVecs))
                if (holePieces.isEmpty()) {
                    allHolesTriangulated = false
                    break
                }
                for (hp in holePieces) {
                    if (pieces.isEmpty()) break
                    pieces = subtractConvexFromPieces(pieces, hp.verts)
                }
            }
            if (allHolesTriangulated) {
                val areaScaled = pieces.sumOf { abs(signedPolygonAreaDouble(it.verts)) }
                return (areaScaled / (scale * scale)).toFloat().coerceIn(0f, subjectArea)
            }
        }

        // Deterministic grid-sampling fallback for non-simple / self-intersecting polygons
        val bounds = computeNormalizedBounds(subject)
        val bw = (bounds[2] - bounds[0]).coerceAtLeast(0f)
        val bh = (bounds[3] - bounds[1]).coerceAtLeast(0f)
        if (bw <= 1e-5f || bh <= 1e-5f) return 0f
        val gridN = 40
        val stepX = bw / gridN
        val stepY = bh / gridN
        var visibleCells = 0
        for (iy in 0 until gridN) {
            val py = bounds[1] + (iy + 0.5f) * stepY
            for (ix in 0 until gridN) {
                val px = bounds[0] + (ix + 0.5f) * stepX
                if (isPointInsideNormalizedPolygon(px, py, subject) &&
                    overlappingHoles.none { isPointInsideNormalizedPolygon(px, py, it) }
                ) {
                    visibleCells++
                }
            }
        }
        return ((visibleCells.toFloat() / (gridN * gridN).toFloat()) * bw * bh).coerceIn(0f, subjectArea)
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

    // =========================================================================
    // 2D Polygon Boolean Engine for BrushTool.FILL Clipping
    // =========================================================================

    private data class Vec2(val x: Double, val y: Double)

    private data class QuantVertex(val qx: Long, val qy: Long) {
        fun toVec2(): Vec2 = Vec2(qx / POLY_QUANT_SCALE, qy / POLY_QUANT_SCALE)
    }

    private data class QuantEdge(val from: QuantVertex, val to: QuantVertex)

    private class ConvexPiece(
        val verts: List<Vec2>,
        val minX: Double,
        val minY: Double,
        val maxX: Double,
        val maxY: Double
    )

    private data class FillClipOutcome(
        val hasSelection: Boolean,
        val selectOriginalInPlace: Boolean = false,
        val selectedPolygons: List<List<StrokePoint>> = emptyList(),
        val remainingPolygons: List<List<StrokePoint>> = emptyList()
    )

    internal fun isClosedSpotlightStroke(
        stroke: CanvasStroke,
        wF: Float,
        hF: Float
    ): Boolean {
        if (stroke.tool != BrushTool.SPOTLIGHT.name || stroke.spotlightEraseMask || stroke.points.size < 4) return false
        if (!wF.isFinite() || !hF.isFinite() || wF <= 0f || hF <= 0f) return false
        val smoothed = StrokeRenderer.smoothPoints(stroke.points)
        if (smoothed.size < 4) return false
        val scale = (wF / 1000f).coerceAtLeast(0.001f)
        val avgPressure = smoothed.map { StrokeRenderer.sanitizePressure(it.pressure) }
            .average()
            .toFloat()
            .coerceIn(0.15f, 1f)
        val widthPx = StrokeRenderer.computeSpotlightWidthPx(stroke.baseSize, scale, avgPressure)
        return StrokeRenderer.isClosedSpotlightLoop(smoothed, wF, hF, widthPx)
    }

    private fun clipFillStrokeForLassoPolygon(
        stroke: CanvasStroke,
        lassoPolygon: List<StrokePoint>,
        subsequentErasers: List<EraserGeometry>,
        wF: Float,
        hF: Float
    ): FillClipOutcome {
        val fillPoly = buildPixelPolygonFromStrokePoints(
            points = stroke.points,
            wF = wF,
            hF = hF,
            maxVertices = MAX_FILL_INPUT_VERTICES
        )
        if (fillPoly.size < 3 || abs(signedPolygonAreaDouble(fillPoly)) < MIN_FILL_AREA_PX2) {
            return FillClipOutcome(hasSelection = false)
        }
        val lassoPoly = buildPixelPolygonFromStrokePoints(
            points = lassoPolygon,
            wF = wF,
            hF = hF,
            maxVertices = MAX_LASSO_BOOL_VERTICES
        )
        if (lassoPoly.size < 3 || abs(signedPolygonAreaDouble(lassoPoly)) < MIN_FILL_AREA_PX2) {
            return FillClipOutcome(hasSelection = false)
        }

        val fillCcw = ensureCcwVec2(fillPoly)
        val lassoCcw = ensureCcwVec2(lassoPoly)
        val originalArea = abs(signedPolygonAreaDouble(fillCcw))

        // Step 1: Decompose fill polygon into disjoint convex pieces (triangles or single convex poly)
        var visiblePieces = triangulateSimplePolygon(fillCcw)
        if (visiblePieces.isEmpty()) {
            return FillClipOutcome(hasSelection = false)
        }

        // Step 2: Subtract all chronologically subsequent eraser capsule geometries
        if (subsequentErasers.isNotEmpty()) {
            for (eraser in subsequentErasers) {
                val capsules = buildEraserCapsulePolygons(eraser)
                for (capsule in capsules) {
                    if (visiblePieces.isEmpty()) break
                    visiblePieces = subtractConvexFromPieces(visiblePieces, capsule)
                    if (visiblePieces.size > MAX_BOOLEAN_PIECES_BEFORE_STITCH) {
                        val compacted = stitchPiecesToSimplePolygons(visiblePieces, maxVertices = MAX_FILL_INPUT_VERTICES)
                        visiblePieces = compacted.flatMap { triangulateSimplePolygon(ensureCcwVec2(it)) }
                    }
                }
                if (visiblePieces.isEmpty()) break
            }
        }
        if (visiblePieces.isEmpty()) {
            return FillClipOutcome(hasSelection = false)
        }

        // Step 3: Decompose lasso polygon into convex pieces (1 piece if convex, else ear-clipped triangles)
        val lassoPieces = triangulateSimplePolygon(lassoCcw)
        if (lassoPieces.isEmpty()) {
            return FillClipOutcome(hasSelection = false)
        }

        // Step 4: Boolean intersection (visible ∩ lasso) -> lifted selected fragments
        val selectedPieces = intersectPieceSets(visiblePieces, lassoPieces)
        val selectedArea = selectedPieces.sumOf { abs(signedPolygonAreaDouble(it.verts)) }
        if (selectedArea < MIN_FILL_AREA_PX2) {
            return FillClipOutcome(hasSelection = false)
        }

        // Step 5: Boolean difference (visible \ lasso) -> remaining in-place fragments
        var remainingPieces = visiblePieces
        for (lp in lassoPieces) {
            if (remainingPieces.isEmpty()) break
            remainingPieces = subtractConvexFromPieces(remainingPieces, lp.verts)
        }
        val remainingArea = remainingPieces.sumOf { abs(signedPolygonAreaDouble(it.verts)) }

        // If the entire fill is selected and untouched by any subsequent eraser, keep original stroke in place
        if (subsequentErasers.isEmpty() &&
            remainingArea < MIN_FILL_AREA_PX2 &&
            selectedArea >= originalArea * FILL_FULL_ENCLOSURE_RATIO
        ) {
            return FillClipOutcome(hasSelection = true, selectOriginalInPlace = true)
        }

        val selectedPolysPx = stitchPiecesToSimplePolygons(selectedPieces, maxVertices = MAX_FILL_CLIP_VERTICES)
        if (selectedPolysPx.isEmpty()) {
            return FillClipOutcome(hasSelection = false)
        }
        val remainingPolysPx = if (remainingArea >= MIN_FILL_AREA_PX2) {
            stitchPiecesToSimplePolygons(remainingPieces, maxVertices = MAX_FILL_CLIP_VERTICES)
        } else {
            emptyList()
        }

        val samplePoint = stroke.points.firstOrNull()
        val pressure = if (stroke.tool == BrushTool.SPOTLIGHT.name && stroke.points.isNotEmpty()) {
            stroke.points.map { StrokeRenderer.sanitizePressure(it.pressure) }
                .average()
                .toFloat()
                .coerceIn(0.15f, 1f)
        } else {
            samplePoint?.pressure ?: 0.5f
        }
        val timestamp = samplePoint?.timestamp ?: 0L
        val selectedStrokePolys = selectedPolysPx.mapNotNull { poly ->
            pixelPolygonToStrokePoints(poly, wF, hF, pressure, timestamp)
        }
        if (selectedStrokePolys.isEmpty()) {
            return FillClipOutcome(hasSelection = false)
        }
        val remainingStrokePolys = remainingPolysPx.mapNotNull { poly ->
            pixelPolygonToStrokePoints(poly, wF, hF, pressure, timestamp)
        }
        return FillClipOutcome(
            hasSelection = true,
            selectOriginalInPlace = false,
            selectedPolygons = selectedStrokePolys,
            remainingPolygons = remainingStrokePolys
        )
    }

    private fun buildPixelPolygonFromStrokePoints(
        points: List<StrokePoint>,
        wF: Float,
        hF: Float,
        maxVertices: Int
    ): List<Vec2> {
        if (points.size < 3) return emptyList()
        val raw = ArrayList<Vec2>(points.size)
        for (pt in points) {
            val px = StrokeRenderer.sanitizeCoord(pt.x).toDouble() * wF.toDouble()
            val py = StrokeRenderer.sanitizeCoord(pt.y).toDouble() * hF.toDouble()
            if (raw.isEmpty() || hypot(px - raw.last().x, py - raw.last().y) > 0.25) {
                raw.add(Vec2(px, py))
            }
        }
        if (raw.size >= 2 && hypot(raw.first().x - raw.last().x, raw.first().y - raw.last().y) <= 0.25) {
            raw.removeAt(raw.lastIndex)
        }
        if (raw.size < 3) return emptyList()
        val cleaned = removeCollinearVerticesVec2(raw, eps = 0.05)
        if (cleaned.size <= maxVertices) return cleaned
        return simplifyClosedVec2Polygon(cleaned, epsilon = 1.25, maxVertices = maxVertices)
    }

    private fun pixelPolygonToStrokePoints(
        poly: List<Vec2>,
        wF: Float,
        hF: Float,
        pressure: Float,
        timestamp: Long
    ): List<StrokePoint>? {
        if (poly.size < 3) return null
        val invW = 1.0 / wF.toDouble().coerceAtLeast(1.0)
        val invH = 1.0 / hF.toDouble().coerceAtLeast(1.0)
        // StrokeRenderer.drawFillSilhouette applies 1-2-1 Laplacian smoothing (smoothPoints)
        // followed by quadratic Bezier midpoint interpolation (buildSmoothPath). Inserting
        // collinear corner-pin points ~3px from each vertex on long edges keeps clipped
        // straight edges and keyhole bridges razor-sharp while keeping point counts small.
        val pinned = ArrayList<Vec2>(poly.size * 3 + 1)
        val n = poly.size
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + 1) % n]
            pinned.add(a)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len > 8.0) {
                val pinDist = min(3.0, len * 0.25)
                val t = pinDist / len
                pinned.add(Vec2(a.x + dx * t, a.y + dy * t))
                pinned.add(Vec2(b.x - dx * t, b.y - dy * t))
            }
        }
        pinned.add(poly.first())
        return pinned.map { v ->
            StrokePoint(
                x = (v.x * invW).toFloat(),
                y = (v.y * invH).toFloat(),
                pressure = pressure,
                timestamp = timestamp
            )
        }
    }

    private fun signedPolygonAreaDouble(poly: List<Vec2>): Double {
        val n = poly.size
        if (n < 3) return 0.0
        var sum = 0.0
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + 1) % n]
            sum += a.x * b.y - b.x * a.y
        }
        return sum * 0.5
    }

    private fun ensureCcwVec2(poly: List<Vec2>): List<Vec2> {
        return if (signedPolygonAreaDouble(poly) < 0.0) poly.asReversed() else poly
    }

    private fun toConvexPiece(verts: List<Vec2>): ConvexPiece {
        var minX = Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        for (v in verts) {
            if (v.x < minX) minX = v.x
            if (v.y < minY) minY = v.y
            if (v.x > maxX) maxX = v.x
            if (v.y > maxY) maxY = v.y
        }
        return ConvexPiece(verts, minX, minY, maxX, maxY)
    }

    private fun piecesOverlapAabb(a: ConvexPiece, b: ConvexPiece): Boolean =
        a.maxX >= b.minX - POLY_EPS &&
            a.minX <= b.maxX + POLY_EPS &&
            a.maxY >= b.minY - POLY_EPS &&
            a.minY <= b.maxY + POLY_EPS

    private fun isConvexVec2(poly: List<Vec2>): Boolean {
        val n = poly.size
        if (n < 3) return false
        var sign = 0
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + 1) % n]
            val c = poly[(i + 2) % n]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) > 1e-6) {
                val cur = if (cross > 0.0) 1 else -1
                if (sign == 0) sign = cur else if (sign != cur) return false
            }
        }
        return sign != 0
    }

    private fun triangulateSimplePolygon(ccwPoly: List<Vec2>): List<ConvexPiece> {
        val cleaned = removeCollinearVerticesVec2(ccwPoly, eps = 1e-4)
        if (cleaned.size < 3) return emptyList()
        val poly = ensureCcwVec2(cleaned)
        if (abs(signedPolygonAreaDouble(poly)) < 1e-3) return emptyList()
        if (poly.size == 3 || isConvexVec2(poly)) {
            return listOf(toConvexPiece(poly))
        }

        val indices = MutableList(poly.size) { it }
        val triangles = ArrayList<ConvexPiece>(poly.size - 2)
        var guard = poly.size * poly.size + 8
        while (indices.size > 3 && guard-- > 0) {
            val m = indices.size
            var earFound = false
            for (i in 0 until m) {
                val iPrev = indices[(i + m - 1) % m]
                val iCurr = indices[i]
                val iNext = indices[(i + 1) % m]
                val a = poly[iPrev]
                val b = poly[iCurr]
                val c = poly[iNext]
                val cross = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
                if (cross <= 1e-7) continue
                var containsOther = false
                for (j in 0 until m) {
                    val idx = indices[j]
                    if (idx == iPrev || idx == iCurr || idx == iNext) continue
                    if (isPointInTriangleInclusive(poly[idx], a, b, c)) {
                        containsOther = true
                        break
                    }
                }
                if (!containsOther) {
                    val tri = listOf(a, b, c)
                    if (abs(signedPolygonAreaDouble(tri)) > 1e-4) {
                        triangles.add(toConvexPiece(tri))
                    }
                    indices.removeAt(i)
                    earFound = true
                    break
                }
            }
            if (!earFound) {
                // Fallback for nearly self-touching / degenerate vertices: clip best convex corner
                var bestIdx = -1
                var bestCross = -Double.MAX_VALUE
                for (i in 0 until m) {
                    val a = poly[indices[(i + m - 1) % m]]
                    val b = poly[indices[i]]
                    val c = poly[indices[(i + 1) % m]]
                    val cross = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
                    if (cross > bestCross) {
                        bestCross = cross
                        bestIdx = i
                    }
                }
                if (bestIdx >= 0 && bestCross > 1e-7) {
                    val a = poly[indices[(bestIdx + m - 1) % m]]
                    val b = poly[indices[bestIdx]]
                    val c = poly[indices[(bestIdx + 1) % m]]
                    val tri = listOf(a, b, c)
                    if (abs(signedPolygonAreaDouble(tri)) > 1e-4) {
                        triangles.add(toConvexPiece(tri))
                    }
                    indices.removeAt(bestIdx)
                } else {
                    break
                }
            }
        }
        if (indices.size == 3) {
            val tri = listOf(poly[indices[0]], poly[indices[1]], poly[indices[2]])
            if (signedPolygonAreaDouble(tri) > 1e-4) {
                triangles.add(toConvexPiece(tri))
            }
        }
        return triangles
    }

    private fun isPointInTriangleInclusive(p: Vec2, a: Vec2, b: Vec2, c: Vec2): Boolean {
        val c1 = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
        val c2 = (c.x - b.x) * (p.y - b.y) - (c.y - b.y) * (p.x - b.x)
        val c3 = (a.x - c.x) * (p.y - c.y) - (a.y - c.y) * (p.x - c.x)
        return c1 >= -1e-7 && c2 >= -1e-7 && c3 >= -1e-7
    }

    private fun clipConvexByHalfPlane(
        verts: List<Vec2>,
        edgeStart: Vec2,
        edgeEnd: Vec2,
        keepLeft: Boolean
    ): List<Vec2> {
        if (verts.size < 3) return emptyList()
        val ex = edgeEnd.x - edgeStart.x
        val ey = edgeEnd.y - edgeStart.y
        val out = ArrayList<Vec2>(verts.size + 2)
        var s = verts.last()
        var sSide = ex * (s.y - edgeStart.y) - ey * (s.x - edgeStart.x)
        var sInside = if (keepLeft) sSide >= -1e-7 else sSide <= 1e-7
        for (e in verts) {
            val eSide = ex * (e.y - edgeStart.y) - ey * (e.x - edgeStart.x)
            val eInside = if (keepLeft) eSide >= -1e-7 else eSide <= 1e-7
            if (eInside) {
                if (!sInside) {
                    intersectLineVec2(s, e, edgeStart, edgeEnd)?.let { out.add(it) }
                }
                out.add(e)
            } else if (sInside) {
                intersectLineVec2(s, e, edgeStart, edgeEnd)?.let { out.add(it) }
            }
            s = e
            sSide = eSide
            sInside = eInside
        }
        return dedupConsecutiveVec2(out)
    }

    private fun intersectLineVec2(s: Vec2, e: Vec2, a: Vec2, b: Vec2): Vec2? {
        val dx1 = e.x - s.x
        val dy1 = e.y - s.y
        val dx2 = b.x - a.x
        val dy2 = b.y - a.y
        val denom = dx1 * dy2 - dy1 * dx2
        if (abs(denom) < 1e-12) return null
        val t = (((a.x - s.x) * dy2 - (a.y - s.y) * dx2) / denom).coerceIn(0.0, 1.0)
        return Vec2(s.x + dx1 * t, s.y + dy1 * t)
    }

    private fun intersectConvexPieces(a: ConvexPiece, bCcw: List<Vec2>): ConvexPiece? {
        var clipped = a.verts
        for (i in bCcw.indices) {
            val eStart = bCcw[i]
            val eEnd = bCcw[(i + 1) % bCcw.size]
            clipped = clipConvexByHalfPlane(clipped, eStart, eEnd, keepLeft = true)
            if (clipped.size < 3) return null
        }
        if (abs(signedPolygonAreaDouble(clipped)) < 1e-3) return null
        return toConvexPiece(ensureCcwVec2(clipped))
    }

    private fun intersectPieceSets(
        aPieces: List<ConvexPiece>,
        bPieces: List<ConvexPiece>
    ): List<ConvexPiece> {
        val out = ArrayList<ConvexPiece>()
        for (ap in aPieces) {
            for (bp in bPieces) {
                if (!piecesOverlapAabb(ap, bp)) continue
                intersectConvexPieces(ap, bp.verts)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun subtractConvexFromPieces(
        pieces: List<ConvexPiece>,
        cutterCcw: List<Vec2>
    ): List<ConvexPiece> {
        if (pieces.isEmpty() || cutterCcw.size < 3) return pieces
        val cutterPiece = toConvexPiece(cutterCcw)
        val out = ArrayList<ConvexPiece>(pieces.size + 4)
        for (p in pieces) {
            if (!piecesOverlapAabb(p, cutterPiece)) {
                out.add(p)
                continue
            }
            var rem = p.verts
            var hit = false
            for (i in cutterCcw.indices) {
                val eStart = cutterCcw[i]
                val eEnd = cutterCcw[(i + 1) % cutterCcw.size]
                val outside = clipConvexByHalfPlane(rem, eStart, eEnd, keepLeft = false)
                if (outside.size >= 3 && abs(signedPolygonAreaDouble(outside)) > 1e-3) {
                    out.add(toConvexPiece(ensureCcwVec2(outside)))
                }
                val inside = clipConvexByHalfPlane(rem, eStart, eEnd, keepLeft = true)
                if (inside.size < 3 || abs(signedPolygonAreaDouble(inside)) <= 1e-3) {
                    // Entire remainder was outside this half-plane; no part intersects cutter
                    rem = emptyList()
                    break
                }
                rem = inside
                hit = true
            }
            // If `rem` is still non-empty after all half-planes, it is the subtracted intersection `p ∩ cutter` -> discard it.
            // If `!hit` and we never added anything (degenerate), preserve `p` safely.
            if (!hit && rem.isEmpty() && out.isEmpty()) {
                out.add(p)
            }
        }
        return out
    }

    private fun rdpSimplifyIndices(
        xs: FloatArray,
        ys: FloatArray,
        radii: FloatArray,
        posTol: Double,
        radiusTol: Double
    ): List<Int> {
        val n = xs.size
        if (n <= 2) return List(n) { it }
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to (n - 1))
        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            if (end - start <= 1) continue
            val ax = xs[start].toDouble()
            val ay = ys[start].toDouble()
            val ar = radii[start].toDouble()
            val bx = xs[end].toDouble()
            val by = ys[end].toDouble()
            val br = radii[end].toDouble()
            val abx = bx - ax
            val aby = by - ay
            val abLenSq = abx * abx + aby * aby

            var maxErr = -1.0
            var splitIdx = -1
            for (i in start + 1 until end) {
                val px = xs[i].toDouble()
                val py = ys[i].toDouble()
                val pr = radii[i].toDouble()
                val t = if (abLenSq <= 1e-9) {
                    0.0
                } else {
                    (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0.0, 1.0)
                }
                val projX = ax + abx * t
                val projY = ay + aby * t
                val posDist = hypot(px - projX, py - projY)
                val rDist = abs(pr - (ar + (br - ar) * t))
                val normErr = max(posDist / posTol.coerceAtLeast(1e-3), rDist / radiusTol.coerceAtLeast(1e-3))
                if (normErr > maxErr) {
                    maxErr = normErr
                    splitIdx = i
                }
            }
            if (maxErr > 1.0 && splitIdx != -1) {
                keep[splitIdx] = true
                stack.addLast(start to splitIdx)
                stack.addLast(splitIdx to end)
            }
        }
        val out = ArrayList<Int>(n)
        for (i in 0 until n) {
            if (keep[i]) out.add(i)
        }
        return out
    }

    private fun buildEraserCapsulePolygons(eraser: EraserGeometry): List<List<Vec2>> {
        val n = eraser.xs.size
        if (n == 0) return emptyList()
        if (n == 1) {
            val r = eraser.radiiPx[0].toDouble().coerceAtLeast(1.0)
            val cx = eraser.xs[0].toDouble()
            val cy = eraser.ys[0].toDouble()
            val sides = 12
            return listOf(
                List(sides) { i ->
                    val angle = (2.0 * PI * i) / sides
                    Vec2(cx + r * cos(angle), cy + r * sin(angle))
                }
            )
        }
        // Simplify eraser polyline while preserving both trajectory and dynamic radius changes
        val posTol = max(2.0, eraser.maxRadiusPx.toDouble() * 0.15)
        val radiusTol = max(1.5, eraser.maxRadiusPx.toDouble() * 0.12)
        val keptIndices = rdpSimplifyIndices(eraser.xs, eraser.ys, eraser.radiiPx, posTol, radiusTol)
        val capsules = ArrayList<List<Vec2>>(keptIndices.size)
        for (i in 0 until keptIndices.size - 1) {
            val idxA = keptIndices[i]
            val idxB = keptIndices[i + 1]
            val a = Vec2(eraser.xs[idxA].toDouble(), eraser.ys[idxA].toDouble())
            val b = Vec2(eraser.xs[idxB].toDouble(), eraser.ys[idxB].toDouble())
            val r0 = eraser.radiiPx[idxA].toDouble().coerceAtLeast(1.0)
            val r1 = eraser.radiiPx[idxB].toDouble().coerceAtLeast(1.0)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len <= abs(r1 - r0) + 1e-3) {
                val cx = if (r1 >= r0) b.x else a.x
                val cy = if (r1 >= r0) b.y else a.y
                val rMax = max(r0, r1)
                val sides = 12
                capsules.add(
                    List(sides) { k ->
                        val angle = (2.0 * PI * k) / sides
                        Vec2(cx + rMax * cos(angle), cy + rMax * sin(angle))
                    }
                )
                continue
            }
            val baseAngle = atan2(dy, dx)
            val cosAlpha = ((r0 - r1) / len).coerceIn(-0.999, 0.999)
            val alpha = acos(cosAlpha)
            val poly = ArrayList<Vec2>((ERASER_CAPSULE_ARC_STEPS + 1) * 2)
            // Arc around B (radius r1) from (baseAngle - alpha) to (baseAngle + alpha) -> CCW
            for (k in 0..ERASER_CAPSULE_ARC_STEPS) {
                val theta = (baseAngle - alpha) + (2.0 * alpha) * (k.toDouble() / ERASER_CAPSULE_ARC_STEPS)
                poly.add(Vec2(b.x + r1 * cos(theta), b.y + r1 * sin(theta)))
            }
            // Arc around A (radius r0) from (baseAngle + alpha) to (baseAngle + 2*PI - alpha) -> CCW
            val arcASpan = 2.0 * PI - 2.0 * alpha
            for (k in 0..ERASER_CAPSULE_ARC_STEPS) {
                val theta = (baseAngle + alpha) + arcASpan * (k.toDouble() / ERASER_CAPSULE_ARC_STEPS)
                poly.add(Vec2(a.x + r0 * cos(theta), a.y + r0 * sin(theta)))
            }
            capsules.add(ensureCcwVec2(poly))
        }
        return capsules
    }

    private fun quantizeVec2(v: Vec2): QuantVertex =
        QuantVertex((v.x * POLY_QUANT_SCALE).roundToLong(), (v.y * POLY_QUANT_SCALE).roundToLong())

    private fun stitchPiecesToSimplePolygons(
        pieces: List<ConvexPiece>,
        maxVertices: Int
    ): List<List<Vec2>> {
        if (pieces.isEmpty()) return emptyList()

        // 1. Quantize all piece vertices and collect unique vertices
        val uniqueVerts = LinkedHashSet<QuantVertex>()
        val quantPieces = ArrayList<List<QuantVertex>>(pieces.size)
        for (p in pieces) {
            val qv = ArrayList<QuantVertex>(p.verts.size)
            for (v in p.verts) {
                val q = quantizeVec2(v)
                if (qv.isEmpty() || qv.last() != q) {
                    qv.add(q)
                }
            }
            if (qv.size >= 2 && qv.first() == qv.last()) {
                qv.removeAt(qv.lastIndex)
            }
            if (qv.size >= 3) {
                quantPieces.add(qv)
                uniqueVerts.addAll(qv)
            }
        }
        if (quantPieces.isEmpty()) return emptyList()

        val allVertsList = uniqueVerts.toList()
        val allVertsVec = Array(allVertsList.size) { allVertsList[it].toVec2() }

        // 2. Subdivide T-junction edges and cancel opposite interior shared edges
        val edgeCounts = LinkedHashMap<QuantEdge, Int>()
        val splitBuf = ArrayList<Pair<Double, QuantVertex>>()
        val tJunctionTolPx = 0.08
        for (qp in quantPieces) {
            val m = qp.size
            for (i in 0 until m) {
                val u = qp[i]
                val v = qp[(i + 1) % m]
                if (u == v) continue
                val uv = u.toVec2()
                val vv = v.toVec2()
                val minX = min(uv.x, vv.x) - tJunctionTolPx
                val maxX = max(uv.x, vv.x) + tJunctionTolPx
                val minY = min(uv.y, vv.y) - tJunctionTolPx
                val maxY = max(uv.y, vv.y) + tJunctionTolPx
                val abx = vv.x - uv.x
                val aby = vv.y - uv.y
                val abLenSq = abx * abx + aby * aby
                if (abLenSq < 1e-8) continue

                splitBuf.clear()
                for (k in allVertsList.indices) {
                    val cand = allVertsList[k]
                    if (cand == u || cand == v) continue
                    val cv = allVertsVec[k]
                    if (cv.x < minX || cv.x > maxX || cv.y < minY || cv.y > maxY) continue
                    val t = ((cv.x - uv.x) * abx + (cv.y - uv.y) * aby) / abLenSq
                    if (t <= 1e-5 || t >= 1.0 - 1e-5) continue
                    val projX = uv.x + abx * t
                    val projY = uv.y + aby * t
                    if (hypot(cv.x - projX, cv.y - projY) <= tJunctionTolPx) {
                        splitBuf.add(t to cand)
                    }
                }
                if (splitBuf.isEmpty()) {
                    addOrCancelDirectedEdge(edgeCounts, u, v)
                } else {
                    splitBuf.sortBy { it.first }
                    var prev = u
                    for ((_, mid) in splitBuf) {
                        if (mid != prev) {
                            addOrCancelDirectedEdge(edgeCounts, prev, mid)
                            prev = mid
                        }
                    }
                    if (v != prev) {
                        addOrCancelDirectedEdge(edgeCounts, prev, v)
                    }
                }
            }
        }

        // 3. Chain remaining directed boundary edges into closed loops
        val adj = HashMap<QuantVertex, MutableList<QuantVertex>>()
        for ((edge, count) in edgeCounts) {
            if (count <= 0) continue
            val list = adj.getOrPut(edge.from) { ArrayList() }
            repeat(count) { list.add(edge.to) }
        }

        val rawLoops = ArrayList<List<Vec2>>()
        val startCandidates = adj.keys.toList()
        for (start in startCandidates) {
            while (true) {
                val nextList = adj[start]
                if (nextList == null || nextList.isEmpty()) break
                val firstNext = nextList.removeAt(0)
                val loop = ArrayList<QuantVertex>()
                loop.add(start)
                var prev = start
                var curr = firstNext
                var steps = 0
                val maxSteps = edgeCounts.size + 16
                while (curr != start && steps++ < maxSteps) {
                    loop.add(curr)
                    val outs = adj[curr]
                    if (outs == null || outs.isEmpty()) break
                    val nextIdx = if (outs.size == 1) {
                        0
                    } else {
                        pickSharpestRightTurnEdgeIndex(prev, curr, outs)
                    }
                    prev = curr
                    curr = outs.removeAt(nextIdx)
                }
                if (curr == start && loop.size >= 3) {
                    val vecLoop = removeCollinearVerticesVec2(loop.map { it.toVec2() }, eps = 0.05)
                    if (vecLoop.size >= 3 && abs(signedPolygonAreaDouble(vecLoop)) >= MIN_FILL_AREA_PX2) {
                        rawLoops.add(vecLoop)
                    }
                }
            }
        }
        if (rawLoops.isEmpty()) return emptyList()

        // 4. Separate outer CCW boundaries (area > 0) and inner CW holes (area < 0)
        val outerLoops = ArrayList<List<Vec2>>()
        val holeLoops = ArrayList<List<Vec2>>()
        for (loop in rawLoops) {
            val area = signedPolygonAreaDouble(loop)
            if (area >= MIN_FILL_AREA_PX2) {
                outerLoops.add(simplifyClosedVec2Polygon(loop, epsilon = 0.75, maxVertices = maxVertices))
            } else if (area <= -MIN_FILL_AREA_PX2) {
                holeLoops.add(simplifyClosedVec2Polygon(loop, epsilon = 0.75, maxVertices = maxVertices / 2))
            }
        }
        if (outerLoops.isEmpty()) return emptyList()
        if (holeLoops.isEmpty()) return outerLoops

        // 5. Assign each CW hole to its smallest enclosing CCW outer loop
        val holesByOuter = Array(outerLoops.size) { ArrayList<List<Vec2>>() }
        val outerAreas = DoubleArray(outerLoops.size) { signedPolygonAreaDouble(outerLoops[it]) }
        for (hole in holeLoops) {
            val probe = hole.first()
            var bestOuter = -1
            var bestArea = Double.MAX_VALUE
            for (i in outerLoops.indices) {
                if (outerAreas[i] < bestArea && isPointInsideVec2Polygon(probe, outerLoops[i])) {
                    bestArea = outerAreas[i]
                    bestOuter = i
                }
            }
            if (bestOuter >= 0) {
                holesByOuter[bestOuter].add(hole)
            }
        }

        // 6. Bridge each hole into its enclosing outer loop via keyhole cut (rightmost hole first)
        val result = ArrayList<List<Vec2>>(outerLoops.size)
        for (i in outerLoops.indices) {
            var currentOuter = outerLoops[i]
            val holes = holesByOuter[i]
            if (holes.isNotEmpty()) {
                holes.sortByDescending { h -> h.maxOf { it.x } }
                for (hole in holes) {
                    currentOuter = bridgeHoleIntoOuterPolygon(currentOuter, hole)
                }
            }
            if (currentOuter.size >= 3) {
                result.add(currentOuter)
            }
        }
        return result
    }

    private fun addOrCancelDirectedEdge(
        edgeCounts: MutableMap<QuantEdge, Int>,
        from: QuantVertex,
        to: QuantVertex
    ) {
        val rev = QuantEdge(to, from)
        val revCount = edgeCounts[rev] ?: 0
        if (revCount > 0) {
            if (revCount == 1) edgeCounts.remove(rev) else edgeCounts[rev] = revCount - 1
        } else {
            val fwd = QuantEdge(from, to)
            edgeCounts[fwd] = (edgeCounts[fwd] ?: 0) + 1
        }
    }

    private fun pickSharpestRightTurnEdgeIndex(
        prev: QuantVertex,
        curr: QuantVertex,
        candidates: List<QuantVertex>
    ): Int {
        val inDx = (curr.qx - prev.qx).toDouble()
        val inDy = (curr.qy - prev.qy).toDouble()
        val backAngle = atan2(-inDy, -inDx)
        var bestIdx = 0
        var bestDelta = Double.MAX_VALUE
        for (i in candidates.indices) {
            val nxt = candidates[i]
            val outAngle = atan2((nxt.qy - curr.qy).toDouble(), (nxt.qx - curr.qx).toDouble())
            var delta = outAngle - backAngle
            while (delta <= 1e-9) delta += 2.0 * PI
            if (delta < bestDelta) {
                bestDelta = delta
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun bridgeHoleIntoOuterPolygon(outer: List<Vec2>, holeCw: List<Vec2>): List<Vec2> {
        if (outer.size < 3 || holeCw.size < 3) return outer
        // Ensure hole is CW (opposite winding to CCW outer) so WINDING fill carves the hole cleanly
        val hole = if (signedPolygonAreaDouble(holeCw) > 0.0) holeCw.asReversed() else holeCw

        // Find rightmost vertex M of hole
        var hIdx = 0
        for (i in 1 until hole.size) {
            if (hole[i].x > hole[hIdx].x || (hole[i].x == hole[hIdx].x && hole[i].y > hole[hIdx].y)) {
                hIdx = i
            }
        }
        val m = hole[hIdx]

        // Find nearest intersection of horizontal ray (+x) from M with outer edges
        var bestRayX = Double.MAX_VALUE
        var bestEdgeIdx = -1
        for (i in outer.indices) {
            val a = outer[i]
            val b = outer[(i + 1) % outer.size]
            if ((a.y <= m.y && b.y > m.y) || (b.y <= m.y && a.y > m.y)) {
                val t = (m.y - a.y) / (b.y - a.y)
                val ix = a.x + t * (b.x - a.x)
                if (ix >= m.x - 1e-6 && ix < bestRayX) {
                    bestRayX = ix
                    bestEdgeIdx = i
                }
            }
        }

        // Determine visible outer vertex oIdx using Eberly's mutually-visible vertex test
        var oIdx = -1
        if (bestEdgeIdx >= 0) {
            val aIdx = bestEdgeIdx
            val bIdx = (bestEdgeIdx + 1) % outer.size
            val pIdx = if (outer[aIdx].x >= outer[bIdx].x) aIdx else bIdx
            val p = outer[pIdx]
            val intersectionPt = Vec2(bestRayX, m.y)
            oIdx = pIdx
            // Check if any reflex vertex of outer lies inside triangle (M, I, P)
            var bestAngle = Double.MAX_VALUE
            var bestDistSq = Double.MAX_VALUE
            val triCcw = ensureCcwVec2(listOf(m, intersectionPt, p))
            val triArea = abs(signedPolygonAreaDouble(triCcw))
            if (triArea > 1e-6) {
                for (i in outer.indices) {
                    if (i == pIdx) continue
                    val cand = outer[i]
                    if (cand.x < m.x - 1e-6) continue
                    if (isPointInTriangleInclusive(cand, triCcw[0], triCcw[1], triCcw[2])) {
                        val dx = cand.x - m.x
                        val dy = cand.y - m.y
                        val ang = abs(atan2(dy, dx))
                        val dSq = dx * dx + dy * dy
                        if (ang < bestAngle - 1e-6 || (abs(ang - bestAngle) <= 1e-6 && dSq < bestDistSq)) {
                            bestAngle = ang
                            bestDistSq = dSq
                            oIdx = i
                        }
                    }
                }
            }
        }
        if (oIdx < 0) {
            // Safe fallback: pick closest outer vertex
            var bestDist = Double.MAX_VALUE
            for (i in outer.indices) {
                val d = hypot(outer[i].x - m.x, outer[i].y - m.y)
                if (d < bestDist) {
                    bestDist = d
                    oIdx = i
                }
            }
        }

        // Splice hole into outer using a zero-width midpoint-anchored bridge so StrokeRenderer's
        // smoothPoints + buildSmoothPath cancels outgoing & incoming bridge curves identically.
        val oPt = outer[oIdx]
        val bridgeMid = Vec2((oPt.x + m.x) * 0.5, (oPt.y + m.y) * 0.5)
        val merged = ArrayList<Vec2>(outer.size + hole.size + 6)
        for (i in 0..oIdx) {
            merged.add(outer[i])
        }
        merged.add(bridgeMid)
        for (k in 0..hole.size) {
            merged.add(hole[(hIdx + k) % hole.size])
        }
        merged.add(bridgeMid)
        for (i in oIdx until outer.size) {
            merged.add(outer[i])
        }
        return merged
    }

    private fun isPointInsideVec2Polygon(p: Vec2, poly: List<Vec2>): Boolean {
        val n = poly.size
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val xi = poly[i].x
            val yi = poly[i].y
            val xj = poly[j].x
            val yj = poly[j].y
            val intersects = ((yi > p.y) != (yj > p.y)) &&
                (p.x < (xj - xi) * (p.y - yi) / ((yj - yi).takeIf { abs(it) > 1e-9 } ?: 1e-9) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private fun dedupConsecutiveVec2(pts: List<Vec2>): List<Vec2> {
        if (pts.size <= 1) return pts
        val out = ArrayList<Vec2>(pts.size)
        for (p in pts) {
            if (out.isEmpty() || hypot(p.x - out.last().x, p.y - out.last().y) > 1e-4) {
                out.add(p)
            }
        }
        if (out.size >= 2 && hypot(out.first().x - out.last().x, out.first().y - out.last().y) <= 1e-4) {
            out.removeAt(out.lastIndex)
        }
        return out
    }

    private fun removeCollinearVerticesVec2(pts: List<Vec2>, eps: Double): List<Vec2> {
        val dedup = dedupConsecutiveVec2(pts)
        if (dedup.size <= 3) return dedup
        val out = ArrayList<Vec2>(dedup.size)
        val n = dedup.size
        for (i in 0 until n) {
            val prev = dedup[(i + n - 1) % n]
            val curr = dedup[i]
            val next = dedup[(i + 1) % n]
            val abx = next.x - prev.x
            val aby = next.y - prev.y
            val abLen = hypot(abx, aby)
            if (abLen < 1e-6) continue
            val dist = abs((curr.x - prev.x) * aby - (curr.y - prev.y) * abx) / abLen
            if (dist > eps) {
                out.add(curr)
            }
        }
        return if (out.size >= 3) out else dedup
    }

    private fun simplifyClosedVec2Polygon(
        points: List<Vec2>,
        epsilon: Double,
        maxVertices: Int
    ): List<Vec2> {
        val cleaned = removeCollinearVerticesVec2(points, eps = 0.05)
        if (cleaned.size <= 3) return cleaned
        var simplified = rdpSimplifyVec2(cleaned, epsilon)
        if (simplified.size < 3) simplified = cleaned
        if (simplified.size > maxVertices) {
            val step = simplified.size.toDouble() / maxVertices.toDouble()
            simplified = List(maxVertices) { i ->
                simplified[(i * step).toInt().coerceIn(0, simplified.lastIndex)]
            }
        }
        return simplified
    }

    private fun rdpSimplifyVec2(points: List<Vec2>, epsilon: Double): List<Vec2> {
        if (points.size <= 3) return points
        var maxDist = 0.0
        var index = 0
        val first = points.first()
        val last = points.last()
        val abx = last.x - first.x
        val aby = last.y - first.y
        val abLenSq = abx * abx + aby * aby
        for (i in 1 until points.lastIndex) {
            val p = points[i]
            val dist = if (abLenSq <= 1e-9) {
                hypot(p.x - first.x, p.y - first.y)
            } else {
                val t = (((p.x - first.x) * abx + (p.y - first.y) * aby) / abLenSq).coerceIn(0.0, 1.0)
                hypot(p.x - (first.x + abx * t), p.y - (first.y + aby * t))
            }
            if (dist > maxDist) {
                maxDist = dist
                index = i
            }
        }
        return if (maxDist > epsilon) {
            val left = rdpSimplifyVec2(points.subList(0, index + 1), epsilon)
            val right = rdpSimplifyVec2(points.subList(index, points.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(first, last)
        }
    }

    // =========================================================================
    // Text Note Bounding Box, Lasso Hit-Testing, and Similarity Transform
    // =========================================================================

    /**
     * Estimates the normalized canvas bounding box `[left, top, right, bottom]` of a
     * [CanvasTextNote] using the shared [PaperNoteLayoutSpec] layout metrics.
     */
    fun estimateNoteNormalizedBounds(
        note: CanvasTextNote,
        canvasWidth: Float = 1000f,
        canvasHeight: Float = 1000f,
        topSafeOffsetNormY: Float = 0f
    ): FloatArray {
        val wF = if (canvasWidth.isFinite() && canvasWidth > 0f) canvasWidth else 1000f
        val hF = if (canvasHeight.isFinite() && canvasHeight > 0f) canvasHeight else 1000f
        val safeTopOffsetY = if (topSafeOffsetNormY.isFinite()) topSafeOffsetNormY else 0f
        val left = StrokeRenderer.sanitizeCoord(note.x)
        val top = StrokeRenderer.sanitizeCoord(StrokeRenderer.sanitizeCoord(note.y) + safeTopOffsetY)
        val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
        val bodySpec = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.BODY,
            baseFontSizeSp = note.fontSizeSp,
            canvasWidthPx = wF,
            anchorNormX = left
        )
        val parsedLines = PaperNoteLayoutSpec.parseRenderedLines(note.text, blockStyle)
        var maxLineWidthPx = 0f
        var totalHeightPx = 0f
        for (idx in parsedLines.indices) {
            val line = parsedLines[idx]
            val isLast = idx == parsedLines.lastIndex
            if (PaperNoteLayoutSpec.isBlankLine(line)) {
                totalHeightPx += PaperNoteLayoutSpec.computeBlankLineHeightPx(note.fontSizeSp, wF)
                totalHeightPx += PaperNoteLayoutSpec.rowSpacingAfterPx(
                    style = line.style,
                    scale = bodySpec.scale,
                    isBlankLine = true,
                    isLastLine = isLast
                )
                continue
            }
            val lineSpec = PaperNoteLayoutSpec.compute(
                blockStyle = line.style,
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = wF,
                anchorNormX = left
            )
            var textWidthPx = 0f
            for (ch in line.text) {
                textWidthPx += if (ch.code > 0x2E7F) {
                    lineSpec.effectiveFontSizePx * 1.0f
                } else {
                    lineSpec.effectiveFontSizePx * 0.58f
                }
            }
            val maxWrapW = (lineSpec.maxTextWidthPx.toFloat() - lineSpec.leadingDecorationWidthPx)
                .coerceAtLeast(lineSpec.effectiveFontSizePx * 2f)
            val wrappedLineCount = max(1, ceil((textWidthPx / maxWrapW).toDouble()).toInt())
            val usedLineWidthPx = min(textWidthPx, maxWrapW) + lineSpec.leadingDecorationWidthPx
            if (usedLineWidthPx > maxLineWidthPx) {
                maxLineWidthPx = usedLineWidthPx
            }
            val singleLineH = lineSpec.effectiveFontSizePx * lineSpec.composeLineHeightMultiplier
            totalHeightPx += wrappedLineCount * singleLineH
            totalHeightPx += PaperNoteLayoutSpec.rowSpacingAfterPx(
                style = line.style,
                scale = lineSpec.scale,
                isBlankLine = false,
                isLastLine = isLast
            )
        }
        val minBoxW = max(48f * bodySpec.scale, bodySpec.padXPx * 2f + bodySpec.effectiveFontSizePx * 1.5f)
        val minBoxH = max(32f * bodySpec.scale, bodySpec.padYPx * 2f + bodySpec.effectiveFontSizePx)
        val boxWidthPx = (maxLineWidthPx + bodySpec.padXPx * 2f)
            .coerceIn(minBoxW, bodySpec.effectiveMaxBoxWidthPx.coerceAtLeast(minBoxW))
        val boxHeightPx = (totalHeightPx + bodySpec.padYPx * 2f).coerceAtLeast(minBoxH)
        return floatArrayOf(
            left,
            top,
            left + boxWidthPx / wF,
            top + boxHeightPx / hF
        )
    }

    /**
     * Hit-tests [notes] against [lassoPolygon] by checking whether each note's bounding box
     * overlaps or is contained by [lassoPolygon].
     */
    fun selectNotesForLassoPolygon(
        notes: List<CanvasTextNote>,
        lassoPolygon: List<StrokePoint>,
        canvasWidth: Float,
        canvasHeight: Float,
        noteTopSafeOffsetsNormY: Map<String, Float> = emptyMap()
    ): Set<String> {
        if (notes.isEmpty() || lassoPolygon.size < 3) return emptySet()
        val outline = normalizeLassoOutlinePolygon(lassoPolygon)
        if (outline.size < 3) return emptySet()
        var polyMinX = Float.MAX_VALUE
        var polyMinY = Float.MAX_VALUE
        var polyMaxX = -Float.MAX_VALUE
        var polyMaxY = -Float.MAX_VALUE
        for (pt in outline) {
            if (pt.x < polyMinX) polyMinX = pt.x
            if (pt.y < polyMinY) polyMinY = pt.y
            if (pt.x > polyMaxX) polyMaxX = pt.x
            if (pt.y > polyMaxY) polyMaxY = pt.y
        }
        val selected = LinkedHashSet<String>()
        for (note in notes) {
            val b = estimateNoteNormalizedBounds(
                note = note,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                topSafeOffsetNormY = noteTopSafeOffsetsNormY[note.id] ?: 0f
            )
            val left = b[0]
            val top = b[1]
            val right = b[2]
            val bottom = b[3]
            if (right < polyMinX || left > polyMaxX || bottom < polyMinY || top > polyMaxY) {
                continue
            }
            if (doesRectIntersectNormalizedPolygon(left, top, right, bottom, outline)) {
                selected.add(note.id)
            }
        }
        return selected
    }

    private fun doesRectIntersectNormalizedPolygon(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        polygon: List<NormalizedPoint>
    ): Boolean {
        val cx = (left + right) * 0.5f
        val cy = (top + bottom) * 0.5f
        if (isPointInsideNormalizedPolygon(cx, cy, polygon) ||
            isPointInsideNormalizedPolygon(left, top, polygon) ||
            isPointInsideNormalizedPolygon(right, top, polygon) ||
            isPointInsideNormalizedPolygon(right, bottom, polygon) ||
            isPointInsideNormalizedPolygon(left, bottom, polygon)
        ) {
            return true
        }
        for (pt in polygon) {
            if (pt.x in left..right && pt.y in top..bottom) {
                return true
            }
        }
        val rectCorners = arrayOf(
            NormalizedPoint(left, top),
            NormalizedPoint(right, top),
            NormalizedPoint(right, bottom),
            NormalizedPoint(left, bottom)
        )
        for (i in polygon.indices) {
            val p1 = polygon[i]
            val p2 = polygon[(i + 1) % polygon.size]
            for (k in 0 until 4) {
                val r1 = rectCorners[k]
                val r2 = rectCorners[(k + 1) % 4]
                if (segmentsIntersect(p1.x, p1.y, p2.x, p2.y, r1.x, r1.y, r2.x, r2.y)) {
                    return true
                }
            }
        }
        return false
    }

    private fun segmentsIntersect(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float
    ): Boolean {
        fun orient(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float): Double =
            (qx - px).toDouble() * (ry - py).toDouble() - (qy - py).toDouble() * (rx - px).toDouble()

        val o1 = orient(ax, ay, bx, by, cx, cy)
        val o2 = orient(ax, ay, bx, by, dx, dy)
        val o3 = orient(cx, cy, dx, dy, ax, ay)
        val o4 = orient(cx, cy, dx, dy, bx, by)
        if (((o1 > 0.0 && o2 < 0.0) || (o1 < 0.0 && o2 > 0.0)) &&
            ((o3 > 0.0 && o4 < 0.0) || (o3 < 0.0 && o4 > 0.0))
        ) {
            return true
        }
        return false
    }

    /**
     * Transforms a [CanvasTextNote] under the same 2D similarity transform as [transformStroke]
     * and [transformPhoto]. Moves the note's center smoothly around ([pivotX], [pivotY]) and
     * scales [CanvasTextNote.fontSizeSp] proportionally without skewing or stretching text glyphs.
     */
    fun transformNote(
        note: CanvasTextNote,
        dxNorm: Float,
        dyNorm: Float,
        scaleFactor: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
        aspectRatio: Float = 1f,
        canvasWidth: Float = 1000f,
        canvasHeight: Float = if (aspectRatio.isFinite() && aspectRatio > 0f) 1000f / aspectRatio else 1000f
    ): CanvasTextNote {
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
        val safeScale = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
        val safeRot = if (rotationRad.isFinite()) rotationRad else 0f
        val safeDx = if (dxNorm.isFinite()) dxNorm else 0f
        val safeDy = if (dyNorm.isFinite()) dyNorm else 0f
        val safePivotX = if (pivotX.isFinite()) pivotX else 0.5f
        val safePivotY = if (pivotY.isFinite()) pivotY else 0.5f
        val cosA = cos(safeRot)
        val sinA = sin(safeRot)

        val bounds = estimateNoteNormalizedBounds(note, canvasWidth, canvasHeight)
        val halfW = (bounds[2] - bounds[0]) * 0.5f
        val halfH = (bounds[3] - bounds[1]) * 0.5f
        val cx = bounds[0] + halfW
        val cy = bounds[1] + halfH

        val rx = (cx - safePivotX) * safeAspect * safeScale
        val ry = (cy - safePivotY) * safeScale
        val nextCx = (rx * cosA - ry * sinA) / safeAspect + safePivotX + safeDx
        val nextCy = rx * sinA + ry * cosA + safePivotY + safeDy

        val nextFontSizeSp = (note.fontSizeSp * safeScale).coerceIn(12f, 64f)
        val effectiveFontScale = if (note.fontSizeSp > 0f) nextFontSizeSp / note.fontSizeSp else 1f
        val nextX = (nextCx - halfW * effectiveFontScale).coerceIn(0.01f, 0.94f)
        val nextY = (nextCy - halfH * effectiveFontScale).coerceIn(0.01f, 0.94f)

        return note.copy(
            x = nextX,
            y = nextY,
            fontSizeSp = nextFontSizeSp
        )
    }
}
