package com.example.globalminusone.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.ui.panel.customcard.CustomCardSettingsGuideDialog
import com.example.globalminusone.ui.panel.customcard.installBuiltInTemplates
import com.example.globalminusone.ui.panel.customcard.stageLoadedCardForPreview
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
private class CustomCardManagerUiState {
    var busy by mutableStateOf(false)
    var statusMessage by mutableStateOf<String?>(null)
    var pendingStage by mutableStateOf<StagedCustomCardPackage?>(null)
    var previewInstalled by mutableStateOf<StagedCustomCardPackage?>(null)
    var showManagerDialog by mutableStateOf(false)
    var showPasteDialog by mutableStateOf(false)
    var showGuideDialog by mutableStateOf(false)
    var permissionCardId by mutableStateOf<String?>(null)
    var pendingDeleteId by mutableStateOf<String?>(null)
}

@Composable
internal fun CustomCardSettingsEntry(
    modifier: Modifier = Modifier,
    autoLaunchImportToken: Long = 0L,
    onConsumeAutoLaunchImport: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val revision by CustomCardStoreRegistry.revision.collectAsState()
    val errorRevision by CustomCardStoreRegistry.errorRevision.collectAsState()
    val cards by produceState<List<CustomCardInstallRecord>>(emptyList(), revision, errorRevision) {
        value = withContext(Dispatchers.IO) { store.listInstalled() }
    }
    val uiState = remember { CustomCardManagerUiState() }
    var lastConsumedImportToken by rememberSaveable { mutableLongStateOf(0L) }

    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || uiState.busy) return@rememberLauncherForActivityResult
        uiState.busy = true
        scope.launch {
            inspectSelectedCardUri(context, uri, store)
                .onSuccess { uiState.pendingStage = it; uiState.statusMessage = null }
                .onFailure { uiState.statusMessage = "导入检查失败：${it.message ?: "未知格式错误"}" }
            uiState.busy = false
        }
    }

    val latestConsumeImport by rememberUpdatedState(onConsumeAutoLaunchImport)
    LaunchedEffect(autoLaunchImportToken) {
        if (autoLaunchImportToken == 0L) {
            lastConsumedImportToken = 0L
            return@LaunchedEffect
        }
        if (autoLaunchImportToken > lastConsumedImportToken) {
            lastConsumedImportToken = autoLaunchImportToken
            latestConsumeImport()
            openPicker.launch(arrayOf("*/*"))
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Text(
                "已安装 ${cards.size} 张（启用 ${cards.count { it.meta.enabled }} 张），导入或粘贴代码时可直接实时预览与排错。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CustomCardEntryButtons(
                busy = uiState.busy,
                cardCount = cards.size,
                onImportFileClick = { openPicker.launch(arrayOf("*/*")) },
                onPasteCodeClick = { uiState.showPasteDialog = true },
                onManageClick = { uiState.showManagerDialog = true },
                onGuideClick = { uiState.showGuideDialog = true }
            )
            uiState.statusMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        CustomCardEntryDialogs(store = store, cards = cards, uiState = uiState)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun CustomCardEntryButtons(
    busy: Boolean,
    cardCount: Int,
    onImportFileClick: () -> Unit,
    onPasteCodeClick: () -> Unit,
    onManageClick: () -> Unit,
    onGuideClick: () -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilledTonalButton(enabled = !busy, onClick = onImportFileClick) { Text("导入文件") }
        OutlinedButton(enabled = !busy, onClick = onPasteCodeClick) { Text("粘贴并预览") }
        OutlinedButton(onClick = onManageClick) { Text("管理 ($cardCount)") }
        OutlinedButton(onClick = onGuideClick) { Text("指南/提示词") }
    }
}

@Composable
private fun CustomCardEntryDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState
) {
    val scope = rememberCoroutineScope()
    fun commitStaged(staged: StagedCustomCardPackage) {
        if (uiState.busy) return
        uiState.busy = true
        uiState.pendingStage = null
        uiState.showPasteDialog = false
        scope.launch {
            withContext(Dispatchers.IO) { store.commitImport(staged) }
                .onSuccess { rec -> uiState.statusMessage = "已安装「${rec.manifest.name}」(${rec.manifest.id})" }
                .onFailure { err -> uiState.statusMessage = "安装失败：${err.message}" }
            uiState.busy = false
        }
    }
    uiState.pendingStage?.let { staged ->
        CustomCardImportStudioDialog(
            store = store,
            confirmLabel = "确认导入",
            initialStaged = staged,
            onConfirm = ::commitStaged,
            onDismiss = { uiState.pendingStage = null }
        )
    }
    if (uiState.showPasteDialog) {
        CustomCardImportStudioDialog(
            store = store,
            confirmLabel = "确认导入",
            onConfirm = ::commitStaged,
            onDismiss = { uiState.showPasteDialog = false }
        )
    }
    CustomCardSecondaryDialogs(store = store, cards = cards, uiState = uiState)
}

