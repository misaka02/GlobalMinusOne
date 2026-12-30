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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import java.io.File
import java.util.Locale

@NonRestartableComposable
@Composable
internal fun DeclarativeNodeList(
    nodes: List<DeclarativeNode>,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    cardDir: File? = null,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)? = null,
    manifest: CustomCardManifest? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        nodes.forEach { node ->
            DeclarativeNodeItem(
                node = node, ctx = ctx, colors = colors, isEditMode = isEditMode,
                onAction = onAction, cardDir = cardDir, onActionChain = onActionChain,
                modifier = Modifier.fillMaxWidth(), manifest = manifest
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun DeclarativeNodeItem(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    cardDir: File?,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier,
    manifest: CustomCardManifest? = null
) {
    if (!DeclarativeTemplateEvaluator.evaluateCondition(node.visibleIf, ctx)) return
    val kind = node.type.trim().lowercase(Locale.ROOT)
    val resolved = resolveNodeStyle(node, ctx, colors)
    if (kind in INTERACTIVE_LEAF_TYPES) {
        val styledMod = modifier.applyNodeBoxStyle(node, resolved, colors)
            .let { m -> if (kind == "icon") m.applyNodeClickable(node, ctx, isEditMode, onAction, onActionChain) else m }
        RenderDeclarativeInteractiveLeaf(kind, node, ctx, colors, isEditMode, onAction, styledMod, onActionChain)
        return
    }
    if (kind in CONTAINER_NODE_TYPES) {
        RenderDeclarativeContainerNode(
            kind, node, ctx, colors, resolved, isEditMode, onAction, cardDir, onActionChain, modifier, manifest
        )
        return
    }
    RenderDeclarativeLeafDisplayNode(
        kind = kind,
        node = node,
        ctx = ctx,
        colors = colors,
        resolved = resolved,
        isEditMode = isEditMode,
        onAction = onAction,
        cardDir = cardDir,
        onActionChain = onActionChain,
        modifier = modifier,
        manifest = manifest
    )
}

@NonRestartableComposable
@Composable
private fun RenderDeclarativeLeafDisplayNode(
    kind: String,
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    cardDir: File?,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier,
    manifest: CustomCardManifest? = null
) {
    val baseMod = modifier.applyNodeBoxStyle(node, resolved, colors)
    val clickMod = baseMod.applyNodeClickable(node, ctx, isEditMode, onAction, onActionChain)
    when (kind) {
        "text" -> RenderTextNode(node, ctx, colors, resolved, clickMod)
        "metric" -> RenderMetricNode(node, ctx, colors, resolved, clickMod)
        "progress" -> RenderProgressNode(node, ctx, colors, resolved, baseMod)
        "badge" -> RenderBadgeNode(node, ctx, colors, resolved, clickMod)
        "button" -> RenderButtonNode(node, ctx, colors, resolved, isEditMode, onAction, onActionChain, modifier)
        "divider" -> HorizontalDivider(
            color = colors.trackColor.copy(alpha = 0.7f),
            modifier = baseMod.padding(vertical = 2.dp)
        )
        "list" -> RenderListNode(node, ctx, colors, isEditMode, onAction, cardDir, onActionChain, baseMod, manifest)
        "spacer" -> RenderSpacerNode(node, modifier)
        "image" -> RenderImageNode(node, ctx, colors, cardDir, modifier, manifest)
        "tabs", "chips" -> RenderTabsOrChipsNode(node, ctx, colors, isEditMode, onAction, onActionChain, modifier)
        "countdown", "timer" -> RenderCountdownOrTimerNode(node, ctx, colors, resolved, baseMod)
        "sparkline" -> RenderSparklineNode(node, ctx, colors, resolved, baseMod)
        "bar_chart" -> RenderBarChartNode(node, ctx, colors, resolved, baseMod)
        "ring_progress" -> RenderRingProgressNode(node, ctx, colors, resolved, baseMod)
    }
}

@NonRestartableComposable
@Composable
private fun RenderDeclarativeContainerNode(
    kind: String,
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    cardDir: File?,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier,
    manifest: CustomCardManifest? = null
) {
    val gap = if (node.spacing >= 0) node.spacing else 4
    when (kind) {
        "card", "box" -> RenderCardOrBoxNode(
            kind, node, ctx, colors, resolved, isEditMode, onAction, onActionChain, modifier
        ) { child, cCtx, cMod ->
            DeclarativeNodeItem(child, cCtx, colors, isEditMode, onAction, cardDir, onActionChain, cMod, manifest)
        }
        "collapsible" -> RenderCollapsibleNode(node, ctx, colors, isEditMode, modifier) { child, cCtx, cMod ->
            DeclarativeNodeItem(child, cCtx, colors, isEditMode, onAction, cardDir, onActionChain, cMod, manifest)
        }
        "column" -> Column(
            verticalArrangement = resolveVerticalArrangement(node.justify, gap),
            horizontalAlignment = resolveHorizontalAlign(node.align),
            modifier = modifier.applyNodeBoxStyle(node, resolved, colors)
                .applyNodeClickable(node, ctx, isEditMode, onAction, onActionChain)
        ) {
            node.children.forEach { child ->
                DeclarativeNodeItem(
                    child, ctx, colors, isEditMode, onAction, cardDir, onActionChain, Modifier.fillMaxWidth(), manifest
                )
            }
        }
        "row" -> Row(
            horizontalArrangement = resolveHorizontalArrangement(node.justify, if (node.spacing >= 0) node.spacing else 6),
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier.applyNodeBoxStyle(node, resolved, colors)
                .applyNodeClickable(node, ctx, isEditMode, onAction, onActionChain)
        ) {
            node.children.forEach { child ->
                val childType = child.type.trim().lowercase(Locale.ROOT)
                val childModifier = when {
                    child.weight > 0f -> Modifier.weight(child.weight.coerceIn(0.1f, 10f))
                    childType in WEIGHTED_ROW_TYPES -> Modifier.weight(1f)
                    else -> Modifier
                }
                DeclarativeNodeItem(child, ctx, colors, isEditMode, onAction, cardDir, onActionChain, childModifier, manifest)
            }
        }
        "grid" -> RenderDeclarativeGridNode(node, ctx, colors, isEditMode, onAction, modifier) {
                child, childCtx, childColors, edit, act, childMod ->
            DeclarativeNodeItem(child, childCtx, childColors, edit, act, cardDir, onActionChain, childMod, manifest)
        }
    }
}

@NonRestartableComposable
@Composable
private fun RenderTextNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val content = DeclarativeTemplateEvaluator.renderText(node.text, ctx)
    val fontSize = (if (node.fontSize in 8..36) node.fontSize else 12).sp
    val defWeight = if (resolved.tone == "accent") FontWeight.SemiBold else FontWeight.Normal
    Text(
        text = content,
        color = resolved.textColor ?: resolveToneColor(resolved.tone, colors, defaultColor = colors.textPrimary),
        fontSize = fontSize,
        fontWeight = resolveNodeFontWeight(node.fontWeight, defWeight),
        textAlign = resolveNodeTextAlign(node.textAlign),
        maxLines = if (node.maxLines > 0) node.maxLines.coerceIn(1, 20) else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@NonRestartableComposable
@Composable
private fun RenderMetricNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val valueText = DeclarativeTemplateEvaluator.renderText(node.value, ctx).ifBlank { "--" }
    val unitText = DeclarativeTemplateEvaluator.renderText(node.unit, ctx)
    val fontSize = (if (node.fontSize in 10..36) node.fontSize else 14).sp
    Column(horizontalAlignment = resolveHorizontalAlign(node.align), modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(label, color = colors.textSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            text = if (unitText.isNotEmpty()) "$valueText $unitText" else valueText,
            color = resolved.textColor ?: resolveToneColor(resolved.tone, colors, defaultColor = colors.textPrimary),
            style = TextStyle(
                fontSize = fontSize,
                fontWeight = resolveNodeFontWeight(node.fontWeight, FontWeight.Bold),
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@NonRestartableComposable
@Composable
private fun RenderProgressNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val fraction = DeclarativeTemplateEvaluator.resolveProgress(node.progress, ctx)
    val barColor = resolved.textColor ?: resolveToneColor(resolved.tone, colors, defaultColor = colors.accent)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(
                text = label, color = colors.textSecondary,
                style = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
            color = barColor, trackColor = colors.trackColor
        )
    }
}

@NonRestartableComposable
@Composable
private fun RenderBadgeNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.text.ifBlank { node.label }, ctx)
    if (label.isBlank()) {
        Spacer(modifier = modifier)
        return
    }
    val tint = resolved.textColor ?: resolveToneColor(resolved.tone, colors, defaultColor = colors.accent)
    val bg = resolved.bgColor ?: tint.copy(alpha = 0.14f)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape((if (node.cornerRadius >= 0) node.cornerRadius else 6).coerceIn(2, 24).dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = label, color = tint, fontSize = (if (node.fontSize in 8..20) node.fontSize else 10).sp,
            fontWeight = resolveNodeFontWeight(node.fontWeight, FontWeight.Medium),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@NonRestartableComposable
@Composable
private fun RenderButtonNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val label = DeclarativeTemplateEvaluator.renderText(node.label.ifBlank { node.text }, ctx).ifBlank { "操作" }
    val isAccent = resolved.tone == "accent"
    val bg = resolved.bgColor ?: if (isAccent) colors.accent.copy(alpha = 0.18f) else colors.iconBackground
    val fg = resolved.textColor ?: if (isAccent) colors.accent else colors.textPrimary
    val list = collectNodeActions(node)
    val confirm = node.confirm.ifBlank { list.firstOrNull { it.confirm.isNotBlank() }?.confirm.orEmpty() }
    Surface(
        onClick = { if (!isEditMode) dispatchNodeActions(list, confirm, ctx, onAction, onActionChain) },
        enabled = !isEditMode && list.isNotEmpty(),
        shape = RoundedCornerShape((if (node.cornerRadius >= 0) node.cornerRadius else 8).coerceIn(2, 24).dp),
        color = bg,
        border = resolved.borderColor?.let { BorderStroke(0.6.dp, it) },
        modifier = modifier
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text(
                text = label, color = fg, fontSize = (if (node.fontSize in 9..22) node.fontSize else 11).sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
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
    cardDir: File?,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier,
    manifest: CustomCardManifest? = null
) {
    val template = node.itemTemplate ?: return
    val elements = DeclarativeTemplateEvaluator.resolveListItems(node, ctx)
    if (elements.isEmpty()) {
        val emptyMsg = DeclarativeTemplateEvaluator.renderText(node.emptyText, ctx)
        if (emptyMsg.isNotBlank()) {
            Box(modifier = modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(emptyMsg, color = colors.textSecondary, fontSize = 11.sp)
            }
        }
        return
    }
    val listMod = if (node.maxHeight > 0) {
        val listScroll = rememberScrollState()
        val gestureOwnership = LocalPanelGestureOwnership.current
        val canScrollList = !isEditMode && (listScroll.canScrollForward || listScroll.canScrollBackward)
        modifier.heightIn(max = node.maxHeight.coerceIn(40, 480).dp)
            .ownPanelScrollGestures(
                enabled = canScrollList,
                axis = PanelGestureAxis.Vertical,
                canScrollVertically = { dy -> if (dy < 0f) listScroll.canScrollForward else listScroll.canScrollBackward }
            )
            .verticalScroll(
                listScroll,
                enabled = canScrollList && !gestureOwnership.exclusiveVerticalActive,
                flingBehavior = rememberPanelFlingBehavior()
            )
    } else modifier
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = listMod) {
        elements.forEach { entry ->
            DeclarativeNodeItem(
                node = template,
                ctx = ctx.copy(item = entry.value, index = entry.displayIndex, sourceIndex = entry.sourceIndex),
                colors = colors,
                isEditMode = isEditMode,
                onAction = onAction,
                cardDir = cardDir,
                onActionChain = onActionChain,
                modifier = Modifier.fillMaxWidth(),
                manifest = manifest
            )
        }
    }
}

internal fun resolveToneColor(tone: String, colors: CardColorPalette, defaultColor: Color): Color =
    when (tone.trim().lowercase(Locale.ROOT)) {
        "accent" -> colors.accent
        "muted" -> colors.textSecondary
        "warn", "warning" -> Color(0xFFD97706)
        "danger", "error" -> Color(0xFFDC2626)
        "ok", "success" -> Color(0xFF16A34A)
        else -> defaultColor
    }

private val CONTAINER_NODE_TYPES = setOf("column", "row", "grid", "card", "box", "collapsible")
private val WEIGHTED_ROW_TYPES = setOf("metric", "text", "progress", "button", "column", "input", "slider", "card", "box")
