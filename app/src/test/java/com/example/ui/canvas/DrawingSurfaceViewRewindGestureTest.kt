package com.example.ui.canvas

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class DrawingSurfaceViewRewindGestureTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // -------------------------------------------------------------------------
    // 1. Two-Finger Rewind Gesture Recognition & Micro-Adjustment Tests
    // -------------------------------------------------------------------------

    @Test
    fun twoFingerRewind_naturalSpeed60HzAnd120HzSmallSteps_triggersRewindWithoutZooming() {
        val stepSizes = listOf(0.015f, 0.025f) // 120Hz & 60Hz natural angular steps
        for (stepRad in stepSizes) {
            val surface = createLaidOutSurfaceView(1000, 2000)
            var undoCount = 0
            var redoCount = 0
            val activeEvents = mutableListOf<Pair<Boolean, Boolean>>()
            val dialAngles = mutableListOf<Float>()
            surface.onUndoRequested = { undoCount++ }
            surface.onRedoRequested = { redoCount++ }
            surface.onRewindActiveChanged = { active, isBack -> activeEvents.add(active to isBack) }
            surface.onRewindAngleChanged = { deg -> dialAngles.add(deg) }

            val radius = 140f
            val cx = 500f
            val cy = 1000f
            val downTime = SystemClock.uptimeMillis()

            // Rotate CCW by 0.45 rad total in small frames (stepRad each)
            val totalSteps = (0.45f / stepRad).toInt() + 1
            dispatchTwoFingerRotation(
                view = surface,
                cx = cx,
                cy = cy,
                startAngle = 0f,
                radius = radius,
                stepRadii = List(totalSteps) { radius },
                stepAngles = List(totalSteps) { -stepRad },
                downTime = downTime,
                frameIntervalMs = if (stepRad < 0.02f) 8L else 16L,
                liftAtEnd = true
            )

            assertTrue("Expected Rewind activation for stepRad=$stepRad", activeEvents.any { it.first && it.second })
            assertEquals("Expected Rewind to deactivate on lift for stepRad=$stepRad", false, activeEvents.last().first)
            assertEquals("Expected 1 undo step for 0.45 rad CCW (stepRad=$stepRad)", 1, undoCount)
            assertEquals("Expected 0 redo steps", 0, redoCount)
            assertTrue("Expected dial angles to update continuously", dialAngles.size >= 5)
            assertEquals(
                "Natural two-finger rotation must not zoom viewport (stepRad=$stepRad)",
                1.0f,
                getPrivateFloat(surface, "viewScale"),
                0.001f
            )
        }
    }

    @Test
    fun twoFingerRewind_slowMicroAdjustment_dropsZeroFramesAndTriggersUndoThenRedo() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        val activeEvents = mutableListOf<Pair<Boolean, Boolean>>()
        val dialAngles = mutableListOf<Float>()
        surface.onUndoRequested = { undoCount++ }
        surface.onRedoRequested = { redoCount++ }
        surface.onRewindActiveChanged = { active, isBack -> activeEvents.add(active to isBack) }
        surface.onRewindAngleChanged = { deg -> dialAngles.add(deg) }

        val cx = 500f
        val cy = 1000f
        val radius = 150f
        val downTime = SystemClock.uptimeMillis()

        // First rotate CCW 0.40 rad in tiny 0.01f rad frames (well below old 0.032f floor)
        // Then reverse CW 0.42 rad in tiny 0.01f rad frames
        val ccwSteps = List(40) { -0.01f }
        val cwSteps = List(42) { 0.01f }
        val allSteps = ccwSteps + cwSteps

        dispatchTwoFingerRotation(
            view = surface,
            cx = cx,
            cy = cy,
            startAngle = 0f,
            radius = radius,
            stepRadii = List(allSteps.size) { radius },
            stepAngles = allSteps,
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )

        assertEquals("Expected 1 undo step from slow CCW micro-adjustment", 1, undoCount)
        assertEquals("Expected 1 redo step from slow CW micro-adjustment", 1, redoCount)
        assertTrue("Expected direction to flip to redo (isBack=false)", activeEvents.any { it.first && !it.second })
        // After entering at ~14th frame, remaining 68 frames must all emit dial angle updates without dropping any
        assertTrue("Expected continuous zero-drop dial angle updates, got ${dialAngles.size}", dialAngles.size >= 68)
    }

    @Test
    fun twoFingerRewind_crossingPiBoundary_doesNotJumpOrInvert() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        val dialAngles = mutableListOf<Float>()
        surface.onUndoRequested = { undoCount++ }
        surface.onRedoRequested = { redoCount++ }
        surface.onRewindAngleChanged = { deg -> dialAngles.add(deg) }

        val cx = 500f
        val cy = 1000f
        val radius = 140f
        val downTime = SystemClock.uptimeMillis()

        // Start right near +PI - 0.05 rad and rotate CW (+0.02f per frame for 25 frames = +0.50 rad) across +PI -> -PI
        dispatchTwoFingerRotation(
            view = surface,
            cx = cx,
            cy = cy,
            startAngle = (PI - 0.05).toFloat(),
            radius = radius,
            stepRadii = List(25) { radius },
            stepAngles = List(25) { 0.02f },
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )

        assertEquals("Crossing +PI->-PI CW must trigger 1 redo step", 1, redoCount)
        assertEquals("Crossing +PI->-PI CW must never invert into undo", 0, undoCount)
        assertTrue("Expected monotonically increasing dial angle", dialAngles.zipWithNext().all { (a, b) -> b >= a - 0.01f })
        assertTrue("Total dial rotation should stay near 28.6 deg, got ${dialAngles.last()}", abs(dialAngles.last() - 28.65f) < 3f)
    }

    @Test
    fun twoFingerRewind_firesActiveCallbackImmediatelyOnLockAndSuppressesRemainingFingerAfterPointerUp() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)
        var undoCount = 0
        var strokeCount = 0
        var viewportChangedAfterLift = false
        val activeEvents = mutableListOf<Pair<Boolean, Boolean>>()
        val deltaEvents = mutableListOf<Int>()
        surface.onUndoRequested = { undoCount++ }
        surface.onStrokeCompleted = { strokeCount++ }
        surface.onRewindActiveChanged = { active, isBack -> activeEvents.add(active to isBack) }
        surface.onRewindDeltaChanged = { delta -> deltaEvents.add(delta) }

        val cx = 500f
        val cy = 1000f
        val radius = 140f
        val downTime = SystemClock.uptimeMillis()

        // Rotate only 0.18 rad CCW: enough to lock Rewind (>= 0.14 rad) but NOT yet enough for first undo (< 0.34 rad)
        val endTime = dispatchTwoFingerRotation(
            view = surface,
            cx = cx,
            cy = cy,
            startAngle = 0f,
            radius = radius,
            stepRadii = List(9) { radius },
            stepAngles = List(9) { -0.02f },
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = false
        )

        assertEquals("Rewind must activate before first undo step", 1, activeEvents.size)
        assertEquals(true to true, activeEvents.first())
        assertEquals("First undo step should not have fired yet at 0.18 rad", 0, undoCount)

        // Lift finger 1 (ACTION_POINTER_UP) while finger 0 stays down
        val finalAngle = -0.18f
        val x0 = cx - cos(finalAngle) * radius
        val y0 = cy - sin(finalAngle) * radius
        val x1 = cx + cos(finalAngle) * radius
        val y1 = cy + sin(finalAngle) * radius
        val up1 = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = endTime + 16L,
            action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(x0, x1),
            ys = floatArrayOf(y0, y1)
        )
        surface.onTouchEvent(up1)
        up1.recycle()

        assertEquals("Lifting one finger must immediately deactivate Rewind", false, activeEvents.last().first)
        assertEquals("Lifting one finger must reset rewind delta to 0", 0, deltaEvents.last())

        // Remaining single finger drags across screen -> must NOT draw or pan!
        val offsetXBefore = getPrivateFloat(surface, "offsetX")
        val offsetYBefore = getPrivateFloat(surface, "offsetY")
        surface.onViewportChanged = { _, _, _ -> viewportChangedAfterLift = true }

        val dragRemaining = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = endTime + 32L,
            action = MotionEvent.ACTION_MOVE,
            pointerId = 0,
            toolType = MotionEvent.TOOL_TYPE_FINGER,
            x = x0 + 180f,
            y = y0 + 140f
        )
        surface.onTouchEvent(dragRemaining)
        dragRemaining.recycle()

        val up0 = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = endTime + 48L,
            action = MotionEvent.ACTION_UP,
            pointerId = 0,
            toolType = MotionEvent.TOOL_TYPE_FINGER,
            x = x0 + 180f,
            y = y0 + 140f
        )
        surface.onTouchEvent(up0)
        up0.recycle()

        assertFalse("Remaining finger after Rewind must not pan viewport", viewportChangedAfterLift)
        assertEquals(offsetXBefore, getPrivateFloat(surface, "offsetX"), 0.001f)
        assertEquals(offsetYBefore, getPrivateFloat(surface, "offsetY"), 0.001f)
        assertEquals("Remaining finger after Rewind must not commit a stroke", 0, strokeCount)
        assertEquals("Lifting fingers after Rewind must not trigger quick tap undo", 0, undoCount)
    }

    @Test
    fun twoFingerPinchZoom_locksOutRewindEvenIfFingersRotateLater() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var rewindActivated = false
        surface.onUndoRequested = { undoCount++ }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }

        val cx = 500f
        val cy = 1000f
        val startRadius = 100f
        val downTime = SystemClock.uptimeMillis()

        // First 6 frames: deliberate pinch zoom out to 1.4x radius (spanChangeRatio = 0.40 > 0.18 -> locks viewport)
        // Next 25 frames: rotate CCW by 0.50 rad at constant span
        val radii = List(6) { i -> startRadius * (1f + 0.07f * (i + 1)) } + List(25) { startRadius * 1.42f }
        val angles = List(6) { 0f } + List(25) { -0.02f }

        dispatchTwoFingerRotation(
            view = surface,
            cx = cx,
            cy = cy,
            startAngle = 0f,
            radius = startRadius,
            stepRadii = radii,
            stepAngles = angles,
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )

        assertFalse("Deliberate pinch zoom must lock out Rewind for the rest of the gesture", rewindActivated)
        assertEquals("Must not trigger undo after pinch zoom locked viewport", 0, undoCount)
        assertTrue("Expected canvas to zoom in above 1.2x", getPrivateFloat(surface, "viewScale") > 1.2f)
    }

    @Test
    fun twoFingerRewind_whenDisabled_neverTriggersRewindAndAllowsZoom() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = false, rewindEnabled = false)
        var undoCount = 0
        var rewindActivated = false
        surface.onUndoRequested = { undoCount++ }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }

        val cx = 500f
        val cy = 1000f
        val startRadius = 120f
        val downTime = SystemClock.uptimeMillis()

        // Rotate + slightly scale -> must go directly to zoom/pan without activating Rewind
        dispatchTwoFingerRotation(
            view = surface,
            cx = cx,
            cy = cy,
            startAngle = 0f,
            radius = startRadius,
            stepRadii = List(25) { i -> startRadius + i * 2f },
            stepAngles = List(25) { -0.02f },
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )

        assertFalse("Rewind must not activate when rewindGestureEnabled=false", rewindActivated)
        assertEquals(0, undoCount)
        assertTrue("Expected zoom to respond when Rewind is disabled", getPrivateFloat(surface, "viewScale") > 1.2f)
    }

    @Test
    fun quickTwoFingerTapUndo_andThreeFingerTapRedo_remainIntact() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        surface.onUndoRequested = { undoCount++ }
        surface.onRedoRequested = { redoCount++ }

        // Two-finger quick tap -> Undo
        val t0 = SystemClock.uptimeMillis()
        dispatchQuickMultiFingerTap(surface, pointerCount = 2, downTime = t0)
        assertEquals("Two-finger quick tap must trigger undo", 1, undoCount)
        assertEquals(0, redoCount)

        // Three-finger quick tap -> Redo
        dispatchQuickMultiFingerTap(surface, pointerCount = 3, downTime = t0 + 500L)
        assertEquals(1, undoCount)
        assertEquals("Three-finger quick tap must trigger redo", 1, redoCount)
    }

    // -------------------------------------------------------------------------
    // 2. Stylus Palm Rejection Protection Tests
    // -------------------------------------------------------------------------

    @Test
    fun palmRejectionEnabled_palmLandingDuringActiveStylusStroke_doesNotInterruptOrCancelStroke() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)

        val committedStrokes = mutableListOf<CanvasStroke>()
        val drawingActiveEvents = mutableListOf<Boolean>()
        var viewportTransforming = false
        var undoCount = 0
        surface.onStrokeCompleted = { committedStrokes.add(it) }
        surface.onDrawingActiveChanged = { drawingActiveEvents.add(it) }
        surface.onViewportTransformingChanged = { if (it) viewportTransforming = true }
        surface.onUndoRequested = { undoCount++ }

        val downTime = SystemClock.uptimeMillis()

        // 1. Stylus (pointerId=10) starts drawing at (200, 400)
        val downStylus = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = downTime,
            action = MotionEvent.ACTION_DOWN,
            pointerId = 10,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            x = 200f,
            y = 400f
        )
        surface.onTouchEvent(downStylus)
        downStylus.recycle()

        // 2. Stylus moves to (250, 450)
        val moveStylus1 = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = downTime + 16L,
            action = MotionEvent.ACTION_MOVE,
            pointerId = 10,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            x = 250f,
            y = 450f
        )
        surface.onTouchEvent(moveStylus1)
        moveStylus1.recycle()

        // 3. Palm/Finger (pointerId=20) lands at (800, 1600) -> MUST be silently ignored
        val palmDown = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = downTime + 32L,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(10, 20),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(250f, 800f),
            ys = floatArrayOf(450f, 1600f)
        )
        surface.onTouchEvent(palmDown)
        palmDown.recycle()

        // 4. Both stylus and palm move -> MUST only sample stylus (300, 500), never palm (850, 1700)
        val moveBoth = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = downTime + 48L,
            action = MotionEvent.ACTION_MOVE,
            pointerIds = intArrayOf(10, 20),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(300f, 850f),
            ys = floatArrayOf(500f, 1700f)
        )
        surface.onTouchEvent(moveBoth)
        moveBoth.recycle()

        // 5. Palm lifts (ACTION_POINTER_UP for pointer index 1, id=20) -> MUST NOT end stylus stroke
        val palmUp = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = downTime + 64L,
            action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(10, 20),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(300f, 850f),
            ys = floatArrayOf(500f, 1700f)
        )
        surface.onTouchEvent(palmUp)
        palmUp.recycle()

        assertEquals("Stroke must still be active after palm lifts", 0, committedStrokes.size)
        assertEquals("Drawing active should still be true without interruption", listOf(true), drawingActiveEvents)

        // 6. Stylus continues moving to (360, 560) and lifts (ACTION_UP)
        val moveStylus2 = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = downTime + 80L,
            action = MotionEvent.ACTION_MOVE,
            pointerId = 10,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            x = 360f,
            y = 560f
        )
        surface.onTouchEvent(moveStylus2)
        moveStylus2.recycle()

        val upStylus = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = downTime + 96L,
            action = MotionEvent.ACTION_UP,
            pointerId = 10,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            x = 360f,
            y = 560f
        )
        surface.onTouchEvent(upStylus)
        upStylus.recycle()

        assertFalse("Palm landing during stylus stroke must never enter viewport transforming", viewportTransforming)
        assertEquals("Must not trigger 2-finger tap undo", 0, undoCount)
        assertEquals("Complete stylus stroke must be committed", 1, committedStrokes.size)
        val pts = committedStrokes.first().points
        assertEquals("Expected all 4 stylus points", 4, pts.size)
        assertTrue("No palm coordinates (x > 0.7) may leak into stylus stroke", pts.all { it.x < 0.5f })
        assertEquals(0.20f, pts.first().x, 0.01f)
        assertEquals(0.36f, pts.last().x, 0.01f)
        assertEquals(listOf(true, false), drawingActiveEvents)
    }

    @Test
    fun palmRejectionEnabled_stylusLiftsWhilePalmStillResting_commitsStrokeAndIgnoresRemainingPalm() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)

        val committedStrokes = mutableListOf<CanvasStroke>()
        var viewportChanged = false
        surface.onStrokeCompleted = { committedStrokes.add(it) }
        surface.onViewportChanged = { _, _, _ -> viewportChanged = true }

        val downTime = SystemClock.uptimeMillis()

        // Stylus (id=10) down & move
        surface.onTouchEvent(
            obtainSinglePointerEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 10, MotionEvent.TOOL_TYPE_STYLUS, 200f, 400f)
        )
        surface.onTouchEvent(
            obtainSinglePointerEvent(downTime, downTime + 16L, MotionEvent.ACTION_MOVE, 10, MotionEvent.TOOL_TYPE_STYLUS, 280f, 480f)
        )
        // Palm (id=20) lands while stylus is writing
        surface.onTouchEvent(
            obtainMultiPointerEvent(
                downTime, downTime + 32L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(10, 20),
                intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_UNKNOWN),
                floatArrayOf(280f, 750f),
                floatArrayOf(480f, 1500f)
            )
        )
        // Stylus (index 0, id=10) lifts FIRST while palm stays resting on screen
        surface.onTouchEvent(
            obtainMultiPointerEvent(
                downTime, downTime + 48L,
                MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(10, 20),
                intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_UNKNOWN),
                floatArrayOf(280f, 750f),
                floatArrayOf(480f, 1500f)
            )
        )

        assertEquals("Stylus stroke must commit immediately when stylus lifts", 1, committedStrokes.size)

        // Remaining palm moves and finally lifts -> must NOT pan or draw a second stroke
        surface.onTouchEvent(
            obtainSinglePointerEvent(downTime, downTime + 64L, MotionEvent.ACTION_MOVE, 20, MotionEvent.TOOL_TYPE_UNKNOWN, 820f, 1600f)
        )
        surface.onTouchEvent(
            obtainSinglePointerEvent(downTime, downTime + 80L, MotionEvent.ACTION_UP, 20, MotionEvent.TOOL_TYPE_UNKNOWN, 820f, 1600f)
        )

        assertEquals("Resting palm must not commit any extra stroke", 1, committedStrokes.size)
        assertFalse("Resting palm must not pan viewport after stylus lifted", viewportChanged)
    }

    @Test
    fun palmRejectionEnabled_whenStylusIdle_twoFingerPinchAndRewindAndTapsStillWork() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)

        var undoCount = 0
        var redoCount = 0
        var rewindActivated = false
        surface.onUndoRequested = { undoCount++ }
        surface.onRedoRequested = { redoCount++ }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }

        val t0 = SystemClock.uptimeMillis()

        // 1. Two-finger Rewind works while stylus is idle
        dispatchTwoFingerRotation(
            view = surface,
            cx = 500f,
            cy = 1000f,
            startAngle = 0f,
            radius = 140f,
            stepRadii = List(22) { 140f },
            stepAngles = List(22) { -0.02f },
            downTime = t0,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )
        assertTrue("Two-finger Rewind must work when stylus is idle", rewindActivated)
        assertEquals(1, undoCount)

        // 2. Two-finger quick tap undo & three-finger quick tap redo work while stylus is idle
        dispatchQuickMultiFingerTap(surface, pointerCount = 2, downTime = t0 + 800L)
        assertEquals(2, undoCount)
        dispatchQuickMultiFingerTap(surface, pointerCount = 3, downTime = t0 + 1400L)
        assertEquals(1, redoCount)

        // 3. Two-finger pinch zoom works while stylus is idle
        dispatchTwoFingerRotation(
            view = surface,
            cx = 500f,
            cy = 1000f,
            startAngle = 0f,
            radius = 100f,
            stepRadii = List(8) { i -> 100f + (i + 1) * 15f },
            stepAngles = List(8) { 0f },
            downTime = t0 + 2000L,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )
        assertTrue("Two-finger pinch zoom must work when stylus is idle", getPrivateFloat(surface, "viewScale") > 1.3f)
    }

    // -------------------------------------------------------------------------
    // 3. CanvasScreen PaperRewindClockDial UI Test
    // -------------------------------------------------------------------------

    @Test
    fun canvasScreen_rewindClockDial_appearsImmediatelyOnRewindActivationWithSimplifiedChineseLabels() {
        var toolState by mutableStateOf(CanvasToolState())
        val page = PageEntity(
            id = "p_rewind",
            journalId = "j_1",
            pageIndex = 0,
            title = "Rewind Page",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 1000L
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1 / 1",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(rewindGestureEnabled = true),
                    canUndo = true,
                    canRedo = true,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {},
                    onRedo = {},
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = { delta ->
                        toolState = toolState.copy(rewindIndicatorDelta = delta)
                    },
                    onLassoSelectionChanged = {},
                    onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> },
                    onDuplicateLasso = {},
                    onDeleteLasso = {},
                    onTogglePalmRejection = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageBackgroundTint = {},
                    onAddCollagePhoto = {},
                    onUpdateCollagePhoto = {},
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        val surface = findDrawingSurfaceView(composeRule.activity.window.decorView)!!

        // Initially hidden
        composeRule.onNodeWithTag("paper_rewind_clock_dial").assertDoesNotExist()

        // 1. Trigger Rewind activation (0.18 rad CCW: locked into Rewind, before first undo step!)
        val downTime = SystemClock.uptimeMillis()
        var currentTime = 0L
        composeRule.runOnUiThread {
            currentTime = dispatchTwoFingerRotation(
                view = surface,
                cx = surface.width * 0.5f,
                cy = surface.height * 0.5f,
                startAngle = 0f,
                radius = 120f,
                stepRadii = List(9) { 120f },
                stepAngles = List(9) { -0.02f },
                downTime = downTime,
                frameIntervalMs = 16L,
                liftAtEnd = false
            )
        }
        composeRule.waitForIdle()

        // Dial MUST appear immediately with Simplified Chinese ready text ("时光倒流")
        composeRule.onNodeWithTag("paper_rewind_clock_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_rewind_clock_dial_label").assertTextEquals("时光倒流")

        // 2. Continue rotating CCW past -0.34 rad -> triggers undo step -> label becomes "撤回"
        composeRule.runOnUiThread {
            var angle = -0.18f
            val cx = surface.width * 0.5f
            val cy = surface.height * 0.5f
            repeat(10) {
                angle -= 0.02f
                currentTime += 16L
                val move = obtainMultiPointerEvent(
                    downTime = downTime,
                    eventTime = currentTime,
                    action = MotionEvent.ACTION_MOVE,
                    pointerIds = intArrayOf(0, 1),
                    toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                    xs = floatArrayOf(cx - cos(angle) * 120f, cx + cos(angle) * 120f),
                    ys = floatArrayOf(cy - sin(angle) * 120f, cy + sin(angle) * 120f)
                )
                surface.onTouchEvent(move)
                move.recycle()
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_rewind_clock_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_rewind_clock_dial_label").assertTextEquals("撤回")

        // 3. Reverse CW past +0.34 rad -> triggers redo step -> label becomes "重做"
        composeRule.runOnUiThread {
            var angle = -0.38f
            val cx = surface.width * 0.5f
            val cy = surface.height * 0.5f
            repeat(22) {
                angle += 0.02f
                currentTime += 16L
                val move = obtainMultiPointerEvent(
                    downTime = downTime,
                    eventTime = currentTime,
                    action = MotionEvent.ACTION_MOVE,
                    pointerIds = intArrayOf(0, 1),
                    toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                    xs = floatArrayOf(cx - cos(angle) * 120f, cx + cos(angle) * 120f),
                    ys = floatArrayOf(cy - sin(angle) * 120f, cy + sin(angle) * 120f)
                )
                surface.onTouchEvent(move)
                move.recycle()
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_rewind_clock_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_rewind_clock_dial_label").assertTextEquals("重做")

        // 4. Lift one finger -> dial must disappear
        composeRule.runOnUiThread {
            val angle = 0.06f
            val cx = surface.width * 0.5f
            val cy = surface.height * 0.5f
            val up1 = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = currentTime + 16L,
                action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(cx - cos(angle) * 120f, cx + cos(angle) * 120f),
                ys = floatArrayOf(cy - sin(angle) * 120f, cy + sin(angle) * 120f)
            )
            surface.onTouchEvent(up1)
            up1.recycle()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_rewind_clock_dial").assertDoesNotExist()
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun createLaidOutSurfaceView(width: Int, height: Int): DrawingSurfaceView {
        val view = DrawingSurfaceView(composeRule.activity)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        return view
    }

    private fun configureSurface(
        view: DrawingSurfaceView,
        palmRejection: Boolean,
        rewindEnabled: Boolean
    ) {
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
            palmRejection = palmRejection,
            rewindEnabled = rewindEnabled,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = false,
            loupeMagnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION
        )
    }

    private fun dispatchTwoFingerRotation(
        view: DrawingSurfaceView,
        cx: Float,
        cy: Float,
        startAngle: Float,
        radius: Float,
        stepRadii: List<Float>,
        stepAngles: List<Float>,
        downTime: Long,
        frameIntervalMs: Long,
        liftAtEnd: Boolean
    ): Long {
        var angle = startAngle
        var currentRadius = radius
        var t = downTime

        val startX0 = cx - cos(angle) * currentRadius
        val startY0 = cy - sin(angle) * currentRadius
        val startX1 = cx + cos(angle) * currentRadius
        val startY1 = cy + sin(angle) * currentRadius

        val down0 = obtainSinglePointerEvent(downTime, t, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, startX0, startY0)
        view.onTouchEvent(down0)
        down0.recycle()

        t += 8L
        val down1 = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = t,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(startX0, startX1),
            ys = floatArrayOf(startY0, startY1)
        )
        view.onTouchEvent(down1)
        down1.recycle()

        for (i in stepAngles.indices) {
            angle += stepAngles[i]
            currentRadius = stepRadii[i]
            t += frameIntervalMs
            val x0 = cx - cos(angle) * currentRadius
            val y0 = cy - sin(angle) * currentRadius
            val x1 = cx + cos(angle) * currentRadius
            val y1 = cy + sin(angle) * currentRadius
            val move = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(x0, x1),
                ys = floatArrayOf(y0, y1)
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        if (liftAtEnd) {
            val x0 = cx - cos(angle) * currentRadius
            val y0 = cy - sin(angle) * currentRadius
            val x1 = cx + cos(angle) * currentRadius
            val y1 = cy + sin(angle) * currentRadius

            t += frameIntervalMs
            val up1 = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(x0, x1),
                ys = floatArrayOf(y0, y1)
            )
            view.onTouchEvent(up1)
            up1.recycle()

            t += frameIntervalMs
            val up0 = obtainSinglePointerEvent(downTime, t, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER, x0, y0)
            view.onTouchEvent(up0)
            up0.recycle()
        }
        return t
    }

    private fun dispatchQuickMultiFingerTap(view: DrawingSurfaceView, pointerCount: Int, downTime: Long) {
        val xs = FloatArray(pointerCount) { i -> 300f + i * 120f }
        val ys = FloatArray(pointerCount) { 800f }
        val ids = IntArray(pointerCount) { it }
        val types = IntArray(pointerCount) { MotionEvent.TOOL_TYPE_FINGER }

        var t = downTime
        val down0 = obtainSinglePointerEvent(downTime, t, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, xs[0], ys[0])
        view.onTouchEvent(down0)
        down0.recycle()

        for (count in 2..pointerCount) {
            t += 12L
            val downN = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_POINTER_DOWN or ((count - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                pointerIds = ids.copyOf(count),
                toolTypes = types.copyOf(count),
                xs = xs.copyOf(count),
                ys = ys.copyOf(count)
            )
            view.onTouchEvent(downN)
            downN.recycle()
        }

        for (count in pointerCount downTo 2) {
            t += 12L
            val upN = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_POINTER_UP or ((count - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                pointerIds = ids.copyOf(count),
                toolTypes = types.copyOf(count),
                xs = xs.copyOf(count),
                ys = ys.copyOf(count)
            )
            view.onTouchEvent(upN)
            upN.recycle()
        }

        t += 12L
        val up0 = obtainSinglePointerEvent(downTime, t, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER, xs[0], ys[0])
        view.onTouchEvent(up0)
        up0.recycle()
    }

    private fun obtainSinglePointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerId: Int,
        toolType: Int,
        x: Float,
        y: Float
    ): MotionEvent {
        return obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = eventTime,
            action = action,
            pointerIds = intArrayOf(pointerId),
            toolTypes = intArrayOf(toolType),
            xs = floatArrayOf(x),
            ys = floatArrayOf(y)
        )
    }

    private fun obtainMultiPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerIds: IntArray,
        toolTypes: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ): MotionEvent {
        val count = pointerIds.size
        val props = Array(count) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointerIds[i]
                toolType = toolTypes[i]
            }
        }
        val coords = Array(count) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = 0.6f
                size = 0.2f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            count,
            props,
            coords,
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

    private fun findDrawingSurfaceView(root: View): DrawingSurfaceView? {
        if (root is DrawingSurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findDrawingSurfaceView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun getPrivateFloat(view: DrawingSurfaceView, fieldName: String): Float {
        val field = DrawingSurfaceView::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.getFloat(view)
    }
}