@Composable
private fun CustomCardSecondaryDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun runGuarded(block: suspend () -> Unit) {
        if (uiState.busy) return
        uiState.busy = true
        scope.launch { try { block() } finally { uiState.busy = false } }
    }
    fun installSamples() = runGuarded {
        val count = withContext(Dispatchers.IO) { installBuiltInTemplates(store) }
        uiState.statusMessage = "已安装 $count 个官方示例卡片"
    }
    if (uiState.showGuideDialog) {
        CustomCardSettingsGuideDialog(
            onInstallSamples = ::installSamples,
            onDismiss = { uiState.showGuideDialog = false },
            busy = uiState.busy
        )
    }
    if (uiState.showManagerDialog) {
        CustomCardManagerDialog(
            cards = cards, busy = uiState.busy,
            onToggle = { id, en -> runGuarded { withContext(Dispatchers.IO) { store.setEnabled(id, en) } } },
            onOpenPermissions = { uiState.permissionCardId = it },
            onPreview = { id ->
                runGuarded {
                    uiState.previewInstalled = withContext(Dispatchers.IO) { store.loadCard(id) }
                        ?.let(::stageLoadedCardForPreview)
                }
            },
            onShare = { rec ->
                runGuarded {
                    exportAndShareCustomCardZip(context, store, rec)
                        .onSuccess { uiState.statusMessage = "已导出干净卡片包「${rec.manifest.name}」（不含私有存储数据）" }
                        .onFailure { uiState.statusMessage = "分享失败：${it.message ?: "导出异常"}" }
                }
            },
            onRequestDelete = { uiState.pendingDeleteId = it },
            onInstallSamples = ::installSamples,
            onDismiss = { uiState.showManagerDialog = false }
        )
    }
    CustomCardCardItemSubDialogs(store = store, cards = cards, uiState = uiState, runGuarded = ::runGuarded)
}

@NonRestartableComposable
@Composable
private fun CustomCardCardItemSubDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState,
    runGuarded: (suspend () -> Unit) -> Unit
) {
    uiState.permissionCardId?.let { cardId ->
        val record = cards.firstOrNull { it.manifest.id == cardId }
        if (record == null) {
            uiState.permissionCardId = null
        } else {
            CustomCardPermissionsDialog(
                record = record, busy = uiState.busy,
                onTogglePermission = { key, rev ->
                    runGuarded { withContext(Dispatchers.IO) { store.setPermissionRevoked(cardId, key, rev) } }
                },
                onDismiss = { uiState.permissionCardId = null }
            )
        }
    }
    uiState.previewInstalled?.let { staged ->
        CustomCardInstalledPreviewDialog(staged = staged, onDismiss = { uiState.previewInstalled = null })
    }
    uiState.pendingDeleteId?.let { cardId ->
        CustomCardDeleteConfirmDialog(
            cardId = cardId, busy = uiState.busy,
            onConfirm = {
                runGuarded {
                    withContext(Dispatchers.IO) { store.deleteCard(cardId) }
                    uiState.pendingDeleteId = null
                    uiState.statusMessage = "已删除卡片 $cardId"
                }
            },
            onDismiss = { uiState.pendingDeleteId = null }
        )
    }
}

