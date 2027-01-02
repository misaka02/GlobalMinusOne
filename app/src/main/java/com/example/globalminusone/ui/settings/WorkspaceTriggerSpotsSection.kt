package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PANEL_HEIGHT_PERCENT_MAX
import com.example.globalminusone.data.PANEL_HEIGHT_PERCENT_MIN
import com.example.globalminusone.data.PANEL_HORIZONTAL_OFFSET_PERCENT_MAX
import com.example.globalminusone.data.PANEL_HORIZONTAL_OFFSET_PERCENT_MIN
import com.example.globalminusone.data.PANEL_VERTICAL_POSITION_PERCENT_MAX
import com.example.globalminusone.data.PANEL_VERTICAL_POSITION_PERCENT_MIN
import com.example.globalminusone.data.PANEL_WIDTH_PERCENT_MAX
import com.example.globalminusone.data.PANEL_WIDTH_PERCENT_MIN
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.PendingIndependentPanelAction
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_X_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_Y_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.MAX_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotPreset
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.canDisableTriggerSpot
import com.example.globalminusone.data.policy.canRemoveTriggerSpot
import com.example.globalminusone.data.policy.createPresetTriggerSpot
import com.example.globalminusone.data.policy.expandEdgeSpotPositions
import com.example.globalminusone.data.policy.isPrimaryTriggerSpotId
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.removeTriggerSpot
import com.example.globalminusone.data.saveTriggerSpotDraftAtomic
import com.example.globalminusone.data.state.WorkspaceGestureSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.service.overlay.DEFAULT_EDGE_TRIGGER_COLOR_HEX
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import com.example.globalminusone.ui.shared.WorkspaceUnsavedChangesDialog
import kotlin.math.roundToInt

internal enum class TriggerSpotEditorTab(val label: String) {
    GEOMETRY("位置外观"),
    GESTURE("手势反馈"),
    BINDING("绑定横屏")
}

internal enum class TriggerSpotGeometryOrientation(val label: String) {
    PORTRAIT("竖屏尺寸"),
    LANDSCAPE("横屏尺寸")
}

