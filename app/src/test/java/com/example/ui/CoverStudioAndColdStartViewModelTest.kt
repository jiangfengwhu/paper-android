package com.example.ui

import android.app.Application
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun coldStartRestore_isNotBlockedByDeferredOrphanMediaCleanupAndRunsCleanupAfterward() = runTest(testDispatcher) {
        val prefs = PreferencesRepository(application)
        prefs.markInitialSeedCompleted()
        prefs.markShowcaseJournalSeeded()

        val setupVm = createViewModel()
        val journal = setupVm.repository.createJournal(
            title = "冷启动延迟清理测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = setupVm.repository.getPagesOnce(journal.id).first()

        val cleanupStarted = CompletableDeferred<Unit>()
        val cleanupGate = CompletableDeferred<Unit>()
        var cleanupInvocations = 0

        val vm = InkPaperViewModel(
            application = application,
            autoSeed = true,
            preferencesRepository = prefs
        ).apply {
            lastLocationReader = { journal.id to page.id }
            lastLocationSaver = { _, _ -> }
            lastLocationClearer = { }
            journalLastPageSaver = { _, _ -> }
            deferredMediaCleanupDelayMillis = 1_500L
            mediaCleanupDispatcher = testDispatcher
            orphanMediaPruner = {
                cleanupInvocations++
                cleanupStarted.complete(Unit)
                cleanupGate.await()
                0
            }
        }

        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && vm.tier.value !is AppTier.Canvas) {
            runCurrent()
            Thread.sleep(20)
        }
        runCurrent()

        assertEquals(
            "Cold-start restore must reach AppTier.Canvas before deferred media cleanup runs",
            AppTier.Canvas(journal.id, page.id),
            vm.tier.value
        )
        assertFalse(
            "Orphan media cleanup must not start before its post-restore delay elapses",
            cleanupStarted.isCompleted
        )

        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue("Deferred orphan media cleanup should start after delay", cleanupStarted.isCompleted)
        assertEquals(1, cleanupInvocations)

        cleanupGate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun backToPages_clearsLastLocationAnchorAndNextColdStartStaysInSpace() = runTest(testDispatcher) {
        val prefs = PreferencesRepository(application)
        prefs.clearLastLocationForTest()

        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        )
        val journal = vm.repository.createJournal(
            title = "退回页览测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()
        prefs.saveJournalLastPageIndex(journal.id, 4)

        vm.openPageCanvas(journal.id, page.id)
        waitUntil { prefs.getLastLocation() == (journal.id to page.id) }
        assertEquals(journal.id to page.id, prefs.getLastLocation())

        vm.backToPages()
        waitUntil { prefs.getLastLocation() == ("" to "") }

        assertEquals(AppTier.Pages(journal.id), vm.tier.value)
        assertEquals("" to "", prefs.getLastLocation())
        assertEquals(
            "Per-journal last page index must be preserved after exiting canvas",
            4,
            prefs.getJournalLastPageIndices()[journal.id]
        )

        val nextColdStartVm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        )
        val restored = nextColdStartVm.attemptColdStartRestoreIfNeeded()
        advanceUntilIdle()

        assertFalse("Cold start after backToPages must not resume canvas", restored)
        assertEquals(AppTier.Space, nextColdStartVm.tier.value)
    }

    @Test
    fun backToSpace_clearsLastLocationAnchorAndNextColdStartStaysInSpace() = runTest(testDispatcher) {
        val prefs = PreferencesRepository(application)
        prefs.clearLastLocationForTest()

        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        )
        val journal = vm.repository.createJournal(
            title = "退回书架测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()
        prefs.saveJournalLastPageIndex(journal.id, 2)

        vm.openPageCanvas(journal.id, page.id)
        waitUntil { prefs.getLastLocation() == (journal.id to page.id) }

        vm.backToSpace()
        waitUntil { prefs.getLastLocation() == ("" to "") }

        assertEquals(AppTier.Space, vm.tier.value)
        assertEquals("" to "", prefs.getLastLocation())
        assertEquals(2, prefs.getJournalLastPageIndices()[journal.id])

        val nextColdStartVm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            preferencesRepository = prefs
        )
        val restored = nextColdStartVm.attemptColdStartRestoreIfNeeded()
        advanceUntilIdle()

        assertFalse("Cold start after backToSpace must not resume canvas", restored)
        assertEquals(AppTier.Space, nextColdStartVm.tier.value)
    }

    @Test
    fun openPageCanvas_rapidExitBeforeLoadFinishesDoesNotWriteStaleLastLocation() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "快速退出竞态测试本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val page = vm.repository.getPagesOnce(journal.id).first()

        val loadGate = CompletableDeferred<PageEntity?>()
        val savedLocations = mutableListOf<Pair<String, String>>()
        var clearCount = 0
        vm.pageLoader = { loadGate.await() }
        vm.lastLocationSaver = { jId, pId -> savedLocations += (jId to pId) }
        vm.lastLocationClearer = { clearCount++ }

        vm.openPageCanvas(journal.id, page.id)
        runCurrent()

        // User exits back to Space before page load finishes
        vm.backToSpace()
        loadGate.complete(page)
        advanceUntilIdle()

        assertEquals(AppTier.Space, vm.tier.value)
        assertTrue("Cancelled openPageCanvas must not write a stale canvas anchor", savedLocations.isEmpty())
        assertEquals(1, clearCount)
    }
}
