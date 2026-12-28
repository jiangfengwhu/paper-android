package com.example.ui.canvas

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasBackHandlerAndRulerResetTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        CanvasRulerSelection.resetForTest()
        RollerPatternSelection.resetForTest()
    }

    @After
    fun tearDown() {
        CanvasRulerSelection.resetForTest()
        RollerPatternSelection.resetForTest()
    }

    private fun pressSystemBack() {
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    private fun samplePage(id: String): PageEntity = PageEntity(
        id = id,
        journalId = "j_1",
        pageIndex = 0,
        title = "Page $id",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        updatedAt = 1000L
    )

    @Test
    fun canvasBackHandler_exitsEyedropperThenLassoThenRulerBeforeLeavingCanvas() {
        var toolState by mutableStateOf(CanvasToolState())
        var backToPagesCount = 0

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = samplePage("p1"),
                    pageIndexLabel = "1 / 2",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = { backToPagesCount++ },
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
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = { toolState = toolState.copy(showColorMixer = it) },
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = { toolState = toolState.copy(selectedLassoStrokeIds = it) },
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

        // 1. Activate eyedropper + physical ruler simultaneously; back should close eyedropper first
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("canvas_eyedropper_button").performClick()
        composeRule.onNodeWithText("吸管取色中 · 在画布任意位置滑动取色").assertIsDisplayed()
        composeRule.runOnIdle { CanvasRulerSelection.setActive(true) }
        composeRule.waitForIdle()
        assertTrue(CanvasRulerSelection.current)

        pressSystemBack()
        composeRule.onNodeWithText("吸管取色中 · 在画布任意位置滑动取色").assertDoesNotExist()
        assertTrue("Ruler should remain active while exiting eyedropper", CanvasRulerSelection.current)
        assertEquals(0, backToPagesCount)

        // 2. Activate lasso selection while ruler is active; back should clear lasso selection before ruler
        toolState = toolState.copy(selectedLassoStrokeIds = setOf("stroke_1"))
        composeRule.waitForIdle()

        pressSystemBack()
        assertTrue("Lasso selection should be cleared on back", toolState.selectedLassoStrokeIds.isEmpty())
        assertTrue("Ruler should still be active after clearing lasso selection", CanvasRulerSelection.current)
        assertEquals(0, backToPagesCount)

        // 3. Next back press should deactivate physical ruler without leaving canvas
        pressSystemBack()
        assertFalse("Ruler should be deactivated on back", CanvasRulerSelection.current)
        assertEquals(0, backToPagesCount)

        // 4. Final back press with no active transient modes should navigate back to pages
        pressSystemBack()
        assertEquals(1, backToPagesCount)
    }

    @Test
    fun canvasScreen_switchingPageId_resetsRulerActiveState() {
        var currentPage by mutableStateOf<PageEntity?>(samplePage("p1"))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = currentPage,
                    pageIndexLabel = "1 / 2",
                    content = PageContent(),
                    toolState = CanvasToolState(),
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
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

        composeRule.runOnIdle { CanvasRulerSelection.setActive(true) }
        assertTrue(CanvasRulerSelection.current)

        currentPage = samplePage("p2")
        composeRule.waitForIdle()

        assertFalse("Switching page must reset CanvasRulerSelection", CanvasRulerSelection.current)
    }

    @Test
    fun physicalToolTray_onDispose_resetsRulerActiveAndPhotoEditMode() {
        var showTray by mutableStateOf(true)

        composeRule.setContent {
            InkPaperTheme {
                if (showTray) {
                    PhysicalToolTray(
                        toolState = CanvasToolState(),
                        favoriteColors = emptyList(),
                        currentTemplate = PaperTemplate.PURE_WHITE,
                        grainEnabled = true,
                        pageBackgroundArgb = null,
                        pageIndexLabel = "1/4",
                        palmRejectionEnabled = false,
                        isEyedropperActive = false,
                        isPhotoEditMode = true,
                        onToggleEyedropper = {},
                        onSelectTool = {},
                        onToggleEraserSoftness = {},
                        onSelectColor = {},
                        onSelectPaletteIndex = {},
                        onOpenColorMixer = {},
                        onSetTrayExpanded = {},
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

        composeRule.runOnIdle { CanvasRulerSelection.setActive(true) }
        assertTrue(CanvasRulerSelection.current)
        assertTrue(CanvasRulerSelection.currentPhotoEditMode)

        showTray = false
        composeRule.waitForIdle()

        assertFalse("Disposing PhysicalToolTray must reset ruler active state", CanvasRulerSelection.current)
        assertFalse("Disposing PhysicalToolTray must reset photo edit mode", CanvasRulerSelection.currentPhotoEditMode)
    }
}
