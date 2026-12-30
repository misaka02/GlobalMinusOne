package com.example.globalminusone.data.policy

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import kotlinx.serialization.Serializable

/** Swipe direction token kept inside `data.policy` to avoid data -> service coupling. */
enum class BallSwipeDirection { UP, DOWN, LEFT, RIGHT }

/** Independent interaction mode for the floating ball: tap-only safety or custom multi-directional gestures. */
@Serializable
enum class SuspensionBallInteractionMode(val label: String) {
    SIMPLE_TAP("极简防误触"),
    CUSTOM_GESTURES("自定义手势")
}

/** Per-mode persisted edge-trigger profile so switching trigger modes never overwrites other modes' geometry or actions. */
@Immutable
@Serializable
data class EdgeTriggerModeProfile(
    val triggerPosition: TriggerPosition = TriggerPosition.LEFT,
    val defaultShowSide: ShowSideMode = ShowSideMode.FOLLOW_TRIGGER,
    val touchWidthPercent: Int = 3,
    val touchHeightPercent: Int = 15,
    val touchOffsetPercent: Int = 70,
    val touchVisible: Boolean = true,
    val touchAlpha: Float = 0.45f,
    val touchColorHex: Long = 0xFFDFDFDD,
    val vibrate: Boolean = true,
    val useSystemVibrate: Boolean = false,
    val avoidInputMethod: Boolean = true,
    val minimumSwipeDistanceDp: Int = 48,
    val secondSlideTimeoutMs: Int = 1200,
    val sidePullHorizontalOffsetDp: Int = -1,
    val singleTapAction: GestureAction = GestureAction.NONE,
    val doubleTapAction: GestureAction = GestureAction.NONE,
    val longPressAction: GestureAction = GestureAction.NONE,
    val swipeUpAction: GestureAction = GestureAction.NONE,
    val swipeDownAction: GestureAction = GestureAction.NONE,
    val swipeLeftAction: GestureAction = GestureAction.RIGHT_OPEN_NOS,
    val swipeRightAction: GestureAction = GestureAction.LEFT_OPEN_NOS
)

internal object TriggerModeProfilePolicy {

    fun isEdgeMode(way: TriggerWay): Boolean =
        way == TriggerWay.SLIDE || way == TriggerWay.SECOND_SLIDE || way == TriggerWay.SIDE_PULLDOWN

    fun captureProfile(config: TriggerConfig): EdgeTriggerModeProfile = EdgeTriggerModeProfile(
        triggerPosition = config.triggerPosition,
        defaultShowSide = config.defaultShowSide,
        touchWidthPercent = config.touchWidthPercent,
        touchHeightPercent = config.touchHeightPercent,
        touchOffsetPercent = config.touchOffsetPercent,
        touchVisible = config.touchVisible,
        touchAlpha = config.touchAlpha,
        touchColorHex = config.touchColorHex,
        vibrate = config.vibrate,
        useSystemVibrate = config.useSystemVibrate,
        avoidInputMethod = config.avoidInputMethod,
        minimumSwipeDistanceDp = config.minimumSwipeDistanceDp,
        secondSlideTimeoutMs = config.secondSlideTimeoutMs,
        sidePullHorizontalOffsetDp = config.sidePullHorizontalOffsetDp,
        singleTapAction = config.singleTapAction,
        doubleTapAction = config.doubleTapAction,
        longPressAction = config.longPressAction,
        swipeUpAction = config.swipeUpAction,
        swipeDownAction = config.swipeDownAction,
        swipeLeftAction = config.swipeLeftAction,
        swipeRightAction = config.swipeRightAction
    )

    fun defaultProfileFor(way: TriggerWay): EdgeTriggerModeProfile = when (way) {
        TriggerWay.SIDE_PULLDOWN -> EdgeTriggerModeProfile(
            triggerPosition = TriggerPosition.LEFT,
            touchOffsetPercent = 30,
            touchHeightPercent = 24,
            swipeLeftAction = GestureAction.NONE,
            swipeRightAction = GestureAction.NONE
        )
        TriggerWay.SECOND_SLIDE -> EdgeTriggerModeProfile(secondSlideTimeoutMs = 1200)
        else -> EdgeTriggerModeProfile()
    }

