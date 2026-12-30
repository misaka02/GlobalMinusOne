package com.example.globalminusone.ui.panel.file

import java.util.Locale

/** Pure lifecycle & bounds helpers for embedded audio/video preview windows. */
internal object MediaPreviewPolicy {
    fun shouldAutoStartPreparedAudio(windowContentVisible: Boolean): Boolean = windowContentVisible

    fun sanitizeAudioPositionMs(positionMs: Int, durationMs: Int): Int {
        val maxDuration = durationMs.coerceAtLeast(0)
        return positionMs.coerceIn(0, maxDuration)
    }

    fun computeVideoSeekTargetMs(currentPositionMs: Int, durationMs: Int, deltaMs: Int): Int {
        val current = currentPositionMs.coerceAtLeast(0)
        val raw = (current.toLong() + deltaMs.toLong()).coerceAtLeast(0L)
        return if (durationMs > 0) {
            raw.coerceAtMost(durationMs.toLong()).toInt()
        } else {
            raw.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }

    fun formatMediaTime(milliseconds: Int): String {
        val seconds = milliseconds.coerceAtLeast(0) / 1000
        return "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
    }
}
