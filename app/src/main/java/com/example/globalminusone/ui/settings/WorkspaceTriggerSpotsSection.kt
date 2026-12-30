package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PendingIndependentPanelAction
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.MAX_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotPreset
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.canDisableTriggerSpot
import com.example.globalminusone.data.policy.canRemoveTriggerSpot
import com.example.globalminusone.data.policy.createPresetTriggerSpot
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.removeTriggerSpot
import com.example.globalminusone.data.saveTriggerSpotDraftAtomic
import com.example.globalminusone.data.state.WorkspaceGestureSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import com.example.globalminusone.ui.shared.WorkspaceUnsavedChangesDialog

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MultiTriggerSpotsCard(
    slice: WorkspaceGestureSlice,
    repository: MinusOneRepository
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val effectiveSpots = remember(slice.triggerConfig, slice.suspensionBallConfig, slice.triggerSpots) {
        resolveEffectiveTriggerSpots(slice.triggerConfig, slice.suspensionBallConfig, slice.triggerSpots)
    }
    var editingSpotId by remember { mutableStateOf<String?>(null) }
    val isSingleSynced = slice.triggerSpots.isEmpty()

    WorkspaceSectionCard(
        title = "多呼出口与独立面板绑定",
        badge = "${effectiveSpots.size}/$MAX_TRIGGER_SPOTS"
    ) {
        Text(
            if (isSingleSynced) {
                "当前为单入口模式，可添加底部上滑、多侧边缘条或并存悬浮球。"
            } else {
                "多呼出口并行中：可分别设定边缘、尺寸外观、手势映射、横屏策略或绑定独立面板。"
            },
            fontSize = 11.5.sp,
            color = colors.textSecondary
        )
        TriggerSpotPresetAddRow(
            currentCount = effectiveSpots.size,
            onAddPreset = { preset -> addTriggerSpotWithFeedback(context, repository, preset, effectiveSpots.size) }
        )
        var pendingDeleteSpot by remember { mutableStateOf<TriggerSpotConfig?>(null) }
        effectiveSpots.forEach { spot ->
            TriggerSpotSummaryRow(
                spot = spot,
                subPanels = slice.subPanels,
                canDelete = effectiveSpots.size > 1 && canRemoveTriggerSpot(effectiveSpots, spot.id),
                canToggle = !spot.enabled || canDisableTriggerSpot(effectiveSpots, spot.id),
                onToggle = { enabled -> toggleTriggerSpotWithFeedback(context, repository, effectiveSpots, spot.id, enabled) },
                onEdit = { editingSpotId = spot.id },
                onDelete = { pendingDeleteSpot = spot }
            )
        }
        pendingDeleteSpot?.let { target ->
            TriggerSpotDeleteConfirmDialog(
                target = target,
                repository = repository,
                onDismiss = { pendingDeleteSpot = null }
            )
        }
    }

    val targetSpot = editingSpotId?.let { id -> effectiveSpots.firstOrNull { it.id == id } }
    if (targetSpot != null) {
        TriggerSpotEditorDialog(
            spot = targetSpot,
            globalTrigger = slice.triggerConfig,
            globalBall = slice.suspensionBallConfig,
            subPanels = slice.subPanels,
            repository = repository
        ) { editingSpotId = null }
    }
}

private fun addTriggerSpotWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    preset: TriggerSpotPreset,
    currentCount: Int
) {
    if (currentCount >= MAX_TRIGGER_SPOTS) {
        Toast.makeText(context, "呼出口数量已达上限（最多 $MAX_TRIGGER_SPOTS 个）", Toast.LENGTH_SHORT).show()
        return
    }
    if (!repository.addTriggerSpot(createPresetTriggerSpot(preset, currentCount))) {
        Toast.makeText(context, "添加呼出口失败（可能布局已锁定或数量已达上限）", Toast.LENGTH_SHORT).show()
    }
}

