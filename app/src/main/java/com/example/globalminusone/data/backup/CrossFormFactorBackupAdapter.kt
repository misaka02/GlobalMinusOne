package com.example.globalminusone.data.backup

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenLayoutProfile
import com.example.globalminusone.data.policy.TABLET_SMALLEST_WIDTH_DP
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import kotlin.math.roundToInt

enum class BackupCrossFormFactorMode(val label: String, val description: String) {
    SMART_ADAPT(
        label = "智能适配本机（推荐）",
        description = "按物理尺寸等效映射面板宽度、重算网格列数，并隔离手机横屏与热区设置"
    ),
    CONTENT_ONLY_KEEP_HOST_LAYOUT(
        label = "仅迁移内容与外观",
        description = "仅导入页面卡片与色彩主题，完全保留本机面板尺寸、呼出热区与横屏策略"
    ),
    EXACT_CLONE(
        label = "原样精确还原",
        description = "严格按原备份百分比与热区参数还原，不做跨设备尺寸换算"
    )
}

@Immutable
data class CrossFormFactorAssessment(
    val isCrossFormFactor: Boolean,
    val detectedByHeuristic: Boolean,
    val sourceFormFactor: ScreenFormFactor,
    val hostFormFactor: ScreenFormFactor,
    val sourceWidthDp: Int,
    val sourceHeightDp: Int,
    val sourcePanelWidthPercent: Int,
    val sourcePanelWidthDp: Int,
    val adaptedPanelWidthPercent: Int,
    val adaptedPanelWidthDp: Int,
    val summaryLine: String
)

@Immutable
data class MissingAppsReport(
    val missingPackages: Set<String>,
    val missingComponentCount: Int
)

@Immutable
data class CrossFormFactorAdaptationResult(
    val state: GlobalMinusOneState,
    val assessment: CrossFormFactorAssessment,
    val missingApps: MissingAppsReport
)

/**
 * Deterministic cross-form-factor layout adapter for phone <-> tablet/foldable backup migration.
 */
object CrossFormFactorBackupAdapter {

    fun assess(
        incoming: GlobalMinusOneState,
        sourceSummary: BackupSourceSummary?,
        hostProfile: ScreenLayoutProfile
    ): CrossFormFactorAssessment {
        val rawPct = incoming.themeConfig.panelWidthPercent.coerceIn(30, 100)
        val hasProfile = sourceSummary != null && sourceSummary.sourceWidthDp > 0 && sourceSummary.sourceHeightDp > 0
        val specs = resolveSourceSpecs(incoming, sourceSummary, hostProfile, hasProfile)
        val srcFactor = specs.factor
        val heuristic = specs.heuristic
        val srcW = specs.widthDp
        val srcH = specs.heightDp
        val isCross = srcFactor != hostProfile.formFactor
        val srcPanelDp = (srcW * rawPct / 100f).roundToInt().coerceAtLeast(180)
        val hostW = hostProfile.widthDp.takeIf { it.isFinite() && it >= 240f } ?: 412f
        val hostH = hostProfile.heightDp.takeIf { it.isFinite() && it >= 240f } ?: 915f
        val adaptedPct = if (isCross) {
            CrossFormFactorGeometryHelper.mapSidePanelWidthPercent(srcW.toFloat(), rawPct, hostW, srcFactor, hostProfile.formFactor)
        } else {
            rawPct
        }
        val adaptedDp = (hostW * adaptedPct / 100f).roundToInt().coerceAtLeast(180)
        val summary = formatAssessmentLine(
            isCross, heuristic, srcFactor, hostProfile.formFactor,
            srcW, srcH, rawPct, srcPanelDp,
            hostW.roundToInt(), hostH.roundToInt(), adaptedPct, adaptedDp
        )
        return CrossFormFactorAssessment(
            isCrossFormFactor = isCross,
            detectedByHeuristic = heuristic,
            sourceFormFactor = srcFactor,
            hostFormFactor = hostProfile.formFactor,
            sourceWidthDp = srcW,
            sourceHeightDp = srcH,
            sourcePanelWidthPercent = rawPct,
            sourcePanelWidthDp = srcPanelDp,
            adaptedPanelWidthPercent = adaptedPct,
            adaptedPanelWidthDp = adaptedDp,
            summaryLine = summary
        )
    }

