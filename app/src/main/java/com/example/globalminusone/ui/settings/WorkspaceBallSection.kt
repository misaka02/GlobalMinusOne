package com.example.globalminusone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy

@Composable
internal fun WorkspaceBallSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L
) {
    val state by repository.state.collectAsState()
    val ball = state.suspensionBallConfig
    var gestureTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        val idx = when (initialGroup) {
            "外观" -> 1
            "呼吸", "渐隐" -> 2
            "鼠标" -> 3
            "动作" -> 4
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
        item { SuspensionBallLivePreview(config = ball) }
        item { BallAppearanceCard(ball, repository) }
        item { BallBreatheAndFadeCard(ball, repository) }
        item { BallMouseCard(ball, repository) }
        item {
            val entries = listOf(
                Triple("sb_single", "单击", ball.singleTapAction.label),
                Triple("sb_double", "双击", ball.doubleTapAction.label),
                Triple("sb_long", "长按", ball.longPressAction.label),
                Triple("sb_up", "上滑", ball.swipeUpAction.label),
                Triple("sb_down", "下滑", ball.swipeDownAction.label),
                Triple("sb_left", "左滑", ball.swipeLeftAction.label),
                Triple("sb_right", "右滑", ball.swipeRightAction.label)
            )
            WorkspaceSectionCard(title = "悬浮球动作映射", badge = "点击网格配置") {
                WorkspaceGestureGrid(entries) { gestureTarget = it }
            }
        }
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

@Composable
private fun BallAppearanceCard(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    WorkspaceSectionCard(title = "外观与吸附") {
        WorkspaceSwitchRow("显示图标", ball.showIcon, { v ->
            repository.updateSuspensionBallConfig { it.copy(showIcon = v) }
        })
        WorkspaceSwitchRow("自动贴边吸附", ball.snapToEdge, { checked ->
            repository.updateSuspensionBallConfig {
                it.copy(
                    snapToEdge = checked,
                    posXPercent = OverlayVisibilityPolicy.snapSuspensionBallXPercent(it.posXPercent, checked)
                )
            }
        }, subtitle = "关闭后可自由停留在屏幕任意位置")
        WorkspaceSliderRow("半径", ball.radiusDp.toFloat(), 14f..60f, "${ball.radiusDp} dp", { r ->
            repository.updateSuspensionBallConfig { it.copy(radiusDp = r.toInt()) }
        })
        WorkspaceSliderRow("透明度", ball.alpha, 0.10f..1.0f, "${(ball.alpha * 100).toInt()}%", { a ->
            repository.updateSuspensionBallConfig { it.copy(alpha = a) }
        })
    }
}

@Composable
private fun BallBreatheAndFadeCard(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    WorkspaceSectionCard(title = "呼吸与空闲渐隐") {
        WorkspaceSwitchRow("呼吸模式", ball.breatheMode, { v ->
            repository.updateSuspensionBallConfig { it.copy(breatheMode = v) }
        })
        if (ball.breatheMode) {
            WorkspaceSliderRow("呼吸周期", ball.breatheFrequencySeconds.coerceIn(1, 5).toFloat(), 1f..5f,
                "${ball.breatheFrequencySeconds.coerceIn(1, 5)}s", { f ->
                    repository.updateSuspensionBallConfig { it.copy(breatheFrequencySeconds = f.toInt().coerceIn(1, 5)) }
                })
        }
        val fadeOn = ball.autoFadeSeconds > 0
        WorkspaceSwitchRow("空闲自动渐隐", fadeOn, { checked ->
            repository.updateSuspensionBallConfig { it.copy(autoFadeSeconds = if (checked) 10 else 0) }
        })
        if (fadeOn) {
            WorkspaceSliderRow("渐隐等待时间", ball.autoFadeSeconds.coerceIn(1, 30).toFloat(), 1f..30f,
                "${ball.autoFadeSeconds.coerceIn(1, 30)}s", { s ->
                    repository.updateSuspensionBallConfig { it.copy(autoFadeSeconds = s.toInt()) }
                })
        }
    }
}

@Composable
private fun BallMouseCard(ball: SuspensionBallConfig, repository: MinusOneRepository) {
    val speeds = listOf("快", "一般", "慢")
    WorkspaceSectionCard(title = "单手鼠标模式") {
        WorkspaceSwitchRow("启用鼠标模式", ball.mouseMode, { v ->
            repository.updateSuspensionBallConfig { it.copy(mouseMode = v) }
        }, subtitle = "拖动悬浮球到屏幕边缘停留约 0.6s 进入（需已连接辅助服务）")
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

private fun readBallGesture(ball: SuspensionBallConfig, target: String): GestureAction = when (target) {
    "sb_single" -> ball.singleTapAction
    "sb_double" -> ball.doubleTapAction
    "sb_long" -> ball.longPressAction
    "sb_up" -> ball.swipeUpAction
    "sb_down" -> ball.swipeDownAction
    "sb_left" -> ball.swipeLeftAction
    "sb_right" -> ball.swipeRightAction
    else -> GestureAction.NONE
}

private fun writeBallGesture(ball: SuspensionBallConfig, target: String, action: GestureAction): SuspensionBallConfig = when (target) {
    "sb_single" -> ball.copy(singleTapAction = action)
    "sb_double" -> ball.copy(doubleTapAction = action)
    "sb_long" -> ball.copy(longPressAction = action)
    "sb_up" -> ball.copy(swipeUpAction = action)
    "sb_down" -> ball.copy(swipeDownAction = action)
    "sb_left" -> ball.copy(swipeLeftAction = action)
    "sb_right" -> ball.copy(swipeRightAction = action)
    else -> ball
}
