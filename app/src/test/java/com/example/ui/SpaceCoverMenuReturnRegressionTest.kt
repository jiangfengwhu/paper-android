package com.example.ui

import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.SceneHudStateHolder
import com.example.SceneHudVisibilityHost
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SpaceCoverMenuReturnRegressionTest {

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

    private fun samplePages(journalId: String = "j-1", count: Int = 3): List<PageEntity> =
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

    private fun dismissActivePopupWithBackKey() {
        composeRule.runOnUiThread {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wmg = wmgClass.getMethod("getInstance").invoke(null)
            val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val views = viewsField.get(wmg) as List<View>
            val topView = views.last()
            topView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            topView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        composeRule.waitForIdle()
    }

    @Test
    fun coverBadgeMenu_closedBeforeOpeningJournalDetail_doesNotReopenOnReturnToCover() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id)
        val hudState = SceneHudStateHolder(
            SceneHudSnapshot(
                mode = SceneMode.SHELF,
                focusedJournalIndex = 0,
                focusedJournalId = journal.id,
                currentPageIndex = 0,
                openProgress = 0f,
                focusedCoverBadgeNormX = 0.72f,
                focusedCoverBadgeNormY = 0.30f
            )
        )
        var tier by mutableStateOf<AppTier>(AppTier.Space)
        var shelfCoverMenuToken by mutableIntStateOf(0)

        composeRule.setContent {
            InkPaperTheme {
                SceneHudVisibilityHost(
                    tier = tier,
                    hudState = hudState,
                    hasTargetJournal = true,
                    onApplyStatusBarInsets = {},
                    spaceHudContent = { hudProvider ->
                        SpaceHudOverlay(
                            hudProvider = hudProvider,
                            coverMenuRequestToken = shelfCoverMenuToken,
                            onCoverMenuRequestConsumed = { consumedToken ->
                                if (shelfCoverMenuToken == consumedToken) {
                                    shelfCoverMenuToken = 0
                                }
                            },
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

        // Step 1: On cover page, tap top-right cover badge to open menu
        composeRule.runOnUiThread { shelfCoverMenuToken++ }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_cover_badge_menu").assertIsDisplayed()
        composeRule.onNodeWithText("自定义封面与名称").assertIsDisplayed()
        assertEquals("Token must be consumed immediately after opening menu", 0, shelfCoverMenuToken)

        // Step 2: Close the cover badge menu via Back key
        dismissActivePopupWithBackKey()
        assertEquals(
            "Cover badge menu must be closed after pressing Back",
            0,
            composeRule.onAllNodesWithTag("space_cover_badge_menu").fetchSemanticsNodes().size
        )

        // Step 3: Enter journal pages (FAN_SPREAD) -> then enter Canvas detail
        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(
                mode = SceneMode.FAN_SPREAD,
                openProgress = 1f
            )
            tier = AppTier.Pages(journal.id)
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            tier = AppTier.Canvas(journal.id, pages.first().id)
        }
        composeRule.waitForIdle()

        // Step 4: Return from Canvas -> Pages -> Cover page (Shelf)
        composeRule.runOnUiThread {
            tier = AppTier.Pages(journal.id)
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(
                mode = SceneMode.SHELF,
                openProgress = 0f
            )
            tier = AppTier.Space
        }
        composeRule.waitForIdle()

        // Step 5: Assert cover badge menu stays closed and does NOT automatically reopen
        assertEquals(
            "Cover badge menu must NOT reopen after returning from journal/page detail",
            0,
            composeRule.onAllNodesWithTag("space_cover_badge_menu").fetchSemanticsNodes().size
        )
        assertEquals(
            "Cover badge menu items must NOT be visible on return",
            0,
            composeRule.onAllNodesWithText("自定义封面与名称").fetchSemanticsNodes().size
        )

        // Step 6: Verify menu can still be opened normally on subsequent user tap, and stays closed on second round-trip
        composeRule.runOnUiThread { shelfCoverMenuToken++ }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_cover_badge_menu").assertIsDisplayed()
        dismissActivePopupWithBackKey()

        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(mode = SceneMode.GRID, openProgress = 1f, gridFanBlend = 1f)
            tier = AppTier.Pages(journal.id)
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(mode = SceneMode.SHELF, openProgress = 0f, gridFanBlend = 0f)
            tier = AppTier.Space
        }
        composeRule.waitForIdle()
        assertEquals(
            "Cover badge menu must remain closed after repeated detail round-trips",
            0,
            composeRule.onAllNodesWithTag("space_cover_badge_menu").fetchSemanticsNodes().size
        )
    }

    @Test
    fun topRightUtilityMenu_closedBeforeOpeningDetail_doesNotReopenOnReturnAndAutoDismissesOnShelfExit() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id)
        val hudState = SceneHudStateHolder(
            SceneHudSnapshot(
                mode = SceneMode.SHELF,
                focusedJournalIndex = 0,
                focusedJournalId = journal.id,
                currentPageIndex = 0,
                openProgress = 0f,
                focusedCoverBadgeNormX = 0.72f,
                focusedCoverBadgeNormY = 0.30f
            )
        )
        var tier by mutableStateOf<AppTier>(AppTier.Space)
        var shelfCoverMenuToken by mutableIntStateOf(0)

        composeRule.setContent {
            InkPaperTheme {
                SceneHudVisibilityHost(
                    tier = tier,
                    hudState = hudState,
                    hasTargetJournal = true,
                    onApplyStatusBarInsets = {},
                    spaceHudContent = { hudProvider ->
                        SpaceHudOverlay(
                            hudProvider = hudProvider,
                            coverMenuRequestToken = shelfCoverMenuToken,
                            onCoverMenuRequestConsumed = { consumedToken ->
                                if (shelfCoverMenuToken == consumedToken) {
                                    shelfCoverMenuToken = 0
                                }
                            },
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

        // Open top-right utility menu -> close via Back -> enter detail -> return to cover
        composeRule.onNodeWithTag("space_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_top_utility_menu").assertIsDisplayed()

        dismissActivePopupWithBackKey()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("space_top_utility_menu").fetchSemanticsNodes().size
        )

        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(mode = SceneMode.FAN_SPREAD, openProgress = 1f)
            tier = AppTier.Pages(journal.id)
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(mode = SceneMode.SHELF, openProgress = 0f)
            tier = AppTier.Space
        }
        composeRule.waitForIdle()

        assertEquals(
            "Top-right utility menu must stay closed after returning from detail",
            0,
            composeRule.onAllNodesWithTag("space_top_utility_menu").fetchSemanticsNodes().size
        )

        // Open menu directly, then start leaving shelf (openProgress = 0.5f, without crossing 0.85f unmount) and cancel back to 0f
        composeRule.onNodeWithTag("space_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_top_utility_menu").assertIsDisplayed()

        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(openProgress = 0.5f)
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(openProgress = 0f)
        }
        composeRule.waitForIdle()

        assertEquals(
            "Top-right utility menu must auto-dismiss when leaving shelf and stay closed on return",
            0,
            composeRule.onAllNodesWithTag("space_top_utility_menu").fetchSemanticsNodes().size
        )

        // Same check for cover badge menu when leaving shelf without unmounting
        composeRule.runOnUiThread { shelfCoverMenuToken++ }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_cover_badge_menu").assertIsDisplayed()

        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(openProgress = 0.5f)
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            hudState.snapshot = hudState.snapshot.copy(openProgress = 0f)
        }
        composeRule.waitForIdle()

        assertEquals(
            "Cover badge menu must auto-dismiss when leaving shelf and stay closed on return",
            0,
            composeRule.onAllNodesWithTag("space_cover_badge_menu").fetchSemanticsNodes().size
        )
    }
}
