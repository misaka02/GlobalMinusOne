package com.example.globalminusone.data.backup

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.flattenComponents
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.ScreenLayoutProfile
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.policy.resolveEffectiveGeometryTheme
import com.example.globalminusone.data.policy.resolvePanelAnchorBounds
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable
enum class BackupExportMode(val label: String) {
    FULL("完整备份（全部页面 + 设置 + 浏览器 + 方案）"),
    SELECTED_PAGES("仅导出选定页面布局"),
    SETTINGS_ONLY("仅导出主题外观与手势配置")
}

enum class PageImportMode(val label: String) {
    REPLACE_ALL("整套替换全部页面"),
    APPEND("追加到当前面板末尾"),
    REPLACE_CURRENT("替换当前正在编辑的页面")
}

@Immutable
@Serializable
data class BackupSourceSummary(
    val panelWidthPercent: Int = 70, val panelHeightPercent: Int = 100, val gridColumns: Int = 32,
    val exportMode: String = "FULL", val includesBrowserData: Boolean? = null, val includesProfiles: Boolean? = null,
    val sourceWidthDp: Int = 0, val sourceHeightDp: Int = 0, val sourceSmallestWidthDp: Int = 0,
    val sourceDensity: Float = 0f, val sourceFormFactor: String = "", val sourceOrientation: String = "",
    val panelHorizontalOffsetPercent: Int = 0, val panelVerticalPositionPercent: Int = 50,
    val edgeMarginPercent: Int = 0, val defaultShowSide: String = "",
    val sourcePanelWidthDp: Int = 0, val sourcePanelHeightDp: Int = 0
)

@Immutable
data class BackupImportSelection(
    val importThemeAndPanel: Boolean = true,
    val importTriggersAndBall: Boolean = true,
    val importBrowserData: Boolean = true,
    val importProfiles: Boolean = true,
    val importCustomCards: Boolean = true,
    val includeCustomCardStorage: Boolean = true,
    val selectedPageIds: Set<String> = emptySet(),
    val pageImportMode: PageImportMode = PageImportMode.REPLACE_ALL,
    val customCardIdsFilter: Set<String>? = null,
    val applySourcePanelGeometry: Boolean = false,
    val restoreFullUserData: Boolean = false,
    val importCompanionSettings: Boolean = true,
    val importAiSessions: Boolean = false,
    val crossFormFactorMode: BackupCrossFormFactorMode = BackupCrossFormFactorMode.EXACT_CLONE,
    val skipMissingApps: Boolean = false,
    val skipInvalidWidgets: Boolean = false
)

/**
 * Distinguishes settings-only ZIP templates (which carry a synthetic placeholder page)
 * from legacy raw JSON files (`configurationOnly = true` with `exportSummary = null`).
 */
fun NativeBackupPayload.isSettingsOnlyExport(): Boolean =
    exportSummary?.exportMode == BackupExportMode.SETTINGS_ONLY.name

fun NativeBackupPayload.isFullBackupExport(): Boolean =
    exportSummary == null || exportSummary.exportMode == BackupExportMode.FULL.name

fun NativeBackupPayload.includesBrowserData(): Boolean {
    if (isSettingsOnlyExport() || !isFullBackupExport()) return false
    exportSummary?.includesBrowserData?.let { return it }
    if (configurationOnly) return false
    return true
}

fun NativeBackupPayload.includesProfiles(): Boolean {
    if (isSettingsOnlyExport() || !isFullBackupExport()) return false
    exportSummary?.includesProfiles?.let { return it }
    return true
}

fun BackupImportSelection.sanitizeForPayload(payload: NativeBackupPayload): BackupImportSelection {
    val allowBrowser = importBrowserData && payload.includesBrowserData()
    val allowProfiles = importProfiles && payload.includesProfiles()
    return when {
        payload.isSettingsOnlyExport() -> copy(
            selectedPageIds = emptySet(), importBrowserData = allowBrowser,
            importProfiles = allowProfiles, restoreFullUserData = false
        )
        !payload.isFullBackupExport() -> copy(
            importBrowserData = allowBrowser, importProfiles = allowProfiles, restoreFullUserData = false
        )
        else -> copy(importBrowserData = allowBrowser, importProfiles = allowProfiles)
    }
}

