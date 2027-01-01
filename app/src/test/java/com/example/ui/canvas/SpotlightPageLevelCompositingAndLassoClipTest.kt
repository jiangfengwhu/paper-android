package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.ExportEngine
import com.example.engine.StrokeRenderer
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpotlightPageLevelCompositingAndLassoClipTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun makeClosedSpotlightLoop(
        id: String,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float = rx,
        baseSize: Float = 34f,
        steps: Int = 28
    ): CanvasStroke {
        val pts = (0..steps).map { i ->
            val angle = (2.0 * PI * i / steps).toFloat()
            StrokePoint(
                x = cx + cos(angle) * rx,
                y = cy + sin(angle) * ry,
                pressure = 0.7f,
                tilt = 0f,
                orientation = 0f,
                timestamp = 100L + i * 10L
            )
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = baseSize,
            opacity = 1f,
            points = pts
        )
    }

    private fun makeRectStrokePoints(left: Float, top: Float, right: Float, bottom: Float): List<StrokePoint> = listOf(
        StrokePoint(left, top, 0.7f, timestamp = 0L),
        StrokePoint(right, top, 0.7f, timestamp = 10L),
        StrokePoint(right, bottom, 0.7f, timestamp = 20L),
        StrokePoint(left, bottom, 0.7f, timestamp = 30L)
    )

    private fun createMeasuredView(
        width: Int = 400,
        height: Int = 400,
        strokes: List<CanvasStroke> = emptyList(),
        notes: List<CanvasTextNote> = emptyList(),
        loupeActive: Boolean = false,
        loupeMagnification: Float = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION,
        deferSpotlightOverlayToTopLayer: Boolean = false
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.deferSpotlightOverlayToTopLayer = deferSpotlightOverlayToTopLayer
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        view.updateState(
            strokes = strokes,
            photos = emptyList(),
            notes = notes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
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
            loupeActive = loupeActive,
            loupeMagnification = loupeMagnification
        )
        return view
    }

    // =========================================================================
    // 1. Four-Pipeline Visual Parity: Export, Eyedropper, Loupe (HD & Regular),
    //    and Deferred Top-Level Spotlight Overlay
    // =========================================================================

    @Test
    fun mixedNoteAndSpotlight_fourPipelinesDimUnfocusedNoteAndPreserveFocusedNote() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 400
        val h = 400

        // Bright red background-tinted notes so note pixels are unambiguously distinguishable from white paper.
        // Original tint: 0xFFFF2828 (R=255, G=40, B=40).
        // Under 55% black spotlight dimming (alpha=140/255): expected R ~ 255 * (1 - 140/255) = 115.
        val unfocusedNote = CanvasTextNote(
            id = "note_unfocused",
            text = "Unfocused Note",
            x = 0.08f,
            y = 0.10f,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFFFF2828L,
            fontSizeSp = 20f,
            backgroundTintArgb = 0xFFFF2828L,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val focusedNote = CanvasTextNote(
            id = "note_focused",
            text = "Focused Note",
            x = 0.56f,
            y = 0.58f,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFFFF2828L,
            fontSizeSp = 20f,
            backgroundTintArgb = 0xFFFF2828L,
            blockStyle = NoteBlockStyle.BODY.name
        )
        // Closed spotlight loop covering the lower-right quadrant (focusedNote), leaving upper-left (unfocusedNote) dimmed.
        val spotlightLoop = makeClosedSpotlightLoop(
            id = "spot_focus_note",
            cx = 0.72f,
            cy = 0.66f,
            rx = 0.24f,
            ry = 0.20f,
            baseSize = 36f
        )
        val content = PageContent(
            strokes = listOf(spotlightLoop),
            notes = listOf(unfocusedNote, focusedNote),
            pageBackgroundArgb = 0xFFFFFFFFL
        )

        // Probe coordinates well inside each note's padded background box
        val unfocusedX = (0.14f * w).toInt()
        val unfocusedY = (0.13f * h).toInt()
        val focusedX = (0.64f * w).toInt()
        val focusedY = (0.61f * h).toInt()

        // Pipeline A: Offline Export (ExportEngine.renderPageToBitmap)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        val expUnfocused = exportBmp.getPixel(unfocusedX, unfocusedY)
        val expFocused = exportBmp.getPixel(focusedX, focusedY)
        assertTrue(
            "Export unfocused note must be dimmed red (~R=115, G~18), got RGB(${Color.red(expUnfocused)},${Color.green(expUnfocused)},${Color.blue(expUnfocused)})",
            Color.red(expUnfocused) in 90..140 && Color.red(expUnfocused) - Color.blue(expUnfocused) > 60
        )
        assertTrue(
            "Export focused note must retain full red brightness (>=235), got RGB(${Color.red(expFocused)},${Color.green(expFocused)},${Color.blue(expFocused)})",
            Color.red(expFocused) >= 235 && Color.red(expFocused) - Color.blue(expFocused) > 150
        )

        // Pipeline B: Eyedropper (DrawingSurfaceView.sampleCompositedColorAt)
        val surfaceView = createMeasuredView(
            width = w,
            height = h,
            strokes = content.strokes,
            notes = content.notes,
            deferSpotlightOverlayToTopLayer = true
        )
        val eyeUnfocused = surfaceView.sampleCompositedColorAt(unfocusedX.toFloat(), unfocusedY.toFloat())
        val eyeFocused = surfaceView.sampleCompositedColorAt(focusedX.toFloat(), focusedY.toFloat())
        assertTrue(
            "Eyedropper unfocused note must match Export dimmed brightness: eye=${Color.red(eyeUnfocused)}, exp=${Color.red(expUnfocused)}",
            abs(Color.red(eyeUnfocused) - Color.red(expUnfocused)) <= 6
        )
        assertTrue(
            "Eyedropper focused note must match Export full brightness: eye=${Color.red(eyeFocused)}, exp=${Color.red(expFocused)}",
            abs(Color.red(eyeFocused) - Color.red(expFocused)) <= 6
        )

        // Pipeline C: Deferred Top-Level Spotlight Overlay (live canvas architecture)
        val liveCanvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val liveCanvas = Canvas(liveCanvasBmp)
        // 1. DrawingSurfaceView skips spotlight when deferSpotlightOverlayToTopLayer = true
        surfaceView.draw(liveCanvas)
        val preOverlayUnfocusedCorner = liveCanvasBmp.getPixel(12, 12)
        assertTrue(
            "Deferred DrawingSurfaceView must NOT double-dim before top-level overlay, got R=${Color.red(preOverlayUnfocusedCorner)}",
            Color.red(preOverlayUnfocusedCorner) >= 245
        )
        // 2. Simulate FloatingTextNotesLayer drawing above DrawingSurfaceView, then TopLevelSpotlightOverlay on top
        val notePaint = android.graphics.Paint().apply { color = 0xFFFF2828.toInt() }
        liveCanvas.drawRect(unfocusedX - 10f, unfocusedY - 10f, unfocusedX + 10f, unfocusedY + 10f, notePaint)
        liveCanvas.drawRect(focusedX - 10f, focusedY - 10f, focusedX + 10f, focusedY + 10f, notePaint)
        val rebuildsBeforeExternal = surfaceView.totalSpotlightMaskRebuildsForTest
        surfaceView.drawSpotlightOverlayToExternalCanvas(liveCanvas, w.toFloat(), h.toFloat())
        assertEquals(
            "Top-level spotlight overlay must reuse cached spotlightMaskBitmap without extra rebuilds",
            rebuildsBeforeExternal,
            surfaceView.totalSpotlightMaskRebuildsForTest
        )
        val liveUnfocused = liveCanvasBmp.getPixel(unfocusedX, unfocusedY)
        val liveFocused = liveCanvasBmp.getPixel(focusedX, focusedY)
        assertTrue(
            "Live top-level overlay unfocused note must match Export & Eyedropper: live=${Color.red(liveUnfocused)}, exp=${Color.red(expUnfocused)}",
            abs(Color.red(liveUnfocused) - Color.red(expUnfocused)) <= 6
        )
        assertTrue(
            "Live top-level overlay focused note must stay full bright: live=${Color.red(liveFocused)}",
            Color.red(liveFocused) >= 235
        )

        // Pipeline D1: Zoom Loupe HD Vector path (magnification = 3.0f -> effectiveScale > 1.35f)
        val hdLoupeView = createMeasuredView(
            width = w,
            height = h,
            strokes = content.strokes,
            notes = content.notes,
            loupeActive = true,
            loupeMagnification = 3.0f
        )
        hdLoupeView.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = unfocusedX.toFloat() / w,
                centerYNorm = unfocusedY.toFloat() / h,
                magnification = 3.0f
            )
        )
        val hdLoupeBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        hdLoupeView.draw(Canvas(hdLoupeBmp))
        assertTrue("Expected HD vector loupe path at 3x magnification", hdLoupeView.lastLoupeRenderUsedHdVectorForTest)
        // Probe 10px away from the loupe center reticle crosshair (still well inside the 3x-magnified note)
        val hdUnfocusedPx = hdLoupeBmp.getPixel(unfocusedX + 10, unfocusedY + 10)
        assertTrue(
            "HD loupe unfocused note must be dimmed (~R=115), got RGB(${Color.red(hdUnfocusedPx)},${Color.green(hdUnfocusedPx)},${Color.blue(hdUnfocusedPx)})",
            Color.red(hdUnfocusedPx) in 90..140 && Color.red(hdUnfocusedPx) - Color.blue(hdUnfocusedPx) > 60
        )

        // Move HD loupe over focused note -> must remain bright red
        hdLoupeView.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = focusedX.toFloat() / w,
                centerYNorm = focusedY.toFloat() / h,
                magnification = 3.0f
            )
        )
        hdLoupeView.draw(Canvas(hdLoupeBmp))
        val hdFocusedPx = hdLoupeBmp.getPixel(focusedX + 10, focusedY + 10)
        assertTrue(
            "HD loupe focused note must remain full brightness (>=235), got RGB(${Color.red(hdFocusedPx)},${Color.green(hdFocusedPx)},${Color.blue(hdFocusedPx)})",
            Color.red(hdFocusedPx) >= 235 && Color.red(hdFocusedPx) - Color.blue(hdFocusedPx) > 150
        )

        // Pipeline D2: Zoom Loupe Regular (non-HD) path (magnification = 1.2f <= 1.35f)
        val regularLoupeView = createMeasuredView(
            width = w,
            height = h,
            strokes = content.strokes,
            notes = content.notes,
            loupeActive = true,
            loupeMagnification = 1.2f
        )
        regularLoupeView.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = unfocusedX.toFloat() / w,
                centerYNorm = unfocusedY.toFloat() / h,
                magnification = 1.2f
            )
        )
        val regLoupeBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        regularLoupeView.draw(Canvas(regLoupeBmp))
        assertFalse("Expected regular loupe path at 1.2x magnification", regularLoupeView.lastLoupeRenderUsedHdVectorForTest)
        val regUnfocusedPx = regLoupeBmp.getPixel(unfocusedX + 6, unfocusedY + 2)
        assertTrue(
            "Regular loupe unfocused note must be dimmed (~R=115), got RGB(${Color.red(regUnfocusedPx)},${Color.green(regUnfocusedPx)},${Color.blue(regUnfocusedPx)})",
            Color.red(regUnfocusedPx) in 90..140 && Color.red(regUnfocusedPx) - Color.blue(regUnfocusedPx) > 60
        )

        exportBmp.recycle()
        liveCanvasBmp.recycle()
        hdLoupeBmp.recycle()
        regLoupeBmp.recycle()
    }

    @Test
    fun transparentPngExport_withSpotlightAndNotes_preservesZeroAlphaOutsideContent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 320
        val note = CanvasTextNote(
            id = "n_trans",
            text = "Transparent Note",
            x = 0.15f,
            y = 0.15f,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 18f,
            backgroundTintArgb = 0xFFFFE066L,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val spotlight = makeClosedSpotlightLoop("spot_trans", cx = 0.75f, cy = 0.75f, rx = 0.15f)
        val content = PageContent(
            strokes = listOf(spotlight),
            notes = listOf(note),
            pageBackgroundArgb = 0xFFFFFFFFL
        )

        val transparentBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = w,
            height = h
        )
        // Uncovered corner outside both note and spotlight must remain completely transparent (alpha == 0)
        assertEquals(
            "Transparent PNG export must skip spotlight dimming mask so uncovered pixels stay alpha == 0",
            0,
            Color.alpha(transparentBmp.getPixel(10, h - 10))
        )
        // Note pixel must remain opaque and undimmed (bright yellow R~255)
        val notePx = transparentBmp.getPixel((0.22f * w).toInt(), (0.18f * h).toInt())
        assertEquals("Note pixel should remain opaque", 255, Color.alpha(notePx))
        assertTrue("Note pixel in transparent export must not be dimmed by spotlight, got R=${Color.red(notePx)}", Color.red(notePx) >= 235)
        transparentBmp.recycle()
    }

    @Test
    fun noSpotlightPage_hasZeroSpotlightMaskAllocation() {
        val note = CanvasTextNote(
            id = "n_plain",
            text = "Plain Note",
            x = 0.2f,
            y = 0.2f
        )
        val view = createMeasuredView(
            width = 320,
            height = 320,
            strokes = emptyList(),
            notes = listOf(note),
            deferSpotlightOverlayToTopLayer = false
        )
        val bmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        assertFalse(view.hasActiveSpotlightOverlay())
        assertNull("Page without spotlight strokes must not allocate spotlightMaskBitmap", view.getSpotlightMaskBitmapForTest())
        assertEquals(0, view.totalSpotlightMaskRebuildsForTest)
        bmp.recycle()
    }

    // =========================================================================
    // 2. CanvasScreen Top-Level Overlay: Zero Overhead When Absent,
    //    Touch Passthrough for Notes, Editor & Photo Crop Above Overlay
    // =========================================================================

    @Test
    fun canvasScreen_spotlightOverlay_zeroOverheadWhenAbsent_passthroughToNotes_andEditorAndCropAboveOverlay() {
        val note = CanvasTextNote(
            id = "note_interactive",
            text = "Line One\nLine Two",
            x = 0.15f,
            y = 0.25f,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 18f,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val photo = CollagePhotoItem(
            id = "photo_spot",
            filePath = "/tmp/nonexistent_spotlight_test_photo.png",
            centerX = 0.65f,
            centerY = 0.65f,
            widthNorm = 0.35f,
            aspectRatio = 1.0f
        )
        val spotlight = makeClosedSpotlightLoop("spot_ui", cx = 0.70f, cy = 0.70f, rx = 0.18f)

        var content by mutableStateOf(PageContent(notes = listOf(note), photos = listOf(photo)))
        var toolState by mutableStateOf(CanvasToolState(activeTool = BrushTool.FOUNTAIN_PEN, trayExpanded = false))
        var styleSaveCount = 0
        var movedNoteId: String? = null
        var autoEditPhotoId by mutableStateOf<String?>(null)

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
                        content = content.copy(photos = content.photos.map { if (it.id == updated.id) updated else it })
                    },
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, text, _, _, _, _ ->
                        styleSaveCount++
                        content = content.copy(notes = content.notes.map { it.copy(text = text) })
                    },
                    onSaveTextNoteWithStyle = { _, text, _, _, _, _, style ->
                        styleSaveCount++
                        content = content.copy(notes = content.notes.map { it.copy(text = text, blockStyle = style.name) })
                    },
                    onMoveTextNote = { id, nx, ny ->
                        movedNoteId = id
                        content = content.copy(notes = content.notes.map { if (it.id == id) it.copy(x = nx, y = ny) else it })
                    },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> },
                    autoEditPhotoId = autoEditPhotoId
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Without spotlight strokes, top_level_spotlight_overlay must NOT be composed (zero overhead)
        composeRule.onNodeWithTag("top_level_spotlight_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("floating_text_notes_layer").assertIsDisplayed()

        // 2. Add spotlight stroke -> top_level_spotlight_overlay is now composed above FloatingTextNotesLayer
        content = content.copy(strokes = listOf(spotlight))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("top_level_spotlight_overlay").assertIsDisplayed()

        // 3. Per-line horizontal swipe on note must pass right through spotlight overlay and cycle line style
        composeRule.onNodeWithText("Line One").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue("Horizontal swipe on note must not be blocked by spotlight overlay", styleSaveCount >= 1)

        // 4. Dragging the note must pass through spotlight overlay and invoke onMoveTextNote
        composeRule.onNodeWithTag("floating_text_note_note_interactive").performTouchInput {
            down(center)
            moveBy(Offset(40f, 60f))
            moveBy(Offset(40f, 60f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Dragging note must not be blocked by spotlight overlay", "note_interactive", movedNoteId)

        // 5. Tapping the note must open InlineCanvasTextNoteEditor cleanly above spotlight overlay
        composeRule.onNodeWithTag("floating_text_note_note_interactive").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
        // Dismiss inline editor by clicking outside scrim or Done button
        composeRule.onNodeWithText("完成").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertDoesNotExist()

        // 6. Photo edit & PhotoRectCropOverlay remain interactive and displayed above spotlight overlay
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_rect_crop_photo_spot").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_rect_crop_overlay_photo_spot").assertIsDisplayed()
    }

    // =========================================================================
    // 3. Closed Spotlight Loop 2D Polygon Boolean Clipping vs Open Polyline
    // =========================================================================

    @Test
    fun closedSpotlightLoop_lassoPartialClip_preservesClosedAreaFillForSelectedAndRemaining() {
        val w = 500
        val h = 500
        val closedSpotlight = makeClosedSpotlightLoop(
            id = "spot_closed_rect",
            cx = 0.50f,
            cy = 0.50f,
            rx = 0.30f,
            ry = 0.28f,
            baseSize = 28f
        )
        assertTrue(
            "Precondition: original spotlight stroke must be recognized as closed loop",
            LassoStrokeGeometry.isClosedSpotlightStroke(closedSpotlight, w.toFloat(), h.toFloat())
        )

        // Lasso covers the right half [0.50, 0.90] x [0.15, 0.85]
        val lasso = makeRectStrokePoints(0.50f, 0.15f, 0.90f, 0.85f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(closedSpotlight),
            lassoPolygon = lasso,
            canvasWidth = w.toFloat(),
            canvasHeight = h.toFloat()
        )

        assertTrue("Partial clip of closed spotlight must modify strokes", result.didModifyStrokes)
        assertEquals(setOf("spot_closed_rect"), result.hitOriginalStrokeIds)

        val selectedSpots = result.updatedStrokes.filter { it.id in result.selectedIds && it.tool == BrushTool.SPOTLIGHT.name }
        val remainingSpots = result.updatedStrokes.filter { it.id !in result.selectedIds && it.tool == BrushTool.SPOTLIGHT.name }
        assertEquals("Expected 1 selected closed spotlight fragment", 1, selectedSpots.size)
        assertEquals("Expected 1 remaining closed spotlight fragment", 1, remainingSpots.size)

        // Both fragments MUST satisfy isClosedSpotlightStroke (and StrokeRenderer.isClosedSpotlightLoop)
        assertTrue(
            "Selected spotlight fragment must remain a closed spotlight loop",
            LassoStrokeGeometry.isClosedSpotlightStroke(selectedSpots.first(), w.toFloat(), h.toFloat())
        )
        assertTrue(
            "Remaining spotlight fragment must remain a closed spotlight loop",
            LassoStrokeGeometry.isClosedSpotlightStroke(remainingSpots.first(), w.toFloat(), h.toFloat())
        )

        // Verify actual rendered area punch: render selected fragment alone -> right interior (0.64, 0.50) bright, left interior (0.36, 0.50) dimmed
        val selBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(selBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(this, selectedSpots, width = w.toFloat(), height = h.toFloat())
        }
        assertTrue(
            "Selected closed spotlight fragment must punch its full interior bright white (>=240), got R=${Color.red(selBmp.getPixel((0.64f * w).toInt(), (0.50f * h).toInt()))}",
            Color.red(selBmp.getPixel((0.64f * w).toInt(), (0.50f * h).toInt())) >= 240
        )
        assertTrue(
            "Selected closed spotlight fragment must leave left half dimmed (~115), got R=${Color.red(selBmp.getPixel((0.36f * w).toInt(), (0.50f * h).toInt()))}",
            Color.red(selBmp.getPixel((0.36f * w).toInt(), (0.50f * h).toInt())) in 95..135
        )
        selBmp.recycle()

        // Verify remaining fragment alone -> left interior (0.36, 0.50) bright, right interior (0.64, 0.50) dimmed
        val remBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(remBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(this, remainingSpots, width = w.toFloat(), height = h.toFloat())
        }
        assertTrue(
            "Remaining closed spotlight fragment must punch its full interior bright white (>=240), got R=${Color.red(remBmp.getPixel((0.36f * w).toInt(), (0.50f * h).toInt()))}",
            Color.red(remBmp.getPixel((0.36f * w).toInt(), (0.50f * h).toInt())) >= 240
        )
        assertTrue(
            "Remaining closed spotlight fragment must leave right half dimmed (~115), got R=${Color.red(remBmp.getPixel((0.64f * w).toInt(), (0.50f * h).toInt()))}",
            Color.red(remBmp.getPixel((0.64f * w).toInt(), (0.50f * h).toInt())) in 95..135
        )
        remBmp.recycle()
    }

    @Test
    fun closedSpotlightLoop_lassoInsideLoop_carvesHoleAndLiftsClosedInnerBlock() {
        val w = 500
        val h = 500
        val largeSpotlight = makeClosedSpotlightLoop(
            id = "spot_large",
            cx = 0.50f,
            cy = 0.50f,
            rx = 0.40f,
            ry = 0.40f,
            baseSize = 24f
        )
        val innerLasso = makeRectStrokePoints(0.38f, 0.38f, 0.62f, 0.62f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(largeSpotlight),
            lassoPolygon = innerLasso,
            canvasWidth = w.toFloat(),
            canvasHeight = h.toFloat()
        )

        assertTrue("Inner lasso inside large closed spotlight must carve hole and lift inner block", result.didModifyStrokes)
        val selectedSpots = result.updatedStrokes.filter { it.id in result.selectedIds && it.tool == BrushTool.SPOTLIGHT.name }
        val remainingSpots = result.updatedStrokes.filter { it.id !in result.selectedIds && it.tool == BrushTool.SPOTLIGHT.name }
        assertEquals(1, selectedSpots.size)
        assertEquals(1, remainingSpots.size)
        assertTrue(LassoStrokeGeometry.isClosedSpotlightStroke(selectedSpots.first(), w.toFloat(), h.toFloat()))
        assertTrue(LassoStrokeGeometry.isClosedSpotlightStroke(remainingSpots.first(), w.toFloat(), h.toFloat()))

        // Render remaining ring -> center (0.50, 0.50) must be dimmed while surrounding ring arms stay bright
        val ringBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(ringBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(this, remainingSpots, width = w.toFloat(), height = h.toFloat())
        }
        assertTrue(
            "Carved center of remaining spotlight ring must be dimmed (~115), got R=${Color.red(ringBmp.getPixel(250, 250))}",
            Color.red(ringBmp.getPixel(250, 250)) in 95..135
        )
        assertTrue("Left ring arm must stay illuminated", Color.red(ringBmp.getPixel(120, 250)) >= 240)
        assertTrue("Right ring arm must stay illuminated", Color.red(ringBmp.getPixel(380, 250)) >= 240)
        assertTrue("Top ring arm must stay illuminated", Color.red(ringBmp.getPixel(250, 120)) >= 240)
        assertTrue("Bottom ring arm must stay illuminated", Color.red(ringBmp.getPixel(250, 380)) >= 240)
        ringBmp.recycle()
    }

    @Test
    fun openSpotlightStroke_lassoPartialClip_splitsAsOpenPolylineWithoutClosedFill() {
        val w = 500
        val h = 500
        // Open U-shaped spotlight stroke with wide gap between start (0.20, 0.25) and end (0.80, 0.25)
        val openSpotlight = CanvasStroke(
            id = "spot_open_u",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 28f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.20f, 0.25f, 0.7f, timestamp = 10L),
                StrokePoint(0.20f, 0.75f, 0.7f, timestamp = 20L),
                StrokePoint(0.50f, 0.75f, 0.7f, timestamp = 30L),
                StrokePoint(0.80f, 0.75f, 0.7f, timestamp = 40L),
                StrokePoint(0.80f, 0.25f, 0.7f, timestamp = 50L)
            )
        )
        assertFalse(
            "Precondition: open U-shaped spotlight must NOT be classified as closed loop",
            LassoStrokeGeometry.isClosedSpotlightStroke(openSpotlight, w.toFloat(), h.toFloat())
        )

        // Subsequent spotlight mask-restore stroke cuts across the bottom middle segment around x=0.50, y=0.75
        val eraser = CanvasStroke(
            id = "eraser_mid",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 48f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.50f, 0.65f, 0.8f, timestamp = 100L),
                StrokePoint(0.50f, 0.85f, 0.8f, timestamp = 110L)
            ),
            isSoftEraser = false,
            spotlightEraseMask = true
        )

        // Lasso selects right arm [0.45, 0.90] x [0.15, 0.85]
        val lasso = makeRectStrokePoints(0.45f, 0.15f, 0.90f, 0.85f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(openSpotlight, eraser),
            lassoPolygon = lasso,
            canvasWidth = w.toFloat(),
            canvasHeight = h.toFloat()
        )

        assertTrue("Open spotlight partial clip should modify strokes", result.didModifyStrokes)
        val selectedSpots = result.updatedStrokes.filter { it.id in result.selectedIds && it.tool == BrushTool.SPOTLIGHT.name }
        val remainingSpots = result.updatedStrokes.filter { it.id !in result.selectedIds && it.tool == BrushTool.SPOTLIGHT.name }
        assertTrue("Expected at least 1 selected open spotlight segment", selectedSpots.isNotEmpty())
        assertTrue("Expected at least 1 remaining open spotlight segment", remainingSpots.isNotEmpty())

        // None of the split open segments should accidentally become closed filled loops
        for (frag in selectedSpots + remainingSpots) {
            assertFalse(
                "Open spotlight fragment must remain open polyline, not closed loop",
                LassoStrokeGeometry.isClosedSpotlightStroke(frag, w.toFloat(), h.toFloat())
            )
        }

        // Verify concave interior (0.50, 0.45) stays dimmed and erased midpoint (0.50, 0.75) is excluded from selected fragment
        val selBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(selBmp).apply {
            drawColor(Color.WHITE)
            StrokeRenderer.renderSpotlightOverlay(this, selectedSpots, width = w.toFloat(), height = h.toFloat())
        }
        assertTrue(
            "Open spotlight fragment must NOT fill concave interior (0.50, 0.45)",
            Color.red(selBmp.getPixel((0.50f * w).toInt(), (0.45f * h).toInt())) in 95..135
        )
        assertTrue(
            "Erased midpoint (0.50, 0.75) must remain dimmed in selected fragment",
            Color.red(selBmp.getPixel((0.50f * w).toInt(), (0.75f * h).toInt())) in 95..135
        )
        assertTrue(
            "Right arm stroke (0.80, 0.50) must stay illuminated in selected fragment",
            Color.red(selBmp.getPixel((0.80f * w).toInt(), (0.50f * h).toInt())) >= 240
        )
        selBmp.recycle()
    }
}
