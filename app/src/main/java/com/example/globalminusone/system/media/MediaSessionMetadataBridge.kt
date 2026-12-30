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
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.SystemDiagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    private val onEncoded: (key: String, seq: Long, bytes: ByteArray) -> Unit = { _, _, _ -> },
    private val onEncodedWithPayload: ((key: String, seq: Long, payload: T, bytes: ByteArray) -> Unit)? = null
) {
    private data class PendingWork<T>(val key: String, val seq: Long, val payload: T)

    private val lock = Any()
    private var latestSeq = 0L
    private var inFlightKey: String? = null
    private var running = false
    private var pending: PendingWork<T>? = null

    fun isCurrentSeq(seq: Long): Boolean = synchronized(lock) { seq == latestSeq }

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
        if (shouldStart) {
            var dispatched = false
            try {
                worker.execute { drainLoop() }
                dispatched = true
            } finally {
                if (!dispatched) {
                    synchronized(lock) {
                        running = false
                        inFlightKey = null
                        pending = null
                    }
                }
            }
        }
        return true
    }

    private fun drainLoop() {
        var exitedNormally = false
        try {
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
                } ?: run {
                    exitedNormally = true
                    return
                }
                val bytes = runCatchingCancellable { encode(work.payload) }
                    .onFailure { failure ->
                        SystemDiagnostics.warnThrottled(
                            RuntimeLogCategory.OVERLAY,
                            "MEDIA_ART_ENCODE_FAIL",
                            "媒体封面编码异常",
                            failure
                        )
                    }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                val stillCurrent = synchronized(lock) {
                    if (inFlightKey == work.key) inFlightKey = null
                    bytes != null && work.seq == latestSeq
                }
                if (stillCurrent && bytes != null) {
                    runCatchingCancellable {
                        onEncoded(work.key, work.seq, bytes)
                        onEncodedWithPayload?.invoke(work.key, work.seq, work.payload, bytes)
                    }.onFailure { failure ->
                        SystemDiagnostics.warnThrottled(
                            RuntimeLogCategory.OVERLAY,
                            "MEDIA_ART_CALLBACK_FAIL",
                            "媒体封面回写回调异常",
                            failure
                        )
                    }
                }
            }
        } finally {
            if (!exitedNormally) {
                synchronized(lock) {
                    inFlightKey = null
                    pending = null
                    running = false
                }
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
    val artBytes: ByteArray? = null,
    val positionUpdatedAtElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1f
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
            artBytes contentEquals other.artBytes &&
            positionUpdatedAtElapsedMs == other.positionUpdatedAtElapsedMs &&
            playbackSpeed == other.playbackSpeed
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + packageName.hashCode()
        result = 31 * result + isPlaying.hashCode()
        result = 31 * result + positionMs.hashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + (artBytes?.contentHashCode() ?: 0)
        result = 31 * result + positionUpdatedAtElapsedMs.hashCode()
        result = 31 * result + playbackSpeed.hashCode()
        return result
    }
}

internal enum class MediaTransportAction { PLAY_PAUSE, PREVIOUS, NEXT }

internal data class MediaTrackIdentity(
    val packageName: String,
    val title: String,
    val artist: String
)

internal fun applyEncodedArtworkIfMatching(
    current: ActiveMediaTrack?,
    expectedTrack: MediaTrackIdentity,
    isCurrentSeq: Boolean,
    encoded: ByteArray
): ActiveMediaTrack? {
    if (!isCurrentSeq || current == null) return current
    val sameTrack = current.packageName == expectedTrack.packageName &&
        current.title == expectedTrack.title &&
        current.artist == expectedTrack.artist
    return if (sameTrack) current.copy(artBytes = encoded) else current
}

private data class ArtworkEncodeRequest(val bitmap: Bitmap, val track: MediaTrackIdentity)

private data class PlaybackSnapshot(
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
    val speed: Float
)

private fun isPlayingPlaybackState(state: Int?): Boolean =
    state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

