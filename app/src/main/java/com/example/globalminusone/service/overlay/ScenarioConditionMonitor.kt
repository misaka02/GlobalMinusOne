package com.example.globalminusone.service.overlay

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.ScenarioRuntimeSignals
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.hasActiveConditionalScenarioRules
import com.example.globalminusone.system.ScenarioSignalProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

private data class WatchedScenarioConditions(
    val charging: Boolean = false,
    val bluetooth: Boolean = false,
    val night: Boolean = false
) {
    val hasBroadcasts: Boolean get() = charging || bluetooth || night
}

/**
 * Observes system broadcasts, AudioManager output-device changes for classic + BLE audio,
 * and 07:00/22:00 day-night boundaries only when active rules require them, retrying failed
 * registrations with bounded backoff.
 */
internal class ScenarioConditionMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onConditionChanged: () -> Unit
) {
    private var activeConditions = WatchedScenarioConditions()
    private var lastRequestedConditions = WatchedScenarioConditions()
    private var watchedActions: Set<String> = emptySet()
    private var receiverRegistered = false
    private var audioCallbackRegistered = false
    private var nightBoundaryJob: Job? = null
    private var retryJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action in setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_SCREEN_ON) &&
                activeConditions.night
            ) {
                nightBoundaryJob?.cancel()
                nightBoundaryJob = launchNightBoundaryWatcher()
            }
            if (action in watchedActions) onConditionChanged()
        }
    }

    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (addedDevices?.any { ScenarioSignalProbe.isBluetoothAudioOutputType(it.type) } == true) {
                onConditionChanged()
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (removedDevices?.any { ScenarioSignalProbe.isBluetoothAudioOutputType(it.type) } == true) {
                onConditionChanged()
            }
        }
    }

    fun syncRules(state: GlobalMinusOneState) = syncScenarioModes(state.advancedConfig.scenarioModes)

    fun syncScenarioModes(modes: List<ScenarioModeItem>) {
        val enabledConditions = modes
            .asSequence()
            .filter { it.enabled }
            .map { it.systemCondition }
            .toSet()
        val next = WatchedScenarioConditions(
            charging = ScenarioSystemCondition.CHARGING in enabledConditions,
            bluetooth = ScenarioSystemCondition.BLUETOOTH_AUDIO in enabledConditions,
            night = ScenarioSystemCondition.NIGHT in enabledConditions
        )
        lastRequestedConditions = next
        val healthy = next == activeConditions &&
            (!next.hasBroadcasts || receiverRegistered) &&
            (!next.bluetooth || audioCallbackRegistered)
        if (healthy) return
        applyConditions(next, retryAttempt = 0)
    }

    private fun applyConditions(next: WatchedScenarioConditions, retryAttempt: Int) {
        unregisterCallbacks()
        retryJob?.cancel()
        retryJob = null
        val receiverOk = !next.hasBroadcasts || registerReceiverFor(next)
        val audioOk = !next.bluetooth || registerAudioCallback()
        activeConditions = if (receiverOk && audioOk) next else WatchedScenarioConditions()
        nightBoundaryJob?.cancel()
        nightBoundaryJob = if (next.night) launchNightBoundaryWatcher() else null
        if (!receiverOk || !audioOk) {
            scheduleRetry(next, retryAttempt)
        }
    }

    private fun scheduleRetry(target: WatchedScenarioConditions, attempt: Int) {
        val delayMs = computeRetryDelayMs(attempt) ?: return
        retryJob = scope.launch {
            delay(delayMs)
            val healthy = target == activeConditions &&
                (!target.hasBroadcasts || receiverRegistered) &&
                (!target.bluetooth || audioCallbackRegistered)
            if (isActive && lastRequestedConditions == target && !healthy) {
                applyConditions(target, attempt + 1)
            }
        }
    }

    fun destroy() {
        activeConditions = WatchedScenarioConditions()
        lastRequestedConditions = WatchedScenarioConditions()
        watchedActions = emptySet()
        retryJob?.cancel()
        retryJob = null
        nightBoundaryJob?.cancel()
        nightBoundaryJob = null
        unregisterCallbacks()
    }

    private fun registerReceiverFor(conditions: WatchedScenarioConditions): Boolean {
        val actions = LinkedHashSet<String>()
        if (conditions.charging) {
            actions += Intent.ACTION_POWER_CONNECTED
            actions += Intent.ACTION_POWER_DISCONNECTED
        }
        if (conditions.bluetooth) {
            actions += BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED
            actions += BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED
            actions += BluetoothAdapter.ACTION_STATE_CHANGED
            actions += AudioManager.ACTION_AUDIO_BECOMING_NOISY
        }
        if (conditions.night) {
            actions += Intent.ACTION_TIME_CHANGED
            actions += Intent.ACTION_TIMEZONE_CHANGED
            actions += Intent.ACTION_SCREEN_ON
        }
        watchedActions = actions
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        // Bluetooth state broadcasts originate from the privileged Bluetooth APEX UID on Android 13+.
        val flags = if (conditions.bluetooth) ContextCompat.RECEIVER_EXPORTED else ContextCompat.RECEIVER_NOT_EXPORTED
        receiverRegistered = runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, flags)
            true
        }.onFailure { err ->
            if (err is Error) throw err
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.SCENARIO,
                "SCENARIO_RECEIVER_REG_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }.getOrDefault(false)
        return receiverRegistered
    }

    private fun registerAudioCallback(): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        audioCallbackRegistered = runCatching {
            am.registerAudioDeviceCallback(audioCallback, Handler(Looper.getMainLooper()))
            true
        }.onFailure { err ->
            if (err is Error) throw err
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.SCENARIO,
                "SCENARIO_AUDIO_CB_REG_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }.getOrDefault(false)
        return audioCallbackRegistered
    }

    private fun unregisterCallbacks() {
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { context.unregisterReceiver(receiver) }
        }
        if (audioCallbackRegistered) {
            audioCallbackRegistered = false
            (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                ?.let { am -> runCatching { am.unregisterAudioDeviceCallback(audioCallback) } }
        }
    }

    private fun launchNightBoundaryWatcher(): Job = scope.launch {
        while (isActive) {
            delay(millisUntilNextNightBoundary().coerceAtLeast(MIN_BOUNDARY_DELAY_MS))
            if (!isActive) break
            onConditionChanged()
        }
    }

    companion object {
        private const val TAG = "ScenarioConditionMon"
        private const val MIN_BOUNDARY_DELAY_MS = 1_000L
        private val RETRY_DELAYS_MS = longArrayOf(2_000L, 6_000L, 15_000L)

        internal fun computeRetryDelayMs(attempt: Int): Long? =
            RETRY_DELAYS_MS.getOrNull(attempt)

        fun readSignalsIfNeeded(
            context: Context,
            state: GlobalMinusOneState,
            foregroundPackage: String,
            isLandscape: Boolean = false
        ): ScenarioRuntimeSignals = if (hasActiveConditionalScenarioRules(state)) {
            ScenarioSignalProbe.readSignals(context, foregroundPackage)
        } else {
            ScenarioRuntimeSignals(foregroundPackage = foregroundPackage, isLandscape = isLandscape)
        }

        internal fun millisUntilNextNightBoundary(nowMs: Long = System.currentTimeMillis()): Long {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            val nextTargetMs = listOf(7, 22).minOf { hour ->
                (cal.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (timeInMillis <= nowMs) add(Calendar.DAY_OF_YEAR, 1)
                }.timeInMillis
            }
            return (nextTargetMs - nowMs).coerceAtLeast(MIN_BOUNDARY_DELAY_MS)
        }
    }
}
