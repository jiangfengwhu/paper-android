package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.example.data.model.CanvasTextNote
import com.example.data.model.CoverCatalog
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PaperTemplate
import com.example.ui.canvas.CanvasExportSheet
import com.example.ui.canvas.CanvasViewportState
import com.example.ui.canvas.InlineCanvasTextNoteEditor
import com.example.ui.canvas.TextNoteEditorDialog
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w640dp-h360dp-xxhdpi")
class CompactNoteEditorAndSheetsInsetsTest {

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
    fun compactLandscape_inlineCanvasTextNoteEditor_keepsDoneDeleteAndStyleControlsVisibleAndClickable() {
        var savedText: String? = null
        var savedStyle: NoteBlockStyle? = null
        var deleteClicked = false
        val multiLineText = (1..14).joinToString("\n") { "第 $it 行紧凑屏长便签测试内容" }

        composeRule.setContent {
            InkPaperTheme {
                // Simulate soft keyboard / split-screen reducing available height further
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                ) {
                    InlineCanvasTextNoteEditor(
                        initial = CanvasTextNote(
                            id = "compact_inline_note",
                            text = multiLineText,
                            x = 0.14f,
                            y = 0.45f,
                            fontStyle = NoteFontStyle.SANS.name,
                            blockStyle = NoteBlockStyle.BODY.name
                        ),
                        defaultColorArgb = 0xFF1F1C19L,
                        colorOptions = listOf(0xFF1F1C19L, 0xFFD45D44L, 0xFF3A7D44L),
                        containerWidthPx = 1280f,
                        containerHeightPx = 720f,
                        viewportState = CanvasViewportState(),
                        onDismiss = {},
                        onSave = { text, _, _, _, _, blockStyle ->
                            savedText = text
                            savedStyle = blockStyle
                        },
                        onDelete = { deleteClicked = true }
                    )
                }
            }
        }

        // Core controls must stay visible & clickable in compact viewport without clipping
        composeRule.onNodeWithTag("inline_note_toolbar").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_style_BULLET").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("inline_note_delete_button").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_done_button").assertIsDisplayed().performClick()

        assertTrue(savedText?.contains("• 第 1 行紧凑屏长便签测试内容") == true)
        assertTrue(savedText?.contains("\n第 2 行紧凑屏长便签测试内容") == true)

        // Verify pinned delete button is directly clickable as well
        composeRule.onNodeWithTag("inline_note_delete_button").performClick()
        assertTrue("Expected pinned delete button to trigger onDelete", deleteClicked)
    }

    @Test
    fun compactLandscape_textNoteEditorDialog_pinsSaveCancelDeleteButtonsAndSaves() {
        var savedText: String? = null
        var savedBlockStyle: NoteBlockStyle? = null
        var deleteClicked = false

        composeRule.setContent {
            InkPaperTheme {
                TextNoteEditorDialog(
                    initial = CanvasTextNote(
                        id = "compact_dialog_note",
                        text = "第一行待办\n第二行待办\n第三行待办\n第四行待办",
                        x = 0.16f,
                        y = 0.28f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.BODY.name
                    ),
                    defaultColorArgb = 0xFF1F1C19L,
                    onDismiss = {},
                    onSave = { text, _, _, _, _, blockStyle ->
                        savedText = text
                        savedBlockStyle = blockStyle
                    },
                    onDelete = { deleteClicked = true }
                )
            }
        }

        // Switch style inside scrollable dialog body
        composeRule.onNodeWithTag("note_block_style_CHECKLIST").assertIsDisplayed().performClick()

        // Action bar buttons must remain pinned, visible, and clickable in 360dp compact height
        composeRule.onNodeWithTag("note_delete_button").assertIsDisplayed()
        composeRule.onNodeWithTag("note_cancel_button").assertIsDisplayed()
        composeRule.onNodeWithTag("note_save_button").assertIsDisplayed().performClick()

        assertEquals(NoteBlockStyle.CHECKLIST, savedBlockStyle)
        assertTrue(savedText?.startsWith("- [ ] 第一行待办") == true)

        composeRule.onNodeWithTag("note_delete_button").performClick()
        assertTrue("Expected delete button in TextNoteEditorDialog to invoke onDelete", deleteClicked)
    }

    @Test
    fun compactLandscape_journalCoverStudioSheet_expandsFullyAndConfirmButtonIsClickable() {
        var confirmedTitle: String? = null
        var confirmedTemplate: PaperTemplate? = null

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "紧凑屏手帐",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = CoverCatalog.builtInCovers.first().id,
                    initialTemplate = PaperTemplate.CREAM_JOURNAL,
                    isEditing = false,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { title, _, _, template ->
                        confirmedTitle = title
                        confirmedTemplate = template
                    }
                )
            }
        }

        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        assertEquals("紧凑屏手帐", confirmedTitle)
        assertEquals(PaperTemplate.CREAM_JOURNAL, confirmedTemplate)
    }

    @Test
    fun compactLandscape_canvasExportSheet_expandsFullyAndExportButtonsAreVisibleAndClickable() {
        val exportedCalls = mutableListOf<Pair<Boolean, Boolean>>()

        composeRule.setContent {
            InkPaperTheme {
                CanvasExportSheet(
                    onDismiss = {},
                    onExportImage = { asPng, transparentBg ->
                        exportedCalls.add(asPng to transparentBg)
                    }
                )
            }
        }

        composeRule.onNodeWithTag("canvas_export_png_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag("canvas_export_jpg_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText("导出高清 PNG").assertIsDisplayed()
        composeRule.onNodeWithText("导出高清 JPG").assertIsDisplayed()

        assertEquals(listOf(true to false, false to false), exportedCalls)
    }
}