internal fun normalizePlaybackSpeed(
    rawSpeed: Float?,
    isPlaying: Boolean,
    isStatePlaying: Boolean
): Float {
    val speed = rawSpeed ?: if (isPlaying) 1f else 0f
    if (!speed.isFinite() || speed < 0f) return if (isPlaying) 1f else 0f
    if (isStatePlaying && speed == 0f) return 1f
    return speed.coerceAtMost(16f)
}

private fun extractPlaybackSnapshot(meta: MediaMetadata?, pb: PlaybackState?): PlaybackSnapshot {
    val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
    val rawPos = pb?.position ?: 0L
    val pos = if (duration > 0L) rawPos.coerceIn(0L, duration) else rawPos.coerceAtLeast(0L)
    val updatedAt = pb?.lastPositionUpdateTime?.takeIf { it > 0L } ?: 0L
    val playing = isPlayingPlaybackState(pb?.state)
    val speed = normalizePlaybackSpeed(pb?.playbackSpeed, playing, pb?.state == PlaybackState.STATE_PLAYING)
    return PlaybackSnapshot(playing, pos, duration, updatedAt, speed)
}

private fun readTrackArtworkBitmap(meta: MediaMetadata?): Bitmap? {
    val raw = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
    return raw?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
}

internal fun resolveEffectiveMediaPlaying(track: ActiveMediaTrack?, globalMusicActive: Boolean): Boolean =
    track?.isPlaying ?: globalMusicActive

/**
 * Strictly opt-in MediaSession metadata reader backed by [MediaSessionNotificationListener].
 * Zero permissions are requested by default; callers fall back to basic AudioManager transport
 * whenever Notification Listener access is not explicitly granted by the user.
 */
internal object MediaSessionMetadataBridge {
    private const val LISTENER_SERVICE_CLASS =
        "com.example.globalminusone.service.media.MediaSessionNotificationListener"
    private const val MAX_ART_DIM = 160
    private const val MAX_HARDWARE_COPY_PIXELS = 16_000_000L
    private val _activeTrack = MutableStateFlow<ActiveMediaTrack?>(null)
    val activeTrack: StateFlow<ActiveMediaTrack?> = _activeTrack.asStateFlow()
    private val mediaEncodeExecutor = Executors.newSingleThreadExecutor()
    private val cacheLock = Any()
    private var cachedArtKey: String = ""
    private var cachedArtBytes: ByteArray? = null
    private var activeArtKey: String = ""
    @Volatile
    private var activeController: MediaController? = null
    private val artworkCoordinator: ArtworkEncodeCoordinator<ArtworkEncodeRequest> = ArtworkEncodeCoordinator(
        worker = mediaEncodeExecutor,
        encode = { req -> encodeThumbnailJpeg(req.bitmap) },
        onEncodedWithPayload = ::handleEncodedArtwork
    )

