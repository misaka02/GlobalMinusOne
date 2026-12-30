package com.example.globalminusone.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.CARD_BG_COLOR_PRESETS
import com.example.globalminusone.data.policy.contrastTextHexForCardBg
import com.example.globalminusone.data.policy.formatCardBgHex
import com.example.globalminusone.data.policy.isCardBgHexInputInvalid
import com.example.globalminusone.data.policy.normalizeOpaqueRgbHex
import com.example.globalminusone.data.policy.parseCardBgHexInput
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons

@Composable
internal fun CardBgColorPicker(
    selectedHex: Long?,
    accent: Color,
    trackColor: Color,
    textPrimary: Color,
    textSecondary: Color,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "",
    allowFollowGlobal: Boolean = false,
    presets: List<Pair<String, Long>> = CARD_BG_COLOR_PRESETS
) {
    val colors = GmoTheme.colors
    val normalizedSelected = selectedHex?.let(::normalizeOpaqueRgbHex)
    var hexInput by remember { mutableStateOf(normalizedSelected?.let(::formatCardBgHex).orEmpty()) }
    LaunchedEffect(normalizedSelected) {
        val parsedCurrent = parseCardBgHexInput(hexInput)
        if (normalizedSelected == null) {
            if (hexInput.isNotEmpty()) hexInput = ""
        } else if (parsedCurrent != normalizedSelected) {
            hexInput = formatCardBgHex(normalizedSelected)
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotBlank()) {
            Text(title, style = GmoTypography.hint, fontWeight = FontWeight.Medium, color = textSecondary)
        }
        CardBgPresetFlowRow(
            normalizedSelected = normalizedSelected,
            allowFollowGlobal = allowFollowGlobal,
            presets = presets,
            accent = accent,
            trackColor = trackColor,
            textPrimary = textPrimary,
            colors = colors,
            onSelect = { chosen ->
                hexInput = chosen?.let(::formatCardBgHex).orEmpty()
                onSelect(chosen)
            }
        )
        CardBgCustomHexRow(
            hexInput = hexInput,
            previewHex = parseCardBgHexInput(hexInput) ?: normalizedSelected,
            allowBlank = allowFollowGlobal,
            accent = accent,
            trackColor = trackColor,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            colors = colors,
            onHexChange = { raw ->
                val sanitized = raw.trim().take(7)
                hexInput = sanitized
                if (sanitized.isBlank() && allowFollowGlobal) {
                    onSelect(null)
                } else {
                    parseCardBgHexInput(sanitized)?.let { onSelect(it) }
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun CardBgPresetFlowRow(
    normalizedSelected: Long?,
    allowFollowGlobal: Boolean,
    presets: List<Pair<String, Long>>,
    accent: Color,
    trackColor: Color,
    textPrimary: Color,
    colors: GmoColors,
    onSelect: (Long?) -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (allowFollowGlobal) {
            CardBgFollowChip(
                selected = normalizedSelected == null,
                accent = accent,
                trackColor = trackColor,
                textPrimary = textPrimary,
                colors = colors,
                onClick = { onSelect(null) }
            )
        }
        presets.forEach { (label, presetHex) ->
            val normalizedPreset = normalizeOpaqueRgbHex(presetHex)
            CardBgPresetChip(
                label = label,
                hex = normalizedPreset,
                selected = normalizedSelected != null && normalizedSelected == normalizedPreset,
                accent = accent,
                trackColor = trackColor,
                textPrimary = textPrimary,
                colors = colors,
                onClick = { onSelect(normalizedPreset) }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun CardBgFollowChip(
    selected: Boolean,
    accent: Color,
    trackColor: Color,
    textPrimary: Color,
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val ringMod = if (selected) Modifier.border(1.dp, accent.copy(alpha = 0.44f), shape) else Modifier
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 30.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else trackColor)
            .then(ringMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = "跟随全局",
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.accentText else textPrimary
        )
    }
}

@NonRestartableComposable
@Composable
private fun CardBgPresetChip(
    label: String,
    hex: Long,
    selected: Boolean,
    accent: Color,
    trackColor: Color,
    textPrimary: Color,
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val ringMod = if (selected) Modifier.border(1.dp, accent.copy(alpha = 0.44f), shape) else Modifier
    Row(
        modifier = Modifier
            .heightIn(min = 30.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else trackColor)
            .then(ringMod)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(Color(hex))
                .border(0.6.dp, colors.hairline, CircleShape)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.accentText else textPrimary,
            maxLines = 1
        )
    }
}

@NonRestartableComposable
@Composable
private fun CardBgCustomHexRow(
    hexInput: String,
    previewHex: Long?,
    allowBlank: Boolean,
    accent: Color,
    trackColor: Color,
    textPrimary: Color,
    textSecondary: Color,
    colors: GmoColors,
    onHexChange: (String) -> Unit
) {
    val isInvalid = isCardBgHexInputInvalid(hexInput, allowBlank = allowBlank)
    val previewBg = previewHex?.let { Color(it) } ?: trackColor
    val previewFg = previewHex?.let { Color(contrastTextHexForCardBg(it)) } ?: textSecondary
    val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val invalidRing = if (isInvalid) Modifier.border(1.dp, colors.destructive, wellShape) else Modifier

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 38.dp, height = 34.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(previewBg)
                    .border(0.6.dp, if (isInvalid) colors.destructive else colors.hairline, RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Aa",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = previewFg
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 34.dp)
                    .clip(wellShape)
                    .background(trackColor)
                    .then(invalidRing)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("HEX", style = GmoTypography.hint, color = colors.textMuted, fontWeight = FontWeight.SemiBold)
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (hexInput.isEmpty()) {
                        Text("#1E3A5F", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = colors.textMuted)
                    }
                    BasicTextField(
                        value = hexInput,
                        onValueChange = onHexChange,
                        singleLine = true,
                        textStyle = TextStyle(color = textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (hexInput.isNotEmpty() && allowBlank) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable { onHexChange("") },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除色值",
                            tint = textSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
        if (isInvalid) {
            Text(
                text = "请输入 6 位色值，如 #1E3A5F",
                color = colors.destructive,
                style = GmoTypography.hint
            )
        }
    }
}
