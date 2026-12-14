package com.example.globalminusone.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.system.update.AppUpdateChannel
import com.example.globalminusone.system.update.AppUpdateCheckResult
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.system.update.AppUpdateRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Lightweight online update card rendered inside AboutScreen (reuses GitHub Releases + 4-layer verification). */
@Composable
internal fun AppUpdateSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(context, scope) { AppUpdateCardState(context, scope) }
    var showChannelDialog by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }

    AppUpdateCardBody(
        prefs = state.prefs, checking = state.checking, statusText = state.statusText,
        availableRelease = state.availableRelease, downloading = state.downloadJob != null,
        progress = state.downloadProgress, downloadedApk = state.downloadedApk,
        onCheck = state::checkNow, onOpenChannel = { showChannelDialog = true },
        onToggleDaily = state::toggleDaily, onOpenMirror = { showMirrorDialog = true },
        onDownload = state::downloadRelease, onCancelDownload = state::cancelDownload,
        onInstallReady = { apk -> launchVerifiedApkInstall(context, apk) }
    )
    AppUpdateSettingsDialogs(
        prefs = state.prefs, showChannel = showChannelDialog, showMirror = showMirrorDialog,
        onDismissChannel = { showChannelDialog = false }, onDismissMirror = { showMirrorDialog = false },
        onSelectChannel = { ch -> state.selectChannel(ch); showChannelDialog = false },
        onSaveMirror = { raw -> if (state.saveMirror(raw)) showMirrorDialog = false }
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

    fun checkNow() {
        if (checking || downloadJob != null) return
        scope.launch {
            checking = true; downloadedApk = null
            statusText = "正在查询 ${prefs.channel.label} 最新版本…"
            runCatching { AppUpdateManager.checkForUpdate(context) }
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
                    if (err is CancellationException) throw err
                    val detail = err.message?.takeIf { it.isNotBlank() } ?: "请检查网络或配置 HTTPS 加速前缀"
                    statusText = if (detail.startsWith("检查更新失败")) detail else "检查失败：$detail"
                }
            checking = false
        }
    }

    fun downloadRelease(rel: AppUpdateRelease) {
        downloadProgress = 0f; downloadedApk = null
        downloadJob = scope.launch {
            statusText = "正在下载并校验 ${rel.apkAssetName}…"
            runCatching {
                AppUpdateManager.downloadAndVerifyApk(context, rel) { done, total ->
                    downloadProgress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                }
            }.onSuccess { apk ->
                downloadedApk = apk
                statusText = "已完成 SHA-256、包名防降级与签名证书四重校验，可安全安装"
                launchVerifiedApkInstall(context, apk)
            }.onFailure { err ->
                if (err is CancellationException) {
                    statusText = "已取消下载"; throw err
                }
                statusText = "下载或校验未通过：${err.message ?: "未知错误"}"
            }
            downloadJob = null
        }
    }

    fun cancelDownload() { downloadJob?.cancel() }
    fun toggleDaily(enabled: Boolean) { prefs = AppUpdateManager.savePreferences(context, autoCheckDaily = enabled) }
    fun selectChannel(ch: AppUpdateChannel) {
        prefs = AppUpdateManager.savePreferences(context, channel = ch)
        availableRelease = null; downloadedApk = null
    }
    fun saveMirror(raw: String): Boolean = runCatching {
        AppUpdateManager.savePreferences(context, rawMirrorPrefix = raw)
    }.onSuccess {
        prefs = it
        val msg = if (it.mirrorPrefix.isBlank()) "已恢复直连官方源" else "已保存 HTTPS 加速前缀"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }.onFailure {
        Toast.makeText(context, it.message ?: "代理地址格式无效", Toast.LENGTH_LONG).show()
    }.isSuccess
}

@Suppress("LongParameterList")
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
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            PreferenceItem(title = "在线检查更新", summary = if (checking) "正在连接 GitHub Releases…" else statusText, onClick = onCheck)
            PreferenceItem(title = "更新频道：${prefs.channel.label}", summary = prefs.channel.summary, onClick = onOpenChannel)
            PreferenceSwitchItem(
                title = "每日静默检查（仅红点提示）",
                summary = "仅在首页「关于」图标显示新版本红点，绝不自动弹窗或后台下载",
                checked = prefs.autoCheckDaily,
                onCheckedChange = onToggleDaily
            )
            PreferenceItem(
                title = "自定义下载加速代理（可选）",
                summary = prefs.mirrorPrefix.ifBlank { "未配置（直连官方 GitHub Releases，可填写自建 HTTPS 前缀）" },
                onClick = onOpenMirror
            )
            availableRelease?.let { rel ->
                AppUpdateReleasePanel(
                    release = rel, downloading = downloading, progress = progress, downloadedApk = downloadedApk,
                    onDownload = { onDownload(rel) }, onCancelDownload = onCancelDownload, onInstallReady = onInstallReady
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun AppUpdateSettingsDialogs(
    prefs: com.example.globalminusone.system.update.AppUpdatePreferences,
    showChannel: Boolean,
    showMirror: Boolean,
    onDismissChannel: () -> Unit,
    onDismissMirror: () -> Unit,
    onSelectChannel: (AppUpdateChannel) -> Unit,
    onSaveMirror: (String) -> Unit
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "${release.title} · $sizeLabel",
            fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary
        )
        if (release.notes.isNotBlank()) {
            Text(
                release.notes.take(600),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState())
            )
        }
        if (downloading) {
            if (progress > 0f) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                downloading -> SyncActionButton("取消下载", onCancelDownload)
                downloadedApk != null && downloadedApk.isFile ->
                    SyncActionButton("立即安装更新", { onInstallReady(downloadedApk) }, style = SYNC_BTN_FILLED)
                else -> SyncActionButton("下载并校验安装", onDownload, style = SYNC_BTN_FILLED)
            }
        }
    }
}

@Composable
private fun AppUpdateMirrorDialog(
    initialPrefix: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(initialPrefix) { mutableStateOf(initialPrefix) }
    WorkspaceDialogFrame(
        title = "自定义下载加速代理",
        subtitle = "留空则直连官方 GitHub；通过代理下载的安装包仍强制校验官方 SHA-256 与签名证书",
        onDismiss = onDismiss,
        confirmButton = { SyncActionButton("保存", { onSave(draft) }, style = SYNC_BTN_FILLED) },
        dismissButton = { SyncActionButton("取消", onDismiss, style = SYNC_BTN_TEXT) }
    ) {
        SyncTextField(draft, { draft = it }, "HTTPS 代理前缀（例如 https://your-proxy.example）")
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
