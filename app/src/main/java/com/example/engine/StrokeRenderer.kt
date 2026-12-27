package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * High-craft natural-media stroke rendering engine modeled after Paper by FiftyThree.
 * Supports:
 * - Fountain Pen: non-linear velocity + stylus pressure calligraphy with smoothstep tapered endcaps
 * - Pencil: multi-frequency cold-press graphite paper-tooth texture + velocity/pressure layering + tilt side-shading
 * - Marker: crisp 35° angled chisel-tip with dimensional bevel rib & translucent layered pigment
 * - Watercolor: multi-pass wet-on-wet capillary bloom + rich pigment edge pooling + cotton granulation
 * - Fill: Paper's signature organic silhouette closure fill
 * - Eraser: soft/hard PorterDuff CLEAR on dedicated ink layer & live DST_OUT offscreen mask preview
 * - Smudge: pressure-modulated pixel-sampling soft feathering & blending across underlying ink
 */
object StrokeRenderer {

    @Volatile
    private var graphiteGrainBitmap: Bitmap? = null

    /**
     * Thread-safe background pre-warming hook for the procedural graphite paper-tooth grain bitmap.
     * Reuses the existing synchronized builder while preserving lazy initialization as a fallback.
     */
    fun warmUp() {
        getGraphiteGrainBitmap()
    }

    internal fun isGraphiteGrainWarmedUpForTest(): Boolean = graphiteGrainBitmap != null

    internal fun resetGraphiteGrainCacheForTest() {
        synchronized(this) {
            graphiteGrainBitmap = null
        }
    }

