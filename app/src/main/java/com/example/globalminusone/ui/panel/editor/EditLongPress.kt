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

internal fun resolveHoldDriftPx(density: Float, touchSlopPx: Float): Float {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 1.0
    val safeSlop = touchSlopPx.takeIf { it.isFinite() && it >= 0f }?.toDouble() ?: 0.0
    return maxOf(6.0 * safeDensity, safeSlop * 0.85).coerceAtMost(Float.MAX_VALUE.toDouble()).toFloat()
}

internal fun scaleFiniteDistancePx(distancePx: Float, factor: Double): Float {
    val safeDistance = distancePx.takeIf { it.isFinite() && it >= 0f }?.toDouble() ?: return 0f
    val safeFactor = factor.takeIf { it.isFinite() && it >= 0.0 } ?: return 0f
    return (safeDistance * safeFactor).coerceAtMost(Float.MAX_VALUE.toDouble()).toFloat()
}

internal fun tryClaimCardEditHold(
    ownership: PanelGestureOwnership,
    epoch: Long,
    owner: Any,
    ignoreOwnedGesture: Boolean,
    requireIdleOwnership: Boolean,
    rootPoint: Offset?
): Boolean {
    val blockedByOwnership = ignoreOwnedGesture && (ownership.active || rootPoint?.let(ownership::hitsCard) == true)
    if (blockedByOwnership) return false
    return if (requireIdleOwnership) {
        ownership.claimEditHold(epoch, owner, true)
    } else {
        ownership.claimHold(epoch, owner, true)
    }
}

