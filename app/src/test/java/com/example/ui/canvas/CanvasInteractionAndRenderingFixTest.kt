package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.EraserSoftness
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasInteractionAndRenderingFixTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // -------------------------------------------------------------------------
    // 1. Lasso excludes ERASER strokes & Layer 3 saveLayer prevents CLEAR bleed
    // -------------------------------------------------------------------------

    @Test
    fun lassoSelection_excludesEraserStrokesAndSelectsInkStrokesOnly() {
        val surface = createLaidOutSurfaceView(1000, 1000)
        val inkStroke = CanvasStroke(
            id = "ink_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 5f,
            opacity = 1f,
            points = listOf(StrokePoint(0.45f, 0.45f, 0.5f), StrokePoint(0.55f, 0.55f, 0.5f))
        )
        val eraserStroke = CanvasStroke(
            id = "eraser_1",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFF000000L,
            baseSize = 24f,
            opacity = 1f,
            points = listOf(StrokePoint(0.46f, 0.50f, 0.5f), StrokePoint(0.54f, 0.50f, 0.5f))
        )
        var selectedIds: Set<String> = emptySet()
        surface.onLassoSelectionChanged = { selectedIds = it }
        surface.updateState(
            strokes = listOf(inkStroke, eraserStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        // Draw a closed lasso square around (0.3..0.7, 0.3..0.7) enclosing both strokes
        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 300f, 300f)
        dispatchPointer(surface, t0, t0 + 16, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 700f, 300f)
        dispatchPointer(surface, t0, t0 + 32, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 700f, 700f)
        dispatchPointer(surface, t0, t0 + 48, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 300f, 700f)
        dispatchPointer(surface, t0, t0 + 64, MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, 300f, 300f)

        assertEquals("Lasso must select ink stroke and exclude ERASER stroke", setOf("ink_1"), selectedIds)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lassoLayer3Drag_usesIsolatedSaveLayer_soEraserNeverPunchesHoleThroughPaper() {
        val surface = createLaidOutSurfaceView(400, 400)
        val warmPaperArgb = 0xFFFFF0D8L
        val eraserStroke = CanvasStroke(
            id = "eraser_forced",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFF000000L,
            baseSize = 48f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.25f, 0.50f, 0.8f),
                StrokePoint(0.50f, 0.50f, 0.8f),
                StrokePoint(0.75f, 0.50f, 0.8f)
            )
        )
        surface.updateState(
            strokes = listOf(eraserStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = warmPaperArgb,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = setOf("eraser_forced"),
            eyedropperActive = false
        )

        // Start dragging the forced lasso selection so Layer 3 actively renders strokes
        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 200f, 200f)
        dispatchPointer(surface, t0, t0 + 16, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 210f, 200f)

        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        surface.draw(Canvas(bmp))

        val centerPixel = bmp.getPixel(210, 200)
        assertEquals("Paper background must remain opaque (no CLEAR hole)", 255, Color.alpha(centerPixel))
        assertTrue(
            "Paper pixel must remain warm tinted rather than black hole, got #${Integer.toHexString(centerPixel)}",
            Color.red(centerPixel) > 200 && Color.green(centerPixel) > 190 && Color.blue(centerPixel) > 170
        )
        bmp.recycle()
    }

    // -------------------------------------------------------------------------
    // 2. Palm rejection allows finger loupe bezel drag & selected lasso drag
    // -------------------------------------------------------------------------

    @Test
    fun palmRejectionEnabled_allowsFingerLoupeBezelDragWithoutPanningViewport() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        surface.setViewportForTest(2.0f, -200f, -300f)
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = true,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 2.5f
        )
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        val density = surface.resources.displayMetrics.density.coerceAtLeast(1f)
        val radius = CanvasZoomMath.computeLoupeRadiusPx(1000f, 2000f, density)
        val startCx = 500f
        val startCy = 800f

        var viewportChanged = false
        val committed = mutableListOf<CanvasStroke>()
        surface.onViewportChanged = { _, _, _ -> viewportChanged = true }
        surface.onStrokeCompleted = { committed.add(it) }

        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, startCx + radius, startCy)
        dispatchPointer(surface, t0, t0 + 16, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, startCx + radius + 120f, startCy + 100f)
        dispatchPointer(surface, t0, t0 + 32, MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, startCx + radius + 120f, startCy + 100f)

        val movedLoupe = surface.getLoupeStateForTest()
        assertEquals("Finger bezel drag must move loupe X under palm rejection", 0.62f, movedLoupe.centerXNorm, 0.01f)
        assertEquals("Finger bezel drag must move loupe Y under palm rejection", 0.45f, movedLoupe.centerYNorm, 0.01f)
        assertFalse("Bezel drag must not pan viewport", viewportChanged)
        assertTrue("Bezel drag must not commit stroke", committed.isEmpty())

        // Touching blank canvas outside loupe with finger must still pan viewport under palm rejection
        val t1 = t0 + 100
        dispatchPointer(surface, t1, t1, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 80f, 1800f)
        dispatchPointer(surface, t1, t1 + 16, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 140f, 1800f)
        dispatchPointer(surface, t1, t1 + 32, MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, 140f, 1800f)
        assertTrue("Normal blank canvas finger drag must still pan viewport", viewportChanged)
        assertTrue("Normal blank canvas finger drag must not draw stroke", committed.isEmpty())
    }

    @Test
    fun palmRejectionEnabled_allowsFingerDragOfSelectedLassoWithoutPanningViewport() {
        val surface = createLaidOutSurfaceView(1000, 1000)
        surface.setViewportForTest(2.0f, -200f, -200f)
        val stroke = CanvasStroke(
            id = "lasso_s1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            opacity = 1f,
            points = listOf(StrokePoint(0.30f, 0.30f, 0.5f), StrokePoint(0.40f, 0.40f, 0.5f))
        )
        surface.updateState(
            strokes = listOf(stroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = true,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = setOf("lasso_s1"),
            eyedropperActive = false
        )

        var committedDx = 0f
        var committedDy = 0f
        var committedIds: Set<String> = emptySet()
        var viewportChanged = false
        surface.onLassoTransformCommitted = { ids, dx, dy, _, _, _, _, _ ->
            committedIds = ids
            committedDx = dx
            committedDy = dy
        }
        surface.onViewportChanged = { _, _, _ -> viewportChanged = true }

        // Screen coords for canvas (0.35, 0.35) at scale=2.0, offset=(-200,-200):
        // screenX = 350 * 2 - 200 = 500, screenY = 350 * 2 - 200 = 500
        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 500f, 500f)
        dispatchPointer(surface, t0, t0 + 20, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 700f, 600f)
        dispatchPointer(surface, t0, t0 + 40, MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, 700f, 600f)

        assertEquals(setOf("lasso_s1"), committedIds)
        // +200px screen at 2.0x scale on 1000px width => +0.10 normalized
        assertEquals(0.10f, committedDx, 0.01f)
        assertEquals(0.05f, committedDy, 0.01f)
        assertFalse("Lasso finger drag must not pan viewport", viewportChanged)
    }

    // -------------------------------------------------------------------------
    // 3. Zoomed FloatingTextNoteItem drag conversion & scale bounds
    // -------------------------------------------------------------------------

    @Test
    fun floatingNoteMath_handlesZoomedDragAndExpandedClampedScale() {
        val (nx1, ny1) = computeDraggedNoteNormalizedPosition(
            startNx = 0.20f,
            startNy = 0.25f,
            dragDxPx = 250f,
            dragDyPx = 500f,
            containerWidthPx = 1000f,
            containerHeightPx = 2000f,
            viewScale = 2.5f
        )
        // 250 / (1000 * 2.5) = 0.10; 500 / (2000 * 2.5) = 0.10
        assertEquals(0.30f, nx1, 0.0001f)
        assertEquals(0.35f, ny1, 0.0001f)

        // Zero container size safety must not produce NaN
        val (nxSafe, nySafe) = computeDraggedNoteNormalizedPosition(0.2f, 0.2f, 10f, 10f, 0f, 0f, 2f)
        assertFalse(nxSafe.isNaN())
        assertFalse(nySafe.isNaN())

        // Clamped scale follows full canvas zoom range 0.55..4.0
        assertEquals(CanvasZoomMath.MIN_PINCH_EXIT_SCALE, computeFloatingNoteClampedScale(0.3f), 0.0001f)
        assertEquals(0.70f, computeFloatingNoteClampedScale(0.70f), 0.0001f)
        assertEquals(1.00f, computeFloatingNoteClampedScale(1.00f), 0.0001f)
        assertEquals(3.20f, computeFloatingNoteClampedScale(3.20f), 0.0001f)
        assertEquals(CanvasZoomMath.MAX_ZOOM_SCALE, computeFloatingNoteClampedScale(6.0f), 0.0001f)
    }

    @Test
    fun canvasScreen_zoomedFloatingTextNoteDrag_usesUpdatedViewScaleWithoutFlyingAway() {
        val note = CanvasTextNote(
            id = "note_zoom_1",
            text = "缩放测试便签",
            x = 0.20f,
            y = 0.20f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
        )
        var movedNx: Float? = null
        var movedNy: Float? = null

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = PageEntity(
                        id = "p_note",
                        journalId = "j_1",
                        pageIndex = 0,
                        title = "Page 1",
                        paperTemplate = PaperTemplate.PURE_WHITE.name,
                        updatedAt = 1000L
                    ),
                    pageIndexLabel = "1 / 1",
                    content = PageContent(notes = listOf(note)),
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
                    onMoveTextNote = { _, nx, ny ->
                        movedNx = nx
                        movedNy = ny
                    },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        val surface = findDrawingSurfaceView(composeRule.activity.window.decorView)
        assertNotNull(surface)
        surface!!
        val surfaceW = surface.width.toFloat().coerceAtLeast(1f)
        val surfaceH = surface.height.toFloat().coerceAtLeast(1f)

        // Zoom canvas to 2.5x AFTER initial composition (note.id unchanged)
        composeRule.runOnIdle {
            surface.setViewportForTest(2.5f, 0f, 0f)
            surface.onViewportChanged?.invoke(2.5f, 0f, 0f)
        }
        composeRule.waitForIdle()

        // Drag note slowly (> 500ms so it won't trigger horizontal block-style swipe) by (+100px, +150px)
        composeRule.onNodeWithTag("floating_text_note_note_zoom_1").performTouchInput {
            down(center)
            advanceEventTime(300L)
            moveBy(Offset(50f, 75f))
            advanceEventTime(300L)
            moveBy(Offset(50f, 75f))
            advanceEventTime(100L)
            up()
        }
        composeRule.waitForIdle()

        assertNotNull("Expected note move callback after drag", movedNx)
        assertNotNull("Expected note move callback after drag", movedNy)
        val expectedNx = (0.20f + 100f / (surfaceW * 2.5f)).coerceIn(0.02f, 0.85f)
        val expectedNy = (0.20f + 150f / (surfaceH * 2.5f)).coerceIn(0.02f, 0.90f)
        assertEquals("Dragged note X must use updated 2.5x scale", expectedNx, movedNx!!, 0.015f)
        assertEquals("Dragged note Y must use updated 2.5x scale", expectedNy, movedNy!!, 0.015f)

        // Pinch-out below 1.0x renders rounded paper clip layer cleanly
        composeRule.runOnIdle {
            surface.setViewportForTest(0.75f, surfaceW * 0.125f, surfaceH * 0.125f)
            surface.onViewportChanged?.invoke(0.75f, surfaceW * 0.125f, surfaceH * 0.125f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floating_text_notes_layer").assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 4. Circular Loupe Edge Auto-Follow & Eyedropper Density Scaling
    // -------------------------------------------------------------------------

    @Test
    fun loupeAutoFollow_staysStillNearCenter_andFollowsPointerPastRim() {
        val viewW = 1000f
        val viewH = 2000f
        val radius = 300f

        // Inside 78% threshold: no movement
        val (stayX, stayY) = DrawingSurfaceView.computeLoupeAutoFollowCenterNorm(
            touchX = 500f + 100f,
            touchY = 800f,
            currentCxNorm = 0.5f,
            currentCyNorm = 0.4f,
            radiusPx = radius,
            viewWidth = viewW,
            viewHeight = viewH
        )
        assertEquals(0.5f, stayX, 0.0001f)
        assertEquals(0.4f, stayY, 0.0001f)

        // Beyond rim: shifts rightward toward pointer
        val (followX, followY) = DrawingSurfaceView.computeLoupeAutoFollowCenterNorm(
            touchX = 500f + radius + 120f,
            touchY = 800f,
            currentCxNorm = 0.5f,
            currentCyNorm = 0.4f,
            radiusPx = radius,
            viewWidth = viewW,
            viewHeight = viewH
        )
        assertTrue("Loupe center must pan right when stroke crosses right rim, got $followX", followX > 0.60f)
        assertEquals(0.4f, followY, 0.001f)

        // Integration test on DrawingSurfaceView: start stroke inside loupe and drag past rim
        val surface = createLaidOutSurfaceView(1000, 2000)
        val committed = mutableListOf<CanvasStroke>()
        surface.onStrokeCompleted = { committed.add(it) }
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        val density = surface.resources.displayMetrics.density.coerceAtLeast(1f)
        val loupeR = CanvasZoomMath.computeLoupeRadiusPx(1000f, 2000f, density)

        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_STYLUS, 500f, 800f)
        dispatchPointer(surface, t0, t0 + 16, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_STYLUS, 500f + loupeR + 120f, 800f)
        dispatchPointer(surface, t0, t0 + 32, MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_STYLUS, 500f + loupeR + 120f, 800f)

        assertTrue(
            "Loupe should auto-follow rightward during stroke past rim",
            surface.getLoupeStateForTest().centerXNorm > 0.58f
        )
        assertEquals(1, committed.size)
        val pts = committed.first().points
        assertTrue("Stroke should progress rightward continuously", pts.last().x > pts.first().x)
    }

    @Test
    fun eyedropperLoupeMetrics_scaleLinearlyWithDensity_andRenderWithoutError() {
        val m1 = DrawingSurfaceView.computeEyedropperLoupeMetrics(1f)
        val m2 = DrawingSurfaceView.computeEyedropperLoupeMetrics(2f)
        val m3 = DrawingSurfaceView.computeEyedropperLoupeMetrics(3f)

        assertEquals(m1.ringRadiusPx * 2f, m2.ringRadiusPx, 0.001f)
        assertEquals(m1.ringRadiusPx * 3f, m3.ringRadiusPx, 0.001f)
        assertEquals(m1.verticalOffsetPx * 3f, m3.verticalOffsetPx, 0.001f)
        assertEquals(m1.ringStrokeWidthPx * 3f, m3.ringStrokeWidthPx, 0.001f)
        assertEquals(m1.rimStrokeWidthPx * 3f, m3.rimStrokeWidthPx, 0.001f)
        assertEquals(m1.crosshairInnerRadiusPx * 3f, m3.crosshairInnerRadiusPx, 0.001f)

        // Render eyedropper ring to verify zero crash
        val surface = createLaidOutSurfaceView(400, 400)
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFE8D5B7L,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = true
        )
        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 200f, 200f)
        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        surface.draw(Canvas(bmp))
        bmp.recycle()
    }

    // -------------------------------------------------------------------------
    // 7. Deferred top-level spotlight lifts assistant HUDs & stylus hover ring
    //    above spotlight dimming without double-drawing in base layer
    // -------------------------------------------------------------------------

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun deferredSpotlightOverlay_skipsBaseHudAndHoverAndDrawsAboveDimmingInOrder() {
        val w = 400
        val h = 400
        val surface = createLaidOutSurfaceView(w, h)
        surface.deferSpotlightOverlayToTopLayer = true

        // Spotlight loop only in bottom-right quadrant so top-left (x in 0..200, y in 0..200) is dimmed.
        val spotlightStroke = CanvasStroke(
            id = "spot_br",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 36f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.75f, 0.75f, 0.7f, timestamp = 0L),
                StrokePoint(0.85f, 0.75f, 0.7f, timestamp = 10L),
                StrokePoint(0.85f, 0.85f, 0.7f, timestamp = 20L),
                StrokePoint(0.75f, 0.85f, 0.7f, timestamp = 30L),
                StrokePoint(0.75f, 0.75f, 0.7f, timestamp = 40L)
            )
        )
        surface.updateState(
            strokes = listOf(spotlightStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        assertTrue(surface.hasActiveSpotlightOverlay())

        // Start a live CUT_LASSO stroke along y=60 (x=40..180) inside the dimmed region,
        // and place stylus hover ring at (110, 140) inside the dimmed region.
        val t0 = SystemClock.uptimeMillis()
        dispatchPointer(surface, t0, t0, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_STYLUS, 40f, 60f)
        dispatchPointer(surface, t0, t0 + 16, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_STYLUS, 180f, 60f)
        dispatchHover(surface, t0 + 24, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.TOOL_TYPE_STYLUS, 110f, 140f)

        // 1. Base DrawingSurfaceView must skip spotlight, assistant HUDs, and hover ring (no double-draw).
        val baseBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val baseCanvas = Canvas(baseBmp)
        surface.draw(baseCanvas)

        var baseFoundTerracottaLassoPixel = false
        for (x in 50..170) {
            val px = baseBmp.getPixel(x, 60)
            if (Color.red(px) - Color.blue(px) > 30) {
                baseFoundTerracottaLassoPixel = true
                break
            }
        }
        assertFalse("Base canvas must not draw assistant HUD lasso outline when top-level spotlight is active", baseFoundTerracottaLassoPixel)

        var baseMinHoverBandLuma = 255
        for (dx in 4..36) {
            val px = baseBmp.getPixel(110 + dx, 140)
            baseMinHoverBandLuma = minOf(baseMinHoverBandLuma, Color.red(px))
        }
        assertTrue(
            "Base canvas must not draw stylus hover ring when top-level spotlight is active, minR=$baseMinHoverBandLuma",
            baseMinHoverBandLuma >= 245
        )

        // 2. External top-level canvas must draw strictly in order: spotlight -> assistant_huds -> hover_cursor,
        //    and assistant HUD / hover cursor must remain un-dimmed above the spotlight curtain.
        val recordedStages = mutableListOf<String>()
        surface.onExternalOverlayDrawStageForTest = { stage -> recordedStages.add(stage) }
        surface.drawSpotlightOverlayToExternalCanvas(baseCanvas, w.toFloat(), h.toFloat())
        surface.onExternalOverlayDrawStageForTest = null

        assertEquals(
            "External top-level overlay must render spotlight -> assistant_huds -> hover_cursor in Z-order",
            listOf("spotlight", "assistant_huds", "hover_cursor"),
            recordedStages
        )

        val dimmedBg = baseBmp.getPixel(16, 16)
        assertTrue(
            "Dimmed background pixel should be darkened by spotlight curtain (~115), got R=${Color.red(dimmedBg)}",
            Color.red(dimmedBg) in 90..145
        )

        var maxLassoRed = 0
        var maxLassoRedMinusBlue = 0
        for (x in 50..170) {
            val px = baseBmp.getPixel(x, 60)
            val r = Color.red(px)
            val b = Color.blue(px)
            if (r - b > maxLassoRedMinusBlue) {
                maxLassoRedMinusBlue = r - b
                maxLassoRed = r
            }
        }
        assertTrue(
            "Lasso outline above spotlight must retain full un-dimmed terracotta clarity (R>=185, R-B>=100), got R=$maxLassoRed, R-B=$maxLassoRedMinusBlue",
            maxLassoRed >= 185 && maxLassoRedMinusBlue >= 100
        )

        var minTopHoverRingRed = 255
        for (dx in 4..36) {
            val px = baseBmp.getPixel(110 + dx, 140)
            minTopHoverRingRed = minOf(minTopHoverRingRed, Color.red(px))
        }
        assertTrue(
            "Stylus hover ring must be drawn above spotlight dimming (darker than dimmed background ${Color.red(dimmedBg)}), minR=$minTopHoverRingRed",
            minTopHoverRingRed < Color.red(dimmedBg) - 20
        )

        baseBmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun deferredSpotlightOverlay_withoutActiveSpotlight_drawsHudAndHoverInBaseLayer() {
        val w = 400
        val h = 400
        val surface = createLaidOutSurfaceView(w, h)
        surface.deferSpotlightOverlayToTopLayer = true

        // Edge case: page has text notes & user selected SPOTLIGHT tool, but no spotlight stroke exists yet.
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.SPOTLIGHT,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        assertFalse(surface.hasActiveSpotlightOverlay())

        val t0 = SystemClock.uptimeMillis()
        dispatchHover(surface, t0, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.TOOL_TYPE_STYLUS, 120f, 120f)

        val hoverBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        surface.draw(Canvas(hoverBmp))
        var minHoverRingRed = 255
        for (dx in 4..36) {
            val px = hoverBmp.getPixel(120 + dx, 120)
            minHoverRingRed = minOf(minHoverRingRed, Color.red(px))
        }
        assertTrue(
            "Stylus hover ring must still render in base layer when no spotlight stroke is active, minR=$minHoverRingRed",
            minHoverRingRed < 200
        )
        hoverBmp.recycle()

        // Also verify assistant HUD (CUT_LASSO) still renders in base layer when deferSpotlightOverlayToTopLayer=true
        // and !hasActiveSpotlightOverlay().
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        dispatchPointer(surface, t0 + 50, t0 + 50, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 60f, 80f)
        dispatchPointer(surface, t0 + 50, t0 + 66, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 200f, 80f)

        val lassoBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        surface.draw(Canvas(lassoBmp))
        var foundLassoInBase = false
        for (x in 70..190) {
            val px = lassoBmp.getPixel(x, 80)
            if (Color.red(px) >= 180 && Color.red(px) - Color.blue(px) >= 90) {
                foundLassoInBase = true
                break
            }
        }
        assertTrue("Assistant HUD must still render in base layer when no spotlight is active", foundLassoInBase)
        lassoBmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun deferredSpotlightOverlay_hudAndHoverStateChangesTriggerTopLevelInvalidation() {
        val w = 400
        val h = 400
        val surface = createLaidOutSurfaceView(w, h)
        surface.deferSpotlightOverlayToTopLayer = true

        var invalidations = 0
        surface.onSpotlightOverlayInvalidated = { invalidations++ }

        val spotlightStroke = CanvasStroke(
            id = "spot_active",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 34f,
            opacity = 1f,
            points = listOf(StrokePoint(0.8f, 0.8f, 0.7f), StrokePoint(0.85f, 0.85f, 0.7f))
        )
        surface.updateState(
            strokes = listOf(spotlightStroke),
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
            eyedropperActive = false
        )
        assertTrue(invalidations > 0)

        val t0 = SystemClock.uptimeMillis()
        val beforeHoverEnter = invalidations
        dispatchHover(surface, t0, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.TOOL_TYPE_STYLUS, 90f, 90f)
        assertTrue("ACTION_HOVER_ENTER must notify top-level spotlight overlay", invalidations > beforeHoverEnter)

        val beforeHoverMove = invalidations
        dispatchHover(surface, t0 + 16, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.TOOL_TYPE_STYLUS, 120f, 120f)
        assertTrue("ACTION_HOVER_MOVE must notify top-level spotlight overlay", invalidations > beforeHoverMove)

        // Switching tool while hovering updates hover ring radius and must notify top-level overlay.
        val beforeToolChange = invalidations
        surface.updateState(
            strokes = listOf(spotlightStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        assertTrue("Tool change while hovering must notify top-level spotlight overlay", invalidations > beforeToolChange)

        val beforeHoverExit = invalidations
        dispatchHover(surface, t0 + 32, MotionEvent.ACTION_HOVER_EXIT, MotionEvent.TOOL_TYPE_STYLUS, 120f, 120f)
        assertTrue("ACTION_HOVER_EXIT must notify top-level spotlight overlay", invalidations > beforeHoverExit)

        // Verify hover ring is cleared from external overlay after ACTION_HOVER_EXIT
        val afterExitBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val afterExitCanvas = Canvas(afterExitBmp)
        afterExitCanvas.drawColor(Color.WHITE)
        surface.drawSpotlightOverlayToExternalCanvas(afterExitCanvas, w.toFloat(), h.toFloat())
        val bgRed = Color.red(afterExitBmp.getPixel(16, 16))
        var minAfterExitRed = 255
        for (dx in 4..36) {
            minAfterExitRed = minOf(minAfterExitRed, Color.red(afterExitBmp.getPixel(120 + dx, 120)))
        }
        assertTrue(
            "After ACTION_HOVER_EXIT, external overlay must not draw stale hover ring (bgRed=$bgRed, minRed=$minAfterExitRed)",
            kotlin.math.abs(minAfterExitRed - bgRed) <= 4
        )
        afterExitBmp.recycle()

        // Start a CUT_LASSO stroke and cancel it via photoEditMode = true (cancelActiveStroke path)
        val beforeLassoTouch = invalidations
        dispatchPointer(surface, t0 + 48, t0 + 48, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 50f, 50f)
        dispatchPointer(surface, t0 + 48, t0 + 64, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 150f, 50f)
        assertTrue("CUT_LASSO drag must notify top-level spotlight overlay", invalidations > beforeLassoTouch)

        val beforeCancelStroke = invalidations
        surface.updateState(
            strokes = listOf(spotlightStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            photoEditMode = true
        )
        assertTrue("cancelActiveStroke must notify top-level spotlight overlay to clear stale HUD", invalidations > beforeCancelStroke)
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun dispatchHover(
        view: DrawingSurfaceView,
        eventTime: Long,
        action: Int,
        toolType: Int,
        x: Float,
        y: Float
    ) {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0f
                size = 0.2f
            }
        )
        val ev = MotionEvent.obtain(
            eventTime,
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
        view.onHoverEvent(ev)
        ev.recycle()
    }

    private fun createLaidOutSurfaceView(width: Int, height: Int): DrawingSurfaceView {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = DrawingSurfaceView(context)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        return view
    }

    private fun dispatchPointer(
        view: DrawingSurfaceView,
        downTime: Long,
        eventTime: Long,
        action: Int,
        toolType: Int,
        x: Float,
        y: Float
    ) {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0.6f
                size = 0.2f
            }
        )
        val ev = MotionEvent.obtain(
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
        view.onTouchEvent(ev)
        ev.recycle()
    }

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
}
