package com.example.globalminusone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MainTriggerSyncMode
import com.example.globalminusone.data.policy.MainTriggerSyncStatus
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.resolveMainTriggerSyncStatus
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoCollapsibleSummaryCard
import com.example.globalminusone.ui.shared.GmoHairlineDivider

internal fun resolveBallScrollIndex(group: String, isBallActive: Boolean): Int? {
    val base = when (group) {
        "动作" -> 2
        "外观", "呼吸", "渐隐" -> 3
        "鼠标" -> 4
        else -> return null
    }
    return base + if (isBallActive) 0 else 1
}

@Composable
internal fun WorkspaceBallSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onConsumePendingGroup: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val latestConsume by rememberUpdatedState(onConsumePendingGroup)
    val (ball, activeWay, syncStatus) = repository.collectStateSlice { state ->
        Triple(
            state.suspensionBallConfig,
            state.triggerConfig.triggerWay,
            resolveMainTriggerSyncStatus(state.triggerConfig, state.suspensionBallConfig, state.triggerSpots)
        )
    }.value
    var gestureTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce, activeWay) {
        if (initialGroup.isNotBlank()) {
            resolveBallScrollIndex(initialGroup, isBallActive = activeWay == TriggerWay.SUSPENSION_BALL)
                ?.let { listState.animateScrollToItem(it) }
            latestConsume(jumpNonce)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(colors.sheetBg),
        contentPadding = PaddingValues(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GmoMetricsDp.SECTION_GAP.dp)
    ) {
        if (activeWay != TriggerWay.SUSPENSION_BALL) {
            item {
                BallActivationStatusCard(activeWay.label) {
                    repository.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SUSPENSION_BALL) }
                }
            }
        }
        suspensionBallSettingsItems(
            ball = ball,
            repository = repository,
            onOpenRealScreenDrag = { launchRealScreenTriggerZoneDrag(context, repository) },
            onSelectAction = { gestureTarget = it },
            syncStatus = syncStatus
        )
    }

    gestureTarget?.let { target ->
        GestureActionChoiceDialog(
            title = "悬浮球动作",
            currentAction = readBallGesture(ball, target),
            onSelect = { action ->
                repository.updateSuspensionBallConfig { writeBallGesture(it, target, action) }
                gestureTarget = null
            },
            onDismiss = { gestureTarget = null }
        )
    }
}

internal fun LazyListScope.suspensionBallSettingsItems(
    ball: SuspensionBallConfig,
    repository: MinusOneRepository,
    onOpenRealScreenDrag: (() -> Unit)? = null,
    onSelectAction: (String) -> Unit,
    syncStatus: MainTriggerSyncStatus? = null
) {
    val scopeBadge = if (syncStatus?.mode == MainTriggerSyncMode.PRIMARY_AND_CUSTOM) "仅作用于悬浮球主入口" else ""
    item { SuspensionBallLivePreview(config = ball) }
    item { BallCoreBehaviorCard(ball, repository, onOpenRealScreenDrag, scopeBadge = scopeBadge) }
    item { BallInteractionCard(ball, repository, onSelectAction) }
    item { BallAppearanceAndFadeCard(ball, repository, scopeBadge = scopeBadge) }
    item { BallMouseCard(ball, repository) }
}

@NonRestartableComposable
@Composable
private fun BallActivationStatusCard(currentWayLabel: String, onEnableBall: () -> Unit) {
    val colors = GmoTheme.colors
    WorkspaceSectionCard(title = "悬浮球当前未启用") {
        Text(
            "当前主唤出方式为「$currentWayLabel」，调整会在启用后生效；边缘手势参数已独立保存。",
            fontSize = 12.sp,
            color = colors.textSecondary
        )
        Button(
            onClick = onEnableBall,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.ctaPrimaryBg, contentColor = colors.ctaPrimaryFg)
        ) {
            Text("一键启用悬浮球唤出")
        }
    }
}

