package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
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
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoupeSmudgeOverdrawAndSamplingTest {

    private fun makeStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        xStart: Float,
        yStart: Float,
        xEnd: Float,
        yEnd: Float,
        baseSize: Float = tool.defaultSize,
        steps: Int = 14,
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
        grainEnabled: Boolean = false,
        pageBackgroundArgb: Long? = 0xFFFFF4D6L,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        colorArgb: Long = 0xFF1A7AE8L,
        eraserSoftness: EraserSoftness = EraserSoftness.HARD,
        selectedLassoIds: Set<String> = emptySet(),
        loupeActive: Boolean = false,
        loupeMagnification: Float = 4.0f
    ) {
        surface.updateState(
            strokes = strokes,
            photos = photos,
            template = template,
            grainEnabled = grainEnabled,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = colorArgb,
            eraserSoftness = eraserSoftness,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = false,
            loupeActive = loupeActive,
            loupeMagnification = loupeMagnification
        )
    }

    private fun writeSolidPng(color: Int, width: Int = 160, height: Int = 160): File {
        val file = File.createTempFile("loupe_smudge_photo_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun maxChannelDiff(a: Int, b: Int): Int = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b))
    )

    private fun detachSurface(surface: DrawingSurfaceView) {
        val detach = View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detach.isAccessible = true
        detach.invoke(surface)
    }

    private fun setPrivateBooleanField(surface: DrawingSurfaceView, name: String, value: Boolean) {
        val field = DrawingSurfaceView::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.setBoolean(surface, value)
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
    fun postSmudgeWatercolorMarkerAndPen_onLightPaper_matchesMainCanvasWithoutDoubleOverdraw() {
        val w = 600
        val h = 800
        val warmPaper = 0xFFFFF4D6L
        val surface = createSurface(w, h)

        val strokes = listOf(
            // Base ink + smudge
            makeStroke("wc_base", BrushTool.WATERCOLOR, 0xFF1E88E5L, 0.25f, 0.40f, 0.75f, 0.40f, baseSize = 54f),
            makeStroke("smudge_1", BrushTool.SMUDGE, 0xFF000000L, 0.48f, 0.36f, 0.48f, 0.56f, baseSize = 44f),
            // Post-smudge translucent watercolor, marker, and opaque pen
            makeStroke("wc_post", BrushTool.WATERCOLOR, 0xFFE53935L, 0.25f, 0.50f, 0.75f, 0.50f, baseSize = 56f),
            makeStroke("marker_post", BrushTool.MARKER, 0xFF2E7D32L, 0.25f, 0.58f, 0.75f, 0.58f, baseSize = 50f),
            makeStroke("pen_post", BrushTool.FOUNTAIN_PEN, 0xFF263238L, 0.25f, 0.64f, 0.75f, 0.64f, baseSize = 18f)
        )

        val mainBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val loupeBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            // Render main canvas without loupe
            pushState(surface, strokes = strokes, pageBackgroundArgb = warmPaper, loupeActive = false)
            surface.draw(Canvas(mainBmp))

            // Helper to sample loupe pixel at a target canvas point (offsetting focus slightly to avoid center reticle)
            val mag = 4.0f
            fun assertLoupeMatchesMainAt(label: String, canvasXNorm: Float, canvasYNorm: Float, maxTolerance: Int) {
                val focusXNorm = canvasXNorm
                val focusYNorm = canvasYNorm - (24f / mag) / h.toFloat()
                pushState(surface, strokes = strokes, pageBackgroundArgb = warmPaper, loupeActive = true, loupeMagnification = mag)
                surface.setLoupeStateForTest(
                    CanvasZoomMath.LoupeState(
                        active = true,
                        centerXNorm = focusXNorm,
                        centerYNorm = focusYNorm,
                        magnification = mag
                    )
                )
                loupeBmp.eraseColor(Color.TRANSPARENT)
                surface.draw(Canvas(loupeBmp))

                assertTrue("Expected HD vector loupe active", surface.lastLoupeRenderUsedHdVectorForTest)
                assertEquals("Expected HYBRID_SMUDGE_BASE replay mode", "HYBRID_SMUDGE_BASE", surface.lastLoupeHdSmudgeReplayModeForTest)
                assertNotNull("Truncated smudge base must be allocated when post-smudge strokes exist", surface.getLoupeSmudgeBaseBitmapForTest())

                val mainPx = mainBmp.getPixel((w * canvasXNorm).toInt(), (h * canvasYNorm).toInt())
                val screenX = (w * focusXNorm).toInt()
                val screenY = (h * focusYNorm + 24f).toInt()
                val loupePx = loupeBmp.getPixel(screenX, screenY)
                val diff = maxChannelDiff(mainPx, loupePx)
                assertTrue(
                    "$label: loupe pixel #${Integer.toHexString(loupePx)} must match main canvas #${Integer.toHexString(mainPx)} without double overdraw (diff=$diff, tol=$maxTolerance)",
                    diff <= maxTolerance
                )
            }

            // Post-smudge watercolor (would darken heavily if drawn twice with MULTIPLY)
            assertLoupeMatchesMainAt("post-smudge watercolor", 0.38f, 0.50f, maxTolerance = 8)
            // Post-smudge marker (would darken heavily if drawn twice with MULTIPLY)
            assertLoupeMatchesMainAt("post-smudge marker", 0.38f, 0.58f, maxTolerance = 8)
            // Post-smudge pen
            assertLoupeMatchesMainAt("post-smudge fountain pen", 0.38f, 0.64f, maxTolerance = 10)
        } finally {
            detachSurface(surface)
            mainBmp.recycle()
            loupeBmp.recycle()
        }
    }

    @Test
    fun postSmudgeTranslucentStrokes_onDarkPaperAndNonWatercolorCachedPath_noDoubleOverdraw() {
        val w = 600
        val h = 800
        val darkPaper = 0xFF1E2228L
        val surface = createSurface(w, h)

        // Dark paper disables optical multiply -> exercises non-watercolor HYBRID_SMUDGE_BASE cached path
        val strokes = listOf(
            makeStroke("pen_base", BrushTool.FOUNTAIN_PEN, 0xFFE0E0E0L, 0.25f, 0.42f, 0.75f, 0.42f, baseSize = 22f),
            makeStroke("smudge_dark", BrushTool.SMUDGE, 0xFF000000L, 0.50f, 0.38f, 0.50f, 0.52f, baseSize = 42f),
            // Translucent watercolor/marker on dark paper uses SRC_OVER: double draw would visibly over-brighten!
            makeStroke("marker_post_dark", BrushTool.MARKER, 0xFF42A5F5L, 0.25f, 0.54f, 0.75f, 0.54f, baseSize = 54f)
        )

        val mainBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val loupeBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            pushState(surface, strokes = strokes, pageBackgroundArgb = darkPaper, loupeActive = false)
            surface.draw(Canvas(mainBmp))

            val mag = 4.0f
            val targetXNorm = 0.38f
            val targetYNorm = 0.54f
            val focusYNorm = targetYNorm - (24f / mag) / h.toFloat()

            pushState(surface, strokes = strokes, pageBackgroundArgb = darkPaper, loupeActive = true, loupeMagnification = mag)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = targetXNorm, centerYNorm = focusYNorm, magnification = mag)
            )
            surface.draw(Canvas(loupeBmp))

            assertTrue(surface.lastLoupeRenderUsedHdVectorForTest)
            assertEquals("HYBRID_SMUDGE_BASE", surface.lastLoupeHdSmudgeReplayModeForTest)
            assertTrue("Non-watercolor path with smudge should use HD dry-ink cache", surface.lastLoupeHdUsedCacheBitmapForTest)
            assertNotNull(surface.getLoupeSmudgeBaseBitmapForTest())

            val mainPx = mainBmp.getPixel((w * targetXNorm).toInt(), (h * targetYNorm).toInt())
            val loupePx = loupeBmp.getPixel((w * targetXNorm).toInt(), (h * focusYNorm + 24f).toInt())
            val diff = maxChannelDiff(mainPx, loupePx)
            assertTrue(
                "Dark paper post-smudge marker loupe pixel #${Integer.toHexString(loupePx)} must match main #${Integer.toHexString(mainPx)} (diff=$diff)",
                diff <= 8
            )
        } finally {
            detachSurface(surface)
            mainBmp.recycle()
            loupeBmp.recycle()
        }
    }

    @Test
    fun smudgeAndPhotoPage_loupeDryAndLiveEraser_restoresCleanPaperAndPhotoWithoutInkGhosting() {
        val w = 600
        val h = 800
        val warmPaper = 0xFFFFF4D6L
        val photoColor = Color.rgb(46, 204, 113) // distinct bright green photo
        val photoFile = writeSolidPng(photoColor)
        val photo = CollagePhotoItem(
            id = "photo_clean_restore",
            filePath = photoFile.absolutePath,
            centerX = 0.62f,
            centerY = 0.48f,
            widthNorm = 0.34f,
            aspectRatio = 1f,
            rotationDeg = 0f
        )

        val surface = createSurface(w, h)
        val strokes = listOf(
            // Heavy blue watercolor + smudge across both paper (x=0.35) and photo (x=0.62)
            makeStroke("wc_1", BrushTool.WATERCOLOR, 0xFF1565C0L, 0.20f, 0.48f, 0.80f, 0.48f, baseSize = 68f),
            makeStroke("smudge_1", BrushTool.SMUDGE, 0xFF000000L, 0.25f, 0.48f, 0.75f, 0.48f, baseSize = 52f),
            // Post-smudge red watercolor
            makeStroke("wc_2", BrushTool.WATERCOLOR, 0xFFD32F2FL, 0.20f, 0.48f, 0.80f, 0.48f, baseSize = 56f),
            // Dry eraser over paper (x=0.35) and over photo (x=0.62)
            makeStroke("er_paper", BrushTool.ERASER, 0xFFFFFFFFL, 0.35f, 0.38f, 0.35f, 0.58f, baseSize = 54f),
            makeStroke("er_photo", BrushTool.ERASER, 0xFFFFFFFFL, 0.62f, 0.38f, 0.62f, 0.58f, baseSize = 54f)
        )

        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)
        try {
            val mag = 3.0f
            // 1. Inspect dry-erased band over clean warm paper inside loupe
            pushState(
                surface,
                strokes = strokes,
                photos = listOf(photo),
                pageBackgroundArgb = warmPaper,
                tool = BrushTool.ERASER,
                loupeActive = true,
                loupeMagnification = mag
            )
            awaitAsyncPhotoDecode(surface, photoFile.absolutePath)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.35f, centerYNorm = 0.48f, magnification = mag)
            )
            surface.draw(frameCanvas)
            assertEquals("HYBRID_SMUDGE_BASE", surface.lastLoupeHdSmudgeReplayModeForTest)

            val erasedPaperPx = frameBmp.getPixel((w * 0.35f).toInt(), (h * 0.48f).toInt() + 26)
            assertTrue(
                "Dry eraser over smudged paper in loupe must restore clean warm paper #FFFFF4D6 (got #${Integer.toHexString(erasedPaperPx)})",
                maxChannelDiff(erasedPaperPx, warmPaper.toInt()) <= 10
            )

            // 2. Inspect dry-erased band over collage photo inside loupe
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.62f, centerYNorm = 0.48f, magnification = mag)
            )
            frameBmp.eraseColor(Color.TRANSPARENT)
            surface.draw(frameCanvas)

            val erasedPhotoPx = frameBmp.getPixel((w * 0.62f).toInt(), (h * 0.48f).toInt() + 26)
            assertTrue(
                "Dry eraser over smudged collage photo in loupe must restore clean green photo #${Integer.toHexString(photoColor)} (got #${Integer.toHexString(erasedPhotoPx)})",
                maxChannelDiff(erasedPhotoPx, photoColor) <= 14
            )

            // 3. Live eraser gesture over untouched smudged+watercolor area (x=0.28) inside loupe
            val liveCenterXNorm = 0.28f
            val liveCenterYNorm = 0.48f
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = liveCenterXNorm, centerYNorm = liveCenterYNorm, magnification = mag)
            )
            val cx = w * liveCenterXNorm
            val cy = h * liveCenterYNorm
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, cx, cy - 30f, 0)
            surface.onTouchEvent(down)
            down.recycle()
            for (step in 1..6) {
                val move = MotionEvent.obtain(t0, t0 + step * 16L, MotionEvent.ACTION_MOVE, cx, cy - 30f + step * 12f, 0)
                surface.onTouchEvent(move)
                move.recycle()
            }
            frameBmp.eraseColor(Color.TRANSPARENT)
            surface.draw(frameCanvas)

            val liveErasedPx = frameBmp.getPixel(cx.toInt(), cy.toInt() + 24)
            assertTrue(
                "Live eraser over smudged paper in loupe must restore clean warm paper (got #${Integer.toHexString(liveErasedPx)})",
                maxChannelDiff(liveErasedPx, warmPaper.toInt()) <= 12
            )

            val up = MotionEvent.obtain(t0, t0 + 120L, MotionEvent.ACTION_UP, cx, cy + 42f, 0)
            surface.onTouchEvent(up)
            up.recycle()
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
        }
    }

    @Test
    fun lightPaperDoubleBufferActive_loupeLiveSmudgeAndLiftedDirect_useMixedSmudgeSource() {
        val w = 600
        val h = 800
        val warmPaper = 0xFFFFF4D6L
        val surface = createSurface(w, h)

        // Pen + watercolor on light paper activates flattenedCompositeActive double buffer
        val initialStrokes = listOf(
            makeStroke("pen_bg", BrushTool.FOUNTAIN_PEN, 0xFF1F1F1FL, 0.25f, 0.44f, 0.75f, 0.44f, baseSize = 18f),
            makeStroke("wc_bg", BrushTool.WATERCOLOR, 0xFF1E88E5L, 0.25f, 0.46f, 0.75f, 0.46f, baseSize = 62f)
        )

        var committedStroke: CanvasStroke? = null
        surface.onStrokeCompleted = { stroke -> committedStroke = stroke }

        val liveFrameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val committedFrameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val mag = 3.0f
            pushState(
                surface,
                strokes = initialStrokes,
                pageBackgroundArgb = warmPaper,
                tool = BrushTool.SMUDGE,
                loupeActive = true,
                loupeMagnification = mag
            )
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = mag)
            )
            // Warm up dry ink double buffer
            surface.draw(Canvas(liveFrameBmp))
            assertTrue(
                "Double buffer should be active on light paper with pen + watercolor",
                surface.getResidentDryInkBlendBitmapCountForTest() >= 1
            )

            // Perform a live SMUDGE stroke inside the loupe across the watercolor band onto warm paper
            val cx = w * 0.50f
            val cy = h * 0.50f
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, cx, cy - 55f, 0)
            surface.onTouchEvent(down)
            down.recycle()
            surface.draw(Canvas(liveFrameBmp)) // triggers rebuildFull

            for (step in 1..6) {
                val move = MotionEvent.obtain(t0, t0 + step * 16L, MotionEvent.ACTION_MOVE, cx, cy - 55f + step * 18f, 0)
                surface.onTouchEvent(move)
                move.recycle()
                surface.draw(Canvas(liveFrameBmp)) // triggers appendPoints + drawLiveTailPreview
            }

            assertNotNull(
                "Loupe live smudge must resolve a non-null smudge source bitmap",
                surface.lastLoupeLiveSmudgeSourceBitmapForTest
            )
            assertNotSame(
                "When light-paper watercolor double buffer is active, loupe live smudge must sample the double-buffer mixed source instead of dryInkBitmap",
                surface.getDryInkBitmapForTest(),
                surface.lastLoupeLiveSmudgeSourceBitmapForTest
            )

            val sampleX = cx.toInt()
            val sampleY = (cy + 26f).toInt()
            val liveDragPx = liveFrameBmp.getPixel(sampleX, sampleY)

            // Release finger to commit stroke
            val up = MotionEvent.obtain(t0, t0 + 130L, MotionEvent.ACTION_UP, cx, cy + 53f, 0)
            surface.onTouchEvent(up)
            up.recycle()
            val completed = committedStroke
            assertNotNull("Live smudge gesture must commit a stroke", completed)

            val afterCommitStrokes = initialStrokes + completed!!
            pushState(
                surface,
                strokes = afterCommitStrokes,
                pageBackgroundArgb = warmPaper,
                tool = BrushTool.SMUDGE,
                loupeActive = true,
                loupeMagnification = mag
            )
            surface.draw(Canvas(committedFrameBmp))
            val committedPx = committedFrameBmp.getPixel(sampleX, sampleY)
            val jumpDiff = maxChannelDiff(liveDragPx, committedPx)
            assertTrue(
                "Loupe live smudge drag tail #${Integer.toHexString(liveDragPx)} and committed frame #${Integer.toHexString(committedPx)} must stay consistent without color jump (diff=$jumpDiff)",
                jumpDiff <= 22
            )

            // Also verify drawLiftedStrokesSegmentedDirect uses resolveSmudgeSourceBitmapForWetInk()
            pushState(
                surface,
                strokes = afterCommitStrokes,
                pageBackgroundArgb = warmPaper,
                tool = BrushTool.CUT_LASSO,
                selectedLassoIds = setOf(completed.id),
                loupeActive = false
            )
            val directMethod = DrawingSurfaceView::class.java.getDeclaredMethod(
                "drawLiftedStrokesSegmentedDirect",
                Canvas::class.java,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            directMethod.isAccessible = true
            directMethod.invoke(surface, Canvas(committedFrameBmp), w.toFloat(), h.toFloat(), warmPaper.toInt())

            assertNotNull(
                "drawLiftedStrokesSegmentedDirect must resolve smudge source bitmap",
                surface.lastLiftedDirectSmudgeSourceBitmapForTest
            )
            assertNotSame(
                "drawLiftedStrokesSegmentedDirect must sample mixed double-buffer source instead of dryInkBitmap",
                surface.getDryInkBitmapForTest(),
                surface.lastLiftedDirectSmudgeSourceBitmapForTest
            )
        } finally {
            detachSurface(surface)
            liveFrameBmp.recycle()
            committedFrameBmp.recycle()
        }
    }

    @Test
    fun truncatedSmudgeBase_onDemandAllocationCacheInvalidationAndChronologicalFallback() {
        val w = 600
        val h = 800
        val warmPaper = 0xFFFFF4D6L
        val coolPaper = 0xFFE3F2FDL
        val surface = createSurface(w, h)
        val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBmp)

        val wc1 = makeStroke("wc_1", BrushTool.WATERCOLOR, 0xFF1E88E5L, 0.25f, 0.45f, 0.75f, 0.45f, baseSize = 54f)
        val smudge1 = makeStroke("smudge_1", BrushTool.SMUDGE, 0xFF000000L, 0.50f, 0.40f, 0.50f, 0.55f, baseSize = 42f)
        val penPost = makeStroke("pen_post", BrushTool.FOUNTAIN_PEN, 0xFF212121L, 0.25f, 0.52f, 0.75f, 0.52f, baseSize = 14f)

        try {
            // 1. Regular page without smudge: zero truncated smudge base allocation
            pushState(surface, strokes = listOf(wc1, penPost), pageBackgroundArgb = warmPaper, loupeActive = true, loupeMagnification = 4.0f)
            surface.setLoupeStateForTest(
                CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.48f, magnification = 4.0f)
            )
            surface.draw(frameCanvas)
            assertNull("Pages without smudge must not allocate loupeSmudgeBaseBitmap", surface.getLoupeSmudgeBaseBitmapForTest())
            assertEquals(0, surface.totalLoupeSmudgeBaseRebuildsForTest)

            // 2. Page with smudge + post-smudge stroke: allocated on-demand and cached
            val fullStrokes = listOf(wc1, smudge1, penPost)
            pushState(surface, strokes = fullStrokes, pageBackgroundArgb = warmPaper, loupeActive = true, loupeMagnification = 4.0f)
            surface.draw(frameCanvas)
            assertNotNull("Smudge + post-smudge page must allocate truncated base", surface.getLoupeSmudgeBaseBitmapForTest())
            assertTrue(surface.isLoupeSmudgeBaseCacheValidForTest())
            assertEquals(1, surface.totalLoupeSmudgeBaseRebuildsForTest)

            // Re-drawing unchanged state hits cache without rebuilding
            surface.draw(frameCanvas)
            assertEquals(1, surface.totalLoupeSmudgeBaseRebuildsForTest)

            // 3. Switching paper background color invalidates and rebuilds truncated base
            pushState(surface, strokes = fullStrokes, pageBackgroundArgb = coolPaper, loupeActive = true, loupeMagnification = 4.0f)
            assertFalse("Paper background switch must invalidate truncated smudge base cache", surface.isLoupeSmudgeBaseCacheValidForTest())
            surface.draw(frameCanvas)
            assertEquals(2, surface.totalLoupeSmudgeBaseRebuildsForTest)

            // 4. Switching paper template invalidates and rebuilds
            pushState(
                surface,
                strokes = fullStrokes,
                template = PaperTemplate.DOT_GRID,
                pageBackgroundArgb = coolPaper,
                loupeActive = true,
                loupeMagnification = 4.0f
            )
            assertFalse("Paper template switch must invalidate truncated smudge base cache", surface.isLoupeSmudgeBaseCacheValidForTest())
            surface.draw(frameCanvas)
            assertEquals(3, surface.totalLoupeSmudgeBaseRebuildsForTest)

            // 5. Toggling paper grain clears/invalidates and rebuilds
            pushState(
                surface,
                strokes = fullStrokes,
                template = PaperTemplate.DOT_GRID,
                grainEnabled = true,
                pageBackgroundArgb = coolPaper,
                loupeActive = true,
                loupeMagnification = 4.0f
            )
            assertFalse("Paper grain toggle must invalidate truncated smudge base cache", surface.isLoupeSmudgeBaseCacheValidForTest())
            surface.draw(frameCanvas)
            assertEquals(4, surface.totalLoupeSmudgeBaseRebuildsForTest)

            // 6. Hidden lasso stroke BEFORE last smudge keeps CHRONOLOGICAL_FALLBACK
            pushState(
                surface,
                strokes = fullStrokes,
                template = PaperTemplate.DOT_GRID,
                grainEnabled = true,
                pageBackgroundArgb = coolPaper,
                selectedLassoIds = setOf(wc1.id),
                loupeActive = true,
                loupeMagnification = 4.0f
            )
            setPrivateBooleanField(surface, "isDraggingLasso", true)
            surface.draw(frameCanvas)
            assertEquals(
                "Hidden lasso stroke before last smudge must continue using CHRONOLOGICAL_FALLBACK",
                "CHRONOLOGICAL_FALLBACK",
                surface.lastLoupeHdSmudgeReplayModeForTest
            )
            setPrivateBooleanField(surface, "isDraggingLasso", false)

            // 7. Undoing all smudge strokes releases truncated smudge base bitmap memory
            pushState(
                surface,
                strokes = listOf(wc1),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                pageBackgroundArgb = warmPaper,
                selectedLassoIds = emptySet(),
                loupeActive = true,
                loupeMagnification = 4.0f
            )
            assertNull(
                "Undoing the last smudge stroke must release loupeSmudgeBaseBitmap",
                surface.getLoupeSmudgeBaseBitmapForTest()
            )
        } finally {
            detachSurface(surface)
            frameBmp.recycle()
        }
    }
}
