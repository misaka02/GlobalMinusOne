package com.example.globalminusone.data.backup

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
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
class CrossFormFactorAssessment(
    val isCrossFormFactor: Boolean, val detectedByHeuristic: Boolean,
    val sourceFormFactor: ScreenFormFactor, val hostFormFactor: ScreenFormFactor,
    val sourceWidthDp: Int, val sourceHeightDp: Int,
    val sourcePanelWidthPercent: Int, val sourcePanelWidthDp: Int,
    val adaptedPanelWidthPercent: Int, val adaptedPanelWidthDp: Int,
    val summaryLine: String,
    val adaptedPortraitWidthPercent: Int = adaptedPanelWidthPercent,
    val adaptedLandscapeWidthPercent: Int = adaptedPanelWidthPercent,
    val hasExplicitSourceMetrics: Boolean = !detectedByHeuristic
)

@Immutable
data class MissingAppsReport(
    val missingPackages: Set<String>, val missingComponentCount: Int, val invalidWidgetCount: Int = 0
) {
    val hasAnyFindings: Boolean get() = missingComponentCount > 0 || invalidWidgetCount > 0
}

@Immutable
data class CrossFormFactorAdaptationResult(
    val state: GlobalMinusOneState, val assessment: CrossFormFactorAssessment, val missingApps: MissingAppsReport
)

internal data class DualOrientationWidths(val portraitPercent: Int, val landscapePercent: Int, val targetDp: Float)

internal class CrossFormFactorScreenContext(
    val srcRefW: Float, val srcRefH: Float, val hostW: Float, val hostH: Float,
    val srcFactor: ScreenFormFactor, val hostFactor: ScreenFormFactor
) {
    val portraitW: Float get() = minOf(hostW, hostH).coerceAtLeast(320f)
    val portraitH: Float get() = maxOf(hostW, hostH).coerceAtLeast(560f)
    val landscapeW: Float get() = maxOf(hostW, hostH).coerceAtLeast(320f)
    val landscapeH: Float get() = minOf(hostW, hostH).coerceAtLeast(320f)
    val isTabletHost: Boolean get() = hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED
    val isPhoneToTablet: Boolean get() = srcFactor == ScreenFormFactor.PHONE && isTabletHost
}

internal fun ThemeConfig.toGeometryOverride(): PanelGeometryOverride = PanelGeometryOverride(
    panelWidthPercent, panelHeightPercent, panelHorizontalOffsetPercent, panelVerticalPositionPercent, edgeMarginPercent
)

