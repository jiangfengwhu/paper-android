package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.ui.canvas.PhysicalToolTray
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
class DeleteConfirmationDialogsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleJournal(id: String, title: String, deletedAt: Long? = null): JournalEntity {
        return JournalEntity(
            id = id,
            title = title,
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L,
            deletedAt = deletedAt
        )
    }

    private fun samplePage(id: String, journalId: String, index: Int): PageEntity {
        return PageEntity(
            id = id,
            journalId = journalId,
            pageIndex = index,
            title = "第 ${index + 1} 页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 2000L
        )
    }

    @Test
    fun spaceHudOverlay_trashButtonsHaveAtLeast12dpSpacing_andPermanentDeleteRequiresConfirmation() {
        val trashed = sampleJournal("j_trash_1", "旅行手账", deletedAt = 3000L)
        val permanentlyDeleted = mutableListOf<JournalEntity>()

        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(openProgress = 0f),
                    journals = listOf(sampleJournal("j_active_1", "日常笔记")),
                    trashedJournals = listOf(trashed),
                    journalPageCounts = mapOf("j_active_1" to 2),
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
                    onPermanentDeleteJournal = { permanentlyDeleted += it },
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

        // Open Trash bottom sheet via consolidated top-right menu
        composeRule.onNodeWithTag("space_settings_button").performClick()
        composeRule.onNodeWithTag("space_trash_button").performClick()
        composeRule.onNodeWithTag("trash_restore_${trashed.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("trash_permanent_delete_${trashed.id}").assertIsDisplayed()

        // Verify horizontal spacing between Restore and Permanent Delete buttons is >= 12dp
        val restoreBounds = composeRule.onNodeWithTag("trash_restore_${trashed.id}").getUnclippedBoundsInRoot()
        val deleteBounds = composeRule.onNodeWithTag("trash_permanent_delete_${trashed.id}").getUnclippedBoundsInRoot()
        val horizontalGap = deleteBounds.left - restoreBounds.right
        assertTrue(
            "Expected horizontal gap >= 12.dp between Restore and Permanent Delete, got $horizontalGap",
            horizontalGap >= 11.5.dp
        )

        // Tap Permanent Delete -> should show confirmation dialog without deleting yet
        composeRule.onNodeWithTag("trash_permanent_delete_${trashed.id}").performClick()
        assertTrue(permanentlyDeleted.isEmpty())
        composeRule.onNodeWithTag("confirm_permanent_delete_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("永久删除笔记本").assertIsDisplayed()
        composeRule.onNodeWithText("确定要永久删除《旅行手账》吗？", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("取消").assertIsDisplayed()
        composeRule.onNodeWithText("永久删除").assertIsDisplayed()

        // Cancel preserves journal
        composeRule.onNodeWithTag("cancel_permanent_delete_button").performClick()
        composeRule.onNodeWithTag("confirm_permanent_delete_dialog").assertDoesNotExist()
        assertTrue(permanentlyDeleted.isEmpty())

        // Re-open confirmation and confirm -> invokes onPermanentDeleteJournal
        composeRule.onNodeWithTag("trash_permanent_delete_${trashed.id}").performClick()
        composeRule.onNodeWithTag("confirm_permanent_delete_button").performClick()
        assertEquals(listOf(trashed), permanentlyDeleted)
    }

    @Test
    fun physicalToolTray_clearCanvasHasDivider_andRequiresConfirmation() {
        var clearCount = 0

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = CanvasToolState(),
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/3",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onOpenColorMixer = {},
                    onSetTrayExpanded = {},
                    onPickPhoto = {},
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = { clearCount++ },
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageTint = {}
                )
            }
        }

        // Open Photo & Studio drawer and verify divider between Next Page and Clear Canvas
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_next_page").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("drawer_clear_canvas_divider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("drawer_clear_canvas").performScrollTo().assertIsDisplayed().performClick()

        // Must show confirmation dialog and NOT clear yet
        assertEquals(0, clearCount)
        composeRule.onNodeWithTag("confirm_clear_canvas_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("清空当前画页").assertIsDisplayed()
        composeRule.onNodeWithText("取消").assertIsDisplayed()
        composeRule.onNodeWithText("清空").assertIsDisplayed()

        // Cancel preserves canvas
        composeRule.onNodeWithTag("cancel_clear_canvas_button").performClick()
        composeRule.onNodeWithTag("confirm_clear_canvas_dialog").assertDoesNotExist()
        assertEquals(0, clearCount)

        // Re-open drawer, tap Clear Canvas, and confirm
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("drawer_clear_canvas").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_clear_canvas_button").performClick()
        assertEquals(1, clearCount)
    }

    @Test
    fun pagesHudOverlay_batchDeleteTwoOrMorePagesRequiresConfirmation_singlePageDeletesImmediately() {
        val journal = sampleJournal("j1", "画册")
        val pages = listOf(
            samplePage("p1", "j1", 0),
            samplePage("p2", "j1", 1),
            samplePage("p3", "j1", 2)
        )
        var hudState by mutableStateOf(
            SceneHudSnapshot(
                openProgress = 1f,
                gridFanBlend = 1f,
                isMultiSelectMode = true,
                selectedPageIds = setOf("p1", "p2")
            )
        )
        val deletedBatches = mutableListOf<List<PageEntity>>()
        var multiSelectEnabled = true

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
                    onToggleGridAndFan = {},
                    onSetMultiSelect = { enabled ->
                        multiSelectEnabled = enabled
                        hudState = hudState.copy(isMultiSelectMode = enabled)
                    },
                    onScrollToFanPage = {},
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreatePageAfter = { _, _ -> },
                    onCreatePageWithPhoto = {},
                    onCreatePageWithNote = { _, _ -> },
                    onDuplicatePage = {},
                    onDuplicatePages = {},
                    onDeletePage = {},
                    onDeletePages = { deletedBatches += it },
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

        // 2 selected pages -> requires confirmation dialog
        composeRule.onNodeWithTag("pages_batch_delete_button").performClick()
        assertTrue(deletedBatches.isEmpty())
        composeRule.onNodeWithTag("confirm_batch_delete_pages_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("删除 2 张画页").assertIsDisplayed()
        composeRule.onNodeWithText("确定要删除选中的 2 张画页吗？删除后可在下方提示条中点击「撤销」恢复。").assertIsDisplayed()

        // Cancel preserves selection and does not delete
        composeRule.onNodeWithTag("cancel_batch_delete_pages_button").performClick()
        composeRule.onNodeWithTag("confirm_batch_delete_pages_dialog").assertDoesNotExist()
        assertTrue(deletedBatches.isEmpty())
        assertTrue(multiSelectEnabled)

        // Confirm deletes both pages and exits multi-select
        composeRule.onNodeWithTag("pages_batch_delete_button").performClick()
        composeRule.onNodeWithTag("confirm_batch_delete_pages_button").performClick()
        assertEquals(1, deletedBatches.size)
        assertEquals(listOf("p1", "p2"), deletedBatches.first().map { it.id })
        assertFalse(multiSelectEnabled)

        // 1 selected page -> deletes immediately without batch confirmation dialog
        hudState = hudState.copy(isMultiSelectMode = true, selectedPageIds = setOf("p3"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pages_batch_delete_button").performClick()
        composeRule.onNodeWithTag("confirm_batch_delete_pages_dialog").assertDoesNotExist()
        assertEquals(2, deletedBatches.size)
        assertEquals(listOf("p3"), deletedBatches[1].map { it.id })
    }

    @Test
    fun pagesHudOverlay_enteringMultiSelectFromGrid_batchDeleteUsesIdenticalConfirmationCopyAndBehavior() {
        val journal = sampleJournal("j1", "画册")
        val pages = listOf(
            samplePage("p1", "j1", 0),
            samplePage("p2", "j1", 1),
            samplePage("p3", "j1", 2)
        )
        var hudState by mutableStateOf(
            SceneHudSnapshot(
                openProgress = 1f,
                gridFanBlend = 1f,
                isMultiSelectMode = false,
                selectedPageIds = emptySet()
            )
        )
        val deletedBatches = mutableListOf<List<PageEntity>>()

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
                    onToggleGridAndFan = {},
                    onSetMultiSelect = { enabled ->
                        hudState = hudState.copy(
                            isMultiSelectMode = enabled,
                            selectedPageIds = if (enabled) hudState.selectedPageIds else emptySet()
                        )
                    },
                    onScrollToFanPage = {},
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreatePageAfter = { _, _ -> },
                    onCreatePageWithPhoto = {},
                    onCreatePageWithNote = { _, _ -> },
                    onDuplicatePage = {},
                    onDuplicatePages = {},
                    onDeletePage = {},
                    onDeletePages = { deletedBatches += it },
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

        // Enter multi-select mode from Grid HUD and select 2 pages
        composeRule.onNodeWithTag("grid_multiselect_button").performClick()
        hudState = hudState.copy(selectedPageIds = setOf("p1", "p2"))
        composeRule.waitForIdle()

        // Tap batch delete -> displays identical confirmation dialog
        composeRule.onNodeWithTag("pages_batch_delete_button").performClick()
        assertTrue(deletedBatches.isEmpty())
        composeRule.onNodeWithTag("confirm_batch_delete_pages_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("删除 2 张画页").assertIsDisplayed()
        composeRule.onNodeWithText("确定要删除选中的 2 张画页吗？删除后可在下方提示条中点击「撤销」恢复。").assertIsDisplayed()

        // Cancel preserves selection
        composeRule.onNodeWithTag("cancel_batch_delete_pages_button").performClick()
        composeRule.onNodeWithTag("confirm_batch_delete_pages_dialog").assertDoesNotExist()
        assertTrue(deletedBatches.isEmpty())

        // Confirm deletes both pages
        composeRule.onNodeWithTag("pages_batch_delete_button").performClick()
        composeRule.onNodeWithTag("confirm_batch_delete_pages_button").performClick()
        assertEquals(1, deletedBatches.size)
        assertEquals(listOf("p1", "p2"), deletedBatches.first().map { it.id })
    }
}
