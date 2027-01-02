package com.example.globalminusone.data.policy

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import kotlinx.serialization.Serializable
import java.util.UUID

const val MAX_TRIGGER_SPOTS = 8
const val PRIMARY_EDGE_SPOT_ID = "primary_edge"
const val PRIMARY_EDGE_LEFT_SPOT_ID = "primary_edge_left"
const val PRIMARY_EDGE_RIGHT_SPOT_ID = "primary_edge_right"
const val PRIMARY_BALL_SPOT_ID = "primary_ball"

@Serializable
enum class TriggerSpotType(val label: String) {
    EDGE_BAR("边缘手势条"),
    FLOATING_BALL("悬浮球")
}

@Serializable
enum class TriggerSpotBindingMode(val label: String) {
    SHARED_MAIN("共享主面板"),
    MAIN_WITH_OVERRIDE("主面板（独立位置尺寸）"),
    INDEPENDENT_PANEL("独立完整多页面板")
}

enum class TriggerSpotPreset(val label: String) {
    LEFT_SLIDE("左侧滑出"),
    RIGHT_SLIDE("右侧滑出"),
    BOTTOM_DRAWER("底部上滑抽屉"),
    FLOATING_BALL("桌面悬浮球")
}

/**
 * Parallel trigger entry point (`EDGE_BAR` or `FLOATING_BALL`) with optional per-spot anchor,
 * landscape behavior, geometry override, or bound main-equivalent sub-panel.
 */
@Immutable
@Serializable
data class TriggerSpotConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "呼出口",
    val enabled: Boolean = true,
    val spotType: TriggerSpotType = TriggerSpotType.EDGE_BAR,
    val edge: TriggerPosition = TriggerPosition.LEFT,
    val triggerWay: TriggerWay = TriggerWay.SLIDE,
    val touchWidthPercent: Int = 3,
    val touchHeightPercent: Int = 15,
    val touchOffsetPercent: Int = 70,
    val sidePullHorizontalOffsetDp: Int = -1,
    val touchVisible: Boolean = true,
    val touchAlpha: Float = 0.45f,
    val touchColorHex: Long = 0xFFDFDFDD,
    val vibrate: Boolean? = null,
    val useSystemVibrate: Boolean? = null,
    val minimumSwipeDistanceDp: Int? = null,
    val secondSlideTimeoutMs: Int? = null,
    val singleTapAction: GestureAction = GestureAction.NONE,
    val doubleTapAction: GestureAction = GestureAction.NONE,
    val longPressAction: GestureAction = GestureAction.NONE,
    val swipeUpAction: GestureAction = GestureAction.NONE,
    val swipeDownAction: GestureAction = GestureAction.NONE,
    val swipeLeftAction: GestureAction = GestureAction.RIGHT_OPEN_NOS,
    val swipeRightAction: GestureAction = GestureAction.LEFT_OPEN_NOS,
    val ballRadiusDp: Int = 22,
    val ballAlpha: Float = 0.75f,
    val ballPosXPercent: Float = 0.92f,
    val ballPosYPercent: Float = 0.65f,
    val ballAutoSnap: Boolean = false,
    val ballBreatheMode: Boolean = false,
    val ballInteractionMode: SuspensionBallInteractionMode? = null,
    val ballPositionLocked: Boolean? = null,
    val openAnchorMode: ShowSideMode = ShowSideMode.FOLLOW_TRIGGER,
    val landscapeBehavior: LandscapeTriggerBehavior? = null,
    val bindingMode: TriggerSpotBindingMode = TriggerSpotBindingMode.SHARED_MAIN,
    val boundSubPanelId: String = "",
    val initialPageId: String = "",
    val geometryOverride: PanelGeometryOverride? = null,
    val landscapeGeometryOverride: PanelGeometryOverride? = null
)

/** Runtime panel presentation session passed from a trigger spot into OverlayService and MinusOnePanel. */
@Immutable
data class ActivePanelSession(
    val spotId: String = "",
    val spotName: String = "",
    val anchor: PanelAnchor = PanelAnchor.LEFT,
    val boundSubPanelId: String? = null,
    val initialPageId: String? = null,
    val rootMode: Boolean = false,
    val geometryOverride: PanelGeometryOverride? = null,
    val landscapeGeometryOverride: PanelGeometryOverride? = null
)

