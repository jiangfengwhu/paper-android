package com.example.ui.canvas

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasScreenViewportResetTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun findDrawingSurfaceView(root: View): DrawingSurfaceView? {
        if (root is DrawingSurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findDrawingSurfaceView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun getPrivateFloat(view: DrawingSurfaceView, fieldName: String): Float {
        val field = DrawingSurfaceView::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.getFloat(view)
    }

    private fun setPrivateFloat(view: DrawingSurfaceView, fieldName: String, value: Float) {
        val field = DrawingSurfaceView::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.setFloat(view, value)
    }

    private fun pageEntity(id: String, updatedAt: Long = 1000L): PageEntity {
        return PageEntity(
            id = id,
            journalId = "j_1",
            pageIndex = 0,
            title = "Page $id",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = updatedAt
        )
    }

    @Test
    fun switchingPageId_resetsViewportAndClearsTransientState() {
        var currentPage by mutableStateOf<PageEntity?>(pageEntity("p1"))
        var content by mutableStateOf(PageContent())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = currentPage,
                    pageIndexLabel = "1 / 2",
                    content = content,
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
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)
        assertNotNull("Expected DrawingSurfaceView in CanvasScreen hierarchy", surfaceView)
        surfaceView!!

        // Simulate user zooming and panning on page 1
        composeRule.runOnIdle {
            setPrivateFloat(surfaceView, "viewScale", 2.5f)
            setPrivateFloat(surfaceView, "offsetX", 140f)
            setPrivateFloat(surfaceView, "offsetY", -95f)
            surfaceView.onViewportChanged?.invoke(2.5f, 140f, -95f)
        }
        assertEquals(2.5f, getPrivateFloat(surfaceView, "viewScale"), 0.001f)
        assertEquals(140f, getPrivateFloat(surfaceView, "offsetX"), 0.001f)
        assertEquals(-95f, getPrivateFloat(surfaceView, "offsetY"), 0.001f)

        // Activate eyedropper transient state
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("canvas_eyedropper_button").performClick()
        composeRule.onNodeWithText("吸管取色中 · 在画布任意位置滑动取色").assertIsDisplayed()

        // Flip to page 2
        currentPage = pageEntity("p2")
        composeRule.waitForIdle()

        // Viewport and eyedropper state must both be cleanly reset
        assertEquals(1f, getPrivateFloat(surfaceView, "viewScale"), 0.001f)
        assertEquals(0f, getPrivateFloat(surfaceView, "offsetX"), 0.001f)
        assertEquals(0f, getPrivateFloat(surfaceView, "offsetY"), 0.001f)
        composeRule.onNodeWithText("吸管取色中 · 在画布任意位置滑动取色").assertDoesNotExist()
    }

    @Test
    fun recomposingWithSamePageId_doesNotResetViewport() {
        var currentPage by mutableStateOf<PageEntity?>(pageEntity("p1", updatedAt = 1000L))
        var content by mutableStateOf(PageContent())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = currentPage,
                    pageIndexLabel = "1 / 2",
                    content = content,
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
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)!!

        // Simulate user zooming and panning on page 1
        composeRule.runOnIdle {
            setPrivateFloat(surfaceView, "viewScale", 2.2f)
            setPrivateFloat(surfaceView, "offsetX", 85f)
            setPrivateFloat(surfaceView, "offsetY", -45f)
            surfaceView.onViewportChanged?.invoke(2.2f, 85f, -45f)
        }

        // Recompose with updated page metadata & new stroke, but SAME page?.id
        currentPage = pageEntity("p1", updatedAt = 2000L)
        content = PageContent(
            strokes = listOf(
                CanvasStroke(
                    id = "s1",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF1F1C19L,
                    baseSize = 4f,
                    points = listOf(StrokePoint(0.2f, 0.2f, 0.5f, 0f))
                )
            )
        )
        composeRule.waitForIdle()

        // Viewport must remain untouched
        assertEquals(2.2f, getPrivateFloat(surfaceView, "viewScale"), 0.001f)
        assertEquals(85f, getPrivateFloat(surfaceView, "offsetX"), 0.001f)
        assertEquals(-45f, getPrivateFloat(surfaceView, "offsetY"), 0.001f)
    }
}
