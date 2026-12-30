package com.example.engine

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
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
class StrokeRendererWatercolorLiveTailTest {

    private fun renderLiveWithTail(
        points: List<StrokePoint>,
        width: Int,
        height: Int,
        colorArgb: Long = 0xFF1F5E8AL,
        baseSize: Float = 36f,
        opacity: Float = 1f,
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
            height = height.toFloat()
        )
        val active = ArrayList<StrokePoint>(points.size)
        for (pt in points) {
            active.add(pt)
            session.appendPoints(wetCanvas, active, includeTail = false)
        }

        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (bgColor != Color.TRANSPARENT) {
            screenBmp.eraseColor(bgColor)
        }
        val screenCanvas = Canvas(screenBmp)
        session.compositeWetInkAndTail(
            canvas = screenCanvas,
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
        return screenBmp
    }

    private fun renderDry(
        points: List<StrokePoint>,
        width: Int,
        height: Int,
        colorArgb: Long = 0xFF1F5E8AL,
        baseSize: Float = 36f,
        opacity: Float = 1f,
        bgColor: Int = Color.TRANSPARENT
    ): Bitmap {
        val dryBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (bgColor != Color.TRANSPARENT) {
            dryBmp.eraseColor(bgColor)
        }
        StrokeRenderer.renderStroke(
            Canvas(dryBmp),
            CanvasStroke(
                id = "wc_dry_ref",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = colorArgb,
                baseSize = baseSize,
                opacity = opacity,
                points = points
            ),
            width.toFloat(),
            height.toFloat()
        )
        return dryBmp
    }

    private fun luminance(color: Int): Float {
        return 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
    }

    @Test
    fun watercolorLiveTail_straightContinuation_hasNoDarkKnotAtJunctionAndMatchesDryInk() {
        val w = 360
        val h = 180
        val cy = h / 2
        // 12 evenly spaced points across horizontal stroke; tail is from smoothed[10] (p0) to raw[11] (p1).
        val pts = List(12) { i ->
            StrokePoint(
                x = 0.12f + i * 0.065f,
                y = 0.5f,
                pressure = 0.65f,
                timestamp = 1000L + i * 16L
            )
        }

        val liveAlphaBmp = renderLiveWithTail(pts, w, h, bgColor = Color.TRANSPARENT)
        val dryAlphaBmp = renderDry(pts, w, h, bgColor = Color.TRANSPARENT)

        val liveWhiteBmp = renderLiveWithTail(pts, w, h, bgColor = Color.WHITE)
        val dryWhiteBmp = renderDry(pts, w, h, bgColor = Color.WHITE)

        // p0 is at x = 0.12 + 10 * 0.065 = 0.77 -> 277px; interior reference is at x = 0.50 -> 180px
        val p0X = (pts[10].x * w).toInt()
        val p1X = (pts[11].x * w).toInt()
        val refX = (pts[6].x * w).toInt()

        val refLiveAlpha = Color.alpha(liveAlphaBmp.getPixel(refX, cy))
        val refDryAlpha = Color.alpha(dryAlphaBmp.getPixel(refX, cy))
        val p0LiveAlpha = Color.alpha(liveAlphaBmp.getPixel(p0X, cy))
        val p0DryAlpha = Color.alpha(dryAlphaBmp.getPixel(p0X, cy))

        assertTrue("Expected visible reference wet ink alpha ($refLiveAlpha)", refLiveAlpha > 30)
        assertTrue("Expected visible junction wet ink alpha ($p0LiveAlpha)", p0LiveAlpha > 30)

        // Check across the entire junction zone [p0X - 18 .. p1X] for any dark-knot alpha spike
        var maxJunctionLiveAlpha = 0
        var minJunctionLiveAlpha = 255
        var maxDryAlphaInZone = 0
        for (x in (p0X - 18)..p1X) {
            val la = Color.alpha(liveAlphaBmp.getPixel(x, cy))
            val da = Color.alpha(dryAlphaBmp.getPixel(x, cy))
            if (la > maxJunctionLiveAlpha) maxJunctionLiveAlpha = la
            if (la < minJunctionLiveAlpha) minJunctionLiveAlpha = la
            if (da > maxDryAlphaInZone) maxDryAlphaInZone = da
        }

        // No dark-knot spike at p0 or across the junction zone compared to reference segment or dry ink
        assertTrue(
            "Expected no alpha dark-knot at p0 (p0Live=$p0LiveAlpha, refLive=$refLiveAlpha, p0Dry=$p0DryAlpha)",
            p0LiveAlpha <= refLiveAlpha + 8 && abs(p0LiveAlpha - p0DryAlpha) <= 10
        )
        assertTrue(
            "Expected no alpha spike across junction zone (maxLive=$maxJunctionLiveAlpha, maxDry=$maxDryAlphaInZone, refLive=$refLiveAlpha)",
            maxJunctionLiveAlpha <= maxOf(refLiveAlpha, maxDryAlphaInZone) + 10
        )
        // No white gap along the centerline between p0 and p1
        assertTrue(
            "Expected continuous coverage with no white gap across junction (minLive=$minJunctionLiveAlpha, refLive=$refLiveAlpha)",
            minJunctionLiveAlpha >= (refLiveAlpha * 0.72f).toInt()
        )

        // Also check luminance on white paper (a dark knot would make luminance significantly lower than ref/dry)
        val refLiveLuma = luminance(liveWhiteBmp.getPixel(refX, cy))
        val p0LiveLuma = luminance(liveWhiteBmp.getPixel(p0X, cy))
        val p0DryLuma = luminance(dryWhiteBmp.getPixel(p0X, cy))
        assertTrue(
            "Expected p0 luminance ($p0LiveLuma) to match reference ($refLiveLuma) and dry ($p0DryLuma) without darkening",
            p0LiveLuma >= refLiveLuma - 10f && abs(p0LiveLuma - p0DryLuma) <= 12f
        )

        liveAlphaBmp.recycle()
        dryAlphaBmp.recycle()
        liveWhiteBmp.recycle()
        dryWhiteBmp.recycle()
    }

