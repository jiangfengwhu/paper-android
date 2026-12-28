package com.example.ui.canvas

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteFormatter
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class FloatingNoteInteractionPassThroughTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldAllowFloatingNoteInteraction_returnsFalseForEverySpecialCanvasMode() {
        fun compute(
            isEyedropperActive: Boolean = false,
            isQuickEyedropperActive: Boolean = false,
            isLoupeActive: Boolean = false,
            activeTool: BrushTool = BrushTool.FOUNTAIN_PEN,
            hasLassoSelection: Boolean = false,
            isPhotoEditMode: Boolean = false,
            isRewindActive: Boolean = false,
            isViewportTransforming: Boolean = false,
            isDrawingActive: Boolean = false
        ): Boolean = shouldAllowFloatingNoteInteraction(
            isEyedropperActive = isEyedropperActive,
            isQuickEyedropperActive = isQuickEyedropperActive,
            isLoupeActive = isLoupeActive,
            activeTool = activeTool,
            hasLassoSelection = hasLassoSelection,
            isPhotoEditMode = isPhotoEditMode,
            isRewindActive = isRewindActive,
            isViewportTransforming = isViewportTransforming,
            isDrawingActive = isDrawingActive
        )

        // Default normal canvas state allows note interaction
        assertTrue(compute())

        // Non-lasso brush tools allow note interaction when idle
        BrushTool.entries
            .filter { it != BrushTool.CUT_LASSO }
            .forEach { tool ->
                assertTrue("Tool $tool should allow floating note interaction when idle", compute(activeTool = tool))
            }

        // Every special canvas mode disables floating note interaction
        assertFalse(compute(isEyedropperActive = true))
        assertFalse(compute(isQuickEyedropperActive = true))
        assertFalse(compute(isLoupeActive = true))
        assertFalse(compute(activeTool = BrushTool.CUT_LASSO))
        assertFalse(compute(hasLassoSelection = true))
        assertFalse(compute(isPhotoEditMode = true))
        assertFalse(compute(isRewindActive = true))
        assertFalse(compute(isViewportTransforming = true))
        assertFalse(compute(isDrawingActive = true))
    }

    @Test
    fun floatingTextNoteItem_interactiveTrue_handlesTapDragSwipeAndChecklistToggle() {
        val bodyNote = CanvasTextNote(
            id = "nt_body",
            text = "常规便签交互测试",
            x = 0.15f,
            y = 0.20f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val checklistNote = CanvasTextNote(
            id = "nt_interactive",
            text = "- [ ] 购买水彩画纸\n- [x] 整理灵感草图",
            x = 0.15f,
            y = 0.45f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        var editCount = 0
        var moveCount = 0
        var lastMovedPos: Pair<Float, Float>? = null
        var toggledLine: Int? = null
        var cycledDirection: Boolean? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = bodyNote,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = true,
                        onEdit = { editCount++ },
                        onMove = { nx, ny ->
                            moveCount++
                            lastMovedPos = nx to ny
                        },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = { forward -> cycledDirection = forward }
                    )
                    FloatingTextNoteItem(
                        note = checklistNote,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = true,
                        onEdit = { editCount++ },
                        onMove = { _, _ -> },
                        onToggleChecklistItem = { lineIdx -> toggledLine = lineIdx },
                        onCycleBlockStyle = {}
                    )
                }
            }
        }

        // Checklist toggle has 48dp hit target and ToggleableState semantics
        val toggleNode = composeRule.onNodeWithTag("checklist_toggle_nt_interactive_0", useUnmergedTree = true)
        toggleNode.assertIsDisplayed()
        toggleNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        val toggleBounds = toggleNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Checklist toggle hit target width should be at least 48dp, was ${toggleBounds.right - toggleBounds.left}",
            (toggleBounds.right - toggleBounds.left) >= 47.dp
        )
        assertTrue(
            "Checklist toggle hit target height should be at least 48dp, was ${toggleBounds.bottom - toggleBounds.top}",
            (toggleBounds.bottom - toggleBounds.top) >= 47.dp
        )

        // Tap checklist circle toggles checklist item without triggering note edit
        toggleNode.performClick()
        assertEquals(0, toggledLine)
        assertEquals(0, editCount)

        // Tap body note triggers onEdit
        composeRule.onNodeWithTag("floating_text_note_nt_body").performClick()
        assertEquals(1, editCount)

        // Vertical drag on body note triggers onMove
        composeRule.onNodeWithTag("floating_text_note_nt_body").performTouchInput {
            down(center)
            moveBy(Offset(0f, 80f))
            up()
        }
        assertEquals(1, moveCount)
        assertTrue("Expected moved Y > initial Y", (lastMovedPos?.second ?: 0f) > bodyNote.y)

        // Fast horizontal swipe triggers onCycleBlockStyle
        composeRule.onNodeWithTag("floating_text_note_nt_body").performTouchInput {
            swipeRight(
                startX = centerLeft.x,
                endX = centerLeft.x + 180f,
                durationMillis = 120L
            )
        }
        assertEquals(true, cycledDirection)
    }

    @Test
    fun floatingTextNoteItem_interactiveFalse_passesTouchThroughToUnderlyingLayerAndDisablesChecklistSemantics() {
        val checklistNote = CanvasTextNote(
            id = "nt_passthrough",
            text = "- [ ] 吸管取色透传测试\n- [x] 已完成项",
            x = 0.15f,
            y = 0.25f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        var editCount = 0
        var moveCount = 0
        var toggleCount = 0
        var cycleCount = 0
        var underlyingDownCount = 0
        var underlyingMaxDragDistance = 0f

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 411.dp.toPx() }
            val heightPx = with(density) { 891.dp.toPx() }
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Underlying canvas surface receiving pass-through touches
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    underlyingDownCount++
                                    val start = down.position
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        val dist = hypot(change.position.x - start.x, change.position.y - start.y)
                                        if (dist > underlyingMaxDragDistance) {
                                            underlyingMaxDragDistance = dist
                                        }
                                        if (!change.pressed) break
                                    }
                                }
                            }
                            .testTag("underlying_canvas_receiver")
                    )

                    FloatingTextNoteItem(
                        note = checklistNote,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        viewportState = CanvasViewportState(),
                        interactive = false,
                        onEdit = { editCount++ },
                        onMove = { _, _ -> moveCount++ },
                        onToggleChecklistItem = { toggleCount++ },
                        onCycleBlockStyle = { cycleCount++ }
                    )
                }
            }
        }

        // Visual note and checklist circle stay visible, but toggleable control & semantics are absent
        composeRule.onNodeWithTag("floating_text_note_nt_passthrough").assertIsDisplayed()
        composeRule.onNodeWithTag("checklist_toggle_nt_passthrough_0", useUnmergedTree = true).assertDoesNotExist()
        val visualCircle = composeRule.onNodeWithTag("checklist_visual_circle_nt_passthrough_0", useUnmergedTree = true)
        visualCircle.assertIsDisplayed()
        visualCircle.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        visualCircle.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))

        // Tap on the visual checklist circle passes straight through to underlying canvas
        visualCircle.performTouchInput { click(center) }
        assertEquals(0, toggleCount)
        assertEquals(0, editCount)
        assertEquals("Underlying layer should receive checklist circle tap", 1, underlyingDownCount)

        // Tap on note body passes straight through to underlying canvas
        composeRule.onNodeWithTag("floating_text_note_nt_passthrough").performTouchInput { click(center) }
        assertEquals(0, editCount)
        assertEquals("Underlying layer should receive note body tap", 2, underlyingDownCount)

        // Drag over note passes straight through to underlying canvas
        composeRule.onNodeWithTag("floating_text_note_nt_passthrough").performTouchInput {
            down(center)
            moveBy(Offset(90f, 60f))
            up()
        }
        assertEquals(0, moveCount)
        assertEquals(0, cycleCount)
        assertEquals(3, underlyingDownCount)
        assertTrue(
            "Underlying layer should receive full drag distance, got $underlyingMaxDragDistance",
            underlyingMaxDragDistance > 50f
        )
    }

    @Test
    fun floatingTextNoteItem_switchingInteractiveToFalse_resetsDragPreviewOffset() {
        val note = CanvasTextNote(
            id = "nt_drag_reset",
            text = "拖动预览重置测试",
            x = 0.2f,
            y = 0.3f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
        )
        var interactive by mutableStateOf(true)
        var editCount = 0
        var moveCount = 0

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
                        interactive = interactive,
                        onEdit = { editCount++ },
                        onMove = { _, _ -> moveCount++ },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {}
                    )
                }
            }
        }

        val noteNode = composeRule.onNodeWithTag("floating_text_note_nt_drag_reset")
        val initialBounds = noteNode.getUnclippedBoundsInRoot()

        // Start dragging without lifting so dragPreviewDx / dragPreviewDy become non-zero
        noteNode.performTouchInput {
            down(center)
            moveBy(Offset(60f, 80f))
        }
        composeRule.waitForIdle()
        val draggedBounds = noteNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Note should visually shift while dragging",
            (draggedBounds.top - initialBounds.top) > 10.dp
        )

        // Flip interactive to false mid-drag -> drag preview offset must reset cleanly
        interactive = false
        composeRule.waitForIdle()
        val resetBounds = noteNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Note X position should reset to initial after interactive becomes false (initial=${initialBounds.left}, reset=${resetBounds.left})",
            abs((resetBounds.left - initialBounds.left).value) < 1.5f
        )
        assertTrue(
            "Note Y position should reset to initial after interactive becomes false (initial=${initialBounds.top}, reset=${resetBounds.top})",
            abs((resetBounds.top - initialBounds.top).value) < 1.5f
        )
        assertEquals(0, moveCount)

        // Release pointer and restore interactive -> note stays at initial position and accepts tap again
        noteNode.performTouchInput { cancel() }
        interactive = true
        composeRule.waitForIdle()
        val restoredBounds = noteNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Note Y position should remain reset when interactive returns to true",
            abs((restoredBounds.top - initialBounds.top).value) < 1.5f
        )
        noteNode.performClick()
        assertEquals(1, editCount)
    }

    @Test
    fun canvasScreen_specialModesDisableNoteAndChecklistInteractionAndRestoreOnExit() {
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "body_mode",
                        text = "页面标题便签",
                        x = 0.16f,
                        y = 0.22f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.BODY.name
                    ),
                    CanvasTextNote(
                        id = "todo_mode",
                        text = "- [ ] 检查吸管透传\n- [x] 保持视觉显示",
                        x = 0.16f,
                        y = 0.42f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    )
                )
            )
        )
        var toolState by mutableStateOf(CanvasToolState())
        var toggleCount = 0
        var pickedColorCount = 0

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { pickedColorCount++ },
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { toolState = toolState.copy(isDrawingActive = it) },
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = { toolState = toolState.copy(selectedLassoStrokeIds = it) },
                    onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> },
                    onDuplicateLasso = {},
                    onDeleteLasso = {},
                    onTogglePalmRejection = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageBackgroundTint = {},
                    onAddCollagePhoto = {},
                    onUpdateCollagePhoto = {},
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> },
                    onToggleChecklistItem = { noteId, lineIdx ->
                        toggleCount++
                        content = content.copy(
                            notes = content.notes.map { n ->
                                if (n.id == noteId) {
                                    n.copy(text = PaperNoteFormatter.toggleChecklistItem(n.text, lineIdx))
                                } else {
                                    n
                                }
                            }
                        )
                    }
                )
            }
        }

        // 1. Activate Eyedropper -> note stays visible, toggleable is gone, tap on visual circle passes through to DrawingSurfaceView to pick color
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("canvas_eyedropper_button").performClick()
        composeRule.onNodeWithTag("eyedropper_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_text_note_todo_mode").assertIsDisplayed()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("checklist_visual_circle_todo_mode_0", useUnmergedTree = true)
            .assertIsDisplayed()
            .performTouchInput { click(center) }
        assertEquals("Checklist must not toggle while eyedropper is active", 0, toggleCount)
        assertEquals("Touch over checklist circle should pass through to DrawingSurfaceView eyedropper", 1, pickedColorCount)
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()

        // Re-activate Eyedropper -> tap on body note also passes through to DrawingSurfaceView without opening editor
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("canvas_eyedropper_button").performClick()
        composeRule.onNodeWithTag("eyedropper_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_text_note_body_mode")
            .performTouchInput { click(center) }
        assertEquals("Touch over body note should pass through to DrawingSurfaceView eyedropper", 2, pickedColorCount)
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()

        // 2. After eyedropper finishes -> checklist toggle immediately works again
        composeRule.onNodeWithTag("eyedropper_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, toggleCount)

        // 3. Activate Loupe -> note interaction disabled
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").performClick()
        composeRule.onNodeWithTag("canvas_loupe_controls").assertIsDisplayed()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("floating_text_note_todo_mode").performTouchInput { click(center) }
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("loupe_close_button").performClick()

        // 4. Select CUT_LASSO tool -> note interaction disabled
        toolState = toolState.copy(activeTool = BrushTool.CUT_LASSO)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("floating_text_note_todo_mode").performTouchInput { click(center) }
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()

        // 5. Non-empty lasso selection (even with another tool) -> note interaction disabled
        toolState = toolState.copy(
            activeTool = BrushTool.FOUNTAIN_PEN,
            selectedLassoStrokeIds = setOf("stroke_1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("floating_text_note_todo_mode").performTouchInput { click(center) }
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()

        // 6. Active drawing -> note interaction disabled
        toolState = toolState.copy(
            selectedLassoStrokeIds = emptySet(),
            isDrawingActive = true
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("floating_text_note_todo_mode").performTouchInput { click(center) }
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()

        // 7. Return to idle normal mode -> tapping body note immediately opens inline editor
        toolState = toolState.copy(isDrawingActive = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checklist_toggle_todo_mode_0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("floating_text_note_body_mode").performClick()
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
    }
}
