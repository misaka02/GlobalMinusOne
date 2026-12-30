package com.example.globalminusone.service.overlay

import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.isOpenPanelAction
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.resolvePanelAnchorBounds
import kotlin.math.abs

internal enum class GestureMode {
    IDLE,
    SECOND_SLIDE_PRIMING,
    CLICK_WAITING,
    FOLLOW_PANEL_DRAG,
    SWIPE_ACTION_PENDING,
    SWIPE_ACTION_TRIGGERED,
    IGNORED
}

internal enum class TriggerSwipeDirection { UP, DOWN, LEFT, RIGHT }

internal sealed interface EdgeSwipeDecision {
    data object Wait : EdgeSwipeDecision
    data class FollowPanel(val direction: TriggerSwipeDirection, val action: GestureAction) : EdgeSwipeDecision
    data class PendingAction(val direction: TriggerSwipeDirection, val action: GestureAction) : EdgeSwipeDecision
    data class TriggerAction(val direction: TriggerSwipeDirection, val action: GestureAction) : EdgeSwipeDecision
}

internal sealed interface EdgeSwipeStepEffect {
    data object None : EdgeSwipeStepEffect
    data class StartFollowPanel(val direction: TriggerSwipeDirection, val action: GestureAction) : EdgeSwipeStepEffect
    data class TriggerAction(val direction: TriggerSwipeDirection, val action: GestureAction) : EdgeSwipeStepEffect
}

internal data class EdgeSwipeStep(
    val nextMode: GestureMode,
    val pendingDirection: TriggerSwipeDirection,
    val pendingAction: GestureAction,
    val effect: EdgeSwipeStepEffect = EdgeSwipeStepEffect.None
)

internal enum class SecondSlideStrokeResult {
    ARMED,
    DISCARDED
}

internal enum class TrackedPointerAction {
    NONE,
    START,
    MOVE,
    END,
    CANCEL
}

internal data class TrackedPointerEvent(
    val action: TrackedPointerAction,
    val pointerId: Int = INVALID_POINTER_ID,
    val pointerIndex: Int = -1
) {
    companion object {
        const val INVALID_POINTER_ID = -1
    }
}

/**
 * Locks an edge-trigger gesture onto the initial DOWN pointer so secondary touches or
 * alternating multi-finger lifts never jump coordinates or velocities to another pointer.
 */
internal class EdgeTriggerPointerTracker {
    var activePointerId: Int = TrackedPointerEvent.INVALID_POINTER_ID
        private set

    fun onActionDown(pointerId: Int, pointerIndex: Int): TrackedPointerEvent {
        if (pointerIndex < 0 || pointerId == TrackedPointerEvent.INVALID_POINTER_ID) {
            activePointerId = TrackedPointerEvent.INVALID_POINTER_ID
            return TrackedPointerEvent(TrackedPointerAction.NONE)
        }
        activePointerId = pointerId
        return TrackedPointerEvent(TrackedPointerAction.START, pointerId, pointerIndex)
    }

    fun onActionPointerDown(): TrackedPointerEvent = TrackedPointerEvent(TrackedPointerAction.NONE)

    fun onActionMove(findPointerIndex: (Int) -> Int): TrackedPointerEvent {
        val id = activePointerId
        if (id == TrackedPointerEvent.INVALID_POINTER_ID) return TrackedPointerEvent(TrackedPointerAction.NONE)
        val idx = findPointerIndex(id)
        return if (idx >= 0) {
            TrackedPointerEvent(TrackedPointerAction.MOVE, id, idx)
        } else {
            TrackedPointerEvent(TrackedPointerAction.NONE)
        }
    }

    fun onActionPointerUp(upPointerId: Int, upPointerIndex: Int): TrackedPointerEvent {
        val id = activePointerId
        if (id == TrackedPointerEvent.INVALID_POINTER_ID || upPointerId != id) {
            return TrackedPointerEvent(TrackedPointerAction.NONE)
        }
        activePointerId = TrackedPointerEvent.INVALID_POINTER_ID
        return if (upPointerIndex >= 0) {
            TrackedPointerEvent(TrackedPointerAction.END, id, upPointerIndex)
        } else {
            TrackedPointerEvent(TrackedPointerAction.CANCEL)
        }
    }

