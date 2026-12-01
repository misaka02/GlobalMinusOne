package com.example.globalminusone.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WebDavSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by repository.state.collectAsState()
    val restoreAllowed = !state.editMode && !state.advancedConfig.layoutLocked
    var config by remember { mutableStateOf(WebDavSyncCredentialsStore.load(context)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var pendingBackup by remember { mutableStateOf<DecodedNativeBackup?>(null) }

    fun runTask(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                task()
            } finally {
                busy = false
            }
        }
    }

    WebDavSyncOverviewSection(
        config = config,
        busy = busy,
        restoreAllowed = restoreAllowed,
        onOpenConfig = { showConfigDialog = true },
        onUpload = {
            runTask {
                val res = WebDavSyncClient.uploadEncryptedSnapshot(context, repository, config)
                res.onSuccess {
                    config = WebDavSyncCredentialsStore.load(context)
                    message = "已加密上传至 WebDAV：$it"
                }.onFailure { message = it.message ?: "WebDAV 上传失败" }
            }
        },
        onDownload = {
            runTask {
                WebDavSyncClient.downloadAndPreviewSnapshot(context, repository, config)
                    .onSuccess { pendingBackup = it }
                    .onFailure { message = it.message ?: "WebDAV 拉取失败" }
            }
        }
    )

    WebDavSyncDialogs(
        state = state,
        config = config,
        busy = busy,
        restoreAllowed = restoreAllowed,
        showConfigDialog = showConfigDialog,
        pendingBackup = pendingBackup,
        message = message,
        onDismissConfig = { showConfigDialog = false },
        onSaveConfig = { updated ->
            config = updated; showConfigDialog = false; message = "WebDAV 凭据已加密保存至本机密钥库"
        },
        onSaveError = { message = "WebDAV 凭据加密存储失败，请检查系统密钥库状态" },
        onDismissPending = { if (!busy) pendingBackup = null },
        onConfirmRestore = { backup, selection ->
            runTask {
                message = executeWebDavRestore(context, repository, backup, selection) {
                    pendingBackup = null
                }
            }
        },
        onDismissMessage = { message = null }
    )
}

private suspend fun executeWebDavRestore(
    context: Context,
    repository: MinusOneRepository,
    backup: DecodedNativeBackup,
    selection: BackupImportSelection,
    onSuccessClear: () -> Unit
): String {
    val store = NativeBackupStore(context, repository)
    val result = runCatching { withContext(Dispatchers.IO) { store.restoreSelective(backup, selection) } }
    return result.fold(
        onSuccess = {
            onSuccessClear()
            "已从 WebDAV 加密快照恢复，恢复前备份已保留在“分层备份与恢复”中。"
        },
        onFailure = { err ->
            if (err is CancellationException) throw err
            err.message ?: "恢复失败"
        }
    )
}

@Composable
private fun WebDavSyncDialogs(
    state: com.example.globalminusone.data.GlobalMinusOneState,
    config: WebDavSyncConfig,
    busy: Boolean,
    restoreAllowed: Boolean,
    showConfigDialog: Boolean,
    pendingBackup: DecodedNativeBackup?,
    message: String?,
    onDismissConfig: () -> Unit,
    onSaveConfig: (WebDavSyncConfig) -> Unit,
    onSaveError: () -> Unit,
    onDismissPending: () -> Unit,
    onConfirmRestore: (DecodedNativeBackup, BackupImportSelection) -> Unit,
    onDismissMessage: () -> Unit
) {
    if (showConfigDialog) {
        WebDavConfigDialog(initial = config, onDismiss = onDismissConfig, onSave = onSaveConfig, onSaveError = onSaveError)
    }
    pendingBackup?.let { backup ->
        BackupRestoreOptionsDialog(
            backup = backup,
            currentState = state,
            busy = busy,
            restoreAllowed = restoreAllowed,
            onDismiss = onDismissPending,
            onConfirm = { selection -> onConfirmRestore(backup, selection) }
        )
    }
    message?.let { text ->
        WorkspaceDialogFrame(
            title = "WebDAV 同步",
            onDismiss = onDismissMessage,
            confirmButton = { TextButton(onClick = onDismissMessage) { Text("知道了") } }
        ) {
            Text(text, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
        }
    }
}

@Composable
private fun WebDavSyncOverviewSection(
    config: WebDavSyncConfig,
    busy: Boolean,
    restoreAllowed: Boolean,
    onOpenConfig: () -> Unit,
    onUpload: () -> Unit,
    onDownload: () -> Unit
) {
    val configured = config.serverUrl.isNotBlank() && config.encryptionPassphrase.length >= 6
    val statusLine = buildString {
        append(if (config.serverUrl.isNotBlank()) config.serverUrl else "未配置服务器")
        if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("WebDAV 端到端加密同步", style = MaterialTheme.typography.titleMedium)
        Text(
            "使用您设置的口令在本地通过 AES-256-GCM 加密整个备份快照后再上传至自有 WebDAV（如坚果云/NAS）；服务端与备份均不包含 API 密钥或账号凭据。",
            style = MaterialTheme.typography.bodySmall
        )
        Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenConfig, enabled = !busy) { Text("配置服务器") }
            OutlinedButton(onClick = onUpload, enabled = !busy && configured) { Text("加密上传") }
            OutlinedButton(onClick = onDownload, enabled = !busy && configured && restoreAllowed) { Text("拉取并恢复…") }
        }
    }
}

@Composable
private fun WebDavConfigDialog(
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
    var remotePath by remember(initial) { mutableStateOf(initial.remotePath.ifBlank { "GlobalMinusOne/snapshot-v1.gmo.enc" }) }
    var passphrase by remember(initial) { mutableStateOf(initial.encryptionPassphrase) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    fun buildDraft() = initial.copy(
        serverUrl = serverUrl.trim(), username = username.trim(), password = password,
        remotePath = remotePath.trim().ifBlank { "GlobalMinusOne/snapshot-v1.gmo.enc" },
        encryptionPassphrase = passphrase
    )

    WorkspaceDialogFrame(
        title = "配置 WebDAV 加密同步",
        subtitle = "公网地址强制 HTTPS；加密口令仅本地持有，遗忘后无法恢复远端快照",
        onDismiss = onDismiss,
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !testing, onClick = {
                    testing = true; testStatus = "正在测试连接…"
                    scope.launch {
                        testStatus = WebDavSyncClient.testConnection(buildDraft()).getOrElse { it.message ?: "连接失败" }
                        testing = false
                    }
                }) { Text("测试连接") }
                FilledTonalButton(
                    enabled = passphrase.length >= 6 && serverUrl.isNotBlank(),
                    onClick = {
                        val updated = buildDraft()
                        if (WebDavSyncCredentialsStore.save(context, updated)) onSave(updated) else onSaveError()
                    }
                ) { Text("保存") }
            }
        }
    ) {
        WebDavConfigFormFields(
            serverUrl = serverUrl, onServerUrlChange = { serverUrl = it },
            username = username, onUsernameChange = { username = it },
            password = password, onPasswordChange = { password = it },
            remotePath = remotePath, onRemotePathChange = { remotePath = it },
            passphrase = passphrase, onPassphraseChange = { passphrase = it },
            testStatus = testStatus
        )
    }
}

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
    testStatus: String?
) {
    Column(
        modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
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
        testStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}
