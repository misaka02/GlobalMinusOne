package com.example.globalminusone.ui.panel.customcard

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import com.example.globalminusone.data.customcard.parseTargetEpochMs
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import androidx.compose.foundation.gestures.Orientation
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@NonRestartableComposable
@Composable
internal fun RenderCardOrBoxNode(
    kind: String,
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier,
    renderChild: @Composable (DeclarativeNode, DeclarativeEvalContext, Modifier) -> Unit
) {
    val defaultBg = if (kind == "card") colors.iconBackground.copy(alpha = 0.58f) else null
    val defaultRad = if (kind == "card") 10 else 0
    val defaultPad = if (kind == "card" && node.padding < 0 && node.paddingH < 0) 8 else -1
    val actions = collectNodeActions(node)
    val confirm = node.confirm.ifBlank { actions.firstOrNull { it.confirm.isNotBlank() }?.confirm.orEmpty() }
    val boxedNode = node.copy(padding = if (node.padding >= 0) node.padding else defaultPad)
    val baseMod = modifier
        .applyNodeBoxStyle(boxedNode, resolved, colors, defaultBg, defaultRad)
        .let { m ->
            if (!isEditMode && actions.isNotEmpty()) {
                m.clickable { dispatchNodeActions(actions, confirm, ctx, onAction, onActionChain) }
            } else {
                m
            }
        }
    Column(
        verticalArrangement = resolveVerticalArrangement(node.justify, if (node.spacing >= 0) node.spacing else 4),
        horizontalAlignment = resolveHorizontalAlign(node.align),
        modifier = baseMod
    ) {
        node.children.forEach { child ->
            renderChild(child, ctx, Modifier.fillMaxWidth())
        }
    }
}

@NonRestartableComposable
@Composable
internal fun RenderSpacerNode(node: DeclarativeNode, modifier: Modifier = Modifier) {
    var m = modifier
    if (node.width > 0) m = m.width(node.width.coerceIn(1, 300).dp)
    if (node.height > 0) m = m.height(node.height.coerceIn(1, 300).dp)
    if (node.width <= 0 && node.height <= 0) m = m.size(6.dp)
    Spacer(modifier = m)
}

internal val LocalCustomCardImageRefreshNonce = androidx.compose.runtime.compositionLocalOf { 0 }

@NonRestartableComposable
@Composable
internal fun RenderImageNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    cardDir: File?,
    modifier: Modifier = Modifier,
    manifest: CustomCardManifest? = null
) {
    val rawSrc = DeclarativeTemplateEvaluator.renderText(node.value.ifBlank { node.items }, ctx).trim()
    val permKey = manifest?.let { Triple(it.id, it.parsedPermissions(), it.normalizedDomains()) }
    val refreshNonce = LocalCustomCardImageRefreshNonce.current
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = rawSrc, key2 = cardDir to refreshNonce, key3 = permKey) {
        value = if (rawSrc.isEmpty()) null else CustomCardImageLoader.loadCardImage(
            rawSrc, cardDir, manifest, forceRefresh = refreshNonce > 0
        )
    }
    val radius = (if (node.cornerRadius >= 0) node.cornerRadius else 8).coerceIn(0, 32).dp
    val boxMod = modifier
        .let { m -> if (node.width > 0) m.width(node.width.coerceIn(16, 400).dp) else m.fillMaxWidth() }
        .height((if (node.height > 0) node.height else 84).coerceIn(16, 360).dp)
        .clip(RoundedCornerShape(radius))
    val currentBmp = bmp
    if (currentBmp != null) {
        Image(
            bitmap = currentBmp.asImageBitmap(),
            contentDescription = node.label,
            contentScale = resolveDeclarativeImageScale(node.scale),
            modifier = boxMod
        )
    } else {
        Surface(shape = RoundedCornerShape(radius), color = colors.iconBackground.copy(alpha = 0.55f), modifier = boxMod) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Image, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
            }
        }
    }
}

internal fun resolveDeclarativeImageScale(scale: String): ContentScale =
    when (scale.trim().lowercase(Locale.ROOT)) {
        "fit" -> ContentScale.Fit
        "fill" -> ContentScale.FillBounds
        else -> ContentScale.Crop
    }

internal fun computeSafeImageSampleSize(
    width: Int,
    height: Int,
    maxSidePx: Int = CustomCardImageLoader.MAX_DECODE_SIDE_PX,
    maxPixels: Long = CustomCardImageLoader.MAX_RAW_IMAGE_PIXELS
): Int? = CustomCardImageLoader.computeSafeImageSampleSize(width, height, maxSidePx, maxPixels)

