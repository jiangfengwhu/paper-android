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
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.PI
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
 * - Fountain Pen: velocity + stylus pressure calligraphy with Catmull-Rom smoothing & tapered endcaps
 * - Pencil: procedural graphite paper-tooth texture + stylus tilt side-shading
 * - Marker: 35° angled chisel-tip translucent layered pigment
 * - Watercolor: multi-pass wet-on-wet capillary bloom + subtle edge pigment pooling
 * - Fill: Paper's signature organic silhouette closure fill
 * - Eraser: soft/hard PorterDuff CLEAR on dedicated ink layer (preserves paper grain/templates)
 * - Smudge: pixel-sampling soft feathering & blending across underlying watercolor/pencil ink
 */
object StrokeRenderer {

    @Volatile
    private var graphiteGrainBitmap: Bitmap? = null

    private fun getGraphiteGrainBitmap(): Bitmap {
        return graphiteGrainBitmap ?: synchronized(this) {
            graphiteGrainBitmap ?: run {
                val size = 128
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
                val rng = Random(4207)
                val pixels = ByteArray(size * size)
                for (i in pixels.indices) {
                    val v = rng.nextFloat()
                    // Cold-press tooth valleys skip graphite; ridges catch dense pigment
                    val alpha = if (v > 0.34f) ((v - 0.34f) / 0.66f * 255f).toInt().coerceIn(0, 255) else 18
                    pixels[i] = alpha.toByte()
                }
                bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels))
                bmp.also { graphiteGrainBitmap = it }
            }
        }
    }

    fun renderStroke(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        sourceInkBitmap: Bitmap? = null
    ) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        val scale = width / 1000f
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
            alpha = (stroke.opacity * 255f).toInt().coerceIn(0, 255)
        }

        val baseRadius = (stroke.baseSize * scale * 0.55f).coerceAtLeast(1.1f)
        if (pts.size == 1) {
            val p = pts[0]
            canvas.drawCircle(p.x * width, p.y * height, baseRadius * (0.6f + p.pressure * 0.7f), paint)
            return
        }

        var prevWidth = baseRadius * 0.45f
        for (i in 0 until pts.size - 1) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            val x0 = p0.x * width
            val y0 = p0.y * height
            val x1 = p1.x * width
            val y1 = p1.y * height
            val dist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            // Velocity in normalized units per ms; Paper's signature: slow = rich thick ink, fast = crisp hairline
            val speed = (dist / scale) / dt
            val speedFactor = (1.35f - (speed * 0.55f)).coerceIn(0.32f, 1.38f)
            val pressureFactor = 0.55f + p1.pressure.coerceIn(0.05f, 1f) * 0.95f

            // Natural calligraphic entry/exit taper
            val progress = i.toFloat() / (pts.size - 1).coerceAtLeast(1)
            val taper = when {
                stroke.isSmartShape -> 1.0f
                progress < 0.08f -> 0.45f + (progress / 0.08f) * 0.55f
                progress > 0.88f -> 0.25f + ((1f - progress) / 0.12f) * 0.75f
                else -> 1.0f
            }

            val targetRadius = (baseRadius * speedFactor * pressureFactor * taper).coerceIn(0.6f, baseRadius * 2.1f)
            val r0 = prevWidth
            val r1 = prevWidth * 0.58f + targetRadius * 0.42f
            prevWidth = r1

            val steps = max(1, (dist / max(1.2f, min(r0, r1) * 0.45f)).toInt()).coerceAtMost(36)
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
        val matrix = Matrix().apply { setScale(max(0.7f, scale * 0.9f), max(0.7f, scale * 0.9f)) }
        shader.setLocalMatrix(matrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseColor
            this.shader = shader
            style = Paint.Style.FILL
        }

        val baseSize = (stroke.baseSize * scale * 0.65f).coerceAtLeast(1.4f)
        val rng = Random(stroke.id.hashCode())

        for (i in 0 until pts.size) {
            val p0 = pts[i]
            val p1 = pts[min(i + 1, pts.size - 1)]
            val x0 = p0.x * width
            val y0 = p0.y * height
            val x1 = p1.x * width
            val y1 = p1.y * height
            val dist = hypot(x1 - x0, y1 - y0)
            // Stylus Tilt support: tilting > 0.32 rad broadens into textured charcoal side-shading!
            val tiltFactor = ((p0.tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
            val radiusX = baseSize * (0.65f + p0.pressure * 0.65f) * (1f + tiltFactor * 2.4f)
            val radiusY = baseSize * (0.55f + p0.pressure * 0.55f) * (1f + tiltFactor * 0.5f)
            val alpha = ((0.42f + p0.pressure * 0.45f) * (1f - tiltFactor * 0.35f) * stroke.opacity * 255f)
                .toInt().coerceIn(28, 235)
            paint.alpha = alpha

            val steps = max(1, (dist / max(1.6f, baseSize * 0.55f)).toInt()).coerceAtMost(32)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                if (tiltFactor > 0.15f) {
                    canvas.save()
                    canvas.translate(cx, cy)
                    canvas.rotate(Math.toDegrees(p0.orientation.toDouble()).toFloat())
                    canvas.drawOval(RectF(-radiusX, -radiusY, radiusX, radiusY), paint)
                    canvas.restore()
                } else {
                    // Subtle organic tooth micro-jitter along pencil tip
                    val jx = (rng.nextFloat() - 0.5f) * baseSize * 0.35f
                    val jy = (rng.nextFloat() - 0.5f) * baseSize * 0.35f
                    canvas.drawCircle(cx + jx, cy + jy, radiusX, paint)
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
        val nibW = (stroke.baseSize * scale * 0.85f).coerceAtLeast(6f)
        val nibH = nibW * 0.34f
        val chiselAngle = -35f

        // Draw single unified translucent stroke layer so self-overlap within one stroke stays even,
        // while crossing separate strokes authentically deepens like a physical alcohol marker!
        val layerAlpha = (0.42f * stroke.opacity * 255f).toInt().coerceIn(30, 175)
        val bounds = computeBounds(pts, width, height, nibW * 2f)
        val saveCount = canvas.saveLayerAlpha(bounds, layerAlpha)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            style = Paint.Style.FILL
        }

        if (pts.size == 1) {
            drawChiselStamp(canvas, pts[0].x * width, pts[0].y * height, nibW, nibH, chiselAngle, paint)
        } else {
            for (i in 0 until pts.size - 1) {
                val x0 = pts[i].x * width
                val y0 = pts[i].y * height
                val x1 = pts[i + 1].x * width
                val y1 = pts[i + 1].y * height
                val dist = hypot(x1 - x0, y1 - y0)
                val steps = max(1, (dist / max(1.5f, nibH * 0.45f)).toInt()).coerceAtMost(48)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val cx = x0 + (x1 - x0) * t
                    val cy = y0 + (y1 - y0) * t
                    drawChiselStamp(canvas, cx, cy, nibW, nibH, chiselAngle, paint)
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
        paint: Paint
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        canvas.drawRoundRect(RectF(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f), h * 0.35f, h * 0.35f, paint)
        canvas.restore()
    }

    /**
     * Signature Watercolor Engine:
     * Multi-pass wet-on-wet translucent wash with capillary soft outer bleed,
     * subtle darker pigment edge pooling (bloom), and cold-press granulation.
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

        val avgPressure = pts.map { it.pressure }.average().toFloat().coerceIn(0.15f, 1f)
        val strokeWidthPx = (stroke.baseSize * scale * (0.72f + avgPressure * 0.55f)).coerceAtLeast(10f)
        val path = buildSmoothPath(pts, width, height)
        val bounds = computeBounds(pts, width, height, strokeWidthPx * 2.2f)

        // Isolate entire wet stroke into a translucent layer so overlap with OTHER strokes mixes
        // like real wet-on-dry / wet-on-wet washes without ugly internal bead dots!
        val washAlpha = ((0.24f + avgPressure * 0.30f) * stroke.opacity * 255f).toInt().coerceIn(36, 155)
        val saveCount = canvas.saveLayerAlpha(bounds, washAlpha)

        // Pass 1: Soft water capillary halo (bleeds softly into cotton paper fibers)
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, r, g, b)
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 1.24f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(2f, strokeWidthPx * 0.24f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, haloPaint)

        // Pass 2: Edge pigment pooling (slightly richer, darker pigment ring at the dried boundary)
        val edgeColor = Color.rgb((r * 0.84f).toInt(), (g * 0.84f).toInt(), (b * 0.84f).toInt())
        val edgeBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 1.02f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(1.5f, strokeWidthPx * 0.08f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, edgeBloomPaint)

        // Pass 3: Luminous translucent water core (slightly lighter center creates genuine watercolor ring!)
        val coreColor = Color.rgb(
            min(255, (r + (255 - r) * 0.22f).toInt()),
            min(255, (g + (255 - g) * 0.22f).toInt()),
            min(255, (b + (255 - b) * 0.22f).toInt())
        )
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, Color.red(coreColor), Color.green(coreColor), Color.blue(coreColor))
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 0.78f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(max(1.5f, strokeWidthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, corePaint)

        // Pass 4: Paper-tooth pigment granulation speckles along wet track
        val grainShader = BitmapShader(getGraphiteGrainBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = edgeColor
            alpha = 65
            shader = grainShader
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx * 0.92f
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
            alpha = (stroke.opacity * 255f).toInt().coerceIn(0, 255)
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
        val avgPressure = pts.map { it.pressure }.average().toFloat().coerceIn(0.25f, 1f)
        val widthPx = (stroke.baseSize * scale * (0.65f + avgPressure * 0.75f)).coerceAtLeast(8f)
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
            canvas.drawCircle(pts[0].x * width, pts[0].y * height, widthPx * 0.5f, paint)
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
        val radius = (stroke.baseSize * scale * 0.65f).coerceIn(8f, 52f)
        val bmpW = sourceInkBitmap.width
        val bmpH = sourceInkBitmap.height
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(max(2f, radius * 0.55f), BlurMaskFilter.Blur.NORMAL)
        }

        var carriedColor: Int? = null
        for (i in 0 until pts.size - 1) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            val px = (p0.x * bmpW).toInt().coerceIn(0, bmpW - 1)
            val py = (p0.y * bmpH).toInt().coerceIn(0, bmpH - 1)
            val sampled = sourceInkBitmap.getPixel(px, py)
            val sampledAlpha = Color.alpha(sampled)
            if (sampledAlpha > 14) {
                carriedColor = if (carriedColor == null) {
                    sampled
                } else {
                    blendArgb(carriedColor, sampled, 0.45f)
                }
            }
            val colorToStamp = carriedColor ?: continue
            val x0 = p0.x * width
            val y0 = p0.y * height
            val x1 = p1.x * width
            val y1 = p1.y * height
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
        path.moveTo(pts[0].x * width, pts[0].y * height)
        if (pts.size == 1) {
            path.lineTo(pts[0].x * width + 0.5f, pts[0].y * height + 0.5f)
            return path
        }
        for (i in 1 until pts.size - 1) {
            val prevX = pts[i].x * width
            val prevY = pts[i].y * height
            val nextX = pts[i + 1].x * width
            val nextY = pts[i + 1].y * height
            path.quadTo(prevX, prevY, (prevX + nextX) * 0.5f, (prevY + nextY) * 0.5f)
        }
        val last = pts.last()
        path.lineTo(last.x * width, last.y * height)
        return path
    }

    /**
     * Gentle exponential anti-jitter filter preserving intentional corners while eliminating touch noise.
     */
    private fun smoothPoints(raw: List<StrokePoint>): List<StrokePoint> {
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
            val x = p.x * width
            val y = p.y * height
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
