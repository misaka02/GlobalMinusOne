package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.policy.PageGridLayoutResult
import com.example.globalminusone.data.policy.PageGridPlacement
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.parseCardPresentationMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val DEFAULT_INSPECT_LIMIT = 60
private const val MAX_INSPECT_LIMIT = 120
private const val MAX_CHILD_DEPTH = 4

/**
 * Computes authoritative, UI-faithful layout geometry and recursive container trees for Self-Agent
 * using [computePageGridLayout] and display metrics so the agent never misreads rows, columns, or positions.
 */
internal object SelfAgentLayoutInspector {
    fun inspectPanelStructure(context: Context, repository: MinusOneRepository, args: JsonObject): String {
        val state = repository.state.value
        val filterPageIdx = args["pageIndex"]?.jsonPrimitive?.intOrNull
        val filterSubPanelId = args["subPanelId"]?.jsonPrimitive?.contentOrNull?.trim()
        val includeChildren = args["includeChildren"]?.jsonPrimitive?.booleanOrNull ?: true
        val offset = (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_INSPECT_LIMIT).coerceIn(1, MAX_INSPECT_LIMIT)
        val availWidthDp = computeAvailablePanelWidthDp(context, state, filterSubPanelId)
        val cards = runCatching { CustomCardPackageStore.forAppFilesDir(context.filesDir).listInstalled() }.getOrDefault(emptyList())

        return buildJsonObject {
            put("currentPageIndex", state.currentPageIndex)
            put("layoutLocked", state.advancedConfig.layoutLocked)
            put("availablePanelWidthDp", availWidthDp.toInt())
            put("pages", buildPagesArray(state, filterPageIdx, filterSubPanelId, includeChildren, offset, limit, availWidthDp))
            put("subPanels", buildSubPanelsArray(state))
            put("scenarioRulesCount", state.advancedConfig.scenarioModes.size)
            put("installedCustomCards", buildInstalledCardsArray(cards))
        }.toString()
    }

    private fun computeAvailablePanelWidthDp(context: Context, state: GlobalMinusOneState, subPanelId: String?): Float {
        val dm = context.resources.displayMetrics
        val density = dm.density.takeIf { it > 0f } ?: 3f
        val screenWidthDp = (dm.widthPixels / density).coerceAtLeast(320f)
        val sp = subPanelId?.takeIf { it.isNotEmpty() }?.let { id -> state.subPanels.firstOrNull { it.id == id } }
        val theme = if (sp != null) resolveSubPanelTheme(state.themeConfig, sp) else state.themeConfig
        return (screenWidthDp * theme.panelWidthPercent.coerceIn(30, 100) / 100f - 20f).coerceAtLeast(120f)
    }

    private fun buildPagesArray(
        state: GlobalMinusOneState,
        filterIdx: Int?,
        filterSubId: String?,
        includeChildren: Boolean,
        offset: Int,
        limit: Int,
        availWidthDp: Float
    ): JsonArray = buildJsonArray {
        state.pages.forEachIndexed { idx, page ->
            val matchIdx = filterIdx == null || idx == filterIdx
            val matchSub = filterSubId == null || page.subPanelId == filterSubId
            if (!matchIdx || !matchSub) return@forEachIndexed
            add(buildSinglePageJson(state, idx, page, includeChildren, offset, limit, availWidthDp))
        }
    }

    private fun buildSinglePageJson(
        state: GlobalMinusOneState,
        idx: Int,
        page: PageConfig,
        includeChildren: Boolean,
        offset: Int,
        limit: Int,
        availWidthDp: Float
    ): JsonObject {
        val gridLayout: PageGridLayoutResult? = if (page.layoutType == PageLayoutType.GRID) {
            arrangePageGridComponents(
                components = page.components,
                availableWidthDp = availWidthDp,
                itemSizeDp = page.gridItemSizeDp,
                itemGapDp = page.gridItemGapDp,
                gridColumns = state.advancedConfig.gridColumns,
                configuredHeightUnitDp = state.advancedConfig.heightUnitDp,
                columnCount = page.gridColumnCount,
                iconSizeDp = page.gridIconSizeDp,
                fillGaps = page.gridFillGaps,
                rowGapDp = page.gridRowGapDp
            )
        } else null
        val placementById = gridLayout?.placements?.associateBy { it.id }.orEmpty()
        val total = page.components.size
        val slice = page.components.drop(offset).take(limit)
        return buildJsonObject {
            put("index", idx)
            put("id", page.id)
            put("name", page.name)
            put("subPanelId", page.subPanelId)
            put("layoutType", page.layoutType.name)
            put("totalCards", total)
            put("offset", offset)
            put("limit", limit)
            put("truncated", offset + slice.size < total)
            putPageGridMetadata(state, page, gridLayout)
            val effectiveCols = gridLayout?.metrics?.columns ?: state.advancedConfig.gridColumns.coerceIn(8, 64)
            put("cards", buildJsonArray {
                slice.forEachIndexed { relIdx, card ->
                    add(
                        buildCardJson(
                            card = card,
                            orderIdx = offset + relIdx,
                            layoutType = page.layoutType,
                            placement = placementById[card.id],
                            freeCols = effectiveCols,
                            includeChildren = includeChildren,
                            availWidthDp = availWidthDp,
                            depth = 0
                        )
                    )
                }
            })
        }
    }

