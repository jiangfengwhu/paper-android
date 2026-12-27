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
            this.baseSize = baseSize
            this.opacity = opacity
            this.isSmartShape = isSmartShape
            this.isSoftEraser = isSoftEraser
            this.width = width.coerceAtLeast(1f)
            this.height = height.coerceAtLeast(1f)
            this.scale = this.width / 1000f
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
                    val baseRadius = (baseSize * scale * 0.55f).coerceAtLeast(1.1f)
                    prevWidth = baseRadius * 0.45f
                    compositeAlpha = 255
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = colorInt
                    reusablePaint.style = Paint.Style.FILL
                    reusablePaint.alpha = (opacity * 255f).toInt().coerceIn(0, 255)
                }
                BrushTool.PENCIL -> {
                    pencilRng = Random(strokeSeed)
                    compositeAlpha = 255
                    val shader = ensureGraphiteShader()
                    val grainScale = max(0.7f, scale * 0.9f)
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
                    markerNibW = (baseSize * scale * 0.85f).coerceAtLeast(6f)
                    markerNibH = markerNibW * 0.34f
                    compositeAlpha = (0.42f * opacity * 255f).toInt().coerceIn(30, 175)
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = Color.rgb(r, g, b)
                    reusablePaint.style = Paint.Style.FILL
                    reusablePaint.alpha = 255
                }
                BrushTool.WATERCOLOR -> {
                    pressureSum = 0f
                    pressureCount = 0
                    wcNextQuadIndex = 1
                    wcLastX = 0f
                    wcLastY = 0f
                    wcCachedWidthPx = -1f
                    val edgeColor = Color.rgb((r * 0.84f).toInt(), (g * 0.84f).toInt(), (b * 0.84f).toInt())
                    val coreColor = Color.rgb(
                        min(255, (r + (255 - r) * 0.22f).toInt()),
                        min(255, (g + (255 - g) * 0.22f).toInt()),
                        min(255, (b + (255 - b) * 0.22f).toInt())
                    )
                    wcHaloPaint.color = Color.argb(90, r, g, b)
                    wcEdgePaint.color = Color.argb(150, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
                    wcCorePaint.color = Color.argb(175, Color.red(coreColor), Color.green(coreColor), Color.blue(coreColor))

                    val shader = ensureGraphiteShader()
                    reusableMatrix.reset()
                    shader.setLocalMatrix(reusableMatrix)
                    wcGrainPaint.color = edgeColor
                    wcGrainPaint.alpha = 65
                    wcGrainPaint.shader = shader
                    updateWatercolorWidthAndAlpha(0.5f)
                }
                BrushTool.SMUDGE -> {
                    carriedColor = null
                    compositeAlpha = 255
                    smudgeRadius = (baseSize * scale * 0.65f).coerceIn(8f, 52f)
                    if (kotlin.math.abs(smudgeRadius - smudgeCachedRadius) > 0.5f) {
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
                    pressureSum += p0.pressure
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
                    pressureSum += smoothed.pressure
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
                    pressureSum += last.pressure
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
            if (tool == BrushTool.MARKER || tool == BrushTool.WATERCOLOR) return

            val p0 = smoothedPoints[finalizedSmoothCount - 1]
            val p1 = rawPoints.last()
            val vScale = viewWidth / 1000f
            val x0 = p0.x * viewWidth
            val y0 = p0.y * viewHeight
            val x1 = p1.x * viewWidth
            val y1 = p1.y * viewHeight
            val dist = hypot(x1 - x0, y1 - y0)
            if (tool != BrushTool.ERASER && dist < 0.25f) return

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    val baseRadius = (baseSize * vScale * 0.55f).coerceAtLeast(1.1f)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (dist / vScale.coerceAtLeast(0.001f)) / dt
                    val speedFactor = (1.35f - (speed * 0.55f)).coerceIn(0.32f, 1.38f)
                    val pressureFactor = 0.55f + p1.pressure.coerceIn(0.05f, 1f) * 0.95f
                    val targetRadius = (baseRadius * speedFactor * pressureFactor).coerceIn(0.6f, baseRadius * 2.1f)
                    val ratio = viewWidth / width.coerceAtLeast(1f)
                    val r0 = prevWidth * ratio
                    val r1 = r0 * 0.58f + targetRadius * 0.42f
                    val steps = max(1, (dist / max(1.2f, min(r0, r1) * 0.45f)).toInt()).coerceAtMost(36)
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
                    val baseSizePx = (baseSize * vScale * 0.65f).coerceAtLeast(1.4f)
                    val tiltFactor = ((p0.tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
                    val radiusX = baseSizePx * (0.65f + p0.pressure * 0.65f) * (1f + tiltFactor * 2.4f)
                    val radiusY = baseSizePx * (0.55f + p0.pressure * 0.55f) * (1f + tiltFactor * 0.5f)
                    val alpha = ((0.42f + p0.pressure * 0.45f) * (1f - tiltFactor * 0.35f) * opacity * 255f)
                        .toInt().coerceIn(28, 235)
                    reusablePaint.alpha = alpha
                    val steps = max(1, (dist / max(1.6f, baseSizePx * 0.55f)).toInt()).coerceAtMost(32)
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps
                        val cx = x0 + (x1 - x0) * t
                        val cy = y0 + (y1 - y0) * t
                        if (tiltFactor > 0.15f) {
                            canvas.save()
                            canvas.translate(cx, cy)
                            canvas.rotate(Math.toDegrees(p0.orientation.toDouble()).toFloat())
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
                    val r = (baseSize * vScale * 0.65f).coerceIn(8f, 52f)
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
                        p1.pressure.coerceIn(0.25f, 1f)
                    }
                    val tailWidthPx = (baseSize * vScale * (0.65f + avgPressure * 0.75f)).coerceAtLeast(8f)
                    eraserTailPaint.strokeWidth = tailWidthPx
                    if (isSoftEraser) {
                        if (!eraserTailCachedSoft ||
                            eraserTailCachedWidthPx < 0f ||
                            kotlin.math.abs(tailWidthPx - eraserTailCachedWidthPx) > 1.5f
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
            val avgPressure = avgPressureRaw.coerceIn(0.25f, 1f)
            val widthPx = (baseSize * scale * (0.65f + avgPressure * 0.75f)).coerceAtLeast(8f)
            eraserStrokeWidthPx = widthPx
            eraserMaskPaint.strokeWidth = widthPx
            if (isSoftEraser) {
                if (eraserCachedWidthPx < 0f || kotlin.math.abs(widthPx - eraserCachedWidthPx) > 1.5f) {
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
            val avgPressure = avgPressureRaw.coerceIn(0.15f, 1f)
            val widthPx = (baseSize * scale * (0.72f + avgPressure * 0.55f)).coerceAtLeast(10f)
            wcStrokeWidthPx = widthPx
            compositeAlpha = ((0.24f + avgPressure * 0.30f) * opacity * 255f).toInt().coerceIn(36, 155)
            if (wcCachedWidthPx < 0f || kotlin.math.abs(widthPx - wcCachedWidthPx) > 1.5f) {
                wcCachedWidthPx = widthPx
                wcBlurRadiusHalo = max(2f, widthPx * 0.24f)
                wcHaloPaint.strokeWidth = widthPx * 1.24f
                wcHaloPaint.maskFilter = BlurMaskFilter(wcBlurRadiusHalo, BlurMaskFilter.Blur.NORMAL)
                wcEdgePaint.strokeWidth = widthPx * 1.02f
                wcEdgePaint.maskFilter = BlurMaskFilter(max(1.5f, widthPx * 0.08f), BlurMaskFilter.Blur.NORMAL)
                wcCorePaint.strokeWidth = widthPx * 0.78f
                wcCorePaint.maskFilter = BlurMaskFilter(max(1.5f, widthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
                wcGrainPaint.strokeWidth = widthPx * 0.92f
            }
        }

        private fun appendFountainPen(canvas: Canvas) {
            val baseRadius = (baseSize * scale * 0.55f).coerceAtLeast(1.1f)
            if (!initialDotDrawn && finalizedSmoothCount >= 1) {
                val p = smoothedPoints[0]
                canvas.drawCircle(
                    p.x * width,
                    p.y * height,
                    baseRadius * (0.6f + p.pressure * 0.7f),
                    reusablePaint
                )
                initialDotDrawn = true
            }
            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val i = nextSegmentIndex
                val p0 = smoothedPoints[i]
                val p1 = smoothedPoints[i + 1]
                val x0 = p0.x * width
                val y0 = p0.y * height
                val x1 = p1.x * width
                val y1 = p1.y * height
                val dist = hypot(x1 - x0, y1 - y0)
                val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                val speed = (dist / scale) / dt
                val speedFactor = (1.35f - (speed * 0.55f)).coerceIn(0.32f, 1.38f)
                val pressureFactor = 0.55f + p1.pressure.coerceIn(0.05f, 1f) * 0.95f
                val taper = when {
                    isSmartShape -> 1.0f
                    i < 6 -> 0.45f + (i / 6f) * 0.55f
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
                    canvas.drawCircle(cx, cy, cr, reusablePaint)
                }
                nextSegmentIndex++
                totalSegmentsProcessed++
            }
        }

        private fun appendPencil(canvas: Canvas) {
            val baseSizePx = (baseSize * scale * 0.65f).coerceAtLeast(1.4f)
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
            val x0 = p0.x * width
            val y0 = p0.y * height
            val x1 = p1.x * width
            val y1 = p1.y * height
            val dist = hypot(x1 - x0, y1 - y0)
            val tiltFactor = ((p0.tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
            val radiusX = baseSizePx * (0.65f + p0.pressure * 0.65f) * (1f + tiltFactor * 2.4f)
            val radiusY = baseSizePx * (0.55f + p0.pressure * 0.55f) * (1f + tiltFactor * 0.5f)
            val alpha = ((0.42f + p0.pressure * 0.45f) * (1f - tiltFactor * 0.35f) * opacity * 255f)
                .toInt().coerceIn(28, 235)
            reusablePaint.alpha = alpha

            val steps = max(1, (dist / max(1.6f, baseSizePx * 0.55f)).toInt()).coerceAtMost(32)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                if (tiltFactor > 0.15f) {
                    canvas.save()
                    canvas.translate(cx, cy)
                    canvas.rotate(Math.toDegrees(p0.orientation.toDouble()).toFloat())
                    reusableRectF.set(-radiusX, -radiusY, radiusX, radiusY)
                    canvas.drawOval(reusableRectF, reusablePaint)
                    canvas.restore()
                } else {
                    val jx = (pencilRng.nextFloat() - 0.5f) * baseSizePx * 0.35f
                    val jy = (pencilRng.nextFloat() - 0.5f) * baseSizePx * 0.35f
                    canvas.drawCircle(cx + jx, cy + jy, radiusX, reusablePaint)
                }
            }
        }

        private fun appendMarker(canvas: Canvas) {
            val chiselAngle = -35f
            if (!initialDotDrawn && finalizedSmoothCount >= 1) {
                val p0 = smoothedPoints[0]
                drawChiselStampReusable(canvas, p0.x * width, p0.y * height, markerNibW, markerNibH, chiselAngle)
                initialDotDrawn = true
            }
            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                val x0 = p0.x * width
                val y0 = p0.y * height
                val x1 = p1.x * width
                val y1 = p1.y * height
                val dist = hypot(x1 - x0, y1 - y0)
                val steps = max(1, (dist / max(1.5f, markerNibH * 0.45f)).toInt()).coerceAtMost(48)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    drawChiselStampReusable(
                        canvas,
                        x0 + (x1 - x0) * t,
                        y0 + (y1 - y0) * t,
                        markerNibW,
                        markerNibH,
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
            reusableRectF.set(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f)
            canvas.drawRoundRect(reusableRectF, h * 0.35f, h * 0.35f, reusablePaint)
            canvas.restore()
        }

        private fun appendWatercolor(canvas: Canvas, includeTail: Boolean) {
            if (finalizedSmoothCount == 0) return

            if (!initialDotDrawn) {
                val p0 = smoothedPoints[0]
                val x0 = p0.x * width
                val y0 = p0.y * height
                wcLastX = x0
                wcLastY = y0
                wcNextQuadIndex = 1
                reusablePath.reset()
                reusablePath.moveTo(x0, y0)
                reusablePath.lineTo(x0 + 0.5f, y0 + 0.5f)
                val pad = wcStrokeWidthPx * 0.7f + wcBlurRadiusHalo * 2.5f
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
                val ctrlX = smoothedPoints[i].x * width
                val ctrlY = smoothedPoints[i].y * height
                val nextX = smoothedPoints[i + 1].x * width
                val nextY = smoothedPoints[i + 1].y * height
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
                val lx = last.x * width
                val ly = last.y * height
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
                val pad = wcStrokeWidthPx * 0.7f + wcBlurRadiusHalo * 2.5f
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
                val px = (p0.x * bmpW).toInt().coerceIn(0, bmpW - 1)
                val py = (p0.y * bmpH).toInt().coerceIn(0, bmpH - 1)
                val sampled = sourceInkBitmap.getPixel(px, py)
                val sampledAlpha = Color.alpha(sampled)
                if (sampledAlpha > 14) {
                    carriedColor = if (carriedColor == null) {
                        sampled
                    } else {
                        blendArgb(carriedColor!!, sampled, 0.45f)
                    }
                }
                val colorToStamp = carriedColor
                if (colorToStamp != null) {
                    val x0 = p0.x * width
                    val y0 = p0.y * height
                    val x1 = p1.x * width
                    val y1 = p1.y * height
                    val dist = hypot(x1 - x0, y1 - y0)
                    val steps = max(1, (dist / max(3f, smudgeRadius * 0.35f)).toInt()).coerceAtMost(18)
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
                            smudgeRadius,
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
                val x0 = p0.x * width
                val y0 = p0.y * height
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
                val ctrlX = smoothedPoints[i].x * width
                val ctrlY = smoothedPoints[i].y * height
                val nextX = smoothedPoints[i + 1].x * width
                val nextY = smoothedPoints[i + 1].y * height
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
                val lx = last.x * width
                val ly = last.y * height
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
