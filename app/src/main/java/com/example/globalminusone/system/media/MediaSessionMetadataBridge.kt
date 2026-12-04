package com.example.globalminusone.system.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

internal data class ActiveMediaTrack(
    val title: String,
    val artist: String,
    val packageName: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val artBytes: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActiveMediaTrack) return false
        return title == other.title &&
            artist == other.artist &&
            packageName == other.packageName &&
            isPlaying == other.isPlaying &&
            positionMs == other.positionMs &&
            durationMs == other.durationMs &&
            artBytes contentEquals other.artBytes
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + packageName.hashCode()
        result = 31 * result + isPlaying.hashCode()
        result = 31 * result + positionMs.hashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + (artBytes?.contentHashCode() ?: 0)
        return result
    }
}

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
    private val mediaEncodeExecutor = Executors.newSingleThreadExecutor()
    private val artEncodeSeq = AtomicLong(0L)
    private val cacheLock = Any()
    private var cachedArtKey: String = ""
    private var cachedArtBytes: ByteArray? = null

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
        val chosen = pickPreferredController(controllers)
        if (chosen == null) {
            artEncodeSeq.incrementAndGet()
            _activeTrack.value = null
            return
        }
        publishControllerTrack(chosen)
    }

    private fun pickPreferredController(controllers: List<MediaController>?): MediaController? {
        val list = controllers.orEmpty()
        return list.firstOrNull { isPlayingState(it.playbackState?.state) }
            ?: list.firstOrNull { it.metadata != null }
    }

    private fun isPlayingState(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    private fun publishControllerTrack(chosen: MediaController) {
        val meta = chosen.metadata
        val title = readMetaField(meta, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = readMetaField(meta, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        if (title.isBlank() && artist.isBlank()) {
            artEncodeSeq.incrementAndGet()
            _activeTrack.value = null
            return
        }
        val pb = chosen.playbackState
        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val pos = (pb?.position ?: 0L).coerceIn(0L, if (duration > 0L) duration else Long.MAX_VALUE)
        val pkgName = chosen.packageName.orEmpty()
        val displayTitle = title.ifBlank { "正在播放" }
        val rawBmp = readValidArtworkBitmap(meta)
        val artKey = rawBmp?.let { "$pkgName|$displayTitle|$artist|${it.width}x${it.height}|${it.generationId}" }.orEmpty()
        if (rawBmp == null) {
            artEncodeSeq.incrementAndGet()
            synchronized(cacheLock) { cachedArtKey = ""; cachedArtBytes = null }
        }
        val cached = lookupCachedArt(artKey)
        if (rawBmp != null && cached.hit) artEncodeSeq.incrementAndGet()
        _activeTrack.value = ActiveMediaTrack(
            title = displayTitle,
            artist = artist,
            packageName = pkgName,
            isPlaying = isPlayingState(pb?.state),
            positionMs = pos,
            durationMs = duration,
            artBytes = cached.bytes
        )
        if (rawBmp != null && !cached.hit) dispatchArtworkEncode(artKey, rawBmp, pkgName, displayTitle, artist)
    }

    private fun readMetaField(meta: MediaMetadata?, primaryKey: String, fallbackKey: String): String =
        meta?.getString(primaryKey)?.trim()?.ifBlank { meta.getString(fallbackKey)?.trim().orEmpty() }.orEmpty()

    private fun readValidArtworkBitmap(meta: MediaMetadata?): Bitmap? =
        (meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART))
            ?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }

    private class ArtCacheLookup(val hit: Boolean, val bytes: ByteArray?)

    private fun lookupCachedArt(artKey: String): ArtCacheLookup = synchronized(cacheLock) {
        if (artKey.isNotEmpty() && artKey == cachedArtKey) ArtCacheLookup(true, cachedArtBytes)
        else ArtCacheLookup(false, null)
    }

    private fun dispatchArtworkEncode(
        artKey: String,
        rawBmp: Bitmap,
        pkgName: String,
        displayTitle: String,
        artist: String
    ) {
        val seq = artEncodeSeq.incrementAndGet()
        mediaEncodeExecutor.execute {
            val encoded = encodeThumbnailJpeg(rawBmp) ?: return@execute
            synchronized(cacheLock) {
                if (seq != artEncodeSeq.get()) return@execute
                cachedArtKey = artKey
                cachedArtBytes = encoded
            }
            if (seq != artEncodeSeq.get()) return@execute
            val cur = _activeTrack.value
            if (cur != null && cur.packageName == pkgName && cur.title == displayTitle && cur.artist == artist) {
                _activeTrack.value = cur.copy(artBytes = encoded)
            }
        }
    }

    fun formatMediaTimeMs(rawMs: Long): String {
        val totalSec = (rawMs.coerceAtLeast(0L)) / 1000L
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.ROOT, "%02d:%02d", mins, secs)
    }

    private fun encodeThumbnailJpeg(src: Bitmap): ByteArray? = runCatching {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return@runCatching null
        val swSrc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            src.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
        } else {
            src
        }
        var bmp: Bitmap? = null
        try {
            val longest = max(swSrc.width, swSrc.height)
            bmp = if (longest > MAX_ART_DIM) {
                val scale = MAX_ART_DIM.toFloat() / longest.toFloat()
                val w = (swSrc.width * scale).toInt().coerceAtLeast(1)
                val h = (swSrc.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(swSrc, w, h, true)
            } else {
                swSrc
            }
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
                out.toByteArray()
            }
        } finally {
            if (bmp != null && bmp !== swSrc && !bmp.isRecycled) bmp.recycle()
            if (swSrc !== src && !swSrc.isRecycled) swSrc.recycle()
        }
    }.getOrNull()
}
