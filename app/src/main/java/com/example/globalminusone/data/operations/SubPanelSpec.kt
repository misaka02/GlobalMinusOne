package com.example.globalminusone.data.operations

import androidx.compose.runtime.Immutable
import java.util.UUID
import kotlinx.serialization.Serializable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode

@Serializable
enum class SubPanelKind(val label: String) {
    CARDS("卡片页"),
    FILE_MANAGER("独立文件管理"),
    BROWSER("独立浏览器"),
    LIVE_MONITOR("实时监控"),
    APP_USAGE("使用统计"),
    AI_AGENT("AI 管家")
}

/**
 * Configuration for an isolated sub-panel reachable from a [ComponentType.SUB_PANEL_ENTRY] card.
 * Only one panel (root or active sub-panel) is ever displayed on screen at once.
 */
@Immutable
@Serializable
data class SubPanelConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "子面板",
    val kind: SubPanelKind = SubPanelKind.CARDS,
    val inheritGeometry: Boolean = true,
    val panelWidthPercent: Int = 70,
    val panelHeightPercent: Int = 100,
    val panelHorizontalOffsetPercent: Int = 0,
    val panelVerticalPositionPercent: Int = 50,
    val edgeMarginPercent: Int = 2,
    val inheritAppearance: Boolean = true,
    val isDarkMode: Boolean = false,
    val panelBgColorHex: Long = 0x00000000,
    val panelBgAlphaPercent: Int = 0,
    val cardCornerRadiusDp: Int = 8,
    val themeOverride: ThemeConfig? = null,
    val landscapeGeometryOverride: PanelGeometryOverride? = null,
    val openPageMode: PanelOpenPageMode = PanelOpenPageMode.LAST_VISITED,
    val lockedOpenPageId: String = "",
    val lastPageId: String = ""
)

/** Loop-safe navigation stack across nested sub-panels (`emptyList()` = main panel). */
@Immutable
data class SubPanelNavStack(val stack: List<String> = emptyList()) {
    val currentId: String? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    fun push(
        subPanelId: String,
        validIds: Set<String>,
        maxDepth: Int = MAX_SUB_PANEL_DEPTH
    ): SubPanelNavStack {
        if (subPanelId.isBlank() || subPanelId !in validIds) return this
        val existingIdx = stack.indexOf(subPanelId)
        // Jumping to an ancestor unwinds back to that panel instead of creating a cycle.
        if (existingIdx >= 0) return SubPanelNavStack(stack.subList(0, existingIdx + 1))
        if (stack.size >= maxDepth.coerceAtLeast(1)) return this
        return SubPanelNavStack(stack + subPanelId)
    }

    fun pop(): SubPanelNavStack =
        if (stack.isEmpty()) this else SubPanelNavStack(stack.dropLast(1))

    fun pruneMissing(validIds: Set<String>): SubPanelNavStack {
        val kept = stack.filter { it in validIds }
        return if (kept.size == stack.size) this else SubPanelNavStack(kept)
    }

    companion object {
        const val MAX_SUB_PANEL_DEPTH = 6
    }
}

