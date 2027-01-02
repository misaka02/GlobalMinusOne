package com.example.globalminusone.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.example.globalminusone.data.backup.CloudAuthWriteOutcome
import com.example.globalminusone.data.backup.CloudRemoteFileEntry
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncClient
import com.example.globalminusone.data.backup.GoogleDriveSyncConfig
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.GoogleOAuthTokenResponse
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

private class GoogleDriveUiController(
    context: Context,
    repository: MinusOneRepository,
    scope: CoroutineScope
) : BaseCloudSyncUiController(context, repository, scope) {
    override val providerLabel: String = "Google Drive"
    var config by mutableStateOf(GoogleDriveSyncConfig())

    suspend fun reload() {
        config = withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) }
        loaded = true
    }

    override suspend fun fetchRemoteFiles(): Result<List<CloudRemoteFileEntry>> =
        GoogleDriveSyncClient.listSnapshotFiles(context, config)

    override suspend fun deleteRemoteEntry(entry: CloudRemoteFileEntry): Result<Unit> =
        GoogleDriveSyncClient.deleteSnapshotFile(context, config, entry.remoteId)

    fun oneTapLogin() = launchBusy {
        launchGoogleOAuthInBrowser(context, config.effectiveClientId()) { message = it }
    }

    override fun onConfirmUpload(req: CloudUploadRequest) = launchBusy {
        GoogleDriveSyncClient.uploadEncryptedSnapshot(
            context, repository, config, req.fileName, req.overwrite, req.targetEntry?.remoteId.orEmpty()
        )
            .onSuccess { summary -> uploadFiles = null; reload(); message = "已加密上传至 Google Drive：$summary" }
            .onFailure { message = it.message ?: "Google Drive 上传失败" }
    }

    override fun onSelectDownload(entry: CloudRemoteFileEntry) = launchBusy {
        GoogleDriveSyncClient.downloadAndPreviewSnapshot(context, config, entry)
            .onSuccess { browseFiles = null; pendingPreview = it }
            .onFailure { message = it.message ?: "Google Drive 拉取失败" }
    }

    fun saveOrStartOAuth(cid: String, sec: String, phrase: String, launchOAuth: Boolean) = launchBusy {
        val validation = validateGoogleDriveConfigInput(
            clientId = cid,
            builtInClientId = GoogleDriveAuthStore.builtInClientId(),
            passphrase = phrase,
            requirePassphrase = !launchOAuth
        )
        if (!validation.canSave) {
            message = validation.firstError() ?: "配置参数无效，请修正后再保存"
            return@launchBusy
        }
        val ok = withContext(Dispatchers.IO) { GoogleDriveAuthStore.saveSettings(context, cid.trim(), sec.trim(), phrase) }
        reload()
        if (!ok) {
            message = if (launchOAuth) "配置保存失败，无法发起授权" else "Google Drive 配置写入失败，请检查系统密钥库状态"
        } else {
            showConfigDialog = false
            if (launchOAuth) launchGoogleOAuthInBrowser(context, config.effectiveClientId()) { message = it }
            else message = "Google Drive 配置与端到端加密口令已加密保存至本机密钥库"
        }
    }

    fun testConnection() = launchBusy {
        GoogleDriveSyncClient.testConnection(context, config)
            .onSuccess { message = it }
            .onFailure { message = it.message ?: "Google Drive 连接测试失败" }
    }

    fun disconnect() = launchBusy {
        GoogleDriveAuthStore.invalidateAuthEpoch()
        GoogleDriveSyncClient.revokeTokenBestEffort(config.refreshToken.ifBlank { config.accessToken })
        val cleared = withContext(Dispatchers.IO) { GoogleDriveAuthStore.clearTokens(context) }
        reload()
        val outcome = resolveGoogleDriveDisconnectOutcome(cleared)
        if (outcome.cleared) {
            showConfigDialog = false
        } else {
            AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "GDRIVE_CLEAR_TOKENS_FAIL", outcome.message)
        }
        message = outcome.message
    }

    suspend fun handleOAuthCallback(event: GoogleOAuthCallbackEvent) = runExclusiveBusy {
        val (ok, msg) = handleGoogleOAuthCallback(context, event)
        reload()
        if (ok && config.isAuthorized && !config.isReadyForSync) {
            showConfigDialog = true
            message = "Google Drive 授权成功！请先设置至少 6 位端到端加密口令，保存后即可上传与恢复。"
        } else {
            message = msg
        }
    }
}

