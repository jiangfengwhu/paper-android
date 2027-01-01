package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.SpotlightMode
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.ExportEngine
import com.example.engine.StrokeRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class SpotlightMaskCacheTest {

    private fun createMeasuredView(
        width: Int = 320,
        height: Int = 320,
        strokes: List<CanvasStroke> = emptyList(),
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        eraserSoftness: EraserSoftness = EraserSoftness.SOFT,
        selectedLassoIds: Set<String> = emptySet(),
        eyedropperActive: Boolean = false,
        loupeActive: Boolean = false
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        syncState(
            view = view,
            strokes = strokes,
            tool = tool,
            eraserSoftness = eraserSoftness,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = eyedropperActive,
            loupeActive = loupeActive
        )
        return view
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        eraserSoftness: EraserSoftness = EraserSoftness.SOFT,
        selectedLassoIds: Set<String> = emptySet(),
        eyedropperActive: Boolean = false,
        loupeActive: Boolean = false
    ) {
        view.updateState(
            strokes = strokes,
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = eraserSoftness,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = eyedropperActive,
            loupeActive = loupeActive
        )
    }

    private fun makeClosedLoopStroke(
        id: String,
        cx: Float,
        cy: Float,
        radius: Float,
        baseSize: Float = 70f,
        steps: Int = 28
    ): CanvasStroke {
        val pts = (0..steps).map { i ->
            val angle = (2.0 * PI * i / steps).toFloat()
            StrokePoint(
                x = cx + cos(angle) * radius,
                y = cy + sin(angle) * radius,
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

    private fun makeHorizontalStroke(
        id: String,
        tool: BrushTool,
        y: Float,
        x0: Float = 0.15f,
        x1: Float = 0.85f,
        baseSize: Float = tool.defaultSize,
        isSoftEraser: Boolean = true,
        spotlightEraseMask: Boolean = false
    ): CanvasStroke {
        val pts = listOf(
            StrokePoint(x0, y, 0.7f, 0f, 0f, 100L),
            StrokePoint((x0 + x1) * 0.5f, y, 0.7f, 0f, 0f, 150L),
            StrokePoint(x1, y, 0.7f, 0f, 0f, 200L)
        )
        return CanvasStroke(
            id = id,
            tool = tool.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = baseSize,
            opacity = 1f,
            points = pts,
            isSoftEraser = isSoftEraser,
            spotlightEraseMask = spotlightEraseMask
        )
    }

    @Test
    fun steadyStateMultiFrameDraw_withLoupeAndEyedropper_rebuildsMaskOnceAndAvoidsSaveLayer() {
        val w = 320
        val h = 320
        val spotlightOpen = makeHorizontalStroke("s_open", BrushTool.SPOTLIGHT, y = 0.30f, baseSize = 110f)
        val spotlightLoop = makeClosedLoopStroke("s_loop", cx = 0.70f, cy = 0.70f, radius = 0.12f)
        val eraserHard = makeHorizontalStroke("e_hard", BrushTool.ERASER, y = 0.30f, x0 = 0.45f, x1 = 0.55f, baseSize = 55f, isSoftEraser = false)
        val strokes = listOf(spotlightOpen, spotlightLoop, eraserHard)

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = strokes,
            tool = BrushTool.FOUNTAIN_PEN,
            eyedropperActive = true,
            loupeActive = true
        )

        // Activate eyedropper touch so eyedropper preview loupe renders onDraw too
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 0.50f * w, 0.50f * h, 0)
        view.onTouchEvent(down)
        down.recycle()

        StrokeRenderer.resetSpotlightOverlayCallCountForTest()
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        repeat(6) {
            view.draw(frameCanvas)
        }

        assertEquals(
            "Spotlight mask should be rebuilt exactly once across 6 frames with main canvas + loupe + eyedropper active",
            1,
            view.totalSpotlightMaskRebuildsForTest
        )
        assertEquals(
            "Steady-state rendering must never invoke StrokeRenderer.renderSpotlightOverlay()",
            0,
            StrokeRenderer.totalRenderSpotlightOverlayCallsForTest
        )

        // Verify steady-state main-canvas draw executes zero saveLayer calls
        syncState(
            view = view,
            strokes = strokes,
            tool = BrushTool.FOUNTAIN_PEN,
            eyedropperActive = false,
            loupeActive = false
        )
        var saveLayerCount = 0
        val trackingCanvas = object : Canvas(frameBmp) {
            override fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: Paint?): Int {
                saveLayerCount++
                return super.saveLayer(left, top, right, bottom, paint)
            }

            override fun saveLayer(bounds: RectF?, paint: Paint?): Int {
                saveLayerCount++
                return super.saveLayer(bounds, paint)
            }
        }
        view.draw(trackingCanvas)
        assertEquals("Steady-state cached spotlight draw must perform zero saveLayer allocations", 0, saveLayerCount)
        assertEquals("Switching loupe/eyedropper off must not rebuild spotlight mask", 1, view.totalSpotlightMaskRebuildsForTest)

        frameBmp.recycle()
    }

    @Test
    fun eyedropperSample_matchesReferenceWithinOneQuantizationLevel_andSkipsRenderSpotlightOverlay() {
        val w = 320
        val h = 320
        val openSpot = makeHorizontalStroke("spot_open", BrushTool.SPOTLIGHT, y = 0.28f, x0 = 0.15f, x1 = 0.85f, baseSize = 120f)
        val loopSpot = makeClosedLoopStroke("spot_loop", cx = 0.72f, cy = 0.72f, radius = 0.13f, baseSize = 60f)
        val hardEraser = makeHorizontalStroke("eraser_hard", BrushTool.SPOTLIGHT, y = 0.28f, x0 = 0.45f, x1 = 0.55f, baseSize = 60f, isSoftEraser = false, spotlightEraseMask = true)
        val softEraser = makeHorizontalStroke("eraser_soft", BrushTool.SPOTLIGHT, y = 0.72f, x0 = 0.68f, x1 = 0.76f, baseSize = 48f, isSoftEraser = true, spotlightEraseMask = true)
        val strokes = listOf(openSpot, loopSpot, hardEraser, softEraser)

        // Build ground-truth reference via StrokeRenderer.renderSpotlightOverlay()
        val refBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val refCanvas = Canvas(refBmp)
        refCanvas.drawColor(Color.WHITE)
        StrokeRenderer.renderSpotlightOverlay(
            canvas = refCanvas,
            spotlightStrokes = strokes,
            width = w.toFloat(),
            height = h.toFloat()
        )

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = strokes,
            tool = BrushTool.FOUNTAIN_PEN
        )

        StrokeRenderer.resetSpotlightOverlayCallCountForTest()
        val sampleCoords = listOf(
            "dimmed_corner" to (0.10f * w to 0.88f * h),
            "punched_open" to (0.25f * w to 0.28f * h),
            "closed_loop_interior" to (0.72f * w to 0.64f * h),
            "hard_eraser_restored" to (0.50f * w to 0.28f * h),
            "soft_eraser_restored" to (0.72f * w to 0.72f * h)
        )

        for ((label, xy) in sampleCoords) {
            val (sx, sy) = xy
            val actual = view.sampleCompositedColorAt(sx, sy)
            val expected = refBmp.getPixel(sx.toInt().coerceIn(0, w - 1), sy.toInt().coerceIn(0, h - 1))
            val dr = abs(Color.red(actual) - Color.red(expected))
            val dg = abs(Color.green(actual) - Color.green(expected))
            val db = abs(Color.blue(actual) - Color.blue(expected))
            assertTrue(
                "Sample '$label' differed by more than 1 quantization level: actual=RGB(${Color.red(actual)},${Color.green(actual)},${Color.blue(actual)}), expected=RGB(${Color.red(expected)},${Color.green(expected)},${Color.blue(expected)})",
                dr <= 1 && dg <= 1 && db <= 1
            )
        }

        assertEquals(
            "Eyedropper sampling must never call StrokeRenderer.renderSpotlightOverlay()",
            0,
            StrokeRenderer.totalRenderSpotlightOverlayCallsForTest
        )
        assertEquals(
            "Multiple eyedropper samples should reuse a single spotlight mask build",
            1,
            view.totalSpotlightMaskRebuildsForTest
        )

        refBmp.recycle()
    }

    @Test
    fun liveSpotlightClosedLoopAndLiveEraser_incrementalOverlayMatchesCommittedAndExport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 320
        val committedSpot = makeHorizontalStroke("spot_base", BrushTool.SPOTLIGHT, y = 0.25f, x0 = 0.15f, x1 = 0.85f, baseSize = 100f)

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = listOf(committedSpot),
            tool = BrushTool.SPOTLIGHT
        )

        // Prime committed cache
        val primeBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(primeBmp))
        assertEquals(1, view.totalSpotlightMaskRebuildsForTest)

        // Draw a live closed spotlight loop around (0.60, 0.65)
        var committedLoop: CanvasStroke? = null
        view.onStrokeCompleted = { committedLoop = it }

        val cx = 0.60f * w
        val cy = 0.65f * h
        val r = 0.14f * w
        val steps = 20
        val t0 = SystemClock.uptimeMillis()
        val liveBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (i in 0..steps) {
            val angle = (2.0 * PI * i / steps).toFloat()
            val x = cx + cos(angle) * r
            val y = cy + sin(angle) * r
            val action = if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE
            val ev = MotionEvent.obtain(t0, t0 + i * 16L, action, x, y, 0)
            view.onTouchEvent(ev)
            ev.recycle()
            if (i == steps) {
                view.draw(Canvas(liveBmp))
            }
        }

        // Committed mask must NOT have been rebuilt during live spotlight drawing
        assertEquals(
            "Live spotlight drawing must incrementally overlay on cached committed mask without rebuilding it",
            1,
            view.totalSpotlightMaskRebuildsForTest
        )

        val upEv = MotionEvent.obtain(t0, t0 + (steps + 1) * 16L, MotionEvent.ACTION_UP, cx + r, cy, 0)
        view.onTouchEvent(upEv)
        upEv.recycle()
        assertNotNull("Expected live closed spotlight loop to commit", committedLoop)

        val afterLoopStrokes = listOf(committedSpot, committedLoop!!)
        SpotlightModeSelection.select(SpotlightMode.RESTORE_DIM)
        syncState(view = view, strokes = afterLoopStrokes, tool = BrushTool.SPOTLIGHT, eraserSoftness = EraserSoftness.SOFT)
        val committedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(committedBmp))
        assertEquals("Committed spotlight stroke should trigger exactly one mask rebuild", 2, view.totalSpotlightMaskRebuildsForTest)

        val exportedBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = afterLoopStrokes, pageBackgroundArgb = 0xFFFFFFFFL),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )

        val liveEraserBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            // Check closed-loop interior is illuminated (>= 245) in live, committed, and exported bitmaps
            val loopCenterX = cx.toInt()
            val loopCenterY = cy.toInt()
            assertTrue("Live closed-loop interior must be auto-filled bright", Color.red(liveBmp.getPixel(loopCenterX, loopCenterY)) >= 245)
            assertTrue("Committed closed-loop interior must be auto-filled bright", Color.red(committedBmp.getPixel(loopCenterX, loopCenterY)) >= 245)
            assertTrue("Exported closed-loop interior must be auto-filled bright", Color.red(exportedBmp.getPixel(loopCenterX, loopCenterY)) >= 245)

            // Check committed vs export match at dimmed corner, base spotlight, and closed loop
            for ((px, py) in listOf(20 to 290, (0.50f * w).toInt() to (0.25f * h).toInt(), loopCenterX to loopCenterY)) {
                val cPx = committedBmp.getPixel(px, py)
                val ePx = exportedBmp.getPixel(px, py)
                assertTrue(
                    "Committed vs ExportEngine mismatch at ($px,$py): committed=${Color.red(cPx)}, export=${Color.red(ePx)}",
                    abs(Color.red(cPx) - Color.red(ePx)) <= 2
                )
            }

            // Now draw live Spotlight restore-dim over the base spotlight and verify zero committed mask rebuilds during move
            val t1 = SystemClock.uptimeMillis()
            val eDown = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 0.50f * w, 0.15f * h, 0)
            val eMove = MotionEvent.obtain(t1, t1 + 16, MotionEvent.ACTION_MOVE, 0.50f * w, 0.35f * h, 0)
            view.onTouchEvent(eDown)
            view.onTouchEvent(eMove)
            view.draw(Canvas(liveEraserBmp))
            assertEquals("Live spotlight restore-dim must not rebuild committed spotlight mask", 2, view.totalSpotlightMaskRebuildsForTest)
            val restoredCenter = liveEraserBmp.getPixel((0.50f * w).toInt(), (0.25f * h).toInt())
            assertTrue("Live spotlight restore-dim must restore dimmed mask (~115), got R=${Color.red(restoredCenter)}", Color.red(restoredCenter) in 95..140)

            val eUp = MotionEvent.obtain(t1, t1 + 32, MotionEvent.ACTION_UP, 0.50f * w, 0.35f * h, 0)
            view.onTouchEvent(eUp)
            listOf(eDown, eMove, eUp).forEach { it.recycle() }
        } finally {
            SpotlightModeSelection.resetForTest()
            primeBmp.recycle()
            liveBmp.recycle()
            committedBmp.recycle()
            exportedBmp.recycle()
            liveEraserBmp.recycle()
        }
    }

    @Test
    fun lassoDragSpotlight_cachesUnselectedBaseOnceAndInvalidatesAfterCommit() {
        val w = 320
        val h = 320
        val selectedSpot = makeClosedLoopStroke("spot_sel", cx = 0.25f, cy = 0.25f, radius = 0.10f, baseSize = 60f)
        val unselectedSpot = makeClosedLoopStroke("spot_keep", cx = 0.75f, cy = 0.75f, radius = 0.10f, baseSize = 60f)
        val initialStrokes = listOf(selectedSpot, unselectedSpot)

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = initialStrokes,
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = setOf(selectedSpot.id)
        )

        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        // Steady state draw -> rebuild #1
        view.draw(frameCanvas)
        assertEquals(1, view.totalSpotlightMaskRebuildsForTest)

        // Start dragging selectedSpot from (0.25, 0.25) toward (0.75, 0.25) across multiple frames
        var committedDx = 0f
        var committedDy = 0f
        view.onLassoTransformCommitted = { _, dx, dy, _, _, _, _, _ ->
            committedDx = dx
            committedDy = dy
        }

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 0.25f * w, 0.25f * h, 0)
        view.onTouchEvent(down)
        down.recycle()

        for (step in 1..4) {
            val x = (0.25f + 0.125f * step) * w
            val move = MotionEvent.obtain(t0, t0 + step * 16L, MotionEvent.ACTION_MOVE, x, 0.25f * h, 0)
            view.onTouchEvent(move)
            move.recycle()
            view.draw(frameCanvas)
        }

        // Excluded-base mask must be built exactly once for the entire drag
        assertEquals(
            "Lasso drag should build excluded-base spotlight mask only once across all drag frames",
            2,
            view.totalSpotlightMaskRebuildsForTest
        )

        // During drag: old position (0.25, 0.25) is dimmed, new position (0.75, 0.25) is bright, unselected (0.75, 0.75) stays bright
        assertTrue("Old position of dragged spotlight must be dimmed", Color.red(frameBmp.getPixel((0.25f * w).toInt(), (0.25f * h).toInt())) in 95..135)
        assertTrue("New position of dragged spotlight must be illuminated", Color.red(frameBmp.getPixel((0.75f * w).toInt(), (0.25f * h).toInt())) >= 240)
        assertTrue("Unselected spotlight must remain illuminated during drag", Color.red(frameBmp.getPixel((0.75f * w).toInt(), (0.75f * h).toInt())) >= 240)

        // Release finger to commit
        val up = MotionEvent.obtain(t0, t0 + 96L, MotionEvent.ACTION_UP, 0.75f * w, 0.25f * h, 0)
        view.onTouchEvent(up)
        up.recycle()

        val movedSpot = selectedSpot.copy(
            points = selectedSpot.points.map { pt -> pt.copy(x = pt.x + committedDx, y = pt.y + committedDy) }
        )
        syncState(
            view = view,
            strokes = listOf(movedSpot, unselectedSpot),
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = emptySet()
        )
        view.draw(frameCanvas)

        assertEquals(
            "Committing lasso transform must invalidate and rebuild spotlight mask once",
            3,
            view.totalSpotlightMaskRebuildsForTest
        )
        assertTrue("Committed moved spotlight must stay illuminated at new position", Color.red(frameBmp.getPixel((0.75f * w).toInt(), (0.25f * h).toInt())) >= 240)

        frameBmp.recycle()
    }

    @Test
    fun spotlightMaskBitmap_lazyAllocationAndRecyclingOnNoSpotlightSizeChangeAndDetach() {
        val w = 300
        val h = 300
        val penStroke = makeHorizontalStroke("pen_1", BrushTool.FOUNTAIN_PEN, y = 0.50f, baseSize = 8f)
        val view = createMeasuredView(width = w, height = h, strokes = listOf(penStroke))

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))

        // 1. Zero allocation when no spotlight strokes exist
        assertNull("spotlightMaskBitmap must not be allocated when page has no spotlight strokes", view.getSpotlightMaskBitmapForTest())
        assertEquals(0, view.totalSpotlightMaskRebuildsForTest)

        // 2. First live spotlight stroke must also not pre-allocate committed mask bitmap
        syncState(view = view, strokes = listOf(penStroke), tool = BrushTool.SPOTLIGHT)
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 0.30f * w, 0.50f * h, 0)
        val move = MotionEvent.obtain(t0, t0 + 16, MotionEvent.ACTION_MOVE, 0.70f * w, 0.50f * h, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(move)
        view.draw(Canvas(bmp))
        assertNull("Live first spotlight stroke must not pre-allocate spotlightMaskBitmap before commit", view.getSpotlightMaskBitmapForTest())
        val cancel = MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_CANCEL, 0.70f * w, 0.50f * h, 0)
        view.onTouchEvent(cancel)
        listOf(down, move, cancel).forEach { it.recycle() }

        // 3. Allocate when spotlight stroke is committed
        val spot = makeHorizontalStroke("spot_1", BrushTool.SPOTLIGHT, y = 0.50f, baseSize = 100f)
        syncState(view = view, strokes = listOf(penStroke, spot), tool = BrushTool.FOUNTAIN_PEN)
        view.draw(Canvas(bmp))
        val firstMask = view.getSpotlightMaskBitmapForTest()
        assertNotNull("spotlightMaskBitmap must be allocated on demand when spotlight strokes exist", firstMask)
        assertFalse(firstMask!!.isRecycled)
        assertEquals(view.getDryInkBitmapForTest()!!.width, firstMask.width)
        assertEquals(view.getDryInkBitmapForTest()!!.height, firstMask.height)

        // 4. Recycle immediately when spotlight strokes are removed
        syncState(view = view, strokes = listOf(penStroke), tool = BrushTool.FOUNTAIN_PEN)
        assertNull("spotlightMaskBitmap must be cleared when no spotlight strokes remain", view.getSpotlightMaskBitmapForTest())
        assertTrue("Previous spotlightMaskBitmap must be recycled when spotlight strokes are removed", firstMask.isRecycled)

        // 5. Re-allocate and verify recycling on onSizeChanged()
        syncState(view = view, strokes = listOf(penStroke, spot), tool = BrushTool.FOUNTAIN_PEN)
        view.draw(Canvas(bmp))
        val secondMask = view.getSpotlightMaskBitmapForTest()
        assertNotNull(secondMask)
        assertFalse(secondMask!!.isRecycled)

        view.measure(
            View.MeasureSpec.makeMeasureSpec(420, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(420, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 420, 420)
        assertNull("onSizeChanged must release spotlightMaskBitmap", view.getSpotlightMaskBitmapForTest())
        assertTrue("Previous spotlightMaskBitmap must be recycled on onSizeChanged", secondMask.isRecycled)

        val resizedBmp = Bitmap.createBitmap(420, 420, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(resizedBmp))
        val thirdMask = view.getSpotlightMaskBitmapForTest()
        assertNotNull(thirdMask)
        assertEquals(420, thirdMask!!.width)
        assertEquals(420, thirdMask.height)

        // 6. Verify recycling on onDetachedFromWindow()
        val detachMethod = View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(view)
        assertNull("onDetachedFromWindow must release spotlightMaskBitmap", view.getSpotlightMaskBitmapForTest())
        assertTrue("spotlightMaskBitmap must be recycled on onDetachedFromWindow", thirdMask.isRecycled)

        bmp.recycle()
        resizedBmp.recycle()
    }
}
