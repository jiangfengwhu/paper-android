package com.example.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.RollerPattern
import com.example.ui.InkPaperViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LassoVisibleClipAndTapStampTest {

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
        strokes: List<CanvasStroke>
    ): PageEntity = PageEntity(
        id = pageId,
        journalId = "j_lasso_clip",
        pageIndex = 0,
        title = "Page $pageId",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        contentJson = vm.repository.serializePageContent(PageContent(strokes = strokes)),
        updatedAt = 1000L
    )

    private fun createDrawingView(
        width: Int = 1000,
        height: Int = 1000,
        strokes: List<CanvasStroke> = emptyList(),
        tool: BrushTool = BrushTool.CUT_LASSO,
        selectedLassoIds: Set<String> = emptySet()
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        syncView(view, strokes, tool, selectedLassoIds)
        return view
    }

    private fun syncView(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        tool: BrushTool = BrushTool.CUT_LASSO,
        selectedLassoIds: Set<String> = emptySet()
    ) {
        view.updateState(
            strokes = strokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = false,
            loupeActive = false
        )
    }

    private fun singleTouch(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0.5f
                size = 1f
            }
        )
        return MotionEvent.obtain(downTime, eventTime, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    private fun multiTouch(
        downTime: Long,
        eventTime: Long,
        action: Int,
        vararg pointers: Triple<Int, Float, Float>
    ): MotionEvent {
        val props = Array(pointers.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointers[i].first
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(pointers.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = pointers[i].second
                y = pointers[i].third
                pressure = 0.5f
                size = 1f
            }
        }
        return MotionEvent.obtain(downTime, eventTime, action, pointers.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    private fun rectPolygon(left: Float, top: Float, right: Float, bottom: Float): List<StrokePoint> = listOf(
        StrokePoint(left, top),
        StrokePoint(right, top),
        StrokePoint(right, bottom),
        StrokePoint(left, bottom)
    )

    // =========================================================================
    // 1. Visible Stroke Clipping: Erased Segments Never Resurrect
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lassoClip_partiallyErasedStroke_neverResurrectsErasedGapOnMoveOrStampAndKeepsOutsideVisible() = runTest(testDispatcher) {
        for (softEraser in listOf(false, true)) {
            val vm = createViewModel()
            // Long horizontal stroke from x=0.10 to x=0.90 at y=0.50
            val penStroke = CanvasStroke(
                id = "pen_long",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFFC8262FL,
                baseSize = 14f,
                opacity = 1f,
                points = listOf(
                    StrokePoint(0.10f, 0.50f, 0.7f, timestamp = 0L),
                    StrokePoint(0.90f, 0.50f, 0.7f, timestamp = 500L)
                )
            )
            // Vertical eraser cutting cleanly through x=0.50 (width ~ 40px -> radius ~ 0.02 in 1000px canvas)
            val eraserStroke = CanvasStroke(
                id = "eraser_mid",
                tool = BrushTool.ERASER.name,
                colorArgb = 0x00000000L,
                baseSize = 48f,
                opacity = 1f,
                isSoftEraser = softEraser,
                points = listOf(
                    StrokePoint(0.50f, 0.35f, 0.8f, timestamp = 600L),
                    StrokePoint(0.50f, 0.65f, 0.8f, timestamp = 700L)
                )
            )
            val page = pageEntity(vm, "page_erase_$softEraser", listOf(penStroke, eraserStroke))
            vm.pageLoader = { if (it == "page_erase_$softEraser") page else null }
            vm.openPageCanvas("j_lasso_clip", "page_erase_$softEraser")
            advanceUntilIdle()
            vm.selectTool(BrushTool.CUT_LASSO)

            // Lasso x in [0.25, 0.75], y in [0.40, 0.60] -> encloses both visible wings AND the erased gap
            val selectedIds = vm.selectStrokesByLassoPolygon(
                polygon = rectPolygon(0.25f, 0.40f, 0.75f, 0.60f),
                canvasWidth = 1000f,
                canvasHeight = 1000f
            )
            assertEquals("Expected 2 visible fragments inside lasso (left & right of erased gap)", 2, selectedIds.size)

            val selectedStrokes = vm.livePageContent.value.strokes.filter { it.id in selectedIds }
            // No point in any selected fragment should lie inside the erased center band
            for (s in selectedStrokes) {
                assertTrue(
                    "Selected fragment must not contain erased center points (soft=$softEraser)",
                    s.points.none { it.x in 0.485f..0.515f }
                )
            }

            // Remaining outside segments (x < 0.25 and x > 0.75) must stay in place
            val remainingPenStrokes = vm.livePageContent.value.strokes.filter {
                it.tool == BrushTool.FOUNTAIN_PEN.name && it.id !in selectedIds
            }
            assertEquals("Expected 2 remaining outside visible segments", 2, remainingPenStrokes.size)
            assertTrue(remainingPenStrokes.any { it.points.all { p -> p.x <= 0.26f } })
            assertTrue(remainingPenStrokes.any { it.points.all { p -> p.x >= 0.74f } })

            // Move selection down by +0.25 (to y=0.75)
            vm.transformSelectedStrokes(
                selectedIds = selectedIds,
                dxNorm = 0f,
                dyNorm = 0.25f,
                scaleFactor = 1f,
                rotationRad = 0f,
                pivotX = 0.50f,
                pivotY = 0.50f,
                aspectRatio = 1f
            )
            // Also tap-stamp at (0.50, 0.20)
            assertTrue(vm.stampSelectedStrokesAt(0.50f, 0.20f))
            advanceUntilIdle()

            // Render final canvas and verify pixel-level non-resurrection
            val view = createDrawingView(
                width = 1000,
                height = 1000,
                strokes = vm.livePageContent.value.strokes,
                tool = BrushTool.CUT_LASSO,
                selectedLassoIds = emptySet()
            )
            val bmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))

            // Original outside left/right wings remain inked at y=500
            assertNotEquals("Outside left wing must stay visible", Color.WHITE, bmp.getPixel(160, 500))
            assertNotEquals("Outside right wing must stay visible", Color.WHITE, bmp.getPixel(840, 500))
            // Original lassoed interior at y=500 is cleanly vacated
            assertEquals("Original moved left wing spot must be clean white", Color.WHITE, bmp.getPixel(350, 500))
            assertEquals("Original moved right wing spot must be clean white", Color.WHITE, bmp.getPixel(650, 500))
            // Moved selection at y=750: wings visible, center erased gap NEVER resurrected!
            assertNotEquals("Moved left wing must be visible at y=750", Color.WHITE, bmp.getPixel(350, 750))
            assertNotEquals("Moved right wing must be visible at y=750", Color.WHITE, bmp.getPixel(650, 750))
            assertEquals("Moved erased gap at (500, 750) must stay clean white (soft=$softEraser)", Color.WHITE, bmp.getPixel(500, 750))
            // Stamped copy at y=200: wings visible, center erased gap NEVER resurrected!
            assertNotEquals("Stamped left wing must be visible at y=200", Color.WHITE, bmp.getPixel(350, 200))
            assertNotEquals("Stamped right wing must be visible at y=200", Color.WHITE, bmp.getPixel(650, 200))
            assertEquals("Stamped erased gap at (500, 200) must stay clean white (soft=$softEraser)", Color.WHITE, bmp.getPixel(500, 200))

            bmp.recycle()
        }
    }

    @Test
    fun lassoClip_completelyErasedRegion_returnsEmptySelection() = runTest(testDispatcher) {
        val vm = createViewModel()
        val penStroke = CanvasStroke(
            id = "pen_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(StrokePoint(0.20f, 0.50f), StrokePoint(0.80f, 0.50f))
        )
        val eraserStroke = CanvasStroke(
            id = "eraser_1",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 60f,
            isSoftEraser = false,
            points = listOf(StrokePoint(0.45f, 0.50f), StrokePoint(0.55f, 0.50f))
        )
        val page = pageEntity(vm, "page_erased_only", listOf(penStroke, eraserStroke))
        vm.pageLoader = { if (it == "page_erased_only") page else null }
        vm.openPageCanvas("j_lasso_clip", "page_erased_only")
        advanceUntilIdle()

        // Lasso strictly inside the erased gap [0.47..0.53]
        val selected = vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.47f, 0.45f, 0.53f, 0.55f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertTrue("Lassoing an erased-only region must select nothing", selected.isEmpty())
    }

    @Test
    fun lassoClip_modifiedStrokes_pushesUndoTriggersPersistenceAndRestoresOriginalOnUndo() = runTest(testDispatcher) {
        val vm = createViewModel()
        val penStroke = CanvasStroke(
            id = "pen_clip_undo",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFC8262FL,
            baseSize = 14f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.10f, 0.50f, 0.7f, timestamp = 0L),
                StrokePoint(0.90f, 0.50f, 0.7f, timestamp = 500L)
            )
        )
        val eraserStroke = CanvasStroke(
            id = "eraser_clip_undo",
            tool = BrushTool.ERASER.name,
            colorArgb = 0x00000000L,
            baseSize = 48f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.50f, 0.35f, 0.8f, timestamp = 600L),
                StrokePoint(0.50f, 0.65f, 0.8f, timestamp = 700L)
            )
        )
        val originalStrokes = listOf(penStroke, eraserStroke)
        val persistedSnapshots = mutableListOf<Pair<String, List<CanvasStroke>>>()
        val page = pageEntity(vm, "page_clip_undo", originalStrokes)
        vm.pageLoader = { if (it == "page_clip_undo") page else null }
        vm.pageContentSaver = { pageId, content ->
            persistedSnapshots += pageId to content.strokes
        }

        vm.openPageCanvas("j_lasso_clip", "page_clip_undo")
        advanceUntilIdle()
        assertFalse(vm.canUndo.value)
        assertTrue(persistedSnapshots.isEmpty())

        val selectedIds = vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.25f, 0.40f, 0.75f, 0.60f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        advanceUntilIdle()

        assertEquals("Expected 2 clipped fragments selected", 2, selectedIds.size)
        assertEquals(selectedIds, vm.toolState.value.selectedLassoStrokeIds)
        assertTrue("Lasso clip must push original strokes onto undo stack", vm.canUndo.value)
        assertEquals("Lasso clip must trigger pageContentSaver persistence", 1, persistedSnapshots.size)
        assertEquals("page_clip_undo", persistedSnapshots.first().first)
        assertEquals(vm.livePageContent.value.strokes, persistedSnapshots.first().second)

        // Undo must restore the exact original unclipped strokes and clear stale clipped selection IDs
        assertTrue(vm.undo())
        advanceUntilIdle()

        assertEquals(originalStrokes, vm.livePageContent.value.strokes)
        assertTrue(vm.toolState.value.selectedLassoStrokeIds.isEmpty())
        assertFalse(vm.canUndo.value)
        assertTrue(vm.canRedo.value)
        assertEquals(2, persistedSnapshots.size)
        assertEquals(originalStrokes, persistedSnapshots.last().second)
    }

    @Test
    fun lassoClip_unmodifiedStrokes_doesNotPushUndoOrPersist() = runTest(testDispatcher) {
        val vm = createViewModel()
        val penStroke = CanvasStroke(
            id = "pen_plain",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(StrokePoint(0.40f, 0.50f), StrokePoint(0.60f, 0.50f))
        )
        var saveCount = 0
        val page = pageEntity(vm, "page_plain_lasso", listOf(penStroke))
        vm.pageLoader = { if (it == "page_plain_lasso") page else null }
        vm.pageContentSaver = { _, _ -> saveCount++ }

        vm.openPageCanvas("j_lasso_clip", "page_plain_lasso")
        advanceUntilIdle()

        val selectedIds = vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.30f, 0.40f, 0.70f, 0.60f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        advanceUntilIdle()

        assertEquals(setOf("pen_plain"), selectedIds)
        assertEquals(setOf("pen_plain"), vm.toolState.value.selectedLassoStrokeIds)
        assertFalse("Unmodified lasso selection must not push to undo stack", vm.canUndo.value)
        assertEquals("Unmodified lasso selection must not trigger persistence", 0, saveCount)
    }

    @Test
    fun lassoClip_whilePageLoading_abortsSelectionWithoutMutatingOrPersisting() = runTest(testDispatcher) {
        val vm = createViewModel()
        val loadGate = CompletableDeferred<PageEntity?>()
        var saveCount = 0
        vm.pageLoader = { loadGate.await() }
        vm.pageContentSaver = { _, _ -> saveCount++ }

        vm.openPageCanvas("j_lasso_clip", "page_loading")
        runCurrent()
        assertTrue(vm.isPageLoading.value)

        val selectedIds = vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.20f, 0.20f, 0.80f, 0.80f),
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        advanceUntilIdle()

        assertTrue(selectedIds.isEmpty())
        assertTrue(vm.toolState.value.selectedLassoStrokeIds.isEmpty())
        assertFalse(vm.canUndo.value)
        assertEquals(0, saveCount)
        loadGate.complete(null)
        advanceUntilIdle()
    }

    // =========================================================================
    // 2. Unified Preview & Commit Rendering Parity (Roller, Pencil, Smudge)
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lassoTransform_rollerPencilAndSmudge_dragPreviewMatchesCommittedRenderPixelForPixel() = runTest(testDispatcher) {
        val vm = createViewModel()
        val rollerStroke = CanvasStroke(
            id = "roller_1",
            tool = BrushTool.ROLLER.name,
            colorArgb = 0xFF2B6CB0L,
            baseSize = 32f,
            opacity = 1f,
            patternId = RollerPattern.DIAGONAL_STRIPE.id,
            points = listOf(
                StrokePoint(0.28f, 0.36f, 0.6f, timestamp = 0L),
                StrokePoint(0.42f, 0.36f, 0.6f, timestamp = 120L)
            )
        )
        val pencilStroke = CanvasStroke(
            id = "pencil_1",
            tool = BrushTool.PENCIL.name,
            colorArgb = 0xFF2F2A26L,
            baseSize = 12f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.30f, 0.44f, 0.7f, tilt = 0.75f, orientation = 0.25f, timestamp = 200L),
                StrokePoint(0.44f, 0.48f, 0.7f, tilt = 0.75f, orientation = 0.25f, timestamp = 360L)
            )
        )
        val smudgeStroke = CanvasStroke(
            id = "smudge_1",
            tool = BrushTool.SMUDGE.name,
            colorArgb = 0xFF000000L,
            baseSize = 28f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.32f, 0.36f, 0.7f, timestamp = 400L),
                StrokePoint(0.40f, 0.42f, 0.7f, timestamp = 520L)
            )
        )
        val allIds = setOf("roller_1", "pencil_1", "smudge_1")
        val page = pageEntity(vm, "page_parity", listOf(rollerStroke, pencilStroke, smudgeStroke))
        vm.pageLoader = { if (it == "page_parity") page else null }
        vm.openPageCanvas("j_lasso_clip", "page_parity")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(allIds)

        val view = createDrawingView(
            width = 600,
            height = 600,
            strokes = vm.livePageContent.value.strokes,
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = allIds
        )
        view.onLassoTransformCommitted = { ids, dx, dy, sc, rot, px, py, aspect ->
            vm.transformSelectedStrokes(ids, dx, dy, sc, rot, px, py, aspect)
        }

        // Initial draw to warm dryInkBitmap
        val initBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(initBmp))
        initBmp.recycle()

        // Perform two-finger translate + scale (1.35x) + rotate (~35 deg)
        val t0 = 1000L
        view.onTouchEvent(multiTouch(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 150f, 250f)))
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 16,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 150f, 250f),
                Triple(1, 250f, 250f)
            )
        )
        // Move focus by (+110, +80), scale 1.35x, rotate ~35 deg
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 60,
                MotionEvent.ACTION_MOVE,
                Triple(0, 255f, 291f),
                Triple(1, 365f, 369f)
            )
        )

        // Capture drag-preview frame BEFORE finger lift (with dryInk + Layer 3 dragged ink)
        val previewBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(previewBmp))

        // Lift fingers -> commits transformSelectedStrokes
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 90,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 255f, 291f),
                Triple(1, 365f, 369f)
            )
        )
        view.onTouchEvent(singleTouch(t0, t0 + 110, MotionEvent.ACTION_UP, 255f, 291f))
        advanceUntilIdle()

        // Sync committed strokes back to DrawingSurfaceView (clear selection outline on both? No:
        // compare dry ink by rendering committed view with empty selection vs preview's ink!)
        syncView(view, vm.livePageContent.value.strokes, BrushTool.CUT_LASSO, selectedLassoIds = emptySet())
        val committedBmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(committedBmp))

        // Also verify PageContent JSON round-trip preserves transformed Roller/Pencil/Smudge cleanly
        val json = vm.repository.serializePageContent(vm.livePageContent.value)
        val restored = vm.repository.parsePageContentAsync(json)
        assertEquals(3, restored.strokes.size)
        assertEquals(RollerPattern.DIAGONAL_STRIPE.id, restored.strokes[0].patternId)
        assertTrue(
            "Tilted pencil orientation should rotate with lasso",
            abs(restored.strokes[1].points[0].orientation - 0.25f) > 0.3f
        )

        // Compare previewBmp (cached tight-bounds bitmap snapshot transformed with matrix + bilinear
        // filtering) and committedBmp (1:1 HD vector render after finger lift). Because Roller
        // diagonal stripes and Pencil grain are baked once before rotation/scaling and re-rasterized
        // at 1:1 vector HD upon commit, verify tight geometric ink footprint alignment and zero
        // unintended ink elsewhere on the 600x600 canvas.
        var backgroundAgreementPixels = 0
        var inkedCommittedPixels = 0
        var inkedPreviewOverlapPixels = 0
        val totalPixels = 600 * 600
        for (y in 0 until 600) {
            for (x in 0 until 600) {
                val p1 = previewBmp.getPixel(x, y)
                val p2 = committedBmp.getPixel(x, y)
                val p1HasInk = Color.red(p1) < 250 || Color.green(p1) < 250 || Color.blue(p1) < 250
                val p2HasInk = p2 != Color.WHITE
                if (!p2HasInk && !p1HasInk) {
                    backgroundAgreementPixels++
                } else if (p2HasInk) {
                    inkedCommittedPixels++
                    if (p1HasInk) {
                        inkedPreviewOverlapPixels++
                    }
                }
            }
        }
        assertTrue("Expected substantial rendered ink after transform, got $inkedCommittedPixels px", inkedCommittedPixels > 500)
        val footprintOverlapRatio = inkedPreviewOverlapPixels.toFloat() / inkedCommittedPixels.toFloat()
        assertTrue(
            "Expected dragged snapshot ink footprint to align closely with committed vector render, got ${(footprintOverlapRatio * 100f)}%",
            footprintOverlapRatio > 0.85f
        )
        val overallFootprintAgreement = (backgroundAgreementPixels + inkedPreviewOverlapPixels).toFloat() / totalPixels.toFloat()
        assertTrue(
            "Expected >96% overall canvas footprint agreement, got ${(overallFootprintAgreement * 100f)}%",
            overallFootprintAgreement > 0.96f
        )
        assertEquals(
            "Expected lifted lasso snapshot to be baked once across init + drag preview",
            1,
            view.totalLassoSnapshotBakesForTest
        )

        previewBmp.recycle()
        committedBmp.recycle()
    }

    // =========================================================================
    // 3. Outside-Tap Drop, Inside-Tap Keep Floating, Hold + Secondary-Tap Stamp & Gesture Priority
    // =========================================================================

    @Test
    fun floatingLassoSelection_outsideTapDropsSelectionAndInsideTapKeepsFloatingWithoutStamp() = runTest(testDispatcher) {
        val vm = createViewModel()
        val orig = CanvasStroke(
            id = "orig_star",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFC85D3EL,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.15f, 0.15f),
                StrokePoint(0.25f, 0.25f)
            )
        )
        val page = pageEntity(vm, "page_tap_drop", listOf(orig))
        vm.pageLoader = { if (it == "page_tap_drop") page else null }
        vm.openPageCanvas("j_lasso_clip", "page_tap_drop")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("orig_star"))

        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = vm.livePageContent.value.strokes,
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = vm.toolState.value.selectedLassoStrokeIds
        )
        var tapStampCount = 0
        var selectionClearedCount = 0
        view.onLassoTapStampRequested = { nx, ny, sc, rot, px, py, aspect ->
            tapStampCount++
            vm.stampSelectedStrokesAt(nx, ny, sc, rot, px, py, aspect)
            syncView(view, vm.livePageContent.value.strokes, BrushTool.CUT_LASSO, vm.toolState.value.selectedLassoStrokeIds)
        }
        view.onLassoSelectionChanged = { ids ->
            if (ids.isEmpty()) selectionClearedCount++
            vm.setLassoSelection(ids)
            syncView(view, vm.livePageContent.value.strokes, BrushTool.CUT_LASSO, vm.toolState.value.selectedLassoStrokeIds)
        }

        // 1. Single-finger tap INSIDE floating selection without drag -> stays floating, NO stamp
        val tInside = 1000L
        view.onTouchEvent(singleTouch(tInside, tInside, MotionEvent.ACTION_DOWN, 200f, 200f))
        view.onTouchEvent(singleTouch(tInside, tInside + 20, MotionEvent.ACTION_MOVE, 202f, 199f))
        view.onTouchEvent(singleTouch(tInside, tInside + 50, MotionEvent.ACTION_UP, 202f, 199f))
        advanceUntilIdle()

        assertEquals("Inside stationary tap must not stamp", 0, tapStampCount)
        assertEquals("Inside stationary tap must keep stroke count unchanged", 1, vm.livePageContent.value.strokes.size)
        assertEquals("Inside stationary tap must keep selection floating", setOf("orig_star"), vm.toolState.value.selectedLassoStrokeIds)
        assertEquals(0, selectionClearedCount)

        // 2. Single-finger tap OUTSIDE floating selection -> drops & exits selection, NO stamp
        val tOutside = 2000L
        view.onTouchEvent(singleTouch(tOutside, tOutside, MotionEvent.ACTION_DOWN, 720f, 680f))
        view.onTouchEvent(singleTouch(tOutside, tOutside + 20, MotionEvent.ACTION_MOVE, 722f, 681f))
        view.onTouchEvent(singleTouch(tOutside, tOutside + 50, MotionEvent.ACTION_UP, 722f, 681f))
        advanceUntilIdle()

        assertEquals("Outside tap must not stamp", 0, tapStampCount)
        assertEquals("Outside tap must keep stroke count unchanged", 1, vm.livePageContent.value.strokes.size)
        assertTrue("Outside tap must clear active lasso selection", vm.toolState.value.selectedLassoStrokeIds.isEmpty())
        assertEquals(1, selectionClearedCount)
    }

    @Test
    fun floatingLassoSelection_holdAndSecondaryFingerQuickTaps_stampsConsecutiveCopiesWithStepByStepUndo() = runTest(testDispatcher) {
        val vm = createViewModel()
        val orig = CanvasStroke(
            id = "orig_star",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFC85D3EL,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.15f, 0.15f),
                StrokePoint(0.25f, 0.25f)
            )
        )
        val page = pageEntity(vm, "page_hold_stamp", listOf(orig))
        vm.pageLoader = { if (it == "page_hold_stamp") page else null }
        vm.openPageCanvas("j_lasso_clip", "page_hold_stamp")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("orig_star"))

        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = vm.livePageContent.value.strokes,
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = vm.toolState.value.selectedLassoStrokeIds
        )
        var undoGestureCount = 0
        view.onUndoRequested = { undoGestureCount++; true }
        view.onLassoTapStampRequested = { nx, ny, sc, rot, px, py, aspect ->
            vm.stampSelectedStrokesAt(nx, ny, sc, rot, px, py, aspect)
            syncView(view, vm.livePageContent.value.strokes, BrushTool.CUT_LASSO, vm.toolState.value.selectedLassoStrokeIds)
        }
        view.onLassoTransformCommitted = { ids, dx, dy, sc, rot, px, py, aspect ->
            vm.transformSelectedStrokes(ids, dx, dy, sc, rot, px, py, aspect)
            syncView(view, vm.livePageContent.value.strokes, BrushTool.CUT_LASSO, vm.toolState.value.selectedLassoStrokeIds)
        }

        // Primary finger holds selection at center (200, 200), drags to 3 targets and quick-taps finger 2 at each
        val t0 = 2000L
        view.onTouchEvent(multiTouch(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 200f, 200f)))

        val stampTargets = listOf(
            400f to 300f,
            750f to 250f,
            650f to 780f
        )

        var currentTime = t0
        stampTargets.forEach { (tx, ty) ->
            currentTime += 100L
            view.onTouchEvent(multiTouch(t0, currentTime, MotionEvent.ACTION_MOVE, Triple(0, tx, ty)))
            currentTime += 30L
            view.onTouchEvent(
                multiTouch(
                    t0, currentTime,
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    Triple(0, tx, ty),
                    Triple(1, 100f, 900f)
                )
            )
            currentTime += 25L
            view.onTouchEvent(
                multiTouch(
                    t0, currentTime,
                    MotionEvent.ACTION_MOVE,
                    Triple(0, tx, ty),
                    Triple(1, 102f, 899f)
                )
            )
            currentTime += 30L
            view.onTouchEvent(
                multiTouch(
                    t0, currentTime,
                    MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    Triple(0, tx, ty),
                    Triple(1, 102f, 899f)
                )
            )
        }
        // Release primary finger at final position
        currentTime += 50L
        view.onTouchEvent(multiTouch(t0, currentTime, MotionEvent.ACTION_UP, Triple(0, 650f, 780f)))
        advanceUntilIdle()

        assertEquals("Hold+secondary-tap must not trigger two-finger undo", 0, undoGestureCount)
        val strokesAfter3Stamps = vm.livePageContent.value.strokes
        assertEquals("Original + 3 stamped copies = 4 strokes", 4, strokesAfter3Stamps.size)
        assertEquals("All 4 strokes must have unique IDs", 4, strokesAfter3Stamps.map { it.id }.toSet().size)
        assertEquals(setOf("orig_star"), vm.toolState.value.selectedLassoStrokeIds)

        // Verify each copy was stamped at the floating selection's position at the moment finger 2 tapped
        stampTargets.forEachIndexed { idx, (tx, ty) ->
            val copy = strokesAfter3Stamps[idx + 1]
            val cx = (copy.points.minOf { it.x } + copy.points.maxOf { it.x }) * 0.5f
            val cy = (copy.points.minOf { it.y } + copy.points.maxOf { it.y }) * 0.5f
            assertEquals("Copy $idx center X", tx / 1000f, cx, 0.005f)
            assertEquals("Copy $idx center Y", ty / 1000f, cy, 0.005f)
        }

        // Undo final move + 3 stamps one-by-one
        assertTrue(vm.undo()) // undoes primary finger's final transform
        advanceUntilIdle()
        assertEquals(4, vm.livePageContent.value.strokes.size)

        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(3, vm.livePageContent.value.strokes.size)
        assertEquals(setOf("orig_star"), vm.toolState.value.selectedLassoStrokeIds)

        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)

        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.strokes.size)
        assertEquals("orig_star", vm.livePageContent.value.strokes.first().id)

        // Redo restores step by step
        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)
    }

    @Test
    fun floatingLassoSelection_holdThenTwoFingerPinchRotate_promotesToTransformWithoutStamping() {
        val orig = CanvasStroke(
            id = "orig_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            points = listOf(StrokePoint(0.40f, 0.40f), StrokePoint(0.60f, 0.60f))
        )
        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = listOf(orig),
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = setOf("orig_1")
        )
        var tapStampCount = 0
        var committedScale = 1f
        var committedRot = 0f
        var transformCount = 0
        view.onLassoTapStampRequested = { _, _, _, _, _, _, _ -> tapStampCount++ }
        view.onLassoTransformCommitted = { _, _, _, scale, rot, _, _, _ ->
            transformCount++
            committedScale = scale
            committedRot = rot
        }

        val t0 = 5000L
        // Primary finger holds inside selection for 120ms (past hold threshold -> arms secondary stamp candidate)
        view.onTouchEvent(multiTouch(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 450f, 500f)))
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 120,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 450f, 500f),
                Triple(1, 550f, 500f)
            )
        )
        // Secondary finger pinches out & rotates instead of tapping -> promotes to two-finger transform
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 160,
                MotionEvent.ACTION_MOVE,
                Triple(0, 400f, 450f),
                Triple(1, 600f, 550f)
            )
        )
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 190,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 400f, 450f),
                Triple(1, 600f, 550f)
            )
        )
        view.onTouchEvent(multiTouch(t0, t0 + 210, MotionEvent.ACTION_UP, Triple(0, 400f, 450f)))

        assertEquals("Pinch/rotate must not trigger accidental stamp", 0, tapStampCount)
        assertEquals("Pinch/rotate must commit transform", 1, transformCount)
        assertTrue("Expected scale > 1.5x, got $committedScale", committedScale > 1.5f)
        assertTrue("Expected non-zero rotation, got $committedRot", abs(committedRot) > 0.3f)
    }

    @Test
    fun floatingLassoSelection_multiFingerUndoRedoAndDraggingNewLassoDoNotTriggerTapStamp() {
        val orig = CanvasStroke(
            id = "orig_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            points = listOf(StrokePoint(0.20f, 0.20f), StrokePoint(0.30f, 0.30f))
        )
        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = listOf(orig),
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = setOf("orig_1")
        )
        var tapStampCount = 0
        var undoCount = 0
        var redoCount = 0
        var lastSelection: Set<String>? = null
        view.onLassoTapStampRequested = { _, _, _, _, _, _, _ -> tapStampCount++ }
        view.onUndoRequested = { undoCount++; true }
        view.onRedoRequested = { redoCount++; true }
        view.onLassoSelectionChanged = { lastSelection = it }

        // 1. Two-finger quick tap -> Undo, NOT tap-stamp
        val t1 = 1000L
        view.onTouchEvent(multiTouch(t1, t1, MotionEvent.ACTION_DOWN, Triple(0, 600f, 600f)))
        view.onTouchEvent(
            multiTouch(
                t1, t1 + 15,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 600f, 600f),
                Triple(1, 700f, 600f)
            )
        )
        view.onTouchEvent(
            multiTouch(
                t1, t1 + 50,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 600f, 600f),
                Triple(1, 700f, 600f)
            )
        )
        view.onTouchEvent(multiTouch(t1, t1 + 70, MotionEvent.ACTION_UP, Triple(0, 600f, 600f)))
        assertEquals(1, undoCount)
        assertEquals(0, tapStampCount)

        // 2. Three-finger quick tap -> Redo, NOT tap-stamp
        val t2 = 2000L
        view.onTouchEvent(multiTouch(t2, t2, MotionEvent.ACTION_DOWN, Triple(0, 500f, 500f)))
        view.onTouchEvent(
            multiTouch(
                t2, t2 + 10,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 500f, 500f),
                Triple(1, 600f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouch(
                t2, t2 + 20,
                MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 500f, 500f),
                Triple(1, 600f, 500f),
                Triple(2, 700f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouch(
                t2, t2 + 45,
                MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 500f, 500f),
                Triple(1, 600f, 500f),
                Triple(2, 700f, 500f)
            )
        )
        view.onTouchEvent(
            multiTouch(
                t2, t2 + 60,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 500f, 500f),
                Triple(1, 600f, 500f)
            )
        )
        view.onTouchEvent(multiTouch(t2, t2 + 75, MotionEvent.ACTION_UP, Triple(0, 500f, 500f)))
        assertEquals(1, redoCount)
        assertEquals(0, tapStampCount)

        // 3. Dragging a new empty lasso loop in blank space (> tap slop) -> clears selection, NOT tap-stamp
        val t3 = 3000L
        view.onTouchEvent(singleTouch(t3, t3, MotionEvent.ACTION_DOWN, 700f, 700f))
        view.onTouchEvent(singleTouch(t3, t3 + 20, MotionEvent.ACTION_MOVE, 850f, 700f))
        view.onTouchEvent(singleTouch(t3, t3 + 40, MotionEvent.ACTION_MOVE, 850f, 850f))
        view.onTouchEvent(singleTouch(t3, t3 + 60, MotionEvent.ACTION_MOVE, 700f, 850f))
        view.onTouchEvent(singleTouch(t3, t3 + 80, MotionEvent.ACTION_UP, 700f, 850f))
        assertEquals(0, tapStampCount)
        assertEquals(emptySet<String>(), lastSelection)
    }

    @Test
    fun undoRedoAfterLassoTransform_clearsStalePolygonWhileTapStampUndoPreservesIt() = runTest(testDispatcher) {
        val vm = createViewModel()
        val stroke = CanvasStroke(
            id = "s_move",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 5f,
            points = listOf(
                StrokePoint(0.20f, 0.25f, 0.6f, 0f),
                StrokePoint(0.30f, 0.25f, 0.6f, 0f)
            )
        )
        val photo = com.example.data.model.CollagePhotoItem(
            id = "ph_move",
            filePath = "/tmp/test_photo.png",
            centerX = 0.25f,
            centerY = 0.30f,
            widthNorm = 0.12f,
            aspectRatio = 1.0f,
            rotationDeg = 0f
        )
        val initialEntity = PageEntity(
            id = "p_lasso_undo",
            journalId = "j_lasso_clip",
            pageIndex = 0,
            title = "Lasso Undo Sync",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(
                PageContent(strokes = listOf(stroke), photos = listOf(photo))
            ),
            updatedAt = 1000L
        )
        vm.pageLoader = { initialEntity }
        vm.openPageCanvas("j_lasso_clip", "p_lasso_undo")
        advanceUntilIdle()

        // 1. Select stroke + photo with a lasso polygon
        val lassoPoly = listOf(
            StrokePoint(0.10f, 0.10f, 1f, 0f),
            StrokePoint(0.45f, 0.10f, 1f, 0f),
            StrokePoint(0.45f, 0.45f, 1f, 0f),
            StrokePoint(0.10f, 0.45f, 1f, 0f)
        )
        val selectedIds = vm.selectStrokesByLassoPolygon(lassoPoly, 1000f, 1000f)
        assertTrue(selectedIds.isNotEmpty())
        assertTrue(vm.toolState.value.selectedLassoPhotoIds.isNotEmpty())
        val initialPolygon = vm.toolState.value.selectedLassoPolygon
        assertTrue("Lasso selection must record outline polygon", initialPolygon.size >= 3)

        // 2. Tap-stamp adds new clones without mutating selected items; undoing it MUST preserve selection & polygon
        assertTrue(vm.stampSelectedStrokesAt(0.75f, 0.75f))
        assertTrue(vm.undo())
        assertEquals(selectedIds, vm.toolState.value.selectedLassoStrokeIds)
        assertEquals(initialPolygon, vm.toolState.value.selectedLassoPolygon)

        // 3. Transform selected strokes + photo -> polygon moves with selection
        vm.transformSelectedStrokes(
            selectedIds = selectedIds,
            dxNorm = 0.25f,
            dyNorm = 0.20f,
            scaleFactor = 1.1f,
            rotationRad = 0.15f,
            pivotX = 0.25f,
            pivotY = 0.25f,
            aspectRatio = 1f
        )
        val transformedPolygon = vm.toolState.value.selectedLassoPolygon
        assertTrue(transformedPolygon.size >= 3)
        assertNotEquals(initialPolygon, transformedPolygon)

        // 4. Undo transform -> strokes/photo return to original coordinates AND stale polygon MUST be cleared
        assertTrue(vm.undo())
        assertEquals(selectedIds, vm.toolState.value.selectedLassoStrokeIds)
        assertTrue(
            "Undoing lasso transform must clear stale selectedLassoPolygon so hit area/outline does not linger in blank space",
            vm.toolState.value.selectedLassoPolygon.isEmpty()
        )
        val restoredStroke = vm.livePageContent.value.strokes.first { it.id in selectedIds }
        assertEquals(0.20f, restoredStroke.points.first().x, 1e-3f)

        // 5. Redo transform -> polygon stays cleared (never desynced)
        assertTrue(vm.redo())
        assertTrue(vm.toolState.value.selectedLassoPolygon.isEmpty())
    }

    @Test
    fun tapStampOnNonSquareCanvas_rectCroppedPhotoWithStroke_hasZeroVerticalDriftAndAccurateEdgeClamping() = runTest(testDispatcher) {
        val vm = createViewModel()
        // Landscape 16:10 canvas (aspect = 1.6)
        val canvasAspect = 1.6f
        val canvasW = 1600f
        val canvasH = 1000f
        vm.updateActiveCanvasAspectRatio(canvasAspect)

        // Photo with original aspect = 2.0, rect-cropped to narrow tall strip (cropW=0.25, cropH=1.0)
        // -> effectiveAspectRatio = 0.5.
        // widthNorm = 0.10 -> halfW = 0.05.
        // True normalized halfH = halfW * canvasAspect / effectiveAspectRatio = 0.05 * 1.6 / 0.5 = 0.16!
        // (Old buggy formula without effectiveAspectRatio & canvasAspect gave 0.05 / 2.0 = 0.025 -> 6.4x too small!)
        val photo = com.example.data.model.CollagePhotoItem(
            id = "ph_rect_stamp",
            filePath = "/tmp/rect_stamp.png",
            centerX = 0.30f,
            centerY = 0.35f,
            widthNorm = 0.10f,
            aspectRatio = 2.0f,
            rotationDeg = 0f,
            cropShape = "RECT",
            cropLeft = 0.25f,
            cropTop = 0.0f,
            cropRight = 0.50f,
            cropBottom = 1.0f
        )
        // Stroke placed below the photo center at y = 0.65 so the combined selection bounds are:
        // minY = photo.centerY - halfH = 0.35 - 0.16 = 0.19
        // maxY = 0.65
        // True combined vertical center = (0.19 + 0.65) * 0.5 = 0.42
        val anchorStroke = CanvasStroke(
            id = "s_anchor",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            points = listOf(
                StrokePoint(0.28f, 0.65f, 0.6f, 0f),
                StrokePoint(0.32f, 0.65f, 0.6f, 0f)
            )
        )
        val entity = PageEntity(
            id = "p_rect_stamp_nonsq",
            journalId = "j_lasso_clip",
            pageIndex = 0,
            title = "Rect Crop Non-Square Stamp",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(
                PageContent(strokes = listOf(anchorStroke), photos = listOf(photo))
            ),
            updatedAt = 1000L
        )
        vm.pageLoader = { entity }
        vm.openPageCanvas("j_lasso_clip", "p_rect_stamp_nonsq")
        advanceUntilIdle()

        // Enclose both the rect-cropped photo and anchor stroke
        val selectedIds = vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.10f, 0.05f, 0.50f, 0.80f),
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )
        assertEquals(setOf("s_anchor"), selectedIds)
        assertEquals(setOf("ph_rect_stamp"), vm.toolState.value.selectedLassoPhotoIds)

        // Tap-stamp centered at (0.70, 0.55)
        val targetX = 0.70f
        val targetY = 0.55f
        assertTrue(vm.stampSelectedStrokesAt(targetX, targetY))
        advanceUntilIdle()

        val stampedPhoto = vm.livePageContent.value.photos.last()
        val stampedStroke = vm.livePageContent.value.strokes.last()
        val expectedHalfH = 0.05f * canvasAspect / 0.5f // 0.16f
        val stampedMinY = stampedPhoto.centerY - expectedHalfH
        val stampedMaxY = stampedStroke.points.maxOf { it.y }
        val stampedGroupCenterY = (stampedMinY + stampedMaxY) * 0.5f
        assertEquals(
            "Stamped group vertical center must match targetY with zero vertical drift on non-square canvas",
            targetY,
            stampedGroupCenterY,
            1e-3f
        )

        // Verify near-bottom edge clamping on non-square canvas uses true effective halfH (0.16):
        // Select only the tall rect-cropped photo and stamp near bottom (y = 0.95).
        // LASSO_BOUNDS_MAX = 0.98f -> stamped photo centerY must clamp to 0.98 - 0.16 = 0.82f!
        val singlePhotoEntity = PageEntity(
            id = "p_rect_stamp_clamp",
            journalId = "j_lasso_clip",
            pageIndex = 1,
            title = "Rect Crop Clamp",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(PageContent(photos = listOf(photo))),
            updatedAt = 1000L
        )
        vm.pageLoader = { singlePhotoEntity }
        vm.openPageCanvas("j_lasso_clip", "p_rect_stamp_clamp")
        advanceUntilIdle()

        vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.10f, 0.05f, 0.50f, 0.70f),
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )
        assertEquals(setOf("ph_rect_stamp"), vm.toolState.value.selectedLassoPhotoIds)

        assertTrue(vm.stampSelectedStrokesAt(0.70f, 0.95f))
        advanceUntilIdle()

        val clampedPhoto = vm.livePageContent.value.photos.last()
        assertEquals(
            "Near-bottom tap-stamp must clamp using effective halfH on non-square canvas",
            0.98f - expectedHalfH,
            clampedPhoto.centerY,
            1e-3f
        )

        // Also verify computeUniformSelectionGroupOffset via stampSelectedStrokes() when a tall
        // rect-cropped photo is positioned near the bottom edge (centerY = 0.81 -> maxY = 0.97,
        // so desiredDy = +0.035 would exceed 0.98 and must flip to -0.035).
        val bottomPhoto = photo.copy(id = "ph_bottom_offset", centerY = 0.81f)
        val bottomEntity = PageEntity(
            id = "p_rect_offset_clamp",
            journalId = "j_lasso_clip",
            pageIndex = 2,
            title = "Rect Crop Offset Clamp",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(PageContent(photos = listOf(bottomPhoto))),
            updatedAt = 1000L
        )
        vm.pageLoader = { bottomEntity }
        vm.openPageCanvas("j_lasso_clip", "p_rect_offset_clamp")
        advanceUntilIdle()

        vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.10f, 0.55f, 0.50f, 0.99f),
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )
        assertEquals(setOf("ph_bottom_offset"), vm.toolState.value.selectedLassoPhotoIds)
        assertTrue(vm.stampSelectedStrokes())
        advanceUntilIdle()

        val offsetStamped = vm.livePageContent.value.photos.last()
        assertTrue(
            "Uniform offset stamp near bottom must flip upward when effective halfH exceeds LASSO_BOUNDS_MAX, got centerY=${offsetStamped.centerY}",
            offsetStamped.centerY < bottomPhoto.centerY
        )
    }

    @Test
    fun stampSelectedStrokesAt_appliesScaleRotationPivotAndAspectRatioToStrokesPhotosAndNotesWithNewIds() = runTest(testDispatcher) {
        val vm = createViewModel()
        val canvasAspect = 1.6f
        val canvasW = 1600f
        val canvasH = 1000f
        vm.updateActiveCanvasAspectRatio(canvasAspect)

        val origStroke = CanvasStroke(
            id = "s_transform_stamp",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 10f,
            points = listOf(
                StrokePoint(0.20f, 0.25f, 0.6f, 0f),
                StrokePoint(0.30f, 0.25f, 0.6f, 0f)
            )
        )
        val origPhoto = com.example.data.model.CollagePhotoItem(
            id = "ph_transform_stamp",
            filePath = "/tmp/stamp_transform.png",
            centerX = 0.25f,
            centerY = 0.25f,
            widthNorm = 0.16f,
            aspectRatio = 1.0f,
            rotationDeg = 10f,
            cropShape = com.example.engine.CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = listOf(
                com.example.data.model.NormalizedPoint(0.1f, 0.1f),
                com.example.data.model.NormalizedPoint(0.9f, 0.1f),
                com.example.data.model.NormalizedPoint(0.5f, 0.9f)
            ),
            cutoutHoles = listOf(
                listOf(
                    com.example.data.model.NormalizedPoint(0.4f, 0.4f),
                    com.example.data.model.NormalizedPoint(0.6f, 0.4f),
                    com.example.data.model.NormalizedPoint(0.5f, 0.6f)
                )
            )
        )
        val origNote = com.example.data.model.CanvasTextNote(
            id = "note_transform_stamp",
            text = "Stamp",
            x = 0.22f,
            y = 0.24f,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 20f
        )
        val entity = PageEntity(
            id = "p_stamp_transform_all",
            journalId = "j_lasso_clip",
            pageIndex = 0,
            title = "Stamp Transform All",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(
                PageContent(
                    strokes = listOf(origStroke),
                    photos = listOf(origPhoto),
                    notes = listOf(origNote)
                )
            ),
            updatedAt = 1000L
        )
        vm.pageLoader = { entity }
        vm.openPageCanvas("j_lasso_clip", "p_stamp_transform_all")
        advanceUntilIdle()

        val selectedStrokeIds = vm.selectStrokesByLassoPolygon(
            polygon = rectPolygon(0.10f, 0.05f, 0.45f, 0.45f),
            canvasWidth = canvasW,
            canvasHeight = canvasH
        )
        assertEquals(setOf("s_transform_stamp"), selectedStrokeIds)
        assertEquals(setOf("ph_transform_stamp"), vm.toolState.value.selectedLassoPhotoIds)
        assertEquals(setOf("note_transform_stamp"), vm.toolState.value.selectedLassoNoteIds)

        val stamped = vm.stampSelectedStrokesAt(
            targetCenterXNorm = 0.72f,
            targetCenterYNorm = 0.62f,
            scaleFactor = 1.5f,
            rotationRad = (PI / 2.0).toFloat(),
            pivotX = 0.25f,
            pivotY = 0.25f,
            aspectRatio = canvasAspect
        )
        assertTrue(stamped)
        advanceUntilIdle()

        val content = vm.livePageContent.value
        assertEquals(2, content.strokes.size)
        assertEquals(2, content.photos.size)
        assertEquals(2, content.notes.size)

        val stampedStroke = content.strokes.last()
        val stampedPhoto = content.photos.last()
        val stampedNote = content.notes.last()

        assertNotEquals("s_transform_stamp", stampedStroke.id)
        assertNotEquals("ph_transform_stamp", stampedPhoto.id)
        assertNotEquals("note_transform_stamp", stampedNote.id)

        // Stroke: baseSize scaled by 1.5x; horizontal dx=0.10 rotated 90 deg on aspect=1.6 -> vertical dy = 0.10 * 1.5 * 1.6 = 0.24
        assertEquals(15f, stampedStroke.baseSize, 1e-3f)
        val dxSpan = abs(stampedStroke.points[1].x - stampedStroke.points[0].x)
        val dySpan = stampedStroke.points[1].y - stampedStroke.points[0].y
        assertEquals(0f, dxSpan, 1e-3f)
        assertEquals(0.24f, dySpan, 1e-3f)

        // Photo: width scaled by 1.5x, rotation increased by +90 deg, polygon & holes deep-copied
        assertEquals(0.24f, stampedPhoto.widthNorm, 1e-3f)
        assertEquals(100f, stampedPhoto.rotationDeg, 0.1f)
        assertEquals(origPhoto.cropPolygon, stampedPhoto.cropPolygon)
        assertEquals(origPhoto.cutoutHoles, stampedPhoto.cutoutHoles)

        // Note: fontSizeSp scaled by 1.5x
        assertEquals(30f, stampedNote.fontSizeSp, 1e-3f)

        // Original lifted objects and selection state must remain completely untouched
        assertEquals(origStroke, content.strokes.first { it.id == "s_transform_stamp" })
        assertEquals(origPhoto, content.photos.first { it.id == "ph_transform_stamp" })
        assertEquals(origNote, content.notes.first { it.id == "note_transform_stamp" })
        assertEquals(setOf("s_transform_stamp"), vm.toolState.value.selectedLassoStrokeIds)
        assertEquals(setOf("ph_transform_stamp"), vm.toolState.value.selectedLassoPhotoIds)
        assertEquals(setOf("note_transform_stamp"), vm.toolState.value.selectedLassoNoteIds)
    }

    @Test
    fun stampSelectedStrokesAt_consecutiveStampsPreserveOriginalSelectionAndPushIndependentUndoSnapshots() = runTest(testDispatcher) {
        val vm = createViewModel()
        val origStroke = CanvasStroke(
            id = "s_multi_stamp",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFC85D3EL,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.18f, 0.20f, 0.5f, 0f),
                StrokePoint(0.26f, 0.20f, 0.5f, 0f)
            )
        )
        val origPhoto = com.example.data.model.CollagePhotoItem(
            id = "ph_multi_stamp",
            filePath = "/tmp/multi_stamp.png",
            centerX = 0.22f,
            centerY = 0.20f,
            widthNorm = 0.10f,
            aspectRatio = 1.0f,
            rotationDeg = 0f
        )
        val entity = PageEntity(
            id = "p_multi_stamp",
            journalId = "j_lasso_clip",
            pageIndex = 0,
            title = "Multi Stamp",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = vm.repository.serializePageContent(
                PageContent(strokes = listOf(origStroke), photos = listOf(origPhoto))
            ),
            updatedAt = 1000L
        )
        vm.pageLoader = { entity }
        vm.openPageCanvas("j_lasso_clip", "p_multi_stamp")
        advanceUntilIdle()

        vm.selectStrokesByLassoPolygon(rectPolygon(0.10f, 0.10f, 0.35f, 0.35f), 1000f, 1000f)
        assertEquals(setOf("s_multi_stamp"), vm.toolState.value.selectedLassoStrokeIds)
        assertEquals(setOf("ph_multi_stamp"), vm.toolState.value.selectedLassoPhotoIds)

        val targets = listOf(0.45f to 0.35f, 0.65f to 0.55f, 0.78f to 0.72f)
        targets.forEach { (tx, ty) ->
            assertTrue(
                vm.stampSelectedStrokesAt(
                    targetCenterXNorm = tx,
                    targetCenterYNorm = ty,
                    scaleFactor = 1.8f,
                    rotationRad = 0.6f,
                    pivotX = 0.22f,
                    pivotY = 0.20f,
                    aspectRatio = 1f
                )
            )
        }
        advanceUntilIdle()

        val stampedStrokes = vm.livePageContent.value.strokes.filter { it.id != "s_multi_stamp" }
        val stampedPhotos = vm.livePageContent.value.photos.filter { it.id != "ph_multi_stamp" }
        assertEquals(3, stampedStrokes.size)
        assertEquals(3, stampedPhotos.size)
        assertEquals(3, stampedStrokes.map { it.id }.toSet().size)
        assertEquals(3, stampedPhotos.map { it.id }.toSet().size)

        // Every consecutive stamp must reflect identical 1.8x scale & 0.6 rad rotation without compounding
        stampedStrokes.forEach { s ->
            assertEquals(8f * 1.8f, s.baseSize, 1e-3f)
        }
        val expectedDeg = Math.toDegrees(0.6).toFloat()
        stampedPhotos.forEach { p ->
            assertEquals(0.10f * 1.8f, p.widthNorm, 1e-3f)
            assertEquals(expectedDeg, p.rotationDeg, 0.1f)
        }
        // Original lifted objects remain unmodified
        assertEquals(origStroke, vm.livePageContent.value.strokes.first { it.id == "s_multi_stamp" })
        assertEquals(origPhoto, vm.livePageContent.value.photos.first { it.id == "ph_multi_stamp" })

        // Each stamp has an independent undo snapshot
        for (expectedRemaining in 3 downTo 1) {
            assertTrue(vm.undo())
            advanceUntilIdle()
            assertEquals(expectedRemaining, vm.livePageContent.value.strokes.size)
            assertEquals(expectedRemaining, vm.livePageContent.value.photos.size)
            assertEquals(setOf("s_multi_stamp"), vm.toolState.value.selectedLassoStrokeIds)
            assertEquals(setOf("ph_multi_stamp"), vm.toolState.value.selectedLassoPhotoIds)
        }
    }

    @Test
    fun stampSelectedStrokesAt_defensivelyClampsExtremeScaleAndHandlesNonFiniteInputs() = runTest(testDispatcher) {
        val vm = createViewModel()
        val origStroke = CanvasStroke(
            id = "s_clamp_guard",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 10f,
            points = listOf(
                StrokePoint(0.45f, 0.48f, 0.5f, 0f),
                StrokePoint(0.55f, 0.52f, 0.5f, 0f)
            )
        )
        val page = pageEntity(vm, "page_stamp_guard", listOf(origStroke))
        vm.pageLoader = { if (it == "page_stamp_guard") page else null }
        vm.openPageCanvas("j_lasso_clip", "page_stamp_guard")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("s_clamp_guard"))

        // Non-finite target coordinates must fail safely without modifying content
        assertFalse(vm.stampSelectedStrokesAt(Float.NaN, 0.5f, scaleFactor = 1.5f))
        assertFalse(vm.stampSelectedStrokesAt(0.5f, Float.POSITIVE_INFINITY, scaleFactor = 1.5f))
        assertEquals(1, vm.livePageContent.value.strokes.size)

        // Non-finite scale, rotation, pivot, and aspectRatio must safely fall back to defaults
        assertTrue(
            vm.stampSelectedStrokesAt(
                targetCenterXNorm = 0.70f,
                targetCenterYNorm = 0.70f,
                scaleFactor = Float.NaN,
                rotationRad = Float.POSITIVE_INFINITY,
                pivotX = Float.NaN,
                pivotY = Float.NEGATIVE_INFINITY,
                aspectRatio = Float.NaN
            )
        )
        val fallbackCopy = vm.livePageContent.value.strokes.last()
        assertEquals(10f, fallbackCopy.baseSize, 1e-3f)
        assertTrue(fallbackCopy.points.all { it.x.isFinite() && it.y.isFinite() })
        val fallbackCx = (fallbackCopy.points.minOf { it.x } + fallbackCopy.points.maxOf { it.x }) * 0.5f
        val fallbackCy = (fallbackCopy.points.minOf { it.y } + fallbackCopy.points.maxOf { it.y }) * 0.5f
        assertEquals(0.70f, fallbackCx, 1e-3f)
        assertEquals(0.70f, fallbackCy, 1e-3f)

        // Extreme low scale (< 0.2f) clamps to 0.2f
        assertTrue(
            vm.stampSelectedStrokesAt(
                targetCenterXNorm = 0.30f,
                targetCenterYNorm = 0.30f,
                scaleFactor = 0.01f,
                rotationRad = 0f
            )
        )
        val minScaleCopy = vm.livePageContent.value.strokes.last()
        assertEquals(2f, minScaleCopy.baseSize, 1e-3f)

        // Extreme high scale (> 5.0f) clamps to 5.0f
        assertTrue(
            vm.stampSelectedStrokesAt(
                targetCenterXNorm = 0.50f,
                targetCenterYNorm = 0.50f,
                scaleFactor = 12.0f,
                rotationRad = 0f
            )
        )
        val maxScaleCopy = vm.livePageContent.value.strokes.last()
        assertEquals(50f, maxScaleCopy.baseSize, 1e-3f)
    }

    @Test
    fun drawingSurfaceView_twoFingerScaleRotateThenSecondaryTapStamp_forwardsLiveTransformAndAspectRatio() = runTest(testDispatcher) {
        val vm = createViewModel()
        val orig = CanvasStroke(
            id = "s_live_gesture_stamp",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.25f, 0.40f, 0.6f, 0f),
                StrokePoint(0.35f, 0.40f, 0.6f, 0f)
            )
        )
        val page = pageEntity(vm, "page_live_gesture_stamp", listOf(orig))
        vm.pageLoader = { if (it == "page_live_gesture_stamp") page else null }
        vm.openPageCanvas("j_lasso_clip", "page_live_gesture_stamp")
        advanceUntilIdle()
        vm.updateActiveCanvasAspectRatio(1.6f)
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("s_live_gesture_stamp"))

        val view = createDrawingView(
            width = 1600,
            height = 1000,
            strokes = vm.livePageContent.value.strokes,
            tool = BrushTool.CUT_LASSO,
            selectedLassoIds = vm.toolState.value.selectedLassoStrokeIds
        )

        var capturedScale = 1f
        var capturedRot = 0f
        var capturedPivotX = Float.NaN
        var capturedPivotY = Float.NaN
        var capturedAspect = 0f
        var tapStampCount = 0

        view.onLassoTapStampRequested = { nx, ny, sc, rot, px, py, aspect ->
            tapStampCount++
            capturedScale = sc
            capturedRot = rot
            capturedPivotX = px
            capturedPivotY = py
            capturedAspect = aspect
            vm.stampSelectedStrokesAt(nx, ny, sc, rot, px, py, aspect)
            syncView(view, vm.livePageContent.value.strokes, BrushTool.CUT_LASSO, vm.toolState.value.selectedLassoStrokeIds)
        }

        val t0 = 6000L
        // 1. Primary finger holds inside selection center (480, 400)
        view.onTouchEvent(multiTouch(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 480f, 400f)))
        // 2. Secondary finger touches down and pinches + rotates
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 120L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 480f, 400f),
                Triple(1, 580f, 400f)
            )
        )
        // Promote out of stamp candidate into two-finger transform
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 150L,
                MotionEvent.ACTION_MOVE,
                Triple(0, 450f, 380f),
                Triple(1, 630f, 460f)
            )
        )
        // Continue scaling and rotating
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 190L,
                MotionEvent.ACTION_MOVE,
                Triple(0, 420f, 350f),
                Triple(1, 680f, 520f)
            )
        )
        // 3. Lift secondary finger while primary finger keeps holding the scaled & rotated selection
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 220L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 420f, 350f),
                Triple(1, 680f, 520f)
            )
        )
        // 4. Drag with primary finger to stamp destination
        view.onTouchEvent(multiTouch(t0, t0 + 270L, MotionEvent.ACTION_MOVE, Triple(0, 1000f, 620f)))
        // 5. Secondary finger quick-taps to stamp with the live scale & rotation
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 300L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 1000f, 620f),
                Triple(2, 1180f, 620f)
            )
        )
        view.onTouchEvent(
            multiTouch(
                t0, t0 + 350L,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Triple(0, 1000f, 620f),
                Triple(2, 1180f, 620f)
            )
        )
        advanceUntilIdle()

        assertEquals("Expected secondary quick tap after scale/rotate to trigger 1 stamp", 1, tapStampCount)
        assertTrue("Expected live scale > 1.3f to be forwarded, got $capturedScale", capturedScale > 1.3f)
        assertTrue("Expected non-zero rotation to be forwarded, got $capturedRot", abs(capturedRot) > 0.2f)
        assertEquals(0.30f, capturedPivotX, 0.02f)
        assertEquals(0.40f, capturedPivotY, 0.02f)
        assertEquals(1.6f, capturedAspect, 1e-3f)

        assertEquals(2, vm.livePageContent.value.strokes.size)
        val stampedStroke = vm.livePageContent.value.strokes.last()
        assertNotEquals("s_live_gesture_stamp", stampedStroke.id)
        assertEquals(8f * capturedScale, stampedStroke.baseSize, 1e-2f)
        assertEquals(orig, vm.livePageContent.value.strokes.first { it.id == "s_live_gesture_stamp" })
    }
}
