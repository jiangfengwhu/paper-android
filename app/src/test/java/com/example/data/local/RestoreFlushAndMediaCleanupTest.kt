package com.example.data.local

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.RollerPattern
import com.example.ui.InkPaperViewModel
import com.example.ui.SnackbarEvent
import com.example.ui.canvas.RollerPatternSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RestoreFlushAndMediaCleanupTest {

    private lateinit var application: Application
    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository
    private var fakeNowMs: Long = 1_760_000_000_000L

    private val graceWindowMs = InkPaperRepository.DEFAULT_ORPHAN_MEDIA_GRACE_WINDOW_MS
    private val pastGraceDeltaMs = graceWindowMs + 60_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        application = ApplicationProvider.getApplicationContext()
        context = application
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        runBlocking {
            prefs.markInitialSeedCompleted()
            prefs.markShowcaseJournalSeeded()
            prefs.clearToolStateForTest()
        }
        RollerPatternSelection.resetForTest()
        fakeNowMs = 1_760_000_000_000L
        repo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db,
            clock = { fakeNowMs },
            orphanMediaGraceWindowMs = graceWindowMs
        )
        cleanTempDirs()
    }

    @After
    fun tearDown() {
        RollerPatternSelection.resetForTest()
        runBlocking {
            prefs.clearToolStateForTest()
        }
        db.close()
        cleanTempDirs()
        Dispatchers.resetMain()
    }

    private fun cleanTempDirs() {
        File(context.filesDir, "covers").deleteRecursively()
        File(context.filesDir, "collage").deleteRecursively()
        File(context.cacheDir, "camera").deleteRecursively()
        File(context.cacheDir, "exif_test_inputs").deleteRecursively()
        context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            ?.forEach { it.deleteRecursively() }
    }

    private fun sampleStroke(id: String): CanvasStroke {
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(
                StrokePoint(0.1f, 0.2f, 0.5f, 0f),
                StrokePoint(0.4f, 0.5f, 0.6f, 0f)
            )
        )
    }

    private fun buildBackupZip(
        serializerRepo: InkPaperRepository,
        journals: List<BackupJournalDto>,
        pages: List<BackupPageDto>
    ): ByteArray {
        val adapter = serializerRepo.moshi.adapter(InkPaperBackupPayload::class.java)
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
        }
        return baos.toByteArray()
    }

    private fun createJpegWithExifOrientation(
        name: String,
        width: Int,
        height: Int,
        orientation: Int
    ): File {
        val dir = File(context.cacheDir, "exif_test_inputs").apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(file).use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 92, out))
            }
        } finally {
            bmp.recycle()
        }
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        exif.saveAttributes()
        return file
    }

    @Test
    fun confirmPendingRestore_flushesPendingDebouncedPageSaveBeforeApplyingBackup() = runBlocking {
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        ).apply {
            lastLocationSaver = { _, _ -> }
            pageSaveDebounceMillis = 60_000L
        }

        val journal = vm.repository.createJournal(
            title = "恢复测试手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).single()

        vm.openPageCanvas(journal.id, page.id)
        withTimeout(3_000) {
            while (vm.loadedPageId.value != page.id) {
                delay(10)
            }
        }

        var flushedStaleStrokeId: String? = null
        val originalSaver = vm.pageContentSaver
        vm.pageContentSaver = { pageId, content ->
            flushedStaleStrokeId = content.strokes.lastOrNull()?.id
            originalSaver(pageId, content)
        }

        // Queue a debounced save that has NOT yet flushed to Room
        vm.addStroke(sampleStroke("stale_local_stroke"))
        assertEquals(1, vm.livePageContent.value.strokes.size)

        // Stage a backup containing restored content for the same page
        val restoredJson = vm.repository.serializePageContent(
            PageContent(strokes = listOf(sampleStroke("restored_backup_stroke")))
        )
        val zipBytes = buildBackupZip(
            serializerRepo = vm.repository,
            journals = listOf(
                BackupJournalDto(
                    id = journal.id,
                    title = journal.title,
                    coverType = journal.coverType,
                    coverValue = journal.coverValue,
                    defaultTemplate = journal.defaultTemplate,
                    sortOrder = journal.sortOrder,
                    createdAt = journal.createdAt,
                    updatedAt = fakeNowMs
                )
            ),
            pages = listOf(
                BackupPageDto(
                    id = page.id,
                    journalId = journal.id,
                    pageIndex = 0,
                    title = page.title,
                    paperTemplate = page.paperTemplate,
                    paperGrainEnabled = page.paperGrainEnabled,
                    contentJson = restoredJson,
                    updatedAt = fakeNowMs
                )
            )
        )

        vm.importInkPaperBackup(ByteArrayInputStream(zipBytes))
        withTimeout(3_000) {
            while (vm.pendingRestore.value == null) {
                delay(10)
            }
        }

        vm.confirmPendingRestore(RestoreConflictStrategy.OVERWRITE_ALL)
        withTimeout(5_000) {
            while (vm.isBusy.value) {
                delay(10)
            }
        }

        // Pending debounced save was flushed before applyStagedBackup, and restored content won
        assertEquals("stale_local_stroke", flushedStaleStrokeId)
        val finalPage = vm.repository.getPageOnce(page.id)
        assertNotNull(finalPage)
        val finalContent = vm.repository.parsePageContent(finalPage!!.contentJson)
        assertEquals(
            listOf("restored_backup_stroke"),
            finalContent.strokes.map { it.id }
        )
    }

    @Test
    fun importPickedImage_swapsAspectRatioForExif90And270Orientations() = runBlocking {
        val rotated90 = createJpegWithExifOrientation(
            name = "landscape_rot90.jpg",
            width = 200,
            height = 100,
            orientation = ExifInterface.ORIENTATION_ROTATE_90
        )
        val rotated270 = createJpegWithExifOrientation(
            name = "landscape_rot270.jpg",
            width = 200,
            height = 100,
            orientation = ExifInterface.ORIENTATION_ROTATE_270
        )
        val normal = createJpegWithExifOrientation(
            name = "landscape_normal.jpg",
            width = 200,
            height = 100,
            orientation = ExifInterface.ORIENTATION_NORMAL
        )

        val result90 = repo.importPickedImage(Uri.fromFile(rotated90), "collage")
        val result270 = repo.importPickedImage(Uri.fromFile(rotated270), "collage")
        val resultNormal = repo.importPickedImage(Uri.fromFile(normal), "collage")

        assertNotNull(result90)
        assertNotNull(result270)
        assertNotNull(resultNormal)

        assertTrue("EXIF 90° rotated landscape image should have portrait aspect < 1f", result90!!.second < 1f)
        assertEquals(0.5f, result90.second, 0.02f)

        assertTrue("EXIF 270° rotated landscape image should have portrait aspect < 1f", result270!!.second < 1f)
        assertEquals(0.5f, result270.second, 0.02f)

        assertEquals(2.0f, resultNormal!!.second, 0.02f)
    }

    @Test
    fun importPickedImage_downsamplesHighResCollageAndCoverImages_andAppliesExifRotation() = runBlocking {
        val highResCollage = createJpegWithExifOrientation(
            name = "highres_collage_rot90.jpg",
            width = 3000,
            height = 2000,
            orientation = ExifInterface.ORIENTATION_ROTATE_90
        )
        val collageResult = repo.importPickedImage(Uri.fromFile(highResCollage), "collage")
        assertNotNull(collageResult)
        val (collagePath, collageAspect) = collageResult!!
        val collageBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(collagePath, collageBounds)
        assertTrue(
            "Collage long edge must be <= ${InkPaperRepository.COLLAGE_IMAGE_MAX_EDGE_PX}, got ${collageBounds.outWidth}x${collageBounds.outHeight}",
            maxOf(collageBounds.outWidth, collageBounds.outHeight) <= InkPaperRepository.COLLAGE_IMAGE_MAX_EDGE_PX
        )
        assertTrue(
            "EXIF 90° rotated 3000x2000 image should be persisted upright as portrait",
            collageBounds.outHeight > collageBounds.outWidth
        )
        assertEquals(2000f / 3000f, collageAspect, 0.03f)

        val highResCover = createJpegWithExifOrientation(
            name = "highres_cover.jpg",
            width = 2400,
            height = 1600,
            orientation = ExifInterface.ORIENTATION_NORMAL
        )
        val coverResult = repo.importPickedImage(Uri.fromFile(highResCover), "covers")
        assertNotNull(coverResult)
        val (coverPath, coverAspect) = coverResult!!
        val coverBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(coverPath, coverBounds)
        assertTrue(
            "Cover long edge must be <= ${InkPaperRepository.COVER_IMAGE_MAX_EDGE_PX}, got ${coverBounds.outWidth}x${coverBounds.outHeight}",
            maxOf(coverBounds.outWidth, coverBounds.outHeight) <= InkPaperRepository.COVER_IMAGE_MAX_EDGE_PX
        )
        assertEquals(1.5f, coverAspect, 0.03f)
    }

    @Test
    fun importPickedImage_rejectsEmptyAndCorruptedFiles_andLeavesNoResidualFiles() = runBlocking {
        val collageDir = File(context.filesDir, "collage").apply {
            deleteRecursively()
            mkdirs()
        }
        val coversDir = File(context.filesDir, "covers").apply {
            deleteRecursively()
            mkdirs()
        }

        val emptyFile = File(context.cacheDir, "empty_photo.jpg").apply {
            writeBytes(ByteArray(0))
        }
        val fakeCorruptFile = File(context.cacheDir, "fake_corrupt.jpg").apply {
            writeText("not-a-real-jpeg-file-payload")
        }

        val emptyResult = repo.importPickedImage(Uri.fromFile(emptyFile), "collage")
        val corruptResult = repo.importPickedImage(Uri.fromFile(fakeCorruptFile), "covers")

        assertNull("0-byte file must be rejected", emptyResult)
        assertNull("Corrupted/fake image file must be rejected", corruptResult)
        assertTrue(
            "No residual files should remain in collage dir",
            collageDir.listFiles().orEmpty().isEmpty()
        )
        assertTrue(
            "No residual files should remain in covers dir",
            coversDir.listFiles().orEmpty().isEmpty()
        )
    }

    @Test
    fun pruneOrphanedMediaFiles_protectsSpecifiedPathsAndCleansExpiredCameraCache() = runBlocking {
        val oldTs = fakeNowMs - pastGraceDeltaMs
        val freshTs = fakeNowMs - 60_000L

        val collageDir = File(context.filesDir, "collage").apply { mkdirs() }
        val protectedCollage = File(collageDir, "undo_protected.jpg").apply {
            writeText("protected-collage")
            assertTrue(setLastModified(oldTs))
        }
        val orphanCollage = File(collageDir, "orphan_collage.jpg").apply {
            writeText("orphan-collage")
            assertTrue(setLastModified(oldTs))
        }

        val cameraDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val expiredCamera = File(cameraDir, "capture_old.jpg").apply {
            writeText("old-camera-temp")
            assertTrue(setLastModified(oldTs))
        }
        val freshCamera = File(cameraDir, "capture_fresh.jpg").apply {
            writeText("fresh-camera-temp")
            assertTrue(setLastModified(freshTs))
        }

        val deletedCount = repo.pruneOrphanedMediaFiles(
            protectedPaths = setOf(protectedCollage.absolutePath)
        )

        assertEquals(2, deletedCount)
        assertTrue("Protected collage file must be preserved", protectedCollage.exists())
        assertFalse("Unprotected orphan collage file should be deleted", orphanCollage.exists())
        assertFalse("Expired camera cache file should be deleted", expiredCamera.exists())
        assertTrue("Fresh camera cache file within grace window must be preserved", freshCamera.exists())
    }

    @Test
    fun deletePageUndoWindow_protectsDeletedPageCollagePhotoFromOrphanPrune() = runBlocking {
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        ).apply {
            lastLocationSaver = { _, _ -> }
        }

        val collageDir = File(context.filesDir, "collage").apply { mkdirs() }
        val photoFile = File(collageDir, "undo_window_photo.jpg").apply {
            writeText("collage-bytes")
            assertTrue(setLastModified(System.currentTimeMillis() - pastGraceDeltaMs))
        }

        val journal = vm.repository.createJournal(
            title = "撤销保护测试",
            coverType = "BUILTIN",
            coverValue = "cloth_sage",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.createPage(journal.id)
        vm.repository.savePageContent(
            page.id,
            PageContent(
                photos = listOf(
                    CollagePhotoItem(
                        id = "ph_undo",
                        filePath = photoFile.absolutePath,
                        centerX = 0.5f,
                        centerY = 0.5f
                    )
                )
            )
        )
        val targetPage = vm.repository.getPageOnce(page.id)!!

        val received = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            received += vm.snackbarEvent.first()
        }
        vm.deletePage(targetPage)
        withTimeout(3_000) {
            while (received.isEmpty()) {
                delay(10)
            }
        }
        collector.cancel()

        assertTrue(photoFile.absolutePath in vm.protectedUndoMediaPaths())

        // Even with graceWindowMs = 0, the collage photo in the active delete-undo window is protected
        vm.repository.pruneOrphanedMediaFiles(graceWindowMs = 0L)
        assertTrue("Collage photo referenced by undoable deleted page must not be pruned", photoFile.exists())

        // Trigger undo and confirm the photo file is still intact and page is restored
        val undoEvent = received.first()
        assertNotNull(undoEvent.onAction)
        undoEvent.onAction!!.invoke()
        withTimeout(3_000) {
            while (vm.repository.getPageOnce(page.id) == null) {
                delay(10)
            }
        }
        assertTrue(photoFile.exists())
        assertTrue(vm.protectedUndoMediaPaths().isEmpty())
    }

    @Test
    fun activeRollerPatternId_persistsInPreferencesAndRestoresAcrossViewModels() = runBlocking {
        // Default when unset
        assertEquals(RollerPattern.DEFAULT.id, prefs.activeRollerPatternId.first())
        assertEquals(RollerPattern.DEFAULT.id, prefs.getActiveRollerPatternId())

        // Direct PreferencesRepository round-trip and invalid fallback
        prefs.setActiveRollerPatternId(RollerPattern.POLKA_DOTS.id)
        assertEquals(RollerPattern.POLKA_DOTS.id, prefs.activeRollerPatternId.first())
        assertEquals(RollerPattern.POLKA_DOTS.id, prefs.getActiveRollerPatternId())

        prefs.setActiveRollerPatternId("UNKNOWN_PATTERN_ID")
        assertEquals(RollerPattern.DEFAULT.id, prefs.activeRollerPatternId.first())

        // End-to-end ViewModel + RollerPatternSelection persistence across cold start
        val firstVm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        )
        RollerPatternSelection.select(RollerPattern.HALFTONE_GRID)
        withTimeout(2_000) {
            while (prefs.getActiveRollerPatternId() != RollerPattern.HALFTONE_GRID.id) {
                delay(10)
            }
        }

        // Simulate cold start: reset in-memory singleton and create a new ViewModel
        RollerPatternSelection.resetForTest()
        assertEquals(RollerPattern.DEFAULT, RollerPatternSelection.current)

        val secondVm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        )
        withTimeout(2_000) {
            while (RollerPatternSelection.current != RollerPattern.HALFTONE_GRID) {
                delay(10)
            }
        }
        assertEquals(RollerPattern.HALFTONE_GRID, RollerPatternSelection.current)
        // Keep references alive until assertions complete
        assertNotNull(firstVm)
        assertNotNull(secondVm)
    }
}
