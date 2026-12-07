package com.example.globalminusone.system.accessibility

import android.content.Context

internal enum class FailureCounterUpdate {
    KEEP,
    INCREMENT,
    RESET
}

/**
 * Lightweight isolated storage for optional Accessibility keep-alive & self-heal state,
 * kept out of `GlobalMinusOneState` to avoid bloating `Models.kt`.
 */
internal object AccessibilityKeepAliveStore {
    private const val PREFS_NAME = "gmo_a11y_keepalive_prefs"
    private const val KEY_ENABLED = "keep_alive_enabled"
    private const val KEY_LAST_ATTEMPT_MS = "last_auto_attempt_ms"
    private const val KEY_CONSECUTIVE_FAILURES = "consecutive_pulse_failures"
    private const val KEY_LAST_STATUS = "last_heal_status"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putInt(KEY_CONSECUTIVE_FAILURES, 0)
            .apply()
    }

    fun lastAutoAttemptMs(context: Context): Long = prefs(context).getLong(KEY_LAST_ATTEMPT_MS, 0L)

    fun consecutivePulseFailures(context: Context): Int = prefs(context).getInt(KEY_CONSECUTIVE_FAILURES, 0)

    fun lastHealStatus(context: Context): String = prefs(context).getString(KEY_LAST_STATUS, "").orEmpty()

    fun recordAttempt(
        context: Context,
        status: String,
        failureUpdate: FailureCounterUpdate,
        updateAttemptTimestamp: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val p = prefs(context)
        val curFailures = p.getInt(KEY_CONSECUTIVE_FAILURES, 0)
        val nextFailures = when (failureUpdate) {
            FailureCounterUpdate.KEEP -> curFailures
            FailureCounterUpdate.INCREMENT -> curFailures + 1
            FailureCounterUpdate.RESET -> 0
        }
        p.edit().apply {
            if (updateAttemptTimestamp) putLong(KEY_LAST_ATTEMPT_MS, nowMs)
            putInt(KEY_CONSECUTIVE_FAILURES, nextFailures)
            putString(KEY_LAST_STATUS, status)
        }.apply()
    }

    fun resetPulseFailures(context: Context, status: String = "无障碍服务已恢复连接") {
        prefs(context).edit()
            .putInt(KEY_CONSECUTIVE_FAILURES, 0)
            .putString(KEY_LAST_STATUS, status)
            .apply()
    }
}
