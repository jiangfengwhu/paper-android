package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.data.local.JournalEntity
import com.example.data.local.PageSearchResult
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.components.GlobalSearchDialog
import com.example.ui.components.SettingsSyncFeedback
import com.example.ui.components.SettingsSyncFeedbackType
import com.example.ui.components.StudioSettingsSheet
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class MinimalShelfSettingsAndSearchUiTest {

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
        id: String = "j-1",
        title: String = "日常速写",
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
    fun spaceHudOverlay_singleMenuConsolidatesSearchTrashSettings_withBadge() {
        val journal = sampleJournal()
        val trashed = sampleJournal(
            id = "j-trash",
            title = "已删手账",
            deletedAt = System.currentTimeMillis() - 5L * 24 * 60 * 60 * 1000
        )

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
                    trashedJournals = listOf(trashed),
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

        // Single top-right entry with non-empty trash badge; menu items hidden until opened
        composeRule.onNodeWithTag("space_settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("space_menu_trash_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("space_search_button").assertDoesNotExist()
        composeRule.onNodeWithTag("space_trash_button").assertDoesNotExist()

        // Open menu -> displays search, trash (with count), and studio settings
        composeRule.onNodeWithTag("space_settings_button").performClick()
        composeRule.onNodeWithTag("space_search_button").assertIsDisplayed()
        composeRule.onNodeWithTag("space_trash_button").assertIsDisplayed()
        composeRule.onNodeWithTag("space_settings_menu_item").assertIsDisplayed()
        composeRule.onNodeWithText("回收站（1）").assertIsDisplayed()
    }

    @Test
    fun spaceHudOverlay_emptyShelfDisablesJournalDependentDockButtons_andShowsGuidance() {
        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = -1,
                        focusedJournalId = null,
                        openProgress = 0f
                    ),
                    journals = emptyList(),
                    trashedJournals = emptyList(),
                    journalPageCounts = emptyMap(),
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

        composeRule.onNodeWithTag("space_empty_hint").assertIsDisplayed()
        composeRule.onNodeWithTag("space_new_journal_fab").assertIsEnabled()
        composeRule.onNodeWithTag("space_grid_open_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("space_import_photo_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("space_new_note_button").assertIsNotEnabled()
    }

    @Test
    fun pagesHudOverlay_emptyJournalDisablesMoreAndDuplicateButtons() {
        val journal = sampleJournal()
        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f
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

        composeRule.onNodeWithTag("pages_more_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("pages_duplicate_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("pages_new_page_fab").assertIsEnabled()
    }

    @Test
    fun studioSettingsSheet_twoTabsCollapsibleWebDavAndPasswordVisibilityToggle() {
        composeRule.setContent {
            InkPaperTheme {
                StudioSettingsSheet(
                    settings = StudioSettings(
                        webDavUrl = "",
                        webDavUser = "alice",
                        webDavPass = "secret-password"
                    ),
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }

        // Default tab is Stylus & Gestures
        composeRule.onNodeWithTag("settings_tab_stylus").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_tab_backup").assertIsDisplayed()
        composeRule.onNodeWithText("手写笔防误触模式").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_webdav_toggle").assertDoesNotExist()

        // Switch to Backup & Sync tab -> WebDAV card collapsed by default when URL is empty
        composeRule.onNodeWithTag("settings_tab_backup").performClick()
        composeRule.onNodeWithText("导出备份包").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_webdav_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_webdav_password_input").assertDoesNotExist()

        // Expand WebDAV card -> password masked by default (EditableText shows bullets),
        // toggle reveals plaintext (EditableText shows actual password)
        composeRule.onNodeWithTag("settings_webdav_toggle").performClick()
        composeRule.onNodeWithTag("settings_webdav_password_input")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText,
                    AnnotatedString("•••••••••••••••")
                )
            )

        composeRule.onNodeWithTag("settings_webdav_password_visibility_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_webdav_password_input")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText,
                    AnnotatedString("secret-password")
                )
            )
    }

    @Test
    fun studioSettingsSheet_displaysWebDavCredentialDecryptionFailureBanner() {
        composeRule.setContent {
            InkPaperTheme {
                StudioSettingsSheet(
                    settings = StudioSettings(
                        webDavUrl = "https://dav.example.com/dav",
                        webDavUser = "alice",
                        webDavPass = "",
                        webDavCredentialDecryptionFailed = true
                    ),
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_tab_backup").performClick()
        composeRule.onNodeWithTag("settings_webdav_credential_error")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("已保存密码解密失败，请重新输入并测试连接")
            .assertIsDisplayed()
    }

    @Test
    fun studioSettingsSheet_disablesBackupAndWebDavButtonsWhileSyncBusy_andReenablesWhenIdle() {
        var isSyncBusy by mutableStateOf(true)
        composeRule.setContent {
            InkPaperTheme {
                StudioSettingsSheet(
                    settings = StudioSettings(
                        webDavUrl = "https://dav.example.com/dav",
                        webDavUser = "alice",
                        webDavPass = "secret"
                    ),
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> },
                    onDismiss = {},
                    isSyncBusy = isSyncBusy
                )
            }
        }

        composeRule.onNodeWithTag("settings_tab_backup").performClick()
        composeRule.waitForIdle()

        val actionTags = listOf(
            "settings_backup_export_button",
            "settings_backup_import_button",
            "settings_webdav_test_button",
            "settings_webdav_upload_button",
            "settings_webdav_download_button"
        )
        for (tag in actionTags) {
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }

        isSyncBusy = false
        composeRule.waitForIdle()

        for (tag in actionTags) {
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
    }

    @Test
    fun studioSettingsSheet_inlineFeedbackBanner_clearsErrorOnWebDavEditAndSupportsManualDismiss() {
        var feedback by mutableStateOf<SettingsSyncFeedback?>(
            SettingsSyncFeedback(
                type = SettingsSyncFeedbackType.ERROR,
                message = "WebDAV 鉴权失败（HTTP 401）",
                id = 1L
            )
        )
        var dismissCount = 0

        composeRule.setContent {
            InkPaperTheme {
                StudioSettingsSheet(
                    settings = StudioSettings(
                        webDavUrl = "https://dav.example.com/dav",
                        webDavUser = "alice",
                        webDavPass = "wrong-pass"
                    ),
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> },
                    onDismiss = {},
                    syncFeedback = feedback,
                    onDismissSyncFeedback = {
                        dismissCount++
                        feedback = null
                    }
                )
            }
        }

        composeRule.onNodeWithTag("settings_tab_backup").performClick()
        composeRule.waitForIdle()

        // Error feedback banner is visible inline
        composeRule.onNodeWithTag("settings_sync_feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithText("WebDAV 鉴权失败（HTTP 401）").assertIsDisplayed()

        // Editing WebDAV URL automatically clears the old error banner
        composeRule.onNodeWithTag("settings_webdav_url_input").performScrollTo().performTextInput("/v2")
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("settings_sync_feedback_banner").assertDoesNotExist()

        // Success feedback banner stays visible across edits and can be manually dismissed
        feedback = SettingsSyncFeedback(
            type = SettingsSyncFeedbackType.SUCCESS,
            message = "WebDAV 连接成功，凭据已加密保存",
            id = 2L
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_sync_feedback_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("WebDAV 连接成功，凭据已加密保存").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_sync_feedback_dismiss").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
        composeRule.onNodeWithTag("settings_sync_feedback_banner").assertDoesNotExist()
    }

    @Test
    fun formatTrashRetentionRemaining_handlesNormalBoundaryAndNullFallback() {
        val now = 1_700_000_000_000L
        val dayMs = 24L * 60 * 60 * 1000
        assertEquals("将在 30 天后自动清理", formatTrashRetentionRemaining(null, nowMillis = now))
        assertEquals("剩余 30 天自动清理", formatTrashRetentionRemaining(now, nowMillis = now))
        assertEquals("剩余 25 天自动清理", formatTrashRetentionRemaining(now - 5 * dayMs, nowMillis = now))
        assertEquals("剩余 1 天自动清理", formatTrashRetentionRemaining(now - 29 * dayMs, nowMillis = now))
        assertEquals("剩余 0 天自动清理", formatTrashRetentionRemaining(now - 30 * dayMs, nowMillis = now))
    }

    @Test
    fun dockCircleButtons_haveAtLeast48dpTouchTarget() {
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

        for (tag in listOf(
            "space_grid_open_button",
            "space_import_photo_button",
            "space_new_note_button"
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            val height = bounds.bottom - bounds.top
            assertTrue("Expected $tag width >= 48.dp, got $width", width >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got $height", height >= 47.5.dp)
        }
    }
}
