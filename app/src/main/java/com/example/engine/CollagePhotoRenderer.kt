package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.example.data.model.CollagePhotoItem

/**
 * Shared collage photo layout & Canvas renderer used by both live [com.example.ui.canvas.DrawingSurfaceView]
 * and offscreen [ExportEngine] (PNG/JPG/PDF & 3D page previews) to guarantee 1:1 WYSIWYG parity.
 */
object CollagePhotoRenderer {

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

    class RenderScratch {
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val clipPath = Path()
        val outerRect = RectF()
        val innerRect = RectF()
    }

    fun computePhotoGeometry(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): PhotoGeometry {
        val photoW = item.widthNorm * canvasWidth
        val photoH = photoW / item.aspectRatio.coerceIn(0.3f, 3.0f)
        val cx = item.centerX * canvasWidth
        val cy = item.centerY * canvasHeight
        val border = photoW * 0.032f
        val outerRect = RectF(
            -photoW * 0.5f - border,
            -photoH * 0.5f - border,
            photoW * 0.5f + border,
            photoH * 0.5f + border * 2.0f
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
        val cornerRadiusCanvas = when (item.cropShape) {
            "ROUNDED" -> geom.photoW * 0.08f
            "FREEHAND_OVAL" -> minOf(outerW, outerH) * 0.5f
            else -> containerWidth * 0.006f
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
        val bitmapPaint = state.bitmapPaint
        if (drawShadow) {
            framePaint.setShadowLayer(width * 0.012f, 0f, width * 0.006f, Color.argb(52, 30, 24, 18))
        } else {
            framePaint.clearShadowLayer()
        }

        for (item in photos) {
            val bmp = bitmapProvider(item) ?: continue
            if (bmp.isRecycled) continue

            val photoW = item.widthNorm * width
            val photoH = photoW / item.aspectRatio.coerceIn(0.3f, 3.0f)
            val cx = item.centerX * width
            val cy = item.centerY * height
            val border = photoW * 0.032f

            state.outerRect.set(
                -photoW * 0.5f - border,
                -photoH * 0.5f - border,
                photoW * 0.5f + border,
                photoH * 0.5f + border * 2.0f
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

            when (item.cropShape) {
                "FREEHAND_OVAL" -> {
                    canvas.drawOval(state.outerRect, framePaint)
                    state.clipPath.reset()
                    state.clipPath.addOval(state.innerRect, Path.Direction.CW)
                    canvas.clipPath(state.clipPath)
                    canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
                }
                "ROUNDED" -> {
                    val r = photoW * 0.08f
                    canvas.drawRoundRect(state.outerRect, r, r, framePaint)
                    state.clipPath.reset()
                    state.clipPath.addRoundRect(state.innerRect, r * 0.8f, r * 0.8f, Path.Direction.CW)
                    canvas.clipPath(state.clipPath)
                    canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
                }
                else -> {
                    canvas.drawRoundRect(state.outerRect, width * 0.006f, width * 0.006f, framePaint)
                    canvas.drawBitmap(bmp, null, state.innerRect, bitmapPaint)
                }
            }

            canvas.restore()
            if (recycleAfterDraw && !bmp.isRecycled) {
                bmp.recycle()
            }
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
     * Decodes a local photo file using two-phase `inJustDecodeBounds = true` + power-of-2 `inSampleSize`
     * matching the target `[reqWidth] x [reqHeight]` pixel dimensions.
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

            val sampleSize = calculateInSampleSize(srcW, srcH, reqWidth, reqHeight)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(filePath, decodeOpts)
        }.getOrNull()
    }

    /**
     * Decodes and power-of-2 downsamples a local photo file so its longest edge stays bounded
     * near [maxDimension] pixels. Intended to be invoked off the UI thread.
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
            BitmapFactory.decodeFile(filePath, decodeOpts)
        }.getOrNull()
    }
}
