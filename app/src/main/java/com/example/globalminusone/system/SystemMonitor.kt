package com.example.globalminusone.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.BatteryCurrentUnitMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class HardwareStatus(
    val ramUsedGb: Float,
    val ramTotalGb: Float,
    val ramPercent: Int,
    val romUsedGb: Float,
    val romTotalGb: Float,
    val romPercent: Int,
    val batteryLevel: Int,
    val isCharging: Boolean,
    val batteryTempCelsius: Float,
    val batteryVoltageMv: Int,
    val batteryCurrentMa: Int = 0,
    val batteryPowerWatts: Float = 0f,
    val rxBytesPerSec: Long = 0L,
    val txBytesPerSec: Long = 0L,
    val totalRxBytes: Long = -1L,
    val totalTxBytes: Long = -1L,
    val rawBatteryCurrent: Int = 0
) {
    companion object {
        val Empty = HardwareStatus(0f, 0f, 0, 0f, 0f, 0, 0, false, 0f, 0)
    }
}

/** Normalizes Android `BATTERY_PROPERTY_CURRENT_NOW` (adaptive μA vs mA or explicit manual unit). */
internal fun normalizeBatteryCurrentMa(
    rawCurrent: Int,
    isCharging: Boolean,
    voltageMv: Int = 4_000,
    mode: BatteryCurrentUnitMode = BatteryCurrentUnitMode.AUTO,
    observedPeakAbsRaw: Long = abs(rawCurrent.toLong())
): Int {
    if (rawCurrent == 0 || rawCurrent == Int.MIN_VALUE) return 0
    val absRaw = abs(rawCurrent.toLong())
    val useMicroAmp = when (mode) {
        BatteryCurrentUnitMode.MICRO_AMP -> true
        BatteryCurrentUnitMode.MILLI_AMP -> false
        BatteryCurrentUnitMode.AUTO -> shouldTreatRawCurrentAsMicroAmp(absRaw, voltageMv, observedPeakAbsRaw)
    }
    val absMa = if (useMicroAmp) (absRaw / 1_000L).toInt() else absRaw.toInt()
    if (absMa == 0) return 0
    return if (isCharging) absMa else -absMa
}

private fun shouldTreatRawCurrentAsMicroAmp(absRaw: Long, voltageMv: Int, observedPeakAbsRaw: Long): Boolean {
    if (maxOf(absRaw, observedPeakAbsRaw) >= 25_000L) return true
    if (voltageMv > 0) {
        val impliedWattsIfMa = (absRaw.toDouble() * voltageMv.toDouble()) / 1_000_000.0
        if (impliedWattsIfMa > 240.0) return true
    }
    return false
}

internal fun computeBatteryPowerWatts(currentMa: Int, voltageMv: Int): Float {
    if (currentMa == 0 || voltageMv <= 0) return 0f
    return (abs(currentMa).toFloat() * voltageMv.toFloat()) / 1_000_000f
}

internal fun computeSpeedBytesPerSec(deltaBytes: Long, elapsedMs: Long): Long {
    if (deltaBytes <= 0L || elapsedMs <= 0L) return 0L
    return (deltaBytes * 1_000L) / elapsedMs
}

object SystemMonitor {

    private const val SAMPLE_INTERVAL_MS = 3_000L
    private const val ROM_CACHE_TTL_MS = 30_000L

    private val samplingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var sharedStatus: StateFlow<HardwareStatus>? = null
    @Volatile private var cachedRomAtMs = -1L
    @Volatile private var cachedRomStats = Triple(0f, 0f, 0)
    @Volatile private var prevTrafficAtMs = -1L
    @Volatile private var prevRxBytes = -1L
    @Volatile private var prevTxBytes = -1L
    @Volatile private var batteryUnitMode: BatteryCurrentUnitMode = BatteryCurrentUnitMode.AUTO
    @Volatile private var observedPeakAbsRawCurrent: Long = 0L

    fun setBatteryCurrentUnitMode(mode: BatteryCurrentUnitMode) {
        batteryUnitMode = mode
    }

    internal fun observedPeakRawCurrent(): Long = observedPeakAbsRawCurrent

    /** One IO sampler for all visible cards; no system reads while there are no collectors. */
    fun observe(context: Context): StateFlow<HardwareStatus> {
        return sharedStatus ?: synchronized(this) {
            sharedStatus ?: run {
                val appContext = context.applicationContext
                flow {
                    while (currentCoroutineContext().isActive) {
                        emit(snapshot(appContext))
                        delay(SAMPLE_INTERVAL_MS)
                    }
                }.stateIn(
                    scope = samplingScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
                    initialValue = HardwareStatus.Empty
                ).also { sharedStatus = it }
            }
        }
    }

