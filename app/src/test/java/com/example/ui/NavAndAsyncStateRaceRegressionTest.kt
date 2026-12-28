package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.EditingJournalPagesRequestCoordinator
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.CoverCatalog
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class NavAndAsyncStateRaceRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application
    private val createdFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        createdFiles.forEach { runCatching { it.delete() } }
        createdFiles.clear()
        Dispatchers.resetMain()
    }

    private fun createViewModel(): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
            lastLocationClearer = { }
            journalLastPageSaver = { _, _ -> }
            flushFallbackDispatcher = testDispatcher
        }
    }

    private fun sampleStroke(id: String): CanvasStroke {
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(
                StrokePoint(0.15f, 0.25f, 0.5f, 0f),
                StrokePoint(0.45f, 0.55f, 0.7f, 0f)
            )
        )
    }

    private fun createAgedPhotoFile(prefix: String): File {
        val dir = File(application.filesDir, "collage").apply { mkdirs() }
        val file = File(dir, "${prefix}_${UUID.randomUUID()}.jpg")
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        file.setLastModified(System.currentTimeMillis() - 60L * 60L * 1000L)
        createdFiles += file
        return file
    }

    private suspend fun TestScope.waitUntil(
        timeoutMs: Long = 5_000L,
        condition: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCurrent()
            if (condition()) return
            Thread.sleep(15)
        }
        runCurrent()
    }

    // -------------------------------------------------------------------------
    // 1. 退出画布或切页时重置临时弹层/横幅状态
    // -------------------------------------------------------------------------

    @Test
    fun navigationTransitions_resetColorMixerSmartShapeBannerAndRewindIndicator() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val journal = vm.repository.createJournal(
                title = "导航状态复位测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page1 = vm.repository.getPagesOnce(journal.id).first()
            val page2 = vm.repository.createPage(journal.id)

            // Enter page 1 and activate transient states
            vm.openPageCanvas(journal.id, page1.id)
            waitUntil { vm.loadedPageId.value == page1.id && !vm.isPageLoading.value }
            vm.setColorMixerVisible(true)
            vm.showSmartShapeFeedback("已识别圆形")
            vm.updateRewindIndicator(-3)
            vm.setDrawingActive(true)
            assertTrue(vm.toolState.value.showColorMixer)
            assertEquals("已识别圆形", vm.toolState.value.smartShapeBanner)
            assertEquals(-3, vm.toolState.value.rewindIndicatorDelta)

            // backToPages() resets all transient states
            vm.backToPages()
            assertFalse(vm.toolState.value.showColorMixer)
            assertNull(vm.toolState.value.smartShapeBanner)
            assertEquals(0, vm.toolState.value.rewindIndicatorDelta)
            assertFalse(vm.toolState.value.isDrawingActive)

            // Re-enter page 1, activate transient states, then backToSpace() resets them
            vm.openPageCanvas(journal.id, page1.id)
            waitUntil { vm.loadedPageId.value == page1.id && !vm.isPageLoading.value }
            vm.setColorMixerVisible(true)
            vm.showSmartShapeFeedback("已识别直线")
            vm.updateRewindIndicator(2)
            vm.backToSpace()
            assertFalse(vm.toolState.value.showColorMixer)
            assertNull(vm.toolState.value.smartShapeBanner)
            assertEquals(0, vm.toolState.value.rewindIndicatorDelta)
            assertFalse(vm.toolState.value.isDrawingActive)

            // Re-enter page 1, activate transient states, then switch to page 2 via openPageCanvas()
            vm.openPageCanvas(journal.id, page1.id)
            waitUntil { vm.loadedPageId.value == page1.id && !vm.isPageLoading.value }
            vm.setColorMixerVisible(true)
            vm.showSmartShapeFeedback("已识别矩形")
            vm.updateRewindIndicator(-1)
            vm.openPageCanvas(journal.id, page2.id)
            assertFalse(vm.toolState.value.showColorMixer)
            assertNull(vm.toolState.value.smartShapeBanner)
            assertEquals(0, vm.toolState.value.rewindIndicatorDelta)
            assertFalse(vm.toolState.value.isDrawingActive)
            waitUntil { vm.loadedPageId.value == page2.id && !vm.isPageLoading.value }
        }

    // -------------------------------------------------------------------------
    // 2. 在途刷盘（含重试）与删页恢复窗口媒体保护
    // -------------------------------------------------------------------------

    @Test
    fun inFlightPageSaveAndRetry_protectsMediaPathsUntilPersistCompletes() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val journal = vm.repository.createJournal(
                title = "在途刷盘媒体保护测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_navy",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = vm.repository.getPagesOnce(journal.id).first()
            val agedPhoto = createAgedPhotoFile("inflight_retry")
            val attemptCount = AtomicInteger(0)
            val retryStarted = CompletableDeferred<Unit>()
            val allowRetryFinish = CompletableDeferred<Unit>()

            vm.pageSaveDebounceMillis = 0L
            vm.pageSaveRetryDelayMillis = 100L
            vm.photoImporter = { agedPhoto.absolutePath to 1.0f }
            vm.pageContentSaver = { pageId, content ->
                val attempt = attemptCount.incrementAndGet()
                if (attempt == 1) {
                    throw RuntimeException("simulated transient IO failure")
                }
                retryStarted.complete(Unit)
                allowRetryFinish.await()
                vm.repository.savePageContent(pageId, content)
            }

            vm.openPageCanvas(journal.id, page.id)
            waitUntil { vm.loadedPageId.value == page.id && !vm.isPageLoading.value }

            vm.addCollagePhoto(Uri.parse("content://test/inflight.jpg"))
            waitUntil { attemptCount.get() == 1 }

            // Exit canvas so _livePageContent and _undoStack are cleared; only inFlightPageSaves remains
            vm.backToPages()
            assertTrue(
                "Photo must remain protected while page save is awaiting retry delay",
                agedPhoto.absolutePath in vm.protectedUndoMediaPaths()
            )

            // Advance past retry delay so second attempt enters pageContentSaver and suspends
            advanceTimeBy(100L)
            waitUntil { retryStarted.isCompleted }
            assertTrue(
                "Photo must remain protected while retry write is actively executing",
                agedPhoto.absolutePath in vm.protectedUndoMediaPaths()
            )

            // Let retry finish and verify in-flight protection is released cleanly
            allowRetryFinish.complete(Unit)
            vm.flushPendingPageSaveAndAwait()
            assertFalse(
                "In-flight protection entry must be removed after persist completes",
                agedPhoto.absolutePath in vm.protectedUndoMediaPaths()
            )
        }

    @Test
    fun restoreLastDeletedPages_protectsMediaPathsDuringAsyncRestoreAndPreventsReentry() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val journal = vm.repository.createJournal(
                title = "删页恢复保护测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_sage",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = vm.repository.getPagesOnce(journal.id).first()
            val agedPhoto = createAgedPhotoFile("restore_window")
            val photoItem = CollagePhotoItem(
                id = "ph_restore",
                filePath = agedPhoto.absolutePath,
                centerX = 0.5f,
                centerY = 0.5f,
                widthNorm = 0.44f,
                aspectRatio = 1.0f,
                rotationDeg = 0f,
                cropShape = "RECT"
            )
            vm.repository.savePageContent(page.id, PageContent(photos = listOf(photoItem)))
            val savedPage = vm.repository.getPageOnce(page.id)!!

            val restoreCalls = AtomicInteger(0)
            val restoreStarted = CompletableDeferred<Unit>()
            val allowRestoreFinish = CompletableDeferred<Unit>()
            vm.deletedPagesRestorer = { snapshot ->
                restoreCalls.incrementAndGet()
                restoreStarted.complete(Unit)
                allowRestoreFinish.await()
                vm.repository.restoreDeletedPages(snapshot)
            }

            val events = mutableListOf<SnackbarEvent>()
            val collectJob = launch(Dispatchers.Unconfined) {
                vm.snackbarEvent.collect { events += it }
            }

            vm.deletePage(savedPage)
            waitUntil { events.any { it.actionLabel == "撤销" } }
            val undoAction = events.last { it.actionLabel == "撤销" }.onAction
            assertNotNull(undoAction)
            assertTrue(agedPhoto.absolutePath in vm.protectedUndoMediaPaths())

            // Trigger restore (and a duplicate click to verify re-entry guard)
            undoAction!!.invoke()
            undoAction.invoke()
            waitUntil { restoreStarted.isCompleted }

            assertEquals("Duplicate undo clicks must not re-enter restoreDeletedPages", 1, restoreCalls.get())
            assertTrue(
                "Deleted page photo must stay protected while repository.restoreDeletedPages is running",
                agedPhoto.absolutePath in vm.protectedUndoMediaPaths()
            )

            allowRestoreFinish.complete(Unit)
            waitUntil { events.any { it.message == "已恢复画页" } }
            assertFalse(
                "Restoring snapshot protection must be cleared in finally after restore finishes",
                agedPhoto.absolutePath in vm.protectedUndoMediaPaths()
            )
            assertNotNull(vm.repository.getPageOnce(page.id))
            collectJob.cancel()
        }

    // -------------------------------------------------------------------------
    // 3. 拼贴异步回写、删页/复制前落盘、清页撤销校验
    // -------------------------------------------------------------------------

    @Test
    fun addCollagePhoto_asyncElseBranchReturningToLoadedPage_preservesNewStrokesAndSupportsUndo() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val journal = vm.repository.createJournal(
                title = "拼贴异步回写测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_oat",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = vm.repository.getPagesOnce(journal.id).first()
            val photoFile = createAgedPhotoFile("collage_race")
            val initialLoadGate = CompletableDeferred<Unit>()
            val fallbackLoadStarted = CompletableDeferred<Unit>()
            val fallbackLoadGate = CompletableDeferred<Unit>()
            val loaderCalls = AtomicInteger(0)

            vm.pageSaveDebounceMillis = 350L
            vm.photoImporter = { photoFile.absolutePath to 1.2f }
            vm.pageLoader = { pageId ->
                when (loaderCalls.incrementAndGet()) {
                    1 -> {
                        initialLoadGate.await()
                        vm.repository.getPageOnce(pageId)
                    }
                    else -> {
                        fallbackLoadStarted.complete(Unit)
                        fallbackLoadGate.await()
                        // Return the stale DB snapshot (before the user drew stroke_new)
                        page
                    }
                }
            }

            // Start opening page (still loading)
            vm.openPageCanvas(journal.id, page.id)
            runCurrent()
            assertTrue(vm.isPageLoading.value)

            // Trigger addCollagePhoto while page is still loading -> enters else branch
            vm.addCollagePhoto(Uri.parse("content://test/collage.jpg"))
            waitUntil { fallbackLoadStarted.isCompleted }

            // Finish initial page load and draw a brand-new stroke on the now-active loaded page
            initialLoadGate.complete(Unit)
            waitUntil { vm.loadedPageId.value == page.id && !vm.isPageLoading.value }
            val newStroke = sampleStroke("stroke_new")
            vm.addStroke(newStroke)
            assertEquals(listOf(newStroke), vm.livePageContent.value.strokes)

            // Release the stale fallback loader; addCollagePhoto must merge into live state via commitContentMutation
            fallbackLoadGate.complete(Unit)
            waitUntil { vm.livePageContent.value.photos.isNotEmpty() }

            assertEquals(
                "New stroke must NOT be wiped out by stale fallback snapshot",
                listOf(newStroke),
                vm.livePageContent.value.strokes
            )
            assertEquals(1, vm.livePageContent.value.photos.size)
            assertEquals(photoFile.absolutePath, vm.livePageContent.value.photos.first().filePath)
            assertTrue("Mutation must be recorded on undo stack", vm.canUndo.value)

            // Undo must remove only the photo while preserving newStroke
            vm.undo()
            assertTrue(vm.livePageContent.value.photos.isEmpty())
            assertEquals(listOf(newStroke), vm.livePageContent.value.strokes)

            // Ensure debounced save persists cleanly without reverting
            vm.flushPendingPageSaveAndAwait()
            val persisted = vm.repository.parsePageContent(vm.repository.getPageOnce(page.id)!!.contentJson)
            assertEquals(listOf(newStroke), persisted.strokes)
        }

    @Test
    fun duplicatePageAndDeletePage_flushPendingDebouncedSavesBeforeDbOperations() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            vm.pageSaveDebounceMillis = 10_000L
            val journal = vm.repository.createJournal(
                title = "删页复制先刷盘测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_charcoal",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = vm.repository.getPagesOnce(journal.id).first()

            vm.openPageCanvas(journal.id, page.id)
            waitUntil { vm.loadedPageId.value == page.id && !vm.isPageLoading.value }

            // Draw stroke 1 (stays debounced, not yet in Room DB)
            val stroke1 = sampleStroke("stroke_for_dup")
            vm.addStroke(stroke1)

            // Immediately duplicatePage -> must flush pending save first so copy contains stroke1
            val createdCopy = CompletableDeferred<PageEntity>()
            vm.duplicatePage(page) { createdCopy.complete(it) }
            waitUntil { createdCopy.isCompleted }
            val copiedContent = vm.repository.parsePageContent(createdCopy.await().contentJson)
            assertEquals(
                "Duplicated page must include pending debounced stroke",
                listOf(stroke1),
                copiedContent.strokes
            )

            // Draw stroke 2 (also debounced), then immediately deletePage -> undo snapshot must capture stroke2
            val stroke2 = sampleStroke("stroke_for_del")
            vm.addStroke(stroke2)

            val events = mutableListOf<SnackbarEvent>()
            val collectJob = launch(Dispatchers.Unconfined) {
                vm.snackbarEvent.collect { events += it }
            }
            vm.deletePage(page)
            waitUntil { events.any { it.message == "已删除画页" } }
            val undoAction = events.last { it.message == "已删除画页" }.onAction
            assertNotNull(undoAction)
            undoAction!!.invoke()
            waitUntil { events.any { it.message == "已恢复画页" } }

            val restoredPage = vm.repository.getPageOnce(page.id)
            assertNotNull(restoredPage)
            val restoredContent = vm.repository.parsePageContent(restoredPage!!.contentJson)
            assertEquals(
                "Deleted-then-restored page snapshot must contain debounced strokes flushed before delete",
                listOf(stroke1, stroke2),
                restoredContent.strokes
            )
            collectJob.cancel()
        }

    @Test
    fun clearPageStrokes_undoActionChecksClearedPageIdAndDoesNotUndoDifferentPage() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            vm.pageSaveDebounceMillis = 0L
            val journal = vm.repository.createJournal(
                title = "清页撤销防串页测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_terracotta",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page1 = vm.repository.getPagesOnce(journal.id).first()
            val page2 = vm.repository.createPage(journal.id)

            val events = mutableListOf<SnackbarEvent>()
            val collectJob = launch(Dispatchers.Unconfined) {
                vm.snackbarEvent.collect { events += it }
            }

            // Open page 1, draw a stroke, clear page 1
            vm.openPageCanvas(journal.id, page1.id)
            waitUntil { vm.loadedPageId.value == page1.id && !vm.isPageLoading.value }
            val strokeP1 = sampleStroke("p1_stroke")
            vm.addStroke(strokeP1)
            vm.clearPageStrokes()
            waitUntil { events.any { it.message == "已清空画布" } }
            val staleUndoAction = events.last { it.message == "已清空画布" }.onAction
            assertNotNull(staleUndoAction)

            // Switch to page 2 and draw a stroke there
            vm.openPageCanvas(journal.id, page2.id)
            waitUntil { vm.loadedPageId.value == page2.id && !vm.isPageLoading.value }
            val strokeP2 = sampleStroke("p2_stroke")
            vm.addStroke(strokeP2)
            assertEquals(listOf(strokeP2), vm.livePageContent.value.strokes)

            // Clicking the stale "撤销" from page 1 must NOT undo page 2's stroke
            staleUndoAction!!.invoke()
            assertEquals(
                "Stale clear-canvas undo must not affect newly opened page",
                listOf(strokeP2),
                vm.livePageContent.value.strokes
            )

            // Sanity check: clearing and undoing on the SAME page still restores properly
            vm.clearPageStrokes()
            waitUntil { events.count { it.message == "已清空画布" } == 2 }
            assertTrue(vm.livePageContent.value.strokes.isEmpty())
            events.last { it.message == "已清空画布" }.onAction!!.invoke()
            assertEquals(listOf(strokeP2), vm.livePageContent.value.strokes)
            collectJob.cancel()
        }

    // -------------------------------------------------------------------------
    // 4. 封面工坊渲染失败复位、异步回调序号校验、editingJournalPages 防串页
    // -------------------------------------------------------------------------

    @Test
    fun renderPageAsCover_nullOrException_invokesCallbackWithNullAndEmitsFailureSnackbar() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val page = PageEntity(
                id = "p_cover_fail",
                journalId = "j_cover_fail",
                pageIndex = 0,
                title = "失败测试页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 1000L
            )
            val events = mutableListOf<SnackbarEvent>()
            val collectJob = launch(Dispatchers.Unconfined) {
                vm.snackbarEvent.collect { events += it }
            }

            // Case A: renderer returns null
            vm.pageCoverRenderer = { null }
            var callbackInvoked = false
            var callbackValue: String? = "sentinel"
            vm.renderPageAsCover(page) { path ->
                callbackInvoked = true
                callbackValue = path
            }
            advanceUntilIdle()
            assertTrue("onRendered must be called when renderer returns null", callbackInvoked)
            assertNull("onRendered must receive null on failure", callbackValue)
            assertEquals("画页封面生成失败", events.lastOrNull()?.message)

            // Case B: renderer throws exception
            vm.pageCoverRenderer = { throw IllegalStateException("disk full") }
            callbackInvoked = false
            callbackValue = "sentinel"
            vm.renderPageAsCover(page) { path ->
                callbackInvoked = true
                callbackValue = path
            }
            advanceUntilIdle()
            assertTrue("onRendered must be called when renderer throws", callbackInvoked)
            assertNull("onRendered must receive null on exception", callbackValue)
            assertEquals(2, events.count { it.message == "画页封面生成失败" })
            collectJob.cancel()
        }

    @Test
    fun coverStudioSheet_renderNullResetsLockAndStaleCallbackDoesNotOverwriteNewerSelection() {
        val samplePages = listOf(
            PageEntity(
                id = "p-1",
                journalId = "j-1",
                pageIndex = 0,
                title = "第一页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 1000L
            ),
            PageEntity(
                id = "p-2",
                journalId = "j-1",
                pageIndex = 1,
                title = "第二页",
                paperTemplate = PaperTemplate.DOT_GRID.name,
                updatedAt = 2000L
            )
        )
        val pendingCallbacks = mutableMapOf<String, (String?) -> Unit>()
        var confirmedCoverType = ""
        var confirmedCoverValue = ""
        val targetBuiltIn = CoverCatalog.builtInCovers[1]

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "封面竞态测试",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = CoverCatalog.builtInCovers[0].id,
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = true,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, cType, cVal, _ ->
                        confirmedCoverType = cType
                        confirmedCoverValue = cVal
                    },
                    journalPages = samplePages,
                    onSelectPageAsCover = { page, onSaved ->
                        pendingCallbacks[page.id] = onSaved
                    }
                )
            }
        }

        // Click p-1 -> starts rendering and locks further page clicks
        composeRule.onNodeWithTag("cover_studio_page_picker_row").performScrollTo()
        composeRule.onNodeWithTag("cover_studio_page_item_p-1").performClick()
        assertTrue(pendingCallbacks.containsKey("p-1"))

        // While p-1 is rendering, clicking p-2 is blocked
        composeRule.onNodeWithTag("cover_studio_page_item_p-2").performClick()
        assertFalse("p-2 should remain blocked while p-1 is rendering", pendingCallbacks.containsKey("p-2"))

        // p-1 fails with null -> must release renderingPageCoverId lock
        composeRule.runOnIdle {
            pendingCallbacks.remove("p-1")!!.invoke(null)
        }

        // Now clicking p-2 must succeed because lock was reset
        composeRule.onNodeWithTag("cover_studio_page_item_p-2").performClick()
        assertTrue("Lock must be released after null callback so p-2 can be clicked", pendingCallbacks.containsKey("p-2"))

        // Before p-2 finishes rendering, user switches to a built-in cover
        composeRule.onNodeWithTag("cover_studio_builtin_${targetBuiltIn.id}")
            .performScrollTo()
            .performClick()

        // Now stale p-2 callback arrives with a rendered file path -> must be ignored
        composeRule.runOnIdle {
            pendingCallbacks.remove("p-2")!!.invoke("/tmp/stale_page_cover_p2.png")
        }

        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()

        assertEquals("BUILTIN", confirmedCoverType)
        assertEquals(targetBuiltIn.id, confirmedCoverValue)
    }

    @Test
    fun editingJournalPagesCoordinator_discardsStaleOutOfOrderJournalCallbacks() {
        val coordinator = EditingJournalPagesRequestCoordinator()
        var currentPages: List<PageEntity> = emptyList()
        val pendingLoaders = mutableMapOf<String, (List<PageEntity>) -> Unit>()

        val pagesA = listOf(
            PageEntity(
                id = "pa-1",
                journalId = "j-a",
                pageIndex = 0,
                title = "A1",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 1000L
            )
        )
        val pagesB = listOf(
            PageEntity(
                id = "pb-1",
                journalId = "j-b",
                pageIndex = 0,
                title = "B1",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 2000L
            )
        )

        coordinator.request(
            journalId = "j-a",
            clearPages = { currentPages = emptyList() },
            loader = { id, cb -> pendingLoaders[id] = cb },
            applyPages = { currentPages = it }
        )
        coordinator.request(
            journalId = "j-b",
            clearPages = { currentPages = emptyList() },
            loader = { id, cb -> pendingLoaders[id] = cb },
            applyPages = { currentPages = it }
        )

        // Newer request B finishes first
        pendingLoaders.remove("j-b")!!.invoke(pagesB)
        assertEquals(pagesB, currentPages)

        // Stale request A finishes later and must be ignored
        pendingLoaders.remove("j-a")!!.invoke(pagesA)
        assertEquals("Stale journal pages callback must not overwrite newer journal", pagesB, currentPages)
    }
}
