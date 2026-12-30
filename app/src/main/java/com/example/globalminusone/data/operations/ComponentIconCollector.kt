package com.example.globalminusone.data.operations

import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.PageConfig

private val INTENT_COMPONENT_PACKAGE_REGEX = Regex("(?:^|[;#])component=([^/;\\s]+)/")
private val INTENT_EXPLICIT_PACKAGE_REGEX = Regex("(?:^|[;#])package=([^;\\s]+)")

/**
 * Pure Kotlin resolver for a component's effective Android package name, falling back to
 * `component=` / `package=` segments inside serialized `intentUri` shortcuts.
 */
fun resolveEffectivePackageName(packageName: String, intentUri: String = ""): String {
    val direct = packageName.trim()
    if (direct.isNotEmpty()) return direct
    val rawUri = intentUri.trim()
    if (rawUri.isEmpty()) return ""
    return INTENT_COMPONENT_PACKAGE_REGEX.find(rawUri)?.groupValues?.getOrNull(1)?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: INTENT_EXPLICIT_PACKAGE_REGEX.find(rawUri)?.groupValues?.getOrNull(1)?.trim().orEmpty()
}

data class PanelIconAssetTargets(
    val packages: Set<String>,
    val iconUris: Set<String>
)

/**
 * Walks a component tree (including nested containers and legacy `containerActions`)
 * and collects effective package names and custom icon URIs for cache pinning/prewarming.
 */
fun collectComponentTreeIcons(
    items: List<ComponentItem>,
    outPackages: MutableSet<String>,
    outUris: MutableSet<String>
) {
    items.forEach { comp ->
        val rawUri = comp.iconUri.trim()
        if (rawUri.isNotEmpty()) outUris.add(rawUri)
        val pkg = resolveEffectivePackageName(comp.packageName, comp.intentUri)
        if (pkg.isNotEmpty()) outPackages.add(pkg)
        comp.containerActions.forEach { action ->
            val actionPkg = resolveEffectivePackageName(action.packageName, action.intentUri)
            if (actionPkg.isNotEmpty()) outPackages.add(actionPkg)
        }
        if (comp.containerComponents.isNotEmpty()) {
            collectComponentTreeIcons(comp.containerComponents, outPackages, outUris)
        }
    }
}

fun collectPanelIconAssetTargets(
    pages: List<PageConfig>,
    appAppearanceOverrides: Map<String, AppAppearanceOverride>
): PanelIconAssetTargets {
    val packages = linkedSetOf<String>()
    val uris = linkedSetOf<String>()
    pages.forEach { page ->
        collectComponentTreeIcons(page.components, packages, uris)
    }
    appAppearanceOverrides.values.forEach { override ->
        override.iconUri.trim().takeIf { it.isNotEmpty() }?.let { uris.add(it) }
    }
    return PanelIconAssetTargets(packages = packages, iconUris = uris)
}