    fun syncActiveProfile(config: TriggerConfig): TriggerConfig {
        val synced = config.syncLegacyMirrors()
        if (!isEdgeMode(synced.triggerWay)) return synced
        val sanitized = sanitizeForWay(synced, synced.triggerWay)
        return sanitized.copy(
            modeProfiles = sanitized.modeProfiles + (synced.triggerWay.name to captureProfile(sanitized))
        )
    }

    fun switchTriggerWay(current: TriggerConfig, targetWay: TriggerWay): TriggerConfig {
        if (current.triggerWay == targetWay) return current
        val updatedMap = if (isEdgeMode(current.triggerWay)) {
            current.modeProfiles + (current.triggerWay.name to captureProfile(current))
        } else {
            current.modeProfiles
        }
        val base = current.copy(
            triggerWay = targetWay,
            modeProfiles = updatedMap
        ).syncLegacyMirrors()
        if (!isEdgeMode(targetWay)) return base
        val restored = updatedMap[targetWay.name] ?: defaultProfileFor(targetWay)
        val merged = applyProfile(base, restored)
        return sanitizeForWay(merged, targetWay).syncLegacyMirrors()
    }

    private fun applyProfile(config: TriggerConfig, rawProfile: EdgeTriggerModeProfile): TriggerConfig {
        val p = normalizeModeProfile(config.triggerWay.name, rawProfile)
        return config.withPosition(p.triggerPosition)
            .withTouchGeometry(p.touchOffsetPercent, p.touchHeightPercent, p.touchWidthPercent)
            .copy(
                defaultShowSide = p.defaultShowSide,
                touchVisible = p.touchVisible,
                touchAlpha = p.touchAlpha,
                touchColorHex = p.touchColorHex,
                vibrate = p.vibrate,
                useSystemVibrate = p.useSystemVibrate,
                avoidInputMethod = p.avoidInputMethod,
                minimumSwipeDistanceDp = p.minimumSwipeDistanceDp,
                secondSlideTimeoutMs = p.secondSlideTimeoutMs,
                sidePullHorizontalOffsetDp = p.sidePullHorizontalOffsetDp,
                singleTapAction = p.singleTapAction,
                doubleTapAction = p.doubleTapAction,
                longPressAction = p.longPressAction,
                swipeUpAction = p.swipeUpAction,
                swipeDownAction = p.swipeDownAction,
                swipeLeftAction = p.swipeLeftAction,
                swipeRightAction = p.swipeRightAction
            ).syncLegacyMirrors()
    }

    private fun sanitizeForWay(config: TriggerConfig, way: TriggerWay): TriggerConfig =
        if (way == TriggerWay.SIDE_PULLDOWN &&
            config.triggerPosition !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
        ) {
            config.withPosition(TriggerPosition.LEFT)
        } else {
            config
        }

    fun effectiveTriggerPosition(config: TriggerConfig): TriggerPosition =
        sanitizeForWay(config, config.triggerWay).triggerPosition

