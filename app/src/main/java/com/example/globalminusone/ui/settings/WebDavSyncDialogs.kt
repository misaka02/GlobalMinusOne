package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.backup.DEFAULT_WEB_DAV_REMOTE_PATH
import com.example.globalminusone.data.backup.WEB_DAV_PROVIDER_PRESETS
import com.example.globalminusone.data.backup.WEB_DAV_RETENTION_OPTIONS
import com.example.globalminusone.data.backup.WebDavProviderPreset
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.sanitizeHistoryRetentionCount
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WebDavConfigDialog(
    initial: WebDavSyncConfig,
    onDismiss: () -> Unit,
    onSave: (WebDavSyncConfig) -> Unit,
    onSaveError: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(initial.serverUrl) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var remotePath by remember { mutableStateOf(initial.remotePath.ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }) }
    var passphrase by remember { mutableStateOf(initial.encryptionPassphrase) }
    var historyRetention by remember { mutableIntStateOf(sanitizeHistoryRetentionCount(initial.historyRetentionCount)) }
    var selectedPresetHint by remember { mutableStateOf<String?>(null) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testStatusIsError by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var attemptedSubmit by remember { mutableStateOf(false) }

    fun buildDraft() = initial.copy(
        serverUrl = serverUrl.trim(), username = username.trim(), password = password,
        remotePath = normalizeCloudRelativePath(remotePath).ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH },
        encryptionPassphrase = passphrase,
        historyRetentionCount = historyRetention
    )

    val dialogBusy = saving || testing
    val validation = validateWebDavConfigInput(serverUrl, remotePath, passphrase)
    WorkspaceDialogFrame(
        title = "配置 WebDAV 加密同步",
        subtitle = "公网地址强制 HTTPS；加密口令仅本地持有，遗忘后无法恢复远端快照",
        onDismiss = { if (!dialogBusy) onDismiss() },
        dismissOnClickOutside = !dialogBusy,
        dismissButton = { SyncActionButton("取消", { if (!dialogBusy) onDismiss() }, enabled = !dialogBusy, style = SYNC_BTN_TEXT) },
        confirmButton = {
            WebDavConfigConfirmActions(
                testing = testing,
                saving = saving,
                onTest = {
                    attemptedSubmit = true
                    launchWebDavTest(
                        scope = scope,
                        busy = testing || saving,
                        draft = buildDraft(),
                        onTestingChanged = { testing = it },
                        onStatus = { msg, isErr ->
                            testStatus = msg
                            testStatusIsError = isErr
                        }
                    )
                },
                onSave = {
                    attemptedSubmit = true
                    launchWebDavSave(
                        scope = scope,
                        context = context,
                        busy = dialogBusy,
                        updated = buildDraft(),
                        onSavingChanged = { saving = it },
                        onSaved = onSave,
                        onValidationError = {
                            testStatus = it
                            testStatusIsError = true
                        },
                        onSaveError = onSaveError
                    )
                }
            )
        }
    ) {
        WebDavConfigFormFields(
            serverUrl = serverUrl, onServerUrlChange = { serverUrl = it },
            username = username, onUsernameChange = { username = it },
            password = password, onPasswordChange = { password = it },
            remotePath = remotePath, onRemotePathChange = { remotePath = it },
            passphrase = passphrase, onPassphraseChange = { passphrase = it },
            enabled = !dialogBusy,
            serverUrlError = if (attemptedSubmit || serverUrl.isNotEmpty()) validation.serverUrlError else null,
            remotePathError = validation.remotePathError,
            passphraseError = if (attemptedSubmit || passphrase.isNotEmpty()) validation.passphraseError else null,
            inlineBlockReason = if (attemptedSubmit) validation.firstError() else null,
            testStatus = testStatus,
            testStatusIsError = testStatusIsError,
            headerContent = {
                WebDavPresetSelectorRow(serverUrl, selectedPresetHint, enabled = !dialogBusy) { preset ->
                    serverUrl = preset.serverUrl; remotePath = preset.remotePath; selectedPresetHint = preset.hint
                }
            },
            footerContent = {
                WebDavHistoryRetentionRow(historyRetention, enabled = !dialogBusy) { historyRetention = it }
            }
        )
    }
}

