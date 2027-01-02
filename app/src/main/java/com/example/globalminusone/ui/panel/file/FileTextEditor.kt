package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.EditableFileText
import com.example.globalminusone.system.file.FileManagerIo
import com.example.globalminusone.system.file.OrphanSafRecovery
import com.example.globalminusone.system.file.RootFileIo
import com.example.globalminusone.system.privilege.RootFileSnapshot
import com.example.globalminusone.system.privilege.RootWritePolicy
import com.example.globalminusone.system.file.SafTextRecovery
import com.example.globalminusone.system.file.SafTextRestoreReview
import com.example.globalminusone.system.file.editableTextBytes
import com.example.globalminusone.system.file.entry
import com.example.globalminusone.system.file.location
import com.example.globalminusone.system.privilege.rootTextDifference
import com.example.globalminusone.system.file.textFingerprint
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoDestructivePill

internal const val DEFAULT_NEW_TEXT_FILE_NAME: String = "新建文本.txt"

internal enum class FileTextEditorBackOutcome {
    IGNORED_BUSY,
    DISMISS_ERROR_DETAILS,
    DISMISS_BACKUP_MENU,
    DISMISS_ORPHAN_DIALOG,
    DISMISS_CONFIRM_EXIT,
    DISMISS_CONFIRM_SAVE,
    DISMISS_SAF_REVIEW,
    DISMISS_ROOT_REVIEW,
    SHOW_CONFIRM_EXIT,
    CLOSE_EDITOR
}

/**
 * Resolves the highest-priority Back action in [FileTextEditor] so sub-reviews/overlays never
 * shadow `confirmExit` and active IO always blocks dismissal.
 */
internal fun resolveFileTextEditorBackOutcome(
    busy: Boolean,
    errorDetails: Boolean,
    backupMenu: Boolean,
    showOrphanDialog: Boolean,
    confirmExit: Boolean,
    confirmSave: Boolean,
    hasSafReview: Boolean,
    hasRootReview: Boolean,
    dirty: Boolean
): FileTextEditorBackOutcome = when {
    busy -> FileTextEditorBackOutcome.IGNORED_BUSY
    errorDetails -> FileTextEditorBackOutcome.DISMISS_ERROR_DETAILS
    backupMenu -> FileTextEditorBackOutcome.DISMISS_BACKUP_MENU
    showOrphanDialog -> FileTextEditorBackOutcome.DISMISS_ORPHAN_DIALOG
    confirmExit -> FileTextEditorBackOutcome.DISMISS_CONFIRM_EXIT
    confirmSave -> FileTextEditorBackOutcome.DISMISS_CONFIRM_SAVE
    hasSafReview -> FileTextEditorBackOutcome.DISMISS_SAF_REVIEW
    hasRootReview -> FileTextEditorBackOutcome.DISMISS_ROOT_REVIEW
    dirty -> FileTextEditorBackOutcome.SHOW_CONFIRM_EXIT
    else -> FileTextEditorBackOutcome.CLOSE_EDITOR
}

internal enum class FileTextEditorCompleteAction {
    IGNORED_BUSY,
    SHOW_CONFIRM_EXIT,
    FINISH_SAVED,
    FINISH_CLOSE
}

internal fun resolveFileTextEditorCompleteAction(
    busy: Boolean,
    dirty: Boolean,
    hasCompletedReceipt: Boolean
): FileTextEditorCompleteAction = when {
    busy -> FileTextEditorCompleteAction.IGNORED_BUSY
    dirty -> FileTextEditorCompleteAction.SHOW_CONFIRM_EXIT
    hasCompletedReceipt -> FileTextEditorCompleteAction.FINISH_SAVED
    else -> FileTextEditorCompleteAction.FINISH_CLOSE
}

/**
 * Determines whether the text editor has unsaved changes.
 * For newly created files, renaming away from [defaultName] also counts as dirty so exiting does not silently drop it.
 */
