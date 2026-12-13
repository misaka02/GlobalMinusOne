package com.example.globalminusone.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.backup.CloudDownloadPreview
import com.example.globalminusone.data.backup.GitHubAuthStore
import com.example.globalminusone.data.backup.GitHubCommitEntry
import com.example.globalminusone.data.backup.GitHubDeviceCodeResponse
import com.example.globalminusone.data.backup.GitHubDevicePollOutcome
import com.example.globalminusone.data.backup.GitHubSyncClient
import com.example.globalminusone.data.backup.GitHubSyncConfig
import com.example.globalminusone.data.backup.GitHubUploadOutcome
import com.example.globalminusone.data.state.RestoreGuardSlice
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class GitHubSyncUiController(
    val context: Context,
    private val repository: MinusOneRepository,
    private val scope: CoroutineScope
) {
    var config by mutableStateOf(GitHubSyncConfig())
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var showConfigDialog by mutableStateOf(false)
    var activeDeviceCode by mutableStateOf<GitHubDeviceCodeResponse?>(null)
    var conflictMessage by mutableStateOf<String?>(null)
    var historyList by mutableStateOf<List<GitHubCommitEntry>?>(null)
    var pendingPreview by mutableStateOf<CloudDownloadPreview?>(null)
    var message by mutableStateOf<String?>(null)
    private var pollJob: Job? = null
    private var deviceFlowSeq = 0L

    suspend fun reload() {
        config = withContext(Dispatchers.IO) { GitHubAuthStore.load(context) }
        loaded = true
    }

    fun cancelDeviceFlow() {
        deviceFlowSeq++; pollJob?.cancel(); pollJob = null; activeDeviceCode = null
    }

    fun launchBusy(block: suspend () -> Unit) {
        if (!busy && loaded) {
            busy = true; scope.launch { try { block() } finally { busy = false } }
        }
    }

    private fun launchIo(onDone: (Any?) -> Unit = {}, work: () -> Any?) = launchBusy {
        val result = withContext(Dispatchers.IO) { work() }
        onDone(result)
    }

    fun upload(forceOverwrite: Boolean) = launchIo(onDone = { res ->
        @Suppress("UNCHECKED_CAST")
        (res as Result<GitHubUploadOutcome>).onSuccess { outcome ->
            when (outcome) {
                is GitHubUploadOutcome.Success -> {
                    config = GitHubAuthStore.load(context)
                    message = "已加密上传至 GitHub 私有库：${outcome.summary}"
                }
                is GitHubUploadOutcome.Conflict -> conflictMessage = outcome.reason
            }
        }.onFailure { message = it.message ?: "GitHub 上传失败" }
    }) { GitHubSyncClient.uploadEncryptedSnapshotBlocking(context, repository, config, forceOverwrite) }

    fun download(refSha: String? = null) = launchIo(onDone = { res ->
        @Suppress("UNCHECKED_CAST")
        (res as Result<CloudDownloadPreview>).onSuccess { historyList = null; pendingPreview = it }
            .onFailure { message = it.message ?: "GitHub 拉取失败" }
    }) { GitHubSyncClient.downloadAndPreviewSnapshotBlocking(config, refSha) }

    fun loadHistory() = launchBusy {
        GitHubSyncClient(config.accessToken, config.accountLogin, config.repoName, config.snapshotPath)
            .listHistoryCommits()
            .onSuccess { list ->
                if (list.isEmpty()) message = "GitHub 私有库中尚无历史快照记录" else historyList = list
            }
            .onFailure { message = it.message ?: "读取 GitHub 历史版本失败" }
    }

    fun startDeviceFlow() = launchBusy {
        cancelDeviceFlow()
        val seq = deviceFlowSeq
        val cid = GitHubAuthStore.builtInClientId()
        GitHubSyncClient.requestDeviceCode(cid)
            .onSuccess { code ->
                if (!showConfigDialog || seq != deviceFlowSeq) return@onSuccess
                activeDeviceCode = code
                copyCodeToClipboard(context, code.userCode)
                openUrlInExternalBrowser(context, code.verificationUri)
                pollJob = scope.launch {
                    val res = pollUntilGitHubAuthorized(context, cid, code)
                    if (seq != deviceFlowSeq) return@launch
                    activeDeviceCode = null; pollJob = null; reload(); message = res
                }
            }
            .onFailure { if (seq == deviceFlowSeq) message = it.message ?: "无法发起 GitHub 一键登录" }
    }

    fun saveSettings(repo: String, path: String, phrase: String) = launchIo(onDone = { ok ->
        if (ok == true) {
            config = GitHubAuthStore.load(context); showConfigDialog = false
            message = "GitHub 同步配置与加密口令已安全保存"
        } else {
            message = "GitHub 配置保存失败，请检查系统密钥库状态"
        }
    }) { GitHubAuthStore.saveSettings(context, repo, path, phrase) }

    fun connectPat(pat: String) {
        cancelDeviceFlow()
        launchIo(onDone = { msg ->
            config = GitHubAuthStore.load(context); message = msg as String
        }) {
            runCatching { GitHubSyncClient.fetchAuthenticatedLoginBlocking(pat) }.fold(
                onFailure = { it.message ?: "GitHub 令牌校验失败" },
                onSuccess = { login ->
                    if (GitHubAuthStore.saveAuth(context, pat, login)) "已成功连接 GitHub 账号 @$login"
                    else "GitHub 令牌加密保存失败，请检查系统密钥库状态"
                }
            )
        }
    }

    fun disconnect() {
        cancelDeviceFlow()
        launchIo(onDone = {
            config = GitHubAuthStore.load(context); showConfigDialog = false; message = "已清除本机 GitHub 登录令牌"
        }) { GitHubAuthStore.clearAuth(context) }
    }

    fun copyAndNotify(code: String) {
        copyCodeToClipboard(context, code); message = "已复制设备验证码：$code"
    }

    fun openVerify(url: String) {
        if (!openUrlInExternalBrowser(context, url)) message = "请手动访问 $url"
    }
}