private fun sanitizeShellComponents(items: List<ComponentItem>): List<ComponentItem> =
    items.map { item ->
        val updatedChild = if (item.containerComponents.isEmpty()) item.containerComponents
        else sanitizeShellComponents(item.containerComponents)
        val nextIntentUri = if (item.type == ComponentType.SHELL_COMMAND) {
            val spec = ShellCommandSpec.fromComponent(item)
            if (spec.mode != ShellExecutionMode.NORMAL && !spec.requireConfirm) {
                spec.copy(requireConfirm = true).encodeToIntentUri()
            } else item.intentUri
        } else item.intentUri
        item.copy(intentUri = nextIntentUri, containerComponents = updatedChild)
    }

/** Forces explicit user confirmation on privileged Root/Shizuku shell cards imported from external archives. */
fun sanitizeExternalBackupShellCards(state: GlobalMinusOneState): GlobalMinusOneState {
    val sanitizedPages = state.pages.map { p -> p.copy(components = sanitizeShellComponents(p.components)) }
    val sanitizedLibrary = state.subPanelLibrary.map { tpl ->
        tpl.copy(pages = tpl.pages.map { p -> p.copy(components = sanitizeShellComponents(p.components)) })
    }
    val sanitizedProfiles = NativeBackupCodec.transformProfileSnapshots(
        state.profiles,
        contextTag = "sanitizeExternalBackupShellCards"
    ) { decoded ->
        decoded.copy(
            pages = decoded.pages.map { p -> p.copy(components = sanitizeShellComponents(p.components)) },
            subPanelLibrary = decoded.subPanelLibrary.map { tpl ->
                tpl.copy(pages = tpl.pages.map { p -> p.copy(components = sanitizeShellComponents(p.components)) })
            }
        )
    }
    return state.copy(pages = sanitizedPages, subPanelLibrary = sanitizedLibrary, profiles = sanitizedProfiles)
}

@Immutable
data class BackupCompatibilityIssue(val title: String, val detail: String)

fun buildBackupSourceSummary(
    state: GlobalMinusOneState,
    mode: BackupExportMode,
    hostProfile: ScreenLayoutProfile? = null,
    hostDensity: Float = 0f
): BackupSourceSummary {
    val activeTheme = if (hostProfile != null) {
        resolveEffectiveGeometryTheme(state.themeConfig, hostProfile.isLandscape, hostProfile.isLargeScreen)
    } else state.themeConfig
    val base = BackupSourceSummary(
        panelWidthPercent = activeTheme.panelWidthPercent, panelHeightPercent = activeTheme.panelHeightPercent,
        gridColumns = state.advancedConfig.gridColumns, exportMode = mode.name,
        includesBrowserData = mode == BackupExportMode.FULL, includesProfiles = mode == BackupExportMode.FULL,
        sourceDensity = if (hostDensity.isFinite() && hostDensity > 0f) hostDensity else 0f,
        panelHorizontalOffsetPercent = activeTheme.panelHorizontalOffsetPercent,
        panelVerticalPositionPercent = activeTheme.panelVerticalPositionPercent,
        edgeMarginPercent = activeTheme.edgeMarginPercent,
        defaultShowSide = state.triggerConfig.defaultShowSide.name
    )
    if (hostProfile == null) return base
    val anchor = when (state.triggerConfig.defaultShowSide) {
        ShowSideMode.BOTTOM -> PanelAnchor.BOTTOM
        ShowSideMode.RIGHT -> PanelAnchor.RIGHT
        else -> PanelAnchor.LEFT
    }
    val boundsDp = if (hostProfile.widthDp > 0f && hostProfile.heightDp > 0f) {
        resolvePanelAnchorBounds(
            PanelGeometryInput(
                hostProfile.widthDp, hostProfile.heightDp, state.themeConfig, anchor, 1f,
                hostProfile.smallestWidthDp, hostProfile.isLandscape, hostProfile.isLargeScreen
            )
        )
    } else null
    return base.copy(
        sourceWidthDp = hostProfile.widthDp.roundToInt(),
        sourceHeightDp = hostProfile.heightDp.roundToInt(),
        sourceSmallestWidthDp = hostProfile.smallestWidthDp.roundToInt(),
        sourceFormFactor = hostProfile.formFactor.name,
        sourceOrientation = if (hostProfile.isLandscape) "LANDSCAPE" else "PORTRAIT",
        sourcePanelWidthDp = boundsDp?.width?.roundToInt() ?: 0,
        sourcePanelHeightDp = boundsDp?.height?.roundToInt() ?: 0
    )
}

