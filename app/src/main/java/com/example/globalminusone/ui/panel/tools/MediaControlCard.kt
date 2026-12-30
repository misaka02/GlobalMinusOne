package com.example.globalminusone.ui.panel.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.policy.MediaOutputRoute
import com.example.globalminusone.data.policy.computeBoundedImageSampleSize
import com.example.globalminusone.data.policy.formatMediaPlaybackStatus
import com.example.globalminusone.data.policy.resolvePrimaryMediaOutputRoute
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.system.media.MediaSessionMetadataBridge
import com.example.globalminusone.system.media.MediaTransportAction
import com.example.globalminusone.system.media.resolveEffectiveMediaPlaying
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val MEDIA_TRANSPORT_SETTLE_DELAY_MS = 250L
private fun registerAudioStateListeners(
    context: Context,
    audioManager: AudioManager,
    onSync: () -> Unit
): () -> Unit {
    val appCtx = context.applicationContext
    val handler = Handler(Looper.getMainLooper())
    val devCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = onSync()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = onSync()
    }
    val playCb = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = onSync()
    }
    val volReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) = onSync()
    }
    val devOk = runCatching { audioManager.registerAudioDeviceCallback(devCb, handler); true }.getOrDefault(false)
    val playOk = runCatching { audioManager.registerAudioPlaybackCallback(playCb, handler); true }.getOrDefault(false)
    val volOk = runCatching {
        ContextCompat.registerReceiver(
            appCtx, volReceiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        true
    }.getOrDefault(false)
    return {
        if (devOk) runCatching { audioManager.unregisterAudioDeviceCallback(devCb) }
        if (playOk) runCatching { audioManager.unregisterAudioPlaybackCallback(playCb) }
        if (volOk) runCatching { appCtx.unregisterReceiver(volReceiver) }
    }
}

private const val VOLUME_STEP_PERCENT = 8
private val ALWAYS_EXPANDED_FLOW: StateFlow<Boolean> = MutableStateFlow(true)