    private fun handleEncodedArtwork(artKey: String, seq: Long, payload: ArtworkEncodeRequest, encoded: ByteArray) {
        if (!artworkCoordinator.isCurrentSeq(seq)) return
        synchronized(cacheLock) {
            if (artworkCoordinator.isCurrentSeq(seq)) {
                cachedArtKey = artKey
                cachedArtBytes = encoded
            }
        }
        _activeTrack.update { cur ->
            applyEncodedArtworkIfMatching(cur, payload.track, artworkCoordinator.isCurrentSeq(seq), encoded)
        }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val raw = runCatchingCancellable {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        val target = ComponentName(context.packageName, LISTENER_SERVICE_CLASS).flattenToString()
        val shortTarget = ComponentName(context.packageName, LISTENER_SERVICE_CLASS).flattenToShortString()
        return raw.split(':').any { it.equals(target, ignoreCase = true) || it.equals(shortTarget, ignoreCase = true) }
    }

    fun openListenerSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatchingCancellable { context.startActivity(intent); true }.getOrElse { failure ->
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "MEDIA_LISTENER_SETTINGS_FAIL", "打开通知使用权设置失败", failure)
            false
        }
    }

    private fun clearActiveTrack() {
        artworkCoordinator.invalidate()
        activeController = null
        synchronized(cacheLock) { activeArtKey = "" }
        _activeTrack.value = null
    }

    fun refreshFromActiveSessions(context: Context) {
        if (!isNotificationListenerEnabled(context)) {
            clearActiveTrack()
            return
        }
        val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context.packageName, LISTENER_SERVICE_CLASS)
        val controllers = runCatchingCancellable { mgr.getActiveSessions(component) }.getOrElse { failure ->
            SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "MEDIA_SESSIONS_QUERY_FAIL", "读取活跃媒体会话失败", failure)
            emptyList()
        }
        updateFromControllers(controllers)
    }

    fun updateFromControllers(controllers: List<MediaController>?) {
        val list = controllers.orEmpty()
        val chosen = list.firstOrNull { isPlayingPlaybackState(it.playbackState?.state) }
            ?: list.firstOrNull { it.metadata != null }
        if (chosen == null) {
            clearActiveTrack()
            return
        }
        publishControllerTrack(chosen)
    }

    private fun readMetaText(meta: MediaMetadata?, primary: String, fallback: String): String =
        meta?.let { it.getString(primary) ?: it.getString(fallback) }.orEmpty().trim()

    private fun publishControllerTrack(chosen: MediaController) {
        val meta = chosen.metadata
        val title = readMetaText(meta, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = readMetaText(meta, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        if (title.isBlank() && artist.isBlank()) {
            clearActiveTrack()
            return
        }
        activeController = chosen
        val playback = extractPlaybackSnapshot(meta, chosen.playbackState)
        val pkgName = chosen.packageName.orEmpty()
        val displayTitle = title.ifBlank { "正在播放" }
        val trackIdentity = MediaTrackIdentity(pkgName, displayTitle, artist)
        val rawBmp = readTrackArtworkBitmap(meta)
        val artResolution = prepareArtworkForTrack(rawBmp, trackIdentity)
        val current = _activeTrack.value
        val retainedArt = artResolution.immediateBytes ?: current?.takeIf {
            artResolution.sameActiveKey && it.packageName == pkgName && it.title == displayTitle && it.artist == artist
        }?.artBytes
        _activeTrack.value = ActiveMediaTrack(
            title = displayTitle, artist = artist, packageName = pkgName,
            isPlaying = playback.isPlaying, positionMs = playback.positionMs, durationMs = playback.durationMs,
            artBytes = retainedArt, positionUpdatedAtElapsedMs = playback.updatedAtMs, playbackSpeed = playback.speed
        )
        if (artResolution.pendingKey != null && rawBmp != null) {
            artworkCoordinator.enqueue(artResolution.pendingKey, ArtworkEncodeRequest(rawBmp, trackIdentity))
        }
    }

    fun estimateTrackPositionMs(track: ActiveMediaTrack, nowElapsedMs: Long): Long {
        val base = track.positionMs.coerceAtLeast(0L)
        val canExtrapolate = track.isPlaying &&
            track.positionUpdatedAtElapsedMs > 0L &&
            nowElapsedMs > track.positionUpdatedAtElapsedMs
        val validSpeed = track.playbackSpeed.isFinite() && track.playbackSpeed >= 0f
        val estimated = if (canExtrapolate && validSpeed) {
            val clampedSpeed = track.playbackSpeed.coerceAtMost(16f).toDouble()
            val deltaDouble = (nowElapsedMs - track.positionUpdatedAtElapsedMs).toDouble() * clampedSpeed
            val deltaMs = if (deltaDouble.isFinite() && deltaDouble > 0.0) {
                deltaDouble.coerceAtMost(Long.MAX_VALUE.toDouble()).toLong()
            } else {
                0L
            }
            if (Long.MAX_VALUE - base < deltaMs) Long.MAX_VALUE else base + deltaMs
        } else {
            base
        }
        return if (track.durationMs > 0L) estimated.coerceIn(0L, track.durationMs) else estimated.coerceAtLeast(0L)
    }

    fun dispatchTransportAction(action: MediaTransportAction): Boolean {
        val ctrl = activeController ?: return false
        return runCatchingCancellable {
            val controls = ctrl.transportControls
            when (action) {
                MediaTransportAction.PREVIOUS -> controls.skipToPrevious()
                MediaTransportAction.NEXT -> controls.skipToNext()
                MediaTransportAction.PLAY_PAUSE -> {
                    if (isPlayingPlaybackState(ctrl.playbackState?.state)) controls.pause() else controls.play()
                }
            }
            true
        }.getOrElse { failure ->
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "MEDIA_TRANSPORT_FAIL", "媒体控制指令($action)派发失败", failure)
            false
        }
    }

    private data class ArtworkResolution(
        val immediateBytes: ByteArray? = null,
        val pendingKey: String? = null,
        val sameActiveKey: Boolean = false
    )

    private fun prepareArtworkForTrack(
        rawBmp: Bitmap?,
        track: MediaTrackIdentity
    ): ArtworkResolution {
        if (rawBmp == null) {
            artworkCoordinator.invalidate()
            synchronized(cacheLock) { activeArtKey = ""; cachedArtKey = ""; cachedArtBytes = null }
            return ArtworkResolution()
        }
        val artKey = "${track.packageName}|${track.title}|${track.artist}|${rawBmp.width}x${rawBmp.height}|${rawBmp.generationId}"
        val cached = synchronized(cacheLock) { if (artKey == cachedArtKey) cachedArtBytes else null }
        if (cached != null) {
            artworkCoordinator.invalidate()
            synchronized(cacheLock) { activeArtKey = artKey }
            return ArtworkResolution(immediateBytes = cached, sameActiveKey = true)
        }
        val sameKey = synchronized(cacheLock) {
            val matched = activeArtKey == artKey
            activeArtKey = artKey
            matched
        }
        if (!sameKey) artworkCoordinator.invalidate()
        return ArtworkResolution(pendingKey = artKey, sameActiveKey = sameKey)
    }

    fun formatMediaTimeMs(rawMs: Long): String {
        val totalSec = (rawMs.coerceAtLeast(0L)) / 1000L
        return String.format(Locale.ROOT, "%02d:%02d", totalSec / 60L, totalSec % 60L)
    }

    internal fun compressBitmapToNonEmptyJpegBytes(
        compress: (ByteArrayOutputStream) -> Boolean
    ): ByteArray? = ByteArrayOutputStream().use { out ->
        if (compress(out)) out.toByteArray().takeIf { it.isNotEmpty() } else null
    }

    private fun copyHardwareBitmapForThumbnail(src: Bitmap): Bitmap? {
        val pixels = src.width.toLong() * src.height.toLong()
        if (pixels > MAX_HARDWARE_COPY_PIXELS) {
            SystemDiagnostics.warnThrottled(
                RuntimeLogCategory.OVERLAY,
                "MEDIA_ART_HW_TOO_LARGE",
                "跳过超大 HARDWARE 媒体封面拷贝(${src.width}x${src.height})"
            )
            return null
        }
        // Prefer RGB_565 (half the memory of ARGB_8888; JPEG is opaque) with ARGB_8888 fallback.
        return src.copy(Bitmap.Config.RGB_565, false) ?: src.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun scaleBitmapForThumbnail(swSrc: Bitmap): Bitmap {
        val longest = max(swSrc.width, swSrc.height)
        if (longest <= MAX_ART_DIM) return swSrc
        val scale = MAX_ART_DIM.toFloat() / longest.toFloat()
        val w = (swSrc.width * scale).toInt().coerceAtLeast(1)
        val h = (swSrc.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(swSrc, w, h, true)
    }

    private fun encodeThumbnailJpeg(src: Bitmap): ByteArray? = runCatchingCancellable {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return@runCatchingCancellable null
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE
        val swSrc = if (isHardware) copyHardwareBitmapForThumbnail(src) ?: return@runCatchingCancellable null else src
        var bmp: Bitmap? = null
        try {
            bmp = scaleBitmapForThumbnail(swSrc)
            compressBitmapToNonEmptyJpegBytes { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 78, out) }
        } finally {
            if (bmp != null && bmp !== swSrc && !bmp.isRecycled) bmp.recycle()
            if (swSrc !== src && !swSrc.isRecycled) swSrc.recycle()
        }
    }.getOrNull()
}
