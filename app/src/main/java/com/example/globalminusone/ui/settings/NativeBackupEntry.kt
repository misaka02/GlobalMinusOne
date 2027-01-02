package com.example.globalminusone.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.backup.PendingBackupExportSpec
import com.example.globalminusone.data.backup.RestoreTransactionJournal
import com.example.globalminusone.data.backup.decodePendingBackupExportSpec
import com.example.globalminusone.data.backup.encodePendingBackupExportSpec
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.panels.PanelsBackupImporter
import com.example.globalminusone.data.panels.PanelsImportArchive
import com.example.globalminusone.data.panels.SafeZipReader
import com.example.globalminusone.data.state.BackupExportPagesSlice
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.data.state.toBackupExportPagesSlice
import com.example.globalminusone.data.state.toBackupHostDimensions
import com.example.globalminusone.ui.collectDistinctStateSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

internal data class NativeBackupRestoreUiOutcome(
    val keepPendingDialogOpen: Boolean,
    val message: String
)

internal fun resolveNativeBackupRestoreGuardRejection(): NativeBackupRestoreUiOutcome =
    NativeBackupRestoreUiOutcome(
        keepPendingDialogOpen = false,
        message = "恢复前请先结束面板编辑并解锁布局。"
    )

internal fun resolveNativeBackupRestoreFailure(error: Throwable): NativeBackupRestoreUiOutcome =
    NativeBackupRestoreUiOutcome(
        keepPendingDialogOpen = false,
        message = error.message?.takeIf { it.isNotBlank() } ?: "恢复失败"
    )

