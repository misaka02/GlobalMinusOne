package com.example.globalminusone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.ui.collectStateSlice

@Composable
internal fun WorkspaceBallSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L
) {
    val (ball, activeWay) = repository.collectStateSlice { it.suspensionBallConfig to it.triggerConfig.triggerWay }.value
    var gestureTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        val idx = when (initialGroup) {
            "外观" -> 3
            "呼吸", "渐隐" -> 3
            "鼠标" -> 4
            "动作" -> 2
            else -> null
        }
        if (idx != null) listState.animateScrollToItem(idx)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (activeWay != TriggerWay.SUSPENSION_BALL) {
            item {
                BallActivationStatusCard(activeWay.label) {
                    repository.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SUSPENSION_BALL) }
                }
            }
        }
        suspensionBallSettingsItems(ball = ball, repository = repository, onSelectAction = { gestureTarget = it })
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
    onSelectAction: (String) -> Unit
) {
    item { SuspensionBallLivePreview(config = ball) }
    item { BallCoreBehaviorCard(ball, repository) }
    item { BallInteractionCard(ball, repository, onSelectAction) }
    item { BallAppearanceAndFadeCard(ball, repository) }
    item { BallMouseCard(ball, repository) }
}

@NonRestartableComposable
@Composable
private fun BallActivationStatusCard(currentWayLabel: String, onEnableBall: () -> Unit) {
    WorkspaceSectionCard(title = "悬浮球当前未启用") {
        Text(
            "当前主唤出方式为「$currentWayLabel」，此页面配置会在启用后生效；原有边缘手势设置已自动保存。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onEnableBall, modifier = Modifier.fillMaxWidth()) {
            Text("一键启用悬浮球唤出")
        }
    }
}

@NonRestartableComposable
@Composable
private fun BallCoreBehaviorCard(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    val sideModes = ShowSideMode.entries
    WorkspaceSectionCard(title = "基础与位置锁定") {
        WorkspaceOptionStrip("面板呼出侧", sideModes.map { it.label }, sideModes.indexOf(ball.defaultShowSide).coerceAtLeast(0), { idx ->
            repository.updateSuspensionBallConfig { it.copy(defaultShowSide = sideModes[idx]) }
        })
        WorkspaceSwitchRow(
            title = "锁定悬浮球位置",
            checked = ball.positionLocked,
            onCheckedChange = { locked -> repository.updateSuspensionBallConfig { it.copy(positionLocked = locked) } },
            subtitle = if (ball.positionLocked) "已固定位置，避免误拖；长按动作已在自定义模式生效" else "未锁定时长按悬浮球专用于拖动移位，松手不误触"
        )
        WorkspaceSwitchRow("悬浮球独立震动", ball.vibrate, { v -> repository.updateSuspensionBallConfig { it.copy(vibrate = v) } })
        if (ball.vibrate) {
            WorkspaceSwitchRow("使用系统震动", ball.useSystemVibrate, { v ->
                repository.updateSuspensionBallConfig { it.copy(useSystemVibrate = v) }
            })
        }
    }
}

@NonRestartableComposable
@Composable
private fun BallInteractionCard(
    ball: SuspensionBallConfig,
    repository: MinusOneRepository,
    onSelectAction: (String) -> Unit
) {
    val modes = SuspensionBallInteractionMode.entries
    WorkspaceSectionCard(title = "交互逻辑与动作") {
        WorkspaceOptionStrip("操作模式", modes.map { it.label }, modes.indexOf(ball.interactionMode).coerceAtLeast(0), { idx ->
            repository.updateSuspensionBallConfig { it.copy(interactionMode = modes[idx]) }
        })
        if (ball.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP) {
            Text(
                "极简模式：只响应单击与长按移位，屏蔽双击与四向滑动，彻底防止误触。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    "当前未锁定位置，长按专用于拖动位置；如需绑定长按快捷动作请先开启“锁定位置”。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            WorkspaceGestureGrid(entries, onSelectAction)
        }
    }
}

@Composable
private fun BallAppearanceAndFadeCard(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    var expandEffects by remember { mutableStateOf(ball.breatheMode || ball.autoFadeSeconds > 0) }
    WorkspaceSectionCard(title = "外观与自动隐藏") {
        WorkspaceSwitchRow("显示四点图标", ball.showIcon, { v -> repository.updateSuspensionBallConfig { it.copy(showIcon = v) } })
        WorkspaceSwitchRow("自动贴边吸附", ball.snapToEdge, { checked ->
            repository.updateSuspensionBallConfig {
                it.copy(snapToEdge = checked, posXPercent = OverlayVisibilityPolicy.snapSuspensionBallXPercent(it.posXPercent, checked))
            }
        }, subtitle = "关闭后可自由停留在屏幕任意位置")
        WorkspaceSliderRow("半径", ball.radiusDp.toFloat(), 14f..60f, "${ball.radiusDp} dp",
            { r -> repository.updateSuspensionBallConfig { it.copy(radiusDp = r.toInt()) } })
        WorkspaceSliderRow("透明度", ball.alpha, 0.10f..1.0f, "${(ball.alpha * 100).toInt()}%",
            { a -> repository.updateSuspensionBallConfig { it.copy(alpha = a) } })
        TextButton(onClick = { expandEffects = !expandEffects }) {
            Text(if (expandEffects) "收起呼吸与自动渐隐" else "展开呼吸与自动渐隐")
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
    var expanded by remember { mutableStateOf(ball.mouseMode) }
    val speeds = listOf("快", "一般", "慢")
    WorkspaceSectionCard(title = "实验功能：单手鼠标模式", badge = if (ball.mouseMode) "已开启" else "点击展开") {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "收起鼠标模式设置" else "展开单手鼠标模式设置")
        }
        if (expanded) {
            WorkspaceSwitchRow(
                title = "启用鼠标模式",
                checked = ball.mouseMode,
                onCheckedChange = { v -> repository.updateSuspensionBallConfig { it.copy(mouseMode = v) } },
                subtitle = "拖动未锁定的悬浮球至屏幕边缘停留约 0.6s 进入（需已开启辅助服务）"
            )
            if (ball.mouseMode) {
                WorkspaceOptionStrip("移动速度", speeds, speeds.indexOf(ball.mouseSpeed).coerceAtLeast(0), { idx ->
                    repository.updateSuspensionBallConfig { it.copy(mouseSpeed = speeds[idx]) }
                })
                WorkspaceSliderRow("触控行程（数值越大越精细）", ball.mouseRange.coerceIn(20, 80).toFloat(), 20f..80f,
                    "${ball.mouseRange.coerceIn(20, 80)}%", { r ->
                        repository.updateSuspensionBallConfig { it.copy(mouseRange = r.toInt().coerceIn(20, 80)) }
                    })
            }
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
