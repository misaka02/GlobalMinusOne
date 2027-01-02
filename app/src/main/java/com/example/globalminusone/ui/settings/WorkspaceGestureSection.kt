package com.example.globalminusone.ui.settings

import android.content.Context
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.enablePrimaryTriggerSpots
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.MAX_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MainTriggerSyncMode
import com.example.globalminusone.data.policy.MainTriggerSyncStatus
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.policy.resolveMainTriggerSyncStatus
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.restorePrimaryTriggerSpots
import com.example.globalminusone.data.state.WorkspaceGestureSlice
import com.example.globalminusone.data.state.toWorkspaceGestureSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectDistinctStateSlice
import kotlinx.coroutines.launch

internal enum class RealScreenTriggerDragBlockReason(val message: String) {
    NO_OVERLAY_PERMISSION("请先授予「悬浮窗」权限，再进入实屏拖拽定位"),
    SERVICE_DISABLED("请先在「概览」页开启全局负一屏服务"),
    LAYOUT_LOCKED("布局已锁定，请先解锁后再拖拽调整触发区")
}

internal fun checkRealScreenTriggerZoneDragBlocked(
    canDrawOverlays: Boolean,
    serviceEnabled: Boolean,
    layoutLocked: Boolean
): RealScreenTriggerDragBlockReason? = when {
    !canDrawOverlays -> RealScreenTriggerDragBlockReason.NO_OVERLAY_PERMISSION
    !serviceEnabled -> RealScreenTriggerDragBlockReason.SERVICE_DISABLED
    layoutLocked -> RealScreenTriggerDragBlockReason.LAYOUT_LOCKED
    else -> null
}

internal fun canLaunchRealScreenTriggerZoneDrag(
    context: Context,
    repository: MinusOneRepository,
    showToast: Boolean = true
): Boolean {
    val state = repository.state.value
    val blocked = checkRealScreenTriggerZoneDragBlocked(
        canDrawOverlays = Settings.canDrawOverlays(context),
        serviceEnabled = state.triggerConfig.serviceEnabled,
        layoutLocked = state.advancedConfig.layoutLocked
    )
    if (blocked != null) {
        if (showToast) Toast.makeText(context, blocked.message, Toast.LENGTH_LONG).show()
        return false
    }
    return true
}

internal fun launchRealScreenTriggerZoneDrag(
    context: Context,
    repository: MinusOneRepository,
    spotId: String? = null
): Boolean {
    if (!canLaunchRealScreenTriggerZoneDrag(context, repository, showToast = true)) return false
    val started = OverlayService.openTriggerZoneOverlay(context, spotId)
    if (!started) {
        Toast.makeText(context, "未能拉起实屏触发区定位层，请确认服务正常运行", Toast.LENGTH_LONG).show()
    }
    return started
}