private fun toggleTriggerSpotWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    effectiveSpots: List<TriggerSpotConfig>,
    spotId: String,
    enabled: Boolean
) {
    if (!enabled && !canDisableTriggerSpot(effectiveSpots, spotId)) {
        Toast.makeText(context, "至少保留 1 个启用的呼出口；如需停用请将主唤出方式切为「无」", Toast.LENGTH_SHORT).show()
        return
    }
    if (!repository.updateTriggerSpot(spotId) { it.copy(enabled = enabled) }) {
        Toast.makeText(context, "更新呼出口状态失败（布局已锁定或不可关闭最后一个呼出口）", Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriggerSpotPresetAddRow(
    currentCount: Int,
    onAddPreset: (TriggerSpotPreset) -> Unit
) {
    val colors = GmoTheme.colors
    val canAdd = currentCount < MAX_TRIGGER_SPOTS
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TriggerSpotPreset.entries.forEach { preset ->
            Box(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceControl)
                    .clickable { onAddPreset(preset) }
                    .alpha(if (canAdd) 1f else 0.42f)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("+ ${preset.label}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            }
        }
    }
}

@Composable
private fun TriggerSpotDeleteConfirmDialog(
    target: TriggerSpotConfig,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    WorkspaceConfirmDialog(
        spec = GmoConfirmSpec(
            title = "删除触发呼出口？",
            message = "确定要删除「${target.name}」吗？删除后该边缘手势/触发入口将立即停用。",
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = {
                if (!repository.removeTriggerSpot(target.id)) {
                    Toast.makeText(context, "删除呼出口失败（可能布局已锁定或至少需保留 1 个启用的呼出口）", Toast.LENGTH_SHORT).show()
                }
            }
        ),
        onDismiss = onDismiss
    )
}

@NonRestartableComposable
@Composable
private fun TriggerSpotSummaryRow(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    canDelete: Boolean,
    canToggle: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = GmoTheme.colors
    val boundName = spot.boundSubPanelId.takeIf { it.isNotBlank() }
        ?.let { id -> subPanels.firstOrNull { it.id == id }?.name }
    val posLabel = if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
        "悬浮球"
    } else {
        "${spot.edge.label}·${spot.triggerWay.label}"
    }
    val bindLabel = when (spot.bindingMode) {
        TriggerSpotBindingMode.SHARED_MAIN -> "共享主面板"
        TriggerSpotBindingMode.MAIN_WITH_OVERRIDE -> "主面板(独立尺寸)"
        TriggerSpotBindingMode.INDEPENDENT_PANEL ->
            if (boundName != null) "独立面板·$boundName" else "未绑定独立面板"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    spot.name,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "$posLabel · ${spot.openAnchorMode.label} · $bindLabel",
                    fontSize = 11.5.sp,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onEdit) { Text("配置", color = colors.accentText) }
            if (canDelete) {
                TextButton(onClick = onDelete) { Text("删除", color = colors.destructive) }
            }
            Spacer(Modifier.width(2.dp))
            GmoCompactSwitch(checked = spot.enabled, enabled = canToggle, onCheckedChange = onToggle, colors = colors)
        }
    }
}

