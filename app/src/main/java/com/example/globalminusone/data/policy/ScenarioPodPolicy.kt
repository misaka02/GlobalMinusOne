package com.example.globalminusone.data.policy

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState

internal object ScenarioPodPolicy

internal data class ScenarioPodChoice(
    val componentId: String,
    val pageId: String,
    val label: String
)

internal fun buildScenarioPodChoices(state: GlobalMinusOneState): List<ScenarioPodChoice> = buildList {
    val seen = HashSet<String>()
    state.pages.forEach { page ->
        val pageName = page.name.ifBlank { "页面" }
        flattenScenarioComponents(page.components).forEach { comp ->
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
        flattenScenarioComponents(page.components).any { it.id == podId }
    }
    return if (exists) podId else null
}

internal fun findPageIdHostingScenarioComponent(state: GlobalMinusOneState, componentId: String): String? {
    if (componentId.isBlank()) return null
    return state.pages.firstOrNull { page ->
        flattenScenarioComponents(page.components).any { it.id == componentId }
    }?.id
}

private fun flattenScenarioComponents(items: List<ComponentItem>): List<ComponentItem> = buildList {
    items.forEach { item ->
        add(item)
        if (item.containerComponents.isNotEmpty()) addAll(flattenScenarioComponents(item.containerComponents))
    }
}
