package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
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
import com.example.globalminusone.data.state.PanelComponentEditSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.container.LocalContainerPresentation
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.clickableWithHint

internal fun commitComponentLayoutEdit(
    draft: ComponentEditDraft,
    syncLive: () -> Boolean,
    mutate: ComponentEditDraft.() -> Unit
): Boolean {
    val snapshot = draft.captureSnapshot()
    draft.mutate()
    if (syncLive()) return true
    draft.restoreSnapshot(snapshot)
    return false
}

@NonRestartableComposable
@Composable
internal fun GridSpanEditorBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveSlice: PanelComponentEditSlice,
    activePage: PageConfig?,
    parentContainer: ComponentItem?,
    inGridContainer: Boolean,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    val maxColsHint = if (inGridContainer && parentContainer != null) {
        parentContainer.containerColumns.coerceIn(1, 8)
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
        commitComponentLayoutEdit(draft, syncLive) {
            gridSpanX = sx
            gridSpanY = sy
            if (sy > 0) autoHeight = false
            if (inGridContainer && parentContainer != null && sx > 0 && !isContainerGridIconItem(item)) {
                val hostCols = liveSlice.gridColumns.coerceIn(8, 64)
                val effCols = if (sx >= GRID_SPAN_FULL_ROW) maxColsHint else sx
                w = containerGridSpanWidth(effCols, maxColsHint, hostCols, parentContainer.containerItemGapDp)
            }
        }
    }
    val caption = if (inGridContainer) "容器内占格（最多 ${maxColsHint} 列）" else "网格占格（最多 ${maxColsHint} 列）"
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = caption)
        GmoSectionCard {
            GridSpanPresetRow(draft.gridSpanX, draft.gridSpanY, applySpan)
            GridSpanSteppersRow(item, draft, inGridContainer, parentContainer, maxColsHint, repository, syncLive)
        }
    }
}

@NonRestartableComposable
@Composable
private fun GridSpanPresetRow(
    currentX: Int,
    currentY: Int,
    onSelect: (Int, Int) -> Unit
) {
    val presets = remember {
        listOf(
            GmoPresetChipItem(0 to 0, "默认"),
            GmoPresetChipItem(1 to 1, "1×1"),
            GmoPresetChipItem(2 to 1, "2×1"),
            GmoPresetChipItem(2 to 2, "2×2"),
            GmoPresetChipItem(GRID_SPAN_FULL_ROW to 1, "整行×1"),
            GmoPresetChipItem(GRID_SPAN_FULL_ROW to 2, "整行×2")
        )
    }
    GmoHorizontalPresetRail(
        items = presets,
        selected = currentX to currentY,
        onSelect = { (sx, sy) -> onSelect(sx, sy) },
        onShowHint = LocalInspectorHintHandler.current
    )
}

@NonRestartableComposable
@Composable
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
            label = "占格列 (0默认)",
            value = displaySpanX,
            minimum = 0,
            maximum = 12,
            onValueChange = { v ->
                commitComponentLayoutEdit(draft, syncLive) {
                    val clamped = v.coerceIn(0, 12)
                    gridSpanX = clamped
                    if (inGridContainer && parentContainer != null && clamped > 0 && !isContainerGridIconItem(item)) {
                        val hostCols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                        w = containerGridSpanWidth(clamped, maxColsHint, hostCols, parentContainer.containerItemGapDp)
                    }
                }
            },
            modifier = Modifier.weight(1f)
        )
        NumberStepper(
            label = "占格行 (0默认)",
            value = draft.gridSpanY,
            minimum = 0,
            maximum = 12,
            onValueChange = { v ->
                commitComponentLayoutEdit(draft, syncLive) {
                    gridSpanY = v.coerceIn(0, 12)
                    if (gridSpanY > 0) autoHeight = false
                }
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@NonRestartableComposable
@Composable
internal fun FreeCardBoundsEditorBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveSlice: PanelComponentEditSlice,
    activePage: PageConfig?,
    parentContainer: ComponentItem?,
    inGridContainer: Boolean,
    freeGeometry: Boolean,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    val isTopLevelLinear = parentContainer == null && activePage?.layoutType == PageLayoutType.LINEAR
    val maxCols = liveSlice.gridColumns.coerceIn(8, 64)
    val showXy = freeGeometry && (parentContainer != null || activePage?.layoutType == PageLayoutType.FREE)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (freeGeometry) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GmoSectionCaption(title = if (isTopLevelLinear) "线性卡片宽高" else "坐标与宽高")
                GmoSectionCard {
                    if (showXy) {
                        FreeBoundsXyRow(draft, maxCols, repository, syncLive)
                    }
                    FreeBoundsWhRow(draft, maxCols, isTopLevelLinear, repository, syncLive)
                }
            }
        }
        if (inGridContainer && !isContainerGridIconItem(item)) {
            ContainerGridFineSizeRow(draft, maxCols, repository, syncLive)
        }
    }
}

