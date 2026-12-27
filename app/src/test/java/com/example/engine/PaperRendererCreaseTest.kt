package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaperRendererCreaseTest {

    @Test
    fun `2D canvas paper background draws zero center vertical crease regardless of spread gutter flag`() {
        val width = 200
        val height = 150
        val plainBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val gutterBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

        PaperRenderer.drawPaperBackground(
            canvas = Canvas(plainBitmap),
            width = width.toFloat(),
            height = height.toFloat(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            isSpreadGutter = false
        )
        PaperRenderer.drawPaperBackground(
            canvas = Canvas(gutterBitmap),
            width = width.toFloat(),
            height = height.toFloat(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            isSpreadGutter = true
        )

        val centerX = width / 2
        val sampleYs = listOf(10, height / 4, height / 2, (height * 3) / 4, height - 10)
        for (y in sampleYs) {
            for (dx in -6..6) {
                assertEquals(
                    "Center pixel at (${centerX + dx}, $y) must have zero vertical crease darkening",
                    plainBitmap.getPixel(centerX + dx, y),
                    gutterBitmap.getPixel(centerX + dx, y)
                )
            }
        }
    }
}
