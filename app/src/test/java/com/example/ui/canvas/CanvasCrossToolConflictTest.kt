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

    private fun multiPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        coords: List<Pair<Float, Float>>,
        toolTypes: List<Int> = List(coords.size) { MotionEvent.TOOL_TYPE_FINGER }
    ): MotionEvent {
        val props = Array(coords.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = toolTypes[i]
            }
        }
        val pointerCoords = Array(coords.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = coords[i].first
                y = coords[i].second
                pressure = 0.7f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            coords.size,
            props,
            pointerCoords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            0,
            0
        )
    }

    @Test
    fun rulerWithCircularLoupe_keepsRulerEffectiveAndLocksEdgeForPrecisionStrokes() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        CanvasRulerSelection.setActive(true)
        assertTrue("Ruler should be effective before loupe is enabled", view.isRulerEffective())

        val ruler = view.getRulerStateForTest()
        val expectedTopEdgeNormY = (ruler.centerY - ruler.halfThicknessPx) / 1000f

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

        val loupeRuler = view.getLoupeScreenRulerStateForTest()
        assertNotNull("Loupe-projected ruler state must be available when loupe is active", loupeRuler)
        val nearMagnifiedTopEdgeY = loupeRuler!!.centerY - loupeRuler.halfThicknessPx - 10f

        var committed: CanvasStroke? = null
        view.onStrokeCompleted = { committed = it }

        val t0 = SystemClock.uptimeMillis()
        val down = singleTouch(t0, t0, MotionEvent.ACTION_DOWN, loupeRuler.centerX - 60f, nearMagnifiedTopEdgeY)
        view.onTouchEvent(down)
        assertEquals(
            "Loupe stroke near magnified ruler top edge should lock to NEGATIVE ruler edge",
            CanvasRulerMath.RulerEdge.NEGATIVE,
            view.getActiveStrokeRulerEdgeForTest()
        )

        val move1 = singleTouch(t0, t0 + 16, MotionEvent.ACTION_MOVE, loupeRuler.centerX, nearMagnifiedTopEdgeY - 14f)
        view.onTouchEvent(move1)
        val move2 = singleTouch(t0, t0 + 32, MotionEvent.ACTION_MOVE, loupeRuler.centerX + 60f, nearMagnifiedTopEdgeY + 8f)
        view.onTouchEvent(move2)
        val up = singleTouch(t0, t0 + 48, MotionEvent.ACTION_UP, loupeRuler.centerX + 60f, nearMagnifiedTopEdgeY + 8f)
        view.onTouchEvent(up)

        down.recycle()
        move1.recycle()
        move2.recycle()
        up.recycle()

        val stroke = committed
        assertNotNull("Stroke drawn inside loupe along ruler should commit cleanly", stroke)
        for (pt in stroke!!.points) {
            assertEquals(
                "Every point of loupe ruler-guided stroke must align strictly with true world ruler edge",
                expectedTopEdgeNormY,
                pt.y,
                0.002f
            )
        }

        // Verify angled (45°) ruler under zoomed+panned viewport also aligns strictly in world space
        view.setViewportForTest(scale = 1.5f, ox = -150f, oy = -200f)
        val angledWorldRuler = CanvasRulerState(
            active = true,
            centerX = 360f,
            centerY = 440f,
            angleDeg = 45f,
            halfLengthPx = 300f,
            halfThicknessPx = 36f
        )
        view.setRulerStateForTest(angledWorldRuler)
        val mainScreenAngled = view.getScreenRulerStateForTest()
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = (mainScreenAngled.centerX / 800f).coerceIn(0.25f, 0.75f),
                centerYNorm = (mainScreenAngled.centerY / 1000f).coerceIn(0.25f, 0.75f),
                magnification = 2.0f
            )
        )
        val loupeAngled = view.getLoupeScreenRulerStateForTest()!!
        // Pick a point just outside the POSITIVE normal of the 45° ruler inside the loupe
        val rad45 = (45.0 * PI / 180.0)
        val ux = cos(rad45).toFloat()
        val uy = sin(rad45).toFloat()
        val nx = -uy
        val ny = ux
        val startX = loupeAngled.centerX - 30f * ux + (loupeAngled.halfThicknessPx + 12f) * nx
        val startY = loupeAngled.centerY - 30f * uy + (loupeAngled.halfThicknessPx + 12f) * ny
        val endX = loupeAngled.centerX + 40f * ux + (loupeAngled.halfThicknessPx + 20f) * nx
        val endY = loupeAngled.centerY + 40f * uy + (loupeAngled.halfThicknessPx + 20f) * ny

        committed = null
        val t1 = t0 + 200
        val a0 = singleTouch(t1, t1, MotionEvent.ACTION_DOWN, startX, startY)
        val a1 = singleTouch(t1, t1 + 16, MotionEvent.ACTION_MOVE, endX, endY)
        val a2 = singleTouch(t1, t1 + 32, MotionEvent.ACTION_UP, endX, endY)
        view.onTouchEvent(a0)
        assertEquals(CanvasRulerMath.RulerEdge.POSITIVE, view.getActiveStrokeRulerEdgeForTest())
        view.onTouchEvent(a1)
        view.onTouchEvent(a2)
        a0.recycle(); a1.recycle(); a2.recycle()

        val angledStroke = committed
        assertNotNull("Angled loupe ruler stroke under zoomed viewport should commit", angledStroke)
        for (pt in angledStroke!!.points) {
            val worldX = pt.x * 800f
            val worldY = pt.y * 1000f
            val (mainX, mainY) = CanvasRulerMath.canvasToScreenPoint(worldX, worldY, 1.5f, -150f, -200f)
            val distPx = CanvasRulerMath.distanceToLongEdge(
                x = mainX,
                y = mainY,
                state = mainScreenAngled,
                edge = CanvasRulerMath.RulerEdge.POSITIVE
            )
            assertTrue(
                "Angled loupe stroke point must lie on true main-viewport ruler edge (dist=$distPx)",
                distPx < 1.0f
            )
        }
    }

    @Test
    fun rulerWithCircularLoupe_rendersMagnifiedRulerInsideLoupeClipOnly() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.45f,
                magnification = 2.5f
            )
        )
        val withoutRulerBmp = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(withoutRulerBmp))

        CanvasRulerSelection.setActive(true)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 450f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 40f
            )
        )
        val withRulerBmp = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(withRulerBmp))

        // Sample inside the loupe over the magnified ruler body (top edge tick area at y = 450 - 100 + 8 = 358)
        var changedPixelsInsideLoupe = 0
        for (x in 340..460 step 4) {
            for (y in 352..445 step 4) {
                if (withoutRulerBmp.getPixel(x, y) != withRulerBmp.getPixel(x, y)) {
                    changedPixelsInsideLoupe++
                }
            }
        }
        withoutRulerBmp.recycle()
        withRulerBmp.recycle()

        assertTrue(
            "Magnified physical ruler must visibly render inside the circular loupe clip (changedPixels=$changedPixelsInsideLoupe)",
            changedPixelsInsideLoupe > 50
        )
    }

    @Test
    fun rulerWithCircularLoupe_stylusBodyHitProvidesVisibleFeedbackAndOutsideMagnifiedBodyDrawsFreely() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        CanvasRulerSelection.setActive(true)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 450f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 40f
            )
        )
        // Loupe positioned slightly above ruler:
        // Main-viewport ruler spans y in [410..490].
        // Magnified (2.5x) loupe ruler centered at 380 + (450-380)*2.5 = 555, halfThickness = 100 -> y in [455..655].
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 400f / 800f,
                centerYNorm = 380f / 1000f,
                magnification = 2.5f
            )
        )

        var committedCount = 0
        view.onStrokeCompleted = { committedCount++ }

        // 1. Stylus landing INSIDE the magnified ruler body inside the loupe (y = 500 in [455..655])
        //    must not silently swallow without feedback: sets visible blocked feedback and clears on UP
        val t0 = SystemClock.uptimeMillis()
        val bodyDown = multiPointerEvent(
            t0, t0, MotionEvent.ACTION_DOWN,
            listOf(400f to 500f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val bodyUp = multiPointerEvent(
            t0, t0 + 24, MotionEvent.ACTION_UP,
            listOf(400f to 500f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        view.onTouchEvent(bodyDown)
        assertFalse("Stylus inside magnified ruler body must not start ink stroke", view.isDrawingStrokeForTest())
        assertFalse("Stylus inside magnified ruler body must not drag ruler", view.isSingleFingerRulerDraggingForTest())
        assertTrue(
            "Stylus inside magnified ruler body must activate visible blocked feedback",
            view.isStylusBlockedOnRulerBodyForTest()
        )
        view.onTouchEvent(bodyUp)
        assertFalse(
            "Stylus blocked feedback must clear on ACTION_UP",
            view.isStylusBlockedOnRulerBodyForTest()
        )
        bodyDown.recycle(); bodyUp.recycle()
        assertEquals(0, committedCount)

        // 2. Stylus landing at (400, 360) -> inside loupe draw zone, OUTSIDE magnified ruler body ([455..655])
        //    and outside 24dp snap band (455 - 72 = 383), must draw freely without being swallowed.
        //    Even at (400, 420) which WOULD have hit the unmagnified main-viewport ruler [410..490],
        //    it is strictly outside the magnified ruler body (y=420 < 455) and within its 24dp snap band,
        //    so it locks to the visible NEGATIVE edge instead of being silently swallowed!
        val t1 = t0 + 100
        val edgeDown = multiPointerEvent(
            t1, t1, MotionEvent.ACTION_DOWN,
            listOf(370f to 420f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val edgeMove = multiPointerEvent(
            t1, t1 + 16, MotionEvent.ACTION_MOVE,
            listOf(430f to 420f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val edgeUp = multiPointerEvent(
            t1, t1 + 32, MotionEvent.ACTION_UP,
            listOf(430f to 420f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        view.onTouchEvent(edgeDown)
        assertTrue("Stylus outside magnified ruler body must start stroke instead of being swallowed", view.isDrawingStrokeForTest())
        assertEquals(CanvasRulerMath.RulerEdge.NEGATIVE, view.getActiveStrokeRulerEdgeForTest())
        view.onTouchEvent(edgeMove)
        view.onTouchEvent(edgeUp)
        edgeDown.recycle(); edgeMove.recycle(); edgeUp.recycle()
        assertEquals("Stroke outside magnified ruler body must commit cleanly", 1, committedCount)
    }

    @Test
    fun rulerWithCircularLoupe_twoFingerPinchPrioritizesLoupeOverOverlappingRulerAndAllowsOutsideRulerTransform() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        CanvasRulerSelection.setActive(true)
        val initialRuler = CanvasRulerState(
            active = true,
            centerX = 400f,
            centerY = 500f,
            angleDeg = 0f,
            halfLengthPx = 340f,
            halfThicknessPx = 50f
        )
        view.setRulerStateForTest(initialRuler)
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = 2.5f
            )
        )

        // 1. Two-finger pinch directly inside the overlapping loupe must control the loupe, NOT the ruler behind it
        val t0 = SystemClock.uptimeMillis()
        val p0Down = multiPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(340f to 500f))
        val p1Down = multiPointerEvent(
            t0, t0 + 8,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(340f to 500f, 460f to 500f)
        )
        // Spread fingers outward to increase loupe magnification and slightly rotate (which would rotate ruler if hijacked)
        val pMove = multiPointerEvent(
            t0, t0 + 24,
            MotionEvent.ACTION_MOVE,
            listOf(300f to 470f, 500f to 530f)
        )
        val p1Up = multiPointerEvent(
            t0, t0 + 40,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(300f to 470f, 500f to 530f)
        )
        val p0Up = multiPointerEvent(t0, t0 + 48, MotionEvent.ACTION_UP, listOf(300f to 470f))

        view.onTouchEvent(p0Down)
        view.onTouchEvent(p1Down)
        assertTrue("Overlapping two-finger pinch must be owned by top-most loupe", view.isPinchingLoupeForTest())
        assertFalse("Behind ruler must NOT hijack two-finger pinch over loupe", view.isTwoFingerRulerTransformingForTest())
        view.onTouchEvent(pMove)
        view.onTouchEvent(p1Up)
        view.onTouchEvent(p0Up)
        listOf(p0Down, p1Down, pMove, p1Up, p0Up).forEach { it.recycle() }

        assertTrue(
            "Loupe magnification should increase after outward pinch (got ${view.getLoupeStateForTest().magnification})",
            view.getLoupeStateForTest().magnification > 2.8f
        )
        val rulerAfterLoupePinch = view.getRulerStateForTest()
        assertEquals("Ruler centerX must remain unchanged during loupe pinch", initialRuler.centerX, rulerAfterLoupePinch.centerX, 0.01f)
        assertEquals("Ruler centerY must remain unchanged during loupe pinch", initialRuler.centerY, rulerAfterLoupePinch.centerY, 0.01f)
        assertEquals("Ruler angle must remain unchanged during loupe pinch", initialRuler.angleDeg, rulerAfterLoupePinch.angleDeg, 0.01f)

        // 2. Move loupe to top-left corner and perform two-finger rotate+translate on the exposed ruler outside the loupe
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.20f,
                centerYNorm = 0.20f,
                magnification = 2.5f
            )
        )
        val rulerOutside = CanvasRulerState(
            active = true,
            centerX = 480f,
            centerY = 720f,
            angleDeg = 0f,
            halfLengthPx = 300f,
            halfThicknessPx = 50f
        )
        view.setRulerStateForTest(rulerOutside)
        val loupeBeforeOutsideGesture = view.getLoupeStateForTest()

        val t1 = t0 + 200
        val r0Down = multiPointerEvent(t1, t1, MotionEvent.ACTION_DOWN, listOf(400f to 720f))
        val r1Down = multiPointerEvent(
            t1, t1 + 8,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(400f to 720f, 560f to 720f)
        )
        val rMove = multiPointerEvent(
            t1, t1 + 24,
            MotionEvent.ACTION_MOVE,
            listOf(420f to 680f, 580f to 780f)
        )
        val r1Up = multiPointerEvent(
            t1, t1 + 40,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(420f to 680f, 580f to 780f)
        )
        val r0Up = multiPointerEvent(t1, t1 + 48, MotionEvent.ACTION_UP, listOf(420f to 680f))

        view.onTouchEvent(r0Down)
        view.onTouchEvent(r1Down)
        assertTrue("Two-finger gesture on ruler outside loupe must transform ruler", view.isTwoFingerRulerTransformingForTest())
        assertFalse("Loupe must not capture two-finger gesture outside loupe", view.isPinchingLoupeForTest())
        view.onTouchEvent(rMove)
        view.onTouchEvent(r1Up)
        view.onTouchEvent(r0Up)
        listOf(r0Down, r1Down, rMove, r1Up, r0Up).forEach { it.recycle() }

        val rulerAfterTransform = view.getRulerStateForTest()
        assertTrue("Ruler should rotate when manipulated outside loupe", rulerAfterTransform.angleDeg > 10f)
        assertTrue("Ruler should translate when manipulated outside loupe", abs(rulerAfterTransform.centerX - rulerOutside.centerX) > 10f)
        assertEquals("Loupe magnification must remain unchanged", loupeBeforeOutsideGesture.magnification, view.getLoupeStateForTest().magnification, 0.001f)
        assertEquals(
            "Loupe-projected ruler angle must stay immediately synchronized with updated ruler",
            rulerAfterTransform.angleDeg,
            view.getLoupeScreenRulerStateForTest()!!.angleDeg,
            0.01f
        )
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
