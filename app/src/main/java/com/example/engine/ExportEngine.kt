package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

/**
 * High-resolution offscreen renderer & exporter for PNG (opaque or transparent),
 * JPG, and multi-page / bound-spread PDF journals.
 */
object ExportEngine {

    const val EXPORT_WIDTH = 1536
    const val EXPORT_HEIGHT = 2048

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
        val maxBound = (maxOf(canvasWidth, canvasHeight) * 2f).roundToInt().coerceAtLeast(MIN_PHOTO_DECODE_DIMENSION)
        val minBound = minOf(MIN_PHOTO_DECODE_DIMENSION, maxBound)
        val reqW = (geom.photoW * PHOTO_CLARITY_HEADROOM).roundToInt().coerceIn(minBound, maxBound)
        val reqH = (geom.photoH * PHOTO_CLARITY_HEADROOM).roundToInt().coerceIn(minBound, maxBound)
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

            val paperBaseColorArgb = if (transparentBackground) {
                PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
            } else {
                PaperRenderer.getPaperBaseColor(template, content.pageBackgroundArgb)
            }

            // 1. Collage photos underneath ink (with realistic paper shadow & explicit load reporting)
            val photoReport = drawCollagePhotos(canvas, content.photos, wF, hF)

            // 2. Ink layer rendered onto dedicated transparent bitmap so Eraser CLEAR preserves paper & photos!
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

            // 2.5. Spotlight dimming & cutout overlay above paper, photos, and ink (zero overhead when absent)
            if (StrokeRenderer.hasSpotlightStrokes(content.strokes)) {
                StrokeRenderer.renderSpotlightOverlay(
                    canvas = canvas,
                    spotlightStrokes = content.strokes,
                    width = wF,
                    height = hF
                )
            }

            // 3. Text note boxes on top
            drawTextNotes(context, canvas, content.notes, wF, hF, paperBaseColorArgb)

