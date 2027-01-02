package com.example.globalminusone.ui.panel.layout

import androidx.compose.animation.core.animate
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelSwipeAxisLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class ResidentVisibleSlot(
    val realIndex: Int,
    val pageOffset: Float,
    val zIndex: Float
)

internal fun resolveResidentVisiblePages(position: Float, pageCount: Int): List<ResidentVisibleSlot> {
    if (pageCount <= 0) return emptyList()
    if (pageCount == 1) return listOf(ResidentVisibleSlot(0, 0f, 1f))
    val safePosition = if (position.isFinite()) position else 0f
    val baseFloor = floor(safePosition.toDouble()).toInt()
    val fraction = safePosition - baseFloor
    return when {
        fraction < 0.0005f -> listOf(
            ResidentVisibleSlot(Math.floorMod(baseFloor, pageCount), 0f, 1f)
        )
        fraction > 0.9995f -> listOf(
            ResidentVisibleSlot(Math.floorMod(baseFloor + 1, pageCount), 0f, 1f)
        )
        else -> listOf(
            ResidentVisibleSlot(Math.floorMod(baseFloor, pageCount), fraction, 1f),
            ResidentVisibleSlot(Math.floorMod(baseFloor + 1, pageCount), fraction - 1f, 2f)
        )
    }
}

internal fun resolveResidentSnapTarget(
    currentPosition: Float,
    dragStartPage: Int,
    velocityPagesPerSec: Float,
    positionalThreshold: Float = 0.38f,
    velocityThresholdPagesPerSec: Float = 1.15f
): Int {
    if (!currentPosition.isFinite()) return dragStartPage
    val safeVelocity = if (velocityPagesPerSec.isFinite()) velocityPagesPerSec else 0f
    val safePosThreshold = sanitizePositiveFinite(positionalThreshold, 0.38f)
    val safeVelThreshold = sanitizePositiveFinite(velocityThresholdPagesPerSec, 1.15f)
    val delta = currentPosition - dragStartPage
    // Narrow side panels easily cross >1 page in a single swipe; anchor on the crossed page instead of snapping back.
    val anchorPage = when {
        delta >= 1f -> floor(currentPosition.toDouble()).toInt()
        delta <= -1f -> ceil(currentPosition.toDouble()).toInt()
        else -> dragStartPage
    }
    val localDelta = currentPosition - anchorPage
    if (abs(safeVelocity) >= safeVelThreshold) {
        return resolveFlingSnapTarget(anchorPage, localDelta, safeVelocity)
    }
    return when {
        localDelta >= safePosThreshold -> anchorPage + 1
        localDelta <= -safePosThreshold -> anchorPage - 1
        else -> anchorPage
    }
}

/**
 * Resolves the snap target when [ResidentLoopPagerFlingBehavior.performFling] runs without
 * an active drag anchor (e.g. tapping to interrupt a mid-flight settle at 0.45 or 0.55).
 * Snaps toward velocity when fast, otherwise always settles to the nearest page (`roundToInt`),
 * preventing the inverted snap-back across the 0.38..0.62 zone.
 */
internal fun resolveResidentNonDragSnapTarget(
    currentPosition: Float,
    velocityPagesPerSec: Float,
    velocityThresholdPagesPerSec: Float = 1.15f
): Int {
    if (!currentPosition.isFinite()) return 0
    val safeVelocity = if (velocityPagesPerSec.isFinite()) velocityPagesPerSec else 0f
    val safeVelThreshold = sanitizePositiveFinite(velocityThresholdPagesPerSec, 1.15f)
    if (abs(safeVelocity) >= safeVelThreshold) {
        return if (safeVelocity > 0f) {
            ceil(currentPosition.toDouble()).toInt()
        } else {
            floor(currentPosition.toDouble()).toInt()
        }
    }
    return currentPosition.roundToInt()
}

internal fun resolveInterruptedDragAnchor(
    currentPosition: Float,
    settledRealPage: Int,
    interruptedFlingTarget: Int?,
    deltaPx: Float
): Int {
    if (!currentPosition.isFinite()) return settledRealPage
    if (interruptedFlingTarget == null || abs(currentPosition - currentPosition.roundToInt()) <= 0.001f) {
        return currentPosition.roundToInt()
    }
    return when {
        deltaPx > 0f -> floor(currentPosition.toDouble()).toInt()
        deltaPx < 0f -> ceil(currentPosition.toDouble()).toInt()
        else -> currentPosition.roundToInt()
    }
}

