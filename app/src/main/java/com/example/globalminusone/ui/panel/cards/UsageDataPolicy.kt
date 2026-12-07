package com.example.globalminusone.ui.panel.cards

import com.example.globalminusone.system.mergeIntervalUnionMillis

internal data class AppUsageTransition(
    val packageName: String?,
    val time: Long,
    val foreground: Boolean,
    val className: String? = null
)

internal data class AppUsageEntry(
    val packageName: String,
    val foregroundMillis: Long,
    val launchCount: Int,
    val lastUsedMs: Long,
    val hourlyMillis: List<Long> = List(24) { 0L }
)

internal data class UsageSummary(
    val recentPackages: List<String>,
    val foregroundMillis: Long,
    val perApp: List<AppUsageEntry> = emptyList()
)

private const val ONE_HOUR_MS = 3_600_000L

// Track per-component sessions so switching activities inside the same app neither splits nor double-counts time.
internal fun summarizeAppUsage(events: List<AppUsageTransition>, start: Long, end: Long): UsageSummary {
    val acc = UsageAccumulator(start, end)
    events.asSequence()
        .filter { it.time <= end }
        .sortedBy { it.time }
        .forEach { acc.apply(it) }
    acc.flushRemaining()
    return acc.buildSummary()
}

private class UsageAccumulator(private val start: Long, private val end: Long) {
    private val activeClasses = mutableMapOf<String, MutableSet<String>>()
    private val activeStartedAt = mutableMapOf<String, Long>()
    private val lastUsed = mutableMapOf<String, Long>()
    private val appTotals = mutableMapOf<String, Long>()
    private val appLaunches = mutableMapOf<String, Int>()
    private val appHours = mutableMapOf<String, LongArray>()
    private val foregroundIntervals = mutableListOf<Pair<Long, Long>>()

    fun apply(event: AppUsageTransition) {
        val pkg = event.packageName
        when {
            pkg == null -> closeAll(event.time)
            event.foreground -> openClass(pkg, event.className.orEmpty(), event.time)
            event.className == null -> closePackage(pkg, event.time)
            else -> closeClass(pkg, event.className, event.time)
        }
    }

    fun flushRemaining() = activeStartedAt.forEach { (pkg, resumed) -> recordDuration(pkg, resumed, end) }

    fun buildSummary(): UsageSummary {
        val perAppEntries = appTotals.entries
            .filter { it.value > 0L }
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenByDescending { lastUsed[it.key] ?: 0L })
            .map { (pkg, ms) ->
                AppUsageEntry(pkg, ms, appLaunches[pkg] ?: 1, lastUsed[pkg] ?: 0L, appHours[pkg]?.toList() ?: List(24) { 0L })
            }
        return UsageSummary(
            recentPackages = lastUsed.entries.sortedByDescending { it.value }.map { it.key },
            foregroundMillis = mergeIntervalUnionMillis(foregroundIntervals),
            perApp = perAppEntries
        )
    }

    private fun openClass(pkg: String, cls: String, time: Long) {
        activeClasses.getOrPut(pkg) { mutableSetOf() }.add(cls)
        if (activeStartedAt.putIfAbsent(pkg, time) == null && time >= start) {
            appLaunches[pkg] = (appLaunches[pkg] ?: 0) + 1
        }
        lastUsed[pkg] = maxOf(lastUsed[pkg] ?: 0L, time)
    }

    private fun closeClass(pkg: String, cls: String, time: Long) {
        val classes = activeClasses[pkg] ?: return
        classes.remove(cls)
        if (classes.isEmpty()) closePackage(pkg, time)
    }

    private fun closeAll(atTime: Long) {
        activeStartedAt.forEach { (pkg, resumed) -> recordDuration(pkg, resumed, atTime) }
        activeClasses.clear()
        activeStartedAt.clear()
    }

    private fun closePackage(pkg: String, atTime: Long) {
        activeClasses.remove(pkg)
        activeStartedAt.remove(pkg)?.let { resumed -> recordDuration(pkg, resumed, atTime) }
    }

    private fun recordDuration(pkg: String, fromMs: Long, toMs: Long) {
        val clampedStart = maxOf(fromMs, start)
        val clampedEnd = minOf(toMs, end)
        val delta = (clampedEnd - clampedStart).coerceAtLeast(0L)
        if (delta <= 0L) return
        foregroundIntervals += clampedStart to clampedEnd
        appTotals[pkg] = (appTotals[pkg] ?: 0L) + delta
        accumulateIntoHourlyBuckets(clampedStart, clampedEnd, start, appHours.getOrPut(pkg) { LongArray(24) })
    }
}

private fun accumulateIntoHourlyBuckets(spanStart: Long, spanEnd: Long, dayStartMs: Long, buckets: LongArray) {
    if (spanEnd <= spanStart) return
    for (hour in 0 until 24) {
        val bucketStart = dayStartMs + hour * ONE_HOUR_MS
        val bucketEnd = bucketStart + ONE_HOUR_MS
        val overlapStart = maxOf(spanStart, bucketStart)
        val overlapEnd = minOf(spanEnd, bucketEnd)
        if (overlapEnd > overlapStart) buckets[hour] += overlapEnd - overlapStart
    }
}