@Composable
internal fun RenderTabsOrChipsNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val activeVal = DeclarativeTemplateEvaluator.renderText(
        node.value.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" },
        ctx
    ).ifBlank { node.options.firstOrNull()?.value.orEmpty() }
    val chipScroll = rememberScrollState()
    val canScrollHorizontally = shouldEnableChildHorizontalScroll(!isEditMode, chipScroll.maxValue)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth()
            .ownPanelScrollGestures(enabled = canScrollHorizontally, axis = PanelGestureAxis.Horizontal)
            .horizontalScroll(
                chipScroll,
                enabled = canScrollHorizontally,
                flingBehavior = rememberPanelFlingBehavior(Orientation.Horizontal)
            )
    ) {
        node.options.forEach { opt ->
            TabsOrChipsPill(
                label = DeclarativeTemplateEvaluator.renderText(opt.label, ctx),
                selected = activeVal == opt.value,
                colors = colors,
                enabled = !isEditMode,
                onClick = {
                    val actions = buildList {
                        if (node.key.isNotBlank()) {
                            add(DeclarativeAction(type = "storage_set", key = node.key, value = opt.value))
                        }
                        node.action?.let(::add)
                        addAll(node.actions)
                    }
                    dispatchNodeActions(actions, "", ctx.copy(inputValue = opt.value), onAction, onActionChain)
                }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun TabsOrChipsPill(
    label: String,
    selected: Boolean,
    colors: CardColorPalette,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) colors.accent else colors.iconBackground.copy(alpha = 0.72f)
    val fg = if (selected) com.example.globalminusone.ui.panel.contrastForegroundColor(colors.accent) else colors.textPrimary
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = bg
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
internal fun RenderCountdownOrTimerNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    resolved: DeclarativeResolvedStyle,
    modifier: Modifier = Modifier
) {
    val panelOpen = LocalPanelOpen.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(panelOpen) {
        if (!panelOpen) return@LaunchedEffect
        while (isActive) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val rawTarget = DeclarativeTemplateEvaluator.renderText(
        node.targetMs.ifBlank { node.value.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" } },
        ctx
    ).trim()
    val targetEpochMs = parseTargetEpochMs(rawTarget)
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val timeText = resolveCountdownOrTimerText(node.type, targetEpochMs, nowMs)
    val fg = resolved.textColor ?: resolveToneColor(resolved.tone, colors, colors.accent)
    val fontSize = (if (node.fontSize in 8..36) node.fontSize else 18).sp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = modifier) {
        if (label.isNotEmpty()) Text(label, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(timeText, color = fg, style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"))
    }
}

internal fun resolveCountdownOrTimerText(nodeType: String, targetEpochMs: Long, nowMs: Long): String {
    val isTimer = nodeType.trim().equals("timer", ignoreCase = true)
    val isEpoch = targetEpochMs > 1_000_000_000L
    if (!isTimer && isEpoch && targetEpochMs <= nowMs) return "已结束"
    val displaySec = when {
        !isEpoch -> targetEpochMs.coerceAtLeast(0L)
        isTimer -> ((nowMs - targetEpochMs) / 1000L).coerceAtLeast(0L)
        else -> (targetEpochMs - nowMs + 999L) / 1000L
    }
    return formatClockSec(displaySec)
}

private fun formatClockSec(sec: Long): String {
    val days = sec / 86_400L
    val rem = sec % 86_400L
    val h = rem / 3600L
    val m = (rem % 3600L) / 60L
    val s = rem % 60L
    return when {
        days > 0L -> String.format(Locale.ROOT, "%d天 %02d:%02d:%02d", days, h, m, s)
        h > 0L -> String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s)
        else -> String.format(Locale.ROOT, "%02d:%02d", m, s)
    }
}

@Composable
internal fun RenderCollapsibleNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    modifier: Modifier = Modifier,
    renderChild: @Composable (DeclarativeNode, DeclarativeEvalContext, Modifier) -> Unit
) {
    val initExpanded = if (node.expanded.isNotBlank()) DeclarativeTemplateEvaluator.evaluateCondition(node.expanded, ctx) else false
    var expanded by remember(node.label) { mutableStateOf(initExpanded) }
    val title = DeclarativeTemplateEvaluator.renderText(node.label.ifBlank { node.text }, ctx).ifBlank { "详情" }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp)
        ) {
            Text(title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(
                if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
        AnimatedVisibility(visible = expanded || isEditMode) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                node.children.forEach { child -> renderChild(child, ctx, Modifier.fillMaxWidth()) }
            }
        }
    }
}
