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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.VersionedWebDavConfig
import com.example.globalminusone.data.backup.WebDavDownloadPreview
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.backup.buildWebDavHistorySnapshotPath
import com.example.globalminusone.data.backup.conflictMatchesLiveConfig
import com.example.globalminusone.data.backup.isFullRemoteBaselineRestore
import com.example.globalminusone.data.backup.isStrongWebDavEtag
import com.example.globalminusone.data.backup.isWebDavEndpointOrAccountChanged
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
    var versionedConfig by remember { mutableStateOf(VersionedWebDavConfig(0L, WebDavSyncConfig())) }
    var configLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var dialogConfigSnapshot by remember { mutableStateOf<WebDavSyncConfig?>(null) }
    var showSnapshotPicker by remember { mutableStateOf(false) }
    var conflictState by remember { mutableStateOf<WebDavUploadOutcome.Conflict?>(null) }
    var pendingPreview by remember { mutableStateOf<WebDavDownloadPreview?>(null) }
    val storeVersion by WebDavSyncCredentialsStore.metadataVersion.collectAsState()
    LaunchedEffect(context, storeVersion) {
        val loaded = withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.loadVersioned(context) }
        if (loaded.generation != versionedConfig.generation) conflictState = null
        versionedConfig = loaded; configLoaded = true
    }
    fun launchBusy(block: suspend () -> Unit) {
        if (!busy && configLoaded) {
            busy = true; scope.launch { try { block() } finally { busy = false } }
        }
    }
    val launchUpload: (WebDavUploadParams) -> Unit = { params ->
        launchBusy {
            executeWebDavUploadAction(
                context, repository, params, { versionedConfig = it }, { message = it }, { conflictState = it }
            )
        }
    }
    val launchDownload: (String) -> Unit = { targetPath ->
        val snap = versionedConfig
        launchBusy { executeWebDavDownloadAction(context, repository, snap, targetPath, { pendingPreview = it }, { message = it }) }
    }
    WebDavSyncBody(
        repository = repository, versionedConfig = versionedConfig, configLoaded = configLoaded,
        busy = busy, restoreAllowed = restoreGuard.restoreAllowed, showConfigDialog = showConfigDialog,
        dialogConfigSnapshot = dialogConfigSnapshot, showSnapshotPicker = showSnapshotPicker,
        pendingPreview = pendingPreview, conflictState = conflictState, message = message,
        onShowConfig = { dialogConfigSnapshot = versionedConfig.config; showConfigDialog = true },
        onDismissConfig = { showConfigDialog = false; dialogConfigSnapshot = null },
        onConfigChange = { versionedConfig = it; conflictState = null },
        onShowSnapshotPicker = { showSnapshotPicker = it },
        onPendingPreviewChange = { pendingPreview = it },
        onConflictChange = { conflictState = it },
        onMessage = { message = it },
        onLaunchUpload = launchUpload, onLaunchDownload = launchDownload, onLaunchBusy = ::launchBusy
    )
}

