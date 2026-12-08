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
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.effectiveTriggerWidthPercent
import kotlin.math.roundToInt

/** Pixel geometry only. The service retains inset acquisition, gravity and window ownership. */
internal data class EdgeTriggerWindowLayout(val width: Int, val height: Int, val x: Int, val y: Int)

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
    return runCatching {
        windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
    }.getOrDefault(0)
}

internal fun shouldMonitorEdgeTriggerImeInsets(
    config: TriggerConfig,
    position: TriggerPosition
): Boolean = (config.triggerWay == TriggerWay.SIDE_PULLDOWN && SidePullTriggerPolicy.supports(position)) ||
    (config.avoidInputMethod &&
        (position == TriggerPosition.LEFT ||
            position == TriggerPosition.RIGHT ||
            position == TriggerPosition.BOTTOM))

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
    if (currentLp?.x != target.x || currentLp.y != target.y || currentLp.height != target.height) {
        view.post {
            if (view.isAttachedToWindow) {
                val (width, height) = host.getScreenSize()
                val latest = host.getTriggerLayoutParams(
                    position, width, height, host.triggerConfig, callbackInsets
                )
                runCatching { host.updateTriggerLayout(view, latest) }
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
    narrowEdgeWidth: Boolean = false
): EdgeTriggerWindowLayout {
    val availableVerticalHeight = (screenHeight - imeBottomPx).coerceAtLeast((72 * density).roundToInt())
    val widthPercent = effectiveTriggerWidthPercent(config.touchWidthPercent, narrowEdgeWidth)
    return when (position) {
        TriggerPosition.LEFT, TriggerPosition.RIGHT -> {
            val widthPx = ScreenFormFactorPolicy.resolveEdgeTriggerThicknessPx(
                screenWidth, widthPercent, screenWidth, screenHeight, density, narrowEdgeWidth
            )
            val heightPx = (screenHeight * (config.touchHeightPercent.coerceIn(5, 100) / 100f)).roundToInt()
                .coerceAtLeast((36 * density).roundToInt())
                .coerceAtMost(availableVerticalHeight)
            val baseY = ((screenHeight - heightPx) * (config.touchOffsetPercent.coerceIn(0, 100) / 100f)).roundToInt()
            val yPos = if (imeBottomPx > 0) baseY.coerceAtMost((availableVerticalHeight - heightPx).coerceAtLeast(0)) else baseY
            val xPos = SidePullTriggerPolicy.resolveTriggerBarLeftX(
                position = position,
                screenWidth = screenWidth,
                barWidthPx = widthPx,
                sidePull = config.triggerWay == TriggerWay.SIDE_PULLDOWN,
                leftInsetPx = systemGestureInsets.first,
                rightInsetPx = systemGestureInsets.second,
                customOffsetDp = config.sidePullHorizontalOffsetDp,
                density = density
            )
            EdgeTriggerWindowLayout(widthPx, heightPx, xPos, yPos)
        }
        TriggerPosition.TOP, TriggerPosition.BOTTOM -> {
            val widthPx = (screenWidth * (config.touchHeightPercent.coerceIn(5, 100) / 100f)).roundToInt()
                .coerceAtLeast((36 * density).roundToInt())
            val heightPx = ScreenFormFactorPolicy.resolveEdgeTriggerThicknessPx(
                screenHeight, widthPercent, screenWidth, screenHeight, density, narrowEdgeWidth
            )
            val xPos = ((screenWidth - widthPx) * (config.touchOffsetPercent.coerceIn(0, 100) / 100f)).roundToInt()
            val yPos = if (position == TriggerPosition.BOTTOM && imeBottomPx > 0) {
                imeBottomPx.coerceAtMost((screenHeight - heightPx).coerceAtLeast(0))
            } else {
                0
            }
            EdgeTriggerWindowLayout(widthPx, heightPx, xPos, yPos)
        }
        TriggerPosition.BOTH -> {
            throw IllegalArgumentException("BOTH is handled as separate LEFT and RIGHT triggers")
        }
    }
}

@Suppress("LongParameterList")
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
    val systemGestureInsets = if (sidePull) runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = windowManager.currentWindowMetrics.windowInsets
                .getInsets(WindowInsets.Type.systemGestures())
            insets.left to insets.right
        } else {
            val insets = panelAttachedView?.let { ViewCompat.getRootWindowInsets(it) }
                ?.getInsets(WindowInsetsCompat.Type.systemGestures())
            (insets?.left ?: 0) to (insets?.right ?: 0)
        }
    }.getOrDefault(0 to 0) else (0 to 0)
    val imeBottomPx = resolveEffectiveImeBottomPx(
        config.avoidInputMethod,
        callbackInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0,
        queryWindowMetricsImeBottomPx(windowManager)
    )
    val layout = calculateEdgeTriggerWindowLayout(
        position, screenWidth, screenHeight, density, config, systemGestureInsets, imeBottomPx, narrowEdgeWidth
    )
    val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    return WindowManager.LayoutParams(
        layout.width, layout.height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = when (position) {
            TriggerPosition.LEFT, TriggerPosition.RIGHT -> Gravity.LEFT or Gravity.TOP
            TriggerPosition.TOP -> Gravity.START or Gravity.TOP
            TriggerPosition.BOTTOM -> Gravity.START or Gravity.BOTTOM
            TriggerPosition.BOTH -> throw IllegalArgumentException("BOTH is handled as separate LEFT and RIGHT triggers")
        }
        x = layout.x
        y = layout.y
    }
}