private fun resolveFlingSnapTarget(dragStartPage: Int, delta: Float, velocity: Float): Int =
    if (velocity > 0f) {
        if (delta < -0.05f) dragStartPage else dragStartPage + 1
    } else {
        if (delta > 0.05f) dragStartPage else dragStartPage - 1
    }

internal fun resolveCircularStep(
    currentReal: Int,
    targetReal: Int,
    pageCount: Int,
    direction: Int = 0
): Int {
    if (pageCount <= 1) return 0
    val c = Math.floorMod(currentReal, pageCount)
    val t = Math.floorMod(targetReal, pageCount)
    if (c == t) return 0
    val forward = Math.floorMod(t - c, pageCount)
    val backward = forward - pageCount
    return when {
        direction > 0 -> forward
        direction < 0 -> backward
        forward <= -backward -> forward
        else -> backward
    }
}

internal enum class ResidentPagerIdleAction {
    NONE,
    ANIMATE_TO_NEAREST,
    NORMALIZE_SETTLED
}

internal fun resolveResidentPagerIdleRecovery(
    isScrollInProgress: Boolean,
    position: Float,
    settledRealPage: Int,
    pageCount: Int,
    hasPendingFlags: Boolean
): ResidentPagerIdleAction {
    if (isScrollInProgress) return ResidentPagerIdleAction.NONE
    if (!position.isFinite() || abs(position - position.roundToInt()) > 0.001f) {
        return ResidentPagerIdleAction.ANIMATE_TO_NEAREST
    }
    val normalizedReal = if (pageCount <= 1) 0 else Math.floorMod(position.roundToInt(), pageCount)
    val needsNormalize = hasPendingFlags ||
        normalizedReal != settledRealPage ||
        abs(position - normalizedReal.toFloat()) > 0.001f
    return if (needsNormalize) ResidentPagerIdleAction.NORMALIZE_SETTLED else ResidentPagerIdleAction.NONE
}

internal fun resolveResidentPageTranslationX(pageOffset: Float, widthPx: Float, isRtl: Boolean): Float {
    if (!pageOffset.isFinite() || !widthPx.isFinite()) return 0f
    return if (isRtl) pageOffset * widthPx else -pageOffset * widthPx
}

private fun Modifier.residentPagerAxisLock(state: ResidentLoopPagerState): Modifier =
    pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val axisLock = PanelSwipeAxisLock(viewConfiguration.touchSlop)
            state.lockedGestureAxis = null
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressedCount = event.changes.count { it.pressed }
                    if (pressedCount != 1) {
                        if (!state.dragActive && state.lockedGestureAxis == null) {
                            axisLock.reset()
                        }
                        continue
                    }
                    val point = event.changes.firstOrNull { it.id == down.id }
                    if (point != null && point.pressed && state.lockedGestureAxis == null && !state.dragActive) {
                        val delta = point.position - point.previousPosition
                        state.lockedGestureAxis = axisLock.observe(delta.x, delta.y)
                    }
                } while (event.changes.any { it.pressed })
            } finally {
                // Unconditionally clear gesture axis lock on touch end/cancel so a prior
                // gesture's vertical lock can never strand subsequent horizontal swipes.
                state.lockedGestureAxis = null
            }
        }
    }

/**
 * Keeps all real pages resident in composition so horizontal page swipes perform
 * zero cold compositions, zero View/Canvas disposals, and pure GPU layer transforms.
 */
