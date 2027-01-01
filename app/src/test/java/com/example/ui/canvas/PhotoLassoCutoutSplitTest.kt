package com.example.ui.canvas

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NormalizedPoint
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.CollagePhotoRenderer
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.ui.InkPaperViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhotoLassoCutoutSplitTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
        CanvasRulerSelection.resetForTest()
    }

    @After
    fun tearDown() {
        CanvasRulerSelection.resetForTest()
        Dispatchers.resetMain()
    }

    private fun createViewModel(): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            pageSaveDebounceMillis = 0L
            lastLocationSaver = { _, _ -> }
            pageContentSaver = { _, _ -> }
        }
    }

    private fun pageEntity(
        vm: InkPaperViewModel,
        pageId: String,
        content: PageContent
    ): PageEntity = PageEntity(
        id = pageId,
        journalId = "j_photo_split",
        pageIndex = 0,
        title = "Page $pageId",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        contentJson = vm.repository.serializePageContent(content),
        updatedAt = 1000L
    )

    private fun writeSolidPng(color: Int, width: Int = 200, height: Int = 200): File {
        val file = File.createTempFile("photo_cutout_split_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun rectLasso(left: Float, top: Float, right: Float, bottom: Float): List<StrokePoint> = listOf(
        StrokePoint(left, top, 0.5f),
        StrokePoint(right, top, 0.5f),
        StrokePoint(right, bottom, 0.5f),
        StrokePoint(left, bottom, 0.5f)
    )

    @Test
    fun partialLassoSplit_retainsRemnantWithCutoutHoleAndCreatesDistinctCutout() {
        // Photo occupies [0.2, 0.8] x [0.2, 0.8] on 1000x1000 canvas
        val photo = CollagePhotoItem(
            id = "ph_base",
            filePath = "mem://base",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.6f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT
        )
        // Cut out center square [0.4, 0.6] x [0.4, 0.6]
        val result = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(photo),
            lassoPolygon = rectLasso(0.40f, 0.40f, 0.60f, 0.60f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )

        assertTrue(result.didModifyPhotos)
        assertEquals(2, result.updatedPhotos.size)
        assertEquals(setOf("ph_base"), result.hitOriginalPhotoIds)
        assertEquals(1, result.selectedPhotoIds.size)

        val remnant = result.updatedPhotos[0]
        val cutout = result.updatedPhotos[1]
        assertEquals("ph_base", remnant.id)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_RECT, remnant.cropShape)
        assertEquals(1, remnant.cutoutHoles.size)
        assertTrue(remnant.cutoutHoles.single().size in 3..LassoStrokeGeometry.MAX_CUTOUT_HOLE_VERTICES)

        assertNotEquals("ph_base", cutout.id)
        assertEquals(setOf(cutout.id), result.selectedPhotoIds)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON, cutout.cropShape)
        assertNotNull(cutout.cropPolygon)
        assertTrue(cutout.cutoutHoles.isEmpty())
    }

    @Test
    fun transientSplit_clearSelectionWithoutTransform_rollsBackLosslesslyWithoutPollutingUndoStack() = runTest(testDispatcher) {
        val vm = createViewModel()
        val photo = CollagePhotoItem(
            id = "ph_lossless",
            filePath = "mem://lossless",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.6f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT
        )
        val page = pageEntity(vm, "page_lossless", PageContent(photos = listOf(photo)))
        vm.pageLoader = { if (it == "page_lossless") page else null }
        vm.openPageCanvas("j_photo_split", "page_lossless")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)

        assertFalse(vm.canUndo.value)
        assertFalse(vm.canRedo.value)

        // Partial lasso creates transient split visible immediately on canvas
        vm.selectStrokesByLassoPolygon(rectLasso(0.40f, 0.40f, 0.60f, 0.60f), 1000f, 1000f)
        advanceUntilIdle()

        assertEquals(2, vm.livePageContent.value.photos.size)
        assertEquals(1, vm.toolState.value.selectedLassoPhotoIds.size)
        assertFalse("Transient split must not push an undo step before transform", vm.canUndo.value)

        // Tap outside to drop selection without moving -> lossless rollback
        vm.clearLassoSelection()
        advanceUntilIdle()

        assertEquals(1, vm.livePageContent.value.photos.size)
        val restored = vm.livePageContent.value.photos.single()
        assertEquals("ph_lossless", restored.id)
        assertTrue("Restored photo must have no cutout holes", restored.cutoutHoles.isEmpty())
        assertNull(restored.cropPolygon)
        assertTrue(vm.toolState.value.selectedLassoPhotoIds.isEmpty())
        assertFalse("Rollback must not pollute undo stack", vm.canUndo.value)
        assertFalse("Rollback must not pollute redo stack", vm.canRedo.value)

        // Also verify setLassoSelection(emptySet()) triggers the exact same lossless rollback
        vm.selectStrokesByLassoPolygon(rectLasso(0.40f, 0.40f, 0.60f, 0.60f), 1000f, 1000f)
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.photos.size)
        vm.setLassoSelection(emptySet())
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.photos.size)
        assertTrue(vm.livePageContent.value.photos.single().cutoutHoles.isEmpty())
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun transientSplit_afterTransformOrDelete_commitsSingleUndoStepAndRedoRestoresDualObjects() = runTest(testDispatcher) {
        val vm = createViewModel()
        val photo = CollagePhotoItem(
            id = "ph_undo",
            filePath = "mem://undo",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.6f,
            aspectRatio = 1.0f
        )
        val page = pageEntity(vm, "page_undo", PageContent(photos = listOf(photo)))
        vm.pageLoader = { if (it == "page_undo") page else null }
        vm.openPageCanvas("j_photo_split", "page_undo")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)

        // Split & move cutout
        vm.selectStrokesByLassoPolygon(rectLasso(0.40f, 0.40f, 0.60f, 0.60f), 1000f, 1000f)
        advanceUntilIdle()
        val cutoutId = vm.toolState.value.selectedLassoPhotoIds.single()

        vm.transformSelectedStrokes(
            selectedIds = emptySet(),
            dxNorm = 0.15f,
            dyNorm = 0.05f,
            scaleFactor = 1f,
            rotationRad = 0f,
            pivotX = 0.5f,
            pivotY = 0.5f,
            aspectRatio = 1f
        )
        advanceUntilIdle()

        assertTrue(vm.canUndo.value)
        assertEquals(2, vm.livePageContent.value.photos.size)
        val movedCutout = vm.livePageContent.value.photos.first { it.id == cutoutId }
        assertEquals(0.65f, movedCutout.centerX, 0.005f)
        assertEquals(1, vm.livePageContent.value.photos.first { it.id == "ph_undo" }.cutoutHoles.size)

        // Single undo restores intact original photo
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.photos.size)
        val intact = vm.livePageContent.value.photos.single()
        assertEquals("ph_undo", intact.id)
        assertTrue(intact.cutoutHoles.isEmpty())
        assertFalse("Should be back at initial state after single undo", vm.canUndo.value)

        // Single redo restores both remnant with hole and moved cutout
        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.photos.size)
        assertEquals(1, vm.livePageContent.value.photos.first { it.id == "ph_undo" }.cutoutHoles.size)
        assertEquals(0.65f, vm.livePageContent.value.photos.first { it.id == cutoutId }.centerX, 0.005f)

        // Also test delete on a fresh transient split: commits single step leaving remnant with hole
        vm.undo()
        advanceUntilIdle()
        vm.selectStrokesByLassoPolygon(rectLasso(0.40f, 0.40f, 0.60f, 0.60f), 1000f, 1000f)
        advanceUntilIdle()
        vm.deleteSelectedStrokes()
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.photos.size)
        assertEquals("ph_undo", vm.livePageContent.value.photos.single().id)
        assertEquals(1, vm.livePageContent.value.photos.single().cutoutHoles.size)
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertTrue(vm.livePageContent.value.photos.single().cutoutHoles.isEmpty())
    }

    @Test
    fun consecutiveSecondaryCutouts_accumulateHoles_ignoreHoleOnlyLasso_andExcludeHoleHitTest() {
        // Photo occupies [0.1, 0.9] x [0.1, 0.9] on 1000x1000 canvas
        val photo = CollagePhotoItem(
            id = "ph_multi",
            filePath = "mem://multi",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.8f,
            aspectRatio = 1.0f
        )

        // 1st cut: top-left quadrant [0.15, 0.40] x [0.15, 0.40]
        val firstCut = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(photo),
            lassoPolygon = rectLasso(0.15f, 0.15f, 0.40f, 0.40f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertTrue(firstCut.didModifyPhotos)
        val remnant1 = firstCut.updatedPhotos.first { it.id == "ph_multi" }
        assertEquals(1, remnant1.cutoutHoles.size)

        // Hit-test inside 1st hole (center at canvas (275, 275)) MUST return false; outside hole (700, 700) MUST return true
        assertFalse(
            "Point inside cutout hole must not hit remnant photo",
            CollagePhotoRenderer.isPointInsidePhoto(remnant1, 275f, 275f, 1000f, 1000f)
        )
        assertTrue(
            "Point on remaining visible photo must still hit remnant photo",
            CollagePhotoRenderer.isPointInsidePhoto(remnant1, 700f, 700f, 1000f, 1000f)
        )

        // Lasso strictly inside the already-cutout 1st hole -> MUST NOT select or modify remnant1
        val holeOnlyLasso = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(remnant1),
            lassoPolygon = rectLasso(0.18f, 0.18f, 0.37f, 0.37f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertFalse("Lasso inside cutout hole must not modify photo", holeOnlyLasso.didModifyPhotos)
        assertTrue("Lasso inside cutout hole must not select photo", holeOnlyLasso.selectedPhotoIds.isEmpty())

        // 2nd cut on different region [0.60, 0.85] x [0.60, 0.85] -> accumulates 2 holes + creates 2nd cutout
        val secondCut = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(remnant1),
            lassoPolygon = rectLasso(0.60f, 0.60f, 0.85f, 0.85f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertTrue(secondCut.didModifyPhotos)
        assertEquals(2, secondCut.updatedPhotos.size)
        val remnant2 = secondCut.updatedPhotos.first { it.id == "ph_multi" }
        val cutout2 = secondCut.updatedPhotos.first { it.id in secondCut.selectedPhotoIds }
        assertEquals(2, remnant2.cutoutHoles.size)
        assertNotEquals("ph_multi", cutout2.id)

        // Both holes are excluded from hit-testing while bottom-left visible corner (200, 800) still hits
        assertFalse(CollagePhotoRenderer.isPointInsidePhoto(remnant2, 275f, 275f, 1000f, 1000f))
        assertFalse(CollagePhotoRenderer.isPointInsidePhoto(remnant2, 725f, 725f, 1000f, 1000f))
        assertTrue(CollagePhotoRenderer.isPointInsidePhoto(remnant2, 200f, 800f, 1000f, 1000f))
    }

    @Test
    fun moshiSerialization_backwardCompatibleWithoutCutoutHolesAndRoundTripsMultipleHoles() = runTest(testDispatcher) {
        val vm = createViewModel()
        val legacyJson = """
            {
              "strokes": [],
              "photos": [
                {
                  "id": "legacy_no_holes",
                  "filePath": "/tmp/legacy.png",
                  "centerX": 0.5,
                  "centerY": 0.5,
                  "widthNorm": 0.5,
                  "aspectRatio": 1.0,
                  "rotationDeg": 0.0,
                  "cropShape": "RECT"
                }
              ],
              "notes": []
            }
        """.trimIndent()

        val legacyParsed = vm.repository.parsePageContentAsync(legacyJson)
        assertEquals(1, legacyParsed.photos.size)
        assertTrue("Legacy JSON without cutoutHoles must default to emptyList", legacyParsed.photos.single().cutoutHoles.isEmpty())

        val hole1 = listOf(
            NormalizedPoint(0.2f, 0.2f),
            NormalizedPoint(0.4f, 0.2f),
            NormalizedPoint(0.4f, 0.4f),
            NormalizedPoint(0.2f, 0.4f)
        )
        val hole2 = listOf(
            NormalizedPoint(0.6f, 0.6f),
            NormalizedPoint(0.8f, 0.6f),
            NormalizedPoint(0.7f, 0.8f)
        )
        val withHoles = CollagePhotoItem(
            id = "ph_holes_rt",
            filePath = "/tmp/holes.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.6f,
            aspectRatio = 1.0f,
            cutoutHoles = listOf(hole1, hole2)
        )
        val serialized = vm.repository.serializePageContent(PageContent(photos = listOf(withHoles)))
        val restored = vm.repository.parsePageContentAsync(serialized).photos.single()
        assertEquals(2, restored.cutoutHoles.size)
        assertEquals(4, restored.cutoutHoles[0].size)
        assertEquals(3, restored.cutoutHoles[1].size)
        assertEquals(0.2f, restored.cutoutHoles[0][0].x, 1e-4f)
        assertEquals(0.8f, restored.cutoutHoles[1][2].y, 1e-4f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cutoutHoleRendering_matchesBetweenDirectCanvasAndExportEngine_withPaperVisibleInHole() {
        val photoFile = writeSolidPng(Color.rgb(28, 126, 214), width = 200, height = 200)
        val hole = listOf(
            NormalizedPoint(0.30f, 0.30f),
            NormalizedPoint(0.70f, 0.30f),
            NormalizedPoint(0.70f, 0.70f),
            NormalizedPoint(0.30f, 0.70f)
        )
        val remnant = CollagePhotoItem(
            id = "ph_render_hole",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.60f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT,
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID,
            cutoutHoles = listOf(hole)
        )

        val exportedBmp = ExportEngine.renderPageToBitmap(
            context = application,
            content = PageContent(photos = listOf(remnant)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 400,
            height = 400
        )

        // Center of photo (200, 200) is inside the cutout hole -> must reveal white paper background (NOT blue photo)
        val holeCenterPx = exportedBmp.getPixel(200, 200)
        assertTrue(
            "Center of cutout hole must reveal paper white, was ${Integer.toHexString(holeCenterPx)}",
            Color.red(holeCenterPx) > 235 && Color.green(holeCenterPx) > 235 && Color.blue(holeCenterPx) > 235
        )

        // Remaining rim pixel (105, 200) is outside the hole -> must remain blue photo
        val rimPx = exportedBmp.getPixel(105, 200)
        assertTrue(
            "Photo rim outside cutout hole must remain blue photo, was ${Integer.toHexString(rimPx)}",
            Color.blue(rimPx) > 180 && Color.red(rimPx) < 60
        )

        // Direct CollagePhotoRenderer output must match ExportEngine pixel-for-pixel (>99%)
        val directBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val directCanvas = Canvas(directBmp)
        PaperRenderer.drawPaperBackground(
            canvas = directCanvas,
            width = 400f,
            height = 400f,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false
        )
        val loadedPhotoBmp = BitmapFactory.decodeFile(photoFile.absolutePath)
        CollagePhotoRenderer.drawCollagePhotos(
            canvas = directCanvas,
            photos = listOf(remnant),
            width = 400f,
            height = 400f,
            drawShadow = true
        ) { loadedPhotoBmp }

        var matched = 0
        val total = 400 * 400
        for (y in 0 until 400) {
            for (x in 0 until 400) {
                val p1 = exportedBmp.getPixel(x, y)
                val p2 = directBmp.getPixel(x, y)
                if (abs(Color.red(p1) - Color.red(p2)) <= 2 &&
                    abs(Color.green(p1) - Color.green(p2)) <= 2 &&
                    abs(Color.blue(p1) - Color.blue(p2)) <= 2
                ) {
                    matched++
                }
            }
        }
        val matchRatio = matched.toFloat() / total.toFloat()
        assertTrue("Expected >99% WYSIWYG parity between direct render and ExportEngine, got ${matchRatio * 100f}%", matchRatio > 0.99f)

        loadedPhotoBmp?.recycle()
        directBmp.recycle()
        exportedBmp.recycle()
    }
}
