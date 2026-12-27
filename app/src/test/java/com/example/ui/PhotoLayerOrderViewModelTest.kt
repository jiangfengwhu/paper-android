package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.ui.canvas.createCameraCaptureUri
import com.example.ui.canvas.createCameraTempPhotoFile
import com.example.ui.canvas.deleteCameraTempFileQuietly
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhotoLayerOrderViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            pageSaveDebounceMillis = 0L
            lastLocationSaver = { _, _ -> }
        }
    }

    private fun makePhoto(id: String): CollagePhotoItem = CollagePhotoItem(
        id = id,
        filePath = "/tmp/$id.jpg",
        centerX = 0.5f,
        centerY = 0.5f,
        widthNorm = 0.44f,
        aspectRatio = 1.0f,
        rotationDeg = 0f,
        cropShape = "RECT"
    )

    private fun pageEntity(
        vm: InkPaperViewModel,
        pageId: String,
        photos: List<CollagePhotoItem>
    ): PageEntity = PageEntity(
        id = pageId,
        journalId = "j_layer",
        pageIndex = 0,
        title = "Layer Page",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        contentJson = vm.repository.serializePageContent(PageContent(photos = photos)),
        updatedAt = 1000L
    )

    @Test
    fun bringPhotoToFront_movesPhotoToEnd_andSupportsUndoRedoAndPersistence() = runTest(testDispatcher) {
        val vm = createViewModel()
        val savedContents = mutableListOf<PageContent>()
        val photos = listOf(makePhoto("p1"), makePhoto("p2"), makePhoto("p3"))
        vm.pageLoader = { pageEntity(vm, "p_layer", photos) }
        vm.pageContentSaver = { _, content -> savedContents += content }

        vm.openPageCanvas("j_layer", "p_layer")
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2", "p3"), vm.livePageContent.value.photos.map { it.id })

        vm.bringPhotoToFront("p1")
        advanceUntilIdle()
        assertEquals(listOf("p2", "p3", "p1"), vm.livePageContent.value.photos.map { it.id })
        assertTrue(vm.canUndo.value)
        assertFalse(vm.canRedo.value)
        assertEquals(listOf("p2", "p3", "p1"), savedContents.last().photos.map { it.id })

        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2", "p3"), vm.livePageContent.value.photos.map { it.id })
        assertFalse(vm.canUndo.value)
        assertTrue(vm.canRedo.value)
        assertEquals(listOf("p1", "p2", "p3"), savedContents.last().photos.map { it.id })

        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(listOf("p2", "p3", "p1"), vm.livePageContent.value.photos.map { it.id })
        assertEquals(listOf("p2", "p3", "p1"), savedContents.last().photos.map { it.id })
    }

    @Test
    fun sendPhotoToBack_movesPhotoToStart_andSupportsUndoRedoAndPersistence() = runTest(testDispatcher) {
        val vm = createViewModel()
        val savedContents = mutableListOf<PageContent>()
        val photos = listOf(makePhoto("p1"), makePhoto("p2"), makePhoto("p3"))
        vm.pageLoader = { pageEntity(vm, "p_layer", photos) }
        vm.pageContentSaver = { _, content -> savedContents += content }

        vm.openPageCanvas("j_layer", "p_layer")
        advanceUntilIdle()

        vm.sendPhotoToBack("p3")
        advanceUntilIdle()
        assertEquals(listOf("p3", "p1", "p2"), vm.livePageContent.value.photos.map { it.id })
        assertTrue(vm.canUndo.value)
        assertEquals(listOf("p3", "p1", "p2"), savedContents.last().photos.map { it.id })

        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2", "p3"), vm.livePageContent.value.photos.map { it.id })

        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(listOf("p3", "p1", "p2"), vm.livePageContent.value.photos.map { it.id })
    }

    @Test
    fun layerOrderEdgeCases_singlePhotoAlreadyAtEdgeOrInvalidId_areNoOps() = runTest(testDispatcher) {
        val vm = createViewModel()
        var saveCalls = 0
        vm.pageContentSaver = { _, _ -> saveCalls++ }

        // Single photo page
        vm.pageLoader = { pageEntity(vm, "p_single", listOf(makePhoto("only"))) }
        vm.openPageCanvas("j_layer", "p_single")
        advanceUntilIdle()

        vm.bringPhotoToFront("only")
        vm.sendPhotoToBack("only")
        vm.bringPhotoToFront("missing")
        vm.sendPhotoToBack("missing")
        advanceUntilIdle()
        assertEquals(listOf("only"), vm.livePageContent.value.photos.map { it.id })
        assertFalse(vm.canUndo.value)
        assertEquals(0, saveCalls)

        // Multi-photo page: already at top / already at bottom / invalid ID
        vm.pageLoader = { pageEntity(vm, "p_multi", listOf(makePhoto("bottom"), makePhoto("top"))) }
        vm.openPageCanvas("j_layer", "p_multi")
        advanceUntilIdle()

        vm.bringPhotoToFront("top")
        vm.sendPhotoToBack("bottom")
        vm.bringPhotoToFront("nonexistent")
        vm.sendPhotoToBack("nonexistent")
        advanceUntilIdle()
        assertEquals(listOf("bottom", "top"), vm.livePageContent.value.photos.map { it.id })
        assertFalse(vm.canUndo.value)
        assertEquals(0, saveCalls)
    }

    @Test
    fun layerOrderDuringPageLoading_isIgnoredByRaceGuard() = runTest(testDispatcher) {
        val vm = createViewModel()
        val deferredPage = CompletableDeferred<PageEntity?>()
        var saveCalls = 0
        vm.pageLoader = { deferredPage.await() }
        vm.pageContentSaver = { _, _ -> saveCalls++ }

        vm.openPageCanvas("j_layer", "p_loading")
        runCurrent()
        assertTrue(vm.isPageLoading.value)

        vm.bringPhotoToFront("p1")
        vm.sendPhotoToBack("p2")
        runCurrent()
        assertEquals(0, saveCalls)
        assertFalse(vm.canUndo.value)

        deferredPage.complete(pageEntity(vm, "p_loading", listOf(makePhoto("p1"), makePhoto("p2"))))
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2"), vm.livePageContent.value.photos.map { it.id })
        assertEquals(0, saveCalls)
    }

    @Test
    fun addCollagePhoto_invokesCleanupCallbackOnSuccessFailureAndNoActivePage() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.pageLoader = { pageEntity(vm, "p_cam", emptyList()) }
        vm.pageContentSaver = { _, _ -> }

        // 1. No active page -> cleanup still runs immediately
        var noPageCleaned = false
        vm.addCollagePhoto(Uri.parse("content://camera/temp1.jpg")) { noPageCleaned = true }
        assertTrue(noPageCleaned)

        // Open page
        vm.openPageCanvas("j_layer", "p_cam")
        advanceUntilIdle()

        // 2. Import success -> photo added and cleanup runs after import
        var successCleaned = false
        vm.photoImporter = { "/tmp/imported.jpg" to 1.5f }
        vm.addCollagePhoto(Uri.parse("content://camera/temp2.jpg")) { successCleaned = true }
        advanceUntilIdle()
        assertTrue(successCleaned)
        assertEquals(1, vm.livePageContent.value.photos.size)

        // 3. Import failure -> cleanup still runs
        var failureCleaned = false
        vm.photoImporter = { null }
        vm.addCollagePhoto(Uri.parse("content://camera/temp3.jpg")) { failureCleaned = true }
        advanceUntilIdle()
        assertTrue(failureCleaned)
        assertEquals(1, vm.livePageContent.value.photos.size)
    }

    @Test
    fun cameraTempFileHelpers_createValidFileProviderUriAndDeleteQuietly() {
        val tempFile = createCameraTempPhotoFile(application)
        tempFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertTrue(tempFile.exists())
        assertTrue(tempFile.parentFile?.name == "camera")

        val uri = createCameraCaptureUri(application, tempFile)
        assertEquals("${application.packageName}.fileprovider", uri.authority)
        assertTrue(uri.toString().contains("camera"))

        deleteCameraTempFileQuietly(tempFile)
        assertFalse(tempFile.exists())
        // Deleting again or null must not throw
        deleteCameraTempFileQuietly(tempFile)
        deleteCameraTempFileQuietly(null)
    }
}