    fun onActionUp(findPointerIndex: (Int) -> Int): TrackedPointerEvent {
        val id = activePointerId
        if (id == TrackedPointerEvent.INVALID_POINTER_ID) return TrackedPointerEvent(TrackedPointerAction.NONE)
        activePointerId = TrackedPointerEvent.INVALID_POINTER_ID
        val idx = findPointerIndex(id)
        return if (idx >= 0) {
            TrackedPointerEvent(TrackedPointerAction.END, id, idx)
        } else {
            TrackedPointerEvent(TrackedPointerAction.CANCEL)
        }
    }

    fun onCancel(): TrackedPointerEvent {
        val hadActive = activePointerId != TrackedPointerEvent.INVALID_POINTER_ID
        activePointerId = TrackedPointerEvent.INVALID_POINTER_ID
        return if (hadActive) TrackedPointerEvent(TrackedPointerAction.CANCEL)
        else TrackedPointerEvent(TrackedPointerAction.NONE)
    }

    fun reset() {
        activePointerId = TrackedPointerEvent.INVALID_POINTER_ID
    }
}

/**
 * Enforces a true two-swipe anti-accidental-touch gate: the first stroke only arms
 * when it swipes inward by at least the configured swipe distance, and cancels cleanly
 * on interruption or focus/package changes.
 */
internal class SecondSlideGuard {
    private var priming = false
    private var primingStartX = 0f
    private var primingStartY = 0f
    private var primingQualified = false
    private var armedAtMs = 0L
    private var armedForegroundPkg = ""
    private var armedX = 0f
    private var armedY = 0f

    val isArmed: Boolean
        get() = armedAtMs > 0L

    fun tryConsumeArmed(
        x: Float,
        y: Float,
        foregroundPkg: String,
        nowMs: Long,
        timeoutMs: Long,
        maxDriftPx: Float
    ): Boolean {
        val elapsed = nowMs - armedAtMs
        val valid = armedAtMs > 0L &&
            foregroundPkg == armedForegroundPkg &&
            elapsed in 0L..timeoutMs &&
            x.isFinite() && y.isFinite() &&
            kotlin.math.hypot(x - armedX, y - armedY) <= maxDriftPx
        clearArmed()
        return valid
    }

    fun beginPriming(x: Float, y: Float) {
        priming = true
        primingStartX = x
        primingStartY = y
        primingQualified = false
    }

    /** Returns true at the exact moment this first stroke qualifies as an inward swipe. */
    fun updatePriming(
        x: Float,
        y: Float,
        position: TriggerPosition,
        minDistanceDp: Int,
        density: Float
    ): Boolean {
        if (!priming || primingQualified) return false
        val qualified = isQualifiedInwardSwipe(position, x - primingStartX, y - primingStartY, minDistanceDp, density)
        if (qualified) primingQualified = true
        return qualified
    }

    fun finishPriming(
        x: Float,
        y: Float,
        foregroundPkg: String,
        position: TriggerPosition,
        minDistanceDp: Int,
        density: Float,
        nowMs: Long
    ): SecondSlideStrokeResult {
        val qualified = priming && (primingQualified ||
            isQualifiedInwardSwipe(position, x - primingStartX, y - primingStartY, minDistanceDp, density))
        val anchorX = primingStartX
        val anchorY = primingStartY
        priming = false
        primingQualified = false
        if (!qualified || !anchorX.isFinite() || !anchorY.isFinite()) {
            clearArmed()
            return SecondSlideStrokeResult.DISCARDED
        }
        armedAtMs = nowMs
        armedForegroundPkg = foregroundPkg
        armedX = anchorX
        armedY = anchorY
        return SecondSlideStrokeResult.ARMED
    }

    fun cancel() {
        priming = false
        primingQualified = false
        clearArmed()
    }

    fun clearArmed() {
        armedAtMs = 0L
        armedForegroundPkg = ""
    }

