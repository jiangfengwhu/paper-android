package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import java.util.concurrent.TimeUnit
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingSurfaceViewWetInkTest {

    private fun createView(
        tool: BrushTool,
        width: Int = 800,
        height: Int = 800,
        strokes: List<CanvasStroke> = emptyList(),
        smartShape: Boolean = true
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        view.updateState(
            strokes = strokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = tool,
            colorArgb = 0xFF1F4E79L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = smartShape,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        return view
    }

    private fun obtainTouch(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float
    ): MotionEvent {
        return MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
    }

    private fun countNonTransparentPixels(bmp: Bitmap): Int {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        var count = 0
        for (p in pixels) {
            if (Color.alpha(p) > 0) count++
        }
        return count
    }

    @Test
    fun liveDrawing300Frames_rendersIncrementallyInLinearTimeAndCommitsOnUp() {
        val tools = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR,
            BrushTool.SMUDGE
        )
        val drySeedStroke = CanvasStroke(
            id = "dry_seed",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFD84315L,
            baseSize = 40f,
            points = listOf(
                StrokePoint(0.1f, 0.5f, 0.7f),
                StrokePoint(0.9f, 0.5f, 0.7f)
            )
        )
        val screenBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        for (tool in tools) {
            val view = createView(
                tool = tool,
                width = 800,
                height = 800,
                strokes = listOf(drySeedStroke),
                smartShape = false
            )
            var committedStroke: CanvasStroke? = null
            view.onStrokeCompleted = { committedStroke = it }

            val downTime = SystemClock.uptimeMillis()
            val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 80f, 400f)
            view.onTouchEvent(down)
            down.recycle()
            view.draw(screenCanvas)

            for (i in 1 until 300) {
                val t = i / 299f
                val x = 80f + t * 640f
                val y = 400f + sin(t * 10f) * 60f
                val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, x, y)
                view.onTouchEvent(move)
                move.recycle()
                view.draw(screenCanvas)
            }

            val session = view.getLiveStrokeSessionForTest()
            assertTrue(
                "Expected O(P) segments for $tool (<= 300), got ${session.totalSegmentsProcessed}",
                session.totalSegmentsProcessed in 295..300
            )
            val wetBmp = view.getWetInkBitmapForTest()
            assertNotNull("Expected wetInkBitmap to be allocated", wetBmp)

            val up = obtainTouch(downTime, downTime + 300 * 8L, MotionEvent.ACTION_UP, 720f, 400f)
            view.onTouchEvent(up)
            up.recycle()

            assertNotNull("Expected stroke to commit on ACTION_UP for $tool", committedStroke)
            assertEquals(300, committedStroke!!.points.size)
            assertFalse("Live session should be reset after ACTION_UP", session.isActive)
            assertEquals(
                "wetInkBitmap should be cleared after ACTION_UP for $tool",
                0,
                countNonTransparentPixels(wetBmp!!)
            )
        }
        screenBmp.recycle()
    }

    @Test
    fun smartShapeSnapAndUnsnap_clearsAndRedrawsWetInkWithoutGhosting() {
        val view = createView(tool = BrushTool.FOUNTAIN_PEN, width = 600, height = 600, smartShape = true)
        var recognizedLabel: String? = null
        view.onSmartShapeRecognized = { recognizedLabel = it }

        val downTime = SystemClock.uptimeMillis()
        // Draw a nearly straight horizontal line with a deliberate slight bulge in the middle
        // so snapping to a straight line changes the occupied wet-ink region.
        val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 60f, 300f)
        view.onTouchEvent(down)
        down.recycle()

        for (i in 1..40) {
            val t = i / 40f
            val x = 60f + t * 480f
            val y = 300f + sin(t * Math.PI).toFloat() * 14f
            val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, x, y)
            view.onTouchEvent(move)
            move.recycle()
        }

        val wetBmp = view.getWetInkBitmapForTest()!!
        assertTrue("Wet ink should have pixels before snap", countNonTransparentPixels(wetBmp) > 0)

        // Pause 450ms to trigger smartShapeRunnable (400ms delay)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(450, TimeUnit.MILLISECONDS)
        assertNotNull("Expected smart shape to be recognized", recognizedLabel)

        val snappedPixels = countNonTransparentPixels(wetBmp)
        assertTrue("Snapped smart shape should be drawn onto wetInkBitmap", snappedPixels > 0)
        // Check that pixels far above/below the snapped horizontal line are transparent (no ghosting)
        assertEquals(0, Color.alpha(wetBmp.getPixel(300, 360)))

        // Move > 10px away from last point to unsnap back to freehand stroke
        val unsnapMove = obtainTouch(downTime, downTime + 900L, MotionEvent.ACTION_MOVE, 560f, 380f)
        view.onTouchEvent(unsnapMove)
        unsnapMove.recycle()

        assertNull("Expected smart shape to unsnap on movement > 10px", recognizedLabel)
        assertTrue("Freehand wet ink should be redrawn after unsnap", countNonTransparentPixels(wetBmp) > 0)

        // Cancel clears wet ink cleanly
        val cancel = obtainTouch(downTime, downTime + 920L, MotionEvent.ACTION_CANCEL, 560f, 380f)
        view.onTouchEvent(cancel)
        cancel.recycle()
        assertEquals(0, countNonTransparentPixels(wetBmp))
    }

    @Test
    fun wetInkBitmap_respectsMaxDimAndRecyclesOnResizeAndDetach() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)

        // Layout larger than maxDim = 2048 to verify clamping
        view.layout(0, 0, 3000, 1500)
        val firstWet = view.getWetInkBitmapForTest()
        assertNotNull(firstWet)
        assertEquals(2048, firstWet!!.width)
        assertEquals(1024, firstWet.height)
        assertFalse(firstWet.isRecycled)

        // Resize view -> old wetInkBitmap must be recycled and replaced
        view.layout(0, 0, 1000, 1000)
        val secondWet = view.getWetInkBitmapForTest()
        assertNotNull(secondWet)
        assertNotSame(firstWet, secondWet)
        assertTrue("Old wetInkBitmap must be recycled on size change", firstWet.isRecycled)
        assertEquals(1000, secondWet!!.width)
        assertEquals(1000, secondWet.height)
        assertFalse(secondWet.isRecycled)

        // Detach view -> active wetInkBitmap must be recycled and cleared
        val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(view)

        assertTrue("wetInkBitmap must be recycled on detach", secondWet.isRecycled)
        assertNull("wetInkBitmap reference must be nulled on detach", view.getWetInkBitmapForTest())
    }
}
