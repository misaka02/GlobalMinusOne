package com.example.globalminusone.service.overlay

import android.view.WindowManager
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class EdgeDragTermination(
    val wasDragging: Boolean,
    val nextMode: GestureMode,
    val nextTouched: Boolean,
    val nextProgress: Float,
    val nextPendingSwipeAction: GestureAction,
    val shouldAnimateClose: Boolean,
    val shouldNotifyDragFinished: Boolean,
    val cancelLogMessage: String?
)

internal fun resolveEdgeDragTermination(
    currentMode: GestureMode,
    position: TriggerPosition,
    progress: Float,
    reason: String
): EdgeDragTermination {
    val wasDragging = currentMode == GestureMode.FOLLOW_PANEL_DRAG
    val logMessage = if (wasDragging) {
        val clamped = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        "reason=$reason position=$position progress=${"%.2f".format(Locale.US, clamped)}"
    } else null
    return EdgeDragTermination(
        wasDragging = wasDragging,
        nextMode = GestureMode.IDLE,
        nextTouched = false,
        nextProgress = 0f,
        nextPendingSwipeAction = GestureAction.NONE,
        shouldAnimateClose = wasDragging,
        shouldNotifyDragFinished = wasDragging,
        cancelLogMessage = logMessage
    )
}

internal fun dispatchEdgeDragTermination(term: EdgeDragTermination, host: EdgeTriggerHost) {
    term.cancelLogMessage?.let {
        AppRuntimeLogStore.warn(RuntimeLogCategory.OVERLAY, "EDGE_DRAG_CANCELLED", it)
    }
    if (term.shouldAnimateClose) host.animateClosePanel()
    if (term.shouldNotifyDragFinished) host.onEdgeDragFinished()
}

internal fun areTriggerSpotsAttached(
    spots: List<TriggerSpotConfig>,
    isEdgeAttached: (String) -> Boolean,
    isBallAttached: (String) -> Boolean
): Boolean = spots.all { spot ->
    when (spot.spotType) {
        TriggerSpotType.EDGE_BAR -> isEdgeAttached(spot.id)
        TriggerSpotType.FLOATING_BALL -> isBallAttached(spot.id)
    }
}

/**
 * Guards unexpected system-initiated detachments of [EdgeTriggerView] against feedback loops.
 * Intentional removals (layer switches, teardown, spot edits) and service destruction are ignored;
 * genuine unexpected detachments log a warning and request a debounced asynchronous reconcile.
 */
internal object EdgeTriggerDetachRecovery {
    internal const val DEFAULT_COOLDOWN_MS = 2_000L
    private var hasRequested = false
    private var lastRequestElapsedMs = 0L

    @Synchronized
    internal fun resetForTest() {
        hasRequested = false
        lastRequestElapsedMs = 0L
    }

    @Synchronized
    internal fun handleDetach(
        position: TriggerPosition,
        intentionalRemove: Boolean,
        destroying: Boolean,
        nowElapsedMs: Long = System.nanoTime() / 1_000_000L,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        onLog: (String) -> Unit = { msg ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.OVERLAY, "TRIGGER_UNEXPECTED_DETACH", msg)
        },
        requestReconcile: (String) -> Boolean = { OverlayReconcileSignal.request(it) }
    ): Boolean {
        if (intentionalRemove || destroying) return false
        val inCooldown = hasRequested && (nowElapsedMs - lastRequestElapsedMs) in 0L until cooldownMs
        if (inCooldown) return false
        hasRequested = true
        lastRequestElapsedMs = nowElapsedMs
        onLog("position=$position unexpected detach; requesting reconcile")
        return requestReconcile("trigger_detach")
    }
}

internal fun isBadTokenOverlayError(error: String?): Boolean =
    error?.contains("BadTokenException", ignoreCase = true) == true

internal fun computePanelFlagsForPrepare(
    currentFlags: Int,
    authorizationPending: Boolean,
    forEdgeDrag: Boolean
): Int = when {
    authorizationPending -> currentFlags
    forEdgeDrag -> currentFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    else -> currentFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
}

internal fun createCoroutineDelayScheduler(scope: CoroutineScope): (Long, () -> Unit) -> (() -> Unit) =
    scheduler@{ delayMs, block ->
        val job: Job = scope.launch {
            delay(delayMs)
            block()
        }
        return@scheduler { job.cancel() }
    }

/**
 * Coordinates accessibility overlay layer transitions with:
 * 1. Short reconnect debounce so `A11Y_PULSE_REBIND` window tokens settle before upgrading.
 * 2. Bounded delayed retries after `BadTokenException` fallback to `TYPE_APPLICATION_OVERLAY`.
 * 3. Deferred window rebuild/sync while an edge trigger drag is active, flushed once drag ends.
 */
