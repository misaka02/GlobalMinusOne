package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

internal fun resolveSafeGridColumnBounds(
    allowAutoColumns: Boolean,
    maxColumns: Int
): Pair<Int, Int> {
    val minimum = if (allowAutoColumns) 0 else 1
    return minimum to maxColumns.coerceAtLeast(minimum)
}

/**
 * Compact exact controls shared by page grids and container grids; icon size is actual dp.
 * Layout: 1x4 recessed metric selector + 1 shared [GmoSlimSliderRow] (built-in −/tnum/+) +
 * 1 borderless preset pill row + single-row adaptive/fixed row control.
 */
@Composable
internal fun GridDimensionControls(
    columnCount: Int,
    iconSizeDp: Int,
    gapDp: Int,
    onColumns: (Int) -> Unit,
    onIconSize: (Int) -> Unit,
    onGap: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxColumns: Int = 12,
    allowAutoColumns: Boolean = true,
    onRequestInput: ((Int) -> Unit)? = null,
    rowGapDp: Int? = null,
    onRowGap: ((Int) -> Unit)? = null,
    rowCount: Int? = null,
    autoRows: Boolean? = null,
    onRowCount: ((Int) -> Unit)? = null,
    onAutoRows: ((Boolean) -> Unit)? = null
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    var input by remember { mutableStateOf<Int?>(null) }
    var quickSelection by remember { mutableIntStateOf(0) }
    val (minimumColumns, safeMaxColumns) = resolveSafeGridColumnBounds(allowAutoColumns, maxColumns)
    val effectiveRowGap = if (onRowGap != null) rowGapDp else null
    val hasRowGap = effectiveRowGap != null
    val shortLabels = if (hasRowGap) listOf("列数", "图标", "横距", "纵距") else listOf("列数", "图标", "间距")
    val fullLabels = if (hasRowGap) listOf("列数", "图标尺寸", "横向间距", "纵向间距") else listOf("列数", "图标尺寸", "间距")
    val quickKind = quickSelection.coerceIn(0, shortLabels.lastIndex)
    val values = listOf(
        columnCount.coerceIn(minimumColumns, safeMaxColumns),
        iconSizeDp.coerceIn(0, 192),
        gapDp.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)
    ) + (effectiveRowGap?.let { listOf(it.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)) } ?: emptyList())
    val displayedValues = listOf(
        if (columnCount == 0 && allowAutoColumns) "自动" else "${columnCount.coerceIn(minimumColumns, safeMaxColumns)}列",
        if (iconSizeDp <= 0) "自动" else "${iconSizeDp}dp",
        "${gapDp}dp"
    ) + (effectiveRowGap?.let { listOf("${it}dp") } ?: emptyList())

    fun setValue(kind: Int, value: Int) {
        when (kind) {
            0 -> onColumns(value)
            1 -> onIconSize(value)
            2 -> onGap(value)
            3 -> onRowGap?.invoke(value)
        }
    }

    val openExactInput: (Int) -> Unit = { kind ->
        if (onRequestInput != null) onRequestInput(kind) else input = kind
    }

    val minimum = when (quickKind) {
        0 -> minimumColumns
        1 -> 0
        else -> MIN_GRID_GAP_DP
    }
    val maximum = when (quickKind) {
        0 -> safeMaxColumns
        1 -> 192
        else -> MAX_GRID_GAP_DP
    }
    val currentValue = values[quickKind].coerceIn(minimum, maximum)
    val presets = when (quickKind) {
        0 -> (if (allowAutoColumns) listOf(0) else emptyList()) + (2..6).filter { it <= safeMaxColumns }
        1 -> listOf(0, 24, 32, 40, 48, 64)
        else -> listOf(-8, -4, 0, 4, 8, 12)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GridMetricSelectorTray(
            labels = shortLabels,
            displayedValues = displayedValues,
            activeIndex = quickKind,
            colors = colors,
            onShowHint = onShowHint,
            onSelect = { index ->
                if (quickKind == index) openExactInput(index) else quickSelection = index
            }
        )
        GmoSlimSliderRow(
            label = fullLabels[quickKind],
            sliderId = "grid_dimension_$quickKind",
            value = currentValue.toFloat(),
            valueRange = minimum.toFloat()..maximum.toFloat(),
            valueText = displayedValues[quickKind],
            onValueChange = { setValue(quickKind, it.roundToInt().coerceIn(minimum, maximum)) },
            onValueClick = { openExactInput(quickKind) },
            onShowHint = onShowHint,
            colors = colors
        )
        GridPresetPillRow(
            quickKind = quickKind,
            presets = presets,
            currentValue = values[quickKind],
            colors = colors,
            onShowHint = onShowHint,
            onSelect = { setValue(quickKind, it) }
        )
        if (rowCount != null && onRowCount != null) {
            GmoHairlineDivider(colors = colors)
            GridRowCountStrip(
                rowCount = rowCount,
                autoRows = autoRows ?: (rowCount <= 0),
                colors = colors,
                onShowHint = onShowHint,
                onToggleAuto = { nextAuto ->
                    onAutoRows?.invoke(nextAuto) ?: onRowCount(if (nextAuto) 0 else 4)
                },
                onRequestExactRows = { input = 4 },
                onStepRows = { nextRows ->
                    onAutoRows?.invoke(false)
                    onRowCount(nextRows)
                }
            )
        }
    }

    input?.let { kind ->
        GridDimensionInput(
            kind = kind,
            columnCount = columnCount,
            iconSizeDp = iconSizeDp,
            gapDp = gapDp,
            onColumns = onColumns,
            onIconSize = onIconSize,
            onGap = onGap,
            onDismiss = { input = null },
            maxColumns = safeMaxColumns,
            allowAutoColumns = allowAutoColumns,
            rowGapDp = rowGapDp,
            onRowGap = onRowGap,
            rowCount = rowCount,
            onRowCount = onRowCount,
            onAutoRows = onAutoRows
        )
    }
}

