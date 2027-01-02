package com.example.globalminusone.service.overlay

import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.BALL_POS_MAX_PERCENT
import com.example.globalminusone.data.policy.BALL_POS_MIN_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_X_PERCENT
import com.example.globalminusone.data.policy.ScenarioRuntimeSignals
import com.example.globalminusone.data.policy.resolveScenarioTriggerProtection
import com.example.globalminusone.data.policy.sanitizeBallPosPercent

/** Shared visibility rules for both edge triggers and newly created floating balls. */
internal object OverlayVisibilityPolicy {
    fun isBlacklisted(state: GlobalMinusOneState, foregroundPackage: String): Boolean =
        foregroundPackage.isNotBlank() && foregroundPackage in state.advancedConfig.blacklistPackages

    fun resolveEffectiveLandscapeBehavior(
        state: GlobalMinusOneState,
        spotOverride: LandscapeTriggerBehavior? = null
    ): LandscapeTriggerBehavior {
        if (spotOverride != null && spotOverride != LandscapeTriggerBehavior.CUSTOM_PER_SPOT) {
            return spotOverride
        }
        val global = state.triggerConfig.resolvedLandscapeBehavior()
        return if (global == LandscapeTriggerBehavior.CUSTOM_PER_SPOT) {
            LandscapeTriggerBehavior.HIDE
        } else {
            global
        }
    }

    fun shouldForceSecondSlideInLandscape(
        state: GlobalMinusOneState,
        isLandscape: Boolean,
        isLargeScreen: Boolean = false,
        spotLandscapeBehavior: LandscapeTriggerBehavior? = null
    ): Boolean = isLandscape &&
        !isLargeScreen &&
        resolveEffectiveLandscapeBehavior(state, spotLandscapeBehavior) == LandscapeTriggerBehavior.SECOND_SLIDE

    fun shouldShowTrigger(
        state: GlobalMinusOneState,
        foregroundPackage: String,
        isLandscape: Boolean,
        panelVisible: Boolean,
        now: Long = System.currentTimeMillis(),
        signals: ScenarioRuntimeSignals? = null,
        isTempPaused: Boolean? = null,
        isLargeScreen: Boolean = false,
        spotLandscapeBehavior: LandscapeTriggerBehavior? = null
    ): Boolean = state.triggerConfig.run {
        val effectiveSignals = signals ?: ScenarioRuntimeSignals(
            foregroundPackage = foregroundPackage,
            isLandscape = isLandscape
        )
        val paused = isTempPaused ?: isTempDisabled(now)
        val scenarioHidden = resolveScenarioTriggerProtection(state, foregroundPackage, effectiveSignals).hideTrigger
        val hiddenByLandscape = isLandscape &&
            !isLargeScreen &&
            resolveEffectiveLandscapeBehavior(state, spotLandscapeBehavior) == LandscapeTriggerBehavior.HIDE
        val blocked = isBlacklisted(state, foregroundPackage) || scenarioHidden || hiddenByLandscape
        serviceEnabled && !blocked && !panelVisible && !paused
    }

    /**
     * BUG-002 fix: When `advancedConfig.autoCloseInLandscape` is enabled and the device
     * enters or is in landscape orientation while the panel is open or opening, the panel
     * must automatically close on phones (tablets use landscape as their primary orientation).
     */
    fun shouldAutoClosePanelInLandscape(
        state: GlobalMinusOneState,
        isLandscape: Boolean,
        panelOpenOrOpening: Boolean,
        isLargeScreen: Boolean = false
    ): Boolean = isLandscape && !isLargeScreen && panelOpenOrOpening && state.advancedConfig.autoCloseInLandscape

    /**
     * BUG-003 fix: Optional horizontal edge-snap for the suspension ball after a drag gesture.
     */
    fun snapSuspensionBallXPercent(posXPercent: Float, snapToEdge: Boolean): Float {
        val clamped = sanitizeBallPosPercent(posXPercent, DEFAULT_BALL_POS_X_PERCENT)
        if (!snapToEdge) return clamped
        return if (clamped < 0.5f) BALL_POS_MIN_PERCENT else BALL_POS_MAX_PERCENT
    }

    /** Velocity-aware horizontal edge-snap: fast horizontal flick snaps to the flicked side. */
    fun snapSuspensionBallXPercentWithVelocity(
        posXPercent: Float,
        velocityXFractionPerSec: Float,
        snapToEdge: Boolean
    ): Float {
        val clamped = sanitizeBallPosPercent(posXPercent, DEFAULT_BALL_POS_X_PERCENT)
        if (!snapToEdge) return clamped
        val safeVel = velocityXFractionPerSec.takeIf { it.isFinite() } ?: 0f
        return when {
            safeVel >= 0.9f -> BALL_POS_MAX_PERCENT
            safeVel <= -0.9f -> BALL_POS_MIN_PERCENT
            else -> snapSuspensionBallXPercent(clamped, true)
        }
    }

