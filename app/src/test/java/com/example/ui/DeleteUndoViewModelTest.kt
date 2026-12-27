package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeleteUndoViewModelTest {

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
                StrokePoint(0.4f, 0.5f, 0.6f, 0f)
            )
        )
    }

    private fun sampleNote(id: String, text: String): CanvasTextNote {
        return CanvasTextNote(
            id = id,
            text = text,
            x = 0.2f,
            y = 0.3f,
            colorArgb = 0xFF222222L
        )
    }

    private fun awaitNextSnackbar(vm: InkPaperViewModel, action: () -> Unit): SnackbarEvent {
        return runBlocking {
            val received = mutableListOf<SnackbarEvent>()
            val collector = launch(Dispatchers.Unconfined) {
                received += vm.snackbarEvent.first()
            }
            action()
            withTimeout(5_000) {
                while (received.isEmpty()) {
                    testDispatcher.scheduler.runCurrent()
                    Thread.sleep(10)
                }
            }
            collector.cancel()
            received.first()
        }
    }

    @Test
    fun deletePage_emitsUndoSnackbar_andUndoRestoresExactPageAtOriginalIndex() = runBlocking {
        val vm = createViewModel()
        val journal = vm.repository.createJournal("测试手账", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val p1 = vm.repository.createPage(journal.id)
        val p2 = vm.repository.createPage(journal.id)
        vm.repository.savePageContent(
            p1.id,
            PageContent(strokes = listOf(sampleStroke("s_keep")), notes = listOf(sampleNote("n1", "重要内容")))
        )

        val pagesBefore = vm.repository.getPagesOnce(journal.id)
        assertEquals(3, pagesBefore.size)
        val targetMiddle = pagesBefore[1]
        assertEquals(p1.id, targetMiddle.id)

        val deleteEvent = awaitNextSnackbar(vm) {
            vm.deletePage(targetMiddle)
        }

        assertEquals("已删除画页", deleteEvent.message)
        assertEquals("撤销", deleteEvent.actionLabel)
        assertNotNull(deleteEvent.onAction)

        val afterDelete = vm.repository.getPagesOnce(journal.id)
        assertEquals(listOf(pagesBefore[0].id, p2.id), afterDelete.map { it.id })
        assertEquals(listOf(0, 1), afterDelete.map { it.pageIndex })

        val restoreEvent = awaitNextSnackbar(vm) {
            deleteEvent.onAction!!.invoke()
        }
        assertEquals("已恢复画页", restoreEvent.message)

        val afterRestore = vm.repository.getPagesOnce(journal.id)
        assertEquals(pagesBefore.map { it.id }, afterRestore.map { it.id })
        assertEquals(listOf(0, 1, 2), afterRestore.map { it.pageIndex })
        val restoredContent = vm.repository.parsePageContent(afterRestore[1].contentJson)
        assertEquals(listOf("s_keep"), restoredContent.strokes.map { it.id })
        assertEquals(listOf("重要内容"), restoredContent.notes.map { it.text })
    }

    @Test
    fun deletePages_batchEmitsUndoSnackbar_andUndoRestoresAllPagesInOriginalOrder() = runBlocking {
        val vm = createViewModel()
        val journal = vm.repository.createJournal("批量测试手账", "BUILTIN", "cloth_navy", PaperTemplate.DOT_GRID)
        vm.repository.createPage(journal.id)
        vm.repository.createPage(journal.id)
        vm.repository.createPage(journal.id)

        val pagesBefore = vm.repository.getPagesOnce(journal.id)
        assertEquals(4, pagesBefore.size)
        vm.repository.savePageContent(pagesBefore[1].id, PageContent(notes = listOf(sampleNote("n1", "第2页"))))
        vm.repository.savePageContent(pagesBefore[3].id, PageContent(notes = listOf(sampleNote("n3", "第4页"))))

        val deleteEvent = awaitNextSnackbar(vm) {
            vm.deletePages(listOf(pagesBefore[3], pagesBefore[1]))
        }

        assertEquals("已删除 2 张画页", deleteEvent.message)
        assertEquals("撤销", deleteEvent.actionLabel)
        assertNotNull(deleteEvent.onAction)

        val afterDelete = vm.repository.getPagesOnce(journal.id)
        assertEquals(listOf(pagesBefore[0].id, pagesBefore[2].id), afterDelete.map { it.id })
        assertEquals(listOf(0, 1), afterDelete.map { it.pageIndex })

        val restoreEvent = awaitNextSnackbar(vm) {
            deleteEvent.onAction!!.invoke()
        }
        assertEquals("已恢复 2 张画页", restoreEvent.message)

        val afterRestore = vm.repository.getPagesOnce(journal.id)
        assertEquals(pagesBefore.map { it.id }, afterRestore.map { it.id })
        assertEquals(listOf(0, 1, 2, 3), afterRestore.map { it.pageIndex })
        assertEquals("第2页", vm.repository.parsePageContent(afterRestore[1].contentJson).notes.first().text)
        assertEquals("第4页", vm.repository.parsePageContent(afterRestore[3].contentJson).notes.first().text)
    }

    @Test
    fun deleteLastRemainingPage_createsBlankReplacement_andUndoReplacesBlankWithOriginalPage() = runBlocking {
        val vm = createViewModel()
        val journal = vm.repository.createJournal("单页手账", "BUILTIN", "cloth_sage", PaperTemplate.PURE_WHITE)
        val initialPages = vm.repository.getPagesOnce(journal.id)
        assertEquals(1, initialPages.size)
        val onlyPage = initialPages.first()
        vm.repository.savePageContent(
            onlyPage.id,
            PageContent(strokes = listOf(sampleStroke("s_only")), notes = listOf(sampleNote("n_only", "唯一画页")))
        )

        val deleteEvent = awaitNextSnackbar(vm) {
            vm.deletePage(onlyPage)
        }

        assertEquals("已删除画页", deleteEvent.message)
        assertEquals("撤销", deleteEvent.actionLabel)

        val afterDelete = vm.repository.getPagesOnce(journal.id)
        assertEquals(1, afterDelete.size)
        assertNotEquals("Auto-created blank replacement page should have a new ID", onlyPage.id, afterDelete.first().id)

        awaitNextSnackbar(vm) {
            deleteEvent.onAction!!.invoke()
        }

        val afterRestore = vm.repository.getPagesOnce(journal.id)
        assertEquals(1, afterRestore.size)
        assertEquals(onlyPage.id, afterRestore.first().id)
        assertEquals(0, afterRestore.first().pageIndex)
        val restoredContent = vm.repository.parsePageContent(afterRestore.first().contentJson)
        assertEquals(listOf("s_only"), restoredContent.strokes.map { it.id })
        assertEquals(listOf("唯一画页"), restoredContent.notes.map { it.text })
    }

    @Test
    fun deleteAllPagesInBatch_createsBlankReplacement_andUndoRestoresAllOriginalPagesWithoutBlank() = runBlocking {
        val vm = createViewModel()
        val journal = vm.repository.createJournal("全删测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        vm.repository.createPage(journal.id)
        val pagesBefore = vm.repository.getPagesOnce(journal.id)
        assertEquals(2, pagesBefore.size)

        val deleteEvent = awaitNextSnackbar(vm) {
            vm.deletePages(pagesBefore)
        }
        assertEquals("已删除 2 张画页", deleteEvent.message)

        val afterDelete = vm.repository.getPagesOnce(journal.id)
        assertEquals(1, afterDelete.size)
        assertTrue(afterDelete.first().id !in pagesBefore.map { it.id })

        awaitNextSnackbar(vm) {
            deleteEvent.onAction!!.invoke()
        }

        val afterRestore = vm.repository.getPagesOnce(journal.id)
        assertEquals(pagesBefore.map { it.id }, afterRestore.map { it.id })
        assertEquals(listOf(0, 1), afterRestore.map { it.pageIndex })
    }

    @Test
    fun clearPageStrokes_emitsUndoSnackbar_andCallbackInvokesUndoToRestoreContent() = runTest(testDispatcher) {
        val vm = createViewModel()
        val originalContent = PageContent(
            strokes = listOf(sampleStroke("s1"), sampleStroke("s2")),
            notes = listOf(sampleNote("n1", "待清空便签"))
        )
        vm.pageLoader = { pageId ->
            PageEntity(
                id = pageId,
                journalId = "j_canvas",
                pageIndex = 0,
                title = "第 1 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                contentJson = vm.repository.serializePageContent(originalContent),
                updatedAt = 1000L
            )
        }
        vm.pageContentSaver = { _, _ -> }

        val events = mutableListOf<SnackbarEvent>()
        val collectJob = launch {
            vm.snackbarEvent.collect { events += it }
        }

        vm.openPageCanvas("j_canvas", "p_canvas")
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)
        assertEquals(1, vm.livePageContent.value.notes.size)

        vm.clearPageStrokes()
        advanceUntilIdle()

        assertTrue(vm.livePageContent.value.strokes.isEmpty())
        assertTrue(vm.livePageContent.value.notes.isEmpty())
        assertEquals(1, events.size)
        val clearEvent = events.first()
        assertEquals("已清空画布", clearEvent.message)
        assertEquals("撤销", clearEvent.actionLabel)
        assertNotNull(clearEvent.onAction)

        // Triggering the snackbar Undo callback restores the cleared strokes & notes
        clearEvent.onAction!!.invoke()
        advanceUntilIdle()

        assertEquals(listOf("s1", "s2"), vm.livePageContent.value.strokes.map { it.id })
        assertEquals(listOf("待清空便签"), vm.livePageContent.value.notes.map { it.text })

        collectJob.cancel()
    }
}
