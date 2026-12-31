package com.example.ui.canvas

import android.content.Context
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawingSurfaceViewLassoTransformTest {

    private data class CommittedTransform(
        val selectedIds: Set<String>,
        val dxNorm: Float,
        val dyNorm: Float,
        val scaleFactor: Float,
        val rotationRad: Float,
        val pivotX: Float,
        val pivotY: Float,
        val aspectRatio: Float
    )

    private fun createViewWithSelection(
        width: Int = 1000,
        height: Int = 1000,
        selectedIds: Set<String> = setOf("stroke_1")
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        val stroke = CanvasStroke(
            id = "stroke_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.4f, 0.4f, 0.5f),
                StrokePoint(0.6f, 0.6f, 0.5f)
            )
        )
        view.updateState(
            strokes = listOf(stroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = true,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedIds,
            eyedropperActive = false
        )
        return view
    }

    private fun multiTouchEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        vararg pointers: Triple<Int, Float, Float>
    ): MotionEvent {
        val props = Array(pointers.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointers[i].first
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(pointers.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = pointers[i].second
                y = pointers[i].third
                pressure = 0.5f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            pointers.size,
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

    @Test
    fun twoFingerPinch_scalesSelectedLassoAndCommitsActualScale() {
        val view = createViewWithSelection()
        var committed: CommittedTransform? = null
        var viewportChanged = false
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }
        view.onViewportChanged = { _, _, _ -> viewportChanged = true }

        val t0 = 1000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 500f),
                Triple(1, 600f, 500f)
            )
        )
        // Span doubles from 200px to 400px around focus (500, 500)
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 300f, 500f),
                Triple(1, 700f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 90,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 300f, 500f),
                Triple(1, 700f, 500f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 110, MotionEvent.ACTION_UP, Triple(0, 300f, 500f)))

        val result = committed
        assertNotNull("Expected lasso transform commit", result)
        assertEquals(setOf("stroke_1"), result!!.selectedIds)
        assertEquals(2.0f, result.scaleFactor, 0.01f)
        assertEquals(0f, result.rotationRad, 0.01f)
        assertEquals(0f, result.dxNorm, 0.01f)
        assertEquals(0f, result.dyNorm, 0.01f)
        assertEquals(0.5f, result.pivotX, 0.01f)
        assertEquals(0.5f, result.pivotY, 0.01f)
        assertFalse("Viewport should not zoom during two-finger lasso transform", viewportChanged)
    }

    @Test
    fun twoFingerPinch_clampsScaleBetweenMinAndMax() {
        val view = createViewWithSelection()
        var committed: CommittedTransform? = null
        // Expand 10x -> clamped to 5.0f
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }
        val t0 = 2000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 450f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 450f, 500f),
                Triple(1, 550f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 0f, 500f),
                Triple(1, 1000f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 0f, 500f),
                Triple(1, 1000f, 500f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 100, MotionEvent.ACTION_UP, Triple(0, 0f, 500f)))
        assertEquals(5.0f, committed!!.scaleFactor, 0.001f)

        // Shrink 20x -> clamped to 0.2f
        committed = null
        val t1 = 3000L
        view.onTouchEvent(multiTouchEvent(t1, t1, MotionEvent.ACTION_DOWN, Triple(0, 100f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t1,
                t1 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 100f, 500f),
                Triple(1, 900f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t1,
                t1 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 480f, 500f),
                Triple(1, 520f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t1,
                t1 + 80,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 480f, 500f),
                Triple(1, 520f, 500f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t1, t1 + 100, MotionEvent.ACTION_UP, Triple(0, 480f, 500f)))
        assertEquals(0.2f, committed!!.scaleFactor, 0.001f)
    }

    @Test
    fun twoFingerRotate_rotatesSelectedLassoAndNormalizesWrapAroundWithoutRewind() {
        val view = createViewWithSelection()
        var committed: CommittedTransform? = null
        var undoTriggered = false
        var rewindAngleTriggered = false
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }
        view.onUndoRequested = { undoTriggered = true; true }
        view.onRewindAngleChanged = { rewindAngleTriggered = true }

        val cx = 500f
        val cy = 500f
        val radius = 150f
        // Start at 170 degrees, rotate +20 degrees to -170 degrees (crossing PI/-PI)
        val startAngle = Math.toRadians(170.0)
        val endAngle = Math.toRadians(-170.0)
        val p0StartX = cx - (radius * cos(startAngle)).toFloat()
        val p0StartY = cy - (radius * sin(startAngle)).toFloat()
        val p1StartX = cx + (radius * cos(startAngle)).toFloat()
        val p1StartY = cy + (radius * sin(startAngle)).toFloat()

        val p0EndX = cx - (radius * cos(endAngle)).toFloat()
        val p0EndY = cy - (radius * sin(endAngle)).toFloat()
        val p1EndX = cx + (radius * cos(endAngle)).toFloat()
        val p1EndY = cy + (radius * sin(endAngle)).toFloat()

        val t0 = 4000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, p0StartX, p0StartY)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, p0StartX, p0StartY),
                Triple(1, p1StartX, p1StartY)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_MOVE,
                Triple(0, p0EndX, p0EndY),
                Triple(1, p1EndX, p1EndY)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 100,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, p0EndX, p0EndY),
                Triple(1, p1EndX, p1EndY)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 120, MotionEvent.ACTION_UP, Triple(0, p0EndX, p0EndY)))

        val expectedRad = Math.toRadians(20.0).toFloat()
        val result = committed
        assertNotNull("Expected rotation commit", result)
        assertEquals(1.0f, result!!.scaleFactor, 0.01f)
        assertEquals(expectedRad, result.rotationRad, 0.02f)
        assertFalse("Rewind should not trigger during lasso rotation", rewindAngleTriggered)
        assertFalse("Undo should not trigger during lasso rotation", undoTriggered)
    }

    @Test
    fun twoFingerCombinedGesture_commitsDragScaleAndRotationTogether() {
        val view = createViewWithSelection(width = 1000, height = 1000)
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        // Start outside lasso bounds to also verify pivot computation when !isDraggingLasso
        val t0 = 5000L
        // Focus = (500, 200), span = 200, angle = 0
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 200f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 200f),
                Triple(1, 600f, 200f)
            )
        )
        // Move focus to (600, 350) -> dx = +0.10, dy = +0.15
        // Rotate by +90 deg (PI/2) and scale 1.5x (span = 300, half-span = 150)
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_MOVE,
                Triple(0, 600f, 200f),
                Triple(1, 600f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 100,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 600f, 200f),
                Triple(1, 600f, 500f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 120, MotionEvent.ACTION_UP, Triple(0, 600f, 200f)))

        val result = committed
        assertNotNull("Expected combined transform commit", result)
        assertEquals(0.10f, result!!.dxNorm, 0.01f)
        assertEquals(0.15f, result.dyNorm, 0.01f)
        assertEquals(1.5f, result.scaleFactor, 0.01f)
        assertEquals((PI / 2.0).toFloat(), result.rotationRad, 0.02f)
        assertEquals(0.5f, result.pivotX, 0.01f)
        assertEquals(0.5f, result.pivotY, 0.01f)
    }

    @Test
    fun pointerUpDuringTwoFingerLassoTransform_reanchorsSingleFingerDragWithoutJump() {
        val view = createViewWithSelection(width = 1000, height = 1000)
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        val t0 = 6000L
        // Initial pointers: (400, 500) & (600, 500) -> focus (500, 500), span 200
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 500f),
                Triple(1, 600f, 500f)
            )
        )
        // Move to (400, 600) & (700, 600) -> focus (550, 600) [dx=+0.05, dy=+0.10], span 300 [scale=1.5]
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 400f, 600f),
                Triple(1, 700f, 600f)
            )
        )
        // Lift pointer 0 (index 0), leaving pointer 1 at (700, 600)
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 600f),
                Triple(1, 700f, 600f)
            )
        )
        // Remaining pointer stays at (700, 600) -> must not jump
        view.onTouchEvent(multiTouchEvent(t0, t0 + 100, MotionEvent.ACTION_MOVE, Triple(1, 700f, 600f)))
        // Then drags by (+50px, +20px) to (750, 620) -> additional (+0.05, +0.02)
        view.onTouchEvent(multiTouchEvent(t0, t0 + 140, MotionEvent.ACTION_MOVE, Triple(1, 750f, 620f)))
        view.onTouchEvent(multiTouchEvent(t0, t0 + 160, MotionEvent.ACTION_UP, Triple(1, 750f, 620f)))

        val result = committed
        assertNotNull("Expected transform commit after re-anchored drag", result)
        assertEquals(0.10f, result!!.dxNorm, 0.01f)
        assertEquals(0.12f, result.dyNorm, 0.01f)
        assertEquals(1.5f, result.scaleFactor, 0.01f)
        assertEquals(0f, result.rotationRad, 0.01f)
    }

    @Test
    fun actionCancelDuringTwoFingerLassoTransform_resetsWithoutCommit() {
        val view = createViewWithSelection(width = 1000, height = 1000)
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        val t0 = 7000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 500f),
                Triple(1, 600f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 300f, 400f),
                Triple(1, 700f, 600f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_CANCEL,
                Triple(0, 300f, 400f),
                Triple(1, 700f, 600f)
            )
        )

        assertNull("ACTION_CANCEL must not commit lasso transform", committed)

        // Follow-up single-finger drag should start fresh with scale=1 and rotation=0
        val t1 = 8000L
        view.onTouchEvent(multiTouchEvent(t1, t1, MotionEvent.ACTION_DOWN, Triple(0, 500f, 500f)))
        view.onTouchEvent(multiTouchEvent(t1, t1 + 40, MotionEvent.ACTION_MOVE, Triple(0, 600f, 500f)))
        view.onTouchEvent(multiTouchEvent(t1, t1 + 80, MotionEvent.ACTION_UP, Triple(0, 600f, 500f)))

        val followUp = committed
        assertNotNull("Expected follow-up single-finger drag to commit", followUp)
        assertEquals(0.10f, followUp!!.dxNorm, 0.01f)
        assertEquals(1.0f, followUp.scaleFactor, 0.001f)
        assertEquals(0f, followUp.rotationRad, 0.001f)
    }

    @Test
    fun twoFingerQuickTapWithActiveLassoSelection_triggersUndoWithoutCommittingTransform() {
        val view = createViewWithSelection()
        var committed: CommittedTransform? = null
        var undoCount = 0
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }
        view.onUndoRequested = { undoCount++; true }

        val t0 = 9000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 450f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 450f, 500f),
                Triple(1, 550f, 500f)
            )
        )
        // Tiny micro-jitter below movement thresholds
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 50,
                MotionEvent.ACTION_MOVE,
                Triple(0, 451f, 500f),
                Triple(1, 551f, 501f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 451f, 500f),
                Triple(1, 551f, 501f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 110, MotionEvent.ACTION_UP, Triple(0, 451f, 500f)))

        assertEquals("Two-finger quick tap should trigger undo", 1, undoCount)
        assertNull("Two-finger quick tap should not commit a lasso transform", committed)
    }

    @Test
    fun tinyTwoFingerSpan_guardsAgainstDivisionSpike() {
        val view = createViewWithSelection()
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        val t0 = 10000L
        // Initial span is 4px (<= 10f), then jumps to 400px -> scale update must be skipped on that step
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 498f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 498f, 500f),
                Triple(1, 502f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 350f, 500f),
                Triple(1, 750f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 350f, 500f),
                Triple(1, 750f, 500f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 100, MotionEvent.ACTION_UP, Triple(0, 350f, 500f)))

        // Focus shifted by +50px (dx = +0.05), so commit fires, but scale must remain 1.0f
        val result = committed
        assertNotNull(result)
        assertEquals(1.0f, result!!.scaleFactor, 0.001f)
        assertTrue(result.dxNorm > 0.04f)
    }

    @Test
    fun clearingSelectionMidTransform_resetsLassoTransformStateWithoutCommit() {
        val view = createViewWithSelection()
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        val t0 = 11000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 500f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 500f),
                Triple(1, 600f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 300f, 500f),
                Triple(1, 700f, 500f)
            )
        )
        // Clear selection mid-transform
        view.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.CUT_LASSO,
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
        view.onTouchEvent(multiTouchEvent(t0, t0 + 100, MotionEvent.ACTION_UP, Triple(0, 300f, 500f)))

        assertNull("Clearing selectedLassoIds mid-transform must not commit", committed)
    }

    @Test
    fun twoFingerRotateOnPortrait1080x2400_passesExactCanvasAspectRatio() {
        val view = createViewWithSelection(width = 1080, height = 2400)
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        val t0 = 12000L
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 440f, 1200f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 440f, 1200f),
                Triple(1, 640f, 1200f)
            )
        )
        // Rotate 90 deg around (540, 1200)
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_MOVE,
                Triple(0, 540f, 1100f),
                Triple(1, 540f, 1300f)
            )
        )
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 100,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 540f, 1100f),
                Triple(1, 540f, 1300f)
            )
        )
        view.onTouchEvent(multiTouchEvent(t0, t0 + 120, MotionEvent.ACTION_UP, Triple(0, 540f, 1100f)))

        val result = committed
        assertNotNull("Expected transform commit on portrait canvas", result)
        assertEquals(1080f / 2400f, result!!.aspectRatio, 0.0001f)
        assertEquals((PI / 2.0).toFloat(), result.rotationRad, 0.02f)
    }

    @Test
    fun twoFingerTranslateInsideActiveLoupe_scalesDeltaByViewScaleTimesLoupeMagnification() {
        for (magnification in listOf(2.0f, 3.0f, 4.0f)) {
            val view = createViewWithSelection(width = 1000, height = 1000)
            view.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(
                    active = true,
                    centerXNorm = 0.5f,
                    centerYNorm = 0.5f,
                    magnification = magnification
                )
            )
            var committed: CommittedTransform? = null
            view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
                committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
            }

            val t0 = 13000L + (magnification * 1000f).toLong()
            // Both fingers start inside the loupe around (500, 500)
            view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 470f, 500f)))
            view.onTouchEvent(
                multiTouchEvent(
                    t0,
                    t0 + 20,
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    Triple(0, 470f, 500f),
                    Triple(1, 530f, 500f)
                )
            )
            // Shift focus by (+60px, +40px) with constant span/angle
            view.onTouchEvent(
                multiTouchEvent(
                    t0,
                    t0 + 60,
                    MotionEvent.ACTION_MOVE,
                    Triple(0, 530f, 540f),
                    Triple(1, 590f, 540f)
                )
            )
            view.onTouchEvent(
                multiTouchEvent(
                    t0,
                    t0 + 80,
                    MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    Triple(0, 530f, 540f),
                    Triple(1, 590f, 540f)
                )
            )
            view.onTouchEvent(multiTouchEvent(t0, t0 + 100, MotionEvent.ACTION_UP, Triple(0, 530f, 540f)))

            val result = committed
            assertNotNull("Expected loupe two-finger lasso commit for mag=$magnification", result)
            val expectedDx = (60f / magnification) / 1000f
            val expectedDy = (40f / magnification) / 1000f
            assertEquals("dxNorm must divide by loupe magnification=$magnification", expectedDx, result!!.dxNorm, 0.002f)
            assertEquals("dyNorm must divide by loupe magnification=$magnification", expectedDy, result.dyNorm, 0.002f)
        }

        // Starting outside the loupe must keep 1:1 main-canvas scaling (not divided by loupe magnification)
        val viewOutside = createViewWithSelection(width = 1000, height = 1000)
        viewOutside.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.8f,
                centerYNorm = 0.8f,
                magnification = 4.0f
            )
        )
        var outsideCommitted: CommittedTransform? = null
        viewOutside.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            outsideCommitted = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }
        val tOut = 19000L
        viewOutside.onTouchEvent(multiTouchEvent(tOut, tOut, MotionEvent.ACTION_DOWN, Triple(0, 100f, 100f)))
        viewOutside.onTouchEvent(
            multiTouchEvent(
                tOut,
                tOut + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 100f, 100f),
                Triple(1, 200f, 100f)
            )
        )
        viewOutside.onTouchEvent(
            multiTouchEvent(
                tOut,
                tOut + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 160f, 140f),
                Triple(1, 260f, 140f)
            )
        )
        viewOutside.onTouchEvent(
            multiTouchEvent(
                tOut,
                tOut + 80,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 160f, 140f),
                Triple(1, 260f, 140f)
            )
        )
        viewOutside.onTouchEvent(multiTouchEvent(tOut, tOut + 100, MotionEvent.ACTION_UP, Triple(0, 160f, 140f)))
        assertNotNull("Expected outside-loupe two-finger lasso commit", outsideCommitted)
        assertEquals(0.060f, outsideCommitted!!.dxNorm, 0.002f)
        assertEquals(0.040f, outsideCommitted!!.dyNorm, 0.002f)
    }

    @Test
    fun pointerUpDuringTwoFingerLassoTransformInsideLoupe_reanchorsSingleFingerDragWithoutJump() {
        val view = createViewWithSelection(width = 1000, height = 1000)
        val magnification = 3.0f
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = magnification
            )
        )
        var committed: CommittedTransform? = null
        view.onLassoTransformCommitted = { ids, dx, dy, scale, rot, px, py, aspect ->
            committed = CommittedTransform(ids, dx, dy, scale, rot, px, py, aspect)
        }

        val t0 = 20000L
        // Start single-finger inside loupe on selection, then add second finger inside loupe
        view.onTouchEvent(multiTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 460f, 490f)))
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 460f, 490f),
                Triple(1, 500f, 490f)
            )
        )
        // Two-finger translate by (+30px, +15px) -> (+0.010, +0.005) at 3x loupe
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 490f, 505f),
                Triple(1, 530f, 505f)
            )
        )
        // Lift pointer 0 (index 0), leaving pointer 1 at (530, 505) inside the loupe
        view.onTouchEvent(
            multiTouchEvent(
                t0,
                t0 + 80,
                MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 490f, 505f),
                Triple(1, 530f, 505f)
            )
        )
        // Stationary move on remaining pointer must not jump coordinates
        view.onTouchEvent(multiTouchEvent(t0, t0 + 100, MotionEvent.ACTION_MOVE, Triple(1, 530f, 505f)))
        // Continue single-finger drag inside loupe by (+30px, +15px) -> additional (+0.010, +0.005)
        view.onTouchEvent(multiTouchEvent(t0, t0 + 140, MotionEvent.ACTION_MOVE, Triple(1, 560f, 520f)))
        view.onTouchEvent(multiTouchEvent(t0, t0 + 160, MotionEvent.ACTION_UP, Triple(1, 560f, 520f)))

        val result = committed
        assertNotNull("Expected transform commit after loupe pointer-up re-anchor", result)
        assertEquals(0.020f, result!!.dxNorm, 0.002f)
        assertEquals(0.010f, result.dyNorm, 0.002f)
        assertEquals(1.0f, result.scaleFactor, 0.01f)
    }
}
