package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w640dp-h360dp-xxhdpi")
class CompactLandscapeHudScrollTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleJournal(
        id: String,
        title: String,
        deletedAt: Long? = null
    ): JournalEntity = JournalEntity(
        id = id,
        title = title,
        coverType = "BUILTIN",
        coverValue = "cloth_espresso",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        deletedAt = deletedAt,
        createdAt = 1000L,
        updatedAt = 2000L
    )

    @Test
    fun compactLandscape_trashSheetWithManyItemsScrollsToBottomItem_andShowsRetentionCopy() {
        val active = sampleJournal(id = "j-active", title = "主手账")
        val now = System.currentTimeMillis()
        val trashed = (1..16).map { idx ->
            sampleJournal(
                id = "j-trash-$idx",
                title = "回收站手账 $idx",
                deletedAt = if (idx == 16) null else now - idx * 24L * 60 * 60 * 1000
            )
        }

        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 0,
                        focusedJournalId = active.id,
                        openProgress = 0f
                    ),
                    journals = listOf(active),
                    trashedJournals = trashed,
                    journalPageCounts = mapOf(active.id to 2),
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

        composeRule.onNodeWithTag("space_settings_button").performClick()
        composeRule.onNodeWithTag("space_trash_button").performClick()
        composeRule.onNodeWithText("移入回收站的笔记本将保留 30 天", substring = true)
            .assertIsDisplayed()

        // Scroll LazyColumn to the 16th item in compact 360dp landscape height
        composeRule.onNodeWithTag("trash_journal_list")
            .performScrollToNode(hasTestTag("trash_restore_j-trash-16"))
        composeRule.onNodeWithTag("trash_restore_j-trash-16").assertIsDisplayed()
        composeRule.onNodeWithText("将在 30 天后自动清理").assertIsDisplayed()
    }

    @Test
    fun compactLandscape_quickNoteAndMovePagesDialogsScrollToBottomControls() {
        val current = sampleJournal(id = "j-0", title = "当前笔记本")
        val allJournals = listOf(current) + (1..16).map { idx ->
            sampleJournal(id = "j-$idx", title = "目标笔记本 $idx")
        }
        val pages = listOf(
            PageEntity(
                id = "p-0",
                journalId = current.id,
                pageIndex = 0,
                title = "封面页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 2000L
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = current.id,
                        currentPageIndex = 0,
                        openProgress = 1f
                    ),
                    journal = current,
                    pages = pages,
                    allJournals = allJournals,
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

        // Open More menu -> Move Page dialog with 16 destination journals and scroll to last one
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("移动到其他笔记本").performClick()
        composeRule.onNodeWithTag("move_pages_destination_list")
            .performScrollToNode(hasTestTag("move_destination_j-16"))
        composeRule.onNodeWithTag("move_destination_j-16").assertIsDisplayed()
    }

    @Test
    fun compactLandscape_scrollableHudDialogScrollsToBottomItem() {
        composeRule.setContent {
            InkPaperTheme {
                ScrollableHudDialog(
                    onDismissRequest = {},
                    title = { androidx.compose.material3.Text("紧凑横屏长内容弹窗") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {}) {
                            androidx.compose.material3.Text("确定")
                        }
                    }
                ) {
                    (1..18).forEach { idx ->
                        androidx.compose.material3.Text("说明条目 #$idx：用于在 360dp 高度下验证垂直滚动")
                    }
                }
            }
        }

        composeRule.onNodeWithText("说明条目 #18：用于在 360dp 高度下验证垂直滚动")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("确定").assertIsDisplayed()
    }

    @Test
    fun compactLandscape_scrollableHudBottomSheetScrollsToBottomItem() {
        composeRule.setContent {
            InkPaperTheme {
                ScrollableHudBottomSheet(
                    onDismissRequest = {},
                    header = { androidx.compose.material3.Text("紧凑横屏底部面板") }
                ) {
                    (1..18).forEach { idx ->
                        androidx.compose.material3.Text("底部面板选项 #$idx")
                    }
                }
            }
        }

        composeRule.onNodeWithText("底部面板选项 #18")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun compactLandscape_restoreConfirmationDialogScrollsAndMergesRadioFocus() {
        var confirmedStrategy: com.example.data.local.RestoreConflictStrategy? = null
        composeRule.setContent {
            InkPaperTheme {
                com.example.RestoreConfirmationDialog(
                    sourceLabel = "本地备份",
                    summary = com.example.data.local.BackupRestoreSummary(
                        journalCount = 5,
                        pageCount = 24,
                        conflictJournalCount = 2,
                        conflictPageCount = 7,
                        localNewerJournalCount = 1,
                        localNewerPageCount = 3
                    ),
                    onConfirm = { confirmedStrategy = it },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("restore_confirmation_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("全部覆盖恢复")
            .performScrollTo()
            .assertIsDisplayed()

        // Ensure exactly 2 merged Role.RadioButton nodes (one per card, no duplicate focus on inner RadioButton)
        val radioNodes = composeRule.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.Role,
                androidx.compose.ui.semantics.Role.RadioButton
            )
        ).fetchSemanticsNodes()
        org.junit.Assert.assertEquals("Expected exactly 2 merged RadioButton option cards", 2, radioNodes.size)
        radioNodes.forEach { node ->
            val texts = node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            org.junit.Assert.assertTrue("Each RadioButton card should merge its label text", texts.isNotEmpty())
        }

        composeRule.onNodeWithText("全部覆盖恢复").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认恢复").performClick()
        org.junit.Assert.assertEquals(
            com.example.data.local.RestoreConflictStrategy.OVERWRITE_ALL,
            confirmedStrategy
        )
    }
}
