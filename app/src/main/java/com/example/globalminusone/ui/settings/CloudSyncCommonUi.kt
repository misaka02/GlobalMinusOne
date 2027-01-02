package com.example.globalminusone.ui.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.CloudBackupArchiveHelper
import com.example.globalminusone.data.backup.CloudDownloadPreview
import com.example.globalminusone.data.backup.CloudRemoteFileEntry
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.data.state.toBackupHostDimensions
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val SYNC_BTN_OUTLINED = 0
internal const val SYNC_BTN_FILLED = 1
internal const val SYNC_BTN_TEXT = 2

internal data class CloudUploadRequest(
    val fileName: String,
    val overwrite: Boolean,
    val targetEntry: CloudRemoteFileEntry? = null
)

internal class CloudBusyGate {
    private val mutex = Mutex()

    fun tryLaunch(
        scope: CoroutineScope,
        canStart: Boolean,
        onBusyChanged: (Boolean) -> Unit,
        block: suspend () -> Unit
    ): Boolean {
        if (!canStart || !scope.isActive || !mutex.tryLock()) return false
        onBusyChanged(true)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } finally {
                onBusyChanged(false)
                mutex.unlock()
            }
        }
        return true
    }

    suspend fun runExclusive(
        onBusyChanged: (Boolean) -> Unit,
        block: suspend () -> Unit
    ) {
        mutex.withLock {
            onBusyChanged(true)
            try {
                block()
            } finally {
                onBusyChanged(false)
            }
        }
    }
}

internal abstract class BaseCloudSyncUiController(
    val context: Context,
    protected val repository: MinusOneRepository,
    protected val scope: CoroutineScope
) {
    abstract val providerLabel: String
    open val supportsFileHistory: Boolean = false
    private val busyGate = CloudBusyGate()

    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
        protected set
    var showConfigDialog by mutableStateOf(false)
    var uploadFiles by mutableStateOf<List<CloudRemoteFileEntry>?>(null)
    var browseFiles by mutableStateOf<List<CloudRemoteFileEntry>?>(null)
    var pendingPreview by mutableStateOf<CloudDownloadPreview?>(null)
    var message by mutableStateOf<String?>(null)

    protected abstract suspend fun fetchRemoteFiles(): Result<List<CloudRemoteFileEntry>>
    protected abstract suspend fun deleteRemoteEntry(entry: CloudRemoteFileEntry): Result<Unit>
    abstract fun onConfirmUpload(req: CloudUploadRequest)
    abstract fun onSelectDownload(entry: CloudRemoteFileEntry)
    open fun onOpenHistory(entry: CloudRemoteFileEntry) = Unit

    protected fun tryLaunchBusy(block: suspend () -> Unit): Boolean =
        busyGate.tryLaunch(
            scope = scope,
            canStart = !busy && loaded,
            onBusyChanged = { busy = it },
            block = block
        )

    fun launchBusy(block: suspend () -> Unit) {
        tryLaunchBusy(block)
    }

    suspend fun runExclusiveBusy(block: suspend () -> Unit) {
        busyGate.runExclusive(
            onBusyChanged = { busy = it },
            block = block
        )
    }

    fun openUploadDialog() = launchBusy {
        fetchRemoteFiles()
            .onSuccess { uploadFiles = it }
            .onFailure { message = it.message ?: "读取 $providerLabel 云端配置列表失败" }
    }

    fun openBrowseDialog() = launchBusy {
        fetchRemoteFiles()
            .onSuccess { list ->
                if (list.isEmpty()) message = "$providerLabel 云端暂无加密备份快照" else browseFiles = list
            }
            .onFailure { message = it.message ?: "读取 $providerLabel 云端配置列表失败" }
    }

    fun onDeleteFile(entry: CloudRemoteFileEntry): Boolean = tryLaunchBusy {
        deleteRemoteEntry(entry)
            .onSuccess {
                val remaining = browseFiles.orEmpty().filterNot { it.remoteId == entry.remoteId }
                browseFiles = remaining.takeIf { it.isNotEmpty() }
                message = "已从 $providerLabel 删除：${entry.name}"
            }
            .onFailure { message = it.message ?: "删除 $providerLabel 云端文件失败" }
    }

    fun restorePreview(selection: BackupImportSelection) {
        val preview = pendingPreview ?: return
        launchBusy {
            message = executeCloudSnapshotRestore(context, repository, preview, selection, providerLabel) {
                pendingPreview = null
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun SyncActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: Int = SYNC_BTN_OUTLINED
) {
    val colors = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    when (style) {
        SYNC_BTN_FILLED -> FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.ctaPrimaryBg,
                contentColor = colors.ctaPrimaryFg
            ),
            modifier = modifier
        ) { Text(label) }
        SYNC_BTN_TEXT -> TextButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
        ) { Text(label, color = if (enabled) colors.accentText else colors.textMuted) }
        else -> FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.surfaceControl,
                contentColor = colors.textPrimary
            ),
            modifier = modifier
        ) { Text(label) }
    }
}

