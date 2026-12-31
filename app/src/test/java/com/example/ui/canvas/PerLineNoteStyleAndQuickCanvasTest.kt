package com.example.ui.canvas

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperNoteLayoutSpec
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.PagesHudOverlay
import com.example.ui.SpaceHudOverlay
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PerLineNoteStyleAndQuickCanvasTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleJournal(id: String = "j-1", title: String = "旅行手帐"): JournalEntity =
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

    private fun samplePages(journalId: String = "j-1", count: Int = 2): List<PageEntity> =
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
    fun parseLines_handlesMixedPrefixesAndLegacyFallbackCompatibility() {
        val mixedText = "# 今日目标\n• 整理手帐灵感\n- [ ] 完成单元测试\n- [x] 提交代码\n普通正文说明"
        val parsed = PaperNoteFormatter.parseLines(mixedText, NoteBlockStyle.BODY)

        assertEquals(5, parsed.size)
        assertEquals(NoteBlockStyle.HEADING, parsed[0].style)
        assertEquals("今日目标", parsed[0].text)
        assertEquals(NoteBlockStyle.BULLET, parsed[1].style)
        assertEquals("整理手帐灵感", parsed[1].text)
        assertEquals(NoteBlockStyle.CHECKLIST, parsed[2].style)
        assertEquals("完成单元测试", parsed[2].text)
        assertFalse(parsed[2].checked)
        assertEquals(NoteBlockStyle.CHECKLIST, parsed[3].style)
        assertEquals("提交代码", parsed[3].text)
        assertTrue(parsed[3].checked)
        assertEquals(NoteBlockStyle.BODY, parsed[4].style)
        assertEquals("普通正文说明", parsed[4].text)

        // Legacy note without line prefixes maps cleanly via fallback blockStyle
        val legacyHeading = PaperNoteFormatter.parseLines("旧版标题第一行\n旧版标题第二行", NoteBlockStyle.HEADING)
        assertEquals(2, legacyHeading.size)
        assertTrue(legacyHeading.all { it.style == NoteBlockStyle.HEADING })
        assertEquals("旧版标题第一行", legacyHeading[0].text)

        val legacyChecklist = PaperNoteFormatter.parseLines("买牛奶\n带伞", NoteBlockStyle.CHECKLIST)
        assertEquals(2, legacyChecklist.size)
        assertTrue(legacyChecklist.all { it.style == NoteBlockStyle.CHECKLIST && !it.checked })
    }

    @Test
    fun cycleLineBlockStyle_onlyMutatesTargetLineAndPreservesSiblingLines() {
        val initial = "# 标题行\n• 要点行\n- [ ] 待办行\n普通正文"

        // Cycle line 3 (BODY -> HEADING), lines 0..2 must remain untouched
        val afterBodyToHeading = PaperNoteFormatter.cycleLineBlockStyle(
            text = initial,
            lineIndex = 3,
            forward = true,
            fallbackBlockStyle = NoteBlockStyle.BODY
        )
        assertEquals("# 标题行\n• 要点行\n- [ ] 待办行\n# 普通正文", afterBodyToHeading)

        // Cycle line 1 (BULLET -> CHECKLIST), sibling lines remain untouched
        val afterBulletToChecklist = PaperNoteFormatter.cycleLineBlockStyle(
            text = afterBodyToHeading,
            lineIndex = 1,
            forward = true,
            fallbackBlockStyle = NoteBlockStyle.BODY
        )
        assertEquals("# 标题行\n- [ ] 要点行\n- [ ] 待办行\n# 普通正文", afterBulletToChecklist)

        // Legacy note without explicit prefixes: cycling line 0 preserves line 1's legacy style
        val legacyAfterCycle = PaperNoteFormatter.cycleLineBlockStyle(
            text = "旧标题一\n旧标题二",
            lineIndex = 0,
            forward = true,
            fallbackBlockStyle = NoteBlockStyle.HEADING
        )
        assertEquals("• 旧标题一\n# 旧标题二", legacyAfterCycle)
    }

    @Test
    fun toggleChecklistItem_onlyTogglesTargetChecklistLineInMixedNote() {
        val mixed = "# 今日计划\n• 阅读\n- [ ] 写代码\n- [x] 跑步"
        val toggled = PaperNoteFormatter.toggleChecklistItem(mixed, 2)
        assertEquals("# 今日计划\n• 阅读\n- [x] 写代码\n- [x] 跑步", toggled)

        val toggledBack = PaperNoteFormatter.toggleChecklistItem(toggled, 2)
        assertEquals(mixed, toggledBack)
    }

    @Test
    fun computeNextNotePlacement_staggersConsecutiveNotesWithoutOverlap() {
        val placed = mutableListOf<CanvasTextNote>()
        val coords = mutableListOf<Pair<Float, Float>>()

        repeat(4) { idx ->
            val (nx, ny) = PaperNoteLayoutSpec.computeNextNotePlacement(placed)
            assertTrue("x=$nx out of bounds", nx in 0.08f..0.72f)
            assertTrue("y=$ny out of bounds", ny in 0.14f..0.78f)
            coords.forEach { (px, py) ->
                assertTrue(
                    "Note $idx at ($nx, $ny) overlapped previous note at ($px, $py)",
                    kotlin.math.abs(nx - px) >= 0.03f || kotlin.math.abs(ny - py) >= 0.03f
                )
            }
            coords += nx to ny
            placed += CanvasTextNote(
                id = "n_$idx",
                text = "便签 $idx",
                x = nx,
                y = ny
            )
        }
    }

    @Test
    fun floatingTextNoteItem_rendersMixedLinesAndSupportsSingleLineSwipeAndChecklistToggle() {
        var note by mutableStateOf(
            CanvasTextNote(
                id = "mixed_1",
                text = "# 周末清单\n• 买咖啡豆\n- [ ] 整理书桌\n附注说明",
                x = 0.12f,
                y = 0.20f,
                blockStyle = NoteBlockStyle.BODY.name
            )
        )
        val swipedLines = mutableListOf<Pair<Int, Boolean>>()
        val toggledLines = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = 1080f,
                        containerHeightPx = 1920f,
                        viewportState = CanvasViewportState(),
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = { lineIdx ->
                            toggledLines += lineIdx
                            note = note.copy(text = PaperNoteFormatter.toggleChecklistItem(note.text, lineIdx))
                        },
                        onCycleLineStyle = { lineIdx, forward ->
                            swipedLines += lineIdx to forward
                            val nextText = PaperNoteFormatter.cycleLineBlockStyle(
                                text = note.text,
                                lineIndex = lineIdx,
                                forward = forward,
                                fallbackBlockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
                            )
                            note = note.copy(text = nextText)
                        }
                    )
                }
            }
        }

        // All 4 block styles render simultaneously in one card
        composeRule.onNodeWithTag("heading_item_text_mixed_1_0", useUnmergedTree = true).assertTextContains("周末清单")
        composeRule.onNodeWithTag("bullet_item_text_mixed_1_1", useUnmergedTree = true).assertTextContains("买咖啡豆")
        composeRule.onNodeWithTag("checklist_item_text_mixed_1_2", useUnmergedTree = true).assertTextContains("整理书桌")
        composeRule.onNodeWithTag("body_item_text_mixed_1_3", useUnmergedTree = true).assertTextContains("附注说明")

        // Toggling checklist on line 2 only updates line 2
        composeRule.onNodeWithTag("checklist_toggle_mixed_1_2", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(2), toggledLines)
        assertTrue(note.text.contains("- [x] 整理书桌"))
        assertTrue(note.text.startsWith("# 周末清单\n• 买咖啡豆\n"))

        // Horizontal swipe cycles only the touched line, leaving other lines untouched
        val beforeSwipeLines = PaperNoteFormatter.parseLines(note.text, NoteBlockStyle.BODY)
        composeRule.onNodeWithTag("floating_text_note_mixed_1").performTouchInput {
            swipeRight(
                startX = left + 20f,
                endX = left + 220f,
                durationMillis = 120L
            )
        }
        composeRule.waitForIdle()
        assertTrue("Expected a line swipe callback", swipedLines.isNotEmpty())
        val (cycledLine, forward) = swipedLines.last()
        assertTrue(forward)
        val afterSwipeLines = PaperNoteFormatter.parseLines(note.text, NoteBlockStyle.BODY)
        assertEquals(4, afterSwipeLines.size)
        for (i in 0 until 4) {
            if (i == cycledLine) {
                assertNotEquals(beforeSwipeLines[i].style, afterSwipeLines[i].style)
            } else {
                assertEquals(beforeSwipeLines[i].style, afterSwipeLines[i].style)
            }
        }
    }

    @Test
    fun inlineCanvasTextNoteEditor_blankDismissDoesNotSaveAndImeCompositionPreserved() {
        var dismissCount = 0
        var saveCount = 0

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = null,
                    defaultColorArgb = 0xFF1F2329L,
                    colorOptions = listOf(0xFF1F2329L),
                    containerWidthPx = 1080f,
                    containerHeightPx = 1920f,
                    viewportState = CanvasViewportState(),
                    onDismiss = { dismissCount += 1 },
                    onSave = { _, _, _, _, _, _ -> saveCount += 1 },
                    onDelete = null
                )
            }
        }

        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        assertEquals(0, saveCount)

        // Verify IME composition value is preserved across recomposition when text matches
        val composing = TextFieldValue(
            text = "ceshi",
            selection = TextRange(5),
            composition = TextRange(0, 5)
        )
        val reconciled = reconcileListRowTextFieldValue(cached = composing, rowText = "ceshi")
        assertEquals(TextRange(0, 5), reconciled.composition)
        assertEquals("ceshi", reconciled.text)
    }

    @Test
    fun spaceHudQuickNoteButton_bypassesQuickNoteDialogAndTriggersDirectCanvasCallback() {
        val journal = sampleJournal(id = "journal_1")
        var spaceQuickCreateJournalId: String? = null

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
                    journalPageCounts = mapOf(journal.id to 3),
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onQuickCreateTextPageInJournal = { journalId ->
                        spaceQuickCreateJournalId = journalId
                    },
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

        composeRule.onNodeWithTag("space_new_note_button").performClick()
        composeRule.waitForIdle()
        assertEquals("journal_1", spaceQuickCreateJournalId)
        composeRule.onNodeWithText("新建文字页").assertDoesNotExist()
    }

    @Test
    fun pagesHudQuickNoteButton_bypassesQuickNoteDialogAndTriggersDirectCanvasCallback() {
        val journal = sampleJournal(id = "journal_2")
        val pages = samplePages(journalId = journal.id, count = 2)
        var gridQuickCreateCount = 0

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.GRID,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        openProgress = 1f,
                        gridFanBlend = 1f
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
                    onQuickCreateTextPage = { gridQuickCreateCount += 1 },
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

        composeRule.onNodeWithTag("grid_new_note_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, gridQuickCreateCount)
        composeRule.onNodeWithText("新建文字页").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun exportEngine_rendersMixedPerLineNoteAndLegacyNoteOnLightAndDarkPaper() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mixedNote = CanvasTextNote(
            id = "export_mixed",
            text = "# 标题行\n• 要点一\n- [ ] 待办项\n- [x] 已完成项\n正文说明",
            x = 0.14f,
            y = 0.18f,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F2329L,
            fontSizeSp = 22f,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val legacyNote = CanvasTextNote(
            id = "export_legacy",
            text = "旧版无前缀标题",
            x = 0.14f,
            y = 0.62f,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F2329L,
            fontSizeSp = 22f,
            blockStyle = NoteBlockStyle.HEADING.name
        )

        val lightRender = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(
                notes = listOf(mixedNote, legacyNote),
                pageBackgroundArgb = 0xFFFAF8F5L
            ),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 720,
            height = 1080
        )
        val darkRender = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(
                notes = listOf(
                    mixedNote.copy(colorArgb = 0xFFF4F1EAL),
                    legacyNote.copy(colorArgb = 0xFFF4F1EAL)
                ),
                pageBackgroundArgb = 0xFF1E2024L
            ),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 720,
            height = 1080
        )

        val lightBitmap = lightRender.bitmap
        val darkBitmap = darkRender.bitmap
        try {
            var lightNonBgPixels = 0
            var darkNonBgPixels = 0
            for (y in 0 until lightBitmap.height step 4) {
                for (x in 0 until lightBitmap.width step 4) {
                    if (lightBitmap.getPixel(x, y) != 0xFFFAF8F5.toInt()) lightNonBgPixels++
                    if (darkBitmap.getPixel(x, y) != 0xFF1E2024.toInt()) darkNonBgPixels++
                }
            }
            assertTrue("Expected rendered mixed-line note pixels on light paper", lightNonBgPixels > 200)
            assertTrue("Expected rendered mixed-line note pixels on dark paper", darkNonBgPixels > 200)
        } finally {
            lightBitmap.recycle()
            darkBitmap.recycle()
        }
    }

    @Test
    fun inlineEditorAndFloatingNote_preserveBlankLinesAndLosslessBodyPrefixesAcrossSaveAndReopen() {
        var savedNote by mutableStateOf<CanvasTextNote?>(null)
        var editing by mutableStateOf(true)

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (editing) {
                        InlineCanvasTextNoteEditor(
                            initial = savedNote,
                            defaultColorArgb = 0xFF1F2329L,
                            colorOptions = listOf(0xFF1F2329L),
                            containerWidthPx = 1080f,
                            containerHeightPx = 1920f,
                            viewportState = CanvasViewportState(),
                            onDismiss = {},
                            onSave = { text, fontStyle, colorArgb, fontSizeSp, bgTintArgb, blockStyle ->
                                savedNote = CanvasTextNote(
                                    id = "lossless_1",
                                    text = text,
                                    x = 0.12f,
                                    y = 0.20f,
                                    fontStyle = fontStyle.name,
                                    colorArgb = colorArgb,
                                    fontSizeSp = fontSizeSp,
                                    backgroundTintArgb = bgTintArgb,
                                    blockStyle = blockStyle.name
                                )
                                editing = false
                            },
                            onDelete = null
                        )
                    } else {
                        savedNote?.let { note ->
                            FloatingTextNoteItem(
                                note = note,
                                containerWidthPx = 1080f,
                                containerHeightPx = 1920f,
                                viewportState = CanvasViewportState(),
                                onEdit = { editing = true },
                                onMove = { _, _ -> },
                                onToggleChecklistItem = {}
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Type literal syntax prefixes on BODY rows separated by a blank paragraph line
        composeRule.onNodeWithTag("inline_note_text_input").performTextInput("# 标题样例")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_text_input").performTextInput("\n")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_1").performTextInput("\n")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_2").performTextInput("- [ ] 样例")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_2").performTextInput("\n")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_3").performTextInput("• 样例")
        composeRule.waitForIdle()

        // Commit & exit edit mode
        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        assertTrue("Note should be saved", savedNote != null)
        // Floating note must render all 3 literal body rows + intermediate blank line
        composeRule.onNodeWithTag("body_item_text_lossless_1_0", useUnmergedTree = true).assertTextContains("# 标题样例")
        composeRule.onNodeWithTag("blank_row_lossless_1_1", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("body_item_text_lossless_1_2", useUnmergedTree = true).assertTextContains("- [ ] 样例")
        composeRule.onNodeWithTag("body_item_text_lossless_1_3", useUnmergedTree = true).assertTextContains("• 样例")

        // Reopen editor and verify exact lossless restoration
        editing = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_0").assertTextContains("# 标题样例")
        composeRule.onNodeWithTag("inline_note_row_input_2").assertTextContains("- [ ] 样例")
        composeRule.onNodeWithTag("inline_note_row_input_3").assertTextContains("• 样例")
    }

    @Test
    fun floatingNoteAndInlineEditor_useUnifiedPerLineSpacingEliminating3xBodyDrift() {
        val bodyNote = CanvasTextNote(
            id = "spacing_body",
            text = "正文第一行\n正文第二行\n正文第三行",
            x = 0.10f,
            y = 0.10f,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 20f,
            blockStyle = NoteBlockStyle.BODY.name
        )
        val checklistNote = CanvasTextNote(
            id = "spacing_check",
            text = "- [ ] 待办第一行\n- [ ] 待办第二行\n- [ ] 待办第三行",
            x = 0.10f,
            y = 0.50f,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 20f,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = bodyNote,
                        containerWidthPx = 780f,
                        containerHeightPx = 1400f,
                        viewportState = CanvasViewportState(),
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {}
                    )
                    FloatingTextNoteItem(
                        note = checklistNote,
                        containerWidthPx = 780f,
                        containerHeightPx = 1400f,
                        viewportState = CanvasViewportState(),
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bodyRow0 = composeRule.onNodeWithTag("body_row_spacing_body_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bodyRow1 = composeRule.onNodeWithTag("body_row_spacing_body_1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val checkRow0 = composeRule.onNodeWithTag("checklist_row_spacing_check_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val checkRow1 = composeRule.onNodeWithTag("checklist_row_spacing_check_1", useUnmergedTree = true).getUnclippedBoundsInRoot()

        val bodyGapDp = bodyRow1.top - bodyRow0.bottom
        val checkGapDp = checkRow1.top - checkRow0.bottom
        assertTrue(
            "Expected CHECKLIST row spacing ($checkGapDp) to be strictly larger than BODY row spacing ($bodyGapDp)",
            checkGapDp > bodyGapDp
        )
        // At 780f width, scale = 2.0 -> BODY = 4px, CHECKLIST = 12px (ratio ~3x)
        val ratio = checkGapDp.value / bodyGapDp.value.coerceAtLeast(0.001f)
        assertEquals(3.0f, ratio, 0.35f)
    }

    @Test
    fun floatingTextNoteItem_rowHorizontalSwipePreviewsOnlyTargetRowWithZeroCardDisplacement() {
        val note = CanvasTextNote(
            id = "row_swipe_iso",
            text = "- [ ] 第一条待办\n- [ ] 第二条待办",
            x = 0.14f,
            y = 0.20f,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 20f,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val swipedLines = mutableListOf<Pair<Int, Boolean>>()
        val movedPositions = mutableListOf<Pair<Float, Float>>()

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = 1080f,
                        containerHeightPx = 1920f,
                        viewportState = CanvasViewportState(),
                        onEdit = {},
                        onMove = { nx, ny -> movedPositions += nx to ny },
                        onToggleChecklistItem = {},
                        onCycleLineStyle = { lineIdx, forward -> swipedLines += lineIdx to forward }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cardBefore = composeRule.onNodeWithTag("floating_text_note_row_swipe_iso").getUnclippedBoundsInRoot()
        val row0Before = composeRule.onNodeWithTag("checklist_row_row_swipe_iso_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val row1Before = composeRule.onNodeWithTag("checklist_row_row_swipe_iso_1", useUnmergedTree = true).getUnclippedBoundsInRoot()

        // Hold mid-swipe horizontally on row 0 without lifting yet
        composeRule.onNodeWithTag("floating_text_note_row_swipe_iso").performTouchInput {
            down(Offset(left + 60f, top + 24f))
            advanceEventTime(30L)
            moveBy(Offset(140f, 0f))
            advanceEventTime(30L)
        }
        composeRule.waitForIdle()

        val cardMidSwipe = composeRule.onNodeWithTag("floating_text_note_row_swipe_iso").getUnclippedBoundsInRoot()
        val row0MidSwipe = composeRule.onNodeWithTag("checklist_row_row_swipe_iso_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val row1MidSwipe = composeRule.onNodeWithTag("checklist_row_row_swipe_iso_1", useUnmergedTree = true).getUnclippedBoundsInRoot()

        assertEquals(
            "Whole card X must not move during row horizontal swipe",
            cardBefore.left.value,
            cardMidSwipe.left.value,
            0.5f
        )
        assertEquals(
            "Whole card Y must not move during row horizontal swipe",
            cardBefore.top.value,
            cardMidSwipe.top.value,
            0.5f
        )
        assertTrue(
            "Target row 0 should show damped positive horizontal preview (before=${row0Before.left}, mid=${row0MidSwipe.left})",
            row0MidSwipe.left > row0Before.left
        )
        assertEquals(
            "Sibling row 1 must remain stationary during row 0 swipe",
            row1Before.left.value,
            row1MidSwipe.left.value,
            0.5f
        )

        // Release pointer -> preview resets to 0 and triggers row swipe callback (never card move)
        composeRule.onNodeWithTag("floating_text_note_row_swipe_iso").performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        val row0AfterUp = composeRule.onNodeWithTag("checklist_row_row_swipe_iso_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("Row 0 preview offset must reset to 0 on pointer up", row0Before.left.value, row0AfterUp.left.value, 0.5f)
        assertEquals(listOf(0 to true), swipedLines)
        assertTrue("Row swipe must not invoke onMove", movedPositions.isEmpty())
    }

    @Test
    fun floatingTextNoteItem_rowHorizontalSwipeTurningVerticalAbortsAndZeroesOffset() {
        val note = CanvasTextNote(
            id = "row_swipe_abort",
            text = "- [ ] 取消横滑测试",
            x = 0.14f,
            y = 0.20f,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 20f,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val swipedLines = mutableListOf<Pair<Int, Boolean>>()
        val movedPositions = mutableListOf<Pair<Float, Float>>()

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = 1080f,
                        containerHeightPx = 1920f,
                        viewportState = CanvasViewportState(),
                        onEdit = {},
                        onMove = { nx, ny -> movedPositions += nx to ny },
                        onToggleChecklistItem = {},
                        onCycleLineStyle = { lineIdx, forward -> swipedLines += lineIdx to forward }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rowBefore = composeRule.onNodeWithTag("checklist_row_row_swipe_abort_0", useUnmergedTree = true).getUnclippedBoundsInRoot()

        // Start horizontally, then veer strongly vertically before lifting
        composeRule.onNodeWithTag("floating_text_note_row_swipe_abort").performTouchInput {
            down(Offset(left + 60f, top + 24f))
            advanceEventTime(30L)
            moveBy(Offset(70f, 0f))
            advanceEventTime(30L)
            moveBy(Offset(0f, 150f))
            advanceEventTime(30L)
        }
        composeRule.waitForIdle()

        val rowMidAbort = composeRule.onNodeWithTag("checklist_row_row_swipe_abort_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(
            "Aborted row swipe must immediately zero row preview offset",
            rowBefore.left.value,
            rowMidAbort.left.value,
            0.5f
        )

        composeRule.onNodeWithTag("floating_text_note_row_swipe_abort").performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        assertTrue("Aborted swipe must not trigger style change", swipedLines.isEmpty())
        assertTrue("Aborted swipe must not move the card", movedPositions.isEmpty())
    }

    @Test
    fun inlineCanvasTextNoteEditor_checklistRowSwipeChecksUnchecksAndDowngradesWithoutWrapping() {
        var savedText: String? = null
        var savedStyle: NoteBlockStyle? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = CanvasTextNote(
                        id = "inline_checklist_swipe",
                        text = "- [ ] 待办一\n- [x] 待办二\n- [x] 待办三\n- [ ] 待办四",
                        x = 0.08f,
                        y = 0.16f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    ),
                    defaultColorArgb = 0xFF1F2329L,
                    colorOptions = listOf(0xFF1F2329L),
                    containerWidthPx = 320f,
                    containerHeightPx = 470f,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { text, _, _, _, _, blockStyle ->
                        savedText = text
                        savedStyle = blockStyle
                    },
                    onDelete = null
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Row 0: unchecked checklist swipe right -> checked (stays CHECKLIST)
        composeRule.onNodeWithTag("inline_note_row_container_0").performTouchInput {
            swipeRight(startX = left + 60f, endX = left + 180f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        // 2. Row 1: checked checklist swipe right -> remains checked, does NOT wrap to BODY
        composeRule.onNodeWithTag("inline_note_row_container_1").performTouchInput {
            swipeRight(startX = left + 60f, endX = left + 180f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        // 3. Row 2: checked checklist swipe left -> unchecked (stays CHECKLIST)
        composeRule.onNodeWithTag("inline_note_row_container_2").performTouchInput {
            swipeLeft(startX = right - 8f, endX = right - 128f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        // 4. Row 3: unchecked checklist swipe left -> downgrades to BULLET
        composeRule.onNodeWithTag("inline_note_row_container_3").performTouchInput {
            swipeLeft(startX = right - 8f, endX = right - 128f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals("- [x] 待办一\n- [x] 待办二\n- [ ] 待办三\n• 待办四", savedText)
        assertEquals(NoteBlockStyle.BODY, savedStyle)
    }
}
