package com.example.globalminusone.data.policy

import kotlin.math.abs

const val LARGE_SCREEN_MODAL_MAX_WIDTH_DP = 560
const val COMPACT_INSPECTOR_MAX_WIDTH_DP = 480
const val WORKSPACE_MEDIUM_CONTENT_MAX_WIDTH_DP = 760
const val WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP = 920
const val WORKSPACE_MEDIUM_RAIL_WIDTH_DP = 84
const val WORKSPACE_EXPANDED_RAIL_WIDTH_DP = 96
const val FLOATING_WINDOW_COMPACT_MIN_WIDTH_DP = 220
const val FLOATING_WINDOW_LARGE_MIN_WIDTH_DP = 320
const val ANDROID_KEYCODE_BACK = 4
const val ANDROID_KEYCODE_ESCAPE = 111

enum class WorkspaceNavChromeMode {
    BOTTOM_BAR,
    NAVIGATION_RAIL
}

data class WorkspaceAdaptiveLayout(
    val navMode: WorkspaceNavChromeMode,
    val contentMaxWidthDp: Int?,
    val railWidthDp: Int
)

data class FloatingWindowInitialGeometry(
    val widthFraction: Float,
    val heightFraction: Float,
    val xFraction: Float,
    val yFraction: Float
)

/** Pure tablet/large-screen UI & keyboard/mouse input policy shared across settings, overlay, and pickers. */
object TabletAdaptiveUiPolicy {
    fun resolveWorkspaceAdaptiveLayout(widthDp: Float): WorkspaceAdaptiveLayout =
        when (ScreenFormFactorPolicy.resolveWidthSizeClass(widthDp)) {
            WindowWidthSizeClass.COMPACT -> WorkspaceAdaptiveLayout(
                navMode = WorkspaceNavChromeMode.BOTTOM_BAR,
                contentMaxWidthDp = null,
                railWidthDp = 0
            )
            WindowWidthSizeClass.MEDIUM -> WorkspaceAdaptiveLayout(
                navMode = WorkspaceNavChromeMode.NAVIGATION_RAIL,
                contentMaxWidthDp = WORKSPACE_MEDIUM_CONTENT_MAX_WIDTH_DP,
                railWidthDp = WORKSPACE_MEDIUM_RAIL_WIDTH_DP
            )
            WindowWidthSizeClass.EXPANDED -> WorkspaceAdaptiveLayout(
                navMode = WorkspaceNavChromeMode.NAVIGATION_RAIL,
                contentMaxWidthDp = WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP,
                railWidthDp = WORKSPACE_EXPANDED_RAIL_WIDTH_DP
            )
        }

    fun resolveInspectorSheetMaxWidthDp(availableWidthDp: Float): Int =
        when (ScreenFormFactorPolicy.resolveWidthSizeClass(availableWidthDp)) {
            WindowWidthSizeClass.COMPACT -> COMPACT_INSPECTOR_MAX_WIDTH_DP
            WindowWidthSizeClass.MEDIUM, WindowWidthSizeClass.EXPANDED -> LARGE_SCREEN_MODAL_MAX_WIDTH_DP
        }

    fun resolveModalSheetMaxWidthDp(availableWidthDp: Float): Int? =
        when (ScreenFormFactorPolicy.resolveWidthSizeClass(availableWidthDp)) {
            WindowWidthSizeClass.COMPACT -> null
            WindowWidthSizeClass.MEDIUM, WindowWidthSizeClass.EXPANDED -> LARGE_SCREEN_MODAL_MAX_WIDTH_DP
        }

    fun resolveSelectionGridColumns(
        availableWidthDp: Float,
        minCardWidthDp: Int = 300,
        maxColumns: Int = 3
    ): Int {
        if (!availableWidthDp.isFinite() || availableWidthDp < WINDOW_MEDIUM_WIDTH_DP) return 1
        val safeMinWidth = minCardWidthDp.coerceAtLeast(180)
        val safeMax = maxColumns.coerceAtLeast(1)
        return (availableWidthDp / safeMinWidth).toInt().coerceIn(1, safeMax)
    }

    fun resolveAppDrawerMinCellWidthDp(availableWidthDp: Float): Int =
        when (ScreenFormFactorPolicy.resolveWidthSizeClass(availableWidthDp)) {
            WindowWidthSizeClass.COMPACT -> 48
            WindowWidthSizeClass.MEDIUM -> 64
            WindowWidthSizeClass.EXPANDED -> 72
        }

