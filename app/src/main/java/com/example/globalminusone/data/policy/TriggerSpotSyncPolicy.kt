package com.example.globalminusone.data.policy

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val BALL_POS_MIN_PERCENT = 0.0f
internal const val BALL_POS_MAX_PERCENT = 1.0f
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

    val primaryBudget = (MAX_TRIGGER_SPOTS - extraSpots.size).coerceAtLeast(0)
    val rawPrimary = buildPrimaryTriggerSpots(updatedTrigger, current.suspensionBallConfig)
    val budgetedPrimary = if (rawPrimary.size > primaryBudget && primaryBudget == 1 &&
        TriggerModeProfilePolicy.effectiveTriggerPosition(updatedTrigger) == TriggerPosition.BOTH &&
        rawPrimary.all { it.spotType == TriggerSpotType.EDGE_BAR }
    ) {
        listOf(
            rawPrimary.first().copy(
                id = PRIMARY_EDGE_SPOT_ID,
                name = "${TriggerPosition.BOTH.label}主入口",
                edge = TriggerPosition.BOTH
            )
        )
    } else {
        rawPrimary.take(primaryBudget)
    }
    val freshPrimary = budgetedPrimary.map {
        mergeMatchedPrimarySpot(it, existingPrimary, current.triggerConfig, updatedTrigger, wayChanged)
    }
    val merged = freshPrimary + extraSpots
    val preserveCustomPerSpot =
        updatedTrigger.landscapeBehavior == com.example.globalminusone.data.LandscapeTriggerBehavior.CUSTOM_PER_SPOT
    return if (shouldCollapseToZeroMigration(extraSpots, merged, preserveCustomPerSpot)) emptyList() else merged
}

private fun <T> pickIfChanged(oldVal: T, newVal: T, freshVal: T, existingVal: T): T =
    if (oldVal != newVal) freshVal else existingVal

private fun <T> resetOverrideIfChanged(changed: Boolean, existingOverride: T?): T? =
    if (changed) null else existingOverride

private fun findMatchingPrimarySpot(
    fresh: TriggerSpotConfig,
    existingPrimary: List<TriggerSpotConfig>
): TriggerSpotConfig? = existingPrimary.firstOrNull { it.id == fresh.id }
    ?: existingPrimary.firstOrNull { it.edge == fresh.edge && it.spotType == fresh.spotType }
    ?: existingPrimary.singleOrNull()
    ?: existingPrimary.firstOrNull { it.spotType == fresh.spotType }
    ?: existingPrimary.firstOrNull()

private fun mergeMatchedPrimarySpot(
    fresh: TriggerSpotConfig,
    existingPrimary: List<TriggerSpotConfig>,
    oldTrigger: TriggerConfig,
    updatedTrigger: TriggerConfig,
    wayChanged: Boolean
): TriggerSpotConfig {
    val matched = findMatchingPrimarySpot(fresh, existingPrimary) ?: return fresh
    val vibrateChanged = oldTrigger.vibrate != updatedTrigger.vibrate
    val sysVibrateChanged = oldTrigger.useSystemVibrate != updatedTrigger.useSystemVibrate
    val minSwipeChanged = oldTrigger.minimumSwipeDistanceDp != updatedTrigger.minimumSwipeDistanceDp
    val timeoutChanged = oldTrigger.secondSlideTimeoutMs != updatedTrigger.secondSlideTimeoutMs
    if (wayChanged || matched.spotType != fresh.spotType) {
        return fresh.copy(
            name = if (matched.id == fresh.id) matched.name else fresh.name,
            enabled = if (oldTrigger.triggerWay == com.example.globalminusone.data.TriggerWay.NONE) true else matched.enabled,
            vibrate = resetOverrideIfChanged(vibrateChanged, matched.vibrate),
            useSystemVibrate = resetOverrideIfChanged(sysVibrateChanged, matched.useSystemVibrate),
            minimumSwipeDistanceDp = resetOverrideIfChanged(minSwipeChanged, matched.minimumSwipeDistanceDp),
            secondSlideTimeoutMs = resetOverrideIfChanged(timeoutChanged, matched.secondSlideTimeoutMs),
            ballInteractionMode = matched.ballInteractionMode,
            ballPositionLocked = matched.ballPositionLocked,
            bindingMode = matched.bindingMode,
            boundSubPanelId = matched.boundSubPanelId,
            initialPageId = matched.initialPageId,
            geometryOverride = matched.geometryOverride,
            landscapeGeometryOverride = matched.landscapeGeometryOverride
        )
    }
    return mergeUnchangedPrimaryEdgeFields(
        matched = matched,
        fresh = fresh,
        oldTrigger = oldTrigger,
        updatedTrigger = updatedTrigger,
        vibrateChanged = vibrateChanged,
        sysVibrateChanged = sysVibrateChanged,
        minSwipeChanged = minSwipeChanged,
        timeoutChanged = timeoutChanged
    )
}

