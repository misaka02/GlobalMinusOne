package com.example.globalminusone.ui.panel.gesture

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.isSliderBarType
import com.example.globalminusone.data.policy.resolveComponentVertical
import kotlin.math.abs
import kotlin.math.hypot

internal enum class PanelGestureAxis { Horizontal, Vertical, Both }

/**
 * Single source of truth for 2D dominant-axis swipe classification across pager, nested
 * scroll arbitration, and ancestor scroll interruption.
 * Uses Euclidean travel distance against [touchSlopPx]; exact 45-degree diagonals resolve
 * consistently to [PanelGestureAxis.Vertical] so vertical and horizontal recognizers never
 * reach contradictory verdicts on the same pointer stream.
 */
internal fun classifySwipeAxis(dx: Float, dy: Float, touchSlopPx: Float): PanelGestureAxis? {
    if (!dx.isFinite() || !dy.isFinite() || !touchSlopPx.isFinite()) return null
    val safeSlop = touchSlopPx.coerceAtLeast(0f).toDouble()
    val absX = abs(dx.toDouble())
    val absY = abs(dy.toDouble())
    if (hypot(absX, absY) <= safeSlop) return null
    return if (absX > absY) PanelGestureAxis.Horizontal else PanelGestureAxis.Vertical
}

internal fun panelScrollAxisForComponent(
    item: ComponentItem,
    widthDp: Float = 0f,
    heightDp: Float = 0f
): PanelGestureAxis = if (isSliderBarType(item.type)) {
    val safeW = widthDp.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeH = heightDp.takeIf { it.isFinite() && it >= 0f } ?: 0f
    if (resolveComponentVertical(item, safeW, safeH)) PanelGestureAxis.Vertical else PanelGestureAxis.Horizontal
} else {
    PanelGestureAxis.Both
}

private fun Rect.isFiniteRect(): Boolean =
    left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()

/**
 * Coordinates exclusive controls (card edit drag/resize, active slider scrub, bottom drawer
 * dismiss, floating embedded viewports) and background long-press hold claims.
 * Normal scrolling is handled natively by Compose NestedScroll without global locks.
 */
internal class PanelGestureOwnership {
    private val cardBounds = mutableMapOf<Any, Rect>()
    private val cardCoordinates = mutableMapOf<Any, LayoutCoordinates>()

    fun recordCard(owner: Any, bounds: Rect) {
        if (bounds.isFiniteRect()) cardBounds[owner] = bounds else cardBounds.remove(owner)
    }

    fun recordCardCoordinates(owner: Any, coords: LayoutCoordinates) {
        cardCoordinates[owner] = coords
    }

    fun removeCard(owner: Any) {
        cardBounds.remove(owner)
        cardCoordinates.remove(owner)
    }

    fun hitsCard(point: Offset): Boolean {
        if (!point.x.isFinite() || !point.y.isFinite()) return false
        return cardBounds.values.any { it.contains(point) } ||
            cardCoordinates.values.any { it.isAttached && it.boundsInRoot().contains(point) }
    }

    private data class Claim(val axis: PanelGestureAxis, val blocksDescendants: Boolean)

    private val owners = mutableMapOf<Any, Claim>()
    private var activeFlag = false
    private var horizontalActiveFlag = false
    private var verticalActiveFlag = false
    private var exclusiveHorizontalActiveFlag = false
    private var exclusiveVerticalActiveFlag = false

    val active: Boolean get() = activeFlag
    val horizontalActive: Boolean get() = horizontalActiveFlag
    val verticalActive: Boolean get() = verticalActiveFlag

    // Plain booleans (never mutableStateOf) so transient touch claims never force
    // full-page recomposition or tear down mounted ScrollableNodes mid-fling.
    val exclusiveHorizontalActive: Boolean get() = exclusiveHorizontalActiveFlag
    val exclusiveVerticalActive: Boolean get() = exclusiveVerticalActiveFlag

