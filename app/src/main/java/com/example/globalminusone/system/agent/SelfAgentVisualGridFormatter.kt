package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.MeasuredPanelLayoutMetrics
import com.example.globalminusone.data.policy.PageGridPlacement
import com.example.globalminusone.data.policy.containerGridChildBounds
import com.example.globalminusone.data.policy.containerGridContentWidthDp
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.policy.measureFreeContainerChildren
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Formats authoritative visual row/column matrices using UI-measured panel metrics
 * and shared container layout policies so Self-Agent reads exact visual positions.
 */
internal object SelfAgentVisualGridFormatter {
    private const val PANEL_HORIZONTAL_PADDING_DP = 20f
    private const val MIN_AVAILABLE_WIDTH_DP = 64f

    fun resolvePageAvailableWidthDp(
        context: Context,
        state: GlobalMinusOneState,
        subPanelId: String,
        measured: MeasuredPanelLayoutMetrics
    ): Float {
        val sp = subPanelId.takeIf { it.isNotEmpty() }?.let { id -> state.subPanels.firstOrNull { it.id == id } }
        val theme = if (sp != null) resolveSubPanelTheme(state.themeConfig, sp) else state.themeConfig
        val targetPercent = theme.panelWidthPercent.coerceIn(30, 100)
        val basePercent = measured.widthPercent.coerceIn(30, 100)
        if (measured.widthDp.isFinite() && measured.widthDp >= 120f) {
            val scaledWidth = measured.widthDp * (targetPercent.toFloat() / basePercent.toFloat())
            return (scaledWidth - PANEL_HORIZONTAL_PADDING_DP).coerceAtLeast(MIN_AVAILABLE_WIDTH_DP)
        }
        val dm = context.resources.displayMetrics
        val density = dm.density.takeIf { it > 0f } ?: 3f
        val screenWidthDp = (dm.widthPixels / density).coerceAtLeast(320f)
        return (screenWidthDp * targetPercent / 100f - PANEL_HORIZONTAL_PADDING_DP).coerceAtLeast(MIN_AVAILABLE_WIDTH_DP)
    }

    fun resolveFontScale(context: Context, measured: MeasuredPanelLayoutMetrics): Float =
        measured.fontScale.takeIf { it.isFinite() && it > 0f }
            ?: context.resources.configuration.fontScale.takeIf { it.isFinite() && it > 0f }
            ?: 1f

    fun computeContainerGridPlacements(
        card: ComponentItem,
        state: GlobalMinusOneState,
        availWidthDp: Float,
        fontScale: Float
    ): Map<String, PageGridPlacement> {
        if (card.containerLayout != ContainerLayoutType.GRID || card.containerComponents.isEmpty()) {
            return emptyMap()
        }
        val columns = state.advancedConfig.gridColumns.coerceIn(8, 64)
        val iconCols = card.containerColumns.coerceIn(1, 8)
        val contentWidthDp = containerGridContentWidthDp(card, availWidthDp.coerceAtLeast(96f), iconCols)
        val stepYDp = if (state.advancedConfig.heightUnitDp > 0) {
            state.advancedConfig.heightUnitDp.toFloat()
        } else {
            (contentWidthDp / columns).coerceAtLeast(8f)
        }
        val bounds = containerGridChildBounds(
            children = card.containerComponents,
            columns = columns,
            widthDp = contentWidthDp,
            stepYDp = stepYDp,
            configuredHeightUnitDp = state.advancedConfig.heightUnitDp,
            fontScale = fontScale,
            iconColumns = iconCols,
            itemGapDp = card.containerItemGapDp,
            itemSizeDp = card.containerItemSizeDp,
            iconSizeDp = card.containerIconSizeDp,
            rowGapDp = containerRowGapDp(card),
            itemPaddingVerticalDp = card.containerItemPaddingVerticalDp,
            iconLabelGapDp = card.containerIconLabelGapDp
        )
        return bounds.associate { b ->
            b.item.id to PageGridPlacement(
                id = b.item.id,
                item = b.item,
                col = b.col,
                row = b.row,
                spanX = b.spanCols,
                spanY = b.spanRows,
                xDp = b.x,
                yDp = b.y,
                widthDp = b.width,
                heightDp = b.height
            )
        }
    }

    fun resolveFreeDisplayCards(
        cards: List<ComponentItem>,
        state: GlobalMinusOneState,
        availWidthDp: Float,
        fontScale: Float
    ): List<ComponentItem> {
        if (cards.isEmpty()) return emptyList()
        val columns = state.advancedConfig.gridColumns.coerceIn(8, 64)
        val safeWidth = availWidthDp.coerceAtLeast(96f)
        val stepYDp = if (state.advancedConfig.heightUnitDp > 0) {
            state.advancedConfig.heightUnitDp.toFloat()
        } else {
            (safeWidth / columns).coerceAtLeast(8f)
        }
        return measureFreeContainerChildren(
            children = cards,
            columns = columns,
            widthDp = safeWidth,
            stepYDp = stepYDp,
            configuredHeightUnitDp = state.advancedConfig.heightUnitDp,
            fontScale = fontScale
        )
    }

