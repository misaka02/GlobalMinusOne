package com.example.globalminusone.ui.panel.editor

import android.graphics.Rect
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.expandEdgeSpotPositions
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.service.overlay.DEFAULT_EDGE_TRIGGER_COLOR_HEX
import com.example.globalminusone.service.overlay.TriggerSafeAreaInsets
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.queryTriggerSafeAreaInsets
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.theme.resolveGmoColors
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.contrastForegroundColor
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import kotlin.math.roundToInt

internal fun resolveTriggerHudWarningColor(isDark: Boolean): Color =
    if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309)

internal data class SanitizedTriggerOverlayMetrics(
    val screenWidthPx: Float,
    val screenHeightPx: Float,
    val density: Float
)

internal fun sanitizeTriggerOverlayMetrics(
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float
): SanitizedTriggerOverlayMetrics = SanitizedTriggerOverlayMetrics(
    screenWidthPx = (screenWidthPx.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f),
    screenHeightPx = (screenHeightPx.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f),
    density = (density.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
)

internal const val TRIGGER_EXCLUSION_QUANTIZE_DP: Float = 16f

/** Quantizes drag anchor Y into coarse bands so Android gesture-exclusion IPC is not spammed per pixel. */
internal fun quantizeExclusionAnchorY(rawY: Float?, density: Float): Float? {
    val safeY = rawY?.takeIf { it.isFinite() } ?: return null
    val safeDensity = (density.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
    val stepPx = (TRIGGER_EXCLUSION_QUANTIZE_DP * safeDensity).coerceAtLeast(1f)
    return (safeY / stepPx).roundToInt() * stepPx
}

/**
 * Computes the live drag-overlay fill alpha for an edge bar so user opacity adjustments remain
 * visibly responsive while invisible hot-zones stay findable during drag editing.
 */
internal fun resolveTriggerHudOverlayFillAlpha(touchVisible: Boolean, touchAlpha: Float): Float {
    val safeAlpha = touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
    return if (touchVisible) safeAlpha.coerceIn(0.18f, 0.92f) else 0.16f
}

internal fun resolveTriggerOverlayBarColor(touchColorHex: Long, fallback: Color): Color {
    val rgb = touchColorHex and 0x00FFFFFFL
    return if (touchColorHex == 0L) fallback else Color(rgb or 0xFF000000L)
}

internal enum class TriggerHudEdgeTab(val label: String) {
    GEOMETRY("位置与尺寸"),
    APPEARANCE("外观与颜色")
}

private val TRIGGER_HUD_COLOR_CHOICES: List<Pair<String, Long>> = listOf(
    "柔雾白" to 0xFFDFDFDDL,
    "雾蓝" to 0xFF6EA3E8L,
    "鼠尾草" to 0xFF64B5A0L,
    "琥珀金" to 0xFFE5A95CL,
    "暖炭灰" to 0xFF4A4D56L
)

internal fun resolveDefaultTriggerHudDockTop(
    isBallMode: Boolean,
    effTrigger: TriggerConfig,
    ballPosYPercent: Float = 0.5f
): Boolean {
    if (isBallMode) {
        val safeY = ballPosYPercent.takeIf { it.isFinite() } ?: 0.5f
        return safeY >= 0.62f
    }
    return effTrigger.triggerPosition == TriggerPosition.BOTTOM ||
        (effTrigger.triggerPosition != TriggerPosition.TOP && effTrigger.touchOffsetPercent >= 68)
}

internal fun resolveEffectiveTriggerHudDockTop(
    userPinnedDockTop: Boolean?,
    isDragging: Boolean,
    committedAutoDockTop: Boolean,
    isBallMode: Boolean,
    effTrigger: TriggerConfig,
    ballPosYPercent: Float = 0.5f
): Boolean {
    if (userPinnedDockTop != null) return userPinnedDockTop
    return if (isDragging) {
        committedAutoDockTop
    } else {
        resolveDefaultTriggerHudDockTop(isBallMode, effTrigger, ballPosYPercent)
    }
}

internal fun resolveTriggerHudMaxHeightDp(
    viewportHeightDp: Float,
    topBarHeightDp: Float = 0f
): Dp {
    val safeH = viewportHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(240f) ?: 640f
    val baseMax = (safeH * 0.56f).coerceIn(220f, 460f)
    val safeTopBar = topBarHeightDp.takeIf { it.isFinite() && it > 0f } ?: return baseMax.dp
    val available = (safeH - safeTopBar - 16f).coerceAtLeast(120f)
    return minOf(baseMax, available).dp
}

internal fun resolveTriggerHudVerticalClearancePx(
    spotBarHeightPx: Float,
    hudCardHeightPx: Float,
    statusBarTopPx: Float,
    navBarBottomPx: Float,
    dockTop: Boolean,
    density: Float
): Pair<Float, Float> {
    val safeDensity = (density.takeIf { it.isFinite() && it > 0f } ?: 1f)
    val safeSpotBar = (spotBarHeightPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val safeHud = (hudCardHeightPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val safeStatus = (statusBarTopPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val safeNav = (navBarBottomPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val topBase = if (safeSpotBar > 0f) safeSpotBar else safeStatus
    val topClearance = if (dockTop) {
        val totalTop = topBase + safeHud
        if (totalTop > 0f) totalTop + 12f * safeDensity else 0f
    } else {
        if (safeSpotBar > 0f) safeSpotBar + 8f * safeDensity else safeStatus
    }
    val bottomClearance = if (!dockTop && safeHud > 0f) {
        safeNav + safeHud + 12f * safeDensity
    } else {
        safeNav
    }
    return topClearance to bottomClearance
}

internal data class TriggerStripPlacement(
    val offset: IntOffset,
    val widthPx: Float,
    val heightPx: Float
)

internal fun computeTriggerStripPlacement(
    geometry: TriggerZonePreviewGeometry,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float
): TriggerStripPlacement {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val gX = (geometry.xPx.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, metrics.screenWidthPx)
    val gY = (geometry.yPx.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, metrics.screenHeightPx)
    val gW = (geometry.widthPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val gH = (geometry.heightPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val stripWidthPx = gW.coerceAtLeast(36f * metrics.density)
    val stripHeightPx = gH.coerceAtLeast(48f * metrics.density)
    val maxStripX = (metrics.screenWidthPx - stripWidthPx).coerceAtLeast(0f)
    val maxStripY = (metrics.screenHeightPx - stripHeightPx).coerceAtLeast(0f)
    val stripX = when (geometry.position) {
        TriggerPosition.RIGHT -> (gX + gW - stripWidthPx).coerceIn(0f, maxStripX)
        TriggerPosition.LEFT -> gX.coerceIn(0f, maxStripX)
        else -> (gX + (gW - stripWidthPx) / 2f).coerceIn(0f, maxStripX)
    }
    val stripY = when (geometry.position) {
        TriggerPosition.TOP -> gY.coerceIn(0f, maxStripY)
        TriggerPosition.BOTTOM -> (gY + gH - stripHeightPx).coerceIn(0f, maxStripY)
        else -> (gY + (gH - stripHeightPx) / 2f).coerceIn(0f, maxStripY)
    }
    return TriggerStripPlacement(
        offset = IntOffset(stripX.roundToInt(), stripY.roundToInt()),
        widthPx = stripWidthPx,
        heightPx = stripHeightPx
    )
}

internal enum class TriggerHudCancelOutcome {
    CLOSE_IMMEDIATELY,
    PROMPT_DISCARD
}

internal fun resolveTriggerHudCancelOutcome(hasAnyChanges: Boolean): TriggerHudCancelOutcome =
    if (hasAnyChanges) TriggerHudCancelOutcome.PROMPT_DISCARD else TriggerHudCancelOutcome.CLOSE_IMMEDIATELY

private fun resolveTriggerHandlePillX(
    position: TriggerPosition,
    gX: Float,
    gW: Float,
    pillW: Float,
    screenWidthPx: Float,
    density: Float
): Float {
    val edgeGapPx = 10f * density
    val maxPillX = (screenWidthPx - pillW - 8f).coerceAtLeast(0f)
    val minPillX = 8f.coerceAtMost(maxPillX)
    return when (position) {
        TriggerPosition.LEFT -> maxOf(gX + gW + edgeGapPx, 24f * density).coerceIn(0f, maxPillX)
        TriggerPosition.RIGHT -> minOf(gX - pillW - edgeGapPx, screenWidthPx - pillW - 24f * density).coerceIn(minPillX, maxPillX)
        else -> (gX + (gW - pillW) / 2f).coerceIn(minPillX, maxPillX)
    }
}

private fun resolveTriggerHandleVerticalRange(
    screenHeightPx: Float,
    pillH: Float,
    density: Float,
    topClearancePx: Float,
    bottomClearancePx: Float,
    hudDockedAtTop: Boolean,
    hudCollapsed: Boolean
): Pair<Float, Float> {
    val safeTopClearance = (topClearancePx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val safeBottomClearance = (bottomClearancePx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val topFallbackPx = minOf(64f * density, screenHeightPx * 0.14f)
    val topSafePx = maxOf(topFallbackPx, safeTopClearance)
    val bottomFallbackPx = when {
        hudDockedAtTop || hudCollapsed || safeBottomClearance > 0f -> 16f * density
        else -> minOf(220f * density, screenHeightPx * 0.42f)
    }
    val bottomSafePx = maxOf(bottomFallbackPx, safeBottomClearance)
    val maxVerticalY = (screenHeightPx - pillH).coerceAtLeast(0f)
    val minY = topSafePx.coerceAtMost(maxVerticalY)
    val maxY = (screenHeightPx - bottomSafePx - pillH).coerceAtLeast(minY).coerceAtMost(maxVerticalY)
    return minY to maxY
}

internal fun computeTriggerHandlePillOffset(
    geometry: TriggerZonePreviewGeometry,
    pillSizePx: IntSize,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
    topClearancePx: Float = 0f,
    bottomClearancePx: Float = 0f,
    hudDockedAtTop: Boolean = false,
    hudCollapsed: Boolean = false
): IntOffset {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val gX = (geometry.xPx.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, metrics.screenWidthPx)
    val gY = (geometry.yPx.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, metrics.screenHeightPx)
    val gW = (geometry.widthPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val gH = (geometry.heightPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val pillW = pillSizePx.width.takeIf { it > 0 }?.toFloat() ?: (148f * metrics.density)
    val pillH = pillSizePx.height.takeIf { it > 0 }?.toFloat() ?: (48f * metrics.density)
    val pillX = resolveTriggerHandlePillX(geometry.position, gX, gW, pillW, metrics.screenWidthPx, metrics.density)
    val (minY, maxY) = resolveTriggerHandleVerticalRange(
        metrics.screenHeightPx, pillH, metrics.density,
        topClearancePx, bottomClearancePx, hudDockedAtTop, hudCollapsed
    )
    val pillY = when (geometry.position) {
        TriggerPosition.TOP -> (gY + gH + 12f * metrics.density).coerceIn(minY, maxY)
        TriggerPosition.BOTTOM -> (gY - pillH - 12f * metrics.density).coerceIn(minY, maxY)
        else -> (gY + (gH - pillH) / 2f).coerceIn(minY, maxY)
    }
    return IntOffset(pillX.roundToInt(), pillY.roundToInt())
}

internal data class SuspensionBallPreviewPlacement(
    val offset: IntOffset,
    val spanX: Float,
    val spanY: Float,
    val safePosXPercent: Int,
    val safePosYPercent: Int,
    val hitSizePx: Float,
    val visualDiameterPx: Float = hitSizePx
)

internal fun computeSuspensionBallPreviewPlacement(
    ballConfig: SuspensionBallConfig,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float
): SuspensionBallPreviewPlacement {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val ballDiameterDp = ballConfig.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP) * 2
    val visualDiameterPx = (ballDiameterDp * metrics.density).coerceAtLeast(1f)
    val hitSizePx = maxOf(visualDiameterPx, 48f * metrics.density)
    val spanX = (metrics.screenWidthPx - visualDiameterPx).coerceAtLeast(1f)
    val spanY = (metrics.screenHeightPx - visualDiameterPx).coerceAtLeast(1f)
    val safePosX = (ballConfig.posXPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
    val safePosY = (ballConfig.posYPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
    val visualX = spanX * safePosX
    val visualY = spanY * safePosY
    val padPx = (hitSizePx - visualDiameterPx) * 0.5f
    return SuspensionBallPreviewPlacement(
        offset = IntOffset((visualX - padPx).roundToInt(), (visualY - padPx).roundToInt()),
        spanX = spanX,
        spanY = spanY,
        safePosXPercent = (safePosX * 100f).roundToInt(),
        safePosYPercent = (safePosY * 100f).roundToInt(),
        hitSizePx = hitSizePx,
        visualDiameterPx = visualDiameterPx
    )
}

internal const val BALL_DRAG_QUANTIZE_STEP: Float = 0.005f

/**
 * Quantizes floating-ball drag positions to 0.5% screen increments and suppresses redundant updates
 * when stationary finger micro-jitter does not cross a quantization boundary (prevents 90/120Hz
 * full-overlay recomposition storms).
 */
internal fun quantizeDraggedBallPosition(
    startX: Float,
    startY: Float,
    dxPx: Float,
    dyPx: Float,
    spanX: Float,
    spanY: Float,
    currentX: Float,
    currentY: Float,
    step: Float = BALL_DRAG_QUANTIZE_STEP
): Pair<Float, Float>? {
    val safeStep = step.takeIf { it.isFinite() && it > 0f } ?: BALL_DRAG_QUANTIZE_STEP
    val safeSpanX = (spanX.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
    val safeSpanY = (spanY.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
    val safeStartX = (startX.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
    val safeStartY = (startY.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
    val safeDx = dxPx.takeIf { it.isFinite() } ?: 0f
    val safeDy = dyPx.takeIf { it.isFinite() } ?: 0f
    val rawX = (safeStartX + safeDx / safeSpanX).coerceIn(0f, 1f)
    val rawY = (safeStartY + safeDy / safeSpanY).coerceIn(0f, 1f)
    val quantX = ((rawX / safeStep).roundToInt() * safeStep).coerceIn(0f, 1f)
    val quantY = ((rawY / safeStep).roundToInt() * safeStep).coerceIn(0f, 1f)
    val epsilon = safeStep * 0.1f
    val xUnchanged = currentX.isFinite() && kotlin.math.abs(quantX - currentX) <= epsilon
    val yUnchanged = currentY.isFinite() && kotlin.math.abs(quantY - currentY) <= epsilon
    return if (xUnchanged && yUnchanged) null else (quantX to quantY)
}

/**
 * Deduplicates gesture-exclusion IPC writes during continuous dragging and clears exclusion rects
 * strictly once on unmount (no intermediate empty-list gap per drag tick).
 */
internal class TriggerExclusionBandApplier(
    private val setBands: (List<TriggerDragExclusionBand>) -> Unit
) {
    private var lastApplied: List<TriggerDragExclusionBand>? = null

    fun apply(bands: List<TriggerDragExclusionBand>): Boolean {
        if (lastApplied == bands) return false
        lastApplied = bands
        setBands(bands)
        return true
    }

    fun clear() {
        if (lastApplied?.isNotEmpty() == true) {
            lastApplied = emptyList()
            setBands(emptyList())
        } else {
            lastApplied = null
        }
    }
}

/**
 * Exclusive single-owner drag lock across simultaneous `TriggerPosition.BOTH` left/right handles so
 * a second finger touching or releasing the opposite handle can never clobber the active drag's
 * offset, exclusion anchor Y, or HUD dock freeze state.
 */
internal class TriggerEdgeDragLock {
    private var activeOwner: Any? = null

    fun tryAcquire(owner: Any): Boolean {
        if (activeOwner != null && activeOwner !== owner) return false
        activeOwner = owner
        return true
    }

    fun isOwner(owner: Any): Boolean = activeOwner === owner

    fun release(owner: Any): Boolean {
        if (activeOwner !== owner) return false
        activeOwner = null
        return true
    }

    fun reset() {
        activeOwner = null
    }
}

internal fun computeSuspensionBallBadgeOffset(
    ballPlacement: SuspensionBallPreviewPlacement,
    badgeSizePx: IntSize,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
    topClearancePx: Float = 0f,
    bottomClearancePx: Float = 0f
): IntOffset {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val badgeW = badgeSizePx.width.takeIf { it > 0 }?.toFloat() ?: (116f * metrics.density)
    val badgeH = badgeSizePx.height.takeIf { it > 0 }?.toFloat() ?: (28f * metrics.density)
    val gapPx = 8f * metrics.density
    val marginPx = 10f * metrics.density
    val minX = marginPx.coerceAtMost((metrics.screenWidthPx - badgeW).coerceAtLeast(0f))
    val maxX = (metrics.screenWidthPx - badgeW - marginPx).coerceAtLeast(minX)
    val ballCenterX = ballPlacement.offset.x + ballPlacement.hitSizePx * 0.5f
    val x = (ballCenterX - badgeW * 0.5f).coerceIn(minX, maxX)

    val safeTop = maxOf(marginPx, (topClearancePx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f))
    val safeBottom = maxOf(marginPx, (bottomClearancePx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f))
    val maxVerticalY = (metrics.screenHeightPx - badgeH).coerceAtLeast(0f)
    val minY = safeTop.coerceAtMost(maxVerticalY)
    val maxY = (metrics.screenHeightPx - safeBottom - badgeH).coerceAtLeast(minY).coerceAtMost(maxVerticalY)

    val aboveY = ballPlacement.offset.y - badgeH - gapPx
    val belowY = ballPlacement.offset.y + ballPlacement.hitSizePx + gapPx
    val y = when {
        aboveY >= minY -> aboveY.coerceIn(minY, maxY)
        belowY <= maxY -> belowY.coerceIn(minY, maxY)
        else -> aboveY.coerceIn(minY, maxY)
    }
    return IntOffset(x.roundToInt(), y.roundToInt())
}

internal data class TriggerZonePreviewGeometry(
    val position: TriggerPosition,
    val xPx: Float,
    val yPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val movableSpanPx: Float,
    val isHorizontalEdge: Boolean
)

/** Matches runtime [calculateEdgeTriggerWindowLayout] including side-pulldown inset and safeAreaInsets. */
internal fun computeTriggerZonePreviewGeometry(
    position: TriggerPosition,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
    config: TriggerConfig,
    systemGestureInsets: Pair<Int, Int> = 0 to 0,
    safeAreaInsets: TriggerSafeAreaInsets = TriggerSafeAreaInsets()
): TriggerZonePreviewGeometry {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val safeDensity = metrics.density
    val safeW = metrics.screenWidthPx
    val safeH = metrics.screenHeightPx
    val isSidePull = config.triggerWay == TriggerWay.SIDE_PULLDOWN
    val resolvedPos = if (isSidePull && position !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT)) {
        TriggerPosition.LEFT
    } else {
        position
    }
    val runtime = calculateEdgeTriggerWindowLayout(
        position = resolvedPos,
        screenWidth = safeW.roundToInt(),
        screenHeight = safeH.roundToInt(),
        density = safeDensity,
        config = config,
        systemGestureInsets = systemGestureInsets,
        imeBottomPx = 0,
        narrowEdgeWidth = false,
        safeAreaInsets = safeAreaInsets
    )
    val isHorizontal = resolvedPos == TriggerPosition.TOP || resolvedPos == TriggerPosition.BOTTOM
    val widthPx = runtime.width.toFloat().coerceAtMost(safeW)
    val heightPx = runtime.height.toFloat().coerceAtMost(safeH)
    val xPx = runtime.x.toFloat().coerceIn(0f, (safeW - widthPx).coerceAtLeast(0f))
    val yPx = if (resolvedPos == TriggerPosition.BOTTOM) {
        (safeH - heightPx - runtime.y).coerceIn(0f, (safeH - heightPx).coerceAtLeast(0f))
    } else {
        runtime.y.toFloat().coerceIn(0f, (safeH - heightPx).coerceAtLeast(0f))
    }
    val movableSpanPx = if (isHorizontal) {
        (safeW - widthPx).coerceAtLeast(0f)
    } else {
        (safeH - heightPx).coerceAtLeast(0f)
    }
    return TriggerZonePreviewGeometry(resolvedPos, xPx, yPx, widthPx, heightPx, movableSpanPx, isHorizontalEdge = isHorizontal)
}

internal data class TriggerDragExclusionBand(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

/**
 * Computes Android 10+ system back-gesture exclusion bands for vertical edge bars while dragging.
 * Respects Android's 200dp per-edge cap by anchoring the band on [activeDragPointerY] (when dragging)
 * or bar midpoint so tall bars protect whichever end the user grabs, and extends horizontally to
 * cover side-pulldown inset bars.
 */
internal fun computeTriggerDragExclusionBands(
    geometries: List<TriggerZonePreviewGeometry>,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
    activeDragPointerY: Float? = null
): List<TriggerDragExclusionBand> {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val maxScreenW = metrics.screenWidthPx.roundToInt().coerceAtLeast(1)
    val maxScreenH = metrics.screenHeightPx.roundToInt().coerceAtLeast(1)
    val minBandH = (64f * metrics.density).roundToInt().coerceAtLeast(1)
    val maxExclusionH = (200f * metrics.density).roundToInt().coerceAtLeast(minBandH)
    val minEdgeReach = (48f * metrics.density).roundToInt()
    return geometries.filter { !it.isHorizontalEdge }.map { g ->
        val targetH = g.heightPx.roundToInt().coerceIn(minBandH, maxExclusionH)
        val anchorY = (activeDragPointerY?.takeIf { it.isFinite() } ?: (g.yPx + g.heightPx / 2f))
            .coerceIn(g.yPx, (g.yPx + g.heightPx).coerceAtLeast(g.yPx))
        val rawTop = (anchorY - targetH / 2f).roundToInt()
        val top = rawTop.coerceIn(0, (maxScreenH - targetH).coerceAtLeast(0))
        val bottom = (top + targetH).coerceAtMost(maxScreenH)
        val left = if (g.position == TriggerPosition.LEFT) {
            0
        } else {
            minOf(maxScreenW - minEdgeReach, g.xPx.roundToInt()).coerceIn(0, maxScreenW)
        }
        val right = if (g.position == TriggerPosition.LEFT) {
            maxOf(minEdgeReach, (g.xPx + g.widthPx).roundToInt()).coerceIn(left, maxScreenW)
        } else {
            maxScreenW
        }
        TriggerDragExclusionBand(left = left, top = top, right = right, bottom = bottom)
    }
}

internal fun resolveTriggerDragEdgeChoices(triggerWay: TriggerWay): List<Pair<TriggerPosition, String>> =
    if (triggerWay == TriggerWay.SIDE_PULLDOWN) {
        listOf(
            TriggerPosition.LEFT to "左侧",
            TriggerPosition.RIGHT to "右侧",
            TriggerPosition.BOTH to "双侧"
        )
    } else {
        listOf(
            TriggerPosition.LEFT to "左侧",
            TriggerPosition.RIGHT to "右侧",
            TriggerPosition.BOTH to "双侧",
            TriggerPosition.TOP to "顶部",
            TriggerPosition.BOTTOM to "底部"
        )
    }

internal fun draggedTriggerOffsetPercent(
    startOffsetPercent: Int,
    deltaPx: Float,
    movableSpanPx: Float
): Int {
    if (!deltaPx.isFinite() || !movableSpanPx.isFinite() || movableSpanPx <= 1f) {
        return startOffsetPercent.coerceIn(0, 100)
    }
    val startPx = movableSpanPx * (startOffsetPercent.coerceIn(0, 100) / 100f)
    val nextPx = (startPx + deltaPx).coerceIn(0f, movableSpanPx)
    return ((nextPx / movableSpanPx) * 100f).roundToInt().coerceIn(0, 100)
}

/**
 * Full-screen interactive overlay in Edit Mode for adjusting edge trigger bars (LEFT/RIGHT/BOTH/TOP/BOTTOM)
 * or Suspension Ball directly over live screen geometry, including thickness, length, opacity, and reset.
 */
@Composable
internal fun TriggerZoneDragOverlay(
    triggerConfig: TriggerConfig,
    suspensionBallConfig: SuspensionBallConfig,
    screenWidthPx: Float,
    screenHeightPx: Float,
    activeRightSide: Boolean,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Boolean,
    onUpdateSuspensionBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Boolean,
    triggerSpots: List<TriggerSpotConfig> = emptyList(),
    onUpdateTriggerSpot: ((String, (TriggerSpotConfig) -> TriggerSpotConfig) -> Boolean)? = null,
    onUpdateTriggerSpotsBatch: ((Map<String, (TriggerSpotConfig) -> TriggerSpotConfig>) -> Boolean)? = null,
    initialSelectedSpotId: String? = null,
    selectionRequestToken: Int = 0,
    onRegisterCancelRequest: (((() -> Unit)?) -> Unit)? = null,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = LocalPanelPalette.current
    val hostView = LocalView.current
    val spotProj = rememberMultiSpotDragProjection(
        rawTrigger = triggerConfig,
        rawBall = suspensionBallConfig,
        triggerSpots = triggerSpots,
        onUpdateTrigger = onUpdateTrigger,
        onUpdateBall = onUpdateSuspensionBall,
        onUpdateTriggerSpot = onUpdateTriggerSpot,
        onUpdateTriggerSpotsBatch = onUpdateTriggerSpotsBatch,
        initialSelectedSpotId = initialSelectedSpotId,
        selectionRequestToken = selectionRequestToken
    )
    val effTrigger = spotProj.effectiveTrigger
    val effBall = spotProj.effectiveBall
    val effUpdateTrigger = spotProj.onUpdateTrigger
    val effUpdateBall = spotProj.onUpdateBall
    val isBallMode = effTrigger.triggerWay == TriggerWay.SUSPENSION_BALL
    val isHorizontalBar = !isBallMode &&
        effTrigger.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (effTrigger.triggerPosition == TriggerPosition.TOP || effTrigger.triggerPosition == TriggerPosition.BOTTOM)
    val edgeDragLock = remember(spotProj.selectedSpotId) { TriggerEdgeDragLock() }
    var quantizedDragPointerY by remember(spotProj.selectedSpotId) { mutableStateOf<Float?>(null) }
    var isDraggingHandle by remember(spotProj.selectedSpotId) { mutableStateOf(false) }
    var spotBarHeightPx by remember { mutableFloatStateOf(0f) }
    var hudCardHeightPx by remember { mutableFloatStateOf(0f) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var hudCollapsed by remember { mutableStateOf(false) }
    var userPinnedDockTop by remember { mutableStateOf<Boolean?>(null) }
    var committedAutoDockTop by remember {
        mutableStateOf(resolveDefaultTriggerHudDockTop(isBallMode, effTrigger, effBall.posYPercent))
    }
    LaunchedEffect(isBallMode, effTrigger.triggerPosition, effTrigger.touchOffsetPercent, effBall.posYPercent, isDraggingHandle) {
        if (!isDraggingHandle) {
            committedAutoDockTop = resolveDefaultTriggerHudDockTop(isBallMode, effTrigger, effBall.posYPercent)
        }
    }
    val dockTop = resolveEffectiveTriggerHudDockTop(
        userPinnedDockTop = userPinnedDockTop,
        isDragging = isDraggingHandle,
        committedAutoDockTop = committedAutoDockTop,
        isBallMode = isBallMode,
        effTrigger = effTrigger,
        ballPosYPercent = effBall.posYPercent
    )

    LaunchedEffect(effTrigger.triggerPosition) {
        if (!isBallMode && effTrigger.triggerPosition == TriggerPosition.BOTTOM && userPinnedDockTop == false) {
            userPinnedDockTop = true
        } else if (!isBallMode && effTrigger.triggerPosition == TriggerPosition.TOP && userPinnedDockTop == true) {
            userPinnedDockTop = false
        }
    }

    val requestCancel: () -> Unit = {
        when (resolveTriggerHudCancelOutcome(spotProj.hasAnyChanges)) {
            TriggerHudCancelOutcome.CLOSE_IMMEDIATELY -> onDone()
            TriggerHudCancelOutcome.PROMPT_DISCARD -> showDiscardConfirm = true
        }
    }
    val latestRequestCancel by rememberUpdatedState(requestCancel)
    DisposableEffect(onRegisterCancelRequest) {
        onRegisterCancelRequest?.invoke { latestRequestCancel() }
        onDispose { onRegisterCancelRequest?.invoke(null) }
    }

    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_PROPERTY_MODAL,
        ownerKeyPrefix = "panel.trigger_zone_drag"
    ) {
        requestCancel()
        true
    }

    val safeMetrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density.density)
    val safeScreenW = safeMetrics.screenWidthPx
    val safeScreenH = safeMetrics.screenHeightPx
    val safeDensityVal = safeMetrics.density

    val systemGestureInsets = remember(hostView, effTrigger.triggerWay, safeScreenW, safeScreenH) {
        if (effTrigger.triggerWay != TriggerWay.SIDE_PULLDOWN) {
            0 to 0
        } else {
            runCatching {
                val insets = ViewCompat.getRootWindowInsets(hostView)
                    ?.getInsets(WindowInsetsCompat.Type.systemGestures())
                (insets?.left ?: 0) to (insets?.right ?: 0)
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "TRIGGER_HUD_INSETS_FAIL",
                    "读取系统手势安全区失败: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                )
            }.getOrDefault(0 to 0)
        }
    }
    val hostWindowManager = remember(hostView) {
        runCatching { hostView.context.getSystemService(WindowManager::class.java) }.getOrNull()
    }
    val safeAreaInsets = remember(hostView, hostWindowManager, safeScreenW, safeScreenH) {
        queryTriggerSafeAreaInsets(
            windowManager = hostWindowManager,
            panelAttachedView = hostView,
            screenWidth = safeScreenW.roundToInt(),
            screenHeight = safeScreenH.roundToInt()
        )
    }

    val activePositions = remember(effTrigger.triggerPosition, effTrigger.triggerWay) {
        when {
            effTrigger.triggerPosition == TriggerPosition.BOTH -> listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT)
            effTrigger.triggerWay == TriggerWay.SIDE_PULLDOWN &&
                effTrigger.triggerPosition !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT) -> listOf(TriggerPosition.LEFT)
            else -> listOf(effTrigger.triggerPosition)
        }
    }
    val geometries = remember(
        activePositions, screenWidthPx, screenHeightPx, density.density, effTrigger, systemGestureInsets, safeAreaInsets
    ) {
        activePositions.map { pos ->
            computeTriggerZonePreviewGeometry(
                pos, screenWidthPx, screenHeightPx, density.density, effTrigger, systemGestureInsets, safeAreaInsets
            )
        }
    }
    val exclusionBands = remember(geometries, isBallMode, safeScreenW, safeScreenH, safeDensityVal, quantizedDragPointerY) {
        if (isBallMode) emptyList()
        else computeTriggerDragExclusionBands(
            geometries = geometries,
            screenWidthPx = safeScreenW,
            screenHeightPx = safeScreenH,
            density = safeDensityVal,
            activeDragPointerY = quantizedDragPointerY
        )
    }

    val exclusionApplier = remember(hostView) {
        TriggerExclusionBandApplier { bands ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rects = bands.map { Rect(it.left, it.top, it.right, it.bottom) }
                runCatching { hostView.systemGestureExclusionRects = rects }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.OVERLAY,
                        "TRIGGER_HUD_EXCLUSION_FAIL",
                        "更新触发编辑手势排除区失败: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                    )
                }
            }
        }
    }
    LaunchedEffect(exclusionApplier, exclusionBands) {
        exclusionApplier.apply(exclusionBands)
    }
    DisposableEffect(exclusionApplier) {
        onDispose { exclusionApplier.clear() }
    }

    val hudTokens = currentPanelOverlayTokens(isDark = palette.isDark)
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val (topClearancePx, bottomClearancePx) = resolveTriggerHudVerticalClearancePx(
        spotBarHeightPx = spotBarHeightPx,
        hudCardHeightPx = hudCardHeightPx,
        statusBarTopPx = statusBarTopPx,
        navBarBottomPx = navBarBottomPx,
        dockTop = dockTop,
        density = safeDensityVal
    )
    val onToggleHudDock: () -> Unit = { userPinnedDockTop = !dockTop }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.22f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* Absorb stray background taps while adjusting trigger zone */ }
    ) {
        val topBarReserveDp = if (dockTop && spotBarHeightPx > 0f) {
            spotBarHeightPx / safeDensityVal
        } else {
            0f
        }
        val hudMaxHeightDp = resolveTriggerHudMaxHeightDp(maxHeight.value, topBarHeightDp = topBarReserveDp)
        val inactiveSpots = remember(spotProj.enabledSpots, spotProj.selectedSpotId) {
            spotProj.enabledSpots.filter { it.id != spotProj.selectedSpotId }
        }
        if (inactiveSpots.isNotEmpty()) {
            TriggerInactiveSpotsGhostLayer(
                inactiveSpots = inactiveSpots,
                baseTrigger = triggerConfig,
                baseBall = suspensionBallConfig,
                screenWidthPx = safeScreenW,
                screenHeightPx = safeScreenH,
                density = safeDensityVal,
                systemGestureInsets = systemGestureInsets,
                safeAreaInsets = safeAreaInsets,
                ghostColor = hudTokens.textSecondary,
                onSelectSpot = spotProj.onSelectSpot
            )
        }
        if (!isBallMode) {
            TriggerEdgePreviewCanvasAndHandles(
                geometries = geometries,
                effTrigger = effTrigger,
                selectedSpotId = spotProj.selectedSpotId,
                activeRightSide = activeRightSide,
                safeScreenW = safeScreenW,
                safeScreenH = safeScreenH,
                safeDensityVal = safeDensityVal,
                topClearancePx = topClearancePx,
                bottomClearancePx = bottomClearancePx,
                hudDockedAtTop = dockTop,
                hudCollapsed = hudCollapsed,
                accentColor = hudTokens.accent,
                accentFg = hudTokens.accentFg,
                dragLock = edgeDragLock,
                onQuantizedPointerY = { rawY ->
                    val next = quantizeExclusionAnchorY(rawY, safeDensityVal)
                    if (next != quantizedDragPointerY) quantizedDragPointerY = next
                },
                onDragActiveChange = { isDraggingHandle = it },
                onUpdateTrigger = effUpdateTrigger
            )
        }

        if (isBallMode) {
            TriggerBallPreviewHandle(
                spotId = spotProj.selectedSpotId,
                effBall = effBall,
                safeScreenW = safeScreenW,
                safeScreenH = safeScreenH,
                safeDensityVal = safeDensityVal,
                topClearancePx = topClearancePx,
                bottomClearancePx = bottomClearancePx,
                accentColor = hudTokens.accent,
                tokens = hudTokens,
                onDragActiveChange = { isDraggingHandle = it },
                onUpdateBall = effUpdateBall
            )
        }

        val onCommitHud: () -> Unit = {
            if (spotProj.onCommit()) {
                onDone()
            } else {
                Toast.makeText(context, "保存触发区域失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { spotBarHeightPx = it.height.toFloat() }
        ) {
            TriggerZoneMultiSpotBar(
                enabledSpots = spotProj.enabledSpots,
                selectedSpotId = spotProj.selectedSpotId,
                dirtySpotIds = spotProj.dirtySpotIds,
                tokens = hudTokens,
                onSelectSpot = spotProj.onSelectSpot
            )
        }

        val hudPositionModifier = if (dockTop) {
            Modifier
                .align(Alignment.TopCenter)
                .then(
                    if (spotProj.enabledSpots.isEmpty()) Modifier.statusBarsPadding()
                    else Modifier.padding(top = with(density) { spotBarHeightPx.toDp() })
                )
                .padding(horizontal = 12.dp, vertical = 6.dp)
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        }

        val activeSpotName = spotProj.enabledSpots.firstOrNull { it.id == spotProj.selectedSpotId }?.name.orEmpty()
        TriggerZoneBottomHudCard(
            activeSpotName = activeSpotName,
            effTrigger = effTrigger,
            effBall = effBall,
            isBallMode = isBallMode,
            isHorizontalBar = isHorizontalBar,
            hasChanges = spotProj.hasChangesForSelected,
            dockTop = dockTop,
            collapsed = hudCollapsed,
            maxHeightDp = hudMaxHeightDp,
            tokens = hudTokens,
            onToggleDock = onToggleHudDock,
            onToggleCollapsed = { hudCollapsed = !hudCollapsed },
            onUpdateTrigger = effUpdateTrigger,
            onUpdateBall = effUpdateBall,
            onResetSelected = spotProj.onResetSelected,
            onResetDefaults = spotProj.onResetSelectedToDefaults,
            onCancel = requestCancel,
            onCommit = onCommitHud,
            modifier = hudPositionModifier.onSizeChanged { hudCardHeightPx = it.height.toFloat() }
        )

        if (showDiscardConfirm) {
            val dirtyCount = spotProj.dirtySpotIds.size
            val discardMessage = if (dirtyCount > 1) {
                "当前共有 $dirtyCount 个呼出口存在未保存调整，退出后将全部丢弃。"
            } else {
                "当前仍有未保存的触发区域调整，退出后将丢失这些改动。"
            }
            PanelConfirmDialog(
                spec = GmoConfirmSpec(
                    title = "放弃触发区域修改？",
                    message = discardMessage,
                    confirmLabel = "放弃更改",
                    cancelLabel = "继续调整",
                    destructive = true,
                    onConfirm = onDone
                ),
                onDismiss = { showDiscardConfirm = false }
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun TriggerInactiveSpotsGhostLayer(
    inactiveSpots: List<TriggerSpotConfig>,
    baseTrigger: TriggerConfig,
    baseBall: SuspensionBallConfig,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
    systemGestureInsets: Pair<Int, Int>,
    safeAreaInsets: TriggerSafeAreaInsets,
    ghostColor: Color,
    onSelectSpot: (String) -> Unit
) {
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
    val ghostEdgeEntries = remember(
        inactiveSpots, baseTrigger, screenWidthPx, screenHeightPx, density, systemGestureInsets, safeAreaInsets
    ) {
        inactiveSpots
            .filter { it.spotType == TriggerSpotType.EDGE_BAR }
            .flatMap { spot ->
                val cfg = spotToTriggerConfig(spot, baseTrigger)
                expandEdgeSpotPositions(spot).map { pos ->
                    spot.id to computeTriggerZonePreviewGeometry(
                        pos, screenWidthPx, screenHeightPx, density, cfg, systemGestureInsets, safeAreaInsets
                    )
                }
            }
    }
    val ghostBallEntries = remember(inactiveSpots, baseBall, screenWidthPx, screenHeightPx, density) {
        inactiveSpots
            .filter { it.spotType == TriggerSpotType.FLOATING_BALL }
            .map { spot ->
                val ballCfg = spotToSuspensionBallConfig(spot, baseBall)
                Triple(
                    spot.id,
                    ballCfg.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
                    computeSuspensionBallPreviewPlacement(ballCfg, screenWidthPx, screenHeightPx, density)
                )
            }
    }
    Canvas(Modifier.fillMaxSize()) {
        val stroke = Stroke(width = 1.5.dp.toPx(), pathEffect = dashEffect)
        ghostEdgeEntries.forEach { (_, g) ->
            val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            drawRoundRect(
                color = ghostColor.copy(alpha = 0.14f),
                topLeft = Offset(g.xPx, g.yPx),
                size = Size(g.widthPx, g.heightPx),
                cornerRadius = r
            )
            drawRoundRect(
                color = ghostColor.copy(alpha = 0.55f),
                topLeft = Offset(g.xPx, g.yPx),
                size = Size(g.widthPx, g.heightPx),
                cornerRadius = r,
                style = stroke
            )
        }
        ghostBallEntries.forEach { (_, radiusDp, placement) ->
            val cx = placement.offset.x + placement.hitSizePx * 0.5f
            val cy = placement.offset.y + placement.hitSizePx * 0.5f
            val rPx = (radiusDp * density).coerceAtLeast(12f * density)
            drawCircle(color = ghostColor.copy(alpha = 0.16f), radius = rPx, center = Offset(cx, cy))
            drawCircle(color = ghostColor.copy(alpha = 0.55f), radius = rPx, center = Offset(cx, cy), style = stroke)
        }
    }
    ghostEdgeEntries.forEach { (spotId, g) ->
        val strip = computeTriggerStripPlacement(g, screenWidthPx, screenHeightPx, density)
        Box(
            modifier = Modifier
                .offset { strip.offset }
                .size((strip.widthPx / density).dp, (strip.heightPx / density).dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onSelectSpot(spotId) }
        )
    }
    ghostBallEntries.forEach { (spotId, _, placement) ->
        Box(
            modifier = Modifier
                .offset { placement.offset }
                .size((placement.hitSizePx / density).dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onSelectSpot(spotId) }
        )
    }
}

@Composable
private fun TriggerEdgePreviewCanvasAndHandles(
    geometries: List<TriggerZonePreviewGeometry>,
    effTrigger: TriggerConfig,
    selectedSpotId: String,
    @Suppress("UNUSED_PARAMETER") activeRightSide: Boolean,
    safeScreenW: Float,
    safeScreenH: Float,
    safeDensityVal: Float,
    topClearancePx: Float,
    bottomClearancePx: Float,
    hudDockedAtTop: Boolean,
    hudCollapsed: Boolean,
    accentColor: Color,
    accentFg: Color,
    dragLock: TriggerEdgeDragLock,
    onQuantizedPointerY: (Float?) -> Unit,
    onDragActiveChange: (Boolean) -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    TriggerEdgeGuideCanvas(
        geometries = geometries,
        effTrigger = effTrigger,
        accentColor = accentColor
    )

    val compactDualLabel = geometries.size > 1
    geometries.forEach { g ->
        key(selectedSpotId, g.position) {
            TriggerEdgeStripAndHandle(
                geometry = g,
                effTrigger = effTrigger,
                selectedSpotId = selectedSpotId,
                compactDualLabel = compactDualLabel,
                safeScreenW = safeScreenW,
                safeScreenH = safeScreenH,
                safeDensityVal = safeDensityVal,
                topClearancePx = topClearancePx,
                bottomClearancePx = bottomClearancePx,
                hudDockedAtTop = hudDockedAtTop,
                hudCollapsed = hudCollapsed,
                accentColor = accentColor,
                accentFg = accentFg,
                dragLock = dragLock,
                onQuantizedPointerY = onQuantizedPointerY,
                onDragActiveChange = onDragActiveChange,
                onUpdateTrigger = onUpdateTrigger
            )
        }
    }
}

@Composable
private fun TriggerEdgeGuideCanvas(
    geometries: List<TriggerZonePreviewGeometry>,
    effTrigger: TriggerConfig,
    accentColor: Color
) {
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f) }
    val barBaseColor = resolveTriggerOverlayBarColor(effTrigger.touchColorHex, Color(DEFAULT_EDGE_TRIGGER_COLOR_HEX))
    val barFillAlpha = resolveTriggerHudOverlayFillAlpha(effTrigger.touchVisible, effTrigger.touchAlpha)

    Canvas(Modifier.fillMaxSize()) {
        geometries.forEach { g ->
            val guideColor = accentColor.copy(alpha = 0.40f)
            val strokeW = 1.5.dp.toPx()
            if (!g.isHorizontalEdge) {
                drawLine(guideColor, Offset(0f, g.yPx), Offset(size.width, g.yPx), strokeW, pathEffect = dashEffect)
                val bottomY = g.yPx + g.heightPx
                drawLine(guideColor, Offset(0f, bottomY), Offset(size.width, bottomY), strokeW, pathEffect = dashEffect)
            } else {
                drawLine(guideColor, Offset(g.xPx, 0f), Offset(g.xPx, size.height), strokeW, pathEffect = dashEffect)
                val rightX = g.xPx + g.widthPx
                drawLine(guideColor, Offset(rightX, 0f), Offset(rightX, size.height), strokeW, pathEffect = dashEffect)
            }
            val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            drawRoundRect(
                color = barBaseColor.copy(alpha = barFillAlpha),
                topLeft = Offset(g.xPx, g.yPx),
                size = Size(g.widthPx, g.heightPx),
                cornerRadius = radius
            )
            drawRoundRect(
                color = accentColor,
                topLeft = Offset(g.xPx + 1.dp.toPx(), g.yPx + 1.dp.toPx()),
                size = Size((g.widthPx - 2.dp.toPx()).coerceAtLeast(2f), (g.heightPx - 2.dp.toPx()).coerceAtLeast(2f)),
                cornerRadius = radius,
                style = Stroke(
                    width = 2.dp.toPx(),
                    pathEffect = if (effTrigger.touchVisible) null else dashEffect
                )
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun TriggerEdgeStripAndHandle(
    geometry: TriggerZonePreviewGeometry,
    effTrigger: TriggerConfig,
    selectedSpotId: String,
    compactDualLabel: Boolean,
    safeScreenW: Float,
    safeScreenH: Float,
    safeDensityVal: Float,
    topClearancePx: Float,
    bottomClearancePx: Float,
    hudDockedAtTop: Boolean,
    hudCollapsed: Boolean,
    accentColor: Color,
    accentFg: Color,
    dragLock: TriggerEdgeDragLock,
    onQuantizedPointerY: (Float?) -> Unit,
    onDragActiveChange: (Boolean) -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val strip = computeTriggerStripPlacement(geometry, safeScreenW, safeScreenH, safeDensityVal)
    Box(
        modifier = Modifier
            .offset { strip.offset }
            .size((strip.widthPx / safeDensityVal).dp, (strip.heightPx / safeDensityVal).dp)
            .triggerAxisDragGesture(
                spotKey = selectedSpotId,
                config = effTrigger,
                movableSpanPx = geometry.movableSpanPx,
                horizontal = geometry.isHorizontalEdge,
                dragLock = dragLock,
                onPointerYChanged = onQuantizedPointerY,
                onDragActiveChange = onDragActiveChange,
                onUpdateTrigger = onUpdateTrigger
            )
            .semantics { contentDescription = "触发条边缘拖动区" }
    )

    var pillSize by remember { mutableStateOf(IntSize.Zero) }
    val pillOffset = computeTriggerHandlePillOffset(
        geometry = geometry,
        pillSizePx = pillSize,
        screenWidthPx = safeScreenW,
        screenHeightPx = safeScreenH,
        density = safeDensityVal,
        topClearancePx = topClearancePx,
        bottomClearancePx = bottomClearancePx,
        hudDockedAtTop = hudDockedAtTop,
        hudCollapsed = hudCollapsed
    )
    val handleLabel = when {
        compactDualLabel -> "↕"
        geometry.isHorizontalEdge -> "↔ 左右拖动"
        else -> "↕ 上下拖动"
    }
    Surface(
        modifier = Modifier
            .offset { pillOffset }
            .heightIn(min = 44.dp)
            .onSizeChanged { pillSize = it }
            .triggerAxisDragGesture(
                spotKey = selectedSpotId,
                config = effTrigger,
                movableSpanPx = geometry.movableSpanPx,
                horizontal = geometry.isHorizontalEdge,
                dragLock = dragLock,
                onPointerYChanged = onQuantizedPointerY,
                onDragActiveChange = onDragActiveChange,
                onUpdateTrigger = onUpdateTrigger
            )
            .semantics {
                contentDescription = if (geometry.isHorizontalEdge) "左右拖动触发区域手柄" else "上下拖动触发区域手柄"
            },
        shape = RoundedCornerShape(22.dp),
        color = accentColor,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compactDualLabel) 10.dp else 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = handleLabel,
                color = accentFg,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accentFg.copy(alpha = 0.22f)
            ) {
                Text(
                    text = "${effTrigger.touchOffsetPercent.coerceIn(0, 100)}%",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    color = accentFg,
                    style = GmoTypography.numericValueCompact,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun TriggerBallPreviewHandle(
    spotId: String,
    effBall: SuspensionBallConfig,
    safeScreenW: Float,
    safeScreenH: Float,
    safeDensityVal: Float,
    topClearancePx: Float,
    bottomClearancePx: Float,
    accentColor: Color,
    tokens: PanelOverlayTokens,
    onDragActiveChange: (Boolean) -> Unit,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit
) {
    key(spotId) {
        val ballDiameterDp = (effBall.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP) * 2).dp
        val ballAlpha = effBall.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
        val fgColor = contrastForegroundColor(accentColor)
        val ballPlacement = computeSuspensionBallPreviewPlacement(
            ballConfig = effBall,
            screenWidthPx = safeScreenW,
            screenHeightPx = safeScreenH,
            density = safeDensityVal
        )
        var badgeSize by remember { mutableStateOf(IntSize.Zero) }
        val badgeOffset = computeSuspensionBallBadgeOffset(
            ballPlacement = ballPlacement,
            badgeSizePx = badgeSize,
            screenWidthPx = safeScreenW,
            screenHeightPx = safeScreenH,
            density = safeDensityVal,
            topClearancePx = topClearancePx,
            bottomClearancePx = bottomClearancePx
        )
        Box(
            modifier = Modifier
                .offset { ballPlacement.offset }
                .size(ballDiameterDp.coerceAtLeast(48.dp))
                .suspensionBallDragGesture(
                    spotKey = spotId,
                    ballConfig = effBall,
                    spanX = ballPlacement.spanX,
                    spanY = ballPlacement.spanY,
                    onDragActiveChange = onDragActiveChange,
                    onUpdateBall = onUpdateBall
                )
                .semantics { contentDescription = "拖动悬浮球位置" },
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.size(ballDiameterDp),
                shape = CircleShape,
                color = accentColor.copy(alpha = ballAlpha),
                shadowElevation = 6.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "${ballPlacement.safePosXPercent},${ballPlacement.safePosYPercent}",
                        color = fgColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
        Surface(
            modifier = Modifier
                .offset { badgeOffset }
                .onSizeChanged { badgeSize = it },
            shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp),
            color = tokens.sheetBg.copy(alpha = 0.94f),
            shadowElevation = 4.dp
        ) {
            Text(
                text = "X ${ballPlacement.safePosXPercent}% · Y ${ballPlacement.safePosYPercent}%",
                color = tokens.textPrimary,
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun TriggerZoneBottomHudCard(
    activeSpotName: String,
    effTrigger: TriggerConfig,
    effBall: SuspensionBallConfig,
    isBallMode: Boolean,
    isHorizontalBar: Boolean,
    hasChanges: Boolean,
    dockTop: Boolean,
    collapsed: Boolean,
    maxHeightDp: Dp,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onToggleCollapsed: () -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit,
    onResetSelected: () -> Unit,
    onResetDefaults: () -> Unit,
    onCancel: () -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val liveGmo = GmoTheme.colors
    val gmoColors = remember(liveGmo, tokens.isDark) {
        if (liveGmo.isDark == tokens.isDark) liveGmo else resolveGmoColors(isDark = tokens.isDark, accentPreset = liveGmo.accentPreset)
    }
    val cardBorder = if (tokens.isDark) null else BorderStroke(0.5.dp, tokens.cardBorder)
    var edgeTab by remember { mutableStateOf(TriggerHudEdgeTab.GEOMETRY) }

    Surface(
        modifier = modifier
            .widthIn(max = 440.dp)
            .fillMaxWidth()
            .heightIn(max = maxHeightDp),
        shape = RoundedCornerShape(GmoMetricsDp.SHEET_RADIUS.dp),
        color = tokens.sheetBg.copy(alpha = 0.97f),
        border = cardBorder,
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TriggerHudHeaderRow(
                activeSpotName = activeSpotName,
                effTrigger = effTrigger,
                effBall = effBall,
                isBallMode = isBallMode,
                dockTop = dockTop,
                collapsed = collapsed,
                tokens = tokens,
                onToggleDock = onToggleDock,
                onToggleCollapsed = onToggleCollapsed
            )

            if (!collapsed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TriggerHudBodySection(
                        effTrigger = effTrigger,
                        effBall = effBall,
                        isBallMode = isBallMode,
                        isHorizontalBar = isHorizontalBar,
                        edgeTab = edgeTab,
                        tokens = tokens,
                        gmoColors = gmoColors,
                        onSelectEdgeTab = { edgeTab = it },
                        onUpdateTrigger = onUpdateTrigger,
                        onUpdateBall = onUpdateBall
                    )
                }
            }

            TriggerHudFooterSection(
                isBallMode = isBallMode,
                hasChanges = hasChanges,
                tokens = tokens,
                gmoColors = gmoColors,
                onCommit = onCommit,
                onCancel = onCancel,
                onResetDefaults = onResetDefaults,
                onResetSelected = onResetSelected
            )
        }
    }
}

@Composable
private fun TriggerHudBodySection(
    effTrigger: TriggerConfig,
    effBall: SuspensionBallConfig,
    isBallMode: Boolean,
    isHorizontalBar: Boolean,
    edgeTab: TriggerHudEdgeTab,
    tokens: PanelOverlayTokens,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onSelectEdgeTab: (TriggerHudEdgeTab) -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit
) {
    if (!isBallMode) {
        TriggerHudEdgeControls(
            effTrigger = effTrigger,
            isHorizontalBar = isHorizontalBar,
            selectedTab = edgeTab,
            onSelectTab = onSelectEdgeTab,
            tokens = tokens,
            gmoColors = gmoColors,
            onUpdateTrigger = onUpdateTrigger
        )
    } else {
        TriggerHudBallControls(
            effBall = effBall,
            gmoColors = gmoColors,
            onUpdateBall = onUpdateBall
        )
    }
}

@Composable
private fun TriggerHudFooterSection(
    isBallMode: Boolean,
    hasChanges: Boolean,
    tokens: PanelOverlayTokens,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
    onResetDefaults: () -> Unit,
    onResetSelected: () -> Unit
) {
    GmoFooterBar(
        primaryLabel = if (isBallMode) "完成位置调整" else "完成调整",
        onPrimaryClick = onCommit,
        secondaryLabel = "取消",
        onSecondaryClick = onCancel,
        leadingExtra = {
            TriggerHudActionChip(
                label = "默认",
                bg = tokens.surfaceControl,
                fg = tokens.textSecondary,
                onClick = onResetDefaults
            )
            if (hasChanges) {
                TriggerHudActionChip(
                    label = "还原",
                    bg = tokens.surfaceControl,
                    fg = tokens.textPrimary,
                    onClick = onResetSelected
                )
            }
        },
        colors = gmoColors
    )
}

private data class TriggerHudHeaderCopy(
    val title: String,
    val warningNote: String?,
    val badgeText: String
)

private fun resolveTriggerHudHeaderCopy(
    activeSpotName: String,
    effTrigger: TriggerConfig,
    effBall: SuspensionBallConfig,
    isBallMode: Boolean
): TriggerHudHeaderCopy {
    val fullLengthWarning = !isBallMode && effTrigger.touchHeightPercent >= 100
    val safeBallPctX = ((effBall.posXPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f) * 100).roundToInt()
    val safeBallPctY = ((effBall.posYPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f) * 100).roundToInt()
    val badge = if (isBallMode) {
        "X $safeBallPctX% · Y $safeBallPctY%"
    } else {
        "${effTrigger.triggerPosition.label} ${effTrigger.touchOffsetPercent.coerceIn(0, 100)}%"
    }
    val title = activeSpotName.ifBlank {
        if (isBallMode) "悬浮球位置" else "边缘触发区"
    }
    val warning = if (fullLengthWarning) "长度 100% 占满边缘，先减小长度后再拖动位置" else null
    return TriggerHudHeaderCopy(title, warning, badge)
}

@Composable
private fun TriggerHudHeaderRow(
    activeSpotName: String,
    effTrigger: TriggerConfig,
    effBall: SuspensionBallConfig,
    isBallMode: Boolean,
    dockTop: Boolean,
    collapsed: Boolean,
    tokens: PanelOverlayTokens,
    onToggleDock: () -> Unit,
    onToggleCollapsed: () -> Unit
) {
    val copy = resolveTriggerHudHeaderCopy(activeSpotName, effTrigger, effBall, isBallMode)
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = copy.title,
                style = GmoTypography.sheetTitle,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(tokens.accentSoft)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(text = copy.badgeText, color = tokens.accentText, style = GmoTypography.numericValueCompact)
            }
            TriggerHudCompactChip(
                label = if (dockTop) "↓底" else "↑顶",
                bg = tokens.surfaceControl,
                fg = tokens.textSecondary,
                onClick = onToggleDock
            )
            TriggerHudCompactChip(
                label = if (collapsed) "展开" else "收起",
                bg = tokens.surfaceControl,
                fg = tokens.textSecondary,
                onClick = onToggleCollapsed
            )
        }
        if (!collapsed && copy.warningNote != null) {
            Text(
                text = copy.warningNote,
                color = resolveTriggerHudWarningColor(tokens.isDark),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TriggerHudCompactChip(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun TriggerHudEdgeControls(
    effTrigger: TriggerConfig,
    isHorizontalBar: Boolean,
    selectedTab: TriggerHudEdgeTab,
    onSelectTab: (TriggerHudEdgeTab) -> Unit,
    tokens: PanelOverlayTokens,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val edgeChoices = remember(effTrigger.triggerWay) {
        resolveTriggerDragEdgeChoices(effTrigger.triggerWay).map { (pos, label) ->
            GmoSegmentOption(value = pos, label = label)
        }
    }
    GmoSegmentedControl(
        options = edgeChoices,
        selected = effTrigger.triggerPosition,
        onSelect = { pos -> onUpdateTrigger { it.withPosition(pos) } },
        colors = gmoColors
    )
    TriggerHudOffsetPresetRow(
        effTrigger = effTrigger,
        isHorizontalBar = isHorizontalBar,
        tokens = tokens,
        gmoColors = gmoColors,
        onUpdateTrigger = onUpdateTrigger
    )
    val tabOptions = remember {
        TriggerHudEdgeTab.entries.map { GmoSegmentOption(it, it.label) }
    }
    GmoSegmentedControl(
        options = tabOptions,
        selected = selectedTab,
        onSelect = onSelectTab,
        colors = gmoColors
    )
    when (selectedTab) {
        TriggerHudEdgeTab.GEOMETRY -> {
            TriggerHudLengthSlider(effTrigger, gmoColors, onUpdateTrigger)
            TriggerHudThicknessSlider(effTrigger, gmoColors, onUpdateTrigger)
            if (effTrigger.triggerWay == TriggerWay.SIDE_PULLDOWN) {
                TriggerHudSidePullInsetSlider(effTrigger, gmoColors, onUpdateTrigger)
            }
        }
        TriggerHudEdgeTab.APPEARANCE -> {
            if (effTrigger.touchVisible) {
                TriggerHudOpacitySlider(effTrigger, gmoColors, onUpdateTrigger)
                TriggerHudColorSwatchRow(effTrigger, tokens, onUpdateTrigger)
            } else {
                Text(
                    text = "当前为隐形热区（入口仍启用，开启上方「指示条可见」后可调透明度与高亮色）",
                    fontSize = 11.5.sp,
                    color = tokens.textSecondary,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TriggerHudOffsetPresetRow(
    effTrigger: TriggerConfig,
    isHorizontalBar: Boolean,
    tokens: PanelOverlayTokens,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val offsetPresets = if (isHorizontalBar) {
        listOf(20 to "偏左", 50 to "居中", 80 to "偏右")
    } else {
        listOf(25 to "偏上", 50 to "居中", 75 to "偏下")
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            offsetPresets.forEach { (preset, label) ->
                val activePreset = effTrigger.touchOffsetPercent in (preset - 3)..(preset + 3)
                TriggerHudCompactChip(
                    label = label,
                    bg = if (activePreset) tokens.accentSoft else tokens.surfaceWell,
                    fg = if (activePreset) tokens.accentText else tokens.textSecondary,
                    onClick = { onUpdateTrigger { it.withTouchGeometry(offsetPercent = preset) } }
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                if (effTrigger.touchVisible) "指示条可见" else "隐形热区",
                color = tokens.textSecondary,
                fontSize = 11.5.sp
            )
            GmoCompactSwitch(
                checked = effTrigger.touchVisible,
                onCheckedChange = { visible ->
                    onUpdateTrigger { it.copy(touchVisible = visible).syncLegacyMirrors() }
                },
                colors = gmoColors
            )
        }
    }
}

@Composable
private fun TriggerHudLengthSlider(
    effTrigger: TriggerConfig,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val safeHeight = effTrigger.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT)
    GmoSlimSliderRow(
        label = "热区长度",
        value = safeHeight.toFloat(),
        valueRange = MIN_TOUCH_HEIGHT_PERCENT.toFloat()..MAX_TOUCH_HEIGHT_PERCENT.toFloat(),
        valueText = "$safeHeight%",
        step = 1f,
        nudgeStep = 5f,
        dragPeekEnabled = false,
        onValueChange = { next -> onUpdateTrigger { it.withTouchGeometry(heightPercent = next.roundToInt()) } },
        colors = gmoColors
    )
}

@Composable
private fun TriggerHudThicknessSlider(
    effTrigger: TriggerConfig,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val safeWidth = effTrigger.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT)
    GmoSlimSliderRow(
        label = "热区厚度",
        value = safeWidth.toFloat(),
        valueRange = MIN_TOUCH_WIDTH_PERCENT.toFloat()..MAX_TOUCH_WIDTH_PERCENT.toFloat(),
        valueText = "$safeWidth%",
        step = 1f,
        nudgeStep = 1f,
        dragPeekEnabled = false,
        onValueChange = { next -> onUpdateTrigger { it.withTouchGeometry(widthPercent = next.roundToInt()) } },
        colors = gmoColors
    )
}

@Composable
private fun TriggerHudOpacitySlider(
    effTrigger: TriggerConfig,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val alphaPct = (effTrigger.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA) * 100f).roundToInt()
    GmoSlimSliderRow(
        label = "指示透明度",
        value = alphaPct.toFloat(),
        valueRange = (MIN_TOUCH_ALPHA * 100f)..(MAX_TOUCH_ALPHA * 100f),
        valueText = if (effTrigger.touchVisible) "$alphaPct%" else "已隐藏",
        step = 1f,
        nudgeStep = 5f,
        enabled = effTrigger.touchVisible,
        dragPeekEnabled = false,
        onValueChange = { next ->
            onUpdateTrigger {
                it.copy(
                    touchAlpha = (next / 100f).sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA)
                ).syncLegacyMirrors()
            }
        },
        colors = gmoColors
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriggerHudColorSwatchRow(
    effTrigger: TriggerConfig,
    tokens: PanelOverlayTokens,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val selectedRgb = (if (effTrigger.touchColorHex == 0L) DEFAULT_EDGE_TRIGGER_COLOR_HEX else effTrigger.touchColorHex) and 0x00FFFFFFL
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TRIGGER_HUD_COLOR_CHOICES.forEach { (label, hex) ->
            val active = (hex and 0x00FFFFFFL) == selectedRgb
            val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
            Row(
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .clip(shape)
                    .background(if (active) tokens.accentSoft else tokens.surfaceWell)
                    .clickable(enabled = effTrigger.touchVisible) {
                        onUpdateTrigger { it.copy(touchColorHex = hex).syncLegacyMirrors() }
                    }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(hex or 0xFF000000L))
                        .border(0.8.dp, tokens.cardBorder, CircleShape)
                )
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (!effTrigger.touchVisible) tokens.textMuted else if (active) tokens.accentText else tokens.textSecondary
                )
            }
        }
    }
}

@Composable
private fun TriggerHudSidePullInsetSlider(
    effTrigger: TriggerConfig,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    val dpVal = effTrigger.sidePullHorizontalOffsetDp
    GmoSlimSliderRow(
        label = "侧边内缩距离",
        value = if (dpVal >= 0) dpVal.coerceIn(0, MAX_SIDE_PULL_OFFSET_DP).toFloat() else 32f,
        valueRange = 0f..MAX_SIDE_PULL_OFFSET_DP.toFloat(),
        valueText = if (dpVal < 0) "自动避让" else "${dpVal}dp",
        step = 1f,
        nudgeStep = 4f,
        dragPeekEnabled = false,
        onReset = if (dpVal >= 0) ({
            onUpdateTrigger { it.copy(sidePullHorizontalOffsetDp = -1).syncLegacyMirrors() }
        }) else null,
        onValueChange = { next ->
            onUpdateTrigger {
                it.copy(sidePullHorizontalOffsetDp = next.roundToInt().coerceIn(0, MAX_SIDE_PULL_OFFSET_DP))
                    .syncLegacyMirrors()
            }
        },
        colors = gmoColors
    )
}

@Composable
private fun TriggerHudBallControls(
    effBall: SuspensionBallConfig,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit
) {
    val safeRadius = effBall.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)
    val alphaPct = (effBall.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA) * 100f).roundToInt()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GmoSlimSliderRow(
            label = "悬浮球半径",
            value = safeRadius.toFloat(),
            valueRange = MIN_BALL_RADIUS_DP.toFloat()..MAX_BALL_RADIUS_DP.toFloat(),
            valueText = "${safeRadius}dp",
            step = 1f,
            nudgeStep = 2f,
            dragPeekEnabled = false,
            onValueChange = { next ->
                onUpdateBall { it.copy(radiusDp = next.roundToInt().coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)) }
            },
            colors = gmoColors
        )
        GmoSlimSliderRow(
            label = "悬浮球透明度",
            value = alphaPct.toFloat(),
            valueRange = (MIN_BALL_ALPHA * 100f)..(MAX_BALL_ALPHA * 100f),
            valueText = "$alphaPct%",
            step = 1f,
            nudgeStep = 5f,
            dragPeekEnabled = false,
            onValueChange = { next ->
                onUpdateBall {
                    it.copy(alpha = (next / 100f).sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA))
                }
            },
            colors = gmoColors
        )
    }
}

@Composable
private fun TriggerHudActionChip(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun Modifier.triggerAxisDragGesture(
    spotKey: String,
    config: TriggerConfig,
    movableSpanPx: Float,
    horizontal: Boolean,
    dragLock: TriggerEdgeDragLock,
    onPointerYChanged: (Float?) -> Unit,
    onDragActiveChange: (Boolean) -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
): Modifier {
    val coordinatesRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latestConfig by rememberUpdatedState(config)
    val latestSpan by rememberUpdatedState(movableSpanPx)
    val latestPointerY by rememberUpdatedState(onPointerYChanged)
    val latestDragActive by rememberUpdatedState(onDragActiveChange)
    val latestUpdate by rememberUpdatedState(onUpdateTrigger)
    val ownership = LocalPanelGestureOwnership.current
    val owner = remember { Any() }
    val dragOwner = remember { Any() }
    DisposableEffect(ownership, owner, dragLock, dragOwner) {
        onDispose {
            ownership.release(owner)
            if (dragLock.release(dragOwner)) {
                latestDragActive(false)
                if (!horizontal) latestPointerY(null)
            }
        }
    }
    return onGloballyPositioned { coordinatesRef[0] = it }.pointerInput(spotKey, horizontal, ownership, dragLock) {
        awaitEachGesture {
            runTriggerAxisDragSession(
                horizontal = horizontal,
                ownership = ownership,
                owner = owner,
                dragLock = dragLock,
                dragOwner = dragOwner,
                coordinatesProvider = { coordinatesRef[0] },
                spanProvider = { latestSpan },
                currentOffsetProvider = { latestConfig.touchOffsetPercent },
                onPointerY = latestPointerY,
                onDragActive = latestDragActive,
                onOffsetChanged = { nextPct -> latestUpdate { it.withTouchGeometry(offsetPercent = nextPct) } }
            )
        }
    }
}

@Suppress("LongParameterList")
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.runTriggerAxisDragSession(
    horizontal: Boolean,
    ownership: com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership,
    owner: Any,
    dragLock: TriggerEdgeDragLock,
    dragOwner: Any,
    coordinatesProvider: () -> LayoutCoordinates?,
    spanProvider: () -> Float,
    currentOffsetProvider: () -> Int,
    onPointerY: (Float?) -> Unit,
    onDragActive: (Boolean) -> Unit,
    onOffsetChanged: (Int) -> Unit
) {
    val down = awaitFirstDown(requireUnconsumed = true)
    val originRoot = coordinatesProvider()?.takeIf { it.isAttached }?.localToRoot(down.position) ?: return
    if (!dragLock.tryAcquire(dragOwner)) return
    down.consume()
    if (!horizontal) onPointerY(originRoot.y)
    onDragActive(true)
    ownership.acquire(owner)
    try {
        trackTriggerAxisDragLoop(
            pointerId = down.id,
            originRoot = originRoot,
            startOffset = currentOffsetProvider(),
            spanProvider = spanProvider,
            horizontal = horizontal,
            coordinatesProvider = coordinatesProvider,
            currentOffsetProvider = currentOffsetProvider,
            isDragOwner = { dragLock.isOwner(dragOwner) },
            onPointerY = onPointerY,
            onOffsetChanged = onOffsetChanged
        )
    } finally {
        ownership.release(owner)
        if (dragLock.release(dragOwner)) {
            onDragActive(false)
            if (!horizontal) onPointerY(null)
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.trackTriggerAxisDragLoop(
    pointerId: androidx.compose.ui.input.pointer.PointerId,
    originRoot: Offset,
    startOffset: Int,
    spanProvider: () -> Float,
    horizontal: Boolean,
    coordinatesProvider: () -> LayoutCoordinates?,
    currentOffsetProvider: () -> Int,
    isDragOwner: () -> Boolean,
    onPointerY: (Float?) -> Unit,
    onOffsetChanged: (Int) -> Unit
) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val point = event.changes.firstOrNull { it.id == pointerId } ?: break
        if (!point.pressed || !isDragOwner()) {
            if (!point.pressed) point.consume()
            break
        }
        val currentRoot = coordinatesProvider()?.takeIf { it.isAttached }?.localToRoot(point.position) ?: break
        val delta = if (horizontal) currentRoot.x - originRoot.x else currentRoot.y - originRoot.y
        point.consume()
        if (!horizontal) onPointerY(currentRoot.y)
        val nextPct = draggedTriggerOffsetPercent(startOffset, delta, spanProvider())
        if (nextPct != currentOffsetProvider()) onOffsetChanged(nextPct)
    }
}

@Composable
private fun Modifier.suspensionBallDragGesture(
    spotKey: String,
    ballConfig: SuspensionBallConfig,
    spanX: Float,
    spanY: Float,
    onDragActiveChange: (Boolean) -> Unit,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit
): Modifier {
    val coordinatesRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latestBall by rememberUpdatedState(ballConfig)
    val latestSpanX by rememberUpdatedState(spanX)
    val latestSpanY by rememberUpdatedState(spanY)
    val latestDragActive by rememberUpdatedState(onDragActiveChange)
    val latestUpdate by rememberUpdatedState(onUpdateBall)
    val ownership = LocalPanelGestureOwnership.current
    val owner = remember { Any() }
    DisposableEffect(ownership, owner) { onDispose { ownership.release(owner) } }
    return onGloballyPositioned { coordinatesRef[0] = it }.pointerInput(spotKey, ownership) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val originRoot = coordinatesRef[0]?.takeIf { it.isAttached }?.localToRoot(down.position)
                ?: return@awaitEachGesture
            val startX = (latestBall.posXPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
            val startY = (latestBall.posYPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
            var lastCommittedX = startX
            var lastCommittedY = startY
            down.consume()
            latestDragActive(true)
            ownership.acquire(owner)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val point = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!point.pressed) {
                        point.consume()
                        break
                    }
                    val currentRoot = coordinatesRef[0]?.takeIf { it.isAttached }?.localToRoot(point.position) ?: break
                    val delta = currentRoot - originRoot
                    point.consume()
                    val quantized = quantizeDraggedBallPosition(
                        startX = startX,
                        startY = startY,
                        dxPx = delta.x,
                        dyPx = delta.y,
                        spanX = latestSpanX,
                        spanY = latestSpanY,
                        currentX = lastCommittedX,
                        currentY = lastCommittedY
                    )
                    if (quantized != null) {
                        lastCommittedX = quantized.first
                        lastCommittedY = quantized.second
                        latestUpdate { it.copy(posXPercent = quantized.first, posYPercent = quantized.second) }
                    }
                }
            } finally {
                latestDragActive(false)
                ownership.release(owner)
            }
        }
    }
}
