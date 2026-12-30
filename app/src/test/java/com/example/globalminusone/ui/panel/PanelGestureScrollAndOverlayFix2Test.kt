package com.example.globalminusone.ui.panel

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.example.globalminusone.core.motion.SpringPhysics1D
import com.example.globalminusone.core.motion.SpringSample
import com.example.globalminusone.core.motion.panelSpringAngularFrequency
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.overlay.EdgeSwipeDecision
import com.example.globalminusone.service.overlay.EdgeSwipeStepEffect
import com.example.globalminusone.service.overlay.GestureMode
import com.example.globalminusone.service.overlay.PanelMotionController
import com.example.globalminusone.service.overlay.TriggerGesturePolicy
import com.example.globalminusone.service.overlay.TriggerSwipeDirection
import com.example.globalminusone.service.overlay.resolveAnchorDimensionsPx
import com.example.globalminusone.service.overlay.resolveBallSnapStep
import com.example.globalminusone.service.overlay.resolvePanelMotionFrame
import com.example.globalminusone.service.overlay.shouldAutoClosePanelDuringVisibilitySync
import com.example.globalminusone.service.overlay.shouldPreserveBallWindowPosition
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.cards.findTrackedSliderPointer
import com.example.globalminusone.ui.panel.cards.resolveHorizontalSliderPercent
import com.example.globalminusone.ui.panel.cards.resolveVerticalSliderPercent
import com.example.globalminusone.ui.panel.cards.sanitizeSliderPercent
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelSwipeAxisLock
import com.example.globalminusone.ui.panel.gesture.SafeNativeFlingBehavior
import com.example.globalminusone.ui.panel.gesture.ScrollGestureArbitrationTracker
import com.example.globalminusone.ui.panel.gesture.accumulateFiniteOffset
import com.example.globalminusone.ui.panel.gesture.classifySwipeAxis
import com.example.globalminusone.ui.panel.gesture.isMeasuredScrollable
import com.example.globalminusone.ui.panel.gesture.ownsVerticalScroll
import com.example.globalminusone.ui.panel.gesture.shouldInterruptAncestorScroll
import com.example.globalminusone.ui.panel.layout.LoopPagerNavigation
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerReconciler
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
import com.example.globalminusone.ui.panel.layout.ResidentPagerDecision
import com.example.globalminusone.ui.panel.layout.ResidentPagerReconcileInput
import com.example.globalminusone.ui.panel.layout.ViewportVisit
import com.example.globalminusone.ui.panel.layout.computePageTransitionSpec
import com.example.globalminusone.ui.panel.layout.resolveFreeCanvasViewportExtentPx
import com.example.globalminusone.ui.panel.layout.resolveResidentPageTranslationX
import com.example.globalminusone.ui.panel.layout.restoreSavedScrollOffset
import com.example.globalminusone.ui.panel.layout.shouldRestoreScrollableViewport
import com.example.globalminusone.ui.panel.shell.BOTTOM_DRAWER_HANDLE_HEIGHT_DP
import com.example.globalminusone.ui.panel.shell.BottomHandleAxisDecision
import com.example.globalminusone.ui.panel.shell.BottomHandleDragTracker
import com.example.globalminusone.ui.panel.shell.BottomHandleTermination
import com.example.globalminusone.ui.panel.shell.classifyBottomHandleDrag
import com.example.globalminusone.ui.panel.shell.resolveBottomHandleTermination
import com.example.globalminusone.ui.panel.shell.resolveBottomSlideDistancePx
import com.example.globalminusone.ui.panel.shell.resolvePanelSlideTranslation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 9.2a-fix2 real-touch behavioral regression suite covering:
 * - 120Hz same-ms batched velocity coalescing, micro-pause attenuation, and cross-gesture isolation
 * - Ancestor scroll interruption gating, 2D swipe axis lock, and leaked holdOwner self-healing
 * - Loop pager motionToken interruption isolation, async navigation sync, and RTL translation/transition mirroring
 * - FreeLayoutPage stable non-edit canvas height and single-ScrollState viewportRevision recovery
 * - 40-67 deg diagonal edge follow, pending action inward cancel, TOP/BOTTOM outward guard, slow-pull close,
 *   clamped spring overshoot instant settle, ball drag/snap protection, bottom handle hit area & slide ratio,
 *   and SubPanelNavigationController scope-change cleanup.
 */
class PanelGestureScrollAndOverlayFix2Test {

    @Test
    fun `native fling guard and unified 2D axis truth source preserve high-speed inertia and 45-degree agreement`() = runBlocking {
        var passedVelocity = 0f
        val native = object : androidx.compose.foundation.gestures.FlingBehavior {
            override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
                passedVelocity = initialVelocity
                return initialVelocity * 0.2f
            }
        }
        val fling = SafeNativeFlingBehavior(native)
        val scope = object : androidx.compose.foundation.gestures.ScrollScope {
            override fun scrollBy(pixels: Float) = pixels
        }
        // Consecutive taps/cancels (0f) never throttle a subsequent 120Hz flick, and non-finite inputs sanitize to 0f.
        assertEquals(0f, with(fling) { scope.performFling(0f) }, 0f)
        assertEquals(0f, with(fling) { scope.performFling(Float.NaN) }, 0f)
        val residual = with(fling) { scope.performFling(10_000f) }
        assertEquals(10_000f, passedVelocity, 0.01f)
        assertEquals(2_000f, residual, 0.01f)

        // Unified 2D axis truth source: 45-degree diagonal resolves identically across all three consumers.
        assertEquals(PanelGestureAxis.Vertical, classifySwipeAxis(20f, 20f, 16f))
        assertTrue(ownsVerticalScroll(20f, 20f, 16f, canScroll = true))
        assertTrue(shouldInterruptAncestorScroll(parentScrolling = true, dx = 20f, dy = 20f, touchSlopPx = 16f, childCanScrollInDirection = true))
        assertFalse(shouldInterruptAncestorScroll(parentScrolling = true, dx = 0f, dy = 40f, touchSlopPx = 16f, childCanScrollInDirection = false))

