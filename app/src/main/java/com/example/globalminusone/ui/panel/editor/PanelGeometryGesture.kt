package com.example.globalminusone.ui.panel.editor

import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.movedPanelThemeForAnchor
import com.example.globalminusone.data.policy.resolveDefaultLargeScreenPanelWidthCapDp
import com.example.globalminusone.data.policy.resolveEffectiveGeometryTheme
import com.example.globalminusone.data.policy.resolvePanelAnchorBounds
import com.example.globalminusone.data.policy.themeForPanelAnchorBounds

internal enum class PanelGeometryHandle { MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }
internal data class PanelGeometryFinish(val theme: ThemeConfig, val persist: Boolean)

/** Screen-space deltas from the initial pointer, independent of the moving handle's layout. */
internal class PanelGeometryGesture(
    start: ThemeConfig,
    private val screenWidth: Float,
    private val screenHeight: Float,
    private val right: Boolean,
    private val handle: PanelGeometryHandle,
    private val density: Float = 0f,
    private val smallestWidthDp: Float = 0f,
    private val anchor: PanelAnchor = if (right) PanelAnchor.RIGHT else PanelAnchor.LEFT,
    private val isLandscape: Boolean = false,
    private val isLargeScreen: Boolean = false
) {
    private val startTheme = resolveEffectiveGeometryTheme(start, isLandscape, isLargeScreen)
    private val bounds = resolvePanelAnchorBounds(
        PanelGeometryInput(screenWidth, screenHeight, start, anchor, density, smallestWidthDp, isLandscape, isLargeScreen)
    )
    private var latest = startTheme
    private var finished = false
    fun update(dx: Float, dy: Float): ThemeConfig? {
        if (finished || screenWidth <= 0 || screenHeight <= 0 || !dx.isFinite() || !dy.isFinite()) return null
        if (handle == PanelGeometryHandle.MOVE) {
            latest = movedPanelThemeForAnchor(
                startTheme, screenWidth, screenHeight, anchor, dx, dy, density, smallestWidthDp, isLandscape, isLargeScreen
            )
            return latest
        }
        val minW = screenWidth * .3f
        val minH = screenHeight * .3f
        var left = bounds.x
        var top = bounds.y
        var end = bounds.x + bounds.width
        var bottom = bounds.y + bounds.height
        if (handle == PanelGeometryHandle.TOP_LEFT || handle == PanelGeometryHandle.BOTTOM_LEFT) {
            left = (bounds.x + dx).coerceIn(0f, end - minW)
        } else {
            end = (end + dx).coerceIn(left + minW, screenWidth)
        }
        if (handle == PanelGeometryHandle.TOP_LEFT || handle == PanelGeometryHandle.TOP_RIGHT) {
            top = (bounds.y + dy).coerceIn(0f, bottom - minH)
        } else {
            bottom = (bottom + dy).coerceIn(top + minH, screenHeight)
        }
        val rawNext = themeForPanelAnchorBounds(
            startTheme,
            PanelBounds(left, top, end - left, bottom - top),
            screenWidth,
            screenHeight,
            anchor
        )
        latest = maybeUnlockWidthCap(rawNext, end - left)
        return latest
    }

    private fun maybeUnlockWidthCap(next: ThemeConfig, draggedWidthPx: Float): ThemeConfig {
        if (density <= 0f || next.ignoreLargeScreenWidthCap) return next
        val swDp = smallestWidthDp.takeIf { it.isFinite() && it > 0f }
            ?: (minOf(screenWidth, screenHeight) / density)
        val draggedWidthDp = draggedWidthPx / density
        val unlocked = if (anchor == PanelAnchor.BOTTOM) {
            (isLargeScreen || ScreenFormFactorPolicy.isLargeScreen(swDp)) &&
                draggedWidthDp > BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP + 2f
        } else {
            resolveDefaultLargeScreenPanelWidthCapDp(
                screenWidthDp = screenWidth / density,
                screenHeightDp = screenHeight / density,
                smallestWidthDp = swDp,
                panelWidthPercent = next.panelWidthPercent,
                ignoreLargeScreenWidthCap = false
            )?.let { draggedWidthDp > it + 2f } == true
        }
        return if (unlocked) next.copy(ignoreLargeScreenWidthCap = true) else next
    }
    /** The same result drives preview and persistence; duplicate terminal events cannot write twice. */
    fun finish(cancelled: Boolean): PanelGeometryFinish? {
        if (finished) return null
        finished = true
        return PanelGeometryFinish(if (cancelled) startTheme else latest, !cancelled && latest != startTheme)
    }
}

internal fun themeForPanelBounds(base: ThemeConfig, bounds: PanelBounds, width: Float, height: Float, right: Boolean): ThemeConfig =
    themeForPanelAnchorBounds(base, bounds, width, height, if (right) PanelAnchor.RIGHT else PanelAnchor.LEFT)
