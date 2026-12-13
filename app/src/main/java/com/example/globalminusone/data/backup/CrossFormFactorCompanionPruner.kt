package com.example.globalminusone.data.backup

import android.content.Context
import android.content.Intent
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.ScreenLayoutProfile
import com.example.globalminusone.data.policy.TABLET_SMALLEST_WIDTH_DP
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.derivePageGridMetrics
import kotlin.math.roundToInt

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

    fun countWidgets(items: List<ComponentItem>): Int {
        var count = 0
        items.forEach { item ->
            if (item.type == ComponentType.APP_WIDGET) count++
            if (item.containerComponents.isNotEmpty()) {
                count += countWidgets(item.containerComponents)
            }
        }
        return count
    }

    fun prunePages(
        pages: List<PageConfig>,
        installedPackages: Set<String>,
        skipMissingApps: Boolean,
        skipInvalidWidgets: Boolean = false
    ): List<PageConfig> = pages.map { page ->
        val pruned = pruneComponents(page.components, installedPackages, skipMissingApps, skipInvalidWidgets)
        val removedTopLevel = pruned.size < page.components.size
        // When items are removed from a GRID page, clear stale pinned cell coordinates so
        // arrangePageGridComponents compacts cleanly without leaving Swiss-cheese holes.
        val compacted = if (removedTopLevel && page.layoutType == PageLayoutType.GRID) {
            pruned.map { item ->
                if (item.gridCol >= 0 || item.gridRow >= 0) item.copy(gridCol = -1, gridRow = -1) else item
            }
        } else {
            pruned
        }
        page.copy(components = compacted)
    }

    private fun pruneComponents(
        items: List<ComponentItem>,
        installedPackages: Set<String>,
        skipMissingApps: Boolean,
        skipInvalidWidgets: Boolean
    ): List<ComponentItem> = items.mapNotNull { item ->
        pruneSingleComponent(item, installedPackages, skipMissingApps, skipInvalidWidgets)
    }

    private fun pruneSingleComponent(
        item: ComponentItem,
        installedPackages: Set<String>,
        skipMissingApps: Boolean,
        skipInvalidWidgets: Boolean
    ): ComponentItem? {
        if (skipMissingApps && isMissingAppComponent(item, installedPackages)) return null
        if (skipInvalidWidgets && item.type == ComponentType.APP_WIDGET) return null
        val hadChildren = item.containerComponents.isNotEmpty() || item.containerActions.isNotEmpty()
        val keptActions = if (skipMissingApps) {
            item.containerActions.filter { it.packageName.isBlank() || it.packageName in installedPackages }
        } else {
            item.containerActions
        }
        val keptKids = if (item.containerComponents.isEmpty()) emptyList()
        else pruneComponents(item.containerComponents, installedPackages, skipMissingApps, skipInvalidWidgets)
        return if (hadChildren && keptActions.isEmpty() && keptKids.isEmpty()) null
        else item.copy(containerActions = keptActions, containerComponents = keptKids)
    }

    /**
     * Scales nested container/folder cell sizes and gaps proportionally while strictly preserving
     * `containerColumns` and all card grid/free topology.
     */
    fun scaleNestedContainers(items: List<ComponentItem>, scale: Float): List<ComponentItem> {
        if (items.isEmpty() || !scale.isFinite() || scale in 0.96f..1.04f) return items
        return items.map { scaleSingleContainerItem(it, scale) }
    }

    private fun scaleSingleContainerItem(item: ComponentItem, scale: Float): ComponentItem {
        val scaledKids = if (item.containerComponents.isEmpty()) item.containerComponents
        else scaleNestedContainers(item.containerComponents, scale)
        val isContainer = item.type == ComponentType.CONTAINER_BOX || item.type == ComponentType.FOLDER
        if (!isContainer) {
            return if (scaledKids === item.containerComponents) item else item.copy(containerComponents = scaledKids)
        }
        val nextItemSize = if (item.containerItemSizeDp > 0) {
            (item.containerItemSizeDp * scale).roundToInt().coerceIn(48, 240)
        } else item.containerItemSizeDp
        val nextIconSize = if (item.containerIconSizeDp > 0) {
            (item.containerIconSizeDp * scale).roundToInt().coerceIn(20, 192)
        } else item.containerIconSizeDp
        val nextGap = (item.containerItemGapDp * scale).roundToInt().coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)
        val nextRowGap = if (item.containerRowGapDp == ROW_GAP_INHERIT) ROW_GAP_INHERIT
        else (item.containerRowGapDp * scale).roundToInt().coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)
        return item.copy(
            containerItemSizeDp = nextItemSize, containerIconSizeDp = nextIconSize,
            containerItemGapDp = nextGap, containerRowGapDp = nextRowGap, containerComponents = scaledKids
        )
    }
}

