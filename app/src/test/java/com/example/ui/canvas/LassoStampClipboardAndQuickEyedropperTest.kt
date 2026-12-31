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
import com.example.data.model.CanvasTextNote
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
        val renderedAtBlue = canvasBitmap.getPixel(500, 500)
        assertTrue(
            "Expected sampled color at blue stroke to have strong blue channel, got #${Integer.toHexString(sampledAtBlue)}",
            Color.blue(sampledAtBlue) >= Color.red(sampledAtBlue) + 35
        )
        assertTrue(
            "Sampled color #${Integer.toHexString(sampledAtBlue)} should match optically multiplied canvas pixel #${Integer.toHexString(renderedAtBlue)}",
            kotlin.math.abs(Color.red(sampledAtBlue) - Color.red(renderedAtBlue)) <= 2 &&
                kotlin.math.abs(Color.green(sampledAtBlue) - Color.green(renderedAtBlue)) <= 2 &&
                kotlin.math.abs(Color.blue(sampledAtBlue) - Color.blue(renderedAtBlue)) <= 2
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
        var cutClicks = 0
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
                    onCutLassoToClipboard = { cutClicks += 1 },
                    onCopyLassoToClipboard = { copyClicks += 1 },
                    onPasteLassoFromClipboard = { pasteClicks += 1 }
                )
            }
        }

        val expectedButtons = mapOf(
            "lasso_stamp_button" to "盖章复制",
            "lasso_cut_button" to "剪切到剪贴板",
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
        composeRule.onNodeWithTag("lasso_cut_button").performClick()
        composeRule.onNodeWithTag("lasso_copy_button").performClick()
        composeRule.onNodeWithTag("lasso_delete_button").performClick()
        composeRule.onNodeWithTag("canvas_paste_lasso_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, stampClicks)
        assertEquals(1, cutClicks)
        assertEquals(1, copyClicks)
        assertEquals(1, deleteClicks)
        assertEquals(1, pasteClicks)
    }

    @Test
    fun lassoActionPill_cutButtonWiredToViewModel_cutsSelectionToClipboardAndRestoresOnUndo() = runTest(testDispatcher) {
        val vm = createViewModel()
        val s1 = makeStroke("cut_ui_1", listOf(StrokePoint(0.25f, 0.30f), StrokePoint(0.40f, 0.45f)))
        val page = pageEntity(vm, "page_cut_ui", listOf(s1))
        vm.pageLoader = { if (it == "page_cut_ui") page else null }
        vm.openPageCanvas("j_lasso", "page_cut_ui")
        advanceUntilIdle()
        vm.selectTool(BrushTool.CUT_LASSO)
        vm.setLassoSelection(setOf("cut_ui_1"))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1 / 1",
                    content = vm.livePageContent.value,
                    toolState = vm.toolState.value,
                    settings = StudioSettings(),
                    canUndo = vm.canUndo.value,
                    canRedo = vm.canRedo.value,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { vm.undo() },
                    onRedo = { vm.redo() },
                    onClearCanvas = {},
                    onSelectTool = { vm.selectTool(it) },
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
                    onLassoSelectionChanged = { vm.setLassoSelection(it) },
                    onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> },
                    onDuplicateLasso = { vm.stampSelectedStrokes() },
                    onDeleteLasso = { vm.deleteSelectedStrokes() },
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
                    lassoClipboardCount = vm.lassoClipboardStrokes.value.size,
                    onCutLassoToClipboard = { vm.cutSelectedStrokesToClipboard() },
                    onCopyLassoToClipboard = { vm.copySelectedStrokesToClipboard() },
                    onPasteLassoFromClipboard = { vm.pasteLassoClipboardStrokes() }
                )
            }
        }

        composeRule.onNodeWithTag("lasso_cut_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        advanceUntilIdle()

        assertTrue("Cut button must remove selected stroke from page", vm.livePageContent.value.strokes.isEmpty())
        assertEquals("Cut button must place stroke into cross-page clipboard", 1, vm.lassoClipboardStrokes.value.size)
        assertTrue("Cut button must clear active lasso selection", vm.toolState.value.selectedLassoStrokeIds.isEmpty())

        assertTrue("Undo after cut must restore stroke", vm.undo())
        advanceUntilIdle()
        assertEquals(1, vm.livePageContent.value.strokes.size)
        assertEquals("cut_ui_1", vm.livePageContent.value.strokes.first().id)
    }

    // =========================================================================
    // 5. Instant 0dp Wet-Ink with Atomic Rollback Quick Eyedropper & Safe-Area Split-Ring Loupe
    // =========================================================================

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun quickLongPressEyedropper_instantWetInk_rendersAtZeroDpAndAtomicallyRollsBackOnHold() {
        val underlyingBlue = 0xFF1D4ED8L
        val brushRed = 0xFFC85D3EL
        val blueStroke = makeStroke(
            id = "blue_under",
            points = listOf(StrokePoint(0.32f, 0.375f), StrokePoint(0.45f, 0.375f)),
            colorArgb = underlyingBlue,
            tool = BrushTool.MARKER
        ).copy(baseSize = 80f)

        val view = createDrawingView(
            width = 800,
            height = 800,
            strokes = listOf(blueStroke),
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        view.updateState(
            strokes = listOf(blueStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = brushRed,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = true,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = false
        )

        val drawingActiveEvents = mutableListOf<Boolean>()
        val committedStrokes = mutableListOf<CanvasStroke>()
        val pickedColors = mutableListOf<Long>()
        view.onDrawingActiveChanged = { drawingActiveEvents.add(it) }
        view.onStrokeCompleted = { committedStrokes.add(it) }
        view.onEyedropperColorPicked = { pickedColors.add(it) }

        val frameBitmap = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)

        // Baseline underlying color at (300, 300) before touch (blue dry-ink stroke on white paper)
        view.draw(frameCanvas)
        val baselinePixelAt300 = frameBitmap.getPixel(300, 300)
        assertTrue(
            "Baseline pixel should reflect underlying blue dry ink",
            Color.blue(baselinePixelAt300) > Color.red(baselinePixelAt300) + 40
        )

        // Finger down at (300, 300): 0dp instant wet ink rendered immediately, while HUD stays silent
        val down = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, 300f, 300f)
        view.onTouchEvent(down)
        assertTrue(view.isQuickEyedropperPendingForTest())
        assertTrue("Wet ink must initialize immediately at 0dp", view.hasWetInkContentForTest())
        assertTrue(view.getLiveStrokeSessionForTest().isActive)
        assertTrue("onDrawingActiveChanged(true) must not fire during quick-eyedropper hold", drawingActiveEvents.isEmpty())

        view.draw(frameCanvas)
        val downPixelAt300 = frameBitmap.getPixel(300, 300)
        assertTrue(
            "Canvas pixel at touch point must show instant red wet ink at 0dp",
            downPixelAt300 != baselinePixelAt300 && Color.red(downPixelAt300) > Color.red(baselinePixelAt300)
        )

        // Micro move within 8dp slop continues updating wet ink while staying in standby without HUD flicker
        val microMove = singleTouchEvent(1000L, 1200L, MotionEvent.ACTION_MOVE, 304f, 302f)
        view.onTouchEvent(microMove)
        assertTrue(view.isQuickEyedropperPendingForTest())
        assertTrue(view.hasWetInkContentForTest())
        assertTrue(drawingActiveEvents.isEmpty())

        view.draw(frameCanvas)
        val microMovePixel = frameBitmap.getPixel(304, 302)
        assertTrue(
            "Micro-movement within 8dp must continue rendering wet ink",
            Color.red(microMovePixel) > Color.red(baselinePixelAt300)
        )

        // 480ms hold fires -> atomically clears wet ink & session, samples true underlying blue color, never notifies drawingActive
        view.triggerQuickEyedropperHoldForTest()
        assertTrue(view.isQuickEyedropperActiveForTest())
        assertFalse(view.isQuickEyedropperPendingForTest())
        assertFalse(view.isDrawingStrokeForTest())
        assertFalse("Wet ink must be atomically cleared when quick eyedropper activates", view.hasWetInkContentForTest())
        assertFalse("LiveStrokeSession must be reset when quick eyedropper activates", view.getLiveStrokeSessionForTest().isActive)
        assertTrue("Drawer must never be collapsed when long-press triggers quick eyedropper", drawingActiveEvents.isEmpty())

        val wetBmp = view.getWetInkBitmapForTest()!!
        assertEquals(
            "Wet ink bitmap must be completely transparent at touch point after atomic rollback",
            0,
            Color.alpha(wetBmp.getPixel(300 * wetBmp.width / 800, 300 * wetBmp.height / 800))
        )

        val sampledColor = view.getEyedropperSampledColorForTest()
        assertTrue(
            "Eyedropper must sample underlying blue color rather than rolled-back red preview (got #${Integer.toHexString(sampledColor)})",
            Color.blue(sampledColor) > Color.red(sampledColor) + 40
        )

        val up = singleTouchEvent(1000L, 1550L, MotionEvent.ACTION_UP, 304f, 302f)
        view.onTouchEvent(up)
        assertTrue(drawingActiveEvents.isEmpty())
        assertTrue("No temporary stroke may be committed to undo history", committedStrokes.isEmpty())
        assertEquals(1, pickedColors.size)
        val pickedInt = pickedColors[0].toInt()
        assertTrue(
            "Picked color on release must match underlying blue dry ink",
            Color.blue(pickedInt) > Color.red(pickedInt) + 40
        )

        // Verify canvas after release has zero leftover temporary wet ink
        view.draw(frameCanvas)
        assertEquals(baselinePixelAt300, frameBitmap.getPixel(300, 300))

        down.recycle()
        microMove.recycle()
        up.recycle()
        frameBitmap.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun coreBrushes_emitInstantZeroDpWetInkPixelsDuringQuickEyedropperStandby() {
        val coreBrushes = listOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.WATERCOLOR
        )
        val frameBitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)

        for (tool in coreBrushes) {
            val view = createDrawingView(
                width = 600,
                height = 600,
                tool = tool,
                pageBackgroundArgb = 0xFFFFFFFFL
            )
            view.updateState(
                strokes = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = 0xFFFFFFFFL,
                tool = tool,
                colorArgb = 0xFF1F2937L,
                eraserSoftness = EraserSoftness.SOFT,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = true,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false,
                loupeActive = false
            )
            val drawingActiveEvents = mutableListOf<Boolean>()
            view.onDrawingActiveChanged = { drawingActiveEvents.add(it) }

            val down = singleTouchEvent(5000L, 5000L, MotionEvent.ACTION_DOWN, 300f, 300f)
            view.onTouchEvent(down)
            assertTrue("Expected quick eyedropper armed for $tool", view.isQuickEyedropperPendingForTest())
            assertTrue("Expected instant wet ink content at 0dp for $tool", view.hasWetInkContentForTest())
            assertTrue("Expected no HUD hide during standby for $tool", drawingActiveEvents.isEmpty())

            view.draw(frameCanvas)
            var foundNonWhite = false
            for (dy in -6..6) {
                for (dx in -6..6) {
                    if (frameBitmap.getPixel(300 + dx, 300 + dy) != Color.WHITE) {
                        foundNonWhite = true
                        break
                    }
                }
                if (foundNonWhite) break
            }
            assertTrue("Expected visible 0dp wet ink pixels for $tool", foundNonWhite)

            // 480ms hold must cleanly roll back to pure white
            view.triggerQuickEyedropperHoldForTest()
            assertFalse("Expected wet ink cleared on hold for $tool", view.hasWetInkContentForTest())
            assertEquals("Expected pure white sampled color after rollback for $tool", Color.WHITE, view.getEyedropperSampledColorForTest())

            val up = singleTouchEvent(5000L, 5600L, MotionEvent.ACTION_UP, 300f, 300f)
            view.onTouchEvent(up)
            down.recycle()
            up.recycle()
        }
        frameBitmap.recycle()
    }

    @Test
    fun quickTapWithinLongPressWindow_commitsCompleteSinglePointStrokeWithoutDroppingDot() {
        val view = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        val committedStrokes = mutableListOf<CanvasStroke>()
        val drawingActiveEvents = mutableListOf<Boolean>()
        view.onStrokeCompleted = { committedStrokes.add(it) }
        view.onDrawingActiveChanged = { drawingActiveEvents.add(it) }

        val down = singleTouchEvent(2000L, 2000L, MotionEvent.ACTION_DOWN, 400f, 400f)
        view.onTouchEvent(down)
        assertTrue(view.isQuickEyedropperPendingForTest())
        assertTrue("Wet ink should already be active on touch down", view.hasWetInkContentForTest())
        assertTrue(drawingActiveEvents.isEmpty())

        // Lift within 480ms -> must commit single-point dot stroke cleanly
        val up = singleTouchEvent(2000L, 2080L, MotionEvent.ACTION_UP, 400f, 400f)
        view.onTouchEvent(up)

        assertFalse(view.isQuickEyedropperPendingForTest())
        assertFalse(view.isQuickEyedropperActiveForTest())
        assertFalse(view.hasWetInkContentForTest())
        assertEquals("Quick tap must commit a single-dot stroke", 1, committedStrokes.size)
        assertEquals(1, committedStrokes[0].points.size)
        assertEquals(0.4f, committedStrokes[0].points[0].x, 0.001f)
        assertEquals(0.4f, committedStrokes[0].points[0].y, 0.001f)
        assertEquals(listOf(true, false), drawingActiveEvents)

        down.recycle()
        up.recycle()
    }

    @Test
    fun quickDragBeyondMoveSlop_cancelsStandbyAndCommitsContinuousStrokeFromExactDownPoint() {
        val view = createDrawingView(width = 1000, height = 1000, tool = BrushTool.FOUNTAIN_PEN)
        val committedStrokes = mutableListOf<CanvasStroke>()
        val drawingActiveEvents = mutableListOf<Boolean>()
        view.onStrokeCompleted = { committedStrokes.add(it) }
        view.onDrawingActiveChanged = { drawingActiveEvents.add(it) }

        val slop = view.getQuickEyedropperMoveSlopPxForTest()
        val down = singleTouchEvent(3000L, 3000L, MotionEvent.ACTION_DOWN, 200f, 200f)
        view.onTouchEvent(down)
        assertTrue(view.isQuickEyedropperPendingForTest())
        assertTrue("Wet ink must activate immediately at 0dp", view.hasWetInkContentForTest())
        assertTrue(drawingActiveEvents.isEmpty())

        val microMove = singleTouchEvent(3000L, 3016L, MotionEvent.ACTION_MOVE, 202f, 200f)
        view.onTouchEvent(microMove)
        assertTrue(view.isQuickEyedropperPendingForTest())
        assertTrue(view.hasWetInkContentForTest())
        assertTrue(drawingActiveEvents.isEmpty())

        val fastMove1 = singleTouchEvent(3000L, 3032L, MotionEvent.ACTION_MOVE, 200f + slop + 30f, 200f)
        view.onTouchEvent(fastMove1)
        assertFalse(view.isQuickEyedropperPendingForTest())
        assertTrue(view.hasWetInkContentForTest())
        assertEquals(listOf(true), drawingActiveEvents)

        val fastMove2 = singleTouchEvent(3000L, 3048L, MotionEvent.ACTION_MOVE, 200f + slop + 80f, 220f)
        view.onTouchEvent(fastMove2)
        val up = singleTouchEvent(3000L, 3064L, MotionEvent.ACTION_UP, 200f + slop + 80f, 220f)
        view.onTouchEvent(up)

        assertEquals(1, committedStrokes.size)
        val pts = committedStrokes[0].points
        assertEquals("All points from down through drag must be preserved without gaps", 4, pts.size)
        assertEquals(0.2f, pts.first().x, 0.001f)
        assertEquals(0.2f, pts.first().y, 0.001f)
        assertEquals(listOf(true, false), drawingActiveEvents)

        down.recycle()
        microMove.recycle()
        fastMove1.recycle()
        fastMove2.recycle()
        up.recycle()
    }

    @Test
    fun eyedropperLoupePlacement_clampsAllFourCornersAvoidsTopBannerAndHandlesCompactLandscape() {
        // 1. Portrait phone (1080x2340 @ 3x density) with status bar + eyedropper_banner (360px) and bottom tray (288px)
        val portraitMetrics = DrawingSurfaceView.computeEyedropperLoupeMetrics(3f)
        val wPortrait = 1080f
        val hPortrait = 2340f
        val topSafePortrait = 360f
        val bottomSafePortrait = 288f

        val portraitSamples = listOf(
            0f to 0f,                 // top-left corner
            wPortrait to 0f,          // top-right corner
            0f to hPortrait,          // bottom-left corner
            wPortrait to hPortrait,   // bottom-right corner
            540f to 180f              // top-center directly inside banner region
        )
        for ((tx, ty) in portraitSamples) {
            val p = DrawingSurfaceView.computeEyedropperLoupePlacement(
                touchX = tx,
                touchY = ty,
                viewWidth = wPortrait,
                viewHeight = hPortrait,
                metrics = portraitMetrics,
                topSafeInsetPx = topSafePortrait,
                bottomSafeInsetPx = bottomSafePortrait
            )
            assertTrue(
                "Left edge clipped for ($tx, $ty): cx=${p.centerX}, outerR=${p.outerRadiusPx}",
                p.centerX - p.outerRadiusPx >= portraitMetrics.edgeMarginPx - 0.01f
            )
            assertTrue(
                "Right edge clipped for ($tx, $ty): cx=${p.centerX}, outerR=${p.outerRadiusPx}",
                p.centerX + p.outerRadiusPx <= wPortrait - portraitMetrics.edgeMarginPx + 0.01f
            )
            assertTrue(
                "Top banner overlap for ($tx, $ty): cy=${p.centerY}, outerR=${p.outerRadiusPx}, topSafe=$topSafePortrait",
                p.centerY - p.outerRadiusPx >= topSafePortrait - 0.01f
            )
            assertTrue(
                "Bottom tray overlap for ($tx, $ty): cy=${p.centerY}, outerR=${p.outerRadiusPx}, bottomSafe=$bottomSafePortrait",
                p.centerY + p.outerRadiusPx <= hPortrait - bottomSafePortrait + 0.01f
            )
        }

        val topCenterPlacement = DrawingSurfaceView.computeEyedropperLoupePlacement(
            touchX = 540f,
            touchY = 180f,
            viewWidth = wPortrait,
            viewHeight = hPortrait,
            metrics = portraitMetrics,
            topSafeInsetPx = topSafePortrait,
            bottomSafeInsetPx = bottomSafePortrait
        )
        assertTrue("Loupe near top safe area should flip below finger", topCenterPlacement.flippedBelow)
        assertTrue(topCenterPlacement.centerY > 180f)

        // 2. Compact landscape window (800x340 @ 1x density) where both above & below collide with safe bands
        val compactMetrics = DrawingSurfaceView.computeEyedropperLoupeMetrics(1f)
        val wCompact = 800f
        val hCompact = 340f
        val topSafeCompact = 120f
        val bottomSafeCompact = 96f
        val compactPlacement = DrawingSurfaceView.computeEyedropperLoupePlacement(
            touchX = 400f,
            touchY = 175f,
            viewWidth = wCompact,
            viewHeight = hCompact,
            metrics = compactMetrics,
            topSafeInsetPx = topSafeCompact,
            bottomSafeInsetPx = bottomSafeCompact
        )
        assertTrue("Compact landscape should shift sideways when vertical clearance is tight", compactPlacement.shiftedSideways)
        assertTrue(compactPlacement.centerX - compactPlacement.outerRadiusPx >= compactMetrics.edgeMarginPx - 0.01f)
        assertTrue(compactPlacement.centerX + compactPlacement.outerRadiusPx <= wCompact - compactMetrics.edgeMarginPx + 0.01f)
        assertTrue(compactPlacement.centerY - compactPlacement.outerRadiusPx >= topSafeCompact - 0.01f)
        assertTrue(compactPlacement.centerY + compactPlacement.outerRadiusPx <= hCompact - bottomSafeCompact + 0.01f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun eyedropperLoupeRender_drawsMagnifiedPreviewAndTopNewBottomOldSplitComparisonRing() {
        val blueStroke = makeStroke(
            id = "blue_target",
            points = listOf(StrokePoint(0.42f, 0.50f), StrokePoint(0.58f, 0.50f)),
            colorArgb = 0xFF1D4ED8L,
            tool = BrushTool.MARKER
        ).copy(baseSize = 80f)

        val view = createDrawingView(
            width = 600,
            height = 600,
            strokes = listOf(blueStroke),
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        view.updateState(
            strokes = listOf(blueStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFFD93829L, // Current old brush color: vivid red
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = true,
            loupeActive = false,
            eyedropperTopSafeInsetPx = 120f,
            eyedropperBottomSafeInsetPx = 60f
        )

        val bmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Initial draw populates dryInkBitmap
        view.draw(canvas)

        val down = singleTouchEvent(4000L, 4000L, MotionEvent.ACTION_DOWN, 300f, 300f)
        view.onTouchEvent(down)
        view.draw(canvas)

        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val metrics = DrawingSurfaceView.computeEyedropperLoupeMetrics(density)
        val placement = DrawingSurfaceView.computeEyedropperLoupePlacement(
            touchX = 300f,
            touchY = 300f,
            viewWidth = 600f,
            viewHeight = 600f,
            metrics = metrics,
            topSafeInsetPx = 120f,
            bottomSafeInsetPx = 60f
        )
        val cx = placement.centerX.toInt()
        val topRingPixel = bmp.getPixel(cx, (placement.centerY - metrics.ringRadiusPx).toInt())
        val bottomRingPixel = bmp.getPixel(cx, (placement.centerY + metrics.ringRadiusPx).toInt())
        val innerPreviewPixel = bmp.getPixel(cx + (6f * density).toInt(), placement.centerY.toInt() + (6f * density).toInt())

        assertTrue(
            "Top half of comparison ring should show newly sampled blue color, got #${Integer.toHexString(topRingPixel)}",
            Color.blue(topRingPixel) > Color.red(topRingPixel) + 50
        )
        assertTrue(
            "Bottom half of comparison ring should show current active red brush color, got #${Integer.toHexString(bottomRingPixel)}",
            Color.red(bottomRingPixel) > Color.blue(bottomRingPixel) + 50
        )
        assertTrue(
            "Inner magnified preview should render the sampled blue stroke pixels, got #${Integer.toHexString(innerPreviewPixel)}",
            Color.blue(innerPreviewPixel) > Color.red(innerPreviewPixel) + 40
        )

        down.recycle()
        bmp.recycle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loupeQuickEyedropperAndNoteSampling_mapsMagnifiedCoordsSkipsBezelAndEditingNote() {
        // Place a vivid green stroke at canvas x=0.52 (520px on 1000x1000).
        // With loupe centered at (500, 500) at 2.5x magnification:
        // screenX = 500 + (520 - 500) * 2.5 = 550 maps to canvasX = 520 (green stroke),
        // whereas at 1x viewport mapping screenX = 550 would map to canvasX = 550 (white paper).
        val greenStroke = makeStroke(
            id = "green_fine_detail",
            points = listOf(StrokePoint(0.52f, 0.45f), StrokePoint(0.52f, 0.55f)),
            colorArgb = 0xFF16A34AL,
            tool = BrushTool.MARKER
        ).copy(baseSize = 14f)

        val yellowBgNote = CanvasTextNote(
            id = "note_colored",
            text = "便签取色测试",
            x = 0.10f,
            y = 0.12f,
            colorArgb = 0xFF1D4ED8L,
            backgroundTintArgb = 0xFFFDE047L,
            fontSizeSp = 18f
        )
        val editingNote = CanvasTextNote(
            id = "note_editing",
            text = "编辑中跳过",
            x = 0.70f,
            y = 0.12f,
            colorArgb = 0xFFDC2626L,
            backgroundTintArgb = 0xFFEF4444L,
            fontSizeSp = 18f
        )

        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = listOf(greenStroke),
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFFFFFL,
            loupeActive = true
        )
        var pickedColor: Long? = null
        var strokesCompleted = 0
        view.onEyedropperColorPicked = { pickedColor = it }
        view.onStrokeCompleted = { strokesCompleted++ }
        view.updateState(
            strokes = listOf(greenStroke),
            notes = listOf(yellowBgNote, editingNote),
            editingNoteId = editingNote.id,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 2.5f
        )

        // 1. Long-press inside loupe (INSIDE_DRAW) at (550, 500) arms & triggers quick eyedropper
        // and samples the magnified green stroke at canvasX=520 instead of white paper at canvasX=550.
        val insideDown = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, 550f, 500f)
        view.onTouchEvent(insideDown)
        assertTrue("INSIDE_DRAW inside loupe must arm quick eyedropper", view.isQuickEyedropperPendingForTest())
        view.triggerQuickEyedropperHoldForTest()
        assertTrue("Quick eyedropper must activate inside loupe", view.isQuickEyedropperActiveForTest())
        val sampledInside = view.getEyedropperSampledColorForTest()
        assertTrue(
            "Magnified loupe sample at screenX=550 should hit green stroke at canvasX=520, got #${Integer.toHexString(sampledInside)}",
            Color.green(sampledInside) > Color.red(sampledInside) + 40 &&
                Color.green(sampledInside) > Color.blue(sampledInside) + 30
        )
        val insideUp = singleTouchEvent(1000L, 1600L, MotionEvent.ACTION_UP, 550f, 500f)
        view.onTouchEvent(insideUp)
        assertTrue("Releasing quick eyedropper should deliver picked green color", pickedColor != null)
        assertEquals("Quick eyedropper sampling must not emit a stroke mutation", 0, strokesCompleted)
        insideDown.recycle()
        insideUp.recycle()

        // 2. Touching loupe bezel (BEZEL_DRAG) must NOT arm quick eyedropper
        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val loupeRadius = CanvasZoomMath.computeLoupeRadiusPx(1000f, 1000f, density)
        val bezelDown = singleTouchEvent(2000L, 2000L, MotionEvent.ACTION_DOWN, 500f + loupeRadius, 500f)
        view.onTouchEvent(bezelDown)
        assertFalse("Loupe bezel drag must not arm quick eyedropper", view.isQuickEyedropperPendingForTest())
        val bezelUp = singleTouchEvent(2000L, 2050L, MotionEvent.ACTION_UP, 500f + loupeRadius, 500f)
        view.onTouchEvent(bezelUp)
        bezelDown.recycle()
        bezelUp.recycle()

        // 3. Two-finger pinch on loupe cancels pending quick eyedropper
        val pinchDown1 = singleTouchEvent(3000L, 3000L, MotionEvent.ACTION_DOWN, 500f, 500f)
        view.onTouchEvent(pinchDown1)
        assertTrue(view.isQuickEyedropperPendingForTest())
        val pinchDown2 = twoFingerEvent(
            3000L,
            3020L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            480f,
            500f,
            520f,
            500f
        )
        view.onTouchEvent(pinchDown2)
        assertFalse("Two-finger pinch on loupe must cancel pending quick eyedropper", view.isQuickEyedropperPendingForTest())
        pinchDown1.recycle()
        pinchDown2.recycle()

        // 4. Sampling outside the loupe circle falls back to 1x viewport mapping and composites non-editing note background
        val sampledNoteBg = view.sampleCompositedColorAt(120f, 130f)
        assertTrue(
            "Sampling over non-editing yellow note background should return yellow, got #${Integer.toHexString(sampledNoteBg)}",
            Color.red(sampledNoteBg) > 200 && Color.green(sampledNoteBg) > 180 && Color.blue(sampledNoteBg) < 120
        )

        // 5. Sampling over editingNoteId skips the inline-editing note and returns underlying white paper
        val sampledEditingNote = view.sampleCompositedColorAt(720f, 130f)
        assertEquals(
            "Sampling over editingNoteId must skip editing note and return paper color",
            0xFFFFFFFF.toInt(),
            sampledEditingNote
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun eyedropperPreviewMapping_insideLoupeOffCenter_matchesSamplingCoordsAndIncludesLoupeMagnification() {
        val greenStroke = makeStroke(
            id = "green_off_center",
            points = listOf(StrokePoint(0.52f, 0.45f), StrokePoint(0.52f, 0.55f)),
            colorArgb = 0xFF16A34AL,
            tool = BrushTool.MARKER
        ).copy(baseSize = 18f)

        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = listOf(greenStroke),
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFFFFFL,
            loupeActive = true
        )
        view.updateState(
            strokes = listOf(greenStroke),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 2.5f
        )

        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = 2.5f
            )
        )

        // Screen point (550, 500) is off-center inside the 2.5x loupe centered at (500, 500),
        // which maps to canvasX = 500 + (550 - 500) / 2.5 = 520 (the green stroke),
        // while unmagnified viewport mapping would land at canvasX = 550 (white paper).
        val mapping = view.resolveEyedropperPreviewMapping(550f, 500f)
        assertTrue("Off-center point inside active loupe must use loupe mapping", mapping.useLoupeMapping)
        assertEquals(520f, mapping.sampleCanvasX, 0.01f)
        assertEquals(500f, mapping.sampleCanvasY, 0.01f)
        assertEquals(2.5f, mapping.effectiveViewScale, 0.001f)
        assertEquals(
            DrawingSurfaceView.EYEDROPPER_PREVIEW_MAGNIFICATION * 2.5f,
            mapping.previewScale,
            0.001f
        )

        val down = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, 550f, 500f)
        view.onTouchEvent(down)
        view.triggerQuickEyedropperHoldForTest()
        assertTrue(view.isQuickEyedropperActiveForTest())

        val sampledColor = view.sampleCompositedColorAt(550f, 500f)
        assertEquals(sampledColor, view.getEyedropperSampledColorForTest())

        val bmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))

        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val metrics = DrawingSurfaceView.computeEyedropperLoupeMetrics(density)
        val placement = DrawingSurfaceView.computeEyedropperLoupePlacement(
            touchX = 550f,
            touchY = 500f,
            viewWidth = 1000f,
            viewHeight = 1000f,
            metrics = metrics
        )
        val previewCenterPixel = bmp.getPixel(placement.centerX.toInt(), placement.centerY.toInt())
        assertTrue(
            "Eyedropper preview center at (${placement.centerX.toInt()}, ${placement.centerY.toInt()}) must show green stroke, got #${Integer.toHexString(previewCenterPixel)}",
            Color.green(previewCenterPixel) > Color.red(previewCenterPixel) + 40 &&
                Color.green(previewCenterPixel) > Color.blue(previewCenterPixel) + 30
        )
        assertTrue(
            "Preview center pixel #${Integer.toHexString(previewCenterPixel)} should closely match sampled color #${Integer.toHexString(sampledColor)}",
            kotlin.math.abs(Color.red(previewCenterPixel) - Color.red(sampledColor)) <= 20 &&
                kotlin.math.abs(Color.green(previewCenterPixel) - Color.green(sampledColor)) <= 20 &&
                kotlin.math.abs(Color.blue(previewCenterPixel) - Color.blue(sampledColor)) <= 20
        )

        val up = singleTouchEvent(1000L, 1600L, MotionEvent.ACTION_UP, 550f, 500f)
        view.onTouchEvent(up)
        down.recycle()
        up.recycle()
        bmp.recycle()
    }

    @Test
    fun eyedropperPreviewMapping_outsideLoupeOrWhenLoupeInactive_fallsBackToStandardViewport() {
        val view = createDrawingView(
            width = 1000,
            height = 1000,
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFFFFFL,
            loupeActive = true
        )
        view.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 2.5f
        )

        // 1. Point well outside the loupe circle falls back to standard viewport mapping
        val outsideMapping = view.resolveEyedropperPreviewMapping(80f, 90f)
        assertFalse("Point outside loupe must not use loupe mapping", outsideMapping.useLoupeMapping)
        assertEquals(80f, outsideMapping.sampleCanvasX, 0.01f)
        assertEquals(90f, outsideMapping.sampleCanvasY, 0.01f)
        assertEquals(1.0f, outsideMapping.effectiveViewScale, 0.001f)
        assertEquals(
            DrawingSurfaceView.EYEDROPPER_PREVIEW_MAGNIFICATION,
            outsideMapping.previewScale,
            0.001f
        )

        // 2. When loupe is turned off, even the previous inside-loupe point falls back to standard viewport mapping
        view.updateState(
            strokes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = false,
            loupeMagnification = 2.5f
        )
        val inactiveMapping = view.resolveEyedropperPreviewMapping(550f, 500f)
        assertFalse("Inactive loupe must not use loupe mapping", inactiveMapping.useLoupeMapping)
        assertEquals(550f, inactiveMapping.sampleCanvasX, 0.01f)
        assertEquals(500f, inactiveMapping.sampleCanvasY, 0.01f)
        assertEquals(1.0f, inactiveMapping.effectiveViewScale, 0.001f)
        assertEquals(
            DrawingSurfaceView.EYEDROPPER_PREVIEW_MAGNIFICATION,
            inactiveMapping.previewScale,
            0.001f
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun eyedropperPreview_rendersNonEditingNotesInsideLoupeMatchingSampledColorAndSkipsEditingNote() {
        val yellowBgNote = CanvasTextNote(
            id = "note_inside_loupe",
            text = "镜内便签",
            x = 0.51f,
            y = 0.49f,
            colorArgb = 0xFF1D4ED8L,
            backgroundTintArgb = 0xFFFDE047L,
            fontSizeSp = 18f
        )
        val editingNote = CanvasTextNote(
            id = "note_editing_inside_loupe",
            text = "编辑中",
            x = 0.45f,
            y = 0.49f,
            colorArgb = 0xFFDC2626L,
            backgroundTintArgb = 0xFFEF4444L,
            fontSizeSp = 18f
        )

        val view = createDrawingView(
            width = 1000,
            height = 1000,
            strokes = emptyList(),
            tool = BrushTool.FOUNTAIN_PEN,
            pageBackgroundArgb = 0xFFFFFFFFL,
            loupeActive = true
        )
        view.updateState(
            strokes = emptyList(),
            notes = listOf(yellowBgNote, editingNote),
            editingNoteId = editingNote.id,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = true,
            loupeMagnification = 2.5f
        )

        view.setLoupeStateForTest(
            CanvasZoomMath.LoupeState(
                active = true,
                centerXNorm = 0.5f,
                centerYNorm = 0.5f,
                magnification = 2.5f
            )
        )

        // Canvas point (530, 500) lies well inside the yellow background of yellowBgNote (x=510, y=490).
        // Inside the 2.5x loupe centered at (500, 500), its screen position is (575, 500).
        val noteScreenX = 575f
        val noteScreenY = 500f
        val sampledNoteColor = view.sampleCompositedColorAt(noteScreenX, noteScreenY)
        assertTrue(
            "Sampled color over non-editing yellow note inside loupe should be yellow, got #${Integer.toHexString(sampledNoteColor)}",
            Color.red(sampledNoteColor) > 200 && Color.green(sampledNoteColor) > 180 && Color.blue(sampledNoteColor) < 120
        )

        val down = singleTouchEvent(1000L, 1000L, MotionEvent.ACTION_DOWN, noteScreenX, noteScreenY)
        view.onTouchEvent(down)
        view.triggerQuickEyedropperHoldForTest()
        assertTrue(view.isQuickEyedropperActiveForTest())

        val bmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))

        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val metrics = DrawingSurfaceView.computeEyedropperLoupeMetrics(density)
        val placement = DrawingSurfaceView.computeEyedropperLoupePlacement(
            touchX = noteScreenX,
            touchY = noteScreenY,
            viewWidth = 1000f,
            viewHeight = 1000f,
            metrics = metrics
        )
        val previewNotePixel = bmp.getPixel(placement.centerX.toInt(), placement.centerY.toInt())
        assertTrue(
            "Eyedropper preview center over non-editing note must render yellow note background, got #${Integer.toHexString(previewNotePixel)}",
            Color.red(previewNotePixel) > 200 && Color.green(previewNotePixel) > 180 && Color.blue(previewNotePixel) < 120
        )
        assertEquals(
            "Eyedropper preview center pixel must match sampled color on non-editing note",
            sampledNoteColor,
            previewNotePixel
        )

        // Move eyedropper over editingNote at canvas (470, 500) -> screen (425, 500) inside loupe:
        // both sampleCompositedColorAt and preview center must skip editingNote and show white paper.
        val editingScreenX = 425f
        val editingScreenY = 500f
        val move = singleTouchEvent(1000L, 1100L, MotionEvent.ACTION_MOVE, editingScreenX, editingScreenY)
        view.onTouchEvent(move)
        val sampledEditingColor = view.sampleCompositedColorAt(editingScreenX, editingScreenY)
        assertEquals(0xFFFFFFFF.toInt(), sampledEditingColor)

        bmp.eraseColor(Color.TRANSPARENT)
        view.draw(Canvas(bmp))
        val editingPlacement = DrawingSurfaceView.computeEyedropperLoupePlacement(
            touchX = editingScreenX,
            touchY = editingScreenY,
            viewWidth = 1000f,
            viewHeight = 1000f,
            metrics = metrics
        )
        val previewEditingPixel = bmp.getPixel(editingPlacement.centerX.toInt(), editingPlacement.centerY.toInt())
        assertEquals(
            "Eyedropper preview over editingNoteId must skip editing note and render paper color",
            0xFFFFFFFF.toInt(),
            previewEditingPixel
        )

        val up = singleTouchEvent(1000L, 1600L, MotionEvent.ACTION_UP, editingScreenX, editingScreenY)
        view.onTouchEvent(up)
        down.recycle()
        move.recycle()
        up.recycle()
        bmp.recycle()
    }
}
