package com.example.engine3d

import android.content.Context
import android.opengl.Matrix
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.MainCanvasLivePinchExitCoordinator
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.resolveFocusedShelfJournalId
import com.example.ui.canvas.CanvasZoomMath
import com.example.ui.canvas.DrawingSurfaceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ContinuousPinchZoom3DHandoffTest {

    private fun sampleJournals(count: Int = 3): List<JournalEntity> =
        (0 until count).map { idx ->
            JournalEntity(
                id = "j-$idx",
                title = "Journal $idx",
                coverType = "BUILTIN",
                coverValue = "emerald",
                defaultTemplate = "BLANK",
                sortOrder = idx,
                createdAt = 1_000L + idx,
                updatedAt = 2_000L + idx
            )
        }

    private fun samplePages(journalId: String, count: Int = 4): List<PageEntity> =
        (0 until count).map { idx ->
            PageEntity(
                id = "$journalId-p-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "Page ${idx + 1}",
                paperTemplate = "BLANK",
                updatedAt = 3_000L + idx
            )
        }

    private fun settlePhysics(controller: Unified3DSceneController, maxSteps: Int = 240) {
        repeat(maxSteps) {
            controller.stepPhysics(1f / 60f)
        }
        controller.updateRaycastObbTables()
    }

    private fun createController(
        onOpened: (String) -> Unit = {},
        onReturned: () -> Unit = {},
        onCanvasAligned: (String, String) -> Unit = { _, _ -> }
    ): Unified3DSceneController {
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = onOpened,
            onReturnedToShelf = onReturned,
            onCanvasAligned = onCanvasAligned,
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 1)
        )
        settlePhysics(controller, 60)
        return controller
    }

    private fun createSurfaceView(): DrawingSurfaceView {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        return DrawingSurfaceView(ctx).apply {
            layout(0, 0, 1080, 1920)
        }
    }

    private fun obtainTwoFingerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        toolType0: Int = MotionEvent.TOOL_TYPE_FINGER,
        toolType1: Int = MotionEvent.TOOL_TYPE_FINGER
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = toolType0
            },
            MotionEvent.PointerProperties().apply {
                id = 1
                toolType = toolType1
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = x0
                y = y0
                pressure = 1f
                size = 1f
            },
            MotionEvent.PointerCoords().apply {
                x = x1
                y = y1
                pressure = 1f
                size = 1f
            }
        )
        return MotionEvent.obtain(
            downTime, eventTime, action, 2, props, coords,
            0, 0, 1f, 1f, 0, 0, 0, 0
        )
    }

    private fun obtainSingleFingerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
            }
        )
        return MotionEvent.obtain(
            downTime, eventTime, action, 1, props, coords,
            0, 0, 1f, 1f, 0, 0, 0, 0
        )
    }

    // -------------------------------------------------------------------------
    // 1. 3D Continuous 4-Level Pinch Axis
    // -------------------------------------------------------------------------

    @Test
    fun `fan spread continuous inward pinch traverses grid straight to shelf in one gesture`() {
        var returnedCount = 0
        val controller = createController(onReturned = { returnedCount++ })
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 0.01f)
        assertEquals(1f, controller.bookOpenSpring.value, 0.01f)

        controller.onPinchBegin(540f, 960f)

        // Stage 1: moderate inward pinch drives gridFanSpring toward 1f while bookOpenSpring stays 1f
        controller.onPinchScale(0.60f) // delta = -0.40 -> gridFan ~= 0.66
        assertTrue("Stage 1 must advance gridFanSpring > 0.38f", controller.gridFanSpring.value > 0.38f)
        assertTrue("Stage 1 must not yet finish gridFanSpring", controller.gridFanSpring.value < 1f)
        assertEquals("Stage 1 must keep bookOpenSpring at 1f", 1f, controller.bookOpenSpring.value, 1e-4f)

        // Stage 2: continuing inward pinch past gridFanSpring == 1f seamlessly closes bookOpenSpring toward 0f
        controller.onPinchScale(0.30f) // accum = 0.18 -> delta = -0.82
        assertEquals("Stage 2 must clamp gridFanSpring at 1f", 1f, controller.gridFanSpring.value, 1e-4f)
        assertTrue(
            "Stage 2 must drive bookOpenSpring below 0.66f threshold (got ${controller.bookOpenSpring.value})",
            controller.bookOpenSpring.value < 0.66f
        )

        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals("Releasing after deep FAN_SPREAD pinch-in must land in SHELF", SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 0.01f)
        assertEquals(1, returnedCount)
    }

    @Test
    fun `grid outward pinch transitions first to fan spread then continues into canvas handoff`() {
        var alignedPageId: String? = null
        val controller = createController(onCanvasAligned = { _, pageId -> alignedPageId = pageId })
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        // Part A: Moderate outward pinch from GRID settles cleanly into FAN_SPREAD (does NOT skip to Canvas)
        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.45f) // delta = +0.45 -> gridFan = 1 - 0.7425 = 0.2575 (< 0.62f)
        assertTrue("Moderate GRID pinch-out must bring gridFanSpring below 0.62f", controller.gridFanSpring.value < 0.62f)
        assertEquals("Moderate GRID pinch-out must keep canvasZoomSpring at 0f", 0f, controller.canvasZoomSpring.value, 1e-4f)
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals("Moderate GRID pinch-out must settle in FAN_SPREAD", SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 0.01f)
        assertEquals(null, alignedPageId)

        // Part B: Return to GRID, then perform deep continuous outward pinch -> passes FAN_SPREAD into CANVAS_HANDOFF
        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.30f) // Stage 1: gridFanSpring drops, canvasZoomSpring stays 0f
        assertTrue(controller.gridFanSpring.value in 0.1f..0.9f)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)

        controller.onPinchScale(1.75f) // accum = 2.275 -> delta = +1.275 -> Stage 2 drives canvasZoomSpring > 0.34f
        assertEquals(0f, controller.gridFanSpring.value, 1e-4f)
        assertTrue("Deep GRID pinch-out must advance canvasZoomSpring > 0.34f", controller.canvasZoomSpring.value > 0.34f)
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertTrue("Canvas alignment callback must fire after deep GRID pinch-out", alignedPageId != null)
    }

    // -------------------------------------------------------------------------
    // 2. Real-Time 2D -> 3D Canvas Pinch Exit Protocol & Zero Replay
    // -------------------------------------------------------------------------

    @Test
    fun `live canvas pinch below 1x wakes 3D scene tracks progress and commits without snapTo 1f replay`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.syncToCanvasSession("j-0", "j-0-p-1")
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals(1f, controller.canvasZoomSpring.value, 1e-4f)

        var invalidatedPageId: String? = null
        var resumeCount = 0
        var pauseCount = 0
        var skipExitFade = false
        var backToPagesCount = 0

        val coordinator = MainCanvasLivePinchExitCoordinator(
            invalidatePageTexture = { invalidatedPageId = it },
            resume3DRendering = { resumeCount++ },
            pause3DRendering = { pauseCount++ },
            sceneController = controller,
            onSkipExitFadeChanged = { skipExitFade = it },
            onBackToPages = { backToPagesCount++ }
        )

        val surface = createSurfaceView()
        surface.onPinchExitStart = { coordinator.onStart("j-0", "j-0-p-1") }
        surface.onPinchExitUpdate = { sc, _, _ -> coordinator.onUpdate(sc) }
        surface.onPinchExitEnd = { committed, _, vel -> coordinator.onEnd(committed, vel) }

        val t0 = SystemClock.uptimeMillis()
        // Finger 0 down, Finger 1 down (span = 600px)
        surface.onTouchEvent(obtainSingleFingerEvent(t0, t0, MotionEvent.ACTION_DOWN, 240f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t0, t0 + 16,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                240f, 960f, 840f, 960f
            )
        )

        // Pinch inward to span = 480px (scale = 0.80f < 1.0f) -> wakes 3D immediately
        surface.onTouchEvent(obtainTwoFingerEvent(t0, t0 + 32, MotionEvent.ACTION_MOVE, 300f, 960f, 780f, 960f))
        assertEquals("j-0-p-1", invalidatedPageId)
        assertEquals("3D rendering must wake immediately when pinching below 1.0x", 1, resumeCount)
        assertEquals(0, pauseCount)
        assertTrue("Controller must be in live pinch-exit mode", controller.isLiveCanvasPinchExiting)
        val expectedMidZoom = CanvasZoomMath.mapPinchScaleToCanvasZoomProgress(0.80f)
        assertEquals(expectedMidZoom, controller.canvasZoomSpring.value, 0.03f)

        // Continue pinching inward past PINCH_EXIT_THRESHOLD (0.72f) to span = 390px (scale = 0.65f)
        surface.onTouchEvent(obtainTwoFingerEvent(t0, t0 + 48, MotionEvent.ACTION_MOVE, 345f, 960f, 735f, 960f))
        val liveZoomBeforeRelease = controller.canvasZoomSpring.value
        assertTrue(
            "canvasZoomSpring must track live pinch below 0.40f before release (got $liveZoomBeforeRelease)",
            liveZoomBeforeRelease < 0.40f
        )

        // Release fingers -> commits immediately with skipExitFade=true and NO snapTo(1f) replay
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t0, t0 + 64,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                345f, 960f, 735f, 960f
            )
        )
        surface.onTouchEvent(obtainSingleFingerEvent(t0, t0 + 80, MotionEvent.ACTION_UP, 345f, 960f))

        assertTrue("Committed pinch-exit must skip 110ms fade-out", skipExitFade)
        assertEquals(1, backToPagesCount)
        assertFalse(controller.isLiveCanvasPinchExiting)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(
            "Committed pinch-exit must NOT replay from 1.0f — must keep live value",
            liveZoomBeforeRelease,
            controller.canvasZoomSpring.value,
            0.01f
        )
        assertEquals(0f, controller.canvasZoomSpring.target, 1e-4f)
        assertTrue(
            "shouldSkipOpenJournalForPages must be true so MainActivity won't interrupt spring",
            controller.shouldSkipOpenJournalForPages("j-0")
        )
        assertEquals(0, pauseCount)

        // Physics settles smoothly from liveZoomBeforeRelease -> 0f
        settlePhysics(controller)
        assertEquals(0f, controller.canvasZoomSpring.value, 0.01f)
    }

    @Test
    fun `live canvas pinch reversal back above 1x and sub-threshold release re-pause 3D rendering`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.syncToCanvasSession("j-0", "j-0-p-0")

        var resumeCount = 0
        var pauseCount = 0
        var backToPagesCount = 0
        val coordinator = MainCanvasLivePinchExitCoordinator(
            invalidatePageTexture = {},
            resume3DRendering = { resumeCount++ },
            pause3DRendering = { pauseCount++ },
            sceneController = controller,
            onSkipExitFadeChanged = {},
            onBackToPages = { backToPagesCount++ }
        )

        val surface = createSurfaceView()
        surface.onPinchExitStart = { coordinator.onStart("j-0", "j-0-p-0") }
        surface.onPinchExitUpdate = { sc, _, _ -> coordinator.onUpdate(sc) }
        surface.onPinchExitEnd = { committed, _, vel -> coordinator.onEnd(committed, vel) }

        // Case 1: Pinch below 1.0x then reverse back above 1.0x without lifting -> re-pauses 3D immediately
        val t0 = SystemClock.uptimeMillis()
        surface.onTouchEvent(obtainSingleFingerEvent(t0, t0, MotionEvent.ACTION_DOWN, 240f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t0, t0 + 16,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                240f, 960f, 840f, 960f
            )
        )
        surface.onTouchEvent(obtainTwoFingerEvent(t0, t0 + 32, MotionEvent.ACTION_MOVE, 290f, 960f, 790f, 960f))
        assertEquals(1, resumeCount)
        assertEquals(0, pauseCount)

        // Reverse outward back above 1.0x (span = 660px -> scale = 1.10x)
        surface.onTouchEvent(obtainTwoFingerEvent(t0, t0 + 48, MotionEvent.ACTION_MOVE, 210f, 960f, 870f, 960f))
        assertEquals("Reversing back >= 1.0x must immediately re-pause 3D rendering", 1, pauseCount)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals(1f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals(0, backToPagesCount)

        // Release fingers (clean up gesture)
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t0, t0 + 64,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                210f, 960f, 870f, 960f
            )
        )
        surface.onTouchEvent(obtainSingleFingerEvent(t0, t0 + 80, MotionEvent.ACTION_UP, 210f, 960f))
        surface.resetViewport()

        // Case 2: Pinch below 1.0x (0.85f, above 0.72f exit threshold) and release -> rebounds to 1.0x and re-pauses 3D
        val t1 = t0 + 500
        surface.onTouchEvent(obtainSingleFingerEvent(t1, t1, MotionEvent.ACTION_DOWN, 240f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t1, t1 + 16,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                240f, 960f, 840f, 960f
            )
        )
        surface.onTouchEvent(obtainTwoFingerEvent(t1, t1 + 32, MotionEvent.ACTION_MOVE, 285f, 960f, 795f, 960f))
        assertEquals(2, resumeCount)
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t1, t1 + 48,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                285f, 960f, 795f, 960f
            )
        )
        surface.onTouchEvent(obtainSingleFingerEvent(t1, t1 + 64, MotionEvent.ACTION_UP, 285f, 960f))

        // Advance Robolectric looper past 240ms springBackAnimator duration
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS)
        assertEquals("Sub-threshold release must re-pause 3D after spring-back", 2, pauseCount)
        assertEquals(0, backToPagesCount)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals(1f, controller.canvasZoomSpring.value, 1e-4f)
    }

    @Test
    fun `zoomed-in canvas pinch inward hits 1x magnetic floor and never wakes 3D live exit`() {
        var liveStartCount = 0
        var liveEndCount = 0
        val surface = createSurfaceView()
        surface.onPinchExitStart = { liveStartCount++ }
        surface.onPinchExitEnd = { _, _, _ -> liveEndCount++ }

        // First gesture: zoom in to ~1.8x
        val t0 = SystemClock.uptimeMillis()
        surface.onTouchEvent(obtainSingleFingerEvent(t0, t0, MotionEvent.ACTION_DOWN, 390f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t0, t0 + 16,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                390f, 960f, 690f, 960f
            )
        )
        surface.onTouchEvent(obtainTwoFingerEvent(t0, t0 + 32, MotionEvent.ACTION_MOVE, 270f, 960f, 810f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t0, t0 + 48,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                270f, 960f, 810f, 960f
            )
        )
        surface.onTouchEvent(obtainSingleFingerEvent(t0, t0 + 64, MotionEvent.ACTION_UP, 270f, 960f))

        // Second gesture starting > 1.02x: aggressive pinch inward must stop at 1.0x magnetic floor
        val t1 = t0 + 300
        surface.onTouchEvent(obtainSingleFingerEvent(t1, t1, MotionEvent.ACTION_DOWN, 140f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t1, t1 + 16,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                140f, 960f, 940f, 960f
            )
        )
        surface.onTouchEvent(obtainTwoFingerEvent(t1, t1 + 32, MotionEvent.ACTION_MOVE, 460f, 960f, 620f, 960f))
        surface.onTouchEvent(
            obtainTwoFingerEvent(
                t1, t1 + 48,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                460f, 960f, 620f, 960f
            )
        )
        surface.onTouchEvent(obtainSingleFingerEvent(t1, t1 + 64, MotionEvent.ACTION_UP, 460f, 960f))

        assertEquals("Zoomed-in pinch inward must never start live 3D exit", 0, liveStartCount)
        assertEquals("Zoomed-in pinch inward must never trigger live 3D exit end", 0, liveEndCount)
    }

    @Test
    fun `live pinch exit flushes debounced save before invalidating texture and enables 3D frame updates`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.syncToCanvasSession("j-0", "j-0-p-1")

        val events = mutableListOf<String>()
        var livePinchExitActive = false

        val coordinator = MainCanvasLivePinchExitCoordinator(
            invalidatePageTexture = { pageId -> events.add("invalidate:$pageId") },
            resume3DRendering = { events.add("resume3d") },
            pause3DRendering = { events.add("pause3d") },
            sceneController = controller,
            onSkipExitFadeChanged = {},
            onBackToPages = { events.add("backToPages") },
            flushPendingPageSave = { events.add("flushSave") },
            onLivePinchExitActiveChanged = { active ->
                livePinchExitActive = active
                events.add("active:$active")
            }
        )

        val canvasTier = com.example.ui.AppTier.Canvas("j-0", "j-0-p-1")
        assertFalse(
            "Idle Canvas tier must not request 3D frames when live pinch exit is inactive",
            com.example.shouldRequestSceneFrameOnDataUpdate(canvasTier, livePinchExitActive)
        )

        coordinator.onStart("j-0", "j-0-p-1")
        assertTrue("Live pinch exit must activate state onStart", livePinchExitActive)
        assertTrue(
            "Canvas tier must request 3D frames while live pinch exit is active",
            com.example.shouldRequestSceneFrameOnDataUpdate(canvasTier, livePinchExitActive)
        )
        assertEquals(
            listOf("active:true", "flushSave", "invalidate:j-0-p-1", "resume3d"),
            events
        )

        // Cancel pinch exit -> deactivates live pinch state and pauses 3D rendering
        coordinator.onEnd(committed = false, releaseZoomVelocity = 0f)
        assertFalse("Cancelling live pinch exit must reset active state", livePinchExitActive)
        assertFalse(
            "After cancelling live pinch exit, Canvas tier must stop requesting 3D frames",
            com.example.shouldRequestSceneFrameOnDataUpdate(canvasTier, livePinchExitActive)
        )
        assertEquals("pause3d", events.last())
    }

    @Test
    fun `core invariants remain intact - cover tap opens fan spread and fan boards disabled`() {
        val controller = createController()
        controller.onSingleTap(540f, 960f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertFalse(Paper3DTextureView.shouldDrawFanHardcoverBoards())
        assertEquals(0f, Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.CANVAS_HANDOFF, 1f, 0.18f), 1e-4f)
        assertEquals(0f, Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.FAN_SPREAD, 0.5f, 0.18f), 1e-4f)
    }

    private fun screenPointOfShelfSlot(controller: Unified3DSceneController, index: Int): Pair<Float, Float> {
        val slot = controller.computeShelfSlot(index)
        val centerY = slot.bottomY + slot.height * slot.scale * 0.5f
        val clip = FloatArray(4)
        Matrix.multiplyMV(clip, 0, controller.viewProjMatrix, 0, floatArrayOf(slot.centerX, centerY, slot.z, 1f), 0)
        val sx = (clip[0] / clip[3] * 0.5f + 0.5f) * controller.viewportW
        val sy = (0.5f - clip[1] / clip[3] * 0.5f) * controller.viewportH
        return sx to sy
    }

    @Test
    fun `shelf pinch on non-focused side journal preloads immediately guards fan pages and zooms into canvas`() {
        var latestHud = SceneHudSnapshot()
        var alignedPair: Pair<String, String>? = null
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { jId, pId -> alignedPair = jId to pId },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        val journals = sampleJournals(3)
        val j0Pages = samplePages("j-0", 4)
        val j1Pages = samplePages("j-1", 3)
        controller.updateData(
            newJournals = journals,
            newPages = j0Pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 3, "j-2" to 1)
        )
        controller.scrollToJournalIndex(0)
        settlePhysics(controller)
        assertEquals("j-0", latestHud.focusedJournalId)
        assertNull(controller.activeJournalId)

        // Pinch begin on non-focused side journal j-1
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        controller.onPinchBegin(j1x, j1y)

        // Immediately binds activeJournalId and emits focusedJournalId = j-1 for Room preload
        assertEquals("j-1", controller.activeJournalId)
        assertEquals("j-1", latestHud.focusedJournalId)
        assertEquals(1, latestHud.focusedJournalIndex)
        assertEquals("j-1", resolveFocusedShelfJournalId(latestHud, controller.activeJournalId))

        // Before j-1 pages arrive, ownership guard must reject stale j-0 pages in drawSteppedFanBook & opening page
        assertFalse(
            "Stepped fan guard must block rendering stale j-0 pages while activeJournalId is j-1",
            Paper3DTextureView.canRenderSteppedFanPages(controller.pages, controller.activeJournalId)
        )
        assertNull(
            Paper3DTextureView.resolveShelfOpeningPage(
                pages = controller.pages,
                openingJournalId = controller.activeJournalId,
                mode = controller.mode,
                fanPage = controller.fanPageSpring.value,
                rememberedPageIndex = 0
            )
        )

        // Pinching past open=1 before j-1 pages arrive keeps canvasZoomSpring at 0f
        controller.onPinchScale(2.1f)
        assertEquals(1f, controller.bookOpenSpring.value, 1e-4f)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)

        // Simulate async Room preload completing with j-1 pages during the active pinch
        controller.updateData(
            newJournals = journals,
            newPages = j1Pages,
            currentJournalId = "j-1",
            pageCounts = mapOf("j-0" to 4, "j-1" to 3, "j-2" to 1)
        )
        assertTrue(
            "Stepped fan guard must allow rendering once j-1 pages match activeJournalId",
            Paper3DTextureView.canRenderSteppedFanPages(controller.pages, controller.activeJournalId)
        )

        // Continuing outward pinch now smoothly advances canvasZoomSpring into CANVAS_HANDOFF
        controller.onPinchScale(1.25f)
        assertTrue(
            "canvasZoomSpring must advance past 0.34f once target pages arrive (got ${controller.canvasZoomSpring.value})",
            controller.canvasZoomSpring.value > 0.34f
        )

        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals("j-1" to "j-1-p-0", alignedPair)
    }

    @Test
    fun `shelf pinch cancel on non-focused side journal closes book and restores focus consistency`() {
        var latestHud = SceneHudSnapshot()
        var openedCount = 0
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = { openedCount++ },
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 1)
        )
        controller.scrollToJournalIndex(0)
        settlePhysics(controller)
        assertEquals("j-0", latestHud.focusedJournalId)

        // Case 1: Immediate cancel without opening -> clears activeJournalId and restores shelf focus immediately
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        controller.onPinchBegin(j1x, j1y)
        assertEquals("j-1", controller.activeJournalId)
        assertEquals("j-1", latestHud.focusedJournalId)
        controller.onPinchEnd()
        assertNull("Immediate pinch cancel must clear activeJournalId", controller.activeJournalId)
        assertEquals("j-0", latestHud.focusedJournalId)
        assertEquals(0, openedCount)

        // Reset scroll to j-0 and test Case 2: Sub-threshold outward pinch then cancel -> smoothly closes and clears activeJournalId
        controller.scrollToJournalIndex(0)
        settlePhysics(controller)
        val (sideX, sideY) = screenPointOfShelfSlot(controller, 1)
        controller.onPinchBegin(sideX, sideY)
        controller.onPinchScale(1.18f) // bookOpen ~= 0.198 (< 0.34 threshold)
        assertTrue(controller.bookOpenSpring.value in 0.05f..0.33f)
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 1e-4f)
        assertNull("Settled sub-threshold pinch cancel must clear activeJournalId", controller.activeJournalId)
        assertEquals(0, openedCount)
    }

    @Test
    fun `live pinch exit commit invokes onCanvasZoomOutSettled only after zoom spring converges`() {
        var settledCount = 0
        var backToPagesCount = 0
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onCanvasZoomOutSettled = { settledCount++ }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", 3),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 3)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller, 60)
        controller.syncToCanvasSession("j-0", "j-0-p-2")

        val coordinator = MainCanvasLivePinchExitCoordinator(
            invalidatePageTexture = {},
            resume3DRendering = {},
            pause3DRendering = {},
            sceneController = controller,
            onSkipExitFadeChanged = {},
            onBackToPages = { backToPagesCount++ }
        )

        coordinator.onStart("j-0", "j-0-p-2")
        coordinator.onUpdate(0.70f)
        coordinator.onEnd(committed = true, releaseZoomVelocity = -1.2f)

        assertEquals(1, backToPagesCount)
        assertEquals("Deferred cleanup must not fire immediately on pinch commit", 0, settledCount)
        assertTrue(controller.canvasZoomSpring.value > 0.1f)

        settlePhysics(controller, 120)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)
        assertNull(controller.zoomingPageId)
        assertEquals("onCanvasZoomOutSettled must fire once after pinch-exit zoom settles", 1, settledCount)
    }

    @Test
    fun `shelf side-journal pinch abort below threshold restores pre-pinch scroll target without jumping`() {
        var latestHud = SceneHudSnapshot()
        var openedCount = 0
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = { openedCount++ },
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(4),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 1, "j-3" to 3)
        )
        controller.scrollToJournalIndex(0)
        settlePhysics(controller)
        assertEquals(0f, controller.shelfScroll.target, 1e-4f)
        assertEquals(0f, controller.shelfScroll.value, 1e-4f)
        assertEquals("j-0", latestHud.focusedJournalId)

        // Case 1: Immediate pinch end on side journal j-1 restores shelfScroll.target to 0f and does not jump
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        controller.onPinchBegin(j1x, j1y)
        assertEquals("j-1", controller.activeJournalId)
        assertEquals(1f, controller.shelfScroll.target, 1e-4f)

        controller.onPinchEnd()
        assertEquals("Immediate side-journal pinch abort must restore shelfScroll.target", 0f, controller.shelfScroll.target, 1e-4f)
        assertNull(controller.activeJournalId)
        assertEquals("j-0", latestHud.focusedJournalId)
        settlePhysics(controller)
        assertEquals("Shelf must not jump toward side journal after immediate abort", 0f, controller.shelfScroll.value, 1e-4f)
        assertEquals(0, openedCount)

        // Case 2: Sub-threshold outward pinch (< 0.34f) on side journal j-1 then release -> restores target 0f & stays on j-0
        val (sideX, sideY) = screenPointOfShelfSlot(controller, 1)
        controller.onPinchBegin(sideX, sideY)
        controller.onPinchScale(1.18f) // bookOpen ~= 0.198 (< 0.34f threshold)
        assertTrue(controller.bookOpenSpring.value in 0.05f..0.33f)
        assertEquals(1f, controller.shelfScroll.target, 1e-4f)

        controller.onPinchEnd()
        assertEquals("Sub-threshold side-journal pinch abort must restore shelfScroll.target immediately", 0f, controller.shelfScroll.target, 1e-4f)
        assertEquals("j-0", latestHud.focusedJournalId)

        // Advancing frames must close cover cleanly while keeping shelfScroll pinned at 0f
        repeat(15) {
            controller.stepPhysics(1f / 60f)
            assertEquals("Shelf must not drift during cover close after pinch abort", 0f, controller.shelfScroll.value, 1e-3f)
        }
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 1e-4f)
        assertEquals(0f, controller.shelfScroll.value, 1e-4f)
        assertEquals(0f, controller.shelfScroll.target, 1e-4f)
        assertNull(controller.activeJournalId)
        assertEquals("j-0", latestHud.focusedJournalId)
        assertEquals(0, openedCount)
    }

    @Test
    fun `shelf side-journal pinch abort clamps restored scroll target when journals shrink concurrently`() {
        var latestHud = SceneHudSnapshot()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        val initialJournals = sampleJournals(4)
        controller.updateData(
            newJournals = initialJournals,
            newPages = samplePages("j-2", 2),
            currentJournalId = "j-2",
            pageCounts = mapOf("j-0" to 2, "j-1" to 2, "j-2" to 2, "j-3" to 2)
        )
        controller.scrollToJournalIndex(2)
        settlePhysics(controller)
        assertEquals(2f, controller.shelfScroll.target, 1e-4f)

        // Begin pinch on side journal j-1 while focused on j-2
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        controller.onPinchBegin(j1x, j1y)
        assertEquals("j-1", controller.activeJournalId)
        assertEquals(1f, controller.shelfScroll.target, 1e-4f)

        // External data refresh shrinks journals to a single journal [j-0] mid-pinch
        controller.updateData(
            newJournals = initialJournals.take(1),
            newPages = samplePages("j-0", 2),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 2)
        )

        // Abort pinch -> restored shelfScroll.target (saved 2f) must be safely clamped to maxIdx (0f)
        controller.onPinchEnd()
        assertEquals(0f, controller.shelfScroll.target, 1e-4f)
        assertNull(controller.activeJournalId)
        settlePhysics(controller)
        assertEquals(0f, controller.shelfScroll.value, 1e-3f)
        assertEquals("j-0", latestHud.focusedJournalId)
    }
}
