package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.state.WorkspaceBehaviorSlice
import com.example.globalminusone.data.state.WorkspaceExtendSlice
import com.example.globalminusone.data.state.toWorkspaceBehaviorSlice
import com.example.globalminusone.data.state.toWorkspaceExtendSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun resolveBehaviorScrollIndex(group: String): Int? = when (group) {
    "启动与自动收起" -> 0
    "负一屏", "显示层级与网格", "Root" -> 1
    else -> null
}

internal fun resolveExtendScrollIndex(group: String): Int? = when (group) {
    "自定义卡片" -> 0
    "通知" -> 1
    "其它" -> 2
    "护眼与滤色" -> 3
    else -> null
}

@Composable
internal fun WorkspaceBehaviorSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onConsumePendingGroup: (Long) -> Unit = {}
) {
    val adv by repository.collectStateSlice { it.toWorkspaceBehaviorSlice() }
    val latestConsume by rememberUpdatedState(onConsumePendingGroup)
    var showBlacklist by remember { mutableStateOf(false) }
    var showWidgetSafeMode by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        if (initialGroup.isNotBlank()) {
            resolveBehaviorScrollIndex(initialGroup)?.let { listState.animateScrollToItem(it) }
            latestConsume(jumpNonce)
        }
    }

    val colors = GmoTheme.colors
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(colors.sheetBg),
        contentPadding = PaddingValues(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GmoMetricsDp.SECTION_GAP.dp)
    ) {
        item { BehaviorLaunchCard(adv, repository) { showBlacklist = true } }
        item { BehaviorLockAndRootCard(adv, repository) { showWidgetSafeMode = true } }
    }

    if (showBlacklist) {
        AppPickerDialog(
            title = "选择黑名单应用",
            initialSelected = adv.blacklistPackages,
            onConfirm = { selected ->
                repository.updateAdvancedConfig { it.copy(blacklistPackages = selected) }
                showBlacklist = false
            },
            onDismiss = { showBlacklist = false }
        )
    }
    if (showWidgetSafeMode) {
        WidgetSafeModeDialog(repository = repository, onDismiss = { showWidgetSafeMode = false })
    }
}

@NonRestartableComposable
@Composable
private fun BehaviorLaunchCard(
    adv: WorkspaceBehaviorSlice,
    repository: MinusOneRepository,
    onOpenBlacklist: () -> Unit
) {
    val behaviors = IconClickBehavior.entries
    WorkspaceSectionCard(title = "启动与自动收起") {
        PanelOpenPagePreferenceRow(repository = repository)
        WorkspaceOptionStrip(
            title = "桌面图标点击行为",
            options = behaviors.map { it.label },
            selectedIndex = behaviors.indexOf(adv.iconClickBehavior).coerceAtLeast(0),
            onSelect = { idx -> repository.updateAdvancedConfig { it.copy(iconClickBehavior = behaviors[idx]) } }
        )
        WorkspaceSwitchRow(
            title = "横屏自动关闭",
            checked = adv.autoCloseInLandscape,
            onCheckedChange = { v -> repository.updateAdvancedConfig { it.copy(autoCloseInLandscape = v) } },
            subtitle = "仅在手机横屏时自动收起，平板横屏保持可用"
        )
        WorkspaceSwitchRow("点击小部件自动收起", adv.autoCloseOnWidgetClick, { v ->
            repository.updateAdvancedConfig { it.copy(autoCloseOnWidgetClick = v) }
        })
        WorkspaceActionRow(
            title = "应用黑名单",
            subtitle = "进入指定应用时自动关闭负一屏",
            onClick = onOpenBlacklist,
            trailing = "${adv.blacklistPackages.size} 项"
        )
    }
}

