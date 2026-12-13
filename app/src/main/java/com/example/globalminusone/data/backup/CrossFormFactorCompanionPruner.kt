package com.example.globalminusone.data.backup

import android.content.Context
import android.content.Intent
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.ScreenLayoutProfile
import com.example.globalminusone.data.policy.TABLET_SMALLEST_WIDTH_DP
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy

internal object CrossFormFactorAppPruner {
    private val appComponentTypes = setOf(
        ComponentType.APP_ICON,
        ComponentType.CUSTOM_SHORTCUT,
        ComponentType.STATIC_SHORTCUT
    )

    private fun isMissingAppComponent(item: ComponentItem, installedPackages: Set<String>): Boolean =
        item.type in appComponentTypes && item.packageName.isNotBlank() && item.packageName !in installedPackages

    fun collectMissing(
        items: List<ComponentItem>,
        installedPackages: Set<String>,
        outPackages: MutableSet<String>
    ): Int {
        var count = 0
        items.forEach { item ->
            if (isMissingAppComponent(item, installedPackages)) {
                outPackages += item.packageName
                count++
            }
            item.containerActions.forEach { action ->
                if (action.packageName.isNotBlank() && action.packageName !in installedPackages) {
                    outPackages += action.packageName
                    count++
                }
            }
            if (item.containerComponents.isNotEmpty()) {
                count += collectMissing(item.containerComponents, installedPackages, outPackages)
            }
        }
        return count
    }

    fun prunePages(pages: List<PageConfig>, installedPackages: Set<String>): List<PageConfig> =
        pages.map { page -> page.copy(components = pruneComponents(page.components, installedPackages)) }

    private fun pruneComponents(items: List<ComponentItem>, installedPackages: Set<String>): List<ComponentItem> =
        items.mapNotNull { item ->
            if (isMissingAppComponent(item, installedPackages)) return@mapNotNull null
            val hadChildren = item.containerComponents.isNotEmpty() || item.containerActions.isNotEmpty()
            val keptActions = item.containerActions.filter {
                it.packageName.isBlank() || it.packageName in installedPackages
            }
            val keptKids = if (item.containerComponents.isEmpty()) emptyList()
            else pruneComponents(item.containerComponents, installedPackages)
            if (hadChildren && keptActions.isEmpty() && keptKids.isEmpty()) {
                null
            } else {
                item.copy(containerActions = keptActions, containerComponents = keptKids)
            }
        }
}

internal object CrossFormFactorPrefsScaler {
    fun adaptAiWindow(
        entries: Map<String, BackupPreference>,
        hostProfile: ScreenLayoutProfile
    ): Map<String, BackupPreference> {
        val mutable = entries.toMutableMap()
        scaleAiQuad(mutable, hostProfile, "wFrac", "hFrac", "xFrac", "yFrac")
        scaleAiQuad(mutable, hostProfile, "restoreW", "restoreH", "restoreX", "restoreY")
        return mutable
    }

    private fun scaleAiQuad(
        entries: MutableMap<String, BackupPreference>,
        hostProfile: ScreenLayoutProfile,
        wk: String,
        hk: String,
        xk: String,
        yk: String
    ) {
        val w = entries[wk]?.value?.toFloatOrNull() ?: return
        val h = entries[hk]?.value?.toFloatOrNull() ?: return
        val x = entries[xk]?.value?.toFloatOrNull() ?: 0.05f
        val y = entries[yk]?.value?.toFloatOrNull() ?: 0.14f
        val adapted = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = hostProfile.widthDp,
            availableHeightDp = hostProfile.heightDp,
            rawWidthFraction = w,
            rawHeightFraction = h,
            rawXFraction = x,
            rawYFraction = y
        )
        entries[wk] = BackupPreference("float", adapted.widthFraction.toString())
        entries[hk] = BackupPreference("float", adapted.heightFraction.toString())
        if (xk in entries) entries[xk] = BackupPreference("float", adapted.xFraction.toString())
        if (yk in entries) entries[yk] = BackupPreference("float", adapted.yFraction.toString())
    }

    fun adaptEmbeddedWindow(
        entries: Map<String, BackupPreference>,
        hostProfile: ScreenLayoutProfile
    ): Map<String, BackupPreference> = entries.mapValues { (_, pref) ->
        if (pref.type != "string") return@mapValues pref
        val parts = pref.value.split(',')
        if (parts.size < 4) return@mapValues pref
        val xf = parts[0].toFloatOrNull() ?: return@mapValues pref
        val yf = parts[1].toFloatOrNull() ?: return@mapValues pref
        val wf = parts[2].toFloatOrNull() ?: return@mapValues pref
        val hf = parts[3].toFloatOrNull() ?: return@mapValues pref
        val g = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = hostProfile.widthDp,
            availableHeightDp = hostProfile.heightDp,
            rawWidthFraction = wf,
            rawHeightFraction = hf,
            rawXFraction = xf,
            rawYFraction = yf
        )
        val suffix = parts.getOrNull(4)?.let { ",$it" }.orEmpty()
        pref.copy(value = "${g.xFraction},${g.yFraction},${g.widthFraction},${g.heightFraction}$suffix")
    }

    fun isSourceAlreadyLargeScreen(sourceSummary: BackupSourceSummary?): Boolean =
        sourceSummary != null && sourceSummary.sourceWidthDp > 0 && (
            sourceSummary.sourceFormFactor == ScreenFormFactor.TABLET_OR_UNFOLDED.name ||
                sourceSummary.sourceSmallestWidthDp >= TABLET_SMALLEST_WIDTH_DP
            )
}

internal fun resolveInstalledPackageNames(context: Context): Set<String> = runCatching {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    buildSet {
        pm.getInstalledApplications(0).forEach { add(it.packageName) }
        pm.queryIntentActivities(launcher, 0).forEach { it.activityInfo?.packageName?.let(::add) }
    }
}.getOrDefault(emptySet())

internal fun resolveHostScreenMetrics(context: Context): Pair<ScreenLayoutProfile, Float>? = runCatching {
    val dm = context.resources.displayMetrics
    val swDp = context.resources.configuration.smallestScreenWidthDp.takeIf { it > 0 }?.toFloat()
    val density = dm.density.takeIf { it.isFinite() && it > 0f } ?: 1f
    ScreenFormFactorPolicy.resolveFromPixels(dm.widthPixels, dm.heightPixels, density, swDp) to density
}.getOrNull()