        // Unmeasured ScrollState.maxValue == Int.MAX_VALUE sentinel is never treated as measured overflow.
        assertFalse(isMeasuredScrollable(0))
        assertFalse(isMeasuredScrollable(Int.MAX_VALUE))
        assertTrue(isMeasuredScrollable(120))

        // ScrollGestureArbitrationTracker clears accumulation on multi-touch and survives 120Hz micro-jitter.
        val tracker = ScrollGestureArbitrationTracker(touchSlopPx = 16f)
        assertEquals(
            PanelGestureAxis.Vertical,
            tracker.observe(dx = 0f, dy = -24f, pressed = true, consumed = false, pointerCount = 1) { dy -> dy < 0f }
        )
        // Tiny 0.5px opposite tremor during 120Hz scroll must not drop vertical ownership.
        assertEquals(
            PanelGestureAxis.Vertical,
            tracker.observe(dx = 0f, dy = 0.5f, pressed = true, consumed = false, pointerCount = 1) { dy -> dy < 0f }
        )
        // Second finger drops ownership AND clears accumulated offset so lift doesn't replay stale travel.
        assertNull(
            tracker.observe(dx = 0f, dy = -10f, pressed = true, consumed = false, pointerCount = 2) { dy -> dy < 0f }
        )
        assertNull(
            tracker.observe(dx = 0f, dy = -4f, pressed = true, consumed = false, pointerCount = 1) { dy -> dy < 0f }
        )
    }

    @Test
    fun `ancestor scroll interruption ignores taps and horizontal swipes and holdOwner self-heals after missed cancel`() {
        // Idle parent is never interrupted.
        assertFalse(shouldInterruptAncestorScroll(parentScrolling = false, dx = 0f, dy = -60f, touchSlopPx = 16f))
        // Taps / micro-jitter below slop do not interrupt active parent scroll.
        assertFalse(shouldInterruptAncestorScroll(parentScrolling = true, dx = 2f, dy = -12f, touchSlopPx = 16f))
        // Horizontal page swipes across a container do not interrupt active parent scroll.
        assertFalse(shouldInterruptAncestorScroll(parentScrolling = true, dx = 80f, dy = -30f, touchSlopPx = 16f))
        // Dominant vertical scroll past slop interrupts active parent scroll cleanly.
        assertTrue(shouldInterruptAncestorScroll(parentScrolling = true, dx = 10f, dy = -30f, touchSlopPx = 16f))
        assertTrue(shouldInterruptAncestorScroll(parentScrolling = true, dx = 24f, dy = 24f, touchSlopPx = 16f))

        // 2D swipe axis lock: horizontal-dominant locks Horizontal; vertical or 45-deg locks Vertical.
        val lock = PanelSwipeAxisLock(touchSlopPx = 16f)
        assertNull(lock.observe(dx = 6f, dy = 4f))
        assertEquals(PanelGestureAxis.Horizontal, lock.observe(dx = 16f, dy = 8f))
        // Once locked, later vertical drift in same gesture does not flip axis.
        assertEquals(PanelGestureAxis.Horizontal, lock.observe(dx = 0f, dy = 80f))
        lock.reset()
        assertEquals(PanelGestureAxis.Vertical, lock.observe(dx = 14f, dy = 14f)) // 45 deg -> Vertical
        lock.reset()
        assertNull(lock.observe(Float.NaN, 50f))

        // holdOwner: overlapping epoch (200ms later) cannot steal; stale unconfirmed leak (>= 2500ms) self-heals;
        // actively acquired drag owner is NEVER stolen even past 2500ms.
        val ownership = PanelGestureOwnership()
        val leakedOwner = Any()
        val nextOwner = Any()
        assertTrue(ownership.claimHold(epoch = 1_000L, owner = leakedOwner))
        assertFalse(ownership.claimHold(epoch = 1_500L, owner = nextOwner))
        assertTrue(
            "Unconfirmed holdOwner leaked past STALE_HOLD_TIMEOUT_MS must self-heal on new touch",
            ownership.claimHold(epoch = 1_000L + PanelGestureOwnership.STALE_HOLD_TIMEOUT_MS, owner = nextOwner)
        )
        // Active drag owner in owners map cannot be stolen even after timeout.
        ownership.acquire(nextOwner, PanelGestureAxis.Both)
        val thirdOwner = Any()
        assertFalse(
            ownership.claimHold(
                epoch = 1_000L + PanelGestureOwnership.STALE_HOLD_TIMEOUT_MS * 3,
                owner = thirdOwner
            )
        )
        ownership.releaseAll(nextOwner)
        assertFalse(ownership.active)
        assertFalse(ownership.exclusiveVerticalActive)
        assertFalse(ownership.exclusiveHorizontalActive)
    }

    @Test
    fun `loop pager motionToken isolates interrupted drags vertical lock blocks raw delta reconciler preserves async nav direction and RTL mirrors translation`() {
        val state = ResidentLoopPagerState(initialRealPage = 0, pageCount = 3)
        state.pageWidthPx = 400f

        // 1. Vertical gesture axis lock rejects horizontal delta without starting drag.
        state.lockedGestureAxis = PanelGestureAxis.Vertical
        assertEquals(0f, state.scrollableState.dispatchRawDelta(120f), 0.001f)
        assertEquals(0f, state.position, 0.001f)
        assertFalse(state.dragActive)

        // 2. MotionToken isolation: old fling finishing after a new drag started must NOT clobber dragActive.
        state.lockedGestureAxis = PanelGestureAxis.Horizontal
        val oldFlingToken = state.beginMotion(isDrag = false, flingTarget = 1)
        assertEquals(1, state.activeFlingTarget)
        assertTrue(state.isAnimatingOrDragging)

        // New drag interrupts mid-flight.
        val consumed = state.scrollableState.dispatchRawDelta(80f)
        assertEquals(80f, consumed, 0.001f)
        assertTrue(state.dragActive)
        assertNull(state.activeFlingTarget)

        // Old fling's finally runs late with stale token -> MUST NOT clear new drag's state!
        state.finishMotionIfCurrent(oldFlingToken)
        assertTrue("Stale fling finally must not clear active drag", state.dragActive)
        assertTrue("Stale fling finally must not clear isAnimatingOrDragging", state.isAnimatingOrDragging)

        // Normal cancellation of an uninterrupted fling clears activeFlingTarget too.
        val cancelledFlingToken = state.beginMotion(isDrag = false, flingTarget = 2)
        assertEquals(2, state.activeFlingTarget)
        state.finishMotionIfCurrent(cancelledFlingToken)
        assertNull("Cancelled fling finally must clear activeFlingTarget", state.activeFlingTarget)
        assertFalse(state.dragActive)
        assertFalse(state.isAnimatingOrDragging)

        // 3. Reconciler synchronous pagerNavigation arriving 1 frame before async repoIdx preserves direction.
        val reconciler = ResidentLoopPagerReconciler(pageCount = 3, initialRealPage = 0)
        val nav = LoopPagerNavigation(sequence = 1L, realIndex = 2, direction = -1)
        val decision = reconciler.reconcile(
            ResidentPagerReconcileInput(
                repositoryIndex = 0, // still lagging 1 frame behind
                currentRealPage = 0,
                position = 0f,
                settledRealPage = 0,
                scrolling = false,
                navigation = nav
            )
        )
        assertEquals(ResidentPagerDecision.Navigate(targetReal = 2, direction = -1), decision)
        // Async repoIdx catch-up to 2 produces no redundant rebound navigation.
        assertNull(
            reconciler.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 2,
                    currentRealPage = 2,
                    position = 2f,
                    settledRealPage = 2,
                    scrolling = false,
                    navigation = nav
                )
            )
        )

        // 4. RTL translationX and transition spec mirror cleanly.
        assertEquals(-100f, resolveResidentPageTranslationX(0.25f, 400f, isRtl = false), 0.001f)
        assertEquals(+100f, resolveResidentPageTranslationX(0.25f, 400f, isRtl = true), 0.001f)
        val ltrStack = computePageTransitionSpec(PageTransition.STACK, 0.4f, 400f, 800f, 3f, isRtl = false)
        val rtlStack = computePageTransitionSpec(PageTransition.STACK, 0.4f, 400f, 800f, 3f, isRtl = true)
        assertEquals(-ltrStack.translationX, rtlStack.translationX, 0.001f)
        val ltrPage = computePageTransitionSpec(PageTransition.PAGE, 0.4f, 400f, 800f, 3f, isRtl = false)
        val rtlPage = computePageTransitionSpec(PageTransition.PAGE, 0.4f, 400f, 800f, 3f, isRtl = true)
        assertEquals(-ltrPage.rotationY, rtlPage.rotationY, 0.001f)
        assertEquals(1f - ltrPage.pivotFractionX, rtlPage.pivotFractionX, 0.001f)
    }

    @Test
    fun `free layout canvas height stays constant while viewing scroll and viewportRevision restores on single scrollState`() = runBlocking {
        // Non-edit viewing mode passes scrollValue = 0 -> canvas height never mutates with scroll offset.
        val heightAtTop = resolveFreeCanvasViewportExtentPx(
            baseCanvasHeightPx = 1800f,
            scrollValue = 0,
            viewportMaxHeightPx = 900f,
            isEditMode = false,
            overflowBottomClearancePx = 48f
        )
        assertEquals(1848f, heightAtTop, 0.01f)

        // Edit mode preserves scrollValue + viewport floor when dragging/shrinking below current scroll.
        val editFloor = resolveFreeCanvasViewportExtentPx(
            baseCanvasHeightPx = 1200f,
            scrollValue = 600,
            viewportMaxHeightPx = 900f,
            isEditMode = true,
            overflowBottomClearancePx = 48f
        )
        assertEquals(1500f, editFloor, 0.01f)

        // Advancing viewportRevision on a single preserved ScrollState instance triggers restore to 0 without recreation.
        val store = PageViewportStore()
        val mem = store.page("free-1")
        val sameScrollInstance = Any()
        val visit = ViewportVisit().apply {
            active = true
            restoreRevision = mem.restoreRevision
            observedScrollState = sameScrollInstance
        }
        assertFalse(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = mem.restoreRevision, scrollState = sameScrollInstance))

        store.syncRestoreGeneration(1L)
        val freshMem = store.page("free-1")
        assertTrue(
            "Revision bump must schedule restore even with identical ScrollState instance",
            shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = freshMem.restoreRevision, scrollState = sameScrollInstance)
        )
        var simulatedScrollValue = 420
        val restored = restoreSavedScrollOffset(
            readValue = { simulatedScrollValue },
            readMaxValue = { 1000 },
            isScrollInProgress = { false },
            scrollTo = { simulatedScrollValue = it },
            savedOffsetPx = freshMem.freeScrollPx
        )
        assertTrue(restored)
        assertEquals(0, simulatedScrollValue)
    }

    @Test
    fun `edge trigger 40-67 deg diagonal follow inward pending cancel top-bottom outward guard slow pull close and multi-anchor dimensions work coherently`() {
        val cfg = TriggerConfig(
            swipeLeftAction = GestureAction.RIGHT_OPEN_NOS,
            swipeRightAction = GestureAction.LEFT_OPEN_NOS,
            swipeUpAction = GestureAction.NONE,
            swipeDownAction = GestureAction.NONE,
            minimumSwipeDistanceDp = 48
        )

        // 1. 60-deg diagonal inward arc on LEFT bar (inwardPx = 12 >= 0.5*16 and >= 0.42*21 = 8.82) enters FollowPanel immediately.
        val diag60 = TriggerGesturePolicy.resolveEdgeSwipeDecision(
            position = TriggerPosition.LEFT,
            config = cfg,
            dx = 12f,
            dy = -21f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(EdgeSwipeDecision.FollowPanel(TriggerSwipeDirection.RIGHT, GestureAction.LEFT_OPEN_NOS), diag60)

        // Initial offset deduction is capped to touchSlop so late diagonal follow does not introduce dead zone.
        assertEquals(16f, TriggerGesturePolicy.resolveInitialDragStartProjectedPx(42f, 16f), 0.001f)
        assertEquals(12f, TriggerGesturePolicy.resolveInitialDragStartProjectedPx(12f, 16f), 0.001f)

        // 2. TOP and BOTTOM outward jitter must NEVER trigger FollowPanel.
        val bottomCfg = cfg.copy(
            swipeUpAction = GestureAction.BOTTOM_OPEN_NOS,
            swipeDownAction = GestureAction.BOTTOM_OPEN_NOS
        )
        assertEquals(
            EdgeSwipeDecision.Wait,
            TriggerGesturePolicy.resolveEdgeSwipeDecision(
                position = TriggerPosition.BOTTOM,
                config = bottomCfg,
                dx = 0f,
                dy = 28f, // outward downward on BOTTOM bar
                touchSlopPx = 16f,
                density = 2f
            )
        )
        assertEquals(
            EdgeSwipeDecision.Wait,
            TriggerGesturePolicy.resolveEdgeSwipeDecision(
                position = TriggerPosition.TOP,
                config = bottomCfg.copy(swipeUpAction = GestureAction.LEFT_OPEN_NOS),
                dx = 0f,
                dy = -28f, // outward upward on TOP bar
                touchSlopPx = 16f,
                density = 2f
            )
        )

        // 3. Curving inward while SWIPE_ACTION_PENDING cancels pending action and enters FollowPanel.
        val boundUpCfg = cfg.copy(swipeUpAction = GestureAction.NOTIFICATION)
        val curvedInward = TriggerGesturePolicy.resolvePendingSwipeActionUpdate(
            position = TriggerPosition.LEFT,
            config = boundUpCfg,
            pendingDirection = TriggerSwipeDirection.UP,
            pendingAction = GestureAction.NOTIFICATION,
            dx = 70f,
            dy = -60f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(EdgeSwipeDecision.FollowPanel(TriggerSwipeDirection.RIGHT, GestureAction.LEFT_OPEN_NOS), curvedInward)

        // Continuing upward past minimumSwipeDistanceDp completes pending action.
        val completedUp = TriggerGesturePolicy.resolvePendingSwipeActionUpdate(
            position = TriggerPosition.LEFT,
            config = boundUpCfg,
            pendingDirection = TriggerSwipeDirection.UP,
            pendingAction = GestureAction.NOTIFICATION,
            dx = 10f,
            dy = -100f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(EdgeSwipeDecision.TriggerAction(TriggerSwipeDirection.UP, GestureAction.NOTIFICATION), completedUp)

        // 4. Slow shallow pull gently released snaps closed (never opened by raw minimumDistanceDp).
        assertFalse(TriggerGesturePolicy.shouldSettleOpen(progress = 0.22f, velocityProgressPerSec = 0.05f, inwardDistancePx = 180f, minimumDistanceDp = 48, density = 3f))
        assertTrue(TriggerGesturePolicy.shouldSettleOpen(progress = 0.44f, velocityProgressPerSec = 0f, inwardDistancePx = 300f, minimumDistanceDp = 48, density = 3f))
        assertTrue(TriggerGesturePolicy.shouldSettleOpen(progress = 0.10f, velocityProgressPerSec = 1.4f, inwardDistancePx = 30f, minimumDistanceDp = 48, density = 3f))

        // 5. Multi-anchor follow dimensions match respective anchor geometry (LEFT sidebar vs BOTTOM full-width sheet).
        val theme = ThemeConfig(panelWidthPercent = 70, panelHeightPercent = 55)
        val (leftW, leftH) = resolveAnchorDimensionsPx(1080, 2400, theme, PanelAnchor.LEFT, 3f, 360f, false)
        val (bottomW, bottomH) = resolveAnchorDimensionsPx(1080, 2400, theme, PanelAnchor.BOTTOM, 3f, 360f, false)
        assertTrue("BOTTOM anchor width ($bottomW) should exceed LEFT sidebar width ($leftW)", bottomW > leftW)
        assertEquals(leftW, TriggerGesturePolicy.followExtent(TriggerSwipeDirection.RIGHT, leftW, 2400f, leftH), 0.5f)
        assertEquals(bottomH, TriggerGesturePolicy.followExtent(TriggerSwipeDirection.UP, bottomW, 2400f, bottomH), 0.5f)
    }

    @Test
    fun `spring overshoot settles immediately on boundary ball drag is protected and bottom handle matches slide distance`() {
        // 1. High-velocity open/close flick crossing clamped [0f, 1f] settles immediately instead of stalling 300ms.
        val spring = SpringPhysics1D(panelSpringAngularFrequency(240, closing = false))
        val overshootingOpen = spring.sample(startPosition = 0.7f, targetPosition = 1f, initialVelocity = 16f, elapsedSeconds = 0.06f)
        assertTrue("Test premise: high-velocity flick overshoots 1.0f analytically", overshootingOpen.position > 1f)
        assertFalse("Raw analytical sample has not yet decayed velocity", overshootingOpen.settled)
        val openFrame = resolvePanelMotionFrame(overshootingOpen, targetPosition = 1f, elapsedSec = 0.06f, maxSettleSeconds = 0.5f)
        assertTrue("Clamped open overshoot must settle immediately", openFrame.settled)
        assertEquals(1f, openFrame.progress, 0f)
        assertEquals(0f, openFrame.velocity, 0f)

        val overshootingClose = spring.sample(startPosition = 0.3f, targetPosition = 0f, initialVelocity = -16f, elapsedSeconds = 0.06f)
        assertTrue("Test premise: high-velocity close flick overshoots 0.0f analytically", overshootingClose.position < 0f)
        val closeFrame = resolvePanelMotionFrame(overshootingClose, targetPosition = 0f, elapsedSec = 0.06f, maxSettleSeconds = 0.5f)
        assertTrue("Clamped close overshoot must settle immediately", closeFrame.settled)
        assertEquals(0f, closeFrame.progress, 0f)

        // 2. Suspension ball snap settles immediately on crossing targetX and manual drag is protected from refresh teleport.
        val ballSpring = SpringPhysics1D(angularFrequency = 30f, positionTolerance = 0.5f, velocityTolerance = 10f)
        val ballOvershoot = ballSpring.sample(startPosition = 980f, targetPosition = 1000f, initialVelocity = 3200f, elapsedSeconds = 0.03f)
        assertTrue("Test premise: fast throw near edge overshoots targetX", ballOvershoot.position > 1000f)
        val snapStep = resolveBallSnapStep(startX = 980, targetX = 1000, sample = ballOvershoot)
        assertEquals(1000, snapStep.x)
        assertTrue(snapStep.settled)

        assertTrue(shouldPreserveBallWindowPosition(isSnapAnimating = false, isManuallyDragging = true))
        assertTrue(shouldPreserveBallWindowPosition(isSnapAnimating = true, isManuallyDragging = false))
        assertFalse(shouldPreserveBallWindowPosition(isSnapAnimating = false, isManuallyDragging = false))
        assertFalse(shouldAutoClosePanelDuringVisibilitySync(blacklistedOrAutoClose = true, panelVisibleNow = true, panelClosing = false, hasActiveEdgeDrag = true))
        assertTrue(shouldAutoClosePanelDuringVisibilitySync(blacklistedOrAutoClose = true, panelVisibleNow = true, panelClosing = false, hasActiveEdgeDrag = false))

        // 3. Bottom drawer handle: hit height >= 36dp, slide distance matches resolvePanelSlideTranslation 1:1,
        // 45-deg drag resolves START_DISMISS, and consumed UP restores instead of dismissing.
        assertTrue("Bottom handle hit target should be >= 36dp", BOTTOM_DRAWER_HANDLE_HEIGHT_DP >= 36)
        val liftedBottomBounds = PanelBounds(x = 0f, y = 1200f, width = 1080f, height = 1000f) // 200px bottom margin on 2400px screen
        val slideDistance = resolveBottomSlideDistancePx(liftedBottomBounds, screenHeightPx = 2400f)
        assertEquals(1200f, slideDistance, 0.01f)
        val (_, halfSlideY) = resolvePanelSlideTranslation(PanelAnchor.BOTTOM, 0.5f, liftedBottomBounds, 1080f, 2400f)
        assertEquals(slideDistance * 0.5f, halfSlideY, 0.01f)

        assertEquals(BottomHandleAxisDecision.START_DISMISS, classifyBottomHandleDrag(dx = 24f, dy = 24f, touchSlop = 16f))
        assertEquals(BottomHandleAxisDecision.START_DISMISS, classifyBottomHandleDrag(dx = 25f, dy = 24f, touchSlop = 16f))
        assertEquals(BottomHandleAxisDecision.YIELD_HORIZONTAL, classifyBottomHandleDrag(dx = 40f, dy = 24f, touchSlop = 16f))
        assertEquals(BottomHandleTermination.CANCEL_RESTORE, resolveBottomHandleTermination(pressed = false, eventType = PointerEventType.Release, isConsumed = true))

        val settles = mutableListOf<Pair<Boolean, Float>>()
        val tracker = BottomHandleDragTracker(
            startX = 100f, startY = 200f, touchSlop = 16f,
            tracker = VelocityTracker().apply { addPosition(0L, Offset(100f, 200f)) },
            panelHeightPx = slideDistance, density = 3f,
            onAcquireVertical = {}, onProgress = {}, onSettle = { c, v -> settles += c to v }
        )
        assertTrue(tracker.onSample(Offset(124f, 224f), 20L, pressed = true, eventType = PointerEventType.Move))
        assertTrue(tracker.dragging)
        // Consumed release (ACTION_CANCEL) must restore rather than dismiss.
        assertFalse(tracker.onSample(Offset(124f, 650f), 40L, pressed = false, eventType = PointerEventType.Release, isConsumed = true))
        assertEquals(listOf(false to 0f), settles)
    }

    @Test
    fun `subPanelNavigationController clears editingSubPanelId overlayPortal and callbacks on applySession and reconcileActiveScope`() {
        val state = GlobalMinusOneState(
            subPanels = listOf(
                SubPanelConfig(id = "sub-1", name = "子面板1"),
                SubPanelConfig(id = "sub-2", name = "子面板2")
            ),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页"),
                PageConfig(id = "sub-1-p1", name = "子页1", subPanelId = "sub-1"),
                PageConfig(id = "sub-2-p1", name = "子页2", subPanelId = "sub-2")
            ),
            advancedConfig = AdvancedConfig(
                panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                lockedOpenPageId = "sub-2-p1"
            ),
            currentPageIndex = 0
        )
        val repository = MinusOneRepository(MemoryPreferences())
        assertTrue(repository.importConfigCodeResult(ConfigurationCodec.encode(state)).isSuccess)
        val portal = PanelOverlayPortalState()
        var scopeWillChangeCalls = 0
        val nav = SubPanelNavigationController(
            repository = repository,
            overlayPortal = portal,
            onScopeWillChange = { scopeWillChangeCalls++ },
            clockMs = { 10_000L }
        )

        // 1. applySession changing stack clears editingSubPanelId, portal, and fires onScopeWillChange.
        assertTrue(nav.openSubPanelEditor("sub-1"))
        portal.upsert("popup-1") {}
        nav.applySession(ActivePanelSession(boundSubPanelId = "sub-1", rootMode = true))
        assertNull(nav.editingSubPanelId)
        assertFalse(portal.hasEntries)
        assertEquals(1, scopeWillChangeCalls)

        // 2. reconcileActiveScope changing stack (locked page in sub-2) clears editingSubPanelId, portal, and fires onScopeWillChange.
        nav.applySession(ActivePanelSession()) // clears sessionRoot -> reconciles to sub-2
        assertEquals("sub-2", nav.stack.currentId)
        nav.open("sub-2", "sub-1")
        assertTrue(nav.openSubPanelEditor("sub-1"))
        portal.upsert("popup-2") {}
        val callsBeforeReconcile = scopeWillChangeCalls
        nav.reconcileActiveScope(applyLocked = true)
        assertEquals("sub-2", nav.stack.currentId)
        assertNull("reconcileActiveScope scope switch must clear editingSubPanelId", nav.editingSubPanelId)
        assertFalse("reconcileActiveScope scope switch must clear overlayPortal", portal.hasEntries)
        assertEquals(callsBeforeReconcile + 1, scopeWillChangeCalls)
        assertNotNull(nav.activeSubPanel(repository.state.value.subPanels))

        // 3. pruneMissing changing scope must clear overlayPortal, fire onScopeWillChange BEFORE stack mutates,
        // and clear editingSubPanelId even when editingSubPanelId points to a still-valid sibling sub-panel.
        var stackInPruneCallback: String? = "UNSET"
        var portalEmptyInPruneCallback = false
        val orderedPortal = PanelOverlayPortalState()
        lateinit var orderedNav: SubPanelNavigationController
        orderedNav = SubPanelNavigationController(
            repository = repository,
            overlayPortal = orderedPortal,
            onScopeWillChange = {
                stackInPruneCallback = orderedNav.stack.currentId
                portalEmptyInPruneCallback = !orderedPortal.hasEntries
            },
            clockMs = { 10_000L }
        )
        orderedNav.open("", "sub-2")
        orderedNav.open("sub-2", "sub-1")
        assertTrue(orderedNav.openSubPanelEditor("sub-2")) // sibling remains valid
        orderedPortal.upsert("popup-ordered") {}
        stackInPruneCallback = "UNSET"
        portalEmptyInPruneCallback = false
        orderedNav.pruneMissing(validIds = setOf("sub-2")) // sub-1 removed -> scope changes from sub-1 to sub-2
        assertEquals("onScopeWillChange must observe old stack before mutation", "sub-1", stackInPruneCallback)
        assertTrue("overlayPortal must be cleared before onScopeWillChange", portalEmptyInPruneCallback)
        assertEquals("sub-2", orderedNav.stack.currentId)
        assertNull("scopeChanged in pruneMissing must clear editingSubPanelId even for valid sibling", orderedNav.editingSubPanelId)
        assertFalse(orderedPortal.hasEntries)

        // 4. pruneMissing when scope does NOT change preserves valid editingSubPanelId and skips onScopeWillChange.
        assertTrue(orderedNav.openSubPanelEditor("sub-2"))
        stackInPruneCallback = "UNSET"
        orderedNav.pruneMissing(validIds = setOf("sub-2"))
        assertEquals("UNSET", stackInPruneCallback)
        assertEquals("sub-2", orderedNav.editingSubPanelId)
    }

    @Test
    fun `edge swipe state machine holds SWIPE_ACTION_PENDING across frames supports inward curve cancel and continuous completion on all four edges`() {
        val sideCfg = TriggerConfig(
            swipeLeftAction = GestureAction.RIGHT_OPEN_NOS,
            swipeRightAction = GestureAction.LEFT_OPEN_NOS,
            swipeUpAction = GestureAction.NOTIFICATION,
            swipeDownAction = GestureAction.BACK,
            minimumSwipeDistanceDp = 48
        )
        val topBottomCfg = TriggerConfig(
            swipeLeftAction = GestureAction.BACK,
            swipeRightAction = GestureAction.RECENT,
            swipeUpAction = GestureAction.BOTTOM_OPEN_NOS,
            swipeDownAction = GestureAction.LEFT_OPEN_NOS,
            minimumSwipeDistanceDp = 48
        )

        // 1. LEFT bar: CLICK_WAITING -> SWIPE_ACTION_PENDING (multi-frame!) -> curve inward -> FOLLOW_PANEL_DRAG.
        var step = TriggerGesturePolicy.stepEdgeSwipeMove(
            currentMode = GestureMode.CLICK_WAITING,
            pendingDirection = TriggerSwipeDirection.RIGHT,
            pendingAction = GestureAction.NONE,
            position = TriggerPosition.LEFT,
            config = sideCfg,
            dx = 0f,
            dy = -10f, // within touchSlop=16 -> stays CLICK_WAITING so tap/long-press remain intact
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(GestureMode.CLICK_WAITING, step.nextMode)
        assertEquals(EdgeSwipeStepEffect.None, step.effect)
        assertTrue(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = true,
                isTouched = true,
                hasMoved = false,
                gestureMode = step.nextMode,
                triggerWay = TriggerWay.SLIDE,
                action = GestureAction.HOME
            )
        )

        step = TriggerGesturePolicy.stepEdgeSwipeMove(
            currentMode = step.nextMode,
            pendingDirection = step.pendingDirection,
            pendingAction = step.pendingAction,
            position = TriggerPosition.LEFT,
            config = sideCfg,
            dx = 0f,
            dy = -30f, // crosses slop=16, below minSwipe=96 -> enters SWIPE_ACTION_PENDING without firing
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, step.nextMode)
        assertEquals(TriggerSwipeDirection.UP, step.pendingDirection)
        assertEquals(GestureAction.NOTIFICATION, step.pendingAction)
        assertEquals(EdgeSwipeStepEffect.None, step.effect)
        assertFalse(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = true,
                isTouched = true,
                hasMoved = true,
                gestureMode = step.nextMode,
                triggerWay = TriggerWay.SLIDE,
                action = GestureAction.HOME
            )
        )

        // Intermediate frame still climbing UP below threshold stays SWIPE_ACTION_PENDING.
        step = TriggerGesturePolicy.stepEdgeSwipeMove(
            currentMode = step.nextMode,
            pendingDirection = step.pendingDirection,
            pendingAction = step.pendingAction,
            position = TriggerPosition.LEFT,
            config = sideCfg,
            dx = 12f,
            dy = -55f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, step.nextMode)
        assertEquals(EdgeSwipeStepEffect.None, step.effect)

        // Curving strongly inward cancels SWIPE_ACTION_PENDING and transitions smoothly into FollowPanel.
        step = TriggerGesturePolicy.stepEdgeSwipeMove(
            currentMode = step.nextMode,
            pendingDirection = step.pendingDirection,
            pendingAction = step.pendingAction,
            position = TriggerPosition.LEFT,
            config = sideCfg,
            dx = 60f,
            dy = -55f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(GestureMode.FOLLOW_PANEL_DRAG, step.nextMode)
        assertEquals(GestureAction.NONE, step.pendingAction)
        assertEquals(
            EdgeSwipeStepEffect.StartFollowPanel(TriggerSwipeDirection.RIGHT, GestureAction.LEFT_OPEN_NOS),
            step.effect
        )

        // 2. LEFT bar continuous completion: CLICK_WAITING -> SWIPE_ACTION_PENDING -> SWIPE_ACTION_TRIGGERED.
        var upStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            GestureMode.CLICK_WAITING, TriggerSwipeDirection.RIGHT, GestureAction.NONE,
            TriggerPosition.LEFT, sideCfg, dx = 0f, dy = -32f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, upStep.nextMode)
        upStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            upStep.nextMode, upStep.pendingDirection, upStep.pendingAction,
            TriggerPosition.LEFT, sideCfg, dx = 8f, dy = -70f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, upStep.nextMode)
        assertEquals(EdgeSwipeStepEffect.None, upStep.effect)
        upStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            upStep.nextMode, upStep.pendingDirection, upStep.pendingAction,
            TriggerPosition.LEFT, sideCfg, dx = 10f, dy = -100f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_TRIGGERED, upStep.nextMode)
        assertEquals(
            EdgeSwipeStepEffect.TriggerAction(TriggerSwipeDirection.UP, GestureAction.NOTIFICATION),
            upStep.effect
        )

        // 3. Single-frame fast swipe past minSwipe still triggers immediately without 1-frame lag.
        val fastStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            GestureMode.CLICK_WAITING, TriggerSwipeDirection.RIGHT, GestureAction.NONE,
            TriggerPosition.LEFT, sideCfg, dx = 4f, dy = -120f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_TRIGGERED, fastStep.nextMode)
        assertEquals(
            EdgeSwipeStepEffect.TriggerAction(TriggerSwipeDirection.UP, GestureAction.NOTIFICATION),
            fastStep.effect
        )

        // 4. RIGHT bar: DOWN pending -> curve inward LEFT -> FollowPanel(LEFT, RIGHT_OPEN_NOS).
        var rightStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            GestureMode.CLICK_WAITING, TriggerSwipeDirection.LEFT, GestureAction.NONE,
            TriggerPosition.RIGHT, sideCfg, dx = 0f, dy = 36f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, rightStep.nextMode)
        assertEquals(TriggerSwipeDirection.DOWN, rightStep.pendingDirection)
        rightStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            rightStep.nextMode, rightStep.pendingDirection, rightStep.pendingAction,
            TriggerPosition.RIGHT, sideCfg, dx = -60f, dy = 50f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.FOLLOW_PANEL_DRAG, rightStep.nextMode)
        assertEquals(
            EdgeSwipeStepEffect.StartFollowPanel(TriggerSwipeDirection.LEFT, GestureAction.RIGHT_OPEN_NOS),
            rightStep.effect
        )

        // 5. TOP bar: LEFT pending -> curve inward DOWN -> FollowPanel(DOWN, LEFT_OPEN_NOS).
        var topStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            GestureMode.CLICK_WAITING, TriggerSwipeDirection.DOWN, GestureAction.NONE,
            TriggerPosition.TOP, topBottomCfg, dx = -36f, dy = 0f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, topStep.nextMode)
        assertEquals(TriggerSwipeDirection.LEFT, topStep.pendingDirection)
        topStep = TriggerGesturePolicy.stepEdgeSwipeMove(
            topStep.nextMode, topStep.pendingDirection, topStep.pendingAction,
            TriggerPosition.TOP, topBottomCfg, dx = -50f, dy = 60f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.FOLLOW_PANEL_DRAG, topStep.nextMode)
        assertEquals(
            EdgeSwipeStepEffect.StartFollowPanel(TriggerSwipeDirection.DOWN, GestureAction.LEFT_OPEN_NOS),
            topStep.effect
        )

        // 6. BOTTOM bar: RIGHT pending -> curve inward UP -> FollowPanel(UP, BOTTOM_OPEN_NOS);
        // continuing RIGHT triggers RECENT_APPS.
        var bottomCurve = TriggerGesturePolicy.stepEdgeSwipeMove(
            GestureMode.CLICK_WAITING, TriggerSwipeDirection.UP, GestureAction.NONE,
            TriggerPosition.BOTTOM, topBottomCfg, dx = 36f, dy = 0f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, bottomCurve.nextMode)
        assertEquals(TriggerSwipeDirection.RIGHT, bottomCurve.pendingDirection)
        bottomCurve = TriggerGesturePolicy.stepEdgeSwipeMove(
            bottomCurve.nextMode, bottomCurve.pendingDirection, bottomCurve.pendingAction,
            TriggerPosition.BOTTOM, topBottomCfg, dx = 50f, dy = -60f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.FOLLOW_PANEL_DRAG, bottomCurve.nextMode)
        assertEquals(
            EdgeSwipeStepEffect.StartFollowPanel(TriggerSwipeDirection.UP, GestureAction.BOTTOM_OPEN_NOS),
            bottomCurve.effect
        )

        var bottomComplete = TriggerGesturePolicy.stepEdgeSwipeMove(
            GestureMode.CLICK_WAITING, TriggerSwipeDirection.UP, GestureAction.NONE,
            TriggerPosition.BOTTOM, topBottomCfg, dx = 40f, dy = 0f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_PENDING, bottomComplete.nextMode)
        bottomComplete = TriggerGesturePolicy.stepEdgeSwipeMove(
            bottomComplete.nextMode, bottomComplete.pendingDirection, bottomComplete.pendingAction,
            TriggerPosition.BOTTOM, topBottomCfg, dx = 104f, dy = -8f, touchSlopPx = 16f, density = 2f
        )
        assertEquals(GestureMode.SWIPE_ACTION_TRIGGERED, bottomComplete.nextMode)
        assertEquals(
            EdgeSwipeStepEffect.TriggerAction(TriggerSwipeDirection.RIGHT, GestureAction.RECENT),
            bottomComplete.effect
        )
    }

    @Test
    fun `non-finite float defense prevents NaN propagation crashes and slider primary pointer loss never falls back to secondary finger`() {
        // 1. SpringPhysics1D & PanelMotionController never emit NaN.
        val spring = SpringPhysics1D(Float.NaN)
        val nanSample = spring.sample(Float.NaN, 1f, Float.NaN, 0.05f)
        assertTrue(nanSample.position.isFinite())
        assertTrue(nanSample.velocity.isFinite())
        assertTrue(nanSample.settled)

        val nanFrame = resolvePanelMotionFrame(
            sample = SpringSample(Float.NaN, Float.NaN, settled = false),
            targetPosition = 1f,
            elapsedSec = 0.05f,
            maxSettleSeconds = 0.5f
        )
        assertEquals(1f, nanFrame.progress, 0f)
        assertEquals(0f, nanFrame.velocity, 0f)
        assertTrue(nanFrame.settled)

        val nanTargetFrame = resolvePanelMotionFrame(
            sample = SpringSample(0.5f, 1f, settled = false),
            targetPosition = Float.NaN,
            elapsedSec = Float.NaN,
            maxSettleSeconds = 0.5f
        )
        assertEquals(0f, nanTargetFrame.progress, 0f)
        assertTrue(nanTargetFrame.settled)

        val emittedProgress = mutableListOf<Float>()
        val motion = PanelMotionController { emittedProgress += it }
        motion.snapTo(Float.NaN)
        assertEquals(0f, motion.currentProgress, 0f)
        assertEquals(listOf(0f), emittedProgress)
        var ended = false
        motion.animateTo(
            target = Float.NaN,
            initialVelocity = Float.NaN,
            animationDurationMs = 0,
            closing = true,
            onEnd = { ended = true }
        )
        assertTrue(ended)
        assertEquals(0f, motion.currentProgress, 0f)

        // 2. SuspensionBallSnapController settles cleanly on NaN/Infinity sample instead of throwing in roundToInt().
        val nanBallStep = resolveBallSnapStep(startX = 0, targetX = 1000, sample = SpringSample(Float.NaN, 0f, false))
        assertEquals(1000, nanBallStep.x)
        assertTrue(nanBallStep.settled)
        val infBallStep = resolveBallSnapStep(startX = 0, targetX = 1000, sample = SpringSample(Float.POSITIVE_INFINITY, 0f, false))
        assertEquals(1000, infBallStep.x)
        assertTrue(infBallStep.settled)

        // 3. SystemSliderCards NaN sanitization and strict primary-pointer lookup (no secondary finger fallback).
        assertEquals(42f, sanitizeSliderPercent(Float.NaN, fallback = 42f), 0f)
        assertEquals(0f, sanitizeSliderPercent(Float.POSITIVE_INFINITY), 0f)
        assertEquals(50f, resolveHorizontalSliderPercent(Float.NaN, trackWidthPx = 300, thumbRadiusPx = 16f, fallback = 50f), 0f)
        assertEquals(35f, resolveVerticalSliderPercent(Float.NaN, trackHeightPx = 300, fallback = 35f), 0f)
        assertEquals(100f, resolveVerticalSliderPercent(0f, trackHeightPx = 300), 0.01f)
        assertEquals(0f, resolveVerticalSliderPercent(300f, trackHeightPx = 300), 0.01f)

        val secondaryOnlyChanges = listOf(20L to "secondary-finger")
        assertNull(
            "Losing primary slider pointer must return null instead of hijacking secondary finger",
            findTrackedSliderPointer(secondaryOnlyChanges, trackedId = 10L) { it.first }
        )
        assertEquals(
            20L to "secondary-finger",
            findTrackedSliderPointer(secondaryOnlyChanges, trackedId = 20L) { it.first }
        )

        // 4. PanelScrollRouting finite offset accumulator resists NaN/Infinity poisoning.
        var accY = 0f
        accY = accumulateFiniteOffset(accY, -10f)
        accY = accumulateFiniteOffset(accY, Float.NaN)
        accY = accumulateFiniteOffset(accY, Float.POSITIVE_INFINITY)
        accY = accumulateFiniteOffset(accY, -14f)
        assertEquals(-24f, accY, 0.001f)
        assertTrue(shouldInterruptAncestorScroll(parentScrolling = true, dx = 2f, dy = accY, touchSlopPx = 16f))

        // 5. PanelAnchorPresentation slide translation & bottom handle resist NaN.
        val bounds = PanelBounds(x = 0f, y = 1200f, width = 1080f, height = 1000f)
        val (tx, ty) = resolvePanelSlideTranslation(PanelAnchor.BOTTOM, Float.NaN, bounds, 1080f, 2400f)
        assertTrue(tx.isFinite() && ty.isFinite())
        val progressLog = mutableListOf<Float>()
        val handleTracker = BottomHandleDragTracker(
            startX = 100f, startY = 200f, touchSlop = 16f,
            tracker = VelocityTracker().apply { addPosition(0L, Offset(100f, 200f)) },
            panelHeightPx = 1200f, density = 3f,
            onAcquireVertical = {}, onProgress = { progressLog += it }, onSettle = { _, _ -> }
        )
        assertTrue(handleTracker.onSample(Offset(Float.NaN, Float.NaN), 10L, pressed = true, eventType = PointerEventType.Move))
        assertTrue(progressLog.isEmpty())
    }
}