internal class RootModeAuthController(
    private val scope: CoroutineScope,
    private val requestAuthorization: suspend () -> Boolean,
    private val onSetRootModeEnabled: (Boolean) -> Unit,
    private val onAuthorizingChange: (Boolean) -> Unit = {},
    private val onFeedback: (Boolean) -> Unit = {}
) {
    private var generation = 0L
    private var activeJob: Job? = null

    val isAuthorizing: Boolean
        get() = activeJob?.isActive == true

    fun onToggle(enabled: Boolean) {
        if (!enabled) {
            generation += 1L
            activeJob?.cancel()
            activeJob = null
            onAuthorizingChange(false)
            onSetRootModeEnabled(false)
            return
        }
        if (activeJob?.isActive == true) return
        val token = ++generation
        onAuthorizingChange(true)
        val job = scope.launch {
            val granted = try {
                runCatchingCancellable { requestAuthorization() }.getOrDefault(false)
            } finally {
                if (activeJob === coroutineContext[Job]) activeJob = null
                if (token == generation) onAuthorizingChange(false)
            }
            if (token != generation) return@launch
            if (granted) onSetRootModeEnabled(true)
            onFeedback(granted)
        }
        if (job.isActive) activeJob = job
    }

    fun cancel() {
        generation += 1L
        activeJob?.cancel()
        activeJob = null
        onAuthorizingChange(false)
    }
}

