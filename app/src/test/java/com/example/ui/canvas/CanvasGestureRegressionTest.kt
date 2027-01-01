package com.example.ui.canvas

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CanvasGestureRegressionTest {

    // -------------------------------------------------------------------------
    // 1. Palm rejection + pure photo lasso selection: finger drag, inside tap, hold-stamp & outside drop
    // -------------------------------------------------------------------------

    @Test
    fun palmRejectionEnabled_photoOnlyLassoSelection_supportsFingerDragHoldStampAndStylusOutsideDrop() {
        val surface = createLaidOutSurfaceView(1000, 1000)
        val photo = CollagePhotoItem(
            id = "photo_cutout_1",
            filePath = "mem://photo_cutout_1",
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.30f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val lassoPolygon = listOf(
            NormalizedPoint(0.35f, 0.35f),
            NormalizedPoint(0.65f, 0.35f),
            NormalizedPoint(0.65f, 0.65f),
            NormalizedPoint(0.35f, 0.65f)
        )
        configureSurface(
            surface = surface,
            tool = BrushTool.CUT_LASSO,
            palmRejection = true,
            photos = listOf(photo),
            selectedLassoIds = emptySet(),
            selectedLassoPhotoIds = setOf(photo.id),
            selectedLassoPolygon = lassoPolygon
        )

        var transformCommittedCount = 0
        var committedDx = 0f
        var committedDy = 0f
        var viewportTransformed = false
        var selectionClearedCount = 0
        val tapStamps = mutableListOf<Pair<Float, Float>>()

        surface.onLassoTransformCommitted = { _, dx, dy, _, _, _, _, _ ->
            transformCommittedCount++
            committedDx = dx
            committedDy = dy
        }
        surface.onViewportTransformingChanged = { active ->
            if (active) viewportTransformed = true
        }
        surface.onLassoTapStampRequested = { nx, ny, _, _, _, _, _ ->
            tapStamps.add(nx to ny)
        }
        surface.onLassoSelectionChanged = { ids ->
            if (ids.isEmpty()) selectionClearedCount++
        }

        // A. Finger drags the photo-only lasso selection from (500, 500) -> (650, 580)
        val t0 = SystemClock.uptimeMillis()
        dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 1, MotionEvent.TOOL_TYPE_FINGER, 500f, 500f)
        dispatchSingle(surface, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 1, MotionEvent.TOOL_TYPE_FINGER, 650f, 580f)
        dispatchSingle(surface, t0, t0 + 32L, MotionEvent.ACTION_UP, 1, MotionEvent.TOOL_TYPE_FINGER, 650f, 580f)

        assertEquals("Expected photo-only lasso finger drag to commit transform", 1, transformCommittedCount)
        assertEquals(0.15f, committedDx, 0.01f)
        assertEquals(0.08f, committedDy, 0.01f)
        assertFalse("Finger drag on photo-only lasso must not enter viewport pan", viewportTransformed)

        // B. Finger taps inside photo-only lasso selection without movement -> stays floating, NO accidental stamp
        val t1 = t0 + 100L
        dispatchSingle(surface, t1, t1, MotionEvent.ACTION_DOWN, 2, MotionEvent.TOOL_TYPE_FINGER, 500f, 500f)
        dispatchSingle(surface, t1, t1 + 20L, MotionEvent.ACTION_UP, 2, MotionEvent.TOOL_TYPE_FINGER, 502f, 499f)

        assertTrue("Stationary tap inside photo-only lasso must not stamp", tapStamps.isEmpty())
        assertEquals("Stationary tap inside photo-only lasso must not drop selection", 0, selectionClearedCount)
        assertTrue("Photo-only lasso selection should remain floating", surface.isLassoPaperLiftedForTest())

        // C. Finger holds photo-only lasso selection + secondary finger quick-taps -> triggers in-place stamp
        val t2 = t1 + 100L
        dispatchSingle(surface, t2, t2, MotionEvent.ACTION_DOWN, 3, MotionEvent.TOOL_TYPE_FINGER, 500f, 500f)
        dispatchMulti(
            view = surface,
            downTime = t2,
            eventTime = t2 + 110L,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(3, 4),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(500f, 200f),
            ys = floatArrayOf(500f, 200f)
        )
        dispatchMulti(
            view = surface,
            downTime = t2,
            eventTime = t2 + 150L,
            action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            pointerIds = intArrayOf(3, 4),
            toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            xs = floatArrayOf(500f, 201f),
            ys = floatArrayOf(500f, 200f)
        )
        dispatchSingle(surface, t2, t2 + 190L, MotionEvent.ACTION_UP, 3, MotionEvent.TOOL_TYPE_FINGER, 500f, 500f)

        assertEquals("Expected hold + secondary finger tap to trigger 1 stamp", 1, tapStamps.size)
        assertEquals(0.50f, tapStamps.first().first, 0.01f)
        assertEquals(0.50f, tapStamps.first().second, 0.01f)

        // D. Stylus taps outside selection -> drops & exits selection without stamping
        val t3 = t2 + 300L
        dispatchSingle(surface, t3, t3, MotionEvent.ACTION_DOWN, 5, MotionEvent.TOOL_TYPE_STYLUS, 120f, 120f)
        dispatchSingle(surface, t3, t3 + 20L, MotionEvent.ACTION_UP, 5, MotionEvent.TOOL_TYPE_STYLUS, 121f, 121f)

        assertEquals("Outside tap must not stamp", 1, tapStamps.size)
        assertEquals("Outside tap must clear selection", 1, selectionClearedCount)
        assertFalse("Lasso selection must be cleared after outside tap", surface.isLassoPaperLiftedForTest())
    }

    // -------------------------------------------------------------------------
    // 2. Live pinch-exit (< 0.72f) interrupted by ACTION_CANCEL rebounds to 1.0f
    // -------------------------------------------------------------------------

    @Test
    fun livePinchExitBelowThreshold_onActionCancel_reboundsViewportToIdentity() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface = surface, tool = BrushTool.FOUNTAIN_PEN, palmRejection = false)

        var pinchExitStarted = false
        val pinchExitEnds = mutableListOf<Triple<Boolean, Float, Float>>()
        surface.onPinchExitStart = { pinchExitStarted = true }
        surface.onPinchExitUpdate = { _, _, _ -> }
        surface.onPinchExitEnd = { commit, scale, vel ->
            pinchExitEnds.add(Triple(commit, scale, vel))
        }

        val t0 = SystemClock.uptimeMillis()
        // Two-finger inward pinch from span=600px down to span=360px (scale ~ 0.60f < 0.72f)
        performTwoFingerPinchBelowThreshold(surface, t0)

        val scaleBeforeCancel = getPrivateFloat(surface, "viewScale")
        assertTrue(
            "Expected live pinch-exit scale < 0.72f before ACTION_CANCEL, got $scaleBeforeCancel",
            scaleBeforeCancel < CanvasZoomMath.PINCH_EXIT_THRESHOLD
        )
        assertTrue("Expected live pinch-exit to be active before ACTION_CANCEL", pinchExitStarted)
        assertTrue("Expected isLivePinchExiting=true before ACTION_CANCEL", getPrivateBoolean(surface, "isLivePinchExiting"))

        // System cancels the gesture while shrunk below 0.72f
        dispatchMulti(
            surface, t0, t0 + 96L,
            MotionEvent.ACTION_CANCEL,
            intArrayOf(10, 11),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            floatArrayOf(320f, 680f),
            floatArrayOf(1000f, 1000f)
        )

        // Advance Robolectric main looper past the 240ms rebound animation
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L, TimeUnit.MILLISECONDS)

        assertEquals(
            "Viewport scale must rebound to 1.0f after ACTION_CANCEL",
            CanvasZoomMath.IDENTITY_SCALE,
            getPrivateFloat(surface, "viewScale"),
            0.001f
        )
        assertEquals(0f, getPrivateFloat(surface, "offsetX"), 0.5f)
        assertEquals(0f, getPrivateFloat(surface, "offsetY"), 0.5f)
        assertFalse("isLivePinchExiting must clear after rebound", getPrivateBoolean(surface, "isLivePinchExiting"))
        assertTrue("Expected onPinchExitEnd to be invoked on cancel rebound", pinchExitEnds.isNotEmpty())
        assertFalse("ACTION_CANCEL must never commit pinch exit", pinchExitEnds.last().first)
        assertEquals(CanvasZoomMath.IDENTITY_SCALE, pinchExitEnds.last().second, 0.001f)
    }

    // -------------------------------------------------------------------------
    // 3. Live pinch-exit (< 0.72f) interrupted by stylus resets viewport to 1.0f
    // -------------------------------------------------------------------------

    @Test
    fun livePinchExitBelowThreshold_interruptedByStylus_resetsViewportBeforeInking() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        configureSurface(surface = surface, tool = BrushTool.FOUNTAIN_PEN, palmRejection = true)

        val committed = mutableListOf<CanvasStroke>()
        val pinchExitEnds = mutableListOf<Triple<Boolean, Float, Float>>()
        surface.onStrokeCompleted = { committed.add(it) }
        surface.onPinchExitStart = { }
        surface.onPinchExitUpdate = { _, _, _ -> }
        surface.onPinchExitEnd = { commit, scale, vel ->
            pinchExitEnds.add(Triple(commit, scale, vel))
        }

        val t0 = SystemClock.uptimeMillis()
        // Two-finger pinch shrinks viewport below 0.72f
        performTwoFingerPinchBelowThreshold(surface, t0)

        val scaleBeforeStylus = getPrivateFloat(surface, "viewScale")
        assertTrue(
            "Expected live pinch-exit scale < 0.72f before stylus down, got $scaleBeforeStylus",
            scaleBeforeStylus < CanvasZoomMath.PINCH_EXIT_THRESHOLD
        )

        // Stylus lands as 3rd pointer while fingers are still pinching -> must reset viewport immediately & start inking
        dispatchMulti(
            surface, t0, t0 + 96L,
            MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(10, 11, 20),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(320f, 680f, 250f),
            floatArrayOf(1000f, 1000f, 500f)
        )

        assertEquals(
            "Viewport scale must reset immediately to 1.0f when stylus interrupts live pinch-exit",
            CanvasZoomMath.IDENTITY_SCALE,
            getPrivateFloat(surface, "viewScale"),
            0.001f
        )
        assertEquals(0f, getPrivateFloat(surface, "offsetX"), 0.5f)
        assertEquals(0f, getPrivateFloat(surface, "offsetY"), 0.5f)
        assertFalse("isLivePinchExiting must be cleared on stylus interruption", getPrivateBoolean(surface, "isLivePinchExiting"))
        assertTrue("Expected onPinchExitEnd(false, 1.0f, 0f) on stylus interruption", pinchExitEnds.isNotEmpty())
        assertFalse(pinchExitEnds.last().first)
        assertTrue("Stylus stroke must start immediately after viewport reset", surface.isDrawingStrokeForTest())
        assertEquals(20, surface.getActiveStrokePointerIdForTest())

        // Stylus moves to (400, 800) and lifts -> stroke points must match 1:1 full-screen normalized coords
        dispatchMulti(
            surface, t0, t0 + 112L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(10, 11, 20),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(320f, 680f, 400f),
            floatArrayOf(1000f, 1000f, 800f)
        )
        dispatchMulti(
            surface, t0, t0 + 128L,
            MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(10, 11, 20),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS),
            floatArrayOf(320f, 680f, 400f),
            floatArrayOf(1000f, 1000f, 800f)
        )

        assertEquals("Expected 1 committed stylus stroke", 1, committed.size)
        val pts = committed.first().points
        assertEquals(0.25f, pts.first().x, 0.01f)
        assertEquals(0.25f, pts.first().y, 0.01f)
        assertEquals(0.40f, pts.last().x, 0.01f)
        assertEquals(0.40f, pts.last().y, 0.01f)
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun performTwoFingerPinchBelowThreshold(surface: DrawingSurfaceView, t0: Long) {
        // Finger 1 down at (200, 1000)
        dispatchSingle(surface, t0, t0, MotionEvent.ACTION_DOWN, 10, MotionEvent.TOOL_TYPE_FINGER, 200f, 1000f)
        // Finger 2 down at (800, 1000) -> initial span = 600px
        dispatchMulti(
            surface, t0, t0 + 16L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(10, 11),
            intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
            floatArrayOf(200f, 800f),
            floatArrayOf(1000f, 1000f)
        )
        // Pinch inward progressively to span = 360px (ratio = 0.60 < 0.72)
        val spans = listOf(520f, 440f, 360f)
        spans.forEachIndexed { idx, span ->
            val half = span * 0.5f
            dispatchMulti(
                surface, t0, t0 + 32L + idx * 16L,
                MotionEvent.ACTION_MOVE,
                intArrayOf(10, 11),
                intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER),
                floatArrayOf(500f - half, 500f + half),
                floatArrayOf(1000f, 1000f)
            )
        }
    }

    private fun createLaidOutSurfaceView(width: Int, height: Int): DrawingSurfaceView {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = DrawingSurfaceView(context)
        val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        view.measure(wSpec, hSpec)
        view.layout(0, 0, width, height)
        return view
    }

    private fun configureSurface(
        surface: DrawingSurfaceView,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        palmRejection: Boolean = false,
        photos: List<CollagePhotoItem> = emptyList(),
        selectedLassoIds: Set<String> = emptySet(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        selectedLassoPolygon: List<NormalizedPoint> = emptyList()
    ) {
        surface.updateState(
            strokes = emptyList(),
            photos = photos,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = palmRejection,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            selectedLassoPhotoIds = selectedLassoPhotoIds,
            selectedLassoPolygon = selectedLassoPolygon,
            eyedropperActive = false,
            loupeActive = false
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
        y: Float
    ) {
        val event = obtainMultiPointerEvent(
            downTime = downTime,
            eventTime = eventTime,
            action = action,
            pointerIds = intArrayOf(pointerId),
            toolTypes = intArrayOf(toolType),
            xs = floatArrayOf(x),
            ys = floatArrayOf(y)
        )
        view.onTouchEvent(event)
        event.recycle()
    }

    private fun dispatchMulti(
        view: DrawingSurfaceView,
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerIds: IntArray,
        toolTypes: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val event = obtainMultiPointerEvent(downTime, eventTime, action, pointerIds, toolTypes, xs, ys)
        view.onTouchEvent(event)
        event.recycle()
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

    private fun getPrivateFloat(target: Any, fieldName: String): Float {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.getFloat(target)
    }

    private fun getPrivateBoolean(target: Any, fieldName: String): Boolean {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.getBoolean(target)
    }
}