internal fun buildPrimaryTriggerSpots(
    trigger: TriggerConfig,
    ball: SuspensionBallConfig
): List<TriggerSpotConfig> = when (trigger.triggerWay) {
    TriggerWay.NONE -> emptyList()
    TriggerWay.SUSPENSION_BALL -> listOf(
        ballSpotFromConfig(PRIMARY_BALL_SPOT_ID, "悬浮球主入口", trigger, ball)
    )
    else -> when (val pos = TriggerModeProfilePolicy.effectiveTriggerPosition(trigger)) {
        TriggerPosition.BOTH -> listOf(
            edgeSpotFromTrigger(PRIMARY_EDGE_LEFT_SPOT_ID, "左侧主入口", TriggerPosition.LEFT, trigger),
            edgeSpotFromTrigger(PRIMARY_EDGE_RIGHT_SPOT_ID, "右侧主入口", TriggerPosition.RIGHT, trigger)
        )
        else -> listOf(edgeSpotFromTrigger(PRIMARY_EDGE_SPOT_ID, "${pos.label}主入口", pos, trigger))
    }
}

fun resolveEffectiveTriggerSpots(state: GlobalMinusOneState): List<TriggerSpotConfig> =
    resolveEffectiveTriggerSpots(state.triggerConfig, state.suspensionBallConfig, state.triggerSpots)

fun resolveEffectiveTriggerSpots(
    triggerConfig: TriggerConfig,
    suspensionBallConfig: SuspensionBallConfig,
    triggerSpots: List<TriggerSpotConfig>
): List<TriggerSpotConfig> {
    if (triggerSpots.isNotEmpty()) return triggerSpots.take(MAX_TRIGGER_SPOTS)
    return buildPrimaryTriggerSpots(triggerConfig, suspensionBallConfig)
}

fun materializeTriggerSpots(state: GlobalMinusOneState): List<TriggerSpotConfig> =
    if (state.triggerSpots.isNotEmpty()) state.triggerSpots.take(MAX_TRIGGER_SPOTS)
    else resolveEffectiveTriggerSpots(state)

/**
 * Expands an enabled [TriggerSpotType.EDGE_BAR] spot into physical window edges so
 * `TriggerPosition.BOTH` renders both LEFT and RIGHT edge windows at runtime.
 */
fun expandEdgeSpotPositions(spot: TriggerSpotConfig): List<TriggerPosition> {
    if (spot.spotType != TriggerSpotType.EDGE_BAR) return emptyList()
    return when {
        spot.edge == TriggerPosition.BOTH -> listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT)
        spot.triggerWay == TriggerWay.SIDE_PULLDOWN &&
            spot.edge !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT) -> listOf(TriggerPosition.LEFT)
        else -> listOf(spot.edge)
    }
}

internal fun edgeSpotSlotKey(spotId: String, position: TriggerPosition): String = "$spotId::${position.name}"

internal fun parseSpotIdFromEdgeSlotKey(slotKey: String): String =
    slotKey.substringBeforeLast("::")

fun canDisableTriggerSpot(spots: List<TriggerSpotConfig>, spotId: String): Boolean =
    spots.any { it.enabled && it.id != spotId }

fun canRemoveTriggerSpot(spots: List<TriggerSpotConfig>, spotId: String): Boolean {
    val target = spots.firstOrNull { it.id == spotId } ?: return false
    val remaining = spots.filterNot { it.id == spotId }
    if (remaining.isEmpty()) return true
    return !target.enabled || remaining.any { it.enabled }
}

