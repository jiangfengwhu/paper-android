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

        // Open auxiliary studio drawer and verify Chinese ruler label & accessibility
        composeRule.onNodeWithTag("canvas_add_photo_button").performClick()
        composeRule.onNodeWithTag("drawer_ruler_toggle").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("显示实体直尺").assertExists()

        // Tap ruler toggle -> activates ruler in StateFlow and DrawingSurfaceView
        composeRule.onNodeWithTag("drawer_ruler_toggle").performClick()
        assertTrue(CanvasRulerSelection.current)
        assertTrue(view.getRulerStateForTest().active)

        // Re-open drawer -> accessibility updates to "收起实体直尺", tapping hides ruler
        composeRule.onNodeWithTag("canvas_add_photo_button").performClick()
        composeRule.onNodeWithContentDescription("收起实体直尺").assertExists()
        composeRule.onNodeWithTag("drawer_ruler_toggle").performScrollTo().performClick()
        assertFalse(CanvasRulerSelection.current)
        assertFalse(view.getRulerStateForTest().active)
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
}
