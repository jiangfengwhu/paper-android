package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.StrokeRenderer
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingSurfaceViewDryInkIncrementalTest {

    private fun createView(
        width: Int = 512,
        height: Int = 512,
        strokes: List<CanvasStroke> = emptyList(),
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        selectedLassoIds: Set<String> = emptySet(),
        pageBackgroundArgb: Long? = null
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        syncState(view, strokes, tool, selectedLassoIds, pageBackgroundArgb = pageBackgroundArgb)
        return view
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        selectedLassoIds: Set<String> = emptySet(),
        template: PaperTemplate = PaperTemplate.PURE_WHITE,
        grainEnabled: Boolean = false,
        pageBackgroundArgb: Long? = null
    ) {
        view.updateState(
            strokes = strokes,
            template = template,
            grainEnabled = grainEnabled,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = 0xFF1F4E79L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = false
        )
    }

    private fun drawFrame(view: DrawingSurfaceView, screenCanvas: Canvas) {
        view.draw(screenCanvas)
    }

    private fun makeStroke(
        index: Int,
        tool: BrushTool,
        pointCount: Int = 14
    ): CanvasStroke {
        val row = (index / 10) % 10
        val col = index % 10
        val baseX = 0.08f + col * 0.082f
        val baseY = 0.08f + row * 0.082f
        val pts = List(pointCount) { p ->
            val t = p.toFloat() / (pointCount - 1).coerceAtLeast(1)
            val angle = t * 4.5f + index * 0.37f
            val x = (baseX + t * 0.07f + cos(angle) * 0.015f).coerceIn(0.02f, 0.98f)
            val y = (baseY + sin(angle) * 0.022f).coerceIn(0.02f, 0.98f)
            StrokePoint(
                x = x,
                y = y,
                pressure = 0.45f + 0.35f * t,
                tilt = if (tool == BrushTool.PENCIL && index % 3 == 0) 0.55f else 0.1f,
                orientation = 0.4f,
                timestamp = 1000L + index * 200L + p * 12L
            )
        }
        val palette = longArrayOf(
            0xFF1F1C19L,
            0xFFD84315L,
            0xFF1F4E79L,
            0xFF2E7D32L,
            0xFF8E24AAL,
            0xFFF9A825L
        )
        return CanvasStroke(
            id = "stroke_$index",
            tool = tool.name,
            colorArgb = palette[index % palette.size],
            baseSize = tool.defaultSize,
            opacity = 1f,
            isSoftEraser = index % 2 == 0,
            isSmartShape = false,
            points = pts
        )
    }

    private fun makeMixedStrokes(count: Int): List<CanvasStroke> {
        val tools = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR,
            BrushTool.FILL,
            BrushTool.ERASER,
            BrushTool.SMUDGE
        )
        return List(count) { i -> makeStroke(i, tools[i % tools.size]) }
    }

    private fun renderReferenceFullReplay(
        strokes: List<CanvasStroke>,
        width: Int,
        height: Int,
        hiddenIds: Set<String> = emptySet(),
        grainEnabled: Boolean = false,
        paperBaseColorArgb: Int = Color.WHITE
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val wF = width.toFloat()
        val hF = height.toFloat()
        for (stroke in strokes) {
            if (stroke.id in hiddenIds) continue
            StrokeRenderer.renderStroke(
                canvas = canvas,
                stroke = stroke,
                width = wF,
                height = hF,
                sourceInkBitmap = bmp,
                paperGrainEnabled = grainEnabled,
                paperBaseColorArgb = paperBaseColorArgb
            )
        }
        return bmp
    }

    private fun assertBitmapsPixelEqual(message: String, expected: Bitmap, actual: Bitmap) {
        assertEquals("$message: width mismatch", expected.width, actual.width)
        assertEquals("$message: height mismatch", expected.height, actual.height)
        val expPixels = IntArray(expected.width * expected.height)
        val actPixels = IntArray(actual.width * actual.height)
        expected.getPixels(expPixels, 0, expected.width, 0, 0, expected.width, expected.height)
        actual.getPixels(actPixels, 0, actual.width, 0, 0, actual.width, actual.height)
        assertArrayEquals(message, expPixels, actPixels)
    }

    @Test
    fun unchangedStrokesReferenceRecomposition_triggersZeroStrokeRenders() {
        val strokes = makeMixedStrokes(50)
        val view = createView(width = 400, height = 400, strokes = strokes)
        val screenBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        drawFrame(view, screenCanvas)
        assertEquals(50, view.totalDryInkStrokesRenderedForTest)

        // Simulate Compose recompositions with the exact same strokes list reference
        repeat(10) { step ->
            syncState(
                view = view,
                strokes = strokes,
                tool = if (step % 2 == 0) BrushTool.FOUNTAIN_PEN else BrushTool.MARKER,
                template = if (step % 2 == 0) PaperTemplate.PURE_WHITE else PaperTemplate.CREAM_JOURNAL
            )
            drawFrame(view, screenCanvas)
        }

        assertEquals(
            "Recomposition with unchanged strokes reference must trigger 0 dry-ink stroke renders",
            50,
            view.totalDryInkStrokesRenderedForTest
        )
        screenBmp.recycle()
    }

    @Test
    fun appendOneStrokeTo200Strokes_rendersOnlyOneStroke() {
        val initial200 = makeMixedStrokes(200)
        val view = createView(width = 400, height = 400, strokes = initial200)
        val screenBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        drawFrame(view, screenCanvas)
        assertEquals(200, view.totalDryInkStrokesRenderedForTest)
        assertEquals(listOf(140, 160, 180, 200), view.getDryInkCheckpointStrokeCountsForTest())

        val appended201 = initial200 + makeStroke(200, BrushTool.FOUNTAIN_PEN)
        syncState(view, appended201)
        drawFrame(view, screenCanvas)

        assertEquals(
            "Appending 1 stroke to 200 strokes must invoke renderStroke exactly 1 time",
            201,
            view.totalDryInkStrokesRenderedForTest
        )
        screenBmp.recycle()
    }

    @Test
    fun undoOneStepFrom200Strokes_restoresCheckpoint180AndReplays19Strokes() {
        val initial200 = makeMixedStrokes(200)
        val view = createView(width = 400, height = 400, strokes = initial200)
        val screenBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        drawFrame(view, screenCanvas)
        val beforeUndo = view.totalDryInkStrokesRenderedForTest
        assertEquals(200, beforeUndo)
        assertEquals(listOf(140, 160, 180, 200), view.getDryInkCheckpointStrokeCountsForTest())

        // Undo 1 stroke: 200 -> 199
        val afterUndo199 = initial200.dropLast(1)
        syncState(view, afterUndo199)
        drawFrame(view, screenCanvas)

        val replayed = view.totalDryInkStrokesRenderedForTest - beforeUndo
        assertEquals(
            "Undoing 1 stroke from 200 must restore checkpoint 180 and replay 19 strokes",
            19,
            replayed
        )
        assertEquals(
            "Checkpoint 200 must be invalidated after undoing to 199",
            listOf(140, 160, 180),
            view.getDryInkCheckpointStrokeCountsForTest()
        )
        screenBmp.recycle()
    }

    @Test
    fun pixelExactEquivalence_acrossAppendRewindAndLassoHideRestoreForAllBrushes() {
        val width = 360
        val height = 360
        // Dark paper disables optical multiply double-buffer so all 7 brushes render directly to dryInkBitmap
        val darkPaper = 0xFF1E2430L
        val baseStrokes = makeMixedStrokes(60)
        val view = createView(
            width = width,
            height = height,
            strokes = baseStrokes,
            tool = BrushTool.CUT_LASSO,
            pageBackgroundArgb = darkPaper
        )
        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        // 1. Initial full render
        drawFrame(view, screenCanvas)
        assertTrue(view.isDryInkBitmapSyncedWithStrokesForTest)
        val refInitial = renderReferenceFullReplay(baseStrokes, width, height, paperBaseColorArgb = darkPaper.toInt())
        assertBitmapsPixelEqual("Initial 60 mixed strokes", refInitial, view.getDryInkBitmapForTest()!!)
        refInitial.recycle()

        // 2. Incremental append of every brush type (FOUNTAIN_PEN, PENCIL, MARKER, WATERCOLOR, FILL, ERASER, SMUDGE)
        val extraBrushes = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR,
            BrushTool.FILL,
            BrushTool.ERASER,
            BrushTool.SMUDGE
        )
        var currentStrokes = baseStrokes
        for ((idx, brush) in extraBrushes.withIndex()) {
            val before = view.totalDryInkStrokesRenderedForTest
            currentStrokes = currentStrokes + makeStroke(60 + idx, brush)
            syncState(view, currentStrokes, tool = BrushTool.CUT_LASSO, pageBackgroundArgb = darkPaper)
            drawFrame(view, screenCanvas)
            assertEquals("Append of $brush must render exactly 1 stroke", 1, view.totalDryInkStrokesRenderedForTest - before)
        }
        val refAfterAppend = renderReferenceFullReplay(currentStrokes, width, height, paperBaseColorArgb = darkPaper.toInt())
        assertBitmapsPixelEqual("After incremental append of all 7 brushes", refAfterAppend, view.getDryInkBitmapForTest()!!)
        refAfterAppend.recycle()

        // 3. Rewind 10 steps (67 -> 57, crossing checkpoint 60 -> restores checkpoint 40)
        val rewoundStrokes = currentStrokes.dropLast(10)
        val beforeRewind = view.totalDryInkStrokesRenderedForTest
        syncState(view, rewoundStrokes, tool = BrushTool.CUT_LASSO, pageBackgroundArgb = darkPaper)
        drawFrame(view, screenCanvas)
        assertEquals("Rewind to 57 must restore checkpoint 40 and replay 17 strokes", 17, view.totalDryInkStrokesRenderedForTest - beforeRewind)
        val refAfterRewind = renderReferenceFullReplay(rewoundStrokes, width, height, paperBaseColorArgb = darkPaper.toInt())
        assertBitmapsPixelEqual("After rewind across checkpoint boundary", refAfterRewind, view.getDryInkBitmapForTest()!!)
        refAfterRewind.recycle()

        // 4. Lasso hide during drag and restore after drag end (selecting stroke_45, after checkpoint 40)
        val selectedId = rewoundStrokes[45].id
        val selectedSet = setOf(selectedId)
        syncState(view, rewoundStrokes, tool = BrushTool.CUT_LASSO, selectedLassoIds = selectedSet, pageBackgroundArgb = darkPaper)
        drawFrame(view, screenCanvas)

        val anchorPt = rewoundStrokes[45].points.first()
        val downX = anchorPt.x * width
        val downY = anchorPt.y * height
        val beforeHide = view.totalDryInkStrokesRenderedForTest
        val down = MotionEvent.obtain(1000L, 1000L, MotionEvent.ACTION_DOWN, downX, downY, 0)
        view.onTouchEvent(down)
        down.recycle()
        drawFrame(view, screenCanvas)

        val hideReplayed = view.totalDryInkStrokesRenderedForTest - beforeHide
        assertEquals(
            "Lasso drag start at index 45 must restore checkpoint 40 and replay 16 non-hidden strokes",
            16,
            hideReplayed
        )
        val refDuringLassoDrag = renderReferenceFullReplay(rewoundStrokes, width, height, hiddenIds = selectedSet, paperBaseColorArgb = darkPaper.toInt())
        assertBitmapsPixelEqual("During lasso drag (stroke 45 hidden)", refDuringLassoDrag, view.getDryInkBitmapForTest()!!)
        refDuringLassoDrag.recycle()

        // End lasso drag without moving -> restores stroke 45 from checkpoint 40
        val beforeRestore = view.totalDryInkStrokesRenderedForTest
        val up = MotionEvent.obtain(1000L, 1050L, MotionEvent.ACTION_UP, downX, downY, 0)
        view.onTouchEvent(up)
        up.recycle()
        drawFrame(view, screenCanvas)

        val restoreReplayed = view.totalDryInkStrokesRenderedForTest - beforeRestore
        assertEquals(
            "Lasso drag end at index 45 must restore checkpoint 40 and replay 17 strokes",
            17,
            restoreReplayed
        )
        val refAfterLassoEnd = renderReferenceFullReplay(rewoundStrokes, width, height, paperBaseColorArgb = darkPaper.toInt())
        assertBitmapsPixelEqual("After lasso drag end (stroke 45 restored)", refAfterLassoEnd, view.getDryInkBitmapForTest()!!)
        refAfterLassoEnd.recycle()

        screenBmp.recycle()
    }

    @Test
    fun checkpoints_enforceMemoryCapAndRecycleSafelyOnResizeAndDetach() {
        val strokes = makeMixedStrokes(120)
        val darkPaper = 0xFF1E2430L
        val screenBmp = Bitmap.createBitmap(2048, 2048, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        // High-res 2048x2048 non-optical page -> 16 MB per snapshot -> 32 MB cap allows at most 2 checkpoints
        val view = createView(width = 2048, height = 2048, strokes = strokes, pageBackgroundArgb = darkPaper)
        drawFrame(view, screenCanvas)

        val highResCheckpoints = view.getDryInkCheckpointBitmapsForTest()
        assertEquals("At 2048x2048 (16 MB each), 32 MB cap must keep at most 2 checkpoints", 2, highResCheckpoints.size)
        assertEquals(listOf(100, 120), view.getDryInkCheckpointStrokeCountsForTest())
        assertTrue(
            "Total checkpoint bytes must stay <= 32 MB",
            view.getDryInkCheckpointTotalBytesForTest() <= DrawingSurfaceView.MAX_CHECKPOINT_BYTES
        )
        highResCheckpoints.forEach { assertFalse("Active checkpoints must not be recycled", it.isRecycled) }

        // Resize to 600x600 -> old checkpoints must be recycled cleanly and new ones captured on redraw
        view.layout(0, 0, 600, 600)
        highResCheckpoints.forEach {
            assertTrue("Old checkpoint bitmap must be recycled on onSizeChanged", it.isRecycled)
        }
        assertEquals(0, view.getDryInkCheckpointBitmapsForTest().size)
        assertEquals(0L, view.getDryInkCheckpointTotalBytesForTest())

        val smallScreenBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val smallScreenCanvas = Canvas(smallScreenBmp)
        drawFrame(view, smallScreenCanvas)

        val resizedCheckpoints = view.getDryInkCheckpointBitmapsForTest()
        assertEquals(DrawingSurfaceView.MAX_CHECKPOINT_COUNT, resizedCheckpoints.size)
        assertEquals(listOf(60, 80, 100, 120), view.getDryInkCheckpointStrokeCountsForTest())
        resizedCheckpoints.forEach { assertFalse(it.isRecycled) }

        // Detach -> all remaining checkpoint bitmaps and dryInkBitmap must be recycled with no exception
        val dryBmpBeforeDetach = view.getDryInkBitmapForTest()
        assertNotNull(dryBmpBeforeDetach)
        val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(view)

        resizedCheckpoints.forEach {
            assertTrue("Checkpoint bitmap must be recycled on onDetachedFromWindow", it.isRecycled)
        }
        assertTrue("dryInkBitmap must be recycled on detach", dryBmpBeforeDetach!!.isRecycled)
        assertEquals(0, view.getDryInkCheckpointBitmapsForTest().size)
        assertEquals(0L, view.getDryInkCheckpointTotalBytesForTest())

        screenBmp.recycle()
        smallScreenBmp.recycle()
    }

    @Test
    fun opticalDoubleBufferMode_skipsRedundantDryInkBitmapRasterization_and2048CheckpointsAllocateZeroBytes() {
        val strokes = makeMixedStrokes(60)
        val screenBmp2048 = Bitmap.createBitmap(2048, 2048, Bitmap.Config.ARGB_8888)
        val screenCanvas2048 = Canvas(screenBmp2048)

        val view = createView(width = 2048, height = 2048, strokes = strokes)
        drawFrame(view, screenCanvas2048)

        assertEquals("Optical rebuild must render each stroke exactly once", 60, view.totalDryInkStrokesRenderedForTest)
        assertEquals("All 60 strokes must render into optical double buffer", 60, view.totalDoubleBufferStrokesRenderedForTest)
        assertEquals(
            "Optical double-buffer mode must skip redundant dryInkBitmap rasterization",
            0,
            view.totalDryInkBitmapStrokesRenderedForTest
        )
        assertFalse("dryInkBitmap must be marked unsynced in optical mode", view.isDryInkBitmapSyncedWithStrokesForTest)
        assertEquals(
            "2048x2048 optical mode must skip checkpoints when double-buffer snapshot exceeds budget",
            emptyList<Int>(),
            view.getDryInkCheckpointStrokeCountsForTest()
        )
        assertEquals(
            "2048x2048 optical mode must not copy dryInkBitmap for checkpoints",
            0,
            view.getDryInkCheckpointBitmapsForTest().size
        )
        assertEquals(
            "2048x2048 optical mode checkpoint byte count must be 0",
            0L,
            view.getDryInkCheckpointTotalBytesForTest()
        )

        // Resize to 400x400 -> optical mode captures double-buffer-only checkpoints without copying dryInkBitmap
        view.layout(0, 0, 400, 400)
        val screenBmp400 = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val screenCanvas400 = Canvas(screenBmp400)
        drawFrame(view, screenCanvas400)

        assertEquals(0, view.totalDryInkBitmapStrokesRenderedForTest)
        assertEquals(listOf(20, 40, 60), view.getDryInkCheckpointStrokeCountsForTest())
        assertEquals("Optical checkpoints must have null dryInkBitmap", 0, view.getDryInkCheckpointBitmapsForTest().size)
        assertEquals(3, view.getDryInkCheckpointDoubleBufferCountForTest())
        assertTrue(view.getDryInkCheckpointDoubleBufferBytesForTest() > 0L)

        // Verify dryInkBitmap itself remained untouched (all transparent) in optical mode
        val dryBmp = view.getDryInkBitmapForTest()!!
        val dryPixels = IntArray(dryBmp.width * dryBmp.height)
        dryBmp.getPixels(dryPixels, 0, dryBmp.width, 0, 0, dryBmp.width, dryBmp.height)
        assertTrue(
            "dryInkBitmap must remain completely transparent while optical double-buffer is exclusive",
            dryPixels.all { Color.alpha(it) == 0 }
        )

        // Undo 1 stroke (60 -> 59) must restore optical double-buffer checkpoint 40 and replay 19 strokes
        val beforeUndo = view.totalDryInkStrokesRenderedForTest
        syncState(view, strokes.dropLast(1))
        drawFrame(view, screenCanvas400)
        assertEquals(19, view.totalDryInkStrokesRenderedForTest - beforeUndo)
        assertEquals(0, view.totalDryInkBitmapStrokesRenderedForTest)
        assertEquals(listOf(20, 40), view.getDryInkCheckpointStrokeCountsForTest())

        val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(view)
        assertEquals(0L, view.getDryInkCheckpointTotalBytesForTest())
        assertEquals(0L, view.getDryInkCheckpointDoubleBufferBytesForTest())

        screenBmp2048.recycle()
        screenBmp400.recycle()
    }

    @Test
    fun opticalModeToNonOpticalMode_lazySyncRebuildsDryInkBitmap_forUndoAndDarkPaper() {
        val width = 320
        val height = 320
        val penStrokes = List(22) { i -> makeStroke(i, BrushTool.FOUNTAIN_PEN) }
        val wcStroke = makeStroke(22, BrushTool.WATERCOLOR)
        val opticalStrokes = penStrokes + wcStroke

        val view = createView(width = width, height = height, strokes = opticalStrokes)
        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        // 1. Initial render in optical mode -> dryInkBitmap unsynced
        drawFrame(view, screenCanvas)
        assertFalse(view.isDryInkBitmapSyncedWithStrokesForTest)
        assertEquals(0, view.totalDryInkBitmapStrokesRenderedForTest)

        // 2. Undo the last watercolor stroke -> transitions to non-optical mode -> forces dryInkBitmap rebuild
        syncState(view, penStrokes)
        drawFrame(view, screenCanvas)
        assertTrue(
            "Removing last watercolor stroke must lazily sync dryInkBitmap",
            view.isDryInkBitmapSyncedWithStrokesForTest
        )
        assertEquals(penStrokes.size, view.totalDryInkBitmapStrokesRenderedForTest)

        val refPenOnly = renderReferenceFullReplay(penStrokes, width, height, paperBaseColorArgb = Color.WHITE)
        assertBitmapsPixelEqual(
            "After undoing last watercolor stroke, dryInkBitmap must match full replay pixel-for-pixel",
            refPenOnly,
            view.getDryInkBitmapForTest()!!
        )
        refPenOnly.recycle()

        // 3. Re-add watercolor (back to optical mode), then switch to dark paper -> forces dryInkBitmap rebuild
        syncState(view, opticalStrokes)
        drawFrame(view, screenCanvas)
        assertFalse(view.isDryInkBitmapSyncedWithStrokesForTest)

        val darkPaper = 0xFF1E2430L
        syncState(view, opticalStrokes, pageBackgroundArgb = darkPaper)
        drawFrame(view, screenCanvas)
        assertTrue(
            "Switching to dark paper must lazily sync dryInkBitmap",
            view.isDryInkBitmapSyncedWithStrokesForTest
        )

        val refDark = renderReferenceFullReplay(opticalStrokes, width, height, paperBaseColorArgb = darkPaper.toInt())
        assertBitmapsPixelEqual(
            "After switching optical page to dark paper, dryInkBitmap must match full replay pixel-for-pixel",
            refDark,
            view.getDryInkBitmapForTest()!!
        )
        refDark.recycle()

        // Eyedropper sampling must also match a freshly rendered dark-paper view
        val freshDarkView = createView(width = width, height = height, strokes = opticalStrokes, pageBackgroundArgb = darkPaper)
        val freshScreen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawFrame(freshDarkView, Canvas(freshScreen))
        val samplePt = wcStroke.points[wcStroke.points.size / 2]
        assertEquals(
            freshDarkView.sampleCompositedColorAt(samplePt.x * width, samplePt.y * height),
            view.sampleCompositedColorAt(samplePt.x * width, samplePt.y * height)
        )

        val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(view)
        detachMethod.invoke(freshDarkView)
        screenBmp.recycle()
        freshScreen.recycle()
    }

    @Test
    fun benchmark200MixedStrokes_50AppendsAnd20RewindSteps_beatsBaselineFullReplay() {
        val width = 512
        val height = 512
        val base200 = makeMixedStrokes(200)
        val extra50 = List(50) { i ->
            val tools = listOf(
                BrushTool.FOUNTAIN_PEN,
                BrushTool.MARKER,
                BrushTool.WATERCOLOR,
                BrushTool.ERASER,
                BrushTool.SMUDGE
            )
            makeStroke(200 + i, tools[i % tools.size])
        }

        // Pre-build immutable stroke list snapshots for 50 appends (200 -> 250) and 20 rewinds (250 -> 230)
        val appendStates = ArrayList<List<CanvasStroke>>(50)
        var acc = base200
        for (s in extra50) {
            acc = acc + s
            appendStates.add(acc)
        }
        val rewindStates = ArrayList<List<CanvasStroke>>(20)
        for (step in 1..20) {
            rewindStates.add(acc.dropLast(step))
        }

        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        // Warm-up JIT / Skia caches
        val warmupView = createView(width = width, height = height, strokes = base200)
        drawFrame(warmupView, screenCanvas)
        val warmupDetach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        warmupDetach.isAccessible = true
        warmupDetach.invoke(warmupView)

        // --- Baseline: full-history clear + replay on every append and rewind ---
        val baselineBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val baselineCanvas = Canvas(baselineBmp)
        val wF = width.toFloat()
        val hF = height.toFloat()
        val baselineAppendTimesNs = LongArray(50)
        var baselineAppendRenders = 0
        for (i in appendStates.indices) {
            val state = appendStates[i]
            val t0 = System.nanoTime()
            baselineCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            for (s in state) {
                StrokeRenderer.renderStroke(baselineCanvas, s, wF, hF, baselineBmp)
                baselineAppendRenders++
            }
            baselineAppendTimesNs[i] = System.nanoTime() - t0
        }
        val baselineRewindTimesNs = LongArray(20)
        var baselineRewindRenders = 0
        for (i in rewindStates.indices) {
            val state = rewindStates[i]
            val t0 = System.nanoTime()
            baselineCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            for (s in state) {
                StrokeRenderer.renderStroke(baselineCanvas, s, wF, hF, baselineBmp)
                baselineRewindRenders++
            }
            baselineRewindTimesNs[i] = System.nanoTime() - t0
        }
        baselineBmp.recycle()

        // --- Optimized: DrawingSurfaceView with incremental append & checkpoint snapshots ---
        val view = createView(width = width, height = height, strokes = base200)
        drawFrame(view, screenCanvas)

        val optAppendTimesNs = LongArray(50)
        val appendRenderStart = view.totalDryInkStrokesRenderedForTest
        for (i in appendStates.indices) {
            val t0 = System.nanoTime()
            syncState(view, appendStates[i])
            drawFrame(view, screenCanvas)
            optAppendTimesNs[i] = System.nanoTime() - t0
        }
        val optAppendRenders = view.totalDryInkStrokesRenderedForTest - appendRenderStart

        val optRewindTimesNs = LongArray(20)
        val rewindRenderStart = view.totalDryInkStrokesRenderedForTest
        for (i in rewindStates.indices) {
            val t0 = System.nanoTime()
            syncState(view, rewindStates[i])
            drawFrame(view, screenCanvas)
            optRewindTimesNs[i] = System.nanoTime() - t0
        }
        val optRewindRenders = view.totalDryInkStrokesRenderedForTest - rewindRenderStart

        fun medianMs(samplesNs: LongArray): Double {
            val sorted = samplesNs.sorted()
            val mid = sorted.size / 2
            val medianNs = if (sorted.size % 2 == 0) {
                (sorted[mid - 1] + sorted[mid]) / 2.0
            } else {
                sorted[mid].toDouble()
            }
            return medianNs / 1_000_000.0
        }

        val baseAppendMedianMs = medianMs(baselineAppendTimesNs)
        val optAppendMedianMs = medianMs(optAppendTimesNs)
        val appendReductionPct = (1.0 - optAppendMedianMs / baseAppendMedianMs) * 100.0

        val baseRewindMedianMs = medianMs(baselineRewindTimesNs)
        val optRewindMedianMs = medianMs(optRewindTimesNs)
        val rewindReductionPct = (1.0 - optRewindMedianMs / baseRewindMedianMs) * 100.0

        println(
            """
            |[DryInkBenchmark 200 mixed strokes @ ${width}x${height}]
            |  50 Appends (200 -> 250):
            |    Baseline  : median=${"%.3f".format(baseAppendMedianMs)} ms, totalStrokesRendered=$baselineAppendRenders
            |    Optimized : median=${"%.3f".format(optAppendMedianMs)} ms, totalStrokesRendered=$optAppendRenders
            |    Improvement: ${"%.1f".format(appendReductionPct)}% faster
            |  20 Rewinds (250 -> 230):
            |    Baseline  : median=${"%.3f".format(baseRewindMedianMs)} ms, totalStrokesRendered=$baselineRewindRenders
            |    Optimized : median=${"%.3f".format(optRewindMedianMs)} ms, totalStrokesRendered=$optRewindRenders
            |    Improvement: ${"%.1f".format(rewindReductionPct)}% faster
            """.trimMargin()
        )

        assertEquals("50 appends must render exactly 50 strokes total", 50, optAppendRenders)
        assertTrue(
            "20 rewind steps (250 -> 230) must render <= 200 strokes total (was $optRewindRenders)",
            optRewindRenders <= 200
        )
        assertTrue(
            "Append median latency must be reduced by at least 80% (actual=${"%.1f".format(appendReductionPct)}%)",
            appendReductionPct >= 80.0
        )

        warmupDetach.invoke(view)
        screenBmp.recycle()
    }
}
