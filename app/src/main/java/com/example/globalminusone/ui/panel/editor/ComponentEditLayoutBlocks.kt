package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MAX_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.MIN_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.policy.containerCompactTargetMetrics
import com.example.globalminusone.data.policy.containerGridSpanWidth
import com.example.globalminusone.data.policy.derivePageGridMetrics
import com.example.globalminusone.data.policy.isContainerGridIconItem
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.container.LocalContainerPresentation

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
internal fun GridSpanEditorBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveState: GlobalMinusOneState,
    activePage: PageConfig?,
    parentContainer: ComponentItem?,
    inGridContainer: Boolean,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    syncLive: () -> Boolean
) {
    val maxColsHint = if (inGridContainer) {
        parentContainer!!.containerColumns.coerceIn(1, 8)
    } else {
        derivePageGridMetrics(
            availableWidthDp = repository.estimatedPageGridWidthDp(),
            itemSizeDp = activePage?.gridItemSizeDp ?: 58,
            itemGapDp = activePage?.gridItemGapDp ?: 8,
            columnCount = activePage?.gridColumnCount ?: 0,
            iconSizeDp = activePage?.gridIconSizeDp ?: 0
        ).columns
    }
    val applySpan: (Int, Int) -> Unit = { sx, sy ->
        draft.gridSpanX = sx
        draft.gridSpanY = sy
        if (sy > 0) draft.autoHeight = false
        if (inGridContainer && sx > 0 && !isContainerGridIconItem(item)) {
            val hostCols = liveState.advancedConfig.gridColumns.coerceIn(8, 64)
            val effCols = if (sx >= GRID_SPAN_FULL_ROW) maxColsHint else sx
            draft.w = containerGridSpanWidth(effCols, maxColsHint, hostCols, parentContainer!!.containerItemGapDp)
        }
        syncLive()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = if (inGridContainer) "容器内占格（最多 ${maxColsHint} 列）" else "网格占格（最多 ${maxColsHint} 列）",
            color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold
        )
        GridSpanPresetRow(draft.gridSpanX, draft.gridSpanY, palette.accent, modalTrack, modalTextPrimary, applySpan)
        GridSpanSteppersRow(item, draft, inGridContainer, parentContainer, maxColsHint, repository, syncLive)
    }
}