@Stable
internal class ResidentLoopPagerState(
    initialRealPage: Int,
    pageCount: Int
) {
    private val pageCountState = mutableIntStateOf(pageCount.coerceAtLeast(1))
    val pageCount: Int get() = pageCountState.intValue
    private val normalizedCount: Int get() = pageCountState.intValue

    private val clampedInitial = initialRealPage.coerceIn(0, pageCount.coerceAtLeast(1) - 1)
    internal val positionState = mutableFloatStateOf(clampedInitial.toFloat())
    val position: Float get() = positionState.floatValue
    var settledRealPage by mutableIntStateOf(clampedInitial)
        internal set
    var isAnimatingOrDragging by mutableStateOf(false)
        internal set
    internal var pageWidthPx: Float = 1f
    internal var dragStartPage: Int = clampedInitial
    internal var dragActive: Boolean = false
    internal var activeFlingTarget: Int? = null
    internal var interruptedFlingTarget: Int? = null
    internal var motionToken: Long = 0L
        private set
    internal var canScrollNow: () -> Boolean = { true }
    internal var lockedGestureAxis: PanelGestureAxis? = null

    val currentRealPage: Int by derivedStateOf {
        val raw = positionState.floatValue
        val count = pageCountState.intValue
        if (count <= 1 || !raw.isFinite()) 0 else Math.floorMod(raw.roundToInt(), count)
    }

    /**
     * Reflects real pager motion only (accepted horizontal drag or snap/navigation animation).
     * Never ORs raw `scrollableState.isScrollInProgress`, which briefly flips true when Compose's
     * horizontal scrollable enters a rejected vertical/diagonal touch and returns 0f delta,
     * falsely flickering `LocalPageViewportActive` while no page transition occurred.
     */
    val isScrollInProgress: Boolean
        get() = isAnimatingOrDragging

    internal fun releaseInterruptedDragIfIdle(): Boolean {
        if (!dragActive || scrollableState.isScrollInProgress) return false
        dragActive = false
        isAnimatingOrDragging = false
        return true
    }

    internal fun updatePageCount(newCount: Int) {
        val safe = newCount.coerceAtLeast(1)
        if (pageCountState.intValue == safe) return
        pageCountState.intValue = safe
        val clamped = settledRealPage.coerceIn(0, safe - 1)
        if (!isScrollInProgress) {
            normalizeSettled(clamped)
        } else {
            settledRealPage = clamped
        }
    }

    internal fun beginMotion(isDrag: Boolean, flingTarget: Int?): Long {
        val token = ++motionToken
        dragActive = isDrag
        activeFlingTarget = flingTarget
        if (!isDrag) interruptedFlingTarget = null
        isAnimatingOrDragging = true
        return token
    }

    internal fun finishMotionIfCurrent(token: Long) {
        if (motionToken == token) {
            val pos = positionState.floatValue
            val fractional = pos.isFinite() && abs(pos - pos.roundToInt()) > 0.001f
            // Preserve the interrupted fling target when cancelled mid-flight so the immediately
            // following drag anchors monotonically instead of reading null.
            if (activeFlingTarget != null && fractional) {
                interruptedFlingTarget = activeFlingTarget
            }
            dragActive = false
            activeFlingTarget = null
            isAnimatingOrDragging = false
        }
    }

    private fun canConsumeDelta(deltaPx: Float): Boolean {
        val validGeometry = normalizedCount > 1 && pageWidthPx.isFinite() && pageWidthPx > 0f
        if (!validGeometry || !deltaPx.isFinite()) return false
        // Once this pager owns an active drag, transient canScrollNow flickers must not freeze it mid-way.
        if (dragActive) return true
        return canScrollNow() && lockedGestureAxis != PanelGestureAxis.Vertical
    }

    val scrollableState = ScrollableState { deltaPx ->
        if (!canConsumeDelta(deltaPx)) return@ScrollableState 0f
        if (!dragActive) {
            val cur = positionState.floatValue
            val interruptedTarget = activeFlingTarget ?: interruptedFlingTarget
            interruptedFlingTarget = null
            beginMotion(isDrag = true, flingTarget = null)
            dragStartPage = resolveInterruptedDragAnchor(cur, settledRealPage, interruptedTarget, deltaPx)
        }
        val next = positionState.floatValue + deltaPx / pageWidthPx
        if (!next.isFinite()) return@ScrollableState 0f
        positionState.floatValue = next
        deltaPx
    }

    internal fun normalizeSettled(targetPage: Int) {
        val real = if (normalizedCount <= 1) 0 else Math.floorMod(targetPage, normalizedCount)
        motionToken++
        positionState.floatValue = real.toFloat()
        settledRealPage = real
        dragStartPage = real
        dragActive = false
        activeFlingTarget = null
        interruptedFlingTarget = null
        isAnimatingOrDragging = false
    }

    suspend fun animateToRealPage(targetReal: Int, direction: Int, animMs: Int) {
        if (normalizedCount <= 1) return
        scrollableState.scroll(MutatePriority.Default) {
            val rawPos = positionState.floatValue
            val curPos = if (rawPos.isFinite()) rawPos else settledRealPage.toFloat()
            val curBase = curPos.roundToInt()
            val step = resolveCircularStep(Math.floorMod(curBase, normalizedCount), targetReal, normalizedCount, direction)
            val targetVirtual = curBase + step
            val token = beginMotion(isDrag = false, flingTarget = targetVirtual)
            try {
                if (animMs <= 0 || abs(targetVirtual - curPos) < 0.0005f) {
                    positionState.floatValue = targetVirtual.toFloat()
                } else {
                    animate(
                        initialValue = curPos,
                        targetValue = targetVirtual.toFloat(),
                        initialVelocity = 0f,
                        animationSpec = resolvePagerSnapAnimationSpec(animMs)
                    ) { value, _ ->
                        if (value.isFinite()) positionState.floatValue = value
                    }
                }
                if (motionToken == token) normalizeSettled(targetVirtual)
            } finally {
                finishMotionIfCurrent(token)
            }
        }
    }

    internal suspend fun recoverIfUnsettled(animMs: Int) {
        when (
            resolveResidentPagerIdleRecovery(
                isScrollInProgress = isScrollInProgress,
                position = position,
                settledRealPage = settledRealPage,
                pageCount = pageCount,
                hasPendingFlags = dragActive || isAnimatingOrDragging || activeFlingTarget != null
            )
        ) {
            ResidentPagerIdleAction.NONE -> Unit
            ResidentPagerIdleAction.ANIMATE_TO_NEAREST -> {
                val pos = position
                val safeRounded = if (pos.isFinite()) pos.roundToInt() else settledRealPage
                val nearestReal = if (normalizedCount <= 1) 0 else Math.floorMod(safeRounded, normalizedCount)
                animateToRealPage(nearestReal, direction = 0, animMs = animMs)
            }
            ResidentPagerIdleAction.NORMALIZE_SETTLED -> {
                normalizeSettled(position.roundToInt())
            }
        }
    }
}

