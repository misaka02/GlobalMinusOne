package com.example.globalminusone.service.overlay

import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.effectiveTriggerWidthPercent
import kotlin.math.roundToInt

/** Pixel geometry only. The service retains inset acquisition, gravity and window ownership. */
internal data class EdgeTriggerWindowLayout(val width: Int, val height: Int, val x: Int, val y: Int)

internal data class TriggerSafeAreaInsets(
    val cutoutLeftPx: Int = 0,
    val cutoutTopPx: Int = 0,
    val cutoutRightPx: Int = 0,
    val cutoutBottomPx: Int = 0,
    val mandatoryBottomGesturePx: Int = 0,
    val isLandscape: Boolean = false
)

private const val HOME_BAR_BAND_START_FRACTION = 0.32f
private const val HOME_BAR_BAND_END_FRACTION = 0.68f
private const val BOTTOM_HOME_AVOID_MAX_DP = 24f

internal fun resolveEffectiveImeBottomPx(
    avoidInputMethod: Boolean,
    callbackImeBottomPx: Int,
    windowMetricsImeBottomPx: Int
): Int {
    if (!avoidInputMethod) return 0
    return maxOf(callbackImeBottomPx.coerceAtLeast(0), windowMetricsImeBottomPx.coerceAtLeast(0))
}

internal fun queryWindowMetricsImeBottomPx(windowManager: WindowManager?): Int {
    if (windowManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
    val result = runCatching {
        windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
    }
    val failure = result.exceptionOrNull()
    if (failure is Error) throw failure
    return result.getOrDefault(0)
}

internal fun queryTriggerSafeAreaInsets(
    windowManager: WindowManager?,
    panelAttachedView: View?,
    screenWidth: Int,
    screenHeight: Int
): TriggerSafeAreaInsets {
    val isLandscape = screenWidth > screenHeight && screenWidth > 0
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
        val result = runCatching {
            val wi = windowManager.currentWindowMetrics.windowInsets
            val cutout = wi.getInsets(WindowInsets.Type.displayCutout())
            val mandatoryBottom = wi.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom
            TriggerSafeAreaInsets(cutout.left, cutout.top, cutout.right, cutout.bottom, mandatoryBottom, isLandscape)
        }
        val failure = result.exceptionOrNull()
        if (failure is Error) throw failure
        return result.getOrDefault(TriggerSafeAreaInsets(isLandscape = isLandscape))
    }
    val compat = panelAttachedView?.let {
        val r = runCatching { ViewCompat.getRootWindowInsets(it) }
        if (r.exceptionOrNull() is Error) throw r.exceptionOrNull() as Error
        r.getOrNull()
    }
    val cutout = compat?.displayCutout
    val mandatoryBottom = compat?.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())?.bottom ?: 0
    return TriggerSafeAreaInsets(
        cutoutLeftPx = cutout?.safeInsetLeft ?: 0,
        cutoutTopPx = cutout?.safeInsetTop ?: 0,
        cutoutRightPx = cutout?.safeInsetRight ?: 0,
        cutoutBottomPx = cutout?.safeInsetBottom ?: 0,
        mandatoryBottomGesturePx = mandatoryBottom,
        isLandscape = isLandscape
    )
}

internal fun shouldMonitorEdgeTriggerImeInsets(
    config: TriggerConfig,
    position: TriggerPosition
): Boolean = (config.triggerWay == TriggerWay.SIDE_PULLDOWN && SidePullTriggerPolicy.supports(position)) ||
    (config.avoidInputMethod &&
        (position == TriggerPosition.LEFT ||
            position == TriggerPosition.RIGHT ||
            position == TriggerPosition.BOTTOM))

internal fun applyEdgeTriggerGestureExclusion(view: EdgeTriggerView, host: EdgeTriggerHost, enabled: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    val allow = shouldApplyEdgeGestureExclusion(
        enabled = enabled,
        isVisible = view.visibility == View.VISIBLE,
        triggerWay = host.triggerConfig.triggerWay,
        position = view.position
    )
    val exclusion = triggerEdgeExclusions(
        view.width, view.height, view.resources.displayMetrics.density, allow,
        view.position == TriggerPosition.LEFT || view.position == TriggerPosition.RIGHT
    ).map { android.graphics.Rect(it.left, it.top, it.right, it.bottom) }
    ViewCompat.setSystemGestureExclusionRects(view, exclusion)
}

internal fun shouldRefreshEdgeTriggerWindowLayout(
    current: EdgeTriggerWindowLayout?,
    target: EdgeTriggerWindowLayout
): Boolean = current == null ||
    current.width != target.width ||
    current.height != target.height ||
    current.x != target.x ||
    current.y != target.y

