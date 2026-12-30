package com.example.ui.canvas

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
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
                    onUndo = { true },
                    onRedo = { true },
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
                    onUndo = { true },
                    onRedo = { true },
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
                            true
                        } else {
                            false
                        }
                    },
                    onRedo = {
                        if (redoStack.isNotEmpty()) {
                            undoStack.addLast(content)
                            content = redoStack.removeLast()
                            canUndo = undoStack.isNotEmpty()
                            canRedo = redoStack.isNotEmpty()
                            true
                        } else {
                            false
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
                    onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> },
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

    @Test
    fun multiFrameDragAndPinch_commitsExactlyOncePerGesture_andCancelDoesNotCommit() {
        val initialPhoto = makePhoto("ph_gesture")
        var content by mutableStateOf(PageContent(photos = listOf(initialPhoto)))
        var toolState by mutableStateOf(CanvasToolState())
        var updateCalls = 0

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
                    onUpdateCollagePhoto = { updated ->
                        updateCalls++
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                    },
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Enter edit mode via top bar shortcut
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("photo_edit_frame_ph_gesture").assertIsDisplayed()

        // 1. Multi-frame drag (5 move steps) -> must commit ONLY ONCE on pointer up
        composeRule.onNodeWithTag("photo_edit_frame_ph_gesture").performTouchInput {
            down(center)
            repeat(5) {
                moveBy(Offset(24f, 18f))
            }
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Multi-frame drag must commit exactly once on pointer up", 1, updateCalls)
        val afterDrag = content.photos.first()
        assertTrue("centerX should move right, was ${afterDrag.centerX}", afterDrag.centerX > initialPhoto.centerX + 0.02f)
        assertTrue("centerY should move down, was ${afterDrag.centerY}", afterDrag.centerY > initialPhoto.centerY + 0.01f)

        // 2. Multi-frame two-finger pinch -> must commit ONLY ONCE on pointer up
        updateCalls = 0
        composeRule.onNodeWithTag("photo_edit_frame_ph_gesture").performTouchInput {
            pinch(
                start0 = center + Offset(-40f, 0f),
                end0 = center + Offset(-90f, 0f),
                start1 = center + Offset(40f, 0f),
                end1 = center + Offset(90f, 0f),
                durationMillis = 200L
            )
        }
        composeRule.waitForIdle()
        assertEquals("Multi-frame pinch must commit exactly once on pointer up", 1, updateCalls)
        val afterPinch = content.photos.first()
        assertTrue("widthNorm should grow after pinch-out, was ${afterPinch.widthNorm}", afterPinch.widthNorm > afterDrag.widthNorm + 0.05f)

        // 3. Cancelled gesture -> must NOT commit and must leave photo unchanged
        updateCalls = 0
        composeRule.onNodeWithTag("photo_edit_frame_ph_gesture").performTouchInput {
            down(center)
            repeat(3) { moveBy(Offset(30f, 20f)) }
            cancel()
        }
        composeRule.waitForIdle()
        assertEquals("Cancelled gesture must not commit", 0, updateCalls)
        assertEquals(afterPinch, content.photos.first())
    }

    @Test
    fun topBarEditPhotosShortcut_showsOnlyWhenPhotosExistAndNotEditing() {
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
                    onUndo = { true },
                    onRedo = { true },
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

        // No photos -> top bar shortcut hidden
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertDoesNotExist()

        // Add photo -> auto-enters edit mode, so top bar shortcut stays hidden while editing
        content = PageContent(photos = listOf(makePhoto("ph_top")))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertDoesNotExist()

        // Exit edit mode -> top bar shortcut appears
        composeRule.onNodeWithTag("photo_edit_done_button").performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed()

        // Tap top bar shortcut -> enters photo edit mode again
        composeRule.onNodeWithTag("canvas_edit_photos_button").performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertDoesNotExist()
    }

    @Test
    fun minimalOvalRotated180Photo_decoupledCapsuleRemainsVisibleClickable_withPR39ButtonsIntact() {
        val tinyOvalPhoto = CollagePhotoItem(
            id = "ph_tiny_oval",
            filePath = "/tmp/tiny.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.16f,
            aspectRatio = 1.0f,
            rotationDeg = 180f,
            cropShape = "FREEHAND_OVAL"
        )
        var content by mutableStateOf(PageContent(photos = listOf(tinyOvalPhoto)))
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
                    onUndo = { true },
                    onRedo = { true },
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
                    onDeleteCollagePhoto = { id ->
                        content = content.copy(photos = content.photos.filterNot { it.id == id })
                    },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("photo_edit_capsule_ph_tiny_oval").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_crop_ph_tiny_oval").assertIsDisplayed().performClick()
        assertEquals("RECT", content.photos.first().cropShape)

        // PR #39 Fill Page button remains visible and functional
        composeRule.onNodeWithTag("photo_edit_fill_page_button").assertIsDisplayed().performClick()
        assertEquals(0.5f, content.photos.first().centerX, 0.001f)
        assertEquals(0.5f, content.photos.first().centerY, 0.001f)
        assertEquals(0f, content.photos.first().rotationDeg, 0.001f)
        assertTrue(content.photos.first().widthNorm >= 1.0f)

        // Delete button on decoupled capsule remains clickable even when photo fills page
        composeRule.onNodeWithTag("photo_edit_delete_ph_tiny_oval").assertIsDisplayed().performClick()
        assertTrue(content.photos.isEmpty())
    }

    @Test
    fun lassoSelectionAndPhotoEditMode_mutuallyExcludeTopFloatingBanners() {
        val photo = makePhoto("ph_mutex")
        var content by mutableStateOf(PageContent(photos = listOf(photo)))
        var toolState by mutableStateOf(
            CanvasToolState(
                activeTool = BrushTool.CUT_LASSO,
                selectedLassoStrokeIds = setOf("s_1", "s_2")
            )
        )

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
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = { ids ->
                        toolState = toolState.copy(selectedLassoStrokeIds = ids)
                    },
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

        // Initially lasso banner is displayed, photo edit banner is absent
        composeRule.onNodeWithTag("lasso_action_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()

        // Enter photo edit mode via top bar shortcut -> lasso selection auto-clears, only photo edit banner shows
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Lasso selection must be cleared on entering photo edit mode", toolState.selectedLassoStrokeIds.isEmpty())
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("lasso_action_banner").assertDoesNotExist()

        // Producing a new lasso selection -> auto-exits photo edit mode, only lasso banner shows
        toolState = toolState.copy(selectedLassoStrokeIds = setOf("s_3"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lasso_action_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
    }

    @Test
    fun photoEditBanner_hasNoDuplicateCropOrDeleteButtons_andCapsuleIsUniqueEntry() {
        val photo = makePhoto("ph_dedup")
        var content by mutableStateOf(PageContent(photos = listOf(photo)))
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
                    onUndo = { true },
                    onRedo = { true },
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
                    onDeleteCollagePhoto = { id ->
                        content = content.copy(photos = content.photos.filterNot { it.id == id })
                    },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Enter photo edit mode -> top banner is shown without duplicate crop/delete chips
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_done_button").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_crop_banner_button").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_delete_banner_button").assertDoesNotExist()

        // Floating capsule is the single entry point for crop & delete
        composeRule.onNodeWithTag("photo_edit_capsule_ph_dedup").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_crop_ph_dedup").assertIsDisplayed().performClick()
        assertEquals("ROUNDED", content.photos.first().cropShape)

        composeRule.onNodeWithTag("photo_edit_delete_ph_dedup").assertIsDisplayed().performClick()
        assertTrue(content.photos.isEmpty())
        composeRule.onNodeWithTag("photo_edit_capsule_ph_dedup").assertDoesNotExist()
    }

    @Test
    fun photoEditCapsule_hidesLayerOrderForSinglePhoto_andShowsBringFrontSendBackForMultiplePhotos() {
        var content by mutableStateOf(PageContent(photos = listOf(makePhoto("ph_a"))))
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
                    onUndo = { true },
                    onRedo = { true },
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
                    onBringCollagePhotoToFront = { id ->
                        val idx = content.photos.indexOfFirst { it.id == id }
                        if (idx >= 0 && idx < content.photos.lastIndex) {
                            val list = content.photos.toMutableList()
                            val moved = list.removeAt(idx)
                            list.add(moved)
                            content = content.copy(photos = list)
                        }
                    },
                    onSendCollagePhotoToBack = { id ->
                        val idx = content.photos.indexOfFirst { it.id == id }
                        if (idx > 0) {
                            val list = content.photos.toMutableList()
                            val moved = list.removeAt(idx)
                            list.add(0, moved)
                            content = content.copy(photos = list)
                        }
                    },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Single photo: enter edit mode -> layer order controls must NOT appear
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("photo_edit_capsule_ph_a").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_bring_front_ph_a").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_send_back_ph_a").assertDoesNotExist()

        // Add second photo -> ph_b is newly added, auto-selected, and on top (index 1 of 2)
        content = content.copy(photos = listOf(makePhoto("ph_a"), makePhoto("ph_b")))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_capsule_ph_b").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_bring_front_ph_b").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("photo_edit_send_back_ph_b").assertIsDisplayed().assertIsEnabled()

        // Send ph_b to back -> order becomes [ph_b, ph_a]; bring_front enabled, send_back disabled
        composeRule.onNodeWithTag("photo_edit_send_back_ph_b").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("ph_b", "ph_a"), content.photos.map { it.id })
        composeRule.onNodeWithTag("photo_edit_bring_front_ph_b").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("photo_edit_send_back_ph_b").assertIsDisplayed().assertIsNotEnabled()

        // Bring ph_b back to front -> order returns to [ph_a, ph_b]
        composeRule.onNodeWithTag("photo_edit_bring_front_ph_b").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("ph_a", "ph_b"), content.photos.map { it.id })
        composeRule.onNodeWithTag("photo_edit_bring_front_ph_b").assertIsNotEnabled()
        composeRule.onNodeWithTag("photo_edit_send_back_ph_b").assertIsEnabled()
    }

    @Test
    fun photoImportEntry_opensSourcePickerWithGalleryAndCamera_andHandlesMissingCameraGracefully() {
        var content by mutableStateOf(PageContent())
        var toolState by mutableStateOf(CanvasToolState())
        val messages = mutableListOf<String>()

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
                    onShowUserMessage = { messages += it },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Open photo drawer -> tap "导入照片" -> source picker dialog opens with gallery & camera
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_pick_photo").performScrollTo().assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("photo_source_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_source_gallery_button").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_source_camera_button").assertIsDisplayed()

        // Tap "拍照插入" in environment without camera app -> dismisses cleanly & notifies user
        composeRule.onNodeWithTag("photo_source_camera_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_source_picker_dialog").assertDoesNotExist()
        assertTrue(
            "Expected friendly no-camera message, got: $messages",
            messages.any { it.contains("相机") }
        )

        // Re-open source picker and cancel -> dismisses cleanly
        composeRule.onNodeWithTag("canvas_add_photo_button").performClick()
        composeRule.onNodeWithTag("drawer_pick_photo").performScrollTo().performClick()
        composeRule.onNodeWithTag("photo_source_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_source_cancel_button").performClick()
        composeRule.onNodeWithTag("photo_source_picker_dialog").assertDoesNotExist()
    }

    private fun makePage(id: String, index: Int = 0) = PageEntity(
        id = id,
        journalId = "j_photo_test",
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        updatedAt = 1000L + index
    )

    private fun dispatchPointerStroke(
        view: DrawingSurfaceView,
        toolType: Int,
        startX: Float = 200f,
        startY: Float = 300f,
        endX: Float = 360f,
        endY: Float = 420f
    ): Boolean {
        val downTime = SystemClock.uptimeMillis()
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            }
        )
        fun obtain(action: Int, eventTime: Long, x: Float, y: Float): MotionEvent {
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = 0.7f
                    size = 0.1f
                }
            )
            return MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                1,
                props,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                0,
                0
            )
        }
        val down = obtain(MotionEvent.ACTION_DOWN, downTime, startX, startY)
        val move = obtain(MotionEvent.ACTION_MOVE, downTime + 16L, endX, endY)
        val up = obtain(MotionEvent.ACTION_UP, downTime + 32L, endX, endY)
        var wasDrawingDuringMove = false
        try {
            view.onTouchEvent(down)
            view.onTouchEvent(move)
            wasDrawingDuringMove = view.isDrawingStrokeForTest()
            view.onTouchEvent(up)
        } finally {
            down.recycle()
            move.recycle()
            up.recycle()
        }
        return wasDrawingDuringMove
    }

    @Test
    fun asyncPageLoadWithExistingPhotos_keepsPhotoEditModeOff_andSubsequentNewPhotoEntersEditMode() {
        val page = makePage("page_existing_photos")
        var isPageLoading by mutableStateOf(true)
        var content by mutableStateOf(PageContent())
        var toolState by mutableStateOf(CanvasToolState())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    isPageLoading = isPageLoading,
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

        // While loading: loading shield is active and photo edit mode is off
        composeRule.onNodeWithTag("canvas_page_loading_shield").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()

        // Async page load finishes with existing photos -> must stay in normal drawing mode
        content = PageContent(photos = listOf(makePhoto("ph_loaded_1")))
        isPageLoading = false
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_page_loading_shield").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_loaded_1").assertDoesNotExist()
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed()

        // User inserts a new photo after load completion -> auto-enters photo edit mode & selects new photo
        content = content.copy(photos = content.photos + makePhoto("ph_added_2"))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_added_2").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_capsule_ph_added_2").assertIsDisplayed()
    }

    @Test
    fun asyncEmptyPageLoad_thenFirstPhotoInserted_autoEntersPhotoEditMode() {
        val page = makePage("page_empty")
        var isPageLoading by mutableStateOf(true)
        var content by mutableStateOf(PageContent())
        var toolState by mutableStateOf(CanvasToolState())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    isPageLoading = isPageLoading,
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

        // Finish loading an empty page
        isPageLoading = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()

        // Insert the very first photo -> must NOT be swallowed as initial baseline
        content = PageContent(photos = listOf(makePhoto("ph_first")))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_first").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_capsule_ph_first").assertIsDisplayed()
    }

    @Test
    fun photoEditMode_tappingOutsidePhotoAndCapsule_exitsCleanlyWithoutDrawingStroke() {
        val page = makePage("page_outside_tap")
        var content by mutableStateOf(PageContent(photos = listOf(makePhoto("ph_center"))))
        var toolState by mutableStateOf(CanvasToolState())
        val completedStrokes = mutableListOf<CanvasStroke>()
        val drawingActiveEvents = mutableListOf<Boolean>()

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = { completedStrokes += it },
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { drawingActiveEvents += it },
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

        // Enter photo edit mode via top bar shortcut
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_outside_scrim").assertIsDisplayed()

        // Tap outside both the centered photo and its floating capsule
        composeRule.onNodeWithTag("photo_edit_outside_scrim").performTouchInput {
            click(Offset(24f, height * 0.72f))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_outside_scrim").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_center").assertDoesNotExist()
        assertTrue(
            "Tapping outside photo in edit mode must not commit any ink stroke",
            completedStrokes.isEmpty()
        )
        assertFalse(
            "Tapping outside photo in edit mode must not activate drawing",
            drawingActiveEvents.any { it }
        )
    }

    @Test
    fun rapidConsecutivePageSwitches_neverFalselyTriggerPhotoEditMode() {
        val page1 = makePage("page_rapid_1", 0)
        val page2 = makePage("page_rapid_2", 1)
        val page3 = makePage("page_rapid_3", 2)
        var currentPage by mutableStateOf(page1)
        var isPageLoading by mutableStateOf(true)
        var content by mutableStateOf(PageContent())
        var toolState by mutableStateOf(CanvasToolState())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = currentPage,
                    pageIndexLabel = "1/3",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    isPageLoading = isPageLoading,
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

        // Load page 1 with a photo
        content = PageContent(photos = listOf(makePhoto("ph_p1")))
        isPageLoading = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()

        // Switch to page 2 (loading) -> rapidly switch to page 3 before page 2 finishes
        currentPage = page2
        isPageLoading = true
        content = PageContent()
        composeRule.waitForIdle()

        currentPage = page3
        isPageLoading = true
        content = PageContent()
        composeRule.waitForIdle()

        // Page 3 finishes loading with two existing photos -> must NOT trigger photo edit mode
        content = PageContent(photos = listOf(makePhoto("ph_p3_a"), makePhoto("ph_p3_b")))
        isPageLoading = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()

        // Switch back to page 1 and finish loading -> must still NOT trigger photo edit mode
        currentPage = page1
        isPageLoading = true
        content = PageContent()
        composeRule.waitForIdle()

        content = PageContent(photos = listOf(makePhoto("ph_p1")))
        isPageLoading = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
    }

    @Test
    fun drawingSurfaceView_photoEditModeBlocksFingerAndStylusStrokes_andRestoresDrawingWhenExited() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val surfaceView = DrawingSurfaceView(context)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
        surfaceView.measure(widthSpec, heightSpec)
        surfaceView.layout(0, 0, 800, 1200)

        val completedStrokes = mutableListOf<CanvasStroke>()
        surfaceView.onStrokeCompleted = { completedStrokes += it }

        fun syncState(photoEditMode: Boolean) {
            surfaceView.updateState(
                strokes = emptyList(),
                photos = listOf(makePhoto("ph_guard")),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = false,
                photoEditMode = photoEditMode
            )
        }

        // While photoEditMode = true, both finger and stylus strokes must be blocked
        syncState(photoEditMode = true)
        val fingerDrewInEditMode = dispatchPointerStroke(surfaceView, MotionEvent.TOOL_TYPE_FINGER)
        val stylusDrewInEditMode = dispatchPointerStroke(surfaceView, MotionEvent.TOOL_TYPE_STYLUS)
        assertFalse("Finger must not start a stroke in photoEditMode", fingerDrewInEditMode)
        assertFalse("Stylus must not start a stroke in photoEditMode", stylusDrewInEditMode)
        assertTrue("No strokes should be committed in photoEditMode", completedStrokes.isEmpty())

        // After exiting photoEditMode, normal drawing resumes
        syncState(photoEditMode = false)
        val fingerDrewAfterExit = dispatchPointerStroke(surfaceView, MotionEvent.TOOL_TYPE_FINGER)
        assertTrue("Finger should start a stroke after exiting photoEditMode", fingerDrewAfterExit)
        assertEquals("Expected 1 committed stroke after exiting photoEditMode", 1, completedStrokes.size)
    }

    @Test
    fun photoEditMode_collapsedTrayHandleTapAndBottomEdgeSwipe_expandTrayWhilePreservingPhotoEditContext() {
        val initialPhoto = makePhoto("ph_recall")
        var content by mutableStateOf(PageContent(photos = listOf(initialPhoto)))
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))
        val committedStrokes = mutableListOf<CanvasStroke>()
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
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
                    onUpdateCollagePhoto = { updated ->
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                    },
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Enter Photo Edit Mode
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_toggle_photo_edit").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()

        // Collapse tray while in Photo Edit Mode -> direct finger tap on collapsed handle expands tray without exiting edit mode
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("collapsed_tray_handle_pill").assertIsDisplayed()
        val handleBoundsPx = composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Direct finger tap on collapsed handle in photo edit mode should expand tray", toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()
        assertTrue("Direct finger tap on collapsed handle must not commit any strokes", committedStrokes.isEmpty())

        // Collapse tray again -> direct finger upward swipe on collapsed handle expands tray without exiting edit mode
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

        assertTrue("Direct finger swipe up on collapsed handle in photo edit mode should expand tray", toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()
        assertTrue("Direct finger swipe up on collapsed handle must not commit any strokes", committedStrokes.isEmpty())

        // Collapse tray again -> stylus tap and stylus upward swipe on collapsed handle expand tray without exiting edit mode
        val composeHostView = requireNotNull(rootView) { "Expected LocalView host for stylus MotionEvent dispatch" }
        fun dispatchStylus(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
            composeRule.runOnUiThread {
                val props = arrayOf(MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_STYLUS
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
        val handleCenterX = handleBoundsPx.center.x
        val handleCenterY = handleBoundsPx.center.y
        val swipeUpDistancePx = with(composeRule.density) { 48.dp.toPx() }

        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        dispatchStylus(1000L, 1000L, MotionEvent.ACTION_DOWN, handleCenterX, handleCenterY)
        dispatchStylus(1000L, 1040L, MotionEvent.ACTION_UP, handleCenterX, handleCenterY)
        composeRule.waitForIdle()
        assertTrue("Stylus tap on collapsed handle in photo edit mode should expand tray", toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()
        assertTrue("Stylus tap on collapsed handle must not commit any strokes", committedStrokes.isEmpty())

        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        dispatchStylus(2000L, 2000L, MotionEvent.ACTION_DOWN, handleCenterX, handleCenterY)
        dispatchStylus(2000L, 2020L, MotionEvent.ACTION_MOVE, handleCenterX, handleCenterY - swipeUpDistancePx * 0.5f)
        dispatchStylus(2000L, 2040L, MotionEvent.ACTION_MOVE, handleCenterX, handleCenterY - swipeUpDistancePx)
        dispatchStylus(2000L, 2060L, MotionEvent.ACTION_UP, handleCenterX, handleCenterY - swipeUpDistancePx)
        composeRule.waitForIdle()
        assertTrue("Stylus upward swipe on collapsed handle in photo edit mode should expand tray", toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()
        assertTrue("Stylus upward swipe on collapsed handle must not commit any strokes", committedStrokes.isEmpty())

        // Collapse tray again -> accessibility OnClick on collapsed handle still expands tray cleanly
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_tray_button")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertTrue("Accessibility OnClick on collapsed handle in photo edit mode should expand tray", toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()
        assertTrue("Tapping collapsed handle must not commit any strokes", committedStrokes.isEmpty())

        // Collapse tray again -> swipe up from bottom edge outside handle on photo edit scrim expands tray
        composeRule.runOnUiThread { toolState = toolState.copy(trayExpanded = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_outside_scrim")
            .assertIsDisplayed()
            .performTouchInput {
                val startX = left + 24.dp.toPx()
                val startY = bottom - 10.dp.toPx()
                swipe(
                    start = Offset(startX, startY),
                    end = Offset(startX, startY - 96.dp.toPx()),
                    durationMillis = 150
                )
            }
        composeRule.waitForIdle()

        assertTrue("Bottom-edge upward swipe in photo edit mode should expand tray", toolState.trayExpanded)
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_recall").assertIsDisplayed()
        assertTrue("Bottom-edge upward swipe in photo edit mode must not commit any strokes", committedStrokes.isEmpty())
    }
}
