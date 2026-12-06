package com.example.globalminusone.ui.settings

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.DEFAULT_WEB_DAV_REMOTE_PATH
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.WEB_DAV_PROVIDER_PRESETS
import com.example.globalminusone.data.backup.WEB_DAV_RETENTION_OPTIONS
import com.example.globalminusone.data.backup.WebDavDownloadPreview
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.backup.isWebDavEndpointOrAccountChanged
import com.example.globalminusone.data.backup.sanitizeHistoryRetentionCount
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WebDavSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val restoreAllowed = restoreGuard.restoreAllowed
    var config by remember { mutableStateOf(WebDavSyncConfig()) }
    var configLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var dialogConfigSnapshot by remember { mutableStateOf<WebDavSyncConfig?>(null) }
    var showSnapshotPicker by remember { mutableStateOf(false) }
    var conflictValidator by remember { mutableStateOf<String?>(null) }
    var pendingPreview by remember { mutableStateOf<WebDavDownloadPreview?>(null) }
    val storeVersion by WebDavSyncCredentialsStore.metadataVersion.collectAsState()
    LaunchedEffect(context, storeVersion) {
        config = withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.load(context) }
        configLoaded = true
    }
    fun runTask(task: suspend () -> Unit) {
        if (busy || !configLoaded) return
        busy = true
        scope.launch {
            try {
                task()
            } finally {
                busy = false
            }
        }
    }

    fun triggerUpload(forceOverwrite: Boolean) {
        runTask {
            val res = WebDavSyncClient.uploadEncryptedSnapshot(context, repository, config, forceOverwrite)
            res.onSuccess { outcome ->
                when (outcome) {
                    is WebDavUploadOutcome.Success -> {
                        config = withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.load(context) }
                        message = "已加密上传至 WebDAV：${outcome.summary}"
                    }
                    is WebDavUploadOutcome.Conflict -> conflictValidator = outcome.remoteValidator
                }
            }.onFailure { message = it.message ?: "WebDAV 上传失败" }
        }
    }

    fun triggerDownload(targetPath: String = config.remotePath) {
        runTask {
            WebDavSyncClient.downloadAndPreviewSnapshot(context, repository, config, targetPath)
                .onSuccess { pendingPreview = it }
                .onFailure { message = it.message ?: "WebDAV 拉取失败" }
        }
    }

    val actionsReady = !busy && configLoaded
    WebDavSyncOverviewSection(
        config = config,
        busy = !actionsReady,
        restoreAllowed = restoreAllowed,
        onOpenConfig = { dialogConfigSnapshot = config; showConfigDialog = true },
        onUpload = { triggerUpload(forceOverwrite = false) },
        onDownload = { if (config.historySnapshotPaths.isEmpty()) triggerDownload() else showSnapshotPicker = true }
    )
    WebDavAutoSyncEntryRow(config = config, enabled = actionsReady, onConfigChange = { config = it })
    if (showSnapshotPicker) {
        WebDavSnapshotPickerDialog(config, onDismiss = { showSnapshotPicker = false }) { path ->
            showSnapshotPicker = false; triggerDownload(path)
        }
    }
    WebDavSyncDialogs(
        repository = repository, config = config, dialogConfigSnapshot = dialogConfigSnapshot,
        busy = busy, restoreAllowed = restoreAllowed, showConfigDialog = showConfigDialog,
        pendingBackup = pendingPreview?.backup, conflictValidator = conflictValidator, message = message,
        onDismissConfig = { showConfigDialog = false; dialogConfigSnapshot = null },
        onSaveConfig = { updated ->
            config = resolveSavedWebDavConfig(config, updated)
            showConfigDialog = false; dialogConfigSnapshot = null; message = "WebDAV 凭据已加密保存至本机密钥库"
        },
        onSaveError = { message = "WebDAV 凭据加密存储失败，请检查系统密钥库状态" },
        onDismissPending = { if (!busy) pendingPreview = null },
        onConfirmRestore = { _, selection ->
            val preview = pendingPreview ?: return@WebDavSyncDialogs
            runTask {
                message = executeWebDavRestore(context, repository, preview, selection) { pendingPreview = null }
                config = withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.load(context) }
            }
        },
        onDismissConflict = { conflictValidator = null },
        onConflictPullFirst = { conflictValidator = null; triggerDownload() },
        onConflictForceUpload = { conflictValidator = null; triggerUpload(forceOverwrite = true) },
        onDismissMessage = { message = null }
    )
}

