package com.example.globalminusone.ui.panel.customcard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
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
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.parseTargetEpochMs
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private const val MAX_INLINE_IMAGE_BYTES = 256 * 1024
private const val MAX_DECODE_SIDE_PX = 1024
private const val MAX_RAW_IMAGE_SIDE_PX = 8192
private const val MAX_RAW_IMAGE_PIXELS = 36_000_000L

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

@Composable
internal fun RenderSpacerNode(node: DeclarativeNode, modifier: Modifier = Modifier) {
    var m = modifier
    if (node.width > 0) m = m.width(node.width.coerceIn(1, 300).dp)
    if (node.height > 0) m = m.height(node.height.coerceIn(1, 300).dp)
    if (node.width <= 0 && node.height <= 0) m = m.size(6.dp)
    Spacer(modifier = m)
}

@Composable
internal fun RenderImageNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    cardDir: File?,
    modifier: Modifier = Modifier
) {
    val rawSrc = DeclarativeTemplateEvaluator.renderText(node.value.ifBlank { node.items }, ctx).trim()
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = rawSrc, key2 = cardDir) {
        value = if (rawSrc.isEmpty()) null else withContext(Dispatchers.IO) { decodeCardImageSafely(rawSrc, cardDir) }
    }
    val radius = (if (node.cornerRadius >= 0) node.cornerRadius else 8).coerceIn(0, 32).dp
    val boxMod = modifier
        .let { m -> if (node.width > 0) m.width(node.width.coerceIn(16, 400).dp) else m.fillMaxWidth() }
        .height((if (node.height > 0) node.height else 84).coerceIn(16, 360).dp)
        .clip(RoundedCornerShape(radius))
    val currentBmp = bmp
    if (currentBmp != null) {
        val scale = if (node.scale.equals("fit", ignoreCase = true)) ContentScale.Fit else ContentScale.Crop
        Image(bitmap = currentBmp.asImageBitmap(), contentDescription = node.label, contentScale = scale, modifier = boxMod)
    } else {
        Surface(shape = RoundedCornerShape(radius), color = colors.iconBackground.copy(alpha = 0.55f), modifier = boxMod) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Image, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
            }
        }
    }
}

internal fun computeSafeImageSampleSize(
    width: Int,
    height: Int,
    maxSidePx: Int = MAX_DECODE_SIDE_PX,
    maxPixels: Long = MAX_RAW_IMAGE_PIXELS
): Int? {
    if (width <= 0 || height <= 0) return null
    if (maxOf(width, height) > MAX_RAW_IMAGE_SIDE_PX) return null
    if (width.toLong() * height.toLong() > maxPixels) return null
    var sample = 1
    val halfW = width / 2
    val halfH = height / 2
    while (maxOf(halfW / sample, halfH / sample) >= maxSidePx) {
        sample *= 2
    }
    return sample
}

private fun decodeSampledImageBytes(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val sample = computeSafeImageSampleSize(bounds.outWidth, bounds.outHeight) ?: return null
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

private fun decodeSampledImageFile(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val sample = computeSafeImageSampleSize(bounds.outWidth, bounds.outHeight) ?: return null
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
}

private fun decodeCardImageSafely(rawSrc: String, cardDir: File?): Bitmap? = runCatching {
    if (rawSrc.startsWith("data:image/", ignoreCase = true)) {
        val b64 = rawSrc.substringAfter("base64,", "")
        if (b64.isEmpty() || b64.length > MAX_INLINE_IMAGE_BYTES * 2) return@runCatching null
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (bytes.size > MAX_INLINE_IMAGE_BYTES) return@runCatching null
        return@runCatching decodeSampledImageBytes(bytes)
    }
    val dir = cardDir ?: return@runCatching null
    val resolved = CustomCardFileOps.resolveContainedFile(dir, rawSrc) ?: return@runCatching null
    if (!resolved.isFile || resolved.length() > MAX_INLINE_IMAGE_BYTES * 4L) return@runCatching null
    decodeSampledImageFile(resolved)
}.getOrNull()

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
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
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

@Composable
private fun TabsOrChipsPill(
    label: String,
    selected: Boolean,
    colors: CardColorPalette,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) colors.accent else colors.iconBackground.copy(alpha = 0.72f)
    val fg = if (selected) Color.White else colors.textPrimary
    val border = if (selected) colors.accent else colors.trackColor.copy(alpha = 0.7f)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(0.6.dp, border)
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
    val remainSec = if (targetEpochMs > 1_000_000_000L) {
        ((targetEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
    } else {
        targetEpochMs.coerceAtLeast(0L)
    }
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val timeText = if (targetEpochMs > 1_000_000_000L && remainSec == 0L) "已结束" else formatClockSec(remainSec)
    val fg = resolved.textColor ?: resolveToneColor(resolved.tone, colors, colors.accent)
    val fontSize = (if (node.fontSize in 8..36) node.fontSize else 18).sp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = modifier) {
        if (label.isNotEmpty()) Text(label, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(timeText, color = fg, style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"))
    }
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
