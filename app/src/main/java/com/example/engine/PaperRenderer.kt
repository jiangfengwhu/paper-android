package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import com.example.data.model.PaperTemplate
import kotlin.random.Random

/**
 * Renders the 6 physical paper templates, custom rainbow page background tints,
 * procedural cold-press cotton paper grain, and central bookbinding gutter crease.
 */
object PaperRenderer {

    private const val COLOR_PURE_WHITE = 0xFFFCFCFA.toInt()
    private const val COLOR_CREAM_JOURNAL = 0xFFF7F0E1.toInt()
    private const val COLOR_DOT_GRID = 0xFFFAF6EE.toInt()
    private const val COLOR_SQUARE_GRID = 0xFFF9F7F2.toInt()
    private const val COLOR_RULED_LINES = 0xFFFBF8F1.toInt()
    private const val COLOR_STORYBOARD = 0xFFF7F4EE.toInt()

    private const val DOT_GRID_LIGHT_COLOR = 0xFFCBC1B3.toInt()
    private const val DOT_GRID_DARK_COLOR = 0x5FFFFFFF
    private const val SQUARE_GRID_LIGHT_COLOR = 0xFFE1D9CC.toInt()
    private const val SQUARE_GRID_DARK_COLOR = 0x41FFFFFF
    private const val RULED_LINE_LIGHT_COLOR = 0xFFDDD3C5.toInt()
    private const val RULED_LINE_DARK_COLOR = 0x46FFFFFF
    private const val RULED_ACCENT_LIGHT_COLOR = 0x5AC85D3E
    private const val RULED_ACCENT_DARK_COLOR = 0x78FFEBC8
    private const val STORYBOARD_FRAME_LIGHT_COLOR = 0xFFBFAEA0.toInt()
    private const val STORYBOARD_FRAME_DARK_COLOR = 0x6EFFFFFF
    private const val STORYBOARD_CAPTION_LIGHT_COLOR = 0xFFDFD6C8.toInt()
    private const val STORYBOARD_CAPTION_DARK_COLOR = 0x4BFFFFFF

    @Volatile
    private var cachedPaperGrainShader: BitmapShader? = null

    /**
     * Thread-safe background pre-warming hook for the procedural cotton paper grain shader.
     * Reuses the existing synchronized builder while preserving lazy initialization as a fallback.
     */
    fun warmUp() {
        getPaperGrainShader()
    }

    internal fun isPaperGrainWarmedUpForTest(): Boolean = cachedPaperGrainShader != null

    internal fun resetPaperGrainCacheForTest() {
        synchronized(this) {
            cachedPaperGrainShader = null
        }
    }

