package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.CoverBitmapFactory
import com.example.ui.canvas.computeInlineNoteEditorAnchor
import com.example.ui.canvas.createCameraTempPhotoFile
import com.example.ui.canvas.deleteCameraTempFileQuietly
import com.example.ui.canvas.restorePendingCameraCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoExifAndNoteExportParityTest {

    private fun writeQuadrantJpeg(
        width: Int,
        height: Int,
        exifOrientation: Int
    ): File {
        val file = File.createTempFile("exif_quad_", ".jpg")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val halfW = width / 2f
        val halfH = height / 2f
        val paint = Paint()

        // Top-left: RED
        paint.color = Color.rgb(220, 30, 30)
        canvas.drawRect(0f, 0f, halfW, halfH, paint)
        // Top-right: GREEN
        paint.color = Color.rgb(30, 200, 40)
        canvas.drawRect(halfW, 0f, width.toFloat(), halfH, paint)
        // Bottom-left: BLUE
        paint.color = Color.rgb(30, 60, 220)
        canvas.drawRect(0f, halfH, halfW, height.toFloat(), paint)
        // Bottom-right: YELLOW
        paint.color = Color.rgb(230, 210, 30)
        canvas.drawRect(halfW, halfH, width.toFloat(), height.toFloat(), paint)

        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
        }
        bmp.recycle()

        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, exifOrientation.toString())
            saveAttributes()
        }
        return file
    }

    private fun assertRedDominant(pixel: Int, label: String) {
        assertTrue(
            "$label expected RED dominant, got (${Color.red(pixel)}, ${Color.green(pixel)}, ${Color.blue(pixel)})",
            Color.red(pixel) > 160 && Color.green(pixel) < 90 && Color.blue(pixel) < 90
        )
    }

    private fun assertGreenDominant(pixel: Int, label: String) {
        assertTrue(
            "$label expected GREEN dominant, got (${Color.red(pixel)}, ${Color.green(pixel)}, ${Color.blue(pixel)})",
            Color.green(pixel) > 150 && Color.red(pixel) < 90 && Color.blue(pixel) < 100
        )
    }

    private fun assertBlueDominant(pixel: Int, label: String) {
        assertTrue(
            "$label expected BLUE dominant, got (${Color.red(pixel)}, ${Color.green(pixel)}, ${Color.blue(pixel)})",
            Color.blue(pixel) > 160 && Color.red(pixel) < 90 && Color.green(pixel) < 110
        )
    }

    private fun assertYellowDominant(pixel: Int, label: String) {
        assertTrue(
            "$label expected YELLOW dominant, got (${Color.red(pixel)}, ${Color.green(pixel)}, ${Color.blue(pixel)})",
            Color.red(pixel) > 170 && Color.green(pixel) > 150 && Color.blue(pixel) < 90
        )
    }

    @Test
    fun collagePhotoRenderer_decodeSampledBitmap_correctsExif90_180_270() {
        // 1. EXIF ROTATE_90: landscape 240x120 -> portrait 120x240
        val file90 = writeQuadrantJpeg(240, 120, ExifInterface.ORIENTATION_ROTATE_90)
        val bmp90 = CollagePhotoRenderer.decodeSampledBitmap(file90.absolutePath, reqWidth = 120, reqHeight = 240)
        assertNotNull(bmp90)
        try {
            assertEquals(120, bmp90!!.width)
            assertEquals(240, bmp90.height)
            // After 90° CW: BL(Blue)->TL, TL(Red)->TR, TR(Green)->BR, BR(Yellow)->BL
            assertBlueDominant(bmp90.getPixel(30, 60), "ROTATE_90 TL")
            assertRedDominant(bmp90.getPixel(90, 60), "ROTATE_90 TR")
            assertYellowDominant(bmp90.getPixel(30, 180), "ROTATE_90 BL")
            assertGreenDominant(bmp90.getPixel(90, 180), "ROTATE_90 BR")
        } finally {
            bmp90?.recycle()
        }

        // Also verify maxDimension overload for ROTATE_90
        val bmp90Max = CollagePhotoRenderer.decodeSampledBitmap(file90.absolutePath, maxDimension = 240)
        assertNotNull(bmp90Max)
        try {
            assertTrue("Expected portrait height > width", bmp90Max!!.height > bmp90Max.width)
            assertBlueDominant(bmp90Max.getPixel(bmp90Max.width / 4, bmp90Max.height / 4), "ROTATE_90 maxDim TL")
        } finally {
            bmp90Max?.recycle()
        }

        // 2. EXIF ROTATE_180: landscape 240x120 -> landscape 240x120 inverted
        val file180 = writeQuadrantJpeg(240, 120, ExifInterface.ORIENTATION_ROTATE_180)
        val bmp180 = CollagePhotoRenderer.decodeSampledBitmap(file180.absolutePath, reqWidth = 240, reqHeight = 120)
        assertNotNull(bmp180)
        try {
            assertEquals(240, bmp180!!.width)
            assertEquals(120, bmp180.height)
            // After 180°: BR(Yellow)->TL, BL(Blue)->TR, TR(Green)->BL, TL(Red)->BR
            assertYellowDominant(bmp180.getPixel(60, 30), "ROTATE_180 TL")
            assertBlueDominant(bmp180.getPixel(180, 30), "ROTATE_180 TR")
            assertGreenDominant(bmp180.getPixel(60, 90), "ROTATE_180 BL")
            assertRedDominant(bmp180.getPixel(180, 90), "ROTATE_180 BR")
        } finally {
            bmp180?.recycle()
        }

        // 3. EXIF ROTATE_270: landscape 240x120 -> portrait 120x240
        val file270 = writeQuadrantJpeg(240, 120, ExifInterface.ORIENTATION_ROTATE_270)
        val bmp270 = CollagePhotoRenderer.decodeSampledBitmap(file270.absolutePath, reqWidth = 120, reqHeight = 240)
        assertNotNull(bmp270)
        try {
            assertEquals(120, bmp270!!.width)
            assertEquals(240, bmp270.height)
            // After 270° CW (90° CCW): TR(Green)->TL, BR(Yellow)->TR, TL(Red)->BL, BL(Blue)->BR
            assertGreenDominant(bmp270.getPixel(30, 60), "ROTATE_270 TL")
            assertYellowDominant(bmp270.getPixel(90, 60), "ROTATE_270 TR")
            assertRedDominant(bmp270.getPixel(30, 180), "ROTATE_270 BL")
            assertBlueDominant(bmp270.getPixel(90, 180), "ROTATE_270 BR")
        } finally {
            bmp270?.recycle()
        }
    }

    @Test
    fun coverBitmapFactory_decodeDownsampledBitmapForSize_correctsExifRotate90AndSpineColor() {
        // Landscape 600x300 JPEG with bottom half vivid BLUE and top half vivid RED, tagged ROTATE_90.
        // After 90° CW rotation, it becomes portrait 300x600 with LEFT edge BLUE and RIGHT edge RED.
        val coverFile = File.createTempFile("cover_exif90_", ".jpg").apply { deleteOnExit() }
        val raw = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        val paint = Paint()
        paint.color = Color.rgb(220, 40, 35) // Top half -> becomes RIGHT half after 90° CW
        canvas.drawRect(0f, 0f, 600f, 150f, paint)
        paint.color = Color.rgb(30, 70, 225) // Bottom half -> becomes LEFT (spine-adjacent) half after 90° CW
        canvas.drawRect(0f, 150f, 600f, 300f, paint)
        FileOutputStream(coverFile).use { out ->
            raw.compress(Bitmap.CompressFormat.JPEG, 96, out)
        }
        raw.recycle()

        ExifInterface(coverFile.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }

        val decoded = CoverBitmapFactory.decodeDownsampledBitmapForSize(
            file = coverFile,
            reqWidth = 300,
            reqHeight = 600
        )
        assertNotNull(decoded)
        try {
            assertEquals(300, decoded!!.width)
            assertEquals(600, decoded.height)
            assertBlueDominant(decoded.getPixel(50, 300), "Cover left spine-adjacent edge")
            assertRedDominant(decoded.getPixel(250, 300), "Cover right edge")

            // Spine color sampled by resolveSpineColorForCover must weight the upright left (blue) edge
            val spineFromCover = CoverBitmapFactory.resolveSpineColorForCover(
                coverType = "CUSTOM_PHOTO",
                coverValue = coverFile.absolutePath
            )
            assertTrue(
                "Expected blue-weighted spine color from upright left edge, got #${Integer.toHexString(spineFromCover)}",
                Color.blue(spineFromCover) > Color.red(spineFromCover)
            )
        } finally {
            decoded?.recycle()
        }
    }

    @Test
    fun cameraCaptureStateRestore_recoversFileAndFileProviderUriFromSavedPath() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = createCameraTempPhotoFile(context)
        try {
            // Empty 0-byte file must be rejected
            assertNull(restorePendingCameraCapture(context, tempFile.absolutePath))

            // Non-empty captured JPEG file must restore valid File + FileProvider Uri
            tempFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            val restored = restorePendingCameraCapture(context, tempFile.absolutePath)
            assertNotNull("Expected restored capture pair from saved path", restored)
            val (restoredFile, restoredUri) = restored!!
            assertEquals(tempFile.absolutePath, restoredFile.absolutePath)
            assertEquals("${context.packageName}.fileprovider", restoredUri.authority)

            // Null / blank / missing paths must return null safely
            assertNull(restorePendingCameraCapture(context, null))
            assertNull(restorePendingCameraCapture(context, "   "))
            assertNull(restorePendingCameraCapture(context, File(context.cacheDir, "missing_capture.jpg").absolutePath))
        } finally {
            deleteCameraTempFileQuietly(tempFile)
        }
    }

    @Test
    fun inlineNoteEditorAnchor_staysFixedWhenKeyboardOpensWithoutCollisionAndAvoidsBottomOverlap() {
        val containerW = 1080f
        val containerH = 2200f
        val anchorNormX = 0.18f
        val anchorNormY = 0.26f
        val staticX = (anchorNormX * containerW).roundToInt()
        val staticY = (anchorNormY * containerH).roundToInt()

        // Keyboard closed (availableHeight == containerHeight)
        val closedAnchor = computeInlineNoteEditorAnchor(
            anchorNormX = anchorNormX,
            anchorNormY = anchorNormY,
            containerWidthPx = containerW,
            containerHeightPx = containerH,
            availableWidthPx = containerW,
            availableHeightPx = containerH,
            viewScale = 1f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            minXPx = 48f,
            minYPx = 228f,
            minEditorWidthReservePx = 480f,
            toolbarReservePx = 192f,
            minEditorHeightReservePx = 192f
        )

        // Keyboard open (imePadding shrinks availableHeightPx from 2200 to 1200)
        val openAnchor = computeInlineNoteEditorAnchor(
            anchorNormX = anchorNormX,
            anchorNormY = anchorNormY,
            containerWidthPx = containerW,
            containerHeightPx = containerH,
            availableWidthPx = containerW,
            availableHeightPx = 1200f,
            viewScale = 1f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            minXPx = 48f,
            minYPx = 36f,
            minEditorWidthReservePx = 480f,
            toolbarReservePx = 192f,
            minEditorHeightReservePx = 192f
        )

        // Anchor must match static FloatingTextNoteItem without jumping upward
        assertEquals(staticX, closedAnchor.xPx)
        assertEquals(staticY, closedAnchor.yPx)
        assertEquals(staticX, openAnchor.xPx)
        assertEquals(staticY, openAnchor.yPx)

        // Bottom-placed note that WOULD collide with keyboard/toolbar must shift upward to maxY
        val bottomCollisionAnchor = computeInlineNoteEditorAnchor(
            anchorNormX = 0.18f,
            anchorNormY = 0.78f,
            containerWidthPx = containerW,
            containerHeightPx = containerH,
            availableWidthPx = containerW,
            availableHeightPx = 1200f,
            viewScale = 1f,
            viewOffsetX = 0f,
            viewOffsetY = 0f,
            minXPx = 48f,
            minYPx = 36f,
            minEditorWidthReservePx = 480f,
            toolbarReservePx = 192f,
            minEditorHeightReservePx = 192f
        )
        val expectedMaxY = (1200f - 192f - 192f).roundToInt()
        assertEquals(expectedMaxY, bottomCollisionAnchor.yPx)
    }

    @Test
    fun exportEngine_rightAlignedBodyChecklistAndBulletNotes_wrapWithinCanvasBounds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val canvasW = 800
        val canvasH = 1200
        val scale = ExportEngine.computeNoteCanvasScale(canvasW.toFloat())
        val padX = ExportEngine.NOTE_BOX_PAD_X_UNITS * scale
        val boxLeft = 0.65f * canvasW

        // Verify computeNoteMaxTextWidthPx never exceeds remaining canvas right space
        val bodyMaxW = ExportEngine.computeNoteMaxTextWidthPx(
            boxLeft = boxLeft,
            canvasWidth = canvasW.toFloat(),
            scale = scale,
            padX = padX,
            leadingDecorationWidth = 0f,
            defaultWidthRatio = 0.76f,
            minWrapWidthPx = 100
        )
        assertTrue(
            "Body note right edge ${boxLeft + padX * 2f + bodyMaxW} must stay within canvas width $canvasW",
            boxLeft + padX * 2f + bodyMaxW <= canvasW.toFloat()
        )

        val checklistGap = 32f
        val checklistMaxW = ExportEngine.computeNoteMaxTextWidthPx(
            boxLeft = boxLeft,
            canvasWidth = canvasW.toFloat(),
            scale = scale,
            padX = padX,
            leadingDecorationWidth = checklistGap,
            defaultWidthRatio = 0.72f,
            minWrapWidthPx = 80
        )
        assertTrue(
            "Checklist note right edge ${boxLeft + padX * 2f + checklistGap + checklistMaxW} must stay within canvas width $canvasW",
            boxLeft + padX * 2f + checklistGap + checklistMaxW <= canvasW.toFloat()
        )

        val rightBodyNote = CanvasTextNote(
            id = "n_right_body",
            text = "这是一段放在画布右侧的长正文便签内容，用于验证导出图片时自动换行且不被右边界裁切。",
            x = 0.65f,
            y = 0.08f,
            colorArgb = 0xFF1A1A1AL,
            fontSizeSp = 18f,
            fontStyle = NoteFontStyle.SANS.name,
            backgroundTintArgb = 0xFF2B6CB0L,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val rightChecklistNote = CanvasTextNote(
            id = "n_right_check",
            text = "- [ ] 靠右待办清单第一条非常长的描述文本需要正确换行\n- [x] 靠右已完成条目同样不能越过画布右边界",
            x = 0.65f,
            y = 0.42f,
            colorArgb = 0xFF1A1A1AL,
            fontSizeSp = 16f,
            fontStyle = NoteFontStyle.SANS.name,
            backgroundTintArgb = 0xFF2B6CB0L,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val rightBulletNote = CanvasTextNote(
            id = "n_right_bullet",
            text = "• 靠右项目符号要点包含足够长的说明文字用于触发自动折行",
            x = 0.65f,
            y = 0.72f,
            colorArgb = 0xFF1A1A1AL,
            fontSizeSp = 16f,
            fontStyle = NoteFontStyle.SANS.name,
            backgroundTintArgb = 0xFF2B6CB0L,
            blockStyle = NoteBlockStyle.BULLET.name
        )

        val rendered = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(notes = listOf(rightBodyNote, rightChecklistNote, rightBulletNote)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = canvasW,
            height = canvasH
        )
        try {
            // Right-most edge column (canvasW - 1) must stay pure white paper with zero note bleed/clipping
            for (y in 0 until canvasH step 4) {
                val edgePixel = rendered.getPixel(canvasW - 1, y)
                assertTrue(
                    "Right edge pixel at y=$y should remain pure white paper, got #${Integer.toHexString(edgePixel)}",
                    Color.red(edgePixel) > 240 && Color.green(edgePixel) > 240 && Color.blue(edgePixel) > 240
                )
            }

            // Verify body note actually rendered inside [boxLeft, canvasW - 2] and wrapped onto multiple lines
            var minNoteY = Int.MAX_VALUE
            var maxNoteY = Int.MIN_VALUE
            for (y in 80 until 450) {
                val sample = rendered.getPixel((boxLeft + 40f).roundToInt(), y)
                if (Color.blue(sample) > 140 && Color.red(sample) < 100) {
                    minNoteY = minOf(minNoteY, y)
                    maxNoteY = maxOf(maxNoteY, y)
                }
            }
            assertTrue("Expected right-aligned body note to render on canvas", maxNoteY > minNoteY)
            assertTrue(
                "Expected right-aligned body note to wrap across multiple lines (height=${maxNoteY - minNoteY}px)",
                (maxNoteY - minNoteY) > 100
            )
        } finally {
            rendered.recycle()
        }
    }
}