@NonRestartableComposable
@Composable
private fun BallCoreBehaviorCard(
    ball: SuspensionBallConfig,
    repository: MinusOneRepository,
    onOpenRealScreenDrag: (() -> Unit)? = null,
    scopeBadge: String = ""
) {
    val sideModes = ShowSideMode.entries
    val lockSubtitle = when {
        !ball.positionLocked -> "未锁定时长按专用于拖动移位"
        ball.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP -> "已固定位置（极简防误触模式下仅响应单击）"
        else -> "已固定位置，自定义手势长按动作已生效"
    }
    WorkspaceSectionCard(title = "基础与位置锁定", badge = scopeBadge) {
        if (onOpenRealScreenDrag != null) {
            WorkspaceActionRow(
                title = "在真实屏幕上拖拽定位悬浮球",
                subtitle = "直观校准悬浮球在屏幕上的落点坐标",
                onClick = onOpenRealScreenDrag,
                trailing = "去拖拽"
            )
        }
        WorkspaceOptionStrip("面板呼出侧", sideModes.map { it.label }, sideModes.indexOf(ball.defaultShowSide).coerceAtLeast(0), { idx ->
            repository.updateSuspensionBallConfig { it.copy(defaultShowSide = sideModes[idx]) }
        })
        WorkspaceSwitchRow(
            title = "锁定悬浮球位置",
            checked = ball.positionLocked,
            onCheckedChange = { locked -> repository.updateSuspensionBallConfig { it.copy(positionLocked = locked) } },
            subtitle = lockSubtitle
        )
        WorkspaceSwitchRow("悬浮球独立震动", ball.vibrate, { v -> repository.updateSuspensionBallConfig { it.copy(vibrate = v) } })
        WorkspaceSwitchRow(
            title = "使用系统震动",
            checked = ball.useSystemVibrate,
            onCheckedChange = { v -> repository.updateSuspensionBallConfig { it.copy(useSystemVibrate = v) } },
            subtitle = if (ball.vibrate) "部分机型兼容差异，按需开启" else "请先开启上方「悬浮球独立震动」开关",
            enabled = ball.vibrate
        )
    }
}

@NonRestartableComposable
@Composable
private fun BallInteractionCard(
    ball: SuspensionBallConfig,
    repository: MinusOneRepository,
    onSelectAction: (String) -> Unit
) {
    val colors = GmoTheme.colors
    val modes = SuspensionBallInteractionMode.entries
    WorkspaceSectionCard(title = "交互逻辑与动作") {
        WorkspaceOptionStrip("操作模式", modes.map { it.label }, modes.indexOf(ball.interactionMode).coerceAtLeast(0), { idx ->
            repository.updateSuspensionBallConfig { it.copy(interactionMode = modes[idx]) }
        })
        if (ball.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP) {
            Text(
                "仅响应单击与长按移位，屏蔽双击与四向滑动",
                fontSize = 11.5.sp,
                color = colors.textMuted
            )
            WorkspaceActionRow(
                title = "单击悬浮球动作",
                subtitle = ball.singleTapAction.label,
                onClick = { onSelectAction("sb_single") },
                trailing = "更换"
            )
        } else {
            val entries = buildList {
                add(Triple("sb_single", "单击", ball.singleTapAction.label))
                add(Triple("sb_double", "双击", ball.doubleTapAction.label))
                if (ball.positionLocked) add(Triple("sb_long", "长按", ball.longPressAction.label))
                add(Triple("sb_up", "上滑", ball.swipeUpAction.label))
                add(Triple("sb_down", "下滑", ball.swipeDownAction.label))
                add(Triple("sb_left", "左滑", ball.swipeLeftAction.label))
                add(Triple("sb_right", "右滑", ball.swipeRightAction.label))
            }
            if (!ball.positionLocked) {
                Text(
                    "未锁定位置时长按用于拖动；开启「锁定位置」后可绑定长按动作",
                    fontSize = 11.5.sp,
                    color = colors.textMuted
                )
            }
            WorkspaceGestureGrid(entries, onSelectAction)
        }
    }
}

@Composable
private fun BallAppearanceAndFadeCard(
    ball: SuspensionBallConfig,
    repository: MinusOneRepository,
    scopeBadge: String = ""
) {
    val colors = GmoTheme.colors
    var expandEffects by rememberSaveable { mutableStateOf(ball.breatheMode || ball.autoFadeSeconds > 0) }
    val safeRadius = ball.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)
    val safeAlpha = ball.alpha.coerceIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA)
    WorkspaceSectionCard(title = "外观与自动隐藏", badge = scopeBadge) {
        WorkspaceSwitchRow("显示四点图标", ball.showIcon, { v -> repository.updateSuspensionBallConfig { it.copy(showIcon = v) } })
        WorkspaceSwitchRow("自动贴边吸附", ball.snapToEdge, { checked ->
            repository.updateSuspensionBallConfig {
                it.copy(snapToEdge = checked, posXPercent = OverlayVisibilityPolicy.snapSuspensionBallXPercent(it.posXPercent, checked))
            }
        }, subtitle = "关闭后可自由停留于屏幕任意位置")
        WorkspaceSliderRow(
            title = "半径",
            value = safeRadius.toFloat(),
            range = MIN_BALL_RADIUS_DP.toFloat()..MAX_BALL_RADIUS_DP.toFloat(),
            valueText = "$safeRadius dp",
            onValueChange = { r -> repository.updateSuspensionBallConfig { it.copy(radiusDp = r.toInt()) } },
            valueTextFormatter = { "${it.toInt()} dp" }
        )
        WorkspaceSliderRow(
            title = "透明度",
            value = safeAlpha,
            range = MIN_BALL_ALPHA..MAX_BALL_ALPHA,
            valueText = "${(safeAlpha * 100).toInt()}%",
            onValueChange = { a -> repository.updateSuspensionBallConfig { it.copy(alpha = a) } },
            valueTextFormatter = { "${(it * 100).toInt()}%" }
        )
        GmoHairlineDivider(colors = colors)
        TextButton(onClick = { expandEffects = !expandEffects }) {
            Text(
                text = if (expandEffects) "收起呼吸与自动渐隐" else "展开呼吸与自动渐隐",
                color = colors.accentText
            )
        }
        if (expandEffects) BallEffectsSubSection(ball, repository)
    }
}

