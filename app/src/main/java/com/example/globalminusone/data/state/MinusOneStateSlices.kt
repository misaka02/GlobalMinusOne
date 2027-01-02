package com.example.globalminusone.data.state

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.CardReorderMotionStyle
import com.example.globalminusone.data.ClipboardRecord
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TodoItem
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.backup.BackupHostDimensions
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.resolvedCardReorderMs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

fun <T> StateFlow<GlobalMinusOneState>.selectSlice(
    selector: (GlobalMinusOneState) -> T
): Flow<T> = map(selector).distinctUntilChanged()

fun <T> StateFlow<GlobalMinusOneState>.selectDistinctSlice(
    areEquivalent: (old: T, new: T) -> Boolean,
    selector: (GlobalMinusOneState) -> T
): Flow<T> = map(selector).distinctUntilChanged(areEquivalent)

data class SettingsThemeSlice(
    val followSystemTheme: Boolean,
    val darkMode: Boolean,
    val useDynamicColor: Boolean
)

data class RestoreGuardSlice(
    val editMode: Boolean,
    val layoutLocked: Boolean
) {
    val restoreAllowed: Boolean get() = !editMode && !layoutLocked
}

data class ProfilesSlice(
    val profiles: List<ConfigProfile>,
    val activeProfileId: String
)

data class OpenPageSlice(
    val pages: List<PageConfig>,
    val subPanels: List<SubPanelConfig>,
    val panelOpenPageMode: PanelOpenPageMode,
    val lockedOpenPageId: String
)

data class UnifiedSearchSlice(
    val pages: List<PageConfig>,
    val subPanels: List<SubPanelConfig> = emptyList(),
    val clipboardHistory: List<ClipboardRecord>,
    val noteText: String,
    val todos: List<TodoItem>,
    val customSpotlightPrefixes: List<CustomSpotlightPrefix>
)

/**
 * Recomposition-isolated root slice for the main panel shell and page pager.
 * Excludes high-frequency content domains (todos, clipboardHistory, noteText, customMotto),
 * trigger overlays, scenario rules, selection state, profiles, and non-panel settings.
 */
data class PanelStructureSlice(
    val pages: List<PageConfig>,
    val subPanels: List<SubPanelConfig>,
    val appAppearanceOverrides: Map<String, AppAppearanceOverride>,
    val themeConfig: ThemeConfig,
    val layoutLocked: Boolean,
    val gridColumns: Int,
    val heightUnitDp: Int
) {
    /** Reference-fast comparison on tree collections avoids deep equality traversals on unrelated updates. */
    fun hasSameInputs(other: PanelStructureSlice): Boolean =
        pages === other.pages &&
            subPanels === other.subPanels &&
            appAppearanceOverrides === other.appAppearanceOverrides &&
            themeConfig == other.themeConfig &&
            layoutLocked == other.layoutLocked &&
            gridColumns == other.gridColumns &&
            heightUnitDp == other.heightUnitDp
}

/**
 * Narrow, immutable layout/edit inputs shared by Grid, Free, and Linear pages.
 * Changes to todos, clipboard, notes, trigger zones, or unrelated preferences never mutate this slice.
 */
data class PanelPageLayoutState(
    val editMode: Boolean = false,
    val layoutLocked: Boolean = false,
    val selectedComponentId: String? = null,
    val gridColumns: Int = 24,
    val heightUnitDp: Int = 0,
    val cardSpacingDp: Int = 10,
    val cardReorderMs: Int = 220,
    val cardReorderStyle: CardReorderMotionStyle = CardReorderMotionStyle.SMOOTH
) {
    val isEditMode: Boolean get() = editMode && !layoutLocked
}

/** On-demand slice subscribed only while the trigger-zone drag editor overlay is open. */
data class PanelTriggerZoneSlice(
    val triggerConfig: TriggerConfig,
    val suspensionBallConfig: SuspensionBallConfig,
    val triggerSpots: List<TriggerSpotConfig>
)

/** On-demand slice subscribed only while the bottom command sheet is visible. */
data class PanelCommandSheetSlice(
    val pages: List<PageConfig>,
    val layoutLocked: Boolean,
    val panelOpenPageMode: PanelOpenPageMode,
    val lockedOpenPageId: String,
    val scenarioModes: List<ScenarioModeItem>
) {
    fun hasSameInputs(other: PanelCommandSheetSlice): Boolean =
        pages === other.pages &&
            layoutLocked == other.layoutLocked &&
            panelOpenPageMode == other.panelOpenPageMode &&
            lockedOpenPageId == other.lockedOpenPageId &&
            scenarioModes === other.scenarioModes
}

