package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.util.Locale

internal data class DeclarativeResolvedStyle(
    val tone: String,
    val textColor: Color?,
    val bgColor: Color?,
    val borderColor: Color?
)

internal fun resolveNodeStyle(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette
): DeclarativeResolvedStyle {
    val hit = node.toneIf.firstOrNull { rule ->
        rule.condition.isNotBlank() && DeclarativeTemplateEvaluator.evaluateCondition(rule.condition, ctx)
    }
    val effectiveTone = hit?.tone?.takeIf { it.isNotBlank() } ?: node.tone
    val textRaw = hit?.textColor?.takeIf { it.isNotBlank() } ?: node.textColor
    val bgRaw = hit?.bgColor?.takeIf { it.isNotBlank() } ?: node.bgColor
    return DeclarativeResolvedStyle(
        tone = effectiveTone,
        textColor = resolveColorTokenOrHex(textRaw, colors),
        bgColor = resolveColorTokenOrHex(bgRaw, colors),
        borderColor = resolveColorTokenOrHex(node.borderColor, colors)
    )
}

internal object DeclarativeStyleResolver {
    val colorTokens: Map<String, (CardColorPalette) -> Color> = mapOf(
        "surface" to { it.iconBackground.copy(alpha = 0.72f) },
        "surfacehigh" to { it.iconBackground },
        "accentsoft" to { it.accent.copy(alpha = 0.14f) },
        "oksoft" to { Color(0xFF16A34A).copy(alpha = 0.14f) },
        "warnsoft" to { Color(0xFFD97706).copy(alpha = 0.14f) },
        "dangersoft" to { Color(0xFFDC2626).copy(alpha = 0.14f) },
        "accent" to { it.accent },
        "ok" to { Color(0xFF16A34A) },
        "success" to { Color(0xFF16A34A) },
        "warn" to { Color(0xFFD97706) },
        "warning" to { Color(0xFFD97706) },
        "danger" to { Color(0xFFDC2626) },
        "error" to { Color(0xFFDC2626) },
        "muted" to { it.textSecondary }
    )
}

internal fun resolveColorTokenOrHex(raw: String, colors: CardColorPalette): Color? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val mapped = DeclarativeStyleResolver.colorTokens[clean.lowercase(Locale.ROOT)]?.invoke(colors)
    return mapped ?: parseHexColor(clean)
}

private fun parseHexColor(clean: String): Color? {
    if (!clean.startsWith("#")) return null
    val hex = clean.substring(1)
    val argb = when (hex.length) {
        6 -> hex.toLongOrNull(16)?.or(0xFF000000L)
        8 -> hex.toLongOrNull(16)
        else -> null
    } ?: return null
    return Color(argb.toInt())
}

internal fun Modifier.applyNodeBoxStyle(
    node: DeclarativeNode,
    resolved: DeclarativeResolvedStyle,
    colors: CardColorPalette,
    defaultBg: Color? = null,
    defaultRadiusDp: Int = 0
): Modifier = applyNodeDimensions(node)
    .applyNodeSurface(node, resolved, colors, defaultBg, defaultRadiusDp)
    .applyNodePadding(node)

private fun Modifier.applyNodeDimensions(node: DeclarativeNode): Modifier {
    var m = this
    if (node.width > 0) m = m.width(node.width.coerceIn(1, 600).dp)
    if (node.height > 0) m = m.height(node.height.coerceIn(1, 600).dp)
    if (node.maxHeight > 0) m = m.heightIn(max = node.maxHeight.coerceIn(24, 600).dp)
    return m
}

