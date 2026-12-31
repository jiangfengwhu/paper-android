package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.RollerPattern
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawingSurfaceViewLassoSnapshotCacheTest {

    private fun createView(
        width: Int = 1000,
        height: Int = 1000,
        strokes: List<CanvasStroke>,
        selectedLassoIds: Set<String>,
        selectedLassoPolygon: List<NormalizedPoint> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        grainEnabled: Boolean = true,
        pageBackgroundArgb: Long? = 0xFFFFFFFFL,
        loupeActive: Boolean = false
    ): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        syncState(
            view = view,
            strokes = strokes,
            selectedLassoIds = selectedLassoIds,
            selectedLassoPolygon = selectedLassoPolygon,
            photos = photos,
            selectedLassoPhotoIds = selectedLassoPhotoIds,
            grainEnabled = grainEnabled,
            pageBackgroundArgb = pageBackgroundArgb,
            loupeActive = loupeActive
        )
        return view
    }

    private fun syncState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke>,
        selectedLassoIds: Set<String>,
        selectedLassoPolygon: List<NormalizedPoint> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList(),
        selectedLassoPhotoIds: Set<String> = emptySet(),
        grainEnabled: Boolean = true,
        pageBackgroundArgb: Long? = 0xFFFFFFFFL,
        loupeActive: Boolean = false
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = grainEnabled,
            spreadGutter = false,
            pageBackgroundArgb = pageBackgroundArgb,
            tool = BrushTool.CUT_LASSO,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.SOFT,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = selectedLassoIds,
            selectedLassoPhotoIds = selectedLassoPhotoIds,
            selectedLassoPolygon = selectedLassoPolygon,
            eyedropperActive = false,
            loupeActive = loupeActive
        )
    }

    private fun createSolidPhotoFile(name: String, colorArgb: Int, size: Int = 128): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, name)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(colorArgb)
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
        return file
    }

    private fun waitForPhotoDecoded(view: DrawingSurfaceView, path: String) {
        val deadline = System.currentTimeMillis() + 3000L
        while (System.currentTimeMillis() < deadline && !view.getCachedPhotoBitmapsForTest().containsKey(path)) {
            Thread.sleep(20L)
            ShadowLooper.idleMainLooper()
        }
        ShadowLooper.idleMainLooper()
    }

    private fun maxChannelDiff(c1: Int, c2: Int): Int {
        return maxOf(
            abs(Color.red(c1) - Color.red(c2)),
            abs(Color.green(c1) - Color.green(c2)),
            abs(Color.blue(c1) - Color.blue(c2))
        )
    }

    private fun pointerEvent(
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
                pressure = 0.6f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            pointers.size,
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

    private fun dispatchAndRecycle(view: DrawingSurfaceView, event: MotionEvent) {
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun singleFingerDragAndTwoFingerTransform_over30Frames_bakesSnapshotOnceWithZeroPerFrameRasterization() {
        val strokes = listOf(
            CanvasStroke(
                id = "pen_1",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 8f,
                points = listOf(StrokePoint(0.40f, 0.42f, 0.7f), StrokePoint(0.52f, 0.48f, 0.7f))
            ),
            CanvasStroke(
                id = "wc_1",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF3A7CA5L,
                baseSize = 22f,
                points = listOf(StrokePoint(0.42f, 0.44f, 0.6f), StrokePoint(0.54f, 0.50f, 0.6f))
            ),
            CanvasStroke(
                id = "smudge_1",
                tool = BrushTool.SMUDGE.name,
                colorArgb = 0xFF000000L,
                baseSize = 20f,
                points = listOf(StrokePoint(0.43f, 0.45f, 0.7f), StrokePoint(0.50f, 0.49f, 0.7f))
            )
        )
        val selectedIds = strokes.map { it.id }.toSet()
        val view = createView(width = 1000, height = 1000, strokes = strokes, selectedLassoIds = selectedIds)
        val scratch = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            // Initial lifted stationary frame bakes the tight-bounds snapshot once.
            view.draw(scratchCanvas)
            assertEquals(1, view.totalLassoSnapshotBakesForTest)
            assertEquals(3, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals(1, view.totalLassoSmudgeSourcePreparesForTest)
            assertEquals(0, view.totalLassoTransformStrokeCallsInDrawForTest)

            val snapshotBmp = view.getLassoLiftedSnapshotBitmapForTest()
            assertNotNull("Expected tight-bounds snapshot bitmap", snapshotBmp)
            assertTrue(
                "Expected tight-bounds snapshot to be much smaller than full 1000x1000 viewport, got ${snapshotBmp!!.width}x${snapshotBmp.height}",
                snapshotBmp.width < 400 && snapshotBmp.height < 400
            )

            // 35 consecutive single-finger drag frames
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 460f, 460f)))
            for (frame in 1..35) {
                dispatchAndRecycle(
                    view,
                    pointerEvent(
                        t0,
                        t0 + frame * 16L,
                        MotionEvent.ACTION_MOVE,
                        Triple(0, 460f + frame * 3f, 460f + frame * 2f)
                    )
                )
                view.draw(scratchCanvas)
            }
            assertEquals("Single-finger drag frames must not re-bake snapshot", 1, view.totalLassoSnapshotBakesForTest)
            assertEquals("Single-finger drag frames must not re-render strokes", 3, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals("Single-finger drag frames must not copy smudge source", 1, view.totalLassoSmudgeSourcePreparesForTest)
            assertEquals(0, view.totalLassoTransformStrokeCallsInDrawForTest)

            // Transition into 35 consecutive two-finger pinch-scale + rotate frames
            val t1 = t0 + 700L
            dispatchAndRecycle(
                view,
                pointerEvent(
                    t0,
                    t1,
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    Triple(0, 565f, 530f),
                    Triple(1, 665f, 530f)
                )
            )
            val cx = 615f
            val cy = 530f
            for (frame in 1..35) {
                val angle = frame * 0.03f
                val halfSpan = 50f + frame * 1.5f
                val dx = cos(angle) * halfSpan
                val dy = sin(angle) * halfSpan
                dispatchAndRecycle(
                    view,
                    pointerEvent(
                        t0,
                        t1 + frame * 16L,
                        MotionEvent.ACTION_MOVE,
                        Triple(0, cx - dx, cy - dy),
                        Triple(1, cx + dx, cy + dy)
                    )
                )
                view.draw(scratchCanvas)
            }
            assertEquals("Two-finger scale/rotate frames must not re-bake snapshot", 1, view.totalLassoSnapshotBakesForTest)
            assertEquals("Two-finger scale/rotate frames must not re-render strokes", 3, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals("Two-finger scale/rotate frames must not copy smudge source", 1, view.totalLassoSmudgeSourcePreparesForTest)
            assertEquals(0, view.totalLassoTransformStrokeCallsInDrawForTest)
        } finally {
            scratch.recycle()
        }
    }

    @Test
    fun hundredMixedStrokesWithSmudge_60FrameDrag_keepsStrokeRasterizationCountAtOOfStrokes() {
        val strokes = List(100) { idx ->
            val tool = when (idx % 5) {
                0 -> BrushTool.WATERCOLOR
                1 -> BrushTool.PENCIL
                2 -> BrushTool.ROLLER
                3 -> BrushTool.MARKER
                else -> BrushTool.SMUDGE
            }
            val row = idx / 10
            val col = idx % 10
            val x0 = 0.25f + col * 0.03f
            val y0 = 0.25f + row * 0.03f
            CanvasStroke(
                id = "s_$idx",
                tool = tool.name,
                colorArgb = if (tool == BrushTool.SMUDGE) 0xFF000000L else 0xFF2B6CB0L,
                baseSize = 10f,
                patternId = if (tool == BrushTool.ROLLER) RollerPattern.DIAGONAL_STRIPE.id else null,
                points = listOf(
                    StrokePoint(x0, y0, 0.7f),
                    StrokePoint(x0 + 0.015f, y0 + 0.012f, 0.7f),
                    StrokePoint(x0 + 0.025f, y0 + 0.020f, 0.7f)
                )
            )
        }
        val selectedIds = strokes.map { it.id }.toSet()
        val view = createView(width = 800, height = 800, strokes = strokes, selectedLassoIds = selectedIds)
        val scratch = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 320f, 320f)))
            for (frame in 1..60) {
                dispatchAndRecycle(
                    view,
                    pointerEvent(
                        t0,
                        t0 + frame * 16L,
                        MotionEvent.ACTION_MOVE,
                        Triple(0, 320f + frame * 2f, 320f + frame * 1.5f)
                    )
                )
                view.draw(scratchCanvas)
            }
            assertEquals("60 drag frames with 100 strokes must bake snapshot only once", 1, view.totalLassoSnapshotBakesForTest)
            assertEquals(
                "Total stroke rasterizations must be O(strokes)=100, not O(frames*strokes)=6000",
                100,
                view.totalLassoSnapshotStrokesRenderedForTest
            )
            assertEquals("Smudge source bitmap must be prepared only once", 1, view.totalLassoSmudgeSourcePreparesForTest)
        } finally {
            scratch.recycle()
        }
    }

    @Test
    fun circularLoupeActive_duringLassoDrag_reusesSameSnapshotWithoutSecondBake() {
        val strokes = listOf(
            CanvasStroke(
                id = "loupe_s1",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 8f,
                points = listOf(StrokePoint(0.42f, 0.45f, 0.7f), StrokePoint(0.58f, 0.55f, 0.7f))
            ),
            CanvasStroke(
                id = "loupe_s2",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF4A4A4AL,
                baseSize = 10f,
                points = listOf(StrokePoint(0.44f, 0.52f, 0.7f), StrokePoint(0.56f, 0.48f, 0.7f))
            )
        )
        val view = createView(
            width = 800,
            height = 800,
            strokes = strokes,
            selectedLassoIds = setOf("loupe_s1", "loupe_s2"),
            loupeActive = true
        )
        val scratch = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 400f)))
            for (frame in 1..10) {
                dispatchAndRecycle(
                    view,
                    pointerEvent(t0, t0 + frame * 16L, MotionEvent.ACTION_MOVE, Triple(0, 400f + frame * 3f, 400f))
                )
                // Each draw renders both main canvas and drawLoupeHdVectorContent -> drawLiftedLassoCutoutLayer
                view.draw(scratchCanvas)
            }
            assertEquals("Main canvas and circular loupe must reuse the single snapshot", 1, view.totalLassoSnapshotBakesForTest)
            assertEquals(2, view.totalLassoSnapshotStrokesRenderedForTest)
        } finally {
            scratch.recycle()
        }
    }

    @Test
    fun oversizedLassoSelection_clampsSnapshotDimensionsTo2048AndRestoresDestRect() {
        val strokes = listOf(
            CanvasStroke(
                id = "wide_1",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFFE53935L,
                baseSize = 16f,
                points = listOf(StrokePoint(0.05f, 0.05f, 0.8f), StrokePoint(0.95f, 0.95f, 0.8f))
            )
        )
        val view = createView(
            width = 4096,
            height = 2048,
            strokes = strokes,
            selectedLassoIds = setOf("wide_1")
        )
        val scratch = Bitmap.createBitmap(256, 128, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(scratch))
            val snapshotBmp = view.getLassoLiftedSnapshotBitmapForTest()
            assertNotNull(snapshotBmp)
            assertTrue(
                "Snapshot width must be <= ${DrawingSurfaceView.LASSO_SNAPSHOT_MAX_DIM}, got ${snapshotBmp!!.width}",
                snapshotBmp.width <= DrawingSurfaceView.LASSO_SNAPSHOT_MAX_DIM
            )
            assertTrue(
                "Snapshot height must be <= ${DrawingSurfaceView.LASSO_SNAPSHOT_MAX_DIM}, got ${snapshotBmp.height}",
                snapshotBmp.height <= DrawingSurfaceView.LASSO_SNAPSHOT_MAX_DIM
            )
            assertTrue("Expected downsampled bakeScale < 1f for oversized selection", view.getLassoLiftedSnapshotBakeScaleForTest() < 1f)
            val destRect = view.getLassoLiftedSnapshotDestRectForTest()
            assertTrue("Expected destRect to restore full canvas coverage (> 3500px), got ${destRect.width()}", destRect.width() > 3500f)
        } finally {
            scratch.recycle()
        }
    }

    @Test
    fun cacheInvalidation_onSelectionChangeBackgroundGrainCommitAndDetachLifecycle() {
        val s1 = CanvasStroke(
            id = "inv_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(StrokePoint(0.30f, 0.30f, 0.7f), StrokePoint(0.45f, 0.45f, 0.7f))
        )
        val s2 = CanvasStroke(
            id = "inv_2",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF2B6CB0L,
            baseSize = 18f,
            points = listOf(StrokePoint(0.55f, 0.55f, 0.7f), StrokePoint(0.70f, 0.70f, 0.7f))
        )
        val view = createView(
            width = 800,
            height = 800,
            strokes = listOf(s1, s2),
            selectedLassoIds = setOf("inv_1"),
            grainEnabled = true,
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        var commitCount = 0
        view.onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> commitCount++ }
        val scratch = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            // 1. Initial bake
            view.draw(scratchCanvas)
            assertEquals(1, view.totalLassoSnapshotBakesForTest)
            assertTrue(view.isLassoLiftedSnapshotValidForTest())

            // 2. Background color change invalidates and rebuilds
            syncState(view, listOf(s1, s2), setOf("inv_1"), grainEnabled = true, pageBackgroundArgb = 0xFF1E1E1EL)
            view.draw(scratchCanvas)
            assertEquals(2, view.totalLassoSnapshotBakesForTest)

            // 3. Paper grain toggle invalidates and rebuilds
            syncState(view, listOf(s1, s2), setOf("inv_1"), grainEnabled = false, pageBackgroundArgb = 0xFF1E1E1EL)
            view.draw(scratchCanvas)
            assertEquals(3, view.totalLassoSnapshotBakesForTest)

            // 4. Selection set change invalidates and rebuilds
            syncState(view, listOf(s1, s2), setOf("inv_1", "inv_2"), grainEnabled = false, pageBackgroundArgb = 0xFF1E1E1EL)
            view.draw(scratchCanvas)
            assertEquals(4, view.totalLassoSnapshotBakesForTest)

            // 5. Commit transform on ACTION_UP invalidates stale snapshot immediately
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 360f, 360f)))
            dispatchAndRecycle(view, pointerEvent(t0, t0 + 20L, MotionEvent.ACTION_MOVE, Triple(0, 420f, 400f)))
            dispatchAndRecycle(view, pointerEvent(t0, t0 + 40L, MotionEvent.ACTION_UP, Triple(0, 420f, 400f)))
            assertEquals(1, commitCount)
            assertFalse("Stale snapshot must be invalidated on transform commit", view.isLassoLiftedSnapshotValidForTest())

            // Re-baking after commit
            view.draw(scratchCanvas)
            assertEquals(5, view.totalLassoSnapshotBakesForTest)
            val bmpBeforeDeselect = view.getLassoLiftedSnapshotBitmapForTest()
            assertNotNull(bmpBeforeDeselect)

            // 6. Clearing selection recycles & nulls snapshot bitmap
            syncState(view, listOf(s1, s2), emptySet(), grainEnabled = false, pageBackgroundArgb = 0xFF1E1E1EL)
            assertNull("Clearing selection must null snapshot bitmap", view.getLassoLiftedSnapshotBitmapForTest())
            assertTrue("Clearing selection must recycle previous snapshot bitmap", bmpBeforeDeselect!!.isRecycled)

            // 7. onDetachedFromWindow recycles & nulls snapshot bitmap
            syncState(view, listOf(s1, s2), setOf("inv_1"), grainEnabled = false, pageBackgroundArgb = 0xFFFFFFFFL)
            view.draw(scratchCanvas)
            val bmpBeforeDetach = view.getLassoLiftedSnapshotBitmapForTest()
            assertNotNull(bmpBeforeDetach)
            assertFalse(bmpBeforeDetach!!.isRecycled)

            val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detachMethod.isAccessible = true
            detachMethod.invoke(view)
            assertNull("onDetachedFromWindow must null snapshot bitmap", view.getLassoLiftedSnapshotBitmapForTest())
            assertTrue("onDetachedFromWindow must recycle snapshot bitmap", bmpBeforeDetach.isRecycled)
        } finally {
            scratch.recycle()
        }
    }

    @Test
    fun mixedPhotoAndMultiSegmentOpticalStrokes_dragScaleRotate_usesSegmentedSnapshotCacheOnce() {
        val photoFile = createSolidPhotoFile("lasso_seg_drag_photo.png", Color.rgb(255, 224, 130))
        val photo = CollagePhotoItem(
            id = "photo_1",
            filePath = photoFile.absolutePath,
            centerX = 0.48f,
            centerY = 0.48f,
            widthNorm = 0.28f,
            aspectRatio = 1.0f
        )
        val strokes = listOf(
            CanvasStroke(
                id = "seg_pen_1",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 10f,
                points = listOf(StrokePoint(0.40f, 0.42f, 0.7f), StrokePoint(0.52f, 0.44f, 0.7f))
            ),
            CanvasStroke(
                id = "seg_wc_1",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF2196F3L,
                baseSize = 24f,
                points = listOf(StrokePoint(0.41f, 0.46f, 0.7f), StrokePoint(0.55f, 0.48f, 0.7f))
            ),
            CanvasStroke(
                id = "seg_pencil_1",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF4E342EL,
                baseSize = 12f,
                points = listOf(StrokePoint(0.42f, 0.50f, 0.7f), StrokePoint(0.54f, 0.52f, 0.7f))
            ),
            CanvasStroke(
                id = "seg_marker_1",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFFE91E63L,
                baseSize = 20f,
                points = listOf(StrokePoint(0.43f, 0.53f, 0.7f), StrokePoint(0.56f, 0.55f, 0.7f))
            )
        )
        val view = createView(
            width = 1000,
            height = 1000,
            strokes = strokes,
            selectedLassoIds = strokes.map { it.id }.toSet(),
            photos = listOf(photo),
            selectedLassoPhotoIds = setOf(photo.id)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)
        val scratch = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            // First frame bakes 4 tight-bounds segment snapshots without allocating a single unused snapshot bitmap
            view.draw(scratchCanvas)
            assertEquals(1, view.totalLassoSnapshotBakesForTest)
            assertEquals(4, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals(4, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertFalse(
                "Mixed photo + <=8 segments must use segmented snapshot cache instead of direct draw",
                view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest()
            )
            assertNull(
                "Segmented snapshot mode must not allocate an unused single snapshot bitmap",
                view.getLassoLiftedSnapshotBitmapForTest()
            )
            assertEquals(0, view.totalLiftedDirectDrawsForTest)
            for (segBmp in view.getLassoLiftedSegmentSnapshotBitmapsForTest()) {
                assertFalse(segBmp.isRecycled)
                assertTrue(
                    "Each segment snapshot must be tight-bounded (< 400px on 1000px canvas), got ${segBmp.width}x${segBmp.height}",
                    segBmp.width < 400 && segBmp.height < 400
                )
            }

            // 20 single-finger drag frames
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 480f, 480f)))
            for (frame in 1..20) {
                dispatchAndRecycle(
                    view,
                    pointerEvent(t0, t0 + frame * 16L, MotionEvent.ACTION_MOVE, Triple(0, 480f + frame * 3f, 480f + frame * 2f))
                )
                view.draw(scratchCanvas)
            }
            assertEquals("Drag frames must hit segmented snapshot cache without re-baking", 1, view.totalLassoSnapshotBakesForTest)
            assertEquals("Drag frames must not re-render strokes", 4, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals(0, view.totalLiftedDirectDrawsForTest)

            // 20 two-finger pinch-scale + rotate frames
            val t1 = t0 + 500L
            dispatchAndRecycle(
                view,
                pointerEvent(
                    t0,
                    t1,
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    Triple(0, 500f, 520f),
                    Triple(1, 600f, 520f)
                )
            )
            for (frame in 1..20) {
                val angle = frame * 0.04f
                val halfSpan = 50f + frame * 1.5f
                val dx = cos(angle) * halfSpan
                val dy = sin(angle) * halfSpan
                dispatchAndRecycle(
                    view,
                    pointerEvent(
                        t0,
                        t1 + frame * 16L,
                        MotionEvent.ACTION_MOVE,
                        Triple(0, 550f - dx, 520f - dy),
                        Triple(1, 550f + dx, 520f + dy)
                    )
                )
                view.draw(scratchCanvas)
            }
            assertEquals("Scale/rotate frames must hit segmented snapshot cache without re-baking", 1, view.totalLassoSnapshotBakesForTest)
            assertEquals("Scale/rotate frames must not re-render strokes", 4, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals(0, view.totalLiftedDirectDrawsForTest)
        } finally {
            scratch.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun mixedPhotoAndMultiSegmentOpticalStrokes_segmentedSnapshot_matchesDirectOpticalCompositing() {
        val photoColor = Color.rgb(120, 220, 240)
        val photoFile = createSolidPhotoFile("lasso_seg_equiv_photo.png", photoColor)
        val photo = CollagePhotoItem(
            id = "photo_eq",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.44f,
            aspectRatio = 1.0f
        )
        val basePen = CanvasStroke(
            id = "eq_pen_base",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1A1A1AL,
            baseSize = 26f,
            points = listOf(StrokePoint(0.36f, 0.46f, 0.8f), StrokePoint(0.64f, 0.46f, 0.8f))
        )
        val midMarker = CanvasStroke(
            id = "eq_marker_mid",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFFFEB3BL,
            baseSize = 44f,
            points = listOf(StrokePoint(0.36f, 0.50f, 0.8f), StrokePoint(0.64f, 0.50f, 0.8f))
        )
        val topPen = CanvasStroke(
            id = "eq_pen_top",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1565C0L,
            baseSize = 22f,
            points = listOf(StrokePoint(0.50f, 0.40f, 0.8f), StrokePoint(0.50f, 0.60f, 0.8f))
        )
        val strokes = listOf(basePen, midMarker, topPen)
        val lassoOutline = listOf(
            NormalizedPoint(0.25f, 0.25f),
            NormalizedPoint(0.75f, 0.25f),
            NormalizedPoint(0.75f, 0.75f),
            NormalizedPoint(0.25f, 0.75f)
        )

        val view = createView(
            width = 500,
            height = 500,
            strokes = strokes,
            selectedLassoIds = emptySet(),
            photos = listOf(photo),
            selectedLassoPhotoIds = emptySet(),
            grainEnabled = false,
            pageBackgroundArgb = 0xFFFFFFFFL
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)

        val settledBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        val liftedCachedBmp = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
        try {
            // 1. Settled dry-ink reference render (photo + normal -> optical multiply -> normal)
            view.draw(Canvas(settledBmp))

            // 2. Lifted segmented snapshot render over lifted photo
            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = strokes.map { it.id }.toSet(),
                selectedLassoPolygon = lassoOutline,
                photos = listOf(photo),
                selectedLassoPhotoIds = setOf(photo.id),
                grainEnabled = false,
                pageBackgroundArgb = 0xFFFFFFFFL
            )
            view.draw(Canvas(liftedCachedBmp))

            assertEquals(3, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertFalse(view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest())

            // Sample 1: yellow marker over cyan photo (left of vertical top pen, at x=200, y=250):
            // optical multiply must produce greenish tint (blue attenuated, red/green preserved), matching settled
            val markerOverPhotoSettled = settledBmp.getPixel(200, 250)
            val markerOverPhotoLifted = liftedCachedBmp.getPixel(200, 250)
            assertTrue(
                "Optical multiply marker over cyan photo must match settled render " +
                    "(settled=#${Integer.toHexString(markerOverPhotoSettled)}, lifted=#${Integer.toHexString(markerOverPhotoLifted)})",
                maxChannelDiff(markerOverPhotoSettled, markerOverPhotoLifted) <= 18
            )
            assertTrue(
                "Yellow marker multiplied over cyan photo must suppress blue channel relative to raw photo",
                Color.blue(markerOverPhotoLifted) < Color.blue(photoColor) - 40
            )

            // Sample 2: opaque blue top pen crossing over yellow marker & photo at center (250, 250):
            // top normal segment must cover the optical multiply segment opaquely in z-order
            val topPenSettled = settledBmp.getPixel(250, 250)
            val topPenLifted = liftedCachedBmp.getPixel(250, 250)
            assertTrue(
                "Top normal pen over optical multiply marker must match settled render " +
                    "(settled=#${Integer.toHexString(topPenSettled)}, lifted=#${Integer.toHexString(topPenLifted)})",
                maxChannelDiff(topPenSettled, topPenLifted) <= 18
            )
            assertTrue(
                "Top blue pen must remain distinctly blue over yellow marker",
                Color.blue(topPenLifted) > Color.red(topPenLifted) + 60
            )
        } finally {
            settledBmp.recycle()
            liftedCachedBmp.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun mixedPhotoAndMultiSegmentOpticalStrokesWithSmudge_dragPreparesSmudgeSourceOnce() {
        val photoFile = createSolidPhotoFile("lasso_seg_smudge_photo.png", Color.rgb(240, 210, 180))
        val photo = CollagePhotoItem(
            id = "photo_smudge",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.30f,
            aspectRatio = 1.0f
        )
        val strokes = listOf(
            CanvasStroke(
                id = "sm_pen",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 10f,
                points = listOf(StrokePoint(0.42f, 0.44f, 0.7f), StrokePoint(0.56f, 0.44f, 0.7f))
            ),
            CanvasStroke(
                id = "sm_wc",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF3A7CA5L,
                baseSize = 22f,
                points = listOf(StrokePoint(0.42f, 0.48f, 0.7f), StrokePoint(0.56f, 0.48f, 0.7f))
            ),
            CanvasStroke(
                id = "sm_smudge",
                tool = BrushTool.SMUDGE.name,
                colorArgb = 0xFF000000L,
                baseSize = 20f,
                points = listOf(StrokePoint(0.44f, 0.45f, 0.7f), StrokePoint(0.52f, 0.50f, 0.7f))
            )
        )
        val view = createView(
            width = 800,
            height = 800,
            strokes = strokes,
            selectedLassoIds = strokes.map { it.id }.toSet(),
            photos = listOf(photo),
            selectedLassoPhotoIds = setOf(photo.id)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)
        val scratch = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 400f, 400f)))
            for (frame in 1..15) {
                dispatchAndRecycle(
                    view,
                    pointerEvent(t0, t0 + frame * 16L, MotionEvent.ACTION_MOVE, Triple(0, 400f + frame * 2f, 400f + frame * 2f))
                )
                view.draw(scratchCanvas)
            }
            assertEquals(3, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertEquals(1, view.totalLassoSnapshotBakesForTest)
            assertEquals(3, view.totalLassoSnapshotStrokesRenderedForTest)
            assertEquals("Smudge source bitmap must be prepared only once", 1, view.totalLassoSmudgeSourcePreparesForTest)
            assertEquals(0, view.totalLiftedDirectDrawsForTest)
        } finally {
            scratch.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun mixedPhotoAndOverBudgetSegments_fallsBackToBoundedSaveLayerWithoutPerFrameStrokeScan() {
        val photoFile = createSolidPhotoFile("lasso_seg_fallback_photo.png", Color.rgb(220, 235, 250))
        val photo = CollagePhotoItem(
            id = "photo_over",
            filePath = photoFile.absolutePath,
            centerX = 0.48f,
            centerY = 0.48f,
            widthNorm = 0.24f,
            aspectRatio = 1.0f
        )
        // Create MAX_CACHED_LIFTED_SEGMENTS + 1 alternating normal/optical segments in a small region
        val selectedStrokes = List(DrawingSurfaceView.MAX_CACHED_LIFTED_SEGMENTS + 1) { idx ->
            val tool = if (idx % 2 == 0) BrushTool.FOUNTAIN_PEN else BrushTool.WATERCOLOR
            val y = 0.44f + idx * 0.01f
            CanvasStroke(
                id = "over_$idx",
                tool = tool.name,
                colorArgb = if (idx % 2 == 0) 0xFF1F1C19L else 0xFF2B6CB0L,
                baseSize = 10f,
                points = listOf(StrokePoint(0.42f, y, 0.7f), StrokePoint(0.54f, y, 0.7f))
            )
        }
        // Plus 40 unselected background strokes on the page to verify we don't rescan all strokes per frame
        val unselectedStrokes = List(40) { idx ->
            CanvasStroke(
                id = "bg_$idx",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF888888L,
                baseSize = 6f,
                points = listOf(StrokePoint(0.05f, 0.05f + idx * 0.02f, 0.6f), StrokePoint(0.15f, 0.05f + idx * 0.02f, 0.6f))
            )
        }
        val view = createView(
            width = 1000,
            height = 1000,
            strokes = unselectedStrokes + selectedStrokes,
            selectedLassoIds = selectedStrokes.map { it.id }.toSet(),
            photos = listOf(photo),
            selectedLassoPhotoIds = setOf(photo.id)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)
        val scratch = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            val t0 = SystemClock.uptimeMillis()
            dispatchAndRecycle(view, pointerEvent(t0, t0, MotionEvent.ACTION_DOWN, Triple(0, 480f, 480f)))
            for (frame in 1..15) {
                dispatchAndRecycle(
                    view,
                    pointerEvent(t0, t0 + frame * 16L, MotionEvent.ACTION_MOVE, Triple(0, 480f + frame * 2f, 480f))
                )
                view.draw(scratchCanvas)
            }
            assertTrue(
                "Over-budget alternating segments must fall back to direct segmented draw",
                view.isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest()
            )
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertNull(view.getLassoLiftedSnapshotBitmapForTest())
            assertEquals(15, view.totalLiftedDirectDrawsForTest)
            assertEquals(
                "Fallback direct draw must reuse pre-filtered strokes without per-frame full-page scans",
                0,
                view.totalLiftedDirectStrokeScansForTest
            )
            val saveLayerBounds = view.lastLiftedDirectSaveLayerBoundsForTest
            assertNotNull("Fallback saveLayer must be bounded to a tight RectF instead of null", saveLayerBounds)
            assertTrue(
                "Fallback saveLayer bounds must be tightly cropped (< 400px on 1000px canvas), got ${saveLayerBounds!!.width()}x${saveLayerBounds.height()}",
                saveLayerBounds.width() < 400f && saveLayerBounds.height() < 400f
            )
        } finally {
            scratch.recycle()
            photoFile.delete()
        }
    }

    @Test
    fun segmentedSnapshotBitmaps_recycledOnDeselectSizeChangeDetachAndSingleSnapshotTransition() {
        val photoFile = createSolidPhotoFile("lasso_seg_recycle_photo.png", Color.rgb(250, 230, 200))
        val photo = CollagePhotoItem(
            id = "photo_rec",
            filePath = photoFile.absolutePath,
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.25f,
            aspectRatio = 1.0f
        )
        val strokes = listOf(
            CanvasStroke(
                id = "rec_pen",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1C19L,
                baseSize = 10f,
                points = listOf(StrokePoint(0.42f, 0.45f, 0.7f), StrokePoint(0.55f, 0.45f, 0.7f))
            ),
            CanvasStroke(
                id = "rec_wc",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF3A7CA5L,
                baseSize = 20f,
                points = listOf(StrokePoint(0.42f, 0.52f, 0.7f), StrokePoint(0.55f, 0.52f, 0.7f))
            )
        )
        val selectedStrokeIds = strokes.map { it.id }.toSet()
        val view = createView(
            width = 800,
            height = 800,
            strokes = strokes,
            selectedLassoIds = selectedStrokeIds,
            photos = listOf(photo),
            selectedLassoPhotoIds = setOf(photo.id)
        )
        waitForPhotoDecoded(view, photoFile.absolutePath)
        val scratch = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)
        try {
            // 1. Initial segmented bake -> transition to non-photo selection recycles old segment bitmaps
            view.draw(scratchCanvas)
            val segBitmapsBeforeTransition = view.getLassoLiftedSegmentSnapshotBitmapsForTest()
            assertEquals(2, segBitmapsBeforeTransition.size)
            assertTrue(segBitmapsBeforeTransition.all { !it.isRecycled })

            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = selectedStrokeIds,
                photos = listOf(photo),
                selectedLassoPhotoIds = emptySet()
            )
            view.draw(scratchCanvas)
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertTrue(
                "Transitioning from segmented photo cache to single snapshot must recycle segment bitmaps",
                segBitmapsBeforeTransition.all { it.isRecycled }
            )
            assertNotNull(view.getLassoLiftedSnapshotBitmapForTest())

            // 2. Re-enter segmented mode -> deselect recycles all segment bitmaps
            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = selectedStrokeIds,
                photos = listOf(photo),
                selectedLassoPhotoIds = setOf(photo.id)
            )
            view.draw(scratchCanvas)
            val segBitmapsBeforeDeselect = view.getLassoLiftedSegmentSnapshotBitmapsForTest()
            assertEquals(2, segBitmapsBeforeDeselect.size)

            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = emptySet(),
                photos = listOf(photo),
                selectedLassoPhotoIds = emptySet()
            )
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertTrue("Deselecting lasso must recycle all segment bitmaps", segBitmapsBeforeDeselect.all { it.isRecycled })

            // 3. Re-enter segmented mode -> onSizeChanged recycles all segment bitmaps
            syncState(
                view = view,
                strokes = strokes,
                selectedLassoIds = selectedStrokeIds,
                photos = listOf(photo),
                selectedLassoPhotoIds = setOf(photo.id)
            )
            view.draw(scratchCanvas)
            val segBitmapsBeforeResize = view.getLassoLiftedSegmentSnapshotBitmapsForTest()
            assertEquals(2, segBitmapsBeforeResize.size)

            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(640, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(640, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 640, 640)
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertTrue("onSizeChanged must recycle all segment bitmaps", segBitmapsBeforeResize.all { it.isRecycled })

            // 4. Re-bake after resize -> onDetachedFromWindow recycles all segment bitmaps
            view.draw(scratchCanvas)
            val segBitmapsBeforeDetach = view.getLassoLiftedSegmentSnapshotBitmapsForTest()
            assertEquals(2, segBitmapsBeforeDetach.size)

            val detachMethod = android.view.View::class.java.getDeclaredMethod("onDetachedFromWindow")
            detachMethod.isAccessible = true
            detachMethod.invoke(view)
            assertEquals(0, view.getLassoLiftedSegmentSnapshotCountForTest())
            assertTrue("onDetachedFromWindow must recycle all segment bitmaps", segBitmapsBeforeDetach.all { it.isRecycled })
        } finally {
            scratch.recycle()
            photoFile.delete()
        }
    }
}
