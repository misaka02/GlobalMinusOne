package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.util.Locale

@Composable
internal fun DeclarativeNodeList(
    nodes: List<DeclarativeNode>,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        nodes.forEach { node ->
            DeclarativeNodeItem(
                node = node,
                ctx = ctx,
                colors = colors,
                isEditMode = isEditMode,
                onAction = onAction,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun DeclarativeNodeItem(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!DeclarativeTemplateEvaluator.evaluateCondition(node.visibleIf, ctx)) return
    val kind = node.type.trim().lowercase(Locale.ROOT)
    if (kind in INTERACTIVE_LEAF_TYPES) {
        RenderDeclarativeInteractiveLeaf(kind, node, ctx, colors, isEditMode, onAction, modifier)
        return
    }
    if (kind in CONTAINER_NODE_TYPES) {
        RenderDeclarativeContainerNode(kind, node, ctx, colors, isEditMode, onAction, modifier)
        return
    }
    when (kind) {
        "text" -> RenderTextNode(node, ctx, colors, modifier)
        "metric" -> RenderMetricNode(node, ctx, colors, modifier)
        "progress" -> RenderProgressNode(node, ctx, colors, modifier)
        "badge" -> RenderBadgeNode(node, ctx, colors, modifier)
        "button" -> RenderButtonNode(node, ctx, colors, isEditMode, onAction, modifier)
        "divider" -> HorizontalDivider(
            color = colors.trackColor.copy(alpha = 0.7f),
            modifier = modifier.padding(vertical = 2.dp)
        )
        "list" -> RenderListNode(node, ctx, colors, isEditMode, onAction, modifier)
    }
}

@Composable
private fun RenderDeclarativeContainerNode(
    kind: String,
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    when (kind) {
        "column" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier) {
            node.children.forEach { child ->
                DeclarativeNodeItem(child, ctx, colors, isEditMode, onAction, Modifier.fillMaxWidth())
            }
        }
        "row" -> Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
        ) {
            node.children.forEach { child ->
                val childType = child.type.trim().lowercase(Locale.ROOT)
                val childModifier = if (childType in WEIGHTED_ROW_TYPES) Modifier.weight(1f) else Modifier
                DeclarativeNodeItem(child, ctx, colors, isEditMode, onAction, childModifier)
            }
        }
        "grid" -> RenderDeclarativeGridNode(node, ctx, colors, isEditMode, onAction, modifier) {
                child, childCtx, childColors, edit, act, childMod ->
            DeclarativeNodeItem(child, childCtx, childColors, edit, act, childMod)
        }
    }
}

@Composable
private fun RenderTextNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    modifier: Modifier = Modifier
) {
    val content = DeclarativeTemplateEvaluator.renderText(node.text, ctx)
    Text(
        text = content,
        color = resolveToneColor(node.tone, colors, defaultColor = colors.textPrimary),
        fontSize = 12.sp,
        fontWeight = if (node.tone == "accent") FontWeight.SemiBold else FontWeight.Normal,
        maxLines = if (node.maxLines > 0) node.maxLines.coerceIn(1, 20) else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun RenderMetricNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val valueText = DeclarativeTemplateEvaluator.renderText(node.value, ctx).ifBlank { "--" }
    val unitText = DeclarativeTemplateEvaluator.renderText(node.unit, ctx)
    Column(modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = colors.textSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = if (unitText.isNotEmpty()) "$valueText $unitText" else valueText,
            color = resolveToneColor(node.tone, colors, defaultColor = colors.textPrimary),
            style = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RenderProgressNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val fraction = DeclarativeTemplateEvaluator.resolveProgress(node.progress, ctx)
    val barColor = resolveToneColor(node.tone, colors, defaultColor = colors.accent)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = colors.textSecondary,
                style = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
            color = barColor,
            trackColor = colors.trackColor
        )
    }
}

@Composable
private fun RenderBadgeNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.text.ifBlank { node.label }, ctx)
    if (label.isBlank()) {
        Spacer(modifier = modifier)
        return
    }
    val tint = resolveToneColor(node.tone, colors, defaultColor = colors.accent)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RenderButtonNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.label.ifBlank { node.text }, ctx).ifBlank { "操作" }
    val isAccent = node.tone == "accent"
    val bg = if (isAccent) colors.accent.copy(alpha = 0.18f) else colors.iconBackground
    val fg = if (isAccent) colors.accent else colors.textPrimary
    Surface(
        onClick = {
            if (!isEditMode) {
                node.action?.let { act -> onAction(act, ctx) }
            }
        },
        enabled = !isEditMode && node.action != null,
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(0.6.dp, colors.trackColor.copy(alpha = 0.7f)),
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Text(
                text = label,
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RenderListNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    val template = node.itemTemplate ?: return
    val elements = DeclarativeTemplateEvaluator.resolveList(node.items, ctx, node.maxItems)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier) {
        elements.forEach { element ->
            DeclarativeNodeItem(
                node = template,
                ctx = ctx.copy(item = element),
                colors = colors,
                isEditMode = isEditMode,
                onAction = onAction,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

internal fun resolveToneColor(tone: String, colors: CardColorPalette, defaultColor: Color): Color =
    when (tone.trim().lowercase(Locale.ROOT)) {
        "accent" -> colors.accent
        "muted" -> colors.textSecondary
        "warn" -> Color(0xFFD97706)
        "danger" -> Color(0xFFDC2626)
        "ok" -> Color(0xFF16A34A)
        else -> defaultColor
    }

private val CONTAINER_NODE_TYPES = setOf("column", "row", "grid")
private val WEIGHTED_ROW_TYPES = setOf("metric", "text", "progress", "button", "column", "input", "slider")