internal object CrossFormFactorPageScaler {

    fun resolveCurrentHostMainDp(curTheme: ThemeConfig, hostProfile: ScreenLayoutProfile): Float {
        val activeTheme = if (hostProfile.isLandscape && curTheme.landscapeGeometryOverride != null) {
            curTheme.landscapeGeometryOverride.applyTo(curTheme)
        } else {
            curTheme
        }
        val raw = hostProfile.widthDp * activeTheme.panelWidthPercent.coerceIn(30, 100) / 100f
        return if (hostProfile.isLargeScreen && !curTheme.ignoreLargeScreenWidthCap) raw.coerceAtMost(560f) else raw
    }

    @Suppress("LongParameterList")
    fun adaptSubPanel(
        sp: SubPanelConfig,
        srcRefW: Float,
        hostW: Float,
        hostH: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor
    ): SubPanelConfig {
        val subDual = if (sp.inheritGeometry) null
        else CrossFormFactorGeometryHelper.mapSidePanelDualPercents(srcRefW, sp.panelWidthPercent, hostW, hostH, srcFactor, hostFactor)
        val nextW = subDual?.portraitPercent ?: sp.panelWidthPercent
        val nextH = if (sp.inheritGeometry) sp.panelHeightPercent
        else CrossFormFactorGeometryHelper.adaptPortraitHeight(sp.panelHeightPercent, hostFactor)
        val nextLand = if (subDual != null && hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) {
            PanelGeometryOverride(
                panelWidthPercent = subDual.landscapePercent,
                panelHeightPercent = CrossFormFactorGeometryHelper.adaptLandscapeHeight(sp.panelHeightPercent),
                panelHorizontalOffsetPercent = 0,
                panelVerticalPositionPercent = sp.panelVerticalPositionPercent,
                edgeMarginPercent = sp.edgeMarginPercent
            ).normalized()
        } else {
            null
        }
        val nextTheme = sp.themeOverride?.let { ot ->
            val otDual = CrossFormFactorGeometryHelper.mapSidePanelDualPercents(
                srcRefW, ot.panelWidthPercent, hostW, hostH, srcFactor, hostFactor
            )
            val otScale = (otDual.targetDp / (srcRefW * ot.panelWidthPercent.coerceIn(30, 100) / 100f).coerceAtLeast(180f))
                .coerceIn(0.75f, 1.45f)
            CrossFormFactorGeometryHelper.adaptMainTheme(ot, otDual, hostFactor, otScale)
        }
        return sp.copy(
            panelWidthPercent = nextW, panelHeightPercent = nextH,
            landscapeGeometryOverride = nextLand, themeOverride = nextTheme
        )
    }

    fun resolveSourcePagePanelDp(theme: ThemeConfig, sub: SubPanelConfig?, srcRefW: Float): Float {
        val pct = if (sub != null && !sub.inheritGeometry) sub.panelWidthPercent else theme.panelWidthPercent
        return (srcRefW * pct.coerceIn(30, 100) / 100f).coerceAtLeast(180f)
    }

