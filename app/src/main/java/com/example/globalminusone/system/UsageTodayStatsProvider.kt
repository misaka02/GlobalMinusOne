package com.example.globalminusone.system

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class TodayUsageTransition(
    val packageName: String?,
    val time: Long,
    val foreground: Boolean,
    val className: String? = null,
    val instanceId: Int? = null,
    val isStopEvent: Boolean = false
)

internal class ForegroundSessionTracker {
    private val instanceKeys = mutableMapOf<String, MutableSet<String>>()
    private val classCounts = mutableMapOf<String, MutableMap<String, Int>>()
    private val pendingPauses = mutableMapOf<String, MutableMap<String, Int>>()

    fun open(pkg: String, cls: String, instanceId: Int?) {
        val validId = instanceId?.takeIf { it != 0 }
        if (validId != null) {
            instanceKeys.getOrPut(pkg) { mutableSetOf() }.add("$cls#$validId")
        } else {
            val counts = classCounts.getOrPut(pkg) { mutableMapOf() }
            counts[cls] = (counts[cls] ?: 0) + 1
        }
    }

    fun close(pkg: String, cls: String?, instanceId: Int?, isStopEvent: Boolean): Boolean {
        val validId = instanceId?.takeIf { it != 0 }
        return when {
            validId != null -> closeByInstance(pkg, cls.orEmpty(), validId)
            cls == null -> {
                val shouldClose = !isStopEvent || pendingPauses[pkg].isNullOrEmpty()
                if (shouldClose) clearPackage(pkg)
                shouldClose
            }
            else -> closeByClass(pkg, cls, isStopEvent)
        }
    }

    private fun closeByInstance(pkg: String, cls: String, validId: Int): Boolean {
        val keys = instanceKeys[pkg] ?: return false
        val removed = keys.remove("$cls#$validId")
        if (keys.isEmpty()) instanceKeys.remove(pkg)
        return removed && isEmpty(pkg)
    }

    private fun closeByClass(pkg: String, cls: String, isStopEvent: Boolean): Boolean {
        if (isStopEvent && consumePendingPause(pkg, cls)) return false
        val counts = classCounts[pkg] ?: return false
        val current = counts[cls] ?: return false
        if (current <= 0) return false
        if (!isStopEvent) {
            val pauses = pendingPauses.getOrPut(pkg) { mutableMapOf() }
            pauses[cls] = (pauses[cls] ?: 0) + 1
        }
        val next = current - 1
        if (next <= 0) counts.remove(cls) else counts[cls] = next
        if (counts.isEmpty()) classCounts.remove(pkg)
        return isEmpty(pkg)
    }

    private fun consumePendingPause(pkg: String, cls: String): Boolean {
        val pauses = pendingPauses[pkg] ?: return false
        val pending = pauses[cls] ?: return false
        if (pending <= 1) pauses.remove(cls) else pauses[cls] = pending - 1
        if (pauses.isEmpty()) pendingPauses.remove(pkg)
        return true
    }

    fun clearPackage(pkg: String) {
        instanceKeys.remove(pkg)
        classCounts.remove(pkg)
        // Intentionally preserve pendingPauses[pkg] across a normal package close so a delayed
        // ACTIVITY_STOPPED from the just-paused activity cannot prematurely close a rapid re-resume
        // of the same package (see cr_r2_01). Screen-off/shutdown resets pendingPauses in clearAll().
    }

    fun clearAll() {
        instanceKeys.clear()
        classCounts.clear()
        pendingPauses.clear()
    }

    private fun isEmpty(pkg: String): Boolean =
        instanceKeys[pkg].isNullOrEmpty() && classCounts[pkg].isNullOrEmpty()
}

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
            val now = monotonicSystemNowMs()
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
                cachedAtMs = monotonicSystemNowMs()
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
        val queryResult = runCatchingCancellable { manager.queryEvents(midnight - 48L * 3_600_000L, now) }
        val query = queryResult.getOrNull() ?: run {
            val err = queryResult.exceptionOrNull()
            SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "USAGE_STATS_QUERY_FAIL", "查询使用统计事件失败", err)
            return TodayUsageSnapshot(
                granted = true,
                queryFailed = true,
                errorMessage = err?.message ?: "使用统计事件流为空"
            )
        }
        val event = UsageEvents.Event()
        val transitions = mutableListOf<TodayUsageTransition>()
        while (query.hasNextEvent()) {
            query.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED ->
                    transitions += TodayUsageTransition(event.packageName, event.timeStamp, true, event.className)
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                    transitions += TodayUsageTransition(
                        event.packageName, event.timeStamp, false, event.className,
                        isStopEvent = event.eventType == UsageEvents.Event.ACTIVITY_STOPPED
                    )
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
        if (endMs <= startMs) return TodayUsageSnapshot(granted = true)
        val tracker = ForegroundSessionTracker()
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
            tracker.clearPackage(pkg)
            activeStartedAt.remove(pkg)?.let { record(pkg, it, atTime) }
        }

        events.asSequence().filter { it.time <= endMs }.sortedBy { it.time }.forEach { ev ->
            val rawPkg = ev.packageName
            when {
                rawPkg == null -> {
                    activeStartedAt.forEach { (p, from) -> record(p, from, ev.time) }
                    tracker.clearAll(); activeStartedAt.clear()
                }
                rawPkg.isBlank() -> Unit
                ev.foreground -> {
                    val pkg = rawPkg.trim()
                    tracker.open(pkg, ev.className.orEmpty(), ev.instanceId)
                    activeStartedAt.putIfAbsent(pkg, ev.time)
                }
                else -> {
                    val pkg = rawPkg.trim()
                    if (tracker.close(pkg, ev.className, ev.instanceId, ev.isStopEvent)) {
                        closePkg(pkg, ev.time)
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
