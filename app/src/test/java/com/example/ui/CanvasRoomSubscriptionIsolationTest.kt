package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InkPaperDatabase
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.ExportEngine
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CanvasRoomSubscriptionIsolationTest {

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
        }
    }

    private fun sampleStroke(id: String): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.FOUNTAIN_PEN.name,
        colorArgb = 0xFF1F1C19L,
        baseSize = 4f,
        points = listOf(
            StrokePoint(0.1f, 0.2f, 0.5f, 0f),
            StrokePoint(0.3f, 0.4f, 0.6f, 0f)
        )
    )

    @Test
    fun enteringCanvas_cancelsRoomSubscriptionsAndRetainsSnapshot_debouncedSavesCauseZeroRequeries_exitingResumesFreshData() =
        runTest(testDispatcher) {
            val vm = createViewModel().apply {
                pageSaveDebounceMillis = 350L
            }
            val journal = vm.repository.createJournal(
                title = "订阅隔离测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page1 = vm.repository.getPagesOnce(journal.id).first()
            val page2 = vm.repository.createPage(journal.id)

            val activeCountsSub = AtomicInteger(0)
            val activePagesSub = AtomicInteger(0)
            val activeSinglePageSub = AtomicInteger(0)
            val countsEmissions = AtomicInteger(0)
            val pagesEmissions = AtomicInteger(0)
            val singlePageEmissions = AtomicInteger(0)

            vm.journalPageCountsSource = {
                vm.repository.journalPageCounts
                    .map { list -> list.associate { it.journalId to it.pageCount } }
                    .onStart { activeCountsSub.incrementAndGet() }
                    .onCompletion { activeCountsSub.decrementAndGet() }
                    .onEach { countsEmissions.incrementAndGet() }
            }
            vm.targetJournalPagesSource = { jId ->
                vm.repository.observePages(jId)
                    .onStart { activePagesSub.incrementAndGet() }
                    .onCompletion { activePagesSub.decrementAndGet() }
                    .onEach { pagesEmissions.incrementAndGet() }
            }
            vm.activePageSource = { pId ->
                vm.repository.observePage(pId)
                    .onStart { activeSinglePageSub.incrementAndGet() }
                    .onCompletion { activeSinglePageSub.decrementAndGet() }
                    .onEach { singlePageEmissions.incrementAndGet() }
            }

            val countsJob = backgroundScope.launch { vm.journalPageCounts.collect {} }
            val pagesJob = backgroundScope.launch { vm.targetJournalPages.collect {} }
            val singlePageJob = backgroundScope.launch { vm.activePageEntity.collect {} }

            // In Space tier with focused shelf journal, Room flows must remain actively subscribed (frame-0 preload)
            vm.setFocusedShelfJournalId(journal.id)
            runCurrent()
            val deadline = System.currentTimeMillis() + 3_000L
            while ((vm.targetJournalPages.value.size < 2 || vm.journalPageCounts.value[journal.id] != 2) &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(20)
                runCurrent()
            }
            assertEquals("Space tier must observe focused journal pages", 2, vm.targetJournalPages.value.size)
            assertEquals("Space tier must observe journal page counts", 2, vm.journalPageCounts.value[journal.id])
            assertEquals(1, activeCountsSub.get())
            assertEquals(1, activePagesSub.get())

            // Enter Canvas tier: Room subscriptions must cancel immediately while retaining last valid snapshot
            vm.openPageCanvas(journal.id, page1.id)
            advanceUntilIdle()
            val canvasReadyDeadline = System.currentTimeMillis() + 3_000L
            while ((vm.loadedPageId.value != page1.id || activeCountsSub.get() != 0 || activePagesSub.get() != 0) &&
                System.currentTimeMillis() < canvasReadyDeadline
            ) {
                Thread.sleep(20)
                advanceUntilIdle()
            }

            assertEquals("journalPageCounts Room observer must cancel in Canvas tier", 0, activeCountsSub.get())
            assertEquals("targetJournalPages Room observer must cancel in Canvas tier", 0, activePagesSub.get())
            assertEquals("activePageEntity Room observer must not subscribe in Canvas tier", 0, activeSinglePageSub.get())
            assertEquals("Last valid targetJournalPages snapshot must be retained", 2, vm.targetJournalPages.value.size)
            assertEquals("Last valid journalPageCounts snapshot must be retained", 2, vm.journalPageCounts.value[journal.id])
            assertEquals("1 / 2", vm.canvasPageOrder.value.pageIndexLabel)
            assertEquals(page1.id, vm.activePageMetadata.value?.id)

            val countsBeforeSaves = countsEmissions.get()
            val pagesBeforeSaves = pagesEmissions.get()
            val singleBeforeSaves = singlePageEmissions.get()

            // Trigger multiple 350ms debounced saves directly to Room pages table
            repeat(3) { idx ->
                vm.addStroke(sampleStroke("s_canvas_$idx"))
                advanceTimeBy(400L)
                runCurrent()
            }
            vm.flushPendingPageSaveAndAwait()
            Thread.sleep(100)
            advanceUntilIdle()

            assertEquals("Debounced saves in Canvas must trigger 0 journalPageCounts requeries", 0, countsEmissions.get() - countsBeforeSaves)
            assertEquals("Debounced saves in Canvas must trigger 0 targetJournalPages requeries", 0, pagesEmissions.get() - pagesBeforeSaves)
            assertEquals("Debounced saves in Canvas must trigger 0 activePageEntity requeries", 0, singlePageEmissions.get() - singleBeforeSaves)

            // Exit Canvas to Pages tier: Room subscriptions must immediately resume and reflect latest persisted strokes
            vm.backToPages()
            advanceUntilIdle()
            val resumeDeadline = System.currentTimeMillis() + 3_000L
            while ((activeCountsSub.get() != 1 ||
                    activePagesSub.get() != 1 ||
                    vm.targetJournalPages.value.firstOrNull { it.id == page1.id }
                        ?.contentJson?.contains("s_canvas_2") != true) &&
                System.currentTimeMillis() < resumeDeadline
            ) {
                Thread.sleep(20)
                advanceUntilIdle()
            }

            assertEquals("Exiting Canvas must resume journalPageCounts observer", 1, activeCountsSub.get())
            assertEquals("Exiting Canvas must resume targetJournalPages observer", 1, activePagesSub.get())
            assertNull("Exiting Canvas must clear activePageMetadata", vm.activePageMetadata.value)
            val refreshedPage1 = vm.targetJournalPages.value.firstOrNull { it.id == page1.id }
            assertNotNull(refreshedPage1)
            assertTrue(
                "Resumed targetJournalPages must contain latest persisted strokes",
                refreshedPage1!!.contentJson.contains("s_canvas_2")
            )

            // Return to Space tier: subscriptions stay active
            vm.backToSpace()
            advanceUntilIdle()
            assertEquals(1, activeCountsSub.get())
            assertEquals(1, activePagesSub.get())

            countsJob.cancel()
            pagesJob.cancel()
            singlePageJob.cancel()
            assertNotNull(page2)
        }

    private fun kotlinx.coroutines.test.TestScope.awaitCondition(
        timeoutMs: Long = 3_000L,
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        advanceUntilIdle()
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            advanceUntilIdle()
        }
    }

    @Test
    fun canvasTier_templateGrainAndUndoRedo_updatesActivePageMetadataAndPersistsToDb() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "模板纸纹测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()

        vm.openPageCanvas(journal.id, page.id)
        awaitCondition { vm.loadedPageId.value == page.id && !vm.isPageLoading.value }
        assertEquals(PaperTemplate.PURE_WHITE.name, vm.activePageMetadata.value?.paperTemplate)
        assertTrue(vm.activePageMetadata.value?.paperGrainEnabled == true)

        // Single-page template switch
        vm.applyPaperTemplate(page.id, PaperTemplate.DOT_GRID, applyToWholeJournal = false)
        awaitCondition { vm.activePageMetadata.value?.paperTemplate == PaperTemplate.DOT_GRID.name }
        assertEquals(PaperTemplate.DOT_GRID.name, vm.activePageMetadata.value?.paperTemplate)

        // Toggle grain off
        vm.togglePageGrain(page.id, false)
        awaitCondition { vm.activePageMetadata.value?.paperGrainEnabled == false }
        assertFalse(vm.activePageMetadata.value?.paperGrainEnabled == true)

        // Undo grain -> true
        assertTrue(vm.undo())
        awaitCondition { vm.activePageMetadata.value?.paperGrainEnabled == true }
        assertTrue(vm.activePageMetadata.value?.paperGrainEnabled == true)

        // Undo single-page template -> PURE_WHITE
        assertTrue(vm.undo())
        awaitCondition { vm.activePageMetadata.value?.paperTemplate == PaperTemplate.PURE_WHITE.name }
        assertEquals(PaperTemplate.PURE_WHITE.name, vm.activePageMetadata.value?.paperTemplate)

        // Redo single-page template -> DOT_GRID
        assertTrue(vm.redo())
        awaitCondition { vm.activePageMetadata.value?.paperTemplate == PaperTemplate.DOT_GRID.name }
        assertEquals(PaperTemplate.DOT_GRID.name, vm.activePageMetadata.value?.paperTemplate)

        // Whole-journal template switch -> CREAM_JOURNAL, then undo/redo
        vm.applyPaperTemplate(page.id, PaperTemplate.CREAM_JOURNAL, applyToWholeJournal = true)
        awaitCondition {
            vm.activePageMetadata.value?.paperTemplate == PaperTemplate.CREAM_JOURNAL.name &&
                kotlinx.coroutines.runBlocking { vm.repository.getPageOnce(page.id)?.paperTemplate } == PaperTemplate.CREAM_JOURNAL.name
        }
        assertEquals(PaperTemplate.CREAM_JOURNAL.name, vm.activePageMetadata.value?.paperTemplate)

        assertTrue(vm.undo())
        awaitCondition {
            vm.activePageMetadata.value?.paperTemplate == PaperTemplate.DOT_GRID.name &&
                kotlinx.coroutines.runBlocking { vm.repository.getPageOnce(page.id)?.paperTemplate } == PaperTemplate.DOT_GRID.name
        }
        assertEquals(PaperTemplate.DOT_GRID.name, vm.activePageMetadata.value?.paperTemplate)

        assertTrue(vm.redo())
        awaitCondition {
            vm.activePageMetadata.value?.paperTemplate == PaperTemplate.CREAM_JOURNAL.name &&
                kotlinx.coroutines.runBlocking { vm.repository.getPageOnce(page.id)?.paperTemplate } == PaperTemplate.CREAM_JOURNAL.name
        }
        assertEquals(PaperTemplate.CREAM_JOURNAL.name, vm.activePageMetadata.value?.paperTemplate)

        // Exit Canvas and verify DB matches
        vm.backToPages()
        advanceUntilIdle()
        awaitCondition {
            val p = kotlinx.coroutines.runBlocking { vm.repository.getPageOnce(page.id) }
            p?.paperTemplate == PaperTemplate.CREAM_JOURNAL.name && p.paperGrainEnabled
        }
        val persisted = vm.repository.getPageOnce(page.id)
        assertNotNull(persisted)
        assertEquals(PaperTemplate.CREAM_JOURNAL.name, persisted!!.paperTemplate)
        assertTrue(persisted.paperGrainEnabled)
    }

    @Test
    fun canvasTier_adjacentNavigationAutoCreatePageAndExportCurrentPage_usesInMemoryMetadataAndOrder() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val journal = vm.repository.createJournal(
                title = "翻页导出测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page1 = vm.repository.getPagesOnce(journal.id).first()
            val page2 = vm.repository.createPage(journal.id)

            val activePageObserveCalls = AtomicInteger(0)
            vm.activePageSource = { pId ->
                activePageObserveCalls.incrementAndGet()
                vm.repository.observePage(pId)
            }

            // Open page 1 directly without subscribing to targetJournalPages (tests one-shot order load)
            vm.openPageCanvas(journal.id, page1.id)
            awaitCondition {
                vm.loadedPageId.value == page1.id && vm.canvasPageOrder.value.pageIds.size == 2
            }
            assertEquals("1 / 2", vm.canvasPageOrder.value.pageIndexLabel)
            assertEquals(listOf(page1.id, page2.id), vm.canvasPageOrder.value.pageIds)

            // Flip forward to page 2
            vm.navigateToAdjacentPage(+1)
            awaitCondition { vm.loadedPageId.value == page2.id }
            assertEquals(AppTier.Canvas(journal.id, page2.id), vm.tier.value)
            assertEquals("2 / 2", vm.canvasPageOrder.value.pageIndexLabel)

            // Flip forward past last page -> auto-create page 3
            vm.navigateToAdjacentPage(+1)
            awaitCondition {
                vm.canvasPageOrder.value.pageIds.size == 3 &&
                    vm.loadedPageId.value == (vm.tier.value as? AppTier.Canvas)?.pageId
            }
            val page3Tier = vm.tier.value as AppTier.Canvas
            assertEquals(3, vm.canvasPageOrder.value.pageIds.size)
            assertEquals("3 / 3", vm.canvasPageOrder.value.pageIndexLabel)
            assertEquals(page3Tier.pageId, vm.activePageMetadata.value?.id)

            // Flip backward to page 2
            vm.navigateToAdjacentPage(-1)
            awaitCondition { vm.loadedPageId.value == page2.id }
            assertEquals(AppTier.Canvas(journal.id, page2.id), vm.tier.value)
            assertEquals("2 / 3", vm.canvasPageOrder.value.pageIndexLabel)

            // Modify template, grain, and add stroke, then exportCurrentPage using in-memory metadata
            vm.applyPaperTemplate(page2.id, PaperTemplate.RULED_LINES, applyToWholeJournal = false)
            vm.togglePageGrain(page2.id, false)
            vm.addStroke(sampleStroke("s_export_1"))
            awaitCondition {
                vm.activePageMetadata.value?.paperTemplate == PaperTemplate.RULED_LINES.name &&
                    vm.activePageMetadata.value?.paperGrainEnabled == false
            }

            var capturedTitle: String? = null
            var capturedTemplate: PaperTemplate? = null
            var capturedGrain: Boolean? = null
            var capturedStrokeIds: List<String> = emptyList()
            val outFile = File(application.cacheDir, "export_meta_test.png").apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }
            vm.singlePageExporter = { fileName, content, template, grainEnabled, _, _ ->
                capturedTitle = fileName
                capturedTemplate = template
                capturedGrain = grainEnabled
                capturedStrokeIds = content.strokes.map { it.id }
                Result.success(ExportEngine.ExportFileResult(file = outFile, failedPhotos = 0))
            }

            vm.exportCurrentPage(asPng = true, transparentBackground = false)
            awaitCondition { capturedTitle != null }

            assertNotNull("Export filename must be populated from ActivePageMetadata", capturedTitle)
            assertTrue("Export filename must include page title", capturedTitle!!.contains(page2.title))
            assertEquals(PaperTemplate.RULED_LINES, capturedTemplate)
            assertEquals(false, capturedGrain)
            assertEquals(listOf("s_export_1"), capturedStrokeIds)
            assertEquals("observePage must never be called during Canvas session", 0, activePageObserveCalls.get())
            outFile.delete()
        }
}