    fun inspectMissingApps(state: GlobalMinusOneState, installedPackages: Set<String>): MissingAppsReport {
        val pkgs = linkedSetOf<String>()
        var count = 0
        state.pages.forEach { page ->
            count += CrossFormFactorAppPruner.collectMissing(page.components, installedPackages, pkgs)
        }
        return MissingAppsReport(missingPackages = pkgs, missingComponentCount = count)
    }

    @Suppress("LongParameterList")
    fun adaptBackupForHostDevice(
        incoming: GlobalMinusOneState,
        current: GlobalMinusOneState,
        sourceSummary: BackupSourceSummary?,
        hostProfile: ScreenLayoutProfile,
        installedPackages: Set<String> = emptySet(),
        mode: BackupCrossFormFactorMode = BackupCrossFormFactorMode.SMART_ADAPT,
        skipMissingApps: Boolean = false
    ): CrossFormFactorAdaptationResult {
        val assessment = assess(incoming, sourceSummary, hostProfile)
        val missingReport = if (installedPackages.isEmpty()) {
            MissingAppsReport(emptySet(), 0)
        } else {
            inspectMissingApps(incoming, installedPackages)
        }
        val laidOut = when (mode) {
            BackupCrossFormFactorMode.EXACT_CLONE -> incoming
            BackupCrossFormFactorMode.CONTENT_ONLY_KEEP_HOST_LAYOUT -> keepHostLayout(incoming, current)
            BackupCrossFormFactorMode.SMART_ADAPT ->
                if (assessment.isCrossFormFactor) {
                    CrossFormFactorGeometryHelper.adaptLayout(incoming, current, assessment, hostProfile)
                } else {
                    incoming
                }
        }
        val pruned = if (skipMissingApps && installedPackages.isNotEmpty()) {
            laidOut.copy(pages = CrossFormFactorAppPruner.prunePages(laidOut.pages, installedPackages))
        } else {
            laidOut
        }
        return CrossFormFactorAdaptationResult(pruned, assessment, missingReport)
    }

    fun adaptCompanionPreferences(
        prefs: Map<String, Map<String, BackupPreference>>,
        hostProfile: ScreenLayoutProfile,
        sourceSummary: BackupSourceSummary?,
        mode: BackupCrossFormFactorMode
    ): Map<String, Map<String, BackupPreference>> {
        if (mode != BackupCrossFormFactorMode.SMART_ADAPT || !hostProfile.isLargeScreen || prefs.isEmpty()) {
            return prefs
        }
        if (CrossFormFactorPrefsScaler.isSourceAlreadyLargeScreen(sourceSummary)) return prefs
        return prefs.mapValues { (name, entries) ->
            when (name) {
                "gmo_ai_window_prefs" -> CrossFormFactorPrefsScaler.adaptAiWindow(entries, hostProfile)
                "embedded_app_window_prefs" -> CrossFormFactorPrefsScaler.adaptEmbeddedWindow(entries, hostProfile)
                else -> entries
            }
        }
    }

