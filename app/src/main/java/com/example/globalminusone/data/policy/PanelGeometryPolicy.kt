package com.example.globalminusone.data.policy

import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.ThemeConfig

data class PanelBounds(val x: Float, val y: Float, val width: Float, val height: Float)

const val DEFAULT_PANEL_WIDTH_PERCENT = 70
const val TABLET_DEFAULT_MAX_PANEL_WIDTH_DP = 520f
const val EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP = 560f

fun ThemeConfig.normalizedPanelGeometry() = copy(
    panelWidthPercent = panelWidthPercent.coerceIn(30, 100),
    panelHeightPercent = panelHeightPercent.coerceIn(30, 100),
    panelHorizontalOffsetPercent = panelHorizontalOffsetPercent.coerceIn(0, 100),
    panelVerticalPositionPercent = panelVerticalPositionPercent.coerceIn(0, 100),
    cardSpacingDp = cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP)
)

/**
 * Returns the visual max-width cap (in dp) applied on medium/expanded windows when the user still
 * keeps the default 70% width; explicit user percentages are always honored without capping.
 */
fun resolveDefaultLargeScreenPanelWidthCapDp(
    screenWidthDp: Float,
    screenHeightDp: Float,
    smallestWidthDp: Float,
    panelWidthPercent: Int
): Float? {
    if (panelWidthPercent != DEFAULT_PANEL_WIDTH_PERCENT) return null
    val profile = ScreenFormFactorPolicy.resolveFromDp(screenWidthDp, screenHeightDp, smallestWidthDp)
    if (profile.widthSizeClass == WindowWidthSizeClass.COMPACT) return null
    val capDp = if (profile.widthSizeClass == WindowWidthSizeClass.EXPANDED) {
        EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP
    } else {
        TABLET_DEFAULT_MAX_PANEL_WIDTH_DP
    }
    return capDp.takeIf { profile.widthDp * DEFAULT_PANEL_WIDTH_PERCENT / 100f > capDp }
}

@Suppress("LongParameterList")
fun panelBounds(
    screenWidth: Float,
    screenHeight: Float,
    theme: ThemeConfig,
    right: Boolean,
    density: Float = 0f,
    smallestWidthDp: Float = 0f
): PanelBounds {
    val safeW = if (screenWidth.isFinite() && screenWidth > 0f) screenWidth else 0f
    val safeH = if (screenHeight.isFinite() && screenHeight > 0f) screenHeight else 0f
    val t = theme.normalizedPanelGeometry()
    val rawWidth = safeW * t.panelWidthPercent / 100f
    val width = if (density.isFinite() && density > 0f && safeW > 0f) {
        val swDp = if (smallestWidthDp.isFinite() && smallestWidthDp > 0f) {
            smallestWidthDp
        } else {
            minOf(safeW, safeH) / density
        }
        val capDp = resolveDefaultLargeScreenPanelWidthCapDp(
            screenWidthDp = safeW / density,
            screenHeightDp = safeH / density,
            smallestWidthDp = swDp,
            panelWidthPercent = t.panelWidthPercent
        )
        if (capDp != null) rawWidth.coerceAtMost(capDp * density).coerceIn(0f, safeW) else rawWidth
    } else {
        rawWidth
    }
    val height = safeH * t.panelHeightPercent / 100f
    val gapX = (safeW - width).coerceAtLeast(0f)
    val gapY = (safeH - height).coerceAtLeast(0f)
    val horizontal = gapX * t.panelHorizontalOffsetPercent / 100f
    val x = (if (right) safeW - width - horizontal else horizontal).coerceIn(0f, gapX)
    val y = (gapY * t.panelVerticalPositionPercent / 100f).coerceIn(0f, gapY)
    return PanelBounds(x, y, width, height)
}

@Suppress("LongParameterList")
fun movedPanelTheme(
    theme: ThemeConfig,
    screenWidth: Float,
    screenHeight: Float,
    right: Boolean,
    dx: Float,
    dy: Float,
    density: Float = 0f,
    smallestWidthDp: Float = 0f
): ThemeConfig {
    val validScreen = screenWidth.isFinite() && screenHeight.isFinite() && screenWidth > 0f && screenHeight > 0f
    if (!validScreen || !dx.isFinite() || !dy.isFinite()) {
        return theme.normalizedPanelGeometry()
    }
    val b = panelBounds(screenWidth, screenHeight, theme, right, density, smallestWidthDp)
    val gapX = (screenWidth - b.width).coerceAtLeast(0f)
    val gapY = (screenHeight - b.height).coerceAtLeast(0f)
    val x = (b.x + dx).coerceIn(0f, gapX)
    val y = (b.y + dy).coerceIn(0f, gapY)
    return theme.copy(
        panelHorizontalOffsetPercent = if (gapX < 1f) 0 else (((if (right) gapX - x else x) / gapX) * 100).toInt(),
        panelVerticalPositionPercent = if (gapY < 1f) 50 else ((y / gapY) * 100).toInt()
    ).normalizedPanelGeometry()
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