internal fun isConsumedScrollMotion(
    isConsumed: Boolean,
    delta: Offset,
    eventType: PointerEventType
): Boolean = isConsumed && (delta != Offset.Zero || eventType == PointerEventType.Move)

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
    val hostView = LocalView.current
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val coordinates = remember(key) { arrayOfNulls<LayoutCoordinates>(1) }
    // A disabled descendant must not register a competing observer or reserve this DOWN.
    if (!enabled) return this
    return onGloballyPositioned { coordinates[0] = it }.pointerInput(key, ownership, hostView, enabled, ignoreOwnedGesture, requireIdleOwnership) {
        val owner = Any()
        val stableMapperFactory = stableScreenPositionFactory(hostView) { coordinates[0] }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            if (!active) return@awaitEachGesture
            val rootPoint = coordinates[0]?.takeIf { it.isAttached }?.localToRoot(down.position)
            val claimed = tryClaimCardEditHold(
                ownership = ownership,
                epoch = down.uptimeMillis,
                owner = owner,
                ignoreOwnedGesture = ignoreOwnedGesture,
                requireIdleOwnership = requireIdleOwnership,
                rootPoint = rootPoint
            )
            if (!claimed) return@awaitEachGesture
            try {
                // Permit small finger/sensor jitter; track screen-space motion so cards moving
                // with a scrolling container never report zero local delta and fire mid-scroll.
                val stableMapper = stableMapperFactory()
                var motion = stableMapper(down.position)?.let { StableDragMotion(it) }
                val holdDrift = resolveHoldDriftPx(density, viewConfiguration.touchSlop)
                val policy = StationaryHoldPolicy(holdDrift, scaleFiniteDistancePx(holdDrift, 2.5))
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        if ((requireIdleOwnership || ignoreOwnedGesture) && ownership.active) {
                            return@withTimeoutOrNull true
                        }
                        val point = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                        val localDelta = point.movementForHold()
                        val mapped = stableMapper(point.position)
                        val delta = if (mapped != null) {
                            val tracker = motion
                            if (tracker == null) {
                                motion = StableDragMotion(mapped)
                                localDelta
                            } else {
                                tracker.sample(mapped)
                            }
                        } else {
                            localDelta
                        }
                        val shouldContinue = policy.observe(
                            delta.x, delta.y, event.changes.count { it.pressed }, point.pressed,
                            isConsumedScrollMotion(point.isConsumed, delta, event.type)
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
    requireIdleOwnership: Boolean = false,
    block: (confirmHold: () -> Unit) -> T
): T? {
    val owner = Any()
    val claimed = if (requireIdleOwnership) {
        ownership.claimEditHold(epoch, owner)
    } else {
        ownership.claimHold(epoch, owner)
    }
    if (!claimed) return null
    try {
        return block { ownership.acquire(owner) }
    } finally {
        ownership.releaseAll(owner)
    }
}

/** Samples host window-to-screen offset once per gesture; returns null when coordinates detach to prevent local-space jumps. */
internal fun stableScreenPositionFactory(
    view: android.view.View,
    coordinates: () -> LayoutCoordinates?
): () -> ((Offset) -> Offset?) = {
    val screen = IntArray(2)
    val window = IntArray(2)
    view.getLocationOnScreen(screen)
    view.getLocationInWindow(window)
    val offset = Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
    val mapper: (Offset) -> Offset? = { point ->
        coordinates()?.takeIf { it.isAttached }?.localToWindow(point)?.let { it + offset }
    }
    mapper
}

/** Editing starts dragging only after the same stationary hold as entering edit. */
internal suspend fun PointerInputScope.detectStationaryDragGestures(
    ownership: PanelGestureOwnership,
    requireIdleOwnership: Boolean = false,
    onTap: () -> Unit = {},
    onDragStart: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onStationaryLongPress: (() -> Unit)? = null,
    onLongPressPreview: (() -> Unit)? = null,
    onLongPressCancel: (() -> Unit)? = null,
    positionInStableSpace: ((Offset) -> Offset?)? = null,
    positionInStableSpaceFactory: (() -> ((Offset) -> Offset?))? = null,
    dragPass: PointerEventPass = PointerEventPass.Main,
    onPointerDown: (() -> Unit)? = null,
    onDrag: (PointerInputChange, Offset) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onPointerDown?.invoke()
        // The same detector owns tap/hold/drag. A sibling tap detector must not consume
        // the DOWN or release while a parent background observer is waiting for a hold.
        withStationaryDragHold(ownership, down.uptimeMillis, requireIdleOwnership = requireIdleOwnership) { confirmHold ->
        val stableMapper = positionInStableSpaceFactory?.invoke() ?: positionInStableSpace
        val holdDrift = resolveHoldDriftPx(density, viewConfiguration.touchSlop)
        val policy = StationaryHoldPolicy(holdDrift, scaleFiniteDistancePx(holdDrift, 2.5))
        val tapPolicy = StationaryHoldPolicy(
            viewConfiguration.touchSlop,
            scaleFiniteDistancePx(viewConfiguration.touchSlop, 2.0)
        )
        var previous = down.position
        var motion = stableMapper?.invoke(down.position)?.let { StableDragMotion(it) }
        fun sampleDelta(point: PointerInputChange, fallback: Offset): Offset {
            if (stableMapper == null) return fallback
            val mapped = stableMapper(point.position) ?: return Offset.Zero
            val tracker = motion
            return if (tracker == null) {
                motion = StableDragMotion(mapped)
                Offset.Zero
            } else {
                tracker.sample(mapped)
            }
        }
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (requireIdleOwnership && ownership.active) return@withTimeoutOrNull true
                val point = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                val delta = sampleDelta(point, point.movementForHold())
                previous = point.position
                val pressedCount = event.changes.count { it.pressed }
                val consumedMove = isConsumedScrollMotion(point.isConsumed, delta, event.type)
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
        // Full touchSlop after hold arming prevents haptic vibration micro-tremor from triggering drag.
        val heldMovement = HeldDragIntent(viewConfiguration.touchSlop)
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
                val point = event.changes.firstOrNull { it.id == down.id } ?: break
                val delta = sampleDelta(point, point.positionChange())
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
                requireIdleOwnership = !isEditMode,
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
internal class HeldDragIntent(slop: Float) {
    private val safeSlop = slop.takeIf { it.isFinite() && it >= 0f }?.toDouble() ?: 0.0
    private var accX = 0.0
    private var accY = 0.0
    val x: Float get() = accX.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
    val y: Float get() = accY.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
    fun move(dx: Float, dy: Float): Boolean {
        if (dx.isFinite() && dy.isFinite()) {
            accX = (accX + dx.toDouble()).coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble())
            accY = (accY + dy.toDouble()).coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble())
        }
        return kotlin.math.hypot(accX, accY) > safeSlop
    }
}
