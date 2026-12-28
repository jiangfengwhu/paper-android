package com.example.ui.canvas

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawingSurfaceViewPalmRejectionTest {

    // -------------------------------------------------------------------------
    // 1. Stylus first -> Palm lands & lifts -> Stroke uninterrupted & committed
    // -------------------------------------------------------------------------

    @Test
    fun stylusFirst_palmLandsAndLiftsWithHistoricalSamples_doesNotInterruptStrokeEvenWhenPalmRejectionOff() {
        for (palmRejection in listOf(true, false)) {
            val surface = createLaidOutSurfaceView(1000, 2000)
            configureSurface(surface, palmRejection = palmRejection, rewindEnabled = true)

            val committed = mutableListOf<CanvasStroke>()
            var viewportTransforming = false
            var rewindActivated = false
            var undoCount = 0
            surface.onStrokeCompleted = { committed.add(it) }
            surface.onViewportTransformingChanged = { if (it) viewportTransforming = true }
            surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }
            surface.onUndoRequested = { undoCount++; true }

            val t0 = SystemClock.uptimeMillis()

            // Stylus (id=11) down at (200, 400)
            dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 11, MotionEvent.TOOL_TYPE_STYLUS, 200f, 400f)
            assertTrue("Expected isDrawingStroke=true after stylus down", surface.isDrawingStrokeForTest())
            assertEquals(11, surface.getActiveStrokePointerIdForTest())

            // Palm (id=22) lands at index 1 while stylus is drawing
            dispatchMulti(
                surface, t0, t0 + 16L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(11, 22),
                intArrayOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_FINGER),
                floatArrayOf(200f, 820f),
                floatArrayOf(400f, 1650f)
            )
            assertTrue("Palm landing must keep isDrawingStroke=true (palmRejection=$palmRejection)", surface.isDrawingStrokeForTest())
            assertEquals(11, surface.getActiveStrokePointerIdForTest())

            // Multi-pointer move with historical batch where palm is placed at index 0 and stylus at index 1!
            val moveWithHistory = obtainMultiPointerEvent(
                downTime = t0,
                eventTime = t0 + 24L,
                action = MotionEvent.ACTION_MOVE,
                pointerIds = intArrayOf(22, 11),
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                xs = floatArrayOf(840f, 240f),
                ys = floatArrayOf(1660f, 440f)
            )
            addBatchToMultiEvent(
                event = moveWithHistory,
                eventTime = t0 + 32L,
                xs = floatArrayOf(860f, 280f),
                ys = floatArrayOf(1680f, 480f)
            )
            surface.onTouchEvent(moveWithHistory)
            moveWithHistory.recycle()

            assertTrue("isDrawingStroke must stay true after batched move", surface.isDrawingStrokeForTest())

            // Palm (id=22, index 0) lifts while stylus (id=11, index 1) remains on screen
            dispatchMulti(
                surface, t0, t0 + 48L,
                MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(22, 11),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                floatArrayOf(860f, 280f),
                floatArrayOf(1680f, 480f)
            )
            assertTrue("Palm lifting must not end or cancel active stylus stroke", surface.isDrawingStrokeForTest())
            assertEquals("Stroke must not commit prematurely on palm lift", 0, committed.size)

            // Stylus moves to (340, 540) and lifts
            dispatchSingle(surface, t0, t0 + 64L, MotionEvent.ACTION_MOVE, 11, MotionEvent.TOOL_TYPE_STYLUS, 340f, 540f)
            dispatchSingle(surface, t0, t0 + 80L, MotionEvent.ACTION_UP, 11, MotionEvent.TOOL_TYPE_STYLUS, 340f, 540f)

            assertFalse("isDrawingStroke must reset after stylus lift", surface.isDrawingStrokeForTest())
            assertEquals(MotionEvent.INVALID_POINTER_ID, surface.getActiveStrokePointerIdForTest())
            assertFalse("Must never enter viewport transforming", viewportTransforming)
            assertFalse("Must never activate Rewind", rewindActivated)
            assertEquals("Must never trigger tap undo", 0, undoCount)
            assertEquals("Expected exactly 1 committed stylus stroke", 1, committed.size)

            val pts = committed.first().points
            // 1 down + 1 historical + 1 current from batched move + 1 move after palm lift = 4 points
            assertEquals("Expected all 4 stylus points including historical sample", 4, pts.size)
            assertTrue("No palm coordinates (x > 0.7) may leak into stroke", pts.all { it.x < 0.5f })
            assertEquals(0.20f, pts[0].x, 0.01f)
            assertEquals(0.24f, pts[1].x, 0.01f)
            assertEquals(0.28f, pts[2].x, 0.01f)
            assertEquals(0.34f, pts[3].x, 0.01f)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Palm lands first (palmRejectionEnabled=true) -> Stylus starts & commits
    // -------------------------------------------------------------------------

    @Test
    fun palmRejectionEnabled_palmLandsFirstThenStylusDraws_cancelsPalmPanAndCommitsStylusStroke() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)

        val committed = mutableListOf<CanvasStroke>()
        var rewindActivated = false
        var undoCount = 0
        var redoCount = 0
        surface.onStrokeCompleted = { committed.add(it) }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }
        surface.onUndoRequested = { undoCount++; true }
        surface.onRedoRequested = { redoCount++; true }

        val t0 = SystemClock.uptimeMillis()

        // 1. Palm (id=30, index 0) lands first -> enters palm-rejection single-finger pan mode
        dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 30, MotionEvent.TOOL_TYPE_FINGER, 780f, 1600f)
        assertFalse("Palm alone must not start a stroke", surface.isDrawingStrokeForTest())

        // 2. Stylus (id=40, index 1) lands via ACTION_POINTER_DOWN -> cancels palm transform & starts stylus stroke
        dispatchMulti(
            surface, t0, t0 + 16L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(30, 40),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(780f, 220f),
            floatArrayOf(1600f, 420f)
        )
        assertTrue("Stylus pointer down must start stroke immediately", surface.isDrawingStrokeForTest())
        assertEquals(40, surface.getActiveStrokePointerIdForTest())

        // 3. Both palm and stylus move (even rotating/pinching) -> must only sample stylus (index 1), never zoom/rewind
        val scaleBefore = getPrivateFloat(surface, "viewScale")
        dispatchMulti(
            surface, t0, t0 + 32L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(30, 40),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(820f, 280f),
            floatArrayOf(1620f, 480f)
        )
        dispatchMulti(
            surface, t0, t0 + 48L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(30, 40),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(860f, 350f),
            floatArrayOf(1550f, 550f)
        )

        assertEquals("Viewport scale must not change during palm+stylus move", scaleBefore, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertFalse("Rewind must not activate during palm+stylus move", rewindActivated)

        // 4. Palm (index 0, id=30) lifts first -> stylus stroke continues uninterrupted
        dispatchMulti(
            surface, t0, t0 + 64L,
            MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(30, 40),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(860f, 350f),
            floatArrayOf(1550f, 550f)
        )
        assertTrue("Stylus stroke must stay active after palm lifts", surface.isDrawingStrokeForTest())
        assertEquals(0, committed.size)

        // 5. Stylus (now index 0, id=40) moves and lifts -> commits full stroke
        dispatchSingle(surface, t0, t0 + 80L, MotionEvent.ACTION_MOVE, 40, MotionEvent.TOOL_TYPE_STYLUS, 420f, 620f)
        dispatchSingle(surface, t0, t0 + 96L, MotionEvent.ACTION_UP, 40, MotionEvent.TOOL_TYPE_STYLUS, 420f, 620f)

        assertFalse(surface.isDrawingStrokeForTest())
        assertEquals("Expected 1 committed stylus stroke", 1, committed.size)
        assertEquals(0, undoCount)
        assertEquals(0, redoCount)

        val pts = committed.first().points
        assertEquals(4, pts.size)
        assertTrue("All points must belong to stylus (x < 0.5)", pts.all { it.x < 0.5f })
        assertEquals(0.22f, pts.first().x, 0.01f)
        assertEquals(0.42f, pts.last().x, 0.01f)
    }

    @Test
    fun palmRejectionEnabled_palmFirstThenStylusEraserAndBarrelButton_commitsEraserAndAllowsSecondStroke() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true, barrelEraser = true)

        val committed = mutableListOf<CanvasStroke>()
        surface.onStrokeCompleted = { committed.add(it) }

        val t0 = SystemClock.uptimeMillis()

        // 1. Palm (id=50) lands first
        dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 50, MotionEvent.TOOL_TYPE_FINGER, 800f, 1600f)

        // 2. Stylus physical eraser (TOOL_TYPE_ERASER, id=60) lands at index 1
        dispatchMulti(
            surface, t0, t0 + 16L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(50, 60),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_ERASER),
            floatArrayOf(800f, 300f),
            floatArrayOf(1600f, 500f)
        )
        assertTrue(surface.isDrawingStrokeForTest())
        assertEquals(60, surface.getActiveStrokePointerIdForTest())

        // 3. Move & lift stylus eraser while palm stays resting
        dispatchMulti(
            surface, t0, t0 + 32L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(50, 60),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_ERASER),
            floatArrayOf(805f, 380f),
            floatArrayOf(1605f, 560f)
        )
        dispatchMulti(
            surface, t0, t0 + 48L,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(50, 60),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_ERASER),
            floatArrayOf(805f, 380f),
            floatArrayOf(1605f, 560f)
        )
        assertEquals("Eraser stroke must commit when stylus lifts", 1, committed.size)
        assertEquals(BrushTool.ERASER.name, committed[0].tool)

        // 4. While palm still rests, stylus lands again with barrel button pressed -> starts second eraser stroke
        dispatchMulti(
            surface, t0, t0 + 64L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(50, 61),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(805f, 250f),
            floatArrayOf(1605f, 450f),
            buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY
        )
        dispatchMulti(
            surface, t0, t0 + 80L,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(50, 61),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(805f, 250f),
            floatArrayOf(1605f, 450f),
            buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY
        )
        dispatchSingle(surface, t0, t0 + 96L, MotionEvent.ACTION_UP, 50, MotionEvent.TOOL_TYPE_FINGER, 805f, 1605f)

        assertEquals("Both stylus strokes must commit while palm rested", 2, committed.size)
        assertEquals(BrushTool.ERASER.name, committed[1].tool)
    }

    // -------------------------------------------------------------------------
    // 3. Mixed pointers (stylus + palm) NEVER trigger pinch zoom, Rewind, or multi-finger tap
    // -------------------------------------------------------------------------

    @Test
    fun mixedStylusAndPalmPointers_neverTriggerPinchZoomRewindOrQuickTapUndo() {
        for (palmRejection in listOf(true, false)) {
            val surface = createLaidOutSurfaceView(1000, 2000)
            configureSurface(surface, palmRejection = palmRejection, rewindEnabled = true)

            var undoCount = 0
            var redoCount = 0
            var rewindActivated = false
            surface.onUndoRequested = { undoCount++; true }
            surface.onRedoRequested = { redoCount++; true }
            surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }

            val t0 = SystemClock.uptimeMillis()

            // Quick 2-pointer tap with finger + stylus -> must NEVER trigger undo
            dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, 300f, 600f)
            dispatchMulti(
                surface, t0, t0 + 16L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(0, 1),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                floatArrayOf(300f, 500f),
                floatArrayOf(600f, 600f)
            )
            dispatchMulti(
                surface, t0, t0 + 48L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(0, 1),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                floatArrayOf(300f, 500f),
                floatArrayOf(600f, 600f)
            )
            dispatchSingle(surface, t0, t0 + 64L, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER, 300f, 600f)

            assertEquals("Mixed finger+stylus quick tap must not undo (palmRejection=$palmRejection)", 0, undoCount)
            assertEquals(0, redoCount)

            // Large rotation + pinch expansion with stylus + finger -> must NEVER zoom or rewind
            val t1 = t0 + 500L
            val cx = 500f
            val cy = 1000f
            dispatchSingle(surface, t1, t1, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, cx - 120f, cy)
            dispatchMulti(
                surface, t1, t1 + 16L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(0, 1),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                floatArrayOf(cx - 120f, cx + 120f),
                floatArrayOf(cy, cy)
            )
            var angle = 0f
            var radius = 120f
            var curTime = t1 + 16L
            repeat(20) {
                angle -= 0.03f
                radius += 8f
                curTime += 16L
                dispatchMulti(
                    surface, t1, curTime,
                    MotionEvent.ACTION_MOVE,
                    intArrayOf(0, 1),
                    intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                    floatArrayOf(cx - cos(angle) * radius, cx + cos(angle) * radius),
                    floatArrayOf(cy - sin(angle) * radius, cy + sin(angle) * radius)
                )
            }
            dispatchMulti(
                surface, t1, curTime + 16L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(0, 1),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
                floatArrayOf(cx - cos(angle) * radius, cx + cos(angle) * radius),
                floatArrayOf(cy - sin(angle) * radius, cy + sin(angle) * radius)
            )
            dispatchSingle(
                surface, t1, curTime + 32L,
                MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER,
                cx - cos(angle) * radius, cy - sin(angle) * radius
            )

            assertFalse("Mixed stylus+palm must never activate Rewind (palmRejection=$palmRejection)", rewindActivated)
            assertEquals("Mixed stylus+palm must never zoom viewport (palmRejection=$palmRejection)", 1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
            assertEquals(0, undoCount)
        }
    }

    // -------------------------------------------------------------------------
    // 4. Pure-finger gestures, SMUDGE preservation, and INVALID_POINTER_ID safety
    // -------------------------------------------------------------------------

    @Test
    fun pureFingerGestures_pinchZoomPanRewindAndSingleFingerPanAndSmudge_remainIntact() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)

        var undoCount = 0
        var rewindActivated = false
        val committed = mutableListOf<CanvasStroke>()
        surface.onUndoRequested = { undoCount++; true }
        surface.onRewindActiveChanged = { active, _ -> if (active) rewindActivated = true }
        surface.onStrokeCompleted = { committed.add(it) }

        val t0 = SystemClock.uptimeMillis()

        // 1. Pure 2-finger pinch zoom works
        dispatchTwoFingerGesture(
            surface, cx = 500f, cy = 1000f, startRadius = 100f,
            radii = List(8) { i -> 100f + (i + 1) * 18f },
            angleSteps = List(8) { 0f },
            downTime = t0
        )
        val zoomedScale = getPrivateFloat(surface, "viewScale")
        assertTrue("Pure 2-finger pinch must zoom in, got $zoomedScale", zoomedScale > 1.3f)

        // 2. Single-finger pan when palmRejectionEnabled=true & no stylus
        val offsetBefore = getPrivateFloat(surface, "offsetX")
        val t1 = t0 + 500L
        dispatchSingle(surface, t1, t1, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, 500f, 1000f)
        dispatchSingle(surface, t1, t1 + 16L, MotionEvent.ACTION_MOVE, 0, MotionEvent.TOOL_TYPE_FINGER, 420f, 1000f)
        dispatchSingle(surface, t1, t1 + 32L, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER, 420f, 1000f)
        assertTrue(
            "Single-finger pan should adjust offsetX when zoomed with palmRejectionEnabled=true",
            getPrivateFloat(surface, "offsetX") != offsetBefore
        )

        // 3. Pure 2-finger circular Rewind works
        dispatchTwoFingerGesture(
            surface, cx = 500f, cy = 1000f, startRadius = 140f,
            radii = List(22) { 140f },
            angleSteps = List(22) { -0.02f },
            downTime = t0 + 1000L
        )
        assertTrue("Pure 2-finger rotation must activate Rewind", rewindActivated)
        assertEquals(1, undoCount)

        // 4. BrushTool.SMUDGE still allows finger drawing when palmRejectionEnabled=true
        configureSurface(surface, palmRejection = true, rewindEnabled = true, tool = BrushTool.SMUDGE)
        val t2 = t0 + 1800L
        dispatchSingle(surface, t2, t2, MotionEvent.ACTION_DOWN, 7, MotionEvent.TOOL_TYPE_FINGER, 300f, 600f)
        dispatchSingle(surface, t2, t2 + 16L, MotionEvent.ACTION_MOVE, 7, MotionEvent.TOOL_TYPE_FINGER, 380f, 640f)
        dispatchSingle(surface, t2, t2 + 32L, MotionEvent.ACTION_UP, 7, MotionEvent.TOOL_TYPE_FINGER, 380f, 640f)
        assertEquals("SMUDGE must allow finger stroke even with palmRejectionEnabled=true", 1, committed.size)
        assertEquals(BrushTool.SMUDGE.name, committed.first().tool)
    }

    @Test
    fun invalidAndMismatchedPointerId_safelyIgnoredWithoutCrashOrBogusCommit() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface, palmRejection = true, rewindEnabled = true)

        val committed = mutableListOf<CanvasStroke>()
        surface.onStrokeCompleted = { committed.add(it) }

        val t0 = SystemClock.uptimeMillis()

        // Start stylus stroke on pointerId = 77
        dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 77, MotionEvent.TOOL_TYPE_STYLUS, 200f, 400f)
        assertTrue(surface.isDrawingStrokeForTest())
        assertEquals(77, surface.getActiveStrokePointerIdForTest())

        // ACTION_MOVE containing ONLY an unrelated pointerId=99 -> findPointerIndex(77) == -1 -> must not crash or sample index 0
        dispatchSingle(surface, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 99, MotionEvent.TOOL_TYPE_FINGER, 900f, 1800f)
        assertTrue("Stroke must remain active after missing pointerId move", surface.isDrawingStrokeForTest())

        // Force activeStrokePointerId = INVALID_POINTER_ID to test defensive guard directly
        setPrivateInt(surface, "activeStrokePointerId", MotionEvent.INVALID_POINTER_ID)
        dispatchSingle(surface, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 99, MotionEvent.TOOL_TYPE_FINGER, 910f, 1810f)
        dispatchSingle(surface, t0, t0 + 48L, MotionEvent.ACTION_UP, 99, MotionEvent.TOOL_TYPE_FINGER, 910f, 1810f)

        assertEquals("Mismatched / INVALID_POINTER_ID ACTION_UP must not commit stroke", 0, committed.size)
        assertFalse("State must cleanly reset after ACTION_UP", surface.isDrawingStrokeForTest())
        assertEquals(MotionEvent.INVALID_POINTER_ID, surface.getActiveStrokePointerIdForTest())
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun createLaidOutSurfaceView(width: Int, height: Int): DrawingSurfaceView {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = DrawingSurfaceView(context)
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
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        barrelEraser: Boolean = true
    ) {
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = palmRejection,
            rewindEnabled = rewindEnabled,
            smartShape = false,
            barrelEraser = barrelEraser,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = false,
            loupeMagnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION
        )
    }

    private fun dispatchSingle(
        view: DrawingSurfaceView,
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerId: Int,
        toolType: Int,
        x: Float,
        y: Float,
        buttonState: Int = 0
    ) {
        val ev = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = eventTime,
            action = action,
            pointerIds = intArrayOf(pointerId),
            toolTypes = intArrayOf(toolType),
            xs = floatArrayOf(x),
            ys = floatArrayOf(y),
            buttonState = buttonState
        )
        view.onTouchEvent(ev)
        ev.recycle()
    }

    private fun dispatchMulti(
        view: DrawingSurfaceView,
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerIds: IntArray,
        toolTypes: IntArray,
        xs: FloatArray,
        ys: FloatArray,
        buttonState: Int = 0
    ) {
        val ev = obtainMultiPointerEvent(downTime, eventTime, action, pointerIds, toolTypes, xs, ys, buttonState)
        view.onTouchEvent(ev)
        ev.recycle()
    }

    private fun obtainMultiPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerIds: IntArray,
        toolTypes: IntArray,
        xs: FloatArray,
        ys: FloatArray,
        buttonState: Int = 0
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
            buttonState,
            1f,
            1f,
            0,
            0,
            0,
            0
        )
    }

    private fun addBatchToMultiEvent(
        event: MotionEvent,
        eventTime: Long,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val coords = Array(xs.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = 0.65f
                size = 0.2f
            }
        }
        event.addBatch(eventTime, coords, 0)
    }

    private fun dispatchTwoFingerGesture(
        view: DrawingSurfaceView,
        cx: Float,
        cy: Float,
        startRadius: Float,
        radii: List<Float>,
        angleSteps: List<Float>,
        downTime: Long
    ) {
        var angle = 0f
        var t = downTime
        dispatchSingle(view, downTime, t, MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER, cx - startRadius, cy)
        t += 16L
        dispatchMulti(
            view, downTime, t,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            floatArrayOf(cx - startRadius, cx + startRadius),
            floatArrayOf(cy, cy)
        )
        var lastRadius = startRadius
        for (i in radii.indices) {
            angle += angleSteps[i]
            lastRadius = radii[i]
            t += 16L
            dispatchMulti(
                view, downTime, t,
                MotionEvent.ACTION_MOVE,
                intArrayOf(0, 1),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                floatArrayOf(cx - cos(angle) * lastRadius, cx + cos(angle) * lastRadius),
                floatArrayOf(cy - sin(angle) * lastRadius, cy + sin(angle) * lastRadius)
            )
        }
        t += 16L
        dispatchMulti(
            view, downTime, t,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            floatArrayOf(cx - cos(angle) * lastRadius, cx + cos(angle) * lastRadius),
            floatArrayOf(cy - sin(angle) * lastRadius, cy + sin(angle) * lastRadius)
        )
        t += 16L
        dispatchSingle(
            view, downTime, t, MotionEvent.ACTION_UP, 0, MotionEvent.TOOL_TYPE_FINGER,
            cx - cos(angle) * lastRadius, cy - sin(angle) * lastRadius
        )
    }

    private fun getPrivateFloat(target: Any, fieldName: String): Float {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.getFloat(target)
    }

    private fun setPrivateInt(target: Any, fieldName: String, value: Int) {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.setInt(target, value)
    }
}
