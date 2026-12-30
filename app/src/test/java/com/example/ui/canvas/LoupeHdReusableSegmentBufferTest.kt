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
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoupeHdReusableSegmentBufferTest {

    private fun makeStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        xStart: Float,
        yStart: Float,
        xEnd: Float,
        yEnd: Float,
        baseSize: Float = tool.defaultSize,
        steps: Int = 10,
        isSoftEraser: Boolean = false
    ): CanvasStroke {
        val pts = List(steps) { i ->
            val t = if (steps <= 1) 0f else i.toFloat() / (steps - 1)
            StrokePoint(
                x = xStart + (xEnd - xStart) * t,
                y = yStart + (yEnd - yStart) * t,
                pressure = 0.85f,
                timestamp = 1000L + i * 16L
            )
        }
        return CanvasStroke(
            id = id,
            tool = tool.name,
            colorArgb = colorArgb,
            baseSize = baseSize,
            opacity = 1f,
            isSoftEraser = isSoftEraser,
            points = pts
        )
    }

    private fun createSurface(width: Int = 600, height: Int = 800): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, width, height)
        return surface
    }

    private fun pushState(
        surface: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        photos: List<CollagePhotoItem> = emptyList(),
        template: PaperTemplate = PaperTemplate.PURE_WHITE,
        pageBackgroundArgb: Long? = 0xFFFFF4D6L,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        eraserSoftness: EraserSoftness = EraserSoftness.HARD,
        loupeActive: Boolean = true,
        loupeMagnification: Float = 3.0f
    ) {
        surface.updateState(
            strokes = strokes,
            photos = photos,
            template = template,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = 0xFF1A7AE8L,
            eraserSoftness = eraserSoftness,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = loupeActive,
            loupeMagnification = loupeMagnification
        )
    }

    private fun detachSurface(surface: DrawingSurfaceView) {
        val detach = View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detach.isAccessible = true
        detach.invoke(surface)
    }

    private fun getPrivateField(surface: DrawingSurfaceView, name: String): Any? {
        val field = DrawingSurfaceView::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(surface)
    }

    @Test
    fun alternatingWatercolorAndPen20Segments_60FrameLoupeDrag_boundsPeakBitmapsAndZeroChurn() {
        val w = 600
        val h = 800
        val surface = createSurface(w, h)
        val strokes = (0 until 20).map { idx ->
            val isWatercolor = idx % 2 == 0
            val y = 0.36f + idx * 0.012f
            makeStroke(
                id = "alt_$idx",
                tool = if (isWatercolor) BrushTool.WATERCOLOR else BrushTool.FOUNTAIN_PEN,
                colorArgb = if (isWatercolor) 0xFF1A7AE8L else 0xFF1F1C19L,
                xStart = 0.25f,
                yStart = y,
                xEnd = 0.75f,
                yEnd = y,
                baseSize = if (isWatercolor) 36f else 10f
            )
        }
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        try {
            pushState(surface, strokes = strokes, loupeActive = true, loupeMagnification = 3.0f)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.45f, centerYNorm = 0.45f, magnification = 3.0f)
            )

            // Warmup frame 1
            surface.draw(frameCanvas)
            assertTrue("HD vector path must be active at 3.0x", surface.lastLoupeRenderUsedHdVectorForTest)
            assertTrue("Peak active offscreen bitmaps must be <= 3 (got ${surface.loupeHdSegmentedPeakActiveBitmapsForTest})", surface.loupeHdSegmentedPeakActiveBitmapsForTest in 1..3)

            val allocatedAfterWarmup = surface.loupeHdSegmentedAllocatedBitmapsForTest
            val recycledAfterWarmup = surface.loupeHdSegmentedRecycledBitmapsForTest
            val rebuildsAfterWarmup = surface.totalLoupeHdCacheRebuildsForTest

            // Simulate 60 frames of continuous loupe drag across the alternating strokes
            for (frame in 1..60) {
                val cx = 0.42f + (frame % 20) * 0.008f
                val cy = 0.42f + (frame / 20) * 0.03f
                surface.setLoupeStateForTest(
                    CanvasZoomMath.LoupeState(active = true, centerXNorm = cx, centerYNorm = cy, magnification = 3.0f)
                )
                surface.draw(frameCanvas)
            }

            assertTrue(
                "Peak active offscreen bitmaps must stay <= 3 across 20 alternating segments and 60 drag frames (got ${surface.loupeHdSegmentedPeakActiveBitmapsForTest})",
                surface.loupeHdSegmentedPeakActiveBitmapsForTest <= 3
            )
            assertEquals(
                "Zero new offscreen Bitmap allocations allowed during 60 drag frames after warmup",
                0,
                surface.loupeHdSegmentedAllocatedBitmapsForTest - allocatedAfterWarmup
            )
            assertEquals(
                "Zero offscreen Bitmap recycles allowed during 60 drag frames after warmup",
                0,
                surface.loupeHdSegmentedRecycledBitmapsForTest - recycledAfterWarmup
            )
            assertEquals(
                "Each moved drag frame must re-render composite in-place",
                rebuildsAfterWarmup + 60,
                surface.totalLoupeHdCacheRebuildsForTest
            )
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
        }
    }

    @Test
    fun dryAndLiveHardSoftErasers_reuseBuffersAndPreservePaperBackdrop() {
        val w = 600
        val h = 800
        val warmPaper = 0xFFFFF4D6L
        val surface = createSurface(w, h)
        val strokes = listOf(
            makeStroke("wc_1", BrushTool.WATERCOLOR, 0xFF1A7AE8L, 0.25f, 0.45f, 0.75f, 0.45f, baseSize = 56f),
            makeStroke("pen_1", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 0.25f, 0.45f, 0.75f, 0.45f, baseSize = 14f),
            makeStroke("wc_2", BrushTool.WATERCOLOR, 0xFFE63946L, 0.25f, 0.45f, 0.75f, 0.45f, baseSize = 48f),
            makeStroke("er_hard", BrushTool.ERASER, 0xFFFFFFFFL, 0.46f, 0.35f, 0.46f, 0.55f, baseSize = 44f, isSoftEraser = false),
            makeStroke("er_soft", BrushTool.ERASER, 0xFFFFFFFFL, 0.54f, 0.35f, 0.54f, 0.55f, baseSize = 44f, isSoftEraser = true)
        )
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        try {
            pushState(
                surface,
                strokes = strokes,
                pageBackgroundArgb = warmPaper,
                tool = BrushTool.ERASER,
                eraserSoftness = EraserSoftness.HARD,
                loupeActive = true,
                loupeMagnification = 3.0f
            )
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.46f, centerYNorm = 0.45f, magnification = 3.0f)
            )

            // Warmup with dry hard & soft erasers
            surface.draw(frameCanvas)
            assertTrue("Peak active bitmaps with dry eraser must be <= 3", surface.loupeHdSegmentedPeakActiveBitmapsForTest <= 3)
            assertEquals("All 3 reusable buffers should be resident when dry eraser is present", 3, surface.getLoupeHdSegmentedActiveBitmapCountForTest())

            // Verify dry hard-erased band restores opaque warm paper (offset from reticle crosshair)
            val erasedPx = frameBmp.getPixel((w * 0.46f).toInt(), (h * 0.45f).toInt() + 26)
            assertEquals("Dry-erased pixel must stay fully opaque", 255, Color.alpha(erasedPx))
            assertTrue(
                "Dry-erased pixel over watercolor must restore warm paper (got #${Integer.toHexString(erasedPx)})",
                Color.red(erasedPx) > 240 && Color.green(erasedPx) > 230 && Color.blue(erasedPx) > 200
            )

            val allocAfterWarmup = surface.loupeHdSegmentedAllocatedBitmapsForTest
            val recycleAfterWarmup = surface.loupeHdSegmentedRecycledBitmapsForTest

            // Live hard eraser gesture inside loupe across multiple frames
            val t0 = SystemClock.uptimeMillis()
            val cx = w * 0.46f
            val cy = h * 0.45f
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, cx - 40f, cy, 0)
            surface.onTouchEvent(down)
            down.recycle()
            for (i in 1..6) {
                val move = MotionEvent.obtain(t0, t0 + i * 16L, MotionEvent.ACTION_MOVE, cx - 40f + i * 10f, cy + 12f, 0)
                surface.onTouchEvent(move)
                move.recycle()
                surface.draw(frameCanvas)
            }
            val up = MotionEvent.obtain(t0, t0 + 120L, MotionEvent.ACTION_UP, cx + 20f, cy + 12f, 0)
            surface.onTouchEvent(up)
            up.recycle()

            // Switch to live soft eraser and draw multiple frames
            pushState(
                surface,
                strokes = strokes,
                pageBackgroundArgb = warmPaper,
                tool = BrushTool.ERASER,
                eraserSoftness = EraserSoftness.SOFT,
                loupeActive = true,
                loupeMagnification = 3.0f
            )
            val t1 = t0 + 200L
            val downSoft = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, cx + 10f, cy - 10f, 0)
            surface.onTouchEvent(downSoft)
            downSoft.recycle()
            for (i in 1..6) {
                val moveSoft = MotionEvent.obtain(t1, t1 + i * 16L, MotionEvent.ACTION_MOVE, cx + 10f + i * 8f, cy + 10f, 0)
                surface.onTouchEvent(moveSoft)
                moveSoft.recycle()
                surface.draw(frameCanvas)
            }
            val upSoft = MotionEvent.obtain(t1, t1 + 120L, MotionEvent.ACTION_UP, cx + 58f, cy + 10f, 0)
            surface.onTouchEvent(upSoft)
            upSoft.recycle()

            assertEquals(
                "Zero new offscreen Bitmap allocations allowed during live hard/soft eraser frames",
                0,
                surface.loupeHdSegmentedAllocatedBitmapsForTest - allocAfterWarmup
            )
            assertEquals(
                "Zero offscreen Bitmap recycles allowed during live hard/soft eraser frames",
                0,
                surface.loupeHdSegmentedRecycledBitmapsForTest - recycleAfterWarmup
            )
            assertTrue("Peak active bitmaps must remain <= 3", surface.loupeHdSegmentedPeakActiveBitmapsForTest <= 3)
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
        }
    }

    @Test
    fun hybridSmudgeBaseWithPostSmudgeWatercolorAndEraser_reusesBuffersZeroChurn() {
        val w = 600
        val h = 800
        val surface = createSurface(w, h)
        val strokes = listOf(
            makeStroke("wc_pre", BrushTool.WATERCOLOR, 0xFF1A7AE8L, 0.25f, 0.50f, 0.75f, 0.50f, baseSize = 54f),
            makeStroke("smudge_mid", BrushTool.SMUDGE, 0xFF000000L, 0.40f, 0.50f, 0.60f, 0.50f, baseSize = 32f),
            makeStroke("wc_post", BrushTool.WATERCOLOR, 0xFFE63946L, 0.30f, 0.50f, 0.70f, 0.50f, baseSize = 42f),
            makeStroke("pen_post", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 0.30f, 0.50f, 0.70f, 0.50f, baseSize = 12f),
            makeStroke("er_post", BrushTool.ERASER, 0xFFFFFFFFL, 0.50f, 0.42f, 0.50f, 0.58f, baseSize = 36f)
        )
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        try {
            pushState(surface, strokes = strokes, loupeActive = true, loupeMagnification = 3.0f)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 3.0f)
            )

            // Warmup frame
            surface.draw(frameCanvas)
            assertEquals("HYBRID_SMUDGE_BASE", surface.lastLoupeHdSmudgeReplayModeForTest)
            assertTrue("Peak active bitmaps must be <= 3", surface.loupeHdSegmentedPeakActiveBitmapsForTest <= 3)

            val allocAfterWarmup = surface.loupeHdSegmentedAllocatedBitmapsForTest
            val recycleAfterWarmup = surface.loupeHdSegmentedRecycledBitmapsForTest

            // Draw 15 consecutive frames on HYBRID_SMUDGE_BASE with post-smudge watercolor + eraser
            repeat(15) { idx ->
                surface.setLoupeStateForTest(
                    CanvasZoomMath.LoupeState(
                        active = true,
                        centerXNorm = 0.48f + (idx % 5) * 0.01f,
                        centerYNorm = 0.50f,
                        magnification = 3.0f
                    )
                )
                surface.draw(frameCanvas)
            }

            assertEquals(
                "Zero new offscreen Bitmap allocations allowed on HYBRID_SMUDGE_BASE multi-frame draws",
                0,
                surface.loupeHdSegmentedAllocatedBitmapsForTest - allocAfterWarmup
            )
            assertEquals(
                "Zero offscreen Bitmap recycles allowed on HYBRID_SMUDGE_BASE multi-frame draws",
                0,
                surface.loupeHdSegmentedRecycledBitmapsForTest - recycleAfterWarmup
            )
            assertTrue("Peak active bitmaps must remain <= 3", surface.loupeHdSegmentedPeakActiveBitmapsForTest <= 3)
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
        }
    }

    @Test
    fun fastPathMarkerWithoutEraser_allocatesZeroOffscreenBitmaps() {
        val w = 600
        val h = 800
        val surface = createSurface(w, h)
        val strokes = listOf(
            makeStroke("mk_1", BrushTool.MARKER, 0xFF1A7AE8L, 0.30f, 0.50f, 0.70f, 0.50f, baseSize = 28f, steps = 6),
            makeStroke("pen_1", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, 0.30f, 0.52f, 0.70f, 0.52f, baseSize = 10f, steps = 6)
        )
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        try {
            pushState(surface, strokes = strokes, loupeActive = true, loupeMagnification = 3.0f)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 3.0f)
            )
            surface.draw(frameCanvas)

            assertTrue(surface.lastLoupeRenderUsedHdVectorForTest)
            assertFalse("Short marker+pen strokes without live stroke should use direct fast path", surface.lastLoupeHdUsedCacheBitmapForTest)
            assertEquals("Direct fast path without eraser must allocate 0 offscreen bitmaps", 0, surface.loupeHdSegmentedAllocatedBitmapsForTest)
            assertEquals(0, surface.getLoupeHdSegmentedActiveBitmapCountForTest())
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
        }
    }

    @Test
    fun cacheKeyInvalidatesOnPaperTemplateBackgroundAndPhotoChanges_reusingExistingBuffers() {
        val w = 600
        val h = 800
        val surface = createSurface(w, h)
        val strokes = listOf(
            makeStroke("wc_key", BrushTool.WATERCOLOR, 0xFF1A7AE8L, 0.25f, 0.45f, 0.75f, 0.45f, baseSize = 48f)
        )
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        // Create a small solid green temp photo file for collage photo invalidation test
        val photoFile = File.createTempFile("loupe_cache_photo", ".png")
        val photoBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        Canvas(photoBmp).drawColor(Color.rgb(40, 200, 80))
        FileOutputStream(photoFile).use { fos -> photoBmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
        photoBmp.recycle()

        try {
            pushState(
                surface,
                strokes = strokes,
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = 0xFFFFF4D6L
            )
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.45f, magnification = 3.0f)
            )
            surface.draw(frameCanvas)
            assertEquals(1, surface.totalLoupeHdCacheRebuildsForTest)
            val allocAfterWarmup = surface.loupeHdSegmentedAllocatedBitmapsForTest

            // Identical frame must hit cache
            surface.draw(frameCanvas)
            assertEquals(1, surface.totalLoupeHdCacheRebuildsForTest)

            // Changing pageBackgroundArgb must invalidate cache and rebuild in-place
            pushState(
                surface,
                strokes = strokes,
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = 0xFFD6F4FFL
            )
            surface.draw(frameCanvas)
            assertEquals("Changing pageBackgroundArgb must invalidate LoupeHdCacheKey", 2, surface.totalLoupeHdCacheRebuildsForTest)

            // Changing paperTemplate must invalidate cache and rebuild in-place
            pushState(
                surface,
                strokes = strokes,
                template = PaperTemplate.SQUARE_GRID,
                pageBackgroundArgb = 0xFFD6F4FFL
            )
            surface.draw(frameCanvas)
            assertEquals("Changing paperTemplate must invalidate LoupeHdCacheKey", 3, surface.totalLoupeHdCacheRebuildsForTest)

            // Adding a visible collage photo must invalidate cache and rebuild in-place
            val photoItem = CollagePhotoItem(
                id = "photo_1",
                filePath = photoFile.absolutePath,
                centerX = 0.50f,
                centerY = 0.45f,
                widthNorm = 0.35f,
                aspectRatio = 1f,
                rotationDeg = 0f
            )
            pushState(
                surface,
                strokes = strokes,
                photos = listOf(photoItem),
                template = PaperTemplate.SQUARE_GRID,
                pageBackgroundArgb = 0xFFD6F4FFL
            )
            surface.draw(frameCanvas)
            assertEquals("Adding visible collage photo must invalidate LoupeHdCacheKey", 4, surface.totalLoupeHdCacheRebuildsForTest)

            assertEquals(
                "All cache invalidations at constant loupe size must reuse buffers with 0 new allocations",
                0,
                surface.loupeHdSegmentedAllocatedBitmapsForTest - allocAfterWarmup
            )
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun clearLoupeHdDryInkCache_onCloseAndDetach_recyclesAndNullsAllThreeBuffers() {
        val w = 600
        val h = 800
        val surface = createSurface(w, h)
        val strokes = listOf(
            makeStroke("wc_life", BrushTool.WATERCOLOR, 0xFF1A7AE8L, 0.25f, 0.50f, 0.75f, 0.50f, baseSize = 48f),
            makeStroke("er_life", BrushTool.ERASER, 0xFFFFFFFFL, 0.50f, 0.42f, 0.50f, 0.58f, baseSize = 36f)
        )
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        try {
            pushState(surface, strokes = strokes, loupeActive = true, loupeMagnification = 3.0f)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 3.0f)
            )
            surface.draw(frameCanvas)
            assertEquals("All 3 buffers should be active before closing loupe", 3, surface.getLoupeHdSegmentedActiveBitmapCountForTest())

            // 1. Closing loupe calls clearLoupeHdDryInkCache()
            pushState(surface, strokes = strokes, loupeActive = false, loupeMagnification = 3.0f)
            assertEquals("Closing loupe must release all segmented buffers", 0, surface.getLoupeHdSegmentedActiveBitmapCountForTest())
            assertNull(getPrivateField(surface, "loupeHdSegmentScratchBitmap"))
            assertNull(getPrivateField(surface, "loupeHdCompositeBitmap"))
            assertNull(getPrivateField(surface, "loupeHdBackdropBitmap"))
            assertEquals(
                "Every allocated buffer must be recycled on loupe close",
                surface.loupeHdSegmentedAllocatedBitmapsForTest,
                surface.loupeHdSegmentedRecycledBitmapsForTest
            )

            // 2. Re-open loupe, allocate all 3 buffers again, then detach view
            pushState(surface, strokes = strokes, loupeActive = true, loupeMagnification = 3.0f)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 3.0f)
            )
            surface.draw(frameCanvas)
            assertEquals(3, surface.getLoupeHdSegmentedActiveBitmapCountForTest())

            detachSurface(surface)
            assertEquals("onDetachedFromWindow must release all segmented buffers", 0, surface.getLoupeHdSegmentedActiveBitmapCountForTest())
            assertNull(getPrivateField(surface, "loupeHdSegmentScratchBitmap"))
            assertNull(getPrivateField(surface, "loupeHdCompositeBitmap"))
            assertNull(getPrivateField(surface, "loupeHdBackdropBitmap"))
            assertEquals(
                "Every allocated buffer must be recycled on detach",
                surface.loupeHdSegmentedAllocatedBitmapsForTest,
                surface.loupeHdSegmentedRecycledBitmapsForTest
            )
        } finally {
            frameBmp.recycle()
        }
    }
}
