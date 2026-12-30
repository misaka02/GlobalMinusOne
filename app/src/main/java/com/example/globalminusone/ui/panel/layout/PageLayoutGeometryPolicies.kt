package com.example.globalminusone.ui.panel.layout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.policy.PageGridMetrics
import com.example.globalminusone.data.policy.componentDisplayHeightDp
import com.example.globalminusone.data.policy.componentDisplayRows
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class FreeGridCellBounds(val x: Int, val y: Int, val w: Int, val h: Int)

internal data class FreePageDisplayLayout(
    val items: List<ComponentItem>,
    val bounds: List<Rect>,
    val maxContentPx: Float
)

internal data class LinearCanvasLayout(
    val order: List<String>,
    val startsPx: Map<String, Float>,
    val heightsPx: Map<String, Float>,
    val anchorSpans: List<LinearCardSpan>,
    val contentEndPx: Float
)

private val BARE_SINGLE_CELL_GRID_TYPES = setOf(
    ComponentType.APP_ICON,
    ComponentType.CUSTOM_SHORTCUT,
    ComponentType.STATIC_SHORTCUT,
    ComponentType.WEBSITE_LINK,
    ComponentType.FOLDER,
    ComponentType.SUB_PANEL_ENTRY
)

internal fun sanitizePositiveFinite(value: Float, fallback: Float): Float =
    if (value.isFinite() && value > 0f) value else fallback

internal fun sanitizeNonNegativeFinite(value: Float): Float =
    if (value.isFinite() && value >= 0f) value else 0f

internal fun safeGridStepPx(
    availableWidthPx: Float,
    gridColumns: Int,
    heightUnitDp: Int,
    density: Float
): Pair<Float, Float> {
    val cols = gridColumns.coerceIn(8, 64)
    val safeDensity = sanitizePositiveFinite(density, 1f)
    val safeWidth = sanitizePositiveFinite(availableWidthPx, cols.toFloat())
    val stepX = (safeWidth / cols.toFloat()).coerceAtLeast(1f)
    val stepY = if (heightUnitDp > 0) (heightUnitDp * safeDensity).coerceAtLeast(1f) else stepX
    return stepX to stepY
}

/**
 * Pure geometry layout for [FreeLayoutPage]: computes display rows, vertical push from compact
 * expanding containers, and pixel bounds without touching Compose density/state APIs.
 */
internal fun computeFreePageDisplayLayout(
    components: List<ComponentItem>,
    pageWidthPx: Float,
    gridColumns: Int,
    heightUnitDp: Int,
    density: Float,
    fontScale: Float,
    compactExpansion: Map<String, Float>
): FreePageDisplayLayout {
    if (components.isEmpty()) return FreePageDisplayLayout(emptyList(), emptyList(), 0f)
    val cols = gridColumns.coerceIn(8, 64)
    val safeDensity = sanitizePositiveFinite(density, 1f)
    val safeFontScale = sanitizePositiveFinite(fontScale, 1f)
    val safeWidthPx = sanitizeNonNegativeFinite(pageWidthPx)
    val stepX = if (safeWidthPx > 0f) safeWidthPx / cols.toFloat() else 1f
    val stepY = if (heightUnitDp > 0) (heightUnitDp * safeDensity).coerceAtLeast(1f) else stepX.coerceAtLeast(1f)
    val stepYDp = (stepY / safeDensity).coerceAtLeast(1f)

    val baseRowsById = components.associate { item ->
        val clampedW = item.w.coerceIn(1, cols)
        val widthDp = ((clampedW * stepX) / safeDensity).coerceAtLeast(1f)
        item.id to componentDisplayRows(
            item.copy(w = clampedW), widthDp, stepYDp, cols, heightUnitDp, safeFontScale, emptyMap()
        )
    }
    val baseHeightById = components.associate {
        it.id to measureFreeComponentHeightPx(it, cols, stepX, stepY, stepYDp, heightUnitDp, safeDensity, safeFontScale, emptyMap())
    }
    val shownHeightById = components.associate {
        it.id to measureFreeComponentHeightPx(it, cols, stepX, stepY, stepYDp, heightUnitDp, safeDensity, safeFontScale, compactExpansion)
    }
    val placedTopPx = computeFreeVerticalPushTops(components, baseRowsById, baseHeightById, shownHeightById, stepY)
    val safeStepY = stepY.coerceAtLeast(1f)
    val items = components.map { item ->
        val clampedW = item.w.coerceIn(1, cols)
        val hPx = sanitizeNonNegativeFinite(shownHeightById[item.id] ?: (item.h * safeStepY))
        val hRows = ceil(hPx / safeStepY).toInt().coerceAtLeast(1)
        val topPx = sanitizeNonNegativeFinite(placedTopPx[item.id] ?: (item.y * safeStepY))
        val yRows = (topPx / safeStepY).roundToInt().coerceAtLeast(0)
        item.copy(w = clampedW, h = hRows, y = yRows)
    }
    val bounds = components.map { item ->
        val clampedW = item.w.coerceIn(1, cols)
        val topPx = sanitizeNonNegativeFinite(placedTopPx[item.id] ?: (item.y * safeStepY))
        val hPx = sanitizeNonNegativeFinite(shownHeightById[item.id] ?: (item.h * safeStepY))
        val left = (item.x * stepX).coerceAtLeast(0f)
        Rect(left = left, top = topPx, right = left + clampedW * stepX, bottom = topPx + hPx)
    }
    val maxContentPx = bounds.maxOfOrNull { it.bottom }?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    return FreePageDisplayLayout(items = items, bounds = bounds, maxContentPx = maxContentPx)
}

