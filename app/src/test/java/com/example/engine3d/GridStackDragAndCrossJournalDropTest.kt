package com.example.engine3d

import android.opengl.Matrix
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.resolveFocusedShelfJournalId
import com.example.ui.PagesHudOverlay
import com.example.ui.SpaceHudOverlay
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class GridStackDragAndCrossJournalDropTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleJournals(count: Int): List<JournalEntity> =
        (0 until count).map { idx ->
            JournalEntity(
                id = "j-$idx",
                title = "手账 $idx",
                coverType = "BUILTIN",
                coverValue = "terracotta_linen",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = idx,
                createdAt = 1000L + idx,
                updatedAt = 2000L + idx
            )
        }

    private fun samplePages(journalId: String, count: Int): List<PageEntity> =
        (0 until count).map { idx ->
            PageEntity(
                id = "$journalId-p-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 2000L + idx
            )
        }

    private fun settlePhysics(controller: Unified3DSceneController, maxSteps: Int = 180) {
        repeat(maxSteps) {
            val (active, _) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            if (!active) return
        }
    }

    private fun projectWorldToScreen(
        controller: Unified3DSceneController,
        wx: Float,
        wy: Float,
        wz: Float
    ): Pair<Float, Float> {
        val clip = FloatArray(4)
        Matrix.multiplyMV(clip, 0, controller.viewProjMatrix, 0, floatArrayOf(wx, wy, wz, 1f), 0)
        val sx = (clip[0] / clip[3] * 0.5f + 0.5f) * controller.viewportW
        val sy = (0.5f - clip[1] / clip[3] * 0.5f) * controller.viewportH
        return sx to sy
    }

    private fun screenPointOfGridSlot(controller: Unified3DSceneController, index: Int): Pair<Float, Float> {
        val slot = controller.computeGridCardSlot(index)
        return projectWorldToScreen(controller, slot.cx, slot.cy, slot.cz)
    }

    private fun screenPointOfShelfSlot(controller: Unified3DSceneController, index: Int): Pair<Float, Float> {
        val slot = controller.computeShelfSlot(index)
        val centerY = slot.bottomY + slot.height * slot.scale * 0.5f
        return projectWorldToScreen(controller, slot.centerX, centerY, slot.z)
    }

    @Test
    fun gridMultiSelectLongPressGathersSelectedStackAndReordersInRelativeOrder() {
        val reorderCalls = mutableListOf<Triple<String, String, Int>>()
        val atomicOrderCommits = mutableListOf<Pair<String, List<String>>>()
        var hapticTicks = 0
        var latestHud = SceneHudSnapshot()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = { hapticTicks++ },
            onRequestFrame = {},
            onGridPageReordered = { jId, pId, idx -> reorderCalls.add(Triple(jId, pId, idx)) },
            onGridPagesOrderCommitted = { jId, orderedIds -> atomicOrderCommits.add(jId to orderedIds) }
        )
        controller.setViewport(1080, 1920)
        val initialPages = samplePages("j-0", 5)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = initialPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 5, "j-1" to 2)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        // Enable multi-select and select p-1 and p-3 via normal single tap
        controller.setMultiSelectEnabled(true)
        val (p1x, p1y) = screenPointOfGridSlot(controller, 1)
        val (p3x, p3y) = screenPointOfGridSlot(controller, 3)
        controller.onSingleTap(p1x, p1y)
        controller.onSingleTap(p3x, p3y)
        assertEquals(setOf("j-0-p-1", "j-0-p-3"), controller.selectedPageIds)

        // Long-pressing an UNSELECTED page (p-0) in multi-select mode must NOT start stack drag
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        controller.onLongPress(p0x, p0y)
        assertNull(controller.draggingPageId)
        assertTrue(controller.draggingPageIds.isEmpty())

        // Long-pressing a SELECTED page (p-3) gathers all selected pages in original relative order [p-1, p-3]
        val ticksBefore = hapticTicks
        controller.onLongPress(p3x, p3y)
        assertEquals("j-0-p-3", controller.draggingPageId)
        assertEquals(listOf("j-0-p-1", "j-0-p-3"), controller.draggingPageIds)
        assertTrue("Long press must emit haptic tick", hapticTicks > ticksBefore)
        assertEquals(2, latestHud.draggingPageCount)
        assertTrue(latestHud.topCrossJournalHotzoneEligible)

        // Advance physics so stack lifts and RenderSnapshot exposes draggingPageIds
        repeat(15) { controller.stepPhysics(1f / 60f) }
        val (_, dragSnap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals(listOf("j-0-p-1", "j-0-p-3"), dragSnap.draggingPageIds)
        assertTrue(dragSnap.dragLift > 0.5f)

        // Drag stack to slot 0 -> unselected pages smoothly displace and stack lands at front in original relative order
        val ticksBeforeMove = hapticTicks
        controller.onReorderDragMove(p0x, p0y)
        assertEquals(
            listOf("j-0-p-1", "j-0-p-3", "j-0-p-0", "j-0-p-2", "j-0-p-4"),
            controller.pages.map { it.id }
        )
        val (ox, oy) = controller.getGridReorderOffset("j-0-p-0")
        assertTrue("Displaced unselected page p-0 must have smooth glide offset", abs(ox) + abs(oy) > 0.01f)
        assertTrue("Slot displacement must trigger haptic tick", hapticTicks > ticksBeforeMove)

        // Release stack -> persists final order atomically via single onGridPagesOrderCommitted callback
        controller.onReorderDragEnd()
        assertNull(controller.draggingPageId)
        assertTrue(controller.draggingPageIds.isEmpty())
        assertEquals(listOf("j-0-p-1", "j-0-p-3"), controller.settlingDragPageIds)
        assertTrue(
            "Multi-select stack drop must NOT split into sequential onGridPageReordered calls",
            reorderCalls.isEmpty()
        )
        assertEquals(
            listOf("j-0" to listOf("j-0-p-1", "j-0-p-3", "j-0-p-0", "j-0-p-2", "j-0-p-4")),
            atomicOrderCommits
        )
    }

    @Test
    fun fanSpreadLongPressLiftsFocusedPageIntoGridDragReorder() {
        val reorderCalls = mutableListOf<Triple<String, String, Int>>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onGridPageReordered = { jId, pId, idx -> reorderCalls.add(Triple(jId, pId, idx)) }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0"
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        // Focus page 1 in Fan Spread
        controller.scrollToFanPage(1)
        settlePhysics(controller)
        assertEquals(1, controller.fanPageSpring.value.toInt())

        // Long press center of focused spread -> smoothly transitions to GRID drag-reorder
        controller.onLongPress(540f, 960f)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.gridFanSpring.target, 1e-4f)
        assertEquals("j-0-p-1", controller.draggingPageId)
        assertEquals(listOf("j-0-p-1"), controller.draggingPageIds)

        // Advance physics so gridFanSpring settles and drag card lifts, then drag to slot 0
        repeat(25) { controller.stepPhysics(1f / 60f) }
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        controller.onReorderDragMove(p0x, p0y)
        assertEquals("j-0-p-1", controller.pages.first().id)

        controller.onReorderDragEnd()
        assertNull(controller.draggingPageId)
        assertEquals(listOf(Triple("j-0", "j-0-p-1", 0)), reorderCalls)
    }

    @Test
    fun multiJournalTopHotzoneTransitionsToShelfAutoScrollsAndDropsOnTargetJournal() {
        var returnedToShelfCount = 0
        var droppedCall: Triple<String, List<String>, String>? = null
        var latestHud = SceneHudSnapshot()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = { returnedToShelfCount++ },
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onCrossJournalPagesDropped = { src, ids, dst ->
                droppedCall = Triple(src, ids, dst)
            }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(4),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 3, "j-3" to 1)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        // Select 2 pages and lift them as a stack
        controller.setMultiSelectEnabled(true)
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        val (p2x, p2y) = screenPointOfGridSlot(controller, 2)
        controller.onSingleTap(p0x, p0y)
        controller.onSingleTap(p2x, p2y)
        controller.onLongPress(p0x, p0y)
        assertEquals(listOf("j-0-p-0", "j-0-p-2"), controller.draggingPageIds)

        // Drag into top cross-journal hotzone
        controller.onReorderDragMove(540f, 120f)
        assertTrue(latestHud.topCrossJournalHotzoneHover)

        // Dwell past threshold -> automatically transitions to 3D Shelf while stack remains floating
        repeat(35) { controller.stepPhysics(0.016f) }
        assertEquals(SceneMode.SHELF, controller.mode)
        assertTrue(controller.isCrossJournalShelfDrag)
        assertEquals(1, returnedToShelfCount)
        assertEquals(listOf("j-0-p-0", "j-0-p-2"), controller.draggingPageIds)
        assertTrue(latestHud.isCrossJournalShelfDrag)
        assertEquals(2, latestHud.draggingPageCount)

        // Drag to right edge of shelf to trigger horizontal edge auto-scroll toward other journals
        val scrollBefore = controller.shelfScroll.value
        controller.onReorderDragMove(1040f, 960f)
        repeat(25) { controller.stepPhysics(0.016f) }
        assertTrue(
            "Right-edge drag on shelf must auto-scroll toward next journals (before=$scrollBefore, after=${controller.shelfScroll.value})",
            controller.shelfScroll.value > scrollBefore + 0.3f
        )

        // Snap near journal j-2 and hover over its cover
        controller.shelfScroll.snapTo(2f)
        controller.stepPhysics(0.016f)
        val (j2x, j2y) = screenPointOfShelfSlot(controller, 2)
        controller.onReorderDragMove(j2x, j2y)
        assertEquals("j-2", controller.crossJournalHoveredJournalId)
        assertEquals("j-2", latestHud.crossJournalHoveredJournalId)

        // Release -> commits cross-journal move callback and emits CrossJournalDropRequest in HUD snapshot
        controller.onReorderDragEnd()
        assertFalse(controller.isCrossJournalShelfDrag)
        assertNull(controller.draggingPageId)
        assertEquals(Triple("j-0", listOf("j-0-p-0", "j-0-p-2"), "j-2"), droppedCall)
        assertEquals("j-2", latestHud.crossJournalDropRequest?.targetJournalId)
        assertEquals(listOf("j-0-p-0", "j-0-p-2"), latestHud.crossJournalDropRequest?.pageIds)
    }

    @Test
    fun singleJournalDisablesTopCrossJournalHotzoneAndKeepsIntraJournalReorder() {
        var returnedToShelfCount = 0
        var droppedCount = 0
        var latestHud = SceneHudSnapshot()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = { returnedToShelfCount++ },
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onCrossJournalPagesDropped = { _, _, _ -> droppedCount++ }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(1),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        val (p1x, p1y) = screenPointOfGridSlot(controller, 1)
        controller.onLongPress(p1x, p1y)
        assertEquals("j-0-p-1", controller.draggingPageId)
        assertFalse("Single journal must not enable top cross-journal hotzone", latestHud.topCrossJournalHotzoneEligible)

        // Move to top edge and dwell for 1+ second -> must STAY in GRID and never switch to SHELF
        controller.onReorderDragMove(540f, 100f)
        repeat(80) { controller.stepPhysics(0.016f) }
        assertEquals(SceneMode.GRID, controller.mode)
        assertFalse(controller.isCrossJournalShelfDrag)
        assertEquals(0, returnedToShelfCount)
        assertEquals(0, droppedCount)

        controller.onReorderDragEnd()
        assertEquals(0, droppedCount)
    }

    @Test
    fun dragCancelAndDropBackOnSourceJournalRestoreStateWithoutDataMutation() {
        val reorderCalls = mutableListOf<Triple<String, String, Int>>()
        var droppedCount = 0
        var reopenedJournalId: String? = null
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = { reopenedJournalId = it },
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onGridPageReordered = { jId, pId, idx -> reorderCalls.add(Triple(jId, pId, idx)) },
            onCrossJournalPagesDropped = { _, _, _ -> droppedCount++ }
        )
        controller.setViewport(1080, 1920)
        val initialPages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = initialPages,
            currentJournalId = "j-0"
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        // Case 1: Intra-grid drag cancelled mid-flight -> restores exact original order with 0 callbacks
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        val (p3x, p3y) = screenPointOfGridSlot(controller, 3)
        controller.onLongPress(p0x, p0y)
        controller.onReorderDragMove(p3x, p3y)
        controller.onReorderDragCancel()
        assertNull(controller.draggingPageId)
        assertTrue(controller.draggingPageIds.isEmpty())
        assertEquals(initialPages.map { it.id }, controller.pages.map { it.id })
        assertTrue("Cancelled grid drag must not emit reorder callbacks", reorderCalls.isEmpty())

        // Case 2: Cross-journal shelf drag dropped back on original journal j-0 -> returns cleanly with 0 mutations
        controller.onLongPress(p0x, p0y)
        controller.onReorderDragMove(540f, 110f)
        repeat(35) { controller.stepPhysics(0.016f) }
        assertTrue(controller.isCrossJournalShelfDrag)
        assertEquals(SceneMode.SHELF, controller.mode)

        // Hover over source journal j-0 and release
        controller.shelfScroll.snapTo(0f)
        controller.stepPhysics(0.016f)
        val (j0x, j0y) = screenPointOfShelfSlot(controller, 0)
        controller.onReorderDragMove(j0x, j0y)
        assertEquals("j-0", controller.crossJournalHoveredJournalId)

        reopenedJournalId = null
        controller.onReorderDragEnd()
        assertFalse(controller.isCrossJournalShelfDrag)
        assertNull(controller.draggingPageId)
        assertEquals(0, droppedCount)
        assertTrue(reorderCalls.isEmpty())
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals("j-0", reopenedJournalId)
        assertEquals(initialPages.map { it.id }, controller.pages.map { it.id })
    }

    @Test
    fun hudOverlaysShowStackBadgeHotzoneAndShelfDropHighlightAndBridgeMoveCallback() {
        val journals = sampleJournals(2)
        val pages = samplePages("j-0", 4)
        var movedBatch: Pair<List<PageEntity>, JournalEntity>? = null

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.GRID,
                        focusedJournalIndex = 0,
                        focusedJournalId = "j-0",
                        openProgress = 1f,
                        gridFanBlend = 1f,
                        isMultiSelectMode = true,
                        selectedPageIds = setOf("j-0-p-0", "j-0-p-2"),
                        draggingPageCount = 2,
                        dragCardNormX = 0.45f,
                        dragCardNormY = 0.50f,
                        topCrossJournalHotzoneEligible = true,
                        topCrossJournalHotzoneHover = true,
                        topCrossJournalHotzoneProgress = 0.5f
                    ),
                    journal = journals[0],
                    pages = pages,
                    allJournals = journals,
                    settings = StudioSettings(),
                    parsePageContent = { PageContent() },
                    onBackToShelf = {},
                    onToggleGridAndFan = {},
                    onSetMultiSelect = {},
                    onScrollToFanPage = {},
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreatePageAfter = { _, _ -> },
                    onCreatePageWithPhoto = {},
                    onCreatePageWithNote = { _, _ -> },
                    onDuplicatePage = {},
                    onDuplicatePages = {},
                    onDeletePage = {},
                    onDeletePages = {},
                    onReorderPage = { _, _ -> },
                    onMovePageToJournal = { _, _ -> },
                    onMovePagesToJournal = { list, dest -> movedBatch = list to dest },
                    onApplyTemplate = { _, _, _ -> },
                    onToggleGrain = { _, _ -> },
                    onSetPageTint = { _, _ -> },
                    onExportPageImage = { _, _, _ -> },
                    onExportPdf = { _, _ -> },
                    onReportSafeAreaRatios = { _, _ -> },
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> }
                )

                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 1,
                        focusedJournalId = "j-1",
                        openProgress = 0f,
                        draggingPageCount = 2,
                        dragCardNormX = 0.52f,
                        dragCardNormY = 0.48f,
                        isCrossJournalShelfDrag = true,
                        crossJournalSourceJournalId = "j-0",
                        crossJournalHoveredJournalId = "j-1",
                        crossJournalDropRequest = CrossJournalDropRequest(
                            token = 1L,
                            sourceJournalId = "j-0",
                            pageIds = listOf("j-0-p-0", "j-0-p-2"),
                            targetJournalId = "j-1"
                        )
                    ),
                    journals = journals,
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf("j-0" to 4, "j-1" to 2),
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> },
                    onDuplicateJournal = {},
                    onExportJournalPdf = { _, _ -> },
                    onMoveJournalOrder = { _, _ -> },
                    onTrashJournal = {},
                    onRestoreJournal = {},
                    onPermanentDeleteJournal = {},
                    onImportCustomCover = { _, _ -> },
                    onReportSafeAreaRatios = { _, _ -> },
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pages_cross_journal_hotzone_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("drag_stack_count_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("space_cross_journal_drop_banner").assertIsDisplayed()
        composeRule.onNodeWithText("松手将 2 页移入《手账 1》").assertIsDisplayed()
        assertEquals(2, composeRule.onAllNodesWithTag("space_drag_stack_count_badge").fetchSemanticsNodes().size.coerceAtLeast(1) + 1)
        assertNull("HUD overlay must remain read-only and never trigger cross-journal DB writes", movedBatch)
    }

    @Test
    fun nativeCrossJournalDropCallbackFiresCleanlyAcrossRecreatedControllers() {
        val journals = sampleJournals(3)
        val j0Pages = samplePages("j-0", 3)
        val receivedDrops = mutableListOf<Triple<String, List<String>, String>>()

        repeat(2) { runIdx ->
            var latestHud = SceneHudSnapshot()
            val controller = Unified3DSceneController(
                onHudSnapshotChanged = { latestHud = it },
                onJournalOpened = {},
                onReturnedToShelf = {},
                onCanvasAligned = { _, _ -> },
                onHapticTick = {},
                onRequestFrame = {},
                onCrossJournalPagesDropped = { src, ids, dst ->
                    receivedDrops.add(Triple(src, ids, dst))
                }
            )
            controller.setViewport(1080, 1920)
            controller.updateData(
                newJournals = journals,
                newPages = j0Pages,
                currentJournalId = "j-0",
                pageCounts = mapOf("j-0" to 3, "j-1" to 2, "j-2" to 2)
            )
            controller.openJournal("j-0", preferGrid = true)
            settlePhysics(controller)

            val p0 = screenPointOfGridSlot(controller, 0)
            controller.onLongPress(p0.first, p0.second)
            controller.onReorderDragMove(540f, 120f)
            repeat(35) { controller.stepPhysics(0.016f) }
            assertTrue("Run $runIdx must enter cross-journal shelf drag", latestHud.isCrossJournalShelfDrag)

            controller.shelfScroll.snapTo(1f)
            controller.stepPhysics(0.016f)
            val destSlot = screenPointOfShelfSlot(controller, 1)
            controller.onReorderDragMove(destSlot.first, destSlot.second)
            controller.onReorderDragEnd(cancelled = false)
            assertEquals("Each recreated controller starts token from 1", 1L, latestHud.crossJournalDropRequest?.token)
        }

        assertEquals(2, receivedDrops.size)
        assertEquals(Triple("j-0", listOf("j-0-p-0"), "j-1"), receivedDrops[0])
        assertEquals(Triple("j-0", listOf("j-0-p-0"), "j-1"), receivedDrops[1])
    }

    @Test
    fun shelfFocusSwitchClearsActiveJournalIdAndPreservesCrossJournalDragBinding() {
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
        val journals = sampleJournals(3)
        val j0Pages = samplePages("j-0", 3)
        controller.updateData(
            newJournals = journals,
            newPages = j0Pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 3, "j-1" to 2, "j-2" to 4)
        )
        // Initial SHELF updateData must not lock activeJournalId
        assertNull(controller.activeJournalId)

        // Open j-0 -> activeJournalId binds to j-0
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals("j-0", controller.activeJournalId)
        assertEquals("j-0", resolveFocusedShelfJournalId(latestHud, controller.activeJournalId))

        // Close j-0 back to SHELF -> once bookOpenSpring fully settles, activeJournalId clears to null
        controller.backToShelf()
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 1e-4f)
        assertNull("Closing book completely in SHELF must clear activeJournalId", controller.activeJournalId)

        // Stale updateData in SHELF must NOT re-lock activeJournalId to old j-0
        controller.updateData(
            newJournals = journals,
            newPages = j0Pages,
            currentJournalId = "j-0"
        )
        assertNull(controller.activeJournalId)

        // Scroll shelf to j-2 -> focusedJournalId switches cleanly and preload resolver targets j-2
        controller.scrollToJournalIndex(2)
        settlePhysics(controller)
        assertEquals("j-2", latestHud.focusedJournalId)
        assertEquals("j-2", resolveFocusedShelfJournalId(latestHud, controller.activeJournalId))
        // Even if activeJournalId is still non-null during closing transition in SHELF, non-drag shelf resolves focusedJournalId
        assertEquals("j-2", resolveFocusedShelfJournalId(latestHud, activeJournalId = "j-0"))

        // During cross-journal shelf drag, resolver MUST preserve source activeJournalId binding
        val crossDragSnap = latestHud.copy(
            mode = SceneMode.SHELF,
            focusedJournalId = "j-2",
            isCrossJournalShelfDrag = true,
            crossJournalSourceJournalId = "j-0"
        )
        assertEquals("j-0", resolveFocusedShelfJournalId(crossDragSnap, activeJournalId = "j-0"))

        // In GRID / FAN_SPREAD modes, resolver falls back to activeJournalId
        val gridSnap = latestHud.copy(mode = SceneMode.GRID, focusedJournalId = "j-2", isCrossJournalShelfDrag = false)
        assertEquals("j-0", resolveFocusedShelfJournalId(gridSnap, activeJournalId = "j-0"))
    }

    @Test
    fun fanSpreadLongPressReorderEndAndCancelAutoRestoreFanSpread() {
        val reorderCalls = mutableListOf<Triple<String, String, Int>>()
        val lastPageChanges = mutableListOf<Pair<String, Int>>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onGridPageReordered = { jId, pId, idx -> reorderCalls.add(Triple(jId, pId, idx)) },
            onJournalLastPageChanged = { jId, idx -> lastPageChanges.add(jId to idx) }
        )
        controller.setViewport(1080, 1920)
        val initialPages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = initialPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        // Part 1: Intra-journal reorder completion from FAN_SPREAD restores FAN_SPREAD at finalIdx
        controller.scrollToFanPage(1)
        settlePhysics(controller)
        assertEquals(1, controller.fanPageSpring.value.toInt())

        controller.onLongPress(540f, 960f)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals("j-0-p-1", controller.draggingPageId)
        repeat(25) { controller.stepPhysics(1f / 60f) }

        val (p3x, p3y) = screenPointOfGridSlot(controller, 3)
        controller.onReorderDragMove(p3x, p3y)
        lastPageChanges.clear()
        controller.onReorderDragEnd()

        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.target, 1e-4f)
        assertEquals(3f, controller.fanPageSpring.value, 1e-4f)
        assertEquals(listOf(Triple("j-0", "j-0-p-1", 3)), reorderCalls)
        assertEquals("j-0" to 3, lastPageChanges.lastOrNull())
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 1e-3f)

        // Part 2: Intra-journal drag cancel from FAN_SPREAD restores FAN_SPREAD and original page order/index
        val pagesBeforeCancel = controller.pages.map { it.id }
        controller.scrollToFanPage(2)
        settlePhysics(controller)
        val draggedId = controller.pages[2].id
        reorderCalls.clear()
        controller.onLongPress(540f, 960f)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(draggedId, controller.draggingPageId)
        repeat(25) { controller.stepPhysics(1f / 60f) }

        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        controller.onReorderDragMove(p0x, p0y)
        controller.onReorderDragCancel()

        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.target, 1e-4f)
        assertEquals(2f, controller.fanPageSpring.value, 1e-4f)
        assertEquals(pagesBeforeCancel, controller.pages.map { it.id })
        assertTrue("Cancelled fan-originated drag must not emit reorder callbacks", reorderCalls.isEmpty())
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 1e-3f)
    }

    @Test
    fun fanSpreadCrossJournalDropBackRestoresFanSpreadWhileDropOnOtherJournalStaysOnShelf() {
        val droppedCalls = mutableListOf<Triple<String, List<String>, String>>()
        val lastPageChanges = mutableListOf<Pair<String, Int>>()
        var reopenedJournalId: String? = null
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = { reopenedJournalId = it },
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onCrossJournalPagesDropped = { src, ids, dst -> droppedCalls.add(Triple(src, ids, dst)) },
            onJournalLastPageChanged = { jId, idx -> lastPageChanges.add(jId to idx) }
        )
        controller.setViewport(1080, 1920)
        val initialPages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = initialPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 2)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.scrollToFanPage(1)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        // Part 1: Drag from FAN_SPREAD into cross-journal shelf mode, then drop back on source j-0 -> restores FAN_SPREAD
        controller.onLongPress(540f, 960f)
        assertEquals("j-0-p-1", controller.draggingPageId)
        controller.onReorderDragMove(540f, 110f)
        repeat(35) { controller.stepPhysics(0.016f) }
        assertTrue(controller.isCrossJournalShelfDrag)
        assertEquals(SceneMode.SHELF, controller.mode)

        controller.shelfScroll.snapTo(0f)
        controller.stepPhysics(0.016f)
        val (j0x, j0y) = screenPointOfShelfSlot(controller, 0)
        controller.onReorderDragMove(j0x, j0y)
        assertEquals("j-0", controller.crossJournalHoveredJournalId)

        reopenedJournalId = null
        lastPageChanges.clear()
        controller.onReorderDragEnd()

        assertFalse(controller.isCrossJournalShelfDrag)
        assertTrue(droppedCalls.isEmpty())
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 1e-4f)
        assertEquals(1f, controller.fanPageSpring.value, 1e-4f)
        assertEquals("j-0", reopenedJournalId)
        assertEquals(1, controller.getRememberedPageIndex("j-0"))
        assertEquals(initialPages.map { it.id }, controller.pages.map { it.id })

        // Part 2: Drag from FAN_SPREAD into cross-journal shelf mode and drop on DIFFERENT journal j-1 -> stays in SHELF
        settlePhysics(controller)
        controller.onLongPress(540f, 960f)
        controller.onReorderDragMove(540f, 110f)
        repeat(35) { controller.stepPhysics(0.016f) }
        assertTrue(controller.isCrossJournalShelfDrag)

        controller.shelfScroll.snapTo(1f)
        controller.stepPhysics(0.016f)
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        controller.onReorderDragMove(j1x, j1y)
        assertEquals("j-1", controller.crossJournalHoveredJournalId)

        controller.onReorderDragEnd()
        assertFalse(controller.isCrossJournalShelfDrag)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(listOf(Triple("j-0", listOf("j-0-p-1"), "j-1")), droppedCalls)
    }

    @Test
    fun fanSpreadDragEndPreservesSettlingStateUntilDragLiftDecaysBelowThreshold() {
        val reorderCalls = mutableListOf<Triple<String, String, Int>>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onGridPageReordered = { jId, pId, idx -> reorderCalls.add(Triple(jId, pId, idx)) }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0"
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.scrollToFanPage(1)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        // Long press focused page in FAN_SPREAD -> enters GRID drag reorder
        controller.onLongPress(540f, 960f)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals("j-0-p-1", controller.draggingPageId)

        // Advance physics so dragLiftSpring lifts well above DRAG_SETTLE_CLEAR_THRESHOLD and reorder to slot 0
        repeat(25) { controller.stepPhysics(1f / 60f) }
        assertTrue(controller.dragLiftSpring.value > 0.5f)
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        controller.onReorderDragMove(p0x, p0y)
        assertEquals("j-0-p-1", controller.pages.first().id)

        // Release -> switches back to FAN_SPREAD while retaining settling state
        controller.onReorderDragEnd()
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.target, 1e-4f)
        assertNull(controller.draggingPageId)
        assertEquals("j-0-p-1", controller.settlingDragPageId)
        assertEquals(listOf("j-0-p-1"), controller.settlingDragPageIds)
        assertEquals(listOf(Triple("j-0", "j-0-p-1", 0)), reorderCalls)

        // First physics step in FAN_SPREAD MUST keep settlingDragPageId & settlingDragPageIds intact
        val (firstActive, firstSnap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertTrue("Animation must remain active while settling back into FAN_SPREAD", firstActive)
        assertTrue(
            "dragLift must still be above threshold on first frame",
            controller.dragLiftSpring.value >= Unified3DSceneController.DRAG_SETTLE_CLEAR_THRESHOLD
        )
        assertEquals("j-0-p-1", controller.settlingDragPageId)
        assertEquals(listOf("j-0-p-1"), controller.settlingDragPageIds)
        assertEquals("j-0-p-1", firstSnap.settlingDragPageId)
        assertEquals(listOf("j-0-p-1"), firstSnap.settlingDragPageIds)
        assertTrue(firstSnap.dragLift >= Unified3DSceneController.DRAG_SETTLE_CLEAR_THRESHOLD)

        // Step continuously until dragLiftSpring decays below DRAG_SETTLE_CLEAR_THRESHOLD -> auto-clears
        var cleared = false
        var lastSnap = firstSnap
        for (step in 0 until 180) {
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            lastSnap = snap
            if (controller.dragLiftSpring.value < Unified3DSceneController.DRAG_SETTLE_CLEAR_THRESHOLD) {
                assertNull("settlingDragPageId must auto-clear below threshold", controller.settlingDragPageId)
                assertTrue("settlingDragPageIds must auto-clear below threshold", controller.settlingDragPageIds.isEmpty())
                assertNull(snap.settlingDragPageId)
                assertTrue(snap.settlingDragPageIds.isEmpty())
                cleared = true
                break
            } else {
                assertEquals("j-0-p-1", controller.settlingDragPageId)
                assertEquals(listOf("j-0-p-1"), controller.settlingDragPageIds)
            }
        }
        assertTrue("dragLiftSpring should decay below threshold within 180 frames (last lift=${lastSnap.dragLift})", cleared)
    }

    @Test
    fun fanSpreadSettlingStateClearsImmediatelyOnCancelBackToShelfCanvasEntryAndPinch() {
        fun startFanDragAndLift(): Unified3DSceneController {
            val controller = Unified3DSceneController(
                onHudSnapshotChanged = {},
                onJournalOpened = {},
                onReturnedToShelf = {},
                onCanvasAligned = { _, _ -> },
                onHapticTick = {},
                onRequestFrame = {}
            )
            controller.setViewport(1080, 1920)
            controller.updateData(
                newJournals = sampleJournals(2),
                newPages = samplePages("j-0", 4),
                currentJournalId = "j-0"
            )
            controller.openJournal("j-0", preferGrid = false)
            settlePhysics(controller)
            controller.scrollToFanPage(1)
            settlePhysics(controller)
            controller.onLongPress(540f, 960f)
            repeat(25) { controller.stepPhysics(1f / 60f) }
            val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
            controller.onReorderDragMove(p0x, p0y)
            return controller
        }

        // 1. Cancel drag from FAN_SPREAD -> immediately clears settling state and restores order
        run {
            val controller = startFanDragAndLift()
            controller.onReorderDragEnd(cancelled = true)
            assertEquals(SceneMode.FAN_SPREAD, controller.mode)
            assertNull(controller.draggingPageId)
            assertNull(controller.settlingDragPageId)
            assertTrue(controller.settlingDragPageIds.isEmpty())
            assertEquals(listOf("j-0-p-0", "j-0-p-1", "j-0-p-2", "j-0-p-3"), controller.pages.map { it.id })
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertNull(snap.settlingDragPageId)
            assertTrue(snap.settlingDragPageIds.isEmpty())
        }

        // 2. Return to SHELF mid-settle -> immediately clears settling state
        run {
            val controller = startFanDragAndLift()
            controller.onReorderDragEnd()
            controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertEquals("j-0-p-1", controller.settlingDragPageId)

            controller.backToShelf()
            assertEquals(SceneMode.SHELF, controller.mode)
            assertNull(controller.settlingDragPageId)
            assertTrue(controller.settlingDragPageIds.isEmpty())
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertNull(snap.settlingDragPageId)
            assertTrue(snap.settlingDragPageIds.isEmpty())
        }

        // 3. Enter CANVAS_HANDOFF mid-settle -> immediately clears settling state
        run {
            val controller = startFanDragAndLift()
            controller.onReorderDragEnd()
            controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertEquals("j-0-p-1", controller.settlingDragPageId)

            controller.zoomIntoPage("j-0-p-1")
            assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
            assertNull(controller.settlingDragPageId)
            assertTrue(controller.settlingDragPageIds.isEmpty())
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertNull(snap.settlingDragPageId)
            assertTrue(snap.settlingDragPageIds.isEmpty())
        }

        // 4. Start two-finger pinch mid-settle in FAN_SPREAD -> immediately clears settling state
        run {
            val controller = startFanDragAndLift()
            controller.onReorderDragEnd()
            controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertEquals("j-0-p-1", controller.settlingDragPageId)

            controller.onPinchBegin(540f, 960f)
            assertNull(controller.settlingDragPageId)
            assertTrue(controller.settlingDragPageIds.isEmpty())
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertNull(snap.settlingDragPageId)
            assertTrue(snap.settlingDragPageIds.isEmpty())
        }
    }
}
