package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
}