@Composable
internal fun WorkspaceGestureSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onConsumePendingGroup: (Long) -> Unit = {},
    onNavigateToBall: () -> Unit
) {
    val context = LocalContext.current
    val latestConsume by rememberUpdatedState(onConsumePendingGroup)
    val gestureSlice by repository.collectDistinctStateSlice(
        key = "workspace-gesture-section",
        areEquivalent = WorkspaceGestureSlice::hasSameInputs
    ) { it.toWorkspaceGestureSlice() }
    val cfg = gestureSlice.triggerConfig
    val ball = gestureSlice.suspensionBallConfig
    val syncStatus = remember(gestureSlice.triggerConfig, gestureSlice.suspensionBallConfig, gestureSlice.triggerSpots) {
        resolveMainTriggerSyncStatus(
            gestureSlice.triggerConfig,
            gestureSlice.suspensionBallConfig,
            gestureSlice.triggerSpots
        )
    }
    var edgeTarget by remember { mutableStateOf<String?>(null) }
    var ballTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrollToMultiSpots: () -> Unit = {
        resolveGestureScrollIndex("多呼出口", cfg.triggerWay, syncStatus.mode)?.let { idx ->
            scope.launch { listState.animateScrollToItem(idx) }
        }
    }
    LaunchedEffect(initialGroup, jumpNonce) {
        if (initialGroup.isNotBlank()) {
            resolveGestureScrollIndex(initialGroup, cfg.triggerWay, syncStatus.mode)?.let {
                listState.animateScrollToItem(it)
            }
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
        triggerSectionListItems(
            context = context,
            slice = gestureSlice,
            cfg = cfg,
            ball = ball,
            syncStatus = syncStatus,
            repository = repository,
            onOpenRealScreenDrag = { launchRealScreenTriggerZoneDrag(context, repository) },
            onOpenRealScreenDragForSpot = { spotId -> launchRealScreenTriggerZoneDrag(context, repository, spotId) },
            onScrollToMultiSpots = scrollToMultiSpots,
            onEditEdgeAction = { edgeTarget = it },
            onEditBallAction = { ballTarget = it },
            onNavigateToBall = onNavigateToBall
        )
    }

    GestureDialogHosts(
        cfg = cfg,
        ball = ball,
        edgeTarget = edgeTarget,
        ballTarget = ballTarget,
        repository = repository,
        onClearEdge = { edgeTarget = null },
        onClearBall = { ballTarget = null }
    )
}

private val SLIDE_SCROLL_INDICES = mapOf(
    "触发" to 2, "位置" to 2, "区域" to 3, "反馈与避让" to 4, "手势条动作" to 5, "悬浮球" to 6, "多呼出口" to 7
)

private val SIDE_PULLDOWN_SCROLL_INDICES = mapOf(
    "触发" to 2, "位置" to 2, "区域" to 3, "反馈与避让" to 4, "悬浮球" to 5, "多呼出口" to 6
)

private fun resolveDelegatedCustomScrollIndex(group: String, triggerWay: TriggerWay): Int? {
    val multiSpotIndex = if (triggerWay == TriggerWay.SUSPENSION_BALL) 3 else 4
    return when (group) {
        "触发", "位置", "区域", "反馈与避让", "手势条动作" -> 2
        "悬浮球" -> if (triggerWay == TriggerWay.SUSPENSION_BALL) 2 else 3
        "多呼出口" -> multiSpotIndex
        else -> null
    }
}

internal fun resolveGestureScrollIndex(
    group: String,
    triggerWay: TriggerWay = TriggerWay.SLIDE,
    syncMode: MainTriggerSyncMode = MainTriggerSyncMode.PRIMARY_DIRECT
): Int? {
    val delegatedToMultiSpot = triggerWay != TriggerWay.NONE &&
        (syncMode == MainTriggerSyncMode.CUSTOM_ONLY_NO_PRIMARY ||
            syncMode == MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE)
    if (delegatedToMultiSpot) return resolveDelegatedCustomScrollIndex(group, triggerWay)
    return when (triggerWay) {
        TriggerWay.NONE -> when (group) {
            "悬浮球" -> 2
            "多呼出口" -> 3
            else -> null
        }
        TriggerWay.SUSPENSION_BALL -> if (group == "多呼出口") 6 else null
        TriggerWay.SIDE_PULLDOWN -> SIDE_PULLDOWN_SCROLL_INDICES[group]
        TriggerWay.SLIDE, TriggerWay.SECOND_SLIDE -> SLIDE_SCROLL_INDICES[group]
    }
}

@Suppress("LongParameterList")
private fun androidx.compose.foundation.lazy.LazyListScope.triggerSectionListItems(
    context: Context,
    slice: WorkspaceGestureSlice,
    cfg: TriggerConfig,
    ball: com.example.globalminusone.data.SuspensionBallConfig,
    syncStatus: MainTriggerSyncStatus,
    repository: MinusOneRepository,
    onOpenRealScreenDrag: () -> Unit,
    onOpenRealScreenDragForSpot: (String) -> Boolean,
    onScrollToMultiSpots: () -> Unit,
    onEditEdgeAction: (String) -> Unit,
    onEditBallAction: (String) -> Unit,
    onNavigateToBall: () -> Unit
) {
    val effectiveSpots = resolveEffectiveTriggerSpots(slice.triggerConfig, slice.suspensionBallConfig, slice.triggerSpots)
    val firstEnabledSpotId = effectiveSpots.firstOrNull { it.enabled }?.id
    val primaryDelegatedToCustom = cfg.triggerWay != TriggerWay.NONE &&
        (syncStatus.mode == MainTriggerSyncMode.CUSTOM_ONLY_NO_PRIMARY ||
            syncStatus.mode == MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE)
    item { TriggerWaySelectorCard(cfg, repository) }
    when {
        cfg.triggerWay == TriggerWay.NONE -> item {
            TriggerDisabledStatusCard {
                repository.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SIDE_PULLDOWN) }
            }
        }
        primaryDelegatedToCustom -> {
            item {
                TriggerEdgeLivePreview(
                    config = cfg,
                    effectiveSpots = effectiveSpots,
                    baseBallConfig = ball,
                    syncStatus = syncStatus
                )
            }
            item {
                CustomSpotsManagedNoticeCard(
                    syncStatus = syncStatus,
                    canRestorePrimary = effectiveSpots.size < MAX_TRIGGER_SPOTS,
                    onManageSpots = onScrollToMultiSpots,
                    onOpenRealScreenDrag = {
                        if (firstEnabledSpotId != null) onOpenRealScreenDragForSpot(firstEnabledSpotId)
                        else onOpenRealScreenDrag()
                    },
                    onRestoreOrEnablePrimary = {
                        val applied = if (syncStatus.mode == MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE) {
                            repository.enablePrimaryTriggerSpots()
                        } else {
                            repository.restorePrimaryTriggerSpots()
                        }
                        if (!applied) {
                            Toast.makeText(context, "操作失败（可能布局已锁定或呼出口数量已达上限）", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
        cfg.triggerWay == TriggerWay.SUSPENSION_BALL -> suspensionBallSettingsItems(
            ball = ball,
            repository = repository,
            onOpenRealScreenDrag = onOpenRealScreenDrag,
            onSelectAction = onEditBallAction,
            syncStatus = syncStatus
        )
        cfg.triggerWay == TriggerWay.SIDE_PULLDOWN -> {
            item {
                TriggerEdgeLivePreview(
                    config = cfg,
                    effectiveSpots = effectiveSpots,
                    baseBallConfig = ball,
                    syncStatus = syncStatus
                )
            }
            item { TriggerPlacementCard(cfg, sidePullOnly = true, syncStatus = syncStatus, repository = repository) }
            item {
                TriggerGeometryCard(
                    cfg = cfg,
                    sidePullOnly = true,
                    syncStatus = syncStatus,
                    repository = repository,
                    onOpenRealScreenDrag = onOpenRealScreenDrag,
                    onScrollToMultiSpots = onScrollToMultiSpots
                )
            }
            item { TriggerFeedbackCard(cfg, multiSpotActive = slice.triggerSpots.isNotEmpty(), repository = repository) }
        }
        else -> {
            item {
                TriggerEdgeLivePreview(
                    config = cfg,
                    effectiveSpots = effectiveSpots,
                    baseBallConfig = ball,
                    syncStatus = syncStatus
                )
            }
            item { TriggerPlacementCard(cfg, sidePullOnly = false, syncStatus = syncStatus, repository = repository) }
            item {
                TriggerGeometryCard(
                    cfg = cfg,
                    sidePullOnly = false,
                    syncStatus = syncStatus,
                    repository = repository,
                    onOpenRealScreenDrag = onOpenRealScreenDrag,
                    onScrollToMultiSpots = onScrollToMultiSpots
                )
            }
            item { TriggerFeedbackCard(cfg, multiSpotActive = slice.triggerSpots.isNotEmpty(), repository = repository) }
            item { TriggerGestureGridCard(cfg, onEditEdgeAction) }
        }
    }
    if (cfg.triggerWay != TriggerWay.SUSPENSION_BALL) {
        item {
            WorkspaceActionRow(
                title = "悬浮球独立设置",
                subtitle = "各唤出模式参数已独立保存；前往查看或一键启用悬浮球",
                onClick = onNavigateToBall,
                trailing = "前往"
            )
        }
    }
    item {
        MultiTriggerSpotsCard(
            slice = slice,
            repository = repository,
            onOpenRealScreenDragForSpot = onOpenRealScreenDragForSpot
        )
    }
}

@NonRestartableComposable
@Composable
private fun GestureDialogHosts(
    cfg: TriggerConfig,
    ball: com.example.globalminusone.data.SuspensionBallConfig,
    edgeTarget: String?,
    ballTarget: String?,
    repository: MinusOneRepository,
    onClearEdge: () -> Unit,
    onClearBall: () -> Unit
) {
    edgeTarget?.let { target ->
        GestureActionChoiceDialog(
            title = "手势条动作",
            currentAction = readTriggerGesture(cfg, target),
            onSelect = { action ->
                repository.updateTriggerConfig { TriggerModeProfilePolicy.syncActiveProfile(writeTriggerGesture(it, target, action)) }
                onClearEdge()
            },
            onDismiss = onClearEdge
        )
    }
    ballTarget?.let { target ->
        GestureActionChoiceDialog(
            title = "悬浮球动作",
            currentAction = readBallGesture(ball, target),
            onSelect = { action ->
                repository.updateSuspensionBallConfig { writeBallGesture(it, target, action) }
                onClearBall()
            },
            onDismiss = onClearBall
        )
    }
}

private fun updateEdgeMode(repository: MinusOneRepository, block: (TriggerConfig) -> TriggerConfig) {
    repository.updateTriggerConfig { cur -> TriggerModeProfilePolicy.syncActiveProfile(block(cur)) }
}

@NonRestartableComposable
@Composable
private fun TriggerWaySelectorCard(cfg: TriggerConfig, repository: MinusOneRepository) {
    val colors = GmoTheme.colors
    val ways = TriggerWay.entries
    val summary = when (cfg.triggerWay) {
        TriggerWay.SLIDE -> "边缘单次划动触发，参数按模式独立存档"
        TriggerWay.SECOND_SLIDE -> "首次触边布防、二次滑出触发，防误触"
        TriggerWay.SIDE_PULLDOWN -> "沿侧边下滑跟手拉出，内滑接力展开"
        TriggerWay.SUSPENSION_BALL -> "桌面悬浮球模式，下方显示悬浮球参数"
        TriggerWay.NONE -> "已停用边缘手势与悬浮球"
    }
    WorkspaceSectionCard(title = "主唤出方式", badge = "模式参数独立保存") {
        WorkspaceOptionStrip(
            title = "当前方式",
            options = ways.map { it.label },
            selectedIndex = ways.indexOf(cfg.triggerWay).coerceAtLeast(0),
            onSelect = { idx ->
                repository.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, ways[idx]) }
            },
            optionHints = ways.map { way ->
                when (way) {
                    TriggerWay.SLIDE -> "手势条单次滑出：从屏幕边缘向内一划即呼出负一屏"
                    TriggerWay.SECOND_SLIDE -> "二次滑出：首次触边布防、二次滑出触发，强力防游戏/返回误触"
                    TriggerWay.SIDE_PULLDOWN -> "侧边下滑：沿屏幕侧边向下跟手拉出，顺手内滑接力展开"
                    TriggerWay.SUSPENSION_BALL -> "悬浮球：桌面可贴边隐身的悬浮球，支持多方向滑动快捷动作"
                    TriggerWay.NONE -> "停用唤出：关闭全部边缘手势与悬浮球，仅保留手动打开入口"
                }
            }
        )
        Text(summary, fontSize = 11.5.sp, color = colors.textMuted)
    }
}

@NonRestartableComposable
@Composable
private fun TriggerDisabledStatusCard(onEnableSidePull: () -> Unit) {
    val colors = GmoTheme.colors
    WorkspaceSectionCard(title = "当前未启用任何唤出方式") {
        Text(
            "仍可通过桌面图标、通知栏或系统快捷方式进入设置，随时在上方重新启用。",
            fontSize = 12.sp,
            color = colors.textSecondary
        )
        Button(
            onClick = onEnableSidePull,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.ctaPrimaryBg, contentColor = colors.ctaPrimaryFg)
        ) {
            Text("一键启用侧边下滑唤出")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun CustomSpotsManagedNoticeCard(
    syncStatus: MainTriggerSyncStatus,
    canRestorePrimary: Boolean,
    onManageSpots: () -> Unit,
    onOpenRealScreenDrag: () -> Unit,
    onRestoreOrEnablePrimary: () -> Unit
) {
    val colors = GmoTheme.colors
    val isDisabledPrimary = syncStatus.mode == MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE
    val title = if (isDisabledPrimary) "主入口已停用 · 由自定义入口接管" else "当前由自定义呼出口统一管理"
    val body = if (isDisabledPrimary) {
        "默认主入口处于停用状态，修改主触发区设置不会作用于屏幕。请在下方「多呼出口」配置当前生效的 ${syncStatus.totalEnabledCount} 个自定义入口，或重新启用主入口。"
    } else {
        "默认主入口已移除，当前共有 ${syncStatus.totalEnabledCount} 个自定义呼出口生效。为避免无效开关，触发区外观与范围已收拢至下方「多呼出口」与实屏拖拽统一编辑。"
    }
    WorkspaceSectionCard(title = title, badge = "${syncStatus.totalEnabledCount} 个生效中") {
        Text(body, fontSize = 12.sp, color = colors.textSecondary)
        Button(
            onClick = onManageSpots,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.ctaPrimaryBg, contentColor = colors.ctaPrimaryFg)
        ) {
            Text("前往管理全部呼出口")
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = onOpenRealScreenDrag,
                shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp)
            ) {
                Text("实屏拖拽定位", fontSize = 12.sp, color = colors.accentText)
            }
            if (isDisabledPrimary || canRestorePrimary) {
                TextButton(onClick = onRestoreOrEnablePrimary) {
                    Text(
                        if (isDisabledPrimary) "重新启用主入口" else "恢复默认主入口",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary
                    )
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun TriggerPlacementCard(
    cfg: TriggerConfig,
    sidePullOnly: Boolean,
    syncStatus: MainTriggerSyncStatus,
    repository: MinusOneRepository
) {
    val positions = if (sidePullOnly) {
        listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    } else TriggerPosition.entries
    val sideModes = ShowSideMode.entries
    val effectivePosition = TriggerModeProfilePolicy.effectiveTriggerPosition(cfg)
    val scopeBadge = if (syncStatus.mode == MainTriggerSyncMode.PRIMARY_AND_CUSTOM) "仅作用于主入口" else ""
    WorkspaceSectionCard(
        title = if (sidePullOnly) "侧边下滑位置与灵敏度" else "手势条位置与灵敏度",
        badge = scopeBadge
    ) {
        WorkspaceOptionStrip("触发位置", positions.map { it.label }, positions.indexOf(effectivePosition).coerceAtLeast(0), { idx ->
            updateEdgeMode(repository) { it.withPosition(positions[idx]) }
        })
        WorkspaceOptionStrip(
            title = "面板默认呼出侧",
            options = sideModes.map { it.label },
            selectedIndex = sideModes.indexOf(cfg.defaultShowSide).coerceAtLeast(0),
            onSelect = { idx ->
                updateEdgeMode(repository) { it.copy(defaultShowSide = sideModes[idx]) }
            },
            optionHints = sideModes.map { mode ->
                when (mode) {
                    ShowSideMode.FOLLOW_TRIGGER -> "跟随触发侧：左手从左边唤出贴左、右手从右边唤出贴右"
                    ShowSideMode.LEFT -> "固定左侧：无论哪一侧触发，面板均从屏幕左侧展开"
                    ShowSideMode.RIGHT -> "固定右侧：无论哪一侧触发，面板均从屏幕右侧展开"
                    ShowSideMode.BOTTOM -> "底部抽屉：面板像底部卡片抽屉一样从屏幕底边上滑弹出"
                }
            }
        )
        if (effectivePosition == TriggerPosition.BOTTOM) {
            Text(
                "底部默认靠右避开 Home 手势区，可联动避让输入法",
                fontSize = 11.5.sp,
                color = GmoTheme.colors.textMuted
            )
        }
        if (cfg.triggerWay == TriggerWay.SECOND_SLIDE) {
            val minMs = com.example.globalminusone.data.policy.MIN_SECOND_SLIDE_TIMEOUT_MS
            val maxMs = com.example.globalminusone.data.policy.MAX_SECOND_SLIDE_TIMEOUT_MS
            val safeMs = cfg.secondSlideTimeoutMs.coerceIn(minMs, maxMs)
            WorkspaceSliderRow(
                "二次滑出时间窗", safeMs.toFloat(), minMs.toFloat()..maxMs.toFloat(), "$safeMs ms",
                { ms -> updateEdgeMode(repository) { it.copy(secondSlideTimeoutMs = ms.toInt().coerceIn(minMs, maxMs)) } }
            )
        }
        WorkspaceSliderRow(
            "最小触发距离",
            cfg.minimumSwipeDistanceDp.coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP).toFloat(),
            MIN_TRIGGER_SWIPE_DP.toFloat()..MAX_TRIGGER_SWIPE_DP.toFloat(),
            "${cfg.minimumSwipeDistanceDp} dp",
            { d -> updateEdgeMode(repository) { it.copy(minimumSwipeDistanceDp = d.toInt().coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)) } }
        )
    }
}

@NonRestartableComposable
@Composable
private fun TriggerGeometryScopeNotice(
    syncStatus: MainTriggerSyncStatus,
    onScrollToMultiSpots: () -> Unit
) {
    val colors = GmoTheme.colors
    if (syncStatus.mode == MainTriggerSyncMode.PRIMARY_AND_CUSTOM) {
        val primaryNames = syncStatus.primarySpotNames.joinToString("、").ifBlank { "主入口" }
        Text(
            "当前设置仅同步至「$primaryNames」；其余 ${syncStatus.customSpotCount} 个自定义入口不受影响，请在下方「多呼出口」单独调整。",
            fontSize = 11.5.sp,
            color = colors.accentText
        )
        TextButton(onClick = onScrollToMultiSpots) {
            Text("跳转到下方多呼出口统一管理 ↓", fontSize = 12.sp, color = colors.accentText)
        }
    } else if (syncStatus.dualPrimaryDiverged) {
        Text(
            "左右主入口当前参数存在差异，调整下方选项将同步统一两侧外观与范围。",
            fontSize = 11.5.sp,
            color = colors.textSecondary
        )
    }
}

@NonRestartableComposable
@Composable
private fun TriggerGeometryCard(
    cfg: TriggerConfig,
    sidePullOnly: Boolean,
    syncStatus: MainTriggerSyncStatus,
    repository: MinusOneRepository,
    onOpenRealScreenDrag: () -> Unit,
    onScrollToMultiSpots: () -> Unit
) {
    val effectivePos = TriggerModeProfilePolicy.effectiveTriggerPosition(cfg)
    val isHoriz = !sidePullOnly && (effectivePos == TriggerPosition.TOP || effectivePos == TriggerPosition.BOTTOM)
    val badge = when {
        syncStatus.mode == MainTriggerSyncMode.PRIMARY_AND_CUSTOM -> "仅作用于主入口"
        effectivePos == TriggerPosition.BOTH -> "双侧同步生效"
        else -> ""
    }
    WorkspaceSectionCard(title = "触发区外观与范围", badge = badge) {
        TriggerGeometryScopeNotice(syncStatus = syncStatus, onScrollToMultiSpots = onScrollToMultiSpots)
        WorkspaceActionRow(
            title = "在真实屏幕上拖拽定位",
            subtitle = "直接拖动边缘高亮条或悬浮球校准真实物理位置与长度",
            onClick = onOpenRealScreenDrag,
            trailing = "去拖拽"
        )
        WorkspaceSwitchRow(
            title = "显示触发指示条",
            checked = cfg.touchVisible,
            onCheckedChange = { v -> updateEdgeMode(repository) { it.copy(touchVisible = v) } },
            subtitle = if (cfg.touchVisible) "边缘显示可见指示条（关闭后变为隐形热区，仍可正常呼出）" else "当前为隐形热区（入口仍保持启用，仅隐藏视觉指示条）"
        )
        val safeAlpha = cfg.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
        WorkspaceSliderRow(
            title = if (cfg.touchVisible) "透明度" else "透明度（开启可见后可调）",
            value = safeAlpha,
            range = MIN_TOUCH_ALPHA..MAX_TOUCH_ALPHA,
            valueText = "${(safeAlpha * 100).toInt()}%",
            onValueChange = { a -> updateEdgeMode(repository) { it.copy(touchAlpha = a) } },
            enabled = cfg.touchVisible,
            valueTextFormatter = { "${(it * 100).toInt()}%" }
        )
        WorkspaceColorSwatchStrip(
            title = if (cfg.touchVisible) "触发条高亮色" else "触发条高亮色（开启可见后可调）",
            choices = TRIGGER_HIGHLIGHT_COLOR_CHOICES,
            selectedHex = cfg.touchColorHex,
            enabled = cfg.touchVisible,
            onSelect = { hex -> updateEdgeMode(repository) { it.copy(touchColorHex = hex) } }
        )
        WorkspaceSliderRow(
            "厚度", cfg.touchWidthPercent.toFloat(),
            MIN_TOUCH_WIDTH_PERCENT.toFloat()..MAX_TOUCH_WIDTH_PERCENT.toFloat(), "${cfg.touchWidthPercent}%",
            { w -> updateEdgeMode(repository) { it.copy(touchWidthPercent = w.toInt()) } },
            valueTextFormatter = { "${it.toInt()}%" }
        )
        WorkspaceSliderRow(
            "长度", cfg.touchHeightPercent.toFloat(),
            MIN_TOUCH_HEIGHT_PERCENT.toFloat()..MAX_TOUCH_HEIGHT_PERCENT.toFloat(), "${cfg.touchHeightPercent}%",
            { h -> updateEdgeMode(repository) { it.copy(touchHeightPercent = h.toInt()) } },
            valueTextFormatter = { "${it.toInt()}%" }
        )
        WorkspaceSliderRow(
            if (isHoriz) "水平偏移位置" else "垂直位置", cfg.touchOffsetPercent.toFloat(),
            MIN_TOUCH_OFFSET_PERCENT.toFloat()..MAX_TOUCH_OFFSET_PERCENT.toFloat(), "${cfg.touchOffsetPercent}%",
            { off -> updateEdgeMode(repository) { it.copy(touchOffsetPercent = off.toInt()) } },
            valueTextFormatter = { "${it.toInt()}%" }
        )
        if (sidePullOnly) SidePullEdgeOffsetRow(cfg.sidePullHorizontalOffsetDp, repository)
    }
}

@NonRestartableComposable
@Composable
private fun SidePullEdgeOffsetRow(dpVal: Int, repository: MinusOneRepository) {
    WorkspaceSliderRow(
        title = "距侧边距离",
        value = if (dpVal >= 0) dpVal.coerceIn(0, MAX_SIDE_PULL_OFFSET_DP).toFloat() else 32f,
        range = 0f..MAX_SIDE_PULL_OFFSET_DP.toFloat(),
        valueText = if (dpVal < 0) "自动避让" else "${dpVal} dp",
        onValueChange = { d -> updateEdgeMode(repository) { it.copy(sidePullHorizontalOffsetDp = d.toInt().coerceIn(0, MAX_SIDE_PULL_OFFSET_DP)) } },
        onReset = if (dpVal >= 0) ({ updateEdgeMode(repository) { it.copy(sidePullHorizontalOffsetDp = -1) } }) else null,
        valueTextFormatter = { "${it.toInt()} dp" }
    )
}

@NonRestartableComposable
@Composable
private fun TriggerFeedbackCard(cfg: TriggerConfig, multiSpotActive: Boolean, repository: MinusOneRepository) {
    val effectivePos = TriggerModeProfilePolicy.effectiveTriggerPosition(cfg)
    val curLandscape = cfg.resolvedLandscapeBehavior()
    val landscapeOptions = remember(multiSpotActive, curLandscape) {
        buildList {
            add(LandscapeTriggerBehavior.HIDE)
            add(LandscapeTriggerBehavior.SECOND_SLIDE)
            add(LandscapeTriggerBehavior.ALLOW_DIRECT)
            if (multiSpotActive || curLandscape == LandscapeTriggerBehavior.CUSTOM_PER_SPOT) {
                add(LandscapeTriggerBehavior.CUSTOM_PER_SPOT)
            }
        }
    }
    WorkspaceSectionCard(title = "本模式反馈与避让") {
        WorkspaceOptionStrip(
            title = "手机横屏触发策略",
            options = landscapeOptions.map { it.label },
            selectedIndex = landscapeOptions.indexOf(curLandscape).coerceAtLeast(0),
            onSelect = { idx ->
                updateEdgeMode(repository) { it.copy(landscapeBehavior = landscapeOptions[idx]) }
            }
        )
        WorkspaceSwitchRow("触发震动", cfg.vibrate, { v -> updateEdgeMode(repository) { it.copy(vibrate = v) } })
        WorkspaceSwitchRow(
            title = "使用系统震动",
            checked = cfg.useSystemVibrate,
            onCheckedChange = { v -> updateEdgeMode(repository) { it.copy(useSystemVibrate = v) } },
            subtitle = if (cfg.vibrate) "部分机型兼容差异，按需开启" else "请先开启上方「触发震动」开关",
            enabled = cfg.vibrate
        )
        WorkspaceSwitchRow(
            title = "避让输入法",
            checked = cfg.avoidInputMethod,
            onCheckedChange = { v -> updateEdgeMode(repository) { it.copy(avoidInputMethod = v) } },
            subtitle = if (effectivePos == TriggerPosition.TOP) "顶部触发条不受底部输入法影响" else "",
            enabled = effectivePos != TriggerPosition.TOP
        )
    }
}

@NonRestartableComposable
@Composable
private fun TriggerGestureGridCard(cfg: TriggerConfig, onSelectKey: (String) -> Unit) {
    val entries = listOf(
        Triple("single", "单击", cfg.singleTapAction.label),
        Triple("double", "双击", cfg.doubleTapAction.label),
        Triple("long", "长按", cfg.longPressAction.label),
        Triple("up", "上滑", cfg.swipeUpAction.label),
        Triple("down", "下滑", cfg.swipeDownAction.label),
        Triple("left", "左滑", cfg.swipeLeftAction.label),
        Triple("right", "右滑", cfg.swipeRightAction.label)
    )
    WorkspaceSectionCard(title = "手势条动作映射", badge = "点击网格配置") {
        WorkspaceGestureGrid(entries, onSelectKey)
    }
}

private fun readTriggerGesture(cfg: TriggerConfig, target: String): GestureAction = when (target) {
    "single" -> cfg.singleTapAction
    "double" -> cfg.doubleTapAction
    "long" -> cfg.longPressAction
    "up" -> cfg.swipeUpAction
    "down" -> cfg.swipeDownAction
    "left" -> cfg.swipeLeftAction
    "right" -> cfg.swipeRightAction
    else -> GestureAction.NONE
}

private fun writeTriggerGesture(cfg: TriggerConfig, target: String, action: GestureAction): TriggerConfig = when (target) {
    "single" -> cfg.copy(singleTapAction = action)
    "double" -> cfg.copy(doubleTapAction = action)
    "long" -> cfg.copy(longPressAction = action)
    "up" -> cfg.copy(swipeUpAction = action)
    "down" -> cfg.copy(swipeDownAction = action)
    "left" -> cfg.copy(swipeLeftAction = action)
    "right" -> cfg.copy(swipeRightAction = action)
    else -> cfg
}
