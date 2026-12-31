package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.canvas.CanvasZoomMath
import com.example.ui.canvas.DrawingSurfaceView
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatercolorVelocityBucketsAndWetBuildupTest {

    private fun renderDryWatercolor(
        points: List<StrokePoint>,
        width: Int,
        height: Int,
        colorArgb: Long = 0xFF1F6FB2L,
        baseSize: Float = 44f,
        opacity: Float = 1f,
        paperGrainEnabled: Boolean = false,
        paperBaseColorArgb: Int? = null,
        bgColor: Int = Color.TRANSPARENT
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (bgColor != Color.TRANSPARENT) {
            bmp.eraseColor(bgColor)
        }
        StrokeRenderer.renderStroke(
            canvas = Canvas(bmp),
            stroke = CanvasStroke(
                id = "wc_dry_test",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = colorArgb,
                baseSize = baseSize,
                opacity = opacity,
                points = points
            ),
            width = width.toFloat(),
            height = height.toFloat(),
            paperGrainEnabled = paperGrainEnabled,
            paperBaseColorArgb = paperBaseColorArgb
        )
        return bmp
    }

    private fun renderLiveWatercolor(
        points: List<StrokePoint>,
        width: Int,
        height: Int,
        colorArgb: Long = 0xFF1F6FB2L,
        baseSize: Float = 44f,
        opacity: Float = 1f,
        paperGrainEnabled: Boolean = false,
        paperBaseColorArgb: Int? = null,
        bgColor: Int = Color.TRANSPARENT
    ): Bitmap {
        val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.WATERCOLOR,
            colorArgb = colorArgb,
            baseSize = baseSize,
            opacity = opacity,
            isSmartShape = false,
            width = width.toFloat(),
            height = height.toFloat(),
            paperGrainEnabled = paperGrainEnabled,
            paperBaseColorArgb = paperBaseColorArgb
        )
        val active = ArrayList<StrokePoint>(points.size)
        for (pt in points) {
            active.add(pt)
            session.appendPoints(wetCanvas, active, includeTail = false)
        }
        val outBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (bgColor != Color.TRANSPARENT) {
            outBmp.eraseColor(bgColor)
        }
        session.compositeWetInkAndTail(
            canvas = Canvas(outBmp),
            wetBitmap = wetBmp,
            wetHasContent = true,
            rawPoints = active,
            viewWidth = width.toFloat(),
            viewHeight = height.toFloat(),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            destRect = RectF(),
            includeTailPreview = true
        )
        wetBmp.recycle()
        return outBmp
    }

    private fun averageAlphaInRegion(bmp: Bitmap, xStart: Int, xEnd: Int, yCenter: Int, halfBand: Int = 3): Double {
        var sum = 0L
        var count = 0
        for (y in (yCenter - halfBand)..(yCenter + halfBand)) {
            for (x in xStart..xEnd) {
                sum += Color.alpha(bmp.getPixel(x, y))
                count++
            }
        }
        return sum.toDouble() / count.coerceAtLeast(1)
    }

    private fun luminance(argb: Int): Double =
        0.2126 * Color.red(argb) + 0.7152 * Color.green(argb) + 0.0722 * Color.blue(argb)

    private fun maxChannelDiff(a: Int, b: Int): Int = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b))
    )

    @Test
    fun velocityCurve_constantPressure1_slowIsSignificantlyDenserThanFastAndMissingTimestampsFallback() {
        val w = 480
        val h = 180
        val cy = h / 2

        // 1. Analytical monotonicity of shared concentration curve under constant pressure = 1.0f
        val cSlow = StrokeRenderer.computeWatercolorSegmentConcentration(speed = 0.20f, pressure = 1.0f)
        val cMed = StrokeRenderer.computeWatercolorSegmentConcentration(speed = 1.40f, pressure = 1.0f)
        val cFast = StrokeRenderer.computeWatercolorSegmentConcentration(speed = 5.50f, pressure = 1.0f)
        assertTrue("Expected slow concentration ($cSlow) > medium ($cMed) > fast ($cFast)", cSlow > cMed + 0.15f && cMed > cFast + 0.15f)
        assertTrue(
            "Expected slow bucket > fast bucket",
            StrokeRenderer.quantizeWatercolorConcentrationBucket(cSlow) >
                StrokeRenderer.quantizeWatercolorConcentrationBucket(cFast) + 2
        )

        // Missing or identical timestamps safely fall back to WC_DEFAULT_FALLBACK_SPEED
        val pNoTs0 = StrokePoint(0.2f, 0.5f, pressure = 1.0f, timestamp = 0L)
        val pNoTs1 = StrokePoint(0.4f, 0.5f, pressure = 1.0f, timestamp = 0L)
        val pSameTs0 = StrokePoint(0.2f, 0.5f, pressure = 1.0f, timestamp = 5000L)
        val pSameTs1 = StrokePoint(0.4f, 0.5f, pressure = 1.0f, timestamp = 5000L)
        assertEquals(
            StrokeRenderer.WC_DEFAULT_FALLBACK_SPEED,
            StrokeRenderer.computeWatercolorSegmentSpeed(pNoTs0, pNoTs1, distPx = 96f, scale = 0.48f),
            1e-4f
        )
        assertEquals(
            StrokeRenderer.WC_DEFAULT_FALLBACK_SPEED,
            StrokeRenderer.computeWatercolorSegmentSpeed(pSameTs0, pSameTs1, distPx = 96f, scale = 0.48f),
            1e-4f
        )

        // 2. Render slow vs medium vs fast strokes at constant pressure = 1.0f (both dry and live wet)
        fun makeHorizontalPoints(dtMs: Long, steps: Int = 24): List<StrokePoint> = List(steps) { i ->
            val t = i.toFloat() / (steps - 1).toFloat()
            StrokePoint(
                x = 0.10f + t * 0.80f,
                y = 0.50f,
                pressure = 1.0f,
                timestamp = 1000L + i * dtMs
            )
        }
        // dist/scale per step = (0.80 / 23) * 1000 = 34.78
        // Slow: dt = 120ms -> speed ≈ 0.29; Med: dt = 28ms -> speed ≈ 1.24; Fast: dt = 6ms -> speed ≈ 5.80
        val slowPts = makeHorizontalPoints(dtMs = 120L)
        val medPts = makeHorizontalPoints(dtMs = 28L)
        val fastPts = makeHorizontalPoints(dtMs = 6L)

        val slowDry = renderDryWatercolor(slowPts, w, h)
        val medDry = renderDryWatercolor(medPts, w, h)
        val fastDry = renderDryWatercolor(fastPts, w, h)

        val slowLive = renderLiveWatercolor(slowPts, w, h)
        val medLive = renderLiveWatercolor(medPts, w, h)
        val fastLive = renderLiveWatercolor(fastPts, w, h)

        val slowDryAlpha = averageAlphaInRegion(slowDry, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)
        val medDryAlpha = averageAlphaInRegion(medDry, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)
        val fastDryAlpha = averageAlphaInRegion(fastDry, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)

        val slowLiveAlpha = averageAlphaInRegion(slowLive, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)
        val medLiveAlpha = averageAlphaInRegion(medLive, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)
        val fastLiveAlpha = averageAlphaInRegion(fastLive, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)

        assertTrue(
            "Dry watercolor must show strict monotonic slow > med > fast opacity at pressure=1.0 (slow=$slowDryAlpha, med=$medDryAlpha, fast=$fastDryAlpha)",
            slowDryAlpha > medDryAlpha + 12.0 && medDryAlpha > fastDryAlpha + 12.0 && slowDryAlpha > fastDryAlpha * 1.65
        )
        assertTrue(
            "Live watercolor must show strict monotonic slow > med > fast opacity at pressure=1.0 (slow=$slowLiveAlpha, med=$medLiveAlpha, fast=$fastLiveAlpha)",
            slowLiveAlpha > medLiveAlpha + 12.0 && medLiveAlpha > fastLiveAlpha + 12.0 && slowLiveAlpha > fastLiveAlpha * 1.65
        )
        assertTrue(
            "Slow live ($slowLiveAlpha) and dry ($slowDryAlpha) must closely match",
            abs(slowLiveAlpha - slowDryAlpha) <= 8.0
        )
        assertTrue(
            "Fast live ($fastLiveAlpha) and dry ($fastDryAlpha) must closely match",
            abs(fastLiveAlpha - fastDryAlpha) <= 8.0
        )

        // 3. Single continuous stroke transitioning from fast sweep -> slow paint has smooth transition (no harsh step or dark knot)
        val rampPts = ArrayList<StrokePoint>(32)
        var ts = 1000L
        for (i in 0 until 32) {
            val t = i / 31f
            val dt = if (i == 0) 0L else (6L + (t * t * 130f).toLong())
            ts += dt
            rampPts.add(StrokePoint(x = 0.08f + t * 0.84f, y = 0.50f, pressure = 1.0f, timestamp = ts))
        }
        val rampDry = renderDryWatercolor(rampPts, w, h)
        val fastZoneAlpha = averageAlphaInRegion(rampDry, (w * 0.14f).toInt(), (w * 0.24f).toInt(), cy)
        val slowZoneAlpha = averageAlphaInRegion(rampDry, (w * 0.76f).toInt(), (w * 0.86f).toInt(), cy)
        assertTrue(
            "Within one stroke, slow end ($slowZoneAlpha) must be much denser than fast start ($fastZoneAlpha)",
            slowZoneAlpha > fastZoneAlpha + 30.0
        )
        // Check no abrupt single-pixel cliff > 14 alpha along the centerline transition
        var maxAdjacentDelta = 0
        for (x in (w * 0.15f).toInt() until (w * 0.85f).toInt()) {
            val a0 = Color.alpha(rampDry.getPixel(x, cy))
            val a1 = Color.alpha(rampDry.getPixel(x + 1, cy))
            val d = abs(a1 - a0)
            if (d > maxAdjacentDelta) maxAdjacentDelta = d
        }
        assertTrue("Expected smooth transition without stair-step hard edge (maxAdjacentDelta=$maxAdjacentDelta)", maxAdjacentDelta <= 12)

        // Historical stroke with timestamp = 0 renders cleanly at medium concentration
        val legacyPts = List(16) { i ->
            StrokePoint(x = 0.15f + (i / 15f) * 0.70f, y = 0.50f, pressure = 1.0f, timestamp = 0L)
        }
        val legacyDry = renderDryWatercolor(legacyPts, w, h)
        val legacyAlpha = averageAlphaInRegion(legacyDry, (w * 0.30f).toInt(), (w * 0.70f).toInt(), cy)
        assertTrue(
            "Historical stroke without timestamps ($legacyAlpha) should fall back smoothly between fast ($fastDryAlpha) and slow ($slowDryAlpha)",
            legacyAlpha > fastDryAlpha + 8.0 && legacyAlpha <= slowDryAlpha + 6.0
        )

        slowDry.recycle(); medDry.recycle(); fastDry.recycle()
        slowLive.recycle(); medLive.recycle(); fastLive.recycle()
        rampDry.recycle(); legacyDry.recycle()
    }

    @Test
    fun singleStrokeBackAndForth_2To3Passes_buildsUpNaturallyWithAsymptoticCapAndNoInnerEdgeRing() {
        val w = 440
        val h = 220
        val cy = h / 2

        fun buildBackAndForthStroke(passCount: Int): List<StrokePoint> {
            val pts = ArrayList<StrokePoint>()
            var ts = 1000L
            val stepsPerPass = 18
            for (p in 0 until passCount) {
                val forward = (p % 2 == 0)
                val startStep = if (p == 0) 0 else 1
                for (s in startStep..stepsPerPass) {
                    val frac = s.toFloat() / stepsPerPass.toFloat()
                    val x = if (forward) 0.15f + frac * 0.70f else 0.85f - frac * 0.70f
                    pts.add(StrokePoint(x = x, y = 0.50f, pressure = 0.85f, timestamp = ts))
                    ts += 24L
                }
            }
            return pts
        }

        val pts1 = buildBackAndForthStroke(1)
        val pts2 = buildBackAndForthStroke(2)
        val pts3 = buildBackAndForthStroke(3)
        val pts6 = buildBackAndForthStroke(6)

        val dry1 = renderDryWatercolor(pts1, w, h, baseSize = 52f)
        val dry2 = renderDryWatercolor(pts2, w, h, baseSize = 52f)
        val dry3 = renderDryWatercolor(pts3, w, h, baseSize = 52f)
        val dry6 = renderDryWatercolor(pts6, w, h, baseSize = 52f)
        val live3 = renderLiveWatercolor(pts3, w, h, baseSize = 52f)

        val a1 = averageAlphaInRegion(dry1, (w * 0.35f).toInt(), (w * 0.65f).toInt(), cy)
        val a2 = averageAlphaInRegion(dry2, (w * 0.35f).toInt(), (w * 0.65f).toInt(), cy)
        val a3 = averageAlphaInRegion(dry3, (w * 0.35f).toInt(), (w * 0.65f).toInt(), cy)
        val a6 = averageAlphaInRegion(dry6, (w * 0.35f).toInt(), (w * 0.65f).toInt(), cy)
        val liveA3 = averageAlphaInRegion(live3, (w * 0.35f).toInt(), (w * 0.65f).toInt(), cy)

        assertTrue("2-pass overlap ($a2) must deepen visibly over 1-pass ($a1)", a2 > a1 + 14.0)
        assertTrue("3-pass overlap ($a3) must deepen further over 2-pass ($a2)", a3 > a2 + 8.0)
        assertTrue(
            "6-pass scrubbing ($a6) must remain asymptotically capped without mud/blackout (a6 < 205)",
            a6 < 205.0 && abs(a6 - a3) < 28.0
        )
        assertTrue(
            "Live 3-pass wet buildup ($liveA3) must match dry 3-pass buildup ($a3)",
            abs(liveA3 - a3) <= 10.0
        )

        // Check no internal dark capillary edge ring inside the overlapping core on light paper
        val paperColor = Color.rgb(248, 244, 234)
        val paper3 = renderDryWatercolor(pts3, w, h, baseSize = 60f, paperBaseColorArgb = paperColor, bgColor = paperColor)
        val centerLuma = luminance(paper3.getPixel(w / 2, cy))
        var minInteriorLuma = Double.MAX_VALUE
        for (dy in -6..6) {
            val l = luminance(paper3.getPixel(w / 2, cy + dy))
            if (l < minInteriorLuma) minInteriorLuma = l
        }
        assertTrue(
            "Overlap core interior must stay uniform with no dark internal capillary ring (center=$centerLuma, minInterior=$minInteriorLuma)",
            centerLuma - minInteriorLuma < 8.0
        )

        dry1.recycle(); dry2.recycle(); dry3.recycle(); dry6.recycle(); live3.recycle(); paper3.recycle()
    }

    @Test
    fun lightAndDarkPaper_dryWetAndLoupeParityWithVelocityBuckets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val w = 360
        val h = 360
        val papers = listOf(
            "light" to 0xFFF4ECDBL,
            "dark" to 0xFF1A202CL
        )
        val wcColor = 0xFF2B8CE6L

        for ((label, paperArgb) in papers) {
            val surface = DrawingSurfaceView(context)
            surface.layout(0, 0, w, h)
            var committed: CanvasStroke? = null
            surface.onStrokeCompleted = { s -> committed = s }
            surface.updateState(
                strokes = emptyList(),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                spreadGutter = false,
                pageBackgroundArgb = paperArgb,
                tool = BrushTool.WATERCOLOR,
                colorArgb = wcColor,
                eraserSoftness = EraserSoftness.HARD,
                palmRejection = false,
                rewindEnabled = true,
                smartShape = false,
                barrelEraser = true,
                preset = StylusPreset.STANDARD,
                selectedLassoIds = emptySet(),
                eyedropperActive = false
            )

            val wetFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val dryFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val loupeWetFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val loupeDryFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                // Draw a slow stroke with loupe active to verify live HD loupe vs dry HD loupe and wet vs dry parity
                surface.setLoupeStateForTest(
                    CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 2.5f)
                )
                val t0 = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, w * 0.20f, h * 0.50f, 0)
                surface.onTouchEvent(down)
                down.recycle()
                var t = t0
                for (i in 1..14) {
                    t += 48L // slow rich watercolor stroke
                    val x = w * (0.20f + 0.60f * (i / 14f))
                    val move = MotionEvent.obtain(t0, t, MotionEvent.ACTION_MOVE, x, h * 0.50f, 0)
                    surface.onTouchEvent(move)
                    move.recycle()
                }
                surface.draw(Canvas(loupeWetFrame))

                surface.setLoupeStateForTest(CanvasZoomMath.LoupeState(active = false))
                surface.draw(Canvas(wetFrame))

                val up = MotionEvent.obtain(t0, t + 48L, MotionEvent.ACTION_UP, w * 0.80f, h * 0.50f, 0)
                surface.onTouchEvent(up)
                up.recycle()

                val stroke = committed
                assertNotNull("Expected committed stroke on $label paper", stroke)

                surface.updateState(
                    strokes = listOf(stroke!!),
                    template = PaperTemplate.PURE_WHITE,
                    grainEnabled = false,
                    spreadGutter = false,
                    pageBackgroundArgb = paperArgb,
                    tool = BrushTool.WATERCOLOR,
                    colorArgb = wcColor,
                    eraserSoftness = EraserSoftness.HARD,
                    palmRejection = false,
                    rewindEnabled = true,
                    smartShape = false,
                    barrelEraser = true,
                    preset = StylusPreset.STANDARD,
                    selectedLassoIds = emptySet(),
                    eyedropperActive = false
                )
                surface.draw(Canvas(dryFrame))

                surface.setLoupeStateForTest(
                    CanvasZoomMath.LoupeState(active = true, centerXNorm = 0.50f, centerYNorm = 0.50f, magnification = 2.5f)
                )
                surface.draw(Canvas(loupeDryFrame))

                val sx = w / 2 + 12
                val sy = h / 2
                val wetPx = wetFrame.getPixel(sx, sy)
                val dryPx = dryFrame.getPixel(sx, sy)
                val loupeWetPx = loupeWetFrame.getPixel(sx, sy)
                val loupeDryPx = loupeDryFrame.getPixel(sx, sy)
                val bgInt = paperArgb.toInt()

                if (label == "light") {
                    assertTrue("Light paper blue wash must darken red channel (dryR=${Color.red(dryPx)})", Color.red(dryPx) < Color.red(bgInt) - 45)
                } else {
                    assertTrue("Dark paper blue wash must remain luminous & visible (dryB=${Color.blue(dryPx)}, bgB=${Color.blue(bgInt)})", Color.blue(dryPx) > Color.blue(bgInt) + 45)
                }

                assertTrue(
                    "Main canvas wet vs dry parity on $label paper (diff=${maxChannelDiff(wetPx, dryPx)})",
                    maxChannelDiff(wetPx, dryPx) <= 14
                )
                assertTrue(
                    "HD Loupe wet vs dry parity on $label paper (diff=${maxChannelDiff(loupeWetPx, loupeDryPx)})",
                    maxChannelDiff(loupeWetPx, loupeDryPx) <= 16
                )
            } finally {
                val detach = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
                detach.isAccessible = true
                detach.invoke(surface)
                wetFrame.recycle()
                dryFrame.recycle()
                loupeWetFrame.recycle()
                loupeDryFrame.recycle()
            }
        }
    }

    @Test
    fun optionalWatercolorVelocityBuildupVisualSheet() {
        if (System.getProperty("paper.generatePreview") != "true" &&
            System.getenv("PAPER_GENERATE_PREVIEW") != "true"
        ) return
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tileW = 460
        val tileH = 300
        val pad = 24
        val headerH = 42
        val cols = 2
        val rows = 2
        val outW = cols * tileW + (cols + 1) * pad
        val outH = rows * (tileH + headerH) + (rows + 1) * pad

        val sheet = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(245, 242, 236))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(32, 30, 28)
            textSize = 18f
            isFakeBoldText = true
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(188, 182, 174)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        fun makeSweep(id: String, y: Float, dtMs: Long, color: Long = 0xFF1F6FB2L): CanvasStroke {
            val steps = 24
            return CanvasStroke(
                id = id,
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = color,
                baseSize = 54f,
                points = List(steps) { i ->
                    StrokePoint(0.10f + (i / (steps - 1f)) * 0.80f, y, pressure = 1.0f, timestamp = 1000L + i * dtMs)
                }
            )
        }

        // Panel 1: Fast -> Medium -> Slow + Single-Stroke Fast-to-Slow Gradient (Constant Pressure 1.0)
        val rampPts = ArrayList<StrokePoint>(34)
        var ts = 1000L
        for (i in 0 until 34) {
            val t = i / 33f
            if (i > 0) ts += (6L + (t * t * 130f).toLong())
            rampPts.add(StrokePoint(0.10f + t * 0.80f, 0.78f, pressure = 1.0f, timestamp = ts))
        }
        val panel1 = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(
                strokes = listOf(
                    makeSweep("fast", 0.20f, 6L),
                    makeSweep("med", 0.39f, 28L),
                    makeSweep("slow", 0.58f, 120L),
                    CanvasStroke("ramp", BrushTool.WATERCOLOR.name, 0xFF1F6FB2L, 54f, points = rampPts)
                ),
                pageBackgroundArgb = 0xFFFBF7EEL
            ),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = true,
            width = tileW,
            height = tileH
        )

        // Panel 2: Single-Stroke Back-and-Forth Wet Buildup (1x vs 2x vs 3x Passes)
        fun makeBackForth(id: String, y: Float, passes: Int, color: Long): CanvasStroke {
            val pts = ArrayList<StrokePoint>()
            var t = 1000L
            for (p in 0 until passes) {
                val fwd = (p % 2 == 0)
                val start = if (p == 0) 0 else 1
                for (s in start..18) {
                    val f = s / 18f
                    val x = if (fwd) 0.14f + f * 0.72f else 0.86f - f * 0.72f
                    pts.add(StrokePoint(x, y, pressure = 0.85f, timestamp = t))
                    t += 26L
                }
            }
            return CanvasStroke(id, BrushTool.WATERCOLOR.name, color, 54f, points = pts)
        }
        val panel2 = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(
                strokes = listOf(
                    makeBackForth("bf1", 0.24f, 1, 0xFFD94A38L),
                    makeBackForth("bf2", 0.50f, 2, 0xFFD94A38L),
                    makeBackForth("bf3", 0.76f, 3, 0xFFD94A38L)
                ),
                pageBackgroundArgb = 0xFFFBF7EEL
            ),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = true,
            width = tileW,
            height = tileH
        )

        // Panel 3: Dark Paper Luminous Velocity Dilution + Wet Buildup
        val panel3 = ExportEngine.renderPageToBitmap(
            context = context,
            content = PageContent(
                strokes = listOf(
                    makeSweep("dark_fast", 0.24f, 6L, 0xFF4FC3F7L),
                    makeSweep("dark_slow", 0.50f, 120L, 0xFF4FC3F7L),
                    makeBackForth("dark_bf3", 0.76f, 3, 0xFFFFB74DL)
                ),
                pageBackgroundArgb = 0xFF1A202CL
            ),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = true,
            width = tileW,
            height = tileH
        )

        // Panel 4: Live Wet+Tail vs Dry Comparison (Top = Live Wet+Tail, Bottom = Dry)
        val panel4 = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
        val p4Canvas = Canvas(panel4)
        val lightPaper = Color.rgb(251, 247, 238)
        p4Canvas.drawColor(lightPaper)
        val liveTopPts = rampPts.map { it.copy(y = 0.34f) }
        val dryBotPts = rampPts.map { it.copy(y = 0.68f) }
        val liveBmp = renderLiveWatercolor(liveTopPts, tileW, tileH, colorArgb = 0xFF2E7D32L, baseSize = 54f, paperGrainEnabled = true, paperBaseColorArgb = lightPaper)
        val dryBmp = renderDryWatercolor(dryBotPts, tileW, tileH, colorArgb = 0xFF2E7D32L, baseSize = 54f, paperGrainEnabled = true, paperBaseColorArgb = lightPaper)
        val compPaint = StrokeRenderer.configureWatercolorCompositePaint(Paint(Paint.ANTI_ALIAS_FLAG), 255, lightPaper)
        p4Canvas.drawBitmap(liveBmp, 0f, 0f, compPaint)
        p4Canvas.drawBitmap(dryBmp, 0f, 0f, compPaint)
        liveBmp.recycle()
        dryBmp.recycle()

        val panels = listOf(
            "1. Velocity Dilution (Fast / Med / Slow / Ramp, p=1.0)" to panel1,
            "2. Single-Stroke Wet Buildup (1x / 2x / 3x Passes)" to panel2,
            "3. Dark Paper (Fast / Slow / 3x Wet Buildup)" to panel3,
            "4. Parity: Live Wet+Tail (Top) vs Dry Ink (Bottom)" to panel4
        )
        panels.forEachIndexed { idx, (title, bmp) ->
            val col = idx % cols
            val row = idx / cols
            val left = pad + col * (tileW + pad)
            val top = pad + row * (tileH + headerH + pad)
            canvas.drawText(title, left.toFloat(), top + 26f, titlePaint)
            canvas.drawBitmap(bmp, left.toFloat(), (top + headerH).toFloat(), null)
            canvas.drawRect(left.toFloat(), (top + headerH).toFloat(), (left + tileW).toFloat(), (top + headerH + tileH).toFloat(), borderPaint)
            bmp.recycle()
        }

        FileOutputStream(File("/tmp/watercolor_velocity_buildup_verification.png")).use { fos ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        sheet.recycle()
    }
}
