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
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * High-resolution offscreen renderer & exporter for PNG (opaque or transparent),
 * JPG, and multi-page / bound-spread PDF journals.
 */
object ExportEngine {

    const val EXPORT_WIDTH = 1536
    const val EXPORT_HEIGHT = 2048

    fun renderPageToBitmap(
        context: Context,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        transparentBackground: Boolean = false,
        width: Int = EXPORT_WIDTH,
        height: Int = EXPORT_HEIGHT,
        isSpreadGutter: Boolean = false
    ): Bitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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

        // 1. Collage photos underneath ink (with realistic paper shadow)
        drawCollagePhotos(canvas, content.photos, wF, hF)

        // 2. Ink layer rendered onto dedicated transparent bitmap so Eraser CLEAR preserves paper & photos!
        val inkBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val inkCanvas = Canvas(inkBitmap)
        for (stroke in content.strokes) {
            StrokeRenderer.renderStroke(inkCanvas, stroke, wF, hF, inkBitmap)
        }
        canvas.drawBitmap(inkBitmap, 0f, 0f, null)
        inkBitmap.recycle()

        // 3. Text note boxes on top
        drawTextNotes(context, canvas, content.notes, wF, hF)

        return result
    }

    private fun drawCollagePhotos(
        canvas: Canvas,
        photos: List<CollagePhotoItem>,
        width: Float,
        height: Float
    ) {
        CollagePhotoRenderer.drawCollagePhotos(
            canvas = canvas,
            photos = photos,
            width = width,
            height = height,
            drawShadow = true,
            recycleAfterDraw = true
        ) { item ->
            val geom = CollagePhotoRenderer.computePhotoGeometry(item, width, height)
            CollagePhotoRenderer.decodeSampledBitmap(
                filePath = item.filePath,
                reqWidth = geom.photoW.toInt().coerceAtLeast(1),
                reqHeight = geom.photoH.toInt().coerceAtLeast(1)
            )
        }
    }

    private fun drawTextNotes(
        context: Context,
        canvas: Canvas,
        notes: List<CanvasTextNote>,
        width: Float,
        height: Float
    ) {
        val scale = minOf(width, height) / 315f
        for (note in notes) {
            val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                ?: NoteFontStyle.HANDWRITING
            val typeface = resolveTypeface(context, noteFontStyle)
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = note.colorArgb.toInt()
                textSize = note.fontSizeSp * scale
                this.typeface = typeface
            }
            val maxTextW = (width * 0.76f).toInt().coerceAtLeast(100)
            val layout = StaticLayout.Builder
                .obtain(note.text, 0, note.text.length, textPaint, maxTextW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(4f * scale, 1.15f)
                .build()

            val x = note.x * width
            val y = note.y * height
            canvas.save()
            canvas.translate(x, y)
            if (Color.alpha(note.backgroundTintArgb.toInt()) > 0) {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = note.backgroundTintArgb.toInt()
                    style = Paint.Style.FILL
                }
                val pad = 10f * scale
                canvas.drawRoundRect(
                    RectF(-pad, -pad * 0.6f, layout.width + pad, layout.height + pad * 0.6f),
                    10f * scale,
                    10f * scale,
                    bgPaint
                )
            }
            layout.draw(canvas)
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

    suspend fun exportSinglePageImage(
        context: Context,
        fileName: String,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        asPng: Boolean,
        transparentBackground: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val ext = if (asPng) "png" else "jpg"
            val outFile = File(exportDir, "${fileName.replace(Regex("[^\\w\\u4e00-\\u9fa5-]"), "_")}.$ext")
            val bmp = renderPageToBitmap(
                context = context,
                content = content,
                template = template,
                grainEnabled = grainEnabled,
                transparentBackground = asPng && transparentBackground
            )
            FileOutputStream(outFile).use { fos ->
                val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                bmp.compress(format, 95, fos)
            }
            bmp.recycle()
            outFile
        }
    }

    suspend fun exportJournalPdf(
        context: Context,
        journalTitle: String,
        pages: List<Pair<PageEntity, PageContent>>,
        twoPageSpread: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safeTitle = journalTitle.replace(Regex("[^\\w\\u4e00-\\u9fa5-]"), "_").ifBlank { "InkPaper" }
            val outFile = File(exportDir, "${safeTitle}_${if (twoPageSpread) "spread" else "single"}.pdf")

            val pdf = PdfDocument()
            val singleW = 900
            val singleH = 1200

            if (!twoPageSpread) {
                pages.forEachIndexed { idx, (entity, content) ->
                    val pageInfo = PdfDocument.PageInfo.Builder(singleW, singleH, idx + 1).create()
                    val pdfPage = pdf.startPage(pageInfo)
                    val template = PaperTemplate.entries.firstOrNull { it.name == entity.paperTemplate }
                        ?: PaperTemplate.PURE_WHITE
                    val bmp = renderPageToBitmap(
                        context = context,
                        content = content,
                        template = template,
                        grainEnabled = entity.paperGrainEnabled,
                        transparentBackground = false,
                        width = singleW,
                        height = singleH
                    )
                    pdfPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                    bmp.recycle()
                    pdf.finishPage(pdfPage)
                }
            } else {
                val spreadW = singleW * 2
                var sheetNumber = 1
                var i = 0
                while (i < pages.size) {
                    val pageInfo = PdfDocument.PageInfo.Builder(spreadW, singleH, sheetNumber++).create()
                    val pdfPage = pdf.startPage(pageInfo)

                    val (leftEntity, leftContent) = pages[i]
                    val leftTemplate = PaperTemplate.entries.firstOrNull { it.name == leftEntity.paperTemplate }
                        ?: PaperTemplate.PURE_WHITE
                    val leftBmp = renderPageToBitmap(
                        context, leftContent, leftTemplate, leftEntity.paperGrainEnabled,
                        false, singleW, singleH
                    )
                    pdfPage.canvas.drawBitmap(leftBmp, 0f, 0f, null)
                    leftBmp.recycle()

                    if (i + 1 < pages.size) {
                        val (rightEntity, rightContent) = pages[i + 1]
                        val rightTemplate = PaperTemplate.entries.firstOrNull { it.name == rightEntity.paperTemplate }
                            ?: PaperTemplate.PURE_WHITE
                        val rightBmp = renderPageToBitmap(
                            context, rightContent, rightTemplate, rightEntity.paperGrainEnabled,
                            false, singleW, singleH
                        )
                        pdfPage.canvas.drawBitmap(rightBmp, singleW.toFloat(), 0f, null)
                        rightBmp.recycle()
                    } else {
                        // Clean matching blank facing sheet
                        val blank = Bitmap.createBitmap(singleW, singleH, Bitmap.Config.ARGB_8888)
                        PaperRenderer.drawPaperBackground(Canvas(blank), singleW.toFloat(), singleH.toFloat(), leftTemplate, true)
                        pdfPage.canvas.drawBitmap(blank, singleW.toFloat(), 0f, null)
                        blank.recycle()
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
                    i += 2
                }
            }

            FileOutputStream(outFile).use { pdf.writeTo(it) }
            pdf.close()
            outFile
        }
    }
}