@Composable
internal fun MediaControlCardContent(
    expandedState: () -> StateFlow<Boolean> = { ALWAYS_EXPANDED_FLOW }
) {
    val context = LocalContext.current
    val palette = LocalCardColors.current
    val scope = rememberCoroutineScope()
    val panelExpanded by expandedState().collectAsState()
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var isPlaying by remember { mutableStateOf(audioManager?.isMusicActive == true) }
    var volumePercent by remember { mutableIntStateOf(readMusicVolumePercent(audioManager)) }
    var outputRoute by remember { mutableStateOf(readOutputRoute(audioManager)) }
    var listenerEnabled by remember { mutableStateOf(MediaSessionMetadataBridge.isNotificationListenerEnabled(context)) }
    val activeTrack by MediaSessionMetadataBridge.activeTrack.collectAsState()
    val effectivePlaying = resolveEffectiveMediaPlaying(activeTrack, isPlaying)

    fun syncAudioSnapshot() {
        isPlaying = audioManager?.isMusicActive == true
        volumePercent = readMusicVolumePercent(audioManager)
        outputRoute = readOutputRoute(audioManager)
        listenerEnabled = MediaSessionMetadataBridge.isNotificationListenerEnabled(context)
        if (listenerEnabled) MediaSessionMetadataBridge.refreshFromActiveSessions(context)
    }

    fun triggerTransport(action: MediaTransportAction, fallbackKeyCode: Int) {
        val handledBySession = listenerEnabled && activeTrack != null &&
            MediaSessionMetadataBridge.dispatchTransportAction(action)
        if (!handledBySession) sendMediaKey(audioManager, fallbackKeyCode)
        syncAudioSnapshot()
        scope.launch {
            delay(MEDIA_TRANSPORT_SETTLE_DELAY_MS)
            syncAudioSnapshot()
        }
    }

    DisposableEffect(panelExpanded, audioManager, context) {
        if (!panelExpanded || audioManager == null) return@DisposableEffect onDispose {}
        syncAudioSnapshot()
        val unregister = registerAudioStateListeners(context, audioManager, ::syncAudioSnapshot)
        onDispose { unregister() }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        activeTrack?.let { MediaTrackInfoBanner(it, palette.accent, palette.textPrimary, palette.textSecondary, panelExpanded) }
        MediaStatusBanner(
            statusText = formatMediaPlaybackStatus(effectivePlaying, volumePercent, outputRoute),
            routeLabel = outputRoute.label,
            showOptInMetadataChip = !listenerEnabled,
            accent = palette.accent,
            textSecondary = palette.textSecondary,
            onAction = { optIn ->
                if (optIn) MediaSessionMetadataBridge.openListenerSettings(context) else openSystemAudioPanel(context)
            }
        )
        MediaTransportRow(
            isPlaying = effectivePlaying,
            accent = palette.accent,
            textPrimary = palette.textPrimary,
            onPrevious = { triggerTransport(MediaTransportAction.PREVIOUS, KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
            onTogglePlay = { triggerTransport(MediaTransportAction.PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
            onNext = { triggerTransport(MediaTransportAction.NEXT, KeyEvent.KEYCODE_MEDIA_NEXT) }
        )
        MediaVolumeStepRow(
            volumePercent = volumePercent,
            accent = palette.accent,
            textPrimary = palette.textPrimary,
            onStep = { delta ->
                adjustMusicVolume(audioManager, delta)
                syncAudioSnapshot()
            }
        )
    }
}

private const val TRACK_ART_MAX_EDGE_PX = 192
internal const val TRACK_ART_MAX_ENCODED_BYTES = 4 * 1024 * 1024

internal fun decodeBoundedTrackArtBytes(
    bytes: ByteArray,
    maxEdgePx: Int = TRACK_ART_MAX_EDGE_PX
): android.graphics.Bitmap? = decodeBoundedTrackArtBytes(
    bytes = bytes,
    maxEdgePx = maxEdgePx,
    probeBounds = { data ->
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        bounds.outWidth to bounds.outHeight
    },
    decodeSampled = { data, sample ->
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
    }
)

internal fun <T> decodeBoundedTrackArtBytes(
    bytes: ByteArray,
    maxEdgePx: Int = TRACK_ART_MAX_EDGE_PX,
    probeBounds: (ByteArray) -> Pair<Int, Int>,
    decodeSampled: (ByteArray, Int) -> T?
): T? {
    if (bytes.isEmpty() || bytes.size > TRACK_ART_MAX_ENCODED_BYTES) return null
    val (outWidth, outHeight) = probeBounds(bytes)
    val sample = computeBoundedImageSampleSize(outWidth, outHeight, maxEdgePx) ?: return null
    return decodeSampled(bytes, sample)
}

@Composable
private fun rememberTrackArtBitmap(artBytes: ByteArray?): ImageBitmap? {
    val artKey = remember(artBytes) { artBytes?.let { it.size to it.contentHashCode() } }
    val thumb by produceState<ImageBitmap?>(initialValue = null, artKey) {
        val bytes = artBytes
        value = if (bytes == null || bytes.isEmpty()) {
            null
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatchingCancellable { decodeBoundedTrackArtBytes(bytes)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    return thumb
}

@Composable
private fun rememberTrackElapsedMsState(track: ActiveMediaTrack, panelExpanded: Boolean): State<Long> {
    val state = remember(track) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(panelExpanded, track) {
        state.longValue = SystemClock.elapsedRealtime()
        while (panelExpanded && track.isPlaying && track.durationMs > 0L && track.positionUpdatedAtElapsedMs > 0L) {
            delay(500L)
            state.longValue = SystemClock.elapsedRealtime()
        }
    }
    return state
}

@Composable
private fun MediaTrackTimeText(
    track: ActiveMediaTrack,
    nowElapsedMsProvider: () -> Long,
    color: Color
) {
    val displayPosMs = MediaSessionMetadataBridge.estimateTrackPositionMs(track, nowElapsedMsProvider())
    Text(
        text = "${MediaSessionMetadataBridge.formatMediaTimeMs(displayPosMs)} / " +
            MediaSessionMetadataBridge.formatMediaTimeMs(track.durationMs),
        style = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum", color = color)
    )
}

@Composable
private fun MediaTrackInfoBanner(
    track: ActiveMediaTrack,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    panelExpanded: Boolean = true
) {
    val thumb = rememberTrackArtBitmap(track.artBytes)
    val nowElapsedMsState = rememberTrackElapsedMsState(track, panelExpanded)
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(textPrimary.copy(alpha = 0.06f)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp))
                )
            } else {
                Box(
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)).background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp), tint = accent)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    track.title, color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (track.artist.isNotBlank()) {
                    Text(track.artist, color = textSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (track.durationMs > 0L) {
                MediaTrackTimeText(
                    track = track,
                    nowElapsedMsProvider = { nowElapsedMsState.value },
                    color = textSecondary
                )
            }
        }
        if (track.durationMs > 0L) {
            LinearProgressIndicator(
                progress = {
                    val posMs = MediaSessionMetadataBridge.estimateTrackPositionMs(track, nowElapsedMsState.value)
                    (posMs.toFloat() / track.durationMs.toFloat()).coerceIn(0f, 1f)
                },
                color = accent,
                trackColor = textPrimary.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
            )
        }
    }
}

@Composable
private fun MediaStatusBanner(
    statusText: String,
    routeLabel: String,
    showOptInMetadataChip: Boolean,
    accent: Color,
    textSecondary: Color,
    onAction: (optInMetadata: Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(textSecondary.copy(alpha = 0.08f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = statusText,
            color = textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (showOptInMetadataChip) {
            MediaActionChip(
                label = "开启歌名封面",
                bg = textSecondary.copy(alpha = 0.12f),
                fg = textSecondary,
                onClick = { onAction(true) }
            )
        }
        MediaActionChip(
            label = "切换 · $routeLabel",
            bg = accent.copy(alpha = 0.16f),
            fg = accent,
            onClick = { onAction(false) }
        )
    }
}

@Composable
private fun MediaTransportRow(
    isPlaying: Boolean,
    accent: Color,
    textPrimary: Color,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaTransportTile("上一曲", textPrimary.copy(alpha = 0.08f), textPrimary, onPrevious, Modifier.weight(1f))
        MediaTransportTile(
            label = if (isPlaying) "暂停" else "播放",
            bg = accent.copy(alpha = 0.22f),
            fg = accent,
            onClick = onTogglePlay,
            modifier = Modifier.weight(1.3f)
        )
        MediaTransportTile("下一曲", textPrimary.copy(alpha = 0.08f), textPrimary, onNext, Modifier.weight(1f))
    }
}

@Composable
private fun MediaVolumeStepRow(
    volumePercent: Int,
    accent: Color,
    textPrimary: Color,
    onStep: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MediaTransportTile(
            label = "音量 -",
            bg = textPrimary.copy(alpha = 0.08f),
            fg = textPrimary,
            onClick = { onStep(-VOLUME_STEP_PERCENT) },
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "$volumePercent%",
            color = accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        MediaTransportTile(
            label = "音量 +",
            bg = textPrimary.copy(alpha = 0.08f),
            fg = textPrimary,
            onClick = { onStep(VOLUME_STEP_PERCENT) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MediaTransportTile(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(0.6.dp, fg.copy(alpha = 0.14f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun MediaActionChip(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.heightIn(min = 40.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(bg)
                .padding(horizontal = 6.dp, vertical = 3.dp)
        )
    }
}

private fun sendMediaKey(audioManager: AudioManager?, keyCode: Int) {
    audioManager ?: return
    runCatching {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}

private fun readMusicVolumePercent(audioManager: AudioManager?): Int {
    audioManager ?: return 0
    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
    return ((curVol * 100f) / maxVol).roundToInt().coerceIn(0, 100)
}

internal fun computeSteppedStreamVolume(
    currentVol: Int,
    maxVol: Int,
    deltaPercent: Int
): Int {
    if (maxVol <= 0 || deltaPercent == 0) return currentVol.coerceAtLeast(0)
    val clampedCurrent = currentVol.coerceIn(0, maxVol)
    val stepUnits = maxOf(1, ((maxVol * kotlin.math.abs(deltaPercent)) / 100f).roundToInt())
    val signedStep = if (deltaPercent > 0) stepUnits else -stepUnits
    return (clampedCurrent + signedStep).coerceIn(0, maxVol)
}

private fun adjustMusicVolume(audioManager: AudioManager?, deltaPercent: Int) {
    audioManager ?: return
    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
    val targetVol = computeSteppedStreamVolume(curVol, maxVol, deltaPercent)
    runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0) }
}

private fun readOutputRoute(audioManager: AudioManager?): MediaOutputRoute {
    val types = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.map { it.type }.orEmpty()
    return resolvePrimaryMediaOutputRoute(types)
}

private fun openSystemAudioPanel(context: Context) {
    val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        Settings.Panel.ACTION_VOLUME
    } else {
        Settings.ACTION_SOUND_SETTINGS
    }
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
