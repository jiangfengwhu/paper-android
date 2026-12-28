package com.example.ui

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.SceneHudStateHolder
import com.example.SceneHudVisibilityHost
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.canvas.CanvasScreen
import com.example.ui.canvas.DrawingSurfaceView
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
}
