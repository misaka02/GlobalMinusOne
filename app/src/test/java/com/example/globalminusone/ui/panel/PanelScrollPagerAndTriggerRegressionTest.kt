package com.example.globalminusone.ui.panel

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
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.BallSwipeDirection
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.service.overlay.EdgeSwipeDecision
import com.example.globalminusone.service.overlay.EdgeTriggerPointerTracker
import com.example.globalminusone.service.overlay.TrackedPointerAction
import com.example.globalminusone.service.overlay.TrackedPointerEvent
import com.example.globalminusone.service.overlay.TriggerGesturePolicy
import com.example.globalminusone.service.overlay.TriggerSwipeDirection
import com.example.globalminusone.service.overlay.resolveBallSwipeDirection
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.motion.SubPanelTransitionDirection
import com.example.globalminusone.ui.panel.editor.withStationaryDragHold
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.SafeNativeFlingBehavior
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.layout.resolveInterruptedDragAnchor
import com.example.globalminusone.ui.panel.layout.resolveResidentSnapTarget
import com.example.globalminusone.ui.panel.layout.shouldFlushPendingPagerPersist
import com.example.globalminusone.ui.panel.shell.BottomHandleDragTracker
import com.example.globalminusone.ui.panel.shell.BottomHandleTermination
import com.example.globalminusone.ui.panel.shell.resolveBottomHandleTermination
import com.example.globalminusone.ui.panel.shell.runBottomHandleDragLoop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelScrollPagerAndTriggerRegressionTest {

    @Test
    fun `native fling passes through high-speed bursts without pause zeroing or palm brake`() = runBlocking {
        var passed = 0f
        val native = object : androidx.compose.foundation.gestures.FlingBehavior {
            override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
                passed = initialVelocity
                return initialVelocity * 0.5f
            }
        }
        val fling = SafeNativeFlingBehavior(native)
        val scope = object : androidx.compose.foundation.gestures.ScrollScope {
            override fun scrollBy(pixels: Float) = pixels
        }
        assertEquals(1200f, with(fling) { scope.performFling(2400f) }, 0.01f)
        assertEquals(2400f, passed, 0.01f)
        assertEquals(-1600f, with(fling) { scope.performFling(-3200f) }, 0.01f)
        assertEquals(-3200f, passed, 0.01f)
    }

    @Test
    fun `loop pager handles interrupted mid-flight swipes and multi-page drags monotonically`() {
        // Mid-flight 0 -> 1 interrupted at 0.40 or 0.65 by continuing forward stays monotonic.
        val forwardAnchorEarly = resolveInterruptedDragAnchor(
            currentPosition = 0.40f,
            settledRealPage = 0,
            interruptedFlingTarget = 1,
            deltaPx = 24f
        )
        assertEquals(0, forwardAnchorEarly)
        assertEquals(1, resolveResidentSnapTarget(currentPosition = 0.55f, dragStartPage = forwardAnchorEarly, velocityPagesPerSec = 0.1f))

        // Continuing past 1.0 in a narrow panel advances cleanly to page 2 instead of snapping back to 1.
        assertEquals(2, resolveResidentSnapTarget(currentPosition = 1.42f, dragStartPage = 0, velocityPagesPerSec = 0.1f))
        assertEquals(2, resolveResidentSnapTarget(currentPosition = 1.12f, dragStartPage = 0, velocityPagesPerSec = 1.5f))
        assertEquals(-2, resolveResidentSnapTarget(currentPosition = -1.42f, dragStartPage = 0, velocityPagesPerSec = -0.1f))

        // Pulling back while flying 0 -> 1 anchors on ceil so reversing returns cleanly to page 0.
        val reverseAnchor = resolveInterruptedDragAnchor(
            currentPosition = 0.65f,
            settledRealPage = 0,
            interruptedFlingTarget = 1,
            deltaPx = -30f
        )
        assertEquals(1, reverseAnchor)
        assertEquals(0, resolveResidentSnapTarget(currentPosition = 0.35f, dragStartPage = reverseAnchor, velocityPagesPerSec = -0.1f))
    }

    @Test
    fun `edge trigger allows natural diagonal inward arcs when vertical is unbound and blocks outward jitter`() {
        val defaultCfg = TriggerConfig(
            swipeLeftAction = GestureAction.RIGHT_OPEN_NOS,
            swipeRightAction = GestureAction.LEFT_OPEN_NOS,
            swipeUpAction = GestureAction.NONE,
            swipeDownAction = GestureAction.NONE,
            minimumSwipeDistanceDp = 48
        )

        // Diagonal upward-right arc on LEFT bar (dy dominates > 1.2x dx, but UP is NONE and inward dx is clear)
        val diagDecision = TriggerGesturePolicy.resolveEdgeSwipeDecision(
            position = TriggerPosition.LEFT,
            config = defaultCfg,
            dx = 22f,
            dy = -34f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(
            EdgeSwipeDecision.FollowPanel(TriggerSwipeDirection.RIGHT, GestureAction.LEFT_OPEN_NOS),
            diagDecision
        )

        // Outward micro-jitter on LEFT bar must not immediately start RIGHT_OPEN_NOS follow-drag.
        val outwardJitter = TriggerGesturePolicy.resolveEdgeSwipeDecision(
            position = TriggerPosition.LEFT,
            config = defaultCfg,
            dx = -20f,
            dy = 0f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(EdgeSwipeDecision.Wait, outwardJitter)

        // Pure vertical swipe with unbound UP waits instead of permanently ignoring a later inward curve.
        val pureVertical = TriggerGesturePolicy.resolveEdgeSwipeDecision(
            position = TriggerPosition.LEFT,
            config = defaultCfg,
            dx = 4f,
            dy = -120f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(EdgeSwipeDecision.Wait, pureVertical)

        // Configured vertical action still takes priority once swipe distance is reached.
        val boundUpCfg = defaultCfg.copy(swipeUpAction = GestureAction.NOTIFICATION)
        val boundUp = TriggerGesturePolicy.resolveEdgeSwipeDecision(
            position = TriggerPosition.LEFT,
            config = boundUpCfg,
            dx = 10f,
            dy = -110f,
            touchSlopPx = 16f,
            density = 2f
        )
        assertEquals(
            EdgeSwipeDecision.PendingAction(TriggerSwipeDirection.UP, GestureAction.NOTIFICATION),
            boundUp
        )
    }

    @Test
    fun `non-edit stationary drag hold yields to active child gesture owner and child horizontal scroller stays off when non-overflowing`() {
        val ownership = PanelGestureOwnership()
        val sliderOwner = Any()
        ownership.acquire(sliderOwner, PanelGestureAxis.Horizontal, blocksDescendants = true)

        val blocked = withStationaryDragHold(ownership, epoch = 100L, requireIdleOwnership = true) { "acquired" }
        assertNull("Direct drag outside edit must yield to an active slider or scroller", blocked)

        ownership.release(sliderOwner)
        val allowed = withStationaryDragHold(ownership, epoch = 200L, requireIdleOwnership = true) { "acquired" }
        assertEquals("acquired", allowed)

        assertFalse(shouldEnableChildHorizontalScroll(allowed = true, maxValue = 0, exclusiveBlocked = false))
        assertFalse(shouldEnableChildHorizontalScroll(allowed = true, maxValue = 120, exclusiveBlocked = true))
        assertTrue(shouldEnableChildHorizontalScroll(allowed = true, maxValue = 120, exclusiveBlocked = false))
    }

    @Test
    fun `subPanelNavigationController clears deleted session root after configuration restore`() {
        val prefs = MemoryPreferences()
        val repository = MinusOneRepository(prefs)
        val subId = "sub-old"
        val initial = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = subId, name = "旧子面板")),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页"),
                PageConfig(id = "sub-p1", name = "子页", subPanelId = subId)
            ),
            currentPageIndex = 1
        )
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(initial)).isSuccess)

        val nav = SubPanelNavigationController(repository, PanelOverlayPortalState(), clockMs = { 1_000L })
        nav.applySession(ActivePanelSession(boundSubPanelId = subId, rootMode = true))
        assertEquals(subId, nav.sessionRootSubPanelId)
        assertEquals(subId, nav.stack.currentId)

        // Restore a new config that no longer contains sub-old.
        val restored = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "restored-home", name = "新主页")),
            currentPageIndex = 0
        )
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(restored)).isSuccess)

        nav.onConfigurationRestored(applyLocked = true)
        assertNull(nav.sessionRootSubPanelId)
        assertNull(nav.stack.currentId)
    }

    @Test
    fun `subPanelNavigationController clears surviving session root on restore so navigation state never splits`() {
        val repository = MinusOneRepository(MemoryPreferences())
        val subId = "sub-shared"
        val initial = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = subId, name = "共享子面板")),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页1"),
                PageConfig(id = "main-2", name = "主页2"),
                PageConfig(id = "sub-p1", name = "子页", subPanelId = subId)
            ),
            currentPageIndex = 2
        )
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(initial)).isSuccess)

        val nav = SubPanelNavigationController(repository, PanelOverlayPortalState(), clockMs = { 2_000L })
        nav.applySession(ActivePanelSession(boundSubPanelId = subId, rootMode = true))
        assertEquals(subId, nav.sessionRootSubPanelId)
        assertTrue(nav.isAtSessionRoot())

        // Restore a backup that STILL contains sub-shared, while locking open page to main-2.
        val restored = initial.copy(
            advancedConfig = AdvancedConfig(
                panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                lockedOpenPageId = "main-2"
            ),
            currentPageIndex = 0
        )
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(restored)).isSuccess)

        nav.onConfigurationRestored(applyLocked = true)
        assertNull("Session root must reset on restore even when backup keeps same subPanelId", nav.sessionRootSubPanelId)
        assertNull(nav.stack.currentId)
        assertEquals("reconcileActiveScope must not early-return after restore", 1, repository.state.value.currentPageIndex)
        assertFalse(nav.isAtSessionRoot())
        assertFalse(nav.canPop())

        // Subsequent sub-panel navigation must be poppable (never stuck with canPop=false & isAtSessionRoot=false).
        nav.open("", subId)
        assertEquals(subId, nav.stack.currentId)
        assertTrue(nav.canPop())
        assertTrue(nav.pop(subId))
        assertNull(nav.stack.currentId)
    }

    @Test
    fun `pager debounce flush skips stale page persist when configuration restore generation advances`() {
        val visibleIndices = listOf(0, 1)
        // Normal close/dispose within 280ms debounce window still flushes user swipe.
        assertTrue(
            shouldFlushPendingPagerPersist(
                pendingTruePage = 1,
                boundVisibleTrueIndices = visibleIndices,
                latestVisibleTrueIndices = visibleIndices,
                boundRestoreGeneration = 3L,
                currentRestoreGeneration = 3L
            )
        )
        // Backup/config restore with identical page IDs during 280ms window must NOT overwrite restored page!
        assertFalse(
            shouldFlushPendingPagerPersist(
                pendingTruePage = 1,
                boundVisibleTrueIndices = visibleIndices,
                latestVisibleTrueIndices = visibleIndices,
                boundRestoreGeneration = 3L,
                currentRestoreGeneration = 4L
            )
        )
        assertFalse(
            shouldFlushPendingPagerPersist(
                pendingTruePage = null,
                boundVisibleTrueIndices = visibleIndices,
                latestVisibleTrueIndices = visibleIndices,
                boundRestoreGeneration = 3L,
                currentRestoreGeneration = 3L
            )
        )
    }

    @Test
    fun `edge trigger pointer tracker locks primary finger and prevents multi-touch jump on alternating lifts`() {
        val tracker = EdgeTriggerPointerTracker()
        val start = tracker.onActionDown(pointerId = 10, pointerIndex = 0)
        assertEquals(TrackedPointerEvent(TrackedPointerAction.START, 10, 0), start)
        assertEquals(10, tracker.activePointerId)

        // Second finger touches down -> ignored, primary remains locked.
        assertEquals(TrackedPointerAction.NONE, tracker.onActionPointerDown().action)
        assertEquals(10, tracker.activePointerId)

        // Move resolves locked primary finger index even if pointer order shifts.
        val move1 = tracker.onActionMove { id -> if (id == 10) 1 else 0 }
        assertEquals(TrackedPointerEvent(TrackedPointerAction.MOVE, 10, 1), move1)

        // Secondary finger lifts -> ignored, primary continues seamlessly.
        assertEquals(TrackedPointerAction.NONE, tracker.onActionPointerUp(upPointerId = 20, upPointerIndex = 0).action)
        assertEquals(10, tracker.activePointerId)

        // Primary finger lifts while another secondary finger remains down -> finishes cleanly on primary's own index.
        val primaryUp = tracker.onActionPointerUp(upPointerId = 10, upPointerIndex = 0)
        assertEquals(TrackedPointerEvent(TrackedPointerAction.END, 10, 0), primaryUp)
        assertEquals(TrackedPointerEvent.INVALID_POINTER_ID, tracker.activePointerId)

        // Trailing secondary finger moves and lifts -> completely ignored (zero coordinate/velocity jump).
        assertEquals(TrackedPointerAction.NONE, tracker.onActionMove { 0 }.action)
        assertEquals(TrackedPointerAction.NONE, tracker.onActionUp { 0 }.action)

        // Cancel resets active pointer safely.
        tracker.onActionDown(pointerId = 30, pointerIndex = 0)
        assertEquals(TrackedPointerAction.CANCEL, tracker.onCancel().action)
        assertEquals(TrackedPointerEvent.INVALID_POINTER_ID, tracker.activePointerId)
        assertEquals(TrackedPointerAction.NONE, tracker.onCancel().action)
    }

    @Test
    fun `swipe distance rejects non-positive or non-finite density and bottom handle cancel never dismisses`() {
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(0f, 48, 0f))
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(200f, 48, 0f))
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(200f, 48, -2f))
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(200f, 48, Float.NaN))
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(200f, 48, Float.POSITIVE_INFINITY))
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(Float.NaN, 48, 2f))
        assertFalse(TriggerGesturePolicy.reachesSwipeDistance(Float.POSITIVE_INFINITY, 48, 2f))
        assertTrue(TriggerGesturePolicy.reachesSwipeDistance(96f, 48, 2f))

        assertEquals(
            BottomHandleTermination.CONTINUE,
            resolveBottomHandleTermination(pressed = true, eventType = PointerEventType.Move)
        )
        assertEquals(
            BottomHandleTermination.SETTLE_RELEASE,
            resolveBottomHandleTermination(pressed = false, eventType = PointerEventType.Release)
        )
        assertEquals(
            BottomHandleTermination.CANCEL_RESTORE,
            resolveBottomHandleTermination(pressed = false, eventType = PointerEventType.Unknown)
        )
        assertEquals(
            BottomHandleTermination.CANCEL_RESTORE,
            resolveBottomHandleTermination(pressed = false, eventType = PointerEventType.Exit)
        )
    }

    @Test
    fun `primary swipe direction is symmetric across all four quadrants in 45 to 50 deg band and blocks left outward diagonal`() {
        // 45°–50.2° cone (absDx < absDy <= absDx * 1.2f): must classify by sign of dx, never invert LEFT to RIGHT.
        assertEquals(TriggerSwipeDirection.LEFT, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = -100f, dy = -110f))
        assertEquals(TriggerSwipeDirection.LEFT, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = -100f, dy = 110f))
        assertEquals(TriggerSwipeDirection.LEFT, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = -100f, dy = -120f))
        assertEquals(TriggerSwipeDirection.RIGHT, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 100f, dy = -110f))
        assertEquals(TriggerSwipeDirection.RIGHT, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 100f, dy = 110f))
        assertEquals(TriggerSwipeDirection.RIGHT, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 100f, dy = 120f))

        // Strictly past 50.2° (absDy > absDx * 1.2f): classifies as vertical in all four quadrants.
        assertEquals(TriggerSwipeDirection.UP, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = -100f, dy = -121f))
        assertEquals(TriggerSwipeDirection.UP, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 100f, dy = -121f))
        assertEquals(TriggerSwipeDirection.DOWN, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = -100f, dy = 121f))
        assertEquals(TriggerSwipeDirection.DOWN, TriggerGesturePolicy.resolvePrimarySwipeDirection(dx = 100f, dy = 121f))

        // Same-class symmetry check for floating suspension ball direction classifier.
        assertEquals(BallSwipeDirection.LEFT, resolveBallSwipeDirection(dx = -100f, dy = -110f))
        assertEquals(BallSwipeDirection.LEFT, resolveBallSwipeDirection(dx = -100f, dy = 110f))
        assertEquals(BallSwipeDirection.RIGHT, resolveBallSwipeDirection(dx = 100f, dy = -110f))
        assertEquals(BallSwipeDirection.UP, resolveBallSwipeDirection(dx = -100f, dy = -121f))
        assertEquals(BallSwipeDirection.DOWN, resolveBallSwipeDirection(dx = -100f, dy = 121f))

        // On LEFT edge bar, outward diagonal swipe (~47.7° up-left or down-left) must Wait, never open panel as RIGHT!
        val defaultCfg = TriggerConfig(
            swipeLeftAction = GestureAction.RIGHT_OPEN_NOS,
            swipeRightAction = GestureAction.LEFT_OPEN_NOS,
            swipeUpAction = GestureAction.NONE,
            swipeDownAction = GestureAction.NONE,
            minimumSwipeDistanceDp = 48
        )
        assertEquals(
            EdgeSwipeDecision.Wait,
            TriggerGesturePolicy.resolveEdgeSwipeDecision(
                position = TriggerPosition.LEFT,
                config = defaultCfg,
                dx = -20f,
                dy = -22f,
                touchSlopPx = 16f,
                density = 2f
            )
        )
        assertEquals(
            EdgeSwipeDecision.Wait,
            TriggerGesturePolicy.resolveEdgeSwipeDecision(
                position = TriggerPosition.LEFT,
                config = defaultCfg,
                dx = -20f,
                dy = 22f,
                touchSlopPx = 16f,
                density = 2f
            )
        )
        // Symmetrically, on RIGHT edge bar outward diagonal swipes (~47.7° up-right / down-right) must Wait.
        assertEquals(
            EdgeSwipeDecision.Wait,
            TriggerGesturePolicy.resolveEdgeSwipeDecision(
                position = TriggerPosition.RIGHT,
                config = defaultCfg,
                dx = 20f,
                dy = -22f,
                touchSlopPx = 16f,
                density = 2f
            )
        )
        assertEquals(
            EdgeSwipeDecision.Wait,
            TriggerGesturePolicy.resolveEdgeSwipeDecision(
                position = TriggerPosition.RIGHT,
                config = defaultCfg,
                dx = 20f,
                dy = 22f,
                touchSlopPx = 16f,
                density = 2f
            )
        )
    }

    @Test
    fun `bottom handle drag loop settles restore on coroutine cancellation without double-settling normal release`() = runBlocking {
        val cancelSettles = mutableListOf<Pair<Boolean, Float>>()
        val progressEvents = mutableListOf<Float>()
        val dragStarted = CompletableDeferred<Unit>()
        val cancelTracker = BottomHandleDragTracker(
            startX = 100f,
            startY = 200f,
            touchSlop = 16f,
            tracker = VelocityTracker().apply { addPosition(0L, Offset(100f, 200f)) },
            panelHeightPx = 400f,
            density = 2f,
            onAcquireVertical = {},
            onProgress = { progressEvents += it },
            onSettle = { close, velocity -> cancelSettles += close to velocity }
        )

        var stepIndex = 0
        val job = launch {
            runBottomHandleDragLoop(cancelTracker) { state ->
                when (stepIndex++) {
                    0 -> {
                        val keepGoing = state.onSample(
                            rootPos = Offset(100f, 280f),
                            uptimeMillis = 32L,
                            pressed = true,
                            eventType = PointerEventType.Move
                        )
                        dragStarted.complete(Unit)
                        keepGoing
                    }
                    else -> awaitCancellation()
                }
            }
        }
        dragStarted.await()
        assertTrue("Drag must be active before cancellation", cancelTracker.dragging)
        assertEquals(1, progressEvents.size)

        // Simulates enabled=false or unmount cancelling pointerInput mid-drag.
        job.cancelAndJoin()
        assertFalse("Dragging state must clear on coroutine cancellation", cancelTracker.dragging)
        assertEquals(
            "Coroutine cancellation mid-drag must trigger restore settlement exactly once",
            listOf(false to 0f),
            cancelSettles
        )

        // Normal release settles exactly once and finally block must not fire a duplicate settle.
        val releaseSettles = mutableListOf<Pair<Boolean, Float>>()
        val releaseTracker = BottomHandleDragTracker(
            startX = 100f,
            startY = 200f,
            touchSlop = 16f,
            tracker = VelocityTracker().apply { addPosition(0L, Offset(100f, 200f)) },
            panelHeightPx = 400f,
            density = 2f,
            onAcquireVertical = {},
            onProgress = {},
            onSettle = { close, velocity -> releaseSettles += close to velocity }
        )
        var releaseStep = 0
        runBottomHandleDragLoop(releaseTracker) { state ->
            when (releaseStep++) {
                0 -> state.onSample(Offset(100f, 360f), 40L, pressed = true, eventType = PointerEventType.Move)
                else -> state.onSample(Offset(100f, 380f), 80L, pressed = false, eventType = PointerEventType.Release)
            }
        }
        assertEquals("Normal release must settle exactly once", 1, releaseSettles.size)
        assertTrue("Downward drag past threshold should commit close", releaseSettles.single().first)
    }

    @Test
    fun `pageViewportStore clear advances storeRevision strictly past prior page restoreRevisions and deleting session root clears root id`() {
        val store = PageViewportStore()
        val mem = store.page("p1")
        repeat(3) {
            store.beginEditing()
            store.finishEditing(save = false)
        }
        val priorRevision = mem.restoreRevision
        assertTrue("Repeated edit discards must advance page revision", priorRevision >= 3L)

        store.clear()
        assertFalse("Old PageViewportMemory must reject stale writes after clear()", mem.recordFreeScroll(300, priorRevision))
        assertEquals(0, mem.freeScrollPx)
        val fresh = store.page("p1")
        assertTrue(
            "Fresh memory after clear() must have revision strictly greater than evicted max ($priorRevision), got ${fresh.restoreRevision}",
            fresh.restoreRevision > priorRevision
        )

        val repository = MinusOneRepository(MemoryPreferences())
        val subId = "sub-root"
        val initial = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = subId, name = "独立子面板")),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页"),
                PageConfig(id = "sub-p1", name = "子页", subPanelId = subId)
            ),
            currentPageIndex = 1
        )
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(initial)).isSuccess)
        val nav = SubPanelNavigationController(repository, PanelOverlayPortalState(), clockMs = { 3_000L })
        nav.applySession(ActivePanelSession(boundSubPanelId = subId, rootMode = true))
        assertEquals(subId, nav.sessionRootSubPanelId)

        nav.onSubPanelDeleted(currentScopeId = subId, deletedSubPanelId = subId)
        assertNull("Deleting active session root must clear sessionRootSubPanelId immediately", nav.sessionRootSubPanelId)
        assertNull(nav.stack.currentId)
        assertFalse(nav.isAtSessionRoot())
    }

    @Test
    fun `subPanel deletion preserves stack for non-top deletes keeps exit retries idempotent and mutates repo first`() {
        fun buildState(layoutLocked: Boolean = false) = GlobalMinusOneState(
            subPanels = listOf(
                SubPanelConfig(id = "sub-a", name = "子面板A"),
                SubPanelConfig(id = "sub-b", name = "子面板B"),
                SubPanelConfig(id = "sub-c", name = "子面板C")
            ),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页"),
                PageConfig(id = "sub-a-p1", name = "A页", subPanelId = "sub-a"),
                PageConfig(id = "sub-b-p1", name = "B页", subPanelId = "sub-b"),
                PageConfig(id = "sub-c-p1", name = "C页", subPanelId = "sub-c")
            ),
            advancedConfig = AdvancedConfig(layoutLocked = layoutLocked),
            currentPageIndex = 0
        )

        val repository = MinusOneRepository(MemoryPreferences())
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(buildState())).isSuccess)
        val nav = SubPanelNavigationController(repository, PanelOverlayPortalState(), clockMs = { 4_000L })

        nav.open("", "sub-a")
        nav.open("sub-a", "sub-b")
        assertEquals(listOf("sub-a", "sub-b"), nav.stack.stack)
        assertEquals("sub-b", nav.stack.currentId)
        assertEquals(SubPanelTransitionDirection.ENTER_FROM_CARD, nav.transitionDirection)

        // 1. Deleting an unrelated non-top sub-panel must NEVER pop current stack top (sub-b).
        assertTrue(repository.deleteSubPanel("sub-c"))
        nav.onSubPanelDeleted(currentScopeId = "sub-b", deletedSubPanelId = "sub-c")
        assertEquals(listOf("sub-a", "sub-b"), nav.stack.stack)
        assertEquals("sub-b", repository.state.value.pages[repository.state.value.currentPageIndex].subPanelId)

        // 2. Deleting a non-top ancestor prunes it from the stack without popping current top (sub-b)
        // and keeps currentPageIndex aligned to sub-b after earlier pages are removed.
        assertTrue(repository.deleteSubPanel("sub-a"))
        nav.onSubPanelDeleted(currentScopeId = "sub-b", deletedSubPanelId = "sub-a")
        assertEquals(listOf("sub-b"), nav.stack.stack)
        assertEquals("sub-b", repository.state.value.pages[repository.state.value.currentPageIndex].subPanelId)

        // 3. When repository rejects deletion (e.g., layoutLocked), deleteSubPanel must not split nav state.
        val lockedRepo = MinusOneRepository(MemoryPreferences())
        assertTrue(lockedRepo.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(buildState(layoutLocked = false))).isSuccess)
        val lockedNav = SubPanelNavigationController(lockedRepo, PanelOverlayPortalState(), clockMs = { 5_000L })
        lockedNav.open("", "sub-a")
        lockedNav.open("sub-a", "sub-b")
        assertTrue(lockedNav.openSubPanelEditor("sub-b"))
        assertTrue(lockedRepo.setLayoutLocked(true))
        assertFalse(lockedNav.deleteSubPanel(currentScopeId = "sub-b", targetSubPanelId = "sub-b"))
        assertEquals(listOf("sub-a", "sub-b"), lockedNav.stack.stack)
        assertEquals("sub-b", lockedNav.editingSubPanelId)
        assertTrue(lockedRepo.state.value.subPanels.any { it.id == "sub-b" })

        // 4. Successful delete pops top once, clears transition/editor state, and duplicate exit clicks stay idempotent.
        val exitRepo = MinusOneRepository(MemoryPreferences())
        assertTrue(exitRepo.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(buildState(layoutLocked = false))).isSuccess)
        val exitNav = SubPanelNavigationController(exitRepo, PanelOverlayPortalState(), clockMs = { 6_000L })
        exitNav.open("", "sub-a")
        exitNav.open("sub-a", "sub-b")
        assertTrue(exitNav.openSubPanelEditor("sub-b"))

        assertTrue(exitNav.deleteSubPanel(currentScopeId = "sub-b", targetSubPanelId = "sub-b"))
        assertFalse(exitRepo.state.value.subPanels.any { it.id == "sub-b" })
        assertEquals(listOf("sub-a"), exitNav.stack.stack)
        assertNull(exitNav.editingSubPanelId)
        assertEquals(SubPanelTransitionDirection.NONE, exitNav.transitionDirection)
        assertNull(exitNav.transitionAnchorBounds)
        assertEquals("sub-a", exitRepo.state.value.pages[exitRepo.state.value.currentPageIndex].subPanelId)

        // Duplicate clicks during exit animation and repeated direct callbacks must never pop sub-a.
        assertFalse(exitNav.deleteSubPanel(currentScopeId = "sub-b", targetSubPanelId = "sub-b"))
        assertFalse(exitNav.deleteSubPanel(currentScopeId = "sub-a", targetSubPanelId = "sub-b"))
        exitNav.onSubPanelDeleted(currentScopeId = "sub-b", deletedSubPanelId = "sub-b")
        assertEquals(listOf("sub-a"), exitNav.stack.stack)
    }

    @Test
    fun `subPanel delete guard editor lock pageMemory cleanup and unrelated delete preserve active page`() {
        val state = GlobalMinusOneState(
            subPanels = listOf(
                SubPanelConfig(id = "sub-a", name = "子面板A"),
                SubPanelConfig(id = "sub-b", name = "子面板B"),
                SubPanelConfig(id = "sub-c", name = "子面板C"),
                SubPanelConfig(id = "sub-d", name = "子面板D")
            ),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页"),
                PageConfig(id = "sub-c-p1", name = "C页", subPanelId = "sub-c"),
                PageConfig(id = "sub-a-p1", name = "A页1", subPanelId = "sub-a"),
                PageConfig(id = "sub-a-p2", name = "A页2", subPanelId = "sub-a"),
                PageConfig(id = "sub-b-p1", name = "B页1", subPanelId = "sub-b"),
                PageConfig(id = "sub-b-p2", name = "B页2", subPanelId = "sub-b"),
                PageConfig(id = "sub-d-p1", name = "D页", subPanelId = "sub-d")
            ),
            currentPageIndex = 0
        )
        val repository = MinusOneRepository(MemoryPreferences())
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(state)).isSuccess)
        val nav = SubPanelNavigationController(repository, PanelOverlayPortalState(), clockMs = { 7_000L })

        // 1. deleteSubPanel rejects blank IDs or mismatched editingSubPanelId without touching repository or nav.
        nav.open("", "sub-b")
        assertFalse(nav.deleteSubPanel(currentScopeId = "sub-b", targetSubPanelId = ""))
        assertFalse(nav.deleteSubPanel(currentScopeId = "sub-b", targetSubPanelId = "sub-b"))
        assertTrue(nav.openSubPanelEditor("sub-a"))
        assertEquals("sub-a", nav.editingSubPanelId)
        assertFalse(nav.deleteSubPanel(currentScopeId = "sub-b", targetSubPanelId = "sub-b"))
        assertTrue(repository.state.value.subPanels.any { it.id == "sub-b" })
        assertEquals(listOf("sub-b"), nav.stack.stack)

        // 2. Layout lock clears editingSubPanelId and blocks re-opening editor; invalid IDs are also rejected.
        assertFalse(nav.openSubPanelEditor("unknown-sub"))
        assertTrue(repository.setLayoutLocked(true))
        nav.onLayoutLocked()
        assertNull(nav.editingSubPanelId)
        assertFalse(nav.openSubPanelEditor("sub-b"))
        assertNull(nav.editingSubPanelId)
        assertTrue(repository.setLayoutLocked(false))

        // 3. pageMemory remembers sub-a-p2 across pop/reopen, and onSubPanelDeleted evicts sub-a from pageMemory.
        nav.pop("sub-b")
        nav.open("", "sub-a")
        val subAPage2Idx = repository.state.value.pages.indexOfFirst { it.id == "sub-a-p2" }
        repository.setCurrentPageIndex(subAPage2Idx)
        nav.pop("sub-a")
        nav.open("", "sub-a")
        assertEquals("sub-a-p2", repository.state.value.pages[repository.state.value.currentPageIndex].id)
        nav.pop("sub-a")

        nav.onSubPanelDeleted(currentScopeId = "", deletedSubPanelId = "sub-a")
        nav.open("", "sub-a")
        assertEquals(
            "Evicting deleted sub-panel from pageMemory must reset subsequent open to its first page",
            "sub-a-p1",
            repository.state.value.pages[repository.state.value.currentPageIndex].id
        )
        nav.pop("sub-a")

        // 4. Deleting an unrelated earlier sub-panel (sub-c) preserves the exact surviving page (sub-b-p2),
        // and onSubPanelDeleted for an unrelated ID does not trigger unnecessary page alignment.
        nav.open("", "sub-b")
        val subBPage2Idx = repository.state.value.pages.indexOfFirst { it.id == "sub-b-p2" }
        repository.setCurrentPageIndex(subBPage2Idx)
        assertTrue(repository.deleteSubPanel("sub-c"))
        assertEquals(
            "Deleting unrelated earlier sub-panel must keep currentPageIndex pinned to exact surviving page",
            "sub-b-p2",
            repository.state.value.pages[repository.state.value.currentPageIndex].id
        )
        nav.onSubPanelDeleted(currentScopeId = "sub-b", deletedSubPanelId = "sub-c")
        assertEquals(listOf("sub-b"), nav.stack.stack)
        assertEquals("sub-b-p2", repository.state.value.pages[repository.state.value.currentPageIndex].id)

        // Calling onSubPanelDeleted with an unrelated/nonexistent ID must not rewrite currentPageIndex.
        repository.setCurrentPageIndex(0)
        nav.onSubPanelDeleted(currentScopeId = "sub-b", deletedSubPanelId = "nonexistent-sub")
        assertEquals(0, repository.state.value.currentPageIndex)
    }

    @Test
    fun `pruneMissing clears overlayPortal and invokes scope change only when active scope changes`() {
        val state = GlobalMinusOneState(
            subPanels = listOf(
                SubPanelConfig(id = "sub-a", name = "子面板A"),
                SubPanelConfig(id = "sub-b", name = "子面板B")
            ),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页"),
                PageConfig(id = "sub-a-p1", name = "A页", subPanelId = "sub-a"),
                PageConfig(id = "sub-b-p1", name = "B页", subPanelId = "sub-b")
            ),
            currentPageIndex = 0
        )
        val repository = MinusOneRepository(MemoryPreferences())
        assertTrue(repository.importConfigCodeResult(com.example.globalminusone.data.storage.ConfigurationCodec.encode(state)).isSuccess)
        val portal = PanelOverlayPortalState()
        var scopeChangeCount = 0
        val nav = SubPanelNavigationController(
            repository = repository,
            overlayPortal = portal,
            onScopeWillChange = { scopeChangeCount++ },
            clockMs = { 8_000L }
        )

        nav.open("", "sub-a")
        nav.open("sub-a", "sub-b")
        scopeChangeCount = 0
        portal.upsert("folder-popup") {}
        assertTrue(portal.hasEntries)
        assertTrue(nav.openSubPanelEditor("sub-b"))

        // Pruning a non-top ancestor keeps active scope sub-b and preserves its open portal.
        nav.pruneMissing(validIds = setOf("sub-b"))
        assertEquals(listOf("sub-b"), nav.stack.stack)
        assertTrue(portal.hasEntries)
        assertEquals(0, scopeChangeCount)
        assertEquals("sub-b", nav.editingSubPanelId)

        // dismissSubPanelEditor clears editingSubPanelId cleanly.
        nav.dismissSubPanelEditor()
        assertNull(nav.editingSubPanelId)

        // Pruning the active top scope clears overlayPortal, fires onScopeWillChange, and aligns to main panel.
        assertTrue(nav.openSubPanelEditor("sub-b"))
        nav.pruneMissing(validIds = emptySet())
        assertNull(nav.stack.currentId)
        assertFalse(portal.hasEntries)
        assertEquals(1, scopeChangeCount)
        assertNull(nav.editingSubPanelId)
        assertEquals(0, repository.state.value.currentPageIndex)
    }
}
