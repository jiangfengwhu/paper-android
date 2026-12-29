package com.example.ui

import android.graphics.Rect
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.DisplayCutoutCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
@Config(sdk = [36], qualifiers = "w891dp-h411dp-land-xxhdpi")
class HudHorizontalSafePaddingTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleJournal(id: String = "j-safe", title: String = "横屏画册"): JournalEntity =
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

    private fun samplePages(journalId: String = "j-safe", count: Int = 3): List<PageEntity> =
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

    private fun dispatchLandscapeHorizontalInsets(leftCutoutDp: Int, rightNavDp: Int) {
        composeRule.runOnUiThread {
            val density = composeRule.activity.resources.displayMetrics.density
            val leftPx = (leftCutoutDp * density).toInt()
            val rightPx = (rightNavDp * density).toInt()
            val decor = composeRule.activity.window.decorView
            val insets = WindowInsetsCompat.Builder()
                .setDisplayCutout(
                    DisplayCutoutCompat(
                        Insets.of(leftPx, 0, 0, 0),
                        Rect(0, 0, leftPx, 120),
                        null,
                        null,
                        null,
                        Insets.NONE
                    )
                )
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(leftPx, 0, 0, 0)
                )
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, rightPx, 0)
                )
                .build()
            ViewCompat.dispatchApplyWindowInsets(decor, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun pagesHudOverlay_landscapeCutoutAndSideNavInsetsShiftTopControlsWhileKeepingScrimFullWidth() {
        val journal = sampleJournal()
        val pages = samplePages(journal.id)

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
        composeRule.waitForIdle()

        val initialBackBounds = composeRule.onNodeWithTag("pages_back_to_space_button").getUnclippedBoundsInRoot()
        val initialSettingsBounds = composeRule.onNodeWithTag("pages_settings_button").getUnclippedBoundsInRoot()

        val leftCutoutDp = 44
        val rightNavDp = 48
        dispatchLandscapeHorizontalInsets(leftCutoutDp = leftCutoutDp, rightNavDp = rightNavDp)

        val insetBackBounds = composeRule.onNodeWithTag("pages_back_to_space_button").getUnclippedBoundsInRoot()
        val insetSettingsBounds = composeRule.onNodeWithTag("pages_settings_button").getUnclippedBoundsInRoot()
        val scrimBounds = composeRule.onNodeWithTag("grid_bottom_gradient_scrim").getUnclippedBoundsInRoot()

        assertTrue(
            "Left back button must shift right to clear left display cutout (initial=${initialBackBounds.left}, after=${insetBackBounds.left})",
            insetBackBounds.left >= initialBackBounds.left + (leftCutoutDp - 2).dp
        )
        assertTrue(
            "Right settings button must shift left to clear right navigation bar (initial=${initialSettingsBounds.right}, after=${insetSettingsBounds.right})",
            insetSettingsBounds.right <= initialSettingsBounds.right - (rightNavDp - 2).dp
        )
        assertEquals(
            "Full-width bottom gradient scrim must remain edge-to-edge at left=0dp",
            0f,
            scrimBounds.left.value,
            1f
        )
    }

    @Test
    fun spaceHudOverlay_landscapeSideNavInsetsShiftTopMenuButtonInward() {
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
                    journalPageCounts = mapOf(journal.id to 3),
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
        composeRule.waitForIdle()

        val initialMenuBounds = composeRule.onNodeWithTag("space_settings_button").getUnclippedBoundsInRoot()

        val rightNavDp = 48
        dispatchLandscapeHorizontalInsets(leftCutoutDp = 44, rightNavDp = rightNavDp)

        val insetMenuBounds = composeRule.onNodeWithTag("space_settings_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Space top-right menu button must shift left to clear right navigation bar (initial=${initialMenuBounds.right}, after=${insetMenuBounds.right})",
            insetMenuBounds.right <= initialMenuBounds.right - (rightNavDp - 2).dp
        )
    }
}
