package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasAspectRatioSpec
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperNoteLayoutSpec
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-resolution offscreen renderer & exporter for PNG (opaque or transparent),
 * JPG, and multi-page / bound-spread PDF journals.
 */
object ExportEngine {

    const val EXPORT_WIDTH = 1536
    const val EXPORT_HEIGHT = 2048
    internal const val EXPORT_LONG_EDGE = 2048
    internal const val EXPORT_MAX_DIMENSION = 2048
    internal const val EXPORT_MAX_TOTAL_PIXELS = 3_600_000L
    internal const val PDF_SINGLE_LONG_EDGE = 1200
    internal const val PDF_MAX_TOTAL_PIXELS = 1_440_000L
    internal const val PDF_SPREAD_SLOT_WIDTH = 900
    internal const val PDF_SPREAD_SLOT_HEIGHT = 1200

    /**
     * Computes aspect-ratio-preserving pixel dimensions bounded by [longEdge], [maxDimension],
     * and [maxTotalPixels] to maintain clarity while preventing OOM on extreme ratios.
     */
    internal fun computeExportDimensions(
        aspectRatio: Float?,
        longEdge: Int = EXPORT_LONG_EDGE,
        maxDimension: Int = EXPORT_MAX_DIMENSION,
        maxTotalPixels: Long = EXPORT_MAX_TOTAL_PIXELS
    ): Pair<Int, Int> {
        val safeMaxDim = maxDimension.coerceAtLeast(1)
        val safeLongEdge = longEdge.coerceIn(1, safeMaxDim)
        val safeMaxPixels = maxTotalPixels.coerceAtLeast(1L)
        val resolvedRatio = CanvasAspectRatioSpec.resolveOrDefault(aspectRatio)

        var rawW: Double
        var rawH: Double
        if (resolvedRatio >= 1f) {
            rawW = safeLongEdge.toDouble()
            rawH = safeLongEdge.toDouble() / resolvedRatio.toDouble()
        } else {
            rawH = safeLongEdge.toDouble()
            rawW = safeLongEdge.toDouble() * resolvedRatio.toDouble()
        }

        if (rawW > safeMaxDim || rawH > safeMaxDim) {
            val dimScale = minOf(safeMaxDim.toDouble() / rawW, safeMaxDim.toDouble() / rawH)
            rawW *= dimScale
            rawH *= dimScale
        }

        val totalPixels = rawW * rawH
        if (totalPixels > safeMaxPixels.toDouble()) {
            val areaScale = sqrt(safeMaxPixels.toDouble() / totalPixels)
            rawW *= areaScale
            rawH *= areaScale
        }

        val width = rawW.roundToInt().coerceIn(1, safeMaxDim)
        val height = rawH.roundToInt().coerceIn(1, safeMaxDim)
        return width to height
    }

    internal fun computeSinglePageExportSize(aspectRatio: Float?): Pair<Int, Int> =
        computeExportDimensions(
            aspectRatio = aspectRatio,
            longEdge = EXPORT_LONG_EDGE,
            maxDimension = EXPORT_MAX_DIMENSION,
            maxTotalPixels = EXPORT_MAX_TOTAL_PIXELS
        )

    internal fun computePdfPageSize(aspectRatio: Float?): Pair<Int, Int> =
        computeExportDimensions(
            aspectRatio = aspectRatio,
            longEdge = PDF_SINGLE_LONG_EDGE,
            maxDimension = PDF_SINGLE_LONG_EDGE,
            maxTotalPixels = PDF_MAX_TOTAL_PIXELS
        )

    /**
     * Computes a uniform center-fit destination rectangle for placing a rendered page bitmap
     * inside a fixed spread slot without non-uniform stretching.
     */
    internal fun computeCenterFitRect(
        contentWidth: Float,
        contentHeight: Float,
        slotLeft: Float,
        slotTop: Float,
        slotWidth: Float,
        slotHeight: Float
    ): RectF {
        val safeSlotW = slotWidth.coerceAtLeast(0f)
        val safeSlotH = slotHeight.coerceAtLeast(0f)
        if (contentWidth <= 0f || contentHeight <= 0f || safeSlotW <= 0f || safeSlotH <= 0f) {
            return RectF(slotLeft, slotTop, slotLeft + safeSlotW, slotTop + safeSlotH)
        }
        val scale = minOf(safeSlotW / contentWidth, safeSlotH / contentHeight)
        val drawW = contentWidth * scale
        val drawH = contentHeight * scale
        val left = slotLeft + (safeSlotW - drawW) * 0.5f
        val top = slotTop + (safeSlotH - drawH) * 0.5f
        return RectF(left, top, left + drawW, top + drawH)
    }

    private fun drawSpreadSlotBackdrop(
        canvas: Canvas,
        slotLeft: Float,
        slotWidth: Float,
        slotHeight: Float,
        template: PaperTemplate,
        grainEnabled: Boolean,
        customTintArgb: Long?
    ) {
        val matchingPaperColorArgb = PaperRenderer.getPaperBaseColor(template, customTintArgb).toLong() and 0xFFFFFFFFL
        canvas.save()
        canvas.translate(slotLeft, 0f)
        canvas.clipRect(0f, 0f, slotWidth, slotHeight)
        PaperRenderer.drawPaperBackground(
            canvas = canvas,
            width = slotWidth,
            height = slotHeight,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = grainEnabled,
            isSpreadGutter = false,
            customTintArgb = matchingPaperColorArgb
        )
        canvas.restore()
    }

    internal const val PHOTO_CLARITY_HEADROOM = 1.25f
    internal const val MIN_PHOTO_DECODE_DIMENSION = 64
    internal const val MAX_CACHED_EXPORT_FILES = 10
    internal const val MAX_EXPORT_CACHE_AGE_MS = 24L * 60L * 60L * 1000L

    /**
     * Normalized reference canvas width (in logical note units) shared by both live Compose
     * rendering ([FloatingTextNoteItem]/[InlineCanvasTextNoteEditor]) and offscreen export /
     * 3D thumbnail rendering ([drawTextNotes]) so note typography and padding stay WYSIWYG
     * across phone, tablet, thumbnail, PNG/JPG, and PDF resolutions.
     */
    internal const val NOTE_REFERENCE_CANVAS_WIDTH = PaperNoteLayoutSpec.REFERENCE_CANVAS_WIDTH
    internal const val NOTE_BOX_PAD_X_UNITS = PaperNoteLayoutSpec.BOX_PAD_X_UNITS
    internal const val NOTE_BOX_PAD_Y_UNITS = PaperNoteLayoutSpec.BOX_PAD_Y_UNITS
    internal const val NOTE_BOX_CORNER_RADIUS_UNITS = PaperNoteLayoutSpec.BOX_CORNER_RADIUS_UNITS
    internal const val CHECKED_TEXT_COLOR_ARGB = PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB

