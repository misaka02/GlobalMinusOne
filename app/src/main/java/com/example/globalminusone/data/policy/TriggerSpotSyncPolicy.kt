package com.example.globalminusone.data.policy

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val BALL_POS_MIN_PERCENT = 0.02f
internal const val BALL_POS_MAX_PERCENT = 0.98f
internal const val DEFAULT_BALL_POS_X_PERCENT = 0.92f
internal const val DEFAULT_BALL_POS_Y_PERCENT = 0.65f
internal const val MIN_BALL_RADIUS_DP = 12
internal const val MAX_BALL_RADIUS_DP = 44
internal const val MIN_BALL_ALPHA = 0.15f
internal const val MAX_BALL_ALPHA = 1.0f
internal const val DEFAULT_BALL_ALPHA = 0.75f
internal const val MIN_TOUCH_WIDTH_PERCENT = 1
internal const val MAX_TOUCH_WIDTH_PERCENT = 20
internal const val MIN_TOUCH_HEIGHT_PERCENT = 5
internal const val MAX_TOUCH_HEIGHT_PERCENT = 100
internal const val MIN_TOUCH_OFFSET_PERCENT = 0
internal const val MAX_TOUCH_OFFSET_PERCENT = 100
internal const val MIN_TOUCH_ALPHA = 0.05f
internal const val MAX_TOUCH_ALPHA = 1.0f
internal const val DEFAULT_TOUCH_ALPHA = 0.45f
internal const val MIN_TRIGGER_SWIPE_DP = 16
internal const val MAX_TRIGGER_SWIPE_DP = 160
internal const val MIN_SECOND_SLIDE_TIMEOUT_MS = 400
internal const val MAX_SECOND_SLIDE_TIMEOUT_MS = 4000
internal const val MIN_SIDE_PULL_OFFSET_DP = -1
internal const val MAX_SIDE_PULL_OFFSET_DP = 160

internal val PRIMARY_TRIGGER_SPOT_IDS = setOf(
    PRIMARY_EDGE_SPOT_ID,
    PRIMARY_EDGE_LEFT_SPOT_ID,
    PRIMARY_EDGE_RIGHT_SPOT_ID,
    PRIMARY_BALL_SPOT_ID
)

internal fun sanitizeBallPosPercent(value: Float, fallback: Float): Float =
    value.sanitizeFiniteIn(BALL_POS_MIN_PERCENT, BALL_POS_MAX_PERCENT, fallback)

internal fun sanitizeSuspensionBallConfig(
    ball: SuspensionBallConfig,
    fallback: SuspensionBallConfig = SuspensionBallConfig()
): SuspensionBallConfig {
    val fallbackX = fallback.posXPercent.sanitizeFiniteIn(BALL_POS_MIN_PERCENT, BALL_POS_MAX_PERCENT, DEFAULT_BALL_POS_X_PERCENT)
    val fallbackY = fallback.posYPercent.sanitizeFiniteIn(BALL_POS_MIN_PERCENT, BALL_POS_MAX_PERCENT, DEFAULT_BALL_POS_Y_PERCENT)
    val fallbackAlpha = fallback.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA)
    return ball.copy(
        radiusDp = ball.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        alpha = ball.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, fallbackAlpha),
        posXPercent = sanitizeBallPosPercent(ball.posXPercent, fallbackX),
        posYPercent = sanitizeBallPosPercent(ball.posYPercent, fallbackY)
    )
}

internal fun applyTriggerConfigUpdate(
    current: GlobalMinusOneState,
    transform: (TriggerConfig) -> TriggerConfig
): GlobalMinusOneState {
    val updated = transform(current.triggerConfig)
    val normalized = TriggerModeProfilePolicy.normalizeTriggerConfig(
        updated,
        clampMinimumSwipeDistance = true
    )
    return current.copy(
        triggerConfig = normalized,
        triggerSpots = syncPrimaryTriggerSpotsFromTriggerConfig(current, normalized),
        advancedConfig = if (current.advancedConfig.autoStartOnBoot == normalized.autoStartOnBoot) {
            current.advancedConfig
        } else {
            current.advancedConfig.copy(autoStartOnBoot = normalized.autoStartOnBoot)
        }
    )
}

internal fun applySuspensionBallConfigUpdate(
    current: GlobalMinusOneState,
    transform: (SuspensionBallConfig) -> SuspensionBallConfig
): GlobalMinusOneState {
    val updated = sanitizeSuspensionBallConfig(transform(current.suspensionBallConfig), current.suspensionBallConfig)
    return current.copy(
        suspensionBallConfig = updated,
        triggerSpots = syncTriggerSpotsFromSuspensionBallConfig(current, updated)
    )
}

