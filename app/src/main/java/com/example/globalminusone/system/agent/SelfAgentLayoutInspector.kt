package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.policy.MeasuredPanelLayoutMetrics
import com.example.globalminusone.data.policy.PageGridLayoutResult
import com.example.globalminusone.data.policy.PageGridPlacement
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.parseCardPresentationMode
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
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

private class InspectPageContext(
    val state: GlobalMinusOneState,
    val measured: MeasuredPanelLayoutMetrics,
    val fontScale: Float,
    val includeChildren: Boolean,
    val offset: Int,
    val limit: Int,
    val query: String = ""
)

/**
 * Computes authoritative, UI-faithful layout geometry and recursive container trees for Self-Agent
 * using [MinusOneRepository.currentMeasuredPanelLayoutMetrics] and shared layout policies so the
 * agent reads exact 1-based visual rows, columns, and nested container placements.
 */
internal object SelfAgentLayoutInspector {
    fun inspectPanelStructure(context: Context, repository: MinusOneRepository, args: JsonObject): String {
        val state = repository.state.value
        val filterPageIdx = args["pageIndex"]?.jsonPrimitive?.intOrNull
        val filterSubPanelId = args["subPanelId"]?.jsonPrimitive?.contentOrNull?.trim()
        val includeChildren = args["includeChildren"]?.jsonPrimitive?.booleanOrNull ?: true
        val offset = (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_INSPECT_LIMIT).coerceIn(1, MAX_INSPECT_LIMIT)
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val measured = repository.currentMeasuredPanelLayoutMetrics()
        val fontScale = SelfAgentVisualGridFormatter.resolveFontScale(context, measured)
        val rootAvailWidthDp = SelfAgentVisualGridFormatter.resolvePageAvailableWidthDp(
            context, state, filterSubPanelId.orEmpty(), measured
        )
        val cards = runCatchingCancellable { CustomCardPackageStore.forAppFilesDir(context.filesDir).listInstalled() }.getOrDefault(emptyList())
        val pageCtx = InspectPageContext(state, measured, fontScale, includeChildren, offset, limit, query)

        return buildJsonObject {
            put("currentPageIndex", state.currentPageIndex)
            put("layoutLocked", state.advancedConfig.layoutLocked)
            put("availablePanelWidthDp", rootAvailWidthDp.toInt())
            put("fontScale", fontScale)
            put("pages", buildPagesArray(context, pageCtx, filterPageIdx, filterSubPanelId))
            put("subPanels", buildSubPanelsArray(state))
            put("triggerSpots", buildInspectorTriggerSpotsArray(state))
            put("scenarioRulesCount", state.advancedConfig.scenarioModes.size)
            put("installedCustomCards", buildInstalledCardsArray(cards))
        }.toString()
    }

    private fun buildPagesArray(
        context: Context,
        pageCtx: InspectPageContext,
        filterIdx: Int?,
        filterSubId: String?
    ): JsonArray = buildJsonArray {
        pageCtx.state.pages.forEachIndexed { idx, page ->
            val matchIdx = filterIdx == null || idx == filterIdx
            val matchSub = filterSubId == null || page.subPanelId == filterSubId
            if (!matchIdx || !matchSub) return@forEachIndexed
            val pageAvailWidthDp = SelfAgentVisualGridFormatter.resolvePageAvailableWidthDp(
                context, pageCtx.state, page.subPanelId, pageCtx.measured
            )
            buildSinglePageJson(pageCtx, idx, page, pageAvailWidthDp, skipIfEmptyOnQuery = filterIdx == null)
                ?.let { add(it) }
        }
    }

