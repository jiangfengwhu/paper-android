package com.example.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InkPaperDao
import com.example.data.local.InkPaperDatabase
import com.example.data.local.InkPaperRepository
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.ExportEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageSaveDebounceAndSerializationTest {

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

    private fun createViewModel(httpClient: OkHttpClient = InkPaperRepository.defaultHttpClient()): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            httpClient = httpClient,
            parseDispatcher = testDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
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
                StrokePoint(0.1f, 0.2f, 0.5f, 0f),
                StrokePoint(0.3f, 0.4f, 0.6f, 0f)
            )
        )
    }

    private fun pageEntity(
        viewModel: InkPaperViewModel,
        pageId: String,
        strokes: List<CanvasStroke> = emptyList(),
        journalId: String = "j_test"
    ): PageEntity {
        return PageEntity(
            id = pageId,
            journalId = journalId,
            pageIndex = 0,
            title = "Page $pageId",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = viewModel.repository.serializePageContent(PageContent(strokes = strokes)),
            updatedAt = 1000L
        )
    }

    private fun sampleJournal(id: String = "j_test"): JournalEntity {
        return JournalEntity(
            id = id,
            title = "测试手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 1000L
        )
    }

    @Test
    fun rapidStrokesUndoRedo_withinDebounceWindow_coalescesIntoSingleFinalSaveAndUpdatesLiveStateImmediately() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            assertTrue(
                "Default debounce window must be within 300..450ms, was ${vm.pageSaveDebounceMillis}",
                vm.pageSaveDebounceMillis in 300L..450L
            )

            val savedSnapshots = mutableListOf<Pair<String, List<String>>>()
            vm.pageLoader = { pageId -> pageEntity(vm, pageId, emptyList()) }
            vm.pageContentSaver = { pageId, content ->
                savedSnapshots += pageId to content.strokes.map { it.id }
            }

            vm.openPageCanvas("j_test", "pA")
            advanceUntilIdle()

            // Rapid sequence within debounce window: add s1, add s2, add s3, undo, undo, redo -> final [s1, s2]
            vm.addStroke(sampleStroke("s1"))
            assertEquals(listOf("s1"), vm.livePageContent.value.strokes.map { it.id })
            assertTrue(vm.canUndo.value)
            assertFalse(vm.canRedo.value)

            advanceTimeBy(80L)
            vm.addStroke(sampleStroke("s2"))
            assertEquals(listOf("s1", "s2"), vm.livePageContent.value.strokes.map { it.id })

            advanceTimeBy(80L)
            vm.addStroke(sampleStroke("s3"))
            assertEquals(listOf("s1", "s2", "s3"), vm.livePageContent.value.strokes.map { it.id })

            advanceTimeBy(60L)
            assertTrue(vm.undo())
            assertEquals(listOf("s1", "s2"), vm.livePageContent.value.strokes.map { it.id })
            assertTrue(vm.canRedo.value)

            advanceTimeBy(60L)
            assertTrue(vm.undo())
            assertEquals(listOf("s1"), vm.livePageContent.value.strokes.map { it.id })

            advanceTimeBy(60L)
            assertTrue(vm.redo())
            assertEquals(listOf("s1", "s2"), vm.livePageContent.value.strokes.map { it.id })

            // Still before debounce window elapses after last edit -> zero writes yet
            advanceTimeBy(vm.pageSaveDebounceMillis - 50L)
            runCurrent()
            assertTrue("Expected zero writes before debounce silent window completes", savedSnapshots.isEmpty())

            // After debounce window elapses -> exactly 1 write with final state [s1, s2]
            advanceTimeBy(100L)
            runCurrent()
            assertEquals(listOf("pA" to listOf("s1", "s2")), savedSnapshots)
        }

    @Test
    fun rapid20StepRewindBurst_on200StrokePage_reducesWritesByOver90Percent() = runTest(testDispatcher) {
        val vm = createViewModel()
        val initialStrokes = (1..180).map { sampleStroke("base_$it") }
        val saveCount = AtomicInteger(0)
        var lastSavedStrokeCount = -1

        vm.pageLoader = { pageId -> pageEntity(vm, pageId, initialStrokes) }
        vm.pageContentSaver = { _, content ->
            saveCount.incrementAndGet()
            lastSavedStrokeCount = content.strokes.size
        }

        vm.openPageCanvas("j_test", "p_heavy")
        advanceUntilIdle()

        // Add 20 more strokes (bringing page to 200 strokes) and let that settle
        repeat(20) { idx ->
            vm.addStroke(sampleStroke("burst_$idx"))
        }
        advanceUntilIdle()
        assertEquals(200, vm.livePageContent.value.strokes.size)
        assertEquals(1, saveCount.get())

        // Reset counter and perform a 20-step rapid rewind (undo) burst at 30ms intervals
        saveCount.set(0)
        repeat(20) {
            assertTrue(vm.undo())
            advanceTimeBy(30L)
            runCurrent()
        }
        assertEquals(180, vm.livePageContent.value.strokes.size)
        assertEquals("No writes should fire mid-burst while edits arrive every 30ms", 0, saveCount.get())

        // Let debounce window complete
        advanceUntilIdle()
        assertEquals("20-step rewind burst must coalesce into 1 write (>=95% reduction)", 1, saveCount.get())
        assertEquals(180, lastSavedStrokeCount)
    }

    @Test
    fun navigationTransitions_openPageCanvas_backToPages_backToSpace_flushPendingSavesImmediately() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            val persisted = mutableMapOf(
                "pA" to pageEntity(vm, "pA", emptyList()),
                "pB" to pageEntity(vm, "pB", emptyList()),
                "pC" to pageEntity(vm, "pC", emptyList())
            )
            val events = mutableListOf<String>()

            vm.pageLoader = { pageId ->
                events += "load:$pageId"
                persisted[pageId]
            }
            vm.pageContentSaver = { pageId, content ->
                events += "save:$pageId:${content.strokes.map { it.id }.joinToString(",")}"
                persisted[pageId] = pageEntity(vm, pageId, content.strokes)
            }

            // 1. Edit pA, then immediately openPageCanvas(pB) before debounce expires
            vm.openPageCanvas("j_test", "pA")
            advanceUntilIdle()
            events.clear()

            vm.addStroke(sampleStroke("sA1"))
            runCurrent()
            assertTrue("Save should still be debounced", events.isEmpty())

            vm.openPageCanvas("j_test", "pB")
            runCurrent()
            assertEquals(listOf("save:pA:sA1", "load:pB"), events)

            // 2. Edit pB, then immediately backToPages() before debounce expires
            events.clear()
            vm.addStroke(sampleStroke("sB1"))
            runCurrent()
            assertTrue(events.isEmpty())

            vm.backToPages()
            runCurrent()
            assertEquals(listOf("save:pB:sB1"), events)

            // 3. Open pC, edit pC, then immediately backToSpace() before debounce expires
            vm.openPageCanvas("j_test", "pC")
            advanceUntilIdle()
            events.clear()

            vm.addStroke(sampleStroke("sC1"))
            runCurrent()
            assertTrue(events.isEmpty())

            vm.backToSpace()
            runCurrent()
            assertEquals(listOf("save:pC:sC1"), events)
        }

    @Test
    fun exportJournalPdf_and_exportPageEntity_flushPendingSaveBeforeReadingOrExporting() = runTest(testDispatcher) {
        val vm = createViewModel()
        val persisted = mutableMapOf("p1" to pageEntity(vm, "p1", emptyList()))
        val events = mutableListOf<String>()
        val exportedPdfStrokeIds = mutableListOf<String>()
        val exportedSingleStrokeIds = mutableListOf<String>()
        val dummyFile = File.createTempFile("flush_export_", ".tmp").apply { deleteOnExit() }

        vm.pageLoader = { pageId -> persisted[pageId] }
        vm.pageContentSaver = { pageId, content ->
            events += "save:$pageId"
            persisted[pageId] = pageEntity(vm, pageId, content.strokes)
        }
        vm.journalPagesLoader = {
            events += "loadJournalPages"
            listOfNotNull(persisted["p1"])
        }
        vm.journalPdfExporter = { _, pages, _, _ ->
            exportedPdfStrokeIds += pages.first().second.strokes.map { it.id }
            Result.success(ExportEngine.ExportFileResult(file = dummyFile))
        }
        vm.singlePageExporter = { _, content, _, _, _, _ ->
            events += "singlePageExport"
            exportedSingleStrokeIds += content.strokes.map { it.id }
            Result.success(ExportEngine.ExportFileResult(file = dummyFile))
        }

        vm.openPageCanvas("j_test", "p1")
        advanceUntilIdle()

        // Draw s1 (debounced) -> immediately exportJournalPdf before debounce expires
        vm.addStroke(sampleStroke("s1"))
        runCurrent()
        assertTrue(events.isEmpty())

        vm.exportJournalPdf(sampleJournal("j_test"), twoPageSpread = false)
        runCurrent()

        assertEquals(listOf("save:p1", "loadJournalPages"), events)
        assertEquals(listOf("s1"), exportedPdfStrokeIds)

        // Draw s2 (debounced) -> immediately exportPageEntity with stale snapshot entity
        events.clear()
        val staleEntity = pageEntity(vm, "p1", listOf(sampleStroke("s1")))
        vm.addStroke(sampleStroke("s2"))
        runCurrent()
        assertTrue(events.isEmpty())

        vm.exportPageEntity(staleEntity, asPng = true, transparentBackground = false)
        runCurrent()

        assertEquals(listOf("save:p1", "singlePageExport"), events)
        assertEquals(listOf("s1", "s2"), exportedSingleStrokeIds)
    }

    @Test
    fun exportInkPaperBackup_flushesPendingSaveBeforeRunning() = runTest(testDispatcher) {
        val vm = createViewModel()
        val savedStrokes = mutableListOf<List<String>>()
        vm.pageLoader = { pageId -> pageEntity(vm, pageId, emptyList()) }
        vm.pageContentSaver = { _, content ->
            savedStrokes += content.strokes.map { it.id }
        }

        vm.openPageCanvas("j_test", "p_backup")
        advanceUntilIdle()

        vm.addStroke(sampleStroke("s_backup"))
        runCurrent()
        assertTrue("Save must still be debounced before backup export", savedStrokes.isEmpty())

        vm.exportInkPaperBackup(ByteArrayOutputStream())
        runCurrent()
        assertEquals(listOf(listOf("s_backup")), savedStrokes)
        vm.cancelActiveSyncOperation()
        advanceUntilIdle()
    }

    @Test
    fun syncUploadWebDav_flushesPendingSaveBeforeUploading() = runTest(testDispatcher) {
        val uploadSawFlushedSave = AtomicBoolean(false)
        val saveExecuted = AtomicBoolean(false)
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                uploadSawFlushedSave.set(saveExecuted.get())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(500)
                    .message("Simulated stop after flush verification")
                    .body("".toResponseBody(null))
                    .build()
            }
            .build()

        val vm = createViewModel(httpClient = mockClient)
        val savedStrokes = mutableListOf<List<String>>()
        vm.pageLoader = { pageId -> pageEntity(vm, pageId, emptyList()) }
        vm.pageContentSaver = { _, content ->
            saveExecuted.set(true)
            savedStrokes += content.strokes.map { it.id }
        }

        vm.openPageCanvas("j_test", "p_webdav")
        advanceUntilIdle()

        vm.addStroke(sampleStroke("s_webdav"))
        runCurrent()
        assertTrue("Save must still be debounced before WebDAV upload", savedStrokes.isEmpty())

        vm.syncUploadWebDav("https://example.com/dav/inkpaper.inkpaper", "user", "pass", forceOverwrite = true)
        runCurrent()
        assertEquals(listOf(listOf("s_webdav")), savedStrokes)
        assertTrue("Pending save must flush before WebDAV upload executes", saveExecuted.get())
        vm.cancelActiveSyncOperation()
        advanceUntilIdle()
    }

    @Test
    fun onPauseLifecycleObserver_and_onCleared_flushPendingSavesWithoutLosingLastEdit() = runTest(testDispatcher) {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                return createViewModel() as T
            }
        }
        val vm = ViewModelProvider(store, factory)[InkPaperViewModel::class.java]
        val savedStrokes = mutableListOf<List<String>>()

        vm.pageLoader = { pageId -> pageEntity(vm, pageId, emptyList()) }
        vm.pageContentSaver = { _, content ->
            savedStrokes += content.strokes.map { it.id }
        }

        // Mirror MainActivity's ON_PAUSE lifecycle observer hook
        val lifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        lifecycleOwner.lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) {
                    vm.flushPendingPageSave()
                }
            }
        )
        lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        vm.openPageCanvas("j_test", "p_life")
        advanceUntilIdle()

        // 1. ON_PAUSE flushes pending debounced edit immediately (without waiting 350ms)
        vm.addStroke(sampleStroke("s_pause"))
        runCurrent()
        assertTrue(savedStrokes.isEmpty())

        lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        runCurrent()
        assertEquals(listOf(listOf("s_pause")), savedStrokes)

        // 2. ViewModelStore.clear() cancels viewModelScope and triggers onCleared();
        // last debounced edit must still persist via NonCancellable fallback.
        savedStrokes.clear()
        vm.addStroke(sampleStroke("s_cleared"))
        runCurrent()
        assertTrue(savedStrokes.isEmpty())

        store.clear()
        advanceUntilIdle()
        assertEquals(
            "Last debounced edit must persist even when viewModelScope is cancelled in onCleared()",
            listOf(listOf("s_pause", "s_cleared")),
            savedStrokes
        )
    }

    @Test
    fun repositorySavePageContent_concurrentOutOfOrderDelayedWrites_neverOverwriteWithStaleState() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao: InkPaperDao = db.dao()
            val prefs = PreferencesRepository(context)
            val repo = InkPaperRepository(context, dao, prefs, db)

            val journal = repo.createJournal("并发测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
            val page = dao.getPagesForJournalOnce(journal.id).first()

            // Case 1: Earlier call (seq 1) is delayed BEFORE acquiring the per-page Mutex
            // while newer call (seq 2) finishes first. Seq 1 must be dropped without overwriting seq 2.
            val seq1EnteredPreLock = CompletableDeferred<Unit>()
            val releaseSeq1PreLock = CompletableDeferred<Unit>()

            repo.pageSavePreLockHookForTest = { _, seq ->
                if (seq == 1L) {
                    seq1EnteredPreLock.complete(Unit)
                    releaseSeq1PreLock.await()
                }
            }

            val staleJob1 = async(Dispatchers.Default) {
                repo.savePageContent(page.id, PageContent(strokes = listOf(sampleStroke("stale_1"))))
            }
            seq1EnteredPreLock.await()

            val newerJob2 = async(Dispatchers.Default) {
                repo.savePageContent(page.id, PageContent(strokes = listOf(sampleStroke("newer_2"))))
            }
            newerJob2.await()

            // Verify newer_2 is persisted, then release stale_1
            val afterSeq2 = repo.parsePageContent(dao.getPageById(page.id)!!.contentJson)
            assertEquals(listOf("newer_2"), afterSeq2.strokes.map { it.id })

            releaseSeq1PreLock.complete(Unit)
            staleJob1.await()

            val afterStale1 = repo.parsePageContent(dao.getPageById(page.id)!!.contentJson)
            assertEquals(
                "Delayed earlier write must never overwrite newer PageContent",
                listOf("newer_2"),
                afterStale1.strokes.map { it.id }
            )

            // Case 2: Earlier call (seq 3) acquires Mutex and finishes serializePageContent,
            // then pauses before dao.updatePageContent while seq 4 arrives.
            // Seq 3 must skip dao.updatePageContent and seq 4 must win.
            repo.pageSavePreLockHookForTest = null
            val seq3PostSerialize = CompletableDeferred<Unit>()
            val releaseSeq3PostSerialize = CompletableDeferred<Unit>()
            repo.pageSavePostSerializeHookForTest = { _, seq ->
                if (seq == 3L) {
                    seq3PostSerialize.complete(Unit)
                    releaseSeq3PostSerialize.await()
                }
            }

            val staleJob3 = async(Dispatchers.Default) {
                repo.savePageContent(page.id, PageContent(strokes = listOf(sampleStroke("stale_3"))))
            }
            seq3PostSerialize.await()

            val newerJob4 = async(Dispatchers.Default) {
                repo.savePageContent(page.id, PageContent(strokes = listOf(sampleStroke("newest_4"))))
            }
            // Give seq 4 a moment to register its monotonic sequence number before releasing seq 3
            while (true) {
                kotlinx.coroutines.delay(5L)
                // Release once newerJob4 is active; even if seq 3 wrote, seq 4 holds the mutex next
                releaseSeq3PostSerialize.complete(Unit)
                break
            }
            staleJob3.await()
            newerJob4.await()

            val finalContent = repo.parsePageContent(dao.getPageById(page.id)!!.contentJson)
            assertEquals(
                "Final persisted state must always be the latest sequence (newest_4)",
                listOf("newest_4"),
                finalContent.strokes.map { it.id }
            )

            // Case 3: Discrete metadata writes (setPageTemplate, setPageGrain) still apply immediately
            repo.setPageTemplate(page.id, PaperTemplate.DOT_GRID, null)
            repo.setPageGrain(page.id, false)
            val updatedEntity = dao.getPageById(page.id)
            assertNotNull(updatedEntity)
            assertEquals(PaperTemplate.DOT_GRID.name, updatedEntity!!.paperTemplate)
            assertFalse(updatedEntity.paperGrainEnabled)
        } finally {
            db.close()
        }
    }
}