@Composable
internal fun GitHubSyncEntry(repository: MinusOneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreGuard by repository.collectStateSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
    val ctrl = remember(context, repository, scope) { GitHubSyncUiController(context, repository, scope) }
    val storeVersion by GitHubAuthStore.metadataVersion.collectAsState()

    LaunchedEffect(ctrl, storeVersion) { ctrl.reload() }
    DisposableEffect(ctrl) { onDispose { ctrl.cancelDeviceFlow() } }

    GitHubSyncOverviewBlock(ctrl, restoreGuard.restoreAllowed)
    if (ctrl.showConfigDialog) GitHubConfigDialog(ctrl)
    GitHubExtraDialogs(ctrl)
    CloudSyncRestoreAndMessageDialogs(
        dialogTitle = "GitHub 加密同步", repository = repository, pendingPreview = ctrl.pendingPreview,
        message = ctrl.message, busy = ctrl.busy, restoreAllowed = restoreGuard.restoreAllowed,
        onDismissPreview = { if (!ctrl.busy) ctrl.pendingPreview = null },
        onConfirmRestore = { sel ->
            val preview = ctrl.pendingPreview ?: return@CloudSyncRestoreAndMessageDialogs
            ctrl.launchBusy {
                ctrl.message = executeCloudSnapshotRestore(context, repository, preview, sel, "GitHub") {
                    ctrl.pendingPreview = null
                }
            }
        },
        onDismissMessage = { ctrl.message = null }
    )
}