private fun launchWebDavTest(
    scope: kotlinx.coroutines.CoroutineScope,
    busy: Boolean,
    draft: WebDavSyncConfig,
    onTestingChanged: (Boolean) -> Unit,
    onStatus: (String, Boolean) -> Unit
) {
    if (busy) return
    val validation = validateWebDavConfigInput(draft.serverUrl, draft.remotePath, draft.encryptionPassphrase)
    if (!validation.canTest) {
        onStatus(validation.serverUrlError ?: validation.remotePathError ?: "WebDAV 配置格式无效", true)
        return
    }
    val sanitizedDraft = draft.copy(
        remotePath = validation.normalizedRemotePath.ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }
    )
    onTestingChanged(true)
    onStatus("正在测试连接…", false)
    scope.launch {
        try {
            val (msg, isErr) = testWebDavDraftSafely(sanitizedDraft)
            onStatus(msg, isErr)
        } finally {
            onTestingChanged(false)
        }
    }
}

private fun launchWebDavSave(
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    busy: Boolean,
    updated: WebDavSyncConfig,
    onSavingChanged: (Boolean) -> Unit,
    onSaved: (WebDavSyncConfig) -> Unit,
    onValidationError: (String) -> Unit,
    onSaveError: () -> Unit
) {
    if (busy) return
    val validation = validateWebDavConfigInput(updated.serverUrl, updated.remotePath, updated.encryptionPassphrase)
    if (!validation.canSave) {
        onValidationError(validation.firstError() ?: "WebDAV 配置格式无效，请修正后再保存")
        return
    }
    val sanitized = updated.copy(
        remotePath = validation.normalizedRemotePath.ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }
    )
    onSavingChanged(true)
    scope.launch {
        val ok = try {
            saveWebDavDraftSafely(context, sanitized)
        } finally {
            onSavingChanged(false)
        }
        if (ok) onSaved(sanitized) else onSaveError()
    }
}

private suspend fun testWebDavDraftSafely(draft: WebDavSyncConfig): Pair<String, Boolean> =
    runCatchingCancellable {
        WebDavSyncClient.testConnection(draft).fold(
            onSuccess = { it to false },
            onFailure = { (it.message ?: "连接失败") to true }
        )
    }.getOrElse { (it.message ?: "连接失败") to true }

private suspend fun saveWebDavDraftSafely(
    context: android.content.Context,
    updated: WebDavSyncConfig
): Boolean = runCatchingCancellable {
    withContext(Dispatchers.IO) { WebDavSyncCredentialsStore.save(context, updated) }
}.getOrDefault(false)

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun FlowRowScope.WebDavConfigConfirmActions(
    testing: Boolean,
    saving: Boolean,
    onTest: () -> Unit,
    onSave: () -> Unit
) {
    SyncActionButton("测试连接", onTest, enabled = !testing && !saving, style = SYNC_BTN_TEXT)
    SyncActionButton(if (saving) "保存中…" else "保存", onSave, enabled = !testing && !saving, style = SYNC_BTN_FILLED)
}

