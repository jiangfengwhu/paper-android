package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.SpotlightMode
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.DrawingSurfaceView
import com.example.ui.canvas.SpotlightModeSelection
import com.squareup.moshi.Moshi
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RollerAndSpotlightRendererTest {

    @Test
    fun canvasStroke_backwardCompatibleMoshiDeserialization_defaultsPatternIdToNullAndPreservesWhenPresent() {
        val moshi = Moshi.Builder().build()
        val pageAdapter = moshi.adapter(PageContent::class.java)

        // Legacy page JSON without patternId field must deserialize cleanly with patternId == null
        val legacyJson = """
            {
              "strokes": [
                {
                  "id": "legacy_1",
                  "tool": "FOUNTAIN_PEN",
                  "colorArgb": 4280228889,
                  "baseSize": 5.5,
                  "opacity": 1.0,
                  "isSoftEraser": true,
                  "isSmartShape": false,
                  "points": [
                    {"x": 0.2, "y": 0.3, "pressure": 0.5, "tilt": 0.0, "orientation": 0.0, "timestamp": 100}
                  ]
                }
              ],
              "photos": [],
              "notes": []
            }
        """.trimIndent()

        val legacyPage = pageAdapter.fromJson(legacyJson)
        assertNotNull(legacyPage)
        assertEquals(1, legacyPage!!.strokes.size)
        assertNull("Legacy CanvasStroke without patternId must default to null", legacyPage.strokes[0].patternId)

        // New Roller stroke with patternId must round-trip cleanly
        val rollerStroke = CanvasStroke(
            id = "roller_1",
            tool = BrushTool.ROLLER.name,
            colorArgb = 0xFFC85D3EL,
            baseSize = BrushTool.ROLLER.defaultSize,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.6f, 0f, 0f, 100L),
                StrokePoint(0.8f, 0.5f, 0.6f, 0f, 0f, 200L)
            ),
            patternId = RollerPattern.HALFTONE_GRID.id
        )
        val roundTripped = pageAdapter.fromJson(pageAdapter.toJson(PageContent(strokes = listOf(rollerStroke))))
        assertNotNull(roundTripped)
        assertEquals(1, roundTripped!!.strokes.size)
        assertEquals(BrushTool.ROLLER.name, roundTripped.strokes[0].tool)
        assertEquals(RollerPattern.HALFTONE_GRID.id, roundTripped.strokes[0].patternId)
    }

    @Test
    fun rollerPatterns_allFourGenerateDistinctTexturedTilesAndRenderAlongPath() {
        val targetColor = Color.rgb(200, 93, 62)
        val masks = RollerPattern.entries.associateWith { StrokeRenderer.getRollerPatternAlphaMask(it) }

        // All 4 masks must be distinct
        val entries = RollerPattern.entries
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                assertFalse(
                    "Patterns ${entries[i]} and ${entries[j]} must have distinct procedural masks",
                    masks[entries[i]]!!.contentEquals(masks[entries[j]]!!)
                )
            }
        }

        for (pattern in RollerPattern.entries) {
            val tile = StrokeRenderer.getRollerPatternTileBitmap(pattern, targetColor)
            assertEquals(64, tile.width)
            assertEquals(64, tile.height)

            var opaqueOrStrongCount = 0
            var lowAlphaCount = 0
            for (y in 0 until tile.height) {
                for (x in 0 until tile.width) {
                    val px = tile.getPixel(x, y)
                    val a = Color.alpha(px)
                    if (a >= 140) {
                        opaqueOrStrongCount++
                        assertTrue(
                            "Red channel mismatch for $pattern: expected ~${Color.red(targetColor)}, got ${Color.red(px)}",
                            abs(Color.red(targetColor) - Color.red(px)) <= 2
                        )
                        assertTrue(
                            "Green channel mismatch for $pattern: expected ~${Color.green(targetColor)}, got ${Color.green(px)}",
                            abs(Color.green(targetColor) - Color.green(px)) <= 2
                        )
                        assertTrue(
                            "Blue channel mismatch for $pattern: expected ~${Color.blue(targetColor)}, got ${Color.blue(px)}",
                            abs(Color.blue(targetColor) - Color.blue(px)) <= 2
                        )
                    } else if (a <= 40) {
                        lowAlphaCount++
                    }
                }
            }
            assertTrue("Tile for $pattern must contain textured pigment pixels", opaqueOrStrongCount > 100)
            assertTrue("Tile for $pattern must contain negative-space/valley pixels", lowAlphaCount > 100)

            // Render stroke along horizontal band and verify textured non-empty output
            val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val stroke = CanvasStroke(
                id = "roller_${pattern.id}",
                tool = BrushTool.ROLLER.name,
                colorArgb = targetColor.toLong() or 0xFF000000L,
                baseSize = 48f,
                opacity = 1f,
                points = listOf(
                    StrokePoint(0.15f, 0.5f, 0.6f, 0f, 0f, 100L),
                    StrokePoint(0.50f, 0.5f, 0.6f, 0f, 0f, 150L),
                    StrokePoint(0.85f, 0.5f, 0.6f, 0f, 0f, 200L)
                ),
                patternId = pattern.id
            )
            StrokeRenderer.renderStroke(canvas, stroke, 256f, 256f)

            var bandPigmentCount = 0
            for (y in 118..138) {
                for (x in 60..196) {
                    if (Color.alpha(bmp.getPixel(x, y)) > 80) bandPigmentCount++
                }
            }
            assertTrue("Expected Roller stroke $pattern to render visible pigment pixels", bandPigmentCount > 200)
            assertEquals("Outside stroke must remain transparent", 0, Color.alpha(bmp.getPixel(10, 10)))
            bmp.recycle()
        }
    }

    @Test
    fun rollerLiveWetInkSession_matchesDryInkRenderParity() {
        val w = 256
        val h = 256
        val colorArgb = 0xFF28A994L
        val pts = listOf(
            StrokePoint(0.15f, 0.45f, 0.6f, 0f, 0f, 100L),
            StrokePoint(0.35f, 0.52f, 0.6f, 0f, 0f, 130L),
            StrokePoint(0.60f, 0.48f, 0.6f, 0f, 0f, 160L),
            StrokePoint(0.85f, 0.55f, 0.6f, 0f, 0f, 190L)
        )
        val stroke = CanvasStroke(
            id = "roller_parity",
            tool = BrushTool.ROLLER.name,
            colorArgb = colorArgb,
            baseSize = BrushTool.ROLLER.defaultSize,
            opacity = 1f,
            points = pts,
            patternId = RollerPattern.POLKA_DOTS.id
        )

        val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(Canvas(dryBmp), stroke, w.toFloat(), h.toFloat())

        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.ROLLER,
            colorArgb = colorArgb,
            baseSize = BrushTool.ROLLER.defaultSize,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            patternId = RollerPattern.POLKA_DOTS.id
        )
        val progressive = ArrayList<StrokePoint>(pts.size)
        for (i in pts.indices) {
            progressive.add(pts[i])
            session.appendPoints(wetCanvas, progressive, includeTail = (i == pts.lastIndex))
        }

        var dryNonZero = 0
        var matchingPixels = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dp = dryBmp.getPixel(x, y)
                val wp = wetBmp.getPixel(x, y)
                if (Color.alpha(dp) > 20) {
                    dryNonZero++
                    if (abs(Color.alpha(dp) - Color.alpha(wp)) <= 12 &&
                        abs(Color.red(dp) - Color.red(wp)) <= 12
                    ) {
                        matchingPixels++
                    }
                }
            }
        }
        assertTrue("Expected dry Roller pixels > 100, got $dryNonZero", dryNonZero > 100)
        val parityRatio = matchingPixels.toFloat() / dryNonZero.toFloat()
        assertTrue(
            "Expected live wet-ink Roller to match dry-ink (>= 95%), got ${(parityRatio * 100).toInt()}%",
            parityRatio >= 0.95f
        )

        dryBmp.recycle()
        wetBmp.recycle()
    }

    @Test
    fun rollerLiveWetInkSession_allFourPatternsFoldBackSelfIntersection_matchesDryInkWithoutDoubleDarkening() {
        val w = 256
        val h = 256
        val colorArgb = 0xFFC85D3EL
        // Fold-back self-intersecting stroke: sweeps right across y=0.50, loops back over itself,
        // then cuts across the center again so both segment joins and self-intersections are exercised.
        val pts = listOf(
            StrokePoint(0.18f, 0.50f, 0.6f, 0f, 0f, 100L),
            StrokePoint(0.38f, 0.50f, 0.6f, 0f, 0f, 120L),
            StrokePoint(0.62f, 0.50f, 0.6f, 0f, 0f, 140L),
            StrokePoint(0.82f, 0.50f, 0.6f, 0f, 0f, 160L),
            StrokePoint(0.82f, 0.54f, 0.6f, 0f, 0f, 180L),
            StrokePoint(0.62f, 0.50f, 0.6f, 0f, 0f, 200L),
            StrokePoint(0.38f, 0.50f, 0.6f, 0f, 0f, 220L),
            StrokePoint(0.22f, 0.50f, 0.6f, 0f, 0f, 240L),
            StrokePoint(0.50f, 0.30f, 0.6f, 0f, 0f, 260L),
            StrokePoint(0.50f, 0.70f, 0.6f, 0f, 0f, 280L)
        )

        for (pattern in RollerPattern.entries) {
            val stroke = CanvasStroke(
                id = "roller_foldback_${pattern.id}",
                tool = BrushTool.ROLLER.name,
                colorArgb = colorArgb,
                baseSize = BrushTool.ROLLER.defaultSize,
                opacity = 1.0f,
                points = pts,
                patternId = pattern.id
            )

            val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                StrokeRenderer.renderStroke(Canvas(dryBmp), stroke, w.toFloat(), h.toFloat())

                val wetCanvas = Canvas(wetBmp)
                val session = StrokeRenderer.LiveStrokeSession()
                session.begin(
                    tool = BrushTool.ROLLER,
                    colorArgb = colorArgb,
                    baseSize = BrushTool.ROLLER.defaultSize,
                    opacity = 1.0f,
                    isSmartShape = false,
                    width = w.toFloat(),
                    height = h.toFloat(),
                    patternId = pattern.id
                )
                val progressive = ArrayList<StrokePoint>(pts.size)
                for (i in pts.indices) {
                    progressive.add(pts[i])
                    session.appendPoints(wetCanvas, progressive, includeTail = (i == pts.lastIndex))
                }

                var overlapPigmentPixels = 0
                var maxAlphaDiff = 0
                var maxOverlapAlphaExcess = 0
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val da = Color.alpha(dryBmp.getPixel(x, y))
                        val wa = Color.alpha(wetBmp.getPixel(x, y))
                        val diff = abs(da - wa)
                        if (diff > maxAlphaDiff) maxAlphaDiff = diff
                        // Self-intersection core around (0.38..0.62, 0.46..0.54)
                        if (x in 96..160 && y in 118..138 && da > 20) {
                            overlapPigmentPixels++
                            val excess = wa - da
                            if (excess > maxOverlapAlphaExcess) maxOverlapAlphaExcess = excess
                        }
                    }
                }
                assertTrue(
                    "Expected visible pigment in self-intersection zone for $pattern, got $overlapPigmentPixels",
                    overlapPigmentPixels > 100
                )
                assertTrue(
                    "Wet ink must match dry ink without self-overlap darkening for $pattern (maxAlphaDiff=$maxAlphaDiff)",
                    maxAlphaDiff <= 4
                )
                assertTrue(
                    "Self-intersection zone must not double-darken for $pattern (maxOverlapAlphaExcess=$maxOverlapAlphaExcess)",
                    maxOverlapAlphaExcess <= 2
                )
            } finally {
                dryBmp.recycle()
                wetBmp.recycle()
            }
        }
    }

    @Test
    fun rollerLiveTailPreview_allFourPatterns_clipsCommittedCoverageAtSeamAndOverlap() {
        val w = 256
        val h = 256
        val colorArgb = 0xFF28A994L
        // Points 0..4 establish a forward stroke with an unfinalized live tail at p4;
        // points 5..7 fold back so the live tail overlaps the earlier committed stroke body.
        val forwardPts = listOf(
            StrokePoint(0.16f, 0.50f, 0.6f, 0f, 0f, 100L),
            StrokePoint(0.32f, 0.50f, 0.6f, 0f, 0f, 120L),
            StrokePoint(0.48f, 0.50f, 0.6f, 0f, 0f, 140L),
            StrokePoint(0.64f, 0.50f, 0.6f, 0f, 0f, 160L),
            StrokePoint(0.80f, 0.50f, 0.6f, 0f, 0f, 180L)
        )
        val foldBackPts = forwardPts + listOf(
            StrokePoint(0.76f, 0.52f, 0.6f, 0f, 0f, 200L),
            StrokePoint(0.58f, 0.50f, 0.6f, 0f, 0f, 220L),
            StrokePoint(0.38f, 0.50f, 0.6f, 0f, 0f, 240L)
        )

        for (pattern in RollerPattern.entries) {
            for ((label, pts) in listOf("seam" to forwardPts, "foldback" to foldBackPts)) {
                val stroke = CanvasStroke(
                    id = "roller_tail_${pattern.id}_$label",
                    tool = BrushTool.ROLLER.name,
                    colorArgb = colorArgb,
                    baseSize = BrushTool.ROLLER.defaultSize,
                    opacity = 1.0f,
                    points = pts,
                    patternId = pattern.id
                )

                val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val liveBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    StrokeRenderer.renderStroke(Canvas(dryBmp), stroke, w.toFloat(), h.toFloat())

                    val wetCanvas = Canvas(wetBmp)
                    val session = StrokeRenderer.LiveStrokeSession()
                    session.begin(
                        tool = BrushTool.ROLLER,
                        colorArgb = colorArgb,
                        baseSize = BrushTool.ROLLER.defaultSize,
                        opacity = 1.0f,
                        isSmartShape = false,
                        width = w.toFloat(),
                        height = h.toFloat(),
                        patternId = pattern.id
                    )
                    val progressive = ArrayList<StrokePoint>(pts.size)
                    for (pt in pts) {
                        progressive.add(pt)
                        // Keep includeTail = false to simulate mid-stroke live frame before ACTION_UP
                        session.appendPoints(wetCanvas, progressive, includeTail = false)
                    }

                    // Composite committed wetInkBitmap + live tail preview onto liveBmp
                    val liveCanvas = Canvas(liveBmp)
                    liveCanvas.drawBitmap(wetBmp, 0f, 0f, null)
                    session.drawLiveTailPreview(liveCanvas, progressive, w.toFloat(), h.toFloat())

                    // Verify interior pixels along the stroke & seam/overlap do not double-darken
                    var interiorSampleCount = 0
                    var darkenedPixels = 0
                    var maxAlphaExcess = 0
                    for (y in 122..134) {
                        for (x in 52..196) {
                            val da = Color.alpha(dryBmp.getPixel(x, y))
                            val la = Color.alpha(liveBmp.getPixel(x, y))
                            if (da > 20) {
                                interiorSampleCount++
                                val excess = la - da
                                if (excess > maxAlphaExcess) maxAlphaExcess = excess
                                if (excess > 6) darkenedPixels++
                            }
                        }
                    }
                    assertTrue(
                        "Expected interior pigment pixels for $pattern ($label), got $interiorSampleCount",
                        interiorSampleCount > 100
                    )
                    assertTrue(
                        "Live tail preview must not double-darken $pattern ($label): darkenedPixels=$darkenedPixels/$interiorSampleCount, maxAlphaExcess=$maxAlphaExcess",
                        darkenedPixels <= (interiorSampleCount * 0.02f).toInt().coerceAtLeast(4) && maxAlphaExcess <= 12
                    )
                } finally {
                    dryBmp.recycle()
                    wetBmp.recycle()
                    liveBmp.recycle()
                }
            }
        }
    }

    @Test
    fun rollerLiveWetInkSession_singleTapDot_matchesDryInkForAllPatterns() {
        val w = 256
        val h = 256
        val colorArgb = 0xFFD63E2FL
        val singlePt = listOf(StrokePoint(0.50f, 0.50f, 0.5f, 0f, 0f, 100L))

        for (pattern in RollerPattern.entries) {
            val stroke = CanvasStroke(
                id = "roller_dot_${pattern.id}",
                tool = BrushTool.ROLLER.name,
                colorArgb = colorArgb,
                baseSize = 64f,
                opacity = 1.0f,
                points = singlePt,
                patternId = pattern.id
            )
            val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                StrokeRenderer.renderStroke(Canvas(dryBmp), stroke, w.toFloat(), h.toFloat())
                val session = StrokeRenderer.LiveStrokeSession()
                session.begin(
                    tool = BrushTool.ROLLER,
                    colorArgb = colorArgb,
                    baseSize = 64f,
                    opacity = 1.0f,
                    isSmartShape = false,
                    width = w.toFloat(),
                    height = h.toFloat(),
                    patternId = pattern.id
                )
                session.appendPoints(Canvas(wetBmp), singlePt, includeTail = true)

                var nonZero = 0
                var maxDiff = 0
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val da = Color.alpha(dryBmp.getPixel(x, y))
                        val wa = Color.alpha(wetBmp.getPixel(x, y))
                        if (da > 20) nonZero++
                        val diff = abs(da - wa)
                        if (diff > maxDiff) maxDiff = diff
                    }
                }
                assertTrue("Expected non-empty single dot for $pattern, got $nonZero", nonZero > 40)
                assertTrue("Single dot wet ink must match dry ink for $pattern (maxDiff=$maxDiff)", maxDiff <= 2)
            } finally {
                dryBmp.recycle()
                wetBmp.recycle()
            }
        }
    }

    @Test
    fun spotlightOverlay_dimsOutsideBy55PercentAndClearsOpenStrokeAndClosedLoop() {
        val w = 256
        val h = 256

        // 1. Zero-overhead no-op when empty
        val emptyBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val emptyCanvas = Canvas(emptyBmp)
        emptyCanvas.drawColor(Color.WHITE)
        StrokeRenderer.renderSpotlightOverlay(emptyCanvas, emptyList(), null, width = w.toFloat(), height = h.toFloat())
        assertEquals(Color.WHITE, emptyBmp.getPixel(128, 128))
        emptyBmp.recycle()

        // 2. Open spotlight stroke
        val openStroke = CanvasStroke(
            id = "spot_open",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 64f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.6f, 0f, 0f, 100L),
                StrokePoint(0.5f, 0.5f, 0.6f, 0f, 0f, 150L),
                StrokePoint(0.8f, 0.5f, 0.6f, 0f, 0f, 200L)
            )
        )
        val openBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val openCanvas = Canvas(openBmp)
        openCanvas.drawColor(Color.WHITE)
        StrokeRenderer.renderSpotlightOverlay(openCanvas, listOf(openStroke), width = w.toFloat(), height = h.toFloat())

        val outsideOpen = openBmp.getPixel(16, 16)
        val insideOpen = openBmp.getPixel(128, 128)
        // ~55% black over 255 white -> expected channel ~ 255 * (1 - 140/255) = 115
        assertTrue("Outside spotlight should be dimmed (~115), got R=${Color.red(outsideOpen)}", Color.red(outsideOpen) in 95..135)
        assertTrue("Inside spotlight stroke should be bright (>=240), got R=${Color.red(insideOpen)}", Color.red(insideOpen) >= 240)
        openBmp.recycle()

        // 3. Closed circular loop spotlight -> interior center must also be punched clear!
        val loopPts = (0..16).map { idx ->
            val angle = (idx.toFloat() / 16f) * (2.0 * PI)
            StrokePoint(
                x = (0.5 + cos(angle) * 0.22).toFloat(),
                y = (0.5 + sin(angle) * 0.22).toFloat(),
                pressure = 0.6f,
                timestamp = 100L + idx * 10L
            )
        }
        val loopStroke = CanvasStroke(
            id = "spot_loop",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 36f,
            opacity = 1f,
            points = loopPts
        )
        val loopBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val loopCanvas = Canvas(loopBmp)
        loopCanvas.drawColor(Color.WHITE)
        StrokeRenderer.renderSpotlightOverlay(loopCanvas, listOf(loopStroke), width = w.toFloat(), height = h.toFloat())

        val cornerDimmed = loopBmp.getPixel(12, 12)
        val centerIlluminated = loopBmp.getPixel(128, 128)
        assertTrue("Corner outside loop must be dimmed (~115), got R=${Color.red(cornerDimmed)}", Color.red(cornerDimmed) in 95..135)
        assertTrue("Interior of closed spotlight loop must be illuminated (>=240), got R=${Color.red(centerIlluminated)}", Color.red(centerIlluminated) >= 240)
        loopBmp.recycle()
    }

    @Test
    fun exportEngineAndDrawingSurfaceView_renderSpotlightAndRollerConsistently() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val w = 300
        val h = 400

        val spotlightStroke = CanvasStroke(
            id = "spot_parity",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 80f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.25f, 0.50f, 0.6f, 0f, 0f, 100L),
                StrokePoint(0.50f, 0.50f, 0.6f, 0f, 0f, 150L),
                StrokePoint(0.75f, 0.50f, 0.6f, 0f, 0f, 200L)
            )
        )
        val rollerStroke = CanvasStroke(
            id = "roller_above_spot",
            tool = BrushTool.ROLLER.name,
            colorArgb = 0xFFD63E2FL,
            baseSize = 52f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.20f, 0.22f, 0.6f, 0f, 0f, 210L),
                StrokePoint(0.80f, 0.22f, 0.6f, 0f, 0f, 260L)
            ),
            patternId = RollerPattern.DIAGONAL_STRIPE.id
        )
        val content = PageContent(
            strokes = listOf(spotlightStroke, rollerStroke),
            pageBackgroundArgb = 0xFFFFFFFFL
        )

        val exportedBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )

        val surfaceView = DrawingSurfaceView(context)
        surfaceView.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        surfaceView.layout(0, 0, w, h)
        surfaceView.updateState(
            strokes = content.strokes,
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = content.pageBackgroundArgb,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        surfaceView.draw(Canvas(canvasBmp))

        // 1. Dimmed background outside spotlight must match between ExportEngine and DrawingSurfaceView
        val expCorner = exportedBmp.getPixel(16, 360)
        val cvsCorner = canvasBmp.getPixel(16, 360)
        assertTrue("Exported corner must be dimmed (~115), got R=${Color.red(expCorner)}", Color.red(expCorner) in 95..135)
        assertTrue("Canvas corner must be dimmed (~115), got R=${Color.red(cvsCorner)}", Color.red(cvsCorner) in 95..135)
        assertTrue(
            "Export and canvas dimmed background must match closely (exp=${Color.red(expCorner)}, cvs=${Color.red(cvsCorner)})",
            abs(Color.red(expCorner) - Color.red(cvsCorner)) <= 4
        )

        // 2. Illuminated spotlight center must be bright white in both
        val expCenter = exportedBmp.getPixel(150, 200)
        val cvsCenter = canvasBmp.getPixel(150, 200)
        assertTrue("Exported spotlight center must be illuminated (>=240), got R=${Color.red(expCenter)}", Color.red(expCenter) >= 240)
        assertTrue("Canvas spotlight center must be illuminated (>=240), got R=${Color.red(cvsCenter)}", Color.red(cvsCenter) >= 240)

        // 3. Roller stroke outside spotlight must be dimmed (~55% black) consistently in both ExportEngine and DrawingSurfaceView
        // Original red color is 0xFFD63E2F (R=214, B=47). After ~55% dimming -> R~96, B~21, R-B~75.
        var expDimmedRedCount = 0
        var cvsDimmedRedCount = 0
        var matchingRedPixels = 0
        for (y in 80..96) {
            for (x in 80..220) {
                val ep = exportedBmp.getPixel(x, y)
                val cp = canvasBmp.getPixel(x, y)
                val expIsDimmedRed = Color.red(ep) - Color.blue(ep) > 35 && Color.red(ep) < 160
                val cvsIsDimmedRed = Color.red(cp) - Color.blue(cp) > 35 && Color.red(cp) < 160
                if (expIsDimmedRed) expDimmedRedCount++
                if (cvsIsDimmedRed) cvsDimmedRedCount++
                if (expIsDimmedRed && cvsIsDimmedRed &&
                    abs(Color.red(ep) - Color.red(cp)) <= 8 &&
                    abs(Color.green(ep) - Color.green(cp)) <= 8 &&
                    abs(Color.blue(ep) - Color.blue(cp)) <= 8
                ) {
                    matchingRedPixels++
                }
            }
        }
        assertTrue("Expected dimmed Roller red pixels in ExportEngine, got $expDimmedRedCount", expDimmedRedCount > 150)
        assertTrue("Expected dimmed Roller red pixels in DrawingSurfaceView, got $cvsDimmedRedCount", cvsDimmedRedCount > 150)
        assertTrue("Expected ExportEngine and DrawingSurfaceView dimmed Roller pixels to match, got $matchingRedPixels", matchingRedPixels > 140)

        exportedBmp.recycle()
        canvasBmp.recycle()
    }

    @Test
    fun spotlightOverlay_dimsExistingDryInkOutsideCutoutAndPreservesInside_matchingExportAndCanvas() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val w = 320
        val h = 320

        // Bright red filled/thick ink strokes: one outside spotlight (y=0.20), one inside spotlight (y=0.72)
        val outsideInk = CanvasStroke(
            id = "ink_outside",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFFF2020L,
            baseSize = 36f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.20f, 0.20f, 0.9f, 0f, 0f, 100L),
                StrokePoint(0.50f, 0.20f, 0.9f, 0f, 0f, 150L),
                StrokePoint(0.80f, 0.20f, 0.9f, 0f, 0f, 200L)
            )
        )
        val insideInk = CanvasStroke(
            id = "ink_inside",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFFF2020L,
            baseSize = 36f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.20f, 0.72f, 0.9f, 0f, 0f, 210L),
                StrokePoint(0.50f, 0.72f, 0.9f, 0f, 0f, 260L),
                StrokePoint(0.80f, 0.72f, 0.9f, 0f, 0f, 310L)
            )
        )
        val spotlightStroke = CanvasStroke(
            id = "spot_over_inside",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 110f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.20f, 0.72f, 0.7f, 0f, 0f, 400L),
                StrokePoint(0.50f, 0.72f, 0.7f, 0f, 0f, 450L),
                StrokePoint(0.80f, 0.72f, 0.7f, 0f, 0f, 500L)
            )
        )
        val content = PageContent(
            strokes = listOf(outsideInk, insideInk, spotlightStroke),
            pageBackgroundArgb = 0xFFFFFFFFL
        )

        val exportedBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        val surfaceView = createMeasuredSurfaceView(context, w, h, content.strokes)
        val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        surfaceView.draw(Canvas(canvasBmp))

        val outX = (0.50f * w).toInt()
        val outY = (0.20f * h).toInt()
        val inX = (0.50f * w).toInt()
        val inY = (0.72f * h).toInt()

        val expOut = exportedBmp.getPixel(outX, outY)
        val cvsOut = canvasBmp.getPixel(outX, outY)
        val expIn = exportedBmp.getPixel(inX, inY)
        val cvsIn = canvasBmp.getPixel(inX, inY)

        // Outside ink (R=255) dimmed by 55% black -> expected R ~ 115
        assertTrue("Exported ink outside spotlight must be dimmed (~115), got R=${Color.red(expOut)}", Color.red(expOut) in 95..140)
        assertTrue("Canvas ink outside spotlight must be dimmed (~115), got R=${Color.red(cvsOut)}", Color.red(cvsOut) in 95..140)
        assertTrue(
            "Export and canvas dimmed ink must match closely (exp=${Color.red(expOut)}, cvs=${Color.red(cvsOut)})",
            abs(Color.red(expOut) - Color.red(cvsOut)) <= 4
        )

        // Inside ink must retain vivid red (R >= 230)
        assertTrue("Exported ink inside spotlight must keep vivid red (>=230), got R=${Color.red(expIn)}", Color.red(expIn) >= 230)
        assertTrue("Canvas ink inside spotlight must keep vivid red (>=230), got R=${Color.red(cvsIn)}", Color.red(cvsIn) >= 230)

        // Eyedropper sampling must also see dimmed ink outside and vivid ink inside
        val sampledOut = surfaceView.sampleCompositedColorAt(outX.toFloat(), outY.toFloat())
        val sampledIn = surfaceView.sampleCompositedColorAt(inX.toFloat(), inY.toFloat())
        assertTrue("Eyedropper outside spotlight must sample dimmed ink (~115), got R=${Color.red(sampledOut)}", Color.red(sampledOut) in 95..140)
        assertTrue("Eyedropper inside spotlight must sample vivid ink (>=230), got R=${Color.red(sampledIn)}", Color.red(sampledIn) >= 230)

        exportedBmp.recycle()
        canvasBmp.recycle()
    }

    @Test
    fun spotlightOverlay_chronologicalEraserRestoresDimMask_supportsUndoAndNoDoubleDarkening() {
        val w = 300
        val h = 300

        // Wide horizontal spotlight across middle (y=0.50)
        val spotlight1 = CanvasStroke(
            id = "spot_1",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 110f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.15f, 0.50f, 0.6f, 0f, 0f, 100L),
                StrokePoint(0.50f, 0.50f, 0.6f, 0f, 0f, 150L),
                StrokePoint(0.85f, 0.50f, 0.6f, 0f, 0f, 200L)
            )
        )
        // Vertical hard spotlight mask-restore cutting through spotlight at x=0.50 AND extending into already-dimmed exterior (y=0.10..0.90)
        val hardEraser = CanvasStroke(
            id = "eraser_hard",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 48f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.50f, 0.10f, 0.8f, 0f, 0f, 300L),
                StrokePoint(0.50f, 0.50f, 0.8f, 0f, 0f, 350L),
                StrokePoint(0.50f, 0.90f, 0.8f, 0f, 0f, 400L)
            ),
            spotlightEraseMask = true
        )
        // Soft spotlight mask-restore cutting through spotlight at x=0.70
        val softEraser = CanvasStroke(
            id = "eraser_soft",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 48f,
            opacity = 1f,
            isSoftEraser = true,
            points = listOf(
                StrokePoint(0.70f, 0.30f, 0.8f, 0f, 0f, 450L),
                StrokePoint(0.70f, 0.70f, 0.8f, 0f, 0f, 500L)
            ),
            spotlightEraseMask = true
        )

        // 1. Render [spotlight1, hardEraser, softEraser]
        val erasedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(erasedBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(
                canvas = this,
                spotlightStrokes = listOf(spotlight1, hardEraser, softEraser),
                width = w.toFloat(),
                height = h.toFloat()
            )
        }

        // Untouched spotlight region at (0.28, 0.50) remains bright
        val untouchedSpot = erasedBmp.getPixel((0.28f * w).toInt(), (0.50f * h).toInt())
        assertTrue("Untouched spotlight must stay illuminated (>=240), got R=${Color.red(untouchedSpot)}", Color.red(untouchedSpot) >= 240)

        // Hard-erased center at (0.50, 0.50) must be restored to ~55% dimmed (~115)
        val hardErasedCenter = erasedBmp.getPixel((0.50f * w).toInt(), (0.50f * h).toInt())
        assertTrue("Hard eraser must restore 55% dim mask (~115), got R=${Color.red(hardErasedCenter)}", Color.red(hardErasedCenter) in 95..135)

        // Soft-erased center at (0.70, 0.50) must also be restored to ~55% dimmed (~115)
        val softErasedCenter = erasedBmp.getPixel((0.70f * w).toInt(), (0.50f * h).toInt())
        assertTrue("Soft eraser center must restore 55% dim mask (~115), got R=${Color.red(softErasedCenter)}", Color.red(softErasedCenter) in 95..135)

        // Eraser overlapping ALREADY-dimmed exterior at (0.50, 0.15) must NOT double-darken (must stay ~115, not ~52)
        val exteriorOverlap = erasedBmp.getPixel((0.50f * w).toInt(), (0.15f * h).toInt())
        val untouchedCorner = erasedBmp.getPixel(15, 15)
        assertTrue(
            "Eraser over already-dimmed exterior must match baseline dim (~${Color.red(untouchedCorner)}), got R=${Color.red(exteriorOverlap)}",
            abs(Color.red(exteriorOverlap) - Color.red(untouchedCorner)) <= 4
        )
        erasedBmp.recycle()

        // 2. Undo eraser (remove eraser strokes) -> spotlight center (0.50, 0.50) is fully illuminated again
        val undoneBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(undoneBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(
                canvas = this,
                spotlightStrokes = listOf(spotlight1),
                width = w.toFloat(),
                height = h.toFloat()
            )
        }
        val restoredSpot = undoneBmp.getPixel((0.50f * w).toInt(), (0.50f * h).toInt())
        assertTrue("Undoing eraser must fully restore spotlight illumination (>=240), got R=${Color.red(restoredSpot)}", Color.red(restoredSpot) >= 240)
        undoneBmp.recycle()

        // 3. Subsequent spotlight drawn AFTER eraser re-illuminates the erased spot
        val spotlight2 = CanvasStroke(
            id = "spot_2",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 70f,
            opacity = 1f,
            points = listOf(StrokePoint(0.50f, 0.50f, 0.7f, 0f, 0f, 600L))
        )
        val reLitBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(reLitBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(
                canvas = this,
                spotlightStrokes = listOf(spotlight1, hardEraser, spotlight2),
                width = w.toFloat(),
                height = h.toFloat()
            )
        }
        val reLitCenter = reLitBmp.getPixel((0.50f * w).toInt(), (0.50f * h).toInt())
        assertTrue("Subsequent spotlight after eraser must re-illuminate (>=240), got R=${Color.red(reLitCenter)}", Color.red(reLitCenter) >= 240)
        reLitBmp.recycle()
    }

    @Test
    fun drawingSurfaceView_liveEraserPreviewOnSpotlight_matchesCommittedResultWithoutJump() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val w = 320
        val h = 320

        val spotlightStroke = CanvasStroke(
            id = "spot_live_eraser",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 130f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.20f, 0.50f, 0.7f, 0f, 0f, 100L),
                StrokePoint(0.50f, 0.50f, 0.7f, 0f, 0f, 150L),
                StrokePoint(0.80f, 0.50f, 0.7f, 0f, 0f, 200L)
            )
        )
        val initialStrokes = listOf(spotlightStroke)
        SpotlightModeSelection.select(SpotlightMode.RESTORE_DIM)
        val surfaceView = createMeasuredSurfaceView(
            context = context,
            w = w,
            h = h,
            strokes = initialStrokes,
            tool = BrushTool.SPOTLIGHT,
            eraserSoftness = EraserSoftness.HARD
        )

        var committedRestore: CanvasStroke? = null
        surfaceView.onStrokeCompleted = { committedRestore = it }

        val t0 = SystemClock.uptimeMillis()
        val e0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 0.50f * w, 0.25f * h, 0)
        val e1 = MotionEvent.obtain(t0, t0 + 16, MotionEvent.ACTION_MOVE, 0.50f * w, 0.50f * h, 0)
        val e2 = MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_MOVE, 0.50f * w, 0.75f * h, 0)
        val liveBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val committedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var exportedBmp: Bitmap? = null
        try {
            surfaceView.onTouchEvent(e0)
            surfaceView.onTouchEvent(e1)
            surfaceView.onTouchEvent(e2)

            // Capture live preview while pen is still down
            surfaceView.draw(Canvas(liveBmp))

            // Lift pen to commit the spotlight restore-dim stroke
            val e3 = MotionEvent.obtain(t0, t0 + 48, MotionEvent.ACTION_UP, 0.50f * w, 0.75f * h, 0)
            surfaceView.onTouchEvent(e3)
            listOf(e0, e1, e2, e3).forEach { it.recycle() }

            assertNotNull("Expected spotlight restore-dim stroke to be committed", committedRestore)
            assertEquals(BrushTool.SPOTLIGHT.name, committedRestore!!.tool)
            assertTrue("Expected spotlightEraseMask == true", committedRestore!!.spotlightEraseMask)

            val finalStrokes = initialStrokes + committedRestore!!
            surfaceView.updateState(
                strokes = finalStrokes,
                photos = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = 0xFFFFFFFFL,
                tool = BrushTool.SPOTLIGHT,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )

            surfaceView.draw(Canvas(committedBmp))
            exportedBmp = ExportEngine.renderPageToBitmap(
                context = context,
                content = PageContent(strokes = finalStrokes, pageBackgroundArgb = 0xFFFFFFFFL),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                transparentBackground = false,
                width = w,
                height = h
            )

            val centerX = (0.50f * w).toInt()
            val centerY = (0.50f * h).toInt()
            val liveCenter = liveBmp.getPixel(centerX, centerY)
            val committedCenter = committedBmp.getPixel(centerX, centerY)
            val exportedCenter = exportedBmp.getPixel(centerX, centerY)

            assertTrue("Live spotlight restore preview must restore dim mask (~115), got R=${Color.red(liveCenter)}", Color.red(liveCenter) in 95..135)
            assertTrue("Committed spotlight restore must keep dim mask (~115), got R=${Color.red(committedCenter)}", Color.red(committedCenter) in 95..135)
            assertTrue(
                "Live preview and committed result must match with zero jump (live=${Color.red(liveCenter)}, committed=${Color.red(committedCenter)})",
                abs(Color.red(liveCenter) - Color.red(committedCenter)) <= 4
            )
            assertTrue(
                "Committed canvas and ExportEngine must match pixel-for-pixel (committed=${Color.red(committedCenter)}, exported=${Color.red(exportedCenter)})",
                abs(Color.red(committedCenter) - Color.red(exportedCenter)) <= 4
            )
        } finally {
            SpotlightModeSelection.resetForTest()
            liveBmp.recycle()
            committedBmp.recycle()
            exportedBmp?.recycle()
        }
    }

    @Test
    fun spotlightOverlay_zeroSaveLayerOverheadWhenNoSpotlightStrokesExist() {
        val w = 200
        val h = 200
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var saveLayerCalls = 0
        val trackingCanvas = object : Canvas(bmp) {
            override fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: android.graphics.Paint?): Int {
                saveLayerCalls++
                return super.saveLayer(left, top, right, bottom, paint)
            }

            override fun saveLayer(bounds: RectF?, paint: android.graphics.Paint?): Int {
                saveLayerCalls++
                return super.saveLayer(bounds, paint)
            }
        }

        val penStroke = CanvasStroke(
            id = "pen_only",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            opacity = 1f,
            points = listOf(StrokePoint(0.2f, 0.2f, 0.5f, 0f, 0f, 100L), StrokePoint(0.8f, 0.8f, 0.5f, 0f, 0f, 200L))
        )
        val eraserStroke = CanvasStroke(
            id = "eraser_only",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 24f,
            opacity = 1f,
            points = listOf(StrokePoint(0.3f, 0.3f, 0.5f, 0f, 0f, 300L), StrokePoint(0.7f, 0.7f, 0.5f, 0f, 0f, 400L))
        )

        // No spotlight strokes + no live points -> zero saveLayer
        StrokeRenderer.renderSpotlightOverlay(
            canvas = trackingCanvas,
            spotlightStrokes = listOf(penStroke, eraserStroke),
            livePoints = null,
            width = w.toFloat(),
            height = h.toFloat()
        )
        assertEquals("Expected zero saveLayer calls without spotlight strokes", 0, saveLayerCalls)

        // No spotlight strokes + live ERASER points -> still zero saveLayer
        StrokeRenderer.renderSpotlightOverlay(
            canvas = trackingCanvas,
            spotlightStrokes = listOf(penStroke, eraserStroke),
            livePoints = listOf(StrokePoint(0.4f, 0.4f, 0.6f, 0f, 0f, 500L), StrokePoint(0.6f, 0.6f, 0.6f, 0f, 0f, 550L)),
            liveBaseSize = BrushTool.ERASER.defaultSize,
            width = w.toFloat(),
            height = h.toFloat(),
            liveTool = BrushTool.ERASER,
            liveIsSoftEraser = true
        )
        assertEquals("Expected zero saveLayer calls for live eraser when page has no spotlight", 0, saveLayerCalls)

        bmp.recycle()
    }

    @Test
    fun exportEngine_transparentPngSkipsSpotlightDimmingOverlayAndKeepsUncoveredAlphaZero() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val w = 300
        val h = 300

        val inkStroke = CanvasStroke(
            id = "ink_visible",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD63E2FL,
            baseSize = 32f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.25f, 0.25f, 0.8f, 0f, 0f, 100L),
                StrokePoint(0.75f, 0.25f, 0.8f, 0f, 0f, 200L)
            )
        )
        val spotlightStroke = CanvasStroke(
            id = "spot_center",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 90f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.30f, 0.70f, 0.6f, 0f, 0f, 300L),
                StrokePoint(0.70f, 0.70f, 0.6f, 0f, 0f, 400L)
            )
        )
        val content = PageContent(
            strokes = listOf(inkStroke, spotlightStroke),
            pageBackgroundArgb = 0xFFFFFFFFL
        )

        val transparentBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = w,
            height = h
        )
        val opaqueBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            // Uncovered corner outside both ink and spotlight must have alpha == 0 on transparent PNG
            val uncoveredCorner = transparentBmp.getPixel(16, 280)
            assertEquals(
                "Uncovered area on transparent PNG with spotlight must remain fully transparent (alpha == 0)",
                0,
                Color.alpha(uncoveredCorner)
            )
            // Inside spotlight region with no ink must also have alpha == 0 on transparent PNG
            val uncoveredSpotlight = transparentBmp.getPixel(150, 210)
            assertEquals(
                "Empty spotlight area on transparent PNG must remain alpha == 0",
                0,
                Color.alpha(uncoveredSpotlight)
            )
            // Ink stroke remains visible and undimmed on transparent PNG
            val inkPixel = transparentBmp.getPixel(150, 75)
            assertTrue("Ink stroke must remain opaque on transparent PNG", Color.alpha(inkPixel) > 200)
            assertTrue("Ink stroke must not be dimmed on transparent PNG, got R=${Color.red(inkPixel)}", Color.red(inkPixel) > 190)

            // Non-transparent export must preserve existing 55% black spotlight dimming behavior
            val opaqueCorner = opaqueBmp.getPixel(16, 280)
            assertTrue(
                "Non-transparent export must preserve 55% spotlight dimming (~115), got R=${Color.red(opaqueCorner)}",
                Color.red(opaqueCorner) in 95..135
            )
        } finally {
            transparentBmp.recycle()
            opaqueBmp.recycle()
        }
    }

    private fun createMeasuredSurfaceView(
        context: Context,
        w: Int,
        h: Int,
        strokes: List<CanvasStroke>,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        eraserSoftness: EraserSoftness = EraserSoftness.SOFT
    ): DrawingSurfaceView {
        val surfaceView = DrawingSurfaceView(context)
        surfaceView.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        surfaceView.layout(0, 0, w, h)
        surfaceView.updateState(
            strokes = strokes,
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = eraserSoftness,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        return surfaceView
    }
}
