package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalTemplateSnapshot
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InkPaperViewModelPageCoordinationTest {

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
            lastLocationSaver = { _, _ -> }
        }
    }

    private fun sampleStroke(id: String): CanvasStroke {
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(
                StrokePoint(0.1f, 0.2f, 0.5f, 0f),
                StrokePoint(0.3f, 0.4f, 0.6f, 0f)
            )
        )
    }

    private fun pageEntity(
        viewModel: InkPaperViewModel,
        pageId: String,
        strokes: List<CanvasStroke> = emptyList()
    ): PageEntity {
        return PageEntity(
            id = pageId,
            journalId = "j_test",
            pageIndex = 0,
            title = "Page $pageId",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = viewModel.repository.serializePageContent(PageContent(strokes = strokes)),
            updatedAt = 1000L
        )
    }

    @Test
    fun rapidPageFlip_cancelsStaleLoadAndKeepsLatestPageContent() = runTest(testDispatcher) {
        val vm = createViewModel()
        val deferredA = CompletableDeferred<PageEntity?>()
        val deferredB = CompletableDeferred<PageEntity?>()
        val deferredC = CompletableDeferred<PageEntity?>()

        val savedLocations = mutableListOf<Pair<String, String>>()
        vm.lastLocationSaver = { jId, pId -> savedLocations += (jId to pId) }
        vm.pageLoader = { pageId ->
            when (pageId) {
                "pA" -> deferredA.await()
                "pB" -> deferredB.await()
                "pC" -> deferredC.await()
                else -> null
            }
        }

        // Open A and finish loading
        vm.openPageCanvas("j_test", "pA")
        runCurrent()
        deferredA.complete(pageEntity(vm, "pA", listOf(sampleStroke("sA"))))
        advanceUntilIdle()
        assertEquals("pA", vm.loadedPageId.value)
        assertEquals(listOf("sA"), vm.livePageContent.value.strokes.map { it.id })

        // Rapidly flip B -> C before B finishes loading
        vm.openPageCanvas("j_test", "pB")
        runCurrent()
        assertNull("loadedPageId should clear while B is loading", vm.loadedPageId.value)

        vm.openPageCanvas("j_test", "pC")
        runCurrent()
        deferredC.complete(pageEntity(vm, "pC", listOf(sampleStroke("sC"))))
        advanceUntilIdle()

        assertEquals("pC", vm.loadedPageId.value)
        assertEquals(listOf("sC"), vm.livePageContent.value.strokes.map { it.id })

        // Now complete stale B after C has already loaded
        deferredB.complete(pageEntity(vm, "pB", listOf(sampleStroke("sB"))))
        advanceUntilIdle()

        // Stale B must never overwrite C
        assertEquals("pC", vm.loadedPageId.value)
        assertEquals(listOf("sC"), vm.livePageContent.value.strokes.map { it.id })
        assertEquals(listOf("j_test" to "pA", "j_test" to "pC"), savedLocations)
    }

    @Test
    fun mutationsWhilePageIsLoading_areIgnoredAndDoNotSaveOldContentUnderNewPageId() = runTest(testDispatcher) {
        val vm = createViewModel()
        val deferredB = CompletableDeferred<PageEntity?>()
        val saves = mutableListOf<Pair<String, List<String>>>()

        vm.pageLoader = { pageId ->
            when (pageId) {
                "pA" -> pageEntity(vm, "pA", listOf(sampleStroke("sA")))
                "pB" -> deferredB.await()
                else -> null
            }
        }
        vm.pageContentSaver = { pageId, content ->
            saves += pageId to content.strokes.map { it.id }
        }

        // Load page A
        vm.openPageCanvas("j_test", "pA")
        advanceUntilIdle()
        assertEquals("pA", vm.loadedPageId.value)

        // Start flipping to page B (stays suspended)
        vm.openPageCanvas("j_test", "pB")
        runCurrent()
        assertNull(vm.loadedPageId.value)

        // Attempt mutations before page B finishes loading
        vm.addStroke(sampleStroke("s_premature"))
        vm.clearPageStrokes()
        assertFalse(vm.undo())
        advanceUntilIdle()

        assertTrue("No writes should be persisted while target page is not yet loaded", saves.isEmpty())

        // Finish loading page B
        deferredB.complete(pageEntity(vm, "pB", listOf(sampleStroke("sB"))))
        advanceUntilIdle()
        assertEquals("pB", vm.loadedPageId.value)
        assertEquals(listOf("sB"), vm.livePageContent.value.strokes.map { it.id })

        // Now mutations on page B should persist cleanly under pB
        vm.addStroke(sampleStroke("sB2"))
        advanceUntilIdle()
        assertEquals(listOf("pB" to listOf("sB", "sB2")), saves)
    }

    @Test
    fun backToPagesAndBackToSpace_cancelInFlightPageLoad() = runTest(testDispatcher) {
        val vm = createViewModel()
        val deferredA = CompletableDeferred<PageEntity?>()
        val deferredB = CompletableDeferred<PageEntity?>()
        val savedLocations = mutableListOf<String>()

        vm.lastLocationSaver = { _, pId -> savedLocations += pId }
        vm.pageLoader = { pageId ->
            when (pageId) {
                "pA" -> deferredA.await()
                "pB" -> deferredB.await()
                else -> null
            }
        }

        // Exit to Pages while pA is loading
        vm.openPageCanvas("j_test", "pA")
        runCurrent()
        vm.backToPages()
        deferredA.complete(pageEntity(vm, "pA", listOf(sampleStroke("sA"))))
        advanceUntilIdle()

        assertNull(vm.loadedPageId.value)
        assertTrue(vm.livePageContent.value.strokes.isEmpty())
        assertTrue(savedLocations.isEmpty())

        // Exit to Space while pB is loading
        vm.openPageCanvas("j_test", "pB")
        runCurrent()
        vm.backToSpace()
        deferredB.complete(pageEntity(vm, "pB", listOf(sampleStroke("sB"))))
        advanceUntilIdle()

        assertNull(vm.loadedPageId.value)
        assertTrue(vm.livePageContent.value.strokes.isEmpty())
        assertTrue(savedLocations.isEmpty())
    }

    @Test
    fun concurrentStrokesAndUndoRedo_persistStrictlyInFifoOrderWithoutOverlap() = runTest(testDispatcher) {
        val vm = createViewModel().apply {
            pageSaveDebounceMillis = 0L
        }
        vm.pageLoader = { pageId -> pageEntity(vm, pageId, emptyList()) }

        val inFlight = AtomicInteger(0)
        var maxConcurrent = 0
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val startedOrder = mutableListOf<List<String>>()
        val completedOrder = mutableListOf<List<String>>()

        vm.pageContentSaver = { _, content ->
            val current = inFlight.incrementAndGet()
            if (current > maxConcurrent) maxConcurrent = current
            val strokeIds = content.strokes.map { it.id }
            startedOrder += strokeIds
            val gate = CompletableDeferred<Unit>()
            gates += gate
            try {
                gate.await()
                completedOrder += strokeIds
            } finally {
                inFlight.decrementAndGet()
            }
        }

        vm.openPageCanvas("j_test", "pA")
        advanceUntilIdle()

        // Rapid concurrent edits: stroke 1, stroke 2, undo, redo
        vm.addStroke(sampleStroke("s1"))
        vm.addStroke(sampleStroke("s2"))
        assertTrue(vm.undo())
        assertTrue(vm.redo())

        // Only the very first save should start until its gate is released
        runCurrent()
        assertEquals(1, startedOrder.size)
        assertEquals(listOf("s1"), startedOrder[0])

        // Release each save gate one by one
        repeat(4) { idx ->
            gates[idx].complete(Unit)
            runCurrent()
        }
        advanceUntilIdle()

        assertEquals("Writes must be strictly serialized (max concurrency 1)", 1, maxConcurrent)
        val expectedOrder = listOf(
            listOf("s1"),
            listOf("s1", "s2"),
            listOf("s1"),
            listOf("s1", "s2")
        )
        assertEquals(expectedOrder, startedOrder)
        assertEquals(expectedOrder, completedOrder)
    }

    @Test
    fun flipAwayAndImmediatelyBack_waitsForPendingWritesBeforeReloadingPage() = runTest(testDispatcher) {
        val vm = createViewModel()
        val persistedStore = mutableMapOf(
            "pA" to pageEntity(vm, "pA", emptyList()),
            "pB" to pageEntity(vm, "pB", listOf(sampleStroke("sB")))
        )
        val saveGate = CompletableDeferred<Unit>()
        val loaderCalls = mutableListOf<String>()

        vm.pageLoader = { pageId ->
            loaderCalls += pageId
            persistedStore[pageId]
        }
        vm.pageContentSaver = { pageId, content ->
            saveGate.await()
            persistedStore[pageId] = pageEntity(vm, pageId, content.strokes)
        }

        // Open page A and draw stroke s1 (save blocks on saveGate)
        vm.openPageCanvas("j_test", "pA")
        advanceUntilIdle()
        loaderCalls.clear()

        vm.addStroke(sampleStroke("s1"))
        runCurrent()

        // Flip to B and immediately flip back to A before s1 finishes persisting
        vm.openPageCanvas("j_test", "pB")
        runCurrent()
        vm.openPageCanvas("j_test", "pA")
        runCurrent()

        // Loader for pA must NOT run yet while s1 save is still pending
        assertTrue("Expected pageLoader to wait for pending write drain, but got $loaderCalls", loaderCalls.isEmpty())

        // Release the pending save -> pageLoader should now read the freshly written s1
        saveGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("pA"), loaderCalls)
        assertEquals("pA", vm.loadedPageId.value)
        assertEquals(listOf("s1"), vm.livePageContent.value.strokes.map { it.id })
    }

    @Test
    fun transformSelectedStrokes_onPortrait1080x2400_preservesEuclideanDistanceAndSquareGeometry() = runTest(testDispatcher) {
        val vm = createViewModel()
        val canvasW = 1080f
        val canvasH = 2400f
        val aspectRatio = canvasW / canvasH // 0.45f
        val halfSidePx = 100f
        val dx = halfSidePx / canvasW
        val dy = halfSidePx / canvasH
        val squareStroke = CanvasStroke(
            id = "s_square",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.5f - dx, 0.5f - dy, 0.5f, 0f),
                StrokePoint(0.5f + dx, 0.5f - dy, 0.5f, 1f),
                StrokePoint(0.5f + dx, 0.5f + dy, 0.5f, 2f),
                StrokePoint(0.5f - dx, 0.5f + dy, 0.5f, 3f)
            )
        )
        vm.pageLoader = { pageId -> pageEntity(vm, pageId, listOf(squareStroke)) }
        vm.pageContentSaver = { _, _ -> }

        vm.openPageCanvas("j_test", "p_lasso")
        advanceUntilIdle()

        vm.transformSelectedStrokes(
            selectedIds = setOf("s_square"),
            dxNorm = 0f,
            dyNorm = 0f,
            scaleFactor = 1f,
            rotationRad = (PI / 2.0).toFloat(),
            pivotX = 0.5f,
            pivotY = 0.5f,
            aspectRatio = aspectRatio
        )

        val pts = vm.livePageContent.value.strokes.first().points
        val pxCoords = pts.map { (it.x * canvasW) to (it.y * canvasH) }
        for (i in 0 until 4) {
            val (x1, y1) = pxCoords[i]
            val (x2, y2) = pxCoords[(i + 1) % 4]
            val edgeLen = hypot(x2 - x1, y2 - y1)
            assertEquals("Edge $i must remain 200px after 90deg rotation", 200f, edgeLen, 0.1f)
        }
        val diag1 = hypot(pxCoords[2].first - pxCoords[0].first, pxCoords[2].second - pxCoords[0].second)
        val diag2 = hypot(pxCoords[3].first - pxCoords[1].first, pxCoords[3].second - pxCoords[1].second)
        val expectedDiag = (200.0 * sqrt(2.0)).toFloat()
        assertEquals(expectedDiag, diag1, 0.1f)
        assertEquals(expectedDiag, diag2, 0.1f)
    }

    @Test
    fun transformSelectedStrokes_scalesBaseSizeProportionallyAndClampsWithinSafeRange() = runTest(testDispatcher) {
        val vm = createViewModel()
        val stroke = sampleStroke("s_scale").copy(baseSize = 10f)
        vm.pageLoader = { pageId -> pageEntity(vm, pageId, listOf(stroke)) }
        vm.pageContentSaver = { _, _ -> }

        vm.openPageCanvas("j_test", "p_scale")
        advanceUntilIdle()

        vm.transformSelectedStrokes(setOf("s_scale"), 0f, 0f, 2.5f, 0f, 0.5f, 0.5f, 0.45f)
        assertEquals(25f, vm.livePageContent.value.strokes.first().baseSize, 0.001f)

        // Upper clamp to 120f
        vm.transformSelectedStrokes(setOf("s_scale"), 0f, 0f, 10f, 0f, 0.5f, 0.5f, 0.45f)
        assertEquals(120f, vm.livePageContent.value.strokes.first().baseSize, 0.001f)

        // Lower clamp to 0.5f
        vm.transformSelectedStrokes(setOf("s_scale"), 0f, 0f, 0.001f, 0f, 0.5f, 0.5f, 0.45f)
        assertEquals(0.5f, vm.livePageContent.value.strokes.first().baseSize, 0.001f)
    }

    @Test
    fun transformSelectedStrokes_invalidAspectRatio_fallsBackSafelyWithoutNaN() = runTest(testDispatcher) {
        val vm = createViewModel()
        val stroke = sampleStroke("s_guard")
        vm.pageLoader = { pageId -> pageEntity(vm, pageId, listOf(stroke)) }
        vm.pageContentSaver = { _, _ -> }

        vm.openPageCanvas("j_test", "p_guard")
        advanceUntilIdle()

        for (badAspect in listOf(0f, -1.5f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            vm.transformSelectedStrokes(setOf("s_guard"), 0.01f, 0.01f, 1.1f, 0.5f, 0.5f, 0.5f, badAspect)
            val updated = vm.livePageContent.value.strokes.first()
            assertTrue("baseSize must be finite for aspect=$badAspect", updated.baseSize.isFinite())
            updated.points.forEach { p ->
                assertTrue("x must be finite for aspect=$badAspect", p.x.isFinite())
                assertTrue("y must be finite for aspect=$badAspect", p.y.isFinite())
            }
        }
    }

    @Test
    fun updateCollagePhoto_singleCommitAddsOneUndoStepAndOneSave_andNoOpShortCircuits() = runTest(testDispatcher) {
        val vm = createViewModel()
        val initialPhoto = CollagePhotoItem(
            id = "ph_1",
            filePath = "/tmp/ph_1.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.44f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val initialPage = PageEntity(
            id = "p_photo",
            journalId = "j_test",
            pageIndex = 0,
            title = "Photo Page",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(PageContent(photos = listOf(initialPhoto))),
            updatedAt = 1000L
        )
        var saveCount = 0
        vm.pageLoader = { initialPage }
        vm.pageContentSaver = { _, _ -> saveCount++ }

        vm.openPageCanvas("j_test", "p_photo")
        advanceUntilIdle()

        // Draw 5 strokes first so we can verify photo edit does not evict prior drawing history
        repeat(5) { idx ->
            vm.addStroke(sampleStroke("s_$idx"))
        }
        advanceUntilIdle()
        saveCount = 0

        // No-op update with identical item must not save or push to undo stack
        vm.updateCollagePhoto(initialPhoto.copy())
        advanceUntilIdle()
        assertEquals("Identical photo update must not trigger persistence", 0, saveCount)

        // Missing photo id must not save or push to undo stack
        vm.updateCollagePhoto(initialPhoto.copy(id = "ph_missing", centerX = 0.7f))
        advanceUntilIdle()
        assertEquals("Missing photo update must not trigger persistence", 0, saveCount)

        // Single real update -> exactly 1 save and 1 undo step
        val movedPhoto = initialPhoto.copy(centerX = 0.72f, centerY = 0.64f, widthNorm = 0.60f, rotationDeg = 25f)
        vm.updateCollagePhoto(movedPhoto)
        advanceUntilIdle()
        assertEquals("Single photo commit must trigger exactly 1 save", 1, saveCount)
        assertEquals(movedPhoto, vm.livePageContent.value.photos.first())

        // Single undo reverts the photo completely and leaves all 5 prior drawing strokes intact
        assertTrue(vm.undo())
        assertEquals(initialPhoto, vm.livePageContent.value.photos.first())
        assertEquals(5, vm.livePageContent.value.strokes.size)

        // All 5 prior drawing strokes remain individually undoable
        repeat(5) {
            assertTrue(vm.undo())
        }
        assertTrue(vm.livePageContent.value.strokes.isEmpty())
    }

    @Test
    fun openPageCanvas_clearsPreviousPageContentImmediatelyAndTracksIsPageLoading() = runTest(testDispatcher) {
        val vm = createViewModel()
        val deferredB = CompletableDeferred<PageEntity?>()
        val pageAContent = PageContent(
            strokes = listOf(sampleStroke("sA")),
            notes = listOf(CanvasTextNote(id = "nA", text = "旧页便签", x = 0.2f, y = 0.2f)),
            pageBackgroundArgb = 0xFFC9262FL
        )
        val pageBContent = PageContent(
            strokes = listOf(sampleStroke("sB")),
            pageBackgroundArgb = 0xFF28A994L
        )
        val pageA = PageEntity(
            id = "pA",
            journalId = "j_test",
            pageIndex = 0,
            title = "Page A",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(pageAContent),
            updatedAt = 1000L
        )
        val pageB = PageEntity(
            id = "pB",
            journalId = "j_test",
            pageIndex = 1,
            title = "Page B",
            paperTemplate = PaperTemplate.DOT_GRID.name,
            contentJson = vm.repository.serializePageContent(pageBContent),
            updatedAt = 1001L
        )

        vm.pageLoader = { pageId ->
            when (pageId) {
                "pA" -> pageA
                "pB" -> deferredB.await()
                else -> null
            }
        }

        vm.openPageCanvas("j_test", "pA")
        advanceUntilIdle()
        assertFalse(vm.isPageLoading.value)
        assertEquals(listOf("sA"), vm.livePageContent.value.strokes.map { it.id })
        assertEquals(0xFFC9262FL, vm.livePageContent.value.pageBackgroundArgb)

        // Switch to page B while load is suspended: stale content from page A must clear immediately
        vm.openPageCanvas("j_test", "pB")
        assertTrue("isPageLoading must become true immediately when switching pages", vm.isPageLoading.value)
        assertEquals(
            "Previous page content must be cleared immediately to avoid flashing old strokes/notes/tint",
            PageContent(),
            vm.livePageContent.value
        )
        runCurrent()
        assertTrue(vm.isPageLoading.value)
        assertNull(vm.loadedPageId.value)

        // Complete page B load
        deferredB.complete(pageB)
        advanceUntilIdle()
        assertFalse(vm.isPageLoading.value)
        assertEquals("pB", vm.loadedPageId.value)
        assertEquals(listOf("sB"), vm.livePageContent.value.strokes.map { it.id })
        assertEquals(0xFF28A994L, vm.livePageContent.value.pageBackgroundArgb)
    }

    @Test
    fun addCollagePhoto_locksTargetPageIdWhenUserSwitchesPageMidImport() = runTest(testDispatcher) {
        val vm = createViewModel().apply {
            pageSaveDebounceMillis = 0L
        }
        val persisted = mutableMapOf(
            "pA" to pageEntity(vm, "pA", listOf(sampleStroke("sA"))),
            "pB" to pageEntity(vm, "pB", listOf(sampleStroke("sB")))
        )
        val savedByPage = mutableListOf<Pair<String, PageContent>>()
        val importGate = CompletableDeferred<Pair<String, Float>?>()

        vm.pageLoader = { pageId -> persisted[pageId] }
        vm.pageContentSaver = { pageId, content ->
            savedByPage += pageId to content
            persisted[pageId] = PageEntity(
                id = pageId,
                journalId = "j_test",
                pageIndex = 0,
                title = "Page $pageId",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                contentJson = vm.repository.serializePageContent(content),
                updatedAt = 2000L
            )
        }
        vm.photoImporter = { importGate.await() }

        // Open page A and trigger photo import
        vm.openPageCanvas("j_test", "pA")
        advanceUntilIdle()
        vm.addCollagePhoto(Uri.parse("content://test/photo_for_a.jpg"))
        runCurrent()

        // User switches to page B before photo import finishes
        vm.openPageCanvas("j_test", "pB")
        advanceUntilIdle()
        assertEquals("pB", vm.loadedPageId.value)
        assertTrue(vm.livePageContent.value.photos.isEmpty())

        // Photo import finishes now -> must persist strictly to pA and never pollute pB
        importGate.complete("/tmp/imported_for_a.jpg" to 1.5f)
        advanceUntilIdle()

        assertTrue("Active page B must not receive page A's imported photo", vm.livePageContent.value.photos.isEmpty())
        assertEquals(1, savedByPage.size)
        assertEquals("pA", savedByPage.first().first)
        assertEquals(listOf("/tmp/imported_for_a.jpg"), savedByPage.first().second.photos.map { it.filePath })
        assertEquals(listOf("sA"), savedByPage.first().second.strokes.map { it.id })
    }

    @Test
    fun clearPageStrokes_clearsStrokesPhotosNotesWhilePreservingPageBackgroundArgb() = runTest(testDispatcher) {
        val vm = createViewModel().apply {
            pageSaveDebounceMillis = 0L
        }
        val customTint = 0xFFC9262FL
        val initialContent = PageContent(
            strokes = listOf(sampleStroke("s1")),
            photos = listOf(CollagePhotoItem("ph1", "/tmp/p.png", 0.5f, 0.5f)),
            notes = listOf(CanvasTextNote("nt1", "便签", 0.2f, 0.3f)),
            pageBackgroundArgb = customTint
        )
        val initialPage = PageEntity(
            id = "p_clear",
            journalId = "j_test",
            pageIndex = 0,
            title = "Clear Page",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(initialContent),
            updatedAt = 1000L
        )
        val savedContents = mutableListOf<PageContent>()
        vm.pageLoader = { initialPage }
        vm.pageContentSaver = { _, content -> savedContents += content }

        vm.openPageCanvas("j_test", "p_clear")
        advanceUntilIdle()

        vm.clearPageStrokes()
        advanceUntilIdle()

        val cleared = vm.livePageContent.value
        assertTrue(cleared.strokes.isEmpty())
        assertTrue(cleared.photos.isEmpty())
        assertTrue(cleared.notes.isEmpty())
        assertEquals("Custom pageBackgroundArgb must be preserved when clearing canvas", customTint, cleared.pageBackgroundArgb)
        assertEquals(customTint, savedContents.last().pageBackgroundArgb)

        // Undo restores all cleared items and keeps the custom tint
        assertTrue(vm.undo())
        assertEquals(initialContent, vm.livePageContent.value)
    }

    @Test
    fun applyPaperTemplateAndTogglePageGrain_areUndoableAndRedoableInOrder() = runTest(testDispatcher) {
        val vm = createViewModel().apply {
            pageSaveDebounceMillis = 0L
        }
        val initialPage = PageEntity(
            id = "p_style_undo",
            journalId = "j_test",
            pageIndex = 0,
            title = "Style Undo Page",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true,
            contentJson = vm.repository.serializePageContent(PageContent()),
            updatedAt = 1000L
        )
        val templateSaves = mutableListOf<Pair<String, PaperTemplate>>()
        val grainSaves = mutableListOf<Pair<String, Boolean>>()
        val contentSaves = mutableListOf<List<String>>()

        vm.pageLoader = { initialPage }
        vm.pageTemplateSaver = { pageId, template, _ -> templateSaves += pageId to template }
        vm.pageGrainSaver = { pageId, enabled -> grainSaves += pageId to enabled }
        vm.pageContentSaver = { _, content -> contentSaves += content.strokes.map { it.id } }

        vm.openPageCanvas("j_test", "p_style_undo")
        advanceUntilIdle()
        assertFalse(vm.canUndo.value)

        // 1. Change template PURE_WHITE -> DOT_GRID
        vm.applyPaperTemplate("p_style_undo", PaperTemplate.DOT_GRID, applyToWholeJournal = false)
        // 2. Toggle grain true -> false
        vm.togglePageGrain("p_style_undo", enabled = false)
        // 3. Draw a stroke
        vm.addStroke(sampleStroke("s_after_style"))
        advanceUntilIdle()

        assertTrue(vm.canUndo.value)
        assertEquals(listOf("p_style_undo" to PaperTemplate.DOT_GRID), templateSaves)
        assertEquals(listOf("p_style_undo" to false), grainSaves)
        assertEquals(listOf("s_after_style"), vm.livePageContent.value.strokes.map { it.id })

        // Undo step 3 (stroke)
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertTrue(vm.livePageContent.value.strokes.isEmpty())
        assertEquals(1, grainSaves.size)
        assertEquals(1, templateSaves.size)

        // Undo step 2 (grain -> true)
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(listOf("p_style_undo" to false, "p_style_undo" to true), grainSaves)
        assertEquals(1, templateSaves.size)

        // Undo step 1 (template -> PURE_WHITE)
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(
            listOf("p_style_undo" to PaperTemplate.DOT_GRID, "p_style_undo" to PaperTemplate.PURE_WHITE),
            templateSaves
        )
        assertFalse(vm.canUndo.value)
        assertTrue(vm.canRedo.value)

        // Redo step 1 (template -> DOT_GRID)
        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(PaperTemplate.DOT_GRID, templateSaves.last().second)

        // Redo step 2 (grain -> false)
        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(false, grainSaves.last().second)

        // Redo step 3 (stroke restored)
        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(listOf("s_after_style"), vm.livePageContent.value.strokes.map { it.id })
        assertFalse(vm.canRedo.value)
    }

    @Test
    fun applyPaperTemplate_wholeJournal_undoRedoAndReUndoRestoresHeterogeneousPagesAndDefaultTemplate() =
        runTest(testDispatcher) {
            val vm = createViewModel().apply {
                pageSaveDebounceMillis = 0L
            }
            var defaultTemplate = PaperTemplate.CREAM_JOURNAL
            val pageTemplates = linkedMapOf(
                "p1" to PaperTemplate.DOT_GRID,
                "p2" to PaperTemplate.RULED_LINES,
                "p3" to PaperTemplate.PURE_WHITE
            )

            vm.pageLoader = { pageId ->
                pageTemplates[pageId]?.let { tmpl ->
                    PageEntity(
                        id = pageId,
                        journalId = "j_hetero",
                        pageIndex = 0,
                        title = "Page $pageId",
                        paperTemplate = tmpl.name,
                        paperGrainEnabled = true,
                        contentJson = vm.repository.serializePageContent(PageContent()),
                        updatedAt = 1000L
                    )
                }
            }
            vm.journalTemplateSnapshotReader = { journalId ->
                if (journalId == "j_hetero") {
                    JournalTemplateSnapshot(
                        journalId = journalId,
                        defaultTemplate = defaultTemplate,
                        pageTemplates = pageTemplates.toMap()
                    )
                } else {
                    null
                }
            }
            vm.journalTemplateSnapshotRestorer = { snapshot ->
                assertEquals("j_hetero", snapshot.journalId)
                defaultTemplate = snapshot.defaultTemplate
                snapshot.pageTemplates.forEach { (id, tmpl) ->
                    if (id in pageTemplates) {
                        pageTemplates[id] = tmpl
                    }
                }
            }
            vm.pageTemplateSaver = { pageId, template, applyToJournalId ->
                if (applyToJournalId != null) {
                    assertEquals("j_hetero", applyToJournalId)
                    defaultTemplate = template
                    pageTemplates.keys.toList().forEach { id -> pageTemplates[id] = template }
                } else if (pageId in pageTemplates) {
                    pageTemplates[pageId] = template
                }
            }

            vm.openPageCanvas("j_hetero", "p1")
            advanceUntilIdle()
            assertFalse(vm.canUndo.value)

            // 1. Apply DOT_GRID (same as current page p1, but differs from p2/p3/defaultTemplate) to whole journal
            vm.applyPaperTemplate("p1", PaperTemplate.DOT_GRID, applyToWholeJournal = true)
            advanceUntilIdle()
            assertTrue("Whole-journal apply must push undo even when active page already has target template", vm.canUndo.value)
            assertEquals(PaperTemplate.DOT_GRID, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.DOT_GRID, "p2" to PaperTemplate.DOT_GRID, "p3" to PaperTemplate.DOT_GRID),
                pageTemplates
            )

            // Undo -> restores heterogeneous templates and original defaultTemplate
            assertTrue(vm.undo())
            advanceUntilIdle()
            assertEquals(PaperTemplate.CREAM_JOURNAL, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.DOT_GRID, "p2" to PaperTemplate.RULED_LINES, "p3" to PaperTemplate.PURE_WHITE),
                pageTemplates
            )
            assertFalse(vm.canUndo.value)
            assertTrue(vm.canRedo.value)

            // Redo -> reapplies DOT_GRID to whole journal
            assertTrue(vm.redo())
            advanceUntilIdle()
            assertEquals(PaperTemplate.DOT_GRID, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.DOT_GRID, "p2" to PaperTemplate.DOT_GRID, "p3" to PaperTemplate.DOT_GRID),
                pageTemplates
            )

            // Re-undo -> restores heterogeneous templates again
            assertTrue(vm.undo())
            advanceUntilIdle()
            assertEquals(PaperTemplate.CREAM_JOURNAL, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.DOT_GRID, "p2" to PaperTemplate.RULED_LINES, "p3" to PaperTemplate.PURE_WHITE),
                pageTemplates
            )

            // 2. Apply SQUARE_GRID (different from p1 as well) to whole journal, then simulate add/delete page before undo
            vm.applyPaperTemplate("p1", PaperTemplate.SQUARE_GRID, applyToWholeJournal = true)
            advanceUntilIdle()
            assertEquals(PaperTemplate.SQUARE_GRID, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.SQUARE_GRID, "p2" to PaperTemplate.SQUARE_GRID, "p3" to PaperTemplate.SQUARE_GRID),
                pageTemplates
            )

            // Delete p3 and add p4 before undoing
            pageTemplates.remove("p3")
            pageTemplates["p4"] = PaperTemplate.SQUARE_GRID

            assertTrue(vm.undo())
            advanceUntilIdle()
            assertEquals(PaperTemplate.CREAM_JOURNAL, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.DOT_GRID, "p2" to PaperTemplate.RULED_LINES, "p4" to PaperTemplate.SQUARE_GRID),
                pageTemplates
            )

            // Redo reapplies SQUARE_GRID across all currently existing pages in the journal
            assertTrue(vm.redo())
            advanceUntilIdle()
            assertEquals(PaperTemplate.SQUARE_GRID, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.SQUARE_GRID, "p2" to PaperTemplate.SQUARE_GRID, "p4" to PaperTemplate.SQUARE_GRID),
                pageTemplates
            )

            // 3. Single-page apply only affects active page p1 and leaves other pages + defaultTemplate untouched
            vm.applyPaperTemplate("p1", PaperTemplate.PLANNER, applyToWholeJournal = false)
            advanceUntilIdle()
            assertEquals(PaperTemplate.SQUARE_GRID, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.PLANNER, "p2" to PaperTemplate.SQUARE_GRID, "p4" to PaperTemplate.SQUARE_GRID),
                pageTemplates
            )
            assertTrue(vm.undo())
            advanceUntilIdle()
            assertEquals(PaperTemplate.SQUARE_GRID, defaultTemplate)
            assertEquals(
                mapOf("p1" to PaperTemplate.SQUARE_GRID, "p2" to PaperTemplate.SQUARE_GRID, "p4" to PaperTemplate.SQUARE_GRID),
                pageTemplates
            )
        }

    @Test
    fun reorderPages_atomicallyPersistsFinalOrderWithoutStaleReadRace() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "Atomic Reorder Test",
            coverType = "BUILTIN",
            coverValue = "terracotta_linen",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        while (vm.repository.getPagesOnce(journal.id).size < 5) {
            vm.repository.createPage(journal.id, PaperTemplate.PURE_WHITE)
        }
        val initial = vm.repository.getPagesOnce(journal.id)
        assertEquals(5, initial.size)

        val expectedOrder = listOf(initial[1].id, initial[3].id, initial[0].id, initial[2].id, initial[4].id)
        vm.reorderPages(journal.id, expectedOrder)
        runCurrent()

        var persisted = vm.repository.getPagesOnce(journal.id)
        val deadlineMs = System.currentTimeMillis() + 3_000L
        while (persisted.map { it.id } != expectedOrder && System.currentTimeMillis() < deadlineMs) {
            Thread.sleep(20L)
            persisted = vm.repository.getPagesOnce(journal.id)
        }
        assertEquals(expectedOrder, persisted.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), persisted.map { it.pageIndex })
    }
}
