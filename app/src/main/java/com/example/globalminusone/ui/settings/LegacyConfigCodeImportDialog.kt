package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Legacy codes remain supported, with the same validation/recovery transaction as file restores. */
@Composable
internal fun LegacyConfigCodeImportDialog(repository: MinusOneRepository, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(repository) { NativeBackupStore(context, repository) }
    val (editMode, layoutLocked, pageCount) = repository.collectStateSlice {
        Triple(it.editMode, it.advancedConfig.layoutLocked, it.pages.size)
    }.value
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<DecodedNativeBackup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var complete by remember { mutableStateOf(false) }
    WorkspaceDialogFrame(
        title = if (complete) "配置码已恢复" else if (pending == null) "导入配置码" else "确认替换当前配置",
        subtitle = if (pending == null && !complete) "粘贴旧版 JSON 配置码，校验后再确认替换" else "",
        onDismiss = { if (!busy) onDismiss() },
        dismissOnClickOutside = !busy,
        confirmButton = {
            val canProceed = complete ||
                (!layoutLocked && !editMode && (pending != null || code.isNotBlank()))
            FilledTonalButton(
                enabled = !busy && canProceed,
                onClick = {
                    if (complete) onDismiss() else scope.launch {
                        busy = true; error = null
                        try {
                            if (pending == null) pending = withContext(Dispatchers.IO) {
                                code.trim().byteInputStream(Charsets.UTF_8).use(store::preview)
                            } else {
                                withContext(Dispatchers.IO) { store.restore(pending!!) }
                                complete = true
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = failure.message ?: "恢复未完成，请检查恢复前备份" }
                        finally { busy = false }
                    }
                }
            ) { Text(if (busy) "正在处理…" else if (complete) "完成" else if (pending == null) "检查配置" else "确认替换") }
        },
        dismissButton = {
            if (!complete) TextButton(enabled = !busy, onClick = { if (pending != null) pending = null else onDismiss() }) {
                Text(if (pending == null) "取消" else "返回修改")
            }
        }
    ) {
        LegacyConfigCodeDialogBody(
            complete = complete, pending = pending, code = code, busy = busy,
            pageCount = pageCount, blocked = layoutLocked || editMode, error = error,
            onCodeChange = { code = it; error = null }
        )
    }
}

@Composable
private fun LegacyConfigCodeDialogBody(
    complete: Boolean,
    pending: DecodedNativeBackup?,
    code: String,
    busy: Boolean,
    pageCount: Int,
    blocked: Boolean,
    error: String?,
    onCodeChange: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (complete) {
            Text("配置已保存。恢复前的配置和图片已留存，可在本页“另存恢复前备份”导出。浏览器书签、历史及偏好保留。")
        } else if (pending == null) {
            OutlinedTextField(
                code, onCodeChange, enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 260.dp),
                label = { Text("JSON 配置码") }
            )
        } else {
            val backupState = pending.payload.state
            Text(
                "将替换当前 ${pageCount} 页为 ${backupState.pages.size} 页，" +
                    "并恢复 ${backupState.profiles.size} 个独立方案。此操作会替换现有布局；恢复前先创建本机恢复备份。"
            )
            pending.payload.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        if (blocked) Text("请先解锁布局，并保存或取消面板编辑后再导入。", color = MaterialTheme.colorScheme.error)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
