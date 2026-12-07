package com.example.globalminusone.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("取消") } },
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

@Composable
private fun WebDavConfigConfirmRow(
    testing: Boolean,
    saving: Boolean,
    canSave: Boolean,
    onTest: () -> Unit,
    onSave: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(enabled = !testing && !saving, onClick = onTest) { Text("测试连接") }
        FilledTonalButton(enabled = !saving && canSave, onClick = onSave) {
            Text(if (saving) "保存中…" else "保存")
        }
    }
}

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
        OutlinedTextField(
            value = serverUrl, onValueChange = onServerUrlChange,
            label = { Text("服务器地址（如 https://dav.jianguoyun.com/dav）") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = username, onValueChange = onUsernameChange,
            label = { Text("账号 / 用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = password, onValueChange = onPasswordChange,
            label = { Text("WebDAV 应用密码") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = remotePath, onValueChange = onRemotePathChange,
            label = { Text("远端快照路径") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = passphrase, onValueChange = onPassphraseChange,
            label = { Text("端到端加密口令（至少 6 位）") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        footerContent()
        testStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}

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
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    ) {
        Column(
            modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(onClick = { onSelect(config.remotePath) }, modifier = Modifier.fillMaxWidth()) {
                Text("当前主快照 · ${config.remotePath.substringAfterLast('/')}")
            }
            config.historySnapshotPaths.asReversed().forEach { path ->
                OutlinedButton(onClick = { onSelect(path) }, modifier = Modifier.fillMaxWidth()) {
                    Text("历史副本 · ${path.substringAfterLast('/')}")
                }
            }
        }
    }
}