internal fun syncPrimaryTriggerSpotsFromTriggerConfig(
    current: GlobalMinusOneState,
    updatedTrigger: TriggerConfig
): List<TriggerSpotConfig> {
    if (current.triggerSpots.isEmpty()) return emptyList()
    if (!hasTriggerSpotProjectedFieldChanged(current.triggerConfig, updatedTrigger)) return current.triggerSpots

    val existingPrimary = current.triggerSpots.filter { it.id in PRIMARY_TRIGGER_SPOT_IDS }
    val extraSpots = current.triggerSpots.filterNot { it.id in PRIMARY_TRIGGER_SPOT_IDS }
    val wayChanged = current.triggerConfig.triggerWay != updatedTrigger.triggerWay
    if (existingPrimary.isEmpty() && !wayChanged) return current.triggerSpots

    val freshPrimary = buildPrimaryTriggerSpots(updatedTrigger, current.suspensionBallConfig)
        .map { mergeMatchedPrimarySpot(it, existingPrimary, wayChanged) }
    val primaryBudget = (MAX_TRIGGER_SPOTS - extraSpots.size).coerceAtLeast(0)
    val merged = freshPrimary.take(primaryBudget) + extraSpots
    return if (shouldCollapseToZeroMigration(extraSpots, merged)) emptyList() else merged
}

private fun mergeMatchedPrimarySpot(
    fresh: TriggerSpotConfig,
    existingPrimary: List<TriggerSpotConfig>,
    wayChanged: Boolean
): TriggerSpotConfig {
    val matched = existingPrimary.firstOrNull { it.id == fresh.id } ?: existingPrimary.singleOrNull() ?: return fresh
    return fresh.copy(
        name = if (matched.id == fresh.id) matched.name else fresh.name,
        enabled = if (wayChanged) true else matched.enabled,
        bindingMode = matched.bindingMode,
        boundSubPanelId = matched.boundSubPanelId,
        initialPageId = matched.initialPageId,
        geometryOverride = matched.geometryOverride,
        landscapeGeometryOverride = matched.landscapeGeometryOverride
    )
}

private fun shouldCollapseToZeroMigration(
    extraSpots: List<TriggerSpotConfig>,
    merged: List<TriggerSpotConfig>
): Boolean = extraSpots.isEmpty() &&
    (merged.isEmpty() || (merged.size == 1 && isPlainPrimaryTriggerSpot(merged.single())))

internal fun syncTriggerSpotsFromSuspensionBallConfig(
    current: GlobalMinusOneState,
    updatedBall: SuspensionBallConfig
): List<TriggerSpotConfig> {
    if (current.triggerSpots.isEmpty()) return emptyList()
    val diff = computeBallSyncDiff(current.suspensionBallConfig, updatedBall)
    if (!diff.anyChanged) return current.triggerSpots
    return current.triggerSpots.map { spot ->
        when {
            spot.spotType != TriggerSpotType.FLOATING_BALL -> spot
            spot.id == PRIMARY_BALL_SPOT_ID -> syncPrimaryBallSpot(spot, updatedBall, diff)
            else -> syncSecondaryBallSpot(spot, updatedBall, diff)
        }
    }
}

private class BallSyncDiff(
    val snap: Boolean,
    val radius: Boolean,
    val alpha: Boolean,
    val breathe: Boolean,
    val showSide: Boolean,
    val pos: Boolean,
    val gestures: Boolean,
    val vibrate: Boolean,
    val useSystemVibrate: Boolean
) {
    private val appearanceChanged: Boolean get() = radius || alpha || breathe
    private val hapticsChanged: Boolean get() = vibrate || useSystemVibrate
    private val behaviorChanged: Boolean get() = snap || showSide || pos || gestures
    val anyChanged: Boolean get() = appearanceChanged || behaviorChanged || hapticsChanged
}

private fun computeBallSyncDiff(old: SuspensionBallConfig, next: SuspensionBallConfig): BallSyncDiff = BallSyncDiff(
    snap = old.snapToEdge != next.snapToEdge,
    radius = old.radiusDp != next.radiusDp,
    alpha = old.alpha != next.alpha,
    breathe = old.breatheMode != next.breatheMode,
    showSide = old.defaultShowSide != next.defaultShowSide,
    pos = old.posXPercent != next.posXPercent || old.posYPercent != next.posYPercent,
    gestures = hasBallTapActionsChanged(old, next) || hasBallSwipeActionsChanged(old, next),
    vibrate = old.vibrate != next.vibrate,
    useSystemVibrate = old.useSystemVibrate != next.useSystemVibrate
)

