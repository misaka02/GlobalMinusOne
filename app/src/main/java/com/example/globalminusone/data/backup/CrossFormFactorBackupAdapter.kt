package com.example.globalminusone.data.backup

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenLayoutProfile
import com.example.globalminusone.data.policy.TABLET_SMALLEST_WIDTH_DP
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import kotlin.math.roundToInt

enum class BackupCrossFormFactorMode(val label: String, val description: String) {
    SMART_ADAPT(
        label = "智能保布局适配（推荐）",
        description = "严格保留原网格列数与每行排版，生成竖/横屏双态舒适宽度并等比缩放图标与间距"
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
    val summaryLine: String,
    val adaptedPortraitWidthPercent: Int = adaptedPanelWidthPercent,
    val adaptedLandscapeWidthPercent: Int = adaptedPanelWidthPercent,
    val hasExplicitSourceMetrics: Boolean = !detectedByHeuristic
)

@Immutable
data class MissingAppsReport(
    val missingPackages: Set<String>,
    val missingComponentCount: Int,
    val invalidWidgetCount: Int = 0
) {
    val hasAnyFindings: Boolean
        get() = missingComponentCount > 0 || invalidWidgetCount > 0
}

@Immutable
data class CrossFormFactorAdaptationResult(
    val state: GlobalMinusOneState,
    val assessment: CrossFormFactorAssessment,
    val missingApps: MissingAppsReport
)

internal data class DualOrientationWidths(
    val portraitPercent: Int,
    val landscapePercent: Int,
    val targetDp: Float
)

/**
 * Layout-preserving cross-form-factor adapter for phone <-> tablet/foldable backup migration.
 * Locks original grid column counts and row topology while scaling panel widths (portrait +
 * landscape dual-state) and cell/icon/spacing metrics proportionally.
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
        val isCross = specs.factor != hostProfile.formFactor
        val srcRefW = resolveSourceReferenceWidthDp(specs, incoming.themeConfig)
        val srcPanelDp = (srcRefW * rawPct / 100f).roundToInt().coerceAtLeast(180)
        val hostW = hostProfile.widthDp.takeIf { it.isFinite() && it >= 240f } ?: 412f
        val hostH = hostProfile.heightDp.takeIf { it.isFinite() && it >= 240f } ?: 915f
        val dual = if (isCross) {
            CrossFormFactorGeometryHelper.mapSidePanelDualPercents(
                srcRefW, rawPct, hostW, hostH, specs.factor, hostProfile.formFactor
            )
        } else {
            DualOrientationWidths(rawPct, rawPct, srcPanelDp.toFloat())
        }
        val activePct = if (hostProfile.isLandscape) dual.landscapePercent else dual.portraitPercent
        val activeDp = dual.targetDp.roundToInt().coerceAtLeast(180)
        val summary = formatAssessmentLine(
            isCross, specs.heuristic, specs.factor, hostProfile.formFactor,
            specs.widthDp, specs.heightDp, rawPct, srcPanelDp,
            dual.portraitPercent, dual.landscapePercent, activeDp
        )
        return CrossFormFactorAssessment(
            isCrossFormFactor = isCross, detectedByHeuristic = specs.heuristic,
            sourceFormFactor = specs.factor, hostFormFactor = hostProfile.formFactor,
            sourceWidthDp = specs.widthDp, sourceHeightDp = specs.heightDp,
            sourcePanelWidthPercent = rawPct, sourcePanelWidthDp = srcPanelDp,
            adaptedPanelWidthPercent = activePct, adaptedPanelWidthDp = activeDp,
            summaryLine = summary, adaptedPortraitWidthPercent = dual.portraitPercent,
            adaptedLandscapeWidthPercent = dual.landscapePercent, hasExplicitSourceMetrics = hasProfile
        )
    }

    fun inspectMissingApps(
        state: GlobalMinusOneState,
        installedPackages: Set<String>,
        crossDevice: Boolean = true
    ): MissingAppsReport {
        val pkgs = linkedSetOf<String>()
        var appCount = 0
        var widgetCount = 0
        state.pages.forEach { page ->
            if (installedPackages.isNotEmpty()) {
                appCount += CrossFormFactorAppPruner.collectMissing(page.components, installedPackages, pkgs)
            }
            if (crossDevice) {
                widgetCount += CrossFormFactorAppPruner.countWidgets(page.components)
            }
        }
        return MissingAppsReport(
            missingPackages = pkgs,
            missingComponentCount = appCount,
            invalidWidgetCount = widgetCount
        )
    }

    @Suppress("LongParameterList")
    fun adaptBackupForHostDevice(
        incoming: GlobalMinusOneState,
        current: GlobalMinusOneState,
        sourceSummary: BackupSourceSummary?,
        hostProfile: ScreenLayoutProfile,
        installedPackages: Set<String> = emptySet(),
        mode: BackupCrossFormFactorMode = BackupCrossFormFactorMode.SMART_ADAPT,
        skipMissingApps: Boolean = false,
        skipInvalidWidgets: Boolean = false,
        useCurrentHostPanelWidth: Boolean = false,
        adaptNestedProfiles: Boolean = true
    ): CrossFormFactorAdaptationResult {
        val assessment = assess(incoming, sourceSummary, hostProfile)
        val missingReport = inspectMissingApps(incoming, installedPackages, crossDevice = true)
        val shouldSmartAdapt = assessment.isCrossFormFactor || (hostProfile.isLargeScreen && !assessment.hasExplicitSourceMetrics)
        val laidOut = when (mode) {
            BackupCrossFormFactorMode.EXACT_CLONE -> incoming
            BackupCrossFormFactorMode.CONTENT_ONLY_KEEP_HOST_LAYOUT -> keepHostLayout(incoming, current)
            BackupCrossFormFactorMode.SMART_ADAPT -> if (shouldSmartAdapt) {
                CrossFormFactorGeometryHelper.adaptLayout(
                    incoming, current, assessment, sourceSummary, hostProfile, useCurrentHostPanelWidth, adaptNestedProfiles
                )
            } else incoming
        }
        val shouldPruneApps = skipMissingApps && installedPackages.isNotEmpty()
        val pruned = if (shouldPruneApps || skipInvalidWidgets) {
            laidOut.copy(pages = CrossFormFactorAppPruner.prunePages(laidOut.pages, installedPackages, shouldPruneApps, skipInvalidWidgets))
        } else laidOut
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

    private fun resolveSourceReferenceWidthDp(specs: ResolvedSourceSpecs, theme: ThemeConfig): Float = when {
        specs.factor == ScreenFormFactor.PHONE -> minOf(specs.widthDp, specs.heightDp).toFloat().coerceAtLeast(320f)
        theme.landscapeGeometryOverride != null -> minOf(specs.widthDp, specs.heightDp).toFloat().coerceAtLeast(480f)
        else -> specs.widthDp.toFloat().coerceAtLeast(480f)
    }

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
            sourceSummary == null ||
                incoming.themeConfig.panelWidthPercent >= 52 ||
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
        portraitPct: Int,
        landscapePct: Int,
        adaptedDp: Int
    ): String {
        val srcName = if (srcFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) "平板" else "手机"
        val hostName = if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) "平板" else "手机"
        if (!isCross) return "同形态设备（$srcName）：面板宽度 ${rawPct}%(≈${srcPanelDp}dp)"
        val suffix = if (heuristic) "（旧备份自动识别）" else ""
        return if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) {
            "$srcName ${srcW}×${srcH}dp (${rawPct}%≈${srcPanelDp}dp) → " +
                "$hostName 竖屏${portraitPct}% / 横屏${landscapePct}%(≈${adaptedDp}dp)，保留原网格列数并等比缩放元素$suffix"
        } else {
            "$srcName ${srcW}×${srcH}dp (${rawPct}%≈${srcPanelDp}dp) → " +
                "$hostName ${portraitPct}%(≈${adaptedDp}dp)，保留原网格列数并等比缩放元素$suffix"
        }
    }
}

internal object CrossFormFactorGeometryHelper {

    @Suppress("LongParameterList")
    fun mapSidePanelDualPercents(
        srcRefW: Float,
        srcPercent: Int,
        hostW: Float,
        hostH: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor
    ): DualOrientationWidths {
        val safeSrcW = srcRefW.coerceAtLeast(320f)
        val portraitW = minOf(hostW, hostH).coerceAtLeast(320f)
        val landscapeW = maxOf(hostW, hostH).coerceAtLeast(320f)
        val srcDp = safeSrcW * srcPercent.coerceIn(30, 100) / 100f
        return when {
            srcFactor == ScreenFormFactor.PHONE && hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED -> {
                val targetDp = (srcDp * 1.25f).coerceIn(360f, 480f)
                val pPct = ((targetDp / portraitW) * 100f).roundToInt().coerceIn(35, 68)
                val lPct = ((targetDp / landscapeW) * 100f).roundToInt().coerceIn(30, 50)
                val effectiveDp = ((portraitW * pPct / 100f) + (landscapeW * lPct / 100f)) / 2f
                DualOrientationWidths(pPct, lPct, effectiveDp)
            }
            srcFactor == ScreenFormFactor.TABLET_OR_UNFOLDED && hostFactor == ScreenFormFactor.PHONE -> {
                val targetDp = srcDp.coerceIn(portraitW * 0.70f, portraitW * 0.88f)
                val pPct = ((targetDp / portraitW) * 100f).roundToInt().coerceIn(70, 88)
                DualOrientationWidths(pPct, pPct, portraitW * pPct / 100f)
            }
            else -> {
                val clamped = srcPercent.coerceIn(30, 100)
                DualOrientationWidths(clamped, clamped, hostW * clamped / 100f)
            }
        }
    }

    fun mapBottomPanelDualPercents(
        srcRefW: Float,
        srcPercent: Int,
        hostW: Float,
        hostH: Float,
        hostFactor: ScreenFormFactor
    ): DualOrientationWidths {
        val safeSrcW = srcRefW.coerceAtLeast(320f)
        val portraitW = minOf(hostW, hostH).coerceAtLeast(320f)
        val landscapeW = maxOf(hostW, hostH).coerceAtLeast(320f)
        val srcDp = safeSrcW * srcPercent.coerceIn(30, 100) / 100f
        return if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) {
            val targetDp = srcDp.coerceIn(560f, 680f)
            val pPct = ((targetDp / portraitW) * 100f).roundToInt().coerceIn(65, 92)
            val lPct = ((targetDp / landscapeW) * 100f).roundToInt().coerceIn(48, 72)
            DualOrientationWidths(pPct, lPct, targetDp)
        } else {
            val targetDp = srcDp.coerceIn(portraitW * 0.86f, portraitW * 0.98f)
            val pPct = ((targetDp / portraitW) * 100f).roundToInt().coerceIn(86, 98)
            DualOrientationWidths(pPct, pPct, targetDp)
        }
    }

    fun adaptPortraitHeight(rawH: Int, hostFactor: ScreenFormFactor): Int =
        if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) rawH.coerceIn(68, 92) else rawH.coerceIn(50, 100)

    fun adaptLandscapeHeight(rawH: Int): Int = rawH.coerceIn(82, 98)

    @Suppress("LongParameterList")
    fun adaptLayout(
        incoming: GlobalMinusOneState,
        current: GlobalMinusOneState,
        assessment: CrossFormFactorAssessment,
        sourceSummary: BackupSourceSummary?,
        hostProfile: ScreenLayoutProfile,
        useCurrentHostPanelWidth: Boolean,
        adaptNestedProfiles: Boolean
    ): GlobalMinusOneState {
        val hostW = hostProfile.widthDp.takeIf { it.isFinite() && it >= 240f } ?: 412f
        val hostH = hostProfile.heightDp.takeIf { it.isFinite() && it >= 240f } ?: 915f
        val portraitW = minOf(hostW, hostH)
        val srcFactor = if (assessment.isCrossFormFactor) assessment.sourceFormFactor else ScreenFormFactor.PHONE
        val srcRefW = resolveLayoutSourceRefWidth(assessment, srcFactor)
        val mainDual = mapSidePanelDualPercents(
            srcRefW, incoming.themeConfig.panelWidthPercent, hostW, hostH, srcFactor, hostProfile.formFactor
        )
        val targetMainDp = if (useCurrentHostPanelWidth) {
            CrossFormFactorPageScaler.resolveCurrentHostMainDp(current.themeConfig, hostProfile)
        } else {
            mainDual.targetDp
        }
        val mainScale = computeMainScale(srcRefW, incoming.themeConfig.panelWidthPercent, targetMainDp)
        val mainTheme = adaptMainTheme(incoming.themeConfig, mainDual, hostProfile.formFactor, mainScale)
        val subPanels = incoming.subPanels.map { sp ->
            CrossFormFactorPageScaler.adaptSubPanel(sp, srcRefW, hostW, hostH, srcFactor, hostProfile.formFactor)
        }
        val advCols = incoming.advancedConfig.gridColumns.coerceIn(8, 64)
        val adaptedPages = adaptAllPages(
            incoming, mainTheme, subPanels, srcRefW, portraitW, targetMainDp,
            hostProfile.formFactor, useCurrentHostPanelWidth, advCols
        )
        val phoneToTablet = srcFactor == ScreenFormFactor.PHONE && hostProfile.isLargeScreen
        val adaptedAdvanced = adaptAdvancedForHost(incoming.advancedConfig, advCols, mainScale, phoneToTablet)
        val nextTrigger = adaptTriggerForHost(incoming.triggerConfig, current.triggerConfig, phoneToTablet)
        val nextBall = if (phoneToTablet) current.suspensionBallConfig else incoming.suspensionBallConfig
        val nextSpots = CrossFormFactorPageScaler.adaptTriggerSpots(
            incoming.triggerSpots, current.triggerSpots, srcRefW, hostW, hostH, srcFactor, hostProfile.formFactor
        )
        val nextProfiles = if (adaptNestedProfiles && incoming.profiles.isNotEmpty()) {
            CrossFormFactorProfileAdapter.adaptProfiles(incoming.profiles, current, sourceSummary, hostProfile)
        } else {
            incoming.profiles
        }
        return incoming.copy(
            themeConfig = mainTheme, subPanels = subPanels, pages = adaptedPages,
            advancedConfig = adaptedAdvanced, triggerConfig = nextTrigger,
            suspensionBallConfig = nextBall, triggerSpots = nextSpots, profiles = nextProfiles
        )
    }

    private fun resolveLayoutSourceRefWidth(
        assessment: CrossFormFactorAssessment,
        srcFactor: ScreenFormFactor
    ): Float = if (srcFactor == ScreenFormFactor.PHONE) {
        minOf(assessment.sourceWidthDp, assessment.sourceHeightDp).toFloat().coerceAtLeast(320f)
    } else {
        assessment.sourceWidthDp.toFloat().coerceAtLeast(480f)
    }

    private fun computeMainScale(srcRefW: Float, rawWidthPct: Int, targetMainDp: Float): Float {
        val oldMainDp = (srcRefW * rawWidthPct.coerceIn(30, 100) / 100f).coerceAtLeast(180f)
        return ((targetMainDp - 20f).coerceAtLeast(160f) / (oldMainDp - 20f).coerceAtLeast(160f)).coerceIn(0.75f, 1.45f)
    }

    @Suppress("LongParameterList")
    private fun adaptAllPages(
        incoming: GlobalMinusOneState,
        mainTheme: ThemeConfig,
        subPanels: List<com.example.globalminusone.data.operations.SubPanelConfig>,
        srcRefW: Float,
        portraitW: Float,
        targetMainDp: Float,
        hostFactor: ScreenFormFactor,
        useCurrentHostPanelWidth: Boolean,
        advCols: Int
    ) = incoming.pages.let { pages ->
        val oldSubMap = incoming.subPanels.associateBy { it.id }
        val newSubMap = subPanels.associateBy { it.id }
        pages.map { page ->
            val oldSp = oldSubMap[page.subPanelId]
            val newSp = newSubMap[page.subPanelId]
            val oldPanelDp = CrossFormFactorPageScaler.resolveSourcePagePanelDp(incoming.themeConfig, oldSp, srcRefW)
            val newPanelDp = if (useCurrentHostPanelWidth && newSp == null) targetMainDp
            else CrossFormFactorPageScaler.resolveTargetPagePanelDp(mainTheme, newSp, portraitW, hostFactor)
            CrossFormFactorPageScaler.adaptPagePreservingLayout(page, oldPanelDp, newPanelDp, advCols)
        }
    }

    private fun adaptAdvancedForHost(
        adv: com.example.globalminusone.data.AdvancedConfig,
        advCols: Int,
        scale: Float,
        phoneToTablet: Boolean
    ): com.example.globalminusone.data.AdvancedConfig {
        val oldUnit = adv.heightUnitDp.coerceIn(0, 48)
        val scaledUnit = if (oldUnit > 0) (oldUnit * scale).roundToInt().coerceIn(4, 48) else 0
        return adv.copy(
            gridColumns = advCols,
            heightUnitDp = scaledUnit,
            autoCloseInLandscape = if (phoneToTablet) false else adv.autoCloseInLandscape
        )
    }

    private fun adaptTriggerForHost(
        incoming: com.example.globalminusone.data.TriggerConfig,
        current: com.example.globalminusone.data.TriggerConfig,
        phoneToTablet: Boolean
    ): com.example.globalminusone.data.TriggerConfig {
        if (!phoneToTablet) return incoming
        val safeBehavior = current.landscapeBehavior
            .takeIf { it != LandscapeTriggerBehavior.HIDE } ?: LandscapeTriggerBehavior.ALLOW_DIRECT
        return current.copy(hideInLandscape = false, landscapeBehavior = safeBehavior).syncLegacyMirrors()
    }

    fun adaptMainTheme(
        theme: ThemeConfig,
        dual: DualOrientationWidths,
        hostFactor: ScreenFormFactor,
        scale: Float
    ): ThemeConfig {
        val pH = adaptPortraitHeight(theme.panelHeightPercent, hostFactor)
        val landOverride = if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) {
            PanelGeometryOverride(
                panelWidthPercent = dual.landscapePercent,
                panelHeightPercent = adaptLandscapeHeight(theme.panelHeightPercent),
                panelHorizontalOffsetPercent = 0,
                panelVerticalPositionPercent = theme.panelVerticalPositionPercent,
                edgeMarginPercent = theme.edgeMarginPercent
            ).normalized()
        } else {
            null
        }
        val scaledSpacing = (theme.cardSpacingDp * scale).roundToInt().coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP)
        return theme.copy(
            panelWidthPercent = dual.portraitPercent, panelHeightPercent = pH,
            panelHorizontalOffsetPercent = 0, cardSpacingDp = scaledSpacing,
            ignoreLargeScreenWidthCap = false, landscapeGeometryOverride = landOverride
        ).normalizedPanelGeometry()
    }
}
