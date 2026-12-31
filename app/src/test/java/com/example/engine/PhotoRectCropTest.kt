package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.squareup.moshi.Moshi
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
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoRectCropTest {

    private fun createFourQuadrantBitmap(width: Int = 200, height: Int = 200): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = android.graphics.Paint()
        // Top-Left: Red
        paint.color = Color.rgb(220, 30, 30)
        canvas.drawRect(0f, 0f, width * 0.5f, height * 0.5f, paint)
        // Top-Right: Green
        paint.color = Color.rgb(30, 200, 50)
        canvas.drawRect(width * 0.5f, 0f, width.toFloat(), height * 0.5f, paint)
        // Bottom-Left: Blue
        paint.color = Color.rgb(30, 60, 220)
        canvas.drawRect(0f, height * 0.5f, width * 0.5f, height.toFloat(), paint)
        // Bottom-Right: Yellow
        paint.color = Color.rgb(235, 210, 30)
        canvas.drawRect(width * 0.5f, height * 0.5f, width.toFloat(), height.toFloat(), paint)
        return bmp
    }

    private fun writeFourQuadrantPng(width: Int = 200, height: Int = 200): File {
        val file = File.createTempFile("quadrant_crop_test_", ".png")
        file.deleteOnExit()
        val bmp = createFourQuadrantBitmap(width, height)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun legacyPageContentJsonWithoutCropFields_deserializesWithDefaultFullBounds() {
        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(PageContent::class.java)
        val legacyJson = """
            {
              "strokes": [],
              "photos": [
                {
                  "id": "ph_legacy",
                  "filePath": "/tmp/legacy.png",
                  "centerX": 0.5,
                  "centerY": 0.5,
                  "widthNorm": 0.45,
                  "aspectRatio": 1.3333,
                  "rotationDeg": 15.0,
                  "cropShape": "ROUNDED",
                  "borderStyle": "POLAROID"
                }
              ],
              "notes": []
            }
        """.trimIndent()

        val parsed = adapter.fromJson(legacyJson)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.photos.size)
        val photo = parsed.photos.first()
        assertEquals(0f, photo.cropLeft, 1e-5f)
        assertEquals(0f, photo.cropTop, 1e-5f)
        assertEquals(1f, photo.cropRight, 1e-5f)
        assertEquals(1f, photo.cropBottom, 1e-5f)
        assertFalse(CollagePhotoRenderer.hasRectCrop(photo))

        // Round-trip a cropped item and confirm bounds persist accurately
        val cropped = photo.copy(cropLeft = 0.15f, cropTop = 0.2f, cropRight = 0.85f, cropBottom = 0.9f)
        val roundTripped = adapter.fromJson(adapter.toJson(PageContent(photos = listOf(cropped))))!!
        val restored = roundTripped.photos.first()
        assertEquals(0.15f, restored.cropLeft, 1e-5f)
        assertEquals(0.20f, restored.cropTop, 1e-5f)
        assertEquals(0.85f, restored.cropRight, 1e-5f)
        assertEquals(0.90f, restored.cropBottom, 1e-5f)
        assertTrue(CollagePhotoRenderer.hasRectCrop(restored))
    }

    @Test
    fun applyRectCropDrag_allEightHandles_respectRotationZoomAndMinTenPercentSpan() {
        val canvasW = 1000f
        val canvasH = 1000f
        val base = CollagePhotoItem(
            id = "ph_8handle",
            filePath = "mem://8handle",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f, // 500x500 px on 1000x1000 canvas
            aspectRatio = 1.0f,
            rotationDeg = 0f
        )

        // 1. Unrotated drag on LEFT handle by +100 screen px at viewScale = 2.0 -> +50 canvas px = +0.10 cropLeft
        val leftCropped = CollagePhotoRenderer.applyRectCropDrag(
            startItem = base,
            handle = CollagePhotoRenderer.RectCropHandle.LEFT,
            screenDeltaX = 100f,
            screenDeltaY = 0f,
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            viewScale = 2.0f
        )
        assertEquals(0.10f, leftCropped.cropLeft, 1e-4f)
        assertEquals(1.00f, leftCropped.cropRight, 1e-4f)
        assertEquals(0.45f, leftCropped.widthNorm, 1e-4f)
        // Right edge stays anchored at x = 0.75 (centerX + widthNorm/2 = 0.525 + 0.225 = 0.75)
        assertEquals(0.75f, leftCropped.centerX + leftCropped.widthNorm * 0.5f, 1e-4f)

        // 2. Rotated 90 degrees: local +X points downward (+canvasY), local +Y points leftward (-canvasX)
        val rotated90 = base.copy(rotationDeg = 90f)
        val rightCroppedRot90 = CollagePhotoRenderer.applyRectCropDrag(
            startItem = rotated90,
            handle = CollagePhotoRenderer.RectCropHandle.RIGHT,
            screenDeltaX = 0f,
            screenDeltaY = -125f, // upward screen drag -> localDx = -50 canvas px at viewScale = 2.5 -> -0.10 cropRight
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            viewScale = 2.5f
        )
        assertEquals(0.90f, rightCroppedRot90.cropRight, 1e-4f)
        assertEquals(0.00f, rightCroppedRot90.cropLeft, 1e-4f)
        assertEquals(0.45f, rightCroppedRot90.widthNorm, 1e-4f)

        // 3. Rotated 35 degrees: drag along photo-local +X axis via BOTTOM_RIGHT corner
        val rot35 = base.copy(rotationDeg = 35f)
        val rad = Math.toRadians(35.0)
        // Move inward by 50 canvas px along -localX and -localY
        val localDx = -50f
        val localDy = -50f
        val canvasDx = (localDx * cos(rad) - localDy * sin(rad)).toFloat()
        val canvasDy = (localDx * sin(rad) + localDy * cos(rad)).toFloat()
        val cornerCropped = CollagePhotoRenderer.applyRectCropDrag(
            startItem = rot35,
            handle = CollagePhotoRenderer.RectCropHandle.BOTTOM_RIGHT,
            screenDeltaX = canvasDx * 1.5f,
            screenDeltaY = canvasDy * 1.5f,
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            viewScale = 1.5f
        )
        assertEquals(0.90f, cornerCropped.cropRight, 1e-3f)
        assertEquals(0.90f, cornerCropped.cropBottom, 1e-3f)

        // 4. Verify all remaining handles respond to inward drags
        val topCropped = CollagePhotoRenderer.applyRectCropDrag(base, CollagePhotoRenderer.RectCropHandle.TOP, 0f, 100f, canvasW, canvasH, 1f)
        assertEquals(0.20f, topCropped.cropTop, 1e-4f)
        val bottomCropped = CollagePhotoRenderer.applyRectCropDrag(base, CollagePhotoRenderer.RectCropHandle.BOTTOM, 0f, -100f, canvasW, canvasH, 1f)
        assertEquals(0.80f, bottomCropped.cropBottom, 1e-4f)
        val tlCropped = CollagePhotoRenderer.applyRectCropDrag(base, CollagePhotoRenderer.RectCropHandle.TOP_LEFT, 50f, 50f, canvasW, canvasH, 1f)
        assertEquals(0.10f, tlCropped.cropLeft, 1e-4f)
        assertEquals(0.10f, tlCropped.cropTop, 1e-4f)
        val trCropped = CollagePhotoRenderer.applyRectCropDrag(base, CollagePhotoRenderer.RectCropHandle.TOP_RIGHT, -50f, 50f, canvasW, canvasH, 1f)
        assertEquals(0.90f, trCropped.cropRight, 1e-4f)
        assertEquals(0.10f, trCropped.cropTop, 1e-4f)
        val blCropped = CollagePhotoRenderer.applyRectCropDrag(base, CollagePhotoRenderer.RectCropHandle.BOTTOM_LEFT, 50f, -50f, canvasW, canvasH, 1f)
        assertEquals(0.10f, blCropped.cropLeft, 1e-4f)
        assertEquals(0.90f, blCropped.cropBottom, 1e-4f)

        // 5. Extreme inward drag is clamped to MIN_CROP_SPAN (10%)
        val clamped = CollagePhotoRenderer.applyRectCropDrag(
            startItem = base,
            handle = CollagePhotoRenderer.RectCropHandle.TOP_LEFT,
            screenDeltaX = 5000f,
            screenDeltaY = 5000f,
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            viewScale = 1f
        )
        assertEquals(0.90f, clamped.cropLeft, 1e-4f)
        assertEquals(0.90f, clamped.cropTop, 1e-4f)
        assertEquals(1.00f, clamped.cropRight, 1e-4f)
        assertEquals(1.00f, clamped.cropBottom, 1e-4f)
        assertTrue(clamped.cropRight - clamped.cropLeft >= CollagePhotoRenderer.MIN_CROP_SPAN - 1e-5f)
        assertTrue(clamped.cropBottom - clamped.cropTop >= CollagePhotoRenderer.MIN_CROP_SPAN - 1e-5f)

        // 6. Reset crop restores full bounds and original frame footprint in place
        val reset = CollagePhotoRenderer.resetRectCrop(leftCropped, canvasW, canvasH)
        assertEquals(0f, reset.cropLeft, 1e-4f)
        assertEquals(0f, reset.cropTop, 1e-4f)
        assertEquals(1f, reset.cropRight, 1e-4f)
        assertEquals(1f, reset.cropBottom, 1e-4f)
        assertEquals(base.widthNorm, reset.widthNorm, 1e-3f)
        assertEquals(base.centerX, reset.centerX, 1e-3f)
        assertEquals(base.centerY, reset.centerY, 1e-3f)
    }

    @Test
    fun liveCanvasAndOffscreenExport_renderCroppedPhotoWith1To1Parity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pngFile = writeFourQuadrantPng(200, 200)
        val sourceBmp = createFourQuadrantBitmap(200, 200)

        // Crop strictly to Top-Right (Green) quadrant
        val croppedPhoto = CollagePhotoItem(
            id = "ph_green_quad",
            filePath = pngFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT,
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_NONE,
            cropLeft = 0.5f,
            cropTop = 0.0f,
            cropRight = 1.0f,
            cropBottom = 0.5f
        )

        val liveOut = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val exportOut = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(photos = listOf(croppedPhoto)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 400,
            height = 400
        )
        try {
            val liveCanvas = Canvas(liveOut)
            liveCanvas.drawColor(Color.WHITE)
            CollagePhotoRenderer.drawCollagePhotos(
                canvas = liveCanvas,
                photos = listOf(croppedPhoto),
                width = 400f,
                height = 400f,
                drawShadow = false
            ) { sourceBmp }

            // Center of cropped photo (200, 200) must be Green in BOTH live canvas and offscreen export
            val liveCenter = liveOut.getPixel(200, 200)
            val exportCenter = exportOut.getPixel(200, 200)
            assertTrue("Live center should be green, was ${Integer.toHexString(liveCenter)}", Color.green(liveCenter) > 160 && Color.red(liveCenter) < 60)
            assertTrue("Export center should be green, was ${Integer.toHexString(exportCenter)}", Color.green(exportCenter) > 160 && Color.red(exportCenter) < 60)
            assertEquals(Color.red(liveCenter), Color.red(exportCenter))
            assertEquals(Color.green(liveCenter), Color.green(exportCenter))
            assertEquals(Color.blue(liveCenter), Color.blue(exportCenter))

            // Corner inside cropped rect (130, 130) must also be Green (not Red/Blue/Yellow)
            val liveInner = liveOut.getPixel(130, 130)
            val exportInner = exportOut.getPixel(130, 130)
            assertTrue("Live inner corner should be green", Color.green(liveInner) > 160 && Color.red(liveInner) < 60)
            assertTrue("Export inner corner should be green", Color.green(exportInner) > 160 && Color.red(exportInner) < 60)

            // Outside cropped photo (60, 200) must remain paper white
            val liveOutside = liveOut.getPixel(60, 200)
            val exportOutside = exportOut.getPixel(60, 200)
            assertTrue("Live outside should be white", Color.red(liveOutside) > 240 && Color.green(liveOutside) > 240)
            assertTrue("Export outside should be white", Color.red(exportOutside) > 240 && Color.green(exportOutside) > 240)

            // Hit-test must match cropped bounds
            assertTrue(CollagePhotoRenderer.isPointInsidePhoto(croppedPhoto, 200f, 200f, 400f, 400f))
            assertFalse(CollagePhotoRenderer.isPointInsidePhoto(croppedPhoto, 60f, 200f, 400f, 400f))
        } finally {
            liveOut.recycle()
            exportOut.recycle()
            sourceBmp.recycle()
        }
    }

    @Test
    fun croppedPhoto_isCompatibleWithFillFitRotateRoundedPolaroidAndGhostPreview() {
        val croppedTall = CollagePhotoItem(
            id = "ph_combo",
            filePath = "mem://combo",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.25f,
            aspectRatio = 1.0f,
            cropLeft = 0.25f,
            cropTop = 0.0f,
            cropRight = 0.75f,
            cropBottom = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_ROUNDED,
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID
        )
        // Effective aspect ratio of 1:1 image cropped to 50% width x 100% height is 0.5
        assertEquals(0.5f, CollagePhotoRenderer.effectiveAspectRatio(croppedTall), 1e-4f)

        val srcRect = Rect()
        assertTrue(CollagePhotoRenderer.computeSourceBitmapRect(croppedTall, 200, 200, srcRect))
        assertEquals(Rect(50, 0, 150, 200), srcRect)

        // Fit page on 1000x1000 canvas for effective aspect 0.5 -> widthNorm = 0.5
        val fitted = CollagePhotoRenderer.computeFitPageItem(croppedTall, 1000f, 1000f)
        assertEquals(0.5f, fitted.widthNorm, 1e-3f)
        assertEquals(0.25f, fitted.cropLeft, 1e-4f)
        assertEquals(0.75f, fitted.cropRight, 1e-4f)

        // Fill page on 1000x1000 canvas for effective aspect 0.5 -> widthNorm = 1.0
        val filled = CollagePhotoRenderer.computeFillPageItem(croppedTall, 1000f, 1000f)
        assertEquals(1.0f, filled.widthNorm, 1e-3f)
        assertTrue(CollagePhotoRenderer.isPhotoCoveringPage(filled, 1000f, 1000f))

        // Crop ghost preview renders dimmed original outside cropped region
        val sourceBmp = createFourQuadrantBitmap(200, 200)
        val ghostOut = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(ghostOut)
            canvas.drawColor(Color.WHITE)
            CollagePhotoRenderer.drawCollagePhotos(
                canvas = canvas,
                photos = listOf(croppedTall.copy(borderStyle = CollagePhotoRenderer.BORDER_STYLE_NONE, cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT)),
                width = 400f,
                height = 400f,
                drawShadow = false,
                cropGhostPhotoId = croppedTall.id
            ) { sourceBmp }
            // Pixel at x=125, y=150 is outside innerRect [150..250] but inside fullRect [100..300] -> dimmed red, NOT pure white!
            val ghostPixel = ghostOut.getPixel(125, 150)
            assertTrue(
                "Expected dimmed ghost pixel outside crop rect (not pure white), got ${Integer.toHexString(ghostPixel)}",
                Color.green(ghostPixel) < 120 && Color.red(ghostPixel) > Color.green(ghostPixel)
            )
        } finally {
            ghostOut.recycle()
            sourceBmp.recycle()
        }
    }
}
