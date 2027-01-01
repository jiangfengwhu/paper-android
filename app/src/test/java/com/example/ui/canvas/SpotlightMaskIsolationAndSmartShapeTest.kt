package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.SpotlightMode
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.ExportEngine
import com.example.engine.StrokeRenderer
import com.squareup.moshi.Moshi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpotlightMaskIsolationAndSmartShapeTest {

    @Before
    fun setUp() {
        SpotlightModeSelection.resetForTest()
    }

    @After
    fun tearDown() {
        SpotlightModeSelection.resetForTest()
    }

    private fun createMeasuredView(
        width: Int = 360,
        height: Int = 360,
        strokes: List<CanvasStroke> = emptyList(),
        tool: BrushTool = BrushTool.SPOTLIGHT,
        eraserSoftness: EraserSoftness = EraserSoftness.HARD,
        smartShape: Boolean = true,
        loupeActive: Boolean = false
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        syncState(
            view = view,
            strokes = strokes,
            tool = tool,
            eraserSoftness = eraserSoftness,
            smartShape = smartShape,
            loupeActive = loupeActive
        )
        return view
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        tool: BrushTool = BrushTool.SPOTLIGHT,
        eraserSoftness: EraserSoftness = EraserSoftness.HARD,
        smartShape: Boolean = true,
        loupeActive: Boolean = false
    ) {
        view.updateState(
            strokes = strokes,
            photos = emptyList(),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFFFFFFFL,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = eraserSoftness,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = smartShape,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            loupeActive = loupeActive
        )
    }

    private fun makeRedDryInkBand(y: Float = 0.50f): CanvasStroke = CanvasStroke(
        id = "ink_red_band",
        tool = BrushTool.FOUNTAIN_PEN.name,
        colorArgb = 0xFFD92B2BL,
        baseSize = 54f,
        opacity = 1f,
        points = listOf(
            StrokePoint(0.20f, y, 0.85f, timestamp = 10L),
            StrokePoint(0.50f, y, 0.85f, timestamp = 20L),
            StrokePoint(0.80f, y, 0.85f, timestamp = 30L)
        )
    )

    private fun makeSpotlightHighlightBand(id: String = "spot_hi", y: Float = 0.50f): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.SPOTLIGHT.name,
        colorArgb = 0xFFFFFFFFL,
        baseSize = 140f,
        opacity = 1f,
        points = listOf(
            StrokePoint(0.15f, y, 0.7f, timestamp = 100L),
            StrokePoint(0.50f, y, 0.7f, timestamp = 120L),
            StrokePoint(0.85f, y, 0.7f, timestamp = 140L)
        ),
        spotlightEraseMask = false
    )

    @Test
    fun spotlightRestoreDimOverDryInk_restoresDimMaskInCanvasLoupeAndExportWithoutDamagingDryInk() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 360
        val h = 360
        val ink = makeRedDryInkBand(y = 0.50f)
        val spotHighlight = makeSpotlightHighlightBand(y = 0.50f)

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = listOf(ink, spotHighlight),
            tool = BrushTool.SPOTLIGHT,
            smartShape = true
        )

        // Draw a Spotlight "恢复暗幕" stroke vertically across the middle of the red dry ink (x = 0.50)
        SpotlightModeSelection.select(SpotlightMode.RESTORE_DIM)
        var committedRestore: CanvasStroke? = null
        view.onStrokeCompleted = { committedRestore = it }

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 0.50f * w, 0.30f * h, 0)
        val move = MotionEvent.obtain(t0, t0 + 16, MotionEvent.ACTION_MOVE, 0.50f * w, 0.50f * h, 0)
        val move2 = MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_MOVE, 0.50f * w, 0.70f * h, 0)
        val up = MotionEvent.obtain(t0, t0 + 48, MotionEvent.ACTION_UP, 0.50f * w, 0.70f * h, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(move)
        view.onTouchEvent(move2)
        view.onTouchEvent(up)
        listOf(down, move, move2, up).forEach { it.recycle() }

        val restore = requireNotNull(committedRestore) { "Expected restore-dim stroke to commit" }
        assertEquals(BrushTool.SPOTLIGHT.name, restore.tool)
        assertTrue("Restore-dim stroke must set spotlightEraseMask == true", restore.spotlightEraseMask)

        val allStrokes = listOf(ink, spotHighlight, restore)
        syncState(view = view, strokes = allStrokes, tool = BrushTool.SPOTLIGHT)

        val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = allStrokes, pageBackgroundArgb = 0xFFFFFFFFL),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        val transparentInkOnlyBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = allStrokes, pageBackgroundArgb = 0xFFFFFFFFL),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = w,
            height = h
        )
        try {
            view.draw(Canvas(canvasBmp))

            val cx = (0.50f * w).toInt()
            val cy = (0.50f * h).toInt()
            val leftX = (0.30f * w).toInt()

            // 1. At center (0.50, 0.50): dimmed red ink (red channel clearly dominates green/blue, dimmed ~45% of 217 ≈ 98)
            val canvasCenter = canvasBmp.getPixel(cx, cy)
            val exportCenter = exportBmp.getPixel(cx, cy)
            assertTrue(
                "Canvas center must be dimmed red ink (not erased white/gray), got RGB(${Color.red(canvasCenter)},${Color.green(canvasCenter)},${Color.blue(canvasCenter)})",
                Color.red(canvasCenter) in 70..135 && Color.red(canvasCenter) - Color.blue(canvasCenter) > 55
            )
            assertTrue(
                "Export center must match dimmed red ink, got RGB(${Color.red(exportCenter)},${Color.green(exportCenter)},${Color.blue(exportCenter)})",
                Color.red(exportCenter) in 70..135 && Color.red(exportCenter) - Color.blue(exportCenter) > 55
            )
            assertTrue(
                "Canvas and Export must match at restore-dim center",
                abs(Color.red(canvasCenter) - Color.red(exportCenter)) <= 6
            )

            // 2. Untouched spotlight highlight at left (0.30, 0.50) remains full vivid red
            val canvasLeft = canvasBmp.getPixel(leftX, cy)
            val exportLeft = exportBmp.getPixel(leftX, cy)
            assertTrue(
                "Canvas untouched spotlight must stay vivid red, got RGB(${Color.red(canvasLeft)},${Color.green(canvasLeft)},${Color.blue(canvasLeft)})",
                Color.red(canvasLeft) >= 190 && Color.red(canvasLeft) - Color.blue(canvasLeft) > 120
            )
            assertTrue(
                "Export untouched spotlight must stay vivid red, got RGB(${Color.red(exportLeft)},${Color.green(exportLeft)},${Color.blue(exportLeft)})",
                Color.red(exportLeft) >= 190 && Color.red(exportLeft) - Color.blue(exportLeft) > 120
            )

            // 3. Transparent ink-only export proves underlying dry ink at (0.50, 0.50) is 100% intact!
            val dryInkPixel = transparentInkOnlyBmp.getPixel(cx, cy)
            assertEquals("Dry ink alpha must remain 100% opaque under restore-dim", 255, Color.alpha(dryInkPixel))
            assertTrue(
                "Dry ink color must remain full vivid red under restore-dim, got RGB(${Color.red(dryInkPixel)},${Color.green(dryInkPixel)},${Color.blue(dryInkPixel)})",
                Color.red(dryInkPixel) >= 190 && Color.red(dryInkPixel) - Color.blue(dryInkPixel) > 120
            )
        } finally {
            canvasBmp.recycle()
            exportBmp.recycle()
            transparentInkOnlyBmp.recycle()
        }
    }

    @Test
    fun normalEraserInsideSpotlight_erasesDryInkWhileKeepingSpotlightHighlightMaskIntact() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 360
        val h = 360
        val ink = makeRedDryInkBand(y = 0.50f)
        val spotHighlight = makeSpotlightHighlightBand(y = 0.50f)

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = listOf(ink, spotHighlight),
            tool = BrushTool.ERASER,
            eraserSoftness = EraserSoftness.HARD,
            smartShape = false
        )

        var committedEraser: CanvasStroke? = null
        view.onStrokeCompleted = { committedEraser = it }

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 0.50f * w, 0.30f * h, 0)
        val move = MotionEvent.obtain(t0, t0 + 16, MotionEvent.ACTION_MOVE, 0.50f * w, 0.50f * h, 0)
        val move2 = MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_MOVE, 0.50f * w, 0.70f * h, 0)
        val liveEraserBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.onTouchEvent(down)
        view.onTouchEvent(move)
        view.onTouchEvent(move2)
        view.draw(Canvas(liveEraserBmp))

        val up = MotionEvent.obtain(t0, t0 + 48, MotionEvent.ACTION_UP, 0.50f * w, 0.70f * h, 0)
        view.onTouchEvent(up)
        listOf(down, move, move2, up).forEach { it.recycle() }

        val eraser = requireNotNull(committedEraser) { "Expected normal eraser stroke to commit" }
        assertEquals(BrushTool.ERASER.name, eraser.tool)
        assertFalse("Normal eraser must have spotlightEraseMask == false", eraser.spotlightEraseMask)

        val allStrokes = listOf(ink, spotHighlight, eraser)
        syncState(view = view, strokes = allStrokes, tool = BrushTool.ERASER, eraserSoftness = EraserSoftness.HARD)

        val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = allStrokes, pageBackgroundArgb = 0xFFFFFFFFL),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            view.draw(Canvas(canvasBmp))

            val cx = (0.50f * w).toInt()
            val cy = (0.50f * h).toInt()

            // Dry ink erased -> bright illuminated white paper (>= 240 on R, G, B), NOT dimmed (~115)!
            for ((label, bmp) in listOf("live" to liveEraserBmp, "canvas" to canvasBmp, "export" to exportBmp)) {
                val px = bmp.getPixel(cx, cy)
                assertTrue(
                    "$label center must show bright white paper (ink erased, spotlight still open), got RGB(${Color.red(px)},${Color.green(px)},${Color.blue(px)})",
                    Color.red(px) >= 240 && Color.green(px) >= 240 && Color.blue(px) >= 240
                )
            }
        } finally {
            liveEraserBmp.recycle()
            canvasBmp.recycle()
            exportBmp.recycle()
        }
    }

    @Test
    fun spotlightHighlight_smartShapeSnapsCircleAndRectangle_andRendersConsistentlyInCanvasAndExport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 400
        val h = 400
        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = emptyList(),
            tool = BrushTool.SPOTLIGHT,
            smartShape = true
        )

        var recognizedLabel: String? = null
        var committedSnapped: CanvasStroke? = null
        view.onSmartShapeRecognized = { recognizedLabel = it }
        view.onSmartShapeStrokeCompleted = { _, snapped -> committedSnapped = snapped }
        view.onStrokeCompleted = { committedSnapped = it }

        // Draw an approximate circle with Spotlight highlight and pause > 400ms
        val cx = 0.50f * w
        val cy = 0.50f * h
        val r = 0.22f * w
        val steps = 32
        val t0 = SystemClock.uptimeMillis()
        for (i in 0..steps) {
            val a = (2.0 * PI * i / steps).toFloat()
            val wobble = if (i % 2 == 0) 1.03f else 0.97f
            val x = cx + cos(a) * r * wobble
            val y = cy + sin(a) * r * wobble
            val action = if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE
            val ev = MotionEvent.obtain(t0, t0 + i * 12L, action, x, y, 0)
            view.onTouchEvent(ev)
            ev.recycle()
        }

        // Advance main looper past 400ms hold threshold
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)

        assertEquals("Expected Spotlight circle to trigger Smart Shape recognition", "正圆", recognizedLabel)

        val liveSnappedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(liveSnappedBmp))

        val up = MotionEvent.obtain(t0, t0 + (steps + 1) * 12L + 500L, MotionEvent.ACTION_UP, cx + r, cy, 0)
        view.onTouchEvent(up)
        up.recycle()

        val snapped = requireNotNull(committedSnapped) { "Expected snapped Spotlight circle to commit" }
        assertTrue("Committed Spotlight stroke must have isSmartShape == true", snapped.isSmartShape)
        assertEquals(BrushTool.SPOTLIGHT.name, snapped.tool)
        assertFalse(snapped.spotlightEraseMask)
        assertTrue(
            "Committed Spotlight smart circle must be closed loop",
            LassoStrokeGeometry.isClosedSpotlightStroke(snapped, w.toFloat(), h.toFloat())
        )

        syncState(view = view, strokes = listOf(snapped), tool = BrushTool.SPOTLIGHT, smartShape = true)
        val committedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val exportBmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(strokes = listOf(snapped), pageBackgroundArgb = 0xFFFFFFFFL),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = w,
            height = h
        )
        try {
            view.draw(Canvas(committedBmp))
            // Center of snapped circle is bright illuminated; corner outside is dimmed (~115)
            for ((label, bmp) in listOf("live" to liveSnappedBmp, "committed" to committedBmp, "export" to exportBmp)) {
                val centerPx = bmp.getPixel(cx.toInt(), cy.toInt())
                val cornerPx = bmp.getPixel(16, 16)
                assertTrue("$label circle center must be illuminated (>=240), got R=${Color.red(centerPx)}", Color.red(centerPx) >= 240)
                assertTrue("$label outside corner must be dimmed (~115), got R=${Color.red(cornerPx)}", Color.red(cornerPx) in 95..135)
            }
        } finally {
            liveSnappedBmp.recycle()
            committedBmp.recycle()
            exportBmp.recycle()
        }
    }

    @Test
    fun spotlightHighlight_straightLineSmartShape_neverTriggersConnectorSnapToUnderlyingInkShapes() {
        val w = 400
        val h = 400
        // Existing closed ink box on left [0.10..0.30] x [0.35..0.65] and right [0.70..0.90] x [0.35..0.65]
        val leftBox = CanvasStroke(
            id = "ink_left_box",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            isSmartShape = true,
            points = listOf(
                StrokePoint(0.10f, 0.35f, 0.6f, timestamp = 1L),
                StrokePoint(0.30f, 0.35f, 0.6f, timestamp = 2L),
                StrokePoint(0.30f, 0.65f, 0.6f, timestamp = 3L),
                StrokePoint(0.10f, 0.65f, 0.6f, timestamp = 4L),
                StrokePoint(0.10f, 0.35f, 0.6f, timestamp = 5L),
                StrokePoint(0.20f, 0.35f, 0.6f, timestamp = 6L),
                StrokePoint(0.30f, 0.50f, 0.6f, timestamp = 7L),
                StrokePoint(0.10f, 0.35f, 0.6f, timestamp = 8L)
            )
        )
        val rightBox = CanvasStroke(
            id = "ink_right_box",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 6f,
            isSmartShape = true,
            points = listOf(
                StrokePoint(0.70f, 0.35f, 0.6f, timestamp = 11L),
                StrokePoint(0.90f, 0.35f, 0.6f, timestamp = 12L),
                StrokePoint(0.90f, 0.65f, 0.6f, timestamp = 13L),
                StrokePoint(0.70f, 0.65f, 0.6f, timestamp = 14L),
                StrokePoint(0.70f, 0.35f, 0.6f, timestamp = 15L),
                StrokePoint(0.80f, 0.35f, 0.6f, timestamp = 16L),
                StrokePoint(0.90f, 0.50f, 0.6f, timestamp = 17L),
                StrokePoint(0.70f, 0.35f, 0.6f, timestamp = 18L)
            )
        )

        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = listOf(leftBox, rightBox),
            tool = BrushTool.SPOTLIGHT,
            smartShape = true
        )

        var recognizedLabel: String? = null
        var committedStroke: CanvasStroke? = null
        view.onSmartShapeRecognized = { recognizedLabel = it }
        view.onSmartShapeStrokeCompleted = { _, snapped -> committedStroke = snapped }
        view.onStrokeCompleted = { committedStroke = it }

        // Draw a straight Spotlight light band starting near leftBox's right edge (0.32, 0.52) -> (0.68, 0.52)
        // Within normal connector snap radius of (0.30, 0.50) and (0.70, 0.50)!
        val startX = 0.325f
        val startY = 0.52f
        val endX = 0.675f
        val endY = 0.52f
        val t0 = SystemClock.uptimeMillis()
        val steps = 14
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val x = (startX + (endX - startX) * frac) * w
            val y = (startY + (endY - startY) * frac) * h
            val action = if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE
            val ev = MotionEvent.obtain(t0, t0 + i * 14L, action, x, y, 0)
            view.onTouchEvent(ev)
            ev.recycle()
        }

        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)

        assertEquals("Spotlight straight line must recognize as plain 直线 (never 连接线)", "直线", recognizedLabel)

        val up = MotionEvent.obtain(t0, t0 + 800L, MotionEvent.ACTION_UP, endX * w, endY * h, 0)
        view.onTouchEvent(up)
        up.recycle()

        val lineStroke = requireNotNull(committedStroke) { "Expected snapped Spotlight line to commit" }
        assertTrue(lineStroke.isSmartShape)
        val first = lineStroke.points.first()
        val last = lineStroke.points.last()
        // Endpoints must remain at user's drawn coords (0.325, 0.52) & (0.675, 0.52), NOT snapped to box edge (0.30, 0.50)/(0.70, 0.50)
        assertTrue(
            "Spotlight start must NOT connector-snap to ink box anchor (0.30, 0.50), got (${first.x}, ${first.y})",
            hypot(first.x - startX, first.y - startY) < 0.015f
        )
        assertTrue(
            "Spotlight end must NOT connector-snap to ink box anchor (0.70, 0.50), got (${last.x}, ${last.y})",
            hypot(last.x - endX, last.y - endY) < 0.015f
        )
    }

    @Test
    fun spotlightRestoreDimMode_doesNotTriggerSmartShapeSnapping() {
        val w = 360
        val h = 360
        val view = createMeasuredView(
            width = w,
            height = h,
            strokes = listOf(makeSpotlightHighlightBand()),
            tool = BrushTool.SPOTLIGHT,
            smartShape = true
        )
        SpotlightModeSelection.select(SpotlightMode.RESTORE_DIM)

        var recognizedLabel: String? = null
        var committed: CanvasStroke? = null
        view.onSmartShapeRecognized = { recognizedLabel = it }
        view.onStrokeCompleted = { committed = it }

        val t0 = SystemClock.uptimeMillis()
        for (i in 0..14) {
            val frac = i / 14f
            val x = (0.20f + 0.60f * frac) * w
            val y = 0.50f * h
            val action = if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE
            val ev = MotionEvent.obtain(t0, t0 + i * 14L, action, x, y, 0)
            view.onTouchEvent(ev)
            ev.recycle()
        }
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)

        val up = MotionEvent.obtain(t0, t0 + 800L, MotionEvent.ACTION_UP, 0.80f * w, 0.50f * h, 0)
        view.onTouchEvent(up)
        up.recycle()

        assertEquals("Restore-dim mode must not trigger Smart Shape", null, recognizedLabel)
        val committedRestore = requireNotNull(committed)
        assertFalse(committedRestore.isSmartShape)
        assertTrue(committedRestore.spotlightEraseMask)
    }

    @Test
    fun interleavedHighlightRestoreDimAndNormalEraser_sequentialUndoAndRedoRestoreExactStates() {
        val w = 300
        val h = 300
        val ink = makeRedDryInkBand(y = 0.50f)
        val spotHighlight = makeSpotlightHighlightBand(id = "spot_1", y = 0.50f)
        val spotRestore = CanvasStroke(
            id = "spot_restore_1",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 54f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.35f, 0.30f, 0.8f, timestamp = 200L),
                StrokePoint(0.35f, 0.70f, 0.8f, timestamp = 240L)
            ),
            spotlightEraseMask = true
        )
        val normalEraser = CanvasStroke(
            id = "ink_eraser_1",
            tool = BrushTool.ERASER.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = 54f,
            opacity = 1f,
            isSoftEraser = false,
            points = listOf(
                StrokePoint(0.65f, 0.30f, 0.8f, timestamp = 300L),
                StrokePoint(0.65f, 0.70f, 0.8f, timestamp = 340L)
            ),
            spotlightEraseMask = false
        )

        // History snapshots:
        // s0: [ink]
        // s1: [ink, spotHighlight]
        // s2: [ink, spotHighlight, spotRestore]
        // s3: [ink, spotHighlight, spotRestore, normalEraser]
        val history = listOf(
            listOf(ink),
            listOf(ink, spotHighlight),
            listOf(ink, spotHighlight, spotRestore),
            listOf(ink, spotHighlight, spotRestore, normalEraser)
        )

        val view = createMeasuredView(width = w, height = h, strokes = history[3], tool = BrushTool.FOUNTAIN_PEN)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val xLeft = (0.35f * w).toInt()
        val xRight = (0.65f * w).toInt()
        val cy = (0.50f * h).toInt()

        fun drawAndRead(strokes: List<CanvasStroke>): Pair<Int, Int> {
            syncState(view = view, strokes = strokes, tool = BrushTool.FOUNTAIN_PEN)
            view.draw(Canvas(bmp))
            return bmp.getPixel(xLeft, cy) to bmp.getPixel(xRight, cy)
        }

        try {
            // s3: left = dimmed red ink (restore-dim), right = bright white paper (normal eraser erased ink, spotlight open)
            val (l3, r3) = drawAndRead(history[3])
            assertTrue("s3 left must be dimmed red", Color.red(l3) in 70..135 && Color.red(l3) - Color.blue(l3) > 55)
            assertTrue("s3 right must be bright white", Color.red(r3) >= 240 && Color.green(r3) >= 240 && Color.blue(r3) >= 240)

            // Undo 1 -> s2: right restores vivid red ink; left remains dimmed red
            val (l2, r2) = drawAndRead(history[2])
            assertTrue("s2 left must still be dimmed red", Color.red(l2) in 70..135 && Color.red(l2) - Color.blue(l2) > 55)
            assertTrue("s2 right must restore vivid red ink", Color.red(r2) >= 190 && Color.red(r2) - Color.blue(r2) > 120)

            // Undo 2 -> s1: left re-illuminates vivid red ink; right remains vivid red
            val (l1, r1) = drawAndRead(history[1])
            assertTrue("s1 left must be vivid red", Color.red(l1) >= 190 && Color.red(l1) - Color.blue(l1) > 120)
            assertTrue("s1 right must be vivid red", Color.red(r1) >= 190 && Color.red(r1) - Color.blue(r1) > 120)

            // Undo 3 -> s0: no spotlight overlay at all (corner white >= 245)
            drawAndRead(history[0])
            assertTrue("s0 corner must be undimmed white", Color.red(bmp.getPixel(12, 12)) >= 245)

            // Redo back to s3 -> matches s3 exactly
            val (l3Redo, r3Redo) = drawAndRead(history[3])
            assertEquals(l3, l3Redo)
            assertEquals(r3, r3Redo)
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun legacyPageJsonWithoutSpotlightEraseMask_deserializesSafelyAndNewFieldRoundTrips() {
        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(PageContent::class.java)

        val legacyJson = """
            {
              "strokes": [
                {
                  "id": "legacy_spot",
                  "tool": "SPOTLIGHT",
                  "colorArgb": 4294967295,
                  "baseSize": 36.0,
                  "opacity": 1.0,
                  "isSoftEraser": true,
                  "isSmartShape": false,
                  "points": [
                    {"x": 0.2, "y": 0.5, "pressure": 0.6, "tilt": 0.0, "orientation": 0.0, "timestamp": 100},
                    {"x": 0.8, "y": 0.5, "pressure": 0.6, "tilt": 0.0, "orientation": 0.0, "timestamp": 200}
                  ]
                }
              ],
              "photos": [],
              "notes": []
            }
        """.trimIndent()

        val legacyPage = adapter.fromJson(legacyJson)
        assertNotNull(legacyPage)
        assertEquals(1, legacyPage!!.strokes.size)
        assertFalse(
            "Legacy Spotlight stroke without spotlightEraseMask must default to false",
            legacyPage.strokes[0].spotlightEraseMask
        )
        assertTrue(StrokeRenderer.hasSpotlightStrokes(legacyPage.strokes))

        val restoreStroke = CanvasStroke(
            id = "spot_restore_json",
            tool = BrushTool.SPOTLIGHT.name,
            colorArgb = 0xFFFFFFFFL,
            baseSize = BrushTool.SPOTLIGHT.defaultSize,
            points = listOf(
                StrokePoint(0.5f, 0.3f, 0.7f, timestamp = 300L),
                StrokePoint(0.5f, 0.7f, 0.7f, timestamp = 400L)
            ),
            spotlightEraseMask = true
        )
        val roundTripped = adapter.fromJson(
            adapter.toJson(PageContent(strokes = listOf(legacyPage.strokes[0], restoreStroke)))
        )
        assertNotNull(roundTripped)
        assertEquals(2, roundTripped!!.strokes.size)
        assertFalse(roundTripped.strokes[0].spotlightEraseMask)
        assertTrue(roundTripped.strokes[1].spotlightEraseMask)
    }
}