@Composable
private fun TriggerSpotEditorDialog(
    spot: TriggerSpotConfig,
    globalTrigger: com.example.globalminusone.data.TriggerConfig,
    globalBall: com.example.globalminusone.data.SuspensionBallConfig,
    subPanels: List<SubPanelConfig>,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    var draftSpot by remember(spot.id) { mutableStateOf(spot) }
    var nameDraft by remember(spot.id) { mutableStateOf(spot.name) }
    var pendingPanelAction by remember(spot.id) { mutableStateOf<PendingIndependentPanelAction?>(null) }
    var confirmDiscard by remember(spot.id) { mutableStateOf(false) }
    var editingGestureKey by remember(spot.id) { mutableStateOf<String?>(null) }
    val normalizedName = nameDraft.trim()
    val effectiveDraft = draftSpot.copy(name = normalizedName.ifBlank { spot.name })
    val hasChanges = effectiveDraft != spot || normalizedName != spot.name || pendingPanelAction != null
    val canSave = normalizedName.isNotEmpty()
    val updateDraft: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit = { transform ->
        val next = transform(draftSpot)
        if (next.bindingMode != TriggerSpotBindingMode.INDEPENDENT_PANEL) {
            pendingPanelAction = null
        }
        draftSpot = next
    }
    val requestCancel: () -> Unit = {
        if (hasChanges) confirmDiscard = true else onDismiss()
    }

    val onSaveSpot: () -> Unit = {
        val finalSpot = draftSpot.copy(name = normalizedName)
        if (repository.saveTriggerSpotDraftAtomic(spot.id, finalSpot, pendingPanelAction)) {
            onDismiss()
        } else {
            Toast.makeText(context, "保存呼出口失败（可能布局已锁定或独立面板数量已达上限）", Toast.LENGTH_SHORT).show()
        }
    }

    WorkspaceDialogFrame(
        title = "配置呼出口：${spot.name}",
        onDismiss = requestCancel,
        dismissOnClickOutside = !hasChanges,
        scrollableContent = true,
        dismissButton = { TextButton(onClick = requestCancel) { Text("取消", color = colors.textSecondary) } },
        confirmButton = {
            TextButton(enabled = canSave, onClick = onSaveSpot) {
                Text("保存", color = if (canSave) colors.accentText else colors.textMuted)
            }
        }
    ) {
        TriggerSpotNameField(nameDraft = nameDraft, canSave = canSave, onNameChange = { nameDraft = it })
        TriggerSpotTypeSpecificSections(
            spot = draftSpot,
            globalTrigger = globalTrigger,
            globalBall = globalBall,
            updateSpot = updateDraft,
            onSelectGestureKey = { editingGestureKey = it }
        )
        SpotAnchorAndLandscapeSection(draftSpot, updateDraft)
        SpotBindingSection(
            spot = draftSpot,
            subPanels = subPanels,
            pendingPanelAction = pendingPanelAction,
            onSelectPendingPanelAction = { action ->
                pendingPanelAction = action
                draftSpot = draftSpot.copy(bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL, boundSubPanelId = "")
            },
            onSelectExistingSubPanel = { id ->
                pendingPanelAction = null
                draftSpot = draftSpot.copy(bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL, boundSubPanelId = id)
            },
            updateSpot = updateDraft
        )
    }
    editingGestureKey?.let { key ->
        GestureActionChoiceDialog(
            title = "配置呼出口动作",
            currentAction = readSpotGesture(draftSpot, key),
            onSelect = { action ->
                updateDraft { writeSpotGesture(it, key, action) }
                editingGestureKey = null
            },
            onDismiss = { editingGestureKey = null }
        )
    }
    if (confirmDiscard) {
        WorkspaceUnsavedChangesDialog(
            title = "放弃呼出口修改？",
            message = "当前呼出口的更改尚未保存，关闭后将丢弃这些修改。",
            onDiscard = { confirmDiscard = false; onDismiss() },
            onKeepEditing = { confirmDiscard = false }
        )
    }
}

@NonRestartableComposable
@Composable
private fun TriggerSpotTypeSpecificSections(
    spot: TriggerSpotConfig,
    globalTrigger: com.example.globalminusone.data.TriggerConfig,
    globalBall: com.example.globalminusone.data.SuspensionBallConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit,
    onSelectGestureKey: (String) -> Unit
) {
    if (spot.spotType == TriggerSpotType.EDGE_BAR) {
        SpotEdgeAndWaySection(spot, updateSpot)
        SpotEdgeGeometryAndFeedbackSection(spot, globalTrigger, updateSpot)
        if (spot.triggerWay != TriggerWay.SIDE_PULLDOWN) {
            SpotGestureActionsSection(spot, onSelectGestureKey)
        }
    } else {
        SpotBallAppearanceSection(spot, globalBall, updateSpot)
        SpotGestureActionsSection(spot, onSelectGestureKey)
    }
}

