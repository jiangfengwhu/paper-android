package com.example.engine3d

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.PageContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Paper3DTextureViewTouchTest {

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

    private fun samplePages(journalId: String, count: Int = 8): List<PageEntity> =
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

    private fun settlePhysics(controller: Unified3DSceneController, steps: Int = 180) {
        repeat(steps) { controller.stepPhysics(1f / 60f) }
        controller.updateRaycastObbTables()
    }

    private fun createTestHarness(
        onOpened: (String) -> Unit = {},
        onCanvasAligned: (String, String) -> Unit = { _, _ -> }
    ): Pair<Unified3DSceneController, Paper3DTextureView> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = onOpened,
            onReturnedToShelf = {},
            onCanvasAligned = onCanvasAligned,
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 8),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 8, "j-1" to 4, "j-2" to 2)
        )
        settlePhysics(controller, 60)

        val view = Paper3DTextureView(
            context = context,
            controller = controller,
            parsePageContent = { PageContent() }
        )
        return controller to view
    }

    private fun obtainSingleEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float
    ): MotionEvent = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)

    private fun obtainMultiPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ): MotionEvent {
        val props = Array(ids.size) { idx ->
            MotionEvent.PointerProperties().apply {
                id = ids[idx]
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(ids.size) { idx ->
            MotionEvent.PointerCoords().apply {
                x = xs[idx]
                y = ys[idx]
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            ids.size,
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

    @Test
    fun `single tap fires immediately on ACTION_UP without waiting 300ms double-tap timeout`() {
        var openedJournalId: String? = null
        val (controller, view) = createTestHarness(onOpened = { openedJournalId = it })
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)

        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        val up = obtainSingleEvent(downTime, downTime + 45L, MotionEvent.ACTION_UP, 540f, 960f)

        view.onTouchEvent(down)
        assertNull("Tap must not fire on ACTION_DOWN", openedJournalId)

        // ACTION_UP should synchronously invoke onSingleTapUp -> controller.onSingleTap with ZERO Looper delay
        view.onTouchEvent(up)
        assertEquals("Focused shelf journal should open immediately on ACTION_UP", "j-1", openedJournalId)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        down.recycle()
        up.recycle()
    }

    @Test
    fun `movement smaller than scaledTouchSlop does not start drag and preserves tap`() {
        var openedJournalId: String? = null
        val (controller, view) = createTestHarness(onOpened = { openedJournalId = it })
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val expectedSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
        assertEquals("View must cache ViewConfiguration.scaledTouchSlop", expectedSlop, view.touchSlopPx, 1e-4f)

        val initialShelfScroll = controller.shelfScroll.value
        val jitter = (expectedSlop * 0.6f).coerceAtLeast(1f)
        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        val move = obtainSingleEvent(downTime, downTime + 16L, MotionEvent.ACTION_MOVE, 540f + jitter, 960f)
        val up = obtainSingleEvent(downTime, downTime + 40L, MotionEvent.ACTION_UP, 540f + jitter, 960f)

        view.onTouchEvent(down)
        view.onTouchEvent(move)

        // Sub-slop movement must NOT trigger controller.onDragStart / onDragMove
        assertEquals(
            "Shelf scroll must remain unchanged for movement within scaledTouchSlop",
            initialShelfScroll,
            controller.shelfScroll.value,
            1e-4f
        )

        // Releasing within scaledTouchSlop still triggers immediate single tap
        view.onTouchEvent(up)
        assertEquals("j-1", openedJournalId)

        down.recycle()
        move.recycle()
        up.recycle()
    }

    @Test
    fun `movement exceeding scaledTouchSlop starts drag and suppresses single tap on ACTION_UP`() {
        var openedJournalId: String? = null
        val (controller, view) = createTestHarness(onOpened = { openedJournalId = it })
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val initialShelfScroll = controller.shelfScroll.value
        val dragDist = view.touchSlopPx + 40f
        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        val move = obtainSingleEvent(downTime, downTime + 20L, MotionEvent.ACTION_MOVE, 540f - dragDist, 960f)
        val up = obtainSingleEvent(downTime, downTime + 40L, MotionEvent.ACTION_UP, 540f - dragDist, 960f)

        view.onTouchEvent(down)
        view.onTouchEvent(move)
        assertTrue(
            "Shelf scroll should move once radial displacement exceeds scaledTouchSlop",
            abs(controller.shelfScroll.value - initialShelfScroll) > 0.01f
        )

        view.onTouchEvent(up)
        assertNull("Dragging must suppress single tap on ACTION_UP", openedJournalId)

        down.recycle()
        move.recycle()
        up.recycle()
    }

    @Test
    fun `single tap is ignored while grid long-press reorder is active`() {
        val (controller, view) = createTestHarness()
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        // Simulate active Grid long-press reorder
        controller.onLongPress(300f, 600f)
        assertNotNull("Long press should pick up a grid card", controller.draggingPageId)

        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 300f, 600f)
        val up = obtainSingleEvent(downTime, downTime + 20L, MotionEvent.ACTION_UP, 300f, 600f)
        view.onTouchEvent(down)
        view.onTouchEvent(up)

        assertEquals(
            "Single tap must be ignored while grid card reorder is active",
            SceneMode.GRID,
            controller.mode
        )
        assertNull("zoomingPageId must remain null", controller.zoomingPageId)

        down.recycle()
        up.recycle()
    }

    @Test
    fun `ACTION_POINTER_UP rebinds activePointerId to remaining finger without position jump`() {
        val (controller, view) = createTestHarness()
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)

        val baseScroll = controller.shelfScroll.value
        val downTime = SystemClock.uptimeMillis()

        // 1. Primary finger (id=0) down at x=200, y=960
        val down = obtainMultiPointerEvent(
            downTime, downTime,
            MotionEvent.ACTION_DOWN,
            intArrayOf(0), floatArrayOf(200f), floatArrayOf(960f)
        )
        view.onTouchEvent(down)

        // 2. Secondary finger (id=1) down at x=850, y=960 (650px away from primary!)
        val pDown = obtainMultiPointerEvent(
            downTime, downTime + 10L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(200f, 850f), floatArrayOf(960f, 960f)
        )
        view.onTouchEvent(pDown)

        // 3. Primary finger (id=0, index=0) lifts -> activePointerId must rebind to finger id=1 at x=850
        val pUp = obtainMultiPointerEvent(
            downTime, downTime + 20L,
            MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(200f, 850f), floatArrayOf(960f, 960f)
        )
        view.onTouchEvent(pUp)

        // 4. Remaining finger (id=1) moves slightly by 3px (within touchSlop) -> ZERO jump!
        val moveSmall = obtainMultiPointerEvent(
            downTime, downTime + 30L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(1), floatArrayOf(853f), floatArrayOf(960f)
        )
        view.onTouchEvent(moveSmall)
        assertEquals(
            "Remaining finger moving slightly after primary pointer up must not jump shelfScroll",
            baseScroll,
            controller.shelfScroll.value,
            1e-4f
        )

        // 5. Remaining finger (id=1) moves past touchSlop -> drags smoothly from new anchor (850f), NOT old anchor (200f)
        val dragStep = view.touchSlopPx + 12f
        val moveDrag = obtainMultiPointerEvent(
            downTime, downTime + 45L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(1), floatArrayOf(850f - dragStep), floatArrayOf(960f)
        )
        view.onTouchEvent(moveDrag)
        val scrollDelta = abs(controller.shelfScroll.value - baseScroll)
        assertTrue(
            "Smooth drag after pointer rebind should move slightly from new anchor (actual delta=$scrollDelta)",
            scrollDelta in 0.005f..0.25f
        )

        val up = obtainMultiPointerEvent(
            downTime, downTime + 60L,
            MotionEvent.ACTION_UP,
            intArrayOf(1), floatArrayOf(850f - dragStep), floatArrayOf(960f)
        )
        view.onTouchEvent(up)

        down.recycle()
        pDown.recycle()
        pUp.recycle()
        moveSmall.recycle()
        moveDrag.recycle()
        up.recycle()
    }

    @Test
    fun `touching down during active fan multi-page flip brakes immediately without opening canvas`() {
        var alignedPageId: String? = null
        val (controller, view) = createTestHarness(onCanvasAligned = { _, pageId -> alignedPageId = pageId })
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        // Launch a multi-page fling across the 8-page journal
        controller.onDragStart(820f, 960f)
        controller.onDragMove(680f, 960f, -140f, 0f)
        controller.stepPhysics(1f / 60f)
        controller.onDragEnd(velXPxPerSec = -5000f, velYPxPerSec = 0f)
        repeat(10) { controller.stepPhysics(1f / 60f) }

        val posAtTouchDown = controller.fanPageSpring.value
        assertTrue("Flip should be mid-flight before touch-down brake", posAtTouchDown > 0.3f)

        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        val up = obtainSingleEvent(downTime, downTime + 35L, MotionEvent.ACTION_UP, 540f, 960f)

        view.onTouchEvent(down)
        assertEquals("ACTION_DOWN must immediately zero flip velocity", 0f, controller.fanPageSpring.velocity, 1e-4f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        assertEquals("Must not coast while finger is held down", posAtTouchDown, controller.fanPageSpring.value, 1e-4f)

        // Lifting finger without dragging settles to nearest page and must NOT open Canvas
        view.onTouchEvent(up)
        settlePhysics(controller)
        assertEquals("Braking tap must stay in FAN_SPREAD", SceneMode.FAN_SPREAD, controller.mode)
        assertNull("Braking tap must not open Canvas", alignedPageId)
        assertEquals(
            "Must settle to nearest integer page after braking tap",
            kotlin.math.round(posAtTouchDown).coerceIn(0f, 7f),
            controller.fanPageSpring.value,
            1e-3f
        )

        down.recycle()
        up.recycle()
    }

    @Test
    fun `shelf long press routes move and release through unified reorder state and commits order`() {
        var reorderedResult: Pair<String, Int>? = null
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onShelfJournalReordered = { id, idx -> reorderedResult = id to idx }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0"
        )
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val view = Paper3DTextureView(
            context = context,
            controller = controller,
            parsePageContent = { PageContent() }
        )

        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        view.onTouchEvent(down)

        // Simulate long-press trigger on focused shelf journal j-1
        controller.onLongPress(540f, 960f)
        assertEquals("j-1", controller.draggingJournalId)
        assertTrue(controller.isDraggingReorderItem)

        val move = obtainSingleEvent(downTime, downTime + 40L, MotionEvent.ACTION_MOVE, 980f, 960f)
        val up = obtainSingleEvent(downTime, downTime + 80L, MotionEvent.ACTION_UP, 980f, 960f)
        view.onTouchEvent(move)
        assertEquals("Shelf drag should move j-1 to slot 2", "j-1", controller.journals[2].id)

        view.onTouchEvent(up)
        assertNull("draggingJournalId must clear on ACTION_UP", controller.draggingJournalId)
        assertEquals("j-1" to 2, reorderedResult)

        down.recycle()
        move.recycle()
        up.recycle()
    }

    @Test
    fun `shelf reorder drag safely lands and rolls back without committing on ACTION_CANCEL`() {
        var reorderedResult: Pair<String, Int>? = null
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onShelfJournalReordered = { id, idx -> reorderedResult = id to idx }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0"
        )
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val view = Paper3DTextureView(
            context = context,
            controller = controller,
            parsePageContent = { PageContent() }
        )

        val downTime = SystemClock.uptimeMillis()
        val down = obtainSingleEvent(downTime, downTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        view.onTouchEvent(down)
        controller.onLongPress(540f, 960f)
        assertEquals("j-1", controller.draggingJournalId)

        val move = obtainSingleEvent(downTime, downTime + 30L, MotionEvent.ACTION_MOVE, 120f, 960f)
        val cancel = obtainSingleEvent(downTime, downTime + 50L, MotionEvent.ACTION_CANCEL, 120f, 960f)
        view.onTouchEvent(move)
        view.onTouchEvent(cancel)

        assertNull("ACTION_CANCEL must clear draggingJournalId", controller.draggingJournalId)
        assertEquals(0f, controller.dragLiftSpring.target, 1e-4f)
        assertNull("ACTION_CANCEL must roll back without committing reordered journal position", reorderedResult)
        assertEquals(listOf("j-0", "j-1", "j-2"), controller.journals.map { it.id })
        assertEquals(1f, controller.shelfScroll.target, 1e-4f)

        down.recycle()
        move.recycle()
        cancel.recycle()
    }

    @Test
    fun `lifting one finger after pinch suppresses single-finger drag and long-press until all fingers lift`() {
        val (controller, view) = createTestHarness()
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)

        val baseScroll = controller.shelfScroll.value
        val downTime = SystemClock.uptimeMillis()

        // 1. Two fingers down and pinch slightly (below open threshold) so ScaleGestureDetector enters active pinch
        val down = obtainMultiPointerEvent(
            downTime, downTime,
            MotionEvent.ACTION_DOWN,
            intArrayOf(0), floatArrayOf(440f), floatArrayOf(960f)
        )
        val pDown = obtainMultiPointerEvent(
            downTime, downTime + 10L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(440f, 640f), floatArrayOf(960f, 960f)
        )
        val pinchMove1 = obtainMultiPointerEvent(
            downTime, downTime + 25L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(0, 1), floatArrayOf(400f, 680f), floatArrayOf(960f, 960f)
        )
        val pinchMove2 = obtainMultiPointerEvent(
            downTime, downTime + 40L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(0, 1), floatArrayOf(380f, 700f), floatArrayOf(960f, 960f)
        )
        view.onTouchEvent(down)
        view.onTouchEvent(pDown)
        view.onTouchEvent(pinchMove1)
        view.onTouchEvent(pinchMove2)

        // 2. Lift second finger -> remaining finger stays down past long-press timeout and moves past touchSlop:
        //    must NOT trigger long-press or single-finger drag!
        val pUp = obtainMultiPointerEvent(
            downTime, downTime + 55L,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(380f, 700f), floatArrayOf(960f, 960f)
        )
        view.onTouchEvent(pUp)
        ShadowLooper.idleMainLooper(
            ViewConfiguration.getLongPressTimeout().toLong() + 100L,
            TimeUnit.MILLISECONDS
        )
        assertNull(
            "Holding remaining finger after pinch must not trigger onLongPress shelf reorder",
            controller.draggingJournalId
        )

        val dragDist = view.touchSlopPx + 120f
        val strayMove = obtainMultiPointerEvent(
            downTime, downTime + 75L,
            MotionEvent.ACTION_MOVE,
            intArrayOf(0), floatArrayOf(380f - dragDist), floatArrayOf(960f)
        )
        view.onTouchEvent(strayMove)

        assertEquals(
            "Remaining finger moving after pinch must not drag shelfScroll",
            baseScroll,
            controller.shelfScroll.value,
            1e-4f
        )
        assertNull(
            "Post-pinch remaining finger must not trigger long-press shelf reorder",
            controller.draggingJournalId
        )

        // 3. Lift final finger -> clears pinchActiveInGesture so next fresh single-finger drag works
        val finalUp = obtainMultiPointerEvent(
            downTime, downTime + 90L,
            MotionEvent.ACTION_UP,
            intArrayOf(0), floatArrayOf(380f - dragDist), floatArrayOf(960f)
        )
        view.onTouchEvent(finalUp)

        val nextDownTime = downTime + 200L
        val freshDown = obtainSingleEvent(nextDownTime, nextDownTime, MotionEvent.ACTION_DOWN, 540f, 960f)
        val freshMove = obtainSingleEvent(nextDownTime, nextDownTime + 20L, MotionEvent.ACTION_MOVE, 540f - dragDist, 960f)
        val freshUp = obtainSingleEvent(nextDownTime, nextDownTime + 40L, MotionEvent.ACTION_UP, 540f - dragDist, 960f)
        view.onTouchEvent(freshDown)
        view.onTouchEvent(freshMove)
        assertTrue(
            "Fresh single-finger drag after all fingers lift must work normally",
            abs(controller.shelfScroll.value - baseScroll) > 0.01f
        )
        view.onTouchEvent(freshUp)

        down.recycle()
        pDown.recycle()
        pinchMove1.recycle()
        pinchMove2.recycle()
        pUp.recycle()
        strayMove.recycle()
        finalUp.recycle()
        freshDown.recycle()
        freshMove.recycle()
        freshUp.recycle()
    }

    @Test
    fun `resolveShelfOpeningPage binds to target or remembered page instead of first page`() {
        val pages = samplePages("j-0", 6)

        // Opening in SHELF mode with remembered page 4 selects page index 4 (not 0)
        val shelfResolved = Paper3DTextureView.resolveShelfOpeningPage(
            pages = pages,
            openingJournalId = "j-0",
            mode = SceneMode.SHELF,
            fanPage = 0f,
            rememberedPageIndex = 4
        )
        assertEquals("j-0-p-4", shelfResolved?.id)

        // Opening in FAN_SPREAD mode rounds fractional fanPage (3.6f -> index 4)
        val fanResolved = Paper3DTextureView.resolveShelfOpeningPage(
            pages = pages,
            openingJournalId = "j-0",
            mode = SceneMode.FAN_SPREAD,
            fanPage = 3.6f,
            rememberedPageIndex = 1
        )
        assertEquals("j-0-p-4", fanResolved?.id)

        // Out-of-bounds remembered index clamps cleanly to lastIndex
        val clamped = Paper3DTextureView.resolveShelfOpeningPage(
            pages = pages,
            openingJournalId = "j-0",
            mode = SceneMode.SHELF,
            fanPage = 0f,
            rememberedPageIndex = 99
        )
        assertEquals("j-0-p-5", clamped?.id)

        // Mismatched journal pages return null so another journal's page is never flashed
        val mismatched = Paper3DTextureView.resolveShelfOpeningPage(
            pages = pages,
            openingJournalId = "j-1",
            mode = SceneMode.SHELF,
            fanPage = 0f,
            rememberedPageIndex = 2
        )
        assertNull(mismatched)
    }
}
