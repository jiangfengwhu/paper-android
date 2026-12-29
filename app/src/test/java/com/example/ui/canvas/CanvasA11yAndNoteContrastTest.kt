package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperTemplate
import com.example.ui.CanvasToolState
import com.example.ui.components.StudioSettingsSheet
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasA11yAndNoteContrastTest {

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
    fun canvasTopBar_buttonsAndLoupeClose_meet48dpTouchTarget() {
        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 3",
                    content = PageContent(),
                    toolState = CanvasToolState(trayExpanded = false),
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = true,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = {},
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
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Open loupe so loupe_close_button is displayed
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("loupe_close_button").assertIsDisplayed()

        for (tag in listOf(
            "canvas_back_button",
            "canvas_loupe_toggle_button",
            "canvas_undo_button",
            "canvas_redo_button",
            "loupe_close_button"
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            val height = bounds.bottom - bounds.top
            assertTrue("Expected $tag width >= 48.dp, got $width", width >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got $height", height >= 47.5.dp)
        }
    }

    @Test
    fun floatingChecklistNote_checkboxesHave48dpTargetRoleCheckboxToggleableStateAndFullDescriptions() {
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "todo_a11y",
                        text = "- [ ] 买水彩颜料\n- [x] 整理速写本",
                        x = 0.14f,
                        y = 0.24f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    )
                )
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(trayExpanded = false),
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = {},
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
                    onToggleChecklistItem = { noteId, lineIndex ->
                        content = content.copy(
                            notes = content.notes.map { note ->
                                if (note.id == noteId) {
                                    note.copy(text = PaperNoteFormatter.toggleChecklistItem(note.text, lineIndex))
                                } else {
                                    note
                                }
                            }
                        )
                    },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        val item0 = composeRule.onNodeWithTag("checklist_toggle_todo_a11y_0", useUnmergedTree = true)
        val item1 = composeRule.onNodeWithTag("checklist_toggle_todo_a11y_1", useUnmergedTree = true)

        // Verify >= 48dp touch target
        val b0 = item0.getUnclippedBoundsInRoot()
        assertTrue("Expected checkbox 0 width >= 48.dp, got ${b0.right - b0.left}", (b0.right - b0.left) >= 47.5.dp)
        assertTrue("Expected checkbox 0 height >= 48.dp, got ${b0.bottom - b0.top}", (b0.bottom - b0.top) >= 47.5.dp)

        // Verify Role.Checkbox, ToggleableState, and full Chinese contentDescription in both states
        item0.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        item0.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        item0.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("未完成：买水彩颜料")))

        item1.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        item1.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        item1.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("已完成：整理速写本")))

        // Toggle item 0 -> transitions to checked state and updated description
        item0.performClick()
        composeRule.waitForIdle()
        item0.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        item0.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("已完成：买水彩颜料")))
    }

    @Test
    fun physicalToolTray_iconButtonsHave48dpTargetAndSwatchesHaveSelectedAndDistinctDescriptions() {
        val group0 = PaletteCatalog.curatedGroups[0]
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = true,
                activePaletteIndex = 0,
                activeColorArgb = group0.colors[2]
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/4",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                    onOpenColorMixer = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onPickPhoto = {},
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageTint = {}
                )
            }
        }

        // Open color drawer so palette strip and small icon buttons are displayed
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Verify small icon buttons in color strip have >= 48dp touch target
        for (tag in listOf(
            "open_physical_mixer_button",
            "canvas_eyedropper_button",
            "palette_groups_more_button"
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            val height = bounds.bottom - bounds.top
            assertTrue("Expected $tag width >= 48.dp, got $width", width >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got $height", height >= 47.5.dp)
        }

        // Verify curated palette swatches have selected state and distinct descriptive Chinese labels
        val descriptions = mutableListOf<String>()
        group0.colors.forEachIndexed { idx, argb ->
            val node = composeRule.onNodeWithTag("palette_swatch_0_$idx")
            val expectedSelected = (idx == 2)
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, expectedSelected))
            val cdList = node.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
            assertEquals(1, cdList.size)
            val cd = cdList.first()
            assertTrue("Description should contain group name '${group0.name}', got: $cd", cd.contains(group0.name))
            assertTrue("Description should contain 1-based slot '第${idx + 1}色', got: $cd", cd.contains("第${idx + 1}色"))
            val expectedHex = String.format("#%06X", (argb and 0xFFFFFFL).toInt())
            assertTrue("Description should contain hex $expectedHex, got: $cd", cd.contains(expectedHex))
            assertFalse("Description must not be generic '选择颜色'", cd == "选择颜色")
            descriptions.add(cd)
        }
        assertEquals("All 8 swatches must have distinct descriptions", group0.colors.size, descriptions.distinct().size)

        // Verify custom swatch description appends "长按编辑"
        val customDesc = formatPaletteSwatchContentDescription(
            groupTitle = "自定义色卡 1",
            slotIndex = 0,
            argb = 0xFFD45D44L,
            isCustom = true
        )
        assertEquals("自定义色卡 1 第1色 #D45D44，长按编辑", customDesc)
    }

    @Test
    fun studioSettingsSheet_settingSwitchRow_mergesWholeRowWithSwitchRoleAndTogglesOnRowClick() {
        var settings by mutableStateOf(
            StudioSettings(
                palmRejectionEnabled = false,
                rewindGestureEnabled = true
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                StudioSettingsSheet(
                    settings = settings,
                    onTogglePalmRejection = { settings = settings.copy(palmRejectionEnabled = it) },
                    onToggleRewind = { settings = settings.copy(rewindGestureEnabled = it) },
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }

        val palmRow = composeRule.onNodeWithText("手写笔防误触模式")
        palmRow.assertIsDisplayed()
        palmRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        palmRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        // Clicking the whole row toggles the switch
        palmRow.performClick()
        composeRule.waitForIdle()
        assertTrue("Expected palmRejectionEnabled to become true after row click", settings.palmRejectionEnabled)
        palmRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Verify rewind row is also a merged Switch node starting in On state
        val rewindRow = composeRule.onNodeWithText("双指画圈时光倒流")
        rewindRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        rewindRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Ensure no duplicate unmerged Switch nodes exist without text
        val switchNodes = composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        ).fetchSemanticsNodes()
        assertEquals("Expected exactly 4 merged setting switch rows", 4, switchNodes.size)
        switchNodes.forEach { node ->
            val texts = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
            assertTrue("Each Switch node should merge its row label text", texts.isNotEmpty())
        }
    }

    @Test
    fun darkColoredPages_defaultToHighContrastLightInkAndEditorExposesPureWhiteIvoryCharcoalAndFavorites() {
        val customFavorite = 0xFF2E8B57L
        val options = resolveNoteTextColorOptions(
            activePaletteIndex = 0,
            activeColorArgb = 0xFF1E1E22L,
            favoriteColors = listOf(customFavorite)
        )
        assertTrue("Note color options must include pure white #FFFFFF", options.contains(0xFFFFFFFFL))
        assertTrue("Note color options must include ivory #FAF6F0", options.contains(0xFFFAF6F0L))
        assertTrue("Note color options must include deep charcoal #1E1E22", options.contains(0xFF1E1E22L))
        assertTrue("Note color options must include favorite colors", options.contains(customFavorite))

        // Dark crimson, deep navy, and sea salt blue pages should default to pure white ink
        val darkCrimson = 0xFFC9262FL.toInt()
        val deepNavy = 0xFF1D3557L.toInt()
        val seaSaltBlue = 0xFF4783C9L.toInt()
        val lightPaper = 0xFFFCFCFAL.toInt()

        assertEquals(0xFFFFFFFFL, resolveHighContrastNoteInkColor(darkCrimson))
        assertEquals(0xFFFFFFFFL, resolveHighContrastNoteInkColor(deepNavy))
        assertEquals(0xFFFFFFFFL, resolveHighContrastNoteInkColor(seaSaltBlue))
        assertEquals(0xFF1E1E22L, resolveHighContrastNoteInkColor(lightPaper))

        assertEquals(0xFFFFFFFFL, resolveDefaultNoteTextColor(0xFF1E1E22L, darkCrimson))
        assertEquals(0xFFFFFFFFL, resolveDefaultNoteTextColor(0xFF1E1E22L, deepNavy))
        assertEquals(0xFFFFFFFFL, resolveDefaultNoteTextColor(0xFF1E1E22L, seaSaltBlue))
        assertEquals(0xFF1E1E22L, resolveDefaultNoteTextColor(0xFFFFFFFFL, lightPaper))

        // End-to-end UI check: creating a new note on a deep blue page defaults to white ink and allows picking #FFFFFF
        var savedColor: Long? = null
        composeRule.setContent {
            InkPaperTheme {
                TextNoteEditorBody(
                    initial = null,
                    defaultColorArgb = resolveDefaultNoteTextColor(0xFF1E1E22L, deepNavy),
                    colorOptions = options,
                    onDismiss = {},
                    onSave = { _, _, colorArgb, _, _, _ -> savedColor = colorArgb },
                    onDelete = null
                )
            }
        }

        // Pure white swatch should be present with selected = true and readable description
        val whiteSwatch = composeRule.onNodeWithTag("note_editor_color_ffffffff")
        whiteSwatch.assertIsDisplayed()
        whiteSwatch.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        whiteSwatch.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("纯白 #FFFFFF")))

        // Ivory white swatch should also be present and selectable
        val ivorySwatch = composeRule.onNodeWithTag("note_editor_color_fffaf6f0")
        ivorySwatch.assertIsDisplayed()
        ivorySwatch.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("象牙白 #FAF6F0")))

        composeRule.onNodeWithTag("note_text_input").performTextInput("深蓝彩页上的白色便签")
        composeRule.onNodeWithTag("note_save_button").performClick()
        assertNotNull(savedColor)
        assertEquals("New note on deep navy page should save with pure white high-contrast ink", 0xFFFFFFFFL, savedColor)
    }

    @Test
    fun lassoDeleteButton_updatesContentDescriptionForStrokesPhotosAndMixedSelection() {
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = false,
                selectedLassoStrokeIds = setOf("stroke-1"),
                selectedLassoPhotoIds = emptySet()
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 3",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { false },
                    onRedo = { false },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = {},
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
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Strokes only -> "删除所选笔迹"
        composeRule.onNodeWithTag("lasso_delete_button")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("删除所选笔迹")))

        // Photos only -> "删除所选照片"
        toolState = toolState.copy(
            selectedLassoStrokeIds = emptySet(),
            selectedLassoPhotoIds = setOf("photo-1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lasso_delete_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("删除所选照片")))

        // Mixed strokes + photos -> "删除所选内容"
        toolState = toolState.copy(
            selectedLassoStrokeIds = setOf("stroke-1"),
            selectedLassoPhotoIds = setOf("photo-1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lasso_delete_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("删除所选内容")))
    }
}