@Composable
internal fun MultiTriggerSpotsCard(
    slice: WorkspaceGestureSlice,
    repository: MinusOneRepository,
    onOpenRealScreenDragForSpot: ((String) -> Boolean)? = null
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
                "当前为单入口模式，与上方主触发区双向同步；可随时添加多侧边缘条或并存悬浮球。"
            } else {
                "多呼出口并行中：「主入口」与上方主触发区双向同步，其余入口可独立设置位置、手势与绑定面板。右侧开关控制入口启用/停用，下方按钮可单独切换隐形热区。"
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
                onToggleTouchVisible = if (spot.spotType == TriggerSpotType.EDGE_BAR && spot.enabled) {
                    { toggleSpotTouchVisibleWithFeedback(context, repository, spot) }
                } else {
                    null
                },
                onEdit = { editingSpotId = spot.id },
                onDragOnScreen = onOpenRealScreenDragForSpot?.let { openDrag ->
                    {
                        if (spot.enabled) {
                            openDrag(spot.id)
                        } else {
                            Toast.makeText(context, "请先启用「${spot.name}」，再进入实屏拖拽定位", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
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
            subPanelPages = slice.subPanelPages,
            repository = repository,
            onOpenRealScreenDrag = onOpenRealScreenDragForSpot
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

private fun toggleSpotTouchVisibleWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    spot: TriggerSpotConfig
) {
    val nextVisible = !spot.touchVisible
    if (repository.updateTriggerSpot(spot.id) { it.copy(touchVisible = nextVisible) }) {
        val msg = if (nextVisible) {
            "「${spot.name}」已显示触发指示条"
        } else {
            "「${spot.name}」已设为隐形热区（入口仍保持启用）"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(context, "切换指示条显隐失败（可能布局已锁定）", Toast.LENGTH_SHORT).show()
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

internal fun formatSpotSummarySubtitle(spot: TriggerSpotConfig, subPanels: List<SubPanelConfig>): String {
    val boundName = spot.boundSubPanelId.takeIf { it.isNotBlank() }
        ?.let { id -> subPanels.firstOrNull { it.id == id }?.name }
    val posLabel = if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
        val xPct = (spot.ballPosXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT) * 100f).roundToInt()
        val yPct = (spot.ballPosYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT) * 100f).roundToInt()
        "悬浮球($xPct%,$yPct%)"
    } else {
        val safeAlphaPct = (spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA) * 100f).roundToInt()
        val visLabel = if (spot.touchVisible) "可见${safeAlphaPct}%" else "隐形热区"
        "${spot.edge.label}·${spot.triggerWay.label}(位${spot.touchOffsetPercent}%·$visLabel)"
    }
    val bindLabel = when (spot.bindingMode) {
        TriggerSpotBindingMode.SHARED_MAIN -> "共享主面板"
        TriggerSpotBindingMode.MAIN_WITH_OVERRIDE -> "主面板(独立尺寸)"
        TriggerSpotBindingMode.INDEPENDENT_PANEL ->
            if (boundName != null) "独立面板·$boundName" else "未绑定独立面板"
    }
    return "$posLabel · ${spot.openAnchorMode.label} · $bindLabel"
}

@NonRestartableComposable
@Composable
private fun TriggerSpotSummaryRow(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    canDelete: Boolean,
    canToggle: Boolean,
    onToggle: (Boolean) -> Unit,
    onToggleTouchVisible: (() -> Unit)?,
    onEdit: () -> Unit,
    onDragOnScreen: (() -> Unit)?,
    onDelete: () -> Unit
) {
    val colors = GmoTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TriggerSpotSummaryHeader(
                spot = spot,
                subtitle = formatSpotSummarySubtitle(spot, subPanels),
                canToggle = canToggle,
                onToggle = onToggle
            )
            TriggerSpotSummaryActionRow(
                spot = spot,
                canDelete = canDelete,
                onToggleTouchVisible = onToggleTouchVisible,
                onEdit = onEdit,
                onDragOnScreen = onDragOnScreen,
                onDelete = onDelete
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun TriggerSpotSummaryHeader(
    spot: TriggerSpotConfig,
    subtitle: String,
    canToggle: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            TriggerSpotBadgeFlowRow(spot)
            Text(
                subtitle,
                fontSize = 11.5.sp,
                color = if (spot.enabled) colors.textSecondary else colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        TriggerSpotEnableSwitch(spot = spot, canToggle = canToggle, onToggle = onToggle)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun TriggerSpotBadgeFlowRow(spot: TriggerSpotConfig) {
    val colors = GmoTheme.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            spot.name,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (spot.enabled) colors.textPrimary else colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (isPrimaryTriggerSpotId(spot.id)) {
            SpotStatusBadge("主入口", colors.accentSoft, colors.accentText)
        }
        if (!spot.enabled) {
            SpotStatusBadge("已停用", colors.surfaceControl, colors.destructive)
        } else if (spot.spotType == TriggerSpotType.EDGE_BAR && !spot.touchVisible) {
            SpotStatusBadge("隐形热区", colors.surfaceControl, colors.textSecondary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun TriggerSpotEnableSwitch(
    spot: TriggerSpotConfig,
    canToggle: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val colors = GmoTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.semantics {
            contentDescription = "入口总开关：${spot.name}${if (spot.enabled) "已启用" else "已停用"}"
        }
    ) {
        GmoCompactSwitch(checked = spot.enabled, enabled = canToggle, onCheckedChange = onToggle, colors = colors)
        Text(
            text = if (spot.enabled) "已启用" else "已停用",
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = if (spot.enabled) colors.textSecondary else colors.destructive
        )
    }
}

@NonRestartableComposable
@Composable
private fun SpotStatusBadge(label: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 1.5.dp)
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun TriggerSpotSummaryActionRow(
    spot: TriggerSpotConfig,
    canDelete: Boolean,
    onToggleTouchVisible: (() -> Unit)?,
    onEdit: () -> Unit,
    onDragOnScreen: (() -> Unit)?,
    onDelete: () -> Unit
) {
    val colors = GmoTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SpotInlineActionChip(label = "配置", bg = colors.surfaceControl, fg = colors.accentText, onClick = onEdit)
        if (onDragOnScreen != null) {
            SpotInlineActionChip(
                label = "实屏拖拽",
                bg = if (spot.enabled) colors.accentSoft else colors.surfaceControl,
                fg = if (spot.enabled) colors.accentText else colors.textMuted,
                onClick = onDragOnScreen
            )
        }
        if (onToggleTouchVisible != null) {
            SpotInlineActionChip(
                label = if (spot.touchVisible) "设为隐形热区" else "显示指示条",
                bg = colors.surfaceControl,
                fg = colors.textSecondary,
                onClick = onToggleTouchVisible
            )
        }
        if (canDelete) {
            SpotInlineActionChip(label = "删除", bg = colors.surfaceControl, fg = colors.destructive, onClick = onDelete)
        }
    }
}

@NonRestartableComposable
@Composable
private fun SpotInlineActionChip(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

internal fun validateTriggerSpotDraft(
    nameDraft: String,
    draftSpot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    pendingPanelAction: PendingIndependentPanelAction?
): String? {
    if (nameDraft.trim().isEmpty()) return "入口名称不能为空"
    if (draftSpot.bindingMode == TriggerSpotBindingMode.INDEPENDENT_PANEL && pendingPanelAction == null) {
        val boundId = draftSpot.boundSubPanelId.trim()
        if (boundId.isEmpty() || subPanels.none { it.id == boundId }) {
            return "请先选择已有独立面板，或点击上方「复制当前主面板」/「新建空白面板」"
        }
    }
    return null
}

/**
 * Remembers pre-BOTTOM edge swipe-up action & offset so toggling to BOTTOM and back to LEFT/RIGHT/TOP
 * restores the user's prior non-BOTTOM values instead of permanently mutating them.
 */
internal class SpotEdgeSwitchMemory {
    private var savedBeforeBottomSwipeUp: GestureAction? = null
    private var savedBeforeBottomOffset: Int? = null
    private var autoAppliedSwipeUp: Boolean = false
    private var autoAppliedOffset: Boolean = false

    fun applyEdgeSelection(cur: TriggerSpotConfig, edge: TriggerPosition): TriggerSpotConfig {
        if (cur.edge == edge) return cur
        if (edge == TriggerPosition.BOTTOM) {
            savedBeforeBottomSwipeUp = cur.swipeUpAction
            savedBeforeBottomOffset = cur.touchOffsetPercent
            autoAppliedSwipeUp = cur.swipeUpAction == GestureAction.NONE
            autoAppliedOffset = cur.touchOffsetPercent in 25..75
            val nextAction = if (autoAppliedSwipeUp) GestureAction.BOTTOM_OPEN_NOS else cur.swipeUpAction
            val nextOff = if (autoAppliedOffset) 85 else cur.touchOffsetPercent
            return cur.copy(edge = edge, swipeUpAction = nextAction, touchOffsetPercent = nextOff)
        }
        if (cur.edge == TriggerPosition.BOTTOM) {
            val restoredAction = if (autoAppliedSwipeUp && cur.swipeUpAction == GestureAction.BOTTOM_OPEN_NOS) {
                savedBeforeBottomSwipeUp ?: cur.swipeUpAction
            } else {
                cur.swipeUpAction
            }
            val restoredOffset = if (autoAppliedOffset && cur.touchOffsetPercent == 85) {
                savedBeforeBottomOffset ?: cur.touchOffsetPercent
            } else {
                cur.touchOffsetPercent
            }
            autoAppliedSwipeUp = false
            autoAppliedOffset = false
            return cur.copy(edge = edge, swipeUpAction = restoredAction, touchOffsetPercent = restoredOffset)
        }
        return cur.copy(edge = edge)
    }
}

private fun saveTriggerSpotDraftWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    spotId: String,
    draftSpot: TriggerSpotConfig,
    normalizedName: String,
    pendingPanelAction: PendingIndependentPanelAction?,
    validationError: String?,
    onSaved: () -> Unit
): Boolean {
    if (validationError != null) {
        Toast.makeText(context, validationError, Toast.LENGTH_SHORT).show()
        return false
    }
    val finalSpot = draftSpot.copy(name = normalizedName)
    val ok = repository.saveTriggerSpotDraftAtomic(spotId, finalSpot, pendingPanelAction)
    if (ok) {
        onSaved()
    } else {
        Toast.makeText(context, "保存呼出口失败（可能布局已锁定或独立面板数量已达上限）", Toast.LENGTH_SHORT).show()
    }
    return ok
}

internal enum class EditorRealScreenDragOutcome {
    BLOCKED_DISABLED,
    BLOCKED_PREFLIGHT,
    BLOCKED_SAVE_FAILED,
    LAUNCH_FAILED,
    LAUNCHED
}

/**
 * Enforces strict preflight ordering when launching full-screen drag from [TriggerSpotEditorDialog]:
 * enabled check -> overlay permission/service/lock preflight -> save dirty draft -> launch HUD -> dismiss.
 * Never persists unsaved drafts or creates independent sub-panels when preflight fails.
 */
internal fun executeEditorRealScreenDragLaunch(
    spotEnabled: Boolean,
    hasChanges: Boolean,
    preflightCanLaunch: () -> Boolean,
    saveDraft: () -> Boolean,
    openDrag: () -> Boolean,
    onDismiss: () -> Unit
): EditorRealScreenDragOutcome {
    if (!spotEnabled) return EditorRealScreenDragOutcome.BLOCKED_DISABLED
    if (!preflightCanLaunch()) return EditorRealScreenDragOutcome.BLOCKED_PREFLIGHT
    if (hasChanges && !saveDraft()) return EditorRealScreenDragOutcome.BLOCKED_SAVE_FAILED
    val launched = openDrag()
    if (launched) {
        onDismiss()
        return EditorRealScreenDragOutcome.LAUNCHED
    }
    return EditorRealScreenDragOutcome.LAUNCH_FAILED
}

@Suppress("LongParameterList")
private fun launchSpotRealScreenDragFromEditor(
    context: android.content.Context,
    repository: MinusOneRepository,
    spotId: String,
    draftSpot: TriggerSpotConfig,
    normalizedName: String,
    hasChanges: Boolean,
    pendingPanelAction: PendingIndependentPanelAction?,
    validationError: String?,
    onDraftSaved: () -> Unit,
    onDismiss: () -> Unit,
    openDrag: (String) -> Boolean
) {
    val outcome = executeEditorRealScreenDragLaunch(
        spotEnabled = draftSpot.enabled,
        hasChanges = hasChanges,
        preflightCanLaunch = { canLaunchRealScreenTriggerZoneDrag(context, repository, showToast = true) },
        saveDraft = {
            saveTriggerSpotDraftWithFeedback(
                context = context,
                repository = repository,
                spotId = spotId,
                draftSpot = draftSpot,
                normalizedName = normalizedName,
                pendingPanelAction = pendingPanelAction,
                validationError = validationError,
                onSaved = onDraftSaved
            )
        },
        openDrag = { openDrag(spotId) },
        onDismiss = onDismiss
    )
    if (outcome == EditorRealScreenDragOutcome.BLOCKED_DISABLED) {
        Toast.makeText(context, "该呼出口当前未启用，请先在列表中启用后再实屏拖拽", Toast.LENGTH_SHORT).show()
    }
}

private fun selectExistingSubPanelForSpot(
    cur: TriggerSpotConfig,
    subPanelId: String
): TriggerSpotConfig = cur.copy(
    bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
    boundSubPanelId = subPanelId,
    initialPageId = if (cur.boundSubPanelId != subPanelId) "" else cur.initialPageId
)

private fun spotEditorSubtitle(spotId: String): String =
    if (isPrimaryTriggerSpotId(spotId)) "主入口 · 与主触发区设置双向同步" else "独立副入口 · 不覆盖主触发区参数"

@Composable
private fun TriggerSpotEditorDialog(
    spot: TriggerSpotConfig,
    globalTrigger: TriggerConfig,
    globalBall: SuspensionBallConfig,
    subPanels: List<SubPanelConfig>,
    subPanelPages: Map<String, List<Pair<String, String>>>,
    repository: MinusOneRepository,
    onOpenRealScreenDrag: ((String) -> Boolean)?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    var draftSpot by remember(spot.id) { mutableStateOf(spot) }
    var nameDraft by remember(spot.id) { mutableStateOf(spot.name) }
    var activeTab by remember(spot.id) { mutableStateOf(TriggerSpotEditorTab.GEOMETRY) }
    var pendingPanelAction by remember(spot.id) { mutableStateOf<PendingIndependentPanelAction?>(null) }
    var confirmDiscard by remember(spot.id) { mutableStateOf(false) }
    var editingGestureKey by remember(spot.id) { mutableStateOf<String?>(null) }
    val edgeSwitchMemory = remember(spot.id) { SpotEdgeSwitchMemory() }
    val normalizedName = nameDraft.trim()
    val effectiveDraft = draftSpot.copy(name = normalizedName.ifBlank { spot.name })
    val hasChanges = effectiveDraft != spot || normalizedName != spot.name || pendingPanelAction != null
    val validationError = validateTriggerSpotDraft(nameDraft, draftSpot, subPanels, pendingPanelAction)
    val canSave = validationError == null
    val updateDraft: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit = { transform ->
        val next = transform(draftSpot)
        if (next.bindingMode != TriggerSpotBindingMode.INDEPENDENT_PANEL) pendingPanelAction = null
        draftSpot = next
    }
    val requestCancel: () -> Unit = { if (hasChanges) confirmDiscard = true else onDismiss() }
    val onSaveSpot: () -> Unit = {
        saveTriggerSpotDraftWithFeedback(
            context, repository, spot.id, draftSpot, normalizedName, pendingPanelAction, validationError, onDismiss
        )
    }
    val onJumpRealScreenDrag: (() -> Unit)? = onOpenRealScreenDrag?.let { openDrag ->
        {
            launchSpotRealScreenDragFromEditor(
                context = context,
                repository = repository,
                spotId = spot.id,
                draftSpot = draftSpot,
                normalizedName = normalizedName,
                hasChanges = hasChanges,
                pendingPanelAction = pendingPanelAction,
                validationError = validationError,
                onDraftSaved = {
                    pendingPanelAction = null
                    val st = repository.state.value
                    resolveEffectiveTriggerSpots(st.triggerConfig, st.suspensionBallConfig, st.triggerSpots)
                        .firstOrNull { it.id == spot.id }
                        ?.let { saved ->
                            draftSpot = saved
                            nameDraft = saved.name
                        }
                },
                onDismiss = onDismiss,
                openDrag = openDrag
            )
        }
    }

    WorkspaceDialogFrame(
        title = "配置呼出口：${spot.name}",
        subtitle = spotEditorSubtitle(spot.id),
        onDismiss = requestCancel,
        dismissOnClickOutside = !hasChanges,
        dismissOnBackPress = true,
        scrollableContent = true,
        maxWidthDp = 520f,
        widthFraction = 0.95f,
        pinnedHeaderContent = {
            TriggerSpotEditorMiniPreview(
                spot = effectiveDraft,
                globalTrigger = globalTrigger,
                globalBall = globalBall,
                onJumpRealScreenDrag = onJumpRealScreenDrag
            )
            GmoSegmentedControl(
                options = TriggerSpotEditorTab.entries.map { GmoSegmentOption(it, it.label) },
                selected = activeTab,
                onSelect = { activeTab = it },
                colors = colors
            )
        },
        dismissButton = { TextButton(onClick = requestCancel) { Text("取消", color = colors.textSecondary) } },
        confirmButton = {
            TextButton(enabled = canSave, onClick = onSaveSpot) {
                Text("保存", color = if (canSave) colors.accentText else colors.textMuted)
            }
        }
    ) {
        TriggerSpotEditorTabContent(
            activeTab = activeTab,
            nameDraft = nameDraft,
            nameValid = normalizedName.isNotEmpty(),
            draftSpot = draftSpot,
            globalTrigger = globalTrigger,
            globalBall = globalBall,
            subPanels = subPanels,
            subPanelPages = subPanelPages,
            pendingPanelAction = pendingPanelAction,
            bindingValidationError = if (normalizedName.isNotEmpty()) validationError else null,
            edgeSwitchMemory = edgeSwitchMemory,
            onNameChange = { nameDraft = it },
            onUpdateSpot = updateDraft,
            onSelectGestureKey = { editingGestureKey = it },
            onSelectPendingPanelAction = { action ->
                pendingPanelAction = action
                draftSpot = draftSpot.copy(
                    bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
                    boundSubPanelId = "",
                    initialPageId = ""
                )
            },
            onSelectExistingSubPanel = { id ->
                pendingPanelAction = null
                draftSpot = selectExistingSubPanelForSpot(draftSpot, id)
            }
        )
    }
    TriggerSpotEditorSubDialogs(
        draftSpot = draftSpot,
        editingGestureKey = editingGestureKey,
        confirmDiscard = confirmDiscard,
        onUpdateSpot = updateDraft,
        onDismissGesture = { editingGestureKey = null },
        onDiscard = { confirmDiscard = false; onDismiss() },
        onKeepEditing = { confirmDiscard = false }
    )
}

internal fun formatSpotMiniPreviewSummary(spot: TriggerSpotConfig): Pair<String, String> {
    if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
        val xPct = (spot.ballPosXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT) * 100f).roundToInt()
        val yPct = (spot.ballPosYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT) * 100f).roundToInt()
        return "悬浮球入口" to "半径 ${spot.ballRadiusDp}dp · X $xPct% · Y $yPct%"
    }
    val safeTouchAlpha = spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
    val vis = if (spot.touchVisible) "可见 ${(safeTouchAlpha * 100f).roundToInt()}%" else "隐形热区"
    val title = "${spot.triggerWay.label} · ${spot.edge.label}"
    val line = "${spot.edge.label} · 厚${spot.touchWidthPercent}% · 长${spot.touchHeightPercent}% · 位${spot.touchOffsetPercent}% · $vis"
    return title to line
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSpotMiniPreview(
    spot: TriggerSpotConfig,
    globalTrigger: TriggerConfig,
    globalBall: SuspensionBallConfig,
    accent: Color,
    dashEffect: PathEffect
) {
    if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
        val ball = spotToSuspensionBallConfig(spot, globalBall)
        val geom = computePreviewBallGeometry(ball, size.width, size.height, 3.dp.toPx()) ?: return
        drawCircle(accent.copy(alpha = geom.alpha), geom.radius, Offset(geom.centerX, geom.centerY))
        return
    }
    val projected = spotToTriggerConfig(spot, globalTrigger)
    val barColor = resolveTriggerPreviewColor(projected.touchColorHex, Color(DEFAULT_EDGE_TRIGGER_COLOR_HEX))
    val barAlpha = projected.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
    expandEdgeSpotPositions(spot).forEach { edge ->
        val rect = computePreviewEdgeBarRect(edge, projected, size.width, size.height, mandatoryBottomGestureFraction = 0.03f)
            ?: return@forEach
        val corner = CornerRadius(minOf(rect.width, rect.height) / 2f)
        if (projected.touchVisible) {
            drawRoundRect(barColor.copy(alpha = barAlpha), Offset(rect.left, rect.top), Size(rect.width, rect.height), corner)
        } else {
            drawRoundRect(
                color = accent.copy(alpha = 0.75f),
                topLeft = Offset(rect.left, rect.top),
                size = Size(rect.width, rect.height),
                cornerRadius = corner,
                style = Stroke(width = 1.2.dp.toPx(), pathEffect = dashEffect)
            )
        }
    }
}

@Composable
private fun TriggerSpotEditorMiniPreview(
    spot: TriggerSpotConfig,
    globalTrigger: TriggerConfig,
    globalBall: SuspensionBallConfig,
    onJumpRealScreenDrag: (() -> Unit)?
) {
    val colors = GmoTheme.colors
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f) }
    val (titleLine, summaryLine) = formatSpotMiniPreviewSummary(spot)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceCard
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(58.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceWell)
                    .padding(2.dp)
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawSpotMiniPreview(spot, globalTrigger, globalBall, colors.accent, dashEffect)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = titleLine,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = summaryLine,
                    style = GmoTypography.numericValueCompact,
                    fontWeight = FontWeight.Normal,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onJumpRealScreenDrag != null) {
                SpotInlineActionChip(
                    label = "实屏拖拽",
                    bg = if (spot.enabled) colors.accentSoft else colors.surfaceControl,
                    fg = if (spot.enabled) colors.accentText else colors.textMuted,
                    onClick = onJumpRealScreenDrag
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun TriggerSpotEditorTabContent(
    activeTab: TriggerSpotEditorTab,
    nameDraft: String,
    nameValid: Boolean,
    draftSpot: TriggerSpotConfig,
    globalTrigger: TriggerConfig,
    globalBall: SuspensionBallConfig,
    subPanels: List<SubPanelConfig>,
    subPanelPages: Map<String, List<Pair<String, String>>>,
    pendingPanelAction: PendingIndependentPanelAction?,
    bindingValidationError: String?,
    edgeSwitchMemory: SpotEdgeSwitchMemory,
    onNameChange: (String) -> Unit,
    onUpdateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit,
    onSelectGestureKey: (String) -> Unit,
    onSelectPendingPanelAction: (PendingIndependentPanelAction) -> Unit,
    onSelectExistingSubPanel: (String) -> Unit
) {
    when (activeTab) {
        TriggerSpotEditorTab.GEOMETRY -> {
            TriggerSpotNameField(nameDraft = nameDraft, nameValid = nameValid, onNameChange = onNameChange)
            if (draftSpot.spotType == TriggerSpotType.EDGE_BAR) {
                SpotEdgeAndWaySection(draftSpot, edgeSwitchMemory, onUpdateSpot)
                SpotEdgeGeometryAndVisualSection(draftSpot, onUpdateSpot)
            } else {
                SpotBallGeometryAndVisualSection(draftSpot, onUpdateSpot)
            }
        }
        TriggerSpotEditorTab.GESTURE -> {
            if (draftSpot.spotType == TriggerSpotType.EDGE_BAR) {
                SpotEdgeSensitivityAndHapticsSection(draftSpot, globalTrigger, onUpdateSpot)
                if (draftSpot.triggerWay != TriggerWay.SIDE_PULLDOWN) {
                    SpotGestureActionsSection(draftSpot, globalBall, onSelectGestureKey)
                }
            } else {
                SpotBallInteractionAndHapticsSection(draftSpot, globalTrigger, globalBall, onUpdateSpot)
                SpotGestureActionsSection(draftSpot, globalBall, onSelectGestureKey)
            }
        }
        TriggerSpotEditorTab.BINDING -> {
            SpotAnchorAndLandscapeSection(draftSpot, onUpdateSpot)
            SpotBindingSection(
                spot = draftSpot,
                subPanels = subPanels,
                subPanelPages = subPanelPages,
                pendingPanelAction = pendingPanelAction,
                bindingValidationError = bindingValidationError,
                onSelectPendingPanelAction = onSelectPendingPanelAction,
                onSelectExistingSubPanel = onSelectExistingSubPanel,
                updateSpot = onUpdateSpot
            )
        }
    }
}

@Composable
private fun TriggerSpotEditorSubDialogs(
    draftSpot: TriggerSpotConfig,
    editingGestureKey: String?,
    confirmDiscard: Boolean,
    onUpdateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit,
    onDismissGesture: () -> Unit,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit
) {
    editingGestureKey?.let { key ->
        GestureActionChoiceDialog(
            title = "配置呼出口动作",
            currentAction = readSpotGesture(draftSpot, key),
            onSelect = { action ->
                onUpdateSpot { writeSpotGesture(it, key, action) }
                onDismissGesture()
            },
            onDismiss = onDismissGesture
        )
    }
    if (confirmDiscard) {
        WorkspaceUnsavedChangesDialog(
            title = "放弃呼出口修改？",
            message = "当前呼出口的更改尚未保存，关闭后将丢弃这些修改。",
            onDiscard = onDiscard,
            onKeepEditing = onKeepEditing
        )
    }
}

@NonRestartableComposable
@Composable
private fun TriggerSpotNameField(
    nameDraft: String,
    nameValid: Boolean,
    onNameChange: (String) -> Unit
) {
    val colors = GmoTheme.colors
    com.example.globalminusone.ui.shared.GmoTextField(
        value = nameDraft,
        onValueChange = onNameChange,
        label = { Text("入口名称") },
        supportingText = if (!nameValid) ({ Text("入口名称不能为空", color = colors.destructive) }) else null,
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
}

internal fun applySpotWaySelection(
    cur: TriggerSpotConfig,
    way: TriggerWay,
    edgeSwitchMemory: SpotEdgeSwitchMemory
): TriggerSpotConfig {
    val validSidePullEdge = cur.edge in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    val edgeAdjusted = if (way == TriggerWay.SIDE_PULLDOWN && !validSidePullEdge) {
        edgeSwitchMemory.applyEdgeSelection(cur, TriggerPosition.LEFT)
    } else {
        cur
    }
    return edgeAdjusted.copy(triggerWay = way)
}

@NonRestartableComposable
@Composable
private fun SpotEdgeAndWaySection(
    spot: TriggerSpotConfig,
    edgeSwitchMemory: SpotEdgeSwitchMemory,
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
            onSelect = { idx -> updateSpot { cur -> edgeSwitchMemory.applyEdgeSelection(cur, edges[idx]) } }
        )
        Text("触发手势", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = ways.map { GmoSegmentOption(it, it.label) },
            selected = spot.triggerWay,
            onSelect = { way -> updateSpot { cur -> applySpotWaySelection(cur, way, edgeSwitchMemory) } },
            colors = colors
        )
    }
}

@NonRestartableComposable
@Composable
private fun SpotEdgeGeometryAndVisualSection(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    val isHoriz = spot.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (spot.edge == TriggerPosition.TOP || spot.edge == TriggerPosition.BOTTOM)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
            SpotSidePullDistanceSlider(spot.sidePullHorizontalOffsetDp, updateSpot)
        }
        WorkspaceSwitchRow(
            title = "显示触发指示条",
            checked = spot.touchVisible,
            onCheckedChange = { v -> updateSpot { it.copy(touchVisible = v) } },
            subtitle = if (spot.touchVisible) {
                "边缘显示视觉指示条（关闭后变为隐形热区，不影响入口启用）"
            } else {
                "当前为隐形热区：入口仍保持启用，仅隐藏边缘指示条"
            }
        )
        if (spot.touchVisible) {
            val safeAlpha = spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
            WorkspaceSliderRow(
                title = "透明度",
                value = safeAlpha,
                range = MIN_TOUCH_ALPHA..MAX_TOUCH_ALPHA,
                valueText = "${(safeAlpha * 100).toInt()}%",
                onValueChange = { a -> updateSpot { it.copy(touchAlpha = a) } },
                valueTextFormatter = { "${(it * 100).toInt()}%" }
            )
            WorkspaceColorSwatchStrip(
                title = "触发条高亮色",
                choices = TRIGGER_HIGHLIGHT_COLOR_CHOICES,
                selectedHex = spot.touchColorHex,
                enabled = true,
                onSelect = { hex -> updateSpot { it.copy(touchColorHex = hex) } }
            )
        } else {
            Text(
                "当前为隐形热区（入口仍启用，开启「显示触发指示条」后可调透明度与高亮色）",
                fontSize = 11.sp,
                color = colors.textMuted
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SpotEdgeSensitivityAndHapticsSection(
    spot: TriggerSpotConfig,
    globalTrigger: TriggerConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (spot.triggerWay == TriggerWay.SECOND_SLIDE) {
            SpotSecondSlideTimeoutSlider(spot.secondSlideTimeoutMs, globalTrigger.secondSlideTimeoutMs, updateSpot)
        }
        SpotMinSwipeDistanceSlider(spot.minimumSwipeDistanceDp, globalTrigger.minimumSwipeDistanceDp, updateSpot)
        SpotHapticControls(spot, globalTrigger.vibrate, globalTrigger.useSystemVibrate, updateSpot)
    }
}

@NonRestartableComposable
@Composable
private fun SpotSidePullDistanceSlider(
    dpVal: Int,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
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

@NonRestartableComposable
@Composable
private fun SpotSecondSlideTimeoutSlider(
    spotTimeoutMs: Int?,
    globalTimeoutMs: Int,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val effTimeout = (spotTimeoutMs ?: globalTimeoutMs).coerceIn(MIN_SECOND_SLIDE_TIMEOUT_MS, MAX_SECOND_SLIDE_TIMEOUT_MS)
    WorkspaceSliderRow(
        title = "二次滑出时间窗",
        value = effTimeout.toFloat(),
        range = MIN_SECOND_SLIDE_TIMEOUT_MS.toFloat()..MAX_SECOND_SLIDE_TIMEOUT_MS.toFloat(),
        valueText = if (spotTimeoutMs == null) "跟随全局 (${effTimeout}ms)" else "${effTimeout}ms",
        onValueChange = { ms ->
            updateSpot { it.copy(secondSlideTimeoutMs = ms.roundToInt().coerceIn(MIN_SECOND_SLIDE_TIMEOUT_MS, MAX_SECOND_SLIDE_TIMEOUT_MS)) }
        },
        onReset = if (spotTimeoutMs != null) ({ updateSpot { it.copy(secondSlideTimeoutMs = null) } }) else null,
        valueTextFormatter = { "${it.roundToInt()}ms" }
    )
}

@NonRestartableComposable
@Composable
private fun SpotMinSwipeDistanceSlider(
    spotMinSwipeDp: Int?,
    globalMinSwipeDp: Int,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val effectiveMinSwipe = (spotMinSwipeDp ?: globalMinSwipeDp).coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)
    WorkspaceSliderRow(
        title = "最小触发距离",
        value = effectiveMinSwipe.toFloat(),
        range = MIN_TRIGGER_SWIPE_DP.toFloat()..MAX_TRIGGER_SWIPE_DP.toFloat(),
        valueText = if (spotMinSwipeDp == null) "跟随全局 (${effectiveMinSwipe}dp)" else "${effectiveMinSwipe}dp",
        onValueChange = { d -> updateSpot { it.copy(minimumSwipeDistanceDp = d.roundToInt().coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)) } },
        onReset = if (spotMinSwipeDp != null) ({ updateSpot { it.copy(minimumSwipeDistanceDp = null) } }) else null,
        valueTextFormatter = { "${it.roundToInt()}dp" }
    )
}

@NonRestartableComposable
@Composable
private fun SpotHapticControls(
    spot: TriggerSpotConfig,
    globalVibrate: Boolean,
    globalSystemVibrate: Boolean,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    val effectiveVibrate = spot.vibrate ?: globalVibrate
    val effectiveSysVibrate = spot.useSystemVibrate ?: globalSystemVibrate
    val hasCustomHaptic = spot.vibrate != null || spot.useSystemVibrate != null
    WorkspaceSwitchRow("触发震动", effectiveVibrate, { v -> updateSpot { it.copy(vibrate = v) } })
    WorkspaceSwitchRow(
        title = "使用系统震动",
        checked = effectiveSysVibrate,
        onCheckedChange = { v -> updateSpot { it.copy(useSystemVibrate = v) } },
        subtitle = if (effectiveVibrate) "兼容差异时按需开启" else "请先开启上方「触发震动」",
        enabled = effectiveVibrate
    )
    if (hasCustomHaptic) {
        TextButton(
            onClick = { updateSpot { it.copy(vibrate = null, useSystemVibrate = null) } }
        ) {
            Text("恢复触感跟随全局", fontSize = 11.5.sp, color = colors.accentText)
        }
    }
}

@NonRestartableComposable
@Composable
private fun SpotBallGeometryAndVisualSection(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val safeRadius = spot.ballRadiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)
    val safeAlpha = spot.ballAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
    val safePosX = spot.ballPosXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT)
    val safePosY = spot.ballPosYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WorkspaceSliderRow(
            title = "悬浮球半径",
            value = safeRadius.toFloat(),
            range = MIN_BALL_RADIUS_DP.toFloat()..MAX_BALL_RADIUS_DP.toFloat(),
            valueText = "$safeRadius dp",
            onValueChange = { r -> updateSpot { it.copy(ballRadiusDp = r.roundToInt().coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)) } },
            valueTextFormatter = { "${it.roundToInt()} dp" }
        )
        WorkspaceSliderRow(
            title = "悬浮球透明度",
            value = safeAlpha,
            range = MIN_BALL_ALPHA..MAX_BALL_ALPHA,
            valueText = "${(safeAlpha * 100).roundToInt()}%",
            onValueChange = { a -> updateSpot { it.copy(ballAlpha = a.coerceIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA)) } },
            valueTextFormatter = { "${(it * 100).roundToInt()}%" }
        )
        WorkspaceSliderRow(
            title = "横向位置 X",
            value = safePosX * 100f,
            range = 0f..100f,
            valueText = "${(safePosX * 100f).roundToInt()}%",
            onValueChange = { pct -> updateSpot { it.copy(ballPosXPercent = (pct / 100f).coerceIn(0f, 1f)) } },
            valueTextFormatter = { "${it.roundToInt()}%" }
        )
        WorkspaceSliderRow(
            title = "纵向位置 Y",
            value = safePosY * 100f,
            range = 0f..100f,
            valueText = "${(safePosY * 100f).roundToInt()}%",
            onValueChange = { pct -> updateSpot { it.copy(ballPosYPercent = (pct / 100f).coerceIn(0f, 1f)) } },
            valueTextFormatter = { "${it.roundToInt()}%" }
        )
        WorkspaceSwitchRow("自动贴边吸附", spot.ballAutoSnap, { v -> updateSpot { it.copy(ballAutoSnap = v) } })
        WorkspaceSwitchRow("呼吸动效", spot.ballBreatheMode, { v -> updateSpot { it.copy(ballBreatheMode = v) } })
    }
}