    companion object {
        internal fun isQualifiedInwardSwipe(
            position: TriggerPosition,
            dx: Float,
            dy: Float,
            minimumDistanceDp: Int,
            density: Float
        ): Boolean {
            if (!dx.isFinite() || !dy.isFinite()) return false
            val absDx = abs(dx)
            val absDy = abs(dy)
            val vertical = position == TriggerPosition.TOP || position == TriggerPosition.BOTTOM
            val axisOk = if (vertical) absDy >= absDx else absDx >= absDy
            if (!axisOk) return false
            val inwardDist = when (position) {
                TriggerPosition.LEFT -> dx
                TriggerPosition.RIGHT -> -dx
                TriggerPosition.TOP -> dy
                TriggerPosition.BOTTOM -> -dy
                TriggerPosition.BOTH -> absDx
            }
            return inwardDist > 0f && TriggerGesturePolicy.reachesSwipeDistance(inwardDist, minimumDistanceDp, density)
        }
    }
}

/** Action distance is a user preference; touch slop remains the independent tap/move boundary. */
internal object TriggerGesturePolicy {
    const val FLING_VELOCITY_PROGRESS_PER_SEC = 1.15f
    const val HIGH_PROGRESS_CLOSE_FLING_THRESHOLD = 2.4f
    const val HIGH_PROGRESS_GUARD = 0.70f

    /** The configured opening gesture determines the input axis, independently of panel placement. */
    fun inwardDirection(position: TriggerPosition): TriggerSwipeDirection = when (position) {
        TriggerPosition.RIGHT -> TriggerSwipeDirection.LEFT
        TriggerPosition.TOP -> TriggerSwipeDirection.DOWN
        TriggerPosition.BOTTOM -> TriggerSwipeDirection.UP
        TriggerPosition.LEFT, TriggerPosition.BOTH -> TriggerSwipeDirection.RIGHT
    }

    fun computeDragFollowProgress(
        position: TriggerPosition,
        dx: Float,
        dy: Float,
        followExtentPx: Float
    ): Float {
        if (!followExtentPx.isFinite() || followExtentPx <= 0f) return 0f
        return (projectedDistance(inwardDirection(position), dx, dy) / followExtentPx).coerceIn(0f, 1f)
    }

    fun shouldCommitDragOpen(
        position: TriggerPosition,
        progress: Float,
        vx: Float,
        vy: Float,
        velocityThresholdPxPerSec: Float
    ): Boolean {
        if (!progress.isFinite()) return false
        val inwardVel = projectedDistance(inwardDirection(position), vx, vy)
        if (inwardVel >= velocityThresholdPxPerSec) return true
        if (inwardVel <= -velocityThresholdPxPerSec) return false
        return progress >= 0.42f
    }

    fun projectedDistance(direction: TriggerSwipeDirection, dx: Float, dy: Float): Float {
        if (!dx.isFinite() || !dy.isFinite()) return 0f
        return when (direction) {
            TriggerSwipeDirection.UP -> -dy
            TriggerSwipeDirection.DOWN -> dy
            TriggerSwipeDirection.LEFT -> -dx
            TriggerSwipeDirection.RIGHT -> dx
        }
    }

    fun followExtent(
        direction: TriggerSwipeDirection,
        panelWidth: Float,
        screenHeight: Float,
        panelHeight: Float = screenHeight * .7f
    ): Float = when (direction) {
        TriggerSwipeDirection.LEFT, TriggerSwipeDirection.RIGHT -> panelWidth
        TriggerSwipeDirection.UP, TriggerSwipeDirection.DOWN -> panelHeight
    }.takeIf { it.isFinite() && it > 0f } ?: 1f

    fun followProgress(
        direction: TriggerSwipeDirection,
        dx: Float,
        dy: Float,
        panelWidth: Float,
        screenHeight: Float,
        panelHeight: Float = screenHeight * .7f
    ): Float = (projectedDistance(direction, dx, dy) / followExtent(direction, panelWidth, screenHeight, panelHeight)).coerceIn(0f, 1f)

