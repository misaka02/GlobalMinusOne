package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.PageGridLayoutResult
import com.example.globalminusone.data.policy.PageGridMetrics
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.resolveVisibleGridRows
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.container.compactCurtainFractions
import com.example.globalminusone.ui.panel.editor.GridDimensionControls
import com.example.globalminusone.ui.panel.reportLayoutMutation
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.MicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState

/**
 * Compact 1-row grid control bar inside [PanelEditStudioDock] with a pure-elevation inspector sheet
 * for detailed grid parameters so neither top cards nor the bottom edit dock ever collide.
 */
@Composable
internal fun PanelEditGridStyleCard(
    page: PageConfig,
    availableWidthDp: Float,
    gridColumns: Int,
    heightUnitDp: Int,
    repository: MinusOneRepository,
    surfaceColor: Color,
    tokens: PanelOverlayTokens
) {
    val density = LocalDensity.current
    val context = LocalContext.current
    var sheetOpen by remember(page.id) { mutableStateOf(false) }
    val expansion = compactCurtainFractions(page.components)
    val layoutResult = remember(
        page.components, availableWidthDp, page.gridItemSizeDp, page.gridItemGapDp, page.gridRowGapDp,
        page.gridColumnCount, page.gridIconSizeDp, page.gridFillGaps,
        gridColumns, heightUnitDp, density.fontScale, expansion
    ) {
        arrangePageGridComponents(
            components = page.components, availableWidthDp = availableWidthDp,
            itemSizeDp = page.gridItemSizeDp, itemGapDp = page.gridItemGapDp, rowGapDp = page.gridRowGapDp,
            gridColumns = gridColumns, configuredHeightUnitDp = heightUnitDp,
            fontScale = density.fontScale, compactExpansion = expansion,
            columnCount = page.gridColumnCount, iconSizeDp = page.gridIconSizeDp, fillGaps = page.gridFillGaps
        )
    }
    val metrics = layoutResult.metrics
    val shownRows = resolveVisibleGridRows(layoutResult.totalRows, page.gridRowCount, page.gridAutoRows, isDragging = false)
    val palette = LocalPanelPalette.current
    val animMs = palette.themeConfig.resolvedModalMenuMs()
    val hintState = rememberLongPressHintState()
    val onColumns: (Int) -> Unit = { cols ->
        reportLayoutMutation(context, repository.tryFitPageGridColumnCount(page.id, cols, availableWidthDp))
    }
    val onCompactGrid: () -> Unit = {
        val targetIdx = repository.state.value.pages.indexOfFirst { it.id == page.id }
        val compacted = targetIdx >= 0 && repository.compactPageGridPlacements(targetIdx, availableWidthDp, density.fontScale)
        android.widget.Toast.makeText(
            context,
            if (compacted) "已紧凑对齐当前页组件" else "当前已是紧凑排布或保存失败",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
    val cardBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(PanelOverlayRadii.Control),
        color = surfaceColor,
        border = cardBorder,
        shadowElevation = 6.dp
    ) {
        Column(Modifier.fillMaxWidth()) {
            GridStyleHeaderRow(
                metrics = metrics,
                shownRows = shownRows,
                autoRows = page.gridAutoRows,
                sheetOpen = sheetOpen,
                tokens = tokens,
                onOpenSheet = { sheetOpen = !sheetOpen },
                onColumns = onColumns,
                onShowHint = hintState::show
            )
            MicroHintBanner(
                activeHint = hintState.active,
                animMs = animMs,
                containerColor = tokens.surfaceCard,
                borderColor = tokens.accentRing,
                iconTint = tokens.accent,
                textColor = tokens.textPrimary,
                onDismiss = hintState::dismiss,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp)
            )
        }
    }

    GridStyleInspectorSheetHost(
        visible = sheetOpen,
        page = page,
        shownRows = shownRows,
        repository = repository,
        layoutResult = layoutResult,
        tokens = tokens,
        onColumns = onColumns,
        onCompactGrid = onCompactGrid,
        onDismiss = { sheetOpen = false }
    )
}

private fun applyPageGridStyleWithToast(
    context: android.content.Context,
    repository: MinusOneRepository,
    pageId: String,
    label: String,
    apply: (Int) -> Boolean
) {
    val idx = repository.state.value.pages.indexOfFirst { it.id == pageId }
    if (idx < 0 || !apply(idx)) {
        android.widget.Toast.makeText(
            context, "保存${label}失败，请检查布局锁定后重试", android.widget.Toast.LENGTH_SHORT
        ).show()
    }
}

