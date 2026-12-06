package com.example.globalminusone.service.overlay

import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks widget IDs actively going through system bind/configure UI so startup orphan
 * reconciliation never deletes a widget before its picker transaction commits or cancels.
 */
internal object WidgetAuthorizationGuard {
    private val authorizingIds = ConcurrentHashMap.newKeySet<Int>()

    fun markAuthorizing(appWidgetId: Int) {
        if (appWidgetId > 0) authorizingIds.add(appWidgetId)
    }

    fun unmarkAuthorizing(appWidgetId: Int) {
        if (appWidgetId > 0) authorizingIds.remove(appWidgetId)
    }

    fun isAuthorizing(appWidgetId: Int): Boolean = authorizingIds.contains(appWidgetId)
}

/**
 * Defers permanent AppWidgetHost ID unbinding until the removal's configuration revision has
 * been committed to disk, preventing data loss when a process terminates mid-debounce.
 */
internal class WidgetLifecycleReconciler(
    private val deleteWidgetId: (Int) -> Unit
) {
    private val pendingRemovals = LinkedHashMap<Int, Long>()

    @Synchronized
    fun onMemoryRetainedChanged(
        previousRetained: Set<Int>,
        currentRetained: Set<Int>,
        requiredDiskRevision: Long
    ) {
        currentRetained.forEach { pendingRemovals.remove(it) }
        (previousRetained - currentRetained).forEach { removedId ->
            if (removedId > 0) pendingRemovals[removedId] = requiredDiskRevision
        }
    }

    @Synchronized
    fun onDiskRevisionCommitted(
        committedRevision: Long,
        committedDiskWidgetIds: Set<Int>,
        currentMemoryRetainedIds: Set<Int>
    ): List<Int> {
        if (pendingRemovals.isEmpty()) return emptyList()
        val deleted = ArrayList<Int>()
        val iter = pendingRemovals.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (committedRevision < entry.value) continue
            val widgetId = entry.key
            iter.remove()
            val stillNeeded = widgetId in committedDiskWidgetIds ||
                widgetId in currentMemoryRetainedIds ||
                WidgetAuthorizationGuard.isAuthorizing(widgetId)
            if (!stillNeeded) {
                deleteWidgetId(widgetId)
                deleted += widgetId
            }
        }
        return deleted
    }

    @Synchronized
    fun reconcileStartupOrphans(
        hostAllocatedIds: Set<Int>,
        committedDiskWidgetIds: Set<Int>,
        currentMemoryRetainedIds: Set<Int>
    ): List<Int> {
        val deleted = ArrayList<Int>()
        hostAllocatedIds.forEach { id ->
            val orphan = id > 0 &&
                id !in committedDiskWidgetIds &&
                id !in currentMemoryRetainedIds &&
                !pendingRemovals.containsKey(id) &&
                !WidgetAuthorizationGuard.isAuthorizing(id)
            if (orphan) {
                deleteWidgetId(id)
                deleted += id
            }
        }
        return deleted
    }
}