private fun measureFreeComponentHeightPx(
    item: ComponentItem,
    cols: Int,
    stepX: Float,
    stepY: Float,
    stepYDp: Float,
    heightUnitDp: Int,
    density: Float,
    fontScale: Float,
    fractions: Map<String, Float>
): Float {
    val clampedW = item.w.coerceIn(1, cols)
    val widthDp = ((clampedW * stepX) / density).coerceAtLeast(1f)
    if (item.type == ComponentType.CONTAINER_BOX && item.containerCompact) {
        return componentDisplayHeightDp(
            item.copy(w = clampedW), widthDp, cols, heightUnitDp, fontScale, compactExpansion = fractions
        ).coerceAtLeast(36f) * density
    }
    return componentDisplayRows(
        item.copy(w = clampedW), widthDp, stepYDp, cols, heightUnitDp, fontScale, fractions
    ) * stepY
}

private fun computeFreeVerticalPushTops(
    components: List<ComponentItem>,
    baseRowsById: Map<String, Int>,
    baseHeightById: Map<String, Float>,
    shownHeightById: Map<String, Float>,
    stepY: Float
): Map<String, Float> {
    val placedTopPx = HashMap<String, Float>(components.size)
    components.sortedBy { it.y }.forEach { item ->
        val shiftPx = components.asSequence()
            .filter { other ->
                other.id != item.id && other.y < item.y &&
                    other.y + (baseRowsById[other.id] ?: other.h) <= item.y
            }
            .mapNotNull { other ->
                val top = placedTopPx[other.id] ?: (other.y * stepY)
                val shownH = shownHeightById[other.id] ?: (other.h * stepY)
                val baseBottom = other.y * stepY + (baseHeightById[other.id] ?: (other.h * stepY))
                top + shownH - baseBottom
            }
            .maxOrNull()
            ?.takeIf { it.isFinite() }
            ?.coerceAtLeast(0f) ?: 0f
        placedTopPx[item.id] = (item.y * stepY + shiftPx).coerceAtLeast(0f)
    }
    return placedTopPx
}

internal fun resolveNextActiveInteractingId(
    currentActiveId: String?,
    itemId: String,
    interacting: Boolean
): String? = when {
    interacting -> itemId
    currentActiveId == itemId -> null
    else -> currentActiveId
}

internal fun resolveNextActiveInteractingIds(
    currentActiveIds: Set<String>,
    itemId: String,
    interacting: Boolean
): Set<String> = if (interacting) {
    if (itemId in currentActiveIds) currentActiveIds else currentActiveIds + itemId
} else {
    if (itemId !in currentActiveIds) currentActiveIds else currentActiveIds - itemId
}

