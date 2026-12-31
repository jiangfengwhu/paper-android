package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.local.applyCustomPaletteSlotAssignment
import com.example.data.local.applyCustomPaletteSlotRemove
import com.example.data.local.applyCustomPaletteSlotSwap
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class MixerPaletteCoexistDragTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun openingInlineMixer_coexistsWithPaginatedPaletteAndOmitsRedundantInternalStrips() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFF1D3557L,
                activePaletteIndex = 0,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(0xFFE63946L, 0xFF457B9DL, null, null, null, null, null, null))
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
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

        // Open color drawer and expand inline color mixer
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_physical_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(toolState.showColorMixer)
        // Both upper mixer bowl and lower paginated HorizontalPager palette coexist
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pagerBounds = composeRule.onNodeWithTag("palette_horizontal_pager").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected mixer bowl (${bowlBounds.bottom}) to sit above paginated palette (${pagerBounds.top})",
            bowlBounds.bottom <= pagerBounds.top
        )
        // Redundant internal strips must NOT be rendered inside the drawer
        composeRule.onNodeWithTag("mixer_swatch_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("mixer_palette_slot_strip").assertDoesNotExist()

        // Tapping '+' button again toggles mixer closed cleanly while keeping paginated palette visible
        composeRule.onNodeWithTag("open_physical_mixer_button").performClick()
        composeRule.waitForIdle()
        assertFalse(toolState.showColorMixer)
        composeRule.onNodeWithTag("color_mixer_bowl").assertDoesNotExist()
        composeRule.onNodeWithTag("palette_horizontal_pager").assertIsDisplayed()
    }

    @Test
    fun presetSwatchDraggedIntoOpenMixerBowl_injectsPigmentBAndFiresHaptic() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val fakeHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                recordedHaptics.add(hapticFeedbackType)
            }
        }
        val initialBlue = 0xFF1D3557L
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = initialBlue,
                activePaletteIndex = 0,
                trayExpanded = true,
                showColorMixer = true
            )
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides fakeHaptic) {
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
        }
        composeRule.waitForIdle()

        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val swatchBounds = composeRule.onNodeWithTag("palette_swatch_0_2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (swatchBounds.left + swatchBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (swatchBounds.top + swatchBounds.height / 2)).toPx()
        }

        recordedHaptics.clear()
        composeRule.onNodeWithTag("palette_swatch_0_2").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        composeRule.onNodeWithTag("palette_drawer_saved_feedback").assertIsDisplayed()
        assertTrue("Expected haptic feedback when injecting swatch into bowl", recordedHaptics.contains(HapticFeedbackType.TextHandleMove))
    }

    @Test
    fun customSwatchDraggedIntoOpenMixerBowl_injectsPigmentBWithoutDeletingSlot() {
        val red = 0xFFE63946L
        val yellow = 0xFFE9C46AL
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFF1D3557L,
                activePaletteIndex = curatedCount,
                trayExpanded = true,
                showColorMixer = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(red, yellow, null, null, null, null, null, null))
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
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
                        onSelectTool = {},
                        onToggleEraserSoftness = {},
                        onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                        onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                        onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                        onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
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
        }
        composeRule.waitForIdle()

        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val swatchBounds = composeRule.onNodeWithTag("custom_palette_swatch_0_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (swatchBounds.left + swatchBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (swatchBounds.top + swatchBounds.height / 2)).toPx()
        }

        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        assertEquals("Dropping custom swatch into open mixer bowl must NOT delete the slot", yellow, slotPages[0][1])
    }

    @Test
    fun mixerCenterBeadDraggedToBottomCustomSlot_andEdgeHoverCrossPage_writesSlotWithoutCollapsingDrawer() {
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = initialBlue,
                activePaletteIndex = curatedCount,
                trayExpanded = true,
                showColorMixer = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(
                listOf(yellow, 0xFFE63946L, null, null, null, null, null, null),
                listOf(0xFF2A9D8FL, null, null, null, null, null, null, null)
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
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
                        onSelectTool = {},
                        onToggleEraserSoftness = {},
                        onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                        onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                        onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                        onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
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
        }
        composeRule.waitForIdle()

        // 1. Inject yellow from custom slot 0 into mixer bowl and swirl to produce a blended color
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").getUnclippedBoundsInRoot()
        val yellowSwatchBounds = composeRule.onNodeWithTag("custom_palette_swatch_0_0").getUnclippedBoundsInRoot()
        val injectDx = with(composeRule.density) {
            (bowlBounds.left + bowlBounds.width / 2 - (yellowSwatchBounds.left + yellowSwatchBounds.width / 2)).toPx()
        }
        val injectDy = with(composeRule.density) {
            (bowlBounds.top + bowlBounds.height / 2 - (yellowSwatchBounds.top + yellowSwatchBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(injectDx * 0.5f, injectDy * 0.5f))
            moveBy(Offset(injectDx * 0.5f, injectDy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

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
        val mixedColor = toolState.activeColorArgb
        assertNotEquals("Expected swirling blue + yellow to yield a new mixed color", initialBlue, mixedColor)

        // 2. Drag center bead down onto empty slot 3 on current custom page 0
        val beadBounds = composeRule.onNodeWithTag("mixer_center_bead").assertIsDisplayed().getUnclippedBoundsInRoot()
        val slot3Bounds = composeRule.onNodeWithTag("custom_palette_empty_slot_0_3").assertIsDisplayed().getUnclippedBoundsInRoot()
        val toSlot3Dx = with(composeRule.density) {
            (slot3Bounds.left + slot3Bounds.width / 2 - (beadBounds.left + beadBounds.width / 2)).toPx()
        }
        val toSlot3Dy = with(composeRule.density) {
            (slot3Bounds.top + slot3Bounds.height / 2 - (beadBounds.top + beadBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            down(center)
            moveBy(Offset(toSlot3Dx * 0.5f, toSlot3Dy * 0.5f))
            moveBy(Offset(toSlot3Dx * 0.5f, toSlot3Dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertTrue("Downward drag of center bead must not collapse tray", toolState.trayExpanded)
        assertTrue("Downward drag of center bead must keep mixer open", toolState.showColorMixer)
        assertEquals("Expected mixed color written to custom page 0 slot 3", mixedColor, slotPages[0][3])
        composeRule.onNodeWithTag("palette_drawer_saved_feedback").assertIsDisplayed()

        // 3. Drag center bead down to right edge of HorizontalPager -> auto-pages to custom page 1 -> drop on slot 2
        val pagerBounds = composeRule.onNodeWithTag("palette_horizontal_pager").getUnclippedBoundsInRoot()
        val rightEdgeX = with(composeRule.density) { (pagerBounds.right - 8.dp).toPx() }
        val pagerCenterY = with(composeRule.density) { (pagerBounds.top + pagerBounds.height / 2).toPx() }
        val beadCenterX = with(composeRule.density) { (beadBounds.left + beadBounds.width / 2).toPx() }
        val beadCenterY = with(composeRule.density) { (beadBounds.top + beadBounds.height / 2).toPx() }

        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            down(center)
            moveBy(Offset(rightEdgeX - beadCenterX, pagerCenterY - beadCenterY))
        }
        composeRule.mainClock.advanceTimeBy(SWATCH_DRAG_EDGE_PAGING_DELAY_MS + 200L)
        composeRule.waitForIdle()

        assertEquals(
            "Expected edge-hover during center bead drag to auto-page to custom page 1",
            curatedCount + 1,
            toolState.activePaletteIndex
        )

        val page1Slot2Bounds = composeRule.onNodeWithTag("custom_palette_empty_slot_1_2")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val targetSlot2X = with(composeRule.density) { (page1Slot2Bounds.left + page1Slot2Bounds.width / 2).toPx() }
        val targetSlot2Y = with(composeRule.density) { (page1Slot2Bounds.top + page1Slot2Bounds.height / 2).toPx() }
        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            moveBy(Offset(targetSlot2X - rightEdgeX, targetSlot2Y - pagerCenterY))
            up()
        }
        composeRule.waitForIdle()

        assertEquals("Expected mixed color written across pages to custom page 1 slot 2", mixedColor, slotPages[1][2])
        assertEquals(mixedColor, toolState.activeColorArgb)
    }

    @Test
    fun tappingBottomPaletteSwatchWhileMixerOpen_updatesBrushColorAndSyncsMixerBase() {
        val initialBlue = 0xFF1D3557L
        val curatedTargetA = PaletteCatalog.curatedGroups[0].colors[3]
        val curatedTargetB = PaletteCatalog.curatedGroups[0].colors[1]
        val expectedHexA = String.format("#%06X", curatedTargetA and 0xFFFFFFL)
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

        // Activate Slot A, then tap curated swatch 3 -> updates base A, syncs brush color, and advances to Slot B
        composeRule.onNodeWithTag("mixer_slot_a").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_swatch_0_3").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(curatedTargetA, toolState.activeColorArgb)
        val bowlState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue(
            "Expected mixer bowl to sync to tapped bottom palette swatch $expectedHexA, got $bowlState",
            bowlState.contains(expectedHexA)
        )

        // With Slot B now active, tapping another swatch injects secondary pigment without overwriting brush color
        composeRule.onNodeWithTag("palette_swatch_0_1").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_slot_b").assertTextContains("混入 B")
        assertEquals(curatedTargetA, toolState.activeColorArgb)
        assertNotEquals(curatedTargetB, toolState.activeColorArgb)
    }

    @Test
    fun compactLandscapeViewport_compressesBowlSoMixerAndPaletteCoexistWith48dpButtons() {
        val compactSpec = computeInlineMixerLayoutSpec(
            maxWidth = 760.dp,
            maxHeight = 411.dp,
            showInternalPaletteStrips = false
        )
        assertTrue(compactSpec.isCompactHeight)
        assertTrue(compactSpec.isDualColumn)
        assertTrue("Expected compressed bowl <= 110dp in compact coexisting mode, got ${compactSpec.bowlOuterSize}", compactSpec.bowlOuterSize <= 110.dp)

        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFF1D3557L,
                activePaletteIndex = 0,
                trayExpanded = true,
                showColorMixer = true
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier
                        .width(800.dp)
                        .height(411.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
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

        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pagerBounds = composeRule.onNodeWithTag("palette_horizontal_pager").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Bowl top must stay inside viewport (>= 0dp), got ${bowlBounds.top}", bowlBounds.top >= 0.dp)
        assertTrue("Bowl must sit above pager", bowlBounds.bottom <= pagerBounds.top)
        assertTrue("Pager bottom must stay inside 411dp viewport, got ${pagerBounds.bottom}", pagerBounds.bottom <= 411.dp)

        // All interactive mixer & palette buttons must keep >= 48dp touch targets
        listOf(
            "mixer_undo_button",
            "mixer_reset_button",
            "mixer_save_favorite_button",
            "mixer_close_button",
            "open_physical_mixer_button",
            "canvas_eyedropper_button",
            "palette_groups_more_button"
        ).forEach { tag ->
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected $tag width >= 48dp, got ${bounds.width}", bounds.width >= 47.5.dp)
            assertTrue("Expected $tag height >= 48dp, got ${bounds.height}", bounds.height >= 47.5.dp)
        }
    }
}