@Suppress("LongParameterList")
@Composable
private fun WebDavSyncBody(
    repository: MinusOneRepository,
    versionedConfig: VersionedWebDavConfig,
    configLoaded: Boolean,
    busy: Boolean,
    restoreAllowed: Boolean,
    showConfigDialog: Boolean,
    dialogConfigSnapshot: WebDavSyncConfig?,
    showSnapshotPicker: Boolean,
    pendingPreview: WebDavDownloadPreview?,
    conflictState: WebDavUploadOutcome.Conflict?,
    message: String?,
    onShowConfig: () -> Unit,
    onDismissConfig: () -> Unit,
    onConfigChange: (VersionedWebDavConfig) -> Unit,
    onShowSnapshotPicker: (Boolean) -> Unit,
    onPendingPreviewChange: (WebDavDownloadPreview?) -> Unit,
    onConflictChange: (WebDavUploadOutcome.Conflict?) -> Unit,
    onMessage: (String?) -> Unit,
    onLaunchUpload: (WebDavUploadParams) -> Unit,
    onLaunchDownload: (String) -> Unit,
    onLaunchBusy: (suspend () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val config = versionedConfig.config
    WebDavSyncOverviewSection(
        config = config, busy = busy || !configLoaded, restoreAllowed = restoreAllowed,
        onOpenConfig = onShowConfig,
        onUpload = { onLaunchUpload(WebDavUploadParams(false, versionedConfig.generation, config)) },
        onDownload = { if (config.historySnapshotPaths.isEmpty()) onLaunchDownload(config.remotePath) else onShowSnapshotPicker(true) }
    )
    WebDavAutoSyncEntryRow(config = config, enabled = !busy && configLoaded, onConfigChange = {
        onConfigChange(VersionedWebDavConfig(WebDavSyncCredentialsStore.currentConfigGeneration, it))
    })
    if (showSnapshotPicker) {
        WebDavSnapshotPickerDialog(config, onDismiss = { onShowSnapshotPicker(false) }) { path ->
            onShowSnapshotPicker(false); onLaunchDownload(path)
        }
    }
    WebDavSyncDialogs(
        repository = repository, config = config, dialogConfigSnapshot = dialogConfigSnapshot,
        busy = busy, restoreAllowed = restoreAllowed, showConfigDialog = showConfigDialog,
        pendingBackup = pendingPreview?.backup, conflictState = conflictState, message = message,
        onDismissConfig = onDismissConfig,
        onSaveConfig = { updated ->
            val resolved = resolveSavedWebDavConfig(config, updated)
            onConfigChange(VersionedWebDavConfig(WebDavSyncCredentialsStore.currentConfigGeneration, resolved))
            onDismissConfig(); onMessage("WebDAV 凭据已加密保存至本机密钥库")
        },
        onSaveError = { onMessage("WebDAV 配置写入失败，请检查存储空间或系统密钥库状态") },
        onDismissPending = { if (!busy) onPendingPreviewChange(null) },
        onConfirmRestore = { _, selection ->
            val preview = pendingPreview ?: return@WebDavSyncDialogs
            onLaunchBusy {
                onMessage(executeWebDavRestore(context, repository, preview, selection) { onPendingPreviewChange(null) })
                onConfigChange(withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.loadVersioned(context) })
            }
        },
        onDismissConflict = { onConflictChange(null) },
        onConflictPullFirst = { onConflictChange(null); onLaunchDownload(config.remotePath) },
        onConflictForceUpload = { confirmed ->
            onConflictChange(null); dispatchConflictForceUpload(confirmed, versionedConfig, onMessage, onLaunchUpload)
        },
        onConflictSaveCopy = { confirmed ->
            onConflictChange(null); dispatchConflictSaveCopy(confirmed, versionedConfig, onMessage, onLaunchUpload)
        },
        onDismissMessage = { onMessage(null) }
    )
}

private data class WebDavUploadParams(
    val forceOverwrite: Boolean,
    val expectedGeneration: Long,
    val cfgSnapshot: WebDavSyncConfig,
    val expectedRemoteEtag: String? = null,
    val expectedRemoteValidator: String? = null,
    val overrideRemotePath: String? = null,
    val expectedResolvedUrl: String? = null
)

@Suppress("LongParameterList")
private suspend fun executeWebDavUploadAction(
    context: Context,
    repository: MinusOneRepository,
    params: WebDavUploadParams,
    onReloaded: (VersionedWebDavConfig) -> Unit,
    onMessage: (String) -> Unit,
    onConflict: (WebDavUploadOutcome.Conflict) -> Unit
) {
    val res = WebDavSyncClient.uploadEncryptedSnapshot(
        context, repository, params.cfgSnapshot, params.forceOverwrite,
        expectedGeneration = params.expectedGeneration, expectedRemoteEtag = params.expectedRemoteEtag,
        expectedRemoteValidator = params.expectedRemoteValidator, overrideRemotePath = params.overrideRemotePath,
        expectedResolvedUrl = params.expectedResolvedUrl
    )
    res.onSuccess { outcome ->
        onReloaded(withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.loadVersioned(context) })
        when (outcome) {
            is WebDavUploadOutcome.Success -> onMessage("已加密上传至 WebDAV：${outcome.summary}")
            is WebDavUploadOutcome.Conflict -> onConflict(outcome)
            is WebDavUploadOutcome.StaleConfig -> onMessage(outcome.reason)
        }
    }.onFailure { onMessage(it.message ?: "WebDAV 上传失败") }
}

@Suppress("LongParameterList")
private suspend fun executeWebDavDownloadAction(
    context: Context,
    repository: MinusOneRepository,
    snap: VersionedWebDavConfig,
    targetPath: String,
    onPreview: (WebDavDownloadPreview) -> Unit,
    onMessage: (String) -> Unit
) {
    WebDavSyncClient.downloadAndPreviewSnapshot(
        context, repository, snap.config, targetPath, expectedGeneration = snap.generation
    ).onSuccess(onPreview).onFailure { onMessage(it.message ?: "WebDAV 拉取失败") }
}

private fun dispatchConflictForceUpload(
    confirmed: WebDavUploadOutcome.Conflict,
    versionedConfig: VersionedWebDavConfig,
    onMessage: (String) -> Unit,
    onUpload: (WebDavUploadParams) -> Unit
) {
    if (!conflictMatchesLiveConfig(confirmed, versionedConfig)) {
        onMessage("WebDAV 配置已变更，旧冲突确认已失效，请重新上传检查。")
    } else if (isStrongWebDavEtag(confirmed.remoteEtag)) {
        onUpload(
            WebDavUploadParams(
                forceOverwrite = true, expectedGeneration = confirmed.configGeneration,
                cfgSnapshot = versionedConfig.config, expectedRemoteEtag = confirmed.remoteEtag,
                expectedResolvedUrl = confirmed.resolvedUrl
            )
        )
    } else {
        onUpload(
            WebDavUploadParams(
                forceOverwrite = true, expectedGeneration = confirmed.configGeneration,
                cfgSnapshot = versionedConfig.config, expectedRemoteValidator = confirmed.remoteValidator,
                expectedResolvedUrl = confirmed.resolvedUrl
            )
        )
    }
}

