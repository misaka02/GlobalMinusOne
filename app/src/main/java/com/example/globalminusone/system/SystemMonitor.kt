package com.example.globalminusone.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import androidx.compose.runtime.Immutable
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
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

private const val MAX_REASONABLE_BATTERY_VOLTAGE_MV = 20_000
private const val MIN_REASONABLE_TEMP_TENTHS_C = -500
private const val MAX_REASONABLE_TEMP_TENTHS_C = 1_500
private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
private const val MIN_TRAFFIC_ELAPSED_MS = 200L
private const val MAX_TRAFFIC_ELAPSED_MS = 60_000L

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
    val safePeak = if (observedPeakAbsRaw > 0L) observedPeakAbsRaw else absRaw
    val useMicroAmp = when (mode) {
        BatteryCurrentUnitMode.MICRO_AMP -> true
        BatteryCurrentUnitMode.MILLI_AMP -> false
        BatteryCurrentUnitMode.AUTO -> shouldTreatRawCurrentAsMicroAmp(absRaw, voltageMv, safePeak)
    }
    val absMaLong = if (useMicroAmp) absRaw / 1_000L else absRaw
    if (absMaLong <= 0L) return 0
    val absMa = absMaLong.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return if (isCharging) absMa else -absMa
}

private fun shouldTreatRawCurrentAsMicroAmp(absRaw: Long, voltageMv: Int, observedPeakAbsRaw: Long): Boolean {
    if (maxOf(absRaw, observedPeakAbsRaw) >= 25_000L) return true
    if (voltageMv in 1..MAX_REASONABLE_BATTERY_VOLTAGE_MV) {
        val impliedWattsIfMa = (absRaw.toDouble() * voltageMv.toDouble()) / 1_000_000.0
        if (impliedWattsIfMa > 240.0) return true
    }
    return false
}

internal fun computeBatteryPowerWatts(currentMa: Int, voltageMv: Int): Float {
    if (currentMa == 0 || voltageMv !in 1..MAX_REASONABLE_BATTERY_VOLTAGE_MV) return 0f
    // Cast to Long before abs() so Int.MIN_VALUE never overflows to a negative number.
    val absMa = abs(currentMa.toLong()).toDouble()
    val watts = (absMa * voltageMv.toDouble()) / 1_000_000.0
    val result = watts.toFloat()
    return if (result.isFinite() && result >= 0f) result else 0f
}

internal fun computeSpeedBytesPerSec(deltaBytes: Long, elapsedMs: Long): Long {
    if (deltaBytes <= 0L || elapsedMs <= 0L) return 0L
    val whole = deltaBytes / elapsedMs
    val rem = deltaBytes % elapsedMs
    val maxWhole = Long.MAX_VALUE / 1_000L
    if (whole >= maxWhole) return Long.MAX_VALUE
    val extra = (rem * 1_000L) / elapsedMs
    val scaledWhole = whole * 1_000L
    return if (Long.MAX_VALUE - scaledWhole < extra) Long.MAX_VALUE else scaledWhole + extra
}

