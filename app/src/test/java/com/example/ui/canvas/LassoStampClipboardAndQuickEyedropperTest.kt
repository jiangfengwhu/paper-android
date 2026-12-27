package com.example.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LassoStampClipboardAndQuickEyedropperTest {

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

    private fun createViewModel(
        savedPages: MutableList<Pair<String, PageContent>> = mutableListOf()
    ): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            pageSaveDebounceMillis = 0L
            lastLocationSaver = { _, _ -> }
            pageContentSaver = { pageId, content ->
                savedPages.add(pageId to content)
            }
        }
    }

    private fun makeStroke(
        id: String,
        points: List<StrokePoint>,
        colorArgb: Long = 0xFFC85D3EL,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = tool.name,
        colorArgb = colorArgb,
        baseSize = 6f,
        opacity = 1f,
        points = points
    )

    private fun pageEntity(
        vm: InkPaperViewModel,
        pageId: String,
        strokes: List<CanvasStroke>
    ): PageEntity = PageEntity(
        id = pageId,
        journalId = "j_lasso",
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
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        palmRejection: Boolean = false,
        smartShape: Boolean = true,
        selectedLassoIds: Set<String> = emptySet(),
        eyedropperActive: Boolean = false,
        loupeActive: Boolean = false,
        pageBackgroundArgb: Long? = null
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        view.updateState(
            strokes = strokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = palmRejection,
            rewindEnabled = true,
            smartShape = smartShape,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            eyedropperActive = eyedropperActive,
            loupeActive = loupeActive
        )
        return view
    }

    private fun singleTouchEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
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
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            0,
            0
        )
    }

    private fun twoFingerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
            MotionEvent.PointerProperties().apply {
                id = 1
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = x0
                y = y0
                pressure = 0.5f
                size = 1f
            },
            MotionEvent.PointerCoords().apply {
                x = x1
                y = y1
                pressure = 0.5f
                size = 1f
            }
        )
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            2,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            0,
            0
        )
    }

    // =========================================================================
    // 1. Lasso Stamp Duplication: Unique UUIDs, Relative Offset, Consecutive Stamp, Undo/Redo
    // =========================================================================

    @Test
    fun stampSelectedStrokes_generatesUniqueIdsPreservesRelativeGeometryAndSupportsConsecutiveStampUndoRedo() = runTest(testDispatcher) {
        val savedPages = mutableListOf<Pair<String, PageContent>>()
        val vm = createViewModel(savedPages)
        val s1 = makeStroke("orig_1", listOf(StrokePoint(0.20f, 0.25f), StrokePoint(0.30f, 0.35f)))
        val s2 = makeStroke("orig_2", listOf(StrokePoint(0.35f, 0.28f), StrokePoint(0.42f, 0.40f)))
        val page1 = pageEntity(vm, "page_1", listOf(s1, s2))
        vm.pageLoader = { if (it == "page_1") page1 else null }

        vm.openPageCanvas("j_lasso", "page_1")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("orig_1", "orig_2"))

        // First Stamp
        assertTrue(vm.stampSelectedStrokes())
        advanceUntilIdle()

        val afterFirstStamp = vm.livePageContent.value.strokes
        assertEquals(4, afterFirstStamp.size)
        // Original strokes remain untouched in place
        assertEquals(s1.points, afterFirstStamp[0].points)
        assertEquals(s2.points, afterFirstStamp[1].points)

        val stamp1A = afterFirstStamp[2]
        val stamp1B = afterFirstStamp[3]
        // Brand-new unique UUIDs
        assertNotEquals(s1.id, stamp1A.id)
        assertNotEquals(s2.id, stamp1B.id)
        assertNotEquals(stamp1A.id, stamp1B.id)
        // Selection moves onto the newly stamped copies for immediate consecutive stamping / dragging
        assertEquals(setOf(stamp1A.id, stamp1B.id), vm.toolState.value.selectedLassoStrokeIds)

        // Exact uniform offset & preserved inter-stroke relative geometry
        val expectedDx = InkPaperViewModel.LASSO_STAMP_OFFSET_X
        val expectedDy = InkPaperViewModel.LASSO_STAMP_OFFSET_Y
        assertEquals(s1.points[0].x + expectedDx, stamp1A.points[0].x, 0.0001f)
        assertEquals(s1.points[0].y + expectedDy, stamp1A.points[0].y, 0.0001f)
        val origInterDx = s2.points[0].x - s1.points[0].x
        val origInterDy = s2.points[0].y - s1.points[0].y
        assertEquals(origInterDx, stamp1B.points[0].x - stamp1A.points[0].x, 0.0001f)
        assertEquals(origInterDy, stamp1B.points[0].y - stamp1A.points[0].y, 0.0001f)

        // Second Consecutive Stamp (stamps the newly selected copies again)
        assertTrue(vm.stampSelectedStrokes())
        advanceUntilIdle()
        val afterSecondStamp = vm.livePageContent.value.strokes
        assertEquals(6, afterSecondStamp.size)
        val allIds = afterSecondStamp.map { it.id }.toSet()
        assertEquals(6, allIds.size)
        assertEquals(s1.points[0].x + expectedDx * 2f, afterSecondStamp[4].points[0].x, 0.0001f)
        assertEquals(s1.points[0].y + expectedDy * 2f, afterSecondStamp[4].points[0].y, 0.0001f)

        // Undo / Redo
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(4, vm.livePageContent.value.strokes.size)
        // Stale undone IDs are pruned cleanly from selection
        assertTrue(vm.toolState.value.selectedLassoStrokeIds.isEmpty())

        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(2, vm.livePageContent.value.strokes.size)

        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(4, vm.livePageContent.value.strokes.size)
        assertTrue(savedPages.isNotEmpty())
    }

    @Test
    fun stampSelectedStrokes_nearCanvasEdge_preservesRelativeGeometryUniformly() = runTest(testDispatcher) {
        val vm = createViewModel()
        val edgeStroke = makeStroke(
            "edge_1",
            listOf(StrokePoint(0.90f, 0.90f), StrokePoint(0.97f, 0.96f))
        )
        val page1 = pageEntity(vm, "page_edge", listOf(edgeStroke))
        vm.pageLoader = { if (it == "page_edge") page1 else null }

        vm.openPageCanvas("j_lasso", "page_edge")
        advanceUntilIdle()
        vm.setLassoSelection(setOf("edge_1"))

        assertTrue(vm.stampSelectedStrokes())
        advanceUntilIdle()

        val stamped = vm.livePageContent.value.strokes.last()
        val origSpanX = edgeStroke.points[1].x - edgeStroke.points[0].x
        val origSpanY = edgeStroke.points[1].y - edgeStroke.points[0].y
        val stampedSpanX = stamped.points[1].x - stamped.points[0].x
        val stampedSpanY = stamped.points[1].y - stamped.points[0].y
        assertEquals(origSpanX, stampedSpanX, 0.0001f)
        assertEquals(origSpanY, stampedSpanY, 0.0001f)
        assertTrue(stamped.points.all { it.x in 0.02f..0.98f && it.y in 0.02f..0.98f })
    }

    // =========================================================================
    // 2. Cross-Page Lasso Clipboard: Copy / Switch Page / Paste / Cut / Undo & Redo
    // =========================================================================

    @Test
    fun crossPageLassoClipboard_copySwitchPageAndPaste_preservesRelativeGeometryAndSupportsUndoRedo() = runTest(testDispatcher) {
        val savedPages = mutableListOf<Pair<String, PageContent>>()
        val vm = createViewModel(savedPages)
        val s1 = makeStroke("p1_s1", listOf(StrokePoint(0.18f, 0.22f), StrokePoint(0.28f, 0.34f)))
        val s2 = makeStroke("p1_s2", listOf(StrokePoint(0.32f, 0.26f), StrokePoint(0.45f, 0.38f)))
        val p2Existing = makeStroke("p2_existing", listOf(StrokePoint(0.70f, 0.70f), StrokePoint(0.80f, 0.80f)))
        val pages = mapOf(
            "page_a" to pageEntity(vm, "page_a", listOf(s1, s2)),
            "page_b" to pageEntity(vm, "page_b", listOf(p2Existing))
        )
        vm.pageLoader = { pages[it] }

        // Open Page A, select 2 strokes, copy to cross-page clipboard
        vm.openPageCanvas("j_lasso", "page_a")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("p1_s1", "p1_s2"))
        assertTrue(vm.copySelectedStrokesToClipboard())
        assertEquals(2, vm.lassoClipboardStrokes.value.size)

        // Switch to Page B: clipboard MUST survive page transition
        vm.openPageCanvas("j_lasso", "page_b")
        advanceUntilIdle()
        assertEquals(2, vm.lassoClipboardStrokes.value.size)
        assertEquals(1, vm.livePageContent.value.strokes.size)
        vm.selectTool(BrushTool.FOUNTAIN_PEN)

        // Paste onto Page B
        assertTrue(vm.pasteLassoClipboardStrokes())
        advanceUntilIdle()

        val pageBStrokes = vm.livePageContent.value.strokes
        assertEquals(3, pageBStrokes.size)
        val pasted1 = pageBStrokes[1]
        val pasted2 = pageBStrokes[2]

        // Brand-new unique UUIDs
        assertNotEquals(s1.id, pasted1.id)
        assertNotEquals(s2.id, pasted2.id)
        assertNotEquals(pasted1.id, pasted2.id)

        // Exact relative geometry preserved across pages
        assertEquals(s1.points, pasted1.points)
        assertEquals(s2.points, pasted2.points)
        assertEquals(s2.points[0].x - s1.points[0].x, pasted2.points[0].x - pasted1.points[0].x, 0.0001f)
        assertEquals(s2.points[0].y - s1.points[0].y, pasted2.points[0].y - pasted1.points[0].y, 0.0001f)

        // Automatically activates CUT_LASSO with pasted strokes highlighted for immediate positioning
        assertEquals(BrushTool.CUT_LASSO, vm.toolState.value.activeTool)
        assertEquals(setOf(pasted1.id, pasted2.id), vm.toolState.value.selectedLassoStrokeIds)

        // Undo & Redo on Page B
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.strokes.size)
        assertTrue(vm.toolState.value.selectedLassoStrokeIds.isEmpty())

        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(3, vm.livePageContent.value.strokes.size)
        assertTrue(savedPages.any { it.first == "page_b" && it.second.strokes.size == 3 })
    }

    @Test
    fun cutSelectedStrokesToClipboard_removesFromSourceAndRetainsInClipboardAcrossPages() = runTest(testDispatcher) {
        val vm = createViewModel()
        val s1 = makeStroke("cut_1", listOf(StrokePoint(0.25f, 0.30f), StrokePoint(0.40f, 0.45f)))
        val pageA = pageEntity(vm, "page_cut_a", listOf(s1))
        vm.pageLoader = { if (it == "page_cut_a") pageA else null }

        vm.openPageCanvas("j_lasso", "page_cut_a")
        advanceUntilIdle()
        vm.setLassoSelection(setOf("cut_1"))

        assertTrue(vm.cutSelectedStrokesToClipboard())
        advanceUntilIdle()
        assertTrue(vm.livePageContent.value.strokes.isEmpty())
        assertEquals(1, vm.lassoClipboardStrokes.value.size)
        assertTrue(vm.toolState.value.selectedLassoStrokeIds.isEmpty())

        // Undo restores the cut stroke on source page while clipboard still holds it
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.strokes.size)
    }

    // =========================================================================
    // 3. Quick Long-Press Eyedropper & Strict Gesture Mutual Exclusion
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun quickLongPressEyedropper_stationaryHoldSamplesLiveColorAndAppliesOnReleaseWithoutCommittingStroke() {
        val targetArgb = 0xFF2B6CB0L // Rich cobalt blue
        val blueStroke = makeStroke(
            id = "blue_patch",
            points = listOf(StrokePoint(0.45f, 0.50f), StrokePoint(0.55f, 0.50f)),
            colorArgb = targetArgb,
            tool = BrushTool.MARKER
        ).copy(baseSize = 48f)

        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = listOf(blueStroke),
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFF8E7L
        )
        // Trigger initial draw so dryInkBitmap is populated with the blue stroke
        val canvasBitmap = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(canvasBitmap))

        val committedStrokes = mutableListOf<CanvasStroke>()
        val pickedColors = mutableListOf<Long>()
        val quickStates = mutableListOf<Boolean>()
        view.onStrokeCompleted = { committedStrokes.add(it) }
        view.onEyedropperColorPicked = { pickedColors.add(it) }
        view.onQuickEyedropperActiveChanged = { quickStates.add(it) }

        // Single finger down on paper background (200, 200), hold stationary (< 8dp) for >= 480ms
        val down = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, 200f, 200f)
        view.onTouchEvent(down)
        assertTrue(view.isQuickEyedropperPendingForTest())
        assertTrue(view.isDrawingStrokeForTest())

        // Tiny tremor (2px < 8dp) does not cancel pending quick eyedropper
        val microMove = singleTouchEvent(1000L, 1200L, MotionEvent.ACTION_MOVE, 202f, 201f)
        view.onTouchEvent(microMove)
        assertTrue(view.isQuickEyedropperPendingForTest())

        // 480ms hold fires -> cancels nascent stroke (no stray dot!) and activates quick eyedropper
        view.triggerQuickEyedropperHoldForTest()
        assertTrue(view.isQuickEyedropperActiveForTest())
        assertFalse(view.isDrawingStrokeForTest())
        assertNotNull(view.getEyedropperPointForTest())
        assertEquals(listOf(true), quickStates)

        // Drag onto the blue stroke at (500, 500) -> sampled color updates live
        val dragToBlue = singleTouchEvent(1000L, 1600L, MotionEvent.ACTION_MOVE, 500f, 500f)
        view.onTouchEvent(dragToBlue)
        val sampledAtBlue = view.getEyedropperSampledColorForTest()
        assertTrue(
            "Expected sampled color at blue stroke to have strong blue channel, got #${Integer.toHexString(sampledAtBlue)}",
            Color.blue(sampledAtBlue) > Color.red(sampledAtBlue) + 40
        )

        // Lift finger -> applies color and exits quick eyedropper without committing any stroke
        val up = singleTouchEvent(1000L, 1650L, MotionEvent.ACTION_UP, 500f, 500f)
        view.onTouchEvent(up)
        assertFalse(view.isQuickEyedropperActiveForTest())
        assertNull(view.getEyedropperPointForTest())
        assertTrue("No stray stroke should be committed when quick eyedropper triggers", committedStrokes.isEmpty())
        assertEquals(1, pickedColors.size)
        assertEquals(listOf(true, false), quickStates)

        down.recycle()
        microMove.recycle()
        dragToBlue.recycle()
        up.recycle()
        canvasBitmap.recycle()
    }

    @Test
    fun quickLongPressEyedropper_movingBeyondSlopCancelsQuickEyedropperAndDrawsNormalStroke() {
        val view = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        val committedStrokes = mutableListOf<CanvasStroke>()
        val pickedColors = mutableListOf<Long>()
        view.onStrokeCompleted = { committedStrokes.add(it) }
        view.onEyedropperColorPicked = { pickedColors.add(it) }

        val slop = view.getQuickEyedropperMoveSlopPxForTest()
        val down = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, 200f, 200f)
        view.onTouchEvent(down)
        assertTrue(view.isQuickEyedropperPendingForTest())

        // Move well past 8dp slop -> normal drawing stroke takes over immediately
        val move = singleTouchEvent(1000L, 1050L, MotionEvent.ACTION_MOVE, 200f + slop + 24f, 200f)
        view.onTouchEvent(move)
        assertFalse(view.isQuickEyedropperPendingForTest())
        assertTrue(view.isDrawingStrokeForTest())

        // Even if runnable were invoked after movement, it must not activate quick eyedropper
        view.triggerQuickEyedropperHoldForTest()
        assertFalse(view.isQuickEyedropperActiveForTest())

        val up = singleTouchEvent(1000L, 1100L, MotionEvent.ACTION_UP, 200f + slop + 40f, 200f)
        view.onTouchEvent(up)
        assertEquals(1, committedStrokes.size)
        assertTrue(pickedColors.isEmpty())

        down.recycle()
        move.recycle()
        up.recycle()
    }

    @Test
    fun quickLongPressEyedropper_strictlyMutuallyExclusiveWithSmartShapeHoldAfterDraw() {
        val view = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN, smartShape = true)
        val down = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, 150f, 300f)
        view.onTouchEvent(down)

        // Draw a horizontal line segment (> 8dp) then pause for SmartShape
        val moves = (1..12).map { step ->
            singleTouchEvent(1000L, 1000L + step * 16L, MotionEvent.ACTION_MOVE, 150f + step * 35f, 300f)
        }
        moves.forEach { view.onTouchEvent(it) }
        assertFalse(view.isQuickEyedropperPendingForTest())

        // SmartShape triggers on hold; quick eyedropper must stay inactive
        view.triggerSmartShapeHoldForTest()
        view.triggerQuickEyedropperHoldForTest()
        assertTrue(view.isSmartShapeAppliedForTest())
        assertFalse(view.isQuickEyedropperActiveForTest())

        val up = singleTouchEvent(1000L, 1800L, MotionEvent.ACTION_UP, 150f + 12 * 35f, 300f)
        view.onTouchEvent(up)

        down.recycle()
        moves.forEach { it.recycle() }
        up.recycle()
    }

    @Test
    fun quickLongPressEyedropper_strictlyMutuallyExclusiveWithRulerPalmRejectionLassoPhotoEditAndLoupe() {
        // 1. Physical Ruler body / edge touch
        val rulerView = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        val rulerState = CanvasRulerMath.createDefaultState(1000f, 1000f, 1f, active = true)
        rulerView.setRulerStateForTest(rulerState)
        val rulerDown = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, rulerState.centerX, rulerState.centerY)
        rulerView.onTouchEvent(rulerDown)
        assertFalse("Touching physical ruler must not arm quick eyedropper", rulerView.isQuickEyedropperPendingForTest())
        rulerDown.recycle()

        // Two-finger ruler gesture cancels any pending quick eyedropper
        val awayDown = singleTouchEvent(2000L, 2000L, MotionEvent.ACTION_DOWN, 100f, 100f)
        rulerView.onTouchEvent(awayDown)
        assertTrue(rulerView.isQuickEyedropperPendingForTest())
        val secondDown = twoFingerEvent(2000L, 2050L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 100f, 100f, 200f, 200f)
        rulerView.onTouchEvent(secondDown)
        assertFalse("Second finger down must cancel pending quick eyedropper", rulerView.isQuickEyedropperPendingForTest())
        awayDown.recycle()
        secondDown.recycle()
        CanvasRulerSelection.resetForTest()

        // 2. Palm Rejection blocks finger touch from arming quick eyedropper
        val palmView = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN, palmRejection = true)
        val fingerDown = singleTouchEvent(3000L, 3000L, MotionEvent.ACTION_DOWN, 400f, 400f, MotionEvent.TOOL_TYPE_FINGER)
        palmView.onTouchEvent(fingerDown)
        assertFalse("Palm rejection must prevent finger from arming quick eyedropper", palmView.isQuickEyedropperPendingForTest())
        fingerDown.recycle()

        // 3. CUT_LASSO tool never arms quick eyedropper
        val lassoView = createDrawingView(width = 1000, height = 1000, tool = BrushTool.CUT_LASSO)
        val lassoDown = singleTouchEvent(4000L, 4000L, MotionEvent.ACTION_DOWN, 400f, 400f)
        lassoView.onTouchEvent(lassoDown)
        assertFalse("CUT_LASSO tool must not arm quick eyedropper", lassoView.isQuickEyedropperPendingForTest())
        lassoDown.recycle()

        // 4. Photo Edit Mode never arms quick eyedropper
        CanvasRulerSelection.setPhotoEditMode(true)
        val photoView = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        val photoDown = singleTouchEvent(5000L, 5000L, MotionEvent.ACTION_DOWN, 400f, 400f)
        photoView.onTouchEvent(photoDown)
        assertFalse("Photo edit mode must not arm quick eyedropper", photoView.isQuickEyedropperPendingForTest())
        photoDown.recycle()
        CanvasRulerSelection.setPhotoEditMode(false)

        // 5. Magnifier Loupe active mode never arms quick eyedropper
        val loupeView = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN, loupeActive = true)
        val loupeDown = singleTouchEvent(6000L, 6000L, MotionEvent.ACTION_DOWN, 120f, 120f)
        loupeView.onTouchEvent(loupeDown)
        assertFalse("Active magnifier loupe must not arm quick eyedropper", loupeView.isQuickEyedropperPendingForTest())
        loupeDown.recycle()
    }

    // =========================================================================
    // 4. Compose UI & Accessibility: 48dp Touch Targets & Chinese Semantics
    // =========================================================================

    @Test
    fun lassoActionPillAndTopBarPasteButton_meet48dpTouchTargetsHaveChineseSemanticsAndInvokeCallbacks() {
        var stampClicks = 0
        var copyClicks = 0
        var deleteClicks = 0
        var pasteClicks = 0

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 2",
                    content = PageContent(
                        strokes = listOf(
                            makeStroke("s1", listOf(StrokePoint(0.2f, 0.2f), StrokePoint(0.4f, 0.4f)))
                        )
                    ),
                    toolState = CanvasToolState(
                        activeTool = BrushTool.CUT_LASSO,
                        trayExpanded = false,
                        selectedLassoStrokeIds = setOf("s1")
                    ),
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {},
                    onRedo = {},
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
                    onDuplicateLasso = { stampClicks += 1 },
                    onDeleteLasso = { deleteClicks += 1 },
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
                    onExportImage = { _, _ -> },
                    lassoClipboardCount = 2,
                    onCopyLassoToClipboard = { copyClicks += 1 },
                    onPasteLassoFromClipboard = { pasteClicks += 1 }
                )
            }
        }

        val expectedButtons = mapOf(
            "lasso_stamp_button" to "盖章复制",
            "lasso_copy_button" to "复制到剪贴板",
            "lasso_delete_button" to "删除所选笔迹",
            "lasso_done_button" to "完成选区",
            "canvas_paste_lasso_button" to "粘贴剪贴板中的 2 笔迹"
        )

        for ((tag, expectedDesc) in expectedButtons) {
            val node = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            val w = bounds.right - bounds.left
            val h = bounds.bottom - bounds.top
            assertTrue("Expected $tag width >= 48.dp, got $w", w >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got $h", h >= 47.5.dp)
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(expectedDesc)))
        }

        composeRule.onNodeWithTag("lasso_stamp_button").performClick()
        composeRule.onNodeWithTag("lasso_copy_button").performClick()
        composeRule.onNodeWithTag("lasso_delete_button").performClick()
        composeRule.onNodeWithTag("canvas_paste_lasso_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, stampClicks)
        assertEquals(1, copyClicks)
        assertEquals(1, deleteClicks)
        assertEquals(1, pasteClicks)
    }
}