    private fun keepHostLayout(incoming: GlobalMinusOneState, current: GlobalMinusOneState): GlobalMinusOneState {
        val curT = current.themeConfig
        val nextTheme = incoming.themeConfig.copy(
            panelWidthPercent = curT.panelWidthPercent,
            panelHeightPercent = curT.panelHeightPercent,
            panelHorizontalOffsetPercent = curT.panelHorizontalOffsetPercent,
            panelVerticalPositionPercent = curT.panelVerticalPositionPercent,
            edgeMarginPercent = curT.edgeMarginPercent,
            coverStatusBar = curT.coverStatusBar,
            adaptLandscapeGeometry = curT.adaptLandscapeGeometry,
            ignoreLargeScreenWidthCap = curT.ignoreLargeScreenWidthCap,
            landscapeGeometryOverride = curT.landscapeGeometryOverride
        )
        return incoming.copy(
            themeConfig = nextTheme,
            triggerConfig = current.triggerConfig,
            suspensionBallConfig = current.suspensionBallConfig,
            triggerSpots = current.triggerSpots,
            advancedConfig = incoming.advancedConfig.copy(autoCloseInLandscape = current.advancedConfig.autoCloseInLandscape)
        )
    }

    private data class ResolvedSourceSpecs(
        val factor: ScreenFormFactor,
        val heuristic: Boolean,
        val widthDp: Int,
        val heightDp: Int
    )

    private fun resolveSourceSpecs(
        incoming: GlobalMinusOneState,
        sourceSummary: BackupSourceSummary?,
        hostProfile: ScreenLayoutProfile,
        hasProfile: Boolean
    ): ResolvedSourceSpecs {
        if (hasProfile && sourceSummary != null) {
            val factor = if (
                sourceSummary.sourceFormFactor == ScreenFormFactor.TABLET_OR_UNFOLDED.name ||
                sourceSummary.sourceSmallestWidthDp >= TABLET_SMALLEST_WIDTH_DP
            ) ScreenFormFactor.TABLET_OR_UNFOLDED else ScreenFormFactor.PHONE
            return ResolvedSourceSpecs(factor, false, sourceSummary.sourceWidthDp, sourceSummary.sourceHeightDp)
        }
        val phoneLikeOnTablet = hostProfile.isLargeScreen && (
            incoming.themeConfig.panelWidthPercent >= 65 ||
                incoming.advancedConfig.autoCloseInLandscape ||
                incoming.triggerConfig.hideInLandscape ||
                incoming.triggerConfig.landscapeBehavior == LandscapeTriggerBehavior.HIDE
            )
        if (phoneLikeOnTablet) return ResolvedSourceSpecs(ScreenFormFactor.PHONE, true, 412, 915)
        if (!hostProfile.isLargeScreen && incoming.themeConfig.panelWidthPercent <= 48) {
            return ResolvedSourceSpecs(ScreenFormFactor.TABLET_OR_UNFOLDED, true, 1024, 768)
        }
        val fallbackW = hostProfile.widthDp.roundToInt().coerceAtLeast(360)
        val fallbackH = hostProfile.heightDp.roundToInt().coerceAtLeast(640)
        return ResolvedSourceSpecs(hostProfile.formFactor, false, fallbackW, fallbackH)
    }

    @Suppress("LongParameterList")
    private fun formatAssessmentLine(
        isCross: Boolean,
        heuristic: Boolean,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor,
        srcW: Int,
        srcH: Int,
        rawPct: Int,
        srcPanelDp: Int,
        hostW: Int,
        hostH: Int,
        adaptedPct: Int,
        adaptedDp: Int
    ): String {
        val srcName = if (srcFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) "平板" else "手机"
        val hostName = if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) "平板" else "手机"
        if (!isCross) return "同形态设备（$srcName）：面板宽度 ${rawPct}%(≈${srcPanelDp}dp)"
        val suffix = if (heuristic) "（旧备份自动识别）" else ""
        return "$srcName ${srcW}×${srcH}dp (${rawPct}%宽≈${srcPanelDp}dp) → " +
            "$hostName ${hostW}×${hostH}dp，已等效适配为 ${adaptedPct}%(≈${adaptedDp}dp)$suffix"
    }
}

private object CrossFormFactorGeometryHelper {

