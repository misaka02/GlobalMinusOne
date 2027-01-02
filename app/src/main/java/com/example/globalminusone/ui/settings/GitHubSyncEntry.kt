package com.example.globalminusone.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.CloudAuthWriteOutcome
import com.example.globalminusone.data.backup.CloudRemoteFileEntry
import com.example.globalminusone.data.backup.GitHubAuthStore
import com.example.globalminusone.data.backup.GitHubCommitEntry
import com.example.globalminusone.data.backup.GitHubSyncClient
import com.example.globalminusone.data.backup.GitHubSyncConfig
import com.example.globalminusone.data.backup.GitHubUploadOutcome
import com.example.globalminusone.data.backup.PendingGitHubDeviceSession
import com.example.globalminusone.data.backup.finishGitHubDeviceLogin
import com.example.globalminusone.data.backup.pollGitHubDeviceFlow
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

private class GitHubSyncUiController(
    context: Context,
    repository: MinusOneRepository,
    scope: CoroutineScope
) : BaseCloudSyncUiController(context, repository, scope) {
    override val providerLabel: String = "GitHub"
    override val supportsFileHistory: Boolean = true

    var config by mutableStateOf(GitHubSyncConfig())
    var activeDeviceSession by mutableStateOf<PendingGitHubDeviceSession?>(null)
    var conflictMessage by mutableStateOf<String?>(null)
    var conflictRequest by mutableStateOf<CloudUploadRequest?>(null)
    var conflictPath by mutableStateOf<String?>(null)
    var historyList by mutableStateOf<List<GitHubCommitEntry>?>(null)
    var historyTargetPath by mutableStateOf<String?>(null)
    private var pollJob: Job? = null
    private var clearSessionJob: Job? = null
    private var deviceFlowSeq = 0L

    private val client get() = GitHubSyncClient(config.accessToken, config.accountLogin, config.repoName, config.snapshotPath)

    suspend fun reload() {
        val seq = deviceFlowSeq
        val loadedCfg = withContext(Dispatchers.IO) { GitHubAuthStore.load(context) }
        val pending = withContext(Dispatchers.IO) { GitHubAuthStore.loadPendingDeviceSession(context) }
        config = loadedCfg
        loaded = true
        if (seq == deviceFlowSeq && pending != null && activeDeviceSession == null) {
            activeDeviceSession = pending
            ensurePolling(pending, immediate = true)
        }
    }

    private fun stopPollingLocked() {
        deviceFlowSeq++; pollJob?.cancel(); pollJob = null
    }

    fun cancelDeviceFlow(clearPersisted: Boolean = true, clearUiSession: Boolean = true) {
        if (clearPersisted) GitHubAuthStore.invalidateAuthEpoch()
        stopPollingLocked()
        if (clearUiSession) activeDeviceSession = null
        if (clearPersisted) {
            val previous = clearSessionJob
            clearSessionJob = scope.launch(Dispatchers.IO) {
                previous?.join()
                GitHubAuthStore.clearPendingDeviceSession(context)
            }
        }
    }

    private suspend fun cancelDeviceFlowAndClearPersisted() {
        GitHubAuthStore.invalidateAuthEpoch()
        stopPollingLocked()
        activeDeviceSession = null
        val pendingClear = clearSessionJob
        clearSessionJob = null
        pendingClear?.join()
        withContext(Dispatchers.IO) { GitHubAuthStore.clearPendingDeviceSession(context) }
    }

    fun resumePendingDeviceFlowIfAny(immediate: Boolean = true) {
        val cur = activeDeviceSession
        if (cur != null) {
            ensurePolling(cur, immediate = immediate)
        } else {
            val seq = deviceFlowSeq
            scope.launch {
                val restored = withContext(Dispatchers.IO) { GitHubAuthStore.loadPendingDeviceSession(context) }
                if (seq == deviceFlowSeq && restored != null && activeDeviceSession == null) {
                    activeDeviceSession = restored
                    ensurePolling(restored, immediate = immediate)
                }
            }
        }
    }

    private fun ensurePolling(session: PendingGitHubDeviceSession, immediate: Boolean) {
        if (pollJob?.isActive == true && !immediate) return
        stopPollingLocked()
        val seq = deviceFlowSeq
        val authEpoch = GitHubAuthStore.currentAuthEpoch()
        val cid = GitHubAuthStore.builtInClientId()
        if (cid.isBlank()) return
        pollJob = scope.launch {
            val res = pollGitHubDeviceFlow(
                session = session,
                immediateFirstPoll = immediate,
                pollFn = { devCode, iv -> GitHubSyncClient.pollDeviceAccessToken(cid, devCode, iv) },
                onAuthorized = { token ->
                    finishGitHubDeviceLogin(
                        context = context,
                        accessToken = token,
                        expectedEpoch = authEpoch,
                        isStillCurrent = { seq == deviceFlowSeq && authEpoch == GitHubAuthStore.currentAuthEpoch() }
                    )
                }
            )
            if (seq != deviceFlowSeq) return@launch
            activeDeviceSession = null; pollJob = null
            withContext(Dispatchers.IO) { GitHubAuthStore.clearPendingDeviceSession(context) }
            reload(); message = res
        }
    }

    fun clearConflict() {
        conflictMessage = null
        conflictRequest = null
        conflictPath = null
    }

    fun openUploadDialogFromConflict() = launchBusy {
        fetchRemoteFiles()
            .onSuccess {
                clearConflict()
                uploadFiles = it
            }
            .onFailure { message = it.message ?: "读取 $providerLabel 云端配置列表失败" }
    }

    override suspend fun fetchRemoteFiles(): Result<List<CloudRemoteFileEntry>> = client.listFiles()

    override suspend fun deleteRemoteEntry(entry: CloudRemoteFileEntry): Result<Unit> =
        client.deleteFile(entry.remoteId, entry.validator)

    override fun onConfirmUpload(req: CloudUploadRequest) = confirmUpload(req, forceOverwrite = false)

    override fun onSelectDownload(entry: CloudRemoteFileEntry) = download(null, entry.remoteId)

    override fun onOpenHistory(entry: CloudRemoteFileEntry) = loadHistory(entry.remoteId)

    private fun <T> launchIo(onDone: (T) -> Unit = {}, work: () -> T) = launchBusy {
        val result = withContext(Dispatchers.IO) { work() }
        onDone(result)
    }

    fun confirmUpload(req: CloudUploadRequest, forceOverwrite: Boolean) {
        val cfgSnapshot = config
        val targetPath = req.targetEntry?.remoteId ?: client.resolvePathForFileName(req.fileName)
        val expectedSha = if (req.overwrite) req.targetEntry?.validator.orEmpty() else ""
        launchIo(onDone = { (res, refreshedConfig) ->
            res.onSuccess { outcome ->
                when (outcome) {
                    is GitHubUploadOutcome.Success -> {
                        uploadFiles = null; clearConflict()
                        if (refreshedConfig != null) config = refreshedConfig
                        message = "已加密上传至 GitHub 私有库：${outcome.summary}"
                    }
                    is GitHubUploadOutcome.Conflict -> {
                        uploadFiles = null
                        conflictMessage = outcome.reason; conflictRequest = req; conflictPath = targetPath
                    }
                }
            }.onFailure { message = it.message ?: "GitHub 上传失败" }
        }) {
            val result = GitHubSyncClient.uploadEncryptedSnapshotBlocking(
                context, repository, cfgSnapshot, forceOverwrite, targetPath, req.overwrite, expectedSha
            )
            val refreshed = if (result.getOrNull() is GitHubUploadOutcome.Success) {
                GitHubAuthStore.load(context)
            } else {
                null
            }
            result to refreshed
        }
    }

    fun download(refSha: String? = null, targetPath: String? = null) {
        val cfgSnapshot = config
        launchIo(onDone = { res ->
            res.onSuccess {
                browseFiles = null; historyList = null; clearConflict(); pendingPreview = it
            }.onFailure { message = it.message ?: "GitHub 拉取失败" }
        }) { GitHubSyncClient.downloadAndPreviewSnapshotBlocking(cfgSnapshot, refSha, targetPath) }
    }

    fun loadHistory(targetPath: String? = null) = launchBusy {
        val resolved = targetPath ?: config.snapshotPath
        client.listHistoryCommits(pathOverride = resolved)
            .onSuccess { list ->
                if (list.isEmpty()) {
                    message = "该文件尚无 GitHub 历史快照记录"
                } else {
                    browseFiles = null; historyTargetPath = resolved; historyList = list
                }
            }
            .onFailure { message = it.message ?: "读取 GitHub 历史版本失败" }
    }

    fun startDeviceFlow() = launchBusy {
        cancelDeviceFlowAndClearPersisted()
        val seq = deviceFlowSeq
        val cid = GitHubAuthStore.builtInClientId()
        GitHubSyncClient.requestDeviceCode(cid)
            .onSuccess { code ->
                if (seq != deviceFlowSeq) return@onSuccess
                val session = PendingGitHubDeviceSession(
                    deviceCode = code.deviceCode,
                    userCode = code.userCode,
                    verificationUri = code.verificationUri,
                    expiresAtMs = System.currentTimeMillis() + code.expiresInSeconds * 1000L,
                    intervalSeconds = code.intervalSeconds
                )
                withContext(Dispatchers.IO) { GitHubAuthStore.savePendingDeviceSession(context, session) }
                activeDeviceSession = session
                copyCodeToClipboard(context, code.userCode)
                openUrlInExternalBrowser(context, code.verificationUri)
                ensurePolling(session, immediate = false)
            }
            .onFailure { if (seq == deviceFlowSeq) message = it.message ?: "无法发起 GitHub 一键登录" }
    }

    fun saveSettings(repo: String, path: String, phrase: String) {
        val validation = validateGitHubConfigInput(repo, path, phrase)
        if (!validation.canSave) {
            message = validation.firstError() ?: "GitHub 同步配置格式无效，请修正后再保存"
            return
        }
        val normalizedPath = validation.normalizedSnapshotPath
        launchIo(onDone = { (ok, refreshedConfig) ->
            if (ok && refreshedConfig != null) {
                config = refreshedConfig
                showConfigDialog = false
                message = "GitHub 同步配置与加密口令已安全保存"
            } else {
                message = "GitHub 配置保存失败，请检查系统密钥库状态"
            }
        }) {
            val saved = GitHubAuthStore.saveSettings(context, repo.trim(), normalizedPath, phrase)
            val refreshed = if (saved) GitHubAuthStore.load(context) else null
            saved to refreshed
        }
    }

    fun connectPat(pat: String) = launchBusy {
        cancelDeviceFlowAndClearPersisted()
        val expectedEpoch = GitHubAuthStore.currentAuthEpoch()
        val msg = withContext(Dispatchers.IO) {
            com.example.globalminusone.core.async.runCatchingCancellable {
                GitHubSyncClient.fetchAuthenticatedLoginBlocking(pat)
            }.fold(
                onFailure = { it.message ?: "GitHub 令牌校验失败" },
                onSuccess = { login ->
                    when (GitHubAuthStore.saveAuthIfEpochMatches(context, pat, login, expectedEpoch)) {
                        CloudAuthWriteOutcome.SAVED -> "已成功连接 GitHub 账号 @$login"
                        CloudAuthWriteOutcome.STALE_EPOCH -> "GitHub 授权状态已变更，已放弃写入旧令牌"
                        CloudAuthWriteOutcome.FAILED -> "GitHub 令牌加密保存失败，请检查系统密钥库状态"
                    }
                }
            )
        }
        config = withContext(Dispatchers.IO) { GitHubAuthStore.load(context) }
        message = msg
    }

    fun disconnect() = launchBusy {
        cancelDeviceFlowAndClearPersisted()
        val cleared = withContext(Dispatchers.IO) { GitHubAuthStore.clearAuth(context) }
        config = withContext(Dispatchers.IO) { GitHubAuthStore.load(context) }
        if (cleared) {
            showConfigDialog = false
            message = "已清除本机 GitHub 登录令牌"
        } else {
            AppRuntimeLogStore.warn(RuntimeLogCategory.BACKUP, "GITHUB_CLEAR_AUTH_FAIL", "清除 GitHub 令牌返回失败")
            message = "清除本机 GitHub 登录令牌失败，请检查存储或密钥库状态"
        }
    }
}

