package com.example.data.local

import android.app.Application
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Verifies cursor-paginated page reads, streaming Moshi `JsonWriter` backup export,
 * disk-staged `library.json` preflight with `JsonReader` (skipping `contentJson`),
 * batched Room apply under `OVERWRITE_ALL` & `KEEP_NEWER`, and large 200-page round-trip behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamingBackupRestoreBenchmarkTest {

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
        executedSql.clear()
        cleanAppStorage()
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
        cleanAppStorage()
    }

    private fun cleanAppStorage() {
        File(app.filesDir, "covers").deleteRecursively()
        File(app.filesDir, "collage").deleteRecursively()
        app.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") || it.name.startsWith("streaming_bench_") }
            ?.forEach { it.deleteRecursively() }
    }

    private fun flushSqlLog() {
        queryExecutor.submit {}.get()
    }

    private fun clearSqlLog() {
        flushSqlLog()
        executedSql.clear()
    }

    private fun buildHeavyPageContentJson(
        pageOrdinal: Int,
        strokeCount: Int = 20,
        pointsPerStroke: Int = 40,
        photoPath: String? = null
    ): String {
        val strokes = (0 until strokeCount).map { s ->
            val pts = (0 until pointsPerStroke).map { p ->
                StrokePoint(
                    x = (s * 17 + p * 3) % 1000 / 1000f,
                    y = (s * 29 + p * 5) % 1000 / 1000f,
                    pressure = 0.5f + (p % 5) * 0.1f
                )
            }
            CanvasStroke(
                id = "st_${pageOrdinal}_$s",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F2421L,
                baseSize = 3.5f,
                opacity = 1f,
                points = pts
            )
        }
        val photos = if (photoPath != null) {
            listOf(
                CollagePhotoItem(
                    id = "ph_$pageOrdinal",
                    filePath = photoPath,
                    centerX = 0.5f,
                    centerY = 0.5f
                )
            )
        } else {
            emptyList()
        }
        val notes = listOf(
            CanvasTextNote(
                id = "nt_$pageOrdinal",
                text = "Streaming note keyword_$pageOrdinal",
                x = 0.1f,
                y = 0.15f,
                colorArgb = 0xFF1F2421L
            )
        )
        return repo.serializePageContent(
            PageContent(
                strokes = strokes,
                photos = photos,
                notes = notes
            )
        )
    }

    private fun readZipEntries(zipFile: File): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    result[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return result
    }

    @Test
    fun getPagesBatchAfterId_paginatesAllPagesInAscendingIdOrderWithoutDuplicatesOrGaps() = runBlocking {
        val journal = JournalEntity(
            id = "j_cursor",
            title = "游标分页手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L
        )
        dao.upsertJournal(journal)

        val totalPages = 75
        val insertedIds = (0 until totalPages).map { idx -> "page_${idx.toString().padStart(3, '0')}" }
        dao.upsertPages(
            insertedIds.reversed().mapIndexed { idx, id ->
                PageEntity(
                    id = id,
                    journalId = journal.id,
                    pageIndex = idx,
                    title = "Page $id",
                    paperTemplate = PaperTemplate.DOT_GRID.name,
                    paperGrainEnabled = true,
                    contentJson = "{\"strokes\":[],\"photos\":[],\"notes\":[]}",
                    updatedAt = 1_700_000_000_000L + idx
                )
            }
        )

        val collected = mutableListOf<String>()
        var lastId = ""
        var batchCalls = 0
        while (true) {
            val batch = dao.getPagesBatchAfterId(lastId, limit = 16)
            batchCalls++
            if (batch.isEmpty()) break
            collected.addAll(batch.map { it.id })
            if (batch.size < 16) break
            lastId = batch.last().id
        }

        assertEquals(insertedIds, collected)
        assertEquals(5, batchCalls) // 16 + 16 + 16 + 16 + 11 = 75
    }

    @Test
    fun exportBackupToStream_streamsPaginatedPagesWithoutFullTableSelect_andMatchesLegacySchema() = runBlocking {
        val coversDir = File(app.filesDir, "covers").apply { mkdirs() }
        val collageDir = File(app.filesDir, "collage").apply { mkdirs() }
        val refCover = File(coversDir, "cover_stream.jpg").apply { writeBytes("COVER_BYTES".toByteArray()) }
        val orphanCover = File(coversDir, "cover_orphan.jpg").apply { writeBytes("ORPHAN_COVER".toByteArray()) }
        val refCollage = File(collageDir, "photo_stream.jpg").apply { writeBytes("PHOTO_BYTES".toByteArray()) }
        val orphanCollage = File(collageDir, "photo_orphan.jpg").apply { writeBytes("ORPHAN_PHOTO".toByteArray()) }

        val j1 = JournalEntity(
            id = "j_1",
            title = "流式导出手账",
            coverType = "CUSTOM_PHOTO",
            coverValue = refCover.absolutePath,
            defaultTemplate = PaperTemplate.RULED_LINES.name,
            sortOrder = 0,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_010_000L,
            deletedAt = null
        )
        val j2 = JournalEntity(
            id = "j_2",
            title = "回收站手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 1,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_020_000L,
            deletedAt = 1_700_000_030_000L
        )
        dao.upsertJournals(listOf(j1, j2))

        val pageCount = InkPaperRepository.BACKUP_PAGE_BATCH_SIZE * 2 + 5
        val pages = (0 until pageCount).map { idx ->
            PageEntity(
                id = "p_${idx.toString().padStart(3, '0')}",
                journalId = if (idx % 2 == 0) j1.id else j2.id,
                pageIndex = idx / 2,
                title = "页 $idx",
                paperTemplate = if (idx % 2 == 0) PaperTemplate.DOT_GRID.name else PaperTemplate.PLANNER.name,
                paperGrainEnabled = idx % 2 == 0,
                contentJson = buildHeavyPageContentJson(
                    pageOrdinal = idx,
                    strokeCount = 3,
                    pointsPerStroke = 8,
                    photoPath = if (idx == 0) refCollage.absolutePath else null
                ),
                updatedAt = 1_700_000_100_000L + idx
            )
        }
        dao.upsertPages(pages)

        clearSqlLog()
        val zipFile = File(app.cacheDir, "streaming_bench_export.inkpaper")
        val exportedCount = FileOutputStream(zipFile).use { fos ->
            repo.exportBackupToStream(fos).getOrThrow()
        }
        flushSqlLog()

        assertEquals(2, exportedCount)

        val pageSelectQueries = executedSql
            .map { it.trim().replace(Regex("\\s+"), " ").uppercase() }
            .filter { it.startsWith("SELECT") && it.contains("FROM PAGES") }
        assertTrue(
            "Expected cursor-paginated queries with LIMIT, got: $pageSelectQueries",
            pageSelectQueries.count { it.contains("WHERE ID >") && it.contains("LIMIT") } >= 3
        )
        assertTrue(
            "exportBackupToStream must not execute unbounded SELECT * FROM pages, got: $pageSelectQueries",
            pageSelectQueries.none { it == "SELECT * FROM PAGES" }
        )

        val entries = readZipEntries(zipFile)
        assertTrue("library.json" in entries)
        assertTrue("assets/covers/${refCover.name}" in entries)
        assertTrue("assets/collage/${refCollage.name}" in entries)
        assertFalse("assets/covers/${orphanCover.name}" in entries)
        assertFalse("assets/collage/${orphanCollage.name}" in entries)

        val parsed = repo.moshi.adapter(InkPaperBackupPayload::class.java)
            .fromJson(String(entries.getValue("library.json"), Charsets.UTF_8))
        assertNotNull(parsed)
        assertEquals(1, parsed!!.formatVersion)
        assertEquals(fakeClockMs, parsed.exportedAt)
        assertEquals(2, parsed.journals.size)
        assertEquals(pageCount, parsed.pages.size)
        assertEquals(j1.deletedAt, parsed.journals.first { it.id == j1.id }.deletedAt)
        assertEquals(j2.deletedAt, parsed.journals.first { it.id == j2.id }.deletedAt)
        assertEquals(pages.associateBy { it.id }.mapValues { it.value.contentJson }, parsed.pages.associateBy { it.id }.mapValues { it.value.contentJson })
    }

    @Test
    fun stageBackupForRestore_writesLibraryJsonToDisk_leavesPayloadNull_andRejectsMissingRequiredFields() = runBlocking {
        val localJournal = JournalEntity(
            id = "j_conflict",
            title = "本地较新",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1_000L,
            updatedAt = 5_000L
        )
        val localPage = PageEntity(
            id = "p_conflict",
            journalId = localJournal.id,
            pageIndex = 0,
            title = "本地较新页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true,
            contentJson = "{\"strokes\":[],\"photos\":[],\"notes\":[]}",
            updatedAt = 9_000L
        )
        dao.upsertJournal(localJournal)
        dao.upsertPage(localPage)

        val validPayload = InkPaperBackupPayload(
            formatVersion = 1,
            exportedAt = 1_800_000_000_000L,
            journals = listOf(
                BackupJournalDto(
                    id = "j_conflict",
                    title = "备份旧手账",
                    coverType = "BUILTIN",
                    coverValue = "cloth_espresso",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 0,
                    createdAt = 1_000L,
                    updatedAt = 4_000L
                ),
                BackupJournalDto(
                    id = "j_new",
                    title = "备份新手账",
                    coverType = "BUILTIN",
                    coverValue = "cloth_espresso",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 1,
                    createdAt = 2_000L,
                    updatedAt = 6_000L
                )
            ),
            pages = listOf(
                BackupPageDto(
                    id = "p_conflict",
                    journalId = "j_conflict",
                    pageIndex = 0,
                    title = "备份旧页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = buildHeavyPageContentJson(1, strokeCount = 15, pointsPerStroke = 30),
                    updatedAt = 8_000L
                ),
                BackupPageDto(
                    id = "p_new",
                    journalId = "j_new",
                    pageIndex = 0,
                    title = "备份新页",
                    paperTemplate = PaperTemplate.DOT_GRID.name,
                    paperGrainEnabled = false,
                    contentJson = buildHeavyPageContentJson(2, strokeCount = 15, pointsPerStroke = 30),
                    updatedAt = 10_000L
                )
            )
        )
        val validJson = repo.moshi.adapter(InkPaperBackupPayload::class.java).toJson(validPayload)
        val validZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(validJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(validZip)).getOrThrow()
        try {
            assertNull("Streaming stageBackupForRestore must not retain full payload in memory", staged.payload)
            assertNotNull("Streaming stageBackupForRestore must stage library.json on disk", staged.stagedLibraryFile)
            assertTrue(staged.stagedLibraryFile!!.isFile)
            assertEquals(File(staged.stagingDir, "library.json").canonicalFile, staged.stagedLibraryFile!!.canonicalFile)
            assertEquals(2, staged.summary.journalCount)
            assertEquals(2, staged.summary.pageCount)
            assertEquals(1, staged.summary.conflictJournalCount)
            assertEquals(1, staged.summary.localNewerJournalCount)
            assertEquals(1, staged.summary.conflictPageCount)
            assertEquals(1, staged.summary.localNewerPageCount)
            assertEquals(1_800_000_000_000L, staged.summary.exportedAt)
        } finally {
            repo.discardStagedBackup(staged)
        }

        // Missing contentJson field must be rejected during Phase 1 staging and clean up stagingDir
        val missingFieldJson = """{"formatVersion":1,"exportedAt":123,"journals":[],"pages":[{"id":"p1","journalId":"j1","pageIndex":0,"title":"t","paperTemplate":"PURE_WHITE","paperGrainEnabled":true,"updatedAt":123}]}"""
        val invalidZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(missingFieldJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        val invalidResult = repo.stageBackupForRestore(ByteArrayInputStream(invalidZip))
        assertTrue(invalidResult.isFailure)
        val remainingStages = app.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            .orEmpty()
        assertTrue("Expected no remaining staging dirs, found $remainingStages", remainingStages.isEmpty())
    }

    @Test
    fun large200PageLibrary_streamingExportStageAndBatchedRestore_preservesAllDataAndDecouplesMemory() = runBlocking {
        val collageDir = File(app.filesDir, "collage").apply { mkdirs() }
        val photoFile = File(collageDir, "large_bench_photo.jpg").apply {
            writeBytes("LARGE_BENCH_PHOTO_BYTES".toByteArray())
        }

        val journalCount = 4
        val pagesPerJournal = 50
        val totalPages = journalCount * pagesPerJournal // 200 pages (> 6 batches of 32)
        val journals = (0 until journalCount).map { j ->
            JournalEntity(
                id = "j_large_$j",
                title = "大库手账 $j",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = j,
                createdAt = 1_700_000_000_000L + j,
                updatedAt = 1_700_000_000_000L + j
            )
        }
        dao.upsertJournals(journals)

        val expectedPagesById = linkedMapOf<String, PageEntity>()
        (0 until journalCount).forEach { j ->
            val batch = (0 until pagesPerJournal).map { p ->
                val ordinal = j * pagesPerJournal + p
                val contentJson = buildHeavyPageContentJson(
                    pageOrdinal = ordinal,
                    strokeCount = 16,
                    pointsPerStroke = 35,
                    photoPath = if (ordinal == 0) "/old_device/files/collage/${photoFile.name}" else null
                )
                PageEntity(
                    id = "p_large_${ordinal.toString().padStart(3, '0')}",
                    journalId = "j_large_$j",
                    pageIndex = p,
                    title = "大库画页 $ordinal",
                    paperTemplate = PaperTemplate.DOT_GRID.name,
                    paperGrainEnabled = ordinal % 2 == 0,
                    contentJson = contentJson,
                    noteSearchText = PageNoteTextExtractor.buildSearchTextFromJson(contentJson),
                    updatedAt = 1_750_000_000_000L + ordinal
                ).also { expectedPagesById[it.id] = it }
            }
            dao.upsertPages(batch)
        }

        // 1. Streaming export to disk file
        val backupFile = File(app.cacheDir, "streaming_bench_200pages.inkpaper")
        val exportedJournals = FileOutputStream(backupFile).use { fos ->
            repo.exportBackupToStream(fos).getOrThrow()
        }
        assertEquals(journalCount, exportedJournals)
        assertTrue(backupFile.length() > 0L)

        // Clear DB to simulate restoring onto a clean device
        dao.deleteAllPages()
        dao.deleteAllJournals()
        photoFile.delete()
        assertEquals(0, dao.getAllPagesOnce().size)

        // 2. Streaming stage + preflight summary
        val staged = FileInputStream(backupFile).use { fis ->
            repo.stageBackupForRestore(fis).getOrThrow()
        }
        assertNull(staged.payload)
        val stagedJsonFile = staged.stagedLibraryFile!!
        assertTrue("Expected multi-MB library.json on disk, was ${stagedJsonFile.length()} bytes", stagedJsonFile.length() > 2L * 1024L * 1024L)
        assertEquals(journalCount, staged.summary.journalCount)
        assertEquals(totalPages, staged.summary.pageCount)
        assertEquals(0, staged.summary.conflictJournalCount)
        assertEquals(0, staged.summary.conflictPageCount)

        // 3. Batched streaming apply (OVERWRITE_ALL)
        val applyResult = repo.applyStagedBackup(staged, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()
        assertEquals(journalCount, applyResult.appliedJournalCount)
        assertEquals(totalPages, applyResult.appliedPageCount)
        assertEquals(0, applyResult.skippedOrphanPageCount)
        assertFalse("Staging dir must be cleaned after apply", staged.stagingDir.exists())

        // Verify all 200 pages were restored accurately and photo path was rewritten
        val restoredPages = dao.getAllPagesOnce().associateBy { it.id }
        assertEquals(totalPages, restoredPages.size)
        val restoredPhotoPage = restoredPages.getValue("p_large_000")
        val expectedLocalPhotoPath = File(app.filesDir, "collage/${photoFile.name}").canonicalFile.absolutePath
        assertTrue(File(expectedLocalPhotoPath).isFile)
        assertTrue(
            "Expected collage photo path rewritten to $expectedLocalPhotoPath",
            restoredPhotoPage.contentJson.contains(expectedLocalPhotoPath)
        )
        assertTrue(restoredPhotoPage.noteSearchText.contains("keyword_0"))

        val sampleLastPage = restoredPages.getValue("p_large_199")
        val expectedLastPage = expectedPagesById.getValue("p_large_199")
        assertEquals(expectedLastPage.contentJson, sampleLastPage.contentJson)
        assertEquals(expectedLastPage.noteSearchText, sampleLastPage.noteSearchText)
        assertEquals(expectedLastPage.updatedAt, sampleLastPage.updatedAt)

        // 4. Verify KEEP_NEWER batched restore only overwrites older pages
        val keepNewerModifiedPage = sampleLastPage.copy(
            title = "本地更新后的第199页",
            updatedAt = expectedLastPage.updatedAt + 100_000L
        )
        dao.upsertPage(keepNewerModifiedPage)
        dao.deletePageById("p_large_050")

        val stagedKeepNewer = FileInputStream(backupFile).use { fis ->
            repo.stageBackupForRestore(fis).getOrThrow()
        }
        assertEquals(totalPages - 1, stagedKeepNewer.summary.conflictPageCount)
        assertEquals(1, stagedKeepNewer.summary.localNewerPageCount)

        val keepNewerResult = repo.applyStagedBackup(stagedKeepNewer, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertEquals(1, keepNewerResult.appliedPageCount)
        assertEquals(setOf("p_large_050"), keepNewerResult.affectedPageIds)
        assertEquals("本地更新后的第199页", dao.getPageById("p_large_199")!!.title)
        assertNotNull(dao.getPageById("p_large_050"))
    }
}