    private fun normalizeModeProfile(wayKey: String, profile: EdgeTriggerModeProfile): EdgeTriggerModeProfile {
        val safePosition = if (wayKey == TriggerWay.SIDE_PULLDOWN.name &&
            profile.triggerPosition !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
        ) {
            TriggerPosition.LEFT
        } else {
            profile.triggerPosition
        }
        return profile.copy(
            triggerPosition = safePosition,
            touchWidthPercent = profile.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT),
            touchHeightPercent = profile.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT),
            touchOffsetPercent = profile.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT),
            touchAlpha = profile.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA),
            minimumSwipeDistanceDp = profile.minimumSwipeDistanceDp.coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP),
            secondSlideTimeoutMs = profile.secondSlideTimeoutMs.coerceIn(
                MIN_SECOND_SLIDE_TIMEOUT_MS,
                MAX_SECOND_SLIDE_TIMEOUT_MS
            ),
            sidePullHorizontalOffsetDp = profile.sidePullHorizontalOffsetDp.coerceIn(
                MIN_SIDE_PULL_OFFSET_DP,
                MAX_SIDE_PULL_OFFSET_DP
            )
        )
    }

    /**
     * Normalizes trigger geometry, alpha, timeout, and every stored [EdgeTriggerModeProfile] against
     * single-source policy bounds.
     *
     * [clampMinimumSwipeDistance] defaults to `false` on decode paths so current-schema (`v2`) out-of-range
     * `minimumSwipeDistanceDp` values remain caught by [com.example.globalminusone.data.storage.ConfigurationStateValidator],
     * while pre-v2 legacy configs (`12..15`) are migrated beforehand by `ConfigurationCodec` and runtime
     * preference updates pass `clampMinimumSwipeDistance = true`.
     */
    fun normalizeTriggerConfig(
        config: TriggerConfig,
        clampMinimumSwipeDistance: Boolean = false
    ): TriggerConfig {
        val normalizedProfiles = if (config.modeProfiles.isEmpty()) {
            config.modeProfiles
        } else {
            config.modeProfiles.mapValues { (wayKey, profile) -> normalizeModeProfile(wayKey, profile) }
        }
        val base = sanitizeForWay(config.copy(modeProfiles = normalizedProfiles), config.triggerWay)
        return base.copy(
            touchWidthPercent = base.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT),
            touchHeightPercent = base.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT),
            touchOffsetPercent = base.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT),
            touchAlpha = base.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA),
            minimumSwipeDistanceDp = if (clampMinimumSwipeDistance) {
                base.minimumSwipeDistanceDp.coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP)
            } else {
                base.minimumSwipeDistanceDp
            },
            secondSlideTimeoutMs = base.secondSlideTimeoutMs.coerceIn(
                MIN_SECOND_SLIDE_TIMEOUT_MS,
                MAX_SECOND_SLIDE_TIMEOUT_MS
            ),
            sidePullHorizontalOffsetDp = base.sidePullHorizontalOffsetDp.coerceIn(
                MIN_SIDE_PULL_OFFSET_DP,
                MAX_SIDE_PULL_OFFSET_DP
            )
        ).syncLegacyMirrors()
    }

    fun resolveBallOpenSide(ball: SuspensionBallConfig): TriggerSide =
        resolveBallOpenAnchor(ball).toLegacyTriggerSide(TriggerSide.LEFT)

    fun resolveBallOpenAnchor(ball: SuspensionBallConfig): PanelAnchor = when (ball.defaultShowSide) {
        ShowSideMode.LEFT -> PanelAnchor.LEFT
        ShowSideMode.RIGHT -> PanelAnchor.RIGHT
        ShowSideMode.BOTTOM -> PanelAnchor.BOTTOM
        ShowSideMode.FOLLOW_TRIGGER ->
            if (sanitizeBallPosPercent(ball.posXPercent, DEFAULT_BALL_POS_X_PERCENT) >= 0.5f) {
                PanelAnchor.RIGHT
            } else {
                PanelAnchor.LEFT
            }
    }

    fun resolveBallLongPressOutcome(ball: SuspensionBallConfig, dragged: Boolean): GestureAction? {
        if (ball.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP) return null
        if (!ball.positionLocked || dragged) return null
        return ball.longPressAction.takeIf { it != GestureAction.NONE }
    }

    fun resolveBallSwipeAction(ball: SuspensionBallConfig, dir: BallSwipeDirection): GestureAction {
        if (ball.interactionMode == SuspensionBallInteractionMode.SIMPLE_TAP) return GestureAction.NONE
        return when (dir) {
            BallSwipeDirection.UP -> ball.swipeUpAction
            BallSwipeDirection.DOWN -> ball.swipeDownAction
            BallSwipeDirection.LEFT -> ball.swipeLeftAction
            BallSwipeDirection.RIGHT -> ball.swipeRightAction
        }
    }
}
