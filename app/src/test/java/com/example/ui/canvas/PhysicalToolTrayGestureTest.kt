package com.example.ui.canvas

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.local.CustomPaletteWriteResult
import com.example.data.local.StudioSettings
import com.example.data.local.applyCustomPaletteSlotAssignment
import com.example.data.local.applyCustomPaletteSlotRemove
import com.example.data.local.applyCustomPaletteSlotSwap
import com.example.R
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PhysicalToolTrayGestureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun trayGestureThresholds_scaleWithDensityFromDp() {
        assertEquals(24.dp, TRAY_EXPAND_DRAG_THRESHOLD_DP)
        assertEquals(44.dp, TRAY_COLLAPSE_DRAG_THRESHOLD_DP)
        assertEquals(96.dp, TRAY_COLLAPSE_DRAG_MAX_OFFSET_DP)

        listOf(1f, 2f, 3f).forEach { scale ->
            val density = Density(density = scale)
            val expandThresholdPx = with(density) { TRAY_EXPAND_DRAG_THRESHOLD_DP.toPx() }
            val collapseThresholdPx = with(density) { TRAY_COLLAPSE_DRAG_THRESHOLD_DP.toPx() }
            val collapseMaxPx = with(density) { TRAY_COLLAPSE_DRAG_MAX_OFFSET_DP.toPx() }

            assertEquals(24f * scale, expandThresholdPx, 0.01f)
            assertEquals(44f * scale, collapseThresholdPx, 0.01f)
            assertEquals(96f * scale, collapseMaxPx, 0.01f)

            // Upward drag threshold (negative offsetY)
            assertFalse(shouldExpandTrayOnUpwardDrag(-expandThresholdPx, expandThresholdPx))
            assertTrue(shouldExpandTrayOnUpwardDrag(-(expandThresholdPx + 1f), expandThresholdPx))
            assertEquals(-48f * scale, clampCollapsedDragOffset(-200f * scale, 48f * scale), 0.01f)
            assertEquals(0f, clampCollapsedDragOffset(30f, 48f * scale), 0.01f)

            // Downward drag threshold (positive offsetY)
            assertFalse(shouldCollapseTrayOnDownwardDrag(collapseThresholdPx, collapseThresholdPx))
            assertTrue(shouldCollapseTrayOnDownwardDrag(collapseThresholdPx + 1f, collapseThresholdPx))
            assertEquals(collapseMaxPx, clampExpandedDragOffset(collapseMaxPx * 2f, collapseMaxPx), 0.01f)
            assertEquals(0f, clampExpandedDragOffset(-20f, collapseMaxPx), 0.01f)
        }
    }

    @Test
    fun collapsedTray_keepsAccessibleExpandNodeWithSubtleVisualCapsule() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = false))
        val expectedDesc = RuntimeEnvironment.getApplication().getString(R.string.action_show_tray)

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

        val showTrayNode = composeRule.onNodeWithTag("show_tray_button")
        showTrayNode
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedDesc)
        val pillBounds = composeRule.onNodeWithTag("collapsed_tray_handle_pill")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed handle pill height must be <= 6dp (was ${pillBounds.height})",
            pillBounds.height <= 6.dp
        )
        showTrayNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue("Accessibility OnClick action must expand tray", toolState.trayExpanded)
    }

    @Test
    fun expandedTrayAndDrawerTopHandle_supportDpSwipeDownToCollapse() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))
        var mixerClosed = false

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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = {
                        mixerClosed = true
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

        // Open color drawer so drawer_top_drag_handle is displayed
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_top_drag_handle").assertIsDisplayed()

        // Short downward swipe (< 44.dp) on drawer top drag handle must NOT collapse tray
        composeRule.onNodeWithTag("drawer_top_drag_handle")
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 20.dp.toPx(),
                    durationMillis = 120
                )
            }
        composeRule.waitForIdle()
        assertTrue("Short downward swipe below 44dp must keep tray expanded", toolState.trayExpanded)

        // Downward swipe (> 44.dp + touch slop) on drawer top drag handle must collapse tray
        composeRule.onNodeWithTag("drawer_top_drag_handle")
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 84.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Downward swipe over 44dp on drawer top handle should collapse tray", toolState.trayExpanded)

        // Re-expand and verify downward swipe on the bottom tray bar also collapses tray
        composeRule.runOnUiThread {
            toolState = toolState.copy(trayExpanded = true, showColorMixer = true)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("physical_tool_tray_bar")
            .assertIsDisplayed()
            .performTouchInput {
                val start = Offset(centerX, top + 6.dp.toPx())
                swipeDown(
                    startY = start.y,
                    endY = start.y + 84.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Downward swipe over 44dp on tray bar should collapse tray", toolState.trayExpanded)
        assertTrue("Collapsing tray while color mixer is open should close color mixer", mixerClosed)
    }

    @Test
    fun hideTrayHandleRemoved_tappingTopCenterNibDoesNotCollapseTray_andAccessibilityActionCollapses() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeTool = BrushTool.MARKER,
                trayExpanded = true,
                showColorMixer = true
            )
        )
        var mixerClosed = false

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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = {
                        mixerClosed = true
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

        composeRule.waitForIdle()
        // Old overlapping top-center clickable handle must no longer exist
        composeRule.onNodeWithTag("hide_tray_handle").assertDoesNotExist()

        // Tap near the top tip (nib) of the active marker brush and top-center of the tray bar -> must NOT collapse tray
        composeRule.onNodeWithTag("tool_marker").assertIsDisplayed().performTouchInput {
            click(Offset(centerX, top + 6.dp.toPx()))
        }
        composeRule.waitForIdle()
        assertTrue("Tapping selected brush nib must not accidentally collapse tray", toolState.trayExpanded)

        composeRule.onNodeWithTag("physical_tool_tray_bar").performTouchInput {
            click(Offset(centerX, top + 6.dp.toPx()))
        }
        composeRule.waitForIdle()
        assertTrue("Tapping top-center of tray bar must not collapse tray", toolState.trayExpanded)

        // Accessibility custom action on tray bar must still collapse tray cleanly
        val trayNode = composeRule.onNodeWithTag("physical_tool_tray_bar").fetchSemanticsNode()
        val collapseAction = trayNode.config[SemanticsActions.CustomActions].firstOrNull()
        assertTrue("Expected accessibility collapse action on physical_tool_tray_bar", collapseAction != null)
        composeRule.runOnUiThread {
            collapseAction!!.action.invoke()
        }
        composeRule.waitForIdle()
        assertFalse("Accessibility collapse action must collapse tray", toolState.trayExpanded)
        assertTrue("Accessibility collapse action must close open color mixer", mixerClosed)
    }

    @Test
    fun computeCenteredToolScrollTargetPx_handlesNarrowAndWideViewports() {
        // Wide tablet where all tools fit (maxScrollPx == 0) -> safe no-op
        assertEquals(0, computeCenteredToolScrollTargetPx(200f, 48f, viewportWidthPx = 600, maxScrollPx = 0))
        // Zero viewport guard
        assertEquals(0, computeCenteredToolScrollTargetPx(200f, 48f, viewportWidthPx = 0, maxScrollPx = 300))
        // First tool near left edge clamps to 0
        assertEquals(0, computeCenteredToolScrollTargetPx(4f, 48f, viewportWidthPx = 240, maxScrollPx = 290))
        // Middle tool centers cleanly: center = 260 + 24 = 284, target = 284 - 120 = 164
        assertEquals(164, computeCenteredToolScrollTargetPx(260f, 48f, viewportWidthPx = 240, maxScrollPx = 290))
        // Last tool clamps to maxScrollPx
        assertEquals(290, computeCenteredToolScrollTargetPx(480f, 48f, viewportWidthPx = 240, maxScrollPx = 290))
    }

    @Test
    fun activeToolInBackHalf_autoScrollsIntoVisibleViewportOnNarrowPhone() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeTool = BrushTool.FOUNTAIN_PEN,
                trayExpanded = true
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

        composeRule.waitForIdle()

        // Switch programmatically to the 10th brush (Spotlight) -> must auto-scroll into view
        composeRule.runOnUiThread {
            toolState = toolState.copy(activeTool = BrushTool.SPOTLIGHT)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_spotlight").assertIsDisplayed()
        val spotlightBounds = composeRule.onNodeWithTag("tool_spotlight").getUnclippedBoundsInRoot()
        val colorWellBounds = composeRule.onNodeWithTag("color_mixer_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Spotlight brush to scroll into visible brush viewport (left=${spotlightBounds.left}, right=${spotlightBounds.right}, colorWellLeft=${colorWellBounds.left})",
            spotlightBounds.left >= 0.dp && spotlightBounds.right <= colorWellBounds.left + 8.dp
        )

        // Switch to a middle-back brush (Cut Scissors) -> must also remain cleanly visible
        composeRule.runOnUiThread {
            toolState = toolState.copy(activeTool = BrushTool.CUT_LASSO)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_cut_scissors").assertIsDisplayed()
        val scissorsBounds = composeRule.onNodeWithTag("tool_cut_scissors").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Cut Scissors brush to center within visible brush viewport (left=${scissorsBounds.left}, right=${scissorsBounds.right})",
            scissorsBounds.left >= 0.dp && scissorsBounds.right <= colorWellBounds.left + 8.dp
        )
    }

    @Test
    fun swatchDragDeleteThreshold_detectsOutsideStripBoundsCleanly() {
        assertEquals(44.dp, SWATCH_DRAG_DELETE_VERTICAL_THRESHOLD_DP)
        val stripBounds = Rect(left = 0f, top = 400f, right = 800f, bottom = 460f)
        val threshold = 88f

        // Inside strip or within threshold -> NOT in delete zone
        assertFalse(isSwatchDragInDeleteZone(430f, stripBounds, threshold))
        assertFalse(isSwatchDragInDeleteZone(stripBounds.top - threshold, stripBounds, threshold))
        assertFalse(isSwatchDragInDeleteZone(stripBounds.bottom + threshold, stripBounds, threshold))

        // Beyond threshold above or below strip -> IN delete zone
        assertTrue(isSwatchDragInDeleteZone(stripBounds.top - threshold - 1f, stripBounds, threshold))
        assertTrue(isSwatchDragInDeleteZone(stripBounds.bottom + threshold + 1f, stripBounds, threshold))
    }

    @Test
    fun customSwatchLongPressDrag_reordersSwatchesAndDragsOutToDeleteWithoutModalDialog() {
        val red = 0xFFE63946L
        val blue = 0xFF457B9DL
        val green = 0xFF2A9D8FL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = red,
                activePaletteIndex = PaletteCatalog.curatedGroups.size,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(red, blue, green, null, null, null, null, null))
        )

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

        // Open color drawer directly onto custom palette page
        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").assertIsDisplayed()
        composeRule.onNodeWithTag("custom_palette_swatch_0_2").assertIsDisplayed()

        // 1. Long-press slot 0 (red) and drag horizontally onto slot 2 (green) -> swaps slots 0 & 2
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
        composeRule.onNodeWithTag("custom_swatch_action_dialog").assertDoesNotExist()
        assertEquals(green, slotPages[0][0])
        assertEquals(blue, slotPages[0][1])
        assertEquals(red, slotPages[0][2])

        // 2. Long-press slot 1 (blue) and drag vertically above strip delete threshold -> shows delete zone and removes slot 1
        val dragUpPx = with(composeRule.density) { 88.dp.toPx() }
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0f, -dragUpPx))
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_swatch_action_dialog").assertDoesNotExist()
        assertEquals(green, slotPages[0][0])
        assertEquals(null, slotPages[0][1])
        assertEquals(red, slotPages[0][2])
    }

    @Test
    fun colorWellDragToCustomSlot_assignsColorAndNormalTapStillTogglesDrawer() {
        val activeInk = 0xFFFF006EL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = activeInk,
                activePaletteIndex = PaletteCatalog.curatedGroups.size,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(0xFF1D3557L, null, null, null, null, null, null, null))
        )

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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    onAssignCustomPaletteSlot = { pageIdx, slotIdx, argb ->
                        val (updated, result) = applyCustomPaletteSlotAssignment(slotPages, pageIdx, slotIdx, argb)
                        slotPages = updated
                        result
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

        // Normal tap opens color drawer
        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_empty_slot_0_3").assertIsDisplayed()

        // Drag from circular color well directly onto empty slot 3
        val wellBounds = composeRule.onNodeWithTag("color_mixer_button").getUnclippedBoundsInRoot()
        val slot3Bounds = composeRule.onNodeWithTag("custom_palette_empty_slot_0_3").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (slot3Bounds.left + slot3Bounds.width / 2 - (wellBounds.left + wellBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (slot3Bounds.top + slot3Bounds.height / 2 - (wellBounds.top + wellBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals(activeInk, slotPages[0][3])
        assertEquals(null, slotPages[0][1])
        composeRule.onNodeWithTag("palette_drawer_saved_feedback").assertIsDisplayed()

        // Normal swipe right on custom palette page still pages HorizontalPager cleanly
        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(PaletteCatalog.curatedGroups.size - 1, toolState.activePaletteIndex)

        // Normal tap on color_mixer_button still closes the drawer
        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("palette_horizontal_pager").assertDoesNotExist()
    }

    @Test
    fun emptyCustomPalettePage_alwaysRendersEightEmptySlotsWithoutBanner() {
        val activeInk = 0xFF2A9D8FL
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = activeInk,
                activePaletteIndex = PaletteCatalog.curatedGroups.size,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(List(8) { null })
        )

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    customPalettePages = listOf(emptyList()),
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

        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("custom_palette_empty_state").assertDoesNotExist()
        for (slotIdx in 0 until 8) {
            composeRule.onNodeWithTag("custom_palette_empty_slot_0_$slotIdx").assertIsDisplayed()
        }

        // Tapping empty slot 2 saves active color directly into slot 2
        composeRule.onNodeWithTag("custom_palette_empty_slot_0_2").performClick()
        composeRule.waitForIdle()
        assertEquals(activeInk, slotPages[0][2])
        composeRule.onNodeWithTag("custom_palette_swatch_0_2").assertIsDisplayed()
    }

    @Test
    fun edgePagingAndCrossPageMoveLogic_andPresetSwatchLongPressDragIntoMixerBowl() {
        // 1. Edge-hover auto-paging direction strictly within inner 28dp strip edges
        val strip = Rect(left = 100f, top = 500f, right = 400f, bottom = 560f)
        assertEquals(-1, computeSwatchDragEdgePagingDirection(110f, strip, 28f))
        assertEquals(1, computeSwatchDragEdgePagingDirection(390f, strip, 28f))
        assertEquals(0, computeSwatchDragEdgePagingDirection(250f, strip, 28f))
        assertEquals(0, computeSwatchDragEdgePagingDirection(50f, strip, 28f))
        assertEquals(0, computeSwatchDragEdgePagingDirection(450f, strip, 28f))

        // 2. Atomic cross-page move & swap
        val c1 = 0xFFE63946L
        val c2 = 0xFF1D3557L
        val initialPages: List<List<Long?>> = listOf(
            listOf(c1, null, null, null, null, null, null, null),
            listOf(null, c2, null, null, null, null, null, null)
        )
        val (movedEmpty, okEmpty) = applyCustomPaletteSlotMoveAcrossPages(initialPages, 0, 0, 1, 0)
        assertTrue(okEmpty)
        assertEquals(null, movedEmpty[0][0])
        assertEquals(c1, movedEmpty[1][0])

        val (swapped, okSwap) = applyCustomPaletteSlotMoveAcrossPages(initialPages, 0, 0, 1, 1)
        assertTrue(okSwap)
        assertEquals(c2, swapped[0][0])
        assertEquals(c1, swapped[1][1])

        // 3. Preset swatch short tap selects color; long-press drag into mixer bowl injects pigment
        val firstPresetColor = PaletteCatalog.curatedGroups[0].colors[1]
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFF000000L,
                activePaletteIndex = 0,
                trayExpanded = true
            )
        )
        var droppedIntoMixer: Long? = null
        val mixerBounds = Rect(left = 100f, top = 50f, right = 300f, bottom = 250f)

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
                    onOpenColorMixer = {},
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

        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()

        // Short tap selects preset color
        composeRule.onNodeWithTag("palette_swatch_0_1").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(firstPresetColor, toolState.activeColorArgb)

        // Long-press drag preset swatch into mixer bowl bounds -> injects pigment
        val swatchBounds = composeRule.onNodeWithTag("palette_swatch_0_1").getUnclippedBoundsInRoot()
        val swatchCenterX = with(composeRule.density) { (swatchBounds.left + swatchBounds.width / 2).toPx() }
        val swatchCenterY = with(composeRule.density) { (swatchBounds.top + swatchBounds.height / 2).toPx() }
        composeRule.onNodeWithTag("palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(mixerBounds.center.x - swatchCenterX, mixerBounds.center.y - swatchCenterY))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(firstPresetColor, droppedIntoMixer)
    }

    @Test
    fun customSwatchAccessibility_supportsMoveToPreviousAndNextPageActions() {
        val red = 0xFFE63946L
        val blue = 0xFF1D3557L
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = red,
                activePaletteIndex = PaletteCatalog.curatedGroups.size,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(
                listOf(red, null, null, null, null, null, null, null),
                listOf(blue, null, null, null, null, null, null, null)
            )
        )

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
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                    onOpenColorMixer = {},
                    onMoveCustomPaletteSlotAcrossPages = { fromPage, fromSlot, toPage, toSlot ->
                        val (updated, moved) = applyCustomPaletteSlotMoveAcrossPages(
                            slotPages, fromPage, fromSlot, toPage, toSlot
                        )
                        if (moved) slotPages = updated
                        moved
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

        composeRule.onNodeWithTag("color_mixer_button").performClick()
        composeRule.waitForIdle()

        // Page 0 swatch 0 exposes "移至下一页" and swaps with page 1 slot 0
        val page0Actions = composeRule.onNodeWithTag("custom_palette_swatch_0_0")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue(page0Actions.none { it.label == "移至上一页" })
        val moveNext = page0Actions.first { it.label == "移至下一页" }
        composeRule.runOnUiThread { moveNext.action.invoke() }
        composeRule.waitForIdle()
        assertEquals(blue, slotPages[0][0])
        assertEquals(red, slotPages[1][0])

        // Switch to custom page 1 and invoke "移至上一页"
        toolState = toolState.copy(activePaletteIndex = PaletteCatalog.curatedGroups.size + 1)
        composeRule.waitForIdle()
        val page1Actions = composeRule.onNodeWithTag("custom_palette_swatch_1_0")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue(page1Actions.none { it.label == "移至下一页" })
        val movePrev = page1Actions.first { it.label == "移至上一页" }
        composeRule.runOnUiThread { movePrev.action.invoke() }
        composeRule.waitForIdle()
        assertEquals(red, slotPages[0][0])
        assertEquals(blue, slotPages[1][0])
    }

    @Test
    fun expandedDrawersBodyAndColorOrb_downwardSwipeCollapsesTray() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))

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

        // 1. Color drawer body downward swipe collapses tray
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_drawer_body")
            .assertIsDisplayed()
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 92.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Downward swipe on color drawer body should collapse tray", toolState.trayExpanded)

        // 2. Color orb downward swipe while color drawer is open also collapses tray
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_drawer_body").assertIsDisplayed()
        composeRule.onNodeWithTag("color_mixer_button")
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 92.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Downward swipe on color orb while color drawer is open should collapse tray", toolState.trayExpanded)

        // 3. Photo drawer body downward swipe collapses tray
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_drawer_body")
            .assertIsDisplayed()
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 92.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Downward swipe on photo drawer body should collapse tray", toolState.trayExpanded)

        // 4. Template/paper drawer body downward swipe collapses tray
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_template_drawer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("template_drawer_body")
            .assertIsDisplayed()
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 92.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Downward swipe on paper template drawer body should collapse tray", toolState.trayExpanded)
    }

    @Test
    fun drawingSurfaceView_bottomEdgeArbitration_expandsWithoutStrokeAndReplaysHorizontalTapAndStylus() {
        val context = RuntimeEnvironment.getApplication()
        val view = DrawingSurfaceView(context)
        val widthPx = 1000
        val heightPx = 1000
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, widthPx, heightPx)

        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val bottomInsetPx = 48f
        val hotzoneY = heightPx - bottomInsetPx - 12f * density
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(8f)

        var expandRequests = 0
        val completedStrokes = mutableListOf<CanvasStroke>()
        view.onRequestExpandTray = { expandRequests++ }
        view.onStrokeCompleted = { completedStrokes.add(it) }

        fun syncViewState(
            palmRejection: Boolean = false,
            photoEditMode: Boolean = false,
            trayExpanded: Boolean = false
        ) {
            view.updateState(
                strokes = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = palmRejection,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                photoEditMode = photoEditMode,
                trayExpanded = trayExpanded,
                bottomEdgeInsetPx = bottomInsetPx
            )
        }
        syncViewState()

        fun dispatchTouch(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float, toolType: Int = MotionEvent.TOOL_TYPE_FINGER) {
            val props = arrayOf(MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            })
            val coords = arrayOf(MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0.6f
                size = 0.1f
            })
            val ev = MotionEvent.obtain(downTime, eventTime, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
            view.onTouchEvent(ev)
            ev.recycle()
        }

        // 1. Pure upward swipe from 48dp bottom hotzone expands tray with zero residual ink strokes
        dispatchTouch(1000L, 1000L, MotionEvent.ACTION_DOWN, 500f, hotzoneY)
        assertFalse("Deferred bottom-edge down must not start stroke immediately", view.isDrawingStrokeForTest())
        dispatchTouch(1000L, 1020L, MotionEvent.ACTION_MOVE, 500f, hotzoneY - (touchSlop + 24f))
        dispatchTouch(1000L, 1040L, MotionEvent.ACTION_UP, 500f, hotzoneY - (touchSlop + 48f))
        assertEquals("Pure upward swipe from bottom hotzone should request tray expand", 1, expandRequests)
        assertTrue("Bottom-edge tray expand swipe must not add any stroke", completedStrokes.isEmpty())

        // 2. Horizontal stroke in bottom hotzone replays original down coordinate and draws normally
        dispatchTouch(2000L, 2000L, MotionEvent.ACTION_DOWN, 300f, hotzoneY)
        dispatchTouch(2000L, 2020L, MotionEvent.ACTION_MOVE, 300f + touchSlop + 40f, hotzoneY)
        dispatchTouch(2000L, 2040L, MotionEvent.ACTION_UP, 300f + touchSlop + 80f, hotzoneY)
        assertEquals("Horizontal drag in bottom hotzone must not expand tray", 1, expandRequests)
        assertEquals("Horizontal drag in bottom hotzone must commit a stroke", 1, completedStrokes.size)
        assertEquals(0.3f, completedStrokes.last().points.first().x, 0.02f)

        // 3. Short tap in bottom hotzone replays down and commits a tap dot stroke
        dispatchTouch(3000L, 3000L, MotionEvent.ACTION_DOWN, 420f, hotzoneY)
        dispatchTouch(3000L, 3030L, MotionEvent.ACTION_UP, 420f, hotzoneY)
        assertEquals("Tap in bottom hotzone must not expand tray", 1, expandRequests)
        assertEquals("Tap in bottom hotzone must commit a stroke", 2, completedStrokes.size)

        // 3b. Downward drag in bottom hotzone replays original down coordinate, pressure, and timestamp
        dispatchTouch(3500L, 3500L, MotionEvent.ACTION_DOWN, 480f, hotzoneY)
        dispatchTouch(3500L, 3520L, MotionEvent.ACTION_MOVE, 480f, hotzoneY + touchSlop + 24f)
        dispatchTouch(3500L, 3540L, MotionEvent.ACTION_UP, 480f, hotzoneY + touchSlop + 48f)
        assertEquals("Downward drag in bottom hotzone must not expand tray", 1, expandRequests)
        assertEquals("Downward drag in bottom hotzone must commit a stroke", 3, completedStrokes.size)
        val downwardFirstPoint = completedStrokes.last().points.first()
        assertEquals(0.48f, downwardFirstPoint.x, 0.02f)
        assertEquals(0.6f, downwardFirstPoint.pressure, 0.05f)
        assertEquals(3500L, downwardFirstPoint.timestamp)

        // 4. Stylus upward drag in bottom hotzone draws immediately unimpeded and must NOT expand tray
        syncViewState(palmRejection = true)
        dispatchTouch(4000L, 4000L, MotionEvent.ACTION_DOWN, 600f, hotzoneY, MotionEvent.TOOL_TYPE_STYLUS)
        assertTrue("Stylus bottom-edge down must start stroke immediately without deferral", view.isDrawingStrokeForTest())
        dispatchTouch(4000L, 4020L, MotionEvent.ACTION_MOVE, 600f, hotzoneY - (touchSlop + 40f), MotionEvent.TOOL_TYPE_STYLUS)
        dispatchTouch(4000L, 4040L, MotionEvent.ACTION_UP, 600f, hotzoneY - (touchSlop + 80f), MotionEvent.TOOL_TYPE_STYLUS)
        assertEquals("Stylus upward swipe in bottom hotzone must not expand tray", 1, expandRequests)
        assertEquals("Stylus upward swipe in bottom hotzone must commit a stroke", 4, completedStrokes.size)
        assertEquals(0.6f, completedStrokes.last().points.first().x, 0.02f)

        // 5. Stylus horizontal drag in bottom hotzone draws immediately with stylus identity even under palm rejection
        dispatchTouch(4500L, 4500L, MotionEvent.ACTION_DOWN, 260f, hotzoneY, MotionEvent.TOOL_TYPE_STYLUS)
        assertTrue("Stylus horizontal bottom-edge down must start stroke immediately", view.isDrawingStrokeForTest())
        dispatchTouch(4500L, 4520L, MotionEvent.ACTION_MOVE, 260f + touchSlop + 40f, hotzoneY, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchTouch(4500L, 4540L, MotionEvent.ACTION_UP, 260f + touchSlop + 80f, hotzoneY, MotionEvent.TOOL_TYPE_STYLUS)
        assertEquals("Stylus horizontal drag in bottom hotzone must not expand tray", 1, expandRequests)
        assertEquals("Stylus horizontal drag in bottom hotzone must commit a stroke under palm rejection", 5, completedStrokes.size)

        // 6. Flush bottom-edge hotzone covers bottom inset edge (below safeBottomY) without stray strokes
        syncViewState(palmRejection = false)
        val flushBottomEdgeY = heightPx - 8f
        assertTrue("Bottom inset edge must be covered by flush hotzone", view.isPointInBottomEdgeTrayHotzone(flushBottomEdgeY))
        dispatchTouch(5000L, 5000L, MotionEvent.ACTION_DOWN, 500f, flushBottomEdgeY)
        dispatchTouch(5000L, 5020L, MotionEvent.ACTION_MOVE, 500f, flushBottomEdgeY - (touchSlop + 40f))
        dispatchTouch(5000L, 5040L, MotionEvent.ACTION_UP, 500f, flushBottomEdgeY - (touchSlop + 80f))
        assertEquals("Upward swipe starting at flush bottom edge must expand tray", 2, expandRequests)
        assertEquals("Flush bottom-edge tray recall must not commit stray ink", 5, completedStrokes.size)

        // 7. System gesture cancellation (ACTION_CANCEL) cancels cleanly without expanding or drawing
        dispatchTouch(5500L, 5500L, MotionEvent.ACTION_DOWN, 500f, flushBottomEdgeY)
        dispatchTouch(5500L, 5515L, MotionEvent.ACTION_CANCEL, 500f, flushBottomEdgeY - 4f)
        assertEquals("Canceled system gesture must not expand tray", 2, expandRequests)
        assertEquals("Canceled system gesture must not commit ink", 5, completedStrokes.size)

        // 8. Photo edit mode allows non-stylus bottom-edge upward recall with zero ink
        syncViewState(photoEditMode = true)
        dispatchTouch(6000L, 6000L, MotionEvent.ACTION_DOWN, 500f, flushBottomEdgeY, MotionEvent.TOOL_TYPE_FINGER)
        dispatchTouch(6000L, 6020L, MotionEvent.ACTION_MOVE, 500f, flushBottomEdgeY - (touchSlop + 40f), MotionEvent.TOOL_TYPE_FINGER)
        dispatchTouch(6000L, 6040L, MotionEvent.ACTION_UP, 500f, flushBottomEdgeY - (touchSlop + 80f), MotionEvent.TOOL_TYPE_FINGER)
        assertEquals("Finger upward swipe in photo edit mode must expand tray", 3, expandRequests)
        assertEquals("Photo edit mode recall must not commit ink", 5, completedStrokes.size)

        // 9. Non-upward touch in photo edit mode bottom hotzone must not draw ink or expand tray
        dispatchTouch(7000L, 7000L, MotionEvent.ACTION_DOWN, 400f, hotzoneY, MotionEvent.TOOL_TYPE_FINGER)
        dispatchTouch(7000L, 7020L, MotionEvent.ACTION_MOVE, 400f + touchSlop + 40f, hotzoneY, MotionEvent.TOOL_TYPE_FINGER)
        dispatchTouch(7000L, 7040L, MotionEvent.ACTION_UP, 400f + touchSlop + 80f, hotzoneY, MotionEvent.TOOL_TYPE_FINGER)
        assertEquals("Horizontal drag in photo edit mode must not expand tray", 3, expandRequests)
        assertEquals("Horizontal drag in photo edit mode must not commit ink", 5, completedStrokes.size)
    }

    @Test
    fun collapsedTrayHandle_rendersCenteredSubtlePill_expandsOnTapAndSwipeUp_andDimsWhileDrawing() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = false))
        var isDrawingActive by mutableStateOf(false)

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
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onOpenColorMixer = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onPickPhoto = {},
                    isDrawingActive = isDrawingActive,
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

        val showTrayDesc = RuntimeEnvironment.getApplication().getString(R.string.action_show_tray)
        val buttonNode = composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(showTrayDesc)
        val buttonBounds = buttonNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed tray handle touch target must be >= 48dp tall (was ${buttonBounds.height})",
            buttonBounds.height >= 48.dp
        )
        assertTrue(
            "Collapsed tray handle touch target must be >= 48dp wide (was ${buttonBounds.width})",
            buttonBounds.width >= 48.dp
        )

        val pillNode = composeRule.onNodeWithTag("collapsed_tray_handle_pill").assertIsDisplayed()
        val pillBounds = pillNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed tray visual pill height must not exceed 6dp (was ${pillBounds.height})",
            pillBounds.height <= 6.dp && pillBounds.height > 0.dp
        )

        // Verify active-drawing alpha dimming and pen-up restoration
        assertTrue(
            "Drawing-active target alpha must be lower than idle alpha",
            resolveCollapsedTrayHandleTargetAlpha(true) < resolveCollapsedTrayHandleTargetAlpha(false)
        )

        fun readPillAlpha(): Float? {
            val modifiers = composeRule.onNodeWithTag("collapsed_tray_handle_pill")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
            for (info in modifiers) {
                val text = info.modifier.toString()
                val match = Regex("alpha=([0-9.]+)").find(text)
                if (match != null) {
                    return match.groupValues[1].toFloatOrNull()
                }
            }
            return null
        }

        composeRule.waitForIdle()
        val idleAlpha = readPillAlpha()
        assertTrue(
            "Expected idle handle alpha near $COLLAPSED_TRAY_HANDLE_IDLE_ALPHA, got $idleAlpha",
            idleAlpha != null && idleAlpha >= 0.7f
        )

        composeRule.runOnUiThread { isDrawingActive = true }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        val drawingAlpha = readPillAlpha()
        assertTrue(
            "Expected handle alpha to fade down while drawing (idle=$idleAlpha, drawing=$drawingAlpha)",
            drawingAlpha != null && drawingAlpha <= 0.25f && drawingAlpha < (idleAlpha ?: 1f)
        )

        composeRule.runOnUiThread { isDrawingActive = false }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        val restoredAlpha = readPillAlpha()
        assertTrue(
            "Expected handle alpha to smoothly restore after pen-up (restored=$restoredAlpha)",
            restoredAlpha != null && restoredAlpha >= 0.7f
        )

        // Direct touch tap on collapsed handle expands tray cleanly
        composeRule.onNodeWithTag("show_tray_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Direct tap on collapsed handle must expand tray", toolState.trayExpanded)

        // Collapse again -> direct upward swipe on collapsed handle expands tray cleanly
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .performTouchInput {
                swipeUp(
                    startY = bottom - 4.dp.toPx(),
                    endY = top - 24.dp.toPx(),
                    durationMillis = 120
                )
            }
        composeRule.waitForIdle()
        assertTrue("Direct swipe up on collapsed handle must expand tray", toolState.trayExpanded)

        // Collapse again -> Accessibility OnClick semantics action still expands tray cleanly
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue("Accessibility OnClick on collapsed tray handle must expand tray", toolState.trayExpanded)
    }

    @Test
    fun shouldAutoHideMainTray_respectsDrawingChromeAndColorMixerExemption() {
        assertFalse(shouldAutoHideMainTray(isDrawingActive = false, showColorMixer = false, shouldAutoHideForChrome = false))
        assertTrue(shouldAutoHideMainTray(isDrawingActive = true, showColorMixer = false, shouldAutoHideForChrome = false))
        assertTrue(shouldAutoHideMainTray(isDrawingActive = false, showColorMixer = false, shouldAutoHideForChrome = true))
        // Color mixer open always exempts main tray from auto-hiding
        assertFalse(shouldAutoHideMainTray(isDrawingActive = true, showColorMixer = true, shouldAutoHideForChrome = false))
        assertFalse(shouldAutoHideMainTray(isDrawingActive = true, showColorMixer = true, shouldAutoHideForChrome = true))
    }

    @Test
    fun expandedTray_autoHidesWhileDrawing_debouncesRestore_preservesManualCollapse_andExemptsColorMixer() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true, isDrawingActive = false))
        var shouldAutoHideForChrome by mutableStateOf(false)
        var setTrayExpandedCalls = 0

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
                    onOpenColorMixer = { toolState = toolState.copy(showColorMixer = true) },
                    onCloseColorMixer = { toolState = toolState.copy(showColorMixer = false) },
                    onSetTrayExpanded = {
                        setTrayExpandedCalls++
                        toolState = toolState.copy(trayExpanded = it)
                    },
                    onPickPhoto = {},
                    shouldAutoHideForChrome = shouldAutoHideForChrome,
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

        // Initially expanded and visible
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertIsDisplayed()

        fun advanceClock(ms: Long) {
            composeRule.waitForIdle()
            val start = composeRule.mainClock.currentTime
            while (composeRule.mainClock.currentTime - start < ms) {
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.waitForIdle()
            }
        }

        // 1. Drawing starts -> main tray auto-hides promptly without mutating trayExpanded preference
        composeRule.mainClock.autoAdvance = false
        val startClockMs = composeRule.mainClock.currentTime
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = true) }
        composeRule.waitForIdle()
        while (composeRule.mainClock.currentTime - startClockMs < 500L) {
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("physical_tool_tray_bar").fetchSemanticsNodes().isEmpty()) {
                break
            }
        }
        val elapsedMs = composeRule.mainClock.currentTime - startClockMs
        assertTrue(
            "Expected main tray to auto-hide promptly on drawing start (took ${elapsedMs}ms)",
            elapsedMs <= 360L
        )
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertDoesNotExist()
        assertTrue("Auto-hide must not overwrite user trayExpanded preference", toolState.trayExpanded)
        assertEquals("Auto-hide must not invoke onSetTrayExpanded", 0, setTrayExpandedCalls)
        composeRule.onNodeWithTag("show_tray_button").assertDoesNotExist()

        // 2. Pen lifts, then a new stroke starts within debounce window -> stays hidden without flickering back
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = false) }
        advanceClock(180L)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertDoesNotExist()
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = true) }
        advanceClock(250L)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertDoesNotExist()

        // 3. Pen lifts and stays idle past debounce delay -> smoothly restores main tray
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = false) }
        advanceClock(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS + 240L)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertIsDisplayed()
        assertTrue(toolState.trayExpanded)

        // 4. Inline color mixer open exempts main tray from auto-hiding while live-testing strokes
        composeRule.runOnUiThread {
            toolState = toolState.copy(showColorMixer = true, isDrawingActive = true)
        }
        advanceClock(250L)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertIsDisplayed()

        // 5. Chrome hide signal (e.g., viewport transforming or note editing) hides expanded tray when mixer closed
        composeRule.runOnUiThread {
            toolState = toolState.copy(showColorMixer = false, isDrawingActive = false)
        }
        advanceClock(400L)
        composeRule.runOnUiThread {
            shouldAutoHideForChrome = true
        }
        advanceClock(400L)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertDoesNotExist()
        composeRule.runOnUiThread { shouldAutoHideForChrome = false }
        advanceClock(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS + 400L)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertIsDisplayed()

        // 6. Manually collapsed tray stays collapsed after drawing and pen-up debounce
        composeRule.runOnUiThread {
            toolState = toolState.copy(trayExpanded = false, isDrawingActive = true)
        }
        advanceClock(360L)
        composeRule.runOnUiThread {
            toolState = toolState.copy(isDrawingActive = false)
        }
        advanceClock(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS + 360L)
        assertFalse("Manually collapsed tray must remain collapsed after drawing", toolState.trayExpanded)
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("show_tray_button").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    fun customSwatchDrag_interruptedByTrayAutoHide_clearsOverlaysWithoutDeletingAndRestoresPagerAndCollapse() {
        val red = 0xFFE63946L
        val blue = 0xFF1D3557L
        val green = 0xFF2A9D8FL
        val initialPaletteIndex = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = red,
                activePaletteIndex = initialPaletteIndex,
                trayExpanded = true,
                isDrawingActive = false
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(red, blue, green, null, null, null, null, null))
        )

        composeRule.setContent {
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

        // Open color drawer on custom palette page
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").assertIsDisplayed()

        // Long-press custom swatch and drag into delete zone without lifting finger
        val dragUpPx = with(composeRule.density) { 88.dp.toPx() }
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0f, -dragUpPx))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()
        composeRule.onNodeWithTag("swatch_drag_delete_zone").assertIsDisplayed()

        // Trigger tray auto-hide mid-drag (simulating touch/stylus hitting canvas)
        composeRule.runOnUiThread {
            toolState = toolState.copy(isDrawingActive = true)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()

        // Floating bead and delete prompt must vanish immediately; swatch must NOT be deleted
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        composeRule.onNodeWithTag("swatch_drag_delete_zone").assertDoesNotExist()
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertDoesNotExist()
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(blue, slotPages[0][1])

        // Restore tray after drawing ends and reopen color drawer
        composeRule.runOnUiThread {
            toolState = toolState.copy(isDrawingActive = false)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS + 300L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("physical_tool_tray_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        composeRule.onNodeWithTag("swatch_drag_delete_zone").assertDoesNotExist()

        // HorizontalPager swiping must work normally
        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(initialPaletteIndex - 1, toolState.activePaletteIndex)

        // Color drawer downward swipe collapse must work normally
        composeRule.onNodeWithTag("color_drawer_body")
            .assertIsDisplayed()
            .performTouchInput {
                val start = Offset(centerX, centerY)
                swipeDown(
                    startY = start.y,
                    endY = start.y + 92.dp.toPx(),
                    durationMillis = 180
                )
            }
        composeRule.waitForIdle()
        assertFalse("Color drawer downward swipe must collapse tray after drag interrupt", toolState.trayExpanded)
    }

    @Test
    fun customSwatchDrag_interruptedByActionCancel_clearsOverlaysWithoutDeletingAndKeepsPagerResponsive() {
        val red = 0xFFE63946L
        val blue = 0xFF1D3557L
        val initialPaletteIndex = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = red,
                activePaletteIndex = initialPaletteIndex,
                trayExpanded = true
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(red, blue, null, null, null, null, null, null))
        )

        composeRule.setContent {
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val dragUpPx = with(composeRule.density) { 88.dp.toPx() }
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(0f, -dragUpPx))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()
        composeRule.onNodeWithTag("swatch_drag_delete_zone").assertIsDisplayed()

        // Cancel pointer stream (ACTION_CANCEL)
        composeRule.onNodeWithTag("custom_palette_swatch_0_1").performTouchInput {
            cancel()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        composeRule.onNodeWithTag("swatch_drag_delete_zone").assertDoesNotExist()
        assertEquals("ACTION_CANCEL in delete zone must not delete custom swatch", blue, slotPages[0][1])

        // HorizontalPager swipe and drawer collapse remain responsive
        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(initialPaletteIndex - 1, toolState.activePaletteIndex)

        composeRule.onNodeWithTag("color_drawer_body").performTouchInput {
            val start = Offset(centerX, centerY)
            swipeDown(
                startY = start.y,
                endY = start.y + 92.dp.toPx(),
                durationMillis = 180
            )
        }
        composeRule.waitForIdle()
        assertFalse("Color drawer downward swipe must work after ACTION_CANCEL", toolState.trayExpanded)
    }

    @Test
    fun presetSwatchDrag_interruptedByActionCancelAndTrayAutoHide_clearsOverlayWithoutSideEffects() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = 0xFF000000L,
                activePaletteIndex = 0,
                trayExpanded = true,
                isDrawingActive = false
            )
        )
        var droppedIntoMixer: Long? = null
        val mixerBounds = Rect(left = 100f, top = 50f, right = 300f, bottom = 250f)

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
                    onOpenColorMixer = {},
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 1. ACTION_CANCEL while dragging preset swatch over mixer bowl must not drop pigment or leave bead
        val swatchBounds = composeRule.onNodeWithTag("palette_swatch_0_1").getUnclippedBoundsInRoot()
        val swatchCenterX = with(composeRule.density) { (swatchBounds.left + swatchBounds.width / 2).toPx() }
        val swatchCenterY = with(composeRule.density) { (swatchBounds.top + swatchBounds.height / 2).toPx() }
        composeRule.onNodeWithTag("palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(mixerBounds.center.x - swatchCenterX, mixerBounds.center.y - swatchCenterY))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()

        composeRule.onNodeWithTag("palette_swatch_0_1").performTouchInput {
            cancel()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        assertEquals("ACTION_CANCEL must not drop preset swatch into mixer", null, droppedIntoMixer)

        // 2. Tray auto-hide mid-drag must immediately hide bead and allow full recovery
        composeRule.onNodeWithTag("palette_swatch_0_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(mixerBounds.center.x - swatchCenterX, mixerBounds.center.y - swatchCenterY))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()

        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = true) }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("Tray auto-hide must not drop preset swatch into mixer", null, droppedIntoMixer)

        // Restore tray and reopen color drawer
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = false) }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS + 300L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // HorizontalPager swipeLeft works and drawer swipeDown collapses tray
        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeLeft()
        }
        composeRule.waitForIdle()
        assertEquals(1, toolState.activePaletteIndex)

        composeRule.onNodeWithTag("color_drawer_body").performTouchInput {
            val start = Offset(centerX, centerY)
            swipeDown(
                startY = start.y,
                endY = start.y + 92.dp.toPx(),
                durationMillis = 180
            )
        }
        composeRule.waitForIdle()
        assertFalse(toolState.trayExpanded)
    }

    @Test
    fun colorWellDrag_interruptedByActionCancelAndTrayAutoHide_clearsOverlayWithoutOverwritingSlot() {
        val activeInk = 0xFFFF006EL
        val initialPaletteIndex = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = activeInk,
                activePaletteIndex = initialPaletteIndex,
                trayExpanded = true,
                isDrawingActive = false
            )
        )
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(listOf(0xFF1D3557L, null, null, null, null, null, null, null))
        )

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
        composeRule.onNodeWithTag("custom_palette_empty_slot_0_3").assertIsDisplayed()

        val wellBounds = composeRule.onNodeWithTag("color_mixer_button").getUnclippedBoundsInRoot()
        val slot3Bounds = composeRule.onNodeWithTag("custom_palette_empty_slot_0_3").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (slot3Bounds.left + slot3Bounds.width / 2 - (wellBounds.left + wellBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (slot3Bounds.top + slot3Bounds.height / 2 - (wellBounds.top + wellBounds.height / 2)).toPx()
        }

        // 1. ACTION_CANCEL mid-drag from color well -> clears floating bead and does NOT assign slot 3
        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()

        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            cancel()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        assertEquals("ACTION_CANCEL must not assign color well swatch to slot", null, slotPages[0][3])

        // 2. Tray auto-hide mid-drag from color well -> clears floating bead and does NOT assign slot 3
        composeRule.onNodeWithTag("color_mixer_button").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()

        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = true) }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("Tray auto-hide must not assign color well swatch to slot", null, slotPages[0][3])

        // Restore tray, reopen color drawer, verify HorizontalPager and drawer collapse work
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = false) }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS + 300L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("palette_horizontal_pager").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(initialPaletteIndex - 1, toolState.activePaletteIndex)

        composeRule.onNodeWithTag("color_drawer_body").performTouchInput {
            val start = Offset(centerX, centerY)
            swipeDown(
                startY = start.y,
                endY = start.y + 92.dp.toPx(),
                durationMillis = 180
            )
        }
        composeRule.waitForIdle()
        assertFalse(toolState.trayExpanded)
    }

    @Test
    fun edgeAutoPagingDuringSwatchDrag_stopsImmediatelyWhenTrayAutoHides() {
        val red = 0xFFE63946L
        val initialPaletteIndex = PaletteCatalog.curatedGroups.size
        var toolState by mutableStateOf(
            CanvasToolState(
                activeColorArgb = red,
                activePaletteIndex = initialPaletteIndex,
                trayExpanded = true,
                isDrawingActive = false
            )
        )
        val slotPages = listOf(listOf<Long?>(red, null, null, null, null, null, null, null))
        val pageSelections = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = listOf(red),
                    customPalettePages = listOf(listOf(red)),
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
                    onSelectPaletteIndex = { idx ->
                        pageSelections.add(idx)
                        toolState = toolState.copy(activePaletteIndex = idx)
                    },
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

        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        pageSelections.clear()

        val pagerBounds = composeRule.onNodeWithTag("palette_horizontal_pager").getUnclippedBoundsInRoot()
        val swatchBounds = composeRule.onNodeWithTag("custom_palette_swatch_0_0").getUnclippedBoundsInRoot()
        val targetLeftEdgeX = with(composeRule.density) { (pagerBounds.left + 8.dp).toPx() }
        val swatchCenterX = with(composeRule.density) { (swatchBounds.left + swatchBounds.width / 2).toPx() }

        // Start dragging custom swatch and hover in left edge auto-paging zone
        composeRule.onNodeWithTag("custom_palette_swatch_0_0").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 60L)
            moveBy(Offset(targetLeftEdgeX - swatchCenterX, 0f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertIsDisplayed()

        // Interrupt with tray auto-hide before edge auto-paging continues
        composeRule.runOnUiThread { toolState = toolState.copy(isDrawingActive = true) }
        composeRule.waitForIdle()
        val selectionsAtInterrupt = pageSelections.size
        val indexAtInterrupt = toolState.activePaletteIndex

        // Advance clock well past multiple edge-paging intervals -> must NOT keep paging
        composeRule.mainClock.advanceTimeBy(SWATCH_DRAG_EDGE_PAGING_DELAY_MS * 4)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tray_floating_drag_swatch").assertDoesNotExist()
        assertEquals(
            "Edge auto-paging coroutine must stop immediately when tray auto-hides",
            indexAtInterrupt,
            toolState.activePaletteIndex
        )
        assertEquals(
            "No further auto-page callbacks should fire after tray auto-hide",
            selectionsAtInterrupt,
            pageSelections.size
        )
    }

    @Test
    fun canvasScreen_collapsedHandleExpandsOnFingerAndStylusTapOrSwipeWithoutInk_andOutsideBottomEdgeAllowsDirectStylusStroke() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = false))
        val committedStrokes = mutableListOf<CanvasStroke>()
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/1",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(
                        palmRejectionEnabled = false,
                        smartShapeEnabled = false
                    ),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = { committedStrokes += it },
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { toolState = toolState.copy(isDrawingActive = it) },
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
        composeRule.waitForIdle()

        val composeHostView = requireNotNull(rootView) { "Expected LocalView host for MotionEvent dispatch" }

        fun dispatchRootMotion(
            downTime: Long,
            eventTime: Long,
            action: Int,
            x: Float,
            y: Float,
            toolType: Int
        ) {
            composeRule.runOnUiThread {
                val props = arrayOf(MotionEvent.PointerProperties().apply {
                    id = 0
                    this.toolType = toolType
                })
                val coords = arrayOf(MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = 0.6f
                    size = 0.1f
                })
                val ev = MotionEvent.obtain(downTime, eventTime, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
                composeHostView.dispatchTouchEvent(ev)
                ev.recycle()
            }
        }

        val handleBoundsPx = composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val handleCenterX = handleBoundsPx.center.x
        val handleCenterY = handleBoundsPx.center.y
        val swipeUpDistancePx = with(composeRule.density) { 48.dp.toPx() }

        // 1. Finger tap on collapsed handle expands tray with zero canvas strokes
        dispatchRootMotion(1000L, 1000L, MotionEvent.ACTION_DOWN, handleCenterX, handleCenterY, MotionEvent.TOOL_TYPE_FINGER)
        dispatchRootMotion(1000L, 1040L, MotionEvent.ACTION_UP, handleCenterX, handleCenterY, MotionEvent.TOOL_TYPE_FINGER)
        composeRule.waitForIdle()
        assertTrue("Finger tap on collapsed handle must expand tray", toolState.trayExpanded)
        assertTrue("Finger tap on collapsed handle must not commit ink", committedStrokes.isEmpty())

        // 2. Finger upward swipe on collapsed handle expands tray with zero canvas strokes
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        dispatchRootMotion(2000L, 2000L, MotionEvent.ACTION_DOWN, handleCenterX, handleCenterY, MotionEvent.TOOL_TYPE_FINGER)
        dispatchRootMotion(2000L, 2020L, MotionEvent.ACTION_MOVE, handleCenterX, handleCenterY - swipeUpDistancePx * 0.5f, MotionEvent.TOOL_TYPE_FINGER)
        dispatchRootMotion(2000L, 2040L, MotionEvent.ACTION_MOVE, handleCenterX, handleCenterY - swipeUpDistancePx, MotionEvent.TOOL_TYPE_FINGER)
        dispatchRootMotion(2000L, 2060L, MotionEvent.ACTION_UP, handleCenterX, handleCenterY - swipeUpDistancePx, MotionEvent.TOOL_TYPE_FINGER)
        composeRule.waitForIdle()
        assertTrue("Finger upward swipe on collapsed handle must expand tray", toolState.trayExpanded)
        assertTrue("Finger upward swipe on collapsed handle must not commit ink", committedStrokes.isEmpty())

        // 3. Stylus tap on collapsed handle expands tray with zero canvas strokes
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        dispatchRootMotion(3000L, 3000L, MotionEvent.ACTION_DOWN, handleCenterX, handleCenterY, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchRootMotion(3000L, 3040L, MotionEvent.ACTION_UP, handleCenterX, handleCenterY, MotionEvent.TOOL_TYPE_STYLUS)
        composeRule.waitForIdle()
        assertTrue("Stylus tap on collapsed handle must expand tray", toolState.trayExpanded)
        assertTrue("Stylus tap on collapsed handle must not commit ink", committedStrokes.isEmpty())

        // 4. Stylus upward swipe on collapsed handle expands tray with zero canvas strokes
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        dispatchRootMotion(4000L, 4000L, MotionEvent.ACTION_DOWN, handleCenterX, handleCenterY, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchRootMotion(4000L, 4020L, MotionEvent.ACTION_MOVE, handleCenterX, handleCenterY - swipeUpDistancePx * 0.5f, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchRootMotion(4000L, 4040L, MotionEvent.ACTION_MOVE, handleCenterX, handleCenterY - swipeUpDistancePx, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchRootMotion(4000L, 4060L, MotionEvent.ACTION_UP, handleCenterX, handleCenterY - swipeUpDistancePx, MotionEvent.TOOL_TYPE_STYLUS)
        composeRule.waitForIdle()
        assertTrue("Stylus upward swipe on collapsed handle must expand tray", toolState.trayExpanded)
        assertTrue("Stylus upward swipe on collapsed handle must not commit ink", committedStrokes.isEmpty())

        // 5. Stylus stroke along bottom edge OUTSIDE the collapsed handle draws directly without expanding tray
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        val outsideHandleX = (handleBoundsPx.left - with(composeRule.density) { 48.dp.toPx() }).coerceAtLeast(16f)
        dispatchRootMotion(5000L, 5000L, MotionEvent.ACTION_DOWN, outsideHandleX, handleCenterY, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchRootMotion(5000L, 5020L, MotionEvent.ACTION_MOVE, outsideHandleX + 24f, handleCenterY - 60f, MotionEvent.TOOL_TYPE_STYLUS)
        dispatchRootMotion(5000L, 5040L, MotionEvent.ACTION_UP, outsideHandleX + 48f, handleCenterY - 120f, MotionEvent.TOOL_TYPE_STYLUS)
        composeRule.waitForIdle()
        assertFalse("Stylus drawing on bottom edge outside handle must not expand tray", toolState.trayExpanded)
        assertEquals("Stylus drawing on bottom edge outside handle must commit stroke directly", 1, committedStrokes.size)
    }
}