internal const val MAX_FREE_GRID_DOT_POINTS: Int = 4096

internal fun buildFreeGridDotPoints(
    gridCols: Int,
    maxRow: Int,
    stepX: Float,
    stepY: Float,
    maxPoints: Int = MAX_FREE_GRID_DOT_POINTS
): List<androidx.compose.ui.geometry.Offset> {
    if (gridCols < 0 || maxRow < 0 || maxPoints <= 0) return emptyList()
    if (!stepX.isFinite() || !stepY.isFinite() || stepX <= 0f || stepY <= 0f) return emptyList()
    val cols = gridCols + 1
    val rows = maxRow + 1
    val total = cols.toLong() * rows.toLong()
    val rowStep = if (total > maxPoints.toLong()) {
        val maxRowsPerCol = (maxPoints / cols.coerceAtLeast(1)).coerceAtLeast(1)
        ((rows + maxRowsPerCol - 1) / maxRowsPerCol).coerceAtLeast(1)
    } else 1
    val cap = minOf(total, maxPoints.toLong()).toInt()
    val points = ArrayList<androidx.compose.ui.geometry.Offset>(cap)
    for (c in 0..gridCols) {
        val cx = c * stepX
        var r = 0
        while (r <= maxRow && points.size < maxPoints) {
            points.add(androidx.compose.ui.geometry.Offset(cx, r * stepY))
            r += rowStep
        }
    }
    return points
}

internal data class FreeSlotInteractionCleanup(
    val cancelDrag: Boolean,
    val cancelResize: Boolean,
    val nextInteracting: Boolean?
)

/**
 * Evaluates drag/resize cancellation together so cancelling one gesture on a card never
 * unlocks parent scrolling while the sibling gesture on the same card is still active.
 */
internal fun resolveFreeSlotInteractionCleanup(
    isDragging: Boolean,
    isResizing: Boolean,
    effectiveEditMode: Boolean,
    dragOutsideEdit: Boolean,
    isSelected: Boolean,
    pageActive: Boolean,
    layoutLocked: Boolean
): FreeSlotInteractionCleanup {
    val cancelDrag = !pageActive || layoutLocked || (!effectiveEditMode && !dragOutsideEdit)
    val cancelResize = !effectiveEditMode || !isSelected || !pageActive || layoutLocked
    val remainingDragging = isDragging && !cancelDrag
    val remainingResizing = isResizing && !cancelResize
    val cancelledActiveGesture = (cancelDrag && isDragging) || (cancelResize && isResizing)
    return FreeSlotInteractionCleanup(
        cancelDrag = cancelDrag,
        cancelResize = cancelResize,
        nextInteracting = if (cancelledActiveGesture) (remainingDragging || remainingResizing) else null
    )
}

/**
 * Tracks active drag and resize interactions independently so concurrent multi-touch gestures
 * on the same card cannot prematurely unlock parent scrolling when only one finishes.
 */
internal data class PageCardInteractionState(
    val draggingId: String? = null,
    val resizingId: String? = null
) {
    val activeInteractingId: String? get() = draggingId ?: resizingId
    val isInteracting: Boolean get() = draggingId != null || resizingId != null

    fun startDrag(itemId: String): PageCardInteractionState = copy(draggingId = itemId)

    fun endDrag(itemId: String): PageCardInteractionState =
        if (draggingId == itemId) copy(draggingId = null) else this

    fun startResize(itemId: String): PageCardInteractionState = copy(resizingId = itemId)

    fun endResize(itemId: String): PageCardInteractionState =
        if (resizingId == itemId) copy(resizingId = null) else this

    fun retainValid(validIds: Set<String>, allowResize: Boolean = true): PageCardInteractionState = copy(
        draggingId = draggingId?.takeIf { it in validIds },
        resizingId = if (allowResize) resizingId?.takeIf { it in validIds } else null
    )
}

