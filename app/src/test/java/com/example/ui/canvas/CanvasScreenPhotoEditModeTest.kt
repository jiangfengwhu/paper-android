package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasScreenPhotoEditModeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun makePhoto(id: String, cropShape: String = "RECT") = CollagePhotoItem(
        id = id,
        filePath = "/tmp/nonexistent_$id.png",
        centerX = 0.5f,
        centerY = 0.45f,
        widthNorm = 0.44f,
        aspectRatio = 1.0f,
        rotationDeg = 0f,
        cropShape = cropShape
    )

    @Test
    fun normalMode_hasNoBlockingPhotoOverlay_andToolbarTogglesPhotoEditMode() {
        val initialPhoto = makePhoto("ph_existing")
        var content by mutableStateOf(PageContent(photos = listOf(initialPhoto)))
        var toolState by mutableStateOf(CanvasToolState())
        var deletedId: String? = null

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
                    onUndo = {},
                    onRedo = {},
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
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
                    onLassoTransformCommitted = { _, _, _, _, _, _, _ -> },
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
                    onDeleteCollagePhoto = { id ->
                        deletedId = id
                        content = content.copy(photos = content.photos.filterNot { it.id == id })
                    },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Normal drawing mode: NO photo overlay blocking DrawingSurfaceView touches
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_existing").assertDoesNotExist()

        // Open Photo drawer and manually enter Photo Edit Mode
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_toggle_photo_edit").performScrollTo().assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_existing").assertIsDisplayed()

        // Cycle crop shape: RECT -> ROUNDED -> FREEHAND_OVAL -> RECT
        composeRule.onNodeWithTag("photo_edit_crop_ph_existing").assertIsDisplayed().performClick()
        assertEquals("ROUNDED", content.photos.first().cropShape)
        composeRule.onNodeWithTag("photo_edit_crop_ph_existing").performClick()
        assertEquals("FREEHAND_OVAL", content.photos.first().cropShape)

        // Tap Done ("完成") -> exits Photo Edit Mode and removes overlay
        composeRule.onNodeWithTag("photo_edit_done_button").performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_existing").assertDoesNotExist()

        // Re-enter edit mode and switch to Pencil tool -> auto-exits Photo Edit Mode
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_toggle_photo_edit").performScrollTo().performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()

        composeRule.onNodeWithTag("tool_pencil").performScrollTo().performClick()
        assertEquals(BrushTool.PENCIL, toolState.activeTool)
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_existing").assertDoesNotExist()

        // Re-enter edit mode and delete the photo -> auto-exits Photo Edit Mode
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_toggle_photo_edit").performScrollTo().performClick()
        composeRule.onNodeWithTag("photo_edit_delete_ph_existing").performClick()
        assertEquals("ph_existing", deletedId)
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
    }

    @Test
    fun importingNewPhoto_autoActivatesPhotoEditMode() {
        var content by mutableStateOf(PageContent())
        var toolState by mutableStateOf(CanvasToolState())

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
                    onUndo = {},
                    onRedo = {},
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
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
                    onLassoTransformCommitted = { _, _, _, _, _, _, _ -> },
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

        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()

        // Simulate photo import completing and appending a new CollagePhotoItem
        content = content.copy(photos = listOf(makePhoto("ph_new_import")))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_new_import").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_crop_ph_new_import").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_delete_ph_new_import").assertIsDisplayed()
    }
}