@NonRestartableComposable
@Composable
internal fun SyncTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    password: Boolean = false,
    enabled: Boolean = true,
    errorText: String? = null
) {
    val colors = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        enabled = enabled,
        isError = errorText != null,
        supportingText = errorText?.let { err ->
            { Text(err, color = colors.destructive) }
        },
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
}

internal fun resolveCloudRestoreBlockedReason(restoreGuard: RestoreGuardSlice): String? = when {
    restoreGuard.editMode && restoreGuard.layoutLocked ->
        "当前处于面板编辑模式且布局已锁定，恢复与历史回滚已暂停；请先结束编辑并解锁布局。"
    restoreGuard.layoutLocked ->
        "当前布局已锁定，恢复与历史回滚已暂停；请先解锁布局。"
    restoreGuard.editMode ->
        "当前处于面板编辑模式，恢复与历史回滚已暂停；请先保存或退出编辑。"
    else -> null
}

internal fun resolveWebDavStatusLine(config: WebDavSyncConfig): String = buildString {
    val safeUrl = EndpointUrlPolicy.formatForSafeDisplay(config.serverUrl)
    append(if (safeUrl.isNotBlank()) safeUrl else "未配置服务器")
    if (config.serverUrl.isNotBlank() && config.encryptionPassphrase.length < 6) {
        append(" · 待设置至少 6 位加密口令")
    }
    if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
    if (config.conflictPending) append(" · ⚠ 远端冲突待处理")
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
internal fun CloudSyncOverviewBlock(
    title: String,
    description: String,
    statusLine: String,
    blockedReason: String? = null,
    actions: @Composable FlowRowScope.() -> Unit
) {
    val colors = GmoTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        Text(description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Text(statusLine, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        if (!blockedReason.isNullOrBlank()) {
            Text(blockedReason, style = MaterialTheme.typography.bodySmall, color = colors.destructive)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = actions
        )
    }
}

@NonRestartableComposable
@Composable
internal fun CloudRestoreAndAlertDialogs(
    dialogTitle: String,
    repository: MinusOneRepository,
    pendingBackup: DecodedNativeBackup?,
    message: String?,
    busy: Boolean,
    restoreAllowed: Boolean,
    onDismissPreview: () -> Unit,
    onConfirmRestore: (BackupImportSelection) -> Unit,
    onDismissMessage: () -> Unit
) {
    pendingBackup?.let { backup ->
        val hostDimensions by repository.collectStateSlice { it.toBackupHostDimensions() }
        BackupRestoreOptionsDialog(
            backup = backup,
            hostDimensions = hostDimensions,
            busy = busy,
            restoreAllowed = restoreAllowed,
            onDismiss = onDismissPreview,
            onConfirm = onConfirmRestore
        )
    }
    message?.let { text ->
        WorkspaceDialogFrame(
            title = dialogTitle,
            onDismiss = onDismissMessage,
            confirmButton = { SyncActionButton("知道了", onDismissMessage, style = SYNC_BTN_TEXT) }
        ) {
            Text(text, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
        }
    }
}

@NonRestartableComposable
@Composable
internal fun CloudSyncDialogsHost(
    dialogTitle: String,
    repository: MinusOneRepository,
    ctrl: BaseCloudSyncUiController,
    restoreAllowed: Boolean
) {
    ctrl.uploadFiles?.let { files ->
        CloudUploadTargetDialog(
            providerLabel = ctrl.providerLabel,
            existingFiles = files,
            busy = ctrl.busy,
            onDismiss = { if (!ctrl.busy) ctrl.uploadFiles = null },
            onConfirm = ctrl::onConfirmUpload
        )
    }
    ctrl.browseFiles?.let { files ->
        CloudRemoteFileListDialog(ctrl = ctrl, files = files)
    }
    CloudRestoreAndAlertDialogs(
        dialogTitle = dialogTitle,
        repository = repository,
        pendingBackup = ctrl.pendingPreview?.backup,
        message = ctrl.message,
        busy = ctrl.busy,
        restoreAllowed = restoreAllowed,
        onDismissPreview = { if (!ctrl.busy) ctrl.pendingPreview = null },
        onConfirmRestore = ctrl::restorePreview,
        onDismissMessage = { ctrl.message = null }
    )
}

@Composable
private fun CloudUploadTargetDialog(
    providerLabel: String,
    existingFiles: List<CloudRemoteFileEntry>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CloudUploadRequest) -> Unit
) {
    val suggestedName = remember(existingFiles) {
        CloudBackupArchiveHelper.suggestNewFileName(existingFiles.map { it.name })
    }
    var overwriteMode by remember(existingFiles) { mutableStateOf(false) }
    var fileNameInput by remember(suggestedName) {
        mutableStateOf(CloudBackupArchiveHelper.stripSnapshotExt(suggestedName))
    }
    var selectedTarget by remember(existingFiles) { mutableStateOf(existingFiles.firstOrNull()) }
    val resolvedNewName = CloudBackupArchiveHelper.sanitizeCloudFileName(fileNameInput, suggestedName)
    val collides = !overwriteMode && existingFiles.any { it.name.equals(resolvedNewName, ignoreCase = true) }
    val pendingRequest = buildUploadRequest(overwriteMode, selectedTarget, resolvedNewName, collides)
    var confirmOverwriteRequest by remember(existingFiles) { mutableStateOf<CloudUploadRequest?>(null) }

    WorkspaceDialogFrame(
        title = "上传至 $providerLabel",
        subtitle = if (existingFiles.isEmpty()) "云端尚无配置，将创建首份加密文件"
        else "云端已有 ${existingFiles.size} 份配置，可新建保留旧文件或覆盖指定文件",
        onDismiss = onDismiss,
        dismissOnClickOutside = !busy,
        dismissButton = { SyncActionButton("取消", onDismiss, enabled = !busy, style = SYNC_BTN_TEXT) },
        confirmButton = {
            SyncActionButton(
                label = if (overwriteMode) "覆盖上传" else "新建并上传",
                onClick = {
                    val req = pendingRequest ?: return@SyncActionButton
                    if (req.overwrite) confirmOverwriteRequest = req else onConfirm(req)
                },
                enabled = !busy && pendingRequest != null,
                style = SYNC_BTN_FILLED
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            UploadModeToggleRow(overwriteMode, existingFiles.size, busy) { overwriteMode = it }
            if (!overwriteMode) {
                UploadNewFileBody(fileNameInput, { fileNameInput = it }, resolvedNewName, collides, existingFiles.size, enabled = !busy)
            } else {
                UploadOverwriteListBody(existingFiles, selectedTarget, busy) { selectedTarget = it }
            }
        }
    }
    confirmOverwriteRequest?.let { req ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "覆盖云端加密快照？",
                message = "确定要用当前配置覆盖 $providerLabel 中的「${req.fileName}」吗？",
                confirmLabel = "确认覆盖",
                destructive = true,
                onConfirm = { onConfirm(req) }
            ),
            busy = busy,
            onDismiss = { confirmOverwriteRequest = null }
        )
    }
}

private fun buildUploadRequest(
    overwriteMode: Boolean,
    selectedTarget: CloudRemoteFileEntry?,
    resolvedNewName: String,
    collides: Boolean
): CloudUploadRequest? = when {
    overwriteMode -> selectedTarget?.let { CloudUploadRequest(it.name, overwrite = true, targetEntry = it) }
    collides -> null
    else -> CloudUploadRequest(resolvedNewName, overwrite = false)
}

@NonRestartableComposable
@Composable
private fun ColumnScope.UploadModeToggleRow(
    overwriteMode: Boolean,
    existingCount: Int,
    busy: Boolean,
    onModeChange: (Boolean) -> Unit
) {
    GmoSegmentedControl(
        options = listOf(
            GmoSegmentOption(false, "新建文件", enabled = !busy),
            GmoSegmentOption(true, "覆盖已有 ($existingCount)", enabled = !busy && existingCount > 0)
        ),
        selected = overwriteMode,
        onSelect = onModeChange
    )
}

@NonRestartableComposable
@Composable
private fun ColumnScope.UploadNewFileBody(
    input: String,
    onInputChange: (String) -> Unit,
    resolvedName: String,
    collides: Boolean,
    existingCount: Int,
    enabled: Boolean = true
) {
    SyncTextField(input, onInputChange, "新文件名（留空用默认，自动加 .gmo.enc）", enabled = enabled)
    val tip = when {
        collides -> "云端已存在「$resolvedName」，不覆盖模式下禁止写入；请修改文件名或切换「覆盖已有」"
        existingCount > 0 -> "将新建「$resolvedName」，不会覆盖云端已有的 $existingCount 份旧文件"
        else -> "将创建「$resolvedName」"
    }
    Text(
        tip,
        style = MaterialTheme.typography.bodySmall,
        color = if (collides) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@NonRestartableComposable
@Composable
private fun ColumnScope.UploadOverwriteListBody(
    files: List<CloudRemoteFileEntry>,
    selected: CloudRemoteFileEntry?,
    busy: Boolean,
    onSelect: (CloudRemoteFileEntry) -> Unit
) {
    val colors = GmoTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())
    ) {
        files.forEach { entry ->
            val isSelected = selected?.remoteId == entry.remoteId
            val metaLine = formatCloudFileMetaLine(entry)
            FilledTonalButton(
                onClick = { onSelect(entry) },
                enabled = !busy,
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = if (isSelected) colors.accentSoft else colors.surfaceWell,
                    contentColor = if (isSelected) colors.accentText else colors.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                CloudFileItemLabels(entry.name, metaLine)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudRemoteFileListDialog(
    ctrl: BaseCloudSyncUiController,
    files: List<CloudRemoteFileEntry>
) {
    val colors = GmoTheme.colors
    var pendingDelete by remember { mutableStateOf<CloudRemoteFileEntry?>(null) }
    val onDismiss = { if (!ctrl.busy) ctrl.browseFiles = null }

    WorkspaceDialogFrame(
        title = "选择 ${ctrl.providerLabel} 配置",
        subtitle = "共 ${files.size} 份加密快照，点击任意文件下载解密并预览恢复",
        onDismiss = onDismiss,
        dismissOnClickOutside = !ctrl.busy,
        confirmButton = { SyncActionButton("关闭", onDismiss, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
        ) {
            files.forEach { entry ->
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        onClick = { ctrl.onSelectDownload(entry) },
                        enabled = !ctrl.busy,
                        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.surfaceWell,
                            contentColor = colors.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CloudFileItemLabels(entry.name, formatCloudFileMetaLine(entry))
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (ctrl.supportsFileHistory) {
                            SyncActionButton("历史", { ctrl.onOpenHistory(entry) }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
                        }
                        TextButton(
                            onClick = { pendingDelete = entry },
                            enabled = !ctrl.busy
                        ) { Text("删除", color = colors.destructive) }
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        CloudRemoteFileDeleteConfirmDialog(
            ctrl = ctrl,
            target = target,
            onDismiss = { pendingDelete = null }
        )
    }
}

@Composable
private fun CloudRemoteFileDeleteConfirmDialog(
    ctrl: BaseCloudSyncUiController,
    target: CloudRemoteFileEntry,
    onDismiss: () -> Unit
) {
    val colors = GmoTheme.colors
    val canDelete = ctrl.loaded && !ctrl.busy
    WorkspaceDialogFrame(
        title = "删除云端配置",
        onDismiss = { if (!ctrl.busy) onDismiss() },
        dismissOnClickOutside = !ctrl.busy,
        scrollableContent = true,
        dismissButton = {
            SyncActionButton("取消", onDismiss, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (ctrl.onDeleteFile(target)) {
                        onDismiss()
                    } else {
                        android.widget.Toast.makeText(
                            ctrl.context,
                            "当前有同步任务进行中或尚未就绪，请稍后再试",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                enabled = canDelete
            ) { Text("确认删除", color = if (canDelete) colors.destructive else colors.textMuted) }
        }
    ) {
        Text("确定从 ${ctrl.providerLabel} 删除「${target.name}」吗？")
    }
}

@NonRestartableComposable
@Composable
private fun CloudFileItemLabels(name: String, metaLine: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(name, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (metaLine.isNotEmpty()) {
            Text(metaLine, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun formatCloudFileMetaLine(entry: CloudRemoteFileEntry): String {
    val parts = ArrayList<String>(2)
    if (entry.sizeBytes >= 0L) parts.add("${(entry.sizeBytes / 1024L).coerceAtLeast(1L)} KB")
    if (entry.modifiedTime.isNotBlank()) parts.add(entry.modifiedTime.take(16).replace('T', ' '))
    return parts.joinToString(" · ")
}

internal suspend fun executeCloudSnapshotRestore(
    context: Context,
    repository: MinusOneRepository,
    preview: CloudDownloadPreview,
    selection: BackupImportSelection,
    providerLabel: String,
    onSuccessClear: () -> Unit
): String = executeCloudSnapshotRestoreAction(
    providerLabel = providerLabel,
    onSuccessClear = onSuccessClear
) {
    withContext(Dispatchers.IO) {
        NativeBackupStore(context, repository).restoreSelective(preview.backup, selection)
    }
}

internal suspend fun executeCloudSnapshotRestoreAction(
    providerLabel: String,
    onSuccessClear: () -> Unit,
    restoreAction: suspend () -> Unit
): String = runCatchingCancellable {
    restoreAction()
}.fold(
    onSuccess = {
        onSuccessClear()
        "已从 $providerLabel 解密并恢复所选配置快照"
    },
    onFailure = { err ->
        err.message?.takeIf { it.isNotBlank() } ?: "恢复 $providerLabel 快照失败"
    }
)

private val CHROME_CUSTOM_TAB_PACKAGES =
    listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")

internal fun startActivitySafelyForExternalUrl(start: () -> Unit): Boolean =
    try {
        start()
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (sec: SecurityException) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.WEBDAV,
            "EXTERNAL_BROWSER_SECURITY_DENIED",
            sec.message.orEmpty().take(120)
        )
        false
    }

internal fun openUrlInExternalBrowser(context: Context, url: String, preferCustomTab: Boolean = false): Boolean {
    val parsed = Uri.parse(url)
    val needNewTask = context !is Activity
    if (preferCustomTab) {
        val pkg = CHROME_CUSTOM_TAB_PACKAGES.firstOrNull {
            runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess
        }
        if (pkg != null) {
            val tab = Intent(Intent.ACTION_VIEW, parsed).apply {
                setPackage(pkg)
                putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
                putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
                if (needNewTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (startActivitySafelyForExternalUrl { context.startActivity(tab) }) return true
        }
    }
    val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (needNewTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return startActivitySafelyForExternalUrl { context.startActivity(intent) }
}