/**
 * Synchronously latches a one-shot canvas scroll floor (and optional auto-scroll extension)
 * for the lifetime of an active card drag/resize interaction.
 *
 * Clearing runs synchronously on every end/cancel/cleanup transition instead of relying on an
 * async LaunchedEffect key change, preventing permanent canvas height leaks on same-frame
 * start+cancel sequences.
 */
internal class InteractionScrollFloorLatch {
    var floor: Float by mutableFloatStateOf(0f)
        private set
    var dragEnd: Float by mutableFloatStateOf(0f)
        private set
    private var latched: Boolean = false

    fun onInteractionChanged(active: Boolean, captureFloor: () -> Float = { 0f }) {
        if (active) {
            if (!latched) {
                latched = true
                floor = sanitizeNonNegativeFinite(captureFloor())
                dragEnd = 0f
            }
        } else {
            reset()
        }
    }

    fun growDragEnd(candidateEnd: Float) {
        if (!latched) return
        val safe = sanitizeNonNegativeFinite(candidateEnd)
        if (safe > dragEnd) dragEnd = safe
    }

    fun effectiveFloor(active: Boolean): Float = if (active) floor else 0f

    fun effectiveDragEnd(active: Boolean): Float = if (active) dragEnd else 0f

    fun reset() {
        latched = false
        floor = 0f
        dragEnd = 0f
    }
}

internal fun computeFreeDraggedCell(
    itemX: Int,
    itemY: Int,
    itemW: Int,
    isDragging: Boolean,
    dragOriginPx: Offset,
    dxPx: Float,
    dyPx: Float,
    stepX: Float,
    stepY: Float,
    gridCols: Int
): Pair<Int, Int> {
    val cols = gridCols.coerceAtLeast(1)
    val safeW = itemW.coerceIn(1, cols)
    val maxX = (cols - safeW).coerceAtLeast(0)
    val sX = sanitizePositiveFinite(stepX, 1f).toDouble()
    val sY = sanitizePositiveFinite(stepY, 1f).toDouble()
    val safeDx = if (dxPx.isFinite()) dxPx.toDouble() else 0.0
    val safeDy = if (dyPx.isFinite()) dyPx.toDouble() else 0.0
    val baseX = if (isDragging && dragOriginPx.x.isFinite()) dragOriginPx.x.toDouble() else itemX.toDouble() * sX
    val baseY = if (isDragging && dragOriginPx.y.isFinite()) dragOriginPx.y.toDouble() else itemY.toDouble() * sY
    val clampedX = ((baseX + safeDx) / sX).takeIf { it.isFinite() }
        ?.coerceIn(0.0, maxX.toDouble())
        ?.roundToInt()
        ?: itemX.coerceIn(0, maxX)
    val clampedY = ((baseY + safeDy) / sY).takeIf { it.isFinite() }
        ?.coerceIn(0.0, Int.MAX_VALUE.toDouble())
        ?.roundToInt()
        ?: itemY.coerceAtLeast(0)
    return clampedX to clampedY
}