@Suppress("LongParameterList")
internal class OverlayLayerSyncCoordinator(
    private val schedule: (delayMs: Long, block: () -> Unit) -> (() -> Unit),
    private val isActive: () -> Boolean,
    private val isAccessibilityConnected: () -> Boolean,
    private val isHighestOverlayRequested: () -> Boolean,
    private val isAccessibilityLayerActive: () -> Boolean,
    private val isEdgeDragging: () -> Boolean,
    private val hasBadTokenAccessibilityFailure: () -> Boolean,
    private val performLayerSync: (resetFailures: Boolean) -> Unit,
    private val performTriggerSync: () -> Unit,
    private val onStatusOnlySync: (resetFailures: Boolean) -> Unit,
    private val reconnectDebounceMs: Long = RECONNECT_DEBOUNCE_MS,
    private val retryDelayMs: Long = BAD_TOKEN_RETRY_DELAY_MS,
    private val maxBadTokenRetries: Int = MAX_BAD_TOKEN_RETRIES
) {
    private var cancelDebounce: (() -> Unit)? = null
    private var cancelRetry: (() -> Unit)? = null
    private var retryAttemptsUsed = 0

    private var pendingLayerSync = false
    private var pendingLayerResetFailures = false
    private var pendingTriggerSync = false

    val hasPendingSync: Boolean get() = pendingLayerSync || pendingTriggerSync
    val pendingLayerSyncRequested: Boolean get() = pendingLayerSync
    val pendingTriggerSyncRequested: Boolean get() = pendingTriggerSync
    val currentRetryAttempts: Int get() = retryAttemptsUsed

    fun onAccessibilityConnectionChanged(connected: Boolean) {
        cancelScheduledJobs()
        retryAttemptsUsed = 0
        if (!isActive()) return
        if (!connected) {
            if (shouldSyncLayerOnConnectionChange()) {
                requestLayerSync(resetFailures = true, allowBadTokenRetry = false)
            } else {
                onStatusOnlySync(true)
            }
            return
        }
        cancelDebounce = schedule(reconnectDebounceMs) {
            cancelDebounce = null
            if (!isActive() || !isAccessibilityConnected()) return@schedule
            if (shouldSyncLayerOnConnectionChange()) {
                requestLayerSync(resetFailures = true, allowBadTokenRetry = true)
            } else {
                onStatusOnlySync(false)
            }
        }
    }

    fun requestTriggerSync(): Boolean {
        if (!isActive()) return false
        if (isEdgeDragging()) {
            pendingTriggerSync = true
            return false
        }
        performTriggerSync()
        return true
    }

    fun requestNarrowEdgeTriggerSync(): Boolean = requestTriggerSync()

    fun deferTriggerSync() {
        if (isActive()) pendingTriggerSync = true
    }

    fun onEdgeDragFinished() {
        if (!isActive() || isEdgeDragging()) return
        if (pendingLayerSync) {
            val resetFailures = pendingLayerResetFailures
            pendingLayerSync = false
            pendingLayerResetFailures = false
            pendingTriggerSync = false
            executeLayerSyncNow(
                resetFailures = resetFailures,
                allowBadTokenRetry = isAccessibilityConnected() && isHighestOverlayRequested()
            )
            return
        }
        if (pendingTriggerSync) {
            pendingTriggerSync = false
            performTriggerSync()
        }
    }

    fun cancel() {
        cancelScheduledJobs()
        retryAttemptsUsed = 0
        pendingLayerSync = false
        pendingLayerResetFailures = false
        pendingTriggerSync = false
    }

    private fun shouldSyncLayerOnConnectionChange(): Boolean =
        isHighestOverlayRequested() || isAccessibilityLayerActive()

    private fun requestLayerSync(resetFailures: Boolean, allowBadTokenRetry: Boolean) {
        if (isEdgeDragging()) {
            pendingLayerSync = true
            pendingLayerResetFailures = pendingLayerResetFailures || resetFailures
            return
        }
        executeLayerSyncNow(resetFailures = resetFailures, allowBadTokenRetry = allowBadTokenRetry)
    }

    private fun executeLayerSyncNow(resetFailures: Boolean, allowBadTokenRetry: Boolean) {
        performLayerSync(resetFailures)
        if (!allowBadTokenRetry || !isActive() || !isAccessibilityConnected() || !isHighestOverlayRequested()) {
            return
        }
        if (!hasBadTokenAccessibilityFailure()) {
            retryAttemptsUsed = 0
            cancelRetry?.invoke()
            cancelRetry = null
            return
        }
        if (retryAttemptsUsed >= maxBadTokenRetries) return
        retryAttemptsUsed += 1
        cancelRetry?.invoke()
        cancelRetry = schedule(retryDelayMs) {
            cancelRetry = null
            if (!isActive() || !isAccessibilityConnected() || !isHighestOverlayRequested()) return@schedule
            if (isEdgeDragging()) {
                pendingLayerSync = true
                pendingLayerResetFailures = true
                return@schedule
            }
            executeLayerSyncNow(resetFailures = true, allowBadTokenRetry = true)
        }
    }

    private fun cancelScheduledJobs() {
        cancelDebounce?.invoke()
        cancelDebounce = null
        cancelRetry?.invoke()
        cancelRetry = null
    }

    companion object {
        const val RECONNECT_DEBOUNCE_MS = 200L
        const val BAD_TOKEN_RETRY_DELAY_MS = 800L
        const val MAX_BAD_TOKEN_RETRIES = 2
    }
}
