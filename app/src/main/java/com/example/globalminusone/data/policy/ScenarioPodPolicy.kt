package com.example.globalminusone.data.policy

import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.operations.flattenComponents

internal data class ScenarioPodChoice(
    val componentId: String,
    val pageId: String,
    val label: String
)

internal fun buildScenarioPodChoices(state: GlobalMinusOneState): List<ScenarioPodChoice> =
    buildScenarioPodChoices(state.pages)

internal fun buildScenarioPodChoices(pages: List<com.example.globalminusone.data.PageConfig>): List<ScenarioPodChoice> = buildList {
    val seen = HashSet<String>()
    pages.forEach { page ->
        val pageName = page.name.ifBlank { "页面" }
        page.components.flattenComponents().forEach { comp ->
            val eligible = comp.type in POPOUT_CAPABLE_CARD_TYPES && comp.type != ComponentType.APP_KEYBOARD_LAUNCHER
            if (eligible && seen.add(comp.id)) {
                val cardTitle = comp.title.ifBlank { comp.type.label }
                add(ScenarioPodChoice(componentId = comp.id, pageId = page.id, label = "$pageName · $cardTitle"))
            }
        }
    }
}

internal fun resolveScenarioAutoOpenPodId(
    state: GlobalMinusOneState,
    foregroundPackage: String
): String? {
    if (foregroundPackage.isBlank()) return null
    val podId = state.advancedConfig.scenarioModes
        .firstOrNull { it.enabled && it.packageName == foregroundPackage }
        ?.targetPodComponentId
        ?.takeIf { it.isNotBlank() }
        ?: return null
    val exists = state.pages.any { page ->
        page.components.flattenComponents().any { it.id == podId }
    }
    return if (exists) podId else null
}

internal fun findPageIdHostingScenarioComponent(state: GlobalMinusOneState, componentId: String): String? {
    if (componentId.isBlank()) return null
    return state.pages.firstOrNull { page ->
        page.components.flattenComponents().any { it.id == componentId }
    }?.id
}
