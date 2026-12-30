package com.example.globalminusone.core.back

/**
 * Priority-ordered back dispatch registry shared across overlay hosts and panel UI.
 * Higher priority handlers run first; within the same priority, the most recently
 * registered handler runs first (LIFO).
 */
class OverlayBackRegistry(
    private val onHandlerError: ((ownerKey: String, Throwable) -> Unit)? = null
) {
    private data class Registration(
        val id: Long,
        val ownerKey: String,
        val priority: Int,
        val handler: () -> Boolean
    )

    private val lock = Any()
    private val registrations = mutableListOf<Registration>()
    private var nextId = 0L

    /**
     * Registers [handler] under [ownerKey] with [priority]. Re-registering the same
     * [ownerKey] replaces its previous entry. Returns an idempotent unregister lambda
     * bound to this specific registration instance.
     */
    fun register(ownerKey: String, priority: Int, handler: () -> Boolean): () -> Unit {
        val id = synchronized(lock) {
            registrations.removeAll { it.ownerKey == ownerKey }
            val assigned = ++nextId
            registrations.add(Registration(assigned, ownerKey, priority, handler))
            assigned
        }
        return {
            synchronized(lock) {
                registrations.removeAll { it.id == id }
            }
        }
    }

    /**
     * Dispatches a back event from highest to lowest priority (filtering to entries with
     * `priority >= minPriority`) until a handler returns `true`.
     * Runs against a priority snapshot while verifying each entry is still live before invoking,
     * and isolates non-fatal handler exceptions so lower-priority layers can still dismiss.
     */
    fun dispatchBack(minPriority: Int = Int.MIN_VALUE): Boolean {
        val snapshot = synchronized(lock) {
            if (registrations.isEmpty()) return false
            val eligible = if (minPriority == Int.MIN_VALUE) {
                registrations
            } else {
                registrations.filter { it.priority >= minPriority }
            }
            if (eligible.isEmpty()) return false
            eligible.sortedWith(
                compareByDescending<Registration> { it.priority }.thenByDescending { it.id }
            )
        }
        for (entry in snapshot) {
            val stillLive = synchronized(lock) {
                registrations.any { it.id == entry.id }
            }
            if (!stillLive) continue
            val result = runCatching { entry.handler() }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                if (failure is Error) throw failure
                onHandlerError?.invoke(entry.ownerKey, failure)
                continue
            }
            if (result.getOrDefault(false)) return true
        }
        return false
    }

    fun hasActiveHandlers(): Boolean = synchronized(lock) { registrations.isNotEmpty() }

    fun clear() {
        synchronized(lock) { registrations.clear() }
    }

    companion object {
        const val PRIORITY_CAPTURE_OVERLAY: Int = 500
        const val PRIORITY_FLOATING_POD: Int = 450
        const val PRIORITY_DIALOG: Int = 400
        const val PRIORITY_AGENT_OVERLAY: Int = 390
        const val PRIORITY_AGENT_WINDOW: Int = 380
        const val PRIORITY_PROPERTY_MODAL: Int = 300
        const val PRIORITY_FOLDER_INNER: Int = 250
        const val PRIORITY_FOLDER_BASE: Int = 200
        const val PRIORITY_BROWSER: Int = 160
        const val PRIORITY_FILE_BROWSER: Int = 150
        const val PRIORITY_BROWSER_OR_FILE: Int = 150
        const val PRIORITY_EDITOR: Int = 100
    }
}
