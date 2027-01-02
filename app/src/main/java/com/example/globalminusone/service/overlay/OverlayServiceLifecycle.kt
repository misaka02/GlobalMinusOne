package com.example.globalminusone.service.overlay

internal enum class OverlayServicePhase {
    NEW,
    CREATED,
    INITIALIZING,
    READY,
    DESTROYING,
    DESTROYED
}

/**
 * Explicit lifecycle state machine for `OverlayService` host ownership.
 * Guards against partial-init corruption, duplicate Flow collector registration across retries,
 * post-destroy re-entry, and repeated teardown calls.
 */
internal class OverlayServiceLifecycleState {
    var phase: OverlayServicePhase = OverlayServicePhase.NEW
        private set

    var foregroundReady: Boolean = false

    var collectorsStarted: Boolean = false
        private set

    val isInitialized: Boolean
        get() = phase == OverlayServicePhase.READY

    val isDestroyingOrDestroyed: Boolean
        get() = phase == OverlayServicePhase.DESTROYING || phase == OverlayServicePhase.DESTROYED

    val isActive: Boolean
        get() = phase == OverlayServicePhase.READY

    fun markCreated() {
        if (phase == OverlayServicePhase.NEW) {
            phase = OverlayServicePhase.CREATED
        }
    }

    fun canAcceptStartCommand(): Boolean = !isDestroyingOrDestroyed

    /**
     * Transitions `CREATED -> INITIALIZING` (or `NEW -> INITIALIZING` defensively).
     * Returns `false` if already `READY`, already `INITIALIZING`, or tearing down.
     */
    fun beginInitialization(): Boolean {
        if (phase != OverlayServicePhase.CREATED && phase != OverlayServicePhase.NEW) {
            return false
        }
        phase = OverlayServicePhase.INITIALIZING
        return true
    }

    fun markInitialized() {
        if (phase == OverlayServicePhase.INITIALIZING) {
            phase = OverlayServicePhase.READY
        }
    }

    fun rollbackFailedInitialization() {
        if (phase == OverlayServicePhase.INITIALIZING) {
            phase = OverlayServicePhase.CREATED
        }
    }

    /** Single-flight latch ensuring repository/system Flow collectors start at most once per service instance. */
    fun claimCollectorsStart(): Boolean {
        if (collectorsStarted || isDestroyingOrDestroyed) return false
        collectorsStarted = true
        return true
    }

    /** Reverts [claimCollectorsStart] when collector startup fails before initialization completes. */
    fun rollbackCollectorsStart() {
        if (phase == OverlayServicePhase.INITIALIZING) {
            collectorsStarted = false
        }
    }

    /** Idempotent teardown latch: returns `true` only on the first destroy entry. */
    fun beginDestroy(): Boolean {
        if (isDestroyingOrDestroyed) return false
        phase = OverlayServicePhase.DESTROYING
        foregroundReady = false
        return true
    }

    fun markDestroyed() {
        if (phase == OverlayServicePhase.DESTROYING) {
            phase = OverlayServicePhase.DESTROYED
        }
        foregroundReady = false
    }
}

internal data class TriggerZoneLaunchRequest(
    val token: Int,
    val spotId: String?
)

internal enum class TriggerZoneLaunchOutcome {
    LAUNCHED,
    BLOCKED_LAYOUT_LOCKED,
    BLOCKED_BLACKLISTED,
    PANEL_OPEN_FAILED,
    EDIT_MODE_REJECTED
}

/**
 * Coordinates one-shot launch requests for the full-screen trigger-zone drag HUD:
 * - Validates layout lock and blacklist BEFORE mutating global edit mode.
 * - Opens the panel window BEFORE entering edit mode and rolls back edit mode if open animation
 *   fails or aborts.
 * - Emits a monotonic token consumed exactly once by the panel host so window recreation or
 *   subsequent layout-unlock can never ghost-replay a stale request.
 */
internal class TriggerZoneLaunchCoordinator(
    private val onPendingChanged: (TriggerZoneLaunchRequest?) -> Unit = {}
) {
    private var nextToken: Int = 0

    var pendingRequest: TriggerZoneLaunchRequest? = null
        private set

    private fun updatePending(next: TriggerZoneLaunchRequest?) {
        if (pendingRequest != next) {
            pendingRequest = next
            onPendingChanged(next)
        }
    }

    fun launch(
        spotId: String?,
        layoutLocked: Boolean,
        blacklisted: Boolean,
        wasAlreadyEditing: Boolean,
        wasPanelAlreadyOpen: Boolean,
        openPanel: (onRollback: () -> Unit) -> Boolean,
        enterEditMode: () -> Boolean,
        rollbackEditMode: () -> Unit,
        closePanelIfRejected: () -> Unit
    ): TriggerZoneLaunchOutcome {
        if (layoutLocked) return TriggerZoneLaunchOutcome.BLOCKED_LAYOUT_LOCKED
        if (blacklisted) return TriggerZoneLaunchOutcome.BLOCKED_BLACKLISTED

        var issuedToken = 0
        var enteredEditModeHere = false
        val opened = openPanel {
            if (issuedToken > 0 && pendingRequest?.token == issuedToken) {
                updatePending(null)
            }
            if (enteredEditModeHere) {
                enteredEditModeHere = false
                rollbackEditMode()
            }
        }
        if (!opened) return TriggerZoneLaunchOutcome.PANEL_OPEN_FAILED

        if (!wasAlreadyEditing) {
            if (!enterEditMode()) {
                if (!wasPanelAlreadyOpen) closePanelIfRejected()
                return TriggerZoneLaunchOutcome.EDIT_MODE_REJECTED
            }
            enteredEditModeHere = true
        }

        issuedToken = ++nextToken
        updatePending(TriggerZoneLaunchRequest(issuedToken, spotId?.takeIf { it.isNotBlank() }))
        return TriggerZoneLaunchOutcome.LAUNCHED
    }

    fun consume(token: Int): Boolean {
        if (token <= 0 || pendingRequest?.token != token) return false
        updatePending(null)
        return true
    }

    fun clear() {
        updatePending(null)
    }
}