fun spotToTriggerConfig(
    spot: TriggerSpotConfig,
    base: TriggerConfig,
    edgeOverride: TriggerPosition? = null
): TriggerConfig {
    val safeWay = when (spot.triggerWay) {
        TriggerWay.NONE, TriggerWay.SUSPENSION_BALL -> TriggerWay.SLIDE
        else -> spot.triggerWay
    }
    val rawEdge = edgeOverride ?: spot.edge
    val safeEdge = if (safeWay == TriggerWay.SIDE_PULLDOWN &&
        rawEdge !in setOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.BOTH)
    ) {
        TriggerPosition.LEFT
    } else {
        rawEdge
    }
    return base.copy(
        triggerWay = safeWay,
        triggerPosition = safeEdge,
        defaultShowSide = spot.openAnchorMode,
        touchWidthPercent = spot.touchWidthPercent.coerceIn(MIN_TOUCH_WIDTH_PERCENT, MAX_TOUCH_WIDTH_PERCENT),
        touchHeightPercent = spot.touchHeightPercent.coerceIn(MIN_TOUCH_HEIGHT_PERCENT, MAX_TOUCH_HEIGHT_PERCENT),
        touchOffsetPercent = spot.touchOffsetPercent.coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT),
        sidePullHorizontalOffsetDp = spot.sidePullHorizontalOffsetDp.coerceIn(MIN_SIDE_PULL_OFFSET_DP, MAX_SIDE_PULL_OFFSET_DP),
        touchVisible = spot.touchVisible,
        touchAlpha = spot.touchAlpha.sanitizeFiniteIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA, DEFAULT_TOUCH_ALPHA),
        touchColorHex = spot.touchColorHex,
        vibrate = spot.vibrate ?: base.vibrate,
        useSystemVibrate = spot.useSystemVibrate ?: base.useSystemVibrate,
        minimumSwipeDistanceDp = (spot.minimumSwipeDistanceDp ?: base.minimumSwipeDistanceDp)
            .coerceIn(MIN_TRIGGER_SWIPE_DP, MAX_TRIGGER_SWIPE_DP),
        secondSlideTimeoutMs = (spot.secondSlideTimeoutMs ?: base.secondSlideTimeoutMs)
            .coerceIn(MIN_SECOND_SLIDE_TIMEOUT_MS, MAX_SECOND_SLIDE_TIMEOUT_MS),
        singleTapAction = spot.singleTapAction,
        doubleTapAction = spot.doubleTapAction,
        longPressAction = spot.longPressAction,
        swipeUpAction = spot.swipeUpAction,
        swipeDownAction = spot.swipeDownAction,
        swipeLeftAction = spot.swipeLeftAction,
        swipeRightAction = spot.swipeRightAction,
        landscapeBehavior = spot.landscapeBehavior ?: base.landscapeBehavior
    ).syncLegacyMirrors()
}

fun spotToSuspensionBallConfig(spot: TriggerSpotConfig, base: SuspensionBallConfig): SuspensionBallConfig =
    base.copy(
        radiusDp = spot.ballRadiusDp.coerceIn(MIN_BALL_RADIUS_DP, MAX_BALL_RADIUS_DP),
        alpha = spot.ballAlpha.sanitizeFiniteIn(MIN_BALL_ALPHA, MAX_BALL_ALPHA, DEFAULT_BALL_ALPHA),
        breatheMode = spot.ballBreatheMode,
        posXPercent = sanitizeBallPosPercent(spot.ballPosXPercent, DEFAULT_BALL_POS_X_PERCENT),
        posYPercent = sanitizeBallPosPercent(spot.ballPosYPercent, DEFAULT_BALL_POS_Y_PERCENT),
        snapToEdge = spot.ballAutoSnap,
        defaultShowSide = spot.openAnchorMode,
        vibrate = spot.vibrate ?: base.vibrate,
        useSystemVibrate = spot.useSystemVibrate ?: base.useSystemVibrate,
        interactionMode = spot.ballInteractionMode ?: base.interactionMode,
        positionLocked = spot.ballPositionLocked ?: base.positionLocked,
        singleTapAction = spot.singleTapAction,
        doubleTapAction = spot.doubleTapAction,
        longPressAction = spot.longPressAction,
        swipeUpAction = spot.swipeUpAction,
        swipeDownAction = spot.swipeDownAction,
        swipeLeftAction = spot.swipeLeftAction,
        swipeRightAction = spot.swipeRightAction
    )

