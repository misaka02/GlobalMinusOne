package com.example.globalminusone.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class WebDavUiController(
    val context: Context,
    private val repository: MinusOneRepository,
    private val scope: CoroutineScope
) {
    var versionedConfig by mutableStateOf(VersionedWebDavConfig(0L, WebDavSyncConfig()))
    var configLoaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var showConfigDialog by mutableStateOf(false)
    var dialogConfigSnapshot by mutableStateOf<WebDavSyncConfig?>(null)
    var showSnapshotPicker by mutableStateOf(false)
    var conflictState by mutableStateOf<WebDavUploadOutcome.Conflict?>(null)
    var pendingPreview by mutableStateOf<WebDavDownloadPreview?>(null)

    suspend fun reload() {
        val loaded = withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.loadVersioned(context) }
        if (loaded.generation != versionedConfig.generation) conflictState = null
        versionedConfig = loaded
        configLoaded = true
    }

    fun launchBusy(block: suspend () -> Unit) {
        if (!busy && configLoaded) {
            busy = true
            scope.launch { try { block() } finally { busy = false } }
        }
    }

    fun openConfig() {
        dialogConfigSnapshot = versionedConfig.config
        showConfigDialog = true
    }

    fun saveConfig(updated: WebDavSyncConfig) {
        val resolved = resolveSavedWebDavConfig(versionedConfig.config, updated)
        versionedConfig = VersionedWebDavConfig(WebDavSyncCredentialsStore.currentConfigGeneration, resolved)
        conflictState = null
        showConfigDialog = false
        dialogConfigSnapshot = null
        message = "WebDAV 凭据已加密保存至本机密钥库"
    }

    fun upload(params: WebDavUploadParams) = launchBusy {
        val res = WebDavSyncClient.uploadEncryptedSnapshot(
            context, repository, params.cfgSnapshot, params.forceOverwrite,
            expectedGeneration = params.expectedGeneration, expectedRemoteEtag = params.expectedRemoteEtag,
            expectedRemoteValidator = params.expectedRemoteValidator, overrideRemotePath = params.overrideRemotePath,
            expectedResolvedUrl = params.expectedResolvedUrl
        )
        res.onSuccess { outcome ->
            reload()
            when (outcome) {
                is WebDavUploadOutcome.Success -> message = "已加密上传至 WebDAV：${outcome.summary}"
                is WebDavUploadOutcome.Conflict -> conflictState = outcome
                is WebDavUploadOutcome.StaleConfig -> message = outcome.reason
            }
        }.onFailure { message = it.message ?: "WebDAV 上传失败" }
    }

    fun download(targetPath: String) {
        val snap = versionedConfig
        launchBusy {
            WebDavSyncClient.downloadAndPreviewSnapshot(
                context, repository, snap.config, targetPath, expectedGeneration = snap.generation
            ).onSuccess { pendingPreview = it }.onFailure { message = it.message ?: "WebDAV 拉取失败" }
        }
    }

    fun restore(selection: BackupImportSelection) {
        val preview = pendingPreview ?: return
        launchBusy {
            message = executeWebDavRestore(context, repository, preview, selection) { pendingPreview = null }
            reload()
        }
    }

    fun forceUploadConflict(confirmed: WebDavUploadOutcome.Conflict) {
        conflictState = null
        if (!conflictMatchesLiveConfig(confirmed, versionedConfig)) {
            message = "WebDAV 配置已变更，旧冲突确认已失效，请重新上传检查。"
        } else {
            val strong = isStrongWebDavEtag(confirmed.remoteEtag)
            upload(
                WebDavUploadParams(
                    forceOverwrite = true, expectedGeneration = confirmed.configGeneration,
                    cfgSnapshot = versionedConfig.config,
                    expectedRemoteEtag = if (strong) confirmed.remoteEtag else null,
                    expectedRemoteValidator = if (strong) null else confirmed.remoteValidator,
                    expectedResolvedUrl = confirmed.resolvedUrl
                )
            )
        }
    }

    fun saveConflictCopy(confirmed: WebDavUploadOutcome.Conflict) {
        conflictState = null
        if (!conflictMatchesLiveConfig(confirmed, versionedConfig)) {
            message = "WebDAV 配置已变更，旧冲突确认已失效。"
        } else {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
            upload(
                WebDavUploadParams(
                    forceOverwrite = false, expectedGeneration = confirmed.configGeneration,
                    cfgSnapshot = versionedConfig.config,
                    overrideRemotePath = buildWebDavHistorySnapshotPath(versionedConfig.config.remotePath, "conflict-$stamp")
                )
            )
        }
    }
}

