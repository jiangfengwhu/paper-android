package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.PaperRenderer
import com.example.engine.StrokeRenderer
import com.example.ui.canvas.DrawingSurfaceView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperRendererPerformanceTest {

    private fun createView(
        width: Int = 360,
        height: Int = 480,
        template: PaperTemplate = PaperTemplate.DOT_GRID,
        grainEnabled: Boolean = true,
        spreadGutter: Boolean = false,
        pageBackgroundArgb: Long? = null
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        if (width > 0 && height > 0) {
            view.layout(0, 0, width, height)
        } else {
            view.layout(0, 0, 0, 0)
        }
        syncPaperState(
            view = view,
            template = template,
            grainEnabled = grainEnabled,
            spreadGutter = spreadGutter,
            pageBackgroundArgb = pageBackgroundArgb
        )
        return view
    }

    private fun syncPaperState(
        view: DrawingSurfaceView,
        template: PaperTemplate,
        grainEnabled: Boolean,
        spreadGutter: Boolean,
        pageBackgroundArgb: Long?,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN,
        colorArgb: Long = 0xFF1F1C19L,
        strokes: List<CanvasStroke> = emptyList()
    ) {
        view.updateState(
            strokes = strokes,
            template = template,
            grainEnabled = grainEnabled,
            spreadGutter = spreadGutter,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = tool,
            colorArgb = colorArgb,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false
        )
    }

    private fun invokeDetach(view: DrawingSurfaceView) {
        val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(view)
    }

    private fun assertBitmapsPixelEqual(message: String, expected: Bitmap, actual: Bitmap) {
        assertEquals("$message: width mismatch", expected.width, actual.width)
        assertEquals("$message: height mismatch", expected.height, actual.height)
        val expPixels = IntArray(expected.width * expected.height)
        val actPixels = IntArray(actual.width * actual.height)
        expected.getPixels(expPixels, 0, expected.width, 0, 0, expected.width, expected.height)
        actual.getPixels(actPixels, 0, actual.width, 0, 0, actual.width, actual.height)
        assertArrayEquals(message, expPixels, actPixels)
    }

    @Test
    fun baseColors_matchExactCompileTimeArgbConstants() {
        assertEquals(Color.parseColor("#FCFCFA"), PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE))
        assertEquals(Color.parseColor("#F7F0E1"), PaperRenderer.getPaperBaseColor(PaperTemplate.CREAM_JOURNAL))
        assertEquals(Color.parseColor("#FAF6EE"), PaperRenderer.getPaperBaseColor(PaperTemplate.DOT_GRID))
        assertEquals(Color.parseColor("#F9F7F2"), PaperRenderer.getPaperBaseColor(PaperTemplate.SQUARE_GRID))
        assertEquals(Color.parseColor("#FBF8F1"), PaperRenderer.getPaperBaseColor(PaperTemplate.RULED_LINES))
        assertEquals(Color.parseColor("#F7F4EE"), PaperRenderer.getPaperBaseColor(PaperTemplate.STORYBOARD))
        assertEquals(0xFF1A2233.toInt(), PaperRenderer.getPaperBaseColor(PaperTemplate.DOT_GRID, 0xFF1A2233L))
    }

    @Test
    fun pixelExactEquivalence_all6PaperTemplates_tints_grain_and_gutter() {
        val width = 240
        val height = 320
        val tints = listOf<Long?>(null, 0xFFEAF4FCL, 0xFF1E2430L)
        val grainModes = listOf(false, true)
        val gutterModes = listOf(false, true)

        val view = createView(width = width, height = height)
        val cachedOut = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val cachedCanvas = Canvas(cachedOut)
        val directOut = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val directCanvas = Canvas(directOut)

        try {
            for (template in PaperTemplate.entries) {
                for (tint in tints) {
                    for (grain in grainModes) {
                        for (gutter in gutterModes) {
                            syncPaperState(
                                view = view,
                                template = template,
                                grainEnabled = grain,
                                spreadGutter = gutter,
                                pageBackgroundArgb = tint
                            )
                            cachedOut.eraseColor(Color.TRANSPARENT)
                            directOut.eraseColor(Color.TRANSPARENT)

                            view.draw(cachedCanvas)
                            PaperRenderer.drawPaperBackground(
                                canvas = directCanvas,
                                width = width.toFloat(),
                                height = height.toFloat(),
                                template = template,
                                grainEnabled = grain,
                                isSpreadGutter = gutter,
                                customTintArgb = tint
                            )

                            assertBitmapsPixelEqual(
                                "Pixel mismatch for template=$template, tint=$tint, grain=$grain, gutter=$gutter",
                                directOut,
                                cachedOut
                            )
                        }
                    }
                }
            }
        } finally {
            invokeDetach(view)
            cachedOut.recycle()
            directOut.recycle()
        }
    }

    @Test
    fun paperCacheHit_unchangedPaperState_rebuildsOnlyOnceAcrossRepeatedDraws() {
        val width = 360
        val height = 480
        val view = createView(
            width = width,
            height = height,
            template = PaperTemplate.DOT_GRID,
            grainEnabled = true,
            spreadGutter = true,
            pageBackgroundArgb = null
        )
        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        try {
            view.draw(screenCanvas)
            assertEquals("Initial draw should build paperBitmap exactly once", 1, view.totalPaperBackgroundRebuildsForTest)

            // Repeated draws with unchanged paper state (changing tool, color, hover, recompositions)
            repeat(30) { frame ->
                syncPaperState(
                    view = view,
                    template = PaperTemplate.DOT_GRID,
                    grainEnabled = true,
                    spreadGutter = true,
                    pageBackgroundArgb = null,
                    tool = if (frame % 2 == 0) BrushTool.FOUNTAIN_PEN else BrushTool.PENCIL,
                    colorArgb = if (frame % 2 == 0) 0xFF1F1C19L else 0xFFC85D3EL
                )
                view.draw(screenCanvas)
            }

            // Simulate stylus hover moves triggering invalidate + redraws
            val hoverEvent = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_HOVER_MOVE, 120f, 160f, 0)
            view.onHoverEvent(hoverEvent)
            hoverEvent.recycle()
            view.draw(screenCanvas)

            assertEquals(
                "Cached paperBitmap must not be rebuilt when paper state is unchanged",
                1,
                view.totalPaperBackgroundRebuildsForTest
            )
        } finally {
            invokeDetach(view)
            screenBmp.recycle()
        }
    }

    @Test
    fun paperCacheInvalidation_rebuildsOnPaperStateChangesAndResize() {
        val view = createView(
            width = 300,
            height = 400,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null
        )
        val bmp = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        try {
            view.draw(canvas)
            assertEquals(1, view.totalPaperBackgroundRebuildsForTest)

            // 1. Template change
            syncPaperState(view, PaperTemplate.STORYBOARD, false, false, null)
            view.draw(canvas)
            assertEquals(2, view.totalPaperBackgroundRebuildsForTest)

            // 2. Grain toggle change
            syncPaperState(view, PaperTemplate.STORYBOARD, true, false, null)
            view.draw(canvas)
            assertEquals(3, view.totalPaperBackgroundRebuildsForTest)

            // 3. Spread gutter toggle change
            syncPaperState(view, PaperTemplate.STORYBOARD, true, true, null)
            view.draw(canvas)
            assertEquals(4, view.totalPaperBackgroundRebuildsForTest)

            // 4. Custom background tint change
            syncPaperState(view, PaperTemplate.STORYBOARD, true, true, 0xFFF2E8D5L)
            view.draw(canvas)
            assertEquals(5, view.totalPaperBackgroundRebuildsForTest)

            // 5. Same state -> cache hit
            syncPaperState(view, PaperTemplate.STORYBOARD, true, true, 0xFFF2E8D5L)
            view.draw(canvas)
            assertEquals(5, view.totalPaperBackgroundRebuildsForTest)

            // 6. View resize -> old paperBitmap recycled, new one allocated and rebuilt
            val oldPaperBitmap = view.getPaperBitmapForTest()
            assertNotNull(oldPaperBitmap)
            view.layout(0, 0, 320, 420)
            assertTrue("Old paperBitmap must be recycled on resize", oldPaperBitmap!!.isRecycled)

            val resizedBmp = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
            val resizedCanvas = Canvas(resizedBmp)
            view.draw(resizedCanvas)
            assertEquals(6, view.totalPaperBackgroundRebuildsForTest)
            val newPaperBitmap = view.getPaperBitmapForTest()
            assertNotNull(newPaperBitmap)
            assertFalse(newPaperBitmap!!.isRecycled)
            assertEquals(320, newPaperBitmap.width)
            assertEquals(420, newPaperBitmap.height)
            resizedBmp.recycle()
        } finally {
            invokeDetach(view)
            bmp.recycle()
        }
    }

    @Test
    fun zeroSizeView_recycledBitmap_andDetach_handleSafelyWithFallback() {
        val dummyBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val dummyCanvas = Canvas(dummyBmp)

        // Zero-sized view must not allocate or crash
        val zeroView = createView(width = 0, height = 0)
        assertNull(zeroView.getPaperBitmapForTest())
        zeroView.draw(dummyCanvas)
        assertEquals(0, zeroView.totalPaperBackgroundRebuildsForTest)
        invokeDetach(zeroView)
        dummyBmp.recycle()

        // Valid sized view -> recycle paperBitmap externally -> draw must fall back cleanly
        val width = 220
        val height = 300
        val view = createView(
            width = width,
            height = height,
            template = PaperTemplate.RULED_LINES,
            grainEnabled = true,
            spreadGutter = false,
            pageBackgroundArgb = 0xFFF5EFE6L
        )
        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)
        val refBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val refCanvas = Canvas(refBmp)

        try {
            PaperRenderer.drawPaperBackground(
                canvas = refCanvas,
                width = width.toFloat(),
                height = height.toFloat(),
                template = PaperTemplate.RULED_LINES,
                grainEnabled = true,
                isSpreadGutter = false,
                customTintArgb = 0xFFF5EFE6L
            )

            view.draw(screenCanvas)
            val paperBmp = view.getPaperBitmapForTest()
            assertNotNull(paperBmp)
            assertFalse(paperBmp!!.isRecycled)

            // Simulate recycled paperBitmap -> must safely fall back to direct drawPaperBackground
            paperBmp.recycle()
            screenBmp.eraseColor(Color.TRANSPARENT)
            view.draw(screenCanvas)
            assertBitmapsPixelEqual("Fallback after recycled paperBitmap", refBmp, screenBmp)

            // Re-layout to reallocate, then detach -> must recycle paperBitmap and null references
            view.layout(0, 0, width, height)
            // Force size change to re-allocate
            view.layout(0, 0, width + 2, height)
            val allocatedBeforeDetach = view.getPaperBitmapForTest()
            assertNotNull(allocatedBeforeDetach)
            invokeDetach(view)
            assertTrue("paperBitmap must be recycled on onDetachedFromWindow", allocatedBeforeDetach!!.isRecycled)
            assertNull("paperBitmap reference must be cleared on detach", view.getPaperBitmapForTest())

            // Even if drawn after detach, fallback must render cleanly without crashing
            val afterDetachBmp = Bitmap.createBitmap(width + 2, height, Bitmap.Config.ARGB_8888)
            val afterDetachCanvas = Canvas(afterDetachBmp)
            view.draw(afterDetachCanvas)
            afterDetachBmp.recycle()
        } finally {
            screenBmp.recycle()
            refBmp.recycle()
        }
    }

    @Test
    fun threadSafeWarmUp_concurrentCallsAndBackgroundScheduling_succeedWithoutErrors() {
        PaperRenderer.resetPaperGrainCacheForTest()
        StrokeRenderer.resetGraphiteGrainCacheForTest()
        DrawingSurfaceView.resetProceduralGrainWarmUpForTest()

        assertFalse(PaperRenderer.isPaperGrainWarmedUpForTest())
        assertFalse(StrokeRenderer.isGraphiteGrainWarmedUpForTest())

        // 1. Verify DrawingSurfaceView one-time background warm-up runs off main thread
        val ranOnBgThread = AtomicBoolean(false)
        val scheduledCount = AtomicInteger(0)
        val warmUpDone = CountDownLatch(1)
        val baseExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "Test-GrainWarmUp-Worker").apply { isDaemon = true }
        }
        val trackingExecutor = object : java.util.concurrent.AbstractExecutorService() {
            override fun execute(command: Runnable) {
                scheduledCount.incrementAndGet()
                baseExecutor.execute {
                    ranOnBgThread.set(Looper.getMainLooper().thread !== Thread.currentThread())
                    command.run()
                    warmUpDone.countDown()
                }
            }

            override fun shutdown() = baseExecutor.shutdown()
            override fun shutdownNow(): MutableList<Runnable> = baseExecutor.shutdownNow()
            override fun isShutdown(): Boolean = baseExecutor.isShutdown
            override fun isTerminated(): Boolean = baseExecutor.isTerminated
            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean =
                baseExecutor.awaitTermination(timeout, unit)
        }
        try {
            DrawingSurfaceView.scheduleProceduralGrainWarmUpIfNeeded(trackingExecutor)
            // Second call must be a no-op
            DrawingSurfaceView.scheduleProceduralGrainWarmUpIfNeeded(trackingExecutor)
            assertTrue("Background warmUp should complete within 5s", warmUpDone.await(5, TimeUnit.SECONDS))
            assertTrue("Warm-up must execute off the main thread", ranOnBgThread.get())
            assertEquals("Warm-up must only be scheduled once", 1, scheduledCount.get())
            assertTrue(PaperRenderer.isPaperGrainWarmedUpForTest())
            assertTrue(StrokeRenderer.isGraphiteGrainWarmedUpForTest())
        } finally {
            trackingExecutor.shutdownNow()
        }

        // 2. Verify concurrent warmUp() + concurrent drawPaperBackground() across threads (ExportEngine safety)
        PaperRenderer.resetPaperGrainCacheForTest()
        StrokeRenderer.resetGraphiteGrainCacheForTest()

        val threadCount = 8
        val startGate = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val failure = AtomicReference<Throwable?>(null)
        val pool = Executors.newFixedThreadPool(threadCount)
        val templates = PaperTemplate.entries

        try {
            for (i in 0 until threadCount) {
                pool.submit {
                    try {
                        startGate.await(5, TimeUnit.SECONDS)
                        PaperRenderer.warmUp()
                        StrokeRenderer.warmUp()

                        val bmp = Bitmap.createBitmap(180, 240, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        val tpl = templates[i % templates.size]
                        PaperRenderer.drawPaperBackground(
                            canvas = canvas,
                            width = 180f,
                            height = 240f,
                            template = tpl,
                            grainEnabled = true,
                            isSpreadGutter = (i % 2 == 0),
                            customTintArgb = if (i % 3 == 0) 0xFF202530L else null
                        )
                        bmp.recycle()
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue("Concurrent warmUp/draw timed out", doneLatch.await(10, TimeUnit.SECONDS))
            assertNull("Concurrent warmUp/draw threw exception: ${failure.get()}", failure.get())
            assertTrue(PaperRenderer.isPaperGrainWarmedUpForTest())
            assertTrue(StrokeRenderer.isGraphiteGrainWarmedUpForTest())
        } finally {
            pool.shutdownNow()
        }

        // 3. Verify lazy fallback when caches are cold and warmUp was not called
        PaperRenderer.resetPaperGrainCacheForTest()
        StrokeRenderer.resetGraphiteGrainCacheForTest()

        val fallbackBmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val fallbackCanvas = Canvas(fallbackBmp)
        PaperRenderer.drawPaperBackground(fallbackCanvas, 160f, 160f, PaperTemplate.DOT_GRID, true)
        assertTrue("drawPaperBackground must lazily initialize paper grain shader", PaperRenderer.isPaperGrainWarmedUpForTest())

        val pencilStroke = CanvasStroke(
            id = "lazy_pencil",
            tool = BrushTool.PENCIL.name,
            colorArgb = 0xFF222222L,
            baseSize = BrushTool.PENCIL.defaultSize,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.2f, 0.2f, 0.7f, 0.1f, 0f, 100L),
                StrokePoint(0.8f, 0.8f, 0.7f, 0.1f, 0f, 120L)
            )
        )
        StrokeRenderer.renderStroke(fallbackCanvas, pencilStroke, 160f, 160f)
        assertTrue("renderStroke(PENCIL) must lazily initialize graphite grain bitmap", StrokeRenderer.isGraphiteGrainWarmedUpForTest())
        fallbackBmp.recycle()
    }

    @Test
    fun benchmark500Frames_1080x1920DotGridWithGrain_cachedBeatsUncachedBaseline() {
        val width = 1080
        val height = 1920
        val frames = 500

        PaperRenderer.warmUp()
        StrokeRenderer.warmUp()

        val screenBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)
        val view = createView(
            width = width,
            height = height,
            template = PaperTemplate.DOT_GRID,
            grainEnabled = true,
            spreadGutter = true,
            pageBackgroundArgb = null
        )

        try {
            // Warm up JIT & initial cache population
            repeat(5) {
                PaperRenderer.drawPaperBackground(
                    canvas = screenCanvas,
                    width = width.toFloat(),
                    height = height.toFloat(),
                    template = PaperTemplate.DOT_GRID,
                    grainEnabled = true,
                    isSpreadGutter = true,
                    customTintArgb = null
                )
                view.draw(screenCanvas)
            }
            assertEquals("Initial cache build must happen exactly once", 1, view.totalPaperBackgroundRebuildsForTest)

            val baselineSamplesNs = LongArray(frames)
            for (i in 0 until frames) {
                val t0 = System.nanoTime()
                PaperRenderer.drawPaperBackground(
                    canvas = screenCanvas,
                    width = width.toFloat(),
                    height = height.toFloat(),
                    template = PaperTemplate.DOT_GRID,
                    grainEnabled = true,
                    isSpreadGutter = true,
                    customTintArgb = null
                )
                baselineSamplesNs[i] = System.nanoTime() - t0
            }

            val cachedSamplesNs = LongArray(frames)
            for (i in 0 until frames) {
                val t0 = System.nanoTime()
                view.draw(screenCanvas)
                cachedSamplesNs[i] = System.nanoTime() - t0
            }

            fun medianMs(samples: LongArray): Double {
                val sorted = samples.sorted()
                val mid = sorted.size / 2
                val medianNs = if (sorted.size % 2 == 0) {
                    (sorted[mid - 1] + sorted[mid]) / 2.0
                } else {
                    sorted[mid].toDouble()
                }
                return medianNs / 1_000_000.0
            }

            val baselineMedianMs = medianMs(baselineSamplesNs)
            val cachedMedianMs = medianMs(cachedSamplesNs)
            val speedup = if (cachedMedianMs > 0.0) baselineMedianMs / cachedMedianMs else Double.POSITIVE_INFINITY

            println(
                """
                |[PaperBackgroundBenchmark ${width}x${height} DOT_GRID grain=true gutter=true x$frames frames]
                |  Baseline (uncached drawPaperBackground): median=${"%.3f".format(baselineMedianMs)} ms
                |  Cached (DrawingSurfaceView.onDraw)     : median=${"%.3f".format(cachedMedianMs)} ms
                |  Speedup                                : ${"%.2f".format(speedup)}x
                |  Total paperBitmap rebuilds             : ${view.totalPaperBackgroundRebuildsForTest}
                """.trimMargin()
            )

            assertEquals(
                "500 cached onDraw frames must still have exactly 1 paperBitmap rebuild",
                1,
                view.totalPaperBackgroundRebuildsForTest
            )
            assertTrue(
                "Cached onDraw median (${"%.3f".format(cachedMedianMs)} ms) must be faster than uncached baseline (${"%.3f".format(baselineMedianMs)} ms)",
                cachedMedianMs < baselineMedianMs
            )
        } finally {
            invokeDetach(view)
            screenBmp.recycle()
        }
    }
}