fun resolveSpotOpenAnchor(
    spot: TriggerSpotConfig,
    action: GestureAction? = null,
    currentAnchor: PanelAnchor = PanelAnchor.LEFT,
    triggeredEdge: TriggerPosition = spot.edge
): PanelAnchor = when (spot.openAnchorMode) {
    ShowSideMode.LEFT -> PanelAnchor.LEFT
    ShowSideMode.RIGHT -> PanelAnchor.RIGHT
    ShowSideMode.BOTTOM -> PanelAnchor.BOTTOM
    ShowSideMode.FOLLOW_TRIGGER -> resolveFollowTriggerSpotAnchor(spot, action, currentAnchor, triggeredEdge)
}

private fun resolveFollowTriggerSpotAnchor(
    spot: TriggerSpotConfig,
    action: GestureAction?,
    currentAnchor: PanelAnchor,
    triggeredEdge: TriggerPosition
): PanelAnchor {
    when (action) {
        GestureAction.BOTTOM_OPEN_NOS -> return PanelAnchor.BOTTOM
        GestureAction.RIGHT_OPEN_NOS -> return PanelAnchor.RIGHT
        GestureAction.LEFT_OPEN_NOS -> return PanelAnchor.LEFT
        else -> Unit
    }
    if (spot.spotType == TriggerSpotType.FLOATING_BALL) {
        return if (sanitizeBallPosPercent(spot.ballPosXPercent, DEFAULT_BALL_POS_X_PERCENT) >= 0.5f) {
            PanelAnchor.RIGHT
        } else {
            PanelAnchor.LEFT
        }
    }
    return anchorForEdgeOrNull(triggeredEdge) ?: anchorForEdgeOrNull(spot.edge) ?: currentAnchor
}

private fun anchorForEdgeOrNull(edge: TriggerPosition): PanelAnchor? = when (edge) {
    TriggerPosition.BOTTOM -> PanelAnchor.BOTTOM
    TriggerPosition.RIGHT -> PanelAnchor.RIGHT
    TriggerPosition.LEFT -> PanelAnchor.LEFT
    else -> null
}

fun buildActivePanelSession(
    state: GlobalMinusOneState,
    spot: TriggerSpotConfig?,
    anchor: PanelAnchor
): ActivePanelSession {
    if (spot == null) return ActivePanelSession(anchor = anchor)
    return when (spot.bindingMode) {
        TriggerSpotBindingMode.SHARED_MAIN -> ActivePanelSession(
            spotId = spot.id,
            spotName = spot.name,
            anchor = anchor
        )
        TriggerSpotBindingMode.MAIN_WITH_OVERRIDE -> ActivePanelSession(
            spotId = spot.id,
            spotName = spot.name,
            anchor = anchor,
            geometryOverride = spot.geometryOverride?.normalized(),
            landscapeGeometryOverride = spot.landscapeGeometryOverride?.normalized()
        )
        TriggerSpotBindingMode.INDEPENDENT_PANEL -> {
            val validSub = spot.boundSubPanelId.takeIf { id ->
                id.isNotBlank() && state.subPanels.any { it.id == id }
            }
            if (validSub == null) {
                ActivePanelSession(spotId = spot.id, spotName = spot.name, anchor = anchor)
            } else {
                ActivePanelSession(
                    spotId = spot.id,
                    spotName = spot.name,
                    anchor = anchor,
                    boundSubPanelId = validSub,
                    initialPageId = spot.initialPageId.takeIf { it.isNotBlank() },
                    rootMode = true
                )
            }
        }
    }
}

