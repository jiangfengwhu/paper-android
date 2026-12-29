package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.SmartShapeRecognizer
import com.example.engine.StrokeRenderer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CanvasCrossToolConflictTest {

    @Before
    fun setUp() {
        CanvasRulerSelection.resetForTest()
        RollerPatternSelection.resetForTest()
    }

    @After
    fun tearDown() {
        CanvasRulerSelection.resetForTest()
        RollerPatternSelection.resetForTest()
    }

    private fun createMeasuredView(
        width: Int = 800,
        height: Int = 1000,
        strokes: List<CanvasStroke> = emptyList(),
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        selectedLassoIds: Set<String> = emptySet(),
        eyedropperActive: Boolean = false,
        loupeActive: Boolean = false
    ): DrawingSurfaceView {
        val context: Context = ApplicationProvider.getApplicationContext()
        return DrawingSurfaceView(context).apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, width, height)
            updateState(
                strokes = strokes,
                photos = emptyList(),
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
                selectedLassoIds = selectedLassoIds,
                eyedropperActive = eyedropperActive,
                loupeActive = loupeActive
            )
        }
    }

    private fun singleTouch(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float
    ): MotionEvent = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)

    private fun polygonArea(points: List<StrokePoint>): Float {
        if (points.size < 3) return 0f
        var sum = 0f
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) * 0.5f
    }

    private fun makeClosedCircleStroke(
        id: String,
        tool: BrushTool,
        cx: Float,
        cy: Float,
        radius: Float,
        segments: Int = 32
    ): CanvasStroke {
        val pts = (0..segments).map { i ->
            val theta = (2.0 * PI * i / segments).toFloat()
            StrokePoint(
                x = cx + cos(theta) * radius,
                y = cy + sin(theta) * radius,
                pressure = 0.6f,
                timestamp = 1000L + i * 16L
            )
        }
        return CanvasStroke(
            id = id,
            tool = tool.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = tool.defaultSize,
            opacity = 1f,
            points = pts
        )
    }

    @Test
    fun rulerWithCircularLoupe_keepsRulerEffectiveAndLocksEdgeForPrecisionStrokes() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        CanvasRulerSelection.setActive(true)
        assertTrue("Ruler should be effective before loupe is enabled", view.isRulerEffective())

        val ruler = view.getRulerStateForTest()
        val nearTopEdgeY = ruler.centerY - ruler.halfThicknessPx - 6f

        // Enable circular zoom loupe centered directly over the ruler region
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = ruler.centerX / 800f,
                centerYNorm = ruler.centerY / 1000f,
                magnification = 2.5f
            )
        )
        assertTrue("isRulerEffective() must remain true while circular loupe is active", view.isRulerEffective())

        var committed: CanvasStroke? = null
        view.onStrokeCompleted = { committed = it }

        val t0 = SystemClock.uptimeMillis()
        val down = singleTouch(t0, t0, MotionEvent.ACTION_DOWN, ruler.centerX - 30f, nearTopEdgeY)
        view.onTouchEvent(down)
        assertEquals(
            "Loupe stroke near ruler edge should lock to NEGATIVE ruler edge",
            CanvasRulerMath.RulerEdge.NEGATIVE,
            view.getActiveStrokeRulerEdgeForTest()
        )

        val move1 = singleTouch(t0, t0 + 16, MotionEvent.ACTION_MOVE, ruler.centerX, nearTopEdgeY - 12f)
        view.onTouchEvent(move1)
        val move2 = singleTouch(t0, t0 + 32, MotionEvent.ACTION_MOVE, ruler.centerX + 30f, nearTopEdgeY + 8f)
        view.onTouchEvent(move2)
        val up = singleTouch(t0, t0 + 48, MotionEvent.ACTION_UP, ruler.centerX + 30f, nearTopEdgeY + 8f)
        view.onTouchEvent(up)

        down.recycle()
        move1.recycle()
        move2.recycle()
        up.recycle()

        val stroke = committed
        assertNotNull("Stroke drawn inside loupe along ruler should commit cleanly", stroke)
        val minY = stroke!!.points.minOf { it.y }
        val maxY = stroke.points.maxOf { it.y }
        assertTrue("Ruler-guided stroke inside loupe should remain straight along edge", (maxY - minY) < 0.005f)
    }

    @Test
    fun quickEyedropperActive_hidesRulerAndNonColoringToolsNeverArmQuickEyedropper() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        CanvasRulerSelection.setActive(true)
        assertTrue("Ruler should be effective initially", view.isRulerEffective())

        // Long-press away from ruler with a coloring tool activates quick eyedropper and hides ruler
        val t0 = SystemClock.uptimeMillis()
        val down = singleTouch(t0, t0, MotionEvent.ACTION_DOWN, 120f, 120f)
        view.onTouchEvent(down)
        assertTrue("Coloring tool should arm quick eyedropper on press", view.isQuickEyedropperPendingForTest())

        view.triggerQuickEyedropperHoldForTest()
        assertTrue("Quick eyedropper should be active after hold", view.isQuickEyedropperActiveForTest())
        assertFalse("isRulerEffective() must return false while quick eyedropper is active", view.isRulerEffective())

        val up = singleTouch(t0, t0 + 500, MotionEvent.ACTION_UP, 120f, 120f)
        view.onTouchEvent(up)
        down.recycle()
        up.recycle()

        assertFalse(view.isQuickEyedropperActiveForTest())
        assertTrue("Ruler should become effective again after quick eyedropper finishes", view.isRulerEffective())

        // Non-coloring tools (ERASER, SPOTLIGHT, SMUDGE) must never arm or activate quick eyedropper
        CanvasRulerSelection.setActive(false)
        for (nonColorTool in listOf(BrushTool.ERASER, BrushTool.SPOTLIGHT, BrushTool.SMUDGE)) {
            view.updateState(
                strokes = emptyList(),
                photos = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = nonColorTool,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = true,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = false
            )
            val t = SystemClock.uptimeMillis()
            val d = singleTouch(t, t, MotionEvent.ACTION_DOWN, 200f, 200f)
            view.onTouchEvent(d)
            assertFalse(
                "Quick eyedropper must not arm for ${nonColorTool.name}",
                view.isQuickEyedropperPendingForTest()
            )
            view.triggerQuickEyedropperHoldForTest()
            assertFalse(
                "Quick eyedropper must not activate for ${nonColorTool.name}",
                view.isQuickEyedropperActiveForTest()
            )
            val u = singleTouch(t, t + 500, MotionEvent.ACTION_UP, 200f, 200f)
            view.onTouchEvent(u)
            d.recycle()
            u.recycle()
        }
    }

    @Test
    fun fillToolNearActiveRuler_locksToEdgeAndProjectsStraightBoundary() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FILL)
        CanvasRulerSelection.setActive(true)
        assertTrue(view.isRulerEffective())

        val ruler = view.getRulerStateForTest()
        val startX = ruler.centerX - 120f
        val startY = ruler.centerY - ruler.halfThicknessPx - 6f
        val expectedEdgeNormY = (ruler.centerY - ruler.halfThicknessPx) / 1000f

        var committedFill: CanvasStroke? = null
        view.onStrokeCompleted = { committedFill = it }

        val t0 = SystemClock.uptimeMillis()
        val e0 = singleTouch(t0, t0, MotionEvent.ACTION_DOWN, startX, startY)
        view.onTouchEvent(e0)
        assertEquals(
            "BrushTool.FILL near ruler edge should lock to NEGATIVE ruler edge",
            CanvasRulerMath.RulerEdge.NEGATIVE,
            view.getActiveStrokeRulerEdgeForTest()
        )

        val e1 = singleTouch(t0, t0 + 16, MotionEvent.ACTION_MOVE, startX + 200f, startY - 24f)
        view.onTouchEvent(e1)
        val e2 = singleTouch(t0, t0 + 32, MotionEvent.ACTION_UP, startX + 260f, startY + 12f)
        view.onTouchEvent(e2)
        listOf(e0, e1, e2).forEach { it.recycle() }

        val fillStroke = committedFill
        assertNotNull("FILL stroke should commit", fillStroke)
        assertEquals(BrushTool.FILL.name, fillStroke!!.tool)
        for (pt in fillStroke.points) {
            assertEquals(
                "FILL stroke near ruler edge should project cleanly onto straight edge",
                expectedEdgeNormY,
                pt.y,
                0.002f
            )
        }

        // Regression guard: normal line drawing tool (FOUNTAIN_PEN) still locks to ruler edge
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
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
            eyedropperActive = false,
            loupeActive = false
        )
        val t1 = SystemClock.uptimeMillis()
        val p0 = singleTouch(t1, t1, MotionEvent.ACTION_DOWN, startX, startY)
        view.onTouchEvent(p0)
        assertNotNull("FOUNTAIN_PEN near ruler edge should still lock to ruler", view.getActiveStrokeRulerEdgeForTest())
        val p1 = singleTouch(t1, t1 + 16, MotionEvent.ACTION_UP, startX + 120f, startY)
        view.onTouchEvent(p1)
        p0.recycle()
        p1.recycle()
    }

    @Test
    fun lassoSelectsAndTransformsSpotlightStroke_andEyedropperSamplesDimmedColor() {
        val spotlightStroke = makeClosedCircleStroke(
            id = "s_spotlight_1",
            tool = BrushTool.SPOTLIGHT,
            cx = 0.25f,
            cy = 0.25f,
            radius = 0.09f
        )
        val eraserStroke = makeClosedCircleStroke(
            id = "s_eraser_1",
            tool = BrushTool.ERASER,
            cx = 0.25f,
            cy = 0.25f,
            radius = 0.05f
        )

        val view = createMeasuredView(
            width = 1000,
            height = 1000,
            strokes = listOf(spotlightStroke, eraserStroke),
            tool = BrushTool.CUT_LASSO
        )

        // 1. Verify eyedropper composites spotlight dimming overlay accurately
        val dimmedColor = view.sampleCompositedColorAt(800f, 800f)
        val brightColor = view.sampleCompositedColorAt(250f, 250f)
        val expectedDimChannel = (255f * (1f - StrokeRenderer.SPOTLIGHT_DIM_ALPHA / 255f)).toInt()
        assertTrue(
            "Sampled color outside spotlight cutout should be dimmed (~$expectedDimChannel), got R=${Color.red(dimmedColor)}",
            Color.red(dimmedColor) in (expectedDimChannel - 18)..(expectedDimChannel + 18) &&
                Color.green(dimmedColor) in (expectedDimChannel - 18)..(expectedDimChannel + 18) &&
                Color.blue(dimmedColor) in (expectedDimChannel - 18)..(expectedDimChannel + 18)
        )
        assertTrue(
            "Sampled color inside spotlight cutout should remain bright paper white, got R=${Color.red(brightColor)}",
            Color.red(brightColor) >= 245 && Color.green(brightColor) >= 245 && Color.blue(brightColor) >= 245
        )

        // 2. Verify lasso selects Spotlight stroke while still excluding Eraser stroke
        var selectedIds: Set<String> = emptySet()
        view.onLassoSelectionChanged = { selectedIds = it }

        val t0 = SystemClock.uptimeMillis()
        val l0 = singleTouch(t0, t0, MotionEvent.ACTION_DOWN, 100f, 100f)
        val l1 = singleTouch(t0, t0 + 16, MotionEvent.ACTION_MOVE, 400f, 100f)
        val l2 = singleTouch(t0, t0 + 32, MotionEvent.ACTION_MOVE, 400f, 400f)
        val l3 = singleTouch(t0, t0 + 48, MotionEvent.ACTION_MOVE, 100f, 400f)
        val l4 = singleTouch(t0, t0 + 64, MotionEvent.ACTION_UP, 100f, 100f)
        listOf(l0, l1, l2, l3, l4).forEach {
            view.onTouchEvent(it)
            it.recycle()
        }

        assertTrue("Lasso should select Spotlight stroke", spotlightStroke.id in selectedIds)
        assertFalse("Lasso must still exclude Eraser stroke", eraserStroke.id in selectedIds)

        // 3. Verify dragging a selected Spotlight stroke moves its live cutout preview and commits transform
        view.updateState(
            strokes = listOf(spotlightStroke),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = true,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = setOf(spotlightStroke.id),
            eyedropperActive = false,
            loupeActive = false
        )

        var committedIds: Set<String>? = null
        var committedDx = 0f
        var committedDy = 0f
        view.onLassoTransformCommitted = { ids, dx, dy, _, _, _, _, _ ->
            committedIds = ids
            committedDx = dx
            committedDy = dy
        }

        val t1 = SystemClock.uptimeMillis()
        val d0 = singleTouch(t1, t1, MotionEvent.ACTION_DOWN, 250f, 250f)
        val d1 = singleTouch(t1, t1 + 16, MotionEvent.ACTION_MOVE, 650f, 650f)
        view.onTouchEvent(d0)
        view.onTouchEvent(d1)

        // Render live drag preview to bitmap and confirm spotlight cutout moved from (250,250) to (650,650)
        val previewBmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(previewBmp))
        val oldCenterPixel = previewBmp.getPixel(250, 250)
        val newCenterPixel = previewBmp.getPixel(650, 650)
        previewBmp.recycle()

        assertTrue(
            "During lasso drag, new spotlight center (650,650) should be illuminated, got R=${Color.red(newCenterPixel)}",
            Color.red(newCenterPixel) >= 240
        )
        assertTrue(
            "During lasso drag, old spotlight center (250,250) should be dimmed, got R=${Color.red(oldCenterPixel)}",
            Color.red(oldCenterPixel) <= 160
        )

        val d2 = singleTouch(t1, t1 + 32, MotionEvent.ACTION_UP, 650f, 650f)
        view.onTouchEvent(d2)
        listOf(d0, d1, d2).forEach { it.recycle() }

        assertEquals(setOf(spotlightStroke.id), committedIds)
        assertTrue("Transform dx should reflect drag (~0.40), got $committedDx", abs(committedDx - 0.40f) < 0.05f)
        assertTrue("Transform dy should reflect drag (~0.40), got $committedDy", abs(committedDy - 0.40f) < 0.05f)
    }

    @Test
    fun smartShapeRecognizer_excludesClosedSpotlightLoopFromConnectorSnapTargets() {
        val spotlightCircle = makeClosedCircleStroke(
            id = "s_spot_circle",
            tool = BrushTool.SPOTLIGHT,
            cx = 0.30f,
            cy = 0.50f,
            radius = 0.10f
        )
        val inkCircle = makeClosedCircleStroke(
            id = "s_ink_circle",
            tool = BrushTool.FOUNTAIN_PEN,
            cx = 0.30f,
            cy = 0.50f,
            radius = 0.10f
        )

        // Draw a straight horizontal line starting right near the circle's right cardinal boundary (0.40, 0.50)
        val linePoints = (0..12).map { i ->
            val t = i / 12f
            StrokePoint(
                x = 0.405f + t * 0.35f,
                y = 0.50f,
                pressure = 0.6f,
                timestamp = 2000L + i * 16L
            )
        }

        val spotRecognized = SmartShapeRecognizer.recognize(
            raw = linePoints,
            canvasAspectRatio = 1f,
            existingStrokes = listOf(spotlightCircle)
        )
        assertNotNull("Line should still be recognized as a SmartShape line", spotRecognized)
        assertFalse(
            "Connector must not snap to closed Spotlight loop start",
            spotRecognized!!.snappedStart
        )
        assertFalse(
            "Connector must not snap to closed Spotlight loop end",
            spotRecognized.snappedEnd
        )
        assertTrue(
            "No snap anchors should be reported for Spotlight loop",
            spotRecognized.snappedAnchorPoints.isEmpty()
        )

        val liveSpotAnchors = SmartShapeRecognizer.findLiveConnectorSnapAnchors(
            raw = linePoints,
            canvasAspectRatio = 1f,
            existingStrokes = listOf(spotlightCircle)
        )
        assertTrue(
            "Live snap preview must exclude closed Spotlight loops",
            liveSpotAnchors.isEmpty()
        )

        // Control check: identical closed FOUNTAIN_PEN circle IS snapped to
        val inkRecognized = SmartShapeRecognizer.recognize(
            raw = linePoints,
            canvasAspectRatio = 1f,
            existingStrokes = listOf(inkCircle)
        )
        assertNotNull(inkRecognized)
        assertTrue(
            "Control check: identical closed FOUNTAIN_PEN circle should still snap connector",
            inkRecognized!!.snappedStart
        )
        assertTrue(inkRecognized.snappedAnchorPoints.isNotEmpty())
    }
}
