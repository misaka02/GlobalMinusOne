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
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Coordinates thumbnail encoding with same-key in-flight deduplication, a single-slot bounded
 * pending queue (latest supersedes stale unstarted work), and pre-encode generation checks.
 */
internal class ArtworkEncodeCoordinator<T>(
    private val worker: Executor,
    private val encode: (T) -> ByteArray?,
    private val onEncoded: (key: String, seq: Long, bytes: ByteArray) -> Unit
) {
    private data class PendingWork<T>(val key: String, val seq: Long, val payload: T)

    private val lock = Any()
    private var latestSeq = 0L
    private var inFlightKey: String? = null
    private var running = false
    private var pending: PendingWork<T>? = null

    fun invalidate(): Long = synchronized(lock) {
        pending = null
        inFlightKey = null
        ++latestSeq
    }

    fun enqueue(key: String, payload: T): Boolean {
        val shouldStart = synchronized(lock) {
            if (key.isEmpty() || key == inFlightKey || key == pending?.key) return false
            val seq = ++latestSeq
            pending = PendingWork(key, seq, payload)
            if (!running) {
                running = true
                true
            } else {
                false
            }
        }
        if (shouldStart) worker.execute { drainLoop() }
        return true
    }

    private fun drainLoop() {
        while (true) {
            val work = synchronized(lock) {
                val next = pending
                pending = null
                if (next == null || next.seq != latestSeq) {
                    inFlightKey = null
                    running = false
                    null
                } else {
                    inFlightKey = next.key
                    next
                }
            } ?: return
            val bytes = encode(work.payload)
            val stillCurrent = synchronized(lock) {
                if (inFlightKey == work.key) inFlightKey = null
                bytes != null && work.seq == latestSeq
            }
            if (stillCurrent && bytes != null) {
                onEncoded(work.key, work.seq, bytes)
            }
        }
    }
}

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
    private val cacheLock = Any()
    private var cachedArtKey: String = ""
    private var cachedArtBytes: ByteArray? = null
    @Volatile
    private var pendingTrackKey: Triple<String, String, String>? = null
    private val artworkCoordinator = ArtworkEncodeCoordinator(
        worker = mediaEncodeExecutor,
        encode = { bmp: Bitmap -> encodeThumbnailJpeg(bmp) },
        onEncoded = { artKey, _, encoded ->
            val expectedTrack = synchronized(cacheLock) {
                cachedArtKey = artKey
                cachedArtBytes = encoded
                pendingTrackKey
            } ?: return@ArtworkEncodeCoordinator
            val cur = _activeTrack.value
            if (cur != null && cur.packageName == expectedTrack.first &&
                cur.title == expectedTrack.second && cur.artist == expectedTrack.third
            ) {
                _activeTrack.value = cur.copy(artBytes = encoded)
            }
        }
    )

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
            artworkCoordinator.invalidate()
            synchronized(cacheLock) { pendingTrackKey = null }
            _activeTrack.value = null
            return
        }
        val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context.packageName, LISTENER_SERVICE_CLASS)
        val controllers = runCatching { mgr.getActiveSessions(component) }.getOrNull().orEmpty()
        updateFromControllers(controllers)
    }

    fun updateFromControllers(controllers: List<MediaController>?) {
        val list = controllers.orEmpty()
        val chosen = list.firstOrNull { isPlayingPlayback(it.playbackState?.state) }
            ?: list.firstOrNull { it.metadata != null }
        if (chosen == null) {
            artworkCoordinator.invalidate()
            synchronized(cacheLock) { pendingTrackKey = null }
            _activeTrack.value = null
            return
        }
        publishControllerTrack(chosen)
    }

    private fun isPlayingPlayback(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    private fun readMetaText(meta: MediaMetadata?, primary: String, fallback: String): String =
        meta?.let { it.getString(primary) ?: it.getString(fallback) }.orEmpty().trim()

    private fun publishControllerTrack(chosen: MediaController) {
        val meta = chosen.metadata
        val title = readMetaText(meta, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = readMetaText(meta, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        if (title.isBlank() && artist.isBlank()) {
            artworkCoordinator.invalidate()
            synchronized(cacheLock) { pendingTrackKey = null }
            _activeTrack.value = null
            return
        }
        val pb = chosen.playbackState
        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val rawPos = pb?.position ?: 0L
        val pos = if (duration > 0L) rawPos.coerceIn(0L, duration) else rawPos.coerceAtLeast(0L)
        val pkgName = chosen.packageName.orEmpty()
        val displayTitle = title.ifBlank { "正在播放" }
        val rawBmp = meta?.let { it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART) }
            ?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        val artBytes = resolveOrEnqueueArtwork(rawBmp, pkgName, displayTitle, artist)
        _activeTrack.value = ActiveMediaTrack(
            title = displayTitle, artist = artist, packageName = pkgName,
            isPlaying = isPlayingPlayback(pb?.state), positionMs = pos, durationMs = duration, artBytes = artBytes
        )
    }

    private fun resolveOrEnqueueArtwork(
        rawBmp: Bitmap?,
        pkgName: String,
        displayTitle: String,
        artist: String
    ): ByteArray? {
        if (rawBmp == null) {
            artworkCoordinator.invalidate()
            synchronized(cacheLock) { cachedArtKey = ""; cachedArtBytes = null }
            return null
        }
        val artKey = "$pkgName|$displayTitle|$artist|${rawBmp.width}x${rawBmp.height}|${rawBmp.generationId}"
        val cached = synchronized(cacheLock) { if (artKey == cachedArtKey) cachedArtBytes else null }
        if (cached != null) {
            artworkCoordinator.invalidate()
            return cached
        }
        synchronized(cacheLock) { pendingTrackKey = Triple(pkgName, displayTitle, artist) }
        artworkCoordinator.enqueue(artKey, rawBmp)
        return null
    }

    fun formatMediaTimeMs(rawMs: Long): String {
        val totalSec = (rawMs.coerceAtLeast(0L)) / 1000L
        return String.format(Locale.ROOT, "%02d:%02d", totalSec / 60L, totalSec % 60L)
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