/** Minimal host layout dimensions required for backup compatibility checks without copying full state. */
data class BackupHostDimensions(
    val panelWidthPercent: Int,
    val panelHeightPercent: Int,
    val gridColumns: Int,
    val pageCount: Int = 1
)

/** Detects layout/dimension mismatches between imported backup and the host device's panel settings. */
fun analyzeBackupCompatibility(
    incoming: GlobalMinusOneState,
    current: GlobalMinusOneState,
    selectedPageIds: Set<String> = emptySet()
): List<BackupCompatibilityIssue> = analyzeBackupCompatibility(
    incoming = incoming,
    host = BackupHostDimensions(
        panelWidthPercent = current.themeConfig.panelWidthPercent,
        panelHeightPercent = current.themeConfig.panelHeightPercent,
        gridColumns = current.advancedConfig.gridColumns,
        pageCount = current.pages.size
    ),
    selectedPageIds = selectedPageIds
)

/** Detects layout/dimension mismatches using narrow host dimension values (zero full-state allocation). */
fun analyzeBackupCompatibility(
    incoming: GlobalMinusOneState,
    host: BackupHostDimensions,
    selectedPageIds: Set<String> = emptySet()
): List<BackupCompatibilityIssue> {
    val issues = mutableListOf<BackupCompatibilityIssue>()
    val inW = incoming.themeConfig.panelWidthPercent
    val curW = host.panelWidthPercent
    if (abs(inW - curW) >= 10) {
        issues += BackupCompatibilityIssue(
            title = "面板宽度差异较大",
            detail = "备份面板宽度为 ${inW}%（当前 ${curW}%），直接保留当前尺寸时部分卡片或文字可能折行/挤压。"
        )
    }
    val inH = incoming.themeConfig.panelHeightPercent
    val curH = host.panelHeightPercent
    if (abs(inH - curH) >= 12) {
        issues += BackupCompatibilityIssue(
            title = "面板高度差异较大",
            detail = "备份面板高度为 ${inH}%（当前 ${curH}%），内容上下留白或滚动区域将变化。"
        )
    }
    val inCols = incoming.advancedConfig.gridColumns
    val curCols = host.gridColumns
    if (inCols != curCols) {
        issues += BackupCompatibilityIssue(
            title = "自由画布网格列基数不同",
            detail = "备份为 $inCols 列，当前为 $curCols 列；自由排版页面的坐标跨度比例可能偏移。"
        )
    }
    val inspectedPages = incoming.pages.filter { selectedPageIds.isEmpty() || it.id in selectedPageIds }
    val denseGrid = inspectedPages.firstOrNull { it.layoutType == PageLayoutType.GRID && it.gridColumnCount >= 6 }
    if (denseGrid != null && curW < 55) {
        issues += BackupCompatibilityIssue(
            title = "固定多列网格与窄面板冲突风险",
            detail = "所选网格页「${denseGrid.name}」固定了 ${denseGrid.gridColumnCount} 列，但当前面板宽仅 ${curW}%。"
        )
    }
    return issues
}

private fun collectReferencedSubPanels(
    seedPages: List<PageConfig>,
    allSubPanels: Map<String, SubPanelConfig>,
    allPages: List<PageConfig>,
    extraSubPanelIds: Collection<String> = emptyList()
): Pair<List<PageConfig>, List<SubPanelConfig>> {
    val keptPages = LinkedHashMap<String, PageConfig>()
    val keptSubPanels = LinkedHashMap<String, SubPanelConfig>()
    val queue = ArrayDeque<String>()
    fun enqueueLinks(items: List<ComponentItem>) {
        items.forEach { item ->
            if (item.type == ComponentType.SUB_PANEL_ENTRY && item.subPanelId.isNotBlank()) queue.addLast(item.subPanelId)
            if (item.containerComponents.isNotEmpty()) enqueueLinks(item.containerComponents)
        }
    }
    extraSubPanelIds.filter { it.isNotBlank() }.forEach(queue::addLast)
    seedPages.forEach { p ->
        keptPages[p.id] = p
        if (p.subPanelId.isNotBlank()) queue.addLast(p.subPanelId)
        enqueueLinks(p.components)
    }
    while (queue.isNotEmpty()) {
        val spId = queue.removeFirst()
        if (spId in keptSubPanels) continue
        val sp = allSubPanels[spId] ?: continue
        keptSubPanels[spId] = sp
        allPages.filter { it.subPanelId == spId && it.id !in keptPages }.forEach { p ->
            keptPages[p.id] = p
            enqueueLinks(p.components)
        }
    }
    return keptPages.values.toList() to keptSubPanels.values.toList()
}

