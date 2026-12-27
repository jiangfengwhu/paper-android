package com.example.ui

import android.app.Application
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoverStudioAndColdStartViewModelTest {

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
            journalLastPageSaver = { _, _ -> }
        }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.waitUntil(
        timeoutMs: Long = 3000L,
        condition: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            if (condition()) return
            Thread.sleep(20)
        }
        advanceUntilIdle()
    }

    @Test
    fun createAndEditJournal_persistsDefaultPaperTemplate() = runTest(testDispatcher) {
        val vm = createViewModel()
        val created = vm.repository.createJournal(
            title = "点阵日记",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.DOT_GRID
        )
        assertEquals(PaperTemplate.DOT_GRID.name, created.defaultTemplate)

        vm.updateJournal(
            journal = created,
            newTitle = "横线日记",
            newCoverType = "BUILTIN",
            newCoverValue = "cloth_sage",
            newTemplate = PaperTemplate.RULED_LINES
        )
        waitUntil { vm.repository.getJournalOnce(created.id)?.title == "横线日记" }

        val updated = vm.repository.getJournalOnce(created.id)
        assertNotNull(updated)
        assertEquals("横线日记", updated?.title)
        assertEquals("cloth_sage", updated?.coverValue)
        assertEquals(PaperTemplate.RULED_LINES.name, updated?.defaultTemplate)
    }

    @Test
    fun setPageAsJournalCover_rasterizesToCoversDirUpdatesJournalAndShowsSnackbar() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "画页封面测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.CREAM_JOURNAL
        )
        val pages = vm.repository.getPagesOnce(journal.id)
        val firstPage = pages.first()

        var appliedPath: String? = null
        val snackbars = mutableListOf<String>()
        val collectJob = backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            vm.snackbarEvent.collect { snackbars += it.message }
        }

        vm.setPageAsJournalCover(journal, firstPage) { path ->
            appliedPath = path
        }
        waitUntil { appliedPath != null && "已设为笔记本封面" in snackbars }
        collectJob.cancel()

        assertNotNull("onApplied should return saved cover path", appliedPath)
        val coverFile = File(appliedPath!!)
        assertTrue("Rendered cover file must exist", coverFile.exists())
        assertTrue("Rendered cover file must be in app-private covers dir", coverFile.parentFile?.name == "covers")
        val decoded = BitmapFactory.decodeFile(coverFile.absolutePath)
        assertNotNull("Rendered cover file must decode as a valid bitmap", decoded)
        assertTrue(decoded.width > 0 && decoded.height > 0)
        decoded.recycle()

        val updated = vm.repository.getJournalOnce(journal.id)
        assertEquals("CUSTOM_PHOTO", updated?.coverType)
        assertEquals(coverFile.absolutePath, updated?.coverValue)
        assertTrue("Snackbar must confirm cover update in Simplified Chinese", "已设为笔记本封面" in snackbars)

        coverFile.delete()
    }

    @Test
    fun coldStartRestore_validLastLocationResumesCanvasOnceAndDoesNotRepullAfterBack() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "续画测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()
        vm.lastLocationReader = { journal.id to page.id }

        vm.attemptColdStartRestoreIfNeeded()
        waitUntil { vm.tier.value is AppTier.Canvas }

        val tier = vm.tier.value
        assertTrue("Valid last location must restore directly into AppTier.Canvas", tier is AppTier.Canvas)
        assertEquals(journal.id, (tier as AppTier.Canvas).journalId)
        assertEquals(page.id, tier.pageId)

        // User navigates back to Space; calling attemptColdStartRestoreIfNeeded again must be a no-op
        vm.backToSpace()
        advanceUntilIdle()
        assertEquals(AppTier.Space, vm.tier.value)

        vm.attemptColdStartRestoreIfNeeded()
        advanceUntilIdle()
        assertEquals("Cold-start restore must be strictly one-shot", AppTier.Space, vm.tier.value)
    }

    @Test
    fun coldStartRestore_trashedOrMissingTargetFallsBackSafelyToSpace() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "已回收测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()
        vm.repository.softDeleteJournal(journal.id)

        vm.lastLocationReader = { journal.id to page.id }
        vm.attemptColdStartRestoreIfNeeded()
        advanceUntilIdle()

        assertEquals("Trashed journal must NOT resume into Canvas", AppTier.Space, vm.tier.value)

        // Missing page ID in an active journal must also stay on Space
        val vm2 = createViewModel()
        val activeJournal = vm2.repository.createJournal(
            title = "缺页测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        vm2.lastLocationReader = { activeJournal.id to "nonexistent-page-id" }
        vm2.attemptColdStartRestoreIfNeeded()
        advanceUntilIdle()

        assertEquals("Missing page must stay on Space safely", AppTier.Space, vm2.tier.value)
    }

    @Test
    fun duplicatePage_invokesOnCreatedCallbackWithNewPageEntity() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "复制页测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val firstPage = vm.repository.getPagesOnce(journal.id).first()

        var createdId: String? = null
        var createdIdx = -1
        vm.duplicatePage(firstPage) { created ->
            createdId = created.id
            createdIdx = created.pageIndex
        }
        waitUntil { createdId != null }

        assertNotNull("duplicatePage must invoke onCreated callback", createdId)
        assertEquals(firstPage.pageIndex + 1, createdIdx)
        val allPages = vm.repository.getPagesOnce(journal.id)
        assertTrue(allPages.any { it.id == createdId })
    }
}