internal data class AdaptedPanelGeometry(
    val portrait: PanelGeometryOverride, val landscape: PanelGeometryOverride?, val targetDp: Float, val scale: Float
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
        val srcRefW = resolveSourceReferenceWidthDp(
            specs.factor, specs.widthDp, specs.heightDp, incoming.themeConfig.landscapeGeometryOverride != null
        )
        val srcPanelDp = (srcRefW * rawPct / 100f).roundToInt().coerceAtLeast(180)
        val hostW = hostProfile.widthDp.takeIf { it.isFinite() && it >= 240f } ?: 412f
        val hostH = hostProfile.heightDp.takeIf { it.isFinite() && it >= 240f } ?: 915f
        val isBottomMain = CrossFormFactorGeometryHelper.isBottomMainPanel(incoming)
        val dual = if (isCross) {
            CrossFormFactorGeometryHelper.mapPanelDualPercents(
                srcRefW = srcRefW,
                srcPercent = rawPct,
                hostW = hostW,
                hostH = hostH,
                srcFactor = specs.factor,
                hostFactor = hostProfile.formFactor,
                isBottom = isBottomMain
            )
        } else {
            DualOrientationWidths(rawPct, rawPct, srcPanelDp.toFloat())
        }
        val activePct = if (hostProfile.isLandscape) dual.landscapePercent else dual.portraitPercent
        val activeDp = dual.targetDp.roundToInt().coerceAtLeast(180)
        val summary = formatAssessmentLine(isCross, specs, hostProfile.formFactor, rawPct, srcPanelDp, dual, activeDp)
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
        val shouldSmartAdapt = assessment.isCrossFormFactor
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
        val nextTheme = curT.toGeometryOverride().applyTo(incoming.themeConfig).copy(
            coverStatusBar = curT.coverStatusBar, adaptLandscapeGeometry = curT.adaptLandscapeGeometry,
            ignoreLargeScreenWidthCap = curT.ignoreLargeScreenWidthCap,
            landscapeGeometryOverride = curT.landscapeGeometryOverride
        )
        return incoming.copy(
            themeConfig = nextTheme, triggerConfig = current.triggerConfig,
            suspensionBallConfig = current.suspensionBallConfig, triggerSpots = current.triggerSpots,
            advancedConfig = incoming.advancedConfig.copy(autoCloseInLandscape = current.advancedConfig.autoCloseInLandscape)
        )
    }

    private data class ResolvedSourceSpecs(val factor: ScreenFormFactor, val heuristic: Boolean, val widthDp: Int, val heightDp: Int)

    internal fun resolveSourceReferenceWidthDp(
        factor: ScreenFormFactor,
        widthDp: Int,
        heightDp: Int,
        hasLandscapeOverride: Boolean
    ): Float = when {
        factor == ScreenFormFactor.PHONE -> minOf(widthDp, heightDp).toFloat().coerceAtLeast(320f)
        hasLandscapeOverride -> minOf(widthDp, heightDp).toFloat().coerceAtLeast(480f)
        else -> widthDp.toFloat().coerceAtLeast(480f)
    }

    internal fun resolveSourceReferenceHeightDp(
        factor: ScreenFormFactor,
        widthDp: Int,
        heightDp: Int,
        hasLandscapeOverride: Boolean
    ): Float = when {
        factor == ScreenFormFactor.PHONE -> maxOf(widthDp, heightDp).toFloat().coerceAtLeast(560f)
        hasLandscapeOverride -> maxOf(widthDp, heightDp).toFloat().coerceAtLeast(640f)
        else -> heightDp.toFloat().coerceAtLeast(560f)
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
        // Without explicit source screen metrics, never infer tablet form factor on a phone solely
        // from a narrow panelWidthPercent (<= 48%): narrow phone sidebars are a common user setup.
        val fallbackW = hostProfile.widthDp.roundToInt().coerceAtLeast(360)
        val fallbackH = hostProfile.heightDp.roundToInt().coerceAtLeast(640)
        return ResolvedSourceSpecs(hostProfile.formFactor, false, fallbackW, fallbackH)
    }

    private fun formatAssessmentLine(
        isCross: Boolean, specs: ResolvedSourceSpecs, hostFactor: ScreenFormFactor,
        rawPct: Int, srcPanelDp: Int, dual: DualOrientationWidths, adaptedDp: Int
    ): String {
        val srcName = if (specs.factor == ScreenFormFactor.TABLET_OR_UNFOLDED) "平板" else "手机"
        val hostName = if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) "平板" else "手机"
        if (!isCross) return "同形态设备（$srcName）：面板宽度 ${rawPct}%(≈${srcPanelDp}dp)"
        val suffix = if (specs.heuristic) "（旧备份自动识别）" else ""
        val target = if (hostFactor == ScreenFormFactor.TABLET_OR_UNFOLDED) {
            "竖屏${dual.portraitPercent}% / 横屏${dual.landscapePercent}%"
        } else "${dual.portraitPercent}%"
        return "$srcName ${specs.widthDp}×${specs.heightDp}dp (${rawPct}%≈${srcPanelDp}dp) → " +
            "$hostName $target(≈${adaptedDp}dp)，保留原网格列数并等比缩放元素$suffix"
    }
}

internal object CrossFormFactorGeometryHelper {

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

    fun isBottomMainPanel(incoming: GlobalMinusOneState): Boolean =
        incoming.triggerConfig.defaultShowSide == ShowSideMode.BOTTOM ||
            (incoming.triggerConfig.defaultShowSide == ShowSideMode.FOLLOW_TRIGGER &&
                incoming.triggerConfig.triggerPosition == TriggerPosition.BOTTOM)

    fun mapPanelDualPercents(
        srcRefW: Float,
        srcPercent: Int,
        hostW: Float,
        hostH: Float,
        srcFactor: ScreenFormFactor,
        hostFactor: ScreenFormFactor,
        isBottom: Boolean
    ): DualOrientationWidths = if (isBottom) {
        mapBottomPanelDualPercents(srcRefW, srcPercent, hostW, hostH, hostFactor)
    } else {
        mapSidePanelDualPercents(srcRefW, srcPercent, hostW, hostH, srcFactor, hostFactor)
    }

