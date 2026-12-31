package com.example.data.local

import android.app.Application
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.ui.InkPaperViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.system.measureNanoTime

/**
 * Verifies lightweight metadata projection queries in [InkPaperDao], their integration in
 * [InkPaperRepository] and [InkPaperViewModel], SQL-level isolation from `contentJson` / `SELECT *`,
 * functional equivalence, and performance regression guards on a 120-page heavy-stroke library.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageMetadataProjectionBenchmarkTest {

    private lateinit var app: Application
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository
    private val executedSql = CopyOnWriteArrayList<String>()
    private val queryExecutor = Executors.newSingleThreadExecutor()
    private var fakeClockMs = 2_000_000_000_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        executedSql.clear()
        db = Room.inMemoryDatabaseBuilder(app, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                RoomDatabase.QueryCallback { sqlQuery, _ ->
                    executedSql.add(sqlQuery)
                },
                queryExecutor
            )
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
    }

    @After
    fun tearDown() {
        db.close()
        queryExecutor.shutdownNow()
        Dispatchers.resetMain()
    }

    private fun flushSqlLog() {
        queryExecutor.submit {}.get()
    }

    private fun clearSqlLog() {
        flushSqlLog()
        executedSql.clear()
    }

    private fun assertNoPageContentSelects(operationName: String) {
        flushSqlLog()
        val selectQueries = executedSql
            .map { it.trim() }
            .filter { it.uppercase().startsWith("SELECT") }
        val offending = selectQueries.filter { sql ->
            val upper = sql.uppercase()
            val touchesPages = upper.contains("FROM PAGES") || upper.contains("FROM `PAGES`")
            touchesPages && (upper.contains("SELECT *") || upper.contains("CONTENTJSON"))
        }
        assertTrue(
            "$operationName must not execute SELECT * or select contentJson from pages; offending=$offending, allSelects=$selectQueries",
            offending.isEmpty()
        )
    }

    private fun buildHeavyStrokeContent(
        seed: Int,
        strokeCount: Int = 24,
        pointsPerStroke: Int = 36
    ): PageContent {
        val strokes = (0 until strokeCount).map { s ->
            CanvasStroke(
                id = "st_${seed}_$s",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 4.0f,
                opacity = 1f,
                points = (0 until pointsPerStroke).map { p ->
                    StrokePoint(
                        x = (p % 18) * 0.05f + 0.05f,
                        y = (s % 18) * 0.05f + 0.05f,
                        pressure = 0.7f,
                        timestamp = 1_700_000_000_000L + seed * 1000L + s * 50L + p
                    )
                }
            )
        }
        val notes = listOf(
            CanvasTextNote(
                id = "note_$seed",
                text = "Heavy page note #$seed",
                x = 0.1f,
                y = 0.15f,
                colorArgb = 0xFF1F1C19L
            )
        )
        return PageContent(strokes = strokes, notes = notes)
    }

    private suspend fun seedHeavyLibrary(
        journalCount: Int = 10,
        pagesPerJournal: Int = 12
    ): Pair<List<JournalEntity>, List<PageEntity>> {
        val baseTime = 1_700_000_000_000L
        val templates = listOf(
            PaperTemplate.PURE_WHITE.name,
            PaperTemplate.DOT_GRID.name,
            PaperTemplate.RULED_LINES.name,
            PaperTemplate.CREAM_JOURNAL.name
        )
        val journals = (0 until journalCount).map { j ->
            JournalEntity(
                id = "j_$j",
                title = "重笔迹手账 $j",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = j,
                createdAt = baseTime + j * 1000L,
                updatedAt = baseTime + j * 1000L,
                deletedAt = null
            )
        }
        dao.upsertJournals(journals)

        val sharedHeavyJson = repo.serializePageContent(buildHeavyStrokeContent(seed = 1))
        assertTrue("Heavy page JSON should be >= 16 KB (got ${sharedHeavyJson.length})", sharedHeavyJson.length >= 16_384)

        val pages = mutableListOf<PageEntity>()
        var seq = 0
        for (j in 0 until journalCount) {
            for (p in 0 until pagesPerJournal) {
                pages += PageEntity(
                    id = "p_${j}_$p",
                    journalId = "j_$j",
                    pageIndex = p,
                    title = "第 ${p + 1} 页",
                    paperTemplate = templates[p % templates.size],
                    paperGrainEnabled = p % 2 == 0,
                    contentJson = sharedHeavyJson,
                    noteSearchText = "Heavy page note #$seq",
                    updatedAt = baseTime + seq * 100L
                )
                seq++
            }
        }
        dao.upsertPages(pages)
        return journals to pages
    }

    @Test
    fun daoProjections_matchFullEntityResultsAndNeverSelectContentJson() = runBlocking {
        seedHeavyLibrary(journalCount = 3, pagesPerJournal = 5)
        // Introduce non-sequential pageIndex order in j_1 to verify ORDER BY pageIndex ASC
        dao.updatePageIndex("p_1_0", 30)
        dao.updatePageIndex("p_1_1", 10)
        dao.updatePageIndex("p_1_2", 20)
        dao.updatePageIndex("p_1_3", 50)
        dao.updatePageIndex("p_1_4", 40)

        val expectedJ1 = dao.getPagesForJournalOnce("j_1")
        val expectedAll = dao.getAllPagesOnce()

        clearSqlLog()

        assertEquals("j_1", dao.getPageJournalId("p_1_2"))
        assertNull(dao.getPageJournalId("non_existent_page"))

        assertEquals(expectedJ1.map { it.id }, dao.getPageIdsForJournalOnce("j_1"))
        assertEquals(
            expectedJ1.map { PageIndexProjection(it.id, it.pageIndex) },
            dao.getPageIndexProjectionsForJournalOnce("j_1")
        )
        assertEquals(
            expectedJ1.map { PageTemplateProjection(it.id, it.paperTemplate) },
            dao.getPageTemplatesForJournalOnce("j_1")
        )
        assertEquals(
            expectedAll.associate { it.id to it.updatedAt },
            dao.getAllPageTimestampsOnce().associate { it.id to it.updatedAt }
        )

        assertNoPageContentSelects("InkPaperDao lightweight projections")
    }

    @Test
    fun writeHotPaths_saveContentTemplateAndGrainDoNotReadBackContentJson() = runBlocking {
        seedHeavyLibrary(journalCount = 5, pagesPerJournal = 6)

        clearSqlLog()
        fakeClockMs = 2_100_000_000_001L
        repo.savePageContent("p_0_0", buildHeavyStrokeContent(seed = 77, strokeCount = 4, pointsPerStroke = 10))
        assertNoPageContentSelects("savePageContent")
        assertEquals(fakeClockMs, dao.getJournalById("j_0")?.updatedAt)

        clearSqlLog()
        fakeClockMs = 2_100_000_000_002L
        repo.setPageTemplate("p_0_1", PaperTemplate.PLANNER, applyToJournalId = null)
        assertNoPageContentSelects("setPageTemplate")
        assertEquals(fakeClockMs, dao.getJournalById("j_0")?.updatedAt)
        assertEquals(PaperTemplate.PLANNER.name, dao.getPageTemplatesForJournalOnce("j_0")[1].paperTemplate)

        clearSqlLog()
        fakeClockMs = 2_100_000_000_003L
        repo.setPageGrain("p_0_2", enabled = false)
        assertNoPageContentSelects("setPageGrain")
        assertEquals(fakeClockMs, dao.getJournalById("j_0")?.updatedAt)
        assertFalse(dao.getPageById("p_0_2")!!.paperGrainEnabled)
    }

    @Test
    fun pageManagementAndTemplateSnapshotPaths_avoidContentJsonReadsAndPreserveBehavior() = runBlocking {
        val (_, allPages) = seedHeavyLibrary(journalCount = 3, pagesPerJournal = 5)

        // 1. createPage (insert in middle)
        clearSqlLog()
        val inserted = repo.createPage(journalId = "j_0", template = PaperTemplate.ISOMETRIC, insertAfterIndex = 1)
        assertNoPageContentSelects("createPage")
        val idsAfterCreate = dao.getPageIdsForJournalOnce("j_0")
        assertEquals(6, idsAfterCreate.size)
        assertEquals(inserted.id, idsAfterCreate[2])
        assertEquals((0..5).toList(), dao.getPageIndexProjectionsForJournalOnce("j_0").map { it.pageIndex })

        // 2. reorderPages
        val reversedIds = idsAfterCreate.reversed()
        clearSqlLog()
        repo.reorderPages("j_0", reversedIds)
        assertNoPageContentSelects("reorderPages")
        assertEquals(reversedIds, dao.getPageIdsForJournalOnce("j_0"))
        assertEquals((0..5).toList(), dao.getPageIndexProjectionsForJournalOnce("j_0").map { it.pageIndex })

        // 3. movePagesToJournalInternal
        val pagesToMove = allPages.filter { it.id == "p_0_0" || it.id == "p_0_2" }
        clearSqlLog()
        fakeClockMs = 2_200_000_000_000L
        val moveResult = repo.movePagesToJournalInternal(pagesToMove, "j_1")
        assertNoPageContentSelects("movePagesToJournalInternal")
        assertNotNull(moveResult)
        assertEquals(2, moveResult!!.movedPageIds.size)
        assertEquals(7, dao.getPageIdsForJournalOnce("j_1").size)
        assertEquals((0..6).toList(), dao.getPageIndexProjectionsForJournalOnce("j_1").map { it.pageIndex })
        assertEquals(4, dao.getPageIdsForJournalOnce("j_0").size)
        assertEquals((0..3).toList(), dao.getPageIndexProjectionsForJournalOnce("j_0").map { it.pageIndex })

        // 4. getJournalTemplateSnapshot & restoreJournalTemplateSnapshot
        clearSqlLog()
        val snapshot = repo.getJournalTemplateSnapshot("j_2")
        assertNoPageContentSelects("getJournalTemplateSnapshot")
        assertNotNull(snapshot)
        assertEquals(5, snapshot!!.pageTemplates.size)

        repo.setPageTemplate("p_2_0", PaperTemplate.PLANNER, applyToJournalId = "j_2")
        assertTrue(
            dao.getPageTemplatesForJournalOnce("j_2").all { it.paperTemplate == PaperTemplate.PLANNER.name }
        )

        clearSqlLog()
        repo.restoreJournalTemplateSnapshot(snapshot)
        assertNoPageContentSelects("restoreJournalTemplateSnapshot")
        val restoredTemplates = dao.getPageTemplatesForJournalOnce("j_2").associate { it.id to it.paperTemplate }
        assertEquals(
            snapshot.pageTemplates.mapValues { it.value.name },
            restoredTemplates
        )
    }

    @Test
    fun keepNewerBackupStageAndApply_useTimestampProjectionWithoutReadingContentJson() = runBlocking {
        seedHeavyLibrary(journalCount = 4, pagesPerJournal = 5)
        val localNewerPage = dao.getPageById("p_0_0")!!
        val localOlderPage = dao.getPageById("p_0_1")!!

        val payload = InkPaperBackupPayload(
            formatVersion = 1,
            exportedAt = 2_500_000_000_000L,
            journals = listOf(
                BackupJournalDto(
                    id = "j_0",
                    title = "备份较新标题",
                    coverType = "BUILTIN",
                    coverValue = "cloth_espresso",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 0,
                    createdAt = 1_700_000_000_000L,
                    updatedAt = 2_500_000_000_000L
                )
            ),
            pages = listOf(
                // Older than local -> must be skipped under KEEP_NEWER
                BackupPageDto(
                    id = localNewerPage.id,
                    journalId = "j_0",
                    pageIndex = 0,
                    title = "旧备份页",
                    paperTemplate = PaperTemplate.DOT_GRID.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(PageContent()),
                    updatedAt = localNewerPage.updatedAt - 10_000L
                ),
                // Newer than local -> must be applied under KEEP_NEWER
                BackupPageDto(
                    id = localOlderPage.id,
                    journalId = "j_0",
                    pageIndex = 1,
                    title = "新备份页",
                    paperTemplate = PaperTemplate.PLANNER.name,
                    paperGrainEnabled = false,
                    contentJson = repo.serializePageContent(PageContent()),
                    updatedAt = localOlderPage.updatedAt + 50_000L
                ),
                // Brand new page -> must be inserted under KEEP_NEWER
                BackupPageDto(
                    id = "p_0_brand_new",
                    journalId = "j_0",
                    pageIndex = 5,
                    title = "新增备份页",
                    paperTemplate = PaperTemplate.ISOMETRIC.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(PageContent()),
                    updatedAt = 2_500_000_000_000L
                )
            )
        )

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(repo.moshi.adapter(InkPaperBackupPayload::class.java).toJson(payload).toByteArray())
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        clearSqlLog()
        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        assertNoPageContentSelects("stageBackupForRestore")
        assertEquals(2, staged.summary.conflictPageCount)
        assertEquals(1, staged.summary.localNewerPageCount)

        clearSqlLog()
        val applyResult = repo.applyStagedBackup(staged, strategy = RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertNoPageContentSelects("applyStagedBackup(KEEP_NEWER)")
        assertEquals(2, applyResult.appliedPageCount)
        assertEquals(localNewerPage.title, dao.getPageById(localNewerPage.id)!!.title)
        assertEquals("新备份页", dao.getPageById(localOlderPage.id)!!.title)
        assertEquals("新增备份页", dao.getPageById("p_0_brand_new")!!.title)
    }

    @Test
    fun viewModelPageOrderLoaderAndActiveMoveSync_useLightweightPageIdsProjection() = runBlocking {
        seedHeavyLibrary(journalCount = 2, pagesPerJournal = 6)

        clearSqlLog()
        val pageIds = repo.getPageIdsOnce("j_0")
        assertNoPageContentSelects("repository.getPageIdsOnce")
        assertEquals((0 until 6).map { "p_0_$it" }, pageIds)

        // Verify ViewModel canvasPageOrderLoader and syncActivePageMovedToJournal hook compatibility
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Unconfined)
        val j1 = vm.repository.createJournal("源本", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val j2 = vm.repository.createJournal("目标本", "BUILTIN", "cloth_sage", PaperTemplate.PLANNER)
        val p1 = vm.repository.getPagesOnce(j1.id).first()
        val p2 = vm.repository.createPage(j1.id)

        var orderLoaderCalls = 0
        val defaultOrderLoader = vm.canvasPageOrderLoader
        vm.canvasPageOrderLoader = { journalId ->
            orderLoaderCalls++
            defaultOrderLoader(journalId)
        }

        vm.openPageCanvas(j1.id, p1.id)
        withTimeout(3_000L) {
            while (vm.isPageLoading.value || vm.canvasPageOrder.value.pageIds.size < 2) {
                delay(10)
            }
        }
        assertEquals(listOf(p1.id, p2.id), vm.canvasPageOrder.value.pageIds)
        assertTrue("canvasPageOrderLoader should have been invoked on openPageCanvas", orderLoaderCalls >= 1)

        val callsBeforeMove = orderLoaderCalls
        vm.movePagesToJournal(listOf(p1), j2)
        withTimeout(3_000L) {
            while (vm.canvasPageOrder.value.journalId != j2.id) {
                delay(10)
            }
        }
        assertTrue(
            "syncActivePageMovedToJournal should reuse canvasPageOrderLoader instead of full-entity journalPagesLoader",
            orderLoaderCalls > callsBeforeMove
        )
        assertTrue(p1.id in vm.canvasPageOrder.value.pageIds)
    }

    @Test
    fun benchmark_metadataProjectionsSignificantlyOutperformLegacyFullRowQueries() = runBlocking {
        seedHeavyLibrary(journalCount = 10, pagesPerJournal = 12) // 120 heavy-stroke pages (~2 MB+ total JSON)
        val iterations = 15

        // Warm-up
        dao.getAllPagesOnce()
        dao.getAllPageTimestampsOnce()

        val legacyAllPagesNs = measureNanoTime {
            repeat(iterations) {
                val timestamps = dao.getAllPagesOnce().associate { it.id to it.updatedAt }
                assertEquals(120, timestamps.size)
            }
        }
        val projectionTimestampsNs = measureNanoTime {
            repeat(iterations) {
                val timestamps = dao.getAllPageTimestampsOnce().associate { it.id to it.updatedAt }
                assertEquals(120, timestamps.size)
            }
        }

        val legacyJournalPagesNs = measureNanoTime {
            repeat(iterations) {
                val ids = dao.getPagesForJournalOnce("j_0").map { it.id }
                assertEquals(12, ids.size)
            }
        }
        val projectionJournalIdsNs = measureNanoTime {
            repeat(iterations) {
                val ids = dao.getPageIdsForJournalOnce("j_0")
                assertEquals(12, ids.size)
            }
        }

        val legacySinglePageNs = measureNanoTime {
            repeat(iterations * 4) {
                assertEquals("j_0", dao.getPageById("p_0_0")?.journalId)
            }
        }
        val scalarJournalIdNs = measureNanoTime {
            repeat(iterations * 4) {
                assertEquals("j_0", dao.getPageJournalId("p_0_0"))
            }
        }

        println(
            "[BENCHMARK 10 journals / 120 heavy pages x$iterations] " +
                "allPages: legacy=${legacyAllPagesNs / 1_000}us vs timestampsProj=${projectionTimestampsNs / 1_000}us | " +
                "journalPages: legacy=${legacyJournalPagesNs / 1_000}us vs idsProj=${projectionJournalIdsNs / 1_000}us | " +
                "singlePage: legacy=${legacySinglePageNs / 1_000}us vs scalarJournalId=${scalarJournalIdNs / 1_000}us"
        )

        assertTrue(
            "Timestamp projection (${projectionTimestampsNs}ns) should be faster than legacy getAllPagesOnce (${legacyAllPagesNs}ns)",
            projectionTimestampsNs < legacyAllPagesNs
        )
        assertTrue(
            "Page ID projection (${projectionJournalIdsNs}ns) should be faster than legacy getPagesForJournalOnce (${legacyJournalPagesNs}ns)",
            projectionJournalIdsNs < legacyJournalPagesNs
        )
        assertTrue(
            "Scalar journalId lookup (${scalarJournalIdNs}ns) should be faster than legacy getPageById (${legacySinglePageNs}ns)",
            scalarJournalIdNs < legacySinglePageNs
        )
    }

    private fun assertNoFullJournalSelectStar(operationName: String) {
        flushSqlLog()
        val selectQueries = executedSql
            .map { it.trim() }
            .filter { it.uppercase().startsWith("SELECT") }
        val offending = selectQueries.filter { sql ->
            val upper = sql.uppercase()
            val touchesPages = upper.contains("FROM PAGES") || upper.contains("FROM `PAGES`")
            touchesPages && (upper.contains("SELECT *") || upper.contains("CONTENTJSON")) && upper.contains("JOURNALID")
        }
        assertTrue(
            "$operationName must not execute full-journal SELECT * FROM pages WHERE journalId; offending=$offending, allSelects=$selectQueries",
            offending.isEmpty()
        )
    }

    @Test
    fun duplicateDeleteRestoreAndMovePageToIndex_avoidFullJournalSelectStarOnHeavyLibrary() = runBlocking {
        val (_, allPages) = seedHeavyLibrary(journalCount = 2, pagesPerJournal = 30)
        val j0Pages = allPages.filter { it.journalId == "j_0" }

        // 1. duplicatePages (2 selected out of 30 heavy pages)
        clearSqlLog()
        val created = repo.duplicatePages(listOf(j0Pages[3], j0Pages[18]))
        assertNoFullJournalSelectStar("duplicatePages")
        assertEquals(2, created.size)
        assertEquals(32, dao.getPageIdsForJournalOnce("j_0").size)

        // 2. deletePagesWithSnapshot (2 selected out of 32 heavy pages)
        clearSqlLog()
        val partialSnapshot = repo.deletePagesWithSnapshot(created)
        assertNoFullJournalSelectStar("deletePagesWithSnapshot")
        assertEquals(2, partialSnapshot.deletedPages.size)
        assertEquals(30, dao.getPageIdsForJournalOnce("j_0").size)

        // 3. restoreDeletedPages (partial restore -> zero SELECT * / contentJson reads at all)
        clearSqlLog()
        repo.restoreDeletedPages(partialSnapshot)
        assertNoPageContentSelects("restoreDeletedPages(partial)")
        assertEquals(32, dao.getPageIdsForJournalOnce("j_0").size)

        // 4. restoreDeletedPages after full delete -> single-row getPageById check, zero full-journal SELECT *
        val j1Pages = allPages.filter { it.journalId == "j_1" }
        val fullDeleteSnapshot = repo.deletePagesWithSnapshot(j1Pages)
        assertNotNull(fullDeleteSnapshot.autoCreatedReplacementPageId)
        clearSqlLog()
        repo.restoreDeletedPages(fullDeleteSnapshot)
        assertNoFullJournalSelectStar("restoreDeletedPages(fullDeleteWithReplacement)")
        assertEquals(j1Pages.map { it.id }, dao.getPageIdsForJournalOnce("j_1"))

        // 5. InkPaperViewModel.movePageToIndex fallback path (when targetJournalPages is empty)
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Unconfined)
        val vmJournal = vm.repository.createJournal("重排兜底测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val p1 = vm.repository.getPageIdsOnce(vmJournal.id).first()
        val p2 = vm.repository.createPage(vmJournal.id).id
        val p3 = vm.repository.createPage(vmJournal.id).id
        assertTrue(vm.targetJournalPages.value.isEmpty())

        vm.movePageToIndex(vmJournal.id, p3, 0)
        withTimeout(3_000L) {
            while (vm.repository.getPageIdsOnce(vmJournal.id).firstOrNull() != p3) {
                delay(10)
            }
        }
        assertEquals(listOf(p3, p1, p2), vm.repository.getPageIdsOnce(vmJournal.id))
    }

    @Test
    fun benchmark_projectionPlusBatchGetPagesByIdsOutperformsFullJournalReadOnHeavyJournal() = runBlocking {
        seedHeavyLibrary(journalCount = 1, pagesPerJournal = 80) // 80 heavy-stroke pages (~1.5 MB+ total JSON)
        val selectedIds = listOf("p_0_5", "p_0_42")
        val iterations = 15

        // Warm-up
        dao.getPagesForJournalOnce("j_0")
        dao.getPageIndexProjectionsForJournalOnce("j_0")
        dao.getPagesByIds(selectedIds)

        val legacyFullJournalNs = measureNanoTime {
            repeat(iterations) {
                val all = dao.getPagesForJournalOnce("j_0")
                val selected = all.filter { it.id in selectedIds }
                assertEquals(80, all.size)
                assertEquals(2, selected.size)
            }
        }

        val projectionPlusBatchIdsNs = measureNanoTime {
            repeat(iterations) {
                val projections = dao.getPageIndexProjectionsForJournalOnce("j_0")
                val selected = dao.getPagesByIds(selectedIds)
                assertEquals(80, projections.size)
                assertEquals(2, selected.size)
            }
        }

        println(
            "[BENCHMARK 1 journal / 80 heavy pages, 2 selected x$iterations] " +
                "legacy getPagesForJournalOnce=${legacyFullJournalNs / 1_000}us vs " +
                "projection+getPagesByIds=${projectionPlusBatchIdsNs / 1_000}us"
        )

        assertTrue(
            "Projection + getPagesByIds (${projectionPlusBatchIdsNs}ns) should be faster than full-journal getPagesForJournalOnce (${legacyFullJournalNs}ns)",
            projectionPlusBatchIdsNs < legacyFullJournalNs
        )
    }
}
