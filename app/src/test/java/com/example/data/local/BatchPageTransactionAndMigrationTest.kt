package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BatchPageTransactionAndMigrationTest {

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
        db = buildTrackedInMemoryDb(executedSql)
        dao = db.dao()
        prefs = PreferencesRepository(context)
        repo = InkPaperRepository(context, dao, prefs, db)
    }

    @After
    fun tearDown() {
        db.close()
        queryExecutor.shutdownNow()
    }

    private fun buildTrackedInMemoryDb(sqlLog: CopyOnWriteArrayList<String>): InkPaperDatabase {
        return Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                RoomDatabase.QueryCallback { sqlQuery, _ ->
                    sqlLog.add(sqlQuery)
                },
                queryExecutor
            )
            .build()
    }

    private fun installForbidContentJsonUpdateTrigger(database: InkPaperDatabase) {
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS forbid_content_json_update
            BEFORE UPDATE OF contentJson ON pages
            BEGIN
                SELECT RAISE(ABORT, 'contentJson must not be rewritten during reindexing or moving');
            END
            """.trimIndent()
        )
    }

    private fun buildRealisticContentJson(seedIndex: Int, strokeCount: Int = 8, pointsPerStroke: Int = 24): String {
        val strokes = (0 until strokeCount).map { s ->
            CanvasStroke(
                id = "stroke_${seedIndex}_$s",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 4.5f,
                opacity = 1f,
                points = (0 until pointsPerStroke).map { p ->
                    StrokePoint(
                        x = (p % 10) * 0.08f + 0.05f,
                        y = (s % 10) * 0.08f + 0.05f,
                        pressure = 0.65f,
                        timestamp = 1_700_000_000_000L + seedIndex * 1000L + s * 50L + p
                    )
                }
            )
        }
        val notes = listOf(
            CanvasTextNote(
                id = "note_$seedIndex",
                text = "第 ${seedIndex + 1} 页真实笔迹与便签负载",
                x = 0.15f,
                y = 0.2f,
                colorArgb = 0xFF2B2825L
            )
        )
        return repo.serializePageContent(PageContent(strokes = strokes, notes = notes))
    }

    private suspend fun seedJournalWithPages(
        targetDb: InkPaperDatabase,
        journalId: String,
        title: String,
        pageCount: Int,
        realisticPayload: Boolean = true
    ): List<PageEntity> {
        val now = System.currentTimeMillis()
        val journal = JournalEntity(
            id = journalId,
            title = title,
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = now,
            updatedAt = now
        )
        val templateJson = if (realisticPayload) buildRealisticContentJson(0) else repo.serializePageContent(PageContent())
        val pages = (0 until pageCount).map { idx ->
            PageEntity(
                id = "${journalId}_p_$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                paperGrainEnabled = true,
                contentJson = if (realisticPayload) templateJson.replace("第 1 页", "第 ${idx + 1} 页") else templateJson,
                updatedAt = now + idx
            )
        }
        targetDb.dao().upsertJournal(journal)
        targetDb.dao().insertPages(pages)
        return pages
    }

    private fun readExplainQueryPlan(database: SupportSQLiteDatabase, sql: String, args: Array<Any>): List<String> {
        val lines = mutableListOf<String>()
        database.query("EXPLAIN QUERY PLAN $sql", args).use { cursor ->
            while (cursor.moveToNext()) {
                val detailIdx = cursor.getColumnIndex("detail")
                val detail = if (detailIdx >= 0) cursor.getString(detailIdx) else cursor.getString(cursor.columnCount - 1)
                lines.add(detail)
            }
        }
        return lines
    }

    private suspend fun awaitEmissionCount(
        emissions: CopyOnWriteArrayList<List<PageEntity>>,
        expectedAtLeast: Int,
        timeoutMs: Long = 5_000L
    ) {
        withTimeout(timeoutMs) {
            while (emissions.size < expectedAtLeast) {
                delay(15)
            }
        }
        // Wait briefly to confirm no extra spurious invalidation emissions arrive
        delay(120)
    }

    @Test
    fun explainQueryPlan_usesCompositeIndexWithoutTempBTree() = runBlocking {
        seedJournalWithPages(db, "j_plan", "索引测试手账", 20, realisticPayload = false)

        val planLines = readExplainQueryPlan(
            db.openHelper.readableDatabase,
            "SELECT * FROM pages WHERE journalId = ? ORDER BY pageIndex ASC",
            arrayOf("j_plan")
        )
        val joined = planLines.joinToString(" | ")
        assertTrue(
            "Expected EXPLAIN QUERY PLAN to use composite index index_pages_journalId_pageIndex, got: $joined",
            joined.contains("index_pages_journalId_pageIndex")
        )
        assertFalse(
            "EXPLAIN QUERY PLAN must not use TEMP B-TREE FOR ORDER BY, got: $joined",
            joined.uppercase().contains("USE TEMP B-TREE FOR ORDER BY")
        )
    }

    @Test
    fun batchDuplicatePages_in100PageJournal_singleEmission_zeroContentJsonRewrites() = runBlocking {
        val initialPages = seedJournalWithPages(db, "j_dup", "复制性能手账", 100)
        installForbidContentJsonUpdateTrigger(db)

        val emissions = CopyOnWriteArrayList<List<PageEntity>>()
        val collectJob = launch(Dispatchers.IO) {
            repo.observePages("j_dup").collect { emissions.add(it) }
        }
        awaitEmissionCount(emissions, 1)

        // Select 20 pages in unsorted order to verify relative ordering is preserved
        val selectedIndices = (5 until 85 step 4).toList()
        assertEquals(20, selectedIndices.size)
        val selectedUnsorted = selectedIndices.reversed().map { initialPages[it] }

        executedSql.clear()
        val created = repo.duplicatePages(selectedUnsorted)
        awaitEmissionCount(emissions, 2)
        collectJob.cancel()

        assertEquals(20, created.size)
        assertEquals(
            "Batch duplicatePages should emit exactly 1 Room Flow update after initial emission",
            2,
            emissions.size
        )

        val afterPages = emissions.last()
        assertEquals(120, afterPages.size)
        assertEquals((0 until 120).toList(), afterPages.map { it.pageIndex })

        // Verify each duplicated page immediately follows its source page with identical contentJson
        selectedIndices.forEach { originalIdx ->
            val origId = initialPages[originalIdx].id
            val pos = afterPages.indexOfFirst { it.id == origId }
            assertTrue(pos >= 0 && pos + 1 < afterPages.size)
            val copy = afterPages[pos + 1]
            assertEquals("${initialPages[originalIdx].title} 副本", copy.title)
            assertEquals(initialPages[originalIdx].contentJson, copy.contentJson)
        }

        // Verify zero INSERT OR REPLACE and zero contentJson UPDATE statements
        val sqlSnapshot = executedSql.toList()
        assertTrue(
            "Must not use INSERT OR REPLACE during duplicatePages",
            sqlSnapshot.none { it.contains("INSERT OR REPLACE", ignoreCase = true) }
        )
        assertTrue(
            "Must not UPDATE contentJson during duplicatePages",
            sqlSnapshot.none { it.contains("UPDATE pages", ignoreCase = true) && it.contains("contentJson", ignoreCase = true) }
        )
    }

    @Test
    fun batchDeleteAndRestore_in100PageJournal_singleEmission_zeroContentJsonRewrites() = runBlocking {
        val initialPages = seedJournalWithPages(db, "j_del", "删除恢复手账", 100)
        installForbidContentJsonUpdateTrigger(db)

        val emissions = CopyOnWriteArrayList<List<PageEntity>>()
        val collectJob = launch(Dispatchers.IO) {
            repo.observePages("j_del").collect { emissions.add(it) }
        }
        awaitEmissionCount(emissions, 1)

        val selectedIndices = (10 until 90 step 4).toList()
        assertEquals(20, selectedIndices.size)
        val selectedPages = selectedIndices.reversed().map { initialPages[it] }
        val selectedIds = selectedPages.map { it.id }.toSet()

        executedSql.clear()
        val snapshot = repo.deletePagesWithSnapshot(selectedPages)
        awaitEmissionCount(emissions, 2)

        assertEquals(20, snapshot.deletedPages.size)
        assertEquals(
            "Batch deletePagesWithSnapshot should emit exactly 1 Room Flow update",
            2,
            emissions.size
        )

        val afterDelete = emissions.last()
        assertEquals(80, afterDelete.size)
        assertEquals((0 until 80).toList(), afterDelete.map { it.pageIndex })
        assertTrue(afterDelete.none { it.id in selectedIds })

        val deleteSql = executedSql.toList()
        val batchDeleteCalls = deleteSql.count {
            it.startsWith("DELETE FROM pages WHERE id IN", ignoreCase = true)
        }
        assertEquals("Expected single chunked DELETE IN statement for 20 pages", 1, batchDeleteCalls)
        assertTrue(deleteSql.none { it.contains("INSERT OR REPLACE", ignoreCase = true) })
        assertTrue(deleteSql.none { it.contains("UPDATE pages", ignoreCase = true) && it.contains("contentJson", ignoreCase = true) })

        // Now restore deleted pages via PR #16 snapshot in a single transaction
        executedSql.clear()
        repo.restoreDeletedPages(snapshot)
        awaitEmissionCount(emissions, 3)
        collectJob.cancel()

        assertEquals(
            "restoreDeletedPages should emit exactly 1 Room Flow update",
            3,
            emissions.size
        )
        val afterRestore = emissions.last()
        assertEquals(initialPages.map { it.id }, afterRestore.map { it.id })
        assertEquals((0 until 100).toList(), afterRestore.map { it.pageIndex })
        selectedIndices.forEach { idx ->
            assertEquals(initialPages[idx].contentJson, afterRestore[idx].contentJson)
        }

        val restoreSql = executedSql.toList()
        assertTrue(restoreSql.none { it.contains("INSERT OR REPLACE", ignoreCase = true) })
        assertTrue(restoreSql.none { it.contains("UPDATE pages", ignoreCase = true) && it.contains("contentJson", ignoreCase = true) })
    }

    @Test
    fun batchMovePagesToJournal_in100PageJournal_singleEmissionPerJournal_zeroContentJsonRewrites() = runBlocking {
        val sourcePages = seedJournalWithPages(db, "j_src", "源手账", 100)
        val targetPages = seedJournalWithPages(db, "j_dst", "目标手账", 5)
        installForbidContentJsonUpdateTrigger(db)

        val srcEmissions = CopyOnWriteArrayList<List<PageEntity>>()
        val dstEmissions = CopyOnWriteArrayList<List<PageEntity>>()
        val srcJob = launch(Dispatchers.IO) { repo.observePages("j_src").collect { srcEmissions.add(it) } }
        val dstJob = launch(Dispatchers.IO) { repo.observePages("j_dst").collect { dstEmissions.add(it) } }
        awaitEmissionCount(srcEmissions, 1)
        awaitEmissionCount(dstEmissions, 1)

        val selectedIndices = (2 until 82 step 4).toList()
        assertEquals(20, selectedIndices.size)
        // Mix in an already-in-target page and unsorted selection order
        val moveInput = selectedIndices.reversed().map { sourcePages[it] } + targetPages[0]

        executedSql.clear()
        repo.movePagesToJournal(moveInput, "j_dst")
        awaitEmissionCount(srcEmissions, 2)
        awaitEmissionCount(dstEmissions, 2)
        srcJob.cancel()
        dstJob.cancel()

        assertEquals("Source journal should emit exactly 1 update", 2, srcEmissions.size)
        assertEquals("Target journal should emit exactly 1 update", 2, dstEmissions.size)

        val srcAfter = srcEmissions.last()
        val dstAfter = dstEmissions.last()
        assertEquals(80, srcAfter.size)
        assertEquals((0 until 80).toList(), srcAfter.map { it.pageIndex })
        assertEquals(25, dstAfter.size)
        assertEquals((0 until 25).toList(), dstAfter.map { it.pageIndex })

        // Verify moved pages were appended in exact relative order with intact contentJson
        val expectedMovedIds = selectedIndices.map { sourcePages[it].id }
        assertEquals(expectedMovedIds, dstAfter.drop(5).map { it.id })
        selectedIndices.forEachIndexed { offset, origIdx ->
            assertEquals(sourcePages[origIdx].contentJson, dstAfter[5 + offset].contentJson)
        }

        val moveSql = executedSql.toList()
        assertTrue(moveSql.none { it.contains("INSERT OR REPLACE", ignoreCase = true) })
        assertTrue(moveSql.none { it.contains("UPDATE pages", ignoreCase = true) && it.contains("contentJson", ignoreCase = true) })
    }

    @Test
    fun createPageAndReorderPages_neverRewriteContentJson() = runBlocking {
        val pages = seedJournalWithPages(db, "j_ops", "新建与重排测试", 10)
        installForbidContentJsonUpdateTrigger(db)

        executedSql.clear()
        val inserted = repo.createPage("j_ops", insertAfterIndex = 2)
        val afterCreate = dao.getPagesForJournalOnce("j_ops")
        assertEquals(11, afterCreate.size)
        assertEquals(inserted.id, afterCreate[3].id)
        assertEquals((0 until 11).toList(), afterCreate.map { it.pageIndex })

        val reorderedIds = afterCreate.reversed().map { it.id }
        repo.reorderPages("j_ops", reorderedIds)
        val afterReorder = dao.getPagesForJournalOnce("j_ops")
        assertEquals(reorderedIds, afterReorder.map { it.id })
        assertEquals((0 until 11).toList(), afterReorder.map { it.pageIndex })

        val sqlSnapshot = executedSql.toList()
        assertTrue(sqlSnapshot.none { it.contains("INSERT OR REPLACE", ignoreCase = true) })
        assertTrue(sqlSnapshot.none { it.contains("UPDATE pages", ignoreCase = true) && it.contains("contentJson", ignoreCase = true) })
    }

    @Test
    fun batchDelete_over500Pages_chunksSafelyBelowSqliteBindLimit() = runBlocking {
        val pages = seedJournalWithPages(db, "j_big", "超大选区手账", 555, realisticPayload = false)
        installForbidContentJsonUpdateTrigger(db)

        executedSql.clear()
        val toDelete = pages.take(550)
        val snapshot = repo.deletePagesWithSnapshot(toDelete)

        assertEquals(550, snapshot.deletedPages.size)
        val remaining = dao.getPagesForJournalOnce("j_big")
        assertEquals(5, remaining.size)
        assertEquals((0 until 5).toList(), remaining.map { it.pageIndex })
        assertEquals(pages.takeLast(5).map { it.id }, remaining.map { it.id })

        val deleteInCount = executedSql.count {
            it.startsWith("DELETE FROM pages WHERE id IN", ignoreCase = true)
        }
        assertEquals("550 IDs with chunk size 500 should execute 2 DELETE IN batches", 2, deleteInCount)
    }

    @Test
    fun deleteAllAndMoveAllPages_atomicallyCreateBlankReplacementWithoutExposingEmptyList() = runBlocking {
        val srcDeletePages = seedJournalWithPages(db, "j_empty_del", "全删源手账", 5, realisticPayload = false)
        val delEmissions = CopyOnWriteArrayList<List<PageEntity>>()
        val delJob = launch(Dispatchers.IO) { repo.observePages("j_empty_del").collect { delEmissions.add(it) } }
        awaitEmissionCount(delEmissions, 1)

        val snapshot = repo.deletePagesWithSnapshot(srcDeletePages)
        awaitEmissionCount(delEmissions, 2)
        delJob.cancel()

        assertTrue("Observer must never observe an empty journal on full delete", delEmissions.none { it.isEmpty() })
        assertEquals(1, delEmissions.last().size)
        assertEquals(snapshot.autoCreatedReplacementPageId, delEmissions.last().single().id)
        assertEquals(0, delEmissions.last().single().pageIndex)

        val srcMovePages = seedJournalWithPages(db, "j_empty_move", "全移源手账", 4, realisticPayload = false)
        seedJournalWithPages(db, "j_move_dst", "全移目标手账", 2, realisticPayload = false)
        val moveEmissions = CopyOnWriteArrayList<List<PageEntity>>()
        val moveJob = launch(Dispatchers.IO) { repo.observePages("j_empty_move").collect { moveEmissions.add(it) } }
        awaitEmissionCount(moveEmissions, 1)

        repo.movePagesToJournal(srcMovePages, "j_move_dst")
        awaitEmissionCount(moveEmissions, 2)
        moveJob.cancel()

        assertTrue("Observer must never observe an empty journal on full move", moveEmissions.none { it.isEmpty() })
        assertEquals(1, moveEmissions.last().size)
        assertTrue(moveEmissions.last().single().id !in srcMovePages.map { it.id })
        assertEquals(0, moveEmissions.last().single().pageIndex)
        assertEquals(6, dao.getPagesForJournalOnce("j_move_dst").size)
    }

    @Test
    fun migration1To2_preservesAllDataAndCreatesCompositeIndex() = runBlocking {
        val dbName = "migration_test_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val richJson = buildRealisticContentJson(42)

        // 1. Create a real version-1 database matching the pre-migration Room schema
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `journals` (
                                `id` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `coverType` TEXT NOT NULL,
                                `coverValue` TEXT NOT NULL,
                                `defaultTemplate` TEXT NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `deletedAt` INTEGER,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pages` (
                                `id` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `paperTemplate` TEXT NOT NULL,
                                `paperGrainEnabled` INTEGER NOT NULL,
                                `contentJson` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                PRIMARY KEY(`id`),
                                FOREIGN KEY(`journalId`) REFERENCES `journals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_pages_journalId` ON `pages` (`journalId`)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        v1Helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO journals VALUES ('j_v1_a', '旧版手账 A', 'BUILTIN', 'cloth_espresso', 'PURE_WHITE', 0, 1000, 2000, NULL)"
            )
            execSQL(
                "INSERT INTO journals VALUES ('j_v1_b', '旧版手账 B', 'BUILTIN', 'cloth_sage', 'DOT_GRID', 1, 1500, 2500, NULL)"
            )
            for (i in 0 until 4) {
                execSQL(
                    "INSERT INTO pages VALUES (?, 'j_v1_a', ?, ?, 'PURE_WHITE', 1, ?, ?)",
                    arrayOf<Any>("p_v1_a_$i", i, "旧版第 ${i + 1} 页", richJson, 2000L + i)
                )
            }
            execSQL(
                "INSERT INTO pages VALUES ('p_v1_b_0', 'j_v1_b', 0, 'B 第一页', 'DOT_GRID', 1, ?, 2500)",
                arrayOf(richJson)
            )
        }
        v1Helper.close()

        // 2. Open with Room at latest version (8) using MIGRATION_1_2 .. MIGRATION_7_8 (without destructive fallback)
        val migratedDb = Room.databaseBuilder(context, InkPaperDatabase::class.java, dbName)
            .addMigrations(
                InkPaperDatabase.MIGRATION_1_2,
                InkPaperDatabase.MIGRATION_2_3,
                InkPaperDatabase.MIGRATION_3_4,
                InkPaperDatabase.MIGRATION_4_5,
                InkPaperDatabase.MIGRATION_5_6,
                InkPaperDatabase.MIGRATION_6_7,
                InkPaperDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()

        try {
            val journals = migratedDb.dao().getAllJournalsOnce()
            assertEquals(listOf("j_v1_a", "j_v1_b"), journals.map { it.id })

            val pagesA = migratedDb.dao().getPagesForJournalOnce("j_v1_a")
            assertEquals(4, pagesA.size)
            assertEquals(listOf(0, 1, 2, 3), pagesA.map { it.pageIndex })
            pagesA.forEach {
                assertEquals(richJson, it.contentJson)
                assertEquals("第 43 页真实笔迹与便签负载", it.noteSearchText)
            }

            val pagesB = migratedDb.dao().getPagesForJournalOnce("j_v1_b")
            assertEquals(1, pagesB.size)
            assertEquals(richJson, pagesB.single().contentJson)
            assertEquals("第 43 页真实笔迹与便签负载", pagesB.single().noteSearchText)

            // Verify composite index exists and old single-column index is dropped
            val indexNames = mutableSetOf<String>()
            migratedDb.openHelper.readableDatabase.query("PRAGMA index_list(`pages`)").use { c ->
                val nameCol = c.getColumnIndex("name")
                while (c.moveToNext()) {
                    indexNames.add(c.getString(nameCol))
                }
            }
            assertTrue("Composite index must exist after migration", "index_pages_journalId_pageIndex" in indexNames)
            assertTrue("Photo index must exist after migration", "index_pages_hasPhotos" in indexNames)
            assertFalse("Legacy single-column index must be dropped", "index_pages_journalId" in indexNames)

            val plan = readExplainQueryPlan(
                migratedDb.openHelper.readableDatabase,
                "SELECT * FROM pages WHERE journalId = ? ORDER BY pageIndex ASC",
                arrayOf("j_v1_a")
            ).joinToString(" | ")
            assertTrue("Migrated DB must use composite index: $plan", plan.contains("index_pages_journalId_pageIndex"))
            assertFalse("Migrated DB must not use temp B-tree: $plan", plan.uppercase().contains("USE TEMP B-TREE FOR ORDER BY"))
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migration2To3_backfillsNoteSearchTextAndExcludesJsonMetadata() = runBlocking {
        val dbName = "migration_v2_v3_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val multiNoteJson = repo.serializePageContent(
            PageContent(
                strokes = listOf(
                    CanvasStroke(
                        id = "s_v2_1",
                        tool = BrushTool.FOUNTAIN_PEN.name,
                        colorArgb = 0xFF1F1C19L,
                        baseSize = 4f,
                        opacity = 1f,
                        points = listOf(StrokePoint(x = 0.1f, y = 0.2f, pressure = 0.7f, timestamp = 1000L))
                    )
                ),
                photos = listOf(
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_v2_1",
                        filePath = "/storage/emulated/0/DCIM/FOUNTAIN_PEN_photo.png",
                        centerX = 0.5f,
                        centerY = 0.5f
                    )
                ),
                notes = listOf(
                    CanvasTextNote(id = "n1", text = "  春季复盘\n  重点整理  ", x = 0.1f, y = 0.1f),
                    CanvasTextNote(id = "n2", text = "   ", x = 0.2f, y = 0.2f),
                    CanvasTextNote(id = "n3", text = "Design   System   Guide", x = 0.3f, y = 0.3f)
                )
            )
        )
        val strokeOnlyJson = repo.serializePageContent(
            PageContent(
                strokes = listOf(
                    CanvasStroke(
                        id = "s_v2_2",
                        tool = BrushTool.WATERCOLOR.name,
                        colorArgb = 0xFF224466L,
                        baseSize = 8f,
                        opacity = 0.8f,
                        points = listOf(StrokePoint(x = 0.4f, y = 0.5f, pressure = 0.6f, timestamp = 1200L))
                    )
                )
            )
        )

        val v2Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `journals` (
                                `id` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `coverType` TEXT NOT NULL,
                                `coverValue` TEXT NOT NULL,
                                `defaultTemplate` TEXT NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `deletedAt` INTEGER,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pages` (
                                `id` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `paperTemplate` TEXT NOT NULL,
                                `paperGrainEnabled` INTEGER NOT NULL,
                                `contentJson` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                PRIMARY KEY(`id`),
                                FOREIGN KEY(`journalId`) REFERENCES `journals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_pages_journalId_pageIndex` ON `pages` (`journalId`, `pageIndex`)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        v2Helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO journals VALUES ('j_v2', '历史手账', 'BUILTIN', 'cloth_espresso', 'PURE_WHITE', 0, 1000, 2000, NULL)"
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v2_notes', 'j_v2', 0, '历史便签页', 'PURE_WHITE', 1, ?, 3000)",
                arrayOf(multiNoteJson)
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v2_strokes', 'j_v2', 1, '纯手绘页', 'PURE_WHITE', 1, ?, 2900)",
                arrayOf(strokeOnlyJson)
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v2_broken', 'j_v2', 2, '损坏JSON页', 'PURE_WHITE', 1, '{malformed', 2800)"
            )
        }
        v2Helper.close()

        val migratedDb = Room.databaseBuilder(context, InkPaperDatabase::class.java, dbName)
            .addMigrations(
                InkPaperDatabase.MIGRATION_1_2,
                InkPaperDatabase.MIGRATION_2_3,
                InkPaperDatabase.MIGRATION_3_4,
                InkPaperDatabase.MIGRATION_4_5,
                InkPaperDatabase.MIGRATION_5_6,
                InkPaperDatabase.MIGRATION_6_7,
                InkPaperDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()

        try {
            val migratedRepo = InkPaperRepository(context, migratedDb.dao(), prefs, migratedDb)
            val notePage = migratedDb.dao().getPageById("p_v2_notes")
            val strokePage = migratedDb.dao().getPageById("p_v2_strokes")
            val brokenPage = migratedDb.dao().getPageById("p_v2_broken")

            assertEquals("春季复盘 重点整理\nDesign System Guide", notePage?.noteSearchText)
            assertEquals("", strokePage?.noteSearchText)
            assertEquals("", brokenPage?.noteSearchText)

            // Searchable immediately after migration with zero JSON/brush/photo false positives
            val cnPage = migratedRepo.searchPagesPaged("春季复盘", limit = 12, offset = 0)
            assertEquals(1, cnPage.totalCount)
            assertEquals(listOf("p_v2_notes"), cnPage.items.map { it.id })
            assertTrue(cnPage.items.single().matchedNoteSnippet?.contains("春季复盘") == true)

            val enPage = migratedRepo.searchPagesPaged("design system", limit = 12, offset = 0)
            assertEquals(1, enPage.totalCount)
            assertEquals(listOf("p_v2_notes"), enPage.items.map { it.id })

            for (metadataQuery in listOf("FOUNTAIN_PEN", "WATERCOLOR", "strokes", "colorArgb", "FOUNTAIN_PEN_photo.png")) {
                val res = migratedRepo.searchPagesPaged(metadataQuery, limit = 12, offset = 0)
                assertEquals("Metadata query '$metadataQuery' must return 0 matches", 0, res.totalCount)
                assertTrue(res.items.isEmpty())
            }
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migration3To4_createsSearchIndexTableIndicesTriggersAndBackfillsExistingPages() = runBlocking {
        val dbName = "migration_v3_v4_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val largeJson = buildRealisticContentJson(7, strokeCount = 16, pointsPerStroke = 32)
        val v3Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `journals` (
                                `id` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `coverType` TEXT NOT NULL,
                                `coverValue` TEXT NOT NULL,
                                `defaultTemplate` TEXT NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `deletedAt` INTEGER,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pages` (
                                `id` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `paperTemplate` TEXT NOT NULL,
                                `paperGrainEnabled` INTEGER NOT NULL,
                                `contentJson` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `noteSearchText` TEXT NOT NULL DEFAULT '',
                                PRIMARY KEY(`id`),
                                FOREIGN KEY(`journalId`) REFERENCES `journals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_pages_journalId_pageIndex` ON `pages` (`journalId`, `pageIndex`)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        v3Helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO journals VALUES ('j_v3_active', '活跃画册', 'BUILTIN', 'cloth_espresso', 'PURE_WHITE', 0, 1000, 2000, NULL)"
            )
            execSQL(
                "INSERT INTO journals VALUES ('j_v3_target', '目标画册', 'BUILTIN', 'cloth_sage', 'DOT_GRID', 1, 1000, 2000, NULL)"
            )
            execSQL(
                "INSERT INTO journals VALUES ('j_v3_trash', '回收站画册', 'BUILTIN', 'cloth_sage', 'DOT_GRID', 2, 1000, 2000, 9999)"
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v3_1', 'j_v3_active', 0, '历史标题 Alpha', 'PURE_WHITE', 1, ?, 3000, '历史笔记：京都红叶指南')",
                arrayOf<Any>(largeJson)
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v3_2', 'j_v3_active', 1, '历史标题 Beta', 'PURE_WHITE', 1, ?, 3100, 'Architecture Review Notes')",
                arrayOf<Any>(largeJson)
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v3_trash', 'j_v3_trash', 0, '回收站页', 'PURE_WHITE', 1, ?, 3200, '京都红叶隐藏页')",
                arrayOf<Any>(largeJson)
            )
        }
        v3Helper.close()

        val migratedDb = Room.databaseBuilder(context, InkPaperDatabase::class.java, dbName)
            .addMigrations(
                InkPaperDatabase.MIGRATION_1_2,
                InkPaperDatabase.MIGRATION_2_3,
                InkPaperDatabase.MIGRATION_3_4,
                InkPaperDatabase.MIGRATION_4_5,
                InkPaperDatabase.MIGRATION_5_6,
                InkPaperDatabase.MIGRATION_6_7,
                InkPaperDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()

        try {
            val readable = migratedDb.openHelper.readableDatabase

            // 1. Verify indices on journals and page_search_index
            val journalIndexes = mutableSetOf<String>()
            readable.query("PRAGMA index_list(`journals`)").use { c ->
                val nameCol = c.getColumnIndexOrThrow("name")
                while (c.moveToNext()) journalIndexes.add(c.getString(nameCol))
            }
            assertTrue("journals.deletedAt index must exist", "index_journals_deletedAt" in journalIndexes)

            val searchIndexes = mutableSetOf<String>()
            readable.query("PRAGMA index_list(`page_search_index`)").use { c ->
                val nameCol = c.getColumnIndexOrThrow("name")
                while (c.moveToNext()) searchIndexes.add(c.getString(nameCol))
            }
            assertTrue("page_search_index.updatedAt index must exist", "index_page_search_index_updatedAt" in searchIndexes)
            assertTrue("page_search_index.journalId index must exist", "index_page_search_index_journalId" in searchIndexes)

            // 2. Verify all 4 sync triggers were created during MIGRATION_3_4
            val triggerNames = mutableSetOf<String>()
            readable.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { c ->
                while (c.moveToNext()) triggerNames.add(c.getString(0))
            }
            assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_INSERT in triggerNames)
            assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_UPDATE in triggerNames)
            assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_DELETE in triggerNames)
            assertTrue(InkPaperDatabase.TRIGGER_JOURNALS_SEARCH_INDEX_DELETE in triggerNames)

            // 3. Verify all 3 historical pages were backfilled into page_search_index
            readable.query("SELECT COUNT(*) FROM page_search_index").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(3, c.getInt(0))
            }

            // 4. Verify immediate searchability (Chinese, English case-insensitive, trashed excluded)
            val migratedRepo = InkPaperRepository(context, migratedDb.dao(), prefs, migratedDb)
            val cnHits = migratedRepo.searchPagesPaged("京都红叶", limit = 12, offset = 0)
            assertEquals(1, cnHits.totalCount)
            assertEquals(listOf("p_v3_1"), cnHits.items.map { it.id })

            val enHits = migratedRepo.searchPagesPaged("architecture review", limit = 12, offset = 0)
            assertEquals(1, enHits.totalCount)
            assertEquals(listOf("p_v3_2"), enHits.items.map { it.id })

            // 5. Verify triggers stay in sync on INSERT, UPDATE, MOVE, DELETE, and journal cascade DELETE
            val created = migratedRepo.createPage("j_v3_active")
            migratedRepo.savePageContent(
                created.id,
                PageContent(notes = listOf(CanvasTextNote(id = "n_new", text = "迁移后新增同步词", x = 0.1f, y = 0.1f)))
            )
            assertEquals(listOf(created.id), migratedRepo.searchPagesPaged("新增同步词").items.map { it.id })

            migratedRepo.movePageToJournal(created.id, "j_v3_target")
            val movedHit = migratedRepo.searchPagesPaged("新增同步词").items.single()
            assertEquals("j_v3_target", movedHit.journalId)
            assertEquals(0, movedHit.pageIndex)

            migratedRepo.restoreJournal("j_v3_trash")
            assertEquals(2, migratedRepo.searchPagesPaged("京都红叶").totalCount)

            migratedRepo.permanentlyDeleteJournal("j_v3_target")
            assertEquals(0, migratedRepo.searchPagesPaged("新增同步词").totalCount)
            readable.query("SELECT COUNT(*) FROM page_search_index WHERE pageId = ?", arrayOf(created.id)).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migration4To5_backfillsLargeLibraryInBatchesAndHandlesRelativeAbsoluteAndMalformedJson() = runBlocking {
        val dbName = "migration_v4_v5_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val totalPages = InkPaperDatabase.MIGRATION_4_5_BACKFILL_BATCH_SIZE * 3 + 11 // spans 4 batches
        val strokeOnlyJson = buildRealisticContentJson(1, strokeCount = 12, pointsPerStroke = 24)
        val absPhotoJson = repo.serializePageContent(
            PageContent(
                photos = listOf(
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_abs",
                        filePath = "/data/user/0/com.example/files/collage/abs_photo.jpg",
                        centerX = 0.5f,
                        centerY = 0.5f
                    )
                )
            )
        )
        val multiMixedPhotoJson = repo.serializePageContent(
            PageContent(
                photos = listOf(
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_1",
                        filePath = "collage/zeta.png",
                        centerX = 0.2f,
                        centerY = 0.2f
                    ),
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_2",
                        filePath = "/data/user/0/com.example/files/collage/alpha.jpg",
                        centerX = 0.5f,
                        centerY = 0.5f
                    ),
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_dup",
                        filePath = "collage/zeta.png",
                        centerX = 0.8f,
                        centerY = 0.8f
                    ),
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_traversal",
                        filePath = "/data/user/0/com.example/files/collage/../covers/evil.jpg",
                        centerX = 0.4f,
                        centerY = 0.4f
                    )
                )
            )
        )
        val externalOnlyJson = repo.serializePageContent(
            PageContent(
                photos = listOf(
                    com.example.data.model.CollagePhotoItem(
                        id = "ph_ext",
                        filePath = "/storage/emulated/0/DCIM/outside.png",
                        centerX = 0.5f,
                        centerY = 0.5f
                    )
                )
            )
        )

        val v4Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `journals` (
                                `id` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `coverType` TEXT NOT NULL,
                                `coverValue` TEXT NOT NULL,
                                `defaultTemplate` TEXT NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `deletedAt` INTEGER,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_journals_deletedAt` ON `journals` (`deletedAt`)"
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pages` (
                                `id` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `paperTemplate` TEXT NOT NULL,
                                `paperGrainEnabled` INTEGER NOT NULL,
                                `contentJson` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `noteSearchText` TEXT NOT NULL DEFAULT '',
                                PRIMARY KEY(`id`),
                                FOREIGN KEY(`journalId`) REFERENCES `journals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_pages_journalId_pageIndex` ON `pages` (`journalId`, `pageIndex`)"
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `page_search_index` (
                                `pageId` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `noteSearchText` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                PRIMARY KEY(`pageId`),
                                FOREIGN KEY(`pageId`) REFERENCES `pages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_page_search_index_updatedAt` ON `page_search_index` (`updatedAt`)"
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_page_search_index_journalId` ON `page_search_index` (`journalId`)"
                        )
                        InkPaperDatabase.installSearchIndexTriggers(db)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        v4Helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO journals VALUES ('j_v4_batch', '大库迁移手账', 'BUILTIN', 'cloth_espresso', 'PURE_WHITE', 0, 1000, 2000, NULL)"
            )
            for (i in 0 until totalPages) {
                val pageId = "p_v4_%04d".format(i)
                val json = when (i) {
                    0 -> absPhotoJson
                    InkPaperDatabase.MIGRATION_4_5_BACKFILL_BATCH_SIZE -> multiMixedPhotoJson
                    InkPaperDatabase.MIGRATION_4_5_BACKFILL_BATCH_SIZE * 2 + 3 -> externalOnlyJson
                    totalPages - 2 -> "{malformed \"photos\" \"filePath\""
                    totalPages - 1 -> absPhotoJson.replace("abs_photo.jpg", "tail_photo.webp")
                    else -> strokeOnlyJson
                }
                execSQL(
                    "INSERT INTO pages VALUES (?, 'j_v4_batch', ?, ?, 'PURE_WHITE', 1, ?, ?, ?)",
                    arrayOf<Any>(pageId, i, "第 ${i + 1} 页", json, 3000L + i, "索引词_$i")
                )
            }
        }
        v4Helper.close()

        val migratedDb = Room.databaseBuilder(context, InkPaperDatabase::class.java, dbName)
            .addMigrations(
                InkPaperDatabase.MIGRATION_1_2,
                InkPaperDatabase.MIGRATION_2_3,
                InkPaperDatabase.MIGRATION_3_4,
                InkPaperDatabase.MIGRATION_4_5,
                InkPaperDatabase.MIGRATION_5_6,
                InkPaperDatabase.MIGRATION_6_7,
                InkPaperDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()

        try {
            val readable = migratedDb.openHelper.readableDatabase

            // 1. Verify index_pages_hasPhotos exists and is used by EXPLAIN QUERY PLAN
            val pageIndexes = mutableSetOf<String>()
            readable.query("PRAGMA index_list(`pages`)").use { c ->
                val nameCol = c.getColumnIndexOrThrow("name")
                while (c.moveToNext()) pageIndexes.add(c.getString(nameCol))
            }
            assertTrue("index_pages_hasPhotos must exist after MIGRATION_4_5", "index_pages_hasPhotos" in pageIndexes)

            val queryPlan = readExplainQueryPlan(
                readable,
                "SELECT photoFileNames FROM pages WHERE hasPhotos = 1",
                emptyArray()
            ).joinToString(" | ")
            assertTrue(
                "Expected query plan to use index_pages_hasPhotos, got: $queryPlan",
                queryPlan.contains("index_pages_hasPhotos")
            )

            // 2. Verify backfilled values across batch boundaries
            val pAbs = migratedDb.dao().getPageById("p_v4_0000")!!
            assertTrue(pAbs.hasPhotos)
            assertEquals("abs_photo.jpg", pAbs.photoFileNames)

            val pMixed = migratedDb.dao().getPageById(
                "p_v4_%04d".format(InkPaperDatabase.MIGRATION_4_5_BACKFILL_BATCH_SIZE)
            )!!
            assertTrue(pMixed.hasPhotos)
            assertEquals("alpha.jpg\nzeta.png", pMixed.photoFileNames)

            val pExternal = migratedDb.dao().getPageById(
                "p_v4_%04d".format(InkPaperDatabase.MIGRATION_4_5_BACKFILL_BATCH_SIZE * 2 + 3)
            )!!
            assertFalse(pExternal.hasPhotos)
            assertEquals("", pExternal.photoFileNames)

            val pMalformed = migratedDb.dao().getPageById("p_v4_%04d".format(totalPages - 2))!!
            assertFalse(pMalformed.hasPhotos)
            assertEquals("", pMalformed.photoFileNames)

            val pTail = migratedDb.dao().getPageById("p_v4_%04d".format(totalPages - 1))!!
            assertTrue(pTail.hasPhotos)
            assertEquals("tail_photo.webp", pTail.photoFileNames)

            val indexedSummaries = migratedDb.dao().getPhotoFileNamesForPagesWithPhotos()
            assertEquals(3, indexedSummaries.size)
            assertEquals(
                setOf("abs_photo.jpg", "alpha.jpg", "zeta.png", "tail_photo.webp"),
                indexedSummaries.flatMap { PagePhotoPathExtractor.parsePhotoFileNames(it) }.toSet()
            )

            // 3. Verify MIGRATION_3_4 search index table & triggers remained intact
            readable.query("SELECT COUNT(*) FROM page_search_index").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(totalPages, c.getInt(0))
            }
            val migratedRepo = InkPaperRepository(context, migratedDb.dao(), prefs, migratedDb)
            val searchHit = migratedRepo.searchPagesPaged("索引词_0")
            assertEquals(1, searchHit.totalCount)
            assertEquals("p_v4_0000", searchHit.items.single().id)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun benchmark_100Pages_20Selected_beforeVsAfter() = runBlocking {
        // Simulates legacy per-page loop outside transaction using upsertPages (REPLACE)
        suspend fun runLegacyDuplicate(targetDao: InkPaperDao, selected: List<PageEntity>) {
            val now = System.currentTimeMillis()
            selected.forEach { page ->
                val existing = targetDao.getPagesForJournalOnce(page.journalId)
                val copy = page.copy(id = "p_${UUID.randomUUID()}", title = "${page.title} 副本", updatedAt = now)
                val insertAt = (page.pageIndex + 1).coerceIn(0, existing.size)
                val reindexed = existing.toMutableList().apply { add(insertAt, copy) }
                    .mapIndexed { idx, p -> p.copy(pageIndex = idx) }
                targetDao.upsertPages(reindexed)
            }
        }

        suspend fun runLegacyDelete(targetDao: InkPaperDao, selected: List<PageEntity>) {
            selected.forEach { page ->
                targetDao.deletePageById(page.id)
                val remaining = targetDao.getPagesForJournalOnce(page.journalId)
                targetDao.upsertPages(remaining.mapIndexed { idx, p -> p.copy(pageIndex = idx) })
            }
        }

        suspend fun runLegacyMove(targetDao: InkPaperDao, selected: List<PageEntity>, targetJournalId: String) {
            val now = System.currentTimeMillis()
            selected.forEach { page ->
                val targetPages = targetDao.getPagesForJournalOnce(targetJournalId)
                targetDao.upsertPage(page.copy(journalId = targetJournalId, pageIndex = targetPages.size, updatedAt = now))
                val sourceRemaining = targetDao.getPagesForJournalOnce(page.journalId)
                targetDao.upsertPages(sourceRemaining.mapIndexed { idx, p -> p.copy(pageIndex = idx) })
            }
        }

        data class BenchResult(val label: String, val elapsedMs: Double, val sqlCount: Int)

        suspend fun measure(
            label: String,
            block: suspend (InkPaperDatabase, InkPaperRepository, List<PageEntity>) -> Unit
        ): BenchResult {
            val log = CopyOnWriteArrayList<String>()
            val benchDb = buildTrackedInMemoryDb(log)
            val benchRepo = InkPaperRepository(context, benchDb.dao(), prefs, benchDb)
            try {
                val pages = seedJournalWithPages(benchDb, "j_bench_src", "基准源手账", 100)
                seedJournalWithPages(benchDb, "j_bench_dst", "基准目标手账", 10)
                val selected = (5 until 85 step 4).map { pages[it] }
                log.clear()
                val startNs = System.nanoTime()
                block(benchDb, benchRepo, selected)
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                // Drain query callback executor so SQL count is exact
                queryExecutor.submit {}.get()
                return BenchResult(label, elapsedMs, log.size)
            } finally {
                benchDb.close()
            }
        }

        val dupBefore = measure("duplicate_before") { d, _, sel -> runLegacyDuplicate(d.dao(), sel) }
        val dupAfter = measure("duplicate_after") { _, r, sel -> r.duplicatePages(sel) }

        val delBefore = measure("delete_before") { d, _, sel -> runLegacyDelete(d.dao(), sel) }
        val delAfter = measure("delete_after") { _, r, sel -> r.deletePagesWithSnapshot(sel) }

        val moveBefore = measure("move_before") { d, _, sel -> runLegacyMove(d.dao(), sel, "j_bench_dst") }
        val moveAfter = measure("move_after") { _, r, sel -> r.movePagesToJournal(sel, "j_bench_dst") }

        println("=== BENCHMARK (N=100 pages, K=20 selected) ===")
        println("Duplicate: before=${"%.2f".format(dupBefore.elapsedMs)}ms (${dupBefore.sqlCount} SQL) -> after=${"%.2f".format(dupAfter.elapsedMs)}ms (${dupAfter.sqlCount} SQL)")
        println("Delete:    before=${"%.2f".format(delBefore.elapsedMs)}ms (${delBefore.sqlCount} SQL) -> after=${"%.2f".format(delAfter.elapsedMs)}ms (${delAfter.sqlCount} SQL)")
        println("Move:      before=${"%.2f".format(moveBefore.elapsedMs)}ms (${moveBefore.sqlCount} SQL) -> after=${"%.2f".format(moveAfter.elapsedMs)}ms (${moveAfter.sqlCount} SQL)")

        assertTrue("Duplicate SQL statements should decrease significantly", dupAfter.sqlCount < dupBefore.sqlCount / 5)
        assertTrue("Delete SQL statements should decrease significantly", delAfter.sqlCount < delBefore.sqlCount / 5)
        assertTrue("Move SQL statements should decrease significantly", moveAfter.sqlCount < moveBefore.sqlCount / 5)
    }

    @Test
    fun journalTemplateSnapshot_restoresHeterogeneousPagesAndSafelyHandlesAddedAndDeletedPages() = runBlocking {
        val now = 1_700_000_000_000L
        val journalId = "j_tmpl_snap"
        dao.upsertJournal(
            JournalEntity(
                id = journalId,
                title = "模板快照测试本",
                coverType = "COLOR",
                coverValue = "#28A994",
                defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
                sortOrder = 0,
                createdAt = now,
                updatedAt = now
            )
        )
        dao.insertPages(
            listOf(
                PageEntity(
                    id = "p1",
                    journalId = journalId,
                    pageIndex = 0,
                    title = "第 1 页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    contentJson = "{}",
                    updatedAt = now
                ),
                PageEntity(
                    id = "p2",
                    journalId = journalId,
                    pageIndex = 1,
                    title = "第 2 页",
                    paperTemplate = PaperTemplate.DOT_GRID.name,
                    contentJson = "{}",
                    updatedAt = now
                ),
                PageEntity(
                    id = "p3",
                    journalId = journalId,
                    pageIndex = 2,
                    title = "第 3 页",
                    paperTemplate = PaperTemplate.RULED_LINES.name,
                    contentJson = "{}",
                    updatedAt = now
                )
            )
        )

        val snapshot = repo.getJournalTemplateSnapshot(journalId)
        requireNotNull(snapshot)
        assertEquals(PaperTemplate.CREAM_JOURNAL, snapshot.defaultTemplate)
        assertEquals(
            mapOf(
                "p1" to PaperTemplate.PURE_WHITE,
                "p2" to PaperTemplate.DOT_GRID,
                "p3" to PaperTemplate.RULED_LINES
            ),
            snapshot.pageTemplates
        )

        // Apply SQUARE_GRID to the whole journal
        repo.setPageTemplate("p1", PaperTemplate.SQUARE_GRID, applyToJournalId = journalId)
        assertEquals(PaperTemplate.SQUARE_GRID.name, dao.getJournalById(journalId)?.defaultTemplate)
        assertEquals(
            mapOf(
                "p1" to PaperTemplate.SQUARE_GRID.name,
                "p2" to PaperTemplate.SQUARE_GRID.name,
                "p3" to PaperTemplate.SQUARE_GRID.name
            ),
            dao.getPagesForJournalOnce(journalId).associate { it.id to it.paperTemplate }
        )

        // Delete p3 and insert a newly added p4 before restoring the snapshot
        dao.deletePageById("p3")
        dao.insertPage(
            PageEntity(
                id = "p4",
                journalId = journalId,
                pageIndex = 2,
                title = "新增第 4 页",
                paperTemplate = PaperTemplate.SQUARE_GRID.name,
                contentJson = "{}",
                updatedAt = now + 10L
            )
        )

        repo.restoreJournalTemplateSnapshot(snapshot)

        assertEquals(PaperTemplate.CREAM_JOURNAL.name, dao.getJournalById(journalId)?.defaultTemplate)
        assertEquals(
            mapOf(
                "p1" to PaperTemplate.PURE_WHITE.name,
                "p2" to PaperTemplate.DOT_GRID.name,
                "p4" to PaperTemplate.SQUARE_GRID.name
            ),
            dao.getPagesForJournalOnce(journalId).associate { it.id to it.paperTemplate }
        )
    }

    @Test
    fun batchSqlScaling_100And300Pages_chunkedStatementsAndZeroContentJsonRewrites() = runBlocking {
        installForbidContentJsonUpdateTrigger(db)

        fun drainAndClearSql() {
            queryExecutor.submit {}.get()
            executedSql.clear()
        }

        fun snapshotSql(): List<String> {
            queryExecutor.submit {}.get()
            return executedSql.toList()
        }

        fun countPageUpdates(sqlList: List<String>): Int =
            sqlList.count { it.trim().startsWith("UPDATE pages", ignoreCase = true) }

        for (pageCount in listOf(100, 300)) {
            val expectedIndexChunks = (pageCount + InkPaperRepository.SQLITE_BATCH_CASE_UPDATE_CHUNK_SIZE - 1) /
                InkPaperRepository.SQLITE_BATCH_CASE_UPDATE_CHUNK_SIZE
            val srcId = "j_scale_src_$pageCount"
            val dstId = "j_scale_dst_$pageCount"
            val pages = seedJournalWithPages(db, srcId, "规模测试本_$pageCount", pageCount, realisticPayload = false)
            seedJournalWithPages(db, dstId, "目标规模本_$pageCount", 2, realisticPayload = false)

            // 1. Batch lightweight projection read (getPageJournalProjectionsByIds)
            drainAndClearSql()
            val projections = repo.getPageJournalProjectionsByIds(pages.map { it.id })
            val projSql = snapshotSql()
            assertEquals(pageCount, projections.size)
            assertEquals(pages.map { it.id }, projections.map { it.id })
            val pageSelects = projSql.filter {
                val upper = it.trim().uppercase()
                upper.startsWith("SELECT") && (upper.contains("FROM PAGES") || upper.contains("FROM `PAGES`"))
            }
            assertEquals("Expected single chunked IN query for $pageCount pages", 1, pageSelects.size)
            assertTrue(
                "Projection query must not select * or contentJson: $pageSelects",
                pageSelects.none { it.contains("*") || it.contains("contentJson", ignoreCase = true) }
            )

            // 2. reorderPages (reverse entire journal -> all pageCount indices change)
            drainAndClearSql()
            val reversedIds = pages.map { it.id }.reversed()
            val reorderStartNs = System.nanoTime()
            repo.reorderPages(srcId, reversedIds)
            val reorderMs = (System.nanoTime() - reorderStartNs) / 1_000_000.0
            val reorderUpdates = countPageUpdates(snapshotSql())
            assertTrue(
                "reorderPages($pageCount) should use <= $expectedIndexChunks UPDATEs, got $reorderUpdates",
                reorderUpdates in 1..expectedIndexChunks
            )
            assertEquals(reversedIds, dao.getPageIdsForJournalOnce(srcId))

            // 3. createPage near front (insertAfterIndex = 0 -> shifts pageCount - 1 pages)
            drainAndClearSql()
            val created = repo.createPage(srcId, insertAfterIndex = 0)
            val createUpdates = countPageUpdates(snapshotSql())
            assertTrue(
                "createPage($pageCount) should use <= $expectedIndexChunks UPDATEs, got $createUpdates",
                createUpdates in 1..expectedIndexChunks
            )
            assertEquals(1, dao.getPageById(created.id)?.pageIndex)

            // 4. duplicatePages (duplicate first 10 pages -> shifts tail)
            val currentBeforeDup = dao.getPagesForJournalOnce(srcId)
            drainAndClearSql()
            val duplicated = repo.duplicatePages(currentBeforeDup.take(10))
            val dupUpdates = countPageUpdates(snapshotSql())
            assertEquals(10, duplicated.size)
            assertTrue(
                "duplicatePages($pageCount) should use <= ${expectedIndexChunks + 1} UPDATEs, got $dupUpdates",
                dupUpdates in 1..(expectedIndexChunks + 1)
            )
            val afterDup = dao.getPagesForJournalOnce(srcId)
            assertEquals((0 until afterDup.size).toList(), afterDup.map { it.pageIndex })

            // 5. deletePagesWithSnapshot (delete first 10 pages -> shifts remaining)
            drainAndClearSql()
            val deletedSnapshot = repo.deletePagesWithSnapshot(afterDup.take(10))
            val deleteUpdates = countPageUpdates(snapshotSql())
            assertEquals(10, deletedSnapshot.deletedPages.size)
            assertTrue(
                "deletePagesWithSnapshot($pageCount) should use <= ${expectedIndexChunks + 1} UPDATEs, got $deleteUpdates",
                deleteUpdates in 1..(expectedIndexChunks + 1)
            )

            // 6. restoreDeletedPages (restore those 10 pages at front -> shifts remaining)
            drainAndClearSql()
            repo.restoreDeletedPages(deletedSnapshot)
            val restoreUpdates = countPageUpdates(snapshotSql())
            assertTrue(
                "restoreDeletedPages($pageCount) should use <= ${expectedIndexChunks + 1} UPDATEs, got $restoreUpdates",
                restoreUpdates in 1..(expectedIndexChunks + 1)
            )
            val afterRestore = dao.getPagesForJournalOnce(srcId)
            assertEquals((0 until afterRestore.size).toList(), afterRestore.map { it.pageIndex })

            // 7. movePageProjectionsToJournalInternal (move 40 pages from front to dst)
            val toMove = afterRestore.take(40).map { PageJournalProjection(it.id, it.journalId) }
            drainAndClearSql()
            val moveStartNs = System.nanoTime()
            val moveResult = repo.movePageProjectionsToJournalInternal(toMove, dstId)
            val moveMs = (System.nanoTime() - moveStartNs) / 1_000_000.0
            val moveSql = snapshotSql()
            val moveUpdates = countPageUpdates(moveSql)
            assertEquals(40, moveResult?.movedPageIds?.size)
            assertTrue(
                "movePages($pageCount) should use <= ${expectedIndexChunks + 1} UPDATEs, got $moveUpdates",
                moveUpdates in 1..(expectedIndexChunks + 1)
            )

            // 8. restoreJournalTemplateSnapshot (3 distinct templates across remaining pages)
            val remainingIds = dao.getPageIdsForJournalOnce(srcId)
            val templates = listOf(PaperTemplate.DOT_GRID, PaperTemplate.RULED_LINES, PaperTemplate.SQUARE_GRID)
            val templateSnapshot = JournalTemplateSnapshot(
                journalId = srcId,
                defaultTemplate = PaperTemplate.CREAM_JOURNAL,
                pageTemplates = remainingIds.mapIndexed { idx, id -> id to templates[idx % templates.size] }.toMap()
            )
            drainAndClearSql()
            repo.restoreJournalTemplateSnapshot(templateSnapshot)
            val templateUpdates = countPageUpdates(snapshotSql())
            assertEquals(
                "restoreJournalTemplateSnapshot($pageCount) should batch by template (3 UPDATEs)",
                3,
                templateUpdates
            )
            val templatesAfter = dao.getPageTemplatesForJournalOnce(srcId).associate { it.id to it.paperTemplate }
            remainingIds.forEachIndexed { idx, id ->
                assertEquals(templates[idx % templates.size].name, templatesAfter[id])
            }

            println(
                "BatchSQL[$pageCount pages]: projSelects=${pageSelects.size}, reorderUpdates=$reorderUpdates (${String.format("%.2f", reorderMs)}ms), " +
                    "createUpdates=$createUpdates, dupUpdates=$dupUpdates, delUpdates=$deleteUpdates, " +
                    "restoreUpdates=$restoreUpdates, moveUpdates=$moveUpdates (${String.format("%.2f", moveMs)}ms), templateUpdates=$templateUpdates"
            )
        }
    }

    @Test
    fun duplicatePages_missingCallerPageFallback_preservesOrderWithoutFullJournalSelectStar() = runBlocking {
        val initialPages = seedJournalWithPages(db, "j_dup_fallback", "缺失页兜底复制", 12)
        installForbidContentJsonUpdateTrigger(db)

        val missingCallerPage = PageEntity(
            id = "p_missing_from_db",
            journalId = "j_dup_fallback",
            pageIndex = 3,
            title = "缓存旧页",
            paperTemplate = PaperTemplate.DOT_GRID.name,
            paperGrainEnabled = false,
            contentJson = buildRealisticContentJson(99, strokeCount = 2, pointsPerStroke = 6),
            updatedAt = 1_700_000_099_000L
        )

        queryExecutor.submit {}.get()
        executedSql.clear()
        val created = repo.duplicatePages(listOf(initialPages[1], missingCallerPage, initialPages[8]))
        queryExecutor.submit {}.get()
        val sqlSnapshot = executedSql.toList()

        assertEquals(3, created.size)
        val after = dao.getPagesForJournalOnce("j_dup_fallback")
        assertEquals(15, after.size)
        assertEquals((0 until 15).toList(), after.map { it.pageIndex })

        // Verify existing selected pages were duplicated immediately after their source
        val pos1 = after.indexOfFirst { it.id == initialPages[1].id }
        assertEquals("${initialPages[1].title} 副本", after[pos1 + 1].title)
        assertEquals(initialPages[1].contentJson, after[pos1 + 1].contentJson)

        val pos8 = after.indexOfFirst { it.id == initialPages[8].id }
        assertEquals("${initialPages[8].title} 副本", after[pos8 + 1].title)
        assertEquals(initialPages[8].contentJson, after[pos8 + 1].contentJson)

        // Verify missing caller-supplied fallback page was inserted at index (pageIndex + 1) = 4
        assertEquals("缓存旧页 副本", after[4].title)
        assertEquals(missingCallerPage.contentJson, after[4].contentJson)

        // Verify no full-journal SELECT * FROM pages WHERE journalId was executed
        assertTrue(
            "duplicatePages must not run full-journal SELECT * FROM pages WHERE journalId; sql=$sqlSnapshot",
            sqlSnapshot.none { sql ->
                val upper = sql.uppercase()
                upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("JOURNALID")
            }
        )
        assertTrue(
            "duplicatePages should batch-load selected pages via WHERE id IN",
            sqlSnapshot.any { sql ->
                val upper = sql.uppercase()
                upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("WHERE ID IN")
            }
        )
    }

    @Test
    fun deleteAllAndRestore_cleansUntouchedReplacementAndPreservesEditedReplacement() = runBlocking {
        // Case 1: Untouched blank replacement page is automatically removed on restore
        val pages1 = seedJournalWithPages(db, "j_restore_blank", "全删恢复空白替换", 4)
        val snap1 = repo.deletePagesWithSnapshot(pages1)
        val blankReplacementId = snap1.autoCreatedReplacementPageId
        assertTrue("Expected auto-created replacement page ID", !blankReplacementId.isNullOrBlank())

        queryExecutor.submit {}.get()
        executedSql.clear()
        repo.restoreDeletedPages(snap1)
        queryExecutor.submit {}.get()
        val blankRestoreSql = executedSql.toList()

        val afterBlankRestore = dao.getPagesForJournalOnce("j_restore_blank")
        assertEquals(pages1.map { it.id }, afterBlankRestore.map { it.id })
        assertEquals((0 until 4).toList(), afterBlankRestore.map { it.pageIndex })
        assertTrue("Untouched replacement page should be deleted", afterBlankRestore.none { it.id == blankReplacementId })
        assertTrue(
            "restoreDeletedPages must not run full-journal SELECT * FROM pages WHERE journalId; sql=$blankRestoreSql",
            blankRestoreSql.none { sql ->
                val upper = sql.uppercase()
                upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("JOURNALID")
            }
        )

        // Case 2: Edited replacement page is preserved and reindexed contiguously on restore
        val pages2 = seedJournalWithPages(db, "j_restore_edited", "全删恢复已编辑替换", 3)
        val snap2 = repo.deletePagesWithSnapshot(pages2)
        val editedReplacementId = snap2.autoCreatedReplacementPageId!!
        val editedContent = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "note_edited_replacement",
                    text = "用户在新空白页写下的笔记",
                    x = 0.2f,
                    y = 0.2f
                )
            )
        )
        repo.savePageContent(editedReplacementId, editedContent)

        queryExecutor.submit {}.get()
        executedSql.clear()
        repo.restoreDeletedPages(snap2)
        queryExecutor.submit {}.get()
        val editedRestoreSql = executedSql.toList()

        val afterEditedRestore = dao.getPagesForJournalOnce("j_restore_edited")
        assertEquals(4, afterEditedRestore.size)
        assertEquals((0 until 4).toList(), afterEditedRestore.map { it.pageIndex })
        assertTrue("Edited replacement page must be preserved", afterEditedRestore.any { it.id == editedReplacementId })
        pages2.forEach { orig ->
            assertTrue("Original deleted page ${orig.id} must be restored", afterEditedRestore.any { it.id == orig.id })
        }
        assertTrue(
            "restoreDeletedPages must not run full-journal SELECT * FROM pages WHERE journalId; sql=$editedRestoreSql",
            editedRestoreSql.none { sql ->
                val upper = sql.uppercase()
                upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("JOURNALID")
            }
        )
    }

    @Test
    fun batchDuplicateAndDelete_over500Pages_chunkGetPagesByIdsSafelyBelowSqliteBindLimit() = runBlocking {
        val pages = seedJournalWithPages(db, "j_chunk_550", "超500页分块查询手账", 555, realisticPayload = false)
        installForbidContentJsonUpdateTrigger(db)

        // 1. Duplicate 550 pages -> 2 chunked SELECT * FROM pages WHERE id IN batches, 0 full-journal SELECT *
        val toDuplicate = pages.take(550)
        queryExecutor.submit {}.get()
        executedSql.clear()
        val created = repo.duplicatePages(toDuplicate)
        queryExecutor.submit {}.get()
        val dupSql = executedSql.toList()

        assertEquals(550, created.size)
        val afterDup = dao.getPageIndexProjectionsForJournalOnce("j_chunk_550")
        assertEquals(1105, afterDup.size)
        assertEquals((0 until 1105).toList(), afterDup.map { it.pageIndex })

        val dupSelectInCount = dupSql.count { sql ->
            val upper = sql.uppercase()
            upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("WHERE ID IN")
        }
        assertEquals("550 IDs with chunk size 500 should execute 2 SELECT IN batches", 2, dupSelectInCount)
        assertTrue(
            "duplicatePages must not run full-journal SELECT * FROM pages WHERE journalId",
            dupSql.none { sql ->
                val upper = sql.uppercase()
                upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("JOURNALID")
            }
        )

        // 2. Delete the 550 newly created pages -> 2 chunked SELECT IN batches + 2 chunked DELETE IN batches
        queryExecutor.submit {}.get()
        executedSql.clear()
        val snapshot = repo.deletePagesWithSnapshot(created)
        queryExecutor.submit {}.get()
        val delSql = executedSql.toList()

        assertEquals(550, snapshot.deletedPages.size)
        val afterDel = dao.getPageIndexProjectionsForJournalOnce("j_chunk_550")
        assertEquals(555, afterDel.size)
        assertEquals((0 until 555).toList(), afterDel.map { it.pageIndex })

        val delSelectInCount = delSql.count { sql ->
            val upper = sql.uppercase()
            upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("WHERE ID IN")
        }
        assertEquals("550 IDs with chunk size 500 should execute 2 SELECT IN batches", 2, delSelectInCount)
        assertTrue(
            "deletePagesWithSnapshot must not run full-journal SELECT * FROM pages WHERE journalId",
            delSql.none { sql ->
                val upper = sql.uppercase()
                upper.startsWith("SELECT *") && upper.contains("FROM PAGES") && upper.contains("JOURNALID")
            }
        )
    }

    @Test
    fun migration5To6_addsCoverCropAndTitleColumnsWithSafeDefaultsAndPreservesTriggersAndPhotoIndex() = runBlocking {
        val dbName = "migration_v5_v6_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val v5Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `journals` (
                                `id` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `coverType` TEXT NOT NULL,
                                `coverValue` TEXT NOT NULL,
                                `defaultTemplate` TEXT NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `deletedAt` INTEGER,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_journals_deletedAt` ON `journals` (`deletedAt`)"
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pages` (
                                `id` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `paperTemplate` TEXT NOT NULL,
                                `paperGrainEnabled` INTEGER NOT NULL,
                                `contentJson` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `noteSearchText` TEXT NOT NULL DEFAULT '',
                                `hasPhotos` INTEGER NOT NULL DEFAULT 0,
                                `photoFileNames` TEXT NOT NULL DEFAULT '',
                                PRIMARY KEY(`id`),
                                FOREIGN KEY(`journalId`) REFERENCES `journals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_pages_journalId_pageIndex` ON `pages` (`journalId`, `pageIndex`)"
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_pages_hasPhotos` ON `pages` (`hasPhotos`)"
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `page_search_index` (
                                `pageId` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `noteSearchText` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                PRIMARY KEY(`pageId`),
                                FOREIGN KEY(`pageId`) REFERENCES `pages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_page_search_index_updatedAt` ON `page_search_index` (`updatedAt`)"
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_page_search_index_journalId` ON `page_search_index` (`journalId`)"
                        )
                        InkPaperDatabase.installSearchIndexTriggers(db)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        v5Helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO journals VALUES ('j_v5_custom', '自定义照片本', 'CUSTOM_PHOTO', '/data/user/0/app/files/covers/custom_v5.jpg', 'PURE_WHITE', 0, 1000, 2000, NULL)"
            )
            execSQL(
                "INSERT INTO journals VALUES ('j_v5_cloth', '纯色布面本', 'BUILTIN', 'cloth_oat', 'CREAM_JOURNAL', 1, 1500, 2500, NULL)"
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v5_1', 'j_v5_custom', 0, '京都速写', 'PURE_WHITE', 1, '{\"strokes\":[],\"photos\":[],\"notes\":[]}', 3000, '京都樱花笔记', 1, 'photo_v5.jpg')"
            )
        }
        v5Helper.close()

        val migratedDb = Room.databaseBuilder(context, InkPaperDatabase::class.java, dbName)
            .addMigrations(
                InkPaperDatabase.MIGRATION_1_2,
                InkPaperDatabase.MIGRATION_2_3,
                InkPaperDatabase.MIGRATION_3_4,
                InkPaperDatabase.MIGRATION_4_5,
                InkPaperDatabase.MIGRATION_5_6,
                InkPaperDatabase.MIGRATION_6_7,
                InkPaperDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()

        try {
            val customJournal = migratedDb.dao().getJournalById("j_v5_custom")!!
            assertEquals("CUSTOM_PHOTO", customJournal.coverType)
            assertEquals("/data/user/0/app/files/covers/custom_v5.jpg", customJournal.coverValue)
            assertEquals(1f, customJournal.coverCropScale, 0.0001f)
            assertEquals(0f, customJournal.coverCropOffsetX, 0.0001f)
            assertEquals(0f, customJournal.coverCropOffsetY, 0.0001f)
            assertFalse(customJournal.coverShowTitle)

            val clothJournal = migratedDb.dao().getJournalById("j_v5_cloth")!!
            assertEquals("cloth_oat", clothJournal.coverValue)
            assertEquals(1f, clothJournal.coverCropScale, 0.0001f)
            assertEquals(0f, clothJournal.coverCropOffsetX, 0.0001f)
            assertEquals(0f, clothJournal.coverCropOffsetY, 0.0001f)
            assertFalse("Procedural cloth cover must default to titleless after v5->v6 migration", clothJournal.coverShowTitle)

            // Verify new columns persist updates cleanly
            migratedDb.dao().updateJournal(
                customJournal.copy(
                    coverCropScale = 2.25f,
                    coverCropOffsetX = -0.18f,
                    coverCropOffsetY = 0.22f
                )
            )
            migratedDb.dao().updateJournal(clothJournal.copy(coverShowTitle = true))

            val reloadedCustom = migratedDb.dao().getJournalById("j_v5_custom")!!
            assertEquals(2.25f, reloadedCustom.coverCropScale, 0.0001f)
            assertEquals(-0.18f, reloadedCustom.coverCropOffsetX, 0.0001f)
            assertEquals(0.22f, reloadedCustom.coverCropOffsetY, 0.0001f)

            val reloadedCloth = migratedDb.dao().getJournalById("j_v5_cloth")!!
            assertTrue(reloadedCloth.coverShowTitle)

            // Verify existing pages photo index & search index triggers remain intact
            val page = migratedDb.dao().getPageById("p_v5_1")!!
            assertTrue(page.hasPhotos)
            assertEquals("photo_v5.jpg", page.photoFileNames)

            val readable = migratedDb.openHelper.readableDatabase
            val triggerNames = mutableSetOf<String>()
            readable.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { c ->
                while (c.moveToNext()) triggerNames.add(c.getString(0))
            }
            assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_INSERT in triggerNames)
            assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_UPDATE in triggerNames)
            assertTrue(InkPaperDatabase.TRIGGER_PAGES_SEARCH_INDEX_DELETE in triggerNames)
            assertTrue(InkPaperDatabase.TRIGGER_JOURNALS_SEARCH_INDEX_DELETE in triggerNames)

            val pageIndexes = mutableSetOf<String>()
            readable.query("PRAGMA index_list(`pages`)").use { c ->
                val nameCol = c.getColumnIndexOrThrow("name")
                while (c.moveToNext()) pageIndexes.add(c.getString(nameCol))
            }
            assertTrue("index_pages_hasPhotos" in pageIndexes)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