    fun followProgressFromOffset(
        direction: TriggerSwipeDirection,
        dx: Float,
        dy: Float,
        startProjectedPx: Float,
        panelWidth: Float,
        screenHeight: Float,
        panelHeight: Float = screenHeight * .7f
    ): Float {
        if (!startProjectedPx.isFinite()) return 0f
        val delta = (projectedDistance(direction, dx, dy) - startProjectedPx.coerceAtLeast(0f)).coerceAtLeast(0f)
        return (delta / followExtent(direction, panelWidth, screenHeight, panelHeight)).coerceIn(0f, 1f)
    }

    fun velocityToProgressPerSec(
        direction: TriggerSwipeDirection,
        vxPxPerSec: Float,
        vyPxPerSec: Float,
        panelWidth: Float,
        screenHeight: Float,
        panelHeight: Float = screenHeight * .7f
    ): Float {
        if (!vxPxPerSec.isFinite() || !vyPxPerSec.isFinite()) return 0f
        return (projectedDistance(direction, vxPxPerSec, vyPxPerSec) / followExtent(direction, panelWidth, screenHeight, panelHeight))
            .coerceIn(-24f, 24f)
    }

    fun shouldSettleOpen(
        progress: Float,
        velocityProgressPerSec: Float,
        inwardDistancePx: Float,
        minimumDistanceDp: Int,
        density: Float
    ): Boolean {
        if (!progress.isFinite() || !velocityProgressPerSec.isFinite()) {
            return reachesSwipeDistance(inwardDistancePx, minimumDistanceDp, density)
        }
        if (velocityProgressPerSec >= FLING_VELOCITY_PROGRESS_PER_SEC) return true
        // When the panel is already >=70% open, require a strong deliberate close flick so
        // 120Hz/240Hz thumb-lift micro-rebound cannot slam an almost-open panel shut.
        val closeThreshold = if (progress >= HIGH_PROGRESS_GUARD) {
            HIGH_PROGRESS_CLOSE_FLING_THRESHOLD
        } else {
            FLING_VELOCITY_PROGRESS_PER_SEC
        }
        if (velocityProgressPerSec <= -closeThreshold) return false
        return progress >= 0.42f
    }

    /** Caps initial follow-drag offset deduction to one touchSlop so 40-67 deg diagonal entries follow smoothly. */
    fun resolveInitialDragStartProjectedPx(projectedPx: Float, touchSlopPx: Float): Float {
        val safeProjected = projectedPx.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safeSlop = touchSlopPx.takeIf { it.isFinite() && it >= 0f } ?: return safeProjected
        return minOf(safeProjected, safeSlop)
    }

    /**
     * Re-evaluates a pending swipe action during MOVE so curving strongly inward cancels the
     * pending non-panel action and transitions into smooth panel follow-drag, while completing
     * the projected travel along [pendingDirection] fires the action ([EdgeSwipeDecision.TriggerAction]).
     */
    fun resolvePendingSwipeActionUpdate(
        position: TriggerPosition,
        config: com.example.globalminusone.data.TriggerConfig,
        pendingDirection: TriggerSwipeDirection,
        pendingAction: GestureAction,
        dx: Float,
        dy: Float,
        touchSlopPx: Float,
        density: Float
    ): EdgeSwipeDecision {
        if (!dx.isFinite() || !dy.isFinite()) return EdgeSwipeDecision.Wait
        val safeSlop = touchSlopPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val inwardDir = inwardDirection(position)
        val inwardAction = actionForDirection(config, inwardDir)
        if (inwardDir != pendingDirection && inwardAction.isOpenPanelAction()) {
            val inwardPx = projectedDistance(inwardDir, dx, dy)
            val pendingPx = projectedDistance(pendingDirection, dx, dy).coerceAtLeast(0f)
            if (inwardPx > safeSlop && inwardPx >= pendingPx * 0.85f) {
                return EdgeSwipeDecision.FollowPanel(inwardDir, inwardAction)
            }
        }
        val projectedPending = projectedDistance(pendingDirection, dx, dy)
        return if (reachesSwipeDistance(projectedPending, config.minimumSwipeDistanceDp, density)) {
            EdgeSwipeDecision.TriggerAction(pendingDirection, pendingAction)
        } else {
            EdgeSwipeDecision.Wait
        }
    }

