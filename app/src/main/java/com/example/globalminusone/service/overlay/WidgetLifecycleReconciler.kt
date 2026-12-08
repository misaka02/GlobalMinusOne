package com.example.globalminusone.service.overlay

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks widget IDs actively going through system bind/configure UI so startup orphan
 * reconciliation never deletes a widget before its picker transaction commits or cancels.
 */
internal object WidgetAuthorizationGuard {
    private const val PREFS_NAME = "gmo_widget_auth_guard"
    private const val KEY_PREFIX = "auth_"
    internal const val DEFAULT_TTL_MS = 10 * 60 * 1000L

    private val authorizingIds = ConcurrentHashMap<Int, Long>()
    private val storeLock = Any()

    @Volatile
    private var backingPrefs: SharedPreferences? = null

    @Volatile
    private var clockNowMs: () -> Long = System::currentTimeMillis

    fun restoreFromStore(context: Context) {
        synchronized(storeLock) {
            if (backingPrefs == null) {
                backingPrefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            reloadFromPrefsLocked()
        }
    }

    internal fun configureStore(prefs: SharedPreferences?, nowProvider: () -> Long = System::currentTimeMillis) {
        synchronized(storeLock) {
            authorizingIds.clear()
            backingPrefs = prefs
            clockNowMs = nowProvider
            reloadFromPrefsLocked()
        }
    }

    fun markAuthorizing(context: Context, appWidgetId: Int) {
        restoreFromStore(context)
        markAuthorizing(appWidgetId)
    }

    fun unmarkAuthorizing(context: Context, appWidgetId: Int) {
        restoreFromStore(context)
        unmarkAuthorizing(appWidgetId)
    }

    fun markAuthorizing(appWidgetId: Int) {
        if (appWidgetId <= 0) return
        val expiresAt = clockNowMs() + DEFAULT_TTL_MS
        authorizingIds[appWidgetId] = expiresAt
        synchronized(storeLock) {
            backingPrefs?.edit()?.putLong("$KEY_PREFIX$appWidgetId", expiresAt)?.commit()
        }
    }

    fun unmarkAuthorizing(appWidgetId: Int) {
        if (appWidgetId <= 0) return
        authorizingIds.remove(appWidgetId)
        synchronized(storeLock) {
            backingPrefs?.edit()?.remove("$KEY_PREFIX$appWidgetId")?.apply()
        }
    }

    fun isAuthorizing(appWidgetId: Int): Boolean {
        if (appWidgetId <= 0) return false
        val now = clockNowMs()
        val expiresAt = authorizingIds[appWidgetId] ?: return false
        if (expiresAt > now) return true
        unmarkAuthorizing(appWidgetId)
        return false
    }

    private fun reloadFromPrefsLocked() {
        val prefs = backingPrefs ?: return
        val now = clockNowMs()
        val staleKeys = ArrayList<String>()
        prefs.all.forEach { (key, value) ->
            if (!key.startsWith(KEY_PREFIX)) return@forEach
            val id = key.removePrefix(KEY_PREFIX).toIntOrNull()
            val expiresAt = (value as? Number)?.toLong() ?: 0L
            if (id != null && id > 0 && expiresAt > now) {
                authorizingIds[id] = expiresAt
            } else {
                staleKeys += key
            }
        }
        if (staleKeys.isNotEmpty()) {
            prefs.edit().apply { staleKeys.forEach(::remove) }.apply()
        }
    }
}

/**
 * Defers permanent AppWidgetHost ID unbinding until the removal's configuration revision has
 * been committed to disk, preventing data loss when a process terminates mid-debounce.
 */
internal class WidgetLifecycleReconciler(
    private val deleteWidgetId: (Int) -> Boolean
) {
    private val pendingRemovals = LinkedHashMap<Int, Long>()
    private var latestCommittedRevision: Long = 0L
    private var latestCommittedDiskIds: Set<Int> = emptySet()
    private var latestMemoryRetainedIds: Set<Int> = emptySet()

    @Synchronized
    fun onMemoryRetainedChanged(
        previousRetained: Set<Int>,
        currentRetained: Set<Int>,
        requiredDiskRevision: Long
    ): List<Int> {
        latestMemoryRetainedIds = currentRetained
        currentRetained.forEach { pendingRemovals.remove(it) }
        (previousRetained - currentRetained).forEach { removedId ->
            if (removedId > 0) pendingRemovals[removedId] = requiredDiskRevision
        }
        return drainEligibleRemovalsLocked()
    }

    @Synchronized
    fun onDiskRevisionCommitted(
        committedRevision: Long,
        committedDiskWidgetIds: Set<Int>,
        currentMemoryRetainedIds: Set<Int>
    ): List<Int> {
        if (committedRevision >= latestCommittedRevision) {
            latestCommittedRevision = committedRevision
            latestCommittedDiskIds = committedDiskWidgetIds
        }
        latestMemoryRetainedIds = currentMemoryRetainedIds
        return drainEligibleRemovalsLocked()
    }

    @Synchronized
    fun drainPendingRemovals(): List<Int> = drainEligibleRemovalsLocked()

    private fun drainEligibleRemovalsLocked(): List<Int> {
        if (pendingRemovals.isEmpty()) return emptyList()
        val deleted = ArrayList<Int>()
        val iter = pendingRemovals.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (latestCommittedRevision >= entry.value) {
                val widgetId = entry.key
                val stillReferenced = widgetId in latestCommittedDiskIds ||
                    widgetId in latestMemoryRetainedIds
                if (stillReferenced) {
                    iter.remove()
                } else if (!WidgetAuthorizationGuard.isAuthorizing(widgetId) && tryDeleteSafely(widgetId)) {
                    iter.remove()
                    deleted += widgetId
                }
            }
        }
        return deleted
    }

    @Synchronized
    fun reconcileStartupOrphans(
        hostAllocatedIds: Set<Int>,
        committedDiskWidgetIds: Set<Int>,
        currentMemoryRetainedIds: Set<Int>,
        configLoadDegraded: Boolean = false
    ): List<Int> {
        latestCommittedDiskIds = committedDiskWidgetIds
        latestMemoryRetainedIds = currentMemoryRetainedIds
        if (configLoadDegraded) return emptyList()
        val deleted = ArrayList<Int>()
        hostAllocatedIds.forEach { id ->
            val orphan = id > 0 &&
                id !in committedDiskWidgetIds &&
                id !in currentMemoryRetainedIds &&
                !pendingRemovals.containsKey(id) &&
                !WidgetAuthorizationGuard.isAuthorizing(id)
            if (orphan && tryDeleteSafely(id)) {
                deleted += id
            }
        }
        return deleted
    }

    private fun tryDeleteSafely(widgetId: Int): Boolean =
        runCatching { deleteWidgetId(widgetId) }.getOrDefault(false)
}
