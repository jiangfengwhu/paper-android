package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.DrawingSurfaceView
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatercolorMultiplyAndPaperGrainTest {

    private fun luminance(color: Int): Float =
        0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)

    private fun horizontalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        yNorm: Float = 0.5f,
        baseSize: Float = tool.defaultSize,
        pressure: Float = 0.85f
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = tool.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = 1f,
        points = List(10) { i ->
            StrokePoint(
                x = 0.18f + i * 0.07f,
                y = yNorm,
                pressure = pressure,
                timestamp = 1000L + i * 20L
            )
        }
    )

    private fun verticalStroke(
        id: String,
        tool: BrushTool,
        colorArgb: Long,
        xNorm: Float = 0.5f,
        baseSize: Float = tool.defaultSize,
        pressure: Float = 0.85f
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = tool.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = 1f,
        points = List(10) { i ->
            StrokePoint(
                x = xNorm,
                y = 0.18f + i * 0.07f,
                pressure = pressure,
                timestamp = 2000L + i * 20L
            )
        }
    )

    @Test
    fun sharedColdPressGrain_paperPencilWatercolor_shareSingleHeightfieldAndWorldScale() {
        val heightField = ColdPressPaperGrain.getHeightField()
        assertEquals(ColdPressPaperGrain.TILE_SIZE * ColdPressPaperGrain.TILE_SIZE, heightField.size)

        val paperBmp = ColdPressPaperGrain.getPaperSurfaceBitmap()
        val graphiteBmp = ColdPressPaperGrain.getGraphiteToothBitmap()
        val watercolorBmp = ColdPressPaperGrain.getWatercolorGranulationBitmap()

        assertEquals(ColdPressPaperGrain.TILE_SIZE, paperBmp.width)
        assertEquals(ColdPressPaperGrain.TILE_SIZE, paperBmp.height)
        assertEquals(ColdPressPaperGrain.TILE_SIZE, graphiteBmp.width)
        assertEquals(ColdPressPaperGrain.TILE_SIZE, graphiteBmp.height)
        assertEquals(ColdPressPaperGrain.TILE_SIZE, watercolorBmp.width)
        assertEquals(ColdPressPaperGrain.TILE_SIZE, watercolorBmp.height)

        // Verify physical ridge/valley complementarity derived from the single heightfield:
        // high ridge -> bright paper highlight + dense graphite tooth + zero watercolor valley settlement
        // deep valley -> shadowed paper tone + zero graphite tooth + dense watercolor valley settlement
        var checkedRidges = 0
        var checkedValleys = 0
        val size = ColdPressPaperGrain.TILE_SIZE
        for (y in 0 until size) {
            for (x in 0 until size) {
                val h = heightField[y * size + x]
                if (h > 0.80f) {
                    val paperPx = paperBmp.getPixel(x, y)
                    val graphiteA = Color.alpha(graphiteBmp.getPixel(x, y))
                    val wcA = Color.alpha(watercolorBmp.getPixel(x, y))
                    assertTrue("Ridge pixel should use warm highlight tone (${Color.red(paperPx)})", Color.red(paperPx) >= 230)
                    assertTrue("Ridge pixel should catch dense graphite ($graphiteA)", graphiteA > 120)
                    assertEquals("Ridge pixel should not accumulate valley granulation", 0, wcA)
                    checkedRidges++
                } else if (h < 0.20f) {
                    val paperPx = paperBmp.getPixel(x, y)
                    val graphiteA = Color.alpha(graphiteBmp.getPixel(x, y))
                    val wcA = Color.alpha(watercolorBmp.getPixel(x, y))
                    assertTrue("Valley pixel should use warm shadow tone (${Color.red(paperPx)})", Color.red(paperPx) in 60..120)
                    assertEquals("Deep valley pixel should skip graphite tooth", 0, graphiteA)
                    assertTrue("Deep valley pixel should settle watercolor pigment ($wcA)", wcA > 120)
                    checkedValleys++
                }
            }
        }
        assertTrue("Expected ridge samples in heightfield", checkedRidges > 50)
        assertTrue("Expected valley samples in heightfield", checkedValleys > 50)

        // Verify PaperRenderer and StrokeRenderer apply the exact same world-coordinate scale matrix
        for (width in listOf(500f, 1000f, 2000f)) {
            val expectedScale = ColdPressPaperGrain.computeGrainScale(ColdPressPaperGrain.computeCanvasScale(width))
            val recordedPaperScales = ArrayList<Float>()
            val paperBacking = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val paperCanvas = object : Canvas(paperBacking) {
                override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
                    val sh = paint.shader
                    if (sh is BitmapShader) {
                        val m = Matrix()
                        if (sh.getLocalMatrix(m)) {
                            val v = FloatArray(9)
                            m.getValues(v)
                            recordedPaperScales.add(v[Matrix.MSCALE_X])
                        }
                    }
                    super.drawRect(left, top, right, bottom, paint)
                }
            }
            PaperRenderer.drawPaperBackground(paperCanvas, width, width, PaperTemplate.PURE_WHITE, grainEnabled = true)
            paperBacking.recycle()

            assertTrue("Expected PaperRenderer to attach scaled grain shader", recordedPaperScales.isNotEmpty())
            assertEquals(expectedScale, recordedPaperScales.last(), 1e-4f)
            assertEquals(expectedScale, StrokeRenderer.computePaperGrainScale(width / 1000f), 1e-4f)
        }
    }

    @Test
    fun lightPaper_multiLayerWatercolor_usesOpticalMultiplyAndProducesNaturalGreenOverlap() {
        val lightPaper = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.OPTICAL_MULTIPLY,
            StrokeRenderer.resolveWatercolorBlendMode(lightPaper, sdkInt = Build.VERSION_CODES.Q)
        )
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.API24_DARKEN_FALLBACK,
            StrokeRenderer.resolveWatercolorBlendMode(lightPaper, sdkInt = Build.VERSION_CODES.O)
        )

        val w = 320
        val h = 320
        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        PaperRenderer.drawPaperBackground(outCanvas, w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = false)

        val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val inkCanvas = Canvas(inkBmp)

        val yellowStroke = horizontalStroke("wc_yellow", BrushTool.WATERCOLOR, 0xFFFFDC1AL, yNorm = 0.5f, baseSize = 72f, pressure = 0.9f)
        val blueStroke = verticalStroke("wc_blue", BrushTool.WATERCOLOR, 0xFF1A7AE8L, xNorm = 0.5f, baseSize = 72f, pressure = 0.9f)

        StrokeRenderer.renderStroke(inkCanvas, yellowStroke, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(inkCanvas, blueStroke, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)
        outCanvas.drawBitmap(inkBmp, 0f, 0f, null)

        val overlapPx = outBmp.getPixel(w / 2, h / 2)
        val overlapR = Color.red(overlapPx)
        val overlapG = Color.green(overlapPx)
        val overlapB = Color.blue(overlapPx)

        // Optical multiply of Yellow + Blue must produce natural emerald green where Green dominates both Red & Blue
        assertTrue(
            "Expected yellow+blue watercolor multiply overlap to be natural green (R=$overlapR, G=$overlapG, B=$overlapB)",
            overlapG > overlapR + 12 && overlapG > overlapB + 12
        )

        // Same-color layering must deepen optically compared to single layer
        val singleBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val singleCanvas = Canvas(singleBmp)
        PaperRenderer.drawPaperBackground(singleCanvas, w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = false)
        val singleInk = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val doubleInk = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val blue1 = horizontalStroke("wc_b1", BrushTool.WATERCOLOR, 0xFF1F6EC8L, yNorm = 0.5f, baseSize = 68f, pressure = 0.85f)
        val blue2 = horizontalStroke("wc_b2", BrushTool.WATERCOLOR, 0xFF1F6EC8L, yNorm = 0.5f, baseSize = 68f, pressure = 0.85f)
        StrokeRenderer.renderStroke(Canvas(singleInk), blue1, w.toFloat(), h.toFloat(), singleInk, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(Canvas(doubleInk), blue1, w.toFloat(), h.toFloat(), doubleInk, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(Canvas(doubleInk), blue2, w.toFloat(), h.toFloat(), doubleInk, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)

        val doubleBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val doubleCanvas = Canvas(doubleBmp)
        PaperRenderer.drawPaperBackground(doubleCanvas, w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = false)
        singleCanvas.drawBitmap(singleInk, 0f, 0f, null)
        doubleCanvas.drawBitmap(doubleInk, 0f, 0f, null)

        val singleLuma = luminance(singleBmp.getPixel(w / 2, h / 2))
        val doubleLuma = luminance(doubleBmp.getPixel(w / 2, h / 2))
        assertTrue(
            "Expected 2-layer same-color watercolor ($doubleLuma) to deepen optically below 1-layer ($singleLuma)",
            doubleLuma < singleLuma - 18f
        )

        outBmp.recycle()
        inkBmp.recycle()
        singleBmp.recycle()
        singleInk.recycle()
        doubleBmp.recycle()
        doubleInk.recycle()
    }

    @Test
    @Config(sdk = [26])
    fun api24To28_lightPaperWatercolor_usesHardwareSafeDarkenFallbackWithoutAlphaLoss() {
        val lightPaper = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.API24_DARKEN_FALLBACK,
            StrokeRenderer.resolveWatercolorBlendMode(lightPaper)
        )

        val w = 240
        val h = 240
        val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val inkCanvas = Canvas(inkBmp)
        val yellow = horizontalStroke("wc_y26", BrushTool.WATERCOLOR, 0xFFFFDC1AL, yNorm = 0.5f, baseSize = 68f, pressure = 0.9f)
        val blue = verticalStroke("wc_b26", BrushTool.WATERCOLOR, 0xFF1A7AE8L, xNorm = 0.5f, baseSize = 68f, pressure = 0.9f)

        StrokeRenderer.renderStroke(inkCanvas, yellow, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(inkCanvas, blue, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = false, paperBaseColorArgb = lightPaper)

        val centerInk = inkBmp.getPixel(w / 2, h / 2)
        assertTrue("API 26 transparent ink bitmap must retain visible watercolor alpha (${Color.alpha(centerInk)})", Color.alpha(centerInk) > 80)

        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        PaperRenderer.drawPaperBackground(outCanvas, w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = false)
        outCanvas.drawBitmap(inkBmp, 0f, 0f, null)

        val overlapPx = outBmp.getPixel(w / 2, h / 2)
        assertTrue(
            "API 26 fallback yellow+blue overlap should remain green-dominant (R=${Color.red(overlapPx)}, G=${Color.green(overlapPx)}, B=${Color.blue(overlapPx)})",
            Color.green(overlapPx) > Color.red(overlapPx) + 8 && Color.green(overlapPx) > Color.blue(overlapPx) + 8
        )

        inkBmp.recycle()
        outBmp.recycle()
    }

    @Test
    fun darkPaper_lightWatercolor_fallsBackToReadableSrcOverWithoutSwallowingColor() {
        val darkPaper = 0xFF1E2430.toInt()
        assertTrue(PaperRenderer.isDarkColor(darkPaper))
        assertEquals(
            StrokeRenderer.WatercolorBlendMode.DARK_PAPER_SRC_OVER,
            StrokeRenderer.resolveWatercolorBlendMode(darkPaper)
        )

        val w = 240
        val h = 240
        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        PaperRenderer.drawPaperBackground(
            outCanvas,
            w.toFloat(),
            h.toFloat(),
            PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            customTintArgb = 0xFF1E2430L
        )
        val paperLuma = luminance(outBmp.getPixel(10, 10))

        val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val lightYellow = horizontalStroke("wc_dark_yellow", BrushTool.WATERCOLOR, 0xFFFFE866L, yNorm = 0.5f, baseSize = 68f, pressure = 0.9f)
        StrokeRenderer.renderStroke(
            Canvas(inkBmp),
            lightYellow,
            w.toFloat(),
            h.toFloat(),
            inkBmp,
            paperGrainEnabled = false,
            paperBaseColorArgb = darkPaper
        )
        outCanvas.drawBitmap(inkBmp, 0f, 0f, null)

        val strokePx = outBmp.getPixel(w / 2, h / 2)
        val strokeLuma = luminance(strokePx)
        assertTrue(
            "Light watercolor on dark paper ($strokeLuma) must remain clearly brighter than dark paper ($paperLuma)",
            strokeLuma > paperLuma + 28f
        )

        inkBmp.recycle()
        outBmp.recycle()
    }

    @Test
    fun opaqueMediaIsolation_whiteHighlightAndEraser_unaffectedByWatercolorMultiply() {
        val lightPaper = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        val w = 240
        val h = 240
        val inkBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val inkCanvas = Canvas(inkBmp)

        val darkWash = horizontalStroke("wc_dark_wash", BrushTool.WATERCOLOR, 0xFF1C3A70L, yNorm = 0.5f, baseSize = 80f, pressure = 0.95f)
        val whiteHighlight = horizontalStroke("pen_white", BrushTool.FOUNTAIN_PEN, 0xFFFFFFFFL, yNorm = 0.5f, baseSize = 18f, pressure = 0.9f)
        val eraser = verticalStroke("eraser_cut", BrushTool.ERASER, 0xFF000000L, xNorm = 0.30f, baseSize = 36f, pressure = 0.9f)

        StrokeRenderer.renderStroke(inkCanvas, darkWash, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = true, paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(inkCanvas, whiteHighlight, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = true, paperBaseColorArgb = lightPaper)
        StrokeRenderer.renderStroke(inkCanvas, eraser, w.toFloat(), h.toFloat(), inkBmp, paperGrainEnabled = true, paperBaseColorArgb = lightPaper)

        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        PaperRenderer.drawPaperBackground(outCanvas, w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = false)
        outCanvas.drawBitmap(inkBmp, 0f, 0f, null)

        // Opaque white fountain pen highlight over dark watercolor must remain pure bright white
        val highlightPx = outBmp.getPixel(w / 2, h / 2)
        assertTrue(
            "White fountain pen highlight must remain opaque white (R=${Color.red(highlightPx)}, G=${Color.green(highlightPx)}, B=${Color.blue(highlightPx)})",
            Color.red(highlightPx) >= 245 && Color.green(highlightPx) >= 245 && Color.blue(highlightPx) >= 245
        )

        // Eraser must clear ink completely without affecting paper (allow <= 2 alpha for soft-eraser blur tail)
        val erasedInkPx = inkBmp.getPixel((w * 0.30f).toInt(), h / 2)
        assertTrue("Eraser must clear watercolor and pen ink cleanly (alpha=${Color.alpha(erasedInkPx)})", Color.alpha(erasedInkPx) <= 2)

        inkBmp.recycle()
        outBmp.recycle()
    }

    @Test
    fun paperGrainEnabledToggle_synchronizesPaperPencilAndWatercolor_dryAndLive() {
        val w = 240
        val h = 240

        // 1. Paper surface grain toggle
        val paperOff = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paperOn = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        PaperRenderer.drawPaperBackground(Canvas(paperOff), w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = false)
        PaperRenderer.drawPaperBackground(Canvas(paperOn), w.toFloat(), h.toFloat(), PaperTemplate.PURE_WHITE, grainEnabled = true)

        val baseColor = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        var offDiffCount = 0
        var onDiffCount = 0
        for (y in 20 until 120) {
            for (x in 20 until 120) {
                if (paperOff.getPixel(x, y) != baseColor) offDiffCount++
                if (paperOn.getPixel(x, y) != baseColor) onDiffCount++
            }
        }
        assertEquals("Paper grain OFF must produce uniform base color", 0, offDiffCount)
        assertTrue("Paper grain ON must produce cold-press surface modulation", onDiffCount > 1000)

        // 2. Pencil & Watercolor shader attachment respects paperGrainEnabled in both dry renderStroke & LiveStrokeSession
        fun countBitmapShaderDraws(tool: BrushTool, grainEnabled: Boolean, live: Boolean): Int {
            val backing = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            var shaderDraws = 0
            val recordingCanvas = object : Canvas(backing) {
                override fun drawPath(path: Path, paint: Paint) {
                    if (paint.shader is BitmapShader) shaderDraws++
                    super.drawPath(path, paint)
                }

                override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
                    if (paint.shader is BitmapShader) shaderDraws++
                    super.drawCircle(cx, cy, radius, paint)
                }

                override fun drawOval(oval: RectF, paint: Paint) {
                    if (paint.shader is BitmapShader) shaderDraws++
                    super.drawOval(oval, paint)
                }
            }
            val stroke = horizontalStroke("grain_${tool.name}_$grainEnabled", tool, 0xFF264E78L)
            if (live) {
                val session = StrokeRenderer.LiveStrokeSession()
                session.begin(
                    tool = tool,
                    colorArgb = stroke.colorArgb,
                    baseSize = stroke.baseSize,
                    opacity = stroke.opacity,
                    isSmartShape = false,
                    width = w.toFloat(),
                    height = h.toFloat(),
                    paperGrainEnabled = grainEnabled
                )
                session.appendPoints(recordingCanvas, stroke.points, includeTail = true)
            } else {
                StrokeRenderer.renderStroke(
                    recordingCanvas,
                    stroke,
                    w.toFloat(),
                    h.toFloat(),
                    paperGrainEnabled = grainEnabled
                )
            }
            backing.recycle()
            return shaderDraws
        }

        for (tool in listOf(BrushTool.PENCIL, BrushTool.WATERCOLOR)) {
            assertTrue("Dry $tool with grain=true must bind cold-press grain shader", countBitmapShaderDraws(tool, true, live = false) > 0)
            assertEquals("Dry $tool with grain=false must disable cold-press grain shader", 0, countBitmapShaderDraws(tool, false, live = false))
            assertTrue("Live $tool with grain=true must bind cold-press grain shader", countBitmapShaderDraws(tool, true, live = true) > 0)
            assertEquals("Live $tool with grain=false must disable cold-press grain shader", 0, countBitmapShaderDraws(tool, false, live = true))
        }

        paperOff.recycle()
        paperOn.recycle()
    }

    @Test
    fun drawingSurfaceViewAndExportEngine_renderParity_acrossLightDarkAndGrainStates() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 320
        val h = 400
        val strokes = listOf(
            horizontalStroke("wc_y", BrushTool.WATERCOLOR, 0xFFFFDC1AL, yNorm = 0.45f, baseSize = 68f, pressure = 0.85f),
            verticalStroke("wc_b", BrushTool.WATERCOLOR, 0xFF1A7AE8L, xNorm = 0.50f, baseSize = 68f, pressure = 0.85f),
            horizontalStroke("pencil_1", BrushTool.PENCIL, 0xFF222222L, yNorm = 0.72f, baseSize = 14f, pressure = 0.8f),
            horizontalStroke("pen_white", BrushTool.FOUNTAIN_PEN, 0xFFFFFFFFL, yNorm = 0.45f, baseSize = 12f, pressure = 0.9f)
        )
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, w, h)

        val viewBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val viewCanvas = Canvas(viewBmp)

        data class Case(val label: String, val grain: Boolean, val customTint: Long?)
        val cases = listOf(
            Case("light_grain_on", grain = true, customTint = null),
            Case("light_grain_off", grain = false, customTint = null),
            Case("dark_grain_on", grain = true, customTint = 0xFF1E2430L)
        )

        var prevDryInkHash = 0
        try {
            for (c in cases) {
                view.updateState(
                    strokes = strokes,
                    template = PaperTemplate.CREAM_JOURNAL,
                    grainEnabled = c.grain,
                    spreadGutter = false,
                    pageBackgroundArgb = c.customTint,
                    tool = BrushTool.WATERCOLOR,
                    colorArgb = 0xFF1A7AE8L,
                    eraserSoftness = EraserSoftness.SOFT,
                    palmRejection = false,
                    rewindEnabled = true,
                    smartShape = false,
                    barrelEraser = true,
                    preset = StylusPreset.STANDARD,
                    selectedLassoIds = emptySet(),
                    eyedropperActive = false
                )
                viewBmp.eraseColor(Color.TRANSPARENT)
                view.draw(viewCanvas)

                val exportBmp = ExportEngine.renderPageToBitmap(
                    context = context,
                    content = PageContent(strokes = strokes, pageBackgroundArgb = c.customTint),
                    template = PaperTemplate.CREAM_JOURNAL,
                    grainEnabled = c.grain,
                    transparentBackground = false,
                    width = w,
                    height = h
                )

                val viewPixels = IntArray(w * h)
                val exportPixels = IntArray(w * h)
                viewBmp.getPixels(viewPixels, 0, w, 0, 0, w, h)
                exportBmp.getPixels(exportPixels, 0, w, 0, 0, w, h)

                var maxChannelDiff = 0
                for (i in viewPixels.indices) {
                    val vp = viewPixels[i]
                    val ep = exportPixels[i]
                    val d = maxOf(
                        abs(Color.red(vp) - Color.red(ep)),
                        abs(Color.green(vp) - Color.green(ep)),
                        abs(Color.blue(vp) - Color.blue(ep)),
                        abs(Color.alpha(vp) - Color.alpha(ep))
                    )
                    if (d > maxChannelDiff) maxChannelDiff = d
                }
                assertTrue(
                    "Canvas view and ExportEngine must match 1:1 for ${c.label} (maxChannelDiff=$maxChannelDiff)",
                    maxChannelDiff <= 1
                )

                // Verify active dry-ink cache actually rebuilt when switching grain / dark mode
                val viewHash = viewPixels.contentHashCode()
                if (prevDryInkHash != 0) {
                    assertFalse(
                        "Rendered dry-ink output must rebuild when switching to ${c.label}",
                        viewHash == prevDryInkHash
                    )
                }
                prevDryInkHash = viewHash
                if (c.customTint != null) {
                    assertTrue(
                        "Switching to dark paper (${c.label}) must lazily sync dryInkBitmap",
                        view.isDryInkBitmapSyncedWithStrokesForTest
                    )
                } else {
                    assertFalse(
                        "Light optical paper (${c.label}) must skip redundant dryInkBitmap rasterization",
                        view.isDryInkBitmapSyncedWithStrokesForTest
                    )
                }

                exportBmp.recycle()
            }
        } finally {
            val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detachMethod.isAccessible = true
            detachMethod.invoke(view)
            viewBmp.recycle()
        }
    }

    @Test
    fun optionalVisualComparisonPreviewExport() {
        if (System.getProperty("paper.generatePreview") != "true") return
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tileW = 360
        val tileH = 360
        val pad = 20
        val headerH = 44
        val cols = 2
        val rows = 2
        val outW = cols * tileW + (cols + 1) * pad
        val outH = rows * (tileH + headerH) + (rows + 1) * pad

        val sheet = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(242, 240, 236))

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(38, 36, 34)
            textSize = 20f
            isFakeBoldText = true
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(198, 192, 184)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        val lightStrokes = listOf(
            horizontalStroke("p_y", BrushTool.WATERCOLOR, 0xFFFFDC1AL, yNorm = 0.42f, baseSize = 86f, pressure = 0.88f),
            verticalStroke("p_b", BrushTool.WATERCOLOR, 0xFF1A7AE8L, xNorm = 0.46f, baseSize = 86f, pressure = 0.88f),
            horizontalStroke("p_r", BrushTool.WATERCOLOR, 0xFFE63946L, yNorm = 0.62f, baseSize = 72f, pressure = 0.85f),
            horizontalStroke("p_pen", BrushTool.FOUNTAIN_PEN, 0xFFFFFFFFL, yNorm = 0.42f, baseSize = 11f, pressure = 0.85f),
            horizontalStroke("p_pencil", BrushTool.PENCIL, 0xFF2B2825L, yNorm = 0.82f, baseSize = 18f, pressure = 0.82f)
        )
        val darkStrokes = listOf(
            horizontalStroke("d_y", BrushTool.WATERCOLOR, 0xFFFFE866L, yNorm = 0.42f, baseSize = 86f, pressure = 0.88f),
            verticalStroke("d_c", BrushTool.WATERCOLOR, 0xFF56CCF2L, xNorm = 0.48f, baseSize = 86f, pressure = 0.88f),
            horizontalStroke("d_pen", BrushTool.FOUNTAIN_PEN, 0xFFFFFFFFL, yNorm = 0.42f, baseSize = 11f, pressure = 0.85f),
            horizontalStroke("d_pencil", BrushTool.PENCIL, 0xFFEAE6DFL, yNorm = 0.82f, baseSize = 18f, pressure = 0.82f)
        )

        data class Panel(val title: String, val bitmap: Bitmap)
        val panels = listOf(
            Panel(
                "1. Light Paper + Grain ON (Multiply)",
                ExportEngine.renderPageToBitmap(context, PageContent(strokes = lightStrokes), PaperTemplate.CREAM_JOURNAL, grainEnabled = true, width = tileW, height = tileH)
            ),
            Panel(
                "2. Light Paper + Grain OFF (Smooth)",
                ExportEngine.renderPageToBitmap(context, PageContent(strokes = lightStrokes), PaperTemplate.CREAM_JOURNAL, grainEnabled = false, width = tileW, height = tileH)
            ),
            Panel(
                "3. Dark Paper + Grain ON (Fallback)",
                ExportEngine.renderPageToBitmap(context, PageContent(strokes = darkStrokes, pageBackgroundArgb = 0xFF1E2430L), PaperTemplate.PURE_WHITE, grainEnabled = true, width = tileW, height = tileH)
            ),
            Panel(
                "4. Dark Paper + Grain OFF (Smooth)",
                ExportEngine.renderPageToBitmap(context, PageContent(strokes = darkStrokes, pageBackgroundArgb = 0xFF1E2430L), PaperTemplate.PURE_WHITE, grainEnabled = false, width = tileW, height = tileH)
            )
        )

        panels.forEachIndexed { idx, panel ->
            val col = idx % cols
            val row = idx / cols
            val left = pad + col * (tileW + pad)
            val top = pad + row * (tileH + headerH + pad)
            canvas.drawText(panel.title, left.toFloat(), top + 28f, labelPaint)
            canvas.drawBitmap(panel.bitmap, left.toFloat(), (top + headerH).toFloat(), null)
            canvas.drawRect(left.toFloat(), (top + headerH).toFloat(), (left + tileW).toFloat(), (top + headerH + tileH).toFloat(), borderPaint)
            panel.bitmap.recycle()
        }

        val outFile = java.io.File("/tmp/watercolor_multiply_paper_grain_preview.png")
        java.io.FileOutputStream(outFile).use { fos ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        sheet.recycle()
    }
}
