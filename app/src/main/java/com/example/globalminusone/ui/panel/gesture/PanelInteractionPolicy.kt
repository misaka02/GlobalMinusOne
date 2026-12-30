package com.example.globalminusone.ui.panel.gesture

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageLayoutType
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A hold tolerates only tiny sensor jitter, never a scroll, non-finite sample, or out-and-back path. */
internal class StationaryHoldPolicy(maxDriftPx: Float, maxPathPx: Float) {
    private val driftLimit = maxDriftPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    private val pathLimit = maxPathPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    private var x = 0f
    private var y = 0f
    private var path = 0f
    var cancelled = false
        private set

    fun observe(dx: Float, dy: Float, pointers: Int, pressed: Boolean, consumedMovement: Boolean): Boolean =
        recordMotion(dx, dy, pointers != 1 || !pressed || consumedMovement)

    /** UP may contain the last movement even when no MOVE was delivered. */
    fun observeRelease(dx: Float, dy: Float, pointers: Int, consumed: Boolean): Boolean =
        recordMotion(dx, dy, pointers != 1 || consumed)

    private fun recordMotion(dx: Float, dy: Float, invalid: Boolean): Boolean {
        if (cancelled || invalid || !dx.isFinite() || !dy.isFinite()) {
            cancelled = true
            return false
        }
        x += dx
        y += dy
        path += hypot(dx, dy)
        val nonFiniteState = !x.isFinite() || !y.isFinite() || !path.isFinite()
        val exceededLimits = hypot(x, y) > driftLimit || path > pathLimit
        if (nonFiniteState || exceededLimits) {
            cancelled = true
        }
        return !cancelled
    }
}

internal fun commitCardGeometry(
    item: ComponentItem,
    x: Int,
    y: Int,
    w: Int,
    h: Int,
    resizeWidth: Boolean,
    resizeHeight: Boolean
): ComponentItem = item.copy(
    x = x,
    y = y,
    w = if (resizeWidth) w else item.w,
    h = if (resizeHeight) h else item.h,
    autoHeight = if (resizeHeight) false else item.autoHeight
)

/**
 * Resizing a non-icon card inside a GRID container clears explicit grid spans on the resized axes
 * so the dragged pixel/grid dimensions take effect immediately rather than being pinned back by gridSpanX/Y.
 */
internal fun commitContainerGridChildResize(
    item: ComponentItem,
    w: Int,
    yDeltaOrUnused: Int = 0,
    h: Int,
    resizeWidth: Boolean,
    resizeHeight: Boolean
): ComponentItem = item.copy(
    w = if (resizeWidth) w else item.w,
    h = if (resizeHeight) h else item.h,
    gridSpanX = if (resizeWidth) 0 else item.gridSpanX,
    gridSpanY = if (resizeHeight) 0 else item.gridSpanY,
    autoHeight = if (resizeHeight) false else item.autoHeight
)

private val AUTO_HEIGHT_LAUNCHER_TYPES = setOf(
    ComponentType.APP_ICON,
    ComponentType.CUSTOM_SHORTCUT,
    ComponentType.STATIC_SHORTCUT
)

internal fun restoreDefaultCardSize(item: ComponentItem, columns: Int): ComponentItem =
    item.copy(
        w = item.type.defaultW.coerceIn(1, (columns - item.x).coerceAtLeast(1)),
        h = item.type.defaultH,
        gridSpanX = 0,
        gridSpanY = 0,
        autoHeight = item.type in AUTO_HEIGHT_LAUNCHER_TYPES
    )

internal fun canCommitLayout(editMode: Boolean, layoutLocked: Boolean): Boolean = editMode && !layoutLocked

internal fun GlobalMinusOneState.hasLinearCardTools(): Boolean =
    editMode && !advancedConfig.layoutLocked && selectedComponentId != null &&
        pages.getOrNull(currentPageIndex)?.let { page ->
            page.layoutType == PageLayoutType.LINEAR &&
                page.components.any { it.id == selectedComponentId }
        } == true

internal fun isSuccessfulDragRelease(previousPressed: Boolean, pressed: Boolean, consumed: Boolean): Boolean =
    previousPressed && !pressed && !consumed

internal fun stableContentExtent(content: Float, scroll: Int, viewport: Float): Float {
    val cleanContent = content.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val cleanViewport = viewport.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val scrollFloor = (scroll.coerceAtLeast(0).toDouble() + cleanViewport.toDouble())
        .coerceAtMost(Float.MAX_VALUE.toDouble())
        .toFloat()
    return maxOf(cleanContent, scrollFloor)
}

internal fun resolveFreeCanvasBaseHeightPx(
    maxContentPx: Float,
    stepY: Float,
    isEditMode: Boolean,
    isInteracting: Boolean,
    editBottomBufferPx: Float
): Float {
    val cleanContent = maxContentPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val cleanStepY = stepY.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val cleanBuffer = editBottomBufferPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    return if (isEditMode || isInteracting) {
        (cleanContent.toDouble() + 4.0 * cleanStepY.toDouble() + cleanBuffer.toDouble())
            .coerceAtMost(Float.MAX_VALUE.toDouble())
            .toFloat()
    } else {
        cleanContent
    }
}

internal fun resizedCardSize(
    w: Int,
    h: Int,
    dx: Float,
    dy: Float,
    sx: Float,
    sy: Float,
    columns: Int
): Pair<Int, Int> {
    val safeCols = columns.coerceAtLeast(1)
    val safeDx = if (dx.isFinite()) dx else 0f
    val safeDy = if (dy.isFinite()) dy else 0f
    val safeSx = sx.takeIf { it.isFinite() && it >= 1f } ?: 1f
    val safeSy = sy.takeIf { it.isFinite() && it >= 1f } ?: 1f
    val nextW = (w.toDouble() + safeDx.toDouble() / safeSx.toDouble())
        .coerceIn(1.0, safeCols.toDouble())
        .roundToInt()
    val nextH = (h.toDouble() + safeDy.toDouble() / safeSy.toDouble())
        .coerceIn(1.0, 120.0)
        .roundToInt()
    return nextW to nextH
}
