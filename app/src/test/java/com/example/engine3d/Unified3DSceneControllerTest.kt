package com.example.engine3d

import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Unified3DSceneControllerTest {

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
        onCanvasAligned: (String, String) -> Unit = { _, _ -> },
        onHaptic: () -> Unit = {}
    ): Unified3DSceneController {
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = onOpened,
            onReturnedToShelf = onReturned,
            onCanvasAligned = onCanvasAligned,
            onHapticTick = onHaptic,
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        val journals = sampleJournals(3)
        val pages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = journals,
            newPages = pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 1)
        )
        settlePhysics(controller, 60)
        return controller
    }

    @Test
    fun `focused shelf book stands poised upright and elevated above neighbors`() {
        val controller = createController()
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val leftSlot = controller.computeShelfSlot(0)
        val centerSlot = controller.computeShelfSlot(1)
        val rightSlot = controller.computeShelfSlot(2)

        assertTrue("Center book should be fully focused", centerSlot.focusAmount > 0.99f)
        assertEquals("Focused book should stand upright (0 pitch)", 0f, centerSlot.pitchXDeg, 0.05f)
        assertEquals("Focused book should face straight ahead (0 yaw)", 0f, centerSlot.yawYDeg, 0.05f)
        assertTrue("Focused book scale should exceed neighbors", centerSlot.scale > leftSlot.scale + 0.15f)
        assertTrue("Focused book should lift forward in Z", centerSlot.z > rightSlot.z + 0.30f)
        assertTrue("Left neighbor should angle gently inward", leftSlot.yawYDeg > 0f)
        assertTrue("Right neighbor should angle gently inward", rightSlot.yawYDeg < 0f)
    }

    @Test
    fun `openJournal toggleGridAndFanMode and backToShelf transition cleanly`() {
        var openedId: String? = null
        var returnedCount = 0
        val controller = createController(
            onOpened = { openedId = it },
            onReturned = { returnedCount++ }
        )

        assertEquals(SceneMode.SHELF, controller.mode)

        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals("j-0", openedId)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.bookOpenSpring.value, 0.01f)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 0.01f)

        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        controller.backToShelf()
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 0.01f)
        assertEquals(1, returnedCount)
    }

    @Test
    fun `concertina wing taps flip pages and center tap enters canvas`() {
        var alignedPageId: String? = null
        var haptics = 0
        val controller = createController(
            onCanvasAligned = { _, pageId -> alignedPageId = pageId },
            onHaptic = { haptics++ }
        )

        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.fanPageSpring.target, 0.01f)

        // Tap far right fanned wing -> flips to page 1 without entering Canvas
        controller.onSingleTap(screenX = 1080f * 0.90f, screenY = 1920f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(1f, controller.fanPageSpring.target, 0.01f)
        assertTrue("Wing tap should emit haptic tick", haptics > 0)

        // Tap far left fanned wing -> flips back to page 0
        controller.onSingleTap(screenX = 1080f * 0.10f, screenY = 1920f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.fanPageSpring.target, 0.01f)

        // Tap center spread -> zooms into Canvas and aligns to page 0
        controller.onSingleTap(screenX = 1080f * 0.50f, screenY = 1920f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals("j-0-p-0", alignedPageId)
    }

    @Test
    fun `accordionFlipCurve is monotonic and bounded between 0 and 1`() {
        assertEquals(0f, Math3D.accordionFlipCurve(0f), 1e-4f)
        assertEquals(1f, Math3D.accordionFlipCurve(1f), 1e-4f)
        var prev = -1f
        for (i in 0..50) {
            val t = i / 50f
            val v = Math3D.accordionFlipCurve(t)
            assertTrue("Value at t=$t should be in [0,1]", v in 0f..1f)
            assertTrue("Curve should be monotonically non-decreasing at t=$t", v >= prev - 1e-5f)
            prev = v
        }
        assertFalse("Midpoint should have non-trivial easing", abs(Math3D.accordionFlipCurve(0.5f) - 0.5f) < 0.01f)
    }

    @Test
    fun `scrollToFanPage clamps out of bounds indices`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        controller.scrollToFanPage(99)
        assertEquals(3f, controller.fanPageSpring.target, 0.001f)

        controller.scrollToFanPage(-5)
        assertEquals(0f, controller.fanPageSpring.target, 0.001f)
    }

    @Test
    fun `pinch out on shelf opens journal and pinch in on fan collapses to grid`() {
        val controller = createController()
        assertEquals(SceneMode.SHELF, controller.mode)

        // Pinch out on Shelf -> opens focused journal into Grid
        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(1.12f) }
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        // Switch to Concertina and pinch in -> collapses back to Grid
        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(0.88f) }
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
    }

    @Test
    fun `grid max scroll provides generous bottom clearance above floating dock`() {
        val controller = createController()
        val journals = sampleJournals(3)
        val manyPages = samplePages("j-0", 14)
        controller.updateData(
            newJournals = journals,
            newPages = manyPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.setSafeAreaRatios(topRatio = 0.16f, bottomRatio = 0.15f)
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        val maxScroll = controller.computeMaxGridScroll()
        assertTrue("14-page portrait grid must be scrollable", maxScroll > 0f)

        controller.gridScrollSpring.snapTo(maxScroll)
        val lastCard = controller.computeGridCardSlot(manyPages.lastIndex)
        val (_, visH) = controller.visibleWorldSizeAtZ0()
        val dockTopY = visH * (-0.5f + controller.safeBottomRatio)
        val lastCardBottomY = lastCard.cy - lastCard.h * 0.5f

        assertTrue(
            "Bottom edge of final grid row ($lastCardBottomY) should clear floating dock ($dockTopY)",
            lastCardBottomY > dockTopY
        )
    }

    @Test
    fun `concertina flipbook centers silhouette across first middle and last spreads`() {
        val controller = createController()
        val journals = sampleJournals(3)
        val pages14 = samplePages("j-0", 14)
        controller.updateData(
            newJournals = journals,
            newPages = pages14,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        val firstCenterX = controller.computeFanSpreadCenterX(0f)
        val midCenterX = controller.computeFanSpreadCenterX(6.5f)
        val lastCenterX = controller.computeFanSpreadCenterX(13f)

        assertTrue("First spread (right wings only) should shift slightly left to center silhouette", firstCenterX < -0.05f)
        assertEquals("Symmetric middle spread should center at 0", 0f, midCenterX, 0.005f)
        assertTrue("Last spread (left wings only) should shift slightly right to center silhouette", lastCenterX > 0.05f)
        assertEquals("First and last spread shifts should be symmetric", -firstCenterX, lastCenterX, 0.005f)

        // Monotonic non-decreasing shift as fanPos progresses from 0 to lastIndex
        var prevX = firstCenterX
        for (p in 1..13) {
            val curX = controller.computeFanSpreadCenterX(p.toFloat())
            assertTrue("Center X should increase monotonically at page $p", curX >= prevX - 1e-4f)
            prevX = curX
        }
    }
}
