package com.example.globalminusone.system.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.max

internal data class ActiveMediaTrack(
    val title: String,
    val artist: String,
    val packageName: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val artBytes: ByteArray? = null
)

/**
 * Strictly opt-in MediaSession metadata reader backed by [MediaSessionNotificationListener].
 * Zero permissions are requested by default; callers fall back to basic AudioManager transport
 * whenever Notification Listener access is not explicitly granted by the user.
 */
internal object MediaSessionMetadataBridge {
    private const val LISTENER_SERVICE_CLASS =
        "com.example.globalminusone.service.media.MediaSessionNotificationListener"
    private const val MAX_ART_DIM = 160
    private val _activeTrack = MutableStateFlow<ActiveMediaTrack?>(null)
    val activeTrack: StateFlow<ActiveMediaTrack?> = _activeTrack.asStateFlow()

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        val target = ComponentName(context.packageName, LISTENER_SERVICE_CLASS).flattenToString()
        val shortTarget = ComponentName(context.packageName, LISTENER_SERVICE_CLASS).flattenToShortString()
        return raw.split(':').any { it.equals(target, ignoreCase = true) || it.equals(shortTarget, ignoreCase = true) }
    }

    fun openListenerSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun refreshFromActiveSessions(context: Context) {
        if (!isNotificationListenerEnabled(context)) {
            _activeTrack.value = null
            return
        }
        val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context.packageName, LISTENER_SERVICE_CLASS)
        val controllers = runCatching { mgr.getActiveSessions(component) }.getOrNull().orEmpty()
        updateFromControllers(controllers)
    }

    fun updateFromControllers(controllers: List<MediaController>?) {
        val chosen = controllers.orEmpty().firstOrNull {
            val st = it.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        } ?: controllers.orEmpty().firstOrNull { it.metadata != null }
        if (chosen == null) {
            _activeTrack.value = null
            return
        }
        val meta = chosen.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?.trim()?.ifBlank { meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim().orEmpty() }
            .orEmpty()
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?.trim()?.ifBlank { meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim().orEmpty() }
            .orEmpty()
        val pb = chosen.playbackState
        val isPlaying = pb?.state == PlaybackState.STATE_PLAYING || pb?.state == PlaybackState.STATE_BUFFERING
        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val pos = (pb?.position ?: 0L).coerceIn(0L, if (duration > 0L) duration else Long.MAX_VALUE)
        val rawBmp = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val artBytes = rawBmp?.let(::encodeThumbnailJpeg)
        if (title.isBlank() && artist.isBlank()) {
            _activeTrack.value = null
            return
        }
        _activeTrack.value = ActiveMediaTrack(
            title = title.ifBlank { "正在播放" },
            artist = artist,
            packageName = chosen.packageName.orEmpty(),
            isPlaying = isPlaying,
            positionMs = pos,
            durationMs = duration,
            artBytes = artBytes
        )
    }

    fun formatMediaTimeMs(rawMs: Long): String {
        val totalSec = (rawMs.coerceAtLeast(0L)) / 1000L
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.ROOT, "%02d:%02d", mins, secs)
    }

    private fun encodeThumbnailJpeg(src: Bitmap): ByteArray? = runCatching {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return@runCatching null
        val longest = max(src.width, src.height)
        val bmp = if (longest > MAX_ART_DIM) {
            val scale = MAX_ART_DIM.toFloat() / longest.toFloat()
            val w = (src.width * scale).toInt().coerceAtLeast(1)
            val h = (src.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(src, w, h, true)
        } else {
            src
        }
        try {
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
                out.toByteArray()
            }
        } finally {
            if (bmp !== src && !bmp.isRecycled) bmp.recycle()
        }
    }.getOrNull()
}
