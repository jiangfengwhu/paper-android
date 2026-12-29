package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.CanvasZoomMath
import com.example.ui.canvas.DrawingSurfaceView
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpticalMultiplyAndBoundedExportTest {

    private class FakePdfDocumentSession(
        private val markerTag: String = "NEW_EXPORT",
        private val failOnClose: Throwable? = null
    ) : ExportEngine.PdfDocumentSession {
        var finishedPages = 0
        var closed = false
        private val backingBitmaps = mutableListOf<Bitmap>()

        override fun startPage(width: Int, height: Int, pageNumber: Int): ExportEngine.PdfPageHandle {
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
            out.write("%PDF-1.4\n%%$markerTag pages=$finishedPages\n".toByteArray())
        }

        override fun close() {
            closed = true
            backingBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            backingBitmaps.clear()
            failOnClose?.let { throw it }
        }
    }

    private val defaultPdfSessionFactory = ExportEngine.pdfSessionFactory
    private val defaultPdfPageRenderer = ExportEngine.pdfPageRenderer

    @Before
    fun setUp() {
        ExportEngine.pdfSessionFactory = { FakePdfDocumentSession() }
        ExportEngine.pdfPageRenderer = defaultPdfPageRenderer
    }

    @After
    fun tearDown() {
        ExportEngine.pdfSessionFactory = defaultPdfSessionFactory
        ExportEngine.pdfPageRenderer = defaultPdfPageRenderer
    }

    private fun luminance(argb: Int): Double =
        0.2126 * Color.red(argb) + 0.7152 * Color.green(argb) + 0.0722 * Color.blue(argb)

    private fun maxChannelDiff(a: Int, b: Int): Int = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b))
    )

    private fun horizontalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        yNorm: Float = 0.5f,
        xStart: Float = 0.15f,
        xEnd: Float = 0.85f,
        baseSize: Float = tool.defaultSize,
        pressure: Float = 0.88f,
        isSoftEraser: Boolean = false
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = tool.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = 1f,
        isSoftEraser = isSoftEraser,
        points = List(14) { i ->
            val t = i / 13f
            StrokePoint(
                x = xStart + (xEnd - xStart) * t,
                y = yNorm,
                pressure = pressure,
                timestamp = 1000L + i * 16L
            )
        }
    )

    private fun verticalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        xNorm: Float = 0.5f,
        yStart: Float = 0.15f,
        yEnd: Float = 0.85f,
        baseSize: Float = tool.defaultSize,
        pressure: Float = 0.88f,
        isSoftEraser: Boolean = false
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = tool.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = 1f,
        isSoftEraser = isSoftEraser,
        points = List(14) { i ->
            val t = i / 13f
            StrokePoint(
                x = xNorm,
                y = yStart + (yEnd - yStart) * t,
                pressure = pressure,
                timestamp = 2000L + i * 16L
            )
        }
    )

    private fun writeSolidPng(color: Int, width: Int = 240, height: Int = 240): File {
        val file = File.createTempFile("opt_mult_photo_", ".png")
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
        journalId = "j_atomic_pdf",
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        paperGrainEnabled = false,
        contentJson = "{}",
        updatedAt = 1000L + index
    )

    @Test
    fun unifiedOpticalMultiplyHelper_classifiesWatercolorAndMarkerConsistentlyAcrossPaperModes() {
        assertTrue(StrokeRenderer.usesOpticalMultiplyComposite(BrushTool.WATERCOLOR))
        assertTrue(StrokeRenderer.usesOpticalMultiplyComposite(BrushTool.MARKER))
        assertTrue(StrokeRenderer.usesOpticalMultiplyComposite(BrushTool.WATERCOLOR.name))
        assertTrue(StrokeRenderer.usesOpticalMultiplyComposite(BrushTool.MARKER.name))

        for (nonMultiply in listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.FILL,
            BrushTool.ERASER,
            BrushTool.SMUDGE,
            BrushTool.ROLLER,
            BrushTool.SPOTLIGHT,
            BrushTool.CUT_LASSO
        )) {
            assertFalse("$nonMultiply should not use optical multiply", StrokeRenderer.usesOpticalMultiplyComposite(nonMultiply))
            assertFalse("$nonMultiply name should not use optical multiply", StrokeRenderer.usesOpticalMultiplyComposite(nonMultiply.name))
        }

        val lightPaper = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        val darkPaper = 0xFF1E2430.toInt()
        val penStroke = horizontalStroke("s_pen", BrushTool.FOUNTAIN_PEN, 0xFF111111L)
        val markerStroke = horizontalStroke("s_marker", BrushTool.MARKER, 0xFFFFEB3BL)
        val wcStroke = horizontalStroke("s_wc", BrushTool.WATERCOLOR, 0xFF1A7AE8L)

        assertFalse(StrokeRenderer.shouldUseOpticalMultiplySegments(listOf(penStroke), lightPaper))
        assertTrue(StrokeRenderer.shouldUseOpticalMultiplySegments(listOf(penStroke, markerStroke), lightPaper))
        assertTrue(StrokeRenderer.shouldUseOpticalMultiplySegments(listOf(wcStroke), lightPaper))
        assertFalse(StrokeRenderer.shouldUseOpticalMultiplySegments(listOf(markerStroke), darkPaper))
        assertFalse(StrokeRenderer.shouldUseOpticalMultiplySegments(listOf(markerStroke), lightPaper, transparentBackground = true))
        assertFalse(
            StrokeRenderer.shouldUseOpticalMultiplySegments(
                strokes = listOf(penStroke, markerStroke),
                paperBaseColorArgb = lightPaper,
                hiddenStrokeIds = setOf("s_marker")
            )
        )
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.OPTICAL_MULTIPLY,
            StrokeRenderer.resolveMarkerBlendMode(lightPaper, sdkInt = Build.VERSION_CODES.Q)
        )
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.API24_DARKEN_FALLBACK,
            StrokeRenderer.resolveMarkerBlendMode(lightPaper, sdkInt = Build.VERSION_CODES.O)
        )
    }

    @Test
    fun markerOverBlackPenOnLightPaper_wetDryLoupeEyedropperExportParity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 360
        val h = 360
        val lightPaper = 0xFFFBF8F0L
        val markerYellow = 0xFFFFEB3BL
        val blackPen = verticalStroke("pen_black", BrushTool.FOUNTAIN_PEN, 0xFF101010L, xNorm = 0.5f, baseSize = 26f)

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        var committedMarker: CanvasStroke? = null
        surface.onStrokeCompleted = { s -> committedMarker = s }
        surface.updateState(
            strokes = listOf(blackPen),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = lightPaper,
            tool = BrushTool.MARKER,
            colorArgb = markerYellow,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        val wetFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val dryFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val loupeFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            // Draw horizontal yellow marker across the black pen line
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, w * 0.2f, h * 0.5f, 0)
            surface.onTouchEvent(down)
            down.recycle()
            for (i in 1..12) {
                val x = w * (0.2f + 0.6f * (i / 12f))
                val move = MotionEvent.obtain(t0, t0 + i * 16L, MotionEvent.ACTION_MOVE, x, h * 0.5f, 0)
                surface.onTouchEvent(move)
                move.recycle()
            }
            surface.draw(Canvas(wetFrame))

            val up = MotionEvent.obtain(t0, t0 + 220L, MotionEvent.ACTION_UP, w * 0.8f, h * 0.5f, 0)
            surface.onTouchEvent(up)
            up.recycle()

            val markerStroke = committedMarker
            assertNotNull("Expected marker stroke to commit on ACTION_UP", markerStroke)

            val allStrokes = listOf(blackPen, markerStroke!!)
            surface.updateState(
                strokes = allStrokes,
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = lightPaper,
                tool = BrushTool.MARKER,
                colorArgb = markerYellow,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )
            surface.draw(Canvas(dryFrame))
            assertTrue(
                "Light paper with Marker must build dryInkBlendSegments (got ${surface.getDryInkBlendSegmentCountForTest()})",
                surface.getDryInkBlendSegmentCountForTest() >= 2
            )

            val eyedropperAtIntersection = surface.sampleCompositedColorAt(w * 0.5f, h * 0.5f)
            val exportBmp = ExportEngine.renderPageToBitmap(
                context = context,
                content = PageContent(strokes = allStrokes, pageBackgroundArgb = lightPaper),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                transparentBackground = false,
                width = w,
                height = h
            )

            // HD Loupe centered on intersection
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.5f, magnification = 2.5f)
            )
            surface.draw(Canvas(loupeFrame))

            val sx = w / 2
            val sy = h / 2
            val wetPx = wetFrame.getPixel(sx, sy)
            val dryPx = dryFrame.getPixel(sx, sy)
            val exportPx = exportBmp.getPixel(sx, sy)
            val loupePx = loupeFrame.getPixel(sx, sy)

            // Optical multiply over black pen must keep intersection deep dark (not milky washed-out gray/yellow)
            assertTrue("Wet marker over black pen must remain dark (luma=${luminance(wetPx)})", luminance(wetPx) < 40.0)
            assertTrue("Dry marker over black pen must remain dark without lift-up wash-out (luma=${luminance(dryPx)})", luminance(dryPx) < 40.0)
            assertTrue("Exported marker over black pen must remain dark (luma=${luminance(exportPx)})", luminance(exportPx) < 40.0)
            assertTrue("HD Loupe marker over black pen must remain dark (luma=${luminance(loupePx)})", luminance(loupePx) < 40.0)
            assertTrue("Eyedropper over marker+black pen must stay dark (luma=${luminance(eyedropperAtIntersection)})", luminance(eyedropperAtIntersection) < 40.0)

            assertTrue(
                "Wet vs Dry marker intersection must match without lift-up jump (diff=${maxChannelDiff(wetPx, dryPx)})",
                maxChannelDiff(wetPx, dryPx) <= 12
            )
            assertTrue(
                "Dry vs ExportEngine marker intersection must match closely (diff=${maxChannelDiff(dryPx, exportPx)})",
                maxChannelDiff(dryPx, exportPx) <= 3
            )
            assertTrue(
                "Dry vs Eyedropper marker intersection must match closely (diff=${maxChannelDiff(dryPx, eyedropperAtIntersection)})",
                maxChannelDiff(dryPx, eyedropperAtIntersection) <= 3
            )

            // Also verify yellow marker tint on plain paper away from black pen
            val markerOnlyDry = dryFrame.getPixel((w * 0.30f).toInt(), sy)
            val markerOnlyExport = exportBmp.getPixel((w * 0.30f).toInt(), sy)
            assertTrue(
                "Marker on light paper should strongly tint blue channel down (B=${Color.blue(markerOnlyDry)})",
                Color.blue(markerOnlyDry) < Color.red(markerOnlyDry) - 40
            )
            assertTrue(
                "Marker-only Dry vs Export must match (diff=${maxChannelDiff(markerOnlyDry, markerOnlyExport)})",
                maxChannelDiff(markerOnlyDry, markerOnlyExport) <= 3
            )

            exportBmp.recycle()
        } finally {
            val detach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detach.isAccessible = true
            detach.invoke(surface)
            wetFrame.recycle()
            dryFrame.recycle()
            loupeFrame.recycle()
        }
    }

    @Test
    fun markerDarkPaperTransparentExportAndEraser_preserveCompatibility() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 280
        val h = 240
        val darkPaper = 0xFF1E2430L
        val lightPaper = 0xFFE8D5A8L
        val yellowMarker = horizontalStroke("m_y", BrushTool.MARKER, 0xFFFFEB3BL, yNorm = 0.5f, baseSize = 44f)
        val hardEraser = verticalStroke("er_h", BrushTool.ERASER, 0xFFFFFFFFL, xNorm = 0.5f, baseSize = 40f, isSoftEraser = false)

        // 1. Dark paper keeps luminous SRC_OVER
        val darkBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(yellowMarker), pageBackgroundArgb = darkPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        val darkBgLum = luminance(darkBmp.getPixel(8, 8))
        val darkMarkerLum = luminance(darkBmp.getPixel(w / 2, h / 2))
        assertTrue(
            "Yellow marker on dark paper ($darkMarkerLum) must remain clearly brighter than dark background ($darkBgLum)",
            darkMarkerLum > darkBgLum + 40.0
        )
        darkBmp.recycle()

        // 2. Light paper + eraser cleanly restores exact paper color
        val erasedBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(yellowMarker, hardEraser), pageBackgroundArgb = lightPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        assertEquals("Hard eraser over marker must restore exact paper color", lightPaper.toInt(), erasedBmp.getPixel(w / 2, h / 2))
        erasedBmp.recycle()

        // 3. Transparent PNG export preserves alpha and clean erasure
        val transparentBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(yellowMarker, hardEraser), pageBackgroundArgb = lightPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = w,
            height = h
        )
        assertEquals(0, Color.alpha(transparentBmp.getPixel(8, 8)))
        assertEquals(0, Color.alpha(transparentBmp.getPixel(w / 2, h / 2)))
        assertTrue(Color.alpha(transparentBmp.getPixel((w * 0.25f).toInt(), h / 2)) > 40)
        transparentBmp.recycle()
    }

    @Test
    fun boundedSegmentedExport_30AlternatingStrokesWithPhotoAndTrailingEraser_capsPeakBitmapsAndRestoresPhoto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 360
        val h = 360
        val photoColor = Color.rgb(42, 138, 196)
        val photoFile = writeSolidPng(photoColor, width = 240, height = 240)
        val photoItem = CollagePhotoItem(
            id = "photo_center",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.72f,
            aspectRatio = 1.0f
        )

        val strokes = mutableListOf<CanvasStroke>()
        // 30 alternating optical-multiply (Watercolor / Marker) and regular (Fountain Pen / Pencil) strokes
        for (i in 0 until 30) {
            val tool = when (i % 4) {
                0 -> BrushTool.WATERCOLOR
                1 -> BrushTool.FOUNTAIN_PEN
                2 -> BrushTool.MARKER
                else -> BrushTool.PENCIL
            }
            val color = when (i % 4) {
                0 -> 0xFF2E7D32L
                1 -> 0xFF1A1A1AL
                2 -> 0xFFFFD54FL
                else -> 0xFF455A64L
            }
            strokes += horizontalStroke(
                id = "alt_$i",
                tool = tool,
                colorArgb = color,
                yNorm = 0.35f + (i % 5) * 0.07f,
                xStart = 0.20f,
                xEnd = 0.80f,
                baseSize = if (tool == BrushTool.WATERCOLOR || tool == BrushTool.MARKER) 36f else 12f
            )
        }
        // Trailing hard eraser across center of photo + strokes, plus soft eraser slightly to the right
        strokes += verticalStroke(
            id = "er_hard_tail",
            tool = BrushTool.ERASER,
            colorArgb = 0xFFFFFFFFL,
            xNorm = 0.50f,
            yStart = 0.25f,
            yEnd = 0.75f,
            baseSize = 48f,
            isSoftEraser = false
        )
        strokes += verticalStroke(
            id = "er_soft_tail",
            tool = BrushTool.ERASER,
            colorArgb = 0xFFFFFFFFL,
            xNorm = 0.65f,
            yStart = 0.25f,
            yEnd = 0.75f,
            baseSize = 44f,
            isSoftEraser = true
        )

        val content = PageContent(
            strokes = strokes,
            photos = listOf(photoItem),
            pageBackgroundArgb = 0xFFF7F2E8L
        )
        val rendered = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            // Bounded memory guarantee: constant <= 2 bitmaps (reusable segment + clean backdrop), never scaling with 30 alternations
            assertTrue(
                "Peak full-res bitmaps inside renderSegmentedInkToCanvas must stay bounded <= 2 (got ${ExportEngine.lastSegmentedInkPeakBitmapCountForTest})",
                ExportEngine.lastSegmentedInkPeakBitmapCountForTest in 1..2
            )
            assertTrue(
                "Total allocated full-res bitmaps must stay bounded <= 2 (got ${ExportEngine.lastSegmentedInkAllocatedBitmapCountForTest})",
                ExportEngine.lastSegmentedInkAllocatedBitmapCountForTest in 1..2
            )

            // Hard-erased center over photo must accurately restore underlying collage photo color
            val erasedOverPhotoPx = rendered.getPixel(w / 2, h / 2)
            assertTrue(
                "Hard-erased center must restore collage photo color (expected=$photoColor, actual=$erasedOverPhotoPx, diff=${maxChannelDiff(photoColor, erasedOverPhotoPx)})",
                maxChannelDiff(photoColor, erasedOverPhotoPx) <= 4
            )

            // Unerased area on left over photo must differ clearly from raw photo color due to ink layering
            val inkedOverPhotoPx = rendered.getPixel((w * 0.30f).toInt(), (h * 0.49f).toInt())
            assertTrue(
                "Unerased inked area over photo must show ink pigment (diff=${maxChannelDiff(photoColor, inkedOverPhotoPx)})",
                maxChannelDiff(photoColor, inkedOverPhotoPx) > 25
            )
        } finally {
            rendered.recycle()
        }
    }

    @Test
    fun boundedSegmentedExport_withSmudgeWatercolorAndEraser_preservesSmudgeAndCapsPeakBitmaps() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 300
        val h = 240
        val paperColor = 0xFFF2E6C9L
        val wc = horizontalStroke("wc_s", BrushTool.WATERCOLOR, 0xFF1A5FB4L, yNorm = 0.40f, baseSize = 56f)
        val pen = horizontalStroke("pen_s", BrushTool.FOUNTAIN_PEN, 0xFFC01C28L, yNorm = 0.45f, baseSize = 14f)
        val smudge = verticalStroke("smudge_s", BrushTool.SMUDGE, 0xFF000000L, xNorm = 0.35f, yStart = 0.35f, yEnd = 0.72f, baseSize = 36f)
        val eraser = verticalStroke("eraser_s", BrushTool.ERASER, 0xFFFFFFFFL, xNorm = 0.70f, yStart = 0.25f, yEnd = 0.75f, baseSize = 40f)

        val rendered = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(wc, pen, smudge, eraser), pageBackgroundArgb = paperColor),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            assertTrue(
                "Peak bitmaps with smudge + eraser must stay bounded <= 3 (got ${ExportEngine.lastSegmentedInkPeakBitmapCountForTest})",
                ExportEngine.lastSegmentedInkPeakBitmapCountForTest in 1..3
            )
            assertTrue(
                "Total allocated bitmaps with smudge + eraser must stay bounded <= 3 (got ${ExportEngine.lastSegmentedInkAllocatedBitmapCountForTest})",
                ExportEngine.lastSegmentedInkAllocatedBitmapCountForTest in 1..3
            )
            // Hard-erased region restores exact paper color
            assertEquals(paperColor.toInt(), rendered.getPixel((w * 0.70f).toInt(), (h * 0.42f).toInt()))
            // Untouched paper below the strokes remains pure paper color
            val untouchedBelowPx = rendered.getPixel((w * 0.15f).toInt(), (h * 0.54f).toInt())
            assertEquals("Untouched area below strokes should remain pure paper color", paperColor.toInt(), untouchedBelowPx)
            // Smudge pushed pigment downward below original strokes
            val smudgedPx = rendered.getPixel((w * 0.35f).toInt(), (h * 0.54f).toInt())
            assertTrue(
                "Smudge should carry pigment into adjacent paper area (diff=${maxChannelDiff(paperColor.toInt(), smudgedPx)})",
                maxChannelDiff(paperColor.toInt(), smudgedPx) > 15
            )
        } finally {
            rendered.recycle()
        }
    }

    @Test
    fun markerAndWatercolorMixedExport_pngAndPdfPreserveDarkUnderlyingLinework() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val lightPaper = 0xFFFBF8F0L
        val blackPen = verticalStroke("mix_pen", BrushTool.FOUNTAIN_PEN, 0xFF101010L, xNorm = 0.5f, baseSize = 24f)
        val marker = horizontalStroke("mix_marker", BrushTool.MARKER, 0xFFFFEB3BL, yNorm = 0.45f, baseSize = 44f)
        val watercolor = horizontalStroke("mix_wc", BrushTool.WATERCOLOR, 0xFF42A5F5L, yNorm = 0.58f, baseSize = 56f)
        val content = PageContent(
            strokes = listOf(blackPen, marker, watercolor),
            pageBackgroundArgb = lightPaper
        )

        val rendered = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            val markerOverBlack = rendered.getPixel(w / 2, (h * 0.45f).toInt())
            val wcOverBlack = rendered.getPixel(w / 2, (h * 0.58f).toInt())
            assertTrue("Marker over black pen must keep dark linework (luma=${luminance(markerOverBlack)})", luminance(markerOverBlack) < 40.0)
            assertTrue("Watercolor over black pen must keep dark linework (luma=${luminance(wcOverBlack)})", luminance(wcOverBlack) < 40.0)
        } finally {
            rendered.recycle()
        }

        val pngRes = ExportEngine.exportSinglePageImageWithReport(
            context = context,
            fileName = "marker_wc_mixed_test",
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            asPng = true,
            transparentBackground = false
        )
        assertTrue("PNG export should succeed: ${pngRes.exceptionOrNull()}", pngRes.isSuccess)
        assertTrue(pngRes.getOrThrow().file.exists())

        val pdfRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = "马克笔水彩混排导出",
            pages = listOf(samplePageEntity("p_mix", 0) to content),
            twoPageSpread = false
        )
        assertTrue("PDF export should succeed: ${pdfRes.exceptionOrNull()}", pdfRes.isSuccess)
        assertTrue(pdfRes.getOrThrow().file.exists())
    }

    @Test
    fun exportJournalPdf_cancelOrFailureWithExistingTargetPdf_preservesOldFileAndAtomicReplaceSucceeds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val title = "原子替换旧文件保护_${System.nanoTime()}"
        val targetPdf = File(exportDir, "${title}_single.pdf")
        val originalBytes = "%PDF-1.4\n%%ORIGINAL_VALID_PDF_CONTENT_V1\n".toByteArray()
        targetPdf.writeBytes(originalBytes)

        val pages = (0 until 3).map { idx -> samplePageEntity("p_atom_$idx", idx) to PageContent() }

        // Case 1: Cancel mid-way during repeat export -> old PDF must remain intact, temp cleaned up
        val page1Done = CountDownLatch(1)
        val allowContinue = CountDownLatch(1)
        val cancelJob = async(Dispatchers.Default, start = CoroutineStart.DEFAULT) {
            ExportEngine.exportJournalPdfWithReport(
                context = context,
                journalTitle = title,
                pages = pages,
                twoPageSpread = false,
                onProgress = { completed, _ ->
                    if (completed == 1) {
                        page1Done.countDown()
                        allowContinue.await(3, TimeUnit.SECONDS)
                    }
                }
            )
        }
        assertTrue(page1Done.await(5, TimeUnit.SECONDS))
        cancelJob.cancel(CancellationException("user-cancel-repeat"))
        allowContinue.countDown()
        cancelJob.cancelAndJoin()

        assertTrue("Existing PDF must survive cancellation", targetPdf.exists())
        assertArrayEquals("Existing PDF content must be completely untouched after cancel", originalBytes, targetPdf.readBytes())
        assertTrue(
            "All temp files must be cleaned after cancel",
            exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(title) } ?: true
        )

        // Case 2: Exception during page rendering -> old PDF must remain intact, temp cleaned up
        ExportEngine.pdfPageRenderer = { _, _, _, _, _, _ ->
            throw IllegalStateException("simulated page render crash")
        }
        val renderFailRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = title,
            pages = pages,
            twoPageSpread = false
        )
        assertTrue(renderFailRes.isFailure)
        assertTrue("Existing PDF must survive render failure", targetPdf.exists())
        assertArrayEquals("Existing PDF content must be untouched after render failure", originalBytes, targetPdf.readBytes())
        assertTrue(
            "All temp files must be cleaned after render failure",
            exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(title) } ?: true
        )

        // Case 3: Exception during pdf.close() -> old PDF must STILL remain intact
        ExportEngine.pdfPageRenderer = defaultPdfPageRenderer
        ExportEngine.pdfSessionFactory = {
            FakePdfDocumentSession(markerTag = "SHOULD_NOT_REPLACE", failOnClose = IllegalStateException("close failure"))
        }
        val closeFailRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = title,
            pages = pages,
            twoPageSpread = false
        )
        assertTrue(closeFailRes.isFailure)
        assertTrue("Existing PDF must survive pdf.close() failure", targetPdf.exists())
        assertArrayEquals("Existing PDF content must be untouched after close() failure", originalBytes, targetPdf.readBytes())
        assertTrue(
            "All temp files must be cleaned after close() failure",
            exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(title) } ?: true
        )

        // Case 4: Successful repeat export -> atomically replaces old PDF with new content, no temp leftovers
        ExportEngine.pdfSessionFactory = { FakePdfDocumentSession(markerTag = "UPDATED_V2") }
        val okRes = ExportEngine.exportJournalPdfWithReport(
            context = context,
            journalTitle = title,
            pages = pages,
            twoPageSpread = false
        )
        assertTrue("Repeat PDF export should succeed: ${okRes.exceptionOrNull()}", okRes.isSuccess)
        assertEquals(targetPdf.absolutePath, okRes.getOrThrow().file.absolutePath)
        val updatedText = targetPdf.readText()
        assertTrue("Target PDF must contain newly exported content (got: $updatedText)", updatedText.contains("UPDATED_V2"))
        assertTrue(
            "No temp files may remain after atomic replace",
            exportDir.listFiles()?.none { it.name.startsWith(".tmp_") && it.name.contains(title) } ?: true
        )
    }
}
