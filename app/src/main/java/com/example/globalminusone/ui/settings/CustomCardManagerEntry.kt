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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.ui.panel.customcard.CustomCardSettingsGuideDialog
import com.example.globalminusone.ui.panel.customcard.installBuiltInTemplates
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
    var showManagerDialog by mutableStateOf(false)
    var showPasteDialog by mutableStateOf(false)
    var showGuideDialog by mutableStateOf(false)
    var pendingDeleteId by mutableStateOf<String?>(null)
}

@Composable
internal fun CustomCardSettingsEntry(
    modifier: Modifier = Modifier,
    autoLaunchImportToken: Long = 0L
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val revision by CustomCardStoreRegistry.revision.collectAsState()
    val cards = remember(revision) { store.listInstalled() }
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

    LaunchedEffect(autoLaunchImportToken) {
        if (autoLaunchImportToken > lastConsumedImportToken) {
            lastConsumedImportToken = autoLaunchImportToken
            openPicker.launch(arrayOf("*/*"))
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Text(
                "已安装 ${cards.size} 张（启用 ${cards.count { it.meta.enabled }} 张），支持导入 `.gmocard.json` / `.html` / `.gmocard.zip` 或直接粘贴代码。",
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
        OutlinedButton(enabled = !busy, onClick = onPasteCodeClick) { Text("粘贴代码") }
        OutlinedButton(onClick = onManageClick) { Text("管理 ($cardCount)") }
        OutlinedButton(onClick = onGuideClick) { Text("开发指南") }
    }
}

@Composable
private fun CustomCardEntryDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    uiState: CustomCardManagerUiState
) {
    val scope = rememberCoroutineScope()
    uiState.pendingStage?.let { staged ->
        CustomCardImportReviewDialog(
            staged = staged,
            confirmEnabled = !uiState.busy,
            onConfirm = {
                if (uiState.busy) return@CustomCardImportReviewDialog
                uiState.busy = true
                uiState.pendingStage = null
                scope.launch {
                    withContext(Dispatchers.IO) { store.commitImport(staged) }
                        .onSuccess { rec -> uiState.statusMessage = "已安装「${rec.manifest.name}」(${rec.manifest.id})" }
                        .onFailure { err -> uiState.statusMessage = "安装失败：${err.message}" }
                    uiState.busy = false
                }
            },
            onDismiss = { uiState.pendingStage = null }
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
    val scope = rememberCoroutineScope()
    if (uiState.showPasteDialog) {
        CustomCardPasteImportDialog(
            busy = uiState.busy,
            onInspectCode = { rawText, hint ->
                if (uiState.busy) return@CustomCardPasteImportDialog
                uiState.busy = true
                uiState.showPasteDialog = false
                scope.launch {
                    withContext(Dispatchers.IO) { store.inspectPackage(rawText.toByteArray(Charsets.UTF_8), hint) }
                        .onSuccess { uiState.pendingStage = it; uiState.statusMessage = null }
                        .onFailure { uiState.statusMessage = "代码检查失败：${it.message ?: "格式有误"}" }
                    uiState.busy = false
                }
            },
            onDismiss = { uiState.showPasteDialog = false }
        )
    }
    if (uiState.showGuideDialog) {
        CustomCardSettingsGuideDialog(
            onInstallSamples = { uiState.statusMessage = "已安装 ${installBuiltInTemplates(store)} 个官方示例卡片" },
            onDismiss = { uiState.showGuideDialog = false }
        )
    }
    if (uiState.showManagerDialog) {
        CustomCardManagerDialog(
            cards = cards,
            onToggle = { id, enabled -> store.setEnabled(id, enabled) },
            onRequestDelete = { uiState.pendingDeleteId = it },
            onInstallSamples = { uiState.statusMessage = "已安装 ${installBuiltInTemplates(store)} 个官方示例卡片" },
            onDismiss = { uiState.showManagerDialog = false }
        )
    }
    uiState.pendingDeleteId?.let { cardId ->
        AlertDialog(
            onDismissRequest = { uiState.pendingDeleteId = null },
            title = { Text("删除自定义卡片") },
            text = { Text("确认卸载卡片 `$cardId` 及其私有存储数据？面板中引用它的组件将显示占位提示。") },
            confirmButton = {
                Button(onClick = {
                    store.deleteCard(cardId)
                    uiState.pendingDeleteId = null
                    uiState.statusMessage = "已删除卡片 $cardId"
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { uiState.pendingDeleteId = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun CustomCardImportReviewDialog(
    staged: StagedCustomCardPackage,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val m = staged.manifest
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("审查自定义卡片权限") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
            ) {
                CustomCardReviewMeta(m)
                CustomCardReviewPermissions(m)
            }
        },
        confirmButton = { Button(enabled = confirmEnabled, onClick = onConfirm) { Text("确认导入") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun CustomCardReviewMeta(manifest: CustomCardManifest) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${manifest.name} · v${manifest.version}", fontWeight = FontWeight.SemiBold)
        val authorSuffix = if (manifest.author.isNotBlank()) "\n作者: ${manifest.author}" else ""
        Text(
            "ID: ${manifest.id}\n运行时: ${manifest.runtime.label}$authorSuffix",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (manifest.description.isNotBlank()) {
            Text(manifest.description, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CustomCardReviewPermissions(manifest: CustomCardManifest) {
    val perms = manifest.parsedPermissions()
    val domains = manifest.normalizedDomains()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("申请权限：", style = MaterialTheme.typography.labelLarge)
        if (perms.isEmpty()) {
            Text("• 无特殊宿主权限（纯本地静态渲染）", style = MaterialTheme.typography.bodySmall)
        } else {
            perms.forEach { perm ->
                val color = if (perm.sensitive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Text("• [${perm.key}] ${perm.label}：${perm.description}", style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
        if (CustomCardPermission.NETWORK in perms || domains.isNotEmpty()) {
            Text("允许访问的 HTTPS 域名白名单：", style = MaterialTheme.typography.labelLarge)
            domains.forEach { domain -> Text("• $domain", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun CustomCardManagerDialog(
    cards: List<CustomCardInstallRecord>,
    onToggle: (String, Boolean) -> Unit,
    onRequestDelete: (String) -> Unit,
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit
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
                        cards.forEach { rec -> InstalledCardManageRow(rec, onToggle, onRequestDelete) }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onInstallSamples) { Text("安装官方示例") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onDismiss) { Text("完成") }
                }
            }
        }
    }
}

@Composable
private fun InstalledCardManageRow(
    rec: CustomCardInstallRecord,
    onToggle: (String, Boolean) -> Unit,
    onRequestDelete: (String) -> Unit
) {
    val tag = if (rec.manifest.runtime == CustomCardRuntime.WEBVIEW) "HTML/JS" else "JSON"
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
                Switch(checked = rec.meta.enabled, onCheckedChange = { checked -> onToggle(rec.manifest.id, checked) })
            }
            if (rec.meta.lastError.isNotBlank()) {
                Text(
                    text = "最近异常：${rec.meta.lastError}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onRequestDelete(rec.manifest.id) }) {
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
