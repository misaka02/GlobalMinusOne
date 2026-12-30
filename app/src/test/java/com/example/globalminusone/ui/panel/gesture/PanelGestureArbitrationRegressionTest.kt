package com.example.globalminusone.ui.panel.gesture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.globalminusone.ui.panel.editor.HeldDragIntent
import com.example.globalminusone.ui.panel.editor.resolveCardResizeHandleSpec
import com.example.globalminusone.ui.panel.editor.resolveHoldDriftPx
import com.example.globalminusone.ui.panel.editor.tryClaimCardEditHold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelGestureArbitrationRegressionTest {

    @Test
    fun gestureOwnershipResetTransientClaimsClearsLeakedLocksAndRejectsNonFiniteBounds() {
        val ownership = PanelGestureOwnership()
        val horizontalSlider = Any()
        val verticalSlider = Any()
        val holdCard = Any()

        ownership.acquire(horizontalSlider, PanelGestureAxis.Horizontal, blocksDescendants = true)
        ownership.acquire(verticalSlider, PanelGestureAxis.Vertical, blocksDescendants = true)
        assertTrue(ownership.exclusiveHorizontalActive)
        assertTrue(ownership.exclusiveVerticalActive)
        assertTrue(ownership.claimHold(epoch = 100L, owner = holdCard))

        // Record a valid bound for bad-card first, then overwrite with NaN/Infinity bounds and verify rejection.
        ownership.recordCard("bad-card", Rect(200f, 200f, 300f, 300f))
        assertTrue(ownership.hitsCard(Offset(250f, 250f)))
        ownership.recordCard("bad-card", Rect(Float.NaN, 0f, 400f, 400f))
        assertFalse(ownership.hitsCard(Offset(250f, 250f)))
        ownership.recordCard("bad-card-inf", Rect(0f, Float.POSITIVE_INFINITY, 400f, 400f))
        assertFalse(ownership.hitsCard(Offset(250f, 250f)))

        ownership.recordCard("good-card", Rect(10f, 10f, 110f, 110f))
        assertTrue(ownership.hitsCard(Offset(50f, 50f)))
        assertFalse(ownership.hitsCard(Offset(Float.NaN, 50f)))
        assertFalse(ownership.hitsCard(Offset(Float.POSITIVE_INFINITY, 50f)))

        // Simulate OS window hide/detach without ACTION_CANCEL.
        ownership.resetTransientClaims()

        assertFalse(ownership.active)
        assertFalse(ownership.exclusiveHorizontalActive)
        assertFalse(ownership.exclusiveVerticalActive)
        // New gesture on same epoch can claim cleanly after reset.
        val nextCard = Any()
        assertTrue(ownership.claimHold(epoch = 100L, owner = nextCard))
        ownership.releaseAll(nextCard)
    }

    @Test
    fun blockedCardEditHoldNeverLeaksHoldOwnerAndCrossEpochCannotStealActiveHold() {
        val ownership = PanelGestureOwnership()
        ownership.recordCard("card-1", Rect(0f, 0f, 100f, 100f))

        // Background long-press blocked by hitting a card must NOT claim or leak holdOwner.
        val bgObserver = Any()
        assertFalse(
            tryClaimCardEditHold(
                ownership = ownership,
                epoch = 100L,
                owner = bgObserver,
                ignoreOwnedGesture = true,
                requireIdleOwnership = true,
                rootPoint = Offset(50f, 50f)
            )
        )
        // A legitimate card hold on the same epoch MUST still succeed cleanly.
        val cardObserver = Any()
        assertTrue(
            tryClaimCardEditHold(
                ownership = ownership,
                epoch = 100L,
                owner = cardObserver,
                ignoreOwnedGesture = false,
                requireIdleOwnership = true,
                rootPoint = Offset(50f, 50f)
            )
        )
        // While cardObserver holds epoch 100L, another observer on a later epoch must NOT steal holdOwner.
        val secondObserver = Any()
        assertFalse(ownership.claimHold(epoch = 200L, owner = secondObserver))
        // Blocked call while ownership is active also preserves existing holdOwner.
        ownership.acquire(cardObserver, PanelGestureAxis.Vertical)
        assertFalse(
            tryClaimCardEditHold(
                ownership = ownership,
                epoch = 300L,
                owner = bgObserver,
                ignoreOwnedGesture = true,
                requireIdleOwnership = false,
                rootPoint = Offset(200f, 200f)
            )
        )
        assertTrue(ownership.claimHold(epoch = 100L, owner = cardObserver))

        ownership.releaseAll(cardObserver)
        // After release, subsequent long-press can claim cleanly.
        assertTrue(ownership.claimHold(epoch = 200L, owner = secondObserver))
        ownership.releaseHold(secondObserver)
    }

    @Test
    fun scrollArbitrationPreservesVerticalClaimAcrossZeroDeltaPauseAndReleasesOnMultiTouchOrNaN() {
        val tracker = ScrollGestureArbitrationTracker(touchSlopPx = 8f)
        val canScrollDownOnly: (Float) -> Boolean = { dy -> dy < 0f }

        // Small jitter below slop does not claim.
        assertNull(tracker.observe(dx = 0f, dy = -4f, pressed = true, consumed = false, canScrollVertically = canScrollDownOnly))
        // Exceeding slop vertically claims Vertical.
        assertEquals(
            PanelGestureAxis.Vertical,
            tracker.observe(dx = 0f, dy = -12f, pressed = true, consumed = false, canScrollVertically = canScrollDownOnly)
        )
        // Zero-delta pause frame mid-scroll MUST keep Vertical ownership instead of flickering off.
        assertEquals(
            PanelGestureAxis.Vertical,
            tracker.observe(dx = 0f, dy = 0f, pressed = true, consumed = false, canScrollVertically = canScrollDownOnly)
        )
        // Reverse drag upward when cannot scroll backward releases cleanly.
        assertNull(
            tracker.observe(dx = 0f, dy = 2f, pressed = true, consumed = false, canScrollVertically = canScrollDownOnly)
        )
        // Resuming downward re-acquires.
        assertEquals(
            PanelGestureAxis.Vertical,
            tracker.observe(dx = 0f, dy = -3f, pressed = true, consumed = false, canScrollVertically = canScrollDownOnly)
        )
        // Second finger down cancels single-pointer scroll ownership.
        assertNull(
            tracker.observe(dx = 0f, dy = -4f, pressed = true, consumed = false, pointerCount = 2, canScrollVertically = canScrollDownOnly)
        )
        // Non-finite touch delta fails closed.
        assertNull(
            tracker.observe(dx = Float.NaN, dy = -20f, pressed = true, consumed = false, canScrollVertically = canScrollDownOnly)
        )
        // Pointer lift releases.
        assertNull(
            tracker.observe(dx = 0f, dy = 0f, pressed = false, consumed = false, canScrollVertically = canScrollDownOnly)
        )
    }

    @Test
    fun scrollArbitrationFallbackDetectsConsumedHorizontalVsVerticalAxes() {
        val horizontal = ScrollGestureArbitrationTracker(touchSlopPx = 8f)
        assertNull(horizontal.observe(dx = 15f, dy = 2f, pressed = true, consumed = false))
        assertEquals(
            PanelGestureAxis.Horizontal,
            horizontal.observe(dx = 10f, dy = 1f, pressed = true, consumed = true)
        )
        // NaN after lock release must not re-acquire axis lock; next valid gesture re-acquires cleanly.
        assertNull(horizontal.observe(dx = 0f, dy = 0f, pressed = false, consumed = false))
        assertNull(horizontal.observe(dx = Float.NaN, dy = 1f, pressed = true, consumed = true))
        assertEquals(
            PanelGestureAxis.Horizontal,
            horizontal.observe(dx = 12f, dy = 1f, pressed = true, consumed = true)
        )
        assertNull(horizontal.observe(dx = 0f, dy = 0f, pressed = false, consumed = false))

        assertFalse(ownsVerticalScroll(Float.NaN, 20f, 8f, true))
        assertFalse(ownsVerticalScroll(0f, Float.POSITIVE_INFINITY, 8f, true))
        assertFalse(ownsVerticalScroll(0f, 20f, Float.NaN, true))
        assertTrue(ownsVerticalScroll(2f, 20f, -5f, true))
    }

    @Test
    fun stationaryHoldAndBackgroundTapPoliciesFailClosedOnNaNOutAndBackAndMultiTouch() {
        // NaN movement must immediately cancel StationaryHoldPolicy (never bypass drift checks).
        val nanHold = StationaryHoldPolicy(maxDriftPx = 18f, maxPathPx = 45f)
        assertFalse(nanHold.observe(Float.NaN, 0f, pointers = 1, pressed = true, consumedMovement = false))
        assertTrue(nanHold.cancelled)

        // NaN threshold sanitizes to 0f so any movement cancels instead of permanently returning false.
        val nanThresholdHold = StationaryHoldPolicy(maxDriftPx = Float.NaN, maxPathPx = Float.NaN)
        assertFalse(nanThresholdHold.observe(1f, 0f, pointers = 1, pressed = true, consumedMovement = false))
        assertTrue(nanThresholdHold.cancelled)

        // Out-and-back swipe inside drift radius still cancels on path limit.
        val outAndBackHold = StationaryHoldPolicy(maxDriftPx = 20f, maxPathPx = 30f)
        assertTrue(outAndBackHold.observe(18f, 0f, pointers = 1, pressed = true, consumedMovement = false))
        assertFalse(outAndBackHold.observe(-18f, 0f, pointers = 1, pressed = true, consumedMovement = false))
        assertTrue(outAndBackHold.cancelled)

        // BackgroundTapPolicy rejects out-and-back drag, multi-touch, timeout, and NaN coordinates.
        val tapOutAndBack = BackgroundTapPolicy(100f, 100f, downTimeMillis = 1_000L, touchSlopPx = 12f, longPressMillis = 400L)
        tapOutAndBack.observe(115f, 100f, timeMillis = 1_050L, pointerCount = 1)
        tapOutAndBack.observe(100f, 100f, timeMillis = 1_100L, pointerCount = 1)
        assertTrue(tapOutAndBack.cancelled)

        val tapNaN = BackgroundTapPolicy(Float.NaN, 100f, downTimeMillis = 1_000L, touchSlopPx = 12f, longPressMillis = 400L)
        assertTrue(tapNaN.cancelled)

        val tapMultiTouch = BackgroundTapPolicy(100f, 100f, downTimeMillis = 1_000L, touchSlopPx = 12f, longPressMillis = 400L)
        tapMultiTouch.observe(101f, 100f, timeMillis = 1_020L, pointerCount = 2)
        assertTrue(tapMultiTouch.cancelled)

        val tapTimeout = BackgroundTapPolicy(100f, 100f, downTimeMillis = 1_000L, touchSlopPx = 12f, longPressMillis = 400L)
        tapTimeout.observe(100f, 100f, timeMillis = 1_450L, pointerCount = 1)
        assertTrue("Holding past longPressMillis must cancel BackgroundTapPolicy", tapTimeout.cancelled)
    }

    @Test
    fun resizeHoldDriftAndFlingPoliciesSanitizeNonFiniteAndZeroInputs() {
        assertEquals(6 to 4, resizedCardSize(6, 4, Float.NaN, Float.POSITIVE_INFINITY, 0f, Float.NaN, columns = 24))
        assertEquals(1 to 1, resizedCardSize(6, 4, -5000f, -5000f, 10f, 10f, columns = 24))
        // Huge finite Float deltas must clamp to upper/lower bounds instead of overflowing signed Int.
        assertEquals(24 to 120, resizedCardSize(6, 4, Float.MAX_VALUE, Float.MAX_VALUE, 1f, 1f, columns = 24))
        assertEquals(1 to 1, resizedCardSize(6, 4, -Float.MAX_VALUE, -Float.MAX_VALUE, 1f, 1f, columns = 24))
        assertEquals(0f, stableContentExtent(Float.NaN, scroll = -10, viewport = Float.NEGATIVE_INFINITY), 0.001f)
        assertEquals(0f, resolveFreeCanvasBaseHeightPx(Float.NaN, Float.NaN, isEditMode = true, isInteracting = true, editBottomBufferPx = Float.NaN), 0.001f)

        val holdDrift = resolveHoldDriftPx(density = Float.NaN, touchSlopPx = -10f)
        assertEquals(6f, holdDrift, 0.001f)

        val intent = HeldDragIntent(Float.NaN)
        assertTrue(intent.move(1f, 0f))

        val spec = resolveCardResizeHandleSpec(Float.NaN, Float.NEGATIVE_INFINITY)
        assertEquals(24f, spec.cornerSizeDp, 0.001f)
        assertFalse(spec.showEdgeHandles)
    }
}
