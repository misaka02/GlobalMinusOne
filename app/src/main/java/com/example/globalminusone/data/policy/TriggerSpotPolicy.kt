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

fun resolveEffectiveTriggerSpots(state: GlobalMinusOneState): List<TriggerSpotConfig> {
    if (state.triggerSpots.isNotEmpty()) return state.triggerSpots.take(MAX_TRIGGER_SPOTS)
    return buildPrimaryTriggerSpots(state.triggerConfig, state.suspensionBallConfig)
}

fun materializeTriggerSpots(state: GlobalMinusOneState): List<TriggerSpotConfig> =
    if (state.triggerSpots.isNotEmpty()) state.triggerSpots.take(MAX_TRIGGER_SPOTS)
    else resolveEffectiveTriggerSpots(state)

fun spotToTriggerConfig(spot: TriggerSpotConfig, base: TriggerConfig): TriggerConfig {
    val safeEdge = if (spot.edge == TriggerPosition.BOTH) TriggerPosition.LEFT else spot.edge
    val safeWay = when (spot.triggerWay) {
        TriggerWay.NONE, TriggerWay.SUSPENSION_BALL -> TriggerWay.SLIDE
        else -> spot.triggerWay
    }
    return base.copy(
        triggerWay = safeWay,
        triggerPosition = safeEdge,
        defaultShowSide = spot.openAnchorMode,
        touchWidthPercent = spot.touchWidthPercent.coerceIn(1, 20),
        touchHeightPercent = spot.touchHeightPercent.coerceIn(5, 100),
        touchOffsetPercent = spot.touchOffsetPercent.coerceIn(0, 100),
        sidePullHorizontalOffsetDp = spot.sidePullHorizontalOffsetDp.coerceIn(-1, 160),
        touchVisible = spot.touchVisible,
        touchAlpha = spot.touchAlpha.coerceIn(0.05f, 1f),
        touchColorHex = spot.touchColorHex,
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
        radiusDp = spot.ballRadiusDp.coerceIn(12, 44),
        alpha = spot.ballAlpha.coerceIn(0.15f, 1f),
        breatheMode = spot.ballBreatheMode,
        posXPercent = spot.ballPosXPercent.coerceIn(0.02f, 0.98f),
        posYPercent = spot.ballPosYPercent.coerceIn(0.02f, 0.98f),
        snapToEdge = spot.ballAutoSnap,
        defaultShowSide = spot.openAnchorMode,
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
    currentAnchor: PanelAnchor = PanelAnchor.LEFT
): PanelAnchor = when (spot.openAnchorMode) {
    ShowSideMode.LEFT -> PanelAnchor.LEFT
    ShowSideMode.RIGHT -> PanelAnchor.RIGHT
    ShowSideMode.BOTTOM -> PanelAnchor.BOTTOM
    ShowSideMode.FOLLOW_TRIGGER -> when {
        action == GestureAction.BOTTOM_OPEN_NOS -> PanelAnchor.BOTTOM
        action == GestureAction.RIGHT_OPEN_NOS -> PanelAnchor.RIGHT
        action == GestureAction.LEFT_OPEN_NOS -> PanelAnchor.LEFT
        spot.spotType == TriggerSpotType.FLOATING_BALL ->
            if (spot.ballPosXPercent >= 0.5f) PanelAnchor.RIGHT else PanelAnchor.LEFT
        spot.edge == TriggerPosition.BOTTOM -> PanelAnchor.BOTTOM
        spot.edge == TriggerPosition.RIGHT -> PanelAnchor.RIGHT
        spot.edge == TriggerPosition.LEFT -> PanelAnchor.LEFT
        else -> currentAnchor
    }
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
        val updated = baseList.toMutableList().apply { this[idx] = nextSpot }
        return if (current.triggerSpots.isEmpty() && updated.size == 1 && isPlainPrimarySpot(nextSpot)) {
            syncSingleSpotBackIfEligible(current, updated)
        } else {
            current.copy(triggerSpots = updated)
        }
    }

    fun removeSpot(current: GlobalMinusOneState, spotId: String): GlobalMinusOneState? {
        if (current.advancedConfig.layoutLocked) return null
        val baseList = materializeTriggerSpots(current)
        if (baseList.none { it.id == spotId }) return null
        val remaining = baseList.filterNot { it.id == spotId }
        return syncSingleSpotBackIfEligible(current, remaining)
    }

    private fun isPlainPrimarySpot(spot: TriggerSpotConfig): Boolean =
        spot.bindingMode == TriggerSpotBindingMode.SHARED_MAIN &&
            spot.geometryOverride == null &&
            spot.landscapeGeometryOverride == null &&
            spot.enabled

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
        if (remaining.size != 1 || !isPlainPrimarySpot(remaining.first())) {
            return current.copy(triggerSpots = remaining)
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
