package com.example.globalminusone.service.overlay

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.example.globalminusone.data.GlobalMinusOneState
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
 * Observes system broadcasts and 07:00/22:00 day-night boundaries only when enabled
 * conditional scenario rules actually require them, avoiding unnecessary probes when idle.
 */
internal class ScenarioConditionMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onConditionChanged: () -> Unit
) {
    private var activeConditions = WatchedScenarioConditions()
    private var watchedActions: Set<String> = emptySet()
    private var receiverRegistered = false
    private var nightBoundaryJob: Job? = null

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

    fun syncRules(state: GlobalMinusOneState) {
        val enabledConditions = state.advancedConfig.scenarioModes
            .asSequence()
            .filter { it.enabled }
            .map { it.systemCondition }
            .toSet()
        val next = WatchedScenarioConditions(
            charging = ScenarioSystemCondition.CHARGING in enabledConditions,
            bluetooth = ScenarioSystemCondition.BLUETOOTH_AUDIO in enabledConditions,
            night = ScenarioSystemCondition.NIGHT in enabledConditions
        )
        if (next == activeConditions && (!next.hasBroadcasts || receiverRegistered)) return
        unregisterReceiverIfNeeded()
        val registeredOk = !next.hasBroadcasts || registerReceiverFor(next)
        activeConditions = if (registeredOk) next else next.copy(charging = false, bluetooth = false, night = false)
        nightBoundaryJob?.cancel()
        nightBoundaryJob = if (next.night) launchNightBoundaryWatcher() else null
    }

    fun destroy() {
        activeConditions = WatchedScenarioConditions()
        watchedActions = emptySet()
        nightBoundaryJob?.cancel()
        nightBoundaryJob = null
        unregisterReceiverIfNeeded()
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
        }.getOrDefault(false)
        return receiverRegistered
    }

    private fun unregisterReceiverIfNeeded() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { context.unregisterReceiver(receiver) }
    }

    private fun launchNightBoundaryWatcher(): Job = scope.launch {
        while (isActive) {
            delay(millisUntilNextNightBoundary().coerceAtLeast(MIN_BOUNDARY_DELAY_MS))
            if (!isActive) break
            onConditionChanged()
        }
    }

    companion object {
        private const val MIN_BOUNDARY_DELAY_MS = 1_000L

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
            val sevenAm = nextTargetMillis(cal, 7)
            val tenPm = nextTargetMillis(cal, 22)
            return (minOf(sevenAm, tenPm) - nowMs).coerceAtLeast(MIN_BOUNDARY_DELAY_MS)
        }

        private fun nextTargetMillis(base: Calendar, hourOfDay: Int): Long {
            val target = (base.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, hourOfDay)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= base.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
            }
            return target.timeInMillis
        }
    }
}
