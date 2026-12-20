package com.example.globalminusone.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
            Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = textSecondary)
        }
        CardBgPresetFlowRow(
            normalizedSelected = normalizedSelected,
            allowFollowGlobal = allowFollowGlobal,
            presets = presets,
            accent = accent,
            trackColor = trackColor,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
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

@Suppress("LongParameterList")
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
    textSecondary: Color,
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
                textSecondary = textSecondary,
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
                textSecondary = textSecondary,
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
    textSecondary: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else trackColor,
        border = BorderStroke(
            width = if (selected) 1.3.dp else 0.7.dp,
            color = if (selected) accent else textSecondary.copy(alpha = 0.25f)
        )
    ) {
        Text(
            text = "跟随全局",
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) accent else textPrimary,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun CardBgPresetChip(
    label: String,
    hex: Long,
    selected: Boolean,
    accent: Color,
    trackColor: Color,
    textPrimary: Color,
    textSecondary: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else trackColor,
        border = BorderStroke(
            width = if (selected) 1.3.dp else 0.7.dp,
            color = if (selected) accent else textSecondary.copy(alpha = 0.25f)
        ),
        modifier = Modifier.semantics {
            contentDescription = label
            this.selected = selected
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(Color(hex))
                    .border(0.8.dp, textSecondary.copy(alpha = 0.45f), CircleShape)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) accent else textPrimary,
                maxLines = 1
            )
        }
    }
}

@Suppress("LongParameterList")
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
    onHexChange: (String) -> Unit
) {
    val isInvalid = isCardBgHexInputInvalid(hexInput, allowBlank = allowBlank)
    val previewBg = previewHex?.let { Color(it) } ?: trackColor
    val previewFg = previewHex?.let { Color(contrastTextHexForCardBg(it)) } ?: textSecondary
    val borderColor = if (isInvalid) MaterialTheme.colorScheme.error else textSecondary.copy(alpha = 0.35f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 42.dp, height = 38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(previewBg)
                .border(1.dp, borderColor, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Aa",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = previewFg
            )
        }
        OutlinedTextField(
            value = hexInput,
            onValueChange = onHexChange,
            singleLine = true,
            isError = isInvalid,
            label = { Text("自定义 HEX (#RRGGBB)", fontSize = 11.sp) },
            placeholder = { Text("#1E3A5F", fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
            supportingText = if (isInvalid) {
                { Text("请输入 6 位色值，如 #1E3A5F", fontSize = 10.sp) }
            } else null,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = textPrimary,
                unfocusedTextColor = textPrimary,
                focusedBorderColor = accent,
                unfocusedBorderColor = textSecondary.copy(alpha = 0.35f),
                focusedLabelColor = accent,
                unfocusedLabelColor = textSecondary,
                cursorColor = accent
            ),
            modifier = Modifier.weight(1f)
        )
    }
}