    fun sortCardsVisually(
        cards: List<ComponentItem>,
        layoutType: PageLayoutType,
        placementById: Map<String, PageGridPlacement>
    ): List<ComponentItem> = when (layoutType) {
        PageLayoutType.GRID -> cards.sortedWith(
            compareBy<ComponentItem> { placementById[it.id]?.row ?: Int.MAX_VALUE }
                .thenBy { placementById[it.id]?.col ?: Int.MAX_VALUE }
        )
        PageLayoutType.FREE -> cards.sortedWith(compareBy<ComponentItem> { it.y }.thenBy { it.x })
        PageLayoutType.LINEAR -> cards
    }

    fun buildVisualGridRows(
        cards: List<ComponentItem>,
        placementById: Map<String, PageGridPlacement>,
        totalRows: Int
    ): JsonArray {
        val maxPlacedRow = placementById.values.maxOfOrNull { it.row + it.spanY } ?: 0
        val effectiveRows = maxOf(totalRows, maxPlacedRow)
        val cardById = cards.associateBy { it.id }
        return buildJsonArray {
            for (rowIdx in 0 until effectiveRows) {
                val slotsInRow = placementById.values
                    .filter { p -> p.row <= rowIdx && rowIdx < p.row + p.spanY }
                    .sortedBy { it.col }
                add(buildSingleGridRowJson(rowIdx, slotsInRow, cardById))
            }
        }
    }

    private fun buildSingleGridRowJson(
        rowIdx: Int,
        slotsInRow: List<PageGridPlacement>,
        cardById: Map<String, ComponentItem>
    ): JsonObject {
        val summaryParts = ArrayList<String>(slotsInRow.size)
        val slotsJson = buildJsonArray {
            slotsInRow.forEach { p ->
                val card = cardById[p.id] ?: p.item
                val label = formatCardLabel(card)
                val colStart = p.col + 1
                val colEnd = p.col + p.spanX
                val cont = p.row < rowIdx
                val colRange = if (p.spanX > 1) "第${colStart}-${colEnd}列" else "第${colStart}列"
                summaryParts += "$colRange[$label]${if (cont) "(续占)" else ""}"
                add(buildJsonObject {
                    put("col1Based", colStart)
                    put("endCol1Based", colEnd)
                    put("cardId", card.id)
                    put("title", label)
                    put("type", card.type.name)
                    put("spanCols", p.spanX)
                    put("spanRows", p.spanY)
                    put("continuation", cont)
                })
            }
        }
        val summary = if (summaryParts.isEmpty()) "第${rowIdx + 1}行：(空行)" else "第${rowIdx + 1}行：${summaryParts.joinToString(" | ")}"
        return buildJsonObject {
            put("row1Based", rowIdx + 1)
            put("summary", summary)
            put("slots", slotsJson)
        }
    }

    fun buildFreeVisualRows(cards: List<ComponentItem>): JsonArray {
        if (cards.isEmpty()) return buildJsonArray {}
        val sorted = cards.sortedWith(compareBy<ComponentItem> { it.y }.thenBy { it.x })
        val clusters = mutableListOf<MutableList<ComponentItem>>()
        var currentMaxBottom = Int.MIN_VALUE
        sorted.forEach { card ->
            val bottom = card.y + card.h.coerceAtLeast(1)
            if (clusters.isEmpty() || card.y >= currentMaxBottom) {
                clusters += mutableListOf(card)
                currentMaxBottom = bottom
            } else {
                clusters.last() += card
                currentMaxBottom = maxOf(currentMaxBottom, bottom)
            }
        }
        return buildJsonArray {
            clusters.forEachIndexed { rowIdx, rawRow ->
                val rowCards = rawRow.sortedBy { it.x }
                val minY = rowCards.minOf { it.y }
                val maxBottom = rowCards.maxOf { it.y + it.h.coerceAtLeast(1) }
                val parts = rowCards.mapIndexed { colIdx, c -> "第${colIdx + 1}项[${formatCardLabel(c)}]" }
                add(buildJsonObject {
                    put("row1Based", rowIdx + 1)
                    put("yStart", minY)
                    put("yEnd", maxBottom)
                    put("summary", "第${rowIdx + 1}行(y=$minY..$maxBottom)：${parts.joinToString(" | ")}")
                    put("items", buildFreeRowItemsArray(rowCards))
                })
            }
        }
    }

    private fun buildFreeRowItemsArray(rowCards: List<ComponentItem>): JsonArray = buildJsonArray {
        rowCards.forEachIndexed { colIdx, c ->
            add(buildJsonObject {
                put("colOrder1Based", colIdx + 1)
                put("cardId", c.id)
                put("title", formatCardLabel(c))
                put("x", c.x)
                put("y", c.y)
                put("w", c.w)
                put("h", c.h)
            })
        }
    }

    fun buildLinearVisualRows(cards: List<ComponentItem>): JsonArray = buildJsonArray {
        cards.forEachIndexed { idx, c ->
            add(buildJsonObject {
                put("row1Based", idx + 1)
                put("cardId", c.id)
                put("title", formatCardLabel(c))
                put("posText", "第${idx + 1}行")
            })
        }
    }

    private fun formatCardLabel(card: ComponentItem): String = card.title.ifBlank { card.type.label }
}
