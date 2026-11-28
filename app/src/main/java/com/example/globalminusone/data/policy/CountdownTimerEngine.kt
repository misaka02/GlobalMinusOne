package com.example.globalminusone.data.policy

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

/** Monotonic clock-backed countdown controller that survives panel close without background services. */
internal class CountdownTimerController(
    private val elapsedClockMs: () -> Long
) {
    private val _state = MutableStateFlow(CountdownTimerState())
    val state: StateFlow<CountdownTimerState> = _state.asStateFlow()

    fun selectPresetSeconds(seconds: Int) {
        val ms = seconds.coerceIn(10, 86_400) * 1000L
        _state.value = CountdownTimerState(durationMs = ms, remainingMs = ms)
    }

    fun adjustSeconds(deltaSeconds: Int) {
        val now = elapsedClockMs()
        val cur = refresh(now)
        val deltaMs = deltaSeconds * 1000L
        val nextRemaining = (cur.remainingMs + deltaMs).coerceIn(10_000L, 86_400_000L)
        val nextDuration = maxOf(cur.durationMs, nextRemaining)
        _state.value = if (cur.running) {
            cur.copy(durationMs = nextDuration, remainingMs = nextRemaining, endElapsedMs = now + nextRemaining, finished = false)
        } else {
            cur.copy(durationMs = nextDuration, remainingMs = nextRemaining, finished = false)
        }
    }

    fun startOrResume() {
        val now = elapsedClockMs()
        val cur = refresh(now)
        if (cur.running) return
        val baseRemaining = if (cur.remainingMs > 0L) cur.remainingMs else cur.durationMs
        _state.value = cur.copy(
            remainingMs = baseRemaining,
            running = true,
            endElapsedMs = now + baseRemaining,
            finished = false
        )
    }

    fun pause() {
        val now = elapsedClockMs()
        val cur = refresh(now)
        if (!cur.running) return
        _state.value = cur.copy(running = false, endElapsedMs = 0L)
    }

    fun reset() {
        val cur = _state.value
        _state.value = CountdownTimerState(durationMs = cur.durationMs, remainingMs = cur.durationMs)
    }

    fun refresh(nowMs: Long = elapsedClockMs()): CountdownTimerState {
        val cur = _state.value
        if (!cur.running) return cur
        val rem = (cur.endElapsedMs - nowMs).coerceAtLeast(0L)
        val next = if (rem <= 0L) {
            cur.copy(remainingMs = 0L, running = false, endElapsedMs = 0L, finished = true)
        } else {
            cur.copy(remainingMs = rem)
        }
        if (next != cur) _state.value = next
        return next
    }

    fun clearFinishedFlag() {
        val cur = _state.value
        if (cur.finished) _state.value = cur.copy(finished = false)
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
    val controller = CountdownTimerController { System.nanoTime() / 1_000_000L }
}
