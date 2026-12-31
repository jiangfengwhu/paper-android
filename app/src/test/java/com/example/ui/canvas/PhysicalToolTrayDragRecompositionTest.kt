package com.example.ui.canvas

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import kotlin.math.abs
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
class PhysicalToolTrayDragRecompositionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sixCustomPaletteSlotPages(): List<List<Long?>> = listOf(
        listOf(0xFFE63946L, 0xFF1D3557L, 0xFF2A9D8FL, 0xFFE9C46AL, null, null, null, null),
        listOf(0xFFF4A261L, 0xFFE76F51L, null, null, null, null, null, null),
        listOf(0xFF264653L, 0xFF8AB17DL, null, null, null, null, null, null),
        listOf(0xFF6D597AL, 0xFFB56576L, null, null, null, null, null, null),
        listOf(0xFF355070L, 0xFFEAAC8BL, null, null, null, null, null, null),
        listOf(0xFF118AB2L, 0xFF06D6A0L, null, null, null, null, null, null)
    )

    @Test
    fun continuousCustomSwatchDrag_causesZeroRootInstrumentAndOffscreenPageRecompositions_andMovesGhostViaLayoutOffset() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFFE63946L,
                activePaletteIndex = curatedCount,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf(sixCustomPaletteSlotPages())
        val counts = LinkedHashMap<String, Int>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalTrayRecompositionTracker provides { tag ->
                    counts[tag] = (counts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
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
                            onMoveCustomPaletteSlotAcrossPages = { fromPage, fromSlot, toPage, toSlot ->
                                val (updated, moved) = applyCustomPaletteSlotMoveAcrossPages(
                                    slotPages, fromPage, fromSlot, toPage, toSlot
                                )
                                slotPages = updated
                                moved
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
        }

        // Open color drawer on first custom palette page
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").assertIsDisplayed()

        // Start drag via long press
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0.5f, 0f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()
        composeRule.onNodeWithTag("swatch_drag_delete_zone").assertIsDisplayed()

        // Capture baseline counts after drag session has started and settled
        val baseline = HashMap(counts)
        val initialGhostBounds = composeRule.onNodeWithTag("tray_floating_drag_swatch").getUnclippedBoundsInRoot()

        // Dispatch 24 continuous sub-slot pointer moves (staying within the same hovered slot and strip band)
        repeat(24) { step ->
            val dx = if (step % 2 == 0) 0.5f else -0.25f
            composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
                moveBy(Offset(dx, 0f), delayMillis = 16L)
            }
            composeRule.waitForIdle()
        }

        val movedGhostBounds = composeRule.onNodeWithTag("tray_floating_drag_swatch").getUnclippedBoundsInRoot()
        val rootDelta = (counts["PhysicalToolTray"] ?: 0) - (baseline["PhysicalToolTray"] ?: 0)
        val instrumentDelta = (counts["PaperInstrumentItem"] ?: 0) - (baseline["PaperInstrumentItem"] ?: 0)
        val bannerDelta = (counts["TrayDragDeleteBanner"] ?: 0) - (baseline["TrayDragDeleteBanner"] ?: 0)
        val ghostDelta = (counts["TrayFloatingDragSwatch"] ?: 0) - (baseline["TrayFloatingDragSwatch"] ?: 0)

        assertEquals("PhysicalToolTray root must not recompose during continuous pointer moves", 0, rootDelta)
        assertEquals("PaperInstrumentItem list must not recompose during continuous pointer moves", 0, instrumentDelta)
        assertEquals("TrayDragDeleteBanner must not recompose when delete zone state is unchanged", 0, bannerDelta)
        assertEquals("TrayFloatingDragSwatch must not recompose during pointer moves (offset is layout-only)", 0, ghostDelta)

        // All palette pages (preset + current custom + offscreen custom) must not recompose while hovered slot is unchanged
        val totalPages = curatedCount + slotPages.size
        for (pageIdx in 0 until totalPages) {
            val pageDelta = (counts["PalettePage_$pageIdx"] ?: 0) - (baseline["PalettePage_$pageIdx"] ?: 0)
            assertEquals("PalettePage_$pageIdx must not recompose during same-slot pointer moves", 0, pageDelta)
        }

        // Offscreen custom pages (1..5) must NEVER invoke findHoveredCustomSlot
        for (offscreenCustomIdx in 1 until slotPages.size) {
            val hitDelta = (counts["findHoveredCustomSlot_$offscreenCustomIdx"] ?: 0) -
                (baseline["findHoveredCustomSlot_$offscreenCustomIdx"] ?: 0)
            assertEquals(
                "findHoveredCustomSlot must not run for offscreen custom page $offscreenCustomIdx",
                0,
                hitDelta
            )
        }

        // Verify the floating drag swatch actually moved in layout space despite 0 recompositions
        val expectedNetDxDp = with(composeRule.density) { (12 * 0.25f).toDp() }
        assertTrue(
            "Floating drag swatch must update position in layout phase (initial=${initialGhostBounds.left}, moved=${movedGhostBounds.left})",
            movedGhostBounds.left > initialGhostBounds.left + expectedNetDxDp * 0.5f
        )

        // End drag cleanly
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput { up() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
    }

    @Test
    fun customSwatchDrag_hoveringAcrossSlotsOnCurrentPage_onlyRecomposesCurrentPageNotRootOrOffscreenPages() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFFE63946L,
                activePaletteIndex = curatedCount,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf(sixCustomPaletteSlotPages())
        val counts = LinkedHashMap<String, Int>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalTrayRecompositionTracker provides { tag ->
                    counts[tag] = (counts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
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
                            onOpenColorMixer = {},
                            onReorderCustomPaletteSlot = { pageIdx, fromIdx, toIdx ->
                                val (updated, changed) = applyCustomPaletteSlotSwap(slotPages, pageIdx, fromIdx, toIdx)
                                slotPages = updated
                                changed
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
        }

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val slot0Bounds = composeRule.onNodeWithTag("custom_palette_swatch_0_0").getUnclippedBoundsInRoot()
        val slot3Bounds = composeRule.onNodeWithTag("custom_palette_swatch_0_3").getUnclippedBoundsInRoot()
        val totalDx = with(composeRule.density) {
            (slot3Bounds.left + slot3Bounds.width / 2 - (slot0Bounds.left + slot0Bounds.width / 2)).toPx()
        }

        // Start drag on slot 0
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0.5f, 0f))
        }
        composeRule.waitForIdle()

        val baseline = HashMap(counts)

        // Drag smoothly from slot 0 across slots 1, 2, 3
        val steps = 12
        repeat(steps) {
            composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
                moveBy(Offset(totalDx / steps, 0f), delayMillis = 16L)
            }
            composeRule.waitForIdle()
        }

        val rootDelta = (counts["PhysicalToolTray"] ?: 0) - (baseline["PhysicalToolTray"] ?: 0)
        val instrumentDelta = (counts["PaperInstrumentItem"] ?: 0) - (baseline["PaperInstrumentItem"] ?: 0)
        val currentPageDelta = (counts["PalettePage_$curatedCount"] ?: 0) - (baseline["PalettePage_$curatedCount"] ?: 0)

        assertEquals("Root PhysicalToolTray must not recompose when hovering across slots", 0, rootDelta)
        assertEquals("PaperInstrumentItem must not recompose when hovering across slots", 0, instrumentDelta)
        assertTrue("Current visible custom page should recompose on discrete slot hover transitions", currentPageDelta > 0)

        // Offscreen pages must remain completely untouched
        val totalPages = curatedCount + slotPages.size
        for (pageIdx in 0 until totalPages) {
            if (pageIdx == curatedCount) continue
            val offscreenDelta = (counts["PalettePage_$pageIdx"] ?: 0) - (baseline["PalettePage_$pageIdx"] ?: 0)
            assertEquals("Offscreen PalettePage_$pageIdx must not recompose when hovering on current page", 0, offscreenDelta)
        }
        for (offscreenCustomIdx in 1 until slotPages.size) {
            val hitDelta = (counts["findHoveredCustomSlot_$offscreenCustomIdx"] ?: 0) -
                (baseline["findHoveredCustomSlot_$offscreenCustomIdx"] ?: 0)
            assertEquals("Offscreen custom page $offscreenCustomIdx must skip findHoveredCustomSlot", 0, hitDelta)
        }

        // Release on slot 3 -> verify same-page reorder swap
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(0xFFE63946L, slotPages[0][3])
        assertEquals(0xFFE9C46AL, slotPages[0][0])
    }

    @Test
    fun customSwatchDrag_crossingIntoDeleteZoneAndReleasing_isolatesRootAndDeletesSwatch() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFFE63946L,
                activePaletteIndex = curatedCount,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf(sixCustomPaletteSlotPages())
        val counts = LinkedHashMap<String, Int>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalTrayRecompositionTracker provides { tag ->
                    counts[tag] = (counts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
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
                            onOpenColorMixer = {},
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
        }

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0.5f, 0f))
        }
        composeRule.waitForIdle()

        val baseline = HashMap(counts)
        val dragUpPx = with(composeRule.density) { 88.dp.toPx() }
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            moveBy(Offset(0f, -dragUpPx), delayMillis = 16L)
        }
        composeRule.waitForIdle()

        assertEquals(
            "Crossing into delete zone must not recompose PhysicalToolTray root",
            0,
            (counts["PhysicalToolTray"] ?: 0) - (baseline["PhysicalToolTray"] ?: 0)
        )
        assertEquals(
            "Crossing into delete zone must not recompose PaperInstrumentItem",
            0,
            (counts["PaperInstrumentItem"] ?: 0) - (baseline["PaperInstrumentItem"] ?: 0)
        )
        assertTrue(
            "TrayDragDeleteBanner should recompose once when entering delete zone",
            (counts["TrayDragDeleteBanner"] ?: 0) - (baseline["TrayDragDeleteBanner"] ?: 0) >= 1
        )
        assertTrue(
            "TrayFloatingDragSwatch should recompose once when entering delete zone",
            (counts["TrayFloatingDragSwatch"] ?: 0) - (baseline["TrayFloatingDragSwatch"] ?: 0) >= 1
        )

        // Further small moves inside delete zone must cause 0 recompositions everywhere
        val inDeleteBaseline = HashMap(counts)
        repeat(10) { step ->
            composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
                moveBy(Offset(if (step % 2 == 0) 2f else -2f, 0f), delayMillis = 16L)
            }
            composeRule.waitForIdle()
        }
        assertEquals(0, (counts["PhysicalToolTray"] ?: 0) - (inDeleteBaseline["PhysicalToolTray"] ?: 0))
        assertEquals(0, (counts["TrayDragDeleteBanner"] ?: 0) - (inDeleteBaseline["TrayDragDeleteBanner"] ?: 0))
        assertEquals(0, (counts["TrayFloatingDragSwatch"] ?: 0) - (inDeleteBaseline["TrayFloatingDragSwatch"] ?: 0))

        // Release inside delete zone -> swatch must be removed
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput { up() }
        composeRule.waitForIdle()
        assertNull("Releasing in delete zone must remove custom swatch", slotPages[0][1])
    }

    @Test
    fun multiPageCustomPalette_crossPageEdgeAutoPagingDrop_colorWellDrop_andMixerBowlDrop_workEndToEnd() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        val activeInk = 0xFFFF006EL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = activeInk,
                activePaletteIndex = curatedCount,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf(sixCustomPaletteSlotPages())
        var droppedIntoMixer: Long? = null
        val mixerBounds = Rect(left = 100f, top = 80f, right = 260f, bottom = 220f)
        val counts = LinkedHashMap<String, Int>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalTrayRecompositionTracker provides { tag ->
                    counts[tag] = (counts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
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
                            onOpenColorMixer = {},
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
                            onMoveCustomPaletteSlotAcrossPages = { fromPage, fromSlot, toPage, toSlot ->
                                val (updated, moved) = applyCustomPaletteSlotMoveAcrossPages(
                                    slotPages, fromPage, fromSlot, toPage, toSlot
                                )
                                slotPages = updated
                                moved
                            },
                            onRemoveCustomPaletteColor = { pageIdx, slotIdx ->
                                val (updated, _) = applyCustomPaletteSlotRemove(slotPages, pageIdx, slotIdx)
                                slotPages = updated
                            },
                            mixerBowlBoundsInRoot = mixerBounds,
                            onDropColorIntoMixer = { droppedIntoMixer = it },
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

        // Open color drawer on custom page 0
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 1. Cross-page edge auto-paging drop: drag swatch (0, 0) to right edge -> auto-page to custom page 1 -> drop into empty slot (1, 2)
        val pagerBounds = composeRule.onNodeWithTag("palette_horizontal_pager").getUnclippedBoundsInRoot()
        val swatch0Bounds = composeRule.onNodeWithTag("custom_palette_swatch_0_0").getUnclippedBoundsInRoot()
        val swatch0CenterX = with(composeRule.density) { (swatch0Bounds.left + swatch0Bounds.width / 2).toPx() }
        val targetRightEdgeX = with(composeRule.density) { (pagerBounds.right - 8.dp).toPx() }

        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(targetRightEdgeX - swatch0CenterX, 0f))
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(SWATCH_DRAG_EDGE_PAGING_DELAY_MS + 120L)
        composeRule.waitForIdle()

        assertEquals(
            "Edge auto-paging must advance from custom page 0 to custom page 1",
            curatedCount + 1,
            toolState.activePaletteIndex
        )

        // Move from right edge over empty slot (1, 2) and release
        val targetSlotBounds = composeRule.onNodeWithTag("custom_palette_empty_slot_1_2").getUnclippedBoundsInRoot()
        val targetSlotCenterX = with(composeRule.density) { (targetSlotBounds.left + targetSlotBounds.width / 2).toPx() }
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
            moveBy(Offset(targetSlotCenterX - targetRightEdgeX, 0f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals("Cross-page drop must place source color into page 1 slot 2", 0xFFE63946L, slotPages[1][2])
        assertNull("Cross-page move into empty slot must clear source slot (0, 0)", slotPages[0][0])

        // 2. Color well drag into empty slot (1, 3) on current custom page 1
        val wellBounds = composeRule.onNodeWithTag("color_mixer_button").getUnclippedBoundsInRoot()
        val emptySlot3Bounds = composeRule.onNodeWithTag("custom_palette_empty_slot_1_3").getUnclippedBoundsInRoot()
        val wellToSlotDx = with(composeRule.density) {
            (emptySlot3Bounds.left + emptySlot3Bounds.width / 2 - (wellBounds.left + wellBounds.width / 2)).toPx()
        }
        val wellToSlotDy = with(composeRule.density) {
            (emptySlot3Bounds.top + emptySlot3Bounds.height / 2 - (wellBounds.top + wellBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            down(center)
            moveBy(Offset(wellToSlotDx * 0.5f, wellToSlotDy * 0.5f))
            moveBy(Offset(wellToSlotDx * 0.5f, wellToSlotDy * 0.5f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Color well drag must assign active ink color into slot (1, 3)", activeInk, slotPages[1][3])

        // 3. Drag custom swatch (1, 0) into mixer bowl and verify zero root recompositions during pointer motion
        val swatch10Bounds = composeRule.onNodeWithTag("custom_palette_swatch_1_0").getUnclippedBoundsInRoot()
        val swatch10CenterX = with(composeRule.density) { (swatch10Bounds.left + swatch10Bounds.width / 2).toPx() }
        val swatch10CenterY = with(composeRule.density) { (swatch10Bounds.top + swatch10Bounds.height / 2).toPx() }
        val toMixerDx = mixerBounds.center.x - swatch10CenterX
        val toMixerDy = mixerBounds.center.y - swatch10CenterY

        composeRule.onNodeWithTag("custom_palette_swatch_1_0").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0.5f, 0f))
        }
        composeRule.waitForIdle()

        val mixerDragBaseline = HashMap(counts)
        repeat(8) {
            composeRule.onNodeWithTag("custom_palette_swatch_1_0").performTouchInput {
                moveBy(Offset(toMixerDx / 8f, toMixerDy / 8f), delayMillis = 16L)
            }
            composeRule.waitForIdle()
        }
        assertEquals(
            "Dragging swatch into mixer bowl must not recompose PhysicalToolTray root",
            0,
            (counts["PhysicalToolTray"] ?: 0) - (mixerDragBaseline["PhysicalToolTray"] ?: 0)
        )

        composeRule.onNodeWithTag("custom_palette_swatch_1_0").performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("Releasing swatch over mixer bowl must drop its color into mixer", 0xFFF4A261L, droppedIntoMixer)
        assertTrue("Verify ghost bounds helper import sanity", abs(toMixerDy) > 0f)
    }
}