@NonRestartableComposable
@Composable
private fun BallEffectsSubSection(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    WorkspaceSwitchRow("呼吸模式", ball.breatheMode, { v -> repository.updateSuspensionBallConfig { it.copy(breatheMode = v) } })
    if (ball.breatheMode) {
        WorkspaceSliderRow(
            "呼吸周期", ball.breatheFrequencySeconds.coerceIn(1, 5).toFloat(), 1f..5f,
            "${ball.breatheFrequencySeconds.coerceIn(1, 5)}s",
            { f -> repository.updateSuspensionBallConfig { it.copy(breatheFrequencySeconds = f.toInt().coerceIn(1, 5)) } }
        )
    }
    val fadeOn = ball.autoFadeSeconds > 0
    WorkspaceSwitchRow("空闲自动渐隐", fadeOn, { checked ->
        repository.updateSuspensionBallConfig { it.copy(autoFadeSeconds = if (checked) 10 else 0) }
    })
    if (fadeOn) {
        WorkspaceSliderRow(
            "渐隐等待时间", ball.autoFadeSeconds.coerceIn(1, 30).toFloat(), 1f..30f,
            "${ball.autoFadeSeconds.coerceIn(1, 30)}s",
            { s -> repository.updateSuspensionBallConfig { it.copy(autoFadeSeconds = s.toInt()) } }
        )
    }
}

@Composable
private fun BallMouseCard(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    var expanded by rememberSaveable { mutableStateOf(ball.mouseMode) }
    val speeds = listOf("快", "一般", "慢")
    val summary = if (ball.mouseMode) {
        "已开启 · ${ball.mouseSpeed} · 行程 ${ball.mouseRange.coerceIn(20, 80)}%"
    } else {
        "未开启 · 边缘停留 0.6s 进入"
    }
    GmoCollapsibleSummaryCard(
        title = "单手鼠标模式",
        summary = summary,
        expanded = expanded,
        onToggleExpanded = { expanded = !expanded }
    ) {
        WorkspaceSwitchRow(
            title = "启用鼠标模式",
            checked = ball.mouseMode,
            onCheckedChange = { v -> repository.updateSuspensionBallConfig { it.copy(mouseMode = v) } },
            subtitle = "拖动未锁定悬浮球至边缘停留约 0.6s 进入（需辅助服务）"
        )
        if (ball.mouseMode) {
            WorkspaceOptionStrip("移动速度", speeds, speeds.indexOf(ball.mouseSpeed).coerceAtLeast(0), { idx ->
                repository.updateSuspensionBallConfig { it.copy(mouseSpeed = speeds[idx]) }
            })
            WorkspaceSliderRow(
                "触控行程",
                ball.mouseRange.coerceIn(20, 80).toFloat(),
                20f..80f,
                "${ball.mouseRange.coerceIn(20, 80)}%",
                { r -> repository.updateSuspensionBallConfig { it.copy(mouseRange = r.toInt().coerceIn(20, 80)) } }
            )
        }
    }
}

internal fun readBallGesture(ball: SuspensionBallConfig, target: String): GestureAction = when (target) {
    "sb_single" -> ball.singleTapAction
    "sb_double" -> ball.doubleTapAction
    "sb_long" -> ball.longPressAction
    "sb_up" -> ball.swipeUpAction
    "sb_down" -> ball.swipeDownAction
    "sb_left" -> ball.swipeLeftAction
    "sb_right" -> ball.swipeRightAction
    else -> GestureAction.NONE
}

internal fun writeBallGesture(ball: SuspensionBallConfig, target: String, action: GestureAction): SuspensionBallConfig = when (target) {
    "sb_single" -> ball.copy(singleTapAction = action)
    "sb_double" -> ball.copy(doubleTapAction = action)
    "sb_long" -> ball.copy(longPressAction = action)
    "sb_up" -> ball.copy(swipeUpAction = action)
    "sb_down" -> ball.copy(swipeDownAction = action)
    "sb_left" -> ball.copy(swipeLeftAction = action)
    "sb_right" -> ball.copy(swipeRightAction = action)
    else -> ball
}
