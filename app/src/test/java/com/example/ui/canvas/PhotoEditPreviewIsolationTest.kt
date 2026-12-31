package com.example.ui.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.ui.CanvasToolState
import com.example.ui.LocalHudRecompositionTracker
import com.example.ui.theme.InkPaperTheme
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoEditPreviewIsolationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun findDrawingSurfaceView(root: View): DrawingSurfaceView? {
        if (root is DrawingSurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findDrawingSurfaceView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun writeSolidPng(color: Int, width: Int = 180, height: Int = 180): File {
        val file = File.createTempFile("photo_preview_iso_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun createSurfaceView(width: Int = 400, height: Int = 400): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = DrawingSurfaceView(context)
        view.layout(0, 0, width, height)
        return view
    }

    private fun syncSurfaceState(
        view: DrawingSurfaceView,
        strokes: List<CanvasStroke> = emptyList(),
        photos: List<CollagePhotoItem> = emptyList(),
        photoEditMode: Boolean = true
    ) {
        view.updateState(
            strokes = strokes,
            photos = photos,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.WATERCOLOR,
            colorArgb = 0xFF2A6FDB,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = false,
            barrelEraser = true,
            preset = StylusPreset.STANDARD,
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            photoEditMode = photoEditMode
        )
    }

    private fun awaitAsyncPhotoDecode(view: DrawingSurfaceView, expectedPath: String) {
        val deadline = System.currentTimeMillis() + 3000L
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (view.getCachedPhotoBitmapsForTest().containsKey(expectedPath)) {
                return
            }
            Thread.sleep(10L)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun continuousDragZoomRotate_causesZeroRootNotesTopBarTrayAndUnselectedOverlayRecompositions() {
        val photo1 = CollagePhotoItem(
            id = "ph_unselected",
            filePath = "/tmp/nonexistent_ph_1.png",
            centerX = 0.25f,
            centerY = 0.28f,
            widthNorm = 0.26f,
            aspectRatio = 1.0f,
            rotationDeg = 0f
        )
        val photo2 = CollagePhotoItem(
            id = "ph_selected",
            filePath = "/tmp/nonexistent_ph_2.png",
            centerX = 0.55f,
            centerY = 0.52f,
            widthNorm = 0.36f,
            aspectRatio = 1.0f,
            rotationDeg = 0f
        )
        val note = CanvasTextNote(
            id = "note_1",
            text = "测试便签",
            x = 0.15f,
            y = 0.18f
        )
        var content by mutableStateOf(
            PageContent(
                photos = listOf(photo1, photo2),
                notes = listOf(note)
            )
        )
        val recompositionCounts = LinkedHashMap<String, Int>()
        val committedUpdates = mutableListOf<CollagePhotoItem>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    CanvasScreen(
                        page = PageEntity(
                            id = "page_iso_1",
                            journalId = "j_1",
                            pageIndex = 0,
                            title = "Page 1",
                            paperTemplate = PaperTemplate.PURE_WHITE.name,
                            updatedAt = 1000L
                        ),
                        pageIndexLabel = "1/1",
                        content = content,
                        toolState = CanvasToolState(),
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
                        onDuplicateLasso = {},
                        onDeleteLasso = {},
                        onTogglePalmRejection = {},
                        onApplyTemplate = { _, _ -> },
                        onToggleGrain = {},
                        onSetPageBackgroundTint = {},
                        onAddCollagePhoto = {},
                        onUpdateCollagePhoto = { updated ->
                            committedUpdates.add(updated)
                            content = content.copy(
                                photos = content.photos.map { if (it.id == updated.id) updated else it }
                            )
                        },
                        onDeleteCollagePhoto = {},
                        onSaveTextNote = { _, _, _, _, _, _ -> },
                        onMoveTextNote = { _, _, _ -> },
                        onDeleteTextNote = {},
                        onExportImage = { _, _ -> }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)
        assertNotNull("Expected DrawingSurfaceView in hierarchy", surfaceView)
        surfaceView!!

        // Enter Photo Edit Mode (auto-selects last photo: ph_selected)
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_frame_${photo2.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_capsule_${photo2.id}").assertIsDisplayed()

        val capsuleBoundsBefore = composeRule.onNodeWithTag("photo_edit_capsule_${photo2.id}").getBoundsInRoot()

        val rootBefore = recompositionCounts["CanvasScreenTopContainer"] ?: 0
        val notesBefore = recompositionCounts["FloatingTextNotesLayer"] ?: 0
        val topBarBefore = recompositionCounts["CanvasTopBar"] ?: 0
        val trayBefore = recompositionCounts["PhysicalToolTray"] ?: 0
        val unselectedOverlayBefore = recompositionCounts["PhotoEditSelectionOverlay_${photo1.id}"] ?: 0
        val updateStateBefore = surfaceView.updateStateCallCountForTest
        val syncCacheBefore = surfaceView.syncPhotoBitmapCacheCallCountForTest

        // Perform multi-step two-finger drag + pinch-zoom + rotate WITHOUT lifting yet
        composeRule.onNodeWithTag("photo_edit_frame_${photo2.id}").performTouchInput {
            val c = center
            down(0, c + Offset(-40f, 0f))
            down(1, c + Offset(40f, 0f))
            for (step in 1..12) {
                val angle = Math.toRadians(step * 4.0)
                val radius = 40f + step * 3f
                val dx = step * 6f
                val dy = step * 4f
                val p0 = c + Offset(dx - (cos(angle) * radius).toFloat(), dy - (sin(angle) * radius).toFloat())
                val p1 = c + Offset(dx + (cos(angle) * radius).toFloat(), dy + (sin(angle) * radius).toFloat())
                moveTo(0, p0)
                moveTo(1, p1)
                advanceEventTime(16L)
            }
        }
        composeRule.waitForIdle()

        // Mid-gesture assertions: live preview channel active, ZERO recompositions in root/notes/topBar/tray/unselected
        val livePreview = surfaceView.getLivePreviewPhotoForTest()
        assertNotNull("DrawingSurfaceView must receive live preview photo during gesture", livePreview)
        assertEquals(photo2.id, livePreview!!.id)
        assertTrue(
            "Live preview geometry should reflect drag/zoom/rotate",
            livePreview.centerX != photo2.centerX ||
                livePreview.widthNorm != photo2.widthNorm ||
                livePreview.rotationDeg != photo2.rotationDeg
        )

        val capsuleBoundsDuring = composeRule.onNodeWithTag("photo_edit_capsule_${photo2.id}").getBoundsInRoot()
        assertNotEquals(
            "PhotoEditFloatingCapsule should follow live preview during gesture",
            capsuleBoundsBefore,
            capsuleBoundsDuring
        )

        assertEquals(
            "CanvasScreen root recomposition count must be 0 during photo gesture",
            0,
            (recompositionCounts["CanvasScreenTopContainer"] ?: 0) - rootBefore
        )
        assertEquals(
            "FloatingTextNotesLayer recomposition count must be 0 during photo gesture",
            0,
            (recompositionCounts["FloatingTextNotesLayer"] ?: 0) - notesBefore
        )
        assertEquals(
            "CanvasTopBar recomposition count must be 0 during photo gesture",
            0,
            (recompositionCounts["CanvasTopBar"] ?: 0) - topBarBefore
        )
        assertEquals(
            "PhysicalToolTray recomposition count must be 0 during photo gesture",
            0,
            (recompositionCounts["PhysicalToolTray"] ?: 0) - trayBefore
        )
        assertEquals(
            "Unselected PhotoEditSelectionOverlay recomposition count must be 0 during photo gesture",
            0,
            (recompositionCounts["PhotoEditSelectionOverlay_${photo1.id}"] ?: 0) - unselectedOverlayBefore
        )
        assertEquals(
            "AndroidView.update / DrawingSurfaceView.updateState must not run during photo gesture",
            0,
            surfaceView.updateStateCallCountForTest - updateStateBefore
        )
        assertEquals(
            "syncPhotoBitmapCache must not run during photo gesture",
            0,
            surfaceView.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
        )
        assertEquals("No commit should happen before pointer up", 0, committedUpdates.size)

        // Release fingers to commit
        composeRule.onNodeWithTag("photo_edit_frame_${photo2.id}").performTouchInput {
            up(0)
            up(1)
        }
        composeRule.waitForIdle()

        assertNull("Live preview must be cleared after commit", surfaceView.getLivePreviewPhotoForTest())
        assertEquals("Exactly one commit expected after pointer up", 1, committedUpdates.size)
        assertEquals(
            "Commit with unchanged filePath set must not call syncPhotoBitmapCache",
            0,
            surfaceView.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
        )
    }

    @Test
    fun freehandCropShape_isMemoizedDuringPureTranslationAndRotation() {
        val polygon = listOf(
            NormalizedPoint(0.15f, 0.10f),
            NormalizedPoint(0.85f, 0.15f),
            NormalizedPoint(0.90f, 0.85f),
            NormalizedPoint(0.10f, 0.80f)
        )
        val freehandPhoto = CollagePhotoItem(
            id = "ph_freehand",
            filePath = "/tmp/nonexistent_freehand.png",
            centerX = 0.50f,
            centerY = 0.50f,
            widthNorm = 0.42f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "FREEHAND_POLYGON",
            cropPolygon = polygon,
            borderStyle = "POLAROID"
        )
        var content by mutableStateOf(PageContent(photos = listOf(freehandPhoto)))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = CanvasToolState(),
                    settings = StudioSettings(),
                    canUndo = false,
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
                    onDuplicateLasso = {},
                    onDeleteLasso = {},
                    onTogglePalmRejection = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageBackgroundTint = {},
                    onAddCollagePhoto = {},
                    onUpdateCollagePhoto = { updated ->
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                    },
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_frame_${freehandPhoto.id}").assertIsDisplayed()

        val buildsAfterEnter = freehandSelectionShapeBuildCountForTest

        // Pure single-finger drag (translation)
        composeRule.onNodeWithTag("photo_edit_frame_${freehandPhoto.id}").performTouchInput {
            down(center)
            for (step in 1..10) {
                moveBy(Offset(8f, 6f))
                advanceEventTime(16L)
            }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Pure translation must not rebuild freehand GenericShape",
            0,
            freehandSelectionShapeBuildCountForTest - buildsAfterEnter
        )

        // Pure two-finger rotation (simultaneous pointer updates at constant radius -> zoomChange == 1f)
        composeRule.onNodeWithTag("photo_edit_frame_${freehandPhoto.id}").performTouchInput {
            val c = center
            val radius = 60f
            down(0, c + Offset(-radius, 0f))
            down(1, c + Offset(radius, 0f))
            for (step in 1..10) {
                val angle = Math.toRadians(step * 6.0)
                val rx = (cos(angle) * radius).toFloat()
                val ry = (sin(angle) * radius).toFloat()
                updatePointerTo(0, c + Offset(-rx, -ry))
                updatePointerTo(1, c + Offset(rx, ry))
                move()
                advanceEventTime(16L)
            }
            up(0)
            up(1)
        }
        composeRule.waitForIdle()

        assertTrue(
            "Pure rotation should have updated rotationDeg",
            kotlin.math.abs(content.photos.first().rotationDeg) > 10f
        )
        assertEquals(
            "Pure rotation must not rebuild freehand GenericShape",
            0,
            freehandSelectionShapeBuildCountForTest - buildsAfterEnter
        )

        // Verify widthNorm change (which alters borderPx) DOES rebuild the shape
        content = content.copy(
            photos = listOf(content.photos.first().copy(widthNorm = 0.60f))
        )
        composeRule.waitForIdle()
        assertTrue(
            "Changing widthNorm / borderPx should rebuild freehand GenericShape",
            freehandSelectionShapeBuildCountForTest > buildsAfterEnter
        )
    }

    @Test
    fun drawingSurfaceView_livePreviewPreservesCheckpoints_skipsCacheSync_andRecoversOnCancelOrCommit() {
        val photoFile = writeSolidPng(Color.rgb(24, 175, 88))
        val secondPhotoFile = writeSolidPng(Color.rgb(210, 70, 50))
        val initialPhoto = CollagePhotoItem(
            id = "ph_wc",
            filePath = photoFile.absolutePath,
            centerX = 0.25f,
            centerY = 0.50f,
            widthNorm = 0.30f,
            aspectRatio = 1.0f,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
        // Create CHECKPOINT_INTERVAL watercolor strokes so optical-multiply double-buffer & checkpoints are active
        val strokes = (0 until DrawingSurfaceView.CHECKPOINT_INTERVAL).map { idx ->
            val y = 0.12f + (idx % 5) * 0.18f
            CanvasStroke(
                id = "wc_$idx",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFD62828L,
                baseSize = 26f,
                opacity = 0.65f,
                points = listOf(
                    StrokePoint(0.20f, y, 0.8f, timestamp = idx * 10L),
                    StrokePoint(0.80f, y, 0.8f, timestamp = idx * 10L + 5L)
                )
            )
        }

        val view = createSurfaceView(400, 400)
        syncSurfaceState(view, strokes = strokes, photos = listOf(initialPhoto), photoEditMode = true)
        awaitAsyncPhotoDecode(view, initialPhoto.filePath)

        val screen = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(screen)
        try {
            view.draw(canvas)

            val checkpointsBefore = view.getDryInkCheckpointDoubleBufferCountForTest()
            assertTrue("Expected at least 1 double-buffer checkpoint", checkpointsBefore >= 1)
            val checkpointBytesBefore = view.getDryInkCheckpointDoubleBufferBytesForTest()
            assertTrue("Expected positive checkpoint double-buffer bytes", checkpointBytesBefore > 0L)

            // Verify initial photo is at x=0.25, y=0.50 (green), while x=0.75, y=0.50 is white paper
            val origPosInitial = screen.getPixel((0.25f * 400).toInt(), (0.50f * 400).toInt())
            val targetPosInitial = screen.getPixel((0.75f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Initial photo should render green at original position, got ${Integer.toHexString(origPosInitial)}",
                Color.green(origPosInitial) > Color.red(origPosInitial) + 40
            )
            assertTrue(
                "Target position should initially be light paper, got ${Integer.toHexString(targetPosInitial)}",
                Color.red(targetPosInitial) > 200 && Color.green(targetPosInitial) > 200 && Color.blue(targetPosInitial) > 200
            )

            val syncCacheBefore = view.syncPhotoBitmapCacheCallCountForTest
            val invalidateCpBefore = view.invalidateDoubleBufferSnapshotsCallCountForTest

            // Stream 10 live preview updates moving photo from x=0.25 to x=0.75
            var movedPhoto = initialPhoto
            for (step in 1..10) {
                movedPhoto = initialPhoto.copy(centerX = 0.25f + step * 0.05f)
                view.setLivePreviewPhoto(movedPhoto)
                view.draw(canvas)
            }

            // During gesture: 0 cache syncs, 0 checkpoint invalidations, checkpoints preserved intact
            assertEquals(
                "setLivePreviewPhoto must not invoke syncPhotoBitmapCache",
                0,
                view.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
            )
            assertEquals(
                "setLivePreviewPhoto must not invoke invalidateDoubleBufferSnapshotsInCheckpoints",
                0,
                view.invalidateDoubleBufferSnapshotsCallCountForTest - invalidateCpBefore
            )
            assertEquals(
                "Dry-ink checkpoint double-buffer snapshots must stay intact during gesture",
                checkpointsBefore,
                view.getDryInkCheckpointDoubleBufferCountForTest()
            )
            assertEquals(
                "Checkpoint double-buffer bytes must remain unchanged during gesture",
                checkpointBytesBefore,
                view.getDryInkCheckpointDoubleBufferBytesForTest()
            )

            // Verify photo rendered at preview position x=0.75, y=0.58 (un-inked interior) and vacated x=0.25, y=0.58
            val targetPosPreview = screen.getPixel((0.75f * 400).toInt(), (0.58f * 400).toInt())
            val origPosPreview = screen.getPixel((0.25f * 400).toInt(), (0.58f * 400).toInt())
            assertTrue(
                "Live preview photo should render green at x=0.75, got ${Integer.toHexString(targetPosPreview)}",
                Color.green(targetPosPreview) > Color.red(targetPosPreview) + 40
            )
            assertTrue(
                "Original position x=0.25 should return to paper during preview, got ${Integer.toHexString(origPosPreview)}",
                Color.red(origPosPreview) > 200 && Color.green(origPosPreview) > 200 && Color.blue(origPosPreview) > 200
            )

            // Verify watercolor ink at y=0.48 (stroke idx 2: 0.12 + 2*0.18 = 0.48) still multiplies ABOVE photo
            val watercolorOverPreview = screen.getPixel((0.75f * 400).toInt(), (0.48f * 400).toInt())
            assertTrue(
                "Watercolor ink must still blend over live preview photo (darker green than un-inked photo)",
                Color.green(watercolorOverPreview) < Color.green(targetPosPreview)
            )

            // Cancel gesture -> clear live preview, restore original position, checkpoints STILL intact
            view.setLivePreviewPhoto(null)
            view.draw(canvas)

            assertEquals(
                "Clearing live preview on cancel must not invoke syncPhotoBitmapCache",
                0,
                view.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
            )
            assertEquals(
                "Clearing live preview on cancel must not invalidate checkpoint double-buffer snapshots",
                0,
                view.invalidateDoubleBufferSnapshotsCallCountForTest - invalidateCpBefore
            )
            assertEquals(
                "All checkpoint double-buffer snapshots must remain intact after cancel",
                checkpointsBefore,
                view.getDryInkCheckpointDoubleBufferCountForTest()
            )
            val origPosAfterCancel = screen.getPixel((0.25f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Canceling gesture must restore photo at original position, got ${Integer.toHexString(origPosAfterCancel)}",
                Color.green(origPosAfterCancel) > Color.red(origPosAfterCancel) + 40
            )

            // Commit geometry update via updateState (same filePath -> still 0 syncPhotoBitmapCache!)
            syncSurfaceState(view, strokes = strokes, photos = listOf(movedPhoto), photoEditMode = true)
            view.draw(canvas)

            assertEquals(
                "Committing photo geometry with unchanged filePath set must not call syncPhotoBitmapCache",
                0,
                view.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
            )
            assertTrue(
                "Committing photo geometry should invalidate stale checkpoint double-buffer snapshots",
                view.invalidateDoubleBufferSnapshotsCallCountForTest > invalidateCpBefore
            )
            val targetPosCommitted = screen.getPixel((0.75f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Committed photo should render at x=0.75, got ${Integer.toHexString(targetPosCommitted)}",
                Color.green(targetPosCommitted) > Color.red(targetPosCommitted) + 40
            )

            // Undo (restore initialPhoto) & Redo (re-apply movedPhoto) via updateState
            syncSurfaceState(view, strokes = strokes, photos = listOf(initialPhoto), photoEditMode = true)
            view.draw(canvas)
            val origPosUndo = screen.getPixel((0.25f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Undo must restore photo at original position",
                Color.green(origPosUndo) > Color.red(origPosUndo) + 40
            )

            syncSurfaceState(view, strokes = strokes, photos = listOf(movedPhoto), photoEditMode = true)
            view.draw(canvas)
            val targetPosRedo = screen.getPixel((0.75f * 400).toInt(), (0.50f * 400).toInt())
            assertTrue(
                "Redo must restore photo at committed position",
                Color.green(targetPosRedo) > Color.red(targetPosRedo) + 40
            )
            assertEquals(
                "Undo/Redo with unchanged filePath set must not call syncPhotoBitmapCache",
                0,
                view.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
            )

            // Adding a photo with a NEW filePath MUST trigger syncPhotoBitmapCache
            val secondPhoto = CollagePhotoItem(
                id = "ph_second",
                filePath = secondPhotoFile.absolutePath,
                centerX = 0.50f,
                centerY = 0.25f,
                widthNorm = 0.25f,
                aspectRatio = 1.0f
            )
            syncSurfaceState(view, strokes = strokes, photos = listOf(movedPhoto, secondPhoto), photoEditMode = true)
            assertEquals(
                "Adding a new photo filePath must invoke syncPhotoBitmapCache",
                1,
                view.syncPhotoBitmapCacheCallCountForTest - syncCacheBefore
            )
        } finally {
            screen.recycle()
        }
    }

    @Test
    fun exitingPhotoEditModePageSwitchDeleteAndReorder_clearLivePreviewState() {
        val photoA = CollagePhotoItem(
            id = "ph_a",
            filePath = "/tmp/nonexistent_a.png",
            centerX = 0.40f,
            centerY = 0.45f,
            widthNorm = 0.30f,
            aspectRatio = 1.0f
        )
        val photoB = CollagePhotoItem(
            id = "ph_b",
            filePath = "/tmp/nonexistent_b.png",
            centerX = 0.60f,
            centerY = 0.55f,
            widthNorm = 0.30f,
            aspectRatio = 1.0f
        )
        var pageId by mutableStateOf("page_1")
        var content by mutableStateOf(PageContent(photos = listOf(photoA, photoB)))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = PageEntity(
                        id = pageId,
                        journalId = "j_1",
                        pageIndex = 0,
                        title = "Page",
                        paperTemplate = PaperTemplate.PURE_WHITE.name,
                        updatedAt = 1000L
                    ),
                    pageIndexLabel = "1/2",
                    content = content,
                    toolState = CanvasToolState(),
                    settings = StudioSettings(),
                    canUndo = false,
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
                    onDuplicateLasso = {},
                    onDeleteLasso = {},
                    onTogglePalmRejection = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageBackgroundTint = {},
                    onAddCollagePhoto = {},
                    onUpdateCollagePhoto = { updated ->
                        content = content.copy(
                            photos = content.photos.map { if (it.id == updated.id) updated else it }
                        )
                    },
                    onDeleteCollagePhoto = { id ->
                        content = content.copy(photos = content.photos.filterNot { it.id == id })
                    },
                    onBringCollagePhotoToFront = { id ->
                        val target = content.photos.firstOrNull { it.id == id }
                        if (target != null) {
                            content = content.copy(photos = content.photos.filterNot { it.id == id } + target)
                        }
                    },
                    onSendCollagePhotoToBack = { id ->
                        val target = content.photos.firstOrNull { it.id == id }
                        if (target != null) {
                            content = content.copy(photos = listOf(target) + content.photos.filterNot { it.id == id })
                        }
                    },
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)!!

        // Enter photo edit mode
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 1. Reorder clears live preview
        composeRule.runOnIdle {
            surfaceView.setLivePreviewPhoto(photoB.copy(centerX = 0.72f))
        }
        assertNotNull(surfaceView.getLivePreviewPhotoForTest())
        composeRule.onNodeWithTag("photo_edit_send_back_${photoB.id}").performClick()
        composeRule.waitForIdle()
        assertNull("Reordering layer must clear live preview", surfaceView.getLivePreviewPhotoForTest())

        // 2. Exit photo edit mode clears live preview
        composeRule.runOnIdle {
            surfaceView.setLivePreviewPhoto(photoB.copy(centerX = 0.74f))
        }
        assertNotNull(surfaceView.getLivePreviewPhotoForTest())
        composeRule.onNodeWithTag("photo_edit_done_button").performClick()
        composeRule.waitForIdle()
        assertNull("Exiting photo edit mode must clear live preview", surfaceView.getLivePreviewPhotoForTest())

        // 3. Re-enter and delete photo clears live preview
        composeRule.onNodeWithTag("canvas_edit_photos_button").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            surfaceView.setLivePreviewPhoto(photoA.copy(centerX = 0.22f))
        }
        assertNotNull(surfaceView.getLivePreviewPhotoForTest())
        composeRule.onNodeWithTag("photo_edit_delete_${photoA.id}").performClick()
        composeRule.waitForIdle()
        assertNull("Deleting photo must clear live preview", surfaceView.getLivePreviewPhotoForTest())

        // 4. Page switch clears live preview
        composeRule.runOnIdle {
            surfaceView.setLivePreviewPhoto(photoB.copy(centerX = 0.80f))
        }
        assertNotNull(surfaceView.getLivePreviewPhotoForTest())
        pageId = "page_2"
        composeRule.waitForIdle()
        assertNull("Switching pageId must clear live preview", surfaceView.getLivePreviewPhotoForTest())
    }
}