    private fun getGraphiteGrainBitmap(): Bitmap {
        return graphiteGrainBitmap ?: synchronized(this) {
            graphiteGrainBitmap ?: run {
                val size = 128
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
                val rng = Random(4207)
                val pixels = ByteArray(size * size)
                val twoPi = (2.0 * PI).toFloat()
                for (y in 0 until size) {
                    val ny = y.toFloat() / size
                    for (x in 0 until size) {
                        val nx = x.toFloat() / size
                        // Cold-press cotton paper multi-frequency woven tooth + micro-grain
                        val weaveA = sin((nx * 19f + ny * 7f) * twoPi) * 0.5f + 0.5f
                        val weaveB = cos((nx * 11f - ny * 23f) * twoPi) * 0.5f + 0.5f
                        val macroTooth = weaveA * 0.52f + weaveB * 0.48f
                        val microNoise = rng.nextFloat()
                        val ridge = macroTooth * 0.44f + microNoise * 0.56f
                        // Deep paper valleys skip graphite cleanly; tooth ridges catch dense organic pigment
                        val alpha = when {
                            ridge > 0.42f -> (((ridge - 0.42f) / 0.58f).pow(1.12f) * 255f).toInt().coerceIn(0, 255)
                            ridge > 0.28f -> ((ridge - 0.28f) / 0.14f * 34f).toInt().coerceIn(0, 34)
                            else -> 0
                        }
                        pixels[y * size + x] = alpha.toByte()
                    }
                }
                bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels))
                bmp.also { graphiteGrainBitmap = it }
            }
        }
    }

    internal fun sanitizeCoord(v: Float): Float = if (v.isFinite()) v.coerceIn(-4f, 5f) else 0f

    internal fun sanitizePressure(p: Float): Float = if (p.isFinite()) p.coerceIn(0.05f, 1f) else 0.5f

    internal fun sanitizeTilt(t: Float): Float = if (t.isFinite()) t.coerceIn(0f, 1.57f) else 0f

    internal fun sanitizeOrientation(o: Float): Float = if (o.isFinite()) o else 0f

    private fun smoothStep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /**
     * Expressive Ink Fountain Pen non-linear velocity + pressure radius curve.
     * Shared 1:1 between dry-ink [drawFountainPen] and live wet-ink [LiveStrokeSession].
     */
    internal fun computeFountainPenTargetRadius(
        baseRadius: Float,
        speed: Float,
        pressure: Float,
        taper: Float
    ): Float {
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, 6f) else 0f
        // Fast strokes taper crisply to a calligraphic hairline; slow deliberate strokes pool rich ink
        val speedFactor = (0.26f + 1.22f / (1f + (safeSpeed * 0.72f).pow(1.45f))).coerceIn(0.26f, 1.48f)
        val p = sanitizePressure(pressure)
        val pressureFactor = 0.48f + p.pow(0.85f) * 1.08f
        return (baseRadius * speedFactor * pressureFactor * taper.coerceIn(0.15f, 1.2f))
            .coerceIn(0.55f, baseRadius * 2.25f)
    }

    /**
     * Expressive Ink Pencil graphite density modulated by pressure, speed, and stylus tilt.
     * Shared 1:1 between dry-ink [drawPencil] and live wet-ink [LiveStrokeSession].
     */
    internal fun computePencilAlpha(
        pressure: Float,
        speed: Float,
        tiltFactor: Float,
        opacity: Float
    ): Int {
        val p = sanitizePressure(pressure)
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, 5f) else 0f
        val speedFactor = (1.06f - safeSpeed * 0.14f).coerceIn(0.58f, 1.06f)
        val raw = (0.28f + p.pow(0.9f) * 0.58f) * speedFactor * (1f - tiltFactor * 0.32f) * opacity.coerceIn(0f, 1f) * 255f
        return raw.toInt().coerceIn(22, 232)
    }

    internal fun computeEraserWidthPx(baseSize: Float, scale: Float, avgPressureRaw: Float): Float {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.25f, 1f)
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 26f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * (0.65f + avgPressure * 0.75f)).coerceAtLeast(8f)
    }

    internal fun computeWatercolorWashAlpha(avgPressureRaw: Float, opacity: Float): Int {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.15f, 1f)
        return ((0.20f + avgPressure * 0.28f) * opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(32, 142)
    }

    internal fun computeWatercolorWidthPx(baseSize: Float, scale: Float, avgPressureRaw: Float): Float {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.15f, 1f)
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 34f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * (0.72f + avgPressure * 0.56f)).coerceAtLeast(10f)
    }

    internal fun computeMarkerCompositeAlpha(opacity: Float): Int {
        return (0.46f * opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(34, 180)
    }

    fun renderStroke(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        sourceInkBitmap: Bitmap? = null
    ) {
        val pts = stroke.points
        if (pts.isEmpty() || !width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        val scale = (width / 1000f).coerceAtLeast(0.001f)
        val tool = BrushTool.entries.firstOrNull { it.name == stroke.tool } ?: BrushTool.FOUNTAIN_PEN

        when (tool) {
            BrushTool.FOUNTAIN_PEN -> drawFountainPen(canvas, stroke, width, height, scale)
            BrushTool.PENCIL -> drawPencil(canvas, stroke, width, height, scale)
            BrushTool.MARKER -> drawMarker(canvas, stroke, width, height, scale)
            BrushTool.WATERCOLOR -> drawWatercolor(canvas, stroke, width, height, scale)
            BrushTool.FILL -> drawFillSilhouette(canvas, stroke, width, height)
            BrushTool.ERASER -> drawEraser(canvas, stroke, width, height, scale)
            BrushTool.SMUDGE -> drawSmudge(canvas, stroke, width, height, scale, sourceInkBitmap)
            BrushTool.CUT_LASSO -> Unit
        }
    }

    private fun drawFountainPen(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float
    ) {
        val pts = smoothPoints(stroke.points)
        val colorInt = stroke.colorArgb.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInt
            style = Paint.Style.FILL
            alpha = (stroke.opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
        }

        val safeBase = if (stroke.baseSize.isFinite()) stroke.baseSize.coerceAtLeast(0.5f) else 5.5f
        val baseRadius = (safeBase * scale * 0.55f).coerceAtLeast(1.1f)
        if (pts.size == 1) {
            val p = pts[0]
            val px = sanitizeCoord(p.x) * width
            val py = sanitizeCoord(p.y) * height
            val r = baseRadius * (0.58f + sanitizePressure(p.pressure).pow(0.85f) * 0.78f)
            canvas.drawCircle(px, py, r, paint)
            return
        }

        var prevWidth = baseRadius * 0.40f
        for (i in 0 until pts.size - 1) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val dist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            val speed = (dist / scale) / dt

            // Natural calligraphic entry/exit taper with smoothstep easing
            val progress = i.toFloat() / (pts.size - 1).coerceAtLeast(1)
            val taper = when {
                stroke.isSmartShape -> 1.0f
                progress < 0.10f -> 0.38f + smoothStep(progress / 0.10f) * 0.62f
                progress > 0.86f -> 0.20f + smoothStep((1f - progress) / 0.14f) * 0.80f
                else -> 1.0f
            }

            val targetRadius = computeFountainPenTargetRadius(baseRadius, speed, p1.pressure, taper)
            val r0 = prevWidth
            val r1 = prevWidth * 0.52f + targetRadius * 0.48f
            prevWidth = r1

            val steps = max(1, (dist / max(1.1f, min(r0, r1) * 0.40f)).toInt()).coerceAtMost(40)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                val cr = r0 + (r1 - r0) * t
                canvas.drawCircle(cx, cy, cr, paint)
            }
        }
    }

    private fun drawPencil(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float
    ) {
        val pts = smoothPoints(stroke.points)
        val baseColor = stroke.colorArgb.toInt()
        val shader = BitmapShader(getGraphiteGrainBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val matrix = Matrix().apply { setScale(max(0.68f, scale * 0.88f), max(0.68f, scale * 0.88f)) }
        shader.setLocalMatrix(matrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseColor
            this.shader = shader
            style = Paint.Style.FILL
        }

        val safeBase = if (stroke.baseSize.isFinite()) stroke.baseSize.coerceAtLeast(0.5f) else 6.0f
        val baseSize = (safeBase * scale * 0.66f).coerceAtLeast(1.4f)
        val rng = Random(stroke.id.hashCode())

        for (i in 0 until pts.size) {
            val p0 = pts[i]
            val p1 = pts[min(i + 1, pts.size - 1)]
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val dist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            val speed = (dist / scale) / dt

            val pressure = sanitizePressure(p0.pressure)
            val tilt = sanitizeTilt(p0.tilt)
            val orientDeg = Math.toDegrees(sanitizeOrientation(p0.orientation).toDouble()).toFloat()
            // Stylus Tilt support: tilting > 0.28 rad broadens into textured charcoal side-shading!
            val tiltFactor = ((tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
            val radiusX = baseSize * (0.62f + pressure * 0.68f) * (1f + tiltFactor * 2.45f)
            val radiusY = baseSize * (0.52f + pressure * 0.56f) * (1f + tiltFactor * 0.52f)
            paint.alpha = computePencilAlpha(pressure, speed, tiltFactor, stroke.opacity)

            val steps = max(1, (dist / max(1.5f, baseSize * 0.52f)).toInt()).coerceAtMost(34)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                if (tiltFactor > 0.15f) {
                    canvas.save()
                    canvas.translate(cx, cy)
                    canvas.rotate(orientDeg)
                    canvas.drawOval(RectF(-radiusX, -radiusY, radiusX, radiusY), paint)
                    canvas.restore()
                } else {
                    // Organic graphite tooth micro-jitter & subtle grain radius modulation
                    val jx = (rng.nextFloat() - 0.5f) * baseSize * 0.42f
                    val jy = (rng.nextFloat() - 0.5f) * baseSize * 0.42f
                    val grainScale = 0.88f + rng.nextFloat() * 0.24f
                    canvas.drawCircle(cx + jx, cy + jy, radiusX * grainScale, paint)
                }
            }
        }
    }

    private fun drawMarker(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val baseColor = stroke.colorArgb.toInt()
        val safeBase = if (stroke.baseSize.isFinite()) stroke.baseSize.coerceAtLeast(1f) else 22f
        val nibW = (safeBase * scale * 0.86f).coerceAtLeast(6f)
        val nibH = nibW * 0.30f
        val chiselAngle = -35f

        // Draw single unified translucent stroke layer so self-overlap within one stroke stays even,
        // while crossing separate strokes authentically deepens like a physical alcohol marker!
        val layerAlpha = computeMarkerCompositeAlpha(stroke.opacity)
        val bounds = computeBounds(pts, width, height, nibW * 2.2f)
        val saveCount = canvas.saveLayerAlpha(bounds, layerAlpha)

        val r = Color.red(baseColor)
        val g = Color.green(baseColor)
        val b = Color.blue(baseColor)
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(214, r, g, b)
            style = Paint.Style.FILL
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(255, r, g, b)
            style = Paint.Style.FILL
        }

        if (pts.size == 1) {
            val p0 = pts[0]
            val pMod = 0.88f + sanitizePressure(p0.pressure) * 0.24f
            drawChiselStamp(
                canvas,
                sanitizeCoord(p0.x) * width,
                sanitizeCoord(p0.y) * height,
                nibW * pMod,
                nibH * pMod,
                chiselAngle,
                bodyPaint,
                corePaint
            )
        } else {
            for (i in 0 until pts.size - 1) {
                val p0 = pts[i]
                val p1 = pts[i + 1]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val x1 = sanitizeCoord(p1.x) * width
                val y1 = sanitizeCoord(p1.y) * height
                val dist = hypot(x1 - x0, y1 - y0)
                val p0Mod = 0.88f + sanitizePressure(p0.pressure) * 0.24f
                val p1Mod = 0.88f + sanitizePressure(p1.pressure) * 0.24f
                val steps = max(1, (dist / max(1.4f, nibH * 0.42f)).toInt()).coerceAtMost(48)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val cx = x0 + (x1 - x0) * t
                    val cy = y0 + (y1 - y0) * t
                    val pMod = p0Mod + (p1Mod - p0Mod) * t
                    drawChiselStamp(canvas, cx, cy, nibW * pMod, nibH * pMod, chiselAngle, bodyPaint, corePaint)
                }
            }
        }
        canvas.restoreToCount(saveCount)
    }

    private fun drawChiselStamp(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        angleDeg: Float,
        bodyPaint: Paint,
        corePaint: Paint
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        val corner = h * 0.24f
        canvas.drawRoundRect(RectF(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f), corner, corner, bodyPaint)
        // Subtle dimensional chisel rib along the leading bevel edge
        canvas.drawRoundRect(
            RectF(-w * 0.40f, -h * 0.24f, w * 0.40f, h * 0.24f),
            corner * 0.65f,
            corner * 0.65f,
            corePaint
        )
        canvas.restore()
    }

    /**
     * Signature Watercolor Engine:
     * Multi-pass wet-on-wet translucent wash with capillary soft outer bleed,
     * darker pigment edge pooling (bloom), luminous diluted water core, and cold-press granulation.
     */
    private fun drawWatercolor(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val baseColor = stroke.colorArgb.toInt()
        val r = Color.red(baseColor)
        val g = Color.green(baseColor)
        val b = Color.blue(baseColor)

        val avgPressure = pts.map { sanitizePressure(it.pressure) }.average().toFloat().coerceIn(0.15f, 1f)
        val strokeWidthPx = computeWatercolorWidthPx(stroke.baseSize, scale, avgPressure)
        val path = buildSmoothPath(pts, width, height)
        val bounds = computeBounds(pts, width, height, strokeWidthPx * 2.4f)

        // Isolate entire wet stroke into a luminous translucent layer so wet-on-wet washes stay glowing
        val washAlpha = computeWatercolorWashAlpha(avgPressure, stroke.opacity)
        val saveCount = canvas.saveLayerAlpha(bounds, washAlpha)

        // Pass 1: Soft water capillary halo (bleeds softly into cotton paper fibers)
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(78, r, g, b)
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 1.30f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(2f, strokeWidthPx * 0.26f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, haloPaint)

        // Pass 2: Richer pigment edge pooling (darker capillary ring at dried boundary)
        val edgeColor = Color.rgb((r * 0.76f).toInt(), (g * 0.76f).toInt(), (b * 0.76f).toInt())
        val edgeBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(168, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 1.04f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(1.4f, strokeWidthPx * 0.065f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, edgeBloomPaint)

        // Pass 3: Luminous translucent water core (brighter center accentuates dried pigment rim)
        val coreColor = Color.rgb(
            min(255, (r + (255 - r) * 0.30f).toInt()),
            min(255, (g + (255 - g) * 0.30f).toInt()),
            min(255, (b + (255 - b) * 0.30f).toInt())
        )
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(192, Color.red(coreColor), Color.green(coreColor), Color.blue(coreColor))
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 0.74f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(1.5f, strokeWidthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, corePaint)

        // Pass 4: Cold-press cotton paper-tooth pigment granulation speckles
        val grainShader = BitmapShader(getGraphiteGrainBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = edgeColor
            alpha = 78
            shader = grainShader
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 0.94f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, grainPaint)

        canvas.restoreToCount(saveCount)
    }

    private fun drawFillSilhouette(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.size < 3) return
        val path = buildSmoothPath(pts, width, height)
        path.close()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke.colorArgb.toInt()
            style = Paint.Style.FILL
            alpha = (stroke.opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
        }
        canvas.drawPath(path, paint)
    }

    private fun drawEraser(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val avgPressure = pts.map { sanitizePressure(it.pressure) }.average().toFloat().coerceIn(0.25f, 1f)
        val widthPx = computeEraserWidthPx(stroke.baseSize, scale, avgPressure)
        val path = buildSmoothPath(pts, width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            style = Paint.Style.STROKE
            strokeWidth = widthPx
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            if (stroke.isSoftEraser) {
                maskFilter = BlurMaskFilter(max(2f, widthPx * 0.25f), BlurMaskFilter.Blur.NORMAL)
            }
        }
        if (pts.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(
                sanitizeCoord(pts[0].x) * width,
                sanitizeCoord(pts[0].y) * height,
                widthPx * 0.5f,
                paint
            )
        } else {
            canvas.drawPath(path, paint)
        }
    }

    /**
     * Softly samples underlying dry ink pigments and drags/feathers them along the smudge path.
     */
    private fun drawSmudge(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float,
        sourceInkBitmap: Bitmap?
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.size < 2 || sourceInkBitmap == null || sourceInkBitmap.isRecycled) return
        val bmpW = sourceInkBitmap.width
        val bmpH = sourceInkBitmap.height
        if (bmpW <= 0 || bmpH <= 0) return
        val safeBase = if (stroke.baseSize.isFinite()) stroke.baseSize.coerceAtLeast(1f) else 28f
        val baseRadius = (safeBase * scale * 0.65f).coerceIn(8f, 52f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(max(2f, baseRadius * 0.55f), BlurMaskFilter.Blur.NORMAL)
        }

        var carriedColor: Int? = null
        for (i in 0 until pts.size - 1) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            val nx0 = sanitizeCoord(p0.x)
            val ny0 = sanitizeCoord(p0.y)
            val px = (nx0 * bmpW).toInt().coerceIn(0, bmpW - 1)
            val py = (ny0 * bmpH).toInt().coerceIn(0, bmpH - 1)
            val sampled = sourceInkBitmap.getPixel(px, py)
            val sampledAlpha = Color.alpha(sampled)
            if (sampledAlpha > 14) {
                carriedColor = if (carriedColor == null) {
                    sampled
                } else {
                    blendArgb(carriedColor, sampled, 0.42f)
                }
            }
            val colorToStamp = carriedColor ?: continue
            val x0 = nx0 * width
            val y0 = ny0 * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val radius = (baseRadius * (0.82f + sanitizePressure(p0.pressure) * 0.36f)).coerceIn(6f, 60f)
            val dist = hypot(x1 - x0, y1 - y0)
            val steps = max(1, (dist / max(3f, radius * 0.35f)).toInt()).coerceAtMost(18)
            paint.color = Color.argb(
                (Color.alpha(colorToStamp) * 0.24f).toInt().coerceIn(10, 88),
                Color.red(colorToStamp),
                Color.green(colorToStamp),
                Color.blue(colorToStamp)
            )
            for (s in 1..steps) {
                val t = s.toFloat() / steps
                canvas.drawCircle(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, radius, paint)
            }
        }
    }

    private fun blendArgb(c1: Int, c2: Int, ratio: Float): Int {
        val inv = 1f - ratio
        return Color.argb(
            (Color.alpha(c1) * inv + Color.alpha(c2) * ratio).toInt().coerceIn(0, 255),
            (Color.red(c1) * inv + Color.red(c2) * ratio).toInt().coerceIn(0, 255),
            (Color.green(c1) * inv + Color.green(c2) * ratio).toInt().coerceIn(0, 255),
            (Color.blue(c1) * inv + Color.blue(c2) * ratio).toInt().coerceIn(0, 255)
        )
    }

    private fun buildSmoothPath(pts: List<StrokePoint>, width: Float, height: Float): Path {
        val path = Path()
        if (pts.isEmpty()) return path
        val x0 = sanitizeCoord(pts[0].x) * width
        val y0 = sanitizeCoord(pts[0].y) * height
        path.moveTo(x0, y0)
        if (pts.size == 1) {
            path.lineTo(x0 + 0.5f, y0 + 0.5f)
            return path
        }
        for (i in 1 until pts.size - 1) {
            val prevX = sanitizeCoord(pts[i].x) * width
            val prevY = sanitizeCoord(pts[i].y) * height
            val nextX = sanitizeCoord(pts[i + 1].x) * width
            val nextY = sanitizeCoord(pts[i + 1].y) * height
            path.quadTo(prevX, prevY, (prevX + nextX) * 0.5f, (prevY + nextY) * 0.5f)
        }
        val last = pts.last()
        path.lineTo(sanitizeCoord(last.x) * width, sanitizeCoord(last.y) * height)
        return path
    }

    /**
     * Stateful live wet-ink rendering session that incrementally rasterizes only newly finalized
     * stroke segments onto a reusable offscreen bitmap, eliminating O(P^2) re-rendering and
     * per-frame / per-stamp Paint, Path, RectF, Matrix, BitmapShader, and BlurMaskFilter allocations.
     */
    class LiveStrokeSession {
        var tool: BrushTool = BrushTool.FOUNTAIN_PEN
            private set
        var compositeAlpha: Int = 255
            private set
        var totalSegmentsProcessed: Int = 0
            private set
        var isActive: Boolean = false
            private set

        private var colorArgb: Long = 0xFF1F1C19L
        private var baseSize: Float = 5.5f
        private var opacity: Float = 1f
        private var isSmartShape: Boolean = false
        private var isSoftEraser: Boolean = false
        private var width: Float = 1f
        private var height: Float = 1f
        private var scale: Float = 1f
        private var strokeSeed: Int = 0

        // Incremental 3-point smoothing buffer: indices 0 until finalizedSmoothCount are immutable.
        private val smoothedPoints = ArrayList<StrokePoint>(256)
        private var finalizedSmoothCount: Int = 0
        private var initialDotDrawn: Boolean = false
        private var nextSegmentIndex: Int = 0

        // Fountain pen sequential state
        private var prevWidth: Float = 1f

        // Pencil sequential state
        private var pencilRng: Random = Random(0)

        // Marker geometry cache
        private var markerNibW: Float = 6f
        private var markerNibH: Float = 2f

        // Watercolor incremental state
        private var pressureSum: Float = 0f
        private var pressureCount: Int = 0
        private var wcNextQuadIndex: Int = 1
        private var wcLastX: Float = 0f
        private var wcLastY: Float = 0f
        private var wcCachedWidthPx: Float = -1f
        private var wcStrokeWidthPx: Float = 10f
        private var wcBlurRadiusHalo: Float = 2f

        // Smudge sequential state
        private var carriedColor: Int? = null
        private var smudgeRadius: Float = 12f
        private var smudgeCachedRadius: Float = -1f

        // Eraser incremental mask state
        private var eraserNextQuadIndex: Int = 1
        private var eraserLastX: Float = 0f
        private var eraserLastY: Float = 0f
        private var eraserStrokeWidthPx: Float = 8f
        private var eraserCachedWidthPx: Float = -1f
        private var eraserBlurRadius: Float = 0f
        private var eraserTailCachedWidthPx: Float = -1f
        private var eraserTailCachedSoft: Boolean = false

        // Reusable scratch & graphics objects (allocated once per session instance)
        private val reusablePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val markerCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val reusableRectF = RectF()
        private val reusableMatrix = Matrix()
        private val reusablePath = Path()
        private val dirtyRect = RectF()
        private var graphiteShader: BitmapShader? = null

        private val wcHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wcEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wcCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wcGrainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val smudgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val eraserMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val eraserTailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }

        private fun ensureGraphiteShader(): BitmapShader {
            return graphiteShader ?: BitmapShader(
                getGraphiteGrainBitmap(),
                Shader.TileMode.REPEAT,
                Shader.TileMode.REPEAT
            ).also { graphiteShader = it }
        }

        /**
         * Returns the live eraser radius in view pixels matching the active pressure-averaged stroke width.
         */
        fun getCurrentEraserRadiusPx(viewWidth: Float): Float {
            val avgPressure = if (pressureCount > 0) {
                (pressureSum / pressureCount).coerceIn(0.25f, 1f)
            } else {
                0.5f
            }
            val vScale = (if (viewWidth.isFinite()) viewWidth.coerceAtLeast(1f) else 1f) / 1000f
            return computeEraserWidthPx(baseSize, vScale, avgPressure) * 0.5f
        }

        fun begin(
            tool: BrushTool,
            colorArgb: Long,
            baseSize: Float,
            opacity: Float,
            isSmartShape: Boolean,
            width: Float,
            height: Float,
            strokeSeed: Int = "wet_live".hashCode(),
            isSoftEraser: Boolean = false
        ) {
            this.tool = tool
            this.colorArgb = colorArgb
            this.baseSize = if (baseSize.isFinite()) baseSize.coerceAtLeast(0.5f) else tool.defaultSize
            this.opacity = if (opacity.isFinite()) opacity.coerceIn(0f, 1f) else 1f
            this.isSmartShape = isSmartShape
            this.isSoftEraser = isSoftEraser
            this.width = (if (width.isFinite()) width else 1f).coerceAtLeast(1f)
            this.height = (if (height.isFinite()) height else 1f).coerceAtLeast(1f)
            this.scale = (this.width / 1000f).coerceAtLeast(0.001f)
            this.strokeSeed = strokeSeed

            this.smoothedPoints.clear()
            this.finalizedSmoothCount = 0
            this.initialDotDrawn = false
            this.nextSegmentIndex = 0
            this.totalSegmentsProcessed = 0
            this.isActive = true

            val colorInt = colorArgb.toInt()
            val r = Color.red(colorInt)
            val g = Color.green(colorInt)
            val b = Color.blue(colorInt)

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    val baseRadius = (this.baseSize * scale * 0.55f).coerceAtLeast(1.1f)
                    prevWidth = baseRadius * 0.40f
                    compositeAlpha = 255
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = colorInt
                    reusablePaint.style = Paint.Style.FILL
                    reusablePaint.alpha = (this.opacity * 255f).toInt().coerceIn(0, 255)
                }
                BrushTool.PENCIL -> {
                    pencilRng = Random(strokeSeed)
                    compositeAlpha = 255
                    val shader = ensureGraphiteShader()
                    val grainScale = max(0.68f, scale * 0.88f)
                    reusableMatrix.reset()
                    reusableMatrix.setScale(grainScale, grainScale)
                    shader.setLocalMatrix(reusableMatrix)
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = colorInt
                    reusablePaint.shader = shader
                    reusablePaint.style = Paint.Style.FILL
                }
                BrushTool.MARKER -> {
                    markerNibW = (this.baseSize * scale * 0.86f).coerceAtLeast(6f)
                    markerNibH = markerNibW * 0.30f
                    compositeAlpha = computeMarkerCompositeAlpha(this.opacity)
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = Color.argb(214, r, g, b)
                    reusablePaint.style = Paint.Style.FILL
                    markerCorePaint.color = Color.argb(255, r, g, b)
                }
                BrushTool.WATERCOLOR -> {
                    pressureSum = 0f
                    pressureCount = 0
                    wcNextQuadIndex = 1
                    wcLastX = 0f
                    wcLastY = 0f
                    wcCachedWidthPx = -1f
                    val edgeColor = Color.rgb((r * 0.76f).toInt(), (g * 0.76f).toInt(), (b * 0.76f).toInt())
                    val coreColor = Color.rgb(
                        min(255, (r + (255 - r) * 0.30f).toInt()),
                        min(255, (g + (255 - g) * 0.30f).toInt()),
                        min(255, (b + (255 - b) * 0.30f).toInt())
                    )
                    wcHaloPaint.color = Color.argb(78, r, g, b)
                    wcEdgePaint.color = Color.argb(168, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
                    wcCorePaint.color = Color.argb(192, Color.red(coreColor), Color.green(coreColor), Color.blue(coreColor))

                    val shader = ensureGraphiteShader()
                    reusableMatrix.reset()
                    shader.setLocalMatrix(reusableMatrix)
                    wcGrainPaint.color = edgeColor
                    wcGrainPaint.alpha = 78
                    wcGrainPaint.shader = shader
                    updateWatercolorWidthAndAlpha(0.5f)
                }
                BrushTool.SMUDGE -> {
                    carriedColor = null
                    compositeAlpha = 255
                    smudgeRadius = (this.baseSize * scale * 0.65f).coerceIn(8f, 52f)
                    if (abs(smudgeRadius - smudgeCachedRadius) > 0.5f) {
                        smudgePaint.maskFilter = BlurMaskFilter(
                            max(2f, smudgeRadius * 0.55f),
                            BlurMaskFilter.Blur.NORMAL
                        )
                        smudgeCachedRadius = smudgeRadius
                    }
                }
                BrushTool.ERASER -> {
                    pressureSum = 0f
                    pressureCount = 0
                    eraserNextQuadIndex = 1
                    eraserLastX = 0f
                    eraserLastY = 0f
                    eraserCachedWidthPx = -1f
                    eraserBlurRadius = 0f
                    eraserTailCachedWidthPx = -1f
                    eraserTailCachedSoft = false
                    compositeAlpha = 255
                    eraserMaskPaint.color = Color.BLACK
                    eraserMaskPaint.alpha = 255
                    eraserMaskPaint.style = Paint.Style.STROKE
                    eraserMaskPaint.maskFilter = null
                    eraserTailPaint.color = Color.BLACK
                    eraserTailPaint.alpha = 255
                    eraserTailPaint.style = Paint.Style.STROKE
                    eraserTailPaint.maskFilter = null
                    updateEraserWidth(0.5f)
                }
                else -> {
                    compositeAlpha = 255
                }
            }
        }

        fun reset() {
            isActive = false
            isSoftEraser = false
            smoothedPoints.clear()
            finalizedSmoothCount = 0
            initialDotDrawn = false
            nextSegmentIndex = 0
            totalSegmentsProcessed = 0
            pressureSum = 0f
            pressureCount = 0
            wcNextQuadIndex = 1
            eraserNextQuadIndex = 1
            eraserLastX = 0f
            eraserLastY = 0f
            eraserCachedWidthPx = -1f
            eraserBlurRadius = 0f
            eraserTailCachedWidthPx = -1f
            eraserTailCachedSoft = false
            carriedColor = null
            compositeAlpha = 255
        }

        fun getFinalizedSmoothedPoints(): List<StrokePoint> = smoothedPoints

        /**
         * Incrementally advances smoothing and rasterizes only newly finalized segments onto [wetCanvas].
         */
        fun appendPoints(
            wetCanvas: Canvas,
            rawPoints: List<StrokePoint>,
            sourceInkBitmap: Bitmap? = null,
            includeTail: Boolean = false
        ) {
            if (!isActive || rawPoints.isEmpty()) return

            // 1. Incrementally finalize smoothed points:
            // Index 0 is immediately finalized; interior index i (1..raw.size-2) finalizes once raw[i+1] exists.
            if (finalizedSmoothCount == 0) {
                val p0 = rawPoints[0]
                smoothedPoints.add(p0)
                finalizedSmoothCount = 1
                if (tool == BrushTool.WATERCOLOR || tool == BrushTool.ERASER) {
                    pressureSum += sanitizePressure(p0.pressure)
                    pressureCount++
                    if (tool == BrushTool.WATERCOLOR) {
                        updateWatercolorWidthAndAlpha(pressureSum / pressureCount)
                    } else {
                        updateEraserWidth(pressureSum / pressureCount)
                    }
                }
            }
            val targetFinalized = if (rawPoints.size >= 3) rawPoints.size - 1 else 1
            for (i in finalizedSmoothCount until targetFinalized) {
                val a = rawPoints[i - 1]
                val b = rawPoints[i]
                val c = rawPoints[i + 1]
                val smoothed = b.copy(
                    x = a.x * 0.2f + b.x * 0.6f + c.x * 0.2f,
                    y = a.y * 0.2f + b.y * 0.6f + c.y * 0.2f,
                    pressure = a.pressure * 0.2f + b.pressure * 0.6f + c.pressure * 0.2f
                )
                smoothedPoints.add(smoothed)
                if (tool == BrushTool.WATERCOLOR || tool == BrushTool.ERASER) {
                    pressureSum += sanitizePressure(smoothed.pressure)
                    pressureCount++
                }
            }
            if (targetFinalized > finalizedSmoothCount) {
                finalizedSmoothCount = targetFinalized
                if (pressureCount > 0) {
                    if (tool == BrushTool.WATERCOLOR) {
                        updateWatercolorWidthAndAlpha(pressureSum / pressureCount)
                    } else if (tool == BrushTool.ERASER) {
                        updateEraserWidth(pressureSum / pressureCount)
                    }
                }
            }

            if (includeTail && rawPoints.size >= 2 && smoothedPoints.size < rawPoints.size) {
                val last = rawPoints.last()
                smoothedPoints.add(last)
                finalizedSmoothCount = smoothedPoints.size
                if (tool == BrushTool.WATERCOLOR || tool == BrushTool.ERASER) {
                    pressureSum += sanitizePressure(last.pressure)
                    pressureCount++
                    if (tool == BrushTool.WATERCOLOR) {
                        updateWatercolorWidthAndAlpha(pressureSum / pressureCount)
                    } else {
                        updateEraserWidth(pressureSum / pressureCount)
                    }
                }
            }

            // 2. Rasterize newly finalized segments for the active brush
            when (tool) {
                BrushTool.FOUNTAIN_PEN -> appendFountainPen(wetCanvas)
                BrushTool.PENCIL -> appendPencil(wetCanvas)
                BrushTool.MARKER -> appendMarker(wetCanvas)
                BrushTool.WATERCOLOR -> appendWatercolor(wetCanvas, includeTail)
                BrushTool.SMUDGE -> appendSmudge(wetCanvas, sourceInkBitmap)
                BrushTool.ERASER -> appendEraser(wetCanvas, includeTail)
                else -> Unit
            }
        }

        /**
         * Re-initializes the session and renders the full [points] list (used for smart-shape snap / unsnap
         * or mid-stroke view resize).
         */
        fun rebuildFull(
            wetCanvas: Canvas,
            tool: BrushTool,
            colorArgb: Long,
            baseSize: Float,
            opacity: Float,
            isSmartShape: Boolean,
            width: Float,
            height: Float,
            points: List<StrokePoint>,
            sourceInkBitmap: Bitmap? = null,
            strokeSeed: Int = "wet_live".hashCode(),
            isSoftEraser: Boolean = false
        ) {
            begin(tool, colorArgb, baseSize, opacity, isSmartShape, width, height, strokeSeed, isSoftEraser)
            appendPoints(wetCanvas, points, sourceInkBitmap, includeTail = isSmartShape)
        }

        /**
         * Draws a non-mutating 1-segment live tail preview from the last finalized point to [rawPoints.last]
         * in view coordinates so the ink reaches the exact touch tip with zero lag and zero double-stamping
         * on [wetInkBitmap].
         */
        fun drawLiveTailPreview(
            canvas: Canvas,
            rawPoints: List<StrokePoint>,
            viewWidth: Float,
            viewHeight: Float,
            sourceInkBitmap: Bitmap? = null
        ) {
            if (!isActive || rawPoints.size < 2 || finalizedSmoothCount == 0) return
            if (!viewWidth.isFinite() || !viewHeight.isFinite() || viewWidth <= 0f || viewHeight <= 0f) return
            if (tool == BrushTool.MARKER || tool == BrushTool.WATERCOLOR) return

            val p0 = smoothedPoints[finalizedSmoothCount - 1]
            val p1 = rawPoints.last()
            val vScale = (viewWidth / 1000f).coerceAtLeast(0.001f)
            val x0 = sanitizeCoord(p0.x) * viewWidth
            val y0 = sanitizeCoord(p0.y) * viewHeight
            val x1 = sanitizeCoord(p1.x) * viewWidth
            val y1 = sanitizeCoord(p1.y) * viewHeight
            val dist = hypot(x1 - x0, y1 - y0)
            if (tool != BrushTool.ERASER && dist < 0.25f) return

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    val baseRadius = (baseSize * vScale * 0.55f).coerceAtLeast(1.1f)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (dist / vScale) / dt
                    val targetRadius = computeFountainPenTargetRadius(baseRadius, speed, p1.pressure, 1.0f)
                    val ratio = viewWidth / width.coerceAtLeast(1f)
                    val r0 = prevWidth * ratio
                    val r1 = r0 * 0.52f + targetRadius * 0.48f
                    val steps = max(1, (dist / max(1.1f, min(r0, r1) * 0.40f)).toInt()).coerceAtMost(40)
                    for (s in 0..steps) {
                        val t = s.toFloat() / steps
                        canvas.drawCircle(
                            x0 + (x1 - x0) * t,
                            y0 + (y1 - y0) * t,
                            r0 + (r1 - r0) * t,
                            reusablePaint
                        )
                    }
                }
                BrushTool.PENCIL -> {
                    val baseSizePx = (baseSize * vScale * 0.66f).coerceAtLeast(1.4f)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (dist / vScale) / dt
                    val pressure = sanitizePressure(p0.pressure)
                    val tilt = sanitizeTilt(p0.tilt)
                    val orientDeg = Math.toDegrees(sanitizeOrientation(p0.orientation).toDouble()).toFloat()
                    val tiltFactor = ((tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
                    val radiusX = baseSizePx * (0.62f + pressure * 0.68f) * (1f + tiltFactor * 2.45f)
                    val radiusY = baseSizePx * (0.52f + pressure * 0.56f) * (1f + tiltFactor * 0.52f)
                    reusablePaint.alpha = computePencilAlpha(pressure, speed, tiltFactor, opacity)
                    val steps = max(1, (dist / max(1.5f, baseSizePx * 0.52f)).toInt()).coerceAtMost(34)
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps
                        val cx = x0 + (x1 - x0) * t
                        val cy = y0 + (y1 - y0) * t
                        if (tiltFactor > 0.15f) {
                            canvas.save()
                            canvas.translate(cx, cy)
                            canvas.rotate(orientDeg)
                            reusableRectF.set(-radiusX, -radiusY, radiusX, radiusY)
                            canvas.drawOval(reusableRectF, reusablePaint)
                            canvas.restore()
                        } else {
                            canvas.drawCircle(cx, cy, radiusX, reusablePaint)
                        }
                    }
                }
                BrushTool.SMUDGE -> {
                    val colorToStamp = carriedColor ?: return
                    if (sourceInkBitmap == null || sourceInkBitmap.isRecycled) return
                    val baseR = (baseSize * vScale * 0.65f).coerceIn(8f, 52f)
                    val r = (baseR * (0.82f + sanitizePressure(p0.pressure) * 0.36f)).coerceIn(6f, 60f)
                    val steps = max(1, (dist / max(3f, r * 0.35f)).toInt()).coerceAtMost(18)
                    smudgePaint.color = Color.argb(
                        (Color.alpha(colorToStamp) * 0.24f).toInt().coerceIn(10, 88),
                        Color.red(colorToStamp),
                        Color.green(colorToStamp),
                        Color.blue(colorToStamp)
                    )
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps
                        canvas.drawCircle(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, r, smudgePaint)
                    }
                }
                BrushTool.ERASER -> {
                    val ratioX = viewWidth / width.coerceAtLeast(1f)
                    val ratioY = viewHeight / height.coerceAtLeast(1f)
                    val startX = if (initialDotDrawn) eraserLastX * ratioX else x0
                    val startY = if (initialDotDrawn) eraserLastY * ratioY else y0
                    if (hypot(x0 - startX, y0 - startY) + dist < 0.25f) return

                    val avgPressure = if (pressureCount > 0) {
                        (pressureSum / pressureCount).coerceIn(0.25f, 1f)
                    } else {
                        sanitizePressure(p1.pressure).coerceIn(0.25f, 1f)
                    }
                    val tailWidthPx = computeEraserWidthPx(baseSize, vScale, avgPressure)
                    eraserTailPaint.strokeWidth = tailWidthPx
                    // Hardware-accelerated BlurMaskFilter is unsupported below API 28 (minSdk = 24)
                    val allowTailBlur = isSoftEraser &&
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P || !canvas.isHardwareAccelerated)
                    if (allowTailBlur) {
                        if (!eraserTailCachedSoft ||
                            eraserTailCachedWidthPx < 0f ||
                            abs(tailWidthPx - eraserTailCachedWidthPx) > 1.5f
                        ) {
                            eraserTailCachedWidthPx = tailWidthPx
                            eraserTailCachedSoft = true
                            eraserTailPaint.maskFilter = BlurMaskFilter(
                                max(2f, tailWidthPx * 0.25f),
                                BlurMaskFilter.Blur.NORMAL
                            )
                        }
                    } else if (eraserTailPaint.maskFilter != null || eraserTailCachedSoft) {
                        eraserTailPaint.maskFilter = null
                        eraserTailCachedSoft = false
                        eraserTailCachedWidthPx = -1f
                    }

                    reusablePath.reset()
                    reusablePath.moveTo(startX, startY)
                    if (finalizedSmoothCount >= 2) {
                        reusablePath.quadTo(x0, y0, (x0 + x1) * 0.5f, (y0 + y1) * 0.5f)
                        reusablePath.lineTo(x1, y1)
                    } else {
                        reusablePath.lineTo(x1, y1)
                    }
                    canvas.drawPath(reusablePath, eraserTailPaint)
                }
                else -> Unit
            }
        }

        private fun updateEraserWidth(avgPressureRaw: Float) {
            val widthPx = computeEraserWidthPx(baseSize, scale, avgPressureRaw)
            eraserStrokeWidthPx = widthPx
            eraserMaskPaint.strokeWidth = widthPx
            if (isSoftEraser) {
                if (eraserCachedWidthPx < 0f || abs(widthPx - eraserCachedWidthPx) > 1.5f) {
                    eraserCachedWidthPx = widthPx
                    eraserBlurRadius = max(2f, widthPx * 0.25f)
                    eraserMaskPaint.maskFilter = BlurMaskFilter(eraserBlurRadius, BlurMaskFilter.Blur.NORMAL)
                }
            } else if (eraserMaskPaint.maskFilter != null) {
                eraserMaskPaint.maskFilter = null
                eraserBlurRadius = 0f
                eraserCachedWidthPx = -1f
            }
        }

        private fun updateWatercolorWidthAndAlpha(avgPressureRaw: Float) {
            val widthPx = computeWatercolorWidthPx(baseSize, scale, avgPressureRaw)
            wcStrokeWidthPx = widthPx
            compositeAlpha = computeWatercolorWashAlpha(avgPressureRaw, opacity)
            if (wcCachedWidthPx < 0f || abs(widthPx - wcCachedWidthPx) > 1.5f) {
                wcCachedWidthPx = widthPx
                wcBlurRadiusHalo = max(2f, widthPx * 0.26f)
                wcHaloPaint.strokeWidth = widthPx * 1.30f
                wcHaloPaint.maskFilter = BlurMaskFilter(wcBlurRadiusHalo, BlurMaskFilter.Blur.NORMAL)
                wcEdgePaint.strokeWidth = widthPx * 1.04f
                wcEdgePaint.maskFilter = BlurMaskFilter(max(1.4f, widthPx * 0.065f), BlurMaskFilter.Blur.NORMAL)
                wcCorePaint.strokeWidth = widthPx * 0.74f
                wcCorePaint.maskFilter = BlurMaskFilter(max(1.5f, widthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
                wcGrainPaint.strokeWidth = widthPx * 0.94f
            }
        }

        private fun appendFountainPen(canvas: Canvas) {
            val baseRadius = (baseSize * scale * 0.55f).coerceAtLeast(1.1f)
            if (!initialDotDrawn && finalizedSmoothCount >= 1) {
                val p = smoothedPoints[0]
                val r = baseRadius * (0.58f + sanitizePressure(p.pressure).pow(0.85f) * 0.78f)
                canvas.drawCircle(
                    sanitizeCoord(p.x) * width,
                    sanitizeCoord(p.y) * height,
                    r,
                    reusablePaint
                )
                initialDotDrawn = true
            }
            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val i = nextSegmentIndex
                val p0 = smoothedPoints[i]
                val p1 = smoothedPoints[i + 1]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val x1 = sanitizeCoord(p1.x) * width
                val y1 = sanitizeCoord(p1.y) * height
                val dist = hypot(x1 - x0, y1 - y0)
                val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                val speed = (dist / scale) / dt
                val taper = when {
                    isSmartShape -> 1.0f
                    i < 6 -> 0.38f + smoothStep(i / 6f) * 0.62f
                    else -> 1.0f
                }
                val targetRadius = computeFountainPenTargetRadius(baseRadius, speed, p1.pressure, taper)
                val r0 = prevWidth
                val r1 = prevWidth * 0.52f + targetRadius * 0.48f
                prevWidth = r1

                val steps = max(1, (dist / max(1.1f, min(r0, r1) * 0.40f)).toInt()).coerceAtMost(40)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val cx = x0 + (x1 - x0) * t
                    val cy = y0 + (y1 - y0) * t
                    val cr = r0 + (r1 - r0) * t
                    canvas.drawCircle(cx, cy, cr, reusablePaint)
                }
                nextSegmentIndex++
                totalSegmentsProcessed++
            }
        }

        private fun appendPencil(canvas: Canvas) {
            val baseSizePx = (baseSize * scale * 0.66f).coerceAtLeast(1.4f)
            if (!initialDotDrawn && finalizedSmoothCount == 1) {
                val p0 = smoothedPoints[0]
                stampPencilSegment(canvas, p0, p0, baseSizePx)
                initialDotDrawn = true
                return
            }
            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                stampPencilSegment(canvas, p0, p1, baseSizePx)
                nextSegmentIndex++
                totalSegmentsProcessed++
            }
        }

        private fun stampPencilSegment(canvas: Canvas, p0: StrokePoint, p1: StrokePoint, baseSizePx: Float) {
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val dist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            val speed = (dist / scale) / dt

            val pressure = sanitizePressure(p0.pressure)
            val tilt = sanitizeTilt(p0.tilt)
            val orientDeg = Math.toDegrees(sanitizeOrientation(p0.orientation).toDouble()).toFloat()
            val tiltFactor = ((tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
            val radiusX = baseSizePx * (0.62f + pressure * 0.68f) * (1f + tiltFactor * 2.45f)
            val radiusY = baseSizePx * (0.52f + pressure * 0.56f) * (1f + tiltFactor * 0.52f)
            reusablePaint.alpha = computePencilAlpha(pressure, speed, tiltFactor, opacity)

            val steps = max(1, (dist / max(1.5f, baseSizePx * 0.52f)).toInt()).coerceAtMost(34)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                if (tiltFactor > 0.15f) {
                    canvas.save()
                    canvas.translate(cx, cy)
                    canvas.rotate(orientDeg)
                    reusableRectF.set(-radiusX, -radiusY, radiusX, radiusY)
                    canvas.drawOval(reusableRectF, reusablePaint)
                    canvas.restore()
                } else {
                    val jx = (pencilRng.nextFloat() - 0.5f) * baseSizePx * 0.42f
                    val jy = (pencilRng.nextFloat() - 0.5f) * baseSizePx * 0.42f
                    val grainScale = 0.88f + pencilRng.nextFloat() * 0.24f
                    canvas.drawCircle(cx + jx, cy + jy, radiusX * grainScale, reusablePaint)
                }
            }
        }

        private fun appendMarker(canvas: Canvas) {
            val chiselAngle = -35f
            if (!initialDotDrawn && finalizedSmoothCount >= 1) {
                val p0 = smoothedPoints[0]
                val pMod = 0.88f + sanitizePressure(p0.pressure) * 0.24f
                drawChiselStampReusable(
                    canvas,
                    sanitizeCoord(p0.x) * width,
                    sanitizeCoord(p0.y) * height,
                    markerNibW * pMod,
                    markerNibH * pMod,
                    chiselAngle
                )
                initialDotDrawn = true
            }
            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val x1 = sanitizeCoord(p1.x) * width
                val y1 = sanitizeCoord(p1.y) * height
                val dist = hypot(x1 - x0, y1 - y0)
                val p0Mod = 0.88f + sanitizePressure(p0.pressure) * 0.24f
                val p1Mod = 0.88f + sanitizePressure(p1.pressure) * 0.24f
                val steps = max(1, (dist / max(1.4f, markerNibH * 0.42f)).toInt()).coerceAtMost(48)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val pMod = p0Mod + (p1Mod - p0Mod) * t
                    drawChiselStampReusable(
                        canvas,
                        x0 + (x1 - x0) * t,
                        y0 + (y1 - y0) * t,
                        markerNibW * pMod,
                        markerNibH * pMod,
                        chiselAngle
                    )
                }
                nextSegmentIndex++
                totalSegmentsProcessed++
            }
        }

        private fun drawChiselStampReusable(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            w: Float,
            h: Float,
            angleDeg: Float
        ) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(angleDeg)
            val corner = h * 0.24f
            reusableRectF.set(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f)
            canvas.drawRoundRect(reusableRectF, corner, corner, reusablePaint)
            reusableRectF.set(-w * 0.40f, -h * 0.24f, w * 0.40f, h * 0.24f)
            canvas.drawRoundRect(reusableRectF, corner * 0.65f, corner * 0.65f, markerCorePaint)
            canvas.restore()
        }

        private fun appendWatercolor(canvas: Canvas, includeTail: Boolean) {
            if (finalizedSmoothCount == 0) return

            if (!initialDotDrawn) {
                val p0 = smoothedPoints[0]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                wcLastX = x0
                wcLastY = y0
                wcNextQuadIndex = 1
                reusablePath.reset()
                reusablePath.moveTo(x0, y0)
                reusablePath.lineTo(x0 + 0.5f, y0 + 0.5f)
                val pad = wcStrokeWidthPx * 0.75f + wcBlurRadiusHalo * 2.5f
                dirtyRect.set(
                    (x0 - pad).coerceAtLeast(0f),
                    (y0 - pad).coerceAtLeast(0f),
                    (x0 + 0.5f + pad).coerceAtMost(width),
                    (y0 + 0.5f + pad).coerceAtMost(height)
                )
                drawWatercolorDirtyPath(canvas)
                initialDotDrawn = true
            }

            var hasNewQuads = false
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE

            val quadEnd = finalizedSmoothCount - 1
            while (wcNextQuadIndex < quadEnd) {
                val i = wcNextQuadIndex
                val ctrlX = sanitizeCoord(smoothedPoints[i].x) * width
                val ctrlY = sanitizeCoord(smoothedPoints[i].y) * height
                val nextX = sanitizeCoord(smoothedPoints[i + 1].x) * width
                val nextY = sanitizeCoord(smoothedPoints[i + 1].y) * height
                val midX = (ctrlX + nextX) * 0.5f
                val midY = (ctrlY + nextY) * 0.5f

                if (!hasNewQuads) {
                    reusablePath.reset()
                    reusablePath.moveTo(wcLastX, wcLastY)
                    minX = wcLastX
                    maxX = wcLastX
                    minY = wcLastY
                    maxY = wcLastY
                    hasNewQuads = true
                }
                reusablePath.quadTo(ctrlX, ctrlY, midX, midY)
                if (ctrlX < minX) minX = ctrlX
                if (ctrlY < minY) minY = ctrlY
                if (ctrlX > maxX) maxX = ctrlX
                if (ctrlY > maxY) maxY = ctrlY
                if (midX < minX) minX = midX
                if (midY < minY) minY = midY
                if (midX > maxX) maxX = midX
                if (midY > maxY) maxY = midY

                wcLastX = midX
                wcLastY = midY
                wcNextQuadIndex++
                totalSegmentsProcessed++
            }

            if (includeTail && finalizedSmoothCount >= 2) {
                val last = smoothedPoints[finalizedSmoothCount - 1]
                val lx = sanitizeCoord(last.x) * width
                val ly = sanitizeCoord(last.y) * height
                if (!hasNewQuads) {
                    reusablePath.reset()
                    reusablePath.moveTo(wcLastX, wcLastY)
                    minX = wcLastX
                    maxX = wcLastX
                    minY = wcLastY
                    maxY = wcLastY
                    hasNewQuads = true
                }
                reusablePath.lineTo(lx, ly)
                if (lx < minX) minX = lx
                if (ly < minY) minY = ly
                if (lx > maxX) maxX = lx
                if (ly > maxY) maxY = ly
                wcLastX = lx
                wcLastY = ly
                totalSegmentsProcessed++
            }

            if (hasNewQuads) {
                val pad = wcStrokeWidthPx * 0.75f + wcBlurRadiusHalo * 2.5f
                dirtyRect.set(
                    (minX - pad).coerceAtLeast(0f),
                    (minY - pad).coerceAtLeast(0f),
                    (maxX + pad).coerceAtMost(width),
                    (maxY + pad).coerceAtMost(height)
                )
                drawWatercolorDirtyPath(canvas)
            }
        }

        private fun drawWatercolorDirtyPath(canvas: Canvas) {
            val saveCount = canvas.save()
            canvas.clipRect(dirtyRect)
            canvas.drawPath(reusablePath, wcHaloPaint)
            canvas.drawPath(reusablePath, wcEdgePaint)
            canvas.drawPath(reusablePath, wcCorePaint)
            canvas.drawPath(reusablePath, wcGrainPaint)
            canvas.restoreToCount(saveCount)
        }

        private fun appendSmudge(canvas: Canvas, sourceInkBitmap: Bitmap?) {
            if (sourceInkBitmap == null || sourceInkBitmap.isRecycled) return
            val bmpW = sourceInkBitmap.width
            val bmpH = sourceInkBitmap.height
            if (bmpW <= 0 || bmpH <= 0) return

            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                val nx0 = sanitizeCoord(p0.x)
                val ny0 = sanitizeCoord(p0.y)
                val px = (nx0 * bmpW).toInt().coerceIn(0, bmpW - 1)
                val py = (ny0 * bmpH).toInt().coerceIn(0, bmpH - 1)
                val sampled = sourceInkBitmap.getPixel(px, py)
                val sampledAlpha = Color.alpha(sampled)
                if (sampledAlpha > 14) {
                    carriedColor = if (carriedColor == null) {
                        sampled
                    } else {
                        blendArgb(carriedColor!!, sampled, 0.42f)
                    }
                }
                val colorToStamp = carriedColor
                if (colorToStamp != null) {
                    val x0 = nx0 * width
                    val y0 = ny0 * height
                    val x1 = sanitizeCoord(p1.x) * width
                    val y1 = sanitizeCoord(p1.y) * height
                    val radius = (smudgeRadius * (0.82f + sanitizePressure(p0.pressure) * 0.36f)).coerceIn(6f, 60f)
                    val dist = hypot(x1 - x0, y1 - y0)
                    val steps = max(1, (dist / max(3f, radius * 0.35f)).toInt()).coerceAtMost(18)
                    smudgePaint.color = Color.argb(
                        (Color.alpha(colorToStamp) * 0.24f).toInt().coerceIn(10, 88),
                        Color.red(colorToStamp),
                        Color.green(colorToStamp),
                        Color.blue(colorToStamp)
                    )
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps
                        canvas.drawCircle(
                            x0 + (x1 - x0) * t,
                            y0 + (y1 - y0) * t,
                            radius,
                            smudgePaint
                        )
                    }
                }
                nextSegmentIndex++
                totalSegmentsProcessed++
            }
        }

        private fun appendEraser(canvas: Canvas, includeTail: Boolean) {
            if (finalizedSmoothCount == 0) return

            if (!initialDotDrawn) {
                val p0 = smoothedPoints[0]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                eraserLastX = x0
                eraserLastY = y0
                eraserNextQuadIndex = 1
                eraserMaskPaint.style = Paint.Style.FILL
                canvas.drawCircle(x0, y0, eraserStrokeWidthPx * 0.5f, eraserMaskPaint)
                eraserMaskPaint.style = Paint.Style.STROKE
                initialDotDrawn = true
            }

            var hasNewQuads = false
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE

            val quadEnd = finalizedSmoothCount - 1
            while (eraserNextQuadIndex < quadEnd) {
                val i = eraserNextQuadIndex
                val ctrlX = sanitizeCoord(smoothedPoints[i].x) * width
                val ctrlY = sanitizeCoord(smoothedPoints[i].y) * height
                val nextX = sanitizeCoord(smoothedPoints[i + 1].x) * width
                val nextY = sanitizeCoord(smoothedPoints[i + 1].y) * height
                val midX = (ctrlX + nextX) * 0.5f
                val midY = (ctrlY + nextY) * 0.5f

                if (!hasNewQuads) {
                    reusablePath.reset()
                    reusablePath.moveTo(eraserLastX, eraserLastY)
                    minX = eraserLastX
                    maxX = eraserLastX
                    minY = eraserLastY
                    maxY = eraserLastY
                    hasNewQuads = true
                }
                reusablePath.quadTo(ctrlX, ctrlY, midX, midY)
                if (ctrlX < minX) minX = ctrlX
                if (ctrlY < minY) minY = ctrlY
                if (ctrlX > maxX) maxX = ctrlX
                if (ctrlY > maxY) maxY = ctrlY
                if (midX < minX) minX = midX
                if (midY < minY) minY = midY
                if (midX > maxX) maxX = midX
                if (midY > maxY) maxY = midY

                eraserLastX = midX
                eraserLastY = midY
                eraserNextQuadIndex++
                totalSegmentsProcessed++
            }

            if (includeTail && finalizedSmoothCount >= 2) {
                val last = smoothedPoints[finalizedSmoothCount - 1]
                val lx = sanitizeCoord(last.x) * width
                val ly = sanitizeCoord(last.y) * height
                if (!hasNewQuads) {
                    reusablePath.reset()
                    reusablePath.moveTo(eraserLastX, eraserLastY)
                    minX = eraserLastX
                    maxX = eraserLastX
                    minY = eraserLastY
                    maxY = eraserLastY
                    hasNewQuads = true
                }
                reusablePath.lineTo(lx, ly)
                if (lx < minX) minX = lx
                if (ly < minY) minY = ly
                if (lx > maxX) maxX = lx
                if (ly > maxY) maxY = ly
                eraserLastX = lx
                eraserLastY = ly
                totalSegmentsProcessed++
            }

            if (hasNewQuads) {
                val pad = eraserStrokeWidthPx * 0.7f + eraserBlurRadius * 2.5f
                dirtyRect.set(
                    (minX - pad).coerceAtLeast(0f),
                    (minY - pad).coerceAtLeast(0f),
                    (maxX + pad).coerceAtMost(width),
                    (maxY + pad).coerceAtMost(height)
                )
                val saveCount = canvas.save()
                canvas.clipRect(dirtyRect)
                canvas.drawPath(reusablePath, eraserMaskPaint)
                canvas.restoreToCount(saveCount)
            }
        }
    }

    /**
     * Gentle exponential anti-jitter filter preserving intentional corners while eliminating touch noise.
     */
    internal fun smoothPoints(raw: List<StrokePoint>): List<StrokePoint> {
        if (raw.size <= 2) return raw
        val out = ArrayList<StrokePoint>(raw.size)
        out.add(raw.first())
        for (i in 1 until raw.size - 1) {
            val a = raw[i - 1]
            val b = raw[i]
            val c = raw[i + 1]
            out.add(
                b.copy(
                    x = a.x * 0.2f + b.x * 0.6f + c.x * 0.2f,
                    y = a.y * 0.2f + b.y * 0.6f + c.y * 0.2f,
                    pressure = a.pressure * 0.2f + b.pressure * 0.6f + c.pressure * 0.2f
                )
            )
        }
        out.add(raw.last())
        return out
    }

    private fun computeBounds(
        pts: List<StrokePoint>,
        width: Float,
        height: Float,
        padding: Float
    ): RectF {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in pts) {
            val x = sanitizeCoord(p.x) * width
            val y = sanitizeCoord(p.y) * height
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        }
        return RectF(
            (minX - padding).coerceAtLeast(0f),
            (minY - padding).coerceAtLeast(0f),
            (maxX + padding).coerceAtMost(width),
            (maxY + padding).coerceAtMost(height)
        )
    }

    fun isPointInsidePolygon(px: Float, py: Float, polygon: List<StrokePoint>): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val xi = polygon[i].x
            val yi = polygon[i].y
            val xj = polygon[j].x
            val yj = polygon[j].y
            val intersect = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).takeIf { it != 0f } ?: 0.00001f) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }
}
