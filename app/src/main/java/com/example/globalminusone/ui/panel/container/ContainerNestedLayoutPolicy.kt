package com.example.globalminusone.ui.panel.container

import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.ContainerGridChildBounds
import com.example.globalminusone.data.policy.containerEditingMode
import com.example.globalminusone.ui.panel.gesture.canCommitLayout
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MAX_CONTAINER_GRID_ROW = 64

private fun sanitizeFinite(value: Float, fallback: Float = 0f): Float =
    if (value.isFinite()) value else fallback

private fun sanitizePositiveFinite(value: Float, fallback: Float): Float =
    if (value.isFinite() && value > 0f) value else fallback

/**
 * Pure, NaN/Infinity-safe vertical row snapping for nested container grid drags.
 */
internal fun snapContainerGridRow(
    yPx: Float,
    gridBounds: Map<String, ContainerGridChildBounds>,
    density: Float,
    rowGapPx: Float
): Int {
    if (!yPx.isFinite() || !density.isFinite() || density <= 0f) return 0
    val safeRowGapPx = sanitizeFinite(rowGapPx).coerceAtLeast(0f)
    val defaultPitchPx = (74f * density + safeRowGapPx).coerceAtLeast(24f)
    if (gridBounds.isEmpty()) {
        return (yPx.toDouble() / defaultPitchPx.toDouble())
            .coerceIn(0.0, MAX_CONTAINER_GRID_ROW.toDouble())
            .roundToInt()
    }
    val rows = buildSortedGridRows(gridBounds, density)
    if (rows.isEmpty()) return 0
    val last = rows.last()
    if (yPx > last.topPx + last.heightPx * 0.65f) {
        val pitchPx = (last.heightPx + safeRowGapPx).coerceAtLeast(defaultPitchPx)
        val extraRows = ((yPx.toDouble() - last.topPx.toDouble()) / pitchPx.toDouble())
            .coerceIn(1.0, MAX_CONTAINER_GRID_ROW.toDouble())
            .roundToInt()
        return (last.row + extraRows).coerceIn(0, MAX_CONTAINER_GRID_ROW)
    }
    findGapBetweenRows(yPx, rows, defaultPitchPx)?.let { return it }
    return rows.minByOrNull { abs(yPx - it.topPx) }?.row?.coerceIn(0, MAX_CONTAINER_GRID_ROW) ?: 0
}

private data class ContainerGridRowSpan(val row: Int, val topPx: Float, val heightPx: Float)

private fun buildSortedGridRows(
    gridBounds: Map<String, ContainerGridChildBounds>,
    density: Float
): List<ContainerGridRowSpan> = gridBounds.values
    .filter { it.y.isFinite() && it.height.isFinite() }
    .groupBy { it.row }
    .map { (row, entries) ->
        ContainerGridRowSpan(
            row = row.coerceIn(0, MAX_CONTAINER_GRID_ROW),
            topPx = entries.minOf { it.y * density },
            heightPx = entries.maxOf { it.height.coerceAtLeast(0f) * density }
        )
    }
    .sortedBy { it.row }

private fun findGapBetweenRows(
    yPx: Float,
    rows: List<ContainerGridRowSpan>,
    defaultPitchPx: Float
): Int? {
    for (i in 0 until rows.size - 1) {
        val prev = rows[i]
        val next = rows[i + 1]
        if (next.row > prev.row + 1 &&
            yPx > prev.topPx + prev.heightPx * 0.65f &&
            yPx < next.topPx - defaultPitchPx * 0.35f
        ) {
            val step = ((yPx.toDouble() - prev.topPx.toDouble()) / defaultPitchPx.toDouble())
                .coerceIn(1.0, MAX_CONTAINER_GRID_ROW.toDouble())
                .roundToInt()
            return (prev.row + step).coerceIn(prev.row + 1, next.row - 1)
        }
    }
    return null
}

/**
 * Pure, NaN/Infinity-safe 2D cell snapping for nested container grid children.
 */
