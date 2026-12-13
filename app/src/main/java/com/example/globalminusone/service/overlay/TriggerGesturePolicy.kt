package com.example.globalminusone.service.overlay

import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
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

internal enum class SecondSlideStrokeResult {
    ARMED,
    DISCARDED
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
        if (velocityProgressPerSec <= -FLING_VELOCITY_PROGRESS_PER_SEC) return false
        return progress >= 0.42f || reachesSwipeDistance(inwardDistancePx, minimumDistanceDp, density)
    }

    fun reachesSwipeDistance(distancePx: Float, minimumDistanceDp: Int, density: Float): Boolean =
        distancePx >= minimumDistanceDp.coerceIn(16, 160) * density

    fun isTap(hasMoved: Boolean, distancePx: Float, touchSlopPx: Float): Boolean =
        !hasMoved && distancePx < touchSlopPx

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

@Suppress("LongParameterList")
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
