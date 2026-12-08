package com.example.globalminusone.data.policy

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CountdownTimerState(
    val durationMs: Long = 300_000L,
    val remainingMs: Long = 300_000L,
    val running: Boolean = false,
    val endElapsedMs: Long = 0L,
    val finished: Boolean = false
)

internal interface CountdownTimerScheduler {
    fun schedule(delayMs: Long, onDue: () -> Unit)
    fun cancel()
}

/** Monotonic clock-backed countdown controller with optional scheduler that survives view disposal. */
internal class CountdownTimerController(
    private val elapsedClockMs: () -> Long
) {
    constructor(elapsedClockMs: () -> Long, scheduler: CountdownTimerScheduler?) : this(elapsedClockMs) {
        activeScheduler = scheduler
    }
    private val lock = Any()
    private val _state = MutableStateFlow(CountdownTimerState())
    val state: StateFlow<CountdownTimerState> = _state.asStateFlow()

    @Volatile
    private var activeScheduler: CountdownTimerScheduler? = null

    @Volatile
    private var onFinished: (() -> Boolean)? = null

    fun setScheduler(next: CountdownTimerScheduler?) {
        val prev = activeScheduler
        if (prev !== next) prev?.cancel()
        activeScheduler = next
        val cur = refresh()
        if (cur.running) next?.schedule(cur.remainingMs.coerceAtLeast(1L)) { refresh() }
    }

    fun setOnFinishedListener(listener: (() -> Boolean)?) {
        onFinished = listener
        val shouldNotify = synchronized(lock) { _state.value.finished }
        if (shouldNotify && listener?.invoke() == true) {
            clearFinishedFlag()
        }
    }

    fun selectPresetSeconds(seconds: Int) {
        val ms = seconds.coerceIn(10, 86_400) * 1000L
        val next = CountdownTimerState(durationMs = ms, remainingMs = ms)
        synchronized(lock) { _state.value = next }
        syncSchedulerAndNotify(next, justFinished = false)
    }

    fun adjustSeconds(deltaSeconds: Int) {
        val now = elapsedClockMs()
        val (next, justFinished) = synchronized(lock) {
            val (cur, expiredBeforeAdjust) = refreshLocked(now)
            val deltaMs = deltaSeconds * 1000L
            val computed = if (cur.running) {
                val rawNext = cur.remainingMs + deltaMs
                if (rawNext <= 0L) {
                    cur.copy(remainingMs = 0L, running = false, endElapsedMs = 0L, finished = true)
                } else {
                    val nextRemaining = rawNext.coerceAtMost(86_400_000L)
                    cur.copy(
                        durationMs = maxOf(cur.durationMs, nextRemaining),
                        remainingMs = nextRemaining,
                        endElapsedMs = now + nextRemaining,
                        finished = false
                    )
                }
            } else {
                val minFloor = if (cur.remainingMs in 1L until 10_000L && deltaMs < 0L) 1_000L else 10_000L
                val nextRemaining = (cur.remainingMs + deltaMs).coerceIn(minFloor, 86_400_000L)
                cur.copy(
                    durationMs = maxOf(cur.durationMs, nextRemaining),
                    remainingMs = nextRemaining,
                    finished = false
                )
            }
            _state.value = computed
            computed to (expiredBeforeAdjust || (!cur.finished && computed.finished))
        }
        syncSchedulerAndNotify(next, justFinished)
    }

    fun startOrResume() {
        val now = elapsedClockMs()
        var scheduleNow = false
        val (next, expiredBeforeStart) = synchronized(lock) {
            val (cur, expired) = refreshLocked(now)
            if (cur.running) return@synchronized cur to expired
            val baseRemaining = if (cur.remainingMs > 0L) cur.remainingMs else cur.durationMs
            val started = cur.copy(
                remainingMs = baseRemaining,
                running = true,
                endElapsedMs = now + baseRemaining,
                finished = false
            )
            _state.value = started
            scheduleNow = true
            started to expired
        }
        if (scheduleNow || expiredBeforeStart) {
            syncSchedulerAndNotify(next, justFinished = expiredBeforeStart)
        }
    }

    fun pause() {
        val now = elapsedClockMs()
        val (next, expired) = synchronized(lock) {
            val (cur, justExpired) = refreshLocked(now)
            if (!cur.running) return@synchronized cur to justExpired
            val paused = cur.copy(running = false, endElapsedMs = 0L)
            _state.value = paused
            paused to justExpired
        }
        syncSchedulerAndNotify(next, expired)
    }

    fun reset() {
        val next = synchronized(lock) {
            val cur = _state.value
            CountdownTimerState(durationMs = cur.durationMs, remainingMs = cur.durationMs).also {
                _state.value = it
            }
        }
        syncSchedulerAndNotify(next, justFinished = false)
    }

    fun refresh(nowMs: Long = elapsedClockMs()): CountdownTimerState {
        val (next, justFinished) = synchronized(lock) { refreshLocked(nowMs) }
        if (justFinished) syncSchedulerAndNotify(next, justFinished = true)
        return next
    }

    fun clearFinishedFlag() {
        synchronized(lock) {
            val cur = _state.value
            if (cur.finished) _state.value = cur.copy(finished = false)
        }
    }

    private fun refreshLocked(nowMs: Long): Pair<CountdownTimerState, Boolean> {
        val cur = _state.value
        if (!cur.running) return cur to false
        val rem = (cur.endElapsedMs - nowMs).coerceAtLeast(0L)
        val next = if (rem <= 0L) {
            cur.copy(remainingMs = 0L, running = false, endElapsedMs = 0L, finished = true)
        } else {
            cur.copy(remainingMs = rem)
        }
        if (next != cur) _state.value = next
        return next to (!cur.finished && next.finished)
    }

    private fun syncSchedulerAndNotify(next: CountdownTimerState, justFinished: Boolean) {
        val scheduler = activeScheduler
        if (next.running) {
            scheduler?.schedule(next.remainingMs.coerceAtLeast(1L)) { refresh() }
        } else {
            scheduler?.cancel()
        }
        if (justFinished && onFinished?.invoke() == true) {
            clearFinishedFlag()
        }
    }

    companion object {
        fun formatCountdown(ms: Long): String {
            val totalSec = ((ms.coerceAtLeast(0L) + 999L) / 1000L).toInt()
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) "%02d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
        }
    }
}

internal object GlobalCountdownTimer {
    val controller = CountdownTimerController { SystemClock.elapsedRealtime() }
}