private class ResidentLoopPagerFlingBehavior(
    private val state: ResidentLoopPagerState,
    private val readAnimMs: () -> Int
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val curPos = state.positionState.floatValue.takeIf { it.isFinite() } ?: state.settledRealPage.toFloat()
        val wasDragging = state.dragActive
        val fractional = abs(curPos - curPos.roundToInt()) > 0.001f
        if (!wasDragging && !fractional && (!state.canScrollNow() || state.lockedGestureAxis == PanelGestureAxis.Vertical)) {
            return 0f
        }
        val width = state.pageWidthPx.takeIf { it.isFinite() && it > 0f } ?: 1f
        val safeVel = if (initialVelocity.isFinite()) initialVelocity else 0f
        val velPages = safeVel / width
        val target = when {
            !state.canScrollNow() && !wasDragging -> curPos.roundToInt()
            wasDragging -> resolveResidentSnapTarget(curPos, state.dragStartPage, velPages)
            else -> resolveResidentNonDragSnapTarget(curPos, velPages)
        }
        animateFlingToTarget(curPos, target, velPages, readAnimMs())
        return 0f
    }

    private suspend fun animateFlingToTarget(
        curPos: Float,
        target: Int,
        initialVelocityPages: Float,
        animMs: Int
    ) {
        val token = state.beginMotion(isDrag = false, flingTarget = target)
        try {
            if (animMs <= 0 || abs(target - curPos) < 0.0005f) {
                state.positionState.floatValue = target.toFloat()
            } else {
                animate(
                    initialValue = curPos,
                    targetValue = target.toFloat(),
                    initialVelocity = initialVelocityPages,
                    animationSpec = resolvePagerSnapAnimationSpec(animMs)
                ) { value, _ ->
                    if (value.isFinite()) state.positionState.floatValue = value
                }
            }
            if (state.motionToken == token) state.normalizeSettled(target)
        } finally {
            state.finishMotionIfCurrent(token)
        }
    }
}