    private fun getPaperGrainShader(): BitmapShader {
        return cachedPaperGrainShader ?: synchronized(this) {
            cachedPaperGrainShader ?: run {
                val size = 192
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val rng = Random(5319)
                val pixels = IntArray(size * size)
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        val n1 = rng.nextInt(-18, 19)
                        val weave = if ((x + y) % 4 == 0) 5 else if ((x - y) % 5 == 0) -4 else 0
                        val lum = (128 + n1 + weave).coerceIn(90, 170)
                        val alpha = if (lum > 128) (lum - 128) / 2 else (128 - lum) / 2
                        val tone = if (lum > 128) 255 else 92
                        pixels[y * size + x] = Color.argb(
                            alpha.coerceIn(0, 22),
                            tone,
                            (tone * 0.96f).toInt(),
                            (tone * 0.9f).toInt()
                        )
                    }
                }
                bmp.setPixels(pixels, 0, size, 0, 0, size, size)
                BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
                    cachedPaperGrainShader = it
                }
            }
        }
    }

    fun getPaperBaseColor(template: PaperTemplate, customTintArgb: Long? = null): Int {
        if (customTintArgb != null && customTintArgb != 0L) {
            return customTintArgb.toInt()
        }
        return when (template) {
            PaperTemplate.PURE_WHITE -> COLOR_PURE_WHITE
            PaperTemplate.CREAM_JOURNAL -> COLOR_CREAM_JOURNAL
            PaperTemplate.DOT_GRID -> COLOR_DOT_GRID
            PaperTemplate.SQUARE_GRID -> COLOR_SQUARE_GRID
            PaperTemplate.RULED_LINES -> COLOR_RULED_LINES
            PaperTemplate.STORYBOARD -> COLOR_STORYBOARD
        }
    }

    private fun isDarkColor(colorInt: Int): Boolean {
        val lum = (0.299 * Color.red(colorInt) + 0.587 * Color.green(colorInt) + 0.114 * Color.blue(colorInt)) / 255.0
        return lum < 0.55
    }

    fun drawPaperBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        template: PaperTemplate,
        grainEnabled: Boolean,
        isSpreadGutter: Boolean = false,
        customTintArgb: Long? = null
    ) {
        val baseColor = getPaperBaseColor(template, customTintArgb)
        val darkBg = isDarkColor(baseColor)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseColor
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, 0f, width, height, basePaint)

        when (template) {
            PaperTemplate.PURE_WHITE, PaperTemplate.CREAM_JOURNAL -> Unit
            PaperTemplate.DOT_GRID -> drawDotGrid(canvas, width, height, darkBg)
            PaperTemplate.SQUARE_GRID -> drawSquareGrid(canvas, width, height, darkBg)
            PaperTemplate.RULED_LINES -> drawRuledLines(canvas, width, height, darkBg)
            PaperTemplate.STORYBOARD -> drawStoryboardFrames(canvas, width, height, darkBg)
        }

        if (grainEnabled) {
            val grainPaint = Paint().apply {
                shader = getPaperGrainShader()
                isFilterBitmap = false
            }
            canvas.drawRect(0f, 0f, width, height, grainPaint)
        }

        // Note: `isSpreadGutter` is retained for signature compatibility; 2D edit-mode paper stays
        // completely crease-free (3D book mode renders its own dynamic valley crease outside edit transitions).
        @Suppress("UNUSED_EXPRESSION")
        isSpreadGutter
    }

    private fun drawDotGrid(canvas: Canvas, width: Float, height: Float, darkBg: Boolean) {
        val step = (width / 22f).coerceAtLeast(14f)
        val dotRadius = (width / 560f).coerceIn(1.0f, 3.2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) DOT_GRID_DARK_COLOR else DOT_GRID_LIGHT_COLOR
            style = Paint.Style.FILL
        }
        var y = step
        while (y < height - step * 0.5f) {
            var x = step
            while (x < width - step * 0.5f) {
                canvas.drawCircle(x, y, dotRadius, paint)
                x += step
            }
            y += step
        }
    }

    private fun drawSquareGrid(canvas: Canvas, width: Float, height: Float, darkBg: Boolean) {
        val step = (width / 22f).coerceAtLeast(16f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) SQUARE_GRID_DARK_COLOR else SQUARE_GRID_LIGHT_COLOR
            strokeWidth = (width / 900f).coerceIn(0.8f, 2.2f)
            style = Paint.Style.STROKE
        }
        var x = step
        while (x < width) {
            canvas.drawLine(x, 0f, x, height, paint)
            x += step
        }
        var y = step
        while (y < height) {
            canvas.drawLine(0f, y, width, y, paint)
            y += step
        }
    }

    private fun drawRuledLines(canvas: Canvas, width: Float, height: Float, darkBg: Boolean) {
        val marginX = width * 0.08f
        val topOffset = height * 0.10f
        val lineSpacing = (height / 26f).coerceAtLeast(20f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) RULED_LINE_DARK_COLOR else RULED_LINE_LIGHT_COLOR
            strokeWidth = (width / 820f).coerceIn(1.0f, 2.4f)
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) RULED_ACCENT_DARK_COLOR else RULED_ACCENT_LIGHT_COLOR
            strokeWidth = (width / 750f).coerceIn(1.2f, 2.6f)
        }
        canvas.drawLine(marginX, topOffset - lineSpacing * 0.35f, width - marginX, topOffset - lineSpacing * 0.35f, accentPaint)
        var y = topOffset
        while (y < height - lineSpacing) {
            canvas.drawLine(marginX, y, width - marginX, y, paint)
            y += lineSpacing
        }
    }

    private fun drawStoryboardFrames(canvas: Canvas, width: Float, height: Float, darkBg: Boolean) {
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) STORYBOARD_FRAME_DARK_COLOR else STORYBOARD_FRAME_LIGHT_COLOR
            style = Paint.Style.STROKE
            strokeWidth = (width / 480f).coerceIn(1.4f, 3.6f)
        }
        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) STORYBOARD_CAPTION_DARK_COLOR else STORYBOARD_CAPTION_LIGHT_COLOR
            style = Paint.Style.STROKE
            strokeWidth = (width / 820f).coerceIn(1.0f, 2.2f)
        }
        val padX = width * 0.08f
        val padY = height * 0.08f
        val cols = 2
        val rows = 3
        val gapX = width * 0.05f
        val gapY = height * 0.055f
        val cellW = (width - padX * 2f - gapX * (cols - 1)) / cols
        val frameH = cellW * 9f / 16f
        val totalCellH = (height - padY * 2f - gapY * (rows - 1)) / rows
        val radius = width * 0.008f
        val frameRect = RectF()

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val left = padX + c * (cellW + gapX)
                val top = padY + r * (totalCellH + gapY)
                val boxH = frameH.coerceAtMost(totalCellH * 0.68f)
                frameRect.set(left, top, left + cellW, top + boxH)
                canvas.drawRoundRect(frameRect, radius, radius, framePaint)

                val line1Y = top + boxH + totalCellH * 0.14f
                val line2Y = top + boxH + totalCellH * 0.25f
                canvas.drawLine(left, line1Y, left + cellW, line1Y, captionPaint)
                canvas.drawLine(left, line2Y, left + cellW * 0.72f, line2Y, captionPaint)
            }
        }
    }
}
