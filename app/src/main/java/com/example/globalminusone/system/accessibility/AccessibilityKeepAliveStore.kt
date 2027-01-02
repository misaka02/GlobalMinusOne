package com.example.globalminusone.system.accessibility

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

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
    private const val KEY_ENABLED = "keep_alive_enabled"
    private const val KEY_LAST_ATTEMPT_MS = "last_auto_attempt_ms"
    private const val KEY_CONSECUTIVE_FAILURES = "consecutive_pulse_failures"
    private const val KEY_LAST_STATUS = "last_heal_status"

    private val persistExecutor = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "gmo-a11y-keepalive-io").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private fun prefs(context: Context) = AppPrefs.open(context, AppPrefs.A11Y_KEEPALIVE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean): Boolean {
        val ok = prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putInt(KEY_CONSECUTIVE_FAILURES, 0)
            .commit()
        if (!ok) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "A11Y_KEEPALIVE_COMMIT_FAIL",
                "无障碍保活开关同步写盘失败(enabled=$enabled)"
            )
        }
        return ok
    }

    fun enqueueSetEnabled(context: Context, enabled: Boolean, onDoneMain: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext ?: context
        persistExecutor.execute {
            val saved = runCatchingCancellable { setEnabled(appCtx, enabled) }.getOrDefault(false)
            mainHandler.post { onDoneMain(saved) }
        }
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
    ): Boolean {
        val p = prefs(context)
        val curFailures = p.getInt(KEY_CONSECUTIVE_FAILURES, 0)
        val nextFailures = when (failureUpdate) {
            FailureCounterUpdate.KEEP -> curFailures
            FailureCounterUpdate.INCREMENT -> curFailures + 1
            FailureCounterUpdate.RESET -> 0
        }
        val ok = p.edit().apply {
            if (updateAttemptTimestamp) putLong(KEY_LAST_ATTEMPT_MS, nowMs)
            putInt(KEY_CONSECUTIVE_FAILURES, nextFailures)
            putString(KEY_LAST_STATUS, status)
        }.commit()
        if (!ok) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "A11Y_KEEPALIVE_COMMIT_FAIL",
                "无障碍保活自愈记录同步写盘失败"
            )
        }
        return ok
    }

    fun resetPulseFailures(context: Context, status: String = "无障碍服务已恢复连接"): Boolean {
        val ok = prefs(context).edit()
            .putInt(KEY_CONSECUTIVE_FAILURES, 0)
            .putString(KEY_LAST_STATUS, status)
            .commit()
        if (!ok) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "A11Y_KEEPALIVE_COMMIT_FAIL",
                "重置无障碍保活失败计数同步写盘失败"
            )
        }
        return ok
    }

    fun enqueueResetPulseFailures(context: Context, status: String = "无障碍服务已恢复连接") {
        val appCtx = context.applicationContext ?: context
        persistExecutor.execute {
            runCatchingCancellable { resetPulseFailures(appCtx, status) }
        }
    }
}
