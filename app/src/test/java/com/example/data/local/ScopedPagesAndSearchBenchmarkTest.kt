package com.example.data.local

import android.content.Context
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.system.measureNanoTime

/**
 * Verifies scoped target-journal page observation, on-demand SQLite projection search,
 * regression guards against reintroducing root-level allPages/observeAllPages, and
 * before/after performance benchmarks on a 20-journal / 200-page dataset with multi-KB blobs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScopedPagesAndSearchBenchmarkTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository
    private val executedSql = CopyOnWriteArrayList<String>()
    private val queryExecutor = Executors.newSingleThreadExecutor()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        executedSql.clear()
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                RoomDatabase.QueryCallback { sqlQuery, _ ->
                    executedSql.add(sqlQuery)
                },
                queryExecutor
            )
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        repo = InkPaperRepository(context, dao, prefs, db)
    }

    @After
    fun tearDown() {
        db.close()
        queryExecutor.shutdownNow()
    }

    private fun buildMultiKbPageContent(
        seed: Int,
        noteText: String? = null,
        strokeCount: Int = 10,
        pointsPerStroke: Int = 24
    ): PageContent {
        val strokes = (0 until strokeCount).map { s ->
            CanvasStroke(
                id = "s_${seed}_$s",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 4.2f,
                opacity = 1f,
                points = (0 until pointsPerStroke).map { p ->
                    StrokePoint(
                        x = (p % 10) * 0.08f + 0.05f,
                        y = (s % 10) * 0.08f + 0.05f,
                        pressure = 0.65f,
                        timestamp = 1_700_000_000_000L + seed * 1000L + s * 50L + p
                    )
                }
            )
        }
        val notes = if (noteText != null) {
            listOf(
                CanvasTextNote(
                    id = "n_$seed",
                    text = noteText,
                    x = 0.15f,
                    y = 0.25f,
                    colorArgb = 0xFF1F1C19L
                )
            )
        } else {
            emptyList()
        }
        return PageContent(strokes = strokes, notes = notes)
    }

    private suspend fun seedLargeLibrary(
        journalCount: Int = 20,
        pagesPerJournal: Int = 10
    ): Pair<List<JournalEntity>, List<PageEntity>> {
        val baseTime = 1_700_000_000_000L
        val journals = (0 until journalCount).map { j ->
            JournalEntity(
                id = "j_$j",
                title = "手账本 $j",
                coverType = "BUILTIN",
                coverValue = "video_2025_apple",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = j,
                createdAt = baseTime + j * 1000L,
                updatedAt = baseTime + j * 1000L,
                deletedAt = null
            )
        }
        dao.upsertJournals(journals)

        val pages = mutableListOf<PageEntity>()
        var seq = 0
        for (j in 0 until journalCount) {
            for (p in 0 until pagesPerJournal) {
                val note = when {
                    j == 0 && p == 0 -> "Kyoto Autumn 50%_discount 京都红叶笔记"
                    j == 3 && p == 2 -> "TOKYO sketch 东京晴空塔"
                    p == 5 -> "Monthly Summary 月度复盘 #$j"
                    else -> "Regular note payload #$seq"
                }
                val json = repo.serializePageContent(buildMultiKbPageContent(seq, noteText = note))
                assertTrue("Each seeded page should be multi-KB (got ${json.length} bytes)", json.length >= 2048)
                pages += PageEntity(
                    id = "p_${j}_$p",
                    journalId = "j_$j",
                    pageIndex = p,
                    title = "第 ${p + 1} 页 · J$j",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = json,
                    noteSearchText = PageNoteTextExtractor.buildSearchTextFromTexts(listOf(note)),
                    updatedAt = baseTime + seq * 100L
                )
                seq++
            }
        }
        dao.upsertPages(pages)
        return journals to pages
    }

    @Test
    fun regressionGuard_noRootObserveAllPagesOrAllPagesExposed() {
        val daoMethods = InkPaperDao::class.java.declaredMethods.map { it.name }
        assertFalse("InkPaperDao must not expose observeAllPages", "observeAllPages" in daoMethods)

        val repoMethods = InkPaperRepository::class.java.declaredMethods.map { it.name }
        assertFalse("InkPaperRepository must not expose getAllPages", "getAllPages" in repoMethods)

        val vmMethods = InkPaperViewModel::class.java.declaredMethods.map { it.name }
        assertFalse("InkPaperViewModel must not expose getAllPages", "getAllPages" in vmMethods)
    }

    @Test
    fun scopedObservation_savePageContentLoadsZeroUnrelatedPagesAndNoFullTableScan() = runBlocking {
        seedLargeLibrary(journalCount = 20, pagesPerJournal = 10) // 200 multi-KB pages
        val activeJournalId = "j_0"
        val editedPageId = "p_0_0"

        val emittedBatches = CopyOnWriteArrayList<List<PageEntity>>()
        val collectorJob = launch(Dispatchers.IO) {
            repo.observePages(activeJournalId).collect { batch ->
                emittedBatches.add(batch)
            }
        }

        try {
            withTimeout(5_000L) {
                while (emittedBatches.isEmpty()) delay(15)
            }
            assertEquals(10, emittedBatches.last().size)

            // Clear SQL log before saving a stroke
            executedSql.clear()
            val updatedContent = buildMultiKbPageContent(999, noteText = "Updated stroke payload")
            val saveDurationNs = measureNanoTime {
                repo.savePageContent(editedPageId, updatedContent)
            }

            withTimeout(5_000L) {
                while (emittedBatches.size < 2) delay(15)
            }
            // Wait briefly for queryExecutor to record all SQL statements
            delay(100)

            val latestEmission = emittedBatches.last()
            assertEquals(10, latestEmission.size)
            assertTrue(latestEmission.all { it.journalId == activeJournalId })

            val unrelatedRowsLoaded = latestEmission.count { it.journalId != activeJournalId }
            assertEquals("Zero unrelated pages should be loaded on stroke save", 0, unrelatedRowsLoaded)

            val normalizedQueries = executedSql.map { it.trim().uppercase() }
            val fullTablePageScans = normalizedQueries.filter { sql ->
                sql.startsWith("SELECT * FROM PAGES") && !sql.contains("WHERE")
            }
            assertTrue(
                "savePageContent must never trigger an unscoped SELECT * FROM pages scan; saw: $normalizedQueries",
                fullTablePageScans.isEmpty()
            )
            assertTrue(
                "Scoped save should complete promptly (took ${saveDurationNs / 1_000_000}ms)",
                saveDurationNs < 5_000_000_000L
            )
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun searchPages_projectionMatchingOrderLimitAndTrashExclusion() = runBlocking {
        seedLargeLibrary(journalCount = 20, pagesPerJournal = 10)
        // Soft-delete journal j_3 so its "TOKYO / 东京晴空塔" page is excluded
        dao.softDeleteJournal("j_3", System.currentTimeMillis())

        // 1. Blank / whitespace query must not hit pages table in SQLite at all
        delay(80)
        executedSql.clear()
        assertTrue(repo.searchPages("").isEmpty())
        assertTrue(repo.searchPages("   ").isEmpty())
        delay(80)
        val pageQueriesOnBlank = executedSql.filter { it.contains("pages", ignoreCase = true) }
        assertTrue(
            "Blank search query must execute zero SQLite queries against pages, saw: $pageQueriesOnBlank",
            pageQueriesOnBlank.isEmpty()
        )

        // 2. ASCII case-insensitive + special SQLite LIKE characters (% and _) matched literally
        val specialMatches = repo.searchPages("kYoTo autumn 50%_DISCOUNT")
        assertEquals(1, specialMatches.size)
        assertEquals("p_0_0", specialMatches.first().id)
        assertEquals("j_0", specialMatches.first().journalId)
        assertEquals(0, specialMatches.first().pageIndex)
        assertEquals("第 1 页 · J0", specialMatches.first().title)

        // Ensure '%' alone does NOT act as a wildcard matching all 200 pages
        val percentOnlyMatches = repo.searchPages("%")
        assertEquals(1, percentOnlyMatches.size)
        assertEquals("p_0_0", percentOnlyMatches.first().id)

        // 3. Chinese substring match
        val chineseMatches = repo.searchPages("京都红叶")
        assertEquals(1, chineseMatches.size)
        assertEquals("p_0_0", chineseMatches.first().id)

        // 4. Trashed journal pages are excluded
        assertTrue(repo.searchPages("东京晴空塔").isEmpty())
        assertTrue(repo.searchPages("tokyo").isEmpty())

        // 5. Limit capped at 12 and ordered by updatedAt DESC (19 active journals have "月度复盘")
        val limitedMatches = repo.searchPages("月度复盘")
        assertEquals(12, limitedMatches.size)
        // Highest updatedAt journals are j_19 down to j_8
        assertEquals("p_19_5", limitedMatches.first().id)
        assertEquals("p_8_5", limitedMatches.last().id)

        // Verify SQL search query never selects or scans contentJson
        delay(80)
        val searchSql = executedSql.lastOrNull { it.contains("INSTR", ignoreCase = true) }
        assertTrue("Expected SQLite INSTR search query, saw: $executedSql", searchSql != null)
        assertFalse("Search SQL must not reference contentJson: $searchSql", searchSql!!.contains("contentJson", ignoreCase = true))
    }

    @Test
    fun benchmark_scopedQueryAndProjectionSearchVsLegacyFullTableLoad() = runBlocking {
        seedLargeLibrary(journalCount = 20, pagesPerJournal = 10) // 200 multi-KB pages

        // Baseline simulation: legacy full-table load + in-memory filter/sort + linear JSON scan
        val legacyLoadAndFilterNs = measureNanoTime {
            val all = dao.getAllPagesOnce()
            val filtered = all.filter { it.journalId == "j_0" }.sortedBy { it.pageIndex }
            assertEquals(10, filtered.size)
        }
        val legacySearchNs = measureNanoTime {
            val all = dao.getAllPagesOnce()
            val matched = all.filter {
                it.title.contains("月度复盘", ignoreCase = true) ||
                    it.contentJson.contains("月度复盘", ignoreCase = true)
            }.take(12)
            assertEquals(12, matched.size)
        }

        // Optimized path: indexed single-journal query + projection search
        val scopedLoadNs = measureNanoTime {
            val scoped = repo.getPagesOnce("j_0")
            assertEquals(10, scoped.size)
        }
        val sqliteSearchNs = measureNanoTime {
            val matched = repo.searchPages("月度复盘")
            assertEquals(12, matched.size)
        }

        println(
            "[BENCHMARK 20 journals / 200 pages] " +
                "legacyFullLoadAndFilter=${legacyLoadAndFilterNs / 1_000}us, " +
                "scopedSingleJournalLoad=${scopedLoadNs / 1_000}us, " +
                "legacyFullTableSearch=${legacySearchNs / 1_000}us, " +
                "sqliteProjectionSearch=${sqliteSearchNs / 1_000}us"
        )

        // Scoped load reads 10 rows vs 200 rows; projection search returns lightweight rows without contentJson
        assertTrue("Scoped load should be faster than full-table load+filter", scopedLoadNs <= legacyLoadAndFilterNs)
    }

    @Test
    fun searchIndexTriggers_onFreshCreate_stayInSyncAcrossCrudMoveAndCascadeDelete() = runBlocking {
        // Verify all 4 triggers exist on a freshly created in-memory DB (via InkPaperDatabase.init callback)
        val triggerNames = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { c ->
            while (c.moveToNext()) triggerNames.add(c.getString(0))
        }
        assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_INSERT in triggerNames)
        assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_UPDATE in triggerNames)
        assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_DELETE in triggerNames)
        assertTrue(InkPaperDatabase.TRIGGER_JOURNALS_SEARCH_INDEX_DELETE in triggerNames)

        val j1 = repo.createJournal("画册一", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val j2 = repo.createJournal("画册二", "BUILTIN", "cloth_sage", PaperTemplate.DOT_GRID)
        val p1 = repo.getPagesOnce(j1.id).single()
        val p2 = repo.createPage(j1.id)

        // Update note text -> indexed immediately
        repo.savePageContent(
            p2.id,
            PageContent(notes = listOf(CanvasTextNote(id = "n1", text = "触发器同步关键字 Alpha", x = 0.1f, y = 0.1f)))
        )
        val initialHit = repo.searchPagesPaged("触发器同步关键字").items.single()
        assertEquals(p2.id, initialHit.id)
        assertEquals(j1.id, initialHit.journalId)
        assertEquals(1, initialHit.pageIndex)

        // Reorder pages -> pageIndex updated in search index
        repo.reorderPages(j1.id, listOf(p2.id, p1.id))
        assertEquals(0, repo.searchPagesPaged("触发器同步关键字").items.single().pageIndex)

        // Move page to j2 -> journalId and pageIndex updated in search index
        repo.movePageToJournal(p2.id, j2.id)
        val movedHit = repo.searchPagesPaged("触发器同步关键字").items.single()
        assertEquals(j2.id, movedHit.journalId)
        assertEquals(1, movedHit.pageIndex)

        // Soft-delete & restore journal
        repo.softDeleteJournal(j2.id)
        assertEquals(0, repo.searchPagesPaged("触发器同步关键字").totalCount)
        repo.restoreJournal(j2.id)
        assertEquals(1, repo.searchPagesPaged("触发器同步关键字").totalCount)

        // Permanent cascade delete of journal removes rows from page_search_index
        repo.permanentlyDeleteJournal(j2.id)
        assertEquals(0, repo.searchPagesPaged("触发器同步关键字").totalCount)
        db.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM page_search_index WHERE journalId = ?",
            arrayOf(j2.id)
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
    }

    @Test
    fun searchPagesPaged_singleScanOnFirstPage_zeroQueriesOnLoadMore_andInvalidatesOnWrite() = runBlocking {
        seedLargeLibrary(journalCount = 30, pagesPerJournal = 10) // 300 pages, 30 match "月度复盘"

        queryExecutor.submit {}.get()
        executedSql.clear()

        // First page: exactly 1 SQL query targeting page_search_index (no COUNT(*), no pages main-table scan)
        val page1 = repo.searchPagesPaged("月度复盘", limit = 12, offset = 0)
        assertEquals(30, page1.totalCount)
        assertEquals(12, page1.items.size)
        assertEquals("p_29_5", page1.items.first().id)

        queryExecutor.submit {}.get()
        val firstPageSearchSql = executedSql.filter { it.contains("page_search_index", ignoreCase = true) }
        assertEquals("First page must execute exactly 1 query on page_search_index, saw: $executedSql", 1, firstPageSearchSql.size)
        assertTrue("Must not execute COUNT(*) double-scan, saw: $executedSql", executedSql.none { it.contains("COUNT(*)", ignoreCase = true) })
        assertTrue("Must not scan pages main table, saw: $executedSql", executedSql.none { it.contains("FROM pages", ignoreCase = true) })

        // Load more (page 2 & page 3): 0 additional SQL queries
        executedSql.clear()
        val page2 = repo.searchPagesPaged("月度复盘", limit = 12, offset = 12)
        val page3 = repo.searchPagesPaged("月度复盘", limit = 12, offset = 24)
        assertEquals(30, page2.totalCount)
        assertEquals(12, page2.items.size)
        assertEquals("p_17_5", page2.items.first().id)
        assertEquals(30, page3.totalCount)
        assertEquals(6, page3.items.size)
        assertEquals("p_5_5", page3.items.first().id)
        assertEquals("p_0_5", page3.items.last().id)

        queryExecutor.submit {}.get()
        assertTrue("Load more pagination must execute 0 SQL queries on cache hit, saw: $executedSql", executedSql.isEmpty())

        // Mutating underlying data invalidates cache so next pagination or search reflects latest state
        repo.softDeleteJournal("j_29")
        queryExecutor.submit {}.get()
        executedSql.clear()

        val afterDeletePage2 = repo.searchPagesPaged("月度复盘", limit = 12, offset = 12)
        assertEquals(29, afterDeletePage2.totalCount)
        assertEquals(12, afterDeletePage2.items.size)
        queryExecutor.submit {}.get()
        assertEquals(
            "Invalidated cache must trigger 1 refresh scan on page_search_index",
            1,
            executedSql.count { it.contains("page_search_index", ignoreCase = true) }
        )

        // Restoring journal invalidates cache again
        repo.restoreJournal("j_29")
        val afterRestore = repo.searchPagesPaged("月度复盘", limit = 12, offset = 0)
        assertEquals(30, afterRestore.totalCount)
    }

    @Test
    fun benchmark_searchIndexSingleScanAndPagedCacheVsLegacyDoubleScan() = runBlocking {
        // Seed 240 pages where each page carries a large ~25KB contentJson blob (30 matching pages)
        val baseTime = 1_700_000_000_000L
        val journalCount = 30
        val pagesPerJournal = 8
        val journals = (0 until journalCount).map { j ->
            JournalEntity(
                id = "jb_$j",
                title = "大体积手账 $j",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = j,
                createdAt = baseTime + j * 1000L,
                updatedAt = baseTime + j * 1000L
            )
        }
        dao.upsertJournals(journals)

        val heavyJsonTemplate = repo.serializePageContent(
            buildMultiKbPageContent(
                seed = 1,
                noteText = "Heavy payload baseline",
                strokeCount = 24,
                pointsPerStroke = 32
            )
        )
        assertTrue("Expected heavy contentJson >= 20KB, got ${heavyJsonTemplate.length}", heavyJsonTemplate.length >= 20_000)

        val pages = mutableListOf<PageEntity>()
        var seq = 0
        for (j in 0 until journalCount) {
            for (p in 0 until pagesPerJournal) {
                val note = if (p == 3) "季度架构复盘记录 #$j" else "普通手绘页面 #$seq"
                pages += PageEntity(
                    id = "pb_${j}_$p",
                    journalId = "jb_$j",
                    pageIndex = p,
                    title = "画页 ${p + 1}",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    contentJson = heavyJsonTemplate,
                    noteSearchText = PageNoteTextExtractor.buildSearchTextFromTexts(listOf(note)),
                    updatedAt = baseTime + seq * 100L
                )
                seq++
            }
        }
        dao.upsertPages(pages)

        val readable = db.openHelper.readableDatabase
        val query = "季度架构复盘"

        // Baseline: legacy double-scan (COUNT(*) + SELECT ... LIMIT/OFFSET) against main `pages` table for 3 batches
        fun runLegacyDoubleScanPaged(limit: Int, offset: Int): Int {
            var total = 0
            readable.query(
                """
                SELECT COUNT(*)
                FROM pages p
                INNER JOIN journals j ON p.journalId = j.id
                WHERE j.deletedAt IS NULL
                  AND (INSTR(LOWER(p.title), LOWER(?)) > 0 OR INSTR(LOWER(p.noteSearchText), LOWER(?)) > 0)
                """.trimIndent(),
                arrayOf(query, query)
            ).use { c ->
                if (c.moveToFirst()) total = c.getInt(0)
            }
            var fetched = 0
            readable.query(
                """
                SELECT p.id, p.journalId, p.pageIndex, p.title, p.noteSearchText, p.updatedAt
                FROM pages p
                INNER JOIN journals j ON p.journalId = j.id
                WHERE j.deletedAt IS NULL
                  AND (INSTR(LOWER(p.title), LOWER(?)) > 0 OR INSTR(LOWER(p.noteSearchText), LOWER(?)) > 0)
                ORDER BY p.updatedAt DESC
                LIMIT ? OFFSET ?
                """.trimIndent(),
                arrayOf<Any>(query, query, limit, offset)
            ).use { c ->
                while (c.moveToNext()) fetched++
            }
            assertEquals(30, total)
            return fetched
        }

        // Warm-up
        runLegacyDoubleScanPaged(12, 0)
        repo.searchPagesPaged(query, limit = 12, offset = 0)
        repo.invalidateSearchCache()

        val iterations = 5
        val legacyTotalNs = measureNanoTime {
            repeat(iterations) {
                assertEquals(12, runLegacyDoubleScanPaged(12, 0))
                assertEquals(12, runLegacyDoubleScanPaged(12, 12))
                assertEquals(6, runLegacyDoubleScanPaged(12, 24))
            }
        }

        queryExecutor.submit {}.get()
        executedSql.clear()
        val optimizedTotalNs = measureNanoTime {
            repeat(iterations) {
                repo.invalidateSearchCache()
                val b1 = repo.searchPagesPaged(query, limit = 12, offset = 0)
                val b2 = repo.searchPagesPaged(query, limit = 12, offset = 12)
                val b3 = repo.searchPagesPaged(query, limit = 12, offset = 24)
                assertEquals(30, b1.totalCount)
                assertEquals(12, b1.items.size)
                assertEquals(12, b2.items.size)
                assertEquals(6, b3.items.size)
            }
        }
        queryExecutor.submit {}.get()

        println(
            "[SEARCH BENCHMARK 30 journals / 240 heavy pages (${heavyJsonTemplate.length / 1024}KB JSON each), 3 batches x $iterations runs] " +
                "legacyDoubleScanOnPages=${legacyTotalNs / 1_000}us (30 scans), " +
                "optimizedIndexSingleScanAndCache=${optimizedTotalNs / 1_000}us (${executedSql.size} scans)"
        )

        // Regression guard: 5 sessions x 3 batches must execute exactly 5 scans on page_search_index (1 per session, 0 on loadMore)
        assertEquals(
            "Expected exactly $iterations single-scan SQL queries across $iterations 3-batch sessions, saw: ${executedSql.size}",
            iterations,
            executedSql.count { it.contains("page_search_index", ignoreCase = true) }
        )
        assertTrue(
            "Optimized search must never execute COUNT(*) or scan pages main table",
            executedSql.none { it.contains("COUNT(*)", ignoreCase = true) || it.contains("FROM pages", ignoreCase = true) }
        )
        assertTrue(
            "Optimized search index + paged cache (${optimizedTotalNs / 1_000}us) must outperform legacy double-scan (${legacyTotalNs / 1_000}us)",
            optimizedTotalNs < legacyTotalNs
        )
    }
}