@Composable
fun NativeBackupEntry(
    repository: MinusOneRepository,
    autoLaunchPageImportToken: Long = 0L,
    onConsumePageImportToken: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val restoreAllowed = restoreGuard.restoreAllowed
    val store = remember(repository) { NativeBackupStore(context, repository) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<DecodedNativeBackup?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportSpecRaw by rememberSaveable { mutableStateOf<String?>(null) }
    val customCardStore = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val customCardRevision by CustomCardStoreRegistry.revision.collectAsState()
    val installedCustomCardCount by produceState(0, customCardRevision) {
        value = withContext(Dispatchers.IO) { customCardStore.listInstalled().size }
    }
    var detectedPanelsArchive by remember { mutableStateOf<PanelsImportArchive?>(null) }
    var recovery by remember { mutableStateOf<File?>(null) }
    var pendingSaveArchive by remember { mutableStateOf<File?>(null) }
    var unresolvedTxs by remember { mutableStateOf<List<RestoreTransactionJournal.Entry>>(emptyList()) }
    var lastAutoLaunchToken by rememberSaveable { mutableLongStateOf(0L) }
    var preferPageAppendMode by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(store) {
        val (latestRecovery, unresolved) = withContext(Dispatchers.IO) {
            store.latestRecoveryFile() to RestoreTransactionJournal.listUnresolved(context.filesDir)
        }
        recovery = latestRecovery
        unresolvedTxs = unresolved
    }
    fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() }
            finally { busy = false }
        }
    }
    val saveRecovery = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val source = pendingSaveArchive ?: recovery
        pendingSaveArchive = null
        if (uri != null) work {
            message = runCatchingCancellable { withContext(Dispatchers.IO) {
                val file = requireNotNull(source) { "没有恢复前备份" }
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "不能写入所选文件" }.use { output -> file.inputStream().use { it.copyTo(output) } }
                "恢复前备份已保存。"
            } }.getOrElse { "保存失败：${it.message}" }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val spec = decodePendingBackupExportSpec(pendingExportSpecRaw)
        pendingExportSpecRaw = null
        if (uri != null) {
            if (spec == null) {
                message = "导出选项已失效，请重新选择导出范围。"
            } else work {
                message = runCatchingCancellable { withContext(Dispatchers.IO) {
                    val payload = requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "不能写入所选文件" }
                        .use { out ->
                            store.exportScoped(
                                output = out,
                                mode = spec.mode,
                                selectedPageIds = spec.selectedPageIds.toSet(),
                                includeCustomCards = spec.includeCustomCards,
                                includeCustomCardStorage = spec.includeCustomCardStorage
                            )
                        }
                    val cardPart = if (payload.customCardPackages.isNotEmpty()) "、${payload.customCardPackages.size} 张自定义卡片" else ""
                    "备份已写入：${payload.state.pages.size} 页、${payload.state.profiles.size} 个方案、${payload.assets.size} 个图片引用$cardPart。\n" +
                        payload.warnings.joinToString("\n")
                } }.getOrElse { "备份失败：${it.message}" }
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work {
            runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    val bytes = requireNotNull(context.contentResolver.openInputStream(uri)) { "不能读取所选文件" }
                        .use { NativeBackupCodec.readBounded(it, NativeBackupCodec.MAX_ARCHIVE_BYTES) }
                    if (SafeZipReader.looksLikePanelsArchive(bytes)) {
                        PanelsBackupImporter.parseBytes(bytes) to null
                    } else {
                        null to store.preview(ByteArrayInputStream(bytes))
                    }
                }
            }.onSuccess { (panels, nativeBackup) ->
                if (panels != null) {
                    detectedPanelsArchive = panels
                } else {
                    pending = nativeBackup
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                message = "备份检查失败：${err.message}"
            }
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("分层备份与恢复", style = MaterialTheme.typography.titleMedium)
        Text("支持完整备份、仅导出选中页面或仅设置导出；导入支持完整替换或按模块/单页选择，并在面板尺寸/列数不适配时自动提示。", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SyncActionButton("导出备份…", { showExportDialog = true }, enabled = !busy)
            SyncActionButton(
                "导入 / 恢复…",
                {
                    preferPageAppendMode = false
                    open.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
                enabled = !busy && restoreAllowed
            )
        }
        val latestConsumePageImport by rememberUpdatedState(onConsumePageImportToken)
        LaunchedEffect(autoLaunchPageImportToken, restoreAllowed, busy) {
            if (autoLaunchPageImportToken == 0L) {
                lastAutoLaunchToken = 0L
                return@LaunchedEffect
            }
            if (autoLaunchPageImportToken > lastAutoLaunchToken && restoreAllowed && !busy) {
                lastAutoLaunchToken = autoLaunchPageImportToken
                preferPageAppendMode = true
                latestConsumePageImport()
                open.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }
        }
        if (!restoreAllowed) Text("恢复前请先结束面板编辑并解锁布局。", style = MaterialTheme.typography.bodySmall)
        if (busy) Text("正在处理备份…", style = MaterialTheme.typography.bodySmall)
        if (unresolvedTxs.isNotEmpty()) {
            UnresolvedRestoreJournalBanner(
                unresolved = unresolvedTxs,
                busy = busy,
                onExportArchive = { tx ->
                    val target = RestoreTransactionJournal.recoveryFileForName(context.filesDir, tx.recoveryFileName)
                    if (target == null) {
                        message = "未找到恢复前备份文件：${tx.recoveryFileName}"
                    } else {
                        pendingSaveArchive = target
                        saveRecovery.launch(tx.recoveryFileName)
                    }
                },
                onDismissTx = { tx ->
                    work {
                        val (cleared, nextUnresolved, nextRecovery) = withContext(Dispatchers.IO) {
                            val ok = RestoreTransactionJournal.dismissUnresolved(context.filesDir, tx.txId)
                            Triple(
                                ok,
                                RestoreTransactionJournal.listUnresolved(context.filesDir),
                                store.latestRecoveryFile()
                            )
                        }
                        unresolvedTxs = nextUnresolved
                        recovery = nextRecovery
                        message = if (cleared) "已清除该未决恢复记录；恢复前备份仍保留在恢复目录中。"
                        else "未能清除该未决恢复记录，请检查存储状态后重试。"
                    }
                }
            )
        }
        if (recovery != null) {
            SyncActionButton(
                "另存恢复前备份",
                { pendingSaveArchive = recovery; saveRecovery.launch("GlobalMinusOne-before-restore.zip") },
                enabled = !busy, style = SYNC_BTN_TEXT
            )
        }
    }
    if (showExportDialog) {
        val exportSlice by repository.collectDistinctStateSlice(
            key = "backup-export-pages",
            areEquivalent = BackupExportPagesSlice::hasSameInputs
        ) { it.toBackupExportPagesSlice() }
        BackupExportOptionsDialog(
            exportSlice = exportSlice,
            onDismiss = { showExportDialog = false },
            installedCustomCardCount = installedCustomCardCount,
            onConfirm = { mode, pageIds, includeCards, includeStorage ->
                pendingExportSpecRaw = encodePendingBackupExportSpec(
                    PendingBackupExportSpec(mode, pageIds.toList(), includeCards, includeStorage)
                )
                showExportDialog = false
                val fileName = when (mode) {
                    BackupExportMode.FULL -> "GlobalMinusOne-full-backup.zip"
                    BackupExportMode.SELECTED_PAGES -> "GlobalMinusOne-pages-backup.zip"
                    BackupExportMode.SETTINGS_ONLY -> "GlobalMinusOne-settings-backup.zip"
                }
                export.launch(fileName)
            }
        )
    }
    pending?.let { backup ->
        val hostDimensions by repository.collectStateSlice { it.toBackupHostDimensions() }
        BackupRestoreOptionsDialog(
            backup = backup,
            hostDimensions = hostDimensions,
            busy = busy,
            restoreAllowed = restoreAllowed,
            defaultPageAppendOnly = preferPageAppendMode,
            onDismiss = { if (!busy) pending = null },
            onConfirm = { selection ->
                if (repository.state.value.editMode || repository.state.value.advancedConfig.layoutLocked) {
                    val outcome = resolveNativeBackupRestoreGuardRejection()
                    if (!outcome.keepPendingDialogOpen) pending = null
                    message = outcome.message
                } else work {
                    runCatchingCancellable { withContext(Dispatchers.IO) { store.restoreSelective(backup, selection) } }
                        .onSuccess {
                            val nextUnresolved = withContext(Dispatchers.IO) {
                                RestoreTransactionJournal.listUnresolved(context.filesDir)
                            }
                            recovery = it
                            unresolvedTxs = nextUnresolved
                            pending = null
                            message = "导入已完成。恢复前备份已保留，可点击“另存恢复前备份”保存。若包含小部件或 SAF 目录卡片，请检查对应系统授权。"
                        }
                        .onFailure {
                            val (nextRecovery, nextUnresolved) = withContext(Dispatchers.IO) {
                                store.latestRecoveryFile() to RestoreTransactionJournal.listUnresolved(context.filesDir)
                            }
                            recovery = nextRecovery
                            unresolvedTxs = nextUnresolved
                            val outcome = resolveNativeBackupRestoreFailure(it)
                            if (!outcome.keepPendingDialogOpen) pending = null
                            message = outcome.message
                        }
                }
            }
        )
    }
    detectedPanelsArchive?.let { panelsArchive ->
        PanelsImportHostDialog(
            archive = panelsArchive,
            repository = repository,
            bannerHint = "已识别为 Panels (.bkp) 配置文件，已自动切换为追加迁移模式",
            onDismiss = { detectedPanelsArchive = null },
            onImported = { resultMessage ->
                detectedPanelsArchive = null
                message = resultMessage
            }
        )
    }
    message?.let { text ->
        WorkspaceDialogFrame(
            title = "备份与恢复",
            onDismiss = { message = null },
            confirmButton = { TextButton(onClick = { message = null }) { Text("知道了") } }
        ) {
            Text(text, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
        }
    }
}

@Composable
private fun UnresolvedRestoreJournalBanner(
    unresolved: List<RestoreTransactionJournal.Entry>,
    busy: Boolean,
    onExportArchive: (RestoreTransactionJournal.Entry) -> Unit,
    onDismissTx: (RestoreTransactionJournal.Entry) -> Unit
) {
    val head = unresolved.first()
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("发现 ${unresolved.size} 笔未决恢复事务（已暂停新恢复）", style = MaterialTheme.typography.labelLarge)
            val detailPart = head.detail.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            Text("阶段：${head.phase} · 归档：${head.recoveryFileName}$detailPart", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy, onClick = { onExportArchive(head) }) { Text("导出该次备份") }
                TextButton(enabled = !busy, onClick = { onDismissTx(head) }) { Text("确认已核查并清除") }
            }
        }
    }
}
