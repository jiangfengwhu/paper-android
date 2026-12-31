package com.example.ui.canvas

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.engine.CollagePhotoRenderer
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
class CanvasScreenPhotoCropAndScissorsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun makePhoto(id: String) = CollagePhotoItem(
        id = id,
        filePath = "/tmp/nonexistent_$id.png",
        centerX = 0.5f,
        centerY = 0.5f,
        widthNorm = 0.50f,
        aspectRatio = 1.0f,
        rotationDeg = 0f,
        cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT
    )

    private fun pressSystemBack() {
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun inPlaceCropSubMode_dragHandlesResetCropAndTwoLevelBackExit() {
        var content by mutableStateOf(PageContent(photos = listOf(makePhoto("ph_crop"))))
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = false))
        var backToPagesCount = 0

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/1",
                    content = content,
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
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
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
                    onUpdateCollagePhoto = { updated ->
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                    },
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> },
                    autoEditPhotoId = "ph_crop"
                )
            }
        }
        composeRule.waitForIdle()

        // Photo edit mode is active with separate Rect Crop vs Shape Mask controls in floating capsule
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_rect_crop_ph_crop").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_crop_ph_crop").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_scissors_ph_crop").assertIsDisplayed()

        // Clicking shape mask button cycles cropShape WITHOUT entering crop sub-mode
        composeRule.onNodeWithTag("photo_edit_crop_ph_crop").performClick()
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_ROUNDED, content.photos.first().cropShape)
        composeRule.onNodeWithTag("photo_rect_crop_overlay_ph_crop").assertDoesNotExist()

        // Clicking rectangular crop button enters in-place crop sub-mode with 8 handles
        composeRule.onNodeWithTag("photo_edit_rect_crop_ph_crop").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_rect_crop_overlay_ph_crop").assertIsDisplayed()
        for (handle in CollagePhotoRenderer.RectCropHandle.entries) {
            composeRule.onNodeWithTag("photo_crop_handle_${handle.name.lowercase()}").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("photo_edit_crop_done_button").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_reset_crop_button").assertIsDisplayed()

        // Drag LEFT handle inward (+90 px right) -> increases cropLeft and shrinks widthNorm
        val beforeWidth = content.photos.first().widthNorm
        composeRule.onNodeWithTag("photo_crop_handle_left").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(90f, 0f),
                durationMillis = 150
            )
        }
        composeRule.waitForIdle()
        val afterLeftDrag = content.photos.first()
        assertTrue("Expected cropLeft > 0.05f, got ${afterLeftDrag.cropLeft}", afterLeftDrag.cropLeft > 0.05f)
        assertEquals(1f, afterLeftDrag.cropRight, 1e-4f)
        assertTrue("Expected widthNorm to shrink", afterLeftDrag.widthNorm < beforeWidth)

        // Tap Reset Crop ("还原裁切") -> restores full bounds (0, 0, 1, 1)
        composeRule.onNodeWithTag("photo_edit_reset_crop_button").performClick()
        composeRule.waitForIdle()
        val afterReset = content.photos.first()
        assertEquals(0f, afterReset.cropLeft, 1e-4f)
        assertEquals(0f, afterReset.cropTop, 1e-4f)
        assertEquals(1f, afterReset.cropRight, 1e-4f)
        assertEquals(1f, afterReset.cropBottom, 1e-4f)

        // First system Back exits crop sub-mode while staying in photo edit mode
        pressSystemBack()
        composeRule.onNodeWithTag("photo_rect_crop_overlay_ph_crop").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_crop").assertIsDisplayed()
        assertEquals(0, backToPagesCount)

        // Second system Back exits photo edit mode without leaving canvas
        pressSystemBack()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_crop").assertDoesNotExist()
        assertEquals(0, backToPagesCount)
    }

    @Test
    fun photoEditBannerAndCapsuleScissorsEntries_exitPhotoEditAndActivateCutLassoWithoutExpandingTray() {
        var content by mutableStateOf(PageContent(photos = listOf(makePhoto("ph_cut"))))
        var toolState by mutableStateOf(CanvasToolState(activeTool = BrushTool.FOUNTAIN_PEN, trayExpanded = false))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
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
                    onUpdateCollagePhoto = { updated ->
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                    },
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> },
                    autoEditPhotoId = "ph_cut"
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Click Scissors in floating capsule -> exits photo edit mode & activates CUT_LASSO without expanding tray
        composeRule.onNodeWithTag("photo_edit_scissors_ph_cut").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(BrushTool.CUT_LASSO, toolState.activeTool)
        assertFalse(toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_cut").assertDoesNotExist()

        // 2. Switch back to Fountain Pen, re-enter photo edit mode, and click Scissors in top banner
        toolState = toolState.copy(activeTool = BrushTool.FOUNTAIN_PEN)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()

        composeRule.onNodeWithTag("photo_edit_scissors_banner_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(BrushTool.CUT_LASSO, toolState.activeTool)
        assertFalse(toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_cut").assertDoesNotExist()
    }
}