    fun mapSidePanelWidthPercent(
        srcScreenW: Float,
        srcPercent: Int,
        hostScreenW: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor
    ): Int {
        val safeSrcW = srcScreenW.coerceAtLeast(320f)
        val safeHostW = hostScreenW.coerceAtLeast(320f)
        val srcDp = safeSrcW * srcPercent.coerceIn(30, 100) / 100f
        return when {
            srcFactor == ScreenFormFactor.PHONE && hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED -> {
                val targetDp = (srcDp * 1.2f).coerceIn(360f, 480f)
                ((targetDp / safeHostW) * 100f).roundToInt().coerceIn(30, 55)
            }
            srcFactor == ScreenFormFactor.TABLET_OR_UNFOLDED && hostFactor == ScreenFormFactor.PHONE -> {
                val targetDp = srcDp.coerceIn(safeHostW * 0.68f, safeHostW * 0.88f)
                ((targetDp / safeHostW) * 100f).roundToInt().coerceIn(68, 88)
            }
            else -> srcPercent.coerceIn(30, 100)
        }
    }

    private fun mapBottomPanelWidthPercent(
        srcScreenW: Float,
        srcPercent: Int,
        hostScreenW: Float,
        hostFactor: ScreenFormFactor
    ): Int {
        val safeSrcW = srcScreenW.coerceAtLeast(320f)
        val safeHostW = hostScreenW.coerceAtLeast(320f)
        val srcDp = safeSrcW * srcPercent.coerceIn(30, 100) / 100f
        return if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) {
            val targetDp = srcDp.coerceIn(560f, 720f)
            ((targetDp / safeHostW) * 100f).roundToInt().coerceIn(45, 78)
        } else {
            ((srcDp.coerceIn(safeHostW * 0.86f, safeHostW * 0.98f) / safeHostW) * 100f).roundToInt().coerceIn(86, 98)
        }
    }

    private fun adaptHeightPercent(rawHeightPct: Int, hostFactor: ScreenFormFactor): Int =
        if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) rawHeightPct.coerceIn(70, 96)
        else rawHeightPct.coerceIn(50, 100)

    fun adaptLayout(
        incoming: GlobalMinusOneState,
        current: GlobalMinusOneState,
        assessment: CrossFormFactorAssessment,
        hostProfile: ScreenLayoutProfile
    ): GlobalMinusOneState {
        val hostW = hostProfile.widthDp.takeIf { it.isFinite() && it >= 240f } ?: 412f
        val srcW = assessment.sourceWidthDp.toFloat().coerceAtLeast(320f)
        val mainTheme = adaptMainTheme(incoming.themeConfig, assessment, hostProfile.formFactor)
        val subPanels = incoming.subPanels.map { sp ->
            adaptSubPanel(sp, srcW, hostW, assessment.sourceFormFactor, hostProfile.formFactor)
        }
        val oldSubMap = incoming.subPanels.associateBy { it.id }
        val newSubMap = subPanels.associateBy { it.id }
        val advCols = incoming.advancedConfig.gridColumns.coerceIn(8, 64)
        val adaptedPages = incoming.pages.map { page ->
            val oldSp = oldSubMap[page.subPanelId]
            val newSp = newSubMap[page.subPanelId]
            val oldPanelDp = resolvePagePanelDp(incoming.themeConfig, oldSp, srcW)
            val newPanelDp = resolvePagePanelDp(mainTheme, newSp, hostW)
            adaptPage(page, oldPanelDp, newPanelDp, advCols)
        }
        val phoneToTablet = assessment.sourceFormFactor == ScreenFormFactor.PHONE && hostProfile.isLargeScreen
        val adaptedAdvanced = incoming.advancedConfig.copy(
            gridColumns = advCols,
            heightUnitDp = incoming.advancedConfig.heightUnitDp.coerceIn(0, 48),
            autoCloseInLandscape = if (phoneToTablet) false else incoming.advancedConfig.autoCloseInLandscape
        )
        val nextTrigger = if (phoneToTablet) {
            val safeBehavior = current.triggerConfig.landscapeBehavior
                .takeIf { it != LandscapeTriggerBehavior.HIDE } ?: LandscapeTriggerBehavior.ALLOW_DIRECT
            current.triggerConfig.copy(hideInLandscape = false, landscapeBehavior = safeBehavior).syncLegacyMirrors()
        } else {
            incoming.triggerConfig
        }
        val nextBall = if (phoneToTablet) current.suspensionBallConfig else incoming.suspensionBallConfig
        val nextSpots = adaptTriggerSpots(incoming.triggerSpots, current.triggerSpots, srcW, hostW, assessment, hostProfile.formFactor)
        return incoming.copy(
            themeConfig = mainTheme,
            subPanels = subPanels,
            pages = adaptedPages,
            advancedConfig = adaptedAdvanced,
            triggerConfig = nextTrigger,
            suspensionBallConfig = nextBall,
            triggerSpots = nextSpots
        )
    }

    private fun adaptMainTheme(theme: ThemeConfig, assessment: CrossFormFactorAssessment, hostFactor: ScreenFormFactor): ThemeConfig =
        theme.copy(
            panelWidthPercent = assessment.adaptedPanelWidthPercent,
            panelHeightPercent = adaptHeightPercent(theme.panelHeightPercent, hostFactor),
            panelHorizontalOffsetPercent = 0,
            ignoreLargeScreenWidthCap = false,
            landscapeGeometryOverride = null
        ).normalizedPanelGeometry()

    private fun adaptSubPanel(
        sp: SubPanelConfig,
        srcW: Float,
        hostW: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor
    ): SubPanelConfig {
        val nextW = if (sp.inheritGeometry) sp.panelWidthPercent
        else mapSidePanelWidthPercent(srcW, sp.panelWidthPercent, hostW, srcFactor, hostFactor)
        val nextH = if (sp.inheritGeometry) sp.panelHeightPercent
        else adaptHeightPercent(sp.panelHeightPercent, hostFactor)
        val nextTheme = sp.themeOverride?.let { ot ->
            ot.copy(
                panelWidthPercent = mapSidePanelWidthPercent(srcW, ot.panelWidthPercent, hostW, srcFactor, hostFactor),
                panelHeightPercent = adaptHeightPercent(ot.panelHeightPercent, hostFactor),
                panelHorizontalOffsetPercent = 0,
                ignoreLargeScreenWidthCap = false,
                landscapeGeometryOverride = null
            ).normalizedPanelGeometry()
        }
        return sp.copy(
            panelWidthPercent = nextW,
            panelHeightPercent = nextH,
            landscapeGeometryOverride = null,
            themeOverride = nextTheme
        )
    }

    private fun resolvePagePanelDp(theme: ThemeConfig, sub: SubPanelConfig?, screenW: Float): Float {
        val pct = when {
            sub?.themeOverride != null -> sub.themeOverride.panelWidthPercent
            sub != null && !sub.inheritGeometry -> sub.panelWidthPercent
            else -> theme.panelWidthPercent
        }.coerceIn(30, 100)
        return (screenW * pct / 100f - 16f).coerceAtLeast(160f)
    }

    private fun adaptPage(page: PageConfig, oldPanelDp: Float, newPanelDp: Float, freeCols: Int): PageConfig =
        when (page.layoutType) {
            PageLayoutType.GRID -> adaptGridPage(page, oldPanelDp, newPanelDp)
            PageLayoutType.FREE -> page.copy(components = page.components.map { clampFreeComponent(it, freeCols) })
            PageLayoutType.LINEAR -> page
        }

    private fun adaptGridPage(page: PageConfig, oldPanelDp: Float, newPanelDp: Float): PageConfig {
        if (page.gridColumnCount <= 0) return page
        val srcCellW = (oldPanelDp / page.gridColumnCount).coerceIn(58f, 92f)
        val newCols = (newPanelDp / srcCellW).roundToInt().coerceIn(3, 10)
        val nextComponents = page.components.map { item ->
            val nextSpan = when {
                item.gridSpanX == 99 -> 99
                item.gridSpanX in 1..98 -> item.gridSpanX.coerceIn(1, newCols)
                else -> item.gridSpanX
            }
            val nextCol = if (item.gridCol >= 0) item.gridCol.coerceIn(0, newCols - 1) else item.gridCol
            item.copy(gridSpanX = nextSpan, gridCol = nextCol)
        }
        return page.copy(gridColumnCount = newCols, components = nextComponents)
    }

    private fun clampFreeComponent(item: ComponentItem, cols: Int): ComponentItem {
        val nextW = item.w.coerceIn(1, cols)
        val nextX = item.x.coerceIn(0, (cols - nextW).coerceAtLeast(0))
        val nextH = item.h.coerceAtLeast(1)
        val nextY = item.y.coerceAtLeast(0)
        return item.copy(x = nextX, y = nextY, w = nextW, h = nextH)
    }

    private fun adaptTriggerSpots(
        incomingSpots: List<TriggerSpotConfig>,
        currentSpots: List<TriggerSpotConfig>,
        srcW: Float,
        hostW: Float,
        assessment: CrossFormFactorAssessment,
        hostFactor: ScreenFormFactor
    ): List<TriggerSpotConfig> {
        val phoneToTablet = assessment.sourceFormFactor == ScreenFormFactor.PHONE && hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED
        if (phoneToTablet) {
            val independentIncoming = incomingSpots.filter { it.bindingMode == TriggerSpotBindingMode.INDEPENDENT_PANEL }
            if (independentIncoming.isEmpty()) return currentSpots
            return independentIncoming.map { spot -> adaptSingleSpot(spot, srcW, hostW, assessment.sourceFormFactor, hostFactor, true) }
        }
        return incomingSpots.map { spot -> adaptSingleSpot(spot, srcW, hostW, assessment.sourceFormFactor, hostFactor, false) }
    }

    private fun adaptSingleSpot(
        spot: TriggerSpotConfig,
        srcW: Float,
        hostW: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor,
        forTablet: Boolean
    ): TriggerSpotConfig {
        val isBottom = spot.openAnchorMode == ShowSideMode.BOTTOM ||
            (spot.openAnchorMode == ShowSideMode.FOLLOW_TRIGGER && spot.edge == TriggerPosition.BOTTOM)
        val nextGeo = spot.geometryOverride?.let { geo ->
            val wPct = if (isBottom) mapBottomPanelWidthPercent(srcW, geo.panelWidthPercent, hostW, hostFactor)
            else mapSidePanelWidthPercent(srcW, geo.panelWidthPercent, hostW, srcFactor, hostFactor)
            val hPct = if (isBottom && forTablet) geo.panelHeightPercent.coerceIn(45, 75)
            else adaptHeightPercent(geo.panelHeightPercent, hostFactor)
            PanelGeometryOverride(
                panelWidthPercent = wPct,
                panelHeightPercent = hPct,
                panelHorizontalOffsetPercent = 0,
                panelVerticalPositionPercent = geo.panelVerticalPositionPercent,
                edgeMarginPercent = geo.edgeMarginPercent
            ).normalized()
        }
        val nextBehavior = if (forTablet && spot.landscapeBehavior == LandscapeTriggerBehavior.HIDE) {
            LandscapeTriggerBehavior.ALLOW_DIRECT
        } else {
            spot.landscapeBehavior
        }
        val nextTouchWidth = if (forTablet) spot.touchWidthPercent.coerceIn(1, 3) else spot.touchWidthPercent
        return spot.copy(
            geometryOverride = nextGeo,
            landscapeGeometryOverride = null,
            landscapeBehavior = nextBehavior,
            touchWidthPercent = nextTouchWidth
        )
    }
}
