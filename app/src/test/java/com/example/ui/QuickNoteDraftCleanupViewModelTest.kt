package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QuickNoteDraftCleanupViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
            lastLocationClearer = {}
            pageContentSaver = { _, _ -> }
            pageTemplateSaver = { _, _, _ -> }
            pageGrainSaver = { _, _ -> }
        }
    }

    private fun samplePage(
        viewModel: InkPaperViewModel,
        pageId: String,
        journalId: String = "j_quick",
        pageIndex: Int = 1,
        template: PaperTemplate = PaperTemplate.PURE_WHITE,
        grainEnabled: Boolean = true
    ): PageEntity {
        return PageEntity(
            id = pageId,
            journalId = journalId,
            pageIndex = pageIndex,
            title = "第 ${pageIndex + 1} 页",
            paperTemplate = template.name,
            paperGrainEnabled = grainEnabled,
            contentJson = viewModel.repository.serializePageContent(PageContent()),
            updatedAt = 1000L
        )
    }

    private fun sampleStroke(id: String = "s_1"): CanvasStroke {
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(
                StrokePoint(0.15f, 0.25f, 0.5f, 0f),
                StrokePoint(0.45f, 0.55f, 0.6f, 0f)
            )
        )
    }

    @Test
    fun quickNoteEmptyExit_backToPages_silentlyDeletesDraftWithoutSnackbar() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_back_pages", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()
        val snackbars = mutableListOf<SnackbarEvent>()
        val snackbarJob = launch { vm.snackbarEvent.collect { snackbars += it } }

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf("p_existing", draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        assertEquals(draftPage.id, vm.pendingQuickNotePageId)
        assertTrue((vm.tier.value as? AppTier.Canvas)?.autoOpenNewNote == true)

        vm.consumeAutoOpenNewNote()
        vm.backToPages()
        advanceUntilIdle()

        assertEquals(AppTier.Pages(draftPage.journalId), vm.tier.value)
        assertNull(vm.pendingQuickNotePageId)
        assertEquals(listOf(draftPage.id), deletedPages.map { it.id })
        assertTrue("Silent cleanup must not emit deletion snackbar", snackbars.isEmpty())

        snackbarJob.cancel()
    }

    @Test
    fun quickNoteEmptyExit_backToSpace_silentlyDeletesDraft() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_back_space", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf("p_existing", draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.backToSpace()
        advanceUntilIdle()

        assertEquals(AppTier.Space, vm.tier.value)
        assertNull(vm.pendingQuickNotePageId)
        assertEquals(listOf(draftPage.id), deletedPages.map { it.id })
    }

    @Test
    fun quickNoteEmptyExit_navigateToPreviousAdjacentPage_silentlyDeletesDraftAndUpdatesOrder() = runTest(testDispatcher) {
        val vm = createViewModel()
        val existingPage = samplePage(vm, "p_existing", pageIndex = 0)
        val draftPage = samplePage(vm, "p_draft_adj_prev", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id ->
            when (id) {
                existingPage.id -> existingPage
                draftPage.id -> draftPage
                else -> null
            }
        }
        vm.canvasPageOrderLoader = { listOf(existingPage.id, draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()
        assertEquals(listOf(existingPage.id, draftPage.id), vm.canvasPageOrder.value.pageIds)

        vm.navigateToAdjacentPage(delta = -1)
        advanceUntilIdle()

        val tier = vm.tier.value as AppTier.Canvas
        assertEquals(existingPage.id, tier.pageId)
        assertNull(vm.pendingQuickNotePageId)
        assertEquals(listOf(draftPage.id), deletedPages.map { it.id })
        assertEquals(listOf(existingPage.id), vm.canvasPageOrder.value.pageIds)
    }

    @Test
    fun quickNoteEmptyExit_navigatePastLastPage_silentlyDeletesDraftBeforeCreatingNextPage() = runTest(testDispatcher) {
        val vm = createViewModel()
        val existingPage = samplePage(vm, "p_existing", pageIndex = 0)
        val draftPage = samplePage(vm, "p_draft_adj_next", pageIndex = 1)
        val nextBlankPage = samplePage(vm, "p_new_blank", pageIndex = 1)
        val events = mutableListOf<String>()
        var createCount = 0

        vm.pageCreator = {
            createCount++
            if (createCount == 1) {
                events += "create:${draftPage.id}"
                draftPage
            } else {
                events += "create:${nextBlankPage.id}"
                nextBlankPage
            }
        }
        vm.pageLoader = { id ->
            when (id) {
                existingPage.id -> existingPage
                draftPage.id -> draftPage
                nextBlankPage.id -> nextBlankPage
                else -> null
            }
        }
        vm.canvasPageOrderLoader = { listOf(existingPage.id, draftPage.id) }
        vm.silentPageDeleter = { page -> events += "delete:${page.id}" }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.navigateToAdjacentPage(delta = +1)
        advanceUntilIdle()

        assertEquals(
            listOf("create:${draftPage.id}", "delete:${draftPage.id}", "create:${nextBlankPage.id}"),
            events
        )
        assertEquals(nextBlankPage.id, (vm.tier.value as AppTier.Canvas).pageId)
        assertNull(vm.pendingQuickNotePageId)
        assertFalse(draftPage.id in vm.canvasPageOrder.value.pageIds)
        assertTrue(nextBlankPage.id in vm.canvasPageOrder.value.pageIds)
    }

    @Test
    fun quickNoteBlankTextNoteSubmission_doesNotPromoteDraftAndStillDeletesOnExit() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_blank_note", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf(draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.addOrUpdateTextNote(
            existingId = null,
            text = "   \n  ",
            fontStyle = NoteFontStyle.HANDWRITING,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 22f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.BODY
        )
        assertEquals(draftPage.id, vm.pendingQuickNotePageId)

        vm.backToPages()
        advanceUntilIdle()

        assertEquals(listOf(draftPage.id), deletedPages.map { it.id })
    }

    @Test
    fun quickNoteWithTextNote_promotesAndPreservesPageOnExit() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_with_note", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf(draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.addOrUpdateTextNote(
            existingId = null,
            text = "买咖啡豆",
            fontStyle = NoteFontStyle.HANDWRITING,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 22f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.BODY
        )
        assertNull("Adding a text note should immediately clear pending draft flag", vm.pendingQuickNotePageId)

        vm.backToPages()
        advanceUntilIdle()

        assertTrue("Page with text note must be preserved", deletedPages.isEmpty())
    }

    @Test
    fun quickNoteWithStroke_promotesAndPreservesPageOnExit() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_with_stroke", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf(draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.addStroke(sampleStroke())
        assertNull("Drawing a stroke should immediately clear pending draft flag", vm.pendingQuickNotePageId)

        vm.backToPages()
        advanceUntilIdle()

        assertTrue("Page with stroke must be preserved", deletedPages.isEmpty())
    }

    @Test
    fun quickNoteWithPhoto_promotesAndPreservesPageOnExit() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_with_photo", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf(draftPage.id) }
        vm.photoImporter = { "/tmp/fake_collage.jpg" to 1.33f }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.addCollagePhoto(Uri.parse("content://example/photo.jpg"))
        advanceUntilIdle()

        assertNull("Adding a photo should immediately clear pending draft flag", vm.pendingQuickNotePageId)

        vm.backToPages()
        advanceUntilIdle()

        assertTrue("Page with collage photo must be preserved", deletedPages.isEmpty())
    }

    @Test
    fun quickNoteWithTemplateChange_promotesAndPreservesPageOnExit() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_with_template", pageIndex = 1, template = PaperTemplate.PURE_WHITE)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf(draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.applyPaperTemplate(draftPage.id, PaperTemplate.DOT_GRID, applyToWholeJournal = false)
        advanceUntilIdle()

        assertNull("Changing paper template should immediately clear pending draft flag", vm.pendingQuickNotePageId)

        vm.backToPages()
        advanceUntilIdle()

        assertTrue("Page with modified template must be preserved", deletedPages.isEmpty())
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (predicate()) return
            Thread.sleep(20)
        }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue("Timed out waiting for condition", predicate())
    }

    @Test
    fun normalManualBlankPage_exitWithoutEdits_isPreserved() = runTest(testDispatcher) {
        val vm = createViewModel()
        val deletedPages = mutableListOf<PageEntity>()
        vm.silentPageDeleter = { deletedPages += it }

        val journal = vm.repository.createJournal(
            title = "手动建页测试",
            coverType = "COLOR",
            coverValue = "TERRACOTTA",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val beforeCount = vm.repository.getPagesOnce(journal.id).size

        vm.createNewPage(journalId = journal.id, openImmediately = true)
        waitUntil { vm.tier.value is AppTier.Canvas }

        assertNull("Manual blank page must not be marked as quick-note draft", vm.pendingQuickNotePageId)
        assertTrue(vm.tier.value is AppTier.Canvas)

        vm.backToPages()
        waitUntil { vm.tier.value is AppTier.Pages }

        val afterCount = vm.repository.getPagesOnce(journal.id).size
        assertTrue(deletedPages.isEmpty())
        assertEquals(beforeCount + 1, afterCount)
    }

    @Test
    fun createPageWithNote_blankText_doesNotCreatePage() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "空便签拦截测试",
            coverType = "COLOR",
            coverValue = "SAGE",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val beforeCount = vm.repository.getPagesOnce(journal.id).size

        vm.createPageWithNote(
            journalId = journal.id,
            text = "   ",
            fontStyle = NoteFontStyle.HANDWRITING,
            fontSizeSp = 22f,
            backgroundTintArgb = 0x00000000L
        )
        advanceUntilIdle()

        val afterCount = vm.repository.getPagesOnce(journal.id).size
        assertEquals(beforeCount, afterCount)
    }

    @Test
    fun quickNoteEmptyExit_endToEndRepository_removesDraftPageFromDatabase() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "端到端快速记笔记回收测试",
            coverType = "COLOR",
            coverValue = "NAVY",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val initialPages = vm.repository.getPagesOnce(journal.id)
        assertEquals(1, initialPages.size)

        vm.createQuickNotePage(journal.id)
        waitUntil { vm.pendingQuickNotePageId != null && vm.tier.value is AppTier.Canvas }

        val pagesWhileEditing = vm.repository.getPagesOnce(journal.id)
        assertEquals(2, pagesWhileEditing.size)

        vm.backToPages()
        waitUntil { vm.repository.getPagesOnce(journal.id).size == 1 }

        val pagesAfterEmptyExit = vm.repository.getPagesOnce(journal.id)
        assertEquals(1, pagesAfterEmptyExit.size)
        assertEquals(initialPages.first().id, pagesAfterEmptyExit.first().id)
    }

    @Test
    fun quickNoteEmptyExit_deferredBackToPages_waitsForFlushBeforeDeleting() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_deferred", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf("p_existing", draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.backToPages(deferEmptyQuickNoteCleanup = true)
        advanceUntilIdle()

        assertEquals(AppTier.Pages(draftPage.journalId), vm.tier.value)
        assertNull(vm.pendingQuickNotePageId)
        assertTrue(draftPage.id in vm.deferredEmptyQuickNotePageIds)
        assertTrue("Deferred draft must NOT be deleted before 3D zoom-out settles", deletedPages.isEmpty())

        vm.flushDeferredQuickNoteDraftCleanup()
        advanceUntilIdle()

        assertTrue(vm.deferredEmptyQuickNotePageIds.isEmpty())
        assertEquals(listOf(draftPage.id), deletedPages.map { it.id })
    }

    @Test
    fun quickNoteEmptyExit_deferredInterruptByOpenAnotherPage_forcesImmediateFlush() = runTest(testDispatcher) {
        val vm = createViewModel()
        val existingPage = samplePage(vm, "p_existing_other", pageIndex = 0)
        val draftPage = samplePage(vm, "p_draft_interrupt_open", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id ->
            when (id) {
                existingPage.id -> existingPage
                draftPage.id -> draftPage
                else -> null
            }
        }
        vm.canvasPageOrderLoader = { listOf(existingPage.id, draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.backToPages(deferEmptyQuickNoteCleanup = true)
        advanceUntilIdle()
        assertTrue(deletedPages.isEmpty())

        // User taps another page before 3D zoom-out settles -> must immediately flush deferred draft
        vm.openPageCanvas(draftPage.journalId, existingPage.id)
        advanceUntilIdle()

        assertTrue(vm.deferredEmptyQuickNotePageIds.isEmpty())
        assertEquals(listOf(draftPage.id), deletedPages.map { it.id })
    }

    @Test
    fun quickNoteEmptyExit_deferredInterruptByBackToSpaceOrSwitchJournal_forcesImmediateFlush() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draft1 = samplePage(vm, "p_draft_to_space", journalId = "j_a", pageIndex = 1)
        val draft2 = samplePage(vm, "p_draft_switch_journal", journalId = "j_a", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()
        var createIdx = 0

        vm.pageCreator = {
            if (createIdx++ == 0) draft1 else draft2
        }
        vm.pageLoader = { id ->
            when (id) {
                draft1.id -> draft1
                draft2.id -> draft2
                else -> null
            }
        }
        vm.canvasPageOrderLoader = { listOf("p_keep", draft1.id) }
        vm.silentPageDeleter = { deletedPages += it }

        // 1. Interrupt with backToSpace()
        vm.createQuickNotePage("j_a")
        advanceUntilIdle()
        vm.backToPages(deferEmptyQuickNoteCleanup = true)
        advanceUntilIdle()
        assertTrue(deletedPages.isEmpty())

        vm.backToSpace()
        advanceUntilIdle()
        assertEquals(listOf(draft1.id), deletedPages.map { it.id })

        // 2. Interrupt with openJournalPages() (switching notebook)
        vm.createQuickNotePage("j_a")
        advanceUntilIdle()
        vm.backToPages(deferEmptyQuickNoteCleanup = true)
        advanceUntilIdle()
        assertEquals(listOf(draft1.id), deletedPages.map { it.id })

        vm.openJournalPages("j_b")
        advanceUntilIdle()
        assertEquals(listOf(draft1.id, draft2.id), deletedPages.map { it.id })
    }

    @Test
    fun quickNoteEmptyExit_deferredInterruptBySecondQuickNote_flushesOldDraftBeforeCreatingNew() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draft1 = samplePage(vm, "p_draft_q1", pageIndex = 1)
        val draft2 = samplePage(vm, "p_draft_q2", pageIndex = 1)
        val events = mutableListOf<String>()
        var createCount = 0

        vm.pageCreator = {
            if (createCount++ == 0) {
                events += "create:${draft1.id}"
                draft1
            } else {
                events += "create:${draft2.id}"
                draft2
            }
        }
        vm.pageLoader = { id ->
            when (id) {
                draft1.id -> draft1
                draft2.id -> draft2
                else -> null
            }
        }
        vm.canvasPageOrderLoader = { listOf("p_existing", draft1.id) }
        vm.silentPageDeleter = { page -> events += "delete:${page.id}" }

        vm.createQuickNotePage(draft1.journalId)
        advanceUntilIdle()
        vm.backToPages(deferEmptyQuickNoteCleanup = true)
        advanceUntilIdle()
        assertEquals(listOf("create:${draft1.id}"), events)

        // User immediately taps quick note again before 3D zoom-out settles
        vm.createQuickNotePage(draft1.journalId)
        advanceUntilIdle()

        assertEquals(
            listOf("create:${draft1.id}", "delete:${draft1.id}", "create:${draft2.id}"),
            events
        )
        assertEquals(draft2.id, vm.pendingQuickNotePageId)
        assertTrue(vm.deferredEmptyQuickNotePageIds.isEmpty())
    }

    @Test
    fun quickNoteEditedWithStroke_deferredBackToPagesAndFlush_stillPreservesPage() = runTest(testDispatcher) {
        val vm = createViewModel()
        val draftPage = samplePage(vm, "p_draft_edited_deferred", pageIndex = 1)
        val deletedPages = mutableListOf<PageEntity>()

        vm.pageCreator = { draftPage }
        vm.pageLoader = { id -> if (id == draftPage.id) draftPage else null }
        vm.canvasPageOrderLoader = { listOf(draftPage.id) }
        vm.silentPageDeleter = { deletedPages += it }

        vm.createQuickNotePage(draftPage.journalId)
        advanceUntilIdle()

        vm.addStroke(sampleStroke())
        vm.backToPages(deferEmptyQuickNoteCleanup = true)
        advanceUntilIdle()
        vm.flushDeferredQuickNoteDraftCleanup()
        advanceUntilIdle()

        assertTrue("Edited quick note page must never be staged or deleted", deletedPages.isEmpty())
        assertTrue(vm.deferredEmptyQuickNotePageIds.isEmpty())
    }
}
