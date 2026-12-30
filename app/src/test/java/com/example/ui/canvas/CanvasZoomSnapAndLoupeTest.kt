package com.example.ui.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Region
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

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

    @Test
    fun drawingSurfaceView_loupeEdgeAutoFollow_mapsBeforeShifting_noForwardJumpAndNoHistoricalCompounding() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val committedStrokes = mutableListOf<CanvasStroke>()
        surface.onStrokeCompleted = { committedStrokes.add(it) }

        val startCxNorm = 0.5f
        val startCyNorm = 0.4f
        val mag = 2.5f
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = startCxNorm, centerYNorm = startCyNorm, magnification = mag)
        )
        val density = surface.resources.displayMetrics.density.coerceAtLeast(1f)
        val radiusPx = CanvasZoomMath.computeLoupeRadiusPx(1000f, 2000f, density)
        val startCx = startCxNorm * 1000f
        val startCy = startCyNorm * 2000f

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, startCx, startCy, 0)
        surface.onTouchEvent(down)
        down.recycle()

        // Single ACTION_MOVE batch with 3 historical points + 1 current point all beyond 0.78 * radiusPx
        val batchXs = listOf(
            startCx + radiusPx * 0.82f,
            startCx + radiusPx * 0.86f,
            startCx + radiusPx * 0.90f,
            startCx + radiusPx * 0.94f
        )
        val batchedMove = MotionEvent.obtain(t0, t0 + 4, MotionEvent.ACTION_MOVE, batchXs[0], startCy, 0)
        batchedMove.addBatch(t0 + 8, batchXs[1], startCy, 0.5f, 0.2f, 0)
        batchedMove.addBatch(t0 + 12, batchXs[2], startCy, 0.5f, 0.2f, 0)
        batchedMove.addBatch(t0 + 16, batchXs[3], startCy, 0.5f, 0.2f, 0)
        surface.onTouchEvent(batchedMove)
        batchedMove.recycle()

        val loupeAfterMove = surface.getLoupeStateForTest()
        val (expectedCxNorm, expectedCyNorm) = DrawingSurfaceView.computeLoupeAutoFollowCenterNorm(
            touchX = batchXs.last(),
            touchY = startCy,
            currentCxNorm = startCxNorm,
            currentCyNorm = startCyNorm,
            radiusPx = radiusPx,
            viewWidth = 1000f,
            viewHeight = 2000f
        )
        assertTrue("Loupe must follow rightward past 0.78*radiusPx", loupeAfterMove.centerXNorm > startCxNorm + 0.005f)
        assertEquals("Loupe must follow once for batch final point without historical compounding", expectedCxNorm, loupeAfterMove.centerXNorm, 0.0005f)
        assertEquals(expectedCyNorm, loupeAfterMove.centerYNorm, 0.0005f)

        // Finger rests stationary at the rim -> must NOT draw a phantom jump line or drift loupe
        val stationaryMove = MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_MOVE, batchXs.last(), startCy, 0)
        surface.onTouchEvent(stationaryMove)
        stationaryMove.recycle()
        assertEquals("Stationary rim touch must not drift loupe", loupeAfterMove.centerXNorm, surface.getLoupeStateForTest().centerXNorm, 0.0001f)

        val up = MotionEvent.obtain(t0, t0 + 48, MotionEvent.ACTION_UP, batchXs.last(), startCy, 0)
        surface.onTouchEvent(up)
        up.recycle()

        assertEquals(1, committedStrokes.size)
        val pts = committedStrokes.first().points
        // 1 down + 3 historical + 1 current = 5 points (stationary event skipped)
        assertEquals(5, pts.size)
        for (i in batchXs.indices) {
            val (expectedCanvasX, expectedCanvasY) = CanvasZoomMath.mapLoupeTouchToCanvas(
                touchX = batchXs[i],
                touchY = startCy,
                loupeCx = startCx,
                loupeCy = startCy,
                viewScale = 1.0f,
                offsetX = 0f,
                offsetY = 0f,
                magnification = mag
            )
            assertEquals(
                "Sampled point $i must match pre-follow loupe center with zero forward jump",
                expectedCanvasX / 1000f,
                pts[i + 1].x,
                0.0005f
            )
            assertEquals(expectedCanvasY / 2000f, pts[i + 1].y, 0.0005f)
        }
    }

    @Test
    fun loupeVisibleStrokeFiltering_respectsStrokeWidthPaddingAndSkipsHiddenLassoStrokes() {
        val loupeBounds = CanvasZoomMath.computeLoupeCanvasBounds(
            focusCanvasX = 500f,
            focusCanvasY = 800f,
            loupeRadiusPx = 250f,
            effectiveScale = 2.5f
        )
        // Raw visible rect is [400..600, 700..900]
        assertEquals(400f, loupeBounds.left, 0.01f)
        assertEquals(600f, loupeBounds.right, 0.01f)
        assertEquals(700f, loupeBounds.top, 0.01f)
        assertEquals(900f, loupeBounds.bottom, 0.01f)

        val insideStroke = CanvasStroke(
            id = "s_inside",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            points = listOf(StrokePoint(0.48f, 0.40f), StrokePoint(0.52f, 0.40f))
        )
        // Centerline at x = 640px (outside raw right=600px), but Watercolor pad = 34 * 2.4 = 81.6px -> overlaps [558.4..721.6]
        val edgePaddedStroke = CanvasStroke(
            id = "s_edge_pad",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF2B6CB0L,
            baseSize = BrushTool.WATERCOLOR.defaultSize,
            points = listOf(StrokePoint(0.64f, 0.40f), StrokePoint(0.66f, 0.41f))
        )
        val farStroke = CanvasStroke(
            id = "s_far",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            points = listOf(StrokePoint(0.90f, 0.90f), StrokePoint(0.95f, 0.92f))
        )
        val hiddenLassoStroke = CanvasStroke(
            id = "s_hidden",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFD97706L,
            baseSize = BrushTool.MARKER.defaultSize,
            points = listOf(StrokePoint(0.49f, 0.39f), StrokePoint(0.51f, 0.41f))
        )
        val spotlightStroke = CanvasStroke(
            id = "s_spotlight",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = BrushTool.SPOTLIGHT.defaultSize,
            points = listOf(StrokePoint(0.50f, 0.40f), StrokePoint(0.51f, 0.40f))
        )

        val visible = DrawingSurfaceView.filterVisibleLoupeStrokes(
            allStrokes = listOf(insideStroke, hiddenLassoStroke, farStroke, spotlightStroke, edgePaddedStroke),
            hiddenLassoIds = setOf("s_hidden"),
            loupeBounds = loupeBounds,
            canvasWidth = 1000f,
            canvasHeight = 2000f
        )

        assertEquals(listOf("s_inside", "s_edge_pad"), visible.map { it.id })
    }

    @Test
    fun drawingSurfaceView_loupeHighMagnification_triggersHdVectorRender_andCachesOverThreshold() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val baseStrokes = listOf(
            CanvasStroke(
                id = "s1",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
                points = listOf(StrokePoint(0.45f, 0.40f), StrokePoint(0.55f, 0.40f))
            ),
            CanvasStroke(
                id = "s2",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFFD97706L,
                baseSize = BrushTool.MARKER.defaultSize,
                points = listOf(StrokePoint(0.48f, 0.38f), StrokePoint(0.52f, 0.42f))
            )
        )
        surface.updateState(
            strokes = baseStrokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 1.4f
        )
        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        val renderCanvas = Canvas(renderBmp)

        // effectiveScale = 1.4f <= 1.5f -> standard fallback path
        surface.draw(renderCanvas)
        assertFalse("effectiveScale <= 1.5f should not trigger HD vector path", surface.lastLoupeRenderUsedHdVectorForTest)

        // effectiveScale = 2.5f > 1.5f -> HD vector path without cache bitmap (only 2 strokes)
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        surface.draw(renderCanvas)
        assertTrue("effectiveScale > 1.5f must trigger HD vector path", surface.lastLoupeRenderUsedHdVectorForTest)
        assertEquals(2, surface.lastLoupeHdVisibleStrokeCountForTest)
        assertFalse("Below stroke threshold should render vectors directly without cache bitmap", surface.lastLoupeHdUsedCacheBitmapForTest)

        // Exceed performance threshold -> builds HD cache once and reuses on identical subsequent frames
        val denseStrokes = (0 until DrawingSurfaceView.LOUPE_HD_CACHE_STROKE_THRESHOLD + 6).map { idx ->
            val y = 0.38f + (idx % 10) * 0.004f
            CanvasStroke(
                id = "dense_$idx",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
                points = listOf(StrokePoint(0.46f, y), StrokePoint(0.54f, y))
            )
        }
        surface.updateState(
            strokes = denseStrokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 2.5f
        )
        surface.draw(renderCanvas)
        assertTrue(surface.lastLoupeRenderUsedHdVectorForTest)
        assertTrue("Dense visible strokes must enable local HD offscreen cache", surface.lastLoupeHdUsedCacheBitmapForTest)
        assertEquals(1, surface.totalLoupeHdCacheRebuildsForTest)

        // Second frame with unchanged loupe & strokes must reuse cached HD bitmap
        surface.draw(renderCanvas)
        assertEquals(1, surface.totalLoupeHdCacheRebuildsForTest)

        // Moving loupe center invalidates and rebuilds cache once
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.52f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        surface.draw(renderCanvas)
        assertEquals(2, surface.totalLoupeHdCacheRebuildsForTest)
        renderBmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun drawingSurfaceView_loupeHdVectorRender_isolatesEraserFromPaperBackground() {
        val surface = createLaidOutSurfaceView(600, 800)
        val paperTint = 0xFFFFF4D6L
        val inkStroke = CanvasStroke(
            id = "ink_1",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFF111111L,
            baseSize = 48f,
            points = listOf(StrokePoint(0.35f, 0.40f), StrokePoint(0.65f, 0.40f))
        )
        val eraserStroke = CanvasStroke(
            id = "eraser_1",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFF000000L,
            baseSize = 44f,
            isSoftEraser = false,
            points = listOf(StrokePoint(0.50f, 0.32f), StrokePoint(0.50f, 0.48f))
        )
        surface.updateState(
            strokes = listOf(inkStroke, eraserStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = paperTint,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF111111L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 3.0f
        )
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.40f, magnification = 3.0f)
        )

        val renderBmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        surface.draw(Canvas(renderBmp))
        assertTrue(surface.lastLoupeRenderUsedHdVectorForTest)

        // Sample inside the erased intersection band (offset from the center idle reticle crosshair):
        // must show opaque warm cream paper, NOT transparent punched hole or black ink.
        // At loupeCenter (300, 320) with 3x zoom, y=320..340 is well inside the 48px-tall marker
        // stroke (which spans ±72 screen px vertically) and inside the 44px-wide vertical eraser band.
        val erasedPixel = renderBmp.getPixel(300, 345)
        assertEquals("Eraser inside HD loupe saveLayer must not punch transparent hole", 255, Color.alpha(erasedPixel))
        assertTrue(
            "Erased pixel should reveal warm cream paper (got #${Integer.toHexString(erasedPixel)})",
            Color.red(erasedPixel) > 235 && Color.green(erasedPixel) > 225 && Color.blue(erasedPixel) > 195
        )
        // Also verify unerased translucent marker ink to the left of the eraser band darkened the paper
        val inkPixel = renderBmp.getPixel(200, 320)
        assertTrue(
            "Unerased marker stroke inside HD loupe should darken paper significantly (got #${Integer.toHexString(inkPixel)} vs erased #${Integer.toHexString(erasedPixel)})",
            Color.red(inkPixel) < Color.red(erasedPixel) - 60 &&
                Color.green(inkPixel) < Color.green(erasedPixel) - 60 &&
                Color.blue(inkPixel) < Color.blue(erasedPixel) - 60
        )
        renderBmp.recycle()
    }

    @Test
    fun drawingSurfaceView_loupeBoundsAndVisibleStrokeCache_avoidsPerFrameRescan() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val manyStrokes = (0 until 200).map { idx ->
            val baseY = 0.15f + (idx % 100) * 0.007f
            val pts = (0 until 100).map { p ->
                StrokePoint(
                    x = 0.20f + (p / 99f) * 0.60f,
                    y = baseY + (p % 3) * 0.0005f,
                    pressure = 0.6f,
                    timestamp = p * 5L
                )
            }
            CanvasStroke(
                id = "bulk_$idx",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
                points = pts
            )
        }
        fun pushStrokes(list: List<CanvasStroke>) {
            surface.updateState(
                strokes = list,
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = true,
                loupeMagnification = 2.5f
            )
        }

        pushStrokes(manyStrokes)
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )

        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        val renderCanvas = Canvas(renderBmp)

        // Render 5 identical frames: bounds computed once for all 200 strokes, visible list cached
        repeat(5) { surface.draw(renderCanvas) }
        assertTrue(surface.lastLoupeRenderUsedHdVectorForTest)
        assertEquals(200, surface.totalStrokeNormBoundsComputesForTest)
        assertEquals(1, surface.totalLoupeVisibleFilterCallsForTest)

        // Moving loupe viewport re-filters visible list using cached bounds without rescanning stroke.points
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.55f, centerYNorm = 0.45f, magnification = 2.5f)
        )
        surface.draw(renderCanvas)
        assertEquals("Moving loupe must not recompute normalized stroke bounds", 200, surface.totalStrokeNormBoundsComputesForTest)
        assertEquals(2, surface.totalLoupeVisibleFilterCallsForTest)

        // Incremental stroke update (remove 1, add 1): only the single new stroke computes bounds
        val updatedStrokes = manyStrokes.drop(1) + CanvasStroke(
            id = "bulk_new",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            points = listOf(StrokePoint(0.50f, 0.45f), StrokePoint(0.56f, 0.45f))
        )
        pushStrokes(updatedStrokes)
        surface.draw(renderCanvas)
        assertEquals("Only the newly added stroke should compute bounds", 201, surface.totalStrokeNormBoundsComputesForTest)
        assertEquals(3, surface.totalLoupeVisibleFilterCallsForTest)

        renderBmp.recycle()
    }

    @Test
    fun drawingSurfaceView_loupeHdDryInkCache_triggersOnHighPointCountExpensiveBrushAndLiveStroke() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        val renderCanvas = Canvas(renderBmp)

        fun pushStrokes(list: List<CanvasStroke>) {
            surface.updateState(
                strokes = list,
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = true,
                loupeMagnification = 2.5f
            )
        }

        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )

        // 1. Single stroke with > 160 points triggers HD dry-ink cache
        val longStroke = CanvasStroke(
            id = "long_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            points = (0 until DrawingSurfaceView.LOUPE_HD_CACHE_POINT_THRESHOLD + 20).map { i ->
                StrokePoint(0.45f + (i / 180f) * 0.10f, 0.40f, 0.6f, timestamp = i * 4L)
            }
        )
        pushStrokes(listOf(longStroke))
        surface.draw(renderCanvas)
        assertTrue("Visible point count > 160 must enable HD dry-ink cache", surface.lastLoupeHdUsedCacheBitmapForTest)

        // 2. Single short WATERCOLOR stroke triggers HD dry-ink cache
        val wcStroke = CanvasStroke(
            id = "wc_1",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF2B6CB0L,
            baseSize = BrushTool.WATERCOLOR.defaultSize,
            points = listOf(StrokePoint(0.48f, 0.40f), StrokePoint(0.52f, 0.40f))
        )
        pushStrokes(listOf(wcStroke))
        surface.draw(renderCanvas)
        assertTrue("Expensive watercolor brush must enable HD dry-ink cache", surface.lastLoupeHdUsedCacheBitmapForTest)

        // 3. Small FOUNTAIN_PEN stroke: direct draw when idle, cached dry ink while live stroke is active
        val shortStroke = CanvasStroke(
            id = "short_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            points = listOf(StrokePoint(0.48f, 0.40f), StrokePoint(0.52f, 0.40f))
        )
        pushStrokes(listOf(shortStroke))
        surface.draw(renderCanvas)
        assertFalse("Idle single short fountain pen stroke should render directly", surface.lastLoupeHdUsedCacheBitmapForTest)

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 500f, 800f, 0)
        surface.onTouchEvent(down)
        down.recycle()
        val move = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 508f, 804f, 0)
        surface.onTouchEvent(move)
        move.recycle()
        surface.draw(renderCanvas)
        assertTrue("Active live stroke must enable HD dry-ink cache", surface.lastLoupeHdUsedCacheBitmapForTest)

        val up = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_UP, 508f, 804f, 0)
        surface.onTouchEvent(up)
        up.recycle()
        renderBmp.recycle()
    }

    @Test
    fun drawingSurfaceView_loupeLiveStrokeSession_appendsIncrementallyAndRecyclesOnClose() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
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

        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        val renderCanvas = Canvas(renderBmp)

        // Draw 110 points inside the loupe center (small zig-zag so loupe does not auto-follow)
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 490f, 800f, 0)
        surface.onTouchEvent(down)
        down.recycle()
        surface.draw(renderCanvas)
        assertEquals("Initial frame should build loupe live session once", 1, surface.totalLoupeLiveStrokeRebuildsForTest)
        assertEquals(0, surface.totalLoupeLiveStrokeAppendsForTest)

        for (i in 1..110) {
            val sx = 490f + (i % 20) * 1.2f
            val sy = 795f + ((i / 20) % 5) * 2.0f
            val mv = MotionEvent.obtain(t0, t0 + i * 8L, MotionEvent.ACTION_MOVE, sx, sy, 0)
            surface.onTouchEvent(mv)
            mv.recycle()
            if (i % 20 == 0) {
                surface.draw(renderCanvas)
            }
        }
        surface.draw(renderCanvas)

        assertTrue(surface.getLoupeLiveStrokeSessionForTest().isActive)
        assertEquals("Continuous drawing without viewport shift should not rebuild full stroke", 1, surface.totalLoupeLiveStrokeRebuildsForTest)
        assertTrue("Subsequent frames should incrementally append points", surface.totalLoupeLiveStrokeAppendsForTest >= 5)
        val wetBmp = surface.getLoupeHdWetInkBitmapForTest()
        assertNotNull(wetBmp)
        assertTrue(wetBmp!!.width <= DrawingSurfaceView.LOUPE_HD_CACHE_MAX_DIM)
        assertTrue(wetBmp.height <= DrawingSurfaceView.LOUPE_HD_CACHE_MAX_DIM)

        val up = MotionEvent.obtain(t0, t0 + 950L, MotionEvent.ACTION_UP, 502f, 800f, 0)
        surface.onTouchEvent(up)
        up.recycle()
        assertFalse("Session should reset on stroke end", surface.getLoupeLiveStrokeSessionForTest().isActive)

        // Closing loupe must recycle and clear the loupe wet-ink bitmap
        surface.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = false,
            loupeMagnification = 2.5f
        )
        assertNull("Closing loupe must release loupeHdWetInkBitmap", surface.getLoupeHdWetInkBitmapForTest())
        renderBmp.recycle()
    }

    @Test
    fun drawingSurfaceView_loupeTextNotesLayer_cachesTypefaceAndStaticLayoutAcrossFramesAndInvalidatesOnChange() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val initialNotes = listOf(
            CanvasTextNote(
                id = "n_body",
                x = 0.44f,
                y = 0.36f,
                text = "Body note inside loupe",
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.BODY.name,
                fontSizeSp = 18f,
                colorArgb = 0xFF1F1C19L
            ),
            CanvasTextNote(
                id = "n_heading",
                x = 0.44f,
                y = 0.39f,
                text = "Bold Heading Title",
                fontStyle = NoteFontStyle.SERIF.name,
                blockStyle = NoteBlockStyle.HEADING.name,
                fontSizeSp = 22f,
                colorArgb = 0xFF1F1C19L
            ),
            CanvasTextNote(
                id = "n_bullet",
                x = 0.44f,
                y = 0.42f,
                text = "• First bullet\n• Second bullet",
                fontStyle = NoteFontStyle.SANS.name,
                blockStyle = NoteBlockStyle.BULLET.name,
                fontSizeSp = 16f,
                colorArgb = 0xFF1F1C19L
            ),
            CanvasTextNote(
                id = "n_check",
                x = 0.44f,
                y = 0.45f,
                text = "[x] Done task\n[ ] Open task",
                fontStyle = NoteFontStyle.MONO.name,
                blockStyle = NoteBlockStyle.CHECKLIST.name,
                fontSizeSp = 16f,
                colorArgb = 0xFF1F1C19L
            )
        )
        fun pushNotes(list: List<CanvasTextNote>) {
            surface.updateState(
                strokes = emptyList(),
                notes = list,
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = true,
                loupeMagnification = 2.5f
            )
        }

        pushNotes(initialNotes)
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.41f, magnification = 2.5f)
        )

        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        val renderCanvas = Canvas(renderBmp)

        surface.draw(renderCanvas)
        assertEquals(4, surface.lastLoupeRenderedNoteCountForTest)
        assertEquals("Each visible note layout should build once on first frame", 4, surface.totalLoupeNoteLayoutBuildsForTest)
        val typefaceResolvesAfterFrame1 = surface.totalLoupeNoteTypefaceResolvesForTest
        assertTrue(typefaceResolvesAfterFrame1 > 0)

        // Render 4 more identical frames: zero additional layout builds or typeface resolves
        repeat(4) { surface.draw(renderCanvas) }
        assertEquals(4, surface.lastLoupeRenderedNoteCountForTest)
        assertEquals(4, surface.totalLoupeNoteLayoutBuildsForTest)
        assertEquals(typefaceResolvesAfterFrame1, surface.totalLoupeNoteTypefaceResolvesForTest)

        // Updating note text invalidates cached layouts and rebuilds cleanly on next draw
        val editedNotes = initialNotes.map { note ->
            if (note.id == "n_body") note.copy(text = "Updated body note text") else note
        }
        pushNotes(editedNotes)
        surface.draw(renderCanvas)
        assertEquals(4, surface.lastLoupeRenderedNoteCountForTest)
        assertEquals(8, surface.totalLoupeNoteLayoutBuildsForTest)
        assertEquals("Cached typefaces must still be reused after note edit", typefaceResolvesAfterFrame1, surface.totalLoupeNoteTypefaceResolvesForTest)

        renderBmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loupeNoteLayer_switchesDarkAndLightPaper_invalidatesCacheAndRendersReadableAdaptiveInk() {
        val activity = composeRule.activity
        val surface = DrawingSurfaceView(activity)
        surface.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
        )
        surface.layout(0, 0, 1000, 2000)

        val charcoalInk = 0xFF1F1C19L
        val obsidianPaper = 0xFF18181BL
        val note = CanvasTextNote(
            id = "n_loupe_contrast",
            x = 0.36f,
            y = 0.38f,
            text = "# MMMM标题\n• MMMM要点\n- [ ] MMMM未勾选",
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name,
            fontSizeSp = 24f,
            colorArgb = charcoalInk,
            backgroundTintArgb = 0x00000000L
        )

        fun pushState(bgArgb: Long?) {
            surface.updateState(
                strokes = emptyList(),
                notes = listOf(note),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = bgArgb,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = charcoalInk,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = true,
                loupeMagnification = 2.0f
            )
        }

        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.44f, magnification = 2.0f)
        )

        val renderBmp = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
        val renderCanvas = Canvas(renderBmp)

        // 1. Draw on light paper
        pushState(bgArgb = null)
        surface.draw(renderCanvas)
        assertEquals(1, surface.lastLoupeRenderedNoteCountForTest)
        assertEquals(1, surface.totalLoupeNoteLayoutBuildsForTest)

        // 2. Switch to dark obsidian paper -> cache key must invalidate immediately and rebuild
        pushState(bgArgb = obsidianPaper)
        renderBmp.eraseColor(Color.TRANSPARENT)
        surface.draw(renderCanvas)
        assertEquals(1, surface.lastLoupeRenderedNoteCountForTest)
        assertEquals(
            "Switching paper background to dark must invalidate loupe note layout cache",
            2,
            surface.totalLoupeNoteLayoutBuildsForTest
        )

        // Verify high-contrast light pixels exist inside the loupe lens on dark paper
        var brightPixelsInsideLoupe = 0
        for (y in 700..1080) {
            for (x in 320..680) {
                val px = renderBmp.getPixel(x, y)
                if (Color.red(px) >= 220 && Color.green(px) >= 220 && Color.blue(px) >= 220) {
                    brightPixelsInsideLoupe++
                }
            }
        }
        assertTrue(
            "Loupe on dark paper must render adaptive bright ink pixels, found $brightPixelsInsideLoupe",
            brightPixelsInsideLoupe > 50
        )

        // 3. Switch back to light paper -> cache hits or rebuilds cleanly without mutating note.colorArgb
        pushState(bgArgb = null)
        surface.draw(renderCanvas)
        assertEquals(1, surface.lastLoupeRenderedNoteCountForTest)
        assertEquals(charcoalInk, note.colorArgb)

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
                    onUndo = { true },
                    onRedo = { true },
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
    // 5. Continuous Loupe Pinch-Zoom, Dismiss, Outside Isolation & Note Rendering
    // -------------------------------------------------------------------------

    @Test
    fun loupePinchMath_continuousRangeCloseThresholdAndTwoFingerHitTest_areExact() {
        // Continuous clamping and next step from continuous values
        assertEquals(1.5f, CanvasZoomMath.clampLoupeMagnification(1.1f), 0.001f)
        assertEquals(5.0f, CanvasZoomMath.clampLoupeMagnification(6.2f), 0.001f)
        assertEquals(3.3f, CanvasZoomMath.clampLoupeMagnification(3.3f), 0.001f)
        assertEquals(2.0f, CanvasZoomMath.nextLoupeMagnification(1.6f), 0.001f)
        assertEquals(3.0f, CanvasZoomMath.nextLoupeMagnification(2.7f), 0.001f)
        assertEquals(2.0f, CanvasZoomMath.nextLoupeMagnification(4.6f), 0.001f)

        // Pinch expand up to 5.0f ceiling
        val expand = CanvasZoomMath.computeLoupePinchStep(
            currentMagnification = 4.0f,
            scaleFactor = 1.5f,
            alreadyTriggeredCloseHaptic = false
        )
        assertEquals(5.0f, expand.nextMagnification, 0.001f)
        assertFalse(expand.enteredCloseThreshold)
        assertFalse(CanvasZoomMath.shouldCloseLoupeOnPinchRelease(expand.nextMagnification))

        // Pinch shrink across 1.15f close threshold triggers haptic once; expanding past 1.22f resets hysteresis
        val shrink = CanvasZoomMath.computeLoupePinchStep(
            currentMagnification = 1.4f,
            scaleFactor = 0.78f,
            alreadyTriggeredCloseHaptic = false
        )
        assertTrue(shrink.nextMagnification < CanvasZoomMath.LOUPE_PINCH_CLOSE_THRESHOLD)
        assertTrue(shrink.enteredCloseThreshold)
        assertTrue(CanvasZoomMath.shouldCloseLoupeOnPinchRelease(shrink.nextMagnification))

        val recover = CanvasZoomMath.computeLoupePinchStep(
            currentMagnification = shrink.nextMagnification,
            scaleFactor = 1.3f,
            alreadyTriggeredCloseHaptic = true
        )
        assertTrue(recover.exitedCloseThreshold)
        assertFalse(CanvasZoomMath.shouldCloseLoupeOnPinchRelease(recover.nextMagnification))

        // Two-finger hit-test: inside, compact midpoint tolerance band (<=12dp), midpoint straddle, single-finger graze, and far outside
        val cx = 500f
        val cy = 800f
        val r = 240f
        val density = 3f
        assertTrue("Tolerance constant must be tightened to <= 12dp", CanvasZoomMath.LOUPE_TWO_FINGER_HIT_TOLERANCE_DP <= 12f)
        assertTrue(CanvasZoomMath.isTwoFingerGestureHittingLoupe(cx - 80f, cy, cx + 80f, cy, cx, cy, r, density))
        // Midpoint within compact outer tolerance band (r + 8dp <= r + 12dp)
        assertTrue(CanvasZoomMath.isTwoFingerGestureHittingLoupe(cx + r + 8f * density - 40f, cy, cx + r + 8f * density + 40f, cy, cx, cy, r, density))
        // Single finger grazing near edge while midpoint lies outside -> must NOT hijack
        assertFalse(CanvasZoomMath.isTwoFingerGestureHittingLoupe(cx + r + 4f * density, cy, cx + r + 140f * density, cy, cx, cy, r, density))
        // Midpoint beyond 12dp tolerance band (r + 20dp) -> must NOT hit
        assertFalse(CanvasZoomMath.isTwoFingerGestureHittingLoupe(cx + r + 20f * density - 30f, cy, cx + r + 20f * density + 30f, cy, cx, cy, r, density))
        // Both fingers outside tolerance band, but midpoint straddles loupe center -> hits
        assertTrue(CanvasZoomMath.isTwoFingerGestureHittingLoupe(cx - r - 150f, cy, cx + r + 150f, cy, cx, cy, r, density))
        // Both fingers and midpoint clearly outside
        assertFalse(CanvasZoomMath.isTwoFingerGestureHittingLoupe(100f, 1600f, 300f, 1600f, cx, cy, r, density))
    }

    @Test
    fun drawingSurfaceView_twoFingerPinchOnLoupe_adjustsMagnificationContinuously_microAdjustsCenter_andPinchCloses() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val reportedMags = mutableListOf<Float>()
        var closedCount = 0
        surface.onLoupeMagnificationChanged = { reportedMags.add(it) }
        surface.onLoupeClosed = { closedCount++ }

        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        val startCx = 500f
        val startCy = 800f

        // 1. Expand two fingers on loupe from span 160 -> 256 (1.6x -> 4.0x) while shifting midpoint (+40px, +60px)
        dispatchTwoFingerPinchAt(
            view = surface,
            startCx = startCx,
            startCy = startCy,
            endCx = startCx + 40f,
            endCy = startCy + 60f,
            startSpan = 160f,
            endSpan = 256f,
            steps = 6
        )
        val afterExpand = surface.getLoupeStateForTest()
        assertTrue("Loupe must remain active after pinch expand", afterExpand.active)
        assertEquals(4.0f, afterExpand.magnification, 0.15f)
        assertEquals(0.54f, afterExpand.centerXNorm, 0.015f)
        assertEquals(0.43f, afterExpand.centerYNorm, 0.015f)
        assertTrue("Continuous magnification updates must notify callback", reportedMags.isNotEmpty())
        assertEquals(4.0f, reportedMags.last(), 0.15f)
        assertEquals("Page viewport scale must remain untouched", 1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
        assertEquals("Page viewport offsetX must remain untouched", 0f, getPrivateFloat(surface, "offsetX"), 0.5f)
        assertEquals("Page viewport offsetY must remain untouched", 0f, getPrivateFloat(surface, "offsetY"), 0.5f)
        assertEquals(0, closedCount)

        // 2. Pinch inward below close threshold (< 1.15x) and release -> closes loupe cleanly
        val curCx = afterExpand.centerXNorm * 1000f
        val curCy = afterExpand.centerYNorm * 2000f
        dispatchTwoFingerPinchAt(
            view = surface,
            startCx = curCx,
            startCy = curCy,
            endCx = curCx,
            endCy = curCy,
            startSpan = 320f,
            endSpan = 70f,
            steps = 8
        )
        assertFalse("Inward pinch below 1.15x on release must close loupe", surface.getLoupeStateForTest().active)
        assertEquals(1, closedCount)
        assertEquals("Page viewport scale must stay 1.0x on loupe pinch close", 1.0f, getPrivateFloat(surface, "viewScale"), 0.001f)
    }

    @Test
    fun drawingSurfaceView_twoFingerOutsideLoupe_zoomsViewportAndTriggersRewindWithoutAlteringLoupe() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        var undoCount = 0
        surface.onUndoRequested = { undoCount++; true }
        // Place loupe near top-left so bottom-right is cleanly outside loupe + tolerance band
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.25f, centerYNorm = 0.20f, magnification = 2.5f)
        )

        // 1. Pinch expand outside loupe (around 760, 1650) -> zooms page viewport, leaves loupe at 2.5x
        dispatchTwoFingerPinchAt(
            view = surface,
            startCx = 760f,
            startCy = 1650f,
            endCx = 760f,
            endCy = 1650f,
            startSpan = 160f,
            endSpan = 288f,
            steps = 6
        )
        assertTrue("Outside-loupe pinch must zoom page viewport", getPrivateFloat(surface, "viewScale") > 1.5f)
        assertEquals("Loupe magnification must stay 2.5x", 2.5f, surface.getLoupeStateForTest().magnification, 0.01f)
        assertTrue("Loupe must remain active", surface.getLoupeStateForTest().active)

        // 2. Two-finger counter-clockwise rotation outside loupe -> triggers Rewind undo
        surface.setViewportForTest(1.0f, 0f, 0f)
        val cx = 760f
        val cy = 1650f
        val radius = 110f
        val downTime = SystemClock.uptimeMillis()
        val down0 = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cx + radius, cy, 0)
        surface.onTouchEvent(down0)
        down0.recycle()
        val down1 = obtainTwoPointerEvent(
            downTime,
            downTime + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            cx + radius,
            cy,
            cx - radius,
            cy
        )
        surface.onTouchEvent(down1)
        down1.recycle()

        val steps = 12
        for (i in 1..steps) {
            val angle = -(PI * 0.65 * i / steps)
            val dx = (cos(angle) * radius).toFloat()
            val dy = (sin(angle) * radius).toFloat()
            val move = obtainTwoPointerEvent(
                downTime,
                downTime + 10 + i * 16L,
                MotionEvent.ACTION_MOVE,
                cx + dx,
                cy + dy,
                cx - dx,
                cy - dy
            )
            surface.onTouchEvent(move)
            move.recycle()
        }
        val up1 = obtainTwoPointerEvent(
            downTime,
            downTime + 260,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            cx,
            cy - radius,
            cx,
            cy + radius
        )
        surface.onTouchEvent(up1)
        up1.recycle()
        val up0 = MotionEvent.obtain(downTime, downTime + 276, MotionEvent.ACTION_UP, cx, cy - radius, 0)
        surface.onTouchEvent(up0)
        up0.recycle()

        assertTrue("Two-finger rotation outside loupe must trigger Rewind undo", undoCount >= 1)
        assertEquals(2.5f, surface.getLoupeStateForTest().magnification, 0.01f)
    }

    @Test
    fun drawingSurfaceView_stylusDrawingInsideLoupe_palmTouchDoesNotTriggerLoupePinchOrClose() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        val committedStrokes = mutableListOf<CanvasStroke>()
        var closedCount = 0
        surface.onStrokeCompleted = { committedStrokes.add(it) }
        surface.onLoupeClosed = { closedCount++ }
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )

        val cx = 500f
        val cy = 800f
        val downTime = SystemClock.uptimeMillis()

        // Stylus pointer 0 starts drawing inside loupe
        val stylusDown = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = downTime,
            action = MotionEvent.ACTION_DOWN,
            pointerId = 0,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            x = cx,
            y = cy
        )
        surface.onTouchEvent(stylusDown)
        stylusDown.recycle()
        assertTrue(surface.isDrawingStrokeForTest())

        // Palm/finger pointer 1 lands inside loupe and pinches inward aggressively
        val palmDown = obtainTwoPointerEventWithToolTypes(
            downTime = downTime,
            eventTime = downTime + 12,
            action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            x0 = cx + 10f,
            y0 = cy,
            toolType0 = MotionEvent.TOOL_TYPE_STYLUS,
            x1 = cx + 140f,
            y1 = cy,
            toolType1 = MotionEvent.TOOL_TYPE_FINGER
        )
        surface.onTouchEvent(palmDown)
        palmDown.recycle()
        assertFalse("Stylus stroke must block isPinchingLoupe when palm touches", surface.isPinchingLoupeForTest())

        val move = obtainTwoPointerEventWithToolTypes(
            downTime = downTime,
            eventTime = downTime + 28,
            action = MotionEvent.ACTION_MOVE,
            x0 = cx + 30f,
            y0 = cy + 10f,
            toolType0 = MotionEvent.TOOL_TYPE_STYLUS,
            x1 = cx + 45f,
            y1 = cy + 10f,
            toolType1 = MotionEvent.TOOL_TYPE_FINGER
        )
        surface.onTouchEvent(move)
        move.recycle()

        val palmUp = obtainTwoPointerEventWithToolTypes(
            downTime = downTime,
            eventTime = downTime + 44,
            action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            x0 = cx + 40f,
            y0 = cy + 12f,
            toolType0 = MotionEvent.TOOL_TYPE_STYLUS,
            x1 = cx + 45f,
            y1 = cy + 10f,
            toolType1 = MotionEvent.TOOL_TYPE_FINGER
        )
        surface.onTouchEvent(palmUp)
        palmUp.recycle()

        val stylusUp = obtainSinglePointerEvent(
            downTime = downTime,
            eventTime = downTime + 60,
            action = MotionEvent.ACTION_UP,
            pointerId = 0,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            x = cx + 40f,
            y = cy + 12f
        )
        surface.onTouchEvent(stylusUp)
        stylusUp.recycle()

        assertTrue("Loupe must remain active during stylus + palm contact", surface.getLoupeStateForTest().active)
        assertEquals(2.5f, surface.getLoupeStateForTest().magnification, 0.001f)
        assertEquals(0, closedCount)
        assertEquals("Stylus stroke must commit cleanly", 1, committedStrokes.size)
    }

    @Test
    fun drawingSurfaceView_loupeAndRulerConcurrent_twoFingerOnRulerPrioritizesRulerOverLoupe() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        CanvasRulerSelection.setActive(true)
        try {
            val initialRuler = CanvasRulerState(
                active = true,
                centerX = 500f,
                centerY = 840f,
                angleDeg = 0f,
                halfLengthPx = 360f,
                halfThicknessPx = 56f
            )
            surface.setRulerStateForTest(initialRuler)
            val initialLoupe = CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.42f,
                magnification = 2.5f
            )
            surface.setLoupeStateForTest(initialLoupe)

            val t0 = SystemClock.uptimeMillis()
            val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 420f, 840f, 0)
            val down1 = obtainTwoPointerEvent(
                t0,
                t0 + 10L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                420f,
                840f,
                580f,
                840f
            )
            surface.onTouchEvent(down0)
            surface.onTouchEvent(down1)
            down0.recycle()
            down1.recycle()

            assertTrue("Overlapping ruler must take two-finger priority over loupe", surface.isTwoFingerRulerTransformingForTest())
            assertFalse("Loupe must not hijack two-finger gesture hitting ruler", surface.isPinchingLoupeForTest())

            val move = obtainTwoPointerEvent(
                t0,
                t0 + 26L,
                MotionEvent.ACTION_MOVE,
                440f,
                790f,
                560f,
                890f
            )
            val up1 = obtainTwoPointerEvent(
                t0,
                t0 + 42L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                440f,
                790f,
                560f,
                890f
            )
            val up0 = MotionEvent.obtain(t0, t0 + 56L, MotionEvent.ACTION_UP, 440f, 790f, 0)
            surface.onTouchEvent(move)
            surface.onTouchEvent(up1)
            surface.onTouchEvent(up0)
            move.recycle()
            up1.recycle()
            up0.recycle()

            val rulerAfter = surface.getRulerStateForTest()
            assertTrue("Ruler angle must rotate when two fingers twist on ruler", abs(rulerAfter.angleDeg - initialRuler.angleDeg) > 15f)
            val loupeAfter = surface.getLoupeStateForTest()
            assertTrue("Loupe must stay active", loupeAfter.active)
            assertEquals("Loupe magnification must remain unchanged", initialLoupe.magnification, loupeAfter.magnification, 0.001f)
            assertEquals("Loupe centerX must remain unchanged", initialLoupe.centerXNorm, loupeAfter.centerXNorm, 0.001f)
            assertEquals("Loupe centerY must remain unchanged", initialLoupe.centerYNorm, loupeAfter.centerYNorm, 0.001f)
        } finally {
            CanvasRulerSelection.setActive(false)
        }
    }

    @Test
    fun drawingSurfaceView_loupeBezelDragUpgradedToTwoFingers_immediatelyLocksLoupePinch() {
        val surface = createLaidOutSurfaceView(1000, 2000)
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.5f, centerYNorm = 0.4f, magnification = 2.5f)
        )
        val density = surface.resources.displayMetrics.density.coerceAtLeast(1f)
        val radius = CanvasZoomMath.computeLoupeRadiusPx(1000f, 2000f, density)
        val cx = 500f
        val cy = 800f
        val t0 = SystemClock.uptimeMillis()

        // Finger 0 grabs the bezel -> starts single-finger loupe drag
        val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, cx + radius, cy, 0)
        surface.onTouchEvent(down0)
        down0.recycle()

        // Finger 1 lands -> upgrades directly to isPinchingLoupe without waiting for arbitration
        val down1 = obtainTwoPointerEvent(
            t0,
            t0 + 12L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            cx + radius,
            cy,
            cx - radius * 0.5f,
            cy
        )
        surface.onTouchEvent(down1)
        down1.recycle()

        assertTrue("Bezel drag upgraded with second finger must immediately lock isPinchingLoupe", surface.isPinchingLoupeForTest())

        val up1 = obtainTwoPointerEvent(
            t0,
            t0 + 28L,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            cx + radius,
            cy,
            cx - radius * 0.5f,
            cy
        )
        val up0 = MotionEvent.obtain(t0, t0 + 44L, MotionEvent.ACTION_UP, cx + radius, cy, 0)
        surface.onTouchEvent(up1)
        surface.onTouchEvent(up0)
        up1.recycle()
        up0.recycle()
        assertFalse(surface.isPinchingLoupeForTest())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun drawingSurfaceView_loupeOpticalRender_drawsTextNotesAndChecklistCardsInBothHdAndStandardPaths() {
        val surface = createLaidOutSurfaceView(600, 800)
        val blueCardNote = CanvasTextNote(
            id = "note_blue",
            text = "- [x] 核对光学放大\n- [ ] 细化文字边缘",
            x = 0.42f,
            y = 0.36f,
            colorArgb = 0xFF1F1C19L,
            backgroundTintArgb = 0xFF2B6CB0L, // Distinct cobalt blue card for pixel verification
            fontSizeSp = 18f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val farOffscreenNote = CanvasTextNote(
            id = "note_far",
            text = "远离镜面的便签",
            x = 0.05f,
            y = 0.90f,
            colorArgb = 0xFF1F1C19L,
            backgroundTintArgb = 0xFFE53E3EL
        )

        // 1. Standard path (no strokes on page, only notes)
        surface.updateState(
            strokes = emptyList(),
            notes = listOf(blueCardNote, farOffscreenNote),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 3.0f
        )
        surface.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.40f, magnification = 3.0f)
        )

        val renderBmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        surface.draw(Canvas(renderBmp))
        assertFalse(surface.lastLoupeRenderUsedHdVectorForTest)
        assertEquals("Only intersecting note should render inside loupe", 1, surface.lastLoupeRenderedNoteCountForTest)

        // Sample inside the magnified blue note card inside the loupe (loupe center is 300, 320; note starts at 252, 288)
        var bluePixelCount = 0
        for (px in 200..380 step 6) {
            for (py in 250..390 step 6) {
                val c = renderBmp.getPixel(px, py)
                if (Color.blue(c) > 140 && Color.red(c) < 90) {
                    bluePixelCount++
                }
            }
        }
        assertTrue("Magnified note card pixels must be rendered inside loupe (found $bluePixelCount)", bluePixelCount > 20)

        // 2. HD vector path (with strokes + notes) also renders notes
        val stroke = CanvasStroke(
            id = "s_note_bg",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            points = listOf(StrokePoint(0.45f, 0.40f), StrokePoint(0.55f, 0.40f))
        )
        surface.updateState(
            strokes = listOf(stroke),
            notes = listOf(blueCardNote, farOffscreenNote),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 3.0f
        )
        surface.draw(Canvas(renderBmp))
        assertTrue(surface.lastLoupeRenderUsedHdVectorForTest)
        assertEquals(1, surface.lastLoupeRenderedNoteCountForTest)

        // 3. Inline editing skips the edited note inside the loupe
        surface.updateState(
            strokes = listOf(stroke),
            notes = listOf(blueCardNote, farOffscreenNote),
            editingNoteId = blueCardNote.id,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 3.0f
        )
        surface.draw(Canvas(renderBmp))
        assertEquals("Editing note must be skipped in loupe optical layer", 0, surface.lastLoupeRenderedNoteCountForTest)
        renderBmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun floatingNotesLayerClipPath_appliesReverseCircularCutoutOnlyWhenLoupeActiveAndNotEditing() {
        val layerSize = Size(1000f, 2000f)
        val density = 3f
        val loupeRadius = 300f

        // Inactive loupe at 1.0x returns null (no cutout overhead)
        assertNull(
            buildFloatingNotesLayerClipPath(
                size = layerSize,
                viewScale = 1.0f,
                viewOffsetX = 0f,
                viewOffsetY = 0f,
                density = density,
                loupeCutoutActive = false,
                loupeCenterXNorm = 0.5f,
                loupeCenterYNorm = 0.4f,
                loupeRadiusPx = loupeRadius
            )
        )

        // Active loupe builds reverse circular cutout (PathOperation.Difference)
        val cutoutPath = buildFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 1.0f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            density = density,
            loupeCutoutActive = true,
            loupeCenterXNorm = 0.5f,
            loupeCenterYNorm = 0.4f,
            loupeRadiusPx = loupeRadius
        )
        assertNotNull("Active loupe must build reverse circular cutout path", cutoutPath)
        val region = Region()
        region.setPath(cutoutPath!!.asAndroidPath(), Region(0, 0, 1000, 2000))
        // Inside loupe circle (center 500, 800) must be carved out
        assertFalse("Loupe center must be excluded from Compose floating notes layer", region.contains(500, 800))
        assertFalse("Loupe glass interior must be excluded", region.contains(720, 800))
        // Outside loupe circle must remain visible
        assertTrue("Area outside loupe must remain included", region.contains(100, 100))
        assertTrue("Area below loupe must remain included", region.contains(500, 1600))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fillFloatingNotesLayerClipPath_reusedBufferMatchesBuildClipPathAcrossPinchLoupeAndIdentity() {
        val layerSize = Size(1000f, 2000f)
        val density = 3f
        val loupeRadius = 280f
        val bounds = Region(0, 0, 1000, 2000)
        val buffer = FloatingNotesLayerClipPathBuffer()

        fun assertRegionMatches(
            label: String,
            expectedPath: androidx.compose.ui.graphics.Path?,
            actualHasClip: Boolean,
            samplePoints: List<Pair<Int, Int>>
        ) {
            if (expectedPath == null) {
                assertFalse("$label: expected no clip path", actualHasClip)
                assertTrue("$label: resultPath must be reset when inactive", buffer.resultPath.isEmpty)
                return
            }
            assertTrue("$label: expected active clip path", actualHasClip)
            val expectedRegion = Region().apply { setPath(expectedPath.asAndroidPath(), bounds) }
            val actualRegion = Region().apply { setPath(buffer.resultPath.asAndroidPath(), bounds) }
            for ((x, y) in samplePoints) {
                assertEquals(
                    "$label: point ($x, $y) containment mismatch",
                    expectedRegion.contains(x, y),
                    actualRegion.contains(x, y)
                )
            }
        }

        val samplePoints = listOf(
            20 to 20,
            150 to 250,
            500 to 800,
            720 to 800,
            250 to 1440,
            500 to 1600,
            950 to 1950
        )

        // 1. Pinch-out rounded rect
        val pinchExpected = buildFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 0.80f,
            viewOffsetX = 100f,
            viewOffsetY = 200f,
            density = density,
            loupeCutoutActive = false,
            loupeCenterXNorm = 0.5f,
            loupeCenterYNorm = 0.4f,
            loupeRadiusPx = loupeRadius
        )
        val pinchHasClip = fillFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 0.80f,
            viewOffsetX = 100f,
            viewOffsetY = 200f,
            density = density,
            loupeCutoutActive = false,
            loupeCenterXNorm = 0.5f,
            loupeCenterYNorm = 0.4f,
            loupeRadiusPx = loupeRadius,
            buffer = buffer
        )
        assertRegionMatches("pinch-out", pinchExpected, pinchHasClip, samplePoints)

        // 2. Active loupe at position 1 (reusing same buffer after pinch-out)
        val loupe1Expected = buildFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 1.0f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            density = density,
            loupeCutoutActive = true,
            loupeCenterXNorm = 0.5f,
            loupeCenterYNorm = 0.4f,
            loupeRadiusPx = loupeRadius
        )
        val loupe1HasClip = fillFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 1.0f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            density = density,
            loupeCutoutActive = true,
            loupeCenterXNorm = 0.5f,
            loupeCenterYNorm = 0.4f,
            loupeRadiusPx = loupeRadius,
            buffer = buffer
        )
        assertRegionMatches("loupe-pos-1", loupe1Expected, loupe1HasClip, samplePoints)

        // 3. Active loupe moved to position 2 (verifies previous hole is fully reset)
        val loupe2Expected = buildFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 1.0f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            density = density,
            loupeCutoutActive = true,
            loupeCenterXNorm = 0.25f,
            loupeCenterYNorm = 0.72f,
            loupeRadiusPx = loupeRadius
        )
        val loupe2HasClip = fillFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 1.0f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            density = density,
            loupeCutoutActive = true,
            loupeCenterXNorm = 0.25f,
            loupeCenterYNorm = 0.72f,
            loupeRadiusPx = loupeRadius,
            buffer = buffer
        )
        assertRegionMatches("loupe-pos-2", loupe2Expected, loupe2HasClip, samplePoints)

        // 4. Identity 1.0x with loupe inactive -> returns false and resets resultPath
        val identityHasClip = fillFloatingNotesLayerClipPath(
            size = layerSize,
            viewScale = 1.0f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            density = density,
            loupeCutoutActive = false,
            loupeCenterXNorm = 0.25f,
            loupeCenterYNorm = 0.72f,
            loupeRadiusPx = loupeRadius,
            buffer = buffer
        )
        assertRegionMatches("identity-inactive", null, identityHasClip, samplePoints)
    }

    @Test
    fun canvasScreen_loupePinchUpdatesTopBarBadgeInRealTime_andPinchCloseHidesControls() {
        val note = CanvasTextNote(
            id = "n_loupe_sync",
            text = "镜内便签同步测试",
            x = 0.45f,
            y = 0.40f
        )
        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = pageEntity("p_loupe"),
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
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        val surface = findDrawingSurfaceView(composeRule.activity.window.decorView)!!
        assertEquals(1, surface.getNotesForTest().size)

        // Activate loupe
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("loupe_magnification_button").assertTextEquals("2.5×")

        // Pinch expand on the loupe -> top bar badge updates continuously (2.5x * 1.4 = 3.5x)
        composeRule.runOnIdle {
            val state = surface.getLoupeStateForTest()
            val cx = state.centerXNorm * surface.width
            val cy = state.centerYNorm * surface.height
            dispatchTwoFingerPinchAt(
                view = surface,
                startCx = cx,
                startCy = cy,
                endCx = cx,
                endCy = cy,
                startSpan = 160f,
                endSpan = 224f,
                steps = 5
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("loupe_magnification_button").assertTextEquals("3.5×")

        // Pinch shrink below dismiss threshold -> closes loupe and hides controls
        composeRule.runOnIdle {
            val state = surface.getLoupeStateForTest()
            val cx = state.centerXNorm * surface.width
            val cy = state.centerYNorm * surface.height
            dispatchTwoFingerPinchAt(
                view = surface,
                startCx = cx,
                startCy = cy,
                endCx = cx,
                endCy = cy,
                startSpan = 260f,
                endSpan = 60f,
                steps = 6
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_loupe_controls").assertDoesNotExist()
        assertFalse(surface.getLoupeStateForTest().active)
    }

    @Test
    fun togglingToolbarEyedropper_preservesActiveLoupeAndMagnification() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { false },
                    onRedo = { false },
                    onClearCanvas = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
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

        // Enable magnifier loupe and verify default 2.5x badge
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(surface.getLoupeStateForTest().active)
        composeRule.onNodeWithTag("loupe_magnification_button").assertTextEquals("2.5×")

        // Open color drawer and toggle toolbar eyedropper
        composeRule.onNodeWithTag("color_mixer_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_eyedropper_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Loupe must remain active with the same magnification
        assertTrue("Toggling toolbar eyedropper must keep loupe active", surface.getLoupeStateForTest().active)
        composeRule.onNodeWithTag("loupe_magnification_button").assertIsDisplayed().assertTextEquals("2.5×")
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

    private fun dispatchTwoFingerPinchAt(
        view: DrawingSurfaceView,
        startCx: Float,
        startCy: Float,
        endCx: Float,
        endCy: Float,
        startSpan: Float,
        endSpan: Float,
        steps: Int
    ) {
        val downTime = SystemClock.uptimeMillis()
        val down0 = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startCx - startSpan * 0.5f, startCy, 0)
        view.onTouchEvent(down0)
        down0.recycle()

        val down1 = obtainTwoPointerEvent(
            downTime,
            downTime + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            startCx - startSpan * 0.5f,
            startCy,
            startCx + startSpan * 0.5f,
            startCy
        )
        view.onTouchEvent(down1)
        down1.recycle()

        for (i in 1..steps) {
            val t = i.toFloat() / steps.toFloat()
            val cx = startCx + (endCx - startCx) * t
            val cy = startCy + (endCy - startCy) * t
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

        val endTime = downTime + 10 + (steps + 1) * 16L
        val up1 = obtainTwoPointerEvent(
            downTime,
            endTime,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            endCx - endSpan * 0.5f,
            endCy,
            endCx + endSpan * 0.5f,
            endCy
        )
        view.onTouchEvent(up1)
        up1.recycle()

        val up0 = MotionEvent.obtain(downTime, endTime + 16, MotionEvent.ACTION_UP, endCx - endSpan * 0.5f, endCy, 0)
        view.onTouchEvent(up0)
        up0.recycle()
    }

    private fun obtainSinglePointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerId: Int,
        toolType: Int,
        x: Float,
        y: Float
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = pointerId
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

    private fun obtainTwoPointerEventWithToolTypes(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x0: Float,
        y0: Float,
        toolType0: Int,
        x1: Float,
        y1: Float,
        toolType1: Int
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = toolType0
            },
            MotionEvent.PointerProperties().apply {
                id = 1
                toolType = toolType1
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = x0
                y = y0
                pressure = 0.6f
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
