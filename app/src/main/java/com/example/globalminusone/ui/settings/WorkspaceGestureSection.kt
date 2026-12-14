package com.example.globalminusone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.ui.collectStateSlice

@Composable
internal fun WorkspaceGestureSection(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onNavigateToBall: () -> Unit
) {
    val gestureState by repository.collectStateSlice { st ->
        st.copy(pages = emptyList(), profiles = emptyList(), todos = emptyList(), clipboardHistory = emptyList(), cards = emptyList())
    }
    val cfg = gestureState.triggerConfig
    val ball = gestureState.suspensionBallConfig
    var edgeTarget by remember { mutableStateOf<String?>(null) }
    var ballTarget by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        resolveGestureScrollIndex(initialGroup, cfg.triggerWay)?.let { listState.animateScrollToItem(it) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        triggerSectionListItems(
            state = gestureState,
            cfg = cfg,
            ball = ball,
            repository = repository,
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

internal fun resolveGestureScrollIndex(
    group: String,
    triggerWay: TriggerWay = TriggerWay.SLIDE
): Int? = when (triggerWay) {
    TriggerWay.NONE -> when (group) {
        "悬浮球" -> 2
        "多呼出口" -> 3
        else -> null
    }
    TriggerWay.SUSPENSION_BALL -> if (group == "多呼出口") 2 else null
    TriggerWay.SIDE_PULLDOWN -> SIDE_PULLDOWN_SCROLL_INDICES[group]
    TriggerWay.SLIDE, TriggerWay.SECOND_SLIDE -> SLIDE_SCROLL_INDICES[group]
}

private fun androidx.compose.foundation.lazy.LazyListScope.triggerSectionListItems(
    state: GlobalMinusOneState,
    cfg: TriggerConfig,
    ball: com.example.globalminusone.data.SuspensionBallConfig,
    repository: MinusOneRepository,
    onEditEdgeAction: (String) -> Unit,
    onEditBallAction: (String) -> Unit,
    onNavigateToBall: () -> Unit
) {
    item { TriggerWaySelectorCard(cfg, repository) }
    when (cfg.triggerWay) {
        TriggerWay.NONE -> item {
            TriggerDisabledStatusCard {
                repository.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SIDE_PULLDOWN) }
            }
        }
        TriggerWay.SUSPENSION_BALL -> suspensionBallSettingsItems(ball = ball, repository = repository, onSelectAction = onEditBallAction)
        TriggerWay.SIDE_PULLDOWN -> {
            item { TriggerEdgeLivePreview(config = cfg) }
            item { TriggerPlacementCard(cfg, sidePullOnly = true, repository = repository) }
            item { TriggerGeometryCard(cfg, sidePullOnly = true, repository = repository) }
            item { TriggerFeedbackCard(cfg, repository) }
        }
        TriggerWay.SLIDE, TriggerWay.SECOND_SLIDE -> {
            item { TriggerEdgeLivePreview(config = cfg) }
            item { TriggerPlacementCard(cfg, sidePullOnly = false, repository = repository) }
            item { TriggerGeometryCard(cfg, sidePullOnly = false, repository = repository) }
            item { TriggerFeedbackCard(cfg, repository) }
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
    item { MultiTriggerSpotsCard(state = state, repository = repository) }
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
    val ways = TriggerWay.entries
    val summary = when (cfg.triggerWay) {
        TriggerWay.SLIDE -> "直接从屏幕边缘单次划动触发，仅展示手势条专属参数（已独立存档）"
        TriggerWay.SECOND_SLIDE -> "按住首次触边布防，二次滑动呼出，适合重度防误触（已独立存档）"
        TriggerWay.SIDE_PULLDOWN -> "沿侧边下滑跟手拉出，顺手内滑接力推进，仅展示侧边下滑专属参数（已独立存档）"
        TriggerWay.SUSPENSION_BALL -> "使用可自由停靠/贴边的桌面悬浮球，下方仅显示悬浮球专属逻辑"
        TriggerWay.NONE -> "所有屏幕边缘手势与悬浮球均已停用"
    }
    WorkspaceSectionCard(title = "主唤出方式（模式参数独立保存）") {
        WorkspaceOptionStrip("当前方式", ways.map { it.label }, ways.indexOf(cfg.triggerWay).coerceAtLeast(0), { idx ->
            repository.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, ways[idx]) }
        })
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@NonRestartableComposable
@Composable
private fun TriggerDisabledStatusCard(onEnableSidePull: () -> Unit) {
    WorkspaceSectionCard(title = "当前未启用任何唤出方式") {
        Text(
            "你仍可通过桌面图标、通知栏或系统快捷方式进入设置，随时在上方切换启用边缘手势或悬浮球。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onEnableSidePull, modifier = Modifier.fillMaxWidth()) {
            Text("一键启用侧边下滑唤出")
        }
    }
}

@NonRestartableComposable
@Composable
private fun TriggerPlacementCard(cfg: TriggerConfig, sidePullOnly: Boolean, repository: MinusOneRepository) {
    val positions = if (sidePullOnly) {
        listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    } else TriggerPosition.entries
    val sideModes = ShowSideMode.entries
    val effectivePosition = TriggerModeProfilePolicy.effectiveTriggerPosition(cfg)
    WorkspaceSectionCard(title = if (sidePullOnly) "侧边下滑位置与灵敏度" else "手势条位置与灵敏度") {
        WorkspaceOptionStrip("触发位置", positions.map { it.label }, positions.indexOf(effectivePosition).coerceAtLeast(0), { idx ->
            updateEdgeMode(repository) { it.withPosition(positions[idx]) }
        })
        WorkspaceOptionStrip("面板默认呼出侧", sideModes.map { it.label }, sideModes.indexOf(cfg.defaultShowSide).coerceAtLeast(0), { idx ->
            updateEdgeMode(repository) { it.copy(defaultShowSide = sideModes[idx]) }
        })
        if (effectivePosition == TriggerPosition.BOTTOM) {
            Text(
                "底部默认靠右避开系统 Home 手势区，居中时自动上移避让；可联动开启避让输入法",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (cfg.triggerWay == TriggerWay.SECOND_SLIDE) {
            WorkspaceSliderRow(
                "二次滑出时间窗", cfg.secondSlideTimeoutMs.toFloat(), 400f..3000f, "${cfg.secondSlideTimeoutMs} ms",
                { ms -> updateEdgeMode(repository) { it.copy(secondSlideTimeoutMs = ms.toInt().coerceIn(400, 3000)) } }
            )
        }
        WorkspaceSliderRow(
            "最小触发距离", cfg.minimumSwipeDistanceDp.toFloat(), 16f..160f, "${cfg.minimumSwipeDistanceDp} dp",
            { d -> updateEdgeMode(repository) { it.copy(minimumSwipeDistanceDp = d.toInt()) } }
        )
    }
}

@NonRestartableComposable
@Composable
private fun TriggerGeometryCard(cfg: TriggerConfig, sidePullOnly: Boolean, repository: MinusOneRepository) {
    val isHoriz = !sidePullOnly && (cfg.triggerPosition == TriggerPosition.TOP || cfg.triggerPosition == TriggerPosition.BOTTOM)
    WorkspaceSectionCard(title = "触发区外观与范围") {
        WorkspaceSwitchRow("触发区域可见", cfg.touchVisible, { v -> updateEdgeMode(repository) { it.copy(touchVisible = v) } })
        WorkspaceSliderRow("透明度", cfg.touchAlpha, 0.05f..1.0f, "${(cfg.touchAlpha * 100).toInt()}%",
            { a -> updateEdgeMode(repository) { it.copy(touchAlpha = a) } })
        WorkspaceSliderRow("厚度", cfg.touchWidthPercent.toFloat(), 1f..20f, "${cfg.touchWidthPercent}%",
            { w -> updateEdgeMode(repository) { it.copy(touchWidthPercent = w.toInt()) } })
        WorkspaceSliderRow("长度", cfg.touchHeightPercent.toFloat(), 5f..100f, "${cfg.touchHeightPercent}%",
            { h -> updateEdgeMode(repository) { it.copy(touchHeightPercent = h.toInt()) } })
        WorkspaceSliderRow(if (isHoriz) "水平偏移位置" else "垂直位置", cfg.touchOffsetPercent.toFloat(), 0f..100f,
            "${cfg.touchOffsetPercent}%", { off -> updateEdgeMode(repository) { it.copy(touchOffsetPercent = off.toInt()) } })
        if (sidePullOnly) SidePullEdgeOffsetRow(cfg.sidePullHorizontalOffsetDp, repository)
    }
}

@NonRestartableComposable
@Composable
private fun SidePullEdgeOffsetRow(dpVal: Int, repository: MinusOneRepository) {
    WorkspaceSliderRow(
        title = "距侧边距离",
        value = if (dpVal >= 0) dpVal.coerceIn(0, 160).toFloat() else 32f,
        range = 0f..160f,
        valueText = if (dpVal < 0) "自动避让" else "${dpVal} dp",
        onValueChange = { d -> updateEdgeMode(repository) { it.copy(sidePullHorizontalOffsetDp = d.toInt().coerceIn(0, 160)) } },
        onReset = if (dpVal >= 0) ({ updateEdgeMode(repository) { it.copy(sidePullHorizontalOffsetDp = -1) } }) else null
    )
}

@NonRestartableComposable
@Composable
private fun TriggerFeedbackCard(cfg: TriggerConfig, repository: MinusOneRepository) {
    val landscapeOptions = listOf(
        LandscapeTriggerBehavior.HIDE,
        LandscapeTriggerBehavior.SECOND_SLIDE,
        LandscapeTriggerBehavior.ALLOW_DIRECT
    )
    val curLandscape = cfg.resolvedLandscapeBehavior().let {
        if (it == LandscapeTriggerBehavior.CUSTOM_PER_SPOT) LandscapeTriggerBehavior.ALLOW_DIRECT else it
    }
    WorkspaceSectionCard(title = "本模式反馈与避让") {
        WorkspaceOptionStrip(
            title = "横屏触发策略（仅手机横屏生效，平板横屏保持可用）",
            options = landscapeOptions.map { it.label },
            selectedIndex = landscapeOptions.indexOf(curLandscape).coerceAtLeast(0),
            onSelect = { idx ->
                updateEdgeMode(repository) { it.copy(landscapeBehavior = landscapeOptions[idx]) }
            }
        )
        WorkspaceSwitchRow("触发震动", cfg.vibrate, { v -> updateEdgeMode(repository) { it.copy(vibrate = v) } })
        WorkspaceSwitchRow("使用系统震动", cfg.useSystemVibrate, { v -> updateEdgeMode(repository) { it.copy(useSystemVibrate = v) } },
            subtitle = "部分机型系统震动兼容性较差，按需开启")
        WorkspaceSwitchRow(
            "避让输入法",
            cfg.avoidInputMethod,
            { v -> updateEdgeMode(repository) { it.copy(avoidInputMethod = v) } },
            subtitle = if (cfg.triggerPosition == TriggerPosition.TOP) "顶部触发条不受底部输入法影响" else ""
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
