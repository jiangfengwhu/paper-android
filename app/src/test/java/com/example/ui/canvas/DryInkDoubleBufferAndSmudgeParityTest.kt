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
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.engine.StrokeRenderer
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DryInkDoubleBufferAndSmudgeParityTest {

    private fun horizontalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        yNorm: Float,
        xStart: Float = 0.15f,
        xEnd: Float = 0.85f,
        baseSize: Float = tool.defaultSize,
        isSoftEraser: Boolean = false,
        steps: Int = 18
    ): CanvasStroke {
        val pts = List(steps) { i ->
            val t = i.toFloat() / (steps - 1).coerceAtLeast(1)
            StrokePoint(
                x = xStart + (xEnd - xStart) * t,
                y = yNorm,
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

    private fun verticalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        xNorm: Float,
        yStart: Float = 0.15f,
        yEnd: Float = 0.85f,
        baseSize: Float = tool.defaultSize,
        isSoftEraser: Boolean = false,
        steps: Int = 18
    ): CanvasStroke {
        val pts = List(steps) { i ->
            val t = i.toFloat() / (steps - 1).coerceAtLeast(1)
            StrokePoint(
                x = xNorm,
                y = yStart + (yEnd - yStart) * t,
                pressure = 0.85f,
                timestamp = 2000L + i * 16L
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

    private fun maxChannelDiff(a: Int, b: Int): Int = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b))
    )

    private fun writeSolidPng(color: Int, width: Int = 160, height: Int = 160): File {
        val file = File.createTempFile("double_buffer_photo_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        photos: List<CollagePhotoItem> = emptyList(),
        template: PaperTemplate = PaperTemplate.PURE_WHITE,
        pageBackgroundArgb: Long? = 0xFFF4EBD9L,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        selectedLassoIds: Set<String> = emptySet(),
        eraserSoftness: EraserSoftness = EraserSoftness.HARD
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            template = template,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = 0xFF1A5FB4L,
            eraserSoftness = eraserSoftness,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = false
        )
    }

    private fun detachSurface(view: DrawingSurfaceView) {
        val detach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detach.isAccessible = true
        detach.invoke(view)
    }

    @Test
    fun watercolorFollowedBySmudge_onLightPaper_noMuddyOverlayAndMatchesExport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val warmPaper = 0xFFF4EBD9L

        val wc = horizontalStroke(
            id = "wc_base",
            tool = BrushTool.WATERCOLOR,
            colorArgb = 0xFF1E88E5L,
            yNorm = 0.42f,
            xStart = 0.15f,
            xEnd = 0.85f,
            baseSize = 64f
        )
        val smudge = verticalStroke(
            id = "smudge_wc",
            tool = BrushTool.SMUDGE,
            colorArgb = 0xFF000000L,
            xNorm = 0.50f,
            yStart = 0.36f,
            yEnd = 0.74f,
            baseSize = 44f
        )
        val strokes = listOf(wc, smudge)

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        syncState(surface, strokes = strokes, pageBackgroundArgb = warmPaper)

        val canvasFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = strokes, pageBackgroundArgb = warmPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            surface.draw(Canvas(canvasFrame))

            assertTrue(
                "Double-buffer must keep resident blend bitmaps <= 2 (got ${surface.getResidentDryInkBlendBitmapCountForTest()})",
                surface.getResidentDryInkBlendBitmapCountForTest() in 1..2
            )

            // Untouched paper region remains exact warm paper
            val untouchedCanvas = canvasFrame.getPixel((w * 0.12f).toInt(), (h * 0.70f).toInt())
            val untouchedExport = exportBmp.getPixel((w * 0.12f).toInt(), (h * 0.70f).toInt())
            assertEquals(warmPaper.toInt(), untouchedCanvas)
            assertEquals(warmPaper.toInt(), untouchedExport)

            // Watercolor body & smudged feather region must match closely between canvas and export
            val samplePoints = listOf(
                (w * 0.30f).toInt() to (h * 0.42f).toInt(), // pure watercolor
                (w * 0.50f).toInt() to (h * 0.42f).toInt(), // smudge start inside watercolor
                (w * 0.50f).toInt() to (h * 0.55f).toInt(), // smudged transition edge
                (w * 0.50f).toInt() to (h * 0.62f).toInt()  // pushed watercolor pigment onto warm paper
            )
            for ((sx, sy) in samplePoints) {
                val cPx = canvasFrame.getPixel(sx, sy)
                val ePx = exportBmp.getPixel(sx, sy)
                assertTrue(
                    "Canvas and Export must match at ($sx,$sy): diff=${maxChannelDiff(cPx, ePx)}",
                    maxChannelDiff(cPx, ePx) <= 3
                )
            }

            // Verify pigment was smoothly pushed below the original watercolor band with optical multiply tint
            val pushedPx = canvasFrame.getPixel((w * 0.50f).toInt(), (h * 0.50f).toInt())
            val besidePushedPx = canvasFrame.getPixel((w * 0.20f).toInt(), (h * 0.50f).toInt())
            assertTrue(
                "Smudge must push blue watercolor pigment downward into adjacent warm paper (diff=${maxChannelDiff(pushedPx, besidePushedPx)})",
                maxChannelDiff(pushedPx, besidePushedPx) > 12
            )
            assertTrue(
                "Optically multiplied blue smudge on warm paper must darken red more than blue (R=${Color.red(pushedPx)}, B=${Color.blue(pushedPx)})",
                Color.red(pushedPx) < Color.red(warmPaper.toInt()) - 10
            )
        } finally {
            detachSurface(surface)
            canvasFrame.recycle()
            exportBmp.recycle()
        }
    }

    @Test
    fun multiSegmentPenWatercolorAndSmudge_flushesAndSmudgesInPlace_matchesExport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val lightPaper = 0xFFFBF8F0L

        val pen = horizontalStroke("pen_1", BrushTool.FOUNTAIN_PEN, 0xFF1A1A1AL, yNorm = 0.40f, baseSize = 18f)
        val wc = horizontalStroke("wc_1", BrushTool.WATERCOLOR, 0xFF2196F3L, yNorm = 0.46f, baseSize = 56f)
        val smudge = verticalStroke("smudge_1", BrushTool.SMUDGE, 0xFF000000L, xNorm = 0.50f, yStart = 0.34f, yEnd = 0.72f, baseSize = 40f)
        val topPen = horizontalStroke("pen_top", BrushTool.FOUNTAIN_PEN, 0xFFD32F2FL, yNorm = 0.58f, xStart = 0.30f, xEnd = 0.70f, baseSize = 16f)
        val strokes = listOf(pen, wc, smudge, topPen)

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        syncState(surface, strokes = strokes, pageBackgroundArgb = lightPaper)

        val canvasFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = strokes, pageBackgroundArgb = lightPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            surface.draw(Canvas(canvasFrame))

            // Verify canvas and export match across smudged multi-segment area and top red pen
            val points = listOf(
                (w * 0.50f).toInt() to (h * 0.43f).toInt(), // smudged pen+watercolor
                (w * 0.50f).toInt() to (h * 0.52f).toInt(), // pushed blend below watercolor
                (w * 0.50f).toInt() to (h * 0.58f).toInt()  // red pen drawn after smudge
            )
            for ((sx, sy) in points) {
                val cPx = canvasFrame.getPixel(sx, sy)
                val ePx = exportBmp.getPixel(sx, sy)
                assertTrue(
                    "Multi-segment smudge canvas vs export mismatch at ($sx,$sy): diff=${maxChannelDiff(cPx, ePx)}",
                    maxChannelDiff(cPx, ePx) <= 3
                )
            }

            // Red pen drawn AFTER smudge must remain crisp red on top
            val redPenPx = canvasFrame.getPixel((w * 0.50f).toInt(), (h * 0.58f).toInt())
            assertTrue(
                "Top red pen drawn after smudge must stay strongly red (R=${Color.red(redPenPx)}, B=${Color.blue(redPenPx)})",
                Color.red(redPenPx) > 170 && Color.red(redPenPx) > Color.blue(redPenPx) + 80
            )
        } finally {
            detachSurface(surface)
            canvasFrame.recycle()
            exportBmp.recycle()
        }
    }

    @Test
    fun fourteenPlusAlternatingPenAndWatercolorStrokes_zeroZOrderInversion_matchesExport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val lightPaper = 0xFFFCF9F2L

        // Build 16 alternating strokes (well above the old MAX_DRY_INK_BLEND_SEGMENTS = 8 cap)
        val strokes = mutableListOf<CanvasStroke>()
        for (i in 0 until 12) {
            if (i % 2 == 0) {
                strokes += horizontalStroke(
                    id = "alt_pen_$i",
                    tool = BrushTool.FOUNTAIN_PEN,
                    colorArgb = 0xFF222222L,
                    yNorm = 0.25f + (i / 2) * 0.08f,
                    baseSize = 14f
                )
            } else {
                strokes += horizontalStroke(
                    id = "alt_wc_$i",
                    tool = BrushTool.WATERCOLOR,
                    colorArgb = 0xFF1976D2L,
                    yNorm = 0.27f + (i / 2) * 0.08f,
                    baseSize = 42f
                )
            }
        }
        // Stroke #12: black pen at y=0.50
        strokes += horizontalStroke("late_black_pen", BrushTool.FOUNTAIN_PEN, 0xFF111111L, yNorm = 0.50f, baseSize = 22f)
        // Stroke #13: dark blue watercolor at x=0.50 covering y=0.30..0.75
        strokes += verticalStroke("late_dark_wc", BrushTool.WATERCOLOR, 0xFF0D47A1L, xNorm = 0.50f, yStart = 0.25f, yEnd = 0.80f, baseSize = 64f)
        // Stroke #14: bright red opaque fountain pen on TOP of dark blue watercolor at (0.50, 0.50)
        strokes += horizontalStroke("late_red_pen_top", BrushTool.FOUNTAIN_PEN, 0xFFE53935L, yNorm = 0.50f, xStart = 0.25f, xEnd = 0.75f, baseSize = 28f)
        // Stroke #15: yellow marker on top at y=0.68
        strokes += horizontalStroke("late_yellow_marker", BrushTool.MARKER, 0xFFFFEB3BL, yNorm = 0.68f, xStart = 0.25f, xEnd = 0.75f, baseSize = 44f)

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        syncState(surface, strokes = strokes, pageBackgroundArgb = lightPaper)

        val canvasFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = strokes, pageBackgroundArgb = lightPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            surface.draw(Canvas(canvasFrame))

            assertTrue(
                "16 alternating strokes must still use <= 2 resident dry-ink blend bitmaps (got ${surface.getResidentDryInkBlendBitmapCountForTest()})",
                surface.getResidentDryInkBlendBitmapCountForTest() in 1..2
            )

            // Critical Z-order check at (0.50, 0.50): stroke #14 bright red pen MUST be on top of stroke #13 dark blue watercolor
            val centerCanvas = canvasFrame.getPixel(w / 2, h / 2)
            val centerExport = exportBmp.getPixel(w / 2, h / 2)
            assertTrue(
                "Stroke #14 red pen must sit on top of stroke #13 dark blue watercolor without Z-order inversion (R=${Color.red(centerCanvas)}, B=${Color.blue(centerCanvas)})",
                Color.red(centerCanvas) > 190 && Color.red(centerCanvas) > Color.blue(centerCanvas) + 100
            )
            assertTrue(
                "Canvas and Export Z-order at center intersection must match (diff=${maxChannelDiff(centerCanvas, centerExport)})",
                maxChannelDiff(centerCanvas, centerExport) <= 3
            )

            // Check intersection of dark blue watercolor #13 and yellow marker #15 at (0.50, 0.68)
            val markerIntersectCanvas = canvasFrame.getPixel(w / 2, (h * 0.68f).toInt())
            val markerIntersectExport = exportBmp.getPixel(w / 2, (h * 0.68f).toInt())
            assertTrue(
                "Canvas and Export at late marker+watercolor intersection must match (diff=${maxChannelDiff(markerIntersectCanvas, markerIntersectExport)})",
                maxChannelDiff(markerIntersectCanvas, markerIntersectExport) <= 3
            )
        } finally {
            detachSurface(surface)
            canvasFrame.recycle()
            exportBmp.recycle()
        }
    }

    @Test
    fun paperSwitchLiveEraserUndoRedoAndLassoHide_rebuildDoubleBufferCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val photoColor = Color.rgb(68, 152, 204)
        val photoFile = writeSolidPng(photoColor)
        val photoItem = CollagePhotoItem(
            id = "bg_photo",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.65f,
            aspectRatio = 1.0f
        )

        val pen = horizontalStroke("s_pen", BrushTool.FOUNTAIN_PEN, 0xFF1A1A1AL, yNorm = 0.50f, baseSize = 22f)
        val wc = horizontalStroke("s_wc", BrushTool.WATERCOLOR, 0xFFD81B60L, yNorm = 0.50f, baseSize = 56f)
        val topPen = verticalStroke("s_top_pen", BrushTool.FOUNTAIN_PEN, 0xFF2E7D32L, xNorm = 0.50f, baseSize = 20f)
        val baseStrokes = listOf(pen, wc, topPen)

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        syncState(
            surface,
            strokes = baseStrokes,
            template = PaperTemplate.PURE_WHITE,
            pageBackgroundArgb = 0xFFFFFFFFL
        )

        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            // 1. Initial draw on PURE_WHITE
            surface.draw(Canvas(frame))
            assertEquals(Color.WHITE, frame.getPixel(10, 10))
            val rebuildsAfterInit = surface.totalFlattenedCompositeRebuildsForTest
            assertTrue(rebuildsAfterInit >= 1)

            // 2. Switch paper background color -> flattenedCompositeBitmap must invalidate & rebuild
            val mintPaper = 0xFFDCEFE2L
            syncState(
                surface,
                strokes = baseStrokes,
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = mintPaper
            )
            surface.draw(Canvas(frame))
            assertTrue(
                "Changing paper background color must rebuild flattenedCompositeBitmap",
                surface.totalFlattenedCompositeRebuildsForTest > rebuildsAfterInit
            )
            assertEquals(mintPaper.toInt(), frame.getPixel(10, 10))

            // 3. Live eraser over multi-segment ink restores crisp paper color (not black/transparent hole)
            syncState(
                surface,
                strokes = baseStrokes,
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = mintPaper,
                tool = BrushTool.ERASER,
                eraserSoftness = EraserSoftness.HARD
            )
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, w * 0.45f, h * 0.50f, 0)
            surface.onTouchEvent(down)
            down.recycle()
            val move = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, w * 0.55f, h * 0.50f, 0)
            surface.onTouchEvent(move)
            move.recycle()
            surface.draw(Canvas(frame))

            val liveErasedPx = frame.getPixel(w / 2, h / 2)
            assertEquals("Live eraser must keep opaque alpha", 255, Color.alpha(liveErasedPx))
            assertTrue(
                "Live eraser over flattened double-buffer must restore clean paper color (expected=${mintPaper.toInt()}, actual=$liveErasedPx, diff=${maxChannelDiff(mintPaper.toInt(), liveErasedPx)})",
                maxChannelDiff(mintPaper.toInt(), liveErasedPx) <= 4
            )

            // Cancel/finish live eraser gesture
            val cancel = MotionEvent.obtain(t0, t0 + 48L, MotionEvent.ACTION_CANCEL, w * 0.55f, h * 0.50f, 0)
            surface.onTouchEvent(cancel)
            cancel.recycle()

            // 4. Dry eraser with collage photo underneath restores photo color cleanly
            val dryEraser = verticalStroke("s_dry_er", BrushTool.ERASER, 0xFFFFFFFFL, xNorm = 0.50f, baseSize = 44f, isSoftEraser = false)
            syncState(
                surface,
                strokes = baseStrokes + dryEraser,
                photos = listOf(photoItem),
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = mintPaper
            )
            // Wait deterministically for async photo decode to deliver into photoBitmapCache
            val deadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < deadline && !surface.getCachedPhotoBitmapsForTest().containsKey(photoFile.absolutePath)) {
                Thread.sleep(20L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            surface.draw(Canvas(frame))
            val dryErasedOverPhoto = frame.getPixel(w / 2, h / 2)
            assertTrue(
                "Dry eraser over photo+watercolor must restore photo color (expected=$photoColor, actual=$dryErasedOverPhoto, diff=${maxChannelDiff(photoColor, dryErasedOverPhoto)})",
                maxChannelDiff(photoColor, dryErasedOverPhoto) <= 6
            )

            // 5. Undo dry eraser & redo: center switches back to green top pen and back to restored photo
            syncState(
                surface,
                strokes = baseStrokes,
                photos = listOf(photoItem),
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = mintPaper
            )
            surface.draw(Canvas(frame))
            val afterUndoPx = frame.getPixel(w / 2, h / 2)
            assertTrue(
                "Undo of eraser must restore green top pen (diff from photo=${maxChannelDiff(photoColor, afterUndoPx)})",
                maxChannelDiff(photoColor, afterUndoPx) > 30
            )

            // 6. Lasso hide of topPen during drag hides it cleanly, then restore brings it back
            syncState(
                surface,
                strokes = baseStrokes,
                photos = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                pageBackgroundArgb = mintPaper,
                tool = BrushTool.CUT_LASSO,
                selectedLassoIds = setOf(topPen.id)
            )
            surface.draw(Canvas(frame))
            val beforeHidePx = frame.getPixel(w / 2, (h * 0.25f).toInt())
            assertTrue("Green top pen should be visible at (0.5, 0.25) before lasso drag", maxChannelDiff(mintPaper.toInt(), beforeHidePx) > 25)

            val lassoDown = MotionEvent.obtain(t0 + 100L, t0 + 100L, MotionEvent.ACTION_DOWN, w * 0.50f, h * 0.25f, 0)
            surface.onTouchEvent(lassoDown)
            lassoDown.recycle()
            // Move the lifted lasso cutout right so the original position exposes the underlying double-buffer directly
            val lassoMove = MotionEvent.obtain(t0 + 100L, t0 + 120L, MotionEvent.ACTION_MOVE, w * 0.78f, h * 0.25f, 0)
            surface.onTouchEvent(lassoMove)
            lassoMove.recycle()
            surface.draw(Canvas(frame))
            val duringHidePx = frame.getPixel(w / 2, (h * 0.25f).toInt())
            assertEquals(
                "Hidden lasso stroke must not leave ghost pixels in double-buffer",
                mintPaper.toInt(),
                duringHidePx
            )

            // Cancel drag so stroke restores at original position
            val lassoCancel = MotionEvent.obtain(t0 + 100L, t0 + 140L, MotionEvent.ACTION_CANCEL, w * 0.78f, h * 0.25f, 0)
            surface.onTouchEvent(lassoCancel)
            lassoCancel.recycle()
            surface.draw(Canvas(frame))
            val afterRestorePx = frame.getPixel(w / 2, (h * 0.25f).toInt())
            assertTrue("Restored lasso stroke must reappear cleanly", maxChannelDiff(mintPaper.toInt(), afterRestorePx) > 25)
        } finally {
            detachSurface(surface)
            frame.recycle()
        }
    }

    @Test
    fun highRes2048Canvas_16AlternatingStrokes_keepsResidentBlendBitmapsAtMost2Within32MiBBudget() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dim = 2048
        val strokes = List(16) { i ->
            if (i % 2 == 0) {
                horizontalStroke("hr_pen_$i", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, yNorm = 0.20f + (i % 8) * 0.08f, baseSize = 14f, steps = 8)
            } else {
                horizontalStroke("hr_wc_$i", BrushTool.WATERCOLOR, 0xFF1E88E5L, yNorm = 0.22f + (i % 8) * 0.08f, baseSize = 48f, steps = 8)
            }
        }

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, dim, dim)
        syncState(surface, strokes = strokes, pageBackgroundArgb = 0xFFFBF8F0L)

        val screenBmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
        try {
            surface.draw(Canvas(screenBmp))

            val residentCount = surface.getResidentDryInkBlendBitmapCountForTest()
            val residentBytes = surface.getResidentDryInkBlendBitmapBytesForTest()
            assertTrue("2048px canvas must keep resident dry-ink blend bitmaps <= 2 (got $residentCount)", residentCount in 1..2)
            assertTrue(
                "2048px resident dry-ink blend bytes must stay <= 32 MiB (got $residentBytes)",
                residentBytes <= DrawingSurfaceView.MAX_DRY_INK_BLEND_SEGMENT_BYTES
            )
            assertTrue(
                "Checkpoint bytes must stay <= 32 MiB (got ${surface.getDryInkCheckpointTotalBytesForTest()})",
                surface.getDryInkCheckpointTotalBytesForTest() <= DrawingSurfaceView.MAX_CHECKPOINT_BYTES
            )

            detachSurface(surface)
            assertEquals("Resident blend bitmap count must drop to 0 on detach", 0, surface.getResidentDryInkBlendBitmapCountForTest())
        } finally {
            screenBmp.recycle()
        }
    }

    @Test
    fun transparentPngExport_withWatercolorAndSmudge_preservesAlphaAndFallback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 240
        val h = 200
        val wc = horizontalStroke("tr_wc", BrushTool.WATERCOLOR, 0xFF1E88E5L, yNorm = 0.45f, baseSize = 64f)
        val smudge = verticalStroke("tr_smudge", BrushTool.SMUDGE, 0xFF000000L, xNorm = 0.50f, yStart = 0.42f, yEnd = 0.68f, baseSize = 52f)
        val strokes = listOf(wc, smudge)

        assertEquals(
            false,
            StrokeRenderer.shouldUseOpticalMultiplySegments(
                strokes = strokes,
                paperBaseColorArgb = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE, null),
                transparentBackground = true
            )
        )

        val transparentBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = strokes, pageBackgroundArgb = 0xFFFFFFFFL),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = w,
            height = h
        )
        try {
            assertEquals("Untouched transparent PNG corner must have alpha 0", 0, Color.alpha(transparentBmp.getPixel(8, 8)))
            assertTrue("Watercolor stroke must remain visible on transparent PNG", Color.alpha(transparentBmp.getPixel(w / 2, (h * 0.45f).toInt())) > 60)
            val tailAlpha = Color.alpha(transparentBmp.getPixel(w / 2, (h * 0.52f).toInt()))
            val besideTailAlpha = Color.alpha(transparentBmp.getPixel((w * 0.20f).toInt(), (h * 0.52f).toInt()))
            assertTrue(
                "Smudged watercolor tail must push visible pigment beyond original edge on transparent PNG (tailAlpha=$tailAlpha, beside=$besideTailAlpha)",
                tailAlpha > besideTailAlpha + 10
            )
        } finally {
            transparentBmp.recycle()
        }
    }

    @Test
    fun opticalModeLassoSmudge_compositesDoubleBufferAsSmudgeSource_withoutBlankOrWrongColor() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240
        val warmPaper = 0xFFF4EBD9L

        val pen = horizontalStroke("lasso_pen", BrushTool.FOUNTAIN_PEN, 0xFF1F1C19L, yNorm = 0.35f, baseSize = 18f)
        val wc = horizontalStroke("lasso_wc", BrushTool.WATERCOLOR, 0xFF1E88E5L, yNorm = 0.45f, baseSize = 60f)
        val smudge = verticalStroke("lasso_smudge", BrushTool.SMUDGE, 0xFF000000L, xNorm = 0.50f, yStart = 0.38f, yEnd = 0.72f, baseSize = 44f)
        val strokes = listOf(pen, wc, smudge)

        val surface = DrawingSurfaceView(context)
        surface.layout(0, 0, w, h)
        syncState(
            surface,
            strokes = strokes,
            pageBackgroundArgb = warmPaper,
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = setOf(smudge.id)
        )

        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            // 1. Initial draw in optical mode -> dryInkBitmap is unsynced (blank)
            surface.draw(Canvas(frame))
            assertEquals(0, surface.totalDryInkBitmapStrokesRenderedForTest)

            // 2. Start dragging the selected smudge stroke -> triggers prepareLassoSmudgeSourceBitmap
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, w * 0.50f, h * 0.50f, 0)
            surface.onTouchEvent(down)
            down.recycle()
            val move = MotionEvent.obtain(t0, t0 + 24L, MotionEvent.ACTION_MOVE, w * 0.56f, h * 0.50f, 0)
            surface.onTouchEvent(move)
            move.recycle()
            surface.draw(Canvas(frame))

            assertTrue(
                "Lasso drag with smudge stroke must prepare smudge source bitmap",
                surface.totalLassoSmudgeSourcePreparesForTest >= 1
            )
            val smudgeSrc = surface.getLassoSmudgeSourceBitmapForTest()
            assertTrue("Lasso smudge source bitmap must be allocated", smudgeSrc != null && !smudgeSrc.isRecycled)

            // Untouched paper pixel in smudge source must be warm paper (from flattenedCompositeBitmap), not transparent
            val srcPaperPx = smudgeSrc!!.getPixel((w * 0.10f).toInt(), (h * 0.85f).toInt())
            assertEquals("Smudge source must have opaque backdrop from double-buffer", 255, Color.alpha(srcPaperPx))
            assertEquals("Smudge source paper region must match warm paper", warmPaper.toInt(), srcPaperPx)

            // Watercolor band in smudge source (away from smudge path) must contain optically multiplied blue pigment
            val srcWcPx = smudgeSrc.getPixel((w * 0.30f).toInt(), (h * 0.45f).toInt())
            assertTrue(
                "Smudge source must contain optically composited watercolor pigment (diff from paper=${maxChannelDiff(warmPaper.toInt(), srcWcPx)})",
                maxChannelDiff(warmPaper.toInt(), srcWcPx) > 25
            )
            assertTrue(
                "Optically multiplied blue watercolor in smudge source must darken red channel more than blue (R=${Color.red(srcWcPx)}, B=${Color.blue(srcWcPx)})",
                Color.red(warmPaper.toInt()) - Color.red(srcWcPx) > (Color.blue(warmPaper.toInt()) - Color.blue(srcWcPx)) + 20
            )

            // Lifted snapshot must render visible smudged pigment pushed downward into the warm paper area
            val liftedFramePx = frame.getPixel((w * 0.56f).toInt(), (h * 0.62f).toInt())
            assertTrue(
                "Dragged lasso smudge cutout must carry visible smudged pigment instead of blank/black (px=${Integer.toHexString(liftedFramePx)})",
                Color.alpha(liftedFramePx) == 255 && maxChannelDiff(warmPaper.toInt(), liftedFramePx) > 10
            )
        } finally {
            detachSurface(surface)
            frame.recycle()
        }
    }

    @Test
    fun liveSmudgeLiftUpParity_normalDryInkAndOpticalMultiplyFlattenedModes_zeroJumpAndMatchesReplay() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 240

        fun verifyLiveToCommitParity(
            modeLabel: String,
            initialStrokes: List<CanvasStroke>,
            pageBackgroundArgb: Long,
            grainEnabled: Boolean
        ) {
            val surface = DrawingSurfaceView(context)
            surface.layout(0, 0, w, h)
            var committedStroke: CanvasStroke? = null
            surface.onStrokeCompleted = { stroke -> committedStroke = stroke }

            surface.updateState(
                strokes = initialStrokes,
                photos = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = grainEnabled,
                spreadGutter = false,
                pageBackgroundArgb = pageBackgroundArgb,
                tool = BrushTool.SMUDGE,
                colorArgb = 0xFF000000L,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )

            val liveFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val committedFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                // Warm up initial dry-ink buffer
                surface.draw(Canvas(liveFrame))

                val t0 = SystemClock.uptimeMillis()
                val startX = w * 0.50f
                val startY = h * 0.30f
                val endY = h * 0.68f
                val steps = 12
                val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, startX, startY, 0)
                surface.onTouchEvent(down)
                down.recycle()
                surface.draw(Canvas(liveFrame))

                for (s in 1..steps) {
                    val t = s.toFloat() / steps
                    val py = startY + (endY - startY) * t
                    val move = MotionEvent.obtain(t0, t0 + s * 16L, MotionEvent.ACTION_MOVE, startX, py, 0)
                    surface.onTouchEvent(move)
                    move.recycle()
                    surface.draw(Canvas(liveFrame))
                }

                // Release to commit stroke (last move point == up point)
                val up = MotionEvent.obtain(t0, t0 + (steps + 1) * 16L, MotionEvent.ACTION_UP, startX, endY, 0)
                surface.onTouchEvent(up)
                up.recycle()

                val committed = committedStroke
                assertTrue("$modeLabel: live smudge must commit a stroke", committed != null)

                surface.updateState(
                    strokes = initialStrokes + committed!!,
                    photos = emptyList(),
                    template = PaperTemplate.PURE_WHITE,
                    grainEnabled = grainEnabled,
                    spreadGutter = false,
                    pageBackgroundArgb = pageBackgroundArgb,
                    tool = BrushTool.SMUDGE,
                    colorArgb = 0xFF000000L,
                    eraserSoftness = EraserSoftness.HARD,
                    palmRejection = false,
                    rewindEnabled = true,
                    smartShape = false,
                    barrelEraser = true,
                    preset = StylusPreset.STANDARD,
                    selectedLassoIds = emptySet(),
                    eyedropperActive = false
                )
                surface.draw(Canvas(committedFrame))

                // Sample along the smudged trajectory (well inside finalized segments) for zero lift-up jump
                var maxDiff = 0
                val sx = (w * 0.50f).toInt()
                for (sy in (h * 0.36f).toInt()..(h * 0.58f).toInt() step 2) {
                    val lPx = liveFrame.getPixel(sx, sy)
                    val cPx = committedFrame.getPixel(sx, sy)
                    val d = maxChannelDiff(lPx, cPx)
                    if (d > maxDiff) maxDiff = d
                }
                assertTrue(
                    "$modeLabel: live smudge workspace must match committed dry-ink replay with zero jump (maxDiff=$maxDiff)",
                    maxDiff <= 4
                )
            } finally {
                detachSurface(surface)
                liveFrame.recycle()
                committedFrame.recycle()
            }
        }

        // 1. Normal dry-ink mode (no optical-multiply watercolor, paperGrainEnabled = true)
        verifyLiveToCommitParity(
            modeLabel = "NormalDryInk",
            initialStrokes = listOf(
                horizontalStroke("norm_red", BrushTool.FOUNTAIN_PEN, 0xFFDC281EL, yNorm = 0.42f, baseSize = 36f),
                horizontalStroke("norm_blue", BrushTool.FOUNTAIN_PEN, 0xFF1E6ED2L, yNorm = 0.52f, baseSize = 36f)
            ),
            pageBackgroundArgb = 0xFFFBF8F0L,
            grainEnabled = true
        )

        // 2. Optical-multiply flattened composite mode (pen + watercolor on light paper, paperGrainEnabled = true)
        verifyLiveToCommitParity(
            modeLabel = "OpticalMultiplyFlattened",
            initialStrokes = listOf(
                horizontalStroke("opt_pen", BrushTool.FOUNTAIN_PEN, 0xFF222222L, yNorm = 0.40f, baseSize = 18f),
                horizontalStroke("opt_wc", BrushTool.WATERCOLOR, 0xFF1E88E5L, yNorm = 0.48f, baseSize = 58f)
            ),
            pageBackgroundArgb = 0xFFF4EBD9L,
            grainEnabled = true
        )
    }
}