    val descendantVerticalBlocked: Boolean get() = exclusiveVerticalActiveFlag

    private fun recomputeFlags() {
        var any = false
        var horiz = false
        var vert = false
        var exclHoriz = false
        var exclVert = false
        for (claim in owners.values) {
            any = true
            val isHoriz = claim.axis != PanelGestureAxis.Vertical
            val isVert = claim.axis != PanelGestureAxis.Horizontal
            if (isHoriz) {
                horiz = true
                if (claim.blocksDescendants) exclHoriz = true
            }
            if (isVert) {
                vert = true
                if (claim.blocksDescendants) exclVert = true
            }
        }
        activeFlag = any
        horizontalActiveFlag = horiz
        verticalActiveFlag = vert
        exclusiveHorizontalActiveFlag = exclHoriz
        exclusiveVerticalActiveFlag = exclVert
    }

    private var holdEpoch = Long.MIN_VALUE
    private var holdOwner: Any? = null

    private fun isStaleUnconfirmedHold(epoch: Long, owner: Any): Boolean {
        val currentHold = holdOwner ?: return false
        if (currentHold === owner || currentHold in owners || holdEpoch == Long.MIN_VALUE) return false
        val elapsed = epoch - holdEpoch
        return elapsed < 0L || elapsed >= STALE_HOLD_TIMEOUT_MS
    }

    // Main pass visits the deepest child first. A background observer cannot claim its hold,
    // and an active hold cannot be stolen across overlapping epochs before it is released.
    // If an unconfirmed hold leaked after a missed ACTION_CANCEL, self-heal once stale.
    fun claimHold(epoch: Long, owner: Any, enabled: Boolean = true): Boolean {
        if (!enabled) return false
        if (isStaleUnconfirmedHold(epoch, owner)) {
            holdOwner = null
            holdEpoch = Long.MIN_VALUE
        }
        if (holdEpoch != epoch && holdOwner == null) {
            holdEpoch = epoch
            holdOwner = owner
        }
        return holdOwner === owner
    }

    // Ordinary card editing must yield to a control already handling this touch.
    fun claimEditHold(epoch: Long, owner: Any, enabled: Boolean = true): Boolean =
        !active && claimHold(epoch, owner, enabled)

    fun releaseHold(owner: Any) {
        if (holdOwner === owner) {
            holdOwner = null
            holdEpoch = Long.MIN_VALUE
        }
    }

    fun acquire(owner: Any, axis: PanelGestureAxis = PanelGestureAxis.Both, blocksDescendants: Boolean = true) {
        val claim = Claim(axis, blocksDescendants)
        if (owners[owner] != claim) {
            owners[owner] = claim
            recomputeFlags()
        }
    }

    fun release(owner: Any) {
        if (owners.remove(owner) != null) {
            recomputeFlags()
        }
        // If an exclusive owner releases without calling releaseAll, do not leave its hold stranded.
        if (holdOwner === owner) {
            holdOwner = null
            holdEpoch = Long.MIN_VALUE
        }
    }

    fun releaseAll(owner: Any) {
        release(owner)
        releaseHold(owner)
    }

    /** Clears transient touch/hold claims when the overlay closes or detaches abnormally. */
    fun resetTransientClaims() {
        if (owners.isNotEmpty()) {
            owners.clear()
            recomputeFlags()
        }
        holdOwner = null
        holdEpoch = Long.MIN_VALUE
        cardCoordinates.entries.removeAll { !it.value.isAttached }
    }

    internal companion object {
        const val STALE_HOLD_TIMEOUT_MS = 2_500L
    }
}

/**
 * Pure 2D dominant-axis lock built on [classifySwipeAxis].
 */
internal class PanelSwipeAxisLock(touchSlopPx: Float) {
    private val slop = touchSlopPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    private var accX = 0.0
    private var accY = 0.0
    var lockedAxis: PanelGestureAxis? = null
        private set

    fun reset() {
        accX = 0.0
        accY = 0.0
        lockedAxis = null
    }

