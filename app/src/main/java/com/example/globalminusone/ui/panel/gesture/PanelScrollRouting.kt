package com.example.globalminusone.ui.panel.gesture

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal class PanelScrollTarget(val state: ScrollableState, val parent: PanelScrollTarget? = null) {
    fun isAnyScrolling(): Boolean = state.isScrollInProgress || (parent?.isAnyScrolling() == true)

    suspend fun stop() {
        state.stopScroll(MutatePriority.UserInput)
        parent?.stop()
    }
}
internal val LocalPanelScrollTarget = staticCompositionLocalOf<PanelScrollTarget?> { null }

/** Cancelling a child touch/disposal must also cancel any unfinished ancestor stop. */
internal class AncestorScrollInterruption(scope: CoroutineScope, parent: PanelScrollTarget) {
    private val pending = scope.launch(start = CoroutineStart.UNDISPATCHED) { parent.stop() }
    fun finish() { pending.cancel() }
}

internal fun accumulateFiniteOffset(current: Float, delta: Float): Float {
    val base = if (current.isFinite()) current else 0f
    if (!delta.isFinite()) return base
    val next = base + delta
    return if (next.isFinite()) next else base
}

/**
 * True only after Compose has measured a finite positive scroll overflow.
 * Filters out Compose's initial unmeasured [Int.MAX_VALUE] sentinel so first-frame layout
 * never misclassifies short content as scrollable or bounces modifier enabled flags.
 */
internal fun isMeasuredScrollable(maxValue: Int): Boolean = maxValue in 1 until Int.MAX_VALUE

/**
 * Only interrupt an actively scrolling ancestor once the child gesture demonstrates vertical
 * scroll intent AND the child container can actually scroll in the requested direction.
 */
internal fun shouldInterruptAncestorScroll(
    parentScrolling: Boolean,
    dx: Float,
    dy: Float,
    touchSlopPx: Float,
    childCanScrollInDirection: Boolean = true
): Boolean {
    if (!parentScrolling || !childCanScrollInDirection) return false
    return classifySwipeAxis(dx, dy, touchSlopPx) == PanelGestureAxis.Vertical
}

@Composable
internal fun rememberPanelScrollTarget(state: ScrollableState): PanelScrollTarget =
    remember(state) { PanelScrollTarget(state) }

internal class ContainerScrollRoute(val layout: ScrollState, val target: PanelScrollTarget)

internal fun nativeContainerScrollRoute(layout: ScrollState, parent: PanelScrollTarget?) =
    ContainerScrollRoute(layout, PanelScrollTarget(layout, parent))

@Composable
internal fun rememberContainerScrollRoute(
    layout: ScrollState,
    parent: PanelScrollTarget? = LocalPanelScrollTarget.current
): ContainerScrollRoute {
    // Keep the actual local ScrollState in the native nested-scroll chain.
    return remember(layout, parent) { nativeContainerScrollRoute(layout, parent) }
}

/**
 * Tracks the last explicit user-driven reset key (e.g. search query or order mode) so
 * initial mount, composition re-entry, layout column jitter, or background data refreshes
 * never force a live scrolled list/grid back to item 0.
 */
internal class ListScrollResetTracker<T>(initialKey: T) {
    private var lastKey: T = initialKey

    fun shouldReset(nextKey: T): Boolean {
        if (nextKey == lastKey) return false
        lastKey = nextKey
        return true
    }
}

/**
 * Produces strictly unique, prefix-isolated Lazy item keys in a single pass.
 * Preserves exact `prefix + rawKey` for unique items and appends a collision suffix only
 * on duplicates so dirty upstream lists never crash Compose with duplicate key exceptions.
 */
internal fun <T> buildUniqueLazyKeys(
    items: List<T>,
    prefix: String = "",
    keyOf: (T) -> String
): List<String> {
    if (items.isEmpty()) return emptyList()
    val seenCounts = HashMap<String, Int>(items.size * 2)
    val emitted = HashSet<String>(items.size * 2)
    return items.map { item -> nextUniqueLazyKey(prefix + keyOf(item), seenCounts, emitted) }
}

internal fun <T> buildUniqueGroupedLazyKeys(
    groups: List<List<T>>,
    prefix: String = "",
    keyOf: (T) -> String
): List<List<String>> {
    if (groups.isEmpty()) return emptyList()
    val total = groups.sumOf { it.size }
    val seenCounts = HashMap<String, Int>(total * 2)
    val emitted = HashSet<String>(total * 2)
    return groups.map { group ->
        group.map { item -> nextUniqueLazyKey(prefix + keyOf(item), seenCounts, emitted) }
    }
}

private fun nextUniqueLazyKey(
    base: String,
    seenCounts: HashMap<String, Int>,
    emitted: HashSet<String>
): String {
    if (emitted.add(base)) {
        seenCounts[base] = 1
        return base
    }
    var suffix = (seenCounts[base] ?: 1) + 1
    while (true) {
        val candidate = "$base#$suffix"
        if (emitted.add(candidate)) {
            seenCounts[base] = suffix
            return candidate
        }
        suffix++
    }
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.awaitVerticalAncestorInterrupt(
    pointerScope: CoroutineScope,
    layout: ScrollState,
    parent: PanelScrollTarget
) {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    var stop: AncestorScrollInterruption? = null
    var accX = 0f
    var accY = 0f
    val slop = viewConfiguration.touchSlop
    try {
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } != 1) {
                accX = 0f
                accY = 0f
                continue
            }
            val point = event.changes.firstOrNull { it.id == down.id }
            if (stop == null && point != null && point.pressed) {
                val delta = point.position - point.previousPosition
                accX = accumulateFiniteOffset(accX, delta.x)
                accY = accumulateFiniteOffset(accY, delta.y)
                val childCanScroll = isMeasuredScrollable(layout.maxValue) &&
                    if (accY < 0f) layout.canScrollForward else if (accY > 0f) layout.canScrollBackward else false
                if (shouldInterruptAncestorScroll(parent.isAnyScrolling(), accX, accY, slop, childCanScroll)) {
                    stop = AncestorScrollInterruption(pointerScope, parent)
                }
            }
        } while (event.changes.any { it.pressed })
    } finally {
        stop?.finish()
    }
}

/**
 * Keeps the container's native verticalScroll continuously mounted whenever [enabled] is true
 * (never tearing down the scroll node on maxValue changes); unconsumed deltas and flings hand
 * off natively to parent scrollables via Compose NestedScroll.
 */
@Composable
internal fun Modifier.containerPanelScroll(route: ContainerScrollRoute, enabled: Boolean): Modifier {
    val parent = route.target.parent
    val input = pointerInput(parent, route.layout, enabled) {
        if (!enabled || parent == null) return@pointerInput
        coroutineScope {
            val pointerScope = this
            awaitEachGesture { awaitVerticalAncestorInterrupt(pointerScope, route.layout, parent) }
        }
    }
    return input.verticalScroll(
        route.layout,
        enabled = enabled,
        flingBehavior = rememberPanelFlingBehavior()
    )
}

/** Child horizontal scrollers stay disabled unless their measured content actually overflows
 * (filtering out the unmeasured Int.MAX_VALUE sentinel), so non-overflowing strips never steal
 * drag or zero outer Pager fling velocity. */
internal fun shouldEnableChildHorizontalScroll(
    allowed: Boolean,
    maxValue: Int,
    exclusiveBlocked: Boolean = false
): Boolean = allowed && isMeasuredScrollable(maxValue) && !exclusiveBlocked
