package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Build
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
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

    private const val ROLLER_TILE_SIZE = 64
    private const val MAX_ROLLER_TINTED_TILE_CACHE = 24
    internal const val SPOTLIGHT_DIM_ALPHA = 140 // ~55% black dimming mask
    private const val SMOOTH_PENCIL_ALPHA_FACTOR = 0.68f
    internal const val PENCIL_MAX_SEGMENT_STEPS = 160
    internal const val ERASER_INITIAL_SPEED = 0.35f
    internal const val ERASER_MAX_SPEED = 6f

    // Shared watercolor multi-pass capillary ring geometry & pigment constants (unified across dry, wet, and live tail)
    internal const val WC_HALO_RADIUS_RATIO = 1.28f
    internal const val WC_EDGE_RADIUS_RATIO = 1.04f
    internal const val WC_CORE_RADIUS_RATIO = 0.78f
    internal const val WC_GRAIN_RADIUS_RATIO = 0.94f
    private const val WC_HALO_ALPHA = 54
    private const val WC_EDGE_ALPHA = 164
    private const val WC_EDGE_DARKEN_FACTOR = 0.56f
    private const val WC_CORE_ALPHA = 136
    private const val WC_GRAIN_ALPHA = 72

    // Velocity-bucketed concentration & controlled single-stroke wet buildup constants
    internal const val WC_CONCENTRATION_BUCKET_COUNT = 5
    internal const val WC_MAX_WET_PASSES = 4
    internal const val WC_DEFAULT_FALLBACK_SPEED = 0.85f
    internal const val WC_MAX_SPEED = 8.0f
    internal const val WC_CONCENTRATION_SMOOTHING_PREV = 0.52f
    internal const val WC_CONCENTRATION_SMOOTHING_CURR = 0.48f
    private val WC_BUCKET_WASH_FACTORS = floatArrayOf(0.28f, 0.37f, 0.46f, 0.56f, 0.68f)
    private val WC_BUILDUP_PASS_WEIGHTS = floatArrayOf(0f, 0.34f, 0.24f, 0.16f)
    private const val WC_BUILDUP_MAX_ANCHORS = 256
    private const val WC_PASS_REVERSAL_DOT_THRESHOLD = -0.42f

    internal enum class WatercolorBlendMode {
        OPTICAL_MULTIPLY,
        API24_DARKEN_FALLBACK,
        DARK_PAPER_SRC_OVER
    }

    private val rollerPatternMasks = HashMap<RollerPattern, ByteArray>(4)
    private val rollerTintedTileCache = object : LinkedHashMap<Long, Bitmap>(MAX_ROLLER_TINTED_TILE_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Bitmap>?): Boolean {
            return size > MAX_ROLLER_TINTED_TILE_CACHE
        }
    }

    /**
     * Thread-safe background pre-warming hook for the shared procedural cold-press brush grain bitmaps.
     * Reuses the shared [ColdPressPaperGrain] synchronized builder while preserving lazy initialization.
     */
    fun warmUp() {
        ColdPressPaperGrain.warmUpBrushGrain()
    }

    internal fun isGraphiteGrainWarmedUpForTest(): Boolean =
        ColdPressPaperGrain.isGraphiteToothWarmedUpForTest()

    internal fun resetGraphiteGrainCacheForTest() {
        ColdPressPaperGrain.resetBrushGrainCacheForTest()
    }

    /**
     * Resolves the optical watercolor compositing strategy based on paper brightness and API level:
     * - Dark paper ([PaperRenderer.isDarkColor]): falls back to translucent [DARK_PAPER_SRC_OVER]
     *   so light watercolor pigments remain luminous and readable instead of being swallowed into black.
     * - Light paper on API 29+: uses true SVG/Porter-Duff [BlendMode.MULTIPLY] ([OPTICAL_MULTIPLY])
     *   for subtractive light absorption across overlapping transparent layers.
     * - Light paper on API 24-28: uses hardware-accelerated [PorterDuff.Mode.DARKEN]
     *   ([API24_DARKEN_FALLBACK]) because legacy [PorterDuff.Mode.MULTIPLY] (`kModulate`) clears
     *   alpha on transparent offscreen ink bitmaps.
     */
    internal fun resolveWatercolorBlendMode(
        paperBaseColorArgb: Int? = null,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): WatercolorBlendMode {
        if (paperBaseColorArgb != null && PaperRenderer.isDarkColor(paperBaseColorArgb)) {
            return WatercolorBlendMode.DARK_PAPER_SRC_OVER
        }
        return if (sdkInt >= Build.VERSION_CODES.Q) {
            WatercolorBlendMode.OPTICAL_MULTIPLY
        } else {
            WatercolorBlendMode.API24_DARKEN_FALLBACK
        }
    }

    internal fun configureWatercolorCompositePaint(
        paint: Paint,
        alpha: Int,
        paperBaseColorArgb: Int? = null,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Paint {
        paint.reset()
        paint.isAntiAlias = true
        paint.alpha = alpha.coerceIn(0, 255)
        when (resolveWatercolorBlendMode(paperBaseColorArgb, sdkInt)) {
            WatercolorBlendMode.OPTICAL_MULTIPLY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    paint.blendMode = BlendMode.MULTIPLY
                } else {
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
                }
            }
            WatercolorBlendMode.API24_DARKEN_FALLBACK -> {
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
            }
            WatercolorBlendMode.DARK_PAPER_SRC_OVER -> {
                // Keep default SRC_OVER for readable luminous wash on dark paper backgrounds.
            }
        }
        return paint
    }

    /**
     * Resolves the adaptive optical compositing strategy for Marker:
     * - Light paper on API 29+: [WatercolorBlendMode.OPTICAL_MULTIPLY] ([BlendMode.MULTIPLY]) so
     *   underlying black fountain pen / pencil linework remains crisp and dark instead of milky gray.
     * - Light paper on API 24-28: [WatercolorBlendMode.API24_DARKEN_FALLBACK] ([PorterDuff.Mode.DARKEN]).
     * - Dark paper ([PaperRenderer.isDarkColor]): [WatercolorBlendMode.DARK_PAPER_SRC_OVER] so light
     *   marker highlights stay luminous and visible against dark paper.
     */
    internal fun resolveMarkerBlendMode(
        paperBaseColorArgb: Int? = null,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): WatercolorBlendMode = resolveWatercolorBlendMode(paperBaseColorArgb, sdkInt)

    internal fun configureMarkerCompositePaint(
        paint: Paint,
        alpha: Int,
        paperBaseColorArgb: Int? = null,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Paint = configureWatercolorCompositePaint(paint, alpha, paperBaseColorArgb, sdkInt)

    /**
     * Returns true when [tool] uses optical multiply compositing (Watercolor, Marker)
     * over light opaque paper backgrounds.
     */
    internal fun usesOpticalMultiplyComposite(tool: BrushTool): Boolean =
        tool == BrushTool.WATERCOLOR || tool == BrushTool.MARKER

    /**
     * Returns true when [toolName] corresponds to a brush tool that uses optical multiply
     * compositing (Watercolor, Marker) over light opaque paper backgrounds.
     */
    internal fun usesOpticalMultiplyComposite(toolName: String): Boolean =
        toolName == BrushTool.WATERCOLOR.name || toolName == BrushTool.MARKER.name

    /**
     * Returns true when [strokes] require optical multiply segmentation for dry-ink caching,
     * loupe rendering, eyedropper sampling, or non-transparent export on light paper.
     */
    internal fun shouldUseOpticalMultiplySegments(
        strokes: List<CanvasStroke>,
        paperBaseColorArgb: Int,
        transparentBackground: Boolean = false,
        hiddenStrokeIds: Set<String> = emptySet()
    ): Boolean {
        if (transparentBackground || PaperRenderer.isDarkColor(paperBaseColorArgb)) return false
        return strokes.any { stroke ->
            usesOpticalMultiplyComposite(stroke.tool) &&
                (hiddenStrokeIds.isEmpty() || stroke.id !in hiddenStrokeIds)
        }
    }

    /**
     * Target buffer mode for executing [BrushTool.SMUDGE] inside the double-buffered optical
     * multiply pipeline shared by [com.example.ui.canvas.DrawingSurfaceView] and [ExportEngine].
     */
    internal enum class SmudgeTargetMode {
        /**
         * Active segment is an optical-multiply segment (Watercolor/Marker) and no prior segments
         * have been committed to the flattened backdrop yet: smudge in-place inside the active
         * optical-multiply segment so pushed pigment stays translucent and optically multiplied
         * over paper without introducing an opaque SRC_OVER mask.
         */
        ACTIVE_OPTICAL_MULTIPLY_SEGMENT,

        /**
         * Ink spans multiple committed/mixed segments (or active segment is non-optical):
         * flush the active segment into the flattened composite first, then execute smudge
         * in-place on the flattened composite bitmap so pigment blends seamlessly across layers
         * and writes back in-place without an opaque overlay or original-pigment ghosting.
         */
        FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE
    }

    /**
     * Resolves how [BrushTool.SMUDGE] should be routed inside the segmented optical-multiply
     * pipeline so canvas rendering and export share identical flush and in-place smudge semantics.
     */
    internal fun resolveSegmentedSmudgeTargetMode(
        hasCommittedSegments: Boolean,
        activeSegmentHasContent: Boolean,
        activeSegmentIsOpticalMultiply: Boolean
    ): SmudgeTargetMode {
        return if (!hasCommittedSegments && activeSegmentHasContent && activeSegmentIsOpticalMultiply) {
            SmudgeTargetMode.ACTIVE_OPTICAL_MULTIPLY_SEGMENT
        } else {
            SmudgeTargetMode.FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE
        }
    }

    /**
     * Configures [paint] with the unified optical multiply compositing strategy shared by
     * Watercolor and Marker dry-ink segments and export pipelines.
     */
    internal fun configureOpticalMultiplyCompositePaint(
        paint: Paint,
        alpha: Int,
        paperBaseColorArgb: Int? = null,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Paint = configureWatercolorCompositePaint(paint, alpha, paperBaseColorArgb, sdkInt)

    internal fun getRollerPatternAlphaMask(pattern: RollerPattern): ByteArray {
        synchronized(rollerPatternMasks) {
            rollerPatternMasks[pattern]?.let { return it }
            val size = ROLLER_TILE_SIZE
            val mask = ByteArray(size * size)
            val twoPi = (2.0 * PI).toFloat()
            when (pattern) {
                RollerPattern.DIAGONAL_STRIPE -> {
                    // 45° crisp vintage diagonal stripes, period = 16px (divides 64 evenly -> seamless)
                    val period = 16f
                    val stripeWidth = 6.2f
                    val aa = 1.35f
                    for (y in 0 until size) {
                        for (x in 0 until size) {
                            val d = ((x + y) % period)
                            val distFromStripe = min(
                                abs(d - stripeWidth * 0.5f),
                                min(abs(d - period - stripeWidth * 0.5f), abs(d + period - stripeWidth * 0.5f))
                            )
                            val halfW = stripeWidth * 0.5f
                            val coverage = when {
                                distFromStripe <= halfW - aa -> 1f
                                distFromStripe >= halfW + aa -> 0f
                                else -> 1f - smoothStep((distFromStripe - (halfW - aa)) / (2f * aa))
                            }
                            mask[y * size + x] = (coverage * 238f).toInt().coerceIn(0, 255).toByte()
                        }
                    }
                }
                RollerPattern.POLKA_DOTS -> {
                    // Staggered polka dots repeating every 32px (2x2 in 64x64 -> seamless)
                    val cell = 32f
                    val radius = 5.4f
                    val aa = 1.25f
                    val centers = arrayOf(8f to 8f, 24f to 24f)
                    for (y in 0 until size) {
                        val ly = y % cell
                        for (x in 0 until size) {
                            val lx = x % cell
                            var maxCov = 0f
                            for ((cx, cy) in centers) {
                                var dx = abs(lx - cx)
                                var dy = abs(ly - cy)
                                if (dx > cell * 0.5f) dx = cell - dx
                                if (dy > cell * 0.5f) dy = cell - dy
                                val dist = hypot(dx, dy)
                                val cov = when {
                                    dist <= radius - aa -> 1f
                                    dist >= radius + aa -> 0f
                                    else -> 1f - smoothStep((dist - (radius - aa)) / (2f * aa))
                                }
                                if (cov > maxCov) maxCov = cov
                            }
                            mask[y * size + x] = (maxCov * 240f).toInt().coerceIn(0, 255).toByte()
                        }
                    }
                }
                RollerPattern.HALFTONE_GRID -> {
                    // Retro diamond halftone print screen, period = 16px (4x4 in 64x64 -> seamless)
                    for (y in 0 until size) {
                        val ny = y.toFloat() / size
                        for (x in 0 until size) {
                            val nx = x.toFloat() / size
                            val screen = (cos(nx * 4f * twoPi) * cos(ny * 4f * twoPi) + 1f) * 0.5f
                            val fine = (sin((nx + ny) * 4f * twoPi) * 0.5f + 0.5f) * 0.14f
                            val value = (screen * 0.86f + fine).coerceIn(0f, 1f)
                            val cov = smoothStep((value - 0.34f) / 0.38f)
                            mask[y * size + x] = (cov * 232f).toInt().coerceIn(0, 255).toByte()
                        }
                    }
                }
                RollerPattern.PAPER_GRAIN -> {
                    // Seamless cold-press cotton paper fiber grain texture
                    val rng = Random(8419)
                    for (y in 0 until size) {
                        val ny = y.toFloat() / size
                        for (x in 0 until size) {
                            val nx = x.toFloat() / size
                            val weaveA = sin((nx * 6f + ny * 3f) * twoPi) * 0.5f + 0.5f
                            val weaveB = cos((nx * 3f - ny * 7f) * twoPi) * 0.5f + 0.5f
                            val fiber = weaveA * 0.50f + weaveB * 0.50f
                            val noise = rng.nextFloat()
                            val combined = fiber * 0.42f + noise * 0.58f
                            val alpha = when {
                                combined > 0.32f -> (((combined - 0.32f) / 0.68f).pow(0.95f) * 224f).toInt()
                                else -> ((combined / 0.32f) * 28f).toInt()
                            }
                            mask[y * size + x] = alpha.coerceIn(0, 255).toByte()
                        }
                    }
                }
            }
            rollerPatternMasks[pattern] = mask
            return mask
        }
    }

    internal fun getRollerPatternTileBitmap(pattern: RollerPattern, colorInt: Int): Bitmap {
        val rgb = colorInt and 0x00FFFFFF
        val cacheKey = (pattern.ordinal.toLong() shl 24) or rgb.toLong()
        synchronized(rollerTintedTileCache) {
            rollerTintedTileCache[cacheKey]?.let { existing ->
                if (!existing.isRecycled) return existing
            }
            val mask = getRollerPatternAlphaMask(pattern)
            val size = ROLLER_TILE_SIZE
            val pixels = IntArray(size * size)
            val r = Color.red(colorInt)
            val g = Color.green(colorInt)
            val b = Color.blue(colorInt)
            for (i in pixels.indices) {
                val a = mask[i].toInt() and 0xFF
                pixels[i] = if (a == 0) Color.TRANSPARENT else Color.argb(a, r, g, b)
            }
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, size, 0, 0, size, size)
            rollerTintedTileCache[cacheKey] = bmp
            return bmp
        }
    }

    internal fun createRollerPatternShader(
        pattern: RollerPattern,
        colorInt: Int,
        scale: Float
    ): BitmapShader {
        val tile = getRollerPatternTileBitmap(pattern, colorInt)
        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val safeScale = (if (scale.isFinite()) scale else 1f).coerceAtLeast(0.35f)
        val matrix = Matrix().apply { setScale(safeScale, safeScale) }
        shader.setLocalMatrix(matrix)
        return shader
    }

    internal fun computeRollerWidthPx(baseSize: Float, scale: Float, avgPressureRaw: Float): Float {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.15f, 1f)
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(2f) else BrushTool.ROLLER.defaultSize
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * (0.88f + avgPressure * 0.24f)).coerceAtLeast(10f)
    }

    internal fun computeSpotlightWidthPx(baseSize: Float, scale: Float, avgPressureRaw: Float): Float {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.15f, 1f)
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(4f) else BrushTool.SPOTLIGHT.defaultSize
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * (0.85f + avgPressure * 0.30f)).coerceAtLeast(14f)
    }

    fun hasSpotlightStrokes(strokes: List<CanvasStroke>): Boolean =
        strokes.any { it.tool == BrushTool.SPOTLIGHT.name }

    internal fun isClosedSpotlightLoop(
        pts: List<StrokePoint>,
        width: Float,
        height: Float,
        strokeWidthPx: Float
    ): Boolean {
        if (pts.size < 4) return false
        val firstX = sanitizeCoord(pts.first().x) * width
        val firstY = sanitizeCoord(pts.first().y) * height
        val lastX = sanitizeCoord(pts.last().x) * width
        val lastY = sanitizeCoord(pts.last().y) * height
        val endGap = hypot(lastX - firstX, lastY - firstY)

        var perimeter = 0f
        var minX = firstX
        var maxX = firstX
        var minY = firstY
        var maxY = firstY
        var px = firstX
        var py = firstY
        for (i in 1 until pts.size) {
            val nx = sanitizeCoord(pts[i].x) * width
            val ny = sanitizeCoord(pts[i].y) * height
            perimeter += hypot(nx - px, ny - py)
            if (nx < minX) minX = nx
            if (nx > maxX) maxX = nx
            if (ny < minY) minY = ny
            if (ny > maxY) maxY = ny
            px = nx
            py = ny
        }
        val bboxDiag = hypot(maxX - minX, maxY - minY)
        if (bboxDiag < strokeWidthPx * 1.35f || perimeter < strokeWidthPx * 3.0f) return false
        val closeThreshold = max(strokeWidthPx * 1.85f, perimeter * 0.22f)
        return endGap <= closeThreshold
    }

    private class SpotlightPaintSet {
        val layerPaint = Paint().apply {
            alpha = SPOTLIGHT_DIM_ALPHA
        }
        val maskFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val restorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }

    private val spotlightPaintSetThreadLocal = ThreadLocal.withInitial { SpotlightPaintSet() }

    internal var totalRenderSpotlightOverlayCallsForTest: Int = 0
        private set

    internal fun resetSpotlightOverlayCallCountForTest() {
        totalRenderSpotlightOverlayCallsForTest = 0
    }

    /**
     * Renders Paper's signature Spotlight overlay in an isolated offscreen saveLayer:
     * dims the underlying paper/photos/ink with ~55% black, punches out illuminated highlight regions
     * along each spotlight stroke (and closed-loop interior) via PorterDuff.Mode.CLEAR, and
     * chronologically restores the dimming mask wherever subsequent Eraser strokes pass.
     * Returns immediately with zero overhead when no spotlight strokes or live spotlight points exist.
     */
    fun renderSpotlightOverlay(
        canvas: Canvas,
        spotlightStrokes: List<CanvasStroke>,
        livePoints: List<StrokePoint>? = null,
        liveBaseSize: Float = BrushTool.SPOTLIGHT.defaultSize,
        width: Float,
        height: Float,
        liveTool: BrushTool = BrushTool.SPOTLIGHT,
        liveIsSoftEraser: Boolean = false
    ) {
        totalRenderSpotlightOverlayCallsForTest++
        val hasCommittedSpotlight = hasSpotlightStrokes(spotlightStrokes)
        val hasLiveSpotlight = liveTool == BrushTool.SPOTLIGHT && !livePoints.isNullOrEmpty()
        val hasLiveEraser = liveTool == BrushTool.ERASER && !livePoints.isNullOrEmpty()
        if (!hasCommittedSpotlight && !hasLiveSpotlight) return
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return

        val scale = (width / 1000f).coerceAtLeast(0.001f)
        val paints = spotlightPaintSetThreadLocal.get() ?: SpotlightPaintSet()
        // Draw the mask at full opacity inside the saveLayer and apply SPOTLIGHT_DIM_ALPHA once
        // on layer restore so eraser restorations never double-darken already-dimmed pixels and
        // soft BlurMaskFilter edges feather monotonically with zero halo artifacts.
        paints.layerPaint.alpha = SPOTLIGHT_DIM_ALPHA
        val saveCount = canvas.saveLayer(0f, 0f, width, height, paints.layerPaint)
        try {
            canvas.drawRect(0f, 0f, width, height, paints.maskFillPaint)

            val clearPaint = paints.clearPaint
            val restorePaint = paints.restorePaint
            val allowBlur = isBlurMaskFilterSupported(canvas)

            var seenSpotlight = false
            for (stroke in spotlightStrokes) {
                when (stroke.tool) {
                    BrushTool.SPOTLIGHT.name -> {
                        seenSpotlight = true
                        punchSpotlightStroke(
                            canvas = canvas,
                            rawPoints = stroke.points,
                            baseSize = stroke.baseSize,
                            scale = scale,
                            width = width,
                            height = height,
                            clearPaint = clearPaint,
                            allowBlur = allowBlur
                        )
                    }
                    BrushTool.ERASER.name -> {
                        if (seenSpotlight) {
                            restoreSpotlightMaskStroke(
                                canvas = canvas,
                                rawPoints = stroke.points,
                                baseSize = stroke.baseSize,
                                isSoftEraser = stroke.isSoftEraser,
                                scale = scale,
                                width = width,
                                height = height,
                                restorePaint = restorePaint,
                                allowBlur = allowBlur
                            )
                        }
                    }
                }
            }
            if (hasLiveSpotlight) {
                punchSpotlightStroke(
                    canvas = canvas,
                    rawPoints = livePoints!!,
                    baseSize = liveBaseSize,
                    scale = scale,
                    width = width,
                    height = height,
                    clearPaint = clearPaint,
                    allowBlur = allowBlur
                )
            } else if (hasLiveEraser && seenSpotlight) {
                restoreSpotlightMaskStroke(
                    canvas = canvas,
                    rawPoints = livePoints!!,
                    baseSize = liveBaseSize,
                    isSoftEraser = liveIsSoftEraser,
                    scale = scale,
                    width = width,
                    height = height,
                    restorePaint = restorePaint,
                    allowBlur = allowBlur
                )
            }
        } finally {
            paints.clearPaint.maskFilter = null
            paints.restorePaint.maskFilter = null
            canvas.restoreToCount(saveCount)
        }
    }

    /**
     * Bakes committed Spotlight and subsequent Eraser strokes directly onto an offscreen
     * full-opacity mask bitmap [canvas] (opaque [Color.BLACK] base, [PorterDuff.Mode.CLEAR]
     * punches, [Color.BLACK] restorations) without allocating an extra `saveLayer`.
     */
    internal fun renderSpotlightMaskBitmap(
        canvas: Canvas,
        spotlightStrokes: List<CanvasStroke>,
        width: Float,
        height: Float,
        excludedSpotlightIds: Set<String> = emptySet()
    ) {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        canvas.drawColor(Color.BLACK, PorterDuff.Mode.SRC)

        val scale = (width / 1000f).coerceAtLeast(0.001f)
        val paints = spotlightPaintSetThreadLocal.get() ?: SpotlightPaintSet()
        val clearPaint = paints.clearPaint
        val restorePaint = paints.restorePaint
        val allowBlur = isBlurMaskFilterSupported(canvas)

        try {
            var seenSpotlight = false
            for (stroke in spotlightStrokes) {
                when (stroke.tool) {
                    BrushTool.SPOTLIGHT.name -> {
                        if (excludedSpotlightIds.isNotEmpty() && stroke.id in excludedSpotlightIds) {
                            continue
                        }
                        seenSpotlight = true
                        punchSpotlightStroke(
                            canvas = canvas,
                            rawPoints = stroke.points,
                            baseSize = stroke.baseSize,
                            scale = scale,
                            width = width,
                            height = height,
                            clearPaint = clearPaint,
                            allowBlur = allowBlur
                        )
                    }
                    BrushTool.ERASER.name -> {
                        if (seenSpotlight) {
                            restoreSpotlightMaskStroke(
                                canvas = canvas,
                                rawPoints = stroke.points,
                                baseSize = stroke.baseSize,
                                isSoftEraser = stroke.isSoftEraser,
                                scale = scale,
                                width = width,
                                height = height,
                                restorePaint = restorePaint,
                                allowBlur = allowBlur
                            )
                        }
                    }
                }
            }
        } finally {
            clearPaint.maskFilter = null
            restorePaint.maskFilter = null
        }
    }

    /**
     * Incrementally punches a single active or transformed Spotlight stroke onto a mask [canvas]
     * (either an offscreen mask bitmap or an active Spotlight `saveLayer`).
     */
    internal fun punchSpotlightStrokeToMask(
        canvas: Canvas,
        rawPoints: List<StrokePoint>,
        baseSize: Float,
        width: Float,
        height: Float
    ) {
        if (rawPoints.isEmpty()) return
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        val scale = (width / 1000f).coerceAtLeast(0.001f)
        val paints = spotlightPaintSetThreadLocal.get() ?: SpotlightPaintSet()
        val clearPaint = paints.clearPaint
        val allowBlur = isBlurMaskFilterSupported(canvas)
        try {
            punchSpotlightStroke(
                canvas = canvas,
                rawPoints = rawPoints,
                baseSize = baseSize,
                scale = scale,
                width = width,
                height = height,
                clearPaint = clearPaint,
                allowBlur = allowBlur
            )
        } finally {
            clearPaint.maskFilter = null
        }
    }

    /**
     * Incrementally restores opaque [Color.BLACK] dimming along a single active Eraser stroke
     * onto a Spotlight mask [canvas].
     */
    internal fun restoreSpotlightMaskStrokeToMask(
        canvas: Canvas,
        rawPoints: List<StrokePoint>,
        baseSize: Float,
        isSoftEraser: Boolean,
        width: Float,
        height: Float
    ) {
        if (rawPoints.isEmpty()) return
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        val scale = (width / 1000f).coerceAtLeast(0.001f)
        val paints = spotlightPaintSetThreadLocal.get() ?: SpotlightPaintSet()
        val restorePaint = paints.restorePaint
        val allowBlur = isBlurMaskFilterSupported(canvas)
        try {
            restoreSpotlightMaskStroke(
                canvas = canvas,
                rawPoints = rawPoints,
                baseSize = baseSize,
                isSoftEraser = isSoftEraser,
                scale = scale,
                width = width,
                height = height,
                restorePaint = restorePaint,
                allowBlur = allowBlur
            )
        } finally {
            restorePaint.maskFilter = null
        }
    }

    private fun restoreSpotlightMaskStroke(
        canvas: Canvas,
        rawPoints: List<StrokePoint>,
        baseSize: Float,
        isSoftEraser: Boolean,
        scale: Float,
        width: Float,
        height: Float,
        restorePaint: Paint,
        allowBlur: Boolean
    ) {
        if (rawPoints.isEmpty()) return
        val pts = smoothPoints(rawPoints)
        if (pts.isEmpty()) return
        val avgPressure = pts.map { sanitizePressure(it.pressure) }.average().toFloat().coerceIn(0.25f, 1f)
        val blurBaseWidthPx = computeEraserWidthPx(baseSize, scale, avgPressure)
        val radiiPx = computeEraserPointRadiiPx(pts, baseSize, scale, width, height)
        val minDiameterPx = (radiiPx.minOrNull() ?: (blurBaseWidthPx * 0.5f)) * 2f
        restorePaint.maskFilter = if (isSoftEraser && allowBlur) {
            BlurMaskFilter(computeSoftEraserBlurRadiusPx(blurBaseWidthPx, minDiameterPx), BlurMaskFilter.Blur.NORMAL)
        } else {
            null
        }
        restorePaint.style = Paint.Style.FILL
        if (pts.size == 1) {
            canvas.drawCircle(
                sanitizeCoord(pts[0].x) * width,
                sanitizeCoord(pts[0].y) * height,
                radiiPx[0],
                restorePaint
            )
            return
        }
        val path = buildEraserCapsulePath(pts, radiiPx, width, height)
        canvas.drawPath(path, restorePaint)
    }

    private fun punchSpotlightStroke(
        canvas: Canvas,
        rawPoints: List<StrokePoint>,
        baseSize: Float,
        scale: Float,
        width: Float,
        height: Float,
        clearPaint: Paint,
        allowBlur: Boolean
    ) {
        if (rawPoints.isEmpty()) return
        val pts = smoothPoints(rawPoints)
        val avgPressure = pts.map { sanitizePressure(it.pressure) }.average().toFloat().coerceIn(0.15f, 1f)
        val widthPx = computeSpotlightWidthPx(baseSize, scale, avgPressure)
        clearPaint.maskFilter = if (allowBlur) {
            BlurMaskFilter(max(2f, widthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
        } else {
            null
        }
        if (pts.size == 1) {
            clearPaint.style = Paint.Style.FILL
            canvas.drawCircle(
                sanitizeCoord(pts[0].x) * width,
                sanitizeCoord(pts[0].y) * height,
                widthPx * 0.5f,
                clearPaint
            )
            return
        }
        val path = buildSmoothPath(pts, width, height)
        clearPaint.style = Paint.Style.STROKE
        clearPaint.strokeWidth = widthPx
        canvas.drawPath(path, clearPaint)

        if (isClosedSpotlightLoop(pts, width, height, widthPx)) {
            val fillPath = Path(path).apply { close() }
            clearPaint.style = Paint.Style.FILL
            canvas.drawPath(fillPath, clearPaint)
        }
    }

    private fun getGraphiteGrainBitmap(): Bitmap = ColdPressPaperGrain.getGraphiteToothBitmap()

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
     * Follows iOS Paper Expressive Ink physics: slow deliberate strokes stay fine and controllable
     * (~0.42x base radius), while faster sweeping strokes smoothly expand along an S-curve up to ~1.45x.
     */
    internal fun computeFountainPenTargetRadius(
        baseRadius: Float,
        speed: Float,
        pressure: Float,
        taper: Float
    ): Float {
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, 6f) else 0f
        // Monotonically increasing smooth S-curve: slow = ~0.42x fine detail, fast = up to ~1.45x expressive sweep
        val speedPow = (safeSpeed * 0.80f).pow(1.9f)
        val sCurve = speedPow / (1f + speedPow)
        val speedFactor = (0.42f + 1.03f * sCurve).coerceIn(0.42f, 1.45f)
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
        val clampedTilt = if (tiltFactor.isFinite()) tiltFactor.coerceIn(0f, 1f) else 0f
        // Attenuate per-stamp alpha smoothly in wide tilted side-shading so broad graphite passes stay airy
        val tiltAttenuation = if (clampedTilt > 0.15f) {
            val tiltBlend = ((clampedTilt - 0.15f) / 0.85f).coerceIn(0f, 1f)
            1f - clampedTilt * 0.32f - tiltBlend * 0.16f
        } else {
            1f - clampedTilt * 0.32f
        }
        val raw = (0.28f + p.pow(0.9f) * 0.58f) * speedFactor * tiltAttenuation.coerceIn(0.42f, 1f) * opacity.coerceIn(0f, 1f) * 255f
        return raw.toInt().coerceIn(18, 232)
    }

    /**
     * Adaptive pencil stamp spacing in pixels, shared 1:1 across dry-ink [drawPencil],
     * incremental [LiveStrokeSession.stampPencilSegment], and [LiveStrokeSession.drawLiveTailPreview].
     * Keeps upright spacing tight while dynamically widening tilted side-shading spacing with the
     * effective oval nib dimensions to prevent dense solid-band over-stamping.
     */
    internal fun computePencilStepSpacingPx(
        baseSizePx: Float,
        radiusX: Float,
        radiusY: Float,
        tiltFactor: Float
    ): Float {
        val safeBase = if (baseSizePx.isFinite()) baseSizePx.coerceAtLeast(1f) else 1.4f
        val uprightSpacing = max(1.5f, safeBase * 0.52f)
        val clampedTilt = if (tiltFactor.isFinite()) tiltFactor.coerceIn(0f, 1f) else 0f
        if (clampedTilt <= 0.15f) return uprightSpacing
        val tiltBlend = ((clampedTilt - 0.15f) / 0.85f).coerceIn(0f, 1f)
        val safeRx = if (radiusX.isFinite()) radiusX.coerceAtLeast(safeBase * 0.5f) else safeBase
        val safeRy = if (radiusY.isFinite()) radiusY.coerceAtLeast(safeBase * 0.4f) else safeBase
        val effectiveNib = sqrt(safeRx * safeRy)
        val tiltedSpacing = max(
            uprightSpacing * (1f + tiltBlend * 1.45f),
            effectiveNib * (0.48f + tiltBlend * 0.42f)
        )
        return (uprightSpacing + (tiltedSpacing - uprightSpacing) * tiltBlend).coerceAtLeast(1.5f)
    }

    /**
     * Adaptive pencil interpolation step count per segment, raising the safety cap to
     * [PENCIL_MAX_SEGMENT_STEPS] (160) so fast long sweeps remain continuous without beading.
     */
    internal fun computePencilStepCount(
        dist: Float,
        baseSizePx: Float,
        radiusX: Float,
        radiusY: Float,
        tiltFactor: Float
    ): Int {
        if (!dist.isFinite() || dist <= 0f) return 1
        val spacing = computePencilStepSpacingPx(baseSizePx, radiusX, radiusY, tiltFactor)
        return max(1, (dist / spacing).toInt()).coerceAtMost(PENCIL_MAX_SEGMENT_STEPS)
    }

    internal fun computeEraserWidthPx(baseSize: Float, scale: Float, avgPressureRaw: Float): Float {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.25f, 1f)
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 26f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * (0.65f + avgPressure * 0.75f)).coerceAtLeast(8f)
    }

    internal fun computeSoftEraserBlurRadiusPx(blurBaseWidthPx: Float, referenceDiameterPx: Float): Float {
        val safeBase = if (blurBaseWidthPx.isFinite()) blurBaseWidthPx.coerceAtLeast(4f) else 8f
        val safeRef = if (referenceDiameterPx.isFinite() && referenceDiameterPx > 0f) referenceDiameterPx else safeBase
        return max(1.2f, min(safeBase, safeRef) * 0.20f)
    }

    /**
     * Per-segment speed + pressure responsive eraser width following iOS Paper's
     * "slow-precise, fast-wide" physics.
     * Shared 1:1 across dry-ink [drawEraser], [restoreSpotlightMaskStroke],
     * [LiveStrokeSession], and [com.example.ui.canvas.LassoStrokeGeometry].
     */
    internal fun computeEraserSegmentWidthPx(
        baseSize: Float,
        scale: Float,
        speed: Float,
        pressure: Float
    ): Float {
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 26f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, ERASER_MAX_SPEED) else 0f
        // Monotonically increasing smooth S-curve: slow = ~0.45x fine trim, fast = up to ~1.85x broad wipe
        val speedPow = (safeSpeed * 1.25f).pow(1.65f)
        val sCurve = speedPow / (1f + speedPow)
        val speedFactor = (0.45f + 1.40f * sCurve).coerceIn(0.45f, 1.85f)
        val p = sanitizePressure(pressure).coerceIn(0.25f, 1f)
        val pressureFactor = 0.65f + p * 0.75f
        val minW = (safeBase * safeScale * 0.38f).coerceAtLeast(6f)
        val maxW = (safeBase * safeScale * 2.60f).coerceAtLeast(minW + 4f)
        return (safeBase * safeScale * speedFactor * pressureFactor).coerceIn(minW, maxW)
    }

    /**
     * Computes low-pass filtered per-point eraser radii (in pixels) for a smoothed point sequence.
     * Guarantees identical width dynamics across dry-ink rendering, spotlight mask restoration,
     * and lasso eraser collision geometry.
     */
    internal fun computeEraserPointRadiiPx(
        smoothedPoints: List<StrokePoint>,
        baseSize: Float,
        scale: Float,
        width: Float,
        height: Float
    ): FloatArray {
        val n = smoothedPoints.size
        if (n == 0) return FloatArray(0)
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        val radii = FloatArray(n)
        var prevWidth = computeEraserSegmentWidthPx(
            baseSize = baseSize,
            scale = safeScale,
            speed = ERASER_INITIAL_SPEED,
            pressure = smoothedPoints[0].pressure
        )
        radii[0] = prevWidth * 0.5f
        for (i in 0 until n - 1) {
            val p0 = smoothedPoints[i]
            val p1 = smoothedPoints[i + 1]
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val dist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            val speed = ((dist / safeScale) / dt).coerceIn(0f, ERASER_MAX_SPEED)
            val targetWidth = computeEraserSegmentWidthPx(baseSize, safeScale, speed, p1.pressure)
            val w1 = prevWidth * 0.45f + targetWidth * 0.55f
            radii[i + 1] = w1 * 0.5f
            prevWidth = w1
        }
        return radii
    }

    private fun buildEraserCapsulePath(
        pts: List<StrokePoint>,
        radiiPx: FloatArray,
        width: Float,
        height: Float
    ): Path {
        val path = Path()
        if (pts.isEmpty() || radiiPx.isEmpty()) return path
        val xStart = sanitizeCoord(pts[0].x) * width
        val yStart = sanitizeCoord(pts[0].y) * height
        path.addCircle(xStart, yStart, radiiPx[0].coerceAtLeast(0.5f), Path.Direction.CW)
        for (i in 0 until pts.size - 1) {
            val x0 = sanitizeCoord(pts[i].x) * width
            val y0 = sanitizeCoord(pts[i].y) * height
            val x1 = sanitizeCoord(pts[i + 1].x) * width
            val y1 = sanitizeCoord(pts[i + 1].y) * height
            appendVariableWidthCapsule(
                path = path,
                x0 = x0,
                y0 = y0,
                r0 = radiiPx[i],
                x1 = x1,
                y1 = y1,
                r1 = radiiPx[i + 1],
                includeStartCap = false
            )
        }
        return path
    }

    internal fun computeWatercolorWashAlpha(avgPressureRaw: Float, opacity: Float): Int {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.15f, 1f)
        return ((0.20f + avgPressure * 0.28f) * opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(32, 142)
    }

    /**
     * Computes outer optical-layer alpha for bucketed watercolor rendering.
     * Per-bucket pigment density is modulated inside the layer, while stroke [opacity]
     * scales the unified outer optical composite pass once.
     */
    internal fun computeWatercolorOuterCompositeAlpha(opacity: Float): Int {
        val safeOpacity = if (opacity.isFinite()) opacity.coerceIn(0f, 1f) else 1f
        return (safeOpacity * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    /**
     * Computes normalized watercolor segment speed (reference units per ms).
     * Safely falls back to [WC_DEFAULT_FALLBACK_SPEED] when timestamps are missing or non-monotonic
     * so historical strokes without valid timestamps render at balanced medium concentration.
     */
    internal fun computeWatercolorSegmentSpeed(
        p0: StrokePoint,
        p1: StrokePoint,
        distPx: Float,
        scale: Float
    ): Float {
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        if (!distPx.isFinite() || distPx < 0f) return WC_DEFAULT_FALLBACK_SPEED
        val t0 = p0.timestamp
        val t1 = p1.timestamp
        if (t0 <= 0L || t1 <= 0L || t1 <= t0) {
            return WC_DEFAULT_FALLBACK_SPEED
        }
        val dtMs = (t1 - t0).coerceIn(1L, 500L).toFloat()
        return ((distPx / safeScale) / dtMs).coerceIn(0f, WC_MAX_SPEED)
    }

    /**
     * Shared monotonic velocity + pressure watercolor concentration curve in `[0f, 1f]`.
     * Fast sweeps dilute toward translucent washes (`~0.18..0.35`); slow strokes and brief pauses
     * concentrate pigment toward rich saturation (`~0.85..1.00`).
     */
    internal fun computeWatercolorSegmentConcentration(
        speed: Float,
        pressure: Float
    ): Float {
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, WC_MAX_SPEED) else WC_DEFAULT_FALLBACK_SPEED
        val p = sanitizePressure(pressure).coerceIn(0.15f, 1f)
        val speedDilution = 1f / (1f + (safeSpeed * 0.42f).pow(1.18f))
        val pressureFactor = 0.68f + p * 0.32f
        val speedWeight = 0.14f + 0.86f * speedDilution
        return (speedWeight * pressureFactor).coerceIn(0f, 1f)
    }

    /**
     * Quantizes a smoothed `[0f, 1f]` watercolor concentration into `0 until WC_CONCENTRATION_BUCKET_COUNT`.
     */
    internal fun quantizeWatercolorConcentrationBucket(concentration: Float): Int {
        val c = if (concentration.isFinite()) concentration.coerceIn(0f, 1f) else 0.5f
        // Map effective operating range [0.24, 0.94] evenly across 5 buckets
        val normalized = ((c - 0.24f) / 0.70f).coerceIn(0f, 0.9999f)
        return (normalized * WC_CONCENTRATION_BUCKET_COUNT).toInt()
            .coerceIn(0, WC_CONCENTRATION_BUCKET_COUNT - 1)
    }

    /**
     * Returns the wash density factor for concentration bucket [bucketIndex].
     */
    internal fun getWatercolorBucketWashFactor(bucketIndex: Int): Float {
        return WC_BUCKET_WASH_FACTORS[bucketIndex.coerceIn(0, WC_CONCENTRATION_BUCKET_COUNT - 1)]
    }

    /**
     * Computes the exact SRC_OVER incremental delta alpha needed to advance a single watercolor
     * channel from [prevDrawnBucket] (or `-1` if none drawn yet) to [targetBucket].
     */
    internal fun computeWatercolorChannelDeltaAlpha(
        baseChannelAlpha: Int,
        targetBucket: Int,
        prevDrawnBucket: Int
    ): Int {
        val baseNorm = (baseChannelAlpha.coerceIn(0, 255) / 255f)
        val targetNorm = (baseNorm * getWatercolorBucketWashFactor(targetBucket)).coerceIn(0f, 0.98f)
        val prevNorm = if (prevDrawnBucket >= 0) {
            (baseNorm * getWatercolorBucketWashFactor(prevDrawnBucket)).coerceIn(0f, 0.97f)
        } else {
            0f
        }
        val deltaNorm = if (prevNorm <= 0f) {
            targetNorm
        } else {
            ((targetNorm - prevNorm) / (1f - prevNorm).coerceAtLeast(0.02f)).coerceIn(0f, 1f)
        }
        return (deltaNorm * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    /**
     * Computes the soft translucent buildup alpha for wet-on-wet pass [passIndex] (`1..WC_MAX_WET_PASSES-1`),
     * modulated by that pass's average concentration and asymptotically attenuated to prevent mud/blackout.
     */
    internal fun computeWatercolorBuildupAlpha(
        passIndex: Int,
        avgConcentration: Float
    ): Int {
        if (passIndex <= 0 || passIndex >= WC_MAX_WET_PASSES) return 0
        val weight = WC_BUILDUP_PASS_WEIGHTS[passIndex]
        val conc = if (avgConcentration.isFinite()) avgConcentration.coerceIn(0.25f, 1f) else 0.65f
        val washScale = 0.45f + 0.55f * conc
        val alphaNorm = (WC_CORE_ALPHA / 255f) * weight * washScale
        return (alphaNorm * 255f + 0.5f).toInt().coerceIn(10, 74)
    }

    /**
     * Deterministic single-stroke wet-on-wet pass detector shared 1:1 between dry-ink [drawWatercolor]
     * and live wet-ink [LiveStrokeSession]. Detects back-and-forth reversals and self-crossing loops
     * after sufficient arc length, capping pass depth at [WC_MAX_WET_PASSES] - 1.
     */
    internal class WatercolorPassTracker {
        var currentPass: Int = 0
            private set
        private var totalArcLen: Float = 0f
        private var passArcLen: Float = 0f
        private var dirX: Float = 0f
        private var dirY: Float = 0f
        private var hasDir: Boolean = false

        private val anchorX = FloatArray(WC_BUILDUP_MAX_ANCHORS)
        private val anchorY = FloatArray(WC_BUILDUP_MAX_ANCHORS)
        private val anchorArc = FloatArray(WC_BUILDUP_MAX_ANCHORS)
        private val anchorPass = IntArray(WC_BUILDUP_MAX_ANCHORS)
        private var anchorCount: Int = 0
        private var lastAnchorArcLen: Float = -1e6f

        fun reset() {
            currentPass = 0
            totalArcLen = 0f
            passArcLen = 0f
            dirX = 0f
            dirY = 0f
            hasDir = false
            anchorCount = 0
            lastAnchorArcLen = -1e6f
        }

        fun beginAt(x: Float, y: Float) {
            reset()
            recordAnchor(x, y)
        }

        fun advanceSegment(
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
            widthPx: Float,
            scale: Float
        ): Int {
            val dx = x1 - x0
            val dy = y1 - y0
            val dist = hypot(dx, dy)
            if (!dist.isFinite() || dist < 0.25f) return currentPass

            val safeWidth = if (widthPx.isFinite()) widthPx.coerceAtLeast(6f) else 24f
            val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
            val ux = dx / dist
            val uy = dy / dist

            totalArcLen += dist
            passArcLen += dist

            if (currentPass < WC_MAX_WET_PASSES - 1) {
                val minReversalArc = max(safeWidth * 1.35f, 24f * safeScale)
                var triggeredNewPass = false

                if (hasDir && passArcLen >= minReversalArc) {
                    val dot = dirX * ux + dirY * uy
                    if (dot < WC_PASS_REVERSAL_DOT_THRESHOLD) {
                        triggeredNewPass = true
                    }
                }

                if (!triggeredNewPass) {
                    val minLoopArc = max(safeWidth * 2.5f, 48f * safeScale)
                    val hitRadiusSq = (safeWidth * 0.85f) * (safeWidth * 0.85f)
                    for (i in 0 until anchorCount) {
                        if (anchorPass[i] != currentPass) continue
                        if (totalArcLen - anchorArc[i] < minLoopArc) continue
                        val adx = x1 - anchorX[i]
                        val ady = y1 - anchorY[i]
                        if (adx * adx + ady * ady <= hitRadiusSq) {
                            triggeredNewPass = true
                            break
                        }
                    }
                }

                if (triggeredNewPass) {
                    currentPass = (currentPass + 1).coerceAtMost(WC_MAX_WET_PASSES - 1)
                    passArcLen = dist
                    dirX = ux
                    dirY = uy
                    hasDir = true
                    recordAnchor(x1, y1)
                    return currentPass
                }
            }

            if (!hasDir) {
                dirX = ux
                dirY = uy
                hasDir = true
            } else {
                // Smooth incoming heading to resist single-sample pointer jitter while reacting to real turns
                val blend = (dist / max(safeWidth * 0.75f, 12f * safeScale)).coerceIn(0.18f, 0.65f)
                val nx = dirX * (1f - blend) + ux * blend
                val ny = dirY * (1f - blend) + uy * blend
                val nLen = hypot(nx, ny)
                if (nLen > 1e-4f) {
                    dirX = nx / nLen
                    dirY = ny / nLen
                }
            }

            val anchorSpacing = max(safeWidth * 0.5f, 10f * safeScale)
            if (totalArcLen - lastAnchorArcLen >= anchorSpacing) {
                recordAnchor(x1, y1)
            }
            return currentPass
        }

        private fun recordAnchor(x: Float, y: Float) {
            if (anchorCount >= WC_BUILDUP_MAX_ANCHORS) return
            anchorX[anchorCount] = x
            anchorY[anchorCount] = y
            anchorArc[anchorCount] = totalArcLen
            anchorPass[anchorCount] = currentPass
            anchorCount++
            lastAnchorArcLen = totalArcLen
        }
    }

    internal fun computeWatercolorWidthPx(baseSize: Float, scale: Float, avgPressureRaw: Float): Float {
        val avgPressure = sanitizePressure(avgPressureRaw).coerceIn(0.15f, 1f)
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 34f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * (0.72f + avgPressure * 0.56f)).coerceAtLeast(10f)
    }

    /**
     * Per-segment dynamic watercolor width modulated by stylus pressure and stroke speed.
     * Shared 1:1 between dry-ink [drawWatercolor] and live wet-ink [LiveStrokeSession].
     */
    internal fun computeWatercolorSegmentWidthPx(
        baseSize: Float,
        scale: Float,
        speed: Float,
        pressure: Float
    ): Float {
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 34f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        val p = sanitizePressure(pressure)
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0f, 6f) else 0f
        // Slow heavy-pressure wash spreads wider; fast light-pressure sweep stays narrow & luminous
        val pressureFactor = 0.52f + p.pow(0.88f) * 0.92f
        val speedFactor = (0.62f + 0.56f / (1f + (safeSpeed * 0.58f).pow(1.25f))).coerceIn(0.62f, 1.18f)
        val minW = (safeBase * safeScale * 0.36f).coerceAtLeast(6f)
        val maxW = (safeBase * safeScale * 1.68f).coerceAtLeast(minW + 4f)
        return (safeBase * safeScale * pressureFactor * speedFactor).coerceIn(minW, maxW)
    }

    /**
     * Resolution-independent cold-press paper grain scale shared by paper, pencil, and watercolor shaders.
     */
    internal fun computePaperGrainScale(scale: Float): Float =
        ColdPressPaperGrain.computeGrainScale(scale)

    /**
     * Creates a tiled cold-press paper tooth [BitmapShader] with a local scale matrix
     * matching [scale] so grain proportions stay locked across paper, brushes, and exports.
     */
    internal fun createScaledPaperGrainShader(scale: Float): BitmapShader =
        ColdPressPaperGrain.createGraphiteToothShader(scale)

    internal fun createScaledWatercolorGrainShader(scale: Float): BitmapShader =
        ColdPressPaperGrain.createWatercolorGranulationShader(scale)

    /**
     * Hardware-accelerated [BlurMaskFilter] is unsupported below API 28 (Android P, minSdk = 24).
     */
    internal fun isBlurMaskFilterSupported(
        canvas: Canvas,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = sdkInt >= Build.VERSION_CODES.P || !canvas.isHardwareAccelerated

    /**
     * Excludes [path] from [canvas]'s current clip region in a way compatible with `minSdk = 24`.
     * Uses [Canvas.clipOutPath] on API 26+ and falls back to `clipPath(path, Region.Op.DIFFERENCE)`
     * on API 24–25 so watercolor hollow rings and live-tail seam masks execute in Skia/GPU clipping
     * instead of CPU planar path boolean subtraction.
     */
    internal fun clipOutPathCompat(
        canvas: Canvas,
        path: Path,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        if (path.isEmpty) return true
        return if (sdkInt >= Build.VERSION_CODES.O) {
            canvas.clipOutPath(path)
        } else {
            @Suppress("DEPRECATION")
            canvas.clipPath(path, Region.Op.DIFFERENCE)
        }
    }

    private inline fun withClipOutPaths(
        canvas: Canvas,
        clipOutA: Path? = null,
        clipOutB: Path? = null,
        block: () -> Unit
    ) {
        val hasA = clipOutA != null && !clipOutA.isEmpty
        val hasB = clipOutB != null && !clipOutB.isEmpty
        if (!hasA && !hasB) {
            block()
            return
        }
        val saveCount = canvas.save()
        try {
            if (hasA) clipOutPathCompat(canvas, clipOutA)
            if (hasB) clipOutPathCompat(canvas, clipOutB)
            block()
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    internal fun computeMarkerCompositeAlpha(opacity: Float): Int {
        return (0.46f * opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(34, 180)
    }

    /**
     * Translucent, gently desaturated watercolor core pigment (no white tinting),
     * preserving true translucent wash appearance on dark and colored paper.
     */
    internal fun computeWatercolorCoreColorArgb(baseColor: Int): Int {
        val r = Color.red(baseColor)
        val g = Color.green(baseColor)
        val b = Color.blue(baseColor)
        val luma = 0.299f * r + 0.587f * g + 0.114f * b
        val desatR = (r * 0.85f + luma * 0.15f).toInt().coerceIn(0, 255)
        val desatG = (g * 0.85f + luma * 0.15f).toInt().coerceIn(0, 255)
        val desatB = (b * 0.85f + luma * 0.15f).toInt().coerceIn(0, 255)
        return Color.argb(WC_CORE_ALPHA, desatR, desatG, desatB)
    }

    internal fun computeWatercolorEdgeColorRgb(baseColor: Int): Int {
        val r = (Color.red(baseColor) * WC_EDGE_DARKEN_FACTOR).toInt().coerceIn(0, 255)
        val g = (Color.green(baseColor) * WC_EDGE_DARKEN_FACTOR).toInt().coerceIn(0, 255)
        val b = (Color.blue(baseColor) * WC_EDGE_DARKEN_FACTOR).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    /**
     * Aligns horizontal side-shading oval (radiusX > radiusY) with Android MotionEvent.getOrientation(),
     * where 0 rad points toward -Y and +PI/2 points toward +X.
     */
    internal fun computePencilTiltRotationDegrees(orientationRad: Float): Float {
        return Math.toDegrees(sanitizeOrientation(orientationRad).toDouble()).toFloat() - 90f
    }

    internal fun wrapAngleRad(angleRad: Float): Float {
        if (!angleRad.isFinite()) return 0f
        val twoPi = (2.0 * PI).toFloat()
        var wrapped = (angleRad + PI.toFloat()) % twoPi
        if (wrapped < 0f) wrapped += twoPi
        return wrapped - PI.toFloat()
    }

    /**
     * 3-point weighted (0.2 / 0.6 / 0.2) shortest-arc angular smoothing in radians,
     * preventing discontinuities across the ±PI wrap boundary.
     */
    internal fun smoothAngleShortestArc(aRad: Float, bRad: Float, cRad: Float): Float {
        val b = wrapAngleRad(sanitizeOrientation(bRad))
        val da = wrapAngleRad(sanitizeOrientation(aRad) - b)
        val dc = wrapAngleRad(sanitizeOrientation(cRad) - b)
        return wrapAngleRad(b + da * 0.2f + dc * 0.2f)
    }

    internal fun smoothInteriorPoint(a: StrokePoint, b: StrokePoint, c: StrokePoint): StrokePoint {
        return b.copy(
            x = a.x * 0.2f + b.x * 0.6f + c.x * 0.2f,
            y = a.y * 0.2f + b.y * 0.6f + c.y * 0.2f,
            pressure = a.pressure * 0.2f + b.pressure * 0.6f + c.pressure * 0.2f,
            tilt = (sanitizeTilt(a.tilt) * 0.2f + sanitizeTilt(b.tilt) * 0.6f + sanitizeTilt(c.tilt) * 0.2f)
                .coerceIn(0f, 1.57f),
            orientation = smoothAngleShortestArc(a.orientation, b.orientation, c.orientation)
        )
    }

    /**
     * Distance-based fountain pen entry taper shared 1:1 between live wet-ink and dry-ink replay.
     */
    internal fun computeFountainPenEntryTaper(
        cumulativeDistPx: Float,
        baseRadius: Float,
        isSmartShape: Boolean
    ): Float {
        if (isSmartShape) return 1.0f
        val safeDist = if (cumulativeDistPx.isFinite()) cumulativeDistPx.coerceAtLeast(0f) else 0f
        val entryLengthPx = (baseRadius * 8f).coerceAtLeast(12f)
        if (safeDist >= entryLengthPx) return 1.0f
        return 0.38f + smoothStep((safeDist / entryLengthPx).coerceIn(0f, 1f)) * 0.62f
    }

    /**
     * Distance-based fountain pen exit taper for smooth lift-up tip completion.
     */
    internal fun computeFountainPenExitTaper(
        remainingDistPx: Float,
        totalDistPx: Float,
        baseRadius: Float,
        isSmartShape: Boolean
    ): Float {
        if (isSmartShape) return 1.0f
        val safeRem = if (remainingDistPx.isFinite()) remainingDistPx.coerceAtLeast(0f) else 0f
        val safeTotal = if (totalDistPx.isFinite()) totalDistPx.coerceAtLeast(0f) else 0f
        val exitLengthPx = min(safeTotal * 0.18f, (baseRadius * 10f).coerceAtLeast(16f))
        if (exitLengthPx <= 0.001f || safeRem >= exitLengthPx) return 1.0f
        return 0.22f + smoothStep((safeRem / exitLengthPx).coerceIn(0f, 1f)) * 0.78f
    }

    /**
     * Adaptive interpolation step count for fountain pen segments, scaling with segment length
     * to eliminate high-speed beading while clamping extreme coordinates safely.
     */
    internal fun computeFountainPenSteps(distPx: Float, r0: Float, r1: Float): Int {
        if (!distPx.isFinite() || distPx <= 0f) return 1
        val minRadius = min(r0, r1).coerceAtLeast(0.55f)
        val spacing = max(0.75f, minRadius * 0.35f)
        val rawSteps = ceil((distPx / spacing).toDouble()).toInt().coerceAtLeast(1)
        val adaptiveCap = max(40, (distPx / max(0.75f, minRadius * 0.45f)).toInt() + 1).coerceAtMost(512)
        return rawSteps.coerceAtMost(adaptiveCap)
    }

    /**
     * Control-polygon arc-length upper bound `|P0 -> C| + |C -> P1|` for a quadratic Bézier curve,
     * used for adaptive subdivision step calculation.
     */
    internal fun computeQuadraticBezierControlLength(
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float
    ): Float {
        val len = hypot(cx - x0, cy - y0) + hypot(x1 - cx, y1 - cy)
        return if (len.isFinite()) len.coerceAtLeast(0f) else 0f
    }

    /**
     * Samples a quadratic Bézier curve `B(t) = (1-t)^2 P0 + 2(1-t)t C + t^2 P1` along with linearly
     * interpolated radius `r(t) = r0 + (r1 - r0) * t` using adaptive step count clamped to `[1, maxSteps]`.
     */
    internal inline fun subdivideQuadraticBezier(
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float,
        r0: Float,
        r1: Float,
        steps: Int,
        maxSteps: Int = 512,
        startStep: Int = 0,
        onSample: (x: Float, y: Float, radius: Float, t: Float) -> Unit
    ) {
        val clampedSteps = steps.coerceIn(1, maxSteps.coerceAtLeast(1))
        val invSteps = 1f / clampedSteps
        val sStart = startStep.coerceIn(0, clampedSteps)
        for (s in sStart..clampedSteps) {
            val t = s * invSteps
            val omt = 1f - t
            val bx = omt * omt * x0 + 2f * omt * t * cx + t * t * x1
            val by = omt * omt * y0 + 2f * omt * t * cy + t * t * y1
            val br = r0 + (r1 - r0) * t
            onSample(bx, by, br, t)
        }
    }

    /**
     * Shared midpoint quadratic Bézier subdivider for three consecutive smoothed points
     * `(pPrev, pCurr, pNext)`. Uses front midpoint `m0 = mid(pPrev, pCurr)` and back midpoint
     * `m1 = mid(pCurr, pNext)` as endpoints with `pCurr` as the control point.
     */
    internal inline fun subdivideMidpointQuadraticBezier(
        prevX: Float,
        prevY: Float,
        currX: Float,
        currY: Float,
        nextX: Float,
        nextY: Float,
        r0: Float,
        r1: Float,
        steps: Int,
        maxSteps: Int = 512,
        startStep: Int = 0,
        onSample: (x: Float, y: Float, radius: Float, t: Float) -> Unit
    ) {
        val m0x = (prevX + currX) * 0.5f
        val m0y = (prevY + currY) * 0.5f
        val m1x = (currX + nextX) * 0.5f
        val m1y = (currY + nextY) * 0.5f
        subdivideQuadraticBezier(
            x0 = m0x,
            y0 = m0y,
            cx = currX,
            cy = currY,
            x1 = m1x,
            y1 = m1y,
            r0 = r0,
            r1 = r1,
            steps = steps,
            maxSteps = maxSteps,
            startStep = startStep,
            onSample = onSample
        )
    }

    private const val SMUDGE_PATCH_SIZE = 24
    private const val SMUDGE_PATCH_CELLS = SMUDGE_PATCH_SIZE * SMUDGE_PATCH_SIZE
    private const val SMUDGE_RETAINED_SNAPSHOT_MAX_PIXELS = 512 * 512

    private val SMUDGE_PATCH_OFFSETS: FloatArray = FloatArray(SMUDGE_PATCH_SIZE) { i ->
        ((i + 0.5f) / SMUDGE_PATCH_SIZE.toFloat()) * 2f - 1f
    }

    /**
     * Smooth C1-continuous radial feathering mask `(1 - d^2)^2` in `[0, 1]`,
     * providing velvety soft smudge edges across all API levels (including API 24-27 hardware canvases)
     * without relying on [BlurMaskFilter].
     */
    internal val SMUDGE_RADIAL_MASK: FloatArray = FloatArray(SMUDGE_PATCH_CELLS).apply {
        for (iy in 0 until SMUDGE_PATCH_SIZE) {
            val v = SMUDGE_PATCH_OFFSETS[iy]
            val row = iy * SMUDGE_PATCH_SIZE
            for (ix in 0 until SMUDGE_PATCH_SIZE) {
                val u = SMUDGE_PATCH_OFFSETS[ix]
                val d2 = u * u + v * v
                this[row + ix] = if (d2 >= 1f) {
                    0f
                } else {
                    val inv = 1f - d2
                    inv * inv
                }
            }
        }
    }

    internal fun computeSmudgeBaseRadiusPx(baseSize: Float, scale: Float): Float {
        val safeBase = if (baseSize.isFinite()) baseSize.coerceAtLeast(1f) else 28f
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0.001f) else 1f
        return (safeBase * safeScale * 0.65f).coerceIn(8f, 52f)
    }

    internal fun computeSmudgeRadiusPx(baseRadius: Float, pressure: Float): Float {
        val safeBase = if (baseRadius.isFinite()) baseRadius.coerceIn(8f, 52f) else 12f
        return (safeBase * (0.82f + sanitizePressure(pressure) * 0.36f)).coerceIn(6f, 60f)
    }

    internal fun computeSmudgeDepositStrength(pressure: Float, carryStrength: Float): Float {
        val p = sanitizePressure(pressure)
        val c = if (carryStrength.isFinite()) carryStrength.coerceIn(0f, 1f) else 0f
        return ((0.34f + p * 0.24f) * c).coerceIn(0f, 0.64f)
    }

    internal fun computeSmudgeStepCount(distPx: Float, avgRadiusPx: Float): Int {
        if (!distPx.isFinite() || distPx <= 0f) return 1
        val safeR = if (avgRadiusPx.isFinite()) avgRadiusPx.coerceAtLeast(1f) else 12f
        val spacing = max(2.2f, safeR * 0.26f)
        return max(1, ceil((distPx / spacing).toDouble()).toInt()).coerceAtMost(24)
    }

    internal sealed class SmudgePixelWorkspace(
        val bmpW: Int,
        val bmpH: Int
    ) {
        abstract fun readRect(left: Int, top: Int, width: Int, height: Int, outPixels: IntArray)
        abstract fun writeRect(left: Int, top: Int, width: Int, height: Int, pixels: IntArray)

        fun samplePatch(
            srcCx: Float,
            srcCy: Float,
            srcRx: Float,
            srcRy: Float,
            kernel: SmudgePatchKernel,
            outPixels: IntArray
        ) {
            val maxX = bmpW - 1
            val maxY = bmpH - 1
            val left = floor((srcCx - srcRx).toDouble()).toInt().coerceIn(0, maxX)
            val top = floor((srcCy - srcRy).toDouble()).toInt().coerceIn(0, maxY)
            val right = ceil((srcCx + srcRx).toDouble()).toInt().coerceIn(left, maxX)
            val bottom = ceil((srcCy + srcRy).toDouble()).toInt().coerceIn(top, maxY)
            val regionW = (right - left + 1).coerceAtLeast(1)
            val regionH = (bottom - top + 1).coerceAtLeast(1)
            val regionBuf = kernel.ensureLocalSampleBuffer(regionW * regionH)
            readRect(left, top, regionW, regionH, regionBuf)
            val maxLx = regionW - 1
            val maxLy = regionH - 1
            for (iy in 0 until SMUDGE_PATCH_SIZE) {
                val sy = (srcCy + SMUDGE_PATCH_OFFSETS[iy] * srcRy).toInt().coerceIn(0, maxY)
                val ly = (sy - top).coerceIn(0, maxLy)
                val srcRow = ly * regionW
                val dstRow = iy * SMUDGE_PATCH_SIZE
                for (ix in 0 until SMUDGE_PATCH_SIZE) {
                    val sx = (srcCx + SMUDGE_PATCH_OFFSETS[ix] * srcRx).toInt().coerceIn(0, maxX)
                    val lx = (sx - left).coerceIn(0, maxLx)
                    outPixels[dstRow + ix] = regionBuf[srcRow + lx]
                }
            }
        }

        class BitmapWorkspace(
            val bitmap: Bitmap
        ) : SmudgePixelWorkspace(bitmap.width, bitmap.height) {
            override fun readRect(left: Int, top: Int, width: Int, height: Int, outPixels: IntArray) {
                bitmap.getPixels(outPixels, 0, width, left, top, width, height)
            }

            override fun writeRect(left: Int, top: Int, width: Int, height: Int, pixels: IntArray) {
                bitmap.setPixels(pixels, 0, width, left, top, width, height)
            }
        }

        class BufferWorkspace(
            val pixels: IntArray,
            val subW: Int,
            val subH: Int,
            val offsetX: Int,
            val offsetY: Int,
            bmpW: Int,
            bmpH: Int
        ) : SmudgePixelWorkspace(bmpW, bmpH) {
            override fun readRect(left: Int, top: Int, width: Int, height: Int, outPixels: IntArray) {
                val maxLx = subW - 1
                val maxLy = subH - 1
                for (ry in 0 until height) {
                    val ly = (top + ry - offsetY).coerceIn(0, maxLy)
                    val srcRow = ly * subW
                    val dstRow = ry * width
                    for (rx in 0 until width) {
                        val lx = (left + rx - offsetX).coerceIn(0, maxLx)
                        outPixels[dstRow + rx] = pixels[srcRow + lx]
                    }
                }
            }

            override fun writeRect(left: Int, top: Int, width: Int, height: Int, pixels: IntArray) {
                for (ry in 0 until height) {
                    val ly = top + ry - offsetY
                    if (ly < 0 || ly >= subH) continue
                    val dstRow = ly * subW
                    val srcRow = ry * width
                    for (rx in 0 until width) {
                        val lx = left + rx - offsetX
                        if (lx < 0 || lx >= subW) continue
                        this.pixels[dstRow + lx] = pixels[srcRow + rx]
                    }
                }
            }
        }
    }

    /**
     * Reusable local pixel-patch pickup, directional carry, in-place pixel replacement, and
     * cold-press paper-grain-modulated blending kernel shared 1:1 between dry-ink [drawSmudge]
     * and live wet-ink [LiveStrokeSession.appendSmudge].
     *
     * All buffers are pre-allocated and reused across frames to avoid per-frame allocations on ACTION_MOVE.
     * Never uses [BlurMaskFilter], guaranteeing identical soft feathering on API 24-27 hardware canvases.
     */
    internal class SmudgePatchKernel {
        private val carryA = FloatArray(SMUDGE_PATCH_CELLS)
        private val carryR = FloatArray(SMUDGE_PATCH_CELLS)
        private val carryG = FloatArray(SMUDGE_PATCH_CELLS)
        private val carryB = FloatArray(SMUDGE_PATCH_CELLS)

        private val softA = FloatArray(SMUDGE_PATCH_CELLS)
        private val softR = FloatArray(SMUDGE_PATCH_CELLS)
        private val softG = FloatArray(SMUDGE_PATCH_CELLS)
        private val softB = FloatArray(SMUDGE_PATCH_CELLS)

        private val samplePatchPixels = IntArray(SMUDGE_PATCH_CELLS)
        private val stampPixels = IntArray(SMUDGE_PATCH_CELLS)
        private var localSampleBuf = IntArray(128 * 128)
        private var snapshotBuf = IntArray(0)

        internal val stampBitmap: Bitmap = Bitmap.createBitmap(
            SMUDGE_PATCH_SIZE,
            SMUDGE_PATCH_SIZE,
            Bitmap.Config.ARGB_8888
        )
        internal val stampPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = null
        }
        private val replaceBlitPaint: Paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
            maskFilter = null
        }
        private val srcRect = Rect(0, 0, SMUDGE_PATCH_SIZE, SMUDGE_PATCH_SIZE)
        private val blitSrcRect = Rect()
        private val dstRect = RectF()

        var hasPickedUp: Boolean = false
            private set
        var carryStrength: Float = 0f
            private set
        private var carryMaxAlpha: Float = 0f

        fun reset() {
            carryA.fill(0f)
            carryR.fill(0f)
            carryG.fill(0f)
            carryB.fill(0f)
            hasPickedUp = false
            carryStrength = 0f
            carryMaxAlpha = 0f
        }

        fun ensureLocalSampleBuffer(required: Int): IntArray {
            if (localSampleBuf.size < required) {
                localSampleBuf = IntArray(required)
            }
            return localSampleBuf
        }

        fun acquireSnapshotBuffer(required: Int): IntArray {
            if (required <= SMUDGE_RETAINED_SNAPSHOT_MAX_PIXELS) {
                if (snapshotBuf.size < required) {
                    snapshotBuf = IntArray(required)
                }
                return snapshotBuf
            }
            return IntArray(required)
        }

        fun processSegment(
            workspace: SmudgePixelWorkspace,
            p0: StrokePoint,
            p1: StrokePoint,
            width: Float,
            height: Float,
            baseRadius: Float,
            scale: Float,
            paperGrainEnabled: Boolean,
            overlayCanvas: Canvas? = null
        ) {
            val bmpW = workspace.bmpW
            val bmpH = workspace.bmpH
            if (bmpW <= 0 || bmpH <= 0 || width <= 0f || height <= 0f) return

            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val pressure0 = sanitizePressure(p0.pressure)
            val pressure1 = sanitizePressure(p1.pressure)
            val r0 = computeSmudgeRadiusPx(baseRadius, pressure0)
            val r1 = computeSmudgeRadiusPx(baseRadius, pressure1)
            val srcScaleX = bmpW.toFloat() / width
            val srcScaleY = bmpH.toFloat() / height

            if (!hasPickedUp) {
                initializeCarryPatch(workspace, x0 * srcScaleX, y0 * srcScaleY, r0 * srcScaleX, r0 * srcScaleY)
                hasPickedUp = true
            }

            val dist = hypot(x1 - x0, y1 - y0)
            val avgRadius = (r0 + r1) * 0.5f
            val steps = computeSmudgeStepCount(dist, avgRadius)
            val stepDist = dist / steps

            for (s in 1..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                val r = r0 + (r1 - r0) * t
                val p = pressure0 + (pressure1 - pressure0) * t

                val deposit = computeSmudgeDepositStrength(p, carryStrength)
                if (deposit > 0.005f) {
                    stampCarriedPatchInPlace(
                        workspace = workspace,
                        srcCx = cx * srcScaleX,
                        srcCy = cy * srcScaleY,
                        srcRx = r * srcScaleX,
                        srcRy = r * srcScaleY,
                        width = width,
                        height = height,
                        scale = scale,
                        pressure = p,
                        depositStrength = deposit,
                        paperGrainEnabled = paperGrainEnabled,
                        overlayCanvas = overlayCanvas
                    )
                }

                updateCarryPatch(
                    workspace = workspace,
                    srcCx = cx * srcScaleX,
                    srcCy = cy * srcScaleY,
                    srcRx = r * srcScaleX,
                    srcRy = r * srcScaleY,
                    stepDistPx = stepDist,
                    radiusPx = r,
                    pressure = p
                )
            }
        }

        /**
         * Non-mutating tail preview along `[x0,y0] -> [x1,y1]` using the current carried patch
         * with radial feathering, optional cold-press paper grain modulation, and distance decay
         * (zero [BlurMaskFilter] usage).
         */
        fun drawTailPreview(
            canvas: Canvas,
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
            pressure0: Float,
            pressure1: Float,
            baseRadius: Float,
            scale: Float = 1f,
            paperGrainEnabled: Boolean = false
        ) {
            if (!hasPickedUp || carryMaxAlpha <= 0.5f) return
            val p0 = sanitizePressure(pressure0)
            val p1 = sanitizePressure(pressure1)
            val r0 = computeSmudgeRadiusPx(baseRadius, p0)
            val r1 = computeSmudgeRadiusPx(baseRadius, p1)
            val dist = hypot(x1 - x0, y1 - y0)
            val avgRadius = (r0 + r1) * 0.5f
            val steps = computeSmudgeStepCount(dist, avgRadius)
            val stepDist = dist / steps
            var previewStrength = (carryMaxAlpha / 255f).coerceIn(0f, 1f)
            for (s in 1..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                val r = r0 + (r1 - r0) * t
                val p = p0 + (p1 - p0) * t
                previewStrength *= computeSmudgeDistanceDecay(stepDist, r)
                val deposit = computeSmudgeDepositStrength(p, previewStrength)
                if (deposit > 0.005f) {
                    stampTailPreviewPatch(canvas, cx, cy, r, p, deposit, scale, paperGrainEnabled)
                }
            }
        }

        private fun initializeCarryPatch(
            workspace: SmudgePixelWorkspace,
            srcCx: Float,
            srcCy: Float,
            srcRx: Float,
            srcRy: Float
        ) {
            workspace.samplePatch(srcCx, srcCy, srcRx, srcRy, this, samplePatchPixels)
            var maxAlpha = 0f
            for (i in 0 until SMUDGE_PATCH_CELLS) {
                val px = samplePatchPixels[i]
                val a = ((px ushr 24) and 0xFF).toFloat()
                if (a > 0f) {
                    val aNorm = a * (1f / 255f)
                    carryA[i] = a
                    carryR[i] = ((px ushr 16) and 0xFF) * aNorm
                    carryG[i] = ((px ushr 8) and 0xFF) * aNorm
                    carryB[i] = (px and 0xFF) * aNorm
                    if (a > maxAlpha) maxAlpha = a
                } else {
                    // Transparent blank paper is an active premultiplied (0,0,0,0) carry sample
                    carryA[i] = 0f
                    carryR[i] = 0f
                    carryG[i] = 0f
                    carryB[i] = 0f
                }
            }
            if (maxAlpha > 0f) {
                softenCarryPatchInPlace()
                carryMaxAlpha = computeMaxCarryAlpha()
            } else {
                carryMaxAlpha = 0f
            }
            // Brush is actively engaged even on blank paper so dragging into ink thins/feathers the edge.
            carryStrength = 1f
        }

        private fun updateCarryPatch(
            workspace: SmudgePixelWorkspace,
            srcCx: Float,
            srcCy: Float,
            srcRx: Float,
            srcRy: Float,
            stepDistPx: Float,
            radiusPx: Float,
            pressure: Float
        ) {
            workspace.samplePatch(srcCx, srcCy, srcRx, srcRy, this, samplePatchPixels)
            val pickupLength = (radiusPx * (1.35f - pressure * 0.35f)).coerceAtLeast(1f)
            val pickupRate = (1f - exp(-stepDistPx / pickupLength)).coerceIn(0.06f, 0.52f)
            val keep = 1f - pickupRate
            val blankDecay = computeSmudgeDistanceDecay(stepDistPx, radiusPx)

            var maxAlpha = 0f
            for (i in 0 until SMUDGE_PATCH_CELLS) {
                val px = samplePatchPixels[i]
                val srcA = ((px ushr 24) and 0xFF).toFloat()
                if (srcA > 0f) {
                    val aNorm = srcA * (1f / 255f)
                    val srcRPre = ((px ushr 16) and 0xFF) * aNorm
                    val srcGPre = ((px ushr 8) and 0xFF) * aNorm
                    val srcBPre = (px and 0xFF) * aNorm
                    val nextA = carryA[i] * keep + srcA * pickupRate
                    carryA[i] = nextA
                    carryR[i] = carryR[i] * keep + srcRPre * pickupRate
                    carryG[i] = carryG[i] * keep + srcGPre * pickupRate
                    carryB[i] = carryB[i] * keep + srcBPre * pickupRate
                    if (nextA > maxAlpha) maxAlpha = nextA
                } else {
                    // Include transparent blank paper in premultiplied RGBA carry weights so blank areas
                    // dilute carried pigment smoothly without skipping empty cells.
                    val blankKeep = keep * blankDecay
                    val nextA = carryA[i] * blankKeep
                    carryA[i] = nextA
                    carryR[i] = carryR[i] * blankKeep
                    carryG[i] = carryG[i] * blankKeep
                    carryB[i] = carryB[i] * blankKeep
                    if (nextA > maxAlpha) maxAlpha = nextA
                }
            }

            if (maxAlpha < 1.5f) {
                carryA.fill(0f)
                carryR.fill(0f)
                carryG.fill(0f)
                carryB.fill(0f)
                carryMaxAlpha = 0f
                carryStrength = 1f
                return
            }

            softenCarryPatchInPlace()
            carryMaxAlpha = computeMaxCarryAlpha()
            carryStrength = 1f
        }

        /**
         * Three-pass zero-copy separable binomial Gaussian softening (`[0.25, 0.5, 0.25]` H then V)
         * in premultiplied space so carried sharp boundaries dissolve naturally into smooth
         * multi-color gradients (both across and along hard edges) without dark transparent halos.
         */
        private fun softenCarryPatchInPlace() {
            val n = SMUDGE_PATCH_SIZE
            val maxIdx = n - 1
            repeat(3) {
                // Horizontal pass: carry -> soft
                for (iy in 0 until n) {
                    val row = iy * n
                    for (ix in 0 until n) {
                        val c = row + ix
                        val l = row + (ix - 1).coerceAtLeast(0)
                        val r = row + (ix + 1).coerceAtMost(maxIdx)
                        softA[c] = carryA[c] * 0.5f + (carryA[l] + carryA[r]) * 0.25f
                        softR[c] = carryR[c] * 0.5f + (carryR[l] + carryR[r]) * 0.25f
                        softG[c] = carryG[c] * 0.5f + (carryG[l] + carryG[r]) * 0.25f
                        softB[c] = carryB[c] * 0.5f + (carryB[l] + carryB[r]) * 0.25f
                    }
                }
                // Vertical pass: soft -> carry (zero arraycopy)
                for (iy in 0 until n) {
                    val row = iy * n
                    val rowUp = (iy - 1).coerceAtLeast(0) * n
                    val rowDown = (iy + 1).coerceAtMost(maxIdx) * n
                    for (ix in 0 until n) {
                        val c = row + ix
                        val u = rowUp + ix
                        val d = rowDown + ix
                        carryA[c] = softA[c] * 0.5f + (softA[u] + softA[d]) * 0.25f
                        carryR[c] = softR[c] * 0.5f + (softR[u] + softR[d]) * 0.25f
                        carryG[c] = softG[c] * 0.5f + (softG[u] + softG[d]) * 0.25f
                        carryB[c] = softB[c] * 0.5f + (softB[u] + softB[d]) * 0.25f
                    }
                }
            }
        }

        private fun computeMaxCarryAlpha(): Float {
            var maxAlpha = 0f
            for (i in 0 until SMUDGE_PATCH_CELLS) {
                val a = carryA[i]
                if (a > maxAlpha) maxAlpha = a
            }
            return maxAlpha
        }

        private fun stampCarriedPatchInPlace(
            workspace: SmudgePixelWorkspace,
            srcCx: Float,
            srcCy: Float,
            srcRx: Float,
            srcRy: Float,
            width: Float,
            height: Float,
            scale: Float,
            pressure: Float,
            depositStrength: Float,
            paperGrainEnabled: Boolean,
            overlayCanvas: Canvas?
        ) {
            val bmpW = workspace.bmpW
            val bmpH = workspace.bmpH
            val maxX = bmpW - 1
            val maxY = bmpH - 1
            val left = floor((srcCx - srcRx).toDouble()).toInt().coerceIn(0, maxX)
            val top = floor((srcCy - srcRy).toDouble()).toInt().coerceIn(0, maxY)
            val right = ceil((srcCx + srcRx).toDouble()).toInt().coerceIn(left, maxX)
            val bottom = ceil((srcCy + srcRy).toDouble()).toInt().coerceIn(top, maxY)
            val regionW = (right - left + 1).coerceAtLeast(1)
            val regionH = (bottom - top + 1).coerceAtLeast(1)
            val regionBuf = ensureLocalSampleBuffer(regionW * regionH)
            workspace.readRect(left, top, regionW, regionH, regionBuf)

            val invRx = 1f / srcRx.coerceAtLeast(1f)
            val invRy = 1f / srcRy.coerceAtLeast(1f)
            val maxPatchCoord = (SMUDGE_PATCH_SIZE - 1).toFloat()
            val halfPatchSize = SMUDGE_PATCH_SIZE * 0.5f

            val heightField = if (paperGrainEnabled) ColdPressPaperGrain.getHeightField() else null
            val tileSize = ColdPressPaperGrain.TILE_SIZE
            val grainScale = if (paperGrainEnabled) ColdPressPaperGrain.computeGrainScale(scale) else 1f
            val worldPerBmpX = width / bmpW.toFloat()
            val worldPerBmpY = height / bmpH.toFloat()
            val invGrainX = if (paperGrainEnabled) worldPerBmpX / grainScale else 0f
            val invGrainY = if (paperGrainEnabled) worldPerBmpY / grainScale else 0f
            val valleyFloor = 0.62f + pressure * 0.12f
            val ridgeRange = 1.28f - valleyFloor

            var anyModified = false
            val carryEmpty = carryMaxAlpha <= 0.5f

            for (ry in 0 until regionH) {
                val py = top + ry
                val v = ((py + 0.5f) - srcCy) * invRy
                val v2 = v * v
                if (v2 >= 1f) continue

                val fy = ((v + 1f) * halfPatchSize - 0.5f).coerceIn(0f, maxPatchCoord)
                val iy0 = fy.toInt()
                val iy1 = (iy0 + 1).coerceAtMost(SMUDGE_PATCH_SIZE - 1)
                val ty = fy - iy0
                val omtY = 1f - ty
                val patchRow0 = iy0 * SMUDGE_PATCH_SIZE
                val patchRow1 = iy1 * SMUDGE_PATCH_SIZE

                val grainRowOffset = if (heightField != null) {
                    val gty = floor((py + 0.5f) * invGrainY).toInt().mod(tileSize)
                    gty * tileSize
                } else {
                    0
                }

                val bufRow = ry * regionW
                for (rx in 0 until regionW) {
                    val px = left + rx
                    val u = ((px + 0.5f) - srcCx) * invRx
                    val d2 = u * u + v2
                    if (d2 >= 1f) continue

                    val dstPx = regionBuf[bufRow + rx]
                    val dstA = ((dstPx ushr 24) and 0xFF).toFloat()
                    if (carryEmpty && dstA <= 0f) continue

                    val invD2 = 1f - d2
                    val radialWeight = invD2 * invD2
                    val grainMod = if (heightField != null) {
                        val gtx = floor((px + 0.5f) * invGrainX).toInt().mod(tileSize)
                        valleyFloor + heightField[grainRowOffset + gtx] * ridgeRange
                    } else {
                        1f
                    }
                    val blendAlpha = (radialWeight * depositStrength * grainMod).coerceIn(0f, 0.92f)
                    if (blendAlpha <= 0.002f) continue

                    val cA: Float
                    val cR: Float
                    val cG: Float
                    val cB: Float
                    if (carryEmpty) {
                        cA = 0f
                        cR = 0f
                        cG = 0f
                        cB = 0f
                    } else {
                        val fx = ((u + 1f) * halfPatchSize - 0.5f).coerceIn(0f, maxPatchCoord)
                        val ix0 = fx.toInt()
                        val ix1 = (ix0 + 1).coerceAtMost(SMUDGE_PATCH_SIZE - 1)
                        val tx = fx - ix0
                        val omtX = 1f - tx
                        val w00 = omtX * omtY
                        val w10 = tx * omtY
                        val w01 = omtX * ty
                        val w11 = tx * ty
                        val idx00 = patchRow0 + ix0
                        val idx10 = patchRow0 + ix1
                        val idx01 = patchRow1 + ix0
                        val idx11 = patchRow1 + ix1
                        cA = carryA[idx00] * w00 + carryA[idx10] * w10 + carryA[idx01] * w01 + carryA[idx11] * w11
                        cR = carryR[idx00] * w00 + carryR[idx10] * w10 + carryR[idx01] * w01 + carryR[idx11] * w11
                        cG = carryG[idx00] * w00 + carryG[idx10] * w10 + carryG[idx01] * w01 + carryG[idx11] * w11
                        cB = carryB[idx00] * w00 + carryB[idx10] * w10 + carryB[idx01] * w01 + carryB[idx11] * w11
                    }

                    if (dstA <= 0f && cA <= 0.5f) continue

                    val effectiveBlend = if (cA < dstA) blendAlpha * 0.52f else blendAlpha
                    val invBlend = 1f - effectiveBlend
                    val outA = dstA * invBlend + cA * effectiveBlend
                    if (outA <= 0.5f) {
                        regionBuf[bufRow + rx] = 0
                    } else {
                        val dstANorm = dstA * (1f / 255f)
                        val dstRPre = ((dstPx ushr 16) and 0xFF) * dstANorm
                        val dstGPre = ((dstPx ushr 8) and 0xFF) * dstANorm
                        val dstBPre = (dstPx and 0xFF) * dstANorm
                        val outRPre = dstRPre * invBlend + cR * effectiveBlend
                        val outGPre = dstGPre * invBlend + cG * effectiveBlend
                        val outBPre = dstBPre * invBlend + cB * effectiveBlend
                        val invOutA = 255f / outA
                        val ai = (outA + 0.5f).toInt().coerceIn(1, 255)
                        val ri = (outRPre * invOutA + 0.5f).toInt().coerceIn(0, 255)
                        val gi = (outGPre * invOutA + 0.5f).toInt().coerceIn(0, 255)
                        val bi = (outBPre * invOutA + 0.5f).toInt().coerceIn(0, 255)
                        regionBuf[bufRow + rx] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
                    }
                    anyModified = true
                }
            }

            if (!anyModified) return
            workspace.writeRect(left, top, regionW, regionH, regionBuf)

            if (overlayCanvas != null) {
                when (workspace) {
                    is SmudgePixelWorkspace.BitmapWorkspace -> {
                        blitSrcRect.set(left, top, right + 1, bottom + 1)
                        dstRect.set(
                            left * worldPerBmpX,
                            top * worldPerBmpY,
                            (right + 1) * worldPerBmpX,
                            (bottom + 1) * worldPerBmpY
                        )
                        overlayCanvas.drawBitmap(workspace.bitmap, blitSrcRect, dstRect, replaceBlitPaint)
                    }
                    is SmudgePixelWorkspace.BufferWorkspace -> {
                        // Resample the updated circular patch onto reusable stampBitmap for read-only overlay canvases
                        var anyVisible = false
                        val maxLx = regionW - 1
                        val maxLy = regionH - 1
                        for (iy in 0 until SMUDGE_PATCH_SIZE) {
                            val sy = (srcCy + SMUDGE_PATCH_OFFSETS[iy] * srcRy).toInt().coerceIn(0, maxY)
                            val ly = (sy - top).coerceIn(0, maxLy)
                            val srcRow = ly * regionW
                            val dstRow = iy * SMUDGE_PATCH_SIZE
                            for (ix in 0 until SMUDGE_PATCH_SIZE) {
                                val w = SMUDGE_RADIAL_MASK[dstRow + ix]
                                if (w <= 0f) {
                                    stampPixels[dstRow + ix] = 0
                                    continue
                                }
                                val sx = (srcCx + SMUDGE_PATCH_OFFSETS[ix] * srcRx).toInt().coerceIn(0, maxX)
                                val lx = (sx - left).coerceIn(0, maxLx)
                                val px = regionBuf[srcRow + lx]
                                stampPixels[dstRow + ix] = px
                                if ((px ushr 24) != 0) anyVisible = true
                            }
                        }
                        if (anyVisible) {
                            stampBitmap.setPixels(
                                stampPixels,
                                0,
                                SMUDGE_PATCH_SIZE,
                                0,
                                0,
                                SMUDGE_PATCH_SIZE,
                                SMUDGE_PATCH_SIZE
                            )
                            dstRect.set(
                                (srcCx - srcRx) * worldPerBmpX,
                                (srcCy - srcRy) * worldPerBmpY,
                                (srcCx + srcRx) * worldPerBmpX,
                                (srcCy + srcRy) * worldPerBmpY
                            )
                            overlayCanvas.drawBitmap(stampBitmap, srcRect, dstRect, stampPaint)
                        }
                    }
                }
            }
        }

        private fun stampTailPreviewPatch(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            radius: Float,
            pressure: Float,
            depositStrength: Float,
            scale: Float,
            paperGrainEnabled: Boolean
        ) {
            val heightField = if (paperGrainEnabled) ColdPressPaperGrain.getHeightField() else null
            val tileSize = ColdPressPaperGrain.TILE_SIZE
            val invGrain = if (paperGrainEnabled) 1f / ColdPressPaperGrain.computeGrainScale(scale) else 0f
            val valleyFloor = 0.62f + pressure * 0.12f
            val ridgeRange = 1.28f - valleyFloor

            var anyVisible = false
            for (iy in 0 until SMUDGE_PATCH_SIZE) {
                val row = iy * SMUDGE_PATCH_SIZE
                val wy = cy + SMUDGE_PATCH_OFFSETS[iy] * radius
                val grainRowOffset = if (heightField != null) {
                    floor(wy * invGrain).toInt().mod(tileSize) * tileSize
                } else {
                    0
                }
                for (ix in 0 until SMUDGE_PATCH_SIZE) {
                    val i = row + ix
                    val a = carryA[i]
                    val w = SMUDGE_RADIAL_MASK[i]
                    if (a <= 0.5f || w <= 0f) {
                        stampPixels[i] = 0
                        continue
                    }
                    val grainMod = if (heightField != null) {
                        val wx = cx + SMUDGE_PATCH_OFFSETS[ix] * radius
                        val gtx = floor(wx * invGrain).toInt().mod(tileSize)
                        valleyFloor + heightField[grainRowOffset + gtx] * ridgeRange
                    } else {
                        1f
                    }
                    val outA = (a * w * depositStrength * grainMod + 0.5f).toInt().coerceIn(0, 255)
                    if (outA <= 0) {
                        stampPixels[i] = 0
                        continue
                    }
                    val invA = 255f / a
                    val outR = (carryR[i] * invA + 0.5f).toInt().coerceIn(0, 255)
                    val outG = (carryG[i] * invA + 0.5f).toInt().coerceIn(0, 255)
                    val outB = (carryB[i] * invA + 0.5f).toInt().coerceIn(0, 255)
                    stampPixels[i] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    anyVisible = true
                }
            }
            if (!anyVisible) return
            stampBitmap.setPixels(stampPixels, 0, SMUDGE_PATCH_SIZE, 0, 0, SMUDGE_PATCH_SIZE, SMUDGE_PATCH_SIZE)
            dstRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawBitmap(stampBitmap, srcRect, dstRect, stampPaint)
        }
    }

    private val drySmudgeKernelThreadLocal = ThreadLocal.withInitial { SmudgePatchKernel() }

    internal data class SmudgeCarryState(
        val color: Int?,
        val strength: Float
    )

    /**
     * Exponential carry-weight decay over drag distance for realistic smudge pigment exhaustion.
     */
    internal fun computeSmudgeDistanceDecay(distPx: Float, radiusPx: Float): Float {
        val safeDist = if (distPx.isFinite()) distPx.coerceAtLeast(0f) else 0f
        val safeRadius = if (radiusPx.isFinite()) radiusPx.coerceAtLeast(1f) else 12f
        val decayLength = safeRadius * 3.5f
        return exp(-safeDist / decayLength).coerceIn(0f, 1f)
    }

    internal fun advanceSmudgeCarryState(
        prevColor: Int?,
        prevStrength: Float,
        sampledColor: Int,
        distPx: Float,
        radiusPx: Float
    ): SmudgeCarryState {
        val decay = computeSmudgeDistanceDecay(distPx, radiusPx)
        val decayedStrength = (prevStrength.coerceIn(0f, 1f) * decay).coerceIn(0f, 1f)
        val sampledAlpha = Color.alpha(sampledColor)
        return if (sampledAlpha > 8) {
            val pickupRatio = (0.36f + (sampledAlpha / 255f) * 0.24f).coerceIn(0.20f, 0.60f)
            if (prevColor == null || decayedStrength < 0.02f) {
                SmudgeCarryState(
                    color = sampledColor,
                    strength = (sampledAlpha / 255f).coerceIn(0.18f, 1f)
                )
            } else {
                SmudgeCarryState(
                    color = blendArgb(prevColor, sampledColor, pickupRatio),
                    strength = max(decayedStrength, (sampledAlpha / 255f) * 0.85f).coerceIn(0f, 1f)
                )
            }
        } else {
            if (prevColor != null && decayedStrength >= 0.03f) {
                val transparentSameHue = Color.argb(
                    0,
                    Color.red(prevColor),
                    Color.green(prevColor),
                    Color.blue(prevColor)
                )
                SmudgeCarryState(
                    color = blendArgb(prevColor, transparentSameHue, (1f - decay) * 0.55f),
                    strength = decayedStrength
                )
            } else {
                SmudgeCarryState(color = null, strength = 0f)
            }
        }
    }

    /**
     * 3x3 Gaussian-weighted premultiplied-alpha neighborhood sampler over a Bitmap.
     */
    internal fun sampleNeighborhoodColor(
        bitmap: Bitmap,
        cx: Int,
        cy: Int,
        sampleRadiusPx: Int = 2
    ): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.TRANSPARENT
        val step = sampleRadiusPx.coerceAtLeast(1)
        var sumAlpha = 0L
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var totalWeight = 0L
        for (dy in -1..1) {
            val sy = (cy + dy * step).coerceIn(0, h - 1)
            for (dx in -1..1) {
                val sx = (cx + dx * step).coerceIn(0, w - 1)
                val weight = when {
                    dx == 0 && dy == 0 -> 4L
                    dx == 0 || dy == 0 -> 2L
                    else -> 1L
                }
                val pixel = bitmap.getPixel(sx, sy)
                val a = Color.alpha(pixel).toLong()
                sumAlpha += a * weight
                sumR += Color.red(pixel).toLong() * a * weight
                sumG += Color.green(pixel).toLong() * a * weight
                sumB += Color.blue(pixel).toLong() * a * weight
                totalWeight += weight
            }
        }
        val avgAlpha = (sumAlpha / totalWeight).toInt().coerceIn(0, 255)
        if (sumAlpha <= 0L || avgAlpha == 0) return Color.TRANSPARENT
        val avgR = (sumR / sumAlpha).toInt().coerceIn(0, 255)
        val avgG = (sumG / sumAlpha).toInt().coerceIn(0, 255)
        val avgB = (sumB / sumAlpha).toInt().coerceIn(0, 255)
        return Color.argb(avgAlpha, avgR, avgG, avgB)
    }

    /**
     * 3x3 Gaussian-weighted premultiplied-alpha neighborhood sampler over a pre-snapshotted pixel region.
     */
    internal fun sampleNeighborhoodColorFromPixels(
        pixels: IntArray,
        subW: Int,
        subH: Int,
        offsetX: Int,
        offsetY: Int,
        cx: Int,
        cy: Int,
        sampleRadiusPx: Int = 2
    ): Int {
        if (subW <= 0 || subH <= 0 || pixels.size < subW * subH) return Color.TRANSPARENT
        val step = sampleRadiusPx.coerceAtLeast(1)
        var sumAlpha = 0L
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var totalWeight = 0L
        for (dy in -1..1) {
            val ly = (cy + dy * step - offsetY).coerceIn(0, subH - 1)
            val rowOffset = ly * subW
            for (dx in -1..1) {
                val lx = (cx + dx * step - offsetX).coerceIn(0, subW - 1)
                val weight = when {
                    dx == 0 && dy == 0 -> 4L
                    dx == 0 || dy == 0 -> 2L
                    else -> 1L
                }
                val pixel = pixels[rowOffset + lx]
                val a = Color.alpha(pixel).toLong()
                sumAlpha += a * weight
                sumR += Color.red(pixel).toLong() * a * weight
                sumG += Color.green(pixel).toLong() * a * weight
                sumB += Color.blue(pixel).toLong() * a * weight
                totalWeight += weight
            }
        }
        val avgAlpha = (sumAlpha / totalWeight).toInt().coerceIn(0, 255)
        if (sumAlpha <= 0L || avgAlpha == 0) return Color.TRANSPARENT
        val avgR = (sumR / sumAlpha).toInt().coerceIn(0, 255)
        val avgG = (sumG / sumAlpha).toInt().coerceIn(0, 255)
        val avgB = (sumB / sumAlpha).toInt().coerceIn(0, 255)
        return Color.argb(avgAlpha, avgR, avgG, avgB)
    }

    private const val CHISEL_ANGLE_RAD = -35.0 * PI / 180.0
    internal const val DEFAULT_CHISEL_ANGLE_RAD = CHISEL_ANGLE_RAD.toFloat()
    private const val MARKER_MAX_STEP_ANGLE_RAD = (18.0 * PI / 180.0).toFloat()
    private val CHISEL_UX = cos(CHISEL_ANGLE_RAD).toFloat()
    private val CHISEL_UY = sin(CHISEL_ANGLE_RAD).toFloat()
    private val CHISEL_VX = -CHISEL_UY
    private val CHISEL_VY = CHISEL_UX

    /**
     * Resolves the marker chisel-tip angle (radians in `[-PI, PI]`) for the current stroke sample:
     * - When [orientationRad] carries a valid non-zero stylus orientation, smoothly follows stylus
     *   rotation across the `±PI` boundary.
     * - For finger or zero-orientation input, anchors at `-35°` ([DEFAULT_CHISEL_ANGLE_RAD]) and
     *   gently modulates with the stroke tangent (`sin(2 * delta)`, smooth and `PI`-periodic so sharp
     *   reversals never flip or jitter).
     * - Low-pass filters from [prevAngleRad] along the shortest arc and clamps per-step angular
     *   velocity to [MARKER_MAX_STEP_ANGLE_RAD] to prevent corner folding artifacts.
     */
    internal fun resolveMarkerChiselAngleRad(
        orientationRad: Float,
        dx: Float,
        dy: Float,
        prevAngleRad: Float? = null
    ): Float {
        val hasStylusOrientation = orientationRad.isFinite() && abs(orientationRad) > 1e-3f
        val safeDx = if (dx.isFinite()) dx else 0f
        val safeDy = if (dy.isFinite()) dy else 0f
        val dist = hypot(safeDx, safeDy)

        val targetAngle = if (hasStylusOrientation) {
            wrapAngleRad(sanitizeOrientation(orientationRad) - (PI / 2.0).toFloat())
        } else if (dist >= 0.01f) {
            val tangentRad = atan2(safeDy, safeDx)
            val tangentMod = 0.30f * sin(2f * (tangentRad - DEFAULT_CHISEL_ANGLE_RAD))
            wrapAngleRad(DEFAULT_CHISEL_ANGLE_RAD + tangentMod)
        } else {
            prevAngleRad?.takeIf { it.isFinite() }?.let { wrapAngleRad(it) } ?: DEFAULT_CHISEL_ANGLE_RAD
        }

        if (prevAngleRad == null || !prevAngleRad.isFinite()) {
            return wrapAngleRad(targetAngle)
        }
        val prev = wrapAngleRad(prevAngleRad)
        val shortestDelta = wrapAngleRad(targetAngle - prev)
        val blend = if (hasStylusOrientation) 0.42f else 0.28f
        val stepDelta = (shortestDelta * blend).coerceIn(-MARKER_MAX_STEP_ANGLE_RAD, MARKER_MAX_STEP_ANGLE_RAD)
        return wrapAngleRad(prev + stepDelta)
    }

    private fun appendChiselQuad(
        path: Path,
        cx: Float,
        cy: Float,
        hw: Float,
        hh: Float,
        ux: Float = CHISEL_UX,
        uy: Float = CHISEL_UY,
        vx: Float = CHISEL_VX,
        vy: Float = CHISEL_VY
    ) {
        val uwx = ux * hw
        val uwy = uy * hw
        val vhx = vx * hh
        val vhy = vy * hh
        path.moveTo(cx - uwx - vhx, cy - uwy - vhy)
        path.lineTo(cx + uwx - vhx, cy + uwy - vhy)
        path.lineTo(cx + uwx + vhx, cy + uwy + vhy)
        path.lineTo(cx - uwx + vhx, cy - uwy + vhy)
        path.close()
    }

    private fun appendSweptChiselHull(
        path: Path,
        x0: Float,
        y0: Float,
        hw0: Float,
        hh0: Float,
        x1: Float,
        y1: Float,
        hw1: Float,
        hh1: Float,
        u0x: Float = CHISEL_UX,
        u0y: Float = CHISEL_UY,
        v0x: Float = CHISEL_VX,
        v0y: Float = CHISEL_VY,
        u1x: Float = u0x,
        u1y: Float = u0y,
        v1x: Float = v0x,
        v1y: Float = v0y
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = hypot(dx, dy)
        if (!dist.isFinite() || dist < 0.01f) {
            appendChiselQuad(path, x0, y0, max(hw0, hw1), max(hh0, hh1), u1x, u1y, v1x, v1y)
            return
        }
        val r0ux = u0x * hw0
        val r0uy = u0y * hw0
        val r0vx = v0x * hh0
        val r0vy = v0y * hh0
        val r1ux = u1x * hw1
        val r1uy = u1y * hw1
        val r1vx = v1x * hh1
        val r1vy = v1y * hh1

        val r0BLx = x0 - r0ux - r0vx; val r0BLy = y0 - r0uy - r0vy
        val r0BRx = x0 + r0ux - r0vx; val r0BRy = y0 + r0uy - r0vy
        val r0TRx = x0 + r0ux + r0vx; val r0TRy = y0 + r0uy + r0vy
        val r0TLx = x0 - r0ux + r0vx; val r0TLy = y0 - r0uy + r0vy

        val r1BLx = x1 - r1ux - r1vx; val r1BLy = y1 - r1uy - r1vy
        val r1BRx = x1 + r1ux - r1vx; val r1BRy = y1 + r1uy - r1vy
        val r1TRx = x1 + r1ux + r1vx; val r1TRy = y1 + r1uy + r1vy
        val r1TLx = x1 - r1ux + r1vx; val r1TLy = y1 - r1uy + r1vy

        val sameOrientation = abs(u0x * u1y - u0y * u1x) < 1e-4f && (u0x * u1x + u0y * u1y) > 0f
        if (sameOrientation) {
            val su = dx * u0x + dy * u0y
            val sv = dx * v0x + dy * v0y

            if (su >= 0f && sv >= 0f) {
                path.moveTo(r0BLx, r0BLy)
                path.lineTo(r0BRx, r0BRy)
                path.lineTo(r1BRx, r1BRy)
                path.lineTo(r1TRx, r1TRy)
                path.lineTo(r1TLx, r1TLy)
                path.lineTo(r0TLx, r0TLy)
            } else if (su < 0f && sv >= 0f) {
                path.moveTo(r0BRx, r0BRy)
                path.lineTo(r0TRx, r0TRy)
                path.lineTo(r1TRx, r1TRy)
                path.lineTo(r1TLx, r1TLy)
                path.lineTo(r1BLx, r1BLy)
                path.lineTo(r0BLx, r0BLy)
            } else if (su < 0f && sv < 0f) {
                path.moveTo(r0TRx, r0TRy)
                path.lineTo(r0TLx, r0TLy)
                path.lineTo(r1TLx, r1TLy)
                path.lineTo(r1BLx, r1BLy)
                path.lineTo(r1BRx, r1BRy)
                path.lineTo(r0BRx, r0BRy)
            } else {
                path.moveTo(r0TLx, r0TLy)
                path.lineTo(r0BLx, r0BLy)
                path.lineTo(r1BLx, r1BLy)
                path.lineTo(r1BRx, r1BRy)
                path.lineTo(r1TRx, r1TRy)
                path.lineTo(r0TRx, r0TRy)
            }
            path.close()
            return
        }

        // Dynamic endpoint orientation: compute exact 2D convex hull of the 8 endpoint corners
        // via Jarvis march so rotating chisel segments stay convex with zero self-intersection.
        val xs = floatArrayOf(r0BLx, r0BRx, r0TRx, r0TLx, r1BLx, r1BRx, r1TRx, r1TLx)
        val ys = floatArrayOf(r0BLy, r0BRy, r0TRy, r0TLy, r1BLy, r1BRy, r1TRy, r1TLy)
        val epsSq = 1e-6f
        var startIdx = 0
        for (i in 1 until 8) {
            if (xs[i] < xs[startIdx] || (xs[i] == xs[startIdx] && ys[i] < ys[startIdx])) {
                startIdx = i
            }
        }
        val hull = IntArray(8)
        var hullCount = 0
        var current = startIdx
        do {
            hull[hullCount++] = current
            val cx = xs[current]
            val cy = ys[current]
            var next = -1
            for (i in 0 until 8) {
                val ix = xs[i] - cx
                val iy = ys[i] - cy
                val dCand = ix * ix + iy * iy
                if (dCand <= epsSq) continue
                if (next == -1) {
                    next = i
                    continue
                }
                val nx = xs[next] - cx
                val ny = ys[next] - cy
                val cross = nx * iy - ny * ix
                if (cross < -1e-4f) {
                    next = i
                } else if (abs(cross) <= 1e-4f) {
                    val dNext = nx * nx + ny * ny
                    if (dCand > dNext) {
                        next = i
                    }
                }
            }
            if (next == -1) break
            current = next
        } while (
            current != startIdx &&
            hullCount < 8 &&
            ((xs[current] - xs[startIdx]) * (xs[current] - xs[startIdx]) +
                (ys[current] - ys[startIdx]) * (ys[current] - ys[startIdx])) > epsSq
        )

        if (hullCount < 3) {
            appendChiselQuad(path, x0, y0, max(hw0, hw1), max(hh0, hh1), u1x, u1y, v1x, v1y)
            return
        }
        path.moveTo(xs[hull[0]], ys[hull[0]])
        for (i in 1 until hullCount) {
            path.lineTo(xs[hull[i]], ys[hull[i]])
        }
        path.close()
    }

    private fun appendMarkerDotToPaths(
        bodyPath: Path,
        corePath: Path,
        cx: Float,
        cy: Float,
        nibW: Float,
        nibH: Float,
        pressure: Float,
        ux: Float = CHISEL_UX,
        uy: Float = CHISEL_UY,
        vx: Float = CHISEL_VX,
        vy: Float = CHISEL_VY
    ) {
        val pMod = 0.88f + sanitizePressure(pressure) * 0.24f
        appendChiselQuad(bodyPath, cx, cy, nibW * pMod * 0.5f, nibH * pMod * 0.5f, ux, uy, vx, vy)
        appendChiselQuad(corePath, cx, cy, nibW * pMod * 0.40f, nibH * pMod * 0.24f, ux, uy, vx, vy)
    }

    private fun appendMarkerSegmentToPaths(
        bodyPath: Path,
        corePath: Path,
        x0: Float,
        y0: Float,
        p0Pressure: Float,
        x1: Float,
        y1: Float,
        p1Pressure: Float,
        nibW: Float,
        nibH: Float,
        u0x: Float = CHISEL_UX,
        u0y: Float = CHISEL_UY,
        v0x: Float = CHISEL_VX,
        v0y: Float = CHISEL_VY,
        u1x: Float = u0x,
        u1y: Float = u0y,
        v1x: Float = v0x,
        v1y: Float = v0y
    ) {
        val p0Mod = 0.88f + sanitizePressure(p0Pressure) * 0.24f
        val p1Mod = 0.88f + sanitizePressure(p1Pressure) * 0.24f
        appendSweptChiselHull(
            bodyPath,
            x0, y0, nibW * p0Mod * 0.5f, nibH * p0Mod * 0.5f,
            x1, y1, nibW * p1Mod * 0.5f, nibH * p1Mod * 0.5f,
            u0x, u0y, v0x, v0y,
            u1x, u1y, v1x, v1y
        )
        appendSweptChiselHull(
            corePath,
            x0, y0, nibW * p0Mod * 0.40f, nibH * p0Mod * 0.24f,
            x1, y1, nibW * p1Mod * 0.40f, nibH * p1Mod * 0.24f,
            u0x, u0y, v0x, v0y,
            u1x, u1y, v1x, v1y
        )
    }

    private fun appendVariableWidthCapsule(
        path: Path,
        x0: Float,
        y0: Float,
        r0: Float,
        x1: Float,
        y1: Float,
        r1: Float,
        includeStartCap: Boolean
    ) {
        val safeR0 = if (r0.isFinite()) r0.coerceAtLeast(0.5f) else 1f
        val safeR1 = if (r1.isFinite()) r1.coerceAtLeast(0.5f) else 1f
        if (includeStartCap) {
            path.addCircle(x0, y0, safeR0, Path.Direction.CW)
        }
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = hypot(dx, dy)
        if (!dist.isFinite() || dist < 0.01f) {
            if (!includeStartCap && safeR1 > safeR0) {
                path.addCircle(x1, y1, safeR1, Path.Direction.CW)
            }
            return
        }
        path.addCircle(x1, y1, safeR1, Path.Direction.CW)
        if (dist > abs(safeR1 - safeR0)) {
            val ux = dx / dist
            val uy = dy / dist
            val nx = -uy
            val ny = ux
            val cosAlpha = ((safeR0 - safeR1) / dist).coerceIn(-0.999f, 0.999f)
            val sinAlpha = sqrt((1f - cosAlpha * cosAlpha).coerceAtLeast(0f))
            val lx = ux * cosAlpha + nx * sinAlpha
            val ly = uy * cosAlpha + ny * sinAlpha
            val rx = ux * cosAlpha - nx * sinAlpha
            val ry = uy * cosAlpha - ny * sinAlpha
            // Clockwise winding in Android screen coordinates (+X right, +Y down)
            path.moveTo(x0 + rx * safeR0, y0 + ry * safeR0)
            path.lineTo(x1 + rx * safeR1, y1 + ry * safeR1)
            path.lineTo(x1 + lx * safeR1, y1 + ly * safeR1)
            path.lineTo(x0 + lx * safeR0, y0 + ly * safeR0)
            path.close()
        }
    }

    private fun drawWatercolorSoftFallbackPass(
        canvas: Canvas,
        path: Path,
        paint: Paint,
        featherWidthPx: Float,
        fillAlphaRatio: Float,
        strokeLayers: Int
    ) {
        val origStyle = paint.style
        val origAlpha = paint.alpha
        val origStrokeWidth = paint.strokeWidth
        val origMaskFilter = paint.maskFilter
        paint.maskFilter = null

        paint.style = Paint.Style.FILL
        paint.alpha = (origAlpha * fillAlphaRatio).toInt().coerceIn(0, 255)
        canvas.drawPath(path, paint)

        paint.style = Paint.Style.STROKE
        withClipOutPaths(canvas, path) {
            for (layer in 1..strokeLayers) {
                val fraction = layer.toFloat() / strokeLayers.toFloat()
                paint.strokeWidth = max(1.2f, featherWidthPx * fraction)
                val alphaScale = (0.36f / layer.toFloat())
                paint.alpha = (origAlpha * alphaScale).toInt().coerceIn(0, 255)
                canvas.drawPath(path, paint)
            }
        }

        paint.style = origStyle
        paint.alpha = origAlpha
        paint.strokeWidth = origStrokeWidth
        paint.maskFilter = origMaskFilter
    }

    internal fun drawWatercolorLayeredPaths(
        canvas: Canvas,
        haloPath: Path,
        edgePath: Path,
        corePath: Path,
        grainPath: Path,
        bounds: RectF?,
        washAlpha: Int?,
        blurBaseWidthPx: Float,
        haloPaint: Paint,
        edgePaint: Paint,
        corePaint: Paint,
        grainPaint: Paint,
        haloBlur: BlurMaskFilter?,
        edgeBlur: BlurMaskFilter?,
        coreBlur: BlurMaskFilter?,
        includeGrainPass: Boolean = true,
        paperBaseColorArgb: Int? = null,
        compositeLayerPaint: Paint? = null,
        haloClipOutPath: Path? = null,
        edgeClipOutPath: Path? = null,
        coreClipOutPath: Path? = null,
        grainClipOutPath: Path? = null,
        allowBlurOverride: Boolean? = null
    ) {
        val allowBlur = allowBlurOverride ?: isBlurMaskFilterSupported(canvas)
        val saveCount = if (washAlpha != null && bounds != null) {
            val layerPaint = configureWatercolorCompositePaint(
                paint = compositeLayerPaint ?: Paint(),
                alpha = washAlpha,
                paperBaseColorArgb = paperBaseColorArgb
            )
            canvas.saveLayer(bounds, layerPaint)
        } else {
            -1
        }
        try {
            if (allowBlur) {
                haloPaint.maskFilter = haloBlur
                corePaint.maskFilter = coreBlur
                edgePaint.maskFilter = edgeBlur
                withClipOutPaths(canvas, haloClipOutPath) {
                    canvas.drawPath(haloPath, haloPaint)
                }
                withClipOutPaths(canvas, coreClipOutPath) {
                    canvas.drawPath(corePath, corePaint)
                }
                if (!edgePath.isEmpty) {
                    withClipOutPaths(canvas, corePath, edgeClipOutPath) {
                        canvas.drawPath(edgePath, edgePaint)
                    }
                }
            } else {
                withClipOutPaths(canvas, haloClipOutPath) {
                    drawWatercolorSoftFallbackPass(
                        canvas,
                        haloPath,
                        haloPaint,
                        featherWidthPx = max(2.4f, blurBaseWidthPx * 0.44f),
                        fillAlphaRatio = 0.56f,
                        strokeLayers = 3
                    )
                }
                withClipOutPaths(canvas, coreClipOutPath) {
                    drawWatercolorSoftFallbackPass(
                        canvas,
                        corePath,
                        corePaint,
                        featherWidthPx = max(1.8f, blurBaseWidthPx * 0.22f),
                        fillAlphaRatio = 0.78f,
                        strokeLayers = 2
                    )
                }
                if (!edgePath.isEmpty) {
                    withClipOutPaths(canvas, corePath, edgeClipOutPath) {
                        drawWatercolorSoftFallbackPass(
                            canvas,
                            edgePath,
                            edgePaint,
                            featherWidthPx = max(1.4f, blurBaseWidthPx * 0.12f),
                            fillAlphaRatio = 0.84f,
                            strokeLayers = 2
                        )
                    }
                }
            }
            if (includeGrainPass) {
                withClipOutPaths(canvas, grainClipOutPath) {
                    canvas.drawPath(grainPath, grainPaint)
                }
            }
        } finally {
            if (saveCount >= 0) {
                canvas.restoreToCount(saveCount)
            }
        }
    }

    /**
     * Renders the 4-channel velocity-bucketed watercolor stroke (5 cumulative concentration buckets
     * with unified stroke-wide capillary edge clip-out) followed by controlled wet-on-wet buildup
     * passes (`pass >= 1`) clipped strictly to earlier passes' core silhouettes so overlapping
     * back-and-forth painting deepens naturally with zero internal dark capillary rings.
     */
    internal fun drawWatercolorBucketedPasses(
        canvas: Canvas,
        cumHaloPaths: Array<Path>,
        cumEdgePaths: Array<Path>,
        cumCorePaths: Array<Path>,
        cumGrainPaths: Array<Path>,
        cumSegmentCounts: IntArray,
        passCorePaths: Array<Path>?,
        passSegmentCounts: IntArray?,
        passConcentrationSums: FloatArray?,
        earlierCoreScratchPath: Path?,
        bounds: RectF?,
        outerWashAlpha: Int?,
        blurBaseWidthPx: Float,
        haloPaint: Paint,
        edgePaint: Paint,
        corePaint: Paint,
        grainPaint: Paint,
        haloBlur: BlurMaskFilter?,
        edgeBlur: BlurMaskFilter?,
        coreBlur: BlurMaskFilter?,
        includeGrainPass: Boolean = true,
        paperBaseColorArgb: Int? = null,
        compositeLayerPaint: Paint? = null,
        allowBlurOverride: Boolean? = null
    ) {
        if (cumSegmentCounts.isEmpty() || cumSegmentCounts[0] <= 0) return
        val allowBlur = allowBlurOverride ?: isBlurMaskFilterSupported(canvas)
        val saveCount = if (outerWashAlpha != null && bounds != null) {
            val layerPaint = configureWatercolorCompositePaint(
                paint = compositeLayerPaint ?: Paint(),
                alpha = outerWashAlpha,
                paperBaseColorArgb = paperBaseColorArgb
            )
            canvas.saveLayer(bounds, layerPaint)
        } else {
            -1
        }

        val origHaloAlpha = haloPaint.alpha
        val origEdgeAlpha = edgePaint.alpha
        val origCoreAlpha = corePaint.alpha
        val origGrainAlpha = grainPaint.alpha
        val fullCoreClipOut = cumCorePaths[0]

        try {
            // Helper to iterate only non-empty, non-redundant cumulative bucket levels
            fun forEachActiveBucketLevel(drawLevel: (bucket: Int, prevBucket: Int) -> Unit) {
                var prevDrawn = -1
                for (k in 0 until WC_CONCENTRATION_BUCKET_COUNT) {
                    val count = cumSegmentCounts[k]
                    if (count <= 0) break
                    val nextCount = if (k + 1 < WC_CONCENTRATION_BUCKET_COUNT) cumSegmentCounts[k + 1] else 0
                    if (count == nextCount) continue
                    drawLevel(k, prevDrawn)
                    prevDrawn = k
                }
            }

            if (allowBlur) {
                haloPaint.maskFilter = haloBlur
                corePaint.maskFilter = coreBlur
                edgePaint.maskFilter = edgeBlur

                // Pass 1: Soft capillary halo across active cumulative buckets
                forEachActiveBucketLevel { bucket, prevBucket ->
                    val alpha = computeWatercolorChannelDeltaAlpha(WC_HALO_ALPHA, bucket, prevBucket)
                    if (alpha > 0) {
                        haloPaint.alpha = alpha
                        canvas.drawPath(cumHaloPaths[bucket], haloPaint)
                    }
                }

                // Pass 2: Translucent pigment core across active cumulative buckets
                forEachActiveBucketLevel { bucket, prevBucket ->
                    val alpha = computeWatercolorChannelDeltaAlpha(WC_CORE_ALPHA, bucket, prevBucket)
                    if (alpha > 0) {
                        corePaint.alpha = alpha
                        canvas.drawPath(cumCorePaths[bucket], corePaint)
                    }
                }

                // Pass 3: Hollow capillary edge pooling clipped by the WHOLE stroke's core (zero inner rings)
                if (!cumEdgePaths[0].isEmpty) {
                    withClipOutPaths(canvas, fullCoreClipOut) {
                        forEachActiveBucketLevel { bucket, prevBucket ->
                            val alpha = computeWatercolorChannelDeltaAlpha(WC_EDGE_ALPHA, bucket, prevBucket)
                            if (alpha > 0 && !cumEdgePaths[bucket].isEmpty) {
                                edgePaint.alpha = alpha
                                canvas.drawPath(cumEdgePaths[bucket], edgePaint)
                            }
                        }
                    }
                }
            } else {
                // API 24-27 hardware-accelerated fallback without BlurMaskFilter
                forEachActiveBucketLevel { bucket, prevBucket ->
                    val alpha = computeWatercolorChannelDeltaAlpha(WC_HALO_ALPHA, bucket, prevBucket)
                    if (alpha > 0) {
                        haloPaint.alpha = alpha
                        drawWatercolorSoftFallbackPass(
                            canvas,
                            cumHaloPaths[bucket],
                            haloPaint,
                            featherWidthPx = max(2.4f, blurBaseWidthPx * 0.44f),
                            fillAlphaRatio = 0.56f,
                            strokeLayers = 3
                        )
                    }
                }
                forEachActiveBucketLevel { bucket, prevBucket ->
                    val alpha = computeWatercolorChannelDeltaAlpha(WC_CORE_ALPHA, bucket, prevBucket)
                    if (alpha > 0) {
                        corePaint.alpha = alpha
                        drawWatercolorSoftFallbackPass(
                            canvas,
                            cumCorePaths[bucket],
                            corePaint,
                            featherWidthPx = max(1.8f, blurBaseWidthPx * 0.22f),
                            fillAlphaRatio = 0.78f,
                            strokeLayers = 2
                        )
                    }
                }
                if (!cumEdgePaths[0].isEmpty) {
                    withClipOutPaths(canvas, fullCoreClipOut) {
                        forEachActiveBucketLevel { bucket, prevBucket ->
                            val alpha = computeWatercolorChannelDeltaAlpha(WC_EDGE_ALPHA, bucket, prevBucket)
                            if (alpha > 0 && !cumEdgePaths[bucket].isEmpty) {
                                edgePaint.alpha = alpha
                                drawWatercolorSoftFallbackPass(
                                    canvas,
                                    cumEdgePaths[bucket],
                                    edgePaint,
                                    featherWidthPx = max(1.4f, blurBaseWidthPx * 0.12f),
                                    fillAlphaRatio = 0.84f,
                                    strokeLayers = 2
                                )
                            }
                        }
                    }
                }
            }

            // Controlled wet-on-wet buildup passes for single-stroke back-and-forth / self-overlap
            if (passCorePaths != null && passSegmentCounts != null && passConcentrationSums != null) {
                var hasAnyBuildup = false
                for (p in 1 until min(WC_MAX_WET_PASSES, passSegmentCounts.size)) {
                    if (passSegmentCounts[p] > 0 && !passCorePaths[p].isEmpty) {
                        hasAnyBuildup = true
                        break
                    }
                }
                if (hasAnyBuildup && passSegmentCounts[0] > 0 && !passCorePaths[0].isEmpty) {
                    val earlierCore = earlierCoreScratchPath ?: Path()
                    earlierCore.reset()
                    earlierCore.addPath(passCorePaths[0])

                    for (p in 1 until min(WC_MAX_WET_PASSES, passSegmentCounts.size)) {
                        val segCount = passSegmentCounts[p]
                        if (segCount > 0 && !passCorePaths[p].isEmpty) {
                            val avgConc = passConcentrationSums[p] / segCount.toFloat()
                            val buildupAlpha = computeWatercolorBuildupAlpha(p, avgConc)
                            if (buildupAlpha > 0) {
                                val clipSave = canvas.save()
                                try {
                                    canvas.clipPath(earlierCore)
                                    corePaint.alpha = buildupAlpha
                                    if (allowBlur) {
                                        corePaint.maskFilter = coreBlur
                                        canvas.drawPath(passCorePaths[p], corePaint)
                                    } else {
                                        drawWatercolorSoftFallbackPass(
                                            canvas,
                                            passCorePaths[p],
                                            corePaint,
                                            featherWidthPx = max(1.8f, blurBaseWidthPx * 0.22f),
                                            fillAlphaRatio = 0.78f,
                                            strokeLayers = 2
                                        )
                                    }
                                } finally {
                                    canvas.restoreToCount(clipSave)
                                }
                            }
                            earlierCore.addPath(passCorePaths[p])
                        }
                    }
                }
            }

            // Pass 4: Cold-press cotton paper valley granulation across active cumulative buckets
            if (includeGrainPass) {
                forEachActiveBucketLevel { bucket, prevBucket ->
                    val alpha = computeWatercolorChannelDeltaAlpha(WC_GRAIN_ALPHA, bucket, prevBucket)
                    if (alpha > 0 && !cumGrainPaths[bucket].isEmpty) {
                        grainPaint.alpha = alpha
                        canvas.drawPath(cumGrainPaths[bucket], grainPaint)
                    }
                }
            }
        } finally {
            haloPaint.alpha = origHaloAlpha
            edgePaint.alpha = origEdgeAlpha
            corePaint.alpha = origCoreAlpha
            grainPaint.alpha = origGrainAlpha
            if (saveCount >= 0) {
                canvas.restoreToCount(saveCount)
            }
        }
    }

    private fun drawMarkerPathsUnified(
        canvas: Canvas,
        bodyPath: Path,
        corePath: Path,
        bounds: RectF,
        layerAlpha: Int,
        bodyPaint: Paint,
        corePaint: Paint,
        paperBaseColorArgb: Int? = null,
        compositeLayerPaint: Paint? = null
    ) {
        val layerPaint = configureMarkerCompositePaint(
            compositeLayerPaint ?: Paint(Paint.ANTI_ALIAS_FLAG),
            layerAlpha,
            paperBaseColorArgb
        )
        val saveCount = canvas.saveLayer(bounds, layerPaint)
        try {
            canvas.drawPath(bodyPath, bodyPaint)
            canvas.drawPath(corePath, corePaint)
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    fun renderStroke(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        sourceInkBitmap: Bitmap? = null,
        paperGrainEnabled: Boolean = true,
        paperBaseColorArgb: Int? = null,
        isLiveStroke: Boolean = false,
        mutateSourceInkInPlace: Boolean = true
    ) {
        val pts = stroke.points
        if (pts.isEmpty() || !width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        val scale = ColdPressPaperGrain.computeCanvasScale(width)
        val tool = BrushTool.entries.firstOrNull { it.name == stroke.tool } ?: BrushTool.FOUNTAIN_PEN

        when (tool) {
            BrushTool.FOUNTAIN_PEN -> drawFountainPen(canvas, stroke, width, height, scale, isLiveStroke = isLiveStroke)
            BrushTool.PENCIL -> drawPencil(canvas, stroke, width, height, scale, paperGrainEnabled)
            BrushTool.MARKER -> drawMarker(canvas, stroke, width, height, scale, paperBaseColorArgb)
            BrushTool.WATERCOLOR -> drawWatercolor(canvas, stroke, width, height, scale, paperGrainEnabled, paperBaseColorArgb)
            BrushTool.FILL -> drawFillSilhouette(canvas, stroke, width, height)
            BrushTool.ERASER -> drawEraser(canvas, stroke, width, height, scale)
            BrushTool.SMUDGE -> drawSmudge(
                canvas = canvas,
                stroke = stroke,
                width = width,
                height = height,
                scale = scale,
                sourceInkBitmap = sourceInkBitmap,
                paperGrainEnabled = paperGrainEnabled,
                mutateSourceInkInPlace = mutateSourceInkInPlace
            )
            BrushTool.ROLLER -> drawRoller(canvas, stroke, width, height, scale)
            BrushTool.SPOTLIGHT -> Unit
            BrushTool.CUT_LASSO -> Unit
        }
    }

    private fun drawRoller(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val pattern = RollerPattern.fromIdOrDefault(stroke.patternId)
        val colorInt = stroke.colorArgb.toInt()
        val avgPressure = pts.map { sanitizePressure(it.pressure) }.average().toFloat().coerceIn(0.15f, 1f)
        val widthPx = computeRollerWidthPx(stroke.baseSize, scale, avgPressure)
        val shader = createRollerPatternShader(pattern, colorInt, scale)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.shader = shader
            alpha = (stroke.opacity.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
            style = Paint.Style.STROKE
            strokeWidth = widthPx
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        if (pts.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(
                sanitizeCoord(pts[0].x) * width,
                sanitizeCoord(pts[0].y) * height,
                widthPx * 0.5f,
                paint
            )
            return
        }
        val path = buildSmoothPath(pts, width, height)
        canvas.drawPath(path, paint)
    }

    private fun drawFountainPenSingleDot(
        canvas: Canvas,
        p: StrokePoint,
        width: Float,
        height: Float,
        baseRadius: Float,
        paint: Paint
    ) {
        val px = sanitizeCoord(p.x) * width
        val py = sanitizeCoord(p.y) * height
        val r = baseRadius * (0.58f + sanitizePressure(p.pressure).pow(0.85f) * 0.78f)
        canvas.drawCircle(px, py, r, paint)
    }

    private fun drawFountainPenMultiPoint(
        canvas: Canvas,
        pts: List<StrokePoint>,
        width: Float,
        height: Float,
        scale: Float,
        baseRadius: Float,
        isSmartShape: Boolean,
        paint: Paint,
        isLiveStroke: Boolean = false
    ): Pair<Float, Float> {
        var totalDist = 0f
        for (i in 0 until pts.size - 1) {
            val x0 = sanitizeCoord(pts[i].x) * width
            val y0 = sanitizeCoord(pts[i].y) * height
            val x1 = sanitizeCoord(pts[i + 1].x) * width
            val y1 = sanitizeCoord(pts[i + 1].y) * height
            totalDist += hypot(x1 - x0, y1 - y0)
        }

        var prevWidth = baseRadius * 0.40f
        var cumulativeDist = 0f
        val useBezier = !isSmartShape && pts.size >= 3
        var prevMidRadius = prevWidth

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

            // Distance-based calligraphic entry/exit taper unified 1:1 between live wet-ink and dry-ink;
            // live un-lifted strokes skip exit taper so the active nib never tapers prematurely.
            val entryTaper = computeFountainPenEntryTaper(cumulativeDist, baseRadius, isSmartShape)
            val exitTaper = if (isLiveStroke) {
                1f
            } else {
                val remainingDist = (totalDist - (cumulativeDist + dist)).coerceAtLeast(0f)
                computeFountainPenExitTaper(remainingDist, totalDist, baseRadius, isSmartShape)
            }
            val taper = min(entryTaper, exitTaper)

            val targetRadius = computeFountainPenTargetRadius(baseRadius, speed, p1.pressure, taper)
            val r0 = prevWidth
            val r1 = prevWidth * 0.52f + targetRadius * 0.48f
            prevWidth = r1

            if (!useBezier) {
                val steps = computeFountainPenSteps(dist, r0, r1)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val cx = x0 + (x1 - x0) * t
                    val cy = y0 + (y1 - y0) * t
                    val cr = r0 + (r1 - r0) * t
                    canvas.drawCircle(cx, cy, cr, paint)
                }
            } else {
                val rMid = (r0 + r1) * 0.5f
                if (i == 0) {
                    // Head half-segment: pts[0] -> mid(pts[0], pts[1])
                    val m0x = (x0 + x1) * 0.5f
                    val m0y = (y0 + y1) * 0.5f
                    val headDist = dist * 0.5f
                    val headSteps = computeFountainPenSteps(headDist, r0, rMid)
                    subdivideQuadraticBezier(
                        x0 = x0, y0 = y0,
                        cx = (x0 + m0x) * 0.5f, cy = (y0 + m0y) * 0.5f,
                        x1 = m0x, y1 = m0y,
                        r0 = r0, r1 = rMid,
                        steps = headSteps
                    ) { bx, by, br, _ ->
                        canvas.drawCircle(bx, by, br, paint)
                    }
                    prevMidRadius = rMid
                } else {
                    // Interior midpoint quadratic Bézier: mid(pts[i-1], pts[i]) -> ctrl=pts[i] -> mid(pts[i], pts[i+1])
                    val pPrev = pts[i - 1]
                    val prevX = sanitizeCoord(pPrev.x) * width
                    val prevY = sanitizeCoord(pPrev.y) * height
                    val m0x = (prevX + x0) * 0.5f
                    val m0y = (prevY + y0) * 0.5f
                    val m1x = (x0 + x1) * 0.5f
                    val m1y = (y0 + y1) * 0.5f
                    val arcLen = computeQuadraticBezierControlLength(m0x, m0y, x0, y0, m1x, m1y)
                    val quadSteps = computeFountainPenSteps(arcLen, prevMidRadius, rMid)
                    subdivideMidpointQuadraticBezier(
                        prevX = prevX, prevY = prevY,
                        currX = x0, currY = y0,
                        nextX = x1, nextY = y1,
                        r0 = prevMidRadius, r1 = rMid,
                        steps = quadSteps
                    ) { bx, by, br, _ ->
                        canvas.drawCircle(bx, by, br, paint)
                    }
                    prevMidRadius = rMid
                }

                if (i == pts.size - 2) {
                    // Tail half-segment: mid(pts[n-2], pts[n-1]) -> pts[n-1]
                    val mLastX = (x0 + x1) * 0.5f
                    val mLastY = (y0 + y1) * 0.5f
                    val tailDist = dist * 0.5f
                    val tailSteps = computeFountainPenSteps(tailDist, prevMidRadius, r1)
                    subdivideQuadraticBezier(
                        x0 = mLastX, y0 = mLastY,
                        cx = (mLastX + x1) * 0.5f, cy = (mLastY + y1) * 0.5f,
                        x1 = x1, y1 = y1,
                        r0 = prevMidRadius, r1 = r1,
                        steps = tailSteps
                    ) { bx, by, br, _ ->
                        canvas.drawCircle(bx, by, br, paint)
                    }
                }
            }
            cumulativeDist += dist
        }
        return prevWidth to cumulativeDist
    }

    private fun drawFountainPen(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float,
        isLiveStroke: Boolean = false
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
            drawFountainPenSingleDot(canvas, pts[0], width, height, baseRadius, paint)
            return
        }
        drawFountainPenMultiPoint(
            canvas,
            pts,
            width,
            height,
            scale,
            baseRadius,
            stroke.isSmartShape,
            paint,
            isLiveStroke = isLiveStroke
        )
    }

    private fun stampPencilSample(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseSizePx: Float,
        radiusX: Float,
        radiusY: Float,
        tiltFactor: Float,
        orientDeg: Float,
        paperGrainEnabled: Boolean,
        rng: Random?,
        paint: Paint,
        ovalRect: RectF
    ) {
        if (tiltFactor > 0.15f) {
            val jx = if (paperGrainEnabled && rng != null) (rng.nextFloat() - 0.5f) * radiusX * 0.24f else 0f
            val jy = if (paperGrainEnabled && rng != null) (rng.nextFloat() - 0.5f) * radiusY * 0.34f else 0f
            val grainScale = if (paperGrainEnabled && rng != null) 0.90f + rng.nextFloat() * 0.20f else 1f
            val rx = radiusX * grainScale
            val ry = radiusY * grainScale
            canvas.save()
            canvas.translate(cx + jx, cy + jy)
            canvas.rotate(orientDeg)
            ovalRect.set(-rx, -ry, rx, ry)
            canvas.drawOval(ovalRect, paint)
            canvas.restore()
        } else if (paperGrainEnabled && rng != null) {
            // Organic graphite tooth micro-jitter & subtle grain radius modulation
            val jx = (rng.nextFloat() - 0.5f) * baseSizePx * 0.42f
            val jy = (rng.nextFloat() - 0.5f) * baseSizePx * 0.42f
            val grainScale = 0.88f + rng.nextFloat() * 0.24f
            canvas.drawCircle(cx + jx, cy + jy, radiusX * grainScale, paint)
        } else {
            canvas.drawCircle(cx, cy, radiusX, paint)
        }
    }

    private fun drawPencil(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float,
        paperGrainEnabled: Boolean
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val baseColor = stroke.colorArgb.toInt()
        val shader = if (paperGrainEnabled) createScaledPaperGrainShader(scale) else null

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseColor
            this.shader = shader
            style = Paint.Style.FILL
        }

        val safeBase = if (stroke.baseSize.isFinite()) stroke.baseSize.coerceAtLeast(0.5f) else 6.0f
        val baseSize = (safeBase * scale * 0.66f).coerceAtLeast(1.4f)
        val rng = Random(stroke.id.hashCode())
        val ovalRect = RectF()

        fun configurePencilPaint(
            samplePoint: StrokePoint,
            speed: Float
        ): Triple<Float, Float, Pair<Float, Float>> {
            val pressure = sanitizePressure(samplePoint.pressure)
            val tilt = sanitizeTilt(samplePoint.tilt)
            val orientDeg = computePencilTiltRotationDegrees(samplePoint.orientation)
            // Stylus Tilt support: tilting > 0.28 rad broadens into textured charcoal side-shading!
            val tiltFactor = ((tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
            val radiusX = baseSize * (0.62f + pressure * 0.68f) * (1f + tiltFactor * 2.45f)
            val radiusY = baseSize * (0.52f + pressure * 0.56f) * (1f + tiltFactor * 0.52f)
            val rawAlpha = computePencilAlpha(pressure, speed, tiltFactor, stroke.opacity)
            paint.alpha = if (paperGrainEnabled) {
                rawAlpha
            } else {
                (rawAlpha * SMOOTH_PENCIL_ALPHA_FACTOR).toInt().coerceIn(18, 220)
            }
            return Triple(radiusX, radiusY, tiltFactor to orientDeg)
        }

        if (pts.size == 1) {
            val p0 = pts[0]
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val (radiusX, radiusY, tiltAndOrient) = configurePencilPaint(p0, speed = 0f)
            stampPencilSample(
                canvas, x0, y0, baseSize, radiusX, radiusY,
                tiltAndOrient.first, tiltAndOrient.second,
                paperGrainEnabled, rng, paint, ovalRect
            )
            return
        }

        val useBezier = !stroke.isSmartShape && pts.size >= 3
        if (!useBezier) {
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

                val (radiusX, radiusY, tiltAndOrient) = configurePencilPaint(p0, speed)
                val tiltFactor = tiltAndOrient.first
                val orientDeg = tiltAndOrient.second
                val steps = computePencilStepCount(dist, baseSize, radiusX, radiusY, tiltFactor)
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val cx = x0 + (x1 - x0) * t
                    val cy = y0 + (y1 - y0) * t
                    stampPencilSample(
                        canvas, cx, cy, baseSize, radiusX, radiusY,
                        tiltFactor, orientDeg,
                        paperGrainEnabled, rng, paint, ovalRect
                    )
                }
            }
            return
        }

        // 1. Head half-segment: initial touch-down dot at pts[0] (speed=0f, matching live ACTION_DOWN)
        // followed by pts[0] -> mid(pts[0], pts[1])
        run {
            val p0 = pts[0]
            val p1 = pts[1]
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val (dotRx, dotRy, dotTiltOrient) = configurePencilPaint(p0, speed = 0f)
            stampPencilSample(
                canvas, x0, y0, baseSize, dotRx, dotRy,
                dotTiltOrient.first, dotTiltOrient.second,
                paperGrainEnabled, rng, paint, ovalRect
            )
            val m0x = (x0 + x1) * 0.5f
            val m0y = (y0 + y1) * 0.5f
            val segDist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            val speed = (segDist / scale) / dt
            val (radiusX, radiusY, tiltAndOrient) = configurePencilPaint(p0, speed)
            val tiltFactor = tiltAndOrient.first
            val orientDeg = tiltAndOrient.second
            val headSteps = computePencilStepCount(segDist * 0.5f, baseSize, radiusX, radiusY, tiltFactor)
            subdivideQuadraticBezier(
                x0 = x0, y0 = y0,
                cx = (x0 + m0x) * 0.5f, cy = (y0 + m0y) * 0.5f,
                x1 = m0x, y1 = m0y,
                r0 = radiusX, r1 = radiusX,
                steps = headSteps,
                maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                startStep = 1
            ) { bx, by, _, _ ->
                stampPencilSample(
                    canvas, bx, by, baseSize, radiusX, radiusY,
                    tiltFactor, orientDeg,
                    paperGrainEnabled, rng, paint, ovalRect
                )
            }
        }

        // 2. Interior midpoint quadratic Bézier segments: mid(pts[i-1], pts[i]) -> ctrl=pts[i] -> mid(pts[i], pts[i+1])
        for (i in 1 until pts.size - 1) {
            val pPrev = pts[i - 1]
            val pCurr = pts[i]
            val pNext = pts[i + 1]
            val prevX = sanitizeCoord(pPrev.x) * width
            val prevY = sanitizeCoord(pPrev.y) * height
            val currX = sanitizeCoord(pCurr.x) * width
            val currY = sanitizeCoord(pCurr.y) * height
            val nextX = sanitizeCoord(pNext.x) * width
            val nextY = sanitizeCoord(pNext.y) * height
            val m0x = (prevX + currX) * 0.5f
            val m0y = (prevY + currY) * 0.5f
            val m1x = (currX + nextX) * 0.5f
            val m1y = (currY + nextY) * 0.5f
            val arcLen = computeQuadraticBezierControlLength(m0x, m0y, currX, currY, m1x, m1y)
            val dt = max(1L, (pNext.timestamp - pPrev.timestamp) / 2L).toFloat()
            val speed = (arcLen / scale) / dt
            val (radiusX, radiusY, tiltAndOrient) = configurePencilPaint(pCurr, speed)
            val tiltFactor = tiltAndOrient.first
            val orientDeg = tiltAndOrient.second
            val quadSteps = computePencilStepCount(arcLen, baseSize, radiusX, radiusY, tiltFactor)
            subdivideMidpointQuadraticBezier(
                prevX = prevX, prevY = prevY,
                currX = currX, currY = currY,
                nextX = nextX, nextY = nextY,
                r0 = radiusX, r1 = radiusX,
                steps = quadSteps,
                maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                startStep = 1
            ) { bx, by, _, _ ->
                stampPencilSample(
                    canvas, bx, by, baseSize, radiusX, radiusY,
                    tiltFactor, orientDeg,
                    paperGrainEnabled, rng, paint, ovalRect
                )
            }
        }

        // 3. Tail half-segment: mid(pts[n-2], pts[n-1]) -> pts[n-1]
        run {
            val pPrev = pts[pts.size - 2]
            val pLast = pts[pts.size - 1]
            val prevX = sanitizeCoord(pPrev.x) * width
            val prevY = sanitizeCoord(pPrev.y) * height
            val lastX = sanitizeCoord(pLast.x) * width
            val lastY = sanitizeCoord(pLast.y) * height
            val mLastX = (prevX + lastX) * 0.5f
            val mLastY = (prevY + lastY) * 0.5f
            val segDist = hypot(lastX - prevX, lastY - prevY)
            val dt = max(1L, pLast.timestamp - pPrev.timestamp).toFloat()
            val speed = (segDist / scale) / dt
            val (radiusX, radiusY, tiltAndOrient) = configurePencilPaint(pLast, speed)
            val tiltFactor = tiltAndOrient.first
            val orientDeg = tiltAndOrient.second
            val tailSteps = computePencilStepCount(segDist * 0.5f, baseSize, radiusX, radiusY, tiltFactor)
            subdivideQuadraticBezier(
                x0 = mLastX, y0 = mLastY,
                cx = (mLastX + lastX) * 0.5f, cy = (mLastY + lastY) * 0.5f,
                x1 = lastX, y1 = lastY,
                r0 = radiusX, r1 = radiusX,
                steps = tailSteps,
                maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                startStep = 1
            ) { bx, by, _, _ ->
                stampPencilSample(
                    canvas, bx, by, baseSize, radiusX, radiusY,
                    tiltFactor, orientDeg,
                    paperGrainEnabled, rng, paint, ovalRect
                )
            }
        }
    }

    private fun drawMarker(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float,
        paperBaseColorArgb: Int? = null
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val baseColor = stroke.colorArgb.toInt()
        val safeBase = if (stroke.baseSize.isFinite()) stroke.baseSize.coerceAtLeast(1f) else 22f
        val nibW = (safeBase * scale * 0.86f).coerceAtLeast(6f)
        val nibH = nibW * 0.30f

        // Single unified translucent stroke layer with swept chisel-tip paths so self-overlap
        // within one stroke stays completely even while crossing strokes deepen authentically.
        val layerAlpha = computeMarkerCompositeAlpha(stroke.opacity)
        val bounds = computeBounds(pts, width, height, nibW * 2.2f)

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

        val bodyPath = Path()
        val corePath = Path()
        if (pts.size == 1) {
            val p0 = pts[0]
            val angle0 = resolveMarkerChiselAngleRad(p0.orientation, 0f, 0f, null)
            val u0x = cos(angle0)
            val u0y = sin(angle0)
            val v0x = -u0y
            val v0y = u0x
            appendMarkerDotToPaths(
                bodyPath,
                corePath,
                sanitizeCoord(p0.x) * width,
                sanitizeCoord(p0.y) * height,
                nibW,
                nibH,
                p0.pressure,
                u0x, u0y, v0x, v0y
            )
        } else {
            var prevAngle = resolveMarkerChiselAngleRad(pts[0].orientation, 0f, 0f, null)
            for (i in 0 until pts.size - 1) {
                val p0 = pts[i]
                val p1 = pts[i + 1]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val x1 = sanitizeCoord(p1.x) * width
                val y1 = sanitizeCoord(p1.y) * height
                val nextAngle = resolveMarkerChiselAngleRad(p1.orientation, x1 - x0, y1 - y0, prevAngle)
                val u0x = cos(prevAngle)
                val u0y = sin(prevAngle)
                val v0x = -u0y
                val v0y = u0x
                val u1x = cos(nextAngle)
                val u1y = sin(nextAngle)
                val v1x = -u1y
                val v1y = u1x
                appendMarkerSegmentToPaths(
                    bodyPath,
                    corePath,
                    x0, y0, p0.pressure,
                    x1, y1, p1.pressure,
                    nibW,
                    nibH,
                    u0x, u0y, v0x, v0y,
                    u1x, u1y, v1x, v1y
                )
                prevAngle = nextAngle
            }
        }
        drawMarkerPathsUnified(
            canvas,
            bodyPath,
            corePath,
            bounds,
            layerAlpha,
            bodyPaint,
            corePaint,
            paperBaseColorArgb = paperBaseColorArgb
        )
    }

    /**
     * Signature Watercolor Engine:
     * Multi-pass wet-on-wet translucent wash with capillary soft outer bleed,
     * darker pigment edge pooling (bloom), luminous diluted water core, optional cold-press
     * valley granulation synced with [PaperRenderer], and optical multiply compositing on light paper
     * (with adaptive translucent fallback on dark paper backgrounds).
     */
    private fun drawWatercolor(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float,
        paperGrainEnabled: Boolean,
        paperBaseColorArgb: Int?
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.isEmpty()) return
        val baseColor = stroke.colorArgb.toInt()
        val r = Color.red(baseColor)
        val g = Color.green(baseColor)
        val b = Color.blue(baseColor)

        val avgPressure = pts.map { sanitizePressure(it.pressure) }.average().toFloat().coerceIn(0.15f, 1f)
        val avgWidthPx = computeWatercolorWidthPx(stroke.baseSize, scale, avgPressure)

        // Exact-bucket capsule paths (0..4) and wet-on-wet buildup pass core paths (0..3)
        val bucketHaloPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val bucketEdgePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val bucketCorePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val bucketGrainPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val bucketSegCounts = IntArray(WC_CONCENTRATION_BUCKET_COUNT)

        val passCorePaths = Array(WC_MAX_WET_PASSES) { Path() }
        val passSegCounts = IntArray(WC_MAX_WET_PASSES)
        val passConcSums = FloatArray(WC_MAX_WET_PASSES)
        val passTracker = WatercolorPassTracker()

        var prevWidth = computeWatercolorSegmentWidthPx(stroke.baseSize, scale, speed = 0.35f, pressure = pts[0].pressure)
        var maxWidthPx = prevWidth
        val xStart = sanitizeCoord(pts[0].x) * width
        val yStart = sanitizeCoord(pts[0].y) * height
        val rStart = prevWidth * 0.5f

        val firstSegSpeed = if (pts.size >= 2) {
            val x1Init = sanitizeCoord(pts[1].x) * width
            val y1Init = sanitizeCoord(pts[1].y) * height
            computeWatercolorSegmentSpeed(pts[0], pts[1], hypot(x1Init - xStart, y1Init - yStart), scale)
        } else {
            WC_DEFAULT_FALLBACK_SPEED
        }
        var prevConcentration = computeWatercolorSegmentConcentration(firstSegSpeed, pts[0].pressure)
        var prevBucket = quantizeWatercolorConcentrationBucket(prevConcentration)
        var prevPass = 0
        passTracker.beginAt(xStart, yStart)

        bucketHaloPaths[prevBucket].addCircle(xStart, yStart, rStart * WC_HALO_RADIUS_RATIO, Path.Direction.CW)
        bucketEdgePaths[prevBucket].addCircle(xStart, yStart, rStart * WC_EDGE_RADIUS_RATIO, Path.Direction.CW)
        bucketCorePaths[prevBucket].addCircle(xStart, yStart, rStart * WC_CORE_RADIUS_RATIO, Path.Direction.CW)
        if (paperGrainEnabled) {
            bucketGrainPaths[prevBucket].addCircle(xStart, yStart, rStart * WC_GRAIN_RADIUS_RATIO, Path.Direction.CW)
        }
        bucketSegCounts[prevBucket]++

        passCorePaths[0].addCircle(xStart, yStart, rStart * WC_CORE_RADIUS_RATIO, Path.Direction.CW)
        passSegCounts[0]++
        passConcSums[0] += prevConcentration

        for (i in 0 until pts.size - 1) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val dist = hypot(x1 - x0, y1 - y0)
            val speed = computeWatercolorSegmentSpeed(p0, p1, dist, scale)
            val targetWidth = computeWatercolorSegmentWidthPx(stroke.baseSize, scale, speed, p1.pressure)
            val w1 = prevWidth * 0.45f + targetWidth * 0.55f
            val r0 = prevWidth * 0.5f
            val r1 = w1 * 0.5f

            val targetConc = computeWatercolorSegmentConcentration(speed, p1.pressure)
            val conc = prevConcentration * WC_CONCENTRATION_SMOOTHING_PREV +
                targetConc * WC_CONCENTRATION_SMOOTHING_CURR
            val bucket = quantizeWatercolorConcentrationBucket(conc)
            val passIdx = passTracker.advanceSegment(x0, y0, x1, y1, max(prevWidth, w1), scale)

            val includeBucketStartCap = (bucket != prevBucket || bucketSegCounts[bucket] == 0)
            appendVariableWidthCapsule(bucketHaloPaths[bucket], x0, y0, r0 * WC_HALO_RADIUS_RATIO, x1, y1, r1 * WC_HALO_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
            appendVariableWidthCapsule(bucketEdgePaths[bucket], x0, y0, r0 * WC_EDGE_RADIUS_RATIO, x1, y1, r1 * WC_EDGE_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
            appendVariableWidthCapsule(bucketCorePaths[bucket], x0, y0, r0 * WC_CORE_RADIUS_RATIO, x1, y1, r1 * WC_CORE_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
            if (paperGrainEnabled) {
                appendVariableWidthCapsule(bucketGrainPaths[bucket], x0, y0, r0 * WC_GRAIN_RADIUS_RATIO, x1, y1, r1 * WC_GRAIN_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
            }
            bucketSegCounts[bucket]++

            val includePassStartCap = (passIdx != prevPass || passSegCounts[passIdx] == 0)
            appendVariableWidthCapsule(passCorePaths[passIdx], x0, y0, r0 * WC_CORE_RADIUS_RATIO, x1, y1, r1 * WC_CORE_RADIUS_RATIO, includeStartCap = includePassStartCap)
            passSegCounts[passIdx]++
            passConcSums[passIdx] += conc

            prevWidth = w1
            prevConcentration = conc
            prevBucket = bucket
            prevPass = passIdx
            if (w1 > maxWidthPx) maxWidthPx = w1
        }

        // Build cumulative concentration levels from highest bucket down to 0 so adjacent buckets
        // share continuous underlying paths with zero hard seams or double-blend knots.
        val cumHaloPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val cumEdgePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val cumCorePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val cumGrainPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        val cumSegCounts = IntArray(WC_CONCENTRATION_BUCKET_COUNT)
        for (k in WC_CONCENTRATION_BUCKET_COUNT - 1 downTo 0) {
            if (k + 1 < WC_CONCENTRATION_BUCKET_COUNT && cumSegCounts[k + 1] > 0) {
                cumHaloPaths[k].addPath(cumHaloPaths[k + 1])
                cumEdgePaths[k].addPath(cumEdgePaths[k + 1])
                cumCorePaths[k].addPath(cumCorePaths[k + 1])
                if (paperGrainEnabled) {
                    cumGrainPaths[k].addPath(cumGrainPaths[k + 1])
                }
                cumSegCounts[k] = cumSegCounts[k + 1]
            }
            if (bucketSegCounts[k] > 0) {
                cumHaloPaths[k].addPath(bucketHaloPaths[k])
                cumEdgePaths[k].addPath(bucketEdgePaths[k])
                cumCorePaths[k].addPath(bucketCorePaths[k])
                if (paperGrainEnabled) {
                    cumGrainPaths[k].addPath(bucketGrainPaths[k])
                }
                cumSegCounts[k] += bucketSegCounts[k]
            }
        }

        val bounds = computeBounds(pts, width, height, maxWidthPx * 2.4f)

        // Isolate entire wet stroke into a single optical-blend layer (outer opacity applied once)
        val outerWashAlpha = computeWatercolorOuterCompositeAlpha(stroke.opacity)
        val allowBlur = isBlurMaskFilterSupported(canvas)

        // Pass 1: Soft water capillary halo (bleeds softly into cotton paper fibers)
        val haloBlur = if (allowBlur) BlurMaskFilter(max(2f, avgWidthPx * 0.26f), BlurMaskFilter.Blur.NORMAL) else null
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(WC_HALO_ALPHA, r, g, b)
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Pass 2: Richer pigment edge pooling (hollow outer capillary ring at dried boundary)
        val edgeColor = computeWatercolorEdgeColorRgb(baseColor)
        val edgeBlur = if (allowBlur) BlurMaskFilter(max(1.4f, avgWidthPx * 0.065f), BlurMaskFilter.Blur.NORMAL) else null
        val edgeBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(WC_EDGE_ALPHA, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Pass 3: Translucent low-saturation pigment core (no white tinting on dark/colored paper)
        val coreBlur = if (allowBlur) BlurMaskFilter(max(1.5f, avgWidthPx * 0.14f), BlurMaskFilter.Blur.NORMAL) else null
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = computeWatercolorCoreColorArgb(baseColor)
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Pass 4: Cold-press cotton paper valley granulation speckles synced with paper world coordinates
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = edgeColor
            alpha = WC_GRAIN_ALPHA
            shader = if (paperGrainEnabled) createScaledWatercolorGrainShader(scale) else null
            style = Paint.Style.FILL
        }

        drawWatercolorBucketedPasses(
            canvas = canvas,
            cumHaloPaths = cumHaloPaths,
            cumEdgePaths = cumEdgePaths,
            cumCorePaths = cumCorePaths,
            cumGrainPaths = cumGrainPaths,
            cumSegmentCounts = cumSegCounts,
            passCorePaths = passCorePaths,
            passSegmentCounts = passSegCounts,
            passConcentrationSums = passConcSums,
            earlierCoreScratchPath = null,
            bounds = bounds,
            outerWashAlpha = outerWashAlpha,
            blurBaseWidthPx = avgWidthPx,
            haloPaint = haloPaint,
            edgePaint = edgeBloomPaint,
            corePaint = corePaint,
            grainPaint = grainPaint,
            haloBlur = haloBlur,
            edgeBlur = edgeBlur,
            coreBlur = coreBlur,
            includeGrainPass = paperGrainEnabled,
            paperBaseColorArgb = paperBaseColorArgb
        )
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
        val blurBaseWidthPx = computeEraserWidthPx(stroke.baseSize, scale, avgPressure)
        val radiiPx = computeEraserPointRadiiPx(pts, stroke.baseSize, scale, width, height)
        val minDiameterPx = (radiiPx.minOrNull() ?: (blurBaseWidthPx * 0.5f)) * 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            style = Paint.Style.FILL
            if (stroke.isSoftEraser && isBlurMaskFilterSupported(canvas)) {
                maskFilter = BlurMaskFilter(computeSoftEraserBlurRadiusPx(blurBaseWidthPx, minDiameterPx), BlurMaskFilter.Blur.NORMAL)
            }
        }
        if (pts.size == 1) {
            canvas.drawCircle(
                sanitizeCoord(pts[0].x) * width,
                sanitizeCoord(pts[0].y) * height,
                radiiPx[0],
                paint
            )
        } else {
            val path = buildEraserCapsulePath(pts, radiiPx, width, height)
            canvas.drawPath(path, paint)
        }
    }

    /**
     * Picks up local multi-pixel pigment patches (including transparent blank paper) from the
     * underlying ink workspace, blends in-place with radial feathering and optional cold-press
     * paper grain heightfield modulation, and writes blended pixels back immediately so subsequent
     * steps in the same stroke progressively sample and refine them (zero [BlurMaskFilter]).
     */
    private fun drawSmudge(
        canvas: Canvas,
        stroke: CanvasStroke,
        width: Float,
        height: Float,
        scale: Float,
        sourceInkBitmap: Bitmap?,
        paperGrainEnabled: Boolean,
        mutateSourceInkInPlace: Boolean = true
    ) {
        val pts = smoothPoints(stroke.points)
        if (pts.size < 2 || sourceInkBitmap == null || sourceInkBitmap.isRecycled) return
        val bmpW = sourceInkBitmap.width
        val bmpH = sourceInkBitmap.height
        if (bmpW <= 0 || bmpH <= 0 || width <= 0f || height <= 0f) return

        val baseRadius = computeSmudgeBaseRadiusPx(stroke.baseSize, scale)
        val kernel = drySmudgeKernelThreadLocal.get() ?: SmudgePatchKernel()
        kernel.reset()

        if (mutateSourceInkInPlace && sourceInkBitmap.isMutable) {
            val workspace = SmudgePixelWorkspace.BitmapWorkspace(sourceInkBitmap)
            for (i in 0 until pts.size - 1) {
                kernel.processSegment(
                    workspace = workspace,
                    p0 = pts[i],
                    p1 = pts[i + 1],
                    width = width,
                    height = height,
                    baseRadius = baseRadius,
                    scale = scale,
                    paperGrainEnabled = paperGrainEnabled,
                    overlayCanvas = null
                )
            }
            return
        }

        val srcScaleX = bmpW.toFloat() / width
        val srcScaleY = bmpH.toFloat() / height
        var minPx = bmpW - 1
        var minPy = bmpH - 1
        var maxPx = 0
        var maxPy = 0
        var maxRadiusPx = baseRadius
        for (i in pts.indices) {
            val pt = pts[i]
            val px = (sanitizeCoord(pt.x) * bmpW).toInt().coerceIn(0, bmpW - 1)
            val py = (sanitizeCoord(pt.y) * bmpH).toInt().coerceIn(0, bmpH - 1)
            if (px < minPx) minPx = px
            if (py < minPy) minPy = py
            if (px > maxPx) maxPx = px
            if (py > maxPy) maxPy = py
            val r = computeSmudgeRadiusPx(baseRadius, pt.pressure)
            if (r > maxRadiusPx) maxRadiusPx = r
        }
        val padX = ceil((maxRadiusPx * srcScaleX).toDouble()).toInt() + 2
        val padY = ceil((maxRadiusPx * srcScaleY).toDouble()).toInt() + 2
        val left = (minPx - padX).coerceIn(0, bmpW - 1)
        val top = (minPy - padY).coerceIn(0, bmpH - 1)
        val right = (maxPx + padX).coerceIn(left, bmpW - 1)
        val bottom = (maxPy + padY).coerceIn(top, bmpH - 1)
        val subW = (right - left + 1).coerceAtLeast(1)
        val subH = (bottom - top + 1).coerceAtLeast(1)

        val workspacePixels = kernel.acquireSnapshotBuffer(subW * subH)
        sourceInkBitmap.getPixels(workspacePixels, 0, subW, left, top, subW, subH)
        val workspace = SmudgePixelWorkspace.BufferWorkspace(
            pixels = workspacePixels,
            subW = subW,
            subH = subH,
            offsetX = left,
            offsetY = top,
            bmpW = bmpW,
            bmpH = bmpH
        )

        for (i in 0 until pts.size - 1) {
            kernel.processSegment(
                workspace = workspace,
                p0 = pts[i],
                p1 = pts[i + 1],
                width = width,
                height = height,
                baseRadius = baseRadius,
                scale = scale,
                paperGrainEnabled = paperGrainEnabled,
                overlayCanvas = canvas
            )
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
        companion object {
            internal const val CHUNK_MAX_SEGMENTS = 24
            private const val PRESSURE_REBUILD_MIN_FLUSH_INTERVAL = 4
        }

        private class MarkerChunk {
            val bodyPath = Path()
            val corePath = Path()
            val bounds = RectF()
            var hasBounds: Boolean = false
            var segmentCount: Int = 0

            fun reset() {
                bodyPath.reset()
                corePath.reset()
                bounds.setEmpty()
                hasBounds = false
                segmentCount = 0
            }

            fun includePoint(x: Float, y: Float) {
                if (!hasBounds) {
                    bounds.set(x, y, x, y)
                    hasBounds = true
                } else {
                    if (x < bounds.left) bounds.left = x
                    if (y < bounds.top) bounds.top = y
                    if (x > bounds.right) bounds.right = x
                    if (y > bounds.bottom) bounds.bottom = y
                }
            }
        }

        private class WatercolorChunk {
            val bucketHaloPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
            val bucketEdgePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
            val bucketCorePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
            val bucketGrainPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
            val bucketSegmentCounts = IntArray(WC_CONCENTRATION_BUCKET_COUNT)

            val passCorePaths = Array(WC_MAX_WET_PASSES) { Path() }
            val passSegmentCounts = IntArray(WC_MAX_WET_PASSES)
            val passConcentrationSums = FloatArray(WC_MAX_WET_PASSES)

            val bounds = RectF()
            var hasBounds: Boolean = false
            var segmentCount: Int = 0
            var maxWidthPx: Float = 0f

            fun reset() {
                for (k in 0 until WC_CONCENTRATION_BUCKET_COUNT) {
                    bucketHaloPaths[k].reset()
                    bucketEdgePaths[k].reset()
                    bucketCorePaths[k].reset()
                    bucketGrainPaths[k].reset()
                    bucketSegmentCounts[k] = 0
                }
                for (p in 0 until WC_MAX_WET_PASSES) {
                    passCorePaths[p].reset()
                    passSegmentCounts[p] = 0
                    passConcentrationSums[p] = 0f
                }
                bounds.setEmpty()
                hasBounds = false
                segmentCount = 0
                maxWidthPx = 0f
            }

            fun includePoint(x: Float, y: Float, widthPx: Float) {
                if (widthPx > maxWidthPx) maxWidthPx = widthPx
                if (!hasBounds) {
                    bounds.set(x, y, x, y)
                    hasBounds = true
                } else {
                    if (x < bounds.left) bounds.left = x
                    if (y < bounds.top) bounds.top = y
                    if (x > bounds.right) bounds.right = x
                    if (y > bounds.bottom) bounds.bottom = y
                }
            }
        }

        var tool: BrushTool = BrushTool.FOUNTAIN_PEN
            private set
        var compositeAlpha: Int = 255
            private set
        var totalSegmentsProcessed: Int = 0
            private set
        var totalFlushCount: Int = 0
            private set
        var totalChunksRasterized: Int = 0
            private set
        var totalDirtyPixelsCleared: Long = 0L
            private set
        var isActive: Boolean = false
            private set

        private var hasPendingWork: Boolean = false
        private var pendingIncludeTail: Boolean = false
        private var pendingFullRedraw: Boolean = false
        private val pendingDirtyRect = RectF()

        private var colorArgb: Long = 0xFF1F1C19L
        private var baseSize: Float = 5.5f
        private var opacity: Float = 1f
        private var isSmartShape: Boolean = false
        private var isSoftEraser: Boolean = false
        private var width: Float = 1f
        private var height: Float = 1f
        private var scale: Float = 1f
        private var strokeSeed: Int = 0
        private var paperGrainEnabled: Boolean = true
        private var paperBaseColorArgb: Int? = null

        // Incremental 3-point smoothing buffer: indices 0 until finalizedSmoothCount are immutable.
        private val smoothedPoints = ArrayList<StrokePoint>(256)
        private var finalizedSmoothCount: Int = 0
        private var initialDotDrawn: Boolean = false
        private var nextSegmentIndex: Int = 0

        // Fountain pen sequential state
        private var prevWidth: Float = 1f
        private var fpPrevMidRadius: Float = 1f
        private var fpCumulativeDist: Float = 0f
        private val fpStrokeBounds = RectF()
        private var fpHasBounds: Boolean = false
        private var fpMaxRadiusPx: Float = 2f

        // Pencil sequential state
        private var pencilRng: Random = Random(0)
        private var pencilTailDrawn: Boolean = false

        // Marker spatially chunked path state (pooled chunks + reusable merge scratch paths)
        private var markerNibW: Float = 6f
        private var markerNibH: Float = 2f
        private var markerLayerAlpha: Int = 117
        private var markerChiselAngleRad: Float = DEFAULT_CHISEL_ANGLE_RAD
        private val markerBodyPath = Path()
        private val markerCorePath = Path()
        private val markerTailCorePath = Path()
        private val markerChunks = ArrayList<MarkerChunk>(16)
        private var markerActiveChunkCount: Int = 0
        private val markerIntersectingChunks = ArrayList<MarkerChunk>(8)
        private val markerStrokeBounds = RectF()
        private val markerPrevDirtyRect = RectF()
        private var markerHasBounds: Boolean = false

        // Watercolor spatially chunked dynamic-width capsule state
        private var pressureSum: Float = 0f
        private var pressureCount: Int = 0
        private var wcPrevWidthPx: Float = 10f
        private var wcMaxWidthPx: Float = 10f
        private var wcCachedWidthPx: Float = -1f
        private var wcLastBlurRebuildFlushCount: Int = -PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
        private var wcStrokeWidthPx: Float = 10f
        private var wcBlurRadiusHalo: Float = 2f
        private var wcHaloBlur: BlurMaskFilter? = null
        private var wcEdgeBlur: BlurMaskFilter? = null
        private var wcCoreBlur: BlurMaskFilter? = null
        private var wcWashAlpha: Int = 255
        private var wcPrevConcentration: Float = 0.65f
        private var wcPrevBucket: Int = 2
        private var wcPrevPassIndex: Int = 0
        private val wcPassTracker = WatercolorPassTracker()
        private val wcCumHaloPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        private val wcCumEdgePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        private val wcCumCorePaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        private val wcCumGrainPaths = Array(WC_CONCENTRATION_BUCKET_COUNT) { Path() }
        private val wcCumSegCounts = IntArray(WC_CONCENTRATION_BUCKET_COUNT)
        private val wcMergedPassCorePaths = Array(WC_MAX_WET_PASSES) { Path() }
        private val wcMergedPassSegCounts = IntArray(WC_MAX_WET_PASSES)
        private val wcMergedPassConcSums = FloatArray(WC_MAX_WET_PASSES)
        private val wcEarlierCoreScratchPath = Path()
        private val wcChunks = ArrayList<WatercolorChunk>(16)
        private var wcActiveChunkCount: Int = 0
        private val wcIntersectingChunks = ArrayList<WatercolorChunk>(8)
        private val wcTailHaloPath = Path()
        private val wcTailEdgePath = Path()
        private val wcTailCorePath = Path()
        private val wcTailGrainPath = Path()
        private val wcTailHaloCapClipPath = Path()
        private val wcTailEdgeCapClipPath = Path()
        private val wcTailGrainCapClipPath = Path()
        private val wcStrokeBounds = RectF()
        private val wcPrevDirtyRect = RectF()
        private var wcHasBounds: Boolean = false

        // Smudge sequential local-patch kernel state (reusable across frames, zero BlurMaskFilter)
        private var smudgeRadius: Float = 12f
        internal val smudgePatchKernel = SmudgePatchKernel()
        private var smudgeFallbackWorkspace: Bitmap? = null
        private var smudgeFallbackSourceRef: Bitmap? = null

        private fun releaseSmudgeFallbackWorkspace() {
            smudgeFallbackWorkspace?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            smudgeFallbackWorkspace = null
            smudgeFallbackSourceRef = null
        }

        // Eraser incremental variable-width capsule mask state
        private var eraserPrevWidthPx: Float = 8f
        private var eraserMinWidthPx: Float = 8f
        private var eraserMaxWidthPx: Float = 8f
        private var eraserLastX: Float = 0f
        private var eraserLastY: Float = 0f
        private var eraserStrokeWidthPx: Float = 8f
        private var eraserCachedBlurRadiusPx: Float = -1f
        private var eraserBlurRadius: Float = 0f
        private var eraserTailCachedBlurRadiusPx: Float = -1f
        private var eraserTailCachedSoft: Boolean = false

        // Roller incremental quadratic-bezier & bounded rebuild state
        private var rollerPattern: RollerPattern = RollerPattern.DEFAULT
        private var rollerNextQuadIndex: Int = 1
        private var rollerLastX: Float = 0f
        private var rollerLastY: Float = 0f
        private var rollerRenderedQuadIndex: Int = 1
        private var rollerRenderedLastX: Float = 0f
        private var rollerRenderedLastY: Float = 0f
        private var rollerRenderedDot: Boolean = false
        private var rollerRenderedTail: Boolean = false
        private var rollerStrokeWidthPx: Float = 16f
        private var rollerCachedWidthPx: Float = -1f
        private var rollerLastRebuildFlushCount: Int = -PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
        private var rollerTailAppended: Boolean = false
        private val rollerFullPath = Path()
        private val rollerStrokeBounds = RectF()
        private val rollerPrevDirtyRect = RectF()
        private var rollerHasBounds: Boolean = false
        private val rollerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Fill incremental open-path & local dirty-rect state
        private val fillOpenPath = Path()
        private var fillOpenInitialized: Boolean = false
        private var fillNextQuadIndex: Int = 1
        private val fillOpenBounds = RectF()
        private var fillHasBounds: Boolean = false
        private val fillPrevDirtyRect = RectF()
        private var fillRawPointCount: Int = 0
        private var fillLastRawPoint: StrokePoint? = null

        // Reusable scratch & graphics objects (allocated once per session instance)
        private val reusablePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val markerCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val reusableRectF = RectF()
        private val compositeBmpBounds = RectF()
        private val compositeViewBounds = RectF()
        private val compositeTailBounds = RectF()
        private val compositeSrcRect = Rect()
        private val reusableMatrix = Matrix()
        private val reusablePath = Path()
        private val dirtyRect = RectF()
        private var graphiteShader: BitmapShader? = null
        private var watercolorGrainShader: BitmapShader? = null
        private val wcCompositeLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val markerCompositeLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        private val wcHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wcEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wcCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wcGrainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val eraserMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        private val eraserTailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }

        private fun ensureGraphiteShader(): BitmapShader {
            return graphiteShader ?: BitmapShader(
                ColdPressPaperGrain.getGraphiteToothBitmap(),
                Shader.TileMode.REPEAT,
                Shader.TileMode.REPEAT
            ).also { graphiteShader = it }
        }

        private fun ensureWatercolorGrainShader(): BitmapShader {
            return watercolorGrainShader ?: BitmapShader(
                ColdPressPaperGrain.getWatercolorGranulationBitmap(),
                Shader.TileMode.REPEAT,
                Shader.TileMode.REPEAT
            ).also { watercolorGrainShader = it }
        }

        /**
         * Returns the live eraser radius in view pixels matching the active speed + pressure dynamic width.
         */
        fun getCurrentEraserRadiusPx(viewWidth: Float): Float {
            val safeViewWidth = if (viewWidth.isFinite()) viewWidth.coerceAtLeast(1f) else 1f
            if (isActive && tool == BrushTool.ERASER && width > 0f && eraserPrevWidthPx > 0f) {
                return (eraserPrevWidthPx * (safeViewWidth / width)) * 0.5f
            }
            val avgPressure = if (pressureCount > 0) {
                (pressureSum / pressureCount).coerceIn(0.25f, 1f)
            } else {
                0.5f
            }
            val vScale = safeViewWidth / 1000f
            return computeEraserSegmentWidthPx(baseSize, vScale, speed = ERASER_INITIAL_SPEED, pressure = avgPressure) * 0.5f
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
            isSoftEraser: Boolean = false,
            patternId: String? = null,
            paperGrainEnabled: Boolean = true,
            paperBaseColorArgb: Int? = null
        ) {
            this.tool = tool
            this.colorArgb = colorArgb
            this.baseSize = if (baseSize.isFinite()) baseSize.coerceAtLeast(0.5f) else tool.defaultSize
            this.opacity = if (opacity.isFinite()) opacity.coerceIn(0f, 1f) else 1f
            this.isSmartShape = isSmartShape
            this.isSoftEraser = isSoftEraser
            this.width = (if (width.isFinite()) width else 1f).coerceAtLeast(1f)
            this.height = (if (height.isFinite()) height else 1f).coerceAtLeast(1f)
            this.scale = ColdPressPaperGrain.computeCanvasScale(this.width)
            this.strokeSeed = strokeSeed
            this.paperGrainEnabled = paperGrainEnabled
            this.paperBaseColorArgb = paperBaseColorArgb

            this.smoothedPoints.clear()
            this.finalizedSmoothCount = 0
            this.initialDotDrawn = false
            this.nextSegmentIndex = 0
            this.totalSegmentsProcessed = 0
            this.totalFlushCount = 0
            this.totalChunksRasterized = 0
            this.totalDirtyPixelsCleared = 0L
            this.hasPendingWork = false
            this.pendingIncludeTail = false
            this.pendingFullRedraw = false
            this.pendingDirtyRect.setEmpty()
            resetMarkerChunks()
            resetWatercolorChunks()
            this.isActive = true

            val colorInt = colorArgb.toInt()
            val r = Color.red(colorInt)
            val g = Color.green(colorInt)
            val b = Color.blue(colorInt)

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    val baseRadius = (this.baseSize * scale * 0.55f).coerceAtLeast(1.1f)
                    prevWidth = baseRadius * 0.40f
                    fpPrevMidRadius = prevWidth
                    fpCumulativeDist = 0f
                    fpStrokeBounds.setEmpty()
                    fpHasBounds = false
                    fpMaxRadiusPx = baseRadius * 2.25f
                    compositeAlpha = 255
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = colorInt
                    reusablePaint.style = Paint.Style.FILL
                    reusablePaint.alpha = (this.opacity * 255f).toInt().coerceIn(0, 255)
                }
                BrushTool.PENCIL -> {
                    pencilRng = Random(strokeSeed)
                    pencilTailDrawn = false
                    compositeAlpha = 255
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = colorInt
                    if (paperGrainEnabled) {
                        val shader = ensureGraphiteShader()
                        val grainScale = computePaperGrainScale(scale)
                        reusableMatrix.reset()
                        reusableMatrix.setScale(grainScale, grainScale)
                        shader.setLocalMatrix(reusableMatrix)
                        reusablePaint.shader = shader
                    } else {
                        reusablePaint.shader = null
                    }
                    reusablePaint.style = Paint.Style.FILL
                }
                BrushTool.MARKER -> {
                    markerNibW = (this.baseSize * scale * 0.86f).coerceAtLeast(6f)
                    markerNibH = markerNibW * 0.30f
                    markerLayerAlpha = computeMarkerCompositeAlpha(this.opacity)
                    markerChiselAngleRad = DEFAULT_CHISEL_ANGLE_RAD
                    markerBodyPath.reset()
                    markerCorePath.reset()
                    markerStrokeBounds.setEmpty()
                    markerPrevDirtyRect.setEmpty()
                    markerHasBounds = false
                    compositeAlpha = markerLayerAlpha
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = Color.argb(214, r, g, b)
                    reusablePaint.style = Paint.Style.FILL
                    markerCorePaint.color = Color.argb(255, r, g, b)
                }
                BrushTool.WATERCOLOR -> {
                    pressureSum = 0f
                    pressureCount = 0
                    wcPrevWidthPx = computeWatercolorSegmentWidthPx(this.baseSize, scale, speed = 0.35f, pressure = 0.5f)
                    wcMaxWidthPx = wcPrevWidthPx
                    wcCachedWidthPx = -1f
                    wcLastBlurRebuildFlushCount = -PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
                    wcHaloBlur = null
                    wcEdgeBlur = null
                    wcCoreBlur = null
                    wcPrevConcentration = computeWatercolorSegmentConcentration(WC_DEFAULT_FALLBACK_SPEED, 0.5f)
                    wcPrevBucket = quantizeWatercolorConcentrationBucket(wcPrevConcentration)
                    wcPrevPassIndex = 0
                    wcPassTracker.reset()
                    for (k in 0 until WC_CONCENTRATION_BUCKET_COUNT) {
                        wcCumHaloPaths[k].reset()
                        wcCumEdgePaths[k].reset()
                        wcCumCorePaths[k].reset()
                        wcCumGrainPaths[k].reset()
                        wcCumSegCounts[k] = 0
                    }
                    for (p in 0 until WC_MAX_WET_PASSES) {
                        wcMergedPassCorePaths[p].reset()
                        wcMergedPassSegCounts[p] = 0
                        wcMergedPassConcSums[p] = 0f
                    }
                    wcEarlierCoreScratchPath.reset()
                    wcStrokeBounds.setEmpty()
                    wcPrevDirtyRect.setEmpty()
                    wcHasBounds = false
                    compositeAlpha = 255
                    val edgeColor = computeWatercolorEdgeColorRgb(colorInt)
                    wcHaloPaint.color = Color.argb(WC_HALO_ALPHA, r, g, b)
                    wcHaloPaint.style = Paint.Style.FILL
                    wcHaloPaint.maskFilter = null
                    wcEdgePaint.color = Color.argb(WC_EDGE_ALPHA, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
                    wcEdgePaint.style = Paint.Style.FILL
                    wcEdgePaint.maskFilter = null
                    wcCorePaint.color = computeWatercolorCoreColorArgb(colorInt)
                    wcCorePaint.style = Paint.Style.FILL
                    wcCorePaint.maskFilter = null

                    wcGrainPaint.color = edgeColor
                    wcGrainPaint.alpha = WC_GRAIN_ALPHA
                    if (paperGrainEnabled) {
                        val shader = ensureWatercolorGrainShader()
                        val grainScale = computePaperGrainScale(scale)
                        reusableMatrix.reset()
                        reusableMatrix.setScale(grainScale, grainScale)
                        shader.setLocalMatrix(reusableMatrix)
                        wcGrainPaint.shader = shader
                    } else {
                        wcGrainPaint.shader = null
                    }
                    wcGrainPaint.style = Paint.Style.FILL
                    updateWatercolorWidthAndAlpha(0.5f, forceRebuild = true)
                }
                BrushTool.SMUDGE -> {
                    smudgePatchKernel.reset()
                    releaseSmudgeFallbackWorkspace()
                    compositeAlpha = 255
                    smudgeRadius = computeSmudgeBaseRadiusPx(this.baseSize, scale)
                }
                BrushTool.ERASER -> {
                    pressureSum = 0f
                    pressureCount = 0
                    eraserPrevWidthPx = computeEraserSegmentWidthPx(
                        baseSize = this.baseSize,
                        scale = scale,
                        speed = ERASER_INITIAL_SPEED,
                        pressure = 0.5f
                    )
                    eraserMinWidthPx = eraserPrevWidthPx
                    eraserMaxWidthPx = eraserPrevWidthPx
                    eraserLastX = 0f
                    eraserLastY = 0f
                    eraserCachedBlurRadiusPx = -1f
                    eraserBlurRadius = 0f
                    eraserTailCachedBlurRadiusPx = -1f
                    eraserTailCachedSoft = false
                    compositeAlpha = 255
                    eraserMaskPaint.color = Color.BLACK
                    eraserMaskPaint.alpha = 255
                    eraserMaskPaint.style = Paint.Style.FILL
                    eraserMaskPaint.maskFilter = null
                    eraserTailPaint.color = Color.BLACK
                    eraserTailPaint.alpha = 255
                    eraserTailPaint.style = Paint.Style.FILL
                    eraserTailPaint.maskFilter = null
                    updateEraserWidth(0.5f)
                }
                BrushTool.ROLLER -> {
                    pressureSum = 0f
                    pressureCount = 0
                    rollerPattern = RollerPattern.fromIdOrDefault(patternId)
                    rollerNextQuadIndex = 1
                    rollerLastX = 0f
                    rollerLastY = 0f
                    rollerRenderedQuadIndex = 1
                    rollerRenderedLastX = 0f
                    rollerRenderedLastY = 0f
                    rollerRenderedDot = false
                    rollerRenderedTail = false
                    rollerCachedWidthPx = -1f
                    rollerLastRebuildFlushCount = -PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
                    rollerTailAppended = false
                    rollerFullPath.reset()
                    rollerStrokeBounds.setEmpty()
                    rollerPrevDirtyRect.setEmpty()
                    rollerHasBounds = false
                    compositeAlpha = 255
                    rollerPaint.shader = createRollerPatternShader(rollerPattern, colorInt, scale)
                    rollerPaint.alpha = (this.opacity * 255f).toInt().coerceIn(0, 255)
                    rollerPaint.style = Paint.Style.STROKE
                    updateRollerWidth(0.5f, forceRebuild = true)
                }
                BrushTool.FILL -> {
                    fillOpenPath.reset()
                    fillOpenInitialized = false
                    fillNextQuadIndex = 1
                    fillOpenBounds.setEmpty()
                    fillHasBounds = false
                    fillPrevDirtyRect.setEmpty()
                    fillRawPointCount = 0
                    fillLastRawPoint = null
                    compositeAlpha = 255
                    reusablePaint.reset()
                    reusablePaint.isAntiAlias = true
                    reusablePaint.color = colorInt
                    reusablePaint.style = Paint.Style.FILL
                    reusablePaint.alpha = (this.opacity * 255f).toInt().coerceIn(0, 255)
                }
                else -> {
                    compositeAlpha = 255
                }
            }
        }

        private fun resetMarkerChunks() {
            for (i in 0 until markerActiveChunkCount) {
                markerChunks[i].reset()
            }
            markerActiveChunkCount = 0
            markerIntersectingChunks.clear()
        }

        private fun resetWatercolorChunks() {
            for (i in 0 until wcActiveChunkCount) {
                wcChunks[i].reset()
            }
            wcActiveChunkCount = 0
            wcIntersectingChunks.clear()
        }

        private fun obtainMarkerChunk(): MarkerChunk {
            if (markerActiveChunkCount > 0) {
                val current = markerChunks[markerActiveChunkCount - 1]
                if (current.segmentCount < CHUNK_MAX_SEGMENTS) return current
            }
            val chunk = if (markerActiveChunkCount < markerChunks.size) {
                markerChunks[markerActiveChunkCount].apply { reset() }
            } else {
                MarkerChunk().also { markerChunks.add(it) }
            }
            markerActiveChunkCount++
            return chunk
        }

        private fun obtainWatercolorChunk(): WatercolorChunk {
            if (wcActiveChunkCount > 0) {
                val current = wcChunks[wcActiveChunkCount - 1]
                if (current.segmentCount < CHUNK_MAX_SEGMENTS) return current
            }
            val chunk = if (wcActiveChunkCount < wcChunks.size) {
                wcChunks[wcActiveChunkCount].apply { reset() }
            } else {
                WatercolorChunk().also { wcChunks.add(it) }
            }
            wcActiveChunkCount++
            return chunk
        }

        private fun unionPendingDirtyRect(left: Float, top: Float, right: Float, bottom: Float) {
            val l = left.coerceIn(0f, width)
            val t = top.coerceIn(0f, height)
            val r = right.coerceIn(l, width)
            val b = bottom.coerceIn(t, height)
            if (r <= l || b <= t) return
            if (pendingDirtyRect.isEmpty) {
                pendingDirtyRect.set(l, t, r, b)
            } else {
                pendingDirtyRect.union(l, t, r, b)
            }
        }

        internal fun hasPendingFlush(): Boolean = hasPendingWork

        internal fun getActiveChunkCount(): Int = when (tool) {
            BrushTool.WATERCOLOR -> wcActiveChunkCount
            BrushTool.MARKER -> markerActiveChunkCount
            else -> 0
        }

        internal fun getPendingDirtyRectForTest(): RectF = RectF(pendingDirtyRect)

        internal fun getEraserMinWidthPxForTest(): Float = eraserMinWidthPx

        internal fun getEraserBlurRadiusForTest(): Float = eraserBlurRadius

        internal fun getEraserTailBlurRadiusForTest(): Float =
            if (eraserTailCachedSoft && eraserTailCachedBlurRadiusPx >= 0f) eraserTailCachedBlurRadiusPx else 0f

        internal fun hasEraserMaskFilterForTest(): Boolean = eraserMaskPaint.maskFilter != null

        internal fun hasEraserTailMaskFilterForTest(): Boolean = eraserTailPaint.maskFilter != null

        fun reset() {
            releaseSmudgeFallbackWorkspace()
            isActive = false
            isSoftEraser = false
            smoothedPoints.clear()
            finalizedSmoothCount = 0
            initialDotDrawn = false
            nextSegmentIndex = 0
            totalSegmentsProcessed = 0
            totalFlushCount = 0
            totalChunksRasterized = 0
            totalDirtyPixelsCleared = 0L
            hasPendingWork = false
            pendingIncludeTail = false
            pendingFullRedraw = false
            pendingDirtyRect.setEmpty()
            fpCumulativeDist = 0f
            fpPrevMidRadius = 1f
            fpStrokeBounds.setEmpty()
            fpHasBounds = false
            pencilTailDrawn = false
            pressureSum = 0f
            pressureCount = 0
            wcPrevWidthPx = 10f
            wcMaxWidthPx = 10f
            wcCachedWidthPx = -1f
            wcLastBlurRebuildFlushCount = -PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
            wcHaloBlur = null
            wcEdgeBlur = null
            wcCoreBlur = null
            wcPrevConcentration = 0.65f
            wcPrevBucket = 2
            wcPrevPassIndex = 0
            wcPassTracker.reset()
            for (k in 0 until WC_CONCENTRATION_BUCKET_COUNT) {
                wcCumHaloPaths[k].reset()
                wcCumEdgePaths[k].reset()
                wcCumCorePaths[k].reset()
                wcCumGrainPaths[k].reset()
                wcCumSegCounts[k] = 0
            }
            for (p in 0 until WC_MAX_WET_PASSES) {
                wcMergedPassCorePaths[p].reset()
                wcMergedPassSegCounts[p] = 0
                wcMergedPassConcSums[p] = 0f
            }
            wcEarlierCoreScratchPath.reset()
            resetWatercolorChunks()
            wcStrokeBounds.setEmpty()
            wcPrevDirtyRect.setEmpty()
            wcHasBounds = false
            markerChiselAngleRad = DEFAULT_CHISEL_ANGLE_RAD
            markerBodyPath.reset()
            markerCorePath.reset()
            resetMarkerChunks()
            markerStrokeBounds.setEmpty()
            markerPrevDirtyRect.setEmpty()
            markerHasBounds = false
            eraserPrevWidthPx = 8f
            eraserMinWidthPx = 8f
            eraserMaxWidthPx = 8f
            eraserLastX = 0f
            eraserLastY = 0f
            eraserCachedBlurRadiusPx = -1f
            eraserBlurRadius = 0f
            eraserTailCachedBlurRadiusPx = -1f
            eraserTailCachedSoft = false
            eraserMaskPaint.maskFilter = null
            eraserTailPaint.maskFilter = null
            rollerNextQuadIndex = 1
            rollerLastX = 0f
            rollerLastY = 0f
            rollerRenderedQuadIndex = 1
            rollerRenderedLastX = 0f
            rollerRenderedLastY = 0f
            rollerRenderedDot = false
            rollerRenderedTail = false
            rollerCachedWidthPx = -1f
            rollerLastRebuildFlushCount = -PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
            rollerTailAppended = false
            rollerFullPath.reset()
            rollerStrokeBounds.setEmpty()
            rollerPrevDirtyRect.setEmpty()
            rollerHasBounds = false
            fillOpenPath.reset()
            fillOpenInitialized = false
            fillNextQuadIndex = 1
            fillOpenBounds.setEmpty()
            fillHasBounds = false
            fillPrevDirtyRect.setEmpty()
            fillRawPointCount = 0
            fillLastRawPoint = null
            smudgePatchKernel.reset()
            compositeAlpha = 255
        }

        fun getFinalizedSmoothedPoints(): List<StrokePoint> = smoothedPoints

        /**
         * Lightweight geometry-only ingestion (`O(ΔP)`): incrementally advances 3-point smoothing,
         * appends newly finalized segments into spatial chunks / open paths, and unions local bounds
         * into [pendingDirtyRect] without performing pixel rasterization.
         * Call [flushPending] once per display frame before compositing.
         */
        fun enqueuePoints(
            rawPoints: List<StrokePoint>,
            includeTail: Boolean = false
        ) {
            if (!isActive || rawPoints.isEmpty()) return

            val prevFinalized = finalizedSmoothCount
            val prevFillCount = fillRawPointCount

            // 1. Incrementally finalize smoothed points:
            // Index 0 is immediately finalized; interior index i (1..raw.size-2) finalizes once raw[i+1] exists.
            if (finalizedSmoothCount == 0) {
                val p0 = rawPoints[0]
                smoothedPoints.add(p0)
                finalizedSmoothCount = 1
                if (tool == BrushTool.WATERCOLOR || tool == BrushTool.ERASER || tool == BrushTool.ROLLER) {
                    pressureSum += sanitizePressure(p0.pressure)
                    pressureCount++
                    when (tool) {
                        BrushTool.WATERCOLOR -> updateWatercolorWidthAndAlpha(pressureSum / pressureCount, forceRebuild = includeTail)
                        BrushTool.ERASER -> updateEraserWidth(pressureSum / pressureCount)
                        BrushTool.ROLLER -> updateRollerWidth(pressureSum / pressureCount, forceRebuild = includeTail)
                        else -> Unit
                    }
                }
            }
            val targetFinalized = if (rawPoints.size >= 3) rawPoints.size - 1 else 1
            for (i in finalizedSmoothCount until targetFinalized) {
                val a = rawPoints[i - 1]
                val b = rawPoints[i]
                val c = rawPoints[i + 1]
                val smoothed = smoothInteriorPoint(a, b, c)
                smoothedPoints.add(smoothed)
                if (tool == BrushTool.WATERCOLOR || tool == BrushTool.ERASER || tool == BrushTool.ROLLER) {
                    pressureSum += sanitizePressure(smoothed.pressure)
                    pressureCount++
                }
            }
            if (targetFinalized > finalizedSmoothCount) {
                finalizedSmoothCount = targetFinalized
                if (pressureCount > 0) {
                    when (tool) {
                        BrushTool.WATERCOLOR -> updateWatercolorWidthAndAlpha(pressureSum / pressureCount, forceRebuild = includeTail)
                        BrushTool.ERASER -> updateEraserWidth(pressureSum / pressureCount)
                        BrushTool.ROLLER -> updateRollerWidth(pressureSum / pressureCount, forceRebuild = includeTail)
                        else -> Unit
                    }
                }
            }

            if (includeTail && rawPoints.size >= 2 && smoothedPoints.size < rawPoints.size) {
                val last = rawPoints.last()
                smoothedPoints.add(last)
                finalizedSmoothCount = smoothedPoints.size
                if (tool == BrushTool.WATERCOLOR || tool == BrushTool.ERASER || tool == BrushTool.ROLLER) {
                    pressureSum += sanitizePressure(last.pressure)
                    pressureCount++
                    when (tool) {
                        BrushTool.WATERCOLOR -> updateWatercolorWidthAndAlpha(pressureSum / pressureCount, forceRebuild = true)
                        BrushTool.ERASER -> updateEraserWidth(pressureSum / pressureCount)
                        BrushTool.ROLLER -> updateRollerWidth(pressureSum / pressureCount, forceRebuild = true)
                        else -> Unit
                    }
                }
            }

            if (includeTail) {
                pendingIncludeTail = true
            }

            // 2. Append newly finalized geometry into spatial chunks / incremental paths
            when (tool) {
                BrushTool.MARKER -> queueMarkerGeometry()
                BrushTool.WATERCOLOR -> queueWatercolorGeometry()
                BrushTool.ROLLER -> queueRollerGeometry(includeTail)
                BrushTool.FILL -> queueFillGeometry(rawPoints)
                BrushTool.FOUNTAIN_PEN, BrushTool.PENCIL, BrushTool.SMUDGE, BrushTool.ERASER -> {
                    if (finalizedSmoothCount > prevFinalized || includeTail) {
                        hasPendingWork = true
                    }
                }
                else -> Unit
            }

            if (tool == BrushTool.FILL && (rawPoints.size != prevFillCount || finalizedSmoothCount > prevFinalized)) {
                hasPendingWork = true
            }
        }

        /**
         * Flushes all queued geometry and dirty regions onto [wetCanvas] in a single batched pass.
         * Returns true if any rasterization pass executed.
         */
        fun flushPending(
            wetCanvas: Canvas,
            sourceInkBitmap: Bitmap? = null,
            inPlaceWorkspaceBitmap: Bitmap? = null
        ): Boolean {
            if (!isActive || !hasPendingWork) return false
            val includeTail = pendingIncludeTail
            when (tool) {
                BrushTool.FOUNTAIN_PEN -> appendFountainPen(wetCanvas, includeTail)
                BrushTool.PENCIL -> appendPencil(wetCanvas, includeTail)
                BrushTool.MARKER -> flushMarker(wetCanvas)
                BrushTool.WATERCOLOR -> flushWatercolor(wetCanvas)
                BrushTool.SMUDGE -> appendSmudge(wetCanvas, sourceInkBitmap, inPlaceWorkspaceBitmap)
                BrushTool.ERASER -> appendEraser(wetCanvas, includeTail)
                BrushTool.ROLLER -> flushRoller(wetCanvas)
                BrushTool.FILL -> flushFill(wetCanvas)
                else -> Unit
            }
            hasPendingWork = false
            pendingIncludeTail = false
            pendingFullRedraw = false
            pendingDirtyRect.setEmpty()
            totalFlushCount++
            return true
        }

        /**
         * Incrementally advances smoothing and rasterizes only newly finalized segments onto [wetCanvas].
         */
        fun appendPoints(
            wetCanvas: Canvas,
            rawPoints: List<StrokePoint>,
            sourceInkBitmap: Bitmap? = null,
            includeTail: Boolean = false,
            inPlaceWorkspaceBitmap: Bitmap? = null
        ) {
            if (!isActive || rawPoints.isEmpty()) return
            enqueuePoints(rawPoints, includeTail)
            flushPending(wetCanvas, sourceInkBitmap, inPlaceWorkspaceBitmap)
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
            isSoftEraser: Boolean = false,
            patternId: String? = null,
            paperGrainEnabled: Boolean = true,
            paperBaseColorArgb: Int? = null,
            inPlaceWorkspaceBitmap: Bitmap? = null
        ) {
            if (inPlaceWorkspaceBitmap == null) {
                wetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            }
            begin(
                tool = tool,
                colorArgb = colorArgb,
                baseSize = baseSize,
                opacity = opacity,
                isSmartShape = isSmartShape,
                width = width,
                height = height,
                strokeSeed = strokeSeed,
                isSoftEraser = isSoftEraser,
                patternId = patternId,
                paperGrainEnabled = paperGrainEnabled,
                paperBaseColorArgb = paperBaseColorArgb
            )
            appendPoints(
                wetCanvas = wetCanvas,
                rawPoints = points,
                sourceInkBitmap = sourceInkBitmap,
                includeTail = isSmartShape,
                inPlaceWorkspaceBitmap = inPlaceWorkspaceBitmap
            )
        }

        /**
         * Returns true for translucent tools ([BrushTool.WATERCOLOR], [BrushTool.MARKER]) whose
         * finalized wet bitmap and unfinalized live tail must be merged in a single opaque offscreen
         * layer before applying [compositeAlpha] once to the main canvas (zero double-alpha seam).
         */
        fun usesUnifiedTranslucentComposite(): Boolean =
            tool == BrushTool.WATERCOLOR || tool == BrushTool.MARKER

        private fun computeCurrentStrokeBitmapBounds(outRect: RectF): Boolean {
            return when (tool) {
                BrushTool.WATERCOLOR -> {
                    if (!wcHasBounds) return false
                    val pad = max(wcMaxWidthPx, wcStrokeWidthPx) * 2.4f + 2f
                    outRect.set(
                        (wcStrokeBounds.left - pad).coerceAtLeast(0f),
                        (wcStrokeBounds.top - pad).coerceAtLeast(0f),
                        (wcStrokeBounds.right + pad).coerceAtMost(width),
                        (wcStrokeBounds.bottom + pad).coerceAtMost(height)
                    )
                    !outRect.isEmpty
                }
                BrushTool.MARKER -> {
                    if (!markerHasBounds) return false
                    val pad = markerNibW * 2.2f + 2f
                    outRect.set(
                        (markerStrokeBounds.left - pad).coerceAtLeast(0f),
                        (markerStrokeBounds.top - pad).coerceAtLeast(0f),
                        (markerStrokeBounds.right + pad).coerceAtMost(width),
                        (markerStrokeBounds.bottom + pad).coerceAtMost(height)
                    )
                    !outRect.isEmpty
                }
                BrushTool.ROLLER -> {
                    if (!rollerHasBounds) return false
                    val pad = rollerStrokeWidthPx * 1.25f + 2f
                    outRect.set(
                        (rollerStrokeBounds.left - pad).coerceAtLeast(0f),
                        (rollerStrokeBounds.top - pad).coerceAtLeast(0f),
                        (rollerStrokeBounds.right + pad).coerceAtMost(width),
                        (rollerStrokeBounds.bottom + pad).coerceAtMost(height)
                    )
                    !outRect.isEmpty
                }
                BrushTool.FILL -> {
                    if (fillPrevDirtyRect.isEmpty) return false
                    outRect.set(
                        (fillPrevDirtyRect.left - 2f).coerceAtLeast(0f),
                        (fillPrevDirtyRect.top - 2f).coerceAtLeast(0f),
                        (fillPrevDirtyRect.right + 2f).coerceAtMost(width),
                        (fillPrevDirtyRect.bottom + 2f).coerceAtMost(height)
                    )
                    !outRect.isEmpty
                }
                BrushTool.FOUNTAIN_PEN -> {
                    if (!fpHasBounds) return false
                    val pad = fpMaxRadiusPx + 4f
                    outRect.set(
                        (fpStrokeBounds.left - pad).coerceAtLeast(0f),
                        (fpStrokeBounds.top - pad).coerceAtLeast(0f),
                        (fpStrokeBounds.right + pad).coerceAtMost(width),
                        (fpStrokeBounds.bottom + pad).coerceAtMost(height)
                    )
                    !outRect.isEmpty
                }
                else -> false
            }
        }

        private fun computeLiveTailViewBounds(
            rawPoints: List<StrokePoint>,
            viewWidth: Float,
            viewHeight: Float,
            outRect: RectF
        ): Boolean {
            if (!isActive || rawPoints.size < 2 || finalizedSmoothCount == 0) return false
            val p0 = smoothedPoints[finalizedSmoothCount - 1]
            val p1 = rawPoints.last()
            val ratioX = viewWidth / width.coerceAtLeast(1f)
            val ratioY = viewHeight / height.coerceAtLeast(1f)
            val vx0 = sanitizeCoord(p0.x) * viewWidth
            val vy0 = sanitizeCoord(p0.y) * viewHeight
            val vx1 = sanitizeCoord(p1.x) * viewWidth
            val vy1 = sanitizeCoord(p1.y) * viewHeight

            var minX = min(vx0, vx1)
            var minY = min(vy0, vy1)
            var maxX = max(vx0, vx1)
            var maxY = max(vy0, vy1)

            val padX: Float
            val padY: Float
            when (tool) {
                BrushTool.WATERCOLOR -> {
                    val bx0 = sanitizeCoord(p0.x) * width
                    val by0 = sanitizeCoord(p0.y) * height
                    val bx1 = sanitizeCoord(p1.x) * width
                    val by1 = sanitizeCoord(p1.y) * height
                    val bDist = hypot(bx1 - bx0, by1 - by0)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (bDist / scale) / dt
                    val targetW = computeWatercolorSegmentWidthPx(baseSize, scale, speed, p1.pressure)
                    val w1 = wcPrevWidthPx * 0.45f + targetW * 0.55f
                    val padBmp = max(max(wcPrevWidthPx, w1), wcStrokeWidthPx) * 2.4f + 2f
                    padX = padBmp * ratioX
                    padY = padBmp * ratioY
                }
                BrushTool.MARKER -> {
                    val padBmp = markerNibW * 2.2f + 2f
                    padX = padBmp * ratioX
                    padY = padBmp * ratioY
                }
                BrushTool.ERASER -> {
                    val bx0 = sanitizeCoord(p0.x) * width
                    val by0 = sanitizeCoord(p0.y) * height
                    val bx1 = sanitizeCoord(p1.x) * width
                    val by1 = sanitizeCoord(p1.y) * height
                    val bDist = hypot(bx1 - bx0, by1 - by0)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = ((bDist / scale) / dt).coerceIn(0f, ERASER_MAX_SPEED)
                    val targetW = computeEraserSegmentWidthPx(baseSize, scale, speed, p1.pressure)
                    val w1 = eraserPrevWidthPx * 0.45f + targetW * 0.55f
                    val padBmp = max(eraserPrevWidthPx, w1) * 0.7f + eraserBlurRadius * 2.5f + 2f
                    padX = padBmp * ratioX
                    padY = padBmp * ratioY
                }
                BrushTool.ROLLER -> {
                    if (initialDotDrawn) {
                        val sx = rollerLastX * ratioX
                        val sy = rollerLastY * ratioY
                        minX = min(minX, sx)
                        minY = min(minY, sy)
                        maxX = max(maxX, sx)
                        maxY = max(maxY, sy)
                    }
                    val padBmp = rollerStrokeWidthPx * 1.25f + 2f
                    padX = padBmp * ratioX
                    padY = padBmp * ratioY
                }
                else -> {
                    val pad = max(baseSize * max(ratioX, ratioY), 16f)
                    padX = pad
                    padY = pad
                }
            }

            outRect.set(
                (minX - padX).coerceIn(0f, viewWidth),
                (minY - padY).coerceIn(0f, viewHeight),
                (maxX + padX).coerceIn(0f, viewWidth),
                (maxY + padY).coerceIn(0f, viewHeight)
            )
            return !outRect.isEmpty
        }

        internal fun saveUnifiedTranslucentLayer(
            canvas: Canvas,
            bounds: RectF,
            layerPaint: Paint,
            paperBaseColorOverride: Int? = paperBaseColorArgb
        ): Int {
            return when (tool) {
                BrushTool.WATERCOLOR -> {
                    configureWatercolorCompositePaint(layerPaint, compositeAlpha, paperBaseColorOverride)
                    canvas.saveLayer(bounds, layerPaint)
                }
                BrushTool.MARKER -> {
                    configureMarkerCompositePaint(layerPaint, compositeAlpha, paperBaseColorOverride)
                    canvas.saveLayer(bounds, layerPaint)
                }
                else -> canvas.saveLayerAlpha(bounds, compositeAlpha)
            }
        }

        /**
         * Composites [wetBitmap] together with the optional live tail preview onto [canvas].
         * For translucent tools ([BrushTool.WATERCOLOR], [BrushTool.MARKER]), merges both into a
         * single offscreen layer bounded strictly to the union of the active stroke dirty region
         * and live tail preview (clamped to `[0, viewWidth] x [0, viewHeight]`) and applies
         * [compositeAlpha] once so the junction behind the pen tip never double-blends.
         */
        fun compositeWetInkAndTail(
            canvas: Canvas,
            wetBitmap: Bitmap?,
            wetHasContent: Boolean,
            rawPoints: List<StrokePoint>,
            viewWidth: Float,
            viewHeight: Float,
            bitmapPaint: Paint,
            destRect: RectF,
            includeTailPreview: Boolean,
            sourceInkBitmap: Bitmap? = null
        ) {
            if (!viewWidth.isFinite() || !viewHeight.isFinite() || viewWidth <= 0f || viewHeight <= 0f) return
            val hasValidBitmap = wetBitmap != null && !wetBitmap.isRecycled && wetHasContent
            val bmpW = if (hasValidBitmap) wetBitmap.width else 0
            val bmpH = if (hasValidBitmap) wetBitmap.height else 0

            val hasLocalStrokeBounds = computeCurrentStrokeBitmapBounds(compositeBmpBounds)
            compositeViewBounds.setEmpty()
            if (hasValidBitmap) {
                if (hasLocalStrokeBounds) {
                    val ratioX = viewWidth / width.coerceAtLeast(1f)
                    val ratioY = viewHeight / height.coerceAtLeast(1f)
                    compositeViewBounds.set(
                        (compositeBmpBounds.left * ratioX).coerceIn(0f, viewWidth),
                        (compositeBmpBounds.top * ratioY).coerceIn(0f, viewHeight),
                        (compositeBmpBounds.right * ratioX).coerceIn(0f, viewWidth),
                        (compositeBmpBounds.bottom * ratioY).coerceIn(0f, viewHeight)
                    )
                } else {
                    compositeViewBounds.set(0f, 0f, viewWidth, viewHeight)
                }
            }

            if (includeTailPreview && computeLiveTailViewBounds(rawPoints, viewWidth, viewHeight, compositeTailBounds)) {
                if (compositeViewBounds.isEmpty) {
                    compositeViewBounds.set(compositeTailBounds)
                } else {
                    compositeViewBounds.union(compositeTailBounds)
                }
            }

            if (compositeViewBounds.isEmpty) return

            // Snap source rect to integer bitmap pixels and project exact destRect to avoid subpixel drift.
            var hasSrcRect = false
            if (hasValidBitmap && bmpW > 0 && bmpH > 0) {
                val srcLeft = floor(compositeViewBounds.left * bmpW / viewWidth).toInt().coerceIn(0, bmpW)
                val srcTop = floor(compositeViewBounds.top * bmpH / viewHeight).toInt().coerceIn(0, bmpH)
                val srcRight = ceil(compositeViewBounds.right * bmpW / viewWidth).toInt().coerceIn(srcLeft, bmpW)
                val srcBottom = ceil(compositeViewBounds.bottom * bmpH / viewHeight).toInt().coerceIn(srcTop, bmpH)
                if (srcRight > srcLeft && srcBottom > srcTop) {
                    compositeSrcRect.set(srcLeft, srcTop, srcRight, srcBottom)
                    destRect.set(
                        srcLeft * viewWidth / bmpW,
                        srcTop * viewHeight / bmpH,
                        srcRight * viewWidth / bmpW,
                        srcBottom * viewHeight / bmpH
                    )
                    compositeViewBounds.union(destRect)
                    hasSrcRect = true
                }
            }
            compositeViewBounds.left = compositeViewBounds.left.coerceIn(0f, viewWidth)
            compositeViewBounds.top = compositeViewBounds.top.coerceIn(0f, viewHeight)
            compositeViewBounds.right = compositeViewBounds.right.coerceIn(compositeViewBounds.left, viewWidth)
            compositeViewBounds.bottom = compositeViewBounds.bottom.coerceIn(compositeViewBounds.top, viewHeight)
            if (compositeViewBounds.isEmpty) return

            if (usesUnifiedTranslucentComposite()) {
                val layerPaint = if (tool == BrushTool.MARKER) markerCompositeLayerPaint else wcCompositeLayerPaint
                val saveCount = saveUnifiedTranslucentLayer(canvas, compositeViewBounds, layerPaint)
                try {
                    if (hasSrcRect) {
                        bitmapPaint.alpha = 255
                        canvas.drawBitmap(wetBitmap!!, compositeSrcRect, destRect, bitmapPaint)
                    }
                    if (includeTailPreview) {
                        drawLiveTailPreview(
                            canvas = canvas,
                            rawPoints = rawPoints,
                            viewWidth = viewWidth,
                            viewHeight = viewHeight,
                            sourceInkBitmap = sourceInkBitmap,
                            applyCompositeAlpha = false
                        )
                    }
                } finally {
                    canvas.restoreToCount(saveCount)
                }
            } else {
                if (hasSrcRect) {
                    bitmapPaint.alpha = compositeAlpha
                    canvas.drawBitmap(wetBitmap!!, compositeSrcRect, destRect, bitmapPaint)
                }
                if (includeTailPreview) {
                    drawLiveTailPreview(
                        canvas = canvas,
                        rawPoints = rawPoints,
                        viewWidth = viewWidth,
                        viewHeight = viewHeight,
                        sourceInkBitmap = sourceInkBitmap,
                        applyCompositeAlpha = true
                    )
                }
            }
        }

        /**
         * Draws a non-mutating 1-segment live tail preview from the last finalized point to [rawPoints.last]
         * in view coordinates so the ink reaches the exact touch tip with zero lag and zero double-stamping
         * on [wetInkBitmap].
         *
         * When [applyCompositeAlpha] is false (used inside [compositeWetInkAndTail]), translucent tools
         * draw at full internal opacity so the caller's outer offscreen layer applies [compositeAlpha] once.
         */
        fun drawLiveTailPreview(
            canvas: Canvas,
            rawPoints: List<StrokePoint>,
            viewWidth: Float,
            viewHeight: Float,
            sourceInkBitmap: Bitmap? = null,
            applyCompositeAlpha: Boolean = true
        ) {
            if (!isActive || rawPoints.size < 2 || finalizedSmoothCount == 0) return
            if (!viewWidth.isFinite() || !viewHeight.isFinite() || viewWidth <= 0f || viewHeight <= 0f) return

            val p0 = smoothedPoints[finalizedSmoothCount - 1]
            val p1 = rawPoints.last()
            val vScale = (viewWidth / 1000f).coerceAtLeast(0.001f)
            val x0 = sanitizeCoord(p0.x) * viewWidth
            val y0 = sanitizeCoord(p0.y) * viewHeight
            val x1 = sanitizeCoord(p1.x) * viewWidth
            val y1 = sanitizeCoord(p1.y) * viewHeight
            val dist = hypot(x1 - x0, y1 - y0)
            if (tool != BrushTool.ERASER && tool != BrushTool.WATERCOLOR && tool != BrushTool.ROLLER && dist < 0.25f) return

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    val baseRadius = (baseSize * vScale * 0.55f).coerceAtLeast(1.1f)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (dist / vScale) / dt
                    val ratio = viewWidth / width.coerceAtLeast(1f)
                    val entryTaper = computeFountainPenEntryTaper(fpCumulativeDist * ratio, baseRadius, isSmartShape)
                    val targetRadius = computeFountainPenTargetRadius(baseRadius, speed, p1.pressure, entryTaper)
                    val r0 = prevWidth * ratio
                    val r1 = r0 * 0.52f + targetRadius * 0.48f
                    if (!isSmartShape && finalizedSmoothCount >= 2) {
                        val pPrev = smoothedPoints[finalizedSmoothCount - 2]
                        val prevX = sanitizeCoord(pPrev.x) * viewWidth
                        val prevY = sanitizeCoord(pPrev.y) * viewHeight
                        val m0x = (prevX + x0) * 0.5f
                        val m0y = (prevY + y0) * 0.5f
                        val m1x = (x0 + x1) * 0.5f
                        val m1y = (y0 + y1) * 0.5f
                        val rStartMid = fpPrevMidRadius * ratio
                        val rEndMid = (r0 + r1) * 0.5f
                        val arcLen = computeQuadraticBezierControlLength(m0x, m0y, x0, y0, m1x, m1y)
                        val quadSteps = computeFountainPenSteps(arcLen, rStartMid, rEndMid)
                        subdivideMidpointQuadraticBezier(
                            prevX = prevX, prevY = prevY,
                            currX = x0, currY = y0,
                            nextX = x1, nextY = y1,
                            r0 = rStartMid, r1 = rEndMid,
                            steps = quadSteps
                        ) { bx, by, br, _ ->
                            canvas.drawCircle(bx, by, br, reusablePaint)
                        }
                        val tailSteps = computeFountainPenSteps(dist * 0.5f, rEndMid, r1)
                        subdivideQuadraticBezier(
                            x0 = m1x, y0 = m1y,
                            cx = (m1x + x1) * 0.5f, cy = (m1y + y1) * 0.5f,
                            x1 = x1, y1 = y1,
                            r0 = rEndMid, r1 = r1,
                            steps = tailSteps
                        ) { bx, by, br, _ ->
                            canvas.drawCircle(bx, by, br, reusablePaint)
                        }
                    } else {
                        val steps = computeFountainPenSteps(dist, r0, r1)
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
                }
                BrushTool.PENCIL -> {
                    val baseSizePx = (baseSize * vScale * 0.66f).coerceAtLeast(1.4f)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (dist / vScale) / dt
                    val pressure = sanitizePressure(p0.pressure)
                    val tilt = sanitizeTilt(p0.tilt)
                    val orientDeg = computePencilTiltRotationDegrees(p0.orientation)
                    val tiltFactor = ((tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
                    val radiusX = baseSizePx * (0.62f + pressure * 0.68f) * (1f + tiltFactor * 2.45f)
                    val radiusY = baseSizePx * (0.52f + pressure * 0.56f) * (1f + tiltFactor * 0.52f)
                    val rawAlpha = computePencilAlpha(pressure, speed, tiltFactor, opacity)
                    reusablePaint.alpha = if (paperGrainEnabled) {
                        rawAlpha
                    } else {
                        (rawAlpha * SMOOTH_PENCIL_ALPHA_FACTOR).toInt().coerceIn(18, 220)
                    }
                    val tailRng = if (paperGrainEnabled && tiltFactor > 0.15f) {
                        Random(strokeSeed xor (finalizedSmoothCount * 0x9E3779B9.toInt()))
                    } else {
                        null
                    }
                    if (!isSmartShape && finalizedSmoothCount >= 2) {
                        val pPrev = smoothedPoints[finalizedSmoothCount - 2]
                        val prevX = sanitizeCoord(pPrev.x) * viewWidth
                        val prevY = sanitizeCoord(pPrev.y) * viewHeight
                        val m0x = (prevX + x0) * 0.5f
                        val m0y = (prevY + y0) * 0.5f
                        val m1x = (x0 + x1) * 0.5f
                        val m1y = (y0 + y1) * 0.5f
                        val arcLen = computeQuadraticBezierControlLength(m0x, m0y, x0, y0, m1x, m1y)
                        val quadSteps = computePencilStepCount(arcLen, baseSizePx, radiusX, radiusY, tiltFactor)
                        subdivideMidpointQuadraticBezier(
                            prevX = prevX, prevY = prevY,
                            currX = x0, currY = y0,
                            nextX = x1, nextY = y1,
                            r0 = radiusX, r1 = radiusX,
                            steps = quadSteps,
                            maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                            startStep = 1
                        ) { bx, by, _, _ ->
                            stampPencilSample(
                                canvas, bx, by, baseSizePx, radiusX, radiusY,
                                tiltFactor, orientDeg,
                                paperGrainEnabled, tailRng, reusablePaint, reusableRectF
                            )
                        }
                        val tailSteps = computePencilStepCount(dist * 0.5f, baseSizePx, radiusX, radiusY, tiltFactor)
                        subdivideQuadraticBezier(
                            x0 = m1x, y0 = m1y,
                            cx = (m1x + x1) * 0.5f, cy = (m1y + y1) * 0.5f,
                            x1 = x1, y1 = y1,
                            r0 = radiusX, r1 = radiusX,
                            steps = tailSteps,
                            maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                            startStep = 1
                        ) { bx, by, _, _ ->
                            stampPencilSample(
                                canvas, bx, by, baseSizePx, radiusX, radiusY,
                                tiltFactor, orientDeg,
                                paperGrainEnabled, tailRng, reusablePaint, reusableRectF
                            )
                        }
                    } else {
                        val steps = computePencilStepCount(dist, baseSizePx, radiusX, radiusY, tiltFactor)
                        for (s in 1..steps) {
                            val t = s.toFloat() / steps
                            val cx = x0 + (x1 - x0) * t
                            val cy = y0 + (y1 - y0) * t
                            stampPencilSample(
                                canvas, cx, cy, baseSizePx, radiusX, radiusY,
                                tiltFactor, orientDeg,
                                paperGrainEnabled, tailRng, reusablePaint, reusableRectF
                            )
                        }
                    }
                }
                BrushTool.MARKER -> {
                    val ratioX = viewWidth / width.coerceAtLeast(1f)
                    val ratioY = viewHeight / height.coerceAtLeast(1f)
                    val bx0 = sanitizeCoord(p0.x) * width
                    val by0 = sanitizeCoord(p0.y) * height
                    val bx1 = sanitizeCoord(p1.x) * width
                    val by1 = sanitizeCoord(p1.y) * height
                    val angle0 = markerChiselAngleRad
                    val angle1 = resolveMarkerChiselAngleRad(p1.orientation, bx1 - bx0, by1 - by0, angle0)
                    val u0x = cos(angle0)
                    val u0y = sin(angle0)
                    val v0x = -u0y
                    val v0y = u0x
                    val u1x = cos(angle1)
                    val u1y = sin(angle1)
                    val v1x = -u1y
                    val v1y = u1x
                    reusablePath.reset()
                    markerTailCorePath.reset()
                    appendMarkerSegmentToPaths(
                        reusablePath,
                        markerTailCorePath,
                        bx0, by0, p0.pressure,
                        bx1, by1, p1.pressure,
                        markerNibW,
                        markerNibH,
                        u0x, u0y, v0x, v0y,
                        u1x, u1y, v1x, v1y
                    )
                    val pad = markerNibW * 2.2f
                    dirtyRect.set(
                        (min(bx0, bx1) - pad).coerceAtLeast(0f),
                        (min(by0, by1) - pad).coerceAtLeast(0f),
                        (max(bx0, bx1) + pad).coerceAtMost(width),
                        (max(by0, by1) + pad).coerceAtMost(height)
                    )
                    canvas.save()
                    canvas.scale(ratioX, ratioY)
                    if (applyCompositeAlpha) {
                        drawMarkerPathsUnified(
                            canvas,
                            reusablePath,
                            markerTailCorePath,
                            dirtyRect,
                            markerLayerAlpha,
                            reusablePaint,
                            markerCorePaint,
                            paperBaseColorArgb = paperBaseColorArgb,
                            compositeLayerPaint = markerCompositeLayerPaint
                        )
                    } else {
                        canvas.drawPath(reusablePath, reusablePaint)
                        canvas.drawPath(markerTailCorePath, markerCorePaint)
                    }
                    canvas.restore()
                }
                BrushTool.WATERCOLOR -> {
                    val ratioX = viewWidth / width.coerceAtLeast(1f)
                    val ratioY = viewHeight / height.coerceAtLeast(1f)
                    val bx0 = sanitizeCoord(p0.x) * width
                    val by0 = sanitizeCoord(p0.y) * height
                    val bx1 = sanitizeCoord(p1.x) * width
                    val by1 = sanitizeCoord(p1.y) * height
                    val bDist = hypot(bx1 - bx0, by1 - by0)
                    if (bDist < 0.25f) return

                    val speed = computeWatercolorSegmentSpeed(p0, p1, bDist, scale)
                    val targetW = computeWatercolorSegmentWidthPx(baseSize, scale, speed, p1.pressure)
                    val w0 = wcPrevWidthPx
                    val w1 = w0 * 0.45f + targetW * 0.55f
                    val r0 = w0 * 0.5f
                    val r1 = w1 * 0.5f

                    val tailTargetConc = computeWatercolorSegmentConcentration(speed, p1.pressure)
                    val tailConc = wcPrevConcentration * WC_CONCENTRATION_SMOOTHING_PREV +
                        tailTargetConc * WC_CONCENTRATION_SMOOTHING_CURR
                    val tailBucket = quantizeWatercolorConcentrationBucket(tailConc)

                    val includeStartCap = !initialDotDrawn
                    buildWatercolorTailPassPath(wcTailHaloPath, bx0, by0, r0 * WC_HALO_RADIUS_RATIO, bx1, by1, r1 * WC_HALO_RADIUS_RATIO, includeStartCap)
                    buildWatercolorTailPassPath(wcTailEdgePath, bx0, by0, r0 * WC_EDGE_RADIUS_RATIO, bx1, by1, r1 * WC_EDGE_RADIUS_RATIO, includeStartCap)
                    buildWatercolorTailPassPath(wcTailCorePath, bx0, by0, r0 * WC_CORE_RADIUS_RATIO, bx1, by1, r1 * WC_CORE_RADIUS_RATIO, includeStartCap)
                    buildWatercolorTailPassPath(wcTailGrainPath, bx0, by0, r0 * WC_GRAIN_RADIUS_RATIO, bx1, by1, r1 * WC_GRAIN_RADIUS_RATIO, includeStartCap)

                    val haloClipOut: Path?
                    val edgeAndCoreClipOut: Path?
                    val grainClipOut: Path?
                    if (!includeStartCap) {
                        buildWatercolorTailCapClipPath(wcTailHaloCapClipPath, bx0, by0, r0 * WC_HALO_RADIUS_RATIO)
                        // Clip both edge and core at committed edge boundary r0 * WC_EDGE_RADIUS_RATIO so the tail
                        // never double-blends over the committed wet-ink endcap capillary ring at p0.
                        buildWatercolorTailCapClipPath(wcTailEdgeCapClipPath, bx0, by0, r0 * WC_EDGE_RADIUS_RATIO)
                        buildWatercolorTailCapClipPath(wcTailGrainCapClipPath, bx0, by0, r0 * WC_GRAIN_RADIUS_RATIO)
                        haloClipOut = wcTailHaloCapClipPath
                        edgeAndCoreClipOut = wcTailEdgeCapClipPath
                        grainClipOut = wcTailGrainCapClipPath
                    } else {
                        haloClipOut = null
                        edgeAndCoreClipOut = null
                        grainClipOut = null
                    }

                    val pad = max(w0, w1) * 2.4f
                    dirtyRect.set(
                        (min(bx0, bx1) - pad).coerceAtLeast(0f),
                        (min(by0, by1) - pad).coerceAtLeast(0f),
                        (max(bx0, bx1) + pad).coerceAtMost(width),
                        (max(by0, by1) + pad).coerceAtMost(height)
                    )
                    val origHaloAlpha = wcHaloPaint.alpha
                    val origEdgeAlpha = wcEdgePaint.alpha
                    val origCoreAlpha = wcCorePaint.alpha
                    val origGrainAlpha = wcGrainPaint.alpha
                    wcHaloPaint.alpha = computeWatercolorChannelDeltaAlpha(WC_HALO_ALPHA, tailBucket, -1)
                    wcEdgePaint.alpha = computeWatercolorChannelDeltaAlpha(WC_EDGE_ALPHA, tailBucket, -1)
                    wcCorePaint.alpha = computeWatercolorChannelDeltaAlpha(WC_CORE_ALPHA, tailBucket, -1)
                    wcGrainPaint.alpha = computeWatercolorChannelDeltaAlpha(WC_GRAIN_ALPHA, tailBucket, -1)

                    canvas.save()
                    canvas.scale(ratioX, ratioY)
                    try {
                        drawWatercolorLayeredPaths(
                            canvas = canvas,
                            haloPath = wcTailHaloPath,
                            edgePath = wcTailEdgePath,
                            corePath = wcTailCorePath,
                            grainPath = wcTailGrainPath,
                            bounds = if (applyCompositeAlpha) dirtyRect else null,
                            washAlpha = if (applyCompositeAlpha) wcWashAlpha else null,
                            blurBaseWidthPx = wcStrokeWidthPx,
                            haloPaint = wcHaloPaint,
                            edgePaint = wcEdgePaint,
                            corePaint = wcCorePaint,
                            grainPaint = wcGrainPaint,
                            haloBlur = wcHaloBlur,
                            edgeBlur = wcEdgeBlur,
                            coreBlur = wcCoreBlur,
                            includeGrainPass = paperGrainEnabled,
                            paperBaseColorArgb = paperBaseColorArgb,
                            compositeLayerPaint = wcCompositeLayerPaint,
                            haloClipOutPath = haloClipOut,
                            edgeClipOutPath = edgeAndCoreClipOut,
                            coreClipOutPath = edgeAndCoreClipOut,
                            grainClipOutPath = grainClipOut
                        )
                    } finally {
                        canvas.restore()
                        wcHaloPaint.alpha = origHaloAlpha
                        wcEdgePaint.alpha = origEdgeAlpha
                        wcCorePaint.alpha = origCoreAlpha
                        wcGrainPaint.alpha = origGrainAlpha
                    }
                }
                BrushTool.SMUDGE -> {
                    if (sourceInkBitmap == null || sourceInkBitmap.isRecycled) return
                    val baseR = computeSmudgeBaseRadiusPx(baseSize, vScale)
                    smudgePatchKernel.drawTailPreview(
                        canvas = canvas,
                        x0 = x0,
                        y0 = y0,
                        x1 = x1,
                        y1 = y1,
                        pressure0 = p0.pressure,
                        pressure1 = p1.pressure,
                        baseRadius = baseR,
                        scale = vScale,
                        paperGrainEnabled = paperGrainEnabled
                    )
                }
                BrushTool.ERASER -> {
                    val ratioX = viewWidth / width.coerceAtLeast(1f)
                    val bx0 = sanitizeCoord(p0.x) * width
                    val by0 = sanitizeCoord(p0.y) * height
                    val bx1 = sanitizeCoord(p1.x) * width
                    val by1 = sanitizeCoord(p1.y) * height
                    val bDist = hypot(bx1 - bx0, by1 - by0)
                    if (bDist < 0.25f) return

                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = ((bDist / scale) / dt).coerceIn(0f, ERASER_MAX_SPEED)
                    val w0View = eraserPrevWidthPx * ratioX
                    val targetWView = computeEraserSegmentWidthPx(baseSize, vScale, speed, p1.pressure)
                    val w1View = w0View * 0.45f + targetWView * 0.55f

                    val avgPressure = if (pressureCount > 0) {
                        (pressureSum / pressureCount).coerceIn(0.25f, 1f)
                    } else {
                        sanitizePressure(p1.pressure).coerceIn(0.25f, 1f)
                    }
                    val blurBaseWidthPx = computeEraserWidthPx(baseSize, vScale, avgPressure)
                    val segMinDiameterViewPx = min(w0View, w1View)
                    val trackedMinDiameterViewPx = if (eraserMinWidthPx.isFinite() && eraserMinWidthPx > 0f) {
                        eraserMinWidthPx * ratioX
                    } else {
                        segMinDiameterViewPx
                    }
                    val tailMinDiameterViewPx = min(trackedMinDiameterViewPx, segMinDiameterViewPx)
                    eraserTailPaint.style = Paint.Style.FILL
                    val allowTailBlur = isSoftEraser && isBlurMaskFilterSupported(canvas)
                    if (allowTailBlur) {
                        val targetTailBlurRadius = computeSoftEraserBlurRadiusPx(blurBaseWidthPx, tailMinDiameterViewPx)
                        if (!eraserTailCachedSoft ||
                            eraserTailCachedBlurRadiusPx < 0f ||
                            eraserTailPaint.maskFilter == null ||
                            abs(targetTailBlurRadius - eraserTailCachedBlurRadiusPx) > 0.25f
                        ) {
                            eraserTailCachedBlurRadiusPx = targetTailBlurRadius
                            eraserTailCachedSoft = true
                            eraserTailPaint.maskFilter = BlurMaskFilter(
                                targetTailBlurRadius,
                                BlurMaskFilter.Blur.NORMAL
                            )
                        }
                    } else if (eraserTailPaint.maskFilter != null || eraserTailCachedSoft) {
                        eraserTailPaint.maskFilter = null
                        eraserTailCachedSoft = false
                        eraserTailCachedBlurRadiusPx = -1f
                    }

                    reusablePath.reset()
                    appendVariableWidthCapsule(
                        path = reusablePath,
                        x0 = x0,
                        y0 = y0,
                        r0 = w0View * 0.5f,
                        x1 = x1,
                        y1 = y1,
                        r1 = w1View * 0.5f,
                        includeStartCap = !initialDotDrawn
                    )
                    canvas.drawPath(reusablePath, eraserTailPaint)
                }
                BrushTool.ROLLER -> {
                    val ratioX = viewWidth / width.coerceAtLeast(1f)
                    val ratioY = viewHeight / height.coerceAtLeast(1f)
                    val bx0 = sanitizeCoord(p0.x) * width
                    val by0 = sanitizeCoord(p0.y) * height
                    val bx1 = sanitizeCoord(p1.x) * width
                    val by1 = sanitizeCoord(p1.y) * height
                    val startX = if (initialDotDrawn) rollerLastX else bx0
                    val startY = if (initialDotDrawn) rollerLastY else by0
                    if (hypot(bx0 - startX, by0 - startY) + hypot(bx1 - bx0, by1 - by0) < 0.25f) return

                    reusablePath.reset()
                    reusablePath.moveTo(startX, startY)
                    if (finalizedSmoothCount >= 2) {
                        reusablePath.quadTo(bx0, by0, (bx0 + bx1) * 0.5f, (by0 + by1) * 0.5f)
                        reusablePath.lineTo(bx1, by1)
                    } else {
                        reusablePath.lineTo(bx1, by1)
                    }
                    canvas.save()
                    canvas.scale(ratioX, ratioY)
                    rollerPaint.style = Paint.Style.STROKE
                    canvas.drawPath(reusablePath, rollerPaint)
                    canvas.restore()
                }
                else -> Unit
            }
        }

        private fun includeFillBounds(x: Float, y: Float) {
            if (!fillHasBounds) {
                fillOpenBounds.set(x, y, x, y)
                fillHasBounds = true
            } else {
                if (x < fillOpenBounds.left) fillOpenBounds.left = x
                if (y < fillOpenBounds.top) fillOpenBounds.top = y
                if (x > fillOpenBounds.right) fillOpenBounds.right = x
                if (y > fillOpenBounds.bottom) fillOpenBounds.bottom = y
            }
        }

        private fun queueFillGeometry(rawPoints: List<StrokePoint>) {
            val segEnd = (finalizedSmoothCount - 1).coerceAtLeast(0)
            if (nextSegmentIndex < segEnd) {
                totalSegmentsProcessed += (segEnd - nextSegmentIndex)
                nextSegmentIndex = segEnd
            }

            fillRawPointCount = rawPoints.size
            fillLastRawPoint = rawPoints.lastOrNull()
            if (finalizedSmoothCount == 0) return

            if (!fillOpenInitialized) {
                val p0 = smoothedPoints[0]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                fillOpenPath.reset()
                fillOpenPath.moveTo(x0, y0)
                includeFillBounds(x0, y0)
                fillOpenInitialized = true
                fillNextQuadIndex = 1
            }

            // Append only immutable interior quadratic segments (i < count - 2) in O(ΔP).
            val openQuadEnd = (fillRawPointCount - 2).coerceAtMost(finalizedSmoothCount - 1).coerceAtLeast(1)
            while (fillNextQuadIndex < openQuadEnd) {
                val i = fillNextQuadIndex
                val prev = smoothedPoints[i]
                val next = smoothedPoints[i + 1]
                val prevX = sanitizeCoord(prev.x) * width
                val prevY = sanitizeCoord(prev.y) * height
                val nextX = sanitizeCoord(next.x) * width
                val nextY = sanitizeCoord(next.y) * height
                val midX = (prevX + nextX) * 0.5f
                val midY = (prevY + nextY) * 0.5f
                fillOpenPath.quadTo(prevX, prevY, midX, midY)
                includeFillBounds(prevX, prevY)
                includeFillBounds(midX, midY)
                fillNextQuadIndex++
            }
            hasPendingWork = true
        }

        private fun flushFill(canvas: Canvas) {
            val count = fillRawPointCount
            val last = fillLastRawPoint
            if (count < 3 || finalizedSmoothCount < count - 1 || last == null || !fillOpenInitialized) {
                if (!fillPrevDirtyRect.isEmpty) {
                    val clearSave = canvas.save()
                    canvas.clipRect(fillPrevDirtyRect)
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    canvas.restoreToCount(clearSave)
                    totalDirtyPixelsCleared += (fillPrevDirtyRect.width().toLong() * fillPrevDirtyRect.height().toLong())
                    fillPrevDirtyRect.setEmpty()
                }
                return
            }

            val prev = smoothedPoints[count - 2]
            val prevX = sanitizeCoord(prev.x) * width
            val prevY = sanitizeCoord(prev.y) * height
            val lastX = sanitizeCoord(last.x) * width
            val lastY = sanitizeCoord(last.y) * height

            reusablePath.set(fillOpenPath)
            reusablePath.quadTo(prevX, prevY, (prevX + lastX) * 0.5f, (prevY + lastY) * 0.5f)
            reusablePath.lineTo(lastX, lastY)
            reusablePath.close()

            val pad = 4f
            dirtyRect.set(
                (min(fillOpenBounds.left, min(prevX, lastX)) - pad).coerceAtLeast(0f),
                (min(fillOpenBounds.top, min(prevY, lastY)) - pad).coerceAtLeast(0f),
                (max(fillOpenBounds.right, max(prevX, lastX)) + pad).coerceAtMost(width),
                (max(fillOpenBounds.bottom, max(prevY, lastY)) + pad).coerceAtMost(height)
            )
            reusableRectF.set(dirtyRect)
            if (!fillPrevDirtyRect.isEmpty) {
                reusableRectF.union(fillPrevDirtyRect)
            }
            val clearSave = canvas.save()
            canvas.clipRect(reusableRectF)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.restoreToCount(clearSave)
            totalDirtyPixelsCleared += (reusableRectF.width().toLong() * reusableRectF.height().toLong())

            val drawSave = canvas.save()
            canvas.clipRect(dirtyRect)
            canvas.drawPath(reusablePath, reusablePaint)
            canvas.restoreToCount(drawSave)
            fillPrevDirtyRect.set(dirtyRect)
        }

        private fun updateRollerWidth(avgPressureRaw: Float, forceRebuild: Boolean = false) {
            val widthPx = computeRollerWidthPx(baseSize, scale, avgPressureRaw)
            if (rollerCachedWidthPx < 0f) {
                rollerCachedWidthPx = widthPx
                rollerStrokeWidthPx = widthPx
                rollerPaint.strokeWidth = widthPx
                return
            }
            val delta = abs(widthPx - rollerCachedWidthPx)
            val minThreshold = max(1.5f, rollerCachedWidthPx * 0.06f)
            val intervalElapsed = (totalFlushCount - rollerLastRebuildFlushCount) >= PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
            if ((forceRebuild && delta > 0.5f) || (delta >= minThreshold && intervalElapsed)) {
                rollerCachedWidthPx = widthPx
                rollerStrokeWidthPx = widthPx
                rollerPaint.strokeWidth = widthPx
                if (rollerHasBounds) {
                    pendingFullRedraw = true
                    hasPendingWork = true
                }
            }
        }

        private fun includeRollerBounds(x: Float, y: Float) {
            if (!rollerHasBounds) {
                rollerStrokeBounds.set(x, y, x, y)
                rollerHasBounds = true
            } else {
                if (x < rollerStrokeBounds.left) rollerStrokeBounds.left = x
                if (y < rollerStrokeBounds.top) rollerStrokeBounds.top = y
                if (x > rollerStrokeBounds.right) rollerStrokeBounds.right = x
                if (y > rollerStrokeBounds.bottom) rollerStrokeBounds.bottom = y
            }
        }

        private fun queueRollerGeometry(includeTail: Boolean) {
            if (finalizedSmoothCount == 0) return

            if (!initialDotDrawn) {
                val p0 = smoothedPoints[0]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                rollerLastX = x0
                rollerLastY = y0
                rollerNextQuadIndex = 1
                rollerFullPath.reset()
                rollerFullPath.moveTo(x0, y0)
                includeRollerBounds(x0, y0)
                val pad = rollerStrokeWidthPx * 1.25f
                unionPendingDirtyRect(x0 - pad, y0 - pad, x0 + pad, y0 + pad)
                initialDotDrawn = true
                hasPendingWork = true
            }

            val quadEnd = finalizedSmoothCount - 1
            while (rollerNextQuadIndex < quadEnd) {
                val i = rollerNextQuadIndex
                val ctrlX = sanitizeCoord(smoothedPoints[i].x) * width
                val ctrlY = sanitizeCoord(smoothedPoints[i].y) * height
                val nextX = sanitizeCoord(smoothedPoints[i + 1].x) * width
                val nextY = sanitizeCoord(smoothedPoints[i + 1].y) * height
                val midX = (ctrlX + nextX) * 0.5f
                val midY = (ctrlY + nextY) * 0.5f

                val segStartX = rollerLastX
                val segStartY = rollerLastY
                rollerFullPath.quadTo(ctrlX, ctrlY, midX, midY)
                includeRollerBounds(ctrlX, ctrlY)
                includeRollerBounds(midX, midY)

                val pad = rollerStrokeWidthPx * 1.25f
                unionPendingDirtyRect(
                    min(segStartX, min(ctrlX, midX)) - pad,
                    min(segStartY, min(ctrlY, midY)) - pad,
                    max(segStartX, max(ctrlX, midX)) + pad,
                    max(segStartY, max(ctrlY, midY)) + pad
                )

                rollerLastX = midX
                rollerLastY = midY
                rollerNextQuadIndex++
                totalSegmentsProcessed++
                hasPendingWork = true
            }

            if (includeTail && !rollerTailAppended && finalizedSmoothCount >= 2) {
                val last = smoothedPoints[finalizedSmoothCount - 1]
                val lx = sanitizeCoord(last.x) * width
                val ly = sanitizeCoord(last.y) * height
                val segStartX = rollerLastX
                val segStartY = rollerLastY
                rollerFullPath.lineTo(lx, ly)
                includeRollerBounds(lx, ly)
                val pad = rollerStrokeWidthPx * 1.25f
                unionPendingDirtyRect(
                    min(segStartX, lx) - pad,
                    min(segStartY, ly) - pad,
                    max(segStartX, lx) + pad,
                    max(segStartY, ly) + pad
                )
                rollerLastX = lx
                rollerLastY = ly
                rollerTailAppended = true
                totalSegmentsProcessed++
                hasPendingWork = true
            }
        }

        private fun flushRoller(canvas: Canvas) {
            if (!rollerHasBounds) return
            val isOpaque = rollerPaint.alpha >= 255
            if (isOpaque && !pendingFullRedraw) {
                // Fast incremental path (like appendEraser): draw only newly appended quad segments
                // into their local clip rect without clearing or redrawing rollerFullPath.
                val pad = rollerStrokeWidthPx * 1.25f
                if (!rollerRenderedDot && initialDotDrawn) {
                    val p0 = smoothedPoints[0]
                    val x0 = sanitizeCoord(p0.x) * width
                    val y0 = sanitizeCoord(p0.y) * height
                    rollerRenderedLastX = x0
                    rollerRenderedLastY = y0
                    rollerRenderedQuadIndex = 1
                    rollerRenderedDot = true
                    dirtyRect.set(
                        (x0 - pad).coerceAtLeast(0f),
                        (y0 - pad).coerceAtLeast(0f),
                        (x0 + pad).coerceAtMost(width),
                        (y0 + pad).coerceAtMost(height)
                    )
                    val dotSave = canvas.save()
                    canvas.clipRect(dirtyRect)
                    rollerPaint.style = Paint.Style.FILL
                    canvas.drawCircle(x0, y0, rollerStrokeWidthPx * 0.5f, rollerPaint)
                    rollerPaint.style = Paint.Style.STROKE
                    canvas.restoreToCount(dotSave)
                    if (rollerPrevDirtyRect.isEmpty) {
                        rollerPrevDirtyRect.set(dirtyRect)
                    } else {
                        rollerPrevDirtyRect.union(dirtyRect)
                    }
                }

                var hasNewPath = false
                var minX = Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE

                while (rollerRenderedQuadIndex < rollerNextQuadIndex) {
                    val i = rollerRenderedQuadIndex
                    val ctrlX = sanitizeCoord(smoothedPoints[i].x) * width
                    val ctrlY = sanitizeCoord(smoothedPoints[i].y) * height
                    val nextX = sanitizeCoord(smoothedPoints[i + 1].x) * width
                    val nextY = sanitizeCoord(smoothedPoints[i + 1].y) * height
                    val midX = (ctrlX + nextX) * 0.5f
                    val midY = (ctrlY + nextY) * 0.5f
                    if (!hasNewPath) {
                        reusablePath.reset()
                        reusablePath.moveTo(rollerRenderedLastX, rollerRenderedLastY)
                        minX = rollerRenderedLastX
                        maxX = rollerRenderedLastX
                        minY = rollerRenderedLastY
                        maxY = rollerRenderedLastY
                        hasNewPath = true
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
                    rollerRenderedLastX = midX
                    rollerRenderedLastY = midY
                    rollerRenderedQuadIndex++
                }

                if (rollerTailAppended && !rollerRenderedTail && finalizedSmoothCount >= 2) {
                    val last = smoothedPoints[finalizedSmoothCount - 1]
                    val lx = sanitizeCoord(last.x) * width
                    val ly = sanitizeCoord(last.y) * height
                    if (!hasNewPath) {
                        reusablePath.reset()
                        reusablePath.moveTo(rollerRenderedLastX, rollerRenderedLastY)
                        minX = rollerRenderedLastX
                        maxX = rollerRenderedLastX
                        minY = rollerRenderedLastY
                        maxY = rollerRenderedLastY
                        hasNewPath = true
                    }
                    reusablePath.lineTo(lx, ly)
                    if (lx < minX) minX = lx
                    if (ly < minY) minY = ly
                    if (lx > maxX) maxX = lx
                    if (ly > maxY) maxY = ly
                    rollerRenderedLastX = lx
                    rollerRenderedLastY = ly
                    rollerRenderedTail = true
                }

                if (hasNewPath) {
                    dirtyRect.set(
                        (minX - pad).coerceAtLeast(0f),
                        (minY - pad).coerceAtLeast(0f),
                        (maxX + pad).coerceAtMost(width),
                        (maxY + pad).coerceAtMost(height)
                    )
                    val drawSave = canvas.save()
                    canvas.clipRect(dirtyRect)
                    rollerPaint.style = Paint.Style.STROKE
                    canvas.drawPath(reusablePath, rollerPaint)
                    canvas.restoreToCount(drawSave)
                    if (rollerPrevDirtyRect.isEmpty) {
                        rollerPrevDirtyRect.set(dirtyRect)
                    } else {
                        rollerPrevDirtyRect.union(dirtyRect)
                    }
                }
                return
            }

            // Bounded full redraw when translucent roller or average-pressure width crossed threshold
            val pad = rollerStrokeWidthPx * 1.25f
            dirtyRect.set(
                (rollerStrokeBounds.left - pad).coerceAtLeast(0f),
                (rollerStrokeBounds.top - pad).coerceAtLeast(0f),
                (rollerStrokeBounds.right + pad).coerceAtMost(width),
                (rollerStrokeBounds.bottom + pad).coerceAtMost(height)
            )
            reusableRectF.set(dirtyRect)
            if (!rollerPrevDirtyRect.isEmpty) {
                reusableRectF.union(rollerPrevDirtyRect)
            }
            val clearSave = canvas.save()
            canvas.clipRect(reusableRectF)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.restoreToCount(clearSave)
            totalDirtyPixelsCleared += (reusableRectF.width().toLong() * reusableRectF.height().toLong())

            val drawSave = canvas.save()
            canvas.clipRect(dirtyRect)
            if (rollerNextQuadIndex == 1 && !rollerTailAppended) {
                rollerPaint.style = Paint.Style.FILL
                canvas.drawCircle(rollerLastX, rollerLastY, rollerStrokeWidthPx * 0.5f, rollerPaint)
                rollerPaint.style = Paint.Style.STROKE
            } else {
                rollerPaint.style = Paint.Style.STROKE
                canvas.drawPath(rollerFullPath, rollerPaint)
            }
            canvas.restoreToCount(drawSave)
            rollerPrevDirtyRect.set(dirtyRect)
            rollerRenderedDot = initialDotDrawn
            rollerRenderedQuadIndex = rollerNextQuadIndex
            rollerRenderedLastX = rollerLastX
            rollerRenderedLastY = rollerLastY
            rollerRenderedTail = rollerTailAppended
            rollerLastRebuildFlushCount = totalFlushCount
        }

        private fun updateEraserWidth(avgPressureRaw: Float, canvas: Canvas? = null) {
            val widthPx = computeEraserWidthPx(baseSize, scale, avgPressureRaw)
            eraserStrokeWidthPx = widthPx
            val allowBlur = isSoftEraser && (canvas == null || isBlurMaskFilterSupported(canvas))
            if (allowBlur) {
                val referenceDiameterPx = if (eraserMinWidthPx.isFinite() && eraserMinWidthPx > 0f) {
                    eraserMinWidthPx
                } else {
                    widthPx
                }
                val targetBlurRadius = computeSoftEraserBlurRadiusPx(widthPx, referenceDiameterPx)
                if (eraserCachedBlurRadiusPx < 0f ||
                    eraserMaskPaint.maskFilter == null ||
                    abs(targetBlurRadius - eraserCachedBlurRadiusPx) > 0.25f
                ) {
                    eraserCachedBlurRadiusPx = targetBlurRadius
                    eraserBlurRadius = targetBlurRadius
                    eraserMaskPaint.maskFilter = BlurMaskFilter(targetBlurRadius, BlurMaskFilter.Blur.NORMAL)
                }
            } else {
                if (eraserMaskPaint.maskFilter != null) {
                    eraserMaskPaint.maskFilter = null
                }
                eraserBlurRadius = 0f
                eraserCachedBlurRadiusPx = -1f
            }
        }

        private fun updateWatercolorWidthAndAlpha(avgPressureRaw: Float, forceRebuild: Boolean = false) {
            val widthPx = computeWatercolorWidthPx(baseSize, scale, avgPressureRaw)
            wcStrokeWidthPx = widthPx
            wcWashAlpha = computeWatercolorOuterCompositeAlpha(opacity)
            compositeAlpha = wcWashAlpha
            if (wcCachedWidthPx < 0f) {
                wcCachedWidthPx = widthPx
                wcBlurRadiusHalo = max(2f, widthPx * 0.26f)
                wcHaloBlur = BlurMaskFilter(wcBlurRadiusHalo, BlurMaskFilter.Blur.NORMAL)
                wcEdgeBlur = BlurMaskFilter(max(1.4f, widthPx * 0.065f), BlurMaskFilter.Blur.NORMAL)
                wcCoreBlur = BlurMaskFilter(max(1.5f, widthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
                return
            }
            val delta = abs(widthPx - wcCachedWidthPx)
            val minThreshold = max(2.0f, wcCachedWidthPx * 0.08f)
            val intervalElapsed = (totalFlushCount - wcLastBlurRebuildFlushCount) >= PRESSURE_REBUILD_MIN_FLUSH_INTERVAL
            if ((forceRebuild && delta > 1.0f) || (delta >= minThreshold && intervalElapsed)) {
                wcCachedWidthPx = widthPx
                wcBlurRadiusHalo = max(2f, widthPx * 0.26f)
                wcHaloBlur = BlurMaskFilter(wcBlurRadiusHalo, BlurMaskFilter.Blur.NORMAL)
                wcEdgeBlur = BlurMaskFilter(max(1.4f, widthPx * 0.065f), BlurMaskFilter.Blur.NORMAL)
                wcCoreBlur = BlurMaskFilter(max(1.5f, widthPx * 0.14f), BlurMaskFilter.Blur.NORMAL)
                if (wcHasBounds) {
                    pendingFullRedraw = true
                    hasPendingWork = true
                }
            }
        }

        private fun includeFountainPenBounds(x: Float, y: Float, radius: Float) {
            if (radius > fpMaxRadiusPx) fpMaxRadiusPx = radius
            if (!fpHasBounds) {
                fpStrokeBounds.set(x, y, x, y)
                fpHasBounds = true
            } else {
                if (x < fpStrokeBounds.left) fpStrokeBounds.left = x
                if (y < fpStrokeBounds.top) fpStrokeBounds.top = y
                if (x > fpStrokeBounds.right) fpStrokeBounds.right = x
                if (y > fpStrokeBounds.bottom) fpStrokeBounds.bottom = y
            }
        }

        private fun appendFountainPen(canvas: Canvas, includeTail: Boolean) {
            if (finalizedSmoothCount == 0) return
            val baseRadius = (baseSize * scale * 0.55f).coerceAtLeast(1.1f)

            // Single-point dot is ONLY drawn once finalized as a single-point tap on lift-up,
            // matching drawFountainPen 1:1 (multi-point strokes start cleanly at baseRadius * 0.40f).
            if (finalizedSmoothCount == 1) {
                if (includeTail && !initialDotDrawn) {
                    val p = smoothedPoints[0]
                    drawFountainPenSingleDot(canvas, p, width, height, baseRadius, reusablePaint)
                    includeFountainPenBounds(
                        sanitizeCoord(p.x) * width,
                        sanitizeCoord(p.y) * height,
                        baseRadius * 1.4f
                    )
                    initialDotDrawn = true
                }
                return
            }

            val segEnd = finalizedSmoothCount - 1
            if (includeTail && !isSmartShape) {
                // On lift-up, re-render smoothedPoints with the exact shared exit-taper distance kernel
                // so the wet-ink final frame matches dry-ink drawFountainPen pixel-for-pixel.
                for (i in nextSegmentIndex until segEnd) {
                    val p0 = smoothedPoints[i]
                    val p1 = smoothedPoints[i + 1]
                    includeFountainPenBounds(sanitizeCoord(p0.x) * width, sanitizeCoord(p0.y) * height, fpMaxRadiusPx)
                    includeFountainPenBounds(sanitizeCoord(p1.x) * width, sanitizeCoord(p1.y) * height, fpMaxRadiusPx)
                }
                if (fpHasBounds) {
                    val pad = fpMaxRadiusPx + 4f
                    dirtyRect.set(
                        (fpStrokeBounds.left - pad).coerceAtLeast(0f),
                        (fpStrokeBounds.top - pad).coerceAtLeast(0f),
                        (fpStrokeBounds.right + pad).coerceAtMost(width),
                        (fpStrokeBounds.bottom + pad).coerceAtMost(height)
                    )
                    val clearSave = canvas.save()
                    canvas.clipRect(dirtyRect)
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    canvas.restoreToCount(clearSave)
                }
                val (finalPrevWidth, finalTotalDist) = drawFountainPenMultiPoint(
                    canvas = canvas,
                    pts = smoothedPoints,
                    width = width,
                    height = height,
                    scale = scale,
                    baseRadius = baseRadius,
                    isSmartShape = isSmartShape,
                    paint = reusablePaint
                )
                prevWidth = finalPrevWidth
                fpCumulativeDist = finalTotalDist
                val newSegs = (segEnd - nextSegmentIndex).coerceAtLeast(0)
                nextSegmentIndex = segEnd
                totalSegmentsProcessed += newSegs
                return
            }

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

                val entryTaper = computeFountainPenEntryTaper(fpCumulativeDist, baseRadius, isSmartShape)
                val targetRadius = computeFountainPenTargetRadius(baseRadius, speed, p1.pressure, entryTaper)
                val r0 = prevWidth
                val r1 = prevWidth * 0.52f + targetRadius * 0.48f
                prevWidth = r1

                includeFountainPenBounds(x0, y0, max(r0, r1))
                includeFountainPenBounds(x1, y1, max(r0, r1))

                if (isSmartShape) {
                    val steps = computeFountainPenSteps(dist, r0, r1)
                    for (s in 0..steps) {
                        val t = s.toFloat() / steps
                        val cx = x0 + (x1 - x0) * t
                        val cy = y0 + (y1 - y0) * t
                        val cr = r0 + (r1 - r0) * t
                        canvas.drawCircle(cx, cy, cr, reusablePaint)
                    }
                } else {
                    val rMid = (r0 + r1) * 0.5f
                    if (i == 0) {
                        // Head half-segment: pts[0] -> mid(pts[0], pts[1])
                        val m0x = (x0 + x1) * 0.5f
                        val m0y = (y0 + y1) * 0.5f
                        val headSteps = computeFountainPenSteps(dist * 0.5f, r0, rMid)
                        subdivideQuadraticBezier(
                            x0 = x0, y0 = y0,
                            cx = (x0 + m0x) * 0.5f, cy = (y0 + m0y) * 0.5f,
                            x1 = m0x, y1 = m0y,
                            r0 = r0, r1 = rMid,
                            steps = headSteps
                        ) { bx, by, br, _ ->
                            canvas.drawCircle(bx, by, br, reusablePaint)
                        }
                        fpPrevMidRadius = rMid
                    } else {
                        // Interior midpoint quadratic Bézier with 1-point lookahead:
                        // mid(pts[i-1], pts[i]) -> ctrl=pts[i] -> mid(pts[i], pts[i+1])
                        val pPrev = smoothedPoints[i - 1]
                        val prevX = sanitizeCoord(pPrev.x) * width
                        val prevY = sanitizeCoord(pPrev.y) * height
                        val m0x = (prevX + x0) * 0.5f
                        val m0y = (prevY + y0) * 0.5f
                        val m1x = (x0 + x1) * 0.5f
                        val m1y = (y0 + y1) * 0.5f
                        val arcLen = computeQuadraticBezierControlLength(m0x, m0y, x0, y0, m1x, m1y)
                        val quadSteps = computeFountainPenSteps(arcLen, fpPrevMidRadius, rMid)
                        subdivideMidpointQuadraticBezier(
                            prevX = prevX, prevY = prevY,
                            currX = x0, currY = y0,
                            nextX = x1, nextY = y1,
                            r0 = fpPrevMidRadius, r1 = rMid,
                            steps = quadSteps
                        ) { bx, by, br, _ ->
                            canvas.drawCircle(bx, by, br, reusablePaint)
                        }
                        fpPrevMidRadius = rMid
                    }
                }
                fpCumulativeDist += dist
                nextSegmentIndex++
                totalSegmentsProcessed++
            }
        }

        private fun appendPencil(canvas: Canvas, includeTail: Boolean) {
            if (finalizedSmoothCount == 0) return
            val baseSizePx = (baseSize * scale * 0.66f).coerceAtLeast(1.4f)
            if (!initialDotDrawn && finalizedSmoothCount == 1) {
                val p0 = smoothedPoints[0]
                stampPencilSingleDot(canvas, p0, baseSizePx)
                initialDotDrawn = true
                return
            }
            val segEnd = finalizedSmoothCount - 1
            if (isSmartShape) {
                while (nextSegmentIndex < segEnd) {
                    val p0 = smoothedPoints[nextSegmentIndex]
                    val p1 = smoothedPoints[nextSegmentIndex + 1]
                    stampPencilSegment(canvas, p0, p1, baseSizePx)
                    nextSegmentIndex++
                    totalSegmentsProcessed++
                }
                return
            }

            while (nextSegmentIndex < segEnd) {
                val i = nextSegmentIndex
                if (i == 0) {
                    val p0 = smoothedPoints[0]
                    val p1 = smoothedPoints[1]
                    if (!initialDotDrawn) {
                        stampPencilSingleDot(canvas, p0, baseSizePx)
                        initialDotDrawn = true
                    }
                    val x0 = sanitizeCoord(p0.x) * width
                    val y0 = sanitizeCoord(p0.y) * height
                    val x1 = sanitizeCoord(p1.x) * width
                    val y1 = sanitizeCoord(p1.y) * height
                    val m0x = (x0 + x1) * 0.5f
                    val m0y = (y0 + y1) * 0.5f
                    val segDist = hypot(x1 - x0, y1 - y0)
                    val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                    val speed = (segDist / scale) / dt
                    val (radiusX, radiusY, tiltAndOrient) = configureLivePencilPaint(p0, speed, baseSizePx)
                    val tiltFactor = tiltAndOrient.first
                    val orientDeg = tiltAndOrient.second
                    val headSteps = computePencilStepCount(segDist * 0.5f, baseSizePx, radiusX, radiusY, tiltFactor)
                    subdivideQuadraticBezier(
                        x0 = x0, y0 = y0,
                        cx = (x0 + m0x) * 0.5f, cy = (y0 + m0y) * 0.5f,
                        x1 = m0x, y1 = m0y,
                        r0 = radiusX, r1 = radiusX,
                        steps = headSteps,
                        maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                        startStep = 1
                    ) { bx, by, _, _ ->
                        stampPencilSample(
                            canvas, bx, by, baseSizePx, radiusX, radiusY,
                            tiltFactor, orientDeg,
                            paperGrainEnabled, pencilRng, reusablePaint, reusableRectF
                        )
                    }
                } else {
                    val pPrev = smoothedPoints[i - 1]
                    val pCurr = smoothedPoints[i]
                    val pNext = smoothedPoints[i + 1]
                    val prevX = sanitizeCoord(pPrev.x) * width
                    val prevY = sanitizeCoord(pPrev.y) * height
                    val currX = sanitizeCoord(pCurr.x) * width
                    val currY = sanitizeCoord(pCurr.y) * height
                    val nextX = sanitizeCoord(pNext.x) * width
                    val nextY = sanitizeCoord(pNext.y) * height
                    val m0x = (prevX + currX) * 0.5f
                    val m0y = (prevY + currY) * 0.5f
                    val m1x = (currX + nextX) * 0.5f
                    val m1y = (currY + nextY) * 0.5f
                    val arcLen = computeQuadraticBezierControlLength(m0x, m0y, currX, currY, m1x, m1y)
                    val dt = max(1L, (pNext.timestamp - pPrev.timestamp) / 2L).toFloat()
                    val speed = (arcLen / scale) / dt
                    val (radiusX, radiusY, tiltAndOrient) = configureLivePencilPaint(pCurr, speed, baseSizePx)
                    val tiltFactor = tiltAndOrient.first
                    val orientDeg = tiltAndOrient.second
                    val quadSteps = computePencilStepCount(arcLen, baseSizePx, radiusX, radiusY, tiltFactor)
                    subdivideMidpointQuadraticBezier(
                        prevX = prevX, prevY = prevY,
                        currX = currX, currY = currY,
                        nextX = nextX, nextY = nextY,
                        r0 = radiusX, r1 = radiusX,
                        steps = quadSteps,
                        maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                        startStep = 1
                    ) { bx, by, _, _ ->
                        stampPencilSample(
                            canvas, bx, by, baseSizePx, radiusX, radiusY,
                            tiltFactor, orientDeg,
                            paperGrainEnabled, pencilRng, reusablePaint, reusableRectF
                        )
                    }
                }
                nextSegmentIndex++
                totalSegmentsProcessed++
            }

            if (includeTail && !pencilTailDrawn && finalizedSmoothCount >= 2) {
                val pPrev = smoothedPoints[finalizedSmoothCount - 2]
                val pLast = smoothedPoints[finalizedSmoothCount - 1]
                val prevX = sanitizeCoord(pPrev.x) * width
                val prevY = sanitizeCoord(pPrev.y) * height
                val lastX = sanitizeCoord(pLast.x) * width
                val lastY = sanitizeCoord(pLast.y) * height
                val mLastX = (prevX + lastX) * 0.5f
                val mLastY = (prevY + lastY) * 0.5f
                val segDist = hypot(lastX - prevX, lastY - prevY)
                val dt = max(1L, pLast.timestamp - pPrev.timestamp).toFloat()
                val speed = (segDist / scale) / dt
                val (radiusX, radiusY, tiltAndOrient) = configureLivePencilPaint(pLast, speed, baseSizePx)
                val tiltFactor = tiltAndOrient.first
                val orientDeg = tiltAndOrient.second
                val tailSteps = computePencilStepCount(segDist * 0.5f, baseSizePx, radiusX, radiusY, tiltFactor)
                subdivideQuadraticBezier(
                    x0 = mLastX, y0 = mLastY,
                    cx = (mLastX + lastX) * 0.5f, cy = (mLastY + lastY) * 0.5f,
                    x1 = lastX, y1 = lastY,
                    r0 = radiusX, r1 = radiusX,
                    steps = tailSteps,
                    maxSteps = PENCIL_MAX_SEGMENT_STEPS,
                    startStep = 1
                ) { bx, by, _, _ ->
                    stampPencilSample(
                        canvas, bx, by, baseSizePx, radiusX, radiusY,
                        tiltFactor, orientDeg,
                        paperGrainEnabled, pencilRng, reusablePaint, reusableRectF
                    )
                }
                pencilTailDrawn = true
                totalSegmentsProcessed++
            }
        }

        private fun configureLivePencilPaint(
            samplePoint: StrokePoint,
            speed: Float,
            baseSizePx: Float
        ): Triple<Float, Float, Pair<Float, Float>> {
            val pressure = sanitizePressure(samplePoint.pressure)
            val tilt = sanitizeTilt(samplePoint.tilt)
            val orientDeg = computePencilTiltRotationDegrees(samplePoint.orientation)
            val tiltFactor = ((tilt - 0.28f) / 0.9f).coerceIn(0f, 1f)
            val radiusX = baseSizePx * (0.62f + pressure * 0.68f) * (1f + tiltFactor * 2.45f)
            val radiusY = baseSizePx * (0.52f + pressure * 0.56f) * (1f + tiltFactor * 0.52f)
            val rawAlpha = computePencilAlpha(pressure, speed, tiltFactor, opacity)
            reusablePaint.alpha = if (paperGrainEnabled) {
                rawAlpha
            } else {
                (rawAlpha * SMOOTH_PENCIL_ALPHA_FACTOR).toInt().coerceIn(18, 220)
            }
            return Triple(radiusX, radiusY, tiltFactor to orientDeg)
        }

        private fun stampPencilSingleDot(canvas: Canvas, p0: StrokePoint, baseSizePx: Float) {
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val (radiusX, radiusY, tiltAndOrient) = configureLivePencilPaint(p0, speed = 0f, baseSizePx = baseSizePx)
            stampPencilSample(
                canvas, x0, y0, baseSizePx, radiusX, radiusY,
                tiltAndOrient.first, tiltAndOrient.second,
                paperGrainEnabled, pencilRng, reusablePaint, reusableRectF
            )
        }

        private fun stampPencilSegment(canvas: Canvas, p0: StrokePoint, p1: StrokePoint, baseSizePx: Float) {
            val x0 = sanitizeCoord(p0.x) * width
            val y0 = sanitizeCoord(p0.y) * height
            val x1 = sanitizeCoord(p1.x) * width
            val y1 = sanitizeCoord(p1.y) * height
            val dist = hypot(x1 - x0, y1 - y0)
            val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
            val speed = (dist / scale) / dt

            val (radiusX, radiusY, tiltAndOrient) = configureLivePencilPaint(p0, speed, baseSizePx)
            val tiltFactor = tiltAndOrient.first
            val orientDeg = tiltAndOrient.second

            val steps = computePencilStepCount(dist, baseSizePx, radiusX, radiusY, tiltFactor)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                stampPencilSample(
                    canvas, cx, cy, baseSizePx, radiusX, radiusY,
                    tiltFactor, orientDeg,
                    paperGrainEnabled, pencilRng, reusablePaint, reusableRectF
                )
            }
        }

        private fun includeMarkerBounds(x: Float, y: Float) {
            if (!markerHasBounds) {
                markerStrokeBounds.set(x, y, x, y)
                markerHasBounds = true
            } else {
                if (x < markerStrokeBounds.left) markerStrokeBounds.left = x
                if (y < markerStrokeBounds.top) markerStrokeBounds.top = y
                if (x > markerStrokeBounds.right) markerStrokeBounds.right = x
                if (y > markerStrokeBounds.bottom) markerStrokeBounds.bottom = y
            }
        }

        private fun queueMarkerGeometry() {
            if (finalizedSmoothCount == 0) return
            val pad = markerNibW * 2.2f

            if (!initialDotDrawn && finalizedSmoothCount >= 1) {
                val p0 = smoothedPoints[0]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                markerChiselAngleRad = resolveMarkerChiselAngleRad(p0.orientation, 0f, 0f, null)
                val u0x = cos(markerChiselAngleRad)
                val u0y = sin(markerChiselAngleRad)
                val v0x = -u0y
                val v0y = u0x
                val chunk = obtainMarkerChunk()
                appendMarkerDotToPaths(
                    chunk.bodyPath,
                    chunk.corePath,
                    x0, y0,
                    markerNibW, markerNibH,
                    p0.pressure,
                    u0x, u0y, v0x, v0y
                )
                chunk.includePoint(x0, y0)
                chunk.segmentCount++
                includeMarkerBounds(x0, y0)
                unionPendingDirtyRect(x0 - pad, y0 - pad, x0 + pad, y0 + pad)
                initialDotDrawn = true
                hasPendingWork = true
            }

            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val x1 = sanitizeCoord(p1.x) * width
                val y1 = sanitizeCoord(p1.y) * height
                val angle0 = markerChiselAngleRad
                val angle1 = resolveMarkerChiselAngleRad(p1.orientation, x1 - x0, y1 - y0, angle0)
                val u0x = cos(angle0)
                val u0y = sin(angle0)
                val v0x = -u0y
                val v0y = u0x
                val u1x = cos(angle1)
                val u1y = sin(angle1)
                val v1x = -u1y
                val v1y = u1x
                val chunk = obtainMarkerChunk()
                appendMarkerSegmentToPaths(
                    chunk.bodyPath,
                    chunk.corePath,
                    x0, y0, p0.pressure,
                    x1, y1, p1.pressure,
                    markerNibW,
                    markerNibH,
                    u0x, u0y, v0x, v0y,
                    u1x, u1y, v1x, v1y
                )
                markerChiselAngleRad = angle1
                chunk.includePoint(x0, y0)
                chunk.includePoint(x1, y1)
                chunk.segmentCount++
                includeMarkerBounds(x0, y0)
                includeMarkerBounds(x1, y1)
                unionPendingDirtyRect(
                    min(x0, x1) - pad,
                    min(y0, y1) - pad,
                    max(x0, x1) + pad,
                    max(y0, y1) + pad
                )
                nextSegmentIndex++
                totalSegmentsProcessed++
                hasPendingWork = true
            }
        }

        private fun flushMarker(canvas: Canvas) {
            if (!markerHasBounds || markerActiveChunkCount == 0) return
            val pad = markerNibW * 2.2f
            if (pendingFullRedraw) {
                dirtyRect.set(
                    (markerStrokeBounds.left - pad).coerceAtLeast(0f),
                    (markerStrokeBounds.top - pad).coerceAtLeast(0f),
                    (markerStrokeBounds.right + pad).coerceAtMost(width),
                    (markerStrokeBounds.bottom + pad).coerceAtMost(height)
                )
                if (!markerPrevDirtyRect.isEmpty) {
                    dirtyRect.union(markerPrevDirtyRect)
                }
            } else {
                if (pendingDirtyRect.isEmpty) return
                dirtyRect.set(pendingDirtyRect)
            }
            if (dirtyRect.isEmpty) return

            val clearSave = canvas.save()
            canvas.clipRect(dirtyRect)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.restoreToCount(clearSave)
            totalDirtyPixelsCleared += (dirtyRect.width().toLong() * dirtyRect.height().toLong())

            markerIntersectingChunks.clear()
            for (i in 0 until markerActiveChunkCount) {
                val chunk = markerChunks[i]
                if (!chunk.hasBounds) continue
                if (chunk.bounds.left - pad <= dirtyRect.right &&
                    chunk.bounds.right + pad >= dirtyRect.left &&
                    chunk.bounds.top - pad <= dirtyRect.bottom &&
                    chunk.bounds.bottom + pad >= dirtyRect.top
                ) {
                    markerIntersectingChunks.add(chunk)
                }
            }
            val intersectingCount = markerIntersectingChunks.size
            if (intersectingCount == 0) return
            totalChunksRasterized += intersectingCount

            val drawSave = canvas.save()
            canvas.clipRect(dirtyRect)
            if (intersectingCount == 1) {
                val chunk = markerIntersectingChunks[0]
                canvas.drawPath(chunk.bodyPath, reusablePaint)
                canvas.drawPath(chunk.corePath, markerCorePaint)
            } else {
                // Merge only intersecting chunks into a single pass to prevent alpha double-blending at joins/crossings.
                markerBodyPath.reset()
                markerCorePath.reset()
                for (i in 0 until intersectingCount) {
                    val chunk = markerIntersectingChunks[i]
                    markerBodyPath.addPath(chunk.bodyPath)
                    markerCorePath.addPath(chunk.corePath)
                }
                canvas.drawPath(markerBodyPath, reusablePaint)
                canvas.drawPath(markerCorePath, markerCorePaint)
            }
            canvas.restoreToCount(drawSave)
            if (markerPrevDirtyRect.isEmpty) {
                markerPrevDirtyRect.set(dirtyRect)
            } else {
                markerPrevDirtyRect.union(dirtyRect)
            }
        }

        private fun includeWatercolorBounds(x: Float, y: Float) {
            if (!wcHasBounds) {
                wcStrokeBounds.set(x, y, x, y)
                wcHasBounds = true
            } else {
                if (x < wcStrokeBounds.left) wcStrokeBounds.left = x
                if (y < wcStrokeBounds.top) wcStrokeBounds.top = y
                if (x > wcStrokeBounds.right) wcStrokeBounds.right = x
                if (y > wcStrokeBounds.bottom) wcStrokeBounds.bottom = y
            }
        }

        private fun buildWatercolorTailPassPath(
            outPath: Path,
            x0: Float,
            y0: Float,
            r0: Float,
            x1: Float,
            y1: Float,
            r1: Float,
            includeStartCap: Boolean
        ) {
            outPath.reset()
            appendVariableWidthCapsule(outPath, x0, y0, r0, x1, y1, r1, includeStartCap = includeStartCap)
        }

        private fun buildWatercolorTailCapClipPath(
            outClipPath: Path,
            x0: Float,
            y0: Float,
            capClipRadius: Float
        ) {
            val safeClipR = if (capClipRadius.isFinite()) capClipRadius.coerceAtLeast(0.5f) else 1f
            outClipPath.reset()
            outClipPath.addCircle(x0, y0, safeClipR, Path.Direction.CW)
        }

        private fun queueWatercolorGeometry() {
            if (finalizedSmoothCount == 0) return

            if (!initialDotDrawn) {
                val p0 = smoothedPoints[0]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val w0 = computeWatercolorSegmentWidthPx(baseSize, scale, speed = 0.35f, pressure = p0.pressure)
                wcPrevWidthPx = w0
                wcMaxWidthPx = w0
                val initConc = computeWatercolorSegmentConcentration(WC_DEFAULT_FALLBACK_SPEED, p0.pressure)
                val initBucket = quantizeWatercolorConcentrationBucket(initConc)
                wcPrevConcentration = initConc
                wcPrevBucket = initBucket
                wcPrevPassIndex = 0
                wcPassTracker.beginAt(x0, y0)

                val r0 = w0 * 0.5f
                val chunk = obtainWatercolorChunk()
                chunk.bucketHaloPaths[initBucket].addCircle(x0, y0, r0 * WC_HALO_RADIUS_RATIO, Path.Direction.CW)
                chunk.bucketEdgePaths[initBucket].addCircle(x0, y0, r0 * WC_EDGE_RADIUS_RATIO, Path.Direction.CW)
                chunk.bucketCorePaths[initBucket].addCircle(x0, y0, r0 * WC_CORE_RADIUS_RATIO, Path.Direction.CW)
                if (paperGrainEnabled) {
                    chunk.bucketGrainPaths[initBucket].addCircle(x0, y0, r0 * WC_GRAIN_RADIUS_RATIO, Path.Direction.CW)
                }
                chunk.bucketSegmentCounts[initBucket]++

                chunk.passCorePaths[0].addCircle(x0, y0, r0 * WC_CORE_RADIUS_RATIO, Path.Direction.CW)
                chunk.passSegmentCounts[0]++
                chunk.passConcentrationSums[0] += initConc

                chunk.includePoint(x0, y0, w0)
                chunk.segmentCount++
                includeWatercolorBounds(x0, y0)
                val pad = max(w0, wcStrokeWidthPx) * 1.65f
                unionPendingDirtyRect(x0 - pad, y0 - pad, x0 + pad, y0 + pad)
                initialDotDrawn = true
                hasPendingWork = true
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
                val speed = computeWatercolorSegmentSpeed(p0, p1, dist, scale)
                val targetW = computeWatercolorSegmentWidthPx(baseSize, scale, speed, p1.pressure)
                val w0 = wcPrevWidthPx
                val w1 = w0 * 0.45f + targetW * 0.55f
                val r0 = w0 * 0.5f
                val r1 = w1 * 0.5f
                val segMaxW = max(w0, w1)

                val targetConc = computeWatercolorSegmentConcentration(speed, p1.pressure)
                val conc = if (nextSegmentIndex == 0) {
                    targetConc
                } else {
                    wcPrevConcentration * WC_CONCENTRATION_SMOOTHING_PREV +
                        targetConc * WC_CONCENTRATION_SMOOTHING_CURR
                }
                val bucket = quantizeWatercolorConcentrationBucket(conc)
                val passIdx = wcPassTracker.advanceSegment(x0, y0, x1, y1, segMaxW, scale)

                val chunk = obtainWatercolorChunk()
                val includeBucketStartCap = (bucket != wcPrevBucket || chunk.bucketSegmentCounts[bucket] == 0)
                appendVariableWidthCapsule(chunk.bucketHaloPaths[bucket], x0, y0, r0 * WC_HALO_RADIUS_RATIO, x1, y1, r1 * WC_HALO_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
                appendVariableWidthCapsule(chunk.bucketEdgePaths[bucket], x0, y0, r0 * WC_EDGE_RADIUS_RATIO, x1, y1, r1 * WC_EDGE_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
                appendVariableWidthCapsule(chunk.bucketCorePaths[bucket], x0, y0, r0 * WC_CORE_RADIUS_RATIO, x1, y1, r1 * WC_CORE_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
                if (paperGrainEnabled) {
                    appendVariableWidthCapsule(chunk.bucketGrainPaths[bucket], x0, y0, r0 * WC_GRAIN_RADIUS_RATIO, x1, y1, r1 * WC_GRAIN_RADIUS_RATIO, includeStartCap = includeBucketStartCap)
                }
                chunk.bucketSegmentCounts[bucket]++

                val includePassStartCap = (passIdx != wcPrevPassIndex || chunk.passSegmentCounts[passIdx] == 0)
                appendVariableWidthCapsule(chunk.passCorePaths[passIdx], x0, y0, r0 * WC_CORE_RADIUS_RATIO, x1, y1, r1 * WC_CORE_RADIUS_RATIO, includeStartCap = includePassStartCap)
                chunk.passSegmentCounts[passIdx]++
                chunk.passConcentrationSums[passIdx] += conc

                chunk.includePoint(x0, y0, segMaxW)
                chunk.includePoint(x1, y1, segMaxW)
                chunk.segmentCount++

                wcPrevWidthPx = w1
                wcPrevConcentration = conc
                wcPrevBucket = bucket
                wcPrevPassIndex = passIdx
                if (w1 > wcMaxWidthPx) wcMaxWidthPx = w1
                includeWatercolorBounds(x0, y0)
                includeWatercolorBounds(x1, y1)
                val pad = max(segMaxW, wcStrokeWidthPx) * 1.65f
                unionPendingDirtyRect(
                    min(x0, x1) - pad,
                    min(y0, y1) - pad,
                    max(x0, x1) + pad,
                    max(y0, y1) + pad
                )
                nextSegmentIndex++
                totalSegmentsProcessed++
                hasPendingWork = true
            }
        }

        private fun flushWatercolor(canvas: Canvas) {
            if (!wcHasBounds || wcActiveChunkCount == 0) return
            if (pendingFullRedraw) {
                val fullPad = max(wcMaxWidthPx, wcStrokeWidthPx) * 2.4f
                dirtyRect.set(
                    (wcStrokeBounds.left - fullPad).coerceAtLeast(0f),
                    (wcStrokeBounds.top - fullPad).coerceAtLeast(0f),
                    (wcStrokeBounds.right + fullPad).coerceAtMost(width),
                    (wcStrokeBounds.bottom + fullPad).coerceAtMost(height)
                )
                if (!wcPrevDirtyRect.isEmpty) {
                    dirtyRect.union(wcPrevDirtyRect)
                }
                wcLastBlurRebuildFlushCount = totalFlushCount
            } else {
                if (pendingDirtyRect.isEmpty) return
                dirtyRect.set(pendingDirtyRect)
            }
            if (dirtyRect.isEmpty) return

            val clearSave = canvas.save()
            canvas.clipRect(dirtyRect)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.restoreToCount(clearSave)
            totalDirtyPixelsCleared += (dirtyRect.width().toLong() * dirtyRect.height().toLong())

            wcIntersectingChunks.clear()
            for (i in 0 until wcActiveChunkCount) {
                val chunk = wcChunks[i]
                if (!chunk.hasBounds) continue
                val chunkPad = max(chunk.maxWidthPx, wcStrokeWidthPx) * 1.65f
                if (chunk.bounds.left - chunkPad <= dirtyRect.right &&
                    chunk.bounds.right + chunkPad >= dirtyRect.left &&
                    chunk.bounds.top - chunkPad <= dirtyRect.bottom &&
                    chunk.bounds.bottom + chunkPad >= dirtyRect.top
                ) {
                    wcIntersectingChunks.add(chunk)
                }
            }
            val intersectingCount = wcIntersectingChunks.size
            if (intersectingCount == 0) return
            totalChunksRasterized += intersectingCount

            // Merge only intersecting chunks into reusable cumulative bucket paths and pass core paths
            // so dirty-rect refreshes stay local while remaining 100% dark-knot-free across chunk seams.
            for (k in WC_CONCENTRATION_BUCKET_COUNT - 1 downTo 0) {
                wcCumHaloPaths[k].reset()
                wcCumEdgePaths[k].reset()
                wcCumCorePaths[k].reset()
                wcCumGrainPaths[k].reset()
                wcCumSegCounts[k] = 0
                if (k + 1 < WC_CONCENTRATION_BUCKET_COUNT && wcCumSegCounts[k + 1] > 0) {
                    wcCumHaloPaths[k].addPath(wcCumHaloPaths[k + 1])
                    wcCumEdgePaths[k].addPath(wcCumEdgePaths[k + 1])
                    wcCumCorePaths[k].addPath(wcCumCorePaths[k + 1])
                    if (paperGrainEnabled) {
                        wcCumGrainPaths[k].addPath(wcCumGrainPaths[k + 1])
                    }
                    wcCumSegCounts[k] = wcCumSegCounts[k + 1]
                }
                for (i in 0 until intersectingCount) {
                    val chunk = wcIntersectingChunks[i]
                    val segCount = chunk.bucketSegmentCounts[k]
                    if (segCount > 0) {
                        wcCumHaloPaths[k].addPath(chunk.bucketHaloPaths[k])
                        wcCumEdgePaths[k].addPath(chunk.bucketEdgePaths[k])
                        wcCumCorePaths[k].addPath(chunk.bucketCorePaths[k])
                        if (paperGrainEnabled) {
                            wcCumGrainPaths[k].addPath(chunk.bucketGrainPaths[k])
                        }
                        wcCumSegCounts[k] += segCount
                    }
                }
            }

            for (p in 0 until WC_MAX_WET_PASSES) {
                wcMergedPassCorePaths[p].reset()
                wcMergedPassSegCounts[p] = 0
                wcMergedPassConcSums[p] = 0f
                for (i in 0 until intersectingCount) {
                    val chunk = wcIntersectingChunks[i]
                    val pCount = chunk.passSegmentCounts[p]
                    if (pCount > 0) {
                        wcMergedPassCorePaths[p].addPath(chunk.passCorePaths[p])
                        wcMergedPassSegCounts[p] += pCount
                        wcMergedPassConcSums[p] += chunk.passConcentrationSums[p]
                    }
                }
            }

            val drawSave = canvas.save()
            canvas.clipRect(dirtyRect)
            drawWatercolorBucketedPasses(
                canvas = canvas,
                cumHaloPaths = wcCumHaloPaths,
                cumEdgePaths = wcCumEdgePaths,
                cumCorePaths = wcCumCorePaths,
                cumGrainPaths = wcCumGrainPaths,
                cumSegmentCounts = wcCumSegCounts,
                passCorePaths = wcMergedPassCorePaths,
                passSegmentCounts = wcMergedPassSegCounts,
                passConcentrationSums = wcMergedPassConcSums,
                earlierCoreScratchPath = wcEarlierCoreScratchPath,
                bounds = null,
                outerWashAlpha = null,
                blurBaseWidthPx = wcStrokeWidthPx,
                haloPaint = wcHaloPaint,
                edgePaint = wcEdgePaint,
                corePaint = wcCorePaint,
                grainPaint = wcGrainPaint,
                haloBlur = wcHaloBlur,
                edgeBlur = wcEdgeBlur,
                coreBlur = wcCoreBlur,
                includeGrainPass = paperGrainEnabled,
                paperBaseColorArgb = paperBaseColorArgb
            )
            canvas.restoreToCount(drawSave)
            if (wcPrevDirtyRect.isEmpty) {
                wcPrevDirtyRect.set(dirtyRect)
            } else {
                wcPrevDirtyRect.union(dirtyRect)
            }
        }

        private fun appendSmudge(
            canvas: Canvas,
            sourceInkBitmap: Bitmap?,
            inPlaceWorkspaceBitmap: Bitmap? = null
        ) {
            val segEnd = finalizedSmoothCount - 1
            if (nextSegmentIndex >= segEnd) return

            val activeWorkspaceBmp: Bitmap
            val overlayCanvas: Canvas?
            if (inPlaceWorkspaceBitmap != null && !inPlaceWorkspaceBitmap.isRecycled && inPlaceWorkspaceBitmap.isMutable) {
                activeWorkspaceBmp = inPlaceWorkspaceBitmap
                overlayCanvas = null
            } else {
                if (sourceInkBitmap == null || sourceInkBitmap.isRecycled) return
                val existingFallback = smudgeFallbackWorkspace
                activeWorkspaceBmp = if (existingFallback != null &&
                    !existingFallback.isRecycled &&
                    smudgeFallbackSourceRef === sourceInkBitmap &&
                    existingFallback.width == sourceInkBitmap.width &&
                    existingFallback.height == sourceInkBitmap.height
                ) {
                    existingFallback
                } else {
                    releaseSmudgeFallbackWorkspace()
                    val copy = sourceInkBitmap.copy(Bitmap.Config.ARGB_8888, true) ?: return
                    smudgeFallbackWorkspace = copy
                    smudgeFallbackSourceRef = sourceInkBitmap
                    copy
                }
                overlayCanvas = canvas
            }

            if (activeWorkspaceBmp.width <= 0 || activeWorkspaceBmp.height <= 0) return
            val workspace = SmudgePixelWorkspace.BitmapWorkspace(activeWorkspaceBmp)
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                smudgePatchKernel.processSegment(
                    workspace = workspace,
                    p0 = p0,
                    p1 = p1,
                    width = width,
                    height = height,
                    baseRadius = smudgeRadius,
                    scale = scale,
                    paperGrainEnabled = paperGrainEnabled,
                    overlayCanvas = overlayCanvas
                )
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
                val w0 = computeEraserSegmentWidthPx(
                    baseSize = baseSize,
                    scale = scale,
                    speed = ERASER_INITIAL_SPEED,
                    pressure = p0.pressure
                )
                eraserPrevWidthPx = w0
                eraserMinWidthPx = w0
                eraserMaxWidthPx = w0
                eraserLastX = x0
                eraserLastY = y0
                val avgPressure = if (pressureCount > 0) (pressureSum / pressureCount) else p0.pressure
                updateEraserWidth(avgPressure, canvas)
                eraserMaskPaint.style = Paint.Style.FILL
                canvas.drawCircle(x0, y0, w0 * 0.5f, eraserMaskPaint)
                initialDotDrawn = true
            }

            var hasNewSegments = false
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var batchMaxWidthPx = eraserPrevWidthPx

            val segEnd = finalizedSmoothCount - 1
            while (nextSegmentIndex < segEnd) {
                val p0 = smoothedPoints[nextSegmentIndex]
                val p1 = smoothedPoints[nextSegmentIndex + 1]
                val x0 = sanitizeCoord(p0.x) * width
                val y0 = sanitizeCoord(p0.y) * height
                val x1 = sanitizeCoord(p1.x) * width
                val y1 = sanitizeCoord(p1.y) * height
                val dist = hypot(x1 - x0, y1 - y0)
                val dt = max(1L, p1.timestamp - p0.timestamp).toFloat()
                val speed = ((dist / scale) / dt).coerceIn(0f, ERASER_MAX_SPEED)
                val targetW = computeEraserSegmentWidthPx(baseSize, scale, speed, p1.pressure)
                val w0 = eraserPrevWidthPx
                val w1 = w0 * 0.45f + targetW * 0.55f
                val segMaxW = max(w0, w1)
                val segMinW = min(w0, w1)
                if (segMinW < eraserMinWidthPx) {
                    eraserMinWidthPx = segMinW
                }

                if (!hasNewSegments) {
                    reusablePath.reset()
                    minX = min(x0, x1)
                    maxX = max(x0, x1)
                    minY = min(y0, y1)
                    maxY = max(y0, y1)
                    batchMaxWidthPx = segMaxW
                    hasNewSegments = true
                } else {
                    if (x0 < minX) minX = x0
                    if (y0 < minY) minY = y0
                    if (x0 > maxX) maxX = x0
                    if (y0 > maxY) maxY = y0
                    if (x1 < minX) minX = x1
                    if (y1 < minY) minY = y1
                    if (x1 > maxX) maxX = x1
                    if (y1 > maxY) maxY = y1
                    if (segMaxW > batchMaxWidthPx) batchMaxWidthPx = segMaxW
                }

                appendVariableWidthCapsule(
                    path = reusablePath,
                    x0 = x0,
                    y0 = y0,
                    r0 = w0 * 0.5f,
                    x1 = x1,
                    y1 = y1,
                    r1 = w1 * 0.5f,
                    includeStartCap = false
                )

                eraserPrevWidthPx = w1
                if (w1 > eraserMaxWidthPx) eraserMaxWidthPx = w1
                eraserLastX = x1
                eraserLastY = y1
                nextSegmentIndex++
                totalSegmentsProcessed++
            }

            if (hasNewSegments) {
                val avgPressure = if (pressureCount > 0) (pressureSum / pressureCount) else 0.5f
                updateEraserWidth(avgPressure, canvas)
                val pad = batchMaxWidthPx * 0.7f + eraserBlurRadius * 2.5f + 2f
                dirtyRect.set(
                    (minX - pad).coerceAtLeast(0f),
                    (minY - pad).coerceAtLeast(0f),
                    (maxX + pad).coerceAtMost(width),
                    (maxY + pad).coerceAtMost(height)
                )
                val saveCount = canvas.save()
                canvas.clipRect(dirtyRect)
                eraserMaskPaint.style = Paint.Style.FILL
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
            out.add(smoothInteriorPoint(raw[i - 1], raw[i], raw[i + 1]))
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
