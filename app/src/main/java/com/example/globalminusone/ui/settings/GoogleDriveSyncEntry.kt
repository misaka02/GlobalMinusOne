package com.example.globalminusone.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.CloudDownloadPreview
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncClient
import com.example.globalminusone.data.backup.GoogleDriveSyncConfig
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class GoogleDriveUiController(
    val context: Context,
    private val repository: MinusOneRepository,
    private val scope: CoroutineScope
) {
    var config by mutableStateOf(GoogleDriveSyncConfig())
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var showConfigDialog by mutableStateOf(false)
    var pendingPreview by mutableStateOf<CloudDownloadPreview?>(null)
    var message by mutableStateOf<String?>(null)

    suspend fun reload() {
        config = withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) }
        loaded = true
    }

    fun launchBusy(block: suspend () -> Unit) {
        if (!busy && loaded) {
            busy = true; scope.launch { try { block() } finally { busy = false } }
        }
    }

    fun oneTapLogin() = launchGoogleOAuthInBrowser(context, config.effectiveClientId()) { message = it }

    fun upload() = launchBusy {
        GoogleDriveSyncClient.uploadEncryptedSnapshot(context, repository, config)
            .onSuccess { summary -> reload(); message = "已加密上传至 Google Drive：$summary" }
            .onFailure { message = it.message ?: "Google Drive 上传失败" }
    }

    fun download() = launchBusy {
        GoogleDriveSyncClient.downloadAndPreviewSnapshot(context, config)
            .onSuccess { pendingPreview = it }
            .onFailure { message = it.message ?: "Google Drive 拉取失败" }
    }

    private fun launchIo(onDone: (Boolean) -> Unit, work: () -> Boolean) = launchBusy {
        val ok = withContext(Dispatchers.IO) { work() }
        reload()
        onDone(ok)
    }

    fun saveConfig(cid: String, sec: String, phrase: String) = launchIo(onDone = { ok ->
        if (ok) {
            showConfigDialog = false
            message = "Google Drive 配置与端到端加密口令已加密保存至本机密钥库"
        } else {
            message = "Google Drive 配置写入失败，请检查系统密钥库状态"
        }
    }) { GoogleDriveAuthStore.saveSettings(context, cid, sec, phrase) }

    fun startOAuth(cid: String, sec: String, phrase: String) = launchIo(onDone = { ok ->
        if (!ok) {
            message = "配置保存失败，无法发起授权"
        } else {
            showConfigDialog = false
            launchGoogleOAuthInBrowser(context, config.effectiveClientId()) { message = it }
        }
    }) { GoogleDriveAuthStore.saveSettings(context, cid, sec, phrase) }

    fun testConnection() = launchBusy {
        GoogleDriveSyncClient.testConnection(context, config)
            .onSuccess { message = it }
            .onFailure { message = it.message ?: "Google Drive 连接测试失败" }
    }

    fun disconnect() = launchBusy {
        GoogleDriveSyncClient.revokeTokenBestEffort(config.refreshToken.ifBlank { config.accessToken })
        withContext(Dispatchers.IO) { GoogleDriveAuthStore.clearTokens(context) }
        reload(); showConfigDialog = false; message = "已清除本机 Google Drive OAuth 令牌"
    }
}

@Composable
internal fun GoogleDriveSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val ctrl = remember(context, repository, scope) { GoogleDriveUiController(context, repository, scope) }
    val storeVersion by GoogleDriveAuthStore.metadataVersion.collectAsState()
    val callbackEvent by GoogleDriveAuthStore.callbackEvent.collectAsState()

    LaunchedEffect(ctrl, storeVersion) { ctrl.reload() }
    LaunchedEffect(callbackEvent) {
        val event = callbackEvent ?: return@LaunchedEffect
        ctrl.busy = true
        try {
            ctrl.message = handleGoogleOAuthCallback(context, event)
            ctrl.reload()
        } finally {
            ctrl.busy = false
        }
    }

    GoogleDriveOverviewBlock(ctrl, restoreGuard.restoreAllowed)
    if (ctrl.showConfigDialog) GoogleDriveConfigDialog(ctrl)
    CloudSyncRestoreAndMessageDialogs(
        dialogTitle = "Google Drive 同步", repository = repository, pendingPreview = ctrl.pendingPreview,
        message = ctrl.message, busy = ctrl.busy, restoreAllowed = restoreGuard.restoreAllowed,
        onDismissPreview = { if (!ctrl.busy) ctrl.pendingPreview = null },
        onConfirmRestore = { sel ->
            val preview = ctrl.pendingPreview ?: return@CloudSyncRestoreAndMessageDialogs
            ctrl.launchBusy {
                ctrl.message = executeCloudSnapshotRestore(context, repository, preview, sel, "Google Drive") {
                    ctrl.pendingPreview = null
                }
            }
        },
        onDismissMessage = { ctrl.message = null }
    )
}