@Composable
internal fun GoogleDriveSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val ctrl = remember(context, repository, scope) { GoogleDriveUiController(context, repository, scope) }
    val storeVersion by GoogleDriveAuthStore.metadataVersion.collectAsState()

    LaunchedEffect(ctrl, storeVersion) { ctrl.reload() }
    LaunchedEffect(ctrl) {
        GoogleDriveAuthStore.callbackEvent.collect { event ->
            if (event == null) return@collect
            if (!GoogleDriveAuthStore.consumeCallbackEvent(event.eventId)) return@collect
            ctrl.handleOAuthCallback(event)
        }
    }

    GoogleDriveOverviewBlock(ctrl, restoreGuard)
    if (ctrl.showConfigDialog) GoogleDriveConfigDialog(ctrl)
    CloudSyncDialogsHost("Google Drive 同步", repository, ctrl, restoreGuard.restoreAllowed)
}

private fun resolveGoogleDriveStatusLine(config: GoogleDriveSyncConfig, hasBuiltIn: Boolean): String = buildString {
    append(
        when {
            config.isReadyForSync -> "已授权 · 端到端加密就绪"
            config.isAuthorized -> "已授权 · 待设置至少 6 位加密口令"
            config.credentialCorrupted -> "本机密钥库解密失败，请重新点击「一键登录」授权"
            config.clientId.isNotBlank() -> "已填写自定义 Client ID · 待浏览器授权"
            hasBuiltIn -> "已内置客户端 · 支持谷歌账号一键授权（零 GMS）"
            else -> "未配置（纯 HTTPS + OAuth2 PKCE，不依赖 GMS）"
        }
    )
    if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
}

