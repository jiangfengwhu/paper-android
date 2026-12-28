package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PreferencesRepository
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InkPaperViewModelMediaProtectionTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application
    private val createdFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        createdFiles.forEach { runCatching { it.delete() } }
        createdFiles.clear()
        Dispatchers.resetMain()
    }

    private fun createAgedCollageFile(prefix: String): File {
        val collageDir = File(application.filesDir, "collage").apply { mkdirs() }
        val file = File(collageDir, "${prefix}_${UUID.randomUUID()}.jpg")
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        // Age well past the 10-minute orphan media grace window
        val agedTimestamp = System.currentTimeMillis() - 60L * 60L * 1000L
        file.setLastModified(agedTimestamp)
        createdFiles += file
        return file
    }

    private fun samplePhoto(id: String, file: File): CollagePhotoItem {
        return CollagePhotoItem(
            id = id,
            filePath = file.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.44f,
            aspectRatio = 1.25f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
    }

    private suspend fun TestScope.waitUntil(
        timeoutMs: Long = 5_000L,
        condition: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCurrent()
            if (condition()) return
            Thread.sleep(20)
        }
        runCurrent()
    }

    @Test
    fun coldStartResume_deleteCollagePhotoBeforeDeferredCleanup_protectedByUndoStackAndUndoRestores() =
        runTest(testDispatcher) {
            val prefs = PreferencesRepository(application)
            prefs.markInitialSeedCompleted()
            prefs.markShowcaseJournalSeeded()

            val setupVm = InkPaperViewModel(application, autoSeed = false, preferencesRepository = prefs)
            val journal = setupVm.repository.createJournal(
                title = "冷启动删图保护测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = setupVm.repository.getPagesOnce(journal.id).first()
            val agedPhotoFile = createAgedCollageFile("cold_start_delete")
            val photoItem = samplePhoto("ph_cold_delete", agedPhotoFile)
            setupVm.repository.savePageContent(page.id, PageContent(photos = listOf(photoItem)))

            val cleanupCompleted = CompletableDeferred<Int>()
            val vm = InkPaperViewModel(
                application = application,
                autoSeed = true,
                preferencesRepository = prefs
            ).apply {
                lastLocationReader = { journal.id to page.id }
                lastLocationSaver = { _, _ -> }
                lastLocationClearer = { }
                journalLastPageSaver = { _, _ -> }
                pageSaveDebounceMillis = 0L
                deferredMediaCleanupDelayMillis = 3_000L
                mediaCleanupDispatcher = testDispatcher
                orphanMediaPruner = {
                    val deleted = repository.pruneOrphanedMediaFiles()
                    cleanupCompleted.complete(deleted)
                    deleted
                }
            }

            waitUntil {
                vm.tier.value == AppTier.Canvas(journal.id, page.id) &&
                    vm.loadedPageId.value == page.id &&
                    vm.livePageContent.value.photos.any { it.id == photoItem.id }
            }
            assertFalse("Deferred cleanup must not have run yet", cleanupCompleted.isCompleted)

            // Delete photo within the 3-second deferred cleanup window and flush to DB
            vm.deleteCollagePhoto(photoItem.id)
            vm.flushPendingPageSaveAndAwait()

            val persistedAfterDelete = vm.repository.parsePageContent(
                vm.repository.getPageOnce(page.id)!!.contentJson
            )
            assertTrue("DB should no longer reference deleted photo", persistedAfterDelete.photos.isEmpty())
            assertTrue("Live content should no longer contain deleted photo", vm.livePageContent.value.photos.isEmpty())
            assertTrue(
                "Undo stack must protect deleted photo path",
                agedPhotoFile.absolutePath in vm.protectedUndoMediaPaths()
            )

            // Trigger deferred orphan media cleanup after 3s
            advanceTimeBy(3_000L)
            waitUntil { cleanupCompleted.isCompleted }

            assertTrue(
                "Aged collage photo must survive deferred cleanup while referenced in _undoStack",
                agedPhotoFile.exists()
            )

            // Undo restores the photo intact
            vm.undo()
            vm.flushPendingPageSaveAndAwait()
            assertEquals(listOf(photoItem), vm.livePageContent.value.photos)
            assertTrue("Restored photo file must still exist on disk", agedPhotoFile.exists())
        }

    @Test
    fun coldStartResume_clearCanvasBeforeDeferredCleanup_protectedByUndoStackAndUndoRestores() =
        runTest(testDispatcher) {
            val prefs = PreferencesRepository(application)
            prefs.markInitialSeedCompleted()
            prefs.markShowcaseJournalSeeded()

            val setupVm = InkPaperViewModel(application, autoSeed = false, preferencesRepository = prefs)
            val journal = setupVm.repository.createJournal(
                title = "冷启动清空画布保护测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_navy",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = setupVm.repository.getPagesOnce(journal.id).first()
            val agedPhotoFile = createAgedCollageFile("cold_start_clear")
            val photoItem = samplePhoto("ph_cold_clear", agedPhotoFile)
            setupVm.repository.savePageContent(page.id, PageContent(photos = listOf(photoItem)))

            val cleanupCompleted = CompletableDeferred<Int>()
            val vm = InkPaperViewModel(
                application = application,
                autoSeed = true,
                preferencesRepository = prefs
            ).apply {
                lastLocationReader = { journal.id to page.id }
                lastLocationSaver = { _, _ -> }
                lastLocationClearer = { }
                journalLastPageSaver = { _, _ -> }
                pageSaveDebounceMillis = 0L
                deferredMediaCleanupDelayMillis = 3_000L
                mediaCleanupDispatcher = testDispatcher
                orphanMediaPruner = {
                    val deleted = repository.pruneOrphanedMediaFiles()
                    cleanupCompleted.complete(deleted)
                    deleted
                }
            }

            waitUntil {
                vm.tier.value == AppTier.Canvas(journal.id, page.id) &&
                    vm.loadedPageId.value == page.id &&
                    vm.livePageContent.value.photos.any { it.id == photoItem.id }
            }
            assertFalse("Deferred cleanup must not have run yet", cleanupCompleted.isCompleted)

            // Clear entire canvas within the 3-second window and flush to DB
            vm.clearPageStrokes()
            vm.flushPendingPageSaveAndAwait()

            val persistedAfterClear = vm.repository.parsePageContent(
                vm.repository.getPageOnce(page.id)!!.contentJson
            )
            assertTrue("DB should be empty after clearing canvas", persistedAfterClear.photos.isEmpty())
            assertTrue(
                "Undo stack must protect cleared photo path",
                agedPhotoFile.absolutePath in vm.protectedUndoMediaPaths()
            )

            // Trigger deferred orphan media cleanup after 3s
            advanceTimeBy(3_000L)
            waitUntil { cleanupCompleted.isCompleted }

            assertTrue(
                "Aged collage photo must survive deferred cleanup after clearPageStrokes",
                agedPhotoFile.exists()
            )

            // Undo restores the cleared photo intact
            vm.undo()
            vm.flushPendingPageSaveAndAwait()
            assertEquals(listOf(photoItem), vm.livePageContent.value.photos)
            assertTrue("Restored photo file must still exist on disk", agedPhotoFile.exists())
        }

    @Test
    fun pendingPageSavesAndLivePageContent_protectUnsavedPhotosFromOrphanCleanup() =
        runTest(testDispatcher) {
            val vm = InkPaperViewModel(application, autoSeed = false).apply {
                lastLocationSaver = { _, _ -> }
                journalLastPageSaver = { _, _ -> }
            }
            val journal = vm.repository.createJournal(
                title = "待刷盘与实时画布保护测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_sage",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val page = vm.repository.getPagesOnce(journal.id).first()

            // Case 1: Photo in pendingPageSaves + _livePageContent (debounced save not yet flushed to DB)
            val pendingPhotoFile = createAgedCollageFile("pending_save")
            vm.pageSaveDebounceMillis = 60_000L
            vm.photoImporter = { pendingPhotoFile.absolutePath to 1.0f }

            vm.openPageCanvas(journal.id, page.id)
            waitUntil { vm.loadedPageId.value == page.id }

            val importDone = CompletableDeferred<Unit>()
            vm.addCollagePhoto(Uri.parse("content://test/pending")) { importDone.complete(Unit) }
            waitUntil { importDone.isCompleted }

            // Confirm photo is NOT in DB yet, only in _livePageContent & pendingPageSaves
            val dbPhotosBeforeFlush = vm.repository.parsePageContent(
                vm.repository.getPageOnce(page.id)!!.contentJson
            ).photos
            assertTrue("Photo must not be persisted to DB while debounce is pending", dbPhotosBeforeFlush.isEmpty())
            assertTrue(
                "Unsaved photo path must be protected",
                pendingPhotoFile.absolutePath in vm.protectedUndoMediaPaths()
            )

            vm.repository.pruneOrphanedMediaFiles()
            assertTrue(
                "Photo in pendingPageSaves/_livePageContent must not be deleted by orphan cleanup",
                pendingPhotoFile.exists()
            )

            // Flush first photo before testing _livePageContent-only protection (debounce = 0, saver blocked)
            vm.flushPendingPageSaveAndAwait()

            // Case 2: Photo in _livePageContent while pageContentSaver is still in-flight (not in pendingPageSaves, not in DB)
            val liveOnlyPhotoFile = createAgedCollageFile("live_only")
            val saveGate = CompletableDeferred<Unit>()
            val saveStarted = CompletableDeferred<Unit>()
            val delegateSaver = vm.pageContentSaver
            vm.pageSaveDebounceMillis = 0L
            vm.photoImporter = { liveOnlyPhotoFile.absolutePath to 1.0f }
            vm.pageContentSaver = { id, content ->
                saveStarted.complete(Unit)
                saveGate.await()
                delegateSaver(id, content)
            }

            val importDone2 = CompletableDeferred<Unit>()
            vm.addCollagePhoto(Uri.parse("content://test/live")) { importDone2.complete(Unit) }
            waitUntil { importDone2.isCompleted && saveStarted.isCompleted }

            val dbPathsDuringInFlightSave = vm.repository.parsePageContent(
                vm.repository.getPageOnce(page.id)!!.contentJson
            ).photos.map { it.filePath }
            assertFalse(
                "Second photo must not be in DB while saver is suspended",
                liveOnlyPhotoFile.absolutePath in dbPathsDuringInFlightSave
            )
            assertTrue(
                "Live page content must protect in-flight photo path",
                liveOnlyPhotoFile.absolutePath in vm.protectedUndoMediaPaths()
            )

            vm.repository.pruneOrphanedMediaFiles()
            assertTrue(
                "Photo in _livePageContent must not be deleted during in-flight save",
                liveOnlyPhotoFile.exists()
            )

            saveGate.complete(Unit)
            vm.flushPendingPageSaveAndAwait()
        }

    @Test
    fun redoStack_protectsUndonePhotoFromOrphanCleanupAndRedoRestores() = runTest(testDispatcher) {
        val vm = InkPaperViewModel(application, autoSeed = false).apply {
            lastLocationSaver = { _, _ -> }
            journalLastPageSaver = { _, _ -> }
            pageSaveDebounceMillis = 0L
        }
        val journal = vm.repository.createJournal(
            title = "重做栈保护测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()
        val redoPhotoFile = createAgedCollageFile("redo_stack")
        vm.photoImporter = { redoPhotoFile.absolutePath to 1.0f }

        vm.openPageCanvas(journal.id, page.id)
        waitUntil { vm.loadedPageId.value == page.id }

        val importDone = CompletableDeferred<Unit>()
        vm.addCollagePhoto(Uri.parse("content://test/redo")) { importDone.complete(Unit) }
        waitUntil { importDone.isCompleted }
        vm.flushPendingPageSaveAndAwait()

        // Undo adding the photo and flush so DB, _livePageContent, pendingPageSaves, and _undoStack have no reference
        vm.undo()
        vm.flushPendingPageSaveAndAwait()

        val dbPhotosAfterUndo = vm.repository.parsePageContent(
            vm.repository.getPageOnce(page.id)!!.contentJson
        ).photos
        assertTrue("DB must have no photos after undo", dbPhotosAfterUndo.isEmpty())
        assertTrue("Live content must have no photos after undo", vm.livePageContent.value.photos.isEmpty())
        assertTrue("canRedo must be true", vm.canRedo.value)
        assertTrue(
            "Redo stack must protect undone photo path",
            redoPhotoFile.absolutePath in vm.protectedUndoMediaPaths()
        )

        vm.repository.pruneOrphanedMediaFiles()
        assertTrue(
            "Aged collage photo referenced only in _redoStack must not be deleted",
            redoPhotoFile.exists()
        )

        // Redo restores the photo
        vm.redo()
        vm.flushPendingPageSaveAndAwait()
        assertTrue(
            "Redo must restore the photo in live content",
            vm.livePageContent.value.photos.any { it.filePath == redoPhotoFile.absolutePath }
        )
        assertTrue("Photo file must still exist after redo", redoPhotoFile.exists())
    }

    @Test
    fun trueOrphanMediaFile_notReferencedAnywhere_isStillPruned() = runTest(testDispatcher) {
        val vm = InkPaperViewModel(application, autoSeed = false).apply {
            lastLocationSaver = { _, _ -> }
            journalLastPageSaver = { _, _ -> }
            pageSaveDebounceMillis = 0L
        }
        val journal = vm.repository.createJournal(
            title = "孤立媒体正常清理测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()
        val keptPhotoFile = createAgedCollageFile("kept_photo")
        val trueOrphanFile = createAgedCollageFile("true_orphan")

        vm.repository.savePageContent(
            page.id,
            PageContent(photos = listOf(samplePhoto("ph_kept", keptPhotoFile)))
        )
        vm.openPageCanvas(journal.id, page.id)
        waitUntil { vm.loadedPageId.value == page.id }

        assertFalse(
            "True orphan path must not appear in protectedUndoMediaPaths",
            trueOrphanFile.absolutePath in vm.protectedUndoMediaPaths()
        )

        val deletedCount = vm.repository.pruneOrphanedMediaFiles()
        assertTrue("At least the true orphan file should be pruned", deletedCount >= 1)
        assertFalse("True orphan aged collage file must be deleted", trueOrphanFile.exists())
        assertTrue("Referenced collage file must remain intact", keptPhotoFile.exists())
    }
}
