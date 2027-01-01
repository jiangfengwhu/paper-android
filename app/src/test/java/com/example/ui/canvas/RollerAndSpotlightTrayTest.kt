package com.example.ui.canvas

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.SpotlightMode
import com.example.data.model.StylusPreset
import com.example.engine.RollerPattern
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RollerAndSpotlightTrayTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        RollerPatternSelection.resetForTest()
        SpotlightModeSelection.resetForTest()
    }

    @After
    fun tearDown() {
        RollerPatternSelection.resetForTest()
        SpotlightModeSelection.resetForTest()
    }

    @Test
    fun physicalToolTray_selectsRollerAndSpotlightAndSwitchesRollerPatterns() {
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

        // Initially Fountain Pen is active -> roller pattern bar and spotlight mode bar are hidden
        composeRule.onNodeWithTag("roller_pattern_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("spotlight_mode_bar").assertDoesNotExist()

        // Select Roller tool via testTag and verify Chinese accessibility label
        composeRule.onNodeWithContentDescription("纹理滚轮").assertExists()
        composeRule.onNodeWithTag("tool_roller").performScrollTo().performClick()
        assertEquals(BrushTool.ROLLER, toolState.activeTool)

        // Roller pattern quick bar appears with all 4 patterns
        composeRule.onNodeWithTag("roller_pattern_bar").assertIsDisplayed()
        for (pattern in RollerPattern.entries) {
            composeRule.onNodeWithTag("roller_pattern_${pattern.id}").assertExists()
        }

        // Switch pattern to HALFTONE_GRID and verify shared selection state updates
        composeRule.onNodeWithTag("roller_pattern_${RollerPattern.HALFTONE_GRID.id}")
            .performScrollTo()
            .performClick()
        assertEquals(RollerPattern.HALFTONE_GRID, RollerPatternSelection.current)

        // Select Spotlight tool and verify Chinese accessibility label, roller bar closes, spotlight sub-mode bar opens
        composeRule.onNodeWithContentDescription("聚光标注").assertExists()
        composeRule.onNodeWithTag("tool_spotlight").performScrollTo().performClick()
        assertEquals(BrushTool.SPOTLIGHT, toolState.activeTool)
        composeRule.onNodeWithTag("roller_pattern_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("spotlight_mode_bar").assertIsDisplayed()

        // Verify both sub-modes exist with >= 48dp touch targets and accessibility semantics
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.onNodeWithTag("spotlight_mode_highlight")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("spotlight_mode_restore_dim")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.cd_spotlight_mode_highlight)
        ).assertExists()
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.cd_spotlight_mode_restore_dim)
        ).assertExists()

        // Switch to RESTORE_DIM mode and verify state updates
        composeRule.onNodeWithTag("spotlight_mode_restore_dim").performClick()
        assertEquals(SpotlightMode.RESTORE_DIM, SpotlightModeSelection.current)
        composeRule.onNodeWithTag("spotlight_mode_restore_dim").assertIsSelected()

        // Switch back to HIGHLIGHT mode
        composeRule.onNodeWithTag("spotlight_mode_highlight").performClick()
        assertEquals(SpotlightMode.HIGHLIGHT, SpotlightModeSelection.current)
        composeRule.onNodeWithTag("spotlight_mode_highlight").assertIsSelected()
    }

    @Test
    fun drawingSurfaceView_commitsRollerPatternIdAndSpotlightStroke() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = DrawingSurfaceView(context)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 400, 600)

        var lastCommitted: CanvasStroke? = null
        view.onStrokeCompleted = { lastCommitted = it }

        // 1. Select POLKA_DOTS pattern and draw a Roller stroke
        RollerPatternSelection.select(RollerPattern.POLKA_DOTS)
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.ROLLER,
            colorArgb = 0xFF4783C9L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 80f, 200f, 0)
        val move = MotionEvent.obtain(now, now + 16, MotionEvent.ACTION_MOVE, 240f, 220f, 0)
        val up = MotionEvent.obtain(now, now + 32, MotionEvent.ACTION_UP, 320f, 220f, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(move)
        view.onTouchEvent(up)
        down.recycle()
        move.recycle()
        up.recycle()

        assertNotNull("Expected Roller stroke to be committed", lastCommitted)
        val rollerCommitted = lastCommitted!!
        assertEquals(BrushTool.ROLLER.name, rollerCommitted.tool)
        assertEquals(RollerPattern.POLKA_DOTS.id, rollerCommitted.patternId)

        // 2. Switch to SPOTLIGHT and draw a Spotlight stroke
        lastCommitted = null
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.SPOTLIGHT,
            colorArgb = 0xFF4783C9L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        val t2 = now + 100
        val down2 = MotionEvent.obtain(t2, t2, MotionEvent.ACTION_DOWN, 100f, 300f, 0)
        val move2 = MotionEvent.obtain(t2, t2 + 16, MotionEvent.ACTION_MOVE, 260f, 310f, 0)
        val up2 = MotionEvent.obtain(t2, t2 + 32, MotionEvent.ACTION_UP, 300f, 310f, 0)
        view.onTouchEvent(down2)
        view.onTouchEvent(move2)
        view.onTouchEvent(up2)
        down2.recycle()
        move2.recycle()
        up2.recycle()

        assertNotNull("Expected Spotlight stroke to be committed", lastCommitted)
        assertEquals(BrushTool.SPOTLIGHT.name, lastCommitted!!.tool)
        assertNull("Spotlight stroke should not carry a Roller patternId", lastCommitted!!.patternId)
        assertFalse("Highlight mode must commit spotlightEraseMask == false", lastCommitted!!.spotlightEraseMask)

        // 3. Switch Spotlight to RESTORE_DIM sub-mode and verify committed stroke sets spotlightEraseMask = true
        lastCommitted = null
        SpotlightModeSelection.select(SpotlightMode.RESTORE_DIM)
        val t3 = now + 200
        val down3 = MotionEvent.obtain(t3, t3, MotionEvent.ACTION_DOWN, 120f, 300f, 0)
        val move3 = MotionEvent.obtain(t3, t3 + 16, MotionEvent.ACTION_MOVE, 240f, 305f, 0)
        val up3 = MotionEvent.obtain(t3, t3 + 32, MotionEvent.ACTION_UP, 280f, 305f, 0)
        view.onTouchEvent(down3)
        view.onTouchEvent(move3)
        view.onTouchEvent(up3)
        down3.recycle()
        move3.recycle()
        up3.recycle()

        assertNotNull("Expected Spotlight restore-dim stroke to be committed", lastCommitted)
        assertEquals(BrushTool.SPOTLIGHT.name, lastCommitted!!.tool)
        assertTrue("Restore-dim mode must commit spotlightEraseMask == true", lastCommitted!!.spotlightEraseMask)
    }
}