    fun resolveFloatingWindowMinWidthDp(availableWidthDp: Float): Int =
        when (ScreenFormFactorPolicy.resolveWidthSizeClass(availableWidthDp)) {
            WindowWidthSizeClass.COMPACT -> FLOATING_WINDOW_COMPACT_MIN_WIDTH_DP
            WindowWidthSizeClass.MEDIUM, WindowWidthSizeClass.EXPANDED -> FLOATING_WINDOW_LARGE_MIN_WIDTH_DP
        }

    @Suppress("LongParameterList")
    fun resolveFloatingWindowInitialGeometry(
        availableWidthDp: Float,
        availableHeightDp: Float,
        rawWidthFraction: Float,
        rawHeightFraction: Float,
        rawXFraction: Float,
        rawYFraction: Float
    ): FloatingWindowInitialGeometry {
        val w = rawWidthFraction.takeIf { it.isFinite() } ?: 0.9f
        val h = rawHeightFraction.takeIf { it.isFinite() } ?: 0.68f
        val x = rawXFraction.takeIf { it.isFinite() } ?: 0.05f
        val y = rawYFraction.takeIf { it.isFinite() } ?: 0.14f
        val widthClass = ScreenFormFactorPolicy.resolveWidthSizeClass(availableWidthDp)
        if (widthClass == WindowWidthSizeClass.COMPACT) {
            return FloatingWindowInitialGeometry(w, h, x, y)
        }
        val maxDefaultW = if (widthClass == WindowWidthSizeClass.EXPANDED) 0.56f else 0.68f
        val maxDefaultH = if (availableHeightDp.isFinite() && availableHeightDp >= 700f) 0.72f else 0.78f
        val adaptedW = if (w >= 0.85f) minOf(w, maxDefaultW) else w.coerceIn(0.25f, 1f)
        val adaptedH = if (h >= 0.85f) minOf(h, maxDefaultH) else h.coerceIn(0.25f, 1f)
        val rawAdaptedX = if (w >= 0.85f && x <= 0.10f) ((1f - adaptedW) / 2f) else x
        val adaptedX = rawAdaptedX.coerceIn(0f, (1f - adaptedW).coerceAtLeast(0f))
        val adaptedY = y.coerceIn(0f, (1f - adaptedH).coerceAtLeast(0f))
        return FloatingWindowInitialGeometry(
            widthFraction = adaptedW,
            heightFraction = adaptedH,
            xFraction = adaptedX,
            yFraction = adaptedY
        )
    }

    fun isDismissKeyCode(keyCode: Int): Boolean =
        keyCode == ANDROID_KEYCODE_BACK || keyCode == ANDROID_KEYCODE_ESCAPE

    fun shouldDismissOnEscapeKeyUp(keyCode: Int, isKeyUp: Boolean, isCanceled: Boolean): Boolean =
        keyCode == ANDROID_KEYCODE_ESCAPE && isKeyUp && !isCanceled

    fun shouldConsumeEscapeKeyDown(keyCode: Int, isKeyDown: Boolean, blocked: Boolean): Boolean =
        keyCode == ANDROID_KEYCODE_ESCAPE && isKeyDown && !blocked

    fun resolveWheelPageStep(scrollDeltaX: Float, scrollDeltaY: Float, consumed: Boolean): Int {
        if (consumed || !scrollDeltaX.isFinite() || !scrollDeltaY.isFinite()) return 0
        return if (abs(scrollDeltaX) >= abs(scrollDeltaY) && abs(scrollDeltaX) >= 0.25f) {
            if (scrollDeltaX > 0f) 1 else -1
        } else if (abs(scrollDeltaY) >= 0.25f) {
            if (scrollDeltaY > 0f) 1 else -1
        } else {
            0
        }
    }

    @Suppress("LongParameterList")
    fun resolvePagerPointerStep(
        isScroll: Boolean,
        isPress: Boolean,
        isTertiaryPressed: Boolean,
        allConsumed: Boolean,
        scrollDeltaX: Float,
        scrollDeltaY: Float
    ): Int = when {
        allConsumed -> 0
        isScroll -> resolveWheelPageStep(scrollDeltaX, scrollDeltaY, consumed = false)
        isPress && isTertiaryPressed -> 1
        else -> 0
    }
}