@NonRestartableComposable
@Composable
private fun TriggerSpotNameField(
    nameDraft: String,
    canSave: Boolean,
    onNameChange: (String) -> Unit
) {
    val colors = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = nameDraft,
        onValueChange = onNameChange,
        label = { Text("入口名称") },
        supportingText = if (!canSave) ({ Text("入口名称不能为空", color = colors.destructive) }) else null,
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
}

private fun applySpotEdgeSelection(cur: TriggerSpotConfig, edge: TriggerPosition): TriggerSpotConfig {
    val isBottom = edge == TriggerPosition.BOTTOM
    val action = if (isBottom) GestureAction.BOTTOM_OPEN_NOS else cur.swipeUpAction
    val off = if (isBottom && cur.edge != TriggerPosition.BOTTOM) 85 else cur.touchOffsetPercent
    return cur.copy(edge = edge, swipeUpAction = action, touchOffsetPercent = off)
}

private fun applySpotWaySelection(cur: TriggerSpotConfig, way: TriggerWay): TriggerSpotConfig {
    val validSidePullEdge = cur.edge in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    val nextEdge = if (way == TriggerWay.SIDE_PULLDOWN && !validSidePullEdge) TriggerPosition.LEFT else cur.edge
    return cur.copy(triggerWay = way, edge = nextEdge)
}

@NonRestartableComposable
@Composable
private fun SpotEdgeAndWaySection(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    val edges = if (spot.triggerWay == TriggerWay.SIDE_PULLDOWN) {
        listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    } else {
        listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH, TriggerPosition.TOP, TriggerPosition.BOTTOM)
    }
    val ways = listOf(TriggerWay.SLIDE, TriggerWay.SECOND_SLIDE, TriggerWay.SIDE_PULLDOWN)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkspaceOptionStrip(
            title = "触发边缘",
            options = edges.map { it.label },
            selectedIndex = edges.indexOf(spot.edge).coerceAtLeast(0),
            onSelect = { idx -> updateSpot { cur -> applySpotEdgeSelection(cur, edges[idx]) } }
        )
        Text("触发手势", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = ways.map { GmoSegmentOption(it, it.label) },
            selected = spot.triggerWay,
            onSelect = { way -> updateSpot { cur -> applySpotWaySelection(cur, way) } },
            colors = colors
        )
    }
}

@NonRestartableComposable
@Composable
private fun SpotEdgeGeometryAndFeedbackSection(
    spot: TriggerSpotConfig,
    globalTrigger: com.example.globalminusone.data.TriggerConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SpotEdgeGeometrySliders(spot, globalTrigger, updateSpot)
        SpotEdgeVisualAndHapticControls(spot, globalTrigger, updateSpot)
    }
}

