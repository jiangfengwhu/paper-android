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

    private fun assertNoRemainingStagingDirs() {
        val remainingStages = context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            .orEmpty()
        assertTrue("Expected no remaining staging dirs, found: $remainingStages", remainingStages.isEmpty())
    }

    private fun buildZipWithDuplicateEntryName(
        libraryJson: String,
        targetEntryName: String,
        firstBytes: ByteArray,
        secondBytes: ByteArray
    ): ByteArray {
        val placeholderName = targetEntryName.dropLast(1) + if (targetEntryName.endsWith("1")) "2" else "1"
        assertEquals(targetEntryName.length, placeholderName.length)
        val zipBytes = buildZipBytes(
            libraryJson = libraryJson,
            entries = linkedMapOf(
                targetEntryName to firstBytes,
                placeholderName to secondBytes
            )
        )
        val raw = String(zipBytes, Charsets.ISO_8859_1)
        val patched = raw.replace(placeholderName, targetEntryName)
        return patched.toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun stageBackupForRestore_blocksNonWhitelistedDirectoryAndCleansStagingDir() = runBlocking {
        val validJson = serializePayload(emptyList(), emptyList())
        val maliciousZip = buildZipBytes(
            libraryJson = validJson,
            entries = mapOf(
                "assets/datastore/prefs.preferences_pb" to "evil-prefs".toByteArray()
            )
        )

        val result = repo.stageBackupForRestore(ByteArrayInputStream(maliciousZip))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertFalse(File(context.filesDir, "datastore/prefs.preferences_pb").exists())
        assertNoRemainingStagingDirs()
    }

    @Test
    fun stageBackupForRestore_blocksNestedSubdirectoriesAndDisguisedPaths() = runBlocking {
        val validJson = serializePayload(emptyList(), emptyList())
        val illegalEntryNames = listOf(
            "assets/covers/nested/a.jpg",
            "assets/collage/sub/deep/b.jpg",
            "assets\\covers\\a.jpg",
            "assets/covers\\..\\datastore\\prefs.pb",
            "assets/covers/.",
            "assets/covers/..",
            "assets/covers/   ",
            "unexpected_root.txt"
        )

        illegalEntryNames.forEach { badEntry ->
            val zip = buildZipBytes(
                libraryJson = validJson,
                entries = mapOf(badEntry to "payload".toByteArray())
            )
            val result = repo.stageBackupForRestore(ByteArrayInputStream(zip))
            assertTrue("Expected failure for entry: $badEntry", result.isFailure)
            assertTrue(
                "Expected SecurityException for entry: $badEntry, got: ${result.exceptionOrNull()}",
                result.exceptionOrNull() is SecurityException
            )
            assertNoRemainingStagingDirs()
        }
    }

    @Test
    fun stageBackupForRestore_blocksDuplicateEntriesAndCleansStagingDir() = runBlocking {
        val validJson = serializePayload(emptyList(), emptyList())
        val duplicateZip = buildZipWithDuplicateEntryName(
            libraryJson = validJson,
            targetEntryName = "assets/covers/dup1.jpg",
            firstBytes = "FIRST".toByteArray(),
            secondBytes = "SECOND".toByteArray()
        )

        val result = repo.stageBackupForRestore(ByteArrayInputStream(duplicateZip))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertNoRemainingStagingDirs()
    }

    @Test
    fun applyStagedBackup_rejectsCraftedIllegalRelativePathsUnderBothStrategies() = runBlocking {
        val illegalRelPaths = listOf(
            "datastore/prefs.preferences_pb",
            "covers/nested/a.jpg",
            "covers\\a.jpg",
            "../escaped.txt"
        )

        val strategies = listOf(
            RestoreConflictStrategy.OVERWRITE_ALL,
            RestoreConflictStrategy.KEEP_NEWER
        )

        strategies.forEach { strategy ->
            illegalRelPaths.forEach { badRel ->
                val fakeStageDir = File(context.cacheDir, "inkpaper_restore_stage_crafted_${System.nanoTime()}").apply {
                    mkdirs()
                }
                val stagedFile = File(fakeStageDir, "payload.bin").apply {
                    writeText("MALICIOUS")
                }
                val crafted = StagedBackupRestore(
                    stagingDir = fakeStageDir,
                    payload = InkPaperBackupPayload(
                        formatVersion = 1,
                        exportedAt = 1_700_000_000_000L,
                        journals = emptyList(),
                        pages = emptyList()
                    ),
                    stagedAssetsByRelPath = mapOf(badRel to stagedFile),
                    summary = BackupRestoreSummary(0, 0, 0, 0)
                )

                val result = repo.applyStagedBackup(crafted, strategy)
                assertTrue("Expected failure for rel=$badRel strategy=$strategy", result.isFailure)
                assertTrue(
                    "Expected SecurityException for rel=$badRel strategy=$strategy, got: ${result.exceptionOrNull()}",
                    result.exceptionOrNull() is SecurityException
                )
                assertFalse("Staging dir must be deleted in finally", fakeStageDir.exists())
                assertFalse(File(context.filesDir, "datastore/prefs.preferences_pb").exists())
                assertFalse(File(context.filesDir, "covers/nested/a.jpg").exists())
                assertFalse(File(context.filesDir.parentFile, "escaped.txt").exists())
            }
        }
    }

    @Test
    fun stageBackupForRestore_enforcesDecompressionQuotasAndCleansStagingDir() = runBlocking {
        val validJson = serializePayload(emptyList(), emptyList())

        // 1. Entry count quota
        val entryLimitedRepo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            backupRestoreLimits = BackupRestoreLimits(maxEntryCount = 3)
        )
        val tooManyEntriesZip = buildZipBytes(
            libraryJson = validJson,
            entries = mapOf(
                "assets/covers/c1.jpg" to byteArrayOf(1),
                "assets/covers/c2.jpg" to byteArrayOf(2),
                "assets/covers/c3.jpg" to byteArrayOf(3)
            )
        )
        val entryResult = entryLimitedRepo.stageBackupForRestore(ByteArrayInputStream(tooManyEntriesZip))
        assertTrue(entryResult.isFailure)
        assertTrue(entryResult.exceptionOrNull()?.message?.contains("过多条目") == true)
        assertNoRemainingStagingDirs()

        // 2. library.json byte quota
        val jsonLimitedRepo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            backupRestoreLimits = BackupRestoreLimits(maxLibraryJsonBytes = 32L)
        )
        val oversizedJsonZip = buildZipBytes(libraryJson = validJson)
        val jsonResult = jsonLimitedRepo.stageBackupForRestore(ByteArrayInputStream(oversizedJsonZip))
        assertTrue(jsonResult.isFailure)
        assertTrue(jsonResult.exceptionOrNull()?.message?.contains("索引文件过大") == true)
        assertNoRemainingStagingDirs()

        // 3. Single media asset byte quota
        val assetLimitedRepo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            backupRestoreLimits = BackupRestoreLimits(
                maxLibraryJsonBytes = 4096L,
                maxAssetFileBytes = 64L,
                maxTotalUncompressedBytes = 8192L
            )
        )
        val oversizedAssetZip = buildZipBytes(
            libraryJson = validJson,
            entries = mapOf("assets/covers/big.jpg" to ByteArray(128) { 0x42 })
        )
        val assetResult = assetLimitedRepo.stageBackupForRestore(ByteArrayInputStream(oversizedAssetZip))
        assertTrue(assetResult.isFailure)
        assertTrue(assetResult.exceptionOrNull()?.message?.contains("单个媒体文件过大") == true)
        assertNoRemainingStagingDirs()

        // 4. Total uncompressed bytes quota
        val jsonSize = validJson.toByteArray(Charsets.UTF_8).size.toLong()
        val totalLimitedRepo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            backupRestoreLimits = BackupRestoreLimits(
                maxLibraryJsonBytes = jsonSize + 512L,
                maxAssetFileBytes = 512L,
                maxTotalUncompressedBytes = jsonSize + 300L
            )
        )
        val oversizedTotalZip = buildZipBytes(
            libraryJson = validJson,
            entries = mapOf(
                "assets/covers/a.jpg" to ByteArray(200) { 1 },
                "assets/collage/b.jpg" to ByteArray(200) { 2 }
            )
        )
        val totalResult = totalLimitedRepo.stageBackupForRestore(ByteArrayInputStream(oversizedTotalZip))
        assertTrue(totalResult.isFailure)
        assertTrue(totalResult.exceptionOrNull()?.message?.contains("体积超过上限") == true)
        assertNoRemainingStagingDirs()
    }

    @Test
    fun applyStagedBackup_isolatesSameFilenameAcrossCoversAndCollageDirectories() = runBlocking {
        val coverBytes = "COVER_SHARED_CONTENT".toByteArray()
        val collageBytes = "COLLAGE_SHARED_CONTENT".toByteArray()

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto(
                    id = "j_shared",
                    title = "同名媒体隔离测试",
                    coverType = "CUSTOM_PHOTO",
                    coverValue = "covers/shared.jpg",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 0,
                    createdAt = 1000L,
                    updatedAt = 5000L
                )
            ),
            pages = listOf(
                BackupPageDto(
                    id = "p_shared",
                    journalId = "j_shared",
                    pageIndex = 0,
                    title = "拼贴页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(
                        PageContent(
                            photos = listOf(
                                CollagePhotoItem(
                                    id = "ph_shared",
                                    filePath = "collage/shared.jpg",
                                    centerX = 0.5f,
                                    centerY = 0.5f
                                )
                            )
                        )
                    ),
                    updatedAt = 5000L
                )
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = linkedMapOf(
                "assets/covers/shared.jpg" to coverBytes,
                "assets/collage/shared.jpg" to collageBytes
            )
        )

        val expectedCoverFile = File(context.filesDir, "covers/shared.jpg").canonicalFile
        val expectedCollageFile = File(context.filesDir, "collage/shared.jpg").canonicalFile

        // Verify under KEEP_NEWER
        val stagedKeepNewer = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        repo.applyStagedBackup(stagedKeepNewer, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()

        assertTrue(expectedCoverFile.exists())
        assertTrue(expectedCollageFile.exists())
        assertEquals("COVER_SHARED_CONTENT", expectedCoverFile.readText())
        assertEquals("COLLAGE_SHARED_CONTENT", expectedCollageFile.readText())
        assertEquals(expectedCoverFile.absolutePath, dao.getJournalById("j_shared")?.coverValue)
        val restoredPageKeepNewer = dao.getPageById("p_shared")!!
        val restoredPhotosKeepNewer = repo.parsePageContent(restoredPageKeepNewer.contentJson).photos
        assertEquals(listOf(expectedCollageFile.absolutePath), restoredPhotosKeepNewer.map { it.filePath })

        // Verify under OVERWRITE_ALL as well
        expectedCoverFile.writeText("STALE_COVER")
        expectedCollageFile.writeText("STALE_COLLAGE")
        val stagedOverwrite = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        repo.applyStagedBackup(stagedOverwrite, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()

        assertEquals("COVER_SHARED_CONTENT", expectedCoverFile.readText())
        assertEquals("COLLAGE_SHARED_CONTENT", expectedCollageFile.readText())
        assertEquals(expectedCoverFile.absolutePath, dao.getJournalById("j_shared")?.coverValue)
        val restoredPageOverwrite = dao.getPageById("p_shared")!!
        val restoredPhotosOverwrite = repo.parsePageContent(restoredPageOverwrite.contentJson).photos
        assertEquals(listOf(expectedCollageFile.absolutePath), restoredPhotosOverwrite.map { it.filePath })
    }

    @Test
    fun applyStagedBackup_preservesRawJsonWhenNoPhotoRewriteNeeded_andRewritesCollagePaths() = runBlocking {
        val expectedCollageFile = File(context.filesDir, "collage/rewritten.jpg").canonicalFile
        // Non-canonical JSON formatting (extra whitespace & custom key order) to prove exact raw string reuse
        val rawTextOnlyJson = """{  "notes" : [ { "id" : "n1", "text" : "  原始笔记内容  ", "x" : 0.2, "y" : 0.3 } ], "strokes" : [ ], "photos" : [ ] }"""
        val alreadyCanonicalPhotoJson = """{  "photos" : [ { "id" : "ph_same", "filePath" : "${expectedCollageFile.absolutePath.replace("\\", "\\\\")}", "centerX" : 0.5, "centerY" : 0.5 } ], "strokes" : [ ], "notes" : [ ] }"""
        val relativePhotoJson = repo.serializePageContent(
            PageContent(
                photos = listOf(
                    CollagePhotoItem(
                        id = "ph_rel",
                        filePath = "collage/rewritten.jpg",
                        centerX = 0.5f,
                        centerY = 0.5f
                    )
                )
            )
        )

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j_cond", "条件重写测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE.name, 0, 1000L, 5000L)
            ),
            pages = listOf(
                BackupPageDto("p_text", "j_cond", 0, "纯文本页", PaperTemplate.PURE_WHITE.name, true, rawTextOnlyJson, 5000L),
                BackupPageDto("p_same", "j_cond", 1, "路径未变页", PaperTemplate.PURE_WHITE.name, true, alreadyCanonicalPhotoJson, 5000L),
                BackupPageDto("p_rel", "j_cond", 2, "需重写页", PaperTemplate.PURE_WHITE.name, true, relativePhotoJson, 5000L)
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = mapOf("assets/collage/rewritten.jpg" to "COLLAGE_DATA".toByteArray())
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        repo.applyStagedBackup(staged, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()

        val textPage = dao.getPageById("p_text")!!
        assertEquals("Text-only page should preserve exact original contentJson without re-serialization", rawTextOnlyJson, textPage.contentJson)
        assertEquals("原始笔记内容", textPage.noteSearchText)

        val samePathPage = dao.getPageById("p_same")!!
        assertEquals("Unchanged photo path page should preserve exact original contentJson", alreadyCanonicalPhotoJson, samePathPage.contentJson)

        val rewrittenPage = dao.getPageById("p_rel")!!
        assertEquals(
            listOf(expectedCollageFile.absolutePath),
            repo.parsePageContent(rewrittenPage.contentJson).photos.map { it.filePath }
        )
        assertTrue(expectedCollageFile.exists())
        assertEquals("COLLAGE_DATA", expectedCollageFile.readText())
    }

    @Test
    fun applyStagedBackup_preCommitMediaMigrationRunsOutsideTransactionAndPreservesDbOnFailure() = runBlocking {
        val oldOrphanCover = File(context.filesDir, "covers/preexisting_orphan.jpg").apply {
            parentFile?.mkdirs()
            writeText("OLD_ORPHAN")
            assertTrue(setLastModified(System.currentTimeMillis() - 60L * 60L * 1000L))
        }

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j_mig", "迁移测试手帐", "CUSTOM_PHOTO", "covers/mig_cover.jpg", PaperTemplate.PURE_WHITE.name, 0, 1000L, 5000L)
            ),
            pages = listOf(
                BackupPageDto("p_mig", "j_mig", 0, "迁移测试页", PaperTemplate.PURE_WHITE.name, true, repo.serializePageContent(PageContent()), 5000L)
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = mapOf("assets/covers/mig_cover.jpg" to "MIG_COVER".toByteArray())
        )

        var sawTransactionActiveDuringMigration = true
        var dbAlreadyCommittedDuringMigration = true
        repo.mediaFileMigrator = { _, _ ->
            sawTransactionActiveDuringMigration = db.inTransaction()
            // Verify DB has NOT been committed yet during pre-commit media migration
            dbAlreadyCommittedDuringMigration = runBlocking { dao.getJournalById("j_mig") != null }
            throw java.io.IOException("simulated disk full during pre-commit migration")
        }

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val result = repo.applyStagedBackup(staged, RestoreConflictStrategy.OVERWRITE_ALL)

        assertTrue("Pre-commit media migration failure must return Result.failure", result.isFailure)
        assertFalse("Media migration must execute outside Room transaction", sawTransactionActiveDuringMigration)
        assertFalse("DB must NOT be committed before media migration succeeds", dbAlreadyCommittedDuringMigration)
        assertEquals("Failed media migration must leave DB untouched", 0, dao.getAllJournalsOnce().size)
        assertEquals("Failed media migration must leave pages untouched", 0, dao.getAllPagesOnce().size)
        assertFalse("Staging dir must still be cleaned up in finally", staged.stagingDir.exists())
        assertTrue(
            "pruneOrphanedMediaFiles must NOT run when media migration fails",
            oldOrphanCover.exists()
        )
    }

    @Test
    fun applyStagedBackup_rollsBackAlreadyMigratedFilesAndPreservesDbWhenSecondMediaFails() = runBlocking {
        val originalCover = File(context.filesDir, "covers/shared_cover.jpg").apply {
            parentFile?.mkdirs()
            writeText("ORIGINAL_COVER_BYTES")
        }
        dao.upsertJournals(
            listOf(
                JournalEntity("j1", "原始手帐", "CUSTOM_PHOTO", originalCover.absolutePath, PaperTemplate.PURE_WHITE.name, 0, 1000L, 2000L)
            )
        )

        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j1", "恢复手帐", "CUSTOM_PHOTO", "covers/shared_cover.jpg", PaperTemplate.PURE_WHITE.name, 0, 1000L, 9000L)
            ),
            pages = listOf(
                BackupPageDto(
                    id = "p1",
                    journalId = "j1",
                    pageIndex = 0,
                    title = "恢复页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(
                        PageContent(
                            photos = listOf(
                                CollagePhotoItem("ph1", "collage/new_collage.jpg", 0.5f, 0.5f)
                            )
                        )
                    ),
                    updatedAt = 9000L
                )
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = linkedMapOf(
                "assets/covers/shared_cover.jpg" to "OVERWRITTEN_COVER_BYTES".toByteArray(),
                "assets/collage/new_collage.jpg" to "NEW_COLLAGE_BYTES".toByteArray()
            )
        )

        var migrationCalls = 0
        repo.mediaFileMigrator = { stagedFile, destFile ->
            migrationCalls++
            if (migrationCalls == 1) {
                repo.defaultMigrateStagedMediaFile(stagedFile, destFile)
            } else {
                throw java.io.IOException("simulated disk full on second media file")
            }
        }

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val result = repo.applyStagedBackup(staged, RestoreConflictStrategy.OVERWRITE_ALL)

        assertTrue("Second media migration failure must return Result.failure", result.isFailure)
        assertEquals("Existing overwritten cover must be rolled back", "ORIGINAL_COVER_BYTES", originalCover.readText())
        assertFalse("Newly migrated collage must not remain after rollback", File(context.filesDir, "collage/new_collage.jpg").exists())
        assertEquals("DB journal title must remain unchanged", "原始手帐", dao.getJournalById("j1")?.title)
        assertEquals("DB pages must remain untouched", 0, dao.getAllPagesOnce().size)
        assertFalse("Staging dir must be cleaned up", staged.stagingDir.exists())
    }

    @Test
    fun applyStagedBackup_verifiesMediaLengthAndReportsAffectedJournalAndPageIds() = runBlocking {
        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j_ok", "校验手帐", "CUSTOM_PHOTO", "covers/ok_cover.jpg", PaperTemplate.PURE_WHITE.name, 0, 1000L, 6000L)
            ),
            pages = listOf(
                BackupPageDto(
                    id = "p_ok",
                    journalId = "j_ok",
                    pageIndex = 0,
                    title = "校验页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(
                        PageContent(
                            photos = listOf(
                                CollagePhotoItem("ph_ok", "collage/ok_collage.jpg", 0.5f, 0.5f)
                            )
                        )
                    ),
                    updatedAt = 6000L
                )
            )
        )
        val zipBytes = buildZipBytes(
            libraryJson = backupJson,
            entries = mapOf(
                "assets/covers/ok_cover.jpg" to "FULL_COVER_PAYLOAD".toByteArray(),
                "assets/collage/ok_collage.jpg" to "FULL_COLLAGE_PAYLOAD".toByteArray()
            )
        )

        // 1. Truncated write must fail verification and leave DB untouched
        repo.mediaFileMigrator = { _, destFile ->
            destFile.parentFile?.mkdirs()
            destFile.writeText("SHORT")
        }
        val stagedBad = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val badResult = repo.applyStagedBackup(stagedBad, RestoreConflictStrategy.OVERWRITE_ALL)
        assertTrue("Truncated media file must fail verification", badResult.isFailure)
        assertEquals("DB must remain empty after verification failure", 0, dao.getAllJournalsOnce().size)
        assertFalse("Truncated file must be rolled back", File(context.filesDir, "covers/ok_cover.jpg").exists())

        // 2. Normal migration succeeds and reports affected IDs
        repo.mediaFileMigrator = repo::defaultMigrateStagedMediaFile
        val stagedOk = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val okResult = repo.applyStagedBackup(stagedOk, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()
        assertEquals(setOf("j_ok"), okResult.affectedJournalIds)
        assertEquals(setOf("p_ok"), okResult.affectedPageIds)
        assertEquals("FULL_COVER_PAYLOAD", File(context.filesDir, "covers/ok_cover.jpg").readText())
        assertEquals("FULL_COLLAGE_PAYLOAD", File(context.filesDir, "collage/ok_collage.jpg").readText())
    }

    @Test
    fun pageEditsRefreshOwningJournalUpdatedAtTimestamp() = runBlocking {
        var now = System.currentTimeMillis() + 10_000L
        val clockedRepo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            clock = { now }
        )
        val journal = clockedRepo.createJournal("时间戳手帐", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val page = dao.getPagesForJournalOnce(journal.id).single()
        val initialUpdatedAt = dao.getJournalById(journal.id)!!.updatedAt

        now = initialUpdatedAt + 20_000L
        clockedRepo.savePageContent(page.id, PageContent())
        assertEquals("savePageContent must refresh journal.updatedAt", now, dao.getJournalById(journal.id)?.updatedAt)

        now = initialUpdatedAt + 30_000L
        clockedRepo.setPageTemplate(page.id, PaperTemplate.DOT_GRID, applyToJournalId = null)
        assertEquals("Single-page setPageTemplate must refresh journal.updatedAt", now, dao.getJournalById(journal.id)?.updatedAt)

        now = initialUpdatedAt + 40_000L
        clockedRepo.setPageGrain(page.id, false)
        assertEquals("setPageGrain must refresh journal.updatedAt", now, dao.getJournalById(journal.id)?.updatedAt)
    }

    @Test
    fun applyStagedBackup_keepNewerPageOnlyUpdateReportsAccurateSummary_andSkipsOrphanPagesWithoutFkCrash() = runBlocking {
        // Seed local journal j1 at updatedAt=5000 and page p1 at updatedAt=5000
        dao.upsertJournals(
            listOf(
                JournalEntity("j1", "本地手帐", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE.name, 0, 1000L, 5000L)
            )
        )
        dao.upsertPages(
            listOf(
                PageEntity(
                    id = "p1",
                    journalId = "j1",
                    pageIndex = 0,
                    title = "旧画页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = repo.serializePageContent(PageContent()),
                    noteSearchText = "",
                    updatedAt = 5000L
                )
            )
        )

        // Backup has j1 with SAME updatedAt=5000 (not newer), p1 with NEWER updatedAt=9000,
        // plus an orphan page referencing missing journal "j_missing"
        val backupJson = serializePayload(
            journals = listOf(
                BackupJournalDto("j1", "本地手帐", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE.name, 0, 1000L, 5000L)
            ),
            pages = listOf(
                BackupPageDto("p1", "j1", 0, "新画页内容", PaperTemplate.PURE_WHITE.name, true, repo.serializePageContent(PageContent()), 9000L),
                BackupPageDto("p_orphan", "j_missing", 0, "孤立画页", PaperTemplate.PURE_WHITE.name, true, repo.serializePageContent(PageContent()), 9000L)
            )
        )
        val zipBytes = buildZipBytes(backupJson)

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val applyResult = repo.applyStagedBackup(staged, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()

        assertEquals(0, applyResult.appliedJournalCount)
        assertEquals(1, applyResult.appliedPageCount)
        assertEquals(1, applyResult.affectedJournalCount)
        assertEquals(1, applyResult.skippedOrphanPageCount)
        assertEquals("新画页内容", dao.getPageById("p1")?.title)
        org.junit.Assert.assertNull("Orphan page must be skipped rather than inserted", dao.getPageById("p_orphan"))
    }
}
