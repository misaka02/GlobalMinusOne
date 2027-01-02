package com.example.globalminusone.ui.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.storage.GitHubMirrorPrefixStore
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.screenassistant.NativeOcrRunner
import com.example.globalminusone.screenassistant.OcrModelPack
import com.example.globalminusone.screenassistant.OcrModelStore
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class OcrPackSwitchOutcome(
    val succeeded: Boolean,
    val message: String
)

internal fun resolveOcrPackSwitchOutcome(
    packTitle: String,
    saved: Boolean,
    actionVerb: String
): OcrPackSwitchOutcome = if (saved) {
    val msg = when (actionVerb) {
        "切换" -> "已切换为 $packTitle"
        "下载" -> "已下载并启用 $packTitle"
        "导入" -> "已导入并启用「$packTitle」"
        else -> "已启用 $packTitle"
    }
    OcrPackSwitchOutcome(succeeded = true, message = msg)
} else {
    val msg = when (actionVerb) {
        "切换" -> "切换模型「$packTitle」失败，当前配置未变更"
        "下载" -> "已下载「$packTitle」，但保存启用配置失败，请检查存储或布局锁定状态"
        "导入" -> "已导入「$packTitle」，但保存启用配置失败，请检查存储或布局锁定状态"
        else -> "启用模型「$packTitle」失败，当前配置未变更"
    }
    OcrPackSwitchOutcome(succeeded = false, message = msg)
}

internal data class OcrInventorySnapshot(
    val store: OcrModelStore,
    val nativeInv: OcrModelStore.NativeInventory,
    val models: List<OcrModelPack>,
    val readyMap: Map<String, Boolean>
)

internal class OcrInventoryReloadGate {
    private var latestRequestToken: Long = 0L

    fun beginReload(): Long {
        latestRequestToken += 1L
        return latestRequestToken
    }

    fun shouldApply(token: Long): Boolean = token == latestRequestToken
}

internal class OcrTaskSlotCoordinator(private val scope: CoroutineScope) {
    companion object {
        const val BUSY_REJECTION_MESSAGE = "当前有 OCR 任务正在执行，请稍候再试"
    }

    private var activeJob by mutableStateOf<Job?>(null)
    @Volatile
    private var activeToken: Long = 0L

    var downloadProgress by mutableStateOf<Float?>(null)
        private set
    var progressText by mutableStateOf("")
        private set
    var statusText by mutableStateOf("")
    var statusIsError by mutableStateOf(false)

    val isBusy: Boolean get() = activeJob?.isActive == true

    fun reportStatus(message: String, isError: Boolean = false) {
        statusText = message
        statusIsError = isError
    }

    fun launch(block: suspend (reportProgress: (Float?, String) -> Unit) -> String): Boolean =
        launchWithOutcome { reportProgress ->
            val msg = block(reportProgress)
            false to msg
        }

    fun launchOrReportBusy(
        busyMessage: String = BUSY_REJECTION_MESSAGE,
        block: suspend (reportProgress: (Float?, String) -> Unit) -> String
    ): Boolean = launch(block).also { started ->
        if (!started) reportStatus(busyMessage, isError = true)
    }

    fun launchWithOutcomeOrReportBusy(
        busyMessage: String = BUSY_REJECTION_MESSAGE,
        block: suspend (reportProgress: (Float?, String) -> Unit) -> Pair<Boolean, String>
    ): Boolean = launchWithOutcome(block).also { started ->
        if (!started) reportStatus(busyMessage, isError = true)
    }