    fun observe(dx: Float, dy: Float): PanelGestureAxis? {
        if (lockedAxis != null) return lockedAxis
        if (!dx.isFinite() || !dy.isFinite()) return null
        val maxFinite = Float.MAX_VALUE.toDouble()
        accX = (accX + dx.toDouble()).coerceIn(-maxFinite, maxFinite)
        accY = (accY + dy.toDouble()).coerceIn(-maxFinite, maxFinite)
        lockedAxis = classifySwipeAxis(accX.toFloat(), accY.toFloat(), slop)
        return lockedAxis
    }
}

/**
 * Pure per-gesture scroll arbitration state machine for [ownPanelScrollGestures].
 * Uses [classifySwipeAxis] as single truth source, resets accumulated offsets on multi-touch
 * or lift so second-finger liftoffs cannot replay stale travel, and keeps a locked vertical
 * claim stable across 120Hz single-frame micro-jitter.
 */
internal class ScrollGestureArbitrationTracker(touchSlopPx: Float) {
    private val slop = touchSlopPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    private var accumulatedX = 0.0
    private var accumulatedY = 0.0
    private var activeAxis: PanelGestureAxis? = null
    private var verticalAxisLocked = false

    private fun resetAccumulation() {
        accumulatedX = 0.0
        accumulatedY = 0.0
        activeAxis = null
        verticalAxisLocked = false
    }

    private fun resolveVerticalDirectionDelta(dy: Float, clampedY: Float): Float = when {
        activeAxis == PanelGestureAxis.Vertical && abs(dy) < 2f && clampedY != 0f -> clampedY
        dy != 0f -> dy
        else -> clampedY
    }

    fun observe(
        dx: Float,
        dy: Float,
        pressed: Boolean,
        consumed: Boolean,
        pointerCount: Int = 1,
        canScrollVertically: ((Float) -> Boolean)? = null
    ): PanelGestureAxis? {
        if (!pressed || pointerCount != 1 || !dx.isFinite() || !dy.isFinite()) {
            resetAccumulation()
            return null
        }
        val maxFinite = Float.MAX_VALUE.toDouble()
        accumulatedX = (accumulatedX + dx.toDouble()).coerceIn(-maxFinite, maxFinite)
        accumulatedY = (accumulatedY + dy.toDouble()).coerceIn(-maxFinite, maxFinite)
        val clampedX = accumulatedX.toFloat()
        val clampedY = accumulatedY.toFloat()
        if (canScrollVertically != null) {
            val directionDy = resolveVerticalDirectionDelta(dy, clampedY)
            if (!verticalAxisLocked && classifySwipeAxis(clampedX, clampedY, slop) == PanelGestureAxis.Vertical) {
                verticalAxisLocked = true
            }
            val owns = verticalAxisLocked && canScrollVertically(directionDy)
            activeAxis = if (owns) PanelGestureAxis.Vertical else null
            return activeAxis
        }
        if (consumed && (dx != 0f || dy != 0f)) {
            classifySwipeAxis(clampedX, clampedY, 0f)?.let { activeAxis = it }
        }
        return activeAxis
    }
}

