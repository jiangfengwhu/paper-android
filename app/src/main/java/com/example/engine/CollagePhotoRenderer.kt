package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NormalizedPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared collage photo layout & Canvas renderer used by both live [com.example.ui.canvas.DrawingSurfaceView]
 * and offscreen [ExportEngine] (PNG/JPG/PDF & 3D page previews) to guarantee 1:1 WYSIWYG parity.
 */
object CollagePhotoRenderer {

    const val CROP_SHAPE_RECT = "RECT"
    const val CROP_SHAPE_ROUNDED = "ROUNDED"
    const val CROP_SHAPE_FREEHAND_OVAL = "FREEHAND_OVAL"
    const val CROP_SHAPE_FREEHAND_POLYGON = "FREEHAND_POLYGON"

    const val BORDER_STYLE_NONE = "NONE"
    const val BORDER_STYLE_POLAROID = "POLAROID"

    const val MIN_ASPECT_RATIO = 0.1f
    const val MAX_ASPECT_RATIO = 10.0f
    const val MIN_PHOTO_WIDTH_NORM = 0.16f
    const val MIN_FIT_WIDTH_NORM = 0.05f
    const val MIN_CROPPED_WIDTH_NORM = 0.015f
    const val MAX_BASE_PHOTO_WIDTH_NORM = 2.0f
    const val MAX_PHOTO_WIDTH_NORM = 12.0f
    const val MIN_CROP_SPAN = 0.10f
    const val ACCESSIBILITY_CROP_STEP = 0.05f
    private const val MIN_CLIPPED_POLYGON_AREA = 1e-4f
    private const val MIN_RESET_POLYGON_AREA = 1e-6f

    enum class RectCropHandle {
        LEFT,
        TOP,
        RIGHT,
        BOTTOM,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT
    }

    data class NormalizedCropRect(
        val left: Float = 0f,
        val top: Float = 0f,
        val right: Float = 1f,
        val bottom: Float = 1f
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val isCropped: Boolean
            get() = left > 1e-4f || top > 1e-4f || right < 1f - 1e-4f || bottom < 1f - 1e-4f
    }

    data class PhotoGeometry(
        val cx: Float,
        val cy: Float,
        val photoW: Float,
        val photoH: Float,
        val border: Float,
        val outerRect: RectF,
        val innerRect: RectF
    )

    data class PhotoScreenTransform(
        val leftPx: Float,
        val topPx: Float,
        val widthPx: Float,
        val heightPx: Float,
        val pivotFractionX: Float,
        val pivotFractionY: Float,
        val rotationDeg: Float,
        val borderPx: Float,
        val cornerRadiusPx: Float
    )

    data class PhotoScreenBounds(
        val leftPx: Float,
        val topPx: Float,
        val rightPx: Float,
        val bottomPx: Float
    ) {
        val centerX: Float get() = (leftPx + rightPx) * 0.5f
        val centerY: Float get() = (topPx + bottomPx) * 0.5f
        val widthPx: Float get() = (rightPx - leftPx).coerceAtLeast(0f)
        val heightPx: Float get() = (bottomPx - topPx).coerceAtLeast(0f)
    }