    internal data class NoteBoxMetrics(
        val scale: Float,
        val boxLeft: Float,
        val boxTop: Float,
        val padX: Float,
        val padY: Float,
        val cornerRadius: Float,
        val contentLeft: Float,
        val contentTop: Float
    )

    internal fun computeNoteCanvasScale(canvasWidth: Float): Float =
        PaperNoteLayoutSpec.computeCanvasScale(canvasWidth)

    internal fun computeNoteEffectiveTextSizePx(
        baseFontSizeSp: Float,
        blockStyle: NoteBlockStyle,
        canvasWidth: Float
    ): Float = PaperNoteFormatter.effectiveFontSizeSp(baseFontSizeSp, blockStyle) *
        computeNoteCanvasScale(canvasWidth)

    internal fun computeNoteBoxMetrics(
        note: CanvasTextNote,
        canvasWidth: Float,
        canvasHeight: Float
    ): NoteBoxMetrics {
        val scale = computeNoteCanvasScale(canvasWidth)
        val boxLeft = note.x * canvasWidth
        val boxTop = note.y * canvasHeight
        val padX = NOTE_BOX_PAD_X_UNITS * scale
        val padY = NOTE_BOX_PAD_Y_UNITS * scale
        val cornerRadius = NOTE_BOX_CORNER_RADIUS_UNITS * scale
        return NoteBoxMetrics(
            scale = scale,
            boxLeft = boxLeft,
            boxTop = boxTop,
            padX = padX,
            padY = padY,
            cornerRadius = cornerRadius,
            contentLeft = boxLeft + padX,
            contentTop = boxTop + padY
        )
    }

    /**
     * Computes the maximum [StaticLayout] text wrap width for a note anchored at [boxLeft],
     * capping by both the default canvas width ratio and the remaining horizontal space to the
     * canvas right edge so right-aligned notes wrap cleanly without clipping.
     */
    internal fun computeNoteMaxTextWidthPx(
        boxLeft: Float,
        canvasWidth: Float,
        scale: Float,
        padX: Float,
        leadingDecorationWidth: Float,
        defaultWidthRatio: Float,
        minWrapWidthPx: Int
    ): Int = PaperNoteLayoutSpec.computeMaxTextWidthPx(
        boxLeftPx = boxLeft,
        canvasWidthPx = canvasWidth,
        scale = scale,
        padXPx = padX,
        leadingDecorationWidthPx = leadingDecorationWidth,
        defaultWidthRatio = defaultWidthRatio,
        minWrapWidthPx = minWrapWidthPx
    )

    data class PageRenderReport(
        val totalPhotos: Int = 0,
        val loadedPhotos: Int = 0,
        val failedPhotos: Int = 0
    ) {
        val hasMissingPhotos: Boolean get() = failedPhotos > 0
    }

    data class RenderedPageBitmap(
        val bitmap: Bitmap,
        val report: PageRenderReport
    )

    data class ExportFileResult(
        val file: File,
        val totalPhotos: Int = 0,
        val failedPhotos: Int = 0
    ) {
        val hasMissingPhotos: Boolean get() = failedPhotos > 0
    }

    /**
     * Computes bounded downsampled decode dimensions for a collage photo based on the target
     * offscreen canvas size and the photo's layout footprint, keeping [PHOTO_CLARITY_HEADROOM]
     * so high-resolution PNG/PDF exports remain crisp while avoiding unbounded full-res decoding.
     */
    internal fun computeTargetPhotoDecodeSize(
        item: CollagePhotoItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): Pair<Int, Int> {
        val geom = CollagePhotoRenderer.computePhotoGeometry(item, canvasWidth, canvasHeight)
        val crop = CollagePhotoRenderer.sanitizeCropRect(item)
        val maxBound = (maxOf(canvasWidth, canvasHeight) * 2f).roundToInt().coerceAtLeast(MIN_PHOTO_DECODE_DIMENSION)
        val minBound = minOf(MIN_PHOTO_DECODE_DIMENSION, maxBound)
        val reqW = ((geom.photoW / crop.width) * PHOTO_CLARITY_HEADROOM).roundToInt().coerceIn(minBound, maxBound)
        val reqH = ((geom.photoH / crop.height) * PHOTO_CLARITY_HEADROOM).roundToInt().coerceIn(minBound, maxBound)
        return reqW to reqH
    }

    fun renderPageToBitmap(
        context: Context,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        transparentBackground: Boolean = false,
        width: Int = EXPORT_WIDTH,
        height: Int = EXPORT_HEIGHT,
        isSpreadGutter: Boolean = false
    ): Bitmap = renderPageToBitmapWithReport(
        context = context,
        content = content,
        template = template,
        grainEnabled = grainEnabled,
        transparentBackground = transparentBackground,
        width = width,
        height = height,
        isSpreadGutter = isSpreadGutter
    ).bitmap

    fun renderPageToBitmapWithReport(
        context: Context,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        transparentBackground: Boolean = false,
        width: Int = EXPORT_WIDTH,
        height: Int = EXPORT_HEIGHT,
        isSpreadGutter: Boolean = false
    ): RenderedPageBitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(result)
            val wF = width.toFloat()
            val hF = height.toFloat()

            if (!transparentBackground) {
                PaperRenderer.drawPaperBackground(
                    canvas = canvas,
                    width = wF,
                    height = hF,
                    template = template,
                    grainEnabled = grainEnabled,
                    isSpreadGutter = isSpreadGutter,
                    customTintArgb = content.pageBackgroundArgb
                )
            }

            val actualPaperBaseColorArgb = PaperRenderer.getPaperBaseColor(template, content.pageBackgroundArgb)
            val paperBaseColorArgb = if (transparentBackground) {
                PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
            } else {
                actualPaperBaseColorArgb
            }

            // 1. Collage photos underneath ink (with realistic paper shadow & explicit load reporting)
            val photoReport = drawCollagePhotos(canvas, content.photos, wF, hF)

