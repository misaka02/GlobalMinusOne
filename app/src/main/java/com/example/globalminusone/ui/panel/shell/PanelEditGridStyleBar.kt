package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.PageGridLayoutResult
import com.example.globalminusone.data.policy.PageGridMetrics
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.resolveVisibleGridRows
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.container.compactCurtainFractions
import com.example.globalminusone.ui.panel.editor.CardReorderAnimationSyncBlock
import com.example.globalminusone.ui.panel.editor.GridDimensionControls
import com.example.globalminusone.ui.panel.reportLayoutMutation

/**
 * Compact 1-row grid control bar inside [PanelEditStudioDock] with a spacious inspector sheet
 * for detailed grid parameters so neither top cards nor the bottom edit dock ever collide.
 */
@Suppress("LongParameterList")
@Composable
internal fun PanelEditGridStyleCard(
    page: PageConfig,
    pageIndex: Int,
    availableWidthDp: Float,
    state: GlobalMinusOneState,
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
        state.advancedConfig.gridColumns, state.advancedConfig.heightUnitDp, density.fontScale, expansion
    ) {
        arrangePageGridComponents(
            components = page.components, availableWidthDp = availableWidthDp,
            itemSizeDp = page.gridItemSizeDp, itemGapDp = page.gridItemGapDp, rowGapDp = page.gridRowGapDp,
            gridColumns = state.advancedConfig.gridColumns, configuredHeightUnitDp = state.advancedConfig.heightUnitDp,
            fontScale = density.fontScale, compactExpansion = expansion,
            columnCount = page.gridColumnCount, iconSizeDp = page.gridIconSizeDp, fillGaps = page.gridFillGaps
        )
    }
    val metrics = layoutResult.metrics
    val shownRows = resolveVisibleGridRows(layoutResult.totalRows, page.gridRowCount, page.gridAutoRows, isDragging = false)
    val accent = LocalPanelPalette.current.accent
    val onColumns: (Int) -> Unit = { cols ->
        reportLayoutMutation(context, repository.tryFitPageGridColumnCount(page.id, cols, availableWidthDp))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(12.dp),
        color = surfaceColor,
        border = BorderStroke(0.8.dp, tokens.border),
        shadowElevation = 4.dp
    ) {
        GridStyleHeaderRow(
            metrics = metrics,
            shownRows = shownRows,
            autoRows = page.gridAutoRows,
            sheetOpen = sheetOpen,
            accent = accent,
            tokens = tokens,
            onOpenSheet = { sheetOpen = !sheetOpen },
            onCompactGrid = { repository.compactPageGridPlacements(pageIndex, availableWidthDp, density.fontScale) },
            onColumns = onColumns
        )
    }

    GridStyleInspectorSheetHost(
        visible = sheetOpen,
        page = page,
        pageIndex = pageIndex,
        shownRows = shownRows,
        state = state,
        repository = repository,
        layoutResult = layoutResult,
        accent = accent,
        tokens = tokens,
        onColumns = onColumns,
        onDismiss = { sheetOpen = false }
    )
}

@Suppress("LongParameterList")
@Composable
private fun GridStyleInspectorSheetHost(
    visible: Boolean,
    page: PageConfig,
    pageIndex: Int,
    shownRows: Int,
    state: GlobalMinusOneState,
    repository: MinusOneRepository,
    layoutResult: PageGridLayoutResult,
    accent: Color,
    tokens: PanelOverlayTokens,
    onColumns: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val metrics = layoutResult.metrics
    val sub = "${metrics.columns}列 × ${shownRows}行 · 图标${metrics.iconRenderSizeDp}dp · " +
        "横${metrics.itemGapDp}/纵${metrics.rowGapDp}dp"
    InspectorSheetPortalHost(visible = visible, onDismiss = onDismiss) {
        InspectorSheetContainer(
            config = InspectorSheetConfig(title = "网格参数", subtitle = sub, initialExpanded = true),
            accent = accent,
            tokens = tokens,
            onDismiss = onDismiss
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GridDimensionControls(
                    page.gridColumnCount,
                    page.gridIconSizeDp,
                    page.gridItemGapDp,
                    onColumns,
                    { repository.updatePageGridStyle(pageIndex, iconSizeDp = it) },
                    { repository.updatePageGridStyle(pageIndex, itemGapDp = it) },
                    rowGapDp = metrics.rowGapDp,
                    onRowGap = { repository.updatePageGridStyle(pageIndex, rowGapDp = it) },
                    rowCount = page.gridRowCount,
                    autoRows = page.gridAutoRows,
                    onRowCount = { c -> repository.updatePageGridStyle(pageIndex, rowCount = c, autoRows = c <= 0) },
                    onAutoRows = { auto ->
                        val rows = if (auto) 0 else maxOf(layoutResult.totalRows, 1)
                        repository.updatePageGridStyle(pageIndex, rowCount = rows, autoRows = auto)
                    }
                )
                CardReorderAnimationSyncBlock(state.themeConfig, repository, palette)
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun GridStyleHeaderRow(
    metrics: PageGridMetrics,
    shownRows: Int,
    autoRows: Boolean,
    sheetOpen: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onOpenSheet: () -> Unit,
    onCompactGrid: () -> Unit,
    onColumns: (Int) -> Unit
) {
    val rowModeLabel = if (autoRows) "（自动）" else "（固定）"
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenSheet)
                .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            Text(
                text = "网格 ${metrics.columns}列 × ${shownRows}行$rowModeLabel",
                color = tokens.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = "图标${metrics.iconRenderSizeDp}dp · 横${metrics.itemGapDp}/纵${metrics.rowGapDp}dp",
                color = tokens.textSecondary,
                fontSize = 10.sp,
                maxLines = 1
            )
        }
        GridStyleQuickActions(
            columns = metrics.columns,
            sheetOpen = sheetOpen,
            accent = accent,
            tokens = tokens,
            onCompactGrid = onCompactGrid,
            onColumns = onColumns,
            onOpenSheet = onOpenSheet
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun GridStyleQuickActions(
    columns: Int,
    sheetOpen: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onCompactGrid: () -> Unit,
    onColumns: (Int) -> Unit,
    onOpenSheet: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(onClick = onCompactGrid, shape = RoundedCornerShape(7.dp), color = accent.copy(alpha = 0.12f)) {
            Text(
                text = "紧凑对齐",
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1
            )
        }
        GridColumnStepButton("−", enabled = columns > 1, tokens = tokens) { onColumns(columns - 1) }
        GridColumnStepButton("+", enabled = columns < 12, tokens = tokens) { onColumns(columns + 1) }
        Surface(
            onClick = onOpenSheet,
            shape = RoundedCornerShape(8.dp),
            color = if (sheetOpen) accent else accent.copy(alpha = 0.12f)
        ) {
            Text(
                text = "网格参数 ▾",
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (sheetOpen) Color.White else accent,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun GridColumnStepButton(label: String, enabled: Boolean, tokens: PanelOverlayTokens, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(7.dp), color = tokens.chipBg) {
        Box(Modifier.size(width = 28.dp, height = 28.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
        }
    }
}
