package com.example.globalminusone.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.system.update.AppUpdateChannel
import com.example.globalminusone.system.update.AppUpdateCheckResult
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.system.update.AppUpdateRelease
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Lightweight online update card rendered inside AboutScreen (reuses GitHub Releases + 4-layer verification). */
@Composable
internal fun AppUpdateSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(context, scope) { AppUpdateCardState(context, scope) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.refreshOnResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var showChannelDialog by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }

    AppUpdateCardBody(
        prefs = state.prefs, checking = state.checking, statusText = state.statusText,
        availableRelease = state.availableRelease, downloading = state.downloadJob != null,
        progress = state.downloadProgress, downloadedApk = state.downloadedApk,
        onCheck = state::checkNow, onOpenChannel = { showChannelDialog = true },
        onToggleDaily = state::toggleDaily, onOpenMirror = { showMirrorDialog = true },
        onDownload = state::downloadRelease, onCancelDownload = state::cancelDownload,
        onInstallReady = state::installDownloadedApk
    )
    AppUpdateSettingsDialogs(
        prefs = state.prefs, showChannel = showChannelDialog, showMirror = showMirrorDialog,
        onDismissChannel = { showChannelDialog = false }, onDismissMirror = { showMirrorDialog = false },
        onSelectChannel = { ch -> state.selectChannel(ch); showChannelDialog = false },
        onSaveMirror = { raw ->
            state.saveMirror(raw).also { err -> if (err == null) showMirrorDialog = false }
        }
    )
}