/** Projects [subPanel]'s geometry and appearance overrides onto [mainTheme] when inside it. */
@Suppress("UNUSED_PARAMETER")
fun resolveSubPanelTheme(
    mainTheme: ThemeConfig,
    subPanel: SubPanelConfig,
    isLandscape: Boolean = false,
    isLargeScreen: Boolean = false
): ThemeConfig {
    val baseAppearance = when {
        subPanel.inheritAppearance -> mainTheme
        subPanel.themeOverride != null -> if (subPanel.inheritGeometry) {
            subPanel.themeOverride.copy(
                panelWidthPercent = mainTheme.panelWidthPercent,
                panelHeightPercent = mainTheme.panelHeightPercent,
                panelHorizontalOffsetPercent = mainTheme.panelHorizontalOffsetPercent,
                panelVerticalPositionPercent = mainTheme.panelVerticalPositionPercent,
                edgeMarginPercent = mainTheme.edgeMarginPercent,
                ignoreLargeScreenWidthCap = mainTheme.ignoreLargeScreenWidthCap,
                landscapeGeometryOverride = mainTheme.landscapeGeometryOverride
            )
        } else {
            subPanel.themeOverride
        }
        else -> resolveSubPanelAppearanceTheme(mainTheme, mainTheme, subPanel)
    }
    val landscapeOverride = subPanel.landscapeGeometryOverride?.normalized()
    val withLandscape = if (landscapeOverride != null) {
        baseAppearance.copy(landscapeGeometryOverride = landscapeOverride)
    } else {
        baseAppearance
    }
    return when {
        isLandscape && landscapeOverride != null ->
            landscapeOverride.applyTo(withLandscape)
        !subPanel.inheritGeometry -> withLandscape.copy(
            panelWidthPercent = subPanel.panelWidthPercent.coerceIn(10, 100),
            panelHeightPercent = subPanel.panelHeightPercent.coerceIn(15, 100),
            panelHorizontalOffsetPercent = subPanel.panelHorizontalOffsetPercent.coerceIn(0, 80),
            panelVerticalPositionPercent = subPanel.panelVerticalPositionPercent.coerceIn(0, 100),
            edgeMarginPercent = subPanel.edgeMarginPercent.coerceIn(0, 20)
        )
        isLandscape && withLandscape.landscapeGeometryOverride != null ->
            withLandscape.landscapeGeometryOverride.applyTo(withLandscape)
        else -> withLandscape
    }
}

private fun shouldAlignSubPanelCardColors(
    dark: Boolean,
    mainTheme: ThemeConfig,
    geom: ThemeConfig
): Boolean = dark != mainTheme.isDarkMode ||
    (mainTheme.followSystemDark && !com.example.globalminusone.data.policy.isCustomCardBgHex(geom.defaultCardBgColorHex))

private fun resolveSubPanelAppearanceTheme(
    geom: ThemeConfig,
    mainTheme: ThemeConfig,
    subPanel: SubPanelConfig
): ThemeConfig {
    val alpha = subPanel.panelBgAlphaPercent.coerceIn(0, 100)
    val fallbackBg = if (subPanel.isDarkMode) 0xFF14171DL else 0xFFF2F3F5L
    val panelBgHex = if (subPanel.panelBgColorHex == 0L && alpha > 0) fallbackBg else subPanel.panelBgColorHex
    val dark = subPanel.isDarkMode
    val align = shouldAlignSubPanelCardColors(dark, mainTheme, geom)
    val alignedCardBg = if (dark) 0xFF1E222BL else 0xFFFFFFFFL
    val alignedText = if (dark) 0xFFF5F7FAL else 0xFF1F2329L
    val alignedTitle = if (dark) 0xFFFFFFFFL else 0xFF1F2329L
    return geom.copy(
        isDarkMode = dark,
        followSystemDark = false,
        panelBgColorHex = panelBgHex,
        panelBgAlphaPercent = alpha,
        cardCornerRadiusDp = subPanel.cardCornerRadiusDp.coerceIn(0, 32),
        defaultCardBgColorHex = if (align) alignedCardBg else geom.defaultCardBgColorHex,
        defaultTextColorHex = if (align) alignedText else geom.defaultTextColorHex,
        titleColorHex = if (align) alignedTitle else geom.titleColorHex
    )
}

