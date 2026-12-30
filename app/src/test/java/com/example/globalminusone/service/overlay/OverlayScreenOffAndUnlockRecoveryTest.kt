package com.example.globalminusone.service.overlay

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.service.overlay.OverlayReconcileSignal
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.shouldAutoRestoreOverlayOnUnlock
import com.example.globalminusone.service.overlay.shouldResetGhostPanelProgress
import com.example.globalminusone.service.overlay.shouldSettlePanelOnScreenOff
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayScreenOffAndUnlockRecoveryTest {

    @Test
    fun screenOffSettlesClosingAndHalfDraggedPanelsWithoutClosingFullyExpandedPanel() {
        assertTrue(
            shouldSettlePanelOnScreenOff(
                openProgress = 0.25f,
                panelClosing = true,
                panelExpanded = false,
                isAnimating = true
            )
        )
        assertTrue(
            shouldSettlePanelOnScreenOff(
                openProgress = 0.42f,
                panelClosing = false,
                panelExpanded = false,
                isAnimating = false
            )
        )
        assertFalse(
            shouldSettlePanelOnScreenOff(
                openProgress = 1.0f,
                panelClosing = false,
                panelExpanded = true,
                isAnimating = false
            )
        )
        assertFalse(
            shouldSettlePanelOnScreenOff(
                openProgress = 0f,
                panelClosing = true,
                panelExpanded = false,
                isAnimating = false
            )
        )
    }

    @Test
    fun ghostPanelProgressDetectsStaleNonZeroProgressAndProtectsActiveDragOrOpen() {
        assertTrue(
            shouldResetGhostPanelProgress(
                openProgress = 0.12f,
                panelVisibleNow = false,
                panelClosing = false,
                isAnimating = false,
                anyEdgeDragging = false
            )
        )
        assertTrue(
            shouldResetGhostPanelProgress(
                openProgress = 0.08f,
                panelVisibleNow = true,
                panelClosing = true,
                isAnimating = false,
                anyEdgeDragging = false
            )
        )
        assertTrue(
            shouldResetGhostPanelProgress(
                openProgress = 0.35f,
                panelVisibleNow = true,
                panelClosing = false,
                isAnimating = false,
                anyEdgeDragging = false
            )
        )
        assertFalse(
            shouldResetGhostPanelProgress(
                openProgress = 0.35f,
                panelVisibleNow = true,
                panelClosing = false,
                isAnimating = false,
                anyEdgeDragging = true
            )
        )
        assertFalse(
            shouldResetGhostPanelProgress(
                openProgress = 0.35f,
                panelVisibleNow = true,
                panelClosing = false,
                isAnimating = true,
                anyEdgeDragging = false
            )
        )
        assertFalse(
            shouldResetGhostPanelProgress(
                openProgress = 1.0f,
                panelVisibleNow = true,
                panelClosing = false,
                isAnimating = false,
                anyEdgeDragging = false
            )
        )
        assertFalse(
            shouldResetGhostPanelProgress(
                openProgress = 0f,
                panelVisibleNow = false,
                panelClosing = false,
                isAnimating = false,
                anyEdgeDragging = false
            )
        )
    }

    @Test
    fun unlockAutoRestoreRespectsPermissionsConfigAndRunningGuard() {
        assertTrue(
            shouldAutoRestoreOverlayOnUnlock(
                serviceEnabled = true,
                autoStartOnBoot = true,
                canDrawOverlays = true,
                isOverlayRunning = false,
                configDegraded = false
            )
        )
        assertFalse(
            shouldAutoRestoreOverlayOnUnlock(
                serviceEnabled = false,
                autoStartOnBoot = true,
                canDrawOverlays = true,
                isOverlayRunning = false,
                configDegraded = false
            )
        )
        assertFalse(
            shouldAutoRestoreOverlayOnUnlock(
                serviceEnabled = true,
                autoStartOnBoot = false,
                canDrawOverlays = true,
                isOverlayRunning = false,
                configDegraded = false
            )
        )
        assertFalse(
            shouldAutoRestoreOverlayOnUnlock(
                serviceEnabled = true,
                autoStartOnBoot = true,
                canDrawOverlays = false,
                isOverlayRunning = false,
                configDegraded = false
            )
        )
        assertFalse(
            shouldAutoRestoreOverlayOnUnlock(
                serviceEnabled = true,
                autoStartOnBoot = true,
                canDrawOverlays = true,
                isOverlayRunning = true,
                configDegraded = false
            )
        )
        assertFalse(
            shouldAutoRestoreOverlayOnUnlock(
                serviceEnabled = true,
                autoStartOnBoot = true,
                canDrawOverlays = true,
                isOverlayRunning = false,
                configDegraded = true
            )
        )
    }

    @Test
    fun reconcileSignalEmitsWithoutBlockingAndDeliversReason() = runBlocking {
        val deferred = async { OverlayReconcileSignal.requests.first() }
        // Yield once so collector subscribes before emitting
        kotlinx.coroutines.yield()
        assertTrue(OverlayReconcileSignal.request("activity_resume"))
        assertEquals("activity_resume", deferred.await())
    }

    @Test
    fun triggerVisibilityRecoversAfterGhostPanelClearAndPortraitReturn() {
        val state = GlobalMinusOneState(
            triggerConfig = TriggerConfig(
                serviceEnabled = true,
                landscapeBehavior = LandscapeTriggerBehavior.HIDE
            )
        )
        assertFalse(
            OverlayVisibilityPolicy.shouldShowTrigger(
                state = state,
                foregroundPackage = "",
                isLandscape = false,
                panelVisible = true
            )
        )
        assertTrue(
            OverlayVisibilityPolicy.shouldShowTrigger(
                state = state,
                foregroundPackage = "",
                isLandscape = false,
                panelVisible = false
            )
        )
        assertFalse(
            OverlayVisibilityPolicy.shouldShowTrigger(
                state = state,
                foregroundPackage = "",
                isLandscape = true,
                panelVisible = false
            )
        )
    }
}
