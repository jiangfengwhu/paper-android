package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.model.BuiltInCover
import com.example.data.model.CoverArtType
import com.example.data.model.CoverCatalog
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertSame
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

        // Invalidate cover -> retains stale cover texture on next GL pass (zero white flash)
        manager.invalidateCover(journal.id)
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(1, manager.l0CoverCacheSize)
        assertFalse("Stale cover texture must not be deleted before replacement uploads", firstTexId in deleted)

        // Requesting again returns stale cover handle while triggering background re-render
        assertEquals(firstTexId, manager.getCoverTexture(journal))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(1, manager.l0CoverCacheSize)
        val secondTexId = manager.getCoverTexture(journal)
        assertNotEquals("Invalidated cover must upload a fresh GL texture", firstTexId, secondTexId)
        assertTrue("Old cover texture handle must be deleted once replaced on GL thread", firstTexId in deleted)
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

    private fun computePanelPixelDiffRatio(a: Bitmap, b: Bitmap, threshold: Int = 8): Double {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        val startX = (a.width * 0.14f).toInt().coerceAtLeast(1)
        var diffCount = 0
        var total = 0
        for (y in 0 until a.height step 2) {
            for (x in startX until a.width step 2) {
                val pa = a.getPixel(x, y)
                val pb = b.getPixel(x, y)
                val delta = abs(Color.red(pa) - Color.red(pb)) +
                    abs(Color.green(pa) - Color.green(pb)) +
                    abs(Color.blue(pa) - Color.blue(pb))
                if (delta >= threshold) {
                    diffCount++
                }
                total++
            }
        }
        return if (total == 0) 0.0 else diffCount.toDouble() / total.toDouble()
    }

    @Test
    fun proceduralClothTypes_renderSignificantlyDistinctPixelPatterns() {
        CoverBitmapFactory.clearThumbnailCache()
        val clothTypes = listOf(
            CoverArtType.SOLID_CLOTH,
            CoverArtType.LINEN_STRIPE,
            CoverArtType.ARCH_MINIMAL,
            CoverArtType.BOTANICAL_MINIMAL
        )
        val sharedPrimary = androidx.compose.ui.graphics.Color(0xFF5D7267)
        val sharedSecondary = androidx.compose.ui.graphics.Color(0xFF495D52)
        val sharedAccent = androidx.compose.ui.graphics.Color(0xFFE8D5A3)
        val sharedSpine = androidx.compose.ui.graphics.Color(0xFFECE7DF)

        val rendered = clothTypes.associateWith { type ->
            val cover = BuiltInCover(
                id = "test_cloth_${type.name}",
                title = type.name,
                type = type,
                primaryColor = sharedPrimary,
                secondaryColor = sharedSecondary,
                accentColor = sharedAccent,
                spineColor = sharedSpine,
                lightText = true
            )
            CoverBitmapFactory.renderBuiltInCoverThumbnail(
                context = context,
                builtIn = cover,
                width = 256,
                height = 350,
                includeTitle = false
            )
        }

        for (i in clothTypes.indices) {
            for (j in (i + 1) until clothTypes.size) {
                val typeA = clothTypes[i]
                val typeB = clothTypes[j]
                val diffRatio = computePanelPixelDiffRatio(rendered.getValue(typeA), rendered.getValue(typeB))
                assertTrue(
                    "Expected significant pixel difference between $typeA and $typeB, but diffRatio was $diffRatio",
                    diffRatio >= 0.06
                )
            }
        }
        CoverBitmapFactory.clearThumbnailCache()
    }

    @Test
    fun renderBuiltInCoverThumbnail_cachesByKeyAndRendersAllEightClothCovers() {
        CoverBitmapFactory.clearThumbnailCache()
        val clothCovers = CoverCatalog.builtInCovers.filter { it.drawableRes == null }
        assertEquals("Expected 8 built-in cloth covers in CoverCatalog", 8, clothCovers.size)

        clothCovers.forEach { cover ->
            val first = CoverBitmapFactory.renderBuiltInCoverThumbnail(
                context = context,
                builtIn = cover,
                width = 128,
                height = 176,
                includeTitle = false
            )
            val second = CoverBitmapFactory.renderBuiltInCoverThumbnail(
                context = context,
                builtIn = cover,
                width = 128,
                height = 176,
                includeTitle = false
            )
            assertEquals(128, first.width)
            assertEquals(176, first.height)
            assertSame("Repeated thumbnail request should return cached bitmap for ${cover.id}", first, second)
        }

        val sampleCloth = clothCovers.first()
        val withoutTitle = CoverBitmapFactory.renderBuiltInCoverThumbnail(
            context = context,
            builtIn = sampleCloth,
            width = 220,
            height = 300,
            includeTitle = false
        )
        val withTitle = CoverBitmapFactory.renderBuiltInCoverThumbnail(
            context = context,
            builtIn = sampleCloth,
            width = 220,
            height = 300,
            includeTitle = true,
            title = "京都手帐"
        )
        assertTrue(
            "Cloth cover with title should differ from titleless thumbnail",
            computePanelPixelDiffRatio(withoutTitle, withTitle, threshold = 10) > 0.005
        )
        CoverBitmapFactory.clearThumbnailCache()
    }

    @Test
    fun renderJournalCover_clothCoverRetainsDebossedTitleLayout() {
        val baseJournal = JournalEntity(
            id = "j-cloth-title",
            title = "",
            coverType = "BUILTIN",
            coverValue = "cloth_oat",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val blankTitleBmp = CoverBitmapFactory.renderJournalCover(context, baseJournal, width = 256, height = 350)
        val titledBmp = CoverBitmapFactory.renderJournalCover(
            context,
            baseJournal.copy(title = "2026 建筑速写"),
            width = 256,
            height = 350
        )
        try {
            assertTrue(
                "Debossed cloth cover title should visibly alter cover pixels",
                computePanelPixelDiffRatio(blankTitleBmp, titledBmp, threshold = 10) > 0.005
            )
        } finally {
            blankTitleBmp.recycle()
            titledBmp.recycle()
        }
    }
}