internal fun computeContainerGridDropCell(
    xPx: Float,
    yPx: Float,
    iconColumns: Int,
    spanCols: Int,
    pageWidthPx: Float,
    gapPx: Float,
    rowGapPx: Float,
    density: Float,
    gridBounds: Map<String, ContainerGridChildBounds>
): Pair<Int, Int> {
    if (!xPx.isFinite() || !yPx.isFinite() || !density.isFinite() || density <= 0f) return 0 to 0
    val slots = iconColumns.coerceIn(1, 8)
    val safeSpanCols = spanCols.coerceIn(1, slots)
    val safeGapPx = sanitizeFinite(gapPx).coerceAtLeast(0f)
    val safePageWidthPx = sanitizePositiveFinite(pageWidthPx, 1f)
    val cellWidthPx = ((safePageWidthPx - safeGapPx * (slots - 1)) / slots).coerceAtLeast(1f)
    val pitchXPx = (cellWidthPx + safeGapPx).coerceAtLeast(8f)
    val maxCol = (slots - safeSpanCols).coerceAtLeast(0)
    val targetCol = (xPx.toDouble() / pitchXPx.toDouble())
        .coerceIn(0.0, maxCol.toDouble())
        .roundToInt()
    val targetRow = snapContainerGridRow(yPx, gridBounds, density, rowGapPx)
    return targetCol to targetRow
}

/**
 * Pure, NaN/Infinity-safe 2D cell snapping for legacy [com.example.globalminusone.data.QuickActionItem] grids.
 */
internal fun computeLegacyActionGridDropCell(
    xPx: Float,
    yPx: Float,
    columns: Int,
    tileWidthDp: Float,
    tileHeightDp: Float,
    gapDp: Int,
    rowGapDp: Int,
    density: Float
): Pair<Int, Int> {
    if (!xPx.isFinite() || !yPx.isFinite() || !density.isFinite() || density <= 0f) return 0 to 0
    val cols = columns.coerceIn(1, 8)
    val safeW = sanitizeFinite(tileWidthDp).coerceAtLeast(1f)
    val safeH = sanitizeFinite(tileHeightDp).coerceAtLeast(1f)
    val pitchXPx = ((safeW + gapDp) * density).coerceAtLeast(8f)
    val pitchYPx = ((safeH + rowGapDp) * density).coerceAtLeast(12f)
    val col = (xPx.toDouble() / pitchXPx.toDouble())
        .coerceIn(0.0, (cols - 1).toDouble())
        .roundToInt()
    val row = (yPx.toDouble() / pitchYPx.toDouble())
        .coerceIn(0.0, MAX_CONTAINER_GRID_ROW.toDouble())
        .roundToInt()
    return col to row
}

/**
 * Validates that a nested container child mutation still targets a live unlocked container
 * and that [childId] still belongs directly to [containerId] on [pageId].
 */
internal fun canCommitContainerChildMutation(
    pages: List<PageConfig>,
    pageId: String?,
    containerId: String,
    childId: String,
    layoutLocked: Boolean
): Boolean {
    if (layoutLocked || pageId.isNullOrBlank()) return false
    val page = pages.firstOrNull { it.id == pageId } ?: return false
    val container = page.components.findComponent(containerId)
        ?.takeIf { it.type.isContainerType() } ?: return false
    return container.containerComponents.any { it.id == childId }
}

/**
 * Determines whether a nested container child layout mutation (drag or resize) is permitted,
 * aligning commit authorization with [containerEditingMode] so folder-local organizing mode
 * (`folderEditing == true`) permits moving and resizing all child items even outside global edit mode.
 */
internal fun canCommitContainerChildLayout(
    globalEditMode: Boolean,
    folderEditing: Boolean?,
    layoutLocked: Boolean,
    isDirectDragEligible: Boolean,
    resizeWidth: Boolean,
    resizeHeight: Boolean
): Boolean {
    val effectiveEditing = containerEditingMode(globalEditMode, folderEditing, layoutLocked)
    val allowDirectChild = !effectiveEditing && !resizeWidth && !resizeHeight && isDirectDragEligible
    return canCommitLayout(effectiveEditing || allowDirectChild, layoutLocked)
}

/**
 * Validates that a legacy container action mutation still targets a live unlocked container
 * and that [actionId] still belongs to [containerId] on [pageId].
 */
internal fun canCommitLegacyActionMutation(
    pages: List<PageConfig>,
    pageId: String?,
    containerId: String,
    actionId: String,
    layoutLocked: Boolean
): Boolean {
    if (layoutLocked || pageId.isNullOrBlank()) return false
    val page = pages.firstOrNull { it.id == pageId } ?: return false
    val container = page.components.findComponent(containerId)
        ?.takeIf { it.type.isContainerType() } ?: return false
    return container.containerActions.any { it.id == actionId }
}
