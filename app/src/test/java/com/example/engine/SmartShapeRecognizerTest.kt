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
class SmartShapeRecognizerTest {

    private fun makePolygonPoints(
        vertices: List<Pair<Float, Float>>,
        stepsPerEdge: Int = 12
    ): List<StrokePoint> {
        val pts = mutableListOf<StrokePoint>()
        for (i in 0 until vertices.size - 1) {
            val (x0, y0) = vertices[i]
            val (x1, y1) = vertices[i + 1]
            for (s in 0..stepsPerEdge) {
                if (i > 0 && s == 0) continue
                val t = s.toFloat() / stepsPerEdge
                pts.add(
                    StrokePoint(
                        x = x0 + (x1 - x0) * t,
                        y = y0 + (y1 - y0) * t,
                        pressure = 0.6f,
                        timestamp = pts.size * 10L
                    )
                )
            }
        }
        return pts
    }

    private fun makeRotatedRectPoints(
        cx: Float,
        cy: Float,
        physW: Float,
        physH: Float,
        angleDeg: Double,
        aspect: Float
    ): List<StrokePoint> {
        val rad = Math.toRadians(angleDeg)
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val hw = physW * 0.5f
        val hh = physH * 0.5f
        val local = listOf(
            -hw to -hh,
            hw to -hh,
            hw to hh,
            -hw to hh,
            -hw to -hh
        )
        val normVerts = local.map { (lx, ly) ->
            val rx = lx * cosA - ly * sinA
            val ry = lx * sinA + ly * cosA
            (cx + rx / aspect) to (cy + ry)
        }
        return makePolygonPoints(normVerts, stepsPerEdge = 10)
    }

