package com.example.globalminusone.browser

/** UI-thread single-flight queue. Intermediate drag sizes never form an IPC backlog. */
internal class EmbeddedViewportResizeQueue {
    private var desired: EmbeddedAppViewportPolicy.Viewport? = null
    private var failed: EmbeddedAppViewportPolicy.Viewport? = null
    var inFlight: EmbeddedAppViewportPolicy.Viewport? = null
        private set
    val hasFailed: Boolean get() = failed != null
    var hostGestureActive = false
    /** Distinguish a new valid size from repeated or invalid layouts of the same target. */
    fun offer(viewport: EmbeddedAppViewportPolicy.Viewport): Boolean {
        if (!isValidViewport(viewport)) return false
        if (desired == viewport) return false
        desired = viewport
        if (inFlight == null && viewport != failed) failed = null
        return true
    }

    private fun isValidViewport(viewport: EmbeddedAppViewportPolicy.Viewport): Boolean {
        if (viewport.width !in MIN_EDGE..MAX_EDGE || viewport.height !in MIN_EDGE..MAX_EDGE) return false
        if (viewport.densityDpi !in MIN_DENSITY..MAX_DENSITY) return false
        return viewport.width.toLong() * viewport.height <= MAX_PIXELS
    }

    companion object {
        private const val MIN_EDGE = 64
        private const val MAX_EDGE = 4096
        private const val MIN_DENSITY = 72
        private const val MAX_DENSITY = 640
        private const val MAX_PIXELS = 8_388_608L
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

internal enum class EmbeddedResizeReplyKind {
    COMMITTED,
    CLOSED,
    OUTPUT_UNAVAILABLE
}

internal fun classifyEmbeddedResizeReply(reply: String): EmbeddedResizeReplyKind = when {
    reply.startsWith("closed") -> EmbeddedResizeReplyKind.CLOSED
    reply.startsWith("output_unavailable:") -> EmbeddedResizeReplyKind.OUTPUT_UNAVAILABLE
    else -> EmbeddedResizeReplyKind.COMMITTED
}

internal fun EmbeddedViewportResizeQueue.handleCompletion(
    target: EmbeddedAppViewportPolicy.Viewport,
    result: Result<String>,
    onCommitted: (String) -> Unit,
    onClosed: (String) -> Unit,
    onOutputUnavailable: (String) -> Unit,
    onFailure: (Throwable) -> Unit
): EmbeddedResizeReplyKind? {
    val reply = result.getOrElse { failure ->
        complete(target, success = false)
        onFailure(failure)
        return null
    }
    return when (classifyEmbeddedResizeReply(reply)) {
        EmbeddedResizeReplyKind.CLOSED -> {
            complete(target, success = false)
            onClosed(reply)
            EmbeddedResizeReplyKind.CLOSED
        }
        EmbeddedResizeReplyKind.OUTPUT_UNAVAILABLE -> {
            complete(target, success = false)
            onOutputUnavailable(reply)
            EmbeddedResizeReplyKind.OUTPUT_UNAVAILABLE
        }
        EmbeddedResizeReplyKind.COMMITTED -> {
            complete(target, success = true)
            onCommitted(reply)
            EmbeddedResizeReplyKind.COMMITTED
        }
    }
}

/**
 * Tracks live vs. destroying output textures by reference identity so a `SurfaceTexture` handed
 * to async cleanup in `onSurfaceTextureDestroyed` can never be revived via `TextureView.surfaceTexture`
 * before a fresh `onSurfaceTextureAvailable` arrives.
 */
internal class EmbeddedSurfaceTextureTracker<T : Any> {
    private val lock = Any()
    @Volatile
    private var active: T? = null
    @Volatile
    private var awaitingFreshAvailable: Boolean = false
    private val destroyed = ArrayList<java.lang.ref.WeakReference<T>>()

    private fun isDestroyedLocked(texture: T): Boolean {
        var matched = false
        val iter = destroyed.iterator()
        while (iter.hasNext()) {
            val ref = iter.next().get()
            if (ref == null) iter.remove()
            else if (ref === texture) matched = true
        }
        return matched
    }

    fun onAvailable(texture: T): Boolean = synchronized(lock) {
        if (isDestroyedLocked(texture)) return false
        awaitingFreshAvailable = false
        active = texture
        true
    }

    fun onSizeChanged(texture: T): Boolean = synchronized(lock) {
        if (isDestroyedLocked(texture) || awaitingFreshAvailable) return false
        active = texture
        true
    }

    fun onDestroyed(texture: T) = synchronized(lock) {
        if (!isDestroyedLocked(texture)) {
            destroyed.add(java.lang.ref.WeakReference(texture))
        }
        if (active === texture) active = null
        awaitingFreshAvailable = true
    }

    fun clearOnRelease() = synchronized(lock) {
        active?.let { cur ->
            if (!isDestroyedLocked(cur)) destroyed.add(java.lang.ref.WeakReference(cur))
        }
        active = null
        awaitingFreshAvailable = true
    }

    fun current(fallback: T?): T? = synchronized(lock) {
        active?.let { cur ->
            if (!isDestroyedLocked(cur)) return cur
            active = null
        }
        if (awaitingFreshAvailable || fallback == null || isDestroyedLocked(fallback)) {
            return null
        }
        fallback
    }

    fun acquire(fallback: T?): T? = synchronized(lock) {
        val resolved = current(fallback) ?: return null
        active = resolved
        resolved
    }

    fun activeOnly(): T? = synchronized(lock) {
        active?.takeUnless { isDestroyedLocked(it) }
    }
}
