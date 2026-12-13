package com.example.globalminusone.data.backup

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig

internal object BackupTemplateSanitizer {
    /** Keeps only non-privileged layout and theme-related fields for template/page exports. */
    fun sanitizeAdvancedConfigForTemplate(source: AdvancedConfig): AdvancedConfig = AdvancedConfig(
        gridColumns = source.gridColumns,
        heightUnitDp = source.heightUnitDp,
        settingsDarkMode = source.settingsDarkMode,
        settingsFollowSystemTheme = source.settingsFollowSystemTheme,
        eyeProtectionEnabled = source.eyeProtectionEnabled,
        eyeProtectionColorHex = source.eyeProtectionColorHex,
        panelOpenPageMode = source.panelOpenPageMode,
        batteryCurrentUnitMode = source.batteryCurrentUnitMode
    )

    /** Applies only whitelisted template fields onto the host device's existing [current] config. */
    fun mergeTemplateAdvancedConfig(current: AdvancedConfig, incoming: AdvancedConfig): AdvancedConfig =
        current.copy(
            gridColumns = incoming.gridColumns,
            heightUnitDp = incoming.heightUnitDp,
            settingsDarkMode = incoming.settingsDarkMode,
            settingsFollowSystemTheme = incoming.settingsFollowSystemTheme,
            eyeProtectionEnabled = incoming.eyeProtectionEnabled,
            eyeProtectionColorHex = incoming.eyeProtectionColorHex,
            panelOpenPageMode = incoming.panelOpenPageMode,
            batteryCurrentUnitMode = incoming.batteryCurrentUnitMode
        )

    fun filterAppAppearanceOverridesForPages(
        overrides: Map<String, AppAppearanceOverride>,
        pages: List<PageConfig>
    ): Map<String, AppAppearanceOverride> {
        if (overrides.isEmpty() || pages.isEmpty()) return emptyMap()
        val referenced = HashSet<String>()
        fun collect(items: List<ComponentItem>) {
            for (item in items) {
                if (item.packageName.isNotBlank()) referenced += item.packageName
                if (item.containerComponents.isNotEmpty()) collect(item.containerComponents)
            }
        }
        pages.forEach { collect(it.components) }
        return overrides.filterKeys { it in referenced }
    }

    fun referencedSubPanelIdsFromSpots(spots: List<TriggerSpotConfig>): List<String> =
        spots.mapNotNull { it.boundSubPanelId.takeIf(String::isNotBlank) }.distinct()

    fun mergeTriggerSpotsForBackup(
        currentSpots: List<TriggerSpotConfig>,
        incomingSpots: List<TriggerSpotConfig>,
        importTriggersAndBall: Boolean,
        validSubPanelIds: Set<String>,
        subPanelIdMap: Map<String, String> = emptyMap()
    ): List<TriggerSpotConfig> {
        val raw = if (importTriggersAndBall) incomingSpots else currentSpots
        return raw.map { spot ->
            if (spot.bindingMode != TriggerSpotBindingMode.INDEPENDENT_PANEL) return@map spot
            val mapped = if (importTriggersAndBall) subPanelIdMap[spot.boundSubPanelId] ?: spot.boundSubPanelId else spot.boundSubPanelId
            if (mapped.isNotBlank() && mapped in validSubPanelIds) spot.copy(boundSubPanelId = mapped)
            else spot.copy(bindingMode = TriggerSpotBindingMode.SHARED_MAIN, boundSubPanelId = "", initialPageId = "")
        }
    }
}
