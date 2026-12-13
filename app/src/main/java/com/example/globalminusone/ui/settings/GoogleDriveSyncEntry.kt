package com.example.globalminusone.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.CloudDownloadPreview
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncClient
import com.example.globalminusone.data.backup.GoogleDriveSyncConfig
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.NativeBackupStore
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun GoogleDriveSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    var config by remember { mutableStateOf(GoogleDriveSyncConfig()) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var pendingPreview by remember { mutableStateOf<CloudDownloadPreview?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val storeVersion by GoogleDriveAuthStore.metadataVersion.collectAsState()
    val callbackEvent by GoogleDriveAuthStore.callbackEvent.collectAsState()

    LaunchedEffect(context, storeVersion) {
        config = withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) }
        loaded = true
    }

    LaunchedEffect(callbackEvent) {
        val event = callbackEvent ?: return@LaunchedEffect
        busy = true
        try {
            message = handleGoogleOAuthCallback(context, event)
            config = withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) }
        } finally {
            busy = false
        }
    }

    fun launchBusy(block: suspend () -> Unit) {
        if (!busy && loaded) {
            busy = true; scope.launch { try { block() } finally { busy = false } }
        }
    }
    GoogleDriveSyncBody(
        repository = repository, config = config, busy = busy, loaded = loaded,
        restoreAllowed = restoreGuard.restoreAllowed, showConfigDialog = showConfigDialog,
        pendingPreview = pendingPreview, message = message,
        onConfigChange = { config = it }, onShowConfig = { showConfigDialog = it },
        onPendingPreview = { pendingPreview = it }, onMessage = { message = it },
        onLaunchBusy = ::launchBusy
    )
}

@Suppress("LongParameterList")
@Composable
private fun GoogleDriveSyncBody(
    repository: MinusOneRepository,
    config: GoogleDriveSyncConfig,
    busy: Boolean,
    loaded: Boolean,
    restoreAllowed: Boolean,
    showConfigDialog: Boolean,
    pendingPreview: CloudDownloadPreview?,
    message: String?,
    onConfigChange: (GoogleDriveSyncConfig) -> Unit,
    onShowConfig: (Boolean) -> Unit,
    onPendingPreview: (CloudDownloadPreview?) -> Unit,
    onMessage: (String?) -> Unit,
    onLaunchBusy: (suspend () -> Unit) -> Unit
) {
    val context = LocalContext.current
    GoogleDriveOverviewSection(
        config = config, busy = busy || !loaded, restoreAllowed = restoreAllowed,
        onOpenConfig = { onShowConfig(true) },
        onUpload = { onLaunchBusy { uploadGoogleDriveSnapshot(context, repository, config, onConfigChange, onMessage) } },
        onDownload = {
            onLaunchBusy {
                GoogleDriveSyncClient.downloadAndPreviewSnapshot(context, config)
                    .onSuccess(onPendingPreview)
                    .onFailure { err -> onMessage(err.message ?: "Google Drive 拉取失败") }
            }
        }
    )
    GoogleDriveDialogs(
        repository = repository, config = config, busy = busy, restoreAllowed = restoreAllowed,
        showConfigDialog = showConfigDialog, pendingPreview = pendingPreview, message = message,
        onDismissConfig = { onShowConfig(false) },
        onSaveConfig = { cid, secret, phrase ->
            onLaunchBusy { onMessage(saveGoogleDriveConfig(context, cid, secret, phrase, onConfigChange) { onShowConfig(false) }) }
        },
        onStartOAuth = { cid, secret, phrase ->
            onLaunchBusy { startGoogleDriveOAuth(context, cid, secret, phrase, onConfigChange, { onShowConfig(false) }, onMessage) }
        },
        onTestConnection = {
            onLaunchBusy {
                GoogleDriveSyncClient.testConnection(context, config)
                    .onSuccess(onMessage).onFailure { err -> onMessage(err.message ?: "Google Drive 连接测试失败") }
            }
        },
        onDisconnect = {
            onLaunchBusy {
                disconnectGoogleDrive(context, config, onConfigChange) { onShowConfig(false) }
                onMessage("已清除本机 Google Drive OAuth 令牌")
            }
        },
        onDismissPreview = { if (!busy) onPendingPreview(null) },
        onConfirmRestore = { selection ->
            val preview = pendingPreview ?: return@GoogleDriveDialogs
            onLaunchBusy {
                onMessage(executeGoogleDriveRestore(context, repository, preview, selection) { onPendingPreview(null) })
            }
        },
        onDismissMessage = { onMessage(null) }
    )
}

