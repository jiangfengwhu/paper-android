package com.example.ui.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasZoomSnapAndLoupeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // -------------------------------------------------------------------------
    // 1. Pure Math Tests: Two-Stage Zoom Snap & Continuous Offset Clamping
    // -------------------------------------------------------------------------

    @Test
    fun pinchZoomStep_startingZoomedIn_locksFloorAtOneAndTriggersSingleSnapHaptic() {
        val startScales = listOf(1.5f, 2.5f, 4.0f)
        for (startScale in startScales) {
            var scale = startScale
            var canExit = scale <= CanvasZoomMath.ZOOM_EXIT_ELIGIBLE_THRESHOLD
            var snapped = false
            var exitHaptic = false
            var snapHapticCount = 0

            // Simulate aggressive inward pinch across multiple frames
            repeat(12) {
                val step = CanvasZoomMath.computePinchZoomStep(
                    currentScale = scale,
                    scaleFactor = 0.78f,
                    canExitBelowOne = canExit,
                    alreadySnappedToOne = snapped,
                    alreadyTriggeredExitHaptic = exitHaptic
                )
                scale = step.nextScale
                canExit = step.canExitBelowOneAfterStep
                if (step.hitOneSnap) {
                    snapped = true
                    snapHapticCount++
                }
                if (step.enteredExitThreshold) {
                    exitHaptic = true
                }
                assertTrue("Scale must never drop below 1.0f from $startScale, got $scale", scale >= 1.0f)
                assertFalse("Must never trigger pinch-exit haptic from $startScale", step.enteredExitThreshold)
            }

            assertEquals("Expected exact snap to 1.0f from $startScale", 1.0f, scale, 0.0001f)
            assertEquals("Expected exactly one snap haptic tick from $startScale", 1, snapHapticCount)
            assertFalse(
                "Release must never trigger pinch exit when started at $startScale",
                CanvasZoomMath.shouldTriggerPinchExitOnRelease(true, canExit, scale)
            )
        }
    }

    @Test
    fun pinchZoomStep_startingAtIdentity_allowsPinchBelowOneAndTriggersExit() {
        var scale = 1.0f
        var canExit = scale <= CanvasZoomMath.ZOOM_EXIT_ELIGIBLE_THRESHOLD
        var snapped = false
        var exitHaptic = false
        var exitHapticTriggered = false

        repeat(6) {
            val step = CanvasZoomMath.computePinchZoomStep(
                currentScale = scale,
                scaleFactor = 0.88f,
                canExitBelowOne = canExit,
                alreadySnappedToOne = snapped,
                alreadyTriggeredExitHaptic = exitHaptic
            )
            scale = step.nextScale
            canExit = step.canExitBelowOneAfterStep
            if (step.enteredExitThreshold) {
                exitHaptic = true
                exitHapticTriggered = true
            }
        }

        assertTrue("Expected scale < 0.72f, got $scale", scale < CanvasZoomMath.PINCH_EXIT_THRESHOLD)
        assertTrue("Expected exit haptic detent to fire", exitHapticTriggered)
        assertTrue(
            "Release below 0.72f from 1.0f must trigger pinch exit",
            CanvasZoomMath.shouldTriggerPinchExitOnRelease(true, canExit, scale)
        )
    }

    @Test
    fun pinchZoomStep_zoomingInPastLockThresholdFromOne_preventsAccidentalExitInSameGesture() {
        // User starts at 1.0f, pinches out to 1.6f, then pinches hard inward without lifting fingers
        var scale = 1.0f
        var canExit = true
        val outStep = CanvasZoomMath.computePinchZoomStep(scale, 1.6f, canExit, false, false)
        scale = outStep.nextScale
        canExit = outStep.canExitBelowOneAfterStep
        assertFalse("Zooming past 1.25f should lock out pinch-exit for this gesture", canExit)

        val inStep = CanvasZoomMath.computePinchZoomStep(scale, 0.35f, canExit, false, false)
        assertEquals(1.0f, inStep.nextScale, 0.0001f)
        assertTrue(inStep.hitOneSnap)
        assertFalse(CanvasZoomMath.shouldTriggerPinchExitOnRelease(true, inStep.canExitBelowOneAfterStep, inStep.nextScale))
    }

    @Test
    fun snapBackOnRelease_snapsWithinSnapZoneAndPreservesZoomOutsideZone() {
        assertTrue(CanvasZoomMath.shouldSnapBackToIdentityOnRelease(1.05f, 12f, -8f, canExitBelowOne = false))
        assertTrue(CanvasZoomMath.shouldSnapBackToIdentityOnRelease(0.94f, 30f, 50f, canExitBelowOne = true))
        assertTrue(CanvasZoomMath.shouldSnapBackToIdentityOnRelease(1.0f, 15f, 0f, canExitBelowOne = false))
        assertFalse(CanvasZoomMath.shouldSnapBackToIdentityOnRelease(1.0f, 0f, 0f, canExitBelowOne = false))
        assertFalse(CanvasZoomMath.shouldSnapBackToIdentityOnRelease(1.35f, -40f, -20f, canExitBelowOne = false))
        assertFalse(CanvasZoomMath.shouldSnapBackToIdentityOnRelease(0.65f, 100f, 200f, canExitBelowOne = true))
    }

    @Test
    fun clampViewportOffsets_isContinuousAcrossOneBoundaryWithNoJump() {
        val width = 1000f
        val height = 2000f
        val extremeOffsetX = 500f // Pushed to positive edge
        val extremeOffsetY = -2500f // Pushed to negative edge

        val scales = listOf(1.10f, 1.05f, 1.02f, 1.01f, 1.005f, 1.00f, 0.995f, 0.99f)
        var prevX: Float? = null
        var prevY: Float? = null

        for (s in scales) {
            val (cx, cy) = CanvasZoomMath.clampViewportOffsets(s, extremeOffsetX, extremeOffsetY, width, height)
            if (prevX != null && prevY != null) {
                val dx = abs(cx - prevX)
                val dy = abs(cy - prevY)
                assertTrue("Offset X jumped by $dx at scale $s", dx < 45f)
                assertTrue("Offset Y jumped by $dy at scale $s", dy < 180f)
            }
            if (abs(s - 1.0f) < 0.0001f) {
                assertEquals(0f, cx, 0.001f)
                assertEquals(0f, cy, 0.001f)
            }
            prevX = cx
            prevY = cy
        }
    }

    // -------------------------------------------------------------------------
    // 2. Pure Math Tests: Circular Loupe Geometry & Coordinate Mapping
    // -------------------------------------------------------------------------

    @Test
    fun loupeGeometry_hitTestAndCoordinateMapping_areExact() {
        val loupeCx = 500f
        val loupeCy = 800f
        val radius = 300f
        val density = 3f

        assertEquals(
            CanvasZoomMath.LoupeHitZone.INSIDE_DRAW,
            CanvasZoomMath.hitTestLoupe(loupeCx, loupeCy, loupeCx, loupeCy, radius, density)
        )
        assertEquals(
            CanvasZoomMath.LoupeHitZone.BEZEL_DRAG,
            CanvasZoomMath.hitTestLoupe(loupeCx + radius, loupeCy, loupeCx, loupeCy, radius, density)
        )
        assertEquals(
            CanvasZoomMath.LoupeHitZone.OUTSIDE,
            CanvasZoomMath.hitTestLoupe(loupeCx + radius + 120f, loupeCy, loupeCx, loupeCy, radius, density)
        )

        // At viewScale = 1.0, offset = (0, 0), magnification = 2.5:
        // Touching center maps exactly to (500, 800).
        val (centerCanvasX, centerCanvasY) = CanvasZoomMath.mapLoupeTouchToCanvas(
            touchX = loupeCx,
            touchY = loupeCy,
            loupeCx = loupeCx,
            loupeCy = loupeCy,
            viewScale = 1.0f,
            offsetX = 0f,
            offsetY = 0f,
            magnification = 2.5f
        )
        assertEquals(500f, centerCanvasX, 0.001f)
        assertEquals(800f, centerCanvasY, 0.001f)

        // Touching +50px right, -25px up inside 2.5x loupe maps to (+20, -10) in canvas space.
        val (ptX, ptY) = CanvasZoomMath.mapLoupeTouchToCanvas(
            touchX = loupeCx + 50f,
            touchY = loupeCy - 25f,
            loupeCx = loupeCx,
            loupeCy = loupeCy,
            viewScale = 1.0f,
            offsetX = 0f,
            offsetY = 0f,
            magnification = 2.5f
        )
        assertEquals(520f, ptX, 0.001f)
        assertEquals(790f, ptY, 0.001f)

        // Magnification cycling & formatting
        assertEquals(3.0f, CanvasZoomMath.nextLoupeMagnification(2.5f), 0.001f)
        assertEquals(4.0f, CanvasZoomMath.nextLoupeMagnification(3.0f), 0.001f)
        assertEquals(2.0f, CanvasZoomMath.nextLoupeMagnification(4.0f), 0.001f)
        assertEquals("2.5×", CanvasZoomMath.formatLoupeMagnification(2.5f))
        assertEquals("3×", CanvasZoomMath.formatLoupeMagnification(3.0f))
        assertEquals("180%", CanvasZoomMath.formatZoomPercentage(1.8f))
    }

    // -------------------------------------------------------------------------
    // 3. DrawingSurfaceView Gesture & Loupe Integration Tests
    // -------------------------------------------------------------------------

    @Test
    fun drawingSurfaceView_twoFingerPinchFromZoomedIn_snapsToOneWithoutExiting_thenSecondPinchExits() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var pinchExitCount = 0
        surface.onPinchExitRequested = { pinchExitCount++ }

        // Start zoomed in at 2.5x with offset
        surface.setViewportForTest(2.5f, -400f, -600f)

        // Gesture 1: Pinch inward aggressively from 2.5x
        dispatchTwoFingerPinch(surface, startSpan = 600f, endSpan = 120f, steps = 8)
        assertEquals("Pinching in from 2.5x must NEVER trigger exit", 0, pinchExitCount)
        assertEquals(1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertEquals(0f, getPrivateFloat(surface, "offsetX"), 0.5f)
        assertEquals(0f, getPrivateFloat(surface, "offsetY"), 0.5f)

        // Gesture 2: Fresh two-finger pinch starting from 1.0x down to < 0.72x
        dispatchTwoFingerPinch(surface, startSpan = 600f, endSpan = 350f, steps = 6)
        assertEquals("Second pinch starting at 1.0x must trigger pinch exit", 1, pinchExitCount)
    }

    @Test
    fun drawingSurfaceView_loupeBezelDragRepositionsWithoutDrawing_andInteriorStrokeMapsPrecisely() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val committedStrokes = mutableListOf<CanvasStroke>()
        surface.onStrokeCompleted = { committedStrokes.add(it) }

        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        val density = surface.resources.displayMetrics.density.coerceAtLeast(1f)
        val radius = CanvasZoomMath.computeLoupeRadiusPx(1000f, 2000f, density)
        val startCx = 500f
        val startCy = 800f

        // 1. Drag bezel right by +120px, down by +100px -> must move loupe and NOT emit any stroke
        val t0 = SystemClock.uptimeMillis()
        surface.onTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, startCx + radius, startCy, 0))
        surface.onTouchEvent(MotionEvent.obtain(t0, t0 + 16, MotionEvent.ACTION_MOVE, startCx + radius + 120f, startCy + 100f, 0))
        surface.onTouchEvent(MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_UP, startCx + radius + 120f, startCy + 100f, 0))

        assertTrue("Dragging loupe bezel must not create a stroke", committedStrokes.isEmpty())
        val movedLoupe = surface.getLoupeStateForTest()
        assertEquals(0.62f, movedLoupe.centerXNorm, 0.01f)
        assertEquals(0.45f, movedLoupe.centerYNorm, 0.01f)

        // 2. Draw inside the moved loupe from center to (+50px, +50px) -> canvas delta must be (+20px, +20px)
        val movedCx = movedLoupe.centerXNorm * 1000f
        val movedCy = movedLoupe.centerYNorm * 2000f
        val t1 = t0 + 100
        surface.onTouchEvent(MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, movedCx, movedCy, 0))
        surface.onTouchEvent(MotionEvent.obtain(t1, t1 + 16, MotionEvent.ACTION_MOVE, movedCx + 50f, movedCy + 50f, 0))
        surface.onTouchEvent(MotionEvent.obtain(t1, t1 + 32, MotionEvent.ACTION_UP, movedCx + 50f, movedCy + 50f, 0))

        assertEquals(1, committedStrokes.size)
        val pts = committedStrokes.first().points
        assertTrue(pts.size >= 2)
        // Start point at loupe center -> normalized (0.62, 0.45)
        assertEquals(0.62f, pts.first().x, 0.005f)
        assertEquals(0.45f, pts.first().y, 0.005f)
        // End point at (+50px, +50px) in 2.5x loupe -> (+20/1000, +20/2000) = (+0.02, +0.01)
        assertEquals(0.64f, pts.last().x, 0.005f)
        assertEquals(0.46f, pts.last().y, 0.005f)

        // 3. Render with loupe active to verify zero crashes and zero extra bitmap allocation
        val dryBefore = surface.getDryInkBitmapForTest()
        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        surface.draw(Canvas(renderBmp))
        assertTrue("Dry ink bitmap must be reused without reallocation", surface.getDryInkBitmapForTest() === dryBefore)
        renderBmp.recycle()
    }

    // -------------------------------------------------------------------------
    // 4. CanvasScreen Compose UI Tests: Zoom Reset Pill & Circular Loupe Controls
    // -------------------------------------------------------------------------

    @Test
    fun canvasScreen_zoomResetPill_appearsWhenZoomed_resetsOnTap_andDisablesWhileDrawing() {
        var toolState by mutableStateOf(CanvasToolState())
        var currentPage by mutableStateOf<PageEntity?>(pageEntity("p1"))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = currentPage,
                    pageIndexLabel = "1 / 2",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {},
                    onRedo = {},
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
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
        val surface = findDrawingSurfaceView(composeRule.activity.window.decorView)
        assertNotNull(surface)
        surface!!

        // At 100%, zoom reset pill must not be shown
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").assertDoesNotExist()

        // Zoom to 180%
        composeRule.runOnIdle {
            surface.setViewportForTest(1.8f, -120f, -80f)
            surface.onViewportChanged?.invoke(1.8f, -120f, -80f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").assertIsDisplayed().assertTextEquals("180%")

        // While actively drawing, pill disables cleanly along with top bar chrome
        toolState = toolState.copy(isDrawingActive = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").assertIsNotEnabled()

        // Stop drawing -> tap pill -> viewport smoothly animates back to 1.0f centered and pill hides
        toolState = toolState.copy(isDrawingActive = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").performClick()
        composeRule.runOnIdle {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(320L, TimeUnit.MILLISECONDS)
        }
        composeRule.waitForIdle()

        assertEquals(1.0f, getPrivateFloat(surface, "viewScale"), 0.01f)
        assertEquals(0f, getPrivateFloat(surface, "offsetX"), 1f)
        assertEquals(0f, getPrivateFloat(surface, "offsetY"), 1f)
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").assertDoesNotExist()
    }

    @Test
    fun canvasScreen_loupeToggleAndControls_cycleMagnification_closeCleanly_andResetOnPageFlip() {
        var currentPage by mutableStateOf<PageEntity?>(pageEntity("p1"))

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
                    onUndo = {},
                    onRedo = {},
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
        val surface = findDrawingSurfaceView(composeRule.activity.window.decorView)!!

        // Initially loupe is off
        composeRule.onNodeWithTag("canvas_loupe_controls").assertDoesNotExist()
        assertFalse(surface.getLoupeStateForTest().active)

        // Toggle loupe on
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_loupe_controls").assertIsDisplayed()
        composeRule.onNodeWithTag("loupe_magnification_button").assertTextEquals("2.5×")
        assertTrue(surface.getLoupeStateForTest().active)
        assertEquals(2.5f, surface.getLoupeStateForTest().magnification, 0.01f)

        // Cycle magnification: 2.5× -> 3× -> 4× -> 2×
        composeRule.onNodeWithTag("loupe_magnification_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("loupe_magnification_button").assertTextEquals("3×")
        assertEquals(3.0f, surface.getLoupeStateForTest().magnification, 0.01f)

        composeRule.onNodeWithTag("loupe_magnification_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("loupe_magnification_button").assertTextEquals("4×")

        // Close loupe via close button
        composeRule.onNodeWithTag("loupe_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_loupe_controls").assertDoesNotExist()
        assertFalse(surface.getLoupeStateForTest().active)

        // Re-enable loupe, then flip page -> must reset cleanly
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").performClick()
        composeRule.waitForIdle()
        assertTrue(surface.getLoupeStateForTest().active)

        currentPage = pageEntity("p2")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_loupe_controls").assertDoesNotExist()
        assertFalse(surface.getLoupeStateForTest().active)
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun createLaidOutSurfaceView(width: Int, height: Int): DrawingSurfaceView {
        val view = DrawingSurfaceView(composeRule.activity)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        return view
    }

    private fun dispatchTwoFingerPinch(
        view: DrawingSurfaceView,
        startSpan: Float,
        endSpan: Float,
        steps: Int
    ) {
        val cx = view.width * 0.5f
        val cy = view.height * 0.5f
        val downTime = SystemClock.uptimeMillis()

        // Pointer 0 down
        val down0 = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cx - startSpan * 0.5f, cy, 0)
        view.onTouchEvent(down0)
        down0.recycle()

        // Pointer 1 down
        val down1 = obtainTwoPointerEvent(
            downTime,
            downTime + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            cx - startSpan * 0.5f,
            cy,
            cx + startSpan * 0.5f,
            cy
        )
        view.onTouchEvent(down1)
        down1.recycle()

        // Pinch moves
        for (i in 1..steps) {
            val t = i.toFloat() / steps.toFloat()
            val span = startSpan + (endSpan - startSpan) * t
            val move = obtainTwoPointerEvent(
                downTime,
                downTime + 10 + i * 16L,
                MotionEvent.ACTION_MOVE,
                cx - span * 0.5f,
                cy,
                cx + span * 0.5f,
                cy
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        // Pointer 1 up
        val endTime = downTime + 10 + (steps + 1) * 16L
        val up1 = obtainTwoPointerEvent(
            downTime,
            endTime,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            cx - endSpan * 0.5f,
            cy,
            cx + endSpan * 0.5f,
            cy
        )
        view.onTouchEvent(up1)
        up1.recycle()

        // Pointer 0 up
        val up0 = MotionEvent.obtain(downTime, endTime + 16, MotionEvent.ACTION_UP, cx - endSpan * 0.5f, cy, 0)
        view.onTouchEvent(up0)
        up0.recycle()
    }

    private fun obtainTwoPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
            MotionEvent.PointerProperties().apply {
                id = 1
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = x0
                y = y0
                pressure = 0.5f
                size = 0.2f
            },
            MotionEvent.PointerCoords().apply {
                x = x1
                y = y1
                pressure = 0.5f
                size = 0.2f
            }
        )
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            2,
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

    private fun pageEntity(id: String): PageEntity {
        return PageEntity(
            id = id,
            journalId = "j_1",
            pageIndex = 0,
            title = "Page $id",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 1000L
        )
    }
}