    @Test
    fun watercolorLiveTail_shortTailStepSmallerThanRadius_hasNoDarkKnot() {
        val w = 320
        val h = 180
        val cy = h / 2
        // Short tail step (dx = 0.025 * 320 = 8px, much smaller than watercolor radius ~16px)
        val pts = listOf(
            StrokePoint(0.20f, 0.5f, pressure = 0.7f, timestamp = 1000L),
            StrokePoint(0.32f, 0.5f, pressure = 0.7f, timestamp = 1020L),
            StrokePoint(0.44f, 0.5f, pressure = 0.7f, timestamp = 1040L),
            StrokePoint(0.56f, 0.5f, pressure = 0.7f, timestamp = 1060L),
            StrokePoint(0.68f, 0.5f, pressure = 0.7f, timestamp = 1080L),
            StrokePoint(0.705f, 0.5f, pressure = 0.7f, timestamp = 1096L)
        )

        val liveBmp = renderLiveWithTail(pts, w, h, baseSize = 40f, bgColor = Color.TRANSPARENT)
        val dryBmp = renderDry(pts, w, h, baseSize = 40f, bgColor = Color.TRANSPARENT)

        val refX = (0.44f * w).toInt()
        val p0X = (0.68f * w).toInt()
        val p1X = (0.705f * w).toInt()

        val refLiveAlpha = Color.alpha(liveBmp.getPixel(refX, cy))
        var maxJunctionLiveAlpha = 0
        var maxDryAlpha = 0
        for (x in (p0X - 16)..(p1X + 8)) {
            val la = Color.alpha(liveBmp.getPixel(x, cy))
            val da = Color.alpha(dryBmp.getPixel(x, cy))
            if (la > maxJunctionLiveAlpha) maxJunctionLiveAlpha = la
            if (da > maxDryAlpha) maxDryAlpha = da
        }

        assertTrue("Expected visible ink at refX ($refLiveAlpha)", refLiveAlpha > 30)
        assertTrue(
            "Expected short tail (dist < radius) to have no dark-knot alpha spike (maxLive=$maxJunctionLiveAlpha, maxDry=$maxDryAlpha, refLive=$refLiveAlpha)",
            maxJunctionLiveAlpha <= maxOf(refLiveAlpha, maxDryAlpha) + 10
        )

        liveBmp.recycle()
        dryBmp.recycle()
    }

