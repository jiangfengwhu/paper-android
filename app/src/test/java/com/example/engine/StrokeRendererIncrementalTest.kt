package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrokeRendererIncrementalTest {

    private fun generateTestPoints(count: Int): List<StrokePoint> {
        return List(count) { i ->
            val t = i.toFloat() / (count - 1).coerceAtLeast(1)
            val x = 0.08f + t * 0.84f
            val y = 0.5f + sin(t * 14f) * 0.22f + cos(t * 7f) * 0.05f
            val pressure = (0.35f + 0.55f * (0.5f + 0.5f * sin(t * 9f))).coerceIn(0.1f, 1.0f)
            StrokePoint(
                x = x,
                y = y,
                pressure = pressure,
                tilt = 0.1f,
                orientation = 0.25f,
                timestamp = 1000L + i * 8L
            )
        }
    }

    private fun createDryInkWithPigment(width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.argb(220, 40, 110, 190))
        return bmp
    }

    @Test
    fun incrementalSmoothing_matchesBatchSmoothPointsForAllInteriorPoints() {
        val raw = generateTestPoints(120)
        val batchSmoothed = StrokeRenderer.smoothPoints(raw)

        val wetBmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            opacity = 1f,
            isSmartShape = false,
            width = 512f,
            height = 512f
        )

        val active = ArrayList<StrokePoint>(raw.size)
        for (pt in raw) {
            active.add(pt)
            session.appendPoints(wetCanvas, active)
        }

        val incrementalSmoothed = session.getFinalizedSmoothedPoints()
        // Indices 0..P-2 are finalized (size == raw.size - 1)
        assertEquals(raw.size - 1, incrementalSmoothed.size)
        for (i in 0 until raw.size - 1) {
            assertEquals("x mismatch at index $i", batchSmoothed[i].x, incrementalSmoothed[i].x, 1e-6f)
            assertEquals("y mismatch at index $i", batchSmoothed[i].y, incrementalSmoothed[i].y, 1e-6f)
            assertEquals("pressure mismatch at index $i", batchSmoothed[i].pressure, incrementalSmoothed[i].pressure, 1e-6f)
        }
        wetBmp.recycle()
    }

    @Test
    fun incrementalRendering_processesLinearSegmentsAndDoesNotRegressToQuadratic() {
        val pointCount = 300
        val raw = generateTestPoints(pointCount)
        val tools = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR,
            BrushTool.SMUDGE
        )
        val sourceInk = createDryInkWithPigment(512, 512)
        val wetBmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        for (tool in tools) {
            session.begin(
                tool = tool,
                colorArgb = 0xFF2B5B84L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = 512f,
                height = 512f
            )
            val active = ArrayList<StrokePoint>(pointCount)
            var prevProcessed = 0
            for (pt in raw) {
                active.add(pt)
                session.appendPoints(wetCanvas, active, sourceInk)
                val delta = session.totalSegmentsProcessed - prevProcessed
                assertTrue(
                    "Expected O(delta_P) <= 1 segment processed per single-point move for $tool, got $delta",
                    delta in 0..1
                )
                prevProcessed = session.totalSegmentsProcessed
            }

            // O(P) total segments must stay strictly below pointCount (quadratic would be ~44,850)
            assertTrue(
                "Expected positive segments processed for $tool, got ${session.totalSegmentsProcessed}",
                session.totalSegmentsProcessed >= pointCount - 5
            )
            assertTrue(
                "Expected O(P) total segments (< $pointCount) for $tool, got ${session.totalSegmentsProcessed}",
                session.totalSegmentsProcessed <= pointCount
            )
        }

        wetBmp.recycle()
        sourceInk.recycle()
    }

    @Test
    fun benchmark300PointIncrementalStroke_isSignificantlyFasterThanFullRedrawBaseline() {
        val pointCount = 300
        val raw = generateTestPoints(pointCount)
        val width = 512
        val height = 512
        val tools = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR,
            BrushTool.SMUDGE
        )
        val sourceInk = createDryInkWithPigment(width, height)
        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val fullBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val fullCanvas = Canvas(fullBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        // Warm up JIT / Robolectric shadow paths
        run {
            val warm = raw.take(20)
            StrokeRenderer.renderStroke(
                fullCanvas,
                CanvasStroke("warm", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 5.5f, points = warm),
                width.toFloat(),
                height.toFloat(),
                sourceInk
            )
            session.begin(BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 5.5f, 1f, false, width.toFloat(), height.toFloat())
            session.appendPoints(wetCanvas, warm, sourceInk)
        }

        val summary = StringBuilder("\n=== 300-Point Live Stroke Benchmark (Robolectric) ===\n")
        for (tool in tools) {
            // Baseline: full StrokeRenderer.renderStroke from index 0 on every frame
            val baselinePoints = ArrayList<StrokePoint>(pointCount)
            val t0Base = System.nanoTime()
            for (pt in raw) {
                baselinePoints.add(pt)
                val liveStroke = CanvasStroke(
                    id = "wet_live",
                    tool = tool.name,
                    colorArgb = 0xFF2B5B84L,
                    baseSize = tool.defaultSize,
                    opacity = 1f,
                    isSoftEraser = true,
                    isSmartShape = false,
                    points = baselinePoints
                )
                StrokeRenderer.renderStroke(fullCanvas, liveStroke, width.toFloat(), height.toFloat(), sourceInk)
            }
            val baselineMs = (System.nanoTime() - t0Base) / 1_000_000.0

            // Optimized: incremental LiveStrokeSession onto reusable wetInkBitmap
            val incPoints = ArrayList<StrokePoint>(pointCount)
            val t0Inc = System.nanoTime()
            session.begin(
                tool = tool,
                colorArgb = 0xFF2B5B84L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = width.toFloat(),
                height = height.toFloat()
            )
            for (pt in raw) {
                incPoints.add(pt)
                session.appendPoints(wetCanvas, incPoints, sourceInk)
            }
            val incMs = (System.nanoTime() - t0Inc) / 1_000_000.0
            val speedup = if (incMs > 0.001) baselineMs / incMs else 999.0

            summary.append(
                String.format(
                    "%-13s | baseline=%8.2f ms | incremental=%6.2f ms | speedup=%5.1fx | segments=%d\n",
                    tool.name, baselineMs, incMs, speedup, session.totalSegmentsProcessed
                )
            )
            assertTrue(
                "Expected incremental $tool (${incMs}ms) to be faster than full redraw baseline (${baselineMs}ms)",
                incMs < baselineMs
            )
        }
        println(summary.toString())

        wetBmp.recycle()
        fullBmp.recycle()
        sourceInk.recycle()
    }

    @Test
    fun eraserIncrementalRendering_hardAndSoft_processesLinearSegmentsAndTracksRadius() {
        val pointCount = 300
        val raw = generateTestPoints(pointCount)
        val wetBmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        for (isSoft in listOf(false, true)) {
            wetBmp.eraseColor(Color.TRANSPARENT)
            session.begin(
                tool = BrushTool.ERASER,
                colorArgb = 0xFF000000L,
                baseSize = BrushTool.ERASER.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = 512f,
                height = 512f,
                isSoftEraser = isSoft
            )
            val active = ArrayList<StrokePoint>(pointCount)
            var prevProcessed = 0
            for (pt in raw) {
                active.add(pt)
                session.appendPoints(wetCanvas, active)
                val delta = session.totalSegmentsProcessed - prevProcessed
                assertTrue(
                    "Expected O(delta_P) <= 1 segment per move for ERASER (soft=$isSoft), got $delta",
                    delta in 0..1
                )
                prevProcessed = session.totalSegmentsProcessed
            }
            assertTrue(
                "Expected O(P) total segments in 295..300 for ERASER (soft=$isSoft), got ${session.totalSegmentsProcessed}",
                session.totalSegmentsProcessed in 295..300
            )
            assertTrue(
                "Expected positive dynamic eraser radius for soft=$isSoft",
                session.getCurrentEraserRadiusPx(512f) > 4f
            )
            val pixels = IntArray(wetBmp.width * wetBmp.height)
            wetBmp.getPixels(pixels, 0, wetBmp.width, 0, 0, wetBmp.width, wetBmp.height)
            assertTrue(
                "Expected non-empty eraser mask pixels for soft=$isSoft",
                pixels.any { Color.alpha(it) > 0 }
            )
        }
        wetBmp.recycle()
    }

    @Test
    fun expressiveBrushes_wetAndDryRenderNonEmptyPixelsAndFountainPenVelocityResponse() {
        val width = 512
        val height = 512
        val raw = generateTestPoints(40)
        val sourceInk = createDryInkWithPigment(width, height)
        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val dryBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val dryCanvas = Canvas(dryBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        fun countVisible(bmp: Bitmap): Int {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            var c = 0
            for (p in px) if (Color.alpha(p) > 0) c++
            return c
        }

        val wetDryTools = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR,
            BrushTool.SMUDGE
        )
        for (tool in wetDryTools) {
            wetBmp.eraseColor(Color.TRANSPARENT)
            dryBmp.eraseColor(Color.TRANSPARENT)

            session.begin(
                tool = tool,
                colorArgb = 0xFF1F4E79L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = width.toFloat(),
                height = height.toFloat()
            )
            val active = ArrayList<StrokePoint>(raw.size)
            for (pt in raw) {
                active.add(pt)
                session.appendPoints(wetCanvas, active, sourceInk)
            }
            session.drawLiveTailPreview(wetCanvas, active, width.toFloat(), height.toFloat())

            StrokeRenderer.renderStroke(
                dryCanvas,
                CanvasStroke("dry_${tool.name}", tool.name, 0xFF1F4E79L, tool.defaultSize, points = raw),
                width.toFloat(),
                height.toFloat(),
                sourceInk
            )

            assertTrue("Expected wet pixels for $tool", countVisible(wetBmp) > 50)
            assertTrue("Expected dry pixels for $tool", countVisible(dryBmp) > 50)
        }

        // Fountain pen non-linear velocity curve: slow stroke should cover more ink area than fast stroke
        val slowPoints = List(24) { i ->
            StrokePoint(0.15f + i * 0.03f, 0.5f, pressure = 0.7f, timestamp = 1000L + i * 45L)
        }
        val fastPoints = List(24) { i ->
            StrokePoint(0.15f + i * 0.03f, 0.5f, pressure = 0.7f, timestamp = 1000L + i * 4L)
        }
        dryBmp.eraseColor(Color.TRANSPARENT)
        StrokeRenderer.renderStroke(
            dryCanvas,
            CanvasStroke("slow_fp", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 10f, points = slowPoints),
            width.toFloat(),
            height.toFloat()
        )
        val slowInkPixels = countVisible(dryBmp)

        dryBmp.eraseColor(Color.TRANSPARENT)
        StrokeRenderer.renderStroke(
            dryCanvas,
            CanvasStroke("fast_fp", BrushTool.FOUNTAIN_PEN.name, 0xFF1F1C19L, 10f, points = fastPoints),
            width.toFloat(),
            height.toFloat()
        )
        val fastInkPixels = countVisible(dryBmp)
        assertTrue(
            "Expected slow fountain pen stroke ($slowInkPixels px) to be wider than fast stroke ($fastInkPixels px)",
            slowInkPixels > fastInkPixels
        )

        wetBmp.recycle()
        dryBmp.recycle()
        sourceInk.recycle()
    }

    @Test
    fun allBrushes_extremeCoordinatesAndSinglePointTaps_doNotThrowOrCrash() {
        val width = 256
        val height = 256
        val sourceInk = createDryInkWithPigment(width, height)
        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val dryBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val dryCanvas = Canvas(dryBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        val extremePoints = listOf(
            StrokePoint(Float.NaN, Float.POSITIVE_INFINITY, pressure = Float.NaN, tilt = Float.NaN, orientation = Float.NEGATIVE_INFINITY, timestamp = 10L),
            StrokePoint(1e7f, -1e7f, pressure = 50f, tilt = -10f, orientation = 100f, timestamp = 20L),
            StrokePoint(0.5f, 0.5f, pressure = 0.6f, timestamp = 30L)
        )
        val singleTap = listOf(StrokePoint(0.5f, 0.5f, pressure = 0.6f, timestamp = 100L))

        for (tool in BrushTool.entries) {
            for (pts in listOf(singleTap, extremePoints)) {
                dryBmp.eraseColor(Color.TRANSPARENT)
                StrokeRenderer.renderStroke(
                    dryCanvas,
                    CanvasStroke("ext_${tool.name}", tool.name, 0xFF2B5B84L, tool.defaultSize, points = pts),
                    width.toFloat(),
                    height.toFloat(),
                    sourceInk
                )
                wetBmp.eraseColor(Color.TRANSPARENT)
                session.begin(
                    tool = tool,
                    colorArgb = 0xFF2B5B84L,
                    baseSize = tool.defaultSize,
                    opacity = 1f,
                    isSmartShape = false,
                    width = width.toFloat(),
                    height = height.toFloat(),
                    isSoftEraser = true
                )
                session.appendPoints(wetCanvas, pts, sourceInk)
                session.drawLiveTailPreview(wetCanvas, pts, width.toFloat(), height.toFloat())
            }
        }

        wetBmp.recycle()
        dryBmp.recycle()
        sourceInk.recycle()
    }

    @Test
    fun dynamicWatercolor_incrementalWetInk_matchesDryInkWidthEnvelope() {
        val w = 320
        val h = 160
        val pts = ArrayList<StrokePoint>()
        var ts = 1000L
        for (i in 0 until 20) {
            val heavy = i >= 10
            ts += if (heavy) 50L else 5L
            pts.add(
                StrokePoint(
                    x = 0.08f + i * (0.84f / 19f),
                    y = 0.5f,
                    pressure = if (heavy) 0.92f else 0.16f,
                    timestamp = ts
                )
            )
        }

        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.WATERCOLOR, 0xFF2B5B84L, 32f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>(pts.size)
        for (i in pts.indices) {
            active.add(pts[i])
            session.appendPoints(wetCanvas, active, includeTail = (i == pts.lastIndex))
        }

        val liveScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(liveScreen).drawBitmap(
            wetBmp,
            0f,
            0f,
            android.graphics.Paint().apply { alpha = session.compositeAlpha }
        )

        val dryScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(
            Canvas(dryScreen),
            CanvasStroke("wc_inc_parity", BrushTool.WATERCOLOR.name, 0xFF2B5B84L, 32f, points = pts),
            w.toFloat(),
            h.toFloat()
        )

        fun bandHeight(bmp: Bitmap, x: Int): Int {
            var count = 0
            for (y in 0 until h) {
                if (Color.alpha(bmp.getPixel(x, y)) > 12) count++
            }
            return count
        }

        val xLight = (w * 0.25f).toInt()
        val xHeavy = (w * 0.78f).toInt()
        val liveLight = bandHeight(liveScreen, xLight)
        val dryLight = bandHeight(dryScreen, xLight)
        val liveHeavy = bandHeight(liveScreen, xHeavy)
        val dryHeavy = bandHeight(dryScreen, xHeavy)

        assertTrue("Expected live heavy ($liveHeavy) > live light ($liveLight)", liveHeavy > liveLight + 4)
        assertTrue("Expected live light ($liveLight) close to dry light ($dryLight)", kotlin.math.abs(liveLight - dryLight) <= 4)
        assertTrue("Expected live heavy ($liveHeavy) close to dry heavy ($dryHeavy)", kotlin.math.abs(liveHeavy - dryHeavy) <= 4)

        wetBmp.recycle()
        liveScreen.recycle()
        dryScreen.recycle()
    }

    @Test
    fun fillLiveSession_matchesDrawFillSilhouettePixelForPixelAndHandlesEdgeCases() {
        val w = 256
        val h = 256
        val fillColor = 0xFF1F4E79L
        val fillColorInt = fillColor.toInt()
        val loopPoints = List(24) { i ->
            val angle = (i.toFloat() / 24f) * (2.0 * Math.PI)
            val radius = 0.28f + 0.04f * sin(i * 0.9f)
            StrokePoint(
                x = 0.5f + cos(angle).toFloat() * radius,
                y = 0.5f + sin(angle).toFloat() * radius,
                pressure = 0.8f,
                timestamp = 1000L + i * 10L
            )
        }

        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val dryBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val dryCanvas = Canvas(dryBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        fun countNonTransparent(bmp: Bitmap): Int {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            return px.count { Color.alpha(it) > 0 }
        }

        fun assertBitmapsExactMatch(label: String, expected: Bitmap, actual: Bitmap) {
            val expPx = IntArray(expected.width * expected.height)
            val actPx = IntArray(actual.width * actual.height)
            expected.getPixels(expPx, 0, expected.width, 0, 0, expected.width, expected.height)
            actual.getPixels(actPx, 0, actual.width, 0, 0, actual.width, actual.height)
            for (idx in expPx.indices) {
                assertEquals(
                    "$label: pixel mismatch at (${idx % w}, ${idx / w})",
                    expPx[idx],
                    actPx[idx]
                )
            }
        }

        session.begin(
            tool = BrushTool.FILL,
            colorArgb = fillColor,
            baseSize = BrushTool.FILL.defaultSize,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat()
        )
        assertEquals(255, session.compositeAlpha)

        val active = ArrayList<StrokePoint>(loopPoints.size)
        for (i in loopPoints.indices) {
            active.add(loopPoints[i])
            session.appendPoints(wetCanvas, active)
            if (active.size < 3) {
                assertEquals(
                    "Expected 0 pixels when fill point count is ${active.size} (< 3)",
                    0,
                    countNonTransparent(wetBmp)
                )
            } else if (i == 10 || i == loopPoints.lastIndex) {
                dryBmp.eraseColor(Color.TRANSPARENT)
                StrokeRenderer.renderStroke(
                    dryCanvas,
                    CanvasStroke(
                        id = "dry_fill_$i",
                        tool = BrushTool.FILL.name,
                        colorArgb = fillColor,
                        baseSize = BrushTool.FILL.defaultSize,
                        opacity = 1f,
                        points = active.toList()
                    ),
                    w.toFloat(),
                    h.toFloat()
                )
                assertBitmapsExactMatch("incremental fill frame $i", dryBmp, wetBmp)
            }
        }

        // Interior pixel must be 100% opaque fill color
        assertEquals(fillColorInt, wetBmp.getPixel(w / 2, h / 2))

        // rebuildFull with a smaller triangle must clear previous larger loop completely and match 1:1
        val smallTriangle = listOf(
            StrokePoint(0.45f, 0.45f, 0.8f, timestamp = 2000L),
            StrokePoint(0.55f, 0.45f, 0.8f, timestamp = 2010L),
            StrokePoint(0.50f, 0.55f, 0.8f, timestamp = 2020L)
        )
        session.rebuildFull(
            wetCanvas = wetCanvas,
            tool = BrushTool.FILL,
            colorArgb = fillColor,
            baseSize = BrushTool.FILL.defaultSize,
            opacity = 1f,
            isSmartShape = true,
            width = w.toFloat(),
            height = h.toFloat(),
            points = smallTriangle
        )
        dryBmp.eraseColor(Color.TRANSPARENT)
        StrokeRenderer.renderStroke(
            dryCanvas,
            CanvasStroke(
                id = "dry_fill_tri",
                tool = BrushTool.FILL.name,
                colorArgb = fillColor,
                baseSize = BrushTool.FILL.defaultSize,
                opacity = 1f,
                isSmartShape = true,
                points = smallTriangle
            ),
            w.toFloat(),
            h.toFloat()
        )
        assertBitmapsExactMatch("rebuildFull smart triangle", dryBmp, wetBmp)
        // Outer pixel from previous larger loop must be completely cleared
        assertEquals(0, Color.alpha(wetBmp.getPixel((w * 0.30f).toInt(), h / 2)))

        // rebuildFull with < 3 points safely clears wet canvas without crashing
        session.rebuildFull(
            wetCanvas = wetCanvas,
            tool = BrushTool.FILL,
            colorArgb = fillColor,
            baseSize = BrushTool.FILL.defaultSize,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            points = smallTriangle.take(2)
        )
        assertEquals(0, countNonTransparent(wetBmp))

        wetBmp.recycle()
        dryBmp.recycle()
    }
}