internal fun isFileTextEditorDirty(
    isNewFile: Boolean,
    name: String,
    text: String,
    originalText: String,
    defaultName: String = DEFAULT_NEW_TEXT_FILE_NAME
): Boolean = if (isNewFile) {
    text.isNotEmpty() || name.trim() != defaultName
} else {
    text != originalText
}

/** A bounded UTF-8 editor; a preview's possibly truncated text is never used as the source. */
@Composable
internal fun FileTextEditor(
    manager: FileManagerIo, entry: BrowserEntry?, parent: BrowserLocation?,
    onClose: () -> Unit, onSaved: () -> Unit,
    installBack: ((() -> Unit)?) -> Unit = {},
    installWindowClose: (FileWindowCloseRequest?) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gmo = GmoTheme.colors
    var original by remember(entry?.location?.key) { mutableStateOf<EditableFileText?>(null) }
    var text by remember(entry?.location?.key) { mutableStateOf("") }
    var name by remember(entry?.location?.key, parent?.key) { mutableStateOf(DEFAULT_NEW_TEXT_FILE_NAME) }
    var busy by remember(entry?.location?.key) { mutableStateOf(entry != null) }
    var error by remember(entry?.location?.key) { mutableStateOf<String?>(null) }
    var orphanActionError by remember(entry?.location?.key) { mutableStateOf<String?>(null) }
    var notice by remember(entry?.location?.key) { mutableStateOf<String?>(null) }
    var confirmSave by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var pendingWindowClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingWindowCloseCancelled by remember { mutableStateOf<(() -> Unit)?>(null) }
    val rootTarget = entry?.location?.rootAccess == true
    var rootSnapshot by remember(entry?.location?.key) { mutableStateOf<RootFileSnapshot?>(null) }
    var unlockReview by remember { mutableStateOf(false) }
    var rootUnlocked by remember { mutableStateOf(false) }
    var reviewedRootChange by remember { mutableStateOf(false) }
    val allRootReceipts by RootFileIo.recoveryRecords.collectAsState()
    val rootReceipt = remember(allRootReceipts, entry?.location?.path) {
        allRootReceipts.lastOrNull { it.target == entry?.location?.path }
    }
    var rollbackSnapshot by remember { mutableStateOf<RootFileSnapshot?>(null) }
    var safRecovery by remember(entry?.location?.key) { mutableStateOf<SafTextRecovery?>(null) }
    var orphanRecoveries by remember(entry?.location?.key) {
        mutableStateOf<List<OrphanSafRecovery>>(emptyList())
    }
    var showOrphanDialog by remember(entry?.location?.key) { mutableStateOf(false) }
    var safReview by remember(entry?.location?.key) { mutableStateOf<SafTextRestoreReview?>(null) }
    var safRestored by remember(entry?.location?.key) { mutableStateOf(false) }
    var backupMenu by remember(entry?.location?.key) { mutableStateOf(false) }
    var errorDetails by remember(entry?.location?.key) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val dirty = isFileTextEditorDirty(
        isNewFile = entry == null,
        name = name,
        text = text,
        originalText = original?.text.orEmpty()
    )
    val normalWritable by produceState(false, entry?.location?.key, parent?.key) {
        value = withContext(Dispatchers.IO) {
            (entry?.location ?: parent)?.let { manager.canWrite(it) } == true
        }
    }
    val writable = if (rootTarget) rootUnlocked && RootWritePolicy.canWrite(requireNotNull(entry?.location?.path)) else normalWritable
    fun finishClose(includeRootReceipt: Boolean) {
        if ((!rootTarget && safRestored) || (includeRootReceipt && rootReceipt?.completed == true)) onSaved() else onClose()
    }
    fun clearSubReviewOverlays() {
        errorDetails = false
        backupMenu = false
        showOrphanDialog = false
        confirmSave = false
        safReview = null
        unlockReview = false
        rollbackSnapshot = null
    }
    val requestCancelClick by rememberUpdatedState<() -> Unit> {
        if (!busy) {
            val cancelled = pendingWindowCloseCancelled
            pendingWindowClose = null; pendingWindowCloseCancelled = null
            cancelled?.invoke()
            if (dirty) {
                clearSubReviewOverlays()
                confirmExit = true
            } else {
                finishClose(includeRootReceipt = true)
            }
        }
    }
    val requestBack by rememberUpdatedState<() -> Unit> {
        when (
            resolveFileTextEditorBackOutcome(
                busy = busy,
                errorDetails = errorDetails,
                backupMenu = backupMenu,
                showOrphanDialog = showOrphanDialog,
                confirmExit = confirmExit,
                confirmSave = confirmSave,
                hasSafReview = safReview != null,
                hasRootReview = unlockReview || rollbackSnapshot != null,
                dirty = dirty
            )
        ) {
            FileTextEditorBackOutcome.IGNORED_BUSY -> Unit
            FileTextEditorBackOutcome.DISMISS_ERROR_DETAILS -> errorDetails = false
            FileTextEditorBackOutcome.DISMISS_BACKUP_MENU -> backupMenu = false
            FileTextEditorBackOutcome.DISMISS_ORPHAN_DIALOG -> showOrphanDialog = false
            FileTextEditorBackOutcome.DISMISS_CONFIRM_EXIT -> {
                val cancelled = pendingWindowCloseCancelled
                pendingWindowClose = null; pendingWindowCloseCancelled = null
                confirmExit = false
                cancelled?.invoke()
            }
            FileTextEditorBackOutcome.DISMISS_CONFIRM_SAVE -> confirmSave = false
            FileTextEditorBackOutcome.DISMISS_SAF_REVIEW -> safReview = null
            FileTextEditorBackOutcome.DISMISS_ROOT_REVIEW -> {
                unlockReview = false
                rollbackSnapshot = null
            }
            FileTextEditorBackOutcome.SHOW_CONFIRM_EXIT -> {
                val cancelled = pendingWindowCloseCancelled
                pendingWindowClose = null; pendingWindowCloseCancelled = null
                cancelled?.invoke()
                clearSubReviewOverlays()
                confirmExit = true
            }
            FileTextEditorBackOutcome.CLOSE_EDITOR -> finishClose(includeRootReceipt = true)
        }
    }
    DisposableEffect(Unit) {
        installBack { requestBack() }
        onDispose { installBack(null) }
    }
    val requestWindowClose by rememberUpdatedState<FileWindowCloseRequest> { allowed, cancelled ->
        if (!busy) {
            if (dirty) {
                // Reviews have not started writing; the window-close decision takes priority.
                clearSubReviewOverlays()
                pendingWindowClose = allowed; pendingWindowCloseCancelled = cancelled; confirmExit = true
            }
            else allowed()
        } else cancelled()
    }
    DisposableEffect(Unit) {
        installWindowClose { allowed, cancelled -> requestWindowClose(allowed, cancelled) }
        onDispose { installWindowClose(null); pendingWindowCloseCancelled?.invoke() }
    }
    LaunchedEffect(entry?.location?.key) {
        withContext(Dispatchers.IO) { RootFileIo.initPersistence(context) }
        busy = entry != null
        error = null
        notice = null
        if (!rootTarget) {
            orphanRecoveries = runCatchingCancellable { manager.listOrphanTextRecoveries() }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "ORPHAN_RECOVERY_LIST_FAIL", err.message.orEmpty().take(80))
                }
                .getOrDefault(emptyList())
        }
        if (entry != null) try {
            safRecovery = manager.pendingTextRecovery(entry)
            val loaded = manager.readText(entry)
            original = loaded
            text = loaded.text
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "无法读取文本" }
        finally { busy = false }
    }
    if (errorDetails && error != null) PanelAlertDialog(onDismissRequest = { errorDetails = false },
        title = { Text("错误详情") },
        text = { Text(requireNotNull(error), Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { errorDetails = false }) { Text("关闭") } })
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (entry == null) "新建文本" else "编辑 ${entry.name}", Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (!confirmSave && !confirmExit) {
                TextButton(onClick = { requestCancelClick() }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("取消") }
                TextButton(onClick = { keyboard?.hide(); focus.clearFocus(); reviewedRootChange = false; confirmSave = true }, enabled = !busy && writable && safRecovery == null && (entry == null || original != null),
                    modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("保存") }
            }
        }
        Text(if (rootTarget) "Root UTF-8 ≤1MiB · ${if (writable) "本文件已解锁，保存须核对差异" else "默认只读；需逐文件探测真实RW能力"}"
            else if (parent?.rootAccess == true) "Root工作目录 · 新建文件root所有，仅此范围操作"
            else "仅 UTF-8 · 最大 1 MiB${if (!writable) " · 只读授权，不能保存" else ""}", style = MaterialTheme.typography.labelSmall)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (safReview != null) {
            val review = requireNotNull(safReview)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text("确认用备份原文覆盖当前文件？本页未保存编辑也将被替换。")
                Text("目标：${review.recovery.targetName}\n${review.recovery.targetKey}\n备份时间：${java.util.Date(review.recovery.createdAt)}")
                Text("备份SHA256：${review.recovery.originalHash}\n当前SHA256：${review.currentHash}\n当前内容（前400字）：\n${review.currentPreview}", style = MaterialTheme.typography.bodySmall)
                Text("确认前会再次核对当前指纹；提供方写入不保证原子性。失败时原文备份继续保留。")
                Row {
                    TextButton(onClick = { safReview = null }, enabled = !busy) { Text("取消") }
                    TextButton(onClick = {
                        busy = true; safReview = null; error = null; notice = null
                        scope.launch {
                            try {
                                manager.restoreTextRecovery(requireNotNull(entry), review, parent)
                                safRestored = true
                                safRecovery = manager.pendingTextRecovery(entry)
                                original = manager.readText(entry); text = requireNotNull(original).text
                                error = null
                                notice = "原文已恢复并读回核对一致"
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "恢复未确认；原文备份保留" }
                            finally { busy = false }
                        }
                    }, enabled = !busy) { Text("确认恢复原文") }
                }
            }
        } else if (unlockReview || rollbackSnapshot != null) {
            val snapshot = rollbackSnapshot ?: rootSnapshot
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(if (rollbackSnapshot != null) "恢复本次原始备份？" else "只解锁此配置文件，不授权整个目录。")
                Text("${snapshot?.path}\n${snapshot?.description}\nSHA256:${snapshot?.hash}", style = MaterialTheme.typography.bodySmall)
                Text("不会remount或改变owner/mode/SELinux。系统服务可能同时改写配置；错误内容可能导致功能异常。数据库、密钥、启动和可执行文件受保护。")
                if (rollbackSnapshot != null) Text("备份：${rootReceipt?.backupPath}\n备份指纹：${rootReceipt?.originalHash}", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { unlockReview = false; rollbackSnapshot = null }, enabled = !busy) { Text("取消") }
                    TextButton(enabled = !busy, onClick = {
                        if (rollbackSnapshot != null) {
                            val current = requireNotNull(rollbackSnapshot); rollbackSnapshot = null; busy = true; error = null; notice = null
                            scope.launch {
                                try {
                                    RootFileIo.rollback(requireNotNull(rootReceipt), current.hash)
                                    val reloaded = manager.readText(requireNotNull(entry))
                                    original = reloaded; text = reloaded.text
                                    rootUnlocked = false; error = null
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { error = e.message ?: "回滚失败；请保留备份" }
                                finally { busy = false }
                            }
                        } else {
                            try { RootFileIo.unlock(requireNotNull(rootSnapshot)); rootUnlocked = true; unlockReview = false }
                            catch (e: Exception) { unlockReview = false; error = e.message ?: "解锁会话已失效" }
                        }
                    }) { Text(if (rollbackSnapshot != null) "确认回滚" else "确认逐文件解锁") }
                }
            }
        } else if (confirmSave || confirmExit) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(if (confirmExit) "放弃尚未保存的文本更改？" else if (entry == null) "创建 $name？同名不会覆盖。" else "以 UTF-8 覆盖 ${entry.name} 的全部内容？文件在外部变动时会拒绝保存。")
                if (rootTarget && !confirmExit) {
                    Text("${rootSnapshot?.path}\n${rootSnapshot?.description}\n原SHA256:${original?.fingerprint}\n将保留原inode属性并创建Root私有原始备份；写后核对内容与元数据。超时/断电不能保证自动回滚，需核对备份。", style = MaterialTheme.typography.bodySmall)
                    Text(rootTextDifference(original?.text.orEmpty(), text), style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.example.globalminusone.ui.shared.GmoCheckbox(reviewedRootChange, { reviewedRootChange = it })
                        Text("我已核对目标与差异，确认本次写入", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val cancelled = pendingWindowCloseCancelled
                        pendingWindowClose = null; pendingWindowCloseCancelled = null; confirmSave = false; confirmExit = false
                        cancelled?.invoke()
                    }, enabled = !busy) { Text("继续编辑") }
                    val onConfirmAction: () -> Unit = {
                        if (confirmExit) {
                            val closeWindow = pendingWindowClose
                            pendingWindowClose = null; pendingWindowCloseCancelled = null; confirmExit = false
                            if (closeWindow != null) closeWindow() else finishClose(includeRootReceipt = false)
                        }
                        else {
                            confirmSave = false; busy = true; error = null; notice = null
                            scope.launch {
                                try {
                                    if (entry == null) manager.createText(requireNotNull(parent), name.trim(), text)
                                    else {
                                        if (rootTarget) RootFileIo.approveText(entry.location, requireNotNull(original).fingerprint, text)
                                        manager.saveText(entry, requireNotNull(original).fingerprint, text, parent)
                                    }
                                    if (rootTarget) {
                                        original = EditableFileText(text, textFingerprint(editableTextBytes(text)))
                                        rootUnlocked = false
                                    }
                                    onSaved()
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) {
                                    error = e.message ?: "保存失败"
                                    if (!rootTarget && entry != null) try {
                                        safRecovery = manager.pendingTextRecovery(entry)
                                        orphanRecoveries = manager.listOrphanTextRecoveries()
                                    }
                                    catch (cancel: CancellationException) { throw cancel }
                                    catch (lookup: Exception) { error += "；备份记录读取失败：${lookup.message}" }
                                }
                                finally { busy = false }
                            }
                        }
                    }
                    if (confirmExit) {
                        GmoDestructivePill(label = "放弃更改", enabled = !busy, onClick = onConfirmAction, colors = gmo)
                    } else {
                        TextButton(
                            onClick = onConfirmAction,
                            enabled = !busy && (!rootTarget || reviewedRootChange),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("确认保存", color = gmo.accentText)
                        }
                    }
                }
            }
        } else {
            if (entry == null) com.example.globalminusone.ui.shared.GmoTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("文件名") },
                singleLine = true,
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                colors = gmo,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "文件名" },
                enabled = !busy
            )
            notice?.let {
                Text(
                    text = it,
                    modifier = Modifier.fillMaxWidth().clickable { notice = null },
                    color = gmo.accentText,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            error?.let {
                Text(it, Modifier.fillMaxWidth().clickable { errorDetails = true }
                    .semantics { contentDescription = "查看完整错误详情" }, color = gmo.destructive,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            safRecovery?.let { backup ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("有未完成原文备份", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { backupMenu = true }, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("备份 ▾") }
                }
            }
            if (!rootTarget && orphanRecoveries.isNotEmpty()) {
                OrphanSafRecoveryBanner(orphanRecoveries.size, !busy) {
                    orphanActionError = null
                    showOrphanDialog = true
                }
            }
            if (rootTarget && !writable && original != null && !busy) TextButton(onClick = {
                busy = true; error = null; notice = null
                scope.launch {
                    try {
                        val snapshot = RootFileIo.inspectForEditing(requireNotNull(entry).location)
                        val baseline = requireNotNull(original)
                        rootSnapshot = snapshot
                        check(snapshot.hash == baseline.fingerprint) { "文件已变化，请退出并重新打开" }
                        unlockReview = true
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "不能解锁此文件" }
                    finally { busy = false }
                }
            }) { Text("探测并解锁此配置文件") }
            rootReceipt?.let { receipt ->
                var confirmDismissReceipt by remember(receipt.backupPath) { mutableStateOf(false) }
                Text("${receipt.status}\n原始备份：${receipt.backupPath}", style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row {
                    TextButton(
                        onClick = {
                            when (resolveFileTextEditorCompleteAction(busy, dirty, receipt.completed)) {
                                FileTextEditorCompleteAction.IGNORED_BUSY -> Unit
                                FileTextEditorCompleteAction.SHOW_CONFIRM_EXIT -> requestCancelClick()
                                FileTextEditorCompleteAction.FINISH_SAVED -> onSaved()
                                FileTextEditorCompleteAction.FINISH_CLOSE -> onClose()
                            }
                        },
                        enabled = !busy
                    ) { Text("完成") }
                    TextButton(onClick = {
                        busy = true
                        scope.launch {
                            try { rollbackSnapshot = RootFileIo.inspectForEditing(requireNotNull(entry).location) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "不能准备回滚" }
                            finally { busy = false }
                        }
                    }, enabled = !busy) { Text("核对并回滚") }
                    TextButton(
                        onClick = { confirmDismissReceipt = true },
                        enabled = !busy
                    ) { Text("清除记录") }
                }
                if (confirmDismissReceipt) {
                    PanelConfirmDialog(
                        spec = GmoConfirmSpec(
                            title = "清除 Root 备份恢复记录？",
                            message = "清除后将不再提供当前文件的一键回滚入口（备份路径：${receipt.backupPath}）。",
                            confirmLabel = "确认清除",
                            destructive = true,
                            onConfirm = {
                                if (busy) return@GmoConfirmSpec
                                busy = true
                                scope.launch {
                                    try {
                                        runCatchingCancellable {
                                            withContext(Dispatchers.IO) { RootFileIo.dismissRecoveryRecord(receipt) }
                                        }.onFailure { err ->
                                            AppRuntimeLogStore.warn(
                                                RuntimeLogCategory.FILE,
                                                "ROOT_RECEIPT_DISMISS_FAIL",
                                                err.message.orEmpty().take(80)
                                            )
                                            error = err.message ?: "清除恢复记录失败"
                                        }
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        ),
                        busy = busy,
                        onDismiss = { confirmDismissReceipt = false }
                    )
                }
            }
            com.example.globalminusone.ui.shared.GmoTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .ownPanelScrollGestures(true).semantics { contentDescription = "UTF-8 正文" },
                minLines = 2,
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                colors = gmo,
                enabled = !busy && (entry == null || original != null),
                readOnly = !writable,
                label = { Text("UTF-8 正文") }
            )
        }
        }
        val activeBackup = safRecovery
        if (backupMenu && activeBackup != null) {
            FileWorkspaceActionSheet(
                title = "原文备份操作",
                actions = listOf(
                    FileWorkspaceAction("分享原文备份", com.example.globalminusone.ui.AppIcons.Share, enabled = !busy) {
                        backupMenu = false; busy = true; keyboard?.hide(); focus.clearFocus()
                        scope.launch {
                            try { manager.shareTextRecovery(requireNotNull(entry), activeBackup) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "无法分享备份" }
                            finally { busy = false }
                        }
                    },
                    FileWorkspaceAction("核对并恢复原文", com.example.globalminusone.ui.AppIcons.RestartAlt, enabled = !busy && writable) {
                        backupMenu = false; busy = true; keyboard?.hide(); focus.clearFocus()
                        scope.launch {
                            try { safReview = manager.reviewTextRecovery(requireNotNull(entry), activeBackup) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "无法核对当前文件；备份仍保留" }
                            finally { busy = false }
                        }
                    }
                ),
                onDismiss = { backupMenu = false }
            )
        }
        if (showOrphanDialog && orphanRecoveries.isNotEmpty()) {
            OrphanSafRecoveryDialog(
                orphans = orphanRecoveries,
                busy = busy,
                errorMessage = orphanActionError,
                onDismiss = {
                    if (!busy) {
                        orphanActionError = null
                        showOrphanDialog = false
                    }
                },
                onShare = { orphan ->
                    if (busy) return@OrphanSafRecoveryDialog
                    busy = true
                    orphanActionError = null
                    keyboard?.hide(); focus.clearFocus()
                    scope.launch {
                        try {
                            runCatchingCancellable { manager.shareOrphanTextRecovery(orphan) }
                                .onFailure { err ->
                                    AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "ORPHAN_RECOVERY_SHARE_FAIL", err.message.orEmpty().take(80))
                                    val msg = err.message ?: "无法分享"
                                    error = msg
                                    orphanActionError = msg
                                }
                        } finally {
                            busy = false
                        }
                    }
                },
                onDismissOrphan = { orphan ->
                    if (busy) return@OrphanSafRecoveryDialog
                    busy = true
                    orphanActionError = null
                    scope.launch {
                        try {
                            runCatchingCancellable {
                                manager.dismissOrphanTextRecovery(orphan)
                                orphanRecoveries = manager.listOrphanTextRecoveries()
                                if (orphanRecoveries.isEmpty()) showOrphanDialog = false
                            }.onFailure { err ->
                                AppRuntimeLogStore.warn(
                                    RuntimeLogCategory.FILE,
                                    "ORPHAN_RECOVERY_DISMISS_FAIL",
                                    err.message.orEmpty().take(80)
                                )
                                val msg = err.message ?: "清理未关联备份失败"
                                error = msg
                                orphanActionError = msg
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun OrphanSafRecoveryBanner(count: Int, enabled: Boolean, onManage: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "有 $count 份未关联原文备份（元数据缺失/损坏）",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        TextButton(
            onClick = onManage,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
        ) { Text("管理 ▾") }
    }
}

@Composable
private fun OrphanSafRecoveryDialog(
    orphans: List<OrphanSafRecovery>,
    busy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onShare: (OrphanSafRecovery) -> Unit,
    onDismissOrphan: (OrphanSafRecovery) -> Unit
) {
    val gmo = GmoTheme.colors
    var pendingDeleteOrphan by remember(orphans) { mutableStateOf<OrphanSafRecovery?>(null) }
    val confirmTarget = pendingDeleteOrphan
    if (confirmTarget != null) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "清理未关联原文备份？",
                message = "确定要永久清理「${confirmTarget.fileName}」（${confirmTarget.sizeBytes} B）的恢复记录吗？清理前建议先「分享取回」。",
                confirmLabel = "确认清理",
                destructive = true,
                instanceKey = confirmTarget.fileName,
                onConfirm = { onDismissOrphan(confirmTarget) }
            ),
            busy = busy,
            onDismiss = { if (!busy) pendingDeleteOrphan = null }
        )
        return
    }
    PanelAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        dismissOnClickOutside = !busy,
        title = { Text("未关联原文备份 (${orphans.size})") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("不会自动覆盖原文件；可导出分享取回，或确认后清理配额。", style = MaterialTheme.typography.bodySmall)
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = gmo.destructive,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                orphans.forEach { orphan ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${orphan.fileName} (${orphan.sizeBytes} B)", style = MaterialTheme.typography.labelMedium)
                        Text(orphan.reason, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onShare(orphan) }, enabled = !busy) { Text("分享取回") }
                            TextButton(onClick = { pendingDeleteOrphan = orphan }, enabled = !busy) { Text("清理记录") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") } }
    )
}