    fun adaptPanelGeometry(
        source: PanelGeometryOverride,
        ctx: CrossFormFactorScreenContext,
        isBottom: Boolean = false
    ): AdaptedPanelGeometry {
        val dual = mapPanelDualPercents(
            srcRefW = ctx.srcRefW,
            srcPercent = source.panelWidthPercent,
            hostW = ctx.hostW,
            hostH = ctx.hostH,
            srcFactor = ctx.srcFactor,
            hostFactor = ctx.hostFactor,
            isBottom = isBottom
        )
        val scale = computeMainScale(ctx.srcRefW, source.panelWidthPercent, dual.targetDp)
        val vPos = source.panelVerticalPositionPercent.coerceIn(0, 100)
        fun buildOverride(wPct: Int, sW: Float, sH: Float, land: Boolean) = PanelGeometryOverride(
            panelWidthPercent = wPct,
            panelHeightPercent = CrossFormFactorPageScaler.adaptPanelHeightPercent(
                source.panelHeightPercent, ctx.srcRefH, sH, scale, ctx.hostFactor, land, isBottom
            ),
            panelHorizontalOffsetPercent = CrossFormFactorPageScaler.adaptHorizontalOffsetPercent(
                source.panelHorizontalOffsetPercent, ctx.srcRefW, source.panelWidthPercent, sW, wPct, scale, isBottom
            ),
            panelVerticalPositionPercent = vPos,
            edgeMarginPercent = CrossFormFactorPageScaler.adaptEdgeMarginPercent(source.edgeMarginPercent, ctx.srcRefW, sW)
        ).normalized()
        val portrait = buildOverride(dual.portraitPercent, ctx.portraitW, ctx.portraitH, false)
        val landscape = if (ctx.isTabletHost) buildOverride(dual.landscapePercent, ctx.landscapeW, ctx.landscapeH, true) else null
        return AdaptedPanelGeometry(portrait, landscape, dual.targetDp, scale)
    }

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
        val srcFactor = assessment.sourceFormFactor
        val hasLandOvr = incoming.themeConfig.landscapeGeometryOverride != null
        val ctx = CrossFormFactorScreenContext(
            srcRefW = CrossFormFactorBackupAdapter.resolveSourceReferenceWidthDp(
                srcFactor, assessment.sourceWidthDp, assessment.sourceHeightDp, hasLandOvr
            ),
            srcRefH = CrossFormFactorBackupAdapter.resolveSourceReferenceHeightDp(
                srcFactor, assessment.sourceWidthDp, assessment.sourceHeightDp, hasLandOvr
            ),
            hostW = hostW, hostH = hostH, srcFactor = srcFactor, hostFactor = hostProfile.formFactor
        )
        val isBottomMain = isBottomMainPanel(incoming)
        val mainGeo = adaptPanelGeometry(incoming.themeConfig.toGeometryOverride(), ctx, isBottomMain)
        val targetMainDp = if (useCurrentHostPanelWidth) {
            CrossFormFactorPageScaler.resolveCurrentHostMainDp(current.themeConfig, hostProfile)
        } else {
            mainGeo.targetDp
        }
        val mainScale = computeMainScale(ctx.srcRefW, incoming.themeConfig.panelWidthPercent, targetMainDp)
        val mainTheme = adaptMainTheme(incoming.themeConfig, ctx, mainScale, isBottomMain, mainGeo)
        val subPanels = incoming.subPanels.map { sp -> CrossFormFactorPageScaler.adaptSubPanel(sp, ctx) }
        val advCols = incoming.advancedConfig.gridColumns.coerceIn(8, 64)
        val adaptedPages = adaptAllPages(
            incoming, mainTheme, subPanels, ctx, targetMainDp, useCurrentHostPanelWidth, advCols
        )
        val adaptedAdvanced = adaptAdvancedForHost(incoming.advancedConfig, advCols, mainScale, ctx.isPhoneToTablet)
        val nextTrigger = adaptTriggerForHost(incoming.triggerConfig, current.triggerConfig, ctx.isPhoneToTablet)
        val nextBall = if (ctx.isPhoneToTablet) current.suspensionBallConfig else incoming.suspensionBallConfig
        val nextSpots = CrossFormFactorPageScaler.adaptTriggerSpots(incoming.triggerSpots, current.triggerSpots, ctx)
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

    private fun computeMainScale(srcRefW: Float, rawWidthPct: Int, targetMainDp: Float): Float {
        val oldMainDp = (srcRefW * rawWidthPct.coerceIn(30, 100) / 100f).coerceAtLeast(180f)
        return ((targetMainDp - 20f).coerceAtLeast(160f) / (oldMainDp - 20f).coerceAtLeast(160f)).coerceIn(0.75f, 1.45f)
    }

    private fun adaptAllPages(
        incoming: GlobalMinusOneState,
        mainTheme: ThemeConfig,
        subPanels: List<com.example.globalminusone.data.operations.SubPanelConfig>,
        ctx: CrossFormFactorScreenContext,
        targetMainDp: Float,
        useCurrentHostPanelWidth: Boolean,
        advCols: Int
    ) = incoming.pages.let { pages ->
        val oldSubMap = incoming.subPanels.associateBy { it.id }
        val newSubMap = subPanels.associateBy { it.id }
        pages.map { page ->
            val oldSp = oldSubMap[page.subPanelId]
            val newSp = newSubMap[page.subPanelId]
            val oldPanelDp = CrossFormFactorPageScaler.resolveSourcePagePanelDp(incoming.themeConfig, oldSp, ctx.srcRefW)
            val newPanelDp = if (useCurrentHostPanelWidth && (newSp == null || newSp.inheritGeometry)) targetMainDp
            else CrossFormFactorPageScaler.resolveTargetPagePanelDp(mainTheme, newSp, ctx.portraitW, ctx.hostFactor)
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
        ctx: CrossFormFactorScreenContext,
        scaleOverride: Float? = null,
        isBottom: Boolean = false,
        precomputed: AdaptedPanelGeometry? = null
    ): ThemeConfig {
        val adapted = precomputed ?: adaptPanelGeometry(theme.toGeometryOverride(), ctx, isBottom)
        val scale = scaleOverride ?: adapted.scale
        val scaledSpacing = (theme.cardSpacingDp * scale).roundToInt().coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP)
        return adapted.portrait.applyTo(theme).copy(
            cardSpacingDp = scaledSpacing,
            ignoreLargeScreenWidthCap = false,
            landscapeGeometryOverride = adapted.landscape
        ).normalizedPanelGeometry()
    }
}