private fun syncPrimaryBallSpot(
    spot: TriggerSpotConfig,
    ball: SuspensionBallConfig,
    diff: BallSyncDiff
): TriggerSpotConfig {
    val safeSpotX = sanitizeBallPosPercent(spot.ballPosXPercent, DEFAULT_BALL_POS_X_PERCENT)
    val safeSpotY = sanitizeBallPosPercent(spot.ballPosYPercent, DEFAULT_BALL_POS_Y_PERCENT)
    val safeBallX = sanitizeBallPosPercent(ball.posXPercent, safeSpotX)
    val safeBallY = sanitizeBallPosPercent(ball.posYPercent, safeSpotY)
    val nextX = when {
        diff.snap && ball.snapToEdge -> snapBallSpotXPercent(if (diff.pos) safeBallX else safeSpotX)
        diff.pos -> safeBallX
        else -> safeSpotX
    }
    val nextY = if (diff.pos) safeBallY else safeSpotY
    return spot.copy(
        ballRadiusDp = ball.radiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        ballAlpha = ball.alpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA),
        ballPosXPercent = nextX,
        ballPosYPercent = nextY,
        ballAutoSnap = ball.snapToEdge,
        ballBreatheMode = ball.breatheMode,
        openAnchorMode = ball.defaultShowSide,
        vibrate = if (diff.vibrate) ball.vibrate else spot.vibrate,
        useSystemVibrate = if (diff.useSystemVibrate) ball.useSystemVibrate else spot.useSystemVibrate,
        singleTapAction = ball.singleTapAction,
        doubleTapAction = ball.doubleTapAction,
        longPressAction = ball.longPressAction,
        swipeUpAction = ball.swipeUpAction,
        swipeDownAction = ball.swipeDownAction,
        swipeLeftAction = ball.swipeLeftAction,
        swipeRightAction = ball.swipeRightAction
    )
}

private fun syncSecondaryBallSpot(
    spot: TriggerSpotConfig,
    ball: SuspensionBallConfig,
    diff: BallSyncDiff
): TriggerSpotConfig {
    val nextAlpha = if (diff.alpha) ball.alpha else spot.ballAlpha
    val nextRadius = if (diff.radius) ball.radiusDp else spot.ballRadiusDp
    val updated = spot.copy(
        ballRadiusDp = nextRadius.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        ballAlpha = nextAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA),
        ballAutoSnap = if (diff.snap) ball.snapToEdge else spot.ballAutoSnap,
        ballBreatheMode = if (diff.breathe) ball.breatheMode else spot.ballBreatheMode,
        openAnchorMode = if (diff.showSide) ball.defaultShowSide else spot.openAnchorMode,
        ballPosXPercent = if (diff.snap && ball.snapToEdge) snapBallSpotXPercent(spot.ballPosXPercent) else spot.ballPosXPercent
    )
    // Secondary ball spots preserve null (dynamic global inheritance via spotToSuspensionBallConfig)
    // and non-null explicit per-spot haptic overrides; global haptic toggles must never overwrite either.
    return applySecondaryBallGestures(updated, ball, diff)
}

private fun applySecondaryBallGestures(
    spot: TriggerSpotConfig,
    ball: SuspensionBallConfig,
    diff: BallSyncDiff
): TriggerSpotConfig = if (diff.gestures) {
    spot.copy(
        singleTapAction = ball.singleTapAction,
        doubleTapAction = ball.doubleTapAction,
        longPressAction = ball.longPressAction,
        swipeUpAction = ball.swipeUpAction,
        swipeDownAction = ball.swipeDownAction,
        swipeLeftAction = ball.swipeLeftAction,
        swipeRightAction = ball.swipeRightAction
    )
} else {
    spot
}

private fun hasBallTapActionsChanged(old: SuspensionBallConfig, next: SuspensionBallConfig): Boolean =
    old.singleTapAction != next.singleTapAction ||
        old.doubleTapAction != next.doubleTapAction ||
        old.longPressAction != next.longPressAction