private suspend fun uploadGoogleDriveSnapshot(
    context: Context,
    repository: MinusOneRepository,
    config: GoogleDriveSyncConfig,
    onConfigChange: (GoogleDriveSyncConfig) -> Unit,
    onMessage: (String) -> Unit
) {
    GoogleDriveSyncClient.uploadEncryptedSnapshot(context, repository, config)
        .onSuccess { summary ->
            onConfigChange(withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) })
            onMessage("已加密上传至 Google Drive：$summary")
        }
        .onFailure { err -> onMessage(err.message ?: "Google Drive 上传失败") }
}

@Composable
private fun GoogleDriveOverviewSection(
    config: GoogleDriveSyncConfig,
    busy: Boolean,
    restoreAllowed: Boolean,
    onOpenConfig: () -> Unit,
    onUpload: () -> Unit,
    onDownload: () -> Unit
) {
    val statusLine = buildString {
        append(
            when {
                config.isReadyForSync -> "已授权 · 端到端加密就绪"
                config.isAuthorized -> "已授权 · 待设置至少 6 位加密口令"
                config.clientId.isNotBlank() -> "已填写 Client ID · 待浏览器授权"
                else -> "未配置（可选，纯 HTTPS + OAuth2 PKCE，不依赖 GMS）"
            }
        )
        if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("Google Drive 端到端加密同步（可选）", style = MaterialTheme.typography.titleMedium)
        Text(
            "与 WebDAV 共用本地 AES-256-GCM 加密快照格式，仅读写 Google Drive 私有隔离区（appDataFolder），无法访问您的其他云盘文件。",
            style = MaterialTheme.typography.bodySmall
        )
        Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenConfig, enabled = !busy) { Text("配置 / 授权") }
            OutlinedButton(onClick = onUpload, enabled = !busy && config.isReadyForSync) { Text("加密上传") }
            OutlinedButton(
                onClick = onDownload,
                enabled = !busy && config.isReadyForSync && restoreAllowed
            ) { Text("拉取并恢复…") }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun GoogleDriveDialogs(
    repository: MinusOneRepository,
    config: GoogleDriveSyncConfig,
    busy: Boolean,
    restoreAllowed: Boolean,
    showConfigDialog: Boolean,
    pendingPreview: CloudDownloadPreview?,
    message: String?,
    onDismissConfig: () -> Unit,
    onSaveConfig: (String, String, String) -> Unit,
    onStartOAuth: (String, String, String) -> Unit,
    onTestConnection: () -> Unit,
    onDisconnect: () -> Unit,
    onDismissPreview: () -> Unit,
    onConfirmRestore: (BackupImportSelection) -> Unit,
    onDismissMessage: () -> Unit
) {
    if (showConfigDialog) {
        GoogleDriveConfigDialog(
            initial = config,
            busy = busy,
            onDismiss = onDismissConfig,
            onSave = onSaveConfig,
            onStartOAuth = onStartOAuth,
            onTestConnection = onTestConnection,
            onDisconnect = onDisconnect
        )
    }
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
            title = "Google Drive 同步",
            onDismiss = onDismissMessage,
            confirmButton = { TextButton(onClick = onDismissMessage) { Text("知道了") } }
        ) {
            Text(text, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun GoogleDriveConfigDialog(
    initial: GoogleDriveSyncConfig,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit,
    onStartOAuth: (String, String, String) -> Unit,
    onTestConnection: () -> Unit,
    onDisconnect: () -> Unit
) {
    var clientId by remember(initial) { mutableStateOf(initial.clientId) }
    var clientSecret by remember(initial) { mutableStateOf(initial.clientSecret) }
    var passphrase by remember(initial) { mutableStateOf(initial.encryptionPassphrase) }

    WorkspaceDialogFrame(
        title = "Google Drive 同步配置",
        subtitle = "回调 URI：${GoogleDriveAuthStore.REDIRECT_URI}",
        onDismiss = onDismiss,
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
        confirmButton = {
            FilledTonalButton(enabled = !busy, onClick = { onSave(clientId, clientSecret, passphrase) }) {
                Text("保存配置")
            }
        }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
        ) {
            Text(
                "在 Google Cloud Console 创建 OAuth 客户端并启用 Drive API（仅申请 drive.appdata 范围）。" +
                    "凭据与令牌仅加密存于本机 AndroidKeyStore，绝不随配置备份导出。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = clientId, onValueChange = { clientId = it },
                label = { Text("OAuth Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = clientSecret, onValueChange = { clientSecret = it },
                label = { Text("Client Secret（可选，纯 PKCE 留空）") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = passphrase, onValueChange = { passphrase = it },
                label = { Text("端到端加密口令（至少 6 位）") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    enabled = !busy && clientId.isNotBlank(),
                    onClick = { onStartOAuth(clientId, clientSecret, passphrase) }
                ) { Text(if (initial.isAuthorized) "重新授权" else "浏览器授权") }
                if (initial.isAuthorized) {
                    OutlinedButton(enabled = !busy, onClick = onTestConnection) { Text("测试连接") }
                    TextButton(enabled = !busy, onClick = onDisconnect) { Text("断开") }
                }
            }
        }
    }
}

private suspend fun saveGoogleDriveConfig(
    context: Context,
    clientId: String,
    secret: String,
    passphrase: String,
    onReloaded: (GoogleDriveSyncConfig) -> Unit,
    onCloseDialog: () -> Unit
): String {
    val ok = withContext(Dispatchers.IO) { GoogleDriveAuthStore.saveSettings(context, clientId, secret, passphrase) }
    if (!ok) return "Google Drive 配置写入失败，请检查系统密钥库状态"
    onReloaded(withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) })
    onCloseDialog()
    return "Google Drive 配置与端到端加密口令已加密保存至本机密钥库"
}

@Suppress("LongParameterList")
private suspend fun startGoogleDriveOAuth(
    context: Context,
    clientId: String,
    secret: String,
    passphrase: String,
    onReloaded: (GoogleDriveSyncConfig) -> Unit,
    onCloseDialog: () -> Unit,
    onError: (String) -> Unit
) {
    val saved = withContext(Dispatchers.IO) { GoogleDriveAuthStore.saveSettings(context, clientId, secret, passphrase) }
    if (!saved) {
        onError("配置保存失败，无法发起授权")
        return
    }
    onReloaded(withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) })
    onCloseDialog()
    launchGoogleOAuthInBrowser(context, clientId, onError)
}

private suspend fun disconnectGoogleDrive(
    context: Context,
    config: GoogleDriveSyncConfig,
    onReloaded: (GoogleDriveSyncConfig) -> Unit,
    onCloseDialog: () -> Unit
) {
    val prevToken = config.refreshToken.ifBlank { config.accessToken }
    GoogleDriveSyncClient.revokeTokenBestEffort(prevToken)
    withContext(Dispatchers.IO) { GoogleDriveAuthStore.clearTokens(context) }
    onReloaded(withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) })
    onCloseDialog()
}

