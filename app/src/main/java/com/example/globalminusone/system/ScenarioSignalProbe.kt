package com.example.globalminusone.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.policy.ScenarioRuntimeSignals
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.system.media.AndroidMediaVolumeBackend
import com.example.globalminusone.system.media.BrightnessMode
import com.example.globalminusone.system.media.PublicBrightnessScaleGuard
import com.example.globalminusone.system.media.SharedBrightnessScaleGuard
import com.example.globalminusone.system.media.brightnessMode
import com.example.globalminusone.system.media.computeMediaVolumeIndex
import com.example.globalminusone.system.media.computeMediaVolumePercent
import com.example.globalminusone.system.media.isVolumeReadbackAcceptable
import com.example.globalminusone.system.media.publicBrightnessValue
import java.util.Calendar

internal data class ScenarioProbeMask(
    val needCharging: Boolean = false,
    val needBluetoothAudio: Boolean = false
)

internal fun computeScenarioProbeMask(
    rules: List<ScenarioModeItem>,
    foregroundPackage: String = ""
): ScenarioProbeMask {
    val fg = foregroundPackage.trim()
    var needCharging = false
    var needBt = false
    rules.asSequence()
        .filter { it.enabled }
        .filter {
            val rulePkg = it.packageName.trim()
            rulePkg.isEmpty() || rulePkg == "*" || (fg.isNotEmpty() && rulePkg == fg)
        }
        .forEach {
            if (it.systemCondition == ScenarioSystemCondition.CHARGING) needCharging = true
            if (it.systemCondition == ScenarioSystemCondition.BLUETOOTH_AUDIO) needBt = true
        }
    return ScenarioProbeMask(needCharging = needCharging, needBluetoothAudio = needBt)
}

/** Zero-extra-permission reader & stateless scenario volume/brightness helper (avoids heavy SystemController). */
internal object ScenarioSignalProbe {
    internal var brightnessScaleGuard: PublicBrightnessScaleGuard = SharedBrightnessScaleGuard.instance
    fun readSignals(
        context: Context,
        foregroundPackage: String = "",
        rules: List<ScenarioModeItem>? = null,
        probeCharging: (Context) -> Boolean = ::isCharging,
        probeBluetoothAudio: (Context) -> Boolean = ::isBluetoothAudioConnected,
        probeLandscape: (Context) -> Boolean = ::isLandscape
    ): ScenarioRuntimeSignals {
        val app = context.applicationContext
        val mask = rules?.let { computeScenarioProbeMask(it, foregroundPackage) }
            ?: ScenarioProbeMask(needCharging = true, needBluetoothAudio = true)
        return ScenarioRuntimeSignals(
            foregroundPackage = foregroundPackage,
            isCharging = if (mask.needCharging) probeCharging(app) else false,
            isBluetoothAudioConnected = if (mask.needBluetoothAudio) probeBluetoothAudio(app) else false,
            isLandscape = probeLandscape(app),
            hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        )
    }

    private fun isLandscape(context: Context): Boolean = runCatching {
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }.getOrDefault(false)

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

    fun getMediaVolumePercent(context: Context): Int? = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching null
        val backend = AndroidMediaVolumeBackend(am)
        val (minVol, maxVol) = backend.readBoundsOrNull() ?: return@runCatching null
        if (maxVol <= minVol) return@runCatching null
        val current = backend.readCurrentIndexOrNull() ?: return@runCatching null
        computeMediaVolumePercent(current, minVol, maxVol)
    }.getOrNull()

    fun setMediaVolumePercent(context: Context, percent: Int): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        val backend = AndroidMediaVolumeBackend(am)
        if (backend.isVolumeFixed()) return@runCatching false
        val (minVol, maxVol) = backend.readBoundsOrNull() ?: return@runCatching false
        val before = backend.readCurrentIndexOrNull() ?: return@runCatching false
        val target = computeMediaVolumeIndex(percent, minVol, maxVol)
        if (before == target) return@runCatching true
        if (!backend.setStreamVolume(target)) return@runCatching false
        val after = backend.readCurrentIndexOrNull() ?: return@runCatching false
        isVolumeReadbackAcceptable(before, target, after, minVol, maxVol)
    }.getOrDefault(false)

    fun getBrightnessPercent(context: Context): Int? = readBrightnessRawAndMode(context).first

    fun setBrightnessPercent(context: Context, percent: Int): Boolean = runCatching {
        if (!Settings.System.canWrite(context)) return@runCatching false
        val (currentPercent, mode) = readBrightnessRawAndMode(context)
        if (currentPercent == null || mode != BrightnessMode.MANUAL) return@runCatching false
        val targetRaw = publicBrightnessValue(percent)
        val written = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, targetRaw)
        val readback = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        if (readback >= 0) brightnessScaleGuard.observeRaw(readback)
        written && readback == targetRaw
    }.getOrDefault(false)

    private fun readBrightnessRawAndMode(context: Context): Pair<Int?, BrightnessMode> {
        val raw = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull()
        brightnessScaleGuard.observeRaw(raw)
        val mode = brightnessMode(runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
        }.getOrNull())
        val minBound = runCatching {
            val id = context.resources.getIdentifier("config_screenBrightnessSettingMinimum", "integer", "android")
            if (id == 0) null else context.resources.getInteger(id)
        }.getOrNull()
        val maxBound = runCatching {
            val id = context.resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
            if (id == 0) null else context.resources.getInteger(id)
        }.getOrNull()
        return brightnessScaleGuard.percent(raw, minBound, maxBound) to mode
    }
}
