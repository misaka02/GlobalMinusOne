package com.example.globalminusone.system.customcard

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

internal class CustomCardBridgeGuard(
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    maxConcurrentFetches: Int = 2,
    private val gestureWindowMs: Long = 3_000L,
    private val minWriteIntervalMs: Long = 300L
) {
    private val lock = Any()
    private val lastInteractionAtMs = java.util.concurrent.atomic.AtomicLong(-1L)
    private val lastMethodCallAtMs = ConcurrentHashMap<String, Long>()
    private val fetchSemaphore = Semaphore(maxConcurrentFetches.coerceAtLeast(1))

    fun recordUserInteraction() {
        lastInteractionAtMs.set(clockMs())
    }

    fun checkAndConsume(method: String): Result<Unit> = runCatching {
        val op = method.trim()
        val now = clockMs()
        if (op in GESTURE_GATED_METHODS) {
            val interactedAt = lastInteractionAtMs.get()
            require(interactedAt >= 0L && now - interactedAt in 0L..gestureWindowMs) {
                "敏感操作 $op 需要近期真实触控交互后触发"
            }
        }
        if (op in RATE_LIMITED_METHODS) {
            synchronized(lock) {
                val prev = lastMethodCallAtMs[op]
                if (prev != null && now - prev in 0L until minWriteIntervalMs) {
                    error("操作过于频繁，请稍后再试")
                }
                lastMethodCallAtMs[op] = now
            }
        }
    }

    suspend fun <T> withFetchSlot(block: suspend () -> T): T {
        check(fetchSemaphore.tryAcquire()) { "网络请求并发已达上限（最多 2 个）" }
        try {
            return block()
        } finally {
            fetchSemaphore.release()
        }
    }

    companion object {
        private val GESTURE_GATED_METHODS = setOf(
            "readClipboard",
            "clipboardHistory",
            "openUri",
            "apps.launch"
        )
        private val RATE_LIMITED_METHODS = setOf(
            "toast",
            "stash",
            "todos.add",
            "todos.toggle",
            "notes.set",
            "storage.set",
            "storage.remove",
            "openUri",
            "apps.launch"
        )
    }
}