@NonRestartableComposable
@Composable
private fun GoogleDriveOverviewBlock(ctrl: GoogleDriveUiController, restoreGuard: RestoreGuardSlice) {
    val config = ctrl.config
    val busy = ctrl.busy || !ctrl.loaded
    val restoreAllowed = restoreGuard.restoreAllowed
    val hasBuiltIn = GoogleDriveAuthStore.builtInClientId().isNotBlank()
    CloudSyncOverviewBlock(
        title = "Google Drive 端到端加密同步（可选）",
        description = "本地 AES-256-GCM 加密快照，支持多份配置共存（新建不覆盖或覆盖指定文件），仅读写私有隔离区。",
        statusLine = resolveGoogleDriveStatusLine(config, hasBuiltIn),
        blockedReason = if (config.isReadyForSync) resolveCloudRestoreBlockedReason(restoreGuard) else null
    ) {
        if (!config.isAuthorized && hasBuiltIn) {
            SyncActionButton("一键登录", ctrl::oneTapLogin, enabled = !busy, style = SYNC_BTN_FILLED)
        }
        SyncActionButton("配置 / 授权", { ctrl.showConfigDialog = true }, enabled = !busy)
        if (config.isAuthorized) {
            SyncActionButton("加密上传…", ctrl::openUploadDialog, enabled = !busy && config.isReadyForSync)
            SyncActionButton(
                "拉取恢复…", ctrl::openBrowseDialog, enabled = !busy && config.isReadyForSync && restoreAllowed
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoogleDriveConfigDialog(ctrl: GoogleDriveUiController) {
    val initial = ctrl.config
    val builtInClientId = remember { GoogleDriveAuthStore.builtInClientId() }
    var clientId by remember { mutableStateOf(initial.clientId) }
    var clientSecret by remember { mutableStateOf(initial.clientSecret) }
    var passphrase by remember { mutableStateOf(initial.encryptionPassphrase) }
    var showCustomClient by remember {
        mutableStateOf(builtInClientId.isBlank() || initial.clientId.isNotBlank())
    }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    val saveValidation = validateGoogleDriveConfigInput(clientId, builtInClientId, passphrase, requirePassphrase = true)
    val authValidation = validateGoogleDriveConfigInput(clientId, builtInClientId, passphrase, requirePassphrase = false)
    val closeDialog = { if (!ctrl.busy) ctrl.showConfigDialog = false }
    val passphraseErr = saveValidation.passphraseError.takeIf { attemptedSubmit || passphrase.isNotEmpty() }
    val clientIdErr = saveValidation.clientIdError.takeIf { attemptedSubmit || clientId.isNotEmpty() }
    fun submitSave(launchOAuth: Boolean) {
        attemptedSubmit = true
        val ok = if (launchOAuth) authValidation.canSave else saveValidation.canSave
        if (ok) ctrl.saveOrStartOAuth(clientId, clientSecret, passphrase, launchOAuth = launchOAuth)
    }

    WorkspaceDialogFrame(
        title = "Google Drive 同步配置", subtitle = "回调 URI：${GoogleDriveAuthStore.REDIRECT_URI}",
        onDismiss = closeDialog,
        dismissOnClickOutside = !ctrl.busy,
        dismissButton = {
            SyncActionButton("取消", closeDialog, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
        },
        confirmButton = {
            SyncActionButton(
                "保存配置",
                { submitSave(launchOAuth = false) },
                enabled = !ctrl.busy,
                style = SYNC_BTN_FILLED
            )
        }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
        ) {
            GoogleDriveConfigHintText(hasBuiltIn = builtInClientId.isNotBlank())
            SyncTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = "端到端加密口令（至少 6 位）",
                password = true,
                enabled = !ctrl.busy,
                errorText = passphraseErr
            )
            GoogleDriveAuthActionsRow(
                isAuthorized = initial.isAuthorized,
                busy = ctrl.busy,
                onAuthorize = { submitSave(launchOAuth = true) },
                onTest = ctrl::testConnection,
                onDisconnect = { confirmDisconnect = true }
            )
            GoogleDriveCustomClientSection(
                builtInClientId.isNotBlank(), showCustomClient, clientId, clientSecret, !ctrl.busy,
                clientIdError = clientIdErr,
                { showCustomClient = !showCustomClient }, { clientId = it }, { clientSecret = it }
            )
        }
    }
    if (confirmDisconnect) {
        GoogleDriveDisconnectDialog(
            busy = ctrl.busy,
            onConfirm = ctrl::disconnect,
            onDismiss = { confirmDisconnect = false }
        )
    }
}

@Composable
private fun GoogleDriveDisconnectDialog(
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    WorkspaceConfirmDialog(
        spec = GmoConfirmSpec(
            title = "断开 Google Drive 授权？",
            message = "将撤销并清除本机保存的 Google Drive OAuth 令牌，后续同步需重新授权（云端快照不会被删除）。",
            confirmLabel = "确认断开",
            destructive = true,
            onConfirm = onConfirm
        ),
        busy = busy,
        onDismiss = onDismiss
    )
}

@NonRestartableComposable
@Composable
private fun GoogleDriveConfigHintText(hasBuiltIn: Boolean) {
    val hint = if (hasBuiltIn) {
        "已内置非敏感 drive.appdata 客户端，直接授权并设置 6 位以上加密口令即可使用。"
    } else {
        "在 Google Cloud Console 创建 Android OAuth 客户端（仅 drive.appdata 并开启自定义 URI Scheme）。"
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun GoogleDriveAuthActionsRow(
    isAuthorized: Boolean,
    busy: Boolean,
    onAuthorize: () -> Unit,
    onTest: () -> Unit,
    onDisconnect: () -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SyncActionButton(
            if (isAuthorized) "重新授权" else "一键浏览器授权",
            onAuthorize,
            enabled = !busy,
            style = SYNC_BTN_FILLED
        )
        if (isAuthorized) {
            SyncActionButton("测试连接", onTest, enabled = !busy)
            SyncActionButton("断开", onDisconnect, enabled = !busy, style = SYNC_BTN_TEXT)
        }
    }
}

@NonRestartableComposable
@Composable
private fun ColumnScope.GoogleDriveCustomClientSection(
    hasBuiltIn: Boolean, expanded: Boolean, clientId: String, clientSecret: String, enabled: Boolean,
    clientIdError: String?,
    onToggle: () -> Unit, onClientIdChange: (String) -> Unit, onClientSecretChange: (String) -> Unit
) {
    if (hasBuiltIn) {
        val label = if (expanded) "收起自定义 OAuth 客户端" else "高级：自定义 OAuth Client ID"
        SyncActionButton(label, onToggle, enabled = enabled, style = SYNC_BTN_TEXT)
    }
    if (expanded) {
        SyncTextField(clientId, onClientIdChange, "自定义 OAuth Client ID（留空使用内置）", enabled = enabled, errorText = clientIdError)
        SyncTextField(clientSecret, onClientSecretChange, "Client Secret（可选，纯 PKCE 留空）", password = true, enabled = enabled)
    }
}

private suspend fun launchGoogleOAuthInBrowser(context: Context, clientId: String, onError: (String) -> Unit) {
    val authUrl = withContext(Dispatchers.IO) {
        GoogleDriveAuthStore.beginAuthorization(clientId, context = context)
    }.getOrElse {
        AppRuntimeLogStore.error(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_START_FAIL", it.message ?: "无法生成授权链接")
        onError(it.message ?: "无法生成授权链接")
        return
    }
    AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_START", "已发起 Google OAuth 浏览器授权")
    if (!openUrlInExternalBrowser(context, authUrl, preferCustomTab = true)) {
        AppRuntimeLogStore.error(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_NO_BROWSER", "未找到可用浏览器")
        onError("未找到可用的系统浏览器，无法完成 Google OAuth 授权")
    }
}

internal data class GoogleDriveDisconnectOutcome(
    val cleared: Boolean,
    val message: String
)

internal fun resolveGoogleDriveDisconnectOutcome(cleared: Boolean): GoogleDriveDisconnectOutcome =
    if (cleared) {
        GoogleDriveDisconnectOutcome(true, "已清除本机 Google Drive OAuth 令牌")
    } else {
        GoogleDriveDisconnectOutcome(false, "清除本机 Google Drive 令牌失败，请检查存储或密钥库状态")
    }

internal suspend fun commitGoogleOAuthTokenExchange(
    event: GoogleOAuthCallbackEvent.CodeReceived,
    currentEpoch: () -> Long,
    loadConfig: suspend () -> GoogleDriveSyncConfig,
    exchangeCode: suspend (GoogleOAuthCallbackEvent.CodeReceived, String) -> Result<GoogleOAuthTokenResponse>,
    saveTokens: suspend (accessToken: String, expiresAtMs: Long, refreshToken: String, expectedEpoch: Long) -> CloudAuthWriteOutcome,
    nowMs: () -> Long = System::currentTimeMillis
): Pair<Boolean, String> {
    if (currentEpoch() != event.authEpoch) {
        return false to "Google Drive 授权已被取消或已断开，已丢弃过期回调"
    }
    val currentCfg = loadConfig()
    val resp = exchangeCode(event, currentCfg.effectiveClientSecret()).getOrElse { err ->
        val msg = err.message ?: "Google OAuth 令牌交换失败"
        AppRuntimeLogStore.error(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_TOKEN_FAIL", msg)
        return false to msg
    }
    if (currentEpoch() != event.authEpoch) {
        AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_STALE_DROP", "检测到已断开或新授权会话，已丢弃过期 OAuth 令牌")
        return false to "Google Drive 授权已被取消或已断开，未写入过期令牌"
    }
    val refresh = resp.refreshToken ?: currentCfg.refreshToken
    if (refresh.isBlank()) {
        val msg = "Google 未返回 Refresh Token，请点击「重新授权」并确认授权提示"
        AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_NO_REFRESH", msg)
        return false to msg
    }
    val expiresAt = nowMs() + resp.expiresInSeconds.coerceAtLeast(60L) * 1000L
    return when (saveTokens(resp.accessToken, expiresAt, refresh, event.authEpoch)) {
        CloudAuthWriteOutcome.SAVED -> {
            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_OK", "Google Drive 授权成功并已加密保存令牌")
            true to "Google Drive 授权成功，已安全保存加密令牌"
        }
        CloudAuthWriteOutcome.STALE_EPOCH -> {
            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_STALE_DROP", "检测到已断开或新授权会话，已拒绝回写旧 OAuth 令牌")
            false to "Google Drive 授权已被取消或已断开，未写入过期令牌"
        }
        CloudAuthWriteOutcome.FAILED -> {
            AppRuntimeLogStore.error(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_SAVE_FAIL", "加密保存令牌失败")
            false to "Google Drive 令牌加密保存失败，请检查系统密钥库状态"
        }
    }
}

private suspend fun handleGoogleOAuthCallback(
    context: Context,
    event: GoogleOAuthCallbackEvent
): Pair<Boolean, String> = when (event) {
    is GoogleOAuthCallbackEvent.Failed -> {
        AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "GDRIVE_OAUTH_CALLBACK_ERR", event.reason)
        false to event.reason
    }
    is GoogleOAuthCallbackEvent.CodeReceived -> commitGoogleOAuthTokenExchange(
        event = event,
        currentEpoch = { GoogleDriveAuthStore.currentAuthEpoch() },
        loadConfig = { withContext(Dispatchers.IO) { GoogleDriveAuthStore.load(context) } },
        exchangeCode = { ev, secret ->
            GoogleDriveSyncClient.exchangeAuthorizationCode(
                code = ev.code,
                codeVerifier = ev.codeVerifier,
                clientId = ev.clientId,
                redirectUri = ev.redirectUri,
                clientSecret = secret
            )
        },
        saveTokens = { accessToken, expiresAt, refresh, expectedEpoch ->
            withContext(Dispatchers.IO) {
                GoogleDriveAuthStore.saveTokensIfEpochMatches(
                    context = context,
                    accessToken = accessToken,
                    expiresAtMs = expiresAt,
                    refreshToken = refresh,
                    expectedEpoch = expectedEpoch
                )
            }
        }
    )
}