@Composable
private fun BehaviorLockAndRootCard(
    adv: WorkspaceBehaviorSlice,
    repository: MinusOneRepository,
    onOpenWidgetSafeMode: () -> Unit
) {
    val context = LocalContext.current
    val authScope = rememberCoroutineScope()
    var rootAuthorizing by remember { mutableStateOf(false) }
    val rootAuthController = remember(authScope, repository, context) {
        RootModeAuthController(
            scope = authScope,
            requestAuthorization = { UserRootSession.requestAuthorization().succeeded },
            onSetRootModeEnabled = { enabled ->
                repository.updateAdvancedConfig { it.copy(rootModeEnabled = enabled) }
            },
            onAuthorizingChange = { rootAuthorizing = it },
            onFeedback = { granted ->
                Toast.makeText(
                    context,
                    if (granted) "Root 授权已就绪" else "Root 授权未成功",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
    DisposableEffect(rootAuthController) {
        onDispose { rootAuthController.cancel() }
    }
    WorkspaceSectionCard(title = "布局保护与系统权限") {
        WorkspaceSwitchRow("锁定布局", adv.layoutLocked, repository::setLayoutLocked,
            subtitle = "锁定后禁止误删、拖动与修改样式")
        WorkspaceActionRow(
            title = "小部件安全模式与管理",
            subtitle = "暂停小部件渲染或一键移除异常小部件",
            onClick = onOpenWidgetSafeMode,
            trailing = if (adv.widgetSafeMode) "安全模式中" else "管理"
        )
        OverlayLayerSettingsItem(repository = repository, highestOverlayLevel = adv.highestOverlayLevel)
        WorkspaceSliderRow("自由布局宽度等分", adv.gridColumns.toFloat(), 8f..64f, "${adv.gridColumns}", { c ->
            repository.updateAdvancedConfig { it.copy(gridColumns = c.toInt()) }
        })
        val currentUnits = BatteryCurrentUnitMode.entries
        WorkspaceOptionStrip(
            title = "实时电量电流单位",
            options = currentUnits.map { it.label },
            selectedIndex = currentUnits.indexOf(adv.batteryCurrentUnitMode).coerceAtLeast(0),
            onSelect = { idx ->
                repository.updateAdvancedConfig { it.copy(batteryCurrentUnitMode = currentUnits[idx]) }
            },
            optionHints = listOf(
                "自动：按系统电池电流数值量级自动换算为 mA",
                "μA：强制将系统原始读数按微安换算（数值偏大 1000 倍时选此项）",
                "mA：强制将系统原始读数直接按毫安显示（数值偏小 1000 倍时选此项）"
            )
        )
        WorkspaceSwitchRow("自动跳转辅助服务", adv.autoJumpAccessibility, { v ->
            repository.updateAdvancedConfig { it.copy(autoJumpAccessibility = v) }
        }, subtitle = "缺失权限时自动拉起系统无障碍设置")
        WorkspaceSwitchRow(
            title = "Root 模式",
            checked = adv.rootModeEnabled || rootAuthorizing,
            onCheckedChange = { enabled -> rootAuthController.onToggle(enabled) },
            subtitle = if (rootAuthorizing) "正在请求 Root 授权，再次点击可取消" else "开启时预热 Root 会话权限"
        )
    }
}

@Composable
internal fun WorkspaceExtendSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onConsumePendingGroup: (Long) -> Unit = {},
    autoLaunchCustomCardImportToken: Long = 0L,
    onConsumeCustomCardImportToken: () -> Unit = {}
) {
    val ext by repository.collectStateSlice { it.toWorkspaceExtendSlice() }
    val latestConsume by rememberUpdatedState(onConsumePendingGroup)
    var showScenario by remember { mutableStateOf(false) }
    var showSpotlightPrefixes by remember { mutableStateOf(false) }
    var showEyeColor by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        if (initialGroup.isNotBlank()) {
            resolveExtendScrollIndex(initialGroup)?.let { listState.animateScrollToItem(it) }
            latestConsume(jumpNonce)
        }
    }
    val colors = GmoTheme.colors
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(colors.sheetBg),
        contentPadding = PaddingValues(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GmoMetricsDp.SECTION_GAP.dp)
    ) {
        item {
            WorkspaceSectionCard(title = "自定义卡片（JSON / HTML·JS 扩展）") {
                CustomCardSettingsEntry(
                    autoLaunchImportToken = autoLaunchCustomCardImportToken,
                    onConsumeAutoLaunchImport = onConsumeCustomCardImportToken
                )
            }
        }
        item { WorkspaceSectionCard(title = "通知提醒") { NotificationPreferences(repository) } }
        item {
            ExtendScenarioCard(
                repository = repository,
                autoCopyCode = ext.autoCopyVerificationCode,
                ruleCount = ext.scenarioModeCount,
                customPrefixCount = ext.customSpotlightPrefixCount,
                onOpenScenario = { showScenario = true },
                onOpenSpotlightPrefixes = { showSpotlightPrefixes = true }
            )
        }
        item { ExtendEyeCard(repository, ext.eyeProtectionEnabled) { showEyeColor = true } }
    }
    if (showScenario) ScenarioModeManageDialog(repository = repository, onDismiss = { showScenario = false })
    if (showSpotlightPrefixes) SpotlightPrefixSettingsDialog(repository = repository, onDismiss = { showSpotlightPrefixes = false })
    if (showEyeColor) {
        EyeProtectionColorDialog(
            currentColor = ext.eyeProtectionColorHex,
            onSelect = { hex ->
                repository.updateAdvancedConfig { it.copy(eyeProtectionColorHex = hex) }
                showEyeColor = false
            },
            onDismiss = { showEyeColor = false }
        )
    }
}

@NonRestartableComposable
@Composable
private fun ExtendScenarioCard(
    repository: MinusOneRepository,
    autoCopyCode: Boolean,
    ruleCount: Int,
    customPrefixCount: Int,
    onOpenScenario: () -> Unit,
    onOpenSpotlightPrefixes: () -> Unit
) {
    WorkspaceSectionCard(title = "验证码与情景模式") {
        WorkspaceSwitchRow("短信验证码自动复制", autoCopyCode, { v ->
            repository.updateAdvancedConfig { it.copy(autoCopyVerificationCode = v) }
        })
        WorkspaceActionRow(
            title = "应用情景规则",
            subtitle = "按应用自动调整音量与亮度",
            onClick = onOpenScenario,
            trailing = "$ruleCount 项"
        )
        WorkspaceActionRow(
            title = "Spotlight 自定义搜索前缀",
            subtitle = "配置键盘快启自定义前缀指令，支持 /shot /ocr /lock /home",
            onClick = onOpenSpotlightPrefixes,
            trailing = "$customPrefixCount 项"
        )
    }
}

@NonRestartableComposable
@Composable
private fun ExtendEyeCard(
    repository: MinusOneRepository,
    eyeProtectionEnabled: Boolean,
    onOpenEyeColor: () -> Unit
) {
    WorkspaceSectionCard(title = "全局护眼滤镜") {
        WorkspaceSwitchRow("开启全局护眼遮罩", eyeProtectionEnabled, { v ->
            repository.updateAdvancedConfig { it.copy(eyeProtectionEnabled = v) }
        })
        WorkspaceActionRow(
            title = "护眼滤色",
            subtitle = if (eyeProtectionEnabled) "选择暖黄、琥珀或淡绿护眼色阶" else "请先开启上方「全局护眼遮罩」开关",
            onClick = onOpenEyeColor,
            trailing = if (eyeProtectionEnabled) "调节" else "已禁用",
            enabled = eyeProtectionEnabled
        )
    }
}
