package com.example.globalminusone.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_X_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_Y_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MainTriggerSyncMode
import com.example.globalminusone.data.policy.MainTriggerSyncStatus
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.expandEdgeSpotPositions
import com.example.globalminusone.data.policy.resolveSidePullEdgeInsetPx
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.service.overlay.DEFAULT_EDGE_TRIGGER_COLOR_HEX
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import kotlin.math.roundToInt

internal val TRIGGER_HIGHLIGHT_COLOR_CHOICES: List<Pair<String, Long>> = listOf(
    "柔雾白" to 0xFFDFDFDDL,
    "雾蓝" to 0xFF6EA3E8L,
    "鼠尾草" to 0xFF64B5A0L,
    "琥珀金" to 0xFFE5A95CL,
    "暖炭灰" to 0xFF4A4D56L
)

private const val PREVIEW_REF_PHONE_WIDTH_DP = 360f
private const val PREVIEW_DEFAULT_ASPECT_RATIO = 9f / 20f

internal data class TriggerPreviewFrameDp(
    val widthDp: Float,
    val heightDp: Float,
    val refScreenWidthDp: Float
)

/**
 * Scales the trigger preview miniature to match the real device aspect ratio (portrait phone,
 * tall 20:9 screen, landscape, or tablet) within compact card bounds while guarding against
 * zero, negative, or non-finite dimensions.
 */
internal fun resolvePreviewPhoneFrameDp(
    screenWidthDp: Float,
    screenHeightDp: Float,
    maxWidthDp: Float = 112f,
    maxHeightDp: Float = 156f
): TriggerPreviewFrameDp {
    val safeMaxW = (maxWidthDp.takeIf { it.isFinite() } ?: 112f).coerceIn(56f, 200f)
    val safeMaxH = (maxHeightDp.takeIf { it.isFinite() } ?: 156f).coerceIn(72f, 240f)
    val validScreen = screenWidthDp.isFinite() && screenHeightDp.isFinite() &&
        screenWidthDp > 1f && screenHeightDp > 1f
    val ratio = if (validScreen) {
        (screenWidthDp / screenHeightDp).coerceIn(0.38f, 2.2f)
    } else {
        PREVIEW_DEFAULT_ASPECT_RATIO
    }
    val refWidth = if (validScreen) screenWidthDp.coerceIn(240f, 1600f) else PREVIEW_REF_PHONE_WIDTH_DP
    val byHeightW = safeMaxH * ratio
    val (frameW, frameH) = if (byHeightW <= safeMaxW) {
        byHeightW to safeMaxH
    } else {
        safeMaxW to (safeMaxW / ratio)
    }
    return TriggerPreviewFrameDp(
        widthDp = frameW.coerceIn(56f, safeMaxW),
        heightDp = frameH.coerceIn(64f, safeMaxH),
        refScreenWidthDp = refWidth
    )
}

internal fun resolvePreviewSidePullInsetFraction(
    position: TriggerPosition,
    customOffsetDp: Int,
    refScreenWidthDp: Float = PREVIEW_REF_PHONE_WIDTH_DP
): Float {
    val safeRefW = (refScreenWidthDp.takeIf { it.isFinite() } ?: PREVIEW_REF_PHONE_WIDTH_DP).coerceAtLeast(180f)
    val insetDp = resolveSidePullEdgeInsetPx(
        position = if (position == TriggerPosition.RIGHT) TriggerPosition.RIGHT else TriggerPosition.LEFT,
        leftInsetPx = 24,
        rightInsetPx = 24,
        customOffsetDp = customOffsetDp,
        density = 1f
    ).toFloat()
    return (insetDp / safeRefW).coerceIn(0f, 0.44f)
}

internal fun resolveTriggerPreviewColor(touchColorHex: Long, fallback: Color): Color {
    val rgb = touchColorHex and 0x00FFFFFFL
    return if (touchColorHex == 0L) fallback else Color(rgb or 0xFF000000L)
}