    private fun JsonObjectBuilder.putPageGridMetadata(
        state: GlobalMinusOneState,
        page: PageConfig,
        gridLayout: PageGridLayoutResult?
    ) {
        if (gridLayout != null) {
            put("configuredColumns", page.gridColumnCount)
            put("effectiveColumns", gridLayout.metrics.columns)
            put("totalRows", gridLayout.totalRows)
            put("gridRowCount", page.gridRowCount)
            put("gridAutoRows", page.gridAutoRows)
            put("gridFillGaps", page.gridFillGaps)
            put("gridItemSizeDp", page.gridItemSizeDp)
            put("gridItemGapDp", gridLayout.metrics.itemGapDp)
            put("effectiveRowGapDp", gridLayout.metrics.rowGapDp)
            put("gridIconSizeDp", gridLayout.metrics.iconRenderSizeDp)
        } else if (page.layoutType == PageLayoutType.FREE) {
            put("freeGridColumns", state.advancedConfig.gridColumns)
        }
    }

    private fun buildCardJson(
        card: ComponentItem,
        orderIdx: Int,
        layoutType: PageLayoutType,
        placement: PageGridPlacement?,
        freeCols: Int,
        includeChildren: Boolean,
        availWidthDp: Float,
        depth: Int
    ): JsonObject = buildJsonObject {
        put("id", card.id)
        put("type", card.type.name)
        put("typeLabel", card.type.label)
        put("title", card.title)
        put("presentationMode", parseCardPresentationMode(card)?.name ?: "INLINE_CARD")
        putCardGeometry(card, orderIdx, layoutType, placement, freeCols)
        putCardAssociations(card)
        if (card.containerComponents.isNotEmpty() || card.containerActions.isNotEmpty()) {
            val cols = freeCols.coerceAtLeast(1)
            val cardWidthDp = when (layoutType) {
                PageLayoutType.GRID -> {
                    val spanX = (placement?.spanX ?: card.gridSpanX.coerceAtLeast(1)).coerceIn(1, cols)
                    availWidthDp * (spanX.toFloat() / cols)
                }
                PageLayoutType.FREE -> availWidthDp * (card.w.coerceIn(1, cols).toFloat() / cols)
                PageLayoutType.LINEAR -> availWidthDp
            }
            val innerWidthDp = (cardWidthDp - 16f).coerceAtLeast(96f)
            putContainerMetadata(card, includeChildren, freeCols, innerWidthDp, depth)
        }
    }

    private fun JsonObjectBuilder.putCardGeometry(
        card: ComponentItem,
        orderIdx: Int,
        layoutType: PageLayoutType,
        placement: PageGridPlacement?,
        freeCols: Int
    ) {
        when (layoutType) {
            PageLayoutType.GRID -> {
                val p = placement
                if (p != null) {
                    put("col", p.col)
                    put("row", p.row)
                    put("col1Based", p.col + 1)
                    put("row1Based", p.row + 1)
                    put("spanX", p.spanX)
                    put("spanY", p.spanY)
                    put("posText", "第${p.row + 1}行 第${p.col + 1}列 (跨${p.spanX}列×${p.spanY}行)")
                }
                put("configuredGridCol", card.gridCol)
                put("configuredGridRow", card.gridRow)
                put("configuredGridSpanX", card.gridSpanX)
                put("configuredGridSpanY", card.gridSpanY)
                put("isFullRow", card.gridSpanX >= GRID_SPAN_FULL_ROW)
            }
            PageLayoutType.FREE -> {
                put("x", card.x)
                put("y", card.y)
                put("w", card.w)
                put("h", card.h)
                put("posText", "x=${card.x}..${card.x + card.w}, y=${card.y}..${card.y + card.h} (共${freeCols}列)")
            }
            PageLayoutType.LINEAR -> {
                put("orderIndex", orderIdx)
                put("autoHeight", card.autoHeight)
                put("w", card.w)
                put("h", card.h)
            }
        }
    }

