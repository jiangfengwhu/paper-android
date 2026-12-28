package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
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
}