    fun resolveTriggerOpenAnchor(
        showSideMode: ShowSideMode,
        position: TriggerPosition,
        action: GestureAction? = null,
        currentActiveAnchor: PanelAnchor = PanelAnchor.LEFT
    ): PanelAnchor = when (showSideMode) {
        ShowSideMode.LEFT -> PanelAnchor.LEFT
        ShowSideMode.RIGHT -> PanelAnchor.RIGHT
        ShowSideMode.BOTTOM -> PanelAnchor.BOTTOM
        ShowSideMode.FOLLOW_TRIGGER -> when {
            action == GestureAction.BOTTOM_OPEN_NOS -> PanelAnchor.BOTTOM
            action == GestureAction.RIGHT_OPEN_NOS -> PanelAnchor.RIGHT
            action == GestureAction.LEFT_OPEN_NOS -> PanelAnchor.LEFT
            position == TriggerPosition.BOTTOM -> PanelAnchor.BOTTOM
            position == TriggerPosition.RIGHT -> PanelAnchor.RIGHT
            position == TriggerPosition.LEFT -> PanelAnchor.LEFT
            else -> currentActiveAnchor
        }
    }

    fun resolveTriggerOpenSide(
        showSideMode: ShowSideMode,
        position: TriggerPosition,
        action: GestureAction? = null,
        currentActiveSide: TriggerSide = TriggerSide.LEFT
    ): TriggerSide = resolveTriggerOpenAnchor(
        showSideMode = showSideMode,
        position = position,
        action = action,
        currentActiveAnchor = PanelAnchor.fromTriggerSide(currentActiveSide)
    ).toLegacyTriggerSide(currentActiveSide)
}

/** Pure rules controlling SurfaceFlinger blur and focus during panel transitions. */
internal object PanelWindowBlurPolicy {
    fun effectiveBlurRadius(
        configuredRadius: Int,
        authorizationPending: Boolean,
        panelVisible: Boolean,
        panelClosing: Boolean,
        openProgress: Float
    ): Int {
        if (configuredRadius <= 0 || authorizationPending || !panelVisible || panelClosing) return 0
        return if (openProgress >= 0.999f) configuredRadius else 0
    }
}

internal fun screenshotOrientationMatches(bitmapWidth: Int, bitmapHeight: Int, displayWidth: Int, displayHeight: Int): Boolean {
    if (minOf(bitmapWidth, bitmapHeight, displayWidth, displayHeight) <= 0) return false
    return (bitmapWidth > bitmapHeight) == (displayWidth > displayHeight)
}

internal data class PanelEdgeRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Edge gesture exclusion applies to visible vertical edge bars except side-pulldown mode. */
internal fun shouldApplyEdgeGestureExclusion(
    enabled: Boolean,
    isVisible: Boolean,
    triggerWay: TriggerWay,
    position: TriggerPosition
): Boolean = enabled &&
    isVisible &&
    triggerWay != TriggerWay.SIDE_PULLDOWN &&
    (position == TriggerPosition.LEFT || position == TriggerPosition.RIGHT)

/** The actual edge trigger is the only exclusion owner; the full panel never reserves a second band. */
internal fun triggerEdgeExclusions(width: Int, height: Int, density: Float, visible: Boolean,
    verticalEdge: Boolean): List<PanelEdgeRect> {
    if (!visible || !verticalEdge || width <= 0 || height <= 0 || !density.isFinite() || density <= 0) return emptyList()
    val extent = minOf((200 * density).toInt().coerceAtLeast(0), height)
    if (extent == 0) return emptyList()
    val start = (height - extent) / 2
    return listOf(PanelEdgeRect(0, start, width, start + extent))
}

internal data class OverlayUpdates(val triggers: Boolean, val ball: Boolean, val eye: Boolean,
    val blur: Boolean, val visibility: Boolean)

/** Card text, selection, file preferences and blacklist changes must not rebuild unrelated WindowManager views. */
internal fun overlayUpdates(old: GlobalMinusOneState?, next: GlobalMinusOneState): OverlayUpdates {
    val triggerConfigChanged = old == null || (
        old.triggerConfig != next.triggerConfig &&
            old.triggerConfig.copy(blacklistPackages = emptyList()) !=
            next.triggerConfig.copy(blacklistPackages = emptyList())
        )
    val trigger = triggerConfigChanged ||
        old.triggerSpots != next.triggerSpots ||
        old.advancedConfig.highestOverlayLevel != next.advancedConfig.highestOverlayLevel ||
        old.advancedConfig.scenarioModes != next.advancedConfig.scenarioModes
    return OverlayUpdates(trigger,
        trigger || old?.suspensionBallConfig != next.suspensionBallConfig,
        old == null || old.advancedConfig.eyeProtectionEnabled != next.advancedConfig.eyeProtectionEnabled ||
            old.advancedConfig.eyeProtectionColorHex != next.advancedConfig.eyeProtectionColorHex,
        old == null || old.themeConfig.backgroundBlurRadius != next.themeConfig.backgroundBlurRadius,
        old == null || old.advancedConfig.blacklistPackages != next.advancedConfig.blacklistPackages ||
            old.advancedConfig.autoCloseInLandscape != next.advancedConfig.autoCloseInLandscape)
}