@NonRestartableComposable
@Composable
private fun SpotEdgeGeometrySliders(
    spot: TriggerSpotConfig,
    globalTrigger: com.example.globalminusone.data.TriggerConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val isHoriz = spot.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (spot.edge == TriggerPosition.TOP || spot.edge == TriggerPosition.BOTTOM)
    val effectiveMinSwipe = (spot.minimumSwipeDistanceDp ?: globalTrigger.minimumSwipeDistanceDp)
        .coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)
    WorkspaceSliderRow(
        "厚度", spot.touchWidthPercent.toFloat(),
        MIN_TOUCH_WIDTH_PERCENT.toFloat()..MAX_TOUCH_WIDTH_PERCENT.toFloat(), "${spot.touchWidthPercent}%",
        { w -> updateSpot { it.copy(touchWidthPercent = w.toInt().coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT)) } },
        valueTextFormatter = { "${it.toInt()}%" }
    )
    WorkspaceSliderRow(
        "长度", spot.touchHeightPercent.toFloat(),
        MIN_TOUCH_HEIGHT_PERCENT.toFloat()..MAX_TOUCH_HEIGHT_PERCENT.toFloat(), "${spot.touchHeightPercent}%",
        { h -> updateSpot { it.copy(touchHeightPercent = h.toInt().coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT)) } },
        valueTextFormatter = { "${it.toInt()}%" }
    )
    WorkspaceSliderRow(
        if (isHoriz) "水平偏移位置" else "垂直偏移位置",
        spot.touchOffsetPercent.toFloat(),
        MIN_TOUCH_OFFSET_PERCENT.toFloat()..MAX_TOUCH_OFFSET_PERCENT.toFloat(), "${spot.touchOffsetPercent}%",
        { o -> updateSpot { it.copy(touchOffsetPercent = o.toInt().coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT)) } },
        valueTextFormatter = { "${it.toInt()}%" }
    )
    if (spot.triggerWay == TriggerWay.SIDE_PULLDOWN) {
        val dpVal = spot.sidePullHorizontalOffsetDp
        WorkspaceSliderRow(
            title = "距侧边距离",
            value = if (dpVal >= 0) dpVal.coerceIn(0, MAX_SIDE_PULL_OFFSET_DP).toFloat() else 32f,
            range = 0f..MAX_SIDE_PULL_OFFSET_DP.toFloat(),
            valueText = if (dpVal < 0) "自动避让" else "${dpVal} dp",
            onValueChange = { d -> updateSpot { it.copy(sidePullHorizontalOffsetDp = d.toInt().coerceIn(0, MAX_SIDE_PULL_OFFSET_DP)) } },
            onReset = if (dpVal >= 0) ({ updateSpot { it.copy(sidePullHorizontalOffsetDp = -1) } }) else null,
            valueTextFormatter = { "${it.toInt()} dp" }
        )
    }
    WorkspaceSliderRow(
        title = "最小触发距离",
        value = effectiveMinSwipe.toFloat(),
        range = MIN_TRIGGER_SWIPE_DP.toFloat()..MAX_TRIGGER_SWIPE_DP.toFloat(),
        valueText = if (spot.minimumSwipeDistanceDp == null) "跟随全局 (${effectiveMinSwipe}dp)" else "${effectiveMinSwipe}dp",
        onValueChange = { d -> updateSpot { it.copy(minimumSwipeDistanceDp = d.toInt().coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)) } },
        onReset = if (spot.minimumSwipeDistanceDp != null) ({ updateSpot { it.copy(minimumSwipeDistanceDp = null) } }) else null,
        valueTextFormatter = { "${it.toInt()}dp" }
    )
}

@NonRestartableComposable
@Composable
private fun SpotEdgeVisualAndHapticControls(
    spot: TriggerSpotConfig,
    globalTrigger: com.example.globalminusone.data.TriggerConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val safeAlpha = spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
    WorkspaceSwitchRow("触发区域可见", spot.touchVisible, { v -> updateSpot { it.copy(touchVisible = v) } })
    WorkspaceSliderRow(
        title = if (spot.touchVisible) "透明度" else "透明度（开启可见后可调）",
        value = safeAlpha,
        range = MIN_TOUCH_ALPHA..MAX_TOUCH_ALPHA,
        valueText = "${(safeAlpha * 100).toInt()}%",
        onValueChange = { a -> updateSpot { it.copy(touchAlpha = a) } },
        enabled = spot.touchVisible,
        valueTextFormatter = { "${(it * 100).toInt()}%" }
    )
    WorkspaceColorSwatchStrip(
        title = if (spot.touchVisible) "触发条高亮色" else "触发条高亮色（开启可见后可调）",
        choices = TRIGGER_HIGHLIGHT_COLOR_CHOICES,
        selectedHex = spot.touchColorHex,
        enabled = spot.touchVisible,
        onSelect = { hex -> updateSpot { it.copy(touchColorHex = hex) } }
    )
    SpotHapticControls(spot, globalTrigger.vibrate, globalTrigger.useSystemVibrate, updateSpot)
}

