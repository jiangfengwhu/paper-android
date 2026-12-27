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
}