    class RenderScratch {
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val stickerFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val ghostScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(136, 18, 16, 14)
            style = Paint.Style.FILL
        }
        val clipPath = Path()
        val holePath = Path()
        val frameCutoutClipPath = Path()
        val outerRect = RectF()
        val innerRect = RectF()
        val fullRect = RectF()
        val srcRect = Rect()
    }

    fun sanitizeCropRect(item: CollagePhotoItem): NormalizedCropRect {
        val rawL = item.cropLeft
        val rawT = item.cropTop
        val rawR = item.cropRight
        val rawB = item.cropBottom
        if (!rawL.isFinite() || !rawT.isFinite() || !rawR.isFinite() || !rawB.isFinite()) {
            return NormalizedCropRect()
        }
        var l = rawL.coerceIn(0f, 1f - MIN_CROP_SPAN)
        var r = rawR.coerceIn(MIN_CROP_SPAN, 1f)
        if (r - l < MIN_CROP_SPAN) {
            val mid = ((l + r) * 0.5f).coerceIn(MIN_CROP_SPAN * 0.5f, 1f - MIN_CROP_SPAN * 0.5f)
            l = mid - MIN_CROP_SPAN * 0.5f
            r = mid + MIN_CROP_SPAN * 0.5f
        }
        var t = rawT.coerceIn(0f, 1f - MIN_CROP_SPAN)
        var b = rawB.coerceIn(MIN_CROP_SPAN, 1f)
        if (b - t < MIN_CROP_SPAN) {
            val mid = ((t + b) * 0.5f).coerceIn(MIN_CROP_SPAN * 0.5f, 1f - MIN_CROP_SPAN * 0.5f)
            t = mid - MIN_CROP_SPAN * 0.5f
            b = mid + MIN_CROP_SPAN * 0.5f
        }
        return NormalizedCropRect(left = l, top = t, right = r, bottom = b)
    }

    fun hasRectCrop(item: CollagePhotoItem): Boolean = sanitizeCropRect(item).isCropped

    fun effectiveAspectRatio(item: CollagePhotoItem): Float {
        val baseAspect = sanitizeAspectRatio(item.aspectRatio)
        val crop = sanitizeCropRect(item)
        if (!crop.isCropped) return baseAspect
        return sanitizeAspectRatio(baseAspect * (crop.width / crop.height))
    }

    fun computeSourceBitmapRect(
        item: CollagePhotoItem,
        bitmapWidth: Int,
        bitmapHeight: Int,
        outRect: Rect
    ): Boolean {
        if (bitmapWidth <= 0 || bitmapHeight <= 0) return false
        val crop = sanitizeCropRect(item)
        if (!crop.isCropped) return false
        val left = (crop.left * bitmapWidth).roundToInt().coerceIn(0, (bitmapWidth - 1).coerceAtLeast(0))
        val top = (crop.top * bitmapHeight).roundToInt().coerceIn(0, (bitmapHeight - 1).coerceAtLeast(0))
        val right = (crop.right * bitmapWidth).roundToInt().coerceIn(left + 1, bitmapWidth)
        val bottom = (crop.bottom * bitmapHeight).roundToInt().coerceIn(top + 1, bitmapHeight)
        outRect.set(left, top, right, bottom)
        return true
    }

    fun computeFullImageLocalRect(
        item: CollagePhotoItem,
        photoW: Float,
        photoH: Float,
        outRect: RectF
    ) {
        val crop = sanitizeCropRect(item)
        val fullW = photoW / crop.width
        val fullH = photoH / crop.height
        val fullLeft = -photoW * 0.5f - crop.left * fullW
        val fullTop = -photoH * 0.5f - crop.top * fullH
        outRect.set(fullLeft, fullTop, fullLeft + fullW, fullTop + fullH)
    }

    /**
     * Applies a screen-space drag delta `(screenDeltaX, screenDeltaY)` on [handle] to [startItem]
     * under viewport zoom [viewScale], keeping the uncropped source image anchored in place on
     * the canvas while updating `cropLeft/Top/Right/Bottom`, `centerX/Y`, and `widthNorm`.
     */
    fun applyRectCropDrag(
        startItem: CollagePhotoItem,
        handle: RectCropHandle,
        screenDeltaX: Float,
        screenDeltaY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        viewScale: Float = 1f
    ): CollagePhotoItem {
        if (!screenDeltaX.isFinite() || !screenDeltaY.isFinite() ||
            !canvasWidth.isFinite() || !canvasHeight.isFinite() ||
            canvasWidth <= 0f || canvasHeight <= 0f ||
            !viewScale.isFinite() || viewScale <= 0f
        ) {
            return startItem
        }
        val canvasDx = screenDeltaX / viewScale
        val canvasDy = screenDeltaY / viewScale
        val rad = Math.toRadians(startItem.rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val localDx = canvasDx * cosR + canvasDy * sinR
        val localDy = -canvasDx * sinR + canvasDy * cosR

        val startCrop = sanitizeCropRect(startItem)
        val startGeom = computePhotoGeometry(startItem, canvasWidth, canvasHeight)
        val fullW = (startGeom.photoW / startCrop.width).coerceAtLeast(1f)
        val fullH = (startGeom.photoH / startCrop.height).coerceAtLeast(1f)
        val dNormX = localDx / fullW
        val dNormY = localDy / fullH

        var nextL = startCrop.left
        var nextT = startCrop.top
        var nextR = startCrop.right
        var nextB = startCrop.bottom

        when (handle) {
            RectCropHandle.LEFT -> {
                nextL = (startCrop.left + dNormX).coerceIn(0f, startCrop.right - MIN_CROP_SPAN)
            }
            RectCropHandle.RIGHT -> {
                nextR = (startCrop.right + dNormX).coerceIn(startCrop.left + MIN_CROP_SPAN, 1f)
            }
            RectCropHandle.TOP -> {
                nextT = (startCrop.top + dNormY).coerceIn(0f, startCrop.bottom - MIN_CROP_SPAN)
            }
            RectCropHandle.BOTTOM -> {
                nextB = (startCrop.bottom + dNormY).coerceIn(startCrop.top + MIN_CROP_SPAN, 1f)
            }
            RectCropHandle.TOP_LEFT -> {
                nextL = (startCrop.left + dNormX).coerceIn(0f, startCrop.right - MIN_CROP_SPAN)
                nextT = (startCrop.top + dNormY).coerceIn(0f, startCrop.bottom - MIN_CROP_SPAN)
            }
            RectCropHandle.TOP_RIGHT -> {
                nextR = (startCrop.right + dNormX).coerceIn(startCrop.left + MIN_CROP_SPAN, 1f)
                nextT = (startCrop.top + dNormY).coerceIn(0f, startCrop.bottom - MIN_CROP_SPAN)
            }
            RectCropHandle.BOTTOM_LEFT -> {
                nextL = (startCrop.left + dNormX).coerceIn(0f, startCrop.right - MIN_CROP_SPAN)
                nextB = (startCrop.bottom + dNormY).coerceIn(startCrop.top + MIN_CROP_SPAN, 1f)
            }
            RectCropHandle.BOTTOM_RIGHT -> {
                nextR = (startCrop.right + dNormX).coerceIn(startCrop.left + MIN_CROP_SPAN, 1f)
                nextB = (startCrop.bottom + dNormY).coerceIn(startCrop.top + MIN_CROP_SPAN, 1f)
            }
        }

        val nextPhotoW = fullW * (nextR - nextL)
        val nextWidthNorm = (nextPhotoW / canvasWidth).coerceIn(MIN_CROPPED_WIDTH_NORM, MAX_PHOTO_WIDTH_NORM)
        val localCenterShiftX = ((nextL + nextR) - (startCrop.left + startCrop.right)) * 0.5f * fullW
        val localCenterShiftY = ((nextT + nextB) - (startCrop.top + startCrop.bottom)) * 0.5f * fullH
        val canvasShiftX = localCenterShiftX * cosR - localCenterShiftY * sinR
        val canvasShiftY = localCenterShiftX * sinR + localCenterShiftY * cosR
        val nextCx = startItem.centerX + canvasShiftX / canvasWidth
        val nextCy = startItem.centerY + canvasShiftY / canvasHeight

        val nextCrop = NormalizedCropRect(
            left = nextL,
            top = nextT,
            right = nextR,
            bottom = nextB
        )
        var nextCropShape = startItem.cropShape
        var nextCropPolygon = startItem.cropPolygon
        var nextPreservePolygonInactive = startItem.preservePolygonInactive
        if (hasValidCropPolygonData(startItem)) {
            val remappedPolygon = remapAndClipPolygonForCrop(
                polygon = startItem.cropPolygon!!,
                fromCrop = startCrop,
                toCrop = nextCrop,
                minArea = MIN_CLIPPED_POLYGON_AREA
            )
            if (remappedPolygon != null) {
                nextCropPolygon = remappedPolygon
            } else {
                nextCropPolygon = null
                nextPreservePolygonInactive = false
                if (hasValidFreehandPolygon(startItem)) {
                    nextCropShape = CROP_SHAPE_RECT
                }
            }
        }
        val nextCutoutHoles = if (startItem.cutoutHoles.isNotEmpty()) {
            remapAndClipCutoutHoles(
                holes = startItem.cutoutHoles,
                fromCrop = startCrop,
                toCrop = nextCrop,
                minArea = MIN_CLIPPED_POLYGON_AREA
            )
        } else {
            startItem.cutoutHoles
        }

        return startItem.copy(
            centerX = nextCx,
            centerY = nextCy,
            widthNorm = nextWidthNorm,
            cropShape = nextCropShape,
            cropPolygon = nextCropPolygon,
            preservePolygonInactive = nextPreservePolygonInactive,
            cropLeft = nextL,
            cropTop = nextT,
            cropRight = nextR,
            cropBottom = nextB,
            cutoutHoles = nextCutoutHoles
        )
    }

    /**
     * Applies a discrete accessibility crop adjustment of [stepNorm] along [handle] (either
     * shrinking [inward] or expanding outward) by delegating to [applyRectCropDrag] so rotation,
     * clamping, anchor stability, and polygon/cutout-hole remapping stay 100% consistent.
     */
    fun applyRectCropAccessibilityStep(
        item: CollagePhotoItem,
        handle: RectCropHandle,
        inward: Boolean,
        canvasWidth: Float,
        canvasHeight: Float,
        stepNorm: Float = ACCESSIBILITY_CROP_STEP
    ): CollagePhotoItem {
        if (!canvasWidth.isFinite() || !canvasHeight.isFinite() ||
            canvasWidth <= 0f || canvasHeight <= 0f ||
            !stepNorm.isFinite() || stepNorm <= 0f
        ) {
            return item
        }
        val startCrop = sanitizeCropRect(item)
        val startGeom = computePhotoGeometry(item, canvasWidth, canvasHeight)
        val fullW = (startGeom.photoW / startCrop.width).coerceAtLeast(1f)
        val fullH = (startGeom.photoH / startCrop.height).coerceAtLeast(1f)
        val dir = if (inward) 1f else -1f
        val (signX, signY) = when (handle) {
            RectCropHandle.LEFT -> dir to 0f
            RectCropHandle.RIGHT -> -dir to 0f
            RectCropHandle.TOP -> 0f to dir
            RectCropHandle.BOTTOM -> 0f to -dir
            RectCropHandle.TOP_LEFT -> dir to dir
            RectCropHandle.TOP_RIGHT -> -dir to dir
            RectCropHandle.BOTTOM_LEFT -> dir to -dir
            RectCropHandle.BOTTOM_RIGHT -> -dir to -dir
        }
        val localDx = signX * stepNorm * fullW
        val localDy = signY * stepNorm * fullH
        val rad = Math.toRadians(item.rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val screenDx = localDx * cosR - localDy * sinR
        val screenDy = localDx * sinR + localDy * cosR
        return applyRectCropDrag(
            startItem = item,
            handle = handle,
            screenDeltaX = screenDx,
            screenDeltaY = screenDy,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            viewScale = 1f
        )
    }

    /**
     * Remaps a normalized `[0..1] x [0..1]` polygon from [fromCrop] local space into [toCrop]
     * local space via full-image coordinates and clips it to `[0f, 1f] x [0f, 1f]` using
     * Sutherland-Hodgman polygon clipping. Returns `null` if fewer than 3 vertices remain or the
     * clipped area falls below [minArea].
     */
    fun remapAndClipPolygonForCrop(
        polygon: List<NormalizedPoint>,
        fromCrop: NormalizedCropRect,
        toCrop: NormalizedCropRect,
        minArea: Float = MIN_CLIPPED_POLYGON_AREA
    ): List<NormalizedPoint>? {
        if (polygon.size < 3) return null
        val fromW = fromCrop.width
        val fromH = fromCrop.height
        val toW = toCrop.width
        val toH = toCrop.height
        if (!fromW.isFinite() || !fromH.isFinite() || !toW.isFinite() || !toH.isFinite() ||
            fromW <= 1e-6f || fromH <= 1e-6f || toW <= 1e-6f || toH <= 1e-6f
        ) {
            return null
        }

        val mapped = ArrayList<NormalizedPoint>(polygon.size)
        for (pt in polygon) {
            if (!pt.x.isFinite() || !pt.y.isFinite()) continue
            val fullX = fromCrop.left + pt.x.coerceIn(0f, 1f) * fromW
            val fullY = fromCrop.top + pt.y.coerceIn(0f, 1f) * fromH
            val nx = ((fullX - toCrop.left) / toW)
            val ny = ((fullY - toCrop.top) / toH)
            if (nx.isFinite() && ny.isFinite()) {
                mapped.add(NormalizedPoint(nx, ny))
            }
        }
        if (mapped.size < 3) return null

        var clipped: List<NormalizedPoint> = mapped
        clipped = clipPolygonHalfPlane(clipped, axisX = true, minBound = true, limit = 0f)
        if (clipped.size < 3) return null
        clipped = clipPolygonHalfPlane(clipped, axisX = true, minBound = false, limit = 1f)
        if (clipped.size < 3) return null
        clipped = clipPolygonHalfPlane(clipped, axisX = false, minBound = true, limit = 0f)
        if (clipped.size < 3) return null
        clipped = clipPolygonHalfPlane(clipped, axisX = false, minBound = false, limit = 1f)
        if (clipped.size < 3) return null

        val deduped = ArrayList<NormalizedPoint>(clipped.size)
        for (pt in clipped) {
            val clamped = NormalizedPoint(pt.x.coerceIn(0f, 1f), pt.y.coerceIn(0f, 1f))
            val prev = deduped.lastOrNull()
            if (prev == null ||
                (clamped.x - prev.x) * (clamped.x - prev.x) +
                (clamped.y - prev.y) * (clamped.y - prev.y) > 1e-10f
            ) {
                deduped.add(clamped)
            }
        }
        if (deduped.size >= 2) {
            val first = deduped.first()
            val last = deduped.last()
            if ((first.x - last.x) * (first.x - last.x) +
                (first.y - last.y) * (first.y - last.y) <= 1e-10f
            ) {
                deduped.removeAt(deduped.lastIndex)
            }
        }
        if (deduped.size < 3) return null

        var area2 = 0.0
        for (i in deduped.indices) {
            val a = deduped[i]
            val b = deduped[(i + 1) % deduped.size]
            area2 += a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble()
        }
        val area = (abs(area2) * 0.5).toFloat()
        if (!area.isFinite() || area < minArea) return null
        return deduped
    }

    /**
     * Remaps and clips every polygon in [holes] from [fromCrop] into [toCrop], discarding any
     * hole that becomes degenerate (`< 3` vertices or area `< minArea`).
     */
    fun remapAndClipCutoutHoles(
        holes: List<List<NormalizedPoint>>,
        fromCrop: NormalizedCropRect,
        toCrop: NormalizedCropRect,
        minArea: Float = MIN_CLIPPED_POLYGON_AREA
    ): List<List<NormalizedPoint>> {
        if (holes.isEmpty()) return emptyList()
        val result = ArrayList<List<NormalizedPoint>>(holes.size)
        for (hole in holes) {
            val remapped = remapAndClipPolygonForCrop(hole, fromCrop, toCrop, minArea)
            if (remapped != null) {
                result.add(remapped)
            }
        }
        return result
    }

    private fun clipPolygonHalfPlane(
        input: List<NormalizedPoint>,
        axisX: Boolean,
        minBound: Boolean,
        limit: Float
    ): List<NormalizedPoint> {
        if (input.isEmpty()) return emptyList()
        fun isInside(pt: NormalizedPoint): Boolean {
            val v = if (axisX) pt.x else pt.y
            return if (minBound) v >= limit else v <= limit
        }
        fun intersect(s: NormalizedPoint, e: NormalizedPoint): NormalizedPoint {
            return if (axisX) {
                val dx = (e.x - s.x).toDouble()
                val t = if (abs(dx) < 1e-12) 0.0 else ((limit - s.x).toDouble() / dx).coerceIn(0.0, 1.0)
                val iy = (s.y.toDouble() + t * (e.y - s.y).toDouble()).toFloat()
                NormalizedPoint(limit, iy)
            } else {
                val dy = (e.y - s.y).toDouble()
                val t = if (abs(dy) < 1e-12) 0.0 else ((limit - s.y).toDouble() / dy).coerceIn(0.0, 1.0)
                val ix = (s.x.toDouble() + t * (e.x - s.x).toDouble()).toFloat()
                NormalizedPoint(ix, limit)
            }
        }
        val output = ArrayList<NormalizedPoint>(input.size + 2)
        var s = input.last()
        var sInside = isInside(s)
        for (e in input) {
            val eInside = isInside(e)
            when {
                sInside && eInside -> output.add(e)
                sInside && !eInside -> output.add(intersect(s, e))
                !sInside && eInside -> {
                    output.add(intersect(s, e))
                    output.add(e)
                }
            }
            s = e
            sInside = eInside
        }
        return output
    }

    /**
     * Restores [item] to full uncropped bounds `(0, 0, 1, 1)` while expanding its frame in place
     * back to the original uncropped footprint on the canvas and remapping any freehand polygon
     * and cutout holes into full-image normalized coordinates.
     */
    fun resetRectCrop(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): CollagePhotoItem {
        val crop = sanitizeCropRect(item)
        if (!crop.isCropped) {
            return item.copy(cropLeft = 0f, cropTop = 0f, cropRight = 1f, cropBottom = 1f)
        }
        val fullCrop = NormalizedCropRect(0f, 0f, 1f, 1f)
        var nextCropShape = item.cropShape
        var nextCropPolygon = item.cropPolygon
        var nextPreservePolygonInactive = item.preservePolygonInactive
        if (hasValidCropPolygonData(item)) {
            val remappedPolygon = remapAndClipPolygonForCrop(
                polygon = item.cropPolygon!!,
                fromCrop = crop,
                toCrop = fullCrop,
                minArea = MIN_RESET_POLYGON_AREA
            )
            if (remappedPolygon != null) {
                nextCropPolygon = remappedPolygon
            } else {
                nextCropPolygon = null
                nextPreservePolygonInactive = false
                if (hasValidFreehandPolygon(item)) {
                    nextCropShape = CROP_SHAPE_RECT
                }
            }
        }
        val nextCutoutHoles = if (item.cutoutHoles.isNotEmpty()) {
            remapAndClipCutoutHoles(
                holes = item.cutoutHoles,
                fromCrop = crop,
                toCrop = fullCrop,
                minArea = MIN_RESET_POLYGON_AREA
            )
        } else {
            item.cutoutHoles
        }
        if (!canvasWidth.isFinite() || !canvasHeight.isFinite() || canvasWidth <= 0f || canvasHeight <= 0f) {
            return item.copy(
                cropShape = nextCropShape,
                cropPolygon = nextCropPolygon,
                preservePolygonInactive = nextPreservePolygonInactive,
                cropLeft = 0f,
                cropTop = 0f,
                cropRight = 1f,
                cropBottom = 1f,
                cutoutHoles = nextCutoutHoles
            )
        }
        val geom = computePhotoGeometry(item, canvasWidth, canvasHeight)
        val fullW = geom.photoW / crop.width
        val fullH = geom.photoH / crop.height
        val localShiftX = (0.5f - (crop.left + crop.right) * 0.5f) * fullW
        val localShiftY = (0.5f - (crop.top + crop.bottom) * 0.5f) * fullH
        val rad = Math.toRadians(item.rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val canvasShiftX = localShiftX * cosR - localShiftY * sinR
        val canvasShiftY = localShiftX * sinR + localShiftY * cosR

        val maxWidthNorm = computeMaxWidthNorm(item.aspectRatio, canvasWidth, canvasHeight)
        val restoredWidthNorm = (fullW / canvasWidth).coerceIn(MIN_FIT_WIDTH_NORM, maxWidthNorm)
        val bounds = computeCenterBounds(restoredWidthNorm, item.aspectRatio, canvasWidth, canvasHeight)
        val restoredCx = (item.centerX + canvasShiftX / canvasWidth).coerceIn(bounds.left, bounds.right)
        val restoredCy = (item.centerY + canvasShiftY / canvasHeight).coerceIn(bounds.top, bounds.bottom)
        return item.copy(
            centerX = restoredCx,
            centerY = restoredCy,
            widthNorm = restoredWidthNorm,
            cropShape = nextCropShape,
            cropPolygon = nextCropPolygon,
            preservePolygonInactive = nextPreservePolygonInactive,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 1f,
            cropBottom = 1f,
            cutoutHoles = nextCutoutHoles
        )
    }

    fun hasValidCropPolygonData(item: CollagePhotoItem): Boolean {
        val poly = item.cropPolygon ?: return false
        var validCount = 0
        for (pt in poly) {
            if (pt.x.isFinite() && pt.y.isFinite()) {
                validCount++
                if (validCount >= 3) return true
            }
        }
        return false
    }

    /**
     * Returns true when [item] should actively render with freehand polygon clipping:
     * - Explicit [CROP_SHAPE_FREEHAND_POLYGON] with a valid polygon, OR
     * - Legacy historical items stored with `cropShape == "RECT"` and a valid `cropPolygon`
     *   before `FREEHAND_POLYGON` existed (`preservePolygonInactive == false`).
     */
    fun hasValidFreehandPolygon(item: CollagePhotoItem): Boolean {
        if (!hasValidCropPolygonData(item)) return false
        return item.cropShape == CROP_SHAPE_FREEHAND_POLYGON ||
            (item.cropShape == CROP_SHAPE_RECT && !item.preservePolygonInactive)
    }

    fun hasValidCutoutHoles(item: CollagePhotoItem): Boolean {
        if (item.cutoutHoles.isEmpty()) return false
        for (hole in item.cutoutHoles) {
            var validCount = 0
            for (pt in hole) {
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    validCount++
                    if (validCount >= 3) return true
                }
            }
        }
        return false
    }

    /**
     * Returns true when normalized photo-local coordinate ([localU], [localV]) lies inside
     * any valid polygon in [item.cutoutHoles].
     */
    fun isPointInsideAnyCutoutHole(
        item: CollagePhotoItem,
        localU: Float,
        localV: Float
    ): Boolean {
        if (item.cutoutHoles.isEmpty() || !localU.isFinite() || !localV.isFinite()) return false
        for (hole in item.cutoutHoles) {
            if (hole.size < 3) continue
            var validCount = 0
            var minU = Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (pt in hole) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                val ux = pt.x.coerceIn(0f, 1f)
                val vy = pt.y.coerceIn(0f, 1f)
                if (ux < minU) minU = ux
                if (vy < minV) minV = vy
                if (ux > maxU) maxU = ux
                if (vy > maxV) maxV = vy
                validCount++
            }
            if (validCount < 3) continue
            if (localU < minU || localU > maxU || localV < minV || localV > maxV) continue

            val xs = FloatArray(validCount)
            val ys = FloatArray(validCount)
            var idx = 0
            for (pt in hole) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                xs[idx] = pt.x.coerceIn(0f, 1f)
                ys[idx] = pt.y.coerceIn(0f, 1f)
                idx++
            }
            var inside = false
            var j = validCount - 1
            for (i in 0 until validCount) {
                val xi = xs[i]
                val yi = ys[i]
                val xj = xs[j]
                val yj = ys[j]
                val intersects = ((yi > localV) != (yj > localV)) &&
                    (localU < (xj - xi) * (localV - yi) / ((yj - yi).takeIf { it != 0f } ?: 1e-6f) + xi)
                if (intersects) inside = !inside
                j = i
            }
            if (inside) return true
        }
        return false
    }

    /**
     * Populates [outPath] with the union of all valid [item.cutoutHoles] polygons in photo-local
     * pixel coordinates (`[-photoW/2, +photoW/2] x [-photoH/2, +photoH/2]`). Each contour is
     * normalized to consistent clockwise winding so overlapping holes union cleanly under
     * [Path.FillType.WINDING].
     */
    fun buildCutoutHolesPath(
        item: CollagePhotoItem,
        photoW: Float,
        photoH: Float,
        outPath: Path,
        originX: Float = -photoW * 0.5f,
        originY: Float = -photoH * 0.5f
    ): Boolean {
        outPath.reset()
        outPath.fillType = Path.FillType.WINDING
        if (item.cutoutHoles.isEmpty() || !photoW.isFinite() || !photoH.isFinite() || photoW <= 0f || photoH <= 0f) {
            return false
        }
        var addedAny = false
        for (hole in item.cutoutHoles) {
            if (hole.size < 3) continue
            val xs = ArrayList<Float>(hole.size)
            val ys = ArrayList<Float>(hole.size)
            for (pt in hole) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                xs.add(originX + pt.x.coerceIn(0f, 1f) * photoW)
                ys.add(originY + pt.y.coerceIn(0f, 1f) * photoH)
            }
            val n = xs.size
            if (n < 3) continue
            // Normalize contour winding to positive signed area in screen coordinates (CW)
            // so overlapping holes always union under FillType.WINDING instead of canceling.
            var signedArea2 = 0.0
            for (i in 0 until n) {
                val j = (i + 1) % n
                signedArea2 += xs[i].toDouble() * ys[j].toDouble() - xs[j].toDouble() * ys[i].toDouble()
            }
            if (kotlin.math.abs(signedArea2) < 1e-4) continue
            if (signedArea2 > 0.0) {
                outPath.moveTo(xs[0], ys[0])
                for (i in 1 until n) {
                    outPath.lineTo(xs[i], ys[i])
                }
            } else {
                outPath.moveTo(xs[n - 1], ys[n - 1])
                for (i in n - 2 downTo 0) {
                    outPath.lineTo(xs[i], ys[i])
                }
            }
            outPath.close()
            addedAny = true
        }
        if (!addedAny) {
            outPath.reset()
        }
        return addedAny
    }

    fun hasPolaroidBorder(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): Boolean {
        return item.borderStyle == BORDER_STYLE_POLAROID &&
            !isPhotoCoveringPage(item, canvasWidth, canvasHeight)
    }

    /**
     * Non-destructively cycles crop shape while preserving any saved `cropPolygon`.
     * When a valid `cropPolygon` exists, cycles across:
     * `FREEHAND_POLYGON -> RECT -> ROUNDED -> FREEHAND_OVAL -> FREEHAND_POLYGON`.
     * Otherwise cycles across `RECT -> ROUNDED -> FREEHAND_OVAL -> RECT`.
     */
    fun cycleCropShape(item: CollagePhotoItem): CollagePhotoItem {
        val hasSavedPolygon = hasValidCropPolygonData(item)
        if (hasSavedPolygon) {
            if (hasValidFreehandPolygon(item)) {
                return item.copy(
                    cropShape = CROP_SHAPE_RECT,
                    preservePolygonInactive = true
                )
            }
            return when (item.cropShape) {
                CROP_SHAPE_RECT -> item.copy(
                    cropShape = CROP_SHAPE_ROUNDED,
                    preservePolygonInactive = true
                )
                CROP_SHAPE_ROUNDED -> item.copy(
                    cropShape = CROP_SHAPE_FREEHAND_OVAL,
                    preservePolygonInactive = true
                )
                CROP_SHAPE_FREEHAND_OVAL -> item.copy(
                    cropShape = CROP_SHAPE_FREEHAND_POLYGON,
                    preservePolygonInactive = false
                )
                else -> item.copy(
                    cropShape = CROP_SHAPE_RECT,
                    preservePolygonInactive = true
                )
            }
        }
        val nextShape = when (item.cropShape) {
            CROP_SHAPE_RECT -> CROP_SHAPE_ROUNDED
            CROP_SHAPE_ROUNDED -> CROP_SHAPE_FREEHAND_OVAL
            else -> CROP_SHAPE_RECT
        }
        return item.copy(cropShape = nextShape)
    }

    fun toggleBorderStyle(item: CollagePhotoItem): CollagePhotoItem {
        val nextStyle = if (item.borderStyle == BORDER_STYLE_POLAROID) {
            BORDER_STYLE_NONE
        } else {
            BORDER_STYLE_POLAROID
        }
        return item.copy(borderStyle = nextStyle)
    }

    /**
     * Inverse-transform geometric hit-test for a single [CollagePhotoItem] in canvas pixel space.
     * Supports arbitrary rotation, Polaroid vs borderless frames, oval crop, and freehand polygons.
     */
    fun isPointInsidePhoto(
        item: CollagePhotoItem,
        canvasX: Float,
        canvasY: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): Boolean {
        if (!canvasX.isFinite() || !canvasY.isFinite() ||
            !canvasWidth.isFinite() || !canvasHeight.isFinite() ||
            canvasWidth <= 0f || canvasHeight <= 0f
        ) {
            return false
        }
        val geom = computePhotoGeometry(item, canvasWidth, canvasHeight)
        if (geom.photoW <= 0f || geom.photoH <= 0f) return false

        val dx = canvasX - geom.cx
        val dy = canvasY - geom.cy
        val rad = Math.toRadians(-item.rotationDeg.toDouble())
        val cosR = kotlin.math.cos(rad).toFloat()
        val sinR = kotlin.math.sin(rad).toFloat()
        val localX = dx * cosR - dy * sinR
        val localY = dx * sinR + dy * cosR

        if (item.cutoutHoles.isNotEmpty()) {
            val localU = (localX / geom.photoW) + 0.5f
            val localV = (localY / geom.photoH) + 0.5f
            if (isPointInsideAnyCutoutHole(item, localU, localV)) {
                return false
            }
        }

        if (hasValidFreehandPolygon(item)) {
            if (!geom.outerRect.contains(localX, localY)) return false
            val poly = item.cropPolygon ?: return false
            val halfW = geom.photoW * 0.5f
            val halfH = geom.photoH * 0.5f
            val vertsX = FloatArray(poly.size)
            val vertsY = FloatArray(poly.size)
            var count = 0
            for (pt in poly) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                vertsX[count] = -halfW + pt.x.coerceIn(0f, 1f) * geom.photoW
                vertsY[count] = -halfH + pt.y.coerceIn(0f, 1f) * geom.photoH
                count++
            }
            if (count < 3) return false
            var inside = false
            var j = count - 1
            for (i in 0 until count) {
                val xi = vertsX[i]
                val yi = vertsY[i]
                val xj = vertsX[j]
                val yj = vertsY[j]
                val intersects = ((yi > localY) != (yj > localY)) &&
                    (localX < (xj - xi) * (localY - yi) / ((yj - yi).takeIf { it != 0f } ?: 1e-6f) + xi)
                if (intersects) inside = !inside
                j = i
            }
            if (inside) return true
            if (geom.border > 0f) {
                val maxDistSq = geom.border * geom.border
                var prev = count - 1
                for (curr in 0 until count) {
                    if (pointToSegmentDistanceSq(
                            px = localX,
                            py = localY,
                            ax = vertsX[prev],
                            ay = vertsY[prev],
                            bx = vertsX[curr],
                            by = vertsY[curr]
                        ) <= maxDistSq
                    ) {
                        return true
                    }
                    prev = curr
                }
            }
            return false
        }

        val hitRect = if (hasPolaroidBorder(item, canvasWidth, canvasHeight)) {
            geom.outerRect
        } else {
            geom.innerRect
        }
        if (item.cropShape == CROP_SHAPE_FREEHAND_OVAL) {
            val rx = hitRect.width() * 0.5f
            val ry = hitRect.height() * 0.5f
            if (rx <= 0f || ry <= 0f) return false
            val nx = (localX - hitRect.centerX()) / rx
            val ny = (localY - hitRect.centerY()) / ry
            return nx * nx + ny * ny <= 1f
        }
        return hitRect.contains(localX, localY)
    }

    /**
     * Top-to-bottom z-order photo hit-test in canvas pixel space.
     * Returns the topmost [CollagePhotoItem] containing `(canvasX, canvasY)`, or `null`.
     */
    fun hitTestPhoto(
        photos: List<CollagePhotoItem>,
        canvasX: Float,
        canvasY: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): CollagePhotoItem? {
        if (photos.isEmpty()) return null
        for (index in photos.lastIndex downTo 0) {
            val candidate = photos[index]
            if (isPointInsidePhoto(candidate, canvasX, canvasY, canvasWidth, canvasHeight)) {
                return candidate
            }
        }
        return null
    }

    private fun pointToSegmentDistanceSq(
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
        if (abLenSq <= 1e-8f) {
            val dx = px - ax
            val dy = py - ay
            return dx * dx + dy * dy
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0f, 1f)
        val projX = ax + t * abx
        val projY = ay + t * aby
        val dx = px - projX
        val dy = py - projY
        return dx * dx + dy * dy
    }

    /**
     * Populates [outPath] with [item]'s freehand crop polygon in photo-local pixel coordinates
     * matching `innerRect` (`[-photoW/2, +photoW/2] x [-photoH/2, +photoH/2]`).
     * Returns true if at least 3 finite vertices were added.
     */
    fun buildFreehandClipPath(
        item: CollagePhotoItem,
        photoW: Float,
        photoH: Float,
        outPath: Path
    ): Boolean = buildFreehandPolygonPathAtOrigin(
        item = item,
        photoW = photoW,
        photoH = photoH,
        originX = -photoW * 0.5f,
        originY = -photoH * 0.5f,
        outPath = outPath
    )

    private fun buildFreehandPolygonPathAtOrigin(
        item: CollagePhotoItem,
        photoW: Float,
        photoH: Float,
        originX: Float,
        originY: Float,
        outPath: Path
    ): Boolean {
        outPath.reset()
        val poly = item.cropPolygon ?: return false
        if (poly.size < 3 || !photoW.isFinite() || !photoH.isFinite() || photoW <= 0f || photoH <= 0f) {
            return false
        }
        var started = false
        var count = 0
        for (pt in poly) {
            if (!pt.x.isFinite() || !pt.y.isFinite()) continue
            val px = originX + pt.x.coerceIn(0f, 1f) * photoW
            val py = originY + pt.y.coerceIn(0f, 1f) * photoH
            if (!started) {
                outPath.moveTo(px, py)
                started = true
            } else {
                outPath.lineTo(px, py)
            }
            count++
        }
        if (count < 3) {
            outPath.reset()
            return false
        }
        outPath.close()
        return true
    }

    /**
     * Populates [outPath] with the exact outer contour of a freehand polygon photo.
     * When [outsetPx] > 0, expands the polygon outward with round joins matching the rendered
     * Polaroid sticker stroke (`strokeWidth = outsetPx * 2f`, `Join.ROUND`) unioned with the
     * interior so selection overlays align 1:1 with the visible white sticker silhouette.
     */
    fun buildFreehandOutlinePath(
        item: CollagePhotoItem,
        photoW: Float,
        photoH: Float,
        outsetPx: Float,
        outPath: Path,
        originX: Float = -photoW * 0.5f,
        originY: Float = -photoH * 0.5f
    ): Boolean {
        val basePath = Path()
        if (!buildFreehandPolygonPathAtOrigin(item, photoW, photoH, originX, originY, basePath)) {
            outPath.reset()
            return false
        }
        if (!outsetPx.isFinite() || outsetPx <= 0.01f) {
            outPath.set(basePath)
            return true
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = outsetPx * 2f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val strokeOutline = Path()
        val generated = strokePaint.getFillPath(basePath, strokeOutline)
        if (!generated || strokeOutline.isEmpty) {
            outPath.set(basePath)
            return true
        }
        outPath.reset()
        if (!outPath.op(basePath, strokeOutline, Path.Op.UNION) || outPath.isEmpty) {
            outPath.set(basePath)
        }
        return true
    }

    fun sanitizeAspectRatio(aspectRatio: Float): Float {
        if (!aspectRatio.isFinite() || aspectRatio <= 0f) return 1.0f
        return aspectRatio.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
    }

    /**
     * Computes normalized width (`widthNorm`) for center-crop Fill Page (铺满页面):
     * preserves original aspect ratio with zero blank margins and zero stretching.
     */
    fun computeFillPageWidthNorm(
        photoAspectRatio: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): Float {
        if (!canvasWidth.isFinite() || !canvasHeight.isFinite() || canvasWidth <= 0f || canvasHeight <= 0f) {
            return 1.0f
        }
        val safePhotoAspect = sanitizeAspectRatio(photoAspectRatio).toDouble()
        val canvasAspect = canvasWidth.toDouble() / canvasHeight.toDouble()
        return maxOf(1.0, safePhotoAspect / canvasAspect).toFloat().coerceAtMost(MAX_PHOTO_WIDTH_NORM)
    }

    /**
     * Computes normalized width (`widthNorm`) for center-fit Fit Page (适应页面):
     * displays the entire photo centered inside the page with zero cropping and zero stretching.
     */
    fun computeFitPageWidthNorm(
        photoAspectRatio: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): Float {
        if (!canvasWidth.isFinite() || !canvasHeight.isFinite() || canvasWidth <= 0f || canvasHeight <= 0f) {
            return 1.0f
        }
        val safePhotoAspect = sanitizeAspectRatio(photoAspectRatio).toDouble()
        val canvasAspect = canvasWidth.toDouble() / canvasHeight.toDouble()
        return minOf(1.0, safePhotoAspect / canvasAspect).toFloat().coerceIn(MIN_FIT_WIDTH_NORM, 1.0f)
    }

    /**
     * Returns a copy of [item] centered, unrotated, rectangular, and proportionally scaled to fill the entire page.
     */
    fun computeFillPageItem(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): CollagePhotoItem {
        val fillWidthNorm = computeFillPageWidthNorm(effectiveAspectRatio(item), canvasWidth, canvasHeight)
        return item.copy(
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = fillWidthNorm,
            rotationDeg = 0f,
            cropShape = CROP_SHAPE_RECT,
            cropPolygon = null,
            preservePolygonInactive = false
        )
    }

    /**
     * Returns a copy of [item] centered, unrotated, rectangular, and proportionally fitted inside the page without cropping.
     */
    fun computeFitPageItem(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): CollagePhotoItem {
        val fitWidthNorm = computeFitPageWidthNorm(effectiveAspectRatio(item), canvasWidth, canvasHeight)
        return item.copy(
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = fitWidthNorm,
            rotationDeg = 0f,
            cropShape = CROP_SHAPE_RECT,
            cropPolygon = null,
            preservePolygonInactive = false
        )
    }

    /**
     * Computes the maximum allowed `widthNorm` during interactive pinch-zoom so wide/tall images
     * can always fill the page and be zoomed further to adjust crop focus without truncation.
     */
    fun computeMaxWidthNorm(
        photoAspectRatio: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): Float {
        val fillNorm = computeFillPageWidthNorm(photoAspectRatio, canvasWidth, canvasHeight)
        return maxOf(MAX_BASE_PHOTO_WIDTH_NORM, fillNorm * 2.5f).coerceAtMost(MAX_PHOTO_WIDTH_NORM)
    }

    /**
     * Computes safe normalized center bounds `[left=minCx, top=minCy, right=maxCx, bottom=maxCy]`
     * so small photos stay within `[0.05, 0.95]` while oversized/filled photos can pan freely
     * across their entire image extent to adjust crop focal position without getting lost offscreen.
     */
    fun computeCenterBounds(
        widthNorm: Float,
        photoAspectRatio: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): RectF {
        val safeWidthNorm = if (widthNorm.isFinite() && widthNorm > 0f) widthNorm else MIN_PHOTO_WIDTH_NORM
        val safePhotoAspect = sanitizeAspectRatio(photoAspectRatio)
        val canvasAspect = if (canvasWidth.isFinite() && canvasHeight.isFinite() && canvasWidth > 0f && canvasHeight > 0f) {
            canvasWidth / canvasHeight
        } else {
            1.0f
        }
        val halfW = safeWidthNorm * 0.5f
        val halfH = (safeWidthNorm * canvasAspect / safePhotoAspect) * 0.5f
        val minCx = minOf(0.05f, 1.0f - halfW)
        val maxCx = maxOf(0.95f, halfW)
        val minCy = minOf(0.05f, 1.0f - halfH)
        val maxCy = maxOf(0.95f, halfH)
        return RectF(minCx, minCy, maxCx, maxCy)
    }

    /**
     * Returns true when [item] is rectangular, axis-aligned (0/90/180/270 deg), and its image bounds
     * completely cover `[0, 0, canvasWidth, canvasHeight]` within [tolerancePx].
     */
    fun isPhotoCoveringPage(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float,
        tolerancePx: Float = 1.0f
    ): Boolean {
        if (item.cropShape != CROP_SHAPE_RECT || hasValidFreehandPolygon(item) || hasValidCutoutHoles(item) || canvasWidth <= 0f || canvasHeight <= 0f) return false
        val normalizedRot = ((item.rotationDeg % 360f) + 360f) % 360f
        val is0Or180 = normalizedRot < 0.01f ||
            kotlin.math.abs(normalizedRot - 360f) < 0.01f ||
            kotlin.math.abs(normalizedRot - 180f) < 0.01f
        val is90Or270 = kotlin.math.abs(normalizedRot - 90f) < 0.01f ||
            kotlin.math.abs(normalizedRot - 270f) < 0.01f
        if (!is0Or180 && !is90Or270) return false

        val photoW = item.widthNorm * canvasWidth
        val photoH = photoW / effectiveAspectRatio(item)
        val cx = item.centerX * canvasWidth
        val cy = item.centerY * canvasHeight
        val halfW = if (is0Or180) photoW * 0.5f else photoH * 0.5f
        val halfH = if (is0Or180) photoH * 0.5f else photoW * 0.5f
        val left = cx - halfW
        val right = cx + halfW
        val top = cy - halfH
        val bottom = cy + halfH
        return left <= tolerancePx &&
            top <= tolerancePx &&
            right >= canvasWidth - tolerancePx &&
            bottom >= canvasHeight - tolerancePx
    }

    fun computePhotoGeometry(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): PhotoGeometry {
        val photoW = item.widthNorm * canvasWidth
        val photoH = photoW / effectiveAspectRatio(item)
        val cx = item.centerX * canvasWidth
        val cy = item.centerY * canvasHeight
        val isPolaroid = hasPolaroidBorder(item, canvasWidth, canvasHeight)
        val border = if (isPolaroid) photoW * 0.032f else 0f
        val bottomBorder = if (hasValidFreehandPolygon(item)) border else border * 2.0f
        val outerRect = RectF(
            -photoW * 0.5f - border,
            -photoH * 0.5f - border,
            photoW * 0.5f + border,
            photoH * 0.5f + bottomBorder
        )
        val innerRect = RectF(
            -photoW * 0.5f,
            -photoH * 0.5f,
            photoW * 0.5f,
            photoH * 0.5f
        )
        return PhotoGeometry(
            cx = cx,
            cy = cy,
            photoW = photoW,
            photoH = photoH,
            border = border,
            outerRect = outerRect,
            innerRect = innerRect
        )
    }

    /**
     * Computes screen-space position, dimensions, and exact rotation pivot matching
     * `DrawingSurfaceView`'s `translate(viewOffsetX, viewOffsetY)` + `scale(viewScale)` +
     * `translate(cx, cy)` + `rotate(rotationDeg)` with zero drift across pan and 400% zoom.
     */
    fun computeScreenTransform(
        item: CollagePhotoItem,
        containerWidth: Float,
        containerHeight: Float,
        viewScale: Float,
        viewOffsetX: Float,
        viewOffsetY: Float
    ): PhotoScreenTransform {
        val geom = computePhotoGeometry(item, containerWidth, containerHeight)
        val outerW = geom.outerRect.width().coerceAtLeast(1f)
        val outerH = geom.outerRect.height().coerceAtLeast(1f)
        val widthPx = outerW * viewScale
        val heightPx = outerH * viewScale
        val leftPx = (geom.cx + geom.outerRect.left) * viewScale + viewOffsetX
        val topPx = (geom.cy + geom.outerRect.top) * viewScale + viewOffsetY
        val pivotFractionX = (-geom.outerRect.left / outerW).coerceIn(0f, 1f)
        val pivotFractionY = (-geom.outerRect.top / outerH).coerceIn(0f, 1f)
        val isPolaroid = geom.border > 0f
        val cornerRadiusCanvas = when {
            hasValidFreehandPolygon(item) -> 0f
            item.cropShape == CROP_SHAPE_ROUNDED -> if (isPolaroid) geom.photoW * 0.08f else geom.photoW * 0.064f
            item.cropShape == CROP_SHAPE_FREEHAND_OVAL -> minOf(outerW, outerH) * 0.5f
            else -> if (isPolaroid) containerWidth * 0.006f else 0f
        }
        return PhotoScreenTransform(
            leftPx = leftPx,
            topPx = topPx,
            widthPx = widthPx,
            heightPx = heightPx,
            pivotFractionX = pivotFractionX,
            pivotFractionY = pivotFractionY,
            rotationDeg = item.rotationDeg,
            borderPx = geom.border * viewScale,
            cornerRadiusPx = cornerRadiusCanvas * viewScale
        )
    }

    /**
     * Computes the axis-aligned bounding box (AABB) in screen pixels enclosing the rotated
     * photo frame described by [transform].
     */
    fun computeScreenBounds(transform: PhotoScreenTransform): PhotoScreenBounds {
        val pivotX = transform.leftPx + transform.widthPx * transform.pivotFractionX
        val pivotY = transform.topPx + transform.heightPx * transform.pivotFractionY
        val rad = Math.toRadians(transform.rotationDeg.toDouble())
        val cosR = kotlin.math.cos(rad).toFloat()
        val sinR = kotlin.math.sin(rad).toFloat()

        val dxLeft = transform.leftPx - pivotX
        val dxRight = transform.leftPx + transform.widthPx - pivotX
        val dyTop = transform.topPx - pivotY
        val dyBottom = transform.topPx + transform.heightPx - pivotY

        val x0 = pivotX + dxLeft * cosR - dyTop * sinR
        val y0 = pivotY + dxLeft * sinR + dyTop * cosR
        val x1 = pivotX + dxRight * cosR - dyTop * sinR
        val y1 = pivotY + dxRight * sinR + dyTop * cosR
        val x2 = pivotX + dxRight * cosR - dyBottom * sinR
        val y2 = pivotY + dxRight * sinR + dyBottom * cosR
        val x3 = pivotX + dxLeft * cosR - dyBottom * sinR
        val y3 = pivotY + dxLeft * sinR + dyBottom * cosR

        return PhotoScreenBounds(
            leftPx = minOf(x0, x1, x2, x3),
            topPx = minOf(y0, y1, y2, y3),
            rightPx = maxOf(x0, x1, x2, x3),
            bottomPx = maxOf(y0, y1, y2, y3)
        )
    }

    fun computeScreenBounds(
        item: CollagePhotoItem,
        containerWidth: Float,
        containerHeight: Float,
        viewScale: Float,
        viewOffsetX: Float,
        viewOffsetY: Float
    ): PhotoScreenBounds = computeScreenBounds(
        computeScreenTransform(
            item = item,
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            viewScale = viewScale,
            viewOffsetX = viewOffsetX,
            viewOffsetY = viewOffsetY
        )
    )

    fun drawCollagePhotos(
        canvas: Canvas,
        photos: List<CollagePhotoItem>,
        width: Float,
        height: Float,
        drawShadow: Boolean = true,
        recycleAfterDraw: Boolean = false,
        scratch: RenderScratch? = null,
        cropGhostPhotoId: String? = null,
        bitmapProvider: (CollagePhotoItem) -> Bitmap?
    ) {
        if (photos.isEmpty() || width <= 0f || height <= 0f) return

        val state = scratch ?: RenderScratch()
        val framePaint = state.framePaint
        val stickerFramePaint = state.stickerFramePaint
        val bitmapPaint = state.bitmapPaint
        if (drawShadow) {
            val shadowRadius = width * 0.012f
            val shadowDy = width * 0.006f
            val shadowColor = Color.argb(52, 30, 24, 18)
            framePaint.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
            stickerFramePaint.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
        } else {
            framePaint.clearShadowLayer()
            stickerFramePaint.clearShadowLayer()
        }

        // Strictly clip collage photo layer to page boundaries so full-bleed / oversized photos
        // never bleed outside the paper sheet in live canvas, circular loupe, or offscreen export.
        val pageClipSave = canvas.save()
        canvas.clipRect(0f, 0f, width, height)
        try {
            for (item in photos) {
                val bmp = bitmapProvider(item) ?: continue
                if (bmp.isRecycled) continue

                val photoW = item.widthNorm * width
                val photoH = photoW / effectiveAspectRatio(item)
                val cx = item.centerX * width
                val cy = item.centerY * height
                val isPolaroid = hasPolaroidBorder(item, width, height)
                val border = if (isPolaroid) photoW * 0.032f else 0f
                val isFreehand = hasValidFreehandPolygon(item)
                val bottomBorder = if (isFreehand) border else border * 2.0f
                val hasCropSrc = computeSourceBitmapRect(item, bmp.width, bmp.height, state.srcRect)
                val srcRectOrNull = if (hasCropSrc) state.srcRect else null

                state.outerRect.set(
                    -photoW * 0.5f - border,
                    -photoH * 0.5f - border,
                    photoW * 0.5f + border,
                    photoH * 0.5f + bottomBorder
                )
                state.innerRect.set(
                    -photoW * 0.5f,
                    -photoH * 0.5f,
                    photoW * 0.5f,
                    photoH * 0.5f
                )

                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(item.rotationDeg)

                if (cropGhostPhotoId != null && cropGhostPhotoId == item.id && hasCropSrc) {
                    computeFullImageLocalRect(item, photoW, photoH, state.fullRect)
                    canvas.drawBitmap(bmp, null, state.fullRect, bitmapPaint)
                    canvas.drawRect(state.fullRect, state.ghostScrimPaint)
                }

                val hasCutoutHoles = buildCutoutHolesPath(item, photoW, photoH, state.holePath)
                val framePad = if (drawShadow) width * 0.03f + border * 2f else border * 2f + 2f

                fun drawFrameRespectingHoles(drawFrame: () -> Unit) {
                    if (!hasCutoutHoles) {
                        drawFrame()
                        return
                    }
                    state.frameCutoutClipPath.reset()
                    state.frameCutoutClipPath.addRect(
                        state.outerRect.left - framePad,
                        state.outerRect.top - framePad,
                        state.outerRect.right + framePad,
                        state.outerRect.bottom + framePad,
                        Path.Direction.CW
                    )
                    state.frameCutoutClipPath.op(state.holePath, Path.Op.DIFFERENCE)
                    val frameSave = canvas.save()
                    canvas.clipPath(state.frameCutoutClipPath)
                    drawFrame()
                    canvas.restoreToCount(frameSave)
                }

                when {
                    isFreehand && buildFreehandClipPath(item, photoW, photoH, state.clipPath) -> {
                        if (isPolaroid) {
                            stickerFramePaint.strokeWidth = border * 2f
                            drawFrameRespectingHoles {
                                canvas.drawPath(state.clipPath, stickerFramePaint)
                            }
                        }
                        if (hasCutoutHoles) {
                            state.clipPath.op(state.holePath, Path.Op.DIFFERENCE)
                        }
                        canvas.clipPath(state.clipPath)
                        canvas.drawBitmap(bmp, srcRectOrNull, state.innerRect, bitmapPaint)
                    }
                    item.cropShape == CROP_SHAPE_FREEHAND_OVAL -> {
                        if (isPolaroid) {
                            drawFrameRespectingHoles {
                                canvas.drawOval(state.outerRect, framePaint)
                            }
                        }
                        state.clipPath.reset()
                        state.clipPath.addOval(state.innerRect, Path.Direction.CW)
                        if (hasCutoutHoles) {
                            state.clipPath.op(state.holePath, Path.Op.DIFFERENCE)
                        }
                        canvas.clipPath(state.clipPath)
                        canvas.drawBitmap(bmp, srcRectOrNull, state.innerRect, bitmapPaint)
                    }
                    item.cropShape == CROP_SHAPE_ROUNDED -> {
                        val r = photoW * 0.08f
                        if (isPolaroid) {
                            drawFrameRespectingHoles {
                                canvas.drawRoundRect(state.outerRect, r, r, framePaint)
                            }
                        }
                        state.clipPath.reset()
                        state.clipPath.addRoundRect(state.innerRect, r * 0.8f, r * 0.8f, Path.Direction.CW)
                        if (hasCutoutHoles) {
                            state.clipPath.op(state.holePath, Path.Op.DIFFERENCE)
                        }
                        canvas.clipPath(state.clipPath)
                        canvas.drawBitmap(bmp, srcRectOrNull, state.innerRect, bitmapPaint)
                    }
                    else -> {
                        if (isPolaroid) {
                            drawFrameRespectingHoles {
                                canvas.drawRoundRect(state.outerRect, width * 0.006f, width * 0.006f, framePaint)
                            }
                        }
                        if (hasCutoutHoles) {
                            state.clipPath.reset()
                            state.clipPath.addRect(state.innerRect, Path.Direction.CW)
                            state.clipPath.op(state.holePath, Path.Op.DIFFERENCE)
                            canvas.clipPath(state.clipPath)
                        }
                        canvas.drawBitmap(bmp, srcRectOrNull, state.innerRect, bitmapPaint)
                    }
                }

                canvas.restore()
                if (recycleAfterDraw && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        } finally {
            canvas.restoreToCount(pageClipSave)
        }
    }

    /**
     * Computes the largest power-of-2 `inSampleSize` such that both decoded dimensions remain
     * at least `[reqWidth] x [reqHeight]`, preventing full-resolution OOM spikes during L0/L1 rendering
     * while preserving full visual fidelity for high-resolution exports.
     */
    fun calculateInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0) return 1
        val targetW = reqWidth.coerceAtLeast(1)
        val targetH = reqHeight.coerceAtLeast(1)
        var sampleSize = 1
        while ((srcWidth / (sampleSize * 2)) >= targetW && (srcHeight / (sampleSize * 2)) >= targetH) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * Reads the EXIF `TAG_ORIENTATION` value from [filePath], returning [ExifInterface.ORIENTATION_NORMAL]
     * on non-JPEG files, missing tags, or I/O errors.
     */
    internal fun readExifOrientation(filePath: String): Int {
        if (filePath.isBlank()) return ExifInterface.ORIENTATION_NORMAL
        return runCatching {
            ExifInterface(filePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    /**
     * Returns true when the given EXIF [orientation] swaps image width and height (90°/270° rotations
     * and diagonal transpositions).
     */
    internal fun isExifTransposed(orientation: Int): Boolean = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE -> true
        else -> false
    }

    /**
     * Applies the EXIF orientation matrix for [filePath] to [bitmap], recycling the original
     * [bitmap] when a transformed copy is produced. Falls back silently to [bitmap] on error.
     */
    fun applyExifOrientation(filePath: String, bitmap: Bitmap): Bitmap {
        if (filePath.isBlank() || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return bitmap
        }
        val orientation = readExifOrientation(filePath)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            val transformed = Bitmap.createBitmap(
                bitmap,
                0,
                0,
                bitmap.width,
                bitmap.height,
                matrix,
                true
            )
            if (transformed !== bitmap && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            transformed
        }.getOrDefault(bitmap)
    }

    /**
     * Decodes a local photo file using two-phase `inJustDecodeBounds = true` + power-of-2 `inSampleSize`
     * matching the target `[reqWidth] x [reqHeight]` pixel dimensions, and corrects EXIF orientation.
     */
    fun decodeSampledBitmap(filePath: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (filePath.isBlank()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(filePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            val orientation = readExifOrientation(filePath)
            val orientedSrcW = if (isExifTransposed(orientation)) srcH else srcW
            val orientedSrcH = if (isExifTransposed(orientation)) srcW else srcH
            val sampleSize = calculateInSampleSize(orientedSrcW, orientedSrcH, reqWidth, reqHeight)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(filePath, decodeOpts) ?: return@runCatching null
            applyExifOrientation(filePath, decoded)
        }.getOrNull()
    }

    /**
     * Decodes and power-of-2 downsamples a local photo file so its longest edge stays bounded
     * near [maxDimension] pixels, and corrects EXIF orientation. Intended to be invoked off the UI thread.
     */
    fun decodeSampledBitmap(filePath: String, maxDimension: Int): Bitmap? {
        if (filePath.isBlank()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(filePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            val targetMax = maxDimension.coerceAtLeast(1)
            var sampleSize = 1
            val maxSrc = maxOf(srcW, srcH)
            while (maxSrc / (sampleSize * 2) >= targetMax) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(filePath, decodeOpts) ?: return@runCatching null
            applyExifOrientation(filePath, decoded)
        }.getOrNull()
    }
}
