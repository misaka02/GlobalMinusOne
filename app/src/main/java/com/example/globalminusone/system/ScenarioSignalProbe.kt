package com.example.globalminusone.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import com.example.globalminusone.data.policy.ScenarioRuntimeSignals
import java.util.Calendar

/** Zero-extra-permission reader for scenario system conditions (charging, BT audio, landscape, night). */
internal object ScenarioSignalProbe {
    fun readSignals(context: Context, foregroundPackage: String = ""): ScenarioRuntimeSignals {
        val app = context.applicationContext
        return ScenarioRuntimeSignals(
            foregroundPackage = foregroundPackage,
            isCharging = isCharging(app),
            isBluetoothAudioConnected = isBluetoothAudioConnected(app),
            isLandscape = app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
            hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        )
    }

    private fun isCharging(context: Context): Boolean = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }.getOrDefault(false)

    internal fun isBluetoothAudioOutputType(type: Int, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (sdkInt >= Build.VERSION_CODES.S &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER))

    private fun isBluetoothAudioConnected(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev -> isBluetoothAudioOutputType(dev.type) }
    }.getOrDefault(false)
}
