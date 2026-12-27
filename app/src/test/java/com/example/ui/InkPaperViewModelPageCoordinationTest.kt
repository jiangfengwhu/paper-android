package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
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
        return InkPaperViewModel(application, autoSeed = false).apply {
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
        val vm = createViewModel()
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
}