internal fun resolveEdgeTriggerWindowGravity(position: TriggerPosition): Int = when (position) {
    TriggerPosition.LEFT, TriggerPosition.RIGHT -> Gravity.LEFT or Gravity.TOP
    TriggerPosition.TOP -> Gravity.LEFT or Gravity.TOP
    TriggerPosition.BOTTOM -> Gravity.LEFT or Gravity.BOTTOM
    TriggerPosition.BOTH -> throw IllegalArgumentException("BOTH is handled as separate LEFT and RIGHT triggers")
}

internal fun refreshEdgeTriggerImeLayout(
    view: EdgeTriggerView,
    host: EdgeTriggerHost,
    callbackInsets: WindowInsetsCompat? = null
) {
    val config = host.triggerConfig
    val position = view.position
    if (!shouldMonitorEdgeTriggerImeInsets(config, position)) return
    val (screenWidth, screenHeight) = host.getScreenSize()
    val target = host.getTriggerLayoutParams(position, screenWidth, screenHeight, config, callbackInsets)
    val currentLp = view.layoutParams as? WindowManager.LayoutParams
    val currentLayout = currentLp?.let { EdgeTriggerWindowLayout(it.width, it.height, it.x, it.y) }
    val targetLayout = EdgeTriggerWindowLayout(target.width, target.height, target.x, target.y)
    if (shouldRefreshEdgeTriggerWindowLayout(currentLayout, targetLayout)) {
        view.scheduleImeLayoutRefresh {
            if (!view.isAttachedToWindow) return@scheduleImeLayoutRefresh
            val (width, height) = host.getScreenSize()
            val liveInsets = ViewCompat.getRootWindowInsets(view)
                ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) null else callbackInsets
            val latest = host.getTriggerLayoutParams(
                position, width, height, host.triggerConfig, liveInsets
            )
            val failure = runCatching { host.updateTriggerLayout(view, latest) }.exceptionOrNull()
            if (failure is Error) throw failure
            if (failure != null && failure !is IllegalArgumentException) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "TRIGGER_IME_LAYOUT_FAIL",
                    "position=$position ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
                )
            }
        }
    }
}

internal fun calculateEdgeTriggerWindowLayout(
    position: TriggerPosition,
    screenWidth: Int,
    screenHeight: Int,
    density: Float,
    config: TriggerConfig,
    systemGestureInsets: Pair<Int, Int>,
    imeBottomPx: Int,
    narrowEdgeWidth: Boolean = false,
    safeAreaInsets: TriggerSafeAreaInsets = TriggerSafeAreaInsets()
): EdgeTriggerWindowLayout {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeScreenW = screenWidth.coerceAtLeast(0)
    val safeScreenH = screenHeight.coerceAtLeast(0)
    val safeImeBottomPx = imeBottomPx.coerceAtLeast(0)
    val availableVerticalHeight = (safeScreenH - safeImeBottomPx).coerceAtLeast((72 * safeDensity).roundToInt())
    val widthPercent = effectiveTriggerWidthPercent(config.touchWidthPercent, narrowEdgeWidth)
    return when (position) {
        TriggerPosition.LEFT, TriggerPosition.RIGHT -> {
            val widthPx = ScreenFormFactorPolicy.resolveEdgeTriggerThicknessPx(
                safeScreenW, widthPercent, safeScreenW, safeScreenH, safeDensity, narrowEdgeWidth
            )
            val heightPx = (safeScreenH * (config.touchHeightPercent.coerceIn(5, 100) / 100f)).roundToInt()
                .coerceAtLeast((36 * safeDensity).roundToInt())
                .coerceAtMost(availableVerticalHeight)
            val baseY = ((safeScreenH - heightPx).coerceAtLeast(0) * (config.touchOffsetPercent.coerceIn(0, 100) / 100f)).roundToInt()
            val yPos = if (safeImeBottomPx > 0) baseY.coerceAtMost((availableVerticalHeight - heightPx).coerceAtLeast(0)) else baseY
            val baseX = SidePullTriggerPolicy.resolveTriggerBarLeftX(
                position = position,
                screenWidth = safeScreenW,
                barWidthPx = widthPx,
                sidePull = config.triggerWay == TriggerWay.SIDE_PULLDOWN,
                leftInsetPx = systemGestureInsets.first,
                rightInsetPx = systemGestureInsets.second,
                customOffsetDp = config.sidePullHorizontalOffsetDp,
                density = safeDensity
            )
            val maxX = (safeScreenW - widthPx).coerceAtLeast(0)
            val xPos = when {
                !safeAreaInsets.isLandscape -> baseX
                position == TriggerPosition.LEFT && safeAreaInsets.cutoutLeftPx > 0 ->
                    maxOf(baseX, safeAreaInsets.cutoutLeftPx).coerceAtMost(maxX)
                position == TriggerPosition.RIGHT && safeAreaInsets.cutoutRightPx > 0 ->
                    minOf(baseX, (maxX - safeAreaInsets.cutoutRightPx).coerceAtLeast(0))
                else -> baseX
            }
            EdgeTriggerWindowLayout(widthPx, heightPx, xPos, yPos)
        }
        TriggerPosition.TOP, TriggerPosition.BOTTOM -> {
            val widthPx = (safeScreenW * (config.touchHeightPercent.coerceIn(5, 100) / 100f)).roundToInt()
                .coerceAtLeast((36 * safeDensity).roundToInt())
            val heightPx = ScreenFormFactorPolicy.resolveEdgeTriggerThicknessPx(
                safeScreenH, widthPercent, safeScreenW, safeScreenH, safeDensity, narrowEdgeWidth
            )
            val xPos = ((safeScreenW - widthPx).coerceAtLeast(0) * (config.touchOffsetPercent.coerceIn(0, 100) / 100f)).roundToInt()
            val yPos = resolveBottomOrTopY(
                position = position,
                screenWidth = safeScreenW,
                screenHeight = safeScreenH,
                xPos = xPos,
                widthPx = widthPx,
                heightPx = heightPx,
                density = safeDensity,
                imeBottomPx = safeImeBottomPx,
                safeAreaInsets = safeAreaInsets
            )
            EdgeTriggerWindowLayout(widthPx, heightPx, xPos, yPos)
        }
        TriggerPosition.BOTH -> {
            throw IllegalArgumentException("BOTH is handled as separate LEFT and RIGHT triggers")
        }
    }
}

