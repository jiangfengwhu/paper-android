package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.engine.RollerPattern
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CanvasRulerInteractionAndTrayTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun createMeasuredView(width: Int = 800, height: Int = 1000): DrawingSurfaceView {
        val context: Context = ApplicationProvider.getApplicationContext()
        return DrawingSurfaceView(context).apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, width, height)
            updateState(
                strokes = emptyList(),
                photos = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = BrushTool.FOUNTAIN_PEN,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = true,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )
        }
    }

    private fun buildPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        coords: List<Pair<Float, Float>>,
        toolTypes: List<Int> = List(coords.size) { MotionEvent.TOOL_TYPE_FINGER },
        pressures: List<Float> = List(coords.size) { 0.6f },
        tilts: List<Float> = List(coords.size) { 0f }
    ): MotionEvent {
        val props = Array(coords.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = toolTypes[i]
            }
        }
        val pointerCoords = Array(coords.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = coords[i].first
                y = coords[i].second
                pressure = pressures[i]
                size = 1f
                setAxisValue(MotionEvent.AXIS_TILT, tilts[i])
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            coords.size,
            props,
            pointerCoords,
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

    @Test
    fun physicalToolTray_togglesRulerStateAndSyncsWithDrawingSurfaceView() {
        var toolState by mutableStateOf(CanvasToolState())
        val view = createMeasuredView()
        assertFalse(view.getRulerStateForTest().active)

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = toolState,
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/4",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = { toolState = toolState.copy(activeTool = it) },
                    onToggleEraserSoftness = {},
                    onSelectColor = { toolState = toolState.copy(activeColorArgb = it) },
                    onSelectPaletteIndex = { toolState = toolState.copy(activePaletteIndex = it) },
                    onOpenColorMixer = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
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

        // Main toolbar ruler toggle is directly displayed with Chinese accessibility semantics
        composeRule.onNodeWithTag("canvas_ruler_toggle_button").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("显示实体直尺").assertExists()

        // Tap main toolbar ruler toggle -> activates ruler in StateFlow and DrawingSurfaceView
        composeRule.onNodeWithTag("canvas_ruler_toggle_button").performClick()
        assertTrue(CanvasRulerSelection.current)
        assertTrue(view.getRulerStateForTest().active)

        // Accessibility updates to "收起实体直尺", tapping again hides ruler
        composeRule.onNodeWithContentDescription("收起实体直尺").assertExists()
        composeRule.onNodeWithTag("canvas_ruler_toggle_button").performClick()
        assertFalse(CanvasRulerSelection.current)
        assertFalse(view.getRulerStateForTest().active)

        // Photo drawer no longer contains duplicate ruler toggle
        composeRule.onNodeWithTag("canvas_add_photo_button").performClick()
        composeRule.onNodeWithTag("drawer_ruler_toggle").assertDoesNotExist()
    }

    @Test
    fun twoFingerGestureOnRuler_translatesAndRotatesWith45DegSnapWithoutZoomingCanvas() {
        val view = createMeasuredView(800, 1000)
        var viewportChangedCount = 0
        view.onViewportChanged = { _, _, _ -> viewportChangedCount++ }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 360f,
                halfThicknessPx = 40f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        val down0 = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(300f to 500f))
        val down1 = buildPointerEvent(
            t0,
            t0 + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(300f to 500f, 500f to 500f)
        )
        // Translate focus by (+40, +30) and rotate ~44° (within ±3° of 45°)
        val move = buildPointerEvent(
            t0,
            t0 + 30,
            MotionEvent.ACTION_MOVE,
            listOf(368f to 461f, 512f to 599f)
        )
        val up1 = buildPointerEvent(
            t0,
            t0 + 50,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(368f to 461f, 512f to 599f)
        )
        val up0 = buildPointerEvent(t0, t0 + 60, MotionEvent.ACTION_UP, listOf(368f to 461f))

        view.onTouchEvent(down0)
        view.onTouchEvent(down1)
        assertTrue("Ruler should claim two-finger gesture", view.isTwoFingerRulerTransformingForTest())
        view.onTouchEvent(move)
        view.onTouchEvent(up1)
        view.onTouchEvent(up0)

        down0.recycle(); down1.recycle(); move.recycle(); up1.recycle(); up0.recycle()

        val updated = view.getRulerStateForTest()
        assertEquals(440f, updated.centerX, 1.5f)
        assertEquals(530f, updated.centerY, 1.5f)
        assertEquals("Angle near 44° should magnetically snap to 45°", 45f, updated.angleDeg, 0.01f)
        assertEquals("Viewport should not zoom or pan when dragging ruler", 0, viewportChangedCount)
    }

    @Test
    fun twoFingerPinchOutsideRuler_zoomsCanvasWithoutMovingRuler() {
        val view = createMeasuredView(800, 1000)
        var lastScale = 1f
        view.onViewportChanged = { sc, _, _ -> lastScale = sc }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 800f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 30f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        // Pinch in top region far from ruler at y=800
        val down0 = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(200f to 150f))
        val down1 = buildPointerEvent(
            t0,
            t0 + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(200f to 150f, 360f to 150f)
        )
        val move = buildPointerEvent(
            t0,
            t0 + 30,
            MotionEvent.ACTION_MOVE,
            listOf(120f to 150f, 440f to 150f)
        )
        val up1 = buildPointerEvent(
            t0,
            t0 + 50,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(120f to 150f, 440f to 150f)
        )
        val up0 = buildPointerEvent(t0, t0 + 60, MotionEvent.ACTION_UP, listOf(120f to 150f))

        view.onTouchEvent(down0)
        view.onTouchEvent(down1)
        assertFalse(view.isTwoFingerRulerTransformingForTest())
        view.onTouchEvent(move)
        view.onTouchEvent(up1)
        view.onTouchEvent(up0)

        down0.recycle(); down1.recycle(); move.recycle(); up1.recycle(); up0.recycle()

        assertTrue("Canvas should zoom in when pinching outside ruler", lastScale > 1.2f)
        val rulerAfter = view.getRulerStateForTest()
        assertEquals(400f, rulerAfter.centerX, 0.01f)
        assertEquals(800f, rulerAfter.centerY, 0.01f)
        assertEquals(0f, rulerAfter.angleDeg, 0.01f)
    }

    @Test
    fun strokeNearRulerEdge_projectsOrthogonallyAndPreservesStylusPressureAndRollerPattern() {
        val view = createMeasuredView(800, 1000)
        var committed: CanvasStroke? = null
        view.onStrokeCompleted = { committed = it }

        RollerPatternSelection.select(RollerPattern.POLKA_DOTS)
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.ROLLER,
            colorArgb = 0xFF2B6CB0L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = true,
            rewindEnabled = true,
            smartShape = true,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        // Horizontal ruler at y=500, halfThickness=40 -> POSITIVE edge at y=540
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 360f,
                halfThicknessPx = 40f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        // Stylus touches down 15px below POSITIVE edge (y=555 < 24dp), then wobbles vertically
        val down = buildPointerEvent(
            t0, t0, MotionEvent.ACTION_DOWN,
            listOf(200f to 555f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS),
            pressures = listOf(0.85f),
            tilts = listOf(0.35f)
        )
        val move1 = buildPointerEvent(
            t0, t0 + 16, MotionEvent.ACTION_MOVE,
            listOf(400f to 575f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS),
            pressures = listOf(0.45f),
            tilts = listOf(0.20f)
        )
        val up = buildPointerEvent(
            t0, t0 + 32, MotionEvent.ACTION_UP,
            listOf(600f to 510f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS),
            pressures = listOf(0.70f),
            tilts = listOf(0.30f)
        )

        view.onTouchEvent(down)
        assertEquals(CanvasRulerMath.RulerEdge.POSITIVE, view.getActiveStrokeRulerEdgeForTest())
        view.onTouchEvent(move1)
        view.onTouchEvent(up)
        down.recycle(); move1.recycle(); up.recycle()

        assertNotNull("Expected guided stroke to be committed", committed)
        val stroke = committed!!
        assertEquals(BrushTool.ROLLER.name, stroke.tool)
        assertEquals(RollerPattern.POLKA_DOTS.id, stroke.patternId)
        assertTrue(stroke.points.size >= 2)
        // Every point's normalized Y must be projected onto y = 540 / 1000 = 0.54f
        for (pt in stroke.points) {
            assertEquals("All points must lie on ruler edge y=0.54", 0.54f, pt.y, 0.002f)
        }
        // Stylus pressure variation is preserved
        assertTrue(
            "Stylus pressure variation should be preserved",
            abs(stroke.points.first().pressure - stroke.points[1].pressure) > 0.1f
        )
        assertTrue("Stylus tilt should be preserved", stroke.points.first().tilt > 0.1f)
    }

    @Test
    fun lassoToolAndPhotoEditMode_areUnaffectedByActiveRuler() {
        val view = createMeasuredView(800, 1000)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 360f,
                halfThicknessPx = 40f
            )
        )

        // 1. Cut Lasso tool should NOT lock to ruler edge
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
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

        val t0 = SystemClock.uptimeMillis()
        val downLasso = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(300f to 548f))
        view.onTouchEvent(downLasso)
        assertNull("CUT_LASSO should never lock to ruler edge", view.getActiveStrokeRulerEdgeForTest())
        val upLasso = buildPointerEvent(t0, t0 + 20, MotionEvent.ACTION_UP, listOf(350f to 580f))
        view.onTouchEvent(upLasso)
        downLasso.recycle(); upLasso.recycle()

        // 2. Photo Edit Mode suppresses ruler edge locking and two-finger ruler capture
        CanvasRulerSelection.setPhotoEditMode(true)
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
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
            eyedropperActive = false
        )

        val t1 = t0 + 100
        val downPhoto = buildPointerEvent(t1, t1, MotionEvent.ACTION_DOWN, listOf(300f to 548f))
        view.onTouchEvent(downPhoto)
        assertNull("Photo edit mode should suppress ruler locking", view.getActiveStrokeRulerEdgeForTest())
        val upPhoto = buildPointerEvent(t1, t1 + 20, MotionEvent.ACTION_UP, listOf(350f to 580f))
        view.onTouchEvent(upPhoto)
        downPhoto.recycle(); upPhoto.recycle()
    }

    @Test
    fun drawPhysicalRulerOverlay_doesNotPolluteDryInkBitmap() {
        val view = createMeasuredView(400, 600)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 200f,
                centerY = 300f,
                angleDeg = 45f,
                halfLengthPx = 220f,
                halfThicknessPx = 30f
            )
        )

        val outBmp = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        view.draw(outCanvas)

        val dryInk = view.getDryInkBitmapForTest()
        assertNotNull(dryInk)
        // Dry-ink bitmap must remain completely transparent (ruler is overlay-only)
        assertEquals(0, dryInk!!.getPixel(dryInk.width / 2, dryInk.height / 2))
        outBmp.recycle()
    }

    @Test
    fun singleFingerDragInsideRulerBody_translatesAndClampsWithoutStrokeOrViewportChange() {
        val view = createMeasuredView(800, 1000)
        var committedStrokeCount = 0
        var viewportChangedCount = 0
        view.onStrokeCompleted = { committedStrokeCount++ }
        view.onViewportChanged = { _, _, _ -> viewportChangedCount++ }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 52f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        // Touch down directly on the ruler midline
        val down = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(400f to 500f))
        val move1 = buildPointerEvent(t0, t0 + 16, MotionEvent.ACTION_MOVE, listOf(480f to 560f))
        val moveClamp = buildPointerEvent(t0, t0 + 32, MotionEvent.ACTION_MOVE, listOf(2000f to -1000f))
        val up = buildPointerEvent(t0, t0 + 48, MotionEvent.ACTION_UP, listOf(2000f to -1000f))

        view.onTouchEvent(down)
        assertTrue("Single finger inside ruler body should start ruler drag", view.isSingleFingerRulerDraggingForTest())
        assertFalse("Single finger on ruler body must not start drawing stroke", view.isDrawingStrokeForTest())
        assertFalse("Quick eyedropper must not be armed on ruler body", view.isQuickEyedropperPendingForTest())

        view.onTouchEvent(move1)
        val afterMove1 = view.getRulerStateForTest()
        assertEquals(480f, afterMove1.centerX, 0.5f)
        assertEquals(560f, afterMove1.centerY, 0.5f)
        assertEquals(0f, afterMove1.angleDeg, 0.01f)

        view.onTouchEvent(moveClamp)
        val clamped = view.getRulerStateForTest()
        assertEquals("centerX must clamp to canvas width", 800f, clamped.centerX, 0.01f)
        assertEquals("centerY must clamp to canvas top 0", 0f, clamped.centerY, 0.01f)

        view.onTouchEvent(up)
        assertFalse(view.isSingleFingerRulerDraggingForTest())
        assertEquals("No stroke should be committed when dragging ruler", 0, committedStrokeCount)
        assertEquals("Viewport should not move when dragging ruler", 0, viewportChangedCount)
        down.recycle(); move1.recycle(); moveClamp.recycle(); up.recycle()

        // Verify ACTION_CANCEL also cleanly resets single-finger drag without committing ink
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 52f
            )
        )
        val t1 = t0 + 200
        val downCancel = buildPointerEvent(t1, t1, MotionEvent.ACTION_DOWN, listOf(400f to 500f))
        val cancel = buildPointerEvent(t1, t1 + 16, MotionEvent.ACTION_CANCEL, listOf(420f to 520f))
        view.onTouchEvent(downCancel)
        assertTrue(view.isSingleFingerRulerDraggingForTest())
        view.onTouchEvent(cancel)
        assertFalse(view.isSingleFingerRulerDraggingForTest())
        assertEquals(0, committedStrokeCount)
        downCancel.recycle(); cancel.recycle()
    }

    @Test
    fun singleFingerDrag_transitionsSeamlesslyToTwoFingerRotateWithoutInkOnLift() {
        val view = createMeasuredView(800, 1000)
        var committedStrokeCount = 0
        var viewportChangedCount = 0
        view.onStrokeCompleted = { committedStrokeCount++ }
        view.onViewportChanged = { _, _, _ -> viewportChangedCount++ }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 360f,
                halfThicknessPx = 40f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        // Start single-finger drag at (300, 500) and translate by (+20, +10)
        val down0 = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(300f to 500f))
        val drag0 = buildPointerEvent(t0, t0 + 16, MotionEvent.ACTION_MOVE, listOf(320f to 510f))
        // Second finger lands at (520, 510) -> seamless transition to two-finger transform
        val down1 = buildPointerEvent(
            t0,
            t0 + 24,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(320f to 510f, 520f to 510f)
        )
        // Rotate ~44° (snaps to 45°) and translate focus by (+20, +20)
        val move2 = buildPointerEvent(
            t0,
            t0 + 44,
            MotionEvent.ACTION_MOVE,
            listOf(368f to 461f, 512f to 599f)
        )
        // Lift second finger, then move remaining finger slightly and lift
        val up1 = buildPointerEvent(
            t0,
            t0 + 60,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(368f to 461f, 512f to 599f)
        )
        val moveAfterUp1 = buildPointerEvent(t0, t0 + 70, MotionEvent.ACTION_MOVE, listOf(380f to 470f))
        val up0 = buildPointerEvent(t0, t0 + 80, MotionEvent.ACTION_UP, listOf(380f to 470f))

        view.onTouchEvent(down0)
        assertTrue(view.isSingleFingerRulerDraggingForTest())
        view.onTouchEvent(drag0)
        assertEquals(420f, view.getRulerStateForTest().centerX, 0.5f)
        assertEquals(510f, view.getRulerStateForTest().centerY, 0.5f)

        view.onTouchEvent(down1)
        assertFalse(view.isSingleFingerRulerDraggingForTest())
        assertTrue(view.isTwoFingerRulerTransformingForTest())

        view.onTouchEvent(move2)
        view.onTouchEvent(up1)
        view.onTouchEvent(moveAfterUp1)
        view.onTouchEvent(up0)

        down0.recycle(); drag0.recycle(); down1.recycle(); move2.recycle()
        up1.recycle(); moveAfterUp1.recycle(); up0.recycle()

        val finalState = view.getRulerStateForTest()
        assertEquals("Angle should snap to 45° after two-finger handoff", 45f, finalState.angleDeg, 0.01f)
        assertFalse(view.isSingleFingerRulerDraggingForTest())
        assertFalse(view.isTwoFingerRulerTransformingForTest())
        assertEquals("Lifting a finger after handoff must not commit a stroke", 0, committedStrokeCount)
        assertEquals("Viewport must not zoom or pan during handoff", 0, viewportChangedCount)
    }

    @Test
    fun stylusAndFillInsideRulerBody_blockedWithoutBleedThroughInk() {
        val view = createMeasuredView(800, 1000)
        var committedStrokeCount = 0
        view.onStrokeCompleted = { committedStrokeCount++ }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 52f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        // 1. Stylus landing on ruler midline must NOT produce ink and must NOT drag ruler
        val sDown = buildPointerEvent(
            t0, t0, MotionEvent.ACTION_DOWN,
            listOf(400f to 500f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val sMove = buildPointerEvent(
            t0, t0 + 16, MotionEvent.ACTION_MOVE,
            listOf(460f to 510f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val sUp = buildPointerEvent(
            t0, t0 + 32, MotionEvent.ACTION_UP,
            listOf(460f to 510f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )

        view.onTouchEvent(sDown)
        assertFalse("Stylus on ruler body must not start stroke", view.isDrawingStrokeForTest())
        assertFalse("Stylus on ruler body must not start finger ruler drag", view.isSingleFingerRulerDraggingForTest())
        view.onTouchEvent(sMove)
        view.onTouchEvent(sUp)
        sDown.recycle(); sMove.recycle(); sUp.recycle()

        assertEquals(0, committedStrokeCount)
        assertEquals(400f, view.getRulerStateForTest().centerX, 0.01f)
        assertEquals(500f, view.getRulerStateForTest().centerY, 0.01f)

        // 2. FILL tool with stylus inside ruler body must also be blocked without ink
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FILL,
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
        val t1 = t0 + 100
        val fillDown = buildPointerEvent(
            t1, t1, MotionEvent.ACTION_DOWN,
            listOf(420f to 520f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val fillUp = buildPointerEvent(
            t1, t1 + 20, MotionEvent.ACTION_UP,
            listOf(420f to 520f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        view.onTouchEvent(fillDown)
        assertFalse(view.isDrawingStrokeForTest())
        view.onTouchEvent(fillUp)
        fillDown.recycle(); fillUp.recycle()
        assertEquals(0, committedStrokeCount)
    }

    @Test
    fun palmRejectionEnabled_fingerDragsRulerAndStylusLocksExteriorEdgeWithClampedEnds() {
        val view = createMeasuredView(800, 1000)
        var committed: CanvasStroke? = null
        var viewportChangedCount = 0
        view.onStrokeCompleted = { committed = it }
        view.onViewportChanged = { _, _, _ -> viewportChangedCount++ }

        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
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
            eyedropperActive = false
        )

        // Ruler centered at (400, 500), halfLength=200 (x in [200, 600]), halfThickness=40 (POSITIVE edge y=540)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 200f,
                halfThicknessPx = 40f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        // 1. Finger inside ruler body under palm rejection translates ruler instead of panning canvas
        val fDown = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(400f to 500f))
        val fMove = buildPointerEvent(t0, t0 + 16, MotionEvent.ACTION_MOVE, listOf(440f to 520f))
        val fUp = buildPointerEvent(t0, t0 + 32, MotionEvent.ACTION_UP, listOf(440f to 520f))
        view.onTouchEvent(fDown)
        assertTrue("Finger on ruler body should drag ruler even when palm rejection is enabled", view.isSingleFingerRulerDraggingForTest())
        view.onTouchEvent(fMove)
        view.onTouchEvent(fUp)
        fDown.recycle(); fMove.recycle(); fUp.recycle()

        assertEquals(440f, view.getRulerStateForTest().centerX, 0.5f)
        assertEquals(520f, view.getRulerStateForTest().centerY, 0.5f)
        assertEquals(0, viewportChangedCount)
        assertNull(committed)

        // 2. While finger drags ruler, stylus lands on POSITIVE exterior edge (y = 560 + 15 = 575)
        //    -> cancels single-finger drag, locks to POSITIVE edge, and clamps stroke X to [240, 640]
        val t1 = t0 + 100
        val fDown2 = buildPointerEvent(t1, t1, MotionEvent.ACTION_DOWN, listOf(440f to 520f))
        val sDown = buildPointerEvent(
            t1,
            t1 + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(440f to 520f, 300f to 575f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS)
        )
        // Move stylus way past right end of ruler (x = 780 > 640)
        val sMove = buildPointerEvent(
            t1,
            t1 + 26,
            MotionEvent.ACTION_MOVE,
            listOf(440f to 520f, 780f to 580f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS)
        )
        val sUp = buildPointerEvent(
            t1,
            t1 + 40,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(440f to 520f, 780f to 580f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS)
        )
        val fUp2 = buildPointerEvent(t1, t1 + 50, MotionEvent.ACTION_UP, listOf(440f to 520f))

        view.onTouchEvent(fDown2)
        assertTrue(view.isSingleFingerRulerDraggingForTest())
        view.onTouchEvent(sDown)
        assertFalse("Stylus landing under palm rejection must cancel single-finger ruler drag", view.isSingleFingerRulerDraggingForTest())
        assertEquals(CanvasRulerMath.RulerEdge.POSITIVE, view.getActiveStrokeRulerEdgeForTest())
        view.onTouchEvent(sMove)
        view.onTouchEvent(sUp)
        view.onTouchEvent(fUp2)
        fDown2.recycle(); sDown.recycle(); sMove.recycle(); sUp.recycle(); fUp2.recycle()

        assertNotNull("Stylus stroke along exterior edge should commit", committed)
        val stroke = committed!!
        // Ruler centerX=440, halfLength=200 -> max X is 640 / 800 = 0.80f; POSITIVE edge Y is (520 + 40) / 1000 = 0.56f
        for (pt in stroke.points) {
            assertEquals(0.56f, pt.y, 0.002f)
            assertTrue("Projected X must not exceed visible ruler right end 0.80", pt.x <= 0.802f)
            assertTrue("Projected X must not precede visible ruler left end 0.30", pt.x >= 0.298f)
        }
        assertEquals("Last point should clamp to visible right end 0.80", 0.80f, stroke.points.last().x, 0.002f)
    }

    @Test
    fun viewportZoomAndPan_keepsRulerAlignedToPaperAnchorAndProjectsGuidedStroke() {
        val view = createMeasuredView(800, 1000)
        var committed: CanvasStroke? = null
        view.onStrokeCompleted = { committed = it }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 40f
            )
        )

        // Zoom in 2x and pan viewport
        val scale = 2.0f
        val ox = -200f
        val oy = -300f
        view.setViewportForTest(scale, ox, oy)

        // World anchor stays locked to paper (400, 500), while screen projection tracks viewport
        val worldState = view.getRulerStateForTest()
        assertEquals(400f, worldState.centerX, 0.01f)
        assertEquals(500f, worldState.centerY, 0.01f)

        val screenState = view.getScreenRulerStateForTest()
        assertEquals(400f * scale + ox, screenState.centerX, 0.01f)
        assertEquals(500f * scale + oy, screenState.centerY, 0.01f)

        val (mappedBackX, mappedBackY) = CanvasRulerMath.screenToCanvasPoint(
            screenState.centerX,
            screenState.centerY,
            scale,
            ox,
            oy
        )
        assertEquals(400f, mappedBackX, 0.01f)
        assertEquals(500f, mappedBackY, 0.01f)

        // Draw along the screen-projected POSITIVE edge (screenY = screenCenterY + screenHalfThick + 12px)
        val expectedScreenEdgeY = screenState.centerY + screenState.halfThicknessPx
        val expectedNormY = ((expectedScreenEdgeY - oy) / scale) / 1000f
        val t0 = SystemClock.uptimeMillis()
        val down = buildPointerEvent(
            t0, t0, MotionEvent.ACTION_DOWN,
            listOf(350f to (expectedScreenEdgeY + 12f)),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val move = buildPointerEvent(
            t0, t0 + 16, MotionEvent.ACTION_MOVE,
            listOf(550f to (expectedScreenEdgeY + 26f)),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val up = buildPointerEvent(
            t0, t0 + 32, MotionEvent.ACTION_UP,
            listOf(700f to (expectedScreenEdgeY - 8f)),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )

        view.onTouchEvent(down)
        assertEquals(CanvasRulerMath.RulerEdge.POSITIVE, view.getActiveStrokeRulerEdgeForTest())
        view.onTouchEvent(move)
        view.onTouchEvent(up)
        down.recycle(); move.recycle(); up.recycle()

        assertNotNull("Guided stroke under zoomed viewport should commit", committed)
        for (pt in committed!!.points) {
            assertEquals("All points must align to zoomed ruler edge", expectedNormY, pt.y, 0.002f)
        }
    }

    @Test
    fun zoomLoupeActive_keepsRulerEffectiveAndAllowsEdgeLocking() {
        val view = createMeasuredView(800, 1000)
        var committed: CanvasStroke? = null
        view.onStrokeCompleted = { committed = it }

        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 40f
            )
        )
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.25f,
                centerYNorm = 0.2f,
                magnification = 3.0f
            )
        )

        assertTrue("Ruler must remain effective while zoom loupe is active", view.isRulerEffective())

        val t0 = SystemClock.uptimeMillis()
        val down = buildPointerEvent(
            t0, t0, MotionEvent.ACTION_DOWN,
            listOf(260f to 555f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val move = buildPointerEvent(
            t0, t0 + 16, MotionEvent.ACTION_MOVE,
            listOf(460f to 570f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val up = buildPointerEvent(
            t0, t0 + 32, MotionEvent.ACTION_UP,
            listOf(560f to 525f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )

        view.onTouchEvent(down)
        assertEquals(
            "Edge locking must stay active when zoom loupe is open",
            CanvasRulerMath.RulerEdge.POSITIVE,
            view.getActiveStrokeRulerEdgeForTest()
        )
        view.onTouchEvent(move)
        view.onTouchEvent(up)
        down.recycle(); move.recycle(); up.recycle()

        assertNotNull(committed)
        for (pt in committed!!.points) {
            assertEquals(0.54f, pt.y, 0.002f)
        }
    }

    @Test
    fun fillToolNearRulerEdge_locksAndProjectsCleanStraightBoundary() {
        val view = createMeasuredView(800, 1000)
        var committed: CanvasStroke? = null
        view.onStrokeCompleted = { committed = it }

        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FILL,
            colorArgb = 0xFF2B6CB0L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )

        // Horizontal ruler at y=500, halfThickness=40 -> POSITIVE edge at y=540
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 40f
            )
        )

        val t0 = SystemClock.uptimeMillis()
        val down = buildPointerEvent(
            t0, t0, MotionEvent.ACTION_DOWN,
            listOf(220f to 554f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val move = buildPointerEvent(
            t0, t0 + 16, MotionEvent.ACTION_MOVE,
            listOf(420f to 575f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )
        val up = buildPointerEvent(
            t0, t0 + 32, MotionEvent.ACTION_UP,
            listOf(580f to 515f),
            toolTypes = listOf(MotionEvent.TOOL_TYPE_STYLUS)
        )

        view.onTouchEvent(down)
        assertEquals(
            "BrushTool.FILL should lock to ruler edge",
            CanvasRulerMath.RulerEdge.POSITIVE,
            view.getActiveStrokeRulerEdgeForTest()
        )
        view.onTouchEvent(move)
        view.onTouchEvent(up)
        down.recycle(); move.recycle(); up.recycle()

        assertNotNull("Expected guided FILL stroke to commit", committed)
        assertEquals(BrushTool.FILL.name, committed!!.tool)
        for (pt in committed!!.points) {
            assertEquals("FILL boundary points must project onto ruler edge y=0.54", 0.54f, pt.y, 0.002f)
        }
    }

    @Test
    fun twoFingerGestureInsideLoupeOnProjectedRuler_rotatesAndTranslatesAtMagnifiedScaleWithoutLoupePinch() {
        val view = createMeasuredView(800, 1000)
        var viewportChangedCount = 0
        view.onViewportChanged = { _, _, _ -> viewportChangedCount++ }

        // Main-viewport ruler sits at y=550 (halfThickness=20 -> y in [530, 570]).
        // Under a 3x loupe centered at (400, 500), the optically projected ruler sits at
        // y = 500 + (550 - 500) * 3 = 650 with halfThickness = 60 (y in [590, 710]).
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 550f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 20f
            )
        )
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = 3.0f
            )
        )

        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val paddingPx = CanvasRulerMath.TWO_FINGER_HIT_PADDING_DP * density
        // Touch points at y=680 are strictly inside the loupe-projected ruler ([590, 710])
        // and inside the loupe radius, but outside the unmagnified main-viewport ruler hit band.
        assertFalse(
            "Main-viewport ruler must not hit at y=680 so test proves loupe optical projection is used",
            CanvasRulerMath.isTwoFingerGestureHittingRuler(
                320f, 680f, 480f, 680f,
                state = view.getScreenRulerStateForTest(),
                paddingPx = paddingPx
            )
        )
        assertTrue(
            "Loupe-projected ruler must hit at y=680",
            CanvasRulerMath.isTwoFingerGestureHittingRuler(
                320f, 680f, 480f, 680f,
                state = view.getLoupeScreenRulerStateForTest()!!,
                paddingPx = paddingPx
            )
        )

        val t0 = SystemClock.uptimeMillis()
        val down0 = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(320f to 680f))
        val down1 = buildPointerEvent(
            t0,
            t0 + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(320f to 680f, 480f to 680f)
        )
        // Translate focus from (400, 680) by (+30, -60) to (430, 620) and rotate +45°
        // Half-vector of length 80 at 45° is (~56.57, ~56.57)
        val move = buildPointerEvent(
            t0,
            t0 + 30,
            MotionEvent.ACTION_MOVE,
            listOf(373.43f to 563.43f, 486.57f to 676.57f)
        )
        val up1 = buildPointerEvent(
            t0,
            t0 + 50,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(373.43f to 563.43f, 486.57f to 676.57f)
        )
        val up0 = buildPointerEvent(t0, t0 + 60, MotionEvent.ACTION_UP, listOf(373.43f to 563.43f))

        view.onTouchEvent(down0)
        view.onTouchEvent(down1)
        assertTrue("Loupe projected ruler should claim two-finger gesture", view.isTwoFingerRulerTransformingForTest())
        assertTrue("Two-finger ruler transform should record loupe context", view.isTwoFingerRulerStartedInLoupeForTest())
        assertFalse("Loupe pinch must not hijack ruler rotation", view.isPinchingLoupeForTest())

        view.onTouchEvent(move)
        view.onTouchEvent(up1)
        assertFalse(view.isTwoFingerRulerTransformingForTest())
        assertFalse(view.isTwoFingerRulerStartedInLoupeForTest())
        view.onTouchEvent(up0)

        down0.recycle(); down1.recycle(); move.recycle(); up1.recycle(); up0.recycle()

        val updated = view.getRulerStateForTest()
        assertEquals("centerX should shift by +30 / (1.0 * 3.0) = +10", 410f, updated.centerX, 0.5f)
        assertEquals("centerY should shift by -60 / (1.0 * 3.0) = -20", 530f, updated.centerY, 0.5f)
        assertEquals("Angle should rotate and snap to 45°", 45f, updated.angleDeg, 0.01f)
        assertEquals("Loupe magnification must stay unchanged", 3.0f, view.getLoupeStateForTest().magnification, 0.001f)
        assertEquals("Viewport must not zoom or pan", 0, viewportChangedCount)
    }

    @Test
    fun singleFingerLoupeRulerDrag_transitionsToTwoFingerTransformPreservingLoupeScale() {
        val view = createMeasuredView(800, 1000)
        // Viewport scale = 2.0, offset = (-400, -500) -> world (400, 500) maps to screen (400, 500)
        view.setViewportForTest(scale = 2.0f, ox = -400f, oy = -500f)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 150f,
                halfThicknessPx = 20f
            )
        )
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = 2.5f
            )
        )

        // Effective translation scale inside loupe = viewScale (2.0) * magnification (2.5) = 5.0
        val t0 = SystemClock.uptimeMillis()
        val down0 = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(360f to 500f))
        val drag0 = buildPointerEvent(t0, t0 + 16, MotionEvent.ACTION_MOVE, listOf(385f to 550f))
        val down1 = buildPointerEvent(
            t0,
            t0 + 24,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(385f to 550f, 485f to 550f)
        )
        // Two-finger pure translation by (+50, -25) -> world delta (+10, -5)
        val move2 = buildPointerEvent(
            t0,
            t0 + 44,
            MotionEvent.ACTION_MOVE,
            listOf(435f to 525f, 535f to 525f)
        )
        val up1 = buildPointerEvent(
            t0,
            t0 + 60,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(435f to 525f, 535f to 525f)
        )
        val up0 = buildPointerEvent(t0, t0 + 70, MotionEvent.ACTION_UP, listOf(435f to 525f))

        view.onTouchEvent(down0)
        assertTrue("Single finger inside loupe ruler body should start drag", view.isSingleFingerRulerDraggingForTest())
        view.onTouchEvent(drag0)
        assertEquals(405f, view.getRulerStateForTest().centerX, 0.25f)
        assertEquals(510f, view.getRulerStateForTest().centerY, 0.25f)

        view.onTouchEvent(down1)
        assertFalse(view.isSingleFingerRulerDraggingForTest())
        assertTrue(view.isTwoFingerRulerTransformingForTest())
        assertTrue("Loupe context must be preserved across single-to-two-finger handoff", view.isTwoFingerRulerStartedInLoupeForTest())
        assertFalse(view.isPinchingLoupeForTest())

        view.onTouchEvent(move2)
        val afterTwoFingerMove = view.getRulerStateForTest()
        assertEquals("centerX must divide focusDx by viewScale * magnification (5.0)", 415f, afterTwoFingerMove.centerX, 0.25f)
        assertEquals("centerY must divide focusDy by viewScale * magnification (5.0)", 505f, afterTwoFingerMove.centerY, 0.25f)

        view.onTouchEvent(up1)
        assertFalse(view.isTwoFingerRulerTransformingForTest())
        assertFalse(view.isTwoFingerRulerStartedInLoupeForTest())
        view.onTouchEvent(up0)

        down0.recycle(); drag0.recycle(); down1.recycle(); move2.recycle(); up1.recycle(); up0.recycle()
        assertEquals(2.5f, view.getLoupeStateForTest().magnification, 0.001f)
    }

    @Test
    fun loupeEmptyAreaPinchAndMainViewportRulerRotate_remainUnaffectedByLoupeRulerArbitration() {
        val view = createMeasuredView(800, 1000)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 820f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 30f
            )
        )
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.25f,
                magnification = 2.5f
            )
        )

        // 1. Two-finger pinch in empty area inside loupe (y=250) must zoom loupe without moving ruler
        val t0 = SystemClock.uptimeMillis()
        val pDown0 = buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(340f to 250f))
        val pDown1 = buildPointerEvent(
            t0,
            t0 + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(340f to 250f, 460f to 250f)
        )
        val pMove = buildPointerEvent(
            t0,
            t0 + 30,
            MotionEvent.ACTION_MOVE,
            listOf(280f to 250f, 520f to 250f)
        )
        val pUp1 = buildPointerEvent(
            t0,
            t0 + 50,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(280f to 250f, 520f to 250f)
        )
        val pUp0 = buildPointerEvent(t0, t0 + 60, MotionEvent.ACTION_UP, listOf(280f to 250f))

        view.onTouchEvent(pDown0)
        view.onTouchEvent(pDown1)
        assertFalse("Empty loupe area must not trigger ruler transform", view.isTwoFingerRulerTransformingForTest())
        assertFalse(view.isTwoFingerRulerStartedInLoupeForTest())
        view.onTouchEvent(pMove)
        assertTrue("Pinch in empty loupe area should enter loupe pinch", view.isPinchingLoupeForTest())
        view.onTouchEvent(pUp1)
        view.onTouchEvent(pUp0)
        pDown0.recycle(); pDown1.recycle(); pMove.recycle(); pUp1.recycle(); pUp0.recycle()

        assertTrue(
            "Loupe magnification should increase on empty-area pinch out",
            view.getLoupeStateForTest().magnification > 2.8f
        )
        assertEquals(400f, view.getRulerStateForTest().centerX, 0.01f)
        assertEquals(820f, view.getRulerStateForTest().centerY, 0.01f)
        assertEquals(0f, view.getRulerStateForTest().angleDeg, 0.01f)

        // 2. Two-finger rotate & translate on main-viewport ruler outside loupe (y=820) must use 1x viewport scale
        val t1 = t0 + 200
        val rDown0 = buildPointerEvent(t1, t1, MotionEvent.ACTION_DOWN, listOf(300f to 820f))
        val rDown1 = buildPointerEvent(
            t1,
            t1 + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(300f to 820f, 500f to 820f)
        )
        // Translate focus from (400, 820) by (+40, -20) to (440, 800) and rotate +45°
        val rMove = buildPointerEvent(
            t1,
            t1 + 30,
            MotionEvent.ACTION_MOVE,
            listOf(369.29f to 729.29f, 510.71f to 870.71f)
        )
        val rUp1 = buildPointerEvent(
            t1,
            t1 + 50,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(369.29f to 729.29f, 510.71f to 870.71f)
        )
        val rUp0 = buildPointerEvent(t1, t1 + 60, MotionEvent.ACTION_UP, listOf(369.29f to 729.29f))

        view.onTouchEvent(rDown0)
        view.onTouchEvent(rDown1)
        assertTrue("Main-viewport ruler should claim two-finger gesture", view.isTwoFingerRulerTransformingForTest())
        assertFalse("Main-viewport ruler gesture must not set loupe context", view.isTwoFingerRulerStartedInLoupeForTest())
        view.onTouchEvent(rMove)
        view.onTouchEvent(rUp1)
        view.onTouchEvent(rUp0)
        rDown0.recycle(); rDown1.recycle(); rMove.recycle(); rUp1.recycle(); rUp0.recycle()

        val rulerAfterMain = view.getRulerStateForTest()
        assertEquals("Main-viewport ruler centerX should shift at 1x scale", 440f, rulerAfterMain.centerX, 0.5f)
        assertEquals("Main-viewport ruler centerY should shift at 1x scale", 800f, rulerAfterMain.centerY, 0.5f)
        assertEquals("Main-viewport ruler should rotate and snap to 45°", 45f, rulerAfterMain.angleDeg, 0.01f)
    }
}
