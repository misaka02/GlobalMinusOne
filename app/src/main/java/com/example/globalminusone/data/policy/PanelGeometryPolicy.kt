package com.example.globalminusone.data.policy

import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.PANEL_EDGE_MARGIN_PERCENT_MAX
import com.example.globalminusone.data.PANEL_EDGE_MARGIN_PERCENT_MIN
import com.example.globalminusone.data.PANEL_HEIGHT_PERCENT_MAX
import com.example.globalminusone.data.PANEL_HEIGHT_PERCENT_MIN
import com.example.globalminusone.data.PANEL_HORIZONTAL_OFFSET_PERCENT_MAX
import com.example.globalminusone.data.PANEL_HORIZONTAL_OFFSET_PERCENT_MIN
import com.example.globalminusone.data.PANEL_VERTICAL_POSITION_PERCENT_MAX
import com.example.globalminusone.data.PANEL_VERTICAL_POSITION_PERCENT_MIN
import com.example.globalminusone.data.PANEL_WIDTH_PERCENT_MAX
import com.example.globalminusone.data.PANEL_WIDTH_PERCENT_MIN
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ThemeConfig
import kotlin.math.abs
import kotlin.math.roundToInt

data class PanelBounds(val x: Float, val y: Float, val width: Float, val height: Float)

data class PanelGeometryInput(
    val screenWidth: Float,
    val screenHeight: Float,
    val theme: ThemeConfig,
    val anchor: PanelAnchor,
    val density: Float = 0f,
    val smallestWidthDp: Float = 0f,
    val isLandscape: Boolean = screenWidth > screenHeight && screenWidth > 0f,
    val isLargeScreen: Boolean = false
)

const val DEFAULT_PANEL_WIDTH_PERCENT = 70
const val TABLET_DEFAULT_MAX_PANEL_WIDTH_DP = 520f
const val EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP = 560f
const val BOTTOM_DEFAULT_WIDTH_PERCENT = 96
const val BOTTOM_DEFAULT_HEIGHT_PERCENT = 54
const val BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP = 680f
const val PHONE_LANDSCAPE_SIDE_MIN_WIDTH_DP = 340f
const val PHONE_LANDSCAPE_SIDE_MAX_WIDTH_DP = 440f
const val PHONE_LANDSCAPE_SIDE_MIN_HEIGHT_PERCENT = 92
const val PHONE_LANDSCAPE_BOTTOM_MAX_WIDTH_DP = 560f
const val PHONE_LANDSCAPE_BOTTOM_MIN_HEIGHT_PERCENT = 72
const val PHONE_LANDSCAPE_BOTTOM_MAX_HEIGHT_PERCENT = 85

fun ThemeConfig.normalizedPanelGeometry() = copy(
    panelWidthPercent = panelWidthPercent.coerceIn(PANEL_WIDTH_PERCENT_MIN, PANEL_WIDTH_PERCENT_MAX),
    panelHeightPercent = panelHeightPercent.coerceIn(PANEL_HEIGHT_PERCENT_MIN, PANEL_HEIGHT_PERCENT_MAX),
    panelHorizontalOffsetPercent = panelHorizontalOffsetPercent.coerceIn(
        PANEL_HORIZONTAL_OFFSET_PERCENT_MIN,
        PANEL_HORIZONTAL_OFFSET_PERCENT_MAX
    ),
    panelVerticalPositionPercent = panelVerticalPositionPercent.coerceIn(
        PANEL_VERTICAL_POSITION_PERCENT_MIN,
        PANEL_VERTICAL_POSITION_PERCENT_MAX
    ),
    edgeMarginPercent = edgeMarginPercent.coerceIn(PANEL_EDGE_MARGIN_PERCENT_MIN, PANEL_EDGE_MARGIN_PERCENT_MAX),
    cardSpacingDp = cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP),
    landscapeGeometryOverride = landscapeGeometryOverride?.normalized()
)

@Suppress("UNUSED_PARAMETER")
fun resolveEffectiveGeometryTheme(
    theme: ThemeConfig,
    isLandscape: Boolean,
    isLargeScreen: Boolean
): ThemeConfig {
    val override = theme.landscapeGeometryOverride
    return if (isLandscape && override != null) override.applyTo(theme) else theme
}

/**
 * Returns the visual max-width cap (in dp) applied on medium/expanded windows unless
 * [ignoreLargeScreenWidthCap] is enabled explicitly (or unlocked by dragging past the cap).
 */
