package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.container.StableDragMotion
import com.example.globalminusone.ui.panel.gesture.StationaryHoldPolicy
import com.example.globalminusone.ui.panel.gesture.isSuccessfulDragRelease

/** Observe consumed scrolling too, using both positions from the same layout event. */
internal fun PointerInputChange.movementForHold(): Offset = position - previousPosition

/** Observe child taps, but a hold must remain stationary even when a child consumes scrolling.
 * Set [requireIdleOwnership] to false when an interactive card (e.g. a slider) acquires axis lock on DOWN. */
@Composable
internal fun Modifier.cardLongPressToEdit(
    key: Any,
    enabled: Boolean,
    ignoreOwnedGesture: Boolean = false,
    requireIdleOwnership: Boolean = true,
    onEdit: () -> Unit
): Modifier {
    val active by rememberUpdatedState(enabled)
    val edit by rememberUpdatedState(onEdit)
    val ownership = LocalPanelGestureOwnership.current
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val coordinates = remember(key) { arrayOfNulls<LayoutCoordinates>(1) }
    // A disabled descendant must not register a competing observer or reserve this DOWN.
    if (!enabled) return this
    return onGloballyPositioned { coordinates[0] = it }.pointerInput(key, ownership, enabled, ignoreOwnedGesture, requireIdleOwnership) {
        val owner = Any()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            val rootPoint = coordinates[0]?.takeIf { it.isAttached }?.localToRoot(down.position)
            val blockedByOwnership = ignoreOwnedGesture && (ownership.active || rootPoint?.let(ownership::hitsCard) == true)
            val claimed = if (requireIdleOwnership) {
                ownership.claimEditHold(down.uptimeMillis, owner, active)
            } else {
                ownership.claimHold(down.uptimeMillis, owner, active)
            }
            if (!active || blockedByOwnership || !claimed) return@awaitEachGesture
            try {
                val triggered = awaitSecondaryClickOrLongPress(
                    down = down,
                    longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis,
                    touchSlopPx = 12.dp.toPx(),
                    minDriftPx = 3.dp.toPx(),
                    isActive = { active }
                )
                if (triggered) {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    edit()
                    if (currentEvent.changes.any { it.pressed }) {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                }
            } finally { ownership.releaseHold(owner) }
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitSecondaryClickOrLongPress(
    down: PointerInputChange,
    longPressTimeoutMs: Long,
    touchSlopPx: Float,
    minDriftPx: Float,
    isActive: () -> Boolean
): Boolean {
    if (currentEvent.buttons.isSecondaryPressed) {
        down.consume()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed } || event.buttons.isSecondaryPressed)
        return isActive()
    }
    // Permit small finger/sensor jitter; an intentional swipe or consumed scroll still cancels immediately.
    val policy = StationaryHoldPolicy(minDriftPx, touchSlopPx)
    val ended = withTimeoutOrNull(longPressTimeoutMs) {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val point = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
            val delta = point.movementForHold()
            val shouldContinue = policy.observe(
                delta.x, delta.y, event.changes.count { it.pressed }, point.pressed,
                point.isConsumed && delta != Offset.Zero
            )
            if (!shouldContinue) return@withTimeoutOrNull true
        }
    }
    return ended == null && !policy.cancelled && isActive()
}

/** Reserve only the hold while waiting; scroll exclusion starts at explicit confirmation.
 * The same finally covers early returns, cancellation and callback exceptions. */
internal inline fun <T> withStationaryDragHold(
    ownership: PanelGestureOwnership,
    epoch: Long,
    block: (confirmHold: () -> Unit) -> T
): T? {
    val owner = Any()
    if (!ownership.claimHold(epoch, owner)) return null
    try {
        return block { ownership.acquire(owner) }
    } finally {
        ownership.release(owner)
        ownership.releaseHold(owner)
    }
}

/** Samples host window-to-screen offset once per gesture instead of per MOVE event. */
internal fun stableScreenPositionFactory(
    view: android.view.View,
    coordinates: () -> LayoutCoordinates?
): () -> ((Offset) -> Offset) = {
    val screen = IntArray(2)
    val window = IntArray(2)
    view.getLocationOnScreen(screen)
    view.getLocationInWindow(window)
    val offset = Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
    val mapper: (Offset) -> Offset = { point ->
        (coordinates()?.takeIf { it.isAttached }?.localToWindow(point) ?: point) + offset
    }
    mapper
}

internal data class DragHoldParams(
    val timeoutMs: Long,
    val maxDriftPx: Float,
    val maxPathPx: Float
)

internal fun resolveDragHoldParams(
    editModeDrag: Boolean,
    longPressTimeoutMs: Long,
    touchSlopPx: Float,
    density: Float
): DragHoldParams = if (editModeDrag) {
    val slop = maxOf(touchSlopPx, 8f * density)
    DragHoldParams(
        timeoutMs = minOf(longPressTimeoutMs.coerceAtLeast(120L), 180L),
        maxDriftPx = slop,
        maxPathPx = maxOf(slop * 5f, 48f * density)
    )
} else {
    DragHoldParams(
        timeoutMs = longPressTimeoutMs,
        maxDriftPx = 3f * density,
        maxPathPx = 12f * density
    )
}

internal fun isImmediateHorizontalDragIntent(dx: Float, dy: Float, touchSlopPx: Float): Boolean {
    if (!dx.isFinite() || !dy.isFinite()) return false
    val ax = kotlin.math.abs(dx)
    val ay = kotlin.math.abs(dy)
    return ax > touchSlopPx.coerceAtLeast(1f) && ax > ay * 1.4f
}