@Composable
internal fun WebDavSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val ctrl = remember(context, repository, scope) { WebDavUiController(context, repository, scope) }
    val storeVersion by WebDavSyncCredentialsStore.metadataVersion.collectAsState()
    LaunchedEffect(ctrl, storeVersion) { ctrl.reload() }

    val config = ctrl.versionedConfig.config
    WebDavSyncOverviewSection(ctrl, restoreGuard.restoreAllowed)
    WebDavAutoSyncEntryRow(config = config, enabled = !ctrl.busy && ctrl.configLoaded, onConfigChange = {
        ctrl.versionedConfig = VersionedWebDavConfig(WebDavSyncCredentialsStore.currentConfigGeneration, it)
        ctrl.conflictState = null
    })
    if (ctrl.showSnapshotPicker) {
        WebDavSnapshotPickerDialog(config, onDismiss = { ctrl.showSnapshotPicker = false }) { path ->
            ctrl.showSnapshotPicker = false
            ctrl.download(path)
        }
    }
    WebDavSyncDialogs(repository, ctrl, restoreGuard.restoreAllowed)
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

@NonRestartableComposable
@Composable
private fun WebDavSyncDialogs(
    repository: MinusOneRepository,
    ctrl: WebDavUiController,
    restoreAllowed: Boolean
) {
    val config = ctrl.versionedConfig.config
    if (ctrl.showConfigDialog) {
        WebDavConfigDialog(
            initial = ctrl.dialogConfigSnapshot ?: config,
            onDismiss = { ctrl.showConfigDialog = false; ctrl.dialogConfigSnapshot = null },
            onSave = ctrl::saveConfig,
            onSaveError = { ctrl.message = "WebDAV 配置写入失败，请检查存储空间或系统密钥库状态" }
        )
    }
    ctrl.conflictState?.let { conflict ->
        val strongEtag = isStrongWebDavEtag(conflict.remoteEtag)
        WorkspaceDialogFrame(
            title = "检测到远端快照有更新",
            subtitle = "标识：${conflict.remoteValidator}",
            onDismiss = { ctrl.conflictState = null },
            dismissButton = { SyncActionButton("取消", { ctrl.conflictState = null }, style = SYNC_BTN_TEXT) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SyncActionButton(
                        "先拉取预览", { ctrl.conflictState = null; ctrl.download(config.remotePath) },
                        enabled = restoreAllowed && !ctrl.busy, style = SYNC_BTN_TEXT
                    )
                    if (!strongEtag) {
                        SyncActionButton("存独立副本", { ctrl.saveConflictCopy(conflict) }, enabled = !ctrl.busy)
                    }
                    SyncActionButton(
                        if (strongEtag) "覆盖该版本" else "复核后覆盖",
                        { ctrl.forceUploadConflict(conflict) }, enabled = !ctrl.busy, style = SYNC_BTN_FILLED
                    )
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
    CloudRestoreAndAlertDialogs(
        dialogTitle = "WebDAV 同步",
        repository = repository,
        pendingBackup = ctrl.pendingPreview?.backup,
        message = ctrl.message,
        busy = ctrl.busy,
        restoreAllowed = restoreAllowed,
        onDismissPreview = { if (!ctrl.busy) ctrl.pendingPreview = null },
        onConfirmRestore = ctrl::restore,
        onDismissMessage = { ctrl.message = null }
    )
}

@NonRestartableComposable
@Composable
private fun WebDavSyncOverviewSection(ctrl: WebDavUiController, restoreAllowed: Boolean) {
    val config = ctrl.versionedConfig.config
    val busy = ctrl.busy || !ctrl.configLoaded
    val configured = config.serverUrl.isNotBlank() && config.encryptionPassphrase.length >= 6
    val statusLine = buildString {
        append(if (config.serverUrl.isNotBlank()) config.serverUrl else "未配置服务器")
        if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
        if (config.conflictPending) append(" · ⚠ 远端冲突待处理")
    }
    CloudSyncOverviewBlock(
        title = "WebDAV 端到端加密同步",
        description = "使用您设置的口令在本地通过 AES-256-GCM 加密整个备份快照后再上传至自有 WebDAV（如坚果云/NAS）；服务端与备份均不包含 API 密钥或账号凭据。",
        statusLine = statusLine
    ) {
        SyncActionButton("配置服务器", ctrl::openConfig, enabled = !busy)
        SyncActionButton(
            "加密上传", { ctrl.upload(WebDavUploadParams(false, ctrl.versionedConfig.generation, config)) },
            enabled = !busy && configured
        )
        SyncActionButton(
            "拉取并恢复…", {
                if (config.historySnapshotPaths.isEmpty()) ctrl.download(config.remotePath)
                else ctrl.showSnapshotPicker = true
            }, enabled = !busy && configured && restoreAllowed
        )
    }
}