private fun mergeUnchangedPrimaryEdgeFields(
    matched: TriggerSpotConfig,
    fresh: TriggerSpotConfig,
    oldTrigger: TriggerConfig,
    updatedTrigger: TriggerConfig,
    vibrateChanged: Boolean,
    sysVibrateChanged: Boolean,
    minSwipeChanged: Boolean,
    timeoutChanged: Boolean
): TriggerSpotConfig = matched.copy(
    id = fresh.id,
    name = if (matched.id == fresh.id) matched.name else fresh.name,
    edge = fresh.edge,
    triggerWay = fresh.triggerWay,
    touchWidthPercent = pickIfChanged(oldTrigger.touchWidthPercent, updatedTrigger.touchWidthPercent, fresh.touchWidthPercent, matched.touchWidthPercent),
    touchHeightPercent = pickIfChanged(oldTrigger.touchHeightPercent, updatedTrigger.touchHeightPercent, fresh.touchHeightPercent, matched.touchHeightPercent),
    touchOffsetPercent = pickIfChanged(oldTrigger.touchOffsetPercent, updatedTrigger.touchOffsetPercent, fresh.touchOffsetPercent, matched.touchOffsetPercent),
    sidePullHorizontalOffsetDp = pickIfChanged(
        oldTrigger.sidePullHorizontalOffsetDp, updatedTrigger.sidePullHorizontalOffsetDp,
        fresh.sidePullHorizontalOffsetDp, matched.sidePullHorizontalOffsetDp
    ),
    touchVisible = pickIfChanged(oldTrigger.touchVisible, updatedTrigger.touchVisible, fresh.touchVisible, matched.touchVisible),
    touchAlpha = pickIfChanged(oldTrigger.touchAlpha, updatedTrigger.touchAlpha, fresh.touchAlpha, matched.touchAlpha),
    touchColorHex = pickIfChanged(oldTrigger.touchColorHex, updatedTrigger.touchColorHex, fresh.touchColorHex, matched.touchColorHex),
    openAnchorMode = pickIfChanged(oldTrigger.defaultShowSide, updatedTrigger.defaultShowSide, fresh.openAnchorMode, matched.openAnchorMode),
    landscapeBehavior = pickIfChanged(oldTrigger.landscapeBehavior, updatedTrigger.landscapeBehavior, fresh.landscapeBehavior, matched.landscapeBehavior),
    vibrate = resetOverrideIfChanged(vibrateChanged, matched.vibrate),
    useSystemVibrate = resetOverrideIfChanged(sysVibrateChanged, matched.useSystemVibrate),
    minimumSwipeDistanceDp = resetOverrideIfChanged(minSwipeChanged, matched.minimumSwipeDistanceDp),
    secondSlideTimeoutMs = resetOverrideIfChanged(timeoutChanged, matched.secondSlideTimeoutMs),
    singleTapAction = pickIfChanged(oldTrigger.singleTapAction, updatedTrigger.singleTapAction, fresh.singleTapAction, matched.singleTapAction),
    doubleTapAction = pickIfChanged(oldTrigger.doubleTapAction, updatedTrigger.doubleTapAction, fresh.doubleTapAction, matched.doubleTapAction),
    longPressAction = pickIfChanged(oldTrigger.longPressAction, updatedTrigger.longPressAction, fresh.longPressAction, matched.longPressAction),
    swipeUpAction = pickIfChanged(oldTrigger.swipeUpAction, updatedTrigger.swipeUpAction, fresh.swipeUpAction, matched.swipeUpAction),
    swipeDownAction = pickIfChanged(oldTrigger.swipeDownAction, updatedTrigger.swipeDownAction, fresh.swipeDownAction, matched.swipeDownAction),
    swipeLeftAction = pickIfChanged(oldTrigger.swipeLeftAction, updatedTrigger.swipeLeftAction, fresh.swipeLeftAction, matched.swipeLeftAction),
    swipeRightAction = pickIfChanged(oldTrigger.swipeRightAction, updatedTrigger.swipeRightAction, fresh.swipeRightAction, matched.swipeRightAction)
)

