package com.example.globalminusone.data.policy

/**
 * Snapshot of temporary trigger suppression evaluated against a hybrid clock:
 * monotonic clock while in-session (immune to wall-clock adjustments) and
 * persisted wall-clock deadline across process restarts.
 */
internal data class TriggerPauseStatus(
    val paused: Boolean,
    val remainingMs: Long
)

/**
 * Tracks in-session trigger pause durations using monotonic time while storing
 * a wall-clock deadline for restart continuity.
 */
internal class TriggerPauseClock {
    private var anchoredWallDeadlineMs: Long = 0L
    private var monotonicDeadlineMs: Long = 0L
    private var exhaustedWallDeadlineMs: Long = 0L

    @Synchronized
    fun recordSessionPause(
        durationMs: Long,
        wallNowMs: Long,
        monotonicNowMs: Long
    ): Long {
        if (durationMs <= 0L) {
            anchoredWallDeadlineMs = 0L
            monotonicDeadlineMs = 0L
            exhaustedWallDeadlineMs = 0L
            return 0L
        }
        val clampedDuration = durationMs.coerceAtMost(MAX_PAUSE_DURATION_MS)
        val wallDeadline = wallNowMs + clampedDuration
        anchoredWallDeadlineMs = wallDeadline
        monotonicDeadlineMs = monotonicNowMs + clampedDuration
        exhaustedWallDeadlineMs = 0L
        return wallDeadline
    }

    @Synchronized
    fun clearSessionPause() {
        anchoredWallDeadlineMs = 0L
        monotonicDeadlineMs = 0L
        exhaustedWallDeadlineMs = 0L
    }

    @Synchronized
    fun evaluate(
        wallDeadlineMs: Long,
        wallNowMs: Long,
        monotonicNowMs: Long
    ): TriggerPauseStatus {
        if (wallDeadlineMs <= 0L) {
            anchoredWallDeadlineMs = 0L
            monotonicDeadlineMs = 0L
            exhaustedWallDeadlineMs = 0L
            return TriggerPauseStatus(paused = false, remainingMs = 0L)
        }
        if (wallDeadlineMs == exhaustedWallDeadlineMs) {
            return TriggerPauseStatus(paused = false, remainingMs = 0L)
        }
        if (wallDeadlineMs == anchoredWallDeadlineMs && monotonicDeadlineMs > 0L) {
            val remaining = (monotonicDeadlineMs - monotonicNowMs).coerceAtLeast(0L)
            if (remaining <= 0L) {
                anchoredWallDeadlineMs = 0L
                monotonicDeadlineMs = 0L
                exhaustedWallDeadlineMs = wallDeadlineMs
            }
            return TriggerPauseStatus(paused = remaining > 0L, remainingMs = remaining)
        }
        val wallRemaining = (wallDeadlineMs - wallNowMs).coerceIn(0L, MAX_PAUSE_DURATION_MS)
        if (wallRemaining <= 0L) {
            anchoredWallDeadlineMs = 0L
            monotonicDeadlineMs = 0L
            exhaustedWallDeadlineMs = wallDeadlineMs
            return TriggerPauseStatus(paused = false, remainingMs = 0L)
        }
        anchoredWallDeadlineMs = wallDeadlineMs
        monotonicDeadlineMs = monotonicNowMs + wallRemaining
        return TriggerPauseStatus(paused = true, remainingMs = wallRemaining)
    }

    companion object {
        private const val MAX_PAUSE_DURATION_MS = 24 * 60 * 60 * 1000L
    }
}
