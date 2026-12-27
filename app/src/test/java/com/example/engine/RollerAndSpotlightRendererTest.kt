package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.DrawingSurfaceView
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

        // 3. Roller stroke drawn above spotlight overlay must show vivid red-tinted pixels in both
        var expRedCount = 0
        var cvsRedCount = 0
        for (y in 80..96) {
            for (x in 80..220) {
                val ep = exportedBmp.getPixel(x, y)
                val cp = canvasBmp.getPixel(x, y)
                if (Color.red(ep) - Color.blue(ep) > 80) expRedCount++
                if (Color.red(cp) - Color.blue(cp) > 80) cvsRedCount++
            }
        }
        assertTrue("Expected Roller red stripe pixels in ExportEngine, got $expRedCount", expRedCount > 150)
        assertTrue("Expected Roller red stripe pixels in DrawingSurfaceView, got $cvsRedCount", cvsRedCount > 150)

        exportedBmp.recycle()
        canvasBmp.recycle()
    }
}
