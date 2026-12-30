package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.example.data.local.CUSTOM_PALETTE_SLOTS_PER_PAGE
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
class PalettePagerSyncRaceRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun createCustomPalettePage_fromLastCustomPage_staysOnNewPageWithoutBouncingBack() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        val initialPaletteIndex = curatedCount // Custom page 1 (index 0)
        var customSlotPages by mutableStateOf(
            listOf(List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { if (it == 0) 0xFFE63946L else null })
        )
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = true,
                activePaletteIndex = initialPaletteIndex
            )
        )
        val selectPaletteCallbacks = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { idx ->
                        selectPaletteCallbacks.add(idx)
                        toolState = toolState.copy(activePaletteIndex = idx)
                    },
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    customPaletteSlotPages = customSlotPages,
                    onCreateCustomPalettePage = {
                        val nextPages = customSlotPages + listOf(List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null })
                        customSlotPages = nextPages
                        val newPaletteIndex = curatedCount + nextPages.lastIndex
                        toolState = toolState.copy(activePaletteIndex = newPaletteIndex)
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

        // Expand color drawer and palette group management row
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_groups_more_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        selectPaletteCallbacks.clear()

        // Click "+ 新建色卡"
        composeRule.onNodeWithTag("palette_add_custom_page_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val expectedNewIndex = curatedCount + 1
        assertEquals(
            "activePaletteIndex must stay on the newly created custom palette page",
            expectedNewIndex,
            toolState.activePaletteIndex
        )
        assertFalse(
            "Reverse pager sync must not bounce activePaletteIndex back to the old page ($initialPaletteIndex), callbacks=$selectPaletteCallbacks",
            initialPaletteIndex in selectPaletteCallbacks
        )
        composeRule.onNodeWithTag("palette_page_$expectedNewIndex").assertIsDisplayed()
    }

    @Test
    fun createCustomPalettePage_fromEarlierCuratedPage_animatesToNewPageWithoutBouncingBack() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        var customSlotPages by mutableStateOf(
            listOf(List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null })
        )
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = true,
                activePaletteIndex = 0
            )
        )
        val selectPaletteCallbacks = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { idx ->
                        selectPaletteCallbacks.add(idx)
                        toolState = toolState.copy(activePaletteIndex = idx)
                    },
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    customPaletteSlotPages = customSlotPages,
                    onCreateCustomPalettePage = {
                        val nextPages = customSlotPages + listOf(List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null })
                        customSlotPages = nextPages
                        val newPaletteIndex = curatedCount + nextPages.lastIndex
                        toolState = toolState.copy(activePaletteIndex = newPaletteIndex)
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_groups_more_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        selectPaletteCallbacks.clear()

        composeRule.onNodeWithTag("palette_add_custom_page_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val expectedNewIndex = curatedCount + 1
        assertEquals(
            "activePaletteIndex must advance and stay on newly created page from curated page 0",
            expectedNewIndex,
            toolState.activePaletteIndex
        )
        assertFalse(
            "Reverse pager sync must not write back old page 0 during multi-page animateScrollToPage, callbacks=$selectPaletteCallbacks",
            0 in selectPaletteCallbacks
        )
        composeRule.onNodeWithTag("palette_page_$expectedNewIndex").assertIsDisplayed()
    }

    @Test
    fun manualHorizontalSwipe_syncsActivePaletteIndexForwardAndBackward() {
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = true,
                activePaletteIndex = 0
            )
        )
        val selectPaletteCallbacks = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { idx ->
                        selectPaletteCallbacks.add(idx)
                        toolState = toolState.copy(activePaletteIndex = idx)
                    },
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        selectPaletteCallbacks.clear()

        // Swipe left: page 0 -> page 1
        composeRule.onNodeWithTag("palette_horizontal_pager")
            .assertIsDisplayed()
            .performTouchInput {
                swipeLeft(
                    startX = right - 12f,
                    endX = left + 12f,
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertEquals(1, toolState.activePaletteIndex)
        assertTrue("Manual swipe left should notify onSelectPaletteIndex(1)", 1 in selectPaletteCallbacks)

        // Swipe right: page 1 -> page 0
        composeRule.onNodeWithTag("palette_horizontal_pager")
            .performTouchInput {
                swipeRight(
                    startX = left + 12f,
                    endX = right - 12f,
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertEquals(0, toolState.activePaletteIndex)
        assertEquals(0, selectPaletteCallbacks.lastOrNull())
    }

    @Test
    fun deleteLastCustomPalettePage_clampsActivePaletteIndexSafely() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        var customSlotPages by mutableStateOf(
            listOf(
                List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { if (it == 0) 0xFFE63946L else null },
                List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { if (it == 0) 0xFF457B9DL else null }
            )
        )
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = true,
                activePaletteIndex = curatedCount + 1 // Last custom page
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
                    pageIndexLabel = "1/1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { idx ->
                        toolState = toolState.copy(activePaletteIndex = idx)
                    },
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    customPaletteSlotPages = customSlotPages,
                    onDeleteCustomPalettePage = { customPageIdx ->
                        if (customSlotPages.size > 1 && customPageIdx in customSlotPages.indices) {
                            // Intentionally shrink pages without pre-clamping activePaletteIndex
                            // to verify PhysicalToolTray clamps activePaletteIndex safely.
                            customSlotPages = customSlotPages.filterIndexed { index, _ -> index != customPageIdx }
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_groups_more_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val deleteButtonNode = composeRule.onNodeWithTag("palette_delete_custom_page_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val addButtonBounds = composeRule.onNodeWithTag("palette_add_custom_page_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val deleteButtonBounds = deleteButtonNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Delete button must have at least 12.dp spacing from add button, actual=${deleteButtonBounds.left - addButtonBounds.right}",
            (deleteButtonBounds.left - addButtonBounds.right) >= 12.dp
        )

        // First click opens confirmation dialog; cancelling must not delete the page
        deleteButtonNode.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("删除当前色板页").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_delete_custom_palette_button").assertTextEquals("删除")
        composeRule.onNodeWithTag("cancel_delete_custom_palette_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertDoesNotExist()
        assertEquals(2, customSlotPages.size)
        assertEquals(curatedCount + 1, toolState.activePaletteIndex)

        // Re-open and confirm deletion
        composeRule.onNodeWithTag("palette_delete_custom_page_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_delete_custom_palette_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertDoesNotExist()
        assertEquals(1, customSlotPages.size)
        assertEquals(
            "activePaletteIndex must be clamped to the last valid page after deleting last custom page",
            curatedCount,
            toolState.activePaletteIndex
        )
        composeRule.onNodeWithTag("palette_page_$curatedCount").assertIsDisplayed()
    }

    @Test
    fun clearOnlyCustomPalettePage_showsClearCopyAndRespectsCancelAndConfirm() {
        val curatedCount = PaletteCatalog.curatedGroups.size
        var customSlotPages by mutableStateOf(
            listOf(
                List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { if (it == 0) 0xFFE63946L else null }
            )
        )
        var toolState by mutableStateOf(
            CanvasToolState(
                trayExpanded = true,
                activePaletteIndex = curatedCount // Only custom page
            )
        )
        val deletedPageIndices = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { idx ->
                        toolState = toolState.copy(activePaletteIndex = idx)
                    },
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    customPaletteSlotPages = customSlotPages,
                    onDeleteCustomPalettePage = { customPageIdx ->
                        deletedPageIndices.add(customPageIdx)
                        if (customPageIdx in customSlotPages.indices) {
                            customSlotPages = customSlotPages.mapIndexed { index, slots ->
                                if (index == customPageIdx) {
                                    List<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null }
                                } else {
                                    slots
                                }
                            }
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_groups_more_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Click "清空当前页" -> verify clear copy and cancel keeps colors
        composeRule.onNodeWithTag("palette_delete_custom_page_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("清空当前色板页").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_delete_custom_palette_button").assertTextEquals("清空")
        composeRule.onNodeWithTag("cancel_delete_custom_palette_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertDoesNotExist()
        assertTrue("Cancelling clear must not invoke onDeleteCustomPalettePage", deletedPageIndices.isEmpty())
        assertEquals(0xFFE63946L, customSlotPages[0][0])

        // Re-open and confirm clear -> clears slots and hides delete/clear button when empty
        composeRule.onNodeWithTag("palette_delete_custom_page_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_custom_palette_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("confirm_delete_custom_palette_dialog").assertDoesNotExist()
        assertEquals(listOf(0), deletedPageIndices)
        assertTrue("Single custom palette page slots must be cleared", customSlotPages[0].all { it == null })
        composeRule.onNodeWithTag("palette_delete_custom_page_button").assertDoesNotExist()
    }
}