@NonRestartableComposable
@Composable
internal fun TriggerEdgeLivePreview(
    config: TriggerConfig,
    modifier: Modifier = Modifier,
    effectiveSpots: List<TriggerSpotConfig> = emptyList(),
    baseBallConfig: SuspensionBallConfig = SuspensionBallConfig(),
    syncStatus: MainTriggerSyncStatus? = null
) {
    val colors = GmoTheme.colors
    val configuration = LocalConfiguration.current
    val enabledSpots = remember(effectiveSpots) { effectiveSpots.filter { it.enabled } }
    val activePos = TriggerModeProfilePolicy.effectiveTriggerPosition(config)
    val frame = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        resolvePreviewPhoneFrameDp(
            screenWidthDp = configuration.screenWidthDp.toFloat(),
            screenHeightDp = configuration.screenHeightDp.toFloat()
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = colors.surfaceCard
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TriggerPreviewPhoneFrame(
                frame = frame,
                config = config,
                activePos = activePos,
                enabledSpots = enabledSpots,
                baseBallConfig = baseBallConfig
            )
            TriggerPreviewInfoColumn(
                config = config,
                activePos = activePos,
                enabledSpots = enabledSpots,
                syncStatus = syncStatus,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun TriggerPreviewPhoneFrame(
    frame: TriggerPreviewFrameDp,
    config: TriggerConfig,
    activePos: TriggerPosition,
    enabledSpots: List<TriggerSpotConfig>,
    baseBallConfig: SuspensionBallConfig
) {
    val colors = GmoTheme.colors
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f) }
    Box(
        modifier = Modifier
            .width(frame.widthDp.dp)
            .height(frame.heightDp.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceWell)
            .padding(3.dp)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawPreviewSpotsOrFallback(
                enabledSpots = enabledSpots,
                config = config,
                activePos = activePos,
                baseBallConfig = baseBallConfig,
                accent = colors.accent,
                accentFg = colors.accentFg,
                dashEffect = dashEffect,
                refScreenWidthDp = frame.refScreenWidthDp
            )
        }
    }
}

private fun DrawScope.drawPreviewSpotsOrFallback(
    enabledSpots: List<TriggerSpotConfig>,
    config: TriggerConfig,
    activePos: TriggerPosition,
    baseBallConfig: SuspensionBallConfig,
    accent: Color,
    accentFg: Color,
    dashEffect: PathEffect,
    refScreenWidthDp: Float
) {
    if (enabledSpots.isEmpty()) {
        if (config.triggerWay == TriggerWay.SUSPENSION_BALL) {
            drawPreviewBall(baseBallConfig, accent, accentFg, refScreenWidthDp)
            return
        }
        val edges = if (activePos == TriggerPosition.BOTH) listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT) else listOf(activePos)
        edges.forEach { edge -> drawPreviewEdgeBar(edge, config, accent, dashEffect, refScreenWidthDp) }
        return
    }
    enabledSpots.forEach { spot ->
        if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
            drawPreviewBall(spotToSuspensionBallConfig(spot, baseBallConfig), accent, accentFg, refScreenWidthDp)
        } else {
            val projected = spotToTriggerConfig(spot, config)
            expandEdgeSpotPositions(spot).forEach { edge ->
                drawPreviewEdgeBar(edge, projected, accent, dashEffect, refScreenWidthDp)
            }
        }
    }
}

internal data class PreviewEdgeBarRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

internal data class PreviewBallGeometry(
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
    val innerDotRadius: Float,
    val alpha: Float
)

private fun safeCoerceRange(value: Float, minVal: Float, maxVal: Float): Float {
    val hi = maxVal.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val lo = (minVal.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, hi)
    val safeVal = value.takeIf { it.isFinite() } ?: lo
    return safeVal.coerceIn(lo, hi)
}

private fun resolvePreviewBottomHomeLift(
    edge: TriggerPosition,
    x: Float,
    len: Float,
    canvasWidth: Float,
    canvasHeight: Float,
    mandatoryBottomGestureFraction: Float
): Float {
    if (edge != TriggerPosition.BOTTOM || !mandatoryBottomGestureFraction.isFinite() || mandatoryBottomGestureFraction <= 0f) {
        return 0f
    }
    val overlapsHome = x < canvasWidth * 0.68f && (x + len) > canvasWidth * 0.32f
    return if (overlapsHome) canvasHeight * mandatoryBottomGestureFraction.coerceIn(0f, 0.08f) else 0f
}

