package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingSurfaceViewCollagePhotoTest {

    private fun writeSolidPng(color: Int, width: Int = 180, height: Int = 180): File {
        val file = File.createTempFile("dsv_collage_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun createView(width: Int = 400, height: Int = 400): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        return view
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList()
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFFD62828L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
    }

    private fun awaitAsyncPhotoDecode(view: DrawingSurfaceView, expectedPath: String) {
        val deadline = System.currentTimeMillis() + 3000L
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (view.getCachedPhotoBitmapsForTest().containsKey(expectedPath)) {
                return
            }
            Thread.sleep(10L)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun onDraw_rendersPhotoUnderDryInk_andEraserPreservesPhoto() {
        val photoFile = writeSolidPng(Color.rgb(25, 165, 85))
        val photo = CollagePhotoItem(
            id = "ph_layer",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val redStroke = CanvasStroke(
            id = "s_ink",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD62828L,
            baseSize = 40f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.35f, 0.50f, 0.85f, timestamp = 10L),
                StrokePoint(0.65f, 0.50f, 0.85f, timestamp = 50L)
            )
        )
        val eraserStroke = CanvasStroke(
            id = "s_eraser",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFF000000L,
            baseSize = 55f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.58f, 0.48f, 0.9f, timestamp = 100L),
                StrokePoint(0.58f, 0.52f, 0.9f, timestamp = 140L)
            )
        )

        val view = createView(400, 400)
        syncState(view, strokes = listOf(redStroke, eraserStroke), photos = listOf(photo))
        awaitAsyncPhotoDecode(view, photo.filePath)

        val screen = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(screen)
        view.draw(canvas)

        try {
            // Un-erased red ink on top of green photo (x=0.42, y=0.50)
            val inkOverPhoto = screen.getPixel((0.42f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Ink should render ABOVE collage photo, got ${Integer.toHexString(inkOverPhoto)}",
                Color.red(inkOverPhoto) > Color.green(inkOverPhoto)
            )

            // Erased area over photo (x=0.58, y=0.50) must still show green photo!
            val erasedArea = screen.getPixel((0.58f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Eraser must preserve collage photo underneath dryInkBitmap, got ${Integer.toHexString(erasedArea)}",
                Color.green(erasedArea) > 130 && Color.red(erasedArea) < 60
            )

            // Dry ink bitmap itself must remain transparent where there is no ink (x=0.50, y=0.35 inside photo)
            val dryBmp = view.getDryInkBitmapForTest()!!
            val dryPixelInsidePhoto = dryBmp.getPixel((0.50f * dryBmp.width).toInt(), (0.35f * dryBmp.height).toInt())
            assertEquals("dryInkBitmap must remain transparent over photo", 0, Color.alpha(dryPixelInsidePhoto))
        } finally {
            screen.recycle()
        }
    }

    @Test
    fun asyncPhotoDecode_neverDecodesOnMainThread_andOnDetachedRecyclesAndCancels() {
        val photoFile = writeSolidPng(Color.rgb(40, 90, 210))
        val photo = CollagePhotoItem(
            id = "ph_async",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f
        )

        val blockDecodeLatch = CountDownLatch(1)
        val decodeStartedLatch = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()

        val view = createView(400, 400)
        view.photoDecodeExecutor = worker
        try {
            // Submit a blocker first so we can verify onDraw doesn't synchronously decode
            worker.submit {
                decodeStartedLatch.countDown()
                blockDecodeLatch.await(2, TimeUnit.SECONDS)
            }
            assertTrue(decodeStartedLatch.await(2, TimeUnit.SECONDS))

            syncState(view, photos = listOf(photo))
            val screen = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(screen))
            screen.recycle()

            // Still pending because worker is blocked — onDraw did NOT decode synchronously!
            assertEquals(0, view.getCachedPhotoBitmapsForTest().size)
            assertFalse(view.photoDecodeRanOnMainThreadForTest)

            // Unblock worker and verify async decode completes off main thread
            blockDecodeLatch.countDown()
            awaitAsyncPhotoDecode(view, photo.filePath)

            assertFalse("Photo decode must never run on main thread", view.photoDecodeRanOnMainThreadForTest)
            assertEquals(1, view.getCachedPhotoBitmapsForTest().size)
            assertTrue(view.getPhotoCacheTotalBytesForTest() > 0L)
            val cachedBmp = view.getCachedPhotoBitmapsForTest()[photo.filePath]!!
            assertFalse(cachedBmp.isRecycled)

            // Detach view and verify bitmaps are recycled & cache cleared
            val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detachMethod.isAccessible = true
            detachMethod.invoke(view)

            assertTrue("Cached photo bitmap must be recycled on detach", cachedBmp.isRecycled)
            assertEquals(0, view.getCachedPhotoBitmapsForTest().size)
            assertEquals(0L, view.getPhotoCacheTotalBytesForTest())
            assertEquals(0, view.getPendingPhotoDecodeCountForTest())
        } finally {
            blockDecodeLatch.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun updatingPhotos_doesNotInvalidateDryInkCheckpoints() {
        val photoFile = writeSolidPng(Color.rgb(90, 120, 180))
        val stroke = CanvasStroke(
            id = "s_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            points = listOf(StrokePoint(0.2f, 0.2f), StrokePoint(0.4f, 0.4f))
        )
        val view = createView(400, 400)
        syncState(view, strokes = listOf(stroke), photos = emptyList())
        val screen = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(screen))
        val renderedBefore = view.totalDryInkStrokesRenderedForTest
        assertEquals(1, renderedBefore)

        // Adding or moving a photo must NOT re-rasterize dryInkBitmap
        val photo = CollagePhotoItem(
            id = "ph_move",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f
        )
        syncState(view, strokes = listOf(stroke), photos = listOf(photo))
        view.draw(Canvas(screen))
        assertEquals(renderedBefore, view.totalDryInkStrokesRenderedForTest)

        syncState(view, strokes = listOf(stroke), photos = listOf(photo.copy(centerX = 0.6f, rotationDeg = 15f)))
        view.draw(Canvas(screen))
        assertEquals(renderedBefore, view.totalDryInkStrokesRenderedForTest)
        screen.recycle()
    }

    @Test
    fun sampleCompositedColorAt_samplesPaperPhotoAndInkOverPhotoAccurately() {
        val photoColor = Color.rgb(30, 150, 210)
        val photoFile = writeSolidPng(photoColor)
        val photo = CollagePhotoItem(
            id = "ph_eye",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val redStroke = CanvasStroke(
            id = "s_eye",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFE53935L,
            baseSize = 36f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.35f, 0.50f, 0.9f, timestamp = 10L),
                StrokePoint(0.45f, 0.50f, 0.9f, timestamp = 30L)
            )
        )

        val view = createView(400, 400)
        syncState(view, strokes = listOf(redStroke), photos = listOf(photo))
        awaitAsyncPhotoDecode(view, photo.filePath)

        // 1. Sample outside photo -> pure white paper
        val paperSample = view.sampleCompositedColorAt(20f, 20f)
        assertTrue(
            "Expected light paper color outside photo, got ${Integer.toHexString(paperSample)}",
            Color.red(paperSample) > 235 && Color.green(paperSample) > 235 && Color.blue(paperSample) > 235
        )

        // 2. Sample inside photo (away from ink: x=0.58, y=0.50) -> blue photo pixel
        val photoSample = view.sampleCompositedColorAt(0.58f * 400f, 0.50f * 400f)
        assertTrue(
            "Expected blue photo pixel from eyedropper, got ${Integer.toHexString(photoSample)}",
            Color.blue(photoSample) > 180 && Color.red(photoSample) < 60
        )

        // 3. Sample where red ink crosses photo (x=0.40, y=0.50) -> red ink composited over photo
        val inkSample = view.sampleCompositedColorAt(0.40f * 400f, 0.50f * 400f)
        assertTrue(
            "Expected red ink over photo from eyedropper, got ${Integer.toHexString(inkSample)}",
            Color.red(inkSample) > 180 && Color.red(inkSample) > Color.blue(inkSample)
        )

        // 4. Sample under zoomed & panned viewport (scale=2.5, offset=(-200, -200))
        view.setViewportForTest(scale = 2.5f, ox = -200f, oy = -200f)
        val zoomedScreenX = (0.58f * 400f) * 2.5f - 200f
        val zoomedScreenY = (0.50f * 400f) * 2.5f - 200f
        val zoomedPhotoSample = view.sampleCompositedColorAt(zoomedScreenX, zoomedScreenY)
        assertTrue(
            "Expected accurate blue photo sample under 2.5x zoom/pan, got ${Integer.toHexString(zoomedPhotoSample)}",
            Color.blue(zoomedPhotoSample) > 180 && Color.red(zoomedPhotoSample) < 60
        )
    }

    @Test
    fun onDraw_filledPagePhotoCoversAllCornersWithoutMarginsAndPreservesInkAndLoupe() {
        val photoFile = writeSolidPng(Color.rgb(35, 130, 205), width = 320, height = 180)
        val basePhoto = CollagePhotoItem(
            id = "ph_fill_live",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.44f,
            aspectRatio = 16f / 9f
        )
        val filledPhoto = com.example.engine.CollagePhotoRenderer.computeFillPageItem(
            item = basePhoto,
            canvasWidth = 360f,
            canvasHeight = 480f
        )
        val redStroke = CanvasStroke(
            id = "s_over_fill",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD62828L,
            baseSize = 36f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.30f, 0.50f, 0.9f, timestamp = 10L),
                StrokePoint(0.70f, 0.50f, 0.9f, timestamp = 40L)
            )
        )

        val view = createView(360, 480)
        syncState(view, strokes = listOf(redStroke), photos = listOf(filledPhoto))
        awaitAsyncPhotoDecode(view, filledPhoto.filePath)

        val screen = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(screen))
        try {
            // All 4 corners of the live canvas must be blue photo (zero margins, zero Polaroid border)
            for ((x, y) in listOf(2 to 2, 357 to 2, 2 to 477, 357 to 477)) {
                val px = screen.getPixel(x, y)
                assertTrue(
                    "Live canvas corner ($x,$y) must be blue photo, got ${Integer.toHexString(px)}",
                    Color.blue(px) > 170 && Color.red(px) < 70
                )
            }
            // Dry ink renders cleanly above filled photo
            val inkPx = screen.getPixel(180, 240)
            assertTrue(
                "Dry ink must render above filled photo on live canvas, got ${Integer.toHexString(inkPx)}",
                Color.red(inkPx) > Color.blue(inkPx)
            )
        } finally {
            screen.recycle()
        }

        // Also verify Circular Zoom Loupe renders filled photo cleanly without crashing or bleeding
        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.2f,
                centerYNorm = 0.2f,
                magnification = 2.0f
            )
        )
        val loupeScreen = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(loupeScreen))
        try {
            val loupeCenterPx = loupeScreen.getPixel((0.2f * 360).toInt(), (0.2f * 480).toInt())
            assertTrue(
                "Loupe center over filled photo should show blue photo, got ${Integer.toHexString(loupeCenterPx)}",
                Color.blue(loupeCenterPx) > 150 && Color.red(loupeCenterPx) < 90
            )
        } finally {
            loupeScreen.recycle()
        }
    }
}
