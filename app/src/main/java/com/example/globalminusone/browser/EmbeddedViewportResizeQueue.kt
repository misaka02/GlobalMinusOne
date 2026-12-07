package com.example.globalminusone.browser

/** UI-thread single-flight queue. Intermediate drag sizes never form an IPC backlog. */
internal class EmbeddedViewportResizeQueue {
    private var desired: EmbeddedAppViewportPolicy.Viewport? = null
    private var failed: EmbeddedAppViewportPolicy.Viewport? = null
    var inFlight: EmbeddedAppViewportPolicy.Viewport? = null
        private set
    val hasFailed: Boolean get() = failed != null
    var hostGestureActive = false
    /** Distinguish a new size from repeated layouts of the same target. */
    fun offer(viewport: EmbeddedAppViewportPolicy.Viewport): Boolean {
        if (desired == viewport) return false
        desired = viewport
        if (inFlight == null && viewport != failed) failed = null
        return true
    }
    /** TextureView overwrites the buffer default with host pixels on each size
     * change. Always restore remote pixels, including during an in-flight IPC. */
    fun bufferViewport(committed: EmbeddedAppViewportPolicy.Viewport) = inFlight ?: committed
    fun take(committed: EmbeddedAppViewportPolicy.Viewport): EmbeddedAppViewportPolicy.Viewport? {
        val next = desired ?: return null
        if (next == committed) {
            if (inFlight == null) failed = null
            return null
        }
        if (hostGestureActive || inFlight != null || next == failed) return null
        inFlight = next
        return next
    }
    fun complete(viewport: EmbeddedAppViewportPolicy.Viewport, success: Boolean) {
        if (inFlight != viewport) return
        inFlight = null
        failed = if (success) null else viewport
    }
    fun retry() { failed = null }
    fun reset() { desired = null; failed = null; inFlight = null; hostGestureActive = false }
}

/** Actual presentation revision state: stale attach acknowledgements cannot revive a minimized view. */
internal class EmbeddedPresentationState {
    var hostVisible = true
    var panelSuspended = false
    val requestedSuspension: Boolean get() = panelSuspended || !hostVisible
    @Volatile var suspended = false
        private set
    @Volatile var revision = 0L
        private set
    var attached = false
        private set
    fun change(suspended: Boolean) { this.suspended = suspended; attached = false; revision++ }
    fun initialOutput() { attached = !suspended }
    fun outputLost() { attached = false; revision++ }
    fun confirmAttached(expected: Long): Boolean {
        if (expected != revision || suspended) return false
        attached = true; return true
    }
    fun closed() { attached = false; revision++ }
    fun disposed() { suspended = false; closed() }
    fun shouldHeartbeat(opened: Boolean, shown: Boolean) = opened && shown && !suspended
    fun keepOnHostLoss(awaitingAuthorization: Boolean) = suspended || awaitingAuthorization
}
