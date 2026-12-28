package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PaperStyleSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleJournal() = JournalEntity(
        id = "journal-1",
        title = "测试手账",
        coverType = "BUILTIN",
        coverValue = "terracotta_linen",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun samplePage(
        id: String,
        index: Int,
        grainEnabled: Boolean = true,
        template: PaperTemplate = PaperTemplate.PURE_WHITE
    ) = PageEntity(
        id = id,
        journalId = "journal-1",
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = template.name,
        paperGrainEnabled = grainEnabled,
        updatedAt = 1L
    )

    @Test
    fun pagesHudOverlay_grainSwitchSyncsWithLivePagesAndWholeJournalWaitsForTemplateClick() {
        val journal = sampleJournal()
        var pages by mutableStateOf(
            listOf(
                samplePage(id = "page-1", index = 0, grainEnabled = true, template = PaperTemplate.PURE_WHITE),
                samplePage(id = "page-2", index = 1, grainEnabled = false, template = PaperTemplate.DOT_GRID)
            )
        )
        val grainCalls = mutableListOf<Pair<String, Boolean>>()
        val templateCalls = mutableListOf<Triple<String, PaperTemplate, Boolean>>()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f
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
                    onApplyTemplate = { pageId, tmpl, wholeJournal ->
                        templateCalls.add(Triple(pageId, tmpl, wholeJournal))
                    },
                    onToggleGrain = { pageId, enabled ->
                        grainCalls.add(pageId to enabled)
                        pages = pages.map { page ->
                            if (page.id == pageId) page.copy(paperGrainEnabled = enabled) else page
                        }
                    },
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

        // Open page menu -> open paper style sheet
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").performClick()

        // 1. Grain Switch starts ON, toggling updates Room/pages and Switch immediately reflects OFF
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsDisplayed().assertIsOn()
        composeRule.onNodeWithTag("paper_style_grain_switch").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("page-1" to false), grainCalls)
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsOff()

        // Toggling back ON also syncs immediately
        composeRule.onNodeWithTag("paper_style_grain_switch").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("page-1" to false, "page-1" to true), grainCalls)
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsOn()

        // 2. Enabling whole-journal scope Switch must NOT invoke onApplyTemplate before tapping a template card
        composeRule.onNodeWithTag("paper_style_whole_journal_switch").assertIsOff()
        composeRule.onNodeWithTag("paper_style_whole_journal_switch").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_whole_journal_switch").assertIsOn()
        assertTrue(
            "Expected no onApplyTemplate call when toggling whole-journal scope switch",
            templateCalls.isEmpty()
        )

        // 3. Tapping a template card invokes onApplyTemplate once with wholeJournal = true and keeps sheet open for continuous preview
        composeRule.onNodeWithTag("paper_style_template_${PaperTemplate.DOT_GRID.name}").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(Triple("page-1", PaperTemplate.DOT_GRID, true)),
            templateCalls
        )
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsDisplayed()

        // 4. Tapping Done ("完成") closes the sheet
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_grain_switch").assertDoesNotExist()
    }

    @Test
    fun pagesHudOverlay_paperStyleSheetSupportsContinuousPreviewAcrossTintCustomTintGrainAndTemplates() {
        val journal = sampleJournal()
        var pages by mutableStateOf(
            listOf(
                samplePage(id = "page-1", index = 0, grainEnabled = true, template = PaperTemplate.PURE_WHITE)
            )
        )
        val tintCalls = mutableListOf<Pair<String, Long?>>()
        val grainCalls = mutableListOf<Pair<String, Boolean>>()
        val templateCalls = mutableListOf<Triple<String, PaperTemplate, Boolean>>()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f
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
                    onApplyTemplate = { pageId, tmpl, wholeJournal ->
                        templateCalls.add(Triple(pageId, tmpl, wholeJournal))
                        pages = pages.map { if (it.id == pageId) it.copy(paperTemplate = tmpl.name) else it }
                    },
                    onToggleGrain = { pageId, enabled ->
                        grainCalls.add(pageId to enabled)
                        pages = pages.map { if (it.id == pageId) it.copy(paperGrainEnabled = enabled) else it }
                    },
                    onSetPageTint = { pageId, argb ->
                        tintCalls.add(pageId to argb)
                    },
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

        // Open paper style sheet
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").performClick()
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed()

        // Continuously tap preset tints without closing
        val firstPresetTint = com.example.data.model.PageTintCatalog.swatches[1].first
        val secondPresetTint = com.example.data.model.PageTintCatalog.swatches[2].first
        composeRule.onNodeWithTag("paper_style_tint_${firstPresetTint!!.toString(16)}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed()

        composeRule.onNodeWithTag("paper_style_tint_${secondPresetTint!!.toString(16)}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed()

        // Apply custom HSL tint without closing
        composeRule.onNodeWithTag("paper_style_custom_tint_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_apply_custom_tint_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed()
        assertEquals(3, tintCalls.size)

        // Toggle grain & switch multiple templates (including PR #70 ISOMETRIC & PLANNER) without closing
        composeRule.onNodeWithTag("paper_style_grain_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("page-1" to false), grainCalls)

        composeRule.onNodeWithTag("paper_style_template_${PaperTemplate.ISOMETRIC.name}").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed()

        composeRule.onNodeWithTag("paper_style_template_${PaperTemplate.PLANNER.name}").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_done_button").assertIsDisplayed()

        assertEquals(
            listOf(
                Triple("page-1", PaperTemplate.ISOMETRIC, false),
                Triple("page-1", PaperTemplate.PLANNER, false)
            ),
            templateCalls
        )

        // Explicit Done button closes the sheet
        composeRule.onNodeWithTag("paper_style_done_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paper_style_done_button").assertDoesNotExist()
    }

    @Test
    fun pagesHudOverlay_dismissesSheetGracefullyWhenEditedPageDeleted() {
        val journal = sampleJournal()
        var pages by mutableStateOf(
            listOf(
                samplePage(id = "page-1", index = 0, grainEnabled = true),
                samplePage(id = "page-2", index = 1, grainEnabled = false)
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f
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

        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").performClick()
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsDisplayed()

        // Delete the currently edited page while sheet is open
        pages = pages.filterNot { it.id == "page-1" }
        composeRule.waitForIdle()

        // Sheet closes gracefully without crashing
        composeRule.onNodeWithTag("paper_style_grain_switch").assertDoesNotExist()
    }

    @Test
    fun pagesHudOverlay_switchingFromGridToFanSpread_syncsGrainAndAppliesTemplateWithScope() {
        val journal = sampleJournal()
        var hudState by mutableStateOf(
            SceneHudSnapshot(
                mode = SceneMode.GRID,
                focusedJournalId = journal.id,
                currentPageIndex = 0,
                openProgress = 1f,
                gridFanBlend = 1f
            )
        )
        var pages by mutableStateOf(
            listOf(
                samplePage(id = "page-1", index = 0, grainEnabled = true, template = PaperTemplate.PURE_WHITE),
                samplePage(id = "page-2", index = 1, grainEnabled = false, template = PaperTemplate.RULED_LINES)
            )
        )
        val grainCalls = mutableListOf<Pair<String, Boolean>>()
        val templateCalls = mutableListOf<Triple<String, PaperTemplate, Boolean>>()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = hudState,
                    journal = journal,
                    pages = pages,
                    allJournals = listOf(journal),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent() },
                    onBackToShelf = {},
                    onToggleGridAndFan = {
                        hudState = hudState.copy(
                            mode = SceneMode.FAN_SPREAD,
                            gridFanBlend = 0f
                        )
                    },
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
                    onApplyTemplate = { pageId, tmpl, wholeJournal ->
                        templateCalls.add(Triple(pageId, tmpl, wholeJournal))
                    },
                    onToggleGrain = { pageId, enabled ->
                        grainCalls.add(pageId to enabled)
                        pages = pages.map { page ->
                            if (page.id == pageId) page.copy(paperGrainEnabled = enabled) else page
                        }
                    },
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

        // Switch from Grid mode to Fan Spread mode so pages_more_button is shown
        composeRule.onNodeWithTag("pages_toggle_spread_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").performClick()

        // Grain Switch starts ON and syncs to OFF when pages emits updated PageEntity
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsDisplayed().assertIsOn()
        composeRule.onNodeWithTag("paper_style_grain_switch").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("page-1" to false), grainCalls)
        composeRule.onNodeWithTag("paper_style_grain_switch").assertIsOff()

        // Enabling whole-journal scope does not apply template until template card is clicked
        composeRule.onNodeWithTag("paper_style_whole_journal_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(templateCalls.isEmpty())

        composeRule.onNodeWithTag("paper_style_template_${PaperTemplate.SQUARE_GRID.name}").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(Triple("page-1", PaperTemplate.SQUARE_GRID, true)), templateCalls)
    }
}
