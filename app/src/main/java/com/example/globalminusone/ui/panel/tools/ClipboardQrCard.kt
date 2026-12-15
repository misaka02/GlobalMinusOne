package com.example.globalminusone.ui.panel.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ClipboardRecord
import com.example.globalminusone.data.policy.CompactQrEncoder
import com.example.globalminusone.data.policy.QrMatrix
import com.example.globalminusone.ui.panel.cards.ClipboardTextAccess
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalIsEditMode
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll

@Composable
internal fun ClipboardQrCardContent(
    history: List<ClipboardRecord>,
    clipboardAccess: ClipboardTextAccess
) {
    val palette = LocalCardColors.current
    var activeText by remember { mutableStateOf("") }

    LaunchedEffect(history) {
        val currentClip = clipboardAccess.readCurrentClipboardText()?.trim().orEmpty()
        if (currentClip.isNotEmpty()) {
            activeText = currentClip
        } else if (activeText.isEmpty()) {
            activeText = history.firstOrNull { it.text.isNotBlank() }?.text?.trim().orEmpty()
        }
    }

    val matrix = remember(activeText) { CompactQrEncoder.encode(activeText) }

    Column(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        QrHeaderBar(
            activeText = activeText,
            accent = palette.accent,
            textSecondary = palette.textSecondary,
            onRefresh = {
                val fresh = clipboardAccess.readCurrentClipboardText()?.trim().orEmpty()
                if (fresh.isNotEmpty()) activeText = fresh
            }
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            QrCodePreviewBox(matrix = matrix, activeText = activeText, textSecondary = palette.textSecondary)
        }
        if (history.isNotEmpty()) {
            QrHistoryChipsRow(
                history = history,
                activeText = activeText,
                accent = palette.accent,
                textPrimary = palette.textPrimary,
                onSelect = { activeText = it }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun QrHeaderBar(
    activeText: String,
    accent: Color,
    textSecondary: Color,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = activeText.ifEmpty { "剪贴板为空" },
            color = textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "读取剪贴板",
            color = accent,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(accent.copy(alpha = 0.14f))
                .clickable(onClick = onRefresh)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun QrHistoryChipsRow(
    history: List<ClipboardRecord>,
    activeText: String,
    accent: Color,
    textPrimary: Color,
    onSelect: (String) -> Unit
) {
    val scroll = rememberScrollState()
    val scrollEnabled = shouldEnableChildHorizontalScroll(!LocalIsEditMode.current, scroll.maxValue)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .ownPanelScrollGestures(scrollEnabled, axis = PanelGestureAxis.Horizontal)
            .horizontalScroll(scroll, enabled = scrollEnabled),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        history.take(5).forEach { rec ->
            val trimmed = rec.text.trim()
            val selected = trimmed == activeText
            val chipBg = if (selected) accent.copy(alpha = 0.16f) else textPrimary.copy(alpha = 0.08f)
            val chipBorder = if (selected) accent else textPrimary.copy(alpha = 0.14f)
            Text(
                text = trimmed.replace('\n', ' ').take(16),
                color = if (selected) accent else textPrimary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 110.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(chipBg)
                    .border(0.6.dp, chipBorder, RoundedCornerShape(6.dp))
                    .clickable { onSelect(trimmed) }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun QrCodePreviewBox(matrix: QrMatrix?, activeText: String, textSecondary: Color) {
    if (matrix == null) {
        val hint = if (activeText.isEmpty()) "请先复制链接或文本，再点「读取剪贴板」" else "内容超过 271 字节，请缩短文本后再生成"
        Text(text = hint, color = textSecondary, fontSize = 11.5.sp, textAlign = TextAlign.Center)
        return
    }
    Box(
        modifier = Modifier
            .aspectRatio(1f, matchHeightConstraintsFirst = true)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White)
            .padding(8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cell = minOf(size.width, size.height) / matrix.size.toFloat()
            val offsetX = (size.width - cell * matrix.size) / 2f
            val offsetY = (size.height - cell * matrix.size) / 2f
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix.get(x, y)) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(offsetX + x * cell, offsetY + y * cell),
                            size = Size(cell + 0.5f, cell + 0.5f)
                        )
                    }
                }
            }
        }
    }
}
