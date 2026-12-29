package com.example.ui.components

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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

private enum class StudioSettingsTab(val label: String, val testTag: String) {
    STYLUS("手写笔与手势", "settings_tab_stylus"),
    BACKUP("备份与同步", "settings_tab_backup")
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
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> }
) {
    var selectedTab by remember { mutableStateOf(StudioSettingsTab.STYLUS) }
    var webDavExpanded by remember(settings.webDavCredentialDecryptionFailed) {
        mutableStateOf(settings.webDavUrl.isNotBlank() || settings.webDavCredentialDecryptionFailed)
    }
    var webDavUrl by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var webDavUser by remember(settings.webDavUser) { mutableStateOf(settings.webDavUser) }
    var webDavPass by remember(settings.webDavPass) { mutableStateOf(settings.webDavPass) }
    var webDavPassVisible by remember { mutableStateOf(false) }

    val lastSyncLabel = remember(settings.lastWebDavSyncAt) {
        if (settings.lastWebDavSyncAt > 0L) {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            "上次同步：${fmt.format(java.util.Date(settings.lastWebDavSyncAt))}"
        } else {
            "上次同步：尚未同步"
        }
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
            Text("工作室设置", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)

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
                                    text = tab.label,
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
                            title = "手写笔${stringResource(R.string.action_palm_rejection)}",
                            subtitle = "开启后手写笔专注绘制，手指负责缩放平移与涂抹",
                            checked = settings.palmRejectionEnabled,
                            onCheckedChange = onTogglePalmRejection
                        )
                        SettingSwitchRow(
                            title = stringResource(R.string.setting_rewind_gesture),
                            subtitle = "双指逆时针旋转连续撤回，顺时针连续恢复",
                            checked = settings.rewindGestureEnabled,
                            onCheckedChange = onToggleRewind
                        )
                        SettingSwitchRow(
                            title = "智能图形规整（停顿 0.4s）",
                            subtitle = "画完直线、圆、矩形或箭头后停顿自动平滑校正",
                            checked = settings.smartShapeEnabled,
                            onCheckedChange = onToggleSmartShape
                        )
                        SettingSwitchRow(
                            title = "手写笔侧键临时切橡皮擦",
                            subtitle = "按住 S-Pen / M-Pencil 侧键即刻擦除",
                            checked = settings.stylusBarrelEraser,
                            onCheckedChange = onToggleBarrelEraser
                        )

                        Text("主流安卓手写笔压感曲线调校", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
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
                                Text("本地 .inkpaper 整库备份", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                                Text(
                                    text = "将所有笔记本、画页与拼贴照片打包为单个本地文件，随时离线迁移或恢复。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkMuted
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = onTriggerBackupExport,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                                    ) {
                                        Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("导出备份包")
                                    }
                                    OutlinedButton(
                                        onClick = onTriggerBackupImport,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("导入恢复")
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
                                            text = "WebDAV 私有云同步（坚果云 / NAS）",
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
                                        contentDescription = if (webDavExpanded) "收起 WebDAV 配置" else "展开 WebDAV 配置",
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
                                                    text = "已保存密码解密失败，请重新输入并测试连接",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                        OutlinedTextField(
                                            value = webDavUrl,
                                            onValueChange = { webDavUrl = it },
                                            label = { Text("WebDAV 目录地址") },
                                            placeholder = { Text("https://dav.jianguoyun.com/dav/InkPaper/") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("settings_webdav_url_input")
                                        )
                                        Text(
                                            text = "公网网盘（如坚果云）请使用 https://；局域网 NAS（如 192.168.x.x、10.x.x.x、.local）支持 http://。请先在远端创建目标目录。",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkMuted,
                                            modifier = Modifier.testTag("settings_webdav_url_hint")
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = webDavUser,
                                                onValueChange = { webDavUser = it },
                                                label = { Text("账号") },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_user_input")
                                            )
                                            OutlinedTextField(
                                                value = webDavPass,
                                                onValueChange = { webDavPass = it },
                                                label = { Text("应用密码") },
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
                                                            contentDescription = if (webDavPassVisible) "隐藏密码" else "显示密码"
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
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("测试连接并加密保存凭据")
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { onUploadWebDav(webDavUrl, webDavUser, webDavPass) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("上传同步")
                                            }
                                            OutlinedButton(
                                                onClick = { onDownloadWebDav(webDavUrl, webDavUser, webDavPass) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("拉取恢复")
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