private fun shouldCollapseToZeroMigration(
    extraSpots: List<TriggerSpotConfig>,
    merged: List<TriggerSpotConfig>,
    preserveCustomPerSpot: Boolean = false
): Boolean = extraSpots.isEmpty() &&
    !preserveCustomPerSpot &&
    (merged.isEmpty() || (merged.size == 1 && isPlainPrimaryTriggerSpot(merged.single())))

internal fun syncTriggerSpotsFromSuspensionBallConfig(
    current: GlobalMinusOneState,
    updatedBall: SuspensionBallConfig
): List<TriggerSpotConfig> {
    if (current.triggerSpots.isEmpty()) return emptyList()
    val oldBall = current.suspensionBallConfig
    val diff = computeBallSyncDiff(oldBall, updatedBall)
    if (!diff.anyChanged) return current.triggerSpots
    return current.triggerSpots.map { spot ->
        when {
            spot.spotType != TriggerSpotType.FLOATING_BALL -> spot
            spot.id == PRIMARY_BALL_SPOT_ID -> syncPrimaryBallSpot(spot, oldBall, updatedBall, diff)
            else -> syncSecondaryBallSpot(spot, oldBall, updatedBall, diff)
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
    val useSystemVibrate: Boolean,
    val interactionMode: Boolean,
    val positionLocked: Boolean
) {
    private val appearanceChanged: Boolean get() = radius || alpha || breathe
    private val hapticsChanged: Boolean get() = vibrate || useSystemVibrate
    private val behaviorChanged: Boolean get() = snap || showSide || pos || gestures || interactionMode || positionLocked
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
    useSystemVibrate = old.useSystemVibrate != next.useSystemVibrate,
    interactionMode = old.interactionMode != next.interactionMode,
    positionLocked = old.positionLocked != next.positionLocked
)

private fun syncPrimaryBallSpot(
    spot: TriggerSpotConfig,
    oldBall: SuspensionBallConfig,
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
    val nextRadius = pickIfChanged(oldBall.radiusDp, ball.radiusDp, ball.radiusDp, spot.ballRadiusDp)
    val nextAlpha = pickIfChanged(oldBall.alpha, ball.alpha, ball.alpha, spot.ballAlpha)
    return spot.copy(
        ballRadiusDp = nextRadius.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        ballAlpha = nextAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA),
        ballPosXPercent = nextX,
        ballPosYPercent = if (diff.pos) safeBallY else safeSpotY,
        ballAutoSnap = pickIfChanged(oldBall.snapToEdge, ball.snapToEdge, ball.snapToEdge, spot.ballAutoSnap),
        ballBreatheMode = pickIfChanged(oldBall.breatheMode, ball.breatheMode, ball.breatheMode, spot.ballBreatheMode),
        ballInteractionMode = resetOverrideIfChanged(diff.interactionMode, spot.ballInteractionMode),
        ballPositionLocked = resetOverrideIfChanged(diff.positionLocked, spot.ballPositionLocked),
        openAnchorMode = pickIfChanged(oldBall.defaultShowSide, ball.defaultShowSide, ball.defaultShowSide, spot.openAnchorMode),
        vibrate = resetOverrideIfChanged(diff.vibrate, spot.vibrate),
        useSystemVibrate = resetOverrideIfChanged(diff.useSystemVibrate, spot.useSystemVibrate),
        singleTapAction = pickIfChanged(oldBall.singleTapAction, ball.singleTapAction, ball.singleTapAction, spot.singleTapAction),
        doubleTapAction = pickIfChanged(oldBall.doubleTapAction, ball.doubleTapAction, ball.doubleTapAction, spot.doubleTapAction),
        longPressAction = pickIfChanged(oldBall.longPressAction, ball.longPressAction, ball.longPressAction, spot.longPressAction),
        swipeUpAction = pickIfChanged(oldBall.swipeUpAction, ball.swipeUpAction, ball.swipeUpAction, spot.swipeUpAction),
        swipeDownAction = pickIfChanged(oldBall.swipeDownAction, ball.swipeDownAction, ball.swipeDownAction, spot.swipeDownAction),
        swipeLeftAction = pickIfChanged(oldBall.swipeLeftAction, ball.swipeLeftAction, ball.swipeLeftAction, spot.swipeLeftAction),
        swipeRightAction = pickIfChanged(oldBall.swipeRightAction, ball.swipeRightAction, ball.swipeRightAction, spot.swipeRightAction)
    )
}

private fun syncSecondaryBallSpot(
    spot: TriggerSpotConfig,
    oldBall: SuspensionBallConfig,
    ball: SuspensionBallConfig,
    diff: BallSyncDiff
): TriggerSpotConfig {
    // Only propagate global ball changes to secondary spots whose field still matched the old
    // global value; independently customized secondary spot settings must never be overwritten.
    val syncRadius = diff.radius && spot.ballRadiusDp == oldBall.radiusDp
    val syncAlpha = diff.alpha && kotlin.math.abs(spot.ballAlpha - oldBall.alpha) <= 0.001f
    val syncSnap = diff.snap && spot.ballAutoSnap == oldBall.snapToEdge
    val syncBreathe = diff.breathe && spot.ballBreatheMode == oldBall.breatheMode
    val syncShowSide = diff.showSide && spot.openAnchorMode == oldBall.defaultShowSide
    val nextAlpha = if (syncAlpha) ball.alpha else spot.ballAlpha
    val nextRadius = if (syncRadius) ball.radiusDp else spot.ballRadiusDp
    val updated = spot.copy(
        ballRadiusDp = nextRadius.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        ballAlpha = nextAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA),
        ballAutoSnap = if (syncSnap) ball.snapToEdge else spot.ballAutoSnap,
        ballBreatheMode = if (syncBreathe) ball.breatheMode else spot.ballBreatheMode,
        openAnchorMode = if (syncShowSide) ball.defaultShowSide else spot.openAnchorMode,
        ballPosXPercent = if (syncSnap && ball.snapToEdge) snapBallSpotXPercent(spot.ballPosXPercent) else spot.ballPosXPercent
    )
    // Secondary ball spots preserve null (dynamic global inheritance via spotToSuspensionBallConfig)
    // and non-null explicit per-spot haptic/mode/lock overrides; global toggles must never overwrite either.
    return applySecondaryBallGestures(updated, oldBall, ball, diff)
}