@Composable
internal fun GitHubSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val ctrl = remember(context, repository, scope) { GitHubSyncUiController(context, repository, scope) }
    val storeVersion by GitHubAuthStore.metadataVersion.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(ctrl, storeVersion) { ctrl.reload() }
    DisposableEffect(ctrl, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) ctrl.resumePendingDeviceFlowIfAny(immediate = true)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ctrl.cancelDeviceFlow(clearPersisted = false, clearUiSession = false)
        }
    }

    GitHubSyncOverviewBlock(ctrl, restoreGuard)
    if (ctrl.showConfigDialog) GitHubConfigDialog(ctrl)
    GitHubExtraDialogs(ctrl)
    CloudSyncDialogsHost("GitHub 加密同步", repository, ctrl, restoreGuard.restoreAllowed)
}

private fun resolveGitHubStatusLine(
    config: GitHubSyncConfig,
    activeDeviceSession: PendingGitHubDeviceSession?
): String = buildString {
    append(
        when {
            activeDeviceSession != null -> "等待浏览器授权（验证码 ${activeDeviceSession.userCode}）· 切回后自动完成"
            config.isReadyForSync -> "已登录 @${config.accountLogin} · ${config.repoName} · 端到端加密就绪"
            config.isAuthorized -> "已登录 @${config.accountLogin} · 待设置至少 6 位加密口令"
            config.credentialCorrupted -> "本机密钥库解密失败，请重新点击「一键登录」"
            else -> "未登录（任意 GitHub 账号一键登录，无需谷歌服务，自动创建私有同步库）"
        }
    )
    if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
}