    /**
     * Single-source-of-truth MOVE transition for `CLICK_WAITING` and `SWIPE_ACTION_PENDING`.
     * Entering `SWIPE_ACTION_PENDING` happens as soon as a non-outward non-panel swipe crosses
     * touchSlop, allowing subsequent MOVE frames to curve inward and cancel into follow-drag,
     * while single-frame fast swipes that already reach `minimumSwipeDistanceDp` still fire immediately.
     */
    fun stepEdgeSwipeMove(
        currentMode: GestureMode,
        pendingDirection: TriggerSwipeDirection,
        pendingAction: GestureAction,
        position: TriggerPosition,
        config: com.example.globalminusone.data.TriggerConfig,
        dx: Float,
        dy: Float,
        touchSlopPx: Float,
        density: Float
    ): EdgeSwipeStep {
        return when (currentMode) {
            GestureMode.CLICK_WAITING -> {
                when (val decision = resolveEdgeSwipeDecision(position, config, dx, dy, touchSlopPx, density)) {
                    is EdgeSwipeDecision.FollowPanel -> EdgeSwipeStep(
                        nextMode = GestureMode.FOLLOW_PANEL_DRAG,
                        pendingDirection = pendingDirection,
                        pendingAction = GestureAction.NONE,
                        effect = EdgeSwipeStepEffect.StartFollowPanel(decision.direction, decision.action)
                    )
                    is EdgeSwipeDecision.PendingAction -> stepPendingSwipeAction(
                        position = position,
                        config = config,
                        pendingDirection = decision.direction,
                        pendingAction = decision.action,
                        dx = dx,
                        dy = dy,
                        touchSlopPx = touchSlopPx,
                        density = density
                    )
                    is EdgeSwipeDecision.TriggerAction -> EdgeSwipeStep(
                        nextMode = GestureMode.SWIPE_ACTION_TRIGGERED,
                        pendingDirection = decision.direction,
                        pendingAction = GestureAction.NONE,
                        effect = EdgeSwipeStepEffect.TriggerAction(decision.direction, decision.action)
                    )
                    EdgeSwipeDecision.Wait -> EdgeSwipeStep(
                        nextMode = GestureMode.CLICK_WAITING,
                        pendingDirection = pendingDirection,
                        pendingAction = GestureAction.NONE
                    )
                }
            }
            GestureMode.SWIPE_ACTION_PENDING -> stepPendingSwipeAction(
                position = position,
                config = config,
                pendingDirection = pendingDirection,
                pendingAction = pendingAction,
                dx = dx,
                dy = dy,
                touchSlopPx = touchSlopPx,
                density = density
            )
            else -> EdgeSwipeStep(currentMode, pendingDirection, pendingAction)
        }
    }

    private fun stepPendingSwipeAction(
        position: TriggerPosition,
        config: com.example.globalminusone.data.TriggerConfig,
        pendingDirection: TriggerSwipeDirection,
        pendingAction: GestureAction,
        dx: Float,
        dy: Float,
        touchSlopPx: Float,
        density: Float
    ): EdgeSwipeStep {
        return when (
            val update = resolvePendingSwipeActionUpdate(
                position = position,
                config = config,
                pendingDirection = pendingDirection,
                pendingAction = pendingAction,
                dx = dx,
                dy = dy,
                touchSlopPx = touchSlopPx,
                density = density
            )
        ) {
            is EdgeSwipeDecision.FollowPanel -> EdgeSwipeStep(
                nextMode = GestureMode.FOLLOW_PANEL_DRAG,
                pendingDirection = pendingDirection,
                pendingAction = GestureAction.NONE,
                effect = EdgeSwipeStepEffect.StartFollowPanel(update.direction, update.action)
            )
            is EdgeSwipeDecision.TriggerAction -> EdgeSwipeStep(
                nextMode = GestureMode.SWIPE_ACTION_TRIGGERED,
                pendingDirection = update.direction,
                pendingAction = GestureAction.NONE,
                effect = EdgeSwipeStepEffect.TriggerAction(update.direction, update.action)
            )
            is EdgeSwipeDecision.PendingAction,
            EdgeSwipeDecision.Wait -> EdgeSwipeStep(
                nextMode = GestureMode.SWIPE_ACTION_PENDING,
                pendingDirection = pendingDirection,
                pendingAction = pendingAction
            )
        }
    }

