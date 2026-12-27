package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import org.junit.Assert.assertEquals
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
}
