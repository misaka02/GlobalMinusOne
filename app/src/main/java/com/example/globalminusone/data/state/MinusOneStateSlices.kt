package com.example.globalminusone.data.state

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.ClipboardRecord
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TodoItem
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.PanelOpenPageMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

fun <T> StateFlow<GlobalMinusOneState>.selectSlice(
    selector: (GlobalMinusOneState) -> T
): Flow<T> = map(selector).distinctUntilChanged()

data class SettingsThemeSlice(
    val followSystemTheme: Boolean,
    val darkMode: Boolean,
    val useDynamicColor: Boolean
)

data class PanelChromeSlice(
    val themeConfig: ThemeConfig,
    val appearanceConfig: AppearanceConfig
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

/** Strips non-panel domains so card and page layout trees ignore unrelated state updates. */
fun GlobalMinusOneState.toPanelRenderSnapshot(): GlobalMinusOneState = copy(
    currentPageIndex = 0,
    profiles = emptyList(),
    activeProfileId = "",
    fileBrowserConfig = FileBrowserConfig(),
    subPanelLibrary = emptyList()
)

fun MinusOneRepository.appearanceConfigFlow(): Flow<AppearanceConfig> = state.selectSlice { it.appearanceConfig }

fun MinusOneRepository.triggerConfigFlow(): Flow<TriggerConfig> = state.selectSlice { it.triggerConfig }

fun MinusOneRepository.advancedConfigFlow(): Flow<AdvancedConfig> = state.selectSlice { it.advancedConfig }

fun MinusOneRepository.themeConfigFlow(): Flow<ThemeConfig> = state.selectSlice { it.themeConfig }

fun MinusOneRepository.pagesFlow(): Flow<List<PageConfig>> = state.selectSlice { it.pages }

fun MinusOneRepository.subPanelsFlow(): Flow<List<SubPanelConfig>> = state.selectSlice { it.subPanels }

fun MinusOneRepository.profilesSliceFlow(): Flow<ProfilesSlice> =
    state.selectSlice { ProfilesSlice(it.profiles, it.activeProfileId) }

fun MinusOneRepository.settingsThemeSliceFlow(): Flow<SettingsThemeSlice> = state.selectSlice {
    SettingsThemeSlice(
        followSystemTheme = it.advancedConfig.settingsFollowSystemTheme,
        darkMode = it.advancedConfig.settingsDarkMode,
        useDynamicColor = it.appearanceConfig.useDynamicColor
    )
}

fun MinusOneRepository.restoreGuardSliceFlow(): Flow<RestoreGuardSlice> =
    state.selectSlice { RestoreGuardSlice(it.editMode, it.advancedConfig.layoutLocked) }
