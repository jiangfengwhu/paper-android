package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
        composeRule.onNodeWithTag("physical_tool_tray_bar").performTouchInput {
            val start = Offset(centerX, top + 6.dp.toPx())
            swipeDown(
                startY = start.y,
                endY = start.y + 84.dp.toPx(),
                durationMillis = 180
            )
        }
        composeRule.waitForIdle()
        assertFalse(toolState.trayExpanded)
        composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(toolState.trayExpanded)
    }

    @Test
    fun inlineColorMixer_startsPureWithoutContamination_savesWithoutClosing() {
        val initialColor = 0xFF2D6A4FL
        var liveColor: Long? = null
        var savedFavorite: Long? = null
        var closed = false

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = initialColor,
                    favoriteColors = emptyList(),
                    onColorChanged = { liveColor = it },
                    onSaveFavorite = { savedFavorite = it },
                    onClose = { closed = true }
                )
            }
        }

        composeRule.onNodeWithTag("inline_color_mixer_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed()
        // Pure initial state: no visual hex readout pill, bowl semantics retain exact initialColor
        composeRule.onNodeWithTag("mixer_readout_text").assertDoesNotExist()
        val bowlState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(bowlState.contains("#2D6A4F"))
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        assertEquals("Expected no spurious color change on initial open", null, liveColor)

        // Saving favorite must save the exact pure color and NOT force-close the mixer
        composeRule.onNodeWithTag("mixer_save_favorite_button").performClick()
        assertEquals(initialColor, savedFavorite)
        assertFalse("Saving favorite should not close inline color mixer", closed)

        // Collapse button closes the inline mixer explicitly
        composeRule.onNodeWithTag("mixer_close_button").performClick()
        assertTrue("Expected inline mixer to close when tapping collapse button", closed)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
    fun canvasScreen_inlineColorMixer_expandsNonModallyWithCompactHeight() {
        val initialColor = 0xFF355C7DL
        var toolState by mutableStateOf(CanvasToolState(activeColorArgb = initialColor))
        var settings by mutableStateOf(StudioSettings(favoriteColors = listOf(0xFFD94E4EL)))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/4",
                    content = PageContent(),
                    toolState = toolState,
                    settings = settings,
                    canUndo = true,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { toolState = toolState.copy(isDrawingActive = it) },
                    onSetColorMixerVisible = { toolState = toolState.copy(showColorMixer = it) },
                    onSaveFavoriteColor = { argb ->
                        settings = settings.copy(favoriteColors = (listOf(argb) + settings.favoriteColors).distinct())
                    },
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

        // Open color drawer -> tap '+' to expand inline color mixer in place
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(toolState.showColorMixer)
        composeRule.onNodeWithTag("inline_color_mixer_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_readout_text").assertDoesNotExist()
        val expandedBowlState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(expandedBowlState.contains("#355C7D"))

        // Non-modal check: canvas surface and top-bar controls stay visible & interactive
        composeRule.onNodeWithTag("drawing_canvas_surface").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_back_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("canvas_undo_button").assertIsDisplayed().assertIsEnabled()

        // Compact height guard on 360dp phone: bowl diameter 148dp..172dp and upper canvas unobstructed
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact bowl width in 148dp..172dp, got ${bowlBounds.width}",
            bowlBounds.width in 146.dp..174.dp
        )
        val panelBounds = composeRule.onNodeWithTag("inline_color_mixer_panel").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected inline mixer to stay in lower half (top > 360dp), got top=${panelBounds.top}",
            panelBounds.top > 360.dp
        )

        // Collapse button returns smoothly to the swatch bar
        composeRule.onNodeWithTag("mixer_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse(toolState.showColorMixer)
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed()
    }

    @Test
    fun inlineColorMixer_dragSwatchIntoBowl_chainsMultiRoundMixingAndSyncsLiveColor() {
        val initialColor = 0xFF1E3A5FL
        val favoriteColor = 0xFFE63946L
        val secondMixColor = PaletteCatalog.curatedGroups[0].colors[2]
        val secondHex = String.format("%06X", secondMixColor and 0xFFFFFFL)
        var liveColor = initialColor

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = initialColor,
                    favoriteColors = listOf(favoriteColor),
                    onColorChanged = { liveColor = it },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        // Favorite color is prepended at the front of the swatch strip
        composeRule.onNodeWithTag("mixer_swatch_E63946").assertIsDisplayed()

        // Drag favorite color bead upward into the mixing bowl
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").getUnclippedBoundsInRoot()
        val favBounds = composeRule.onNodeWithTag("mixer_swatch_E63946").getUnclippedBoundsInRoot()
        val deltaToBowlY = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (favBounds.top + favBounds.height / 2)).toPx()
        }
        val deltaToBowlX = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (favBounds.left + favBounds.width / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_swatch_E63946").performTouchInput {
            down(center)
            // Move upward past touchSlop first to claim bead drag, then into bowl center
            moveBy(Offset(0f, -40f))
            moveBy(Offset(deltaToBowlX, deltaToBowlY + 40f))
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")

        // Swirl clockwise along the outer rim of the bowl (outside center bead)
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val start = Offset(centerX + radius, centerY)
            down(start)
            val steps = 16
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (1.25f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()

        val round1Mixed = liveColor
        assertNotEquals("Expected live mixed color to change after swirling", initialColor, round1Mixed)
        val round1Hex = String.format("#%06X", round1Mixed and 0xFFFFFFL)
        val round1State = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(round1State.contains(round1Hex))

        // Drop a second color into the bowl -> previous mixed color solidifies as new base A and mixRatio resets to 0%
        composeRule.onNodeWithTag("mixer_swatch_$secondHex").performScrollTo().assertIsDisplayed()
        val secondBounds = composeRule.onNodeWithTag("mixer_swatch_$secondHex").getUnclippedBoundsInRoot()
        val delta2Y = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (secondBounds.top + secondBounds.height / 2)).toPx()
        }
        val delta2X = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (secondBounds.left + secondBounds.width / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_swatch_$secondHex").performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
            moveBy(Offset(delta2X, delta2Y + 40f))
            up()
        }
        composeRule.waitForIdle()
        val round2BaseState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(round2BaseState.contains("$round1Hex · 0%"))

        // Swirl again -> blends round1Mixed with secondMixColor
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val start = Offset(centerX + radius, centerY)
            down(start)
            val steps = 16
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (1.25f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertNotEquals("Expected second round of swirling to produce a new chained color", round1Mixed, liveColor)
    }

    @Test
    fun inlineColorMixer_dragCenterBeadToFavoriteSlot_savesWithoutClosingAndReusesImmediately() {
        val initialColor = 0xFF264653L
        val secondColor = 0xFFE9C46AL
        val secondHex = String.format("%06X", secondColor and 0xFFFFFFL)
        var favorites by mutableStateOf(listOf(secondColor))
        var liveColor = initialColor
        var closed = false

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = initialColor,
                    favoriteColors = favorites,
                    onColorChanged = { liveColor = it },
                    onSaveFavorite = { saved ->
                        favorites = (listOf(saved) + favorites).distinct()
                    },
                    onClose = { closed = true }
                )
            }
        }

        // Tap favorite swatch to select as pigment B, then swirl to create a brand-new mixed color
        composeRule.onNodeWithTag("mixer_swatch_$secondHex").performClick()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 14
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        val mixedCustomColor = liveColor
        assertNotEquals(initialColor, mixedCustomColor)

        // Drag center mixed-color bead to favorite drop zone
        val beadBounds = composeRule.onNodeWithTag("mixer_center_bead").getUnclippedBoundsInRoot()
        val dropBounds = composeRule.onNodeWithTag("mixer_favorite_drop_zone").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (dropBounds.left + dropBounds.width / 2 - (beadBounds.left + beadBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (dropBounds.top + dropBounds.height / 2 - (beadBounds.top + beadBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertTrue("Expected dragged mixed color to be saved into favorites", mixedCustomColor in favorites)
        assertFalse("Dragging center bead to favorite slot must not close inline mixer", closed)
        composeRule.onNodeWithTag("inline_color_mixer_panel").assertIsDisplayed()

        // Newly saved favorite color is immediately available in the swatch strip for reuse
        val savedHex = String.format("%06X", mixedCustomColor and 0xFFFFFFL)
        composeRule.onNodeWithTag("mixer_swatch_$savedHex").assertIsDisplayed()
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
                    onUndo = { true },
                    onRedo = { true },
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

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
    fun paletteDrawer_horizontalPagerSwipeAndPageDotsSyncActivePaletteIndex() {
        var toolState by mutableStateOf(CanvasToolState(activePaletteIndex = 0))
        val customPages = listOf(
            listOf(0xFFE63946L, 0xFF457B9DL),
            listOf(0xFF2A9D8FL)
        )

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = customPages.flatten(),
                    customPalettePages = customPages,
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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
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

        // Open Color Drawer -> HorizontalPager & page indicator dots displayed, 8 swatches visible on 360dp narrow screen
        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_horizontal_pager").assertIsDisplayed()
        composeRule.onNodeWithTag("palette_page_indicator_row").assertIsDisplayed()
        composeRule.onNodeWithTag("palette_active_name_badge").assertTextEquals(PaletteCatalog.curatedGroups[0].name)
        for (slot in 0 until 8) {
            composeRule.onNodeWithTag("palette_swatch_0_$slot").assertIsDisplayed()
        }

        // Swipe left across HorizontalPager -> snaps to page 1 and updates activePaletteIndex
        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeLeft()
        }
        composeRule.waitForIdle()
        assertEquals(1, toolState.activePaletteIndex)
        composeRule.onNodeWithTag("palette_active_name_badge").assertTextEquals(PaletteCatalog.curatedGroups[1].name)

        // Swipe right back to page 0
        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(0, toolState.activePaletteIndex)

        // Click page indicator dot for custom page 1 (index 6) and custom page 2 (index 7)
        composeRule.onNodeWithTag("palette_page_dot_6").performClick()
        composeRule.waitForIdle()
        assertEquals(6, toolState.activePaletteIndex)
        composeRule.onNodeWithTag("palette_active_name_badge").assertTextEquals("自定义色卡 1")

        composeRule.onNodeWithTag("palette_page_dot_7").performClick()
        composeRule.waitForIdle()
        assertEquals(7, toolState.activePaletteIndex)
        composeRule.onNodeWithTag("palette_active_name_badge").assertTextEquals("自定义色卡 2")
    }

    @Test
    fun paletteDrawer_emptyCustomPageRendersGuidanceSafelyAndSupportsSlotAddReplaceRemove() {
        val activeBrushColor = 0xFF3A86FFL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = activeBrushColor,
                activePaletteIndex = 99 // Deliberately out-of-bounds to verify safe clamping
            )
        )
        var customPages by mutableStateOf<List<List<Long>>>(listOf(emptyList()))

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = customPages.flatten(),
                    customPalettePages = customPages,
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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    onAddColorToCustomPalettePage = { pageIdx, argb ->
                        customPages = customPages.mapIndexed { idx, colors ->
                            if (idx == pageIdx) colors + argb else colors
                        }
                    },
                    onReplaceCustomPaletteColor = { pageIdx, slotIdx, argb ->
                        customPages = customPages.mapIndexed { idx, colors ->
                            if (idx == pageIdx) colors.toMutableList().apply { this[slotIdx] = argb } else colors
                        }
                    },
                    onRemoveCustomPaletteColor = { pageIdx, slotIdx ->
                        customPages = customPages.mapIndexed { idx, colors ->
                            if (idx == pageIdx) colors.toMutableList().apply { removeAt(slotIdx) } else colors
                        }
                    },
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

        // Open Color Drawer -> out-of-bounds index clamped safely to 6 (single custom page titled "自定义色卡")
        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()
        assertEquals(PaletteCatalog.curatedGroups.size, toolState.activePaletteIndex)
        composeRule.onNodeWithTag("palette_active_name_badge").assertTextEquals("自定义色卡")
        composeRule.onNodeWithTag("custom_palette_empty_state").assertDoesNotExist()
        composeRule.onNodeWithTag("custom_palette_empty_slot_0_0").assertIsDisplayed()

        // Tap empty slot 0 on empty custom page -> saves active color
        composeRule.onNodeWithTag("custom_palette_empty_slot_0_0").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(activeBrushColor), customPages[0])
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").assertIsDisplayed()

        // Change active brush color and tap empty '+' slot 1 -> fills slot 1
        val secondColor = 0xFFFF006EL
        toolState = toolState.copy(activeColorArgb = secondColor)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_empty_slot_0_1").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(activeBrushColor, secondColor), customPages[0])

        // Long-press must NOT open legacy modal AlertDialog; accessibility actions replace/remove cleanly
        val replacementColor = 0xFF8338ECL
        toolState = toolState.copy(activeColorArgb = replacementColor)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_swatch_action_dialog").assertDoesNotExist()

        val slot0Actions = composeRule.onNodeWithTag("custom_palette_swatch_0_0")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val replaceAction = slot0Actions.first { it.label == "替换为当前颜色" }
        composeRule.runOnUiThread { replaceAction.action.invoke() }
        composeRule.waitForIdle()
        assertEquals(listOf(replacementColor, secondColor), customPages[0])

        // Accessibility remove action on slot 1 -> removes color without modal dialog
        val slot1Actions = composeRule.onNodeWithTag("custom_palette_swatch_0_1")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val removeAction = slot1Actions.first { it.label == "移出自定义色卡" }
        composeRule.runOnUiThread { removeAction.action.invoke() }
        composeRule.waitForIdle()
        assertEquals(listOf(replacementColor), customPages[0])
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
    fun physicalToolTray_allEightSkeuomorphicInstrumentsAndLiveColorDipping_switchCleanly() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeTool = BrushTool.FOUNTAIN_PEN,
                activeColorArgb = 0xFF1F4E79L
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = listOf(0xFFE63946L, 0xFF2A9D8FL),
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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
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

        val allTools = listOf(
            "tool_eraser_smudge" to BrushTool.ERASER,
            "tool_fountain_pen" to BrushTool.FOUNTAIN_PEN,
            "tool_pencil" to BrushTool.PENCIL,
            "tool_marker" to BrushTool.MARKER,
            "tool_watercolor" to BrushTool.WATERCOLOR,
            "tool_fill_cut" to BrushTool.FILL,
            "tool_cut_scissors" to BrushTool.CUT_LASSO,
            "tool_smudge" to BrushTool.SMUDGE
        )
        val dipColors = listOf(0xFFE63946L, 0xFF2A9D8FL, 0xFFE9C46AL, 0xFF1F1C19L)

        for ((index, pair) in allTools.withIndex()) {
            val (tag, expectedTool) = pair
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(expectedTool, toolState.activeTool)

            // Update active color to exercise live nib ink dipping on each instrument
            toolState = toolState.copy(activeColorArgb = dipColors[index % dipColors.size])
            composeRule.waitForIdle()
        }

        // Right-side pinned controls and palette HorizontalPager stay intact
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_horizontal_pager").assertIsDisplayed()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed()
    }
}
