package com.example.ui

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.DrawingSurfaceView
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmartShapeTwoStageUndoTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        initialContent: PageContent = PageContent(),
        onPageSaved: ((String, PageContent) -> Unit)? = null
    ): InkPaperViewModel {
        return InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
            pageSaveDebounceMillis = 0L
            pageLoader = { pageId ->
                PageEntity(
                    id = pageId,
                    journalId = "j_smart",
                    pageIndex = 0,
                    title = "第 1 页",
                    paperTemplate = PaperTemplate.PURE_WHITE.name,
                    contentJson = repository.serializePageContent(initialContent),
                    updatedAt = 1000L
                )
            }
            pageContentSaver = { pageId, content ->
                onPageSaved?.invoke(pageId, content)
            }
        }
    }

    private fun sampleStroke(
        id: String,
        isSmartShape: Boolean = false,
        points: List<StrokePoint> = listOf(
            StrokePoint(0.10f, 0.20f, 0.5f, 0f),
            StrokePoint(0.25f, 0.24f, 0.55f, 0f),
            StrokePoint(0.45f, 0.21f, 0.6f, 0f)
        )
    ): CanvasStroke {
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
            opacity = 1f,
            isSmartShape = isSmartShape,
            points = points
        )
    }

    private fun createConfiguredSurfaceView(
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        smartShape: Boolean = true
    ): DrawingSurfaceView {
        val view = DrawingSurfaceView(application)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(750, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 750, 1000)
        view.updateState(
            strokes = emptyList(),
            photos = emptyList(),
            notes = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = smartShape,
            barrelEraser = false,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
        return view
    }

    private fun drawFreehandLineAndTriggerSmartShape(
        view: DrawingSurfaceView,
        liftAtEnd: Boolean = true
    ) {
        val downTime = SystemClock.uptimeMillis()
        val steps = 16
        val startX = 0.15f * 750f
        val endX = 0.80f * 750f
        val baseY = 0.45f * 1000f

        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startX, baseY, 0)
        view.onTouchEvent(down)
        down.recycle()

        for (i in 1..steps) {
            val t = i.toFloat() / steps
            val x = startX + (endX - startX) * t
            val wobbleY = baseY + (if (i % 2 == 0) 2.5f else -2.5f)
            val move = MotionEvent.obtain(downTime, downTime + i * 16L, MotionEvent.ACTION_MOVE, x, wobbleY, 0)
            view.onTouchEvent(move)
            move.recycle()
        }

        view.triggerSmartShapeHoldForTest()

        if (liftAtEnd) {
            val up = MotionEvent.obtain(downTime, downTime + 700L, MotionEvent.ACTION_UP, endX, baseY, 0)
            view.onTouchEvent(up)
            up.recycle()
        }
    }

    @Test
    fun smartShapeTwoStageUndo_firstUndoRestoresRaw_secondUndoRemoves_redoRestoresInOrder_andSavesOnce() =
        runTest(testDispatcher) {
            val savedContents = mutableListOf<PageContent>()
            val vm = createViewModel(
                onPageSaved = { _, content -> savedContents += content }
            )
            vm.openPageCanvas("j_smart", "p_smart")
            advanceUntilIdle()

            val rawStroke = sampleStroke(
                id = "s_shape_raw",
                isSmartShape = false,
                points = listOf(
                    StrokePoint(0.10f, 0.30f, 0.5f, 0f),
                    StrokePoint(0.30f, 0.33f, 0.5f, 0f),
                    StrokePoint(0.60f, 0.29f, 0.5f, 0f)
                )
            )
            val snappedStroke = sampleStroke(
                id = "s_shape",
                isSmartShape = true,
                points = listOf(
                    StrokePoint(0.10f, 0.30f, 0.5f, 0f),
                    StrokePoint(0.60f, 0.30f, 0.5f, 0f)
                )
            )

            vm.addStroke(stroke = snappedStroke, preSnapRawStroke = rawStroke)
            advanceUntilIdle()

            // Committed state shows snapped SmartShape stroke, and only a single save was triggered
            assertEquals(listOf("s_shape"), vm.livePageContent.value.strokes.map { it.id })
            assertTrue(vm.livePageContent.value.strokes.single().isSmartShape)
            assertTrue(vm.canUndo.value)
            assertFalse(vm.canRedo.value)
            assertEquals("SmartShape commit must trigger exactly one page save", 1, savedContents.size)
            assertEquals(listOf("s_shape"), savedContents.single().strokes.map { it.id })

            // 1st Undo: restores pre-snap freehand stroke (isSmartShape == false)
            assertTrue(vm.undo())
            advanceUntilIdle()
            assertEquals(listOf("s_shape_raw"), vm.livePageContent.value.strokes.map { it.id })
            assertFalse(vm.livePageContent.value.strokes.single().isSmartShape)
            assertEquals(rawStroke.points, vm.livePageContent.value.strokes.single().points)
            assertTrue(vm.canUndo.value)
            assertTrue(vm.canRedo.value)

            // 2nd Undo: removes the entire stroke
            assertTrue(vm.undo())
            advanceUntilIdle()
            assertTrue(vm.livePageContent.value.strokes.isEmpty())
            assertFalse(vm.canUndo.value)
            assertTrue(vm.canRedo.value)

            // 1st Redo: restores raw freehand stroke first
            assertTrue(vm.redo())
            advanceUntilIdle()
            assertEquals(listOf("s_shape_raw"), vm.livePageContent.value.strokes.map { it.id })
            assertFalse(vm.livePageContent.value.strokes.single().isSmartShape)
            assertTrue(vm.canUndo.value)
            assertTrue(vm.canRedo.value)

            // 2nd Redo: re-applies snapped SmartShape geometry
            assertTrue(vm.redo())
            advanceUntilIdle()
            assertEquals(listOf("s_shape"), vm.livePageContent.value.strokes.map { it.id })
            assertTrue(vm.livePageContent.value.strokes.single().isSmartShape)
            assertTrue(vm.canUndo.value)
            assertFalse(vm.canRedo.value)
        }

    @Test
    fun regularStroke_remainsSingleStepUndo() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.openPageCanvas("j_smart", "p_smart")
        advanceUntilIdle()

        val regular = sampleStroke(id = "s_regular", isSmartShape = false)
        vm.addStroke(regular)
        advanceUntilIdle()

        assertEquals(listOf("s_regular"), vm.livePageContent.value.strokes.map { it.id })
        assertTrue(vm.canUndo.value)

        // Single undo removes regular stroke completely
        assertTrue(vm.undo())
        advanceUntilIdle()
        assertTrue(vm.livePageContent.value.strokes.isEmpty())
        assertFalse(vm.canUndo.value)
        assertTrue(vm.canRedo.value)

        // Single redo restores regular stroke
        assertTrue(vm.redo())
        advanceUntilIdle()
        assertEquals(listOf("s_regular"), vm.livePageContent.value.strokes.map { it.id })
        assertFalse(vm.canRedo.value)
    }

    @Test
    fun smartShapeTwoStageUndo_respectsMaxHistoryStepsTrimming() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.openPageCanvas("j_smart", "p_smart")
        advanceUntilIdle()

        // Fill history up to maxHistorySteps (60)
        repeat(60) { idx ->
            vm.addStroke(sampleStroke(id = "s_prev_$idx"))
        }

        val rawStroke = sampleStroke(id = "s_latest_raw", isSmartShape = false)
        val snappedStroke = sampleStroke(id = "s_latest", isSmartShape = true)
        vm.addStroke(stroke = snappedStroke, preSnapRawStroke = rawStroke)
        advanceUntilIdle()

        // 1st undo restores raw stroke
        assertTrue(vm.undo())
        assertEquals("s_latest_raw", vm.livePageContent.value.strokes.last().id)
        assertFalse(vm.livePageContent.value.strokes.last().isSmartShape)

        // 2nd undo removes SmartShape stroke back to the 60th prior stroke
        assertTrue(vm.undo())
        assertEquals(60, vm.livePageContent.value.strokes.size)
        assertEquals("s_prev_59", vm.livePageContent.value.strokes.last().id)

        // Drain remaining undo stack: total undos from after SmartShape commit must be capped at 60
        var totalUndos = 2
        while (vm.undo()) {
            totalUndos++
        }
        assertEquals(60, totalUndos)
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun drawingSurfaceView_smartShapeLift_invokesTwoStageCallbackWithDistinctRawId() {
        val view = createConfiguredSurfaceView(tool = BrushTool.FOUNTAIN_PEN, smartShape = true)
        var regularCallbackCount = 0
        var capturedRaw: CanvasStroke? = null
        var capturedSnapped: CanvasStroke? = null

        view.onStrokeCompleted = { regularCallbackCount++ }
        view.onSmartShapeStrokeCompleted = { raw, snapped ->
            capturedRaw = raw
            capturedSnapped = snapped
        }

        drawFreehandLineAndTriggerSmartShape(view, liftAtEnd = true)

        assertEquals("onStrokeCompleted must not fire when onSmartShapeStrokeCompleted is wired", 0, regularCallbackCount)
        val raw = capturedRaw
        val snapped = capturedSnapped
        assertNotNull("Expected rawStroke callback", raw)
        assertNotNull("Expected snappedStroke callback", snapped)
        assertEquals("${snapped!!.id}_raw", raw!!.id)
        assertNotEquals(snapped.id, raw.id)
        assertFalse(raw.isSmartShape)
        assertTrue(snapped.isSmartShape)
        assertEquals(snapped.tool, raw.tool)
        assertEquals(snapped.colorArgb, raw.colorArgb)
        assertTrue("Raw stroke should preserve original sampled points", raw.points.size >= 16)
        assertNotEquals("Raw and snapped point lists should differ", snapped.points, raw.points)
    }

    @Test
    fun drawingSurfaceView_smartShapeLift_withoutTwoStageCallback_fallsBackToOnStrokeCompleted() {
        val view = createConfiguredSurfaceView(tool = BrushTool.FOUNTAIN_PEN, smartShape = true)
        var committedStroke: CanvasStroke? = null
        view.onSmartShapeStrokeCompleted = null
        view.onStrokeCompleted = { committedStroke = it }

        drawFreehandLineAndTriggerSmartShape(view, liftAtEnd = true)

        assertNotNull(committedStroke)
        assertTrue(committedStroke!!.isSmartShape)
    }

    @Test
    fun drawingSurfaceView_wiredToViewModel_supportsEndToEndTwoStageUndoAndRedo() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.openPageCanvas("j_smart", "p_smart")
        advanceUntilIdle()

        val view = createConfiguredSurfaceView(tool = BrushTool.FOUNTAIN_PEN, smartShape = true)
        view.onStrokeCompleted = { stroke -> vm.addStroke(stroke) }
        view.onSmartShapeStrokeCompleted = { raw, snapped ->
            vm.addStroke(stroke = snapped, preSnapRawStroke = raw)
        }
        view.onUndoRequested = { vm.undo() }
        view.onRedoRequested = { vm.redo() }

        drawFreehandLineAndTriggerSmartShape(view, liftAtEnd = true)
        advanceUntilIdle()

        val snapped = vm.livePageContent.value.strokes.single()
        assertTrue(snapped.isSmartShape)

        // First undo via DrawingSurfaceView callback restores raw stroke
        assertTrue(view.onUndoRequested!!.invoke())
        val raw = vm.livePageContent.value.strokes.single()
        assertFalse(raw.isSmartShape)
        assertEquals("${snapped.id}_raw", raw.id)

        // Second undo removes stroke completely
        assertTrue(view.onUndoRequested!!.invoke())
        assertTrue(vm.livePageContent.value.strokes.isEmpty())

        // Redo restores raw then snapped
        assertTrue(view.onRedoRequested!!.invoke())
        assertEquals(raw.id, vm.livePageContent.value.strokes.single().id)
        assertTrue(view.onRedoRequested!!.invoke())
        assertEquals(snapped.id, vm.livePageContent.value.strokes.single().id)
    }
}
