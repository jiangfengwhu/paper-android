package com.example.ui.canvas

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.CanvasLayerHost
import com.example.createMainCanvasCustomPaletteBindings
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.local.applyCustomPaletteFavoriteAdd
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine3d.Paper3DTextureView
import com.example.engine3d.Unified3DSceneController
import com.example.ui.AppTier
import com.example.ui.CanvasToolState
import com.example.ui.InkPaperViewModel
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class MainActivityWiringAndMixerAutoPageTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun mainActivityCustomPaletteBindings_delegatesAllCallbacksToViewModel() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = InkPaperViewModel(app, autoSeed = false)
        val settingsJob = launch(Dispatchers.Unconfined) {
            viewModel.settings.collect {}
        }

        val bindings = createMainCanvasCustomPaletteBindings(viewModel)
        val initialPages = viewModel.settings.value.customPalettePages.size

        // 1. Create custom palette page -> selects new page directly without fallback clamping
        bindings.onCreateCustomPalettePage()
        withTimeout(2_000) {
            while (viewModel.settings.value.customPalettePages.size < initialPages + 1) {
                delay(10)
            }
        }
        val newPageIdx = viewModel.settings.value.customPalettePages.lastIndex
        assertEquals(
            PaletteCatalog.curatedGroups.size + newPageIdx,
            viewModel.toolState.value.activePaletteIndex
        )

        // 2. Add color to the newly created custom palette page
        val colorA = 0xFF123456L
        bindings.onAddColorToCustomPalettePage(newPageIdx, colorA)
        withTimeout(2_000) {
            while (colorA !in viewModel.settings.value.customPalettePages.getOrNull(newPageIdx).orEmpty()) {
                delay(10)
            }
        }
        assertTrue(colorA in viewModel.settings.value.customPalettePages[newPageIdx])

        // 3. Replace color at slot 0 of the new page
        val colorB = 0xFF654321L
        bindings.onReplaceCustomPaletteColor(newPageIdx, 0, colorB)
        withTimeout(2_000) {
            while (colorB !in viewModel.settings.value.customPalettePages.getOrNull(newPageIdx).orEmpty()) {
                delay(10)
            }
        }
        assertEquals(colorB, viewModel.settings.value.customPalettePages[newPageIdx].firstOrNull())

        // 4. Remove color at slot 0 of the new page
        bindings.onRemoveCustomPaletteColor(newPageIdx, 0)
        withTimeout(2_000) {
            while (colorB in viewModel.settings.value.customPalettePages.getOrNull(newPageIdx).orEmpty()) {
                delay(10)
            }
        }
        assertTrue(viewModel.settings.value.customPalettePages[newPageIdx].isEmpty())

        // 5. Delete the newly created custom palette page -> clamps activePaletteIndex cleanly
        val expectedClampedIndex = PaletteCatalog.curatedGroups.size + initialPages - 1
        bindings.onDeleteCustomPalettePage(newPageIdx)
        withTimeout(2_000) {
            while (
                viewModel.settings.value.customPalettePages.size != initialPages ||
                viewModel.toolState.value.activePaletteIndex != expectedClampedIndex
            ) {
                delay(10)
            }
        }
        assertEquals(initialPages, viewModel.settings.value.customPalettePages.size)
        assertEquals(expectedClampedIndex, viewModel.toolState.value.activePaletteIndex)

        settingsJob.cancel()
    }

    @Test
    fun canvasScreen_withIsPageLoadingForwarded_suppressesPhotoEditModeForExistingPhotos() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = InkPaperViewModel(app, autoSeed = false)
        val bindings = createMainCanvasCustomPaletteBindings(viewModel)
        val page = PageEntity(
            id = "page_with_existing_photo",
            journalId = "journal_1",
            pageIndex = 0,
            title = "第 1 页",
            paperTemplate = "PURE_WHITE",
            updatedAt = 1_700_000_000_000L
        )
        val existingPhoto = CollagePhotoItem(
            id = "existing_photo_1",
            filePath = "/tmp/existing_photo_1.png",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 0.45f,
            aspectRatio = 1.0f,
            rotationDeg = 0f
        )

        var isPageLoading by mutableStateOf(true)
        var content by mutableStateOf(PageContent())

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(),
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    isPageLoading = isPageLoading,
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
                    onAddColorToCustomPalettePage = bindings.onAddColorToCustomPalettePage,
                    onReplaceCustomPaletteColor = bindings.onReplaceCustomPaletteColor,
                    onRemoveCustomPaletteColor = bindings.onRemoveCustomPaletteColor,
                    onCreateCustomPalettePage = bindings.onCreateCustomPalettePage,
                    onDeleteCustomPalettePage = bindings.onDeleteCustomPalettePage,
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
                    onUpdateCollagePhoto = {},
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        // Simulate async page load completing with an already-existing photo
        content = PageContent(photos = listOf(existingPhoto))
        isPageLoading = false
        composeRule.waitForIdle()

        // Existing photo baseline synced when isPageLoading became false -> must NOT enter edit mode
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_frame_existing_photo_1").assertDoesNotExist()
    }

    @Test
    fun inlineColorMixer_fullEightSlotsOverflow_autoSwitchesToNewPageAndShowsSavedSwatch() {
        val fullPage: List<Long?> = listOf(
            0xFFE63946L,
            0xFF457B9DL,
            0xFF2A9D8FL,
            0xFFE9C46AL,
            0xFFF4A261L,
            0xFF264653L,
            0xFF8ECAE6L,
            0xFF219EBCL
        )
        val newColor = 0xFF9B5DE5L
        var slotPages by mutableStateOf(listOf(fullPage))
        var selectedPageIndex by mutableIntStateOf(0)
        val selectedCallbacks = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = newColor,
                    favoriteColors = fullPage.filterNotNull(),
                    onColorChanged = {},
                    onSaveFavorite = {},
                    onClose = {},
                    customPaletteSlotPages = slotPages,
                    selectedCustomPageIndex = selectedPageIndex,
                    onSelectCustomPageIndex = { nextIdx ->
                        selectedCallbacks.add(nextIdx)
                        selectedPageIndex = nextIdx
                    },
                    onSaveFavoriteWithResult = { pageIdx, argb ->
                        val (updated, result) = applyCustomPaletteFavoriteAdd(
                            pages = slotPages,
                            pageIndex = pageIdx,
                            argb = argb
                        )
                        slotPages = updated
                        result
                    }
                )
            }
        }

        // Before save: single full page
        composeRule.onNodeWithTag("mixer_palette_slot_0").assertContentDescriptionEquals("色板槽位 1")
        composeRule.onNodeWithTag("mixer_palette_slot_7").assertContentDescriptionEquals("色板槽位 8")

        // Tap save -> overflows 8-slot page into page 2 slot 1 and auto-switches to page 2
        composeRule.onNodeWithTag("mixer_save_favorite_button").performClick()
        composeRule.waitForIdle()

        assertEquals(2, slotPages.size)
        assertEquals(newColor, slotPages[1][0])
        assertEquals(1, selectedPageIndex)
        assertTrue("Expected onSelectCustomPageIndex(1) to be invoked", 1 in selectedCallbacks)

        composeRule.onNodeWithTag("mixer_palette_page_indicator")
            .assertIsDisplayed()
            .assertTextContains("2/2")
        composeRule.onNodeWithTag("mixer_saved_feedback_badge")
            .assertIsDisplayed()
            .onChild()
            .assertTextContains("已存入第 2 页 · 槽位 1")
        composeRule.onNodeWithTag("mixer_palette_slot_0")
            .assertContentDescriptionEquals("色板槽位 1")
        composeRule.onNodeWithTag("mixer_palette_slot_1")
            .assertContentDescriptionEquals("空色板槽位 2")
    }

    @Test
    fun inlineColorMixer_fullEightSlotsAsyncOverflow_switchesToNewPageOnceExpandedPagesArrive() {
        val fullPage: List<Long?> = listOf(
            0xFF112233L,
            0xFF223344L,
            0xFF334455L,
            0xFF445566L,
            0xFF556677L,
            0xFF667788L,
            0xFF778899L,
            0xFF8899AAL
        )
        val newColor = 0xFFFF007FL
        var slotPages by mutableStateOf(listOf(fullPage))
        var selectedPageIndex by mutableIntStateOf(0)
        var pendingUpdatedPages: List<List<Long?>>? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = newColor,
                    favoriteColors = fullPage.filterNotNull(),
                    onColorChanged = {},
                    onSaveFavorite = {},
                    onClose = {},
                    customPaletteSlotPages = slotPages,
                    selectedCustomPageIndex = selectedPageIndex,
                    onSelectCustomPageIndex = { nextIdx ->
                        // Mimic InkPaperViewModel.selectPaletteGroup clamping to current page count
                        selectedPageIndex = nextIdx.coerceIn(0, slotPages.lastIndex)
                    },
                    onSaveFavoriteWithResult = { pageIdx, argb ->
                        val (updated, result) = applyCustomPaletteFavoriteAdd(
                            pages = slotPages,
                            pageIndex = pageIdx,
                            argb = argb
                        )
                        // Defer page list emission to simulate async DataStore write
                        pendingUpdatedPages = updated
                        result
                    }
                )
            }
        }

        // Click save while DataStore has not yet emitted the expanded 2-page list
        composeRule.onNodeWithTag("mixer_save_favorite_button").performClick()
        composeRule.waitForIdle()
        assertEquals(0, selectedPageIndex)

        // Now DataStore emits the expanded 2-page list
        slotPages = requireNotNull(pendingUpdatedPages)
        composeRule.waitForIdle()

        assertEquals(1, selectedPageIndex)
        composeRule.onNodeWithTag("mixer_palette_page_indicator")
            .assertIsDisplayed()
            .assertTextContains("2/2")
        composeRule.onNodeWithTag("mixer_palette_slot_0")
            .assertContentDescriptionEquals("色板槽位 1")
        composeRule.onNodeWithTag("mixer_palette_slot_1")
            .assertContentDescriptionEquals("空色板槽位 2")
    }

    @Test
    fun dispatchBackupRestoreTextureInvalidation_invalidatesAffectedCoversAndPagesAndRequestsRender() {
        val invalidatedCovers = mutableListOf<String>()
        val invalidatedPages = mutableListOf<String>()
        var renderRequests = 0

        com.example.dispatchBackupRestoreTextureInvalidation(
            event = com.example.ui.BackupRestoreTextureInvalidationEvent(
                version = 1L,
                affectedJournalIds = setOf("j1", "j2"),
                affectedPageIds = setOf("p1", "p2", "p3")
            ),
            fallbackJournalIds = listOf("fallback_j"),
            fallbackPageIds = listOf("fallback_p"),
            invalidateCover = { invalidatedCovers += it },
            invalidatePage = { invalidatedPages += it },
            requestRender = { renderRequests++ }
        )

        assertEquals(listOf("j1", "j2"), invalidatedCovers)
        assertEquals(listOf("p1", "p2", "p3"), invalidatedPages)
        assertEquals(1, renderRequests)

        // When event carries empty affected sets, falls back to visible shelf/page IDs
        invalidatedCovers.clear()
        invalidatedPages.clear()
        com.example.dispatchBackupRestoreTextureInvalidation(
            event = com.example.ui.BackupRestoreTextureInvalidationEvent(
                version = 2L,
                affectedJournalIds = emptySet(),
                affectedPageIds = emptySet()
            ),
            fallbackJournalIds = listOf("visible_j1"),
            fallbackPageIds = listOf("visible_p1"),
            invalidateCover = { invalidatedCovers += it },
            invalidatePage = { invalidatedPages += it },
            requestRender = { renderRequests++ }
        )

        assertEquals(listOf("visible_j1"), invalidatedCovers)
        assertEquals(listOf("visible_p1"), invalidatedPages)
        assertEquals(2, renderRequests)
    }

    @Test
    fun canvasLayerHost_lassoClipboardCountIncludesNotesForNoteOnlyCopyCutAndMixedSelection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val stroke = CanvasStroke(
            id = "lasso_clip_stroke_1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 8f,
            points = listOf(
                StrokePoint(0.15f, 0.20f, 0.7f, timestamp = 0L),
                StrokePoint(0.25f, 0.25f, 0.7f, timestamp = 20L)
            )
        )
        val photo = CollagePhotoItem(
            id = "lasso_clip_photo_1",
            filePath = "mem://lasso_clip_photo_1",
            centerX = 0.22f,
            centerY = 0.42f,
            widthNorm = 0.14f,
            aspectRatio = 1f
        )
        val note = CanvasTextNote(
            id = "lasso_clip_note_1",
            text = "仅便签剪贴板测试",
            x = 0.68f,
            y = 0.62f,
            fontSizeSp = 22f
        )

        lateinit var page: PageEntity
        val viewModel = InkPaperViewModel(
            application = app,
            autoSeed = false,
            parseDispatcher = Dispatchers.Unconfined
        ).apply {
            pageSaveDebounceMillis = 60_000L
            lastLocationSaver = { _, _ -> }
            pageContentSaver = { _, _ -> }
        }
        page = PageEntity(
            id = "page_lasso_notes_clipboard",
            journalId = "journal_lasso_notes",
            pageIndex = 0,
            title = "第 1 页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = viewModel.repository.serializePageContent(
                PageContent(
                    strokes = listOf(stroke),
                    photos = listOf(photo),
                    notes = listOf(note)
                )
            ),
            updatedAt = 1_700_000_000_000L
        )
        viewModel.pageLoader = { id -> if (id == page.id) page else null }
        viewModel.journalPagesLoader = { listOf(page) }

        val sceneController = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        val paper3DView = Paper3DTextureView(
            context = app,
            controller = sceneController,
            parsePageContent = { PageContent() }
        )

        composeRule.setContent {
            InkPaperTheme {
                val tier by viewModel.tier.collectAsStateWithLifecycle()
                val canvasTier = tier as? AppTier.Canvas
                if (canvasTier != null) {
                    CanvasLayerHost(
                        viewModel = viewModel,
                        canvasTier = canvasTier,
                        fallbackTargetPages = listOf(page),
                        paper3DView = paper3DView,
                        sceneController = sceneController,
                        onSkipExitFadeChanged = {},
                        onLivePinchExitActiveChanged = {}
                    )
                }
            }
        }

        composeRule.runOnIdle {
            viewModel.openPageCanvas(page.journalId, page.id)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            viewModel.loadedPageId.value == page.id && !viewModel.isPageLoading.value
        }
        composeRule.waitForIdle()

        // Initially clipboard is empty -> top-bar paste button must not be shown
        composeRule.onNodeWithTag("canvas_paste_lasso_button").assertDoesNotExist()

        fun rectPolygon(left: Float, top: Float, right: Float, bottom: Float): List<StrokePoint> = listOf(
            StrokePoint(left, top, 0.7f, timestamp = 0L),
            StrokePoint(right, top, 0.7f, timestamp = 10L),
            StrokePoint(right, bottom, 0.7f, timestamp = 20L),
            StrokePoint(left, bottom, 0.7f, timestamp = 30L)
        )

        // 1. Select ONLY the note and copy to clipboard -> count = 1, paste button visible & functional
        composeRule.runOnIdle {
            viewModel.selectTool(BrushTool.CUT_LASSO)
            viewModel.selectStrokesByLassoPolygon(
                polygon = rectPolygon(0.58f, 0.52f, 0.92f, 0.80f),
                canvasWidth = 1000f,
                canvasHeight = 1000f
            )
            assertTrue(viewModel.toolState.value.selectedLassoStrokeIds.isEmpty())
            assertTrue(viewModel.toolState.value.selectedLassoPhotoIds.isEmpty())
            assertEquals(setOf(note.id), viewModel.toolState.value.selectedLassoNoteIds)
            assertTrue(viewModel.copySelectedStrokesToClipboard())
        }
        composeRule.waitForIdle()

        assertEquals(0, viewModel.lassoClipboardStrokes.value.size)
        assertEquals(0, viewModel.lassoClipboardPhotos.value.size)
        assertEquals(1, viewModel.lassoClipboardNotes.value.size)
        composeRule.onNodeWithTag("canvas_paste_lasso_button")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("粘贴剪贴板中的 1 笔迹")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(2, viewModel.livePageContent.value.notes.size)

        // Clear clipboard -> paste button hides again
        composeRule.runOnIdle {
            viewModel.clearLassoClipboard()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_paste_lasso_button").assertDoesNotExist()

        // 2. Select ONLY the currently pasted note and CUT to clipboard -> count = 1, paste button visible & pastes back
        val countBeforeCut = viewModel.livePageContent.value.notes.size
        composeRule.runOnIdle {
            assertEquals(1, viewModel.toolState.value.selectedLassoNoteIds.size)
            assertTrue(viewModel.toolState.value.selectedLassoStrokeIds.isEmpty())
            assertTrue(viewModel.toolState.value.selectedLassoPhotoIds.isEmpty())
            assertTrue(viewModel.cutSelectedStrokesToClipboard())
        }
        composeRule.waitForIdle()

        assertEquals(countBeforeCut - 1, viewModel.livePageContent.value.notes.size)
        assertEquals(1, viewModel.lassoClipboardNotes.value.size)
        composeRule.onNodeWithTag("canvas_paste_lasso_button")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("粘贴剪贴板中的 1 笔迹")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(countBeforeCut, viewModel.livePageContent.value.notes.size)

        // 3. Select mixed items (1 stroke + 1 photo + 2 notes) -> total count = 4, paste button reflects exact sum
        composeRule.runOnIdle {
            viewModel.selectStrokesByLassoPolygon(
                polygon = rectPolygon(0.05f, 0.05f, 0.98f, 0.98f),
                canvasWidth = 1000f,
                canvasHeight = 1000f
            )
            assertTrue(viewModel.copySelectedStrokesToClipboard())
        }
        composeRule.waitForIdle()

        val expectedMixedTotal = viewModel.lassoClipboardStrokes.value.size +
            viewModel.lassoClipboardPhotos.value.size +
            viewModel.lassoClipboardNotes.value.size
        assertEquals(1, viewModel.lassoClipboardStrokes.value.size)
        assertEquals(1, viewModel.lassoClipboardPhotos.value.size)
        assertEquals(2, viewModel.lassoClipboardNotes.value.size)
        assertEquals(4, expectedMixedTotal)
        composeRule.onNodeWithTag("canvas_paste_lasso_button")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("粘贴剪贴板中的 $expectedMixedTotal 笔迹")
            .performClick()
        composeRule.waitForIdle()

        assertEquals(2, viewModel.livePageContent.value.strokes.size)
        assertEquals(2, viewModel.livePageContent.value.photos.size)
        assertEquals(4, viewModel.livePageContent.value.notes.size)
    }
}