private fun resolveBottomOrTopY(
    position: TriggerPosition,
    screenWidth: Int,
    screenHeight: Int,
    xPos: Int,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    imeBottomPx: Int,
    safeAreaInsets: TriggerSafeAreaInsets
): Int {
    if (position != TriggerPosition.BOTTOM) return 0
    val maxY = (screenHeight - heightPx).coerceAtLeast(0)
    if (imeBottomPx > 0) return imeBottomPx.coerceAtMost(maxY)
    val mandatory = safeAreaInsets.mandatoryBottomGesturePx
    if (mandatory <= 0 || screenWidth <= 0) return 0
    val bandStart = screenWidth * HOME_BAR_BAND_START_FRACTION
    val bandEnd = screenWidth * HOME_BAR_BAND_END_FRACTION
    val overlapsCenterHome = xPos < bandEnd && (xPos + widthPx) > bandStart
    if (!overlapsCenterHome) return 0
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val maxLift = (BOTTOM_HOME_AVOID_MAX_DP * safeDensity).roundToInt()
    return minOf(mandatory, maxLift).coerceIn(0, maxY)
}

internal fun buildEdgeTriggerWindowLayoutParams(
    position: TriggerPosition,
    screenWidth: Int,
    screenHeight: Int,
    density: Float,
    config: TriggerConfig,
    windowManager: WindowManager,
    panelAttachedView: View?,
    callbackInsets: WindowInsetsCompat?,
    narrowEdgeWidth: Boolean
): WindowManager.LayoutParams {
    val sidePull = config.triggerWay == TriggerWay.SIDE_PULLDOWN
    val systemGestureInsets = if (sidePull) {
        val result = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val insets = windowManager.currentWindowMetrics.windowInsets
                    .getInsets(WindowInsets.Type.systemGestures())
                insets.left to insets.right
            } else {
                val insets = panelAttachedView?.let { ViewCompat.getRootWindowInsets(it) }
                    ?.getInsets(WindowInsetsCompat.Type.systemGestures())
                (insets?.left ?: 0) to (insets?.right ?: 0)
            }
        }
        val failure = result.exceptionOrNull()
        if (failure is Error) throw failure
        result.getOrDefault(0 to 0)
    } else (0 to 0)
    val imeBottomPx = resolveEffectiveImeBottomPx(
        config.avoidInputMethod,
        callbackInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0,
        queryWindowMetricsImeBottomPx(windowManager)
    )
    val safeAreaInsets = queryTriggerSafeAreaInsets(windowManager, panelAttachedView, screenWidth, screenHeight)
    val layout = calculateEdgeTriggerWindowLayout(
        position, screenWidth, screenHeight, density, config, systemGestureInsets, imeBottomPx, narrowEdgeWidth, safeAreaInsets
    )
    val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    return WindowManager.LayoutParams(
        layout.width, layout.height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        gravity = resolveEdgeTriggerWindowGravity(position)
        x = layout.x
        y = layout.y
    }
}
