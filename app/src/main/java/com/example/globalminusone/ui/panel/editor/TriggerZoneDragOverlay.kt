package com.example.globalminusone.ui.panel.editor

import android.graphics.Rect
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.sanitizeFiniteIn
import com.example.globalminusone.data.style.GmoMetricsDp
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

internal enum class TriggerHudEdgeMetric(val label: String) {
    LENGTH("长度"),
    THICKNESS("厚度"),
    OPACITY("透明度")
}

internal enum class TriggerHudBallMetric(val label: String) {
    RADIUS("半径"),
    OPACITY("透明度")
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

internal fun computeTriggerHandlePillOffset(
    geometry: TriggerZonePreviewGeometry,
    pillSizePx: IntSize,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
    topClearancePx: Float = 0f,
    bottomClearancePx: Float = 0f
): IntOffset {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val gX = (geometry.xPx.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, metrics.screenWidthPx)
    val gY = (geometry.yPx.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, metrics.screenHeightPx)
    val gW = (geometry.widthPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val gH = (geometry.heightPx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val pillW = pillSizePx.width.takeIf { it > 0 }?.toFloat() ?: (148f * metrics.density)
    val pillH = pillSizePx.height.takeIf { it > 0 }?.toFloat() ?: (48f * metrics.density)
    val edgeGapPx = 10f * metrics.density
    val maxPillX = (metrics.screenWidthPx - pillW - 8f).coerceAtLeast(0f)
    val minPillX = 8f.coerceAtMost(maxPillX)
    val pillX = when (geometry.position) {
        TriggerPosition.LEFT -> maxOf(gX + gW + edgeGapPx, 24f * metrics.density).coerceIn(0f, maxPillX)
        TriggerPosition.RIGHT -> minOf(gX - pillW - edgeGapPx, metrics.screenWidthPx - pillW - 24f * metrics.density).coerceIn(minPillX, maxPillX)
        else -> (gX + (gW - pillW) / 2f).coerceIn(minPillX, maxPillX)
    }
    val safeTopClearance = (topClearancePx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val safeBottomClearance = (bottomClearancePx.takeIf { it.isFinite() } ?: 0f).coerceAtLeast(0f)
    val topSafePx = maxOf(64f * metrics.density, safeTopClearance)
    val bottomSafePx = maxOf(220f * metrics.density, safeBottomClearance)
    val maxVerticalY = (metrics.screenHeightPx - pillH).coerceAtLeast(0f)
    val minY = topSafePx.coerceAtMost(maxVerticalY)
    val maxY = (metrics.screenHeightPx - bottomSafePx - pillH).coerceAtLeast(minY).coerceAtMost(maxVerticalY)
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
    val safePosYPercent: Int
)

internal fun computeSuspensionBallPreviewPlacement(
    ballConfig: SuspensionBallConfig,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float
): SuspensionBallPreviewPlacement {
    val metrics = sanitizeTriggerOverlayMetrics(screenWidthPx, screenHeightPx, density)
    val ballDiameterDp = ballConfig.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP) * 2
    val ballPx = (ballDiameterDp * metrics.density).coerceAtLeast(48f)
    val spanX = (metrics.screenWidthPx - ballPx).coerceAtLeast(1f)
    val spanY = (metrics.screenHeightPx - ballPx).coerceAtLeast(1f)
    val safePosX = (ballConfig.posXPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
    val safePosY = (ballConfig.posYPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
    return SuspensionBallPreviewPlacement(
        offset = IntOffset((spanX * safePosX).roundToInt(), (spanY * safePosY).roundToInt()),
        spanX = spanX,
        spanY = spanY,
        safePosYPercent = (safePosY * 100f).roundToInt()
    )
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

internal fun draggedTriggerHeightPercent(
    startHeightPercent: Int,
    deltaHeightPx: Float,
    totalAxisPx: Float
): Int {
    if (!deltaHeightPx.isFinite() || !totalAxisPx.isFinite() || totalAxisPx <= 1f) {
        return startHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT)
    }
    val startPx = totalAxisPx * (startHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT) / 100f)
    val nextPx = (startPx + deltaHeightPx).coerceIn(totalAxisPx * 0.05f, totalAxisPx)
    return ((nextPx / totalAxisPx) * 100f).roundToInt().coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT)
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
    onDone: () -> Unit
) {
    val density = LocalDensity.current
    val palette = LocalPanelPalette.current
    val hostView = LocalView.current
    val spotProj = rememberMultiSpotDragProjection(
        triggerConfig, suspensionBallConfig, triggerSpots,
        onUpdateTrigger, onUpdateSuspensionBall, onUpdateTriggerSpot
    )
    val effTrigger = spotProj.effectiveTrigger
    val effBall = spotProj.effectiveBall
    val effUpdateTrigger = spotProj.onUpdateTrigger
    val effUpdateBall = spotProj.onUpdateBall
    val isBallMode = effTrigger.triggerWay == TriggerWay.SUSPENSION_BALL
    val isHorizontalBar = !isBallMode &&
        effTrigger.triggerWay != TriggerWay.SIDE_PULLDOWN &&
        (effTrigger.triggerPosition == TriggerPosition.TOP || effTrigger.triggerPosition == TriggerPosition.BOTTOM)
    var quantizedDragPointerY by remember(spotProj.selectedSpotId) { mutableStateOf<Float?>(null) }
    var topBarHeightPx by remember { mutableFloatStateOf(0f) }
    var bottomHudHeightPx by remember { mutableFloatStateOf(0f) }
    var showDiscardConfirm by remember { mutableStateOf(false) }

    val requestCancel: () -> Unit = {
        when (resolveTriggerHudCancelOutcome(spotProj.hasAnyChanges)) {
            TriggerHudCancelOutcome.CLOSE_IMMEDIATELY -> onDone()
            TriggerHudCancelOutcome.PROMPT_DISCARD -> showDiscardConfirm = true
        }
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
    val safeAreaInsets = remember(hostView, safeScreenW, safeScreenH) {
        queryTriggerSafeAreaInsets(
            windowManager = null,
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

    DisposableEffect(hostView, geometries, isBallMode, safeScreenW, safeScreenH, safeDensityVal, quantizedDragPointerY) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !isBallMode) {
            val rects = computeTriggerDragExclusionBands(
                geometries = geometries,
                screenWidthPx = safeScreenW,
                screenHeightPx = safeScreenH,
                density = safeDensityVal,
                activeDragPointerY = quantizedDragPointerY
            ).map { Rect(it.left, it.top, it.right, it.bottom) }
            runCatching { hostView.systemGestureExclusionRects = rects }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "TRIGGER_HUD_EXCLUSION_FAIL",
                    "设置触发编辑手势排除区失败: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                )
            }
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { hostView.systemGestureExclusionRects = emptyList() }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.OVERLAY,
                        "TRIGGER_HUD_EXCLUSION_FAIL",
                        "清理触发编辑手势排除区失败: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                    )
                }
            }
        }
    }

    val hudTokens = currentPanelOverlayTokens(isDark = palette.isDark)
    val topClearancePx = if (topBarHeightPx > 0f) topBarHeightPx + 8f * safeDensityVal else 0f
    val bottomClearancePx = if (bottomHudHeightPx > 0f) bottomHudHeightPx + 8f * safeDensityVal else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.22f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* Absorb stray background taps while adjusting trigger zone */ }
    ) {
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
                accentColor = hudTokens.accent,
                accentFg = hudTokens.accentFg,
                onQuantizedPointerY = { rawY ->
                    val next = quantizeExclusionAnchorY(rawY, safeDensityVal)
                    if (next != quantizedDragPointerY) quantizedDragPointerY = next
                },
                onUpdateTrigger = effUpdateTrigger
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { bottomHudHeightPx = it.height.toFloat() }
        ) {
            TriggerZoneBottomHudCard(
                effTrigger = effTrigger,
                effBall = effBall,
                isBallMode = isBallMode,
                isHorizontalBar = isHorizontalBar,
                hasChanges = spotProj.hasChangesForSelected,
                tokens = hudTokens,
                onUpdateTrigger = effUpdateTrigger,
                onUpdateBall = effUpdateBall,
                onResetSelected = spotProj.onResetSelected,
                onResetDefaults = spotProj.onResetSelectedToDefaults,
                onCancel = requestCancel,
                onCommit = {
                    if (spotProj.onCommit()) {
                        onDone()
                    }
                },
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { topBarHeightPx = it.height.toFloat() }
        ) {
            TriggerZoneMultiSpotBar(
                enabledSpots = spotProj.enabledSpots,
                selectedSpotId = spotProj.selectedSpotId,
                tokens = hudTokens,
                onSelectSpot = spotProj.onSelectSpot
            )
        }

        if (isBallMode) {
            TriggerBallPreviewHandle(
                spotId = spotProj.selectedSpotId,
                effBall = effBall,
                safeScreenW = safeScreenW,
                safeScreenH = safeScreenH,
                safeDensityVal = safeDensityVal,
                accentColor = hudTokens.accent,
                onUpdateBall = effUpdateBall
            )
        }

        if (showDiscardConfirm) {
            PanelConfirmDialog(
                spec = GmoConfirmSpec(
                    title = "放弃触发区域修改？",
                    message = "当前仍有未保存的触发区域调整，退出后将丢失这些改动。",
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

@Composable
private fun TriggerEdgePreviewCanvasAndHandles(
    geometries: List<TriggerZonePreviewGeometry>,
    effTrigger: TriggerConfig,
    selectedSpotId: String,
    activeRightSide: Boolean,
    safeScreenW: Float,
    safeScreenH: Float,
    safeDensityVal: Float,
    topClearancePx: Float,
    bottomClearancePx: Float,
    accentColor: Color,
    accentFg: Color,
    onQuantizedPointerY: (Float?) -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    TriggerEdgeGuideCanvas(
        geometries = geometries,
        effTrigger = effTrigger,
        accentColor = accentColor
    )

    val primaryHandleSide = resolvePrimaryTriggerHandleSide(effTrigger, activeRightSide)

    geometries.forEach { g ->
        key(selectedSpotId, g.position) {
            TriggerEdgeStripAndHandle(
                geometry = g,
                effTrigger = effTrigger,
                selectedSpotId = selectedSpotId,
                showHandlePill = g.position == primaryHandleSide,
                safeScreenW = safeScreenW,
                safeScreenH = safeScreenH,
                safeDensityVal = safeDensityVal,
                topClearancePx = topClearancePx,
                bottomClearancePx = bottomClearancePx,
                accentColor = accentColor,
                accentFg = accentFg,
                onQuantizedPointerY = onQuantizedPointerY,
                onUpdateTrigger = onUpdateTrigger
            )
        }
    }
}

private fun resolvePrimaryTriggerHandleSide(
    effTrigger: TriggerConfig,
    activeRightSide: Boolean
): TriggerPosition = when {
    effTrigger.triggerPosition == TriggerPosition.BOTH -> if (activeRightSide) TriggerPosition.RIGHT else TriggerPosition.LEFT
    effTrigger.triggerWay == TriggerWay.SIDE_PULLDOWN &&
        effTrigger.triggerPosition !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT) -> TriggerPosition.LEFT
    else -> effTrigger.triggerPosition
}

@Composable
private fun TriggerEdgeGuideCanvas(
    geometries: List<TriggerZonePreviewGeometry>,
    effTrigger: TriggerConfig,
    accentColor: Color
) {
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f) }
    val barBaseColor = resolveTriggerOverlayBarColor(effTrigger.touchColorHex, accentColor)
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

@Composable
private fun TriggerEdgeStripAndHandle(
    geometry: TriggerZonePreviewGeometry,
    effTrigger: TriggerConfig,
    selectedSpotId: String,
    showHandlePill: Boolean,
    safeScreenW: Float,
    safeScreenH: Float,
    safeDensityVal: Float,
    topClearancePx: Float,
    bottomClearancePx: Float,
    accentColor: Color,
    accentFg: Color,
    onQuantizedPointerY: (Float?) -> Unit,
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
                onPointerYChanged = onQuantizedPointerY,
                onUpdateTrigger = onUpdateTrigger
            )
            .semantics { contentDescription = "触发条边缘拖动区" }
    )

    if (!showHandlePill) return
    var pillSize by remember { mutableStateOf(IntSize.Zero) }
    val pillOffset = computeTriggerHandlePillOffset(
        geometry = geometry,
        pillSizePx = pillSize,
        screenWidthPx = safeScreenW,
        screenHeightPx = safeScreenH,
        density = safeDensityVal,
        topClearancePx = topClearancePx,
        bottomClearancePx = bottomClearancePx
    )
    Surface(
        modifier = Modifier
            .offset { pillOffset }
            .heightIn(min = 48.dp)
            .onSizeChanged { pillSize = it }
            .triggerAxisDragGesture(
                spotKey = selectedSpotId,
                config = effTrigger,
                movableSpanPx = geometry.movableSpanPx,
                horizontal = geometry.isHorizontalEdge,
                onPointerYChanged = onQuantizedPointerY,
                onUpdateTrigger = onUpdateTrigger
            )
            .semantics {
                contentDescription = if (geometry.isHorizontalEdge) "左右拖动触发区域手柄" else "上下拖动触发区域手柄"
            },
        shape = RoundedCornerShape(24.dp),
        color = accentColor,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (geometry.isHorizontalEdge) "↔ 左右拖动" else "↕ 上下拖动",
                color = accentFg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accentFg.copy(alpha = 0.22f)
            ) {
                Text(
                    text = "${effTrigger.touchOffsetPercent}%",
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    color = accentFg,
                    style = GmoTypography.numericValueCompact,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun TriggerBallPreviewHandle(
    spotId: String,
    effBall: SuspensionBallConfig,
    safeScreenW: Float,
    safeScreenH: Float,
    safeDensityVal: Float,
    accentColor: Color,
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
        Box(
            modifier = Modifier
                .offset { ballPlacement.offset }
                .size(ballDiameterDp.coerceAtLeast(48.dp))
                .suspensionBallDragGesture(
                    spotKey = spotId,
                    ballConfig = effBall,
                    spanX = ballPlacement.spanX,
                    spanY = ballPlacement.spanY,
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
                        text = "${ballPlacement.safePosYPercent}%",
                        color = fgColor,
                        style = GmoTypography.numericValueCompact,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriggerZoneBottomHudCard(
    effTrigger: TriggerConfig,
    effBall: SuspensionBallConfig,
    isBallMode: Boolean,
    isHorizontalBar: Boolean,
    hasChanges: Boolean,
    tokens: PanelOverlayTokens,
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
    var edgeMetric by remember { mutableStateOf(TriggerHudEdgeMetric.LENGTH) }
    var ballMetric by remember { mutableStateOf(TriggerHudBallMetric.RADIUS) }

    Surface(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .heightIn(max = 360.dp),
        shape = RoundedCornerShape(GmoMetricsDp.SHEET_RADIUS.dp),
        color = tokens.sheetBg.copy(alpha = 0.97f),
        border = cardBorder,
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TriggerHudHeaderRow(
                effTrigger = effTrigger,
                effBall = effBall,
                isBallMode = isBallMode,
                isHorizontalBar = isHorizontalBar,
                tokens = tokens
            )

            if (!isBallMode) {
                TriggerHudEdgeControls(
                    effTrigger = effTrigger,
                    isHorizontalBar = isHorizontalBar,
                    selectedMetric = edgeMetric,
                    onSelectMetric = { edgeMetric = it },
                    tokens = tokens,
                    gmoColors = gmoColors,
                    onUpdateTrigger = onUpdateTrigger
                )
            } else {
                TriggerHudBallControls(
                    effBall = effBall,
                    selectedMetric = ballMetric,
                    onSelectMetric = { ballMetric = it },
                    gmoColors = gmoColors,
                    onUpdateBall = onUpdateBall
                )
            }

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
    }
}

@Composable
private fun TriggerHudHeaderRow(
    effTrigger: TriggerConfig,
    effBall: SuspensionBallConfig,
    isBallMode: Boolean,
    isHorizontalBar: Boolean,
    tokens: PanelOverlayTokens
) {
    val fullLengthWarning = !isBallMode && effTrigger.touchHeightPercent >= 100
    val safeBallPctX = ((effBall.posXPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f) * 100).roundToInt()
    val safeBallPctY = ((effBall.posYPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f) * 100).roundToInt()
    val pctText = if (isBallMode) {
        "X $safeBallPctX% · Y $safeBallPctY%"
    } else {
        "${effTrigger.triggerPosition.label} · 位置 ${effTrigger.touchOffsetPercent}%"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = when {
                    isBallMode -> "调整悬浮球位置与外观"
                    isHorizontalBar -> "调整${effTrigger.triggerPosition.label}触发区域"
                    else -> "调整边缘触发区域"
                },
                style = GmoTypography.sheetTitle,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when {
                    isBallMode -> "按住高亮悬浮球自由拖动，可在下方微调半径与透明度"
                    fullLengthWarning -> "当前长度 100% 占满边缘，请先减小长度再拖动位置"
                    isHorizontalBar -> "拖动「↔ 左右拖动」胶囊或高亮触发条水平移动"
                    else -> "拖动「↕ 上下拖动」胶囊或高亮触发条垂直移动"
                },
                color = if (fullLengthWarning) resolveTriggerHudWarningColor(tokens.isDark) else tokens.textSecondary,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                .background(tokens.accentSoft)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                text = pctText,
                color = tokens.accentText,
                style = GmoTypography.numericValueCompact
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriggerHudEdgeControls(
    effTrigger: TriggerConfig,
    isHorizontalBar: Boolean,
    selectedMetric: TriggerHudEdgeMetric,
    onSelectMetric: (TriggerHudEdgeMetric) -> Unit,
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

    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = tokens.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TriggerHudOffsetPresetRow(
                effTrigger = effTrigger,
                isHorizontalBar = isHorizontalBar,
                tokens = tokens,
                gmoColors = gmoColors,
                onUpdateTrigger = onUpdateTrigger
            )
            val metricOptions = remember {
                TriggerHudEdgeMetric.entries.map { GmoSegmentOption(value = it, label = it.label) }
            }
            GmoSegmentedControl(
                options = metricOptions,
                selected = selectedMetric,
                onSelect = onSelectMetric,
                colors = gmoColors
            )
            TriggerHudEdgeMetricSlider(
                effTrigger = effTrigger,
                selectedMetric = selectedMetric,
                gmoColors = gmoColors,
                onUpdateTrigger = onUpdateTrigger
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        offsetPresets.forEach { (preset, label) ->
            val activePreset = effTrigger.touchOffsetPercent in (preset - 3)..(preset + 3)
            TriggerHudActionChip(
                label = label,
                bg = if (activePreset) tokens.accentSoft else tokens.surfaceWell,
                fg = if (activePreset) tokens.accentText else tokens.textSecondary,
                onClick = { onUpdateTrigger { it.withTouchGeometry(offsetPercent = preset) } }
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("可见", color = tokens.textSecondary, fontSize = 11.5.sp)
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
private fun TriggerHudEdgeMetricSlider(
    effTrigger: TriggerConfig,
    selectedMetric: TriggerHudEdgeMetric,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
) {
    when (selectedMetric) {
        TriggerHudEdgeMetric.LENGTH -> {
            GmoSlimSliderRow(
                label = "热区长度",
                value = effTrigger.touchHeightPercent.toFloat(),
                valueRange = MIN_TOUCH_HEIGHT_PERCENT.toFloat()..MAX_TOUCH_HEIGHT_PERCENT.toFloat(),
                valueText = "${effTrigger.touchHeightPercent}%",
                step = 1f,
                nudgeStep = 5f,
                dragPeekEnabled = false,
                onValueChange = { next ->
                    onUpdateTrigger { it.withTouchGeometry(heightPercent = next.roundToInt()) }
                },
                colors = gmoColors
            )
        }
        TriggerHudEdgeMetric.THICKNESS -> {
            GmoSlimSliderRow(
                label = "热区厚度",
                value = effTrigger.touchWidthPercent.toFloat(),
                valueRange = MIN_TOUCH_WIDTH_PERCENT.toFloat()..MAX_TOUCH_WIDTH_PERCENT.toFloat(),
                valueText = "${effTrigger.touchWidthPercent}%",
                step = 1f,
                nudgeStep = 1f,
                dragPeekEnabled = false,
                onValueChange = { next ->
                    onUpdateTrigger { it.withTouchGeometry(widthPercent = next.roundToInt()) }
                },
                colors = gmoColors
            )
        }
        TriggerHudEdgeMetric.OPACITY -> {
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
    }
}

@Composable
private fun TriggerHudBallControls(
    effBall: SuspensionBallConfig,
    selectedMetric: TriggerHudBallMetric,
    onSelectMetric: (TriggerHudBallMetric) -> Unit,
    gmoColors: com.example.globalminusone.theme.GmoColors,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = gmoColors.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val metricOptions = remember {
                TriggerHudBallMetric.entries.map { GmoSegmentOption(value = it, label = it.label) }
            }
            GmoSegmentedControl(
                options = metricOptions,
                selected = selectedMetric,
                onSelect = onSelectMetric,
                colors = gmoColors
            )
            when (selectedMetric) {
                TriggerHudBallMetric.RADIUS -> {
                    GmoSlimSliderRow(
                        label = "悬浮球半径",
                        value = effBall.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP).toFloat(),
                        valueRange = MIN_BALL_RADIUS_DP.toFloat()..MAX_BALL_RADIUS_DP.toFloat(),
                        valueText = "${effBall.radiusDp}dp",
                        step = 1f,
                        nudgeStep = 2f,
                        dragPeekEnabled = false,
                        onValueChange = { next ->
                            onUpdateBall { it.copy(radiusDp = next.roundToInt().coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP)) }
                        },
                        colors = gmoColors
                    )
                }
                TriggerHudBallMetric.OPACITY -> {
                    val alphaPct = (effBall.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA) * 100f).roundToInt()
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
        }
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
    onPointerYChanged: (Float?) -> Unit,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit
): Modifier {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestConfig by rememberUpdatedState(config)
    val latestSpan by rememberUpdatedState(movableSpanPx)
    val latestPointerY by rememberUpdatedState(onPointerYChanged)
    val latestUpdate by rememberUpdatedState(onUpdateTrigger)
    val ownership = LocalPanelGestureOwnership.current
    val owner = remember { Any() }
    DisposableEffect(ownership, owner) { onDispose { ownership.release(owner) } }
    return onGloballyPositioned { coordinates = it }.pointerInput(spotKey, horizontal, ownership) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val originRoot = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position) ?: return@awaitEachGesture
            down.consume()
            if (!horizontal) latestPointerY(originRoot.y)
            ownership.acquire(owner)
            try {
                trackTriggerAxisDragLoop(
                    pointerId = down.id,
                    originRoot = originRoot,
                    startOffset = latestConfig.touchOffsetPercent,
                    span = latestSpan,
                    horizontal = horizontal,
                    coordinatesProvider = { coordinates },
                    currentOffsetProvider = { latestConfig.touchOffsetPercent },
                    onPointerY = latestPointerY,
                    onOffsetChanged = { nextPct -> latestUpdate { it.withTouchGeometry(offsetPercent = nextPct) } }
                )
            } finally {
                if (!horizontal) latestPointerY(null)
                ownership.release(owner)
            }
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.trackTriggerAxisDragLoop(
    pointerId: androidx.compose.ui.input.pointer.PointerId,
    originRoot: Offset,
    startOffset: Int,
    span: Float,
    horizontal: Boolean,
    coordinatesProvider: () -> LayoutCoordinates?,
    currentOffsetProvider: () -> Int,
    onPointerY: (Float?) -> Unit,
    onOffsetChanged: (Int) -> Unit
) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val point = event.changes.firstOrNull { it.id == pointerId } ?: break
        if (!point.pressed) {
            point.consume()
            break
        }
        val currentRoot = coordinatesProvider()?.takeIf { it.isAttached }?.localToRoot(point.position) ?: break
        val delta = if (horizontal) currentRoot.x - originRoot.x else currentRoot.y - originRoot.y
        point.consume()
        if (!horizontal) onPointerY(currentRoot.y)
        val nextPct = draggedTriggerOffsetPercent(startOffset, delta, span)
        if (nextPct != currentOffsetProvider()) onOffsetChanged(nextPct)
    }
}

@Composable
private fun Modifier.suspensionBallDragGesture(
    spotKey: String,
    ballConfig: SuspensionBallConfig,
    spanX: Float,
    spanY: Float,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit
): Modifier {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestBall by rememberUpdatedState(ballConfig)
    val latestSpanX by rememberUpdatedState(spanX)
    val latestSpanY by rememberUpdatedState(spanY)
    val latestUpdate by rememberUpdatedState(onUpdateBall)
    val ownership = LocalPanelGestureOwnership.current
    val owner = remember { Any() }
    DisposableEffect(ownership, owner) { onDispose { ownership.release(owner) } }
    return onGloballyPositioned { coordinates = it }.pointerInput(spotKey, ownership) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val originRoot = coordinates?.takeIf { it.isAttached }?.localToRoot(down.position) ?: return@awaitEachGesture
            val startX = (latestBall.posXPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
            val startY = (latestBall.posYPercent.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0f, 1f)
            down.consume()
            ownership.acquire(owner)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val point = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!point.pressed) {
                        point.consume()
                        break
                    }
                    val currentRoot = coordinates?.takeIf { it.isAttached }?.localToRoot(point.position) ?: break
                    val delta = currentRoot - originRoot
                    point.consume()
                    val safeSpanX = (latestSpanX.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
                    val safeSpanY = (latestSpanY.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
                    val safeDx = delta.x.takeIf { it.isFinite() } ?: 0f
                    val safeDy = delta.y.takeIf { it.isFinite() } ?: 0f
                    val nextX = (startX + safeDx / safeSpanX).coerceIn(0f, 1f)
                    val nextY = (startY + safeDy / safeSpanY).coerceIn(0f, 1f)
                    latestUpdate { it.copy(posXPercent = nextX, posYPercent = nextY) }
                }
            } finally {
                ownership.release(owner)
            }
        }
    }
}
