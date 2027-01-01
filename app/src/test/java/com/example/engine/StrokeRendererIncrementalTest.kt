package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.MaskFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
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
                sourceInk,
                mutateSourceInkInPlace = false
            )

            assertTrue("Expected wet pixels for $tool", countVisible(wetBmp) > 50)
            assertTrue("Expected dry pixels for $tool", countVisible(dryBmp) > 50)
        }

        // Fountain pen non-linear velocity S-curve: fast expressive sweep should cover more ink area than slow fine stroke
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
            "Expected fast fountain pen stroke ($fastInkPixels px) to be wider than slow stroke ($slowInkPixels px)",
            fastInkPixels > slowInkPixels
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

    @Test
    fun chunkedDirtyRedraw_300PointWatercolorMarkerRollerFill_avoidsQuadraticRasterization() {
        val pointCount = 300
        val w = 1000
        val h = 1000
        val fullCanvasArea = w.toLong() * h.toLong()
        // Long horizontal-ish wave spanning across the 1000x1000 canvas
        val raw = List(pointCount) { i ->
            val t = i.toFloat() / (pointCount - 1)
            StrokePoint(
                x = 0.05f + t * 0.90f,
                y = 0.50f + sin(t * 6f) * 0.08f,
                pressure = 0.65f,
                timestamp = 1000L + i * 8L
            )
        }
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        // 1. Watercolor & Marker: verify spatial chunks > 1 and rasterized chunk count stays O(P), not O(P^2)
        for (tool in listOf(BrushTool.WATERCOLOR, BrushTool.MARKER)) {
            wetBmp.eraseColor(Color.TRANSPARENT)
            session.begin(
                tool = tool,
                colorArgb = 0xFF2B5B84L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = w.toFloat(),
                height = h.toFloat()
            )
            val active = ArrayList<StrokePoint>(pointCount)
            for (pt in raw) {
                active.add(pt)
                session.appendPoints(wetCanvas, active)
            }
            val expectedChunks = (pointCount / StrokeRenderer.LiveStrokeSession.CHUNK_MAX_SEGMENTS)
            assertTrue(
                "Expected multiple spatial chunks for 300-pt $tool (got ${session.getActiveChunkCount()})",
                session.getActiveChunkCount() >= expectedChunks
            )
            // Quadratic full-path redraw would rasterize ~sum(1..13)*24 > 1900 chunk-passes;
            // local dirty-rect redraw should average <= 2.5 chunks per flush (~300..750 total).
            assertTrue(
                "Expected O(P) chunk rasterizations for $tool (<= ${pointCount * 3}), got ${session.totalChunksRasterized}",
                session.totalChunksRasterized <= pointCount * 3
            )
            // Local dirty-rect clearing must be a small fraction of full-canvas * pointCount
            assertTrue(
                "Expected local dirty pixels cleared for $tool to be much smaller than quadratic full clears",
                session.totalDirtyPixelsCleared < fullCanvasArea * 20L
            )
        }

        // 2. Roller with stable pressure: bounded local dirty-rect clear + single-pass redraw (never full canvas)
        wetBmp.eraseColor(Color.TRANSPARENT)
        session.begin(
            tool = BrushTool.ROLLER,
            colorArgb = 0xFF28A994L,
            baseSize = BrushTool.ROLLER.defaultSize,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat(),
            patternId = RollerPattern.POLKA_DOTS.id
        )
        val rollerActive = ArrayList<StrokePoint>(pointCount)
        for (pt in raw) {
            rollerActive.add(pt)
            session.appendPoints(wetCanvas, rollerActive)
        }
        assertTrue(
            "Expected Roller dirty pixels cleared (${session.totalDirtyPixelsCleared}) to stay strictly bounded (< 33% of full-canvas clears)",
            session.totalDirtyPixelsCleared > 0L && session.totalDirtyPixelsCleared < (fullCanvasArea * pointCount) / 3L
        )
        assertTrue(
            "Expected O(P) segments for Roller, got ${session.totalSegmentsProcessed}",
            session.totalSegmentsProcessed in (pointCount - 5)..pointCount
        )

        // 3. Fill with small compact loop: clears only local bounding box, never whole 1000x1000 bitmap
        wetBmp.eraseColor(Color.TRANSPARENT)
        val compactFillLoop = List(pointCount) { i ->
            val angle = (i.toDouble() / pointCount.toDouble()) * (2.0 * Math.PI)
            StrokePoint(
                x = 0.50f + cos(angle).toFloat() * 0.08f,
                y = 0.50f + sin(angle).toFloat() * 0.08f,
                pressure = 0.7f,
                timestamp = 1000L + i * 8L
            )
        }
        session.begin(
            tool = BrushTool.FILL,
            colorArgb = 0xFF1F4E79L,
            baseSize = BrushTool.FILL.defaultSize,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat()
        )
        val fillActive = ArrayList<StrokePoint>(pointCount)
        for (pt in compactFillLoop) {
            fillActive.add(pt)
            session.appendPoints(wetCanvas, fillActive)
        }
        // Full-canvas clear per frame would be 300 * 1,000,000 = 300,000,000 px.
        // Local 160x160 dirty clear per frame is ~300 * 28,000 = ~8.4M px (< 10% of full canvas).
        assertTrue(
            "Expected Fill dirty pixels cleared (${session.totalDirtyPixelsCleared}) to stay localized (< 15% of full-canvas clears)",
            session.totalDirtyPixelsCleared < (fullCanvasArea * pointCount) / 6L
        )

        wetBmp.recycle()
    }

    @Test
    fun compositeWetInkAndTail_boundsSaveLayerAndDrawBitmapToLocalStrokeUnion() {
        val viewW = 1000
        val viewH = 1000
        val viewportArea = viewW.toFloat() * viewH.toFloat()
        val smallStroke = List(8) { i ->
            StrokePoint(
                x = 0.44f + i * 0.01f,
                y = 0.48f,
                pressure = 0.6f,
                timestamp = 1000L + i * 16L
            )
        }

        for (tool in listOf(BrushTool.WATERCOLOR, BrushTool.MARKER)) {
            val wetBmp = Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888)
            val wetCanvas = Canvas(wetBmp)
            val session = StrokeRenderer.LiveStrokeSession()
            session.begin(
                tool = tool,
                colorArgb = 0xFF2B5B84L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = viewW.toFloat(),
                height = viewH.toFloat()
            )
            val active = ArrayList<StrokePoint>(smallStroke.size)
            for (pt in smallStroke) {
                active.add(pt)
                session.appendPoints(wetCanvas, active)
            }

            val outBmp = Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888)
            val recordedLayerBounds = mutableListOf<RectF>()
            val recordedBitmapSrcRects = mutableListOf<Rect?>()
            val trackingCanvas = object : Canvas(outBmp) {
                override fun saveLayer(bounds: RectF?, paint: Paint?): Int {
                    bounds?.let { recordedLayerBounds.add(RectF(it)) }
                    return super.saveLayer(bounds, paint)
                }

                override fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: Paint?): Int {
                    recordedLayerBounds.add(RectF(left, top, right, bottom))
                    return super.saveLayer(left, top, right, bottom, paint)
                }

                override fun saveLayerAlpha(bounds: RectF?, alpha: Int): Int {
                    bounds?.let { recordedLayerBounds.add(RectF(it)) }
                    return super.saveLayerAlpha(bounds, alpha)
                }

                override fun saveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int {
                    recordedLayerBounds.add(RectF(left, top, right, bottom))
                    return super.saveLayerAlpha(left, top, right, bottom, alpha)
                }

                override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) {
                    recordedBitmapSrcRects.add(src?.let { Rect(it) })
                    super.drawBitmap(bitmap, src, dst, paint)
                }
            }

            session.compositeWetInkAndTail(
                canvas = trackingCanvas,
                wetBitmap = wetBmp,
                wetHasContent = true,
                rawPoints = active,
                viewWidth = viewW.toFloat(),
                viewHeight = viewH.toFloat(),
                bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                destRect = RectF(),
                includeTailPreview = true
            )

            assertEquals("Expected exactly 1 offscreen saveLayer call for $tool", 1, recordedLayerBounds.size)
            val layerRect = recordedLayerBounds[0]
            val layerArea = layerRect.width() * layerRect.height()
            assertTrue(
                "Expected local saveLayer bounds for $tool ($layerRect, area=$layerArea) to be < 20% of viewport ($viewportArea)",
                layerArea > 0f && layerArea < viewportArea * 0.20f
            )
            assertTrue("Expected saveLayer clamped inside viewport for $tool", layerRect.left >= 0f && layerRect.top >= 0f && layerRect.right <= viewW && layerRect.bottom <= viewH)

            assertEquals("Expected 1 drawBitmap call for $tool", 1, recordedBitmapSrcRects.size)
            val srcRect = recordedBitmapSrcRects[0]
            assertTrue("Expected non-null local srcRect for $tool", srcRect != null && !srcRect.isEmpty)
            val srcArea = srcRect!!.width().toFloat() * srcRect.height().toFloat()
            assertTrue(
                "Expected local drawBitmap srcRect for $tool ($srcRect) to be < 20% of bitmap area",
                srcArea < viewportArea * 0.20f
            )

            wetBmp.recycle()
            outBmp.recycle()
        }
    }

    @Test
    fun enqueueAndFlushBatching_andResetAndRebuildFull_clearAllChunkAndDirtyState() {
        val w = 400
        val h = 400
        val pts = generateTestPoints(60)
        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()

        for (tool in listOf(BrushTool.WATERCOLOR, BrushTool.MARKER)) {
            wetBmp.eraseColor(Color.TRANSPARENT)
            session.begin(
                tool = tool,
                colorArgb = 0xFF2B5B84L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = false,
                width = w.toFloat(),
                height = h.toFloat()
            )
            val active = ArrayList<StrokePoint>(pts.size)
            for (pt in pts) {
                active.add(pt)
                session.enqueuePoints(active)
            }
            assertEquals("Expected 0 flushes during enqueuePoints batch for $tool", 0, session.totalFlushCount)
            assertTrue("Expected pending flush after enqueuePoints for $tool", session.hasPendingFlush())
            assertFalse("Expected non-empty pendingDirtyRect before flush for $tool", session.getPendingDirtyRectForTest().isEmpty)
            assertTrue("Expected multiple active chunks for $tool", session.getActiveChunkCount() >= 2)

            assertTrue("Expected flushPending to return true for $tool", session.flushPending(wetCanvas))
            assertEquals("Expected exactly 1 flush after batched enqueuePoints for $tool", 1, session.totalFlushCount)
            assertFalse("Expected no pending flush after flushPending for $tool", session.hasPendingFlush())
            assertTrue("Expected empty pendingDirtyRect after flushPending for $tool", session.getPendingDirtyRectForTest().isEmpty)

            // Calling flushPending again with no new points must be a no-op
            assertFalse("Expected second flushPending without new points to be a no-op", session.flushPending(wetCanvas))
            assertEquals(1, session.totalFlushCount)

            // rebuildFull with short 4-point stroke resets chunk count and dirty state cleanly
            session.rebuildFull(
                wetCanvas = wetCanvas,
                tool = tool,
                colorArgb = 0xFF2B5B84L,
                baseSize = tool.defaultSize,
                opacity = 1f,
                isSmartShape = true,
                width = w.toFloat(),
                height = h.toFloat(),
                points = pts.take(4)
            )
            assertEquals("Expected 1 chunk after short rebuildFull for $tool", 1, session.getActiveChunkCount())
            assertFalse("Expected no pending flush after rebuildFull for $tool", session.hasPendingFlush())
            assertTrue("Expected empty pendingDirtyRect after rebuildFull for $tool", session.getPendingDirtyRectForTest().isEmpty)

            // reset completely zeroes all chunk and dirty state
            session.reset()
            assertFalse(session.isActive)
            assertEquals(0, session.getActiveChunkCount())
            assertEquals(0, session.totalFlushCount)
            assertEquals(0, session.totalChunksRasterized)
            assertEquals(0L, session.totalDirtyPixelsCleared)
            assertFalse(session.hasPendingFlush())
            assertTrue(session.getPendingDirtyRectForTest().isEmpty)
        }

        wetBmp.recycle()
    }

    @Test
    fun chunkedMarker_selfCrossingMultiChunkStroke_matchesDryInkWithNoDarkKnot() {
        val w = 320
        val h = 320
        // Figure-8 loop with 72 points (3 chunks) crossing at center (0.5, 0.5)
        val pts = List(72) { i ->
            val t = (i.toDouble() / 71.0) * (2.0 * Math.PI)
            StrokePoint(
                x = 0.50f + sin(t).toFloat() * 0.30f,
                y = 0.50f + sin(2.0 * t).toFloat() * 0.22f,
                pressure = 0.65f,
                timestamp = 1000L + i * 12L
            )
        }

        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(BrushTool.MARKER, 0xFFE65100L, 26f, 1f, false, w.toFloat(), h.toFloat())
        val active = ArrayList<StrokePoint>(pts.size)
        for (i in pts.indices) {
            active.add(pts[i])
            session.appendPoints(wetCanvas, active, includeTail = (i == pts.lastIndex))
        }

        val liveScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        session.compositeWetInkAndTail(
            canvas = Canvas(liveScreen),
            wetBitmap = wetBmp,
            wetHasContent = true,
            rawPoints = active,
            viewWidth = w.toFloat(),
            viewHeight = h.toFloat(),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            destRect = RectF(),
            includeTailPreview = false
        )

        val dryScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        StrokeRenderer.renderStroke(
            Canvas(dryScreen),
            CanvasStroke("marker_cross_dry", BrushTool.MARKER.name, 0xFFE65100L, 26f, points = pts),
            w.toFloat(),
            h.toFloat()
        )

        // Crossing center (w/2, h/2) must match dry-ink alpha closely (no double-alpha dark knot)
        val liveCrossAlpha = Color.alpha(liveScreen.getPixel(w / 2, h / 2))
        val dryCrossAlpha = Color.alpha(dryScreen.getPixel(w / 2, h / 2))
        assertTrue("Expected visible marker ink at self-crossing ($liveCrossAlpha)", liveCrossAlpha > 40)
        assertTrue(
            "Expected chunked live marker crossing alpha ($liveCrossAlpha) to match dry ($dryCrossAlpha)",
            abs(liveCrossAlpha - dryCrossAlpha) <= 6
        )

        wetBmp.recycle()
        liveScreen.recycle()
        dryScreen.recycle()
    }

    @Test
    fun softEraserLiveBlurRadius_slowPrecisionStroke_matchesDryFormulaAndTailPreview() {
        val width = 1000
        val height = 1000
        val baseSize = 40f
        val scale = ColdPressPaperGrain.computeCanvasScale(width.toFloat())
        val pressure = 0.75f

        // Slow precision stroke: small steps with long dt so capsule diameter shrinks to ~0.45x
        val slowPoints = List(16) { i ->
            StrokePoint(
                x = 0.20f + i * 0.004f,
                y = 0.50f,
                pressure = pressure,
                timestamp = 1000L + i * 120L
            )
        }

        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.ERASER,
            colorArgb = 0xFF000000L,
            baseSize = baseSize,
            opacity = 1f,
            isSmartShape = false,
            width = width.toFloat(),
            height = height.toFloat(),
            isSoftEraser = true
        )

        // Single-point edge case: first dot must initialize eraserMinWidthPx to w0
        val active = ArrayList<StrokePoint>(slowPoints.size)
        active.add(slowPoints[0])
        session.appendPoints(wetCanvas, active, includeTail = false)
        val expectedFirstW0 = StrokeRenderer.computeEraserSegmentWidthPx(
            baseSize = baseSize,
            scale = scale,
            speed = 0.35f,
            pressure = pressure
        )
        assertEquals(
            "Expected first-dot eraserMinWidthPx to match w0",
            expectedFirstW0,
            session.getEraserMinWidthPxForTest(),
            0.05f
        )
        val firstBlurBase = StrokeRenderer.computeEraserWidthPx(baseSize, scale, pressure)
        assertEquals(
            "Expected first-dot blur radius to use computeSoftEraserBlurRadiusPx with w0",
            StrokeRenderer.computeSoftEraserBlurRadiusPx(firstBlurBase, expectedFirstW0),
            session.getEraserBlurRadiusForTest(),
            0.26f
        )

        // Feed remaining slow points up to penultimate point so live tail preview covers the last segment
        for (i in 1 until slowPoints.size) {
            active.add(slowPoints[i])
            session.appendPoints(wetCanvas, active, includeTail = false)
        }

        val finalizedSmoothed = session.getFinalizedSmoothedPoints()
        val dryRadiiForFinalized = StrokeRenderer.computeEraserPointRadiiPx(
            smoothedPoints = finalizedSmoothed,
            baseSize = baseSize,
            scale = scale,
            width = width.toFloat(),
            height = height.toFloat()
        )
        val expectedMinDiameterPx = (dryRadiiForFinalized.minOrNull() ?: (firstBlurBase * 0.5f)) * 2f
        val expectedWetBlurRadius = StrokeRenderer.computeSoftEraserBlurRadiusPx(firstBlurBase, expectedMinDiameterPx)
        val legacyHardcodedBlurRadius = max(2f, firstBlurBase * 0.25f)

        assertEquals(
            "Expected live eraserMinWidthPx to match dry minDiameterPx",
            expectedMinDiameterPx,
            session.getEraserMinWidthPxForTest(),
            0.1f
        )
        assertEquals(
            "Expected live wet soft eraser blur radius to match dry computeSoftEraserBlurRadiusPx",
            expectedWetBlurRadius,
            session.getEraserBlurRadiusForTest(),
            0.26f
        )
        assertTrue(
            "Expected slow precision wet blur radius (${session.getEraserBlurRadiusForTest()}) to tighten below legacy 0.25x ($legacyHardcodedBlurRadius)",
            session.getEraserBlurRadiusForTest() < legacyHardcodedBlurRadius - 2f
        )

        // Live tail preview at 1:1 and scaled (0.5x) viewports must also match computeSoftEraserBlurRadiusPx
        for (viewW in listOf(1000, 500)) {
            val viewBmp = Bitmap.createBitmap(viewW, viewW, Bitmap.Config.ARGB_8888)
            val viewCanvas = Canvas(viewBmp)
            session.drawLiveTailPreview(viewCanvas, active, viewW.toFloat(), viewW.toFloat())
            val ratioX = viewW.toFloat() / width.toFloat()
            val vScale = ColdPressPaperGrain.computeCanvasScale(viewW.toFloat())
            val blurBaseViewPx = StrokeRenderer.computeEraserWidthPx(baseSize, vScale, pressure)
            val expectedTailBlur = StrokeRenderer.computeSoftEraserBlurRadiusPx(
                blurBaseViewPx,
                expectedMinDiameterPx * ratioX
            )
            val legacyTailBlur = max(2f, blurBaseViewPx * 0.25f)
            assertEquals(
                "Expected live tail blur radius at viewW=$viewW to match computeSoftEraserBlurRadiusPx",
                expectedTailBlur,
                session.getEraserTailBlurRadiusForTest(),
                0.35f
            )
            assertTrue(
                "Expected live tail blur radius (${session.getEraserTailBlurRadiusForTest()}) at viewW=$viewW to tighten below legacy ($legacyTailBlur)",
                session.getEraserTailBlurRadiusForTest() < legacyTailBlur - 1f
            )
            viewBmp.recycle()
        }

        wetBmp.recycle()
    }

    @Test
    fun softEraserLiveBlurRadius_fastToSlowTransition_refreshesWetAndTailMaskFilterCache() {
        val width = 1000
        val height = 1000
        val baseSize = 44f
        val pressure = 0.7f

        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var lastWetMaskFilter: MaskFilter? = null
        val wetCanvas = object : Canvas(wetBmp) {
            override fun drawPath(path: Path, paint: Paint) {
                lastWetMaskFilter = paint.maskFilter
                super.drawPath(path, paint)
            }
        }
        val tailBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var lastTailMaskFilter: MaskFilter? = null
        val tailCanvas = object : Canvas(tailBmp) {
            override fun drawPath(path: Path, paint: Paint) {
                lastTailMaskFilter = paint.maskFilter
                super.drawPath(path, paint)
            }
        }

        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.ERASER,
            colorArgb = 0xFF000000L,
            baseSize = baseSize,
            opacity = 1f,
            isSmartShape = false,
            width = width.toFloat(),
            height = height.toFloat(),
            isSoftEraser = true
        )

        // Phase 1: fast broad sweep with constant pressure
        val active = ArrayList<StrokePoint>()
        var t = 1000L
        var x = 0.10f
        for (i in 0 until 6) {
            active.add(StrokePoint(x = x, y = 0.50f, pressure = pressure, timestamp = t))
            session.appendPoints(wetCanvas, active, includeTail = false)
            x += 0.08f
            t += 4L
        }
        session.drawLiveTailPreview(tailCanvas, active, width.toFloat(), height.toFloat())

        val fastMinWidth = session.getEraserMinWidthPxForTest()
        val fastWetBlur = session.getEraserBlurRadiusForTest()
        val fastTailBlur = session.getEraserTailBlurRadiusForTest()
        val fastWetFilter = lastWetMaskFilter
        val fastTailFilter = lastTailMaskFilter
        assertNotNull("Expected wet BlurMaskFilter during fast phase", fastWetFilter)
        assertNotNull("Expected tail BlurMaskFilter during fast phase", fastTailFilter)

        // Phase 2: abrupt slowdown to precision trimming with the exact same constant pressure
        for (i in 0 until 10) {
            x += 0.003f
            t += 140L
            active.add(StrokePoint(x = x, y = 0.50f, pressure = pressure, timestamp = t))
            session.appendPoints(wetCanvas, active, includeTail = false)
        }
        session.drawLiveTailPreview(tailCanvas, active, width.toFloat(), height.toFloat())

        val slowMinWidth = session.getEraserMinWidthPxForTest()
        val slowWetBlur = session.getEraserBlurRadiusForTest()
        val slowTailBlur = session.getEraserTailBlurRadiusForTest()
        val slowWetFilter = lastWetMaskFilter
        val slowTailFilter = lastTailMaskFilter

        assertTrue(
            "Expected eraserMinWidthPx to shrink on fast->slow transition (fast=$fastMinWidth, slow=$slowMinWidth)",
            slowMinWidth < fastMinWidth - 4f
        )
        assertTrue(
            "Expected wet blur radius to shrink on fast->slow transition (fast=$fastWetBlur, slow=$slowWetBlur)",
            slowWetBlur < fastWetBlur - 0.5f
        )
        assertTrue(
            "Expected tail blur radius to shrink on fast->slow transition (fast=$fastTailBlur, slow=$slowTailBlur)",
            slowTailBlur < fastTailBlur - 0.5f
        )
        assertNotNull("Expected refreshed wet BlurMaskFilter after slowdown", slowWetFilter)
        assertNotNull("Expected refreshed tail BlurMaskFilter after slowdown", slowTailFilter)
        assertNotSame("Expected wet eraserMaskPaint.maskFilter cache to be rebuilt after slowdown", fastWetFilter, slowWetFilter)
        assertNotSame("Expected tail eraserTailPaint.maskFilter cache to be rebuilt after slowdown", fastTailFilter, slowTailFilter)

        wetBmp.recycle()
        tailBmp.recycle()
    }

    @Test
    @Config(sdk = [26])
    fun softEraserLiveBlurRadius_api26HardwareCanvas_clearsBlurMaskFilterAndZeroesRadius() {
        val width = 512
        val height = 512
        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val observedWetFilters = ArrayList<MaskFilter?>()
        val hwWetCanvas = object : Canvas(wetBmp) {
            override fun isHardwareAccelerated(): Boolean = true

            override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
                observedWetFilters.add(paint.maskFilter)
                super.drawCircle(cx, cy, radius, paint)
            }

            override fun drawPath(path: Path, paint: Paint) {
                observedWetFilters.add(paint.maskFilter)
                super.drawPath(path, paint)
            }
        }
        val tailBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val observedTailFilters = ArrayList<MaskFilter?>()
        val hwTailCanvas = object : Canvas(tailBmp) {
            override fun isHardwareAccelerated(): Boolean = true

            override fun drawPath(path: Path, paint: Paint) {
                observedTailFilters.add(paint.maskFilter)
                super.drawPath(path, paint)
            }
        }

        assertFalse(
            "Expected API 26 hardware canvas to disallow BlurMaskFilter",
            StrokeRenderer.isBlurMaskFilterSupported(hwWetCanvas)
        )
        assertFalse(
            "Expected API 26 hardware tail canvas to disallow BlurMaskFilter",
            StrokeRenderer.isBlurMaskFilterSupported(hwTailCanvas)
        )

        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.ERASER,
            colorArgb = 0xFF000000L,
            baseSize = 36f,
            opacity = 1f,
            isSmartShape = false,
            width = width.toFloat(),
            height = height.toFloat(),
            isSoftEraser = true
        )

        val points = List(8) { i ->
            StrokePoint(
                x = 0.20f + i * 0.05f,
                y = 0.50f,
                pressure = 0.7f,
                timestamp = 1000L + i * 40L
            )
        }
        val active = ArrayList<StrokePoint>(points.size)
        for (pt in points) {
            active.add(pt)
            session.appendPoints(hwWetCanvas, active, includeTail = false)
        }
        session.drawLiveTailPreview(hwTailCanvas, active, width.toFloat(), height.toFloat())

        assertTrue("Expected wet eraser draw calls on hardware canvas", observedWetFilters.isNotEmpty())
        assertTrue("Expected tail eraser draw call on hardware canvas", observedTailFilters.isNotEmpty())
        for (filter in observedWetFilters) {
            assertNull("Expected null maskFilter on API 26 hardware wet canvas", filter)
        }
        for (filter in observedTailFilters) {
            assertNull("Expected null maskFilter on API 26 hardware tail canvas", filter)
        }
        assertEquals("Expected eraserBlurRadius == 0f on unsupported hardware canvas", 0f, session.getEraserBlurRadiusForTest(), 1e-6f)
        assertEquals("Expected tail blur radius == 0f on unsupported hardware canvas", 0f, session.getEraserTailBlurRadiusForTest(), 1e-6f)
        assertFalse("Expected eraserMaskPaint.maskFilter cleared on unsupported hardware canvas", session.hasEraserMaskFilterForTest())
        assertFalse("Expected eraserTailPaint.maskFilter cleared on unsupported hardware canvas", session.hasEraserTailMaskFilterForTest())

        wetBmp.recycle()
        tailBmp.recycle()
    }
}