fun resolveDefaultLargeScreenPanelWidthCapDp(
    screenWidthDp: Float,
    screenHeightDp: Float,
    smallestWidthDp: Float,
    panelWidthPercent: Int,
    ignoreLargeScreenWidthCap: Boolean = false
): Float? {
    if (ignoreLargeScreenWidthCap) return null
    val profile = ScreenFormFactorPolicy.resolveFromDp(screenWidthDp, screenHeightDp, smallestWidthDp)
    if (profile.widthSizeClass == WindowWidthSizeClass.COMPACT) return null
    val capDp = if (profile.widthSizeClass == WindowWidthSizeClass.EXPANDED) {
        EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP
    } else {
        TABLET_DEFAULT_MAX_PANEL_WIDTH_DP
    }
    val pct = panelWidthPercent.coerceIn(30, 100)
    return capDp.takeIf { profile.widthDp * pct / 100f > capDp }
}

private fun resolveSideWidthPx(
    safeW: Float,
    safeH: Float,
    t: ThemeConfig,
    density: Float,
    swDp: Float,
    phoneLandscapeAdaptive: Boolean
): Float {
    val rawWidth = safeW * t.panelWidthPercent / 100f
    if (!density.isFinite() || density <= 0f || safeW <= 0f) return rawWidth
    if (phoneLandscapeAdaptive) {
        val portraitRef = minOf(safeW, safeH)
        return (portraitRef * t.panelWidthPercent / 100f)
            .coerceIn(PHONE_LANDSCAPE_SIDE_MIN_WIDTH_DP * density, PHONE_LANDSCAPE_SIDE_MAX_WIDTH_DP * density)
            .coerceAtMost(safeW)
    }
    val capDp = resolveDefaultLargeScreenPanelWidthCapDp(
        screenWidthDp = safeW / density,
        screenHeightDp = safeH / density,
        smallestWidthDp = swDp,
        panelWidthPercent = t.panelWidthPercent,
        ignoreLargeScreenWidthCap = t.ignoreLargeScreenWidthCap
    )
    return if (capDp != null) rawWidth.coerceAtMost(capDp * density).coerceIn(0f, safeW) else rawWidth
}

private fun resolveBottomWidthPx(
    safeW: Float,
    t: ThemeConfig,
    density: Float,
    largeScreen: Boolean,
    hasExplicitLandscapeOverride: Boolean,
    phoneLandscapeAdaptive: Boolean
): Float {
    val widthPct = if (!hasExplicitLandscapeOverride && t.panelWidthPercent == DEFAULT_PANEL_WIDTH_PERCENT) {
        BOTTOM_DEFAULT_WIDTH_PERCENT
    } else {
        t.panelWidthPercent
    }
    val rawW = safeW * widthPct / 100f
    if (!density.isFinite() || density <= 0f || safeW <= 0f) return rawW
    val maxDp = when {
        largeScreen && !t.ignoreLargeScreenWidthCap -> BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP
        phoneLandscapeAdaptive -> PHONE_LANDSCAPE_BOTTOM_MAX_WIDTH_DP
        else -> return rawW
    }
    return rawW.coerceAtMost(maxDp * density).coerceIn(0f, safeW)
}

private fun resolveBottomBounds(
    safeW: Float,
    safeH: Float,
    t: ThemeConfig,
    density: Float,
    largeScreen: Boolean,
    hasExplicitLandscapeOverride: Boolean,
    phoneLandscapeAdaptive: Boolean
): PanelBounds {
    val baseHeightPct = if (!hasExplicitLandscapeOverride && t.panelHeightPercent == 100) {
        BOTTOM_DEFAULT_HEIGHT_PERCENT
    } else {
        t.panelHeightPercent.coerceIn(30, 95)
    }
    val heightPct = if (phoneLandscapeAdaptive) {
        baseHeightPct.coerceIn(PHONE_LANDSCAPE_BOTTOM_MIN_HEIGHT_PERCENT, PHONE_LANDSCAPE_BOTTOM_MAX_HEIGHT_PERCENT)
    } else {
        baseHeightPct
    }
    val width = resolveBottomWidthPx(safeW, t, density, largeScreen, hasExplicitLandscapeOverride, phoneLandscapeAdaptive)
    val height = safeH * heightPct / 100f
    val gapX = (safeW - width).coerceAtLeast(0f)
    val gapY = (safeH - height).coerceAtLeast(0f)
    val x = if (t.panelHorizontalOffsetPercent == 0) {
        gapX / 2f
    } else {
        (((t.panelHorizontalOffsetPercent - 1) / 99f) * gapX).coerceIn(0f, gapX)
    }
    val y = if (t.panelVerticalPositionPercent == 50 && !hasExplicitLandscapeOverride) {
        gapY
    } else {
        (gapY * t.panelVerticalPositionPercent / 100f).coerceIn(0f, gapY)
    }
    return PanelBounds(x, y, width, height)
}