internal fun computeFreeResizedBounds(
    itemX: Int,
    itemY: Int,
    itemW: Int,
    itemH: Int,
    dxPx: Float,
    dyPx: Float,
    dwPx: Float,
    dhPx: Float,
    stepX: Float,
    stepY: Float,
    gridCols: Int,
    maxResizeRows: Int = 120
): FreeGridCellBounds {
    val cols = gridCols.coerceAtLeast(2)
    val maxRows = maxResizeRows.coerceIn(2, 120)
    val maxStartX = (cols - 2).coerceAtLeast(0)
    val safeX = itemX.coerceIn(0, maxStartX)
    val safeY = itemY.coerceAtLeast(0)
    val safeW = itemW.coerceIn(1, (cols - safeX).coerceAtLeast(1))
    val safeH = itemH.coerceIn(1, maxRows)
    val sX = sanitizePositiveFinite(stepX, 1f).toDouble()
    val sY = sanitizePositiveFinite(stepY, 1f).toDouble()
    val safeDx = if (dxPx.isFinite()) dxPx.toDouble() else 0.0
    val safeDy = if (dyPx.isFinite()) dyPx.toDouble() else 0.0
    val safeDw = if (dwPx.isFinite()) dwPx.toDouble() else 0.0
    val safeDh = if (dhPx.isFinite()) dhPx.toDouble() else 0.0

    val maxNewX = (safeX.toLong() + safeW.toLong() - 2L).coerceIn(0L, maxStartX.toLong()).toInt()
    val newX = if (safeDx != 0.0) {
        (safeX.toDouble() + safeDx / sX).coerceIn(0.0, maxNewX.toDouble()).roundToInt()
    } else safeX

    val maxNewY = (safeY.toLong() + safeH.toLong() - 2L).coerceAtLeast(0L)
    val newY = if (safeDy != 0.0) {
        (safeY.toDouble() + safeDy / sY).coerceIn(0.0, maxNewY.toDouble()).roundToInt()
    } else safeY

    val deltaLeft = safeX - newX
    val maxW = (cols - newX).coerceAtLeast(2)
    val newW = (safeW.toDouble() + deltaLeft.toDouble() + safeDw / sX)
        .coerceIn(2.0, maxW.toDouble())
        .roundToInt()

    val deltaTop = safeY - newY
    val newH = (safeH.toDouble() + deltaTop.toDouble() + safeDh / sY)
        .coerceIn(2.0, maxRows.toDouble())
        .roundToInt()
    return FreeGridCellBounds(newX, newY, newW, newH)
}

internal fun clampDraggedPixelOffset(
    originPx: Offset,
    deltaPx: Offset,
    scrollDeltaPx: Float,
    maxCanvasXPx: Float
): Offset {
    val safeOriginX = if (originPx.x.isFinite()) originPx.x else 0f
    val safeOriginY = if (originPx.y.isFinite()) originPx.y else 0f
    val safeDx = if (deltaPx.x.isFinite()) deltaPx.x else 0f
    val safeDy = if (deltaPx.y.isFinite()) deltaPx.y else 0f
    val safeScroll = if (scrollDeltaPx.isFinite()) scrollDeltaPx else 0f
    val safeMaxX = sanitizeNonNegativeFinite(maxCanvasXPx)
    return Offset(
        x = (safeOriginX + safeDx).coerceIn(0f, safeMaxX),
        y = (safeOriginY + safeDy + safeScroll).coerceAtLeast(0f)
    )
}

internal fun computeGridManualHeightDp(metrics: PageGridMetrics, visualRows: Int): Float {
    val cellH = sanitizeNonNegativeFinite(metrics.cellHeightDp)
    val rowGap = sanitizeNonNegativeFinite(metrics.rowGapDp.toFloat())
    val pitchYDp = (cellH + rowGap).coerceAtLeast(16f)
    val extraRows = visualRows.coerceAtLeast(1) - 1
    return (extraRows * pitchYDp + cellH).coerceAtLeast(16f)
}

internal fun computeGridCanvasHeightDp(
    contentHeightDp: Float,
    metrics: PageGridMetrics,
    visualRows: Int,
    showGridGuides: Boolean,
    autoRows: Boolean
): Float {
    val cleanContent = sanitizeNonNegativeFinite(contentHeightDp)
    val manualHeight = computeGridManualHeightDp(metrics, visualRows)
    return when {
        showGridGuides -> maxOf(cleanContent, manualHeight) + 16f
        !autoRows -> maxOf(cleanContent, manualHeight)
        else -> cleanContent
    }.coerceAtLeast(0f)
}

/**
 * Commits a page-grid resize drag against the pre-drag [baseSpanY] (before live span preview
 * overrides took effect) so manually changing height disables [ComponentItem.autoHeight] while
 * width-only resizes preserve it.
 */
internal fun commitGridResizeSpan(
    comp: ComponentItem,
    baseSpanY: Int,
    newSpanX: Int,
    newSpanY: Int,
    gridColumns: Int
): ComponentItem {
    val safeCols = gridColumns.coerceAtLeast(1)
    val clampedSpanX = newSpanX.coerceIn(1, safeCols)
    val clampedSpanY = newSpanY.coerceAtLeast(1)
    val storedSpanX = if (clampedSpanX >= safeCols && safeCols > 1 && comp.gridSpanX >= GRID_SPAN_FULL_ROW) {
        GRID_SPAN_FULL_ROW
    } else {
        clampedSpanX
    }
    return comp.copy(
        gridSpanX = storedSpanX,
        gridSpanY = clampedSpanY,
        autoHeight = if (clampedSpanY != baseSpanY) false else comp.autoHeight
    )
}