@NonRestartableComposable
@Composable
private fun SpotBallInteractionAndHapticsSection(
    spot: TriggerSpotConfig,
    globalTrigger: TriggerConfig,
    globalBall: SuspensionBallConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    val effectiveMinSwipe = (spot.minimumSwipeDistanceDp ?: globalTrigger.minimumSwipeDistanceDp)
        .coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)
    val effectiveMode = spot.ballInteractionMode ?: globalBall.interactionMode
    val effectiveLocked = spot.ballPositionLocked ?: globalBall.positionLocked
    val modeChoices: List<GmoSegmentOption<SuspensionBallInteractionMode?>> = listOf(
        GmoSegmentOption(null, "跟随全局"),
        GmoSegmentOption(SuspensionBallInteractionMode.SIMPLE_TAP, SuspensionBallInteractionMode.SIMPLE_TAP.label),
        GmoSegmentOption(SuspensionBallInteractionMode.CUSTOM_GESTURES, SuspensionBallInteractionMode.CUSTOM_GESTURES.label)
    )
    val lockChoices: List<GmoSegmentOption<Boolean?>> = listOf(
        GmoSegmentOption(null, "跟随全局"),
        GmoSegmentOption(false, "允许拖动"),
        GmoSegmentOption(true, "锁定位置")
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("交互模式（当前：${effectiveMode.label}）", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = modeChoices,
            selected = spot.ballInteractionMode,
            onSelect = { mode -> updateSpot { it.copy(ballInteractionMode = mode) } },
            colors = colors
        )
        Text("位置锁定（当前：${if (effectiveLocked) "已锁定" else "可拖动"}）", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        GmoSegmentedControl(
            options = lockChoices,
            selected = spot.ballPositionLocked,
            onSelect = { locked -> updateSpot { it.copy(ballPositionLocked = locked) } },
            colors = colors
        )
        if (effectiveMode == SuspensionBallInteractionMode.CUSTOM_GESTURES) {
            WorkspaceSliderRow(
                title = "最小滑动距离",
                value = effectiveMinSwipe.toFloat(),
                range = MIN_TRIGGER_SWIPE_DP.toFloat()..MAX_TRIGGER_SWIPE_DP.toFloat(),
                valueText = if (spot.minimumSwipeDistanceDp == null) "跟随全局 (${effectiveMinSwipe}dp)" else "${effectiveMinSwipe}dp",
                onValueChange = { d -> updateSpot { it.copy(minimumSwipeDistanceDp = d.roundToInt().coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)) } },
                onReset = if (spot.minimumSwipeDistanceDp != null) ({ updateSpot { it.copy(minimumSwipeDistanceDp = null) } }) else null,
                valueTextFormatter = { "${it.roundToInt()}dp" }
            )
        }
        SpotHapticControls(spot, globalBall.vibrate, globalBall.useSystemVibrate, updateSpot)
    }
}

