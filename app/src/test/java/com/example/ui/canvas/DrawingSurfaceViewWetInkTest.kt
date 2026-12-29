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
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import java.io.File
import java.io.FileOutputStream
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
        smartShape: Boolean = true,
        eraserSoftness: EraserSoftness = EraserSoftness.SOFT,
        pageBackgroundArgb: Long? = null
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        view.updateState(
            strokes = strokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = 0xFF1F4E79L,
            eraserSoftness = eraserSoftness,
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

        val preSnapScreen = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(preSnapScreen))
        preSnapScreen.recycle()
        val wetBmp = view.getWetInkBitmapForTest()!!
        assertTrue("Wet ink should have pixels before snap", countNonTransparentPixels(wetBmp) > 0)

        // Pause 450ms to trigger smartShapeRunnable (400ms delay)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(450, TimeUnit.MILLISECONDS)
        assertNotNull("Expected smart shape to be recognized", recognizedLabel)

        val snappedPixels = countNonTransparentPixels(wetBmp)
        assertTrue("Snapped smart shape should be drawn onto wetInkBitmap", snappedPixels > 0)
        // Check that pixels far above/below the snapped horizontal line are transparent (no ghosting)
        assertEquals(0, Color.alpha(wetBmp.getPixel(300, 360)))

        // Dragging after snap stays in SmartShape adjust mode and redraws the adjusted line without ghosting
        val adjustMove = obtainTouch(downTime, downTime + 900L, MotionEvent.ACTION_MOVE, 560f, 380f)
        view.onTouchEvent(adjustMove)
        adjustMove.recycle()

        assertEquals("直线", recognizedLabel)
        assertTrue("SmartShape should remain active in adjust mode while dragging", view.isSmartShapeAppliedForTest())
        assertTrue("Adjusted smart shape wet ink should be redrawn", countNonTransparentPixels(wetBmp) > 0)
        // Old horizontal line region at (540, 300) should be cleared cleanly when endpoint moved to (560, 380)
        assertEquals(0, Color.alpha(wetBmp.getPixel(540, 300)))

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

    private fun obtainStylusTouch(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        buttonState: Int
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_STYLUS
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0.8f
                size = 0.1f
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
            buttonState,
            1f,
            1f,
            0,
            0,
            android.view.InputDevice.SOURCE_STYLUS,
            0
        )
    }

    private fun obtainTwoPointerDown(
        downTime: Long,
        eventTime: Long,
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
                this.x = x0
                this.y = y0
                pressure = 0.6f
                size = 0.2f
            },
            MotionEvent.PointerCoords().apply {
                this.x = x1
                this.y = y1
                pressure = 0.6f
                size = 0.2f
            }
        )
        return MotionEvent.obtain(
            downTime,
            eventTime,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN,
            0
        )
    }

    private fun countSemiTransparentPixels(bmp: Bitmap): Int {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        var count = 0
        for (p in pixels) {
            val a = Color.alpha(p)
            if (a in 10..245) count++
        }
        return count
    }

    @Test
    fun eraserLivePreview_hardAndSoftEdge_erasesDryInkOnScreenWithoutMutatingDryInkBitmap() {
        val paperBg = 0xFFFAF6EEL
        val paperBgInt = paperBg.toInt()
        val drySeedStroke = CanvasStroke(
            id = "dry_seed_ink",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD84315L,
            baseSize = 60f,
            points = listOf(
                StrokePoint(0.15f, 0.5f, 0.9f),
                StrokePoint(0.5f, 0.5f, 0.9f),
                StrokePoint(0.85f, 0.5f, 0.9f)
            )
        )
        val featheredCounts = mutableMapOf<EraserSoftness, Int>()

        for (softness in listOf(EraserSoftness.HARD, EraserSoftness.SOFT)) {
            val view = createView(
                tool = BrushTool.ERASER,
                width = 800,
                height = 800,
                strokes = listOf(drySeedStroke),
                smartShape = false,
                eraserSoftness = softness,
                pageBackgroundArgb = paperBg
            )
            var committedStroke: CanvasStroke? = null
            view.onStrokeCompleted = { committedStroke = it }

            val screenBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
            val screenCanvas = Canvas(screenBmp)

            // Initial draw populates dryInkBitmap
            view.draw(screenCanvas)
            val dryBmp = view.getDryInkBitmapForTest()!!
            val dryPixelBefore = dryBmp.getPixel(400, 400)
            val screenPixelBefore = screenBmp.getPixel(400, 400)
            assertTrue(
                "Expected dry ink at center before erasing ($softness)",
                Color.alpha(dryPixelBefore) > 200
            )
            assertTrue(
                "Expected screen pixel at center to differ from paper before erasing ($softness)",
                screenPixelBefore != paperBgInt
            )

            val downTime = SystemClock.uptimeMillis()
            val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 200f, 400f)
            view.onTouchEvent(down)
            down.recycle()

            for (i in 1..12) {
                val x = 200f + i * 30f
                val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, x, 400f)
                view.onTouchEvent(move)
                move.recycle()
            }

            // Render mid-stroke without ACTION_UP
            screenBmp.eraseColor(Color.TRANSPARENT)
            view.draw(screenCanvas)

            // Screen pixel at erased center must reveal paper background (opaque, not punched through)
            val screenPixelDuring = screenBmp.getPixel(400, 400)
            assertEquals(
                "Paper background must remain opaque (Layer 1 preserved) for $softness",
                255,
                Color.alpha(screenPixelDuring)
            )
            assertEquals(
                "Erased center pixel must reveal paper background during ACTION_MOVE for $softness",
                paperBgInt,
                screenPixelDuring
            )

            // Live tail tip near the latest move point (560, 400) should also be erased without lag
            val screenTailPixel = screenBmp.getPixel(545, 400)
            assertEquals(
                "Live tail segment should be erased during ACTION_MOVE for $softness",
                paperBgInt,
                screenTailPixel
            )

            // dryInkBitmap itself must NOT be mutated during live preview
            assertEquals(
                "dryInkBitmap must remain unmutated during live erase for $softness",
                dryPixelBefore,
                dryBmp.getPixel(400, 400)
            )

            val wetBmp = view.getWetInkBitmapForTest()!!
            assertTrue("wetInkBitmap should hold eraser mask during drag", countNonTransparentPixels(wetBmp) > 0)
            featheredCounts[softness] = countSemiTransparentPixels(wetBmp)

            // Commit on ACTION_UP
            val up = obtainTouch(downTime, downTime + 120L, MotionEvent.ACTION_UP, 560f, 400f)
            view.onTouchEvent(up)
            up.recycle()

            assertNotNull("Expected eraser stroke to commit on ACTION_UP", committedStroke)
            val committed = committedStroke!!
            assertEquals(BrushTool.ERASER.name, committed.tool)
            assertEquals(softness == EraserSoftness.SOFT, committed.isSoftEraser)
            assertEquals(0, countNonTransparentPixels(wetBmp))
            screenBmp.recycle()
        }

        assertTrue(
            "Soft eraser should produce significantly more feathered semi-transparent mask pixels than hard eraser " +
                "(soft=${featheredCounts[EraserSoftness.SOFT]}, hard=${featheredCounts[EraserSoftness.HARD]})",
            (featheredCounts[EraserSoftness.SOFT] ?: 0) > (featheredCounts[EraserSoftness.HARD] ?: 0) * 2
        )
    }

    @Test
    fun stylusBarrelEraser_showsLiveErasePreviewAndCommitsEraserStroke() {
        val paperBg = 0xFFFAF6EEL
        val paperBgInt = paperBg.toInt()
        val drySeedStroke = CanvasStroke(
            id = "dry_seed_stylus",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F4E79L,
            baseSize = 60f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.9f),
                StrokePoint(0.8f, 0.5f, 0.9f)
            )
        )
        // Active toolbar tool is FOUNTAIN_PEN, NOT ERASER
        val view = createView(
            tool = BrushTool.FOUNTAIN_PEN,
            width = 800,
            height = 800,
            strokes = listOf(drySeedStroke),
            smartShape = false,
            eraserSoftness = EraserSoftness.HARD,
            pageBackgroundArgb = paperBg
        )
        var committedStroke: CanvasStroke? = null
        view.onStrokeCompleted = { committedStroke = it }

        val screenBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)
        view.draw(screenCanvas)

        val dryBmp = view.getDryInkBitmapForTest()!!
        val dryPixelBefore = dryBmp.getPixel(400, 400)
        assertTrue(Color.alpha(dryPixelBefore) > 200)

        val downTime = SystemClock.uptimeMillis()
        val down = obtainStylusTouch(
            downTime, downTime, MotionEvent.ACTION_DOWN, 250f, 400f, MotionEvent.BUTTON_STYLUS_PRIMARY
        )
        view.onTouchEvent(down)
        down.recycle()

        for (i in 1..10) {
            val x = 250f + i * 30f
            val move = obtainStylusTouch(
                downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, x, 400f, MotionEvent.BUTTON_STYLUS_PRIMARY
            )
            view.onTouchEvent(move)
            move.recycle()
        }

        screenBmp.eraseColor(Color.TRANSPARENT)
        view.draw(screenCanvas)

        assertEquals(
            "Stylus barrel eraser should erase dry ink in real time during ACTION_MOVE",
            paperBgInt,
            screenBmp.getPixel(400, 400)
        )
        assertEquals(
            "dryInkBitmap must remain untouched during stylus barrel live erase",
            dryPixelBefore,
            dryBmp.getPixel(400, 400)
        )

        val up = obtainStylusTouch(
            downTime, downTime + 100L, MotionEvent.ACTION_UP, 550f, 400f, MotionEvent.BUTTON_STYLUS_PRIMARY
        )
        view.onTouchEvent(up)
        up.recycle()

        assertNotNull(committedStroke)
        assertEquals(BrushTool.ERASER.name, committedStroke!!.tool)
        screenBmp.recycle()
    }

    @Test
    fun eraserLivePreview_cancelAndPointerDown_restoresDryInkCleanly() {
        val paperBg = 0xFFFAF6EEL
        val paperBgInt = paperBg.toInt()
        val drySeedStroke = CanvasStroke(
            id = "dry_seed_cancel",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD84315L,
            baseSize = 60f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.9f),
                StrokePoint(0.8f, 0.5f, 0.9f)
            )
        )

        for (usePointerDown in listOf(false, true)) {
            val view = createView(
                tool = BrushTool.ERASER,
                width = 800,
                height = 800,
                strokes = listOf(drySeedStroke),
                smartShape = false,
                eraserSoftness = EraserSoftness.SOFT,
                pageBackgroundArgb = paperBg
            )
            val screenBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
            val screenCanvas = Canvas(screenBmp)
            view.draw(screenCanvas)
            val originalScreenPixel = screenBmp.getPixel(400, 400)
            assertTrue(originalScreenPixel != paperBgInt)

            val downTime = SystemClock.uptimeMillis()
            val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 250f, 400f)
            view.onTouchEvent(down)
            down.recycle()

            for (i in 1..10) {
                val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, 250f + i * 30f, 400f)
                view.onTouchEvent(move)
                move.recycle()
            }

            screenBmp.eraseColor(Color.TRANSPARENT)
            view.draw(screenCanvas)
            assertEquals(paperBgInt, screenBmp.getPixel(400, 400))

            if (usePointerDown) {
                val ptrDown = obtainTwoPointerDown(downTime, downTime + 90L, 550f, 400f, 200f, 200f)
                view.onTouchEvent(ptrDown)
                ptrDown.recycle()
            } else {
                val cancel = obtainTouch(downTime, downTime + 90L, MotionEvent.ACTION_CANCEL, 550f, 400f)
                view.onTouchEvent(cancel)
                cancel.recycle()
            }

            val wetBmp = view.getWetInkBitmapForTest()!!
            assertEquals(0, countNonTransparentPixels(wetBmp))
            assertFalse(view.getLiveStrokeSessionForTest().isActive)

            screenBmp.eraseColor(Color.TRANSPARENT)
            view.draw(screenCanvas)
            assertEquals(
                "Dry ink must be fully restored after ${if (usePointerDown) "ACTION_POINTER_DOWN" else "ACTION_CANCEL"}",
                originalScreenPixel,
                screenBmp.getPixel(400, 400)
            )
            screenBmp.recycle()
        }
    }

    @Test
    fun eraserLivePreview_midStrokeResize_rebuildsWetMaskCleanly() {
        val paperBg = 0xFFFAF6EEL
        val paperBgInt = paperBg.toInt()
        val drySeedStroke = CanvasStroke(
            id = "dry_seed_resize",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD84315L,
            baseSize = 60f,
            points = listOf(
                StrokePoint(0.2f, 0.5f, 0.9f),
                StrokePoint(0.8f, 0.5f, 0.9f)
            )
        )
        val view = createView(
            tool = BrushTool.ERASER,
            width = 800,
            height = 800,
            strokes = listOf(drySeedStroke),
            smartShape = false,
            eraserSoftness = EraserSoftness.SOFT,
            pageBackgroundArgb = paperBg
        )

        val downTime = SystemClock.uptimeMillis()
        val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 250f, 400f)
        view.onTouchEvent(down)
        down.recycle()
        for (i in 1..8) {
            val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, 250f + i * 35f, 400f)
            view.onTouchEvent(move)
            move.recycle()
        }

        // Trigger mid-stroke resize -> wetInkBitmap should be recreated and rebuilt with eraser mask
        view.layout(0, 0, 600, 600)
        val resizedWet = view.getWetInkBitmapForTest()!!
        assertEquals(600, resizedWet.width)
        assertTrue(
            "Rebuilt wetInkBitmap should retain eraser mask after mid-stroke resize",
            countNonTransparentPixels(resizedWet) > 0
        )

        val screenBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)
        view.draw(screenCanvas)
        assertEquals(
            "Resized canvas should still show live eraser preview at center",
            paperBgInt,
            screenBmp.getPixel(300, 300)
        )
        screenBmp.recycle()
    }

    @Test
    fun eraserLivePreview_overCollagePhoto_revealsPhotoPixelsDuringDragAndAfterCommit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoColor = Color.rgb(34, 177, 76)
        val photoFile = File(context.cacheDir, "test_eraser_collage_photo.png")
        val photoBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        photoBmp.eraseColor(photoColor)
        FileOutputStream(photoFile).use { out ->
            photoBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        photoBmp.recycle()

        try {
            val paperBg = 0xFFFAF6EEL
            val paperBgInt = paperBg.toInt()
            val collagePhoto = CollagePhotoItem(
                id = "photo_center",
                filePath = photoFile.absolutePath,
                centerX = 0.5f,
                centerY = 0.5f,
                widthNorm = 0.6f,
                aspectRatio = 1.0f
            )
            val drySeedStroke = CanvasStroke(
                id = "dry_over_photo",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFFD84315L,
                baseSize = 60f,
                points = listOf(
                    StrokePoint(0.2f, 0.5f, 0.9f),
                    StrokePoint(0.5f, 0.5f, 0.9f),
                    StrokePoint(0.8f, 0.5f, 0.9f)
                )
            )
            val view = DrawingSurfaceView(context)
            view.layout(0, 0, 800, 800)
            view.updateState(
                strokes = listOf(drySeedStroke),
                photos = listOf(collagePhoto),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = paperBg,
                tool = BrushTool.ERASER,
                colorArgb = 0xFF1F4E79L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )
            var committedStroke: CanvasStroke? = null
            view.onStrokeCompleted = { committedStroke = it }

            val deadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                if (view.getCachedPhotoBitmapsForTest().containsKey(photoFile.absolutePath)) break
                Thread.sleep(10L)
            }
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(
                "Expected collage photo to finish async decode",
                view.getCachedPhotoBitmapsForTest().containsKey(photoFile.absolutePath)
            )

            val screenBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
            val screenCanvas = Canvas(screenBmp)
            view.draw(screenCanvas)

            val dryBmp = view.getDryInkBitmapForTest()!!
            val dryPixelBefore = dryBmp.getPixel(400, 400)
            assertTrue("Expected dry ink covering photo center before erase", Color.alpha(dryPixelBefore) > 200)
            assertTrue(
                "Center pixel should be covered by ink before erase",
                screenBmp.getPixel(400, 400) != photoColor
            )

            val downTime = SystemClock.uptimeMillis()
            val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 250f, 400f)
            view.onTouchEvent(down)
            down.recycle()

            for (i in 1..10) {
                val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, 250f + i * 30f, 400f)
                view.onTouchEvent(move)
                move.recycle()
            }

            screenBmp.eraseColor(Color.TRANSPARENT)
            view.draw(screenCanvas)

            val duringPixel = screenBmp.getPixel(400, 400)
            assertEquals("Erasing over collage photo must reveal underlying photo pixel", photoColor, duringPixel)
            assertTrue("Erasing over collage photo must not punch through to paper", duringPixel != paperBgInt)
            assertEquals("dryInkBitmap must not be mutated mid-drag", dryPixelBefore, dryBmp.getPixel(400, 400))

            // Commit stroke and feed back into DrawingSurfaceView to confirm wet->dry visual continuity
            val up = obtainTouch(downTime, downTime + 100L, MotionEvent.ACTION_UP, 550f, 400f)
            view.onTouchEvent(up)
            up.recycle()
            assertNotNull(committedStroke)

            view.updateState(
                strokes = listOf(drySeedStroke, committedStroke!!),
                photos = listOf(collagePhoto),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = paperBg,
                tool = BrushTool.ERASER,
                colorArgb = 0xFF1F4E79L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )
            screenBmp.eraseColor(Color.TRANSPARENT)
            view.draw(screenCanvas)
            assertEquals(
                "Underlying collage photo must stay revealed after committing eraser stroke",
                photoColor,
                screenBmp.getPixel(400, 400)
            )
            screenBmp.recycle()
        } finally {
            photoFile.delete()
        }
    }

    @Test
    fun eraserLivePreview_300Frames_maintainsLinearSegmentCountAndDynamicCursorRadius() {
        val drySeedStroke = CanvasStroke(
            id = "dry_seed_300",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFD84315L,
            baseSize = 48f,
            points = listOf(StrokePoint(0.1f, 0.5f, 0.8f), StrokePoint(0.9f, 0.5f, 0.8f))
        )
        val view = createView(
            tool = BrushTool.ERASER,
            width = 800,
            height = 800,
            strokes = listOf(drySeedStroke),
            smartShape = false,
            eraserSoftness = EraserSoftness.SOFT
        )
        val screenBmp = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        val downTime = SystemClock.uptimeMillis()
        val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 80f, 400f)
        view.onTouchEvent(down)
        down.recycle()
        view.draw(screenCanvas)

        for (i in 1 until 300) {
            val t = i / 299f
            val x = 80f + t * 640f
            val y = 400f + sin(t * 8f) * 40f
            val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, x, y)
            view.onTouchEvent(move)
            move.recycle()
            view.draw(screenCanvas)
        }

        val session = view.getLiveStrokeSessionForTest()
        assertTrue(
            "Expected O(P) segments in 295..300 for 300-frame live erase, got ${session.totalSegmentsProcessed}",
            session.totalSegmentsProcessed in 295..300
        )
        assertTrue(
            "Expected dynamic eraser cursor radius > 8px on 800px canvas, got ${session.getCurrentEraserRadiusPx(800f)}",
            session.getCurrentEraserRadiusPx(800f) > 8f
        )

        val up = obtainTouch(downTime, downTime + 300 * 8L, MotionEvent.ACTION_UP, 720f, 400f)
        view.onTouchEvent(up)
        up.recycle()
        screenBmp.recycle()
    }

    @Test
    fun fillLivePreview_rendersOpaqueSmoothWetInkWithoutOrangeOutlineAndMatchesPostCommitDryInk() {
        val paperBg = 0xFFFAF6EEL
        val fillColorInt = 0xFF1F4E79L.toInt()
        val view = createView(
            tool = BrushTool.FILL,
            width = 600,
            height = 600,
            smartShape = false,
            pageBackgroundArgb = paperBg
        )
        var committedStroke: CanvasStroke? = null
        view.onStrokeCompleted = { committedStroke = it }

        val downTime = SystemClock.uptimeMillis()
        val coords = List(20) { i ->
            val angle = (i.toDouble() / 20.0) * (2.0 * Math.PI)
            val r = 150f + sin(i * 0.8f) * 20f
            val x = 300f + kotlin.math.cos(angle).toFloat() * r
            val y = 300f + sin(angle).toFloat() * r
            x to y
        }

        val wetBmp = view.getWetInkBitmapForTest()!!
        // Point 1 (ACTION_DOWN) and Point 2 (first ACTION_MOVE): < 3 points must safely produce 0 wet-ink pixels
        val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, coords[0].first, coords[0].second)
        view.onTouchEvent(down)
        down.recycle()
        assertEquals("Expected 0 wet-ink pixels for 1-point fill", 0, countNonTransparentPixels(wetBmp))

        val move1 = obtainTouch(downTime, downTime + 10L, MotionEvent.ACTION_MOVE, coords[1].first, coords[1].second)
        view.onTouchEvent(move1)
        move1.recycle()
        assertEquals("Expected 0 wet-ink pixels for 2-point fill", 0, countNonTransparentPixels(wetBmp))

        // Continue drawing remaining points
        for (i in 2 until coords.size) {
            val move = obtainTouch(downTime, downTime + i * 10L, MotionEvent.ACTION_MOVE, coords[i].first, coords[i].second)
            view.onTouchEvent(move)
            move.recycle()
        }

        val liveScreenBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val liveCanvas = Canvas(liveScreenBmp)
        view.draw(liveCanvas)

        assertTrue("Expected opaque wet-ink fill pixels during drag", countNonTransparentPixels(wetBmp) > 5000)

        // Center of filled loop must be 100% opaque fill color (not semi-transparent alpha=145)
        assertEquals(
            "Live fill preview interior must be 100% opaque fill color",
            fillColorInt,
            liveScreenBmp.getPixel(300, 300)
        )

        // Verify zero orange lasso outline pixels (#C85D3E -> rgb(200, 93, 62)) appear on live screen
        val livePixels = IntArray(600 * 600)
        liveScreenBmp.getPixels(livePixels, 0, 600, 0, 0, 600, 600)
        val hasOrangeOutline = livePixels.any { px ->
            Color.red(px) > 170 && Color.green(px) in 70..130 && Color.blue(px) in 40..100
        }
        assertFalse("Fill live preview must not render orange dashed lasso outline", hasOrangeOutline)

        // Lift pen at last point and verify wet ink clears and stroke commits
        val lastCoord = coords.last()
        val up = obtainTouch(downTime, downTime + coords.size * 10L, MotionEvent.ACTION_UP, lastCoord.first, lastCoord.second)
        view.onTouchEvent(up)
        up.recycle()

        assertNotNull("Expected fill stroke to commit on ACTION_UP", committedStroke)
        assertEquals(BrushTool.FILL.name, committedStroke!!.tool)
        assertFalse("Live session should reset on ACTION_UP", view.getLiveStrokeSessionForTest().isActive)
        assertEquals("wetInkBitmap should clear on ACTION_UP", 0, countNonTransparentPixels(wetBmp))

        // Render committed dry stroke and assert 1:1 pixel parity with live preview (zero lift-off jump)
        view.updateState(
            strokes = listOf(committedStroke!!),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = paperBg,
            tool = BrushTool.FILL,
            colorArgb = 0xFF1F4E79L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        val committedScreenBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(committedScreenBmp))

        val committedPixels = IntArray(600 * 600)
        committedScreenBmp.getPixels(committedPixels, 0, 600, 0, 0, 600, 600)
        for (idx in livePixels.indices) {
            assertEquals(
                "Live fill preview and committed dry fill must match 1:1 at (${idx % 600}, ${idx / 600})",
                committedPixels[idx],
                livePixels[idx]
            )
        }

        liveScreenBmp.recycle()
        committedScreenBmp.recycle()
    }

    @Test
    fun fillLivePreview_closedSmartShapeSnapAndCancelOrPointerDown_rebuildsAndClearsWetInkCleanly() {
        val paperBg = 0xFFFAF6EEL
        val fillColorInt = 0xFF1F4E79L.toInt()
        for (usePointerDown in listOf(false, true)) {
            val view = createView(
                tool = BrushTool.FILL,
                width = 600,
                height = 600,
                smartShape = true,
                pageBackgroundArgb = paperBg
            )
            var recognizedLabel: String? = null
            view.onSmartShapeRecognized = { recognizedLabel = it }

            val downTime = SystemClock.uptimeMillis()
            val steps = 36
            val startX = 300f + 140f
            val startY = 300f
            val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY)
            view.onTouchEvent(down)
            down.recycle()

            for (i in 1..steps) {
                val angle = (i.toDouble() / steps.toDouble()) * (2.0 * Math.PI)
                val x = 300f + kotlin.math.cos(angle).toFloat() * 140f
                val y = 300f + sin(angle).toFloat() * 140f
                val move = obtainTouch(downTime, downTime + i * 8L, MotionEvent.ACTION_MOVE, x, y)
                view.onTouchEvent(move)
                move.recycle()
            }

            val preSnapScreen = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(preSnapScreen))
            preSnapScreen.recycle()
            val wetBmp = view.getWetInkBitmapForTest()!!
            assertTrue("Expected wet-ink pixels before smart shape snap", countNonTransparentPixels(wetBmp) > 0)

            // Hold 450ms to trigger closed-shape SmartShape snap
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(450, TimeUnit.MILLISECONDS)
            assertNotNull("Expected closed smart shape to be recognized for BrushTool.FILL", recognizedLabel)
            assertTrue("Expected smartShapeApplied to be true after snap", view.isSmartShapeAppliedForTest())
            assertEquals(
                "Snapped smart shape wet ink should be opaque fill color at center",
                fillColorInt,
                wetBmp.getPixel(300, 300)
            )
            // Pixels well outside the snapped circle must remain transparent (no ghosting)
            assertEquals(0, Color.alpha(wetBmp.getPixel(40, 40)))

            // Cancel or multi-pointer interruption (e.g. undo/pinch gesture) must clear wet ink completely
            if (usePointerDown) {
                val ptrDown = obtainTwoPointerDown(downTime, downTime + 500L, startX, startY, 120f, 120f)
                view.onTouchEvent(ptrDown)
                ptrDown.recycle()
            } else {
                val cancel = obtainTouch(downTime, downTime + 500L, MotionEvent.ACTION_CANCEL, startX, startY)
                view.onTouchEvent(cancel)
                cancel.recycle()
            }

            assertFalse("Live session should reset after cancel/pointer-down", view.getLiveStrokeSessionForTest().isActive)
            assertEquals(
                "wetInkBitmap must be completely cleared after ${if (usePointerDown) "ACTION_POINTER_DOWN" else "ACTION_CANCEL"}",
                0,
                countNonTransparentPixels(wetBmp)
            )
        }
    }

    @Test
    fun cutLassoPreview_retainsOrangeDashedOutlineUnchanged() {
        val paperBg = 0xFFFAF6EEL
        val view = createView(
            tool = BrushTool.CUT_LASSO,
            width = 600,
            height = 600,
            smartShape = false,
            pageBackgroundArgb = paperBg
        )

        val downTime = SystemClock.uptimeMillis()
        val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 120f, 300f)
        view.onTouchEvent(down)
        down.recycle()
        for (i in 1..15) {
            val move = obtainTouch(downTime, downTime + i * 10L, MotionEvent.ACTION_MOVE, 120f + i * 24f, 300f)
            view.onTouchEvent(move)
            move.recycle()
        }

        val screenBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(screenBmp))

        val pixels = IntArray(600 * 600)
        screenBmp.getPixels(pixels, 0, 600, 0, 0, 600, 600)
        val hasOrangeOutline = pixels.any { px ->
            Color.red(px) > 170 && Color.green(px) in 70..130 && Color.blue(px) in 40..100
        }
        assertTrue("CUT_LASSO must still draw orange dashed outline", hasOrangeOutline)
        screenBmp.recycle()
    }

    @Test
    fun multipleActionMoveEventsInSingleFrame_flushWetInkOnlyOnceOnDraw() {
        val screenBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        for (tool in listOf(BrushTool.WATERCOLOR, BrushTool.MARKER, BrushTool.ROLLER, BrushTool.FILL)) {
            val view = createView(tool = tool, width = 600, height = 600, smartShape = false)
            val session = view.getLiveStrokeSessionForTest()

            val downTime = SystemClock.uptimeMillis()
            val down = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, 120f, 300f)
            view.onTouchEvent(down)
            down.recycle()

            // Simulate 12 high-frequency ACTION_MOVE events arriving within a single display frame
            for (i in 1..12) {
                val move = obtainTouch(
                    downTime,
                    downTime + i * 4L,
                    MotionEvent.ACTION_MOVE,
                    120f + i * 24f,
                    300f + sin(i * 0.5f) * 30f
                )
                view.onTouchEvent(move)
                move.recycle()
            }

            assertEquals(
                "Expected 0 rasterization flushes during ACTION_MOVE batch before onDraw for $tool",
                0,
                session.totalFlushCount
            )
            assertTrue(
                "Expected pending flush queued before onDraw for $tool",
                session.hasPendingFlush()
            )

            // Single display frame draw flushes all queued geometry exactly once
            view.draw(screenCanvas)
            assertEquals(
                "Expected exactly 1 batched flush on onDraw for $tool",
                1,
                session.totalFlushCount
            )
            assertFalse(
                "Expected pending flush cleared after onDraw for $tool",
                session.hasPendingFlush()
            )
            assertTrue(
                "Expected pendingDirtyRect empty after onDraw for $tool",
                session.getPendingDirtyRectForTest().isEmpty
            )

            // Redrawing without new touch events does not trigger another flush
            view.draw(screenCanvas)
            assertEquals(
                "Expected no additional flush when no new touch events arrived for $tool",
                1,
                session.totalFlushCount
            )

            val up = obtainTouch(downTime, downTime + 60L, MotionEvent.ACTION_UP, 408f, 300f)
            view.onTouchEvent(up)
            up.recycle()
            assertFalse("Expected session reset after ACTION_UP for $tool", session.isActive)
            assertEquals(0, session.getActiveChunkCount())
            assertTrue(session.getPendingDirtyRectForTest().isEmpty)
        }

        screenBmp.recycle()
    }
}
