package com.example.globalminusone.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.CloudDownloadPreview
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val SYNC_BTN_OUTLINED = 0
internal const val SYNC_BTN_FILLED = 1
internal const val SYNC_BTN_TEXT = 2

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
internal fun CloudSyncRestoreAndMessageDialogs(
    dialogTitle: String,
    repository: MinusOneRepository,
    pendingPreview: CloudDownloadPreview?,
    message: String?,
    busy: Boolean,
    restoreAllowed: Boolean,
    onDismissPreview: () -> Unit,
    onConfirmRestore: (BackupImportSelection) -> Unit,
    onDismissMessage: () -> Unit
) {
    pendingPreview?.let { preview ->
        val compareState by repository.collectStateSlice {
            GlobalMinusOneState(
                pages = it.pages,
                themeConfig = it.themeConfig,
                advancedConfig = it.advancedConfig
            )
        }
        BackupRestoreOptionsDialog(
            backup = preview.backup,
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

internal fun openUrlInExternalBrowser(context: Context, url: String): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
