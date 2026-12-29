package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.local.applyCustomPaletteSlotAssignment
import com.example.data.local.applyCustomPaletteSlotRemove
import com.example.data.local.applyCustomPaletteSlotSwap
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
class InlineMixerBowlBoundsRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveEffectiveMixerBowlBounds_gatesInlineBoundsByVisibilityAndPrioritizesExternalBounds() {
        val externalRect = Rect(left = 10f, top = 20f, right = 110f, bottom = 120f)
        val inlineRect = Rect(left = 200f, top = 300f, right = 340f, bottom = 440f)

        // External non-empty bounds always take precedence even when inline mixer is hidden
        assertEquals(
            externalRect,
            resolveEffectiveMixerBowlBounds(
                externalMixerBowlBoundsInRoot = externalRect,
                inlineMixerBowlBoundsInRoot = inlineRect,
                showColorMixer = false,
                isColorDrawerActive = false
            )
        )
        assertEquals(
            externalRect,
            resolveEffectiveMixerBowlBounds(
                externalMixerBowlBoundsInRoot = externalRect,
                inlineMixerBowlBoundsInRoot = inlineRect,
                showColorMixer = true,
                isColorDrawerActive = true
            )
        )

        // Inline bounds are used ONLY when both showColorMixer and isColorDrawerActive are true
        assertEquals(
            inlineRect,
            resolveEffectiveMixerBowlBounds(
                externalMixerBowlBoundsInRoot = Rect.Zero,
                inlineMixerBowlBoundsInRoot = inlineRect,
                showColorMixer = true,
                isColorDrawerActive = true
            )
        )