            // 2. Ink layer rendered onto dedicated transparent bitmap(s) so Eraser CLEAR preserves paper & photos,
            //    while light-paper optical multiply segments (Watercolor / Marker) composite back with MULTIPLY/DARKEN.
            val useOpticalMultiplySegments = StrokeRenderer.shouldUseOpticalMultiplySegments(
                strokes = content.strokes,
                paperBaseColorArgb = paperBaseColorArgb,
                transparentBackground = transparentBackground
            )
            if (useOpticalMultiplySegments) {
                renderSegmentedInkToCanvas(
                    targetBitmap = result,
                    targetCanvas = canvas,
                    strokes = content.strokes,
                    width = width,
                    height = height,
                    grainEnabled = grainEnabled,
                    paperBaseColorArgb = paperBaseColorArgb
                )
            } else {
                val inkBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    val inkCanvas = Canvas(inkBitmap)
                    for (stroke in content.strokes) {
                        StrokeRenderer.renderStroke(
                            canvas = inkCanvas,
                            stroke = stroke,
                            width = wF,
                            height = hF,
                            sourceInkBitmap = inkBitmap,
                            paperGrainEnabled = grainEnabled,
                            paperBaseColorArgb = paperBaseColorArgb
                        )
                    }
                    canvas.drawBitmap(inkBitmap, 0f, 0f, null)
                } finally {
                    if (!inkBitmap.isRecycled) {
                        inkBitmap.recycle()
                    }
                }
            }

            // 3. Text note boxes (preserve actual paper base color so light notes on dark paper
            //    keep consistent checked-item contrast even when exported with transparent background)
            drawTextNotes(context, canvas, content.notes, wF, hF, actualPaperBaseColorArgb)

            // 3.5. Page-level Spotlight dimming & cutout overlay above paper, photos, ink, and text notes (zero overhead when absent).
            // Skip full-screen 55% black dimming mask on transparent PNG export so uncovered pixels stay alpha == 0.
            if (!transparentBackground && StrokeRenderer.hasSpotlightStrokes(content.strokes)) {
                StrokeRenderer.renderSpotlightOverlay(
                    canvas = canvas,
                    spotlightStrokes = content.strokes,
                    width = wF,
                    height = hF
                )
            }

            return RenderedPageBitmap(bitmap = result, report = photoReport)
        } catch (t: Throwable) {
            if (!result.isRecycled) {
                result.recycle()
            }
            throw t
        }
    }

    @Volatile
    internal var lastSegmentedInkPeakBitmapCountForTest: Int = 0
        private set

    @Volatile
    internal var lastSegmentedInkAllocatedBitmapCountForTest: Int = 0
        private set

    private fun renderSegmentedInkToCanvas(
        targetBitmap: Bitmap,
        targetCanvas: Canvas,
        strokes: List<CanvasStroke>,
        width: Int,
        height: Int,
        grainEnabled: Boolean,
        paperBaseColorArgb: Int
    ) {
        val wF = width.toFloat()
        val hF = height.toFloat()
        val lastEraserIndex = strokes.indexOfLast { it.tool == BrushTool.ERASER.name }

        var segmentBitmap: Bitmap? = null
        var segmentCanvas: Canvas? = null
        var cleanBackdropBitmap: Bitmap? = null
        var currentSegmentIsOpticalMultiply = false
        var segmentHasContent = false
        var hasCompositedAnyInk = false

        var activeBitmaps = 0
        var peakActiveBitmaps = 0
        var totalAllocatedBitmaps = 0

        fun trackAllocatedBitmap(bmp: Bitmap): Bitmap {
            activeBitmaps++
            totalAllocatedBitmaps++
            if (activeBitmaps > peakActiveBitmaps) {
                peakActiveBitmaps = activeBitmaps
            }
            return bmp
        }

        fun recycleTrackedBitmap(bmp: Bitmap?) {
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
                activeBitmaps = (activeBitmaps - 1).coerceAtLeast(0)
            }
        }

        val opticalMultiplyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val eraserRestoreSrcOutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_OUT)
        }

        fun ensureSegmentBuffer(): Pair<Bitmap, Canvas> {
            val existingBmp = segmentBitmap
            val existingCvs = segmentCanvas
            if (existingBmp != null && existingCvs != null && !existingBmp.isRecycled) {
                return existingBmp to existingCvs
            }
            val created = trackAllocatedBitmap(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))
            val createdCanvas = Canvas(created)
            segmentBitmap = created
            segmentCanvas = createdCanvas
            return created to createdCanvas
        }

        fun flushReusableSegment() {
            val bmp = segmentBitmap ?: return
            val cvs = segmentCanvas ?: return
            if (!segmentHasContent || bmp.isRecycled) return
            val paint = if (currentSegmentIsOpticalMultiply) {
                StrokeRenderer.configureOpticalMultiplyCompositePaint(
                    paint = opticalMultiplyPaint,
                    alpha = 255,
                    paperBaseColorArgb = paperBaseColorArgb
                )
            } else {
                null
            }
            targetCanvas.drawBitmap(bmp, 0f, 0f, paint)
            cvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            segmentHasContent = false
            hasCompositedAnyInk = true
        }

        try {
            if (lastEraserIndex >= 0) {
                val backdrop = trackAllocatedBitmap(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))
                Canvas(backdrop).drawBitmap(targetBitmap, 0f, 0f, null)
                cleanBackdropBitmap = backdrop
            }

            for (i in strokes.indices) {
                val stroke = strokes[i]
                val tool = BrushTool.entries.firstOrNull { it.name == stroke.tool } ?: BrushTool.FOUNTAIN_PEN
                if (tool == BrushTool.SPOTLIGHT || tool == BrushTool.CUT_LASSO) continue

                if (tool == BrushTool.ERASER) {
                    if (!hasCompositedAnyInk && segmentHasContent) {
                        val (segBmp, segCvs) = ensureSegmentBuffer()
                        StrokeRenderer.renderStroke(
                            canvas = segCvs,
                            stroke = stroke,
                            width = wF,
                            height = hF,
                            sourceInkBitmap = segBmp,
                            paperGrainEnabled = grainEnabled,
                            paperBaseColorArgb = paperBaseColorArgb
                        )
                    } else {
                        flushReusableSegment()
                        val backdrop = cleanBackdropBitmap
                        if (backdrop != null && !backdrop.isRecycled && hasCompositedAnyInk) {
                            val (segBmp, segCvs) = ensureSegmentBuffer()
                            // Reuse the single segment buffer as an exact hard/soft eraser restore mask:
                            // 1. Fill opaque (Da = 1), 2. CLEAR with eraser stroke (Da = 1 - e),
                            // 3. SRC_OUT clean backdrop -> (C_bg * e, e), 4. SRC_OVER onto targetCanvas.
                            segCvs.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
                            StrokeRenderer.renderStroke(
                                canvas = segCvs,
                                stroke = stroke,
                                width = wF,
                                height = hF,
                                sourceInkBitmap = segBmp,
                                paperGrainEnabled = grainEnabled,
                                paperBaseColorArgb = paperBaseColorArgb
                            )
                            segCvs.drawBitmap(backdrop, 0f, 0f, eraserRestoreSrcOutPaint)
                            targetCanvas.drawBitmap(segBmp, 0f, 0f, null)
                            segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        }
                    }
                    if (i == lastEraserIndex) {
                        recycleTrackedBitmap(cleanBackdropBitmap)
                        cleanBackdropBitmap = null
                    }
                    continue
                }

                if (tool == BrushTool.SMUDGE) {
                    when (
                        StrokeRenderer.resolveSegmentedSmudgeTargetMode(
                            hasCommittedSegments = hasCompositedAnyInk,
                            activeSegmentHasContent = segmentHasContent,
                            activeSegmentIsOpticalMultiply = currentSegmentIsOpticalMultiply
                        )
                    ) {
                        StrokeRenderer.SmudgeTargetMode.ACTIVE_OPTICAL_MULTIPLY_SEGMENT -> {
                            val (segBmp, segCvs) = ensureSegmentBuffer()
                            StrokeRenderer.renderStroke(
                                canvas = segCvs,
                                stroke = stroke,
                                width = wF,
                                height = hF,
                                sourceInkBitmap = segBmp,
                                paperGrainEnabled = grainEnabled,
                                paperBaseColorArgb = paperBaseColorArgb
                            )
                            segmentHasContent = true
                        }
                        StrokeRenderer.SmudgeTargetMode.FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE -> {
                            flushReusableSegment()
                            StrokeRenderer.renderStroke(
                                canvas = targetCanvas,
                                stroke = stroke,
                                width = wF,
                                height = hF,
                                sourceInkBitmap = targetBitmap,
                                paperGrainEnabled = grainEnabled,
                                paperBaseColorArgb = paperBaseColorArgb
                            )
                            hasCompositedAnyInk = true
                        }
                    }
                    continue
                }

                val isOpticalMultiply = StrokeRenderer.usesOpticalMultiplyComposite(tool)
                if (segmentHasContent && currentSegmentIsOpticalMultiply != isOpticalMultiply) {
                    flushReusableSegment()
                }
                currentSegmentIsOpticalMultiply = isOpticalMultiply

                val (segBmp, segCvs) = ensureSegmentBuffer()
                StrokeRenderer.renderStroke(
                    canvas = segCvs,
                    stroke = stroke,
                    width = wF,
                    height = hF,
                    sourceInkBitmap = segBmp,
                    paperGrainEnabled = grainEnabled,
                    paperBaseColorArgb = paperBaseColorArgb
                )
                segmentHasContent = true
            }

            flushReusableSegment()
        } finally {
            lastSegmentedInkPeakBitmapCountForTest = peakActiveBitmaps
            lastSegmentedInkAllocatedBitmapCountForTest = totalAllocatedBitmaps
            recycleTrackedBitmap(segmentBitmap)
            segmentBitmap = null
            segmentCanvas = null
            recycleTrackedBitmap(cleanBackdropBitmap)
            cleanBackdropBitmap = null
        }
    }

    private fun drawCollagePhotos(
        canvas: Canvas,
        photos: List<CollagePhotoItem>,
        width: Float,
        height: Float
    ): PageRenderReport {
        if (photos.isEmpty()) return PageRenderReport()
        var loadedPhotos = 0
        var failedPhotos = 0
        CollagePhotoRenderer.drawCollagePhotos(
            canvas = canvas,
            photos = photos,
            width = width,
            height = height,
            drawShadow = true,
            recycleAfterDraw = true
        ) { item ->
            val (reqW, reqH) = computeTargetPhotoDecodeSize(item, width, height)
            val decoded = CollagePhotoRenderer.decodeSampledBitmap(
                filePath = item.filePath,
                reqWidth = reqW,
                reqHeight = reqH
            )
            if (decoded != null && !decoded.isRecycled) {
                loadedPhotos++
                decoded
            } else {
                failedPhotos++
                null
            }
        }
        return PageRenderReport(
            totalPhotos = photos.size,
            loadedPhotos = loadedPhotos,
            failedPhotos = failedPhotos
        )
    }

    private fun drawTextNotes(
        context: Context,
        canvas: Canvas,
        notes: List<CanvasTextNote>,
        width: Float,
        height: Float,
        paperBaseColorArgb: Int
    ) {
        data class ExportLineEntry(
            val line: com.example.data.model.ParsedNoteLine,
            val metrics: com.example.data.model.NoteLayoutMetrics,
            val layout: StaticLayout?,
            val heightPx: Float,
            val spacingAfterPx: Float
        )

        for (note in notes) {
            val metrics = computeNoteBoxMetrics(note, width, height)
            val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                ?: NoteFontStyle.HANDWRITING
            val fallbackBlockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
            val parsedLines = PaperNoteLayoutSpec.parseRenderedLines(
                text = note.text,
                fallbackBlockStyle = fallbackBlockStyle
            )
            if (parsedLines.isEmpty()) continue

            val baseLayoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = fallbackBlockStyle,
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = width,
                anchorNormX = note.x
            )
            val scale = baseLayoutSpec.scale
            val padX = baseLayoutSpec.padXPx
            val padY = baseLayoutSpec.padYPx
            val cornerRadius = baseLayoutSpec.cornerRadiusPx
            val baseTypeface = resolveTypeface(context, noteFontStyle)
            val boldTypeface = Typeface.create(baseTypeface, Typeface.BOLD)

            val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
                paperBaseColorArgb = paperBaseColorArgb,
                noteBackgroundTintArgb = note.backgroundTintArgb
            )
            val readableInkColorArgb = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
                inkColorArgb = note.colorArgb,
                surfaceBgArgb = effectiveSurfaceBgArgb
            )
            val readableInkColorInt = readableInkColorArgb.toInt()
            val checkedTextColorArgb = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                inkColorArgb = readableInkColorArgb,
                surfaceBgArgb = effectiveSurfaceBgArgb
            )

            val lineMetricsCache = HashMap<NoteBlockStyle, com.example.data.model.NoteLayoutMetrics>(4)
            fun metricsFor(style: NoteBlockStyle): com.example.data.model.NoteLayoutMetrics {
                return lineMetricsCache.getOrPut(style) {
                    PaperNoteLayoutSpec.compute(
                        blockStyle = style,
                        baseFontSizeSp = note.fontSizeSp,
                        canvasWidthPx = width,
                        anchorNormX = note.x
                    )
                }
            }

            val blankLineHeightPx = PaperNoteLayoutSpec.computeBlankLineHeightPx(
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = width
            )
            val entries = parsedLines.mapIndexed { idx, line ->
                val isBlank = PaperNoteLayoutSpec.isBlankLine(line)
                val lineMetrics = metricsFor(line.style)
                val spacingAfter = PaperNoteLayoutSpec.rowSpacingAfterPx(
                    style = line.style,
                    scale = scale,
                    isBlankLine = isBlank,
                    isLastLine = idx == parsedLines.lastIndex
                )
                if (isBlank) {
                    ExportLineEntry(
                        line = line,
                        metrics = lineMetrics,
                        layout = null,
                        heightPx = blankLineHeightPx,
                        spacingAfterPx = spacingAfter
                    )
                } else {
                    val isBold = PaperNoteFormatter.isBold(line.style)
                    val isChecked = line.style == NoteBlockStyle.CHECKLIST && line.checked
                    val itemPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = if (isChecked) checkedTextColorArgb else readableInkColorInt
                        textSize = lineMetrics.effectiveFontSizePx
                        typeface = if (isBold) boldTypeface else baseTypeface
                        isFakeBoldText = isBold
                        if (line.style == NoteBlockStyle.HEADING) {
                            letterSpacing = -0.015f
                        }
                        if (isChecked) {
                            flags = flags or Paint.STRIKE_THRU_TEXT_FLAG
                        }
                    }
                    val layout = StaticLayout.Builder
                        .obtain(line.text, 0, line.text.length, itemPaint, lineMetrics.maxTextWidthPx)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(
                            lineMetrics.staticLayoutLineSpacingAddPx,
                            lineMetrics.staticLayoutLineSpacingMult
                        )
                        .build()
                    ExportLineEntry(
                        line = line,
                        metrics = lineMetrics,
                        layout = layout,
                        heightPx = layout.height.toFloat(),
                        spacingAfterPx = spacingAfter
                    )
                }
            }

            val contentW = entries.maxOfOrNull { entry ->
                val layout = entry.layout ?: return@maxOfOrNull 0f
                val lineW = (0 until layout.lineCount)
                    .maxOfOrNull { l -> layout.getLineWidth(l) }
                    ?: layout.width.toFloat()
                entry.metrics.leadingDecorationWidthPx + lineW
            } ?: 0f
            val totalH = entries.sumOf { (it.heightPx + it.spacingAfterPx).toDouble() }.toFloat()

            canvas.save()
            canvas.translate(metrics.boxLeft, metrics.boxTop)

            if (Color.alpha(note.backgroundTintArgb.toInt()) > 0) {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = note.backgroundTintArgb.toInt()
                    style = Paint.Style.FILL
                }
                canvas.drawRoundRect(
                    RectF(0f, 0f, contentW + padX * 2f, totalH + padY * 2f),
                    cornerRadius,
                    cornerRadius,
                    bgPaint
                )
            }

            canvas.translate(padX, padY)

            val uncheckedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(
                    170,
                    Color.red(readableInkColorInt),
                    Color.green(readableInkColorInt),
                    Color.blue(readableInkColorInt)
                )
                style = Paint.Style.STROKE
                strokeWidth = baseLayoutSpec.checklistCircleStrokeWidthPx
            }
            val checkedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C85D3E")
                style = Paint.Style.FILL
            }
            val checkMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = (1.7f * scale).coerceAtLeast(1.3f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val bulletDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(
                    (Color.alpha(readableInkColorInt) * 0.88f).roundToInt().coerceIn(0, 255),
                    Color.red(readableInkColorInt),
                    Color.green(readableInkColorInt),
                    Color.blue(readableInkColorInt)
                )
                style = Paint.Style.FILL
            }

            var cursorY = 0f
            for (entry in entries) {
                val lineMetrics = entry.metrics
                val layout = entry.layout
                if (layout != null) {
                    val firstLineCenterY = cursorY + (if (layout.lineCount > 0) {
                        (layout.getLineTop(0) + layout.getLineBottom(0)) * 0.5f
                    } else {
                        lineMetrics.effectiveFontSizePx * 0.5f
                    })

                    when (entry.line.style) {
                        NoteBlockStyle.CHECKLIST -> {
                            val circleRadius = lineMetrics.checklistCircleRadiusPx
                            val cx = circleRadius + 1f * scale
                            uncheckedRingPaint.strokeWidth = lineMetrics.checklistCircleStrokeWidthPx
                            if (entry.line.checked) {
                                canvas.drawCircle(cx, firstLineCenterY, circleRadius, checkedFillPaint)
                                val r = circleRadius * 0.52f
                                canvas.drawLine(
                                    cx - r * 0.85f,
                                    firstLineCenterY + r * 0.05f,
                                    cx - r * 0.15f,
                                    firstLineCenterY + r * 0.72f,
                                    checkMarkPaint
                                )
                                canvas.drawLine(
                                    cx - r * 0.15f,
                                    firstLineCenterY + r * 0.72f,
                                    cx + r * 0.90f,
                                    firstLineCenterY - r * 0.58f,
                                    checkMarkPaint
                                )
                            } else {
                                canvas.drawCircle(cx, firstLineCenterY, circleRadius, uncheckedRingPaint)
                            }
                            canvas.save()
                            canvas.translate(lineMetrics.checklistLeadingWidthPx, cursorY)
                            layout.draw(canvas)
                            canvas.restore()
                        }
                        NoteBlockStyle.BULLET -> {
                            val dotRadius = lineMetrics.bulletDotRadiusPx
                            val cx = dotRadius + 2f * scale
                            canvas.drawCircle(cx, firstLineCenterY, dotRadius, bulletDotPaint)
                            canvas.save()
                            canvas.translate(lineMetrics.bulletLeadingWidthPx, cursorY)
                            layout.draw(canvas)
                            canvas.restore()
                        }
                        NoteBlockStyle.HEADING, NoteBlockStyle.BODY -> {
                            canvas.save()
                            canvas.translate(0f, cursorY)
                            layout.draw(canvas)
                            canvas.restore()
                        }
                    }
                }
                cursorY += entry.heightPx + entry.spacingAfterPx
            }
            canvas.restore()
        }
    }

    private fun resolveTypeface(context: Context, style: NoteFontStyle): Typeface {
        val fontRes = when (style) {
            NoteFontStyle.HANDWRITING -> R.font.caveat
            NoteFontStyle.SERIF -> R.font.playfair_display
            NoteFontStyle.SANS -> R.font.plus_jakarta_sans
            NoteFontStyle.MONO -> R.font.jetbrains_mono
        }
        return runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull() ?: Typeface.DEFAULT
    }

    @Volatile
    private var protectedClipboardExportPath: String? = null

    /**
     * Marks the latest exported image copied to the system clipboard so subsequent export cache
     * cleanups do not immediately evict it while paste targets may still read via FileProvider.
     */
    internal fun protectClipboardExportFile(file: File?) {
        protectedClipboardExportPath = file?.let { runCatching { it.canonicalPath }.getOrNull() }
    }

    /**
     * Cleans up expired and excess cached export files in [exportDir] while never deleting
     * [excludeFile] (the current/in-flight export file) or the active clipboard export file.
     */
    internal fun cleanupExportCache(
        exportDir: File,
        excludeFile: File? = null,
        maxRetainedFiles: Int = MAX_CACHED_EXPORT_FILES,
        maxAgeMillis: Long = MAX_EXPORT_CACHE_AGE_MS,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        if (!exportDir.exists() || !exportDir.isDirectory) return 0
        val excludePath = excludeFile?.canonicalPath
        val clipboardPath = protectedClipboardExportPath
        val candidates = exportDir.listFiles()
            ?.filter { file ->
                if (!file.isFile) return@filter false
                val canonical = runCatching { file.canonicalPath }.getOrNull()
                canonical != excludePath && canonical != clipboardPath
            }
            ?: return 0

        var deletedCount = 0
        val retained = mutableListOf<File>()
        for (file in candidates) {
            val age = nowMillis - file.lastModified()
            if (age > maxAgeMillis) {
                if (file.delete()) deletedCount++
            } else {
                retained.add(file)
            }
        }

        val limit = maxRetainedFiles.coerceAtLeast(0)
        if (retained.size > limit) {
            retained.sortByDescending { it.lastModified() }
            for (i in limit until retained.size) {
                if (retained[i].delete()) deletedCount++
            }
        }
        return deletedCount
    }

    suspend fun exportSinglePageImage(
        context: Context,
        fileName: String,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        asPng: Boolean,
        transparentBackground: Boolean
    ): Result<File> = exportSinglePageImageWithReport(
        context = context,
        fileName = fileName,
        content = content,
        template = template,
        grainEnabled = grainEnabled,
        asPng = asPng,
        transparentBackground = transparentBackground
    ).map { it.file }

    internal var singlePageBitmapRenderer: (
        context: Context,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        transparentBackground: Boolean,
        width: Int,
        height: Int
    ) -> RenderedPageBitmap = { context, content, template, grainEnabled, transparentBackground, width, height ->
        renderPageToBitmapWithReport(
            context = context,
            content = content,
            template = template,
            grainEnabled = grainEnabled,
            transparentBackground = transparentBackground,
            width = width,
            height = height
        )
    }

    internal var singlePageBitmapCompressor: (
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        quality: Int,
        out: FileOutputStream
    ) -> Boolean = { bitmap, format, quality, out ->
        bitmap.compress(format, quality, out)
    }

    suspend fun exportSinglePageImageWithReport(
        context: Context,
        fileName: String,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        asPng: Boolean,
        transparentBackground: Boolean
    ): Result<ExportFileResult> = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val ext = if (asPng) "png" else "jpg"
        val safeName = fileName.replace(Regex("[^\\w\\u4e00-\\u9fa5-]"), "_").ifBlank { "InkPaper" }
        val outFile = File(exportDir, "$safeName.$ext")
        val tempFile = File(exportDir, ".tmp_${System.nanoTime()}_$safeName.$ext")
        try {
            currentCoroutineContext().ensureActive()
            cleanupExportCache(
                exportDir = exportDir,
                excludeFile = outFile,
                maxRetainedFiles = (MAX_CACHED_EXPORT_FILES - 1).coerceAtLeast(0)
            )
            currentCoroutineContext().ensureActive()

            val (targetWidth, targetHeight) = computeSinglePageExportSize(content.canvasAspectRatio)
            val rendered = singlePageBitmapRenderer(
                context,
                content,
                template,
                grainEnabled,
                asPng && transparentBackground,
                targetWidth,
                targetHeight
            )
            try {
                currentCoroutineContext().ensureActive()
                val compressed = FileOutputStream(tempFile).use { fos ->
                    val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    singlePageBitmapCompressor(rendered.bitmap, format, 95, fos)
                }
                if (!compressed) {
                    throw IOException("图片压缩写入失败")
                }
                currentCoroutineContext().ensureActive()
                replaceFileAtomically(tempFile = tempFile, targetFile = outFile)
            } finally {
                if (!rendered.bitmap.isRecycled) {
                    rendered.bitmap.recycle()
                }
            }

            Result.success(
                ExportFileResult(
                    file = outFile,
                    totalPhotos = rendered.report.totalPhotos,
                    failedPhotos = rendered.report.failedPhotos
                )
            )
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (t: Throwable) {
            tempFile.delete()
            Result.failure(t)
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    internal interface PdfPageHandle {
        val canvas: Canvas
    }

    internal interface PdfDocumentSession : AutoCloseable {
        fun startPage(width: Int, height: Int, pageNumber: Int): PdfPageHandle
        fun finishPage(page: PdfPageHandle)
        fun writeTo(out: FileOutputStream)
        override fun close()
    }

    private class AndroidPdfPageHandle(val raw: PdfDocument.Page) : PdfPageHandle {
        override val canvas: Canvas get() = raw.canvas
    }

    private class AndroidPdfDocumentSession : PdfDocumentSession {
        private val pdf = PdfDocument()
        private var activePage: AndroidPdfPageHandle? = null

        override fun startPage(width: Int, height: Int, pageNumber: Int): PdfPageHandle {
            val pageInfo = PdfDocument.PageInfo.Builder(width, height, pageNumber).create()
            return AndroidPdfPageHandle(pdf.startPage(pageInfo)).also {
                activePage = it
            }
        }

        override fun finishPage(page: PdfPageHandle) {
            val handle = page as AndroidPdfPageHandle
            pdf.finishPage(handle.raw)
            if (activePage === handle) {
                activePage = null
            }
        }

        override fun writeTo(out: FileOutputStream) {
            pdf.writeTo(out)
        }

        override fun close() {
            activePage?.let { page ->
                activePage = null
                runCatching { pdf.finishPage(page.raw) }
            }
            pdf.close()
        }
    }

    internal var pdfSessionFactory: () -> PdfDocumentSession = { AndroidPdfDocumentSession() }

    internal var pdfPageRenderer: (
        context: Context,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        width: Int,
        height: Int
    ) -> RenderedPageBitmap = { context, content, template, grainEnabled, width, height ->
        renderPageToBitmapWithReport(
            context = context,
            content = content,
            template = template,
            grainEnabled = grainEnabled,
            transparentBackground = false,
            width = width,
            height = height
        )
    }

    private inline fun PdfDocumentSession.withPage(
        width: Int,
        height: Int,
        pageNumber: Int,
        draw: (PdfPageHandle) -> Unit
    ) {
        val pdfPage = startPage(width, height, pageNumber)
        var pageFailure: Throwable? = null
        try {
            draw(pdfPage)
        } catch (t: Throwable) {
            pageFailure = t
            throw t
        } finally {
            if (pageFailure != null) {
                runCatching { finishPage(pdfPage) }
            } else {
                finishPage(pdfPage)
            }
        }
    }

    suspend fun exportJournalPdf(
        context: Context,
        journalTitle: String,
        pages: List<Pair<PageEntity, PageContent>>,
        twoPageSpread: Boolean,
        onProgress: ((completedPages: Int, totalPages: Int) -> Unit)? = null
    ): Result<File> = exportJournalPdfWithReport(
        context = context,
        journalTitle = journalTitle,
        pages = pages,
        twoPageSpread = twoPageSpread,
        onProgress = onProgress
    ).map { it.file }

    suspend fun exportJournalPdfWithReport(
        context: Context,
        journalTitle: String,
        pages: List<Pair<PageEntity, PageContent>>,
        twoPageSpread: Boolean,
        onProgress: ((completedPages: Int, totalPages: Int) -> Unit)? = null
    ): Result<ExportFileResult> = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("当前笔记本暂无可导出的画页"))
        }

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeTitle = journalTitle.replace(Regex("[^\\w\\u4e00-\\u9fa5-]"), "_").ifBlank { "InkPaper" }
        val outFile = File(exportDir, "${safeTitle}_${if (twoPageSpread) "spread" else "single"}.pdf")
        val tempFile = File(exportDir, ".tmp_${System.nanoTime()}_${outFile.name}")

        try {
            currentCoroutineContext().ensureActive()
            cleanupExportCache(
                exportDir = exportDir,
                excludeFile = outFile,
                maxRetainedFiles = (MAX_CACHED_EXPORT_FILES - 1).coerceAtLeast(0)
            )

            val pdf = pdfSessionFactory()
            val slotW = PDF_SPREAD_SLOT_WIDTH
            val slotH = PDF_SPREAD_SLOT_HEIGHT
            val totalPages = pages.size
            var totalPhotos = 0
            var failedPhotos = 0
            var primaryFailure: Throwable? = null

            try {
                if (!twoPageSpread) {
                    pages.forEachIndexed { idx, (entity, content) ->
                        currentCoroutineContext().ensureActive()
                        val (pageW, pageH) = computePdfPageSize(content.canvasAspectRatio)
                        val template = PaperTemplate.entries.firstOrNull { it.name == entity.paperTemplate }
                            ?: PaperTemplate.PURE_WHITE
                        var renderedBitmap: Bitmap? = null
                        try {
                            val rendered = pdfPageRenderer(
                                context,
                                content,
                                template,
                                entity.paperGrainEnabled,
                                pageW,
                                pageH
                            )
                            renderedBitmap = rendered.bitmap
                            totalPhotos += rendered.report.totalPhotos
                            failedPhotos += rendered.report.failedPhotos
                            currentCoroutineContext().ensureActive()
                            pdf.withPage(pageW, pageH, idx + 1) { pdfPage ->
                                pdfPage.canvas.drawBitmap(rendered.bitmap, 0f, 0f, null)
                            }
                        } finally {
                            if (renderedBitmap != null && !renderedBitmap.isRecycled) {
                                renderedBitmap.recycle()
                            }
                        }
                        onProgress?.invoke(idx + 1, totalPages)
                    }
                } else {
                    val spreadW = slotW * 2
                    val bitmapFitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    var sheetNumber = 1
                    var i = 0
                    while (i < pages.size) {
                        currentCoroutineContext().ensureActive()
                        val (leftEntity, leftContent) = pages[i]
                        val leftTemplate = PaperTemplate.entries.firstOrNull { it.name == leftEntity.paperTemplate }
                            ?: PaperTemplate.PURE_WHITE
                        var leftBitmap: Bitmap? = null
                        var rightBitmap: Bitmap? = null
                        var blankBitmap: Bitmap? = null
                        try {
                            val (leftW, leftH) = computePdfPageSize(leftContent.canvasAspectRatio)
                            val leftRendered = pdfPageRenderer(
                                context,
                                leftContent,
                                leftTemplate,
                                leftEntity.paperGrainEnabled,
                                leftW,
                                leftH
                            )
                            leftBitmap = leftRendered.bitmap
                            totalPhotos += leftRendered.report.totalPhotos
                            failedPhotos += leftRendered.report.failedPhotos

                            var rightEntity: PageEntity? = null
                            var rightContent: PageContent? = null
                            var rightTemplate: PaperTemplate? = null
                            var rightW = 0
                            var rightH = 0
                            if (i + 1 < pages.size) {
                                currentCoroutineContext().ensureActive()
                                val pair = pages[i + 1]
                                rightEntity = pair.first
                                rightContent = pair.second
                                val resolvedRightTemplate = PaperTemplate.entries.firstOrNull {
                                    it.name == rightEntity.paperTemplate
                                } ?: PaperTemplate.PURE_WHITE
                                rightTemplate = resolvedRightTemplate
                                val (rw, rh) = computePdfPageSize(rightContent.canvasAspectRatio)
                                rightW = rw
                                rightH = rh
                                val rightRendered = pdfPageRenderer(
                                    context,
                                    rightContent,
                                    resolvedRightTemplate,
                                    rightEntity.paperGrainEnabled,
                                    rightW,
                                    rightH
                                )
                                rightBitmap = rightRendered.bitmap
                                totalPhotos += rightRendered.report.totalPhotos
                                failedPhotos += rightRendered.report.failedPhotos
                            } else {
                                currentCoroutineContext().ensureActive()
                                // Clean matching blank facing sheet
                                blankBitmap = Bitmap.createBitmap(slotW, slotH, Bitmap.Config.ARGB_8888)
                                PaperRenderer.drawPaperBackground(
                                    canvas = Canvas(blankBitmap),
                                    width = slotW.toFloat(),
                                    height = slotH.toFloat(),
                                    template = leftTemplate,
                                    grainEnabled = leftEntity.paperGrainEnabled,
                                    isSpreadGutter = false,
                                    customTintArgb = leftContent.pageBackgroundArgb
                                )
                            }

                            currentCoroutineContext().ensureActive()
                            pdf.withPage(spreadW, slotH, sheetNumber++) { pdfPage ->
                                val readyLeft = leftBitmap!!
                                if (leftW == slotW && leftH == slotH) {
                                    pdfPage.canvas.drawBitmap(readyLeft, 0f, 0f, null)
                                } else {
                                    drawSpreadSlotBackdrop(
                                        canvas = pdfPage.canvas,
                                        slotLeft = 0f,
                                        slotWidth = slotW.toFloat(),
                                        slotHeight = slotH.toFloat(),
                                        template = leftTemplate,
                                        grainEnabled = leftEntity.paperGrainEnabled,
                                        customTintArgb = leftContent.pageBackgroundArgb
                                    )
                                    val leftDest = computeCenterFitRect(
                                        contentWidth = leftW.toFloat(),
                                        contentHeight = leftH.toFloat(),
                                        slotLeft = 0f,
                                        slotTop = 0f,
                                        slotWidth = slotW.toFloat(),
                                        slotHeight = slotH.toFloat()
                                    )
                                    pdfPage.canvas.drawBitmap(readyLeft, null, leftDest, bitmapFitPaint)
                                }

                                val readyRight = rightBitmap
                                if (readyRight != null && rightEntity != null && rightContent != null && rightTemplate != null) {
                                    if (rightW == slotW && rightH == slotH) {
                                        pdfPage.canvas.drawBitmap(readyRight, slotW.toFloat(), 0f, null)
                                    } else {
                                        drawSpreadSlotBackdrop(
                                            canvas = pdfPage.canvas,
                                            slotLeft = slotW.toFloat(),
                                            slotWidth = slotW.toFloat(),
                                            slotHeight = slotH.toFloat(),
                                            template = rightTemplate,
                                            grainEnabled = rightEntity.paperGrainEnabled,
                                            customTintArgb = rightContent.pageBackgroundArgb
                                        )
                                        val rightDest = computeCenterFitRect(
                                            contentWidth = rightW.toFloat(),
                                            contentHeight = rightH.toFloat(),
                                            slotLeft = slotW.toFloat(),
                                            slotTop = 0f,
                                            slotWidth = slotW.toFloat(),
                                            slotHeight = slotH.toFloat()
                                        )
                                        pdfPage.canvas.drawBitmap(readyRight, null, rightDest, bitmapFitPaint)
                                    }
                                } else {
                                    pdfPage.canvas.drawBitmap(blankBitmap!!, slotW.toFloat(), 0f, null)
                                }

                                // Draw subtle bookbinding gutter shadow down center
                                val gutterPaint = Paint().apply {
                                    shader = android.graphics.LinearGradient(
                                        slotW - 28f, 0f, slotW + 28f, 0f,
                                        intArrayOf(Color.TRANSPARENT, Color.argb(42, 40, 30, 20), Color.TRANSPARENT),
                                        floatArrayOf(0f, 0.5f, 1f),
                                        android.graphics.Shader.TileMode.CLAMP
                                    )
                                }
                                pdfPage.canvas.drawRect(slotW - 28f, 0f, slotW + 28f, slotH.toFloat(), gutterPaint)
                            }
                        } finally {
                            if (leftBitmap != null && !leftBitmap.isRecycled) leftBitmap.recycle()
                            if (rightBitmap != null && !rightBitmap.isRecycled) rightBitmap.recycle()
                            if (blankBitmap != null && !blankBitmap.isRecycled) blankBitmap.recycle()
                        }
                        val completed = minOf(i + 2, totalPages)
                        onProgress?.invoke(completed, totalPages)
                        i += 2
                    }
                }

                currentCoroutineContext().ensureActive()
                FileOutputStream(tempFile).use { pdf.writeTo(it) }
            } catch (t: Throwable) {
                primaryFailure = t
                throw t
            } finally {
                if (primaryFailure != null) {
                    runCatching { pdf.close() }
                } else {
                    pdf.close()
                }
            }

            currentCoroutineContext().ensureActive()
            replaceFileAtomically(tempFile = tempFile, targetFile = outFile)

            Result.success(
                ExportFileResult(
                    file = outFile,
                    totalPhotos = totalPhotos,
                    failedPhotos = failedPhotos
                )
            )
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (t: Throwable) {
            tempFile.delete()
            Result.failure(t)
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun replaceFileAtomically(tempFile: File, targetFile: File) {
        if (tempFile.renameTo(targetFile)) {
            return
        }
        val backupFile = if (targetFile.exists()) {
            File(targetFile.parentFile, ".bak_${System.nanoTime()}_${targetFile.name}")
        } else {
            null
        }
        if (backupFile != null && targetFile.renameTo(backupFile)) {
            if (tempFile.renameTo(targetFile)) {
                backupFile.delete()
                return
            }
            backupFile.renameTo(targetFile)
        }
        tempFile.copyTo(targetFile, overwrite = true)
        tempFile.delete()
    }
}
