package com.example.globalminusone.ui.settings

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenOcrEngine
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.screenassistant.BreenoProbeSnapshot
import com.example.globalminusone.screenassistant.BreenoTouchBridge
import com.example.globalminusone.screenassistant.ScreenTranslateNetworkDisclosure
import com.example.globalminusone.screenassistant.DownloadedLexiconAttachment
import com.example.globalminusone.screenassistant.ScreenAssistantAttachmentManager
import com.example.globalminusone.data.security.ScreenAssistantSecretStore
import com.example.globalminusone.screenassistant.SystemViewCaptureBridge
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import com.example.globalminusone.ui.shared.AiModelQuickSwitcherBar
import com.example.globalminusone.ui.shared.AiModelPoolDialog

private data class SaSecretSnapshot(
    val llmKey: String = "",
    val visionKey: String = "",
    val customOcrKey: String = "",
    val loaded: Boolean = false
)

internal fun resolveScreenAssistantScrollIndex(
    group: String,
    expandedGroups: Set<String> = emptySet(),
    showCustomLibre: Boolean = false,
    showBilibiliInfo: Boolean = false,
    lexiconCount: Int = 0
): Int? {
    val ocrExtra = if ("OCR" in expandedGroups) 8 else 0
    val translateBodyCount = 5 + (if (showCustomLibre) 1 else 0) + (if (showBilibiliInfo) 1 else 0)
    val translateExtra = if ("TRANSLATE" in expandedGroups) translateBodyCount + 1 else 0
    val attachmentsBodyCount = 1 + maxOf(1, lexiconCount)
    val attachmentsExtra = if ("ATTACHMENTS" in expandedGroups) attachmentsBodyCount + 1 else 0
    return when (group) {
        "OCR" -> 1
        "TRANSLATE" -> 2 + ocrExtra
        "ATTACHMENTS" -> 3 + ocrExtra + translateExtra
        "BREENO" -> 4 + ocrExtra + translateExtra + attachmentsExtra
        else -> null
    }
}

internal fun applyOcrModelPackSelection(
    packId: String,
    persistPack: (String) -> Boolean,
    shutdownEngine: () -> Unit
): Boolean {
    val saved = persistPack(packId)
    if (saved) shutdownEngine()
    return saved
}

internal sealed interface EndpointSaveOutcome {
    data class Saved(val secretWritten: Boolean) : EndpointSaveOutcome
    data class SecretWriteFailed(val message: String) : EndpointSaveOutcome
    data class ConfigWriteFailed(val secretRolledBack: Boolean, val message: String) : EndpointSaveOutcome
}

internal suspend fun commitEndpointAndSecretTransaction(
    nextSecret: String?,
    readPreviousSecret: suspend () -> String,
    writeSecret: suspend (String) -> Boolean,
    persistConfig: () -> Boolean
): EndpointSaveOutcome {
    if (nextSecret == null) {
        return if (persistConfig()) {
            EndpointSaveOutcome.Saved(secretWritten = false)
        } else {
            EndpointSaveOutcome.ConfigWriteFailed(
                secretRolledBack = true,
                message = "保存接口配置失败，请检查存储状态后重试"
            )
        }
    }
    val previousSecret = readPreviousSecret()
    if (!writeSecret(nextSecret)) {
        return EndpointSaveOutcome.SecretWriteFailed(
            message = "密钥加密存储失败，接口地址与模型未变更，请检查系统密钥库状态"
        )
    }
    if (persistConfig()) {
        return EndpointSaveOutcome.Saved(secretWritten = true)
    }
    val rolledBack = writeSecret(previousSecret)
    return EndpointSaveOutcome.ConfigWriteFailed(
        secretRolledBack = rolledBack,
        message = if (rolledBack) {
            "保存接口配置失败，已回滚密钥变更"
        } else {
            "保存接口配置失败且密钥回滚失败，请检查系统密钥库状态"
        }
    )
}

internal enum class EndpointPresetAction {
    APPLY_URL_MODEL_ONLY,
    APPLY_WITH_BILIBILI_KEY,
    CONFIRM_OVERWRITE_EXISTING_KEY
}

internal fun evaluateEndpointPresetAction(
    presetUrl: String,
    initialKey: String?,
    currentKey: String,
    keyReady: Boolean
): EndpointPresetAction {
    if (initialKey == null || !presetUrl.contains("index-translate.bilibili.com", ignoreCase = true)) {
        return EndpointPresetAction.APPLY_URL_MODEL_ONLY
    }
    if (!keyReady) return EndpointPresetAction.CONFIRM_OVERWRITE_EXISTING_KEY
    val hasExistingCustomKey = (currentKey.isNotBlank() && !currentKey.equals("index", ignoreCase = true)) ||
        (initialKey.isNotBlank() && !initialKey.equals("index", ignoreCase = true))
    return if (hasExistingCustomKey) {
        EndpointPresetAction.CONFIRM_OVERWRITE_EXISTING_KEY
    } else {
        EndpointPresetAction.APPLY_WITH_BILIBILI_KEY
    }
}

internal sealed interface LexiconDeleteOutcome {
    data object Deleted : LexiconDeleteOutcome
    data class ConfigClearFailed(val message: String) : LexiconDeleteOutcome
    data class FileDeleteFailed(val message: String) : LexiconDeleteOutcome
}

internal suspend fun deleteLexiconWithConfigConsistency(
    targetName: String,
    isCurrentlyActive: Boolean,
    clearActiveConfig: () -> Boolean,
    restoreActiveConfig: () -> Boolean,
    deleteFilesOnDisk: suspend () -> Result<Unit>
): LexiconDeleteOutcome {
    if (isCurrentlyActive && !clearActiveConfig()) {
        return LexiconDeleteOutcome.ConfigClearFailed(
            "无法解除当前启用词库「$targetName」的配置绑定，已取消删除"
        )
    }
    val deleteResult = deleteFilesOnDisk()
    return deleteResult.fold(
        onSuccess = { LexiconDeleteOutcome.Deleted },
        onFailure = { err ->
            if (isCurrentlyActive) restoreActiveConfig()
            LexiconDeleteOutcome.FileDeleteFailed(
                "删除词库失败：${err.message ?: "请稍后重试"}"
            )
        }
    )
}

private data class ScreenAssistantPendingScroll(
    val group: String,
    val nonce: Long
)

