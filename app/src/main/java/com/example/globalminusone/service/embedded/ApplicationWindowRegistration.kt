package com.example.globalminusone.service.embedded

import com.example.globalminusone.core.async.runCatchingCancellable

/** WindowManager registration starts at addView, before View.isAttachedToWindow.
 * Never use the latter to decide whether an owned window still needs removal. */
internal class ApplicationWindowRegistration {
    var registered = false
        private set

    @Volatile
    var generation = 0L
        private set

    fun show(add: () -> Unit, update: () -> Unit) {
        if (registered) {
            generation++
            update()
        } else {
            add()
            registered = true
            generation++
        }
    }

    fun hide(remove: () -> Unit) {
        if (!registered) return
        remove()
        // A rejected removal retains ownership so the next hide can retry.
        registered = false
    }

    fun updateIfRegistered(update: () -> Unit) { if (registered) update() }
}

internal fun shouldPropagateInitialAttachFailure(initialAttach: Boolean, registered: Boolean): Boolean =
    initialAttach && !registered

internal fun isWindowVisiblyHosted(
    disposed: Boolean,
    updateFailed: Boolean,
    hidden: Boolean,
    rootRegistered: Boolean
): Boolean = !disposed && !updateFailed && !hidden && rootRegistered

internal fun applyPlacementMode(placement: ApplicationWindowPlacement, mode: ApplicationWindowMode) {
    when (mode) {
        ApplicationWindowMode.LEFT_EDGE -> placement.dock(true)
        ApplicationWindowMode.RIGHT_EDGE -> placement.dock(false)
        else -> placement.minimize()
    }
}

/**
 * Guards `WindowManager` root updates against direct reentrancy while the WM call is in flight,
 * while releasing the lock BEFORE `onFailure` executes so recovery/rollback transitions are
 * never silently swallowed by the outer update guard.
 */
internal class RootUpdateReentrancyGate {
    var updating: Boolean = false
        private set

    @Suppress("TooGenericExceptionCaught")
    fun run(
        shouldPropagateFailure: () -> Boolean,
        body: () -> Unit,
        onFailure: (Exception) -> Unit
    ): Boolean {
        if (updating) return false
        updating = true
        var caught: Exception? = null
        try {
            body()
        } catch (err: Exception) {
            if (shouldPropagateFailure()) throw err
            caught = err
        } finally {
            updating = false
        }
        if (caught != null) {
            onFailure(caught)
            return false
        }
        return true
    }
}

/**
 * Rolls a failed floating-icon presentation back to window mode:
 * 1. Restores window placement and attempts to re-attach/show the root view FIRST;
 * 2. Activates focus ONLY AFTER the root view is confirmed visibly hosted;
 * 3. Reverts back to [previousMode] without stealing or clearing focus if root re-attach fails.
 */
internal fun rollbackFailedIconToWindow(
    previousMode: ApplicationWindowMode,
    isVisiblyHosted: () -> Boolean,
    restoreToWindow: () -> Unit,
    activateWindow: () -> Unit,
    revertToMinimized: (ApplicationWindowMode) -> Unit
): Boolean {
    restoreToWindow()
    if (isVisiblyHosted()) {
        activateWindow()
        return true
    }
    revertToMinimized(previousMode)
    return false
}

/** Activates an existing window only when restore succeeded and the window is visibly hosted. */
internal fun <W : Any> activateExistingWindowIfRestored(
    existing: W,
    restore: (W) -> Boolean,
    isVisible: (W) -> Boolean,
    setActive: (W) -> Unit
): Boolean {
    if (!restore(existing) || !isVisible(existing)) return false
    setActive(existing)
    return true
}

internal class PendingWindowRemovalQueue {
    private class Entry(
        val registration: ApplicationWindowRegistration,
        val expectedGeneration: Long,
        val remove: () -> Unit
    )

    private val lock = Any()
    private val entries = mutableListOf<Entry>()

    @Suppress("TooGenericExceptionCaught")
    fun enqueueOrRemove(
        registration: ApplicationWindowRegistration,
        remove: () -> Unit,
        hideFallback: () -> Unit = {}
    ): Boolean {
        if (!registration.registered) {
            synchronized(lock) { entries.removeAll { it.registration === registration } }
            return true
        }
        val gen = registration.generation
        return try {
            registration.hide(remove)
            synchronized(lock) { entries.removeAll { it.registration === registration } }
            true
        } catch (_: Exception) {
            runCatchingCancellable { hideFallback() }
            synchronized(lock) {
                entries.removeAll { it.registration === registration }
                if (registration.registered && registration.generation == gen) {
                    entries.add(Entry(registration, gen, remove))
                }
            }
            false
        }
    }

    fun cancelPending(registration: ApplicationWindowRegistration) {
        synchronized(lock) { entries.removeAll { it.registration === registration } }
    }

    @Suppress("TooGenericExceptionCaught")
    fun drain(): Int {
        val snapshot = synchronized(lock) {
            if (entries.isEmpty()) return 0
            ArrayList(entries)
        }
        for (entry in snapshot) {
            val stale = !entry.registration.registered || entry.registration.generation != entry.expectedGeneration
            if (stale) {
                synchronized(lock) { entries.remove(entry) }
                continue
            }
            val removed = try {
                entry.registration.hide(entry.remove)
                true
            } catch (_: Exception) {
                false
            }
            if (removed) {
                synchronized(lock) { entries.remove(entry) }
            }
        }
        return synchronized(lock) { entries.size }
    }

    fun pendingCount(): Int = synchronized(lock) { entries.size }
}