private fun hasBallSwipeActionsChanged(old: SuspensionBallConfig, next: SuspensionBallConfig): Boolean =
    old.swipeUpAction != next.swipeUpAction ||
        old.swipeDownAction != next.swipeDownAction ||
        old.swipeLeftAction != next.swipeLeftAction ||
        old.swipeRightAction != next.swipeRightAction

private fun snapBallSpotXPercent(posXPercent: Float): Float {
    val clamped = sanitizeBallPosPercent(posXPercent, DEFAULT_BALL_POS_X_PERCENT)
    return if (clamped < 0.5f) BALL_POS_MIN_PERCENT else BALL_POS_MAX_PERCENT
}

private fun hasTriggerSpotProjectedFieldChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    hasTriggerCoreChanged(old, next) ||
        hasTriggerGeometryChanged(old, next) ||
        hasTriggerVisualChanged(old, next) ||
        hasTriggerActionsChanged(old, next)

private fun hasTriggerCoreChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    old.triggerWay != next.triggerWay ||
        TriggerModeProfilePolicy.effectiveTriggerPosition(old) != TriggerModeProfilePolicy.effectiveTriggerPosition(next) ||
        old.defaultShowSide != next.defaultShowSide ||
        old.landscapeBehavior != next.landscapeBehavior

private fun hasTriggerGeometryChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    old.touchWidthPercent != next.touchWidthPercent ||
        old.touchHeightPercent != next.touchHeightPercent ||
        old.touchOffsetPercent != next.touchOffsetPercent ||
        old.sidePullHorizontalOffsetDp != next.sidePullHorizontalOffsetDp

private fun hasTriggerVisualChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    old.touchVisible != next.touchVisible ||
        old.touchAlpha != next.touchAlpha ||
        old.touchColorHex != next.touchColorHex

private fun hasTriggerActionsChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    hasTriggerTapActionsChanged(old, next) || hasTriggerSwipeActionsChanged(old, next)

private fun hasTriggerTapActionsChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    old.singleTapAction != next.singleTapAction ||
        old.doubleTapAction != next.doubleTapAction ||
        old.longPressAction != next.longPressAction

private fun hasTriggerSwipeActionsChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    old.swipeUpAction != next.swipeUpAction ||
        old.swipeDownAction != next.swipeDownAction ||
        old.swipeLeftAction != next.swipeLeftAction ||
        old.swipeRightAction != next.swipeRightAction

internal fun isPlainPrimaryTriggerSpot(spot: TriggerSpotConfig): Boolean =
    spot.bindingMode == TriggerSpotBindingMode.SHARED_MAIN &&
        spot.geometryOverride == null &&
        spot.landscapeGeometryOverride == null &&
        spot.enabled

/**
 * Canonical horizontal inset from physical left/right screen edges for side-pulldown triggers.
 * Shared across `EdgeTriggerWindowLayout`, `TriggerZoneDragOverlay`, and `WorkspaceTriggerPreview`.
 */
fun resolveSidePullEdgeInsetPx(
    position: TriggerPosition,
    leftInsetPx: Int,
    rightInsetPx: Int,
    customOffsetDp: Int,
    density: Float
): Int {
    val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    if (customOffsetDp >= 0) {
        return (customOffsetDp.coerceIn(0, MAX_SIDE_PULL_OFFSET_DP) * scale).roundToInt()
    }
    val sysInset = (if (position == TriggerPosition.LEFT) leftInsetPx else rightInsetPx).coerceAtLeast(0)
    return ceil(maxOf(24f * scale, sysInset + 8f * scale)).toInt()
}

/**
 * Canonical physical `x` coordinate (from left screen edge) for a vertical edge trigger bar.
 */
fun resolveEdgeTriggerBarLeftX(
    position: TriggerPosition,
    screenWidth: Int,
    barWidthPx: Int,
    sidePull: Boolean,
    leftInsetPx: Int,
    rightInsetPx: Int,
    customOffsetDp: Int,
    density: Float
): Int {
    val maxX = (screenWidth.coerceAtLeast(1) - barWidthPx.coerceAtLeast(1)).coerceAtLeast(0)
    val edgeInset = if (sidePull && (position == TriggerPosition.LEFT || position == TriggerPosition.RIGHT)) {
        resolveSidePullEdgeInsetPx(position, leftInsetPx, rightInsetPx, customOffsetDp, density)
    } else {
        0
    }
    return when (position) {
        TriggerPosition.LEFT -> edgeInset.coerceIn(0, maxX)
        TriggerPosition.RIGHT -> (maxX - edgeInset).coerceIn(0, maxX)
        else -> 0
    }
}