@NonRestartableComposable
@Composable
private fun GitHubSyncOverviewBlock(ctrl: GitHubSyncUiController, restoreGuard: RestoreGuardSlice) {
    val config = ctrl.config
    val busy = ctrl.busy || !ctrl.loaded
    val restoreAllowed = restoreGuard.restoreAllowed
    CloudSyncOverviewBlock(
        title = "GitHub 端到端加密同步（推荐）",
        description = "本地 AES-256-GCM 加密后同步至专属私有仓库，支持多份配置共存（新建不覆盖或覆盖指定文件）与历史回滚。",
        statusLine = resolveGitHubStatusLine(config, ctrl.activeDeviceSession),
        blockedReason = if (config.isReadyForSync) resolveCloudRestoreBlockedReason(restoreGuard) else null
    ) {
        if (ctrl.activeDeviceSession != null) {
            SyncActionButton("立即检查登录", { ctrl.resumePendingDeviceFlowIfAny(immediate = true) }, enabled = !busy, style = SYNC_BTN_FILLED)
            SyncActionButton("查看验证码", { ctrl.showConfigDialog = true }, enabled = !busy)
            SyncActionButton("取消", { ctrl.cancelDeviceFlow(clearPersisted = true) }, enabled = !busy, style = SYNC_BTN_TEXT)
        } else if (!config.isAuthorized) {
            SyncActionButton("一键登录 / 配置", { ctrl.showConfigDialog = true }, enabled = !busy, style = SYNC_BTN_FILLED)
        } else {
            SyncActionButton("配置", { ctrl.showConfigDialog = true }, enabled = !busy)
            SyncActionButton("加密上传…", ctrl::openUploadDialog, enabled = !busy && config.isReadyForSync)
            SyncActionButton(
                "拉取恢复…", ctrl::openBrowseDialog, enabled = !busy && config.isReadyForSync && restoreAllowed
            )
            SyncActionButton(
                "历史", { ctrl.loadHistory(null) }, enabled = !busy && config.isReadyForSync && restoreAllowed,
                style = SYNC_BTN_TEXT
            )
        }
    }
}