    fun reachesSwipeDistance(distancePx: Float, minimumDistanceDp: Int, density: Float): Boolean {
        if (!distancePx.isFinite() || !density.isFinite() || density <= 0f) return false
        return distancePx >= minimumDistanceDp.coerceIn(16, 160) * density
    }

    fun isTap(hasMoved: Boolean, distancePx: Float, touchSlopPx: Float): Boolean =
        !hasMoved && distancePx.isFinite() && touchSlopPx.isFinite() && touchSlopPx >= 0f && distancePx < touchSlopPx

    fun shouldTriggerEdgeLongPress(
        attached: Boolean,
        isTouched: Boolean,
        hasMoved: Boolean,
        gestureMode: GestureMode,
        triggerWay: TriggerWay,
        action: GestureAction
    ): Boolean = attached &&
        isTouched &&
        !hasMoved &&
        gestureMode == GestureMode.CLICK_WAITING &&
        triggerWay != TriggerWay.SIDE_PULLDOWN &&
        action != GestureAction.NONE

    fun shouldCancelGestureDetectorOnActionUp(
        gestureMode: GestureMode,
        handledDirectSingleTap: Boolean
    ): Boolean = handledDirectSingleTap || gestureMode != GestureMode.CLICK_WAITING

    /**
     * Resolves an edge-bar drag from `CLICK_WAITING` without prematurely locking into `IGNORED`:
     * - If the dominant axis has a configured action, uses it (while preventing accidental outward
     *   jitter on LEFT/RIGHT bars from immediately launching a follow-drag).
     * - If the dominant axis is unbound (`NONE`, e.g. vertical unbound on a side bar), falls back
     *   to the bar's inward panel-open direction whenever the inward component crosses touchSlop
     *   within a comfortable diagonal arc (`inward >= perp * 0.42f`).
     */
    fun resolveEdgeSwipeDecision(
        position: TriggerPosition,
        config: com.example.globalminusone.data.TriggerConfig,
        dx: Float,
        dy: Float,
        touchSlopPx: Float,
        density: Float
    ): EdgeSwipeDecision {
        if (!dx.isFinite() || !dy.isFinite()) return EdgeSwipeDecision.Wait
        val safeSlop = touchSlopPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val distance = kotlin.math.hypot(dx, dy)
        if (distance <= safeSlop) return EdgeSwipeDecision.Wait
        val primaryDir = resolvePrimarySwipeDirection(dx, dy, position)
        val primaryAction = actionForDirection(config, primaryDir)
        if (primaryAction != GestureAction.NONE) {
            return resolveBoundPrimaryDecision(position, config, primaryDir, primaryAction, dx, dy, density)
        }
        return resolveDiagonalInwardFallback(position, config, dx, dy, safeSlop)
    }

    internal fun resolvePrimarySwipeDirection(
        dx: Float,
        dy: Float,
        position: TriggerPosition? = null
    ): TriggerSwipeDirection {
        val absDx = abs(dx)
        val absDy = abs(dy)
        val verticalDominates = if (position == TriggerPosition.TOP || position == TriggerPosition.BOTTOM) {
            absDy >= absDx
        } else {
            absDy > absDx * 1.2f
        }
        return when {
            dy < 0f && verticalDominates -> TriggerSwipeDirection.UP
            dy > 0f && verticalDominates -> TriggerSwipeDirection.DOWN
            dx < 0f -> TriggerSwipeDirection.LEFT
            else -> TriggerSwipeDirection.RIGHT
        }
    }

