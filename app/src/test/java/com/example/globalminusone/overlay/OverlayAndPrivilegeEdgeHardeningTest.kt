package com.example.globalminusone.overlay

import android.view.WindowManager
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.service.overlay.OverlayWindowCoordination
import com.example.globalminusone.service.overlay.PanelFocusBlurSyncTarget
import com.example.globalminusone.service.overlay.PanelHiddenResetTarget
import com.example.globalminusone.service.overlay.PanelWindowPhase
import com.example.globalminusone.service.overlay.applyPanelHiddenWindowState
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.removePanelWindowView
import com.example.globalminusone.service.overlay.settlePanelOpenAnimationEnd
import com.example.globalminusone.service.overlay.syncPanelFocusAndBlurState
import com.example.globalminusone.system.media.executeDetachedRootAction
import com.example.globalminusone.system.update.AppUpdateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OverlayAndPrivilegeEdgeHardeningTest {

    @Test
    fun removePanelWindowViewRethrowsFatalErrorWithoutCallingFallback() {
        var fallbackCalled = false
        val fatal = AssertionError("fatal vm error")
        try {
            removePanelWindowView(
                removeImmediate = { throw fatal },
                removeFallback = { fallbackCalled = true }
            )
            fail("Expected AssertionError to be rethrown")
        } catch (err: AssertionError) {
            assertSame(fatal, err)
        }
        assertFalse("removeFallback must never run after fatal Error", fallbackCalled)

        // Non-fatal Exception falls back cleanly and returns fallback error if fallback also throws.
        var fallbackCount = 0
        val secondErr = IllegalStateException("not attached")
        val returned = removePanelWindowView(
            removeImmediate = { throw IllegalArgumentException("immediate failed") },
            removeFallback = {
                fallbackCount++
                throw secondErr
            }
        )
        assertEquals(1, fallbackCount)
        assertSame(secondErr, returned)
    }

    @Test
    fun calculateEdgeTriggerWindowLayoutGuardsInvalidDensityAndZeroScreenSize() {
        val cfg = TriggerConfig(touchOffsetPercent = 85, touchHeightPercent = 30)
        for (badDensity in listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f, -2f)) {
            val left = calculateEdgeTriggerWindowLayout(
                position = TriggerPosition.LEFT,
                screenWidth = 0,
                screenHeight = 0,
                density = badDensity,
                config = cfg,
                systemGestureInsets = 0 to 0,
                imeBottomPx = 0
            )
            assertTrue("LEFT width > 0 for density=$badDensity", left.width > 0)
            assertTrue("LEFT height > 0 for density=$badDensity", left.height > 0)
            assertTrue("LEFT x >= 0 for density=$badDensity", left.x >= 0)
            assertTrue("LEFT y >= 0 for density=$badDensity", left.y >= 0)

            val bottom = calculateEdgeTriggerWindowLayout(
                position = TriggerPosition.BOTTOM,
                screenWidth = 0,
                screenHeight = 0,
                density = badDensity,
                config = cfg,
                systemGestureInsets = 0 to 0,
                imeBottomPx = 0
            )
            assertTrue("BOTTOM width > 0 for density=$badDensity", bottom.width > 0)
            assertTrue("BOTTOM height > 0 for density=$badDensity", bottom.height > 0)
            assertTrue("BOTTOM x >= 0 for density=$badDensity", bottom.x >= 0)
            assertTrue("BOTTOM y >= 0 for density=$badDensity", bottom.y >= 0)
        }
    }

    @Test
    fun settlePanelOpenAnimationEndRollsBackVisibleZombieWindowOnFocusSyncFailure() {
        val coordination = OverlayWindowCoordination()
        coordination.beginOpening()

        var viewVisible = true
        var focusCleared = false
        var refreshHintActive = true
        var blurRadius = 32
        var layoutCommits = 0
        var powerGuardExpanded = true
        var openProgress = 1f
        var panelExpanded = true
        var triggerRefreshCount = 0
        var visibleWhenTriggerRefreshed = true
        var phaseWhenTriggerRefreshed: PanelWindowPhase? = null

        val target = object : PanelHiddenResetTarget {
            override val hasView: Boolean = true
            override var windowFlags: Int = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            override val isViewVisible: Boolean get() = viewVisible
            override fun clearFocusAndHideView() {
                focusCleared = true
                viewVisible = false
            }
            override fun resetRefreshRateHint(): Boolean {
                val changed = refreshHintActive
                refreshHintActive = false
                return changed
            }
            override fun resetBlur(): Boolean {
                val changed = blurRadius != 0
                blurRadius = 0
                return changed
            }
            override fun commitLayout() { layoutCommits++ }
            override fun onPowerGuardHidden() { powerGuardExpanded = false }
        }

        val settled = settlePanelOpenAnimationEnd(
            coordination = coordination,
            panelReady = true,
            syncFocusAndBlur = { false },
            rollbackToHidden = {
                openProgress = 0f
                applyPanelHiddenWindowState(coordination, target)
            },
            setPanelExpanded = { panelExpanded = it },
            onPowerGuardExpanded = { powerGuardExpanded = it },
            updateTriggerViewsVisibility = {
                triggerRefreshCount++
                visibleWhenTriggerRefreshed = target.isViewVisible
                phaseWhenTriggerRefreshed = coordination.phase
            }
        )

        assertFalse("Failed focus/blur sync must not settle panel as open", settled)
        assertEquals(PanelWindowPhase.HIDDEN, coordination.phase)
        assertEquals(0f, openProgress, 0.0001f)
        assertFalse("Panel view must be reset to GONE to avoid zombie overlay", viewVisible)
        assertTrue("Focus must be cleared during open rollback", focusCleared)
        assertFalse("High refresh rate hint must be reset on rollback", refreshHintActive)
        assertEquals(0, blurRadius)
        assertFalse("PowerGuard must be notified panel is hidden on rollback", powerGuardExpanded)
        assertFalse("Repository expanded flag must be false", panelExpanded)
        assertTrue(
            "Hidden flags must restore FLAG_NOT_TOUCHABLE and FLAG_NOT_FOCUSABLE",
            (target.windowFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0 &&
                (target.windowFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0
        )
        assertEquals(1, layoutCommits)
        assertEquals(1, triggerRefreshCount)
        assertFalse("isPanelVisible/panelVisibleNow must already be false before trigger refresh", visibleWhenTriggerRefreshed)
        assertEquals(PanelWindowPhase.HIDDEN, phaseWhenTriggerRefreshed)

        // Verify healthy open path still marks OPEN, expanded, and powerGuard active.
        coordination.beginOpening()
        viewVisible = true
        val opened = settlePanelOpenAnimationEnd(
            coordination = coordination,
            panelReady = true,
            syncFocusAndBlur = { true },
            rollbackToHidden = { fail("Rollback must not run when focus/blur sync succeeds") },
            setPanelExpanded = { panelExpanded = it },
            onPowerGuardExpanded = { powerGuardExpanded = it },
            updateTriggerViewsVisibility = { triggerRefreshCount++ }
        )
        assertTrue(opened)
        assertEquals(PanelWindowPhase.OPEN, coordination.phase)
        assertTrue(panelExpanded)
        assertTrue(powerGuardExpanded)
        assertEquals(2, triggerRefreshCount)
    }

    @Test
    fun syncPanelFocusAndBlurStateReturnsFalseWithoutMutatingStateWhenDetachedAndRollsBackOnUpdateFailure() {
        val coordination = OverlayWindowCoordination()
        coordination.beginOpening()
        val initialFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        var updateCalls = 0
        var requestFocusCalls = 0
        var blurApplyCalls = 0
        var failureCallbacks = 0
        var attached = false
        var shouldFailUpdate = false

        val target = object : PanelFocusBlurSyncTarget {
            override val hasView: Boolean = true
            override val isAttached: Boolean get() = attached
            override val isViewVisible: Boolean = true
            override val openProgress: Float = 1f
            override var windowFlags: Int = initialFlags
            override val supportsBlur: Boolean = true
            override var blurBehindRadius: Int = 12
            override val hasFocus: Boolean = false
            override fun applyBlurWithoutLayout(): Boolean {
                blurApplyCalls++
                blurBehindRadius = 28
                return true
            }
            override fun updateLayout() {
                updateCalls++
                if (shouldFailUpdate) throw IllegalStateException("wm update failed")
            }
            override fun requestFocus() { requestFocusCalls++ }
            override fun onUpdateFailure(focusChanged: Boolean, failure: Throwable) { failureCallbacks++ }
        }

        // 1) Detached view: must return false immediately with ZERO mutations to phase/flags/blur.
        assertFalse(syncPanelFocusAndBlurState(coordination, target))
        assertEquals(PanelWindowPhase.OPENING, coordination.phase)
        assertEquals(initialFlags, target.windowFlags)
        assertEquals(12, target.blurBehindRadius)
        assertEquals(0, blurApplyCalls)
        assertEquals(0, updateCalls)
        assertEquals(0, requestFocusCalls)
        assertEquals(0, failureCallbacks)

        // When detached at open-animation end, settlePanelOpenAnimationEnd must roll back to HIDDEN.
        var rolledBack = false
        var expanded = true
        val settled = settlePanelOpenAnimationEnd(
            coordination = coordination,
            panelReady = true,
            syncFocusAndBlur = { syncPanelFocusAndBlurState(coordination, target) },
            rollbackToHidden = {
                rolledBack = true
                coordination.markHidden()
            },
            setPanelExpanded = { expanded = it },
            onPowerGuardExpanded = { fail("PowerGuard must not expand on detached rollback") },
            updateTriggerViewsVisibility = {}
        )
        assertFalse(settled)
        assertTrue(rolledBack)
        assertFalse(expanded)
        assertEquals(PanelWindowPhase.HIDDEN, coordination.phase)

        // 2) Attached view with updateLayout failure: must roll back flags, phase (including EDGE_DRAGGING/OPENING), and blur.
        attached = true
        shouldFailUpdate = true
        coordination.beginOpening()
        assertFalse(syncPanelFocusAndBlurState(coordination, target))
        assertEquals(PanelWindowPhase.OPENING, coordination.phase)
        assertEquals(initialFlags, target.windowFlags)
        assertEquals(12, target.blurBehindRadius)
        assertEquals(1, updateCalls)
        assertEquals(1, failureCallbacks)
        assertEquals(0, requestFocusCalls)

        // 3) Attached view succeeding: updates flags, marks OPEN, applies blur, and requests focus.
        shouldFailUpdate = false
        assertTrue(syncPanelFocusAndBlurState(coordination, target))
        assertEquals(PanelWindowPhase.OPEN, coordination.phase)
        assertEquals(0, target.windowFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertEquals(28, target.blurBehindRadius)
        assertEquals(2, updateCalls)
        assertEquals(1, requestFocusCalls)
    }

    @Test
    fun executeDetachedRootActionUnblocksCancelledCallerWithoutCancellingUnderlyingWork() = runBlocking {
        val detachedScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val underlyingCompleted = CompletableDeferred<Boolean>()

            val caller = async(Dispatchers.Default) {
                executeDetachedRootAction(detachedScope) {
                    started.complete(Unit)
                    try {
                        release.await()
                        underlyingCompleted.complete(true)
                        "done"
                    } catch (c: CancellationException) {
                        underlyingCompleted.complete(false)
                        throw c
                    }
                }
            }
            started.await()
            caller.cancel()
            try {
                caller.await()
                fail("Cancelled caller should throw CancellationException")
            } catch (_: CancellationException) {
                // expected immediately while underlying work is still awaiting release
            }
            release.complete(Unit)
            assertTrue("Detached root action must finish without being cancelled", underlyingCompleted.await())
        } finally {
            detachedScope.cancel()
        }
    }

    @Test
    fun isStaleUpdateApkHandlesWallClockRollbackAndNormalExpiration() {
        val now = 1_700_000_000_000L
        val twoHours = AppUpdateManager.STALE_APK_MIN_AGE_MS

        // Fresh file (10 min old) -> keep
        assertFalse(AppUpdateManager.isStaleUpdateApk(now - 600_000L, twoHours, now))
        // Minor 30s future FS skew -> keep
        assertFalse(AppUpdateManager.isStaleUpdateApk(now + 30_000L, twoHours, now))
        // Wall clock rolled back by 5 minutes -> stale (must be cleaned instead of leaking)
        assertTrue(AppUpdateManager.isStaleUpdateApk(now + 300_000L, twoHours, now))
        // Invalid mtime <= 0 -> stale
        assertTrue(AppUpdateManager.isStaleUpdateApk(0L, twoHours, now))
        // Normal expiration (>= 2h) -> stale
        assertTrue(AppUpdateManager.isStaleUpdateApk(now - twoHours, twoHours, now))
        // minAgeMs <= 0 -> always clean
        assertTrue(AppUpdateManager.isStaleUpdateApk(now, 0L, now))
    }
}
