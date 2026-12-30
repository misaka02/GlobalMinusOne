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