    @Test
    fun watercolorLiveTail_cornerTurnContinuation_hasNoDarkKnotOrGap() {
        val w = 320
        val h = 320
        // Horizontal stroke turning 90 degrees downward at (0.60, 0.45)
        val pts = listOf(
            StrokePoint(0.20f, 0.45f, pressure = 0.65f, timestamp = 1000L),
            StrokePoint(0.30f, 0.45f, pressure = 0.65f, timestamp = 1016L),
            StrokePoint(0.40f, 0.45f, pressure = 0.65f, timestamp = 1032L),
            StrokePoint(0.50f, 0.45f, pressure = 0.65f, timestamp = 1048L),
            StrokePoint(0.60f, 0.45f, pressure = 0.65f, timestamp = 1064L),
            StrokePoint(0.60f, 0.56f, pressure = 0.65f, timestamp = 1080L)
        )

        val liveBmp = renderLiveWithTail(pts, w, h, baseSize = 36f, bgColor = Color.TRANSPARENT)
        val dryBmp = renderDry(pts, w, h, baseSize = 36f, bgColor = Color.TRANSPARENT)

        val smoothed = StrokeRenderer.smoothPoints(pts)
        val p0 = smoothed[pts.size - 2]
        val p1 = pts.last()

        val refX = (0.35f * w).toInt()
        val refY = (0.45f * h).toInt()
        val p0X = (p0.x * w).toInt()
        val p0Y = (p0.y * h).toInt()
        val p1X = (p1.x * w).toInt()
        val p1Y = (p1.y * h).toInt()

        val refLiveAlpha = Color.alpha(liveBmp.getPixel(refX, refY))
        val cornerLiveAlpha = Color.alpha(liveBmp.getPixel(p0X, p0Y))
        val cornerDryAlpha = Color.alpha(dryBmp.getPixel(p0X, p0Y))
        val tailTipLiveAlpha = Color.alpha(liveBmp.getPixel(p1X, p1Y))

        assertTrue("Expected visible corner ink ($cornerLiveAlpha)", cornerLiveAlpha > 30)
        assertTrue("Expected visible tail tip ink ($tailTipLiveAlpha)", tailTipLiveAlpha > 30)
        assertTrue(
            "Expected no dark knot at 90-deg corner (cornerLive=$cornerLiveAlpha, cornerDry=$cornerDryAlpha, refLive=$refLiveAlpha)",
            cornerLiveAlpha <= maxOf(refLiveAlpha, cornerDryAlpha) + 10
        )

        // Check continuity along the segment from p0 to p1
        var minSegAlpha = 255
        var maxSegLiveAlpha = 0
        var maxSegDryAlpha = 0
        val steps = 24
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            val sx = (p0X + (p1X - p0X) * t).toInt()
            val sy = (p0Y + (p1Y - p0Y) * t).toInt()
            val la = Color.alpha(liveBmp.getPixel(sx, sy))
            val da = Color.alpha(dryBmp.getPixel(sx, sy))
            if (la < minSegAlpha) minSegAlpha = la
            if (la > maxSegLiveAlpha) maxSegLiveAlpha = la
            if (da > maxSegDryAlpha) maxSegDryAlpha = da
        }
        assertTrue(
            "Expected no white gap along corner turn (minSegAlpha=$minSegAlpha, refLive=$refLiveAlpha)",
            minSegAlpha >= (refLiveAlpha * 0.70f).toInt()
        )
        assertTrue(
            "Expected no dark-knot spike along corner turn (maxSegLive=$maxSegLiveAlpha, maxSegDry=$maxSegDryAlpha, refLive=$refLiveAlpha)",
            maxSegLiveAlpha <= maxOf(refLiveAlpha, maxSegDryAlpha) + 10
        )