@NonRestartableComposable
@Composable
private fun GitHubSyncOverviewBlock(ctrl: GitHubSyncUiController, restoreAllowed: Boolean) {
    val config = ctrl.config
    val busy = ctrl.busy || !ctrl.loaded
    val statusLine = buildString {
        append(
            when {
                config.isReadyForSync -> "已登录 @${config.accountLogin} · ${config.repoName} · 端到端加密就绪"
                config.isAuthorized -> "已登录 @${config.accountLogin} · 待设置至少 6 位加密口令"
                else -> "未登录（任意 GitHub 账号一键登录，无需谷歌服务，自动创建私有同步库）"
            }
        )
        if (config.lastSyncSummary.isNotBlank()) append(" · ${config.lastSyncSummary}")
    }
    CloudSyncOverviewBlock(
        title = "GitHub 端到端加密同步（推荐）",
        description = "本地 AES-256-GCM 加密后同步至您账号下的专属私有仓库，自带多端冲突检测与 Git 历史版本回滚。",
        statusLine = statusLine
    ) {
        if (!config.isAuthorized) {
            SyncActionButton("一键登录 / 配置", { ctrl.showConfigDialog = true }, enabled = !busy, style = SYNC_BTN_FILLED)
        } else {
            SyncActionButton("配置", { ctrl.showConfigDialog = true }, enabled = !busy)
            SyncActionButton("加密上传", { ctrl.upload(false) }, enabled = !busy && config.isReadyForSync)
            SyncActionButton("拉取恢复…", { ctrl.download(null) }, enabled = !busy && config.isReadyForSync && restoreAllowed)
            SyncActionButton(
                "历史", { ctrl.loadHistory() }, enabled = !busy && config.isReadyForSync && restoreAllowed,
                style = SYNC_BTN_TEXT
            )
        }
    }
}

