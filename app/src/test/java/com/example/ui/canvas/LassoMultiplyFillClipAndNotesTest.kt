package com.example.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.StrokeRenderer
import com.example.ui.CanvasToolState
import com.example.ui.InkPaperViewModel
import com.example.ui.theme.InkPaperTheme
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LassoMultiplyFillClipAndNotesTest {

    @get:Rule
    val composeRule = createComposeRule()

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
        journalId = "j_lasso_full",
        pageIndex = 0,
        title = "Page $pageId",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        contentJson = vm.repository.serializePageContent(content),
        updatedAt = 1000L
    )

    private fun rectStrokePoints(left: Float, top: Float, right: Float, bottom: Float): List<StrokePoint> = listOf(
        StrokePoint(left, top, 0.7f, timestamp = 0L),
        StrokePoint(right, top, 0.7f, timestamp = 10L),
        StrokePoint(right, bottom, 0.7f, timestamp = 20L),
        StrokePoint(left, bottom, 0.7f, timestamp = 30L)
    )

    private fun syncView(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList(),
        notes: List<CanvasTextNote> = emptyList(),
        selectedLassoIds: Set<String> = emptySet(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        selectedLassoNoteIds: Set<String> = emptySet(),
        selectedLassoPolygon: List<NormalizedPoint> = emptyList(),
        pageBackgroundArgb: Long? = 0xFFFFFFFFL,
        noteTopSafeBottomPx: Float = 0f,
        noteBottomSafeLimitPx: Float = 0f
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            notes = notes,
            noteTopSafeBottomPx = noteTopSafeBottomPx,
            noteBottomSafeLimitPx = noteBottomSafeLimitPx,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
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
            selectedLassoNoteIds = selectedLassoNoteIds,
            selectedLassoPolygon = selectedLassoPolygon,
            eyedropperActive = false,
            loupeActive = false
        )
    }

    // =========================================================================
    // 1. BrushTool.FILL 2D Polygon Boolean Clipping
    // =========================================================================

    @Test
    fun fillClip_crossBoundaryPartialClip_splitsIntoValidSelectedAndRemainingPolygons() {
        val fill = CanvasStroke(
            id = "fill_rect",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFD9534FL,
            baseSize = 12f,
            points = rectStrokePoints(0.10f, 0.20f, 0.70f, 0.80f)
        )
        // Lasso overlaps right half [0.40, 0.70] x [0.20, 0.80]
        val lasso = rectStrokePoints(0.40f, 0.15f, 0.80f, 0.85f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(fill),
            lassoPolygon = lasso,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )

        assertTrue("Expected fill to be modified into selected & remaining polygons", result.didModifyStrokes)
        assertEquals(setOf("fill_rect"), result.hitOriginalStrokeIds)
        assertTrue("Expected at least 1 selected fill fragment", result.selectedIds.isNotEmpty())

        val selectedFills = result.updatedStrokes.filter { it.id in result.selectedIds }
        val remainingFills = result.updatedStrokes.filter { it.id !in result.selectedIds && it.tool == BrushTool.FILL.name }
        assertTrue("Expected selected fill fragment", selectedFills.isNotEmpty())
        assertTrue("Expected remaining in-place fill fragment", remainingFills.isNotEmpty())

        val selPoly = selectedFills.first().points.map { NormalizedPoint(it.x, it.y) }
        val remPoly = remainingFills.first().points.map { NormalizedPoint(it.x, it.y) }
        val origArea = 0.60f * 0.60f
        val selArea = LassoStrokeGeometry.computePolygonArea(selPoly)
        val remArea = LassoStrokeGeometry.computePolygonArea(remPoly)

        assertEquals("Selected half area should be ~0.18", origArea * 0.5f, selArea, 0.015f)
        assertEquals("Remaining half area should be ~0.18", origArea * 0.5f, remArea, 0.015f)
        assertTrue("Selected fill should contain right-half interior (0.55, 0.50)", LassoStrokeGeometry.isPointInsideNormalizedPolygon(0.55f, 0.50f, selPoly))
        assertFalse("Selected fill must not contain left-half interior (0.25, 0.50)", LassoStrokeGeometry.isPointInsideNormalizedPolygon(0.25f, 0.50f, selPoly))
        assertTrue("Remaining fill should contain left-half interior (0.25, 0.50)", LassoStrokeGeometry.isPointInsideNormalizedPolygon(0.25f, 0.50f, remPoly))
        assertFalse("Remaining fill must not contain right-half interior (0.55, 0.50)", LassoStrokeGeometry.isPointInsideNormalizedPolygon(0.55f, 0.50f, remPoly))
    }

    @Test
    fun fillClip_lassoCompletelyInsideLargeFill_carvesInnerHoleAndLiftsInnerBlock() {
        val largeFill = CanvasStroke(
            id = "fill_large",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFF2B6CB0L,
            baseSize = 12f,
            points = rectStrokePoints(0.10f, 0.10f, 0.90f, 0.90f)
        )
        // Lasso lies completely inside the large fill
        val innerLasso = rectStrokePoints(0.35f, 0.35f, 0.65f, 0.65f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(largeFill),
            lassoPolygon = innerLasso,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )

        assertTrue("Lasso inside large fill must modify strokes to cut out inner block & hole", result.didModifyStrokes)
        assertEquals(setOf("fill_large"), result.hitOriginalStrokeIds)
        val selectedFills = result.updatedStrokes.filter { it.id in result.selectedIds }
        val remainingFills = result.updatedStrokes.filter { it.id !in result.selectedIds && it.tool == BrushTool.FILL.name }
        assertEquals("Expected 1 lifted inner fill block", 1, selectedFills.size)
        assertEquals("Expected 1 keyhole-bridged remaining outer ring fill", 1, remainingFills.size)

        val selPoly = selectedFills.first().points.map { NormalizedPoint(it.x, it.y) }
        assertEquals("Inner lifted block area should be ~0.09", 0.09f, LassoStrokeGeometry.computePolygonArea(selPoly), 0.01f)
        assertTrue(LassoStrokeGeometry.isPointInsideNormalizedPolygon(0.50f, 0.50f, selPoly))

        // Render the remaining keyhole-bridged fill stroke onto a bitmap and verify the hole is transparent
        // while all 4 surrounding ring arms remain solidly filled!
        val bmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            val cvs = Canvas(bmp)
            cvs.drawColor(Color.WHITE)
            StrokeRenderer.renderStroke(
                canvas = cvs,
                stroke = remainingFills.first(),
                width = 500f,
                height = 500f,
                paperGrainEnabled = false,
                paperBaseColorArgb = Color.WHITE
            )
            assertEquals("Center of carved inner hole (250, 250) must be paper white", Color.WHITE, bmp.getPixel(250, 250))
            assertNotEquals("Left ring arm (100, 250) must remain filled", Color.WHITE, bmp.getPixel(100, 250))
            assertNotEquals("Right ring arm (400, 250) must remain filled", Color.WHITE, bmp.getPixel(400, 250))
            assertNotEquals("Top ring arm (250, 100) must remain filled", Color.WHITE, bmp.getPixel(250, 100))
            assertNotEquals("Bottom ring arm (250, 400) must remain filled", Color.WHITE, bmp.getPixel(250, 400))
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun fillClip_withSubsequentEraserCut_excludesErasedGapWithoutVertexCollapse() {
        val fill = CanvasStroke(
            id = "fill_erased",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFF38A169L,
            baseSize = 12f,
            points = rectStrokePoints(0.10f, 0.25f, 0.90f, 0.75f)
        )
        // Vertical eraser cutting cleanly through x = 0.50 across the entire fill height
        val eraser = CanvasStroke(
            id = "eraser_cut",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 56f,
            points = listOf(
                StrokePoint(0.50f, 0.15f, 0.8f, timestamp = 100L),
                StrokePoint(0.50f, 0.85f, 0.8f, timestamp = 200L)
            )
        )
        // Lasso spans across the erased gap [0.25, 0.75] x [0.20, 0.80]
        val lasso = rectStrokePoints(0.25f, 0.20f, 0.75f, 0.80f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(fill, eraser),
            lassoPolygon = lasso,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )

        assertTrue(result.didModifyStrokes)
        val selectedFills = result.updatedStrokes.filter { it.id in result.selectedIds }
        assertTrue("Expected 2 separate lifted fill pieces on left and right of erased gap, got ${selectedFills.size}", selectedFills.size >= 2)

        // Selected pieces must be lifted above the eraser in z-order
        val eraserIdx = result.updatedStrokes.indexOfFirst { it.id == "eraser_cut" }
        assertTrue("Selected fill fragments must be placed above subsequent eraser", selectedFills.all { result.updatedStrokes.indexOf(it) > eraserIdx })

        // Render only selected fill fragments and verify center erased gap stays white while left & right wings are filled
        val bmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            val cvs = Canvas(bmp)
            cvs.drawColor(Color.WHITE)
            for (s in selectedFills) {
                StrokeRenderer.renderStroke(cvs, s, 500f, 500f, paperGrainEnabled = false, paperBaseColorArgb = Color.WHITE)
            }
            assertEquals("Erased center gap (250, 250) must NOT be resurrected", Color.WHITE, bmp.getPixel(250, 250))
            assertNotEquals("Left wing inside lasso (180, 250) must remain filled", Color.WHITE, bmp.getPixel(180, 250))
            assertNotEquals("Right wing inside lasso (320, 250) must remain filled", Color.WHITE, bmp.getPixel(320, 250))
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun fillClip_unhitFill_remainsUntouched() {
        val fill = CanvasStroke(
            id = "fill_far",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFF805AD5L,
            baseSize = 12f,
            points = rectStrokePoints(0.10f, 0.10f, 0.30f, 0.30f)
        )
        val lasso = rectStrokePoints(0.60f, 0.60f, 0.85f, 0.85f)
        val result = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = listOf(fill),
            lassoPolygon = lasso,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )

        assertFalse(result.didModifyStrokes)
        assertTrue(result.selectedIds.isEmpty())
        assertEquals(listOf(fill), result.updatedStrokes)
    }

    // =========================================================================
    // 2. Segmented Optical Multiply Lifted Layer (DrawingSurfaceView)
    // =========================================================================

    @Test
    fun liftedWatercolorAndPenOnLightPaper_appliesOpticalMultiplyMatchingSettledDryInk() {
        val blackPen = CanvasStroke(
            id = "pen_base",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF141414L,
            baseSize = 14f,
            points = listOf(
                StrokePoint(0.35f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.65f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val yellowMarker = CanvasStroke(
            id = "marker_over",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFF6C90EL,
            baseSize = 36f,
            points = listOf(
                StrokePoint(0.35f, 0.50f, 0.8f, timestamp = 200L),
                StrokePoint(0.65f, 0.50f, 0.8f, timestamp = 300L)
            )
        )
        val lassoOutline = listOf(
            NormalizedPoint(0.25f, 0.35f),
            NormalizedPoint(0.75f, 0.35f),
            NormalizedPoint(0.75f, 0.65f),
            NormalizedPoint(0.25f, 0.65f)
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 500, 500)

        // 1. Settled render (dry ink with optical multiply double buffer)
        syncView(
            view = view,
            strokes = listOf(blackPen, yellowMarker),
            selectedLassoIds = emptySet(),
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        val settledBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(settledBmp))

        // 2. Lifted render (segmented optical multiply in cutout layer)
        syncView(
            view = view,
            strokes = listOf(blackPen, yellowMarker),
            selectedLassoIds = setOf("pen_base", "marker_over"),
            selectedLassoPolygon = lassoOutline,
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        val liftedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(liftedBmp))

        try {
            assertEquals(
                "Expected 1 optical multiply segment for mixed pen + marker lifted selection",
                1,
                view.lastLassoLiftedOpticalMultiplySegmentCountForTest
            )
            // Sample center of overlap (250, 250): black pen under yellow marker MUST remain dark (not milky yellow!)
            val settledPixel = settledBmp.getPixel(250, 250)
            val liftedPixel = liftedBmp.getPixel(250, 250)
            assertTrue(
                "Lifted pen under marker must remain crisp dark (red=${Color.red(liftedPixel)})",
                Color.red(liftedPixel) < 80 && Color.green(liftedPixel) < 80 && Color.blue(liftedPixel) < 80
            )
            assertTrue(
                "Lifted pixel RGB should match settled dry-ink optical multiply without brightness jump " +
                    "(settled=#${Integer.toHexString(settledPixel)}, lifted=#${Integer.toHexString(liftedPixel)})",
                abs(Color.red(settledPixel) - Color.red(liftedPixel)) <= 16 &&
                    abs(Color.green(settledPixel) - Color.green(liftedPixel)) <= 16 &&
                    abs(Color.blue(settledPixel) - Color.blue(liftedPixel)) <= 16
            )
        } finally {
            settledBmp.recycle()
            liftedBmp.recycle()
        }
    }

    @Test
    fun liftedWatercolorOnDarkPaper_disablesMultiplyAndStaysLuminous() {
        val pastelWc = CanvasStroke(
            id = "wc_dark",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF81E6D9L,
            baseSize = 36f,
            points = listOf(
                StrokePoint(0.35f, 0.50f, 0.8f, timestamp = 0L),
                StrokePoint(0.65f, 0.50f, 0.8f, timestamp = 100L)
            )
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 500, 500)
        syncView(
            view = view,
            strokes = listOf(pastelWc),
            selectedLassoIds = setOf("wc_dark"),
            selectedLassoPolygon = listOf(
                NormalizedPoint(0.25f, 0.35f),
                NormalizedPoint(0.75f, 0.35f),
                NormalizedPoint(0.75f, 0.65f),
                NormalizedPoint(0.25f, 0.65f)
            ),
            pageBackgroundArgb = 0xFF1A1A1EL
        )
        val bmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bmp))
            assertEquals("Dark paper must not activate optical multiply", 0, view.lastLassoLiftedOpticalMultiplySegmentCountForTest)
            val center = bmp.getPixel(250, 250)
            assertTrue(
                "Lifted pastel watercolor on dark paper must stay brighter than dark paper background",
                Color.green(center) > 0x35 && Color.blue(center) > 0x35
            )
        } finally {
            bmp.recycle()
        }
    }

    // =========================================================================
    // 3. Text Notes in Lasso Selection, Transform, Undo, Stamp, Tap-Stamp, Delete
    // =========================================================================

    @Test
    fun lassoSelection_includesNotesWithStrokesAndPhotos_supportsTransformUndoStampAndDelete() = runTest(testDispatcher) {
        val vm = createViewModel()
        val stroke = CanvasStroke(
            id = "s_in",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(StrokePoint(0.25f, 0.30f, 0.7f), StrokePoint(0.35f, 0.35f, 0.7f))
        )
        val photo = CollagePhotoItem(
            id = "ph_in",
            filePath = "mem://photo_in",
            centerX = 0.45f,
            centerY = 0.40f,
            widthNorm = 0.16f,
            aspectRatio = 1f
        )
        val noteInside = CanvasTextNote(
            id = "note_in",
            text = "设计灵感便签",
            x = 0.28f,
            y = 0.46f,
            fontSizeSp = 22f,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val noteOutside = CanvasTextNote(
            id = "note_out",
            text = "外部便签",
            x = 0.80f,
            y = 0.82f,
            fontSizeSp = 20f
        )
        val page = pageEntity(
            vm,
            "page_notes_lasso",
            PageContent(
                strokes = listOf(stroke),
                photos = listOf(photo),
                notes = listOf(noteInside, noteOutside)
            )
        )
        vm.pageLoader = { if (it == "page_notes_lasso") page else null }
        vm.openPageCanvas("j_lasso_full", "page_notes_lasso")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)

        // 1. Select stroke + photo + inside note via lasso polygon
        vm.selectStrokesByLassoPolygon(
            polygon = rectStrokePoints(0.18f, 0.22f, 0.65f, 0.62f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        advanceUntilIdle()

        val afterSelect = vm.toolState.value
        assertEquals(setOf("s_in"), afterSelect.selectedLassoStrokeIds)
        assertEquals(setOf("ph_in"), afterSelect.selectedLassoPhotoIds)
        assertEquals(setOf("note_in"), afterSelect.selectedLassoNoteIds)
        assertTrue(afterSelect.hasLassoSelection)

        // 2. Transform (translate + scale + rotate) all three element types atomically
        vm.transformSelectedStrokes(
            selectedIds = afterSelect.selectedLassoStrokeIds,
            dxNorm = 0.12f,
            dyNorm = 0.08f,
            scaleFactor = 1.25f,
            rotationRad = 0.25f,
            pivotX = 0.40f,
            pivotY = 0.42f,
            aspectRatio = 1f
        )
        advanceUntilIdle()

        val movedNote = vm.livePageContent.value.notes.first { it.id == "note_in" }
        val untouchedNote = vm.livePageContent.value.notes.first { it.id == "note_out" }
        assertNotEquals("Selected note X must update after transform", noteInside.x, movedNote.x)
        assertNotEquals("Selected note Y must update after transform", noteInside.y, movedNote.y)
        assertEquals("Font size must scale smoothly without distortion", 22f * 1.25f, movedNote.fontSizeSp, 0.05f)
        assertEquals("Outside note must remain untouched", noteOutside, untouchedNote)

        // 3. Single-step Undo must revert stroke, photo, and note together
        assertTrue(vm.undo())
        advanceUntilIdle()
        val revertedContent = vm.livePageContent.value
        assertEquals(noteInside, revertedContent.notes.first { it.id == "note_in" })
        assertEquals(photo.centerX, revertedContent.photos.first { it.id == "ph_in" }.centerX, 1e-4f)
        assertEquals(stroke.points.first().x, revertedContent.strokes.first { it.id == "s_in" }.points.first().x, 1e-4f)

        // 4. Stamp (toolbar duplicate) deep-copies stroke, photo, and note with new IDs
        assertTrue(vm.stampSelectedStrokes())
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)
        assertEquals(2, vm.livePageContent.value.photos.size)
        assertEquals(3, vm.livePageContent.value.notes.size)
        val stampedNoteIds = vm.toolState.value.selectedLassoNoteIds
        assertEquals(1, stampedNoteIds.size)
        val stampedNoteId = stampedNoteIds.first()
        assertNotEquals("note_in", stampedNoteId)
        val stampedNote = vm.livePageContent.value.notes.first { it.id == stampedNoteId }
        assertEquals(noteInside.text, stampedNote.text)
        assertTrue("Stamped note must be offset from original", abs(stampedNote.x - noteInside.x) > 0.01f || abs(stampedNote.y - noteInside.y) > 0.01f)

        // 5. Tap-stamp at target location copies all three element types again
        assertTrue(vm.stampSelectedStrokesAt(0.70f, 0.70f))
        advanceUntilIdle()
        assertEquals(3, vm.livePageContent.value.strokes.size)
        assertEquals(3, vm.livePageContent.value.photos.size)
        assertEquals(4, vm.livePageContent.value.notes.size)

        // 6. Delete selected removes currently selected stamped note, stroke, and photo
        vm.deleteSelectedStrokes()
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)
        assertEquals(2, vm.livePageContent.value.photos.size)
        assertEquals(3, vm.livePageContent.value.notes.size)
        assertTrue(vm.livePageContent.value.notes.none { it.id == stampedNoteId })
        assertTrue(vm.toolState.value.selectedLassoNoteIds.isEmpty())
        assertFalse(vm.toolState.value.hasLassoSelection)
    }

    @Test
    fun liftedNotePreview_rendersInCutoutWithAdaptiveContrastOnLightAndDarkPaper() {
        val note = CanvasTextNote(
            id = "note_preview",
            text = "HELLO",
            x = 0.35f,
            y = 0.42f,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 28f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.HEADING.name
        )
        val outline = listOf(
            NormalizedPoint(0.25f, 0.35f),
            NormalizedPoint(0.75f, 0.35f),
            NormalizedPoint(0.75f, 0.65f),
            NormalizedPoint(0.25f, 0.65f)
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 600, 600)

        // Light paper -> dark ink pixels inside note area
        syncView(
            view = view,
            notes = listOf(note),
            selectedLassoNoteIds = setOf("note_preview"),
            selectedLassoPolygon = outline,
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        val lightBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(lightBmp))

        // Dark paper -> adaptive contrast flips dark ink to bright readable ink!
        syncView(
            view = view,
            notes = listOf(note),
            selectedLassoNoteIds = setOf("note_preview"),
            selectedLassoPolygon = outline,
            pageBackgroundArgb = 0xFF16161AL
        )
        val darkBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(darkBmp))

        try {
            var darkGlyphPixelsOnLight = 0
            var brightGlyphPixelsOnDark = 0
            for (y in 245..325) {
                for (x in 205..380) {
                    val pl = lightBmp.getPixel(x, y)
                    if (Color.red(pl) < 120 && Color.green(pl) < 120 && Color.blue(pl) < 120) {
                        darkGlyphPixelsOnLight++
                    }
                    val pd = darkBmp.getPixel(x, y)
                    if (Color.red(pd) > 180 && Color.green(pd) > 180 && Color.blue(pd) > 180) {
                        brightGlyphPixelsOnDark++
                    }
                }
            }
            assertTrue(
                "Expected lifted note preview to draw dark glyphs on light paper, got $darkGlyphPixelsOnLight px",
                darkGlyphPixelsOnLight > 20
            )
            assertTrue(
                "Expected lifted note preview to apply adaptive contrast (bright glyphs) on dark paper, got $brightGlyphPixelsOnDark px",
                brightGlyphPixelsOnDark > 20
            )
        } finally {
            lightBmp.recycle()
            darkBmp.recycle()
        }
    }

    // =========================================================================
    // 4. Top Safe-Area Offset for Lasso Note Hit-Testing, Preview, Bounds & Banner Copy
    // =========================================================================

    @Test
    fun topSafeAreaNote_lassoHitTest_hitsShiftedVisualPositionAndFallsBackWhenSafeOffsetIsZero() = runTest(testDispatcher) {
        val topNote = CanvasTextNote(
            id = "note_top_safe",
            text = "顶部安全区便签",
            x = 0.25f,
            y = 0.02f,
            fontSizeSp = 22f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val canvasWidth = 1000f
        val canvasHeight = 1000f
        val topSafeBottomPx = 180f
        val bottomSafeLimitPx = 900f

        val offsetsPx = computeCanvasNoteTopSafeOffsetsPx(
            notes = listOf(topNote),
            containerHeightPx = canvasHeight,
            viewScale = 1f,
            viewOffsetY = 0f,
            topBarSafeBottomPx = topSafeBottomPx,
            bottomSafeLimitPx = bottomSafeLimitPx
        )
        val expectedOffsetPx = topSafeBottomPx - topNote.y * canvasHeight
        assertEquals(expectedOffsetPx, offsetsPx["note_top_safe"] ?: 0f, 0.5f)
        val offsetNormY = (offsetsPx["note_top_safe"] ?: 0f) / canvasHeight

        // Lasso drawn around the visually shifted position [0.20..0.60] x [0.17..0.30],
        // completely below the raw unshifted note box around y=0.02..0.07.
        val visualLasso = rectStrokePoints(0.20f, 0.17f, 0.60f, 0.30f)

        // Without top safe-area offset (default emptyMap), falls back to raw note.y and misses.
        val hitWithoutOffset = LassoStrokeGeometry.selectNotesForLassoPolygon(
            notes = listOf(topNote),
            lassoPolygon = visualLasso,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        assertTrue("Without top safe offset, shifted lasso must miss raw top note", hitWithoutOffset.isEmpty())

        // With top safe-area offset, hits the visually shifted note.
        val hitWithOffset = LassoStrokeGeometry.selectNotesForLassoPolygon(
            notes = listOf(topNote),
            lassoPolygon = visualLasso,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            noteTopSafeOffsetsNormY = mapOf("note_top_safe" to offsetNormY)
        )
        assertEquals(setOf("note_top_safe"), hitWithOffset)

        // End-to-end check: DrawingSurfaceView gesture -> onLassoPolygonCommitted -> InkPaperViewModel
        val vm = createViewModel()
        val page = pageEntity(vm, "page_top_safe_hit", PageContent(notes = listOf(topNote)))
        vm.pageLoader = { if (it == "page_top_safe_hit") page else null }
        vm.openPageCanvas("j_lasso_full", "page_top_safe_hit")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)

        val view = DrawingSurfaceView(application)
        view.layout(0, 0, canvasWidth.toInt(), canvasHeight.toInt())
        syncView(
            view = view,
            notes = listOf(topNote),
            noteTopSafeBottomPx = topSafeBottomPx,
            noteBottomSafeLimitPx = bottomSafeLimitPx
        )
        var capturedOffsets: Map<String, Float> = emptyMap()
        view.onLassoPolygonCommitted = { poly, wF, hF, noteTopSafeOffsetsNormY ->
            capturedOffsets = noteTopSafeOffsetsNormY
            vm.selectStrokesByLassoPolygon(poly, wF, hF, noteTopSafeOffsetsNormY)
        }

        val pts = listOf(
            200f to 170f,
            600f to 170f,
            600f to 300f,
            200f to 300f,
            200f to 170f
        )
        val down = MotionEvent.obtain(1000L, 1000L, MotionEvent.ACTION_DOWN, pts.first().first, pts.first().second, 0)
        view.onTouchEvent(down)
        down.recycle()
        pts.drop(1).forEachIndexed { idx, (px, py) ->
            val move = MotionEvent.obtain(1000L, 1010L + idx * 10L, MotionEvent.ACTION_MOVE, px, py, 0)
            view.onTouchEvent(move)
            move.recycle()
        }
        val up = MotionEvent.obtain(1000L, 1100L, MotionEvent.ACTION_UP, pts.last().first, pts.last().second, 0)
        view.onTouchEvent(up)
        up.recycle()
        advanceUntilIdle()

        assertEquals(offsetNormY, capturedOffsets["note_top_safe"] ?: 0f, 1e-3f)
        assertEquals(setOf("note_top_safe"), vm.toolState.value.selectedLassoNoteIds)
    }

    @Test
    fun topSafeAreaNote_liftedPreviewAndSelectedBounds_preserveTopSafeOffsetAndFallbackWhenZero() {
        val topNote = CanvasTextNote(
            id = "note_top_preview",
            text = "TOP",
            x = 0.30f,
            y = 0.02f,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 28f,
            fontStyle = NoteFontStyle.SANS.name,
            blockStyle = NoteBlockStyle.HEADING.name
        )
        val viewSize = 600
        val topSafeBottomPx = 180f
        val bottomSafeLimitPx = 540f
        val view = DrawingSurfaceView(application)
        view.layout(0, 0, viewSize, viewSize)

        // 1. Safe-area offset = 0 -> falls back to raw note.y (0.02f -> y = 12px)
        syncView(
            view = view,
            notes = listOf(topNote),
            selectedLassoNoteIds = setOf("note_top_preview"),
            selectedLassoPolygon = emptyList(),
            pageBackgroundArgb = 0xFFFFFFFFL,
            noteTopSafeBottomPx = 0f,
            noteBottomSafeLimitPx = 0f
        )
        val unshiftedBounds = view.computeSelectedLassoBounds()
        assertNotNull(unshiftedBounds)
        assertEquals(topNote.y, unshiftedBounds!!.top, 1e-4f)

        val unshiftedBmp = Bitmap.createBitmap(viewSize, viewSize, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(unshiftedBmp))

        // 2. Safe-area offset > 0 -> shifted down to topSafeBottomPx (180px -> 0.30f)
        syncView(
            view = view,
            notes = listOf(topNote),
            selectedLassoNoteIds = setOf("note_top_preview"),
            selectedLassoPolygon = emptyList(),
            pageBackgroundArgb = 0xFFFFFFFFL,
            noteTopSafeBottomPx = topSafeBottomPx,
            noteBottomSafeLimitPx = bottomSafeLimitPx
        )
        val shiftedBounds = view.computeSelectedLassoBounds()
        assertNotNull(shiftedBounds)
        assertEquals(topSafeBottomPx / viewSize.toFloat(), shiftedBounds!!.top, 1e-3f)
        assertEquals(
            shiftedBounds.bottom - shiftedBounds.top,
            unshiftedBounds.bottom - unshiftedBounds.top,
            1e-4f
        )

        val shiftedBmp = Bitmap.createBitmap(viewSize, viewSize, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(shiftedBmp))

        try {
            fun countDarkPixels(bmp: Bitmap, yStart: Int, yEnd: Int): Int {
                var count = 0
                for (y in yStart..yEnd) {
                    for (x in 175..320) {
                        val p = bmp.getPixel(x, y)
                        if (Color.red(p) < 120 && Color.green(p) < 120 && Color.blue(p) < 120) {
                            count++
                        }
                    }
                }
                return count
            }

            val unshiftedRawBand = countDarkPixels(unshiftedBmp, 10, 75)
            val unshiftedSafeBand = countDarkPixels(unshiftedBmp, 178, 245)
            assertTrue("Expected unshifted lifted note glyphs in raw top band, got $unshiftedRawBand px", unshiftedRawBand > 20)
            assertEquals("Expected no unshifted glyphs in shifted safe band", 0, unshiftedSafeBand)

            val shiftedRawBand = countDarkPixels(shiftedBmp, 10, 75)
            val shiftedSafeBand = countDarkPixels(shiftedBmp, 178, 245)
            assertEquals("Expected shifted lifted note to move out of raw top bar band", 0, shiftedRawBand)
            assertTrue("Expected shifted lifted note glyphs in safe-area band, got $shiftedSafeBand px", shiftedSafeBand > 20)
        } finally {
            unshiftedBmp.recycle()
            shiftedBmp.recycle()
        }
    }

    @Test
    fun lassoActionBanner_displaysAccurateChineseCopyForNotesOnlyAndMixedSelections() {
        var toolState by mutableStateOf(
            CanvasToolState(
                activeTool = BrushTool.CUT_LASSO,
                selectedLassoNoteIds = setOf("n1", "n2")
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/1",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = {},
                    onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> },
                    onDuplicateLasso = {},
                    onDeleteLasso = {},
                    onTogglePalmRejection = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageBackgroundTint = {},
                    onAddCollagePhoto = {},
                    onUpdateCollagePhoto = {},
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // 1. Notes only
        composeRule.onNodeWithTag("lasso_action_banner").assertIsDisplayed()
        composeRule.onNodeWithText("已圈选 2 条便签").assertIsDisplayed()

        // 2. Strokes + notes
        toolState = toolState.copy(
            selectedLassoStrokeIds = setOf("s1", "s2", "s3"),
            selectedLassoNoteIds = setOf("n1", "n2"),
            selectedLassoPhotoIds = emptySet()
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已圈选 3 笔 · 2 便签").assertIsDisplayed()

        // 3. Notes + photos
        toolState = toolState.copy(
            selectedLassoStrokeIds = emptySet(),
            selectedLassoNoteIds = setOf("n1", "n2"),
            selectedLassoPhotoIds = setOf("p1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已圈选 2 便签 · 1 图").assertIsDisplayed()

        // 4. Strokes + notes + photos
        toolState = toolState.copy(
            selectedLassoStrokeIds = setOf("s1", "s2", "s3"),
            selectedLassoNoteIds = setOf("n1", "n2"),
            selectedLassoPhotoIds = setOf("p1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已圈选 3 笔 · 2 便签 · 1 图").assertIsDisplayed()

        // 5. Regression: strokes only, photos only, strokes + photos
        toolState = toolState.copy(
            selectedLassoStrokeIds = setOf("s1", "s2"),
            selectedLassoNoteIds = emptySet(),
            selectedLassoPhotoIds = emptySet()
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已圈选 2 笔").assertIsDisplayed()

        toolState = toolState.copy(
            selectedLassoStrokeIds = emptySet(),
            selectedLassoNoteIds = emptySet(),
            selectedLassoPhotoIds = setOf("p1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已剪裁 1 张照片").assertIsDisplayed()

        toolState = toolState.copy(
            selectedLassoStrokeIds = setOf("s1", "s2"),
            selectedLassoNoteIds = emptySet(),
            selectedLassoPhotoIds = setOf("p1")
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已圈选 2 笔 · 1 图").assertIsDisplayed()
    }
}
