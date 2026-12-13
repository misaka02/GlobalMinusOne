package com.example.globalminusone.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.backup.DEFAULT_WEB_DAV_REMOTE_PATH
import com.example.globalminusone.data.backup.WEB_DAV_PROVIDER_PRESETS
import com.example.globalminusone.data.backup.WEB_DAV_RETENTION_OPTIONS
import com.example.globalminusone.data.backup.WebDavProviderPreset
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.sanitizeHistoryRetentionCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WebDavConfigDialog(
    initial: WebDavSyncConfig,
    onDismiss: () -> Unit,
    onSave: (WebDavSyncConfig) -> Unit,
    onSaveError: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var serverUrl by remember(initial) { mutableStateOf(initial.serverUrl) }
    var username by remember(initial) { mutableStateOf(initial.username) }
    var password by remember(initial) { mutableStateOf(initial.password) }
    var remotePath by remember(initial) { mutableStateOf(initial.remotePath.ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }) }
    var passphrase by remember(initial) { mutableStateOf(initial.encryptionPassphrase) }
    var historyRetention by remember(initial) { mutableIntStateOf(sanitizeHistoryRetentionCount(initial.historyRetentionCount)) }
    var selectedPresetHint by remember { mutableStateOf<String?>(null) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun buildDraft() = initial.copy(
        serverUrl = serverUrl.trim(), username = username.trim(), password = password,
        remotePath = remotePath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH },
        encryptionPassphrase = passphrase,
        historyRetentionCount = historyRetention
    )

    WorkspaceDialogFrame(
        title = "配置 WebDAV 加密同步",
        subtitle = "公网地址强制 HTTPS；加密口令仅本地持有，遗忘后无法恢复远端快照",
        onDismiss = { if (!saving) onDismiss() },
        dismissButton = { SyncActionButton("取消", onDismiss, enabled = !saving, style = SYNC_BTN_TEXT) },
        confirmButton = {
            WebDavConfigConfirmRow(
                testing = testing, saving = saving, canSave = passphrase.length >= 6 && serverUrl.isNotBlank(),
                onTest = {
                    testing = true; testStatus = "正在测试连接…"
                    scope.launch {
                        testStatus = WebDavSyncClient.testConnection(buildDraft()).getOrElse { it.message ?: "连接失败" }
                        testing = false
                    }
                },
                onSave = {
                    saving = true
                    val updated = buildDraft()
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.save(context, updated) }
                        saving = false
                        if (ok) onSave(updated) else onSaveError()
                    }
                }
            )
        }
    ) {
        WebDavConfigFormFields(
            serverUrl = serverUrl, onServerUrlChange = { serverUrl = it },
            username = username, onUsernameChange = { username = it },
            password = password, onPasswordChange = { password = it },
            remotePath = remotePath, onRemotePathChange = { remotePath = it },
            passphrase = passphrase, onPassphraseChange = { passphrase = it },
            testStatus = testStatus,
            headerContent = {
                WebDavPresetSelectorRow(serverUrl, selectedPresetHint) { preset ->
                    serverUrl = preset.serverUrl; remotePath = preset.remotePath; selectedPresetHint = preset.hint
                }
            },
            footerContent = { WebDavHistoryRetentionRow(historyRetention) { historyRetention = it } }
        )
    }
}

@NonRestartableComposable
@Composable
private fun WebDavConfigConfirmRow(
    testing: Boolean,
    saving: Boolean,
    canSave: Boolean,
    onTest: () -> Unit,
    onSave: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SyncActionButton("测试连接", onTest, enabled = !testing && !saving, style = SYNC_BTN_TEXT)
        SyncActionButton(if (saving) "保存中…" else "保存", onSave, enabled = !saving && canSave, style = SYNC_BTN_FILLED)
    }
}

@NonRestartableComposable
@Composable
private fun WebDavPresetSelectorRow(
    currentUrl: String,
    presetHint: String?,
    onSelectPreset: (WebDavProviderPreset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("常用服务商预设", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WEB_DAV_PROVIDER_PRESETS.forEach { preset ->
                FilterChip(
                    selected = currentUrl.trim().equals(preset.serverUrl, ignoreCase = true),
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset.label) }
                )
            }
        }
        presetHint?.let { hint ->
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@NonRestartableComposable
@Composable
private fun WebDavHistoryRetentionRow(
    retentionCount: Int,
    onSelectCount: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("远端历史快照保留", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WEB_DAV_RETENTION_OPTIONS.forEach { option ->
                FilterChip(
                    selected = retentionCount == option,
                    onClick = { onSelectCount(option) },
                    label = { Text(if (option == 0) "关闭" else "保留 $option 份") }
                )
            }
        }
        Text(
            "开启后每次上传额外保留带时间戳的加密副本并自动轮转旧副本。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun WebDavConfigFormFields(
    serverUrl: String,
    onServerUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    remotePath: String,
    onRemotePathChange: (String) -> Unit,
    passphrase: String,
    onPassphraseChange: (String) -> Unit,
    testStatus: String?,
    headerContent: @Composable () -> Unit = {},
    footerContent: @Composable () -> Unit = {}
) {
    Column(
        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        headerContent()
        SyncTextField(serverUrl, onServerUrlChange, "服务器地址（如 https://dav.jianguoyun.com/dav）")
        SyncTextField(username, onUsernameChange, "账号 / 用户名")
        SyncTextField(password, onPasswordChange, "WebDAV 应用密码", password = true)
        SyncTextField(remotePath, onRemotePathChange, "远端快照路径")
        SyncTextField(passphrase, onPassphraseChange, "端到端加密口令（至少 6 位）", password = true)
        footerContent()
        testStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}

@NonRestartableComposable
@Composable
internal fun WebDavSnapshotPickerDialog(
    config: WebDavSyncConfig,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    WorkspaceDialogFrame(
        title = "选择要拉取的 WebDAV 快照",
        subtitle = "包含当前主快照与本地记录的远端时间戳历史副本",
        onDismiss = onDismiss,
        confirmButton = { SyncActionButton("取消", onDismiss, style = SYNC_BTN_TEXT) }
    ) {
        Column(
            modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SyncActionButton(
                "当前主快照 · ${config.remotePath.substringAfterLast('/')}",
                { onSelect(config.remotePath) }, modifier = Modifier.fillMaxWidth(), style = SYNC_BTN_FILLED
            )
            config.historySnapshotPaths.asReversed().forEach { path ->
                SyncActionButton(
                    "历史副本 · ${path.substringAfterLast('/')}",
                    { onSelect(path) }, modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