    fun snapshot(context: Context): HardwareStatus {
        val (ramUsedGb, ramTotalGb, ramPercent) = readRamStats(context)
        val (romUsedGb, romTotalGb, romPercent) = readCachedRomStats()
        val bat = readBatterySticky(context)
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawCurrent = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0 }.getOrDefault(0)
        if (rawCurrent != 0 && rawCurrent != Int.MIN_VALUE) {
            val absRaw = abs(rawCurrent.toLong())
            if (absRaw > observedPeakAbsRawCurrent) observedPeakAbsRawCurrent = absRaw
        }
        val currentMa = normalizeBatteryCurrentMa(
            rawCurrent = rawCurrent,
            isCharging = bat.charging,
            voltageMv = bat.voltageMv,
            mode = batteryUnitMode,
            observedPeakAbsRaw = observedPeakAbsRawCurrent
        )
        val powerWatts = computeBatteryPowerWatts(currentMa, bat.voltageMv)
        val net = sampleNetworkRates()

        return HardwareStatus(
            ramUsedGb = ramUsedGb,
            ramTotalGb = ramTotalGb,
            ramPercent = ramPercent,
            romUsedGb = romUsedGb,
            romTotalGb = romTotalGb,
            romPercent = romPercent,
            batteryLevel = bat.level,
            isCharging = bat.charging,
            batteryTempCelsius = bat.tempC,
            batteryVoltageMv = bat.voltageMv,
            batteryCurrentMa = currentMa,
            batteryPowerWatts = powerWatts,
            rxBytesPerSec = net.rxRate,
            txBytesPerSec = net.txRate,
            totalRxBytes = net.totalRx,
            totalTxBytes = net.totalTx,
            rawBatteryCurrent = rawCurrent
        )
    }

    private fun readRamStats(context: Context): Triple<Float, Float, Int> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return Triple(0f, 0f, 0)
            val memInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val totalBytes = memInfo.totalMem
            val usedBytes = (totalBytes - memInfo.availMem).coerceAtLeast(0L)
            val bytesInGb = 1024.0 * 1024.0 * 1024.0
            val totalGb = ((totalBytes.toDouble() / bytesInGb * 10.0).roundToInt() / 10.0).toFloat()
            val usedGb = ((usedBytes.toDouble() / bytesInGb * 10.0).roundToInt() / 10.0).toFloat()
            val pct = if (totalBytes > 0L) ((usedBytes.toDouble() / totalBytes.toDouble()) * 100.0).roundToInt().coerceIn(0, 100) else 0
            Triple(usedGb, totalGb, pct)
        } catch (_: Exception) {
            Triple(0f, 0f, 0)
        }
    }

    private fun readCachedRomStats(): Triple<Float, Float, Int> {
        val nowMs = SystemClock.elapsedRealtime()
        if (cachedRomAtMs >= 0L && nowMs - cachedRomAtMs < ROM_CACHE_TTL_MS) return cachedRomStats
        return try {
            val statFs = StatFs(Environment.getDataDirectory().path)
            val totalRom = statFs.totalBytes
            val usedRom = (totalRom - statFs.availableBytes).coerceAtLeast(0L)
            val bytesInGb = 1024.0 * 1024.0 * 1024.0
            val nextTotal = ((totalRom.toDouble() / bytesInGb * 10.0).roundToInt() / 10.0).toFloat()
            val nextUsed = ((usedRom.toDouble() / bytesInGb * 10.0).roundToInt() / 10.0).toFloat()
            val nextPct = if (totalRom > 0L) ((usedRom.toDouble() / totalRom.toDouble()) * 100.0).roundToInt().coerceIn(0, 100) else 0
            Triple(nextUsed, nextTotal, nextPct).also {
                cachedRomStats = it
                cachedRomAtMs = nowMs
            }
        } catch (_: Exception) {
            Triple(0f, 0f, 0)
        }
    }

    private data class BatterySticky(val level: Int, val charging: Boolean, val tempC: Float, val voltageMv: Int)

    private fun readBatterySticky(context: Context): BatterySticky {
        var levelPct = 0
        var charging = false
        var tempC = 0f
        var voltageMv = 0
        try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                levelPct = if (lvl >= 0 && scale > 0) ((lvl.toFloat() / scale.toFloat()) * 100f).roundToInt().coerceIn(0, 100) else 0
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0f
                voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            }
        } catch (_: Exception) {}
        return BatterySticky(levelPct, charging, tempC, voltageMv)
    }

    private data class NetworkSample(val rxRate: Long, val txRate: Long, val totalRx: Long, val totalTx: Long)

    @Synchronized
    private fun sampleNetworkRates(): NetworkSample {
        val nowMs = SystemClock.elapsedRealtime()
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx < 0L || tx < 0L) return NetworkSample(0L, 0L, -1L, -1L)
        val elapsed = nowMs - prevTrafficAtMs
        val (rxRate, txRate) = if (prevTrafficAtMs >= 0L && elapsed in 200L..60_000L && rx >= prevRxBytes && tx >= prevTxBytes) {
            computeSpeedBytesPerSec(rx - prevRxBytes, elapsed) to computeSpeedBytesPerSec(tx - prevTxBytes, elapsed)
        } else {
            0L to 0L
        }
        prevTrafficAtMs = nowMs
        prevRxBytes = rx
        prevTxBytes = tx
        return NetworkSample(rxRate, txRate, rx, tx)
    }
}