@Composable
internal fun rememberResidentLoopPagerState(initialRealPage: Int, pageCount: Int): ResidentLoopPagerState {
    val normalizedCount = pageCount.coerceAtLeast(1)
    val state = remember {
        ResidentLoopPagerState(initialRealPage = initialRealPage, pageCount = normalizedCount)
    }
    SideEffect {
        state.updatePageCount(normalizedCount)
    }
    return state
}

@Composable
internal fun ResidentLoopPager(
    state: ResidentLoopPagerState,
    pageKey: (Int) -> Any,
    transition: PageTransition,
    pageSwitchMs: Int,
    userScrollEnabled: Boolean,
    modifier: Modifier = Modifier,
    pageCount: Int = state.pageCount,
    canScrollNow: () -> Boolean = { userScrollEnabled },
    pageContent: @Composable (realPageIndex: Int) -> Unit
) {
    SideEffect { state.canScrollNow = canScrollNow }
    val latestAnimMs by rememberUpdatedState(pageSwitchMs)
    val flingBehavior = remember(state) { ResidentLoopPagerFlingBehavior(state) { latestAnimMs } }
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val reverseDirection = ScrollableDefaults.reverseDirection(
        layoutDirection,
        Orientation.Horizontal,
        reverseScrolling = false
    )
    val density = LocalDensity.current.density

    LaunchedEffect(state) {
        snapshotFlow { state.isAnimatingOrDragging to state.scrollableState.isScrollInProgress }
            .collect { (moving, rawScrolling) ->
                if (rawScrolling) return@collect
                if (moving && !state.releaseInterruptedDragIfIdle()) return@collect
                try {
                    state.recoverIfUnsettled(latestAnimMs)
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }
    }

    val renderPageCount = pageCount.coerceAtLeast(1)
    Layout(
        content = {
            for (realIndex in 0 until renderPageCount) {
                key(pageKey(realIndex)) {
                    pageContent(realIndex)
                }
            }
        },
        modifier = modifier
            .clipToBounds()
            .residentPagerAxisLock(state)
            .scrollable(
                state = state.scrollableState,
                orientation = Orientation.Horizontal,
                enabled = userScrollEnabled && renderPageCount > 1,
                reverseDirection = reverseDirection,
                flingBehavior = flingBehavior
            )
    ) { measurables, constraints ->
        val width = constraints.maxWidth.coerceAtLeast(1)
        val height = constraints.maxHeight.coerceAtLeast(1)
        state.pageWidthPx = width.toFloat()
        val childConstraints = Constraints.fixed(width, height)
        val placeables = measurables.map { it.measure(childConstraints) }
        layout(width, height) {
            val pos = state.position
            val visibleSlots = resolveResidentVisiblePages(pos, placeables.size)
            val widthF = width.toFloat()
            val heightF = height.toFloat()
            for (i in placeables.indices) {
                val slot = visibleSlots.firstOrNull { it.realIndex == i }
                if (slot != null) {
                    placeables[i].placeWithLayer(0, 0, zIndex = slot.zIndex) {
                        applyPageTransitionAnimation(
                            transition = transition,
                            pageOffset = slot.pageOffset,
                            width = widthF,
                            height = heightF,
                            density = density,
                            isRtl = isRtl
                        )
                        translationX += resolveResidentPageTranslationX(slot.pageOffset, widthF, isRtl)
                    }
                } else {
                    placeables[i].place(width * 2, 0, zIndex = 0f)
                }
            }
        }
    }
}

internal fun shouldFlushPendingPagerPersist(
    pendingTruePage: Int?,
    boundVisibleTrueIndices: List<Int>,
    latestVisibleTrueIndices: List<Int>,
    boundRestoreGeneration: Long,
    currentRestoreGeneration: Long
): Boolean = pendingTruePage != null &&
    boundRestoreGeneration == currentRestoreGeneration &&
    latestVisibleTrueIndices == boundVisibleTrueIndices &&
    pendingTruePage in latestVisibleTrueIndices

@Composable
internal fun BindResidentLoopPagerReconciler(
    pagerState: ResidentLoopPagerState,
    initialLocalPage: Int,
    visibleTrueIndices: List<Int>,
    readRepositoryIndex: () -> Int?,
    readNavigation: () -> LoopPagerNavigation?,
    readAnimMs: () -> Int,
    onPersistTruePage: (Int) -> Unit,
    restoreGeneration: Long = 0L,
    readRestoreGeneration: () -> Long = { restoreGeneration }
) {
    val latestRepoIndex by rememberUpdatedState(readRepositoryIndex)
    val latestNav by rememberUpdatedState(readNavigation)
    val latestAnimMs by rememberUpdatedState(readAnimMs)
    val latestPersist by rememberUpdatedState(onPersistTruePage)
    val latestVisibleTrueIndices by rememberUpdatedState(visibleTrueIndices)
    val latestRestoreGeneration by rememberUpdatedState(readRestoreGeneration)
    val lastConsumedNavSequence = remember(pagerState, restoreGeneration) { longArrayOf(0L) }
    LaunchedEffect(pagerState, visibleTrueIndices.size, restoreGeneration) {
        val reconciler = ResidentLoopPagerReconciler(
            pageCount = pagerState.pageCount,
            initialRealPage = initialLocalPage,
            initialConsumedNavigationSequence = lastConsumedNavSequence[0]
        )
        var persistJob: Job? = null
        var navJob: Job? = null
        var pendingTruePage: Int? = null
        try {
            snapshotFlow {
                val repoIndex = latestRepoIndex() ?: return@snapshotFlow null
                val settled = pagerState.settledRealPage
                val scrolling = pagerState.isScrollInProgress
                val nav = latestNav()
                // Read position without subscribing so 120Hz drag frames never wake the reconciler.
                val (currentReal, pos) = Snapshot.withoutReadObservation {
                    pagerState.currentRealPage to pagerState.position
                }
                ResidentPagerReconcileInput(
                    repositoryIndex = repoIndex,
                    currentRealPage = currentReal,
                    position = pos,
                    settledRealPage = settled,
                    scrolling = scrolling,
                    navigation = nav
                )
            }.collect { input ->
                if (input == null) return@collect
                input.navigation?.let { nav ->
                    if (nav.sequence > lastConsumedNavSequence[0]) {
                        lastConsumedNavSequence[0] = nav.sequence
                    }
                }
                when (val decision = reconciler.reconcile(input)) {
                    is ResidentPagerDecision.Navigate -> {
                        persistJob?.cancel()
                        pendingTruePage = null
                        navJob?.cancel()
                        navJob = launch {
                            try {
                                pagerState.animateToRealPage(decision.targetReal, decision.direction, latestAnimMs())
                            } catch (_: CancellationException) {
                                currentCoroutineContext().ensureActive()
                            }
                        }
                    }
                    is ResidentPagerDecision.Persist -> {
                        latestVisibleTrueIndices.getOrNull(decision.realIndex)?.let { targetTrue ->
                            persistJob?.cancel()
                            pendingTruePage = targetTrue
                            persistJob = launch {
                                delay(280L)
                                if (pagerState.settledRealPage != decision.realIndex ||
                                    latestRestoreGeneration() != restoreGeneration
                                ) {
                                    if (pendingTruePage == targetTrue) pendingTruePage = null
                                    return@launch
                                }
                                pendingTruePage = null
                                latestPersist(targetTrue)
                            }
                        }
                    }
                    ResidentPagerDecision.CancelPendingPersist -> {
                        persistJob?.cancel()
                        pendingTruePage = null
                    }
                    null -> Unit
                }
            }
        } finally {
            navJob?.cancel()
            persistJob?.cancel()
            val pending = pendingTruePage
            if (shouldFlushPendingPagerPersist(
                    pendingTruePage = pending,
                    boundVisibleTrueIndices = visibleTrueIndices,
                    latestVisibleTrueIndices = latestVisibleTrueIndices,
                    boundRestoreGeneration = restoreGeneration,
                    currentRestoreGeneration = latestRestoreGeneration()
                )
            ) {
                latestPersist(pending!!)
            }
        }
    }
}
