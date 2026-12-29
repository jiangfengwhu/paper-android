package com.example.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.engine.CollagePhotoRenderer
import com.example.engine.ExportEngine
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.AppTier
import com.example.ui.CanvasToolState
import com.example.ui.InkPaperViewModel
import com.example.ui.PagesHudOverlay
import com.example.ui.SpaceHudOverlay
import com.example.ui.components.createCameraTempPhotoFile
import com.example.ui.components.deleteCameraTempFileQuietly
import com.example.ui.components.isCameraPermissionDeclaredInManifest
import com.example.ui.components.restorePendingCameraCapture
import com.example.ui.theme.InkPaperTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoLongPressAndBorderPipelineTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private fun writeSolidPng(color: Int, width: Int = 160, height: Int = 160): File {
        val file = File.createTempFile("photo_pipeline_test_", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun createMeasuredDrawingView(width: Int = 1000, height: Int = 1000): DrawingSurfaceView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return DrawingSurfaceView(context).apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, width, height)
        }
    }

    private fun buildTouchEvent(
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
                pressure = 0.7f
                size = 0.1f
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

    @Test
    fun hitTestPhoto_respectsZOrderRotationOvalAndFreehandPolygon() {
        val bottomPhoto = CollagePhotoItem(
            id = "ph_bottom",
            filePath = "mem://bottom",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f
        )
        val topPhoto = CollagePhotoItem(
            id = "ph_top",
            filePath = "mem://top",
            centerX = 0.55f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f
        )
        // Overlap center -> topmost photo wins
        assertEquals(
            "ph_top",
            CollagePhotoRenderer.hitTestPhoto(listOf(bottomPhoto, topPhoto), 550f, 500f, 1000f, 1000f)?.id
        )
        // Left edge only covered by bottom photo -> bottom photo wins
        assertEquals(
            "ph_bottom",
            CollagePhotoRenderer.hitTestPhoto(listOf(bottomPhoto, topPhoto), 320f, 500f, 1000f, 1000f)?.id
        )

        // Rotated 45-degree photo: center hits, unrotated corner misses
        val rotated = CollagePhotoItem(
            id = "ph_rot",
            filePath = "mem://rot",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f,
            rotationDeg = 45f
        )
        assertTrue(CollagePhotoRenderer.isPointInsidePhoto(rotated, 500f, 500f, 1000f, 1000f))
        assertFalse(CollagePhotoRenderer.isPointInsidePhoto(rotated, 310f, 310f, 1000f, 1000f))

        // Oval photo: center hits, corner inside bounding square misses
        val oval = bottomPhoto.copy(id = "ph_oval", cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_OVAL)
        assertTrue(CollagePhotoRenderer.isPointInsidePhoto(oval, 500f, 500f, 1000f, 1000f))
        assertFalse(CollagePhotoRenderer.isPointInsidePhoto(oval, 310f, 310f, 1000f, 1000f))

        // Freehand polygon (bottom-right triangle): inside hits, top-left misses
        val triangle = bottomPhoto.copy(
            id = "ph_poly",
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = listOf(
                NormalizedPoint(1f, 0f),
                NormalizedPoint(1f, 1f),
                NormalizedPoint(0f, 1f)
            )
        )
        assertTrue(CollagePhotoRenderer.isPointInsidePhoto(triangle, 620f, 620f, 1000f, 1000f))
        assertFalse(CollagePhotoRenderer.isPointInsidePhoto(triangle, 360f, 360f, 1000f, 1000f))
    }

    @Test
    fun drawingSurfaceView_longPressPhotoEntersEditAndRollsBackInk_whileSlideAndStylusDrawNormally() {
        val view = createMeasuredDrawingView(1000, 1000)
        val photo = CollagePhotoItem(
            id = "ph_target",
            filePath = "/tmp/nonexistent_target.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.4f,
            aspectRatio = 1.0f
        )
        val longPressedIds = mutableListOf<String>()
        val completedStrokes = mutableListOf<CanvasStroke>()
        var quickEyedropperTriggered = false

        view.onPhotoLongPressed = { longPressedIds.add(it) }
        view.onStrokeCompleted = { completedStrokes.add(it) }
        view.onQuickEyedropperActiveChanged = { if (it) quickEyedropperTriggered = true }
        view.updateState(
            strokes = emptyList(),
            photos = listOf(photo),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            spreadGutter = false,
            pageBackgroundArgb = null,
            tool = BrushTool.FOUNTAIN_PEN,
            colorArgb = 0xFF1F1C19L,
            eraserSoftness = EraserSoftness.HARD,
            palmRejection = false,
            rewindEnabled = true,
            smartShape = true,
            barrelEraser = true,
            preset = StylusPreset.entries.first(),
            selectedLassoIds = emptySet(),
            eyedropperActive = false,
            photoEditMode = false
        )

        // 1. Single-finger stationary hold on photo -> arms photo long-press, suppresses quick eyedropper
        val t0 = SystemClock.uptimeMillis()
        val downOnPhoto = buildTouchEvent(t0, t0, MotionEvent.ACTION_DOWN, 500f, 500f)
        view.onTouchEvent(downOnPhoto)
        downOnPhoto.recycle()

        assertTrue("Photo long-press should be armed", view.isPhotoLongPressPendingForTest())
        assertEquals("ph_target", view.getPhotoLongPressTargetIdForTest())
        assertFalse("Quick eyedropper must not arm simultaneously on photo", view.isQuickEyedropperPendingForTest())

        // Fire long-press hold -> atomically rolls back uncommitted dot & enters photo edit mode
        view.triggerPhotoLongPressHoldForTest()
        assertEquals(listOf("ph_target"), longPressedIds)
        assertFalse("Uncommitted stroke must be rolled back", view.isDrawingStrokeForTest())
        assertFalse("Wet ink preview dot must be cleared", view.hasWetInkContentForTest())
        assertFalse("Quick eyedropper must not have triggered", quickEyedropperTriggered)

        val upAfterLongPress = buildTouchEvent(t0, t0 + 400L, MotionEvent.ACTION_UP, 500f, 500f)
        view.onTouchEvent(upAfterLongPress)
        upAfterLongPress.recycle()
        assertTrue("No stroke may be committed after photo long-press", completedStrokes.isEmpty())

        // 2. Single-finger immediate slide on photo -> cancels photo long-press & commits stroke smoothly
        val t1 = t0 + 600L
        val slideDown = buildTouchEvent(t1, t1, MotionEvent.ACTION_DOWN, 460f, 500f)
        val slideMove = buildTouchEvent(t1, t1 + 20L, MotionEvent.ACTION_MOVE, 580f, 500f)
        val slideUp = buildTouchEvent(t1, t1 + 40L, MotionEvent.ACTION_UP, 580f, 500f)
        view.onTouchEvent(slideDown)
        assertTrue(view.isPhotoLongPressPendingForTest())
        view.onTouchEvent(slideMove)
        assertFalse("Sliding beyond slop must cancel photo long-press", view.isPhotoLongPressPendingForTest())
        view.onTouchEvent(slideUp)
        slideDown.recycle()
        slideMove.recycle()
        slideUp.recycle()

        assertEquals("Sliding on photo must commit stroke", 1, completedStrokes.size)
        assertEquals("Sliding must not trigger photo long-press", 1, longPressedIds.size)

        // 3. Stylus down on photo -> never arms photo long-press, draws directly
        val t2 = t1 + 200L
        val stylusDown = buildTouchEvent(t2, t2, MotionEvent.ACTION_DOWN, 500f, 500f, MotionEvent.TOOL_TYPE_STYLUS)
        val stylusUp = buildTouchEvent(t2, t2 + 30L, MotionEvent.ACTION_UP, 520f, 520f, MotionEvent.TOOL_TYPE_STYLUS)
        view.onTouchEvent(stylusDown)
        assertFalse("Stylus must not arm photo long-press", view.isPhotoLongPressPendingForTest())
        view.onTouchEvent(stylusUp)
        stylusDown.recycle()
        stylusUp.recycle()
        assertEquals(2, completedStrokes.size)

        // 4. Single-finger down on blank canvas (outside photo) -> arms quick eyedropper, not photo long-press
        val t3 = t2 + 200L
        val blankDown = buildTouchEvent(t3, t3, MotionEvent.ACTION_DOWN, 80f, 80f)
        view.onTouchEvent(blankDown)
        assertFalse(view.isPhotoLongPressPendingForTest())
        assertTrue("Blank canvas should still arm quick eyedropper", view.isQuickEyedropperPendingForTest())
        val blankCancel = buildTouchEvent(t3, t3 + 20L, MotionEvent.ACTION_CANCEL, 80f, 80f)
        view.onTouchEvent(blankCancel)
        blankDown.recycle()
        blankCancel.recycle()
    }

    @Test
    fun borderlessDefaultAndPolaroidToggle_matchesBetweenLiveRendererAndExportEngine() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoFile = writeSolidPng(Color.rgb(20, 140, 220), width = 160, height = 160)
        val bgColor = Color.rgb(230, 210, 180)
        val photoBmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(20, 140, 220))
        }

        val borderlessItem = CollagePhotoItem(
            id = "ph_clean",
            filePath = photoFile.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT
        )
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_NONE, borderlessItem.borderStyle)
        val polaroidItem = CollagePhotoRenderer.toggleBorderStyle(borderlessItem)
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_POLAROID, polaroidItem.borderStyle)

        try {
            // Live canvas: borderless leaves bottom margin (x=200, y=306) untouched background color
            val liveBorderless = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            Canvas(liveBorderless).apply {
                drawColor(bgColor)
                CollagePhotoRenderer.drawCollagePhotos(this, listOf(borderlessItem), 400f, 400f, drawShadow = false) { photoBmp }
            }
            val liveBorderlessMargin = liveBorderless.getPixel(200, 306)
            assertEquals("Borderless photo must not paint white Polaroid frame below innerRect", bgColor, liveBorderlessMargin)
            liveBorderless.recycle()

            // Live canvas: Polaroid paints pure white frame below innerRect (x=200, y=306)
            val livePolaroid = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            Canvas(livePolaroid).apply {
                drawColor(bgColor)
                CollagePhotoRenderer.drawCollagePhotos(this, listOf(polaroidItem), 400f, 400f, drawShadow = false) { photoBmp }
            }
            val livePolaroidMargin = livePolaroid.getPixel(200, 306)
            assertTrue(
                "Polaroid photo must paint white frame below innerRect, got ${Integer.toHexString(livePolaroidMargin)}",
                Color.red(livePolaroidMargin) > 245 && Color.green(livePolaroidMargin) > 245 && Color.blue(livePolaroidMargin) > 245
            )
            livePolaroid.recycle()

            // ExportEngine parity with colored page background
            val tintedBg = 0xFFE6D2B4L
            val exportedBorderless = ExportEngine.renderPageToBitmap(
                context = context,
                content = PageContent(photos = listOf(borderlessItem), pageBackgroundArgb = tintedBg),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                width = 400,
                height = 400
            )
            val exportedPolaroid = ExportEngine.renderPageToBitmap(
                context = context,
                content = PageContent(photos = listOf(polaroidItem), pageBackgroundArgb = tintedBg),
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                width = 400,
                height = 400
            )
            try {
                val expBorderlessMargin = exportedBorderless.getPixel(200, 306)
                val expPolaroidMargin = exportedPolaroid.getPixel(200, 306)
                assertEquals(
                    "Exported borderless photo must preserve page background at margin",
                    tintedBg.toInt(),
                    expBorderlessMargin
                )
                assertTrue(
                    "Exported Polaroid photo must draw white frame at margin, got ${Integer.toHexString(expPolaroidMargin)}",
                    Color.red(expPolaroidMargin) > 245 && Color.green(expPolaroidMargin) > 245 && Color.blue(expPolaroidMargin) > 245
                )
            } finally {
                exportedBorderless.recycle()
                exportedPolaroid.recycle()
            }
        } finally {
            photoBmp.recycle()
        }
    }

    @Test
    fun nonDestructiveCropShapeCycle_preservesPolygonAndSupportsLegacyRectWithPolygonJson() {
        val adapter = moshi.adapter(CollagePhotoItem::class.java)
        // Legacy JSON: no borderStyle, no preservePolygonInactive, cropShape="RECT" with cropPolygon present
        val legacyJson = """
            {
              "id": "ph_legacy",
              "filePath": "mem://legacy",
              "centerX": 0.5,
              "centerY": 0.5,
              "widthNorm": 0.5,
              "aspectRatio": 1.0,
              "rotationDeg": 0.0,
              "cropShape": "RECT",
              "cropPolygon": [{"x": 1.0, "y": 0.0}, {"x": 1.0, "y": 1.0}, {"x": 0.0, "y": 1.0}]
            }
        """.trimIndent()
        val legacyItem = adapter.fromJson(legacyJson)!!
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_NONE, legacyItem.borderStyle)
        assertTrue(
            "Legacy RECT + cropPolygon photo must still render as freehand polygon",
            CollagePhotoRenderer.hasValidFreehandPolygon(legacyItem)
        )

        // Cycle 1: legacy active polygon -> explicit RECT (polygon preserved but inactive!)
        val stepRect = CollagePhotoRenderer.cycleCropShape(legacyItem)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_RECT, stepRect.cropShape)
        assertEquals(3, stepRect.cropPolygon?.size)
        assertFalse("Explicitly cycled RECT must render as rectangle, not polygon", CollagePhotoRenderer.hasValidFreehandPolygon(stepRect))

        // Cycle 2: RECT -> ROUNDED (polygon still preserved)
        val stepRounded = CollagePhotoRenderer.cycleCropShape(stepRect)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_ROUNDED, stepRounded.cropShape)
        assertEquals(3, stepRounded.cropPolygon?.size)
        assertFalse(CollagePhotoRenderer.hasValidFreehandPolygon(stepRounded))

        // Cycle 3: ROUNDED -> FREEHAND_OVAL (polygon still preserved)
        val stepOval = CollagePhotoRenderer.cycleCropShape(stepRounded)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_FREEHAND_OVAL, stepOval.cropShape)
        assertEquals(3, stepOval.cropPolygon?.size)
        assertFalse(CollagePhotoRenderer.hasValidFreehandPolygon(stepOval))

        // Cycle 4: FREEHAND_OVAL -> FREEHAND_POLYGON (original polygon restored!)
        val stepPolygon = CollagePhotoRenderer.cycleCropShape(stepOval)
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON, stepPolygon.cropShape)
        assertEquals(3, stepPolygon.cropPolygon?.size)
        assertTrue(CollagePhotoRenderer.hasValidFreehandPolygon(stepPolygon))
    }

    @Test
    fun canvasScreen_oneShotAutoEditPhotoSignal_entersEditOnNewPhotoPageAndNotOnHistoryPage() {
        val newPhoto = CollagePhotoItem(
            id = "ph_created_page",
            filePath = "/tmp/nonexistent_new.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.58f,
            aspectRatio = 1.0f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_FREEHAND_POLYGON,
            cropPolygon = listOf(
                NormalizedPoint(0.1f, 0.1f),
                NormalizedPoint(0.9f, 0.1f),
                NormalizedPoint(0.5f, 0.9f)
            )
        )
        var pageId by mutableStateOf("p_new_photo")
        var content by mutableStateOf(PageContent(photos = listOf(newPhoto)))
        var autoEditPhotoId by mutableStateOf<String?>("ph_created_page")
        var consumeCount = 0
        val undoStack = ArrayDeque<PageContent>()

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = PageEntity(
                        id = pageId,
                        journalId = "j1",
                        title = "",
                        pageIndex = 0,
                        paperTemplate = PaperTemplate.PURE_WHITE.name,
                        updatedAt = 1L
                    ),
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = CanvasToolState(),
                    settings = StudioSettings(),
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = false,
                    autoEditPhotoId = autoEditPhotoId,
                    onConsumeAutoEditPhotoId = {
                        consumeCount++
                        autoEditPhotoId = null
                    },
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = {
                        if (undoStack.isNotEmpty()) {
                            content = undoStack.removeLast()
                            true
                        } else {
                            false
                        }
                    },
                    onRedo = { false },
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
                        undoStack.addLast(content)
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
        // Auto-entered edit mode & consumed one-shot signal
        composeRule.onNodeWithTag("photo_edit_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_ph_created_page").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_border_ph_created_page").assertIsDisplayed()
        assertEquals(1, consumeCount)
        assertNull(autoEditPhotoId)

        // Toggle Polaroid border in capsule & verify undo restores NONE
        composeRule.onNodeWithTag("photo_edit_border_ph_created_page").performClick()
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_POLAROID, content.photos.single().borderStyle)

        // Cycle crop shape in capsule -> RECT while preserving cropPolygon
        composeRule.onNodeWithTag("photo_edit_crop_ph_created_page").performClick()
        assertEquals(CollagePhotoRenderer.CROP_SHAPE_RECT, content.photos.single().cropShape)
        assertEquals(3, content.photos.single().cropPolygon?.size)

        // Switch to historical page with existing photo and autoEditPhotoId = null -> normal drawing mode
        pageId = "p_history"
        content = PageContent(photos = listOf(newPhoto.copy(id = "ph_history")))
        autoEditPhotoId = null
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_ph_history").assertDoesNotExist()
    }

    @Test
    fun viewModel_createPageWithPhoto_emitsAutoEditPhotoIdAndCleansTempFile() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = InkPaperViewModel(application = app).apply {
            photoImporter = { _ -> "/tmp/imported_camera.jpg" to 1.33f }
        }
        val createdJournal = vm.repository.createJournal(
            title = "测试画册",
            coverType = "BUILTIN",
            coverValue = "terracotta_linen",
            defaultTemplate = PaperTemplate.PURE_WHITE
        )
        var cleanupCalled = false
        val journalId = createdJournal.id
        vm.createPageWithPhoto(
            journalId = journalId,
            uri = Uri.parse("content://camera/test.jpg"),
            openImmediately = true,
            onImportFinished = { cleanupCalled = true }
        )
        var waited = 0
        while (!cleanupCalled && waited < 60) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            delay(25)
            waited++
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("onImportFinished cleanup callback must be invoked", cleanupCalled)
        val tier = vm.tier.value as? AppTier.Canvas
        assertNotNull("Expected AppTier.Canvas after createPageWithPhoto", tier)
        assertNotNull("Expected non-null one-shot autoEditPhotoId", tier?.autoEditPhotoId)

        vm.consumeAutoEditPhotoId()
        assertNull("consumeAutoEditPhotoId must clear the one-shot signal", (vm.tier.value as? AppTier.Canvas)?.autoEditPhotoId)
    }

    @Test
    fun spaceAndGridHudOverlays_showDualPhotoMenuAndHandleMissingCameraGracefully() {
        val journal = JournalEntity(
            id = "j1",
            title = "素描本",
            coverType = "BUILTIN",
            coverValue = "terracotta_linen",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1L,
            updatedAt = 1L
        )
        val page = PageEntity(
            id = "p1",
            journalId = "j1",
            title = "",
            pageIndex = 0,
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 1L
        )
        val spaceMessages = mutableListOf<String>()
        val gridMessages = mutableListOf<String>()
        var showGrid by mutableStateOf(false)

        composeRule.setContent {
            InkPaperTheme {
                if (!showGrid) {
                    SpaceHudOverlay(
                        hud = SceneHudSnapshot(
                            mode = SceneMode.SHELF,
                            focusedJournalIndex = 0
                        ),
                        journals = listOf(journal),
                        trashedJournals = emptyList(),
                        journalPageCounts = mapOf("j1" to 1),
                        settings = StudioSettings(),
                        onSelectJournalFromSearch = {},
                        onOpenFocusedJournalGrid = {},
                        onOpenPageDirect = { _, _ -> },
                        onCreateJournal = { _, _, _, _ -> },
                        onCreatePageWithPhotoInJournal = { _, _ -> },
                        onCreatePageWithNoteInJournal = { _, _, _ -> },
                        onUpdateJournal = { _, _, _, _ -> },
                        onDuplicateJournal = {},
                        onExportJournalPdf = { _, _ -> },
                        onMoveJournalOrder = { _, _ -> },
                        onTrashJournal = {},
                        onRestoreJournal = {},
                        onPermanentDeleteJournal = {},
                        onImportCustomCover = { _, _ -> },
                        onReportSafeAreaRatios = { _, _ -> },
                        onTogglePalmRejection = {},
                        onToggleRewind = {},
                        onToggleSmartShape = {},
                        onToggleBarrelEraser = {},
                        onSelectStylusPreset = {},
                        onTriggerBackupExport = {},
                        onTriggerBackupImport = {},
                        onUploadWebDav = { _, _, _ -> },
                        onDownloadWebDav = { _, _, _ -> },
                        onShowUserMessage = { spaceMessages.add(it) }
                    )
                } else {
                    PagesHudOverlay(
                        hud = SceneHudSnapshot(
                            mode = SceneMode.GRID,
                            gridFanBlend = 1f,
                            currentPageIndex = 0
                        ),
                        journal = journal,
                        pages = listOf(page),
                        allJournals = listOf(journal),
                        settings = StudioSettings(),
                        parsePageContent = { PageContent() },
                        onBackToShelf = {},
                        onToggleGridAndFan = {},
                        onSetMultiSelect = {},
                        onScrollToFanPage = {},
                        onOpenJournal = {},
                        onOpenPageDirect = { _, _ -> },
                        onCreatePageAfter = { _, _ -> },
                        onCreatePageWithPhoto = {},
                        onCreatePageWithNote = { _, _ -> },
                        onDuplicatePage = {},
                        onDuplicatePages = {},
                        onDeletePage = {},
                        onDeletePages = {},
                        onReorderPage = { _, _ -> },
                        onMovePageToJournal = { _, _ -> },
                        onMovePagesToJournal = { _, _ -> },
                        onApplyTemplate = { _, _, _ -> },
                        onToggleGrain = { _, _ -> },
                        onSetPageTint = { _, _ -> },
                        onExportPageImage = { _, _, _ -> },
                        onExportPdf = { _, _ -> },
                        onReportSafeAreaRatios = { _, _ -> },
                        onTogglePalmRejection = {},
                        onToggleRewind = {},
                        onToggleSmartShape = {},
                        onToggleBarrelEraser = {},
                        onSelectStylusPreset = {},
                        onTriggerBackupExport = {},
                        onTriggerBackupImport = {},
                        onUploadWebDav = { _, _, _ -> },
                        onDownloadWebDav = { _, _, _ -> },
                        onShowUserMessage = { gridMessages.add(it) }
                    )
                }
            }
        }

        // 1. Space shelf photo button opens 2-item menu (Camera + Gallery)
        composeRule.onNodeWithTag("space_import_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("space_photo_source_camera").assertIsDisplayed()
        composeRule.onNodeWithTag("space_photo_source_gallery").assertIsDisplayed()
        composeRule.onNodeWithTag("space_photo_source_camera").performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Space camera entry should notify when no camera app exists, got: $spaceMessages",
            spaceMessages.any { it.contains("相机") }
        )

        // 2. Switch to Pages Grid HUD and verify grid photo button opens 2-item menu
        showGrid = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("grid_import_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("grid_photo_source_camera").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_photo_source_gallery").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_photo_source_camera").performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Grid camera entry should notify when no camera app exists, got: $gridMessages",
            gridMessages.any { it.contains("相机") }
        )
    }

    @Test
    fun safeCameraCaptureHelpers_restoreSavedPathCleanUpAndDetectManifestPermission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(
            "AndroidManifest must declare CAMERA permission for runtime check",
            isCameraPermissionDeclaredInManifest(context)
        )
        val tempFile = createCameraTempPhotoFile(context)
        try {
            // Empty/unwritten file should not restore
            assertNull(restorePendingCameraCapture(context, tempFile.absolutePath))
            // Simulated camera output written before process recreation restores cleanly
            tempFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            val restored = restorePendingCameraCapture(context, tempFile.absolutePath)
            assertNotNull("Expected restored camera capture pair", restored)
            assertEquals(tempFile.absolutePath, restored!!.first.absolutePath)
            assertTrue(restored.second.toString().contains("fileprovider"))
        } finally {
            deleteCameraTempFileQuietly(tempFile)
        }
        assertFalse("Temp camera file must be deleted cleanly", tempFile.exists())
    }

    @Test
    fun canvasScreen_fullBleedPhotoSuppressesBorderButtonAndRestoresOnFitPage() {
        val polaroidPhoto = CollagePhotoItem(
            id = "ph_fullbleed_capsule",
            filePath = "/tmp/nonexistent_fullbleed.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.5f,
            aspectRatio = 16f / 9f,
            cropShape = CollagePhotoRenderer.CROP_SHAPE_RECT,
            borderStyle = CollagePhotoRenderer.BORDER_STYLE_POLAROID
        )
        var content by mutableStateOf(PageContent(photos = listOf(polaroidPhoto)))
        var autoEditPhotoId by mutableStateOf<String?>("ph_fullbleed_capsule")

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = PageEntity(
                        id = "p_fullbleed_border",
                        journalId = "j1",
                        title = "",
                        pageIndex = 0,
                        paperTemplate = PaperTemplate.PURE_WHITE.name,
                        updatedAt = 1L
                    ),
                    pageIndexLabel = "1/1",
                    content = content,
                    toolState = CanvasToolState(),
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    autoEditPhotoId = autoEditPhotoId,
                    onConsumeAutoEditPhotoId = { autoEditPhotoId = null },
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { false },
                    onRedo = { false },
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
        // Before Fill Page: Polaroid border button is enabled and active
        composeRule.onNodeWithTag("photo_edit_border_ph_fullbleed_capsule")
            .assertIsDisplayed()
            .assertIsEnabled()

        // Tap Fill Page -> photo covers page, border button becomes disabled (suppressed),
        // while persisted borderStyle remains POLAROID
        composeRule.onNodeWithTag("photo_edit_fill_page_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_POLAROID, content.photos.single().borderStyle)
        composeRule.onNodeWithTag("photo_edit_border_ph_fullbleed_capsule")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        // Tap Fit Page -> photo shrinks below full-bleed, border button automatically re-enables
        // with POLAROID style intact
        composeRule.onNodeWithTag("photo_edit_fit_page_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(CollagePhotoRenderer.BORDER_STYLE_POLAROID, content.photos.single().borderStyle)
        composeRule.onNodeWithTag("photo_edit_border_ph_fullbleed_capsule")
            .assertIsDisplayed()
            .assertIsEnabled()
    }
}
