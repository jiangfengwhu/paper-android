package com.example.ui

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CanvasLayerHost
import com.example.GlobalOverlayHost
import com.example.SceneHudStateHolder
import com.example.SceneHudVisibilityHost
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.ExportEngine
import com.example.engine3d.Paper3DTextureView
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.engine3d.Unified3DSceneController
import com.example.ui.canvas.CanvasScreen
import com.example.ui.canvas.DrawingSurfaceView
import com.example.ui.theme.InkPaperTheme
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class HudAndCanvasRecompositionRegressionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleJournal(id: String = "j-1", title: String = "日常速写"): JournalEntity =
        JournalEntity(
            id = id,
            title = title,
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )

    private fun samplePages(journalId: String = "j-1", count: Int = 4): List<PageEntity> =
        (0 until count).map { idx ->
            PageEntity(
                id = "$journalId-p-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 2000L + idx
            )
        }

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

    @Test
    fun hudSnapshotFrameUpdates_withinSameVisibilityBand_causeZeroRootAndOverlayRecompositionsAndSingleInsetsApply() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id)
        val hudState = SceneHudStateHolder(
            SceneHudSnapshot(
                mode = SceneMode.SHELF,
                focusedJournalIndex = 0,
                focusedJournalId = journal.id,
                currentPageIndex = 0,
                openProgress = 0.25f,
                gridFanBlend = 0f,
                canvasZoomProgress = 0.05f,
                focusedCoverBadgeNormX = 0.48f,
                focusedCoverBadgeNormY = 0.42f
            )
        )
        var tier by mutableStateOf<AppTier>(AppTier.Space)
        val recompositionCounts = LinkedHashMap<String, Int>()
        val appliedInsetsStates = mutableListOf<Boolean>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    SceneHudVisibilityHost(
                        tier = tier,
                        hudState = hudState,
                        hasTargetJournal = true,
                        onApplyStatusBarInsets = { useDark -> appliedInsetsStates.add(useDark) },
                        spaceHudContent = { hudProvider ->
                            SpaceHudOverlay(
                                hudProvider = hudProvider,
                                journals = listOf(journal),
                                trashedJournals = emptyList(),
                                journalPageCounts = mapOf(journal.id to pages.size),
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
                                onDownloadWebDav = { _, _, _ -> }
                            )
                        },
                        pagesHudContent = { hudProvider ->
                            PagesHudOverlay(
                                hudProvider = hudProvider,
                                journal = journal,
                                pages = pages,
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
                                onDownloadWebDav = { _, _, _ -> }
                            )
                        }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val hostInitial = recompositionCounts["SceneHudVisibilityHost"] ?: 0
        val spaceInitial = recompositionCounts["SpaceHudOverlay"] ?: 0
        val pagesInitial = recompositionCounts["PagesHudOverlay"] ?: 0
        assertEquals("Status bar insets must be applied once on initial composition", listOf(false), appliedInsetsStates)

        // Dispatch 60 animated HUD frames within the same visibility band (openProgress in 0.2f..0.8f)
        for (frame in 1..60) {
            val fraction = frame / 60f
            val openProgress = 0.20f + 0.60f * fraction
            val zoomProgress = 0.05f + 0.35f * fraction
            val badgeX = 0.30f + 0.40f * fraction
            val badgeY = 0.25f + 0.35f * fraction
            composeRule.runOnUiThread {
                hudState.snapshot = hudState.snapshot.copy(
                    openProgress = openProgress,
                    canvasZoomProgress = zoomProgress,
                    focusedCoverBadgeNormX = badgeX,
                    focusedCoverBadgeNormY = badgeY
                )
            }
            composeRule.waitForIdle()
        }

        val hostDelta = (recompositionCounts["SceneHudVisibilityHost"] ?: 0) - hostInitial
        val spaceDelta = (recompositionCounts["SpaceHudOverlay"] ?: 0) - spaceInitial
        val pagesDelta = (recompositionCounts["PagesHudOverlay"] ?: 0) - pagesInitial

        println(
            "[HudRecompositionMetrics] 60 animated frames (openProgress=0.20..0.80): " +
                "hostDelta=$hostDelta, spaceOverlayDelta=$spaceDelta, pagesOverlayDelta=$pagesDelta, insetsApplies=${appliedInsetsStates.size}"
        )

        assertEquals("Root HUD host must not recompose during animated frames in 0.2f..0.8f", 0, hostDelta)
        assertEquals("SpaceHudOverlay must not recompose during animated frames", 0, spaceDelta)
        assertEquals("PagesHudOverlay must not recompose during animated frames", 0, pagesDelta)
        assertEquals("Status bar insets updater must only run once while tier is unchanged", 1, appliedInsetsStates.size)

        // Switching to Canvas tier must re-run LaunchedEffect(useDarkStatusIcons) exactly once
        composeRule.runOnUiThread {
            tier = AppTier.Canvas(journal.id, pages.first().id)
        }
        composeRule.waitForIdle()
        assertEquals("Switching to Canvas tier must update status bar icons to dark", listOf(false, true), appliedInsetsStates)
    }

    @Test
    fun canvasScreen_viewportPanZoomAndTopBarAlphaAnimation_causeZeroRedundantUpdateStateCalls() {
        val page = samplePages().first()
        val content = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "note-1",
                    text = "测试便签",
                    x = 0.25f,
                    y = 0.30f
                )
            )
        )
        var toolState by mutableStateOf(CanvasToolState())

        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = page,
                    pageIndexLabel = "1 / 4",
                    content = content,
                    toolState = toolState,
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
                    onSetDrawingActive = { active -> toolState = toolState.copy(isDrawingActive = active) },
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
                    onUpdateCollagePhoto = {},
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)
        assertNotNull("Expected DrawingSurfaceView in CanvasScreen hierarchy", surfaceView)
        surfaceView!!

        val baselineUpdateCalls = surfaceView.updateStateCallCountForTest

        // 60 pan & zoom viewport callbacks + transforming state transitions
        composeRule.runOnIdle {
            surfaceView.onViewportTransformingChanged?.invoke(true)
        }
        composeRule.waitForIdle()

        for (frame in 1..60) {
            val scale = 1.0f + (frame / 60f) * 1.6f
            val ox = frame * 3.5f
            val oy = -frame * 2.25f
            composeRule.runOnIdle {
                surfaceView.onViewportChanged?.invoke(scale, ox, oy)
            }
            composeRule.waitForIdle()
        }

        composeRule.runOnIdle {
            surfaceView.onViewportTransformingChanged?.invoke(false)
        }
        composeRule.waitForIdle()

        val afterViewportCalls = surfaceView.updateStateCallCountForTest
        val viewportRedundantUpdates = afterViewportCalls - baselineUpdateCalls

        // Now drive a complete topBarAlpha fade-out & fade-in animation via manual clock stepping
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread {
            toolState = toolState.copy(isDrawingActive = true)
        }
        composeRule.mainClock.advanceTimeByFrame()
        val afterDrawingStartCalls = surfaceView.updateStateCallCountForTest

        // Step across the entire 140ms fade-out animation (12 frames @ 16ms)
        repeat(12) {
            composeRule.mainClock.advanceTimeBy(16L)
        }
        val fadeOutAnimationRedundantUpdates = surfaceView.updateStateCallCountForTest - afterDrawingStartCalls

        // Reverse: fade topBarAlpha back in across 220ms (16 frames @ 16ms)
        composeRule.runOnUiThread {
            toolState = toolState.copy(isDrawingActive = false)
        }
        composeRule.mainClock.advanceTimeByFrame()
        val afterDrawingEndCalls = surfaceView.updateStateCallCountForTest

        repeat(16) {
            composeRule.mainClock.advanceTimeBy(16L)
        }
        val fadeInAnimationRedundantUpdates = surfaceView.updateStateCallCountForTest - afterDrawingEndCalls

        println(
            "[CanvasUpdateStateMetrics] baseline=$baselineUpdateCalls, " +
                "viewport60FramesRedundant=$viewportRedundantUpdates, " +
                "topBarFadeOutAnimRedundant=$fadeOutAnimationRedundantUpdates, " +
                "topBarFadeInAnimRedundant=$fadeInAnimationRedundantUpdates"
        )

        assertEquals(
            "60 viewport pan/zoom callbacks must trigger 0 redundant DrawingSurfaceView.updateState() calls",
            0,
            viewportRedundantUpdates
        )
        assertEquals(
            "topBarAlpha fade-out animation frames must trigger 0 redundant DrawingSurfaceView.updateState() calls",
            0,
            fadeOutAnimationRedundantUpdates
        )
        assertEquals(
            "topBarAlpha fade-in animation frames must trigger 0 redundant DrawingSurfaceView.updateState() calls",
            0,
            fadeInAnimationRedundantUpdates
        )
    }

    @Test
    fun canvasScreen_withFloatingTextNotes_viewportPanZoom60Frames_causesZeroTopContainerRecompositionsAndZeroRedundantUpdateState() {
        val pageMetadata = ActivePageMetadata(
            id = "j-1-p-0",
            journalId = "j-1",
            title = "第 1 页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true
        )
        val content = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "note-top",
                    text = "顶部标题便签",
                    x = 0.12f,
                    y = 0.04f
                ),
                CanvasTextNote(
                    id = "note-mid",
                    text = "正文便签",
                    x = 0.25f,
                    y = 0.35f
                )
            )
        )
        val recompositionCounts = LinkedHashMap<String, Int>()

        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    CanvasScreen(
                        pageMetadata = pageMetadata,
                        pageIndexLabel = "1 / 4",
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
                        onUpdateCollagePhoto = {},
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
        assertNotNull("Expected DrawingSurfaceView in CanvasScreen hierarchy", surfaceView)
        surfaceView!!

        val baselineTopContainer = recompositionCounts["CanvasScreenTopContainer"] ?: 0
        val baselineUpdateCalls = surfaceView.updateStateCallCountForTest

        composeRule.runOnIdle {
            surfaceView.onViewportTransformingChanged?.invoke(true)
        }
        composeRule.waitForIdle()

        val notesLayerBaseline = recompositionCounts["FloatingTextNotesLayer"] ?: 0
        val noteItemBaseline = recompositionCounts["FloatingTextNoteItem"] ?: 0

        // First move through 100% display mode band (scale in 1.00..1.08, offsetY in -40..40) and out
        for (frame in 1..10) {
            val scale = 1.0f + frame * 0.01f
            composeRule.runOnIdle {
                surfaceView.onViewportChanged?.invoke(scale, frame * 4f, -frame * 3f)
            }
            composeRule.waitForIdle()
        }
        val notesLayerDeltaInsideBand =
            (recompositionCounts["FloatingTextNotesLayer"] ?: 0) - notesLayerBaseline
        val noteItemDeltaInsideBand =
            (recompositionCounts["FloatingTextNoteItem"] ?: 0) - noteItemBaseline
        val notesLayerAfterLeaving100Percent = recompositionCounts["FloatingTextNotesLayer"] ?: 0
        val noteItemAfterLeaving100Percent = recompositionCounts["FloatingTextNoteItem"] ?: 0

        // Remaining 50 frames well outside 100% display mode
        for (frame in 11..60) {
            val scale = 1.20f + (frame - 10) * 0.03f
            composeRule.runOnIdle {
                surfaceView.onViewportChanged?.invoke(scale, frame * 4f, -frame * 3f)
            }
            composeRule.waitForIdle()
        }
        val notesLayerDeltaOutsideBand =
            (recompositionCounts["FloatingTextNotesLayer"] ?: 0) - notesLayerAfterLeaving100Percent
        val noteItemDeltaOutsideBand =
            (recompositionCounts["FloatingTextNoteItem"] ?: 0) - noteItemAfterLeaving100Percent

        composeRule.runOnIdle {
            surfaceView.onViewportTransformingChanged?.invoke(false)
        }
        composeRule.waitForIdle()

        val topContainerDelta = (recompositionCounts["CanvasScreenTopContainer"] ?: 0) - baselineTopContainer
        val updateStateDelta = surfaceView.updateStateCallCountForTest - baselineUpdateCalls

        assertEquals(
            "60 pan/zoom frames with floating notes must trigger 0 CanvasScreen top container recompositions",
            0,
            topContainerDelta
        )
        assertEquals(
            "60 pan/zoom frames with floating notes must trigger 0 redundant DrawingSurfaceView.updateState calls",
            0,
            updateStateDelta
        )
        assertEquals(
            "Deferred top-safe-offset reads must suppress FloatingTextNotesLayer recompositions inside 100% display band",
            0,
            notesLayerDeltaInsideBand
        )
        assertEquals(
            "Deferred viewport reads must suppress FloatingTextNoteItem recompositions inside 100% display band",
            0,
            noteItemDeltaInsideBand
        )
        assertEquals(
            "Deferred reads must suppress FloatingTextNotesLayer recompositions outside 100% display band",
            0,
            notesLayerDeltaOutsideBand
        )
        assertEquals(
            "Deferred viewport reads must suppress FloatingTextNoteItem recompositions outside 100% display band",
            0,
            noteItemDeltaOutsideBand
        )
    }

    @Test
    fun canvasScreen_withNotesAndPhotoEdit_60FramePanZoomAndLoupeDrag_causesZeroOverlayRecompositions() {
        val pageMetadata = ActivePageMetadata(
            id = "j-1-p-overlay",
            journalId = "j-1",
            title = "第 1 页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true
        )
        val photo1 = CollagePhotoItem(
            id = "photo-1",
            filePath = "/tmp/nonexistent-1.png",
            centerX = 0.45f,
            centerY = 0.45f,
            widthNorm = 0.36f,
            aspectRatio = 1.25f,
            rotationDeg = 8f
        )
        val photo2 = CollagePhotoItem(
            id = "photo-2",
            filePath = "/tmp/nonexistent-2.png",
            centerX = 0.62f,
            centerY = 0.62f,
            widthNorm = 0.32f,
            aspectRatio = 0.9f,
            rotationDeg = -6f
        )
        val content = PageContent(
            photos = listOf(photo1, photo2),
            notes = listOf(
                CanvasTextNote(
                    id = "note-top-1",
                    text = "顶部标签",
                    x = 0.10f,
                    y = 0.03f
                ),
                CanvasTextNote(
                    id = "note-top-2",
                    text = "顶部标题便签",
                    x = 0.10f,
                    y = 0.09f
                ),
                CanvasTextNote(
                    id = "note-mid-1",
                    text = "正文便签",
                    x = 0.25f,
                    y = 0.38f
                )
            )
        )
        val recompositionCounts = LinkedHashMap<String, Int>()

        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    CanvasScreen(
                        pageMetadata = pageMetadata,
                        pageIndexLabel = "1 / 4",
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
                        onUpdateCollagePhoto = {},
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
        assertNotNull("Expected DrawingSurfaceView in CanvasScreen hierarchy", surfaceView)
        surfaceView!!

        // Phase 1: Activate loupe and drag across 60 frames
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            surfaceView.onLoupeGeometryChanged?.invoke(true, 0.40f, 0.40f, 240f)
        }
        composeRule.waitForIdle()

        val notesLayerBeforeLoupeDrag = recompositionCounts["FloatingTextNotesLayer"] ?: 0
        val noteItemBeforeLoupeDrag = recompositionCounts["FloatingTextNoteItem"] ?: 0

        for (frame in 1..60) {
            val cxNorm = 0.25f + (frame / 60f) * 0.50f
            val cyNorm = 0.25f + (frame / 60f) * 0.45f
            composeRule.runOnIdle {
                surfaceView.onLoupeGeometryChanged?.invoke(true, cxNorm, cyNorm, 240f + (frame % 5))
            }
            composeRule.waitForIdle()
        }

        val notesLayerLoupeDelta =
            (recompositionCounts["FloatingTextNotesLayer"] ?: 0) - notesLayerBeforeLoupeDrag
        val noteItemLoupeDelta =
            (recompositionCounts["FloatingTextNoteItem"] ?: 0) - noteItemBeforeLoupeDrag

        assertEquals(
            "60 frames of loupe dragging must trigger 0 FloatingTextNotesLayer recompositions",
            0,
            notesLayerLoupeDelta
        )
        assertEquals(
            "60 frames of loupe dragging must trigger 0 FloatingTextNoteItem recompositions",
            0,
            noteItemLoupeDelta
        )

        // Exit loupe and enter photo edit mode
        composeRule.runOnIdle {
            surfaceView.onLoupeClosed?.invoke()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_edit_frame_${photo1.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_frame_${photo2.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_capsule_${photo2.id}").assertIsDisplayed()

        // Phase 2: 60 frames of pan/zoom in photo edit mode (covering inside & outside 100% safe-offset band)
        composeRule.runOnIdle {
            surfaceView.onViewportTransformingChanged?.invoke(true)
        }
        composeRule.waitForIdle()

        val notesLayerBeforePhotoZoom = recompositionCounts["FloatingTextNotesLayer"] ?: 0
        val noteItemBeforePhotoZoom = recompositionCounts["FloatingTextNoteItem"] ?: 0
        val photoOverlayBeforeZoom = recompositionCounts["PhotoEditSelectionOverlay"] ?: 0
        val photoCapsuleBeforeZoom = recompositionCounts["PhotoEditFloatingCapsule"] ?: 0

        for (frame in 1..60) {
            val scale = if (frame <= 15) {
                1.0f + frame * 0.005f // inside 100% display band
            } else {
                1.10f + (frame - 15) * 0.03f // outside 100% display band
            }
            val offsetX = frame * 3.5f
            val offsetY = if (frame <= 15) -frame * 2f else -frame * 4f
            composeRule.runOnIdle {
                surfaceView.onViewportChanged?.invoke(scale, offsetX, offsetY)
            }
            composeRule.waitForIdle()
        }

        val notesLayerPhotoZoomDelta =
            (recompositionCounts["FloatingTextNotesLayer"] ?: 0) - notesLayerBeforePhotoZoom
        val noteItemPhotoZoomDelta =
            (recompositionCounts["FloatingTextNoteItem"] ?: 0) - noteItemBeforePhotoZoom
        val photoOverlayZoomDelta =
            (recompositionCounts["PhotoEditSelectionOverlay"] ?: 0) - photoOverlayBeforeZoom
        val photoCapsuleZoomDelta =
            (recompositionCounts["PhotoEditFloatingCapsule"] ?: 0) - photoCapsuleBeforeZoom

        composeRule.runOnIdle {
            surfaceView.onViewportTransformingChanged?.invoke(false)
        }
        composeRule.waitForIdle()

        assertEquals(
            "60 pan/zoom frames in photo edit mode must trigger 0 FloatingTextNotesLayer recompositions",
            0,
            notesLayerPhotoZoomDelta
        )
        assertEquals(
            "60 pan/zoom frames in photo edit mode must trigger 0 FloatingTextNoteItem recompositions",
            0,
            noteItemPhotoZoomDelta
        )
        assertEquals(
            "60 pan/zoom frames in photo edit mode must trigger 0 PhotoEditSelectionOverlay recompositions",
            0,
            photoOverlayZoomDelta
        )
        assertEquals(
            "60 pan/zoom frames in photo edit mode must trigger 0 PhotoEditFloatingCapsule recompositions",
            0,
            photoCapsuleZoomDelta
        )
    }

    @Test
    fun rootStateHosts_canvasAndGlobalOverlayFlowUpdates_causeZeroCrossHostRecompositions() {
        val journal = sampleJournal("j-iso")
        val pages = samplePages(journal.id, count = 2)
        val viewModel = InkPaperViewModel(
            application = composeRule.activity.application,
            autoSeed = false,
            parseDispatcher = Dispatchers.Unconfined
        ).apply {
            pageSaveDebounceMillis = 60_000L
            lastLocationSaver = { _, _ -> }
            pageLoader = { pageId -> pages.firstOrNull { it.id == pageId } }
            journalPagesLoader = { pages }
            pageContentSaver = { _, _ -> }
        }
        val exportGate = CompletableDeferred<ExportEngine.ExportFileResult>()
        val tempExportFile = File(composeRule.activity.cacheDir, "recomp_test_export.png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        viewModel.singlePageExporter = { _, _, _, _, _, _ ->
            runCatching { exportGate.await() }
        }

        val sceneController = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        val paper3DView = Paper3DTextureView(
            context = composeRule.activity,
            controller = sceneController,
            parsePageContent = { PageContent() }
        )
        val recompositionCounts = LinkedHashMap<String, Int>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalHudRecompositionTracker provides { tag ->
                    recompositionCounts[tag] = (recompositionCounts[tag] ?: 0) + 1
                }
            ) {
                InkPaperTheme {
                    LocalHudRecompositionTracker.current?.invoke("TestRootHost")
                    val tier by viewModel.tier.collectAsStateWithLifecycle()
                    Box(modifier = Modifier.fillMaxSize()) {
                        val canvasTier = tier as? AppTier.Canvas
                        if (canvasTier != null) {
                            CanvasLayerHost(
                                viewModel = viewModel,
                                canvasTier = canvasTier,
                                fallbackTargetPages = pages,
                                paper3DView = paper3DView,
                                sceneController = sceneController,
                                onSkipExitFadeChanged = {},
                                onLivePinchExitActiveChanged = {}
                            )
                        }
                        GlobalOverlayHost(viewModel = viewModel)
                    }
                }
            }
        }

        composeRule.runOnIdle {
            viewModel.openPageCanvas(journal.id, pages.first().id)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            viewModel.loadedPageId.value == pages.first().id && !viewModel.isPageLoading.value
        }
        composeRule.waitForIdle()

        val rootBaseline = recompositionCounts["TestRootHost"] ?: 0
        val canvasHostBaseline = recompositionCounts["CanvasLayerHost"] ?: 0
        val globalHostBaseline = recompositionCounts["GlobalOverlayHost"] ?: 0

        // High-frequency canvas mutations: strokes, tool switch, color switch, undo/redo
        composeRule.runOnIdle {
            viewModel.addStroke(
                CanvasStroke(
                    id = "s-iso-1",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF1F1C19L,
                    baseSize = 4f,
                    points = listOf(StrokePoint(0.1f, 0.2f, 0.5f, 0f), StrokePoint(0.4f, 0.5f, 0.6f, 0f))
                )
            )
            viewModel.selectTool(BrushTool.WATERCOLOR)
            viewModel.selectColor(0xFF8B2635L)
            viewModel.undo()
            viewModel.redo()
        }
        composeRule.waitForIdle()

        val rootDeltaAfterCanvasEdits = (recompositionCounts["TestRootHost"] ?: 0) - rootBaseline
        val globalDeltaAfterCanvasEdits = (recompositionCounts["GlobalOverlayHost"] ?: 0) - globalHostBaseline
        val canvasDeltaAfterCanvasEdits = (recompositionCounts["CanvasLayerHost"] ?: 0) - canvasHostBaseline

        assertEquals("Canvas mutations must cause 0 root recompositions", 0, rootDeltaAfterCanvasEdits)
        assertEquals("Canvas mutations must cause 0 GlobalOverlayHost recompositions", 0, globalDeltaAfterCanvasEdits)
        assertTrue("CanvasLayerHost should recompose for canvas state updates", canvasDeltaAfterCanvasEdits > 0)

        // Global overlay mutation: exportProgress active -> cleared
        val rootBeforeExport = recompositionCounts["TestRootHost"] ?: 0
        val canvasBeforeExport = recompositionCounts["CanvasLayerHost"] ?: 0
        val globalBeforeExport = recompositionCounts["GlobalOverlayHost"] ?: 0

        composeRule.runOnIdle {
            viewModel.exportCurrentPage(asPng = true, transparentBackground = false)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            viewModel.exportProgress.value != null
        }
        composeRule.waitForIdle()

        exportGate.complete(ExportEngine.ExportFileResult(file = tempExportFile, failedPhotos = 0))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            viewModel.exportProgress.value == null
        }
        composeRule.waitForIdle()

        val rootDeltaAfterExport = (recompositionCounts["TestRootHost"] ?: 0) - rootBeforeExport
        val canvasDeltaAfterExport = (recompositionCounts["CanvasLayerHost"] ?: 0) - canvasBeforeExport
        val globalDeltaAfterExport = (recompositionCounts["GlobalOverlayHost"] ?: 0) - globalBeforeExport

        assertEquals("Export progress updates must cause 0 root recompositions", 0, rootDeltaAfterExport)
        assertEquals("Export progress updates must cause 0 CanvasLayerHost recompositions", 0, canvasDeltaAfterExport)
        assertTrue("GlobalOverlayHost should recompose for export progress updates", globalDeltaAfterExport > 0)
        tempExportFile.delete()
    }
}
