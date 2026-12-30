package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.data.state.toBackupHostDimensions
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

/** Legacy codes remain supported, sharing full cross-form-factor & selective restore confirmation. */
@Composable
internal fun LegacyConfigCodeImportDialog(repository: MinusOneRepository, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(repository) { NativeBackupStore(context, repository) }
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val editMode = restoreGuard.editMode
    val layoutLocked = restoreGuard.layoutLocked
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<DecodedNativeBackup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var complete by remember { mutableStateOf(false) }

    val runIo: (String, suspend () -> Unit) -> Unit = { fallbackMsg, block ->
        scope.launch {
            busy = true; error = null
            try { block() } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { pending = null; error = failure.message ?: fallbackMsg }
            finally { busy = false }
        }
    }
    if (complete) {
        WorkspaceDialogFrame(
            title = "配置码已恢复", subtitle = "", onDismiss = onDismiss,
            confirmButton = { FilledTonalButton(onClick = onDismiss) { Text("完成") } }
        ) { Text("配置已保存。恢复前的配置和图片已留存，可在本页“另存恢复前备份”导出。") }
        return
    }
    pending?.let { preview ->
        val hostDimensions by repository.collectStateSlice { it.toBackupHostDimensions() }
        BackupRestoreOptionsDialog(
            backup = preview, hostDimensions = hostDimensions, busy = busy, restoreAllowed = !layoutLocked && !editMode,
            onDismiss = { if (!busy) pending = null },
            onConfirm = { selection ->
                runIo("恢复未完成，请检查恢复前备份") {
                    withContext(Dispatchers.IO) { store.restoreSelective(preview, selection) }
                    pending = null; complete = true
                }
            }
        )
        return
    }
    LegacyConfigCodeInputDialog(
        code = code, busy = busy, blocked = layoutLocked || editMode, error = error,
        onCodeChange = { code = it; error = null }, onDismiss = { if (!busy) onDismiss() },
        onConfirm = {
            runIo("配置码解析失败，请核对内容") {
                pending = withContext(Dispatchers.IO) { code.trim().byteInputStream(Charsets.UTF_8).use(store::preview) }
            }
        }
    )
}

@Composable
private fun LegacyConfigCodeInputDialog(
    code: String, busy: Boolean, blocked: Boolean, error: String?,
    onCodeChange: (String) -> Unit, onDismiss: () -> Unit, onConfirm: () -> Unit
) {
    WorkspaceDialogFrame(
        title = "导入配置码",
        subtitle = "粘贴旧版 JSON 配置码，校验后进入跨设备适配与恢复确认",
        onDismiss = onDismiss,
        dismissOnClickOutside = !busy,
        scrollableContent = true,
        confirmButton = {
            com.example.globalminusone.ui.shared.GmoTonalButton(
                enabled = !busy && !blocked && code.isNotBlank(),
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
                onClick = onConfirm
            ) {
                Text(if (busy) "正在校验…" else "检查配置")
            }
        },
        dismissButton = {
            com.example.globalminusone.ui.shared.GmoTextButton(
                enabled = !busy,
                contentColor = com.example.globalminusone.theme.GmoTheme.colors.textSecondary,
                onClick = onDismiss
            ) { Text("取消") }
        }
    ) {
        val gmo = com.example.globalminusone.theme.GmoTheme.colors
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = code,
                onValueChange = onCodeChange,
                enabled = !busy,
                minLines = 6,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("JSON 配置码") },
                colors = gmo
            )
            if (blocked) Text("请先解锁布局，并保存或取消面板编辑后再导入。", color = gmo.destructive)
            error?.let { Text(it, color = gmo.destructive) }
        }
    }
}
