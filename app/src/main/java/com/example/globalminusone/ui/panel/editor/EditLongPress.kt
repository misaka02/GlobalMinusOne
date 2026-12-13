package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.container.StableDragMotion
import com.example.globalminusone.ui.panel.gesture.StationaryHoldPolicy
import com.example.globalminusone.ui.panel.gesture.isSuccessfulDragRelease

/** Observe consumed scrolling too, using both positions from the same layout event. */
internal fun PointerInputChange.movementForHold(): Offset = position - previousPosition

internal fun resolveHoldDriftPx(density: Float, touchSlopPx: Float): Float =
    maxOf(6f * density, touchSlopPx * 0.85f)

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
                // Permit small finger/sensor jitter; an intentional swipe or consumed
                // scroll still cancels immediately, even if it later returns here.
                val holdDrift = resolveHoldDriftPx(density, viewConfiguration.touchSlop)
                val policy = StationaryHoldPolicy(holdDrift, holdDrift * 2.5f)
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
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
                if (ended == null && !policy.cancelled && active) {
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
    dragPass: PointerEventPass = PointerEventPass.Main,
    onPointerDown: (() -> Unit)? = null,
    onDrag: (PointerInputChange, Offset) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onPointerDown?.invoke()
        // The same detector owns tap/hold/drag. A sibling tap detector must not consume
        // the DOWN or release while a parent background observer is waiting for a hold.
        withStationaryDragHold(ownership, down.uptimeMillis) { confirmHold ->
        val stableMapper = positionInStableSpaceFactory?.invoke() ?: positionInStableSpace
        val holdDrift = resolveHoldDriftPx(density, viewConfiguration.touchSlop)
        val policy = StationaryHoldPolicy(holdDrift, holdDrift * 2.5f)
        val tapPolicy = StationaryHoldPolicy(viewConfiguration.touchSlop, viewConfiguration.touchSlop * 2f)
        var previous = down.position
        val motion = stableMapper?.let { StableDragMotion(it(down.position)) }
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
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
                policy.observe(delta.x, delta.y, pressedCount, point.pressed, consumedMove)
                if (!tapPolicy.observe(delta.x, delta.y, pressedCount, point.pressed, consumedMove)) {
                    return@withTimeoutOrNull true
                }
                if (policy.cancelled) {
                    return@withTimeoutOrNull true
                }
            }
        }
        if (ended != null || policy.cancelled) return@awaitEachGesture
        confirmHold()
        var completed = false
        var started = onStationaryLongPress == null
        var previewShown = false
        val heldMovement = HeldDragIntent(viewConfiguration.touchSlop * 0.5f)
        try {
            if (!started && onLongPressPreview != null) {
                previewShown = true
                onLongPressPreview()
            }
            if (started) {
                onDragStart(previous)
            }
            while (true) {
                val event = awaitPointerEvent(dragPass)
                val point = event.changes.firstOrNull { it.id == down.id }
                if (point == null || event.changes.count { it.pressed } > 1) break
                val delta = if (motion != null && stableMapper != null)
                    motion.sample(stableMapper(point.position)) else point.positionChange()
                if (!point.pressed) {
                    // Compose represents ACTION_CANCEL as an already-consumed release.
                    val successful = isSuccessfulDragRelease(point.previousPressed, point.pressed, point.isConsumed)
                    if (dragPass == PointerEventPass.Initial) point.consume()
                    if (successful) {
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

internal class CardSlotDragCallbacks(
    val onHoldArmedChange: (Boolean) -> Unit,
    val onPointerDown: () -> Unit,
    val onTap: () -> Unit,
    val onStationaryLongPress: (() -> Unit)? = null,
    val onLongPressPreview: (() -> Unit)? = null,
    val onLongPressCancel: (() -> Unit)? = null,
    val onDragStart: (Offset) -> Unit,
    val onDrag: (PointerInputChange, Offset) -> Unit,
    val onDragEnd: () -> Unit,
    val onDragCancel: () -> Unit
)

/**
 * Shared hold-to-menu / hold-to-drag modifier for card slots across Free & Grid pages:
 * single haptic on hold arm, smooth lift preview, and zero double-vibration when transitioning into drag.
 */
@Composable
internal fun Modifier.cardSlotDragGesture(
    itemId: String,
    enabled: Boolean,
    isEditMode: Boolean,
    hasHoldMenu: Boolean,
    coordinatesHolder: Array<LayoutCoordinates?>,
    callbacks: CardSlotDragCallbacks
): Modifier {
    if (!enabled) return this
    val ownership = LocalPanelGestureOwnership.current
    val hostView = LocalView.current
    val haptics = LocalHapticFeedback.current
    val curEditMode by rememberUpdatedState(isEditMode)
    val curCallbacks by rememberUpdatedState(callbacks)
    val dragPass = if (isEditMode) PointerEventPass.Main else PointerEventPass.Initial
    val tapHandler: () -> Unit = if (isEditMode) ({ curCallbacks.onTap() }) else ({})
    val dragStartHaptic: () -> Unit = if (hasHoldMenu) ({}) else ({ haptics.performHapticFeedback(HapticFeedbackType.LongPress) })
    val stationaryMenu: (() -> Unit)? = if (hasHoldMenu) ({
        curCallbacks.onHoldArmedChange(false)
        if (!curEditMode) curCallbacks.onStationaryLongPress?.invoke()
    }) else null
    val previewHold: (() -> Unit)? = if (hasHoldMenu) ({
        if (!curEditMode) {
            curCallbacks.onHoldArmedChange(true)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            curCallbacks.onLongPressPreview?.invoke()
        }
    }) else null
    return this
        .onGloballyPositioned { coordinatesHolder[0] = it }
        .pointerInput(itemId, hasHoldMenu, isEditMode, dragPass) {
            detectStationaryDragGestures(
                ownership = ownership,
                dragPass = dragPass,
                onPointerDown = { curCallbacks.onPointerDown() },
                positionInStableSpaceFactory = stableScreenPositionFactory(hostView) { coordinatesHolder[0] },
                onTap = tapHandler,
                onStationaryLongPress = stationaryMenu,
                onLongPressPreview = previewHold,
                onLongPressCancel = {
                    curCallbacks.onHoldArmedChange(false)
                    curCallbacks.onLongPressCancel?.invoke()
                },
                onDragStart = { point ->
                    curCallbacks.onHoldArmedChange(false)
                    dragStartHaptic()
                    curCallbacks.onDragStart(point)
                },
                onDragEnd = { curCallbacks.onDragEnd() },
                onDragCancel = {
                    curCallbacks.onHoldArmedChange(false)
                    curCallbacks.onDragCancel()
                },
                onDrag = { change, amount -> curCallbacks.onDrag(change, amount) }
            )
        }
}

/** Reserves the gesture hold epoch on Main while a text editor is focused so outer direct-drag yields to text selection. */
@Composable
internal fun Modifier.reserveHoldWhileFocused(enabled: Boolean): Modifier {
    val ownership = LocalPanelGestureOwnership.current
    if (!enabled) return this
    return pointerInput(ownership, enabled) {
        val owner = Any()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            if (!ownership.claimHold(down.uptimeMillis, owner)) return@awaitEachGesture
            try {
                do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
            } finally { ownership.releaseHold(owner) }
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
