package com.example.engine3d

import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageFocusSyncAndPendingFocusTest {

    private fun sampleJournal(id: String, order: Int): JournalEntity =
        JournalEntity(
            id = id,
            title = "手帐 $id",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = order,
            createdAt = 1000L,
            updatedAt = 1000L
        )

    private fun samplePages(journalId: String, count: Int): List<PageEntity> =
        (0 until count).map { idx ->
            PageEntity(
                id = "$journalId-p-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 1000L + idx
            )
        }

    private fun createController(
        onHudChanged: (SceneHudSnapshot) -> Unit = {},
        onLastPageChanged: (String, Int) -> Unit = { _, _ -> },
        onRequestFrame: () -> Unit = {}
    ): Unified3DSceneController {
        return Unified3DSceneController(
            onHudSnapshotChanged = onHudChanged,
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onJournalLastPageChanged = onLastPageChanged,
            onHapticTick = {},
            onRequestFrame = onRequestFrame
        ).apply {
            setViewport(1080, 2400)
        }
    }

    @Test
    fun perJournalRememberedPage_restoresAndClampsOutOfBounds() {
        var latestHud = SceneHudSnapshot()
        val persisted = mutableListOf<Pair<String, Int>>()
        val controller = createController(
            onHudChanged = { latestHud = it },
            onLastPageChanged = { jId, idx -> persisted += (jId to idx) }
        )
        val jA = sampleJournal("j-a", 0)
        val jB = sampleJournal("j-b", 1)
        val pagesA = samplePages("j-a", 8)
        val pagesB = samplePages("j-b", 5)

        controller.updateData(listOf(jA, jB), pagesA, currentJournalId = jA.id)
        controller.openJournal(jA.id, preferGrid = false)
        controller.scrollToFanPage(5)
        assertEquals(5, controller.getRememberedPageIndex(jA.id))
        assertTrue(persisted.contains(jA.id to 5))

        // Switch to journal B and move to page 2
        controller.updateData(listOf(jA, jB), pagesB, currentJournalId = jB.id)
        controller.openJournal(jB.id, preferGrid = false)
        controller.scrollToFanPage(2)
        assertEquals(2, controller.getRememberedPageIndex(jB.id))

        // Reopen journal A before its pages arrive -> deferred restore once updateData delivers pagesA
        controller.openJournal(jA.id, preferGrid = false)
        controller.updateData(listOf(jA, jB), pagesA, currentJournalId = jA.id)
        assertEquals("Journal A must restore its remembered page index 5", 5, latestHud.currentPageIndex)

        // If journal A shrinks to 3 pages, restoring must clamp safely to lastIndex (2)
        val shrunkPagesA = samplePages("j-a", 3)
        controller.openJournal(jA.id, preferGrid = false)
        controller.updateData(listOf(jA, jB), shrunkPagesA, currentJournalId = jA.id)
        assertEquals("Out-of-bounds remembered page must clamp to lastIndex", 2, latestHud.currentPageIndex)
    }

    @Test
    fun bidirectionalFanGridFocusSync_toggleAndPinchEndPreservePagePosition() {
        var latestHud = SceneHudSnapshot()
        val controller = createController(onHudChanged = { latestHud = it })
        val journal = sampleJournal("j-sync", 0)
        val pages = samplePages("j-sync", 14)

        controller.updateData(listOf(journal), pages, currentJournalId = journal.id)
        controller.openJournal(journal.id, preferGrid = false)
        repeat(60) { controller.stepPhysics(1f / 60f) }

        // Move Fan to page 10
        controller.scrollToFanPage(10)
        repeat(60) { controller.stepPhysics(1f / 60f) }
        assertEquals(10, latestHud.currentPageIndex)

        // Toggle Fan -> Grid: grid scroll target must advance past 0 to center page 10
        controller.toggleGridAndFanMode()
        assertEquals(SceneMode.GRID, controller.mode)
        assertTrue(
            "Switching Fan -> Grid from page 10 must scroll grid down to show page 10",
            controller.gridScrollSpring.target > 0.5f
        )

        // Snap grid to top (portrait 2-col grid shows pages 0..7 centered around index 4) and toggle back to Fan
        controller.gridScrollSpring.snapTo(0f)
        controller.toggleGridAndFanMode()
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertTrue(
            "Switching Grid -> Fan from top of grid must sync fan target into visible top viewport (got ${controller.fanPageSpring.target})",
            controller.fanPageSpring.target <= 5.5f
        )

        // Verify onPinchEnd Fan -> Grid also aligns gridScrollSpring.target
        controller.scrollToFanPage(11)
        repeat(60) { controller.stepPhysics(1f / 60f) }
        controller.onPinchBegin(540f, 1200f)
        controller.onPinchScale(0.60f)
        controller.onPinchEnd()
        assertEquals(SceneMode.GRID, controller.mode)
        assertTrue(
            "Pinch-in Fan -> Grid from page 11 must align grid scroll to page 11",
            controller.gridScrollSpring.target > 0.5f
        )
    }

    @Test
    fun pendingFocusPageId_eliminatesAsyncRaceInBothFanDuplicateAndGridAdd() {
        var latestHud = SceneHudSnapshot()
        val controller = createController(onHudChanged = { latestHud = it })
        val journal = sampleJournal("j-race", 0)
        val initialPages = samplePages("j-race", 3)

        controller.updateData(listOf(journal), initialPages, currentJournalId = journal.id)
        controller.openJournal(journal.id, preferGrid = false)
        repeat(60) { controller.stepPhysics(1f / 60f) }

        // Move to last page (index 2) and simulate async duplicatePage before Room emits 4th page
        controller.scrollToFanPage(2)
        repeat(60) { controller.stepPhysics(1f / 60f) }
        controller.requestFocusPageWhenAvailable("j-race-p-dup")

        val withDup = initialPages + PageEntity(
            id = "j-race-p-dup",
            journalId = journal.id,
            pageIndex = 3,
            title = "复制页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 2000L
        )
        controller.updateData(listOf(journal), withDup, currentJournalId = journal.id)
        repeat(80) { controller.stepPhysics(1f / 60f) }
        assertEquals(
            "Fan mode must automatically flip to newly duplicated last page once Room updates",
            3,
            latestHud.currentPageIndex
        )

        // Now switch to GRID mode with many pages and add a new page at the end
        val manyPages = samplePages("j-race", 12)
        controller.updateData(listOf(journal), manyPages, currentJournalId = journal.id)
        controller.openJournal(journal.id, preferGrid = true)
        controller.gridScrollSpring.snapTo(0f)

        controller.requestFocusPageWhenAvailable("j-race-p-new-end")
        val withNewEnd = manyPages + PageEntity(
            id = "j-race-p-new-end",
            journalId = journal.id,
            pageIndex = 12,
            title = "新尾页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 2100L
        )
        controller.updateData(listOf(journal), withNewEnd, currentJournalId = journal.id)
        assertEquals(
            "Grid mode must focus newly created page index 12",
            12,
            latestHud.currentPageIndex
        )
        assertTrue(
            "Grid mode must scroll down to newly created page at index 12",
            controller.gridScrollSpring.target > 0.5f
        )
    }

    @Test
    fun syncToCanvasSession_alignsJournalAndPageWithoutRequestingEglFrame() {
        var latestHud = SceneHudSnapshot()
        var frameRequests = 0
        val controller = createController(
            onHudChanged = { latestHud = it },
            onRequestFrame = { frameRequests++ }
        )
        val j0 = sampleJournal("j-0", 0)
        val j1 = sampleJournal("j-1", 1)
        val pagesJ1 = samplePages("j-1", 4)

        controller.updateData(
            newJournals = listOf(j0, j1),
            newPages = pagesJ1,
            currentJournalId = j1.id,
            requestFrame = false
        )
        controller.syncToCanvasSession(j1.id, pagesJ1[2].id)

        assertEquals("Cold-start Canvas sync must not wake EGL frame loop", 0, frameRequests)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals(j1.id, controller.activeJournalId)
        assertEquals(2, latestHud.currentPageIndex)
        assertTrue(abs(controller.shelfScroll.value - 1f) < 0.01f)
    }
}
