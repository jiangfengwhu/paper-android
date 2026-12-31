package com.example.ui.canvas

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
            surface.onUndoRequested = { undoCount++; true }
            surface.onRedoRequested = { redoCount++; true }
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
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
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
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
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
        surface.onUndoRequested = { undoCount++; true }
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
        surface.onUndoRequested = { undoCount++; true }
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
        surface.onUndoRequested = { undoCount++; true }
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
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }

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
        surface.onUndoRequested = { undoCount++; true }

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
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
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
                    onUndo = { true },
                    onRedo = { true },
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

    @Test
    fun twoFingerRewind_afterSlightInwardPinchAtIdentity_abortsLivePinchExitAndResetsOnReleaseAndCancel() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var pinchExitStartCount = 0
        val pinchExitUpdates = mutableListOf<Float>()
        val pinchExitEnds = mutableListOf<Triple<Boolean, Float, Float>>()
        var undoCount = 0
        surface.onPinchExitStart = { pinchExitStartCount++ }
        surface.onPinchExitUpdate = { sc, _, _ -> pinchExitUpdates.add(sc) }
        surface.onPinchExitEnd = { committed, finalScale, vel ->
            pinchExitEnds.add(Triple(committed, finalScale, vel))
        }
        surface.onUndoRequested = { undoCount++; true }

        val cx = 500f
        val cy = 1000f
        val startRadius = 200f
        val downTime = SystemClock.uptimeMillis()

        // 1. Slight inward pinch at 1.0x (shrink ~6% -> viewScale ~0.94 < 0.9995f, enters isLivePinchExiting)
        //    followed by CCW twist (-0.025 rad * 16 = -0.40 rad) while spanChangeRatio < 0.15f -> enters Rewind!
        val radii = listOf(196f, 192f, 188f) + List(16) { 188f }
        val angles = listOf(0f, 0f, 0f) + List(16) { -0.025f }

        val endTime = dispatchTwoFingerRotation(
            view = surface,
            cx = cx,
            cy = cy,
            startAngle = 0f,
            radius = startRadius,
            stepRadii = radii,
            stepAngles = angles,
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = false
        )

        assertEquals("Slight inward pinch at 1.0x should start live pinch exit", 1, pinchExitStartCount)
        assertEquals("Entering Rewind must abort live pinch exit exactly once", 1, pinchExitEnds.size)
        assertFalse("Aborted pinch exit must pass committed=false", pinchExitEnds.first().first)
        assertEquals(1.0f, pinchExitEnds.first().second, 0.001f)
        assertEquals(0f, pinchExitEnds.first().third, 0.001f)
        assertEquals(CanvasZoomMath.IDENTITY_SCALE, pinchExitUpdates.last(), 0.001f)
        assertFalse("isLivePinchExiting must be cleared on Rewind entry", getPrivateBoolean(surface, "isLivePinchExiting"))
        assertEquals("Viewport scale must be restored to 1.0x", 1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertTrue("Rewind must trigger undo after aborting pinch exit", undoCount >= 1)

        // 2. Lift finger 1 (sets suppressRemainingPointersUntilUp) then lift finger 0 (ACTION_UP)
        val finalAngle = -0.40f
        val x0 = cx - cos(finalAngle) * 188f
        val y0 = cy - sin(finalAngle) * 188f
        val x1 = cx + cos(finalAngle) * 188f
        val y1 = cy + sin(finalAngle) * 188f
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

        val up0 = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = endTime + 32L,
            action = MotionEvent.ACTION_UP,
            pointerId = 0,
            toolType = MotionEvent.TOOL_TYPE_FINGER,
            x = x0,
            y = y0
        )
        surface.onTouchEvent(up0)
        up0.recycle()

        assertFalse("isLivePinchExiting must remain false after lift", getPrivateBoolean(surface, "isLivePinchExiting"))
        assertEquals("Must not fire duplicate onPinchExitEnd when already aborted", 1, pinchExitEnds.size)

        // 3. Fallback guard: if ACTION_CANCEL arrives under suppressRemainingPointersUntilUp with isLivePinchExiting=true
        setPrivateBoolean(surface, "isLivePinchExiting", true)
        setPrivateBoolean(surface, "suppressRemainingPointersUntilUp", true)
        val cancelEvent = obtainSinglePointerEvent(
            downTime = endTime + 100L,
            eventTime = endTime + 116L,
            action = MotionEvent.ACTION_CANCEL,
            pointerId = 0,
            toolType = MotionEvent.TOOL_TYPE_FINGER,
            x = cx,
            y = cy
        )
        surface.onTouchEvent(cancelEvent)
        cancelEvent.recycle()

        assertFalse("ACTION_CANCEL fallback must clear isLivePinchExiting", getPrivateBoolean(surface, "isLivePinchExiting"))
        assertEquals("ACTION_CANCEL fallback must invoke onPinchExitEnd(false, ...)", 2, pinchExitEnds.size)
        assertFalse(pinchExitEnds.last().first)
    }

    @Test
    fun canvasScreen_rewindClockDial_positionedInTopCenterSafeAreaAwayFromCanvasCenter() {
        var toolState by mutableStateOf(CanvasToolState())
        val page = PageEntity(
            id = "p_rewind_top",
            journalId = "j_1",
            pageIndex = 0,
            title = "Rewind Safe Area",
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
                    onUndo = { true },
                    onRedo = { true },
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
        val downTime = SystemClock.uptimeMillis()
        composeRule.runOnUiThread {
            dispatchTwoFingerRotation(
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

        val surfaceBounds = composeRule.onNodeWithTag("drawing_canvas_surface").getUnclippedBoundsInRoot()
        val dialBounds = composeRule.onNodeWithTag("paper_rewind_clock_dial").getUnclippedBoundsInRoot()
        val surfaceCenterY = (surfaceBounds.top + surfaceBounds.bottom) / 2f
        val surfaceCenterX = (surfaceBounds.left + surfaceBounds.right) / 2f
        val dialCenterX = (dialBounds.left + dialBounds.right) / 2f

        assertTrue(
            "Rewind dial bottom (${dialBounds.bottom}) must stay above canvas vertical center ($surfaceCenterY)",
            dialBounds.bottom < surfaceCenterY
        )
        assertTrue(
            "Rewind dial top (${dialBounds.top}) must sit below the top toolbar safe inset",
            dialBounds.top.value >= 56f
        )
        assertTrue(
            "Rewind dial should remain horizontally centered (dialCenterX=$dialCenterX, surfaceCenterX=$surfaceCenterX)",
            abs(dialCenterX.value - surfaceCenterX.value) <= 4f
        )
    }

    @Test
    fun twoFingerRewind_overActiveLoupe_equidistantTwistTriggersRewindWithoutAlteringLoupe() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        val activeEvents = mutableListOf<Pair<Boolean, Boolean>>()
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
        surface.onRewindActiveChanged = { active, isBack -> activeEvents.add(active to isBack) }

        val initialLoupe = CanvasZoomMath.LoupeState(
            active = true,
            centerXNorm = 0.5f,
            centerYNorm = 0.42f,
            magnification = 2.5f
        )
        surface.setLoupeStateForTest(initialLoupe)

        val loupeCx = 500f
        val loupeCy = 840f
        val radius = 110f
        val downTime = SystemClock.uptimeMillis()

        // Equidistant CCW twist directly over the loupe center (-0.44 rad -> 1 undo + -0.10 rad remainder)
        // followed by CW twist (+0.48 rad -> +0.38 rad net >= 0.34 rad -> 1 redo)
        val steps = List(22) { -0.02f } + List(24) { 0.02f }
        dispatchTwoFingerRotation(
            view = surface,
            cx = loupeCx,
            cy = loupeCy,
            startAngle = 0f,
            radius = radius,
            stepRadii = List(steps.size) { radius },
            stepAngles = steps,
            downTime = downTime,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )

        assertTrue("Equidistant twist over active loupe must activate Rewind", activeEvents.any { it.first && it.second })
        assertEquals("Rewind must deactivate on lift", false, activeEvents.last().first)
        assertEquals("Expected 1 undo step from CCW twist over loupe", 1, undoCount)
        assertEquals("Expected 1 redo step from CW twist over loupe", 1, redoCount)

        val loupeAfter = surface.getLoupeStateForTest()
        assertTrue("Loupe must remain active after Rewind", loupeAfter.active)
        assertEquals("Loupe magnification must remain unchanged", initialLoupe.magnification, loupeAfter.magnification, 0.001f)
        assertEquals("Loupe centerX must remain unchanged", initialLoupe.centerXNorm, loupeAfter.centerXNorm, 0.001f)
        assertEquals("Loupe centerY must remain unchanged", initialLoupe.centerYNorm, loupeAfter.centerYNorm, 0.001f)
    }

    @Test
    fun twoFingerOrbitRewind_overActiveLoupe_ccwAndCwEnterOrbitRewindAndRollbackLoupeSnapshot() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        val activeEvents = mutableListOf<Pair<Boolean, Boolean>>()
        val geometryCallbacks = mutableListOf<Triple<Boolean, Float, Float>>()
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
        surface.onRewindActiveChanged = { active, isBack -> activeEvents.add(active to isBack) }
        surface.onLoupeGeometryChanged = { active, cx, cy, _ ->
            geometryCallbacks.add(Triple(active, cx, cy))
        }

        val initialLoupe = CanvasZoomMath.LoupeState(
            active = true,
            centerXNorm = 0.5f,
            centerYNorm = 0.45f,
            magnification = 2.5f
        )
        surface.setLoupeStateForTest(initialLoupe)

        val loupeCx = 500f
        val loupeCy = 900f
        val t0 = SystemClock.uptimeMillis()

        // 1. CCW two-finger orbit starting inside the active loupe -> enters REWIND_MODE_ORBIT and rolls back transient pan
        dispatchTwoFingerOrbit(
            view = surface,
            orbitCx = loupeCx,
            orbitCy = loupeCy,
            orbitRadius = 60f,
            fingerHalfSpan = 55f,
            startOrbitAngle = 0f,
            sweepOrbitAngles = List(45) { -(PI.toFloat() / 45f) },
            downTime = t0,
            frameIntervalMs = 8L,
            liftAtEnd = true
        )

        assertTrue("CCW orbit over active loupe must activate Rewind (isBack=true)", activeEvents.any { it.first && it.second })
        assertEquals("Rewind must deactivate on lift", false, activeEvents.last().first)
        assertTrue("CCW orbit over loupe must trigger multiple undo steps, got $undoCount", undoCount >= 4)
        assertEquals("CCW orbit must not trigger redo", 0, redoCount)

        val loupeAfterCcw = surface.getLoupeStateForTest()
        assertTrue("Loupe must remain active after orbit Rewind", loupeAfterCcw.active)
        assertEquals("Loupe centerX must roll back to snapshot", initialLoupe.centerXNorm, loupeAfterCcw.centerXNorm, 0.0005f)
        assertEquals("Loupe centerY must roll back to snapshot", initialLoupe.centerYNorm, loupeAfterCcw.centerYNorm, 0.0005f)
        assertEquals("Loupe magnification must roll back to snapshot", initialLoupe.magnification, loupeAfterCcw.magnification, 0.001f)
        if (geometryCallbacks.isNotEmpty()) {
            assertEquals(initialLoupe.centerXNorm, geometryCallbacks.last().second, 0.0005f)
            assertEquals(initialLoupe.centerYNorm, geometryCallbacks.last().third, 0.0005f)
        }

        // 2. CW two-finger orbit starting inside the active loupe -> enters REWIND_MODE_ORBIT forward (redo) and rolls back snapshot
        activeEvents.clear()
        geometryCallbacks.clear()
        dispatchTwoFingerOrbit(
            view = surface,
            orbitCx = loupeCx,
            orbitCy = loupeCy,
            orbitRadius = 60f,
            fingerHalfSpan = 55f,
            startOrbitAngle = 0f,
            sweepOrbitAngles = List(45) { +(PI.toFloat() / 45f) },
            downTime = t0 + 1000L,
            frameIntervalMs = 8L,
            liftAtEnd = true
        )

        assertTrue("CW orbit over active loupe must activate Rewind forward (isBack=false)", activeEvents.any { it.first && !it.second })
        assertEquals("Rewind must deactivate on lift", false, activeEvents.last().first)
        assertTrue("CW orbit over loupe must trigger multiple redo steps, got $redoCount", redoCount >= 4)

        val loupeAfterCw = surface.getLoupeStateForTest()
        assertTrue("Loupe must remain active after CW orbit Rewind", loupeAfterCw.active)
        assertEquals("Loupe centerX must roll back to snapshot after CW orbit", initialLoupe.centerXNorm, loupeAfterCw.centerXNorm, 0.0005f)
        assertEquals("Loupe centerY must roll back to snapshot after CW orbit", initialLoupe.centerYNorm, loupeAfterCw.centerYNorm, 0.0005f)
        assertEquals("Loupe magnification must roll back to snapshot after CW orbit", initialLoupe.magnification, loupeAfterCw.magnification, 0.001f)
    }

    @Test
    fun twoFingerPinchZoom_overActiveLoupe_locksMagnificationAndNeverTriggersOrbitRewind() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        var rewindActivated = false
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }

        val initialLoupe = CanvasZoomMath.LoupeState(
            active = true,
            centerXNorm = 0.5f,
            centerYNorm = 0.45f,
            magnification = 2.0f
        )
        surface.setLoupeStateForTest(initialLoupe)

        val loupeCx = 500f
        val loupeCy = 900f
        val startHalfSpan = 50f
        val expandedHalfSpan = 85f // +70% span expansion -> well past REWIND_LOCK_OUT_SPAN_RATIO (0.18)
        val t0 = SystemClock.uptimeMillis()
        var t = t0

        val down0 = obtainSinglePointerEvent(t0, t, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, loupeCx - startHalfSpan, loupeCy)
        surface.onTouchEvent(down0)
        down0.recycle()

        t += 8L
        val down1 = obtainMultiPointerEvent(
            downTime = t0,
            eventTime = t,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(loupeCx - startHalfSpan, loupeCx + startHalfSpan),
            ys = floatArrayOf(loupeCy, loupeCy)
        )
        surface.onTouchEvent(down1)
        down1.recycle()

        // 1. Deliberate outward pinch inside loupe to lock magnification
        for (i in 1..6) {
            t += 16L
            val halfSpan = startHalfSpan + (expandedHalfSpan - startHalfSpan) * (i / 6f)
            val move = obtainMultiPointerEvent(
                downTime = t0,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(loupeCx - halfSpan, loupeCx + halfSpan),
                ys = floatArrayOf(loupeCy, loupeCy)
            )
            surface.onTouchEvent(move)
            move.recycle()
        }

        // 2. Follow with a full half-circle CCW orbit at expanded span -> must remain locked to loupe pinch and never enter Rewind
        val orbitRadius = 60f
        var orbitAngle = 0f
        repeat(45) {
            orbitAngle -= (PI.toFloat() / 45f)
            t += 8L
            val fx = loupeCx + cos(orbitAngle) * orbitRadius - orbitRadius
            val fy = loupeCy + sin(orbitAngle) * orbitRadius
            val move = obtainMultiPointerEvent(
                downTime = t0,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(fx - expandedHalfSpan, fx + expandedHalfSpan),
                ys = floatArrayOf(fy, fy)
            )
            surface.onTouchEvent(move)
            move.recycle()
        }

        t += 16L
        val endFx = loupeCx + cos(orbitAngle) * orbitRadius - orbitRadius
        val endFy = loupeCy + sin(orbitAngle) * orbitRadius
        val up1 = obtainMultiPointerEvent(
            downTime = t0,
            eventTime = t,
            action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(endFx - expandedHalfSpan, endFx + expandedHalfSpan),
            ys = floatArrayOf(endFy, endFy)
        )
        surface.onTouchEvent(up1)
        up1.recycle()

        t += 16L
        val up0 = obtainSinglePointerEvent(t0, t, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER, endFx - expandedHalfSpan, endFy)
        surface.onTouchEvent(up0)
        up0.recycle()

        assertFalse("Explicit pinch zoom over loupe must lock out orbit Rewind", rewindActivated)
        assertEquals(0, undoCount)
        assertEquals(0, redoCount)
        assertTrue(
            "Loupe magnification should increase after outward pinch, got ${surface.getLoupeStateForTest().magnification}",
            surface.getLoupeStateForTest().magnification > 2.5f
        )
    }

    // -------------------------------------------------------------------------
    // 4. Two-Finger Midpoint Orbit Rewind, Soft Arbitration & Boundary Stop Tests
    // -------------------------------------------------------------------------

    @Test
    fun twoFingerOrbitRewind_closeFingersCcwAndCwHalfCircle_entersRewindWithoutViewportDrift() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        var redoCount = 0
        val activeEvents = mutableListOf<Pair<Boolean, Boolean>>()
        val dialAngles = mutableListOf<Float>()
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
        surface.onRewindActiveChanged = { active, isBack -> activeEvents.add(active to isBack) }
        surface.onRewindAngleChanged = { deg -> dialAngles.add(deg) }

        val t0 = SystemClock.uptimeMillis()
        // 1. Two fingers close together (span = 140px ~= 47dp on xxhdpi), parallel orientation (angleDelta == 0)
        // Orbit CCW by half a circle (PI rad) around (500, 1000) with orbitRadius = 110px
        dispatchTwoFingerOrbit(
            view = surface,
            orbitCx = 500f,
            orbitCy = 1000f,
            orbitRadius = 110f,
            fingerHalfSpan = 70f,
            startOrbitAngle = 0f,
            sweepOrbitAngles = List(45) { -(PI.toFloat() / 45f) },
            downTime = t0,
            frameIntervalMs = 8L,
            liftAtEnd = true
        )

        assertTrue("CCW midpoint orbit must activate Rewind (isBack=true)", activeEvents.any { it.first && it.second })
        assertEquals("Rewind must deactivate on lift", false, activeEvents.last().first)
        assertTrue("Half-circle CCW orbit must trigger multiple undo steps, got $undoCount", undoCount >= 5)
        assertEquals("CCW orbit must not trigger redo", 0, redoCount)
        assertTrue("Dial angles must update continuously during orbit", dialAngles.size >= 10)
        assertEquals(1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertEquals(0f, getPrivateFloat(surface, "offsetX"), 0.01f)
        assertEquals(0f, getPrivateFloat(surface, "offsetY"), 0.01f)

        // 2. Orbit CW by half a circle -> triggers multiple redo steps without viewport drift
        activeEvents.clear()
        dispatchTwoFingerOrbit(
            view = surface,
            orbitCx = 500f,
            orbitCy = 1000f,
            orbitRadius = 110f,
            fingerHalfSpan = 70f,
            startOrbitAngle = 0f,
            sweepOrbitAngles = List(45) { +(PI.toFloat() / 45f) },
            downTime = t0 + 1000L,
            frameIntervalMs = 8L,
            liftAtEnd = true
        )

        assertTrue("CW midpoint orbit must activate Rewind forward (isBack=false)", activeEvents.any { it.first && !it.second })
        assertTrue("Half-circle CW orbit must trigger multiple redo steps, got $redoCount", redoCount >= 5)
        assertEquals(1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertEquals(0f, getPrivateFloat(surface, "offsetX"), 0.01f)
        assertEquals(0f, getPrivateFloat(surface, "offsetY"), 0.01f)
    }

    @Test
    fun zoomedInViewport_twoFingerOrbitEntersRewindWithZeroViewportShift_whileStraightPanAndPinchDoNotFalseTrigger() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        // Put viewport into zoomed-in state (2.0x, panned to (-260, -420))
        setPrivateFloat(surface, "viewScale", 2.0f)
        setPrivateFloat(surface, "offsetX", -260f)
        setPrivateFloat(surface, "offsetY", -420f)

        var undoCount = 0
        var redoCount = 0
        var rewindActivated = false
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }

        val t0 = SystemClock.uptimeMillis()

        // 1. Straight two-finger pan (240px right, 120px down) -> must pan smoothly and NEVER trigger Rewind
        dispatchTwoFingerLinearPan(
            view = surface,
            startCx = 350f,
            startCy = 900f,
            dx = 240f,
            dy = 120f,
            fingerHalfSpan = 75f,
            steps = 24,
            downTime = t0,
            frameIntervalMs = 16L
        )
        assertFalse("Straight two-finger pan while zoomed in must not trigger Rewind", rewindActivated)
        assertEquals(0, undoCount)
        assertEquals(0, redoCount)
        assertTrue(
            "Straight two-finger pan must smoothly shift offsetX, got ${getPrivateFloat(surface, "offsetX")}",
            getPrivateFloat(surface, "offsetX") > -80f
        )

        // 2. Deliberate pinch zoom while zoomed in -> must zoom smoothly and NEVER trigger Rewind
        val scaleBeforePinch = getPrivateFloat(surface, "viewScale")
        dispatchTwoFingerRotation(
            view = surface,
            cx = 500f,
            cy = 1000f,
            startAngle = 0f,
            radius = 90f,
            stepRadii = List(10) { i -> 90f + (i + 1) * 10f },
            stepAngles = List(10) { 0f },
            downTime = t0 + 800L,
            frameIntervalMs = 16L,
            liftAtEnd = true
        )
        assertFalse("Pinch zoom while zoomed in must not trigger Rewind", rewindActivated)
        assertTrue(
            "Pinch zoom must increase viewScale",
            getPrivateFloat(surface, "viewScale") > scaleBeforePinch + 0.3f
        )

        // 3. Now perform a two-finger CCW circular orbit while zoomed in -> enters Rewind and rolls back any arbitration shift!
        val scaleBeforeOrbit = getPrivateFloat(surface, "viewScale")
        val offsetXBeforeOrbit = getPrivateFloat(surface, "offsetX")
        val offsetYBeforeOrbit = getPrivateFloat(surface, "offsetY")

        dispatchTwoFingerOrbit(
            view = surface,
            orbitCx = 500f,
            orbitCy = 1000f,
            orbitRadius = 110f,
            fingerHalfSpan = 70f,
            startOrbitAngle = 0f,
            sweepOrbitAngles = List(40) { -(PI.toFloat() / 40f) },
            downTime = t0 + 1600L,
            frameIntervalMs = 8L,
            liftAtEnd = true
        )

        assertTrue("Two-finger orbit while zoomed in must activate Rewind", rewindActivated)
        assertTrue("Expected undo steps from zoomed-in orbit, got $undoCount", undoCount >= 4)
        assertEquals("Viewport scale must remain unchanged after orbit Rewind", scaleBeforeOrbit, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertEquals("Viewport offsetX must remain unchanged after orbit Rewind", offsetXBeforeOrbit, getPrivateFloat(surface, "offsetX"), 0.01f)
        assertEquals("Viewport offsetY must remain unchanged after orbit Rewind", offsetYBeforeOrbit, getPrivateFloat(surface, "offsetY"), 0.01f)
    }

    @Test
    fun rewindBoundaryStop_earliestAndLatest_stopsClockTickAppliesDampingAndRecoversWithoutDeadZone() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var historyIndex = 2 // 2 undos available (2 -> 1 -> 0), 0 redos available initially
        val maxHistoryIndex = 2
        val haptics = mutableListOf<Int>()
        val boundaryEvents = mutableListOf<RewindBoundaryState>()
        val dialAngles = mutableListOf<Float>()

        surface.hapticObserverForTest = { haptics.add(it) }
        surface.onRewindBoundaryChanged = { boundaryEvents.add(it) }
        surface.onRewindAngleChanged = { dialAngles.add(it) }
        surface.onUndoRequested = {
            if (historyIndex > 0) {
                historyIndex--
                configureSurface(
                    surface,
                    palmRejection = false,
                    rewindEnabled = true,
                    canUndo = historyIndex > 0,
                    canRedo = historyIndex < maxHistoryIndex
                )
                true
            } else {
                false
            }
        }
        surface.onRedoRequested = {
            if (historyIndex < maxHistoryIndex) {
                historyIndex++
                configureSurface(
                    surface,
                    palmRejection = false,
                    rewindEnabled = true,
                    canUndo = historyIndex > 0,
                    canRedo = historyIndex < maxHistoryIndex
                )
                true
            } else {
                false
            }
        }
        configureSurface(surface, palmRejection = false, rewindEnabled = true, canUndo = true, canRedo = false)

        val t0 = SystemClock.uptimeMillis()
        // 1. Rotate CCW by 2.4 rad (~7 step thresholds, way past 2 available undos!) without lifting
        val afterCcwTime = dispatchTwoFingerRotation(
            view = surface,
            cx = 500f,
            cy = 1000f,
            startAngle = 0f,
            radius = 140f,
            stepRadii = List(80) { 140f },
            stepAngles = List(80) { -0.03f },
            downTime = t0,
            frameIntervalMs = 16L,
            liftAtEnd = false
        )

        assertEquals("History must stop at earliest (0)", 0, historyIndex)
        assertEquals(
            "Exactly 2 CLOCK_TICK haptics should fire for 2 real undo steps",
            2,
            haptics.count { it == HapticFeedbackConstants.CLOCK_TICK }
        )
        assertEquals(
            "Boundary stop haptic must fire exactly once on hitting earliest",
            1,
            haptics.count { it == DrawingSurfaceView.REWIND_BOUNDARY_STOP_HAPTIC }
        )
        assertEquals(RewindBoundaryState.AT_EARLIEST, boundaryEvents.last())

        val baseDegAtEarliest = getPrivateFloat(surface, "rewindBaseDialDeg")
        val dampedDegAtEarliest = dialAngles.last()
        val dampingOffset = dampedDegAtEarliest - baseDegAtEarliest
        assertTrue("Damping offset at earliest must be negative, got $dampingOffset", dampingOffset < -1f)
        assertTrue(
            "Damping offset must stay bounded within -REWIND_BOUNDARY_MAX_DAMPING_DEG, got $dampingOffset",
            abs(dampingOffset) < DrawingSurfaceView.REWIND_BOUNDARY_MAX_DAMPING_DEG
        )

        // 2. Immediately reverse CW by just 0.39 rad (~1.15 step thresholds) -> must release boundary and redo 1 step with ZERO dead zone!
        haptics.clear()
        var angle = -2.4f
        var t = afterCcwTime
        repeat(13) {
            angle += 0.03f
            t += 16L
            val move = obtainMultiPointerEvent(
                downTime = t0,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(500f - cos(angle) * 140f, 500f + cos(angle) * 140f),
                ys = floatArrayOf(1000f - sin(angle) * 140f, 1000f + sin(angle) * 140f)
            )
            surface.onTouchEvent(move)
            move.recycle()
        }

        assertEquals("Reverse CW must immediately release AT_EARLIEST", RewindBoundaryState.NONE, boundaryEvents.last())
        assertEquals("Zero-dead-zone reversal must redo 1 step within 0.39 rad", 1, historyIndex)
        assertEquals(1, haptics.count { it == HapticFeedbackConstants.CLOCK_TICK })

        // 3. Continue CW by another 1.8 rad (way past latest index 2!) -> must redo 1 more step then hit AT_LATEST
        haptics.clear()
        repeat(60) {
            angle += 0.03f
            t += 16L
            val move = obtainMultiPointerEvent(
                downTime = t0,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(500f - cos(angle) * 140f, 500f + cos(angle) * 140f),
                ys = floatArrayOf(1000f - sin(angle) * 140f, 1000f + sin(angle) * 140f)
            )
            surface.onTouchEvent(move)
            move.recycle()
        }

        assertEquals("History must stop at latest (2)", 2, historyIndex)
        assertEquals(
            "Only 1 CLOCK_TICK should fire for the single remaining redo step",
            1,
            haptics.count { it == HapticFeedbackConstants.CLOCK_TICK }
        )
        assertEquals(
            "Boundary stop haptic must fire exactly once on hitting latest",
            1,
            haptics.count { it == DrawingSurfaceView.REWIND_BOUNDARY_STOP_HAPTIC }
        )
        assertEquals(RewindBoundaryState.AT_LATEST, boundaryEvents.last())
        val dampingOffsetLatest = dialAngles.last() - getPrivateFloat(surface, "rewindBaseDialDeg")
        assertTrue("Damping offset at latest must be positive, got $dampingOffsetLatest", dampingOffsetLatest > 1f)
        assertTrue(
            "Damping offset at latest must stay bounded, got $dampingOffsetLatest",
            dampingOffsetLatest < DrawingSurfaceView.REWIND_BOUNDARY_MAX_DAMPING_DEG
        )
    }

    @Test
    fun canvasScreen_rewindClockDial_displaysEarliestAndLatestSimplifiedChineseBoundaryLabels() {
        var toolState by mutableStateOf(CanvasToolState())
        var historyIndex by mutableStateOf(1) // 1 undo available, 0 redo available
        val maxHistoryIndex = 1
        val page = PageEntity(
            id = "p_rewind_boundary",
            journalId = "j_1",
            pageIndex = 0,
            title = "Rewind Boundary Page",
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
                    canUndo = historyIndex > 0,
                    canRedo = historyIndex < maxHistoryIndex,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {
                        if (historyIndex > 0) {
                            historyIndex--
                            true
                        } else {
                            false
                        }
                    },
                    onRedo = {
                        if (historyIndex < maxHistoryIndex) {
                            historyIndex++
                            true
                        } else {
                            false
                        }
                    },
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

        // 1. Rotate CCW past 1 available undo and into earliest boundary
        val downTime = SystemClock.uptimeMillis()
        var currentTime = 0L
        composeRule.runOnUiThread {
            currentTime = dispatchTwoFingerRotation(
                view = surface,
                cx = surface.width * 0.5f,
                cy = surface.height * 0.5f,
                startAngle = 0f,
                radius = 120f,
                stepRadii = List(35) { 120f },
                stepAngles = List(35) { -0.03f },
                downTime = downTime,
                frameIntervalMs = 16L,
                liftAtEnd = false
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_rewind_clock_dial").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_rewind_clock_dial_label").assertTextEquals("已到最早")

        // 2. Reverse CW past 1 available redo and into latest boundary
        composeRule.runOnUiThread {
            var angle = -1.05f
            val cx = surface.width * 0.5f
            val cy = surface.height * 0.5f
            repeat(35) {
                angle += 0.03f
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
        composeRule.onNodeWithTag("paper_rewind_clock_dial_label").assertTextEquals("已到最新")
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
        rewindEnabled: Boolean,
        canUndo: Boolean = true,
        canRedo: Boolean = true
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
            loupeMagnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION,
            canUndo = canUndo,
            canRedo = canRedo
        )
    }

    private fun dispatchTwoFingerOrbit(
        view: DrawingSurfaceView,
        orbitCx: Float,
        orbitCy: Float,
        orbitRadius: Float,
        fingerHalfSpan: Float,
        startOrbitAngle: Float,
        sweepOrbitAngles: List<Float>,
        downTime: Long,
        frameIntervalMs: Long,
        liftAtEnd: Boolean
    ): Long {
        var orbitAngle = startOrbitAngle
        var t = downTime

        fun fingerCoords(a: Float): FloatArray {
            val fx = orbitCx + cos(a) * orbitRadius
            val fy = orbitCy + sin(a) * orbitRadius
            // Keep two fingers parallel (constant horizontal offset -> angleDelta == 0)
            return floatArrayOf(fx - fingerHalfSpan, fy, fx + fingerHalfSpan, fy)
        }

        val start = fingerCoords(orbitAngle)
        val down0 = obtainSinglePointerEvent(downTime, t, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, start[0], start[1])
        view.onTouchEvent(down0)
        down0.recycle()

        t += 8L
        val down1 = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = t,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(start[0], start[2]),
            ys = floatArrayOf(start[1], start[3])
        )
        view.onTouchEvent(down1)
        down1.recycle()

        for (step in sweepOrbitAngles) {
            orbitAngle += step
            t += frameIntervalMs
            val c = fingerCoords(orbitAngle)
            val move = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(c[0], c[2]),
                ys = floatArrayOf(c[1], c[3])
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        if (liftAtEnd) {
            val end = fingerCoords(orbitAngle)
            t += frameIntervalMs
            val up1 = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(end[0], end[2]),
                ys = floatArrayOf(end[1], end[3])
            )
            view.onTouchEvent(up1)
            up1.recycle()

            t += frameIntervalMs
            val up0 = obtainSinglePointerEvent(downTime, t, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER, end[0], end[1])
            view.onTouchEvent(up0)
            up0.recycle()
        }
        return t
    }

    private fun dispatchTwoFingerLinearPan(
        view: DrawingSurfaceView,
        startCx: Float,
        startCy: Float,
        dx: Float,
        dy: Float,
        fingerHalfSpan: Float,
        steps: Int,
        downTime: Long,
        frameIntervalMs: Long
    ) {
        var t = downTime
        val down0 = obtainSinglePointerEvent(
            downTime, t, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER,
            startCx - fingerHalfSpan, startCy
        )
        view.onTouchEvent(down0)
        down0.recycle()

        t += 8L
        val down1 = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = t,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(startCx - fingerHalfSpan, startCx + fingerHalfSpan),
            ys = floatArrayOf(startCy, startCy)
        )
        view.onTouchEvent(down1)
        down1.recycle()

        for (i in 1..steps) {
            t += frameIntervalMs
            val f = i.toFloat() / steps.toFloat()
            val cx = startCx + dx * f
            val cy = startCy + dy * f
            val move = obtainMultiPointerEvent(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(0, 1),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                xs = floatArrayOf(cx - fingerHalfSpan, cx + fingerHalfSpan),
                ys = floatArrayOf(cy, cy)
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        val endCx = startCx + dx
        val endCy = startCy + dy
        t += frameIntervalMs
        val up1 = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = t,
            action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(0, 1),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(endCx - fingerHalfSpan, endCx + fingerHalfSpan),
            ys = floatArrayOf(endCy, endCy)
        )
        view.onTouchEvent(up1)
        up1.recycle()

        t += frameIntervalMs
        val up0 = obtainSinglePointerEvent(
            downTime, t, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER,
            endCx - fingerHalfSpan, endCy
        )
        view.onTouchEvent(up0)
        up0.recycle()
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

    private fun setPrivateFloat(view: DrawingSurfaceView, fieldName: String, value: Float) {
        val field = DrawingSurfaceView::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.setFloat(view, value)
    }

    private fun getPrivateBoolean(view: DrawingSurfaceView, fieldName: String): Boolean {
        val field = DrawingSurfaceView::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.getBoolean(view)
    }

    private fun setPrivateBoolean(view: DrawingSurfaceView, fieldName: String, value: Boolean) {
        val field = DrawingSurfaceView::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.setBoolean(view, value)
    }
}