    fun launchWithOutcome(
        block: suspend (reportProgress: (Float?, String) -> Unit) -> Pair<Boolean, String>
    ): Boolean {
        if (activeJob?.isActive == true) return false
        val myToken = activeToken + 1L
        activeToken = myToken
        statusText = ""
        statusIsError = false
        progressText = ""
        downloadProgress = null
        val reportProgress: (Float?, String) -> Unit = { frac, text ->
            if (activeToken == myToken) {
                downloadProgress = frac
                progressText = text
            }
        }
        val launched = scope.launch {
            try {
                val (isErr, result) = runCatchingCancellable { block(reportProgress) }.getOrElse { err ->
                    true to (err.message ?: "OCR 操作失败")
                }
                if (activeToken == myToken) {
                    statusIsError = isErr
                    statusText = result
                }
            } catch (c: CancellationException) {
                if (activeToken == myToken) {
                    statusIsError = false
                    statusText = "操作已取消"
                }
                throw c
            } finally {
                if (activeToken == myToken) {
                    progressText = ""
                    downloadProgress = null
                    activeJob = null
                }
            }
        }
        if (activeToken == myToken) {
            activeJob = launched
        }
        return true
    }

    fun cancel() {
        val job = activeJob ?: return
        activeToken += 1L
        activeJob = null
        progressText = ""
        downloadProgress = null
        statusIsError = false
        statusText = "操作已取消"
        job.cancel()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OcrEngineSettingsCard(
    config: ScreenAssistantConfig,
    allowRootPrivilege: Boolean,
    probeNonce: Int,
    onSelectPack: (String) -> Boolean
) {
    val colors = GmoTheme.colors
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var store by remember { mutableStateOf<OcrModelStore?>(null) }
    var nativeInv by remember { mutableStateOf<OcrModelStore.NativeInventory?>(null) }
    var models by remember { mutableStateOf<List<OcrModelPack>>(emptyList()) }
    var readyMap by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    val taskSlot = remember(scope) { OcrTaskSlotCoordinator(scope) }
    val reloadGate = remember { OcrInventoryReloadGate() }

    var showMirrorDialog by remember { mutableStateOf(false) }
    var mirrorInput by remember { mutableStateOf(GitHubMirrorPrefixStore.getMirrorPrefix(app)) }
    var mirrorDialogError by remember { mutableStateOf<String?>(null) }
    var showImportOnnxDialog by remember { mutableStateOf(false) }
    var importOnnxError by remember { mutableStateOf<String?>(null) }
    var confirmDeleteEngine by remember { mutableStateOf(false) }
    var pendingDeleteModel by remember { mutableStateOf<OcrModelPack?>(null) }
    var importRecUri by remember { mutableStateOf<Uri?>(null) }
    var importDetUri by remember { mutableStateOf<Uri?>(null) }
    var importDictUri by remember { mutableStateOf<Uri?>(null) }
    var importTitle by remember { mutableStateOf("") }

    suspend fun reloadAll() {
        val token = reloadGate.beginReload()
        val currentStore = store
        val snapshot = withContext(Dispatchers.IO) {
            val s = currentStore ?: OcrModelStore(app)
            val n = s.nativeInventory()
            val all = s.allModels()
            val rMap = all.associate { it.id to s.isModelReady(it.id) }
            OcrInventorySnapshot(store = s, nativeInv = n, models = all, readyMap = rMap)
        }
        if (!reloadGate.shouldApply(token)) return
        store = snapshot.store
        nativeInv = snapshot.nativeInv
        models = snapshot.models
        readyMap = snapshot.readyMap
    }

    LaunchedEffect(app, probeNonce) {
        reloadAll()
    }

    val importNativeZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            taskSlot.launchOrReportBusy { reportProgress ->
                reportProgress(null, "正在校验并导入 ARM64 原生引擎…")
                val rec = (store ?: OcrModelStore(app)).importNativeRuntimeArchive(uri)
                reloadAll()
                "已导入原生引擎 ${formatNativeVersionLabel(rec.version)}（ORT ${rec.ortVersion}）"
            }
        }
    }
    val pickRec = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importRecUri = uri
    }
    val pickDet = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importDetUri = uri
    }
    val pickDict = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importDictUri = uri
    }

    val rootReady = UserRootSession.authorizedEpoch() != null
    val shizukuReady = ScreenCaptureHub.shizukuAuthorized()
    val privHint = when {
        rootReady -> "Root 已就绪"
        shizukuReady -> "Shizuku 已授权"
        allowRootPrivilege -> "未连接 Root · 识屏时自动申请"
        else -> "未授权 Root / Shizuku"
    }
    val busy = taskSlot.isBusy
    val inv = nativeInv

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Shizuku / Root 原生 ARM64 OCR 引擎",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            val nativeSummary = when {
                inv == null -> "正在检测设备 ABI 与本地原生引擎…"
                !inv.arm64Supported -> "当前设备非 arm64-v8a，无法运行 ARM64 原生引擎"
                inv.revoked -> "当前线上版本已由维护者撤回"
                inv.installed -> "已安装 ${formatNativeVersionLabel(inv.installedVersion)} · ORT ${inv.ortVersion} · $privHint"
                else -> "可选外置下载（约 ${String.format(Locale.US, "%.1f", inv.expectedArchiveBytes / 1_000_000.0)} MB）· 不进入主 APK · $privHint"
            }
            Text(nativeSummary, fontSize = 11.5.sp, color = colors.textSecondary)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OcrActionPill("检查引擎", enabled = inv?.arm64Supported == true && !busy) {
                    taskSlot.launchOrReportBusy { reportProgress ->
                        reportProgress(null, "正在检查原生 OCR 更新目录…")
                        val cat = (store ?: OcrModelStore(app)).refreshNative()
                        reloadAll()
                        if (cat == null) "暂未发现新版本原生引擎，可导入本地 ZIP" else "已同步目录 rev ${cat.revision} (v${cat.version})"
                    }
                }
                OcrActionPill(
                    label = if (inv?.installed == true) "重装引擎" else "下载引擎",
                    enabled = inv?.arm64Supported == true && inv.revoked != true && !busy,
                    emphasized = true
                ) {
                    taskSlot.launchOrReportBusy { reportProgress ->
                        val rec = (store ?: OcrModelStore(app)).downloadNativeRuntime { name, count, total ->
                            val frac = if (total > 0L) (count.toFloat() / total).coerceIn(0f, 1f) else null
                            val pctText = if (total > 0L) "${(count * 100 / total).coerceIn(0, 100)}%" else "下载中…"
                            reportProgress(frac, "下载 $name · $pctText")
                        }
                        reloadAll()
                        "已安装并校验原生引擎 v${rec.version}"
                    }
                }
                OcrActionPill("导入 ZIP", enabled = inv?.arm64Supported == true && inv.revoked != true && !busy) {
                    importNativeZip.launch(arrayOf("application/zip", "application/octet-stream"))
                }
                if (inv?.installed == true) {
                    OcrActionPill("真图自检", enabled = !busy && (rootReady || shizukuReady || allowRootPrivilege)) {
                        taskSlot.launchOrReportBusy { reportProgress ->
                            val activePack = config.wasmOcrPackId.ifBlank { "ch_v5" }
                            reportProgress(null, "正在使用 $activePack 执行真图自检…")
                            runSelfTest(app, activePack, allowRootPrivilege)
                        }
                    }
                    OcrActionPill("删引擎", enabled = !busy, destructive = true) {
                        confirmDeleteEngine = true
                    }
                }
                if (!shizukuReady && ScreenCaptureHub.shizukuAvailable()) {
                    OcrActionPill("授权 Shizuku", enabled = !busy, emphasized = true) {
                        taskSlot.launchOrReportBusy {
                            val ok = ScreenCaptureHub.requestShizukuAuthorization()
                            reloadAll()
                            if (ok) "Shizuku 已授权" else "Shizuku 未授予权限"
                        }
                    }
                }
            }

            if (inv?.installed == true && inv.installedVersion == "1.0.0") {
                Text(
                    "检测到旧版原生引擎 v1.0.0，请点击上方「重装引擎」升级至 v1.0.1",
                    fontSize = 11.5.sp,
                    color = colors.destructive
                )
            }
            if (busy) {
                val frac = taskSlot.downloadProgress
                if (frac != null) {
                    LinearProgressIndicator(
                        progress = { frac },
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = taskSlot.progressText.ifBlank { "正在执行 OCR 任务…" },
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    OcrActionPill(label = "取消", destructive = true) {
                        taskSlot.cancel()
                    }
                }
            } else if (taskSlot.progressText.isNotBlank()) {
                Text(taskSlot.progressText, fontSize = 11.5.sp, color = colors.textSecondary)
            }
            if (taskSlot.statusText.isNotBlank()) {
                Text(
                    taskSlot.statusText,
                    fontSize = 11.5.sp,
                    color = if (taskSlot.statusIsError) colors.destructive else colors.accentText
                )
            }

            GmoHairlineDivider(colors = colors)

            Text(
                "PP-OCR 识别模型（SHA-256 校验 · 不占主包）",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val configured = GitHubMirrorPrefixStore.getMirrorPrefix(app).isNotBlank()
                OcrActionPill(if (configured) "GitHub 镜像（已配）" else "下载镜像", enabled = !busy) {
                    mirrorInput = GitHubMirrorPrefixStore.getMirrorPrefix(app)
                    mirrorDialogError = null
                    showMirrorDialog = true
                }
                OcrActionPill("导入本地 ONNX", enabled = !busy) {
                    importRecUri = null
                    importDetUri = null
                    importDictUri = null
                    importTitle = ""
                    importOnnxError = null
                    showImportOnnxDialog = true
                }
            }

            for (pack in models) {
                val ready = readyMap[pack.id] == true
                val active = config.wasmOcrPackId == pack.id
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text(pack.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                        val mb = pack.files.sumOf { it.bytes } / 1_000_000.0
                        val sub = if (ready) {
                            "已就绪 · ${String.format(Locale.US, "%.1f MB", mb)}"
                        } else {
                            "需下载 · ${String.format(Locale.US, "%.1f MB", mb)}"
                        }
                        Text(sub, fontSize = 11.sp, color = colors.textSecondary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (ready && !active) {
                            TextButton(enabled = !busy, onClick = {
                                pendingDeleteModel = pack
                            }) { Text("删除", color = colors.destructive) }
                        }
                        TextButton(
                            enabled = !busy && !(ready && active),
                            onClick = {
                                if (ready) {
                                    val saved = onSelectPack(pack.id)
                                    val outcome = resolveOcrPackSwitchOutcome(pack.title, saved, "切换")
                                    taskSlot.reportStatus(outcome.message, isError = !outcome.succeeded)
                                } else {
                                    taskSlot.launchWithOutcomeOrReportBusy { reportProgress ->
                                        (store ?: OcrModelStore(app)).downloadModel(pack.id) { name, count, total ->
                                            val frac = if (total > 0L) (count.toFloat() / total).coerceIn(0f, 1f) else null
                                            val pctText = if (total > 0L) "${(count * 100 / total).coerceIn(0, 100)}%" else "下载中…"
                                            reportProgress(frac, "下载 $name · $pctText")
                                        }
                                        reloadAll()
                                        val saved = onSelectPack(pack.id)
                                        val outcome = resolveOcrPackSwitchOutcome(pack.title, saved, "下载")
                                        !outcome.succeeded to outcome.message
                                    }
                                }
                            }
                        ) {
                            Text(
                                text = when {
                                    ready && active -> "使用中"
                                    ready -> "使用"
                                    else -> "下载"
                                },
                                color = if (ready && active) colors.textMuted else colors.accentText
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDeleteEngine) {
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除原生 OCR 引擎？",
                message = "将卸载已安装的原生 ARM64 OCR 运行时，后续需重新下载或导入 ZIP 才能使用离线原生识字。",
                confirmLabel = "确认删除",
                destructive = true,
                onConfirm = {
                    taskSlot.launchOrReportBusy {
                        NativeOcrRunner.shutdownAndAwait()
                        (store ?: OcrModelStore(app)).deleteNativeRuntime()
                        reloadAll()
                        "已删除原生 ARM64 引擎"
                    }
                }
            ),
            busy = busy,
            onDismiss = { confirmDeleteEngine = false }
        )
    }
    pendingDeleteModel?.let { targetPack ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除 OCR 识别模型？",
                message = "确定要删除模型包「${targetPack.title}」吗？删除后需重新下载才能再次使用。",
                confirmLabel = "确认删除",
                destructive = true,
                onConfirm = {
                    taskSlot.launchOrReportBusy {
                        (store ?: OcrModelStore(app)).deleteModel(targetPack.id)
                        reloadAll()
                        "已删除模型「${targetPack.title}」"
                    }
                }
            ),
            busy = busy,
            onDismiss = { pendingDeleteModel = null }
        )
    }
    if (showMirrorDialog) {
        WorkspaceDialogFrame(
            title = "GitHub 加速镜像前缀",
            onDismiss = {
                mirrorDialogError = null
                showMirrorDialog = false
            },
            scrollableContent = true,
            confirmButton = {
                TextButton(onClick = {
                    val outcome = resolveMirrorPrefixSaveOutcome {
                        GitHubMirrorPrefixStore.saveMirrorPrefix(app, mirrorInput)
                    }
                    if (outcome.saved) {
                        taskSlot.reportStatus(outcome.message, isError = false)
                        mirrorDialogError = null
                        showMirrorDialog = false
                    } else {
                        mirrorDialogError = outcome.message
                        taskSlot.reportStatus(outcome.message, isError = true)
                    }
                }) { Text("保存", color = colors.accentText) }
            },
            dismissButton = {
                TextButton(onClick = {
                    mirrorDialogError = null
                    showMirrorDialog = false
                }) { Text("取消", color = colors.textSecondary) }
            }
        ) {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = mirrorInput,
                onValueChange = {
                    mirrorInput = it
                    mirrorDialogError = null
                },
                singleLine = true,
                isError = mirrorDialogError != null,
                label = { Text("https://... 前缀（留空直连）") },
                colors = colors,
                modifier = Modifier.fillMaxWidth()
            )
            mirrorDialogError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.destructive
                )
            }
        }
    }

    if (showImportOnnxDialog) {
        WorkspaceDialogFrame(
            title = "导入本地 ONNX 模型",
            onDismiss = {
                importOnnxError = null
                showImportOnnxDialog = false
            },
            scrollableContent = true,
            confirmButton = {
                TextButton(enabled = importRecUri != null && !busy, onClick = {
                    val rec = importRecUri ?: return@TextButton
                    val det = importDetUri
                    val dict = importDictUri
                    val title = importTitle
                    val launched = taskSlot.launchWithOutcome { reportProgress ->
                        reportProgress(null, "正在校验并导入 ONNX 模型…")
                        val pack = (store ?: OcrModelStore(app)).importLocalPaddleModel(rec, det, dict, title)
                        reloadAll()
                        val saved = onSelectPack(pack.id)
                        val outcome = resolveOcrPackSwitchOutcome(pack.title, saved, "导入")
                        !outcome.succeeded to outcome.message
                    }
                    if (launched) {
                        importOnnxError = null
                        showImportOnnxDialog = false
                    } else {
                        importOnnxError = OcrTaskSlotCoordinator.BUSY_REJECTION_MESSAGE
                    }
                }) { Text("导入", color = colors.accentText) }
            },
            dismissButton = {
                TextButton(onClick = {
                    importOnnxError = null
                    showImportOnnxDialog = false
                }) { Text("取消", color = colors.textSecondary) }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                com.example.globalminusone.ui.shared.GmoTextField(
                    value = importTitle,
                    onValueChange = { importTitle = it },
                    singleLine = true,
                    label = { Text("模型名称（可选）") },
                    colors = colors,
                    modifier = Modifier.fillMaxWidth()
                )
                com.example.globalminusone.ui.shared.GmoTonalButton(
                    onClick = {
                        importOnnxError = null
                        pickRec.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (importRecUri == null) "1. 选择识别模型 (*rec*.onnx)" else "已选识别模型 ✓")
                }
                com.example.globalminusone.ui.shared.GmoTonalButton(
                    onClick = { pickDet.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (importDetUri == null) "2. 选择检测模型 (可选)" else "已选检测模型 ✓")
                }
                com.example.globalminusone.ui.shared.GmoTonalButton(
                    onClick = { pickDict.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (importDictUri == null) "3. 选择字典 dict.txt (可选)" else "已选字典 ✓")
                }
                importOnnxError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = colors.destructive)
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun OcrActionPill(
    label: String,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val colors = GmoTheme.colors
    val bg = when {
        destructive -> colors.destructiveSoft
        emphasized -> colors.accentSoft
        else -> colors.surfaceControl
    }
    val fg = when {
        destructive -> colors.destructive
        emphasized -> colors.accentText
        else -> colors.textPrimary
    }
    Box(
        modifier = Modifier
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.42f)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}

private fun formatNativeVersionLabel(version: String): String =
    if (version == OcrModelStore.LOCAL_IMPORT_VERSION) "本地导入" else "v$version"

internal data class MirrorPrefixSaveOutcome(
    val saved: Boolean,
    val message: String
)

internal inline fun resolveMirrorPrefixSaveOutcome(save: () -> String): MirrorPrefixSaveOutcome =
    runCatchingCancellable { save() }.fold(
        onSuccess = { normalized ->
            MirrorPrefixSaveOutcome(
                saved = true,
                message = if (normalized.isBlank()) "已恢复直连" else "已设置镜像：$normalized"
            )
        },
        onFailure = { err ->
            MirrorPrefixSaveOutcome(
                saved = false,
                message = err.message?.takeIf { it.isNotBlank() } ?: "镜像格式无效"
            )
        }
    )

private suspend fun runSelfTest(context: Context, preferredPackId: String, allowRoot: Boolean): String {
    val store = withContext(Dispatchers.IO) { OcrModelStore(context) }
    val packId = if (preferredPackId.isNotBlank() && store.isModelReady(preferredPackId)) {
        preferredPackId
    } else {
        store.firstReadyModelId() ?: return "尚未下载任何 PP-OCR 模型，请先下载"
    }
    val bmp = Bitmap.createBitmap(680, 180, Bitmap.Config.ARGB_8888)
    try {
        Canvas(bmp).apply {
            drawColor(Color.WHITE)
            drawText("HELLO 12345", 42f, 116f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 85f
            })
        }
        val t0 = SystemClock.elapsedRealtime()
        val res = NativeOcrRunner.recognize(context, bmp, packId, allowRootAutoConnect = allowRoot)
            ?: return "原生引擎自检失败 [$packId]：${NativeOcrRunner.lastDiagnostic.ifBlank { "请确认 Root/Shizuku 授权" }}"
        val ms = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
        val txt = res.blocks.joinToString(" ") { it.text }.take(100)
        return if (txt.contains("HELLO", true) || txt.contains("12345")) {
            "原生引擎真图自检通过 [$packId]（${ms}ms · ${res.engineUsed}）· $txt"
        } else {
            "原生引擎返回异常结果 [$packId]（${ms}ms）· ${txt.ifBlank { "<空>" }}"
        }
    } finally {
        if (!bmp.isRecycled) bmp.recycle()
    }
}