    fun resolveTargetPagePanelDp(
        theme: ThemeConfig,
        sub: SubPanelConfig?,
        portraitW: Float,
        hostFactor: ScreenFormFactor
    ): Float {
        val pct = if (sub != null && !sub.inheritGeometry) sub.panelWidthPercent else theme.panelWidthPercent
        val raw = portraitW * pct.coerceIn(30, 100) / 100f
        return if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) raw.coerceAtMost(520f) else raw.coerceAtLeast(180f)
    }

    /**
     * Preserves overall page topology: locks original column counts on GRID pages and scales cell,
     * icon, gap, and nested-container metrics proportionally to the new panel width.
     */
    fun adaptPagePreservingLayout(
        page: PageConfig,
        oldPanelDp: Float,
        newPanelDp: Float,
        freeCols: Int
    ): PageConfig {
        val oldAvailW = (oldPanelDp - 20f).coerceAtLeast(160f)
        val newAvailW = (newPanelDp - 20f).coerceAtLeast(160f)
        val scale = (newAvailW / oldAvailW).coerceIn(0.75f, 1.45f)
        return when (page.layoutType) {
            PageLayoutType.GRID -> adaptGridPagePreservingColumns(page, oldAvailW, newAvailW, scale)
            PageLayoutType.FREE -> page.copy(
                components = CrossFormFactorAppPruner.scaleNestedContainers(
                    page.components.map { clampFreeComponent(it, freeCols) },
                    scale
                )
            )
            PageLayoutType.LINEAR -> page.copy(
                components = CrossFormFactorAppPruner.scaleNestedContainers(page.components, scale)
            )
        }
    }

    private fun adaptGridPagePreservingColumns(
        page: PageConfig,
        oldAvailW: Float,
        newAvailW: Float,
        scale: Float
    ): PageConfig {
        val srcMetrics = derivePageGridMetrics(
            oldAvailW, page.gridItemSizeDp, page.gridItemGapDp, 1f, page.gridColumnCount, page.gridIconSizeDp, page.gridRowGapDp
        )
        val preservedCols = srcMetrics.columns.coerceIn(1, 12)
        val newGap = (srcMetrics.itemGapDp * scale).roundToInt().coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)
        val newRowGap = if (page.gridRowGapDp == ROW_GAP_INHERIT) ROW_GAP_INHERIT
        else (page.gridRowGapDp * scale).roundToInt().coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP)
        val newCellW = ((newAvailW - newGap * (preservedCols - 1)) / preservedCols).coerceAtLeast(24f)
        val newItemSize = (srcMetrics.itemSizeDp * scale).roundToInt().coerceIn(44, 160)
        val maxIconForCell = (newCellW * 0.76f).roundToInt().coerceIn(16, 192)
        val newIconSize = if (page.gridIconSizeDp > 0) (page.gridIconSizeDp * scale).roundToInt().coerceIn(16, maxIconForCell) else 0
        return page.copy(
            gridColumnCount = preservedCols, gridItemSizeDp = newItemSize, gridIconSizeDp = newIconSize,
            gridItemGapDp = newGap, gridRowGapDp = newRowGap,
            components = CrossFormFactorAppPruner.scaleNestedContainers(page.components, scale)
        )
    }

    private fun clampFreeComponent(item: ComponentItem, cols: Int): ComponentItem {
        val nextW = item.w.coerceIn(1, cols)
        val nextX = item.x.coerceIn(0, (cols - nextW).coerceAtLeast(0))
        val nextH = item.h.coerceAtLeast(1)
        val nextY = item.y.coerceAtLeast(0)
        return item.copy(x = nextX, y = nextY, w = nextW, h = nextH)
    }

    @Suppress("LongParameterList")
    fun adaptTriggerSpots(
        incomingSpots: List<TriggerSpotConfig>,
        currentSpots: List<TriggerSpotConfig>,
        srcRefW: Float,
        hostW: Float,
        hostH: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor
    ): List<TriggerSpotConfig> {
        val phoneToTablet = srcFactor == ScreenFormFactor.PHONE && hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED
        if (phoneToTablet) {
            val independentIncoming = incomingSpots.filter { it.bindingMode == TriggerSpotBindingMode.INDEPENDENT_PANEL }
            if (independentIncoming.isEmpty()) return currentSpots
            return independentIncoming.map { spot ->
                adaptSingleSpot(spot, srcRefW, hostW, hostH, srcFactor, hostFactor, true)
            }
        }
        return incomingSpots.map { spot ->
            adaptSingleSpot(spot, srcRefW, hostW, hostH, srcFactor, hostFactor, false)
        }
    }

    @Suppress("LongParameterList")
    private fun adaptSingleSpot(
        spot: TriggerSpotConfig,
        srcRefW: Float,
        hostW: Float,
        hostH: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor,
        forTablet: Boolean
    ): TriggerSpotConfig {
        val isBottom = spot.openAnchorMode == ShowSideMode.BOTTOM ||
            (spot.openAnchorMode == ShowSideMode.FOLLOW_TRIGGER && spot.edge == TriggerPosition.BOTTOM)
        val geo = spot.geometryOverride
        val dual = geo?.let { resolveSpotDualWidths(it.panelWidthPercent, isBottom, srcRefW, hostW, hostH, srcFactor, hostFactor) }
        val nextGeo = if (geo != null && dual != null) {
            buildSpotOverride(geo, dual.portraitPercent, isBottom, forTablet, landscape = false, hostFactor = hostFactor)
        } else null
        val nextLand = if (geo != null && dual != null && forTablet) {
            buildSpotOverride(geo, dual.landscapePercent, isBottom, true, landscape = true, hostFactor = hostFactor)
        } else null
        val nextBehavior = if (forTablet && spot.landscapeBehavior == LandscapeTriggerBehavior.HIDE) {
            LandscapeTriggerBehavior.ALLOW_DIRECT
        } else spot.landscapeBehavior
        return spot.copy(
            geometryOverride = nextGeo,
            landscapeGeometryOverride = nextLand,
            landscapeBehavior = nextBehavior,
            touchWidthPercent = if (forTablet) spot.touchWidthPercent.coerceIn(1, 3) else spot.touchWidthPercent
        )
    }

    @Suppress("LongParameterList")
    private fun resolveSpotDualWidths(
        widthPct: Int,
        isBottom: Boolean,
        srcRefW: Float,
        hostW: Float,
        hostH: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor
    ): DualOrientationWidths = if (isBottom) {
        CrossFormFactorGeometryHelper.mapBottomPanelDualPercents(srcRefW, widthPct, hostW, hostH, hostFactor)
    } else {
        CrossFormFactorGeometryHelper.mapSidePanelDualPercents(srcRefW, widthPct, hostW, hostH, srcFactor, hostFactor)
    }

    @Suppress("LongParameterList")
    private fun buildSpotOverride(
        geo: PanelGeometryOverride,
        widthPct: Int,
        isBottom: Boolean,
        forTablet: Boolean,
        landscape: Boolean,
        hostFactor: ScreenFormFactor
    ): PanelGeometryOverride {
        val hPct = when {
            landscape && isBottom -> geo.panelHeightPercent.coerceIn(50, 82)
            landscape -> CrossFormFactorGeometryHelper.adaptLandscapeHeight(geo.panelHeightPercent)
            isBottom && forTablet -> geo.panelHeightPercent.coerceIn(45, 75)
            else -> CrossFormFactorGeometryHelper.adaptPortraitHeight(geo.panelHeightPercent, hostFactor)
        }
        return PanelGeometryOverride(
            panelWidthPercent = widthPct, panelHeightPercent = hPct, panelHorizontalOffsetPercent = 0,
            panelVerticalPositionPercent = geo.panelVerticalPositionPercent, edgeMarginPercent = geo.edgeMarginPercent
        ).normalized()
    }
}

internal object CrossFormFactorProfileAdapter {
    fun adaptProfiles(
        profiles: List<ConfigProfile>,
        current: GlobalMinusOneState,
        sourceSummary: BackupSourceSummary?,
        hostProfile: ScreenLayoutProfile
    ): List<ConfigProfile> {
        if (profiles.isEmpty()) return profiles
        return profiles.map { snapshot ->
            if (snapshot.stateJson.isBlank()) return@map snapshot
            val decoded = runCatching {
                NativeBackupCodec.json.decodeFromString<GlobalMinusOneState>(snapshot.stateJson)
            }.getOrNull() ?: return@map snapshot
            val adapted = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
                incoming = decoded.copy(profiles = emptyList()),
                current = current,
                sourceSummary = sourceSummary,
                hostProfile = hostProfile,
                mode = BackupCrossFormFactorMode.SMART_ADAPT,
                adaptNestedProfiles = false
            ).state
            if (adapted == decoded.copy(profiles = emptyList())) {
                snapshot
            } else {
                val encoded = runCatching {
                    NativeBackupCodec.json.encodeToString(GlobalMinusOneState.serializer(), adapted)
                }.getOrNull() ?: return@map snapshot
                snapshot.copy(stateJson = encoded)
            }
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