private fun finitePositiveOrZero(value: Float): Float = if (value.isFinite() && value > 0f) value else 0f

fun resolvePanelAnchorBounds(input: PanelGeometryInput): PanelBounds {
    val safeW = finitePositiveOrZero(input.screenWidth)
    val safeH = finitePositiveOrZero(input.screenHeight)
    val density = finitePositiveOrZero(input.density)
    val swDp = finitePositiveOrZero(input.smallestWidthDp).takeIf { it > 0f }
        ?: if (density > 0f) minOf(safeW, safeH) / density else 0f
    val largeScreen = input.isLargeScreen || (swDp > 0f && ScreenFormFactorPolicy.isLargeScreen(swDp))
    val hasExplicitOverride = input.isLandscape && input.theme.landscapeGeometryOverride != null
    val t = resolveEffectiveGeometryTheme(input.theme, input.isLandscape, largeScreen).normalizedPanelGeometry()
    val phoneLandscapeAdaptive = input.isLandscape && !largeScreen && !hasExplicitOverride && t.adaptLandscapeGeometry
    if (input.anchor == PanelAnchor.BOTTOM) {
        return resolveBottomBounds(safeW, safeH, t, density, largeScreen, hasExplicitOverride, phoneLandscapeAdaptive)
    }
    val width = resolveSideWidthPx(safeW, safeH, t, density, swDp, phoneLandscapeAdaptive)
    val heightPct = if (phoneLandscapeAdaptive) {
        maxOf(t.panelHeightPercent, PHONE_LANDSCAPE_SIDE_MIN_HEIGHT_PERCENT)
    } else {
        t.panelHeightPercent
    }
    val height = safeH * heightPct / 100f
    val gapX = (safeW - width).coerceAtLeast(0f)
    val gapY = (safeH - height).coerceAtLeast(0f)
    val horiz = gapX * t.panelHorizontalOffsetPercent / 100f
    val x = (if (input.anchor == PanelAnchor.RIGHT) safeW - width - horiz else horiz).coerceIn(0f, gapX)
    val y = (gapY * t.panelVerticalPositionPercent / 100f).coerceIn(0f, gapY)
    return PanelBounds(x, y, width, height)
}

fun panelBounds(
    screenWidth: Float,
    screenHeight: Float,
    theme: ThemeConfig,
    right: Boolean,
    density: Float = 0f,
    smallestWidthDp: Float = 0f
): PanelBounds {
    val safeW = finitePositiveOrZero(screenWidth)
    val safeH = finitePositiveOrZero(screenHeight)
    val t = theme.normalizedPanelGeometry()
    val swDp = finitePositiveOrZero(smallestWidthDp).takeIf { it > 0f }
        ?: if (density > 0f) minOf(safeW, safeH) / density else 0f
    val width = resolveSideWidthPx(safeW, safeH, t, density, swDp, phoneLandscapeAdaptive = false)
    val height = safeH * t.panelHeightPercent / 100f
    val gapX = (safeW - width).coerceAtLeast(0f)
    val gapY = (safeH - height).coerceAtLeast(0f)
    val horizontal = gapX * t.panelHorizontalOffsetPercent / 100f
    val x = (if (right) safeW - width - horizontal else horizontal).coerceIn(0f, gapX)
    val y = (gapY * t.panelVerticalPositionPercent / 100f).coerceIn(0f, gapY)
    return PanelBounds(x, y, width, height)
}

