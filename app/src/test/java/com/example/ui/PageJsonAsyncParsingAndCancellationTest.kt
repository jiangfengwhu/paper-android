package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InkPaperDatabase
import com.example.data.local.InkPaperRepository
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.ExportEngine
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PageJsonAsyncParsingAndCancellationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val mainTestDispatcher = StandardTestDispatcher()
    private lateinit var application: Application
    private lateinit var parseExecutor: java.util.concurrent.ExecutorService
    private lateinit var dedicatedParseDispatcher: CoroutineDispatcher
    private val parseThreadPrefix = "inkpaper-parse-worker"

    @Before
    fun setUp() {
        Dispatchers.setMain(mainTestDispatcher)
        application = ApplicationProvider.getApplicationContext()
        val threadIdx = AtomicInteger(0)
        parseExecutor = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "$parseThreadPrefix-${threadIdx.incrementAndGet()}").apply {
                isDaemon = true
            }
        }
        dedicatedParseDispatcher = parseExecutor.asCoroutineDispatcher()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        parseExecutor.shutdownNow()
    }

    private class RecordingDispatcher(
        private val delegate: CoroutineDispatcher
    ) : CoroutineDispatcher() {
        val dispatchCount = AtomicInteger(0)
        val executedThreadNames = CopyOnWriteArrayList<String>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatchCount.incrementAndGet()
            delegate.dispatch(context) {
                executedThreadNames += Thread.currentThread().name
                block.run()
            }
        }
    }

    private fun pumpUntil(timeoutMs: Long = 5_000, predicate: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                mainTestDispatcher.scheduler.runCurrent()
                Thread.sleep(5)
            }
        }
    }

    private fun sampleStroke(id: String, pointCount: Int = 4): CanvasStroke {
        val points = List(pointCount) { i ->
            val t = i.toFloat() / (pointCount.coerceAtLeast(2) - 1)
            StrokePoint(0.1f + 0.7f * t, 0.2f + 0.5f * t, 0.5f, i * 2f)
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = points
        )
    }

    private fun sampleJournal(id: String = "j_async"): JournalEntity = JournalEntity(
        id = id,
        title = "异步解析测试手账",
        coverType = "BUILTIN",
        coverValue = "cloth_espresso",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = 1000L,
        updatedAt = 2000L
    )

    private fun samplePage(
        id: String,
        contentJson: String,
        index: Int = 0,
        journalId: String = "j_async"
    ): PageEntity = PageEntity(
        id = id,
        journalId = journalId,
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        paperGrainEnabled = true,
        contentJson = contentJson,
        updatedAt = 2000L + index
    )

    @Test
    fun repositoryParseAsync_runsOnInjectedDispatcherAndMatchesSyncForValidAndMalformedJson() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(application, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val recordingDispatcher = RecordingDispatcher(dedicatedParseDispatcher)
        val repo = InkPaperRepository(
            context = application as Context,
            dao = db.dao(),
            preferences = PreferencesRepository(application),
            database = db,
            parseDispatcher = recordingDispatcher
        )

        try {
            val expectedContent = PageContent(
                strokes = listOf(sampleStroke("s1"), sampleStroke("s2")),
                pageBackgroundArgb = 0xFFFFF4D6L
            )
            val validJson = repo.serializePageContent(expectedContent)
            val malformedJson = "{broken-json:::"
            val emptyJson = ""

            val callerThreadName = Thread.currentThread().name

            val asyncValid = repo.parsePageContentAsync(validJson)
            val asyncMalformed = repo.parsePageContentAsync(malformedJson)
            val asyncEmpty = repo.parsePageContentAsync(emptyJson)

            assertEquals(repo.parsePageContent(validJson), asyncValid)
            assertEquals(expectedContent, asyncValid)
            assertEquals(repo.parsePageContent(malformedJson), asyncMalformed)
            assertEquals(PageContent(), asyncMalformed)
            assertEquals(repo.parsePageContent(emptyJson), asyncEmpty)
            assertEquals(PageContent(), asyncEmpty)

            val pages = listOf(
                samplePage("p1", validJson, index = 0),
                samplePage("p2", malformedJson, index = 1),
                samplePage("p3", emptyJson, index = 2)
            )
            val batchResult = repo.parsePagesContentAsync(pages)
            assertEquals(3, batchResult.size)
            assertEquals("p1", batchResult[0].first.id)
            assertEquals(expectedContent, batchResult[0].second)
            assertEquals("p2", batchResult[1].first.id)
            assertEquals(PageContent(), batchResult[1].second)
            assertEquals("p3", batchResult[2].first.id)
            assertEquals(PageContent(), batchResult[2].second)

            // 3 single calls + 1 batch call = 4 dispatcher invocations, all on parse worker thread
            assertEquals(4, recordingDispatcher.dispatchCount.get())
            assertTrue(
                "Expected all parses to run on $parseThreadPrefix, got ${recordingDispatcher.executedThreadNames}",
                recordingDispatcher.executedThreadNames.all {
                    it.startsWith(parseThreadPrefix) && it != callerThreadName
                }
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun openPageCanvas_setPageBackgroundTint_exportPageEntity_exportJournalPdf_parseOffMainThread() {
        val mainThreadName = Thread.currentThread().name
        val recordingDispatcher = RecordingDispatcher(dedicatedParseDispatcher)
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = recordingDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
            pageSaveDebounceMillis = 0L
        }

        val page1Content = PageContent(strokes = listOf(sampleStroke("s_p1")), pageBackgroundArgb = 0xFFFFF4D6L)
        val page2Content = PageContent(strokes = listOf(sampleStroke("s_p2")))
        val page1 = samplePage("p1", vm.repository.serializePageContent(page1Content), index = 0)
        val page2 = samplePage("p2", vm.repository.serializePageContent(page2Content), index = 1)

        vm.pageLoader = { id ->
            when (id) {
                "p1" -> page1
                "p2" -> page2
                else -> null
            }
        }

        // 1. openPageCanvas parses on parseDispatcher, never main thread
        vm.openPageCanvas("j_async", "p1")
        pumpUntil { vm.loadedPageId.value == "p1" }
        assertEquals(listOf("s_p1"), vm.livePageContent.value.strokes.map { it.id })
        assertEquals(1, recordingDispatcher.dispatchCount.get())

        // 2. setPageBackgroundTint for non-active page parses on parseDispatcher
        val savedTint = AtomicReference<PageContent?>(null)
        vm.pageContentSaver = { pageId, content ->
            if (pageId == "p2") savedTint.set(content)
        }
        vm.setPageBackgroundTint("p2", 0xFFE3F2FDL)
        pumpUntil { savedTint.get() != null }
        assertEquals(0xFFE3F2FDL, savedTint.get()?.pageBackgroundArgb)
        assertEquals(listOf("s_p2"), savedTint.get()?.strokes?.map { it.id })
        assertEquals(2, recordingDispatcher.dispatchCount.get())

        // 3. exportPageEntity for non-active / non-pending page parses on parseDispatcher
        val exportedSingle = AtomicReference<PageContent?>(null)
        vm.singlePageExporter = { _, content, _, _, _, _ ->
            exportedSingle.set(content)
            val out = File.createTempFile("async_single_", ".png").apply { deleteOnExit() }
            Result.success(ExportEngine.ExportFileResult(file = out))
        }
        vm.exportPageEntity(page2, asPng = true, transparentBackground = false)
        pumpUntil { exportedSingle.get() != null && vm.exportProgress.value == null }
        assertEquals(listOf("s_p2"), exportedSingle.get()?.strokes?.map { it.id })
        assertEquals(3, recordingDispatcher.dispatchCount.get())

        // 4. exportJournalPdf parses all pages in a single parseDispatcher dispatch
        val exportedPdfPages = AtomicReference<List<Pair<PageEntity, PageContent>>?>(null)
        vm.journalPagesLoader = { listOf(page1, page2) }
        vm.journalPdfExporter = { _, pages, _, _ ->
            exportedPdfPages.set(pages)
            val out = File.createTempFile("async_pdf_", ".pdf").apply { deleteOnExit() }
            Result.success(ExportEngine.ExportFileResult(file = out))
        }
        vm.exportJournalPdf(sampleJournal(), twoPageSpread = false)
        pumpUntil { exportedPdfPages.get() != null && vm.exportProgress.value == null }
        assertEquals(2, exportedPdfPages.get()?.size)
        assertEquals(listOf("s_p1"), exportedPdfPages.get()?.get(0)?.second?.strokes?.map { it.id })
        assertEquals(listOf("s_p2"), exportedPdfPages.get()?.get(1)?.second?.strokes?.map { it.id })
        assertEquals(4, recordingDispatcher.dispatchCount.get())

        // Assert every single parse ran off the main thread on the dedicated parse worker
        assertEquals(4, recordingDispatcher.executedThreadNames.size)
        assertTrue(
            "Expected all 4 UI paths to parse off main thread ($mainThreadName), got ${recordingDispatcher.executedThreadNames}",
            recordingDispatcher.executedThreadNames.all {
                it.startsWith(parseThreadPrefix) && it != mainThreadName
            }
        )
    }

    @Test
    fun overlappingOpenPageCanvas_cancelsEarlierSlowParseAndNeverOverwritesLiveContent() {
        val firstParseStarted = CountDownLatch(1)
        val allowFirstParseToFinish = CountDownLatch(1)
        val parseInvocation = AtomicInteger(0)

        val gatedParseDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val callNumber = parseInvocation.incrementAndGet()
                dedicatedParseDispatcher.dispatch(context) {
                    if (callNumber == 1) {
                        firstParseStarted.countDown()
                        allowFirstParseToFinish.await(5, TimeUnit.SECONDS)
                    }
                    block.run()
                }
            }
        }

        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = gatedParseDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
        }

        val slowPage = samplePage("p_slow", vm.repository.serializePageContent(PageContent(strokes = listOf(sampleStroke("s_slow")))))
        val fastPage = samplePage("p_fast", vm.repository.serializePageContent(PageContent(strokes = listOf(sampleStroke("s_fast")))))

        vm.pageLoader = { id ->
            when (id) {
                "p_slow" -> slowPage
                "p_fast" -> fastPage
                else -> null
            }
        }

        // Start slow page load and wait until it is actively inside parsePageContentAsync
        vm.openPageCanvas("j_async", "p_slow")
        mainTestDispatcher.scheduler.runCurrent()
        assertTrue("First parse should have started on background thread", firstParseStarted.await(5, TimeUnit.SECONDS))

        // Rapidly switch to fast page while slow page is still parsing
        vm.openPageCanvas("j_async", "p_fast")
        pumpUntil { vm.loadedPageId.value == "p_fast" }
        assertEquals(listOf("s_fast"), vm.livePageContent.value.strokes.map { it.id })

        // Release slow parse and drain scheduler — stale result must be discarded
        allowFirstParseToFinish.countDown()
        Thread.sleep(50)
        mainTestDispatcher.scheduler.advanceUntilIdle()

        assertEquals("p_fast", vm.loadedPageId.value)
        assertEquals(listOf("s_fast"), vm.livePageContent.value.strokes.map { it.id })
    }

    @Test
    fun pagesHudOverlay_styleSheetParsesAsynchronouslyAndGuardsSelectionUntilLoaded() {
        val journal = sampleJournal()
        val targetSwatch = PageTintCatalog.swatches.first { it.first != null }
        val targetTintArgb = targetSwatch.first!!
        val targetLabel = targetSwatch.second
        val page = samplePage("p_style", """{"pageBackgroundArgb":$targetTintArgb}""")

        val parseGate = CompletableDeferred<PageContent>()
        val parseCalls = AtomicInteger(0)

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f
                    ),
                    journal = journal,
                    pages = listOf(page),
                    allJournals = listOf(journal),
                    settings = StudioSettings(),
                    parsePageContent = {
                        parseCalls.incrementAndGet()
                        parseGate.await()
                    },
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
                    onMovePagesToJournal = { _, _ -> },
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
            }
        }

        // Open page menu -> open paper style bottom sheet
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").performClick()
        composeRule.waitForIdle()

        // While async parse is still suspended, sheet is visible and no swatch checkmark is shown
        assertEquals(1, parseCalls.get())
        assertEquals(
            0,
            composeRule.onAllNodesWithContentDescription(targetLabel).fetchSemanticsNodes().size
        )

        // Complete async parse and verify selected tint checkmark appears
        parseGate.complete(PageContent(pageBackgroundArgb = targetTintArgb))
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(targetLabel).assertIsDisplayed()
    }

    @Test
    fun benchmark_twentyPagesWith200Strokes_mainThreadParseTimeNearZero() {
        val recordingDispatcher = RecordingDispatcher(dedicatedParseDispatcher)
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = recordingDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
        }

        val heavyStrokes = List(200) { idx -> sampleStroke("s_$idx", pointCount = 12) }
        val heavyJson = vm.repository.serializePageContent(PageContent(strokes = heavyStrokes))
        val heavyPages = List(20) { idx -> samplePage("p_heavy_$idx", heavyJson, index = idx) }

        // Baseline: synchronous main-thread parsing of 20 pages x 200 strokes
        val syncStartNs = System.nanoTime()
        val syncParsed = heavyPages.map { it to vm.repository.parsePageContent(it.contentJson) }
        val syncElapsedMs = (System.nanoTime() - syncStartNs) / 1_000_000.0
        assertEquals(20, syncParsed.size)
        assertTrue("Sync baseline should take measurable time, got ${syncElapsedMs}ms", syncElapsedMs > 0.0)

        // Offloaded: exportJournalPdf & openPageCanvas dispatch parsing to parseDispatcher
        val exported = AtomicReference<List<Pair<PageEntity, PageContent>>?>(null)
        vm.journalPagesLoader = { heavyPages }
        vm.journalPdfExporter = { _, pages, _, _ ->
            exported.set(pages)
            val out = File.createTempFile("bench_pdf_", ".pdf").apply { deleteOnExit() }
            Result.success(ExportEngine.ExportFileResult(file = out))
        }
        vm.pageLoader = { heavyPages.first() }

        val mainThreadName = Thread.currentThread().name

        val openCallStartNs = System.nanoTime()
        vm.openPageCanvas("j_async", heavyPages.first().id)
        val openCallMainMs = (System.nanoTime() - openCallStartNs) / 1_000_000.0
        pumpUntil { vm.loadedPageId.value == heavyPages.first().id }
        assertEquals(200, vm.livePageContent.value.strokes.size)

        val pdfCallStartNs = System.nanoTime()
        vm.exportJournalPdf(sampleJournal(), twoPageSpread = false)
        val pdfCallMainMs = (System.nanoTime() - pdfCallStartNs) / 1_000_000.0
        pumpUntil { exported.get() != null && vm.exportProgress.value == null }
        assertEquals(20, exported.get()?.size)
        assertEquals(200, exported.get()?.last()?.second?.strokes?.size)

        assertTrue(
            "All heavy JSON parsing must run off main thread ($mainThreadName)",
            recordingDispatcher.executedThreadNames.isNotEmpty() &&
                recordingDispatcher.executedThreadNames.all { it != mainThreadName }
        )
        assertNotEquals(0, recordingDispatcher.dispatchCount.get())
        assertTrue(
            "Main-thread openPageCanvas initiation should stay near 0ms (got ${openCallMainMs}ms)",
            openCallMainMs < 50.0
        )
        assertTrue(
            "Main-thread exportJournalPdf initiation should stay near 0ms (got ${pdfCallMainMs}ms)",
            pdfCallMainMs < 50.0
        )
    }
}
