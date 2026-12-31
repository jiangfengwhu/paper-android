package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class ColorMixerEventsDualSlotA11yTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun reopenMixerAfterDragInjectAndSelect_doesNotReplayStaleEventsOrOverwriteNewBrushColor() {
        val initialBlue = 0xFF1D3557L
        val switchTarget = PaletteCatalog.curatedGroups[0].colors[4]
        val switchTargetHex = String.format("#%06X", switchTarget and 0xFFFFFFL)
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = initialBlue,
                activePaletteIndex = 0,
                trayExpanded = true,
                showColorMixer = true
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    PhysicalToolTray(
                        toolState = toolState,
                        favoriteColors = emptyList(),
                        customPalettePages = listOf(emptyList()),
                        customPaletteSlotPages = listOf(List(8) { null }),
                        currentTemplate = PaperTemplate.PURE_WHITE,
                        grainEnabled = true,
                        pageBackgroundArgb = null,
                        pageIndexLabel = "1/4",
                        palmRejectionEnabled = false,
                        isEyedropperActive = false,
                        onToggleEyedropper = {},
                        onSelectTool = {},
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
        }
        composeRule.waitForIdle()

        // 1. Trigger both external select (tap slot A + swatch) and external inject (drag swatch into bowl)
        composeRule.onNodeWithTag("mixer_slot_a").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_swatch_0_1").performClick()
        composeRule.waitForIdle()

        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").getUnclippedBoundsInRoot()
        val swatchBounds = composeRule.onNodeWithTag("palette_swatch_0_2").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (swatchBounds.left + swatchBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (swatchBounds.top + swatchBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("palette_swatch_0_2").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")

        // 2. Close mixer
        composeRule.onNodeWithTag("mixer_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse(toolState.showColorMixer)

        // 3. Switch brush color in bottom palette while mixer is closed -> must apply immediately
        composeRule.onNodeWithTag("palette_swatch_0_4").performClick()
        composeRule.waitForIdle()
        assertEquals(switchTarget, toolState.activeColorArgb)

        // 4. Reopen mixer -> must keep new brush color as base A, with NO stale B pigment replayed
        composeRule.onNodeWithTag("open_physical_mixer_button").performClick()
        composeRule.waitForIdle()
        assertTrue(toolState.showColorMixer)
        assertEquals(
            "Reopening mixer must not overwrite newly selected brush color with stale events",
            switchTarget,
            toolState.activeColorArgb
        )
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("辅色待选")
        val reopenedBowlState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue(
            "Expected reopened bowl to start in single-pigment state with $switchTargetHex, got $reopenedBowlState",
            reopenedBowlState.contains(switchTargetHex) && reopenedBowlState.contains("单色明暗微调")
        )
    }

    @Test
    fun inlineColorMixerPanel_consumesExternalTokensOnceAndInvokesConsumeCallbacks() {
        val initialBlue = 0xFF1D3557L
        val colorA = 0xFFE63946L
        val colorB = 0xFFFFFF00L
        var activeColor by mutableStateOf(initialBlue)
        var injectedEvent by mutableStateOf<Pair<Int, Long>?>(null)
        var selectedEvent by mutableStateOf<Pair<Int, Long>?>(null)
        val consumedInjectTokens = mutableListOf<Int>()
        val consumedSelectTokens = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = activeColor,
                    favoriteColors = emptyList(),
                    onColorChanged = { activeColor = it },
                    onSaveFavorite = {},
                    onClose = {},
                    externalInjectedColor = injectedEvent,
                    externalSelectedColorEvent = selectedEvent,
                    onExternalInjectedColorConsumed = { token ->
                        consumedInjectTokens.add(token)
                        if (injectedEvent?.first == token) injectedEvent = null
                    },
                    onExternalSelectedColorEventConsumed = { token ->
                        consumedSelectTokens.add(token)
                        if (selectedEvent?.first == token) selectedEvent = null
                    },
                    showInternalPaletteStrips = false
                )
            }
        }
        composeRule.waitForIdle()

        // Activate Slot A and send external select event token 1
        composeRule.onNodeWithTag("mixer_slot_a").performClick()
        composeRule.waitForIdle()
        selectedEvent = 1 to colorA
        composeRule.waitForIdle()

        assertEquals(listOf(1), consumedSelectTokens)
        assertNull("Select event should be cleared after consumption", selectedEvent)
        assertEquals(colorA, activeColor)

        // Send external inject event token 1
        injectedEvent = 1 to colorB
        composeRule.waitForIdle()

        assertEquals(listOf(1), consumedInjectTokens)
        assertNull("Inject event should be cleared after consumption", injectedEvent)
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        assertEquals(colorA, activeColor)
    }

    @Test
    fun coexistMode_dualSlotTapSelection_updatesSlotsAndSwirlsIntermediateColorToBrush() {
        val initialGray = 0xFF555555L
        val red = 0xFFFF0000L
        val yellow = 0xFFFFFF00L
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = initialGray,
                activePaletteIndex = curatedCount,
                trayExpanded = true,
                showColorMixer = true
            )
        )
        val slotPages = listOf(listOf(red, yellow, null, null, null, null, null, null))
        val colorCallbacks = mutableListOf<Long>()

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    PhysicalToolTray(
                        toolState = toolState,
                        favoriteColors = listOf(red, yellow),
                        customPalettePages = listOf(listOf(red, yellow)),
                        customPaletteSlotPages = slotPages,
                        currentTemplate = PaperTemplate.PURE_WHITE,
                        grainEnabled = true,
                        pageBackgroundArgb = null,
                        pageIndexLabel = "1/4",
                        palmRejectionEnabled = false,
                        isEyedropperActive = false,
                        onToggleEyedropper = {},
                        onSelectTool = {},
                        onToggleEraserSoftness = {},
                        onSelectColor = {
                            colorCallbacks.add(it)
                            toolState = toolState.copy(activeColorArgb = it)
                        },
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
        }
        composeRule.waitForIdle()

        // 1. Click Slot A, then tap red swatch -> base A becomes red, brush updates to red, activeSlot advances to B
        composeRule.onNodeWithTag("mixer_slot_a").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performClick()
        composeRule.waitForIdle()
        assertEquals(red, toolState.activeColorArgb)

        // 2. Tap yellow swatch (Slot B is now active) -> injects B without forcing brush to yellow
        colorCallbacks.clear()
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        assertEquals("Selecting Slot B must keep brush synced to bowl output (red at 0%)", red, toolState.activeColorArgb)
        assertFalse("Outer tray must not prematurely force brush to raw yellow", colorCallbacks.contains(yellow))

        // 3. Swirl in the bowl -> produces intermediate blended orange and syncs to brush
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
        val mixed = toolState.activeColorArgb
        assertNotEquals("Expected swirling red + yellow to yield an intermediate color", red, mixed)
        assertNotEquals("Expected intermediate color, not pure yellow", yellow, mixed)
    }

    @Test
    fun accessibilityInjectAction_exposedOnCustomAndPresetSwatchesOnlyWhenMixerOpen() {
        val initialBlue = 0xFF1D3557L
        val customYellow = 0xFFE9C46AL
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = initialBlue,
                activePaletteIndex = 0,
                trayExpanded = true,
                showColorMixer = true
            )
        )
        val slotPages = listOf(listOf(customYellow, null, null, null, null, null, null, null))

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    PhysicalToolTray(
                        toolState = toolState,
                        favoriteColors = listOf(customYellow),
                        customPalettePages = listOf(listOf(customYellow)),
                        customPaletteSlotPages = slotPages,
                        currentTemplate = PaperTemplate.PURE_WHITE,
                        grainEnabled = true,
                        pageBackgroundArgb = null,
                        pageIndexLabel = "1/4",
                        palmRejectionEnabled = false,
                        isEyedropperActive = false,
                        onToggleEyedropper = {},
                        onSelectTool = {},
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
        }
        composeRule.waitForIdle()

        // 1. Preset swatch exposes "注入调色碗" custom a11y action while mixer is open
        val presetNodeOpen = composeRule.onNodeWithTag("palette_swatch_0_2").assertIsDisplayed().fetchSemanticsNode()
        val presetInjectAction = presetNodeOpen.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "注入调色碗" }
        assertNotNull("Preset swatch should expose '注入调色碗' action when mixer is open", presetInjectAction)

        // Execute the a11y action -> injects pigment into Slot B and shows feedback
        assertTrue(presetInjectAction!!.action())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        composeRule.onNodeWithTag("palette_drawer_saved_feedback").assertIsDisplayed()

        // 2. Switch to custom palette page -> custom swatch also exposes "注入调色碗" when mixer is open
        toolState = toolState.copy(activePaletteIndex = curatedCount)
        composeRule.waitForIdle()
        val customNodeOpen = composeRule.onNodeWithTag("custom_palette_swatch_0_0").assertIsDisplayed().fetchSemanticsNode()
        val customInjectAction = customNodeOpen.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "注入调色碗" }
        assertNotNull("Custom swatch should expose '注入调色碗' action when mixer is open", customInjectAction)
        assertTrue(customInjectAction!!.action())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        composeRule.onNodeWithTag("palette_drawer_saved_feedback").assertIsDisplayed()

        // 3. Close mixer -> "注入调色碗" action must automatically hide on BOTH custom and preset swatches
        composeRule.onNodeWithTag("mixer_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse(toolState.showColorMixer)

        val customNodeClosed = composeRule.onNodeWithTag("custom_palette_swatch_0_0").assertIsDisplayed().fetchSemanticsNode()
        val customInjectClosed = customNodeClosed.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "注入调色碗" }
        assertNull("Custom swatch must hide '注入调色碗' action when mixer is closed", customInjectClosed)

        // Tapping custom swatch while closed immediately switches brush color
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performClick()
        composeRule.waitForIdle()
        assertEquals(customYellow, toolState.activeColorArgb)

        // Switch back to preset page -> preset swatch must also hide "注入调色碗" when mixer is closed
        toolState = toolState.copy(activePaletteIndex = 0)
        composeRule.waitForIdle()
        val presetNodeClosed = composeRule.onNodeWithTag("palette_swatch_0_2").assertIsDisplayed().fetchSemanticsNode()
        val presetInjectClosed = presetNodeClosed.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "注入调色碗" }
        assertNull("Preset swatch must hide '注入调色碗' action when mixer is closed", presetInjectClosed)
    }
}
