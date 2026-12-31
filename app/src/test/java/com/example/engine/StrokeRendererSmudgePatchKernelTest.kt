package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrokeRendererSmudgePatchKernelTest {

    private class SimulatedHardwareCanvas(bitmap: Bitmap) : Canvas(bitmap) {
        override fun isHardwareAccelerated(): Boolean = true
    }

    private fun createTwoColorHardEdgeBitmap(width: Int = 256, height: Int = 256): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRect(0f, 0f, width * 0.5f, height.toFloat(), Paint().apply {
            color = Color.argb(255, 220, 40, 30)
        })
        c.drawRect(width * 0.5f, 0f, width.toFloat(), height.toFloat(), Paint().apply {
            color = Color.argb(255, 30, 110, 210)
        })
        return bmp
    }

    @Test
    fun twoColorHardEdge_perpendicularSmudgePushesAndDissolvesSharpBoundary() {
        val w = 256
        val h = 256
        val bmp = createTwoColorHardEdgeBitmap(w, h)
        val beforeJumpR = abs(Color.red(bmp.getPixel(127, 128)) - Color.red(bmp.getPixel(128, 128)))
        assertEquals("Precondition: sharp 1px hard edge jump", 190, beforeJumpR)

        val pts = List(22) { i ->
            StrokePoint(
                x = 0.25f + i * 0.025f,
                y = 0.5f,
                pressure = 0.8f,
                timestamp = 1000L + i * 12L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_cross_edge",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 44f,
            points = pts
        )
        StrokeRenderer.renderStroke(Canvas(bmp), stroke, w.toFloat(), h.toFloat(), bmp)

        // 1. Original 1px sharp boundary jump at x=127..128 must be dissolved
        val afterJumpR = abs(Color.red(bmp.getPixel(127, 128)) - Color.red(bmp.getPixel(128, 128)))
        val afterJumpB = abs(Color.blue(bmp.getPixel(127, 128)) - Color.blue(bmp.getPixel(128, 128)))
        assertTrue(
            "Expected hard edge R-jump to dissolve dramatically (was $beforeJumpR, got $afterJumpR)",
            afterJumpR < 45
        )
        assertTrue(
            "Expected hard edge B-jump to dissolve dramatically (was 180, got $afterJumpB)",
            afterJumpB < 45
        )

        // 2. Red pigment must be pushed directionally across x=128 into the blue zone
        val pushedRedAt136 = Color.red(bmp.getPixel(136, 128))
        assertTrue(
            "Expected red pigment pushed past boundary into x=136 (original R=30, got $pushedRedAt136)",
            pushedRedAt136 > 100
        )

        // 3. Multi-color gradient: distinct intermediate blended values across the transition zone
        val distinctIntermediateR = (120..168)
            .map { x -> Color.red(bmp.getPixel(x, 128)) }
            .filter { r -> r in 55..195 }
            .distinct()
        assertTrue(
            "Expected smooth multi-step gradient across boundary, found ${distinctIntermediateR.size} distinct levels",
            distinctIntermediateR.size >= 6
        )

        bmp.recycle()
    }

    @Test
    fun twoColorHardEdge_parallelSmudgeAlongBoundarySoftensEdge() {
        val w = 256
        val h = 256
        val bmp = createTwoColorHardEdgeBitmap(w, h)

        val pts = List(20) { i ->
            StrokePoint(
                x = 0.5f,
                y = 0.20f + i * 0.03f,
                pressure = 0.8f,
                timestamp = 1000L + i * 12L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_parallel_edge",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 44f,
            points = pts
        )
        StrokeRenderer.renderStroke(Canvas(bmp), stroke, w.toFloat(), h.toFloat(), bmp)

        val afterJumpR = abs(Color.red(bmp.getPixel(127, 128)) - Color.red(bmp.getPixel(128, 128)))
        assertTrue(
            "Expected parallel smudge along boundary to soften sharp 1px jump (got $afterJumpR)",
            afterJumpR < 50
        )
        // Left side near seam picks up blue, right side near seam picks up red (symmetric across x=127.5)
        val leftNearSeamBlue = Color.blue(bmp.getPixel(126, 128))
        val rightNearSeamRed = Color.red(bmp.getPixel(129, 128))
        assertTrue("Expected left side of seam to blend blue ($leftNearSeamBlue > 55)", leftNearSeamBlue > 55)
        assertTrue("Expected right side of seam to blend red ($rightNearSeamRed > 55)", rightNearSeamRed > 55)

        bmp.recycle()
    }

    @Test
    fun blankPaperSmudge_decaysSmoothlyWithDistanceAndRadialFeatheringWithoutBlackBleed() {
        val w = 256
        val h = 256
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        Canvas(bmp).drawRect(0f, 0f, 96f, h.toFloat(), Paint().apply {
            color = Color.argb(240, 220, 90, 30)
        })

        val pts = List(24) { i ->
            StrokePoint(
                x = 0.18f + i * 0.03f,
                y = 0.5f,
                pressure = 0.75f,
                timestamp = 1000L + i * 10L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_blank_tail",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 36f,
            points = pts
        )
        StrokeRenderer.renderStroke(Canvas(bmp), stroke, w.toFloat(), h.toFloat(), bmp)

        val nearAlpha = Color.alpha(bmp.getPixel(108, 128))
        val midAlpha = Color.alpha(bmp.getPixel(148, 128))
        val farAlpha = Color.alpha(bmp.getPixel(220, 128))
        assertTrue(
            "Expected monotonic distance decay into blank paper (near=$nearAlpha > mid=$midAlpha > far=$farAlpha)",
            nearAlpha > midAlpha && midAlpha > farAlpha
        )
        assertTrue("Expected strong near-edge tail pigment ($nearAlpha > 80)", nearAlpha > 80)

        // Verify hue preservation without black/dark bleed in premultiplied tail
        val tailPixel = bmp.getPixel(112, 128)
        assertTrue("Expected visible tail pixel at x=112", Color.alpha(tailPixel) > 40)
        assertTrue("Expected no dark bleed in R channel (${Color.red(tailPixel)})", Color.red(tailPixel) > 180)
        assertTrue("Expected clean B channel (${Color.blue(tailPixel)})", Color.blue(tailPixel) < 60)

        // Verify radial feathering perpendicular to stroke direction (center > mid-rim > outer-rim)
        val centerYAlpha = Color.alpha(bmp.getPixel(112, 128))
        val midRimYAlpha = Color.alpha(bmp.getPixel(112, 134))
        val outerRimYAlpha = Color.alpha(bmp.getPixel(112, 140))
        assertTrue(
            "Expected smooth radial feathering from center ($centerYAlpha) > midRim ($midRimYAlpha) > outerRim ($outerRimYAlpha)",
            centerYAlpha > midRimYAlpha && midRimYAlpha > outerRimYAlpha
        )

        bmp.recycle()
    }

    @Test
    fun dryReplayAndLiveWetInk_compositeParityHasZeroLiftUpJump() {
        val w = 256
        val h = 256
        val seedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        seedBmp.eraseColor(Color.TRANSPARENT)
        val seedCanvas = Canvas(seedBmp)
        // Two-color hard edge on left/center + blank paper on right
        seedCanvas.drawRect(0f, 0f, 96f, h.toFloat(), Paint().apply { color = Color.argb(255, 220, 40, 30) })
        seedCanvas.drawRect(96f, 0f, 168f, h.toFloat(), Paint().apply { color = Color.argb(255, 30, 110, 210) })

        val pts = List(22) { i ->
            StrokePoint(
                x = 0.20f + i * 0.032f,
                y = 0.5f,
                pressure = 0.72f,
                timestamp = 1000L + i * 10L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_parity",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 36f,
            points = pts
        )

        // 1. Dry-ink replay onto copy of seedBmp
        val dryBmp = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        StrokeRenderer.renderStroke(Canvas(dryBmp), stroke, w.toFloat(), h.toFloat(), dryBmp)

        // 2. Live wet-ink onto separate transparent wetBmp, then SRC_OVER composited onto seedBmp
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.SMUDGE, 0xFF000000L, 36f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>(pts.size)
        for (pt in pts) {
            active.add(pt)
            session.appendPoints(wetCanvas, active, seedBmp, includeTail = (active.size == pts.size))
        }
        val liveComposited = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(liveComposited).drawBitmap(wetBmp, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // Verify parity across the two-color seam (x=96) AND blank region (x=185)
        var maxChannelDiff = 0
        for (y in 116..140) {
            for (x in 52..220) {
                val dPx = dryBmp.getPixel(x, y)
                val lPx = liveComposited.getPixel(x, y)
                val diffA = abs(Color.alpha(dPx) - Color.alpha(lPx))
                val diffR = abs(Color.red(dPx) - Color.red(lPx))
                val diffG = abs(Color.green(dPx) - Color.green(lPx))
                val diffB = abs(Color.blue(dPx) - Color.blue(lPx))
                val localMax = maxOf(diffA, diffR, diffG, diffB)
                if (localMax > maxChannelDiff) maxChannelDiff = localMax
            }
        }
        assertTrue(
            "Expected live composited smudge to match dry-ink replay closely (maxChannelDiff=$maxChannelDiff)",
            maxChannelDiff <= 4
        )

        seedBmp.recycle()
        dryBmp.recycle()
        wetBmp.recycle()
        liveComposited.recycle()
    }

    @Test
    fun api26HardwareAcceleratedFallback_neverUsesBlurMaskFilterAndKeepsFeatheredEdges() {
        val w = 256
        val h = 256
        val seedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        seedBmp.eraseColor(Color.TRANSPARENT)
        Canvas(seedBmp).drawRect(0f, 0f, 96f, h.toFloat(), Paint().apply {
            color = Color.argb(245, 40, 120, 220)
        })

        val pts = List(16) { i ->
            StrokePoint(
                x = 0.22f + i * 0.03f,
                y = 0.5f,
                pressure = 0.75f,
                timestamp = 1000L + i * 10L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_api26_hw",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 36f,
            points = pts
        )

        val hwBmp = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        val hwCanvas = SimulatedHardwareCanvas(hwBmp)
        assertFalse(
            "Simulated API 26 hardware canvas must report BlurMaskFilter unsupported",
            StrokeRenderer.isBlurMaskFilterSupported(hwCanvas, sdkInt = 26)
        )
        StrokeRenderer.renderStroke(hwCanvas, stroke, w.toFloat(), h.toFloat(), hwBmp)

        val swBmp = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        StrokeRenderer.renderStroke(Canvas(swBmp), stroke, w.toFloat(), h.toFloat(), swBmp)

        // Live session stampPaint must never attach a BlurMaskFilter
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.SMUDGE, 0xFF000000L, 36f, 1f, false, w.toFloat(), h.toFloat())
        assertNull("Smudge stampPaint must never use BlurMaskFilter", session.smudgePatchKernel.stampPaint.maskFilter)
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val hwWetCanvas = SimulatedHardwareCanvas(wetBmp)
        session.appendPoints(hwWetCanvas, pts, seedBmp, includeTail = true)
        assertNull("Smudge stampPaint must remain BlurMaskFilter-free after rendering", session.smudgePatchKernel.stampPaint.maskFilter)

        // Hardware-simulated API 26 output must match software output and preserve smooth feathered edges
        assertEquals(swBmp.getPixel(112, 128), hwBmp.getPixel(112, 128))
        val centerAlpha = Color.alpha(hwBmp.getPixel(112, 128))
        val midRimAlpha = Color.alpha(hwBmp.getPixel(112, 134))
        val outerRimAlpha = Color.alpha(hwBmp.getPixel(112, 140))
        assertTrue(
            "Expected smooth feathered edge on API 26 hardware canvas (center=$centerAlpha > mid=$midRimAlpha > outer=$outerRimAlpha)",
            centerAlpha > midRimAlpha && midRimAlpha > outerRimAlpha
        )

        seedBmp.recycle()
        hwBmp.recycle()
        swBmp.recycle()
        wetBmp.recycle()
    }

    @Test
    fun liveSessionBufferReuse_reusesStampBitmapAcrossFramesAndResets() {
        val w = 256
        val h = 256
        val sourceInk = createTwoColorHardEdgeBitmap(w, h)
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        session.begin(BrushTool.SMUDGE, 0xFF000000L, 28f, 1f, false, w.toFloat(), h.toFloat())
        val initialBitmapRef = session.smudgePatchKernel.stampBitmap

        val active = ArrayList<StrokePoint>(30)
        for (i in 0 until 30) {
            active.add(StrokePoint(0.2f + i * 0.02f, 0.5f, 0.7f, timestamp = 1000L + i * 10L))
            session.appendPoints(wetCanvas, active, sourceInk)
            assertSame(
                "stampBitmap must be reused across ACTION_MOVE frames",
                initialBitmapRef,
                session.smudgePatchKernel.stampBitmap
            )
        }
        assertEquals(28, session.totalSegmentsProcessed)

        // Re-beginning another smudge stroke must continue reusing the same pre-allocated bitmap
        session.begin(BrushTool.SMUDGE, 0xFF000000L, 42f, 1f, false, w.toFloat(), h.toFloat())
        assertSame(
            "stampBitmap must be reused across consecutive smudge strokes",
            initialBitmapRef,
            session.smudgePatchKernel.stampBitmap
        )

        sourceInk.recycle()
        wetBmp.recycle()

        val dumpPath = System.getProperty("smudge.dump.preview")
        if (!dumpPath.isNullOrBlank()) {
            dumpVisualVerificationSheet(dumpPath)
        }
    }

    @Test
    fun blankPaperDraggedIntoOpaqueEdge_thinsAlphaAndFeathersSmoothlyInward() {
        val w = 256
        val h = 256
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        Canvas(bmp).drawRect(128f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            color = Color.argb(255, 220, 40, 30)
        })
        assertEquals("Precondition: left of edge is blank", 0, Color.alpha(bmp.getPixel(127, 128)))
        assertEquals("Precondition: right of edge is opaque", 255, Color.alpha(bmp.getPixel(128, 128)))

        // Start in blank paper (x=0.22) and push inward into the opaque red block (x=0.66)
        val pts = List(22) { i ->
            StrokePoint(
                x = 0.22f + i * 0.021f,
                y = 0.5f,
                pressure = 0.85f,
                timestamp = 1000L + i * 12L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_blank_into_red",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 48f,
            points = pts
        )
        StrokeRenderer.renderStroke(
            canvas = Canvas(bmp),
            stroke = stroke,
            width = w.toFloat(),
            height = h.toFloat(),
            sourceInkBitmap = bmp,
            paperGrainEnabled = false
        )

        val edgeAlpha = Color.alpha(bmp.getPixel(128, 128))
        val midAlpha = Color.alpha(bmp.getPixel(142, 128))
        val deepAlpha = Color.alpha(bmp.getPixel(190, 128))
        assertTrue(
            "Dragging from blank paper into opaque edge must significantly reduce edge alpha (was 255, got $edgeAlpha)",
            edgeAlpha < 170
        )
        assertTrue(
            "Expected smooth inward alpha gradient from thinned edge ($edgeAlpha) < mid ($midAlpha) < deep ($deepAlpha)",
            edgeAlpha < midAlpha && midAlpha < deepAlpha
        )
        val distinctAlphaLevels = (124..168)
            .map { x -> Color.alpha(bmp.getPixel(x, 128)) }
            .filter { a -> a in 15..245 }
            .distinct()
        assertTrue(
            "Expected smooth multi-step alpha feather across boundary, found ${distinctAlphaLevels.size} levels",
            distinctAlphaLevels.size >= 6
        )

        // Hue of thinned pixels must remain pure red without dark/black premultiply halo
        val thinnedPx = bmp.getPixel(132, 128)
        assertTrue("Expected visible thinned red pixel at x=132", Color.alpha(thinnedPx) > 20)
        assertTrue("Expected clean red channel (${Color.red(thinnedPx)})", Color.red(thinnedPx) > 195)
        assertTrue("Expected clean green channel (${Color.green(thinnedPx)})", Color.green(thinnedPx) < 60)
        assertTrue("Expected clean blue channel (${Color.blue(thinnedPx)})", Color.blue(thinnedPx) < 50)

        bmp.recycle()
    }

    @Test
    fun singleStrokeMultiPassCircularRubbing_progressivelyConvergesColorVarianceBetterThanSinglePass() {
        val w = 256
        val h = 256

        fun buildOscillatingSeamStroke(id: String, halfCycles: Int): CanvasStroke {
            val pts = ArrayList<StrokePoint>()
            var ts = 1000L
            val stepsPerHalf = 14
            for (cycle in 0 until halfCycles) {
                val forward = (cycle % 2 == 0)
                val xStart = if (forward) 0.34f else 0.66f
                val xEnd = if (forward) 0.66f else 0.34f
                val yOffset = if (forward) -0.015f else 0.015f
                val startIdx = if (cycle == 0) 0 else 1
                for (s in startIdx..stepsPerHalf) {
                    val t = s.toFloat() / stepsPerHalf
                    val arcY = 0.50f + yOffset * kotlin.math.sin(t * kotlin.math.PI).toFloat()
                    pts.add(
                        StrokePoint(
                            x = xStart + (xEnd - xStart) * t,
                            y = arcY,
                            pressure = 0.80f,
                            timestamp = ts
                        )
                    )
                    ts += 12L
                }
            }
            return CanvasStroke(
                id = id,
                tool = BrushTool.SMUDGE.name,
                colorArgb = 0xFF000000L,
                baseSize = 48f,
                points = pts
            )
        }

        fun redVarianceAcrossSeam(bmp: Bitmap): Double {
            val reds = (112..144).map { x -> Color.red(bmp.getPixel(x, 128)).toDouble() }
            val mean = reds.average()
            return reds.map { (it - mean) * (it - mean) }.average()
        }

        val singlePassBmp = createTwoColorHardEdgeBitmap(w, h)
        val twoPassBmp = createTwoColorHardEdgeBitmap(w, h)
        val multiPassBmp = createTwoColorHardEdgeBitmap(w, h)
        try {
            StrokeRenderer.renderStroke(
                Canvas(singlePassBmp),
                buildOscillatingSeamStroke("smudge_1pass", halfCycles = 1),
                w.toFloat(),
                h.toFloat(),
                singlePassBmp,
                paperGrainEnabled = false
            )
            StrokeRenderer.renderStroke(
                Canvas(twoPassBmp),
                buildOscillatingSeamStroke("smudge_2pass", halfCycles = 2),
                w.toFloat(),
                h.toFloat(),
                twoPassBmp,
                paperGrainEnabled = false
            )
            StrokeRenderer.renderStroke(
                Canvas(multiPassBmp),
                buildOscillatingSeamStroke("smudge_6pass", halfCycles = 6),
                w.toFloat(),
                h.toFloat(),
                multiPassBmp,
                paperGrainEnabled = false
            )

            val var1 = redVarianceAcrossSeam(singlePassBmp)
            val var2 = redVarianceAcrossSeam(twoPassBmp)
            val var6 = redVarianceAcrossSeam(multiPassBmp)
            assertTrue(
                "Expected progressive color variance convergence across single-stroke multi-pass rubbing (1pass=$var1 > 2pass=$var2 > 6pass=$var6)",
                var1 > var2 && var2 > var6
            )
            assertTrue(
                "Expected 6-pass in-place rubbing to reduce seam variance by >40% vs 1-pass (1pass=$var1, 6pass=$var6)",
                var6 < var1 * 0.60
            )
        } finally {
            singlePassBmp.recycle()
            twoPassBmp.recycle()
            multiPassBmp.recycle()
        }
    }

    @Test
    fun paperGrainEnabled_modulatesSmudgeWithColdPressHeightField_disabledRestoresSmoothGradient() {
        val w = 256
        val h = 256
        val pts = List(22) { i ->
            StrokePoint(
                x = 0.25f + i * 0.025f,
                y = 0.5f,
                pressure = 0.72f,
                timestamp = 1000L + i * 12L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_grain_test",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 48f,
            points = pts
        )

        val grainOnBmp = createTwoColorHardEdgeBitmap(w, h)
        val grainOffBmp = createTwoColorHardEdgeBitmap(w, h)
        try {
            StrokeRenderer.renderStroke(
                Canvas(grainOnBmp),
                stroke,
                w.toFloat(),
                h.toFloat(),
                grainOnBmp,
                paperGrainEnabled = true
            )
            StrokeRenderer.renderStroke(
                Canvas(grainOffBmp),
                stroke,
                w.toFloat(),
                h.toFloat(),
                grainOffBmp,
                paperGrainEnabled = false
            )

            // 1. Turning paper grain on vs off must produce measurable pixel modulation in the smudged region
            var diffPixels = 0
            var maxDelta = 0
            for (y in 118..138) {
                for (x in 116..156) {
                    val dR = abs(Color.red(grainOnBmp.getPixel(x, y)) - Color.red(grainOffBmp.getPixel(x, y)))
                    if (dR >= 3) diffPixels++
                    if (dR > maxDelta) maxDelta = dR
                }
            }
            assertTrue(
                "Expected ColdPressPaperGrain heightfield to modulate smudged pixels (diffPixels=$diffPixels, maxDelta=$maxDelta)",
                diffPixels >= 60 && maxDelta >= 6
            )

            // 2. When paperGrainEnabled = false, pixel-center symmetric vertical pairs around cy=128.0f
            // (py=127-dy has center 127.5-dy, py=128+dy has center 128.5+dy) stay smooth and symmetric;
            // when enabled, non-symmetric cold-press paper tooth breaks symmetry measurably.
            var smoothAsymmetrySum = 0
            var grainAsymmetrySum = 0
            for (dy in 0..10) {
                for (x in 120..150) {
                    smoothAsymmetrySum += abs(
                        Color.red(grainOffBmp.getPixel(x, 127 - dy)) - Color.red(grainOffBmp.getPixel(x, 128 + dy))
                    )
                    grainAsymmetrySum += abs(
                        Color.red(grainOnBmp.getPixel(x, 127 - dy)) - Color.red(grainOnBmp.getPixel(x, 128 + dy))
                    )
                }
            }
            assertTrue(
                "Expected paperGrainEnabled=false to be much smoother/more symmetric than paperGrainEnabled=true (off=$smoothAsymmetrySum, on=$grainAsymmetrySum)",
                grainAsymmetrySum > smoothAsymmetrySum + 400 && grainAsymmetrySum > (smoothAsymmetrySum * 1.8f).toInt()
            )
        } finally {
            grainOnBmp.recycle()
            grainOffBmp.recycle()
        }
    }

    @Test
    fun inPlaceLiveWorkspaceMode_matchesDryReplayBitForBitWithPaperGrain() {
        val w = 256
        val h = 256
        val seedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        seedBmp.eraseColor(Color.TRANSPARENT)
        val seedC = Canvas(seedBmp)
        seedC.drawRect(80f, 0f, 152f, h.toFloat(), Paint().apply { color = Color.argb(255, 220, 40, 30) })
        seedC.drawRect(152f, 0f, 224f, h.toFloat(), Paint().apply { color = Color.argb(255, 30, 110, 210) })

        val pts = List(26) { i ->
            StrokePoint(
                x = 0.18f + i * 0.026f,
                y = 0.5f,
                pressure = 0.78f,
                timestamp = 1000L + i * 10L
            )
        }
        val stroke = CanvasStroke(
            id = "smudge_inplace_parity",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 44f,
            points = pts
        )

        val dryBmp = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        val liveWorkspaceBmp = seedBmp.copy(Bitmap.Config.ARGB_8888, true)
        try {
            StrokeRenderer.renderStroke(
                Canvas(dryBmp),
                stroke,
                w.toFloat(),
                h.toFloat(),
                dryBmp,
                paperGrainEnabled = true
            )

            val session = StrokeRenderer.LiveStrokeSession()
            session.begin(
                tool = BrushTool.SMUDGE,
                colorArgb = 0xFF000000L,
                baseSize = 44f,
                opacity = 1f,
                isSmartShape = false,
                width = w.toFloat(),
                height = h.toFloat(),
                paperGrainEnabled = true
            )
            val liveCanvas = Canvas(liveWorkspaceBmp)
            val active = ArrayList<StrokePoint>(pts.size)
            for (pt in pts) {
                active.add(pt)
                session.appendPoints(
                    wetCanvas = liveCanvas,
                    rawPoints = active,
                    sourceInkBitmap = liveWorkspaceBmp,
                    includeTail = (active.size == pts.size),
                    inPlaceWorkspaceBitmap = liveWorkspaceBmp
                )
            }

            var maxDiff = 0
            for (y in 104..152) {
                for (x in 40..240) {
                    val d = dryBmp.getPixel(x, y)
                    val l = liveWorkspaceBmp.getPixel(x, y)
                    val diff = maxOf(
                        abs(Color.alpha(d) - Color.alpha(l)),
                        abs(Color.red(d) - Color.red(l)),
                        abs(Color.green(d) - Color.green(l)),
                        abs(Color.blue(d) - Color.blue(l))
                    )
                    if (diff > maxDiff) maxDiff = diff
                }
            }
            assertEquals("In-place live workspace must match dry-ink drawSmudge bit-for-bit", 0, maxDiff)
        } finally {
            seedBmp.recycle()
            dryBmp.recycle()
            liveWorkspaceBmp.recycle()
        }
    }

    private fun dumpVisualVerificationSheet(path: String) {
        val tile = 256
        val sheet = Bitmap.createBitmap(tile * 3, tile * 2, Bitmap.Config.ARGB_8888)
        val sc = Canvas(sheet)
        sc.drawColor(Color.rgb(248, 245, 238))

        // Top-left: perpendicular cross-edge smudge (grain ON)
        val p1 = createTwoColorHardEdgeBitmap(tile, tile)
        val crossPts = List(24) { i ->
            StrokePoint(0.20f + i * 0.026f, 0.50f, 0.85f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p1),
            CanvasStroke("v1", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = crossPts),
            tile.toFloat(),
            tile.toFloat(),
            p1,
            paperGrainEnabled = true
        )
        sc.drawBitmap(p1, 0f, 0f, null)

        // Top-middle: perpendicular cross-edge smudge (grain OFF)
        val p2 = createTwoColorHardEdgeBitmap(tile, tile)
        StrokeRenderer.renderStroke(
            Canvas(p2),
            CanvasStroke("v2", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = crossPts),
            tile.toFloat(),
            tile.toFloat(),
            p2,
            paperGrainEnabled = false
        )
        sc.drawBitmap(p2, tile.toFloat(), 0f, null)

        // Top-right: single-stroke multi-pass circular rubbing across red/blue seam
        val p3 = createTwoColorHardEdgeBitmap(tile, tile)
        val multiPts = ArrayList<StrokePoint>()
        var ts = 1000L
        for (cycle in 0 until 6) {
            val forward = (cycle % 2 == 0)
            val xStart = if (forward) 0.30f else 0.70f
            val xEnd = if (forward) 0.70f else 0.30f
            val yOff = if (forward) -0.04f else 0.04f
            for (s in (if (cycle == 0) 0 else 1)..14) {
                val t = s / 14f
                multiPts.add(
                    StrokePoint(
                        x = xStart + (xEnd - xStart) * t,
                        y = 0.50f + yOff * kotlin.math.sin(t * kotlin.math.PI).toFloat(),
                        pressure = 0.85f,
                        timestamp = ts
                    )
                )
                ts += 10L
            }
        }
        StrokeRenderer.renderStroke(
            Canvas(p3),
            CanvasStroke("v3", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = multiPts),
            tile.toFloat(),
            tile.toFloat(),
            p3,
            paperGrainEnabled = true
        )
        sc.drawBitmap(p3, (tile * 2).toFloat(), 0f, null)

        // Bottom-left: pigment into blank paper feathered tail
        val p4 = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        p4.eraseColor(Color.TRANSPARENT)
        Canvas(p4).drawRect(0f, 0f, 96f, tile.toFloat(), Paint().apply { color = Color.argb(240, 220, 90, 30) })
        val tailPts = List(24) { i ->
            StrokePoint(0.18f + i * 0.03f, 0.50f, 0.80f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p4),
            CanvasStroke("v4", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = tailPts),
            tile.toFloat(),
            tile.toFloat(),
            p4,
            paperGrainEnabled = true
        )
        sc.drawBitmap(p4, 0f, tile.toFloat(), null)

        // Bottom-middle: blank paper dragged into opaque red edge (inward alpha thinning)
        val p5 = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        p5.eraseColor(Color.TRANSPARENT)
        Canvas(p5).drawRect(128f, 0f, tile.toFloat(), tile.toFloat(), Paint().apply { color = Color.argb(255, 220, 40, 30) })
        val blankInPts = List(22) { i ->
            StrokePoint(0.22f + i * 0.022f, 0.50f, 0.85f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p5),
            CanvasStroke("v5", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = blankInPts),
            tile.toFloat(),
            tile.toFloat(),
            p5,
            paperGrainEnabled = true
        )
        sc.drawBitmap(p5, tile.toFloat(), tile.toFloat(), null)

        // Bottom-right: parallel along-edge smudge
        val p6 = createTwoColorHardEdgeBitmap(tile, tile)
        val parPts = List(22) { i ->
            StrokePoint(0.50f, 0.16f + i * 0.032f, 0.85f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p6),
            CanvasStroke("v6", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = parPts),
            tile.toFloat(),
            tile.toFloat(),
            p6,
            paperGrainEnabled = true
        )
        sc.drawBitmap(p6, (tile * 2).toFloat(), tile.toFloat(), null)

        // Divider lines
        val dividerPaint = Paint().apply {
            color = Color.argb(120, 40, 40, 40)
            strokeWidth = 2f
        }
        sc.drawLine(tile.toFloat(), 0f, tile.toFloat(), (tile * 2).toFloat(), dividerPaint)
        sc.drawLine((tile * 2).toFloat(), 0f, (tile * 2).toFloat(), (tile * 2).toFloat(), dividerPaint)
        sc.drawLine(0f, tile.toFloat(), (tile * 3).toFloat(), tile.toFloat(), dividerPaint)

        java.io.FileOutputStream(path).use { out ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        p1.recycle()
        p2.recycle()
        p3.recycle()
        p4.recycle()
        p5.recycle()
        p6.recycle()
        sheet.recycle()
    }
}