/** Editing starts dragging only after the same stationary hold as entering edit. */
internal suspend fun PointerInputScope.detectStationaryDragGestures(
    ownership: PanelGestureOwnership,
    onTap: () -> Unit = {},
    onDragStart: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onStationaryLongPress: (() -> Unit)? = null,
    onLongPressPreview: (() -> Unit)? = null,
    onLongPressCancel: (() -> Unit)? = null,
    positionInStableSpace: ((Offset) -> Offset)? = null,
    positionInStableSpaceFactory: (() -> ((Offset) -> Offset))? = null,
    editModeDrag: Boolean = false,
    allowImmediateHorizontalDrag: Boolean = false,
    onDrag: (PointerInputChange, Offset) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // The same detector owns tap/hold/drag. A sibling tap detector must not consume
        // the DOWN or release while a parent background observer is waiting for a hold.
        withStationaryDragHold(ownership, down.uptimeMillis) { confirmHold ->
        val stableMapper = positionInStableSpaceFactory?.invoke() ?: positionInStableSpace
        val holdParams = resolveDragHoldParams(editModeDrag, viewConfiguration.longPressTimeoutMillis, viewConfiguration.touchSlop, density)
        val policy = StationaryHoldPolicy(holdParams.maxDriftPx, holdParams.maxPathPx)
        val tapPolicy = StationaryHoldPolicy(viewConfiguration.touchSlop, viewConfiguration.touchSlop * 2f)
        var previous = down.position
        val motion = stableMapper?.let { StableDragMotion(it(down.position)) }
        var accumDx = 0f
        var accumDy = 0f
        var promotedHorizontally = false
        var promotedPoint: PointerInputChange? = null
        val ended = withTimeoutOrNull(holdParams.timeoutMs) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val point = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                val delta = if (motion != null && stableMapper != null)
                    motion.sample(stableMapper(point.position)) else point.movementForHold()
                previous = point.position
                val pressedCount = event.changes.count { it.pressed }
                val consumedMove = point.isConsumed && delta != Offset.Zero
                if (!point.pressed) {
                    if (tapPolicy.observeRelease(delta.x, delta.y, event.changes.size, point.isConsumed)) onTap()
                    return@withTimeoutOrNull true
                }
                if (allowImmediateHorizontalDrag && onStationaryLongPress == null && !consumedMove && pressedCount == 1) {
                    accumDx += delta.x
                    accumDy += delta.y
                    if (isImmediateHorizontalDragIntent(accumDx, accumDy, viewConfiguration.touchSlop)) {
                        promotedHorizontally = true
                        promotedPoint = point
                        point.consume()
                        return@withTimeoutOrNull false
                    }
                }
                policy.observe(delta.x, delta.y, pressedCount, point.pressed, consumedMove)
                if (!tapPolicy.observe(delta.x, delta.y, pressedCount, point.pressed, consumedMove) && !editModeDrag) {
                    return@withTimeoutOrNull true
                }
                if (policy.cancelled) {
                    return@withTimeoutOrNull true
                }
            }
        }
        if (!promotedHorizontally && (ended != null || policy.cancelled)) return@awaitEachGesture
        confirmHold()
        var completed = false
        var started = onStationaryLongPress == null
        var previewShown = false
        val heldMovement = HeldDragIntent(viewConfiguration.touchSlop)
        try {
            if (!started && onLongPressPreview != null) {
                previewShown = true
                onLongPressPreview()
            }
            if (started) {
                if (promotedHorizontally) {
                    onDragStart(down.position)
                    onDrag(promotedPoint ?: down, Offset(accumDx, accumDy))
                } else {
                    onDragStart(previous)
                }
            }
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val point = event.changes.firstOrNull { it.id == down.id }
                if (point == null || event.changes.count { it.pressed } > 1) break
                val delta = if (motion != null && stableMapper != null)
                    motion.sample(stableMapper(point.position)) else point.positionChange()
                if (!point.pressed) {
                    // Compose represents ACTION_CANCEL as an already-consumed release.
                    if (isSuccessfulDragRelease(point.previousPressed, point.pressed, point.isConsumed)) {
                        if (started) {
                            if (delta != Offset.Zero) onDrag(point, delta)
                            onDragEnd()
                        } else onStationaryLongPress?.invoke()
                        completed = true
                    }
                    break
                }
                // The input node itself moves while reordering and edge-scrolling. Map the
                // current point before comparing it with the previous physical sample.
                point.consume()
                if (!started) {
                    if (heldMovement.move(delta.x, delta.y)) {
                        if (previewShown) { onLongPressCancel?.invoke(); previewShown = false }
                        started = true
                        onDragStart(point.position - Offset(heldMovement.x, heldMovement.y))
                        onDrag(point, Offset(heldMovement.x, heldMovement.y))
                    }
                } else onDrag(point, delta)
            }
        } finally {
            if (!completed && previewShown) onLongPressCancel?.invoke()
            if (!completed && started) onDragCancel()
        }
        }
    }
}

/** Movement intent after a stationary hold, independent of a card's screen position/height. */
internal class HeldDragIntent(private val slop: Float) {
    var x = 0f; private set
    var y = 0f; private set
    fun move(dx: Float, dy: Float): Boolean {
        if (dx.isFinite() && dy.isFinite()) { x += dx; y += dy }
        return x * x + y * y > slop.coerceAtLeast(0f) * slop.coerceAtLeast(0f)
    }
}