internal fun computePreviewEdgeBarRect(
    edge: TriggerPosition,
    config: TriggerConfig,
    canvasWidth: Float,
    canvasHeight: Float,
    refScreenWidthDp: Float = PREVIEW_REF_PHONE_WIDTH_DP,
    mandatoryBottomGestureFraction: Float = 0f
): PreviewEdgeBarRect? {
    if (!canvasWidth.isFinite() || !canvasHeight.isFinite() || canvasWidth <= 1f || canvasHeight <= 1f) {
        return null
    }
    val widthPct = config.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT)
    val heightPct = config.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT)
    val offsetPct = config.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT)
    val isHoriz = config.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (edge == TriggerPosition.TOP || edge == TriggerPosition.BOTTOM)
    return if (isHoriz) {
        computePreviewHorizontalBarRect(edge, widthPct, heightPct, offsetPct, canvasWidth, canvasHeight, mandatoryBottomGestureFraction)
    } else {
        computePreviewVerticalBarRect(edge, config, widthPct, heightPct, offsetPct, canvasWidth, canvasHeight, refScreenWidthDp)
    }
}

private fun computePreviewHorizontalBarRect(
    edge: TriggerPosition,
    widthPct: Int,
    heightPct: Int,
    offsetPct: Int,
    w: Float,
    h: Float,
    mandatoryBottomGestureFraction: Float
): PreviewEdgeBarRect {
    val len = safeCoerceRange(w * (heightPct / 100f), 10f, w)
    val thick = safeCoerceRange(h * (widthPct / 100f), 3.5f, h * 0.2f)
    val x = (w - len).coerceAtLeast(0f) * (offsetPct / 100f)
    val bottomLift = resolvePreviewBottomHomeLift(edge, x, len, w, h, mandatoryBottomGestureFraction)
    val y = if (edge == TriggerPosition.TOP) 0f else (h - thick - bottomLift).coerceAtLeast(0f)
    return PreviewEdgeBarRect(left = x, top = y, width = len, height = thick)
}

private fun computePreviewVerticalBarRect(
    edge: TriggerPosition,
    config: TriggerConfig,
    widthPct: Int,
    heightPct: Int,
    offsetPct: Int,
    w: Float,
    h: Float,
    refScreenWidthDp: Float
): PreviewEdgeBarRect {
    val thick = safeCoerceRange(w * (widthPct / 100f), 3.5f, w * 0.25f)
    val len = safeCoerceRange(h * (heightPct / 100f), 12f, h)
    val inset = if (config.triggerWay == TriggerWay.SIDE_PULLDOWN) {
        w * resolvePreviewSidePullInsetFraction(edge, config.sidePullHorizontalOffsetDp, refScreenWidthDp)
    } else {
        0f
    }
    val maxX = (w - thick).coerceAtLeast(0f)
    val x = if (edge == TriggerPosition.RIGHT) (w - thick - inset).coerceIn(0f, maxX) else inset.coerceIn(0f, maxX)
    val y = (h - len).coerceAtLeast(0f) * (offsetPct / 100f)
    return PreviewEdgeBarRect(left = x, top = y, width = thick, height = len)
}

internal fun computePreviewBallGeometry(
    ball: SuspensionBallConfig,
    canvasWidth: Float,
    canvasHeight: Float,
    minRadiusPx: Float,
    refScreenWidthDp: Float = PREVIEW_REF_PHONE_WIDTH_DP
): PreviewBallGeometry? {
    if (!canvasWidth.isFinite() || !canvasHeight.isFinite() || canvasWidth <= 1f || canvasHeight <= 1f) {
        return null
    }
    val safeRefW = (refScreenWidthDp.takeIf { it.isFinite() } ?: PREVIEW_REF_PHONE_WIDTH_DP).coerceAtLeast(180f)
    val maxRadius = (minOf(canvasWidth, canvasHeight) * 0.48f).coerceAtMost(canvasWidth * 0.22f).coerceAtLeast(0.5f)
    val rawRadius = canvasWidth * (ball.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP) / safeRefW)
    val radius = safeCoerceRange(rawRadius, minRadiusPx.coerceAtLeast(0.5f), maxRadius)
    val spanX = (canvasWidth - radius * 2f).coerceAtLeast(0f)
    val spanY = (canvasHeight - radius * 2f).coerceAtLeast(0f)
    val posX = ball.posXPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_X_PERCENT)
    val posY = ball.posYPercent.sanitizeFiniteIn(0f, 1f, DEFAULT_BALL_POS_Y_PERCENT)
    val cx = radius + spanX * posX
    val cy = radius + spanY * posY
    val alpha = ball.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
    val innerDotRadius = safeCoerceRange(radius * 0.22f, 1.5f, radius)
    return PreviewBallGeometry(centerX = cx, centerY = cy, radius = radius, innerDotRadius = innerDotRadius, alpha = alpha)
}

