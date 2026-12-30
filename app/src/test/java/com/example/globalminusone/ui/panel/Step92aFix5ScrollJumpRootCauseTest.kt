package com.example.globalminusone.ui.panel

import androidx.compose.foundation.MutatePriority
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.ui.panel.cards.SliderScrubPhase
import com.example.globalminusone.ui.panel.cards.SliderScrubTracker
import com.example.globalminusone.ui.panel.editor.isConsumedScrollMotion
import com.example.globalminusone.ui.panel.gesture.ListScrollResetTracker
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelSwipeAxisLock
import com.example.globalminusone.ui.panel.gesture.ScrollGestureArbitrationTracker
import com.example.globalminusone.ui.panel.layout.LinearViewportAnchor
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
import com.example.globalminusone.ui.panel.layout.ViewportVisit
import com.example.globalminusone.ui.panel.layout.isExplicitViewportRevisionReset
import com.example.globalminusone.ui.panel.layout.resolveLinearRestoreTarget
import com.example.globalminusone.ui.panel.layout.restoreSavedScrollOffset
import com.example.globalminusone.ui.panel.layout.shouldRequestLinearViewportRestore
import com.example.globalminusone.ui.panel.layout.shouldRestoreLinearViewport
import com.example.globalminusone.ui.panel.layout.shouldRestoreScrollableViewport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 9.2a-fix5 root-cause behavioral regression suite covering the complete scroll chain:
 * - ResidentLoopPager rejected vertical/diagonal touch never flickers pagerState.isScrollInProgress
 *   or LocalPageViewportActive, while cancelled active pager drags still recover cleanly.
 * - PageViewportStore (Free / Grid / Linear) keeps live scroll positions untouched across
 *   pageActive transitions, stale/zero saved offsets, null linearAnchor, and fling completion.
 * - User drag starting during the restore wait window wins immediately without late snap-back.
 * - Diagonal fast vertical swipes keep vertical axis lock, resist long-press false triggers on
 *   scrolling cards, and avoid premature vertical slider lock below touchSlop.
 * - IndexedAppDrawer / IndexedSelectionList / KeyboardCandidate* never jump to item 0 on
 *   initial mount, composition re-entry, column jitter, or background topPackage reorder.
 * - Legitimate configuration restores, edit discards (including rollback to 0), and Linear
 *   edit-mode exits preserve exact restoration semantics.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Step92aFix5ScrollJumpRootCauseTest {

    @Test
    fun `rejected vertical touch inside pager scrollable never flickers isScrollInProgress and cancelled drag recovers`() = runTest {
        val pager = ResidentLoopPagerState(initialRealPage = 0, pageCount = 3)
        pager.pageWidthPx = 400f
        pager.lockedGestureAxis = PanelGestureAxis.Vertical

        val enteredScroll = CompletableDeferred<Unit>()
        val releaseScroll = CompletableDeferred<Unit>()
        val rejectedTouchJob = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            pager.scrollableState.scroll(MutatePriority.UserInput) {
                val consumed = scrollBy(48f)
                assertEquals(0f, consumed, 0f)
                enteredScroll.complete(Unit)
                releaseScroll.await()
            }
        }
        enteredScroll.await()
        assertTrue("Raw Compose ScrollableState is active during rejected touch", pager.scrollableState.isScrollInProgress)
        assertFalse(
            "Pager isScrollInProgress must stay false when no horizontal drag/animation occurred so LocalPageViewportActive never flickers",
            pager.isScrollInProgress
        )
        assertEquals(0f, pager.position, 0f)
        releaseScroll.complete(Unit)
        rejectedTouchJob.join()
        assertFalse(pager.isScrollInProgress)

        // Accepted horizontal drag DOES flip isScrollInProgress, and if Compose cancels the drag
        // without calling performFling, releaseInterruptedDragIfIdle + recoverIfUnsettled snaps cleanly.
        pager.lockedGestureAxis = PanelGestureAxis.Horizontal
        val dragEntered = CompletableDeferred<Unit>()
        val dragCancelled = CompletableDeferred<Unit>()
        val dragJob = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            pager.scrollableState.scroll(MutatePriority.UserInput) {
                assertEquals(120f, scrollBy(120f), 0.01f)
                dragEntered.complete(Unit)
                dragCancelled.await()
            }
        }
        dragEntered.await()
        assertTrue(pager.dragActive)
        assertTrue(pager.isScrollInProgress)
        assertEquals(0.30f, pager.position, 0.001f)
        assertFalse("Active scrolling drag must not be released early", pager.releaseInterruptedDragIfIdle())

        dragCancelled.complete(Unit)
        dragJob.join()
        assertFalse(pager.scrollableState.isScrollInProgress)
        assertTrue("Orphaned drag after raw scroll exit must release cleanly", pager.releaseInterruptedDragIfIdle())
        assertFalse(pager.dragActive)
        assertFalse(pager.isScrollInProgress)
        pager.recoverIfUnsettled(animMs = 0)
        assertEquals(0f, pager.position, 0.001f)
        assertEquals(0, pager.settledRealPage)
    }

    @Test
    fun `pageActive flicker stale zero memory and null linearAnchor never yank live scroll back to top`() = runTest {
        val store = PageViewportStore()
        val memory = store.page("page-free")
        val scrollStateToken = Any()
        val visit = ViewportVisit().apply {
            active = true
            restoreRevision = memory.restoreRevision
            observedScrollState = scrollStateToken
        }

        // Simulate pageActive true -> false -> true while user fast-scrolled to 1200px and savedOffsetPx lagged at 0.
        visit.active = false
        assertFalse(
            "Returning pageActive=true on same mounted ScrollState and revision must NOT re-trigger restore",
            shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = memory.restoreRevision, scrollState = scrollStateToken)
        )

        // Even on initial attach (allowZeroReset = false), savedOffsetPx == 0 or stale savedOffsetPx == 240
        // must NEVER overwrite a live non-zero scroll position.
        var liveScroll = 1200
        assertTrue(
            restoreSavedScrollOffset(
                readValue = { liveScroll },
                readMaxValue = { 2400 },
                isScrollInProgress = { false },
                scrollTo = { liveScroll = it },
                savedOffsetPx = 0,
                allowZeroReset = false
            )
        )
        assertEquals("Initial attach with 0 savedOffset must never scrollTo(0)", 1200, liveScroll)

        assertTrue(
            restoreSavedScrollOffset(
                readValue = { liveScroll },
                readMaxValue = { 2400 },
                isScrollInProgress = { false },
                scrollTo = { liveScroll = it },
                savedOffsetPx = 240,
                allowZeroReset = false
            )
        )
        assertEquals("Initial attach must never yank live non-zero scroll back to stale savedOffset", 1200, liveScroll)

        // Linear page: active flicker with null linearAnchor must NOT trigger restore or requestScrollToItem(0, 0).
        val linearVisit = ViewportVisit().apply {
            active = false
            editing = false
            restoreRevision = memory.restoreRevision
        }
        assertFalse(shouldRestoreLinearViewport(linearVisit, active = true, restoreRevision = memory.restoreRevision))
        val ids = listOf("c1", "c2", "c3", "c4")
        assertNull(
            "Initial attach with null linearAnchor must never force requestScrollToItem(0, 0)",
            resolveLinearRestoreTarget(
                anchor = null,
                componentIds = ids,
                currentFirstIndex = 3,
                currentFirstOffset = 90,
                allowZeroReset = false
            )
        )
        assertNull(
            "Initial attach with stale anchor must never yank already-scrolled live list",
            resolveLinearRestoreTarget(
                anchor = LinearViewportAnchor("c2", 16, 1),
                componentIds = ids,
                currentFirstIndex = 3,
                currentFirstOffset = 90,
                allowZeroReset = false,
                allowOverwriteLivePosition = false
            )
        )
    }

    @Test
    fun `user starting drag during restore wait window wins immediately without snapping back on fling stop`() = runTest {
        val maxScroll = mutableIntStateOf(0)
        val liveValue = mutableIntStateOf(0)
        val scrolling = mutableStateOf(false)
        var scrollToCalls = 0

        var restoreResult = false
        val restoreJob = launch {
            restoreResult = restoreSavedScrollOffset(
                readValue = { liveValue.intValue },
                readMaxValue = { maxScroll.intValue },
                isScrollInProgress = { scrolling.value },
                scrollTo = {
                    scrollToCalls++
                    liveValue.intValue = it
                },
                savedOffsetPx = 600,
                maxWaitMs = 250L,
                allowZeroReset = false
            )
        }
        runCurrent()

        // 40ms into the wait window, layout measures and user starts a fast swipe to 1100px.
        launch {
            delay(40L)
            maxScroll.intValue = 2200
            scrolling.value = true
            liveValue.intValue = 1100
            Snapshot.sendApplyNotifications()
        }
        advanceTimeBy(50L)
        runCurrent()
        restoreJob.join()

        assertTrue("User takeover during initial restore wait must mark restore completed so fling end never snaps back", restoreResult)
        assertEquals(0, scrollToCalls)
        assertEquals(1100, liveValue.intValue)
    }

    @Test
    fun `diagonal fast vertical swipe keeps vertical lock resists scrolling long-press and avoids sub-slop vertical slider grab`() {
        // 1. Unified 2D pager axis lock classifies 52-deg diagonal vertical swipe (dx=20, dy=-26) as Vertical.
        val pagerLock = PanelSwipeAxisLock(touchSlopPx = 16f)
        assertEquals(PanelGestureAxis.Vertical, pagerLock.observe(dx = 20f, dy = -26f))
        // Subsequent lateral drift does not flip an already-locked Vertical gesture to Horizontal.
        assertEquals(PanelGestureAxis.Vertical, pagerLock.observe(dx = 40f, dy = -5f))

        // 2. ScrollGestureArbitrationTracker latches vertical axis across mid-scroll lateral thumb drift,
        // while still yielding cleanly at scroll boundary or multi-touch.
        val arbitration = ScrollGestureArbitrationTracker(touchSlopPx = 16f)
        assertEquals(
            PanelGestureAxis.Vertical,
            arbitration.observe(dx = 8f, dy = -24f, pressed = true, consumed = false) { dy -> dy < 0f }
        )
        assertEquals(
            PanelGestureAxis.Vertical,
            arbitration.observe(dx = 45f, dy = -12f, pressed = true, consumed = false) { dy -> dy < 0f }
        )
        assertNull(
            "Reaching boundary in reverse direction still releases ownership cleanly",
            arbitration.observe(dx = 0f, dy = 10f, pressed = true, consumed = false) { dy -> dy < 0f }
        )
        assertNull(
            "Multi-touch resets locked vertical axis cleanly",
            arbitration.observe(dx = 0f, dy = -20f, pressed = true, consumed = false, pointerCount = 2) { dy -> dy < 0f }
        )

        // 3. Consumed MOVE cancels cardLongPressToEdit even when local delta is Offset.Zero (card moving with scroll).
        assertTrue(isConsumedScrollMotion(isConsumed = true, delta = Offset.Zero, eventType = PointerEventType.Move))
        assertFalse(isConsumedScrollMotion(isConsumed = false, delta = Offset.Zero, eventType = PointerEventType.Move))
        assertFalse(isConsumedScrollMotion(isConsumed = true, delta = Offset.Zero, eventType = PointerEventType.Press))
        assertTrue(isConsumedScrollMotion(isConsumed = true, delta = Offset(0f, -2f), eventType = PointerEventType.Unknown))

        // 4. Vertical slider with scrubSlopPx == touchSlop does not hijack fast vertical swipes below touchSlop.
        val verticalSlider = SliderScrubTracker(isVertical = true, touchSlopPx = 16f, scrubSlopPx = 16f)
        assertEquals(SliderScrubPhase.WAITING, verticalSlider.observeMove(dx = 2f, dy = -14f, isConsumed = false))
        assertEquals(SliderScrubPhase.SCRUBBING, verticalSlider.observeMove(dx = 2f, dy = -18f, isConsumed = false))
    }

    @Test
    fun `listScrollResetTracker prevents top jumps on reentry columns jitter and background topPackage reorder`() {
        // IndexedAppDrawer: initial "" and unchanged "" re-entry do NOT reset; filter change DOES reset.
        val drawerTracker = ListScrollResetTracker("")
        assertFalse(drawerTracker.shouldReset(""))
        assertFalse(drawerTracker.shouldReset(""))
        assertTrue(drawerTracker.shouldReset("wx"))
        assertFalse(drawerTracker.shouldReset("wx"))
        assertTrue(drawerTracker.shouldReset(""))

        // IndexedSelectionList: tracks query only (columns jitter never resets scroll).
        val selectionTracker = ListScrollResetTracker("")
        assertFalse(selectionTracker.shouldReset(""))
        assertTrue(selectionTracker.shouldReset("chrome"))
        assertFalse(selectionTracker.shouldReset("chrome"))

        // KeyboardCandidateGridOverlay & KeyboardCandidateStrip: topPackage excluded from key,
        // so background top-item reordering never resets while query/mode changes do.
        val gridKey0 = listOf("", "T9", false, KeyboardCandidateOrderMode.THUMB_FIRST)
        val gridTracker = ListScrollResetTracker(gridKey0)
        assertFalse(gridTracker.shouldReset(listOf("", "T9", false, KeyboardCandidateOrderMode.THUMB_FIRST)))
        assertTrue(gridTracker.shouldReset(listOf("a", "T9", false, KeyboardCandidateOrderMode.THUMB_FIRST)))
        assertTrue(gridTracker.shouldReset(listOf("a", "T9", false, KeyboardCandidateOrderMode.READING_ORDER)))

        val stripTracker = ListScrollResetTracker("" to KeyboardCandidateOrderMode.THUMB_FIRST)
        assertFalse(stripTracker.shouldReset("" to KeyboardCandidateOrderMode.THUMB_FIRST))
        assertTrue(stripTracker.shouldReset("g" to KeyboardCandidateOrderMode.THUMB_FIRST))
        assertTrue(stripTracker.shouldReset("g" to KeyboardCandidateOrderMode.READING_ORDER))
    }

    @Test
    fun `explicit config restore edit discard and linear edit exit retain exact restore semantics`() = runTest {
        val store = PageViewportStore()
        val page = store.page("p1")
        val scrollToken = Any()
        val visit = ViewportVisit().apply {
            active = true
            restoreRevision = page.restoreRevision
            observedScrollState = scrollToken
        }

        // 1. Edit discard back to top (0px) explicitly resets live scrolled offset to 0.
        store.beginEditing()
        page.recordFreeScroll(850, page.restoreRevision)
        store.finishEditing(save = false)
        assertTrue(isExplicitViewportRevisionReset(visit, page.restoreRevision))
        assertTrue(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = page.restoreRevision, scrollState = scrollToken))

        // If user is mid-fling when explicit reset to 0 arrives, return false so observer retries once idle.
        var scrollValue = 850
        assertFalse(
            restoreSavedScrollOffset(
                readValue = { scrollValue },
                readMaxValue = { 1600 },
                isScrollInProgress = { true },
                scrollTo = { scrollValue = it },
                savedOffsetPx = 0,
                allowZeroReset = true
            )
        )
        assertEquals(850, scrollValue)
        assertTrue(
            restoreSavedScrollOffset(
                readValue = { scrollValue },
                readMaxValue = { 1600 },
                isScrollInProgress = { false },
                scrollTo = { scrollValue = it },
                savedOffsetPx = 0,
                allowZeroReset = true
            )
        )
        assertEquals(0, scrollValue)

        // 2. Configuration restore generation advance triggers explicit reset on both Scrollable and Linear pages.
        visit.restoreRevision = page.restoreRevision
        assertTrue(store.syncRestoreGeneration(1L))
        val freshPage = store.page("p1")
        assertTrue(isExplicitViewportRevisionReset(visit, freshPage.restoreRevision))
        assertTrue(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = freshPage.restoreRevision, scrollState = scrollToken))

        val ids = listOf("c1", "c2", "c3", "c4")
        assertEquals(
            0 to 0,
            resolveLinearRestoreTarget(
                anchor = null,
                componentIds = ids,
                currentFirstIndex = 2,
                currentFirstOffset = 50,
                allowZeroReset = true
            )
        )

        // 3. Exiting EditableLinearPage (visit.editing == true) syncs LazyListState to the edited anchor,
        // and defers cleanly when list.isScrollInProgress is true.
        val linearVisit = ViewportVisit().apply {
            active = true
            editing = true
            restoreRevision = freshPage.restoreRevision
        }
        assertTrue(shouldRestoreLinearViewport(linearVisit, active = true, restoreRevision = freshPage.restoreRevision))
        assertFalse(shouldRequestLinearViewportRestore(needsRestore = true, isScrollInProgress = true))
        assertEquals(
            3 to 18,
            resolveLinearRestoreTarget(
                anchor = LinearViewportAnchor("c4", 18, 3),
                componentIds = ids,
                currentFirstIndex = 1,
                currentFirstOffset = 0,
                allowZeroReset = false,
                allowOverwriteLivePosition = true
            )
        )
    }
}
