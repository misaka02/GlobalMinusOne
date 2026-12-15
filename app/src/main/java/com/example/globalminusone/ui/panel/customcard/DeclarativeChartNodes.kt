package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.formatExprNum
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import kotlin.math.max

@NonRestartableComposable
@Composable
internal fun RenderSparklineNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val series = DeclarativeTemplateEvaluator.resolveNumericSeries(node.values.ifBlank { node.items }, ctx)
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val accent = resolved.textColor ?: resolveToneColor(resolved.tone, colors, colors.accent)
    val minVal = series.minOrNull() ?: 0f
    val maxVal = series.maxOrNull() ?: 0f
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        ChartHeaderRow(label, series, minVal, maxVal, colors)
        Canvas(modifier = Modifier.fillMaxWidth().height((node.height.takeIf { it > 0 } ?: 42).coerceIn(20, 180).dp)) {
            if (series.isEmpty()) return@Canvas
            val range = max(maxVal - minVal, 1e-4f)
            val stepX = if (series.size <= 1) size.width else size.width / (series.size - 1).toFloat()
            val linePath = Path()
            val fillPath = Path()
            series.forEachIndexed { idx, v ->
                val x = idx * stepX
                val y = size.height - ((v - minVal) / range) * (size.height - 6f) - 3f
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, size.height)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            val lastX = if (series.size <= 1) size.width else (series.size - 1) * stepX
            fillPath.lineTo(lastX, size.height)
            fillPath.close()
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.02f)))
            )
            drawPath(path = linePath, color = accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@NonRestartableComposable
@Composable
internal fun RenderBarChartNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val series = DeclarativeTemplateEvaluator.resolveNumericSeries(node.values.ifBlank { node.items }, ctx)
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val accent = resolved.textColor ?: resolveToneColor(resolved.tone, colors, colors.accent)
    val maxVal = (series.maxOrNull() ?: 0f).coerceAtLeast(1e-4f)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        ChartHeaderRow(label, series, 0f, maxVal, colors)
        Canvas(modifier = Modifier.fillMaxWidth().height((node.height.takeIf { it > 0 } ?: 44).coerceIn(20, 180).dp)) {
            if (series.isEmpty()) return@Canvas
            val gapPx = 3.dp.toPx()
            val totalGap = gapPx * (series.size - 1).coerceAtLeast(0)
            val barW = ((size.width - totalGap) / series.size).coerceAtLeast(2f)
            series.forEachIndexed { idx, v ->
                val ratio = (v.coerceAtLeast(0f) / maxVal).coerceIn(0.06f, 1f)
                val barH = ratio * size.height
                drawRoundRect(
                    color = accent.copy(alpha = 0.85f),
                    topLeft = Offset(idx * (barW + gapPx), size.height - barH),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun RenderRingProgressNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val fraction = DeclarativeTemplateEvaluator.resolveProgress(node.progress.ifBlank { node.value }, ctx)
    val centerText = DeclarativeTemplateEvaluator.renderText(node.text.ifBlank { "${(fraction * 100).toInt()}%" }, ctx)
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val accent = resolved.textColor ?: resolveToneColor(resolved.tone, colors, colors.accent)
    val ringSize = (node.width.takeIf { it > 0 } ?: 54).coerceIn(32, 120).dp
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(ringSize)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeW = 5.dp.toPx()
                val arcSize = Size(size.width - strokeW, size.height - strokeW)
                val topLeft = Offset(strokeW / 2f, strokeW / 2f)
                drawArc(colors.trackColor, 0f, 360f, false, topLeft, arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
                drawArc(accent, -90f, 360f * fraction, false, topLeft, arcSize, style = Stroke(strokeW, cap = StrokeCap.Round))
            }
            Text(
                centerText,
                color = colors.textPrimary,
                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                maxLines = 1
            )
        }
        if (label.isNotEmpty()) {
            Text(label, color = colors.textSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@NonRestartableComposable
@Composable
private fun ChartHeaderRow(label: String, series: List<Float>, minVal: Float, maxVal: Float, colors: CardColorPalette) {
    if (label.isEmpty() && series.isEmpty()) return
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = colors.textSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (series.isNotEmpty()) {
            val stats = "${formatExprNum(minVal.toDouble())}..${formatExprNum(maxVal.toDouble())}"
            Text(stats, color = colors.textSecondary, style = TextStyle(fontSize = 9.5.sp, fontFeatureSettings = "tnum"))
        }
    }
}