@Composable
private fun GitHubConfigDialog(ctrl: GitHubSyncUiController) {
    val initial = ctrl.config
    val hasBuiltIn = remember { GitHubAuthStore.builtInClientId().isNotBlank() }
    var repoName by remember { mutableStateOf(initial.repoName) }
    var snapshotPath by remember { mutableStateOf(initial.snapshotPath) }
    var passphrase by remember { mutableStateOf(initial.encryptionPassphrase) }
    var showPatBox by remember { mutableStateOf(!hasBuiltIn) }
    var patInput by remember { mutableStateOf("") }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    val validation = validateGitHubConfigInput(repoName, snapshotPath, passphrase)
    val closeDialog = { if (!ctrl.busy) ctrl.showConfigDialog = false }

    WorkspaceDialogFrame(
        title = "GitHub 端到端加密同步",
        subtitle = if (initial.isAuthorized) "当前账号：@${initial.accountLogin}" else "专属私有库 · 本地加密后再上传",
        onDismiss = closeDialog,
        dismissOnClickOutside = !ctrl.busy,
        dismissButton = { SyncActionButton("关闭", closeDialog, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) },
        confirmButton = {
            SyncActionButton(
                "保存配置",
                {
                    attemptedSubmit = true
                    if (validation.canSave) ctrl.saveSettings(repoName, snapshotPath, passphrase)
                },
                enabled = !ctrl.busy,
                style = SYNC_BTN_FILLED
            )
        }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())
        ) {
            GitHubAuthControlSection(ctrl, hasBuiltIn) { confirmDisconnect = true }
            SyncTextField(
                passphrase, { passphrase = it }, "端到端加密口令（至少 6 位，多端需一致）",
                password = true, enabled = !ctrl.busy,
                errorText = if (attemptedSubmit || passphrase.isNotEmpty()) validation.passphraseError else null
            )
            SyncTextField(
                repoName, { repoName = it }, "私有同步仓库名（首次上传自动创建）",
                enabled = !ctrl.busy,
                errorText = validation.repoNameError
            )
            SyncTextField(
                snapshotPath, { snapshotPath = it }, "默认快照路径（同目录支持多文件）",
                enabled = !ctrl.busy,
                errorText = validation.snapshotPathError
            )
            GitHubPatSection(showPatBox, patInput, ctrl.busy, { showPatBox = !showPatBox }, { patInput = it }) {
                ctrl.connectPat(patInput)
            }
        }
    }
    if (confirmDisconnect) {
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "断开 GitHub 登录？",
                message = "将清除本机保存的 GitHub 登录令牌，后续同步需重新授权（私有同步仓库与云端快照不会被删除）。",
                confirmLabel = "确认断开",
                destructive = true,
                onConfirm = ctrl::disconnect
            ),
            busy = ctrl.busy,
            onDismiss = { confirmDisconnect = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun ColumnScope.GitHubAuthControlSection(
    ctrl: GitHubSyncUiController,
    hasBuiltIn: Boolean,
    onRequestDisconnect: () -> Unit
) {
    val deviceCode = ctrl.activeDeviceSession
    if (deviceCode != null) {
        Text("已自动复制 8 位设备码，请在浏览器粘贴确认授权（切回后自动检测）：", style = MaterialTheme.typography.bodySmall)
        Text(
            deviceCode.userCode, style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SyncActionButton("打开授权页", {
                if (!openUrlInExternalBrowser(ctrl.context, deviceCode.verificationUri)) {
                    ctrl.message = "请手动访问 ${deviceCode.verificationUri}"
                }
            }, enabled = !ctrl.busy, style = SYNC_BTN_FILLED)
            SyncActionButton("立即检查", { ctrl.resumePendingDeviceFlowIfAny(immediate = true) }, enabled = !ctrl.busy)
            SyncActionButton("复制码", {
                copyCodeToClipboard(ctrl.context, deviceCode.userCode)
                ctrl.message = "已复制设备验证码：${deviceCode.userCode}"
            }, enabled = !ctrl.busy)
            SyncActionButton("取消", { ctrl.cancelDeviceFlow(clearPersisted = true) }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (hasBuiltIn) {
                val label = if (ctrl.config.isAuthorized) "切换 GitHub 账号" else "GitHub 一键登录"
                SyncActionButton(label, ctrl::startDeviceFlow, enabled = !ctrl.busy, style = SYNC_BTN_FILLED)
            }
            if (ctrl.config.isAuthorized) {
                SyncActionButton("断开登录", onRequestDisconnect, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ColumnScope.GitHubPatSection(
    expanded: Boolean, patInput: String, busy: Boolean,
    onToggle: () -> Unit, onPatChange: (String) -> Unit, onConnect: () -> Unit
) {
    val toggleLabel = if (expanded) "收起 Fine-grained PAT 登录" else "高级：使用 Fine-grained PAT（仅限单库权限）"
    SyncActionButton(toggleLabel, onToggle, enabled = !busy, style = SYNC_BTN_TEXT)
    if (expanded) {
        SyncTextField(patInput, onPatChange, "GitHub Personal Access Token", password = true, enabled = !busy)
        SyncActionButton("校验并连接令牌", onConnect, enabled = !busy && patInput.isNotBlank())
    }
}

@Composable
private fun GitHubExtraDialogs(ctrl: GitHubSyncUiController) {
    GitHubConflictDialogHost(ctrl)
    GitHubHistoryDialogHost(ctrl)
}

@Composable
private fun GitHubConflictDialogHost(ctrl: GitHubSyncUiController) {
    var pendingForceOverwriteReq by remember { mutableStateOf<CloudUploadRequest?>(null) }
    ctrl.conflictMessage?.let { text ->
        val req = ctrl.conflictRequest
        val path = ctrl.conflictPath
        WorkspaceDialogFrame(
            title = "检测到远端文件冲突",
            onDismiss = {
                if (!ctrl.busy) {
                    pendingForceOverwriteReq = null
                    ctrl.clearConflict()
                }
            },
            dismissOnClickOutside = !ctrl.busy,
            scrollableContent = true,
            dismissButton = {
                SyncActionButton("另存为新文件", {
                    ctrl.openUploadDialogFromConflict()
                }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
            },
            confirmButton = {
                SyncActionButton(
                    "拉取远端", { ctrl.download(null, path) }, enabled = !ctrl.busy
                )
                if (req != null) {
                    SyncActionButton(
                        "强制覆盖", { pendingForceOverwriteReq = req },
                        enabled = !ctrl.busy, style = SYNC_BTN_FILLED
                    )
                }
            }
        ) { Text(text) }
    }
    pendingForceOverwriteReq?.let { req ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "确认强制覆盖 GitHub 远端快照？",
                message = "强制覆盖将直接替换远端最新提交的加密快照，可能导致其他设备的更改丢失（建议先拉取远端或另存为新文件）。确定继续覆盖吗？",
                confirmLabel = "确认强制覆盖",
                destructive = true,
                onConfirm = {
                    pendingForceOverwriteReq = null
                    ctrl.confirmUpload(req.copy(overwrite = true), forceOverwrite = true)
                }
            ),
            busy = ctrl.busy,
            onDismiss = { if (!ctrl.busy) pendingForceOverwriteReq = null }
        )
    }
}

@NonRestartableComposable
@Composable
private fun GitHubHistoryDialogHost(ctrl: GitHubSyncUiController) {
    ctrl.historyList?.let { commits ->
        val path = ctrl.historyTargetPath
        val closeHistory = { if (!ctrl.busy) ctrl.historyList = null }
        WorkspaceDialogFrame(
            title = "选择历史快照版本",
            subtitle = "${path?.substringAfterLast('/').orEmpty()} · 点击任意记录下载并预览恢复",
            onDismiss = closeHistory,
            dismissOnClickOutside = !ctrl.busy,
            confirmButton = {
                SyncActionButton("关闭", closeHistory, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
            }
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
            ) {
                commits.forEach { entry ->
                    com.example.globalminusone.ui.shared.GmoTonalButton(
                        onClick = { ctrl.download(entry.sha, path) },
                        enabled = !ctrl.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text("${entry.shortSha} · ${entry.dateIso.take(16).replace('T', ' ')}", fontWeight = FontWeight.Medium)
                            if (entry.message.isNotBlank()) {
                                Text(
                                    entry.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun copyCodeToClipboard(context: Context, userCode: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("GitHub Device Code", userCode))
}
