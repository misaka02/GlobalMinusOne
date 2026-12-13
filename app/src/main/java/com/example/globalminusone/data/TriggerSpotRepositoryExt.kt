package com.example.globalminusone.data

import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelOperations
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotOperations
import java.util.UUID

internal fun MinusOneRepository.addTriggerSpot(spot: TriggerSpotConfig): Boolean =
    mutateStateBool { TriggerSpotOperations.addSpot(it, spot) }

internal fun MinusOneRepository.updateTriggerSpot(
    spotId: String,
    ignoreLock: Boolean = false,
    transform: (TriggerSpotConfig) -> TriggerSpotConfig
): Boolean = mutateStateBool { TriggerSpotOperations.updateSpot(it, spotId, ignoreLock, transform) }

internal fun MinusOneRepository.removeTriggerSpot(spotId: String): Boolean =
    mutateStateBool { TriggerSpotOperations.removeSpot(it, spotId) }

internal fun MinusOneRepository.createIndependentPanel(
    name: String,
    cloneMainPages: Boolean = false,
    cloneMainTheme: Boolean = false,
    defaultLayout: PageLayoutType = PageLayoutType.GRID
): SubPanelConfig? = mutateStateWith {
    SubPanelOperations.createIndependentPanel(it, name, cloneMainPages, cloneMainTheme, defaultLayout) {
        UUID.randomUUID().toString()
    }
}

internal fun MinusOneRepository.updateSubPanelTheme(
    subPanelId: String,
    transform: (ThemeConfig) -> ThemeConfig
): Boolean = mutateStateBool { current ->
    if (current.advancedConfig.layoutLocked) return@mutateStateBool null
    val sp = current.subPanels.firstOrNull { it.id == subPanelId } ?: return@mutateStateBool null
    val base = sp.themeOverride ?: resolveSubPanelTheme(current.themeConfig, sp)
    val nextTheme = transform(base)
    SubPanelOperations.update(current, subPanelId) {
        it.copy(
            inheritAppearance = false,
            themeOverride = nextTheme,
            isDarkMode = nextTheme.isDarkMode,
            panelBgColorHex = nextTheme.panelBgColorHex,
            panelBgAlphaPercent = nextTheme.panelBgAlphaPercent,
            cardCornerRadiusDp = nextTheme.cardCornerRadiusDp,
            landscapeGeometryOverride = nextTheme.landscapeGeometryOverride ?: it.landscapeGeometryOverride
        )
    }
}

internal fun MinusOneRepository.recordSubPanelLastPage(
    subPanelId: String,
    pageId: String
): Boolean {
    if (subPanelId.isBlank() || pageId.isBlank()) return false
    return mutateStateBool { current ->
        val idx = current.subPanels.indexOfFirst { it.id == subPanelId }
        if (idx < 0) return@mutateStateBool null
        if (current.pages.none { it.id == pageId && it.subPanelId == subPanelId }) return@mutateStateBool null
        val existing = current.subPanels[idx]
        if (existing.lastPageId == pageId) return@mutateStateBool null
        val updated = current.subPanels.toMutableList().apply {
            this[idx] = existing.copy(lastPageId = pageId)
        }
        current.copy(subPanels = updated)
    }
}
