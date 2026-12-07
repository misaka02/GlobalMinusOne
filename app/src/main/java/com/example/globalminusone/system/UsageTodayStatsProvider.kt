package com.example.globalminusone.system

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class TodayUsageTransition(
    val packageName: String?,
    val time: Long,
    val foreground: Boolean,
    val className: String? = null
)

internal data class TodayAppUsageSummary(
    val packageName: String,
    val foregroundMillis: Long
)

internal data class TodayUsageSnapshot(
    val granted: Boolean = false,
    val totalMinutes: Int = 0,
    val topApps: List<TodayAppUsageSummary> = emptyList(),
    val queryFailed: Boolean = false,
    val errorMessage: String? = null
)

internal fun mergeIntervalUnionMillis(intervals: List<Pair<Long, Long>>): Long {
    if (intervals.isEmpty()) return 0L
    val sorted = intervals.asSequence().filter { it.second > it.first }.sortedBy { it.first }.toList()
    if (sorted.isEmpty()) return 0L
    var total = 0L
    var curStart = sorted[0].first
    var curEnd = sorted[0].second
    for (i in 1 until sorted.size) {
        val (s, e) = sorted[i]
        if (s <= curEnd) {
            if (e > curEnd) curEnd = e
        } else {
            total += curEnd - curStart
            curStart = s; curEnd = e
        }
    }
    return total + (curEnd - curStart)
}

internal object UsageTodayStatsProvider {
    private val cacheMutex = Mutex()
    private var cached: TodayUsageSnapshot? = null
    private var cachedAtMs: Long = 0L
    private var cachedPerm: Boolean = false
    private var cachedDayKey: Int = -1
    private const val CACHE_TTL_MS = 30_000L

    internal fun localDayKey(cal: Calendar = Calendar.getInstance()): Int =
        cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)

    private fun canUseCachedSnapshot(
        forceRefresh: Boolean,
        prev: TodayUsageSnapshot?,
        granted: Boolean,
        todayKey: Int,
        nowMs: Long
    ): Boolean {
        if (forceRefresh || prev == null) return false
        return granted == cachedPerm && todayKey == cachedDayKey && nowMs - cachedAtMs in 0L..CACHE_TTL_MS
    }

    suspend fun readTodayUsageSummary(
        context: Context,
        forceRefresh: Boolean = false
    ): TodayUsageSnapshot = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val granted = hasUsagePermission(context)
            val now = SystemClock.elapsedRealtime()
            val todayKey = localDayKey()
            val prev = cached
            if (prev != null && canUseCachedSnapshot(forceRefresh, prev, granted, todayKey, now)) {
                return@withContext prev
            }
            val fresh = computeSnapshot(context, granted)
            if (!fresh.queryFailed) {
                cached = fresh
                cachedPerm = granted
                cachedDayKey = todayKey
                cachedAtMs = SystemClock.elapsedRealtime()
            }
            fresh
        }
    }

    private fun computeSnapshot(context: Context, granted: Boolean): TodayUsageSnapshot {
        if (!granted) return TodayUsageSnapshot(granted = false)
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return TodayUsageSnapshot(granted = true, queryFailed = true, errorMessage = "系统使用统计服务不可用")
        val now = System.currentTimeMillis()
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val queryResult = runCatching { manager.queryEvents(midnight - 48L * 3_600_000L, now) }
        val query = queryResult.getOrNull() ?: return TodayUsageSnapshot(
            granted = true,
            queryFailed = true,
            errorMessage = queryResult.exceptionOrNull()?.message ?: "使用统计事件流为空"
        )
        val event = UsageEvents.Event()
        val transitions = mutableListOf<TodayUsageTransition>()
        while (query.hasNextEvent()) {
            query.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED ->
                    transitions += TodayUsageTransition(event.packageName, event.timeStamp, true, event.className)
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                    transitions += TodayUsageTransition(event.packageName, event.timeStamp, false, event.className)
                16, 17, 26 -> transitions += TodayUsageTransition(null, event.timeStamp, false)
            }
        }
        return summarizeTransitions(transitions, midnight, now)
    }

    internal fun summarizeTransitions(
        events: List<TodayUsageTransition>,
        startMs: Long,
        endMs: Long
    ): TodayUsageSnapshot {
        val activeClasses = mutableMapOf<String, MutableSet<String>>()
        val activeStartedAt = mutableMapOf<String, Long>()
        val totals = mutableMapOf<String, Long>()
        val foregroundIntervals = mutableListOf<Pair<Long, Long>>()

        fun record(pkg: String, from: Long, to: Long) {
            val clampedFrom = maxOf(from, startMs)
            val clampedTo = minOf(to, endMs)
            val delta = (clampedTo - clampedFrom).coerceAtLeast(0L)
            if (delta > 0L) {
                totals[pkg] = (totals[pkg] ?: 0L) + delta
                foregroundIntervals += clampedFrom to clampedTo
            }
        }

        fun closePkg(pkg: String, atTime: Long) {
            activeClasses.remove(pkg)
            activeStartedAt.remove(pkg)?.let { record(pkg, it, atTime) }
        }

        events.asSequence().filter { it.time <= endMs }.sortedBy { it.time }.forEach { ev ->
            val pkg = ev.packageName
            when {
                pkg == null -> {
                    activeStartedAt.forEach { (p, from) -> record(p, from, ev.time) }
                    activeClasses.clear(); activeStartedAt.clear()
                }
                ev.foreground -> {
                    activeClasses.getOrPut(pkg) { mutableSetOf() }.add(ev.className.orEmpty())
                    activeStartedAt.putIfAbsent(pkg, ev.time)
                }
                ev.className == null -> closePkg(pkg, ev.time)
                else -> {
                    val classes = activeClasses[pkg]
                    if (classes != null) {
                        classes.remove(ev.className)
                        if (classes.isEmpty()) closePkg(pkg, ev.time)
                    }
                }
            }
        }
        activeStartedAt.forEach { (p, from) -> record(p, from, endMs) }
        val totalMs = mergeIntervalUnionMillis(foregroundIntervals)
        val sorted = totals.entries.filter { it.value > 0L }
            .sortedByDescending { it.value }
            .map { TodayAppUsageSummary(it.key, it.value) }
        return TodayUsageSnapshot(
            granted = true,
            totalMinutes = (totalMs / 60_000L).toInt(),
            topApps = sorted
        )
    }

    private fun hasUsagePermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}
