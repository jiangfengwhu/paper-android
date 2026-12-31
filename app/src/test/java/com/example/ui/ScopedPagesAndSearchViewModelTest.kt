package com.example.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PageSearchPage
import com.example.data.local.PageSearchResult
import com.example.data.model.PaperTemplate
import com.example.ui.components.GlobalSearchDialog
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScopedPagesAndSearchViewModelTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun sampleJournal(id: String, title: String, deletedAt: Long? = null): JournalEntity {
        return JournalEntity(
            id = id,
            title = title,
            coverType = "BUILTIN",
            coverValue = "video_2025_apple",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L,
            deletedAt = deletedAt
        )
    }

    @Test
    fun targetJournalId_followsFocusedShelfInSpaceAndActiveJournalInPagesAndCanvas() = runTest(testDispatcher) {
        val vm = createViewModel()
        val observedIds = mutableListOf<String?>()
        val collectJob = launch {
            vm.targetJournalId.collect { observedIds += it }
        }
        runCurrent()

        // Space tier: follows focused shelf journal
        vm.setFocusedShelfJournalId("j_shelf_1")
        runCurrent()
        assertEquals("j_shelf_1", vm.targetJournalId.value)

        vm.setFocusedShelfJournalId("j_shelf_2")
        runCurrent()
        assertEquals("j_shelf_2", vm.targetJournalId.value)

        // Pages tier: follows opened active journal regardless of shelf focus
        vm.openJournalPages("j_opened")
        runCurrent()
        assertEquals("j_opened", vm.targetJournalId.value)

        // Canvas tier: follows active journal
        vm.pageLoader = { null }
        vm.openPageCanvas("j_canvas", "p_1")
        runCurrent()
        assertEquals("j_canvas", vm.targetJournalId.value)

        // Returning to Space resumes focused shelf journal
        vm.backToSpace()
        runCurrent()
        assertEquals("j_shelf_2", vm.targetJournalId.value)

        collectJob.cancel()
    }

    @Test
    fun searchResults_debouncesNonEmptyQueriesAndSkipsScanWhenEmpty() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 200L
        val invokedQueries = mutableListOf<Triple<String, Int, Int>>()
        vm.pageSearcher = { query, limit, offset ->
            invokedQueries += Triple(query, limit, offset)
            PageSearchPage(
                items = listOf(
                    PageSearchResult(
                        id = "p_match_$query",
                        journalId = "j_1",
                        pageIndex = 2,
                        title = "匹配 $query"
                    )
                ),
                totalCount = 1
            )
        }

        val collectJob = launch {
            vm.searchResults.collect {}
        }
        runCurrent()

        // Initially empty -> zero search invocations
        assertTrue(invokedQueries.isEmpty())
        assertTrue(vm.searchResults.value.isEmpty())
        assertEquals(0, vm.searchTotalCount.value)

        // Rapid typing -> only the final debounced query should run with batch size 12 and offset 0
        vm.updateSearchQuery("京")
        advanceTimeBy(80)
        runCurrent()
        vm.updateSearchQuery("京都")
        advanceTimeBy(80)
        runCurrent()
        assertTrue("Debounce should prevent premature queries", invokedQueries.isEmpty())

        advanceTimeBy(200)
        advanceUntilIdle()
        assertEquals(listOf(Triple("京都", InkPaperViewModel.DEFAULT_SEARCH_PAGE_BATCH_SIZE, 0)), invokedQueries)
        assertEquals(1, vm.searchResults.value.size)
        assertEquals(1, vm.searchTotalCount.value)
        assertEquals("p_match_京都", vm.searchResults.value.first().id)

        // Clearing query immediately resets results without invoking pageSearcher
        vm.clearSearchQuery()
        runCurrent()
        assertTrue(vm.searchResults.value.isEmpty())
        assertEquals(0, vm.searchTotalCount.value)
        assertEquals(1, invokedQueries.size)

        collectJob.cancel()
    }

    @Test
    fun searchResults_paginatesInBatchesOf12OnLoadMore() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 100L
        val allItems = (1..15).map { idx ->
            PageSearchResult(
                id = "p_$idx",
                journalId = "j_1",
                pageIndex = idx - 1,
                title = "复盘 #$idx",
                matchedNoteSnippet = "第 $idx 条摘录"
            )
        }
        val calls = mutableListOf<Triple<String, Int, Int>>()
        vm.pageSearcher = { query, limit, offset ->
            calls += Triple(query, limit, offset)
            PageSearchPage(
                items = allItems.drop(offset).take(limit),
                totalCount = allItems.size
            )
        }

        vm.updateSearchQuery("复盘")
        advanceTimeBy(100)
        advanceUntilIdle()

        assertEquals(listOf(Triple("复盘", 12, 0)), calls)
        assertEquals(12, vm.searchResults.value.size)
        assertEquals(15, vm.searchTotalCount.value)

        vm.loadMoreSearchResults()
        advanceUntilIdle()

        assertEquals(listOf(Triple("复盘", 12, 0), Triple("复盘", 12, 12)), calls)
        assertEquals(15, vm.searchResults.value.size)
        assertEquals("p_15", vm.searchResults.value.last().id)
        assertEquals(15, vm.searchTotalCount.value)

        // Calling loadMore when already exhausted should be a no-op
        vm.loadMoreSearchResults()
        advanceUntilIdle()
        assertEquals(2, calls.size)
    }

    @Test
    fun movePageToIndex_fallsBackToRepositoryGetPagesOnceWhenJournalNotActive() = runTest(testDispatcher) {
        val vm = createViewModel()
        val journal = vm.repository.createJournal(
            title = "重排测试",
            coverType = "BUILTIN",
            coverValue = "video_2025_apple",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val p1 = vm.repository.getPagesOnce(journal.id).first()
        val p2 = vm.repository.createPage(journal.id)
        val p3 = vm.repository.createPage(journal.id)

        // Do NOT open journal in ViewModel so targetJournalPages is empty (fallback path)
        assertTrue(vm.targetJournalPages.value.isEmpty())

        vm.movePageToIndex(journal.id, p3.id, 0)
        advanceUntilIdle()

        // Wait for Dispatchers.IO reorder to complete
        var reordered: List<PageEntity> = emptyList()
        repeat(20) {
            reordered = vm.repository.getPagesOnce(journal.id)
            if (reordered.firstOrNull()?.id == p3.id) return@repeat
            Thread.sleep(25)
        }
        assertEquals(listOf(p3.id, p1.id, p2.id), reordered.map { it.id })
    }

    @Test
    fun globalSearchDialog_usesProjectionResultsAndNotifiesQueryLifecycle() {
        val journals = listOf(
            sampleJournal("j_kyoto", "京都旅记"),
            sampleJournal("j_work", "2025 Notes")
        )
        val observedQueries = mutableListOf<String>()
        var results by mutableStateOf<List<PageSearchResult>>(emptyList())
        var selectedPage: Pair<String, String>? = null
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            InkPaperTheme {
                if (showDialog) {
                    GlobalSearchDialog(
                        journals = journals,
                        searchResults = results,
                        onSearchQueryChanged = { query ->
                            observedQueries += query
                            results = when {
                                query.equals("Kyoto", ignoreCase = true) || query == "京都" -> listOf(
                                    PageSearchResult(
                                        id = "p_k1",
                                        journalId = "j_kyoto",
                                        pageIndex = 3,
                                        title = "清水寺速写"
                                    )
                                )
                                else -> emptyList()
                            }
                        },
                        onDismiss = { showDialog = false },
                        onSelectJournal = {},
                        onSelectPage = { jId, pId -> selectedPage = jId to pId }
                    )
                }
            }
        }

        // Regression guard: GlobalSearchDialog no longer accepts PageEntity list
        val dialogMethods = Class.forName("com.example.ui.components.GlobalSearchDialogKt").declaredMethods
            .filter { it.name == "GlobalSearchDialog" }
        assertTrue(dialogMethods.isNotEmpty())
        assertFalse(
            "GlobalSearchDialog must not take allPages List<PageEntity> parameter",
            dialogMethods.any { m -> m.parameterTypes.any { it == PageEntity::class.java } }
        )

        composeRule.onNodeWithTag("global_search_input").performTextInput("Kyoto")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("清水寺速写").assertIsDisplayed()
        composeRule.onNodeWithText("京都旅记 · 第 4 页").assertIsDisplayed()

        composeRule.onNodeWithText("清水寺速写").performClick()
        assertEquals("j_kyoto" to "p_k1", selectedPage)

        // Closing dialog clears query via DisposableEffect
        showDialog = false
        composeRule.waitForIdle()
        assertEquals("", observedQueries.last())
    }

    @Test
    fun searchStateFlows_trackDebounceRapidTypingAndClearWithoutPrematureReset() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 180L
        val secondQueryGate = CompletableDeferred<PageSearchPage>()
        val invokedQueries = mutableListOf<String>()

        vm.pageSearcher = { query, _, _ ->
            invokedQueries += query
            if (query == "京都") {
                secondQueryGate.await()
            } else {
                PageSearchPage(emptyList(), 0)
            }
        }

        assertFalse(vm.isSearching.value)
        assertEquals("", vm.resolvedSearchQuery.value)
        assertFalse(vm.isSearchLoadingMore.value)

        // First query enters searching immediately
        vm.updateSearchQuery("京")
        assertTrue(vm.isSearching.value)
        assertEquals("", vm.resolvedSearchQuery.value)

        // Rapid second query cancels first coroutine; cancellation must NOT reset isSearching for generation 2
        advanceTimeBy(80)
        runCurrent()
        vm.updateSearchQuery("京都")
        runCurrent()
        assertTrue(vm.isSearching.value)
        assertEquals("", vm.resolvedSearchQuery.value)

        // Debounce finishes and enters suspended pageSearcher
        advanceTimeBy(180)
        runCurrent()
        assertEquals(listOf("京都"), invokedQueries)
        assertTrue(vm.isSearching.value)
        assertEquals("", vm.resolvedSearchQuery.value)

        // Complete query -> results, resolvedSearchQuery updated and isSearching reset
        secondQueryGate.complete(
            PageSearchPage(
                items = listOf(
                    PageSearchResult(
                        id = "p_kyoto_1",
                        journalId = "j_1",
                        pageIndex = 0,
                        title = "京都速写"
                    )
                ),
                totalCount = 1
            )
        )
        advanceUntilIdle()

        assertFalse(vm.isSearching.value)
        assertEquals("京都", vm.resolvedSearchQuery.value)
        assertEquals(1, vm.searchResults.value.size)

        // Clearing query immediately resets all search state
        vm.clearSearchQuery()
        assertFalse(vm.isSearching.value)
        assertEquals("", vm.resolvedSearchQuery.value)
        assertFalse(vm.isSearchLoadingMore.value)
        assertTrue(vm.searchResults.value.isEmpty())
        assertEquals(0, vm.searchTotalCount.value)
    }

    @Test
    fun searchStateFlows_resetIsSearchingOnQueryFailureOrCancellation() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 50L
        var shouldThrowCancellation = false

        vm.pageSearcher = { _, _, _ ->
            if (shouldThrowCancellation) {
                throw CancellationException("simulated cancel")
            } else {
                throw IllegalStateException("database error")
            }
        }

        // Non-cancellation error resets isSearching and aligns resolvedSearchQuery so UI exits loading
        vm.updateSearchQuery("失败词")
        assertTrue(vm.isSearching.value)
        advanceTimeBy(50)
        advanceUntilIdle()

        assertFalse(vm.isSearching.value)
        assertEquals("失败词", vm.resolvedSearchQuery.value)
        assertTrue(vm.searchResults.value.isEmpty())
        assertEquals(0, vm.searchTotalCount.value)

        // CancellationException also resets isSearching safely
        shouldThrowCancellation = true
        vm.updateSearchQuery("取消词")
        assertTrue(vm.isSearching.value)
        advanceTimeBy(50)
        advanceUntilIdle()

        assertFalse(vm.isSearching.value)
    }

    @Test
    fun loadMoreSearchResults_exposesIsSearchLoadingMorePreventsDuplicatesAndResetsOnError() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 50L
        val firstBatch = (1..12).map { idx ->
            PageSearchResult(id = "p_$idx", journalId = "j_1", pageIndex = idx - 1, title = "复盘 #$idx")
        }
        val secondBatch = (13..15).map { idx ->
            PageSearchResult(id = "p_$idx", journalId = "j_1", pageIndex = idx - 1, title = "复盘 #$idx")
        }
        var loadMoreGate = CompletableDeferred<PageSearchPage>()
        var loadMoreCalls = 0

        vm.pageSearcher = { _, _, offset ->
            if (offset == 0) {
                PageSearchPage(items = firstBatch, totalCount = 15)
            } else {
                loadMoreCalls += 1
                loadMoreGate.await()
            }
        }

        vm.updateSearchQuery("复盘")
        advanceTimeBy(50)
        advanceUntilIdle()
        assertFalse(vm.isSearching.value)
        assertEquals("复盘", vm.resolvedSearchQuery.value)
        assertFalse(vm.isSearchLoadingMore.value)

        // Trigger loadMore -> isSearchLoadingMore becomes true and blocks duplicate triggers
        vm.loadMoreSearchResults()
        assertTrue(vm.isSearchLoadingMore.value)
        vm.loadMoreSearchResults()
        runCurrent()
        assertEquals(1, loadMoreCalls)

        // Failure resets isSearchLoadingMore and preserves existing results
        loadMoreGate.completeExceptionally(IllegalStateException("load more failed"))
        advanceUntilIdle()
        assertFalse(vm.isSearchLoadingMore.value)
        assertEquals(12, vm.searchResults.value.size)

        // Retry succeeds and resets isSearchLoadingMore
        loadMoreGate = CompletableDeferred()
        vm.loadMoreSearchResults()
        assertTrue(vm.isSearchLoadingMore.value)
        loadMoreGate.complete(PageSearchPage(items = secondBatch, totalCount = 15))
        advanceUntilIdle()
        assertFalse(vm.isSearchLoadingMore.value)
        assertEquals(15, vm.searchResults.value.size)
    }

    @Test
    fun searchError_setsOnFailureResetsOnCancellationAndRecoversOnRetry() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 50L
        var mode = "FAIL"
        val invokedQueries = mutableListOf<Triple<String, Int, Int>>()

        vm.pageSearcher = { query, limit, offset ->
            invokedQueries += Triple(query, limit, offset)
            when (mode) {
                "FAIL" -> throw IllegalStateException("database read error")
                "CANCEL" -> throw CancellationException("cancelled")
                else -> PageSearchPage(
                    items = listOf(
                        PageSearchResult(
                            id = "p_recovered",
                            journalId = "j_1",
                            pageIndex = 0,
                            title = "恢复后的画页"
                        )
                    ),
                    totalCount = 1
                )
            }
        }

        assertFalse(vm.searchError.value)

        // Initial query fails -> searchError becomes true, isSearching becomes false
        vm.updateSearchQuery("架构复盘")
        assertFalse(vm.searchError.value)
        advanceTimeBy(50)
        advanceUntilIdle()

        assertFalse(vm.isSearching.value)
        assertTrue(vm.searchError.value)
        assertTrue(vm.searchResults.value.isEmpty())
        assertEquals(1, invokedQueries.size)

        // retrySearch() resets searchError and recovers results for activeSearchTrimmedQuery
        mode = "SUCCESS"
        vm.retrySearch()
        assertFalse(vm.searchError.value)
        advanceUntilIdle()

        assertFalse(vm.isSearching.value)
        assertFalse(vm.searchError.value)
        assertEquals(listOf("p_recovered"), vm.searchResults.value.map { it.id })
        assertEquals(1, vm.searchTotalCount.value)
        assertEquals(2, invokedQueries.size)
        assertEquals("架构复盘", invokedQueries.last().first)

        // CancellationException must not set searchError
        mode = "CANCEL"
        vm.updateSearchQuery("取消检索")
        advanceTimeBy(50)
        advanceUntilIdle()
        assertFalse(vm.searchError.value)

        // Clearing query clears searchError
        mode = "FAIL"
        vm.updateSearchQuery("再次失败")
        advanceTimeBy(50)
        advanceUntilIdle()
        assertTrue(vm.searchError.value)

        vm.clearSearchQuery()
        assertFalse(vm.searchError.value)
    }

    @Test
    fun loadMoreSearchResults_setsSearchErrorOnFailureAndClearsOnRetry() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 20L
        val firstBatch = (1..12).map { idx ->
            PageSearchResult(id = "p_$idx", journalId = "j_1", pageIndex = idx - 1, title = "复盘 #$idx")
        }
        val secondBatch = (13..14).map { idx ->
            PageSearchResult(id = "p_$idx", journalId = "j_1", pageIndex = idx - 1, title = "复盘 #$idx")
        }
        var failLoadMore = true

        vm.pageSearcher = { _, _, offset ->
            if (offset == 0) {
                PageSearchPage(items = firstBatch, totalCount = 14)
            } else if (failLoadMore) {
                throw IllegalStateException("load more failed")
            } else {
                PageSearchPage(items = secondBatch, totalCount = 14)
            }
        }

        vm.updateSearchQuery("复盘")
        advanceTimeBy(20)
        advanceUntilIdle()
        assertFalse(vm.searchError.value)
        assertEquals(12, vm.searchResults.value.size)

        // loadMore fails -> searchError becomes true, existing items preserved
        vm.loadMoreSearchResults()
        advanceUntilIdle()
        assertTrue(vm.searchError.value)
        assertFalse(vm.isSearchLoadingMore.value)
        assertEquals(12, vm.searchResults.value.size)

        // Retrying loadMore clears searchError and appends remaining items
        failLoadMore = false
        vm.loadMoreSearchResults()
        assertFalse(vm.searchError.value)
        advanceUntilIdle()
        assertFalse(vm.searchError.value)
        assertEquals(14, vm.searchResults.value.size)
    }

    @Test
    fun retryAndClearSearch_invalidateRepositoryCacheAndLoadMoreUsesRealPagedCache() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.searchDebounceMillis = 0L
        val journal = vm.repository.createJournal(
            title = "缓存测试手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        val createdPages = (1..15).map { idx ->
            val page = if (idx == 1) {
                vm.repository.getPagesOnce(journal.id).single()
            } else {
                vm.repository.createPage(journal.id)
            }
            vm.repository.savePageContent(
                page.id,
                com.example.data.model.PageContent(
                    notes = listOf(
                        com.example.data.model.CanvasTextNote(
                            id = "n_vm_$idx",
                            text = "会话分页缓存测试 #$idx",
                            x = 0.1f,
                            y = 0.1f
                        )
                    )
                )
            )
            page
        }

        suspend fun awaitSearchSettled(expectedCount: Int, expectedTotal: Int) {
            repeat(80) {
                advanceUntilIdle()
                if (!vm.isSearching.value &&
                    !vm.isSearchLoadingMore.value &&
                    vm.searchResults.value.size == expectedCount &&
                    vm.searchTotalCount.value == expectedTotal
                ) {
                    return
                }
                Thread.sleep(25)
            }
            advanceUntilIdle()
        }

        vm.updateSearchQuery("会话分页缓存测试")
        awaitSearchSettled(expectedCount = 12, expectedTotal = 15)
        assertEquals(12, vm.searchResults.value.size)
        assertEquals(15, vm.searchTotalCount.value)

        vm.loadMoreSearchResults()
        awaitSearchSettled(expectedCount = 15, expectedTotal = 15)
        assertEquals(15, vm.searchResults.value.size)
        assertEquals(15, vm.searchTotalCount.value)

        // Delete one page and retry -> cache invalidated and totalCount drops to 14
        vm.repository.deletePage(createdPages.last())
        vm.retrySearch()
        awaitSearchSettled(expectedCount = 12, expectedTotal = 14)
        assertEquals(12, vm.searchResults.value.size)
        assertEquals(14, vm.searchTotalCount.value)

        vm.clearSearchQuery()
        assertTrue(vm.searchResults.value.isEmpty())
        assertEquals(0, vm.searchTotalCount.value)
    }
}
