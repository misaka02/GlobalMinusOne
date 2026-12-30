package com.example.globalminusone.ui.panel

import android.os.IBinder
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.overlay.BallGesturePhase
import com.example.globalminusone.service.overlay.BallLongPressTransition
import com.example.globalminusone.service.overlay.EdgeSwipeStepEffect
import com.example.globalminusone.service.overlay.EdgeTriggerDetachRecovery
import com.example.globalminusone.service.overlay.GestureMode
import com.example.globalminusone.service.overlay.PanelInputHost
import com.example.globalminusone.service.overlay.PanelKeyInputController
import com.example.globalminusone.service.overlay.PanelMotionController
import com.example.globalminusone.service.overlay.SidePullTriggerPolicy
import com.example.globalminusone.service.overlay.SuspensionBallGestureState
import com.example.globalminusone.service.overlay.TriggerGesturePolicy
import com.example.globalminusone.service.overlay.TriggerSwipeDirection
import com.example.globalminusone.service.overlay.resolveEdgeTriggerAlpha
import com.example.globalminusone.service.overlay.resolveMotionStartVelocity
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.cards.SliderScrubPhase
import com.example.globalminusone.ui.panel.cards.SliderScrubTracker
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.ScrollGestureArbitrationTracker
import com.example.globalminusone.ui.panel.gesture.classifySwipeAxis
import com.example.globalminusone.ui.panel.gesture.isMeasuredScrollable
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import com.example.globalminusone.ui.panel.gesture.shouldInterruptAncestorScroll
import com.example.globalminusone.ui.panel.layout.LoopPagerNavigation
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerReconciler
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
import com.example.globalminusone.ui.panel.layout.ResidentPagerReconcileInput
import com.example.globalminusone.ui.panel.layout.resolveResidentNonDragSnapTarget
import com.example.globalminusone.ui.panel.layout.restoreSavedScrollOffset
import com.example.globalminusone.ui.panel.layout.shouldRequestLinearViewportRestore
import com.example.globalminusone.ui.panel.shell.BottomHandleAxisDecision
import com.example.globalminusone.ui.panel.shell.BottomHandleDragTracker
import com.example.globalminusone.ui.panel.shell.BottomHandleTermination
import com.example.globalminusone.ui.panel.shell.classifyBottomHandleDrag
import com.example.globalminusone.ui.panel.shell.resolveBottomHandleTermination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 9.2a-fix4 real-device timing behavioral regression suite covering:
 * - Pager mid-flight fling interruption target retention, non-drag 0.38..0.62 snap direction,
 *   active drag resilience to transient canScrollNow flickers, and reconciler sequence continuity
 * - Viewport restore filtering Int.MAX_VALUE sentinel and Linear SideEffect scroll guard
 * - Horizontal & vertical slider axis yield, consumed-move abort, and short-drag tap-jump prevention
 * - Host key dispatch letting Compose children consume ESC/BACK before panel close fallback
 * - Edge trigger UP recovery, thumb-lift micro-rebound guard at high progress, TOP/BOTTOM symmetry, touch alpha
 * - Bottom drawer handle diagonal tolerance, dynamic height updates, and Move-lift settlement
 * - PanelMotionController zero-velocity non-rebound & re-entrant frame callback deduplication
 * - Suspension ball delayed single-tap under double-tap mode, double-tap swipe lock, mouse-exit touch reset
 * - P2-A closures: EdgeTriggerDetachRecovery failed reconcile non-throttling & SubPanel LAST_VISITED restore.
 */
class Step92aFix4InteractionOverhaulTest {

