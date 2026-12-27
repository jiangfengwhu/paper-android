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
 * Renders the 8 physical paper templates, custom rainbow/arbitrary ARGB page background tints,
 * procedural cold-press cotton paper grain, and central bookbinding gutter crease.
 */
object PaperRenderer {

    private const val COLOR_PURE_WHITE = 0xFFFCFCFA.toInt()
    private const val COLOR_CREAM_JOURNAL = 0xFFF7F0E1.toInt()
    private const val COLOR_DOT_GRID = 0xFFFAF6EE.toInt()
    private const val COLOR_SQUARE_GRID = 0xFFF9F7F2.toInt()
    private const val COLOR_RULED_LINES = 0xFFFBF8F1.toInt()
    private const val COLOR_STORYBOARD = 0xFFF7F4EE.toInt()
    private const val COLOR_ISOMETRIC = 0xFFF8F7F3.toInt()
    private const val COLOR_PLANNER = 0xFFFAF7F0.toInt()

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
    private const val ISOMETRIC_LINE_LIGHT_COLOR = 0xFFD9D2C5.toInt()
    private const val ISOMETRIC_LINE_DARK_COLOR = 0x3DFFFFFF
    private const val ISOMETRIC_DOT_LIGHT_COLOR = 0xFFBEB5A6.toInt()
    private const val ISOMETRIC_DOT_DARK_COLOR = 0x62FFFFFF
    private const val PLANNER_LINE_LIGHT_COLOR = 0xFFDDD4C6.toInt()
    private const val PLANNER_LINE_DARK_COLOR = 0x44FFFFFF
    private const val PLANNER_DIVIDER_LIGHT_COLOR = 0xFFC5B9A8.toInt()
    private const val PLANNER_DIVIDER_DARK_COLOR = 0x66FFFFFF
    private const val PLANNER_ACCENT_LIGHT_COLOR = 0x66C85D3E
    private const val PLANNER_ACCENT_DARK_COLOR = 0x80FFEBC8.toInt()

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
            PaperTemplate.ISOMETRIC -> COLOR_ISOMETRIC
            PaperTemplate.PLANNER -> COLOR_PLANNER
        }
    }

    internal fun isDarkColor(colorInt: Int): Boolean {
        val lum = (0.299 * Color.red(colorInt) + 0.587 * Color.green(colorInt) + 0.114 * Color.blue(colorInt)) / 255.0
        return lum < 0.55
    }

    /**
     * Converts HSL (`hueDeg` in `0..360`, `saturation` in `0..1`, `lightness` in `0..1`) into an
     * opaque ARGB Long (`0xFFRRGGBB`) for arbitrary custom paper background tints.
     */
    internal fun hslToOpaqueArgb(hueDeg: Float, saturation: Float, lightness: Float): Long {
        val h = ((hueDeg % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val l = lightness.coerceIn(0f, 1f)
        val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }

    /**
     * Converts an ARGB Long into `[hueDeg (0..360), saturation (0..1), lightness (0..1)]`.
     */
    internal fun argbToHsl(argb: Long): FloatArray {
        val r = ((argb shr 16) and 0xFFL).toFloat() / 255f
        val g = ((argb shr 8) and 0xFFL).toFloat() / 255f
        val b = (argb and 0xFFL).toFloat() / 255f
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s = if (delta < 1e-5f) 0f else (delta / (1f - kotlin.math.abs(2f * l - 1f))).coerceIn(0f, 1f)
        val h = when {
            delta < 1e-5f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return floatArrayOf(h, s, l)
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
            PaperTemplate.ISOMETRIC -> drawIsometricGrid(canvas, width, height, darkBg)
            PaperTemplate.PLANNER -> drawPlannerTemplate(canvas, width, height, darkBg)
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

    private fun drawIsometricGrid(canvas: Canvas, width: Float, height: Float, darkBg: Boolean) {
        if (width <= 0f || height <= 0f) return
        val step = (width / 18f).coerceAtLeast(16f)
        val cos30 = 0.8660254f
        val dx = step * cos30
        val tan30 = 0.57735026f

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) ISOMETRIC_LINE_DARK_COLOR else ISOMETRIC_LINE_LIGHT_COLOR
            strokeWidth = (width / 960f).coerceIn(0.8f, 2.0f)
            style = Paint.Style.STROKE
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) ISOMETRIC_DOT_DARK_COLOR else ISOMETRIC_DOT_LIGHT_COLOR
            style = Paint.Style.FILL
        }

        // Vertical grid columns at x = col * dx
        var x = dx
        while (x < width) {
            canvas.drawLine(x, 0f, x, height, linePaint)
            x += dx
        }

        // +30 deg (down-right) and -30 deg (up-right) diagonal lines
        val diagSpanY = width * tan30
        var yStart = -diagSpanY
        while (yStart < height + diagSpanY) {
            canvas.drawLine(0f, yStart, width, yStart + diagSpanY, linePaint)
            canvas.drawLine(0f, yStart + diagSpanY, width, yStart, linePaint)
            yStart += step
        }

        // Crisp subtle vertex dots at equilateral intersections
        val dotRadius = (width / 680f).coerceIn(0.9f, 2.4f)
        var col = 1
        var vx = dx
        while (vx < width - dx * 0.35f) {
            var vy = if (col % 2 == 0) step else step * 0.5f
            while (vy < height - step * 0.35f) {
                canvas.drawCircle(vx, vy, dotRadius, dotPaint)
                vy += step
            }
            col++
            vx += dx
        }
    }

    private fun drawPlannerTemplate(canvas: Canvas, width: Float, height: Float, darkBg: Boolean) {
        if (width <= 0f || height <= 0f) return
        val marginX = width * 0.065f
        val marginTop = height * 0.075f
        val marginBottom = height * 0.065f
        val contentRight = width - marginX
        val contentBottom = height - marginBottom
        val contentW = (contentRight - marginX).coerceAtLeast(1f)
        val headerBottom = marginTop + height * 0.085f

        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) PLANNER_LINE_DARK_COLOR else PLANNER_LINE_LIGHT_COLOR
            strokeWidth = (width / 860f).coerceIn(0.9f, 2.2f)
            style = Paint.Style.STROKE
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) PLANNER_DIVIDER_DARK_COLOR else PLANNER_DIVIDER_LIGHT_COLOR
            strokeWidth = (width / 620f).coerceIn(1.1f, 2.8f)
            style = Paint.Style.STROKE
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkBg) PLANNER_ACCENT_DARK_COLOR else PLANNER_ACCENT_LIGHT_COLOR
            strokeWidth = (width / 540f).coerceIn(1.4f, 3.2f)
            style = Paint.Style.STROKE
        }

        // 1. Minimalist top date/week header bar with accent rule and 7 day-indicator ticks on the right
        canvas.drawLine(marginX, headerBottom, contentRight, headerBottom, accentPaint)
        val daySlots = 7
        val dayStripW = contentW * 0.42f
        val daySlotW = dayStripW / daySlots
        val dayStartX = contentRight - dayStripW
        val dayBoxH = (headerBottom - marginTop) * 0.46f
        val dayBoxTop = headerBottom - dayBoxH - (headerBottom - marginTop) * 0.22f
        val dayRect = RectF()
        val cornerR = (width / 320f).coerceIn(1.5f, 5f)
        for (d in 0 until daySlots) {
            val left = dayStartX + d * daySlotW + daySlotW * 0.14f
            val right = dayStartX + (d + 1) * daySlotW - daySlotW * 0.14f
            dayRect.set(left, dayBoxTop, right, dayBoxTop + dayBoxH)
            canvas.drawRoundRect(dayRect, cornerR, cornerR, rulePaint)
        }

        // 2. Two-column body: Left checklist column (36%), Right time-block schedule column (64%)
        val bodyTop = headerBottom + height * 0.032f
        val splitX = marginX + contentW * 0.36f
        val colGap = width * 0.024f
        canvas.drawLine(splitX, bodyTop, splitX, contentBottom, dividerPaint)

        // Left column: Checklist rows with small rounded checkboxes
        val leftEndX = splitX - colGap
        val todoRowCount = 10
        val todoStep = ((contentBottom - bodyTop) / todoRowCount).coerceAtLeast(16f)
        val checkSize = (todoStep * 0.34f).coerceIn(6f, 18f)
        val checkRect = RectF()
        for (i in 0 until todoRowCount) {
            val rowY = bodyTop + (i + 1) * todoStep
            if (rowY > contentBottom + 1f) break
            val boxBottom = rowY - todoStep * 0.22f
            val boxTop = boxBottom - checkSize
            checkRect.set(marginX, boxTop, marginX + checkSize, boxBottom)
            canvas.drawRoundRect(checkRect, checkSize * 0.22f, checkSize * 0.22f, dividerPaint)
            canvas.drawLine(marginX + checkSize + colGap * 0.65f, rowY, leftEndX, rowY, rulePaint)
        }

        // Right column: Structured hourly schedule rows (top 72%) + minimalist reflection notes box (bottom 28%)
        val rightStartX = splitX + colGap
        val scheduleBottom = bodyTop + (contentBottom - bodyTop) * 0.72f
        val scheduleRows = 9
        val scheduleStep = ((scheduleBottom - bodyTop) / scheduleRows).coerceAtLeast(16f)
        val timeRailX = rightStartX + (contentRight - rightStartX) * 0.14f
        canvas.drawLine(timeRailX, bodyTop, timeRailX, scheduleBottom, rulePaint)
        for (i in 1..scheduleRows) {
            val rowY = bodyTop + i * scheduleStep
            if (rowY > scheduleBottom + 1f) break
            canvas.drawLine(rightStartX, rowY, contentRight, rowY, rulePaint)
        }

        // Bottom-right reflection/notes zone separated by subtle divider
        val notesTop = scheduleBottom + height * 0.028f
        if (contentBottom > notesTop + 12f) {
            val notesRect = RectF(rightStartX, notesTop, contentRight, contentBottom)
            canvas.drawRoundRect(notesRect, cornerR * 1.4f, cornerR * 1.4f, dividerPaint)
            val notesLines = 3
            val notesStep = (contentBottom - notesTop) / (notesLines + 1)
            for (i in 1..notesLines) {
                val ly = notesTop + i * notesStep
                canvas.drawLine(rightStartX + colGap * 0.7f, ly, contentRight - colGap * 0.7f, ly, rulePaint)
            }
        }
    }
}