private fun resolveSavedWebDavConfig(prev: WebDavSyncConfig, updated: WebDavSyncConfig): WebDavSyncConfig =
    if (isWebDavEndpointOrAccountChanged(
            prev.serverUrl, prev.remotePath, prev.username, updated.serverUrl, updated.remotePath, updated.username
        )
    ) updated.copy(historySnapshotPaths = emptyList(), lastRemoteValidator = "", conflictPending = false) else updated

private suspend fun executeWebDavRestore(
    context: Context,
    repository: MinusOneRepository,
    preview: WebDavDownloadPreview,
    selection: BackupImportSelection,
    onSuccessClear: () -> Unit
): String {
    val store = NativeBackupStore(context, repository)
    val result = runCatching {
        withContext(Dispatchers.IO) {
            store.restoreSelective(preview.backup, selection)
            if (preview.isPrimarySnapshot && preview.remoteValidator.isNotBlank()) {
                WebDavSyncCredentialsStore.updateLastSyncMetadata(context, remoteValidator = preview.remoteValidator, clearConflict = true)
            }
        }
    }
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
    repository: MinusOneRepository,
    config: WebDavSyncConfig,
    dialogConfigSnapshot: WebDavSyncConfig?,
    busy: Boolean,
    restoreAllowed: Boolean,
    showConfigDialog: Boolean,
    pendingBackup: DecodedNativeBackup?,
    conflictValidator: String?,
    message: String?,
    onDismissConfig: () -> Unit,
    onSaveConfig: (WebDavSyncConfig) -> Unit,
    onSaveError: () -> Unit,
    onDismissPending: () -> Unit,
    onConfirmRestore: (DecodedNativeBackup, BackupImportSelection) -> Unit,
    onDismissConflict: () -> Unit,
    onConflictPullFirst: () -> Unit,
    onConflictForceUpload: () -> Unit,
    onDismissMessage: () -> Unit
) {
    if (showConfigDialog) {
        WebDavConfigDialog(dialogConfigSnapshot ?: config, onDismissConfig, onSaveConfig, onSaveError)
    }
    conflictValidator?.let { validator ->
        WorkspaceDialogFrame(
            title = "检测到远端快照有更新",
            subtitle = "标识：$validator",
            onDismiss = onDismissConflict,
            dismissButton = { TextButton(onClick = onDismissConflict) { Text("取消") } },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = restoreAllowed && !busy, onClick = onConflictPullFirst) { Text("先拉取预览") }
                    FilledTonalButton(enabled = !busy, onClick = onConflictForceUpload) { Text("仍覆盖上传") }
                }
            }
        ) {
            Text(
                "WebDAV 服务器上已存在与上次同步记录不一致的备份（可能是其他设备上传），建议先拉取确认，或选择强行覆盖远端快照。",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    pendingBackup?.let { backup ->
        val compareState by repository.collectStateSlice {
            GlobalMinusOneState(
                pages = it.pages,
                themeConfig = it.themeConfig,
                advancedConfig = it.advancedConfig
            )
        }
        BackupRestoreOptionsDialog(
            backup = backup,
            currentState = compareState,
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
        if (config.conflictPending) append(" · ⚠ 远端冲突待处理")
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
    onSelectPreset: (com.example.globalminusone.data.backup.WebDavProviderPreset) -> Unit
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
private fun WebDavSnapshotPickerDialog(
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