    private fun resolveBoundPrimaryDecision(
        position: TriggerPosition,
        config: com.example.globalminusone.data.TriggerConfig,
        dir: TriggerSwipeDirection,
        action: GestureAction,
        dx: Float,
        dy: Float,
        density: Float
    ): EdgeSwipeDecision {
        val outward = (position == TriggerPosition.LEFT && dir == TriggerSwipeDirection.LEFT) ||
            (position == TriggerPosition.RIGHT && dir == TriggerSwipeDirection.RIGHT) ||
            (position == TriggerPosition.TOP && dir == TriggerSwipeDirection.UP) ||
            (position == TriggerPosition.BOTTOM && dir == TriggerSwipeDirection.DOWN)
        if (action.isOpenPanelAction() && !outward) {
            return EdgeSwipeDecision.FollowPanel(dir, action)
        }
        if (!outward && !action.isOpenPanelAction()) {
            return EdgeSwipeDecision.PendingAction(dir, action)
        }
        val projected = projectedDistance(dir, dx, dy)
        return if (reachesSwipeDistance(projected, config.minimumSwipeDistanceDp, density)) {
            EdgeSwipeDecision.PendingAction(dir, action)
        } else {
            EdgeSwipeDecision.Wait
        }
    }

    private fun resolveDiagonalInwardFallback(
        position: TriggerPosition,
        config: com.example.globalminusone.data.TriggerConfig,
        dx: Float,
        dy: Float,
        safeSlop: Float
    ): EdgeSwipeDecision {
        val inwardDir = inwardDirection(position)
        val inwardAction = actionForDirection(config, inwardDir)
        if (!inwardAction.isOpenPanelAction()) return EdgeSwipeDecision.Wait
        val inwardPx = projectedDistance(inwardDir, dx, dy)
        val perpPx = if (inwardDir == TriggerSwipeDirection.LEFT || inwardDir == TriggerSwipeDirection.RIGHT) {
            abs(dy)
        } else {
            abs(dx)
        }
        return if (inwardPx >= safeSlop * 0.5f && inwardPx >= perpPx * 0.42f) {
            EdgeSwipeDecision.FollowPanel(inwardDir, inwardAction)
        } else {
            EdgeSwipeDecision.Wait
        }
    }

    private fun actionForDirection(
        config: com.example.globalminusone.data.TriggerConfig,
        dir: TriggerSwipeDirection
    ): GestureAction = when (dir) {
        TriggerSwipeDirection.UP -> config.swipeUpAction
        TriggerSwipeDirection.DOWN -> config.swipeDownAction
        TriggerSwipeDirection.LEFT -> config.swipeLeftAction
        TriggerSwipeDirection.RIGHT -> config.swipeRightAction
    }

    fun resolveFollowDimensions(host: EdgeTriggerHost): Pair<Float, Float> =
        host.resolveFollowPanelDimensions()

    fun settleFollowDrag(
        host: EdgeTriggerHost,
        followDirection: TriggerSwipeDirection,
        dragStartProjectedPx: Float,
        dx: Float,
        dy: Float,
        vx: Float,
        vy: Float,
        density: Float
    ) {
        val (panelWidth, panelHeight) = resolveFollowDimensions(host)
        val screenHeight = host.getScreenSize().second.toFloat()
        val inwardDistance = projectedDistance(followDirection, dx, dy)
        val progress = followProgressFromOffset(
            followDirection, dx, dy, dragStartProjectedPx, panelWidth, screenHeight, panelHeight
        )
        val vProg = velocityToProgressPerSec(followDirection, vx, vy, panelWidth, screenHeight, panelHeight)
        val minDp = host.triggerConfig.minimumSwipeDistanceDp
        if (shouldSettleOpen(progress, vProg, inwardDistance, minDp, density)) {
            host.animateOpenPanelAnchor(host.activeAnchor, vProg)
        } else {
            host.animateClosePanel(vProg)
        }
    }
}

internal fun resolveAnchorDimensionsPx(
    screenWidth: Int,
    screenHeight: Int,
    theme: com.example.globalminusone.data.ThemeConfig,
    anchor: PanelAnchor,
    density: Float,
    smallestWidthDp: Float,
    isLargeScreen: Boolean
): Pair<Float, Float> {
    val bounds = resolvePanelAnchorBounds(
        PanelGeometryInput(
            screenWidth = screenWidth.toFloat(),
            screenHeight = screenHeight.toFloat(),
            theme = theme,
            anchor = anchor,
            density = density,
            smallestWidthDp = smallestWidthDp,
            isLandscape = screenWidth > screenHeight && screenWidth > 0,
            isLargeScreen = isLargeScreen
        )
    )
    return bounds.width to bounds.height
}