/** Filters [state] cleanly according to export [mode] and [selectedPageIds]. */
fun scopeStateForExport(
    state: GlobalMinusOneState,
    mode: BackupExportMode,
    selectedPageIds: Set<String> = emptySet()
): GlobalMinusOneState {
    val clean = state.copy(editMode = false, selectedComponentId = null)
    return when (mode) {
        BackupExportMode.FULL -> clean
        BackupExportMode.SETTINGS_ONLY -> {
            val placeholder = PageConfig(name = "设置模板占位页", layoutType = PageLayoutType.GRID)
            stripUserDataForTemplate(clean).copy(
                themeConfig = clean.themeConfig.copy(bgImageUri = ""),
                pages = listOf(placeholder),
                subPanels = emptyList(),
                triggerSpots = BackupTemplateSanitizer.mergeTriggerSpotsForBackup(
                    emptyList(), clean.triggerSpots, true, emptySet()
                ),
                appAppearanceOverrides = emptyMap(),
                boundWidgets = emptyList()
            )
        }
        BackupExportMode.SELECTED_PAGES -> scopeSelectedPagesForExport(clean, selectedPageIds)
    }
}

private fun stripUserDataForTemplate(clean: GlobalMinusOneState): GlobalMinusOneState = clean.copy(
    advancedConfig = BackupTemplateSanitizer.sanitizeAdvancedConfigForTemplate(clean.advancedConfig),
    currentPageIndex = 0, subPanelLibrary = emptyList(), profiles = emptyList(), activeProfileId = "",
    favoriteApps = emptyList(), todos = emptyList(), clipboardHistory = emptyList(),
    fileBrowserConfig = FileBrowserConfig(), noteText = "", cards = emptyList(), quickActions = emptyList()
)

private fun scopeSelectedPagesForExport(
    clean: GlobalMinusOneState,
    selectedPageIds: Set<String>
): GlobalMinusOneState {
    val seed = clean.pages.filter { it.id in selectedPageIds }.ifEmpty {
        listOfNotNull(clean.pages.getOrNull(clean.currentPageIndex) ?: clean.pages.firstOrNull())
    }
    val (collectedPages, collectedSubPanels) = collectReferencedSubPanels(
        seed,
        clean.subPanels.associateBy { it.id },
        clean.pages
    )
    val normalizedPages = if (collectedPages.any { it.subPanelId.isEmpty() }) {
        collectedPages
    } else {
        listOf(collectedPages.first().copy(subPanelId = "")) + collectedPages.drop(1)
    }
    val activeWidgetIds = normalizedPages.flatMap { it.components.flattenComponents() }
        .mapNotNullTo(HashSet()) { item ->
            item.widgetId.takeIf { item.type == ComponentType.APP_WIDGET && it >= 0 }
        }
    return stripUserDataForTemplate(clean).copy(
        pages = normalizedPages,
        subPanels = collectedSubPanels,
        appAppearanceOverrides = BackupTemplateSanitizer.filterAppAppearanceOverridesForPages(
            clean.appAppearanceOverrides, normalizedPages
        ),
        boundWidgets = clean.boundWidgets.filter { it.appWidgetId in activeWidgetIds }
    )
}

private fun remapComponentTreeIds(items: List<ComponentItem>, subPanelIdMap: Map<String, String>): List<ComponentItem> =
    items.map { item ->
        item.copy(
            id = UUID.randomUUID().toString(),
            subPanelId = subPanelIdMap[item.subPanelId] ?: item.subPanelId,
            containerActions = item.containerActions.map { it.copy(id = UUID.randomUUID().toString()) },
            containerComponents = remapComponentTreeIds(item.containerComponents, subPanelIdMap)
        )
    }

