package com.example.data.local

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.ui.InkPaperViewModel
import com.example.ui.SnackbarEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrossJournalMovePageTest {

    private lateinit var app: Application
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository
    private var fakeClockMs = 10_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(app, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(app)
        repo = InkPaperRepository(
            context = app,
            dao = dao,
            preferences = prefs,
            database = db,
            clock = { fakeClockMs }
        )
        runBlocking {
            prefs.clearLastLocationForTest()
        }
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun seedJournal(id: String, title: String, deletedAt: Long? = null): JournalEntity {
        val journal = JournalEntity(
            id = id,
            title = title,
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1_000L,
            updatedAt = 1_000L,
            deletedAt = deletedAt
        )
        dao.upsertJournal(journal)
        return journal
    }

    private suspend fun seedPages(journalId: String, indices: List<Int>): List<PageEntity> {
        val pages = indices.mapIndexed { order, rawIndex ->
            PageEntity(
                id = "${journalId}_p_$order",
                journalId = journalId,
                pageIndex = rawIndex,
                title = "第 ${order + 1} 页",
                paperTemplate = PaperTemplate.ISOMETRIC.name,
                paperGrainEnabled = true,
                contentJson = repo.serializePageContent(PageContent(pageBackgroundArgb = 0xFF334455L)),
                updatedAt = 1_000L + order
            )
        }
        dao.insertPages(pages)
        return pages
    }

    @Test
    fun movePageToJournalById_compactsBothJournalsAndRefreshesTimestampsAndMemoryState() = runBlocking {
        seedJournal("j_src", "灵感素描本")
        seedJournal("j_dst", "旅行手帐")
        val srcPages = seedPages("j_src", listOf(0, 1, 2))
        // Intentionally seed target journal with a non-compact index gap (0, 3)
        val dstPages = seedPages("j_dst", listOf(0, 3))

        prefs.saveJournalLastPageIndex("j_src", 2)
        prefs.saveLastLocation("j_src", srcPages[1].id)

        fakeClockMs = 55_000L
        val moved = repo.movePageToJournal(srcPages[1].id, "j_dst")
        assertTrue(moved)

        val srcAfter = dao.getPagesForJournalOnce("j_src")
        val dstAfter = dao.getPagesForJournalOnce("j_dst")
        assertEquals(listOf(srcPages[0].id, srcPages[2].id), srcAfter.map { it.id })
        assertEquals(listOf(0, 1), srcAfter.map { it.pageIndex })

        assertEquals(listOf(dstPages[0].id, dstPages[1].id, srcPages[1].id), dstAfter.map { it.id })
        assertEquals(listOf(0, 1, 2), dstAfter.map { it.pageIndex })
        assertEquals(0xFF334455L, repo.parsePageContent(dstAfter.last().contentJson).pageBackgroundArgb)

        assertEquals(55_000L, dao.getJournalById("j_src")?.updatedAt)
        assertEquals(55_000L, dao.getJournalById("j_dst")?.updatedAt)

        val remembered = prefs.getJournalLastPageIndices()
        assertEquals("Source remembered page index should be clamped to last remaining page", 1, remembered["j_src"])
        assertEquals("Target remembered page index should point to newly moved page", 2, remembered["j_dst"])
        assertEquals("j_dst" to srcPages[1].id, prefs.getLastLocation())
    }

    @Test
    fun movePageToJournalById_movingOnlyPageCreatesReplacementAndKeepsSourceNonEmpty() = runBlocking {
        seedJournal("j_single", "单页本")
        seedJournal("j_target", "归档本")
        val onlyPage = seedPages("j_single", listOf(0)).single()
        seedPages("j_target", listOf(0))

        val moved = repo.movePageToJournal(onlyPage.id, "j_target")
        assertTrue(moved)

        val srcAfter = dao.getPagesForJournalOnce("j_single")
        assertEquals(1, srcAfter.size)
        assertTrue(srcAfter.single().id != onlyPage.id)
        assertEquals(0, srcAfter.single().pageIndex)

        val dstAfter = dao.getPagesForJournalOnce("j_target")
        assertEquals(2, dstAfter.size)
        assertEquals(onlyPage.id, dstAfter.last().id)
        assertEquals(listOf(0, 1), dstAfter.map { it.pageIndex })
    }

    @Test
    fun movePageToJournalById_returnsFalseForInvalidPageSameJournalOrTrashedTarget() = runBlocking {
        seedJournal("j_a", "画册 A")
        seedJournal("j_trash", "废纸篓画册", deletedAt = 2_000L)
        val page = seedPages("j_a", listOf(0)).single()

        assertFalse(repo.movePageToJournal("missing_page", "j_a"))
        assertFalse(repo.movePageToJournal(page.id, "j_a"))
        assertFalse(repo.movePageToJournal(page.id, "j_trash"))
        assertFalse(repo.movePageToJournal(page.id, "missing_journal"))
    }

    @Test
    fun viewModelMovePageToJournal_flushesPendingDebouncedSaveBeforeMovingAndEmitsSnackbar() = runBlocking {
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Unconfined)
        val j1 = vm.repository.createJournal("画册甲", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val j2 = vm.repository.createJournal("画册乙", "BUILTIN", "cloth_sage", PaperTemplate.PLANNER)
        val p1 = vm.repository.getPagesOnce(j1.id).first()

        vm.openPageCanvas(j1.id, p1.id)
        withTimeout(3_000L) {
            while (vm.isPageLoading.value) {
                kotlinx.coroutines.delay(10)
            }
        }

        // Queue a debounced stroke edit (not yet flushed to Room)
        val stroke = CanvasStroke(
            id = "s_unsaved",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(StrokePoint(0.2f, 0.2f), StrokePoint(0.5f, 0.5f))
        )
        vm.addStroke(stroke)

        val snackbars = mutableListOf<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        vm.movePageToJournal(p1.id, j2.id)

        withTimeout(3_000L) {
            while (snackbars.isEmpty()) {
                kotlinx.coroutines.delay(15)
            }
        }
        collectJob.cancel()

        val movedEntity = vm.repository.getPageOnce(p1.id)
        assertNotNull(movedEntity)
        assertEquals(j2.id, movedEntity!!.journalId)
        val persistedContent = vm.repository.parsePageContent(movedEntity.contentJson)
        assertEquals(
            "Pending debounced stroke must be flushed before moving page across journals",
            listOf("s_unsaved"),
            persistedContent.strokes.map { it.id }
        )
        assertTrue(snackbars.last().message.contains("画册乙"))
    }

    @Test
    fun viewModelMovePagesToJournalByIds_flushesPendingSaveAndMovesBatchWithoutUiPageList() = runBlocking {
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Unconfined)
        val j1 = vm.repository.createJournal("源画册", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val j2 = vm.repository.createJournal("目标画册", "BUILTIN", "cloth_sage", PaperTemplate.PLANNER)
        val p1 = vm.repository.getPagesOnce(j1.id).first()
        val p2 = vm.repository.createPage(j1.id)

        vm.openPageCanvas(j1.id, p1.id)
        withTimeout(3_000L) {
            while (vm.isPageLoading.value) {
                kotlinx.coroutines.delay(10)
            }
        }
        vm.addStroke(
            CanvasStroke(
                id = "batch_unsaved",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 4f,
                points = listOf(StrokePoint(0.2f, 0.2f), StrokePoint(0.4f, 0.4f))
            )
        )

        val snackbars = mutableListOf<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        val invalidatedCovers = mutableListOf<String>()
        var renderRequested = 0
        com.example.dispatchCrossJournalPagesDropped(
            viewModel = vm,
            sourceJournalId = j1.id,
            pageIds = listOf(p1.id, p2.id),
            targetJournalId = j2.id,
            invalidateCover = { invalidatedCovers.add(it) },
            requestRender = { renderRequested++ }
        )

        withTimeout(3_000L) {
            while (snackbars.isEmpty()) {
                kotlinx.coroutines.delay(15)
            }
        }
        collectJob.cancel()

        assertEquals(listOf(j1.id, j2.id), invalidatedCovers)
        assertEquals(1, renderRequested)
        assertEquals(j2.id, vm.repository.getPageOnce(p1.id)?.journalId)
        assertEquals(j2.id, vm.repository.getPageOnce(p2.id)?.journalId)
        val persisted = vm.repository.parsePageContent(vm.repository.getPageOnce(p1.id)!!.contentJson)
        assertEquals(listOf("batch_unsaved"), persisted.strokes.map { it.id })
        assertTrue(snackbars.last().message.contains("已将 2 张画页移动至《目标画册》"))
    }

    @Test
    fun viewModelMovePageAndBatchByIds_emitExplicitSnackbarOnInvalidOrSameJournal() = runBlocking {
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Unconfined)
        val j1 = vm.repository.createJournal("唯一画册", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val p1 = vm.repository.getPagesOnce(j1.id).first()

        val snackbars = mutableListOf<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        // 1. Missing target journal
        vm.movePageToJournal(p1.id, "non_existent_journal")
        withTimeout(3_000L) {
            while (snackbars.size < 1) kotlinx.coroutines.delay(10)
        }
        assertTrue(snackbars.last().message.contains("目标画册不存在"))

        // 2. Missing source page
        vm.movePagesToJournalByIds(listOf("missing_page_1", "missing_page_2"), j1.id)
        withTimeout(3_000L) {
            while (snackbars.size < 2) kotlinx.coroutines.delay(10)
        }
        assertTrue(snackbars.last().message.contains("未找到对应画页"))

        // 3. Same journal
        vm.movePagesToJournalByIds(listOf(p1.id), j1.id)
        withTimeout(3_000L) {
            while (snackbars.size < 3) kotlinx.coroutines.delay(10)
        }
        assertTrue(snackbars.last().message.contains("已在《唯一画册》中"))

        collectJob.cancel()
    }

    @Test
    fun movePagesFromMultipleSources_mergesAllPreferenceUpdatesIntoSingleDataStoreEdit() = runBlocking {
        val tempFile = File(app.cacheDir, "cross_move_prefs_${UUID.randomUUID()}.preferences_pb")
        val delegate = PreferenceDataStoreFactory.create(produceFile = { tempFile })
        val updateCount = AtomicInteger(0)
        val countingDataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> get() = delegate.data
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                updateCount.incrementAndGet()
                return delegate.updateData(transform)
            }
        }
        val isolatedPrefs = PreferencesRepository(app).apply {
            dataStoreOverrideForTest = countingDataStore
        }
        val isolatedRepo = InkPaperRepository(
            context = app,
            dao = dao,
            preferences = isolatedPrefs,
            database = db,
            clock = { fakeClockMs }
        )

        try {
            seedJournal("j_src_1", "源画册 1")
            seedJournal("j_src_2", "源画册 2")
            seedJournal("j_src_3", "源画册 3")
            seedJournal("j_dst", "目标画册")
            val s1 = seedPages("j_src_1", listOf(0, 1, 2))
            val s2 = seedPages("j_src_2", listOf(0, 1, 2))
            val s3 = seedPages("j_src_3", listOf(0, 1))
            seedPages("j_dst", listOf(0, 1))

            isolatedPrefs.saveJournalLastPageIndex("j_src_1", 2)
            isolatedPrefs.saveJournalLastPageIndex("j_src_2", 2)
            isolatedPrefs.saveJournalLastPageIndex("j_src_3", 1)
            isolatedPrefs.saveLastLocation("j_src_2", s2[1].id)

            updateCount.set(0)
            val pagesToMove = listOf(
                PageJournalProjection(s1[0].id, "j_src_1"),
                PageJournalProjection(s1[2].id, "j_src_1"),
                PageJournalProjection(s2[1].id, "j_src_2"),
                PageJournalProjection(s2[2].id, "j_src_2"),
                PageJournalProjection(s3[0].id, "j_src_3"),
                PageJournalProjection(s3[1].id, "j_src_3")
            )
            val moveResult = isolatedRepo.movePageProjectionsToJournalInternal(pagesToMove, "j_dst")
            assertNotNull(moveResult)
            assertEquals(6, moveResult!!.movedPageIds.size)

            assertEquals(
                "Cross-journal move across 3 sources must perform at most 1 DataStore edit",
                1,
                updateCount.get()
            )

            val remembered = isolatedPrefs.getJournalLastPageIndices()
            assertEquals(0, remembered["j_src_1"])
            assertEquals(0, remembered["j_src_2"])
            assertEquals(0, remembered["j_src_3"])
            assertEquals(2, remembered["j_dst"])
            assertEquals("j_dst" to s2[1].id, isolatedPrefs.getLastLocation())
        } finally {
            tempFile.delete()
        }
    }
}
