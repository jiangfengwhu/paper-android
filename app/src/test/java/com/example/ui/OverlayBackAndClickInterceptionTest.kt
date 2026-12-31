package com.example.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.ExportProgressOverlay
import com.example.RenderErrorRecoveryOverlay
import com.example.SyncProgressOverlay
import com.example.classifySettingsSyncFeedbackType
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudioSettings
import com.example.ui.components.SettingsSyncFeedback
import com.example.ui.components.SettingsSyncFeedbackType
import com.example.ui.components.StudioSettingsSheet
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class OverlayBackAndClickInterceptionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun pressSystemBack() {
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun exportProgressOverlay_cancellable_backPressCancelsAndReleasesScopeOnDismiss() {
        var showOverlay by mutableStateOf(true)
        var cancelCalls = 0
        var underlyingBackCalls = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    BackHandler { underlyingBackCalls++ }
                    if (showOverlay) {
                        ExportProgressOverlay(
                            state = ExportProgressState(
                                stageMessage = "正在导出第 1 / 3 页",
                                currentPage = 1,
                                totalPages = 3,
                                cancellable = true
                            ),
                            onCancel = { cancelCalls++ },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        pressSystemBack()
        assertEquals(1, cancelCalls)
        assertEquals(0, underlyingBackCalls)

        showOverlay = false
        composeRule.waitForIdle()

        pressSystemBack()
        assertEquals(1, cancelCalls)
        assertEquals(1, underlyingBackCalls)
    }

    @Test
    fun exportProgressOverlay_nonCancellable_backPressConsumedWithoutCancellingOrPropagating() {
        var cancelCalls = 0
        var underlyingBackCalls = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    BackHandler { underlyingBackCalls++ }
                    ExportProgressOverlay(
                        state = ExportProgressState(
                            stageMessage = "正在写入文件…",
                            cancellable = false
                        ),
                        onCancel = { cancelCalls++ },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        composeRule.waitForIdle()

        pressSystemBack()
        assertEquals(0, cancelCalls)
        assertEquals(0, underlyingBackCalls)
    }

    @Test
    fun syncProgressOverlay_cancellable_backPressCancelsAndReleasesScopeOnDismiss() {
        var showOverlay by mutableStateOf(true)
        var cancelCalls = 0
        var underlyingBackCalls = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    BackHandler { underlyingBackCalls++ }
                    if (showOverlay) {
                        SyncProgressOverlay(
                            state = SyncOperationState(
                                type = SyncOperationType.WEBDAV_UPLOAD,
                                stageMessage = "正在同步到 WebDAV…",
                                cancellable = true
                            ),
                            onCancel = { cancelCalls++ },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        pressSystemBack()
        assertEquals(1, cancelCalls)
        assertEquals(0, underlyingBackCalls)

        showOverlay = false
        composeRule.waitForIdle()

        pressSystemBack()
        assertEquals(1, cancelCalls)
        assertEquals(1, underlyingBackCalls)
    }

    @Test
    fun syncProgressOverlay_nonCancellable_backPressConsumedWithoutCancellingOrPropagating() {
        var cancelCalls = 0
        var underlyingBackCalls = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    BackHandler { underlyingBackCalls++ }
                    SyncProgressOverlay(
                        state = SyncOperationState(
                            type = SyncOperationType.BACKUP_IMPORT,
                            stageMessage = "正在恢复备份…",
                            cancellable = false
                        ),
                        onCancel = { cancelCalls++ },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        composeRule.waitForIdle()

        pressSystemBack()
        assertEquals(0, cancelCalls)
        assertEquals(0, underlyingBackCalls)
    }

    @Test
    fun renderErrorRecoveryOverlay_backPressAndExitButtonInvokeOnExitWhileBlockingBackdropClicks() {
        var showOverlay by mutableStateOf(true)
        var retryCalls = 0
        var exitCalls = 0
        var underlyingBackCalls = 0
        var underlyingClicks = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    BackHandler { underlyingBackCalls++ }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { underlyingClicks++ }
                            .testTag("underlying_scene")
                    )
                    if (showOverlay) {
                        RenderErrorRecoveryOverlay(
                            errorMessage = "EGL 上下文初始化失败",
                            onRetry = { retryCalls++ },
                            onExit = { exitCalls++ },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("render_error_overlay_root")
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("3D 视图加载失败").assertIsDisplayed()
        composeRule.onNodeWithTag("render_error_exit_button").assertIsDisplayed()
        composeRule.onNodeWithTag("render_error_retry_button").assertIsDisplayed()

        // System back invokes onExit without reaching underlying BackHandler or triggering retry
        pressSystemBack()
        assertEquals(1, exitCalls)
        assertEquals(0, underlyingBackCalls)
        assertEquals(0, retryCalls)

        // Clicking outside the recovery card (top-left backdrop corner) must still be intercepted
        composeRule.onNodeWithTag("render_error_overlay_root").performTouchInput {
            click(Offset(4f, 4f))
        }
        composeRule.waitForIdle()
        assertEquals(0, underlyingClicks)
        assertEquals(0, retryCalls)
        assertEquals(1, exitCalls)

        // Explicit secondary exit button invokes onExit
        composeRule.onNodeWithText("退出应用").performClick()
        assertEquals(2, exitCalls)
        assertEquals(0, retryCalls)

        // Retry button inside the card remains clickable
        composeRule.onNodeWithText("重试").performClick()
        assertEquals(1, retryCalls)

        // Removing the overlay unregisters its BackHandler
        showOverlay = false
        composeRule.waitForIdle()
        pressSystemBack()
        assertEquals(1, underlyingBackCalls)
    }

    @Test
    fun syncProgressOverlay_displaysDeterminateProgressAndByteCounts_whilePreservingCancel() {
        var cancelCalls = 0
        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    SyncProgressOverlay(
                        state = SyncOperationState(
                            type = SyncOperationType.WEBDAV_UPLOAD,
                            stageMessage = "正在上传",
                            cancellable = true,
                            bytesTransferred = 512L * 1024L,
                            totalBytes = 1024L * 1024L
                        ),
                        onCancel = { cancelCalls++ },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sync_progress_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_progress_detail").assertIsDisplayed()
        composeRule.onNodeWithText("50% · 512.0 KB / 1.00 MB").assertIsDisplayed()

        composeRule.onNodeWithText("取消").performClick()
        assertEquals(1, cancelCalls)
    }

    @Test
    fun syncProgressOverlay_rendersAboveOpenStudioSettingsSheet_andCancelShowsInlineFeedback() {
        var showSync by mutableStateOf(true)
        var feedback by mutableStateOf<SettingsSyncFeedback?>(null)
        var cancelCalls = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    StudioSettingsSheet(
                        settings = StudioSettings(webDavUrl = "https://dav.example.com/dav"),
                        onDismiss = {},
                        onTogglePalmRejection = {},
                        onToggleRewind = {},
                        onToggleSmartShape = {},
                        onToggleBarrelEraser = {},
                        onSelectStylusPreset = {},
                        onTriggerBackupExport = {},
                        onTriggerBackupImport = {},
                        onUploadWebDav = { _, _, _ -> },
                        onDownloadWebDav = { _, _, _ -> },
                        isSyncBusy = showSync,
                        syncFeedback = feedback,
                        onDismissSyncFeedback = { feedback = null }
                    )
                    if (showSync) {
                        SyncProgressOverlay(
                            state = SyncOperationState(
                                type = SyncOperationType.WEBDAV_UPLOAD,
                                stageMessage = "正在上传",
                                cancellable = true,
                                bytesTransferred = 256L * 1024L,
                                totalBytes = 1024L * 1024L
                            ),
                            onCancel = {
                                cancelCalls++
                                showSync = false
                                feedback = SettingsSyncFeedback(
                                    type = SettingsSyncFeedbackType.CANCELLED,
                                    message = "已取消当前操作"
                                )
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // SyncProgressOverlay Dialog is visible and interactive above ModalBottomSheet
        composeRule.onNodeWithTag("sync_progress_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_progress_stage").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_progress_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_progress_detail").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_progress_cancel_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(1, cancelCalls)
        composeRule.onNodeWithTag("sync_progress_overlay").assertDoesNotExist()

        // Switch to Backup & Sync tab inside the still-open sheet and verify inline cancelled feedback
        composeRule.onNodeWithTag("settings_tab_backup").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_sync_feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithText("已取消当前操作").assertIsDisplayed()
    }

    @Test
    fun classifySettingsSyncFeedbackType_distinguishesSuccessErrorAndCancelledMessages() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        assertEquals(
            SettingsSyncFeedbackType.CANCELLED,
            classifySettingsSyncFeedbackType(context, "已取消当前操作", SyncOperationType.WEBDAV_UPLOAD)
        )
        assertEquals(
            SettingsSyncFeedbackType.CANCELLED,
            classifySettingsSyncFeedbackType(context, "已取消恢复", SyncOperationType.BACKUP_IMPORT)
        )
        assertEquals(
            SettingsSyncFeedbackType.CANCELLED,
            classifySettingsSyncFeedbackType(context, "已取消覆盖上传", SyncOperationType.WEBDAV_UPLOAD)
        )

        assertEquals(
            SettingsSyncFeedbackType.SUCCESS,
            classifySettingsSyncFeedbackType(context, "已导出 .inkpaper 整库备份（共 3 本笔记本）", SyncOperationType.BACKUP_EXPORT)
        )
        assertEquals(
            SettingsSyncFeedbackType.SUCCESS,
            classifySettingsSyncFeedbackType(context, "已同步至 WebDAV：https://dav.example.com/dav/InkPaper/backup.inkpaper", SyncOperationType.WEBDAV_UPLOAD)
        )
        assertEquals(
            SettingsSyncFeedbackType.SUCCESS,
            classifySettingsSyncFeedbackType(context, "WebDAV 连接成功，凭据已加密保存", SyncOperationType.WEBDAV_TEST)
        )
        assertEquals(
            SettingsSyncFeedbackType.SUCCESS,
            classifySettingsSyncFeedbackType(context, "已恢复备份：更新 2 本笔记本、5 张画页", SyncOperationType.BACKUP_IMPORT)
        )
        assertEquals(
            SettingsSyncFeedbackType.SUCCESS,
            classifySettingsSyncFeedbackType(context, "备份内容已是最新，无需恢复", SyncOperationType.BACKUP_IMPORT)
        )

        assertEquals(
            SettingsSyncFeedbackType.ERROR,
            classifySettingsSyncFeedbackType(
                context,
                "WebDAV 连接成功，但${PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR}",
                SyncOperationType.WEBDAV_TEST
            )
        )
        assertEquals(
            SettingsSyncFeedbackType.ERROR,
            classifySettingsSyncFeedbackType(context, "HTTP 401：认证未通过，请检查账号或应用密码", SyncOperationType.WEBDAV_TEST)
        )
        assertEquals(
            SettingsSyncFeedbackType.ERROR,
            classifySettingsSyncFeedbackType(context, InkPaperViewModel.BUSY_SYNC_OR_EXPORT_MESSAGE, SyncOperationType.WEBDAV_UPLOAD)
        )
        assertEquals(
            SettingsSyncFeedbackType.ERROR,
            classifySettingsSyncFeedbackType(context, "已保存密码解密失败，请重新输入并测试连接", SyncOperationType.WEBDAV_DOWNLOAD)
        )
    }
}