@NonRestartableComposable
@Composable
private fun SpotHapticControls(
    spot: TriggerSpotConfig,
    globalVibrate: Boolean,
    globalSystemVibrate: Boolean,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val effectiveVibrate = spot.vibrate ?: globalVibrate
    val effectiveSysVibrate = spot.useSystemVibrate ?: globalSystemVibrate
    WorkspaceSwitchRow("触发震动", effectiveVibrate, { v -> updateSpot { it.copy(vibrate = v) } })
    WorkspaceSwitchRow(
        title = "使用系统震动",
        checked = effectiveSysVibrate,
        onCheckedChange = { v -> updateSpot { it.copy(useSystemVibrate = v) } },
        subtitle = if (effectiveVibrate) "兼容差异时按需开启" else "请先开启上方「触发震动」",
        enabled = effectiveVibrate
    )
}

@NonRestartableComposable
@Composable
private fun SpotBallAppearanceSection(
    spot: TriggerSpotConfig,
    globalBall: com.example.globalminusone.data.SuspensionBallConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val safeRadius = spot.ballRadiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)
    val safeAlpha = spot.ballAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkspaceSliderRow(
            title = "悬浮球半径",
            value = safeRadius.toFloat(),
            range = MIN_BALL_RADIUS_DP.toFloat()..MAX_BALL_RADIUS_DP.toFloat(),
            valueText = "$safeRadius dp",
            onValueChange = { r -> updateSpot { it.copy(ballRadiusDp = r.toInt().coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)) } },
            valueTextFormatter = { "${it.toInt()} dp" }
        )
        WorkspaceSliderRow(
            title = "悬浮球透明度",
            value = safeAlpha,
            range = MIN_BALL_ALPHA..MAX_BALL_ALPHA,
            valueText = "${(safeAlpha * 100).toInt()}%",
            onValueChange = { a -> updateSpot { it.copy(ballAlpha = a.coerceIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA)) } },
            valueTextFormatter = { "${(it * 100).toInt()}%" }
        )
        WorkspaceSwitchRow("自动贴边吸附", spot.ballAutoSnap, { v -> updateSpot { it.copy(ballAutoSnap = v) } })
        WorkspaceSwitchRow("呼吸动效", spot.ballBreatheMode, { v -> updateSpot { it.copy(ballBreatheMode = v) } })
        SpotHapticControls(spot, globalBall.vibrate, globalBall.useSystemVibrate, updateSpot)
    }
}

