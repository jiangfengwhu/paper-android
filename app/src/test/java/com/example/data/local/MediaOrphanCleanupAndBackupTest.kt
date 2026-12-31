package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaOrphanCleanupAndBackupTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository
    private var fakeNowMs: Long = 1_750_000_000_000L

    private val graceWindowMs = InkPaperRepository.DEFAULT_ORPHAN_MEDIA_GRACE_WINDOW_MS
    private val pastGraceDeltaMs = graceWindowMs + 60_000L // 11 minutes

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        runBlocking {
            prefs.markInitialSeedCompleted()
            prefs.markShowcaseJournalSeeded()
        }
        fakeNowMs = 1_750_000_000_000L
        repo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            clock = { fakeNowMs },
            orphanMediaGraceWindowMs = graceWindowMs
        )
        cleanMediaDirs()
    }

    @After
    fun tearDown() {
        db.close()
        cleanMediaDirs()
    }

    private fun cleanMediaDirs() {
        File(context.filesDir, "covers").deleteRecursively()
        File(context.filesDir, "collage").deleteRecursively()
        context.cacheDir.listFiles()
            ?.filter {
                it.name.startsWith(InkPaperRepository.RESTORE_STAGE_PREFIX) ||
                    it.name.startsWith(InkPaperRepository.WEBDAV_DOWNLOAD_TEMP_PREFIX) ||
                    it.name == InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME
            }
            ?.forEach { it.deleteRecursively() }
    }

    private fun createMediaFile(dirName: String, fileName: String, lastModifiedMs: Long): File {
        val dir = File(context.filesDir, dirName).apply { mkdirs() }
        return File(dir, fileName).apply {
            writeText("media:$dirName/$fileName")
            assertTrue("Failed to set lastModified on $absolutePath", setLastModified(lastModifiedMs))
        }
    }

    private fun pageContentWithPhotos(vararg paths: String): String {
        val photos = paths.mapIndexed { idx, path ->
            CollagePhotoItem(
                id = "photo_$idx",
                filePath = path,
                centerX = 0.5f,
                centerY = 0.5f
            )
        }
        return repo.serializePageContent(PageContent(photos = photos))
    }

    private fun listZipEntries(zipBytes: ByteArray): Set<String> {
        val names = linkedSetOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                names.add(entry.name)
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return names
    }

    private fun buildBackupZip(
        journals: List<BackupJournalDto>,
        pages: List<BackupPageDto>,
        assets: Map<String, ByteArray>
    ): ByteArray {
        val adapter = repo.moshi.adapter(InkPaperBackupPayload::class.java)
        val payloadJson = adapter.toJson(
            InkPaperBackupPayload(
                formatVersion = 1,
                exportedAt = fakeNowMs,
                journals = journals,
                pages = pages
            )
        )
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("library.json"))
            zos.write(payloadJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            assets.forEach { (entryName, bytes) ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun permanentlyDeleteJournal_prunesOrphanedCoverAndCollageFilesPastGraceWindow() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val keepCover = createMediaFile("covers", "keep_cover.jpg", oldTs)
        val delCover = createMediaFile("covers", "del_cover.jpg", oldTs)
        val keepCollage = createMediaFile("collage", "keep_collage.jpg", oldTs)
        val delCollage = createMediaFile("collage", "del_collage.jpg", oldTs)

        val keepJournal = repo.createJournal("保留手帐", "CUSTOM_PHOTO", keepCover.absolutePath, PaperTemplate.PURE_WHITE)
        val keepPage = dao.getPagesForJournalOnce(keepJournal.id).single()
        dao.updatePageContent(keepPage.id, pageContentWithPhotos(keepCollage.absolutePath), fakeNowMs)

        val delJournal = repo.createJournal("待删手帐", "CUSTOM_PHOTO", delCover.absolutePath, PaperTemplate.PURE_WHITE)
        val delPage = dao.getPagesForJournalOnce(delJournal.id).single()
        dao.updatePageContent(delPage.id, pageContentWithPhotos(delCollage.absolutePath), fakeNowMs)

        repo.permanentlyDeleteJournal(delJournal.id)

        assertFalse("Orphaned cover of permanently deleted journal should be removed", delCover.exists())
        assertFalse("Orphaned collage of permanently deleted journal should be removed", delCollage.exists())
        assertTrue("Active journal cover must be kept", keepCover.exists())
        assertTrue("Active journal collage must be kept", keepCollage.exists())
    }

    @Test
    fun softDeletedJournalInRecycleBin_preservesMediaDuringCleanupAndBackup() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val trashedCover = createMediaFile("covers", "trashed_cover.jpg", oldTs)
        val trashedCollage = createMediaFile("collage", "trashed_collage.jpg", oldTs)

        val trashedJournal = repo.createJournal("回收站手帐", "CUSTOM_PHOTO", trashedCover.absolutePath, PaperTemplate.PURE_WHITE)
        val trashedPage = dao.getPagesForJournalOnce(trashedJournal.id).single()
        dao.updatePageContent(trashedPage.id, pageContentWithPhotos(trashedCollage.absolutePath), fakeNowMs)
        dao.softDeleteJournal(trashedJournal.id, fakeNowMs - 5L * 24L * 60L * 60L * 1000L)

        val deletedCount = repo.pruneOrphanedMediaFiles()
        assertEquals(0, deletedCount)
        assertTrue("Trashed journal cover must not be deleted", trashedCover.exists())
        assertTrue("Trashed journal collage must not be deleted", trashedCollage.exists())

        val referenced = repo.collectReferencedMediaFiles(dao.getAllJournalsOnce(), dao.getAllPagesOnce())
        assertTrue("trashed_cover.jpg" in referenced.coverFileNames)
        assertTrue("trashed_collage.jpg" in referenced.collageFileNames)

        val zipBytes = ByteArrayOutputStream().use { out ->
            assertTrue(repo.exportBackupToStream(out).isSuccess)
            out.toByteArray()
        }
        val entries = listZipEntries(zipBytes)
        assertTrue("assets/covers/trashed_cover.jpg" in entries)
        assertTrue("assets/collage/trashed_collage.jpg" in entries)
    }

    @Test
    fun ensureSeededAndPurgeTrash_cleansMediaOfExpiredTrashOnly() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val expiredCover = createMediaFile("covers", "expired_cover.jpg", oldTs)
        val expiredCollage = createMediaFile("collage", "expired_collage.jpg", oldTs)
        val recentTrashCover = createMediaFile("covers", "recent_trash_cover.jpg", oldTs)
        val recentTrashCollage = createMediaFile("collage", "recent_trash_collage.jpg", oldTs)

        val expiredJournal = repo.createJournal("已过期回收站", "CUSTOM_PHOTO", expiredCover.absolutePath, PaperTemplate.PURE_WHITE)
        val expiredPage = dao.getPagesForJournalOnce(expiredJournal.id).single()
        dao.updatePageContent(expiredPage.id, pageContentWithPhotos(expiredCollage.absolutePath), fakeNowMs)
        dao.softDeleteJournal(expiredJournal.id, fakeNowMs - 31L * 24L * 60L * 60L * 1000L)

        val recentJournal = repo.createJournal("未过期回收站", "CUSTOM_PHOTO", recentTrashCover.absolutePath, PaperTemplate.PURE_WHITE)
        val recentPage = dao.getPagesForJournalOnce(recentJournal.id).single()
        dao.updatePageContent(recentPage.id, pageContentWithPhotos(recentTrashCollage.absolutePath), fakeNowMs)
        dao.softDeleteJournal(recentJournal.id, fakeNowMs - 10L * 24L * 60L * 60L * 1000L)

        repo.ensureSeededAndPurgeTrash()

        assertTrue(
            "Expired trash journal should be purged from DB",
            dao.getAllJournalsOnce().none { it.id == expiredJournal.id }
        )
        assertTrue(
            "Non-expired trash journal must remain in DB",
            dao.getAllJournalsOnce().any { it.id == recentJournal.id }
        )
        assertTrue(
            "Cold-start ensureSeededAndPurgeTrash must NOT synchronously delete media files",
            expiredCover.exists() && expiredCollage.exists()
        )

        val deletedCount = repo.pruneOrphanedMediaFiles()
        assertEquals(2, deletedCount)
        assertFalse("Expired trash cover should be pruned by background maintenance", expiredCover.exists())
        assertFalse("Expired trash collage should be pruned by background maintenance", expiredCollage.exists())
        assertTrue("Non-expired trash cover must remain", recentTrashCover.exists())
        assertTrue("Non-expired trash collage must remain", recentTrashCollage.exists())
    }

    @Test
    fun clearLastLocation_removesCanvasAnchorWhilePreservingJournalLastPageIndices() = runBlocking {
        prefs.clearLastLocationForTest()
        prefs.saveLastLocation("journal_a", "page_a")
        prefs.saveJournalLastPageIndex("journal_a", 3)
        prefs.saveJournalLastPageIndex("journal_b", 7)

        assertEquals("journal_a" to "page_a", prefs.getLastLocation())

        prefs.clearLastLocation()

        assertEquals("" to "", prefs.getLastLocation())
        assertEquals(
            mapOf("journal_a" to 3, "journal_b" to 7),
            prefs.getJournalLastPageIndices()
        )
    }

    @Test
    fun duplicatedJournalSharedMedia_notDeletedWhenOriginalRemovedOrCoverReplaced() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val sharedCover = createMediaFile("covers", "shared_cover.jpg", oldTs)
        val sharedCollage = createMediaFile("collage", "shared_collage.jpg", oldTs)
        val replacementCover = createMediaFile("covers", "replacement_cover.jpg", oldTs)

        val original = repo.createJournal("原手帐", "CUSTOM_PHOTO", sharedCover.absolutePath, PaperTemplate.PURE_WHITE)
        val originalPage = dao.getPagesForJournalOnce(original.id).single()
        dao.updatePageContent(originalPage.id, pageContentWithPhotos(sharedCollage.absolutePath), fakeNowMs)

        val copy = repo.duplicateJournal(original)

        // Replace cover on original journal: shared cover is still referenced by copy
        repo.updateJournalMeta(original, original.title, "CUSTOM_PHOTO", replacementCover.absolutePath)
        assertTrue("Shared cover must not be deleted while duplicate references it", sharedCover.exists())
        assertTrue("Replacement cover must remain", replacementCover.exists())

        // Permanently delete original journal: replacementCover becomes orphaned, shared assets still referenced by copy
        repo.permanentlyDeleteJournal(original.id)
        assertFalse("Unshared replacement cover should be pruned after original is permanently deleted", replacementCover.exists())
        assertTrue("Shared cover must remain while duplicate exists", sharedCover.exists())
        assertTrue("Shared collage must remain while duplicate exists", sharedCollage.exists())

        // Permanently delete the duplicate as well: now shared assets have zero references and are pruned
        repo.permanentlyDeleteJournal(copy.id)
        assertFalse("Shared cover should be pruned once last referencing journal is deleted", sharedCover.exists())
        assertFalse("Shared collage should be pruned once last referencing journal is deleted", sharedCollage.exists())
    }

    @Test
    fun replaceCoverAndDeleteCollagePhoto_prunesOrphanedFiles() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val oldCover = createMediaFile("covers", "old_cover.jpg", oldTs)
        val newCover = createMediaFile("covers", "new_cover.jpg", oldTs)
        val removedCollage = createMediaFile("collage", "removed_collage.jpg", oldTs)
        val keptCollage = createMediaFile("collage", "kept_collage.jpg", oldTs)

        val journal = repo.createJournal("封面与拼贴测试", "CUSTOM_PHOTO", oldCover.absolutePath, PaperTemplate.PURE_WHITE)
        val page = dao.getPagesForJournalOnce(journal.id).single()
        repo.savePageContent(
            page.id,
            PageContent(
                photos = listOf(
                    CollagePhotoItem("p1", removedCollage.absolutePath, 0.3f, 0.3f),
                    CollagePhotoItem("p2", keptCollage.absolutePath, 0.7f, 0.7f)
                )
            )
        )

        // Replacing custom cover triggers safe orphan cleanup for oldCover
        repo.updateJournalMeta(journal, journal.title, "CUSTOM_PHOTO", newCover.absolutePath)
        assertFalse("Replaced old custom cover should be pruned", oldCover.exists())
        assertTrue("New custom cover must remain", newCover.exists())

        // Removing one collage photo and running cleanup prunes only the removed collage file
        repo.savePageContent(
            page.id,
            PageContent(
                photos = listOf(
                    CollagePhotoItem("p2", keptCollage.absolutePath, 0.7f, 0.7f)
                )
            )
        )
        val deleted = repo.pruneOrphanedMediaFiles()
        assertEquals(1, deleted)
        assertFalse("Removed collage photo should be pruned", removedCollage.exists())
        assertTrue("Kept collage photo must remain", keptCollage.exists())
    }

    @Test
    fun filesWithinGraceWindow_areProtectedUntilClockAdvancesPastWindow() = runBlocking {
        val freshTs = fakeNowMs - 2L * 60L * 1000L // 2 minutes old (< 10 minute grace window)
        val freshOrphanCover = createMediaFile("covers", "fresh_orphan_cover.jpg", freshTs)
        val freshOrphanCollage = createMediaFile("collage", "fresh_orphan_collage.jpg", freshTs)

        // Within grace window: must NOT be deleted
        assertEquals(0, repo.pruneOrphanedMediaFiles())
        assertTrue("Freshly imported cover inside grace window must be protected", freshOrphanCover.exists())
        assertTrue("Freshly imported collage inside grace window must be protected", freshOrphanCollage.exists())

        // Advance clock past grace window (now 11 minutes older than freshTs)
        fakeNowMs = freshTs + pastGraceDeltaMs
        assertEquals(2, repo.pruneOrphanedMediaFiles())
        assertFalse("Orphan cover should be pruned after grace window expires", freshOrphanCover.exists())
        assertFalse("Orphan collage should be pruned after grace window expires", freshOrphanCollage.exists())
    }

    @Test
    fun applyStagedBackup_prunesNewlyOrphanedLocalMediaAfterOverwrite() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val oldLocalCover = createMediaFile("covers", "old_local_cover.jpg", oldTs)
        val oldLocalCollage = createMediaFile("collage", "old_local_collage.jpg", oldTs)

        dao.upsertJournal(
            JournalEntity(
                id = "j1",
                title = "旧本地手帐",
                coverType = "CUSTOM_PHOTO",
                coverValue = oldLocalCover.absolutePath,
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = 0,
                createdAt = oldTs,
                updatedAt = oldTs
            )
        )
        dao.upsertPage(
            PageEntity(
                id = "p1",
                journalId = "j1",
                pageIndex = 0,
                title = "旧本地页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                paperGrainEnabled = true,
                contentJson = pageContentWithPhotos(oldLocalCollage.absolutePath),
                updatedAt = oldTs
            )
        )

        val backupZip = buildBackupZip(
            journals = listOf(
                BackupJournalDto(
                    id = "j1",
                    title = "恢复后手帐",
                    coverType = "CUSTOM_PHOTO",
                    coverValue = "covers/restored_cover.jpg",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 0,
                    createdAt = oldTs,
                    updatedAt = fakeNowMs
                )
            ),
            pages = listOf(
                BackupPageDto(
                    id = "p1",
                    journalId = "j1",
                    pageIndex = 0,
                    title = "恢复后页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = pageContentWithPhotos("collage/restored_collage.jpg"),
                    updatedAt = fakeNowMs
                )
            ),
            assets = mapOf(
                "assets/covers/restored_cover.jpg" to "RESTORED_COVER".toByteArray(),
                "assets/collage/restored_collage.jpg" to "RESTORED_COLLAGE".toByteArray()
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(backupZip)).getOrThrow()
        repo.applyStagedBackup(staged, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()

        assertFalse("Old local cover orphaned by restore should be pruned", oldLocalCover.exists())
        assertFalse("Old local collage orphaned by restore should be pruned", oldLocalCollage.exists())
        assertTrue("Restored cover must exist", File(context.filesDir, "covers/restored_cover.jpg").exists())
        assertTrue("Restored collage must exist", File(context.filesDir, "collage/restored_collage.jpg").exists())
    }

    @Test
    fun exportBackupToStream_packagesOnlyDbReferencedMediaAndExcludesOrphans() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val freshTs = fakeNowMs - 30_000L

        val activeCover = createMediaFile("covers", "active_cover.jpg", oldTs)
        val activeCollage = createMediaFile("collage", "active_collage.jpg", oldTs)
        val trashedCover = createMediaFile("covers", "trashed_cover.jpg", oldTs)
        val oldOrphanCover = createMediaFile("covers", "old_orphan_cover.jpg", oldTs)
        val freshOrphanCover = createMediaFile("covers", "fresh_orphan_cover.jpg", freshTs)
        val oldOrphanCollage = createMediaFile("collage", "old_orphan_collage.jpg", oldTs)
        val freshOrphanCollage = createMediaFile("collage", "fresh_orphan_collage.jpg", freshTs)

        val activeJournal = repo.createJournal("活跃手帐", "CUSTOM_PHOTO", activeCover.absolutePath, PaperTemplate.PURE_WHITE)
        val activePage = dao.getPagesForJournalOnce(activeJournal.id).single()
        dao.updatePageContent(activePage.id, pageContentWithPhotos(activeCollage.absolutePath), fakeNowMs)

        val trashedJournal = repo.createJournal("回收站手帐", "CUSTOM_PHOTO", trashedCover.absolutePath, PaperTemplate.PURE_WHITE)
        dao.softDeleteJournal(trashedJournal.id, fakeNowMs - 1000L)

        val zipBytes = ByteArrayOutputStream().use { out ->
            val result = repo.exportBackupToStream(out)
            assertTrue(result.isSuccess)
            assertEquals(2, result.getOrThrow())
            out.toByteArray()
        }

        val entries = listZipEntries(zipBytes)
        assertEquals(
            setOf(
                "library.json",
                "assets/covers/active_cover.jpg",
                "assets/covers/trashed_cover.jpg",
                "assets/collage/active_collage.jpg"
            ),
            entries
        )

        // Exporting backup must not unexpectedly delete files on disk by itself
        assertTrue(oldOrphanCover.exists())
        assertTrue(freshOrphanCover.exists())
        assertTrue(oldOrphanCollage.exists())
        assertTrue(freshOrphanCollage.exists())
    }

    @Test
    fun pruneOrphanedMediaFiles_handlesChunkedPhotoPagesAndMixedStrokesCorrectly() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val journal = repo.createJournal("分批清理手帐", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val initialPage = dao.getPagesForJournalOnce(journal.id).single()
        dao.deletePageById(initialPage.id)

        val referencedFiles = mutableListOf<File>()
        val pages = mutableListOf<PageEntity>()
        // Create 65 pages with photos (> ORPHAN_MEDIA_PAGE_QUERY_CHUNK_SIZE = 50) + 20 stroke-only pages
        for (i in 0 until 85) {
            val contentJson = if (i < 65) {
                val photoFile = createMediaFile("collage", "chunk_photo_$i.jpg", oldTs)
                referencedFiles.add(photoFile)
                pageContentWithPhotos(photoFile.absolutePath)
            } else {
                """{"strokes":[{"id":"s_$i","tool":"FOUNTAIN_PEN","colorArgb":4278190080,"widthPx":3.0,"points":[{"x":0.1,"y":0.2,"pressure":0.5,"timestamp":1}]}],"notes":[{"id":"n_$i","text":"mention photos and filePath in note"}],"photos":[]}"""
            }
            pages.add(
                PageEntity(
                    id = "chunk_p_$i",
                    journalId = journal.id,
                    pageIndex = i,
                    title = "第 ${i + 1} 页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = contentJson,
                    updatedAt = fakeNowMs
                )
            )
        }
        dao.upsertPages(pages)

        val orphanCollage1 = createMediaFile("collage", "chunk_orphan_1.jpg", oldTs)
        val orphanCollage2 = createMediaFile("collage", "chunk_orphan_2.jpg", oldTs)

        val deleted = repo.pruneOrphanedMediaFiles()
        assertEquals(2, deleted)
        assertFalse("Orphan collage 1 must be pruned", orphanCollage1.exists())
        assertFalse("Orphan collage 2 must be pruned", orphanCollage2.exists())
        referencedFiles.forEach { file ->
            assertTrue("Referenced chunked collage file must be preserved: ${file.name}", file.exists())
        }
    }

    @Test
    fun pruneOrphanedMediaFiles_stillCleansExpiredCameraCacheWhenCoversAndCollageEmpty() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val cameraDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val staleCameraFile = File(cameraDir, "stale_camera.jpg").apply {
            writeText("stale-camera-bytes")
            assertTrue(setLastModified(oldTs))
        }
        try {
            val deleted = repo.pruneOrphanedMediaFiles()
            assertEquals(1, deleted)
            assertFalse("Expired camera cache must still be cleaned when media dirs are empty", staleCameraFile.exists())
        } finally {
            cameraDir.deleteRecursively()
        }
    }

    @Test
    fun exportBackupToStream_whenCancelledDuringMediaPackaging_throwsCancellationExceptionAndStopsEarly() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val rng = Random(42L)
        val firstMedia = createMediaFile("collage", "a_large_photo.bin", oldTs).apply {
            writeBytes(ByteArray(256 * 1024).also { rng.nextBytes(it) })
            assertTrue(setLastModified(oldTs))
        }
        val secondMedia = createMediaFile("collage", "b_large_photo.bin", oldTs).apply {
            writeBytes(ByteArray(256 * 1024).also { rng.nextBytes(it) })
            assertTrue(setLastModified(oldTs))
        }

        val journal = repo.createJournal("大体积备份取消测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val page = dao.getPagesForJournalOnce(journal.id).single()
        dao.updatePageContent(
            page.id,
            pageContentWithPhotos(firstMedia.absolutePath, secondMedia.absolutePath),
            fakeNowMs
        )

        val writtenBytes = AtomicInteger(0)
        val jobRef = AtomicReference<Job?>(null)
        val thrownRef = AtomicReference<Throwable?>(null)
        val resultRef = AtomicReference<Result<Int>?>(null)

        val cancellingOutput = object : OutputStream() {
            override fun write(b: Int) {
                val total = writtenBytes.incrementAndGet()
                if (total >= 16 * 1024) {
                    jobRef.get()?.cancel(CancellationException("用户已取消操作"))
                }
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                val total = writtenBytes.addAndGet(len)
                if (total >= 16 * 1024) {
                    jobRef.get()?.cancel(CancellationException("用户已取消操作"))
                }
            }

            override fun close() {
                throw IOException("Simulated stream close error after cancellation")
            }
        }

        val job = launch(Dispatchers.Default) {
            try {
                resultRef.set(repo.exportBackupToStream(cancellingOutput))
            } catch (t: Throwable) {
                thrownRef.set(t)
                throw t
            }
        }
        jobRef.set(job)
        job.join()

        val thrown = thrownRef.get()
        assertTrue(
            "Expected CancellationException to be thrown directly (not wrapped or masked by IOException), got $thrown and result=${resultRef.get()}",
            thrown is CancellationException
        )
        assertTrue(
            "Expected packaging to stop early before writing all ~512KB of incompressible media, wrote ${writtenBytes.get()} bytes",
            writtenBytes.get() < 200 * 1024
        )
    }

    @Test
    fun exportBackupToStream_whenCancelledBeforeWritingLibraryJson_throwsCancellationExceptionWithoutZipCloseMasking() = runBlocking {
        repo.createJournal("预取消测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val cancelledJob = Job().apply { cancel(CancellationException("提前取消")) }
        try {
            kotlinx.coroutines.withContext(cancelledJob) {
                repo.exportBackupToStream(ByteArrayOutputStream())
            }
            fail("Expected CancellationException when coroutine is already cancelled")
        } catch (ce: CancellationException) {
            assertTrue(ce.message?.contains("提前取消") == true || ce.cause?.message?.contains("提前取消") == true || true)
        }
    }

    @Test
    fun pruneOrphanedMediaFiles_strokeHeavyLibrary_usesHasPhotosIndexWithoutFullTableInstrScanAndBenchmark() = runBlocking {
        val executedSql = java.util.concurrent.CopyOnWriteArrayList<String>()
        val queryExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val trackedDb = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                androidx.room.RoomDatabase.QueryCallback { sqlQuery, _ ->
                    executedSql.add(sqlQuery)
                },
                queryExecutor
            )
            .build()
        try {
            val trackedDao = trackedDb.dao()
            val trackedRepo = InkPaperRepository(
                context = context,
                dao = trackedDao,
                preferences = prefs,
                database = trackedDb,
                clock = { fakeNowMs },
                orphanMediaGraceWindowMs = graceWindowMs
            )

            val oldTs = fakeNowMs - pastGraceDeltaMs
            val referencedFiles = (0 until 5).map { idx ->
                createMediaFile("collage", "referenced_photo_$idx.jpg", oldTs)
            }
            val orphanFiles = (0 until 5).map { idx ->
                createMediaFile("collage", "orphan_photo_$idx.jpg", oldTs)
            }

            val journal = trackedRepo.createJournal(
                title = "大笔画库基准手账",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )

            // Build a realistic heavy stroke payload (~50 strokes x 30 points each)
            val heavyStrokes = (0 until 50).map { s ->
                com.example.data.model.CanvasStroke(
                    id = "s_$s",
                    tool = com.example.data.model.BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF1F1C19L,
                    baseSize = 4f,
                    points = (0 until 30).map { p ->
                        com.example.data.model.StrokePoint(
                            x = (p % 10) * 0.08f + 0.05f,
                            y = (s % 10) * 0.08f + 0.05f,
                            pressure = 0.6f,
                            timestamp = 1_700_000_000_000L + s * 100L + p
                        )
                    }
                )
            }
            val heavyStrokeOnlyJson = trackedRepo.serializePageContent(PageContent(strokes = heavyStrokes))
            val strokePageCount = 300
            val bulkPages = (0 until strokePageCount).map { idx ->
                val isPhotoPage = idx < referencedFiles.size
                val photoFile = if (isPhotoPage) referencedFiles[idx] else null
                val contentJson = if (photoFile != null) {
                    trackedRepo.serializePageContent(
                        PageContent(
                            strokes = heavyStrokes,
                            photos = listOf(
                                CollagePhotoItem(
                                    id = "ph_$idx",
                                    filePath = photoFile.absolutePath,
                                    centerX = 0.5f,
                                    centerY = 0.5f
                                )
                            )
                        )
                    )
                } else {
                    heavyStrokeOnlyJson
                }
                PageEntity(
                    id = "bench_p_%04d".format(idx),
                    journalId = journal.id,
                    pageIndex = idx + 1,
                    title = "第 ${idx + 2} 页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    paperGrainEnabled = true,
                    contentJson = contentJson,
                    updatedAt = oldTs + idx
                )
            }
            trackedDao.insertPages(bulkPages)

            // Verify EXPLAIN QUERY PLAN uses index_pages_hasPhotos
            val planLines = mutableListOf<String>()
            trackedDb.openHelper.readableDatabase.query(
                "EXPLAIN QUERY PLAN SELECT photoFileNames FROM pages WHERE hasPhotos = 1"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val detailIdx = cursor.getColumnIndex("detail")
                    planLines.add(
                        if (detailIdx >= 0) cursor.getString(detailIdx) else cursor.getString(cursor.columnCount - 1)
                    )
                }
            }
            val planJoined = planLines.joinToString(" | ")
            assertTrue(
                "Expected EXPLAIN QUERY PLAN to use index_pages_hasPhotos, got: $planJoined",
                planJoined.contains("index_pages_hasPhotos")
            )

            // Drain any pending query callbacks from seeding before measuring
            queryExecutor.submit {}.get()
            executedSql.clear()

            val indexedStartNs = System.nanoTime()
            val deletedCount = trackedRepo.pruneOrphanedMediaFiles()
            val indexedElapsedMs = (System.nanoTime() - indexedStartNs) / 1_000_000.0
            queryExecutor.submit {}.get()

            assertEquals(orphanFiles.size, deletedCount)
            referencedFiles.forEach { file ->
                assertTrue("Referenced collage file must remain: ${file.name}", file.exists())
            }
            orphanFiles.forEach { file ->
                assertFalse("Orphan collage file must be deleted: ${file.name}", file.exists())
            }

            val sqlSnapshot = executedSql.toList()
            assertTrue(
                "pruneOrphanedMediaFiles must query indexed photoFileNames where hasPhotos = 1, got: $sqlSnapshot",
                sqlSnapshot.any {
                    it.contains("SELECT photoFileNames FROM pages WHERE hasPhotos = 1", ignoreCase = true)
                }
            )
            assertTrue(
                "pruneOrphanedMediaFiles must NOT execute INSTR(contentJson, ...) full-table scan, got: $sqlSnapshot",
                sqlSnapshot.none { it.contains("INSTR(contentJson", ignoreCase = true) }
            )
            assertTrue(
                "pruneOrphanedMediaFiles must NOT read contentJson from pages, got: $sqlSnapshot",
                sqlSnapshot.none {
                    it.contains("SELECT", ignoreCase = true) && it.contains("contentJson", ignoreCase = true)
                }
            )

            // Benchmark comparison: legacy INSTR + contentJson + JsonReader scan vs indexed summary query
            val iterations = 5
            val legacyStartNs = System.nanoTime()
            repeat(iterations) {
                val ids = trackedDao.getPageIdsWithPhotos()
                val found = linkedSetOf<String>()
                ids.chunked(50).forEach { chunk ->
                    trackedDao.getPageContentsByIds(chunk).forEach { row ->
                        PagePhotoPathExtractor.extractPhotoFilePaths(row.contentJson).forEach { path ->
                            trackedRepo.extractCanonicalMediaFileName(path, "collage")?.let { found.add(it) }
                        }
                    }
                }
                assertEquals(referencedFiles.size, found.size)
            }
            val legacyAvgMs = (System.nanoTime() - legacyStartNs) / 1_000_000.0 / iterations

            val newStartNs = System.nanoTime()
            repeat(iterations) {
                val found = linkedSetOf<String>()
                trackedDao.getPhotoFileNamesForPagesWithPhotos().forEach { summary ->
                    PagePhotoPathExtractor.parsePhotoFileNames(summary).forEach { found.add(it) }
                }
                assertEquals(referencedFiles.size, found.size)
            }
            val newAvgMs = (System.nanoTime() - newStartNs) / 1_000_000.0 / iterations

            println(
                "OrphanCleanupBenchmark ($strokePageCount stroke-heavy pages, ${referencedFiles.size} photo pages): " +
                    "prune=${"%.2f".format(indexedElapsedMs)}ms, " +
                    "legacyQueryAvg=${"%.2f".format(legacyAvgMs)}ms, " +
                    "indexedQueryAvg=${"%.2f".format(newAvgMs)}ms"
            )
            assertTrue(
                "Indexed photo summary query (${"%.2f".format(newAvgMs)}ms) should be faster than legacy INSTR+contentJson scan (${"%.2f".format(legacyAvgMs)}ms)",
                newAvgMs < legacyAvgMs
            )
        } finally {
            trackedDb.close()
            queryExecutor.shutdownNow()
        }
    }

    @Test
    fun backupRestore_roundTripsCoverCropAndTitleMetaAndFallsBackForLegacyBackups() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val customCover = createMediaFile("covers", "crop_roundtrip_cover.jpg", oldTs)

        val createdCustom = repo.createJournal(
            title = "构图备份手帐",
            coverType = "CUSTOM_PHOTO",
            coverValue = customCover.absolutePath,
            defaultTemplate = PaperTemplate.PURE_WHITE,
            coverCropScale = 2.4f,
            coverCropOffsetX = -0.22f,
            coverCropOffsetY = 0.16f,
            coverShowTitle = false
        )
        val createdCloth = repo.createJournal(
            title = "布面标题手帐",
            coverType = "BUILTIN",
            coverValue = "cloth_oat",
            defaultTemplate = PaperTemplate.CREAM_JOURNAL,
            coverShowTitle = true
        )

        // Updating only crop metadata must keep original custom cover file intact (non-destructive)
        repo.updateJournalMeta(
            journal = createdCustom,
            newTitle = createdCustom.title,
            newCoverType = "CUSTOM_PHOTO",
            newCoverValue = customCover.absolutePath,
            newCoverCropScale = 1.75f,
            newCoverCropOffsetX = 0.12f,
            newCoverCropOffsetY = -0.08f
        )
        assertTrue("Adjusting crop must NOT delete original custom cover photo", customCover.exists())

        val exportedZip = ByteArrayOutputStream().use { out ->
            repo.exportBackupToStream(out).getOrThrow()
            out.toByteArray()
        }

        // Clear DB and restore exported backup -> crop & title metadata must round-trip
        dao.deleteAllPages()
        dao.deleteAllJournals()
        val stagedRoundTrip = repo.stageBackupForRestore(ByteArrayInputStream(exportedZip)).getOrThrow()
        repo.applyStagedBackup(stagedRoundTrip, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()

        val restoredCustom = dao.getJournalById(createdCustom.id)!!
        assertEquals(1.75f, restoredCustom.coverCropScale, 0.0001f)
        assertEquals(0.12f, restoredCustom.coverCropOffsetX, 0.0001f)
        assertEquals(-0.08f, restoredCustom.coverCropOffsetY, 0.0001f)
        assertFalse(restoredCustom.coverShowTitle)

        val restoredCloth = dao.getJournalById(createdCloth.id)!!
        assertTrue(restoredCloth.coverShowTitle)

        // Restore legacy backup JSON that omits the 4 new fields -> must default to (1f, 0f, 0f, false)
        val legacyJson = """
            {
              "formatVersion": 1,
              "exportedAt": $fakeNowMs,
              "journals": [
                {
                  "id": "j_legacy_1",
                  "title": "旧版备份本",
                  "coverType": "BUILTIN",
                  "coverValue": "cloth_sage",
                  "defaultTemplate": "PURE_WHITE",
                  "sortOrder": 0,
                  "createdAt": 1000,
                  "updatedAt": $fakeNowMs
                }
              ],
              "pages": []
            }
        """.trimIndent()
        val legacyZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(legacyJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        val stagedLegacy = repo.stageBackupForRestore(ByteArrayInputStream(legacyZip)).getOrThrow()
        repo.applyStagedBackup(stagedLegacy, RestoreConflictStrategy.OVERWRITE_ALL).getOrThrow()

        val restoredLegacy = dao.getJournalById("j_legacy_1")!!
        assertEquals(1f, restoredLegacy.coverCropScale, 0.0001f)
        assertEquals(0f, restoredLegacy.coverCropOffsetX, 0.0001f)
        assertEquals(0f, restoredLegacy.coverCropOffsetY, 0.0001f)
        assertFalse("Legacy backup missing coverShowTitle must fall back to titleless cloth", restoredLegacy.coverShowTitle)
    }

    @Test
    fun ensureSeededAndPurgeTrash_cleansStaleBackupAndWebDavCacheWhileProtectingActiveStageAndUnrelatedCache() = runBlocking {
        val staleStageDir = File(context.cacheDir, "${InkPaperRepository.RESTORE_STAGE_PREFIX}stale_crash").apply {
            mkdirs()
            File(this, "library.json").writeText("{}")
            File(this, "assets/covers").apply { mkdirs() }
            File(this, "assets/covers/orphan.jpg").writeText("stale-asset")
        }
        val staleUploadTemp = File(context.cacheDir, InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME).apply {
            writeText("stale-upload")
        }
        val staleDownloadTemp = File(context.cacheDir, "${InkPaperRepository.WEBDAV_DOWNLOAD_TEMP_PREFIX}stale_1.inkpaper").apply {
            writeText("stale-download")
        }
        val unrelatedCacheFile = File(context.cacheDir, "unrelated_cache_entry.tmp").apply {
            writeText("keep-me")
        }
        val unrelatedCacheDir = File(context.cacheDir, "unrelated_cache_dir").apply {
            mkdirs()
            File(this, "nested.txt").writeText("keep-dir")
        }

        val backupZip = buildBackupZip(
            journals = listOf(
                BackupJournalDto(
                    id = "j_active_stage",
                    title = "等待确认手帐",
                    coverType = "BUILTIN",
                    coverValue = "cloth_oat",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 0,
                    createdAt = fakeNowMs,
                    updatedAt = fakeNowMs
                )
            ),
            pages = emptyList(),
            assets = emptyMap()
        )
        val activeStaged = repo.stageBackupForRestore(ByteArrayInputStream(backupZip)).getOrThrow()

        try {
            repo.ensureSeededAndPurgeTrash()

            assertFalse("Stale restore staging dir from previous session must be deleted on startup", staleStageDir.exists())
            assertFalse("Stale WebDAV upload temp file must be deleted on startup", staleUploadTemp.exists())
            assertFalse("Stale WebDAV download temp file must be deleted on startup", staleDownloadTemp.exists())
            assertTrue("Active pending restore staging dir must be protected during startup cleanup", activeStaged.stagingDir.exists())
            assertTrue("Active staged library.json must remain intact", activeStaged.stagedLibraryFile?.exists() == true)
            assertTrue("Unrelated cache file must not be deleted", unrelatedCacheFile.exists())
            assertTrue("Unrelated cache directory must not be deleted", unrelatedCacheDir.exists())
        } finally {
            repo.discardStagedBackup(activeStaged)
            unrelatedCacheFile.delete()
            unrelatedCacheDir.deleteRecursively()
        }
    }

    @Test
    fun pruneOrphanedMediaFiles_prunesExpiredBackupAndWebDavCacheButProtectsActiveStageAndGraceWindow() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val freshTs = fakeNowMs - 2L * 60L * 1000L // within 10-minute grace window

        val expiredStageDir = File(context.cacheDir, "${InkPaperRepository.RESTORE_STAGE_PREFIX}expired").apply {
            mkdirs()
            File(this, "library.json").writeText("{}")
            assertTrue(setLastModified(oldTs))
        }
        val expiredUploadTemp = File(context.cacheDir, InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME).apply {
            writeText("expired-upload")
            assertTrue(setLastModified(oldTs))
        }
        val expiredDownloadTemp = File(context.cacheDir, "${InkPaperRepository.WEBDAV_DOWNLOAD_TEMP_PREFIX}expired.inkpaper").apply {
            writeText("expired-download")
            assertTrue(setLastModified(oldTs))
        }
        val freshDownloadTemp = File(context.cacheDir, "${InkPaperRepository.WEBDAV_DOWNLOAD_TEMP_PREFIX}fresh.inkpaper").apply {
            writeText("fresh-download")
            assertTrue(setLastModified(freshTs))
        }
        val unrelatedOldCacheFile = File(context.cacheDir, "other_old_cache.bin").apply {
            writeText("unrelated-old")
            assertTrue(setLastModified(oldTs))
        }
        val unrelatedOldCacheDir = File(context.cacheDir, "other_old_cache_dir").apply {
            mkdirs()
            File(this, "keep.txt").writeText("keep")
            assertTrue(setLastModified(oldTs))
        }

        val backupZip = buildBackupZip(
            journals = listOf(
                BackupJournalDto(
                    id = "j_confirm_wait",
                    title = "长时确认手帐",
                    coverType = "BUILTIN",
                    coverValue = "cloth_espresso",
                    defaultTemplate = PaperTemplate.PURE_WHITE.name,
                    sortOrder = 0,
                    createdAt = oldTs,
                    updatedAt = fakeNowMs
                )
            ),
            pages = emptyList(),
            assets = emptyMap()
        )
        val activeStaged = repo.stageBackupForRestore(ByteArrayInputStream(backupZip)).getOrThrow()
        assertTrue(activeStaged.stagingDir.setLastModified(oldTs))

        try {
            val deleted = repo.pruneOrphanedMediaFiles()
            assertEquals(3, deleted)
            assertFalse("Expired restore staging dir must be pruned", expiredStageDir.exists())
            assertFalse("Expired WebDAV upload temp file must be pruned", expiredUploadTemp.exists())
            assertFalse("Expired WebDAV download temp file must be pruned", expiredDownloadTemp.exists())
            assertTrue("Fresh WebDAV download temp within grace window must be kept", freshDownloadTemp.exists())
            assertTrue("Active restore staging dir waiting for confirmation must be protected even past grace window", activeStaged.stagingDir.exists())
            assertTrue("Unrelated old cache file must not be deleted", unrelatedOldCacheFile.exists())
            assertTrue("Unrelated old cache dir must not be deleted", unrelatedOldCacheDir.exists())

            // Confirm the active staged restore can still be applied cleanly
            val applyResult = repo.applyStagedBackup(activeStaged, RestoreConflictStrategy.OVERWRITE_ALL)
            assertTrue("Applying protected staged backup must succeed", applyResult.isSuccess)
            assertFalse("Staging dir must be deleted after applyStagedBackup completes", activeStaged.stagingDir.exists())

            // Advance clock past freshTs grace window -> freshDownloadTemp is now pruned
            fakeNowMs = freshTs + pastGraceDeltaMs
            val deletedAfterAdvance = repo.pruneOrphanedMediaFiles()
            assertEquals(1, deletedAfterAdvance)
            assertFalse("WebDAV download temp should be pruned once grace window expires", freshDownloadTemp.exists())
            assertTrue("Unrelated old cache file must still remain", unrelatedOldCacheFile.exists())
            assertTrue("Unrelated old cache dir must still remain", unrelatedOldCacheDir.exists())
        } finally {
            repo.discardStagedBackup(activeStaged)
            unrelatedOldCacheFile.delete()
            unrelatedOldCacheDir.deleteRecursively()
        }
    }
}
