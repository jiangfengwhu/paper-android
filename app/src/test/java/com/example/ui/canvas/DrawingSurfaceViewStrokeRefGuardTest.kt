package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.EraserSoftness
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawingSurfaceViewStrokeRefGuardTest {

    private class StructuralAccessGuardList(
        private val delegate: List<CanvasStroke>
    ) : AbstractList<CanvasStroke>() {
        var armed: Boolean = false
        var structuralAccessCount: Int = 0
            private set

        override val size: Int
            get() {
                if (armed) {
                    structuralAccessCount++
                    throw AssertionError("Unexpected size read on unchanged stroke list reference")
                }
                return delegate.size
            }

        override fun get(index: Int): CanvasStroke {
            if (armed) {
                structuralAccessCount++
                throw AssertionError("Unexpected element access on unchanged stroke list reference")
            }
            return delegate[index]
        }

        override fun hashCode(): Int {
            if (armed) {
                structuralAccessCount++
                throw AssertionError("Unexpected O(N * P) hashCode() on unchanged stroke list reference")
            }
            return delegate.hashCode()
        }

        override fun equals(other: Any?): Boolean {
            if (armed) {
                structuralAccessCount++
                throw AssertionError("Unexpected structural equals() on unchanged stroke list reference")
            }
            return delegate == other
        }
    }

    private fun makeHeavyStrokes(strokeCount: Int, pointsPerStroke: Int): List<CanvasStroke> {
        return List(strokeCount) { sIdx ->
            val baseX = 0.05f + (sIdx % 25) * 0.036f
            val baseY = 0.05f + ((sIdx / 25) % 20) * 0.044f
            val points = List(pointsPerStroke) { pIdx ->
                val t = pIdx.toFloat() / (pointsPerStroke - 1).coerceAtLeast(1)
                val angle = t * 6.28f + sIdx * 0.13f
                StrokePoint(
                    x = (baseX + t * 0.03f + cos(angle) * 0.006f).coerceIn(0.01f, 0.99f),
                    y = (baseY + sin(angle) * 0.008f).coerceIn(0.01f, 0.99f),
                    pressure = 0.4f + 0.4f * t,
                    tilt = 0.15f,
                    orientation = 0.25f,
                    timestamp = 1_000L + sIdx * 100L + pIdx * 4L
                )
            }
            CanvasStroke(
                id = "heavy_stroke_$sIdx",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = BrushTool.FOUNTAIN_PEN.defaultSize,
                opacity = 1f,
                isSoftEraser = false,
                isSmartShape = false,
                points = points
            )
        }
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        tool: BrushTool = BrushTool.FOUNTAIN_PEN
    ) {
        view.updateState(
            strokes = strokes,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = tool,
            colorArgb = 0xFF1F1C19L,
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

    private fun clearDryInkDirtyFlag(view: DrawingSurfaceView) {
        val field = DrawingSurfaceView::class.java.getDeclaredField("dryInkDirty")
        field.isAccessible = true
        field.setBoolean(view, false)
    }

    @Test
    fun unchangedHeavyStrokeListReference_1000UpdateStateCalls_isO1AndLeavesDryInkClean() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 256, 256)

        val heavyBackingList = makeHeavyStrokes(strokeCount = 500, pointsPerStroke = 200)
        val spyList = StructuralAccessGuardList(heavyBackingList)

        // Initial assignment marks dryInkDirty = true
        syncState(view, spyList)
        assertTrue("Initial stroke list assignment must mark dryInkDirty = true", view.isDryInkDirtyForTest)

        // Simulate dry-ink cache already up to date, then arm the structural-access trap
        clearDryInkDirtyFlag(view)
        assertFalse(view.isDryInkDirtyForTest)
        spyList.armed = true

        // Warm-up
        repeat(20) {
            syncState(view, spyList, tool = if (it % 2 == 0) BrushTool.FOUNTAIN_PEN else BrushTool.MARKER)
        }

        val tStartRefGuard = System.nanoTime()
        repeat(1_000) { idx ->
            syncState(view, spyList, tool = if (idx % 2 == 0) BrushTool.FOUNTAIN_PEN else BrushTool.PENCIL)
        }
        val refGuardTotalMs = (System.nanoTime() - tStartRefGuard) / 1_000_000.0

        assertFalse("Unchanged stroke list reference must keep dryInkDirty = false", view.isDryInkDirtyForTest)
        assertEquals("Unchanged stroke list reference must trigger 0 structural accesses", 0, spyList.structuralAccessCount)

        // Baseline comparison: O(N * P) strokes.hashCode() on the same 500x200 = 100,000-point list
        var hashSink = 0
        val baselineIters = 50
        val tStartHash = System.nanoTime()
        repeat(baselineIters) {
            hashSink = hashSink xor heavyBackingList.hashCode()
        }
        val baselinePer1000Ms = ((System.nanoTime() - tStartHash) / 1_000_000.0) * (1_000.0 / baselineIters)

        println(
            "[StrokeRefGuardBenchmark 500x200=100,000 pts, 1000 updateState() calls] " +
                "O(1) refGuard=${"%.3f".format(refGuardTotalMs)} ms vs " +
                "O(N*P) hashCode=${"%.3f".format(baselinePer1000Ms)} ms (sink=$hashSink)"
        )

        assertTrue(
            "1,000 O(1) reference-guarded updateState() calls must be significantly faster than O(N*P) hashCode() " +
                "(refGuard=${"%.3f".format(refGuardTotalMs)} ms, hashCode=${"%.3f".format(baselinePer1000Ms)} ms)",
            refGuardTotalMs < baselinePer1000Ms * 0.25
        )
    }

    @Test
    fun newStrokeListReference_marksDryInkDirtyTrueAndUnchangedDoesNotRedraw() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, 128, 128)
        val screenBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val screenCanvas = Canvas(screenBmp)

        val initialStrokes = makeHeavyStrokes(strokeCount = 10, pointsPerStroke = 20)
        syncState(view, initialStrokes)
        view.draw(screenCanvas)
        assertFalse("dryInkDirty must be cleared after drawing", view.isDryInkDirtyForTest)
        assertEquals(10, view.totalDryInkStrokesRenderedForTest)

        // Same reference -> dryInkDirty stays false and 0 strokes re-rendered
        syncState(view, initialStrokes)
        assertFalse("Same stroke list reference must not set dryInkDirty", view.isDryInkDirtyForTest)
        view.draw(screenCanvas)
        assertEquals(10, view.totalDryInkStrokesRenderedForTest)

        // New list reference (even with same elements) -> dryInkDirty must be set to true immediately
        val copiedListRef = initialStrokes.toList()
        syncState(view, copiedListRef)
        assertTrue("New stroke list reference must set dryInkDirty = true", view.isDryInkDirtyForTest)

        view.draw(screenCanvas)
        assertFalse(view.isDryInkDirtyForTest)

        // New list reference with appended stroke -> dryInkDirty = true and incremental render draws 1 stroke
        val appendedListRef = copiedListRef + makeHeavyStrokes(strokeCount = 1, pointsPerStroke = 20).first().copy(id = "appended_stroke")
        syncState(view, appendedListRef)
        assertTrue("Appended new stroke list reference must set dryInkDirty = true", view.isDryInkDirtyForTest)
        view.draw(screenCanvas)
        assertEquals(11, view.totalDryInkStrokesRenderedForTest)

        screenBmp.recycle()
    }
}
