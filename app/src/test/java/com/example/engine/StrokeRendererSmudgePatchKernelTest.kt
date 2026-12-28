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

    private fun dumpVisualVerificationSheet(path: String) {
        val tile = 256
        val sheet = Bitmap.createBitmap(tile * 2, tile * 2, Bitmap.Config.ARGB_8888)
        val sc = Canvas(sheet)
        sc.drawColor(Color.rgb(248, 245, 238))

        // Top-left: perpendicular cross-edge smudge
        val p1 = createTwoColorHardEdgeBitmap(tile, tile)
        val crossPts = List(24) { i ->
            StrokePoint(0.20f + i * 0.026f, 0.50f, 0.85f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p1),
            CanvasStroke("v1", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = crossPts),
            tile.toFloat(),
            tile.toFloat(),
            p1
        )
        sc.drawBitmap(p1, 0f, 0f, null)

        // Top-right: parallel along-edge smudge
        val p2 = createTwoColorHardEdgeBitmap(tile, tile)
        val parPts = List(22) { i ->
            StrokePoint(0.50f, 0.16f + i * 0.032f, 0.85f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p2),
            CanvasStroke("v2", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = parPts),
            tile.toFloat(),
            tile.toFloat(),
            p2
        )
        sc.drawBitmap(p2, tile.toFloat(), 0f, null)

        // Bottom-left: pigment into blank paper feathered tail
        val p3 = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        p3.eraseColor(Color.TRANSPARENT)
        Canvas(p3).drawRect(0f, 0f, 96f, tile.toFloat(), Paint().apply { color = Color.argb(240, 220, 90, 30) })
        val tailPts = List(24) { i ->
            StrokePoint(0.18f + i * 0.03f, 0.50f, 0.80f, timestamp = 1000L + i * 10L)
        }
        StrokeRenderer.renderStroke(
            Canvas(p3),
            CanvasStroke("v3", BrushTool.SMUDGE.name, 0xFF000000L, 64f, points = tailPts),
            tile.toFloat(),
            tile.toFloat(),
            p3
        )
        sc.drawBitmap(p3, 0f, tile.toFloat(), null)

        // Bottom-right: live wet-ink composited over two-color + blank
        val p4Seed = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        p4Seed.eraseColor(Color.TRANSPARENT)
        val p4SeedC = Canvas(p4Seed)
        p4SeedC.drawRect(0f, 0f, 96f, tile.toFloat(), Paint().apply { color = Color.argb(255, 220, 40, 30) })
        p4SeedC.drawRect(96f, 0f, 168f, tile.toFloat(), Paint().apply { color = Color.argb(255, 30, 110, 210) })
        val p4Wet = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        val liveSession = StrokeRenderer.LiveStrokeSession()
        liveSession.begin(BrushTool.SMUDGE, 0xFF000000L, 64f, 1f, false, tile.toFloat(), tile.toFloat())
        val active = ArrayList<StrokePoint>(tailPts.size)
        for (pt in tailPts) {
            active.add(pt)
            liveSession.appendPoints(Canvas(p4Wet), active, p4Seed, includeTail = (active.size == tailPts.size))
        }
        sc.drawBitmap(p4Seed, tile.toFloat(), tile.toFloat(), null)
        sc.drawBitmap(p4Wet, tile.toFloat(), tile.toFloat(), null)

        // Divider lines
        val dividerPaint = Paint().apply {
            color = Color.argb(120, 40, 40, 40)
            strokeWidth = 2f
        }
        sc.drawLine(tile.toFloat(), 0f, tile.toFloat(), (tile * 2).toFloat(), dividerPaint)
        sc.drawLine(0f, tile.toFloat(), (tile * 2).toFloat(), tile.toFloat(), dividerPaint)

        java.io.FileOutputStream(path).use { out ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        p1.recycle()
        p2.recycle()
        p3.recycle()
        p4Seed.recycle()
        p4Wet.recycle()
        sheet.recycle()
    }
}