@Composable
private fun GridMetricSelectorTray(
    labels: List<String>,
    displayedValues: List<String>,
    activeIndex: Int,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onSelect: (Int) -> Unit
) {
    val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .clip(wellShape)
            .background(colors.surfaceWell)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        labels.indices.forEach { index ->
            GridMetricTile(
                label = labels[index],
                valueText = displayedValues[index],
                active = index == activeIndex,
                colors = colors,
                onShowHint = onShowHint,
                onClick = { onSelect(index) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun Modifier.optionalHintClickable(
    hint: String,
    onShowHint: ((String) -> Unit)?,
    onClick: () -> Unit
): Modifier = if (onShowHint != null) {
    clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick)
} else {
    clickable(onClick = onClick)
}

@Composable
private fun GridMetricTile(
    label: String,
    valueText: String,
    active: Boolean,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val ringMod = if (active) Modifier.border(1.dp, colors.accentRing, pillShape) else Modifier
    val shadowMod = if (active && !colors.isDark) Modifier.shadow(1.dp, pillShape, clip = false) else Modifier
    val hintText = if (active) "再次点击「$label」可直接输入精确数值" else "切换到「$label」并用下方共享滑条调节"
    val labelWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
    val labelColor = if (active) colors.textPrimary else colors.textSecondary
    val valueColor = if (active) colors.accentText else colors.textPrimary
    Column(
        modifier = modifier
            .heightIn(min = 42.dp)
            .then(shadowMod)
            .clip(pillShape)
            .background(if (active) colors.segActive else Color.Transparent)
            .then(ringMod)
            .optionalHintClickable(hintText, onShowHint, onClick)
            .semantics { selected = active }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(label, fontSize = 10.sp, fontWeight = labelWeight, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(valueText, style = GmoTypography.numericValue, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun formatGridPresetLabel(quickKind: Int, presetValue: Int): String = when {
    presetValue == 0 && quickKind in 0..1 -> "自动"
    quickKind == 0 -> "${presetValue}列"
    else -> "$presetValue"
}

@Composable
private fun GridPresetPillRow(
    quickKind: Int,
    presets: List<Int>,
    currentValue: Int,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        presets.forEach { presetValue ->
            GridPresetPill(
                label = formatGridPresetLabel(quickKind, presetValue),
                selected = currentValue == presetValue,
                colors = colors,
                onShowHint = onShowHint,
                onClick = { onSelect(presetValue) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun GridPresetPill(
    label: String,
    selected: Boolean,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surfaceWell)
            .optionalHintClickable("快速应用常用预设值：$label", onShowHint, onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                role = Role.Button
            }
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = GmoTypography.numericValueCompact,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.accentText else colors.textSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun GridRowCountStrip(
    rowCount: Int,
    autoRows: Boolean,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onToggleAuto: (Boolean) -> Unit,
    onRequestExactRows: () -> Unit,
    onStepRows: (Int) -> Unit
) {
    val pillShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val baseRows = if (rowCount <= 0) 4 else rowCount
    val statusText = if (autoRows || rowCount <= 0) "行数：自动随内容" else "固定行数：$rowCount 行"
    val statusClickMod = if (onShowHint != null) {
        Modifier.clickableWithHint(hint = "点击输入精确固定行数（0 为自动随内容）", onShowHint = onShowHint, onClick = onRequestExactRows)
    } else {
        Modifier.clickable(onClick = onRequestExactRows)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        GridAutoRowsToggleChip(autoRows = autoRows, colors = colors, onShowHint = onShowHint, onClick = { onToggleAuto(!autoRows) })
        Box(
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(pillShape)
                .background(colors.surfaceWell)
                .then(statusClickMod)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = statusText,
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        GridRowStepButton("−", "减少固定行数", autoRows || baseRows > 1, colors, onShowHint) { onStepRows((baseRows - 1).coerceIn(1, 24)) }
        GridRowStepButton("+", "增加固定行数", autoRows || baseRows < 24, colors, onShowHint) { onStepRows((baseRows + 1).coerceIn(1, 24)) }
    }
}

@Composable
private fun GridAutoRowsToggleChip(
    autoRows: Boolean,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onClick: () -> Unit
) {
    val clickMod = if (onShowHint != null) {
        Modifier.clickableWithHint(
            hint = if (autoRows) "当前为自适应行，点击可切换为固定行数" else "开启后随卡片数量自动增减网格行数",
            onShowHint = onShowHint,
            onClick = onClick
        )
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
            .background(if (autoRows) colors.accentSoft else colors.surfaceWell)
            .then(clickMod)
            .semantics(mergeDescendants = true) {
                toggleableState = ToggleableState(autoRows)
                role = Role.Checkbox
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (autoRows) "自适应行 ✓" else "自适应行",
            fontSize = 11.sp,
            fontWeight = if (autoRows) FontWeight.SemiBold else FontWeight.Medium,
            color = if (autoRows) colors.accentText else colors.textSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun GridRowStepButton(
    symbol: String,
    desc: String,
    enabled: Boolean,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onClick: () -> Unit
) {
    val clickMod = if (onShowHint != null) {
        Modifier.clickableWithHint(hint = desc, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
    } else {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
            .background(colors.surfaceControl)
            .then(clickMod)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics(mergeDescendants = true) {
                contentDescription = desc
                role = Role.Button
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            style = GmoTypography.numericValue,
            color = colors.textPrimary
        )
    }
}

/** Can be owned outside a dismissing menu so its input survives the menu closing. */
@Composable
internal fun GridDimensionInput(
    kind: Int,
    columnCount: Int,
    iconSizeDp: Int,
    gapDp: Int,
    onColumns: (Int) -> Unit,
    onIconSize: (Int) -> Unit,
    onGap: (Int) -> Unit,
    onDismiss: () -> Unit,
    maxColumns: Int = 12,
    allowAutoColumns: Boolean = true,
    rowGapDp: Int? = null,
    onRowGap: ((Int) -> Unit)? = null,
    rowCount: Int? = null,
    onRowCount: ((Int) -> Unit)? = null,
    onAutoRows: ((Boolean) -> Unit)? = null
) {
    val (minimumColumns, safeMaxColumns) = resolveSafeGridColumnBounds(allowAutoColumns, maxColumns)
    when (kind) {
        0 -> ExactNumberInput(
            if (allowAutoColumns) "列数（0 为自动）" else "列数",
            columnCount,
            minimumColumns,
            safeMaxColumns,
            onColumns,
            onDismiss
        )
        1 -> ExactNumberInput("图标 dp（0 为自动）", iconSizeDp, 0, 192, onIconSize, onDismiss)
        2 -> ExactNumberInput(
            if (rowGapDp != null && onRowGap != null) "横向间距 dp" else "间距 dp",
            gapDp,
            MIN_GRID_GAP_DP,
            MAX_GRID_GAP_DP,
            onGap,
            onDismiss
        )
        3 -> if (rowGapDp != null && onRowGap != null) {
            ExactNumberInput("纵向间距 dp", rowGapDp, MIN_GRID_GAP_DP, MAX_GRID_GAP_DP, onRowGap, onDismiss)
        }
        4 -> if (rowCount != null && onRowCount != null) {
            ExactNumberInput("网格行数（0 为自适应）", rowCount, 0, 24, { entered ->
                onAutoRows?.invoke(entered <= 0)
                onRowCount(entered)
            }, onDismiss)
        }
    }
}
