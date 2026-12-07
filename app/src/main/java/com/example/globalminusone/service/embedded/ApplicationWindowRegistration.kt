package com.example.globalminusone.service.embedded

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

internal class PendingWindowRemovalQueue {
    private class Entry(
        val registration: ApplicationWindowRegistration,
        val expectedGeneration: Long,
        val remove: () -> Unit
    )

    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun enqueueOrRemove(
        registration: ApplicationWindowRegistration,
        remove: () -> Unit,
        hideFallback: () -> Unit = {}
    ): Boolean {
        if (!registration.registered) {
            entries.removeAll { it.registration === registration }
            return true
        }
        val gen = registration.generation
        return try {
            registration.hide(remove)
            entries.removeAll { it.registration === registration }
            true
        } catch (_: Exception) {
            runCatching { hideFallback() }
            entries.removeAll { it.registration === registration }
            entries.add(Entry(registration, gen, remove))
            false
        }
    }

    @Synchronized
    fun cancelPending(registration: ApplicationWindowRegistration) {
        entries.removeAll { it.registration === registration }
    }

    @Synchronized
    fun drain(): Int {
        if (entries.isEmpty()) return 0
        val iter = entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (!entry.registration.registered || entry.registration.generation != entry.expectedGeneration) {
                iter.remove()
                continue
            }
            val removed = try {
                entry.registration.hide(entry.remove)
                true
            } catch (_: Exception) { false }
            if (removed) iter.remove()
        }
        return entries.size
    }

    @Synchronized
    fun pendingCount(): Int = entries.size
}
