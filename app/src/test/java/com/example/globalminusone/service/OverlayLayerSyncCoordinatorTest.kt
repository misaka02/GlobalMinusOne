package com.example.globalminusone.service

import android.view.WindowManager
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.service.overlay.EdgeTriggerDetachRecovery
import com.example.globalminusone.service.overlay.GestureMode
import com.example.globalminusone.service.overlay.OverlayLayerSyncCoordinator
import com.example.globalminusone.service.overlay.OverlayWindowCoordination
import com.example.globalminusone.service.overlay.areTriggerSpotsAttached
import com.example.globalminusone.service.overlay.collectWhileActive
import com.example.globalminusone.service.overlay.computePanelFlagsForPrepare
import com.example.globalminusone.service.overlay.isBadTokenOverlayError
import com.example.globalminusone.service.overlay.isOverlayCoreWindowsReady
import com.example.globalminusone.service.overlay.isOverlayWindowAttachedState
import com.example.globalminusone.service.overlay.resolveEdgeDragTermination
import com.example.globalminusone.service.overlay.syncTriggerAfterPanelPrepare
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayLayerSyncCoordinatorTest {

    private class FakeScheduler {
        data class Task(val delayMs: Long, val block: () -> Unit, var cancelled: Boolean = false)

        val tasks = mutableListOf<Task>()

        fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
            val task = Task(delayMs, block)
            tasks += task
            return { task.cancelled = true }
        }

        fun runNext(): Long? {
            val next = tasks.firstOrNull { !it.cancelled } ?: return null
            tasks.remove(next)
            next.block()
            return next.delayMs
        }

        fun pendingTasks(): List<Task> = tasks.filter { !it.cancelled }
    }

    private class Fixture {
        val scheduler = FakeScheduler()
        var active = true
        var accConnected = false
        var highestOverlay = true
        var accLayerActive = false
        var edgeDragging = false
        var lastError: String? = null

        val layerSyncs = mutableListOf<Boolean>()
        var triggerSyncs = 0
        var ballSyncs = 0
        val configRestoreSyncs = mutableListOf<Boolean>()
        val statusOnlySyncs = mutableListOf<Boolean>()
        var onLayerSyncHook: (() -> Unit)? = null
        var onTriggerSyncHook: (() -> Unit)? = null

        val coordinator = OverlayLayerSyncCoordinator(
            schedule = scheduler::schedule,
            isActive = { active },
            isAccessibilityConnected = { accConnected },
            isHighestOverlayRequested = { highestOverlay },
            isAccessibilityLayerActive = { accLayerActive },
            isEdgeDragging = { edgeDragging },
            hasBadTokenAccessibilityFailure = { isBadTokenOverlayError(lastError) },
            performLayerSync = { reset ->
                layerSyncs += reset
                onLayerSyncHook?.invoke()
            },
            performTriggerSync = {
                triggerSyncs += 1
                onTriggerSyncHook?.invoke()
            },
            performBallSync = { ballSyncs += 1 },
            performConfigRestoreSync = { windowsAlreadySynced ->
                configRestoreSyncs += windowsAlreadySynced
            },
            onStatusOnlySync = { reset -> statusOnlySyncs += reset }
        )
    }

    @Test
    fun reconnectDebouncesRapidPulseRebindTransitions() {
        val f = Fixture()
        f.accConnected = true

        f.coordinator.onAccessibilityConnectionChanged(true)
        assertTrue(f.layerSyncs.isEmpty())
        assertEquals(1, f.scheduler.pendingTasks().size)
        assertEquals(OverlayLayerSyncCoordinator.RECONNECT_DEBOUNCE_MS, f.scheduler.pendingTasks().single().delayMs)

        // Second rapid true cancels the first debounce task and schedules a fresh one.
        f.coordinator.onAccessibilityConnectionChanged(true)
        assertEquals(1, f.scheduler.pendingTasks().size)
        assertTrue(f.layerSyncs.isEmpty())

        assertEquals(OverlayLayerSyncCoordinator.RECONNECT_DEBOUNCE_MS, f.scheduler.runNext())
        assertEquals(listOf(true), f.layerSyncs)
        assertTrue(f.scheduler.pendingTasks().isEmpty())
    }

    @Test
    fun disconnectCancelsPendingDebounceAndDowngradesImmediately() {
        val f = Fixture()
        f.accConnected = true
        f.accLayerActive = true

        f.coordinator.onAccessibilityConnectionChanged(true)
        assertEquals(1, f.scheduler.pendingTasks().size)

        f.accConnected = false
        f.coordinator.onAccessibilityConnectionChanged(false)
        assertTrue(f.scheduler.pendingTasks().isEmpty())
        assertEquals(listOf(true), f.layerSyncs)
        assertEquals(0, f.coordinator.currentRetryAttempts)
    }

    @Test
    fun badTokenRetriesAreBoundedToMaxAttemptsAndStopOnSuccessOrNonBadToken() {
        val f = Fixture()
        f.accConnected = true
        f.lastError = "BadTokenException: Unable to add window -- token BinderProxy is not valid"

        f.coordinator.onAccessibilityConnectionChanged(true)
        assertEquals(OverlayLayerSyncCoordinator.RECONNECT_DEBOUNCE_MS, f.scheduler.runNext())
        assertEquals(1, f.layerSyncs.size)
        assertEquals(1, f.coordinator.currentRetryAttempts)
        assertEquals(OverlayLayerSyncCoordinator.BAD_TOKEN_RETRY_DELAY_MS, f.scheduler.pendingTasks().single().delayMs)

        // Retry 1 still fails with BadTokenException -> schedules retry 2.
        assertEquals(OverlayLayerSyncCoordinator.BAD_TOKEN_RETRY_DELAY_MS, f.scheduler.runNext())
        assertEquals(2, f.layerSyncs.size)
        assertEquals(2, f.coordinator.currentRetryAttempts)
        assertEquals(1, f.scheduler.pendingTasks().size)

        // Retry 2 still fails -> stops retrying.
        assertEquals(OverlayLayerSyncCoordinator.BAD_TOKEN_RETRY_DELAY_MS, f.scheduler.runNext())
        assertEquals(3, f.layerSyncs.size)
        assertTrue(f.scheduler.pendingTasks().isEmpty())

        // Fresh reconnect where retry 1 succeeds resets counter cleanly.
        f.coordinator.onAccessibilityConnectionChanged(true)
        assertEquals(0, f.coordinator.currentRetryAttempts)
        f.scheduler.runNext() // initial sync fails -> schedules retry 1
        assertEquals(1, f.coordinator.currentRetryAttempts)
        f.lastError = null
        f.scheduler.runNext() // retry 1 succeeds
        assertEquals(0, f.coordinator.currentRetryAttempts)
        assertTrue(f.scheduler.pendingTasks().isEmpty())

        // Non-BadTokenException error does not schedule retries.
        f.lastError = "SecurityException: denied"
        f.coordinator.onAccessibilityConnectionChanged(true)
        f.scheduler.runNext()
        assertEquals(0, f.coordinator.currentRetryAttempts)
        assertTrue(f.scheduler.pendingTasks().isEmpty())
    }

    @Test
    fun retrySkipsWhenHighestOverlayDisabledOrServiceDestroyed() {
        val f = Fixture()
        f.accConnected = true
        f.lastError = "BadTokenException: invalid token"
        f.coordinator.onAccessibilityConnectionChanged(true)
        f.scheduler.runNext()
        assertEquals(1, f.layerSyncs.size)
        assertEquals(1, f.scheduler.pendingTasks().size)

        // Disabling highestOverlayLevel cancels effect of pending retry.
        f.highestOverlay = false
        f.scheduler.runNext()
        assertEquals(1, f.layerSyncs.size)

        // cancel() simulates onDestroy() and clears pending jobs & deferred flags.
        f.highestOverlay = true
        f.edgeDragging = true
        f.coordinator.requestNarrowEdgeTriggerSync()
        f.coordinator.onAccessibilityConnectionChanged(true)
        assertTrue(f.coordinator.hasPendingSync)
        assertEquals(1, f.scheduler.pendingTasks().size)

        f.coordinator.cancel()
        assertFalse(f.coordinator.hasPendingSync)
        assertTrue(f.scheduler.pendingTasks().isEmpty())
        f.active = false
        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(0, f.triggerSyncs)
    }

    @Test
    fun activeEdgeDragDefersLayerNarrowAndRetrySyncsUntilDragEnds() {
        val f = Fixture()
        f.accConnected = true
        f.edgeDragging = true

        // 1. Reconnect debounce fires mid-drag -> deferred, no layer/trigger sync yet.
        f.coordinator.onAccessibilityConnectionChanged(true)
        f.scheduler.runNext()
        assertTrue(f.layerSyncs.isEmpty())
        assertTrue(f.coordinator.pendingLayerSyncRequested)

        // 2. Narrow edge width change mid-drag -> deferred.
        assertFalse(f.coordinator.requestNarrowEdgeTriggerSync())
        assertEquals(0, f.triggerSyncs)
        assertTrue(f.coordinator.pendingTriggerSyncRequested)

        // 3. Finishing one bar while another bar still drags keeps sync deferred.
        f.coordinator.onEdgeDragFinished()
        assertTrue(f.layerSyncs.isEmpty())
        assertEquals(0, f.triggerSyncs)

        // 4. All drags ended -> single consolidated layer sync flushes and clears redundant trigger sync.
        f.edgeDragging = false
        f.lastError = "BadTokenException: invalid token"
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(true), f.layerSyncs)
        assertEquals(0, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)
        assertEquals(1, f.scheduler.pendingTasks().size)

        // 5. Delayed retry firing mid-drag defers again and flushes after drag completes.
        f.edgeDragging = true
        f.scheduler.runNext()
        assertEquals(1, f.layerSyncs.size)
        assertTrue(f.coordinator.pendingLayerSyncRequested)

        f.edgeDragging = false
        f.lastError = null
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(true, true), f.layerSyncs)
        assertFalse(f.coordinator.hasPendingSync)
    }

    @Test
    fun narrowEdgeTriggerSyncRunsImmediatelyWhenIdleAndDefersWhenDragging() {
        val f = Fixture()
        assertTrue(f.coordinator.requestNarrowEdgeTriggerSync())
        assertEquals(1, f.triggerSyncs)

        f.edgeDragging = true
        assertFalse(f.coordinator.requestNarrowEdgeTriggerSync())
        assertEquals(1, f.triggerSyncs)

        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(2, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)
    }

    @Test
    fun preparePanelFlagsKeepPanelUntouchableDuringEdgeDragOnly() {
        val initial = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val duringDrag = computePanelFlagsForPrepare(initial, authorizationPending = false, forEdgeDrag = true)
        assertTrue(duringDrag and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)

        val onReleaseOpen = computePanelFlagsForPrepare(duringDrag, authorizationPending = false, forEdgeDrag = false)
        assertEquals(0, onReleaseOpen and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

        val duringAuth = computePanelFlagsForPrepare(initial, authorizationPending = true, forEdgeDrag = false)
        assertEquals(initial, duringAuth)
    }

    @Test
    fun edgeDragTerminationClearsStateWithoutResidualsAndLogsOnlyActiveDrag() {
        val dragCancel = resolveEdgeDragTermination(
            currentMode = GestureMode.FOLLOW_PANEL_DRAG,
            position = TriggerPosition.RIGHT,
            progress = 0.436f,
            reason = "action_cancel"
        )
        assertTrue(dragCancel.wasDragging)
        assertEquals(GestureMode.IDLE, dragCancel.nextMode)
        assertFalse(dragCancel.nextTouched)
        assertEquals(0f, dragCancel.nextProgress, 0.0001f)
        assertEquals(GestureAction.NONE, dragCancel.nextPendingSwipeAction)
        assertTrue(dragCancel.shouldAnimateClose)
        assertTrue(dragCancel.shouldNotifyDragFinished)
        assertNotNull(dragCancel.cancelLogMessage)
        assertTrue(dragCancel.cancelLogMessage!!.contains("action_cancel"))
        assertTrue(dragCancel.cancelLogMessage!!.contains("RIGHT"))
        assertTrue(dragCancel.cancelLogMessage!!.contains("0.44"))

        val nonDragCancel = resolveEdgeDragTermination(
            currentMode = GestureMode.CLICK_WAITING,
            position = TriggerPosition.LEFT,
            progress = 0.7f,
            reason = "action_cancel"
        )
        assertFalse(nonDragCancel.wasDragging)
        assertEquals(GestureMode.IDLE, nonDragCancel.nextMode)
        assertFalse(nonDragCancel.nextTouched)
        assertEquals(0f, nonDragCancel.nextProgress, 0.0001f)
        assertEquals(GestureAction.NONE, nonDragCancel.nextPendingSwipeAction)
        assertFalse(nonDragCancel.shouldAnimateClose)
        assertFalse(nonDragCancel.shouldNotifyDragFinished)
        assertNull(nonDragCancel.cancelLogMessage)

        val detachDrag = resolveEdgeDragTermination(
            currentMode = GestureMode.FOLLOW_PANEL_DRAG,
            position = TriggerPosition.LEFT,
            progress = Float.NaN,
            reason = "detach"
        )
        assertTrue(detachDrag.cancelLogMessage!!.contains("progress=0.00"))
    }

    @Test
    fun ordinaryFallbackKeepsCoreWindowsReady() {
        assertTrue(
            isOverlayCoreWindowsReady(
                windowHostReady = true,
                panelRegistered = true,
                serviceEnabled = true,
                canDrawOverlays = true,
                triggerReady = true
            )
        )
        assertFalse(
            isOverlayCoreWindowsReady(
                windowHostReady = true,
                panelRegistered = false,
                serviceEnabled = true,
                canDrawOverlays = true,
                triggerReady = true
            )
        )
    }

    @Test
    fun scenarioConditionTriggerSyncDefersDuringEdgeDragAndFlushesAfterRelease() {
        val f = Fixture()
        assertTrue(f.coordinator.requestTriggerSync())
        assertEquals(1, f.triggerSyncs)

        f.edgeDragging = true
        assertFalse(f.coordinator.requestTriggerSync())
        assertEquals(1, f.triggerSyncs)
        assertTrue(f.coordinator.pendingTriggerSyncRequested)

        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(2, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)
    }

    @Test
    fun areTriggerSpotsAttachedRequiresWindowAttachmentForBothEdgeAndBall() {
        val edgeSpot = TriggerSpotConfig(id = "edge_left", spotType = TriggerSpotType.EDGE_BAR, enabled = true)
        val ballSpot = TriggerSpotConfig(id = "ball_main", spotType = TriggerSpotType.FLOATING_BALL, enabled = true)
        val spots = listOf(edgeSpot, ballSpot)

        assertTrue(areTriggerSpotsAttached(spots, isEdgeAttached = { it == "edge_left" }, isBallAttached = { it == "ball_main" }))
        assertFalse(areTriggerSpotsAttached(spots, isEdgeAttached = { false }, isBallAttached = { true }))
        assertFalse(areTriggerSpotsAttached(spots, isEdgeAttached = { true }, isBallAttached = { false }))
    }

    @Test
    fun preFirstFrameAddViewWithParentAssignedCountsAsAttachedForTriggerReadiness() {
        val edgeSpot = TriggerSpotConfig(id = "edge_left", spotType = TriggerSpotType.EDGE_BAR, enabled = true)
        val ballSpot = TriggerSpotConfig(id = "ball_main", spotType = TriggerSpotType.FLOATING_BALL, enabled = true)
        val spots = listOf(edgeSpot, ballSpot)

        // Immediately after WindowManager.addView(): parent(ViewRootImpl) is assigned synchronously,
        // while isAttachedToWindow stays false until the first performTraversals() frame.
        assertTrue(isOverlayWindowAttachedState(isAttachedToWindow = false, hasParent = true))
        assertTrue(isOverlayWindowAttachedState(isAttachedToWindow = true, hasParent = true))
        assertFalse(isOverlayWindowAttachedState(isAttachedToWindow = false, hasParent = false))

        assertTrue(
            areTriggerSpotsAttached(
                spots = spots,
                isEdgeAttached = { isOverlayWindowAttachedState(isAttachedToWindow = false, hasParent = true) },
                isBallAttached = { isOverlayWindowAttachedState(isAttachedToWindow = false, hasParent = true) }
            )
        )
        assertFalse(
            areTriggerSpotsAttached(
                spots = spots,
                isEdgeAttached = { isOverlayWindowAttachedState(isAttachedToWindow = false, hasParent = false) },
                isBallAttached = { isOverlayWindowAttachedState(isAttachedToWindow = false, hasParent = true) }
            )
        )
    }

    @Test
    fun unexpectedEdgeTriggerDetachLogsAndDebouncesWithoutTriggeringOnIntentionalOrDestroy() {
        EdgeTriggerDetachRecovery.resetForTest()
        val logs = mutableListOf<String>()
        val requests = mutableListOf<String>()

        // Intentional removal (layer switch / close) and destroying must never request reconcile.
        assertFalse(
            EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.LEFT,
                intentionalRemove = true,
                destroying = false,
                nowElapsedMs = 1_000L,
                onLog = { logs += it },
                requestReconcile = { requests += it; true }
            )
        )
        assertFalse(
            EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.LEFT,
                intentionalRemove = false,
                destroying = true,
                nowElapsedMs = 1_100L,
                onLog = { logs += it },
                requestReconcile = { requests += it; true }
            )
        )
        assertTrue(logs.isEmpty())
        assertTrue(requests.isEmpty())

        // Genuine unexpected detach logs and requests a single debounced reconcile.
        assertTrue(
            EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.RIGHT,
                intentionalRemove = false,
                destroying = false,
                nowElapsedMs = 2_000L,
                onLog = { logs += it },
                requestReconcile = { requests += it; true }
            )
        )
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("RIGHT"))
        assertEquals(listOf("trigger_detach"), requests)

        // Rapid follow-up detach inside cooldown is suppressed to prevent feedback loops.
        assertFalse(
            EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.LEFT,
                intentionalRemove = false,
                destroying = false,
                nowElapsedMs = 2_500L,
                onLog = { logs += it },
                requestReconcile = { requests += it; true }
            )
        )
        assertEquals(1, requests.size)

        // After cooldown elapses, a subsequent unexpected detach can heal again.
        assertTrue(
            EdgeTriggerDetachRecovery.handleDetach(
                position = TriggerPosition.LEFT,
                intentionalRemove = false,
                destroying = false,
                nowElapsedMs = 4_500L,
                onLog = { logs += it },
                requestReconcile = { requests += it; true }
            )
        )
        assertEquals(2, requests.size)
        EdgeTriggerDetachRecovery.resetForTest()
    }

    @Test
    fun configRestoreAndWindowReconcileDuringEdgeDragFlushFullSyncsOnDragEnd() {
        val f = Fixture()
        f.accConnected = true
        f.edgeDragging = true

        // 1. Configuration restore during active edge drag must defer full restore sync (not trigger-only).
        assertFalse(f.coordinator.requestConfigurationRestoreSync())
        assertTrue(f.configRestoreSyncs.isEmpty())
        assertEquals(0, f.triggerSyncs)
        assertTrue(f.coordinator.pendingConfigRestoreSyncRequested)
        assertTrue(f.coordinator.hasPendingSync)

        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(false), f.configRestoreSyncs)
        assertEquals(0, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // 2. Simultaneous layer-change reconcile + configuration restore + trigger/ball syncs mid-drag
        // must flush layer sync once, pass windowsAlreadySynced=true to config restore to avoid duplicate
        // trigger/ball/status work in the same frame, and skip subsumed trigger/ball syncs.
        f.edgeDragging = true
        f.lastError = "BadTokenException: stale"
        assertFalse(f.coordinator.requestWindowReconcileSync(resetFailures = true))
        assertFalse(f.coordinator.requestConfigurationRestoreSync())
        assertFalse(f.coordinator.requestTriggerSync())
        assertFalse(f.coordinator.requestBallSync())
        assertTrue(f.layerSyncs.isEmpty())
        assertEquals(1, f.configRestoreSyncs.size)

        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(true), f.layerSyncs)
        assertEquals(listOf(false, true), f.configRestoreSyncs)
        assertEquals(0, f.triggerSyncs)
        assertEquals(0, f.ballSyncs)
        assertTrue(f.scheduler.pendingTasks().isEmpty())
        assertFalse(f.coordinator.hasPendingSync)

        // 3. Teardown (cancel / inactive) drops deferred config restore and rejects new requests.
        f.edgeDragging = true
        assertFalse(f.coordinator.requestConfigurationRestoreSync())
        assertFalse(f.coordinator.requestBallSync())
        assertTrue(f.coordinator.pendingConfigRestoreSyncRequested)
        assertTrue(f.coordinator.pendingBallSyncRequested)
        f.coordinator.cancel()
        assertFalse(f.coordinator.hasPendingSync)

        f.active = false
        f.edgeDragging = false
        assertFalse(f.coordinator.requestConfigurationRestoreSync())
        assertFalse(f.coordinator.requestWindowReconcileSync())
        assertFalse(f.coordinator.requestBallSync())
        f.coordinator.onEdgeDragFinished()
        assertEquals(2, f.configRestoreSyncs.size)
        assertEquals(1, f.layerSyncs.size)
        assertEquals(0, f.ballSyncs)
    }

    @Test
    fun reentrantDragDuringFlushRequeuesRemainingConfigRestoreAndBallSync() {
        val f = Fixture()
        f.edgeDragging = true
        assertFalse(f.coordinator.requestWindowReconcileSync())
        assertFalse(f.coordinator.requestConfigurationRestoreSync())

        // Re-entering drag inside performLayerSync must defer performConfigRestoreSync until the new drag ends.
        var reenterOnce = true
        f.onLayerSyncHook = {
            if (reenterOnce) {
                reenterOnce = false
                f.edgeDragging = true
            }
        }
        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(false), f.layerSyncs)
        assertTrue(f.configRestoreSyncs.isEmpty())
        assertTrue(f.coordinator.pendingConfigRestoreSyncRequested)
        assertTrue(f.coordinator.hasPendingSync)

        // When the re-entered drag ends, config restore runs full refresh (windowsAlreadySynced=false).
        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(false), f.configRestoreSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // Ball sync runs immediately when idle and re-queues if a re-entrant drag starts during trigger flush.
        assertTrue(f.coordinator.requestBallSync())
        assertEquals(1, f.ballSyncs)

        f.edgeDragging = true
        assertFalse(f.coordinator.requestTriggerSync())
        assertFalse(f.coordinator.requestBallSync())
        var reenterOnTrigger = true
        f.onTriggerSyncHook = {
            if (reenterOnTrigger) {
                reenterOnTrigger = false
                f.edgeDragging = true
            }
        }
        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(1, f.triggerSyncs)
        assertEquals(1, f.ballSyncs)
        assertTrue(f.coordinator.pendingBallSyncRequested)

        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(2, f.ballSyncs)
        assertFalse(f.coordinator.hasPendingSync)
    }

    @Test
    fun syncTriggerAfterPanelPrepareDefersOnSuccessAndFlushesRollbackWithoutStranding() {
        val f = Fixture()

        // Non-edge-drag or non-recovered prepare is a no-op.
        syncTriggerAfterPanelPrepare(forEdgeDrag = false, windowRecovered = true, prepareSucceeded = false, coordinator = f.coordinator)
        syncTriggerAfterPanelPrepare(forEdgeDrag = true, windowRecovered = false, prepareSucceeded = true, coordinator = f.coordinator)
        assertEquals(0, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // Failed prepare rollback when no drag started must flush immediately without stranding pendingTriggerSync.
        syncTriggerAfterPanelPrepare(forEdgeDrag = true, windowRecovered = true, prepareSucceeded = false, coordinator = f.coordinator)
        assertEquals(1, f.triggerSyncs)
        assertFalse(f.coordinator.pendingTriggerSyncRequested)
        assertFalse(f.coordinator.hasPendingSync)

        // Failed prepare rollback while another edge bar IS actively dragging defers cleanly until that drag ends.
        f.edgeDragging = true
        syncTriggerAfterPanelPrepare(forEdgeDrag = true, windowRecovered = true, prepareSucceeded = false, coordinator = f.coordinator)
        assertEquals(1, f.triggerSyncs)
        assertTrue(f.coordinator.pendingTriggerSyncRequested)
        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(2, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // Successful prepare after recovery defers trigger sync until the drag finishes.
        syncTriggerAfterPanelPrepare(forEdgeDrag = true, windowRecovered = true, prepareSucceeded = true, coordinator = f.coordinator)
        assertEquals(2, f.triggerSyncs)
        assertTrue(f.coordinator.pendingTriggerSyncRequested)
        f.coordinator.onEdgeDragFinished()
        assertEquals(3, f.triggerSyncs)
        assertFalse(f.coordinator.hasPendingSync)
    }

    @Test
    fun configurationChangeSyncRunsImmediatelyWhenIdleDefersDuringEdgeDragAndSkipsWhenInactive() {
        val f = Fixture()
        var immediateRuns = 0

        // 1. Idle & active -> runs applyImmediate synchronously with caller's fresh Configuration.
        assertTrue(f.coordinator.requestConfigurationChangeSync { immediateRuns += 1 })
        assertEquals(1, immediateRuns)
        assertEquals(0, f.triggerSyncs)
        assertEquals(0, f.ballSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // 2. Active edge drag -> skips immediate view mutation and queues both trigger & ball syncs until drag ends.
        f.edgeDragging = true
        assertFalse(f.coordinator.requestConfigurationChangeSync { immediateRuns += 1 })
        assertEquals(1, immediateRuns)
        assertTrue(f.coordinator.pendingTriggerSyncRequested)
        assertTrue(f.coordinator.pendingBallSyncRequested)

        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(1, immediateRuns)
        assertEquals(1, f.triggerSyncs)
        assertEquals(1, f.ballSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // 3. Concurrent layer sync during drag subsumes deferred config-change trigger/ball syncs cleanly.
        f.edgeDragging = true
        assertFalse(f.coordinator.requestWindowReconcileSync(resetFailures = false))
        assertFalse(f.coordinator.requestConfigurationChangeSync { immediateRuns += 1 })
        f.edgeDragging = false
        f.coordinator.onEdgeDragFinished()
        assertEquals(listOf(false), f.layerSyncs)
        assertEquals(1, f.triggerSyncs)
        assertEquals(1, f.ballSyncs)
        assertFalse(f.coordinator.hasPendingSync)

        // 4. Inactive / destroying rejects request without running or queueing.
        f.active = false
        assertFalse(f.coordinator.requestConfigurationChangeSync { immediateRuns += 1 })
        assertEquals(1, immediateRuns)
        assertFalse(f.coordinator.hasPendingSync)
    }

    @Test
    fun onEdgeDragFinishedReportsWhetherDeferredSyncRanForVisibilityReconciliation() {
        val f = Fixture()

        // No pending sync -> returns false so host explicitly reconciles trigger visibility.
        assertFalse(f.coordinator.onEdgeDragFinished())

        // Still dragging another edge bar -> returns false without flushing pending sync yet.
        f.edgeDragging = true
        assertFalse(f.coordinator.requestTriggerSync())
        assertFalse(f.coordinator.onEdgeDragFinished())
        assertEquals(0, f.triggerSyncs)

        // All drags finished with pending trigger sync -> returns true and flushes trigger sync.
        f.edgeDragging = false
        assertTrue(f.coordinator.onEdgeDragFinished())
        assertEquals(1, f.triggerSyncs)

        // Follow-up finish with nothing pending -> returns false again.
        assertFalse(f.coordinator.onEdgeDragFinished())
    }

    @Test
    fun collectWhileActiveStopsDispatchingEmissionsOnceDestroyingBeforeScopeCancel() = runBlocking {
        val coordination = OverlayWindowCoordination()
        val flow = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val received = mutableListOf<String>()
        val firstProcessed = CompletableDeferred<Unit>()

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            flow.collectWhileActive({ coordination.destroying }) { event ->
                received += event
                if (event == "alive-1") firstProcessed.complete(Unit)
            }
        }

        assertTrue(flow.tryEmit("alive-1"))
        firstProcessed.await()
        assertEquals(listOf("alive-1"), received)

        // Enter destroying without cancelling scope yet (narrow window in OverlayService.onDestroy).
        coordination.beginDestroying()
        assertTrue(flow.tryEmit("teardown-1"))
        assertTrue(flow.tryEmit("teardown-2"))
        // Yield to let the uncancelled collector process queued emissions and verify they are ignored.
        kotlinx.coroutines.yield()
        assertEquals(listOf("alive-1"), received)

        job.cancel()
    }
}