/**
 * Merges user-selected modules and pages from [incoming] into [current] cleanly while preserving
 * `validateState` invariants (at least one main page, unique IDs, valid sub-panel references).
 */
fun mergeSelectedBackupState(
    current: GlobalMinusOneState,
    incoming: GlobalMinusOneState,
    selection: BackupImportSelection
): GlobalMinusOneState {
    val baseTheme = if (selection.importThemeAndPanel) {
        if (selection.applySourcePanelGeometry) {
            incoming.themeConfig
        } else {
            incoming.themeConfig.copy(
                panelWidthPercent = current.themeConfig.panelWidthPercent,
                panelHeightPercent = current.themeConfig.panelHeightPercent,
                panelHorizontalOffsetPercent = current.themeConfig.panelHorizontalOffsetPercent,
                panelVerticalPositionPercent = current.themeConfig.panelVerticalPositionPercent,
                edgeMarginPercent = current.themeConfig.edgeMarginPercent,
                coverStatusBar = current.themeConfig.coverStatusBar,
                ignoreLargeScreenWidthCap = current.themeConfig.ignoreLargeScreenWidthCap,
                landscapeGeometryOverride = current.themeConfig.landscapeGeometryOverride
            )
        }
    } else if (selection.applySourcePanelGeometry) {
        current.themeConfig.copy(
            panelWidthPercent = incoming.themeConfig.panelWidthPercent,
            panelHeightPercent = incoming.themeConfig.panelHeightPercent,
            panelHorizontalOffsetPercent = incoming.themeConfig.panelHorizontalOffsetPercent,
            panelVerticalPositionPercent = incoming.themeConfig.panelVerticalPositionPercent,
            edgeMarginPercent = incoming.themeConfig.edgeMarginPercent,
            coverStatusBar = incoming.themeConfig.coverStatusBar,
            ignoreLargeScreenWidthCap = incoming.themeConfig.ignoreLargeScreenWidthCap,
            landscapeGeometryOverride = incoming.themeConfig.landscapeGeometryOverride
        )
    } else {
        current.themeConfig
    }

    val spotSubIds = if (selection.importTriggersAndBall) {
        BackupTemplateSanitizer.referencedSubPanelIdsFromSpots(incoming.triggerSpots)
    } else emptyList()
    var subPanelIdMap: Map<String, String> = emptyMap()
    val chosenSeed = if (selection.selectedPageIds.isEmpty()) emptyList() else incoming.pages.filter { it.id in selection.selectedPageIds }
    val (nextPages, nextSubPanels, nextPageIndex) = if (chosenSeed.isEmpty()) {
        Triple(current.pages, current.subPanels, current.currentPageIndex)
    } else if (selection.pageImportMode == PageImportMode.REPLACE_ALL) {
        val (keptPages, keptSubs) = collectReferencedSubPanels(
            chosenSeed, incoming.subPanels.associateBy { it.id }, incoming.pages, spotSubIds
        )
        val mainSafePages = if (keptPages.any { it.subPanelId.isEmpty() }) keptPages
        else listOf(keptPages.first().copy(subPanelId = "")) + keptPages.drop(1)
        val referencedSubIds = mainSafePages.mapNotNullTo(HashSet()) { it.subPanelId.takeIf(String::isNotEmpty) }
        Triple(mainSafePages, keptSubs.filter { it.id in referencedSubIds }, 0)
    } else {
        val (keptPages, keptSubs) = collectReferencedSubPanels(
            chosenSeed, incoming.subPanels.associateBy { it.id }, incoming.pages, spotSubIds
        )
        subPanelIdMap = keptSubs.associate { it.id to UUID.randomUUID().toString() }
        val remappedSubs = keptSubs.map { sp -> sp.copy(id = subPanelIdMap.getValue(sp.id)) }
        val curMainIndex = current.currentPageIndex.coerceIn(0, (current.pages.size - 1).coerceAtLeast(0))
        val targetOwnerSubPanel = current.pages.getOrNull(curMainIndex)?.subPanelId.orEmpty()
        val remappedPages = keptPages.mapIndexed { idx, p ->
            val mappedOwner = when {
                selection.pageImportMode == PageImportMode.REPLACE_CURRENT && idx == 0 -> targetOwnerSubPanel
                p.subPanelId.isNotEmpty() -> subPanelIdMap[p.subPanelId] ?: p.subPanelId
                else -> ""
            }
            p.copy(
                id = UUID.randomUUID().toString(),
                subPanelId = mappedOwner,
                components = remapComponentTreeIds(p.components, subPanelIdMap)
            )
        }
        val combinedPages = if (selection.pageImportMode == PageImportMode.REPLACE_CURRENT) {
            val head = remappedPages.first()
            val tail = remappedPages.drop(1)
            val replaced = current.pages.toMutableList().apply { this[curMainIndex] = head }
            replaced + tail
        } else {
            current.pages + remappedPages
        }
        val referencedSubIds = combinedPages.mapNotNullTo(HashSet()) { it.subPanelId.takeIf(String::isNotEmpty) }
        val combinedSubs = (current.subPanels + remappedSubs)
            .distinctBy { it.id }
            .filter { it.id in referencedSubIds }
        val focusIdx = if (selection.pageImportMode == PageImportMode.REPLACE_CURRENT) {
            curMainIndex
        } else {
            current.pages.size.coerceAtMost(combinedPages.lastIndex)
        }
        Triple(combinedPages, combinedSubs, focusIdx)
    }

    val fullRestore = selection.restoreFullUserData
    val nextCards = if (fullRestore) incoming.cards else current.cards
    val activeWidgetIds = buildSet {
        nextPages.flatMap { it.components.flattenComponents() }.forEach { item ->
            if (item.type == ComponentType.APP_WIDGET && item.widgetId >= 0) add(item.widgetId)
        }
        nextCards.forEach { card ->
            val id = card.widgetId
            if (card.type == com.example.globalminusone.data.CardType.APP_WIDGET && id != null && id >= 0) add(id)
        }
    }
    val mergedWidgets = if (chosenSeed.isEmpty()) {
        current.boundWidgets
    } else {
        (current.boundWidgets + incoming.boundWidgets)
            .distinctBy { it.appWidgetId }
            .filter { it.appWidgetId in activeWidgetIds }
    }

    val resolvedAdvancedConfig = when {
        !selection.importThemeAndPanel -> current.advancedConfig
        fullRestore -> incoming.advancedConfig
        else -> BackupTemplateSanitizer.mergeTemplateAdvancedConfig(current.advancedConfig, incoming.advancedConfig)
    }

    return current.copy(
        editMode = false,
        selectedComponentId = null,
        themeConfig = baseTheme,
        appearanceConfig = if (selection.importThemeAndPanel) incoming.appearanceConfig else current.appearanceConfig,
        advancedConfig = resolvedAdvancedConfig,
        triggerConfig = if (selection.importTriggersAndBall) incoming.triggerConfig else current.triggerConfig,
        triggerSpots = BackupTemplateSanitizer.mergeTriggerSpotsForBackup(
            current.triggerSpots, incoming.triggerSpots, selection.importTriggersAndBall,
            nextSubPanels.mapTo(HashSet()) { it.id }, subPanelIdMap
        ),
        suspensionBallConfig = if (selection.importTriggersAndBall) incoming.suspensionBallConfig else current.suspensionBallConfig,
        profiles = if (selection.importProfiles) incoming.profiles else current.profiles,
        activeProfileId = if (selection.importProfiles) incoming.activeProfileId else current.activeProfileId,
        favoriteApps = if (fullRestore) incoming.favoriteApps else current.favoriteApps,
        appAppearanceOverrides = if (fullRestore) incoming.appAppearanceOverrides else current.appAppearanceOverrides,
        todos = if (fullRestore) incoming.todos else current.todos,
        clipboardHistory = if (fullRestore) incoming.clipboardHistory else current.clipboardHistory,
        fileBrowserConfig = if (fullRestore) incoming.fileBrowserConfig else current.fileBrowserConfig,
        subPanelLibrary = if (fullRestore) incoming.subPanelLibrary else current.subPanelLibrary,
        noteText = if (fullRestore) incoming.noteText else current.noteText,
        cards = nextCards,
        quickActions = if (fullRestore) incoming.quickActions else current.quickActions,
        pages = nextPages,
        subPanels = nextSubPanels,
        currentPageIndex = nextPageIndex.coerceIn(0, nextPages.lastIndex),
        boundWidgets = mergedWidgets
    )
}