@NonRestartableComposable
@Composable
private fun SpotGestureActionsSection(
    spot: TriggerSpotConfig,
    globalBall: SuspensionBallConfig,
    onSelectKey: (String) -> Unit
) {
    val colors = GmoTheme.colors
    val isBall = spot.spotType == TriggerSpotType.FLOATING_BALL
    val effectiveBallMode = spot.ballInteractionMode ?: globalBall.interactionMode
    val effectiveBallLocked = spot.ballPositionLocked ?: globalBall.positionLocked
    val entries = if (isBall && effectiveBallMode == SuspensionBallInteractionMode.SIMPLE_TAP) {
        listOf(Triple("single", "单击", spot.singleTapAction.label))
    } else {
        buildList {
            add(Triple("single", "单击", spot.singleTapAction.label))
            add(Triple("double", "双击", spot.doubleTapAction.label))
            if (!isBall || effectiveBallLocked) {
                add(Triple("long", "长按", spot.longPressAction.label))
            }
            add(Triple("up", "上滑", spot.swipeUpAction.label))
            add(Triple("down", "下滑", spot.swipeDownAction.label))
            add(Triple("left", "左滑", spot.swipeLeftAction.label))
            add(Triple("right", "右滑", spot.swipeRightAction.label))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("手势动作映射", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        if (isBall && effectiveBallMode == SuspensionBallInteractionMode.SIMPLE_TAP) {
            Text(
                "当前为「极简防误触」模式，仅响应单击；切为「自定义手势」后可配置双击与四向滑动",
                fontSize = 11.sp,
                color = colors.textMuted
            )
        } else if (isBall && !effectiveBallLocked) {
            Text(
                "未锁定位置时长按用于拖动；切为「锁定位置」后可绑定长按动作",
                fontSize = 11.sp,
                color = colors.textMuted
            )
        }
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

@Composable
private fun SpotBindingSection(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    subPanelPages: Map<String, List<Pair<String, String>>>,
    pendingPanelAction: PendingIndependentPanelAction?,
    bindingValidationError: String?,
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
        if (spot.bindingMode == TriggerSpotBindingMode.MAIN_WITH_OVERRIDE) {
            SpotGeometryOverrideEditor(spot = spot, updateSpot = updateSpot)
        }
        if (spot.bindingMode == TriggerSpotBindingMode.INDEPENDENT_PANEL) {
            SpotIndependentPanelEditor(
                spot = spot,
                subPanels = subPanels,
                subPanelPages = subPanelPages,
                pendingPanelAction = pendingPanelAction,
                bindingValidationError = bindingValidationError,
                onSelectPendingPanelAction = onSelectPendingPanelAction,
                onSelectExistingSubPanel = onSelectExistingSubPanel,
                updateSpot = updateSpot
            )
        }
    }
}

@Composable
private fun SpotGeometryOverrideEditor(
    spot: TriggerSpotConfig,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
    var orientation by remember(spot.id) { mutableStateOf(TriggerSpotGeometryOrientation.PORTRAIT) }
    val isLandscape = orientation == TriggerSpotGeometryOrientation.LANDSCAPE
    val currentOverride = if (isLandscape) spot.landscapeGeometryOverride else spot.geometryOverride
    val geom = (currentOverride ?: PanelGeometryOverride()).normalized()
    val applyGeom: (PanelGeometryOverride) -> Unit = { next ->
        val clean = next.normalized()
        updateSpot {
            if (isLandscape) it.copy(landscapeGeometryOverride = clean)
            else it.copy(geometryOverride = clean)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SpotGeometryOrientationBar(
            orientation = orientation,
            hasOverride = currentOverride != null,
            onSelectOrientation = { orientation = it },
            onResetOverride = {
                updateSpot {
                    if (isLandscape) it.copy(landscapeGeometryOverride = null)
                    else it.copy(geometryOverride = null)
                }
            }
        )
        Text(
            if (isLandscape && currentOverride == null) {
                "当前横屏未设独立覆盖（拖动下方任一滑块即可为横屏单独定制尺寸）"
            } else {
                "从此入口唤出主面板时应用以下独立尺寸与位置（也可呼出后在编辑态拖拽边框微调）"
            },
            fontSize = 11.sp,
            color = colors.textSecondary
        )
        SpotGeometryOverrideSliders(geom = geom, onApply = applyGeom)
    }
}

@NonRestartableComposable
@Composable
private fun SpotGeometryOrientationBar(
    orientation: TriggerSpotGeometryOrientation,
    hasOverride: Boolean,
    onSelectOrientation: (TriggerSpotGeometryOrientation) -> Unit,
    onResetOverride: () -> Unit
) {
    val colors = GmoTheme.colors
    val isLandscape = orientation == TriggerSpotGeometryOrientation.LANDSCAPE
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.weight(1f)) {
            GmoSegmentedControl(
                options = TriggerSpotGeometryOrientation.entries.map { GmoSegmentOption(it, it.label) },
                selected = orientation,
                onSelect = onSelectOrientation,
                colors = colors
            )
        }
        if (hasOverride) {
            SpotInlineActionChip(
                label = if (isLandscape) "清除横屏" else "重置默认",
                bg = colors.surfaceControl,
                fg = colors.accentText,
                onClick = onResetOverride
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SpotGeometryOverrideSliders(
    geom: PanelGeometryOverride,
    onApply: (PanelGeometryOverride) -> Unit
) {
    WorkspaceSliderRow(
        title = "独立面板宽度",
        value = geom.panelWidthPercent.toFloat(),
        range = PANEL_WIDTH_PERCENT_MIN.toFloat()..PANEL_WIDTH_PERCENT_MAX.toFloat(),
        valueText = "${geom.panelWidthPercent}%",
        onValueChange = { v -> onApply(geom.copy(panelWidthPercent = v.roundToInt())) },
        valueTextFormatter = { "${it.roundToInt()}%" }
    )
    WorkspaceSliderRow(
        title = "独立面板高度",
        value = geom.panelHeightPercent.toFloat(),
        range = PANEL_HEIGHT_PERCENT_MIN.toFloat()..PANEL_HEIGHT_PERCENT_MAX.toFloat(),
        valueText = "${geom.panelHeightPercent}%",
        onValueChange = { v -> onApply(geom.copy(panelHeightPercent = v.roundToInt())) },
        valueTextFormatter = { "${it.roundToInt()}%" }
    )
    WorkspaceSliderRow(
        title = "独立横向偏移",
        value = geom.panelHorizontalOffsetPercent.toFloat(),
        range = PANEL_HORIZONTAL_OFFSET_PERCENT_MIN.toFloat()..PANEL_HORIZONTAL_OFFSET_PERCENT_MAX.toFloat(),
        valueText = "${geom.panelHorizontalOffsetPercent}%",
        onValueChange = { v -> onApply(geom.copy(panelHorizontalOffsetPercent = v.roundToInt())) },
        valueTextFormatter = { "${it.roundToInt()}%" }
    )
    WorkspaceSliderRow(
        title = "独立纵向位置",
        value = geom.panelVerticalPositionPercent.toFloat(),
        range = PANEL_VERTICAL_POSITION_PERCENT_MIN.toFloat()..PANEL_VERTICAL_POSITION_PERCENT_MAX.toFloat(),
        valueText = "${geom.panelVerticalPositionPercent}%",
        onValueChange = { v -> onApply(geom.copy(panelVerticalPositionPercent = v.roundToInt())) },
        valueTextFormatter = { "${it.roundToInt()}%" }
    )
}

@Composable
private fun SpotIndependentPanelEditor(
    spot: TriggerSpotConfig,
    subPanels: List<SubPanelConfig>,
    subPanelPages: Map<String, List<Pair<String, String>>>,
    pendingPanelAction: PendingIndependentPanelAction?,
    bindingValidationError: String?,
    onSelectPendingPanelAction: (PendingIndependentPanelAction) -> Unit,
    onSelectExistingSubPanel: (String) -> Unit,
    updateSpot: ((TriggerSpotConfig) -> TriggerSpotConfig) -> Unit
) {
    val colors = GmoTheme.colors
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
    val ownedPages = if (pendingPanelAction == null && spot.boundSubPanelId.isNotBlank()) {
        subPanelPages[spot.boundSubPanelId].orEmpty()
    } else {
        emptyList()
    }
    if (ownedPages.isNotEmpty()) {
        Text("默认打开页", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textSecondary)
        val pageChips = buildList {
            add(GmoPresetChipItem("", "跟随面板设置"))
            ownedPages.forEach { (id, name) -> add(GmoPresetChipItem(id, name.ifBlank { "未命名页" })) }
        }
        val selectedPageId = spot.initialPageId.takeIf { id -> id.isNotBlank() && ownedPages.any { it.first == id } }.orEmpty()
        GmoHorizontalPresetRail(
            items = pageChips,
            selected = selectedPageId,
            onSelect = { pageId -> updateSpot { it.copy(initialPageId = pageId) } },
            colors = colors
        )
    }
    bindingValidationError?.let { err ->
        Text(err, fontSize = 11.sp, color = colors.destructive, fontWeight = FontWeight.Medium)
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
