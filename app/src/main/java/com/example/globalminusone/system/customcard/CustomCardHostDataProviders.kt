package com.example.globalminusone.system.customcard

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ActivityStatisticsStore
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.media.publicBrightnessPercent
import com.example.globalminusone.system.startActivitySafely
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object CustomCardHostDataProviders {
    fun readSystemExtras(context: Context): Map<String, String> {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val stats = runCatchingCancellable { ActivityStatisticsStore.get(context).refreshIfStale() }.getOrNull()
        val uptimeMin = (SystemClock.elapsedRealtime() / 60_000L).coerceAtLeast(0L)
        val hours = uptimeMin / 60L
        val mins = uptimeMin % 60L
        return linkedMapOf(
            "mediaVolume" to readStreamPercent(audio, AudioManager.STREAM_MUSIC).toString(),
            "ringVolume" to readStreamPercent(audio, AudioManager.STREAM_RING).toString(),
            "ringerMode" to readRingerLabel(audio),
            "brightness" to (readBrightnessPercent(context)?.toString() ?: ""),
            "isMusicActive" to (audio?.isMusicActive == true).toString(),
            "networkType" to readNetworkTypeLabel(context),
            "uptimeMinutes" to uptimeMin.toString(),
            "uptimeText" to "${hours}h ${mins}m",
            "notificationsToday" to (stats?.notifications ?: 0).toString(),
            "unlocksToday" to (stats?.unlocks ?: 0).toString(),
            "deviceModel" to Build.MODEL.orEmpty()
        )
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        val clean = packageName.trim()
        if (clean.isEmpty()) return ""
        return runCatchingCancellable {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(clean, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(clean)
    }

    fun readStashItemsJson(context: Context, limit: Int): JsonArray {
        TransferStashStore.ensureLoaded(context)
        val items = TransferStashStore.items.value.take(limit.coerceIn(1, 30))
        return buildJsonArray {
            items.forEach { entry ->
                add(
                    buildJsonObject {
                        put("id", entry.id)
                        put("kind", entry.kind.name)
                        put("title", entry.title)
                        put("text", if (entry.kind == TransferStashKind.TEXT) entry.textPayload else entry.uriString)
                        put("pinned", entry.pinned)
                        put("createdAtMs", entry.createdAtMs)
                    }
                )
            }
        }
    }

    suspend fun listInstalledAppsJson(context: Context, query: String, limit: Int): JsonArray {
        val apps = AppAndIntentLauncher.getInstalledApps(context)
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) apps else apps.filter {
            it.label.lowercase(Locale.ROOT).contains(q) || it.packageName.lowercase(Locale.ROOT).contains(q)
        }
        return buildJsonArray {
            filtered.take(limit.coerceIn(1, 200)).forEach { app ->
                add(
                    buildJsonObject {
                        put("packageName", app.packageName)
                        put("label", app.label)
                    }
                )
            }
        }
    }

    fun launchInstalledApp(context: Context, packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return false
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return startActivitySafely(context, launchIntent)
    }

    suspend fun readTodayUsageJson(context: Context, limit: Int): JsonObject {
        val snapshot = com.example.globalminusone.system.UsageTodayStatsProvider.readTodayUsageSummary(context)
        if (!snapshot.granted) {
            return buildJsonObject {
                put("granted", false)
                put("queryFailed", false)
                put("totalMinutes", 0)
                put("topApps", JsonArray(emptyList()))
            }
        }
        val topArr = buildJsonArray {
            snapshot.topApps.take(limit.coerceIn(1, 30)).forEach { entry ->
                add(
                    buildJsonObject {
                        put("packageName", entry.packageName)
                        put("label", resolveAppLabel(context, entry.packageName))
                        put("minutes", (entry.foregroundMillis / 60_000L).toInt())
                    }
                )
            }
        }
        return buildJsonObject {
            put("granted", true)
            put("queryFailed", snapshot.queryFailed)
            if (snapshot.queryFailed) {
                put("error", snapshot.errorMessage ?: "使用统计查询失败")
            }
            put("totalMinutes", snapshot.totalMinutes)
            put("topApps", topArr)
        }
    }

    fun readMediaStatusJson(context: Context): JsonObject {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return buildJsonObject {
            put("isPlaying", audio?.isMusicActive == true)
            put("volumePercent", readStreamPercent(audio, AudioManager.STREAM_MUSIC))
            put("ringerMode", readRingerLabel(audio))
        }
    }

    fun dispatchMediaCommand(context: Context, command: String): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return when (command.trim().lowercase(Locale.ROOT)) {
            "play_pause", "toggle" -> sendKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> sendKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT)
            "prev", "previous" -> sendKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "volume_up" -> adjustMusicVolume(audio, 8)
            "volume_down" -> adjustMusicVolume(audio, -8)
            else -> false
        }
    }

    private fun readStreamPercent(audio: AudioManager?, stream: Int): Int {
        audio ?: return 0
        val max = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        val cur = audio.getStreamVolume(stream).coerceIn(0, max)
        return ((cur * 100f) / max).roundToInt().coerceIn(0, 100)
    }

    private fun readRingerLabel(audio: AudioManager?): String = when (audio?.ringerMode) {
        AudioManager.RINGER_MODE_VIBRATE -> "震动"
        AudioManager.RINGER_MODE_SILENT -> "静音"
        else -> "响铃"
    }

    private fun readBrightnessPercent(context: Context): Int? {
        val raw = runCatchingCancellable { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
        return publicBrightnessPercent(raw)
    }

    private fun readNetworkTypeLabel(context: Context): String = runCatchingCancellable {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatchingCancellable "未知"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return@runCatchingCancellable "离线") ?: return@runCatchingCancellable "离线"
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            else -> "已连接"
        }
    }.getOrDefault("未知")

    private fun sendKey(audio: AudioManager, keyCode: Int): Boolean = runCatchingCancellable {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        true
    }.getOrDefault(false)

    private fun adjustMusicVolume(audio: AudioManager, deltaPercent: Int): Boolean = runCatchingCancellable {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val nextPct = (readStreamPercent(audio, AudioManager.STREAM_MUSIC) + deltaPercent).coerceIn(0, 100)
        val target = ((nextPct / 100f) * max).roundToInt().coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        true
    }.getOrDefault(false)
}