/** Captures geometry edits into [subPanel] and detaches inheritance so main panel is untouched. */
fun applyGeometryToSubPanel(
    subPanel: SubPanelConfig,
    editedTheme: ThemeConfig,
    isPhoneLandscape: Boolean = false
): SubPanelConfig {
    if (isPhoneLandscape) {
        val override = PanelGeometryOverride(
            panelWidthPercent = editedTheme.panelWidthPercent,
            panelHeightPercent = editedTheme.panelHeightPercent,
            panelHorizontalOffsetPercent = editedTheme.panelHorizontalOffsetPercent,
            panelVerticalPositionPercent = editedTheme.panelVerticalPositionPercent,
            edgeMarginPercent = editedTheme.edgeMarginPercent
        ).normalized()
        return subPanel.copy(
            landscapeGeometryOverride = override,
            themeOverride = subPanel.themeOverride?.copy(landscapeGeometryOverride = override)
        )
    }
    val w = editedTheme.panelWidthPercent.coerceIn(10, 100)
    val h = editedTheme.panelHeightPercent.coerceIn(15, 100)
    val hOff = editedTheme.panelHorizontalOffsetPercent.coerceIn(0, 80)
    val vPos = editedTheme.panelVerticalPositionPercent.coerceIn(0, 100)
    val margin = editedTheme.edgeMarginPercent.coerceIn(0, 20)
    return subPanel.copy(
        inheritGeometry = false,
        panelWidthPercent = w,
        panelHeightPercent = h,
        panelHorizontalOffsetPercent = hOff,
        panelVerticalPositionPercent = vPos,
        edgeMarginPercent = margin,
        themeOverride = subPanel.themeOverride?.copy(
            panelWidthPercent = w,
            panelHeightPercent = h,
            panelHorizontalOffsetPercent = hOff,
            panelVerticalPositionPercent = vPos,
            edgeMarginPercent = margin
        )
    )
}

private fun cloneComponentsForSubPanel(items: List<ComponentItem>, newId: () -> String): List<ComponentItem> =
    items.map { item ->
        item.copy(
            id = newId(),
            containerActions = item.containerActions.map { it.copy(id = newId()) },
            containerComponents = cloneComponentsForSubPanel(item.containerComponents, newId)
        )
    }

/** Pure state operations for sub-panel CRUD, keeping lock and transaction boundaries in [MinusOneRepository]. */
internal object SubPanelOperations {
    fun create(
        current: GlobalMinusOneState,
        name: String,
        inheritGeometry: Boolean,
        defaultLayout: PageLayoutType,
        newId: () -> String
    ): Pair<GlobalMinusOneState, SubPanelConfig>? {
        if (current.advancedConfig.layoutLocked || current.subPanels.size >= 64) return null
        val subPanelId = newId()
        val cleanName = name.trim().ifBlank { "子面板 ${current.subPanels.size + 1}" }
        val sp = SubPanelConfig(
            id = subPanelId,
            name = cleanName,
            inheritGeometry = inheritGeometry,
            panelWidthPercent = current.themeConfig.panelWidthPercent,
            panelHeightPercent = current.themeConfig.panelHeightPercent,
            panelHorizontalOffsetPercent = current.themeConfig.panelHorizontalOffsetPercent,
            panelVerticalPositionPercent = current.themeConfig.panelVerticalPositionPercent,
            edgeMarginPercent = current.themeConfig.edgeMarginPercent,
            isDarkMode = current.themeConfig.isDarkMode,
            panelBgColorHex = current.themeConfig.panelBgColorHex,
            panelBgAlphaPercent = current.themeConfig.panelBgAlphaPercent,
            cardCornerRadiusDp = current.themeConfig.cardCornerRadiusDp
        )
        val initialPage = PageOperations.createPage(defaultLayout, cleanName, 1, subPanelId, newId)
        val updated = current.copy(subPanels = current.subPanels + sp, pages = current.pages + initialPage)
        return updated to sp
    }