    private fun JsonObjectBuilder.putCardAssociations(card: ComponentItem) {
        if (card.packageName.isNotBlank()) put("packageName", card.packageName)
        if (card.customCardId.isNotBlank()) put("customCardId", card.customCardId)
        if (card.customCardPropsJson.isNotBlank()) put("customCardPropsJson", card.customCardPropsJson)
        if (card.subPanelId.isNotBlank()) put("subPanelId", card.subPanelId)
        if (card.intentUri.isNotBlank()) put("intentUri", card.intentUri.take(180))
        if (card.widgetId >= 0) put("widgetId", card.widgetId)
    }

    private fun JsonObjectBuilder.putContainerMetadata(
        card: ComponentItem,
        includeChildren: Boolean,
        freeCols: Int,
        availWidthDp: Float,
        depth: Int
    ) {
        put("containerLayout", card.containerLayout.name)
        put("containerColumns", card.containerColumns)
        put("containerItemSizeDp", card.containerItemSizeDp)
        put("containerItemGapDp", card.containerItemGapDp)
        put("childCount", card.containerComponents.size)
        if (!includeChildren || depth >= MAX_CHILD_DEPTH) return
        val subPlacements = computeContainerSubPlacements(card, availWidthDp)
        if (card.containerComponents.isNotEmpty()) {
            val childLayout = if (card.containerLayout == ContainerLayoutType.GRID) PageLayoutType.GRID else PageLayoutType.FREE
            val childCols = if (childLayout == PageLayoutType.GRID) card.containerColumns.coerceIn(1, 12) else freeCols
            put("children", buildJsonArray {
                card.containerComponents.forEachIndexed { idx, child ->
                    add(
                        buildCardJson(
                            card = child,
                            orderIdx = idx,
                            layoutType = childLayout,
                            placement = subPlacements[child.id],
                            freeCols = childCols,
                            includeChildren = true,
                            availWidthDp = availWidthDp,
                            depth = depth + 1
                        )
                    )
                }
            })
        }
        putContainerActions(card)
    }

    private fun computeContainerSubPlacements(
        card: ComponentItem,
        availWidthDp: Float
    ): Map<String, PageGridPlacement> {
        if (card.containerLayout != ContainerLayoutType.GRID || card.containerComponents.isEmpty()) {
            return emptyMap()
        }
        return arrangePageGridComponents(
            components = card.containerComponents,
            availableWidthDp = availWidthDp.coerceAtLeast(96f),
            itemSizeDp = card.containerItemSizeDp.takeIf { it > 0 } ?: 54,
            itemGapDp = card.containerItemGapDp.takeIf { it >= 0 } ?: 6,
            columnCount = card.containerColumns.coerceIn(1, 12)
        ).placements.associateBy { it.id }
    }

    private fun JsonObjectBuilder.putContainerActions(card: ComponentItem) {
        if (card.containerActions.isEmpty()) return
        put("containerActions", buildJsonArray {
            card.containerActions.forEach { qa ->
                add(buildJsonObject {
                    put("id", qa.id); put("title", qa.title)
                    if (qa.packageName.isNotBlank()) put("packageName", qa.packageName)
                    if (qa.gridCol >= 0 || qa.gridRow >= 0) { put("gridCol", qa.gridCol); put("gridRow", qa.gridRow) }
                })
            }
        })
    }

    private fun buildSubPanelsArray(state: GlobalMinusOneState): JsonArray = buildJsonArray {
        state.subPanels.forEach { sp ->
            add(buildJsonObject {
                put("id", sp.id)
                put("name", sp.name)
                put("kind", sp.kind.name)
                put("inheritGeometry", sp.inheritGeometry)
                put("inheritAppearance", sp.inheritAppearance)
                put("pageCount", state.pages.count { it.subPanelId == sp.id })
            })
        }
    }

    private fun buildInstalledCardsArray(cards: List<com.example.globalminusone.data.customcard.CustomCardInstallRecord>): JsonArray =
        buildJsonArray {
            cards.forEach { r ->
                add(buildJsonObject {
                    put("id", r.manifest.id)
                    put("name", r.manifest.name)
                    put("runtime", r.manifest.runtime.name)
                    put("enabled", r.meta.enabled)
                    if (r.meta.lastError.isNotBlank()) put("lastError", r.meta.lastError)
                })
            }
        }
}