    private fun buildSinglePageJson(
        pageCtx: InspectPageContext,
        idx: Int,
        page: PageConfig,
        availWidthDp: Float,
        skipIfEmptyOnQuery: Boolean = false
    ): JsonObject? {
        val state = pageCtx.state
        val gridLayout: PageGridLayoutResult? = if (page.layoutType == PageLayoutType.GRID) {
            arrangePageGridComponents(
                components = page.components,
                availableWidthDp = availWidthDp,
                itemSizeDp = page.gridItemSizeDp,
                itemGapDp = page.gridItemGapDp,
                gridColumns = state.advancedConfig.gridColumns,
                configuredHeightUnitDp = state.advancedConfig.heightUnitDp,
                fontScale = pageCtx.fontScale,
                columnCount = page.gridColumnCount,
                iconSizeDp = page.gridIconSizeDp,
                fillGaps = page.gridFillGaps,
                rowGapDp = page.gridRowGapDp
            )
        } else null
        val effectiveSource = if (page.layoutType == PageLayoutType.FREE) {
            SelfAgentVisualGridFormatter.resolveFreeDisplayCards(
                page.components, state, availWidthDp, pageCtx.fontScale
            )
        } else {
            page.components
        }
        val placementById = gridLayout?.placements?.associateBy { it.id }.orEmpty()
        val visualSorted = SelfAgentVisualGridFormatter.sortCardsVisually(effectiveSource, page.layoutType, placementById)
        val filteredCards = if (pageCtx.query.isBlank()) visualSorted else {
            visualSorted.filter { cardMatchesQuery(it, pageCtx.query.lowercase(java.util.Locale.ROOT)) }
        }
        if (skipIfEmptyOnQuery && pageCtx.query.isNotBlank() && filteredCards.isEmpty()) return null
        val total = filteredCards.size
        val slice = filteredCards.drop(pageCtx.offset).take(pageCtx.limit)
        val effectiveCols = gridLayout?.metrics?.columns ?: state.advancedConfig.gridColumns.coerceIn(8, 64)

        return buildJsonObject {
            put("index", idx); put("id", page.id); put("name", page.name)
            put("subPanelId", page.subPanelId); put("layoutType", page.layoutType.name)
            put("pageAvailableWidthDp", availWidthDp.toInt()); put("totalCards", total)
            put("offset", pageCtx.offset); put("limit", pageCtx.limit)
            put("truncated", pageCtx.offset + slice.size < total)
            putPageGridMetadata(state, page, gridLayout)
            putPageVisualRows(
                page.layoutType,
                if (pageCtx.query.isBlank()) visualSorted else filteredCards,
                placementById,
                gridLayout?.totalRows ?: 0
            )
            put("cards", buildJsonArray {
                slice.forEachIndexed { relIdx, card ->
                    add(
                        buildCardJson(
                            pageCtx = pageCtx, card = card, orderIdx = pageCtx.offset + relIdx,
                            layoutType = page.layoutType, placement = placementById[card.id],
                            freeCols = effectiveCols, availWidthDp = availWidthDp, depth = 0
                        )
                    )
                }
            })
        }
    }