/** On-demand slice subscribed only while ComponentEditModal is open. */
data class PanelComponentEditSlice(
    val pages: List<PageConfig>,
    val gridColumns: Int,
    val heightUnitDp: Int
) {
    fun hasSameInputs(other: PanelComponentEditSlice): Boolean =
        pages === other.pages &&
            gridColumns == other.gridColumns &&
            heightUnitDp == other.heightUnitDp
}

/** On-demand slice subscribed only while ThemeAppearanceModal is open. */
data class PanelThemeModalSlice(
    val pages: List<PageConfig>,
    val subPanels: List<SubPanelConfig>,
    val themeConfig: ThemeConfig,
    val editMode: Boolean,
    val gridColumns: Int,
    val heightUnitDp: Int
) {
    fun hasSameInputs(other: PanelThemeModalSlice): Boolean =
        pages === other.pages &&
            subPanels === other.subPanels &&
            themeConfig == other.themeConfig &&
            editMode == other.editMode &&
            gridColumns == other.gridColumns &&
            heightUnitDp == other.heightUnitDp
}

fun GlobalMinusOneState.toPanelStructureSlice(): PanelStructureSlice = PanelStructureSlice(
    pages = pages,
    subPanels = subPanels,
    appAppearanceOverrides = appAppearanceOverrides,
    themeConfig = themeConfig,
    layoutLocked = advancedConfig.layoutLocked,
    gridColumns = advancedConfig.gridColumns,
    heightUnitDp = advancedConfig.heightUnitDp
)

fun GlobalMinusOneState.toPanelPageLayoutState(): PanelPageLayoutState = PanelPageLayoutState(
    editMode = editMode,
    layoutLocked = advancedConfig.layoutLocked,
    selectedComponentId = selectedComponentId,
    gridColumns = advancedConfig.gridColumns,
    heightUnitDp = advancedConfig.heightUnitDp,
    cardSpacingDp = themeConfig.cardSpacingDp,
    cardReorderMs = themeConfig.resolvedCardReorderMs(),
    cardReorderStyle = themeConfig.moduleAnimations.cardReorderStyle
)

fun GlobalMinusOneState.toPanelTriggerZoneSlice(): PanelTriggerZoneSlice = PanelTriggerZoneSlice(
    triggerConfig = triggerConfig,
    suspensionBallConfig = suspensionBallConfig,
    triggerSpots = triggerSpots
)

fun GlobalMinusOneState.toPanelCommandSheetSlice(): PanelCommandSheetSlice = PanelCommandSheetSlice(
    pages = pages,
    layoutLocked = advancedConfig.layoutLocked,
    panelOpenPageMode = advancedConfig.panelOpenPageMode,
    lockedOpenPageId = advancedConfig.lockedOpenPageId,
    scenarioModes = advancedConfig.scenarioModes
)

fun GlobalMinusOneState.toPanelComponentEditSlice(): PanelComponentEditSlice = PanelComponentEditSlice(
    pages = pages,
    gridColumns = advancedConfig.gridColumns,
    heightUnitDp = advancedConfig.heightUnitDp
)

fun GlobalMinusOneState.toPanelThemeModalSlice(): PanelThemeModalSlice = PanelThemeModalSlice(
    pages = pages,
    subPanels = subPanels,
    themeConfig = themeConfig,
    editMode = editMode,
    gridColumns = advancedConfig.gridColumns,
    heightUnitDp = advancedConfig.heightUnitDp
)

data class BackupExportPagesSlice(
    val pages: List<PageConfig>,
    val currentPageIndex: Int
) {
    fun hasSameInputs(other: BackupExportPagesSlice): Boolean =
        pages === other.pages && currentPageIndex == other.currentPageIndex
}

