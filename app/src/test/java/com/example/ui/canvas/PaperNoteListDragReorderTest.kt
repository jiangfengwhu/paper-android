package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PaperNoteListDragReorderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inlineEditor_checklistDragHandle_reordersRowsAndPreservesCheckedStateOnSave() {
        val initialNote = CanvasTextNote(
            id = "nt_checklist_edit",
            text = "- [ ] 第一项\n- [x] 第二项\n- [ ] 第三项",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        var savedText: String? = null
        var savedStyle: NoteBlockStyle? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = initialNote,
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
                    containerWidthPx = widthPx,
                    containerHeightPx = heightPx,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { text, _, _, _, _, style ->
                        savedText = text
                        savedStyle = style
                    },
                    onDelete = null
                )
            }
        }

        composeRule.onNodeWithTag("inline_note_row_drag_handle_0").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_row_drag_handle_0").performTouchInput {
            down(center)
            // Drag downward across row 1 and row 2 in smooth increments
            repeat(12) {
                moveBy(Offset(0f, 22f))
            }
            up()
        }
        composeRule.waitForIdle()

        // Tap backdrop to commit and save
        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals(NoteBlockStyle.CHECKLIST, savedStyle)
        assertEquals("- [x] 第二项\n- [ ] 第三项\n- [ ] 第一项", savedText)
    }

    @Test
    fun inlineEditor_bulletDragHandle_reordersRowsAndSerializesCleanly() {
        val initialNote = CanvasTextNote(
            id = "nt_bullet_edit",
            text = "• 构思草图\n• 配色尝试\n• 导出成图",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BULLET.name
        )
        var savedText: String? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = initialNote,
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
                    containerWidthPx = widthPx,
                    containerHeightPx = heightPx,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { text, _, _, _, _, _ -> savedText = text },
                    onDelete = null
                )
            }
        }

        composeRule.onNodeWithTag("inline_note_row_drag_handle_2").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_row_drag_handle_2").performTouchInput {
            down(center)
            repeat(12) {
                moveBy(Offset(0f, -22f))
            }
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals("• 导出成图\n• 构思草图\n• 配色尝试", savedText)
    }

    @Test
    fun inlineEditor_singleRowList_disablesDragHandle() {
        val singleRowNote = CanvasTextNote(
            id = "nt_single_checklist",
            text = "- [ ] 只有一条待办",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = singleRowNote,
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
                    containerWidthPx = widthPx,
                    containerHeightPx = heightPx,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _ -> },
                    onDelete = null
                )
            }
        }

        composeRule.onNodeWithTag("inline_note_row_drag_handle_0").assertDoesNotExist()
    }

    @Test
    fun floatingTextNoteItem_checklistLongPressDrag_reordersWithoutTriggeringCardMoveEditOrSwipe() {
        var note by mutableStateOf(
            CanvasTextNote(
                id = "nt_float_reorder",
                text = "- [ ] 准备画纸\n- [x] 调色盘配色\n- [ ] 细化高光",
                x = 0.12f,
                y = 0.22f,
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.CHECKLIST.name
            )
        )
        var editCount = 0
        var moveCount = 0
        var cycleCount = 0
        var toggleCount = 0
        var reorderedCommitted: String? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = true,
                        onEdit = { editCount++ },
                        onMove = { _, _ -> moveCount++ },
                        onToggleChecklistItem = { toggleCount++ },
                        onCycleBlockStyle = { cycleCount++ },
                        onReorderListText = { newText ->
                            reorderedCommitted = newText
                            note = note.copy(text = newText)
                        }
                    )
                }
            }
        }

        // Long-press on row 0 and drag downward past row 1 & row 2
        composeRule.onNodeWithTag("checklist_row_nt_float_reorder_0", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 80L)
            repeat(12) {
                moveBy(Offset(0f, 22f))
            }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "reorderedCommitted=$reorderedCommitted edit=$editCount move=$moveCount cycle=$cycleCount toggle=$toggleCount",
            "- [x] 调色盘配色\n- [ ] 细化高光\n- [ ] 准备画纸",
            reorderedCommitted
        )
        assertEquals("Long-press row reorder must not trigger card edit", 0, editCount)
        assertEquals("Long-press row reorder must not trigger card move", 0, moveCount)
        assertEquals("Long-press row reorder must not trigger style swipe", 0, cycleCount)
        assertEquals("Long-press row reorder must not toggle checkbox", 0, toggleCount)

        // Verify updated display order
        composeRule.onNodeWithTag("checklist_item_text_nt_float_reorder_0", useUnmergedTree = true)
            .assertTextContains("调色盘配色")
    }

    @Test
    fun floatingTextNoteItem_nonInteractive_disablesChecklistLongPressReorder() {
        val note = CanvasTextNote(
            id = "nt_readonly",
            text = "- [ ] 条目一\n- [x] 条目二",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        var reorderedCommitted: String? = null
        var editCount = 0

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = false,
                        onEdit = { editCount++ },
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {},
                        onReorderListText = { reorderedCommitted = it }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("checklist_row_nt_readonly_0", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 80L)
            repeat(8) {
                moveBy(Offset(0f, 24f))
            }
            up()
        }
        composeRule.waitForIdle()

        assertNull("Non-interactive note must not commit reorder", reorderedCommitted)
        assertEquals(0, editCount)
    }

    @Test
    fun floatingTextNoteItem_preservesTapEditCheckboxToggleCardDragAndStyleSwipe() {
        val note = CanvasTextNote(
            id = "nt_compat",
            text = "- [ ] Keep tap to edit 保持点击编辑\n- [ ] Keep card drag and swipe 保持勾选与拖动",
            x = 0.15f,
            y = 0.25f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        var editCount = 0
        var moveCount = 0
        var toggledIndex: Int? = null
        var cycledDirection: Boolean? = null
        var reorderCount = 0

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = true,
                        onEdit = { editCount++ },
                        onMove = { _, _ -> moveCount++ },
                        onToggleChecklistItem = { toggledIndex = it },
                        onCycleBlockStyle = { cycledDirection = it },
                        onReorderListText = { reorderCount++ }
                    )
                }
            }
        }

        // 1. Tap checkbox toggles item
        composeRule.onNodeWithTag("checklist_toggle_nt_compat_0", useUnmergedTree = true).performClick()
        assertEquals(0, toggledIndex)
        assertEquals(0, editCount)

        // 2. Quick tap on text (outside the 48dp checkbox hit target) enters edit mode
        composeRule.onNodeWithTag("checklist_item_text_nt_compat_1", useUnmergedTree = true).performTouchInput {
            down(centerRight)
            up()
        }
        assertEquals(
            "Expected editCount=1 (toggledIndex=$toggledIndex, moveCount=$moveCount, cycledDirection=$cycledDirection, reorderCount=$reorderCount)",
            1,
            editCount
        )

        // 3. Immediate vertical drag without long-press moves the whole note card
        composeRule.onNodeWithTag("checklist_item_text_nt_compat_1", useUnmergedTree = true).performTouchInput {
            down(centerRight)
            moveBy(Offset(0f, 80f))
            up()
        }
        assertEquals(
            "Expected moveCount=1 (editCount=$editCount, toggledIndex=$toggledIndex, cycledDirection=$cycledDirection, reorderCount=$reorderCount)",
            1,
            moveCount
        )

        // 4. Fast horizontal swipe cycles block style
        composeRule.onNodeWithTag("floating_text_note_nt_compat").performTouchInput {
            swipeRight(
                startX = centerLeft.x,
                endX = centerLeft.x + 180f,
                durationMillis = 120L
            )
        }
        assertEquals(true, cycledDirection)
        assertEquals("Quick gestures must not trigger reorder", 0, reorderCount)
        assertTrue(moveCount == 1)
    }
}