@NonRestartableComposable
@Composable
private fun CustomManagedPreviewInfoColumn(
    enabledSpots: List<TriggerSpotConfig>,
    modifier: Modifier = Modifier
) {
    val colors = GmoTheme.colors
    val lead = enabledSpots.first()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (enabledSpots.size == 1) "自定义入口 · ${lead.name}" else "自定义多呼出口 · 共 ${enabledSpots.size} 个启用",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary
        )
        if (lead.spotType == TriggerSpotType.FLOATING_BALL) {
            val safeAlpha = lead.ballAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
            Text(
                "悬浮球 · 半径 ${lead.ballRadiusDp}dp · ${(safeAlpha * 100f).roundToInt()}%",
                style = GmoTypography.hint,
                color = colors.textSecondary
            )
        } else {
            val safeAlpha = lead.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
            val visText = if (lead.touchVisible) "可见 · ${(safeAlpha * 100f).roundToInt()}%" else "隐形热区（虚线示意）"
            Text("${lead.triggerWay.label} · ${lead.edge.label} · $visText", style = GmoTypography.hint, color = colors.textSecondary)
            Text(
                "厚 ${lead.touchWidthPercent}% · 长 ${lead.touchHeightPercent}% · 位 ${lead.touchOffsetPercent}%",
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.Normal,
                color = colors.textMuted
            )
        }
        Text("上方主触发区已由下方自定义入口接管", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.accentText)
    }
}

@NonRestartableComposable
@Composable
private fun TriggerPreviewInfoColumn(
    config: TriggerConfig,
    activePos: TriggerPosition,
    enabledSpots: List<TriggerSpotConfig>,
    syncStatus: MainTriggerSyncStatus?,
    modifier: Modifier = Modifier
) {
    val customManaged = syncStatus?.mode == MainTriggerSyncMode.CUSTOM_ONLY_NO_PRIMARY ||
        syncStatus?.mode == MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE
    if (customManaged && enabledSpots.isNotEmpty()) {
        CustomManagedPreviewInfoColumn(enabledSpots = enabledSpots, modifier = modifier)
        return
    }
    val colors = GmoTheme.colors
    val safeTouchAlpha = config.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
    val visText = if (config.touchVisible) "可见 · ${(safeTouchAlpha * 100f).roundToInt()}%" else "隐形热区（虚线示意）"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${config.triggerWay.label} · ${activePos.label}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
        Text("$visText · 阈值 ${config.minimumSwipeDistanceDp}dp", style = GmoTypography.hint, color = colors.textSecondary)
        Text(
            "厚 ${config.touchWidthPercent}% · 长 ${config.touchHeightPercent}% · 位 ${config.touchOffsetPercent}%",
            style = GmoTypography.numericValueCompact,
            fontWeight = FontWeight.Normal,
            color = colors.textMuted
        )
        if (config.triggerWay == TriggerWay.SIDE_PULLDOWN) {
            val insetLabel = if (config.sidePullHorizontalOffsetDp < 0) "自动避让系统返回" else "内缩 ${config.sidePullHorizontalOffsetDp}dp"
            Text("侧滑内缩：$insetLabel", fontSize = 11.sp, color = colors.textMuted)
        }
        if (enabledSpots.size > 1) {
            Text("多呼出口生效中：共 ${enabledSpots.size} 个启用入口", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.accentText)
        }
    }
}