@NonRestartableComposable
@Composable
private fun CustomCardDeleteConfirmDialog(
    cardId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除自定义卡片") },
        text = { Text("确认卸载卡片 `$cardId` 及其私有存储数据？面板中引用它的组件将显示占位提示。") },
        confirmButton = { Button(enabled = !busy, onClick = onConfirm) { Text("删除") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun CustomCardManagerDialog(
    cards: List<CustomCardInstallRecord>,
    onToggle: (String, Boolean) -> Unit,
    onOpenPermissions: (String) -> Unit,
    onPreview: (String) -> Unit,
    onShare: (CustomCardInstallRecord) -> Unit,
    onRequestDelete: (String) -> Unit,
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("已安装自定义卡片", style = MaterialTheme.typography.titleMedium)
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                ) {
                    if (cards.isEmpty()) {
                        Text("暂无已安装的自定义卡片。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        cards.forEach { rec ->
                            InstalledCardManageRow(rec, onToggle, onOpenPermissions, onPreview, onShare, onRequestDelete, busy)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = !busy, onClick = onInstallSamples) { Text("安装官方示例") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onDismiss) { Text("完成") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun InstalledCardManageRow(
    rec: CustomCardInstallRecord,
    onToggle: (String, Boolean) -> Unit,
    onOpenPermissions: (String) -> Unit,
    onPreview: (String) -> Unit,
    onShare: (CustomCardInstallRecord) -> Unit,
    onRequestDelete: (String) -> Unit,
    busy: Boolean = false
) {
    val tag = if (rec.manifest.runtime == CustomCardRuntime.WEBVIEW) "HTML/JS" else "JSON"
    val totalPerms = rec.manifest.parsedPermissions().size
    val activePerms = rec.effectivePermissions().size
    val permLabel = if (totalPerms == 0) "权限(无)" else "权限($activePerms/$totalPerms)"
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${rec.manifest.name} [$tag]",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${rec.manifest.id} · v${rec.manifest.version}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = rec.meta.enabled, enabled = !busy, onCheckedChange = { checked -> onToggle(rec.manifest.id, checked) })
            }
            val displayError = com.example.globalminusone.data.diagnostics.AgentLogRedactor.redact(rec.meta.lastError, maxChars = 240)
            if (displayError.isNotBlank()) {
                Text(
                    text = "最近异常：$displayError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TextButton(enabled = !busy, onClick = { onOpenPermissions(rec.manifest.id) }) { Text(permLabel) }
                TextButton(enabled = !busy, onClick = { onPreview(rec.manifest.id) }) { Text("预览") }
                TextButton(enabled = !busy, onClick = { onShare(rec) }) { Text("分享") }
                TextButton(enabled = !busy, onClick = { onRequestDelete(rec.manifest.id) }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private suspend fun inspectSelectedCardUri(
    context: Context,
    uri: Uri,
    store: CustomCardPackageStore
): Result<StagedCustomCardPackage> = withContext(Dispatchers.IO) {
    val fileName = queryDisplayName(context, uri)
    val bytesResult = readBoundedPackageBytes(context, uri)
    val bytes = bytesResult.getOrElse { return@withContext Result.failure(it) }
    store.inspectPackage(bytes, fileName)
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: "custom_card.gmocard.json"
}

private fun readBoundedPackageBytes(context: Context, uri: Uri): Result<ByteArray> = runCatching {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IOException("无法读取所选卡片文件")
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    input.use { stream ->
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            require(total <= CustomCardPackageStore.MAX_PACKAGE_BYTES) { "卡片包体积超过 5 MB 上限" }
            out.write(buffer, 0, read)
        }
    }
    out.toByteArray()
}