fun createPresetTriggerSpot(
    preset: TriggerSpotPreset,
    existingCount: Int,
    newId: () -> String = { UUID.randomUUID().toString() }
): TriggerSpotConfig {
    val suffix = existingCount + 1
    return when (preset) {
        TriggerSpotPreset.LEFT_SLIDE -> TriggerSpotConfig(
            id = newId(),
            name = "左侧入口 $suffix",
            spotType = TriggerSpotType.EDGE_BAR,
            edge = TriggerPosition.LEFT
        )
        TriggerSpotPreset.RIGHT_SLIDE -> TriggerSpotConfig(
            id = newId(),
            name = "右侧入口 $suffix",
            spotType = TriggerSpotType.EDGE_BAR,
            edge = TriggerPosition.RIGHT
        )
        TriggerSpotPreset.BOTTOM_DRAWER -> TriggerSpotConfig(
            id = newId(),
            name = "底部上滑 $suffix",
            spotType = TriggerSpotType.EDGE_BAR,
            edge = TriggerPosition.BOTTOM,
            touchOffsetPercent = 85,
            touchHeightPercent = 22,
            swipeUpAction = GestureAction.BOTTOM_OPEN_NOS,
            swipeLeftAction = GestureAction.NONE,
            swipeRightAction = GestureAction.NONE,
            openAnchorMode = ShowSideMode.BOTTOM
        )
        TriggerSpotPreset.FLOATING_BALL -> TriggerSpotConfig(
            id = newId(),
            name = "悬浮球 $suffix",
            spotType = TriggerSpotType.FLOATING_BALL,
            triggerWay = TriggerWay.SUSPENSION_BALL,
            singleTapAction = GestureAction.LEFT_OPEN_NOS,
            swipeLeftAction = GestureAction.NONE,
            swipeRightAction = GestureAction.NONE
        )
    }
}

private fun edgeSpotFromTrigger(
    id: String,
    name: String,
    edge: TriggerPosition,
    trigger: TriggerConfig
): TriggerSpotConfig = TriggerSpotConfig(
    id = id,
    name = name,
    enabled = true,
    spotType = TriggerSpotType.EDGE_BAR,
    edge = if (edge == TriggerPosition.BOTH) TriggerPosition.LEFT else edge,
    triggerWay = if (TriggerModeProfilePolicy.isEdgeMode(trigger.triggerWay)) trigger.triggerWay else TriggerWay.SLIDE,
    touchWidthPercent = trigger.touchWidthPercent,
    touchHeightPercent = trigger.touchHeightPercent,
    touchOffsetPercent = trigger.touchOffsetPercent,
    sidePullHorizontalOffsetDp = trigger.sidePullHorizontalOffsetDp,
    touchVisible = trigger.touchVisible,
    touchAlpha = trigger.touchAlpha,
    touchColorHex = trigger.touchColorHex,
    singleTapAction = trigger.singleTapAction,
    doubleTapAction = trigger.doubleTapAction,
    longPressAction = trigger.longPressAction,
    swipeUpAction = trigger.swipeUpAction,
    swipeDownAction = trigger.swipeDownAction,
    swipeLeftAction = trigger.swipeLeftAction,
    swipeRightAction = trigger.swipeRightAction,
    openAnchorMode = trigger.defaultShowSide,
    landscapeBehavior = trigger.landscapeBehavior
)

private fun ballSpotFromConfig(
    id: String,
    name: String,
    trigger: TriggerConfig,
    ball: SuspensionBallConfig
): TriggerSpotConfig = TriggerSpotConfig(
    id = id,
    name = name,
    enabled = true,
    spotType = TriggerSpotType.FLOATING_BALL,
    triggerWay = TriggerWay.SUSPENSION_BALL,
    singleTapAction = ball.singleTapAction,
    doubleTapAction = ball.doubleTapAction,
    longPressAction = ball.longPressAction,
    swipeUpAction = ball.swipeUpAction,
    swipeDownAction = ball.swipeDownAction,
    swipeLeftAction = ball.swipeLeftAction,
    swipeRightAction = ball.swipeRightAction,
    ballRadiusDp = ball.radiusDp,
    ballAlpha = ball.alpha,
    ballPosXPercent = ball.posXPercent,
    ballPosYPercent = ball.posYPercent,
    ballAutoSnap = ball.snapToEdge,
    ballBreatheMode = ball.breatheMode,
    openAnchorMode = ball.defaultShowSide,
    landscapeBehavior = trigger.landscapeBehavior
)

