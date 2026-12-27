package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoverStudioAndSpineColorTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun createSolidBitmap(color: Int, width: Int = 128, height: Int = 180): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        return bmp
    }

    @Test
    fun extractCoordinatedSpineColor_producesMatteClothHueMatchingArtwork() {
        val blueArt = createSolidBitmap(Color.rgb(40, 120, 220))
        val greenArt = createSolidBitmap(Color.rgb(45, 170, 85))
        val warmArt = createSolidBitmap(Color.rgb(225, 110, 65))

        val blueSpine = CoverBitmapFactory.extractCoordinatedSpineColor(blueArt)
        val greenSpine = CoverBitmapFactory.extractCoordinatedSpineColor(greenArt)
        val warmSpine = CoverBitmapFactory.extractCoordinatedSpineColor(warmArt)

        assertNotEquals("Different artwork colors should produce distinct spine colors", blueSpine, greenSpine)
        assertNotEquals("Green and warm artwork should produce distinct spine colors", greenSpine, warmSpine)

        listOf(blueSpine, greenSpine, warmSpine).forEach { spine ->
            val hsv = FloatArray(3)
            Color.colorToHSV(spine, hsv)
            assertTrue("Spine saturation ${hsv[1]} should be clamped to matte cloth range", hsv[1] <= 0.45f)
            assertTrue("Spine value ${hsv[2]} should be in matte cloth range [0.21, 0.51]", hsv[2] in 0.21f..0.51f)
        }

        // Verify blue artwork yields a blue-dominant spine, green yields green-dominant, warm yields red-dominant
        assertTrue(Color.blue(blueSpine) >= Color.red(blueSpine))
        assertTrue(Color.green(greenSpine) >= Color.blue(greenSpine))
        assertTrue(Color.red(warmSpine) >= Color.blue(warmSpine))

        blueArt.recycle()
        greenArt.recycle()
        warmArt.recycle()
    }

    @Test
    fun resolveSpineColorForCover_missingOrCorruptCustomPhotoFallsBackToWarmCharcoal() {
        val missingSpine = CoverBitmapFactory.resolveSpineColorForCover(
            coverType = "CUSTOM_PHOTO",
            coverValue = "/nonexistent/path/missing_cover.png"
        )
        assertEquals(CoverBitmapFactory.FALLBACK_CUSTOM_SPINE_COLOR, missingSpine)
        assertNotEquals("Must not fall back to bright crimson red", Color.parseColor("#DC3023"), missingSpine)

        val corruptFile = File(context.cacheDir, "corrupt_cover_test.png")
        corruptFile.writeText("not-a-valid-image-binary")
        try {
            val corruptSpine = CoverBitmapFactory.resolveSpineColorForCover(
                coverType = "CUSTOM_PHOTO",
                coverValue = corruptFile.absolutePath
            )
            assertEquals(CoverBitmapFactory.FALLBACK_CUSTOM_SPINE_COLOR, corruptSpine)
        } finally {
            corruptFile.delete()
        }
    }

    @Test
    fun renderJournalCover_validAndMissingCustomPhotoRenderSafelyWithExpectedSpine() {
        val coverFile = File(context.cacheDir, "valid_custom_cover_test.png")
        val bmp = createSolidBitmap(Color.rgb(36, 130, 196), width = 160, height = 220)
        // Paint a slight gradient on right side while keeping left edge oceanic blue
        val paint = Paint().apply { color = Color.rgb(48, 150, 215) }
        Canvas(bmp).drawRect(80f, 0f, 160f, 220f, paint)
        FileOutputStream(coverFile).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()

        try {
            val expectedSpine = CoverBitmapFactory.resolveSpineColorForCover("CUSTOM_PHOTO", coverFile.absolutePath)
            assertNotEquals(CoverBitmapFactory.FALLBACK_CUSTOM_SPINE_COLOR, expectedSpine)
            assertTrue(
                "Resolved custom cover spine should match blue-toned coordinated spine",
                Color.blue(expectedSpine) > Color.red(expectedSpine)
            )

            val validJournal = JournalEntity(
                id = "j-custom-valid",
                title = "自定义海洋封面",
                coverType = "CUSTOM_PHOTO",
                coverValue = coverFile.absolutePath,
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = 0,
                createdAt = 1000L,
                updatedAt = 1000L
            )
            val renderedValid = CoverBitmapFactory.renderJournalCover(context, validJournal, width = 256, height = 350)
            assertEquals(256, renderedValid.width)
            assertEquals(350, renderedValid.height)
            renderedValid.recycle()

            val missingJournal = validJournal.copy(
                id = "j-custom-missing",
                coverValue = "/nonexistent/deleted_cover.png"
            )
            val renderedMissing = CoverBitmapFactory.renderJournalCover(context, missingJournal, width = 256, height = 350)
            assertEquals(256, renderedMissing.width)
            assertEquals(350, renderedMissing.height)
            renderedMissing.recycle()
        } finally {
            coverFile.delete()
        }
    }

    @Test
    fun lodTextureManager_invalidateCoverEvictsAndReuploadsWithoutHandleLeak() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nextTexId = 100
        val uploaded = mutableListOf<Int>()
        val deleted = mutableListOf<Int>()

        val manager = LodTextureManager(
            context = context,
            parsePageContent = { com.example.data.model.PageContent() },
            onTextureReady = {},
            glOps = object : GlTextureOps {
                override fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int {
                    val id = nextTexId++
                    uploaded += id
                    if (recycle && !bitmap.isRecycled) bitmap.recycle()
                    return id
                }

                override fun deleteTextures(textureIds: IntArray) {
                    textureIds.forEach { deleted += it }
                }
            },
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> createSolidBitmap(Color.DKGRAY, 32, 44) },
            pageRenderer = { _, _, _, _, _, _ -> createSolidBitmap(Color.WHITE, 32, 24) }
        )

        val journal = JournalEntity(
            id = "j-inv-1",
            title = "测试封面缓存",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 1000L
        )

        // First load populates L0 cover cache
        manager.getCoverTexture(journal)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(1, manager.l0CoverCacheSize)
        val firstTexId = manager.getCoverTexture(journal)
        assertEquals(uploaded.first(), firstTexId)

        // Invalidate cover -> next GL pass deletes old handle and removes entry
        manager.invalidateCover(journal.id)
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(0, manager.l0CoverCacheSize)
        assertTrue("Old cover texture handle must be deleted on GL thread", firstTexId in deleted)

        // Requesting again re-renders and uploads a fresh texture handle
        manager.getCoverTexture(journal)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(1, manager.l0CoverCacheSize)
        val secondTexId = manager.getCoverTexture(journal)
        assertNotEquals("Invalidated cover must upload a fresh GL texture", firstTexId, secondTexId)
        assertEquals("Live cover handles must match resident cache entries", 1, uploaded.size - deleted.size)
    }

    @Test
    fun calculateCoverInSampleSize_computesSafePowerOfTwoDownsampling() {
        // Invalid or small images stay at sampleSize = 1
        assertEquals(1, CoverBitmapFactory.calculateCoverInSampleSize(0, 0, 463, 700))
        assertEquals(1, CoverBitmapFactory.calculateCoverInSampleSize(320, 480, 463, 700))
        assertEquals(1, CoverBitmapFactory.calculateCoverInSampleSize(463, 700, 463, 700))

        // 2x image -> sampleSize = 2
        assertEquals(2, CoverBitmapFactory.calculateCoverInSampleSize(1000, 1500, 463, 700))

        // 12MP portrait & landscape camera photos -> sampleSize = 4 (16x memory reduction)
        assertEquals(4, CoverBitmapFactory.calculateCoverInSampleSize(3000, 4000, 463, 700))
        assertEquals(4, CoverBitmapFactory.calculateCoverInSampleSize(4000, 3000, 463, 700))

        // 48MP photo -> sampleSize = 8 (64x memory reduction)
        assertEquals(8, CoverBitmapFactory.calculateCoverInSampleSize(6000, 8000, 463, 700))

        // Extreme aspect-ratio panorama is still safely capped to avoid memory spikes
        val panoSample = CoverBitmapFactory.calculateCoverInSampleSize(12000, 500, 463, 700)
        assertTrue("Extreme panorama must be downsampled (was $panoSample)", panoSample >= 8)
    }

    @Test
    fun decodeDownsampledBitmapForSize_downsamplesLargeCustomCoverFile() {
        val largeFile = File(context.cacheDir, "large_custom_cover_downsample_test.png")
        val largeBmp = createSolidBitmap(Color.rgb(52, 118, 174), width = 1024, height = 1400)
        FileOutputStream(largeFile).use { out ->
            largeBmp.compress(Bitmap.CompressFormat.PNG, 90, out)
        }
        largeBmp.recycle()

        try {
            val decoded = CoverBitmapFactory.decodeDownsampledBitmapForSize(
                file = largeFile,
                reqWidth = 232,
                reqHeight = 350
            )
            assertTrue("Decoded downsampled bitmap should not be null", decoded != null)
            // 1024x1400 for 232x350 -> inSampleSize = 4 -> 256x350
            assertTrue(
                "Downsampled width ${decoded!!.width} should be strictly smaller than source 1024",
                decoded.width <= 512
            )
            assertTrue(
                "Downsampled height ${decoded.height} should be strictly smaller than source 1400",
                decoded.height <= 700
            )
            decoded.recycle()
        } finally {
            largeFile.delete()
        }
    }
}