@NonRestartableComposable
@Composable
private fun WebDavPresetSelectorRow(
    currentUrl: String,
    presetHint: String?,
    enabled: Boolean,
    onSelectPreset: (WebDavProviderPreset) -> Unit
) {
    val colors = GmoTheme.colors
    val selectedPreset = WEB_DAV_PROVIDER_PRESETS.firstOrNull {
        currentUrl.trim().equals(it.serverUrl, ignoreCase = true)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("常用服务商预设", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        GmoHorizontalPresetRail(
            items = WEB_DAV_PROVIDER_PRESETS.map { GmoPresetChipItem(it, it.label) },
            selected = selectedPreset,
            onSelect = { if (enabled) onSelectPreset(it) },
            colors = colors
        )
        presetHint?.let { hint ->
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun WebDavHistoryRetentionRow(
    retentionCount: Int,
    enabled: Boolean,
    onSelectCount: (Int) -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("远端历史快照保留", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        WebDavHistoryRetentionSelector(
            retentionCount = retentionCount,
            enabled = enabled,
            onSelectCount = onSelectCount
        )
        Text(
            "开启后每次上传额外保留带时间戳的加密副本并自动轮转旧副本。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )
    }
}

@NonRestartableComposable
@Composable
private fun WebDavHistoryRetentionSelector(
    retentionCount: Int,
    enabled: Boolean,
    onSelectCount: (Int) -> Unit
) {
    val colors = GmoTheme.colors
    val handleSelect: (Int) -> Unit = { if (enabled) onSelectCount(it) }
    if (WEB_DAV_RETENTION_OPTIONS.size in 2..4) {
        GmoSegmentedControl(
            options = WEB_DAV_RETENTION_OPTIONS.map { option ->
                GmoSegmentOption(option, if (option == 0) "关闭" else "${option}份", enabled = enabled)
            },
            selected = retentionCount,
            onSelect = handleSelect,
            colors = colors
        )
    } else {
        GmoHorizontalPresetRail(
            items = WEB_DAV_RETENTION_OPTIONS.map { option ->
                GmoPresetChipItem(option, if (option == 0) "关闭" else "保留 $option 份")
            },
            selected = retentionCount,
            onSelect = handleSelect,
            colors = colors
        )
    }
}

@NonRestartableComposable
@Composable
private fun WebDavConfigFormFields(
    serverUrl: String,
    onServerUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    remotePath: String,
    onRemotePathChange: (String) -> Unit,
    passphrase: String,
    onPassphraseChange: (String) -> Unit,
    enabled: Boolean,
    serverUrlError: String?,
    remotePathError: String?,
    passphraseError: String?,
    inlineBlockReason: String?,
    testStatus: String?,
    testStatusIsError: Boolean,
    headerContent: @Composable () -> Unit = {},
    footerContent: @Composable () -> Unit = {}
) {
    val colors = GmoTheme.colors
    Column(
        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        headerContent()
        SyncTextField(serverUrl, onServerUrlChange, "服务器地址（如 https://dav.jianguoyun.com/dav）", enabled = enabled, errorText = serverUrlError)
        SyncTextField(username, onUsernameChange, "账号 / 用户名", enabled = enabled)
        SyncTextField(password, onPasswordChange, "WebDAV 应用密码", password = true, enabled = enabled)
        SyncTextField(remotePath, onRemotePathChange, "远端快照路径", enabled = enabled, errorText = remotePathError)
        SyncTextField(passphrase, onPassphraseChange, "端到端加密口令（至少 6 位）", password = true, enabled = enabled, errorText = passphraseError)
        footerContent()
        inlineBlockReason?.let { reason ->
            Text("保存前需完善：$reason", style = MaterialTheme.typography.bodySmall, color = colors.destructive)
        }
        testStatus?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (testStatusIsError) colors.destructive else MaterialTheme.colorScheme.primary
            )
        }
    }
}

@NonRestartableComposable
@Composable
internal fun WebDavSnapshotPickerDialog(
    config: WebDavSyncConfig,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    WorkspaceDialogFrame(
        title = "选择要拉取的 WebDAV 快照",
        subtitle = "包含当前主快照与本地记录的远端时间戳历史副本",
        onDismiss = onDismiss,
        confirmButton = { SyncActionButton("取消", onDismiss, style = SYNC_BTN_TEXT) }
    ) {
        Column(
            modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SyncActionButton(
                "当前主快照 · ${config.remotePath.substringAfterLast('/')}",
                { onSelect(config.remotePath) }, modifier = Modifier.fillMaxWidth(), style = SYNC_BTN_FILLED
            )
            config.historySnapshotPaths.asReversed().forEach { path ->
                SyncActionButton(
                    "历史副本 · ${path.substringAfterLast('/')}",
                    { onSelect(path) }, modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