internal object TriggerSpotOperations {
    fun addSpot(current: GlobalMinusOneState, spot: TriggerSpotConfig): GlobalMinusOneState? {
        if (current.advancedConfig.layoutLocked) return null
        val baseList = materializeTriggerSpots(current)
        if (baseList.size >= MAX_TRIGGER_SPOTS) return null
        val uniqueId = if (baseList.any { it.id == spot.id } || spot.id.isBlank()) {
            UUID.randomUUID().toString()
        } else {
            spot.id
        }
        val clean = spot.copy(
            id = uniqueId,
            name = spot.name.trim().ifBlank { "呼出口 ${baseList.size + 1}" }
        )
        return current.copy(triggerSpots = baseList + clean)
    }

    fun updateSpot(
        current: GlobalMinusOneState,
        spotId: String,
        ignoreLock: Boolean = false,
        transform: (TriggerSpotConfig) -> TriggerSpotConfig
    ): GlobalMinusOneState? {
        if (!ignoreLock && current.advancedConfig.layoutLocked) return null
        val baseList = materializeTriggerSpots(current)
        val idx = baseList.indexOfFirst { it.id == spotId }
        if (idx < 0) return null
        val nextSpot = transform(baseList[idx]).copy(id = spotId)
        if (baseList[idx].enabled && !nextSpot.enabled && !canDisableTriggerSpot(baseList, spotId)) {
            return null
        }
        val updated = baseList.toMutableList().apply { this[idx] = nextSpot }
        val preserveCustomPerSpot =
            current.triggerConfig.landscapeBehavior == LandscapeTriggerBehavior.CUSTOM_PER_SPOT
        return if (
            current.triggerSpots.isEmpty() &&
            updated.size == 1 &&
            !preserveCustomPerSpot &&
            isPlainPrimaryTriggerSpot(nextSpot)
        ) {
            syncSingleSpotBackIfEligible(current, updated)
        } else {
            syncPrimarySpotsBackToGlobalConfig(
                state = current.copy(triggerSpots = updated),
                changedSpotIds = listOf(spotId),
                previousSpots = baseList
            )
        }
    }

    fun updateSpotsBatch(
        current: GlobalMinusOneState,
        updates: Map<String, (TriggerSpotConfig) -> TriggerSpotConfig>,
        ignoreLock: Boolean = false
    ): GlobalMinusOneState? {
        if (updates.isEmpty()) return current
        if (!ignoreLock && current.advancedConfig.layoutLocked) return null
        val baseList = materializeTriggerSpots(current)
        val updated = baseList.toMutableList()
        for ((spotId, transform) in updates) {
            val idx = updated.indexOfFirst { it.id == spotId }
            if (idx < 0) return null
            updated[idx] = transform(updated[idx]).copy(id = spotId)
        }
        if (baseList.any { it.enabled } && updated.none { it.enabled }) return null
        val preserveCustomPerSpot =
            current.triggerConfig.landscapeBehavior == LandscapeTriggerBehavior.CUSTOM_PER_SPOT
        return if (
            current.triggerSpots.isEmpty() &&
            updated.size == 1 &&
            !preserveCustomPerSpot &&
            isPlainPrimaryTriggerSpot(updated.single())
        ) {
            syncSingleSpotBackIfEligible(current, updated)
        } else {
            syncPrimarySpotsBackToGlobalConfig(
                state = current.copy(triggerSpots = updated),
                changedSpotIds = updates.keys,
                previousSpots = baseList
            )
        }
    }

    fun removeSpot(current: GlobalMinusOneState, spotId: String): GlobalMinusOneState? {
        if (current.advancedConfig.layoutLocked) return null
        val baseList = materializeTriggerSpots(current)
        if (!canRemoveTriggerSpot(baseList, spotId)) return null
        val remaining = baseList.filterNot { it.id == spotId }
        return syncSingleSpotBackIfEligible(current, remaining)
    }