@NonRestartableComposable
@Composable
private fun GoogleDriveOverviewBlock(ctrl: GoogleDriveUiController, restoreAllowed: Boolean) {
    val config = ctrl.config
    val busy = ctrl.busy || !ctrl.loaded
    val hasBuiltIn = GoogleDriveAuthStore.builtInClientId().isNotBlank()
    val statusLine = buildString {
        append(
            when {
                config.isReadyForSync -> "已授权 · 端到端加密就绪"
                config.isAuthorized -> "已授权 · 待设置至少 6 位加密口令"
                config.clientId.isNotBlank() -> "已填写自定义 Client ID · 待浏览器授权"
                hasBuiltIn -> "已内置客户端 · 支持谷歌账号一键授权（零 GMS）"
                else -> "未配置（纯 HTTPS + OAuth2 PKCE，不依赖 GMS）"
            }
        )
        if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
    }
    CloudSyncOverviewBlock(
        title = "Google Drive 端到端加密同步（可选）",
        description = "本地 AES-256-GCM 加密快照，仅读写 Google Drive 私有隔离区（appDataFolder），不触碰其他网盘文件。",
        statusLine = statusLine
    ) {
        if (!config.isAuthorized && hasBuiltIn) {
            SyncActionButton("一键登录", ctrl::oneTapLogin, enabled = !busy, style = SYNC_BTN_FILLED)
        }
        SyncActionButton("配置 / 授权", { ctrl.showConfigDialog = true }, enabled = !busy)
        if (config.isAuthorized) {
            SyncActionButton("加密上传", ctrl::upload, enabled = !busy && config.isReadyForSync)
            SyncActionButton("拉取恢复…", ctrl::download, enabled = !busy && config.isReadyForSync && restoreAllowed)
        }
    }
}

@Composable
private fun GoogleDriveConfigDialog(ctrl: GoogleDriveUiController) {
    val initial = ctrl.config
    val builtInClientId = remember { GoogleDriveAuthStore.builtInClientId() }
    var clientId by remember(initial.clientId) { mutableStateOf(initial.clientId) }
    var clientSecret by remember(initial.clientSecret) { mutableStateOf(initial.clientSecret) }
    var passphrase by remember(initial.encryptionPassphrase) { mutableStateOf(initial.encryptionPassphrase) }
    var showCustomClient by remember(initial.clientId, builtInClientId) {
        mutableStateOf(builtInClientId.isBlank() || initial.clientId.isNotBlank())
    }
    val effectiveId = clientId.trim().ifBlank { builtInClientId }

    WorkspaceDialogFrame(
        title = "Google Drive 同步配置", subtitle = "回调 URI：${GoogleDriveAuthStore.REDIRECT_URI}",
        onDismiss = { ctrl.showConfigDialog = false },
        dismissButton = { SyncActionButton("取消", { ctrl.showConfigDialog = false }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) },
        confirmButton = {
            SyncActionButton("保存配置", { ctrl.saveConfig(clientId, clientSecret, passphrase) }, enabled = !ctrl.busy, style = SYNC_BTN_FILLED)
        }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
        ) {
            val hint = if (builtInClientId.isNotBlank()) {
                "已内置非敏感 drive.appdata 客户端，直接授权并设置 6 位以上加密口令即可使用。"
            } else {
                "在 Google Cloud Console 创建 Android OAuth 客户端（仅 drive.appdata 并开启自定义 URI Scheme）。"
            }
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SyncTextField(passphrase, { passphrase = it }, "端到端加密口令（至少 6 位）", password = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val authLabel = if (initial.isAuthorized) "重新授权" else "一键浏览器授权"
                SyncActionButton(
                    authLabel, { ctrl.startOAuth(clientId, clientSecret, passphrase) },
                    enabled = !ctrl.busy && effectiveId.isNotBlank(), style = SYNC_BTN_FILLED
                )
                if (initial.isAuthorized) {
                    SyncActionButton("测试连接", ctrl::testConnection, enabled = !ctrl.busy)
                    SyncActionButton("断开", ctrl::disconnect, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
                }
            }
            GoogleDriveCustomClientSection(
                builtInClientId.isNotBlank(), showCustomClient, clientId, clientSecret,
                { showCustomClient = !showCustomClient }, { clientId = it }, { clientSecret = it }
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ColumnScope.GoogleDriveCustomClientSection(
    hasBuiltIn: Boolean, expanded: Boolean, clientId: String, clientSecret: String,
    onToggle: () -> Unit, onClientIdChange: (String) -> Unit, onClientSecretChange: (String) -> Unit
) {
    if (hasBuiltIn) {
        val label = if (expanded) "收起自定义 OAuth 客户端" else "高级：自定义 OAuth Client ID"
        SyncActionButton(label, onToggle, style = SYNC_BTN_TEXT)
    }
    if (expanded) {
        SyncTextField(clientId, onClientIdChange, "自定义 OAuth Client ID（留空使用内置）")
        SyncTextField(clientSecret, onClientSecretChange, "Client Secret（可选，纯 PKCE 留空）", password = true)
    }
}

private fun launchGoogleOAuthInBrowser(context: Context, clientId: String, onError: (String) -> Unit) {
    val authUrl = GoogleDriveAuthStore.beginAuthorization(clientId).getOrElse {
        onError(it.message ?: "无法生成授权链接"); return
    }
    if (!openUrlInExternalBrowser(context, authUrl)) {
        onError("未找到可用的系统浏览器，无法完成 Google OAuth 授权")
    }
}

private suspend fun handleGoogleOAuthCallback(context: Context, event: GoogleOAuthCallbackEvent): String =
    when (event) {
        is GoogleOAuthCallbackEvent.Failed -> {
            GoogleDriveAuthStore.consumeCallbackEvent(event.eventId); event.reason
        }
        is GoogleOAuthCallbackEvent.CodeReceived -> {
            GoogleDriveAuthStore.consumeCallbackEvent(event.eventId)
            val currentCfg = withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) }
            val resp = GoogleDriveSyncClient.exchangeAuthorizationCode(
                code = event.code, codeVerifier = event.codeVerifier, clientId = event.clientId,
                redirectUri = event.redirectUri, clientSecret = currentCfg.effectiveClientSecret()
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
