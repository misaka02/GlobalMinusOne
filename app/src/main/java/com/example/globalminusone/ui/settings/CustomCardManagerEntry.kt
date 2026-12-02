package com.example.globalminusone.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.panel.customcard.installBuiltInTemplates
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CustomCardSettingsEntry() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val revision by CustomCardStoreRegistry.revision.collectAsState()
    val cards = remember(revision) { store.listInstalled() }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pendingStage by remember { mutableStateOf<StagedCustomCardPackage?>(null) }
    var showManagerDialog by remember { mutableStateOf(false) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            inspectSelectedCardUri(context, uri, store)
                .onSuccess { pendingStage = it; statusMessage = null }
                .onFailure { statusMessage = "导入检查失败：${it.message ?: "未知格式错误"}" }
            busy = false
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("自定义卡片（扩展接口）", style = MaterialTheme.typography.titleMedium)
        Text(
            "已安装 ${cards.size} 张（启用 ${cards.count { it.meta.enabled }} 张），支持导入 `.gmocard.json` / `.gmocard.zip`，权限与数据与主配置隔离。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        CustomCardEntryButtons(
            busy = busy, cardCount = cards.size,
            onImportClick = { openPicker.launch(arrayOf("*/*")) },
            onManageClick = { showManagerDialog = true },
            onCopyPromptClick = { copyTextWithToast(context, "custom_card_sdk_prompt", AI_CARD_AUTHORING_PROMPT, "已复制 AI 写卡规范提示词") }
        )
        statusMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }

    CustomCardEntryDialogs(
        store, cards, pendingStage, showManagerDialog, pendingDeleteId, busy,
        { pendingStage = null }, { showManagerDialog = false }, { pendingDeleteId = it }, { pendingDeleteId = null },
        { msg -> statusMessage = msg },
        onConfirmInstall = { staged ->
            if (busy) return@CustomCardEntryDialogs
            busy = true
            pendingStage = null
            scope.launch {
                val res = withContext(Dispatchers.IO) { store.commitImport(staged) }
                res.onSuccess { rec -> statusMessage = "已安装「${rec.manifest.name}」(${rec.manifest.id})" }
                    .onFailure { err -> statusMessage = "安装失败：${err.message}" }
                busy = false
            }
        }
    )
}

@Composable
private fun CustomCardEntryButtons(
    busy: Boolean,
    cardCount: Int,
    onImportClick: () -> Unit,
    onManageClick: () -> Unit,
    onCopyPromptClick: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(enabled = !busy, onClick = onImportClick) { Text("导入卡片") }
        OutlinedButton(onClick = onManageClick) { Text("管理 ($cardCount)") }
        OutlinedButton(onClick = onCopyPromptClick) { Text("AI 规范") }
    }
}

@Composable
private fun CustomCardEntryDialogs(
    store: CustomCardPackageStore,
    cards: List<CustomCardInstallRecord>,
    pendingStage: StagedCustomCardPackage?,
    showManagerDialog: Boolean,
    pendingDeleteId: String?,
    busy: Boolean,
    onClearPendingStage: () -> Unit,
    onCloseManager: () -> Unit,
    onRequestDelete: (String) -> Unit,
    onClearDelete: () -> Unit,
    onStatus: (String) -> Unit,
    onConfirmInstall: (StagedCustomCardPackage) -> Unit
) {
    pendingStage?.let { staged ->
        CustomCardImportReviewDialog(
            staged = staged,
            confirmEnabled = !busy,
            onConfirm = { onConfirmInstall(staged) },
            onDismiss = onClearPendingStage
        )
    }

    if (showManagerDialog) {
        CustomCardManagerDialog(
            cards = cards,
            onToggle = { id, enabled -> store.setEnabled(id, enabled) },
            onRequestDelete = onRequestDelete,
            onInstallSamples = { onStatus("已安装 ${installBuiltInTemplates(store)} 个官方示例卡片") },
            onDismiss = onCloseManager
        )
    }

    pendingDeleteId?.let { cardId ->
        AlertDialog(
            onDismissRequest = onClearDelete,
            title = { Text("删除自定义卡片") },
            text = { Text("确认卸载卡片 `$cardId` 及其私有存储数据？面板中引用它的组件将显示占位提示。") },
            confirmButton = {
                Button(onClick = {
                    store.deleteCard(cardId)
                    onClearDelete()
                    onStatus("已删除卡片 $cardId")
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = onClearDelete) { Text("取消") } }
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
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(rec.manifest.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

private val AI_CARD_AUTHORING_PROMPT = """
请帮我编写一个可导入 GlobalMinusOne（全局负一屏）的自定义卡片 `.gmocard.json`，严格遵守 schemaVersion = 1：
1. 顶层结构：{"manifest": {...}, "spec": {...}}
2. manifest 必填：id（仅小写字母/数字/._-，2..64位）、name、version、runtime="DECLARATIVE"、entry="card.json"、defaultW(4..32)、defaultH(4..48)、minRefreshSec、permissions（仅可从 system.metrics, clipboard.read, clipboard.write, stash.write, open.uri, network, storage 中选）、allowedDomains（若用 network 则必须填精确 HTTPS 域名数组，禁止 * 或 IP）、propsSchema。
3. spec 字段：refreshSec、可选 dataSource({"url":"https://...","method":"GET","headers":{},"timeoutSec":8})、body（组件节点数组）、可选 expandedBody（弹出大窗扩展节点）。
4. 支持节点 type：column / row / text / metric / progress / badge / button / divider / list；占位符 {{props.*}} / {{storage.*}} / {{host.*}} / {{data.*}} / {{item.*}}；button.action 支持 refresh / expand_pod / toast / copy / stash / open_uri / storage_set / storage_inc / clipboard_to_storage。
只输出纯 JSON，不要多余解释。
""".trimIndent()