        liveBmp.recycle()
        dryBmp.recycle()
    }

    @Test
    fun watercolorSingleTap_rendersStartCapIntact() {
        val w = 200
        val h = 200
        val tap = listOf(StrokePoint(0.5f, 0.5f, pressure = 0.7f, timestamp = 1000L))

        val wetBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val wetCanvas = Canvas(wetBmp)
        val session = StrokeRenderer.LiveStrokeSession()
        session.begin(
            tool = BrushTool.WATERCOLOR,
            colorArgb = 0xFF1F5E8AL,
            baseSize = 36f,
            opacity = 1f,
            isSmartShape = false,
            width = w.toFloat(),
            height = h.toFloat()
        )
        session.appendPoints(wetCanvas, tap, includeTail = false)

        val liveScreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        session.compositeWetInkAndTail(
            canvas = Canvas(liveScreen),
            wetBitmap = wetBmp,
            wetHasContent = true,
            rawPoints = tap,
            viewWidth = w.toFloat(),
            viewHeight = h.toFloat(),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            destRect = RectF(),
            includeTailPreview = true
        )

        val dryScreen = renderDry(tap, w, h, baseSize = 36f)

        val liveCenterAlpha = Color.alpha(liveScreen.getPixel(100, 100))
        val dryCenterAlpha = Color.alpha(dryScreen.getPixel(100, 100))
        assertTrue("Expected single-tap start cap to render visibly ($liveCenterAlpha)", liveCenterAlpha > 30)
        assertTrue(
            "Expected single-tap live ($liveCenterAlpha) to match dry ($dryCenterAlpha)",
            abs(liveCenterAlpha - dryCenterAlpha) <= 8
        )

        wetBmp.recycle()
        liveScreen.recycle()
        dryScreen.recycle()
    }

    @Test
    fun watercolorLiveTail_longMultiChunkStroke_hasNoDarkKnotAtChunkBoundariesOrJunction() {
        val w = 640
        val h = 200
        val cy = h / 2
        // 80 points spans 4 spatial chunks (CHUNK_MAX_SEGMENTS = 24), testing chunk boundaries at ~24, 48, 72
        val pts = List(80) { i ->
            val t = i.toFloat() / 79f
            StrokePoint(
                x = 0.08f + t * 0.84f,
                y = 0.50f,
                pressure = 0.65f,
                timestamp = 1000L + i * 12L
            )
        }

        val liveBmp = renderLiveWithTail(pts, w, h, baseSize = 34f, bgColor = Color.TRANSPARENT)
        val dryBmp = renderDry(pts, w, h, baseSize = 34f, bgColor = Color.TRANSPARENT)

        val refX = (pts[12].x * w).toInt()
        val refAlpha = Color.alpha(liveBmp.getPixel(refX, cy))
        assertTrue("Expected visible interior watercolor alpha ($refAlpha)", refAlpha > 30)

        // Inspect across all chunk boundaries (24, 48, 72) and the live-tail junction (78..79)
        for (boundaryIdx in listOf(24, 48, 72, 78)) {
            val bx = (pts[boundaryIdx].x * w).toInt()
            var maxLive = 0
            var minLive = 255
            var maxDry = 0
            for (x in (bx - 12)..(bx + 12)) {
                val la = Color.alpha(liveBmp.getPixel(x, cy))
                val da = Color.alpha(dryBmp.getPixel(x, cy))
                if (la > maxLive) maxLive = la
                if (la < minLive) minLive = la
                if (da > maxDry) maxDry = da
            }
            assertTrue(
                "Expected no dark knot at chunk/junction idx=$boundaryIdx (maxLive=$maxLive, maxDry=$maxDry, ref=$refAlpha)",
                maxLive <= maxOf(refAlpha, maxDry) + 10
            )
            assertTrue(
                "Expected no white gap at chunk/junction idx=$boundaryIdx (minLive=$minLive, ref=$refAlpha)",
                minLive >= (refAlpha * 0.72f).toInt()
            )
        }

        liveBmp.recycle()
        dryBmp.recycle()
    }

    @Test
    fun watercolorRendererSource_hasZeroPathOpDifferenceCalls() {
        val candidates = listOf(
            File("src/main/java/com/example/engine/StrokeRenderer.kt"),
            File("app/src/main/java/com/example/engine/StrokeRenderer.kt")
        )
        val sourceFile = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate StrokeRenderer.kt from ${File(".").absolutePath}")
        val content = sourceFile.readText()
        assertFalse(
            "StrokeRenderer.kt must not call Path.Op.DIFFERENCE in watercolor rendering paths",
            content.contains("Path.Op.DIFFERENCE")
        )
    }

    @Test
    fun clipOutPathCompat_dispatchesApi26AndApi24AndMasksInterior() {
        val backing = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        var clipOutCalls = 0
        var clipDiffCalls = 0
        val spyCanvas = object : Canvas(backing) {
            override fun clipOutPath(path: Path): Boolean {
                clipOutCalls++
                return true
            }

            @Deprecated("Deprecated in Java")
            override fun clipPath(path: Path, op: Region.Op): Boolean {
                if (op == Region.Op.DIFFERENCE) {
                    clipDiffCalls++
                }
                return true
            }
        }

        val innerCircle = Path().apply { addCircle(60f, 60f, 20f, Path.Direction.CW) }
        val emptyPath = Path()

        // Empty path is a fast no-op
        assertTrue(StrokeRenderer.clipOutPathCompat(spyCanvas, emptyPath, sdkInt = 26))
        assertEquals(0, clipOutCalls)
        assertEquals(0, clipDiffCalls)

        // API 26+ dispatches Canvas.clipOutPath
        val save26 = spyCanvas.save()
        StrokeRenderer.clipOutPathCompat(spyCanvas, innerCircle, sdkInt = 26)
        spyCanvas.restoreToCount(save26)
        assertEquals("Expected API 26+ to invoke Canvas.clipOutPath", 1, clipOutCalls)
        assertEquals("Expected API 26+ not to invoke deprecated clipPath(DIFFERENCE)", 0, clipDiffCalls)

        // API 24-25 dispatches deprecated Canvas.clipPath(..., Region.Op.DIFFERENCE)
        val save24 = spyCanvas.save()
        StrokeRenderer.clipOutPathCompat(spyCanvas, innerCircle, sdkInt = 24)
        spyCanvas.restoreToCount(save24)
        assertEquals("Expected API 24-25 to invoke clipPath(DIFFERENCE)", 1, clipDiffCalls)

        // Verify actual pixel masking on real Skia canvas for both API 26+ and API 24-25 branches
        val outerCircle = Path().apply { addCircle(60f, 60f, 44f, Path.Direction.CW) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(255, 31, 94, 138)
            style = Paint.Style.FILL
        }
        for (sdk in listOf(26, 24)) {
            val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val save = canvas.save()
            StrokeRenderer.clipOutPathCompat(canvas, innerCircle, sdkInt = sdk)
            canvas.drawPath(outerCircle, paint)
            canvas.restoreToCount(save)

            assertEquals(
                "Center inside clipped-out circle must remain transparent (sdk=$sdk)",
                0,
                Color.alpha(bmp.getPixel(60, 60))
            )
            assertTrue(
                "Outer ring outside clipped-out circle must be filled (sdk=$sdk)",
                Color.alpha(bmp.getPixel(60 + 32, 60)) > 200
            )
            bmp.recycle()
        }
        backing.recycle()
    }

    @Test
    fun watercolorLayeredPaths_hollowEdgeRing_preservesCoreAndRingForAllowBlurTrueAndFalse() {
        val w = 160
        val h = 160
        val cx = 80f
        val cy = 80f
        val haloPath = Path()
        val edgePath = Path().apply { addCircle(cx, cy, 48f, Path.Direction.CW) }
        val corePath = Path().apply { addCircle(cx, cy, 28f, Path.Direction.CW) }
        val grainPath = Path()

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.TRANSPARENT }
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 200, 30, 30)
            style = Paint.Style.FILL
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 30, 90, 210)
            style = Paint.Style.FILL
        }
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.TRANSPARENT }
        val edgeBlur = BlurMaskFilter(2.5f, BlurMaskFilter.Blur.NORMAL)
        val coreBlur = BlurMaskFilter(3.0f, BlurMaskFilter.Blur.NORMAL)

        for (allowBlur in listOf(true, false)) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            StrokeRenderer.drawWatercolorLayeredPaths(
                canvas = canvas,
                haloPath = haloPath,
                edgePath = edgePath,
                corePath = corePath,
                grainPath = grainPath,
                bounds = null,
                washAlpha = null,
                blurBaseWidthPx = 40f,
                haloPaint = haloPaint,
                edgePaint = edgePaint,
                corePaint = corePaint,
                grainPaint = grainPaint,
                haloBlur = null,
                edgeBlur = if (allowBlur) edgeBlur else null,
                coreBlur = if (allowBlur) coreBlur else null,
                includeGrainPass = false,
                allowBlurOverride = allowBlur
            )

            // Center pixel (inside corePath) must be dominated by blue core, not red edge
            val centerPx = bmp.getPixel(cx.toInt(), cy.toInt())
            assertTrue(
                "Center pixel should be visible blue core (allowBlur=$allowBlur, argb=${Integer.toHexString(centerPx)})",
                Color.alpha(centerPx) > 120 && Color.blue(centerPx) > Color.red(centerPx) + 80
            )
            // Outer ring pixel (between r=28 and r=48) must be dominated by red edge pigment
            val ringPx = bmp.getPixel((cx + 38f).toInt(), cy.toInt())
            assertTrue(
                "Outer ring pixel should be visible red edge (allowBlur=$allowBlur, argb=${Integer.toHexString(ringPx)})",
                Color.alpha(ringPx) > 120 && Color.red(ringPx) > Color.blue(ringPx) + 80
            )
            bmp.recycle()
        }
    }

    @Test
    @Config(sdk = [26])
    fun watercolorLiveTail_softwareBlurFallback_straightShortAndCorner_hasNoDarkKnotOrGap() {
        fun renderLiveFallback(points: List<StrokePoint>, width: Int, height: Int): Bitmap {
            val wetBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val wetCanvas = object : Canvas(wetBmp) {
                override fun isHardwareAccelerated(): Boolean = true
            }
            val session = StrokeRenderer.LiveStrokeSession()
            session.begin(
                tool = BrushTool.WATERCOLOR,
                colorArgb = 0xFF1F5E8AL,
                baseSize = 36f,
                opacity = 1f,
                isSmartShape = false,
                width = width.toFloat(),
                height = height.toFloat()
            )
            val active = ArrayList<StrokePoint>(points.size)
            for (pt in points) {
                active.add(pt)
                session.appendPoints(wetCanvas, active, includeTail = false)
            }
            val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val screenCanvas = object : Canvas(screenBmp) {
                override fun isHardwareAccelerated(): Boolean = true
            }
            assertFalse(
                "Expected API 26 hardware canvas to exercise allowBlur = false fallback",
                StrokeRenderer.isBlurMaskFilterSupported(screenCanvas)
            )
            session.compositeWetInkAndTail(
                canvas = screenCanvas,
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
            return screenBmp
        }

        fun renderDryFallback(points: List<StrokePoint>, width: Int, height: Int): Bitmap {
            val dryBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val dryCanvas = object : Canvas(dryBmp) {
                override fun isHardwareAccelerated(): Boolean = true
            }
            StrokeRenderer.renderStroke(
                dryCanvas,
                CanvasStroke(
                    id = "wc_dry_fallback",
                    tool = BrushTool.WATERCOLOR.name,
                    colorArgb = 0xFF1F5E8AL,
                    baseSize = 36f,
                    opacity = 1f,
                    points = points
                ),
                width.toFloat(),
                height.toFloat()
            )
            return dryBmp
        }

        // 1. Straight continuation (allowBlur = false)
        val straightPts = List(10) { i ->
            StrokePoint(0.14f + i * 0.075f, 0.5f, pressure = 0.65f, timestamp = 1000L + i * 16L)
        }
        val straightLive = renderLiveFallback(straightPts, 320, 180)
        val straightDry = renderDryFallback(straightPts, 320, 180)
        val cy = 90
        val refAlpha = Color.alpha(straightLive.getPixel((straightPts[4].x * 320).toInt(), cy))
        val p0X = (straightPts[8].x * 320).toInt()
        val p1X = (straightPts[9].x * 320).toInt()
        var maxLive = 0
        var minLive = 255
        var maxDry = 0
        for (x in (p0X - 16)..p1X) {
            val la = Color.alpha(straightLive.getPixel(x, cy))
            val da = Color.alpha(straightDry.getPixel(x, cy))
            if (la > maxLive) maxLive = la
            if (la < minLive) minLive = la
            if (da > maxDry) maxDry = da
        }
        assertTrue("Expected visible fallback ink ($refAlpha)", refAlpha > 30)
        assertTrue(
            "Expected no dark-knot spike on allowBlur=false straight tail (maxLive=$maxLive, maxDry=$maxDry, ref=$refAlpha)",
            maxLive <= maxOf(refAlpha, maxDry) + 12
        )
        assertTrue(
            "Expected no white gap on allowBlur=false straight tail (minLive=$minLive, ref=$refAlpha)",
            minLive >= (refAlpha * 0.70f).toInt()
        )
        straightLive.recycle()
        straightDry.recycle()

        // 2. Short tail step (< radius) and 90-degree corner (allowBlur = false)
        val cornerPts = listOf(
            StrokePoint(0.20f, 0.45f, pressure = 0.65f, timestamp = 1000L),
            StrokePoint(0.32f, 0.45f, pressure = 0.65f, timestamp = 1016L),
            StrokePoint(0.44f, 0.45f, pressure = 0.65f, timestamp = 1032L),
            StrokePoint(0.56f, 0.45f, pressure = 0.65f, timestamp = 1048L),
            StrokePoint(0.56f, 0.50f, pressure = 0.65f, timestamp = 1064L)
        )
        val cornerLive = renderLiveFallback(cornerPts, 300, 300)
        val cornerDry = renderDryFallback(cornerPts, 300, 300)
        val smoothedCorner = StrokeRenderer.smoothPoints(cornerPts)
        val cornerP0 = smoothedCorner[cornerPts.size - 2]
        val cornerRef = Color.alpha(cornerLive.getPixel((0.32f * 300).toInt(), (0.45f * 300).toInt()))
        val cornerPx = Color.alpha(cornerLive.getPixel((cornerP0.x * 300).toInt(), (cornerP0.y * 300).toInt()))
        val cornerDryPx = Color.alpha(cornerDry.getPixel((cornerP0.x * 300).toInt(), (cornerP0.y * 300).toInt()))
        assertTrue("Expected visible fallback corner ink ($cornerPx)", cornerPx > 30)
        assertTrue(
            "Expected no dark knot at allowBlur=false short corner (live=$cornerPx, dry=$cornerDryPx, ref=$cornerRef)",
            cornerPx <= maxOf(cornerRef, cornerDryPx) + 12
        )
        cornerLive.recycle()
        cornerDry.recycle()
    }

    @Test
    fun watercolorLongSelfIntersectingStroke_320Segments_rendersConsistentlyAndFast() {
        val w = 512
        val h = 512
        // 321 points = 320 segments tracing overlapping figure-8 loops (high self-intersection density)
        val pointCount = 321
        val pts = List(pointCount) { i ->
            val t = i.toFloat() / (pointCount - 1).toFloat()
            val angle = t * (8.0 * PI)
            val x = (0.5 + 0.34 * sin(angle)).toFloat()
            val y = (0.5 + 0.28 * sin(2.0 * angle) * cos(angle * 0.25)).toFloat()
            val pressure = 0.55f + 0.25f * sin(angle * 0.5).toFloat()
            StrokePoint(x = x, y = y, pressure = pressure.coerceIn(0.3f, 0.9f), timestamp = 1000L + i * 8L)
        }

        // Warm up JIT & procedural grain caches before timing
        val warmupBmp = renderDry(pts.take(24), w, h, baseSize = 28f)
        warmupBmp.recycle()

        // 1. Measure static full-stroke render (320 self-intersecting segments) with Canvas clip-out
        val dryStartNs = System.nanoTime()
        val dryBmp = renderDry(pts, w, h, baseSize = 28f, bgColor = Color.TRANSPARENT)
        val dryElapsedMs = (System.nanoTime() - dryStartNs) / 1_000_000.0

        // 2. Measure live incremental wet-ink flush + live tail preview across all 321 points
        val liveStartNs = System.nanoTime()
        val liveBmp = renderLiveWithTail(pts, w, h, baseSize = 28f, bgColor = Color.TRANSPARENT)
        val liveElapsedMs = (System.nanoTime() - liveStartNs) / 1_000_000.0

        // 3. Measure legacy CPU Path.Op.DIFFERENCE cost on equivalent 320-segment self-intersecting paths
        val legacyEdge = Path()
        val legacyCore = Path()
        for (i in 0 until pts.size - 1) {
            val x0 = pts[i].x * w
            val y0 = pts[i].y * h
            val x1 = pts[i + 1].x * w
            val y1 = pts[i + 1].y * h
            legacyEdge.addCircle(x0, y0, 14f * StrokeRenderer.WC_EDGE_RADIUS_RATIO, Path.Direction.CW)
            legacyCore.addCircle(x0, y0, 14f * StrokeRenderer.WC_CORE_RADIUS_RATIO, Path.Direction.CW)
            legacyEdge.addCircle(x1, y1, 14f * StrokeRenderer.WC_EDGE_RADIUS_RATIO, Path.Direction.CW)
            legacyCore.addCircle(x1, y1, 14f * StrokeRenderer.WC_CORE_RADIUS_RATIO, Path.Direction.CW)
        }
        val opStartNs = System.nanoTime()
        val legacyDiff = Path(legacyEdge)
        legacyDiff.op(legacyCore, Path.Op.DIFFERENCE)
        val legacyOpElapsedMs = (System.nanoTime() - opStartNs) / 1_000_000.0

        println(
            "Watercolor 320-seg self-intersecting perf: dryRender=%.2fms, liveIncremental=%.2fms, legacyPathOpDiff=%.2fms"
                .format(dryElapsedMs, liveElapsedMs, legacyOpElapsedMs)
        )

        // Verify visual coverage consistency between dry and live renders on the self-intersecting loops
        var dryPainted = 0
        var livePainted = 0
        var overlapPainted = 0
        for (y in 0 until h step 4) {
            for (x in 0 until w step 4) {
                val da = Color.alpha(dryBmp.getPixel(x, y)) > 20
                val la = Color.alpha(liveBmp.getPixel(x, y)) > 20
                if (da) dryPainted++
                if (la) livePainted++
                if (da && la) overlapPainted++
            }
        }
        assertTrue("Expected substantial dry painted coverage ($dryPainted)", dryPainted > 500)
        assertTrue("Expected substantial live painted coverage ($livePainted)", livePainted > 500)
        val iou = overlapPainted.toFloat() / (dryPainted + livePainted - overlapPainted).coerceAtLeast(1).toFloat()
        assertTrue(
            "Expected high spatial consistency between live and dry 320-segment watercolor stroke (IoU=$iou)",
            iou > 0.85f
        )

        // Verify optimized static dry render (full 4-pass rasterization) is strictly faster than a single
        // legacy Path.Op.DIFFERENCE call on the same 320-segment self-intersecting geometry, and bounded
        assertTrue(
            "Expected clip-out dry render (%.2fms) to be faster than legacy Path.Op.DIFFERENCE (%.2fms)"
                .format(dryElapsedMs, legacyOpElapsedMs),
            dryElapsedMs < legacyOpElapsedMs
        )
        assertTrue(
            "Expected 320-segment dry watercolor render to stay fast (was %.2fms)".format(dryElapsedMs),
            dryElapsedMs < 500.0
        )

        dryBmp.recycle()
        liveBmp.recycle()
    }
}