fun movedPanelThemeForAnchor(
    theme: ThemeConfig,
    screenWidth: Float,
    screenHeight: Float,
    anchor: PanelAnchor,
    dx: Float,
    dy: Float,
    density: Float = 0f,
    smallestWidthDp: Float = 0f,
    isLandscape: Boolean = screenWidth > screenHeight && screenWidth > 0f,
    isLargeScreen: Boolean = false
): ThemeConfig {
    val validScreen = screenWidth.isFinite() && screenHeight.isFinite() && screenWidth > 0f && screenHeight > 0f
    if (!validScreen || !dx.isFinite() || !dy.isFinite()) return theme.normalizedPanelGeometry()
    val b = resolvePanelAnchorBounds(
        PanelGeometryInput(screenWidth, screenHeight, theme, anchor, density, smallestWidthDp, isLandscape, isLargeScreen)
    )
    val gapX = (screenWidth - b.width).coerceAtLeast(0f)
    val gapY = (screenHeight - b.height).coerceAtLeast(0f)
    val x = (b.x + dx).coerceIn(0f, gapX)
    val y = (b.y + dy).coerceIn(0f, gapY)
    val horiz = resolveHorizontalPercentForAnchor(x, gapX, anchor)
    val vert = resolveVerticalPercentForAnchor(y, gapY, anchor)
    return theme.copy(panelHorizontalOffsetPercent = horiz, panelVerticalPositionPercent = vert).normalizedPanelGeometry()
}

fun themeForPanelAnchorBounds(
    base: ThemeConfig,
    bounds: PanelBounds,
    width: Float,
    height: Float,
    anchor: PanelAnchor
): ThemeConfig {
    if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return base.normalizedPanelGeometry()
    val safeBounds = clampPanelBoundsToViewport(bounds, width, height)
    val widthPercent = (safeBounds.width / width * 100f).roundToInt().coerceIn(PANEL_WIDTH_PERCENT_MIN, PANEL_WIDTH_PERCENT_MAX)
    val heightPercent = (safeBounds.height / height * 100f).roundToInt().coerceIn(PANEL_HEIGHT_PERCENT_MIN, PANEL_HEIGHT_PERCENT_MAX)
    val gapX = (width - safeBounds.width).coerceAtLeast(0f)
    val gapY = (height - safeBounds.height).coerceAtLeast(0f)
    val x = safeBounds.x.coerceIn(0f, gapX)
    val y = safeBounds.y.coerceIn(0f, gapY)
    return base.copy(
        panelWidthPercent = widthPercent,
        panelHeightPercent = heightPercent,
        panelHorizontalOffsetPercent = resolveHorizontalPercentForAnchor(x, gapX, anchor),
        panelVerticalPositionPercent = resolveVerticalPercentForAnchor(y, gapY, anchor)
    ).normalizedPanelGeometry()
}

private fun resolveHorizontalPercentForAnchor(x: Float, gapX: Float, anchor: PanelAnchor): Int = when (anchor) {
    PanelAnchor.BOTTOM -> if (gapX < 1f || abs(x - gapX / 2f) < 6f) 0 else ((x / gapX) * 99f + 1f).roundToInt().coerceIn(1, 100)
    PanelAnchor.RIGHT -> if (gapX < 1f) 0 else (((gapX - x) / gapX) * 100f).roundToInt()
    PanelAnchor.LEFT -> if (gapX < 1f) 0 else ((x / gapX) * 100f).roundToInt()
}

private fun resolveVerticalPercentForAnchor(y: Float, gapY: Float, anchor: PanelAnchor): Int = when (anchor) {
    PanelAnchor.BOTTOM -> if (gapY < 1f || y >= gapY - 2f) {
        100
    } else {
        ((y / gapY) * 100f).roundToInt().let { if (it == 50) 49 else it }.coerceIn(0, 100)
    }
    PanelAnchor.LEFT, PanelAnchor.RIGHT -> if (gapY < 1f) 50 else ((y / gapY) * 100f).roundToInt()
}

fun clampPanelBoundsToViewport(bounds: PanelBounds, screenWidth: Float, screenHeight: Float): PanelBounds {
    val safeW = if (screenWidth.isFinite() && screenWidth > 0f) screenWidth else 0f
    val safeH = if (screenHeight.isFinite() && screenHeight > 0f) screenHeight else 0f
    val w = (if (bounds.width.isFinite()) bounds.width else 0f).coerceIn(0f, safeW)
    val h = (if (bounds.height.isFinite()) bounds.height else 0f).coerceIn(0f, safeH)
    val maxX = (safeW - w).coerceAtLeast(0f)
    val maxY = (safeH - h).coerceAtLeast(0f)
    val x = (if (bounds.x.isFinite()) bounds.x else 0f).coerceIn(0f, maxX)
    val y = (if (bounds.y.isFinite()) bounds.y else 0f).coerceIn(0f, maxY)
    return PanelBounds(x, y, w, h)
}
