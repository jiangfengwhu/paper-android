package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.model.BrushTool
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
    fun collapsedCapsule_supportsSwipeUpToExpandAndClickToExpand() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = false))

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

        // Short upward drag (past touchSlop, but < 24.dp drag distance) should NOT expand the tray
        composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .performTouchInput {
                val start = center
                swipeUp(
                    startY = start.y,
                    endY = start.y - (viewConfiguration.touchSlop + 12.dp.toPx()),
                    durationMillis = 120
                )
            }
        composeRule.waitForIdle()
        assertFalse("Short upward swipe below 24dp must keep tray collapsed", toolState.trayExpanded)

        // Upward drag (> 24.dp beyond touchSlop) should expand the tray
        composeRule.onNodeWithTag("show_tray_button")
            .performTouchInput {
                val start = center
                swipeUp(
                    startY = start.y,
                    endY = start.y - (viewConfiguration.touchSlop + 36.dp.toPx()),
                    durationMillis = 160
                )
            }
        composeRule.waitForIdle()
        assertTrue("Upward swipe over 24dp should expand tray", toolState.trayExpanded)

        // Collapse via state, then verify tap-to-expand still works
        composeRule.runOnUiThread {
            toolState = toolState.copy(trayExpanded = false)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_tray_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Click on collapsed capsule must still expand tray", toolState.trayExpanded)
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
}