    @Test
    fun `loop pager preserves interrupted fling target settles 0_38 to 0_62 to nearest page and ignores stale nav on restart`() {
        // 1. Mid-flight fling cancelled before drag starts retains interruptedFlingTarget so next drag anchors monotonically.
        val pager = ResidentLoopPagerState(initialRealPage = 0, pageCount = 3)
        pager.pageWidthPx = 400f
        val flingToken = pager.beginMotion(isDrag = false, flingTarget = 1)
        pager.positionState.floatValue = 0.42f
        pager.finishMotionIfCurrent(flingToken) // simulates Compose cancelling performFling before dispatchRawDelta
        assertNull(pager.activeFlingTarget)
        assertEquals(1, pager.interruptedFlingTarget)

        // Continuing forward drag from 0.42 must anchor on floor(0.42)=0 (not round(0.42) or stale).
        assertEquals(40f, pager.scrollableState.dispatchRawDelta(40f), 0.01f)
        assertTrue(pager.dragActive)
        assertEquals(0, pager.dragStartPage)
        assertNull(pager.interruptedFlingTarget)

        // 2. Active drag continues smoothly even if canScrollNow transiently flickers false mid-drag.
        pager.canScrollNow = { false }
        assertEquals(40f, pager.scrollableState.dispatchRawDelta(40f), 0.01f)
        assertEquals(0.62f, pager.position, 0.01f)
        pager.normalizeSettled(1)

        // 3. Non-drag settle across 0.38..0.62 always snaps to nearest page (never inverted!).
        assertEquals(0, resolveResidentNonDragSnapTarget(0.45f, velocityPagesPerSec = 0f))
        assertEquals(1, resolveResidentNonDragSnapTarget(0.55f, velocityPagesPerSec = 0f))
        assertEquals(1, resolveResidentNonDragSnapTarget(0.45f, velocityPagesPerSec = 1.5f))
        assertEquals(0, resolveResidentNonDragSnapTarget(0.55f, velocityPagesPerSec = -1.5f))

        // 4. updatePageCount shrinks/grows without rebuilding state.
        pager.updatePageCount(4)
        assertEquals(4, pager.pageCount)
        assertEquals(1, pager.settledRealPage)
        pager.updatePageCount(1)
        assertEquals(1, pager.pageCount)
        assertEquals(0, pager.settledRealPage)

        // 5. Reconciler seeded with last consumed navigation sequence never replays old nav after restart.
        val staleNav = LoopPagerNavigation(sequence = 7L, realIndex = 2, direction = 1)
        val restarted = ResidentLoopPagerReconciler(
            pageCount = 3,
            initialRealPage = 1,
            initialConsumedNavigationSequence = staleNav.sequence
        )
        assertNull(
            restarted.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 1,
                    currentRealPage = 1,
                    position = 1f,
                    settledRealPage = 1,
                    scrolling = false,
                    navigation = staleNav
                )
            )
        )
    }

    @Test
    fun `viewport restore ignores Int_MAX_VALUE sentinel and Linear SideEffect never yanks active scroll`() = runBlocking {
        // Int.MAX_VALUE unmeasured sentinel must not be treated as measured scroll range.
        assertFalse(isMeasuredScrollable(Int.MAX_VALUE))
        assertFalse(shouldEnableChildHorizontalScroll(allowed = true, maxValue = Int.MAX_VALUE))
        assertTrue(shouldEnableChildHorizontalScroll(allowed = true, maxValue = 240))

        var scrolledTo: Int? = null
        val restoredUnmeasured = restoreSavedScrollOffset(
            readValue = { 0 },
            readMaxValue = { Int.MAX_VALUE },
            isScrollInProgress = { false },
            scrollTo = { scrolledTo = it },
            savedOffsetPx = 300,
            maxWaitMs = 0L
        )
        assertFalse("Unmeasured Int.MAX_VALUE maxValue must not commit premature scrollTo", restoredUnmeasured)
        assertNull(scrolledTo)

        // Linear SideEffect must skip requestScrollToItem when user is already scrolling.
        assertFalse(shouldRequestLinearViewportRestore(needsRestore = true, isScrollInProgress = true))
        assertTrue(shouldRequestLinearViewportRestore(needsRestore = true, isScrollInProgress = false))
        assertFalse(shouldRequestLinearViewportRestore(needsRestore = false, isScrollInProgress = false))
    }

    @Test
    fun `sliders yield cleanly to cross-axis page scrolling abort on consumed move and block accidental tap-jump`() {
        // Horizontal slider: 31-deg vertical page scroll (dx=6, dy=10 -> then dx=10, dy=20) must YIELD, never scrub.
        val horiz = SliderScrubTracker(isVertical = false, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.WAITING, horiz.observeMove(dx = 6f, dy = 10f, isConsumed = false))
        assertEquals(SliderScrubPhase.YIELDED, horiz.observeMove(dx = 10f, dy = 20f, isConsumed = false))
        assertFalse(horiz.shouldTapJumpOnRelease(dx = 10f, dy = 20f, cancelled = false))

        // Horizontal slider: deliberate horizontal drag starts scrubbing.
        val horizScrub = SliderScrubTracker(isVertical = false, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.SCRUBBING, horizScrub.observeMove(dx = 18f, dy = 4f, isConsumed = false))

        // Consumed MOVE while waiting immediately yields (never fights child/ancestor).
        val consumedHoriz = SliderScrubTracker(isVertical = false, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.YIELDED, consumedHoriz.observeMove(dx = 18f, dy = 0f, isConsumed = true))

        // Short vertical lift beyond touchSlop must not tap-jump on release.
        val shortVerticalLift = SliderScrubTracker(isVertical = false, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertFalse(shortVerticalLift.shouldTapJumpOnRelease(dx = 2f, dy = 18f, cancelled = false))
        assertTrue(shortVerticalLift.shouldTapJumpOnRelease(dx = 2f, dy = 3f, cancelled = false))
        assertFalse(shortVerticalLift.shouldTapJumpOnRelease(dx = 2f, dy = 3f, cancelled = true))

        // Vertical slider: horizontal page swipe yields immediately; deliberate vertical drag scrubs.
        val vert = SliderScrubTracker(isVertical = true, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.YIELDED, vert.observeMove(dx = 20f, dy = 8f, isConsumed = false))
        val vertScrub = SliderScrubTracker(isVertical = true, touchSlopPx = 16f, scrubSlopPx = 12f)
        assertEquals(SliderScrubPhase.SCRUBBING, vertScrub.observeMove(dx = 3f, dy = -18f, isConsumed = false))
    }

    @Test
    fun `host key controller lets Compose consume ESC and BACK before closing panel`() {
        var backCalls = 0
        var closeCalls = 0
        var clearFocusCalls = 0
        val host = object : PanelInputHost {
            override val remoteOwnsInput = false
            override val authorizationPending = false
            override fun hideHostIme(windowToken: IBinder?) = Unit
            override fun clearComposeInputFocus() { clearFocusCalls++ }
            override fun handleContentBack(): Boolean { backCalls++; return false }
            override fun animateClosePanel() { closeCalls++ }
        }
        val controller = PanelKeyInputController(host)

        // When Compose child consumes ESCAPE UP (e.g. search bar or inline popup), panel must NOT clear focus or close.
        assertTrue(
            controller.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 100L,
                isCanceled = false,
                sdkInt = 35,
                isImeVisible = { false },
                windowToken = { null },
                dispatchSuper = { true }
            )
        )
        assertEquals(0, clearFocusCalls)
        assertEquals(0, backCalls)
        assertEquals(0, closeCalls)

        // When Compose does NOT consume BACK UP, panel falls back to contentBack -> close.
        assertTrue(
            controller.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                downTime = 120L,
                isCanceled = false,
                sdkInt = 35,
                isImeVisible = { false },
                windowToken = { null },
                dispatchSuper = { false }
            )
        )
        assertEquals(1, backCalls)
        assertEquals(1, closeCalls)
    }

    @Test
    fun `edge trigger resists high-progress thumb-lift rebound resolves TOP-BOTTOM symmetrically and lights up on touch`() {
        // 85% open panel with mild -1.6 thumb-lift roll-back stays OPEN; strong -2.6 reverse flick closes.
        assertTrue(TriggerGesturePolicy.shouldSettleOpen(0.85f, -1.6f, 420f, 48, 2f))
        assertFalse(TriggerGesturePolicy.shouldSettleOpen(0.85f, -2.6f, 420f, 48, 2f))
        assertTrue(SidePullTriggerPolicy.shouldSettleOpen(0.85f, -1.6f, 400f, 20f, 0f, 48, 2f))
        assertFalse(SidePullTriggerPolicy.shouldSettleOpen(0.85f, -2.6f, 400f, 20f, 0f, 48, 2f))

        // TOP/BOTTOM edge bars do not bias 45-deg diagonal toward horizontal.
        assertEquals(
            TriggerSwipeDirection.DOWN,
            TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 20f, dy = 20f, position = TriggerPosition.TOP)
        )
        assertEquals(
            TriggerSwipeDirection.UP,
            TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 20f, dy = -20f, position = TriggerPosition.BOTTOM)
        )

        // Touch highlight increases visible alpha while respecting touchVisible=false.
        val idleAlpha = resolveEdgeTriggerAlpha(touchVisible = true, touchAlpha = 0.4f, isTouched = false, isSecondSlideHighlighted = false)
        val touchedAlpha = resolveEdgeTriggerAlpha(touchVisible = true, touchAlpha = 0.4f, isTouched = true, isSecondSlideHighlighted = false)
        assertTrue("Touched visible bar should highlight above idle alpha", touchedAlpha > idleAlpha)

        // Pending swipe action completed on UP displacement triggers cleanly via stepEdgeSwipeMove.
        val cfg = TriggerConfig(swipeUpAction = GestureAction.NOTIFICATION, minimumSwipeDistanceDp = 48)
        val upCompleted = TriggerGesturePolicy.stepEdgeSwipeMove(
            currentMode = GestureMode.SWIPE_ACTION_PENDING,
            pendingDirection = TriggerSwipeDirection.UP,
            pendingAction = GestureAction.NOTIFICATION,
            position = TriggerPosition.LEFT,
            config = cfg,
            dx = 4f,
            dy = -110f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(EdgeSwipeStepEffect.TriggerAction(TriggerSwipeDirection.UP, GestureAction.NOTIFICATION), upCompleted.effect)
    }

    @Test
    fun `bottom drawer handle tolerates slight diagonal pull reads live height and settles on Move-lift`() {
        assertEquals(BottomHandleAxisDecision.START_DISMISS, classifyBottomHandleDrag(dx = 22f, dy = 20f, touchSlop = 16f))
        assertEquals(BottomHandleAxisDecision.YIELD_HORIZONTAL, classifyBottomHandleDrag(dx = 45f, dy = 18f, touchSlop = 16f))
        assertEquals(BottomHandleTermination.SETTLE_RELEASE, resolveBottomHandleTermination(pressed = false, eventType = PointerEventType.Move, isConsumed = false))

        var dynamicHeight = 1000f
        val progressLog = mutableListOf<Float>()
        val settles = mutableListOf<Pair<Boolean, Float>>()
        val tracker = BottomHandleDragTracker(
            startX = 100f,
            startY = 100f,
            touchSlop = 16f,
            tracker = VelocityTracker().apply { addPosition(0L, Offset(100f, 100f)) },
            panelHeightPxProvider = { dynamicHeight },
            density = 2f,
            onAcquireVertical = {},
            onProgress = { progressLog += it },
            onSettle = { close, v -> settles += close to v }
        )
        assertTrue(tracker.onSample(Offset(110f, 350f), 20L, pressed = true, eventType = PointerEventType.Move))
        assertEquals(0.75f, progressLog.last(), 0.01f)
        // Panel height shrinks dynamically mid-drag (e.g. IME opens) -> progress uses updated height immediately.
        dynamicHeight = 500f
        assertTrue(tracker.onSample(Offset(110f, 350f), 40L, pressed = true, eventType = PointerEventType.Move))
        assertEquals(0.50f, progressLog.last(), 0.01f)
        // Unconsumed lift with PointerEventType.Move settles cleanly (closes because 250/500 = 0.50 >= 0.28).
        assertFalse(tracker.onSample(Offset(110f, 350f), 60L, pressed = false, eventType = PointerEventType.Move, isConsumed = false))
        assertEquals(1, settles.size)
        assertTrue(settles.single().first)
    }

    @Test
    fun `panelMotionController never inherits stale velocity after cancel or reverses away from target`() {
        // After cancel/idle, initialVelocity=0f must produce 0f (never stale velocity).
        assertEquals(
            0f,
            resolveMotionStartVelocity(initialVelocity = 0f, isAnimating = false, currentVelocity = 8f, startPos = 0.5f, targetPos = 1f),
            0f
        )
        // Mid-flight reversal (opening with +6f -> closing to 0f with 0f) must NOT bounce further open.
        assertEquals(
            0f,
            resolveMotionStartVelocity(initialVelocity = 0f, isAnimating = true, currentVelocity = 6f, startPos = 0.5f, targetPos = 0f),
            0f
        )
        // Same-direction live continuation preserves velocity smoothly.
        assertEquals(
            6f,
            resolveMotionStartVelocity(initialVelocity = 0f, isAnimating = true, currentVelocity = 6f, startPos = 0.5f, targetPos = 1f),
            0f
        )
        // Explicit flick velocity is always honored.
        assertEquals(
            -4f,
            resolveMotionStartVelocity(initialVelocity = -4f, isAnimating = false, currentVelocity = 6f, startPos = 0.5f, targetPos = 0f),
            0f
        )

        // Re-entrant snapTo/cancel inside onProgressChanged causes stepFrameForTest to return false (no duplicate frame post).
        lateinit var controller: PanelMotionController
        var progressCalls = 0
        controller = PanelMotionController {
            progressCalls++
            if (progressCalls == 2) controller.cancel()
        }
        controller.snapTo(0.2f) // call 1
        assertFalse(controller.stepFrameForTest(10_000_000L))
    }

    @Test
    fun `suspension ball single tap survives ACTION_UP under double-tap mode double-tap locks swipe and mouse exit clears touch`() {
        val state = SuspensionBallGestureState()

        // 1. Custom gesture mode with double-tap enabled: DOWN -> UP -> 300ms later onSingleTapConfirmed MUST fire!
        state.onDown()
        state.onUpAwaitingSingleTapConfirm()
        assertEquals(BallGesturePhase.AWAITING_SINGLE_TAP_CONFIRM, state.phase)
        assertFalse(state.isTouched)
        assertTrue(state.canFireDetectorSingleTap(mouseActive = false, immediateSingleTapMode = false))
        state.markSingleTapConfirmed()
        assertEquals(BallGesturePhase.IDLE, state.phase)
        assertFalse(state.canFireDetectorSingleTap(mouseActive = false, immediateSingleTapMode = false))

        // 2. Double-tap locks phase to DOUBLE_TAP_CONSUMED so second-tap release cannot fire a 4-way swipe.
        state.onDown()
        state.onUpAwaitingSingleTapConfirm()
        state.onDown()
        assertTrue(state.canFireDetectorDoubleTap(mouseActive = false))
        state.markDoubleTapConsumed()
        assertFalse(state.canFireSwipeOrImmediateTap())
        assertEquals(BallLongPressTransition.IGNORED, state.onLongPress(mouseActive = false, positionLocked = false))
        state.finishGesture()

        // 3. Exiting mouse mode clears isTouched immediately even while residual events remain suppressed.
        state.onMouseTouchEvent(isUpOrCancel = false)
        assertTrue(state.isTouched)
        state.onMouseModeChanged(active = false)
        assertTrue(state.isSuppressedUntilUp)
        assertFalse("Exiting mouse mode must clear isTouched highlight", state.isTouched)
    }

    @Test
    fun `p2a closures detach recovery does not throttle failed reconcile and SubPanel LAST_VISITED restores nested stack`() {
        // 1. EdgeTriggerDetachRecovery: failed requestReconcile (returns false) must NOT arm cooldown.
        EdgeTriggerDetachRecovery.resetForTest()
        try {
            var attempts = 0
            val first = EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.LEFT,
                intentionalRemove = false,
                destroying = false,
                nowElapsedMs = 1_000L,
                onLog = {},
                requestReconcile = { attempts++; false }
            )
            assertFalse(first)
            val retryWithinCooldown = EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.LEFT,
                intentionalRemove = false,
                destroying = false,
                nowElapsedMs = 1_100L,
                onLog = {},
                requestReconcile = { attempts++; true }
            )
            assertTrue("Retry after failed reconcile must not be throttled by cooldown", retryWithinCooldown)
            assertEquals(2, attempts)
            // After a successful reconcile, cooldown DOES throttle rapid follow-up.
            assertFalse(
                EdgeTriggerDetachRecovery.handleDetach(
                    position = TriggerPosition.LEFT,
                    intentionalRemove = false,
                    destroying = false,
                    nowElapsedMs = 1_200L,
                    onLog = {},
                    requestReconcile = { attempts++; true }
                )
            )
            assertEquals(2, attempts)
        } finally {
            EdgeTriggerDetachRecovery.resetForTest()
        }

        // 2. SubPanelNavigationController LAST_VISITED restores nested sub-panel stack & clears portal/editor.
        val state = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = "sub-last", name = "上次访问")),
            pages = listOf(
                PageConfig(id = "main-0", name = "主页"),
                PageConfig(id = "sub-last-p1", name = "子页", subPanelId = "sub-last")
            ),
            advancedConfig = AdvancedConfig(panelOpenPageMode = PanelOpenPageMode.LAST_VISITED),
            currentPageIndex = 0
        )
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.importConfigCodeResult(ConfigurationCodec.encode(state)).isSuccess)
        val portal = PanelOverlayPortalState()
        var willChange = 0
        val nav = SubPanelNavigationController(repo, portal, onScopeWillChange = { willChange++ }, clockMs = { 5_000L })
        assertNull(nav.stack.currentId)

        // Switch currentPageIndex externally to sub-last-p1 while stack is still at root -> LAST_VISITED aligns stack.
        assertTrue(nav.openSubPanelEditor("sub-last"))
        portal.upsert("stale-popup") {}
        repo.setCurrentPageIndex(1)
        nav.reconcileActiveScope(applyLocked = false)
        assertEquals("sub-last", nav.stack.currentId)
        assertNull(nav.editingSubPanelId)
        assertFalse(portal.hasEntries)
        assertEquals(1, willChange)

        // Also confirm gesture ownership release() never leaks holdOwner and synthetic backward epoch heals.
        val ownership = PanelGestureOwnership()
        val ownerA = Any()
        val ownerB = Any()
        assertTrue(ownership.claimHold(epoch = 5_000L, owner = ownerA))
        ownership.acquire(ownerA, PanelGestureAxis.Horizontal)
        ownership.release(ownerA)
        assertTrue(ownership.claimHold(epoch = 5_010L, owner = ownerB))
        assertTrue(
            "Backward synthetic epoch must self-heal stale unconfirmed hold",
            ownership.claimHold(epoch = 100L, owner = ownerA)
        )
        assertEquals(PanelGestureAxis.Vertical, classifySwipeAxis(18f, 18f, 16f))
        assertFalse(shouldInterruptAncestorScroll(parentScrolling = true, dx = 0f, dy = -30f, touchSlopPx = 16f, childCanScrollInDirection = false))
        val arb = ScrollGestureArbitrationTracker(16f)
        assertEquals(PanelGestureAxis.Vertical, arb.observe(0f, -24f, pressed = true, consumed = false) { it < 0f })
        assertNull(arb.observe(0f, -5f, pressed = true, consumed = false, pointerCount = 2) { it < 0f })
    }
}
