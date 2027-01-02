package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.WindowWidthSizeClass
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import com.example.globalminusone.data.policy.resolveDefaultLargeScreenPanelWidthCapDp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

/** Live non-occluding slider + exact numeric inspector for panel dimensions and position. */
@Composable
internal fun PanelGeometryControls(
    theme: ThemeConfig,
    onCommit: (ThemeConfig) -> Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    var editingField by remember { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(theme)
    val undoStack = rememberSessionUndoStack<ThemeConfig>(key = "panel-geometry")

    val commitWithUndo: (ThemeConfig) -> Unit = { next ->
        val before = current
        if (next != before) {
            if (onCommit(next)) {
                undoStack.recordMutation(before, next)
            } else {
                Toast.makeText(context, "保存面板尺寸与位置失败，请检查布局锁定", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val onDragActive: (Boolean) -> Unit = { active ->
        if (active) undoStack.beginGesture(current) else undoStack.endGesture(current)
    }
    val onUndo: () -> Unit = {
        if (!undoStack.undoIfApplied(onCommit) && undoStack.canUndo) {
            Toast.makeText(context, "撤销面板尺寸失败，请检查布局锁定", Toast.LENGTH_SHORT).show()
        }
    }
    val onReset: () -> Unit = {
        commitWithUndo(
            current.copy(
                panelWidthPercent = 70,
                panelHeightPercent = 100,
                panelHorizontalOffsetPercent = 0,
                panelVerticalPositionPercent = 50
            ).normalizedPanelGeometry()
        )
    }

    PropertyModalBack { if (editingField != null) editingField = null else onDismiss() }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = "面板位置与大小",
            subtitle = "拖动滑条实时透视画布，点数值精确输入",
            peekLabel = "正在预览面板尺寸 · 点击恢复",
            showExpandToggle = false
        ),
        accent = tokens.accent,
        tokens = tokens,
        onDismiss = onDismiss
    ) {
        val onShowHint = LocalInspectorHintHandler.current
        GeometrySliderList(
            current = current,
            onCommit = commitWithUndo,
            onDragActive = onDragActive,
            onEditField = { editingField = it },
            onShowHint = onShowHint,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.height(10.dp))
        GmoFooterBar(
            primaryLabel = "完成",
            onPrimaryClick = onDismiss,
            secondaryLabel = "撤销",
            onSecondaryClick = onUndo,
            secondaryEnabled = undoStack.canUndo,
            secondaryHint = "撤销最近一步尺寸或位置修改（最多保留 20 步）",
            onShowHint = onShowHint,
            leadingExtra = {
                GeometryResetButton(onReset = onReset, onShowHint = onShowHint)
            }
        )
    }

    editingField?.let { field ->
        GeometryExactFieldDialog(field, current, commitWithUndo) { editingField = null }
    }
}

@Composable
private fun GeometryResetButton(
    onReset: () -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp)
    val clickMod = if (onShowHint != null) {
        Modifier.clickableWithHint(
            hint = "将面板尺寸与位置恢复默认（宽 70% · 高 100% · 离边 0% · 纵向 50%）",
            onShowHint = onShowHint,
            onClick = onReset
        )
    } else {
        Modifier.clickable(onClick = onReset)
    }
    Box(
        modifier = Modifier
            .widthIn(min = 66.dp)
            .heightIn(min = 42.dp)
            .clip(shape)
            .background(colors.surfaceControl)
            .then(clickMod)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "复位",
            style = GmoTypography.ctaLabel,
            color = colors.textSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun GeometrySliderList(
    current: ThemeConfig,
    onCommit: (ThemeConfig) -> Unit,
    onDragActive: (Boolean) -> Unit,
    onEditField: (String) -> Unit,
    onShowHint: ((String) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val colors = GmoTheme.colors
    val config = LocalConfiguration.current
    val capDp = resolveDefaultLargeScreenPanelWidthCapDp(
        screenWidthDp = config.screenWidthDp.toFloat(),
        screenHeightDp = config.screenHeightDp.toFloat(),
        smallestWidthDp = config.smallestScreenWidthDp.toFloat(),
        panelWidthPercent = current.panelWidthPercent,
        ignoreLargeScreenWidthCap = current.ignoreLargeScreenWidthCap
    )
    val isWideWindow = ScreenFormFactorPolicy.resolveWidthSizeClass(config.screenWidthDp.toFloat()) !=
        WindowWidthSizeClass.COMPACT

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GmoSectionCaption(title = "尺寸与停靠位置")
        GmoSectionCard {
            GmoSlimSliderRow(
                label = "宽度",
                sliderId = "panel_geom_width",
                value = current.panelWidthPercent.toFloat(),
                valueRange = 30f..100f,
                valueText = "${current.panelWidthPercent}%",
                onValueChange = { v ->
                    onCommit(current.copy(panelWidthPercent = v.roundToInt().coerceIn(30, 100)).normalizedPanelGeometry())
                },
                onValueClick = { onEditField("宽度") },
                onDragActiveChange = onDragActive,
                onShowHint = onShowHint
            )
            if (capDp != null) {
                Text(
                    text = "大屏默认宽度已保护至 ${capDp.toInt()}dp（开启下方超宽开关可解除）",
                    color = colors.textMuted,
                    style = GmoTypography.hint,
                    modifier = Modifier.gmoDragPeekChromeFade()
                )
            }
            if (isWideWindow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "大屏允许超宽面板",
                        color = colors.textPrimary,
                        style = GmoTypography.rowLabel,
                        modifier = Modifier.weight(1f).gmoDragPeekChromeFade()
                    )
                    GmoCompactSwitch(
                        checked = current.ignoreLargeScreenWidthCap,
                        onCheckedChange = { onCommit(current.copy(ignoreLargeScreenWidthCap = it)) },
                        hint = "关闭大屏最大宽度保护，允许面板按比例展开到更宽尺寸",
                        onShowHint = onShowHint
                    )
                }
                GmoHairlineDivider()
            }
            GmoSlimSliderRow(
                label = "高度",
                sliderId = "panel_geom_height",
                value = current.panelHeightPercent.toFloat(),
                valueRange = 30f..100f,
                valueText = "${current.panelHeightPercent}%",
                onValueChange = { v ->
                    onCommit(current.copy(panelHeightPercent = v.roundToInt().coerceIn(30, 100)).normalizedPanelGeometry())
                },
                onValueClick = { onEditField("高度") },
                onDragActiveChange = onDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "横向位置",
                sliderId = "panel_geom_horizontal",
                value = current.panelHorizontalOffsetPercent.toFloat(),
                valueRange = 0f..100f,
                valueText = "${current.panelHorizontalOffsetPercent}%",
                onValueChange = { v ->
                    onCommit(current.copy(panelHorizontalOffsetPercent = v.roundToInt().coerceIn(0, 100)).normalizedPanelGeometry())
                },
                onValueClick = { onEditField("横向位置") },
                onDragActiveChange = onDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "纵向位置",
                sliderId = "panel_geom_vertical",
                value = current.panelVerticalPositionPercent.toFloat(),
                valueRange = 0f..100f,
                valueText = "${current.panelVerticalPositionPercent}%",
                onValueChange = { v ->
                    onCommit(current.copy(panelVerticalPositionPercent = v.roundToInt().coerceIn(0, 100)).normalizedPanelGeometry())
                },
                onValueClick = { onEditField("纵向位置") },
                onDragActiveChange = onDragActive,
                onShowHint = onShowHint
            )
        }
    }
}

@Composable
private fun GeometryExactFieldDialog(
    field: String,
    current: ThemeConfig,
    onCommit: (ThemeConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val value = when (field) {
        "宽度" -> current.panelWidthPercent
        "高度" -> current.panelHeightPercent
        "横向位置" -> current.panelHorizontalOffsetPercent
        else -> current.panelVerticalPositionPercent
    }
    val minVal = if (field == "宽度" || field == "高度") 30 else 0
    ExactNumberInput(
        label = "面板$field（%）",
        value = value,
        minimum = minVal,
        maximum = 100,
        onCommit = { edited ->
            onCommit(
                when (field) {
                    "宽度" -> current.copy(panelWidthPercent = edited)
                    "高度" -> current.copy(panelHeightPercent = edited)
                    "横向位置" -> current.copy(panelHorizontalOffsetPercent = edited)
                    else -> current.copy(panelVerticalPositionPercent = edited)
                }.normalizedPanelGeometry()
            )
        },
        onDismiss = onDismiss
    )
}
