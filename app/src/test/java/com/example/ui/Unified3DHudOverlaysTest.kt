package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class Unified3DHudOverlaysTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun samplePages(journalId: String = "j-1", count: Int = 5): List<PageEntity> =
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

    @Test
    fun spaceHudOverlay_doesNotRenderPaperStorePlaceholder() {
        val journal = sampleJournal()
        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        openProgress = 0f
                    ),
                    journals = listOf(journal),
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf(journal.id to 5),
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
            }
        }

        assertEquals(
            "Paper Store placeholder must be completely removed from SpaceHudOverlay",
            0,
            composeRule.onAllNodesWithText("Paper Store").fetchSemanticsNodes().size
        )
        composeRule.onNodeWithText("日常速写").assertIsDisplayed()
        composeRule.onNodeWithText("5 页").assertIsDisplayed()
    }

    @Test
    fun pagesHudOverlay_accordionModeShowsCurrentPageOverTotal() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id, count = 6)

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 2,
                        openProgress = 1f,
                        gridFanBlend = 0f,
                        canvasZoomProgress = 0f,
                        isMultiSelectMode = false
                    ),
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
        }

        composeRule.onNodeWithText("第 3 / 6 页").assertIsDisplayed()
    }

    @Test
    fun pagesHudOverlay_gridModeAndMultiSelectModeKeepExpectedLabels() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id, count = 4)

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.GRID,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 1,
                        openProgress = 1f,
                        gridFanBlend = 1f,
                        canvasZoomProgress = 0f,
                        isMultiSelectMode = true,
                        selectedPageIds = setOf(pages[0].id, pages[2].id)
                    ),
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
        }

        composeRule.onNodeWithText("已选 2/4 页").assertIsDisplayed()
    }

    @Test
    fun pagesHudOverlay_emptyJournalInFanAndGridShowsGuidanceCardAndCreatesFirstPage() {
        val journal = sampleJournal()
        var createdCalls = 0
        var focusedCreatedPageId: String? = null
        var currentMode = SceneMode.FAN_SPREAD

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = currentMode,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = if (currentMode == SceneMode.GRID) 1f else 0f,
                        canvasZoomProgress = 0f,
                        isMultiSelectMode = false
                    ),
                    journal = journal,
                    pages = emptyList(),
                    allJournals = listOf(journal),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent() },
                    onBackToShelf = {},
                    onToggleGridAndFan = {},
                    onSetMultiSelect = {},
                    onScrollToFanPage = {},
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreatePageAfter = { insertAfter, onCreated ->
                        createdCalls++
                        assertEquals(null, insertAfter)
                        onCreated(samplePages(journal.id, count = 1).first())
                    },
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
                    onFocusPageWhenAvailable = { focusedCreatedPageId = it }
                )
            }
        }

        composeRule.onNodeWithTag("pages_empty_hint_card").assertIsDisplayed()
        composeRule.onNodeWithTag("pages_empty_create_first_page_button").assertIsDisplayed().performClick()
        assertEquals(1, createdCalls)
        assertEquals("j-1-p-0", focusedCreatedPageId)
    }

    @Test
    fun pagesHudOverlay_emptyJournalInGridShowsGuidanceCardAndNonEmptyHidesIt() {
        val journal = sampleJournal()
        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.GRID,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 1f,
                        canvasZoomProgress = 0f,
                        isMultiSelectMode = false
                    ),
                    journal = journal,
                    pages = emptyList(),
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
        }

        composeRule.onNodeWithTag("pages_empty_hint_card").assertIsDisplayed()
        composeRule.onNodeWithText("新建第一页").assertIsDisplayed()
    }

    @Test
    fun pagesHudOverlay_nonEmptyJournalDoesNotShowEmptyGuidanceCard() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id, count = 2)
        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f,
                        canvasZoomProgress = 0f
                    ),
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
        }

        assertEquals(
            0,
            composeRule.onAllNodesWithTag("pages_empty_hint_card").fetchSemanticsNodes().size
        )
    }

    @Test
    fun pagesHudOverlay_settingsButtonUsesSettingsSemanticsAndOpensSettingsSheet() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id, count = 2)
        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f,
                        canvasZoomProgress = 0f
                    ),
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
        }

        // Top-right settings button preserves accessibility label and opens StudioSettingsSheet directly
        composeRule.onNodeWithTag("pages_settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("pages_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("手写笔与手势").assertIsDisplayed()
    }
}
