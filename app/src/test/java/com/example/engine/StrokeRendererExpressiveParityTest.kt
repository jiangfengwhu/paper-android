package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrokeRendererExpressiveParityTest {

    @Test
    fun pencilTiltRotation_alignsWithAndroidMotionEventOrientation() {
        assertEquals(-90f, StrokeRenderer.computePencilTiltRotationDegrees(0f), 1e-3f)
        assertEquals(0f, StrokeRenderer.computePencilTiltRotationDegrees((PI / 2.0).toFloat()), 1e-3f)
        assertEquals(-180f, StrokeRenderer.computePencilTiltRotationDegrees((-PI / 2.0).toFloat()), 1e-3f)
        assertEquals(-45f, StrokeRenderer.computePencilTiltRotationDegrees((PI / 4.0).toFloat()), 1e-3f)

        fun renderTiltedStampBounds(orientationRad: Float): Pair<Int, Int> {
            val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val stroke = CanvasStroke(
                id = "tilt_$orientationRad",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 24f,
                opacity = 1f,
                points = listOf(
                    StrokePoint(
                        x = 0.5f,
                        y = 0.5f,
                        pressure = 0.85f,
                        tilt = 1.1f,
                        orientation = orientationRad,
                        timestamp = 100L
                    )
                )
            )
            StrokeRenderer.renderStroke(canvas, stroke, 256f, 256f)
            var minX = 256
            var maxX = -1
            var minY = 256
            var maxY = -1
            for (y in 0 until 256) {
                for (x in 0 until 256) {
                    if (Color.alpha(bmp.getPixel(x, y)) > 0) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            bmp.recycle()
            return (maxX - minX + 1) to (maxY - minY + 1)
        }

        // Android getOrientation() == 0 rad points along -Y (vertical), so oval major axis must be vertical
        val (wVert, hVert) = renderTiltedStampBounds(0f)
        assertTrue(
            "Expected vertical side-shading oval at 0 rad (height=$hVert > width=$wVert)",
            hVert > wVert
        )

        // Android getOrientation() == +PI/2 rad points along +X (horizontal), so oval major axis must be horizontal
        val (wHoriz, hHoriz) = renderTiltedStampBounds((PI / 2.0).toFloat())
        assertTrue(
            "Expected horizontal side-shading oval at +PI/2 rad (width=$wHoriz > height=$hHoriz)",
            wHoriz > hHoriz
        )
    }

    @Test
    fun pencilTiltAndOrientationSmoothing_usesShortestArcAcrossPiBoundaryAndMatchesLiveSession() {
        val smoothedAcrossPi = StrokeRenderer.smoothAngleShortestArc(3.10f, -3.10f, -3.05f)
        assertTrue(
            "Shortest-arc smoothing across ±PI must remain near ±PI, got $smoothedAcrossPi",
            abs(smoothedAcrossPi) > 3.0f
        )

        val raw = listOf(
            StrokePoint(0.1f, 0.5f, pressure = 0.5f, tilt = 0.4f, orientation = 3.10f, timestamp = 100L),
            StrokePoint(0.3f, 0.5f, pressure = 0.6f, tilt = 0.9f, orientation = -3.10f, timestamp = 110L),
            StrokePoint(0.5f, 0.5f, pressure = 0.7f, tilt = 0.5f, orientation = -3.05f, timestamp = 120L),
            StrokePoint(0.7f, 0.5f, pressure = 0.8f, tilt = 0.7f, orientation = 3.12f, timestamp = 130L)
        )
        val batch = StrokeRenderer.smoothPoints(raw)
        // Interior tilt must be smoothed: 0.4*0.2 + 0.9*0.6 + 0.5*0.2 = 0.72
        assertEquals(0.72f, batch[1].tilt, 1e-4f)
        assertTrue(abs(batch[1].orientation) > 3.0f)

        val wetBmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.PENCIL, 0xFF1F1C19L, BrushTool.PENCIL.defaultSize, 1f, false, 256f, 256f)
        val active = ArrayList<StrokePoint>(raw.size)
        for (pt in raw) {
            active.add(pt)
            session.appendPoints(wetCanvas, active)
        }
        val live = session.getFinalizedSmoothedPoints()
        assertEquals(raw.size - 1, live.size)
        for (i in 0 until raw.size - 1) {
            assertEquals("tilt mismatch at $i", batch[i].tilt, live[i].tilt, 1e-5f)
            assertEquals("orientation mismatch at $i", batch[i].orientation, live[i].orientation, 1e-5f)
        }
        wetBmp.recycle()
    }

    @Test
    fun smudgeNeighborhoodSampling_averagesPremultipliedColorsWithoutBlackBleed() {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val redPigment = Color.argb(240, 220, 40, 30)
        // Fill left half with red pigment, right half stays transparent
        for (y in 0 until 32) {
            for (x in 0 until 16) {
                bmp.setPixel(x, y, redPigment)
            }
        }

        val sampled = StrokeRenderer.sampleNeighborhoodColor(bmp, 15, 16, sampleRadiusPx = 2)
        val sampledAlpha = Color.alpha(sampled)
        assertTrue("Edge neighborhood alpha should be softened ($sampledAlpha)", sampledAlpha in 100..210)
        // Premultiplied averaging must preserve pure red RGB with no dark bleed from transparent pixels
        assertEquals(220, Color.red(sampled))
        assertEquals(40, Color.green(sampled))
        assertEquals(30, Color.blue(sampled))

        // Pixel-array snapshot overload must match Bitmap overload 1:1
        val pixels = IntArray(32 * 32)
        bmp.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        val sampledFromPixels = StrokeRenderer.sampleNeighborhoodColorFromPixels(
            pixels, 32, 32, 0, 0, 15, 16, sampleRadiusPx = 2
        )
        assertEquals(sampled, sampledFromPixels)
        bmp.recycle()
    }

    @Test
    fun smudgeDistanceDecay_fadesExponentiallyAndMatchesLiveAndDrySnapshot() {
        val r = 20f
        val d0 = StrokeRenderer.computeSmudgeDistanceDecay(0f, r)
        val dNear = StrokeRenderer.computeSmudgeDistanceDecay(r, r)
        val dMid = StrokeRenderer.computeSmudgeDistanceDecay(r * 3.5f, r)
        val dFar = StrokeRenderer.computeSmudgeDistanceDecay(r * 12f, r)
        assertEquals(1f, d0, 1e-5f)
        assertTrue(dNear in 0.65f..0.85f)
        assertTrue(dMid in 0.30f..0.42f)
        assertTrue(dFar < 0.05f)

        // Dragging over transparent paper must monotonically decay strength until exhaustion
        var state = StrokeRenderer.SmudgeCarryState(color = Color.argb(240, 200, 60, 40), strength = 1f)
        var prevStrength = state.strength
        repeat(20) {
            state = StrokeRenderer.advanceSmudgeCarryState(
                prevColor = state.color,
                prevStrength = state.strength,
                sampledColor = Color.TRANSPARENT,
                distPx = r * 1.5f,
                radiusPx = r
            )
            assertTrue("Expected carry strength to decay monotonically", state.strength <= prevStrength)
            prevStrength = state.strength
        }
        assertNull("Expected carried color to exhaust after long drag over blank paper", state.color)
        assertEquals(0f, state.strength, 1e-6f)

        // Verify dry-ink snapshot prevents self-sampling drift and matches live wet-ink
        val w = 256
        val h = 256
        val seedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        seedBmp.eraseColor(Color.TRANSPARENT)
        val seedCanvas = Canvas(seedBmp)
        seedCanvas.drawRect(0f, 0f, 96f, h.toFloat(), Paint().apply { color = Color.argb(240, 30, 110, 210) })

        val smudgePts = List(24) { i ->
            StrokePoint(
                x = 0.20f + i * 0.03f,
                y = 0.5f,
                pressure = 0.7f,
                timestamp = 1000L + i * 10L
            )
        }
        val smudgeStroke = CanvasStroke(
            id = "smudge_decay",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 28f,
            points = smudgePts
        )

        // Dry-ink renders onto a copy of seedBmp while passing that same bitmap as sourceInkBitmap
        val dryBmp = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        val dryCanvas = Canvas(dryBmp)
        StrokeRenderer.renderStroke(dryCanvas, smudgeStroke, w.toFloat(), h.toFloat(), dryBmp)

        // Live wet-ink renders onto separate wetBmp while sampling unmodified seedBmp
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.SMUDGE, 0xFF000000L, 28f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>(smudgePts.size)
        for (pt in smudgePts) {
            active.add(pt)
            session.appendPoints(wetCanvas, active, seedBmp, includeTail = (active.size == smudgePts.size))
        }

        // Alpha just past the pigment edge should be stronger than far into the blank region
        val nearEdgeAlpha = Color.alpha(dryBmp.getPixel(115, 128))
        val farBlankAlpha = Color.alpha(dryBmp.getPixel(220, 128))
        assertTrue(
            "Expected smudge to feather pigment past edge ($nearEdgeAlpha) and fade toward far blank paper ($farBlankAlpha)",
            nearEdgeAlpha > farBlankAlpha
        )
        // Live wet-ink pixel at blank region must match dry-ink pixel (unified pre-smudge snapshot)
        assertEquals(
            "Live wet-ink and dry-ink smudge must match at blank region",
            Color.alpha(dryBmp.getPixel(130, 128)),
            Color.alpha(wetBmp.getPixel(130, 128))
        )

        seedBmp.recycle()
        dryBmp.recycle()
        wetBmp.recycle()
    }

    @Test
    fun watercolorCoreColor_removesWhiteTintAndPreservesTranslucencyOnDarkPaper() {
        val blackCore = StrokeRenderer.computeWatercolorCoreColorArgb(Color.BLACK)
        assertEquals(0, Color.red(blackCore))
        assertEquals(0, Color.green(blackCore))
        assertEquals(0, Color.blue(blackCore))
        assertTrue("Watercolor core alpha must be translucent (< 150)", Color.alpha(blackCore) < 150)

        val navy = Color.rgb(20, 40, 80)
        val navyCore = StrokeRenderer.computeWatercolorCoreColorArgb(navy)
        val navyLuma = 0.299f * 20 + 0.587f * 40 + 0.114f * 80
        val coreLuma = 0.299f * Color.red(navyCore) + 0.587f * Color.green(navyCore) + 0.114f * Color.blue(navyCore)
        assertTrue(
            "Core luminance ($coreLuma) must not be inflated with white over base luminance ($navyLuma)",
            coreLuma <= navyLuma + 2f
        )

        // Render deep indigo watercolor over dark charcoal paper -> center must not turn chalky brighter
        val darkPaper = Color.rgb(28, 30, 38)
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(darkPaper)
        val canvas = Canvas(bmp)
        val wcStroke = CanvasStroke(
            id = "wc_dark_paper",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF142850L,
            baseSize = 40f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.7f, timestamp = 100L),
                StrokePoint(0.5f, 0.5f, 0.7f, timestamp = 120L),
                StrokePoint(0.8f, 0.5f, 0.7f, timestamp = 140L)
            )
        )
        StrokeRenderer.renderStroke(canvas, wcStroke, 256f, 256f)
        val centerPx = bmp.getPixel(128, 128)
        // Red channel of base pigment (20) is darker than dark paper (28); without white tinting, red must NOT jump above 28
        assertTrue(
            "Expected no milky white tint on dark paper (center red=${Color.red(centerPx)} <= paper red=28)",
            Color.red(centerPx) <= 30
        )
        bmp.recycle()
    }

    @Test
    fun watercolorAndMarker_liveUnifiedPipelineAndTailPreview_renderCleanlyWithoutLag() {
        val w = 256
        val h = 256
        val pts = List(16) { i ->
            StrokePoint(0.15f + i * 0.045f, 0.5f, pressure = 0.65f, timestamp = 1000L + i * 10L)
        }

        for (tool in listOf(BrushTool.WATERCOLOR, BrushTool.MARKER)) {
            val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val wetCanvas = Canvas(wetBmp)
            val tailBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val tailCanvas = Canvas(tailBmp)
            val session = StrokeRenderer.LiveStrokeSession()
            session.begin(tool, 0xFF1F4E79L, tool.defaultSize, 1f, false, w.toFloat(), h.toFloat())

            // Feed only 2 points (where finalizedSmoothCount == 1) and verify drawLiveTailPreview renders the tail!
            val firstTwo = pts.take(2)
            session.appendPoints(wetCanvas, firstTwo)
            session.drawLiveTailPreview(tailCanvas, firstTwo, w.toFloat(), h.toFloat())
            val tailPixels = IntArray(w * h)
            tailBmp.getPixels(tailPixels, 0, w, 0, 0, w, h)
            assertTrue(
                "Expected non-empty live tail preview for $tool to eliminate 2-point lag",
                tailPixels.any { Color.alpha(it) > 0 }
            )

            // Feed remaining points and finalize
            val active = ArrayList(firstTwo)
            for (i in 2 until pts.size) {
                active.add(pts[i])
                session.appendPoints(wetCanvas, active, includeTail = (i == pts.size - 1))
            }

            // Composite wetBmp onto screen with session.compositeAlpha and compare with dry-ink renderStroke
            val liveScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val liveScreenCanvas = Canvas(liveScreen)
            liveScreenCanvas.drawBitmap(wetBmp, 0f, 0f, Paint().apply { alpha = session.compositeAlpha })

            val dryScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val dryScreenCanvas = Canvas(dryScreen)
            StrokeRenderer.renderStroke(
                dryScreenCanvas,
                CanvasStroke("dry_${tool.name}", tool.name, 0xFF1F4E79L, tool.defaultSize, points = pts),
                w.toFloat(),
                h.toFloat()
            )

            val liveCenterAlpha = Color.alpha(liveScreen.getPixel(128, 128))
            val dryCenterAlpha = Color.alpha(dryScreen.getPixel(128, 128))
            assertTrue("Expected visible live center pixel for $tool", liveCenterAlpha > 20)
            assertTrue("Expected visible dry center pixel for $tool", dryCenterAlpha > 20)
            assertTrue(
                "Expected live ($liveCenterAlpha) and dry ($dryCenterAlpha) center alpha to match closely for $tool (no lift-up flicker)",
                abs(liveCenterAlpha - dryCenterAlpha) <= 12
            )

            wetBmp.recycle()
            tailBmp.recycle()
            liveScreen.recycle()
            dryScreen.recycle()
        }
    }

    @Test
    fun fountainPen_unifiedTaperAndAdaptiveSteps_eliminatesHighSpeedBeading() {
        // Unified distance-based entry taper
        val entryStart = StrokeRenderer.computeFountainPenEntryTaper(0f, 4f, isSmartShape = false)
        val entryMid = StrokeRenderer.computeFountainPenEntryTaper(16f, 4f, isSmartShape = false)
        val entryFull = StrokeRenderer.computeFountainPenEntryTaper(40f, 4f, isSmartShape = false)
        assertEquals(0.38f, entryStart, 1e-4f)
        assertTrue(entryMid in 0.55f..0.85f)
        assertEquals(1.0f, entryFull, 1e-4f)
        assertEquals(1.0f, StrokeRenderer.computeFountainPenEntryTaper(0f, 4f, isSmartShape = true), 1e-4f)

        // Exit taper
        val exitEnd = StrokeRenderer.computeFountainPenExitTaper(0f, 200f, 4f, isSmartShape = false)
        val exitBefore = StrokeRenderer.computeFountainPenExitTaper(100f, 200f, 4f, isSmartShape = false)
        assertEquals(0.22f, exitEnd, 1e-4f)
        assertEquals(1.0f, exitBefore, 1e-4f)

        // Adaptive step count scales above the old 40-step cap on fast long segments
        val fastSteps = StrokeRenderer.computeFountainPenSteps(distPx = 240f, r0 = 1.5f, r1 = 1.5f)
        assertTrue("Expected adaptive steps > 100 for 240px fast segment (got $fastSteps)", fastSteps > 100)
        val extremeSteps = StrokeRenderer.computeFountainPenSteps(distPx = 50000f, r0 = 1f, r1 = 1f)
        assertTrue("Expected extreme steps safely clamped <= 512 (got $extremeSteps)", extremeSteps <= 512)

        // Pixel continuity test on a fast 240px single-segment flick: zero gaps along the centerline
        val bmp = Bitmap.createBitmap(320, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val fastFlick = CanvasStroke(
            id = "fp_fast_flick",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.10f, 0.5f, pressure = 0.5f, timestamp = 1000L),
                StrokePoint(0.85f, 0.5f, pressure = 0.5f, timestamp = 1005L)
            )
        )
        StrokeRenderer.renderStroke(canvas, fastFlick, 320f, 64f)
        var gaps = 0
        for (x in 40..260) {
            if (Color.alpha(bmp.getPixel(x, 32)) == 0) {
                gaps++
            }
        }
        assertEquals("Fast fountain pen flick must have zero beading gaps along centerline", 0, gaps)
        bmp.recycle()
    }

    @Test
    fun fountainPen_wetAndDryStartAndExitTaper_matchPixelForPixelWithoutJump() {
        val w = 320
        val h = 160

        fun countDifferingPixels(a: Bitmap, b: Bitmap): Int {
            val pa = IntArray(w * h)
            val pb = IntArray(w * h)
            a.getPixels(pa, 0, w, 0, 0, w, h)
            b.getPixels(pb, 0, w, 0, 0, w, h)
            var diff = 0
            for (i in pa.indices) {
                if (pa[i] != pb[i]) diff++
            }
            return diff
        }

        // 1. Single-point tap: wet (includeTail=true) vs dry must match pixel-for-pixel
        val singleTap = listOf(StrokePoint(0.5f, 0.5f, pressure = 0.75f, timestamp = 100L))
        val wetSingle = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val drySingle = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 10f, 1f, false, w.toFloat(), h.toFloat())
        session.appendPoints(Canvas(wetSingle), singleTap, includeTail = true)
        StrokeRenderer.renderStroke(
            Canvas(drySingle),
            CanvasStroke("fp_single", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 10f, points = singleTap),
            w.toFloat(),
            h.toFloat()
        )
        assertEquals("Single-point fountain pen wet and dry must match pixel-for-pixel", 0, countDifferingPixels(wetSingle, drySingle))
        wetSingle.recycle()
        drySingle.recycle()

        // 2. Multi-point stroke: wet incremental + lift-up (includeTail=true) vs dry must match pixel-for-pixel
        val multiPts = List(28) { i ->
            val t = i / 27f
            StrokePoint(
                x = 0.12f + t * 0.76f,
                y = 0.50f + kotlin.math.sin(t * 4f) * 0.12f,
                pressure = 0.45f + 0.45f * t,
                timestamp = 1000L + i * 14L
            )
        }
        val wetMulti = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetMulti)
        val dryMulti = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        session.begin(BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 12f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>(multiPts.size)
        for (i in multiPts.indices) {
            active.add(multiPts[i])
            session.appendPoints(wetCanvas, active, includeTail = (i == multiPts.lastIndex))
        }
        StrokeRenderer.renderStroke(
            Canvas(dryMulti),
            CanvasStroke("fp_multi", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 12f, points = multiPts),
            w.toFloat(),
            h.toFloat()
        )
        assertEquals(
            "Multi-point fountain pen wet end-frame and dry replay must match pixel-for-pixel (no start/exit jump)",
            0,
            countDifferingPixels(wetMulti, dryMulti)
        )
        wetMulti.recycle()
        dryMulti.recycle()
    }

    @Test
    fun watercolorAndMarker_compositeWetInkAndTail_eliminatesDoubleAlphaGhostSeam() {
        val w = 256
        val h = 128
        val pts = List(12) { i ->
            StrokePoint(0.12f + i * 0.065f, 0.5f, pressure = 0.65f, timestamp = 1000L + i * 16L)
        }

        for (tool in listOf(BrushTool.WATERCOLOR, BrushTool.MARKER)) {
            val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val wetCanvas = Canvas(wetBmp)
            val screenBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val screenCanvas = Canvas(screenBmp)
            val session = StrokeRenderer.LiveStrokeSession()
            session.begin(tool, 0xFF1F4E79L, tool.defaultSize, 1f, false, w.toFloat(), h.toFloat())

            // Feed points without finalizing tail (simulating active mid-drag frame)
            val active = ArrayList<StrokePoint>(pts.size)
            for (pt in pts) {
                active.add(pt)
                session.appendPoints(wetCanvas, active, includeTail = false)
            }

            assertTrue("Expected $tool to use unified translucent composite", session.usesUnifiedTranslucentComposite())
            session.compositeWetInkAndTail(
                canvas = screenCanvas,
                wetBitmap = wetBmp,
                wetHasContent = true,
                rawPoints = active,
                viewWidth = w.toFloat(),
                viewHeight = h.toFloat(),
                bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                destRect = android.graphics.RectF(),
                includeTailPreview = true
            )

            val pixels = IntArray(w * h)
            screenBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            var maxAlpha = 0
            for (px in pixels) {
                val a = Color.alpha(px)
                if (a > maxAlpha) maxAlpha = a
            }
            assertTrue("Expected visible composited pixels for $tool", maxAlpha > 20)
            assertTrue(
                "Expected max alpha ($maxAlpha) at wet/tail junction for $tool to stay <= compositeAlpha (${session.compositeAlpha}) with zero double-alpha ghosting",
                maxAlpha <= session.compositeAlpha
            )

            wetBmp.recycle()
            screenBmp.recycle()
        }
    }

    @Test
    fun watercolor_dynamicPerSegmentWidth_respondsToPressureAndSpeed() {
        val slowHeavy = StrokeRenderer.computeWatercolorSegmentWidthPx(34f, 1f, speed = 0.1f, pressure = 0.95f)
        val fastLight = StrokeRenderer.computeWatercolorSegmentWidthPx(34f, 1f, speed = 3.0f, pressure = 0.15f)
        assertTrue(
            "Expected slow heavy watercolor ($slowHeavy px) to be significantly wider than fast light ($fastLight px)",
            slowHeavy > fastLight * 1.6f
        )

        // Single stroke transitioning from fast+light (left) to slow+heavy (right)
        val w = 400
        val h = 200
        val pts = ArrayList<StrokePoint>()
        var ts = 1000L
        for (i in 0 until 20) {
            val isHeavyHalf = i >= 10
            val dt = if (isHeavyHalf) 60L else 4L
            ts += dt
            pts.add(
                StrokePoint(
                    x = 0.08f + i * (0.84f / 19f),
                    y = 0.5f,
                    pressure = if (isHeavyHalf) 0.95f else 0.12f,
                    timestamp = ts
                )
            )
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(
            Canvas(bmp),
            CanvasStroke("wc_dynamic", BrushTool.WATERCOLOR.name, 0xFF2B5B84L, 34f, points = pts),
            w.toFloat(),
            h.toFloat()
        )

        fun measureVerticalBandHeight(x: Int): Int {
            var count = 0
            for (y in 0 until h) {
                if (Color.alpha(bmp.getPixel(x, y)) > 12) count++
            }
            return count
        }

        val lightBandH = measureVerticalBandHeight((w * 0.24f).toInt())
        val heavyBandH = measureVerticalBandHeight((w * 0.78f).toInt())
        assertTrue("Expected positive light watercolor band ($lightBandH)", lightBandH > 4)
        assertTrue(
            "Expected heavy/slow watercolor segment ($heavyBandH px) to render measurably wider than light/fast segment ($lightBandH px)",
            heavyBandH > lightBandH + 6
        )
        bmp.recycle()
    }

    @Test
    fun watercolor_paperGrainShader_scalesProportionallyWithCanvasScale() {
        val scales = listOf(0.5f, 1.0f, 2.5f)
        val values = FloatArray(9)
        for (s in scales) {
            val shader = StrokeRenderer.createScaledPaperGrainShader(s)
            val m = android.graphics.Matrix()
            assertTrue("Expected local matrix to be set on watercolor grainShader at scale=$s", shader.getLocalMatrix(m))
            m.getValues(values)
            val expected = StrokeRenderer.computePaperGrainScale(s)
            assertEquals("MSCALE_X mismatch at scale=$s", expected, values[android.graphics.Matrix.MSCALE_X], 1e-4f)
            assertEquals("MSCALE_Y mismatch at scale=$s", expected, values[android.graphics.Matrix.MSCALE_Y], 1e-4f)
        }

        // Verify drawWatercolor actually attaches a scaled BitmapShader to its grain paint
        val recordedScaleX = ArrayList<Float>()
        val recordingCanvas = object : Canvas(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)) {
            override fun drawPath(path: android.graphics.Path, paint: Paint) {
                val sh = paint.shader
                if (sh is android.graphics.BitmapShader) {
                    val m = android.graphics.Matrix()
                    if (sh.getLocalMatrix(m)) {
                        val v = FloatArray(9)
                        m.getValues(v)
                        recordedScaleX.add(v[android.graphics.Matrix.MSCALE_X])
                    }
                }
                super.drawPath(path, paint)
            }
        }
        val stroke = CanvasStroke(
            id = "wc_grain_scale",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF2B5B84L,
            baseSize = 34f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.6f, timestamp = 100L),
                StrokePoint(0.8f, 0.5f, 0.6f, timestamp = 140L)
            )
        )
        StrokeRenderer.renderStroke(recordingCanvas, stroke, 2500f, 2500f)
        assertTrue("Expected watercolor grain shader matrix to be recorded", recordedScaleX.isNotEmpty())
        assertEquals(StrokeRenderer.computePaperGrainScale(2.5f), recordedScaleX.last(), 1e-4f)
    }

    @Test
    @Config(sdk = [26])
    fun watercolor_api24To27HardwareCanvas_guardsBlurMaskFilterAndRendersFallback() {
        val backing = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        var attachedBlurCount = 0
        var drawPathCount = 0
        val hwCanvas = object : Canvas(backing) {
            override fun isHardwareAccelerated(): Boolean = true
            override fun drawPath(path: android.graphics.Path, paint: Paint) {
                drawPathCount++
                if (paint.maskFilter is android.graphics.BlurMaskFilter) {
                    attachedBlurCount++
                }
                super.drawPath(path, paint)
            }
        }

        assertEquals(false, StrokeRenderer.isBlurMaskFilterSupported(hwCanvas, sdkInt = 24))
        assertEquals(false, StrokeRenderer.isBlurMaskFilterSupported(hwCanvas, sdkInt = 27))
        assertEquals(true, StrokeRenderer.isBlurMaskFilterSupported(hwCanvas, sdkInt = 28))

        val pts = listOf(
            StrokePoint(0.2f, 0.5f, 0.6f, timestamp = 100L),
            StrokePoint(0.5f, 0.5f, 0.7f, timestamp = 120L),
            StrokePoint(0.8f, 0.5f, 0.8f, timestamp = 140L)
        )
        StrokeRenderer.renderStroke(
            hwCanvas,
            CanvasStroke("wc_hw26", BrushTool.WATERCOLOR.name, 0xFF2B5B84L, 34f, points = pts),
            128f,
            128f
        )
        assertEquals("Dry watercolor must not attach BlurMaskFilter on API 26 hardware canvas", 0, attachedBlurCount)
        assertTrue("Expected soft multi-layer fallback drawPath calls on API 26 hardware canvas", drawPathCount >= 8)

        // Also verify live tail preview onto hardware-accelerated API 26 canvas
        val wetBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.WATERCOLOR, 0xFF2B5B84L, 34f, 1f, false, 128f, 128f)
        session.appendPoints(Canvas(wetBmp), pts.take(2))
        val beforeTailDraws = drawPathCount
        session.drawLiveTailPreview(hwCanvas, pts, 128f, 128f)
        assertEquals("Live watercolor tail must not attach BlurMaskFilter on API 26 hardware canvas", 0, attachedBlurCount)
        assertTrue("Expected live watercolor tail fallback drawPath calls", drawPathCount > beforeTailDraws)

        wetBmp.recycle()
        backing.recycle()
    }

    private fun pixelLuma(argb: Int): Float =
        0.299f * Color.red(argb) + 0.587f * Color.green(argb) + 0.114f * Color.blue(argb)

    @Test
    fun marker_lightPaperOpticalMultiply_preservesCrispBlackLineworkInDryLiveAndTailPreview() {
        val lightPaper = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        val darkPaper = 0xFF1E2430.toInt()
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.OPTICAL_MULTIPLY,
            StrokeRenderer.resolveMarkerBlendMode(lightPaper, sdkInt = Build.VERSION_CODES.Q)
        )
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.API24_DARKEN_FALLBACK,
            StrokeRenderer.resolveMarkerBlendMode(lightPaper, sdkInt = Build.VERSION_CODES.O)
        )
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.DARK_PAPER_SRC_OVER,
            StrokeRenderer.resolveMarkerBlendMode(darkPaper, sdkInt = Build.VERSION_CODES.Q)
        )

        val w = 256
        val h = 256
        val blackLine = CanvasStroke(
            id = "black_pen_line",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF000000L,
            baseSize = 18f,
            opacity = 1f,
            points = List(12) { i ->
                StrokePoint(0.5f, 0.15f + i * 0.065f, pressure = 0.85f, timestamp = 100L + i * 15L)
            }
        )
        val markerPts = List(12) { i ->
            StrokePoint(0.15f + i * 0.065f, 0.5f, pressure = 0.75f, timestamp = 500L + i * 15L)
        }

        // 1. Dry-ink yellow & cyan marker strokes over black fountain pen linework
        for (markerColor in listOf(0xFFFFEB3BL, 0xFF00E5FFL)) {
            val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val inkCanvas = Canvas(inkBmp)
            StrokeRenderer.renderStroke(inkCanvas, blackLine, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)
            val markerStroke = CanvasStroke(
                id = "marker_$markerColor",
                tool = BrushTool.MARKER.name,
                colorArgb = markerColor,
                baseSize = 36f,
                opacity = 1f,
                points = markerPts
            )
            StrokeRenderer.renderStroke(inkCanvas, markerStroke, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)

            val compositeBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val compositeCanvas = Canvas(compositeBmp)
            compositeCanvas.drawColor(lightPaper)
            compositeCanvas.drawBitmap(inkBmp, 0f, 0f, null)

            // Intersection of black pen line and bright marker must remain crisp pure black (not milky gray)
            val crossPx = compositeBmp.getPixel(w / 2, h / 2)
            assertTrue(
                "Expected dry marker (0x${markerColor.toString(16)}) over black line to keep black crisp (luma=${pixelLuma(crossPx)})",
                pixelLuma(crossPx) < 16f
            )
            // Marker region away from black line must show vivid marker tint and clean transparent outside
            val markerOnlyPx = inkBmp.getPixel((w * 0.25f).toInt(), h / 2)
            assertTrue("Expected marker-only region to have visible alpha", Color.alpha(markerOnlyPx) > 40)
            assertEquals("Blank corner of transparent ink bitmap must stay fully transparent", 0, Color.alpha(inkBmp.getPixel(4, 4)))

            // Verify eraser cleanly clears marker on transparent ink layer
            val eraserStroke = CanvasStroke(
                id = "eraser_marker",
                tool = BrushTool.ERASER.name,
                colorArgb = 0xFF000000L,
                baseSize = 44f,
                opacity = 1f,
                points = listOf(
                    StrokePoint(0.25f, 0.45f, pressure = 0.8f, timestamp = 900L),
                    StrokePoint(0.25f, 0.55f, pressure = 0.8f, timestamp = 920L)
                )
            )
            StrokeRenderer.renderStroke(inkCanvas, eraserStroke, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)
            assertEquals(
                "Eraser must cleanly restore full transparency on marker ink layer",
                0,
                Color.alpha(inkBmp.getPixel((w * 0.25f).toInt(), h / 2))
            )

            inkBmp.recycle()
            compositeBmp.recycle()
        }

        // 2. Live wet-ink compositeWetInkAndTail + standalone drawLiveTailPreview over black linework
        val liveBaseBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val liveBaseCanvas = Canvas(liveBaseBmp)
        liveBaseCanvas.drawColor(lightPaper)
        StrokeRenderer.renderStroke(liveBaseCanvas, blackLine, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)

        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.MARKER,
            colorArgb = 0xFFFFEB3BL,
            baseSize = 36f,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            paperBaseColorArgb = lightPaper
        )
        val active = ArrayList<StrokePoint>(markerPts.size)
        for (pt in markerPts) {
            active.add(pt)
            session.appendPoints(wetCanvas, active, includeTail = false)
        }
        session.compositeWetInkAndTail(
            canvas = liveBaseCanvas,
            wetBitmap = wetBmp,
            wetHasContent = true,
            rawPoints = active,
            viewWidth = w.toFloat(),
            viewHeight = h.toFloat(),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            destRect = RectF(),
            includeTailPreview = true
        )
        val liveCrossPx = liveBaseBmp.getPixel(w / 2, h / 2)
        assertTrue(
            "Expected live marker compositeWetInkAndTail over black line to keep black crisp (luma=${pixelLuma(liveCrossPx)})",
            pixelLuma(liveCrossPx) < 16f
        )

        // Standalone drawLiveTailPreview crossing the black line
        val tailBaseBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val tailBaseCanvas = Canvas(tailBaseBmp)
        tailBaseCanvas.drawColor(lightPaper)
        StrokeRenderer.renderStroke(tailBaseCanvas, blackLine, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)
        val tailWetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val tailSession = StrokeRenderer.LiveStrokeSession()
        tailSession.begin(
            tool = BrushTool.MARKER,
            colorArgb = 0xFFFFEB3BL,
            baseSize = 36f,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            paperBaseColorArgb = lightPaper
        )
        val tailSpan = listOf(
            StrokePoint(0.35f, 0.5f, pressure = 0.8f, timestamp = 100L),
            StrokePoint(0.65f, 0.5f, pressure = 0.8f, timestamp = 120L)
        )
        tailSession.appendPoints(Canvas(tailWetBmp), tailSpan, includeTail = false)
        tailSession.drawLiveTailPreview(tailBaseCanvas, tailSpan, w.toFloat(), h.toFloat(), applyCompositeAlpha = true)
        val tailCrossPx = tailBaseBmp.getPixel(w / 2, h / 2)
        assertTrue(
            "Expected standalone marker drawLiveTailPreview over black line to keep black crisp (luma=${pixelLuma(tailCrossPx)})",
            pixelLuma(tailCrossPx) < 16f
        )

        liveBaseBmp.recycle()
        wetBmp.recycle()
        tailBaseBmp.recycle()
        tailWetBmp.recycle()
    }

    @Test
    fun marker_darkPaperFallback_usesSrcOverAndKeepsLightHighlightVisible() {
        val darkPaper = 0xFF1E2430.toInt()
        assertTrue(PaperRenderer.isDarkColor(darkPaper))
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.DARK_PAPER_SRC_OVER,
            StrokeRenderer.resolveMarkerBlendMode(darkPaper)
        )

        val w = 240
        val h = 240
        val pts = List(10) { i ->
            StrokePoint(0.2f + i * 0.065f, 0.5f, pressure = 0.8f, timestamp = 100L + i * 16L)
        }

        // Dry-ink light yellow marker over dark paper
        val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val dryCanvas = Canvas(dryBmp)
        dryCanvas.drawColor(darkPaper)
        val paperLuma = pixelLuma(dryBmp.getPixel(8, 8))
        StrokeRenderer.renderStroke(
            dryCanvas,
            CanvasStroke("marker_dark_dry", BrushTool.MARKER.name, 0xFFFFF176L, 38f, points = pts),
            w.toFloat(),
            h.toFloat(),
            paperBaseColorArgb = darkPaper
        )
        val dryCenterLuma = pixelLuma(dryBmp.getPixel(w / 2, h / 2))
        assertTrue(
            "Light marker on dark paper ($dryCenterLuma) must stay clearly brighter than dark paper ($paperLuma)",
            dryCenterLuma > paperLuma + 45f
        )

        // Live wet-ink light yellow marker over dark paper
        val liveBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val liveCanvas = Canvas(liveBmp)
        liveCanvas.drawColor(darkPaper)
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.MARKER,
            colorArgb = 0xFFFFF176L,
            baseSize = 38f,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            paperBaseColorArgb = darkPaper
        )
        val active = ArrayList<StrokePoint>(pts.size)
        for (pt in pts) {
            active.add(pt)
            session.appendPoints(wetCanvas, active, includeTail = false)
        }
        session.compositeWetInkAndTail(
            canvas = liveCanvas,
            wetBitmap = wetBmp,
            wetHasContent = true,
            rawPoints = active,
            viewWidth = w.toFloat(),
            viewHeight = h.toFloat(),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            destRect = RectF(),
            includeTailPreview = true
        )
        val liveCenterLuma = pixelLuma(liveBmp.getPixel(w / 2, h / 2))
        assertTrue(
            "Live light marker on dark paper ($liveCenterLuma) must stay clearly brighter than dark paper ($paperLuma)",
            liveCenterLuma > paperLuma + 45f
        )

        dryBmp.recycle()
        liveBmp.recycle()
        wetBmp.recycle()
    }

    @Test
    @Config(sdk = [26])
    fun marker_api26LightPaperFallback_usesDarkenWithoutAlphaLoss() {
        val lightPaper = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.API24_DARKEN_FALLBACK,
            StrokeRenderer.resolveMarkerBlendMode(lightPaper)
        )

        val w = 200
        val h = 200
        val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val inkCanvas = Canvas(inkBmp)
        val blackLine = CanvasStroke(
            id = "black_line_26",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF000000L,
            baseSize = 24f,
            points = List(12) { i ->
                StrokePoint(0.5f, 0.15f + i * 0.065f, pressure = 0.85f, timestamp = 100L + i * 15L)
            }
        )
        val yellowMarker = CanvasStroke(
            id = "marker_26",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFFFEB3BL,
            baseSize = 36f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.8f, timestamp = 200L),
                StrokePoint(0.8f, 0.5f, 0.8f, timestamp = 260L)
            )
        )
        StrokeRenderer.renderStroke(inkCanvas, blackLine, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(inkCanvas, yellowMarker, w.toFloat(), h.toFloat(), paperBaseColorArgb = lightPaper)

        val markerOnlyAlpha = Color.alpha(inkBmp.getPixel((w * 0.28f).toInt(), h / 2))
        assertTrue("API 26 transparent ink bitmap must retain visible marker alpha ($markerOnlyAlpha)", markerOnlyAlpha > 40)

        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        outCanvas.drawColor(lightPaper)
        outCanvas.drawBitmap(inkBmp, 0f, 0f, null)
        val crossPx = outBmp.getPixel(w / 2, h / 2)
        assertTrue(
            "API 26 DARKEN fallback must keep black line crisp under yellow marker (luma=${pixelLuma(crossPx)})",
            pixelLuma(crossPx) < 16f
        )

        inkBmp.recycle()
        outBmp.recycle()
    }

    @Test
    fun marker_dynamicChiselAngle_followsStylusOrientationAndDirectionWithoutDegeneration() {
        // 1. Stylus orientation smoothly follows input and crosses ±PI along shortest arc
        val orientA = StrokeRenderer.resolveMarkerChiselAngleRad(orientationRad = 0.35f, dx = 20f, dy = 0f, prevAngleRad = null)
        val orientB = StrokeRenderer.resolveMarkerChiselAngleRad(orientationRad = 1.75f, dx = 20f, dy = 0f, prevAngleRad = null)
        assertTrue("Distinct stylus orientations must yield distinct chisel angles", abs(orientA - orientB) > 0.8f)

        val prevNearPi = 3.05f
        val targetOrientForNegPi = -1.48f // -1.48 - PI/2 ≈ -3.05 rad
        val steppedAcrossPi = StrokeRenderer.resolveMarkerChiselAngleRad(targetOrientForNegPi, 10f, 0f, prevNearPi)
        assertTrue("Shortest-arc step across ±PI must remain near ±PI (got $steppedAcrossPi)", abs(steppedAcrossPi) > 2.8f)
        val stepArc = abs(StrokeRenderer.wrapAngleRad(steppedAcrossPi - prevNearPi))
        assertTrue("Single-step angular velocity must be clamped <= 18.5° (got $stepArc rad)", stepArc <= (18.5 * PI / 180.0).toFloat())

        // 2. Finger input (orientation == 0) modulates gently around -35° and is symmetric under reversal
        val horizRight = StrokeRenderer.resolveMarkerChiselAngleRad(0f, 30f, 0f, null)
        val horizLeft = StrokeRenderer.resolveMarkerChiselAngleRad(0f, -30f, 0f, null)
        val vertDown = StrokeRenderer.resolveMarkerChiselAngleRad(0f, 0f, 30f, null)
        assertEquals("Reversing stroke direction must not flip chisel target angle", horizRight, horizLeft, 1e-4f)
        assertTrue(
            "Horizontal ($horizRight) and vertical ($vertDown) strokes must modulate chisel angle noticeably",
            abs(horizRight - vertDown) > 0.35f
        )
        assertTrue(
            "Finger modulation must remain anchored gently around -35°",
            abs(horizRight - StrokeRenderer.DEFAULT_CHISEL_ANGLE_RAD) < 0.35f &&
                abs(vertDown - StrokeRenderer.DEFAULT_CHISEL_ANGLE_RAD) < 0.35f
        )

        // 3. Zero-displacement and NaN/Infinite inputs must stay finite without degeneration
        val zeroStep = StrokeRenderer.resolveMarkerChiselAngleRad(0f, 0f, 0f, horizRight)
        assertEquals("Zero-displacement step must preserve previous angle", horizRight, zeroStep, 1e-5f)
        val nanGuard = StrokeRenderer.resolveMarkerChiselAngleRad(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NaN)
        assertTrue("NaN/Infinite inputs must resolve to a finite angle", nanGuard.isFinite())

        // 4. Rendered stylus chisel dot bounds respond to stylus orientation
        fun measureDotBounds(orientationRad: Float): Pair<Int, Int> {
            val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            val stroke = CanvasStroke(
                id = "marker_orient_$orientationRad",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFF1F4E79L,
                baseSize = 48f,
                points = listOf(StrokePoint(0.5f, 0.5f, pressure = 0.8f, orientation = orientationRad, timestamp = 100L))
            )
            StrokeRenderer.renderStroke(Canvas(bmp), stroke, 200f, 200f)
            var minX = 200; var maxX = -1; var minY = 200; var maxY = -1
            for (y in 0 until 200) {
                for (x in 0 until 200) {
                    if (Color.alpha(bmp.getPixel(x, y)) > 0) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            bmp.recycle()
            return (maxX - minX + 1) to (maxY - minY + 1)
        }

        // orientation = +PI/2 -> chisel axis 0 rad (horizontal: width > height)
        val (wHoriz, hHoriz) = measureDotBounds((PI / 2.0).toFloat())
        assertTrue("Expected wider horizontal chisel at orientation=+PI/2 (w=$wHoriz, h=$hHoriz)", wHoriz > hHoriz * 1.8f)
        // orientation = PI -> chisel axis +PI/2 rad (vertical: height > width)
        val (wVert, hVert) = measureDotBounds(PI.toFloat())
        assertTrue("Expected taller vertical chisel at orientation=PI (w=$wVert, h=$hVert)", hVert > wVert * 1.8f)

        // 5. Sharp corners, rotating stylus, and zero-displacement duplicate points render cleanly with live/dry parity
        val complexPts = listOf(
            StrokePoint(0.20f, 0.30f, pressure = 0.7f, orientation = 0.3f, timestamp = 100L),
            StrokePoint(0.20f, 0.30f, pressure = 0.7f, orientation = 0.3f, timestamp = 110L), // zero displacement
            StrokePoint(0.50f, 0.30f, pressure = 0.75f, orientation = 1.2f, timestamp = 130L),
            StrokePoint(0.50f, 0.70f, pressure = 0.8f, orientation = 2.9f, timestamp = 150L),
            StrokePoint(0.25f, 0.65f, pressure = 0.7f, orientation = -2.9f, timestamp = 170L), // crosses ±PI
            StrokePoint(0.75f, 0.45f, pressure = 0.85f, orientation = -1.1f, timestamp = 190L)
        )
        val w = 256
        val h = 256
        val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(
            Canvas(dryBmp),
            CanvasStroke("marker_complex_dry", BrushTool.MARKER.name, 0xFF1F4E79L, 32f, points = complexPts),
            w.toFloat(),
            h.toFloat()
        )
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.MARKER, 0xFF1F4E79L, 32f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>(complexPts.size)
        for (i in complexPts.indices) {
            active.add(complexPts[i])
            session.appendPoints(wetCanvas, active, includeTail = (i == complexPts.lastIndex))
        }
        val liveBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        session.compositeWetInkAndTail(
            canvas = Canvas(liveBmp),
            wetBitmap = wetBmp,
            wetHasContent = true,
            rawPoints = active,
            viewWidth = w.toFloat(),
            viewHeight = h.toFloat(),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            destRect = RectF(),
            includeTailPreview = false
        )

        var dryOpaque = 0
        var liveOpaque = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (Color.alpha(dryBmp.getPixel(x, y)) > 20) dryOpaque++
                if (Color.alpha(liveBmp.getPixel(x, y)) > 20) liveOpaque++
            }
        }
        assertTrue("Expected substantial rendered marker coverage for complex stroke (dry=$dryOpaque)", dryOpaque > 1000)
        assertTrue(
            "Expected live ($liveOpaque) and dry ($dryOpaque) dynamic chisel coverage to match closely",
            abs(dryOpaque - liveOpaque) <= dryOpaque * 0.05f
        )

        dryBmp.recycle()
        wetBmp.recycle()
        liveBmp.recycle()
    }

    @Test
    fun fountainPenSpeedCurve_isMonotonicallyIncreasingSCurveWithSafeBounds() {
        val baseRadius = 10f
        val pressure = 0.5f
        val taper = 1.0f
        val speeds = listOf(0f, 0.25f, 0.5f, 1.0f, 1.5f, 2.5f, 4.0f, 6.0f)
        val radii = speeds.map { s ->
            StrokeRenderer.computeFountainPenTargetRadius(baseRadius, s, pressure, taper)
        }

        // Strictly monotonically increasing across [0, 6]
        for (i in 0 until radii.size - 1) {
            assertTrue(
                "Expected radius at speed=${speeds[i + 1]} (${radii[i + 1]}) > radius at speed=${speeds[i]} (${radii[i]})",
                radii[i + 1] > radii[i]
            )
        }

        // Verify low-speed (~0.42x) and high-speed (approaching ~1.45x) ratios under pressureFactor == 1.0
        val neutralPressure = 0.45f // 0.48 + 0.45^0.85 * 1.08 ~= 1.028
        val pressureFactor = 0.48f + Math.pow(neutralPressure.toDouble(), 0.85).toFloat() * 1.08f
        val rSlow = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 0f, neutralPressure, 1f)
        val rFast = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 6f, neutralPressure, 1f)
        val rExtreme = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 100f, neutralPressure, 1f)
        assertEquals(baseRadius * 0.42f * pressureFactor, rSlow, 0.05f)
        assertTrue("High-speed factor should climb near 1.45x (rFast=$rFast)", rFast / (baseRadius * pressureFactor) in 1.35f..1.46f)
        assertEquals("Extreme speed must clamp safely at upper bound", rFast, rExtreme, 1e-4f)
        assertTrue("Radius must stay within [0.55, baseRadius * 2.25]", rSlow >= 0.55f && rExtreme <= baseRadius * 2.25f)

        // Pressure and taper modulation remain active
        val rLowP = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 1.5f, 0.15f, 1.0f)
        val rHighP = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 1.5f, 0.95f, 1.0f)
        assertTrue("Higher pressure ($rHighP) must remain wider than low pressure ($rLowP)", rHighP > rLowP)
        val rTapered = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 1.5f, 0.7f, 0.35f)
        val rFullTaper = StrokeRenderer.computeFountainPenTargetRadius(baseRadius, 1.5f, 0.7f, 1.0f)
        assertTrue("Tapered tip ($rTapered) must remain narrower than full body ($rFullTaper)", rTapered < rFullTaper)
    }

    @Test
    fun midpointQuadraticBezierSubdivider_smoothlyBendsAndClampsStepCount() {
        val samples = ArrayList<Triple<Float, Float, Float>>()
        StrokeRenderer.subdivideMidpointQuadraticBezier(
            prevX = 0f, prevY = 0f,
            currX = 100f, currY = 0f,
            nextX = 100f, nextY = 100f,
            r0 = 2f, r1 = 6f,
            steps = 4
        ) { x, y, r, _ ->
            samples.add(Triple(x, y, r))
        }
        assertEquals(5, samples.size)
        // Starts at m0 = (50, 0), ends at m1 = (100, 50)
        assertEquals(50f, samples.first().first, 1e-4f)
        assertEquals(0f, samples.first().second, 1e-4f)
        assertEquals(2f, samples.first().third, 1e-4f)
        assertEquals(100f, samples.last().first, 1e-4f)
        assertEquals(50f, samples.last().second, 1e-4f)
        assertEquals(6f, samples.last().third, 1e-4f)
        // Midpoint B(0.5) = 0.25*(50,0) + 0.5*(100,0) + 0.25*(100,50) = (87.5, 12.5), cleanly curved away from corner (100,0) and chord mid (75,25)
        assertEquals(87.5f, samples[2].first, 1e-4f)
        assertEquals(12.5f, samples[2].second, 1e-4f)
        assertEquals(4f, samples[2].third, 1e-4f)

        // Extreme steps clamped safely to maxSteps
        var clampedCount = 0
        StrokeRenderer.subdivideMidpointQuadraticBezier(
            prevX = 0f, prevY = 0f,
            currX = 1000f, currY = 0f,
            nextX = 1000f, nextY = 1000f,
            r0 = 2f, r1 = 2f,
            steps = 100_000,
            maxSteps = 64
        ) { _, _, _, _ -> clampedCount++ }
        assertEquals(65, clampedCount)
    }

    @Test
    fun fountainPenAndPencil_highSpeedArc_smoothBezierMatchesDryAndWetAndSmartShapeKeepsSharpCorner() {
        val w = 320
        val h = 320

        fun countDifferingPixels(a: Bitmap, b: Bitmap): Int {
            val pa = IntArray(w * h)
            val pb = IntArray(w * h)
            a.getPixels(pa, 0, w, 0, 0, w, h)
            b.getPixels(pb, 0, w, 0, 0, w, h)
            var diff = 0
            for (i in pa.indices) if (pa[i] != pb[i]) diff++
            return diff
        }

        // Wide-spaced 90-degree fast arc (large inter-sample spacing that would look polygonal with straight chords)
        val fastArcPts = listOf(
            StrokePoint(0.15f, 0.25f, pressure = 0.65f, tilt = 0f, timestamp = 1000L),
            StrokePoint(0.75f, 0.25f, pressure = 0.65f, tilt = 0f, timestamp = 1012L),
            StrokePoint(0.75f, 0.85f, pressure = 0.65f, tilt = 0f, timestamp = 1024L)
        )
        // Smoothed interior point is 0.2*p0 + 0.6*p1 + 0.2*p2 = (0.63, 0.37) -> px (201.6, 118.4)
        // Midpoints: m0 = (124.8, 99.2), m1 = (220.8, 195.2)
        // B(0.5) = 0.25*m0 + 0.5*ctrl + 0.25*m1 = (187.2, 132.8)
        val bezierMidX = 187
        val bezierMidY = 133
        val cornerPxX = 202
        val cornerPxY = 118

        // 1. Fountain pen dry vs wet on fast arc: pixel-for-pixel identical and smoothly curved through B(0.5)
        val fpDry = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fpWet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fpStroke = CanvasStroke("fp_fast_arc", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 8f, points = fastArcPts)
        StrokeRenderer.renderStroke(Canvas(fpDry), fpStroke, w.toFloat(), h.toFloat())
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 8f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>()
        for (i in fastArcPts.indices) {
            active.add(fastArcPts[i])
            session.appendPoints(Canvas(fpWet), active, includeTail = (i == fastArcPts.lastIndex))
        }
        assertEquals("Fountain pen fast arc wet and dry must match pixel-for-pixel", 0, countDifferingPixels(fpDry, fpWet))
        assertTrue(
            "Fountain pen curve must pass smoothly through Bézier midpoint ($bezierMidX,$bezierMidY)",
            Color.alpha(fpDry.getPixel(bezierMidX, bezierMidY)) > 128
        )
        assertEquals(
            "Fountain pen Bézier curve should round away from sharp control corner ($cornerPxX,$cornerPxY)",
            0,
            Color.alpha(fpDry.getPixel(cornerPxX, cornerPxY))
        )

        // 2. Pencil dry vs wet on fast arc (grain ON, grain OFF, and tilted side-shading): pixel-for-pixel identical
        val tiltedArcPts = fastArcPts.map { it.copy(tilt = 1.05f, orientation = 0.4f) }
        for ((grainOn, pts) in listOf(true to fastArcPts, false to fastArcPts, true to tiltedArcPts)) {
            val pDry = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val pWet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val strokeId = "pencil_arc_${grainOn}_${pts[0].tilt}"
            val pStroke = CanvasStroke(strokeId, BrushTool.PENCIL.name, 0xFF1F1C19L, 8f, points = pts)
            StrokeRenderer.renderStroke(Canvas(pDry), pStroke, w.toFloat(), h.toFloat(), paperGrainEnabled = grainOn)
            session.begin(
                BrushTool.PENCIL, 0xFF1F1C19L, 8f, 1f, false, w.toFloat(), h.toFloat(),
                strokeSeed = strokeId.hashCode(),
                paperGrainEnabled = grainOn
            )
            val pActive = ArrayList<StrokePoint>()
            for (i in pts.indices) {
                pActive.add(pts[i])
                session.appendPoints(Canvas(pWet), pActive, includeTail = (i == pts.lastIndex))
            }
            assertEquals(
                "Pencil fast arc wet and dry must match pixel-for-pixel (grain=$grainOn, tilt=${pts[0].tilt})",
                0,
                countDifferingPixels(pDry, pWet)
            )
            assertTrue(
                "Pencil arc must stamp through Bézier midpoint ($bezierMidX,$bezierMidY) (grain=$grainOn)",
                Color.alpha(pDry.getPixel(bezierMidX, bezierMidY)) > 0
            )
            pDry.recycle()
            pWet.recycle()
        }

        // 3. SmartShape (isSmartShape = true) keeps sharp corner for both Fountain Pen and Pencil
        for (tool in listOf(BrushTool.FOUNTAIN_PEN, BrushTool.PENCIL)) {
            val smartBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val smartStroke = CanvasStroke(
                id = "smart_${tool.name}",
                tool = tool.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 8f,
                isSmartShape = true,
                points = fastArcPts
            )
            StrokeRenderer.renderStroke(Canvas(smartBmp), smartStroke, w.toFloat(), h.toFloat(), paperGrainEnabled = false)
            assertTrue(
                "SmartShape $tool must keep sharp vertex inked at ($cornerPxX,$cornerPxY)",
                Color.alpha(smartBmp.getPixel(cornerPxX, cornerPxY)) > 0
            )
            assertEquals(
                "SmartShape $tool must NOT round into interior Bézier shortcut ($bezierMidX,$bezierMidY)",
                0,
                Color.alpha(smartBmp.getPixel(bezierMidX, bezierMidY))
            )
            smartBmp.recycle()
        }

        // Optional visual preview sheet for PR verification when PAPER_GENERATE_PREVIEW=true
        if (System.getenv("PAPER_GENERATE_PREVIEW") == "true") {
            val sheet = Bitmap.createBitmap(640, 440, Bitmap.Config.ARGB_8888)
            sheet.eraseColor(Color.rgb(248, 246, 241))
            val c = Canvas(sheet)
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(60, 60, 65)
                textSize = 18f
            }
            c.drawText("1. Fountain Pen: Slow (top, fine) vs Fast (bottom, expressive)", 20f, 28f, labelPaint)
            val slowLine = List(20) { i -> StrokePoint(0.06f + i * 0.045f, 0.14f, 0.65f, timestamp = 1000L + i * 50L) }
            val fastLine = List(20) { i -> StrokePoint(0.06f + i * 0.045f, 0.25f, 0.65f, timestamp = 1000L + i * 4L) }
            StrokeRenderer.renderStroke(c, CanvasStroke("prev_slow", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 12f, points = slowLine), 640f, 440f)
            StrokeRenderer.renderStroke(c, CanvasStroke("prev_fast", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 12f, points = fastLine), 640f, 440f)

            c.drawText("2. Fast Arc: Pen (left) | Pencil (mid) | SmartShape Sharp Corner (right)", 20f, 165f, labelPaint)
            val arcPen = listOf(
                StrokePoint(0.06f, 0.85f, 0.7f, timestamp = 1000L),
                StrokePoint(0.10f, 0.45f, 0.7f, timestamp = 1012L),
                StrokePoint(0.28f, 0.45f, 0.7f, timestamp = 1024L),
                StrokePoint(0.30f, 0.85f, 0.7f, timestamp = 1036L)
            )
            val arcPencil = arcPen.map { it.copy(x = it.x + 0.33f, tilt = 0.7f, orientation = 0.5f) }
            val sharpCorner = listOf(
                StrokePoint(0.70f, 0.85f, 0.7f, timestamp = 1000L),
                StrokePoint(0.70f, 0.48f, 0.7f, timestamp = 1020L),
                StrokePoint(0.94f, 0.48f, 0.7f, timestamp = 1040L),
                StrokePoint(0.94f, 0.85f, 0.7f, timestamp = 1060L)
            )
            StrokeRenderer.renderStroke(c, CanvasStroke("prev_arc_pen", BrushTool.FOUNTAIN_PEN.name, 0xFF1F4E79L, 10f, points = arcPen), 640f, 440f)
            StrokeRenderer.renderStroke(c, CanvasStroke("prev_arc_pencil", BrushTool.PENCIL.name, 0xFF2B2B2BL, 10f, points = arcPencil), 640f, 440f, paperGrainEnabled = true)
            StrokeRenderer.renderStroke(c, CanvasStroke("prev_smart", BrushTool.FOUNTAIN_PEN.name, 0xFF8B2635L, 10f, isSmartShape = true, points = sharpCorner), 640f, 440f)

            java.io.FileOutputStream("/tmp/fountain_pen_bezier_verification.png").use { fos ->
                sheet.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            sheet.recycle()
        }

        fpDry.recycle()
        fpWet.recycle()
    }

    @Test
    fun eraserSegmentWidth_monotonicWithSpeedAndWidensAtFixedFingerPressure() {
        val baseSize = BrushTool.ERASER.defaultSize
        val scale = 1.0f
        val speeds = listOf(0f, 0.2f, 0.5f, 1.0f, 2.0f, 4.0f, 6.0f)

        for (pressure in listOf(0.5f, 1.0f)) {
            var prev = -1f
            for (s in speeds) {
                val w = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, s, pressure)
                assertTrue("Width must be finite and positive for speed=$s, pressure=$pressure, got $w", w.isFinite() && w > 0f)
                if (prev >= 0f) {
                    assertTrue(
                        "Eraser width must be strictly monotonically increasing with speed (p=$pressure): prev=$prev, cur=$w at speed=$s",
                        w > prev
                    )
                }
                prev = w
            }
        }

        // Fixed finger touch pressure (1.0f) must widen substantially from slow to fast
        val slowFinger = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = 0.1f, pressure = 1.0f)
        val fastFinger = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = 5.0f, pressure = 1.0f)
        assertTrue(
            "Expected fast finger erase ($fastFinger) > 2.5x slow finger erase ($slowFinger)",
            fastFinger > slowFinger * 2.5f
        )

        // Speed clamping and non-finite input safety
        val atMax = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = 6.0f, pressure = 1.0f)
        val aboveMax = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = 120.0f, pressure = 1.0f)
        assertEquals(atMax, aboveMax, 1e-4f)

        val nanWidth = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = Float.NaN, pressure = 1.0f)
        val negWidth = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = -5.0f, pressure = 1.0f)
        val zeroWidth = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, scale, speed = 0f, pressure = 1.0f)
        assertEquals(zeroWidth, nanWidth, 1e-4f)
        assertEquals(zeroWidth, negWidth, 1e-4f)
    }

    @Test
    fun eraserDryWetAndLiveTail_slowPreciseFastWideAndPixelParity() {
        val w = 512
        val h = 512
        val baseSize = BrushTool.ERASER.defaultSize

        fun makeHorizontalPoints(yNorm: Float, dtMs: Long): List<StrokePoint> =
            List(18) { i ->
                StrokePoint(
                    x = 0.12f + i * 0.045f,
                    y = yNorm,
                    pressure = 1.0f,
                    timestamp = 1000L + i * dtMs
                )
            }

        fun measureErasedColumnSpan(bmp: Bitmap, xPx: Int): Int {
            var count = 0
            for (y in 0 until bmp.height) {
                if (Color.alpha(bmp.getPixel(xPx, y)) < 200) count++
            }
            return count
        }

        val slowPts = makeHorizontalPoints(0.32f, dtMs = 240L)
        val fastPts = makeHorizontalPoints(0.68f, dtMs = 2L)

        for (isSoft in listOf(false, true)) {
            val slowBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 80, 150)) }
            val fastBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 80, 150)) }

            StrokeRenderer.renderStroke(
                Canvas(slowBmp),
                CanvasStroke("er_slow_$isSoft", BrushTool.ERASER.name, 0xFF000000L, baseSize, isSoftEraser = isSoft, points = slowPts),
                w.toFloat(),
                h.toFloat()
            )
            StrokeRenderer.renderStroke(
                Canvas(fastBmp),
                CanvasStroke("er_fast_$isSoft", BrushTool.ERASER.name, 0xFF000000L, baseSize, isSoftEraser = isSoft, points = fastPts),
                w.toFloat(),
                h.toFloat()
            )

            val slowSpan = measureErasedColumnSpan(slowBmp, w / 2)
            val fastSpan = measureErasedColumnSpan(fastBmp, w / 2)
            assertTrue(
                "Expected fast eraser span ($fastSpan) > 1.8x slow span ($slowSpan) for isSoft=$isSoft at fixed pressure 1.0f",
                fastSpan > slowSpan * 1.8f
            )
            slowBmp.recycle()
            fastBmp.recycle()
        }

        // Accelerating stroke: slow -> fast, verify dry vs wet+tail pixel parity and live radius growth
        val accelPts = ArrayList<StrokePoint>(16)
        var ts = 1000L
        for (i in 0 until 16) {
            if (i > 0) ts += if (i < 8) 220L else 2L
            accelPts.add(StrokePoint(x = 0.10f + i * 0.052f, y = 0.50f, pressure = 1.0f, timestamp = ts))
        }

        val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 80, 150)) }
        StrokeRenderer.renderStroke(
            Canvas(dryBmp),
            CanvasStroke("er_accel_dry", BrushTool.ERASER.name, 0xFF000000L, baseSize, isSoftEraser = false, points = accelPts),
            w.toFloat(),
            h.toFloat()
        )

        // Wet session with live tail preview on the final unfinalized segment
        val wetMask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetMask)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.ERASER,
            colorArgb = 0xFF000000L,
            baseSize = baseSize,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            isSoftEraser = false
        )
        val active = ArrayList<StrokePoint>(accelPts.size)
        var slowRadius = 0f
        var fastRadius = 0f
        for (i in accelPts.indices) {
            active.add(accelPts[i])
            session.appendPoints(wetCanvas, active, includeTail = false)
            if (i == 6) slowRadius = session.getCurrentEraserRadiusPx(w.toFloat())
            if (i == accelPts.lastIndex) fastRadius = session.getCurrentEraserRadiusPx(w.toFloat())
        }
        assertTrue(
            "Expected live getCurrentEraserRadiusPx to widen when accelerating: fast=$fastRadius vs slow=$slowRadius",
            fastRadius > slowRadius * 1.6f
        )

        // Composite wet mask + live tail preview onto pigment bitmap via DST_OUT
        val wetResultBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 80, 150)) }
        val wetResultCanvas = Canvas(wetResultBmp)
        val dstOutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        }
        wetResultCanvas.drawBitmap(wetMask, 0f, 0f, dstOutPaint)
        session.drawLiveTailPreview(wetResultCanvas, active, w.toFloat(), h.toFloat())

        // Pixel parity check between dry-ink drawEraser and wet-ink + live tail preview
        var dryErased = 0
        var wetErased = 0
        var intersection = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dClear = Color.alpha(dryBmp.getPixel(x, y)) < 128
                val wClear = Color.alpha(wetResultBmp.getPixel(x, y)) < 128
                if (dClear) dryErased++
                if (wClear) wetErased++
                if (dClear && wClear) intersection++
            }
        }
        val union = dryErased + wetErased - intersection
        val iou = if (union > 0) intersection.toFloat() / union.toFloat() else 0f
        assertTrue(
            "Expected dry vs wet+tail eraser IoU >= 0.96, got $iou (dry=$dryErased, wet=$wetErased, inter=$intersection)",
            iou >= 0.96f
        )

        if (System.getenv("PAPER_GENERATE_PREVIEW") == "true") {
            val sheet = Bitmap.createBitmap(720, 480, Bitmap.Config.ARGB_8888)
            val sc = Canvas(sheet)
            sc.drawColor(Color.rgb(246, 244, 238))
            val inkLayer = Bitmap.createBitmap(720, 480, Bitmap.Config.ARGB_8888)
            val ic = Canvas(inkLayer)
            val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(42, 86, 138) }
            ic.drawRect(36f, 52f, 684f, 152f, bandPaint)
            ic.drawRect(36f, 188f, 684f, 288f, bandPaint)
            ic.drawRect(36f, 324f, 684f, 444f, bandPaint)

            val slowDemo = List(22) { i -> StrokePoint(0.08f + i * 0.04f, 0.21f, 1.0f, timestamp = 1000L + i * 220L) }
            val fastDemo = List(22) { i -> StrokePoint(0.08f + i * 0.04f, 0.49f, 1.0f, timestamp = 1000L + i * 2L) }
            val varDemo = ArrayList<StrokePoint>(26).apply {
                var t = 1000L
                for (i in 0 until 26) {
                    if (i > 0) t += when {
                        i < 9 -> 220L
                        i < 18 -> 2L
                        else -> 220L
                    }
                    add(StrokePoint(0.08f + i * 0.033f, 0.80f, 1.0f, timestamp = t))
                }
            }
            StrokeRenderer.renderStroke(ic, CanvasStroke("d_slow", BrushTool.ERASER.name, 0xFF000000L, 26f, isSoftEraser = false, points = slowDemo), 720f, 480f)
            StrokeRenderer.renderStroke(ic, CanvasStroke("d_fast", BrushTool.ERASER.name, 0xFF000000L, 26f, isSoftEraser = false, points = fastDemo), 720f, 480f)
            StrokeRenderer.renderStroke(ic, CanvasStroke("d_var", BrushTool.ERASER.name, 0xFF000000L, 26f, isSoftEraser = true, points = varDemo), 720f, 480f)
            sc.drawBitmap(inkLayer, 0f, 0f, null)

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(35, 35, 40)
                textSize = 18f
            }
            sc.drawText("1. Slow Hard Eraser (fixed pressure 1.0, dt=220ms) -> fine trim", 36f, 40f, labelPaint)
            sc.drawText("2. Fast Hard Eraser (fixed pressure 1.0, dt=2ms) -> wide sweep", 36f, 176f, labelPaint)
            sc.drawText("3. Soft Eraser Slow -> Fast -> Slow (seamless variable-width capsule)", 36f, 312f, labelPaint)
            java.io.FileOutputStream("/tmp/eraser_speed_width_verification.png").use { fos ->
                sheet.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            inkLayer.recycle()
            sheet.recycle()
        }

        dryBmp.recycle()
        wetMask.recycle()
        wetResultBmp.recycle()
    }

    @Test
    fun eraserSpotlightMaskRestore_fastStrokeRestoresWiderDimBandThanSlow() {
        val w = 512
        val h = 512
        val maskBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        maskBmp.eraseColor(Color.TRANSPARENT)
        val maskCanvas = Canvas(maskBmp)

        val slowPts = List(16) { i -> StrokePoint(0.15f + i * 0.045f, 0.30f, 1.0f, timestamp = 1000L + i * 220L) }
        val fastPts = List(16) { i -> StrokePoint(0.15f + i * 0.045f, 0.70f, 1.0f, timestamp = 1000L + i * 2L) }

        StrokeRenderer.restoreSpotlightMaskStrokeToMask(
            canvas = maskCanvas,
            rawPoints = slowPts,
            baseSize = BrushTool.ERASER.defaultSize,
            isSoftEraser = false,
            width = w.toFloat(),
            height = h.toFloat()
        )
        StrokeRenderer.restoreSpotlightMaskStrokeToMask(
            canvas = maskCanvas,
            rawPoints = fastPts,
            baseSize = BrushTool.ERASER.defaultSize,
            isSoftEraser = false,
            width = w.toFloat(),
            height = h.toFloat()
        )

        var slowBand = 0
        for (y in 0 until h / 2) {
            if (Color.alpha(maskBmp.getPixel(w / 2, y)) > 128) slowBand++
        }
        var fastBand = 0
        for (y in h / 2 until h) {
            if (Color.alpha(maskBmp.getPixel(w / 2, y)) > 128) fastBand++
        }
        assertTrue(
            "Expected spotlight mask fast restore band ($fastBand) > 1.8x slow restore band ($slowBand)",
            fastBand > slowBand * 1.8f
        )
        maskBmp.recycle()
    }

    @Test
    fun eraserEdgeCases_singlePointTapAndZeroTimestampDelta() {
        val w = 256
        val h = 256
        val baseSize = BrushTool.ERASER.defaultSize

        // 1. Single-point tap draws a circular non-empty erase mark
        for (isSoft in listOf(false, true)) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 140)) }
            val tap = CanvasStroke(
                id = "tap_$isSoft",
                tool = BrushTool.ERASER.name,
                colorArgb = 0xFF000000L,
                baseSize = baseSize,
                isSoftEraser = isSoft,
                points = listOf(StrokePoint(0.5f, 0.5f, pressure = 0.8f, timestamp = 1000L))
            )
            StrokeRenderer.renderStroke(Canvas(bmp), tap, w.toFloat(), h.toFloat())
            var minX = w
            var maxX = -1
            var minY = h
            var maxY = -1
            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (Color.alpha(bmp.getPixel(x, y)) < 128) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            val spanX = maxX - minX + 1
            val spanY = maxY - minY + 1
            assertTrue("Single-point tap (soft=$isSoft) must erase non-empty area, got ${spanX}x$spanY", spanX >= 4 && spanY >= 4)
            assertTrue("Single-point tap (soft=$isSoft) must be circular, got ${spanX}x$spanY", abs(spanX - spanY) <= 2)
            bmp.recycle()
        }

        // 2. Zero timestamp delta (legacy stroke / duplicate timestamps) clamps safely without runaway spikes
        val zeroDtPts = List(12) { i ->
            StrokePoint(x = 0.15f + i * 0.06f, y = 0.5f, pressure = 1.0f, timestamp = 1000L)
        }
        val radii = StrokeRenderer.computeEraserPointRadiiPx(zeroDtPts, baseSize, scale = w / 1000f, width = w.toFloat(), height = h.toFloat())
        val maxAllowedRadius = StrokeRenderer.computeEraserSegmentWidthPx(baseSize, w / 1000f, StrokeRenderer.ERASER_MAX_SPEED, 1.0f) * 0.5f
        for (r in radii) {
            assertTrue("Radius must be finite and positive for dt=0, got $r", r.isFinite() && r > 0f)
            assertTrue("Radius ($r) must not exceed clamped max ($maxAllowedRadius)", r <= maxAllowedRadius + 1e-3f)
        }
        val zeroDtBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 140)) }
        StrokeRenderer.renderStroke(
            Canvas(zeroDtBmp),
            CanvasStroke("zero_dt", BrushTool.ERASER.name, 0xFF000000L, baseSize, points = zeroDtPts),
            w.toFloat(),
            h.toFloat()
        )
        assertTrue("Zero-dt eraser stroke must clear centerline", Color.alpha(zeroDtBmp.getPixel(w / 2, h / 2)) == 0)
        zeroDtBmp.recycle()
    }

    @Test
    fun eraserLassoCollision_fastWideEraserPreventsSelectingErasedInk() {
        val canvasW = 1000f
        val canvasH = 1000f
        val baseSize = BrushTool.ERASER.defaultSize

        // Fast horizontal eraser at y = 0.50 with fixed finger pressure 1.0f
        val fastEraserPts = List(14) { i ->
            StrokePoint(x = 0.20f + i * 0.045f, y = 0.50f, pressure = 1.0f, timestamp = 1000L + i * 2L)
        }
        val smoothed = StrokeRenderer.smoothPoints(fastEraserPts)
        val fastRadii = StrokeRenderer.computeEraserPointRadiiPx(smoothed, baseSize, scale = 1.0f, width = canvasW, height = canvasH)
        val midFastRadiusPx = fastRadii[fastRadii.size / 2]
        val fixedOldRadiusPx = StrokeRenderer.computeEraserWidthPx(baseSize, scale = 1.0f, avgPressureRaw = 1.0f) * 0.5f
        assertTrue(
            "Fast dynamic radius ($midFastRadiusPx) must exceed old fixed radius ($fixedOldRadiusPx)",
            midFastRadiusPx > fixedOldRadiusPx * 1.25f
        )

        // Place an ink stroke at y = 0.50 + offset inside the fast dynamic radius but outside the old fixed radius
        val offsetPx = (fixedOldRadiusPx + midFastRadiusPx) * 0.5f
        val targetYNorm = 0.50f + offsetPx / canvasH
        val inkStroke = CanvasStroke(
            id = "ink_near_fast_eraser",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(
                StrokePoint(0.42f, targetYNorm, 0.7f, timestamp = 500L),
                StrokePoint(0.50f, targetYNorm, 0.7f, timestamp = 520L),
                StrokePoint(0.58f, targetYNorm, 0.7f, timestamp = 540L)
            )
        )
        val fastEraser = CanvasStroke(
            id = "fast_eraser",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFF000000L,
            baseSize = baseSize,
            points = fastEraserPts
        )
        val lassoPoly = listOf(
            StrokePoint(0.35f, 0.40f, 1f, timestamp = 2000L),
            StrokePoint(0.65f, 0.40f, 1f, timestamp = 2010L),
            StrokePoint(0.65f, 0.65f, 1f, timestamp = 2020L),
            StrokePoint(0.35f, 0.65f, 1f, timestamp = 2030L)
        )

        val clipResult = com.example.ui.canvas.LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(inkStroke, fastEraser),
            lassoPolygon = lassoPoly,
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )
        assertTrue(
            "Ink fully covered by fast dynamic eraser envelope must not be selected by lasso (selected=${clipResult.selectedIds})",
            clipResult.selectedIds.isEmpty()
        )
    }
}
