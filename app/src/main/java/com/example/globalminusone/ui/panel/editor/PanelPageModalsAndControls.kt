package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.policy.PagePresetOption
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.shared.GmoDestructivePill
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade

// -----------------------------------------------------------------------------------------
// 紧凑数值步进器 (NumberStepper)
// -----------------------------------------------------------------------------------------

@Composable
fun NumberStepper(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minimum: Int = 0,
    maximum: Int = Int.MAX_VALUE
) {
    val colors = GmoTheme.colors
    var inputOpen by remember { mutableStateOf(false) }
    if (inputOpen) ExactNumberInput(label, value, minimum, maximum, onValueChange) { inputOpen = false }
    val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)

    Box(
        modifier = modifier
            .gmoDragPeekChromeFade()
            .clip(wellShape)
            .background(colors.surfaceWell)
    ) {
        BoxWithConstraints(Modifier.padding(horizontal = 6.dp, vertical = 5.dp)) {
            val inlineRow = maxWidth >= 175.dp
            val ultraNarrow = maxWidth < 130.dp
            val stepWidth = if (ultraNarrow) 26.dp else 30.dp
            val valuePadH = if (ultraNarrow) 4.dp else 8.dp
            if (inlineRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = label,
                        style = GmoTypography.rowLabel,
                        fontSize = 12.sp,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f).padding(start = 2.dp, end = 4.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    StepperNudgeButton(label, value, minimum, maximum, false, colors, Modifier.width(30.dp), onValueChange)
                    StepperValuePill(label, value, valuePadH, ultraNarrow, colors, Modifier.widthIn(min = 44.dp)) {
                        inputOpen = true
                    }
                    StepperNudgeButton(label, value, minimum, maximum, true, colors, Modifier.width(30.dp), onValueChange)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = label,
                        style = GmoTypography.hint,
                        fontWeight = FontWeight.Medium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 2.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StepperNudgeButton(label, value, minimum, maximum, false, colors, Modifier.width(stepWidth), onValueChange)
                        StepperValuePill(label, value, valuePadH, ultraNarrow, colors, Modifier.weight(1f)) {
                            inputOpen = true
                        }
                        StepperNudgeButton(label, value, minimum, maximum, true, colors, Modifier.width(stepWidth), onValueChange)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepperValuePill(
    label: String,
    value: Int,
    padH: Dp,
    ultraNarrow: Boolean,
    colors: GmoColors,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val pillShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(pillShape)
            .background(colors.accentSoft)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "输入$label" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "$value",
            modifier = Modifier.padding(horizontal = padH),
            color = colors.accentText,
            style = if (ultraNarrow) GmoTypography.numericValueCompact else GmoTypography.numericValue,
            maxLines = 1
        )
    }
}

@Composable
private fun StepperNudgeButton(
    label: String,
    value: Int,
    minimum: Int,
    maximum: Int,
    increase: Boolean,
    colors: GmoColors,
    modifier: Modifier,
    onValueChange: (Int) -> Unit
) {
    val canStep = if (increase) value < maximum else value > minimum
    val pillShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(pillShape)
            .background(colors.surfaceControl)
            .clickable(enabled = canStep) {
                val next = value.toLong() + if (increase) 1L else -1L
                onValueChange(next.coerceIn(minimum.toLong(), maximum.toLong()).toInt())
            }
            .alpha(if (canStep) 1f else 0.36f),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (increase) Icons.Rounded.Add else Icons.Rounded.Remove,
            contentDescription = "$label ${if (increase) "增加" else "减少"}",
            tint = colors.textPrimary,
            modifier = Modifier.size(14.dp)
        )
    }
}

// -----------------------------------------------------------------------------------------
// 删除该页确认弹窗 (DeletePageConfirmModal)
// -----------------------------------------------------------------------------------------

@Composable
fun DeletePageConfirmModal(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = GmoTheme.colors
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除页面？") },
        text = { Text("确定删除吗？这将无法恢复！", color = colors.textSecondary) },
        confirmButton = {
            GmoDestructivePill(label = "确定删除", onClick = onConfirm)
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.textSecondary)
            }
        }
    )
}

internal fun dispatchNewPageSelection(
    option: PagePresetOption,
    rawPageName: String,
    onSelectPreset: ((PagePresetOption, String) -> Unit)?,
    onSelectType: (PageLayoutType, String) -> Unit
) {
    val cleanName = rawPageName.trim()
    if (onSelectPreset != null) onSelectPreset(option, cleanName)
    else onSelectType(option.layoutType, cleanName)
}

@Composable
fun NewPageTypeModal(
    onSelectType: (PageLayoutType, String) -> Unit = { _, _ -> },
    onSelectPreset: ((PagePresetOption, String) -> Unit)? = null,
    onImportFromBackup: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var pageNameInput by remember { mutableStateOf("") }
    val colors = GmoTheme.colors
    val presets = remember { PagePresetOption.entries.filter { it.isPreset } }
    val blanks = remember { PagePresetOption.entries.filter { !it.isPreset } }
    val pickOption: (PagePresetOption) -> Unit = { option ->
        dispatchNewPageSelection(option, pageNameInput, onSelectPreset, onSelectType)
    }

    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建一页") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NewPageNameWell(pageNameInput, colors) { pageNameInput = it }
                GmoSectionCaption(title = "实用布局预设")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { preset ->
                        NewPagePresetRow(preset, colors) { pickOption(preset) }
                    }
                }
                GmoSectionCaption(title = "空白页面")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    blanks.forEach { blank ->
                        NewPageBlankRow(blank, colors) { pickOption(blank) }
                    }
                }
                if (onImportFromBackup != null) {
                    GmoSectionCaption(title = "从备份导入")
                    NewPageBackupImportRow(colors, onImportFromBackup)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.textSecondary)
            }
        }
    )
}

@Composable
private fun NewPageNameWell(
    value: String,
    colors: GmoColors,
    onValueChange: (String) -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(colors.surfaceWell)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(
                text = "可选：输入新页面名称（留空自动命名）",
                color = colors.textMuted,
                fontSize = 12.sp
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.5.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun NewPagePresetRow(
    preset: PagePresetOption,
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val cardBorder = if (colors.isDark) null else BorderStroke(0.5.dp, colors.cardBorder)
    Surface(
        onClick = onClick,
        shape = shape,
        color = colors.surfaceCard,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = preset.title,
                    color = colors.textPrimary,
                    style = GmoTypography.rowLabel,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = preset.subtitle,
                    color = colors.textSecondary,
                    style = GmoTypography.hint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(colors.accentSoft)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = preset.badge,
                    color = colors.accentText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun NewPageBlankRow(
    blank: PagePresetOption,
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(colors.surfaceControl)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "${blank.title}（${blank.subtitle.substringBefore('·').trim()}）",
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NewPageBackupImportRow(
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val cardBorder = if (colors.isDark) null else BorderStroke(0.5.dp, colors.cardBorder)
    Surface(
        onClick = onClick,
        shape = shape,
        color = colors.surfaceCard,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "导入页面配置（.zip / .json / .bkp）",
                    color = colors.textPrimary,
                    style = GmoTypography.rowLabel,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "按“追加单页”导入，若面板尺寸不适配会自动提示",
                    color = colors.textSecondary,
                    style = GmoTypography.hint
                )
            }
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
