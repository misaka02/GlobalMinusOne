package com.example.globalminusone.ui.settings

import android.content.Context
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
import com.example.globalminusone.core.async.runCatchingCancellable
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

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
                is WebDavUploadOutcome.Success -> {
                    conflictState = null
                    message = "已加密上传至 WebDAV：${outcome.summary}"
                }
                is WebDavUploadOutcome.Conflict -> conflictState = outcome
                is WebDavUploadOutcome.StaleConfig -> {
                    conflictState = null
                    message = outcome.reason
                }
            }
        }.onFailure { message = it.message ?: "WebDAV 上传失败" }
    }

    fun download(targetPath: String) {
        val snap = versionedConfig
        launchBusy {
            WebDavSyncClient.downloadAndPreviewSnapshot(
                context, repository, snap.config, targetPath, expectedGeneration = snap.generation
            ).onSuccess {
                conflictState = null
                pendingPreview = it
            }.onFailure { message = it.message ?: "WebDAV 拉取失败" }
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
        if (!conflictMatchesLiveConfig(confirmed, versionedConfig)) {
            conflictState = null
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
        if (!conflictMatchesLiveConfig(confirmed, versionedConfig)) {
            conflictState = null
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
    WebDavSyncOverviewSection(ctrl, restoreGuard)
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

private class WebDavUploadParams(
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
): String = runCatchingCancellable {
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
    onFailure = { err -> err.message ?: "恢复失败" }
)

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
    WebDavConflictDialogHost(ctrl = ctrl, remotePath = config.remotePath, restoreAllowed = restoreAllowed)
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

@Composable
private fun WebDavConflictDialogHost(
    ctrl: WebDavUiController,
    remotePath: String,
    restoreAllowed: Boolean
) {
    var pendingForceOverwriteConflict by remember { mutableStateOf<WebDavUploadOutcome.Conflict?>(null) }
    ctrl.conflictState?.let { conflict ->
        val strongEtag = isStrongWebDavEtag(conflict.remoteEtag)
        val closeConflict = {
            if (!ctrl.busy) {
                pendingForceOverwriteConflict = null
                ctrl.conflictState = null
            }
        }
        WorkspaceDialogFrame(
            title = "检测到远端快照有更新",
            subtitle = "标识：${conflict.remoteValidator}",
            onDismiss = closeConflict,
            dismissOnClickOutside = !ctrl.busy,
            scrollableContent = true,
            dismissButton = { SyncActionButton("取消", closeConflict, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) },
            confirmButton = {
                SyncActionButton(
                    "先拉取预览", { ctrl.download(remotePath) },
                    enabled = restoreAllowed && !ctrl.busy, style = SYNC_BTN_TEXT
                )
                if (!strongEtag) {
                    SyncActionButton("存独立副本", { ctrl.saveConflictCopy(conflict) }, enabled = !ctrl.busy)
                }
                SyncActionButton(
                    if (strongEtag) "覆盖该版本" else "复核后覆盖",
                    { pendingForceOverwriteConflict = conflict }, enabled = !ctrl.busy, style = SYNC_BTN_FILLED
                )
            }
        ) {
            Text(
                if (strongEtag) "远端备份与上次同步不一致，提交时将携带 ETag 条件校验；若期间他端再次更新将自动中止。"
                else "当前服务端未提供强 ETag，建议先拉取预览或存为独立副本；若选择复核后覆盖，提交前将再次检查远端状态。",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    WebDavForceOverwriteConfirmDialog(
        conflict = pendingForceOverwriteConflict,
        busy = ctrl.busy,
        onConfirm = { target ->
            pendingForceOverwriteConflict = null
            ctrl.forceUploadConflict(target)
        },
        onDismiss = { if (!ctrl.busy) pendingForceOverwriteConflict = null }
    )
}

@Composable
private fun WebDavForceOverwriteConfirmDialog(
    conflict: WebDavUploadOutcome.Conflict?,
    busy: Boolean,
    onConfirm: (WebDavUploadOutcome.Conflict) -> Unit,
    onDismiss: () -> Unit
) {
    conflict ?: return
    val strongEtag = isStrongWebDavEtag(conflict.remoteEtag)
    WorkspaceConfirmDialog(
        spec = GmoConfirmSpec(
            title = "确认强制覆盖 WebDAV 远端快照？",
            message = if (strongEtag) {
                "覆盖该版本将用当前本机配置替换远端快照（标识：${conflict.remoteValidator}），他端未拉取的修改可能会被覆盖。确定继续吗？"
            } else {
                "当前服务端未提供强 ETag，强制覆盖存在并发覆盖他端最新快照的风险（建议先拉取预览或存独立副本）。确定继续覆盖吗？"
            },
            confirmLabel = "确认覆盖",
            destructive = true,
            onConfirm = { onConfirm(conflict) }
        ),
        busy = busy,
        onDismiss = onDismiss
    )
}

@NonRestartableComposable
@Composable
private fun WebDavSyncOverviewSection(ctrl: WebDavUiController, restoreGuard: RestoreGuardSlice) {
    val config = ctrl.versionedConfig.config
    val busy = ctrl.busy || !ctrl.configLoaded
    val configured = config.serverUrl.isNotBlank() && config.encryptionPassphrase.length >= 6
    val restoreAllowed = restoreGuard.restoreAllowed
    val statusLine = resolveWebDavStatusLine(config)
    CloudSyncOverviewBlock(
        title = "WebDAV 端到端加密同步",
        description = "使用您设置的口令在本地通过 AES-256-GCM 加密整个备份快照后再上传至自有 WebDAV（如坚果云/NAS）；服务端与备份均不包含 API 密钥或账号凭据。",
        statusLine = statusLine,
        blockedReason = if (configured) resolveCloudRestoreBlockedReason(restoreGuard) else null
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
