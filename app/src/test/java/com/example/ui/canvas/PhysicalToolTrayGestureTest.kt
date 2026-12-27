package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
}