internal val LocalPanelGestureOwnership = staticCompositionLocalOf { PanelGestureOwnership() }
internal val LocalAddAboveComponent = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** A drag on the scrim must never become a close, including an out-and-back drag or an UP-only jump. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.strictPanelBackgroundTap(onTap: () -> Unit): Modifier {
    val action by rememberUpdatedState(onTap)
    val view = LocalView.current
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { coordinates[0] = it }
        .semantics { onClick { action(); true } }
        .pointerInput(view) {
            val screen = IntArray(2)
            val window = IntArray(2)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Main)
                view.getLocationOnScreen(screen)
                view.getLocationInWindow(window)
                val windowToScreen = Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
                fun screenPoint(position: Offset): Offset {
                    val local = coordinates[0]?.takeIf { it.isAttached }?.localToWindow(position) ?: position
                    return local + windowToScreen
                }
                val origin = screenPoint(down.position)
                val policy = BackgroundTapPolicy(
                    origin.x, origin.y, down.uptimeMillis,
                    viewConfiguration.touchSlop, viewConfiguration.longPressTimeoutMillis
                )
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val point = event.changes.firstOrNull { it.id == down.id } ?: break
                        fun observe(position: Offset, uptimeMillis: Long) {
                            val stable = screenPoint(position)
                            policy.observe(
                                stable.x, stable.y, uptimeMillis, event.changes.size,
                                consumed = point.isConsumed,
                                inBounds = position.x >= 0f && position.y >= 0f &&
                                    position.x < size.width && position.y < size.height
                            )
                        }
                        // Android can batch MOVE samples; an out-and-back path within
                        // one delivered event must not disappear into its final position.
                        point.historical.forEach { observe(it.position, it.uptimeMillis) }
                        observe(point.position, point.uptimeMillis)
                        if (!point.pressed) {
                            if (event.type == PointerEventType.Release && !policy.cancelled) {
                                point.consume()
                                action()
                            }
                            break
                        }
                        if (policy.cancelled) break
                    }
                } finally {
                    policy.cancel()
                }
            }
        }
}

@Composable
internal fun Modifier.panelCardBounds(id: String): Modifier {
    val ownership = LocalPanelGestureOwnership.current
    val token = remember(id) { Any() }
    DisposableEffect(ownership, token) { onDispose { ownership.removeCard(token) } }
    return onGloballyPositioned { ownership.recordCardCoordinates(token, it) }
}

private val scrollOwners = setOf(
    // Drawers and containers register their actual ScrollState at their viewport.
    ComponentType.RECENT_APPS_CARD,
    ComponentType.NOTE_CARD, ComponentType.CLIPBOARD_CARD, ComponentType.APP_WIDGET
)

internal fun ComponentType.ownsPanelScrolling(): Boolean = this in scrollOwners

@Composable
internal fun Modifier.ownPanelScrollGestures(
    enabled: Boolean,
    lockFromDown: Boolean = false,
    canScrollVertically: ((Float) -> Boolean)? = null,
    axis: PanelGestureAxis = PanelGestureAxis.Both
): Modifier {
    val ownership = LocalPanelGestureOwnership.current
    val owner = remember { Any() }
    val canScroll by rememberUpdatedState(canScrollVertically)
    DisposableEffect(ownership, owner, enabled) { onDispose { ownership.release(owner) } }
    // Keep the node's enabled transition explicit. A keyed restart cancels
    // the old detector and releases its claim even when Compose reuses nodes.
    return pointerInput(ownership, owner, enabled, lockFromDown, axis) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (lockFromDown) ownership.acquire(owner, axis)
            val tracker = ScrollGestureArbitrationTracker(viewConfiguration.touchSlop)
            try {
                do {
                    // Main visits children before this wrapper and outer page scrollables
                    // afterwards, so only child consumption can establish a fallback claim.
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (!lockFromDown) {
                        val point = event.changes.firstOrNull { it.id == down.id }
                        if (point == null) {
                            ownership.release(owner)
                        } else {
                            val delta = point.position - point.previousPosition
                            val claimedAxis = tracker.observe(
                                dx = delta.x,
                                dy = delta.y,
                                pressed = point.pressed,
                                consumed = point.isConsumed,
                                pointerCount = event.changes.count { it.pressed },
                                canScrollVertically = canScroll
                            )
                            if (claimedAxis != null) ownership.acquire(owner, claimedAxis, blocksDescendants = false)
                            else ownership.release(owner)
                        }
                    }
                } while (event.changes.any { it.pressed })
            } finally {
                ownership.release(owner)
            }
        }
    }
}

internal fun ownsVerticalScroll(dx: Float, dy: Float, slop: Float, canScroll: Boolean): Boolean =
    canScroll && classifySwipeAxis(dx, dy, slop) == PanelGestureAxis.Vertical