internal fun computeStorageUsageGbAndPercent(totalBytes: Long, availBytes: Long): Triple<Float, Float, Int> {
    if (totalBytes <= 0L) return Triple(0f, 0f, 0)
    val clampedAvail = availBytes.coerceIn(0L, totalBytes)
    val usedBytes = totalBytes - clampedAvail
    val totalGb = ((totalBytes.toDouble() / BYTES_PER_GIB * 10.0).roundToInt() / 10.0).toFloat()
    val usedGb = ((usedBytes.toDouble() / BYTES_PER_GIB * 10.0).roundToInt() / 10.0).toFloat()
    val pct = ((usedBytes.toDouble() / totalBytes.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
    val safeTotal = if (totalGb.isFinite() && totalGb >= 0f) totalGb else 0f
    val safeUsed = if (usedGb.isFinite() && usedGb >= 0f) usedGb else 0f
    return Triple(safeUsed, safeTotal, pct)
}

internal data class BatteryStickySnapshot(
    val level: Int,
    val charging: Boolean,
    val tempC: Float,
    val voltageMv: Int
)

internal fun parseBatterySnapshot(
    rawLevel: Int,
    rawScale: Int,
    rawStatus: Int,
    rawTempTenths: Int,
    rawVoltageMv: Int
): BatteryStickySnapshot {
    val levelPct = if (rawLevel >= 0 && rawScale > 0) {
        ((rawLevel.toDouble() / rawScale.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
    } else {
        0
    }
    val charging = rawStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
        rawStatus == BatteryManager.BATTERY_STATUS_FULL
    val tempC = if (rawTempTenths in MIN_REASONABLE_TEMP_TENTHS_C..MAX_REASONABLE_TEMP_TENTHS_C) {
        rawTempTenths / 10.0f
    } else {
        0f
    }
    val voltageMv = if (rawVoltageMv in 1..MAX_REASONABLE_BATTERY_VOLTAGE_MV) rawVoltageMv else 0
    return BatteryStickySnapshot(levelPct, charging, tempC, voltageMv)
}

internal data class NetworkRateSample(
    val rxRate: Long,
    val txRate: Long,
    val totalRx: Long,
    val totalTx: Long
)

internal class NetworkRateCalculator {
    private var prevAtMs = -1L
    private var prevRxBytes = -1L
    private var prevTxBytes = -1L

    @Synchronized
    fun sample(nowMs: Long, totalRx: Long, totalTx: Long): NetworkRateSample {
        if (totalRx < 0L || totalTx < 0L) {
            return NetworkRateSample(0L, 0L, -1L, -1L)
        }
        val elapsed = nowMs - prevAtMs
        val validWindow = prevAtMs >= 0L &&
            elapsed in MIN_TRAFFIC_ELAPSED_MS..MAX_TRAFFIC_ELAPSED_MS &&
            totalRx >= prevRxBytes &&
            totalTx >= prevTxBytes
        val rxRate = if (validWindow) computeSpeedBytesPerSec(totalRx - prevRxBytes, elapsed) else 0L
        val txRate = if (validWindow) computeSpeedBytesPerSec(totalTx - prevTxBytes, elapsed) else 0L
        prevAtMs = nowMs
        prevRxBytes = totalRx
        prevTxBytes = totalTx
        return NetworkRateSample(rxRate, txRate, totalRx, totalTx)
    }

    @Synchronized
    fun reset() {
        prevAtMs = -1L
        prevRxBytes = -1L
        prevTxBytes = -1L
    }
}

object SystemMonitor {

    private const val SAMPLE_INTERVAL_MS = 3_000L
    private const val ROM_CACHE_TTL_MS = 30_000L

    private val samplingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var sharedStatus: StateFlow<HardwareStatus>? = null
    @Volatile private var cachedRomAtMs = -1L
    @Volatile private var cachedRomStats = Triple(0f, 0f, 0)
    private val networkRateCalculator = NetworkRateCalculator()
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
                val appContext = context.applicationContext ?: context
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
        val rawCurrent = runCatchingCancellable {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        }.getOrElse { failure ->
            SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "MONITOR_BAT_CURRENT_FAIL", "读取电池电流失败", failure)
            0
        }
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

    private fun readRamStats(context: Context): Triple<Float, Float, Int> = runCatchingCancellable {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatchingCancellable Triple(0f, 0f, 0)
        val memInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        computeStorageUsageGbAndPercent(memInfo.totalMem, memInfo.availMem)
    }.getOrElse { failure ->
        SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "MONITOR_RAM_FAIL", "读取内存状态失败", failure)
        Triple(0f, 0f, 0)
    }

    private fun readCachedRomStats(): Triple<Float, Float, Int> {
        val nowMs = monotonicSystemNowMs()
        if (cachedRomAtMs >= 0L && nowMs - cachedRomAtMs in 0L until ROM_CACHE_TTL_MS) return cachedRomStats
        return runCatchingCancellable {
            val statFs = StatFs(Environment.getDataDirectory().path)
            computeStorageUsageGbAndPercent(statFs.totalBytes, statFs.availableBytes).also {
                cachedRomStats = it
                cachedRomAtMs = nowMs
            }
        }.getOrElse { failure ->
            SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "MONITOR_ROM_FAIL", "读取存储空间状态失败", failure)
            Triple(0f, 0f, 0)
        }
    }

    private fun readBatterySticky(context: Context): BatteryStickySnapshot = runCatchingCancellable {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return@runCatchingCancellable BatteryStickySnapshot(0, false, 0f, 0)
        parseBatterySnapshot(
            rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            rawScale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            rawStatus = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
            rawTempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0),
            rawVoltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        )
    }.getOrElse { failure ->
        SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "MONITOR_BATTERY_FAIL", "读取电池广播状态失败", failure)
        BatteryStickySnapshot(0, false, 0f, 0)
    }

    private fun sampleNetworkRates(): NetworkRateSample = runCatchingCancellable {
        networkRateCalculator.sample(
            nowMs = monotonicSystemNowMs(),
            totalRx = TrafficStats.getTotalRxBytes(),
            totalTx = TrafficStats.getTotalTxBytes()
        )
    }.getOrElse { failure ->
        SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "MONITOR_TRAFFIC_FAIL", "读取流量统计失败", failure)
        NetworkRateSample(0L, 0L, -1L, -1L)
    }
}