    fun createIndependentPanel(
        current: GlobalMinusOneState,
        name: String,
        cloneMainPages: Boolean,
        cloneMainTheme: Boolean,
        defaultLayout: PageLayoutType,
        newId: () -> String
    ): Pair<GlobalMinusOneState, SubPanelConfig>? {
        if (current.advancedConfig.layoutLocked || current.subPanels.size >= 64) return null
        val subPanelId = newId()
        val cleanName = name.trim().ifBlank { "独立面板 ${current.subPanels.size + 1}" }
        val theme = current.themeConfig
        val sp = SubPanelConfig(
            id = subPanelId,
            name = cleanName,
            inheritGeometry = false,
            panelWidthPercent = theme.panelWidthPercent,
            panelHeightPercent = theme.panelHeightPercent,
            panelHorizontalOffsetPercent = theme.panelHorizontalOffsetPercent,
            panelVerticalPositionPercent = theme.panelVerticalPositionPercent,
            edgeMarginPercent = theme.edgeMarginPercent,
            inheritAppearance = !cloneMainTheme,
            isDarkMode = theme.isDarkMode,
            panelBgColorHex = theme.panelBgColorHex,
            panelBgAlphaPercent = theme.panelBgAlphaPercent,
            cardCornerRadiusDp = theme.cardCornerRadiusDp,
            themeOverride = if (cloneMainTheme) theme else null,
            landscapeGeometryOverride = theme.landscapeGeometryOverride
        )
        val clonedPages: List<PageConfig> = if (cloneMainPages) {
            current.pages.filter { it.subPanelId.isEmpty() }.map { page ->
                page.copy(
                    id = newId(),
                    subPanelId = subPanelId,
                    components = cloneComponentsForSubPanel(page.components, newId)
                )
            }
        } else {
            emptyList()
        }
        val ownedPages = clonedPages.ifEmpty {
            listOf(PageOperations.createPage(defaultLayout, cleanName, 1, subPanelId, newId))
        }
        val updated = current.copy(subPanels = current.subPanels + sp, pages = current.pages + ownedPages)
        return updated to sp
    }

    fun update(
        current: GlobalMinusOneState,
        subPanelId: String,
        transform: (SubPanelConfig) -> SubPanelConfig
    ): GlobalMinusOneState? {
        if (current.advancedConfig.layoutLocked) return null
        val idx = current.subPanels.indexOfFirst { it.id == subPanelId }
        if (idx < 0) return null
        val next = transform(current.subPanels[idx]).copy(id = subPanelId)
        val list = current.subPanels.toMutableList().apply { this[idx] = next }
        return current.copy(subPanels = list)
    }

    fun delete(current: GlobalMinusOneState, subPanelId: String): GlobalMinusOneState? {
        if (subPanelId.isBlank() || current.advancedConfig.layoutLocked) return null
        if (current.subPanels.none { it.id == subPanelId }) return null
        val remainingPages = current.pages.filterNot { it.subPanelId == subPanelId }
        if (remainingPages.none { it.subPanelId.isEmpty() }) return null
        fun pruneEntries(items: List<ComponentItem>): List<ComponentItem> = items
            .filterNot { it.type == ComponentType.SUB_PANEL_ENTRY && it.subPanelId == subPanelId }
            .map { it.copy(containerComponents = pruneEntries(it.containerComponents)) }
        val cleanedPages = remainingPages.map { it.copy(components = pruneEntries(it.components)) }
        val cleanedSpots = current.triggerSpots.map { spot ->
            if (spot.boundSubPanelId == subPanelId) {
                spot.copy(
                    bindingMode = TriggerSpotBindingMode.SHARED_MAIN,
                    boundSubPanelId = "",
                    initialPageId = ""
                )
            } else {
                spot
            }
        }
        val activePage = current.pages.getOrNull(current.currentPageIndex)
        val nextPageIndex = if (activePage != null && activePage.subPanelId != subPanelId) {
            var keptBefore = 0
            for (i in 0 until current.currentPageIndex) {
                if (current.pages[i].subPanelId != subPanelId) keptBefore++
            }
            keptBefore
        } else {
            cleanedPages.indexOfFirst { it.subPanelId.isEmpty() }.coerceAtLeast(0)
        }
        return current.copy(
            subPanels = current.subPanels.filterNot { it.id == subPanelId },
            pages = cleanedPages,
            triggerSpots = cleanedSpots,
            currentPageIndex = nextPageIndex,
            selectedComponentId = null
        )
    }
}
