package com.example.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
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
import kotlin.math.PI
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LassoPaperLiftAndPhotoCropTest {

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
        journalId = "j_lasso_lift",
        pageIndex = 0,
        title = "Page $pageId",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        contentJson = vm.repository.serializePageContent(content),
        updatedAt = 1000L
    )

    private fun writeSolidPng(color: Int, width: Int = 200, height: Int = 200): File {
        val file = File.createTempFile("lasso_crop_photo_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun syncView(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        photos: List<CollagePhotoItem> = emptyList(),
        selectedLassoIds: Set<String> = emptySet(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        selectedLassoPolygon: List<NormalizedPoint> = emptyList()
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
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

    // =========================================================================
    // 1. Lifted Physical Paper Cutout Rendering & Immediate Flat Restoration
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun liftedPaperCutout_rendersPolygonShadowAndRestoresFlatStateOnDeselect() = runTest(testDispatcher) {
        val vm = createViewModel()
        val stroke = CanvasStroke(
            id = "ink_center",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F2937L,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.45f, 0.50f, 0.7f, timestamp = 0L),
                StrokePoint(0.55f, 0.50f, 0.7f, timestamp = 100L)
            )
        )
        val page = pageEntity(vm, "page_lift", PageContent(strokes = listOf(stroke)))
        vm.pageLoader = { if (it == "page_lift") page else null }
        vm.openPageCanvas("j_lasso_lift", "page_lift")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)

        // Diamond-shaped closed lasso polygon around the center stroke
        val diamond = listOf(
            StrokePoint(0.50f, 0.30f, 0.5f),
            StrokePoint(0.70f, 0.50f, 0.5f),
            StrokePoint(0.50f, 0.70f, 0.5f),
            StrokePoint(0.30f, 0.50f, 0.5f)
        )
        vm.selectStrokesByLassoPolygon(diamond, canvasWidth = 600f, canvasHeight = 600f)
        advanceUntilIdle()

        val state = vm.toolState.value
        assertEquals(setOf("ink_center"), state.selectedLassoStrokeIds)
        assertTrue("Expected closed lasso polygon to be preserved", state.selectedLassoPolygon.size >= 3)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 600, 600)
        syncView(
            view = view,
            strokes = vm.livePageContent.value.strokes,
            photos = vm.livePageContent.value.photos,
            selectedLassoIds = state.selectedLassoStrokeIds,
            selectedLassoPhotoIds = state.selectedLassoPhotoIds,
            selectedLassoPolygon = state.selectedLassoPolygon
        )

        val liftedBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(liftedBmp))

        // Deselect -> flat state
        vm.setLassoSelection(emptySet())
        advanceUntilIdle()
        assertTrue(vm.toolState.value.selectedLassoPolygon.isEmpty())
        syncView(
            view = view,
            strokes = vm.livePageContent.value.strokes,
            photos = vm.livePageContent.value.photos
        )

        val flatBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(flatBmp))

        // Along the bottom-right diagonal edge of the diamond (around (360, 360) -> (0.60, 0.60)),
        // liftedBmp should show subtle cutout shadow / edge highlight pixels whereas flatBmp is pure white.
        var edgeEffectPixels = 0
        for (y in 340..385) {
            for (x in 340..385) {
                val pLift = liftedBmp.getPixel(x, y)
                val pFlat = flatBmp.getPixel(x, y)
                if (pFlat == Color.WHITE && pLift != Color.WHITE) {
                    edgeEffectPixels++
                }
            }
        }
        assertTrue(
            "Expected lifted diamond cutout to render shadow/edge pixels along polygon diagonal, got $edgeEffectPixels",
            edgeEffectPixels > 25
        )

        // Far corner of the diamond's bounding box (0.31, 0.31) -> (186, 186) MUST remain pure white
        // (proving we draw the actual diamond silhouette, NOT a flat rectangular bounding box!).
        val bboxCornerPixel = liftedBmp.getPixel(186, 186)
        assertEquals(
            "Bounding-box corner outside diamond polygon should remain untouched paper white",
            Color.WHITE,
            bboxCornerPixel
        )

        liftedBmp.recycle()
        flatBmp.recycle()
    }

    // =========================================================================
    // 2. Collage Photo Coordinate Mapping & Freehand Polygon Clipping Geometry
    // =========================================================================

    @Test
    fun photoCoordinateMapping_roundTripsAccuratelyWithRotationAndNonSquareCanvas() {
        val photo = CollagePhotoItem(
            id = "ph_rot",
            filePath = "mem://rot",
            centerX = 0.48f,
            centerY = 0.56f,
            widthNorm = 0.42f,
            aspectRatio = 1.4f,
            rotationDeg = 35f,
            cropShape = "RECT"
        )
        val canvasW = 1200f
        val canvasH = 800f

        val testLocalPoints = listOf(
            NormalizedPoint(0.15f, 0.20f),
            NormalizedPoint(0.50f, 0.50f),
            NormalizedPoint(0.85f, 0.75f),
            NormalizedPoint(0.25f, 0.80f)
        )
        for (local in testLocalPoints) {
            val canvasPt = LassoStrokeGeometry.photoLocalToCanvasNorm(local.x, local.y, photo, canvasW, canvasH)
            val backToLocal = LassoStrokeGeometry.canvasNormToPhotoLocal(canvasPt.x, canvasPt.y, photo, canvasW, canvasH)
            assertEquals("X round-trip mismatch", local.x, backToLocal.x, 1e-4f)
            assertEquals("Y round-trip mismatch", local.y, backToLocal.y, 1e-4f)
        }
    }

    @Test
    fun clipPhotosForLassoPolygon_handlesPartialCrop_minAreaRejection_andFullEnclosure() {
        val photo = CollagePhotoItem(
            id = "ph_1",
            filePath = "mem://1",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "ROUNDED"
        )
        // Photo occupies [0.3, 0.7] x [0.3, 0.7] on a 1000x1000 canvas.

        // A. Partial intersection: right-half polygon [0.5, 0.8] x [0.35, 0.65]
        val partialLasso = listOf(
            StrokePoint(0.50f, 0.35f, 0.5f),
            StrokePoint(0.80f, 0.35f, 0.5f),
            StrokePoint(0.80f, 0.65f, 0.5f),
            StrokePoint(0.50f, 0.65f, 0.5f)
        )
        val partialResult = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(photo),
            lassoPolygon = partialLasso,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertEquals(setOf("ph_1"), partialResult.selectedPhotoIds)
        assertTrue(partialResult.didModifyPhotos)
        val cropped = partialResult.updatedPhotos.single()
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON, cropped.cropShape)
        val croppedPolygon = cropped.cropPolygon
        assertNotNull(croppedPolygon)
        assertTrue(croppedPolygon!!.size >= 3)
        assertTrue(croppedPolygon.all { it.x in 0f..1f && it.y in 0f..1f })

        // B. Tiny accidental sliver (< 1.5% area) -> rejected cleanly
        val tinySliver = listOf(
            StrokePoint(0.295f, 0.49f, 0.5f),
            StrokePoint(0.305f, 0.49f, 0.5f),
            StrokePoint(0.305f, 0.51f, 0.5f),
            StrokePoint(0.295f, 0.51f, 0.5f)
        )
        val sliverResult = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(photo),
            lassoPolygon = tinySliver,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertTrue("Tiny sliver should not select photo", sliverResult.selectedPhotoIds.isEmpty())
        assertFalse("Tiny sliver should not mutate photo", sliverResult.didModifyPhotos)
        assertEquals("ROUNDED", sliverResult.updatedPhotos.single().cropShape)
        assertNull(sliverResult.updatedPhotos.single().cropPolygon)

        // C. Full enclosure -> selects photo WITHOUT destructively changing its cropShape
        val fullEnclosure = listOf(
            StrokePoint(0.20f, 0.20f, 0.5f),
            StrokePoint(0.80f, 0.20f, 0.5f),
            StrokePoint(0.80f, 0.80f, 0.5f),
            StrokePoint(0.20f, 0.80f, 0.5f)
        )
        val enclosedResult = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = listOf(photo),
            lassoPolygon = fullEnclosure,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertEquals(setOf("ph_1"), enclosedResult.selectedPhotoIds)
        assertFalse("Full enclosure should not destructively mutate cropShape", enclosedResult.didModifyPhotos)
        assertEquals("ROUNDED", enclosedResult.updatedPhotos.single().cropShape)
        assertNull(enclosedResult.updatedPhotos.single().cropPolygon)
    }

    // =========================================================================
    // 3. Cross-Layer Unified Ink + Photo Selection, Transform, Stamp, Clipboard, Undo
    // =========================================================================

    @Test
    fun crossLayerLasso_inkAndPhoto_unifiedTransformStampClipboardAndAtomicUndoRedo() = runTest(testDispatcher) {
        val vm = createViewModel()
        val ink = CanvasStroke(
            id = "ink_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFC85D3EL,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.45f, 0.45f, 0.6f, timestamp = 0L),
                StrokePoint(0.55f, 0.55f, 0.6f, timestamp = 100L)
            )
        )
        val photo = CollagePhotoItem(
            id = "ph_cross",
            filePath = "mem://cross",
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.40f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        val page = pageEntity(vm, "page_cross", PageContent(strokes = listOf(ink), photos = listOf(photo)))
        vm.pageLoader = { if (it == "page_cross") page else null }
        vm.openPageCanvas("j_lasso_lift", "page_cross")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)

        // Lasso polygon that partially crops the photo AND encloses the ink stroke
        val lassoPoly = listOf(
            StrokePoint(0.40f, 0.35f, 0.5f),
            StrokePoint(0.65f, 0.35f, 0.5f),
            StrokePoint(0.65f, 0.65f, 0.5f),
            StrokePoint(0.40f, 0.65f, 0.5f)
        )
        vm.selectStrokesByLassoPolygon(lassoPoly, canvasWidth = 1000f, canvasHeight = 1000f)
        advanceUntilIdle()

        val afterSelect = vm.toolState.value
        assertEquals(setOf("ink_1"), afterSelect.selectedLassoStrokeIds)
        assertEquals(setOf("ph_cross"), afterSelect.selectedLassoPhotoIds)
        assertTrue(afterSelect.hasLassoSelection)
        assertEquals(
            CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            vm.livePageContent.value.photos.single().cropShape
        )

        // Unified transform: translate (+0.12, -0.08), scale 1.2x, rotate +20 deg
        val rotRad = (20.0 * PI / 180.0).toFloat()
        vm.transformSelectedStrokes(
            selectedIds = afterSelect.selectedLassoStrokeIds,
            dxNorm = 0.12f,
            dyNorm = -0.08f,
            scaleFactor = 1.2f,
            rotationRad = rotRad,
            pivotX = 0.50f,
            pivotY = 0.50f,
            aspectRatio = 1.0f
        )
        advanceUntilIdle()

        val movedPhoto = vm.livePageContent.value.photos.single()
        assertEquals(0.62f, movedPhoto.centerX, 0.01f)
        assertEquals(0.42f, movedPhoto.centerY, 0.01f)
        assertEquals(0.48f, movedPhoto.widthNorm, 0.01f)
        assertEquals(20f, movedPhoto.rotationDeg, 0.5f)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON, movedPhoto.cropShape)

        val movedInk = vm.livePageContent.value.strokes.single()
        assertTrue("Ink stroke should have moved right", movedInk.points.first().x > 0.50f)

        // Tap-stamp duplicates BOTH ink and cropped photo together
        vm.stampSelectedStrokesAt(
            targetCenterXNorm = 0.25f,
            targetCenterYNorm = 0.25f
        )
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)
        assertEquals(2, vm.livePageContent.value.photos.size)
        assertTrue(
            "Stamped photo should preserve FREEHAND_POLYGON crop",
            vm.livePageContent.value.photos.all {
                it.cropShape == CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON &&
                    !it.cropPolygon.isNullOrEmpty()
            }
        )

        // Clipboard copy + paste duplicates both ink and cropped photo
        vm.copySelectedStrokesToClipboard()
        assertEquals(1, vm.lassoClipboardStrokes.value.size)
        assertEquals(1, vm.lassoClipboardPhotos.value.size)
        vm.pasteLassoClipboardStrokes()
        advanceUntilIdle()
        assertEquals(3, vm.livePageContent.value.strokes.size)
        assertEquals(3, vm.livePageContent.value.photos.size)

        // Step-by-step Undo back to initial uncropped photo & original ink
        vm.undo() // undo paste
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.photos.size)

        vm.undo() // undo stamp
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.photos.size)

        vm.undo() // undo transform
        advanceUntilIdle()
        assertEquals(0.50f, vm.livePageContent.value.photos.single().centerX, 0.001f)

        vm.undo() // undo initial lasso photo crop
        advanceUntilIdle()
        val restoredPhoto = vm.livePageContent.value.photos.single()
        assertEquals("RECT", restoredPhoto.cropShape)
        assertNull(restoredPhoto.cropPolygon)

        // Redo re-applies the crop
        vm.redo()
        advanceUntilIdle()
        assertEquals(
            CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            vm.livePageContent.value.photos.single().cropShape
        )
    }

    // =========================================================================
    // 4. Backward-Compatible Moshi JSON Deserialization & Round-Trip
    // =========================================================================

    @Test
    fun moshiSerialization_deserializesLegacyJsonWithoutCropPolygonAndRoundTripsPolygon() = runTest(testDispatcher) {
        val vm = createViewModel()
        val legacyJson = """
            {
              "strokes": [],
              "photos": [
                {
                  "id": "legacy_photo",
                  "filePath": "/tmp/legacy.png",
                  "centerX": 0.5,
                  "centerY": 0.5,
                  "widthNorm": 0.4,
                  "aspectRatio": 1.333,
                  "rotationDeg": 12.0,
                  "cropShape": "ROUNDED"
                }
              ],
              "textNotes": []
            }
        """.trimIndent()

        val parsedLegacy = vm.repository.parsePageContentAsync(legacyJson)
        assertEquals(1, parsedLegacy.photos.size)
        val legacyPhoto = parsedLegacy.photos.single()
        assertEquals("legacy_photo", legacyPhoto.id)
        assertEquals("ROUNDED", legacyPhoto.cropShape)
        assertNull("Legacy photo JSON must deserialize with null cropPolygon", legacyPhoto.cropPolygon)

        val polygonPhoto = CollagePhotoItem(
            id = "poly_photo",
            filePath = "/tmp/poly.png",
            centerX = 0.42f,
            centerY = 0.58f,
            widthNorm = 0.36f,
            aspectRatio = 1.0f,
            rotationDeg = -15f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = listOf(
                NormalizedPoint(0.5f, 0.05f),
                NormalizedPoint(0.95f, 0.90f),
                NormalizedPoint(0.05f, 0.90f)
            )
        )
        val serialized = vm.repository.serializePageContent(PageContent(photos = listOf(polygonPhoto)))
        val restored = vm.repository.parsePageContentAsync(serialized)
        assertEquals(1, restored.photos.size)
        val restoredPhoto = restored.photos.single()
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON, restoredPhoto.cropShape)
        val restoredPoly = restoredPhoto.cropPolygon
        assertEquals(3, restoredPoly?.size)
        assertEquals(0.5f, restoredPoly!![0].x, 1e-4f)
        assertEquals(0.90f, restoredPoly[1].y, 1e-4f)
    }

    // =========================================================================
    // 5. 1:1 WYSIWYG Parity Between CollagePhotoRenderer and ExportEngine
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun freehandPolygonPhoto_rendersIdenticallyIn2DCanvasAndExportEngine() {
        val photoFile = writeSolidPng(Color.rgb(32, 136, 212), width = 200, height = 200)
        val trianglePolygon = listOf(
            NormalizedPoint(0.50f, 0.05f),
            NormalizedPoint(0.95f, 0.95f),
            NormalizedPoint(0.05f, 0.95f)
        )
        val photo = CollagePhotoItem(
            id = "ph_tri",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.60f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = trianglePolygon
        )
        val content = PageContent(photos = listOf(photo))

        val exportedBmp = ExportEngine.renderPageToBitmap(
            context = application,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            width = 400,
            height = 400
        )

        // Inside the triangle (center-bottom: (200, 240)) MUST be blue photo
        val insidePixel = exportedBmp.getPixel(200, 240)
        assertTrue(
            "Inside triangle cutout should show blue photo, was ${Integer.toHexString(insidePixel)}",
            Color.blue(insidePixel) > 180 && Color.red(insidePixel) < 60
        )

        // Top-left corner of the photo's rectangular box (95, 95) MUST be clipped out (pure white paper)
        val outsideCornerPixel = exportedBmp.getPixel(95, 95)
        assertTrue(
            "Top-left corner outside triangle polygon should be clipped to paper white, was ${Integer.toHexString(outsideCornerPixel)}",
            Color.red(outsideCornerPixel) > 235 &&
                Color.green(outsideCornerPixel) > 235 &&
                Color.blue(outsideCornerPixel) > 235
        )

        // Compare pixel-for-pixel with direct CollagePhotoRenderer rendering on identical PaperRenderer background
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
            photos = listOf(photo),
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