    private fun JsonObjectBuilder.putPageVisualRows(
        layoutType: PageLayoutType,
        visualSorted: List<ComponentItem>,
        placementById: Map<String, PageGridPlacement>,
        totalRows: Int
    ) {
        when (layoutType) {
            PageLayoutType.GRID -> put(
                "visualGridRows",
                SelfAgentVisualGridFormatter.buildVisualGridRows(visualSorted, placementById, totalRows)
            )
            PageLayoutType.FREE -> put(
                "visualRows",
                SelfAgentVisualGridFormatter.buildFreeVisualRows(visualSorted)
            )
            PageLayoutType.LINEAR -> put(
                "visualRows",
                SelfAgentVisualGridFormatter.buildLinearVisualRows(visualSorted)
            )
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
        pageCtx: InspectPageContext,
        card: ComponentItem,
        orderIdx: Int,
        layoutType: PageLayoutType,
        placement: PageGridPlacement?,
        freeCols: Int,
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
            putContainerMetadata(pageCtx, card, freeCols, innerWidthDp, depth)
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
                placement?.let { p ->
                    put("col", p.col)
                    put("row", p.row)
                    put("col1Based", p.col + 1)
                    put("row1Based", p.row + 1)
                    put("spanX", p.spanX)
                    put("spanY", p.spanY)
                    put("posText", "第${p.row + 1}行 第${p.col + 1}列 (跨${p.spanX}列×${p.spanY}行)")
                }
                if (card.gridCol >= 0) put("pinnedGridCol", card.gridCol)
                if (card.gridRow >= 0) put("pinnedGridRow", card.gridRow)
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
                put("row1Based", orderIdx + 1)
                put("posText", "第${orderIdx + 1}行")
                put("autoHeight", card.autoHeight)
                put("w", card.w)
                put("h", card.h)
            }
        }
    }

    private fun JsonObjectBuilder.putCardAssociations(card: ComponentItem) {
        putCardStyleAssociations(card)
        if (card.textContent.isNotBlank()) put("textContent", card.textContent.take(120))
        if (card.packageName.isNotBlank()) put("packageName", card.packageName)
        if (card.type == ComponentType.APP_ICON) put("appLaunchMode", card.appLaunchMode.name)
        if (card.customCardId.isNotBlank()) put("customCardId", card.customCardId)
        if (card.customCardPropsJson.isNotBlank()) put("customCardPropsJson", card.customCardPropsJson)
        if (card.subPanelId.isNotBlank()) put("subPanelId", card.subPanelId)
        if (card.intentUri.isNotBlank()) put("intentUri", card.intentUri.take(180))
        if (card.widgetId >= 0) put("widgetId", card.widgetId)
    }

    private fun JsonObjectBuilder.putCardStyleAssociations(card: ComponentItem) {
        if (card.subtitle.isNotBlank()) put("subtitle", card.subtitle)
        if (!card.showTitle) put("showTitle", false)
        if (card.rotationDeg != 0) put("rotationDeg", card.rotationDeg)
        if (card.cornerRadiusDp >= 0) put("cornerRadiusDp", card.cornerRadiusDp)
        if (card.bgAlphaPercent >= 0) put("bgAlphaPercent", card.bgAlphaPercent)
        card.bgColorHex?.let { put("bgColorHex", hexLong(it)) }
        card.textColorHex?.let { put("textColorHex", hexLong(it)) }
        if (card.textAlphaPercent >= 0) put("textAlphaPercent", card.textAlphaPercent)
        if (card.orientation != com.example.globalminusone.data.ComponentOrientation.AUTO) {
            put("orientation", card.orientation.name)
        }
    }

    private fun JsonObjectBuilder.putContainerMetadata(
        pageCtx: InspectPageContext,
        card: ComponentItem,
        freeCols: Int,
        availWidthDp: Float,
        depth: Int
    ) {
        put("containerLayout", card.containerLayout.name)
        put("containerColumns", card.containerColumns)
        put("containerCompact", card.containerCompact)
        put("containerItemSizeDp", card.containerItemSizeDp)
        put("containerItemGapDp", card.containerItemGapDp)
        put("containerRowGapDp", card.containerRowGapDp)
        put("childCount", card.containerComponents.size)
        if (!pageCtx.includeChildren || depth >= MAX_CHILD_DEPTH) return
        val subPlacements = SelfAgentVisualGridFormatter.computeContainerGridPlacements(
            card, pageCtx.state, availWidthDp, pageCtx.fontScale
        )
        if (card.containerComponents.isNotEmpty()) {
            val childLayout = if (card.containerLayout == ContainerLayoutType.GRID) PageLayoutType.GRID else PageLayoutType.FREE
            val childCols = if (childLayout == PageLayoutType.GRID) card.containerColumns.coerceIn(1, 8) else freeCols
            val effectiveChildren = if (childLayout == PageLayoutType.FREE) {
                SelfAgentVisualGridFormatter.resolveFreeDisplayCards(
                    card.containerComponents, pageCtx.state, availWidthDp, pageCtx.fontScale
                )
            } else {
                card.containerComponents
            }
            val sortedChildren = SelfAgentVisualGridFormatter.sortCardsVisually(effectiveChildren, childLayout, subPlacements)
            if (childLayout == PageLayoutType.GRID) {
                val maxRow = subPlacements.values.maxOfOrNull { it.row + it.spanY } ?: 0
                put("visualGridRows", SelfAgentVisualGridFormatter.buildVisualGridRows(sortedChildren, subPlacements, maxRow))
            }
            put("children", buildJsonArray {
                sortedChildren.forEachIndexed { idx, child ->
                    add(
                        buildCardJson(
                            pageCtx = pageCtx,
                            card = child,
                            orderIdx = idx,
                            layoutType = childLayout,
                            placement = subPlacements[child.id],
                            freeCols = childCols,
                            availWidthDp = availWidthDp,
                            depth = depth + 1
                        )
                    )
                }
            })
        }
        putContainerActions(card)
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
                put("panelWidthPercent", sp.panelWidthPercent)
                put("panelHeightPercent", sp.panelHeightPercent)
                put("panelHorizontalOffsetPercent", sp.panelHorizontalOffsetPercent)
                put("panelVerticalPositionPercent", sp.panelVerticalPositionPercent)
                put("edgeMarginPercent", sp.edgeMarginPercent)
                put("inheritAppearance", sp.inheritAppearance)
                put("isDarkMode", sp.isDarkMode)
                put("panelBgColorHex", hexLong(sp.panelBgColorHex))
                put("panelBgAlphaPercent", sp.panelBgAlphaPercent)
                put("cardCornerRadiusDp", sp.cardCornerRadiusDp)
                put("hasThemeOverride", sp.themeOverride != null)
                put("hasLandscapeGeometryOverride", sp.landscapeGeometryOverride != null)
                put("openPageMode", sp.openPageMode.name)
                put("lockedOpenPageId", sp.lockedOpenPageId)
                if (sp.lastPageId.isNotBlank()) put("lastPageId", sp.lastPageId)
                put("pageCount", state.pages.count { it.subPanelId == sp.id })
            })
        }
    }

    private fun hexLong(v: Long): String = "#" + java.lang.Long.toHexString(v).uppercase(java.util.Locale.ROOT).padStart(8, '0')

    private fun cardMatchesQuery(card: ComponentItem, lowerQuery: String): Boolean {
        val directHit = listOf(
            card.title, card.subtitle, card.packageName, card.type.label,
            card.type.name, card.textContent, card.customCardId, card.intentUri
        ).any { it.lowercase(java.util.Locale.ROOT).contains(lowerQuery) }
        return directHit || card.containerComponents.any { cardMatchesQuery(it, lowerQuery) }
    }

    private fun buildInstalledCardsArray(cards: List<CustomCardInstallRecord>): JsonArray =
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

internal fun buildInspectorTriggerSpotsArray(state: GlobalMinusOneState): JsonArray = buildJsonArray {
    val synthesized = state.triggerSpots.isEmpty()
    resolveEffectiveTriggerSpots(state).forEach { sp ->
        add(buildJsonObject {
            put("id", sp.id)
            put("name", sp.name)
            put("enabled", sp.enabled)
            put("spotType", sp.spotType.name)
            put("edge", sp.edge.name)
            put("triggerWay", sp.triggerWay.name)
            put("openAnchorMode", sp.openAnchorMode.name)
            sp.landscapeBehavior?.let { put("landscapeBehavior", it.name) }
            put("bindingMode", sp.bindingMode.name)
            if (sp.boundSubPanelId.isNotBlank()) put("boundSubPanelId", sp.boundSubPanelId)
            put("synthesized", synthesized)
        })
    }
}