@NonRestartableComposable
@Composable
private fun SpotGestureActionsSection(
    spot: TriggerSpotConfig,
    onSelectKey: (String) -> Unit
) {
    val colors = GmoTheme.colors
    val entries = listOf(
        Triple("single", "单击", spot.singleTapAction.label),
        Triple("double", "双击", spot.doubleTapAction.label),
        Triple("long", "长按", spot.longPressAction.label),
        Triple("up", "上滑", spot.swipeUpAction.label),
        Triple("down", "下滑", spot.swipeDownAction.label),
        Triple("left", "左滑", spot.swipeLeftAction.label),
        Triple("right", "右滑", spot.swipeRightAction.label)
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("手势动作映射", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        WorkspaceGestureGrid(entries = entries, onSelectKey = onSelectKey)
    }
}

private fun readSpotGesture(spot: TriggerSpotConfig, key: String): GestureAction = when (key) {
    "single" -> spot.singleTapAction
    "double" -> spot.doubleTapAction
    "long" -> spot.longPressAction
    "up" -> spot.swipeUpAction
    "down" -> spot.swipeDownAction
    "left" -> spot.swipeLeftAction
    "right" -> spot.swipeRightAction
    else -> GestureAction.NONE
}

private fun writeSpotGesture(spot: TriggerSpotConfig, key: String, action: GestureAction): TriggerSpotConfig = when (key) {
    "single" -> spot.copy(singleTapAction = action)
    "double" -> spot.copy(doubleTapAction = action)
    "long" -> spot.copy(longPressAction = action)
    "up" -> spot.copy(swipeUpAction = action)
    "down" -> spot.copy(swipeDownAction = action)
    "left" -> spot.copy(swipeLeftAction = action)
    "right" -> spot.copy(swipeRightAction = action)
    else -> spot
}

@NonRestartableComposable
@Composable
private fun SpotAnchorAndLandscapeSection(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    val landscapeChoices: List<GmoSegmentOption<LandscapeTriggerBehavior?>> = listOf(
        GmoSegmentOption(null, "跟随全局"),
        GmoSegmentOption(LandscapeTriggerBehavior.HIDE, LandscapeTriggerBehavior.HIDE.label),
        GmoSegmentOption(LandscapeTriggerBehavior.SECOND_SLIDE, LandscapeTriggerBehavior.SECOND_SLIDE.label),
        GmoSegmentOption(LandscapeTriggerBehavior.ALLOW_DIRECT, LandscapeTriggerBehavior.ALLOW_DIRECT.label)
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("面板呼出锚点", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = ShowSideMode.entries.map { GmoSegmentOption(it, it.label) },
            selected = spot.openAnchorMode,
            onSelect = { anchorMode -> updateSpot { it.copy(openAnchorMode = anchorMode) } },
            colors = colors
        )
        Text("横屏策略", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = landscapeChoices,
            selected = spot.landscapeBehavior,
            onSelect = { beh -> updateSpot { it.copy(landscapeBehavior = beh) } },
            colors = colors
        )
    }
}

@NonRestartableComposable
@Composable
private fun SpotBindingSection(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    pendingPanelAction: PendingIndependentPanelAction?,
    onSelectPendingPanelAction: (PendingIndependentPanelAction) -> Unit,
    onSelectExistingSubPanel: (String) -> Unit,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("面板绑定模式", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = TriggerSpotBindingMode.entries.map { GmoSegmentOption(it, it.label) },
            selected = spot.bindingMode,
            onSelect = { mode -> updateSpot { it.copy(bindingMode = mode) } },
            colors = colors
        )
        if (spot.bindingMode == TriggerSpotBindingMode.INDEPENDENT_PANEL) {
            Text(
                "绑定独立多页面板（支持主面板同款加页与编辑；新建/复制仅在点击保存时生效）",
                fontSize = 11.5.sp,
                color = colors.textSecondary
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SpotActionPill(
                    label = "复制当前主面板",
                    selected = pendingPanelAction == PendingIndependentPanelAction.CLONE_MAIN,
                    onClick = { onSelectPendingPanelAction(PendingIndependentPanelAction.CLONE_MAIN) },
                    modifier = Modifier.weight(1f)
                )
                SpotActionPill(
                    label = "新建空白面板",
                    selected = pendingPanelAction == PendingIndependentPanelAction.NEW_BLANK,
                    onClick = { onSelectPendingPanelAction(PendingIndependentPanelAction.NEW_BLANK) },
                    modifier = Modifier.weight(1f)
                )
            }
            pendingPanelAction?.let { action ->
                Text(action.label, fontSize = 11.sp, color = colors.accentText, fontWeight = FontWeight.Medium)
            }
            if (subPanels.isNotEmpty()) {
                GmoHorizontalPresetRail(
                    items = subPanels.map { GmoPresetChipItem(it.id, it.name) },
                    selected = if (pendingPanelAction == null) spot.boundSubPanelId else null,
                    onSelect = onSelectExistingSubPanel,
                    colors = colors
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SpotActionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Box(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surfaceControl)
            .then(ringMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.accentText else colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
