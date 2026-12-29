package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NormalizedPoint
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class CollagePhotoRendererTest {

    private fun writeSolidPng(color: Int, width: Int = 200, height: Int = 200): File {
        val file = File.createTempFile("collage_test_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun drawCollagePhotos_supportsRectRoundedAndOvalCropShapes() {
        val photoBmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(20, 140, 220))
        }
        val bgColor = Color.rgb(240, 235, 220)

        try {
            for (shape in listOf("RECT", "ROUNDED", "FREEHAND_OVAL")) {
                val out = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(bgColor)

                val item = CollagePhotoItem(
                    id = "ph_$shape",
                    filePath = "mem://$shape",
                    centerX = 0.5f,
                    centerY = 0.5f,
                    widthNorm = 0.5f,
                    aspectRatio = 1.0f,
                    rotationDeg = 0f,
                    cropShape = shape
                )
                CollagePhotoRenderer.drawCollagePhotos(
                    canvas = canvas,
                    photos = listOf(item),
                    width = 400f,
                    height = 400f,
                    drawShadow = false
                ) { photoBmp }

                // Center pixel must show the blue photo
                val centerPixel = out.getPixel(200, 200)
                assertTrue(
                    "Center pixel for $shape should be blue photo, was ${Integer.toHexString(centerPixel)}",
                    Color.blue(centerPixel) > 180 && Color.red(centerPixel) < 60
                )

                // Corner of innerRect (105, 105): RECT has photo blue, FREEHAND_OVAL is clipped to frame/background
                val cornerPixel = out.getPixel(104, 104)
                if (shape == "RECT") {
                    assertTrue(
                        "RECT inner corner should be blue photo, was ${Integer.toHexString(cornerPixel)}",
                        Color.blue(cornerPixel) > 180 && Color.red(cornerPixel) < 60
                    )
                } else if (shape == "FREEHAND_OVAL") {
                    assertTrue(
                        "FREEHAND_OVAL corner should be clipped out (not blue photo), was ${Integer.toHexString(cornerPixel)}",
                        Color.red(cornerPixel) > 200
                    )
                }
                out.recycle()
            }
        } finally {
            photoBmp.recycle()
        }
    }

    @Test
    fun computeScreenTransform_matchesCanvasViewportAt400PercentZoomAndPan() {
        val item = CollagePhotoItem(
            id = "ph_zoom",
            filePath = "mem://zoom",
            centerX = 0.62f,
            centerY = 0.38f,
            widthNorm = 0.40f,
            aspectRatio = 1.5f,
            rotationDeg = 18f,
            cropShape = "ROUNDED"
        )
        val containerW = 1080f
        val containerH = 1920f
        val scale = 4.0f
        val offsetX = -820f
        val offsetY = -1140f

        val geom = CollagePhotoRenderer.computePhotoGeometry(item, containerW, containerH)
        val screen = CollagePhotoRenderer.computeScreenTransform(
            item = item,
            containerWidth = containerW,
            containerHeight = containerH,
            viewScale = scale,
            viewOffsetX = offsetX,
            viewOffsetY = offsetY
        )

        // Pivot in screen coordinates must equal exact DrawingSurfaceView transform of (cx, cy)
        val pivotScreenX = screen.leftPx + screen.pivotFractionX * screen.widthPx
        val pivotScreenY = screen.topPx + screen.pivotFractionY * screen.heightPx
        val expectedScreenX = geom.cx * scale + offsetX
        val expectedScreenY = geom.cy * scale + offsetY

        assertEquals(expectedScreenX, pivotScreenX, 0.01f)
        assertEquals(expectedScreenY, pivotScreenY, 0.01f)
        assertEquals(geom.outerRect.width() * scale, screen.widthPx, 0.01f)
        assertEquals(geom.outerRect.height() * scale, screen.heightPx, 0.01f)
        assertEquals(item.rotationDeg, screen.rotationDeg, 0.001f)
    }

    @Test
    fun decodeSampledBitmap_downsamplesLargeImagesToBoundedDimensions() {
        val largeFile = writeSolidPng(Color.rgb(30, 180, 90), width = 1600, height = 1200)
        val decoded = CollagePhotoRenderer.decodeSampledBitmap(largeFile.absolutePath, maxDimension = 400)
        assertNotNull(decoded)
        try {
            assertTrue("Expected downsampled width <= 400, got ${decoded!!.width}", decoded.width <= 400)
            assertTrue("Expected downsampled height <= 400, got ${decoded.height}", decoded.height <= 400)
        } finally {
            decoded?.recycle()
        }
    }

    @Test
    fun exportEngine_rendersPaperThenPhotoThenInkAndEraserPreservesPhoto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoFile = writeSolidPng(Color.rgb(25, 160, 75), width = 160, height = 160)
        val photo = CollagePhotoItem(
            id = "ph_export",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val redInkStroke = CanvasStroke(
            id = "s_red",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD62828L,
            baseSize = 40f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.35f, 0.5f, 0.8f, timestamp = 100L),
                StrokePoint(0.65f, 0.5f, 0.8f, timestamp = 140L)
            )
        )
        val eraserStroke = CanvasStroke(
            id = "s_erase",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFF000000L,
            baseSize = 55f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.58f, 0.48f, 0.9f, timestamp = 200L),
                StrokePoint(0.58f, 0.52f, 0.9f, timestamp = 240L)
            )
        )

        val rendered = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(redInkStroke, eraserStroke), photos = listOf(photo)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 400,
            height = 400
        )
        try {
            // Left side of photo center (x=0.42, y=0.50): red marker on top of green photo
            val inkedPixel = rendered.getPixel((0.42f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Expected red ink over green photo, got ${Integer.toHexString(inkedPixel)}",
                Color.red(inkedPixel) > Color.green(inkedPixel)
            )

            // Erased spot over photo (x=0.58, y=0.50): eraser cleared ink, revealing intact green photo!
            val erasedPixel = rendered.getPixel((0.58f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Expected intact green photo after erasing ink, got ${Integer.toHexString(erasedPixel)}",
                Color.green(erasedPixel) > 130 && Color.red(erasedPixel) < 60
            )
        } finally {
            rendered.recycle()
        }
    }

    @Test
    fun decodeSampledBitmap_downsamples4000x3000PhotoForL0AndL1Under25PercentMemoryAndPreservesFullResExport() {
        val fullW = 4000
        val fullH = 3000
        val fullResBytes = fullW.toLong() * fullH.toLong() * 4L

        // 1. Verify power-of-2 inSampleSize calculation for L0 (360x270), L1 (960x720), and full-res export (1536x2048)
        val l0Sample = CollagePhotoRenderer.calculateInSampleSize(fullW, fullH, reqWidth = 360, reqHeight = 270)
        val l1Sample = CollagePhotoRenderer.calculateInSampleSize(fullW, fullH, reqWidth = 960, reqHeight = 720)
        val exportExactSample = CollagePhotoRenderer.calculateInSampleSize(1536, 2048, reqWidth = 1536, reqHeight = 2048)
        assertTrue("L0 (360x270) must choose inSampleSize >= 2 for 4000x3000 photo, got $l0Sample", l0Sample >= 2)
        assertTrue("L1 (960x720) must choose inSampleSize >= 2 for 4000x3000 photo, got $l1Sample", l1Sample >= 2)
        assertEquals("1536x2048 export of 1536x2048 photo must keep full resolution (inSampleSize == 1)", 1, exportExactSample)

        // 2. Decode real 4000x3000 PNG file at L0 & L1 target dimensions and verify allocation < 25% of full resolution
        val largePhotoFile = writeSolidPng(Color.rgb(40, 120, 210), width = fullW, height = fullH)

        val l0Decoded = CollagePhotoRenderer.decodeSampledBitmap(largePhotoFile.absolutePath, reqWidth = 360, reqHeight = 270)
        assertNotNull("L0 sampled bitmap should decode", l0Decoded)
        try {
            val l0Bytes = l0Decoded!!.allocationByteCount.toLong()
            assertTrue(
                "L0 decoded memory ($l0Bytes B) must be < 25% of full-res ($fullResBytes B)",
                l0Bytes * 4L < fullResBytes
            )
            assertTrue("L0 decoded width (${l0Decoded.width}) must stay >= 360", l0Decoded.width >= 360)
            assertTrue("L0 decoded height (${l0Decoded.height}) must stay >= 270", l0Decoded.height >= 270)
        } finally {
            l0Decoded?.recycle()
        }

        val l1Decoded = CollagePhotoRenderer.decodeSampledBitmap(largePhotoFile.absolutePath, reqWidth = 960, reqHeight = 720)
        assertNotNull("L1 sampled bitmap should decode", l1Decoded)
        try {
            val l1Bytes = l1Decoded!!.allocationByteCount.toLong()
            assertTrue(
                "L1 decoded memory ($l1Bytes B) must be < 25% of full-res ($fullResBytes B)",
                l1Bytes * 4L < fullResBytes
            )
            assertTrue("L1 decoded width (${l1Decoded.width}) must stay >= 960", l1Decoded.width >= 960)
            assertTrue("L1 decoded height (${l1Decoded.height}) must stay >= 720", l1Decoded.height >= 720)
        } finally {
            l1Decoded?.recycle()
        }

        // 3. Verify ExportEngine.renderPageToBitmap renders the 4000x3000 photo cleanly at L1 (960x720)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoItem = CollagePhotoItem(
            id = "ph_4k",
            filePath = largePhotoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.6f,
            aspectRatio = 4f / 3f,
            rotationDeg = 0f,
            cropShape = "ROUNDED"
        )
        val renderedL1 = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(photos = listOf(photoItem)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 960,
            height = 720
        )
        try {
            val centerPixel = renderedL1.getPixel(480, 360)
            assertTrue(
                "Rendered L1 center pixel should contain the blue 4000x3000 photo, got ${Integer.toHexString(centerPixel)}",
                Color.blue(centerPixel) > 180 && Color.red(centerPixel) < 80
            )
        } finally {
            renderedL1.recycle()
        }
    }

    @Test
    fun computeFillAndFitPage_preservesAspectRatioZeroBlankMarginsAndZeroRotationAcrossOrientations() {
        data class Case(
            val label: String,
            val photoAspect: Float,
            val canvasW: Float,
            val canvasH: Float
        )
        val cases = listOf(
            Case("16:9 landscape on 9:16 portrait page", 16f / 9f, 1080f, 1920f),
            Case("9:16 portrait on 16:9 landscape page", 9f / 16f, 1920f, 1080f),
            Case("1:1 square on 4:3 landscape page", 1.0f, 2048f, 1536f),
            Case("1:1 square on 3:4 portrait page", 1.0f, 1536f, 2048f),
            Case("21:9 ultrawide on 3:4 portrait page", 21f / 9f, 1536f, 2048f)
        )

        for (c in cases) {
            val rawItem = CollagePhotoItem(
                id = "ph_${c.label}",
                filePath = "mem://test",
                centerX = 0.27f,
                centerY = 0.73f,
                widthNorm = 0.44f,
                aspectRatio = c.photoAspect,
                rotationDeg = 23f,
                cropShape = "FREEHAND_OVAL"
            )

            // 1. Fill Page (铺满页面 / Center-Crop)
            val filled = CollagePhotoRenderer.computeFillPageItem(rawItem, c.canvasW, c.canvasH)
            assertEquals("${c.label}: fill centerX", 0.5f, filled.centerX, 0.0001f)
            assertEquals("${c.label}: fill centerY", 0.5f, filled.centerY, 0.0001f)
            assertEquals("${c.label}: fill rotationDeg", 0f, filled.rotationDeg, 0.0001f)
            assertEquals("${c.label}: fill cropShape", "RECT", filled.cropShape)

            val fillGeom = CollagePhotoRenderer.computePhotoGeometry(filled, c.canvasW, c.canvasH)
            assertTrue(
                "${c.label}: fill photoW (${fillGeom.photoW}) must cover canvasW (${c.canvasW})",
                fillGeom.photoW >= c.canvasW - 0.05f
            )
            assertTrue(
                "${c.label}: fill photoH (${fillGeom.photoH}) must cover canvasH (${c.canvasH})",
                fillGeom.photoH >= c.canvasH - 0.05f
            )
            // Tightest cover: at least one dimension matches canvas edge
            val touchesW = kotlin.math.abs(fillGeom.photoW - c.canvasW) < 0.5f
            val touchesH = kotlin.math.abs(fillGeom.photoH - c.canvasH) < 0.5f
            assertTrue("${c.label}: fill must tightly match at least one page axis", touchesW || touchesH)
            // Zero stretching: aspect ratio strictly preserved
            assertEquals(
                "${c.label}: fill aspect ratio must stay unchanged",
                c.photoAspect,
                fillGeom.photoW / fillGeom.photoH,
                0.001f
            )
            assertTrue(
                "${c.label}: isPhotoCoveringPage must be true",
                CollagePhotoRenderer.isPhotoCoveringPage(filled, c.canvasW, c.canvasH)
            )
            // Interactive zoom upper bound must never truncate fillWidthNorm
            val maxZoomNorm = CollagePhotoRenderer.computeMaxWidthNorm(c.photoAspect, c.canvasW, c.canvasH)
            assertTrue(
                "${c.label}: maxWidthNorm ($maxZoomNorm) must allow >= fillWidthNorm (${filled.widthNorm})",
                maxZoomNorm >= filled.widthNorm
            )

            // 2. Fit Page (适应页面 / Center-Fit)
            val fitted = CollagePhotoRenderer.computeFitPageItem(rawItem, c.canvasW, c.canvasH)
            assertEquals("${c.label}: fit centerX", 0.5f, fitted.centerX, 0.0001f)
            assertEquals("${c.label}: fit centerY", 0.5f, fitted.centerY, 0.0001f)
            assertEquals("${c.label}: fit rotationDeg", 0f, fitted.rotationDeg, 0.0001f)
            assertEquals("${c.label}: fit cropShape", "RECT", fitted.cropShape)

            val fitGeom = CollagePhotoRenderer.computePhotoGeometry(fitted, c.canvasW, c.canvasH)
            assertTrue(
                "${c.label}: fit photoW (${fitGeom.photoW}) must fit within canvasW (${c.canvasW})",
                fitGeom.photoW <= c.canvasW + 0.05f
            )
            assertTrue(
                "${c.label}: fit photoH (${fitGeom.photoH}) must fit within canvasH (${c.canvasH})",
                fitGeom.photoH <= c.canvasH + 0.05f
            )
            val fitTouchesW = kotlin.math.abs(fitGeom.photoW - c.canvasW) < 0.5f
            val fitTouchesH = kotlin.math.abs(fitGeom.photoH - c.canvasH) < 0.5f
            assertTrue("${c.label}: fit must tightly touch at least one page axis", fitTouchesW || fitTouchesH)
            assertEquals(
                "${c.label}: fit aspect ratio must stay unchanged",
                c.photoAspect,
                fitGeom.photoW / fitGeom.photoH,
                0.001f
            )
        }
    }

    @Test
    fun computeCenterBounds_allowsFullFocalPanningForFilledPhotoAndKeepsSmallPhotoInBounds() {
        // Small photo keeps standard [0.05, 0.95] bounds
        val smallBounds = CollagePhotoRenderer.computeCenterBounds(
            widthNorm = 0.44f,
            photoAspectRatio = 1.0f,
            canvasWidth = 1080f,
            canvasHeight = 1920f
        )
        assertEquals(0.05f, smallBounds.left, 0.0001f)
        assertEquals(0.95f, smallBounds.right, 0.0001f)
        assertEquals(0.05f, smallBounds.top, 0.0001f)
        assertEquals(0.95f, smallBounds.bottom, 0.0001f)

        // 16:9 landscape photo filling 9:16 portrait page (widthNorm ~ 3.16) allows horizontal panning to edges
        val fillNorm = CollagePhotoRenderer.computeFillPageWidthNorm(16f / 9f, 1080f, 1920f)
        val fillBounds = CollagePhotoRenderer.computeCenterBounds(
            widthNorm = fillNorm,
            photoAspectRatio = 16f / 9f,
            canvasWidth = 1080f,
            canvasHeight = 1920f
        )
        assertTrue("Oversized filled photo should allow negative minCx for right-edge focus", fillBounds.left < 0f)
        assertTrue("Oversized filled photo should allow >1.0 maxCx for left-edge focus", fillBounds.right > 1f)
    }

    @Test
    fun drawCollagePhotos_clipsOversizedFilledPhotoToPageBoundsAndExportPreservesInkOrder() {
        // 1. Verify strict clipping when drawing onto a larger canvas (e.g. loupe or spread host)
        val photoBmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(25, 145, 210))
        }
        val hostBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val hostCanvas = Canvas(hostBmp)
        hostCanvas.drawColor(Color.rgb(240, 236, 226))
        try {
            val baseItem = CollagePhotoItem(
                id = "ph_clip",
                filePath = "mem://clip",
                centerX = 0.5f,
                centerY = 0.5f,
                widthNorm = 0.4f,
                aspectRatio = 16f / 9f
            )
            val filled = CollagePhotoRenderer.computeFillPageItem(baseItem, 300f, 400f)
            hostCanvas.save()
            hostCanvas.translate(150f, 100f)
            CollagePhotoRenderer.drawCollagePhotos(
                canvas = hostCanvas,
                photos = listOf(filled),
                width = 300f,
                height = 400f,
                drawShadow = false
            ) { photoBmp }
            hostCanvas.restore()

            // Inside page corners (152, 102) and (448, 498): 100% blue photo, zero white Polaroid border
            val topLeftCorner = hostBmp.getPixel(152, 102)
            val bottomRightCorner = hostBmp.getPixel(448, 498)
            assertTrue(
                "Top-left page corner should be blue photo without white border, got ${Integer.toHexString(topLeftCorner)}",
                Color.blue(topLeftCorner) > 180 && Color.red(topLeftCorner) < 60
            )
            assertTrue(
                "Bottom-right page corner should be blue photo without white border, got ${Integer.toHexString(bottomRightCorner)}",
                Color.blue(bottomRightCorner) > 180 && Color.red(bottomRightCorner) < 60
            )

            // Outside page bounds (120, 300) and (480, 300): strictly clipped, host backdrop untouched
            val outsideLeft = hostBmp.getPixel(120, 300)
            val outsideRight = hostBmp.getPixel(480, 300)
            assertTrue(
                "Pixels outside left page boundary must stay clipped, got ${Integer.toHexString(outsideLeft)}",
                Color.red(outsideLeft) > 220 && Color.green(outsideLeft) > 220
            )
            assertTrue(
                "Pixels outside right page boundary must stay clipped, got ${Integer.toHexString(outsideRight)}",
                Color.red(outsideRight) > 220 && Color.green(outsideRight) > 220
            )
        } finally {
            hostBmp.recycle()
            photoBmp.recycle()
        }

        // 2. Verify ExportEngine renders filled landscape photo on 3:4 page with zero blank corners & ink above photo
        val context = ApplicationProvider.getApplicationContext<Context>()
        val widePhotoFile = writeSolidPng(Color.rgb(30, 155, 95), width = 320, height = 180)
        val filledForExport = CollagePhotoRenderer.computeFillPageItem(
            item = CollagePhotoItem(
                id = "ph_fill_export",
                filePath = widePhotoFile.absolutePath,
                centerX = 0.5f,
                centerY = 0.5f,
                widthNorm = 0.4f,
                aspectRatio = 16f / 9f
            ),
            canvasWidth = 300f,
            canvasHeight = 400f
        )
        val inkStroke = CanvasStroke(
            id = "s_fill_ink",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD62828L,
            baseSize = 40f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.30f, 0.50f, 0.9f, timestamp = 10L),
                StrokePoint(0.70f, 0.50f, 0.9f, timestamp = 40L)
            )
        )
        val exported = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(inkStroke), photos = listOf(filledForExport)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 300,
            height = 400
        )
        try {
            // All 4 extreme corners must be green photo (zero blank margins, zero white border)
            for ((x, y) in listOf(1 to 1, 298 to 1, 1 to 398, 298 to 398)) {
                val px = exported.getPixel(x, y)
                assertTrue(
                    "Exported corner ($x,$y) must be green photo, got ${Integer.toHexString(px)}",
                    Color.green(px) > 130 && Color.red(px) < 60
                )
            }
            // Red ink sits above filled photo
            val inked = exported.getPixel(150, 200)
            assertTrue(
                "Ink must render above filled photo in export, got ${Integer.toHexString(inked)}",
                Color.red(inked) > Color.green(inked)
            )
        } finally {
            exported.recycle()
        }
    }

    @Test
    fun computeScreenBounds_enclosesRotatedFrameAccuratelyFor0_45_90_180Degrees() {
        val baseItem = CollagePhotoItem(
            id = "ph_aabb",
            filePath = "mem://aabb",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 2.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val w = 1000f
        val h = 2000f

        val t0 = CollagePhotoRenderer.computeScreenTransform(baseItem, w, h, 1f, 0f, 0f)
        val b0 = CollagePhotoRenderer.computeScreenBounds(t0)
        assertEquals(t0.leftPx, b0.leftPx, 0.01f)
        assertEquals(t0.topPx, b0.topPx, 0.01f)
        assertEquals(t0.leftPx + t0.widthPx, b0.rightPx, 0.01f)
        assertEquals(t0.topPx + t0.heightPx, b0.bottomPx, 0.01f)

        // 90 degrees swaps width and height of AABB
        val b90 = CollagePhotoRenderer.computeScreenBounds(baseItem.copy(rotationDeg = 90f), w, h, 1f, 0f, 0f)
        assertEquals(t0.heightPx, b90.widthPx, 0.05f)
        assertEquals(t0.widthPx, b90.heightPx, 0.05f)

        // 180 degrees keeps same width and height
        val b180 = CollagePhotoRenderer.computeScreenBounds(baseItem.copy(rotationDeg = 180f), w, h, 1f, 0f, 0f)
        assertEquals(t0.widthPx, b180.widthPx, 0.05f)
        assertEquals(t0.heightPx, b180.heightPx, 0.05f)

        // 45 degrees expands both width and height to (w + h) / sqrt(2)
        val b45 = CollagePhotoRenderer.computeScreenBounds(baseItem.copy(rotationDeg = 45f), w, h, 1f, 0f, 0f)
        val expected45 = ((t0.widthPx + t0.heightPx) / kotlin.math.sqrt(2.0)).toFloat()
        assertEquals(expected45, b45.widthPx, 0.1f)
        assertEquals(expected45, b45.heightPx, 0.1f)
    }

    @Test
    fun drawCollagePhotos_freehandPolygonPolaroid_rendersVisibleOutwardStickerBorderWithRoundJoinsAndExportParity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoColor = Color.rgb(20, 140, 220)
        val bgColor = Color.rgb(215, 200, 175)
        val photoFile = writeSolidPng(photoColor, width = 200, height = 200)
        val photoBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(photoColor)
        }

        // Centered isosceles triangle with a sharp top apex at normalized (0.5, 0.15)
        val trianglePoly = listOf(
            NormalizedPoint(0.5f, 0.15f),
            NormalizedPoint(0.85f, 0.85f),
            NormalizedPoint(0.15f, 0.85f)
        )
        val stickerItem = CollagePhotoItem(
            id = "ph_freehand_sticker",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = trianglePoly,
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID
        )
        val borderlessItem = stickerItem.copy(
            id = "ph_freehand_plain",
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_NONE
        )

        try {
            // 1. Low-res (400x400): photoW = 200, border = 6.4px; base y = 100 + 0.85 * 200 = 270; apex y = 100 + 0.15 * 200 = 130
            val lowRes = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            Canvas(lowRes).apply {
                drawColor(bgColor)
                CollagePhotoRenderer.drawCollagePhotos(this, listOf(stickerItem), 400f, 400f, drawShadow = false) { photoBmp }
            }
            try {
                // Inside triangle (200, 220): blue photo intact
                val insidePx = lowRes.getPixel(200, 220)
                assertTrue(
                    "Inside freehand polygon must show blue photo, got ${Integer.toHexString(insidePx)}",
                    Color.blue(insidePx) > 180 && Color.red(insidePx) < 60
                )
                // Just below bottom edge (200, 273) -> 3px outside polygon (< 6.4px border): pure white sticker border
                val belowEdgePx = lowRes.getPixel(200, 273)
                assertTrue(
                    "Outward sticker border below bottom edge must be visible white, got ${Integer.toHexString(belowEdgePx)}",
                    Color.red(belowEdgePx) > 245 && Color.green(belowEdgePx) > 245 && Color.blue(belowEdgePx) > 245
                )
                // Just above sharp apex (200, 127) -> 3px above apex (< 6.4px round join): pure white sticker border
                val aboveApexPx = lowRes.getPixel(200, 127)
                assertTrue(
                    "Outward sticker border above apex must be visible white, got ${Integer.toHexString(aboveApexPx)}",
                    Color.red(aboveApexPx) > 245 && Color.green(aboveApexPx) > 245 && Color.blue(aboveApexPx) > 245
                )
                // Round join check: 9px above apex (200, 121) > 6.4px radius -> must NOT have a sharp miter spike!
                val beyondApexRoundPx = lowRes.getPixel(200, 121)
                assertEquals(
                    "Sharp apex must use round join with no miter spike beyond border radius",
                    bgColor,
                    beyondApexRoundPx
                )
            } finally {
                lowRes.recycle()
            }

            // 2. High-res (1200x1200): photoW = 600, border = 19.2px (3x scale -> identical relative width)
            val highRes = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888)
            Canvas(highRes).apply {
                drawColor(bgColor)
                CollagePhotoRenderer.drawCollagePhotos(this, listOf(stickerItem), 1200f, 1200f, drawShadow = false) { photoBmp }
            }
            try {
                // Bottom edge at y = 300 + 0.85 * 600 = 810; 10px below (y = 820) must be white, 24px below (y = 834) must be bg
                val highResBorderPx = highRes.getPixel(600, 820)
                assertTrue(
                    "High-res sticker border must scale proportionally, got ${Integer.toHexString(highResBorderPx)}",
                    Color.red(highResBorderPx) > 245 && Color.green(highResBorderPx) > 245 && Color.blue(highResBorderPx) > 245
                )
                val highResOutsidePx = highRes.getPixel(600, 834)
                assertEquals("High-res pixel outside proportional sticker border must remain background", bgColor, highResOutsidePx)
            } finally {
                highRes.recycle()
            }

            // 3. Borderless freehand polygon has no white border outside polygon edge
            val plainBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            Canvas(plainBmp).apply {
                drawColor(bgColor)
                CollagePhotoRenderer.drawCollagePhotos(this, listOf(borderlessItem), 400f, 400f, drawShadow = false) { photoBmp }
            }
            try {
                assertEquals("Borderless freehand polygon must not draw white border", bgColor, plainBmp.getPixel(200, 273))
            } finally {
                plainBmp.recycle()
            }

            // 4. ExportEngine parity: exported bitmap shows identical visible white sticker border
            val tintedBg = 0xFFD7C8AFL
            val exported = ExportEngine.renderPageToBitmap(
                context = context,
                content = PageContent(photos = listOf(stickerItem), pageBackgroundArgb = tintedBg),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                width = 400,
                height = 400
            )
            try {
                val expBorderPx = exported.getPixel(200, 273)
                assertTrue(
                    "Exported freehand Polaroid photo must show white sticker border, got ${Integer.toHexString(expBorderPx)}",
                    Color.red(expBorderPx) > 245 && Color.green(expBorderPx) > 245 && Color.blue(expBorderPx) > 245
                )
                val expInsidePx = exported.getPixel(200, 220)
                assertTrue(
                    "Exported freehand Polaroid interior must show blue photo, got ${Integer.toHexString(expInsidePx)}",
                    Color.blue(expInsidePx) > 180 && Color.red(expInsidePx) < 60
                )
            } finally {
                exported.recycle()
            }
        } finally {
            photoBmp.recycle()
        }
    }

    @Test
    fun computePhotoGeometryAndScreenTransform_unifiesFullBleedSuppressionAndFreehandSymmetricPadding() {
        val canvasW = 1080f
        val canvasH = 1920f

        // 1. Full-bleed RECT photo with persisted BORDER_STYLE_POLAROID: border suppressed across geometry & screen transform
        val basePolaroid = CollagePhotoItem(
            id = "ph_full_polaroid",
            filePath = "mem://full",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 16f / 9f,
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID
        )
        val fullBleed = CollagePhotoRenderer.computeFillPageItem(basePolaroid, canvasW, canvasH)
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_POLAROID, fullBleed.borderStyle)
        assertTrue(CollagePhotoRenderer.isPhotoCoveringPage(fullBleed, canvasW, canvasH))
        assertFalse(CollagePhotoRenderer.hasPolaroidBorder(fullBleed, canvasW, canvasH))

        for (rot in listOf(0f, 180f)) {
            val rotatedFull = fullBleed.copy(rotationDeg = rot)
            val geom = CollagePhotoRenderer.computePhotoGeometry(rotatedFull, canvasW, canvasH)
            assertEquals("Full-bleed geometry must suppress border to 0", 0f, geom.border, 0.0001f)
            assertEquals(geom.innerRect, geom.outerRect)

            val scale = 4.0f
            val offsetX = -320f
            val offsetY = -480f
            val transform = CollagePhotoRenderer.computeScreenTransform(rotatedFull, canvasW, canvasH, scale, offsetX, offsetY)
            assertEquals("Full-bleed screen transform must have borderPx == 0", 0f, transform.borderPx, 0.0001f)
            assertEquals("Full-bleed RECT screen transform must have sharp corners (0px)", 0f, transform.cornerRadiusPx, 0.0001f)
            assertEquals(geom.photoW * scale, transform.widthPx, 0.01f)
            assertEquals(geom.photoH * scale, transform.heightPx, 0.01f)
            assertEquals(0.5f, transform.pivotFractionX, 0.0001f)
            assertEquals(0.5f, transform.pivotFractionY, 0.0001f)
        }

        // 2. Shrinking back via Fit Page automatically restores effective Polaroid border without losing borderStyle
        val fitted = CollagePhotoRenderer.computeFitPageItem(fullBleed, canvasW, canvasH)
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_POLAROID, fitted.borderStyle)
        assertFalse(CollagePhotoRenderer.isPhotoCoveringPage(fitted, canvasW, canvasH))
        assertTrue(CollagePhotoRenderer.hasPolaroidBorder(fitted, canvasW, canvasH))
        val fittedGeom = CollagePhotoRenderer.computePhotoGeometry(fitted, canvasW, canvasH)
        assertEquals(fittedGeom.photoW * 0.032f, fittedGeom.border, 0.01f)
        // Regular RECT Polaroid retains 2x bottom chin
        assertEquals(fittedGeom.photoH * 0.5f + fittedGeom.border * 2.0f, fittedGeom.outerRect.bottom, 0.01f)

        // 3. Freehand polygon Polaroid uses symmetric sticker padding (1x bottom, centered pivot)
        val freehandPolaroid = CollagePhotoItem(
            id = "ph_freehand_geom",
            filePath = "mem://freehand",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = listOf(
                NormalizedPoint(0.2f, 0.2f),
                NormalizedPoint(0.8f, 0.2f),
                NormalizedPoint(0.5f, 0.8f)
            ),
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID
        )
        val freehandGeom = CollagePhotoRenderer.computePhotoGeometry(freehandPolaroid, 1000f, 1000f)
        assertEquals(500f * 0.032f, freehandGeom.border, 0.01f)
        assertEquals(freehandGeom.photoH * 0.5f + freehandGeom.border, freehandGeom.outerRect.bottom, 0.01f)
        val freehandTransform = CollagePhotoRenderer.computeScreenTransform(freehandPolaroid, 1000f, 1000f, 4.0f, -200f, -150f)
        assertEquals(0.5f, freehandTransform.pivotFractionX, 0.0001f)
        assertEquals(0.5f, freehandTransform.pivotFractionY, 0.0001f)
        assertEquals(freehandGeom.border * 4.0f, freehandTransform.borderPx, 0.01f)
    }

    @Test
    fun buildFreehandOutlinePath_andHitTest_alignWithStickerBorderAndBorderlessPolygon() {
        val polyItem = CollagePhotoItem(
            id = "ph_outline",
            filePath = "mem://outline",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = listOf(
                NormalizedPoint(0.2f, 0.2f),
                NormalizedPoint(0.8f, 0.2f),
                NormalizedPoint(0.8f, 0.8f),
                NormalizedPoint(0.2f, 0.8f)
            ),
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID
        )
        val photoW = 200f
        val photoH = 200f
        val outset = 10f

        val plainPath = Path()
        assertTrue(CollagePhotoRenderer.buildFreehandOutlinePath(polyItem, photoW, photoH, 0f, plainPath, originX = 0f, originY = 0f))
        val plainBounds = RectF()
        plainPath.computeBounds(plainBounds, true)
        assertEquals(40f, plainBounds.left, 0.5f)
        assertEquals(40f, plainBounds.top, 0.5f)
        assertEquals(160f, plainBounds.right, 0.5f)
        assertEquals(160f, plainBounds.bottom, 0.5f)

        val expandedPath = Path()
        assertTrue(CollagePhotoRenderer.buildFreehandOutlinePath(polyItem, photoW, photoH, outset, expandedPath, originX = outset, originY = outset))
        val expandedBounds = RectF()
        expandedPath.computeBounds(expandedBounds, true)
        assertEquals(40f, expandedBounds.left, 1.0f)
        assertEquals(40f, expandedBounds.top, 1.0f)
        assertEquals(180f, expandedBounds.right, 1.0f)
        assertEquals(180f, expandedBounds.bottom, 1.0f)

        // Hit-test on 1000x1000 canvas: photoW = 500, border = 16; polygon spans [350, 650] x [350, 650]
        // Point (500, 658) is 8px outside bottom edge (inside 16px white sticker border)
        assertTrue(
            "Point inside visible white sticker border must hit Polaroid freehand photo",
            CollagePhotoRenderer.isPointInsidePhoto(polyItem, 500f, 658f, 1000f, 1000f)
        )
        assertFalse(
            "Point outside white sticker border must miss Polaroid freehand photo",
            CollagePhotoRenderer.isPointInsidePhoto(polyItem, 500f, 672f, 1000f, 1000f)
        )
        assertFalse(
            "Same sticker margin point must miss when borderStyle is NONE",
            CollagePhotoRenderer.isPointInsidePhoto(
                polyItem.copy(borderStyle = CollagePhotoRenderer.BORDER_STYLE_NONE),
                500f,
                658f,
                1000f,
                1000f
            )
        )
    }
}
