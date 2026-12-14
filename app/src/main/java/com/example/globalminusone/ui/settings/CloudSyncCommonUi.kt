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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.CloudBackupArchiveHelper
import com.example.globalminusone.data.backup.CloudDownloadPreview
import com.example.globalminusone.data.backup.CloudRemoteFileEntry
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SYNC_BTN_OUTLINED = 0
internal const val SYNC_BTN_FILLED = 1
internal const val SYNC_BTN_TEXT = 2

internal data class CloudUploadRequest(
    val fileName: String,
    val overwrite: Boolean,
    val targetEntry: CloudRemoteFileEntry? = null
)

internal abstract class BaseCloudSyncUiController(
    val context: Context,
    protected val repository: MinusOneRepository,
    protected val scope: CoroutineScope
) {
    abstract val providerLabel: String
    open val supportsFileHistory: Boolean = false

    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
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

    fun launchBusy(block: suspend () -> Unit) {
        if (!busy && loaded) {
            busy = true
            scope.launch { try { block() } finally { busy = false } }
        }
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

    fun onDeleteFile(entry: CloudRemoteFileEntry) = launchBusy {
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
    when (style) {
        SYNC_BTN_FILLED -> FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
        SYNC_BTN_TEXT -> TextButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
        else -> OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
    }
}

@NonRestartableComposable
@Composable
internal fun SyncTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    password: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@NonRestartableComposable
@Composable
internal fun CloudSyncOverviewBlock(
    title: String,
    description: String,
    statusLine: String,
    actions: @Composable RowScope.() -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(description, style = MaterialTheme.typography.bodySmall)
        Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

@Suppress("LongParameterList")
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
        val compareState by repository.collectStateSlice {
            GlobalMinusOneState(pages = it.pages, themeConfig = it.themeConfig, advancedConfig = it.advancedConfig)
        }
        BackupRestoreOptionsDialog(
            backup = backup,
            currentState = compareState,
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

    WorkspaceDialogFrame(
        title = "上传至 $providerLabel",
        subtitle = if (existingFiles.isEmpty()) "云端尚无配置，将创建首份加密文件"
        else "云端已有 ${existingFiles.size} 份配置，可新建保留旧文件或覆盖指定文件",
        onDismiss = onDismiss,
        dismissButton = { SyncActionButton("取消", onDismiss, enabled = !busy, style = SYNC_BTN_TEXT) },
        confirmButton = {
            SyncActionButton(
                label = if (overwriteMode) "覆盖上传" else "新建并上传",
                onClick = { pendingRequest?.let(onConfirm) },
                enabled = !busy && pendingRequest != null,
                style = SYNC_BTN_FILLED
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            UploadModeToggleRow(overwriteMode, existingFiles.size, busy) { overwriteMode = it }
            if (!overwriteMode) {
                UploadNewFileBody(fileNameInput, { fileNameInput = it }, resolvedNewName, collides, existingFiles.size)
            } else {
                UploadOverwriteListBody(existingFiles, selectedTarget, busy) { selectedTarget = it }
            }
        }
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
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SyncActionButton(
            "新建文件（不覆盖）", { onModeChange(false) }, enabled = !busy,
            style = if (!overwriteMode) SYNC_BTN_FILLED else SYNC_BTN_OUTLINED
        )
        SyncActionButton(
            "覆盖已有（$existingCount）", { onModeChange(true) },
            enabled = !busy && existingCount > 0,
            style = if (overwriteMode) SYNC_BTN_FILLED else SYNC_BTN_OUTLINED
        )
    }
}

@NonRestartableComposable
@Composable
private fun ColumnScope.UploadNewFileBody(
    input: String,
    onInputChange: (String) -> Unit,
    resolvedName: String,
    collides: Boolean,
    existingCount: Int
) {
    SyncTextField(input, onInputChange, "新文件名（留空用默认，自动加 .gmo.enc）")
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
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())
    ) {
        files.forEach { entry ->
            val isSelected = selected?.remoteId == entry.remoteId
            val metaLine = formatCloudFileMetaLine(entry)
            if (isSelected) {
                FilledTonalButton(onClick = { onSelect(entry) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    CloudFileItemLabels(entry.name, metaLine)
                }
            } else {
                OutlinedButton(onClick = { onSelect(entry) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    CloudFileItemLabels(entry.name, metaLine)
                }
            }
        }
    }
}

@Composable
private fun CloudRemoteFileListDialog(
    ctrl: BaseCloudSyncUiController,
    files: List<CloudRemoteFileEntry>
) {
    var pendingDelete by remember { mutableStateOf<CloudRemoteFileEntry?>(null) }
    val onDismiss = { if (!ctrl.busy) ctrl.browseFiles = null }

    WorkspaceDialogFrame(
        title = "选择 ${ctrl.providerLabel} 配置",
        subtitle = "共 ${files.size} 份加密快照，点击任意文件下载解密并预览恢复",
        onDismiss = onDismiss,
        confirmButton = { SyncActionButton("关闭", onDismiss, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
        ) {
            files.forEach { entry ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { ctrl.onSelectDownload(entry) },
                        enabled = !ctrl.busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        CloudFileItemLabels(entry.name, formatCloudFileMetaLine(entry))
                    }
                    if (ctrl.supportsFileHistory) {
                        SyncActionButton("历史", { ctrl.onOpenHistory(entry) }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
                    }
                    SyncActionButton("删除", { pendingDelete = entry }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
                }
            }
        }
    }

    pendingDelete?.let { target ->
        WorkspaceDialogFrame(
            title = "删除云端配置",
            onDismiss = { if (!ctrl.busy) pendingDelete = null },
            dismissButton = {
                SyncActionButton("取消", { pendingDelete = null }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
            },
            confirmButton = {
                SyncActionButton("确认删除", {
                    pendingDelete = null
                    ctrl.onDeleteFile(target)
                }, enabled = !ctrl.busy, style = SYNC_BTN_FILLED)
            }
        ) {
            Text("确定从 ${ctrl.providerLabel} 删除「${target.name}」吗？")
        }
    }
}

@NonRestartableComposable
@Composable
private fun CloudFileItemLabels(name: String, metaLine: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(name, fontWeight = FontWeight.Medium, maxLines = 1)
        if (metaLine.isNotEmpty()) {
            Text(metaLine, style = MaterialTheme.typography.bodySmall, maxLines = 1)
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
): String = try {
    withContext(Dispatchers.IO) {
        NativeBackupStore(context, repository).restoreSelective(preview.backup, selection)
    }
    onSuccessClear()
    "已从 $providerLabel 解密并恢复所选配置快照"
} catch (e: IllegalArgumentException) {
    e.message ?: "恢复失败：快照参数无效"
} catch (e: IllegalStateException) {
    e.message ?: "恢复失败：当前状态不允许恢复"
}

private val CHROME_CUSTOM_TAB_PACKAGES =
    listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")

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
            if (try { context.startActivity(tab); true } catch (_: ActivityNotFoundException) { false }) return true
        }
    }
    val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (needNewTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try { context.startActivity(intent); true } catch (_: ActivityNotFoundException) { false }
}