    /** Restores default primary trigger spot(s) for the active [TriggerWay] when only custom spots remain. */
    fun restorePrimarySpots(current: GlobalMinusOneState): GlobalMinusOneState? {
        if (current.advancedConfig.layoutLocked) return null
        if (current.triggerConfig.triggerWay == TriggerWay.NONE) return null
        val existing = materializeTriggerSpots(current)
        val freshPrimary = buildPrimaryTriggerSpots(current.triggerConfig, current.suspensionBallConfig)
        if (freshPrimary.isEmpty()) return null
        val missing = freshPrimary.filter { candidate -> existing.none { it.id == candidate.id } }
        if (missing.isEmpty()) return null
        val budget = (MAX_TRIGGER_SPOTS - existing.size).coerceAtLeast(0)
        if (budget <= 0) return null
        val toPrepend = if (
            missing.size > budget &&
            budget == 1 &&
            TriggerModeProfilePolicy.effectiveTriggerPosition(current.triggerConfig) == TriggerPosition.BOTH &&
            missing.all { it.spotType == TriggerSpotType.EDGE_BAR }
        ) {
            listOf(
                missing.first().copy(
                    id = PRIMARY_EDGE_SPOT_ID,
                    name = "${TriggerPosition.BOTH.label}主入口",
                    edge = TriggerPosition.BOTH
                )
            )
        } else {
            missing.take(budget)
        }
        return current.copy(triggerSpots = toPrepend + existing)
    }

    /** Re-enables all disabled primary spot(s) matching the active [TriggerWay]. */
    fun enablePrimarySpots(current: GlobalMinusOneState): GlobalMinusOneState? {
        if (current.advancedConfig.layoutLocked) return null
        if (current.triggerSpots.isEmpty()) return null
        val targetIds = when (current.triggerConfig.triggerWay) {
            TriggerWay.NONE -> emptySet()
            TriggerWay.SUSPENSION_BALL -> setOf(PRIMARY_BALL_SPOT_ID)
            else -> setOf(PRIMARY_EDGE_SPOT_ID, PRIMARY_EDGE_LEFT_SPOT_ID, PRIMARY_EDGE_RIGHT_SPOT_ID)
        }
        if (targetIds.isEmpty()) return null
        var changed = false
        val updated = current.triggerSpots.map { spot ->
            if (spot.id in targetIds && !spot.enabled) {
                changed = true
                spot.copy(enabled = true)
            } else {
                spot
            }
        }
        return if (changed) current.copy(triggerSpots = updated) else null
    }

    private fun syncSingleSpotBackIfEligible(
        current: GlobalMinusOneState,
        remaining: List<TriggerSpotConfig>
    ): GlobalMinusOneState {
        if (remaining.isEmpty()) {
            return current.copy(
                triggerConfig = current.triggerConfig.copy(triggerWay = TriggerWay.NONE).syncLegacyMirrors(),
                triggerSpots = emptyList()
            )
        }
        val preserveCustomPerSpot =
            current.triggerConfig.landscapeBehavior == LandscapeTriggerBehavior.CUSTOM_PER_SPOT
        if (remaining.size != 1 || preserveCustomPerSpot || !isPlainPrimaryTriggerSpot(remaining.first())) {
            val remainingState = current.copy(triggerSpots = remaining)
            val only = remaining.singleOrNull()
            return if (only != null && isPrimaryTriggerSpotId(only.id)) {
                syncPrimarySpotsBackToGlobalConfig(remainingState, listOf(only.id))
            } else {
                remainingState
            }
        }
        val only = remaining.first()
        return when (only.spotType) {
            TriggerSpotType.EDGE_BAR -> {
                val syncedTrigger = TriggerModeProfilePolicy.syncActiveProfile(
                    spotToTriggerConfig(only, current.triggerConfig)
                )
                current.copy(triggerConfig = syncedTrigger, triggerSpots = emptyList())
            }
            TriggerSpotType.FLOATING_BALL -> current.copy(
                triggerConfig = current.triggerConfig.copy(
                    triggerWay = TriggerWay.SUSPENSION_BALL,
                    landscapeBehavior = only.landscapeBehavior ?: current.triggerConfig.landscapeBehavior
                ).syncLegacyMirrors(),
                suspensionBallConfig = spotToSuspensionBallConfig(only, current.suspensionBallConfig),
                triggerSpots = emptyList()
            )
        }
    }
}