private fun Modifier.applyNodeSurface(
    node: DeclarativeNode,
    resolved: DeclarativeResolvedStyle,
    colors: CardColorPalette,
    defaultBg: Color?,
    defaultRadiusDp: Int
): Modifier {
    var m = this
    val radius = (if (node.cornerRadius >= 0) node.cornerRadius else defaultRadiusDp).coerceIn(0, 32)
    val bg = resolved.bgColor ?: defaultBg
    if (radius > 0) m = m.clip(RoundedCornerShape(radius.dp))
    if (bg != null) m = m.background(bg)
    if (node.borderWidth > 0f || resolved.borderColor != null) {
        val bw = (if (node.borderWidth > 0f) node.borderWidth else 0.75f).coerceIn(0.5f, 4f).dp
        val bc = resolved.borderColor ?: colors.trackColor.copy(alpha = 0.7f)
        m = m.border(bw, bc, RoundedCornerShape(radius.dp))
    }
    return m
}

private fun Modifier.applyNodePadding(node: DeclarativeNode): Modifier {
    val padH = if (node.paddingH >= 0) node.paddingH else node.padding
    val padV = if (node.paddingV >= 0) node.paddingV else node.padding
    return if (padH >= 0 || padV >= 0) {
        padding(horizontal = padH.coerceIn(0, 32).dp, vertical = padV.coerceIn(0, 32).dp)
    } else {
        this
    }
}

internal fun Modifier.applyNodeClickable(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?
): Modifier {
    val list = collectNodeActions(node)
    if (isEditMode || list.isEmpty()) return this
    val confirm = node.confirm.ifBlank { list.firstOrNull { it.confirm.isNotBlank() }?.confirm.orEmpty() }
    return this.clickable {
        dispatchNodeActions(list, confirm, ctx, onAction, onActionChain)
    }
}

internal fun collectNodeActions(node: DeclarativeNode): List<DeclarativeAction> =
    listOfNotNull(node.action) + node.actions

internal fun dispatchNodeActions(
    actions: List<DeclarativeAction>,
    confirm: String,
    ctx: DeclarativeEvalContext,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?
) {
    if (actions.isEmpty()) return
    if (onActionChain != null) {
        onActionChain(actions, confirm, ctx)
    } else {
        actions.forEach { act -> onAction(act, ctx) }
    }
}

internal fun resolveNodeFontWeight(raw: String, fallback: FontWeight): FontWeight =
    when (raw.trim().lowercase(Locale.ROOT)) {
        "normal" -> FontWeight.Normal
        "medium" -> FontWeight.Medium
        "semibold" -> FontWeight.SemiBold
        "bold" -> FontWeight.Bold
        else -> fallback
    }

internal fun resolveNodeTextAlign(raw: String): TextAlign =
    when (raw.trim().lowercase(Locale.ROOT)) {
        "center" -> TextAlign.Center
        "end", "right" -> TextAlign.End
        else -> TextAlign.Start
    }

internal fun resolveHorizontalAlign(raw: String): Alignment.Horizontal =
    when (raw.trim().lowercase(Locale.ROOT)) {
        "center" -> Alignment.CenterHorizontally
        "end", "right" -> Alignment.End
        else -> Alignment.Start
    }

internal fun resolveHorizontalArrangement(justify: String, spacingDp: Int): Arrangement.Horizontal {
    val gap = spacingDp.coerceIn(0, 24).dp
    return when (justify.trim().lowercase(Locale.ROOT)) {
        "between" -> Arrangement.SpaceBetween
        "around" -> Arrangement.SpaceAround
        "center" -> Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
        "end" -> Arrangement.spacedBy(gap, Alignment.End)
        else -> Arrangement.spacedBy(gap)
    }
}

internal fun resolveVerticalArrangement(justify: String, spacingDp: Int): Arrangement.Vertical {
    val gap = spacingDp.coerceIn(0, 24).dp
    return when (justify.trim().lowercase(Locale.ROOT)) {
        "between" -> Arrangement.SpaceBetween
        "around" -> Arrangement.SpaceAround
        "center" -> Arrangement.spacedBy(gap, Alignment.CenterVertically)
        "end" -> Arrangement.spacedBy(gap, Alignment.Bottom)
        else -> Arrangement.spacedBy(gap)
    }
}
