package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupRestoreSecurityTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        repo = InkPaperRepository(context, dao, prefs, db)
        File(context.filesDir, "covers").deleteRecursively()
        File(context.filesDir, "collage").deleteRecursively()
        context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            ?.forEach { it.deleteRecursively() }
    }

    @After
    fun tearDown() {
        db.close()
        File(context.filesDir, "covers").deleteRecursively()
        File(context.filesDir, "collage").deleteRecursively()
        context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            ?.forEach { it.deleteRecursively() }
    }

    private fun buildZipBytes(
        libraryJson: String?,
        entries: Map<String, ByteArray> = emptyMap()
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            if (libraryJson != null) {
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(libraryJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun serializePayload(
        journals: List<BackupJournalDto>,
        pages: List<BackupPageDto>,
        exportedAt: Long = 1_700_000_000_000L
    ): String {
        val adapter = repo.moshi.adapter(InkPaperBackupPayload::class.java)
        return adapter.toJson(
            InkPaperBackupPayload(
                formatVersion = 1,
                exportedAt = exportedAt,
                journals = journals,
                pages = pages
            )
        )
    }

    @Test
    fun stagePreviewAndDiscard_leavesDbAndFilesDirUntouched_andRemovesStagingDir() = runBlocking {
        val localJournal = JournalEntity(
            id = "j1",
            title = "本地手帐",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 5000L
        )
        val localPage = PageEntity(
            id = "p1",
            journalId = "j1",
            pageIndex = 0,
            title = "本地页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true,
            contentJson = repo.serializePageContent(PageContent()),
            updatedAt = 5000L
        )
        dao.upsertJournals(listOf(localJournal))
        dao.upsertPages(listOf(localPage))

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j1", "备份旧手帐", "CUSTOM_PHOTO", "covers/new_cover.jpg", PaperTemplate.PURE_WHITE.name, 0, 1000L, 3000L),
                BackupJournalDto("j2", "备份新手帐", "BUILTIN", "cloth_sage", PaperTemplate.DOT_GRID.name, 1, 2000L, 4000L)
            ),
            pages = listOf(
                BackupPageDto("p1", "j1", 0, "备份旧页", PaperTemplate.PURE_WHITE.name, true, repo.serializePageContent(PageContent()), 3000L),
                BackupPageDto("p2", "j2", 0, "备份新页", PaperTemplate.DOT_GRID.name, true, repo.serializePageContent(PageContent()), 4000L)
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = mapOf("assets/covers/new_cover.jpg" to byteArrayOf(1, 2, 3, 4))
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()

        assertTrue(staged.stagingDir.exists())
        assertEquals(2, staged.summary.journalCount)
        assertEquals(2, staged.summary.pageCount)
        assertEquals(1, staged.summary.conflictJournalCount)
        assertEquals(1, staged.summary.conflictPageCount)
        assertEquals(2, staged.summary.totalConflictCount)
        assertEquals(1, staged.summary.localNewerJournalCount)
        assertEquals(1, staged.summary.localNewerPageCount)

        // Nothing written to filesDir or DB yet
        assertFalse(File(context.filesDir, "covers/new_cover.jpg").exists())
        assertEquals(1, dao.getAllJournalsOnce().size)
        assertEquals("本地手帐", dao.getJournalById("j1")?.title)

        // Cancel / discard immediately deletes stagingDir and writes nothing
        repo.discardStagedBackup(staged)
        assertFalse(staged.stagingDir.exists())
        assertFalse(File(context.filesDir, "covers/new_cover.jpg").exists())
        assertEquals(1, dao.getAllJournalsOnce().size)
        assertEquals(1, dao.getAllPagesOnce().size)
    }

    @Test
    fun applyStagedBackup_keepNewerVsOverwriteAll_behavesAsExpected() = runBlocking {
        dao.upsertJournals(
            listOf(
                JournalEntity("j1", "本地较新", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE.name, 0, 1000L, 9000L)
            )
        )
        dao.upsertPages(
            listOf(
                PageEntity("p1", "j1", 0, "本地较新页", PaperTemplate.PURE_WHITE.name, true, repo.serializePageContent(PageContent()), 9000L)
            )
        )

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j1", "备份较旧", "BUILTIN", "cloth_sage", PaperTemplate.PURE_WHITE.name, 0, 1000L, 4000L),
                BackupJournalDto("j2", "备份新增", "BUILTIN", "cloth_sage", PaperTemplate.DOT_GRID.name, 1, 2000L, 6000L)
            ),
            pages = listOf(
                BackupPageDto("p1", "j1", 0, "备份较旧页", PaperTemplate.PURE_WHITE.name, true, repo.serializePageContent(PageContent()), 4000L),
                BackupPageDto("p2", "j2", 0, "备份新增页", PaperTemplate.DOT_GRID.name, true, repo.serializePageContent(PageContent()), 6000L)
            )
        )
        val zipBytes = buildZipBytes(backupJson)

        // Strategy 1: KEEP_NEWER preserves local newer j1/p1 and imports j2/p2
        val stagedKeepNewer = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        repo.applyStagedBackup(stagedKeepNewer, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertFalse(stagedKeepNewer.stagingDir.exists())
        assertEquals("本地较新", dao.getJournalById("j1")?.title)
        assertEquals("本地较新页", dao.getPageById("p1")?.title)
        assertEquals("备份新增", dao.getJournalById("j2")?.title)
        assertEquals("备份新增页", dao.getPageById("p2")?.title)

        // Strategy 2: OVERWRITE_ALL overwrites j1/p1 with backup versions
        val stagedOverwrite = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        repo.applyStagedBackup(stagedOverwrite, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()
        assertFalse(stagedOverwrite.stagingDir.exists())
        assertEquals("备份较旧", dao.getJournalById("j1")?.title)
        assertEquals("备份较旧页", dao.getPageById("p1")?.title)
    }

    @Test
    fun applyStagedBackup_rollsBackRoomTransactionAndLeavesFilesDirCleanOnDbFailure() = runBlocking {
        val originalCover = File(context.filesDir, "covers/original.jpg").apply {
            parentFile?.mkdirs()
            writeText("ORIGINAL_COVER")
        }
        dao.upsertJournals(
            listOf(
                JournalEntity("j1", "原始手帐", "CUSTOM_PHOTO", originalCover.absolutePath, PaperTemplate.PURE_WHITE.name, 0, 1000L, 2000L)
            )
        )

        // Install SQLite trigger to fail during pages upsert AFTER journals upsert executes
        db.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_pages_insert
            BEFORE INSERT ON pages
            BEGIN
                SELECT RAISE(ABORT, 'simulated db failure during restore');
            END
            """.trimIndent()
        )

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j1", "被篡改手帐", "CUSTOM_PHOTO", "covers/original.jpg", PaperTemplate.PURE_WHITE.name, 0, 1000L, 8000L),
                BackupJournalDto("j2", "半恢复手帐", "BUILTIN", "cloth_sage", PaperTemplate.PURE_WHITE.name, 1, 1000L, 8000L)
            ),
            pages = listOf(
                BackupPageDto(
                    id = "p_fail",
                    journalId = "j2",
                    pageIndex = 0,
                    title = "触发失败页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(
                        PageContent(
                            photos = listOf(
                                CollagePhotoItem(
                                    id = "ph1",
                                    filePath = "collage/new_photo.jpg",
                                    centerX = 0.5f,
                                    centerY = 0.5f
                                )
                            )
                        )
                    ),
                    updatedAt = 8000L
                )
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = mapOf(
                "assets/covers/original.jpg" to "OVERWRITTEN_COVER".toByteArray(),
                "assets/collage/new_photo.jpg" to "NEW_PHOTO".toByteArray()
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val applyResult = repo.applyStagedBackup(staged, RestoreConflictStrategy.OVERWRITE_ALL)

        assertTrue(applyResult.isFailure)
        // Staging dir MUST be cleaned up in finally
        assertFalse(staged.stagingDir.exists())
        // Room transaction MUST have rolled back journal updates
        assertEquals(1, dao.getAllJournalsOnce().size)
        assertEquals("原始手帐", dao.getJournalById("j1")?.title)
        assertEquals(0, dao.getAllPagesOnce().size)
        // filesDir MUST remain completely untouched
        assertEquals("ORIGINAL_COVER", originalCover.readText())
        assertFalse(File(context.filesDir, "collage/new_photo.jpg").exists())
    }

    @Test
    fun stageBackupForRestore_blocksPathTraversalAndCleansStagingDir() = runBlocking {
        val validJson = serializePayload(emptyList(), emptyList())
        val maliciousZip = buildZipBytes(
            libraryJson = validJson,
            entries = mapOf(
                "assets/covers/../../escaped_evil.txt" to "pwned".toByteArray()
            )
        )

        val result = repo.stageBackupForRestore(ByteArrayInputStream(maliciousZip))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)

        assertFalse(File(context.cacheDir, "escaped_evil.txt").exists())
        assertFalse(File(context.filesDir, "escaped_evil.txt").exists())
        val remainingStages = context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            .orEmpty()
        assertTrue(remainingStages.isEmpty())
    }

    @Test
    fun stageBackupForRestore_corruptedJsonCleansStagingDir() = runBlocking {
        val corruptedZip = buildZipBytes(
            libraryJson = "{not-valid-json",
            entries = mapOf("assets/covers/c1.jpg" to byteArrayOf(1, 2, 3))
        )

        val result = repo.stageBackupForRestore(ByteArrayInputStream(corruptedZip))
        assertTrue(result.isFailure)
        val remainingStages = context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            .orEmpty()
        assertTrue(remainingStages.isEmpty())
    }
}
