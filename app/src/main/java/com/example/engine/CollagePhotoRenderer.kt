package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.ExifInterface
import com.example.data.model.CollagePhotoItem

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
    const val MAX_BASE_PHOTO_WIDTH_NORM = 2.0f
    const val MAX_PHOTO_WIDTH_NORM = 12.0f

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
        val clipPath = Path()
        val outerRect = RectF()
        val innerRect = RectF()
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
        val fillWidthNorm = computeFillPageWidthNorm(item.aspectRatio, canvasWidth, canvasHeight)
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
        val fitWidthNorm = computeFitPageWidthNorm(item.aspectRatio, canvasWidth, canvasHeight)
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
        if (item.cropShape != CROP_SHAPE_RECT || hasValidFreehandPolygon(item) || canvasWidth <= 0f || canvasHeight <= 0f) return false
        val normalizedRot = ((item.rotationDeg % 360f) + 360f) % 360f
        val is0Or180 = normalizedRot < 0.01f ||
            kotlin.math.abs(normalizedRot - 360f) < 0.01f ||
            kotlin.math.abs(normalizedRot - 180f) < 0.01f
        val is90Or270 = kotlin.math.abs(normalizedRot - 90f) < 0.01f ||
            kotlin.math.abs(normalizedRot - 270f) < 0.01f
        if (!is0Or180 && !is90Or270) return false

        val photoW = item.widthNorm * canvasWidth
        val photoH = photoW / sanitizeAspectRatio(item.aspectRatio)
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
        val photoH = photoW / sanitizeAspectRatio(item.aspectRatio)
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
                val photoH = photoW / sanitizeAspectRatio(item.aspectRatio)
                val cx = item.centerX * width
                val cy = item.centerY * height
                val isPolaroid = hasPolaroidBorder(item, width, height)
                val border = if (isPolaroid) photoW * 0.032f else 0f
                val isFreehand = hasValidFreehandPolygon(item)
                val bottomBorder = if (isFreehand) border else border * 2.0f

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

                when {
                    isFreehand && buildFreehandClipPath(item, photoW, photoH, state.clipPath) -> {
                        if (isPolaroid) {
                            stickerFramePaint.strokeWidth = border * 2f
                            canvas.drawPath(state.clipPath, stickerFramePaint)
                        }
                        canvas.clipPath(state.clipPath)
                        canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
                    }
                    item.cropShape == CROP_SHAPE_FREEHAND_OVAL -> {
                        if (isPolaroid) {
                            canvas.drawOval(state.outerRect, framePaint)
                        }
                        state.clipPath.reset()
                        state.clipPath.addOval(state.innerRect, Path.Direction.CW)
                        canvas.clipPath(state.clipPath)
                        canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
                    }
                    item.cropShape == CROP_SHAPE_ROUNDED -> {
                        val r = photoW * 0.08f
                        if (isPolaroid) {
                            canvas.drawRoundRect(state.outerRect, r, r, framePaint)
                        }
                        state.clipPath.reset()
                        state.clipPath.addRoundRect(state.innerRect, r * 0.8f, r * 0.8f, Path.Direction.CW)
                        canvas.clipPath(state.clipPath)
                        canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
                    }
                    else -> {
                        if (isPolaroid) {
                            canvas.drawRoundRect(state.outerRect, width * 0.006f, width * 0.006f, framePaint)
                        }
                        canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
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
