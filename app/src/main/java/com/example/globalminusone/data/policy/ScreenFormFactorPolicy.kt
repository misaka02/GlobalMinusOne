package com.example.globalminusone.data.policy

import kotlin.math.roundToInt

const val TABLET_SMALLEST_WIDTH_DP = 600
const val WINDOW_MEDIUM_WIDTH_DP = 600
const val WINDOW_EXPANDED_WIDTH_DP = 840
const val WINDOW_MEDIUM_HEIGHT_DP = 480
const val WINDOW_EXPANDED_HEIGHT_DP = 900
const val LARGE_SCREEN_EDGE_TRIGGER_MAX_THICKNESS_DP = 36f
const val LARGE_SCREEN_EDGE_TRIGGER_NARROW_MAX_THICKNESS_DP = 18f

enum class WindowWidthSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

enum class WindowHeightSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

enum class ScreenFormFactor {
    PHONE,
    TABLET_OR_UNFOLDED
}

data class ScreenLayoutProfile(
    val widthDp: Float,
    val heightDp: Float,
    val smallestWidthDp: Float,
    val widthSizeClass: WindowWidthSizeClass,
    val heightSizeClass: WindowHeightSizeClass,
    val formFactor: ScreenFormFactor,
    val isLandscape: Boolean
) {
    val isLargeScreen: Boolean
        get() = formFactor == ScreenFormFactor.TABLET_OR_UNFOLDED

    val isTabletLandscape: Boolean
        get() = isLargeScreen && isLandscape
}

/** Pure form-factor and Material window size class policy shared across service & UI layers. */
object ScreenFormFactorPolicy {
    fun resolveWidthSizeClass(widthDp: Float): WindowWidthSizeClass = when {
        !widthDp.isFinite() || widthDp <= 0f -> WindowWidthSizeClass.COMPACT
        widthDp >= WINDOW_EXPANDED_WIDTH_DP -> WindowWidthSizeClass.EXPANDED
        widthDp >= WINDOW_MEDIUM_WIDTH_DP -> WindowWidthSizeClass.MEDIUM
        else -> WindowWidthSizeClass.COMPACT
    }

    fun resolveHeightSizeClass(heightDp: Float): WindowHeightSizeClass = when {
        !heightDp.isFinite() || heightDp <= 0f -> WindowHeightSizeClass.COMPACT
        heightDp >= WINDOW_EXPANDED_HEIGHT_DP -> WindowHeightSizeClass.EXPANDED
        heightDp >= WINDOW_MEDIUM_HEIGHT_DP -> WindowHeightSizeClass.MEDIUM
        else -> WindowHeightSizeClass.COMPACT
    }

    fun resolveFormFactor(smallestWidthDp: Float): ScreenFormFactor =
        if (smallestWidthDp.isFinite() && smallestWidthDp >= TABLET_SMALLEST_WIDTH_DP) {
            ScreenFormFactor.TABLET_OR_UNFOLDED
        } else {
            ScreenFormFactor.PHONE
        }

    fun isLargeScreen(smallestWidthDp: Float): Boolean =
        resolveFormFactor(smallestWidthDp) == ScreenFormFactor.TABLET_OR_UNFOLDED

    fun isPhoneLandscape(isLandscape: Boolean, smallestWidthDp: Float): Boolean =
        isLandscape && !isLargeScreen(smallestWidthDp)

    fun resolveFromDp(
        widthDp: Float,
        heightDp: Float,
        smallestWidthDp: Float = minOf(widthDp, heightDp)
    ): ScreenLayoutProfile {
        val safeW = if (widthDp.isFinite() && widthDp > 0f) widthDp else 0f
        val safeH = if (heightDp.isFinite() && heightDp > 0f) heightDp else 0f
        val fallbackSw = minOf(safeW, safeH)
        val safeSw = if (smallestWidthDp.isFinite() && smallestWidthDp > 0f) smallestWidthDp else fallbackSw
        return ScreenLayoutProfile(
            widthDp = safeW,
            heightDp = safeH,
            smallestWidthDp = safeSw,
            widthSizeClass = resolveWidthSizeClass(safeW),
            heightSizeClass = resolveHeightSizeClass(safeH),
            formFactor = resolveFormFactor(safeSw),
            isLandscape = safeW > safeH && safeW > 0f
        )
    }

    fun resolveFromPixels(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        smallestWidthDpOverride: Float? = null
    ): ScreenLayoutProfile {
        val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val wDp = widthPx.coerceAtLeast(0) / scale
        val hDp = heightPx.coerceAtLeast(0) / scale
        val swDp = smallestWidthDpOverride?.takeIf { it.isFinite() && it > 0f } ?: minOf(wDp, hDp)
        return resolveFromDp(wDp, hDp, swDp)
    }

    /** Guardrail for edge trigger thickness on large screens while leaving phone screens unchanged. */
    @Suppress("LongParameterList")
    fun resolveEdgeTriggerThicknessPx(
        axisLengthPx: Int,
        widthPercent: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        narrowEdgeWidth: Boolean = false
    ): Int {
        val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val minPx = (10f * scale).roundToInt().coerceAtLeast(1)
        val rawPx = (axisLengthPx * (widthPercent / 100f)).roundToInt().coerceAtLeast(minPx)
        val profile = resolveFromPixels(screenWidthPx, screenHeightPx, scale)
        if (!profile.isLargeScreen && profile.widthSizeClass == WindowWidthSizeClass.COMPACT) {
            return rawPx
        }
        val maxDp = if (narrowEdgeWidth) {
            LARGE_SCREEN_EDGE_TRIGGER_NARROW_MAX_THICKNESS_DP
        } else {
            LARGE_SCREEN_EDGE_TRIGGER_MAX_THICKNESS_DP
        }
        val maxPx = (maxDp * scale).roundToInt().coerceAtLeast(minPx)
        return rawPx.coerceAtMost(maxPx)
    }
}
