package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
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
class InlineNoteEditorEmptyDismissTest {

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
    fun newNoteEmptyCommit_callsOnDismissWithoutCallingOnSave() {
        var dismissed = false
        var saved = false

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    InlineCanvasTextNoteEditor(
                        initial = null,
                        defaultColorArgb = 0xFF1F1C19L,
                        colorOptions = listOf(0xFF1F1C19L, 0xFFD45D44L),
                        containerWidthPx = 1080f,
                        containerHeightPx = 1920f,
                        viewportState = CanvasViewportState(),
                        onDismiss = { dismissed = true },
                        onSave = { _, _, _, _, _, _ -> saved = true },
                        onDelete = null
                    )
                }
            }
        }

        // Switching block style without typing text must still dismiss cleanly without saving
        composeRule.onNodeWithTag("inline_note_style_CHECKLIST").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("inline_note_done_button").assertIsDisplayed().performClick()

        assertTrue("Expected empty new note commit to invoke onDismiss", dismissed)
        assertFalse("Expected empty new note commit not to invoke onSave", saved)
    }

    @Test
    fun newNoteWithTextCommit_callsOnSaveWithoutCallingOnDismiss() {
        var dismissed = false
        var savedText: String? = null

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    InlineCanvasTextNoteEditor(
                        initial = null,
                        defaultColorArgb = 0xFF1F1C19L,
                        colorOptions = listOf(0xFF1F1C19L, 0xFFD45D44L),
                        containerWidthPx = 1080f,
                        containerHeightPx = 1920f,
                        viewportState = CanvasViewportState(),
                        onDismiss = { dismissed = true },
                        onSave = { text, _, _, _, _, _ -> savedText = text },
                        onDelete = null
                    )
                }
            }
        }

        composeRule.onNodeWithTag("inline_note_text_input").performTextInput("快速记事内容")
        composeRule.onNodeWithTag("inline_note_done_button").performClick()

        assertFalse("Expected non-empty note commit not to invoke onDismiss", dismissed)
        assertEquals("快速记事内容", savedText)
    }
}
