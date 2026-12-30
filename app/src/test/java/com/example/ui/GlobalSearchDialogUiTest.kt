package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.example.data.local.JournalEntity
import com.example.data.local.PageSearchResult
import com.example.data.model.PaperTemplate
import com.example.ui.components.GlobalSearchDialog
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlobalSearchDialogUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun globalSearchDialog_displaysSnippetRealTotalShowMoreAndClearButton() {
        val journal = JournalEntity(
            id = "j-1",
            title = "日常速写",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        val mockResults = (1..15).map { idx ->
            PageSearchResult(
                id = "p-$idx",
                journalId = journal.id,
                pageIndex = idx - 1,
                title = "复盘画页 #$idx",
                matchedNoteSnippet = "关于复盘方案的第 $idx 条便签摘录"
            )
        }
        var activeResults by mutableStateOf<List<PageSearchResult>>(emptyList())
        var activeTotalCount by mutableStateOf(0)

        composeRule.setContent {
            InkPaperTheme {
                GlobalSearchDialog(
                    journals = listOf(journal),
                    searchResults = activeResults,
                    searchTotalCount = activeTotalCount,
                    onSearchQueryChanged = { q ->
                        if (q.isBlank()) {
                            activeResults = emptyList()
                            activeTotalCount = 0
                        } else {
                            activeResults = mockResults.take(12)
                            activeTotalCount = mockResults.size
                        }
                    },
                    onLoadMoreSearchResults = {
                        activeResults = mockResults.take(activeResults.size + 12)
                    },
                    onDismiss = {},
                    onSelectJournal = {},
                    onSelectPage = { _, _ -> }
                )
            }
        }

        // Enter search query
        composeRule.onNodeWithTag("global_search_input").performTextInput("复盘")
        composeRule.waitForIdle()

        // Shows real total count, highlighted snippet, and "展开更多（剩余 3 条）" button
        composeRule.onNodeWithTag("global_search_pages_header").assertIsDisplayed()
        composeRule.onNodeWithText("匹配画页（共 15 条）").assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_snippet_p-1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_snippet_p-15", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("展开更多（剩余 3 条）").performScrollTo().assertIsDisplayed()

        // Clicking "展开更多" requests next batch and reveals remaining items (p-15)
        composeRule.onNodeWithTag("global_search_show_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("global_search_snippet_p-15", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_show_more_button").assertDoesNotExist()

        // Clear button clears the query and hides results
        composeRule.onNodeWithTag("global_search_clear_button").performClick()
        composeRule.onNodeWithTag("global_search_pages_header").assertDoesNotExist()
    }

    @Test
    fun globalSearchDialog_hidesEmptyStateAndStalePagesWhileSearchingOrUnresolved() {
        val journal = JournalEntity(
            id = "j-1",
            title = "日常速写",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        val kyotoPage = PageSearchResult(
            id = "p-kyoto",
            journalId = journal.id,
            pageIndex = 0,
            title = "京都速写页"
        )
        var results by mutableStateOf<List<PageSearchResult>>(emptyList())
        var totalCount by mutableStateOf(0)
        var isSearching by mutableStateOf(false)
        var resolvedQuery by mutableStateOf("")

        composeRule.setContent {
            InkPaperTheme {
                GlobalSearchDialog(
                    journals = listOf(journal),
                    searchResults = results,
                    searchTotalCount = totalCount,
                    isSearching = isSearching,
                    resolvedSearchQuery = resolvedQuery,
                    onSearchQueryChanged = { q ->
                        if (q.isEmpty()) {
                            results = emptyList()
                            totalCount = 0
                            resolvedQuery = ""
                            isSearching = false
                        } else {
                            // Simulate debounce window: searching started, resolvedQuery still stale
                            isSearching = true
                        }
                    },
                    onDismiss = {},
                    onSelectJournal = {},
                    onSelectPage = { _, _ -> }
                )
            }
        }

        // Type keyword that does not match journal title -> during debounce must NOT flash no-matches
        composeRule.onNodeWithTag("global_search_input").performTextInput("京都")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("global_search_loading_indicator").assertIsDisplayed()
        composeRule.onNodeWithText("正在搜索「京都」…").assertIsDisplayed()
        composeRule.onNodeWithText("未找到与「京都」匹配的内容").assertDoesNotExist()

        // Complete search for "京都"
        composeRule.runOnIdle {
            results = listOf(kyotoPage)
            totalCount = 1
            resolvedQuery = "京都"
            isSearching = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("global_search_loading_indicator").assertDoesNotExist()
        composeRule.onNodeWithText("京都速写页").assertIsDisplayed()

        // Switch keyword to "东京" while old "京都" results are still in searchResults -> stale page must be hidden
        composeRule.onNodeWithTag("global_search_input").performTextClearance()
        composeRule.onNodeWithTag("global_search_input").performTextInput("东京")
        composeRule.runOnIdle {
            // Simulate results still holding previous query's list with mismatched resolvedQuery
            results = listOf(kyotoPage)
            totalCount = 1
            resolvedQuery = "京都"
            isSearching = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("京都速写页").assertDoesNotExist()
        composeRule.onNodeWithTag("global_search_pages_header").assertDoesNotExist()
        composeRule.onNodeWithTag("global_search_loading_indicator").assertIsDisplayed()
        composeRule.onNodeWithText("未找到与「东京」匹配的内容").assertDoesNotExist()

        // Once "东京" resolves with empty results, empty state is shown
        composeRule.runOnIdle {
            results = emptyList()
            totalCount = 0
            resolvedQuery = "东京"
            isSearching = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("global_search_loading_indicator").assertDoesNotExist()
        composeRule.onNodeWithText("未找到与「东京」匹配的内容").assertIsDisplayed()
    }

    @Test
    fun globalSearchDialog_disablesShowMoreButtonWhileLoadingMore() {
        val journal = JournalEntity(
            id = "j-1",
            title = "日常速写",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        val mockResults = (1..12).map { idx ->
            PageSearchResult(
                id = "p-$idx",
                journalId = journal.id,
                pageIndex = idx - 1,
                title = "复盘画页 #$idx"
            )
        }
        var isLoadingMore by mutableStateOf(false)
        var loadMoreInvocations = 0

        composeRule.setContent {
            InkPaperTheme {
                GlobalSearchDialog(
                    journals = listOf(journal),
                    searchResults = mockResults,
                    searchTotalCount = 18,
                    isSearching = false,
                    resolvedSearchQuery = "复盘",
                    isSearchLoadingMore = isLoadingMore,
                    onSearchQueryChanged = {},
                    onLoadMoreSearchResults = {
                        loadMoreInvocations += 1
                        isLoadingMore = true
                    },
                    onDismiss = {},
                    onSelectJournal = {},
                    onSelectPage = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("global_search_input").performTextInput("复盘")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("global_search_show_more_button")
            .performScrollTo()
            .assertIsEnabled()
        composeRule.onNodeWithText("展开更多（剩余 6 条）").assertIsDisplayed()

        composeRule.onNodeWithTag("global_search_show_more_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, loadMoreInvocations)
        composeRule.onNodeWithTag("global_search_show_more_button").assertIsNotEnabled()
        composeRule.onNodeWithText("正在加载更多…").assertIsDisplayed()

        // Clicking again while disabled does not re-trigger pagination
        composeRule.onNodeWithTag("global_search_show_more_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, loadMoreInvocations)
    }

    @Test
    fun globalSearchDialog_showsErrorAndRetryButtonOnSearchFailureAndRecoversOnRetry() {
        val journal = JournalEntity(
            id = "j-1",
            title = "日常速写",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        val recoveredPage = PageSearchResult(
            id = "p-recovered",
            journalId = journal.id,
            pageIndex = 1,
            title = "架构复盘记录",
            matchedNoteSnippet = "完成架构复盘与任务拆解"
        )
        var results by mutableStateOf<List<PageSearchResult>>(emptyList())
        var totalCount by mutableStateOf(0)
        var isSearching by mutableStateOf(false)
        var resolvedQuery by mutableStateOf("")
        var searchError by mutableStateOf(false)
        var retryClicks = 0

        composeRule.setContent {
            InkPaperTheme {
                GlobalSearchDialog(
                    journals = listOf(journal),
                    searchResults = results,
                    searchTotalCount = totalCount,
                    isSearching = isSearching,
                    resolvedSearchQuery = resolvedQuery,
                    searchError = searchError,
                    onSearchQueryChanged = { q ->
                        if (q.isEmpty()) {
                            results = emptyList()
                            totalCount = 0
                            resolvedQuery = ""
                            isSearching = false
                            searchError = false
                        } else {
                            results = emptyList()
                            totalCount = 0
                            resolvedQuery = q
                            isSearching = false
                            searchError = true
                        }
                    },
                    onRetrySearch = {
                        retryClicks += 1
                        searchError = false
                        isSearching = false
                        results = listOf(recoveredPage)
                        totalCount = 1
                    },
                    onDismiss = {},
                    onSelectJournal = {},
                    onSelectPage = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("global_search_input").performTextInput("架构复盘")
        composeRule.waitForIdle()

        // Shows error message and retry button instead of empty no-matches copy
        composeRule.onNodeWithTag("global_search_error_banner").assertIsDisplayed()
        composeRule.onNodeWithText("搜索失败，请稍后重试").assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_retry_button").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        composeRule.onNodeWithText("未找到与「架构复盘」匹配的内容").assertDoesNotExist()

        // Clicking retry triggers callback and renders recovered results
        composeRule.onNodeWithTag("global_search_retry_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, retryClicks)
        composeRule.onNodeWithTag("global_search_error_banner").assertDoesNotExist()
        composeRule.onNodeWithText("架构复盘记录").assertIsDisplayed()
        composeRule.onNodeWithTag("global_search_snippet_p-recovered", useUnmergedTree = true).assertIsDisplayed()
    }
}
