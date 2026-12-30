package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingSurfaceViewCrossToolBugsTest {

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

    private fun createMeasuredView(
        width: Int = 800,
        height: Int = 1000,
        strokes: List<CanvasStroke> = emptyList(),
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        selectedLassoIds: Set<String> = emptySet(),
        eyedropperActive: Boolean = false,
        loupeActive: Boolean = false,
        loupeMagnification: Float = 4.0f
    ): DrawingSurfaceView {
        val context: Context = ApplicationProvider.getApplicationContext()
        return DrawingSurfaceView(context).apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, width, height)
            updateState(
                strokes = strokes,
                photos = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = null,
                tool = tool,
                colorArgb = 0xFF1F1C19L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = true,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = selectedLassoIds,
                eyedropperActive = eyedropperActive,
                loupeActive = loupeActive,
                loupeMagnification = loupeMagnification
            )
        }
    }

    private fun buildPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        coords: List<Pair<Float, Float>>,
        pointerIds: List<Int> = coords.indices.toList(),
        toolTypes: List<Int> = List(coords.size) { MotionEvent.TOOL_TYPE_FINGER }
    ): MotionEvent {
        val props = Array(coords.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointerIds[i]
                toolType = toolTypes[i]
            }
        }
        val pointerCoords = Array(coords.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = coords[i].first
                y = coords[i].second
                pressure = 0.6f
                size = 1f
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

    private fun dispatchAndRecycle(view: DrawingSurfaceView, event: MotionEvent) {
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    // -------------------------------------------------------------------------
    // 1. Ruler area 2-finger undo / 3-finger redo & post-transform protection
    // -------------------------------------------------------------------------

    @Test
    fun rulerArea_twoFingerTapTriggersUndo_andThreeFingerTapTriggersRedo() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 60f
            )
        )

        var undoCount = 0
        var redoCount = 0
        var committedStrokes = 0
        view.onUndoRequested = { undoCount++; true }
        view.onRedoRequested = { redoCount++; true }
        view.onStrokeCompleted = { committedStrokes++ }

        // Quick 2-finger tap directly on ruler body
        val t0 = SystemClock.uptimeMillis()
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(350f to 500f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 16L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(350f to 500f, 450f to 500f),
                listOf(0, 1)
            )
        )
        assertTrue(view.isTwoFingerRulerTransformingForTest())

        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 50L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(350f to 500f, 450f to 500f),
                listOf(0, 1)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 70L, MotionEvent.ACTION_UP, listOf(350f to 500f), listOf(0))
        )

        assertEquals("2-finger tap over ruler should trigger undo", 1, undoCount)
        assertEquals("2-finger tap should not trigger redo", 0, redoCount)
        assertEquals("2-finger tap over ruler must not commit stray ink", 0, committedStrokes)

        // Quick 3-finger tap directly on ruler body
        val t1 = t0 + 400L
        dispatchAndRecycle(
            view,
            buildPointerEvent(t1, t1, MotionEvent.ACTION_DOWN, listOf(320f to 500f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t1,
                t1 + 15L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(320f to 500f, 400f to 500f),
                listOf(0, 1)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t1,
                t1 + 30L,
                MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(320f to 500f, 400f to 500f, 480f to 500f),
                listOf(0, 1, 2)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t1,
                t1 + 60L,
                MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(320f to 500f, 400f to 500f, 480f to 500f),
                listOf(0, 1, 2)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t1,
                t1 + 80L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(320f to 500f, 400f to 500f),
                listOf(0, 1)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t1, t1 + 100L, MotionEvent.ACTION_UP, listOf(320f to 500f), listOf(0))
        )

        assertEquals("3-finger tap over ruler should trigger redo", 1, redoCount)
        assertEquals("Undo count should remain 1 after 3-finger redo", 1, undoCount)
        assertEquals("3-finger tap over ruler must not commit stray ink", 0, committedStrokes)
    }

    @Test
    fun rulerArea_twoFingerRotateThenRelease_keepsStrayInkProtectionAndSkipsUndo() {
        val view = createMeasuredView(width = 800, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        view.setRulerStateForTest(
            CanvasRulerState(
                active = true,
                centerX = 400f,
                centerY = 500f,
                angleDeg = 0f,
                halfLengthPx = 300f,
                halfThicknessPx = 60f
            )
        )

        var undoCount = 0
        var committedStrokes = 0
        view.onUndoRequested = { undoCount++; true }
        view.onStrokeCompleted = { committedStrokes++ }

        val t0 = SystemClock.uptimeMillis()
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(320f to 500f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 16L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(320f to 500f, 480f to 500f),
                listOf(0, 1)
            )
        )
        // Rotate and translate ruler
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 40L,
                MotionEvent.ACTION_MOVE,
                listOf(340f to 460f, 500f to 560f),
                listOf(0, 1)
            )
        )
        // Lift 2nd finger
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 60L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(340f to 460f, 500f to 560f),
                listOf(0, 1)
            )
        )
        // Remaining finger drags before lifting — must be suppressed (no ink, no extra ruler jump)
        val rulerAfterTransform = view.getRulerStateForTest()
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 80L, MotionEvent.ACTION_MOVE, listOf(200f to 200f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 100L, MotionEvent.ACTION_UP, listOf(200f to 200f), listOf(0))
        )

        assertTrue(
            "Ruler should have moved or rotated during two-finger transform",
            abs(rulerAfterTransform.angleDeg) > 1f || abs(rulerAfterTransform.centerX - 400f) > 5f
        )
        assertEquals("Two-finger ruler transform must not trigger undo", 0, undoCount)
        assertEquals("Remaining finger lift after ruler transform must not draw ink", 0, committedStrokes)
        assertFalse(view.isTwoFingerRulerTransformingForTest())
    }

    // -------------------------------------------------------------------------
    // 2. Dedicated eyedropper multi-touch pass-through prevention
    // -------------------------------------------------------------------------

    @Test
    fun dedicatedEyedropper_secondFingerTouch_doesNotLeakToViewportTransformOrHideChrome() {
        val view = createMeasuredView(width = 800, height = 1000, eyedropperActive = true)
        val viewportTransformSignals = mutableListOf<Boolean>()
        var viewportChangedCount = 0
        val pickedColors = mutableListOf<Long>()

        view.onViewportTransformingChanged = { viewportTransformSignals.add(it) }
        view.onViewportChanged = { _, _, _ -> viewportChangedCount++ }
        view.onEyedropperColorPicked = { pickedColors.add(it) }

        val t0 = SystemClock.uptimeMillis()
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(300f to 400f), listOf(0))
        )
        // Accidental 2nd finger touches down while sampling with dedicated eyedropper
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 20L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(300f to 400f, 520f to 620f),
                listOf(0, 1)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 40L,
                MotionEvent.ACTION_MOVE,
                listOf(320f to 420f, 600f to 700f),
                listOf(0, 1)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(
                t0,
                t0 + 60L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(320f to 420f, 600f to 700f),
                listOf(0, 1)
            )
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 80L, MotionEvent.ACTION_UP, listOf(320f to 420f), listOf(0))
        )

        assertTrue(
            "Dedicated eyedropper must never trigger viewport transform chrome hiding; got $viewportTransformSignals",
            viewportTransformSignals.isEmpty()
        )
        assertEquals("Dedicated eyedropper must not pan/zoom viewport", 0, viewportChangedCount)
        assertEquals("Dedicated eyedropper should still pick color on release", 1, pickedColors.size)
    }

    // -------------------------------------------------------------------------
    // 3. High-res lasso drag smudge downsampled source bitmap alignment
    // -------------------------------------------------------------------------

    @Test
    fun highResLassoDragWithSmudge_writesInkIntoDownsampledSmudgeSourceDimensions() {
        val strokeInk = CanvasStroke(
            id = "ink_1",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFE53935L,
            baseSize = 24f,
            points = listOf(
                StrokePoint(0.72f, 0.75f, 0.8f),
                StrokePoint(0.76f, 0.75f, 0.8f),
                StrokePoint(0.80f, 0.75f, 0.8f)
            )
        )
        val strokeSmudge = CanvasStroke(
            id = "smudge_1",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 24f,
            points = listOf(
                StrokePoint(0.74f, 0.72f, 0.8f),
                StrokePoint(0.76f, 0.78f, 0.8f)
            )
        )

        // 4096x2048 exceeds maxDim=2048, so dryInkBitmap & lassoSmudgeSourceBitmap are 0.5x (2048x1024).
        val view = createMeasuredView(
            width = 4096,
            height = 2048,
            strokes = listOf(strokeInk, strokeSmudge),
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = setOf("ink_1", "smudge_1")
        )

        // Start dragging lasso near (0.76, 0.75) -> screen (3112.96, 1536)
        val t0 = SystemClock.uptimeMillis()
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(3113f to 1536f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 20L, MotionEvent.ACTION_MOVE, listOf(3154f to 1536f), listOf(0))
        )

        val scratchTarget = Bitmap.createBitmap(256, 128, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(scratchTarget))
            val smudgeSource = view.getLassoSmudgeSourceBitmapForTest()
            assertNotNull("Expected lassoSmudgeSourceBitmap to be prepared during smudge lasso drag", smudgeSource)
            assertEquals("Expected 0.5x downsampled width", 2048, smudgeSource!!.width)
            assertEquals("Expected 0.5x downsampled height", 1024, smudgeSource.height)

            // Dragged ink center is around norm (0.77, 0.75) -> downsampled pixel (1577, 768).
            // Before the fix, rendering with View wF=4096/hF=2048 drew at (3154, 1536), completely
            // outside the 2048x1024 bitmap, leaving this region fully transparent.
            var nonTransparentPixels = 0
            for (py in 750..786) {
                for (px in 1540..1610) {
                    if (Color.alpha(smudgeSource.getPixel(px, py)) > 20) {
                        nonTransparentPixels++
                    }
                }
            }
            assertTrue(
                "Expected dragged ink to be rasterized inside downsampled smudgeSourceBitmap near (1577, 768), found $nonTransparentPixels pixels",
                nonTransparentPixels > 20
            )
            assertEquals("Expected smudge source bitmap to be prepared once", 1, view.totalLassoSmudgeSourcePreparesForTest)
            assertEquals("Expected lifted lasso snapshot to be baked once", 1, view.totalLassoSnapshotBakesForTest)

            // Subsequent drag frame must reuse snapshot without re-preparing smudgeSourceBitmap
            dispatchAndRecycle(
                view,
                buildPointerEvent(t0, t0 + 40L, MotionEvent.ACTION_MOVE, listOf(3195f to 1536f), listOf(0))
            )
            view.draw(Canvas(scratchTarget))
            assertEquals("Subsequent drag frame must not re-prepare smudgeSourceBitmap", 1, view.totalLassoSmudgeSourcePreparesForTest)
            assertEquals("Subsequent drag frame must not re-bake lasso snapshot", 1, view.totalLassoSnapshotBakesForTest)
        } finally {
            scratchTarget.recycle()
        }
    }

    // -------------------------------------------------------------------------
    // 4. Circular loupe single-finger lasso drag coordinate mapping
    // -------------------------------------------------------------------------

    @Test
    fun loupeActive_singleFingerLassoDragInsideLoupe_mapsDeltaInLoupeSpaceWithoutJump() {
        val selectedStroke = CanvasStroke(
            id = "s_loupe",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.515f, 0.515f, 0.6f),
                StrokePoint(0.535f, 0.525f, 0.6f)
            )
        )
        val view = createMeasuredView(
            width = 800,
            height = 1000,
            strokes = listOf(selectedStroke),
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = setOf("s_loupe"),
            loupeActive = true,
            loupeMagnification = 4.0f
        )
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = 4.0f
            )
        )

        var committedDx = Float.NaN
        var committedDy = Float.NaN
        view.onLassoTransformCommitted = { _, dx, dy, _, _, _, _, _ ->
            committedDx = dx
            committedDy = dy
        }

        // Loupe center is screen (400, 500) with 4x magnification.
        // Screen (480, 580) is inside the loupe draw zone (dist ~113px < radius) and maps to:
        //   canvasX = 400 + (480 - 400) / 4 = 420 -> normX = 0.525
        //   canvasY = 500 + (580 - 500) / 4 = 520 -> normY = 0.520
        // Dragging +20px in X and +20px in Y inside the loupe should move the selection by:
        //   dx = (20 / 4) / 800 = 0.00625
        //   dy = (20 / 4) / 1000 = 0.00500
        // Without useLoupeMapping=strokeStartedInLoupe, it would jump to unmagnified norm (0.625 - 0.525 = 0.10).
        val t0 = SystemClock.uptimeMillis()
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0, MotionEvent.ACTION_DOWN, listOf(480f to 580f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 30L, MotionEvent.ACTION_MOVE, listOf(500f to 600f), listOf(0))
        )
        dispatchAndRecycle(
            view,
            buildPointerEvent(t0, t0 + 60L, MotionEvent.ACTION_UP, listOf(500f to 600f), listOf(0))
        )

        assertFalse("Expected lasso drag to commit transform", committedDx.isNaN())
        assertEquals("Expected loupe-scaled dx without coordinate teleport", 0.00625f, committedDx, 0.002f)
        assertEquals("Expected loupe-scaled dy without coordinate teleport", 0.00500f, committedDy, 0.002f)
    }
}