@NonRestartableComposable @Composable
private fun GridStyleInspectorSheetHost(
    visible: Boolean,
    page: PageConfig,
    shownRows: Int,
    repository: MinusOneRepository,
    layoutResult: PageGridLayoutResult,
    tokens: PanelOverlayTokens,
    onColumns: (Int) -> Unit,
    onCompactGrid: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val metrics = layoutResult.metrics
    val sub = "${metrics.columns}列 × ${shownRows}行 · 图标${metrics.iconRenderSizeDp}dp · " +
        "横${metrics.itemGapDp}/纵${metrics.rowGapDp}dp"
    InspectorSheetPortalHost(visible = visible, onDismiss = onDismiss) {
        InspectorSheetContainer(
            config = InspectorSheetConfig(title = "网格参数", subtitle = sub, showExpandToggle = false, compactFit = true),
            accent = tokens.accent,
            tokens = tokens,
            onDismiss = onDismiss
        ) {
            val onShowHint = LocalInspectorHintHandler.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GmoSectionCaption(
                    title = "当前页网格",
                    trailing = { GridStyleCompactChip(tokens, onShowHint, onCompactGrid) }
                )
                GmoSectionCard {
                    GridDimensionControls(
                        columnCount = page.gridColumnCount,
                        iconSizeDp = page.gridIconSizeDp,
                        gapDp = page.gridItemGapDp,
                        onColumns = onColumns,
                        onIconSize = { v ->
                            applyPageGridStyleWithToast(context, repository, page.id, "图标尺寸") {
                                repository.updatePageGridStyle(it, iconSizeDp = v)
                            }
                        },
                        onGap = { v ->
                            applyPageGridStyleWithToast(context, repository, page.id, "横向间距") {
                                repository.updatePageGridStyle(it, itemGapDp = v)
                            }
                        },
                        rowGapDp = metrics.rowGapDp,
                        onRowGap = { v ->
                            applyPageGridStyleWithToast(context, repository, page.id, "纵向间距") {
                                repository.updatePageGridStyle(it, rowGapDp = v)
                            }
                        },
                        rowCount = page.gridRowCount,
                        autoRows = page.gridAutoRows,
                        onRowCount = { c ->
                            applyPageGridStyleWithToast(context, repository, page.id, "网格行数") {
                                repository.updatePageGridStyle(it, rowCount = c, autoRows = c <= 0)
                            }
                        },
                        onAutoRows = { auto ->
                            val rows = if (auto) 0 else maxOf(layoutResult.totalRows, 1)
                            applyPageGridStyleWithToast(context, repository, page.id, "行数模式") {
                                repository.updatePageGridStyle(it, rowCount = rows, autoRows = auto)
                            }
                        }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            GmoFooterBar(
                primaryLabel = "完成",
                onPrimaryClick = onDismiss,
                onShowHint = onShowHint
            )
        }
    }
}

@Composable
private fun GridStyleCompactChip(
    tokens: PanelOverlayTokens,
    onShowHint: ((String) -> Unit)?,
    onCompactGrid: () -> Unit
) {
    val clickMod = if (onShowHint != null) {
        Modifier.clickableWithHint(
            hint = "清除空白格，按当前列数重新紧凑排齐全部组件",
            onShowHint = onShowHint,
            onClick = onCompactGrid
        )
    } else {
        Modifier.clickable(onClick = onCompactGrid)
    }
    Box(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(tokens.accentSoft)
            .then(clickMod)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "紧凑对齐",
            color = tokens.accentText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@NonRestartableComposable @Composable
private fun GridStyleHeaderRow(
    metrics: PageGridMetrics,
    shownRows: Int,
    autoRows: Boolean,
    sheetOpen: Boolean,
    tokens: PanelOverlayTokens,
    onOpenSheet: () -> Unit,
    onColumns: (Int) -> Unit,
    onShowHint: (String) -> Unit
) {
    val rowModeLabel = if (autoRows) "自动" else "固定"
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickableWithHint("点击展开详细网格参数（列数、图标尺寸、横纵间距与紧凑对齐）", onShowHint, onClick = onOpenSheet)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "网格 ${metrics.columns}×${shownRows} · ${metrics.iconRenderSizeDp}dp · $rowModeLabel",
                color = tokens.textPrimary,
                style = GmoTypography.numericValue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        GridStyleQuickActions(
            columns = metrics.columns,
            sheetOpen = sheetOpen,
            tokens = tokens,
            onColumns = onColumns,
            onOpenSheet = onOpenSheet,
            onShowHint = onShowHint
        )
    }
}

@NonRestartableComposable @Composable
private fun GridStyleQuickActions(
    columns: Int,
    sheetOpen: Boolean,
    tokens: PanelOverlayTokens,
    onColumns: (Int) -> Unit,
    onOpenSheet: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        GridColumnStepButton("−", "减少列数", "减少当前页网格列数（自动适配现有组件）", enabled = columns > 1, tokens = tokens, onShowHint = onShowHint) {
            onColumns(columns - 1)
        }
        GridColumnStepButton("+", "增加列数", "增加当前页网格列数（最多 12 列）", enabled = columns < 12, tokens = tokens, onShowHint = onShowHint) {
            onColumns(columns + 1)
        }
        Box(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(PanelOverlayRadii.Pill))
                .background(if (sheetOpen) tokens.ctaPrimaryBg else tokens.accentSoft)
                .clickableWithHint("打开网格参数抽屉精调图标大小、横纵间距、行数与紧凑对齐", onShowHint, onClick = onOpenSheet)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "网格参数 ▾",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (sheetOpen) tokens.ctaPrimaryFg else tokens.accentText,
                maxLines = 1
            )
        }
    }
}

@NonRestartableComposable @Composable
private fun GridColumnStepButton(
    label: String,
    desc: String,
    hint: String,
    enabled: Boolean,
    tokens: PanelOverlayTokens,
    onShowHint: (String) -> Unit,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(PanelOverlayRadii.Pill))
            .background(tokens.surfaceControl)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics(mergeDescendants = true) {
                contentDescription = desc
                role = Role.Button
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = GmoTypography.numericValue,
            color = tokens.textPrimary
        )
    }
}