private fun syncBallActionIfMatching(
    spotAction: com.example.globalminusone.data.GestureAction,
    oldGlobal: com.example.globalminusone.data.GestureAction,
    newGlobal: com.example.globalminusone.data.GestureAction
): com.example.globalminusone.data.GestureAction =
    if (oldGlobal != newGlobal && spotAction == oldGlobal) newGlobal else spotAction

private fun applySecondaryBallGestures(
    spot: TriggerSpotConfig,
    oldBall: SuspensionBallConfig,
    ball: SuspensionBallConfig,
    diff: BallSyncDiff
): TriggerSpotConfig = if (diff.gestures) {
    spot.copy(
        singleTapAction = syncBallActionIfMatching(spot.singleTapAction, oldBall.singleTapAction, ball.singleTapAction),
        doubleTapAction = syncBallActionIfMatching(spot.doubleTapAction, oldBall.doubleTapAction, ball.doubleTapAction),
        longPressAction = syncBallActionIfMatching(spot.longPressAction, oldBall.longPressAction, ball.longPressAction),
        swipeUpAction = syncBallActionIfMatching(spot.swipeUpAction, oldBall.swipeUpAction, ball.swipeUpAction),
        swipeDownAction = syncBallActionIfMatching(spot.swipeDownAction, oldBall.swipeDownAction, ball.swipeDownAction),
        swipeLeftAction = syncBallActionIfMatching(spot.swipeLeftAction, oldBall.swipeLeftAction, ball.swipeLeftAction),
        swipeRightAction = syncBallActionIfMatching(spot.swipeRightAction, oldBall.swipeRightAction, ball.swipeRightAction)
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
        hasTriggerBehaviorChanged(old, next) ||
        hasTriggerActionsChanged(old, next)

private fun hasTriggerBehaviorChanged(old: TriggerConfig, next: TriggerConfig): Boolean =
    old.vibrate != next.vibrate ||
        old.useSystemVibrate != next.useSystemVibrate ||
        old.minimumSwipeDistanceDp != next.minimumSwipeDistanceDp ||
        old.secondSlideTimeoutMs != next.secondSlideTimeoutMs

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

internal fun isPrimaryTriggerSpotId(spotId: String): Boolean = spotId in PRIMARY_TRIGGER_SPOT_IDS

internal fun defaultPrimaryTriggerSpotName(spot: TriggerSpotConfig): String = when (spot.spotType) {
    TriggerSpotType.FLOATING_BALL -> "悬浮球主入口"
    TriggerSpotType.EDGE_BAR -> "${spot.edge.label}主入口"
}

private fun hasDefaultPrimaryIdentity(spot: TriggerSpotConfig): Boolean {
    val validPrimaryId = when (spot.spotType) {
        TriggerSpotType.FLOATING_BALL -> spot.id == PRIMARY_BALL_SPOT_ID
        TriggerSpotType.EDGE_BAR -> spot.id == PRIMARY_EDGE_SPOT_ID ||
            (spot.id == PRIMARY_EDGE_LEFT_SPOT_ID && spot.edge == TriggerPosition.LEFT) ||
            (spot.id == PRIMARY_EDGE_RIGHT_SPOT_ID && spot.edge == TriggerPosition.RIGHT)
    }
    return validPrimaryId && spot.name == defaultPrimaryTriggerSpotName(spot)
}

private fun hasNoPerSpotOverrides(spot: TriggerSpotConfig): Boolean =
    spot.vibrate == null &&
        spot.useSystemVibrate == null &&
        spot.minimumSwipeDistanceDp == null &&
        spot.secondSlideTimeoutMs == null &&
        spot.ballInteractionMode == null &&
        spot.ballPositionLocked == null

/**
 * Returns `true` only when [spot] is an unmodified-identity, override-free primary spot that can
 * collapse losslessly back into legacy `triggerConfig` / `suspensionBallConfig` without dropping
 * custom IDs, custom names, binding/geometry overrides, or per-spot nullable overrides.
 */
internal fun isPlainPrimaryTriggerSpot(spot: TriggerSpotConfig): Boolean =
    hasDefaultPrimaryIdentity(spot) &&
        spot.bindingMode == TriggerSpotBindingMode.SHARED_MAIN &&
        spot.geometryOverride == null &&
        spot.landscapeGeometryOverride == null &&
        spot.initialPageId.isBlank() &&
        spot.boundSubPanelId.isBlank() &&
        spot.enabled &&
        hasNoPerSpotOverrides(spot)

internal enum class MainTriggerSyncMode {
    PRIMARY_DIRECT,
    PRIMARY_AND_CUSTOM,
    PRIMARY_DISABLED_CUSTOM_ACTIVE,
    CUSTOM_ONLY_NO_PRIMARY
}

internal data class MainTriggerSyncStatus(
    val mode: MainTriggerSyncMode,
    val primarySpotNames: List<String>,
    val customSpotCount: Int,
    val totalEnabledCount: Int,
    val dualPrimaryDiverged: Boolean
)

private fun findMatchingPrimarySpots(
    triggerConfig: TriggerConfig,
    triggerSpots: List<TriggerSpotConfig>
): List<TriggerSpotConfig> = when (triggerConfig.triggerWay) {
    com.example.globalminusone.data.TriggerWay.NONE -> emptyList()
    com.example.globalminusone.data.TriggerWay.SUSPENSION_BALL ->
        triggerSpots.filter { it.id == PRIMARY_BALL_SPOT_ID && it.spotType == TriggerSpotType.FLOATING_BALL }
    else -> triggerSpots.filter {
        it.spotType == TriggerSpotType.EDGE_BAR &&
            (it.id == PRIMARY_EDGE_SPOT_ID || it.id == PRIMARY_EDGE_LEFT_SPOT_ID || it.id == PRIMARY_EDGE_RIGHT_SPOT_ID)
    }
}

private fun classifyMainTriggerSyncMode(
    matchingPrimary: List<TriggerSpotConfig>,
    otherSpots: List<TriggerSpotConfig>
): MainTriggerSyncMode = when {
    matchingPrimary.isEmpty() && otherSpots.isNotEmpty() -> MainTriggerSyncMode.CUSTOM_ONLY_NO_PRIMARY
    matchingPrimary.isNotEmpty() && matchingPrimary.none { it.enabled } -> MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE
    otherSpots.isNotEmpty() -> MainTriggerSyncMode.PRIMARY_AND_CUSTOM
    else -> MainTriggerSyncMode.PRIMARY_DIRECT
}

/**
 * Classifies how the main trigger settings card relates to active [triggerSpots] so the UI can
 * truthfully scope controls to primary spots or hand off to multi-spot management when only custom
 * spots remain (eliminating dead/fake switches).
 */
internal fun resolveMainTriggerSyncStatus(
    triggerConfig: TriggerConfig,
    suspensionBallConfig: SuspensionBallConfig,
    triggerSpots: List<TriggerSpotConfig>
): MainTriggerSyncStatus {
    val effective = resolveEffectiveTriggerSpots(triggerConfig, suspensionBallConfig, triggerSpots)
    val totalEnabled = effective.count { it.enabled }
    if (triggerSpots.isEmpty()) {
        return MainTriggerSyncStatus(
            mode = MainTriggerSyncMode.PRIMARY_DIRECT,
            primarySpotNames = effective.map { it.name },
            customSpotCount = 0,
            totalEnabledCount = totalEnabled,
            dualPrimaryDiverged = false
        )
    }
    val matchingPrimary = findMatchingPrimarySpots(triggerConfig, triggerSpots)
    val matchingPrimaryIds = matchingPrimary.mapTo(HashSet()) { it.id }
    val otherSpots = triggerSpots.filterNot { it.id in matchingPrimaryIds }
    val leftPrimary = matchingPrimary.firstOrNull { it.id == PRIMARY_EDGE_LEFT_SPOT_ID }
    val rightPrimary = matchingPrimary.firstOrNull { it.id == PRIMARY_EDGE_RIGHT_SPOT_ID }
    val dualDiverged = leftPrimary != null && rightPrimary != null &&
        dualPrimaryVisualOrGeometryDiffers(leftPrimary, rightPrimary)
    return MainTriggerSyncStatus(
        mode = classifyMainTriggerSyncMode(matchingPrimary, otherSpots),
        primarySpotNames = matchingPrimary.map { it.name },
        customSpotCount = otherSpots.size,
        totalEnabledCount = totalEnabled,
        dualPrimaryDiverged = dualDiverged
    )
}

private fun spotFloatDiffers(a: Float, b: Float): Boolean = when {
    a.isNaN() && b.isNaN() -> false
    !a.isFinite() || !b.isFinite() -> a != b
    else -> kotlin.math.abs(a - b) > 0.001f
}

private fun dualPrimaryVisualOrGeometryDiffers(left: TriggerSpotConfig, right: TriggerSpotConfig): Boolean =
    left.triggerWay != right.triggerWay ||
        left.touchVisible != right.touchVisible ||
        spotFloatDiffers(left.touchAlpha, right.touchAlpha) ||
        left.touchColorHex != right.touchColorHex ||
        left.touchWidthPercent != right.touchWidthPercent ||
        left.touchHeightPercent != right.touchHeightPercent ||
        left.touchOffsetPercent != right.touchOffsetPercent ||
        left.sidePullHorizontalOffsetDp != right.sidePullHorizontalOffsetDp

/**
 * Mirrors edits made to a primary trigger spot (via multi-spot settings or the full-screen HUD)
 * back into [GlobalMinusOneState.triggerConfig] / [GlobalMinusOneState.suspensionBallConfig] and,
 * in `TriggerPosition.BOTH` dual-primary mode, keeps both primary sides bidirectionally aligned
 * on shared appearance/visibility/geometry fields while preserving per-side bindings, anchors,
 * gestures, and explicit dual-batch divergences. Secondary spots never mutate global config.
 */
internal fun syncPrimarySpotsBackToGlobalConfig(
    state: GlobalMinusOneState,
    changedSpotIds: Collection<String>,
    previousSpots: List<TriggerSpotConfig>? = null
): GlobalMinusOneState {
    if (changedSpotIds.isEmpty() || state.triggerSpots.isEmpty()) return state
    val changedSet = changedSpotIds.toSet()
    val spots = state.triggerSpots
    val primaryEdgeChanged = spots.firstOrNull { isChangedPrimaryEdgeSpot(it, changedSet) }
    val primaryBallChanged = spots.firstOrNull {
        it.id in changedSet && it.spotType == TriggerSpotType.FLOATING_BALL && it.id == PRIMARY_BALL_SPOT_ID
    }
    val afterEdge = if (primaryEdgeChanged != null) {
        syncPrimaryEdgeSpotsBack(state, primaryEdgeChanged, changedSet, previousSpots)
    } else {
        state
    }
    return if (primaryBallChanged != null) {
        syncPrimaryBallSpotBack(afterEdge, primaryBallChanged)
    } else {
        afterEdge
    }
}

private fun isChangedPrimaryEdgeSpot(spot: TriggerSpotConfig, changedSet: Set<String>): Boolean =
    spot.id in changedSet &&
        spot.spotType == TriggerSpotType.EDGE_BAR &&
        (spot.id == PRIMARY_EDGE_SPOT_ID || spot.id == PRIMARY_EDGE_LEFT_SPOT_ID || spot.id == PRIMARY_EDGE_RIGHT_SPOT_ID)

private fun syncPrimaryEdgeSpotsBack(
    state: GlobalMinusOneState,
    fallbackChangedPrimary: TriggerSpotConfig,
    changedSet: Set<String>,
    previousSpots: List<TriggerSpotConfig>?
): GlobalMinusOneState {
    val allSpots = state.triggerSpots
    val leftSpot = allSpots.firstOrNull { it.id == PRIMARY_EDGE_LEFT_SPOT_ID && it.spotType == TriggerSpotType.EDGE_BAR }
    val rightSpot = allSpots.firstOrNull { it.id == PRIMARY_EDGE_RIGHT_SPOT_ID && it.spotType == TriggerSpotType.EDGE_BAR }
    val isSymmetricDualPair = leftSpot != null &&
        rightSpot != null &&
        leftSpot.edge == TriggerPosition.LEFT &&
        rightSpot.edge == TriggerPosition.RIGHT &&
        (PRIMARY_EDGE_LEFT_SPOT_ID in changedSet || PRIMARY_EDGE_RIGHT_SPOT_ID in changedSet)
    if (isSymmetricDualPair) {
        return syncDualPrimaryEdgeSpotsBack(state, leftSpot!!, rightSpot!!, changedSet, previousSpots)
    }
    return syncSinglePrimaryEdgeSpotBack(state, fallbackChangedPrimary)
}

private data class DualPrimaryFieldContext(
    val left: TriggerSpotConfig,
    val right: TriggerSpotConfig,
    val prevLeft: TriggerSpotConfig?,
    val prevRight: TriggerSpotConfig?,
    val leftTouched: Boolean,
    val rightTouched: Boolean
) {
    fun <T> resolve(
        read: (TriggerSpotConfig) -> T,
        differs: (T, T) -> Boolean = { a, b -> a != b }
    ): Triple<T, T, T> {
        val lVal = read(left)
        val rVal = read(right)
        val lChanged = leftTouched && (prevLeft == null || differs(read(prevLeft), lVal))
        val rChanged = rightTouched && (prevRight == null || differs(read(prevRight), rVal))
        return when {
            lChanged && !rChanged -> Triple(lVal, lVal, lVal)
            rChanged && !lChanged -> Triple(rVal, rVal, rVal)
            else -> Triple(lVal, rVal, lVal)
        }
    }
}

private data class MergedDualPrimaryResult(
    val nextLeft: TriggerSpotConfig,
    val nextRight: TriggerSpotConfig,
    val syntheticPrimary: TriggerSpotConfig
)

private fun mergeDualPrimarySharedFields(ctx: DualPrimaryFieldContext): MergedDualPrimaryResult {
    val (lWay, rWay, gWay) = ctx.resolve({ it.triggerWay })
    val (lWidth, rWidth, gWidth) = ctx.resolve({ it.touchWidthPercent })
    val (lHeight, rHeight, gHeight) = ctx.resolve({ it.touchHeightPercent })
    val (lOffset, rOffset, gOffset) = ctx.resolve({ it.touchOffsetPercent })
    val (lSidePull, rSidePull, gSidePull) = ctx.resolve({ it.sidePullHorizontalOffsetDp })
    val (lVisible, rVisible, rawGVisible) = ctx.resolve({ it.touchVisible })
    val (lAlpha, rAlpha, gAlpha) = ctx.resolve({ it.touchAlpha }, ::spotFloatDiffers)
    val (lColor, rColor, gColor) = ctx.resolve({ it.touchColorHex })
    val gVisible = if (lVisible != rVisible) (lVisible || rVisible) else rawGVisible

    val nextLeft = ctx.left.copy(
        triggerWay = lWay,
        touchWidthPercent = lWidth,
        touchHeightPercent = lHeight,
        touchOffsetPercent = lOffset,
        sidePullHorizontalOffsetDp = lSidePull,
        touchVisible = lVisible,
        touchAlpha = lAlpha,
        touchColorHex = lColor
    )
    val nextRight = ctx.right.copy(
        triggerWay = rWay,
        touchWidthPercent = rWidth,
        touchHeightPercent = rHeight,
        touchOffsetPercent = rOffset,
        sidePullHorizontalOffsetDp = rSidePull,
        touchVisible = rVisible,
        touchAlpha = rAlpha,
        touchColorHex = rColor
    )
    val driver = if (ctx.rightTouched && !ctx.leftTouched) nextRight else nextLeft
    val syntheticPrimary = driver.copy(
        triggerWay = gWay,
        touchWidthPercent = gWidth,
        touchHeightPercent = gHeight,
        touchOffsetPercent = gOffset,
        sidePullHorizontalOffsetDp = gSidePull,
        touchVisible = gVisible,
        touchAlpha = gAlpha,
        touchColorHex = gColor
    )
    return MergedDualPrimaryResult(nextLeft, nextRight, syntheticPrimary)
}

private fun syncDualPrimaryEdgeSpotsBack(
    state: GlobalMinusOneState,
    left: TriggerSpotConfig,
    right: TriggerSpotConfig,
    changedSet: Set<String>,
    previousSpots: List<TriggerSpotConfig>?
): GlobalMinusOneState {
    val ctx = DualPrimaryFieldContext(
        left = left,
        right = right,
        prevLeft = previousSpots?.firstOrNull { it.id == left.id },
        prevRight = previousSpots?.firstOrNull { it.id == right.id },
        leftTouched = left.id in changedSet,
        rightTouched = right.id in changedSet
    )
    val mergedDual = mergeDualPrimarySharedFields(ctx)
    val nextSpots = replaceDualPrimarySpots(state.triggerSpots, left, right, mergedDual.nextLeft, mergedDual.nextRight)
    val preserveCustomPerSpot =
        state.triggerConfig.landscapeBehavior == com.example.globalminusone.data.LandscapeTriggerBehavior.CUSTOM_PER_SPOT
    val projected = spotToTriggerConfig(
        mergedDual.syntheticPrimary,
        state.triggerConfig,
        edgeOverride = TriggerPosition.BOTH
    )
    val mergedTrigger = if (preserveCustomPerSpot) {
        projected.copy(landscapeBehavior = com.example.globalminusone.data.LandscapeTriggerBehavior.CUSTOM_PER_SPOT)
    } else {
        projected
    }
    val nextTrigger = TriggerModeProfilePolicy.syncActiveProfile(mergedTrigger)
    return if (nextTrigger == state.triggerConfig && nextSpots == state.triggerSpots) {
        state
    } else {
        state.copy(triggerConfig = nextTrigger, triggerSpots = nextSpots)
    }
}

private fun replaceDualPrimarySpots(
    spots: List<TriggerSpotConfig>,
    oldLeft: TriggerSpotConfig,
    oldRight: TriggerSpotConfig,
    nextLeft: TriggerSpotConfig,
    nextRight: TriggerSpotConfig
): List<TriggerSpotConfig> {
    if (nextLeft == oldLeft && nextRight == oldRight) return spots
    return spots.map { spot ->
        when (spot.id) {
            oldLeft.id -> nextLeft
            oldRight.id -> nextRight
            else -> spot
        }
    }
}

private fun syncSinglePrimaryEdgeSpotBack(
    state: GlobalMinusOneState,
    primaryEdge: TriggerSpotConfig
): GlobalMinusOneState {
    val preserveCustomPerSpot =
        state.triggerConfig.landscapeBehavior == com.example.globalminusone.data.LandscapeTriggerBehavior.CUSTOM_PER_SPOT
    val projected = spotToTriggerConfig(primaryEdge, state.triggerConfig)
    val merged = if (preserveCustomPerSpot) {
        projected.copy(landscapeBehavior = com.example.globalminusone.data.LandscapeTriggerBehavior.CUSTOM_PER_SPOT)
    } else {
        projected
    }
    val nextTrigger = TriggerModeProfilePolicy.syncActiveProfile(merged)
    return if (nextTrigger == state.triggerConfig) state else state.copy(triggerConfig = nextTrigger)
}

private fun syncPrimaryBallSpotBack(
    state: GlobalMinusOneState,
    primaryBall: TriggerSpotConfig
): GlobalMinusOneState {
    val nextBall = sanitizeSuspensionBallConfig(
        spotToSuspensionBallConfig(primaryBall, state.suspensionBallConfig),
        state.suspensionBallConfig
    )
    val canSyncLandscape =
        state.triggerConfig.landscapeBehavior != com.example.globalminusone.data.LandscapeTriggerBehavior.CUSTOM_PER_SPOT &&
            primaryBall.landscapeBehavior != null
    val nextTrigger = if (canSyncLandscape) {
        state.triggerConfig.copy(landscapeBehavior = primaryBall.landscapeBehavior!!).syncLegacyMirrors()
    } else {
        state.triggerConfig
    }
    return if (nextTrigger == state.triggerConfig && nextBall == state.suspensionBallConfig) {
        state
    } else {
        state.copy(triggerConfig = nextTrigger, suspensionBallConfig = nextBall)
    }
}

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
