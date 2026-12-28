package com.example.ui.canvas

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class LassoLongStrokeResampleTest {

    private fun rectPolygon(left: Float, top: Float, right: Float, bottom: Float): List<StrokePoint> = listOf(
        StrokePoint(left, top),
        StrokePoint(right, top),
        StrokePoint(right, bottom),
        StrokePoint(left, bottom)
    )

    /**
     * Builds a serpentine multi-row stroke spanning [rows] horizontal passes across [0.10..0.90]
     * on a 1000x1000 canvas. With 20 rows, total arc length is ~16,800 px (> 12,000 px),
     * far exceeding the legacy 2048-point fixed-4px cap (~8,192 px).
     */
    private fun buildSerpentineLongStroke(
        id: String = "long_serpentine",
        rows: Int = 20,
        pointsPerRow: Int = 2
    ): CanvasStroke {
        val pts = ArrayList<StrokePoint>(rows * pointsPerRow)
        var t = 0L
        for (r in 0 until rows) {
            val y = 0.05f + r * (0.90f / (rows - 1).coerceAtLeast(1))
            val leftToRight = (r % 2 == 0)
            for (c in 0 until pointsPerRow) {
                val frac = if (pointsPerRow <= 1) 0f else c.toFloat() / (pointsPerRow - 1)
                val x = if (leftToRight) 0.10f + 0.80f * frac else 0.90f - 0.80f * frac
                pts.add(StrokePoint(x = x, y = y, pressure = 0.65f, timestamp = t))
                t += 16L
            }
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 10f,
            opacity = 1f,
            points = pts
        )
    }

    private fun computePolylineLengthPx(points: List<StrokePoint>, w: Float, h: Float): Float {
        var total = 0f
        for (i in 0 until points.size - 1) {
            total += hypot((points[i + 1].x - points[i].x) * w, (points[i + 1].y - points[i].y) * h)
        }
        return total
    }

    @Test
    fun longStrokeOver12000Px_lassoStartCorner_preservesFullUnselectedTailWithoutTruncation() {
        val canvasW = 1000f
        val canvasH = 1000f
        val longStroke = buildSerpentineLongStroke(rows = 20, pointsPerRow = 3)
        val totalLenPx = computePolylineLengthPx(longStroke.points, canvasW, canvasH)
        assertTrue("Test stroke must exceed 12000px, got $totalLenPx", totalLenPx > 12_000f)

        val expectedTailEnd = longStroke.points.last()
        val expectedLateInflection = longStroke.points[longStroke.points.size - 4]

        // Lasso only the very beginning of row 0: x in [0.05..0.30], y in [0.02..0.08]
        val lasso = rectPolygon(0.05f, 0.02f, 0.30f, 0.08f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(longStroke),
            lassoPolygon = lasso,
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )

        assertTrue("Expected stroke to be clipped", result.didModifyStrokes)
        assertEquals("Expected 1 selected fragment near stroke start", 1, result.selectedIds.size)

        val selectedStrokes = result.updatedStrokes.filter { it.id in result.selectedIds }
        val remainingStrokes = result.updatedStrokes.filter { it.id !in result.selectedIds }
        assertEquals(1, selectedStrokes.size)
        assertEquals("Expected 1 continuous remaining tail fragment", 1, remainingStrokes.size)

        val remainingPts = remainingStrokes.first().points
        val actualEnd = remainingPts.last()
        assertEquals("Tail endpoint X must be preserved exactly", expectedTailEnd.x, actualEnd.x, 1e-5f)
        assertEquals("Tail endpoint Y must be preserved exactly", expectedTailEnd.y, actualEnd.y, 1e-5f)

        // Verify a late inflection vertex near the tail is also preserved
        assertTrue(
            "Late inflection vertex near tail must be preserved",
            remainingPts.any { abs(it.x - expectedLateInflection.x) < 1e-5f && abs(it.y - expectedLateInflection.y) < 1e-5f }
        )

        // Verify combined path length of selected + remaining matches original length without tail loss
        val selectedLen = computePolylineLengthPx(selectedStrokes.first().points, canvasW, canvasH)
        val remainingLen = computePolylineLengthPx(remainingPts, canvasW, canvasH)
        assertTrue(
            "Combined length (${selectedLen + remainingLen}px) must stay close to original (${totalLenPx}px) with zero tail truncation",
            (selectedLen + remainingLen) > totalLenPx - 30f
        )
    }

    @Test
    fun longStrokeOver12000Px_withMoreThan2048RawVertices_preservesFullTailToLastPoint() {
        val canvasW = 1000f
        val canvasH = 1000f
        // 20 rows * 130 points/row = 2600 raw vertices (> MAX_RESAMPLED_POINTS=2048), ~16,800 px
        val denseLongStroke = buildSerpentineLongStroke(id = "dense_long", rows = 20, pointsPerRow = 130)
        assertTrue("Raw vertex count must exceed 2048", denseLongStroke.points.size > 2048)
        val totalLenPx = computePolylineLengthPx(denseLongStroke.points, canvasW, canvasH)
        assertTrue("Dense stroke must exceed 12000px, got $totalLenPx", totalLenPx > 12_000f)

        val expectedEnd = denseLongStroke.points.last()
        val lasso = rectPolygon(0.05f, 0.02f, 0.30f, 0.08f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(denseLongStroke),
            lassoPolygon = lasso,
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )

        assertTrue(result.didModifyStrokes)
        val remaining = result.updatedStrokes.filter { it.id !in result.selectedIds }
        assertEquals(1, remaining.size)
        val actualEnd = remaining.first().points.last()
        assertEquals("Dense long stroke tail endpoint X must be preserved", expectedEnd.x, actualEnd.x, 1e-5f)
        assertEquals("Dense long stroke tail endpoint Y must be preserved", expectedEnd.y, actualEnd.y, 1e-5f)
    }

    @Test
    fun longStrokeOver12000Px_withTailEraser_removesErasedTailBandAndKeepsVisibleTailSegments() {
        val canvasW = 1000f
        val canvasH = 1000f
        val longStroke = buildSerpentineLongStroke(id = "long_with_eraser", rows = 20, pointsPerRow = 3)
        val totalLenPx = computePolylineLengthPx(longStroke.points, canvasW, canvasH)
        assertTrue("Test stroke must exceed 12000px, got $totalLenPx", totalLenPx > 12_000f)

        // Last row (row 19, odd -> right-to-left from x=0.90 to x=0.10) is at y = 0.95f.
        // Place a vertical eraser cutting cleanly across the middle of the last row at x = 0.50f, y in [0.92..0.98].
        val lastRowY = longStroke.points.last().y
        val tailEraser = CanvasStroke(
            id = "eraser_tail",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 36f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.50f, lastRowY - 0.005f, pressure = 0.8f, timestamp = 5000L),
                StrokePoint(0.50f, lastRowY + 0.005f, pressure = 0.8f, timestamp = 5100L)
            )
        )

        // Lasso only the beginning corner on row 0
        val lasso = rectPolygon(0.05f, 0.02f, 0.30f, 0.08f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(longStroke, tailEraser),
            lassoPolygon = lasso,
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )

        assertTrue(result.didModifyStrokes)
        assertEquals(1, result.selectedIds.size)

        val remainingPenRuns = result.updatedStrokes.filter {
            it.tool == BrushTool.FOUNTAIN_PEN.name && it.id !in result.selectedIds
        }
        // The unselected portion should split into 2 visible runs: before the erased tail band and after it
        assertEquals("Expected 2 remaining visible runs split by the tail eraser", 2, remainingPenRuns.size)

        // None of the remaining points on the last row should lie inside the erased center band around x = 0.50
        for (run in remainingPenRuns) {
            assertTrue(
                "Erased band at tail (x in 0.485..0.515, y ~= $lastRowY) must be cleanly removed",
                run.points.none { abs(it.y - lastRowY) < 0.01f && it.x in 0.485f..0.515f }
            )
        }

        // The visible tail segment after the eraser must still reach the exact original endpoint (0.10, 0.95)
        val expectedEnd = longStroke.points.last()
        val tailRunAfterEraser = remainingPenRuns.last()
        assertEquals("Visible tail after eraser must preserve endpoint X", expectedEnd.x, tailRunAfterEraser.points.last().x, 1e-5f)
        assertEquals("Visible tail after eraser must preserve endpoint Y", expectedEnd.y, tailRunAfterEraser.points.last().y, 1e-5f)
    }

    @Test
    fun normalLengthStroke_preservesExactResamplePrecisionAndZeroSplitFastPath() {
        val canvasW = 1000f
        val canvasH = 1000f
        // 800px stroke across 2 segments (400px each): at base step 4.0f, each segment -> 100 steps -> 201 points
        val normalPoints = listOf(
            StrokePoint(0.10f, 0.50f, pressure = 0.5f, timestamp = 0L),
            StrokePoint(0.50f, 0.50f, pressure = 0.7f, timestamp = 100L),
            StrokePoint(0.90f, 0.50f, pressure = 0.9f, timestamp = 200L)
        )
        val resampled = LassoStrokeGeometry.resampleStrokePoints(normalPoints, canvasW, canvasH)
        assertEquals("800px stroke at 4px step must produce exactly 201 points", 201, resampled.size)
        assertEquals(normalPoints.first(), resampled.first())
        assertEquals(normalPoints.last(), resampled.last())
        // Verify uniform 4px spacing (0.004 normalized)
        for (i in 0 until resampled.size - 1) {
            val dxPx = abs(resampled[i + 1].x - resampled[i].x) * canvasW
            assertEquals("Expected 4.0px step at segment $i", 4.0f, dxPx, 1e-3f)
        }

        // Verify zero-split fast path when entire normal stroke is inside the lasso with no erasers
        val stroke = CanvasStroke(
            id = "normal_fast_path",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = normalPoints
        )
        val enclosingLasso = rectPolygon(0.05f, 0.40f, 0.95f, 0.60f)
        val clipResult = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(stroke),
            lassoPolygon = enclosingLasso,
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )
        assertFalse("Fully enclosed stroke without erasers must keep zero-split fast path", clipResult.didModifyStrokes)
        assertEquals(setOf("normal_fast_path"), clipResult.selectedIds)
        assertEquals(1, clipResult.updatedStrokes.size)
        assertEquals(normalPoints, clipResult.updatedStrokes.first().points)
    }
}
