package com.example.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.StudioSettings
import com.example.data.model.StylusPreset
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary
import kotlinx.coroutines.delay

enum class SettingsSyncFeedbackType {
    SUCCESS,
    ERROR,
    CANCELLED
}

data class SettingsSyncFeedback(
    val type: SettingsSyncFeedbackType,
    val message: String,
    val id: Long = System.nanoTime()
)

private enum class StudioSettingsTab(@StringRes val labelRes: Int, val testTag: String) {
    STYLUS(R.string.settings_tab_stylus, "settings_tab_stylus"),
    BACKUP(R.string.settings_tab_backup, "settings_tab_backup")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSettingsSheet(
    settings: StudioSettings,
    onDismiss: () -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onToggleRewind: (Boolean) -> Unit,
    onToggleSmartShape: (Boolean) -> Unit,
    onToggleBarrelEraser: (Boolean) -> Unit,
    onSelectStylusPreset: (StylusPreset) -> Unit,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    onUploadWebDav: (String, String, String) -> Unit,
    onDownloadWebDav: (String, String, String) -> Unit,
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> },
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(StudioSettingsTab.STYLUS) }
    var webDavExpanded by remember(settings.webDavCredentialDecryptionFailed) {
        mutableStateOf(settings.webDavUrl.isNotBlank() || settings.webDavCredentialDecryptionFailed)
    }
    var webDavUrl by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var webDavUser by remember(settings.webDavUser) { mutableStateOf(settings.webDavUser) }
    var webDavPass by remember(settings.webDavPass) { mutableStateOf(settings.webDavPass) }
    var webDavPassVisible by remember { mutableStateOf(false) }

    val latestOnDismissSyncFeedback by rememberUpdatedState(onDismissSyncFeedback)
    LaunchedEffect(syncFeedback?.id) {
        val feedback = syncFeedback ?: return@LaunchedEffect
        if (feedback.type != SettingsSyncFeedbackType.ERROR) {
            delay(5_000L)
            latestOnDismissSyncFeedback()
        }
    }

    val formattedSyncTime = remember(settings.lastWebDavSyncAt) {
        if (settings.lastWebDavSyncAt > 0L) {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            fmt.format(java.util.Date(settings.lastWebDavSyncAt))
        } else {
            null
        }
    }
    val lastSyncLabel = if (formattedSyncTime != null) {
        stringResource(R.string.settings_last_sync_at, formattedSyncTime)
    } else {
        stringResource(R.string.settings_last_sync_never)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.common_studio_settings),
                style = MaterialTheme.typography.headlineMedium,
                color = InkCharcoal
            )

            // Two-segment switcher: Stylus & Gestures (default) vs Backup & Sync
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White,
                border = BorderStroke(1.dp, StudioTrayBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StudioSettingsTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        Surface(
                            onClick = { selectedTab = tab },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) InkCharcoal else Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .testTag(tab.testTag)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(tab.labelRes),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) Color.White else InkMuted
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    StudioSettingsTab.STYLUS -> {
                        SettingSwitchRow(
                            title = stringResource(
                                R.string.settings_stylus_palm_rejection,
                                stringResource(R.string.action_palm_rejection)
                            ),
                            subtitle = stringResource(R.string.settings_stylus_palm_rejection_subtitle),
                            checked = settings.palmRejectionEnabled,
                            onCheckedChange = onTogglePalmRejection
                        )
                        SettingSwitchRow(
                            title = stringResource(R.string.setting_rewind_gesture),
                            subtitle = stringResource(R.string.settings_rewind_gesture_subtitle),
                            checked = settings.rewindGestureEnabled,
                            onCheckedChange = onToggleRewind
                        )
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_smart_shape_title),
                            subtitle = stringResource(R.string.settings_smart_shape_subtitle),
                            checked = settings.smartShapeEnabled,
                            onCheckedChange = onToggleSmartShape
                        )
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_barrel_eraser_title),
                            subtitle = stringResource(R.string.settings_barrel_eraser_subtitle),
                            checked = settings.stylusBarrelEraser,
                            onCheckedChange = onToggleBarrelEraser
                        )

                        Text(
                            stringResource(R.string.settings_stylus_pressure_tuning),
                            style = MaterialTheme.typography.titleSmall,
                            color = InkCharcoal
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            StylusPreset.entries.forEach { preset ->
                                val selected = preset == settings.stylusPreset
                                Surface(
                                    onClick = { onSelectStylusPreset(preset) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                                    border = BorderStroke(
                                        width = if (selected) 1.8.dp else 1.dp,
                                        color = if (selected) TerracottaPrimary else StudioTrayBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = InkCharcoal,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }

                    StudioSettingsTab.BACKUP -> {
                        if (syncFeedback != null) {
                            SyncFeedbackInlineBanner(
                                feedback = syncFeedback,
                                onDismiss = onDismissSyncFeedback
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, StudioTrayBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    stringResource(R.string.settings_backup_local_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = InkCharcoal
                                )
                                Text(
                                    text = stringResource(R.string.settings_backup_local_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkMuted
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = onTriggerBackupExport,
                                        enabled = !isSyncBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("settings_backup_export_button"),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                                    ) {
                                        Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.settings_backup_export))
                                    }
                                    OutlinedButton(
                                        onClick = onTriggerBackupImport,
                                        enabled = !isSyncBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("settings_backup_import_button"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(stringResource(R.string.settings_backup_import))
                                    }
                                }
                            }
                        }

                        // Collapsible WebDAV Private Cloud Sync card
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, StudioTrayBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { webDavExpanded = !webDavExpanded }
                                        .padding(14.dp)
                                        .testTag("settings_webdav_toggle"),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_webdav_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = InkCharcoal
                                        )
                                        Text(
                                            text = lastSyncLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkMuted
                                        )
                                    }
                                    Icon(
                                        imageVector = if (webDavExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = stringResource(
                                            if (webDavExpanded) R.string.cd_settings_webdav_collapse else R.string.cd_settings_webdav_expand
                                        ),
                                        tint = InkMuted
                                    )
                                }

                                AnimatedVisibility(visible = webDavExpanded) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (settings.webDavCredentialDecryptionFailed) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("settings_webdav_credential_error")
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.settings_webdav_decrypt_failed),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                        OutlinedTextField(
                                            value = webDavUrl,
                                            onValueChange = {
                                                webDavUrl = it
                                                if (syncFeedback?.type == SettingsSyncFeedbackType.ERROR) {
                                                    onDismissSyncFeedback()
                                                }
                                            },
                                            label = { Text(stringResource(R.string.settings_webdav_url_label)) },
                                            placeholder = { Text("https://dav.jianguoyun.com/dav/InkPaper/") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("settings_webdav_url_input")
                                        )
                                        Text(
                                            text = stringResource(R.string.settings_webdav_url_hint),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkMuted,
                                            modifier = Modifier.testTag("settings_webdav_url_hint")
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = webDavUser,
                                                onValueChange = {
                                                    webDavUser = it
                                                    if (syncFeedback?.type == SettingsSyncFeedbackType.ERROR) {
                                                        onDismissSyncFeedback()
                                                    }
                                                },
                                                label = { Text(stringResource(R.string.settings_webdav_user_label)) },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_user_input")
                                            )
                                            OutlinedTextField(
                                                value = webDavPass,
                                                onValueChange = {
                                                    webDavPass = it
                                                    if (syncFeedback?.type == SettingsSyncFeedbackType.ERROR) {
                                                        onDismissSyncFeedback()
                                                    }
                                                },
                                                label = { Text(stringResource(R.string.settings_webdav_password_label)) },
                                                singleLine = true,
                                                isError = settings.webDavCredentialDecryptionFailed && webDavPass.isEmpty(),
                                                visualTransformation = if (webDavPassVisible) {
                                                    VisualTransformation.None
                                                } else {
                                                    PasswordVisualTransformation()
                                                },
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Password
                                                ),
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = { webDavPassVisible = !webDavPassVisible },
                                                        modifier = Modifier.testTag("settings_webdav_password_visibility_toggle")
                                                    ) {
                                                        Icon(
                                                            imageVector = if (webDavPassVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                            contentDescription = stringResource(
                                                                if (webDavPassVisible) R.string.cd_settings_hide_password else R.string.cd_settings_show_password
                                                            )
                                                        )
                                                    }
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_password_input")
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onTestWebDav(webDavUrl, webDavUser, webDavPass) },
                                            enabled = !isSyncBusy,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("settings_webdav_test_button"),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text(stringResource(R.string.settings_webdav_test_and_save))
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { onUploadWebDav(webDavUrl, webDavUser, webDavPass) },
                                                enabled = !isSyncBusy,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_upload_button"),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(R.string.settings_webdav_upload))
                                            }
                                            OutlinedButton(
                                                onClick = { onDownloadWebDav(webDavUrl, webDavUser, webDavPass) },
                                                enabled = !isSyncBusy,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_download_button"),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(R.string.settings_webdav_download))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncFeedbackInlineBanner(
    feedback: SettingsSyncFeedback,
    onDismiss: () -> Unit
) {
    val containerColor: Color
    val borderColor: Color
    val contentColor: Color
    val icon = when (feedback.type) {
        SettingsSyncFeedbackType.ERROR -> {
            containerColor = MaterialTheme.colorScheme.errorContainer
            borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            contentColor = MaterialTheme.colorScheme.onErrorContainer
            Icons.Rounded.ErrorOutline
        }
        SettingsSyncFeedbackType.SUCCESS -> {
            containerColor = Color(0xFFEAF5EC)
            borderColor = Color(0xFF2E7D32).copy(alpha = 0.35f)
            contentColor = Color(0xFF1B5E20)
            Icons.Rounded.CheckCircleOutline
        }
        SettingsSyncFeedbackType.CANCELLED -> {
            containerColor = Color(0xFFF3EFE8)
            borderColor = StudioTrayBorder
            contentColor = InkCharcoal
            Icons.Rounded.Info
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_sync_feedback_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = feedback.message,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_sync_feedback_message")
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("settings_sync_feedback_dismiss")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_close),
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = InkMuted)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
