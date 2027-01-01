package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.local.JournalEntity
import com.example.data.model.BuiltInCover
import com.example.data.model.CoverArtType
import com.example.data.model.CoverCatalog
import com.example.engine.CollagePhotoRenderer
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Offscreen 1:1 Cover & Bookbinding Material Rasterizer for OpenGL ES 3.0 GPU Textures.
 * Generates high-craft textures for:
 * - All 5 showcase covers (2025 Red Apple, 2024 Meadow Lion, 2023 Diary, hello 2022 Tiger, 2021 Minimal)
 * - Drawable covers, procedural linen cloths, and custom user photos
 * - Stacked horizontal page-edge stripe texture for PaperBlockLeft / PaperBlockRight
 * - Cream endpaper lining texture for inside FrontCover
 */
object CoverBitmapFactory {

    val FALLBACK_CUSTOM_SPINE_COLOR: Int = Color.parseColor("#2C2A29")
    private val FALLBACK_CUSTOM_CLOTH_PRIMARY: Int = Color.parseColor("#3B3836")
    private val FALLBACK_CUSTOM_CLOTH_SECONDARY: Int = Color.parseColor("#2E2C2A")
    internal const val SPINE_WIDTH_RATIO: Float = 0.095f
    internal const val MIN_COVER_CROP_SCALE: Float = 1f
    internal const val MAX_COVER_CROP_SCALE: Float = 4f
    internal const val DEFAULT_COVER_CROP_SCALE: Float = 1f
    internal const val DEFAULT_COVER_CROP_OFFSET: Float = 0f
    internal const val SPINE_SHEEN_LEFT_SHADOW_ALPHA = 12
    internal const val SPINE_SHEEN_HIGHLIGHT_ALPHA = 8
    internal const val SPINE_SHEEN_HINGE_SHADOW_ALPHA = 24
    private const val THUMBNAIL_CACHE_MAX_ENTRIES = 24
    private val builtInThumbnailCache = LruCache<String, Bitmap>(THUMBNAIL_CACHE_MAX_ENTRIES)
    private const val CUSTOM_PHOTO_CACHE_MAX_ENTRIES = 4
    private val customPhotoDecodeCache = LruCache<String, Bitmap>(CUSTOM_PHOTO_CACHE_MAX_ENTRIES)
    private const val CUSTOM_SPINE_COLOR_CACHE_MAX_ENTRIES = 32
    private val customSpineColorCache = LruCache<String, Int>(CUSTOM_SPINE_COLOR_CACHE_MAX_ENTRIES)
    private val spineColorExtractionCounter = AtomicInteger(0)

    internal val spineColorExtractionCountForTest: Int
        get() = spineColorExtractionCounter.get()

    internal fun resetSpineColorExtractionCountForTest() {
        spineColorExtractionCounter.set(0)
    }

    private fun customPhotoMetadataCacheKey(file: File): String {
        return "${file.absolutePath}|${file.lastModified()}|${file.length()}"
    }

    data class ClampedCoverCrop(
        val scale: Float,
        val offsetX: Float,
        val offsetY: Float,
        val maxOffsetX: Float,
        val maxOffsetY: Float,
        val dstRect: RectF
    )

    fun sanitizeCropScale(scale: Float): Float {
        if (!scale.isFinite()) return DEFAULT_COVER_CROP_SCALE
        return scale.coerceIn(MIN_COVER_CROP_SCALE, MAX_COVER_CROP_SCALE)
    }

    fun sanitizeCropOffset(offset: Float): Float {
        return if (offset.isFinite()) offset else DEFAULT_COVER_CROP_OFFSET
    }

    /**
     * Unified non-destructive custom cover crop math shared by Cover Studio 2D preview
     * and 3D bookshelf texture rasterization (`renderJournalCover`).
     *
     * [offsetX] and [offsetY] are expressed as normalized fractions of the main cover panel
     * width and height (after deducting the left cloth spine of width `w * SPINE_WIDTH_RATIO`).
     * Output [ClampedCoverCrop.dstRect] is strictly clamped so the drawn bitmap always covers
     * `[0, panelW] x [0, panelH]` with zero exposed edges.
     */
    fun clampCoverCrop(
        srcWidth: Float,
        srcHeight: Float,
        panelWidth: Float,
        panelHeight: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float
    ): ClampedCoverCrop {
        val safePanelW = panelWidth.coerceAtLeast(1f)
        val safePanelH = panelHeight.coerceAtLeast(1f)
        val safeSrcW = srcWidth.coerceAtLeast(1f)
        val safeSrcH = srcHeight.coerceAtLeast(1f)
        val clampedScale = sanitizeCropScale(scale)
        val baseScale = maxOf(safePanelW / safeSrcW, safePanelH / safeSrcH)
        val effectiveScale = baseScale * clampedScale
        val drawW = safeSrcW * effectiveScale
        val drawH = safeSrcH * effectiveScale
        val maxPanX = ((drawW - safePanelW) * 0.5f).coerceAtLeast(0f)
        val maxPanY = ((drawH - safePanelH) * 0.5f).coerceAtLeast(0f)
        val maxOffsetX = maxPanX / safePanelW
        val maxOffsetY = maxPanY / safePanelH
        val clampedOffsetX = sanitizeCropOffset(offsetX).coerceIn(-maxOffsetX, maxOffsetX)
        val clampedOffsetY = sanitizeCropOffset(offsetY).coerceIn(-maxOffsetY, maxOffsetY)
        val dx = (safePanelW - drawW) * 0.5f + clampedOffsetX * safePanelW
        val dy = (safePanelH - drawH) * 0.5f + clampedOffsetY * safePanelH
        return ClampedCoverCrop(
            scale = clampedScale,
            offsetX = clampedOffsetX,
            offsetY = clampedOffsetY,
            maxOffsetX = maxOffsetX,
            maxOffsetY = maxOffsetY,
            dstRect = RectF(dx, dy, dx + drawW, dy + drawH)
        )
    }

    internal fun clearThumbnailCache() {
        builtInThumbnailCache.evictAll()
        customPhotoDecodeCache.evictAll()
        customSpineColorCache.evictAll()
    }

