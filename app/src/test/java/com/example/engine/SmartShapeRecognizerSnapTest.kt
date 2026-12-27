package com.example.engine

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.DrawingSurfaceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmartShapeRecognizerSnapTest {

    private fun makeRectStroke(
        id: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        tool: String = BrushTool.FOUNTAIN_PEN.name
    ): CanvasStroke {
        val corners = listOf(
            StrokePoint(left, top),
            StrokePoint(right, top),
            StrokePoint(right, bottom),
            StrokePoint(left, bottom),
            StrokePoint(left, top)
        )
        val pts = mutableListOf<StrokePoint>()
        for (i in 0 until corners.size - 1) {
            val a = corners[i]
            val b = corners[i + 1]
            for (s in 0..8) {
                if (i > 0 && s == 0) continue
                val t = s / 8f
                pts.add(StrokePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, 0.6f, timestamp = (pts.size * 10L)))
            }
        }
        return CanvasStroke(
            id = id,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            baseSize = 5.5f,
            isSmartShape = true,
            points = pts
        )
    }

    private fun makeCircleStroke(
        id: String,
        cx: Float,
        cy: Float,
        physicalRadius: Float,
        aspect: Float
    ): CanvasStroke {
        val rx = physicalRadius / aspect
        val ry = physicalRadius
        val pts = (0..48).map { i ->
            val a = (i / 48.0) * 2.0 * PI
            StrokePoint(
                x = cx + (cos(a) * rx).toFloat(),
                y = cy + (sin(a) * ry).toFloat(),
                pressure = 0.6f,
                timestamp = i * 10L
            )
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 5.5f,
            isSmartShape = true,
            points = pts
        )
    }

    private fun makeLinePoints(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int = 18): List<StrokePoint> {
        return (0..steps).map { i ->
            val t = i.toFloat() / steps
            StrokePoint(
                x = x0 + (x1 - x0) * t,
                y = y0 + (y1 - y0) * t,
                pressure = 0.6f,
                timestamp = i * 12L
            )
        }
    }

    @Test
    fun circleAndSquare_preserveExactPhysicalAspectRatioOnNonSquareCanvas() {
        for (aspect in listOf(0.75f, 1.33f)) {
            // Near-circle with slight hand-drawn wobble
            val physR = 0.14f
            val rawCircle = (0..40).map { i ->
                val a = (i / 40.0) * 2.0 * PI
                val rx = (physR * 1.06f) / aspect
                val ry = physR * 0.95f
                StrokePoint(
                    x = 0.5f + (cos(a) * rx).toFloat(),
                    y = 0.5f + (sin(a) * ry).toFloat(),
                    pressure = 0.6f,
                    timestamp = i * 10L
                )
            }
            val circleRes = SmartShapeRecognizer.recognize(rawCircle, canvasAspectRatio = aspect)
            assertNotNull("Expected circle recognition for aspect=$aspect", circleRes)
            assertEquals("正圆", circleRes!!.shapeLabel)
            val cMinX = circleRes.points.minOf { it.x }
            val cMaxX = circleRes.points.maxOf { it.x }
            val cMinY = circleRes.points.minOf { it.y }
            val cMaxY = circleRes.points.maxOf { it.y }
            val cPhysW = (cMaxX - cMinX) * aspect
            val cPhysH = cMaxY - cMinY
            assertEquals("Circle physical width and height must match on aspect=$aspect", cPhysH, cPhysW, 0.005f)

            // Near-square on non-square canvas
            val side = 0.22f
            val halfW = (side * 1.05f * 0.5f) / aspect
            val halfH = side * 0.96f * 0.5f
            val rawSquare = makeRectStroke("tmp", 0.5f - halfW, 0.5f - halfH, 0.5f + halfW, 0.5f + halfH).points
            val squareRes = SmartShapeRecognizer.recognize(rawSquare, canvasAspectRatio = aspect)
            assertNotNull("Expected square recognition for aspect=$aspect", squareRes)
            assertEquals("正方形", squareRes!!.shapeLabel)
            val sMinX = squareRes.points.minOf { it.x }
            val sMaxX = squareRes.points.maxOf { it.x }
            val sMinY = squareRes.points.minOf { it.y }
            val sMaxY = squareRes.points.maxOf { it.y }
            val sPhysW = (sMaxX - sMinX) * aspect
            val sPhysH = sMaxY - sMinY
            assertEquals("Square physical width and height must match on aspect=$aspect", sPhysH, sPhysW, 0.005f)
        }
    }

    @Test
    fun shortStrokesAndFastScribbles_doNotFalseTrigger() {
        val tinyStroke = makeLinePoints(0.50f, 0.50f, 0.515f, 0.512f, steps = 8)
        assertNull("Tiny stroke must not trigger SmartShape", SmartShapeRecognizer.recognize(tinyStroke, 0.75f))

        // Fast back-and-forth scribble that starts and ends near the same spot
        val scribble = mutableListOf<StrokePoint>()
        for (i in 0..48) {
            val t = i / 48f
            val x = 0.40f + if (i % 2 == 0) 0.16f * sin(t * PI).toFloat() else -0.04f * sin(t * PI).toFloat()
            val y = 0.40f + 0.14f * sin(t * 2.0 * PI).toFloat()
            scribble.add(StrokePoint(x, y, 0.6f, timestamp = i * 6L))
        }
        scribble.add(scribble.first().copy(timestamp = 49 * 6L))
        assertNull("Chaotic scribble must not falsely snap to a shape", SmartShapeRecognizer.recognize(scribble, 0.75f))
    }

    @Test
    fun straightLine_snapsBothEndpointsToAdjacentRectAndCircleAnchors() {
        val aspect = 0.75f
        val leftRect = makeRectStroke("rect_1", left = 0.10f, top = 0.40f, right = 0.30f, bottom = 0.60f)
        // Right cardinal anchor of leftRect is (0.30, 0.50)
        val rightCircle = makeCircleStroke("circle_1", cx = 0.75f, cy = 0.50f, physicalRadius = 0.09f, aspect = aspect)
        // Left cardinal anchor of rightCircle is (0.75 - 0.09 / 0.75, 0.50) = (0.63, 0.50)
        val expectedCircleLeftX = 0.75f - 0.09f / aspect

        // User draws a line starting slightly off rect's right anchor and ending slightly off circle's left anchor
        val rawLine = makeLinePoints(0.325f, 0.515f, expectedCircleLeftX - 0.022f, 0.485f)
        val result = SmartShapeRecognizer.recognize(
            raw = rawLine,
            canvasAspectRatio = aspect,
            existingStrokes = listOf(leftRect, rightCircle)
        )

        assertNotNull(result)
        assertEquals("连接线", result!!.shapeLabel)
        assertTrue("Start should snap to rect right anchor", result.snappedStart)
        assertTrue("End should snap to circle left anchor", result.snappedEnd)
        assertEquals(2, result.snappedAnchorPoints.size)

        val snappedStart = result.points.first()
        val snappedEnd = result.points.last()
        assertEquals(0.30f, snappedStart.x, 0.005f)
        assertEquals(0.50f, snappedStart.y, 0.005f)
        assertEquals(expectedCircleLeftX, snappedEnd.x, 0.008f)
        assertEquals(0.50f, snappedEnd.y, 0.008f)
    }

    @Test
    fun arrow_snapsTipToTargetShapeAnchorAndIgnoresFarAwayShapes() {
        val aspect = 0.75f
        val targetRect = makeRectStroke("rect_target", left = 0.62f, top = 0.38f, right = 0.86f, bottom = 0.62f)
        // Left cardinal anchor of targetRect is (0.62, 0.50)

        // Draw an arrow from (0.20, 0.50) to (0.595, 0.515) with a small hook flick at the end
        val shaft = makeLinePoints(0.20f, 0.50f, 0.595f, 0.515f, steps = 16)
        val hook = listOf(
            StrokePoint(0.56f, 0.485f, 0.6f, timestamp = 220L),
            StrokePoint(0.54f, 0.470f, 0.6f, timestamp = 240L),
            StrokePoint(0.55f, 0.480f, 0.6f, timestamp = 260L),
            StrokePoint(0.58f, 0.505f, 0.6f, timestamp = 280L),
            StrokePoint(0.555f, 0.545f, 0.6f, timestamp = 300L),
            StrokePoint(0.54f, 0.555f, 0.6f, timestamp = 320L)
        )
        val rawArrow = shaft + hook

        val snapped = SmartShapeRecognizer.recognize(
            raw = rawArrow,
            canvasAspectRatio = aspect,
            existingStrokes = listOf(targetRect)
        )
        assertNotNull(snapped)
        assertEquals("连接箭头", snapped!!.shapeLabel)
        assertFalse("Start far from rect must not snap", snapped.snappedStart)
        assertTrue("Arrow tip near rect anchor must snap", snapped.snappedEnd)
        // Verify the arrow polyline visits the snapped tip (0.62, 0.50)
        assertTrue(
            "Snapped arrow must reach target anchor (0.62, 0.50)",
            snapped.points.any { hypot((it.x - 0.62f) * aspect, it.y - 0.50f) < 0.008f }
        )

        // When target shape is far away, line/arrow must NOT snap
        val farLine = makeLinePoints(0.10f, 0.12f, 0.38f, 0.14f)
        val farResult = SmartShapeRecognizer.recognize(
            raw = farLine,
            canvasAspectRatio = aspect,
            existingStrokes = listOf(targetRect)
        )
        assertNotNull(farResult)
        assertEquals("直线", farResult!!.shapeLabel)
        assertFalse(farResult.hasConnectorSnap)
        assertTrue(farResult.snappedAnchorPoints.isEmpty())
    }

    @Test
    fun eraserStrokes_areNeverUsedAsSnapTargets() {
        val aspect = 0.75f
        val eraserRect = makeRectStroke(
            id = "eraser_1",
            left = 0.10f,
            top = 0.40f,
            right = 0.30f,
            bottom = 0.60f,
            tool = BrushTool.ERASER.name
        )
        val rawLine = makeLinePoints(0.31f, 0.50f, 0.70f, 0.50f)
        val result = SmartShapeRecognizer.recognize(
            raw = rawLine,
            canvasAspectRatio = aspect,
            existingStrokes = listOf(eraserRect)
        )
        assertNotNull(result)
        assertEquals("直线", result!!.shapeLabel)
        assertFalse(result.hasConnectorSnap)
    }

    @Test
    fun drawingSurfaceView_holdTriggersConnectorSnapAndCommitsSnappedStroke() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 750, 1000)

        val existingRect = makeRectStroke("rect_existing", left = 0.10f, top = 0.40f, right = 0.30f, bottom = 0.60f)
        var recognizedBanner: String? = null
        var committedStroke: CanvasStroke? = null
        view.onSmartShapeRecognized = { recognizedBanner = it }
        view.onStrokeCompleted = { committedStroke = it }

        view.updateState(
            strokes = listOf(existingRect),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = true,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        val downTime = SystemClock.uptimeMillis()
        val startX = 0.32f * 750f
        val startY = 0.51f * 1000f
        val endX = 0.72f * 750f
        val endY = 0.50f * 1000f

        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY, 0)
        view.onTouchEvent(down)
        down.recycle()

        for (i in 1..12) {
            val t = i / 12f
            val mx = startX + (endX - startX) * t
            val my = startY + (endY - startY) * t
            val move = MotionEvent.obtain(downTime, downTime + i * 16L, MotionEvent.ACTION_MOVE, mx, my, 0)
            view.onTouchEvent(move)
            move.recycle()
        }

        // Simulate the 0.4s hold firing SmartShapeRecognizer
        view.triggerSmartShapeHoldForTest()

        assertEquals("连接线", recognizedBanner)
        assertEquals(1, view.getSmartShapeSnapAnchorsForTest().size)
        val snapAnchor = view.getSmartShapeSnapAnchorsForTest().first()
        assertEquals(0.30f, snapAnchor.x, 0.006f)
        assertEquals(0.50f, snapAnchor.y, 0.006f)

        val up = MotionEvent.obtain(downTime, downTime + 650L, MotionEvent.ACTION_UP, endX, endY, 0)
        view.onTouchEvent(up)
        up.recycle()

        val committed = committedStroke
        assertNotNull(committed)
        assertTrue(committed!!.isSmartShape)
        assertEquals(0.30f, committed.points.first().x, 0.006f)
        assertEquals(0.50f, committed.points.first().y, 0.006f)
        assertTrue("Snap anchors should clear after stroke commit", view.getSmartShapeSnapAnchorsForTest().isEmpty())
    }
}
