package com.example.globalminusone.system

import android.os.SystemClock
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.util.concurrent.ConcurrentHashMap

/**
 * Safe monotonic clock usable in both Android runtime and JVM unit tests
 * (falls back to `System.nanoTime()` when Android's `SystemClock` is stubbed or returns 0).
 */
internal fun monotonicSystemNowMs(): Long {
    val elapsed = try {
        SystemClock.elapsedRealtime()
    } catch (_: Exception) {
        0L
    }
    return if (elapsed > 0L) elapsed else System.nanoTime() / 1_000_000L
}

/**
 * Unified offline diagnostic gateway for `system/` subsystems.
 * Replaces scattered raw `android.util.Log.e/w` calls with structured [AppRuntimeLogStore]
 * records and supports per-code rate limiting for periodic polling paths.
 */
internal object SystemDiagnostics {
    private const val DEFAULT_THROTTLE_WINDOW_MS = 60_000L
    private const val MAX_SUMMARY_CHARS = 180
    private val lastLoggedAtByKey = ConcurrentHashMap<String, Long>()

    fun formatFailureSummary(message: String, error: Throwable? = null): String {
        val cleanBase = message.replace('\n', ' ').replace('\r', ' ').trim()
        val detail = error?.let { err ->
            val errMsg = err.message.orEmpty().replace('\n', ' ').replace('\r', ' ').trim()
            if (errMsg.isEmpty()) err.javaClass.simpleName else "${err.javaClass.simpleName}: $errMsg"
        }.orEmpty()
        val combined = when {
            cleanBase.isEmpty() -> detail
            detail.isEmpty() -> cleanBase
            else -> "$cleanBase ($detail)"
        }
        return combined.take(MAX_SUMMARY_CHARS)
    }

    fun warn(
        category: RuntimeLogCategory,
        code: String,
        message: String,
        error: Throwable? = null,
        refId: String = ""
    ) {
        AppRuntimeLogStore.warn(category, code, formatFailureSummary(message, error), refId)
    }

    fun error(
        category: RuntimeLogCategory,
        code: String,
        message: String,
        error: Throwable? = null,
        refId: String = ""
    ) {
        AppRuntimeLogStore.error(category, code, formatFailureSummary(message, error), refId)
    }

    fun warnThrottled(
        category: RuntimeLogCategory,
        code: String,
        message: String,
        error: Throwable? = null,
        minIntervalMs: Long = DEFAULT_THROTTLE_WINDOW_MS,
        nowMs: Long = monotonicSystemNowMs(),
        refId: String = ""
    ): Boolean {
        val key = "${category.name}:$code"
        val interval = minIntervalMs.coerceAtLeast(1L)
        var allowed = false
        lastLoggedAtByKey.compute(key) { _, prev ->
            if (prev == null || nowMs - prev >= interval || nowMs < prev) {
                allowed = true
                nowMs
            } else {
                prev
            }
        }
        if (allowed) {
            warn(category, code, message, error, refId)
        }
        return allowed
    }

    internal fun resetThrottleForTests() {
        lastLoggedAtByKey.clear()
    }
}