@Composable
private fun GitHubConfigDialog(ctrl: GitHubSyncUiController) {
    val initial = ctrl.config
    val hasBuiltIn = remember { GitHubAuthStore.builtInClientId().isNotBlank() }
    var repoName by remember(initial.repoName) { mutableStateOf(initial.repoName) }
    var snapshotPath by remember(initial.snapshotPath) { mutableStateOf(initial.snapshotPath) }
    var passphrase by remember(initial.encryptionPassphrase) { mutableStateOf(initial.encryptionPassphrase) }
    var showPatBox by remember { mutableStateOf(!hasBuiltIn) }
    var patInput by remember { mutableStateOf("") }
    val closeDialog = { ctrl.cancelDeviceFlow(); ctrl.showConfigDialog = false }

    WorkspaceDialogFrame(
        title = "GitHub 端到端加密同步",
        subtitle = if (initial.isAuthorized) "当前账号：@${initial.accountLogin}" else "专属私有库 · 本地加密后再上传",
        onDismiss = closeDialog,
        dismissButton = { SyncActionButton("关闭", closeDialog, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) },
        confirmButton = {
            SyncActionButton(
                "保存配置", { ctrl.saveSettings(repoName, snapshotPath, passphrase) },
                enabled = !ctrl.busy, style = SYNC_BTN_FILLED
            )
        }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())
        ) {
            GitHubAuthControlSection(ctrl, hasBuiltIn)
            SyncTextField(passphrase, { passphrase = it }, "端到端加密口令（至少 6 位，多端需一致）", password = true)
            SyncTextField(repoName, { repoName = it }, "私有同步仓库名（首次上传自动创建）")
            SyncTextField(snapshotPath, { snapshotPath = it }, "快照路径")
            GitHubPatSection(showPatBox, patInput, ctrl.busy, { showPatBox = !showPatBox }, { patInput = it }) {
                ctrl.connectPat(patInput)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ColumnScope.GitHubAuthControlSection(ctrl: GitHubSyncUiController, hasBuiltIn: Boolean) {
    val deviceCode = ctrl.activeDeviceCode
    if (deviceCode != null) {
        Text("已自动复制 8 位设备码，请在浏览器粘贴确认授权：", style = MaterialTheme.typography.bodySmall)
        Text(
            deviceCode.userCode, style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SyncActionButton("复制码", { ctrl.copyAndNotify(deviceCode.userCode) })
            SyncActionButton("打开授权页", { ctrl.openVerify(deviceCode.verificationUri) }, style = SYNC_BTN_FILLED)
            SyncActionButton("取消", ctrl::cancelDeviceFlow, style = SYNC_BTN_TEXT)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasBuiltIn) {
                val label = if (ctrl.config.isAuthorized) "切换 GitHub 账号" else "GitHub 一键登录"
                SyncActionButton(label, ctrl::startDeviceFlow, enabled = !ctrl.busy, style = SYNC_BTN_FILLED)
            }
            if (ctrl.config.isAuthorized) {
                SyncActionButton("断开登录", ctrl::disconnect, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
            }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ColumnScope.GitHubPatSection(
    expanded: Boolean, patInput: String, busy: Boolean,
    onToggle: () -> Unit, onPatChange: (String) -> Unit, onConnect: () -> Unit
) {
    val toggleLabel = if (expanded) "收起 Fine-grained PAT 登录" else "高级：使用 Fine-grained PAT（仅限单库权限）"
    SyncActionButton(toggleLabel, onToggle, style = SYNC_BTN_TEXT)
    if (expanded) {
        SyncTextField(patInput, onPatChange, "GitHub Personal Access Token", password = true)
        SyncActionButton("校验并连接令牌", onConnect, enabled = !busy && patInput.isNotBlank())
    }
}

@NonRestartableComposable
@Composable
private fun GitHubExtraDialogs(ctrl: GitHubSyncUiController) {
    ctrl.conflictMessage?.let { text ->
        WorkspaceDialogFrame(
            title = "检测到远端同步冲突", onDismiss = { ctrl.conflictMessage = null },
            dismissButton = {
                SyncActionButton("取消", { ctrl.conflictMessage = null }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT)
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SyncActionButton(
                        "拉取远端", { ctrl.conflictMessage = null; ctrl.download(null) }, enabled = !ctrl.busy
                    )
                    SyncActionButton(
                        "覆盖上传", { ctrl.conflictMessage = null; ctrl.upload(true) },
                        enabled = !ctrl.busy, style = SYNC_BTN_FILLED
                    )
                }
            }
        ) { Text(text) }
    }
    ctrl.historyList?.let { commits ->
        WorkspaceDialogFrame(
            title = "选择历史快照版本", subtitle = "点击任意提交记录下载并预览恢复",
            onDismiss = { ctrl.historyList = null },
            confirmButton = { SyncActionButton("关闭", { ctrl.historyList = null }, enabled = !ctrl.busy, style = SYNC_BTN_TEXT) }
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
            ) {
                commits.forEach { entry ->
                    OutlinedButton(onClick = { ctrl.download(entry.sha) }, enabled = !ctrl.busy, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text("${entry.shortSha} · ${entry.dateIso.take(16).replace('T', ' ')}", fontWeight = FontWeight.Medium)
                            if (entry.message.isNotBlank()) {
                                Text(entry.message, style = MaterialTheme.typography.bodySmall, maxLines = 1)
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

private suspend fun pollUntilGitHubAuthorized(
    context: Context, clientId: String, code: GitHubDeviceCodeResponse
): String {
    val deadline = System.currentTimeMillis() + code.expiresInSeconds * 1000L
    var intervalSec = code.intervalSeconds
    var outcomeMessage: String? = null
    while (outcomeMessage == null && System.currentTimeMillis() < deadline && currentCoroutineContext().isActive) {
        delay(intervalSec * 1000L)
        val poll = GitHubSyncClient.pollDeviceAccessToken(clientId, code.deviceCode, intervalSec)
        outcomeMessage = poll.fold(
            onFailure = { it.message ?: "GitHub 授权轮询失败" },
            onSuccess = { outcome ->
                when (outcome) {
                    GitHubDevicePollOutcome.Pending -> null
                    is GitHubDevicePollOutcome.SlowDown -> { intervalSec = outcome.nextIntervalSeconds; null }
                    GitHubDevicePollOutcome.Expired -> "GitHub 设备验证码已过期，请重新点击一键登录"
                    GitHubDevicePollOutcome.Denied -> "您已取消 GitHub 授权"
                    is GitHubDevicePollOutcome.Authorized -> finishGitHubDeviceLogin(context, outcome.accessToken)
                }
            }
        )
    }
    return outcomeMessage ?: "GitHub 授权等待超时，请重试"
}

private suspend fun finishGitHubDeviceLogin(context: Context, accessToken: String): String {
    val login = GitHubSyncClient.fetchAuthenticatedLogin(accessToken).getOrElse { err ->
        return err.message ?: "获取 GitHub 账号信息失败"
    }
    val ok = withContext(Dispatchers.IO) { GitHubAuthStore.saveAuth(context, accessToken, login) }
    return if (ok) "GitHub 登录成功（@$login），请确认已设置 6 位以上加密口令"
    else "GitHub 令牌加密保存失败，请检查系统密钥库状态"
}
