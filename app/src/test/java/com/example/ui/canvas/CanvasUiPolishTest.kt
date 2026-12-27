package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasUiPolishTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun physicalToolTray_selectsToolsAndTogglesDrawers() {
        var toolState by mutableStateOf(CanvasToolState())
        var mixerOpened = false
        var appliedTemplate: PaperTemplate? = null
        var photoPicked = false

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = appliedTemplate ?: PaperTemplate.PURE_WHITE,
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
                    onOpenColorMixer = { mixerOpened = true },
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onPickPhoto = { photoPicked = true },
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = {},
                    onApplyTemplate = { tmpl, _ -> appliedTemplate = tmpl },
                    onToggleGrain = {},
                    onSetPageTint = {}
                )
            }
        }

        // Select Pencil and Cut Scissors
        composeRule.onNodeWithTag("tool_pencil").performScrollTo().performClick()
        assertEquals(BrushTool.PENCIL, toolState.activeTool)

        composeRule.onNodeWithTag("tool_cut_scissors").performScrollTo().performClick()
        assertEquals(BrushTool.CUT_LASSO, toolState.activeTool)

        // Tap circular Color Well directly (pinned right) -> reveals Color Swatch drawer -> tap '+' to open Color Mixer
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed().performClick()
        assertTrue("Expected Color Mixer callback to fire", mixerOpened)

        // Tap Photo button directly (pinned right) -> reveals Photo & Studio drawer -> tap Import Photo
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_pick_photo").performScrollTo().assertIsDisplayed().performClick()
        assertTrue("Expected Pick Photo callback to fire", photoPicked)

        // Tap Template button directly (pinned right) -> reveals Paper Template drawer -> select DOT_GRID
        composeRule.onNodeWithTag("canvas_template_drawer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("template_card_DOT_GRID").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(PaperTemplate.DOT_GRID, appliedTemplate)

        // Collapse and reveal tray
        composeRule.onNodeWithTag("hide_tray_handle").performClick()
        assertFalse(toolState.trayExpanded)
        composeRule.onNodeWithTag("show_tray_button").assertIsDisplayed().performClick()
        assertTrue(toolState.trayExpanded)
    }

    @Test
    fun colorMixerDialog_appliesAndSavesFavoriteColor() {
        var appliedColor: Long? = null
        var savedFavorite: Long? = null
        var dismissed = false

        composeRule.setContent {
            InkPaperTheme {
                ColorMixerDialog(
                    initialColorArgb = PaletteCatalog.curatedGroups[0].colors[0],
                    onDismiss = { dismissed = true },
                    onApplyColor = { appliedColor = it },
                    onSaveFavorite = { savedFavorite = it }
                )
            }
        }

        composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_save_favorite_button").performClick()
        assertTrue("Expected favorite color to be saved", savedFavorite != null)

        composeRule.onNodeWithTag("mixer_apply_button").performClick()
        assertTrue("Expected mixed color to be applied", appliedColor != null)
        assertTrue("Expected dialog to dismiss after apply", dismissed)
    }

    @Test
    fun canvasScreen_topCornerControlsFadeAndDisableWhileDrawing() {
        var toolState by mutableStateOf(CanvasToolState(isDrawingActive = false))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/4",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {},
                    onRedo = {},
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { toolState = toolState.copy(isDrawingActive = it) },
                    onSetColorMixerVisible = { toolState = toolState.copy(showColorMixer = it) },
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = {},
                    onLassoTransformCommitted = { _, _, _, _, _, _, _ -> },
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

        composeRule.onNodeWithTag("canvas_back_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("canvas_undo_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("canvas_redo_button").assertIsDisplayed().assertIsNotEnabled()

        // Open Color Palette drawer directly without scrolling and verify '+' button is visible
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed()

        // Open Paper Template drawer directly without scrolling and verify template tile is visible
        composeRule.onNodeWithTag("canvas_template_drawer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("template_card_PURE_WHITE").performScrollTo().assertIsDisplayed()

        // While drawing, top corner chrome disables cleanly while fading out
        toolState = toolState.copy(isDrawingActive = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_back_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_undo_button").assertIsNotEnabled()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
    fun physicalToolTray_narrow360dp_rightControlsImmediatelyDisplayedAndClickableWithoutScroll() {
        var toolState by mutableStateOf(CanvasToolState())
        var mixerOpened = false
        var photoPicked = false
        var appliedTemplate: PaperTemplate? = null

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = appliedTemplate ?: PaperTemplate.PURE_WHITE,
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
                    onOpenColorMixer = { mixerOpened = true },
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onPickPhoto = { photoPicked = true },
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = {},
                    onApplyTemplate = { tmpl, _ -> appliedTemplate = tmpl },
                    onToggleGrain = {},
                    onSetPageTint = {}
                )
            }
        }

        // Right-side utility buttons must be immediately displayed on 360dp screen without performScrollTo()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_template_drawer_button").assertIsDisplayed()

        // Initially at scroll offset 0 on narrow screen: right edge fade is shown, left edge fade is hidden
        composeRule.onNodeWithTag("tool_tray_scroll_fade_end").assertIsDisplayed()
        composeRule.onNodeWithTag("tool_tray_scroll_fade_start").assertDoesNotExist()

        // Directly tap all three right-side pinned controls without performScrollTo()
        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed().performClick()
        assertTrue("Expected Color Mixer callback to fire on 360dp screen", mixerOpened)

        composeRule.onNodeWithTag("canvas_add_photo_button").performClick()
        composeRule.onNodeWithTag("drawer_pick_photo").performScrollTo().assertIsDisplayed().performClick()
        assertTrue("Expected Pick Photo callback to fire on 360dp screen", photoPicked)

        composeRule.onNodeWithTag("canvas_template_drawer_button").performClick()
        composeRule.onNodeWithTag("template_card_DOT_GRID").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(PaperTemplate.DOT_GRID, appliedTemplate)

        // Scrolling brush strip to the rightmost tool (SMUDGE) works and keeps pinned right controls visible
        composeRule.onNodeWithTag("tool_smudge").performScrollTo().performClick()
        assertEquals(BrushTool.SMUDGE, toolState.activeTool)
        composeRule.onNodeWithTag("tool_tray_scroll_fade_start").assertIsDisplayed()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_template_drawer_button").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w840dp-h600dp-xxhdpi")
    fun physicalToolTray_wideScreen_noScrollFadesAndAllControlsVisible() {
        var toolState by mutableStateOf(CanvasToolState())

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

        // On wide tablet screen (>= 640dp), all brushes and right controls fit without overflow or fade masks
        composeRule.onNodeWithTag("tool_eraser_smudge").assertIsDisplayed()
        composeRule.onNodeWithTag("tool_smudge").assertIsDisplayed()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_template_drawer_button").assertIsDisplayed()
        composeRule.onNodeWithTag("tool_tray_scroll_fade_start").assertDoesNotExist()
        composeRule.onNodeWithTag("tool_tray_scroll_fade_end").assertDoesNotExist()
    }
}
