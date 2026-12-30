package com.example.globalminusone.system.media

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.SystemDiagnostics
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal fun publicBrightnessPercent(raw: Int?): Int? = raw?.takeIf { it in 1..255 }
    ?.let { ((it - 1) * 100f / 254f).roundToInt() }
internal fun publicBrightnessValue(percent: Int): Int = (1 + percent.coerceIn(0, 100) * 254f / 100f).roundToInt()
enum class BrightnessMode { MANUAL, AUTOMATIC, UNKNOWN }

internal fun brightnessMode(raw: Int?): BrightnessMode = when (raw) {
    0 -> BrightnessMode.MANUAL
    1 -> BrightnessMode.AUTOMATIC
    else -> BrightnessMode.UNKNOWN
}

/** Framework bounds are negative evidence only, never a vendor raw-scale adapter. */
internal class PublicBrightnessScaleGuard {
    private var contradicted = false
    private var rejectedBounds: Pair<Int?, Int?>? = null

    @Synchronized
    fun observeRaw(raw: Int?) {
        if (raw != null && raw > 255) { contradicted = true; rejectedBounds = null }
    }

    @Synchronized
    fun percent(raw: Int?, resourceMin: Int? = null, resourceMax: Int? = null): Int? {
        val bounds = resourceMin to resourceMax
        if ((raw != null && raw > 255) || (resourceMin != null && resourceMin !in 0..255) ||
            (resourceMax != null && resourceMax !in 1..255) ||
            (resourceMin != null && resourceMax != null && resourceMin > resourceMax)) {
            // OEM bounds are not evidence for a safe 1..255 Settings write.
            contradicted = true
            rejectedBounds = bounds
        } else if (contradicted && rejectedBounds != null && rejectedBounds != bounds &&
            raw != null && raw in 1..255 && resourceMin != null && resourceMin in 0..255 && resourceMax == 255) {
            // Recovery requires changed explicit framework scale evidence. A smaller
            // raw value on the same OEM scale must never re-enable a 1..255 write.
            contradicted = false
            rejectedBounds = null
        }
        return if (contradicted) null else publicBrightnessPercent(raw)
    }
}

internal object SharedBrightnessScaleGuard {
    val instance = PublicBrightnessScaleGuard()
}

data class BrightnessState(val percent: Int?, val mode: BrightnessMode, val permitted: Boolean) {
    val automatic: Boolean get() = mode == BrightnessMode.AUTOMATIC
    val modeKnown: Boolean get() = mode != BrightnessMode.UNKNOWN
    val canWrite: Boolean get() = percent != null && percent in 0..100 && mode == BrightnessMode.MANUAL && permitted
}

internal const val WINDOW_BRIGHTNESS_OVERRIDE_NONE = -1f

internal fun brightnessPercentToWindowFloat(percent: Int): Float =
    (percent.coerceIn(0, 100) / 100f).coerceIn(0.01f, 1f)

/**
 * Tracks a panel-requested `LayoutParams.screenBrightness` override so video apps (like Bilibili)
 * that override window brightness underneath cannot block panel brightness control, while yielding
 * immediately when auto-brightness, another brightness controller, foreground app switch, or screen-off happens.
 */
internal class ForegroundBrightnessOverrideController {
    private var overrideFloat: Float = WINDOW_BRIGHTNESS_OVERRIDE_NONE
    private var ownerPackage: String = ""
    private var lastWrittenSystemRaw: Int? = null

    @Synchronized
    fun current(): Float = overrideFloat

    @Synchronized
    fun onSliderApplied(percent: Int, writtenSystemRaw: Int?, foregroundPackage: String): Float {
        lastWrittenSystemRaw = writtenSystemRaw
        ownerPackage = foregroundPackage
        overrideFloat = brightnessPercentToWindowFloat(percent)
        return overrideFloat
    }

    @Synchronized
    fun onSystemBrightnessObserved(raw: Int?, mode: BrightnessMode): Float {
        if (overrideFloat >= 0f &&
            (mode == BrightnessMode.AUTOMATIC || (raw != null && lastWrittenSystemRaw != null && raw != lastWrittenSystemRaw))
        ) {
            return clear()
        }
        return overrideFloat
    }

    @Synchronized
    fun onForegroundPackageChanged(newPackage: String): Float {
        if (overrideFloat >= 0f && ownerPackage.isNotBlank() && newPackage.isNotBlank() && newPackage != ownerPackage) {
            return clear()
        }
        return overrideFloat
    }

    @Synchronized
    fun clear(): Float {
        overrideFloat = WINDOW_BRIGHTNESS_OVERRIDE_NONE
        ownerPackage = ""
        lastWrittenSystemRaw = null
        return overrideFloat
    }
}

/** Coalesces slider drag brightness writes onto IO while keeping commit confirmation serialized. */
internal class AsyncBrightnessWriter(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val writePercent: (Int) -> Boolean
) {
    private val mutex = Mutex()
    private val stateLock = Any()
    private var latestSeq: Long = 0L
    private var pendingPercent: Int = NO_PENDING
    private var drainJob: Job? = null

    fun enqueue(percent: Int) {
        synchronized(stateLock) {
            latestSeq++
            pendingPercent = percent.coerceIn(0, 100)
        }
        ensureDrainRunning()
    }

    fun commit(percent: Int, onResult: (Boolean) -> Unit) {
        val target = percent.coerceIn(0, 100)
        val commitSeq = synchronized(stateLock) {
            val seq = ++latestSeq
            pendingPercent = NO_PENDING
            seq
        }
        scope.launch(mainDispatcher) {
            val ok = withContext(ioDispatcher) {
                mutex.withLock {
                    val superseded = synchronized(stateLock) { latestSeq > commitSeq }
                    if (superseded) {
                        // A newer drag or commit arrived while waiting for the lock; never overwrite it.
                        true
                    } else {
                        runCatchingCancellable { writePercent(target) }.getOrElse { failure ->
                            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "BRIGHTNESS_COMMIT_FAIL", "提交屏幕亮度失败", failure)
                            false
                        }
                    }
                }
            }
            onResult(ok)
        }
    }

    private fun ensureDrainRunning() {
        synchronized(stateLock) {
            if (drainJob?.isActive == true) return
            drainJob = scope.launch(ioDispatcher) {
                try {
                    while (true) {
                        val remaining = mutex.withLock {
                            val next = synchronized(stateLock) {
                                val value = pendingPercent
                                pendingPercent = NO_PENDING
                                value
                            }
                            if (next != NO_PENDING) {
                                runCatchingCancellable { writePercent(next) }.onFailure { failure ->
                                    SystemDiagnostics.warnThrottled(
                                        RuntimeLogCategory.OVERLAY,
                                        "BRIGHTNESS_DRAG_FAIL",
                                        "拖动写入屏幕亮度失败",
                                        failure
                                    )
                                }
                            }
                            synchronized(stateLock) { pendingPercent }
                        }
                        if (remaining == NO_PENDING) break
                    }
                } finally {
                    onDrainFinished()
                }
            }
        }
    }

    private fun onDrainFinished() {
        val shouldRestart = synchronized(stateLock) {
            drainJob = null
            pendingPercent != NO_PENDING
        }
        if (shouldRestart) ensureDrainRunning()
    }

    private companion object {
        const val NO_PENDING = -1
    }
}
