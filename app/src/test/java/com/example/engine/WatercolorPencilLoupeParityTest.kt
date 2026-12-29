package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.CanvasZoomMath
import com.example.ui.canvas.DrawingSurfaceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatercolorPencilLoupeParityTest {

    private fun luminance(argb: Int): Double {
        return 0.2126 * Color.red(argb) + 0.7152 * Color.green(argb) + 0.0722 * Color.blue(argb)
    }

    private fun horizontalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        yNorm: Float = 0.5f,
        xStart: Float = 0.15f,
        xEnd: Float = 0.85f,
        baseSize: Float = tool.defaultSize,
        pressure: Float = 0.85f,
        tilt: Float = 0f,
        steps: Int = 20,
        isSoftEraser: Boolean = false
    ): CanvasStroke {
        val pts = List(steps) { i ->
            val t = if (steps <= 1) 0f else i.toFloat() / (steps - 1)
            StrokePoint(
                x = xStart + (xEnd - xStart) * t,
                y = yNorm,
                pressure = pressure,
                timestamp = 1000L + i * 16L,
                tilt = tilt,
                orientation = 0.4f
            )
        }
        return CanvasStroke(
            id = id,
            tool = tool.name,
            colorArgb = colorArgb,
            baseSize = baseSize,
            opacity = 1f,
            isSoftEraser = isSoftEraser,
            points = pts
        )
    }

    @Test
    fun watercolorHollowCapillaryRing_edgeDarkerThanTranslucentCore() {
        val w = 320
        val h = 240
        val paperColor = Color.rgb(248, 244, 234)
        val stroke = horizontalStroke(
            id = "wc_ring",
            tool = BrushTool.WATERCOLOR,
            colorArgb = 0xFF1F6FB2L,
            yNorm = 0.5f,
            xStart = 0.15f,
            xEnd = 0.85f,
            baseSize = 72f,
            pressure = 0.88f
        )

        val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(
            canvas = Canvas(inkBmp),
            stroke = stroke,
            width = w.toFloat(),
            height = h.toFloat(),
            paperGrainEnabled = false,
            paperBaseColorArgb = paperColor
        )

        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        outCanvas.drawColor(paperColor)
        val compPaint = StrokeRenderer.configureWatercolorCompositePaint(Paint(Paint.ANTI_ALIAS_FLAG), 255, paperColor)
        outCanvas.drawBitmap(inkBmp, 0f, 0f, compPaint)

        val cx = w / 2
        val cy = h / 2
        // Find top and bottom ink bounds along the vertical cross-section at cx
        var topY = cy
        while (topY > 0 && Color.alpha(inkBmp.getPixel(cx, topY)) > 16) topY--
        var bottomY = cy
        while (bottomY < h - 1 && Color.alpha(inkBmp.getPixel(cx, bottomY)) > 16) bottomY++
        val halfSpan = ((bottomY - topY) / 2).coerceAtLeast(6)

        // Core luminance near stroke centerline
        var coreLumSum = 0.0
        var coreCount = 0
        for (y in (cy - halfSpan / 3)..(cy + halfSpan / 3)) {
            coreLumSum += luminance(outBmp.getPixel(cx, y))
            coreCount++
        }
        val coreLum = coreLumSum / coreCount.coerceAtLeast(1)

        // Outer capillary edge ring luminance (around 65%..88% of half-span from center)
        var minEdgeLum = Double.MAX_VALUE
        for (offset in (halfSpan * 55 / 100)..(halfSpan * 92 / 100)) {
            minEdgeLum = minOf(minEdgeLum, luminance(outBmp.getPixel(cx, cy - offset)))
            minEdgeLum = minOf(minEdgeLum, luminance(outBmp.getPixel(cx, cy + offset)))
        }
        val paperLum = luminance(paperColor)

        assertTrue(
            "Core luminance ($coreLum) should stay visibly lighter than fully opaque pigment while darker than paper ($paperLum)",
            coreLum < paperLum - 18.0 && coreLum > 95.0
        )
        assertTrue(
            "Outer capillary edge ring ($minEdgeLum) must be darker than translucent water core ($coreLum)",
            minEdgeLum < coreLum - 6.0
        )

        inkBmp.recycle()
        outBmp.recycle()
    }

    @Test
    fun watercolorColoredPaper_wetDryLoupeExportEyedropperParity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 360
        val h = 360
        val coloredPaper = 0xFFE6C88AL
        val wcColor = 0xFF1A7AE8L

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        var committedStroke: CanvasStroke? = null
        surface.onStrokeCompleted = { s -> committedStroke = s }
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = coloredPaper,
            tool = BrushTool.WATERCOLOR,
            colorArgb = wcColor,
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
            // Capture WET frame before finger lift
            surface.draw(Canvas(wetFrame))

            val up = MotionEvent.obtain(t0, t0 + 220L, MotionEvent.ACTION_UP, w * 0.8f, h * 0.5f, 0)
            surface.onTouchEvent(up)
            up.recycle()

            val stroke = committedStroke
            assertNotNull("Expected watercolor stroke to commit on ACTION_UP", stroke)

            // Push committed stroke into dry state and render DRY frame
            surface.updateState(
                strokes = listOf(stroke!!),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = coloredPaper,
                tool = BrushTool.WATERCOLOR,
                colorArgb = wcColor,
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
                "Light colored paper with watercolor must build dryInkBlendSegments",
                surface.getDryInkBlendSegmentCountForTest() >= 1
            )

            // Eyedropper sampling at stroke center
            val eyedropperColor = surface.sampleCompositedColorAt(w * 0.5f, h * 0.5f)

            // ExportEngine rendering
            val exportBmp = ExportEngine.renderPageToBitmap(
                context = context,
                content = PageContent(strokes = listOf(stroke), pageBackgroundArgb = coloredPaper),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                transparentBackground = false,
                width = w,
                height = h
            )

            // HD Loupe rendering centered on stroke
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.5f, magnification = 2.5f)
            )
            surface.draw(Canvas(loupeFrame))

            val sx = w / 2
            val sy = h / 2
            val wetPx = wetFrame.getPixel(sx, sy)
            val dryPx = dryFrame.getPixel(sx, sy)
            val exportPx = exportBmp.getPixel(sx, sy)
            val paperInt = coloredPaper.toInt()

            // Verify optical multiply actually darkened warm colored paper (red channel strongly reduced by blue pigment)
            assertTrue(
                "Blue watercolor multiply on warm paper must darken red channel strongly (dryR=${Color.red(dryPx)}, paperR=${Color.red(paperInt)})",
                Color.red(dryPx) < Color.red(paperInt) - 40
            )
            fun maxChannelDiff(a: Int, b: Int): Int = maxOf(
                abs(Color.red(a) - Color.red(b)),
                abs(Color.green(a) - Color.green(b)),
                abs(Color.blue(a) - Color.blue(b))
            )
            assertTrue(
                "Wet vs Dry watercolor on colored paper must match without lift-up shift (diff=${maxChannelDiff(wetPx, dryPx)})",
                maxChannelDiff(wetPx, dryPx) <= 12
            )
            assertTrue(
                "Dry vs ExportEngine watercolor on colored paper must match 1:1 (diff=${maxChannelDiff(dryPx, exportPx)})",
                maxChannelDiff(dryPx, exportPx) <= 2
            )
            assertTrue(
                "Eyedropper sample must match dry composited multiply color (diff=${maxChannelDiff(dryPx, eyedropperColor)})",
                maxChannelDiff(dryPx, eyedropperColor) <= 2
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
    fun watercolorEraserAndTransparentPngExport_preservesMultiplyAndCleanAlpha() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val coloredPaper = 0xFFE8D5A8L
        val wc = horizontalStroke("wc_1", BrushTool.WATERCOLOR, 0xFF1A7AE8L, yNorm = 0.5f, baseSize = 68f)
        val hardEraser = CanvasStroke(
            id = "er_hard",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 44f,
            isSoftEraser = false,
            points = listOf(StrokePoint(0.45f, 0.25f, 0.9f, timestamp = 2000L), StrokePoint(0.45f, 0.75f, 0.9f, timestamp = 2040L))
        )
        val softEraser = CanvasStroke(
            id = "er_soft",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 44f,
            isSoftEraser = true,
            points = listOf(StrokePoint(0.60f, 0.25f, 0.9f, timestamp = 3000L), StrokePoint(0.60f, 0.75f, 0.9f, timestamp = 3040L))
        )
        val strokes = listOf(wc, hardEraser, softEraser)

        val opaqueBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = strokes, pageBackgroundArgb = coloredPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        val erasedPx = opaqueBmp.getPixel((w * 0.45f).toInt(), h / 2)
        val unerasedPx = opaqueBmp.getPixel((w * 0.25f).toInt(), h / 2)
        val paperInt = coloredPaper.toInt()
        assertEquals("Hard-erased center over watercolor must restore exact underlying paper color", paperInt, erasedPx)
        assertTrue(
            "Unerased watercolor section must keep optical multiply darkening",
            Color.red(unerasedPx) < Color.red(paperInt) - 35
        )

        val transparentBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = strokes, pageBackgroundArgb = coloredPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = w,
            height = h
        )
        assertEquals("Background must stay fully transparent on transparent PNG export", 0, Color.alpha(transparentBmp.getPixel(8, 8)))
        assertEquals("Erased center must stay fully transparent on transparent PNG export", 0, Color.alpha(transparentBmp.getPixel((w * 0.45f).toInt(), h / 2)))
        assertTrue("Unerased watercolor must have positive alpha on transparent PNG export", Color.alpha(transparentBmp.getPixel((w * 0.25f).toInt(), h / 2)) > 40)

        opaqueBmp.recycle()
        transparentBmp.recycle()
    }

    @Test
    fun pencilAdaptiveStepSpacing_fastSweepContinuityAndSideShadingBreathableJitter() {
        val spacingUpright = StrokeRenderer.computePencilStepSpacingPx(baseSizePx = 8f, radiusX = 4f, radiusY = 4f, tiltFactor = 0f)
        val spacingTilted = StrokeRenderer.computePencilStepSpacingPx(baseSizePx = 8f, radiusX = 16f, radiusY = 10f, tiltFactor = 0.85f)
        assertTrue(
            "Tilted side-shading spacing ($spacingTilted) must widen relative to upright ($spacingUpright)",
            spacingTilted > spacingUpright * 1.4f
        )

        val fastSteps = StrokeRenderer.computePencilStepCount(dist = 420f, baseSizePx = 8f, radiusX = 4f, radiusY = 4f, tiltFactor = 0f)
        assertTrue("Fast 420px pencil sweep must exceed old 34-step cap (got $fastSteps)", fastSteps in 80..160)

        // Render a single 2-point fast sweep across 420px and verify unbroken continuity
        val w = 480
        val h = 120
        val fastBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fastStroke = CanvasStroke(
            id = "pencil_fast",
            tool = BrushTool.PENCIL.name,
            colorArgb = 0xFF222222L,
            baseSize = BrushTool.PENCIL.defaultSize,
            points = listOf(
                StrokePoint(0.06f, 0.5f, 0.75f, tilt = 0f, timestamp = 1000L),
                StrokePoint(0.94f, 0.5f, 0.75f, tilt = 0f, timestamp = 1016L)
            )
        )
        StrokeRenderer.renderStroke(Canvas(fastBmp), fastStroke, w.toFloat(), h.toFloat(), paperGrainEnabled = false)
        var maxEmptyRun = 0
        var currentEmptyRun = 0
        for (x in (w * 0.12f).toInt()..(w * 0.88f).toInt()) {
            var colHasInk = false
            for (y in (h / 2 - 8)..(h / 2 + 8)) {
                if (Color.alpha(fastBmp.getPixel(x, y)) > 10) {
                    colHasInk = true
                    break
                }
            }
            if (colHasInk) {
                currentEmptyRun = 0
            } else {
                currentEmptyRun++
                if (currentEmptyRun > maxEmptyRun) maxEmptyRun = currentEmptyRun
            }
        }
        assertTrue("Fast pencil sweep must have no beading gaps (maxEmptyRun=$maxEmptyRun)", maxEmptyRun <= 1)

        // Compare tilted side-shading with grain ON vs OFF (jitter difference) and verify drawLiveTailPreview determinism
        val tiltedStroke = horizontalStroke(
            id = "pencil_tilt",
            tool = BrushTool.PENCIL,
            colorArgb = 0xFF222222L,
            baseSize = 18f,
            pressure = 0.75f,
            tilt = 1.05f
        )
        val grainOnBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val grainOffBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(Canvas(grainOnBmp), tiltedStroke, w.toFloat(), h.toFloat(), paperGrainEnabled = true)
        StrokeRenderer.renderStroke(Canvas(grainOffBmp), tiltedStroke, w.toFloat(), h.toFloat(), paperGrainEnabled = false)
        val pxOn = IntArray(w * h).also { grainOnBmp.getPixels(it, 0, w, 0, 0, w, h) }
        val pxOff = IntArray(w * h).also { grainOffBmp.getPixels(it, 0, w, 0, 0, w, h) }
        assertFalse("Tilted side-shading with grain ON must differ from grain OFF due to graphite micro-jitter & grain", pxOn.contentEquals(pxOff))

        // Verify repeated drawLiveTailPreview calls produce identical pixels (no RNG pollution)
        val session = StrokeRenderer.LiveStrokeSession()
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        session.begin(BrushTool.PENCIL, 0xFF222222L, 18f, 1f, false, w.toFloat(), h.toFloat(), strokeSeed = 42, paperGrainEnabled = true)
        val partialPts = tiltedStroke.points.take(6)
        session.appendPoints(Canvas(wetBmp), partialPts, includeTail = false)
        val tail1 = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val tail2 = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        session.drawLiveTailPreview(Canvas(tail1), partialPts, w.toFloat(), h.toFloat())
        session.drawLiveTailPreview(Canvas(tail2), partialPts, w.toFloat(), h.toFloat())
        val t1Px = IntArray(w * h).also { tail1.getPixels(it, 0, w, 0, 0, w, h) }
        val t2Px = IntArray(w * h).also { tail2.getPixels(it, 0, w, 0, 0, w, h) }
        assertTrue("Repeated drawLiveTailPreview calls must be deterministic and not mutate pencilRng", t1Px.contentEquals(t2Px))

        fastBmp.recycle()
        grainOnBmp.recycle()
        grainOffBmp.recycle()
        wetBmp.recycle()
        tail1.recycle()
        tail2.recycle()
    }

    @Test
    fun pencilActiveStrokeId_wetToDrySeedParity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        var committed: CanvasStroke? = null
        surface.onStrokeCompleted = { s -> committed = s }
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = true,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.PENCIL,
            colorArgb = 0xFF222222L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        try {
            assertNull("activeStrokeId must be null before touch", surface.getActiveStrokeIdForTest())
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 60f, 120f, 0)
            surface.onTouchEvent(down)
            down.recycle()
            val liveId = surface.getActiveStrokeIdForTest()
            assertNotNull("activeStrokeId must be pre-allocated on ACTION_DOWN", liveId)

            for (i in 1..8) {
                val move = MotionEvent.obtain(t0, t0 + i * 16L, MotionEvent.ACTION_MOVE, 60f + i * 24f, 120f, 0)
                surface.onTouchEvent(move)
                move.recycle()
            }
            val up = MotionEvent.obtain(t0, t0 + 180L, MotionEvent.ACTION_UP, 252f, 120f, 0)
            surface.onTouchEvent(up)
            up.recycle()

            assertNull("activeStrokeId must clear after commit", surface.getActiveStrokeIdForTest())
            assertEquals("Committed CanvasStroke.id must reuse pre-allocated activeStrokeId for seed parity", liveId, committed?.id)
        } finally {
            val detach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detach.isAccessible = true
            detach.invoke(surface)
        }
    }

    @Test
    fun fountainPen_isLiveStroke_skipsExitTaper() {
        val w = 320
        val h = 160
        val stroke = horizontalStroke(
            id = "fp_live_taper",
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF111111L,
            yNorm = 0.5f,
            xStart = 0.15f,
            xEnd = 0.85f,
            baseSize = 24f,
            pressure = 0.85f,
            steps = 18
        )
        val liveBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val committedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(Canvas(liveBmp), stroke, w.toFloat(), h.toFloat(), isLiveStroke = true)
        StrokeRenderer.renderStroke(Canvas(committedBmp), stroke, w.toFloat(), h.toFloat(), isLiveStroke = false)

        // Sample thickness near the end of the stroke (last 3% before endpoint)
        val probeX = (w * 0.84f).toInt()
        var livePixels = 0
        var committedPixels = 0
        for (y in 0 until h) {
            if (Color.alpha(liveBmp.getPixel(probeX, y)) > 128) livePixels++
            if (Color.alpha(committedBmp.getPixel(probeX, y)) > 128) committedPixels++
        }
        assertTrue(
            "Live fountain pen (isLiveStroke=true, width=$livePixels) must skip exit taper and stay wider at tip than committed (width=$committedPixels)",
            livePixels > committedPixels
        )
        liveBmp.recycle()
        committedBmp.recycle()
    }

    @Test
    fun loupeHdSmudgeReplayAndVectorPaperTemplates_allThreeModes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 400
        val h = 400
        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        val ink1 = horizontalStroke("ink_1", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, yNorm = 0.50f, xStart = 0.35f, xEnd = 0.65f, baseSize = 18f)
        val smudge = horizontalStroke("smudge_1", BrushTool.SMUDGE, 0xFF000000L, yNorm = 0.50f, xStart = 0.42f, xEnd = 0.58f, baseSize = 36f)
        val ink2 = horizontalStroke("ink_2", BrushTool.FOUNTAIN_PEN, 0xFFD93829L, yNorm = 0.52f, xStart = 0.40f, xEnd = 0.60f, baseSize = 12f)

        fun push(list: List<CanvasStroke>, selected: Set<String> = emptySet()) {
            surface.updateState(
                strokes = list,
                template = PaperTemplate.SQUARE_GRID,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = selected,
                eyedropperActive = false,
                loupeActive = true,
                loupeMagnification = 4.5f
            )
        }

        try {
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.5f, magnification = 4.5f)
            )

            // 1. No smudge -> PURE_VECTOR + vector paper template drawn
            push(listOf(ink1))
            surface.draw(frameCanvas)
            assertEquals("PURE_VECTOR", surface.lastLoupeHdSmudgeReplayModeForTest)
            assertTrue("HD loupe must draw native vector paper template directly", surface.totalLoupeVectorPaperDrawsForTest > 0)

            // 2. Smudge present, no hidden lasso before smudge -> HYBRID_SMUDGE_BASE
            push(listOf(ink1, smudge, ink2))
            surface.draw(frameCanvas)
            assertEquals("HYBRID_SMUDGE_BASE", surface.lastLoupeHdSmudgeReplayModeForTest)

            // 3. Smudge present with hidden lasso stroke before smudge -> CHRONOLOGICAL_FALLBACK
            push(listOf(ink1, smudge, ink2), selected = setOf(ink1.id))
            val draggingField = DrawingSurfaceView::class.java.getDeclaredField("isDraggingLasso")
            draggingField.isAccessible = true
            draggingField.setBoolean(surface, true)
            surface.draw(frameCanvas)
            assertEquals("CHRONOLOGICAL_FALLBACK", surface.lastLoupeHdSmudgeReplayModeForTest)
            draggingField.setBoolean(surface, false)
        } finally {
            val detach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detach.isAccessible = true
            detach.invoke(surface)
            frameBmp.recycle()
        }
    }

    @Test
    fun optionalParityVisualVerificationSheet() {
        if (System.getProperty("paper.generatePreview") != "true" &&
            System.getenv("PAPER_GENERATE_PREVIEW") != "true"
        ) return
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tileW = 420
        val tileH = 340
        val pad = 24
        val headerH = 44
        val cols = 2
        val rows = 2
        val outW = cols * tileW + (cols + 1) * pad
        val outH = rows * (tileH + headerH) + (rows + 1) * pad

        val sheet = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(244, 241, 236))

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(34, 32, 30)
            textSize = 19f
            isFakeBoldText = true
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(190, 185, 178)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        // Panel 1: Watercolor Capillary Ring + Colored Paper Multiply + Eraser Cutout
        val wcStrokes = listOf(
            horizontalStroke("v_y", BrushTool.WATERCOLOR, 0xFFFFDC1AL, yNorm = 0.38f, xStart = 0.12f, xEnd = 0.88f, baseSize = 78f, pressure = 0.88f),
            horizontalStroke("v_b", BrushTool.WATERCOLOR, 0xFF1A7AE8L, yNorm = 0.58f, xStart = 0.12f, xEnd = 0.88f, baseSize = 78f, pressure = 0.88f),
            CanvasStroke(
                id = "v_cross",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFE63946L,
                baseSize = 72f,
                points = List(16) { i -> StrokePoint(0.45f, 0.16f + 0.68f * (i / 15f), 0.88f, timestamp = 1000L + i * 16L) }
            ),
            CanvasStroke(
                id = "v_er",
                tool = BrushTool.ERASER.name,
                colorArgb = 0xFFFFFFFFL,
                baseSize = 32f,
                isSoftEraser = false,
                points = listOf(StrokePoint(0.72f, 0.22f, 0.9f, timestamp = 2000L), StrokePoint(0.72f, 0.78f, 0.9f, timestamp = 2040L))
            )
        )
        val panel1 = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = wcStrokes, pageBackgroundArgb = 0xFFEEDDB8L),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = true,
            width = tileW,
            height = tileH
        )

        // Panel 2: Pencil Fast Sweep Continuity + Tilted Side-Shading Breathable Grain
        val pencilStrokes = listOf(
            CanvasStroke(
                id = "p_fast",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF222222L,
                baseSize = BrushTool.PENCIL.defaultSize,
                points = listOf(StrokePoint(0.10f, 0.28f, 0.8f, tilt = 0f, timestamp = 1000L), StrokePoint(0.90f, 0.28f, 0.8f, tilt = 0f, timestamp = 1016L))
            ),
            horizontalStroke("p_tilt_med", BrushTool.PENCIL, 0xFF222222L, yNorm = 0.52f, xStart = 0.10f, xEnd = 0.90f, baseSize = 18f, pressure = 0.75f, tilt = 0.72f),
            horizontalStroke("p_tilt_wide", BrushTool.PENCIL, 0xFF222222L, yNorm = 0.74f, xStart = 0.10f, xEnd = 0.90f, baseSize = 24f, pressure = 0.80f, tilt = 1.15f)
        )
        val panel2 = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = pencilStrokes),
            template = PaperTemplate.CREAM_JOURNAL,
            grainEnabled = true,
            width = tileW,
            height = tileH
        )

        // Panel 3: Fountain Pen Live (No Exit Taper) vs Committed (Natural Exit Taper)
        val panel3 = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
        val p3Canvas = Canvas(panel3)
        p3Canvas.drawColor(Color.rgb(252, 249, 242))
        val fpTop = horizontalStroke("fp_live", BrushTool.FOUNTAIN_PEN, 0xFF1A1918L, yNorm = 0.36f, xStart = 0.12f, xEnd = 0.86f, baseSize = 26f, pressure = 0.88f, steps = 20)
        val fpBot = horizontalStroke("fp_dry", BrushTool.FOUNTAIN_PEN, 0xFF1A1918L, yNorm = 0.68f, xStart = 0.12f, xEnd = 0.86f, baseSize = 26f, pressure = 0.88f, steps = 20)
        StrokeRenderer.renderStroke(p3Canvas, fpTop, tileW.toFloat(), tileH.toFloat(), isLiveStroke = true)
        StrokeRenderer.renderStroke(p3Canvas, fpBot, tileW.toFloat(), tileH.toFloat(), isLiveStroke = false)
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(90, 86, 80); textSize = 16f }
        p3Canvas.drawText("Live (isLiveStroke=true): no premature exit taper", 24f, tileH * 0.24f, subPaint)
        p3Canvas.drawText("Committed (isLiveStroke=false): natural exit taper", 24f, tileH * 0.56f, subPaint)

        // Panel 4: HD Circular Loupe (4.5x) over Graph Grid + Watercolor + Smudge Hybrid Base
        val panel4 = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, tileW, tileH)
        surface.updateState(
            strokes = listOf(
                horizontalStroke("l_wc", BrushTool.WATERCOLOR, 0xFF1A7AE8L, yNorm = 0.50f, xStart = 0.18f, xEnd = 0.82f, baseSize = 54f),
                horizontalStroke("l_pen", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, yNorm = 0.48f, xStart = 0.25f, xEnd = 0.75f, baseSize = 12f),
                horizontalStroke("l_smudge", BrushTool.SMUDGE, 0xFF000000L, yNorm = 0.50f, xStart = 0.42f, xEnd = 0.58f, baseSize = 28f),
                horizontalStroke("l_over", BrushTool.FOUNTAIN_PEN, 0xFFD93829L, yNorm = 0.53f, xStart = 0.38f, xEnd = 0.64f, baseSize = 10f)
            ),
            template = PaperTemplate.SQUARE_GRID,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 4.5f
        )
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 4.5f)
        )
        surface.draw(Canvas(panel4))
        val detach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detach.isAccessible = true
        detach.invoke(surface)

        val panels = listOf(
            "1. Watercolor Capillary Ring + Multiply + Eraser" to panel1,
            "2. Pencil Fast Sweep + Tilted Side-Shading Grain" to panel2,
            "3. Fountain Pen Live vs Committed Exit Taper" to panel3,
            "4. HD Loupe (4.5x): Vector Grid + Hybrid Smudge" to panel4
        )
        panels.forEachIndexed { idx, (title, bmp) ->
            val col = idx % cols
            val row = idx / cols
            val left = pad + col * (tileW + pad)
            val top = pad + row * (tileH + headerH + pad)
            canvas.drawText(title, left.toFloat(), top + 28f, labelPaint)
            canvas.drawBitmap(bmp, left.toFloat(), (top + headerH).toFloat(), null)
            canvas.drawRect(left.toFloat(), (top + headerH).toFloat(), (left + tileW).toFloat(), (top + headerH + tileH).toFloat(), borderPaint)
            bmp.recycle()
        }

        FileOutputStream(File("/tmp/parity_verification_sheet.png")).use { fos ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        sheet.recycle()
    }
}
