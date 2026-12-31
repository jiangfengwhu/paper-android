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
import com.example.ui.components.computeCoverLiveCropTransform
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
    fun renderJournalCover_clothCoverDefaultsToTitlelessAndSupportsOptionalTitleSwitch() {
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
        val defaultTitlelessBmp = CoverBitmapFactory.renderJournalCover(
            context,
            baseJournal.copy(title = "2026 建筑速写"),
            width = 256,
            height = 350
        )
        val enabledTitleBmp = CoverBitmapFactory.renderJournalCover(
            context,
            baseJournal.copy(title = "2026 建筑速写", coverShowTitle = true),
            width = 256,
            height = 350
        )
        try {
            assertEquals(
                "Default procedural cloth cover (coverShowTitle = false) must omit baked title",
                0.0,
                computePanelPixelDiffRatio(blankTitleBmp, defaultTitlelessBmp, threshold = 4),
                0.0001
            )
            assertTrue(
                "Enabling coverShowTitle = true must render debossed cloth cover title",
                computePanelPixelDiffRatio(defaultTitlelessBmp, enabledTitleBmp, threshold = 10) > 0.005
            )
        } finally {
            blankTitleBmp.recycle()
            defaultTitlelessBmp.recycle()
            enabledTitleBmp.recycle()
        }
    }

    @Test
    fun clampCoverCrop_clampsScaleOffsetsPreventsExposedEdgesAndHandlesNonFiniteInputs() {
        // Landscape photo in portrait cover panel
        val panelW = 512f * (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO)
        val panelH = 700f

        // Extreme pan & out-of-range scale should clamp cleanly without exposing panel edges
        val clampedHigh = CoverBitmapFactory.clampCoverCrop(
            srcWidth = 1600f,
            srcHeight = 900f,
            panelWidth = panelW,
            panelHeight = panelH,
            scale = 99f,
            offsetX = 10f,
            offsetY = -10f
        )
        assertEquals(CoverBitmapFactory.MAX_COVER_CROP_SCALE, clampedHigh.scale, 0.0001f)
        assertTrue("dstRect.left (${clampedHigh.dstRect.left}) must be <= 0", clampedHigh.dstRect.left <= 0.01f)
        assertTrue("dstRect.top (${clampedHigh.dstRect.top}) must be <= 0", clampedHigh.dstRect.top <= 0.01f)
        assertTrue("dstRect.right (${clampedHigh.dstRect.right}) must be >= panelW", clampedHigh.dstRect.right >= panelW - 0.01f)
        assertTrue("dstRect.bottom (${clampedHigh.dstRect.bottom}) must be >= panelH", clampedHigh.dstRect.bottom >= panelH - 0.01f)

        // Sub-1 scale and NaN/Infinity values fall back safely
        val clampedInvalid = CoverBitmapFactory.clampCoverCrop(
            srcWidth = 1200f,
            srcHeight = 1600f,
            panelWidth = panelW,
            panelHeight = panelH,
            scale = Float.NaN,
            offsetX = Float.POSITIVE_INFINITY,
            offsetY = Float.NEGATIVE_INFINITY
        )
        assertEquals(CoverBitmapFactory.DEFAULT_COVER_CROP_SCALE, clampedInvalid.scale, 0.0001f)
        assertEquals(0f, clampedInvalid.offsetX, 0.0001f)
        assertEquals(0f, clampedInvalid.offsetY, 0.0001f)
        assertTrue(clampedInvalid.dstRect.left <= 0.01f && clampedInvalid.dstRect.right >= panelW - 0.01f)
        assertTrue(clampedInvalid.dstRect.top <= 0.01f && clampedInvalid.dstRect.bottom >= panelH - 0.01f)
    }

    @Test
    fun renderJournalCover_customPhoto2DPreviewAnd3DTextureHave1To1CropParity() {
        CoverBitmapFactory.clearThumbnailCache()
        val photoFile = File(context.cacheDir, "crop_parity_quadrant_test.png")
        // Create a landscape 4-quadrant high-contrast image:
        // Top-Left = Red, Top-Right = Green, Bottom-Left = Blue, Bottom-Right = Yellow
        val srcBmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val c = Canvas(srcBmp)
        val p = Paint()
        p.color = Color.rgb(220, 45, 45); c.drawRect(0f, 0f, 320f, 180f, p)
        p.color = Color.rgb(45, 195, 75); c.drawRect(320f, 0f, 640f, 180f, p)
        p.color = Color.rgb(45, 95, 225); c.drawRect(0f, 180f, 320f, 360f, p)
        p.color = Color.rgb(235, 200, 40); c.drawRect(320f, 180f, 640f, 360f, p)
        FileOutputStream(photoFile).use { out ->
            srcBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        srcBmp.recycle()

        try {
            val topLeftCropped = JournalEntity(
                id = "j-crop-parity",
                title = "构图一致性测试",
                coverType = "CUSTOM_PHOTO",
                coverValue = photoFile.absolutePath,
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = 0,
                createdAt = 1000L,
                updatedAt = 1000L,
                coverCropScale = 2.0f,
                coverCropOffsetX = 0.75f,
                coverCropOffsetY = 0.35f
            )
            val bottomRightCropped = topLeftCropped.copy(
                coverCropOffsetX = -0.75f,
                coverCropOffsetY = -0.35f
            )

            val preview2D = CoverBitmapFactory.renderJournalCover(context, topLeftCropped, width = 256, height = 350)
            val texture3D = CoverBitmapFactory.renderJournalCover(context, topLeftCropped, width = 512, height = 700)
            val shifted2D = CoverBitmapFactory.renderJournalCover(context, bottomRightCropped, width = 256, height = 350)

            try {
                // Compare 2D preview (256x350) and 3D texture (512x700) at corresponding panel coordinates (2x scale)
                val panelStartX2D = (256f * CoverBitmapFactory.SPINE_WIDTH_RATIO).toInt() + 6
                var mismatched = 0
                var total = 0
                for (y in 8 until 342 step 4) {
                    for (x in panelStartX2D until 250 step 4) {
                        val p2d = preview2D.getPixel(x, y)
                        val p3d = texture3D.getPixel(x * 2, y * 2)
                        val diff = abs(Color.red(p2d) - Color.red(p3d)) +
                            abs(Color.green(p2d) - Color.green(p3d)) +
                            abs(Color.blue(p2d) - Color.blue(p3d))
                        if (diff > 18) mismatched++
                        total++
                    }
                }
                val mismatchRatio = mismatched.toDouble() / total.toDouble()
                assertTrue(
                    "2D preview and 3D texture crop must match 1:1 (mismatchRatio=$mismatchRatio)",
                    mismatchRatio < 0.01
                )

                // Verify top-left crop actually displays the red quadrant in panel center,
                // while bottom-right crop displays the yellow quadrant
                val center2DTopLeft = preview2D.getPixel(140, 175)
                assertTrue(
                    "Top-left crop center should be red-dominant, got R=${Color.red(center2DTopLeft)} G=${Color.green(center2DTopLeft)} B=${Color.blue(center2DTopLeft)}",
                    Color.red(center2DTopLeft) > 180 && Color.green(center2DTopLeft) < 90
                )
                val center2DBottomRight = shifted2D.getPixel(140, 175)
                assertTrue(
                    "Bottom-right crop center should be yellow-dominant, got R=${Color.red(center2DBottomRight)} G=${Color.green(center2DBottomRight)} B=${Color.blue(center2DBottomRight)}",
                    Color.red(center2DBottomRight) > 180 && Color.green(center2DBottomRight) > 160 && Color.blue(center2DBottomRight) < 90
                )
            } finally {
                preview2D.recycle()
                texture3D.recycle()
                shifted2D.recycle()
            }
        } finally {
            photoFile.delete()
            CoverBitmapFactory.clearThumbnailCache()
        }
    }

    @Test
    fun lodTextureManager_buildCoverSignatureInvalidatesOnCropOrTitleToggleChange() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nextTexId = 200
        val uploaded = mutableListOf<Int>()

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

                override fun deleteTextures(textureIds: IntArray) = Unit
            },
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> createSolidBitmap(Color.GRAY, 32, 44) },
            pageRenderer = { _, _, _, _, _, _ -> createSolidBitmap(Color.WHITE, 32, 24) }
        )

        val base = JournalEntity(
            id = "j-sig-1",
            title = "签名测试",
            coverType = "CUSTOM_PHOTO",
            coverValue = "/tmp/sample.jpg",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 1000L
        )

        val sigBase = manager.buildCoverSignature(base)
        assertNotEquals(sigBase, manager.buildCoverSignature(base.copy(coverCropScale = 1.8f)))
        assertNotEquals(sigBase, manager.buildCoverSignature(base.copy(coverCropOffsetX = 0.15f)))
        assertNotEquals(sigBase, manager.buildCoverSignature(base.copy(coverCropOffsetY = -0.12f)))
        assertNotEquals(sigBase, manager.buildCoverSignature(base.copy(coverShowTitle = true)))

        // Trigger initial upload
        manager.getCoverTexture(base)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val firstTex = manager.getCoverTexture(base)

        // Updating crop scale alone must invalidate texture and trigger a fresh upload
        val cropped = base.copy(coverCropScale = 2.0f, coverCropOffsetX = 0.1f)
        manager.getCoverTexture(cropped)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val secondTex = manager.getCoverTexture(cropped)
        assertNotEquals("Changing crop metadata must upload a fresh GL cover texture", firstTex, secondTex)

        // Updating coverShowTitle alone must also invalidate and trigger a fresh upload
        val withTitle = cropped.copy(coverShowTitle = true)
        manager.getCoverTexture(withTitle)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val thirdTex = manager.getCoverTexture(withTitle)
        assertNotEquals("Changing coverShowTitle must upload a fresh GL cover texture", secondTex, thirdTex)
    }

    @Test
    fun extractCoordinatedSpineColor_cachesByFileMetadataAcrossCropChangesAndInvalidatesOnModification() {
        CoverBitmapFactory.clearThumbnailCache()
        CoverBitmapFactory.resetSpineColorExtractionCountForTest()
        val photoFile = File(context.cacheDir, "spine_color_cache_test.png")
        val blueBmp = createSolidBitmap(Color.rgb(32, 118, 214), width = 320, height = 440)
        FileOutputStream(photoFile).use { out ->
            blueBmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        blueBmp.recycle()

        try {
            val resolvedSpine = CoverBitmapFactory.resolveSpineColorForCover(
                coverType = "CUSTOM_PHOTO",
                coverValue = photoFile.absolutePath
            )
            assertEquals(
                "Initial resolveSpineColorForCover should extract spine color once",
                1,
                CoverBitmapFactory.spineColorExtractionCountForTest
            )

            val baseJournal = JournalEntity(
                id = "j-spine-cache",
                title = "书脊配色缓存测试",
                coverType = "CUSTOM_PHOTO",
                coverValue = photoFile.absolutePath,
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = 0,
                createdAt = 1000L,
                updatedAt = 1000L
            )
            val cropVariants = listOf(
                Triple(1.0f, 0.0f, 0.0f),
                Triple(1.5f, 0.12f, -0.08f),
                Triple(2.4f, -0.20f, 0.15f),
                Triple(3.2f, 0.05f, 0.10f)
            )
            cropVariants.forEach { (scale, offX, offY) ->
                val rendered = CoverBitmapFactory.renderJournalCover(
                    context = context,
                    journal = baseJournal.copy(
                        coverCropScale = scale,
                        coverCropOffsetX = offX,
                        coverCropOffsetY = offY
                    ),
                    width = 256,
                    height = 350
                )
                rendered.recycle()
            }
            assertEquals(
                "Repeated crop renders for the same photo must reuse cached spine color without rescanning",
                1,
                CoverBitmapFactory.spineColorExtractionCountForTest
            )

            // Overwrite file with warm orange artwork and advance mtime to invalidate metadata cache key
            val previousModified = photoFile.lastModified()
            val warmBmp = createSolidBitmap(Color.rgb(228, 108, 48), width = 360, height = 480)
            FileOutputStream(photoFile).use { out ->
                warmBmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            warmBmp.recycle()
            photoFile.setLastModified(previousModified + 5_000L)

            val updatedSpine = CoverBitmapFactory.resolveSpineColorForCover(
                coverType = "CUSTOM_PHOTO",
                coverValue = photoFile.absolutePath
            )
            assertEquals(
                "Modified photo metadata must miss cache and re-extract spine color",
                2,
                CoverBitmapFactory.spineColorExtractionCountForTest
            )
            assertNotEquals("Updated warm photo should yield a new spine color", resolvedSpine, updatedSpine)
            assertTrue(Color.red(updatedSpine) > Color.blue(updatedSpine))
        } finally {
            photoFile.delete()
            CoverBitmapFactory.clearThumbnailCache()
        }
    }

    @Test
    fun computeCoverLiveCropTransform_matchesDrawCroppedCoverBitmapGeometry() {
        val panelW = 256f * (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO)
        val panelH = 350f
        val testCases = listOf(
            // Landscape, portrait, square, extreme out-of-bounds offsets
            floatArrayOf(1600f, 900f, 1.0f, 0.25f, 0.0f),
            floatArrayOf(1600f, 900f, 2.3f, -0.45f, 0.30f),
            floatArrayOf(900f, 1600f, 1.8f, 0.15f, -0.35f),
            floatArrayOf(1000f, 1000f, 3.5f, 2.0f, -2.0f)
        )

        testCases.forEach { tc ->
            val srcW = tc[0]
            val srcH = tc[1]
            val scale = tc[2]
            val offsetX = tc[3]
            val offsetY = tc[4]

            val clamped = CoverBitmapFactory.clampCoverCrop(
                srcWidth = srcW,
                srcHeight = srcH,
                panelWidth = panelW,
                panelHeight = panelH,
                scale = scale,
                offsetX = offsetX,
                offsetY = offsetY
            )
            val gpuTransform = computeCoverLiveCropTransform(
                srcWidth = srcW,
                srcHeight = srcH,
                panelWidth = panelW,
                panelHeight = panelH,
                cropScale = scale,
                cropOffsetX = offsetX,
                cropOffsetY = offsetY
            )

            // Simulate Compose ContentScale.Crop + graphicsLayer(scale, translation) around panel center
            val baseScale = maxOf(panelW / srcW, panelH / srcH)
            val cropLeft = (panelW - srcW * baseScale) * 0.5f
            val cropTop = (panelH - srcH * baseScale) * 0.5f
            val cropRight = cropLeft + srcW * baseScale
            val cropBottom = cropTop + srcH * baseScale

            val cx = panelW * 0.5f
            val cy = panelH * 0.5f
            val gpuLeft = cx + (cropLeft - cx) * gpuTransform.scale + gpuTransform.translationX
            val gpuTop = cy + (cropTop - cy) * gpuTransform.scale + gpuTransform.translationY
            val gpuRight = cx + (cropRight - cx) * gpuTransform.scale + gpuTransform.translationX
            val gpuBottom = cy + (cropBottom - cy) * gpuTransform.scale + gpuTransform.translationY

            assertEquals(clamped.dstRect.left, gpuLeft, 0.01f)
            assertEquals(clamped.dstRect.top, gpuTop, 0.01f)
            assertEquals(clamped.dstRect.right, gpuRight, 0.01f)
            assertEquals(clamped.dstRect.bottom, gpuBottom, 0.01f)
        }
    }
}
