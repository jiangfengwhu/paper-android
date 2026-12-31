package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LassoEraserUnifiedInkLayerTest {

    private val defaultLassoOutline = listOf(
        NormalizedPoint(0.20f, 0.20f),
        NormalizedPoint(0.80f, 0.20f),
        NormalizedPoint(0.80f, 0.80f),
        NormalizedPoint(0.20f, 0.80f)
    )

    private fun createView(
        width: Int = 500,
        height: Int = 500,
        strokes: List<CanvasStroke>,
        selectedLassoIds: Set<String> = emptySet(),
        selectedLassoPolygon: List<NormalizedPoint> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        pageBackgroundArgb: Long? = 0xFFFFFFFFL
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        syncState(
            view = view,
            strokes = strokes,
            selectedLassoIds = selectedLassoIds,
            selectedLassoPolygon = selectedLassoPolygon,
            photos = photos,
            selectedLassoPhotoIds = selectedLassoPhotoIds,
            pageBackgroundArgb = pageBackgroundArgb
        )
        return view
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        selectedLassoIds: Set<String> = emptySet(),
        selectedLassoPolygon: List<NormalizedPoint> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        pageBackgroundArgb: Long? = 0xFFFFFFFFL
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            selectedLassoPhotoIds = selectedLassoPhotoIds,
            selectedLassoPolygon = selectedLassoPolygon,
            eyedropperActive = false,
            loupeActive = false
        )
    }

    private fun createSolidPhotoFile(name: String, colorArgb: Int, size: Int = 128): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, name)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(colorArgb)
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
        return file
    }

    private fun waitForPhotoDecoded(view: DrawingSurfaceView, path: String) {
        val deadline = System.currentTimeMillis() + 3000L
        while (System.currentTimeMillis() < deadline && !view.getCachedPhotoBitmapsForTest().containsKey(path)) {
            Thread.sleep(20L)
            ShadowLooper.idleMainLooper()
        }
        ShadowLooper.idleMainLooper()
    }

    private fun maxChannelDiff(c1: Int, c2: Int): Int = maxOf(
        abs(Color.red(c1) - Color.red(c2)),
        abs(Color.green(c1) - Color.green(c2)),
        abs(Color.blue(c1) - Color.blue(c2))
    )

    private fun sampleSnapshotPixelAtCanvasCoord(
        view: DrawingSurfaceView,
        canvasX: Float,
        canvasY: Float
    ): Int {
        val snapshot = view.getLassoLiftedSnapshotBitmapForTest()
        assertNotNull("Expected unified lifted snapshot bitmap", snapshot)
        val destRect = view.getLassoLiftedSnapshotDestRectForTest()
        val bakeScale = view.getLassoLiftedSnapshotBakeScaleForTest()
        val sx = ((canvasX - destRect.left) * bakeScale).toInt().coerceIn(0, snapshot!!.width - 1)
        val sy = ((canvasY - destRect.top) * bakeScale).toInt().coerceIn(0, snapshot.height - 1)
        return snapshot.getPixel(sx, sy)
    }

    @Test
    fun watercolorThenHardEraser_noPhoto_liftedSnapshotAndPreviewKeepErasedAreaTransparent() {
        val watercolor = CanvasStroke(
            id = "wc_1",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF1E88E5L,
            baseSize = 44f,
            opacity = 0.85f,
            points = listOf(
                StrokePoint(0.30f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.70f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val hardEraser = CanvasStroke(
            id = "er_hard",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 44f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.50f, 0.38f, 0.8f, timestamp = 200L),
                StrokePoint(0.50f, 0.62f, 0.8f, timestamp = 300L)
            )
        )
        val strokes = listOf(watercolor, hardEraser)
        val view = createView(width = 500, height = 500, strokes = strokes)
        val settledBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            // 1. Settled render
            view.draw(Canvas(settledBmp))

            // 2. Lifted preview render
            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = setOf("wc_1", "er_hard"),
                selectedLassoPolygon = defaultLassoOutline
            )
            view.draw(Canvas(liftedBmp))

            assertFalse(view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest())
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())

            // Erased center (250, 250) must be transparent in the unified snapshot bitmap
            val erasedSnapshotPx = sampleSnapshotPixelAtCanvasCoord(view, 250f, 250f)
            assertEquals(
                "Erased center in unified snapshot bitmap must be transparent (alpha=0)",
                0,
                Color.alpha(erasedSnapshotPx)
            )

            // Rendered lifted pixel at erased center (250, 250) must match pure white settled paper
            val settledErased = settledBmp.getPixel(250, 250)
            val liftedErased = liftedBmp.getPixel(250, 250)
            assertTrue(
                "Erased watercolor center must stay white without resurrected ink (lifted=#${Integer.toHexString(liftedErased)})",
                maxChannelDiff(Color.WHITE, liftedErased) <= 8
            )
            assertTrue(
                "Lifted erased center must match settled dry ink (settled=#${Integer.toHexString(settledErased)}, lifted=#${Integer.toHexString(liftedErased)})",
                maxChannelDiff(settledErased, liftedErased) <= 10
            )

            // Unerased watercolor wing (190, 250) must remain distinctly blue
            val liftedWing = liftedBmp.getPixel(190, 250)
            assertTrue(
                "Unerased watercolor wing must remain visible blue (lifted=#${Integer.toHexString(liftedWing)})",
                Color.blue(liftedWing) > Color.red(liftedWing) + 25
            )
        } finally {
            settledBmp.recycle()
            liftedBmp.recycle()
        }
    }

    @Test
    fun markerThenSoftEraserThenPen_noPhoto_preservesFeatheringClearsMarkerAndDrawsTopPen() {
        val marker = CanvasStroke(
            id = "mk_1",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFE53935L,
            baseSize = 48f,
            opacity = 0.85f,
            points = listOf(
                StrokePoint(0.28f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.72f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val softEraser = CanvasStroke(
            id = "er_soft",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 46f,
            isSoftEraser = true,
            points = listOf(
                StrokePoint(0.50f, 0.36f, 0.8f, timestamp = 200L),
                StrokePoint(0.50f, 0.64f, 0.8f, timestamp = 300L)
            )
        )
        val topPen = CanvasStroke(
            id = "pen_top",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1565C0L,
            baseSize = 18f,
            points = listOf(
                StrokePoint(0.56f, 0.42f, 0.8f, timestamp = 400L),
                StrokePoint(0.56f, 0.58f, 0.8f, timestamp = 500L)
            )
        )
        val strokes = listOf(marker, softEraser, topPen)
        val view = createView(width = 500, height = 500, strokes = strokes)
        val settledBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(settledBmp))

            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = setOf("mk_1", "er_soft", "pen_top"),
                selectedLassoPolygon = defaultLassoOutline
            )
            view.draw(Canvas(liftedBmp))

            // 1. Center of soft eraser (250, 250) must be cleared to transparent in snapshot and white in preview
            val centerSnapshotPx = sampleSnapshotPixelAtCanvasCoord(view, 250f, 250f)
            assertTrue(
                "Soft-erased center in snapshot must be transparent (alpha=${Color.alpha(centerSnapshotPx)})",
                Color.alpha(centerSnapshotPx) <= 10
            )
            val liftedCenter = liftedBmp.getPixel(250, 250)
            assertTrue(
                "Soft-erased center must stay white without resurrected red marker (lifted=#${Integer.toHexString(liftedCenter)})",
                maxChannelDiff(Color.WHITE, liftedCenter) <= 12
            )

            // 2. Soft eraser feathering: scanning outward from center x=250 toward unerased marker at x=190
            // should find intermediate semi-transparent alpha values in the unified snapshot bitmap
            var foundFeatheredPixel = false
            for (x in 200..250) {
                val a = Color.alpha(sampleSnapshotPixelAtCanvasCoord(view, x.toFloat(), 250f))
                if (a in 20..220) {
                    foundFeatheredPixel = true
                    break
                }
            }
            assertTrue("Soft eraser must preserve feathered alpha transition on unified ink bitmap", foundFeatheredPixel)

            // 3. Subsequent blue pen at (280, 250) must remain crisp blue on top
            val topPenPx = liftedBmp.getPixel(280, 250)
            assertTrue(
                "Subsequent blue pen must remain distinctly blue (lifted=#${Integer.toHexString(topPenPx)})",
                Color.blue(topPenPx) > Color.red(topPenPx) + 50
            )
        } finally {
            settledBmp.recycle()
            liftedBmp.recycle()
        }
    }

    @Test
    fun photoWithWatercolorThenHardEraser_bakesUnifiedTransparentInkBitmapAndRevealsPhoto() {
        val photoColor = Color.rgb(110, 215, 235)
        val photoFile = createSolidPhotoFile("lasso_eraser_wc_photo.png", photoColor)
        val photo = CollagePhotoItem(
            id = "photo_wc_er",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.50f,
            aspectRatio = 1.0f
        )
        val watercolor = CanvasStroke(
            id = "p_wc",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFFD81B60L,
            baseSize = 44f,
            opacity = 0.85f,
            points = listOf(
                StrokePoint(0.32f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.68f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val hardEraser = CanvasStroke(
            id = "p_er",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 44f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.50f, 0.38f, 0.8f, timestamp = 200L),
                StrokePoint(0.50f, 0.62f, 0.8f, timestamp = 300L)
            )
        )
        val strokes = listOf(watercolor, hardEraser)
        val view = createView(
            width = 500,
            height = 500,
            strokes = strokes,
            photos = listOf(photo)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)

        val settledBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(settledBmp))

            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = setOf("p_wc", "p_er"),
                selectedLassoPolygon = defaultLassoOutline,
                photos = listOf(photo),
                selectedLassoPhotoIds = setOf(photo.id)
            )
            view.draw(Canvas(liftedBmp))

            // Must bake into unified transparent ink bitmap rather than isolated segment bitmaps
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertFalse(view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest())
            assertNotNull(view.getLassoLiftedSnapshotBitmapForTest())

            // Erased center in unified snapshot must be transparent
            assertEquals(0, Color.alpha(sampleSnapshotPixelAtCanvasCoord(view, 250f, 250f)))

            // Rendered erased center (250, 250) must cleanly reveal the cyan photo
            val settledErased = settledBmp.getPixel(250, 250)
            val liftedErased = liftedBmp.getPixel(250, 250)
            assertTrue(
                "Erased watercolor over lifted photo must reveal photo color (expected=#${Integer.toHexString(photoColor)}, lifted=#${Integer.toHexString(liftedErased)})",
                maxChannelDiff(photoColor, liftedErased) <= 14
            )
            assertTrue(
                "Lifted erased center over photo must match settled dry ink (settled=#${Integer.toHexString(settledErased)}, lifted=#${Integer.toHexString(liftedErased)})",
                maxChannelDiff(settledErased, liftedErased) <= 14
            )

            // Unerased watercolor wing (190, 250) must visibly tint the cyan photo
            val liftedWing = liftedBmp.getPixel(190, 250)
            assertTrue(
                "Unerased magenta watercolor over cyan photo must noticeably darken green/blue channels",
                maxChannelDiff(photoColor, liftedWing) > 35
            )
        } finally {
            settledBmp.recycle()
            liftedBmp.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun photoWithMarkerThenSoftEraserThenPen_bakesUnifiedTransparentInkBitmapAndRevealsPhotoWithTopPen() {
        val photoColor = Color.rgb(245, 220, 130)
        val photoFile = createSolidPhotoFile("lasso_eraser_mk_pen_photo.png", photoColor)
        val photo = CollagePhotoItem(
            id = "photo_mk_er_pen",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.50f,
            aspectRatio = 1.0f
        )
        val marker = CanvasStroke(
            id = "pm_mk",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFF1E88E5L,
            baseSize = 48f,
            opacity = 0.85f,
            points = listOf(
                StrokePoint(0.30f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.70f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val softEraser = CanvasStroke(
            id = "pm_er_soft",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 46f,
            isSoftEraser = true,
            points = listOf(
                StrokePoint(0.50f, 0.36f, 0.8f, timestamp = 200L),
                StrokePoint(0.50f, 0.64f, 0.8f, timestamp = 300L)
            )
        )
        val topPen = CanvasStroke(
            id = "pm_pen_top",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF8E24AAL,
            baseSize = 18f,
            points = listOf(
                StrokePoint(0.58f, 0.42f, 0.8f, timestamp = 400L),
                StrokePoint(0.58f, 0.58f, 0.8f, timestamp = 500L)
            )
        )
        val strokes = listOf(marker, softEraser, topPen)
        val view = createView(
            width = 500,
            height = 500,
            strokes = strokes,
            photos = listOf(photo)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)

        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = setOf("pm_mk", "pm_er_soft", "pm_pen_top"),
                selectedLassoPolygon = defaultLassoOutline,
                photos = listOf(photo),
                selectedLassoPhotoIds = setOf(photo.id)
            )
            view.draw(Canvas(liftedBmp))

            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertFalse(view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest())
            assertNotNull(view.getLassoLiftedSnapshotBitmapForTest())

            // Erased center (250, 250) reveals warm yellow photo cleanly
            val liftedErased = liftedBmp.getPixel(250, 250)
            assertTrue(
                "Soft-erased marker over lifted photo must reveal photo color (expected=#${Integer.toHexString(photoColor)}, lifted=#${Integer.toHexString(liftedErased)})",
                maxChannelDiff(photoColor, liftedErased) <= 16
            )

            // Subsequent purple pen at (290, 250) draws opaquely over photo
            val liftedPen = liftedBmp.getPixel(290, 250)
            assertTrue(
                "Subsequent purple pen must cover photo opaquely (lifted=#${Integer.toHexString(liftedPen)})",
                Color.green(liftedPen) < Color.green(photoColor) - 90
            )
        } finally {
            liftedBmp.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun photoWithOverBudgetAlternatingOpticalAndHardSoftErasers_directFallbackClearsPriorInkAndRevealsPhoto() {
        val photoColor = Color.rgb(140, 230, 180)
        val photoFile = createSolidPhotoFile("lasso_eraser_overbudget_photo.png", photoColor)
        val photo = CollagePhotoItem(
            id = "photo_over_er",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.56f,
            aspectRatio = 1.0f
        )

        // Build > MAX_CACHED_LIFTED_SEGMENTS alternating normal/optical segments so direct fallback triggers,
        // plus watercolor + hard eraser on row y=0.45 and marker + soft eraser + subsequent pen on row y=0.56.
        val strokes = mutableListOf<CanvasStroke>()
        for (i in 0 until DrawingSurfaceView.MAX_CACHED_LIFTED_SEGMENTS) {
            val isOptical = i % 2 == 1
            val y = 0.30f + i * 0.012f
            strokes.add(
                CanvasStroke(
                    id = "alt_$i",
                    tool = if (isOptical) BrushTool.WATERCOLOR.name else BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = if (isOptical) 0xFF1E88E5L else 0xFF212121L,
                    baseSize = 8f,
                    points = listOf(
                        StrokePoint(0.30f, y, 0.7f, timestamp = i * 20L),
                        StrokePoint(0.42f, y, 0.7f, timestamp = i * 20L + 10L)
                    )
                )
            )
        }
        // Group A (y = 0.48): Watercolor -> Hard Eraser at x = 0.50
        strokes.add(
            CanvasStroke(
                id = "fb_wc",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFD81B60L,
                baseSize = 40f,
                opacity = 0.85f,
                points = listOf(
                    StrokePoint(0.32f, 0.48f, 0.8f, timestamp = 500L),
                    StrokePoint(0.68f, 0.48f, 0.8f, timestamp = 550L)
                )
            )
        )
        strokes.add(
            CanvasStroke(
                id = "fb_er_hard",
                tool = BrushTool.ERASER.name,
                colorArgb = 0x00000000L,
                baseSize = 42f,
                isSoftEraser = false,
                points = listOf(
                    StrokePoint(0.50f, 0.42f, 0.8f, timestamp = 600L),
                    StrokePoint(0.50f, 0.54f, 0.8f, timestamp = 650L)
                )
            )
        )
        // Group B (y = 0.60): Marker -> Soft Eraser at x = 0.50 -> Subsequent Pen at x = 0.58
        strokes.add(
            CanvasStroke(
                id = "fb_mk",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFFE53935L,
                baseSize = 40f,
                opacity = 0.85f,
                points = listOf(
                    StrokePoint(0.32f, 0.60f, 0.8f, timestamp = 700L),
                    StrokePoint(0.68f, 0.60f, 0.8f, timestamp = 750L)
                )
            )
        )
        strokes.add(
            CanvasStroke(
                id = "fb_er_soft",
                tool = BrushTool.ERASER.name,
                colorArgb = 0x00000000L,
                baseSize = 44f,
                isSoftEraser = true,
                points = listOf(
                    StrokePoint(0.50f, 0.55f, 0.8f, timestamp = 800L),
                    StrokePoint(0.50f, 0.66f, 0.8f, timestamp = 850L)
                )
            )
        )
        strokes.add(
            CanvasStroke(
                id = "fb_pen_top",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1565C0L,
                baseSize = 18f,
                points = listOf(
                    StrokePoint(0.58f, 0.55f, 0.8f, timestamp = 900L),
                    StrokePoint(0.58f, 0.65f, 0.8f, timestamp = 950L)
                )
            )
        )

        val view = createView(
            width = 500,
            height = 500,
            strokes = strokes,
            photos = listOf(photo)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)

        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = strokes.map { it.id }.toSet(),
                selectedLassoPolygon = defaultLassoOutline,
                photos = listOf(photo),
                selectedLassoPhotoIds = setOf(photo.id)
            )
            view.draw(Canvas(liftedBmp))

            // Must enter over-budget direct fallback draw path
            assertTrue(
                "Over-budget alternating segments with erasers must use direct segmented draw fallback",
                view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest()
            )
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertNull(view.getLassoLiftedSnapshotBitmapForTest())

            // Hard-erased watercolor center (250, 240) must reveal photo color without resurrected ink
            val hardErasedPx = liftedBmp.getPixel(250, 240)
            assertTrue(
                "Direct fallback hard-erased watercolor must reveal photo (expected=#${Integer.toHexString(photoColor)}, got=#${Integer.toHexString(hardErasedPx)})",
                maxChannelDiff(photoColor, hardErasedPx) <= 16
            )

            // Soft-erased marker center (250, 300) must reveal photo color without resurrected ink
            val softErasedPx = liftedBmp.getPixel(250, 300)
            assertTrue(
                "Direct fallback soft-erased marker must reveal photo (expected=#${Integer.toHexString(photoColor)}, got=#${Integer.toHexString(softErasedPx)})",
                maxChannelDiff(photoColor, softErasedPx) <= 18
            )

            // Subsequent blue pen at (290, 300) must remain clearly blue
            val topPenPx = liftedBmp.getPixel(290, 300)
            assertTrue(
                "Direct fallback subsequent blue pen must remain visible blue (got=#${Integer.toHexString(topPenPx)})",
                Color.blue(topPenPx) > Color.red(topPenPx) + 50
            )
        } finally {
            liftedBmp.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun watercolorThenEraserThenSmudge_noPhoto_keepsSmudgeSourceSyncedWithoutResurrectingErasedInk() {
        val watercolor = CanvasStroke(
            id = "sm_wc",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF2E7D32L,
            baseSize = 44f,
            opacity = 0.85f,
            points = listOf(
                StrokePoint(0.30f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.70f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val eraser = CanvasStroke(
            id = "sm_er",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 52f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.50f, 0.36f, 0.8f, timestamp = 200L),
                StrokePoint(0.50f, 0.64f, 0.8f, timestamp = 300L)
            )
        )
        val smudge = CanvasStroke(
            id = "sm_smudge",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 18f,
            points = listOf(
                StrokePoint(0.49f, 0.48f, 0.7f, timestamp = 400L),
                StrokePoint(0.51f, 0.52f, 0.7f, timestamp = 500L)
            )
        )
        val strokes = listOf(watercolor, eraser, smudge)
        val view = createView(
            width = 500,
            height = 500,
            strokes = strokes,
            selectedLassoIds = setOf("sm_wc", "sm_er", "sm_smudge"),
            selectedLassoPolygon = defaultLassoOutline
        )
        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(liftedBmp))
            assertEquals(1, view.totalLassoSmudgeSourcePreparesForTest)
            val erasedCenter = liftedBmp.getPixel(250, 250)
            assertTrue(
                "Smudging inside an erased watercolor region must not resurrect erased ink (got=#${Integer.toHexString(erasedCenter)})",
                maxChannelDiff(Color.WHITE, erasedCenter) <= 14
            )
        } finally {
            liftedBmp.recycle()
        }
    }
}
