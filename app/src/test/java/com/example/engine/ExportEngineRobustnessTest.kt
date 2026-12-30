package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportEngineRobustnessTest {

    private class FakePdfDocumentSession : ExportEngine.PdfDocumentSession {
        var startedPages = 0
        var finishedPages = 0
        var closed = false
        private val backingBitmaps = mutableListOf<Bitmap>()

        override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle {
            startedPages++
            val bmp = Bitmap.createBitmap(width.coerceAtMost(64), height.coerceAtMost(64), Bitmap.Config.ARGB_8888)
            backingBitmaps += bmp
            val c = Canvas(bmp)
            return object : ExportEngine.PdfPageHandle {
                override val canvas: Canvas = c
            }
        }

        override fun finishPage(page: ExportEngine.PdfPageHandle) {
            finishedPages++
        }

        override fun writeTo(out: FileOutputStream) {
            out.write("%PDF-1.4\n%%pages=$finishedPages\n".toByteArray())
        }

        override fun close() {
            closed = true
            backingBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            backingBitmaps.clear()
        }
    }

    private val defaultPdfSessionFactory = ExportEngine.pdfSessionFactory
    private val defaultPdfPageRenderer = ExportEngine.pdfPageRenderer
    private val defaultSinglePageBitmapRenderer = ExportEngine.singlePageBitmapRenderer
    private val defaultSinglePageBitmapCompressor = ExportEngine.singlePageBitmapCompressor
    private val createdPdfSessions = mutableListOf<FakePdfDocumentSession>()

    @Before
    fun setUpPdfSessionFactory() {
        createdPdfSessions.clear()
        ExportEngine.pdfSessionFactory = {
            FakePdfDocumentSession().also { createdPdfSessions += it }
        }
        ExportEngine.pdfPageRenderer = defaultPdfPageRenderer
        ExportEngine.singlePageBitmapRenderer = defaultSinglePageBitmapRenderer
        ExportEngine.singlePageBitmapCompressor = defaultSinglePageBitmapCompressor
    }

    @After
    fun tearDownPdfSessionFactory() {
        ExportEngine.pdfSessionFactory = defaultPdfSessionFactory
        ExportEngine.pdfPageRenderer = defaultPdfPageRenderer
        ExportEngine.singlePageBitmapRenderer = defaultSinglePageBitmapRenderer
        ExportEngine.singlePageBitmapCompressor = defaultSinglePageBitmapCompressor
    }

    private fun writeSolidPng(color: Int, width: Int = 240, height: Int = 180): File {
        val file = File.createTempFile("export_robust_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun samplePageEntity(id: String, index: Int): PageEntity = PageEntity(
        id = id,
        journalId = "j_export",
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        paperGrainEnabled = false,
        contentJson = "{}",
        updatedAt = 1000L + index
    )

    @Test
    fun computeTargetPhotoDecodeSize_appliesClarityHeadroomAndBoundsOversizedItems() {
        val halfWidthPhoto = CollagePhotoItem(
            id = "p_half",
            filePath = "/tmp/sample.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f
        )
        val (reqW, reqH) = ExportEngine.computeTargetPhotoDecodeSize(
            item = halfWidthPhoto,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        // 500 * 1.25 = 625
        assertEquals(625, reqW)
        assertEquals(625, reqH)

        // Extremely zoomed-in photo must stay bounded at 2x max canvas dimension
        val oversizedPhoto = halfWidthPhoto.copy(widthNorm = 10.0f)
        val (boundedW, boundedH) = ExportEngine.computeTargetPhotoDecodeSize(
            item = oversizedPhoto,
            canvasWidth = 900f,
            canvasHeight = 1200f
        )
        assertEquals(2400, boundedW)
        assertEquals(2400, boundedH)

        // Tiny thumbnail photo still respects minimum bound
        val tinyPhoto = halfWidthPhoto.copy(widthNorm = 0.01f)
        val (minW, minH) = ExportEngine.computeTargetPhotoDecodeSize(
            item = tinyPhoto,
            canvasWidth = 300f,
            canvasHeight = 400f
        )
        assertEquals(ExportEngine.MIN_PHOTO_DECODE_DIMENSION, minW)
        assertEquals(ExportEngine.MIN_PHOTO_DECODE_DIMENSION, minH)
    }

    @Test
    fun renderAndExport_explicitlyReportMissingAndCorruptCollagePhotos() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validFile = writeSolidPng(Color.rgb(30, 140, 210), width = 320, height = 240)
        val corruptFile = File.createTempFile("corrupt_photo_", ".png").apply {
            deleteOnExit()
            writeText("not-a-valid-png")
        }
        val missingPath = File(context.cacheDir, "definitely_missing_${System.nanoTime()}.png").absolutePath

        val content = PageContent(
            photos = listOf(
                CollagePhotoItem("ok", validFile.absolutePath, 0.3f, 0.3f, 0.35f, 4f / 3f),
                CollagePhotoItem("missing", missingPath, 0.7f, 0.3f, 0.35f, 1.0f),
                CollagePhotoItem("corrupt", corruptFile.absolutePath, 0.5f, 0.7f, 0.35f, 1.0f)
            )
        )

        val rendered = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 360,
            height = 480
        )
        try {
            assertEquals(3, rendered.report.totalPhotos)
            assertEquals(1, rendered.report.loadedPhotos)
            assertEquals(2, rendered.report.failedPhotos)
            assertTrue(rendered.report.hasMissingPhotos)
        } finally {
            rendered.bitmap.recycle()
        }

        val singleRes = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = "missing_report_test",
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = true,
            transparentBackground = false
        )
        assertTrue(singleRes.isSuccess)
        val singleExport = singleRes.getOrThrow()
        assertTrue(singleExport.file.exists())
        assertEquals(3, singleExport.totalPhotos)
        assertEquals(2, singleExport.failedPhotos)
        assertTrue(singleExport.hasMissingPhotos)

        val pdfRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = "缺失图测试",
            pages = listOf(samplePageEntity("p1", 0) to content),
            twoPageSpread = false
        )
        assertTrue("PDF export failed: ${pdfRes.exceptionOrNull()}", pdfRes.isSuccess)
        val pdfExport = pdfRes.getOrThrow()
        assertTrue(pdfExport.file.exists())
        assertEquals(3, pdfExport.totalPhotos)
        assertEquals(2, pdfExport.failedPhotos)
        assertTrue(pdfExport.hasMissingPhotos)
    }

    @Test
    fun exportJournalPdf_rejectsEmptyPageListAndWritesNoFile() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports")
        val targetName = "空笔记本测试_single.pdf"
        File(exportDir, targetName).delete()

        val result = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = "空笔记本测试",
            pages = emptyList(),
            twoPageSpread = false
        )

        assertTrue("Empty journal PDF export must fail", result.isFailure)
        assertTrue(
            "Error message should be clear Simplified Chinese",
            result.exceptionOrNull()?.message?.contains("暂无可导出") == true
        )
        assertFalse("No empty PDF file should be created", File(exportDir, targetName).exists())
    }

    @Test
    fun cleanupExportCache_evictsExpiredAndExcessFilesWithoutDeletingExcludedCurrentFile() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "export_cache_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            val now = 2_000_000_000L
            val expiredFile = File(tempDir, "expired.pdf").apply {
                writeText("old")
                setLastModified(now - ExportEngine.MAX_EXPORT_CACHE_AGE_MS - 60_000L)
            }
            val recentFiles = (1..5).map { idx ->
                File(tempDir, "recent_$idx.png").apply {
                    writeText("data_$idx")
                    setLastModified(now - (6 - idx) * 1_000L)
                }
            }
            val currentFile = File(tempDir, "current_export.pdf").apply {
                writeText("active")
                setLastModified(now - ExportEngine.MAX_EXPORT_CACHE_AGE_MS - 999_000L) // Even if older, must be excluded!
            }

            val deleted = ExportEngine.cleanupExportCache(
                exportDir = tempDir,
                excludeFile = currentFile,
                maxRetainedFiles = 2,
                maxAgeMillis = ExportEngine.MAX_EXPORT_CACHE_AGE_MS,
                nowMillis = now
            )

            assertEquals(4, deleted) // 1 expired + 3 excess recent files
            assertFalse("Expired file must be removed", expiredFile.exists())
            assertTrue("Excluded current file must NEVER be deleted", currentFile.exists())
            assertTrue("Newest file 5 should remain", recentFiles[4].exists())
            assertTrue("Second newest file 4 should remain", recentFiles[3].exists())
            assertFalse("Older file 1 should be evicted", recentFiles[0].exists())
            assertFalse("Older file 2 should be evicted", recentFiles[1].exists())
            assertFalse("Older file 3 should be evicted", recentFiles[2].exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun exportJournalPdf_reportsPerPageProgressAndCleansUpOnCancellation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pages = (0 until 4).map { idx -> samplePageEntity("p_$idx", idx) to PageContent() }
        val progressEvents = mutableListOf<Pair<Int, Int>>()

        val okRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = "进度测试",
            pages = pages,
            twoPageSpread = false,
            onProgress = { completed, total -> progressEvents += completed to total }
        )
        assertTrue("PDF export failed: ${okRes.exceptionOrNull()}", okRes.isSuccess)
        assertEquals(listOf(1 to 4, 2 to 4, 3 to 4, 4 to 4), progressEvents)
        assertTrue(okRes.getOrThrow().file.exists())

        // Now cancel mid-way after page 1 and verify unfinished temp/output files are cleaned up
        val exportDir = File(context.cacheDir, "exports")
        val cancelTitle = "中途取消测试_${System.nanoTime()}"
        val expectedOutFile = File(exportDir, "${cancelTitle}_single.pdf")
        val page1Rendered = CountDownLatch(1)
        val allowContinue = CountDownLatch(1)
        val progressCount = AtomicInteger(0)

        val job = async(Dispatchers.Default, start = CoroutineStart.DEFAULT) {
            ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = cancelTitle,
                pages = pages,
                twoPageSpread = false,
                onProgress = { completed, _ ->
                    progressCount.set(completed)
                    if (completed == 1) {
                        page1Rendered.countDown()
                        allowContinue.await(3, TimeUnit.SECONDS)
                    }
                }
            )
        }

        assertTrue("First page should finish before cancel", page1Rendered.await(5, TimeUnit.SECONDS))
        job.cancel(CancellationException("cancel-test"))
        allowContinue.countDown()
        job.cancelAndJoin()

        assertTrue("Job should be cancelled", job.isCancelled)
        assertFalse("Cancelled export must not leave output PDF", expectedOutFile.exists())
        val leftoverTemps = exportDir.listFiles()?.filter { it.name.startsWith(".tmp_") && it.name.contains(cancelTitle) }.orEmpty()
        assertTrue("Cancelled export must not leave temp files", leftoverTemps.isEmpty())
        assertTrue("All PdfDocument sessions must be closed in finally", createdPdfSessions.isNotEmpty() && createdPdfSessions.all { it.closed })
    }

    @Test
    fun exportJournalPdf_twoPageSpreadOddLastPage_inheritsLeftPageGrainAndCustomTint() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val capturedSheets = mutableListOf<Bitmap>()

        ExportEngine.pdfSessionFactory = {
            object : ExportEngine.PdfDocumentSession {
                private val bitmaps = mutableListOf<Bitmap>()
                override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle {
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmaps += bmp
                    return object : ExportEngine.PdfPageHandle {
                        override val canvas: Canvas = Canvas(bmp)
                    }
                }

                override fun finishPage(page: ExportEngine.PdfPageHandle) {
                    bitmaps.lastOrNull()?.let { latest ->
                        capturedSheets += latest.copy(Bitmap.Config.ARGB_8888, false)
                    }
                }

                override fun writeTo(out: FileOutputStream) {
                    out.write("%PDF-1.4\n".toByteArray())
                }

                override fun close() {
                    bitmaps.forEach { if (!it.isRecycled) it.recycle() }
                    bitmaps.clear()
                }
            }
        }

        try {
            // Case 1: grainEnabled = false + custom crimson tint -> right blank sheet must be uniform crimson
            val crimsonTint = 0xFFC9262FL
            val pageNoGrain = samplePageEntity("p_odd_1", 0).copy(
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                paperGrainEnabled = false
            )
            val res1 = ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = "双页奇数末页无纸纹",
                pages = listOf(pageNoGrain to PageContent(pageBackgroundArgb = crimsonTint)),
                twoPageSpread = true
            )
            assertTrue("Spread PDF export failed: ${res1.exceptionOrNull()}", res1.isSuccess)
            assertEquals(1, capturedSheets.size)

            val sheet1 = capturedSheets[0]
            assertEquals(1800, sheet1.width)
            assertEquals(1200, sheet1.height)
            // Sample well inside the right blank page (away from center gutter [872..928])
            val expectedCrimson = crimsonTint.toInt()
            for (y in listOf(200, 600, 1000)) {
                for (x in listOf(1100, 1400, 1700)) {
                    assertEquals(
                        "Right blank sheet at ($x,$y) must match left custom tint with grain disabled",
                        expectedCrimson,
                        sheet1.getPixel(x, y)
                    )
                }
            }

            // Case 2: grainEnabled = true + DOT_GRID + custom teal tint -> right blank sheet matches PaperRenderer output
            capturedSheets.forEach { it.recycle() }
            capturedSheets.clear()
            val tealTint = 0xFF28A994L
            val pageWithGrain = samplePageEntity("p_odd_2", 0).copy(
                paperTemplate = PaperTemplate.DOT_GRID.name,
                paperGrainEnabled = true
            )
            val res2 = ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = "双页奇数末页含纸纹",
                pages = listOf(pageWithGrain to PageContent(pageBackgroundArgb = tealTint)),
                twoPageSpread = true
            )
            assertTrue("Spread PDF export with grain failed: ${res2.exceptionOrNull()}", res2.isSuccess)
            assertEquals(1, capturedSheets.size)

            val sheet2 = capturedSheets[0]
            val referenceRight = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
            try {
                PaperRenderer.drawPaperBackground(
                    canvas = Canvas(referenceRight),
                    width = 900f,
                    height = 1200f,
                    template = PaperTemplate.DOT_GRID,
                    grainEnabled = true,
                    isSpreadGutter = false,
                    customTintArgb = tealTint
                )
                for (y in listOf(150, 450, 750, 1050)) {
                    for (x in listOf(200, 450, 700)) {
                        assertEquals(
                            "Right blank sheet pixel ($x,$y) must match left template+grain+tint",
                            referenceRight.getPixel(x, y),
                            sheet2.getPixel(900 + x, y)
                        )
                    }
                }
            } finally {
                referenceRight.recycle()
            }
        } finally {
            capturedSheets.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test
    fun drawTextNotes_scalesByCanvasWidthAlignsOriginWithoutNegativeOffsetAndUsesCheckedColor() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Font size scales linearly with canvas width (independent of height)
        val sizeAt390 = ExportEngine.computeNoteEffectiveTextSizePx(22f, NoteBlockStyle.BODY, 390f)
        val sizeAt780 = ExportEngine.computeNoteEffectiveTextSizePx(22f, NoteBlockStyle.BODY, 780f)
        val sizeAt1560 = ExportEngine.computeNoteEffectiveTextSizePx(22f, NoteBlockStyle.BODY, 1560f)
        assertEquals(22f, sizeAt390, 0.001f)
        assertEquals(44f, sizeAt780, 0.001f)
        assertEquals(88f, sizeAt1560, 0.001f)

        // 2. Note box origin starts strictly at (note.x * width, note.y * height) with inward padding (no negative offset)
        val width = 780
        val height = 1040
        val noteBgColor = 0xFFFBF3D5L
        val note = CanvasTextNote(
            id = "nt_origin",
            text = "对齐坐标原点",
            x = 0.25f,
            y = 0.30f,
            colorArgb = 0xFF1F1C19L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 22f,
            backgroundTintArgb = noteBgColor,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val metrics = ExportEngine.computeNoteBoxMetrics(note, width.toFloat(), height.toFloat())
        assertEquals(195f, metrics.boxLeft, 0.01f)
        assertEquals(312f, metrics.boxTop, 0.01f)
        assertEquals(195f + 16f, metrics.contentLeft, 0.01f)
        assertEquals(312f + 10f, metrics.contentTop, 0.01f)

        val bmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(notes = listOf(note)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = width,
            height = height
        )
        try {
            val paperBase = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
            // Pixels strictly left of boxLeft or above boxTop must remain untouched paper background
            for (y in (metrics.boxTop.toInt() - 20) until metrics.boxTop.toInt()) {
                for (x in (metrics.boxLeft.toInt() - 20)..(metrics.boxLeft.toInt() + 120)) {
                    assertEquals(
                        "No note pixels may spill above boxTop at ($x,$y)",
                        paperBase,
                        bmp.getPixel(x, y)
                    )
                }
            }
            for (y in metrics.boxTop.toInt()..(metrics.boxTop.toInt() + 80)) {
                for (x in (metrics.boxLeft.toInt() - 20) until metrics.boxLeft.toInt()) {
                    assertEquals(
                        "No note pixels may spill left of boxLeft at ($x,$y)",
                        paperBase,
                        bmp.getPixel(x, y)
                    )
                }
            }
            // Inside the background box (just past the rounded corner) we must see the note background color
            val insideBgPixel = bmp.getPixel(metrics.boxLeft.toInt() + 24, metrics.boxTop.toInt() + 3)
            assertEquals(noteBgColor.toInt(), insideBgPixel)
        } finally {
            bmp.recycle()
        }

        // 3. Checked checklist items use aligned dimmed color 0xFF8E8A84 and BULLET items render cleanly
        val listContent = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "nt_check",
                    text = "- [x] 已完成事项",
                    x = 0.20f,
                    y = 0.20f,
                    colorArgb = 0xFF1F1C19L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 24f,
                    backgroundTintArgb = 0x00000000L,
                    blockStyle = NoteBlockStyle.CHECKLIST.name
                ),
                CanvasTextNote(
                    id = "nt_bullet",
                    text = "• 项目符号条目",
                    x = 0.20f,
                    y = 0.45f,
                    colorArgb = 0xFF1F1C19L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 24f,
                    backgroundTintArgb = noteBgColor,
                    blockStyle = NoteBlockStyle.BULLET.name
                )
            )
        )
        val listBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = listContent,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = 780,
            height = 1040
        )
        try {
            val expectedCheckedRgb = ExportEngine.CHECKED_TEXT_COLOR_ARGB and 0x00FFFFFF
            var foundCheckedTextPixel = false
            for (y in 208..320) {
                for (x in 200..600) {
                    val px = listBmp.getPixel(x, y)
                    if (Color.alpha(px) > 180 && (px and 0x00FFFFFF) == expectedCheckedRgb) {
                        foundCheckedTextPixel = true
                        break
                    }
                }
                if (foundCheckedTextPixel) break
            }
            assertTrue("Expected checked checklist text pixels with color #8E8A84", foundCheckedTextPixel)
            // Verify bullet note has no pixels spilling left of x=0.20*780=156
            for (y in 468..540) {
                for (x in 130 until 156) {
                    assertEquals(
                        "Bullet note must not spill left of boxLeft at ($x,$y)",
                        Color.TRANSPARENT,
                        listBmp.getPixel(x, y)
                    )
                }
            }
        } finally {
            listBmp.recycle()
        }
    }

    private class StrictPdfDocumentSession : ExportEngine.PdfDocumentSession {
        var startedPages = 0
        var finishedPages = 0
        var closed = false
        var activePage: ExportEngine.PdfPageHandle? = null
        private val backingBitmaps = mutableListOf<Bitmap>()

        override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle {
            check(activePage == null) { "Current page not finished!" }
            startedPages++
            val bmp = Bitmap.createBitmap(width.coerceAtMost(64), height.coerceAtMost(64), Bitmap.Config.ARGB_8888)
            backingBitmaps += bmp
            val c = Canvas(bmp)
            val handle = object : ExportEngine.PdfPageHandle {
                override val canvas: Canvas = c
            }
            activePage = handle
            return handle
        }

        override fun finishPage(page: ExportEngine.PdfPageHandle) {
            check(activePage === page) { "No matching active page to finish!" }
            activePage = null
            finishedPages++
        }

        override fun writeTo(out: FileOutputStream) {
            check(activePage == null) { "Current page not finished!" }
            out.write("%PDF-1.4\n%%pages=$finishedPages\n".toByteArray())
        }

        override fun close() {
            closed = true
            backingBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            backingBitmaps.clear()
            if (activePage != null) {
                throw IllegalStateException("Current page not finished!")
            }
        }
    }

    @Test
    fun exportJournalPdf_singlePageRenderException_preservesOriginalErrorWithoutUnfinishedPage() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports")
        val title = "单页渲染异常回归_${System.nanoTime()}"
        val expectedOutFile = File(exportDir, "${title}_single.pdf")
        val session = StrictPdfDocumentSession()
        ExportEngine.pdfSessionFactory = { session }

        val renderCalls = AtomicInteger(0)
        val expectedError = IllegalStateException("模拟第2页渲染失败")
        ExportEngine.pdfPageRenderer = { ctx, content, template, grain, width, height ->
            if (renderCalls.incrementAndGet() == 2) {
                throw expectedError
            }
            defaultPdfPageRenderer(ctx, content, template, grain, width, height)
        }

        val pages = listOf(
            samplePageEntity("p1", 0) to PageContent(),
            samplePageEntity("p2", 1) to PageContent()
        )
        val result = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = title,
            pages = pages,
            twoPageSpread = false
        )

        assertTrue("Export must fail on render error", result.isFailure)
        assertEquals(expectedError, result.exceptionOrNull())
        assertEquals(1, session.startedPages)
        assertEquals(1, session.finishedPages)
        assertEquals(null, session.activePage)
        assertTrue("Session must be closed", session.closed)
        assertFalse("Failed export must not leave output PDF", expectedOutFile.exists())
        val leftoverTemps = exportDir.listFiles()?.filter { it.name.startsWith(".tmp_") && it.name.contains(title) }.orEmpty()
        assertTrue("Failed export must not leave temp files", leftoverTemps.isEmpty())
    }

    @Test
    fun exportJournalPdf_twoPageSpreadCancelledBeforeRightPage_recyclesLeftBitmapAndRethrowsCancellation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports")
        val title = "双页右页取消回归_${System.nanoTime()}"
        val expectedOutFile = File(exportDir, "${title}_spread.pdf")
        val session = StrictPdfDocumentSession()
        ExportEngine.pdfSessionFactory = { session }

        var capturedLeftBitmap: Bitmap? = null
        var rightPageRenderAttempted = false
        val renderCalls = AtomicInteger(0)
        val expectedCancel = CancellationException("cancel-before-right-page")
        lateinit var exportJob: kotlinx.coroutines.Deferred<Result<ExportEngine.ExportFileResult>>

        ExportEngine.pdfPageRenderer = { ctx, content, template, grain, width, height ->
            val callIndex = renderCalls.incrementAndGet()
            if (callIndex == 1) {
                val rendered = defaultPdfPageRenderer(ctx, content, template, grain, width, height)
                capturedLeftBitmap = rendered.bitmap
                exportJob.cancel(expectedCancel)
                rendered
            } else {
                rightPageRenderAttempted = true
                defaultPdfPageRenderer(ctx, content, template, grain, width, height)
            }
        }

        val pages = listOf(
            samplePageEntity("p_left", 0) to PageContent(),
            samplePageEntity("p_right", 1) to PageContent()
        )

        exportJob = async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = title,
                pages = pages,
                twoPageSpread = true
            )
        }
        exportJob.start()

        var thrown: Throwable? = null
        try {
            exportJob.await()
        } catch (t: Throwable) {
            thrown = t
        }

        assertTrue("CancellationException must propagate instead of being masked by close()", thrown is CancellationException)
        assertEquals("cancel-before-right-page", thrown?.message)
        assertFalse("Right page must not be rendered after cancellation", rightPageRenderAttempted)
        assertTrue("Left bitmap must be recycled when cancelled before right page", capturedLeftBitmap?.isRecycled == true)
        assertEquals("No PDF page should be started before both spread bitmaps are ready", 0, session.startedPages)
        assertEquals(0, session.finishedPages)
        assertEquals(null, session.activePage)
        assertTrue("Session must be closed", session.closed)
        assertFalse("Cancelled export must not leave output PDF", expectedOutFile.exists())
        val leftoverTemps = exportDir.listFiles()?.filter { it.name.startsWith(".tmp_") && it.name.contains(title) }.orEmpty()
        assertTrue("Cancelled export must not leave temp files", leftoverTemps.isEmpty())
    }

    @Test
    fun exportJournalPdf_drawPhaseFailureAndCancellation_finishActivePageAndPreservePrimaryThrowable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports")

        // Case 1: Drawing throws a runtime error, while finishPage() and close() also throw
        val renderFailTitle = "绘制异常兜底_${System.nanoTime()}"
        val renderFailOut = File(exportDir, "${renderFailTitle}_single.pdf")
        var finishAttempted1 = false
        var closeAttempted1 = false
        val drawError = RuntimeException("绘制阶段底层异常")
        ExportEngine.pdfSessionFactory = {
            object : ExportEngine.PdfDocumentSession {
                override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle =
                    object : ExportEngine.PdfPageHandle {
                        override val canvas: Canvas
                            get() = throw drawError
                    }

                override fun finishPage(page: ExportEngine.PdfPageHandle) {
                    finishAttempted1 = true
                    throw IllegalStateException("finishPage secondary error")
                }

                override fun writeTo(out: FileOutputStream) = Unit

                override fun close() {
                    closeAttempted1 = true
                    throw IllegalStateException("Current page not finished!")
                }
            }
        }

        val failRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = renderFailTitle,
            pages = listOf(samplePageEntity("p_draw_err", 0) to PageContent()),
            twoPageSpread = false
        )
        assertTrue(failRes.isFailure)
        assertEquals("Primary draw error must not be overwritten by finishPage/close", drawError, failRes.exceptionOrNull())
        assertTrue("finishPage must be attempted in finally", finishAttempted1)
        assertTrue("close must be attempted in finally", closeAttempted1)
        assertFalse(renderFailOut.exists())
        assertTrue(exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(renderFailTitle) } ?: true)

        // Case 2: CancellationException during drawing with close() throwing IllegalStateException("Current page not finished!")
        val cancelTitle = "绘制取消透传_${System.nanoTime()}"
        val cancelOut = File(exportDir, "${cancelTitle}_single.pdf")
        var finishAttempted2 = false
        var closeAttempted2 = false
        val drawCancel = CancellationException("cancel-during-draw")
        ExportEngine.pdfSessionFactory = {
            object : ExportEngine.PdfDocumentSession {
                override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle =
                    object : ExportEngine.PdfPageHandle {
                        override val canvas: Canvas
                            get() = throw drawCancel
                    }

                override fun finishPage(page: ExportEngine.PdfPageHandle) {
                    finishAttempted2 = true
                    throw IllegalStateException("finishPage secondary error")
                }

                override fun writeTo(out: FileOutputStream) = Unit

                override fun close() {
                    closeAttempted2 = true
                    throw IllegalStateException("Current page not finished!")
                }
            }
        }

        var caughtCancel: Throwable? = null
        try {
            ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = cancelTitle,
                pages = listOf(samplePageEntity("p_draw_cancel", 0) to PageContent()),
                twoPageSpread = false
            )
        } catch (t: Throwable) {
            caughtCancel = t
        }
        assertTrue("CancellationException must be rethrown verbatim", caughtCancel is CancellationException)
        assertEquals("cancel-during-draw", caughtCancel?.message)
        assertTrue("finishPage must be attempted in finally", finishAttempted2)
        assertTrue("close must be attempted in finally", closeAttempted2)
        assertFalse(cancelOut.exists())
        assertTrue(exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(cancelTitle) } ?: true)
    }

    @Test
    fun exportJournalPdf_normalPathCloseException_isNotSuppressed() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports")
        val title = "正常关闭异常暴露_${System.nanoTime()}"
        val outFile = File(exportDir, "${title}_single.pdf")
        val closeError = IllegalStateException("pdf close failed on normal path")
        ExportEngine.pdfSessionFactory = {
            object : ExportEngine.PdfDocumentSession {
                private val delegate = StrictPdfDocumentSession()
                override fun startPage(width: Int, height: Int, pageNumber: Int) =
                    delegate.startPage(width, height, pageNumber)

                override fun finishPage(page: ExportEngine.PdfPageHandle) = delegate.finishPage(page)

                override fun writeTo(out: FileOutputStream) = delegate.writeTo(out)

                override fun close() {
                    delegate.close()
                    throw closeError
                }
            }
        }

        val res = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = title,
            pages = listOf(samplePageEntity("p_close_err", 0) to PageContent()),
            twoPageSpread = false
        )

        assertTrue("Normal-path close() failure must still be surfaced", res.isFailure)
        assertEquals(closeError, res.exceptionOrNull())
        assertFalse("Output file must be cleaned up if close() fails", outFile.exists())
    }

    @Test
    fun exportSinglePageImage_cancelledBeforeWrite_preservesExistingTargetAndCleansTempFile() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = "single_cancel_preserve_${System.nanoTime()}"
        val outFile = File(exportDir, "$fileName.png")
        val existingBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 42)
        outFile.writeBytes(existingBytes)

        var renderedBitmap: Bitmap? = null
        var compressCalled = false
        val expectedCancel = CancellationException("cancel-before-single-page-write")
        lateinit var exportJob: kotlinx.coroutines.Deferred<Result<ExportEngine.ExportFileResult>>

        ExportEngine.singlePageBitmapRenderer = { ctx, content, template, grain, transparent, width, height ->
            val rendered = defaultSinglePageBitmapRenderer(ctx, content, template, grain, transparent, width, height)
            renderedBitmap = rendered.bitmap
            exportJob.cancel(expectedCancel)
            rendered
        }
        ExportEngine.singlePageBitmapCompressor = { bitmap, format, quality, out ->
            compressCalled = true
            defaultSinglePageBitmapCompressor(bitmap, format, quality, out)
        }

        exportJob = async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            ExportEngine.exportSinglePageImageWithReport(
                context = context,
                fileName = fileName,
                content = PageContent(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                asPng = true,
                transparentBackground = false
            )
        }
        exportJob.start()

        var thrown: Throwable? = null
        try {
            exportJob.await()
        } catch (t: Throwable) {
            thrown = t
        }

        assertTrue("CancellationException must be rethrown", thrown is CancellationException)
        assertEquals("cancel-before-single-page-write", thrown?.message)
        assertFalse("Compressor must not run after pre-write cancellation", compressCalled)
        assertTrue("Rendered bitmap must be recycled on cancellation", renderedBitmap?.isRecycled == true)
        assertTrue("Existing target file must remain intact after cancellation", outFile.exists())
        assertArrayEquals("Existing target file bytes must be untouched", existingBytes, outFile.readBytes())
        val leftoverTemps = exportDir.listFiles()?.filter { it.name.startsWith(".tmp_") && it.name.contains(fileName) }.orEmpty()
        assertTrue("No temp files may remain after cancellation: $leftoverTemps", leftoverTemps.isEmpty())
    }

    @Test
    fun exportSinglePageImage_writeFailure_preservesExistingTargetAndCleansTempFile() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = "single_write_fail_${System.nanoTime()}"
        val outFile = File(exportDir, "$fileName.png")
        val existingBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        outFile.writeBytes(existingBytes)

        // Case 1: Compressor throws IOException after writing partial bytes into tempFile
        val writeFailure = IOException("simulated disk full")
        ExportEngine.singlePageBitmapCompressor = { _, _, _, out ->
            out.write(byteArrayOf(9, 9, 9))
            throw writeFailure
        }

        val ioFailRes = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = fileName,
            content = PageContent(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = true,
            transparentBackground = false
        )
        assertTrue("Export must fail when compression throws", ioFailRes.isFailure)
        assertEquals(writeFailure, ioFailRes.exceptionOrNull())
        assertTrue("Existing target file must remain intact on IOException", outFile.exists())
        assertArrayEquals("Existing target file bytes must remain intact", existingBytes, outFile.readBytes())
        assertTrue(
            "No temp files may remain after IOException",
            exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(fileName) } ?: true
        )

        // Case 2: Compressor returns false
        ExportEngine.singlePageBitmapCompressor = { _, _, _, out ->
            out.write(byteArrayOf(7, 7))
            false
        }
        val falseFailRes = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = fileName,
            content = PageContent(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = true,
            transparentBackground = false
        )
        assertTrue("Export must fail when compress returns false", falseFailRes.isFailure)
        assertTrue("Existing target file must remain intact when compress returns false", outFile.exists())
        assertArrayEquals("Existing target file bytes must remain intact", existingBytes, outFile.readBytes())
        assertTrue(
            "No temp files may remain when compress returns false",
            exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(fileName) } ?: true
        )
    }

    @Test
    fun exportSinglePageImage_overwriteExistingTarget_replacesAtomicallyWithoutLeftoverTempFiles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = "single_overwrite_ok_${System.nanoTime()}"
        val outFile = File(exportDir, "$fileName.png")
        val legacyBytes = "legacy-outdated-content".toByteArray()
        outFile.writeBytes(legacyBytes)

        val result = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = fileName,
            content = PageContent(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = true,
            transparentBackground = false
        )

        assertTrue("Overwrite export must succeed: ${result.exceptionOrNull()}", result.isSuccess)
        val exportedFile = result.getOrThrow().file
        assertEquals(outFile.absolutePath, exportedFile.absolutePath)
        assertTrue(exportedFile.exists())
        val newBytes = exportedFile.readBytes()
        assertFalse("Target file must be replaced with new image bytes", newBytes.contentEquals(legacyBytes))
        // PNG magic header: 89 50 4E 47
        assertTrue("Replaced file should be a valid PNG", newBytes.size > 8 && newBytes[0] == 0x89.toByte() && newBytes[1] == 0x50.toByte())
        val leftoverTemps = exportDir.listFiles()?.filter {
            (it.name.startsWith(".tmp_") || it.name.startsWith(".bak_")) && it.name.contains(fileName)
        }.orEmpty()
        assertTrue("No temp or backup files may remain after atomic replace: $leftoverTemps", leftoverTemps.isEmpty())
    }
}