private class AppUpdateCardState(
    private val context: Context,
    private val scope: kotlinx.coroutines.CoroutineScope
) {
    var prefs by mutableStateOf(AppUpdateManager.loadPreferences(context))
    var checking by mutableStateOf(false)
    var statusText by mutableStateOf("支持直连 GitHub Releases 检查更新，下载后校验 SHA-256 与同源签名。")
    var availableRelease by mutableStateOf<AppUpdateRelease?>(null)
    var downloadJob by mutableStateOf<Job?>(null)
    var downloadProgress by mutableFloatStateOf(0f)
    var downloadedApk by mutableStateOf<File?>(null)
    private var resumeApkVerifyJob: Job? = null
    private var installVerifyJob: Job? = null

    fun checkNow() {
        if (checking || downloadJob != null) return
        scope.launch {
            checking = true; downloadedApk = null
            statusText = "正在查询 ${prefs.channel.label} 最新版本…"
            try {
                runCatchingCancellable { AppUpdateManager.checkForUpdate(context) }
                    .onSuccess { res ->
                        when (res) {
                            is AppUpdateCheckResult.UpdateAvailable -> {
                                availableRelease = res.release
                                statusText = "发现新版本 v${res.release.versionName}（${res.release.tagName}）"
                            }
                            is AppUpdateCheckResult.UpToDate -> {
                                availableRelease = null
                                statusText = "当前已是最新版本（v${res.currentVersion}）"
                            }
                        }
                        prefs = AppUpdateManager.loadPreferences(context)
                    }
                    .onFailure { err ->
                        val detail = err.message?.takeIf { it.isNotBlank() } ?: "请检查网络或配置 HTTPS 加速前缀"
                        statusText = if (detail.startsWith("检查更新失败")) detail else "检查失败：$detail"
                    }
            } finally {
                checking = false
            }
        }
    }

    fun downloadRelease(rel: AppUpdateRelease) {
        if (checking || downloadJob?.isActive == true) return
        downloadProgress = 0f; downloadedApk = null
        downloadJob = scope.launch {
            val currentJob = coroutineContext[Job]
            statusText = "正在下载并校验 ${rel.apkAssetName}…"
            try {
                runCatchingCancellable {
                    AppUpdateManager.downloadAndVerifyApk(context, rel) { done, total ->
                        downloadProgress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                    }
                }.onSuccess { apk ->
                    downloadedApk = apk
                    statusText = "已完成 SHA-256、包名防降级与签名证书四重校验，可安全安装"
                    launchVerifiedApkInstall(context, apk)
                }.onFailure { err ->
                    statusText = "下载或校验未通过：${err.message ?: "未知错误"}"
                }
            } catch (cancelled: CancellationException) {
                statusText = "已取消下载"
                throw cancelled
            } finally {
                if (downloadJob === currentJob) downloadJob = null
            }
        }
    }

    fun refreshOnResume() {
        prefs = AppUpdateManager.loadPreferences(context)
        val candidate = downloadedApk ?: return
        resumeApkVerifyJob?.cancel()
        resumeApkVerifyJob = scope.launch {
            val exists = withContext(Dispatchers.IO) { candidate.isFile }
            if (!exists && downloadedApk === candidate) {
                downloadedApk = null
            }
        }
    }

    fun installDownloadedApk(apk: File) {
        if (checking || downloadJob?.isActive == true || installVerifyJob?.isActive == true) return
        installVerifyJob = scope.launch {
            val exists = withContext(Dispatchers.IO) { apk.isFile }
            if (exists) {
                launchVerifiedApkInstall(context, apk)
            } else {
                if (downloadedApk === apk) downloadedApk = null
                statusText = "已下载的安装包已被清理，请重新下载"
                Toast.makeText(context, "安装包已不存在，请重新下载", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun cancelDownload() { downloadJob?.cancel() }
    fun toggleDaily(enabled: Boolean) {
        scope.launch {
            runCatchingCancellable { AppUpdateManager.savePreferencesAsync(context, autoCheckDaily = enabled) }
                .onSuccess { prefs = it }
                .onFailure { Toast.makeText(context, it.message ?: "保存更新配置失败", Toast.LENGTH_LONG).show() }
        }
    }
    fun selectChannel(ch: AppUpdateChannel) {
        scope.launch {
            runCatchingCancellable { AppUpdateManager.savePreferencesAsync(context, channel = ch) }
                .onSuccess {
                    prefs = it
                    availableRelease = null; downloadedApk = null
                }
                .onFailure { Toast.makeText(context, it.message ?: "切换更新通道失败", Toast.LENGTH_LONG).show() }
        }
    }
    fun saveMirror(raw: String): String? = runCatching {
        com.example.globalminusone.system.update.GitHubReleaseApiClient.normalizeMirrorPrefix(raw)
    }.fold(
        onSuccess = { normalized ->
            scope.launch {
                runCatchingCancellable { AppUpdateManager.savePreferencesAsync(context, rawMirrorPrefix = normalized) }
                    .onSuccess {
                        prefs = it
                        val msg = if (it.mirrorPrefix.isBlank()) "已恢复直连官方源" else "已保存 HTTPS 加速前缀"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                    .onFailure {
                        val errMsg = it.message?.takeIf { m -> m.isNotBlank() } ?: "代理地址保存失败"
                        Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                    }
            }
            null
        },
        onFailure = {
            val errMsg = it.message?.takeIf { m -> m.isNotBlank() } ?: "代理地址格式无效"
            Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
            errMsg
        }
    )
}

@NonRestartableComposable
@Composable
private fun AppUpdateCardBody(
    prefs: com.example.globalminusone.system.update.AppUpdatePreferences,
    checking: Boolean,
    statusText: String,
    availableRelease: AppUpdateRelease?,
    downloading: Boolean,
    progress: Float,
    downloadedApk: File?,
    onCheck: () -> Unit,
    onOpenChannel: () -> Unit,
    onToggleDaily: (Boolean) -> Unit,
    onOpenMirror: () -> Unit,
    onDownload: (AppUpdateRelease) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReady: (File) -> Unit
) {
    val colors = GmoTheme.colors
    val busy = checking || downloading
    GmoSectionCard(
        modifier = Modifier.padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 6.dp),
        contentPadding = PaddingValues(vertical = 6.dp),
        contentSpacing = 0.dp,
        colors = colors
    ) {
        PreferenceItem(
            title = "在线检查更新",
            summary = if (checking) "正在连接 GitHub Releases…" else statusText,
            enabled = !busy,
            onClick = onCheck
        )
        if (checking) {
            LinearProgressIndicator(
                color = colors.accent,
                trackColor = colors.surfaceTrack,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
        PreferenceItem(
            title = "更新频道：${prefs.channel.label}",
            summary = prefs.channel.summary,
            enabled = !busy,
            onClick = onOpenChannel
        )
        GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
        PreferenceSwitchItem(
            title = "每日静默检查（仅红点提示）",
            summary = "仅在首页「关于」显示红点，不自动弹窗或下载",
            checked = prefs.autoCheckDaily,
            onCheckedChange = onToggleDaily
        )
        GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
        PreferenceItem(
            title = "自定义下载加速代理（可选）",
            summary = prefs.mirrorPrefix.ifBlank { "未配置（直连 GitHub Releases）" },
            enabled = !busy,
            onClick = onOpenMirror
        )
        availableRelease?.let { rel ->
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            AppUpdateReleasePanel(
                release = rel, checking = checking, downloading = downloading, progress = progress, downloadedApk = downloadedApk,
                onDownload = { onDownload(rel) }, onCancelDownload = onCancelDownload, onInstallReady = onInstallReady
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun AppUpdateSettingsDialogs(
    prefs: com.example.globalminusone.system.update.AppUpdatePreferences,
    showChannel: Boolean,
    showMirror: Boolean,
    onDismissChannel: () -> Unit,
    onDismissMirror: () -> Unit,
    onSelectChannel: (AppUpdateChannel) -> Unit,
    onSaveMirror: (String) -> String?
) {
    if (showChannel) {
        val channels = AppUpdateChannel.entries
        SingleChoiceDialog(
            title = "选择更新频道",
            options = channels.map { "${it.label} · ${it.summary}" },
            selectedIndex = channels.indexOf(prefs.channel),
            onSelect = { onSelectChannel(channels[it]) },
            onDismiss = onDismissChannel
        )
    }
    if (showMirror) {
        AppUpdateMirrorDialog(prefs.mirrorPrefix, onDismissMirror, onSaveMirror)
    }
}

@NonRestartableComposable
@Composable
private fun AppUpdateReleasePanel(
    release: AppUpdateRelease,
    checking: Boolean,
    downloading: Boolean,
    progress: Float,
    downloadedApk: File?,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReady: (File) -> Unit
) {
    val sizeLabel = if (release.apkSizeBytes > 0L) {
        String.format(Locale.ROOT, "%.2f MB", release.apkSizeBytes / (1024f * 1024f))
    } else {
        "体积下载时确认"
    }
    val colors = GmoTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "${release.title} · $sizeLabel",
            fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText
        )
        if (release.notes.isNotBlank()) {
            Text(
                release.notes.take(600),
                fontSize = 12.sp, color = colors.textSecondary,
                modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState())
            )
        }
        if (downloading) {
            if (progress > 0f) {
                LinearProgressIndicator(
                    progress = { progress },
                    color = colors.accent,
                    trackColor = colors.surfaceTrack,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(
                    color = colors.accent,
                    trackColor = colors.surfaceTrack,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                downloading -> SyncActionButton("取消下载", onCancelDownload)
                downloadedApk != null ->
                    SyncActionButton("立即安装更新", { onInstallReady(downloadedApk) }, enabled = !checking, style = SYNC_BTN_FILLED)
                else -> SyncActionButton("下载并校验安装", onDownload, enabled = !checking && !downloading, style = SYNC_BTN_FILLED)
            }
        }
    }
}

@Composable
private fun AppUpdateMirrorDialog(
    initialPrefix: String,
    onDismiss: () -> Unit,
    onSave: (String) -> String?
) {
    var draft by remember(initialPrefix) { mutableStateOf(initialPrefix) }
    var errorMessage by remember(initialPrefix) { mutableStateOf<String?>(null) }
    WorkspaceDialogFrame(
        title = "自定义下载加速代理",
        subtitle = "留空则直连官方 GitHub；通过代理下载的安装包仍强制校验官方 SHA-256 与签名证书",
        onDismiss = onDismiss,
        scrollableContent = true,
        confirmButton = {
            SyncActionButton("保存", { errorMessage = onSave(draft) }, style = SYNC_BTN_FILLED)
        },
        dismissButton = { SyncActionButton("取消", onDismiss, style = SYNC_BTN_TEXT) }
    ) {
        SyncTextField(draft, { draft = it; errorMessage = null }, "HTTPS 代理前缀（例如 https://your-proxy.example）")
        errorMessage?.let { err ->
            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun launchVerifiedApkInstall(context: Context, apkFile: File) {
    if (!AppUpdateManager.canRequestPackageInstalls(context)) {
        Toast.makeText(context, "请先授予「安装未知应用」权限，授权后返回点击安装", Toast.LENGTH_LONG).show()
        startActivitySafely(context, AppUpdateManager.createUnknownSourcesSettingsIntent(context))
        return
    }
    startActivitySafely(
        context = context,
        intent = AppUpdateManager.createInstallApkIntent(context, apkFile),
        failureMessage = "未能调起系统安装器，请检查系统安全限制"
    )
}