data class WorkspaceGestureSlice(
    val triggerConfig: TriggerConfig,
    val suspensionBallConfig: SuspensionBallConfig,
    val triggerSpots: List<TriggerSpotConfig>,
    val subPanels: List<SubPanelConfig>,
    val subPanelPages: Map<String, List<Pair<String, String>>> = emptyMap()
) {
    fun hasSameInputs(other: WorkspaceGestureSlice): Boolean =
        triggerConfig == other.triggerConfig &&
            suspensionBallConfig == other.suspensionBallConfig &&
            triggerSpots === other.triggerSpots &&
            subPanels === other.subPanels &&
            subPanelPages == other.subPanelPages
}

data class WorkspaceBehaviorSlice(
    val iconClickBehavior: IconClickBehavior,
    val autoCloseInLandscape: Boolean,
    val autoCloseOnWidgetClick: Boolean,
    val blacklistPackages: Set<String>,
    val layoutLocked: Boolean,
    val widgetSafeMode: Boolean,
    val highestOverlayLevel: Boolean,
    val gridColumns: Int,
    val autoJumpAccessibility: Boolean,
    val rootModeEnabled: Boolean,
    val batteryCurrentUnitMode: BatteryCurrentUnitMode
)

data class WorkspaceExtendSlice(
    val autoCopyVerificationCode: Boolean,
    val scenarioModeCount: Int,
    val customSpotlightPrefixCount: Int,
    val eyeProtectionEnabled: Boolean,
    val eyeProtectionColorHex: Long
)

fun GlobalMinusOneState.toBackupHostDimensions(): BackupHostDimensions = BackupHostDimensions(
    panelWidthPercent = themeConfig.panelWidthPercent,
    panelHeightPercent = themeConfig.panelHeightPercent,
    gridColumns = advancedConfig.gridColumns,
    pageCount = pages.size
)

fun GlobalMinusOneState.toBackupExportPagesSlice(): BackupExportPagesSlice = BackupExportPagesSlice(
    pages = pages,
    currentPageIndex = currentPageIndex
)

fun GlobalMinusOneState.toWorkspaceGestureSlice(): WorkspaceGestureSlice = WorkspaceGestureSlice(
    triggerConfig = triggerConfig,
    suspensionBallConfig = suspensionBallConfig,
    triggerSpots = triggerSpots,
    subPanels = subPanels,
    subPanelPages = pages
        .asSequence()
        .filter { it.subPanelId.isNotBlank() }
        .groupBy(keySelector = { it.subPanelId }, valueTransform = { it.id to it.name })
)

fun GlobalMinusOneState.toWorkspaceBehaviorSlice(): WorkspaceBehaviorSlice = WorkspaceBehaviorSlice(
    iconClickBehavior = advancedConfig.iconClickBehavior,
    autoCloseInLandscape = advancedConfig.autoCloseInLandscape,
    autoCloseOnWidgetClick = advancedConfig.autoCloseOnWidgetClick,
    blacklistPackages = advancedConfig.blacklistPackages,
    layoutLocked = advancedConfig.layoutLocked,
    widgetSafeMode = advancedConfig.widgetSafeMode,
    highestOverlayLevel = advancedConfig.highestOverlayLevel,
    gridColumns = advancedConfig.gridColumns,
    autoJumpAccessibility = advancedConfig.autoJumpAccessibility,
    rootModeEnabled = advancedConfig.rootModeEnabled,
    batteryCurrentUnitMode = advancedConfig.batteryCurrentUnitMode
)

fun GlobalMinusOneState.toWorkspaceExtendSlice(): WorkspaceExtendSlice = WorkspaceExtendSlice(
    autoCopyVerificationCode = advancedConfig.autoCopyVerificationCode,
    scenarioModeCount = advancedConfig.scenarioModes.size,
    customSpotlightPrefixCount = advancedConfig.customSpotlightPrefixes.size,
    eyeProtectionEnabled = advancedConfig.eyeProtectionEnabled,
    eyeProtectionColorHex = advancedConfig.eyeProtectionColorHex
)

fun StateFlow<GlobalMinusOneState>.panelStructureFlow(): Flow<PanelStructureSlice> =
    selectDistinctSlice(PanelStructureSlice::hasSameInputs) { it.toPanelStructureSlice() }

fun StateFlow<GlobalMinusOneState>.panelPageLayoutStateFlow(): Flow<PanelPageLayoutState> =
    selectSlice { it.toPanelPageLayoutState() }

fun MinusOneRepository.advancedConfigFlow(): Flow<AdvancedConfig> = state.selectSlice { it.advancedConfig }
