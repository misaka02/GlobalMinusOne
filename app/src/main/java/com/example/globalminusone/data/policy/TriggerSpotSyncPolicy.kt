package com.example.globalminusone.data.policy

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig

internal val PRIMARY_TRIGGER_SPOT_IDS = setOf(
    PRIMARY_EDGE_SPOT_ID,
    PRIMARY_EDGE_LEFT_SPOT_ID,
    PRIMARY_EDGE_RIGHT_SPOT_ID,
    PRIMARY_BALL_SPOT_ID
)

internal fun applyTriggerConfigUpdate(
    current: GlobalMinusOneState,
    transform: (TriggerConfig) -> TriggerConfig
): GlobalMinusOneState {
    val updated = transform(current.triggerConfig)
    val normalized = TriggerModeProfilePolicy.normalizeTriggerConfig(
        updated.copy(minimumSwipeDistanceDp = updated.minimumSwipeDistanceDp.coerceIn(16, 160))
    )
    return current.copy(
        triggerConfig = normalized,
        triggerSpots = syncPrimaryTriggerSpotsFromTriggerConfig(current, normalized)
    )
}

internal fun applySuspensionBallConfigUpdate(
    current: GlobalMinusOneState,
    transform: (SuspensionBallConfig) -> SuspensionBallConfig
): GlobalMinusOneState {
    val updated = transform(current.suspensionBallConfig)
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
    val gestures: Boolean
) {
    private val appearanceChanged: Boolean get() = radius || alpha || breathe
    private val behaviorChanged: Boolean get() = snap || showSide || pos || gestures
    val anyChanged: Boolean get() = appearanceChanged || behaviorChanged
}

private fun computeBallSyncDiff(old: SuspensionBallConfig, next: SuspensionBallConfig): BallSyncDiff = BallSyncDiff(
    snap = old.snapToEdge != next.snapToEdge,
    radius = old.radiusDp != next.radiusDp,
    alpha = old.alpha != next.alpha,
    breathe = old.breatheMode != next.breatheMode,
    showSide = old.defaultShowSide != next.defaultShowSide,
    pos = old.posXPercent != next.posXPercent || old.posYPercent != next.posYPercent,
    gestures = hasBallTapActionsChanged(old, next) || hasBallSwipeActionsChanged(old, next)
)

private fun syncPrimaryBallSpot(
    spot: TriggerSpotConfig,
    ball: SuspensionBallConfig,
    diff: BallSyncDiff
): TriggerSpotConfig {
    val nextX = when {
        diff.snap && ball.snapToEdge -> snapBallSpotXPercent(spot.ballPosXPercent)
        diff.pos && !diff.snap -> ball.posXPercent.coerceIn(0.02f, 0.98f)
        else -> spot.ballPosXPercent
    }
    val nextY = if (diff.pos) ball.posYPercent.coerceIn(0.02f, 0.98f) else spot.ballPosYPercent
    return spot.copy(
        ballRadiusDp = ball.radiusDp,
        ballAlpha = ball.alpha,
        ballPosXPercent = nextX,
        ballPosYPercent = nextY,
        ballAutoSnap = ball.snapToEdge,
        ballBreatheMode = ball.breatheMode,
        openAnchorMode = ball.defaultShowSide,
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
    var updated = spot.copy(
        ballRadiusDp = if (diff.radius) ball.radiusDp else spot.ballRadiusDp,
        ballAlpha = if (diff.alpha) ball.alpha else spot.ballAlpha,
        ballAutoSnap = if (diff.snap) ball.snapToEdge else spot.ballAutoSnap,
        ballBreatheMode = if (diff.breathe) ball.breatheMode else spot.ballBreatheMode,
        openAnchorMode = if (diff.showSide) ball.defaultShowSide else spot.openAnchorMode
    )
    if (diff.snap && ball.snapToEdge) {
        updated = updated.copy(ballPosXPercent = snapBallSpotXPercent(updated.ballPosXPercent))
    }
    if (diff.gestures) {
        updated = updated.copy(
            singleTapAction = ball.singleTapAction,
            doubleTapAction = ball.doubleTapAction,
            longPressAction = ball.longPressAction,
            swipeUpAction = ball.swipeUpAction,
            swipeDownAction = ball.swipeDownAction,
            swipeLeftAction = ball.swipeLeftAction,
            swipeRightAction = ball.swipeRightAction
        )
    }
    return updated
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
    val clamped = posXPercent.coerceIn(0.02f, 0.98f)
    return if (clamped < 0.5f) 0.02f else 0.98f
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

private fun isPlainPrimaryTriggerSpot(spot: TriggerSpotConfig): Boolean =
    spot.bindingMode == TriggerSpotBindingMode.SHARED_MAIN &&
        spot.geometryOverride == null &&
        spot.landscapeGeometryOverride == null &&
        spot.enabled