internal fun isBareSingleCellGridIcon(item: ComponentItem, spanX: Int, spanY: Int): Boolean =
    spanX == 1 && spanY == 1 && (item.type in BARE_SINGLE_CELL_GRID_TYPES || isSingleIconLauncherItem(item))

internal fun computeLinearCanvasLayout(
    components: List<ComponentItem>,
    previewOrder: List<String>?,
    selectedId: String?,
    sizePreview: Pair<Int, Int>?,
    availableWidthPx: Float,
    columns: Int,
    heightUnitDp: Int,
    gapPx: Float,
    density: Float,
    fontScale: Float,
    compactExpansion: Map<String, Float>
): LinearCanvasLayout {
    val cleanGap = sanitizeNonNegativeFinite(gapPx)
    if (components.isEmpty()) {
        return LinearCanvasLayout(emptyList(), emptyMap(), emptyMap(), emptyList(), cleanGap)
    }
    val safeDensity = sanitizePositiveFinite(density, 1f)
    val safeFontScale = sanitizePositiveFinite(fontScale, 1f)
    val cols = columns.coerceIn(8, 64)
    val (sx, sy) = safeGridStepPx(availableWidthPx, cols, heightUnitDp, safeDensity)
    val currentIds = components.map { it.id }
    val order = previewOrder?.takeIf { it.size == currentIds.size && it.toSet() == currentIds.toSet() } ?: currentIds
    val heights = HashMap<String, Float>(components.size)
    components.forEach { item ->
        val resized = if (selectedId == item.id && sizePreview != null) {
            item.copy(w = sizePreview.first, h = sizePreview.second, autoHeight = false)
        } else item
        val widthDp = ((resized.w.coerceIn(1, cols) * sx) / safeDensity).coerceAtLeast(1f)
        val heightDp = componentDisplayHeightDp(
            resized, widthDp, cols, heightUnitDp, safeFontScale, compactExpansion = compactExpansion
        )
        heights[item.id] = (sanitizePositiveFinite(heightDp, 36f) * safeDensity).coerceAtLeast(1f)
    }
    val starts = HashMap<String, Float>(order.size)
    var end = cleanGap
    order.forEach { id ->
        starts[id] = end
        end += ((heights[id] ?: sy) + cleanGap).coerceAtLeast(16f)
    }
    val anchorSpans = order.mapNotNull { id ->
        starts[id]?.let { start ->
            LinearCardSpan(
                id = id,
                startPx = (start - cleanGap).roundToInt().coerceAtLeast(0),
                heightPx = (heights[id] ?: sy).roundToInt().coerceAtLeast(1)
            )
        }
    }
    return LinearCanvasLayout(
        order = order,
        startsPx = starts,
        heightsPx = heights,
        anchorSpans = anchorSpans,
        contentEndPx = end
    )
}

internal fun computeLinearDragExtentPx(
    contentEndPx: Float,
    movingId: String?,
    dragY: Float,
    heightsPx: Map<String, Float>,
    fallbackStepY: Float,
    gapPx: Float,
    toolsInsetPx: Float
): Float {
    val cleanEnd = sanitizeNonNegativeFinite(contentEndPx)
    val cleanGap = sanitizeNonNegativeFinite(gapPx)
    val cleanInset = sanitizeNonNegativeFinite(toolsInsetPx)
    val cleanFallback = sanitizePositiveFinite(fallbackStepY, 1f)
    val dragFloor = if (movingId != null && dragY.isFinite()) {
        val h = sanitizePositiveFinite(heightsPx[movingId] ?: cleanFallback, cleanFallback)
        (dragY.coerceAtLeast(0f) + h + cleanGap + cleanInset)
    } else 0f
    return maxOf(cleanEnd + cleanInset, dragFloor)
}