private fun dispatchConflictSaveCopy(
    confirmed: WebDavUploadOutcome.Conflict,
    versionedConfig: VersionedWebDavConfig,
    onMessage: (String) -> Unit,
    onUpload: (WebDavUploadParams) -> Unit
) {
    if (!conflictMatchesLiveConfig(confirmed, versionedConfig)) {
        onMessage("WebDAV 配置已变更，旧冲突确认已失效。")
    } else {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
        onUpload(
            WebDavUploadParams(
                forceOverwrite = false, expectedGeneration = confirmed.configGeneration,
                cfgSnapshot = versionedConfig.config,
                overrideRemotePath = buildWebDavHistorySnapshotPath(versionedConfig.config.remotePath, "conflict-$stamp")
            )
        )
    }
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
): String = runCatching {
    val fullBaseline = isFullRemoteBaselineRestore(preview.backup.payload, selection)
    withContext(Dispatchers.IO) {
        NativeBackupStore(context, repository).restoreSelective(preview.backup, selection)
        if (preview.isPrimarySnapshot && preview.remoteValidator.isNotBlank() && fullBaseline) {
            val gen = preview.configGeneration.takeIf { it > 0L }
            WebDavSyncCredentialsStore.updateLastSyncMetadata(
                context, remoteValidator = preview.remoteValidator, clearConflict = true, expectedGeneration = gen
            )
        }
    }
    fullBaseline
}.fold(
    onSuccess = { fullBaseline ->
        onSuccessClear()
        if (fullBaseline) "已从 WebDAV 加密快照完整恢复，恢复前备份已保留在“分层备份与恢复”中。"
        else "已完成部分恢复（未将整包标为已同步，后续上传前仍会核对冲突）；恢复前备份已保留在“分层备份与恢复”中。"
    },
    onFailure = { err -> if (err is CancellationException) throw err else err.message ?: "恢复失败" }
)

@Composable
private fun WebDavSyncDialogs(
    repository: MinusOneRepository,
    config: WebDavSyncConfig,
    dialogConfigSnapshot: WebDavSyncConfig?,
    busy: Boolean,
    restoreAllowed: Boolean,
    showConfigDialog: Boolean,
    pendingBackup: DecodedNativeBackup?,
    conflictState: WebDavUploadOutcome.Conflict?,
    message: String?,
    onDismissConfig: () -> Unit,
    onSaveConfig: (WebDavSyncConfig) -> Unit,
    onSaveError: () -> Unit,
    onDismissPending: () -> Unit,
    onConfirmRestore: (DecodedNativeBackup, BackupImportSelection) -> Unit,
    onDismissConflict: () -> Unit,
    onConflictPullFirst: () -> Unit,
    onConflictForceUpload: (WebDavUploadOutcome.Conflict) -> Unit,
    onConflictSaveCopy: (WebDavUploadOutcome.Conflict) -> Unit,
    onDismissMessage: () -> Unit
) {
    if (showConfigDialog) {
        WebDavConfigDialog(dialogConfigSnapshot ?: config, onDismissConfig, onSaveConfig, onSaveError)
    }
    conflictState?.let { conflict ->
        val strongEtag = isStrongWebDavEtag(conflict.remoteEtag)
        WorkspaceDialogFrame(
            title = "检测到远端快照有更新",
            subtitle = "标识：${conflict.remoteValidator}",
            onDismiss = onDismissConflict,
            dismissButton = { TextButton(onClick = onDismissConflict) { Text("取消") } },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = restoreAllowed && !busy, onClick = onConflictPullFirst) { Text("先拉取预览") }
                    if (!strongEtag) {
                        OutlinedButton(enabled = !busy, onClick = { onConflictSaveCopy(conflict) }) { Text("存独立副本") }
                    }
                    FilledTonalButton(enabled = !busy, onClick = { onConflictForceUpload(conflict) }) {
                        Text(if (strongEtag) "覆盖该版本" else "复核后覆盖")
                    }
                }
            }
        ) {
            Text(
                if (strongEtag) "远端备份与上次同步不一致，提交时将携带 ETag 条件校验；若期间他端再次更新将自动中止。"
                else "当前服务端未提供强 ETag，建议先拉取预览或存为独立副本；若选择复核后覆盖，提交前将再次检查远端状态。",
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