private fun launchGoogleOAuthInBrowser(
    context: Context,
    clientId: String,
    onError: (String) -> Unit
) {
    val authUrl = GoogleDriveAuthStore.beginAuthorization(clientId).getOrElse {
        onError(it.message ?: "无法生成授权链接")
        return
    }
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onError("未找到可用的系统浏览器，无法完成 Google OAuth 授权")
    }
}

private suspend fun handleGoogleOAuthCallback(
    context: Context,
    event: GoogleOAuthCallbackEvent
): String {
    return when (event) {
        is GoogleOAuthCallbackEvent.Failed -> {
            GoogleDriveAuthStore.consumeCallbackEvent(event.eventId)
            event.reason
        }
        is GoogleOAuthCallbackEvent.CodeReceived -> {
            GoogleDriveAuthStore.consumeCallbackEvent(event.eventId)
            val currentCfg = withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) }
            val resp = GoogleDriveSyncClient.exchangeAuthorizationCode(
                code = event.code,
                codeVerifier = event.codeVerifier,
                clientId = event.clientId,
                redirectUri = event.redirectUri,
                clientSecret = currentCfg.clientSecret
            ).getOrElse { err ->
                return err.message ?: "Google OAuth 令牌交换失败"
            }
            val refresh = resp.refreshToken ?: currentCfg.refreshToken
            if (refresh.isBlank()) {
                return "Google 未返回 Refresh Token，请点击「重新授权」并确认授权提示"
            }
            val expiresAt = System.currentTimeMillis() + resp.expiresInSeconds.coerceAtLeast(60L) * 1000L
            val saved = withContext(Dispatchers.IO) {
                GoogleDriveAuthStore.saveTokens(context, resp.accessToken, expiresAt, refresh)
            }
            if (saved) "Google Drive 授权成功，已安全保存加密令牌"
            else "Google Drive 令牌加密保存失败，请检查系统密钥库状态"
        }
    }
}

private suspend fun executeGoogleDriveRestore(
    context: Context,
    repository: MinusOneRepository,
    preview: CloudDownloadPreview,
    selection: BackupImportSelection,
    onSuccessClear: () -> Unit
): String = try {
    withContext(Dispatchers.IO) {
        NativeBackupStore(context, repository).restoreSelective(preview.backup, selection)
    }
    onSuccessClear()
    "已从 Google Drive 解密并恢复所选配置快照"
} catch (e: IllegalArgumentException) {
    e.message ?: "恢复失败：快照参数无效"
} catch (e: IllegalStateException) {
    e.message ?: "恢复失败：当前状态不允许恢复"
}