private fun DrawScope.drawPreviewEdgeBar(
    edge: TriggerPosition,
    config: TriggerConfig,
    fallbackAccent: Color,
    dashEffect: PathEffect,
    refScreenWidthDp: Float
) {
    val rect = computePreviewEdgeBarRect(
        edge = edge,
        config = config,
        canvasWidth = size.width,
        canvasHeight = size.height,
        refScreenWidthDp = refScreenWidthDp,
        mandatoryBottomGestureFraction = 0.03f
    ) ?: return
    val baseColor = resolveTriggerPreviewColor(config.touchColorHex, Color(DEFAULT_EDGE_TRIGGER_COLOR_HEX))
    val rectTopLeft = Offset(rect.left, rect.top)
    val rectSize = Size(rect.width, rect.height)
    val corner = CornerRadius(minOf(rect.width, rect.height) / 2f)
    if (config.touchVisible) {
        val alpha = config.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
        drawRoundRect(
            color = baseColor.copy(alpha = alpha),
            topLeft = rectTopLeft,
            size = rectSize,
            cornerRadius = corner
        )
    } else {
        drawRoundRect(
            color = fallbackAccent.copy(alpha = 0.7f),
            topLeft = rectTopLeft,
            size = rectSize,
            cornerRadius = corner,
            style = Stroke(width = 1.4.dp.toPx(), pathEffect = dashEffect)
        )
    }
}

private fun DrawScope.drawPreviewBall(
    ball: SuspensionBallConfig,
    accent: Color,
    accentFg: Color,
    refScreenWidthDp: Float
) {
    val geom = computePreviewBallGeometry(ball, size.width, size.height, 4.dp.toPx(), refScreenWidthDp) ?: return
    val center = Offset(geom.centerX, geom.centerY)
    drawCircle(color = accent.copy(alpha = geom.alpha), radius = geom.radius, center = center)
    drawCircle(
        color = accentFg.copy(alpha = geom.alpha * 0.85f),
        radius = geom.innerDotRadius,
        center = center
    )
}

@NonRestartableComposable
@Composable
internal fun SuspensionBallLivePreview(config: SuspensionBallConfig, modifier: Modifier = Modifier) {
    val colors = GmoTheme.colors
    val safeRadius = config.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)
    val safeAlpha = config.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
    val ballDp = (safeRadius * 0.95f).coerceIn(18f, 46f).dp
    Surface(
        modifier = modifier.fillMaxWidth().height(112.dp),
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = colors.surfaceCard
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceWell),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(ballDp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = safeAlpha)),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dotColor = colors.accentFg.copy(alpha = safeAlpha)
                        if (config.showIcon) {
                            val d = (size.minDimension * 0.14f).coerceAtLeast(2.dp.toPx())
                            val r = (size.minDimension * 0.075f).coerceAtLeast(1.4.dp.toPx())
                            drawCircle(dotColor, r, Offset(cx - d, cy - d))
                            drawCircle(dotColor, r, Offset(cx + d, cy - d))
                            drawCircle(dotColor, r, Offset(cx - d, cy + d))
                            drawCircle(dotColor, r, Offset(cx + d, cy + d))
                        } else {
                            drawCircle(dotColor, (size.minDimension * 0.11f).coerceAtLeast(2.dp.toPx()), Offset(cx, cy))
                        }
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "悬浮球半径 ${safeRadius}dp · ${(safeAlpha * 100f).roundToInt()}%",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Text(
                    formatBallPreviewTags(config),
                    fontSize = 11.5.sp,
                    color = colors.textSecondary
                )
            }
        }
    }
}

private fun formatBallPreviewTags(config: SuspensionBallConfig): String = buildList {
    add(config.interactionMode.label)
    add(if (config.positionLocked) "位置已锁定" else if (config.snapToEdge) "长按可拖·贴边" else "长按可拖·自由")
    add(if (config.showIcon) "四点图标" else "单点极简")
    if (config.breatheMode) add("呼吸 ${config.breatheFrequencySeconds.coerceIn(1, 5)}s")
    if (config.autoFadeSeconds > 0) add("渐隐 ${config.autoFadeSeconds}s")
    if (config.mouseMode) add("鼠标 ${config.mouseSpeed}")
}.joinToString(" · ")