            return RenderedPageBitmap(bitmap = result, report = photoReport)
        } catch (t: Throwable) {
            if (!result.isRecycled) {
                result.recycle()
            }
            throw t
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
        for (note in notes) {
            val metrics = computeNoteBoxMetrics(note, width, height)
            val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                ?: NoteFontStyle.HANDWRITING
            val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = blockStyle,
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = width,
                anchorNormX = note.x
            )
            val scale = layoutSpec.scale
            val padX = layoutSpec.padXPx
            val padY = layoutSpec.padYPx
            val cornerRadius = layoutSpec.cornerRadiusPx
            val baseTypeface = resolveTypeface(context, noteFontStyle)
            val effectiveSizePx = layoutSpec.effectiveFontSizePx
            val isBold = PaperNoteFormatter.isBold(blockStyle)
            val resolvedTypeface = if (isBold) {
                Typeface.create(baseTypeface, Typeface.BOLD)
            } else {
                baseTypeface
            }

            canvas.save()
            canvas.translate(metrics.boxLeft, metrics.boxTop)

            if (blockStyle == NoteBlockStyle.CHECKLIST) {
                val items = PaperNoteFormatter.parseChecklistItems(note.text)
                if (items.isEmpty()) {
                    canvas.restore()
                    continue
                }
                val circleRadius = layoutSpec.checklistCircleRadiusPx
                val circleGap = layoutSpec.checklistLeadingWidthPx
                val maxItemTextW = layoutSpec.maxTextWidthPx
                val rowSpacing = layoutSpec.checklistRowSpacingPx

                val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
                    paperBaseColorArgb = paperBaseColorArgb,
                    noteBackgroundTintArgb = note.backgroundTintArgb
                )
                val checkedTextColorArgb = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                    inkColorArgb = note.colorArgb,
                    surfaceBgArgb = effectiveSurfaceBgArgb
                )

                val layouts = items.map { item ->
                    val itemPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = if (item.checked) {
                            checkedTextColorArgb
                        } else {
                            note.colorArgb.toInt()
                        }
                        textSize = effectiveSizePx
                        typeface = resolvedTypeface
                        if (item.checked) {
                            flags = flags or Paint.STRIKE_THRU_TEXT_FLAG
                        }
                    }
                    val layout = StaticLayout.Builder
                        .obtain(item.text, 0, item.text.length, itemPaint, maxItemTextW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(
                            layoutSpec.staticLayoutLineSpacingAddPx,
                            layoutSpec.staticLayoutLineSpacingMult
                        )
                        .build()
                    item to layout
                }

                val maxLineW = layouts.maxOfOrNull { (_, layout) ->
                    (0 until layout.lineCount).maxOfOrNull { line -> layout.getLineWidth(line) } ?: 0f
                } ?: 0f
                val contentW = circleGap + maxLineW
                val totalH = layouts.sumOf { (_, layout) -> layout.height.toDouble() }.toFloat() +
                    rowSpacing * (layouts.size - 1).coerceAtLeast(0)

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
                        Color.red(note.colorArgb.toInt()),
                        Color.green(note.colorArgb.toInt()),
                        Color.blue(note.colorArgb.toInt())
                    )
                    style = Paint.Style.STROKE
                    strokeWidth = layoutSpec.checklistCircleStrokeWidthPx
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

                var cursorY = 0f
                for ((item, layout) in layouts) {
                    val firstLineCenterY = cursorY + (if (layout.lineCount > 0) {
                        (layout.getLineTop(0) + layout.getLineBottom(0)) * 0.5f
                    } else {
                        effectiveSizePx * 0.5f
                    })
                    val cx = circleRadius + 1f * scale
                    if (item.checked) {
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
                    canvas.translate(circleGap, cursorY)
                    layout.draw(canvas)
                    canvas.restore()
                    cursorY += layout.height + rowSpacing
                }
            } else if (blockStyle == NoteBlockStyle.BULLET) {
                val items = PaperNoteFormatter.parseBulletItems(note.text)
                if (items.isEmpty()) {
                    canvas.restore()
                    continue
                }
                val dotRadius = layoutSpec.bulletDotRadiusPx
                val dotGap = layoutSpec.bulletLeadingWidthPx
                val maxItemTextW = layoutSpec.maxTextWidthPx
                val rowSpacing = layoutSpec.bulletRowSpacingPx

                val itemPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = note.colorArgb.toInt()
                    textSize = effectiveSizePx
                    typeface = resolvedTypeface
                }
                val layouts = items.map { item ->
                    StaticLayout.Builder
                        .obtain(item.text, 0, item.text.length, itemPaint, maxItemTextW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(
                            layoutSpec.staticLayoutLineSpacingAddPx,
                            layoutSpec.staticLayoutLineSpacingMult
                        )
                        .build()
                }

                val maxLineW = layouts.maxOfOrNull { layout ->
                    (0 until layout.lineCount).maxOfOrNull { line -> layout.getLineWidth(line) } ?: 0f
                } ?: 0f
                val contentW = dotGap + maxLineW
                val totalH = layouts.sumOf { layout -> layout.height.toDouble() }.toFloat() +
                    rowSpacing * (layouts.size - 1).coerceAtLeast(0)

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

                val bulletDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(
                        (Color.alpha(note.colorArgb.toInt()) * 0.88f).roundToInt().coerceIn(0, 255),
                        Color.red(note.colorArgb.toInt()),
                        Color.green(note.colorArgb.toInt()),
                        Color.blue(note.colorArgb.toInt())
                    )
                    style = Paint.Style.FILL
                }

                var cursorY = 0f
                for (layout in layouts) {
                    val firstLineCenterY = cursorY + (if (layout.lineCount > 0) {
                        (layout.getLineTop(0) + layout.getLineBottom(0)) * 0.5f
                    } else {
                        effectiveSizePx * 0.5f
                    })
                    val cx = dotRadius + 2f * scale
                    canvas.drawCircle(cx, firstLineCenterY, dotRadius, bulletDotPaint)

                    canvas.save()
                    canvas.translate(dotGap, cursorY)
                    layout.draw(canvas)
                    canvas.restore()
                    cursorY += layout.height + rowSpacing
                }
            } else {
                val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = note.colorArgb.toInt()
                    textSize = effectiveSizePx
                    typeface = resolvedTypeface
                    isFakeBoldText = isBold
                    if (blockStyle == NoteBlockStyle.HEADING) {
                        letterSpacing = -0.015f
                    }
                }
                val maxTextW = layoutSpec.maxTextWidthPx
                val layout = StaticLayout.Builder
                    .obtain(note.text, 0, note.text.length, textPaint, maxTextW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(
                        layoutSpec.staticLayoutLineSpacingAddPx,
                        layoutSpec.staticLayoutLineSpacingMult
                    )
                    .build()

                if (Color.alpha(note.backgroundTintArgb.toInt()) > 0) {
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = note.backgroundTintArgb.toInt()
                        style = Paint.Style.FILL
                    }
                    val maxLineW = (0 until layout.lineCount)
                        .maxOfOrNull { line -> layout.getLineWidth(line) }
                        ?: layout.width.toFloat()
                    canvas.drawRoundRect(
                        RectF(0f, 0f, maxLineW + padX * 2f, layout.height + padY * 2f),
                        cornerRadius,
                        cornerRadius,
                        bgPaint
                    )
                }
                canvas.translate(padX, padY)
                layout.draw(canvas)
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

    /**
     * Cleans up expired and excess cached export files in [exportDir] while never deleting
     * [excludeFile] (the current/in-flight export file).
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
        val candidates = exportDir.listFiles()
            ?.filter { it.isFile && it.canonicalPath != excludePath }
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

            val rendered = renderPageToBitmapWithReport(
                context = context,
                content = content,
                template = template,
                grainEnabled = grainEnabled,
                transparentBackground = asPng && transparentBackground
            )
            try {
                currentCoroutineContext().ensureActive()
                val compressed = FileOutputStream(tempFile).use { fos ->
                    val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    rendered.bitmap.compress(format, 95, fos)
                }
                if (!compressed) {
                    throw IOException("图片压缩写入失败")
                }
                currentCoroutineContext().ensureActive()
                if (outFile.exists()) {
                    outFile.delete()
                }
                if (!tempFile.renameTo(outFile)) {
                    tempFile.copyTo(outFile, overwrite = true)
                    tempFile.delete()
                }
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
            outFile.delete()
            throw ce
        } catch (t: Throwable) {
            tempFile.delete()
            outFile.delete()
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

        override fun startPage(width: Int, height: Int, pageNumber: Int): PdfPageHandle {
            val pageInfo = PdfDocument.PageInfo.Builder(width, height, pageNumber).create()
            return AndroidPdfPageHandle(pdf.startPage(pageInfo))
        }

        override fun finishPage(page: PdfPageHandle) {
            pdf.finishPage((page as AndroidPdfPageHandle).raw)
        }

        override fun writeTo(out: FileOutputStream) {
            pdf.writeTo(out)
        }

        override fun close() {
            pdf.close()
        }
    }

    internal var pdfSessionFactory: () -> PdfDocumentSession = { AndroidPdfDocumentSession() }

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
            val singleW = 900
            val singleH = 1200
            val totalPages = pages.size
            var totalPhotos = 0
            var failedPhotos = 0

            try {
                if (!twoPageSpread) {
                    pages.forEachIndexed { idx, (entity, content) ->
                        currentCoroutineContext().ensureActive()
                        val pdfPage = pdf.startPage(singleW, singleH, idx + 1)
                        val template = PaperTemplate.entries.firstOrNull { it.name == entity.paperTemplate }
                            ?: PaperTemplate.PURE_WHITE
                        var renderedBitmap: Bitmap? = null
                        try {
                            val rendered = renderPageToBitmapWithReport(
                                context = context,
                                content = content,
                                template = template,
                                grainEnabled = entity.paperGrainEnabled,
                                transparentBackground = false,
                                width = singleW,
                                height = singleH
                            )
                            renderedBitmap = rendered.bitmap
                            totalPhotos += rendered.report.totalPhotos
                            failedPhotos += rendered.report.failedPhotos
                            pdfPage.canvas.drawBitmap(rendered.bitmap, 0f, 0f, null)
                            pdf.finishPage(pdfPage)
                        } finally {
                            if (renderedBitmap != null && !renderedBitmap.isRecycled) {
                                renderedBitmap.recycle()
                            }
                        }
                        onProgress?.invoke(idx + 1, totalPages)
                    }
                } else {
                    val spreadW = singleW * 2
                    var sheetNumber = 1
                    var i = 0
                    while (i < pages.size) {
                        currentCoroutineContext().ensureActive()
                        val pdfPage = pdf.startPage(spreadW, singleH, sheetNumber++)

                        val (leftEntity, leftContent) = pages[i]
                        val leftTemplate = PaperTemplate.entries.firstOrNull { it.name == leftEntity.paperTemplate }
                            ?: PaperTemplate.PURE_WHITE
                        var leftBitmap: Bitmap? = null
                        var rightBitmap: Bitmap? = null
                        var blankBitmap: Bitmap? = null
                        try {
                            val leftRendered = renderPageToBitmapWithReport(
                                context = context,
                                content = leftContent,
                                template = leftTemplate,
                                grainEnabled = leftEntity.paperGrainEnabled,
                                transparentBackground = false,
                                width = singleW,
                                height = singleH
                            )
                            leftBitmap = leftRendered.bitmap
                            totalPhotos += leftRendered.report.totalPhotos
                            failedPhotos += leftRendered.report.failedPhotos
                            pdfPage.canvas.drawBitmap(leftRendered.bitmap, 0f, 0f, null)

                            if (i + 1 < pages.size) {
                                currentCoroutineContext().ensureActive()
                                val (rightEntity, rightContent) = pages[i + 1]
                                val rightTemplate = PaperTemplate.entries.firstOrNull { it.name == rightEntity.paperTemplate }
                                    ?: PaperTemplate.PURE_WHITE
                                val rightRendered = renderPageToBitmapWithReport(
                                    context = context,
                                    content = rightContent,
                                    template = rightTemplate,
                                    grainEnabled = rightEntity.paperGrainEnabled,
                                    transparentBackground = false,
                                    width = singleW,
                                    height = singleH
                                )
                                rightBitmap = rightRendered.bitmap
                                totalPhotos += rightRendered.report.totalPhotos
                                failedPhotos += rightRendered.report.failedPhotos
                                pdfPage.canvas.drawBitmap(rightRendered.bitmap, singleW.toFloat(), 0f, null)
                            } else {
                                // Clean matching blank facing sheet
                                blankBitmap = Bitmap.createBitmap(singleW, singleH, Bitmap.Config.ARGB_8888)
                                PaperRenderer.drawPaperBackground(
                                    canvas = Canvas(blankBitmap),
                                    width = singleW.toFloat(),
                                    height = singleH.toFloat(),
                                    template = leftTemplate,
                                    grainEnabled = leftEntity.paperGrainEnabled,
                                    isSpreadGutter = false,
                                    customTintArgb = leftContent.pageBackgroundArgb
                                )
                                pdfPage.canvas.drawBitmap(blankBitmap, singleW.toFloat(), 0f, null)
                            }

                            // Draw subtle bookbinding gutter shadow down center
                            val gutterPaint = Paint().apply {
                                shader = android.graphics.LinearGradient(
                                    singleW - 28f, 0f, singleW + 28f, 0f,
                                    intArrayOf(Color.TRANSPARENT, Color.argb(42, 40, 30, 20), Color.TRANSPARENT),
                                    floatArrayOf(0f, 0.5f, 1f),
                                    android.graphics.Shader.TileMode.CLAMP
                                )
                            }
                            pdfPage.canvas.drawRect(singleW - 28f, 0f, singleW + 28f, singleH.toFloat(), gutterPaint)

                            pdf.finishPage(pdfPage)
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
                currentCoroutineContext().ensureActive()
                if (outFile.exists()) {
                    outFile.delete()
                }
                if (!tempFile.renameTo(outFile)) {
                    tempFile.copyTo(outFile, overwrite = true)
                    tempFile.delete()
                }
            } finally {
                pdf.close()
            }

            Result.success(
                ExportFileResult(
                    file = outFile,
                    totalPhotos = totalPhotos,
                    failedPhotos = failedPhotos
                )
            )
        } catch (ce: CancellationException) {
            tempFile.delete()
            outFile.delete()
            throw ce
        } catch (t: Throwable) {
            tempFile.delete()
            outFile.delete()
            Result.failure(t)
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }
}