@NonRestartableComposable @Composable
private fun GridSpanPresetRow(
    currentX: Int,
    currentY: Int,
    accent: Color,
    track: Color,
    textPrimary: Color,
    onSelect: (Int, Int) -> Unit
) {
    val presets = listOf(
        Triple("默认", 0, 0), Triple("1×1", 1, 1), Triple("2×1", 2, 1),
        Triple("2×2", 2, 2), Triple("整行×1", GRID_SPAN_FULL_ROW, 1), Triple("整行×2", GRID_SPAN_FULL_ROW, 2)
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        presets.forEach { (presetLabel, sx, sy) ->
            val active = currentX == sx && currentY == sy
            Surface(onClick = { onSelect(sx, sy) }, shape = RoundedCornerShape(8.dp), color = if (active) accent else track) {
                Text(
                    presetLabel, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Color.White else textPrimary, maxLines = 1
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun GridSpanSteppersRow(
    item: ComponentItem,
    draft: ComponentEditDraft,
    inGridContainer: Boolean,
    parentContainer: ComponentItem?,
    maxColsHint: Int,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val displaySpanX = if (draft.gridSpanX >= GRID_SPAN_FULL_ROW) maxColsHint else draft.gridSpanX
        NumberStepper(
            label = "占格列 (0默认)", value = displaySpanX, minimum = 0, maximum = 12,
            onValueChange = { v ->
                val clamped = v.coerceIn(0, 12)
                draft.gridSpanX = clamped
                if (inGridContainer && clamped > 0 && !isContainerGridIconItem(item)) {
                    val hostCols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                    draft.w = containerGridSpanWidth(clamped, maxColsHint, hostCols, parentContainer!!.containerItemGapDp)
                }
                syncLive()
            },
            modifier = Modifier.weight(1f)
        )
        NumberStepper(
            label = "占格行 (0默认)", value = draft.gridSpanY, minimum = 0, maximum = 12,
            onValueChange = { v ->
                draft.gridSpanY = v.coerceIn(0, 12)
                if (draft.gridSpanY > 0) draft.autoHeight = false
                syncLive()
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
internal fun FreeCardBoundsEditorBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveState: GlobalMinusOneState,
    activePage: PageConfig?,
    parentContainer: ComponentItem?,
    inGridContainer: Boolean,
    freeGeometry: Boolean,
    repository: MinusOneRepository,
    palette: PanelPalette,
    syncLive: () -> Boolean
) {
    val isTopLevelLinear = parentContainer == null && activePage?.layoutType == PageLayoutType.LINEAR
    val maxCols = liveState.advancedConfig.gridColumns.coerceIn(8, 64)
    val showXy = freeGeometry && (parentContainer != null || activePage?.layoutType == PageLayoutType.FREE)
    val xOffset = if (isTopLevelLinear) 0 else draft.x
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showXy) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberStepper(
                    label = "X坐标", value = draft.x, maximum = (maxCols - draft.w).coerceAtLeast(0),
                    onValueChange = {
                        val cols = repository.state.value.advancedConfig.gridColumns
                        draft.x = it.coerceIn(0, (cols - draft.w).coerceAtLeast(0)); syncLive()
                    },
                    modifier = Modifier.weight(1f)
                )
                NumberStepper("Y坐标", draft.y, { draft.y = it.coerceAtLeast(0); syncLive() }, Modifier.weight(1f))
            }
        }
        if (freeGeometry) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberStepper(
                    label = "W (宽)", value = draft.w, minimum = 1, maximum = (maxCols - xOffset).coerceAtLeast(1),
                    onValueChange = {
                        val cols = repository.state.value.advancedConfig.gridColumns
                        val limit = (cols - if (isTopLevelLinear) 0 else draft.x).coerceAtLeast(1)
                        draft.w = it.coerceIn(1, limit); syncLive()
                    },
                    modifier = Modifier.weight(1f)
                )
                NumberStepper(
                    label = "H (高)", value = draft.h, minimum = 1, maximum = 120,
                    onValueChange = { draft.h = it.coerceIn(1, 120); draft.autoHeight = false; syncLive() },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (inGridContainer && !isContainerGridIconItem(item)) {
            ContainerGridFineSizeRow(draft, maxCols, repository, palette.accent, syncLive)
        }
    }
}

@NonRestartableComposable @Composable
private fun ContainerGridFineSizeRow(
    draft: ComponentEditDraft,
    maxCols: Int,
    repository: MinusOneRepository,
    accent: Color,
    syncLive: () -> Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("精细宽高微调 (清除对应跨格设置)", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = "W (宽)", value = draft.w, minimum = 1, maximum = maxCols,
                onValueChange = { v ->
                    val cols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                    draft.w = v.coerceIn(1, cols); draft.gridSpanX = 0; syncLive()
                },
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "H (高)", value = draft.h, minimum = 1, maximum = 120,
                onValueChange = { v ->
                    draft.h = v.coerceIn(1, 120); draft.gridSpanY = 0; draft.autoHeight = false; syncLive()
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
internal fun ContainerGridLayoutBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveState: GlobalMinusOneState,
    resolvedPageIndex: Int,
    liveChildren: List<ComponentItem>,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTextSecondary: Color,
    syncLive: () -> Boolean
) {
    val compactDensity = LocalDensity.current
    val compactPresentation = LocalContainerPresentation.current
    val fallbackWidthDp = LocalConfiguration.current.screenWidthDp.toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GridDimensionControls(
            draft.containerColumns, draft.iconSize, draft.itemGap,
            onColumns = { draft.containerColumns = it; syncLive() },
            onIconSize = { draft.iconSize = it; draft.itemSize = 0; syncLive() },
            onGap = { draft.itemGap = it; syncLive() },
            maxColumns = 8, allowAutoColumns = false,
            rowGapDp = draft.rowGap.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP),
            onRowGap = { draft.rowGap = it; draft.itemSize = 0; syncLive() }
        )
        Surface(
            onClick = {
                val liveContainer = liveChildren.findComponent(item.id) ?: item
                val availableWidthDp = compactPresentation?.panelBounds?.let { bounds ->
                    with(compactDensity) { (bounds.right - bounds.left).toDp().value }
                } ?: fallbackWidthDp
                val metrics = containerCompactTargetMetrics(
                    item = liveContainer.copy(containerColumns = draft.containerColumns.coerceIn(1, 8)),
                    availableWidthDp = availableWidthDp, editingInside = true,
                    gridColumns = liveState.advancedConfig.gridColumns,
                    configuredHeightUnitDp = liveState.advancedConfig.heightUnitDp
                )
                repository.compactContainerGridPlacements(
                    pageIndex = resolvedPageIndex, containerId = item.id,
                    widthDp = metrics.widthDp, stepYDp = metrics.stepYDp, iconColumns = metrics.columns
                )
            },
            shape = RoundedCornerShape(9.dp), color = palette.accent.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Rounded.GridView, null, tint = palette.accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("紧凑对齐子卡片", color = palette.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        ContainerSpacingCard(draft, palette.accent, modalTextSecondary, syncLive)
    }
}

@NonRestartableComposable @Composable
private fun ContainerSpacingCard(
    draft: ComponentEditDraft,
    accent: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean
) {
    PropertySectionCard(title = "图标与文字留白") {
        if (draft.itemSize > 0) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("旧版固定格 ${draft.itemSize}dp 仍生效", color = modalTextSecondary, fontSize = 11.sp)
                Surface(
                    onClick = { draft.itemSize = 0; syncLive() },
                    shape = RoundedCornerShape(7.dp),
                    color = accent.copy(alpha = 0.12f)
                ) {
                    Text(
                        "按内容自动", color = accent, fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                "上下内边距", draft.itemPaddingVertical, { draft.itemPaddingVertical = it; syncLive() },
                minimum = 0, maximum = 48, modifier = Modifier.weight(1f)
            )
            NumberStepper(
                "图文间隔", draft.iconLabelGap, { draft.iconLabelGap = it; syncLive() },
                minimum = MIN_ICON_LABEL_GAP_DP, maximum = MAX_ICON_LABEL_GAP_DP, modifier = Modifier.weight(1f)
            )
        }
    }
}

@NonRestartableComposable @Composable
internal fun ContainerFolderWindowCard(
    item: ComponentItem,
    draft: ComponentEditDraft,
    modalTrack: Color,
    modalTextPrimary: Color,
    syncLive: () -> Boolean
) {
    if (item.type != ComponentType.FOLDER) return
    val presets = listOf(
        "宽自动" to { draft.popupWidth = 0 },
        "极简104dp" to { draft.popupWidth = 104 },
        "高自动" to { draft.popupHeight = 0 }
    )
    PropertySectionCard(title = "文件夹窗口尺寸（0 为自动适应）") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (lbl, act) ->
                Surface(
                    onClick = { act(); syncLive() },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp), color = modalTrack
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 6.dp)) {
                        Text(lbl, color = modalTextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper("窗口宽 (dp)", draft.popupWidth, { draft.popupWidth = it; syncLive() },
                minimum = 0, maximum = 1200, modifier = Modifier.weight(1f))
            NumberStepper("窗口高 (dp)", draft.popupHeight, { draft.popupHeight = it; syncLive() },
                minimum = 0, maximum = 1200, modifier = Modifier.weight(1f))
        }
    }
}

@NonRestartableComposable @Composable
internal fun ContainerLayoutModeCard(
    current: ContainerLayoutType,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    onSelect: (ContainerLayoutType) -> Unit
) {
    PropertySectionCard(title = "排列模式") {
        Surface(shape = RoundedCornerShape(10.dp), color = modalTrack, modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(ContainerLayoutType.GRID to "自动排列", ContainerLayoutType.FREE to "自由摆放").forEach { (mode, label) ->
                    ContainerLayoutModeChip(label, current == mode, accent, modalTextPrimary, { onSelect(mode) }, Modifier.weight(1f))
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun ContainerLayoutModeChip(
    label: String,
    selected: Boolean,
    accent: Color,
    textPrimary: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) accent else Color.Transparent
    val fg = if (selected) Color.White else textPrimary
    val weight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(8.dp), color = bg) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp).padding(end = 3.dp))
            }
            Text(label, color = fg, fontSize = 12.sp, fontWeight = weight, maxLines = 1)
        }
    }
}
