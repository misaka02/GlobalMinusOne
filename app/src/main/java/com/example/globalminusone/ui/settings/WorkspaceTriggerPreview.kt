package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import kotlin.math.roundToInt

@NonRestartableComposable @Composable
internal fun TriggerEdgeLivePreview(config: TriggerConfig, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val stripColor = if (config.touchVisible) primary.copy(alpha = config.touchAlpha.coerceIn(0.15f, 1f))
    else primary.copy(alpha = 0.25f)
    Surface(
        modifier = modifier.fillMaxWidth().height(126.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp)) {
            val wPx = constraints.maxWidth.toFloat()
            val hPx = constraints.maxHeight.toFloat()
            TriggerPreviewStrips(config, wPx, hPx, stripColor)
            TriggerPreviewCenterText(config, Modifier.align(Alignment.Center))
        }
    }
}

@NonRestartableComposable @Composable
private fun TriggerPreviewStrips(config: TriggerConfig, wPx: Float, hPx: Float, stripColor: Color) {
    val pos = config.triggerPosition
    val showHorizontal = config.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (pos == TriggerPosition.TOP || pos == TriggerPosition.BOTTOM)
    if (showHorizontal) {
        TriggerPreviewHorizontalStrip(pos == TriggerPosition.TOP, config, wPx, hPx, stripColor)
        return
    }
    if (pos == TriggerPosition.LEFT || pos == TriggerPosition.BOTH) {
        TriggerPreviewVerticalStrip(true, config, wPx, hPx, stripColor)
    }
    if (pos == TriggerPosition.RIGHT || pos == TriggerPosition.BOTH) {
        TriggerPreviewVerticalStrip(false, config, wPx, hPx, stripColor)
    }
}

@NonRestartableComposable @Composable
private fun TriggerPreviewCenterText(config: TriggerConfig, modifier: Modifier = Modifier) {
    val modeHint = if (config.touchVisible) "触发条可见" else "隐形触发区"
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${config.triggerWay.label} · ${config.triggerPosition.label}", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface)
        Text("$modeHint · 阈值 ${config.minimumSwipeDistanceDp}dp", fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@NonRestartableComposable @Composable
private fun TriggerPreviewVerticalStrip(
    left: Boolean,
    config: TriggerConfig,
    wPx: Float,
    hPx: Float,
    color: Color
) {
    val density = LocalDensity.current
    val thickPx = (wPx * (config.touchWidthPercent.coerceIn(1, 20) / 100f))
        .coerceIn(with(density) { 4.dp.toPx() }, wPx * 0.25f)
    val lengthPx = (hPx * (config.touchHeightPercent.coerceIn(5, 100) / 100f))
        .coerceIn(with(density) { 14.dp.toPx() }, hPx)
    val spanPx = (hPx - lengthPx).coerceAtLeast(0f)
    val insetPx = if (config.triggerWay == TriggerWay.SIDE_PULLDOWN && config.sidePullHorizontalOffsetDp >= 0) {
        with(density) { (config.sidePullHorizontalOffsetDp / 3f).dp.toPx() }.coerceIn(0f, wPx * 0.25f)
    } else 0f
    val xPx = if (left) insetPx else (wPx - thickPx - insetPx).coerceAtLeast(0f)
    val yPx = spanPx * (config.touchOffsetPercent.coerceIn(0, 100) / 100f)
    Box(
        Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .size(with(density) { thickPx.toDp() }, with(density) { lengthPx.toDp() })
            .clip(RoundedCornerShape(999.dp))
            .background(color)
    )
}

@NonRestartableComposable @Composable
private fun TriggerPreviewHorizontalStrip(
    top: Boolean,
    config: TriggerConfig,
    wPx: Float,
    hPx: Float,
    color: Color
) {
    val density = LocalDensity.current
    val lengthPx = (wPx * (config.touchHeightPercent.coerceIn(5, 100) / 100f))
        .coerceIn(with(density) { 20.dp.toPx() }, wPx)
    val thickPx = (hPx * (config.touchWidthPercent.coerceIn(1, 20) / 100f))
        .coerceIn(with(density) { 4.dp.toPx() }, hPx * 0.25f)
    val spanPx = (wPx - lengthPx).coerceAtLeast(0f)
    val xPx = spanPx * (config.touchOffsetPercent.coerceIn(0, 100) / 100f)
    val yPx = if (top) 0f else (hPx - thickPx).coerceAtLeast(0f)
    Box(
        Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .size(with(density) { lengthPx.toDp() }, with(density) { thickPx.toDp() })
            .clip(RoundedCornerShape(999.dp))
            .background(color)
    )
}

@NonRestartableComposable @Composable
internal fun SuspensionBallLivePreview(config: SuspensionBallConfig, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val ballDp = (config.radiusDp * 0.72f).coerceIn(14f, 44f).dp
    Surface(
        modifier = modifier.fillMaxWidth().height(116.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(ballDp)
                        .clip(CircleShape)
                        .background(primary.copy(alpha = config.alpha.coerceIn(0.15f, 1f)))
                        .border(1.2.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f), CircleShape)
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("悬浮球半径 ${config.radiusDp}dp · ${(config.alpha * 100).toInt()}%",
                    fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(formatBallPreviewTags(config), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun formatBallPreviewTags(config: SuspensionBallConfig): String = buildList {
    add(config.interactionMode.label)
    add(if (config.positionLocked) "位置已锁定" else if (config.snapToEdge) "长按可拖·贴边" else "长按可拖·自由")
    if (config.breatheMode) add("呼吸 ${config.breatheFrequencySeconds.coerceIn(1, 5)}s")
    if (config.autoFadeSeconds > 0) add("渐隐 ${config.autoFadeSeconds}s")
    if (config.mouseMode) add("鼠标 ${config.mouseSpeed}")
}.joinToString(" · ")