    private fun makeRectStroke(
        id: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): CanvasStroke {
        val pts = makePolygonPoints(
            listOf(left to top, right to top, right to bottom, left to bottom, left to top),
            stepsPerEdge = 8
        )
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 5.5f,
            isSmartShape = true,
            points = pts
        )
    }

    private fun createConfiguredView(
        tool: BrushTool,
        strokes: List<CanvasStroke> = emptyList(),
        width: Int = 750,
        height: Int = 1000
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        view.updateState(
            strokes = strokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = tool,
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
        return view
    }

    @Test
    fun arbitraryOrientationTriangles_invertedLeftRightAndTilted_areRecognized() {
        val aspect = 0.75f

        // 1. Inverted triangle (apex at bottom)
        val inverted = makePolygonPoints(
            listOf(0.25f to 0.30f, 0.75f to 0.30f, 0.50f to 0.70f, 0.25f to 0.30f)
        )
        val invRes = SmartShapeRecognizer.recognize(inverted, canvasAspectRatio = aspect)
        assertNotNull("Inverted triangle should be recognized", invRes)
        assertEquals("三角形", invRes!!.shapeLabel)
        assertTrue(
            "Inverted triangle must retain bottom apex near (0.50, 0.70)",
            invRes.points.any { hypot((it.x - 0.50f) * aspect, it.y - 0.70f) < 0.02f }
        )

        // 2. Right-pointing triangle
        val rightTri = makePolygonPoints(
            listOf(0.25f to 0.25f, 0.75f to 0.50f, 0.25f to 0.75f, 0.25f to 0.25f)
        )
        val rightRes = SmartShapeRecognizer.recognize(rightTri, canvasAspectRatio = aspect)
        assertNotNull("Right-pointing triangle should be recognized", rightRes)
        assertEquals("三角形", rightRes!!.shapeLabel)
        assertTrue(
            "Right-pointing triangle must retain right apex near (0.75, 0.50)",
            rightRes.points.any { hypot((it.x - 0.75f) * aspect, it.y - 0.50f) < 0.02f }
        )

        // 3. Left-pointing triangle
        val leftTri = makePolygonPoints(
            listOf(0.75f to 0.25f, 0.25f to 0.50f, 0.75f to 0.75f, 0.75f to 0.25f)
        )
        val leftRes = SmartShapeRecognizer.recognize(leftTri, canvasAspectRatio = aspect)
        assertNotNull("Left-pointing triangle should be recognized", leftRes)
        assertEquals("三角形", leftRes!!.shapeLabel)
        assertTrue(
            "Left-pointing triangle must retain left apex near (0.25, 0.50)",
            leftRes.points.any { hypot((it.x - 0.25f) * aspect, it.y - 0.50f) < 0.02f }
        )

        // 4. Tilted arbitrary triangle (~35 deg)
        val tilted = makePolygonPoints(
            listOf(0.32f to 0.24f, 0.76f to 0.42f, 0.44f to 0.72f, 0.32f to 0.24f)
        )
        val tiltedRes = SmartShapeRecognizer.recognize(tilted, canvasAspectRatio = aspect)
        assertNotNull("Tilted triangle should be recognized", tiltedRes)
        assertEquals("三角形", tiltedRes!!.shapeLabel)
    }

    @Test
    fun rotatedRectangleAndDiamond_areRecognizedWithoutRegressingAxisAlignedShapes() {
        val aspect = 0.75f

        // 1. 30-degree tilted rectangle
        val tiltedRect = makeRotatedRectPoints(
            cx = 0.50f,
            cy = 0.50f,
            physW = 0.34f,
            physH = 0.18f,
            angleDeg = 30.0,
            aspect = aspect
        )
        val tiltedRes = SmartShapeRecognizer.recognize(tiltedRect, canvasAspectRatio = aspect)
        assertNotNull("30-degree rotated rectangle should be recognized", tiltedRes)
        assertEquals("矩形", tiltedRes!!.shapeLabel)

        // 2. 45-degree diamond (rotated square)
        val diamond = makeRotatedRectPoints(
            cx = 0.50f,
            cy = 0.50f,
            physW = 0.24f,
            physH = 0.24f,
            angleDeg = 45.0,
            aspect = aspect
        )
        val diamondRes = SmartShapeRecognizer.recognize(diamond, canvasAspectRatio = aspect)
        assertNotNull("45-degree diamond should be recognized", diamondRes)
        assertEquals("菱形", diamondRes!!.shapeLabel)

        // 3. Horizontal rectangle remains crisp axis-aligned "矩形"
        val horizRect = makePolygonPoints(
            listOf(0.18f to 0.35f, 0.82f to 0.35f, 0.82f to 0.65f, 0.18f to 0.65f, 0.18f to 0.35f)
        )
        val horizRes = SmartShapeRecognizer.recognize(horizRect, canvasAspectRatio = aspect)
        assertNotNull(horizRes)
        assertEquals("矩形", horizRes!!.shapeLabel)

        // 4. Ellipse remains "椭圆"
        val ellipse = (0..48).map { i ->
            val a = (i / 48.0) * 2.0 * PI
            StrokePoint(
                x = 0.50f + (cos(a) * 0.28f).toFloat(),
                y = 0.50f + (sin(a) * 0.12f).toFloat(),
                pressure = 0.6f,
                timestamp = i * 10L
            )
        }
        val ellipseRes = SmartShapeRecognizer.recognize(ellipse, canvasAspectRatio = aspect)
        assertNotNull(ellipseRes)
        assertEquals("椭圆", ellipseRes!!.shapeLabel)
    }

    @Test
    fun arrow_detectsTipByCurvatureAtArbitraryRatioAndAvoidsRetracing() {
        val aspect = 0.75f

        // Long dense shaft (30 points) + short hook (4 points) => tip is at ~88% index, not 72%!
        val longShaft = (0..30).map { i ->
            val t = i / 30f
            StrokePoint(0.15f + 0.55f * t, 0.50f, 0.6f, timestamp = i * 8L)
        }
        val shortHook = listOf(
            StrokePoint(0.67f, 0.475f, 0.6f, timestamp = 260L),
            StrokePoint(0.645f, 0.455f, 0.6f, timestamp = 275L),
            StrokePoint(0.625f, 0.440f, 0.6f, timestamp = 290L),
            StrokePoint(0.610f, 0.430f, 0.6f, timestamp = 305L)
        )
        val lateTipArrow = longShaft + shortHook
        val res = SmartShapeRecognizer.recognize(lateTipArrow, canvasAspectRatio = aspect)
        assertNotNull("Arrow with tip at ~88% index should be recognized", res)
        assertEquals("箭头", res!!.shapeLabel)
        assertEquals(SmartShapeRecognizer.ShapeKind.ARROW, res.shapeKind)
        val endPoint = res.endPoint!!
        assertEquals(0.70f, endPoint.x, 0.015f)
        assertEquals(0.50f, endPoint.y, 0.015f)

        // Verify zero retracing: no consecutive segments reverse direction by ~180 deg,
        // and no two non-adjacent segments overlap in opposite directions.
        val pts = res.points
        for (i in 1 until pts.lastIndex) {
            val ax = (pts[i].x - pts[i - 1].x) * aspect
            val ay = pts[i].y - pts[i - 1].y
            val bx = (pts[i + 1].x - pts[i].x) * aspect
            val by = pts[i + 1].y - pts[i].y
            val lenA = hypot(ax, ay)
            val lenB = hypot(bx, by)
            if (lenA > 1e-4f && lenB > 1e-4f) {
                val cosAngle = (ax * bx + ay * by) / (lenA * lenB)
                assertTrue(
                    "Arrow polyline must not retrace 180 deg at index $i (cos=$cosAngle)",
                    cosAngle > -0.95f
                )
            }
        }
    }

    @Test
    fun fillTool_recognizesClosedShapesAndIgnoresOpenLines() {
        val aspect = 0.75f
        val rawLine = (0..16).map { i ->
            StrokePoint(0.20f + 0.50f * (i / 16f), 0.50f, 0.6f, timestamp = i * 10L)
        }
        assertNull(
            "Fill closedShapesOnly must ignore straight lines",
            SmartShapeRecognizer.recognize(rawLine, canvasAspectRatio = aspect, closedShapesOnly = true)
        )

        val view = createConfiguredView(tool = BrushTool.FILL)
        var recognizedLabel: String? = null
        var committedStroke: CanvasStroke? = null
        view.onSmartShapeRecognized = { recognizedLabel = it }
        view.onStrokeCompleted = { committedStroke = it }

        // Draw a closed triangle with BrushTool.FILL
        val downTime = SystemClock.uptimeMillis()
        val triPts = makePolygonPoints(
            listOf(0.50f to 0.25f, 0.75f to 0.70f, 0.25f to 0.70f, 0.50f to 0.25f),
            stepsPerEdge = 8
        )
        val first = triPts.first()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, first.x * 750f, first.y * 1000f, 0)
        view.onTouchEvent(down)
        down.recycle()

        triPts.drop(1).forEachIndexed { idx, pt ->
            val move = MotionEvent.obtain(
                downTime,
                downTime + (idx + 1) * 12L,
                MotionEvent.ACTION_MOVE,
                pt.x * 750f,
                pt.y * 1000f,
                0
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        view.triggerSmartShapeHoldForTest()
        assertEquals("三角形", recognizedLabel)
        assertTrue(view.isSmartShapeAppliedForTest())

        val last = triPts.last()
        val up = MotionEvent.obtain(downTime, downTime + 700L, MotionEvent.ACTION_UP, last.x * 750f, last.y * 1000f, 0)
        view.onTouchEvent(up)
        up.recycle()

        val committedFill = committedStroke!!
        assertEquals(BrushTool.FILL.name, committedFill.tool)
        assertTrue(committedFill.isSmartShape)
    }

    @Test
    fun drawingSurfaceView_liveAnchorPreviewAndPostSnapAdjustMode() {
        val leftRect = makeRectStroke("rect_left", left = 0.10f, top = 0.40f, right = 0.30f, bottom = 0.60f)
        val rightRect = makeRectStroke("rect_right", left = 0.70f, top = 0.40f, right = 0.90f, bottom = 0.60f)
        val view = createConfiguredView(tool = BrushTool.FOUNTAIN_PEN, strokes = listOf(leftRect, rightRect))

        var recognizedLabel: String? = null
        var committedStroke: CanvasStroke? = null
        view.onSmartShapeRecognized = { recognizedLabel = it }
        view.onStrokeCompleted = { committedStroke = it }

        // Density-scaled hold tolerance is at least 8dp * density
        assertTrue(view.getSmartShapeHoldTolerancePxForTest() >= DrawingSurfaceView.SMART_SHAPE_HOLD_TOLERANCE_DP)

        val downTime = SystemClock.uptimeMillis()
        // Start near leftRect's right anchor (0.30, 0.50) and draw toward center (0.55, 0.50)
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 0.315f * 750f, 0.505f * 1000f, 0)
        view.onTouchEvent(down)
        down.recycle()

        for (i in 1..10) {
            val t = i / 10f
            val x = (0.315f + (0.55f - 0.315f) * t) * 750f
            val y = 0.505f * 1000f
            val move = MotionEvent.obtain(downTime, downTime + i * 16L, MotionEvent.ACTION_MOVE, x, y, 0)
            view.onTouchEvent(move)
            move.recycle()
        }

        // Before 400ms hold, live anchor preview should already highlight leftRect's anchor
        assertFalse(view.isSmartShapeAppliedForTest())
        assertTrue(
            "Expected live anchor preview before 400ms hold",
            view.getLiveSnapPreviewAnchorsForTest().isNotEmpty()
        )

        // Trigger 400ms snap
        view.triggerSmartShapeHoldForTest()
        assertTrue(view.isSmartShapeAppliedForTest())
        assertEquals("连接线", recognizedLabel)
        assertTrue("Live preview anchors clear once snapped", view.getLiveSnapPreviewAnchorsForTest().isEmpty())
        assertEquals(1, view.getSmartShapeSnapAnchorsForTest().size)

        // Now keep holding and drag endpoint near rightRect's left anchor (0.70, 0.50)
        val dragToRight = MotionEvent.obtain(
            downTime,
            downTime + 650L,
            MotionEvent.ACTION_MOVE,
            0.685f * 750f,
            0.505f * 1000f,
            0
        )
        view.onTouchEvent(dragToRight)
        dragToRight.recycle()

        assertTrue("Must remain in adjust mode instead of cancelling snap", view.isSmartShapeAppliedForTest())
        assertEquals(2, view.getSmartShapeSnapAnchorsForTest().size)

        val up = MotionEvent.obtain(downTime, downTime + 720L, MotionEvent.ACTION_UP, 0.685f * 750f, 0.505f * 1000f, 0)
        view.onTouchEvent(up)
        up.recycle()

        val committed = committedStroke
        assertNotNull(committed)
        assertTrue(committed!!.isSmartShape)
        assertEquals(0.30f, committed.points.first().x, 0.006f)
        assertEquals(0.70f, committed.points.last().x, 0.006f)
        assertEquals(0.50f, committed.points.last().y, 0.006f)
    }

    @Test
    fun drawingSurfaceView_closedShapePostSnapDragScalesWithoutCancelling() {
        val view = createConfiguredView(tool = BrushTool.FOUNTAIN_PEN)
        var committedStroke: CanvasStroke? = null
        view.onStrokeCompleted = { committedStroke = it }

        val aspect = 750f / 1000f
        val downTime = SystemClock.uptimeMillis()
        val physR = 0.10f
        val rawCircle = (0..36).map { i ->
            val a = (i / 36.0) * 2.0 * PI
            StrokePoint(
                x = 0.50f + (cos(a) * physR / aspect).toFloat(),
                y = 0.50f + (sin(a) * physR).toFloat(),
                pressure = 0.6f,
                timestamp = i * 10L
            )
        }
        val first = rawCircle.first()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, first.x * 750f, first.y * 1000f, 0)
        view.onTouchEvent(down)
        down.recycle()

        rawCircle.drop(1).forEachIndexed { idx, pt ->
            val move = MotionEvent.obtain(
                downTime,
                downTime + (idx + 1) * 10L,
                MotionEvent.ACTION_MOVE,
                pt.x * 750f,
                pt.y * 1000f,
                0
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        view.triggerSmartShapeHoldForTest()
        assertTrue(view.isSmartShapeAppliedForTest())
        val initialPts = view.getSmartShapePointsForTest()!!
        val initialWidth = initialPts.maxOf { it.x } - initialPts.minOf { it.x }

        // Drag outward to ~1.5x radius from center (0.50, 0.50) along +X
        val dragOut = MotionEvent.obtain(
            downTime,
            downTime + 600L,
            MotionEvent.ACTION_MOVE,
            (0.50f + (physR * 1.5f) / aspect) * 750f,
            0.50f * 1000f,
            0
        )
        view.onTouchEvent(dragOut)
        dragOut.recycle()

        assertTrue("Closed shape must remain snapped in adjust mode", view.isSmartShapeAppliedForTest())
        val scaledPts = view.getSmartShapePointsForTest()!!
        val scaledWidth = scaledPts.maxOf { it.x } - scaledPts.minOf { it.x }
        assertTrue("Dragging outward should scale up the snapped circle", scaledWidth > initialWidth * 1.35f)

        val up = MotionEvent.obtain(
            downTime,
            downTime + 650L,
            MotionEvent.ACTION_UP,
            (0.50f + (physR * 1.5f) / aspect) * 750f,
            0.50f * 1000f,
            0
        )
        view.onTouchEvent(up)
        up.recycle()

        val committedCircle = committedStroke!!
        assertTrue(committedCircle.isSmartShape)
        val committedWidth = committedCircle.points.maxOf { it.x } - committedCircle.points.minOf { it.x }
        assertEquals(scaledWidth, committedWidth, 0.002f)
        assertTrue(abs(committedWidth - initialWidth) > 0.05f)
    }
}