@Composable
internal fun ScreenAssistantSettingsScreen(
    repository: MinusOneRepository,
    forceExpandOcrToken: Long = 0L,
    initialExpandedGroup: String = "",
    jumpNonce: Long = 0L,
    onConsumePendingGroup: (Long) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestConsume by rememberUpdatedState(onConsumePendingGroup)
    val (config, rootModeEnabled) = repository.collectStateSlice {
        it.advancedConfig.screenAssistantConfig to it.advancedConfig.rootModeEnabled
    }.value
    val pool by com.example.globalminusone.system.ai.AiModelPoolStore.config.collectAsState()
    LaunchedEffect(context, config) {
        withContext(Dispatchers.IO) { com.example.globalminusone.system.ai.AiModelPoolStore.ensureLoaded(context, config) }
    }
    var secretRefreshTick by remember { mutableIntStateOf(0) }
    val secrets by produceState(SaSecretSnapshot(), context, secretRefreshTick) {
        value = withContext(Dispatchers.IO) {
            SaSecretSnapshot(
                ScreenAssistantSecretStore.getLlmApiKey(context),
                ScreenAssistantSecretStore.getVisionLlmApiKey(context),
                ScreenAssistantSecretStore.getCustomOcrApiKey(context),
                loaded = true
            )
        }
    }
    val activeVision = remember(pool) {
        com.example.globalminusone.data.ai.AiModelPoolPolicy.resolveActiveTarget(
            pool,
            com.example.globalminusone.data.ai.AiUsageSlot.VISION_OCR
        )
    }
    val activeTranslate = remember(pool) {
        com.example.globalminusone.data.ai.AiModelPoolPolicy.resolveActiveTarget(
            pool,
            com.example.globalminusone.data.ai.AiUsageSlot.TRANSLATE
        )
    }
    val app = context.applicationContext

    var expandedGroups by rememberExpandedGroups(initialExpandedGroup, defaultGroup = "OCR")
    val listState = rememberLazyListState()
    var breenoProbeTrigger by remember { mutableIntStateOf(0) }
    var pendingScroll by remember { mutableStateOf<ScreenAssistantPendingScroll?>(null) }
    var lexicons by remember { mutableStateOf<List<DownloadedLexiconAttachment>>(emptyList()) }
    LaunchedEffect(forceExpandOcrToken) {
        if (forceExpandOcrToken > 0L && initialExpandedGroup.isBlank()) {
            expandedGroups = expandedGroups + "OCR"
        }
    }
    LaunchedEffect(initialExpandedGroup, jumpNonce) {
        if (initialExpandedGroup.isNotBlank()) {
            expandedGroups = setOf(initialExpandedGroup)
            if (resolveScreenAssistantScrollIndex(initialExpandedGroup) != null) {
                pendingScroll = ScreenAssistantPendingScroll(initialExpandedGroup, jumpNonce)
            } else {
                latestConsume(jumpNonce)
            }
        }
    }
    LaunchedEffect(
        pendingScroll,
        expandedGroups,
        config.traditionalProvider,
        config.translateEngine,
        lexicons.size
    ) {
        val target = pendingScroll ?: return@LaunchedEffect
        val targetIdx = resolveScreenAssistantScrollIndex(
            group = target.group,
            expandedGroups = expandedGroups,
            showCustomLibre = config.traditionalProvider == TraditionalTranslateProvider.CUSTOM_LIBRE,
            showBilibiliInfo = config.translateEngine == ScreenTranslateEngine.BILIBILI_INDEX,
            lexiconCount = lexicons.size
        )
        if (targetIdx != null) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > targetIdx }
            listState.animateScrollToItem(targetIdx)
        }
        if (pendingScroll == target) {
            pendingScroll = null
            latestConsume(target.nonce)
        }
    }

    var showOcrEngineDialog by remember { mutableStateOf(false) }
    var showTranslateEngineDialog by remember { mutableStateOf(false) }
    var showTraditionalProviderDialog by remember { mutableStateOf(false) }
    var showTargetLangDialog by remember { mutableStateOf(false) }

    var showLlmConfigDialog by remember { mutableStateOf(false) }
    var showVisionOcrDialog by remember { mutableStateOf(false) }
    var showCustomOcrDialog by remember { mutableStateOf(false) }
    var showCustomLibreDialog by remember { mutableStateOf(false) }
    var showDownloadLexiconDialog by remember { mutableStateOf(false) }
    var pendingDeleteLexicon by remember { mutableStateOf<DownloadedLexiconAttachment?>(null) }
    var deletingLexicon by remember { mutableStateOf(false) }
    var showLsposedWarningDialog by remember { mutableStateOf(false) }
    var sharedPoolDialogSlot by remember { mutableStateOf<com.example.globalminusone.data.ai.AiUsageSlot?>(null) }


    var breenoProbe by remember { mutableStateOf<BreenoProbeSnapshot?>(null) }
    var lsposedPingStatus by remember { mutableStateOf<SystemViewCaptureBridge.PingStatus?>(null) }

    fun updateSaConfig(transform: (ScreenAssistantConfig) -> ScreenAssistantConfig): Boolean {
        val ok = repository.updateAdvancedConfig { adv ->
            adv.copy(screenAssistantConfig = transform(adv.screenAssistantConfig))
        }
        if (!ok) {
            Toast.makeText(context, "保存识屏配置失败，请重试", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun refreshAttachments() {
        scope.launch {
            lexicons = withContext(Dispatchers.IO) { ScreenAssistantAttachmentManager.listLexicons(context) }
        }
    }

    LaunchedEffect(Unit) {
        refreshAttachments()
    }
    LaunchedEffect(breenoProbeTrigger) {
        breenoProbe = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            BreenoTouchBridge.probe(context)
        }
        lsposedPingStatus = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SystemViewCaptureBridge.ping()
        }
    }

    val importLexiconLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = ScreenAssistantAttachmentManager.importLexiconFromUri(context, uri)
                res.onSuccess { added ->
                    refreshAttachments()
                    val activated = updateSaConfig {
                        it.copy(
                            activeLexiconId = added.id,
                            activeLexiconName = added.name
                        )
                    }
                    if (activated) {
                        Toast.makeText(context, "已导入并启用词库「${added.name}」(${added.entryCount} 条)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "词库「${added.name}」文件已导入，但自动启用保存失败，请稍后手动启用", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { err ->
                    Toast.makeText(context, "导入失败: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val colors = GmoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.sheetBg)
    ) {
        SubPageTopBar(title = "全局识屏与翻译", onBack = onBack)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .background(colors.sheetBg),
            contentPadding = PaddingValues(bottom = 36.dp)
        ) {
            item {
                SettingsHint(
                    "内置识屏与系统小布桥接独立并存；OCR 引擎与离线词库均由你按需下载或导入，主包不含模型。"
                )
            }

            settingsGroup(
                title = "文字识别 (OCR) 与原图提取",
                summary = "当前引擎：${config.ocrEngine.label}",
                expanded = "OCR" in expandedGroups,
                onToggle = { expandedGroups = toggleExpandedGroup(expandedGroups, "OCR") }
            ) {
                item {
                    PreferenceItem(
                        title = "OCR 识别引擎",
                        summary = "${config.ocrEngine.label}\n${config.ocrEngine.description}",
                        onClick = { showOcrEngineDialog = true }
                    )
                }

                item(key = "ocr-engine-settings") {
                    OcrEngineSettingsCard(
                        config = config,
                        allowRootPrivilege = rootModeEnabled || config.usePrivilegedCapture,
                        probeNonce = breenoProbeTrigger,
                        onSelectPack = { id ->
                            applyOcrModelPackSelection(
                                packId = id,
                                persistPack = { packId ->
                                    updateSaConfig {
                                        it.copy(
                                            ocrEngine = ScreenOcrEngine.PPOCR_WASM,
                                            wasmOcrPackId = packId,
                                            ppOcrLangPack = packId
                                        )
                                    }
                                },
                                shutdownEngine = { com.example.globalminusone.screenassistant.NativeOcrRunner.shutdown() }
                            )
                        }
                    )
                }

                item {
                    val keyMask = ScreenAssistantSecretStore.maskKey(secrets.visionKey)
                    val activeModel = activeVision?.model?.takeIf { it.isNotBlank() } ?: config.visionLlmModel
                    val activeSource = activeVision?.profile?.let { "${it.name} (${it.baseUrl})" }
                        ?: config.visionLlmBaseUrl
                    Column(modifier = Modifier.fillMaxWidth()) {
                        PreferenceItem(
                            title = "视觉大模型 OCR 接口 (Vision LLM)",
                            summary = "当前启用：$activeModel\n接口：$activeSource · 独立密钥：$keyMask",
                            onClick = { showVisionOcrDialog = true }
                        )
                        AiModelQuickSwitcherBar(
                            slot = com.example.globalminusone.data.ai.AiUsageSlot.VISION_OCR,
                            fallbackSaConfig = config,
                            onOpenManagePool = { sharedPoolDialogSlot = com.example.globalminusone.data.ai.AiUsageSlot.VISION_OCR },
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            compact = true
                        )
                    }
                }

                item {
                    val keyMask = ScreenAssistantSecretStore.maskKey(secrets.customOcrKey)
                    PreferenceItem(
                        title = "自定义 HTTP OCR 接口",
                        summary = "${config.customOcrUrl.ifBlank { "未配置地址" }} · 密钥：$keyMask",
                        onClick = { showCustomOcrDialog = true }
                    )
                }

                item {
                    PreferenceSwitchItem(
                        title = "同时识别界面缩略图与小图",
                        summary = "在全局识屏与区域截屏结果中自动提取封面/卡片小图，支持保存或单图再次识字",
                        checked = config.extractSubImagesEnabled,
                        onCheckedChange = { enabled ->
                            updateSaConfig { it.copy(extractSubImagesEnabled = enabled) }
                        }
                    )
                }

                item {
                    PreferenceSwitchItem(
                        title = "LSPosed 系统框架单层提图（实验性 · 未经测试）",
                        summary = buildString {
                            append("默认关闭；仅需在 LSPosed 勾选「系统框架」，不注入任何第三方应用。")
                            lsposedPingStatus?.let { ping ->
                                append("\n状态：")
                                append(ping.note)
                            }
                        },
                        checked = config.lsposedViewCaptureEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                showLsposedWarningDialog = true
                            } else {
                                updateSaConfig { it.copy(lsposedViewCaptureEnabled = false) }
                            }
                        }
                    )
                }

                item {
                    val privStatus = remember(breenoProbeTrigger, config.usePrivilegedCapture) {
                        val rootOk = com.example.globalminusone.system.privilege.UserRootSession.authorizedEpoch() != null
                        val shizukuOk = com.example.globalminusone.screenassistant.ScreenCaptureHub.shizukuAuthorized()
                        val shizukuPresent = com.example.globalminusone.screenassistant.ScreenCaptureHub.shizukuAvailable()
                        when {
                            rootOk && shizukuOk -> "已就绪：Root + Shizuku（原画质截屏 / 原生 OCR）"
                            rootOk -> "已就绪：Root（原画质截屏 / 原生 OCR）"
                            shizukuOk -> "已就绪：Shizuku（免 Root 原画质截屏 / 原生 OCR）"
                            shizukuPresent -> "检测到 Shizuku 服务，开启后将请求授权"
                            else -> "未检测到已授权的 Root 或 Shizuku，不可用时回退无障碍截屏"
                        }
                    }
                    PreferenceSwitchItem(
                        title = "主动请求 Shizuku / Root 原画质与深层节点",
                        summary = "开启后将自动连接已授权的 Root 或主动弹出 Shizuku 授权\n$privStatus",
                        checked = config.usePrivilegedCapture,
                        onCheckedChange = { enabled ->
                            if (updateSaConfig { it.copy(usePrivilegedCapture = enabled) }) {
                                if (enabled) {
                                    com.example.globalminusone.screenassistant.ScreenCaptureHub.clearShizukuCooldown()
                                    if (com.example.globalminusone.screenassistant.ScreenCaptureHub.shizukuAvailable() &&
                                        !com.example.globalminusone.screenassistant.ScreenCaptureHub.shizukuAuthorized()
                                    ) {
                                        scope.launch {
                                            com.example.globalminusone.screenassistant.ScreenCaptureHub.requestShizukuAuthorization()
                                            breenoProbeTrigger++
                                        }
                                    }
                                }
                                breenoProbeTrigger++
                            }
                        }
                    )
                }
            }

            settingsGroup(
                title = "原位翻译引擎与 API",
                summary = "当前引擎：${config.translateEngine.label} -> ${config.targetLanguage}",
                expanded = "TRANSLATE" in expandedGroups,
                onToggle = { expandedGroups = toggleExpandedGroup(expandedGroups, "TRANSLATE") }
            ) {
                item {
                    PreferenceItem(
                        title = "翻译引擎方案",
                        summary = "${config.translateEngine.label}\n${config.translateEngine.description}",
                        onClick = { showTranslateEngineDialog = true }
                    )
                }

                item {
                    PreferenceItem(
                        title = "译文网络去向说明",
                        summary = ScreenTranslateNetworkDisclosure.describeActiveDestination(config),
                        onClick = { showTranslateEngineDialog = true }
                    )
                }

                item {
                    PreferenceItem(
                        title = "目标语言",
                        summary = targetLanguageLabel(config.targetLanguage),
                        onClick = { showTargetLangDialog = true }
                    )
                }

                item {
                    PreferenceItem(
                        title = "传统免费翻译源",
                        summary = config.traditionalProvider.label,
                        onClick = { showTraditionalProviderDialog = true }
                    )
                }

                if (config.traditionalProvider == TraditionalTranslateProvider.CUSTOM_LIBRE) {
                    item {
                        PreferenceItem(
                            title = "自定义 LibreTranslate 地址",
                            summary = config.traditionalCustomUrl.ifBlank { "例如 https://libretranslate.example.com/translate" },
                            onClick = { showCustomLibreDialog = true }
                        )
                    }
                }

                if (config.translateEngine == ScreenTranslateEngine.BILIBILI_INDEX) {
                    item {
                        PreferenceItem(
                            title = "B站免费 Index-Translate 状态",
                            summary = "免密直连：https://index-translate.bilibili.com/v1\n模型：Index-Translate-35B-A3B · 官方免费公共接口（高并发时段若限流可切传统免费引擎）",
                            onClick = { showTranslateEngineDialog = true }
                        )
                    }
                }

                item {
                    val keyMask = ScreenAssistantSecretStore.maskKey(secrets.llmKey)
                    val activeModel = activeTranslate?.model?.takeIf { it.isNotBlank() } ?: config.llmModel
                    val activeSource = activeTranslate?.profile?.let { "${it.name} (${it.baseUrl})" }
                        ?: config.llmBaseUrl
                    Column(modifier = Modifier.fillMaxWidth()) {
                        PreferenceItem(
                            title = "大语言模型 API 翻译设置（DeepSeek / OpenAI 等）",
                            summary = "当前启用：$activeModel\n接口：$activeSource · 独立密钥：$keyMask",
                            onClick = { showLlmConfigDialog = true }
                        )
                        AiModelQuickSwitcherBar(
                            slot = com.example.globalminusone.data.ai.AiUsageSlot.TRANSLATE,
                            fallbackSaConfig = config,
                            onOpenManagePool = { sharedPoolDialogSlot = com.example.globalminusone.data.ai.AiUsageSlot.TRANSLATE },
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            compact = true
                        )
                    }
                }
            }

            settingsGroup(
                title = "离线词库附件管理 (${lexicons.size})",
                summary = "存放于应用私有目录，仅按需下载或导入，不占 APK 体积",
                expanded = "ATTACHMENTS" in expandedGroups,
                onToggle = { expandedGroups = toggleExpandedGroup(expandedGroups, "ATTACHMENTS") }
            ) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showDownloadLexiconDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.ctaPrimaryBg,
                                contentColor = colors.ctaPrimaryFg
                            )
                        ) {
                            Text("URL 下载词库")
                        }
                        Button(
                            onClick = { importLexiconLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.surfaceControl,
                                contentColor = colors.textPrimary
                            )
                        ) {
                            Text("导入本地词库")
                        }
                    }
                }

                if (lexicons.isEmpty()) {
                    item {
                        Text(
                            text = "尚未导入离线词库（支持 .tsv / .txt / .json / .gz）；在线译文会自动缓存供离线检索。",
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    items(lexicons, key = { it.id }) { lex ->
                        val active = config.activeLexiconId == lex.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (active) "✓ ${lex.name}（当前启用）" else lex.name,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "${lex.entryCount} 条词句 · ${Formatter.formatShortFileSize(context, lex.sizeBytes)}",
                                    fontSize = 11.sp,
                                    color = colors.textSecondary
                                )
                            }
                            if (!active) {
                                TextButton(onClick = {
                                    updateSaConfig { it.copy(activeLexiconId = lex.id, activeLexiconName = lex.name) }
                                }) {
                                    Text("启用", color = colors.accentText)
                                }
                            }
                            TextButton(onClick = { pendingDeleteLexicon = lex }) {
                                Text("删除", color = colors.destructive)
                            }
                        }
                    }
                }
            }

            settingsGroup(
                title = "ColorOS 小布识屏联动",
                summary = if (breenoProbe?.installedPackages?.isNotEmpty() == true) {
                    "已检测到系统包：${breenoProbe!!.installedPackages.joinToString()}"
                } else {
                    "未检测到系统小布组件或尚在探测中"
                },
                expanded = "BREENO" in expandedGroups,
                onToggle = { expandedGroups = toggleExpandedGroup(expandedGroups, "BREENO") }
            ) {
                item {
                    val snap = breenoProbe
                    val probeText = buildString {
                        append("无障碍识屏磁贴通道：")
                        append(if (com.example.globalminusone.service.GlobalAccessibilityService.instance != null) "已连接" else "未启用主服务无障碍")
                        append("\nShizuku 特权通道：")
                        append(
                            when {
                                snap == null -> "探测中"
                                snap.shizukuAuthorized -> "已连接并已授权（免 Root 可直达）"
                                snap.shizukuAvailable -> "服务运行中，开启下方开关并触发时将请求授权"
                                else -> "未检测到 Shizuku 运行"
                            }
                        )
                        if (snap != null) {
                            append("\n系统识屏包：${snap.installedPackages.joinToString().ifBlank { "未发现已知包" }}")
                            append("\nDirectService 全屏直达服务：${if (snap.hasDirectService) "已就绪" else "未发现"}")
                            append("\n特权可调用的自定义识屏磁贴：${snap.recognitionTile?.flattenToShortString() ?: "未发现"}")
                        }
                        append("\n已授权 Shizuku/Root 时优先直达系统全屏识屏服务，其次系统侧边栏或识屏磁贴；绝不静默替换成语音助手或内置识屏。")
                    }

                    PreferenceItem(
                        title = "系统小布组件实时探测状态",
                        summary = probeText,
                        onClick = { breenoProbeTrigger++ }
                    )
                }

                item {
                    PreferenceSwitchItem(
                        title = "允许小布特权通道（Shizuku / Root）",
                        summary = "无 Root 时优先复用或请求 Shizuku 权限调用系统全屏识屏服务或磁贴，已有 Root 会话亦可直接复用；始终与内置识屏保持独立",
                        checked = config.breenoUsePrivilegedShell,
                        onCheckedChange = { checked ->
                            updateSaConfig { it.copy(breenoUsePrivilegedShell = checked) }
                        }
                    )
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val outcome = BreenoTouchBridge.launch(
                                        context = context,
                                        allowPrivilegedShell = rootModeEnabled || config.breenoUsePrivilegedShell
                                    )
                                    Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.ctaPrimaryBg,
                                contentColor = colors.ctaPrimaryFg
                            )
                        ) {
                            Text("唤起系统小布")
                        }
                        Button(
                            onClick = {
                                OverlayService.start(context, OverlayService.ACTION_SCREEN_ASSISTANT)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.surfaceControl,
                                contentColor = colors.textPrimary
                            )
                        ) {
                            Text("启动内置识屏")
                        }
                    }
                }
            }
        }
    }

    sharedPoolDialogSlot?.let { slot ->
        AiModelPoolDialog(fallbackSaConfig = config, targetSlot = slot, onDismiss = { sharedPoolDialogSlot = null })
    }

    if (showOcrEngineDialog) {
        val options = ScreenOcrEngine.selectableEntries
        val currentIdx = options.indexOf(config.ocrEngine).let { if (it >= 0) it else options.indexOf(ScreenOcrEngine.PPOCR_WASM) }
        SingleChoiceDialog(
            title = "选择 OCR 识别引擎",
            options = options.map { "${it.label}\n${it.description}" },
            selectedIndex = currentIdx,
            onSelect = { idx ->
                if (updateSaConfig { it.copy(ocrEngine = options[idx]) }) {
                    showOcrEngineDialog = false
                }
            },
            onDismiss = { showOcrEngineDialog = false }
        )
    }

    if (showTranslateEngineDialog) {
        val options = ScreenTranslateEngine.entries
        SingleChoiceDialog(
            title = "选择翻译引擎",
            options = options.map { "${it.label}\n${it.description}" },
            selectedIndex = options.indexOf(config.translateEngine),
            onSelect = { idx ->
                if (updateSaConfig { it.copy(translateEngine = options[idx]) }) {
                    showTranslateEngineDialog = false
                }
            },
            onDismiss = { showTranslateEngineDialog = false }
        )
    }

    if (showTraditionalProviderDialog) {
        val options = TraditionalTranslateProvider.entries
        SingleChoiceDialog(
            title = "选择传统免费翻译源",
            options = options.map { it.label },
            selectedIndex = options.indexOf(config.traditionalProvider),
            onSelect = { idx ->
                if (updateSaConfig { it.copy(traditionalProvider = options[idx]) }) {
                    showTraditionalProviderDialog = false
                }
            },
            onDismiss = { showTraditionalProviderDialog = false }
        )
    }

    if (showTargetLangDialog) {
        val langs = listOf("zh-CN", "zh-TW", "en", "ja", "ko")
        SingleChoiceDialog(
            title = "选择目标翻译语言",
            options = langs.map { targetLanguageLabel(it) },
            selectedIndex = langs.indexOf(config.targetLanguage).coerceAtLeast(0),
            onSelect = { idx ->
                if (updateSaConfig { it.copy(targetLanguage = langs[idx]) }) {
                    showTargetLangDialog = false
                }
            },
            onDismiss = { showTargetLangDialog = false }
        )
    }

    suspend fun writeEndpointSecretSerialized(
        writer: (android.content.Context, String) -> Boolean,
        value: String
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        ScreenAssistantSecretStore.enqueueWrite(app, { appCtx -> writer(appCtx, value) }) { saved ->
            deferred.complete(saved)
        }
        return deferred.await()
    }

    suspend fun saveEndpointAtomically(
        label: String,
        nextKey: String?,
        reader: (android.content.Context) -> String,
        writer: (android.content.Context, String) -> Boolean,
        persistConfig: () -> Boolean,
        onSavedSuccess: () -> Unit
    ): String? {
        val outcome = commitEndpointAndSecretTransaction(
            nextSecret = nextKey,
            readPreviousSecret = { withContext(Dispatchers.IO) { reader(app) } },
            writeSecret = { secret -> writeEndpointSecretSerialized(writer, secret) },
            persistConfig = persistConfig
        )
        return when (outcome) {
            is EndpointSaveOutcome.Saved -> {
                if (outcome.secretWritten) secretRefreshTick++
                onSavedSuccess()
                val msg = if (outcome.secretWritten) {
                    "已保存${label}配置与加密本机密钥"
                } else {
                    "已保存${label}地址（本机密钥保持不变）"
                }
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
                null
            }
            is EndpointSaveOutcome.SecretWriteFailed -> {
                secretRefreshTick++
                Toast.makeText(app, outcome.message, Toast.LENGTH_LONG).show()
                outcome.message
            }
            is EndpointSaveOutcome.ConfigWriteFailed -> {
                secretRefreshTick++
                Toast.makeText(app, outcome.message, Toast.LENGTH_LONG).show()
                outcome.message
            }
        }
    }

    if (showLlmConfigDialog) {
        EndpointAndSecretDialog(
            title = "大模型 API 翻译配置", initialUrl = config.llmBaseUrl, urlLabel = "OpenAI 兼容接口地址 (Base URL)",
            initialModel = config.llmModel, modelLabel = "模型名称 (如 deepseek-chat / gpt-4o-mini)",
            initialKey = secrets.llmKey, keyReady = secrets.loaded,
            allowEmptyUrl = false,
            presets = listOf(
                Triple("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
                Triple("B站免Key", "https://index-translate.bilibili.com/v1", "Index-Translate-35B-A3B"),
                Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini")
            ),
            helperNote = "提示：B站 Index-Translate 为免费公共接口（无需密钥，可留空或填 index）；DeepSeek 官网/App 免费，但开放平台 API 为按量付费，需自备 Key。",
            onConfirm = { url, model, key ->
                saveEndpointAtomically(
                    label = "大模型翻译",
                    nextKey = key,
                    reader = ScreenAssistantSecretStore::getLlmApiKey,
                    writer = ScreenAssistantSecretStore::setLlmApiKey,
                    persistConfig = { updateSaConfig { it.copy(llmBaseUrl = url, llmModel = model) } },
                    onSavedSuccess = { showLlmConfigDialog = false }
                )
            },
            onDismiss = { showLlmConfigDialog = false }
        )
    }

    if (showVisionOcrDialog) {
        EndpointAndSecretDialog(
            title = "视觉大模型 OCR 配置", initialUrl = config.visionLlmBaseUrl, urlLabel = "OpenAI 兼容多模态地址 (Base URL)",
            initialModel = config.visionLlmModel, modelLabel = "视觉模型名称 (如 gpt-4o-mini / qwen-vl-plus)",
            initialKey = secrets.visionKey, keyReady = secrets.loaded,
            allowEmptyUrl = false,
            onConfirm = { url, model, key ->
                saveEndpointAtomically(
                    label = "视觉 OCR",
                    nextKey = key,
                    reader = ScreenAssistantSecretStore::getVisionLlmApiKey,
                    writer = ScreenAssistantSecretStore::setVisionLlmApiKey,
                    persistConfig = { updateSaConfig { it.copy(visionLlmBaseUrl = url, visionLlmModel = model) } },
                    onSavedSuccess = { showVisionOcrDialog = false }
                )
            },
            onDismiss = { showVisionOcrDialog = false }
        )
    }

    if (showCustomOcrDialog) {
        EndpointAndSecretDialog(
            title = "自定义 HTTP OCR 配置", initialUrl = config.customOcrUrl, urlLabel = "HTTP OCR 接口 URL（POST JSON，留空停用）",
            initialModel = null, modelLabel = "", initialKey = secrets.customOcrKey, keyReady = secrets.loaded,
            allowEmptyUrl = true,
            onConfirm = { url, _, key ->
                saveEndpointAtomically(
                    label = "自定义 HTTP OCR",
                    nextKey = key,
                    reader = ScreenAssistantSecretStore::getCustomOcrApiKey,
                    writer = ScreenAssistantSecretStore::setCustomOcrApiKey,
                    persistConfig = { updateSaConfig { it.copy(customOcrUrl = url) } },
                    onSavedSuccess = { showCustomOcrDialog = false }
                )
            },
            onDismiss = { showCustomOcrDialog = false }
        )
    }

    if (showCustomLibreDialog) {
        EndpointAndSecretDialog(
            title = "自定义 LibreTranslate 地址", initialUrl = config.traditionalCustomUrl, urlLabel = "接口地址 (例如 https://xxx/translate，留空用默认)",
            initialModel = null, modelLabel = "", initialKey = null,
            allowEmptyUrl = true,
            onConfirm = { url, _, _ ->
                if (updateSaConfig { it.copy(traditionalCustomUrl = url) }) {
                    showCustomLibreDialog = false
                    Toast.makeText(context, if (url.isBlank()) "已恢复默认 LibreTranslate 地址" else "已保存自定义 LibreTranslate 地址", Toast.LENGTH_SHORT).show()
                    null
                } else {
                    "保存自定义 LibreTranslate 地址失败，请重试"
                }
            },
            onDismiss = { showCustomLibreDialog = false }
        )
    }

    pendingDeleteLexicon?.let { target ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除离线词库？",
                message = "确定要删除离线词库「${target.name}」（${target.entryCount} 条词句）吗？删除后需重新导入或下载。",
                confirmLabel = "确认删除",
                destructive = true,
                onConfirm = {
                    if (deletingLexicon) return@GmoConfirmSpec
                    pendingDeleteLexicon = null
                    deletingLexicon = true
                    val wasActive = config.activeLexiconId == target.id
                    scope.launch {
                        try {
                            val outcome = deleteLexiconWithConfigConsistency(
                                targetName = target.name,
                                isCurrentlyActive = wasActive,
                                clearActiveConfig = {
                                    updateSaConfig { sa ->
                                        if (sa.activeLexiconId == target.id) {
                                            sa.copy(activeLexiconId = "", activeLexiconName = "")
                                        } else sa
                                    }
                                },
                                restoreActiveConfig = {
                                    updateSaConfig { sa ->
                                        if (sa.activeLexiconId.isEmpty()) {
                                            sa.copy(activeLexiconId = target.id, activeLexiconName = target.name)
                                        } else sa
                                    }
                                },
                                deleteFilesOnDisk = {
                                    runCatchingCancellable {
                                        withContext(Dispatchers.IO) {
                                            ScreenAssistantAttachmentManager.deleteLexicon(context, target.id)
                                        }
                                    }
                                }
                            )
                            when (outcome) {
                                LexiconDeleteOutcome.Deleted -> {
                                    refreshAttachments()
                                    Toast.makeText(context, "已删除词库「${target.name}」", Toast.LENGTH_SHORT).show()
                                }
                                is LexiconDeleteOutcome.ConfigClearFailed -> {
                                    Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                                }
                                is LexiconDeleteOutcome.FileDeleteFailed -> {
                                    AppRuntimeLogStore.warn(
                                        RuntimeLogCategory.FILE,
                                        "LEXICON_DELETE_FAIL",
                                        outcome.message.take(80)
                                    )
                                    Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        } finally {
                            deletingLexicon = false
                        }
                    }
                }
            ),
            busy = deletingLexicon,
            onDismiss = { if (!deletingLexicon) pendingDeleteLexicon = null }
        )
    }

    if (showDownloadLexiconDialog) {
        DownloadLexiconDialog(
            onDownload = { url, name, sha256, onDone ->
                scope.launch {
                    try {
                        runCatchingCancellable {
                            ScreenAssistantAttachmentManager.downloadLexiconFromUrl(
                                context = context,
                                rawUrl = url,
                                displayName = name,
                                expectedSha256 = sha256
                            )
                        }.fold(
                            onSuccess = { res ->
                                res.onSuccess { added ->
                                    refreshAttachments()
                                    val activated = updateSaConfig {
                                        it.copy(activeLexiconId = added.id, activeLexiconName = added.name)
                                    }
                                    val msg = if (activated) {
                                        "词库下载并启用成功：${added.entryCount} 条"
                                    } else {
                                        "词库已下载（${added.entryCount} 条），但自动启用保存失败，请稍后手动启用"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    showDownloadLexiconDialog = false
                                }.onFailure { err ->
                                    Toast.makeText(context, "下载失败: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            },
                            onFailure = { err ->
                                AppRuntimeLogStore.warn(
                                    RuntimeLogCategory.FILE,
                                    "LEXICON_DOWNLOAD_FAIL",
                                    err.message.orEmpty().take(80)
                                )
                                Toast.makeText(context, "下载失败: ${err.message ?: "请稍后重试"}", Toast.LENGTH_LONG).show()
                            }
                        )
                    } finally {
                        onDone()
                    }
                }
            },
            onDismiss = { showDownloadLexiconDialog = false }
        )
    }

    if (showLsposedWarningDialog) {
        WorkspaceDialogFrame(
            title = "实验性功能与系统框架风险提示",
            onDismiss = { showLsposedWarningDialog = false },
            scrollableContent = true,
            confirmButton = {
                Button(onClick = {
                    if (updateSaConfig { it.copy(lsposedViewCaptureEnabled = true) }) {
                        breenoProbeTrigger++
                        showLsposedWarningDialog = false
                    }
                }) { Text("确认开启") }
            },
            dismissButton = { TextButton(onClick = { showLsposedWarningDialog = false }) { Text("取消") } }
        ) {
            Text("• 未经真机充分测试：此方案为实验性实现，不同机型/ROM（如 Android 16 / ColorOS 16）可能拦截系统 ViewDebug 抓取或返回空白图。", fontSize = 13.sp)
            Text("• 使用要求：需在 LSPosed 中启用本模块并「仅勾选系统框架 (android)」，然后重启手机。本模块绝不注入任何第三方应用。", fontSize = 13.sp)
            Text(
                "• 风险与已知限制：会在 system_server 注册受 UID 校验的私有 Binder 事务；" +
                    "抓图时可能造成目标应用短暂掉帧；分辨率以屏幕控件尺寸为上限，且不支持 WebView / Flutter / Compose 自绘图片。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun targetLanguageLabel(code: String): String = when (code) {
    "zh-CN" -> "简体中文 (zh-CN)"
    "zh-TW" -> "繁体中文 (zh-TW)"
    "en" -> "English (en)"
    "ja" -> "日本語 (ja)"
    "ko" -> "한국어 (ko)"
    else -> code
}

internal fun resolveEndpointNextKey(
    initialKey: String?,
    keyEdited: Boolean,
    apiKey: String
): String? = if (initialKey == null || !keyEdited) null else apiKey.trim()

@androidx.compose.runtime.Stable
private class EndpointDialogDraftState(
    initialUrl: String,
    val initialModel: String?,
    val initialKey: String?,
    val allowEmptyUrl: Boolean
) {
    var url by mutableStateOf(initialUrl)
    var model by mutableStateOf(initialModel.orEmpty())
    var apiKey by mutableStateOf(initialKey.orEmpty())
    var keyEdited by mutableStateOf(false)
    var attemptedSubmit by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var submitError by mutableStateOf<String?>(null)
    var pendingBilibiliPreset by mutableStateOf<Pair<String, String>?>(null)

    val urlError: String? get() = validateHttpEndpointUrl(url, allowEmpty = allowEmptyUrl)
    val modelError: String? get() = "模型名称不能为空".takeIf { initialModel != null && model.trim().isEmpty() }

    fun syncLoadedKey(loadedKey: String?, keyReady: Boolean) {
        if (keyReady && !keyEdited && loadedKey != null) apiKey = loadedKey
    }

    fun applyPreset(presetUrl: String, presetModel: String, setBilibiliKey: Boolean) {
        url = presetUrl
        if (initialModel != null) model = presetModel
        if (setBilibiliKey) {
            apiKey = "index"
            keyEdited = true
        }
    }

    fun onPresetClicked(presetUrl: String, presetModel: String, keyReady: Boolean) {
        submitError = null
        when (evaluateEndpointPresetAction(presetUrl, initialKey, apiKey, keyReady)) {
            EndpointPresetAction.APPLY_URL_MODEL_ONLY -> applyPreset(presetUrl, presetModel, setBilibiliKey = false)
            EndpointPresetAction.APPLY_WITH_BILIBILI_KEY -> applyPreset(presetUrl, presetModel, setBilibiliKey = true)
            EndpointPresetAction.CONFIRM_OVERWRITE_EXISTING_KEY -> pendingBilibiliPreset = presetUrl to presetModel
        }
    }
}

@Composable
private fun EndpointAndSecretDialog(
    title: String,
    initialUrl: String,
    urlLabel: String,
    initialModel: String?,
    modelLabel: String,
    initialKey: String?,
    keyReady: Boolean = true,
    allowEmptyUrl: Boolean = false,
    presets: List<Triple<String, String, String>> = emptyList(),
    helperNote: String? = null,
    onConfirm: suspend (url: String, model: String, key: String?) -> String?,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val colors = GmoTheme.colors
    val state = remember { EndpointDialogDraftState(initialUrl, initialModel, initialKey, allowEmptyUrl) }
    LaunchedEffect(initialKey, keyReady) {
        state.syncLoadedKey(initialKey, keyReady)
    }

    fun submitEndpoint() {
        state.attemptedSubmit = true
        state.submitError = null
        if (state.urlError != null || state.modelError != null) return
        val nextKey = resolveEndpointNextKey(initialKey, state.keyEdited, state.apiKey)
        state.saving = true
        scope.launch {
            try {
                state.submitError = onConfirm(state.url.trim(), state.model.trim(), nextKey)
            } finally {
                state.saving = false
            }
        }
    }

    WorkspaceDialogFrame(
        title = title,
        onDismiss = { if (!state.saving) onDismiss() },
        dismissOnClickOutside = !state.saving,
        scrollableContent = true,
        confirmButton = {
            Button(enabled = !state.saving, onClick = ::submitEndpoint) {
                Text(if (state.saving) "保存中…" else "保存")
            }
        },
        dismissButton = { TextButton(enabled = !state.saving, onClick = onDismiss) { Text("取消") } }
    ) {
        EndpointPresetStrip(presets, enabled = !state.saving) { presetUrl, presetModel ->
            state.onPresetClicked(presetUrl, presetModel, keyReady)
        }
        EndpointDialogFields(
            url = state.url,
            urlLabel = urlLabel,
            urlError = state.urlError.takeIf { state.attemptedSubmit || state.url.isNotEmpty() },
            onUrlChange = { state.url = it; state.submitError = null },
            showModel = initialModel != null,
            model = state.model,
            modelLabel = modelLabel,
            modelError = state.modelError.takeIf { state.attemptedSubmit || state.model.isEmpty() },
            onModelChange = { state.model = it; state.submitError = null },
            showKey = initialKey != null,
            apiKey = state.apiKey,
            keyReady = keyReady,
            keyEdited = state.keyEdited,
            enabled = !state.saving,
            onKeyChange = { state.apiKey = it; state.keyEdited = true; state.submitError = null },
            helperNote = helperNote
        )
        state.submitError?.let { err -> Text(text = err, fontSize = 12.sp, color = colors.destructive) }
    }
    BilibiliPresetOverwriteConfirmDialog(
        pendingPreset = state.pendingBilibiliPreset,
        keyReady = keyReady,
        saving = state.saving,
        onConfirm = { presetUrl, presetModel ->
            state.applyPreset(presetUrl, presetModel, setBilibiliKey = true)
            state.pendingBilibiliPreset = null
        },
        onDismiss = { state.pendingBilibiliPreset = null }
    )
}

@Composable
private fun BilibiliPresetOverwriteConfirmDialog(
    pendingPreset: Pair<String, String>?,
    keyReady: Boolean,
    saving: Boolean,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    pendingPreset?.let { (presetUrl, presetModel) ->
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "切换为 B 站免 Key 预设？",
                message = if (!keyReady) {
                    "本机密钥仍在读取中，切换为 B 站免 Key 预设会将密钥覆盖为占位值「index」，可能覆盖已保存的 API Key。是否继续？"
                } else {
                    "检测到当前已有独立 API Key，切换为 B 站免 Key 预设会将该密钥覆盖为占位值「index」（不会把原密钥发给 B 站接口）。确定继续吗？"
                },
                confirmLabel = "确认切换并覆盖",
                destructive = true,
                onConfirm = { onConfirm(presetUrl, presetModel) }
            ),
            busy = saving,
            onDismiss = onDismiss
        )
    }
}

@Composable
private fun EndpointDialogFields(
    url: String,
    urlLabel: String,
    urlError: String?,
    onUrlChange: (String) -> Unit,
    showModel: Boolean,
    model: String,
    modelLabel: String,
    modelError: String?,
    onModelChange: (String) -> Unit,
    showKey: Boolean,
    apiKey: String,
    keyReady: Boolean,
    keyEdited: Boolean,
    enabled: Boolean = true,
    onKeyChange: (String) -> Unit,
    helperNote: String?
) {
    val colors = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = url,
        onValueChange = onUrlChange,
        label = { Text(urlLabel) },
        enabled = enabled,
        isError = urlError != null,
        supportingText = urlError?.let { err -> { Text(err, color = colors.destructive) } },
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
    if (showModel) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = model,
            onValueChange = onModelChange,
            label = { Text(modelLabel) },
            enabled = enabled,
            isError = modelError != null,
            supportingText = modelError?.let { err -> { Text(err, color = colors.destructive) } },
            singleLine = true,
            colors = colors,
            modifier = Modifier.fillMaxWidth()
        )
    }
    if (showKey) {
        EndpointSecretField(apiKey, keyReady, keyEdited, enabled, onKeyChange)
    }
    if (!helperNote.isNullOrBlank()) {
        Text(text = helperNote, fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EndpointSecretField(
    apiKey: String,
    keyReady: Boolean,
    keyEdited: Boolean,
    enabled: Boolean,
    onChange: (String) -> Unit
) {
    val keyHint = if (!keyReady && !keyEdited) "正在读取已保存密钥（留空不会覆盖）" else "API Key（仅存本机，不随配置分享）"
    com.example.globalminusone.ui.shared.GmoTextField(
        value = apiKey,
        onValueChange = onChange,
        label = { Text(keyHint) },
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun EndpointPresetStrip(
    presets: List<Triple<String, String, String>>,
    enabled: Boolean = true,
    onApply: (url: String, model: String) -> Unit
) {
    if (presets.isEmpty()) return
    val colors = GmoTheme.colors
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        presets.forEach { (label, presetUrl, presetModel) ->
            Button(
                enabled = enabled,
                onClick = { onApply(presetUrl, presetModel) },
                shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.surfaceControl,
                    contentColor = colors.textPrimary
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f)
            ) { Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun DownloadLexiconDialog(
    onDownload: (url: String, name: String, sha256: String, onDone: () -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("自定义离线词库") }
    var sha256 by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    val nameError = "词库名称不能为空".takeIf { name.trim().isEmpty() }
    val urlError = validateHttpEndpointUrl(url, allowEmpty = false, httpsOnly = true)
    val shaError = validateOptionalSha256(sha256)

    WorkspaceDialogFrame(
        title = "下载离线词库附件",
        subtitle = "支持 TSV / 纯文本 (source<TAB>target 或 |||) / JSON / .gz",
        onDismiss = { if (!downloading) onDismiss() },
        dismissOnClickOutside = !downloading,
        scrollableContent = true,
        confirmButton = {
            Button(enabled = !downloading, onClick = {
                attemptedSubmit = true
                if (nameError == null && urlError == null && shaError == null) {
                    downloading = true
                    onDownload(url.trim(), name.trim(), sha256.trim()) { downloading = false }
                }
            }) { Text(if (downloading) "下载中…" else "开始下载") }
        },
        dismissButton = { TextButton(enabled = !downloading, onClick = onDismiss) { Text("取消") } }
    ) {
        DownloadLexiconFields(
            name = name,
            onNameChange = { name = it },
            nameError = nameError.takeIf { attemptedSubmit || name.isNotEmpty() },
            url = url,
            onUrlChange = { url = it },
            urlError = urlError.takeIf { attemptedSubmit || url.isNotEmpty() },
            sha256 = sha256,
            onShaChange = { sha256 = it },
            shaError = shaError,
            enabled = !downloading
        )
    }
}

@Composable
private fun DownloadLexiconFields(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: String?,
    url: String,
    onUrlChange: (String) -> Unit,
    urlError: String?,
    sha256: String,
    onShaChange: (String) -> Unit,
    shaError: String?,
    enabled: Boolean
) {
    val colors = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text("词库名称") },
        isError = nameError != null,
        supportingText = nameError?.let { err -> { Text(err, color = colors.destructive) } },
        enabled = enabled,
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
    com.example.globalminusone.ui.shared.GmoTextField(
        value = url,
        onValueChange = onUrlChange,
        label = { Text("下载地址 (https://...)") },
        isError = urlError != null,
        supportingText = urlError?.let { err -> { Text(err, color = colors.destructive) } },
        enabled = enabled,
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
    com.example.globalminusone.ui.shared.GmoTextField(
        value = sha256,
        onValueChange = onShaChange,
        label = { Text("可选 SHA-256 校验值") },
        isError = shaError != null,
        supportingText = shaError?.let { err -> { Text(err, color = colors.destructive) } },
        enabled = enabled,
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
}
