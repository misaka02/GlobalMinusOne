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
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay

@Composable
internal fun WorkspaceGestureSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onNavigateToBall: () -> Unit
) {
    val state by repository.state.collectAsState()
    val cfg = state.triggerConfig
    var gestureTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        val idx = when (initialGroup) {
            "触发", "位置" -> 1
            "区域" -> 2
            "反馈与避让" -> 3
            "手势条动作" -> 4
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
        item { TriggerEdgeLivePreview(config = cfg) }
        item { TriggerWayAndPlacementCard(cfg, repository) }
        item { TriggerGeometryCard(cfg, repository) }
        item { TriggerFeedbackCard(cfg, repository) }
        if (cfg.triggerWay != TriggerWay.SIDE_PULLDOWN) {
            item { TriggerGestureGridCard(cfg) { gestureTarget = it } }
        }
        item {
            WorkspaceActionRow(
                title = "悬浮球设置",
                subtitle = "外观、呼吸、自动渐隐、鼠标模式与手势动作",
                onClick = onNavigateToBall,
                trailing = "前往"
            )
        }
    }

    gestureTarget?.let { target ->
        GestureActionChoiceDialog(
            title = "手势条动作",
            currentAction = readTriggerGesture(cfg, target),
            onSelect = { action ->
                repository.updateTriggerConfig { writeTriggerGesture(it, target, action) }
                gestureTarget = null
            },
            onDismiss = { gestureTarget = null }
        )
    }
}

@Composable
private fun TriggerWayAndPlacementCard(cfg: TriggerConfig, repository: MinusOneRepository) {
    val ways = TriggerWay.entries
    val positions = if (cfg.triggerWay == TriggerWay.SIDE_PULLDOWN) {
        listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    } else TriggerPosition.entries
    val sideModes = ShowSideMode.entries
    WorkspaceSectionCard(title = "唤出方式与位置") {
        WorkspaceOptionStrip("触发方式", ways.map { it.label }, ways.indexOf(cfg.triggerWay).coerceAtLeast(0), { idx ->
            val way = ways[idx]
            repository.updateTriggerConfig { cur ->
                val needsEdge = way == TriggerWay.SIDE_PULLDOWN &&
                    cur.triggerPosition !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
                (if (needsEdge) cur.withPosition(TriggerPosition.LEFT) else cur).copy(triggerWay = way)
            }
        })
        WorkspaceOptionStrip("手势条位置", positions.map { it.label }, positions.indexOf(cfg.triggerPosition).coerceAtLeast(0), { idx ->
            repository.updateTriggerConfig { it.withPosition(positions[idx]) }
        })
        WorkspaceOptionStrip("面板默认呼出侧", sideModes.map { it.label }, sideModes.indexOf(cfg.defaultShowSide).coerceAtLeast(0), { idx ->
            repository.updateTriggerConfig { it.copy(defaultShowSide = sideModes[idx]) }
        })
        if (cfg.triggerWay == TriggerWay.SECOND_SLIDE) {
            WorkspaceSliderRow("二次滑出时间窗", cfg.secondSlideTimeoutMs.toFloat(), 400f..3000f,
                "${cfg.secondSlideTimeoutMs} ms", { ms ->
                    repository.updateTriggerConfig { it.copy(secondSlideTimeoutMs = ms.toInt().coerceIn(400, 3000)) }
                })
        }
        WorkspaceSliderRow("最小触发距离", cfg.minimumSwipeDistanceDp.toFloat(), 16f..160f,
            "${cfg.minimumSwipeDistanceDp} dp", { d ->
                repository.updateTriggerConfig { it.copy(minimumSwipeDistanceDp = d.toInt()) }
            })
    }
}

@Composable
private fun TriggerGeometryCard(cfg: TriggerConfig, repository: MinusOneRepository) {
    val isHoriz = cfg.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (cfg.triggerPosition == TriggerPosition.TOP || cfg.triggerPosition == TriggerPosition.BOTTOM)
    WorkspaceSectionCard(title = "触发区外观与范围") {
        WorkspaceSwitchRow("触发区域可见", cfg.touchVisible, { v ->
            repository.updateTriggerConfig { it.copy(touchVisible = v) }
        })
        WorkspaceSliderRow("透明度", cfg.touchAlpha, 0.05f..1.0f, "${(cfg.touchAlpha * 100).toInt()}%", { a ->
            repository.updateTriggerConfig { it.copy(touchAlpha = a) }
        })
        WorkspaceSliderRow("厚度", cfg.touchWidthPercent.toFloat(), 1f..20f, "${cfg.touchWidthPercent}%", { w ->
            repository.updateTriggerConfig { it.copy(touchWidthPercent = w.toInt()) }
        })
        WorkspaceSliderRow("长度", cfg.touchHeightPercent.toFloat(), 5f..100f, "${cfg.touchHeightPercent}%", { h ->
            repository.updateTriggerConfig { it.copy(touchHeightPercent = h.toInt()) }
        })
        WorkspaceSliderRow(if (isHoriz) "水平偏移位置" else "垂直位置", cfg.touchOffsetPercent.toFloat(), 0f..100f,
            "${cfg.touchOffsetPercent}%", { off ->
                repository.updateTriggerConfig { it.copy(touchOffsetPercent = off.toInt()) }
            })
        if (cfg.triggerWay == TriggerWay.SIDE_PULLDOWN) {
            TriggerSidePullOffsetRow(cfg.sidePullHorizontalOffsetDp, repository)
        }
    }
}

@Composable
private fun TriggerSidePullOffsetRow(dpVal: Int, repository: MinusOneRepository) {
    WorkspaceSliderRow(
        title = "距侧边距离",
        value = if (dpVal >= 0) dpVal.coerceIn(0, 160).toFloat() else 32f,
        range = 0f..160f,
        valueText = if (dpVal < 0) "自动避让" else "${dpVal} dp",
        onValueChange = { d ->
            repository.updateTriggerConfig { it.copy(sidePullHorizontalOffsetDp = d.toInt().coerceIn(0, 160)) }
        },
        onReset = if (dpVal >= 0) ({
            repository.updateTriggerConfig { it.copy(sidePullHorizontalOffsetDp = -1) }
        }) else null
    )
}

@Composable
private fun TriggerFeedbackCard(cfg: TriggerConfig, repository: MinusOneRepository) {
    WorkspaceSectionCard(title = "反馈与避让") {
        WorkspaceSwitchRow("触发震动", cfg.vibrate, { v ->
            repository.updateTriggerConfig { it.copy(vibrate = v) }
        })
        WorkspaceSwitchRow("使用系统震动", cfg.useSystemVibrate, { v ->
            repository.updateTriggerConfig { it.copy(useSystemVibrate = v) }
        }, subtitle = "部分机型系统震动兼容性较差，按需开启")
        WorkspaceSwitchRow("避让输入法", cfg.avoidInputMethod, { v ->
            repository.updateTriggerConfig { it.copy(avoidInputMethod = v) }
        })
    }
}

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