@NonRestartableComposable
@Composable
private fun FreeBoundsXyRow(
    draft: ComponentEditDraft,
    maxCols: Int,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberStepper(
            label = "X 坐标",
            value = draft.x,
            maximum = (maxCols - draft.w).coerceAtLeast(0),
            onValueChange = {
                val cols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                commitComponentLayoutEdit(draft, syncLive) {
                    x = it.coerceIn(0, (cols - w).coerceAtLeast(0))
                }
            },
            modifier = Modifier.weight(1f)
        )
        NumberStepper(
            label = "Y 坐标",
            value = draft.y,
            onValueChange = {
                commitComponentLayoutEdit(draft, syncLive) { y = it.coerceAtLeast(0) }
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@NonRestartableComposable
@Composable
private fun FreeBoundsWhRow(
    draft: ComponentEditDraft,
    maxCols: Int,
    isTopLevelLinear: Boolean,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    val xOffset = if (isTopLevelLinear) 0 else draft.x
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberStepper(
            label = "W (宽)",
            value = draft.w,
            minimum = 1,
            maximum = (maxCols - xOffset).coerceAtLeast(1),
            onValueChange = {
                val cols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                commitComponentLayoutEdit(draft, syncLive) {
                    val limit = (cols - if (isTopLevelLinear) 0 else x).coerceAtLeast(1)
                    w = it.coerceIn(1, limit)
                }
            },
            modifier = Modifier.weight(1f)
        )
        NumberStepper(
            label = "H (高)",
            value = draft.h,
            minimum = 1,
            maximum = 120,
            onValueChange = {
                commitComponentLayoutEdit(draft, syncLive) {
                    h = it.coerceIn(1, 120)
                    autoHeight = false
                }
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@NonRestartableComposable
@Composable
private fun ContainerGridFineSizeRow(
    draft: ComponentEditDraft,
    maxCols: Int,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "精细宽高微调", subtitle = "调整后将清除对应跨格设置")
        GmoSectionCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberStepper(
                    label = "W (宽)",
                    value = draft.w,
                    minimum = 1,
                    maximum = maxCols,
                    onValueChange = { v ->
                        val cols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                        commitComponentLayoutEdit(draft, syncLive) {
                            w = v.coerceIn(1, cols)
                            gridSpanX = 0
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                NumberStepper(
                    label = "H (高)",
                    value = draft.h,
                    minimum = 1,
                    maximum = 120,
                    onValueChange = { v ->
                        commitComponentLayoutEdit(draft, syncLive) {
                            h = v.coerceIn(1, 120)
                            gridSpanY = 0
                            autoHeight = false
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun ContainerGridLayoutBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveSlice: PanelComponentEditSlice,
    resolvedPageIndex: Int,
    liveChildren: List<ComponentItem>,
    repository: MinusOneRepository,
    syncLive: () -> Boolean,
    flushBeforeCompact: () -> Boolean = { true },
    onChildrenCompacted: () -> Unit = {}
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val compactDensity = LocalDensity.current
    val compactPresentation = LocalContainerPresentation.current
    val fallbackWidthDp = LocalConfiguration.current.screenWidthDp.toFloat()
    val compactContext = androidx.compose.ui.platform.LocalContext.current
    val runCompactAlign: () -> Unit = {
        if (flushBeforeCompact()) {
            val liveContainer = liveChildren.findComponent(item.id) ?: item
            val availableWidthDp = compactPresentation?.panelBounds?.let { bounds ->
                with(compactDensity) { (bounds.right - bounds.left).toDp().value }
            } ?: fallbackWidthDp
            val metrics = containerCompactTargetMetrics(
                item = liveContainer.copy(containerColumns = draft.containerColumns.coerceIn(1, 8)),
                availableWidthDp = availableWidthDp,
                editingInside = true,
                gridColumns = liveSlice.gridColumns.coerceIn(8, 64),
                configuredHeightUnitDp = liveSlice.heightUnitDp
            )
            val result = if (resolvedPageIndex >= 0) {
                repository.tryCompactContainerGridPlacements(
                    pageIndex = resolvedPageIndex,
                    containerId = item.id,
                    widthDp = metrics.widthDp,
                    stepYDp = metrics.stepYDp,
                    iconColumns = metrics.columns
                )
            } else {
                com.example.globalminusone.data.CompactGridResult.REJECTED
            }
            val toastText = when (result) {
                com.example.globalminusone.data.CompactGridResult.APPLIED -> {
                    onChildrenCompacted()
                    "已紧凑对齐容器内子卡片"
                }
                com.example.globalminusone.data.CompactGridResult.NO_CHANGE -> "容器已是紧凑排布，无需调整"
                com.example.globalminusone.data.CompactGridResult.REJECTED -> "紧凑对齐失败，布局可能已锁定或目标已变化"
            }
            android.widget.Toast.makeText(compactContext, toastText, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(
                title = "内部网格尺寸",
                trailing = {
                    val chipShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
                    val clickMod = if (onShowHint != null) {
                        Modifier.clickableWithHint("按当前列数紧缩并重排容器内所有子卡片", onShowHint, onClick = runCompactAlign)
                    } else {
                        Modifier.clickable(onClick = runCompactAlign)
                    }
                    Row(
                        modifier = Modifier
                            .clip(chipShape)
                            .background(colors.accentSoft)
                            .then(clickMod)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.GridView, null, tint = colors.accentText, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("紧凑对齐", color = colors.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            )
            GmoSectionCard {
                GridDimensionControls(
                    columnCount = draft.containerColumns,
                    iconSizeDp = draft.iconSize,
                    gapDp = draft.itemGap,
                    onColumns = { commitComponentLayoutEdit(draft, syncLive) { containerColumns = it } },
                    onIconSize = { commitComponentLayoutEdit(draft, syncLive) { iconSize = it; itemSize = 0 } },
                    onGap = { commitComponentLayoutEdit(draft, syncLive) { itemGap = it } },
                    maxColumns = 8,
                    allowAutoColumns = false,
                    rowGapDp = draft.rowGap.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP),
                    onRowGap = { commitComponentLayoutEdit(draft, syncLive) { rowGap = it; itemSize = 0 } }
                )
            }
        }
        ContainerSpacingCard(draft, syncLive)
    }
}

@NonRestartableComposable
@Composable
private fun ContainerSpacingCard(
    draft: ComponentEditDraft,
    syncLive: () -> Boolean
) {
    val colors = GmoTheme.colors
    PropertySectionCard(title = "图标与文字留白") {
        if (draft.itemSize > 0) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("旧版固定格 ${draft.itemSize}dp 仍生效", color = colors.textSecondary, style = GmoTypography.hint)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                        .background(colors.accentSoft)
                        .clickable { commitComponentLayoutEdit(draft, syncLive) { itemSize = 0 } }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("按内容自动", color = colors.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = "上下内边距",
                value = draft.itemPaddingVertical,
                onValueChange = { commitComponentLayoutEdit(draft, syncLive) { itemPaddingVertical = it } },
                minimum = 0,
                maximum = 48,
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "图文间隔",
                value = draft.iconLabelGap,
                onValueChange = { commitComponentLayoutEdit(draft, syncLive) { iconLabelGap = it } },
                minimum = MIN_ICON_LABEL_GAP_DP,
                maximum = MAX_ICON_LABEL_GAP_DP,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@NonRestartableComposable
@Composable
internal fun ContainerFolderWindowCard(
    item: ComponentItem,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean
) {
    if (item.type != ComponentType.FOLDER) return
    val colors = GmoTheme.colors
    val presets: List<Pair<String, ComponentEditDraft.() -> Unit>> = listOf(
        "宽自动" to { popupWidth = 0 },
        "极简 104dp" to { popupWidth = 104 },
        "高自动" to { popupHeight = 0 }
    )
    PropertySectionCard(title = "文件夹窗口尺寸（0 为自动适应）") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (lbl, act) ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 32.dp)
                        .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                        .background(colors.surfaceControl)
                        .clickable { commitComponentLayoutEdit(draft, syncLive, act) }
                        .padding(vertical = 6.dp)
                ) {
                    Text(lbl, color = colors.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = "窗口宽 (dp)",
                value = draft.popupWidth,
                onValueChange = { commitComponentLayoutEdit(draft, syncLive) { popupWidth = it } },
                minimum = 0,
                maximum = 1200,
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "窗口高 (dp)",
                value = draft.popupHeight,
                onValueChange = { commitComponentLayoutEdit(draft, syncLive) { popupHeight = it } },
                minimum = 0,
                maximum = 1200,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@NonRestartableComposable
@Composable
internal fun ContainerLayoutModeCard(
    current: ContainerLayoutType,
    onSelect: (ContainerLayoutType) -> Unit
) {
    val options = remember {
        listOf(
            GmoSegmentOption(ContainerLayoutType.GRID, "自动排列", "按多列网格自动排版子卡片"),
            GmoSegmentOption(ContainerLayoutType.FREE, "自由摆放", "按坐标与尺寸自由放置子卡片")
        )
    }
    PropertySectionCard(title = "排列模式") {
        GmoSegmentedControl(
            options = options,
            selected = current,
            onSelect = onSelect,
            onShowHint = LocalInspectorHintHandler.current
        )
    }
}
