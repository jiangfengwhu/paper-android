package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class Unified3DHudNavigationIndicatorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleJournals(count: Int): List<JournalEntity> =
        (0 until count).map { idx ->
            JournalEntity(
                id = "j-$idx",
                title = "笔记本 ${idx + 1}",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = idx,
                createdAt = 1000L + idx,
                updatedAt = 2000L + idx
            )
        }

    private fun samplePages(journalId: String = "j-0", count: Int): List<PageEntity> =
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
    fun scrubberPageMapping_handlesBoundariesClampingAndMidpoints() {
        assertEquals(0, computeScrubberPageIndex(xPx = -50f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 60))
        assertEquals(0, computeScrubberPageIndex(xPx = 20f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 60))
        assertEquals(59, computeScrubberPageIndex(xPx = 280f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 60))
        assertEquals(59, computeScrubberPageIndex(xPx = 450f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 60))

        // Midpoint of 11 pages (0..10) -> index 5
        assertEquals(5, computeScrubberPageIndex(xPx = 150f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 11))

        // Edge cases: 0 or 1 page, degenerate track width
        assertEquals(0, computeScrubberPageIndex(xPx = 150f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 0))
        assertEquals(0, computeScrubberPageIndex(xPx = 150f, trackWidthPx = 300f, horizontalInsetPx = 20f, pageCount = 1))
        assertEquals(0, computeScrubberPageIndex(xPx = 4f, trackWidthPx = 20f, horizontalInsetPx = 15f, pageCount = 10))
        assertEquals(9, computeScrubberPageIndex(xPx = 16f, trackWidthPx = 20f, horizontalInsetPx = 15f, pageCount = 10))

        // Fraction helper clamping
        assertEquals(0f, computeScrubberFraction(-3, 10), 0.0001f)
        assertEquals(0.5f, computeScrubberFraction(5, 11), 0.0001f)
        assertEquals(1f, computeScrubberFraction(99, 10), 0.0001f)
        assertEquals(0f, computeScrubberFraction(0, 1), 0.0001f)
    }

    @Test
    fun scrubberVisibilityRule_requiresAccordionNonMultiSelectAndAtLeastFivePages() {
        assertFalse(shouldShowFanPageScrubber(isGridMode = false, isMultiSelectMode = false, pageCount = 0))
        assertFalse(shouldShowFanPageScrubber(isGridMode = false, isMultiSelectMode = false, pageCount = 4))
        assertTrue(shouldShowFanPageScrubber(isGridMode = false, isMultiSelectMode = false, pageCount = 5))
        assertTrue(shouldShowFanPageScrubber(isGridMode = false, isMultiSelectMode = false, pageCount = 80))
        assertFalse(shouldShowFanPageScrubber(isGridMode = true, isMultiSelectMode = false, pageCount = 20))
        assertFalse(shouldShowFanPageScrubber(isGridMode = false, isMultiSelectMode = true, pageCount = 20))
    }

    @Test
    fun shelfIndicatorWindow_handlesSingleSmallAndSlidingWindowCounts() {
        val empty = computeShelfIndicatorWindow(focusedIndex = 0, totalCount = 0)
        assertTrue(empty.dots.isEmpty())
        assertFalse(empty.showCompactCounter)

        val single = computeShelfIndicatorWindow(focusedIndex = 0, totalCount = 1)
        assertTrue(single.dots.isEmpty())
        assertFalse(single.showCompactCounter)

        // 2..9 journals: all dots rendered at full scale, no compact counter
        val seven = computeShelfIndicatorWindow(focusedIndex = 4, totalCount = 7)
        assertEquals(7, seven.dots.size)
        assertFalse(seven.showCompactCounter)
        assertEquals(5, seven.currentNumber)
        assertEquals(7, seven.totalCount)
        assertTrue(seven.dots.all { it.scale == 1f })
        assertEquals(listOf(4), seven.dots.filter { it.isFocused }.map { it.journalIndex })

        // Out-of-bounds focusedIndex clamped safely
        val clamped = computeShelfIndicatorWindow(focusedIndex = 99, totalCount = 5)
        assertEquals(5, clamped.currentNumber)
        assertTrue(clamped.dots.last().isFocused)

        // > 9 journals: sliding window of 7 dots with edge shrinking + compact counter
        val startWindow = computeShelfIndicatorWindow(focusedIndex = 0, totalCount = 15)
        assertEquals(7, startWindow.dots.size)
        assertTrue(startWindow.showCompactCounter)
        assertEquals(1, startWindow.currentNumber)
        assertEquals(15, startWindow.totalCount)
        assertEquals(0, startWindow.dots.first().journalIndex)
        assertEquals(1f, startWindow.dots.first().scale, 0.001f)
        assertTrue(startWindow.dots.last().scale < startWindow.dots[5].scale)
        assertTrue(startWindow.dots[5].scale < 1f)

        val middleWindow = computeShelfIndicatorWindow(focusedIndex = 7, totalCount = 15)
        assertEquals(7, middleWindow.dots.size)
        assertTrue(middleWindow.showCompactCounter)
        assertEquals(8, middleWindow.currentNumber)
        assertEquals(listOf(4, 5, 6, 7, 8, 9, 10), middleWindow.dots.map { it.journalIndex })
        assertTrue(middleWindow.dots[3].isFocused)
        assertEquals(1f, middleWindow.dots[3].scale, 0.001f)
        assertTrue(middleWindow.dots.first().scale < 0.7f)
        assertTrue(middleWindow.dots.last().scale < 0.7f)

        val endWindow = computeShelfIndicatorWindow(focusedIndex = 14, totalCount = 15)
        assertEquals(7, endWindow.dots.size)
        assertEquals(15, endWindow.currentNumber)
        assertEquals(14, endWindow.dots.last().journalIndex)
        assertTrue(endWindow.dots.last().isFocused)
        assertEquals(1f, endWindow.dots.last().scale, 0.001f)
        assertTrue(endWindow.dots.first().scale < endWindow.dots[1].scale)
    }

    @Test
    fun safeBottomRatio_expandsWhenFanScrubberIsVisibleAndPreservesBaselineOtherwise() {
        val portraitNoScrubber = computePagesSafeBottomRatio(
            navBottomDp = 24f,
            viewportHeightDp = 891f,
            isLandscape = false,
            isCompactHeader = true,
            isGridMode = false,
            isMultiSelectMode = false,
            pageCount = 4
        )
        val portraitWithScrubber = computePagesSafeBottomRatio(
            navBottomDp = 24f,
            viewportHeightDp = 891f,
            isLandscape = false,
            isCompactHeader = true,
            isGridMode = false,
            isMultiSelectMode = false,
            pageCount = 12
        )
        assertTrue(
            "Portrait safeBottomRatio should increase when scrubber is visible ($portraitWithScrubber > $portraitNoScrubber)",
            portraitWithScrubber > portraitNoScrubber + 0.03f
        )

        val landscapeNoScrubber = computePagesSafeBottomRatio(
            navBottomDp = 0f,
            viewportHeightDp = 411f,
            isLandscape = true,
            isCompactHeader = true,
            isGridMode = false,
            isMultiSelectMode = false,
            pageCount = 4
        )
        val landscapeWithScrubber = computePagesSafeBottomRatio(
            navBottomDp = 0f,
            viewportHeightDp = 411f,
            isLandscape = true,
            isCompactHeader = true,
            isGridMode = false,
            isMultiSelectMode = false,
            pageCount = 20
        )
        assertTrue(
            "Landscape safeBottomRatio should increase when scrubber is visible ($landscapeWithScrubber > $landscapeNoScrubber)",
            landscapeWithScrubber > landscapeNoScrubber + 0.05f
        )
        assertTrue("Safe bottom ratio must stay within engine upper bound 0.30f", landscapeWithScrubber <= 0.30f)

        // Grid mode ignores scrubber even with 20 pages
        val gridSmall = computePagesSafeBottomRatio(
            navBottomDp = 24f,
            viewportHeightDp = 891f,
            isLandscape = false,
            isCompactHeader = false,
            isGridMode = true,
            isMultiSelectMode = false,
            pageCount = 4
        )
        val gridLarge = computePagesSafeBottomRatio(
            navBottomDp = 24f,
            viewportHeightDp = 891f,
            isLandscape = false,
            isCompactHeader = false,
            isGridMode = true,
            isMultiSelectMode = false,
            pageCount = 20
        )
        assertEquals(gridSmall, gridLarge, 0.0001f)
    }

    @Test
    fun pagesHudOverlay_scrubberTapAndDragUpdateTargetPageAndShowBubble() {
        val journal = sampleJournals(1).first()
        val pages = samplePages(journal.id, count = 20)
        val scrolledPages = mutableListOf<Int>()
        var currentPage by mutableIntStateOf(0)

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = currentPage,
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
                    onScrollToFanPage = { idx ->
                        scrolledPages += idx
                        currentPage = idx
                    },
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

        val scrubber = composeRule.onNodeWithTag("pages_fan_scrubber")
        scrubber.assertIsDisplayed()

        // Verify compact touch height is strictly within 32dp..40dp
        val bounds = scrubber.getUnclippedBoundsInRoot()
        assertTrue(
            "Scrubber touch height should be compact (32dp..40dp), was ${bounds.height}",
            bounds.height in 32.dp..40.dp
        )

        // Hold down near the right end, verify floating bubble appears with target page label
        scrubber.performTouchInput {
            down(Offset(width * 0.96f, centerY))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pages_scrubber_bubble").assertIsDisplayed()
        assertEquals(19, scrolledPages.last())

        // Drag back to the left edge and release
        scrubber.performTouchInput {
            advanceEventTime(32L)
            moveTo(Offset(width * 0.50f, centerY))
            advanceEventTime(32L)
            moveTo(Offset(width * 0.04f, centerY))
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(0, scrolledPages.last())
        assertEquals(
            "Floating bubble should disappear after pointer release",
            0,
            composeRule.onAllNodesWithTag("pages_scrubber_bubble").fetchSemanticsNodes().size
        )
        // Verify no consecutive duplicate page callbacks
        for (i in 1 until scrolledPages.size) {
            assertTrue(
                "Scrubber must deduplicate consecutive identical page callbacks: $scrolledPages",
                scrolledPages[i] != scrolledPages[i - 1]
            )
        }
    }

    @Test
    fun pagesHudOverlay_hidesScrubberWhenUnderFivePagesOrInGridMode() {
        val journal = sampleJournals(1).first()
        val fourPages = samplePages(journal.id, count = 4)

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
                        canvasZoomProgress = 0f,
                        isMultiSelectMode = false
                    ),
                    journal = journal,
                    pages = fourPages,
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
            composeRule.onAllNodesWithTag("pages_fan_scrubber").fetchSemanticsNodes().size
        )
    }

    @Test
    fun pagesHudOverlay_disablesScrubberTouchWhenChromeAlphaIsZero() {
        val journal = sampleJournals(1).first()
        val pages = samplePages(journal.id, count = 12)
        val scrolledPages = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 0f, // computePagesChromeAlpha == 0f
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
                    onScrollToFanPage = { scrolledPages += it },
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

        composeRule.onNodeWithTag("pages_fan_scrubber").performTouchInput {
            down(Offset(width * 0.8f, centerY))
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Scrubber must ignore touch events when HUD chromeAlpha is 0",
            scrolledPages.isEmpty()
        )
    }

    @Test
    fun spaceHudOverlay_hidesPositionIndicatorForSingleJournal() {
        val journals = sampleJournals(1)
        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 0,
                        focusedJournalId = journals.first().id,
                        openProgress = 0f
                    ),
                    journals = journals,
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf(journals.first().id to 3),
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
            0,
            composeRule.onAllNodesWithTag("shelf_position_indicator").fetchSemanticsNodes().size
        )
    }

    @Test
    fun spaceHudOverlay_rendersDotsForSevenJournalsAndSlidingWindowWithCounterForTwelveJournals() {
        val sevenJournals = sampleJournals(7)
        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 4,
                        focusedJournalId = sevenJournals[4].id,
                        openProgress = 0f
                    ),
                    journals = sevenJournals,
                    trashedJournals = emptyList(),
                    journalPageCounts = sevenJournals.associate { it.id to 5 },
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

        composeRule.onNodeWithTag("shelf_position_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("shelf_position_dot_focused", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("shelf_position_compact_counter", useUnmergedTree = true).fetchSemanticsNodes().size
        )
    }

    @Test
    fun spaceHudOverlay_landscapeWithTwelveJournalsShowsCompactCounterAndTitle() {
        val twelveJournals = sampleJournals(12)
        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.size(width = 640.dp, height = 360.dp)) {
                    SpaceHudOverlay(
                        hud = SceneHudSnapshot(
                            mode = SceneMode.SHELF,
                            focusedJournalIndex = 5,
                            focusedJournalId = twelveJournals[5].id,
                            openProgress = 0f
                        ),
                        journals = twelveJournals,
                        trashedJournals = emptyList(),
                        journalPageCounts = twelveJournals.associate { it.id to 8 },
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
        }

        composeRule.onNodeWithText("笔记本 6").assertIsDisplayed()
        composeRule.onNodeWithTag("shelf_position_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("shelf_position_compact_counter", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("6 / 12", useUnmergedTree = true).assertIsDisplayed()
    }
}
