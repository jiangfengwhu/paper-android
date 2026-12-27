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
        composeRule.onNodeWithTag("photo_edit_fill_page_button").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_fit_page_button").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_rotate_button").assertIsDisplayed()
    }

    @Test
    fun photoEditMode_fillPageFitPageRotateAndUndoRedo_updatePhotoStateAccurately() {
        val initialWidePhoto = CollagePhotoItem(
            id = "ph_wide",
            filePath = "/tmp/nonexistent_wide.png",
            centerX = 0.35f,
            centerY = 0.40f,
            widthNorm = 0.44f,
            aspectRatio = 16f / 9f,
            rotationDeg = 12f,
            cropShape = "ROUNDED"
        )
        var content by mutableStateOf(PageContent(photos = listOf(initialWidePhoto)))
        val undoStack = ArrayDeque<PageContent>()
        val redoStack = ArrayDeque<PageContent>()
        var canUndo by mutableStateOf(false)
        var canRedo by mutableStateOf(false)
        var toolState by mutableStateOf(CanvasToolState())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = canUndo,
                    canRedo = canRedo,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {
                        if (undoStack.isNotEmpty()) {
                            redoStack.addLast(content)
                            content = undoStack.removeLast()
                            canUndo = undoStack.isNotEmpty()
                            canRedo = redoStack.isNotEmpty()
                        }
                    },
                    onRedo = {
                        if (redoStack.isNotEmpty()) {
                            undoStack.addLast(content)
                            content = redoStack.removeLast()
                            canUndo = undoStack.isNotEmpty()
                            canRedo = redoStack.isNotEmpty()
                        }
                    },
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
                        undoStack.addLast(content)
                        redoStack.clear()
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                        canUndo = undoStack.isNotEmpty()
                        canRedo = redoStack.isNotEmpty()
                    },
                    onDeleteCollagePhoto = { id ->
                        undoStack.addLast(content)
                        redoStack.clear()
                        content = content.copy(photos = content.photos.filterNot { it.id == id })
                        canUndo = undoStack.isNotEmpty()
                        canRedo = redoStack.isNotEmpty()
                    },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Enter photo edit mode via photo drawer
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_toggle_photo_edit").performScrollTo().assertIsDisplayed().performClick()

        // 1. Click "铺满页面" -> centered, unrotated, RECT, widthNorm > 1.0 for 16:9 photo on portrait screen
        composeRule.onNodeWithTag("photo_edit_fill_page_button").assertIsDisplayed().performClick()
        val afterFill = content.photos.first()
        assertEquals(0.5f, afterFill.centerX, 0.001f)
        assertEquals(0.5f, afterFill.centerY, 0.001f)
        assertEquals(0f, afterFill.rotationDeg, 0.001f)
        assertEquals("RECT", afterFill.cropShape)
        org.junit.Assert.assertTrue(
            "16:9 photo filling portrait canvas must have widthNorm > 1.0, was ${afterFill.widthNorm}",
            afterFill.widthNorm > 1.5f
        )

        // 2. Click "适应页面" -> centered, unrotated, RECT, widthNorm <= 1.0
        composeRule.onNodeWithTag("photo_edit_fit_page_button").assertIsDisplayed().performClick()
        val afterFit = content.photos.first()
        assertEquals(0.5f, afterFit.centerX, 0.001f)
        assertEquals(0.5f, afterFit.centerY, 0.001f)
        assertEquals(0f, afterFit.rotationDeg, 0.001f)
        assertEquals("RECT", afterFit.cropShape)
        assertEquals(1.0f, afterFit.widthNorm, 0.001f)

        // 3. Click "旋转 90°" -> rotationDeg becomes 90f
        composeRule.onNodeWithTag("photo_edit_rotate_button").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(90f, content.photos.first().rotationDeg, 0.001f)

        // 4. Undo twice -> restores Fill Page state; Redo -> restores Fit Page state
        composeRule.onNodeWithTag("canvas_undo_button").performClick()
        assertEquals(0f, content.photos.first().rotationDeg, 0.001f)
        composeRule.onNodeWithTag("canvas_undo_button").performClick()
        assertEquals(afterFill.widthNorm, content.photos.first().widthNorm, 0.001f)
        composeRule.onNodeWithTag("canvas_redo_button").performClick()
        assertEquals(afterFit.widthNorm, content.photos.first().widthNorm, 0.001f)
    }
}