    /**
     * Reads the EXIF-oriented source dimensions `(width, height)` of [file] without allocating
     * pixel memory, used by Cover Studio for exact gesture clamping.
     */
    fun readOrientedImageSize(file: File): Pair<Int, Int>? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val orientation = CollagePhotoRenderer.readExifOrientation(file.absolutePath)
            if (CollagePhotoRenderer.isExifTransposed(orientation)) {
                bounds.outHeight to bounds.outWidth
            } else {
                bounds.outWidth to bounds.outHeight
            }
        }.getOrNull()
    }

    /**
     * Samples the left spine-adjacent edge (weighted higher for visual continuity with the binding)
     * and the dominant interior area of [bitmap], then clamps HSV saturation and value into a tactile
     * matte bookbinding cloth range so custom photo/page covers always pair with a harmonious spine.
     */
    fun extractCoordinatedSpineColor(bitmap: Bitmap): Int {
        spineColorExtractionCounter.incrementAndGet()
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return FALLBACK_CUSTOM_SPINE_COLOR

        val stepX = (w / 24).coerceAtLeast(1)
        val stepY = (h / 32).coerceAtLeast(1)
        val leftEdgeMaxX = (w * 0.24f).toInt().coerceAtLeast(1)
        val hsv = FloatArray(3)

        var weightedR = 0.0
        var weightedG = 0.0
        var weightedB = 0.0
        var totalWeight = 0.0

        var fallbackR = 0.0
        var fallbackG = 0.0
        var fallbackB = 0.0
        var fallbackWeight = 0.0

        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                val alpha = Color.alpha(pixel)
                if (alpha >= 64) {
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    Color.RGBToHSV(r, g, b, hsv)

                    val regionWeight = if (x <= leftEdgeMaxX) 2.4 else 1.0
                    fallbackR += r * regionWeight
                    fallbackG += g * regionWeight
                    fallbackB += b * regionWeight
                    fallbackWeight += regionWeight

                    // Prefer chromatic mid-tone pixels; softly down-weight near-white paper or near-black ink
                    val isExtremeNeutral = hsv[2] > 0.94f || hsv[2] < 0.06f
                    val chromaBoost = 0.35 + hsv[1] * 1.65
                    val weight = regionWeight * (if (isExtremeNeutral) 0.15 else chromaBoost)
                    weightedR += r * weight
                    weightedG += g * weight
                    weightedB += b * weight
                    totalWeight += weight
                }
                x += stepX
            }
            y += stepY
        }

        val avgR: Int
        val avgG: Int
        val avgB: Int
        when {
            totalWeight > 1e-3 -> {
                avgR = (weightedR / totalWeight).toInt().coerceIn(0, 255)
                avgG = (weightedG / totalWeight).toInt().coerceIn(0, 255)
                avgB = (weightedB / totalWeight).toInt().coerceIn(0, 255)
            }
            fallbackWeight > 1e-3 -> {
                avgR = (fallbackR / fallbackWeight).toInt().coerceIn(0, 255)
                avgG = (fallbackG / fallbackWeight).toInt().coerceIn(0, 255)
                avgB = (fallbackB / fallbackWeight).toInt().coerceIn(0, 255)
            }
            else -> return FALLBACK_CUSTOM_SPINE_COLOR
        }

        Color.RGBToHSV(avgR, avgG, avgB, hsv)
        // If the image is almost completely monochrome/neutral (e.g. blank white sketch page), keep low saturation
        val targetSat = if (hsv[1] < 0.08f) {
            hsv[1].coerceIn(0.02f, 0.08f)
        } else {
            (hsv[1] * 0.72f).coerceIn(0.14f, 0.44f)
        }
        val targetVal = (hsv[2] * 0.62f + 0.12f).coerceIn(0.22f, 0.50f)
        hsv[1] = targetSat
        hsv[2] = targetVal
        return Color.HSVToColor(255, hsv)
    }

    internal fun resolveCachedCoordinatedSpineColor(file: File, bitmap: Bitmap): Int {
        val cacheKey = customPhotoMetadataCacheKey(file)
        customSpineColorCache.get(cacheKey)?.let { cachedColor ->
            return cachedColor
        }
        return synchronized(customSpineColorCache) {
            customSpineColorCache.get(cacheKey)?.let { cachedColor ->
                return@synchronized cachedColor
            }
            extractCoordinatedSpineColor(bitmap).also { extracted ->
                customSpineColorCache.put(cacheKey, extracted)
            }
        }
    }

    /**
     * Resolves the exact spine ARGB color for both the 3D bookshelf renderer and the 2D Cover Studio
     * preview card so both surfaces remain 100% visually consistent.
     */
    fun resolveSpineColorForCover(
        coverType: String,
        coverValue: String,
        customSpineColorArgb: Long? = null
    ): Int {
        if (customSpineColorArgb != null) {
            return customSpineColorArgb.toInt()
        }
        if (coverType != "CUSTOM_PHOTO") {
            return CoverCatalog.findById(coverValue).spineColor.toArgb()
        }
        if (coverValue.isBlank()) return FALLBACK_CUSTOM_SPINE_COLOR
        val file = File(coverValue)
        if (!file.exists() || !file.isFile) return FALLBACK_CUSTOM_SPINE_COLOR

        val cacheKey = customPhotoMetadataCacheKey(file)
        customSpineColorCache.get(cacheKey)?.let { cachedColor ->
            return cachedColor
        }

        val sampled = decodeDownsampledBitmap(file, maxDim = 96) ?: return FALLBACK_CUSTOM_SPINE_COLOR
        return try {
            synchronized(customSpineColorCache) {
                customSpineColorCache.get(cacheKey)?.let { cachedColor ->
                    return@synchronized cachedColor
                }
                extractCoordinatedSpineColor(sampled).also { extracted ->
                    customSpineColorCache.put(cacheKey, extracted)
                }
            }
        } finally {
            if (!sampled.isRecycled) sampled.recycle()
        }
    }

    private fun decodeDownsampledBitmap(file: File, maxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val decoded = if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                BitmapFactory.decodeFile(file.absolutePath)
            } else {
                var sampleSize = 1
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                while (longest / sampleSize > maxDim * 2) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(file.absolutePath, opts)
            } ?: return@runCatching null
            CollagePhotoRenderer.applyExifOrientation(file.absolutePath, decoded)
        }.getOrNull()
    }

    internal fun calculateCoverInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var sampleSize = 1
        val halfW = srcWidth / 2
        val halfH = srcHeight / 2
        while (halfW / sampleSize >= reqWidth && halfH / sampleSize >= reqHeight) {
            sampleSize *= 2
        }
        // Guard against extreme aspect ratios (e.g. ultra-wide panoramas) causing memory spikes.
        val maxAllowedDim = maxOf(reqWidth, reqHeight) * 4
        val longest = maxOf(srcWidth, srcHeight)
        while (longest / sampleSize > maxAllowedDim) {
            sampleSize *= 2
        }
        return sampleSize.coerceAtLeast(1)
    }

    internal fun decodeDownsampledBitmapForSize(
        file: File,
        reqWidth: Int,
        reqHeight: Int
    ): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@runCatching null
            }
            val orientation = CollagePhotoRenderer.readExifOrientation(file.absolutePath)
            val isTransposed = CollagePhotoRenderer.isExifTransposed(orientation)
            val orientedSrcW = if (isTransposed) bounds.outHeight else bounds.outWidth
            val orientedSrcH = if (isTransposed) bounds.outWidth else bounds.outHeight
            val sampleSize = calculateCoverInSampleSize(
                srcWidth = orientedSrcW,
                srcHeight = orientedSrcH,
                reqWidth = reqWidth.coerceAtLeast(1),
                reqHeight = reqHeight.coerceAtLeast(1)
            )
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
            CollagePhotoRenderer.applyExifOrientation(file.absolutePath, decoded)
        }.getOrNull()
    }

    internal fun decodeCachedCustomCoverPhoto(
        file: File,
        reqWidth: Int,
        reqHeight: Int
    ): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val safeReqW = reqWidth.coerceIn(1, 2048)
        val safeReqH = reqHeight.coerceIn(1, 2048)
        val cacheKey = "${customPhotoMetadataCacheKey(file)}|${safeReqW}x${safeReqH}"
        val cached = customPhotoDecodeCache.get(cacheKey)
        if (cached != null && !cached.isRecycled) {
            return cached
        }
        return decodeDownsampledBitmapForSize(
            file = file,
            reqWidth = safeReqW,
            reqHeight = safeReqH
        )?.also { decoded ->
            customPhotoDecodeCache.put(cacheKey, decoded)
        }
    }

    fun renderJournalCover(
        context: Context,
        journal: JournalEntity,
        width: Int = 512,
        height: Int = 700
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val w = width.toFloat()
        val h = height.toFloat()

        val spineW = w * SPINE_WIDTH_RATIO
        val panelLeft = spineW
        val panelW = w - spineW

        val isCustomPhoto = journal.coverType == "CUSTOM_PHOTO"
        val clampedScaleForDecode = sanitizeCropScale(journal.coverCropScale)
        val customPhotoFile: File? = if (isCustomPhoto && journal.coverValue.isNotBlank()) {
            File(journal.coverValue).takeIf { it.exists() && it.isFile }
        } else {
            null
        }
        val customPhoto: Bitmap? = if (customPhotoFile != null) {
            val decodeScaleBucket = when {
                clampedScaleForDecode <= 1.25f -> 1f
                clampedScaleForDecode <= 2.25f -> 2f
                else -> 3f
            }
            val reqW = (panelW * decodeScaleBucket).toInt().coerceIn(1, 2048)
            val reqH = (h * decodeScaleBucket).toInt().coerceIn(1, 2048)
            decodeCachedCustomCoverPhoto(
                file = customPhotoFile,
                reqWidth = reqW,
                reqHeight = reqH
            )
        } else {
            null
        }

        val builtIn = if (!isCustomPhoto) CoverCatalog.findById(journal.coverValue) else null
        val resolvedSpineColor = journal.coverSpineColorArgb?.toInt() ?: when {
            isCustomPhoto && customPhoto != null && customPhotoFile != null ->
                resolveCachedCoordinatedSpineColor(customPhotoFile, customPhoto)
            isCustomPhoto -> FALLBACK_CUSTOM_SPINE_COLOR
            else -> builtIn!!.spineColor.toArgb()
        }

        // 1. Clean Matte Cloth Spine Strip: restrained 2D sheen lets 3D curved spine normals & cloth shader lead lighting
        val spinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = resolvedSpineColor }
        canvas.drawRect(0f, 0f, spineW, h, spinePaint)
        val spineSheen = Paint().apply {
            shader = LinearGradient(
                0f, 0f, spineW, 0f,
                intArrayOf(
                    Color.argb(SPINE_SHEEN_LEFT_SHADOW_ALPHA, 0, 0, 0),
                    Color.argb(SPINE_SHEEN_HIGHLIGHT_ALPHA, 255, 255, 255),
                    Color.TRANSPARENT,
                    Color.argb(SPINE_SHEEN_HINGE_SHADOW_ALPHA, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.22f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, spineW, h, spineSheen)

        // 2. Main Cover Panel Artwork
        canvas.save()
        canvas.translate(panelLeft, 0f)
        canvas.clipRect(0f, 0f, panelW, h)

        when {
            isCustomPhoto && customPhoto != null -> {
                drawCroppedCoverBitmap(
                    canvas = canvas,
                    src = customPhoto,
                    dstW = panelW,
                    dstH = h,
                    cropScale = journal.coverCropScale,
                    cropOffsetX = journal.coverCropOffsetX,
                    cropOffsetY = journal.coverCropOffsetY
                )
            }
            isCustomPhoto -> {
                drawNeutralFallbackCloth(canvas, panelW, h)
            }
            builtIn!!.type == CoverArtType.VIDEO_2025_APPLE -> draw2025Apple(context, canvas, panelW, h)
            builtIn.type == CoverArtType.VIDEO_2024_MEADOW -> draw2024Meadow(context, canvas, panelW, h)
            builtIn.type == CoverArtType.VIDEO_2023_DIARY -> draw2023Diary(
                context = context,
                canvas = canvas,
                w = panelW,
                h = h,
                title = journal.title,
                includeTitle = journal.coverShowTitle
            )
            builtIn.type == CoverArtType.VIDEO_2022_TIGER -> draw2022Tiger(
                context = context,
                canvas = canvas,
                w = panelW,
                h = h,
                title = journal.title,
                includeTitle = journal.coverShowTitle
            )
            builtIn.type == CoverArtType.VIDEO_2021_MINIMAL -> draw2021Minimal(context, canvas, panelW, h)
            builtIn.type == CoverArtType.DRAWABLE && builtIn.drawableRes != null -> {
                val resBmp = runCatching { BitmapFactory.decodeResource(context.resources, builtIn.drawableRes) }.getOrNull()
                if (resBmp != null) {
                    drawCenterCropBitmap(canvas, resBmp, panelW, h)
                    resBmp.recycle()
                } else {
                    drawProceduralCloth(
                        canvas = canvas,
                        builtIn = builtIn,
                        w = panelW,
                        h = h,
                        title = journal.title,
                        includeTitle = journal.coverShowTitle
                    )
                }
            }
            else -> drawProceduralCloth(
                canvas = canvas,
                builtIn = builtIn,
                w = panelW,
                h = h,
                title = journal.title,
                includeTitle = journal.coverShowTitle
            )
        }

        // Crisp debossed hinge groove right beside the cloth spine (iOS Paper hardbound signature)
        val hingeDark = Paint().apply {
            color = Color.argb(56, 0, 0, 0)
            strokeWidth = (w * 0.0042f).coerceAtLeast(1.8f)
        }
        val hingeLight = Paint().apply {
            color = Color.argb(72, 255, 255, 255)
            strokeWidth = (w * 0.0035f).coerceAtLeast(1.5f)
        }
        canvas.drawLine(1.0f, 0f, 1.0f, h, hingeDark)
        canvas.drawLine(3.2f, 0f, 3.2f, h, hingeLight)
        canvas.restore()

        return bmp
    }

    /**
     * Lightweight cached thumbnail renderer for built-in covers (used by the Cover Studio
     * built-in grid and procedural cloth swatches). Returns a cached immutable-by-convention
     * [Bitmap] — callers must NOT recycle the returned instance.
     */
    fun renderBuiltInCoverThumbnail(
        context: Context,
        builtIn: BuiltInCover,
        width: Int = 144,
        height: Int = 196,
        includeTitle: Boolean = false,
        title: String = ""
    ): Bitmap {
        val safeW = width.coerceAtLeast(16)
        val safeH = height.coerceAtLeast(16)
        val normalizedTitle = if (includeTitle) title.trim() else ""
        val cacheKey = "${builtIn.id}|${builtIn.type.name}|${safeW}x${safeH}|$includeTitle|$normalizedTitle"
        builtInThumbnailCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
        }

        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val w = safeW.toFloat()
        val h = safeH.toFloat()

        val spineW = w * 0.105f
        val panelLeft = spineW
        val panelW = w - spineW

        // 1. Matte cloth spine with subtle cylindrical sheen
        val spinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = builtIn.spineColor.toArgb() }
        canvas.drawRect(0f, 0f, spineW, h, spinePaint)
        val spineSheen = Paint().apply {
            shader = LinearGradient(
                0f, 0f, spineW, 0f,
                intArrayOf(
                    Color.argb(34, 0, 0, 0),
                    Color.argb(24, 255, 255, 255),
                    Color.TRANSPARENT,
                    Color.argb(36, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.22f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, spineW, h, spineSheen)

        // 2. Main cover panel
        canvas.save()
        canvas.translate(panelLeft, 0f)
        canvas.clipRect(0f, 0f, panelW, h)
        when {
            builtIn.type == CoverArtType.VIDEO_2025_APPLE -> draw2025Apple(context, canvas, panelW, h)
            builtIn.type == CoverArtType.VIDEO_2024_MEADOW -> draw2024Meadow(context, canvas, panelW, h)
            builtIn.type == CoverArtType.VIDEO_2023_DIARY -> draw2023Diary(
                context = context,
                canvas = canvas,
                w = panelW,
                h = h,
                title = normalizedTitle,
                includeTitle = includeTitle
            )
            builtIn.type == CoverArtType.VIDEO_2022_TIGER -> draw2022Tiger(
                context = context,
                canvas = canvas,
                w = panelW,
                h = h,
                title = normalizedTitle,
                includeTitle = includeTitle
            )
            builtIn.type == CoverArtType.VIDEO_2021_MINIMAL -> draw2021Minimal(context, canvas, panelW, h)
            builtIn.type == CoverArtType.DRAWABLE && builtIn.drawableRes != null -> {
                val resBmp = runCatching { BitmapFactory.decodeResource(context.resources, builtIn.drawableRes) }.getOrNull()
                if (resBmp != null) {
                    drawCenterCropBitmap(canvas, resBmp, panelW, h)
                    resBmp.recycle()
                } else {
                    drawProceduralCloth(canvas, builtIn, panelW, h, normalizedTitle, includeTitle)
                }
            }
            else -> drawProceduralCloth(canvas, builtIn, panelW, h, normalizedTitle, includeTitle)
        }

        // Debossed hinge groove
        val hingeDark = Paint().apply {
            color = Color.argb(56, 0, 0, 0)
            strokeWidth = (w * 0.006f).coerceAtLeast(1.0f)
        }
        val hingeLight = Paint().apply {
            color = Color.argb(68, 255, 255, 255)
            strokeWidth = (w * 0.005f).coerceAtLeast(1.0f)
        }
        canvas.drawLine(0.8f, 0f, 0.8f, h, hingeDark)
        canvas.drawLine(2.2f, 0f, 2.2f, h, hingeLight)
        canvas.restore()

        builtInThumbnailCache.put(cacheKey, bmp)
        return bmp
    }

    private fun drawNeutralFallbackCloth(canvas: Canvas, w: Float, h: Float) {
        val bg = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                FALLBACK_CUSTOM_CLOTH_PRIMARY,
                FALLBACK_CUSTOM_CLOTH_SECONDARY,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bg)
        val linePaint = Paint().apply { color = Color.argb(14, 255, 255, 255); strokeWidth = 1.4f }
        var y = 0f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, linePaint)
            y += 10f
        }
    }

    /**
     * Crisp layered paper-stack striations for thick recessed PaperBlock 3D fore-edges.
     * Mapped across Z-depth via RoundedThickCardMesh rim UVs so stacked sheets catch light cleanly.
     */
    fun createPaperBlockEdgeBitmap(size: Int = 256): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Warm luminous cream-ivory stacked paper base matching reference angled 3D book
        canvas.drawColor(Color.parseColor("#FAF6EE"))
        val linePaint = Paint().apply { strokeWidth = 1.4f }
        for (i in 0 until size step 3) {
            linePaint.color = when {
                i % 18 == 0 -> Color.argb(82, 118, 112, 104)
                i % 9 == 0 -> Color.argb(52, 142, 136, 128)
                i % 6 == 0 -> Color.argb(30, 164, 158, 150)
                else -> Color.argb(18, 184, 178, 168)
            }
            canvas.drawLine(i.toFloat(), 0f, i.toFloat(), size.toFloat(), linePaint)
        }
        // Subtle bright highlight band along the middle of the stacked sheets + soft AO near overhanging boards
        val edgeAo = Paint().apply {
            shader = LinearGradient(
                0f, 0f, size.toFloat(), 0f,
                intArrayOf(
                    Color.argb(72, 52, 54, 68),
                    Color.argb(18, 68, 70, 82),
                    Color.argb(22, 255, 253, 246),
                    Color.argb(22, 255, 253, 246),
                    Color.argb(18, 68, 70, 82),
                    Color.argb(72, 52, 54, 68)
                ),
                floatArrayOf(0f, 0.09f, 0.28f, 0.72f, 0.91f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), edgeAo)
        return bmp
    }

    /**
     * Warm cotton cream endpaper texture shown on the interior side of FrontCover when open.
     */
    fun createEndpaperBitmap(size: Int = 256): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.parseColor("#F5F2EA"))
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, size.toFloat(), 0f,
                intArrayOf(Color.argb(34, 0, 0, 0), Color.TRANSPARENT, Color.argb(22, 255, 255, 255)),
                floatArrayOf(0f, 0.18f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        return bmp
    }

    /**
     * Neutral solid white 4x4 fallback texture.
     */
    fun createSolidColorBitmap(colorInt: Int): Bitmap {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(colorInt)
        return bmp
    }

    /**
     * Screenshot 3: High-DPI anti-aliased dark-translucent circular sliders badge rendered directly
     * inside OpenGL on the focused book's FrontCover transform (0-frame lag, 0.0px jitter!).
     */
    fun createCoverBadgeBitmap(size: Int = 160): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val radius = size * 0.44f

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // Translucent charcoal frosted circle
        p.style = Paint.Style.FILL
        p.color = Color.argb(176, 26, 28, 38)
        canvas.drawCircle(cx, cy, radius, p)

        // Subtle crisp white rim highlight
        p.style = Paint.Style.STROKE
        p.strokeWidth = size * 0.018f
        p.color = Color.argb(56, 255, 255, 255)
        canvas.drawCircle(cx, cy, radius - size * 0.01f, p)

        // Two horizontal slider tracks with hollow-centered white knobs (1:1 Screenshot 3 Tune icon)
        val lineLeft = size * 0.29f
        val lineRight = size * 0.71f
        val topY = size * 0.415f
        val botY = size * 0.585f
        val trackStroke = size * 0.044f
        val knobR = size * 0.068f

        p.style = Paint.Style.STROKE
        p.strokeWidth = trackStroke
        p.strokeCap = Paint.Cap.ROUND
        p.color = Color.argb(245, 255, 255, 255)
        canvas.drawLine(lineLeft, topY, lineRight, topY, p)
        canvas.drawLine(lineLeft, botY, lineRight, botY, p)

        // Top slider knob on right-center; bottom slider knob on left-center
        val knob1X = size * 0.58f
        val knob2X = size * 0.42f
        p.style = Paint.Style.FILL
        p.color = Color.argb(215, 28, 30, 40)
        canvas.drawCircle(knob1X, topY, knobR, p)
        canvas.drawCircle(knob2X, botY, knobR, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = trackStroke * 0.95f
        p.color = Color.argb(248, 255, 255, 255)
        canvas.drawCircle(knob1X, topY, knobR, p)
        canvas.drawCircle(knob2X, botY, knobR, p)

        return bmp
    }

    /**
     * High-DPI anti-aliased unselected circular ring badge for 3D Grid multi-select cards:
     * translucent charcoal fill (#661C202E) with crisp white outer ring stroke.
     */
    fun createSelectRingBadgeBitmap(size: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val strokeW = size * 0.085f
        val radius = size * 0.44f - strokeW * 0.5f

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL
        p.color = Color.argb(102, 28, 32, 46)
        canvas.drawCircle(cx, cy, radius, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = strokeW
        p.color = Color.WHITE
        canvas.drawCircle(cx, cy, radius, p)

        return bmp
    }

    /**
     * High-DPI anti-aliased selected circular check badge for 3D Grid multi-select cards:
     * vivid iOS Paper green fill (#34C759) with crisp white outer ring stroke and centered white checkmark.
     */
    fun createSelectCheckedBadgeBitmap(size: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val strokeW = size * 0.085f
        val radius = size * 0.44f - strokeW * 0.5f

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#34C759")
        canvas.drawCircle(cx, cy, radius, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = strokeW
        p.color = Color.WHITE
        canvas.drawCircle(cx, cy, radius, p)

        val checkPath = Path().apply {
            moveTo(size * 0.30f, size * 0.51f)
            lineTo(size * 0.44f, size * 0.65f)
            lineTo(size * 0.71f, size * 0.36f)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = size * 0.105f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = Color.WHITE
        canvas.drawPath(checkPath, p)

        return bmp
    }

    private fun drawCenterCropBitmap(canvas: Canvas, src: Bitmap, dstW: Float, dstH: Float) {
        drawCroppedCoverBitmap(
            canvas = canvas,
            src = src,
            dstW = dstW,
            dstH = dstH,
            cropScale = DEFAULT_COVER_CROP_SCALE,
            cropOffsetX = DEFAULT_COVER_CROP_OFFSET,
            cropOffsetY = DEFAULT_COVER_CROP_OFFSET
        )
    }

    private fun drawCroppedCoverBitmap(
        canvas: Canvas,
        src: Bitmap,
        dstW: Float,
        dstH: Float,
        cropScale: Float,
        cropOffsetX: Float,
        cropOffsetY: Float
    ) {
        val clamped = clampCoverCrop(
            srcWidth = src.width.toFloat(),
            srcHeight = src.height.toFloat(),
            panelWidth = dstW,
            panelHeight = dstH,
            scale = cropScale,
            offsetX = cropOffsetX,
            offsetY = cropOffsetY
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, Rect(0, 0, src.width, src.height), clamped.dstRect, paint)
    }

    /**
     * Screenshot 3 Center Hero Cover: Bauhaus Multicolor Geometric Mosaic on Dark Teal Spine.
     */
    private fun draw2025Apple(@Suppress("UNUSED_PARAMETER") context: Context, canvas: Canvas, w: Float, h: Float) {
        val cRed = Color.parseColor("#F04E4E")
        val cCoral = Color.parseColor("#F37E82")
        val cMint = Color.parseColor("#63C7C4")
        val cTealDark = Color.parseColor("#1D3944")
        val cYellow = Color.parseColor("#F8CA5D")
        val cCream = Color.parseColor("#F6ECD7")

        val cols = 3
        val rows = 5
        val cw = w / cols.toFloat()
        val ch = h / rows.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        fun cellRect(c: Int, r: Int) = RectF(c * cw, r * ch, (c + 1) * cw + 0.8f, (r + 1) * ch + 0.8f)

        fun drawTri(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, color: Int) {
            p.color = color
            val path = Path().apply {
                moveTo(x0, y0)
                lineTo(x1, y1)
                lineTo(x2, y2)
                close()
            }
            canvas.drawPath(path, p)
        }

        // Row 0: [Yellow/Red diagonal] [Hourglass Mint/Navy] [Red with Cream Ring]
        var r0c0 = cellRect(0, 0)
        p.color = cYellow; canvas.drawRect(r0c0, p)
        drawTri(r0c0.left, r0c0.top, r0c0.right, r0c0.top, r0c0.left, r0c0.bottom, cRed)

        var r0c1 = cellRect(1, 0)
        p.color = cMint; canvas.drawRect(r0c1, p)
        drawTri(r0c1.left, r0c1.top, r0c1.right, r0c1.top, r0c1.centerX(), r0c1.centerY(), cTealDark)
        drawTri(r0c1.left, r0c1.bottom, r0c1.right, r0c1.bottom, r0c1.centerX(), r0c1.centerY(), cTealDark)

        var r0c2 = cellRect(2, 0)
        p.color = cRed; canvas.drawRect(r0c2, p)
        p.color = cCream; canvas.drawCircle(r0c2.centerX(), r0c2.centerY(), cw * 0.34f, p)
        p.color = cRed; canvas.drawCircle(r0c2.centerX(), r0c2.centerY(), cw * 0.16f, p)

        // Row 1: [Cream w/ Mint Block] [Coral w/ 4 Red Dots] [Mint w/ Cream Triangle]
        val r1c0 = cellRect(0, 1)
        p.color = cCream; canvas.drawRect(r1c0, p)
        p.color = cMint; canvas.drawRect(r1c0.left, r1c0.top + ch * 0.25f, r1c0.left + cw * 0.45f, r1c0.bottom - ch * 0.25f, p)

        val r1c1 = cellRect(1, 1)
        p.color = cCoral; canvas.drawRect(r1c1, p)
        p.color = cRed
        val dOff = cw * 0.17f
        canvas.drawCircle(r1c1.centerX() - dOff, r1c1.centerY() - dOff, cw * 0.11f, p)
        canvas.drawCircle(r1c1.centerX() + dOff, r1c1.centerY() - dOff, cw * 0.11f, p)
        canvas.drawCircle(r1c1.centerX() - dOff, r1c1.centerY() + dOff, cw * 0.11f, p)
        canvas.drawCircle(r1c1.centerX() + dOff, r1c1.centerY() + dOff, cw * 0.11f, p)

        val r1c2 = cellRect(2, 1)
        p.color = cMint; canvas.drawRect(r1c2, p)
        drawTri(r1c2.left, r1c2.bottom, r1c2.right, r1c2.bottom, r1c2.centerX(), r1c2.centerY() - ch * 0.04f, cCream)

        // Row 2: [Navy solid + corner] [Red w/ Yellow Dot] [Mint/Navy split + Yellow right tri]
        val r2c0 = cellRect(0, 2)
        p.color = cTealDark; canvas.drawRect(r2c0, p)

        val r2c1 = cellRect(1, 2)
        p.color = cRed; canvas.drawRect(r2c1, p)
        p.color = cYellow; canvas.drawCircle(r2c1.centerX(), r2c1.centerY(), cw * 0.15f, p)

        val r2c2 = cellRect(2, 2)
        p.color = cMint; canvas.drawRect(r2c2, p)
        drawTri(r2c2.left, r2c2.top, r2c2.right, r2c2.top, r2c2.right, r2c2.bottom, cTealDark)
        drawTri(r2c2.right, r2c2.top + ch * 0.25f, r2c2.right, r2c2.bottom - ch * 0.15f, r2c2.centerX() + cw * 0.10f, r2c2.centerY(), cYellow)

        // Row 3: [Mint w/ Cream square] [Coral w/ Cream top tri] [Yellow w/ Navy Ring]
        val r3c0 = cellRect(0, 3)
        p.color = cMint; canvas.drawRect(r3c0, p)
        p.color = cCream; canvas.drawRect(r3c0.left, r3c0.top + ch * 0.28f, r3c0.left + cw * 0.48f, r3c0.bottom - ch * 0.28f, p)

        val r3c1 = cellRect(1, 3)
        p.color = cCoral; canvas.drawRect(r3c1, p)
        drawTri(r3c1.left, r3c1.top, r3c1.right, r3c1.top, r3c1.centerX(), r3c1.centerY() + ch * 0.06f, cCream)

        val r3c2 = cellRect(2, 3)
        p.color = cYellow; canvas.drawRect(r3c2, p)
        p.color = cTealDark; canvas.drawCircle(r3c2.centerX(), r3c2.centerY(), cw * 0.28f, p)
        p.color = cYellow; canvas.drawCircle(r3c2.centerX(), r3c2.centerY(), cw * 0.11f, p)

        // Row 4: [Red solid] [Navy w/ 9 Mint Dots] [Mint/Red Diagonal]
        val r4c0 = cellRect(0, 4)
        p.color = cRed; canvas.drawRect(r4c0, p)

        val r4c1 = cellRect(1, 4)
        p.color = cTealDark; canvas.drawRect(r4c1, p)
        p.color = cMint
        val step = cw * 0.21f
        for (gx in -1..1) {
            for (gy in -1..1) {
                canvas.drawCircle(r4c1.centerX() + gx * step, r4c1.centerY() + gy * step, cw * 0.068f, p)
            }
        }

        val r4c2 = cellRect(2, 4)
        p.color = cMint; canvas.drawRect(r4c2, p)
        drawTri(r4c2.right, r4c2.top, r4c2.right, r4c2.bottom, r4c2.left, r4c2.bottom, cRed)
    }

    /**
     * Screenshot 3 Left Cover: Warm Golden Botanical Pears & Leaves on Sage Green Spine.
     */
    private fun draw2024Meadow(@Suppress("UNUSED_PARAMETER") context: Context, canvas: Canvas, w: Float, h: Float) {
        canvas.drawColor(Color.parseColor("#F5BD2E"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        fun drawPear(cx: Float, cy: Float, scale: Float, angleDeg: Float) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(angleDeg)
            val pear = Path().apply {
                moveTo(0f, -scale * 0.78f)
                cubicTo(scale * 0.24f, -scale * 0.72f, scale * 0.34f, -scale * 0.25f, scale * 0.52f, scale * 0.14f)
                cubicTo(scale * 0.65f, scale * 0.48f, scale * 0.38f, scale * 0.78f, 0f, scale * 0.78f)
                cubicTo(-scale * 0.38f, scale * 0.78f, -scale * 0.65f, scale * 0.48f, -scale * 0.52f, scale * 0.14f)
                cubicTo(-scale * 0.34f, -scale * 0.25f, -scale * 0.24f, -scale * 0.72f, 0f, -scale * 0.78f)
                close()
            }
            p.style = Paint.Style.FILL
            p.color = Color.parseColor("#EE8624")
            canvas.drawPath(pear, p)
            // Tiny dark stem
            p.style = Paint.Style.STROKE
            p.strokeWidth = scale * 0.06f
            p.strokeCap = Paint.Cap.ROUND
            p.color = Color.parseColor("#2B4930")
            canvas.drawLine(0f, -scale * 0.76f, scale * 0.08f, -scale * 0.96f, p)
            p.style = Paint.Style.FILL
            canvas.restore()
        }

        fun drawFernBranch(x0: Float, y0: Float, len: Float, angleDeg: Float) {
            canvas.save()
            canvas.translate(x0, y0)
            canvas.rotate(angleDeg)
            p.style = Paint.Style.STROKE
            p.strokeWidth = w * 0.008f
            p.strokeCap = Paint.Cap.ROUND
            p.color = Color.parseColor("#21472E")
            canvas.drawLine(0f, 0f, 0f, -len, p)
            val pairs = 6
            for (i in 1..pairs) {
                val fy = -len * (i.toFloat() / (pairs + 0.5f))
                val lw = len * 0.22f * (1f - i * 0.07f)
                canvas.drawLine(0f, fy, -lw, fy - lw * 0.45f, p)
                canvas.drawLine(0f, fy, lw, fy - lw * 0.45f, p)
            }
            p.style = Paint.Style.FILL
            canvas.restore()
        }

        fun drawCreamBerry(cx: Float, cy: Float, r: Float) {
            p.style = Paint.Style.FILL
            p.color = Color.parseColor("#FBF4DF")
            canvas.drawCircle(cx, cy, r, p)
            p.color = Color.parseColor("#3E3828")
            canvas.drawCircle(cx - r * 0.32f, cy - r * 0.22f, r * 0.11f, p)
            canvas.drawCircle(cx + r * 0.25f, cy - r * 0.10f, r * 0.10f, p)
            canvas.drawCircle(cx - r * 0.08f, cy + r * 0.30f, r * 0.11f, p)
        }

        fun drawLeafBlob(cx: Float, cy: Float, rx: Float, ry: Float, angleDeg: Float, colorHex: String) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(angleDeg)
            p.style = Paint.Style.FILL
            p.color = Color.parseColor(colorHex)
            canvas.drawOval(RectF(-rx, -ry, rx, ry), p)
            canvas.restore()
        }

        // Scattered warm pears
        drawPear(w * 0.25f, h * 0.24f, w * 0.15f, 38f)
        drawPear(w * 0.86f, h * 0.65f, w * 0.16f, -32f)
        drawPear(w * 0.20f, h * 0.77f, w * 0.15f, -40f)
        drawPear(w * 0.61f, h * 0.90f, w * 0.14f, 6f)

        // Botanical fern stems
        drawFernBranch(w * 0.76f, h * 0.37f, h * 0.21f, -22f)
        drawFernBranch(w * 0.94f, h * 0.14f, h * 0.16f, -64f)
        drawFernBranch(w * 0.15f, h * 0.56f, h * 0.17f, 24f)
        drawFernBranch(w * 0.50f, h * 0.85f, h * 0.13f, 8f)
        drawFernBranch(w * 0.82f, h * 0.92f, h * 0.14f, -18f)

        // Olive & crimson leaf accents
        drawLeafBlob(w * 0.18f, h * 0.13f, w * 0.08f, w * 0.032f, -24f, "#DE4728")
        drawLeafBlob(w * 0.64f, h * 0.13f, w * 0.075f, w * 0.030f, 18f, "#DE4728")
        drawLeafBlob(w * 0.30f, h * 0.46f, w * 0.08f, w * 0.036f, -35f, "#5C7536")
        drawLeafBlob(w * 0.69f, h * 0.51f, w * 0.085f, w * 0.038f, -16f, "#5C7536")
        drawLeafBlob(w * 0.42f, h * 0.73f, w * 0.08f, w * 0.036f, 42f, "#5C7536")
        drawLeafBlob(w * 0.37f, h * 0.82f, w * 0.07f, w * 0.028f, 62f, "#DE4728")

        // Dotted cream berries
        drawCreamBerry(w * 0.34f, h * 0.10f, w * 0.062f)
        drawCreamBerry(w * 0.88f, h * 0.47f, w * 0.068f)
        drawCreamBerry(w * 0.28f, h * 0.69f, w * 0.062f)
        drawCreamBerry(w * 0.56f, h * 0.46f, w * 0.056f)

        // Small coral red berry clusters
        p.color = Color.parseColor("#E04926")
        val clusterPoints = listOf(
            0.40f to 0.34f, 0.44f to 0.32f, 0.42f to 0.37f,
            0.54f to 0.59f, 0.58f to 0.57f, 0.56f to 0.62f,
            0.16f to 0.90f, 0.20f to 0.88f, 0.22f to 0.92f
        )
        clusterPoints.forEach { (bx, by) ->
            canvas.drawCircle(w * bx, h * by, w * 0.018f, p)
        }
    }

    /**
     * Screenshot 3 Right-1 Cover: Minimal Sunny Mustard Yellow Cloth Hardcover.
     */
    private fun draw2023Diary(
        @Suppress("UNUSED_PARAMETER") context: Context,
        canvas: Canvas,
        w: Float,
        h: Float,
        title: String,
        includeTitle: Boolean = false
    ) {
        val primary = Color.parseColor("#F5BF2B")
        val secondary = Color.parseColor("#EBAD1D")
        val bg = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                primary,
                secondary,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bg)
        // Ultra-fine matte cloth weave texture
        val weave = Paint().apply { color = Color.argb(11, 255, 255, 255); strokeWidth = 1.2f }
        var y = 0f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, weave)
            y += 9f
        }
        if (includeTitle) {
            drawClothCoverTitle(canvas, title, w, h, primary, secondary)
        }
    }

    /**
     * Screenshot 3 Right-2 Cover: Rich Vermilion Terracotta Cloth Hardcover.
     */
    private fun draw2022Tiger(
        @Suppress("UNUSED_PARAMETER") context: Context,
        canvas: Canvas,
        w: Float,
        h: Float,
        title: String,
        includeTitle: Boolean = false
    ) {
        val primary = Color.parseColor("#DF4A2B")
        val secondary = Color.parseColor("#D13F23")
        val bg = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                primary,
                secondary,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bg)
        val weave = Paint().apply { color = Color.argb(12, 255, 255, 255); strokeWidth = 1.2f }
        var y = 0f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, weave)
            y += 9f
        }
        if (includeTitle) {
            drawClothCoverTitle(canvas, title, w, h, primary, secondary)
        }
    }

    /**
     * Screenshot 1 Hero Cover: Warm Cream Hardcover with Hand-Drawn Blue Ink Frame & Walking Character.
     */
    private fun draw2021Minimal(@Suppress("UNUSED_PARAMETER") context: Context, canvas: Canvas, w: Float, h: Float) {
        canvas.drawColor(Color.parseColor("#ECEAE4"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Painterly cobalt-blue rectangle panel in center
        val frameRect = RectF(w * 0.14f, h * 0.14f, w * 0.86f, h * 0.82f)
        p.color = Color.parseColor("#1D72B4")
        canvas.drawRoundRect(frameRect, w * 0.08f, w * 0.06f, p)

        // Loose light-blue sketchy scribble loops inside blue panel
        p.style = Paint.Style.STROKE
        p.color = Color.argb(64, 154, 212, 245)
        p.strokeWidth = w * 0.008f
        canvas.drawCircle(w * 0.34f, h * 0.32f, w * 0.14f, p)
        canvas.drawCircle(w * 0.66f, h * 0.36f, w * 0.13f, p)
        canvas.drawCircle(w * 0.42f, h * 0.64f, w * 0.16f, p)

        // Hand-drawn slightly organic ink border around blue panel
        p.color = Color.parseColor("#181A1E")
        p.strokeWidth = w * 0.011f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        canvas.drawRoundRect(
            RectF(frameRect.left - w * 0.01f, frameRect.top + h * 0.005f, frameRect.right + w * 0.006f, frameRect.bottom - h * 0.006f),
            w * 0.07f, w * 0.055f, p
        )

        // Large warm-white moon/balloon circle behind walking figure
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#E3E8EC")
        canvas.drawCircle(w * 0.51f, h * 0.42f, w * 0.24f, p)
        p.style = Paint.Style.STROKE
        p.color = Color.parseColor("#181A1E")
        p.strokeWidth = w * 0.016f
        canvas.drawCircle(w * 0.51f, h * 0.42f, w * 0.24f, p)

        // Minimal whimsical white walking character in crisp black ink
        val figBody = Path().apply {
            moveTo(w * 0.44f, h * 0.55f)
            lineTo(w * 0.57f, h * 0.55f)
            lineTo(w * 0.58f, h * 0.67f)
            lineTo(w * 0.64f, h * 0.72f)
            lineTo(w * 0.59f, h * 0.75f)
            lineTo(w * 0.51f, h * 0.69f)
            lineTo(w * 0.46f, h * 0.76f)
            lineTo(w * 0.41f, h * 0.74f)
            lineTo(w * 0.44f, h * 0.65f)
            close()
        }
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#E8ECEF")
        canvas.drawPath(figBody, p)
        canvas.drawCircle(w * 0.51f, h * 0.50f, w * 0.095f, p)

        p.style = Paint.Style.STROKE
        p.color = Color.parseColor("#181A1E")
        p.strokeWidth = w * 0.015f
        canvas.drawPath(figBody, p)
        canvas.drawCircle(w * 0.51f, h * 0.50f, w * 0.095f, p)
    }

    private fun drawProceduralCloth(
        canvas: Canvas,
        builtIn: BuiltInCover,
        w: Float,
        h: Float,
        title: String,
        includeTitle: Boolean = false
    ) {
        val primary = builtIn.primaryColor.toArgb()
        val secondary = builtIn.secondaryColor.toArgb()
        val accent = builtIn.accentColor.toArgb()
        val isLightBase = shouldUseDarkTitleInk(primary, secondary)

        val bg = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                primary,
                secondary,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bg)

        when (builtIn.type) {
            CoverArtType.SOLID_CLOTH -> drawSolidClothTexture(canvas, w, h, isLightBase)
            CoverArtType.LINEN_STRIPE -> drawLinenStripeTexture(canvas, w, h, accent, isLightBase)
            CoverArtType.ARCH_MINIMAL -> drawArchMinimalTexture(canvas, w, h, accent, isLightBase)
            CoverArtType.BOTANICAL_MINIMAL -> drawBotanicalMinimalTexture(canvas, w, h, accent, isLightBase)
            else -> drawSolidClothTexture(canvas, w, h, isLightBase)
        }

        if (includeTitle) {
            drawClothCoverTitle(canvas, title, w, h, primary, secondary)
        }
    }

    /**
     * SOLID_CLOTH: Fine leather/cloth pebble micro-grain with tactile diagonal cross-hatch
     * and a subtle perimeter blind-embossed edge shadow.
     */
    private fun drawSolidClothTexture(
        canvas: Canvas,
        w: Float,
        h: Float,
        isLightBase: Boolean
    ) {
        val step = (w / 46f).coerceIn(3.5f, 10f)
        val dotRadius = (step * 0.24f).coerceIn(0.8f, 2.0f)
        val lightGrain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(if (isLightBase) 28 else 22, 255, 255, 255)
        }
        val darkGrain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(if (isLightBase) 22 else 34, 0, 0, 0)
        }

        // Deterministic pebble stipple grain across the leather/cloth surface
        var row = 0
        var y = step * 0.5f
        while (y < h) {
            var col = 0
            val offsetX = if (row % 2 == 0) 0f else step * 0.5f
            var x = offsetX
            while (x < w) {
                val hash = ((col * 73856093) xor (row * 19349663)) and 0xFF
                val jitterX = ((hash and 0x0F) / 15f - 0.5f) * step * 0.45f
                val jitterY = (((hash shr 4) and 0x0F) / 15f - 0.5f) * step * 0.45f
                val cx = x + jitterX
                val cy = y + jitterY
                if (hash % 3 == 0) {
                    canvas.drawCircle(cx, cy, dotRadius * 1.15f, darkGrain)
                } else if (hash % 2 == 0) {
                    canvas.drawCircle(cx, cy, dotRadius * 0.9f, lightGrain)
                }
                x += step
                col++
            }
            y += step
            row++
        }

        // Subtle fine woven diagonal sheen
        val microWeave = Paint().apply {
            color = Color.argb(if (isLightBase) 14 else 12, 255, 255, 255)
            strokeWidth = (w * 0.0022f).coerceAtLeast(0.8f)
        }
        val diagStep = (w / 24f).coerceIn(6f, 20f)
        var d = -h
        while (d < w + h) {
            canvas.drawLine(d, 0f, d + h * 0.35f, h, microWeave)
            d += diagStep
        }

        // Soft perimeter tactile edge vignette
        val edgeFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(if (isLightBase) 26 else 36, 0, 0, 0)
            strokeWidth = (w * 0.012f).coerceIn(2f, 6f)
        }
        val inset = edgeFrame.strokeWidth * 0.5f
        canvas.drawRect(inset, inset, w - inset, h - inset, edgeFrame)
    }

    /**
     * LINEN_STRIPE: Woven warp-and-weft linen threads layered with crisp vertical bookcloth
     * pinstripes in subtle accent/highlight tones.
     */
    private fun drawLinenStripeTexture(
        canvas: Canvas,
        w: Float,
        h: Float,
        accentColor: Int,
        isLightBase: Boolean
    ) {
        // 1. Alternating subtle vertical linen bands + fine vertical pinstripes
        val stripePeriod = (w / 10f).coerceIn(10f, 48f)
        val bandPaint = Paint().apply {
            style = Paint.Style.FILL
            color = Color.argb(if (isLightBase) 18 else 24, 0, 0, 0)
        }
        val accentStripePaint = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.argb(
                if (isLightBase) 72 else 82,
                Color.red(accentColor),
                Color.green(accentColor),
                Color.blue(accentColor)
            )
            strokeWidth = (w * 0.0055f).coerceIn(1.1f, 2.8f)
        }
        val shadowStripePaint = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.argb(if (isLightBase) 28 else 42, 0, 0, 0)
            strokeWidth = (w * 0.004f).coerceIn(0.9f, 2.0f)
        }

        var sx = stripePeriod * 0.5f
        var stripeIdx = 0
        while (sx < w) {
            if (stripeIdx % 2 == 0) {
                canvas.drawRect(sx, 0f, (sx + stripePeriod * 0.48f).coerceAtMost(w), h, bandPaint)
            }
            canvas.drawLine(sx, 0f, sx, h, accentStripePaint)
            canvas.drawLine(sx + accentStripePaint.strokeWidth * 1.4f, 0f, sx + accentStripePaint.strokeWidth * 1.4f, h, shadowStripePaint)
            sx += stripePeriod
            stripeIdx++
        }

        // 2. Horizontal weft & fine vertical warp linen slub weave
        val weaveStep = (w / 48f).coerceIn(3.5f, 9.5f)
        val weftLight = Paint().apply {
            color = Color.argb(if (isLightBase) 24 else 22, 255, 255, 255)
            strokeWidth = (w * 0.0028f).coerceIn(0.8f, 1.5f)
        }
        val weftDark = Paint().apply {
            color = Color.argb(if (isLightBase) 16 else 24, 0, 0, 0)
            strokeWidth = (w * 0.0024f).coerceIn(0.7f, 1.3f)
        }
        var y = 0f
        var row = 0
        while (y < h) {
            canvas.drawLine(0f, y, w, y, if (row % 2 == 0) weftLight else weftDark)
            y += weaveStep
            row++
        }

        val warpPaint = Paint().apply {
            color = Color.argb(if (isLightBase) 18 else 16, 255, 255, 255)
            strokeWidth = (w * 0.0022f).coerceIn(0.7f, 1.2f)
        }
        var x = weaveStep * 0.5f
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, warpPaint)
            x += weaveStep * 1.6f
        }
    }

    /**
     * ARCH_MINIMAL: Blind-debossed architectural arch double-line frame with delicate
     * hot-foil geometric accents, leaving the upper-middle debossed title zone crisp.
     */
    private fun drawArchMinimalTexture(
        canvas: Canvas,
        w: Float,
        h: Float,
        accentColor: Int,
        isLightBase: Boolean
    ) {
        // Subtle fine cotton-paper horizontal grain
        val paperGrain = Paint().apply {
            color = Color.argb(if (isLightBase) 12 else 14, 255, 255, 255)
            strokeWidth = (w * 0.0022f).coerceAtLeast(0.7f)
        }
        val grainStep = (h / 56f).coerceIn(4f, 12f)
        var gy = grainStep
        while (gy < h) {
            canvas.drawLine(0f, gy, w, gy, paperGrain)
            gy += grainStep
        }

        // Architectural arch geometry
        val marginX = w * 0.11f
        val archLeft = marginX
        val archRight = w - marginX
        val archWidth = archRight - archLeft
        val archRadius = archWidth * 0.5f
        val archTop = h * 0.10f
        val archSpringY = archTop + archRadius
        val archBottom = h * 0.89f

        fun buildArchPath(inset: Float): Path {
            val l = archLeft + inset
            val r = archRight - inset
            val t = archTop + inset
            val b = archBottom - inset
            val rad = ((r - l) * 0.5f).coerceAtLeast(2f)
            val springY = (t + rad).coerceAtMost(b)
            return Path().apply {
                moveTo(l, b)
                lineTo(l, springY)
                arcTo(RectF(l, t, r, t + rad * 2f), 180f, 180f, false)
                lineTo(r, b)
                close()
            }
        }

        val outerArch = buildArchPath(0f)
        val innerArch = buildArchPath(w * 0.036f)
        val debossOffset = (w * 0.0045f).coerceIn(1.0f, 2.4f)
        val mainStrokeW = (w * 0.0075f).coerceIn(1.4f, 3.6f)
        val innerStrokeW = (w * 0.0042f).coerceIn(0.9f, 2.0f)

        // Subtle interior tonal fill inside arch for recessed depth
        val archFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(if (isLightBase) 18 else 22, 0, 0, 0)
        }
        canvas.drawPath(outerArch, archFill)

        // Debossed highlight + shadow strokes
        val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(if (isLightBase) 110 else 64, 255, 255, 255)
            strokeWidth = mainStrokeW
        }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(if (isLightBase) 68 else 96, 0, 0, 0)
            strokeWidth = mainStrokeW
        }
        canvas.save()
        canvas.translate(debossOffset, debossOffset)
        canvas.drawPath(outerArch, highlightPaint)
        canvas.restore()
        canvas.drawPath(outerArch, shadowPaint)

        // Hot-foil accent inner arch line
        val foilStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(
                205,
                Color.red(accentColor),
                Color.green(accentColor),
                Color.blue(accentColor)
            )
            strokeWidth = innerStrokeW
        }
        canvas.drawPath(innerArch, foilStroke)

        // Delicate hot-foil geometric medallion & plinth bar at lower center of arch
        val cx = w * 0.5f
        val cy = h * 0.74f
        val diamondR = (w * 0.048f).coerceIn(5f, 24f)
        val foilFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(
                220,
                Color.red(accentColor),
                Color.green(accentColor),
                Color.blue(accentColor)
            )
        }
        val diamond = Path().apply {
            moveTo(cx, cy - diamondR)
            lineTo(cx + diamondR * 0.72f, cy)
            lineTo(cx, cy + diamondR)
            lineTo(cx - diamondR * 0.72f, cy)
            close()
        }
        canvas.drawPath(diamond, foilFill)

        // Flanking foil hairlines + small dots beside the medallion
        val barGap = diamondR * 1.45f
        val barLen = w * 0.14f
        canvas.drawLine(cx - barGap - barLen, cy, cx - barGap, cy, foilStroke)
        canvas.drawLine(cx + barGap, cy, cx + barGap + barLen, cy, foilStroke)
        val dotR = (w * 0.011f).coerceIn(1.5f, 5.0f)
        canvas.drawCircle(cx, archTop + w * 0.085f, dotR, foilFill)

        // Subtle arch base plinth line
        val plinthY = archBottom - h * 0.045f
        if (plinthY > archSpringY) {
            canvas.drawLine(archLeft + w * 0.08f, plinthY, archRight - w * 0.08f, plinthY, foilStroke)
        }
    }

    /**
     * BOTANICAL_MINIMAL: Low-contrast geometric botanical stem, translucent leaf silhouettes,
     * and fine inner leaf vein watermarks rising gracefully across the cover.
     */
    private fun drawBotanicalMinimalTexture(
        canvas: Canvas,
        w: Float,
        h: Float,
        accentColor: Int,
        isLightBase: Boolean
    ) {
        val veinAlpha = if (isLightBase) 72 else 82
        val leafFillAlpha = if (isLightBase) 28 else 34
        val shadowAlpha = if (isLightBase) 26 else 38

        val accentR = Color.red(accentColor)
        val accentG = Color.green(accentColor)
        val accentB = Color.blue(accentColor)

        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(veinAlpha, accentR, accentG, accentB)
            strokeWidth = (w * 0.007f).coerceIn(1.2f, 3.4f)
            strokeCap = Paint.Cap.ROUND
        }
        val veinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb((veinAlpha * 0.85f).toInt(), accentR, accentG, accentB)
            strokeWidth = (w * 0.0042f).coerceIn(0.8f, 2.0f)
            strokeCap = Paint.Cap.ROUND
        }
        val leafFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(leafFillAlpha, accentR, accentG, accentB)
        }
        val leafShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(shadowAlpha, 0, 0, 0)
            strokeWidth = (w * 0.0048f).coerceIn(0.9f, 2.2f)
        }

        // Main sweeping botanical stem rising from lower-right toward upper-center-right
        val mainStem = Path().apply {
            moveTo(w * 0.78f, h * 0.98f)
            cubicTo(w * 0.62f, h * 0.78f, w * 0.74f, h * 0.56f, w * 0.56f, h * 0.36f)
        }
        // Secondary lower-left sprig for balanced composition
        val leftStem = Path().apply {
            moveTo(w * 0.16f, h * 0.98f)
            cubicTo(w * 0.28f, h * 0.84f, w * 0.24f, h * 0.70f, w * 0.38f, h * 0.58f)
        }
        canvas.drawPath(mainStem, stemPaint)
        canvas.drawPath(leftStem, stemPaint)

        fun drawGeometricLeaf(
            anchorX: Float,
            anchorY: Float,
            angleDeg: Float,
            length: Float,
            halfWidth: Float
        ) {
            canvas.save()
            canvas.translate(anchorX, anchorY)
            canvas.rotate(angleDeg)
            val leafPath = Path().apply {
                moveTo(0f, 0f)
                quadTo(length * 0.48f, -halfWidth, length, 0f)
                quadTo(length * 0.48f, halfWidth, 0f, 0f)
                close()
            }
            canvas.drawPath(leafPath, leafFillPaint)
            canvas.drawPath(leafPath, leafShadowPaint)
            canvas.drawPath(leafPath, veinPaint)
            // Central midrib vein
            canvas.drawLine(0f, 0f, length * 0.88f, 0f, veinPaint)
            // Geometric chevron lateral veins
            for (k in 1..3) {
                val t = k * 0.22f
                val vx = length * t
                val vw = halfWidth * (1f - kotlin.math.abs(t - 0.48f) * 1.35f).coerceAtLeast(0.18f) * 0.68f
                canvas.drawLine(vx, 0f, vx + length * 0.11f, -vw, veinPaint)
                canvas.drawLine(vx, 0f, vx + length * 0.11f, vw, veinPaint)
            }
            canvas.restore()
        }

        // Leaves along main stem (lower-right to mid-right)
        drawGeometricLeaf(w * 0.72f, h * 0.85f, -148f, w * 0.26f, w * 0.088f)
        drawGeometricLeaf(w * 0.71f, h * 0.82f, -38f, w * 0.22f, w * 0.075f)
        drawGeometricLeaf(w * 0.68f, h * 0.69f, -155f, w * 0.29f, w * 0.095f)
        drawGeometricLeaf(w * 0.69f, h * 0.65f, -28f, w * 0.24f, w * 0.082f)
        drawGeometricLeaf(w * 0.65f, h * 0.53f, -145f, w * 0.25f, w * 0.082f)
        drawGeometricLeaf(w * 0.65f, h * 0.50f, -34f, w * 0.21f, w * 0.072f)
        drawGeometricLeaf(w * 0.56f, h * 0.36f, -112f, w * 0.22f, w * 0.070f)

        // Leaves along secondary lower-left sprig
        drawGeometricLeaf(w * 0.23f, h * 0.86f, -40f, w * 0.22f, w * 0.074f)
        drawGeometricLeaf(w * 0.25f, h * 0.75f, -135f, w * 0.19f, w * 0.066f)
        drawGeometricLeaf(w * 0.29f, h * 0.68f, -32f, w * 0.23f, w * 0.078f)
        drawGeometricLeaf(w * 0.38f, h * 0.58f, -68f, w * 0.18f, w * 0.060f)

        // Subtle geometric botanical corner ring watermark
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb((veinAlpha * 0.45f).toInt(), accentR, accentG, accentB)
            strokeWidth = (w * 0.0035f).coerceIn(0.8f, 1.8f)
        }
        canvas.drawCircle(w * 0.74f, h * 0.74f, w * 0.26f, ringPaint)
    }

    internal fun computeRelativeLuminance(colorInt: Int): Float {
        val r = Color.red(colorInt) / 255f
        val g = Color.green(colorInt) / 255f
        val b = Color.blue(colorInt) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    internal fun shouldUseDarkTitleInk(primaryColor: Int, secondaryColor: Int): Boolean {
        val avgR = (Color.red(primaryColor) + Color.red(secondaryColor)) / 2
        val avgG = (Color.green(primaryColor) + Color.green(secondaryColor)) / 2
        val avgB = (Color.blue(primaryColor) + Color.blue(secondaryColor)) / 2
        return computeRelativeLuminance(Color.rgb(avgR, avgG, avgB)) >= 0.59f
    }

    internal fun layoutClothTitleLines(
        title: String,
        maxWidthPx: Float,
        measureText: (String) -> Float,
        maxLines: Int = 2
    ): List<String> {
        val normalized = title.trim().replace(Regex("\\s+"), " ")
        if (normalized.isEmpty() || maxWidthPx <= 0f || maxLines <= 0) return emptyList()
        if (measureText(normalized) <= maxWidthPx) return listOf(normalized)

        val lines = ArrayList<String>(maxLines)
        var remaining = normalized
        val ellipsis = "…"

        while (remaining.isNotEmpty() && lines.size < maxLines) {
            val isLastLine = lines.size == maxLines - 1
            if (measureText(remaining) <= maxWidthPx) {
                lines.add(remaining)
                break
            }

            if (isLastLine) {
                var end = remaining.length
                while (end > 0) {
                    val candidate = remaining.substring(0, end).trimEnd() + ellipsis
                    if (measureText(candidate) <= maxWidthPx) {
                        lines.add(candidate)
                        break
                    }
                    end--
                }
                if (lines.size < maxLines) {
                    lines.add(ellipsis)
                }
                break
            }

            var fitEnd = 1
            for (i in 1..remaining.length) {
                if (measureText(remaining.substring(0, i)) <= maxWidthPx) {
                    fitEnd = i
                } else {
                    break
                }
            }

            var breakIndex = fitEnd
            if (fitEnd < remaining.length && !remaining[fitEnd].isWhitespace()) {
                val lastSpace = remaining.lastIndexOf(' ', startIndex = fitEnd - 1)
                if (lastSpace > 0) {
                    breakIndex = lastSpace
                }
            }

            val line = remaining.substring(0, breakIndex).trimEnd()
            if (line.isNotEmpty()) {
                lines.add(line)
            } else {
                lines.add(remaining.substring(0, fitEnd))
                breakIndex = fitEnd
            }
            remaining = remaining.substring(breakIndex).trimStart()
        }

        return lines
    }

    private fun drawClothCoverTitle(
        canvas: Canvas,
        title: String,
        w: Float,
        h: Float,
        primaryColor: Int,
        secondaryColor: Int
    ) {
        val leftMargin = w * CLOTH_TITLE_LEFT_MARGIN_RATIO
        val rightMargin = w * CLOTH_TITLE_RIGHT_MARGIN_RATIO
        val maxTextW = (w - leftMargin - rightMargin).coerceAtLeast(1f)
        val textSizePx = (w * 0.082f).coerceIn(16f, 44f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.03f
        }

        val lines = layoutClothTitleLines(
            title = title,
            maxWidthPx = maxTextW,
            measureText = paint::measureText,
            maxLines = 2
        )
        if (lines.isEmpty()) return

        val useDarkInk = shouldUseDarkTitleInk(primaryColor, secondaryColor)
        val textColor = if (useDarkInk) {
            Color.argb(226, 36, 30, 24)
        } else {
            Color.argb(238, 250, 246, 238)
        }
        val debossShadowColor = if (useDarkInk) {
            Color.argb(64, 255, 255, 255)
        } else {
            Color.argb(88, 16, 12, 10)
        }
        val accentRuleColor = if (useDarkInk) {
            Color.argb(72, 36, 30, 24)
        } else {
            Color.argb(88, 250, 246, 238)
        }

        val lineHeight = textSizePx * 1.32f
        val startBaselineY = h * 0.34f
        val debossOffsetY = (h * 0.0024f).coerceIn(1.0f, 2.2f)

        // Subtle blind-debossed accent hairline above title block
        val ruleY = startBaselineY - textSizePx * 1.20f
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentRuleColor
            strokeWidth = (w * 0.0045f).coerceIn(1.2f, 2.4f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(leftMargin, ruleY, leftMargin + (w * 0.14f).coerceAtMost(maxTextW), ruleY, rulePaint)

        for (i in lines.indices) {
            val line = lines[i]
            val baselineY = startBaselineY + i * lineHeight
            paint.color = debossShadowColor
            canvas.drawText(line, leftMargin, baselineY + debossOffsetY, paint)
            paint.color = textColor
            canvas.drawText(line, leftMargin, baselineY, paint)
        }
    }

    internal const val CLOTH_TITLE_LEFT_MARGIN_RATIO = 0.12f
    internal const val CLOTH_TITLE_RIGHT_MARGIN_RATIO = 0.10f
}
