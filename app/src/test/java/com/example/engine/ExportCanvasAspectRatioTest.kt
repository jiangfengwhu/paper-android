package com.example.engine

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasAspectRatioSpec
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.ui.InkPaperViewModel
import com.example.ui.canvas.DrawingSurfaceView
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportCanvasAspectRatioTest {

    private data class CapturedPdfPage(
        val pageNumber: Int,
        val width: Int,
        val height: Int,
        val bitmap: Bitmap
    )

    private val defaultPdfSessionFactory = ExportEngine.pdfSessionFactory
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        ExportEngine.pdfSessionFactory = defaultPdfSessionFactory
        Dispatchers.resetMain()
    }

    private fun samplePageEntity(
        id: String,
        index: Int,
        template: PaperTemplate = PaperTemplate.PURE_WHITE,
        grainEnabled: Boolean = false
    ): PageEntity = PageEntity(
        id = id,
        journalId = "j_aspect_ratio",
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = template.name,
        paperGrainEnabled = grainEnabled,
        contentJson = "{}",
        updatedAt = 1000L + index
    )

    private fun createCircleStroke(
        id: String,
        centerX: Float,
        centerY: Float,
        radiusNormX: Float,
        canvasAspectRatio: Float,
        colorArgb: Long = 0xFF1A237EL,
        baseSize: Float = 8f
    ): CanvasStroke {
        // On a canvas with aspectRatio = W / H, a true circle of pixel radius R has:
        // rxNorm = R / W, ryNorm = R / H = rxNorm * (W / H) = rxNorm * canvasAspectRatio
        val radiusNormY = radiusNormX * canvasAspectRatio
        val steps = 72
        val points = (0..steps).map { idx ->
            val angle = (2.0 * PI * idx / steps)
            StrokePoint(
                x = centerX + (radiusNormX * cos(angle)).toFloat(),
                y = centerY + (radiusNormY * sin(angle)).toFloat(),
                pressure = 0.7f
            )
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = colorArgb,
            baseSize = baseSize,
            opacity = 1f,
            points = points
        )
    }

    private fun writeSolidPng(color: Int, width: Int = 200, height: Int = 200): File {
        val file = File.createTempFile("aspect_photo_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun findNonBackgroundBounds(
        bitmap: Bitmap,
        predicate: (Int) -> Boolean,
        minX: Int = 0,
        maxX: Int = bitmap.width - 1,
        minY: Int = 0,
        maxY: Int = bitmap.height - 1
    ): IntArray? {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (y in minY..maxY) {
            for (x in minX..maxX) {
                if (predicate(bitmap.getPixel(x, y))) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        return if (left <= right && top <= bottom) intArrayOf(left, top, right, bottom) else null
    }

    @Test
    fun legacyPageContentJson_deserializesWithoutCanvasAspectRatioAndFallsBackToThreeByFour() {
        val moshi = Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
        val adapter = moshi.adapter(PageContent::class.java)

        val legacyWithoutField = """{"strokes":[],"photos":[],"notes":[],"pageBackgroundArgb":4294637034}"""
        val parsedMissing = adapter.fromJson(legacyWithoutField)
        assertNotNull(parsedMissing)
        assertNull(parsedMissing!!.canvasAspectRatio)
        assertEquals(0xFFFAF5EAL, parsedMissing.pageBackgroundArgb)
        assertEquals(
            CanvasAspectRatioSpec.DEFAULT_ASPECT_RATIO,
            CanvasAspectRatioSpec.resolveOrDefault(parsedMissing.canvasAspectRatio),
            0.0001f
        )
        assertEquals(1536 to 2048, ExportEngine.computeSinglePageExportSize(parsedMissing.canvasAspectRatio))
        assertEquals(900 to 1200, ExportEngine.computePdfPageSize(parsedMissing.canvasAspectRatio))

        val legacyWithExplicitNull = """{"strokes":[],"photos":[],"notes":[],"canvasAspectRatio":null}"""
        val parsedNull = adapter.fromJson(legacyWithExplicitNull)
        assertNotNull(parsedNull)
        assertNull(parsedNull!!.canvasAspectRatio)
        assertEquals(1536 to 2048, ExportEngine.computeSinglePageExportSize(parsedNull.canvasAspectRatio))

        // Round-trip serialization preserves valid aspect ratio
        val recorded = PageContent(canvasAspectRatio = 9f / 20f)
        val roundTripped = adapter.fromJson(adapter.toJson(recorded))
        assertNotNull(roundTripped)
        assertEquals(0.45f, roundTripped!!.canvasAspectRatio!!, 0.0001f)
    }

    @Test
    fun aspectRatioValidationAndExportDimensionClamping_handleInvalidExtremeAndPixelCapCases() {
        // Invalid values fall back to 0.75f
        val invalidRatios = listOf(
            null,
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
            0f,
            -0.75f,
            0.349f,
            2.801f,
            10f
        )
        for (invalid in invalidRatios) {
            assertFalse("Expected invalid for $invalid", CanvasAspectRatioSpec.isValid(invalid))
            assertNull("Expected null sanitize for $invalid", CanvasAspectRatioSpec.sanitizeOrNull(invalid))
            assertEquals(
                CanvasAspectRatioSpec.DEFAULT_ASPECT_RATIO,
                CanvasAspectRatioSpec.resolveOrDefault(invalid),
                0.0001f
            )
            assertEquals(1536 to 2048, ExportEngine.computeSinglePageExportSize(invalid))
        }

        // Valid boundaries and common device aspect ratios
        assertTrue(CanvasAspectRatioSpec.isValid(CanvasAspectRatioSpec.MIN_ASPECT_RATIO))
        assertTrue(CanvasAspectRatioSpec.isValid(CanvasAspectRatioSpec.MAX_ASPECT_RATIO))
        assertEquals(0.45f, CanvasAspectRatioSpec.computeFromSize(900, 2000)!!, 0.0001f)
        assertEquals(1.6f, CanvasAspectRatioSpec.computeFromSize(1600, 1000)!!, 0.0001f)
        assertNull(CanvasAspectRatioSpec.computeFromSize(0, 1000))
        assertNull(CanvasAspectRatioSpec.computeFromSize(1000, 0))
        assertNull(CanvasAspectRatioSpec.computeFromSize(100, 1000)) // 0.1 < 0.35

        // 9:20 portrait and 16:10 landscape single-page sizes
        val (w920, h920) = ExportEngine.computeSinglePageExportSize(9f / 20f)
        assertEquals(922, w920)
        assertEquals(2048, h920)
        assertTrue(abs(w920.toFloat() / h920.toFloat() - 0.45f) / 0.45f < 0.01f)

        val (w1610, h1610) = ExportEngine.computeSinglePageExportSize(16f / 10f)
        assertEquals(2048, w1610)
        assertEquals(1280, h1610)
        assertTrue(abs(w1610.toFloat() / h1610.toFloat() - 1.6f) / 1.6f < 0.01f)

        // Square 1:1 hits total pixel budget (3_600_000 < 2048 * 2048 = 4_194_304) and scales uniformly
        val (wSquare, hSquare) = ExportEngine.computeSinglePageExportSize(1.0f)
        assertEquals(wSquare, hSquare)
        assertTrue(wSquare.toLong() * hSquare.toLong() <= ExportEngine.EXPORT_MAX_TOTAL_PIXELS)
        assertTrue(wSquare <= ExportEngine.EXPORT_MAX_DIMENSION)

        // Extreme valid ratios stay within dimension and pixel caps
        val (wMin, hMin) = ExportEngine.computeSinglePageExportSize(CanvasAspectRatioSpec.MIN_ASPECT_RATIO)
        assertEquals(2048, hMin)
        assertTrue(wMin <= ExportEngine.EXPORT_MAX_DIMENSION)
        assertTrue(wMin.toLong() * hMin.toLong() <= ExportEngine.EXPORT_MAX_TOTAL_PIXELS)

        val (wMax, hMax) = ExportEngine.computeSinglePageExportSize(CanvasAspectRatioSpec.MAX_ASPECT_RATIO)
        assertEquals(2048, wMax)
        assertTrue(hMax <= ExportEngine.EXPORT_MAX_DIMENSION)
        assertTrue(wMax.toLong() * hMax.toLong() <= ExportEngine.EXPORT_MAX_TOTAL_PIXELS)

        // Custom tight pixel cap truncates proportionally
        val (wCapped, hCapped) = ExportEngine.computeExportDimensions(
            aspectRatio = 1.6f,
            longEdge = 4096,
            maxDimension = 2048,
            maxTotalPixels = 500_000L
        )
        assertTrue(wCapped <= 2048 && hCapped <= 2048)
        assertTrue(wCapped.toLong() * hCapped.toLong() <= 500_000L + 2_000L) // rounding margin
        assertTrue(abs(wCapped.toFloat() / hCapped.toFloat() - 1.6f) / 1.6f < 0.01f)
    }

    @Test
    fun singlePagePngAndJpgExport_preservesAspectRatioCircleRoundnessPhotoAlignmentAndTransparency() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoFile = writeSolidPng(Color.rgb(220, 90, 40), width = 200, height = 200)

        // 1. 9:20 portrait phone: transparent PNG with a true circle around a square photo at center
        val portraitRatio = 9f / 20f
        val portraitPhoto = CollagePhotoItem(
            id = "ph_portrait",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.30f, // square photo: radius in X = 0.15, radius in Y = 0.15 * 0.45 = 0.0675
            aspectRatio = 1.0f
        )
        val portraitCircle = createCircleStroke(
            id = "st_circle_920",
            centerX = 0.5f,
            centerY = 0.5f,
            radiusNormX = 0.28f,
            canvasAspectRatio = portraitRatio,
            colorArgb = 0xFF0D47A1L,
            baseSize = 10f
        )
        val portraitContent = PageContent(
            strokes = listOf(portraitCircle),
            photos = listOf(portraitPhoto),
            canvasAspectRatio = portraitRatio
        )

        val pngRes = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = "aspect_920_transparent",
            content = portraitContent,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = true,
            transparentBackground = true
        )
        assertTrue("9:20 PNG export failed: ${pngRes.exceptionOrNull()}", pngRes.isSuccess)
        val pngBitmap = BitmapFactory.decodeFile(pngRes.getOrThrow().file.absolutePath)
        assertNotNull(pngBitmap)
        try {
            assertEquals(922, pngBitmap.width)
            assertEquals(2048, pngBitmap.height)
            // Corners and edges must stay completely transparent with no residual border
            assertEquals(0, Color.alpha(pngBitmap.getPixel(0, 0)))
            assertEquals(0, Color.alpha(pngBitmap.getPixel(pngBitmap.width - 1, 0)))
            assertEquals(0, Color.alpha(pngBitmap.getPixel(0, pngBitmap.height - 1)))
            assertEquals(0, Color.alpha(pngBitmap.getPixel(pngBitmap.width - 1, pngBitmap.height - 1)))

            // Circle bounding box must remain circular (width ~= height)
            val circleBounds = findNonBackgroundBounds(pngBitmap, predicate = { px ->
                Color.alpha(px) > 150 && Color.blue(px) > 120 && Color.red(px) < 80
            })
            assertNotNull("Expected blue circle stroke pixels", circleBounds)
            val circleW = circleBounds!![2] - circleBounds[0]
            val circleH = circleBounds[3] - circleBounds[1]
            val roundnessDiff = abs(circleW - circleH).toFloat() / maxOf(circleW, circleH).toFloat()
            assertTrue("Expected circular stroke in 9:20 PNG (w=$circleW, h=$circleH)", roundnessDiff < 0.05f)

            // Photo center must align with circle center
            val photoBounds = findNonBackgroundBounds(pngBitmap, predicate = { px ->
                Color.alpha(px) > 200 && Color.red(px) > 180 && Color.green(px) in 60..130 && Color.blue(px) < 80
            })
            assertNotNull("Expected orange collage photo pixels", photoBounds)
            val photoCenterX = (photoBounds!![0] + photoBounds[2]) * 0.5f
            val photoCenterY = (photoBounds[1] + photoBounds[3]) * 0.5f
            val circleCenterX = (circleBounds[0] + circleBounds[2]) * 0.5f
            val circleCenterY = (circleBounds[1] + circleBounds[3]) * 0.5f
            assertTrue("Photo & circle X centers must align", abs(photoCenterX - circleCenterX) < 6f)
            assertTrue("Photo & circle Y centers must align", abs(photoCenterY - circleCenterY) < 6f)
        } finally {
            pngBitmap.recycle()
        }

        // 2. 16:10 landscape tablet: JPG export
        val landscapeRatio = 16f / 10f
        val landscapeCircle = createCircleStroke(
            id = "st_circle_1610",
            centerX = 0.5f,
            centerY = 0.5f,
            radiusNormX = 0.16f,
            canvasAspectRatio = landscapeRatio,
            colorArgb = 0xFF1B5E20L,
            baseSize = 10f
        )
        val landscapeContent = PageContent(
            strokes = listOf(landscapeCircle),
            canvasAspectRatio = landscapeRatio
        )
        val jpgRes = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = "aspect_1610_landscape",
            content = landscapeContent,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = false,
            transparentBackground = false
        )
        assertTrue("16:10 JPG export failed: ${jpgRes.exceptionOrNull()}", jpgRes.isSuccess)
        val jpgBitmap = BitmapFactory.decodeFile(jpgRes.getOrThrow().file.absolutePath)
        assertNotNull(jpgBitmap)
        try {
            assertEquals(2048, jpgBitmap.width)
            assertEquals(1280, jpgBitmap.height)
            val circleBounds = findNonBackgroundBounds(jpgBitmap, predicate = { px ->
                Color.green(px) > 70 && Color.red(px) < 80 && Color.blue(px) < 80
            })
            assertNotNull("Expected green circle stroke pixels in 16:10 JPG", circleBounds)
            val circleW = circleBounds!![2] - circleBounds[0]
            val circleH = circleBounds[3] - circleBounds[1]
            val roundnessDiff = abs(circleW - circleH).toFloat() / maxOf(circleW, circleH).toFloat()
            assertTrue("Expected circular stroke in 16:10 JPG (w=$circleW, h=$circleH)", roundnessDiff < 0.05f)
        } finally {
            jpgBitmap.recycle()
        }
    }

    @Test
    fun singleAndTwoPageSpreadPdfExport_usesPerPageAspectRatioAndCenterFitWithoutStretching() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val capturedPages = mutableListOf<CapturedPdfPage>()

        ExportEngine.pdfSessionFactory = {
            object : ExportEngine.PdfDocumentSession {
                private val bitmaps = mutableListOf<Triple<Int, Pair<Int, Int>, Bitmap>>()
                override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle {
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmaps += Triple(pageNumber, width to height, bmp)
                    return object : ExportEngine.PdfPageHandle {
                        override val canvas: Canvas = Canvas(bmp)
                    }
                }

                override fun finishPage(page: ExportEngine.PdfPageHandle) {
                    bitmaps.lastOrNull()?.let { (num, dims, bmp) ->
                        capturedPages += CapturedPdfPage(
                            pageNumber = num,
                            width = dims.first,
                            height = dims.second,
                            bitmap = bmp.copy(Bitmap.Config.ARGB_8888, false)
                        )
                    }
                }

                override fun writeTo(out: FileOutputStream) {
                    out.write("%PDF-1.4\n".toByteArray())
                }

                override fun close() {
                    bitmaps.forEach { (_, _, bmp) -> if (!bmp.isRecycled) bmp.recycle() }
                    bitmaps.clear()
                }
            }
        }

        val portraitTint = 0xFFFCE6D4L
        val landscapeTint = 0xFFDDE8ECL
        val portraitPage = samplePageEntity("p_920", 0) to PageContent(
            strokes = listOf(
                createCircleStroke("c_920", 0.5f, 0.5f, 0.25f, 9f / 20f, colorArgb = 0xFF0D47A1L, baseSize = 10f)
            ),
            pageBackgroundArgb = portraitTint,
            canvasAspectRatio = 9f / 20f
        )
        val landscapePage = samplePageEntity("p_1610", 1) to PageContent(
            strokes = listOf(
                createCircleStroke("c_1610", 0.5f, 0.5f, 0.16f, 16f / 10f, colorArgb = 0xFF1B5E20L, baseSize = 10f)
            ),
            pageBackgroundArgb = landscapeTint,
            canvasAspectRatio = 16f / 10f
        )
        val legacyPage = samplePageEntity("p_legacy", 2) to PageContent(
            canvasAspectRatio = null
        )

        try {
            // 1. Single-page PDF: each page adopts its own aspect-matched PDF dimensions
            val singleRes = ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = "多画幅单页PDF",
                pages = listOf(portraitPage, landscapePage, legacyPage),
                twoPageSpread = false
            )
            assertTrue("Single-page PDF export failed: ${singleRes.exceptionOrNull()}", singleRes.isSuccess)
            assertEquals(3, capturedPages.size)
            assertEquals(540 to 1200, capturedPages[0].width to capturedPages[0].height)
            assertEquals(1200 to 750, capturedPages[1].width to capturedPages[1].height)
            assertEquals(900 to 1200, capturedPages[2].width to capturedPages[2].height)

            capturedPages.forEach { it.bitmap.recycle() }
            capturedPages.clear()

            // 2. Two-page spread PDF: unified 1800x1200 sheet, center-fit left (9:20) and right (16:10) with matching paper backdrop
            val spreadRes = ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = "多画幅双页PDF",
                pages = listOf(portraitPage, landscapePage),
                twoPageSpread = true
            )
            assertTrue("Spread PDF export failed: ${spreadRes.exceptionOrNull()}", spreadRes.isSuccess)
            assertEquals(1, capturedPages.size)
            val sheet = capturedPages[0]
            assertEquals(1800, sheet.width)
            assertEquals(1200, sheet.height)

            // Verify center-fit geometry math directly
            val leftFit = ExportEngine.computeCenterFitRect(540f, 1200f, 0f, 0f, 900f, 1200f)
            assertEquals(180f, leftFit.left, 0.01f)
            assertEquals(0f, leftFit.top, 0.01f)
            assertEquals(720f, leftFit.right, 0.01f)
            assertEquals(1200f, leftFit.bottom, 0.01f)

            val rightFit = ExportEngine.computeCenterFitRect(1200f, 750f, 900f, 0f, 900f, 1200f)
            assertEquals(900f, rightFit.left, 0.01f)
            assertEquals(318.75f, rightFit.top, 0.01f)
            assertEquals(1800f, rightFit.right, 0.01f)
            assertEquals(881.25f, rightFit.bottom, 0.01f)

            // Left margin (x=40, y=600) must match left page's paper color backdrop
            assertEquals(portraitTint.toInt(), sheet.bitmap.getPixel(40, 600))
            // Right top margin (x=1350, y=100) must match right page's paper color backdrop
            assertEquals(landscapeTint.toInt(), sheet.bitmap.getPixel(1350, 100))

            // Both circles inside the spread sheet must remain circular (zero non-uniform stretching)
            val leftCircleBounds = findNonBackgroundBounds(
                bitmap = sheet.bitmap,
                predicate = { px -> Color.blue(px) > 120 && Color.red(px) < 80 },
                minX = 0,
                maxX = 870,
                minY = 0,
                maxY = 1199
            )
            assertNotNull("Expected blue circle in left spread slot", leftCircleBounds)
            val leftCircleW = leftCircleBounds!![2] - leftCircleBounds[0]
            val leftCircleH = leftCircleBounds[3] - leftCircleBounds[1]
            assertTrue(
                "Left spread circle must not stretch (w=$leftCircleW, h=$leftCircleH)",
                abs(leftCircleW - leftCircleH).toFloat() / maxOf(leftCircleW, leftCircleH).toFloat() < 0.06f
            )

            val rightCircleBounds = findNonBackgroundBounds(
                bitmap = sheet.bitmap,
                predicate = { px -> Color.green(px) > 70 && Color.red(px) < 80 && Color.blue(px) < 80 },
                minX = 930,
                maxX = 1799,
                minY = 0,
                maxY = 1199
            )
            assertNotNull("Expected green circle in right spread slot", rightCircleBounds)
            val rightCircleW = rightCircleBounds!![2] - rightCircleBounds[0]
            val rightCircleH = rightCircleBounds[3] - rightCircleBounds[1]
            assertTrue(
                "Right spread circle must not stretch (w=$rightCircleW, h=$rightCircleH)",
                abs(rightCircleW - rightCircleH).toFloat() / maxOf(rightCircleW, rightCircleH).toFloat() < 0.06f
            )
        } finally {
            capturedPages.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
    }

    @Test
    fun drawingSurfaceViewAndViewModel_captureAspectRatioOnEditsAndProtectExistingRecordedRatio() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        // 1. DrawingSurfaceView reports valid aspect ratios on layout
        val surfaceView = DrawingSurfaceView(app)
        val reportedRatios = mutableListOf<Float>()
        surfaceView.onCanvasAspectRatioChanged = { ratio -> reportedRatios += ratio }
        surfaceView.layout(0, 0, 900, 2000)
        surfaceView.layout(0, 0, 1600, 1000)
        assertEquals(2, reportedRatios.size)
        assertEquals(0.45f, reportedRatios[0], 0.0001f)
        assertEquals(1.6f, reportedRatios[1], 0.0001f)

        // 2. ViewModel mutation resolution rules
        val vm = InkPaperViewModel(app, autoSeed = false)
        val stroke = createCircleStroke("s1", 0.5f, 0.5f, 0.2f, 0.45f)
        val note = CanvasTextNote(
            id = "n1",
            text = "标注便签",
            x = 0.2f,
            y = 0.2f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
        )

        // Passive orientation / layout update alone never mutates live page content
        vm.updateActiveCanvasAspectRatio(0.45f)
        assertNull(vm.livePageContent.value.canvasAspectRatio)

        // Fresh empty page receiving first stroke records active canvas aspect ratio (9:20)
        val emptyPage = PageContent()
        val withFirstStroke = emptyPage.copy(strokes = listOf(stroke))
        assertEquals(
            0.45f,
            vm.resolveCanvasAspectRatioForMutation(previous = emptyPage, mutated = withFirstStroke)!!,
            0.0001f
        )

        // Populated page that ALREADY has a valid recorded ratio (0.45f) must NOT be overwritten
        // when screen rotates to 16:10 (1.6f) and user edits a note or adds another stroke
        vm.updateActiveCanvasAspectRatio(1.6f)
        val existingRecordedPage = PageContent(
            strokes = listOf(stroke),
            canvasAspectRatio = 0.45f
        )
        val afterNoteEdit = existingRecordedPage.copy(notes = listOf(note))
        assertEquals(
            0.45f,
            vm.resolveCanvasAspectRatioForMutation(previous = existingRecordedPage, mutated = afterNoteEdit)!!,
            0.0001f
        )

        // Legacy populated page WITHOUT a recorded ratio (null) backfills current canvas ratio on edit
        val legacyPopulatedPage = PageContent(
            strokes = listOf(stroke),
            canvasAspectRatio = null
        )
        val afterLegacyEdit = legacyPopulatedPage.copy(notes = listOf(note))
        assertEquals(
            1.6f,
            vm.resolveCanvasAspectRatioForMutation(previous = legacyPopulatedPage, mutated = afterLegacyEdit)!!,
            0.0001f
        )

        // Invalid active ratio updates are ignored
        vm.updateActiveCanvasAspectRatio(Float.NaN)
        vm.updateActiveCanvasAspectRatio(-1f)
        vm.updateActiveCanvasAspectRatio(10f)
        assertEquals(
            1.6f,
            vm.resolveCanvasAspectRatioForMutation(previous = emptyPage, mutated = withFirstStroke)!!,
            0.0001f
        )
    }
}
