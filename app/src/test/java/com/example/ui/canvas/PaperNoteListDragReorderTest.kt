package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteEditableListRow
import com.example.data.model.NoteFontStyle
import com.example.data.model.PaperNoteLayoutSpec
import com.example.ui.LocalHudRecompositionTracker
import com.example.ui.theme.InkPaperTheme
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.TerracottaPrimary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val fgL = foreground.luminance().toDouble()
        val bgL = background.luminance().toDouble()
        val lighter = maxOf(fgL, bgL)
        val darker = minOf(fgL, bgL)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun resolveNoteReorderSurfaceStyle_adaptsDarkLightAndOpaqueNotesWithWcagAaContrast() {
        // 1. Transparent note with white ink on dark colored paper -> dark floating card
        val whiteInkStyle = resolveNoteReorderSurfaceStyle(
            bgTintArgb = 0x00000000L,
            inkColorArgb = 0xFFFFFFFFL
        )
        assertTrue("Expected dark surface for transparent note with white ink", whiteInkStyle.isDarkSurface)
        assertEquals(Color(0xF21E2026), whiteInkStyle.surfaceColor)
        val whiteContrast = contrastRatio(Color(0xFFFFFFFFL), whiteInkStyle.surfaceColor)
        assertTrue("Expected WCAG AA (>= 4.5) contrast for white ink on dark drag card, got $whiteContrast", whiteContrast >= 4.5)

        // 2. Transparent note with light warm-gray ink -> dark floating card with >= 4.5 contrast
        val lightGrayInk = 0xFFB5ABA0L
        val lightGrayStyle = resolveNoteReorderSurfaceStyle(
            bgTintArgb = 0x00000000L,
            inkColorArgb = lightGrayInk
        )
        assertTrue("Expected dark surface for light gray ink", lightGrayStyle.isDarkSurface)
        assertEquals(Color(0xF21E2026), lightGrayStyle.surfaceColor)
        val lightGrayContrast = contrastRatio(Color(lightGrayInk), lightGrayStyle.surfaceColor)
        assertTrue("Expected WCAG AA (>= 4.5) contrast for light gray ink, got $lightGrayContrast", lightGrayContrast >= 4.5)

        // 3. Transparent note with dark charcoal ink on light paper -> warm-white StudioCardSurface
        val darkInk = 0xFF1F1C19L
        val lightPaperStyle = resolveNoteReorderSurfaceStyle(
            bgTintArgb = 0x00000000L,
            inkColorArgb = darkInk
        )
        assertFalse("Expected light surface for dark charcoal ink", lightPaperStyle.isDarkSurface)
        assertEquals(StudioCardSurface.copy(alpha = 0.94f), lightPaperStyle.surfaceColor)
        assertEquals(TerracottaPrimary.copy(alpha = 0.35f), lightPaperStyle.borderColor)
        assertEquals(TerracottaPrimary, lightPaperStyle.activeHandleTint)
        val darkInkContrast = contrastRatio(Color(darkInk), lightPaperStyle.surfaceColor)
        assertTrue("Expected WCAG AA (>= 4.5) contrast for dark ink on light drag card, got $darkInkContrast", darkInkContrast >= 4.5)

        // 4. Opaque note background (alpha >= 0xB0) preserves high-opacity version of own background
        val lightOpaqueBg = 0xE6FFF8DCL
        val lightOpaqueStyle = resolveNoteReorderSurfaceStyle(
            bgTintArgb = lightOpaqueBg,
            inkColorArgb = darkInk
        )
        assertFalse(lightOpaqueStyle.isDarkSurface)
        assertEquals(Color(lightOpaqueBg).copy(alpha = 0.96f), lightOpaqueStyle.surfaceColor)

        val darkOpaqueBg = 0xE622262EL
        val darkOpaqueStyle = resolveNoteReorderSurfaceStyle(
            bgTintArgb = darkOpaqueBg,
            inkColorArgb = 0xFFFFFFFFL
        )
        assertTrue(darkOpaqueStyle.isDarkSurface)
        assertEquals(Color(darkOpaqueBg).copy(alpha = 0.96f), darkOpaqueStyle.surfaceColor)
    }

    @Test
    fun inlineEditor_dragHandle_meets48dpTouchWidthDoesNotOverlapAndDoesNotFocusAdjacentInput() {
        val initialNote = CanvasTextNote(
            id = "nt_handle_bounds",
            text = "- [ ] 第一项任务\n- [ ] 第二项任务\n- [ ] 第三项任务",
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
                    initial = initialNote,
                    defaultColorArgb = 0xFFFFFFFFL,
                    colorOptions = listOf(0xFFFFFFFFL, 0xFF1F1C19L),
                    containerWidthPx = widthPx,
                    containerHeightPx = heightPx,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _ -> },
                    onDelete = null
                )
            }
        }
        composeRule.waitForIdle()

        val bounds0 = composeRule.onNodeWithTag("inline_note_row_drag_handle_0").getUnclippedBoundsInRoot()
        val bounds1 = composeRule.onNodeWithTag("inline_note_row_drag_handle_1").getUnclippedBoundsInRoot()
        val bounds2 = composeRule.onNodeWithTag("inline_note_row_drag_handle_2").getUnclippedBoundsInRoot()

        for ((idx, b) in listOf(bounds0, bounds1, bounds2).withIndex()) {
            val w = b.right - b.left
            assertTrue("Expected drag handle $idx width >= 48.dp, got $w", w >= 47.5.dp)
        }
        assertTrue(
            "Expected row 0 handle bottom (${bounds0.bottom}) <= row 1 handle top (${bounds1.top}) without overlap",
            bounds0.bottom <= bounds1.top + 0.5.dp
        )
        assertTrue(
            "Expected row 1 handle bottom (${bounds1.bottom}) <= row 2 handle top (${bounds2.top}) without overlap",
            bounds1.bottom <= bounds2.top + 0.5.dp
        )

        // Tap near the left side of row 1's 48dp handle (adjacent to row 1 text input) -> must not focus row 1 input
        composeRule.onNodeWithTag("inline_note_row_drag_handle_1").performTouchInput {
            down(Offset(width * 0.25f, height * 0.5f))
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_1").assertIsNotFocused()
    }

    @Test
    fun inlineEditor_dragHandle_exposesCustomAccessibilityReorderActionsAndUpdatesOrder() {
        val initialNote = CanvasTextNote(
            id = "nt_inline_a11y",
            text = "- [ ] 第一项\n- [x] 第二项\n- [ ] 第三项",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        var savedText: String? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = initialNote,
                    defaultColorArgb = 0xFFFFFFFFL,
                    colorOptions = listOf(0xFFFFFFFFL),
                    containerWidthPx = widthPx,
                    containerHeightPx = heightPx,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { text, _, _, _, _, _ -> savedText = text },
                    onDelete = null
                )
            }
        }
        composeRule.waitForIdle()

        val actions0 = composeRule.onNodeWithTag("inline_note_row_drag_handle_0")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val actions1 = composeRule.onNodeWithTag("inline_note_row_drag_handle_1")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val actions2 = composeRule.onNodeWithTag("inline_note_row_drag_handle_2")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]

        assertEquals(listOf("下移一项"), actions0.map { it.label })
        assertEquals(listOf("上移一项", "下移一项"), actions1.map { it.label })
        assertEquals(listOf("上移一项"), actions2.map { it.label })

        // Move row 0 down -> [第二项, 第一项, 第三项]
        val moveDown0 = actions0.first { it.label == "下移一项" }
        composeRule.runOnIdle { assertTrue(moveDown0.action()) }
        composeRule.waitForIdle()

        // Move row 2 up -> [第二项, 第三项, 第一项]
        val updatedActions2 = composeRule.onNodeWithTag("inline_note_row_drag_handle_2")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val moveUp2 = updatedActions2.first { it.label == "上移一项" }
        composeRule.runOnIdle { assertTrue(moveUp2.action()) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals("- [x] 第二项\n- [ ] 第三项\n- [ ] 第一项", savedText)
    }

    @Test
    fun floatingChecklistAndBulletRows_exposeCustomAccessibilityReorderActionsAndCommitReorder() {
        var checklistNote by mutableStateOf(
            CanvasTextNote(
                id = "nt_float_a11y_check",
                text = "- [ ] 甲\n- [x] 乙\n- [ ] 丙",
                x = 0.12f,
                y = 0.18f,
                colorArgb = 0xFFFFFFFFL,
                backgroundTintArgb = 0x00000000L,
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.CHECKLIST.name
            )
        )
        var bulletNote by mutableStateOf(
            CanvasTextNote(
                id = "nt_float_a11y_bullet",
                text = "• 一\n• 二\n• 三",
                x = 0.12f,
                y = 0.48f,
                colorArgb = 0xFFFFFFFFL,
                backgroundTintArgb = 0x00000000L,
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.BULLET.name
            )
        )
        val readonlyNote = CanvasTextNote(
            id = "nt_float_a11y_readonly",
            text = "- [ ] 只读一\n- [ ] 只读二",
            x = 0.12f,
            y = 0.72f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = checklistNote,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = true,
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {},
                        onReorderListText = { checklistNote = checklistNote.copy(text = it) }
                    )
                    FloatingTextNoteItem(
                        note = bulletNote,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = true,
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {},
                        onReorderListText = { bulletNote = bulletNote.copy(text = it) }
                    )
                    FloatingTextNoteItem(
                        note = readonlyNote,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = false,
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {},
                        onReorderListText = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Verify checklist actions: first has 下移一项, middle has both, last has 上移一项
        val c0 = composeRule.onNodeWithTag("checklist_row_nt_float_a11y_check_0", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val c1 = composeRule.onNodeWithTag("checklist_row_nt_float_a11y_check_1", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val c2 = composeRule.onNodeWithTag("checklist_row_nt_float_a11y_check_2", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("下移一项"), c0.map { it.label })
        assertEquals(listOf("上移一项", "下移一项"), c1.map { it.label })
        assertEquals(listOf("上移一项"), c2.map { it.label })

        // Invoke 下移一项 on checklist row 0
        composeRule.runOnIdle { assertTrue(c0.first { it.label == "下移一项" }.action()) }
        composeRule.waitForIdle()
        assertEquals("- [x] 乙\n- [ ] 甲\n- [ ] 丙", checklistNote.text)

        // Verify bullet actions and invoke 上移一项 on bullet row 2
        val b0 = composeRule.onNodeWithTag("bullet_row_nt_float_a11y_bullet_0", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val b1 = composeRule.onNodeWithTag("bullet_row_nt_float_a11y_bullet_1", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val b2 = composeRule.onNodeWithTag("bullet_row_nt_float_a11y_bullet_2", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("下移一项"), b0.map { it.label })
        assertEquals(listOf("上移一项", "下移一项"), b1.map { it.label })
        assertEquals(listOf("上移一项"), b2.map { it.label })

        composeRule.runOnIdle { assertTrue(b2.first { it.label == "上移一项" }.action()) }
        composeRule.waitForIdle()
        assertEquals("• 一\n• 三\n• 二", bulletNote.text)

        // Readonly floating checklist must not expose CustomActions
        val readonlyConfig = composeRule.onNodeWithTag("checklist_row_nt_float_a11y_readonly_0", useUnmergedTree = true)
            .fetchSemanticsNode().config
        assertFalse(
            "Non-interactive floating checklist row must not expose custom reorder actions",
            readonlyConfig.contains(SemanticsActions.CustomActions)
        )
    }

    @Test
    fun floatingTextNoteItem_dragReorderAndA11y_preserveParagraphAndConsecutiveBlankLines() {
        var note by mutableStateOf(
            CanvasTextNote(
                id = "nt_float_blank_reorder",
                text = "- [ ] 第一段待办\n\n\n- [x] 第二段待办A\n- [ ] 第二段待办B",
                x = 0.12f,
                y = 0.20f,
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.CHECKLIST.name
            )
        )
        var lastCommitted: String? = null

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
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {},
                        onReorderListText = { newText ->
                            lastCommitted = newText
                            note = note.copy(text = newText)
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Blank separator rows exist and are rendered with positive height
        val blank1Bounds = composeRule.onNodeWithTag("blank_row_nt_float_blank_reorder_1", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val blank2Bounds = composeRule.onNodeWithTag("blank_row_nt_float_blank_reorder_2", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Blank row 1 must have positive height", blank1Bounds.bottom > blank1Bounds.top)
        assertTrue("Blank row 2 must have positive height", blank2Bounds.bottom > blank2Bounds.top)

        // Blank rows must not expose custom reorder actions
        val blankConfig = composeRule.onNodeWithTag("blank_row_nt_float_blank_reorder_1", useUnmergedTree = true)
            .fetchSemanticsNode().config
        assertFalse(blankConfig.contains(SemanticsActions.CustomActions))

        // Long-press drag checklist row 0 downward past the two consecutive blank lines and row 3
        composeRule.onNodeWithTag("checklist_row_nt_float_blank_reorder_0", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 80L)
            repeat(18) {
                moveBy(Offset(0f, 24f))
            }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "- [x] 第二段待办A\n\n\n- [ ] 第二段待办B\n- [ ] 第一段待办",
            lastCommitted
        )
        assertEquals(lastCommitted, note.text)

        // Accessibility move-up on the last checklist row keeps both consecutive blank lines intact
        val lastRowActions = composeRule.onNodeWithTag("checklist_row_nt_float_blank_reorder_4", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        composeRule.runOnIdle {
            assertTrue(lastRowActions.first { it.label == "上移一项" }.action())
        }
        composeRule.waitForIdle()
        assertEquals(
            "- [x] 第二段待办A\n\n\n- [ ] 第一段待办\n- [ ] 第二段待办B",
            note.text
        )
    }

    @Test
    fun inlineEditor_dragReorder_preservesParagraphBlankLines() {
        val initialNote = CanvasTextNote(
            id = "nt_inline_blank_reorder",
            text = "- [ ] 上段任务\n\n- [x] 下段任务",
            x = 0.12f,
            y = 0.20f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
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
        composeRule.waitForIdle()

        // Blank row (index 1) has no drag handle, while row 0 and row 2 do
        composeRule.onNodeWithTag("inline_note_row_drag_handle_0").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_row_drag_handle_1").assertDoesNotExist()
        composeRule.onNodeWithTag("inline_note_row_drag_handle_2").assertIsDisplayed()

        // Reorder via a11y action on row 0 (move down across blank line) and commit
        val handle0Actions = composeRule.onNodeWithTag("inline_note_row_drag_handle_0")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        composeRule.runOnIdle {
            assertTrue(handle0Actions.first { it.label == "下移一项" }.action())
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals("- [x] 下段任务\n\n- [ ] 上段任务", savedText)
    }

    @Test
    fun inlineEditor_pureBodyAndHeadingBodyNotes_enableDragReorderAndSaveUpdatedOrder() {
        val headingAndBodyNote = CanvasTextNote(
            id = "nt_heading_body_edit",
            text = "# 创意构想\n第一段正文\n第二段正文",
            x = 0.12f,
            y = 0.20f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
        )
        var savedText: String? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = headingAndBodyNote,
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
        composeRule.waitForIdle()

        // Drag handles must be displayed even when there are no checklist/bullet rows
        composeRule.onNodeWithTag("inline_note_row_drag_handle_0").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_row_drag_handle_1").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_row_drag_handle_2").assertIsDisplayed()

        // Move row 2 up via accessibility reorder action -> [# 创意构想, 第二段正文, 第一段正文]
        val handle2Actions = composeRule.onNodeWithTag("inline_note_row_drag_handle_2")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        composeRule.runOnIdle {
            assertTrue(handle2Actions.first { it.label == "上移一项" }.action())
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals("# 创意构想\n第二段正文\n第一段正文", savedText)
    }

    @Test
    fun floatingTextNoteItem_pureBodyMultiLineNote_enablesLongPressDragReorder() {
        var note by mutableStateOf(
            CanvasTextNote(
                id = "nt_float_body_reorder",
                text = "第一段纯正文\n第二段纯正文\n第三段纯正文",
                x = 0.12f,
                y = 0.22f,
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.BODY.name
            )
        )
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
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {},
                        onReorderListText = { newText ->
                            reorderedCommitted = newText
                            note = note.copy(text = newText)
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Long-press drag body row 0 downward across row 1 and row 2
        composeRule.onNodeWithTag("body_row_nt_float_body_reorder_0", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 80L)
            repeat(12) {
                moveBy(Offset(0f, 22f))
            }
            up()
        }
        composeRule.waitForIdle()

        assertEquals("第二段纯正文\n第三段纯正文\n第一段纯正文", reorderedCommitted)
    }

    @Test
    fun inlineEditor_perLineHorizontalSwipe_cyclesSwipedRowStyleLeftAndRightAndPreservesTopHandle() {
        val initialNote = CanvasTextNote(
            id = "nt_inline_row_swipe",
            text = "第一行正文\n• 第二行要点",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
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
        composeRule.waitForIdle()

        // Top style swipe handle remains available as auxiliary control
        composeRule.onNodeWithTag("inline_note_style_swipe_handle").assertIsDisplayed()

        // Fast swipe right on row 0: BODY -> HEADING
        composeRule.onNodeWithTag("inline_note_row_container_0").performTouchInput {
            swipeRight(
                startX = centerLeft.x + 8f,
                endX = centerLeft.x + 180f,
                durationMillis = 120L
            )
        }
        composeRule.waitForIdle()

        // Fast swipe left on row 1: BULLET -> HEADING (non-wrapping hierarchy)
        composeRule.onNodeWithTag("inline_note_row_container_1").performTouchInput {
            swipeLeft(
                startX = centerRight.x - 8f,
                endX = centerRight.x - 180f,
                durationMillis = 120L
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals("# 第一行正文\n# 第二行要点", savedText)
    }

    @Test
    fun inlineEditor_perLineSwipeConflictProtection_respectsSelectionCompositionTapAndLongPress() {
        // Pure guard unit assertions
        assertTrue(
            shouldTriggerInlineRowStyleSwipe(
                totalDx = 120f,
                totalDy = 10f,
                elapsedMs = 150L,
                swipeThresholdPx = 96f,
                wasConsumedByChild = false,
                hasActiveSelection = false,
                hasActiveComposition = false,
                isRowDragActive = false
            )
        )
        assertFalse(
            "Must not trigger when text has active non-empty selection",
            shouldTriggerInlineRowStyleSwipe(
                totalDx = 120f,
                totalDy = 10f,
                elapsedMs = 150L,
                swipeThresholdPx = 96f,
                wasConsumedByChild = false,
                hasActiveSelection = true,
                hasActiveComposition = false,
                isRowDragActive = false
            )
        )
        assertFalse(
            "Must not trigger during active IME composition",
            shouldTriggerInlineRowStyleSwipe(
                totalDx = 120f,
                totalDy = 10f,
                elapsedMs = 150L,
                swipeThresholdPx = 96f,
                wasConsumedByChild = false,
                hasActiveSelection = false,
                hasActiveComposition = true,
                isRowDragActive = false
            )
        )
        assertFalse(
            "Must not trigger when gesture exceeds 500ms window",
            shouldTriggerInlineRowStyleSwipe(
                totalDx = 120f,
                totalDy = 10f,
                elapsedMs = 620L,
                swipeThresholdPx = 96f,
                wasConsumedByChild = false,
                hasActiveSelection = false,
                hasActiveComposition = false,
                isRowDragActive = false
            )
        )
        assertFalse(
            "Must not trigger when vertical motion dominates",
            shouldTriggerInlineRowStyleSwipe(
                totalDx = 120f,
                totalDy = 95f,
                elapsedMs = 150L,
                swipeThresholdPx = 96f,
                wasConsumedByChild = false,
                hasActiveSelection = false,
                hasActiveComposition = false,
                isRowDragActive = false
            )
        )

        // Compose UI test: active text selection blocks horizontal swipe from cycling row style
        val initialNote = CanvasTextNote(
            id = "nt_inline_selection_guard",
            text = "选择文字时不切样式",
            x = 0.12f,
            y = 0.22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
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
        composeRule.waitForIdle()

        // Create a non-empty text selection on the input field
        composeRule.onNodeWithTag("inline_note_text_input").performTextInputSelection(TextRange(0, 4))
        composeRule.waitForIdle()

        // Horizontal swipe must be ignored while text is selected
        composeRule.onNodeWithTag("inline_note_row_container_0").performTouchInput {
            swipeRight(
                startX = centerLeft.x + 8f,
                endX = centerLeft.x + 180f,
                durationMillis = 120L
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals(NoteBlockStyle.BODY, savedStyle)
        assertEquals("选择文字时不切样式", savedText)
    }

    @Test
    fun resolveNoteRowDragDirection_respectsExactFourPxThreshold() {
        assertEquals(NoteRowDragDirection.UP, resolveNoteRowDragDirection(-12f))
        assertEquals(NoteRowDragDirection.UP, resolveNoteRowDragDirection(-4.01f))
        assertEquals(NoteRowDragDirection.NONE, resolveNoteRowDragDirection(-4f))
        assertEquals(NoteRowDragDirection.NONE, resolveNoteRowDragDirection(0f))
        assertEquals(NoteRowDragDirection.NONE, resolveNoteRowDragDirection(4f))
        assertEquals(NoteRowDragDirection.DOWN, resolveNoteRowDragDirection(4.01f))
        assertEquals(NoteRowDragDirection.DOWN, resolveNoteRowDragDirection(18f))
    }

    @Test
    fun computeNoteNonBlankRowBounds_matchesTakeDropSemanticsAcrossEdgeCases() {
        val cases = listOf(
            emptyList(),
            listOf(
                NoteEditableListRow(1L, "", false, NoteBlockStyle.BODY),
                NoteEditableListRow(2L, "   ", false, NoteBlockStyle.BODY)
            ),
            listOf(
                NoteEditableListRow(1L, "", false, NoteBlockStyle.BODY),
                NoteEditableListRow(2L, "唯一非空行", false, NoteBlockStyle.CHECKLIST),
                NoteEditableListRow(3L, "", false, NoteBlockStyle.BODY)
            ),
            listOf(
                NoteEditableListRow(1L, "", false, NoteBlockStyle.BODY),
                NoteEditableListRow(2L, "第一项", false, NoteBlockStyle.CHECKLIST),
                NoteEditableListRow(3L, "", false, NoteBlockStyle.BODY),
                NoteEditableListRow(4L, "", false, NoteBlockStyle.BODY),
                NoteEditableListRow(5L, "第二项", true, NoteBlockStyle.CHECKLIST),
                NoteEditableListRow(6L, "第三项", false, NoteBlockStyle.BULLET),
                NoteEditableListRow(7L, "", false, NoteBlockStyle.BODY)
            )
        )

        for (rows in cases) {
            val bounds = computeNoteNonBlankRowBounds(rows)
            for (rowIndex in rows.indices) {
                val expectedAbove = rows.take(rowIndex).any { !PaperNoteLayoutSpec.isBlankRow(it) }
                val expectedBelow = rows.drop(rowIndex + 1).any { !PaperNoteLayoutSpec.isBlankRow(it) }
                assertEquals(
                    "hasNonBlankAbove mismatch at index=$rowIndex for rows=$rows",
                    expectedAbove,
                    bounds.hasNonBlankAbove(rowIndex)
                )
                assertEquals(
                    "hasNonBlankBelow mismatch at index=$rowIndex for rows=$rows",
                    expectedBelow,
                    bounds.hasNonBlankBelow(rowIndex)
                )
            }
        }
    }

    @Test
    fun buildNoteRowReorderActions_usesPreloadedLabelsWithoutResourceLookup() {
        var movedUp = false
        var movedDown = false

        val none = buildNoteRowReorderActions(
            canMoveUp = false,
            canMoveDown = false,
            moveUpLabel = "上移测试",
            moveDownLabel = "下移测试",
            onMoveUp = { movedUp = true; true },
            onMoveDown = { movedDown = true; true }
        )
        assertTrue(none.isEmpty())

        val both = buildNoteRowReorderActions(
            canMoveUp = true,
            canMoveDown = true,
            moveUpLabel = "上移测试",
            moveDownLabel = "下移测试",
            onMoveUp = { movedUp = true; true },
            onMoveDown = { movedDown = true; true }
        )
        assertEquals(listOf("上移测试", "下移测试"), both.map { it.label })
        assertTrue(both[0].action())
        assertTrue(both[1].action())
        assertTrue(movedUp)
        assertTrue(movedDown)
    }

    @Test
    fun floatingTextNoteItem_32RowsVerticalDragWithoutSwap_causesZeroRowRecompositionsAndShowsInsertionIndicator() {
        val rowCount = 32
        val note = CanvasTextNote(
            id = "nt_float_32_perf",
            text = (0 until rowCount).joinToString("\n") { "- [ ] 展示态待办事项 ${it + 1}" },
            x = 0.08f,
            y = 0.05f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val recompositionCounts = LinkedHashMap<String, Int>()
        var reorderCommitted: String? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloatingTextNoteItem(
                            note = note,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            viewportState = CanvasViewportState(),
                            interactive = true,
                            onEdit = {},
                            onMove = { _, _ -> },
                            onToggleChecklistItem = {},
                            onCycleBlockStyle = {},
                            onReorderListText = { reorderCommitted = it }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Start long-press drag on row 1 so both top and bottom insertion indicators are eligible
        val row1Node = composeRule.onNodeWithTag("checklist_row_nt_float_32_perf_1", useUnmergedTree = true)
        row1Node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 80L)
            // Tiny move (1px <= 4f) to enter active drag loop without crossing direction threshold
            moveBy(Offset(0f, 1f))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_note_drag_insertion_indicator", useUnmergedTree = true)
            .assertDoesNotExist()

        val baselineItemCount = recompositionCounts["FloatingTextNoteItem"] ?: 0
        val baselineRowCounts = (1L..rowCount.toLong()).associateWith { id ->
            recompositionCounts["FloatingTextNoteRow_$id"] ?: 0
        }

        // Multiple small vertical movements downward (crossing +4f threshold, staying below row swap threshold)
        repeat(6) {
            row1Node.performTouchInput {
                moveBy(Offset(0f, 2f))
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("floating_note_drag_insertion_indicator", useUnmergedTree = true)
            .assertIsDisplayed()

        // Reverse direction upward (crossing 0f and -4f threshold, still without swapping rows)
        repeat(10) {
            row1Node.performTouchInput {
                moveBy(Offset(0f, -2f))
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("floating_note_drag_insertion_indicator", useUnmergedTree = true)
            .assertIsDisplayed()

        val itemDelta = (recompositionCounts["FloatingTextNoteItem"] ?: 0) - baselineItemCount
        val nonZeroRowDeltas = baselineRowCounts.mapNotNull { (id, before) ->
            val delta = (recompositionCounts["FloatingTextNoteRow_$id"] ?: 0) - before
            if (delta != 0) id to delta else null
        }

        assertEquals(
            "FloatingTextNoteItem must not recompose during non-swapping vertical drag frames",
            0,
            itemDelta
        )
        assertTrue(
            "Expected 0 row recompositions across all $rowCount rows during non-swapping vertical drag, got $nonZeroRowDeltas",
            nonZeroRowDeltas.isEmpty()
        )

        row1Node.performTouchInput { up() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floating_note_drag_insertion_indicator", useUnmergedTree = true)
            .assertDoesNotExist()
        assertNull("Small non-swapping drag must not commit a reorder", reorderCommitted)
    }

    @Test
    fun inlineEditor_32RowsVerticalDragWithoutSwap_causesZeroRowAndTextFieldRecompositionsAndShowsInsertionIndicator() {
        val rowCount = 32
        val initialNote = CanvasTextNote(
            id = "nt_inline_32_perf",
            text = (0 until rowCount).joinToString("\n") { "- [ ] 编辑态任务 ${it + 1}" },
            x = 0.08f,
            y = 0.05f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val recompositionCounts = LinkedHashMap<String, Int>()

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    InlineCanvasTextNoteEditor(
                        initial = initialNote,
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
        }
        composeRule.waitForIdle()

        val handle1Node = composeRule.onNodeWithTag("inline_note_row_drag_handle_1")
        handle1Node.assertIsDisplayed()

        // Cross vertical touch slop so detectVerticalDragGestures invokes onDragStart (draggingRowId = row 1, offset = 0f)
        handle1Node.performTouchInput {
            down(center)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_drag_insertion_indicator")
            .assertDoesNotExist()

        val baselineEditorCount = recompositionCounts["InlineCanvasTextNoteEditor"] ?: 0
        val baselineRowCounts = (1L..rowCount.toLong()).associateWith { id ->
            recompositionCounts["InlineNoteEditorRow_$id"] ?: 0
        }

        // Multiple small vertical movements downward (crossing +4f threshold without triggering a swap)
        repeat(6) {
            handle1Node.performTouchInput {
                moveBy(Offset(0f, 2f))
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("inline_note_drag_insertion_indicator")
            .assertIsDisplayed()

        // Reverse direction upward (crossing 0f and -4f threshold without triggering a swap)
        repeat(10) {
            handle1Node.performTouchInput {
                moveBy(Offset(0f, -2f))
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("inline_note_drag_insertion_indicator")
            .assertIsDisplayed()

        val editorDelta = (recompositionCounts["InlineCanvasTextNoteEditor"] ?: 0) - baselineEditorCount
        val nonZeroRowDeltas = baselineRowCounts.mapNotNull { (id, before) ->
            val delta = (recompositionCounts["InlineNoteEditorRow_$id"] ?: 0) - before
            if (delta != 0) id to delta else null
        }

        assertEquals(
            "InlineCanvasTextNoteEditor must not recompose during non-swapping vertical drag frames",
            0,
            editorDelta
        )
        assertTrue(
            "Expected 0 row/BasicTextField recompositions across all $rowCount rows during non-swapping vertical drag, got $nonZeroRowDeltas",
            nonZeroRowDeltas.isEmpty()
        )

        handle1Node.performTouchInput { up() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_drag_insertion_indicator")
            .assertDoesNotExist()
    }
}