        // Hidden inline mixer or inactive color drawer must yield Rect.Zero
        assertEquals(
            Rect.Zero,
            resolveEffectiveMixerBowlBounds(
                externalMixerBowlBoundsInRoot = Rect.Zero,
                inlineMixerBowlBoundsInRoot = inlineRect,
                showColorMixer = false,
                isColorDrawerActive = true
            )
        )
        assertEquals(
            Rect.Zero,
            resolveEffectiveMixerBowlBounds(
                externalMixerBowlBoundsInRoot = Rect.Zero,
                inlineMixerBowlBoundsInRoot = inlineRect,
                showColorMixer = true,
                isColorDrawerActive = false
            )
        )
        assertEquals(
            Rect.Zero,
            resolveEffectiveMixerBowlBounds(
                externalMixerBowlBoundsInRoot = Rect.Zero,
                inlineMixerBowlBoundsInRoot = inlineRect,
                showColorMixer = false,
                isColorDrawerActive = false
            )
        )
    }

    @Test
    fun closingInlineMixer_clearsBowlBounds_soDragUpDeleteAndColorWellDropAreNotHijacked() {
        val red = 0xFFE63946L
        val blue = 0xFF457B9DL
        val green = 0xFF2A9D8FL
        val magenta = 0xFFFF006EL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = magenta,
                activePaletteIndex = PaletteCatalog.curatedGroups.size,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(red, blue, green, null, null, null, null, null))
        )
        var openMixerCount = 0

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = slotPages.flatten().filterNotNull(),
                    customPalettePages = slotPages.map { it.filterNotNull() },
                    customPaletteSlotPages = slotPages,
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
                    onOpenColorMixer = {
                        openMixerCount += 1
                        toolState = toolState.copy(showColorMixer = true)
                    },
                    onCloseColorMixer = {
                        toolState = toolState.copy(showColorMixer = false)
                    },
                    onAssignCustomPaletteSlot = { pageIdx, slotIdx, argb ->
                        val (updated, result) = applyCustomPaletteSlotAssignment(slotPages, pageIdx, slotIdx, argb)
                        slotPages = updated
                        result
                    },
                    onReorderCustomPaletteSlot = { pageIdx, fromIdx, toIdx ->
                        val (updated, changed) = applyCustomPaletteSlotSwap(slotPages, pageIdx, fromIdx, toIdx)
                        slotPages = updated
                        changed
                    },
                    onRemoveCustomPaletteColor = { pageIdx, slotIdx ->
                        val (updated, _) = applyCustomPaletteSlotRemove(slotPages, pageIdx, slotIdx)
                        slotPages = updated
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

        // 1. Open color drawer, then open inline color mixer so inlineMixerBowlBoundsInRoot is populated
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bowlCenterX = with(composeRule.density) { (bowlBounds.left + bowlBounds.width / 2).toPx() }
        val bowlCenterY = with(composeRule.density) { (bowlBounds.top + bowlBounds.height / 2).toPx() }
        assertEquals(1, openMixerCount)
        assertTrue(toolState.showColorMixer)

        // 2. Close inline color mixer back to color strip
        composeRule.onNodeWithTag("mixer_close_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse(toolState.showColorMixer)
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").assertIsDisplayed()

        // 3. Long-press custom swatch 1 (blue) and drag upward directly onto the former bowl center (in delete zone)
        // Must delete slot 1 instead of being hijacked by stale bowl bounds and reopening the mixer.
        val slot1Bounds = composeRule.onNodeWithTag("custom_palette_swatch_0_1").getUnclippedBoundsInRoot()
        val slot1CenterX = with(composeRule.density) { (slot1Bounds.left + slot1Bounds.width / 2).toPx() }
        val slot1CenterY = with(composeRule.density) { (slot1Bounds.top + slot1Bounds.height / 2).toPx() }
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(bowlCenterX - slot1CenterX, bowlCenterY - slot1CenterY))
            up()
        }
        composeRule.waitForIdle()

        assertFalse("Dragging swatch over former bowl center must not reopen closed mixer", toolState.showColorMixer)
        assertEquals("onOpenColorMixer must not be called again after closing mixer", 1, openMixerCount)
        assertEquals("Slot 1 should be deleted by upward drag", null, slotPages[0][1])

        // 4. Long-press custom swatch 0 (red) and drag to slot 2 (green) -> reorders cleanly without reopening mixer
        val slot0Bounds = composeRule.onNodeWithTag("custom_palette_swatch_0_0").getUnclippedBoundsInRoot()
        val slot2Bounds = composeRule.onNodeWithTag("custom_palette_swatch_0_2").getUnclippedBoundsInRoot()
        val dxToSlot2 = with(composeRule.density) {
            (slot2Bounds.left + slot2Bounds.width / 2 - (slot0Bounds.left + slot0Bounds.width / 2)).toPx()
        }
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(dxToSlot2 * 0.5f, 0f))
            moveBy(Offset(dxToSlot2 * 0.5f, 0f))
            up()
        }
        composeRule.waitForIdle()

        assertFalse(toolState.showColorMixer)
        assertEquals(green, slotPages[0][0])
        assertEquals(red, slotPages[0][2])

        // 5. Drag from color well onto empty slot 3 -> assigns active color without reopening mixer
        val wellBounds = composeRule.onNodeWithTag("color_mixer_button").getUnclippedBoundsInRoot()
        val slot3Bounds = composeRule.onNodeWithTag("custom_palette_empty_slot_0_3").getUnclippedBoundsInRoot()
        val wellDx = with(composeRule.density) {
            (slot3Bounds.left + slot3Bounds.width / 2 - (wellBounds.left + wellBounds.width / 2)).toPx()
        }
        val wellDy = with(composeRule.density) {
            (slot3Bounds.top + slot3Bounds.height / 2 - (wellBounds.top + wellBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            down(center)
            moveBy(Offset(wellDx * 0.5f, wellDy * 0.5f))
            moveBy(Offset(wellDx * 0.5f, wellDy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertFalse("Color well drag to slot must not reopen closed mixer", toolState.showColorMixer)
        assertEquals(1, openMixerCount)
        assertEquals(magenta, slotPages[0][3])
    }

    @Test
    fun closingInlineMixer_presetSwatchDraggedToFormerBowlArea_doesNotReopenMixer() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFF000000L,
                activePaletteIndex = 0,
                trayExpanded = true
            )
        )
        var openMixerCount = 0

        composeRule.setContent {
            InkPaperTheme {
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
                    onOpenColorMixer = {
                        openMixerCount += 1
                        toolState = toolState.copy(showColorMixer = true)
                    },
                    onCloseColorMixer = {
                        toolState = toolState.copy(showColorMixer = false)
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

        // Open drawer and inline mixer, record bowl center, then close mixer
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bowlCenterX = with(composeRule.density) { (bowlBounds.left + bowlBounds.width / 2).toPx() }
        val bowlCenterY = with(composeRule.density) { (bowlBounds.top + bowlBounds.height / 2).toPx() }

        composeRule.onNodeWithTag("mixer_close_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse(toolState.showColorMixer)

        // Drag preset swatch to former bowl center -> must NOT inject or reopen mixer
        val swatchBounds = composeRule.onNodeWithTag("palette_swatch_0_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val swatchCenterX = with(composeRule.density) { (swatchBounds.left + swatchBounds.width / 2).toPx() }
        val swatchCenterY = with(composeRule.density) { (swatchBounds.top + swatchBounds.height / 2).toPx() }
        composeRule.onNodeWithTag("palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(bowlCenterX - swatchCenterX, bowlCenterY - swatchCenterY))
            up()
        }
        composeRule.waitForIdle()

        assertFalse("Preset swatch drop over former bowl center must not reopen closed mixer", toolState.showColorMixer)
        assertEquals(1, openMixerCount)
    }

    @Test
    fun visibleInlineMixer_colorWellDragIntoBowl_stillInjectsColorNormally() {
        val magenta = 0xFFFF006EL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = magenta,
                activePaletteIndex = PaletteCatalog.curatedGroups.size,
                trayExpanded = true,
                showColorMixer = true
            )
        )
        var droppedColor: Long? = null

        composeRule.setContent {
            InkPaperTheme {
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
                    onDropColorIntoMixer = { droppedColor = it },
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

        composeRule.waitForIdle()
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val wellBounds = composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().getUnclippedBoundsInRoot()

        val dx = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (wellBounds.left + wellBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (wellBounds.top + wellBounds.height / 2)).toPx()
        }

        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals("Dropping color well onto visible inline bowl must still inject color", magenta, droppedColor)
    }
}
