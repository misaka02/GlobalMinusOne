package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.createIndependentPanel
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotPreset
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.createPresetTriggerSpot
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.removeTriggerSpot
import com.example.globalminusone.data.updateTriggerSpot

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MultiTriggerSpotsCard(
    state: GlobalMinusOneState,
    repository: MinusOneRepository
) {
    val effectiveSpots = remember(state.triggerConfig, state.suspensionBallConfig, state.triggerSpots) {
        resolveEffectiveTriggerSpots(state)
    }
    var editingSpotId by remember { mutableStateOf<String?>(null) }
    val isSingleSynced = state.triggerSpots.isEmpty()

    WorkspaceSectionCard(
        title = "多呼出口与独立面板绑定",
        badge = "${effectiveSpots.size}/$MAX_TRIGGER_SPOTS"
    ) {
        Text(
            if (isSingleSynced) {
                "当前为单入口模式（默认与主面板绑定）。可随时添加底部上滑抽屉、多侧边缘条或并存悬浮球。"
            } else {
                "已启用多呼出口并行：可分别设定左/右/底锚点、横屏策略，或绑定独立主面板级配置。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TriggerSpotPreset.entries.forEach { preset ->
                OutlinedButton(
                    onClick = { repository.addTriggerSpot(createPresetTriggerSpot(preset, effectiveSpots.size)) },
                    enabled = effectiveSpots.size < MAX_TRIGGER_SPOTS
                ) { Text("+ ${preset.label}", style = MaterialTheme.typography.labelMedium) }
            }
        }
        effectiveSpots.forEach { spot ->
            TriggerSpotSummaryRow(
                spot = spot,
                subPanels = state.subPanels,
                canDelete = effectiveSpots.size > 1,
                onToggle = { enabled -> repository.updateTriggerSpot(spot.id) { it.copy(enabled = enabled) } },
                onEdit = { editingSpotId = spot.id },
                onDelete = { repository.removeTriggerSpot(spot.id) }
            )
        }
    }

    val targetSpot = editingSpotId?.let { id -> effectiveSpots.firstOrNull { it.id == id } }
    if (targetSpot != null) {
        TriggerSpotEditorDialog(targetSpot, state.subPanels, repository) { editingSpotId = null }
    }
}

@NonRestartableComposable
@Composable
private fun TriggerSpotSummaryRow(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    canDelete: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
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
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    spot.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "$posLabel · ${spot.openAnchorMode.label} · $bindLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onEdit) { Text("配置") }
            if (canDelete) {
                TextButton(onClick = onDelete) { Text("删除", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.width(4.dp))
            Switch(checked = spot.enabled, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun TriggerSpotEditorDialog(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    var nameDraft by remember(spot.id) { mutableStateOf(spot.name) }
    val updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit = { transform ->
        repository.updateTriggerSpot(spot.id, transform = transform)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置呼出口：${spot.name}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { next ->
                        nameDraft = next
                        next.trim().takeIf { it.isNotEmpty() }?.let { clean -> updateSpot { it.copy(name = clean) } }
                    },
                    label = { Text("入口名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (spot.spotType == TriggerSpotType.EDGE_BAR) SpotEdgeAndWaySection(spot, updateSpot)
                SpotAnchorAndLandscapeSection(spot, updateSpot)
                SpotBindingSection(spot, subPanels, repository, updateSpot)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun SpotEdgeAndWaySection(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("触发边缘", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTTOM, TriggerPosition.TOP).forEach { edge ->
                FilterChip(
                    selected = spot.edge == edge,
                    onClick = {
                        updateSpot { cur ->
                            val isBottom = edge == TriggerPosition.BOTTOM
                            val action = if (isBottom) GestureAction.BOTTOM_OPEN_NOS else cur.swipeUpAction
                            val off = if (isBottom && cur.edge != TriggerPosition.BOTTOM) 85 else cur.touchOffsetPercent
                            cur.copy(edge = edge, swipeUpAction = action, touchOffsetPercent = off)
                        }
                    },
                    label = { Text(edge.label) }
                )
            }
        }
        Text("触发手势", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(TriggerWay.SLIDE, TriggerWay.SECOND_SLIDE, TriggerWay.SIDE_PULLDOWN).forEach { way ->
                FilterChip(
                    selected = spot.triggerWay == way,
                    onClick = { updateSpot { it.copy(triggerWay = way) } },
                    label = { Text(way.label) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun SpotAnchorAndLandscapeSection(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("面板呼出锚点", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ShowSideMode.entries.forEach { anchorMode ->
                FilterChip(
                    selected = spot.openAnchorMode == anchorMode,
                    onClick = { updateSpot { it.copy(openAnchorMode = anchorMode) } },
                    label = { Text(anchorMode.label) }
                )
            }
        }
        Text("横屏策略", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = spot.landscapeBehavior == null,
                onClick = { updateSpot { it.copy(landscapeBehavior = null) } },
                label = { Text("跟随全局") }
            )
            val behaviors = listOf(
                LandscapeTriggerBehavior.HIDE,
                LandscapeTriggerBehavior.SECOND_SLIDE,
                LandscapeTriggerBehavior.ALLOW_DIRECT
            )
            behaviors.forEach { beh ->
                FilterChip(
                    selected = spot.landscapeBehavior == beh,
                    onClick = { updateSpot { it.copy(landscapeBehavior = beh) } },
                    label = { Text(beh.label) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun SpotBindingSection(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    repository: MinusOneRepository,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("面板绑定模式", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TriggerSpotBindingMode.entries.forEach { mode ->
                FilterChip(
                    selected = spot.bindingMode == mode,
                    onClick = { updateSpot { it.copy(bindingMode = mode) } },
                    label = { Text(mode.label) }
                )
            }
        }
        if (spot.bindingMode == TriggerSpotBindingMode.INDEPENDENT_PANEL) {
            Text("绑定独立多页面板（支持主面板同款加页/外观/编辑）", style = MaterialTheme.typography.bodySmall)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = {
                        val created = repository.createIndependentPanel("${spot.name} 面板", true, true)
                        created?.let { p ->
                            updateSpot { it.copy(boundSubPanelId = p.id, bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL) }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("复制当前主面板为起点", style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(
                    onClick = {
                        val created = repository.createIndependentPanel("${spot.name} 面板", false, false)
                        created?.let { p ->
                            updateSpot { it.copy(boundSubPanelId = p.id, bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL) }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("新建空白独立面板", style = MaterialTheme.typography.labelSmall) }
            }
            if (subPanels.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    subPanels.forEach { sp ->
                        FilterChip(
                            selected = spot.boundSubPanelId == sp.id,
                            onClick = { updateSpot { it.copy(boundSubPanelId = sp.id) } },
                            label = { Text(sp.name) }
                        )
                    }
                }
            }
        }
    }
}
