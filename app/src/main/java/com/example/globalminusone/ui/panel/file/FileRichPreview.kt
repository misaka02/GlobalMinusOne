package com.example.globalminusone.ui.panel.file

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.Android17CompatPolicy
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.file.BrowserPreview
import com.example.globalminusone.system.file.FileBrowserIo
import com.example.globalminusone.system.media.ImageClipboard
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalFloatingWindowContentVisible
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTonalButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Fit uses the bitmap's aspect ratio; letterboxing is not draggable image content. */
internal fun imagePanLimit(viewWidth: Int, viewHeight: Int, imageWidth: Int, imageHeight: Int, scale: Float): Offset {
    if (minOf(viewWidth, viewHeight, imageWidth, imageHeight) <= 0) return Offset.Zero
    val fit = minOf(viewWidth.toFloat() / imageWidth, viewHeight.toFloat() / imageHeight)
    val zoom = scale.takeIf { it.isFinite() }?.coerceIn(1f, 8f) ?: 1f
    return Offset(
        ((imageWidth * fit * zoom - viewWidth) / 2f).coerceAtLeast(0f),
        ((imageHeight * fit * zoom - viewHeight) / 2f).coerceAtLeast(0f)
    )
}

internal data class PdfPageControls(
    val page: Int,
    val pages: Int,
    val loading: Boolean,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit
)

@Composable
internal fun ImagePreviewDisposableHost(preview: BrowserPreview.Image, title: String, gif: Boolean) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bitmap = preview.bitmap
    if (bitmap.isRecycled) return
    key(bitmap) {
        DisposableEffect(bitmap) {
            onDispose { mainHandler.post { if (!bitmap.isRecycled) bitmap.recycle() } }
        }
        ZoomableFileImage(preview, title, gif)
    }
}

@Composable
internal fun ZoomableFileImage(
    preview: BrowserPreview.Image,
    title: String,
    gif: Boolean,
    pdfControls: PdfPageControls? = null
) {
    val context = LocalContext.current
    val copyScope = rememberCoroutineScope()
    var imageMenu by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    var scale by remember(preview.bitmap) { mutableFloatStateOf(1f) }
    var pan by remember(preview.bitmap) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    fun reset() { scale = 1f; pan = Offset.Zero }
    fun clampPan(value: Offset): Offset {
        val limit = imagePanLimit(viewport.width, viewport.height, preview.bitmap.width, preview.bitmap.height, scale)
        return Offset(value.x.coerceIn(-limit.x, limit.x), value.y.coerceIn(-limit.y, limit.y))
    }
    LaunchedEffect(viewport, preview.bitmap) { pan = clampPan(pan) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ZoomableImageTopBar(
                scale = scale,
                gif = gif,
                pdfControls = pdfControls,
                onReset = ::reset,
                onOpenMenu = { imageMenu = true }
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .onSizeChanged { viewport = it }
                    .pointerInput(preview.bitmap) { detectTapGestures(onDoubleTap = { reset() }) }
                    .pointerInput(preview.bitmap) {
                        detectTransformGestures { centroid, movement, zoom, _ ->
                            val old = scale
                            val next = (old * zoom).coerceIn(1f, 8f)
                            val center = Offset(viewport.width / 2f, viewport.height / 2f)
                            val shifted = (pan + center - centroid) * (next / old) + centroid - center + movement
                            scale = next
                            pan = clampPan(shifted)
                        }
                    }
            ) {
                if (!preview.bitmap.isRecycled) {
                    Image(
                        preview.bitmap.asImageBitmap(),
                        title,
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y
                        },
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
        if (imageMenu) {
            FileWorkspaceActionSheet(
                "图片操作",
                listOf(
                    FileWorkspaceAction("复制图片", Icons.ContentCopy, enabled = !copying) {
                        imageMenu = false
                        copyPreviewBitmapToClipboard(context, preview.bitmap, copyScope) { copying = it }
                    }
                )
            ) { imageMenu = false }
        }
    }
}

@Composable
private fun ZoomableImageTopBar(
    scale: Float,
    gif: Boolean,
    pdfControls: PdfPageControls?,
    onReset: () -> Unit,
    onOpenMenu: () -> Unit
) {
    val gmo = GmoTheme.colors
    if (pdfControls == null) {
        val gifSuffix = if (gif) " · GIF首帧" else ""
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${(scale * 100).toInt()}% · 双指缩放/拖移 · 双击复位$gifSuffix",
                Modifier.weight(1f).padding(start = 8.dp),
                style = GmoTypography.hint,
                color = gmo.textSecondary
            )
            GmoTextButton(onClick = onReset, contentColor = gmo.accentText) { Text("复位") }
            GmoTextButton(onClick = onOpenMenu, contentColor = gmo.accentText) { Text("更多") }
        }
    } else {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = pdfControls.onPrevious, enabled = pdfControls.page > 1 && !pdfControls.loading, modifier = Modifier.size(48.dp)) {
                Icon(Icons.ArrowBack, "上一页", tint = gmo.textPrimary)
            }
            Text(
                "${pdfControls.page} / ${pdfControls.pages} · ${(scale * 100).toInt()}% · 双指",
                Modifier.weight(1f).padding(horizontal = 4.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                style = GmoTypography.hint,
                color = gmo.textSecondary
            )
            IconButton(onClick = pdfControls.onNext, enabled = pdfControls.page < pdfControls.pages && !pdfControls.loading, modifier = Modifier.size(48.dp)) {
                Icon(Icons.ArrowForward, "下一页", tint = gmo.textPrimary)
            }
            IconButton(onClick = onReset, modifier = Modifier.size(48.dp)) { Icon(Icons.RestartAlt, "复位缩放", tint = gmo.textSecondary) }
        }
    }
}

private fun copyPreviewBitmapToClipboard(
    context: Context,
    source: Bitmap,
    scope: kotlinx.coroutines.CoroutineScope,
    onCopyingChanged: (Boolean) -> Unit
) {
    val owned = if (source.isRecycled) null
    else runCatchingCancellable { source.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    if (owned == null) {
        Toast.makeText(context, "无法读取图片", Toast.LENGTH_SHORT).show()
        return
    }
    onCopyingChanged(true)
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            ensureActive()
            runCatchingCancellable { ImageClipboard.copy(context, owned) }.fold(
                onSuccess = { Toast.makeText(context, "已复制图片", Toast.LENGTH_SHORT).show() },
                onFailure = { err ->
                    AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "IMAGE_PREVIEW_COPY_FAIL", err.message.orEmpty().take(80))
                    Toast.makeText(context, "复制图片失败", Toast.LENGTH_SHORT).show()
                }
            )
        } finally {
            owned.recycle()
            onCopyingChanged(false)
        }
    }
}

@Composable
internal fun PdfFilePreview(preview: BrowserPreview.Pdf, io: FileBrowserIo) {
    var index by remember(preview) { mutableIntStateOf(0) }
    var bitmap by remember(preview) { mutableStateOf<Bitmap?>(null) }
    var error by remember(preview) { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    LaunchedEffect(preview, index) {
        bitmap = null
        loading = true
        error = null
        runCatchingCancellable {
            val rendered = io.renderPdfPage(preview, index)
            if (!currentCoroutineContext().isActive) {
                if (!rendered.isRecycled) rendered.recycle()
                currentCoroutineContext().ensureActive()
            }
            rendered
        }.fold(
            onSuccess = { bitmap = it },
            onFailure = { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "PDF_PAGE_RENDER_FAIL", err.message.orEmpty().take(80))
                error = err.message ?: "PDF 页面渲染失败，请使用其他应用打开"
            }
        )
        loading = false
    }
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxSize()) {
        if (bitmap == null) {
            FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.Center) {
                GmoTextButton(onClick = { index-- }, enabled = index > 0 && !loading, contentColor = gmo.accentText) { Text("上一页") }
                Text("${index + 1} / ${preview.pages}", Modifier.padding(12.dp), color = gmo.textPrimary, style = GmoTypography.numericValue)
                GmoTextButton(onClick = { index++ }, enabled = index + 1 < preview.pages && !loading, contentColor = gmo.accentText) { Text("下一页") }
            }
        }
        if (loading) CircularProgressIndicator(Modifier.padding(16.dp), color = gmo.accent)
        error?.let { Text(it, Modifier.padding(16.dp), color = gmo.destructive) }
        bitmap?.takeUnless { it.isRecycled }?.let { activeBitmap ->
            PdfPagePreviewContent(
                activeBitmap,
                mainHandler,
                PdfPageControls(index + 1, preview.pages, loading, onPrevious = { index-- }, onNext = { index++ })
            )
        }
    }
}

@Composable
private fun PdfPagePreviewContent(
    activeBitmap: Bitmap,
    mainHandler: Handler,
    controls: PdfPageControls
) {
    key(activeBitmap) {
        DisposableEffect(activeBitmap) {
            onDispose { mainHandler.post { if (!activeBitmap.isRecycled) activeBitmap.recycle() } }
        }
        ZoomableFileImage(BrowserPreview.Image(activeBitmap), "PDF 第 ${controls.page} 页", gif = false, pdfControls = controls)
    }
}

/** Playback is opt-in. Closing/hiding the panel releases it; titlebar collapse keeps it composed. */
@Composable
internal fun MediaFilePreview(preview: BrowserPreview.Media) {
    key(preview.uri, preview.video) {
        if (preview.video) VideoFilePreview(preview) else AudioFilePreview(preview)
    }
}

private fun releaseMediaPlayerSafely(
    old: MediaPlayer?,
    audioManager: AudioManager?,
    focusRequest: AudioFocusRequest
) {
    runCatchingCancellable { old?.setOnPreparedListener(null) }
    runCatchingCancellable { old?.setOnCompletionListener(null) }
    runCatchingCancellable { old?.setOnSeekCompleteListener(null) }
    runCatchingCancellable { old?.setOnErrorListener(null) }
    runCatchingCancellable { old?.release() }
    runCatchingCancellable { audioManager?.abandonAudioFocusRequest(focusRequest) }
}

private fun formatAudioErrorMessage(what: Int, extra: Int): String = when (extra) {
    MediaPlayer.MEDIA_ERROR_IO -> "音频读取失败，请检查文件是否存在和读取权限"
    MediaPlayer.MEDIA_ERROR_UNSUPPORTED, MediaPlayer.MEDIA_ERROR_MALFORMED -> "设备不支持此音频格式，或文件已损坏"
    else -> "音频播放失败（$what / $extra），可重试播放"
}

private fun formatAudioStatusLabel(preparing: Boolean, playing: Boolean, ready: Boolean, duration: Int, position: Int): String = when {
    preparing -> "正在读取音频…"
    playing -> "正在播放"
    ready && duration > 0 && position >= duration -> "播放完毕"
    ready -> "已暂停"
    else -> "点击播放以读取音频"
}

/** Audio does not need (or wait for) a VideoView surface. Playback is always explicit. */
@Suppress("CognitiveComplexMethod", "CyclomaticComplexMethod")
@Composable
private fun AudioFilePreview(preview: BrowserPreview.Media) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val windowContentVisible = LocalFloatingWindowContentVisible.current
    val latestWindowVisible by rememberUpdatedState(windowContentVisible)
    var player by remember(preview.uri) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(preview.uri) { mutableStateOf(false) }
    var preparing by remember(preview.uri) { mutableStateOf(false) }
    var playing by remember(preview.uri) { mutableStateOf(false) }
    var duration by remember(preview.uri) { mutableIntStateOf(0) }
    var position by remember(preview.uri) { mutableIntStateOf(0) }
    var seekPosition by remember(preview.uri) { mutableStateOf<Float?>(null) }
    var error by remember(preview.uri) { mutableStateOf<String?>(null) }
    val attributes = remember {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
    val focusRequest = remember(preview.uri, audioManager) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) {
                    mainHandler.post {
                        runCatchingCancellable { player?.pause() }
                        playing = false
                    }
                }
            }.build()
    }
    fun releasePlayer() {
        val old = player
        player = null
        ready = false; preparing = false; playing = false
        duration = 0; position = 0; seekPosition = null
        releaseMediaPlayerSafely(old, audioManager, focusRequest)
    }
    fun startPrepared(mp: MediaPlayer) {
        runCatchingCancellable {
            Android17CompatPolicy.resolveAudioPreviewVisibilityError(Build.VERSION.SDK_INT, latestWindowVisible)?.let {
                error = it; playing = false; return
            }
            val manager = audioManager ?: run {
                error = "设备暂不支持音频播放"; playing = false; return
            }
            if (manager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                error = Android17CompatPolicy.formatAudioFocusDeniedMessage(Build.VERSION.SDK_INT)
                playing = false
                return
            }
            if (duration > 0 && position >= duration) { mp.seekTo(0); position = 0 }
            mp.start()
            playing = mp.isPlaying
            error = null
        }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "AUDIO_PREVIEW_START_FAIL", err.message.orEmpty().take(80))
            releasePlayer()
            error = "音频播放失败：${err.message ?: "请重试"}"
        }
    }
    fun play() {
        error = null
        val current = player
        if (ready && current != null) { startPrepared(current); return }
        releasePlayer()
        preparing = true
        runCatchingCancellable {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(attributes)
            mp.setOnPreparedListener { prepared ->
                if (player === prepared) {
                    duration = runCatchingCancellable { prepared.duration }.getOrDefault(0).coerceAtLeast(0)
                    ready = true; preparing = false
                    if (MediaPreviewPolicy.shouldAutoStartPreparedAudio(latestWindowVisible)) {
                        startPrepared(prepared)
                    }
                }
            }
            mp.setOnCompletionListener { completed ->
                if (player === completed) {
                    playing = false; position = duration
                    runCatchingCancellable { audioManager?.abandonAudioFocusRequest(focusRequest) }
                }
            }
            mp.setOnSeekCompleteListener { completed ->
                if (player === completed) {
                    position = runCatchingCancellable { completed.currentPosition }.getOrDefault(position)
                }
            }
            mp.setOnErrorListener { failed, what, extra ->
                if (player === failed) {
                    AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "AUDIO_PREVIEW_MEDIA_ERROR", "what=$what extra=$extra")
                    releasePlayer()
                    error = formatAudioErrorMessage(what, extra)
                }
                true
            }
            mp.setDataSource(context, preview.uri)
            mp.prepareAsync()
        }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "AUDIO_PREVIEW_PREPARE_FAIL", err.message.orEmpty().take(80))
            releasePlayer()
            error = "无法读取音频：${err.message ?: "请检查文件权限后重试"}"
        }
    }
    DisposableEffect(preview.uri, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) releasePlayer() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { releasePlayer() }
        }
        lifecycle.addObserver(observer)
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            releasePlayer()
            lifecycle.removeObserver(observer)
            runCatchingCancellable { context.unregisterReceiver(receiver) }
        }
    }
    LaunchedEffect(playing, preparing, player, windowContentVisible) {
        if (!windowContentVisible) {
            seekPosition = null
            if (preparing) {
                releasePlayer()
            } else if (playing) {
                runCatchingCancellable { player?.pause() }
                playing = false
                runCatchingCancellable { audioManager?.abandonAudioFocusRequest(focusRequest) }
            }
            return@LaunchedEffect
        }
        position = MediaPreviewPolicy.sanitizeAudioPositionMs(
            runCatchingCancellable { player?.currentPosition ?: position }.getOrDefault(position),
            duration
        )
        while (playing) {
            position = MediaPreviewPolicy.sanitizeAudioPositionMs(
                runCatchingCancellable { player?.currentPosition ?: position }.getOrDefault(position),
                duration
            )
            delay(250)
        }
    }
    LaunchedEffect(preparing) {
        if (preparing) {
            delay(15_000)
            if (preparing) {
                AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "AUDIO_PREVIEW_TIMEOUT", "prepareAsync 超过 15s")
                releasePlayer()
                error = "音频准备超时，请检查读取权限后重试"
            }
        }
    }
    AudioPreviewControlsView(
        statusText = formatAudioStatusLabel(preparing, playing, ready, duration, position),
        preparing = preparing,
        playing = playing,
        ready = ready,
        hasPlayer = player != null,
        duration = duration,
        position = position,
        seekPosition = seekPosition,
        error = error,
        onTogglePlay = {
            if (playing) {
                runCatchingCancellable { player?.pause() }
                playing = false
                runCatchingCancellable { audioManager?.abandonAudioFocusRequest(focusRequest) }
            } else play()
        },
        onStop = { releasePlayer(); error = null },
        onSeekChange = { seekPosition = it },
        onSeekFinished = {
            seekPosition?.toInt()?.let { target ->
                runCatchingCancellable { player?.seekTo(target); position = target }
                    .onFailure { error = "无法调整播放进度，请重试" }
            }
            seekPosition = null
        }
    )
}

@Composable
private fun AudioPreviewControlsView(
    statusText: String,
    preparing: Boolean,
    playing: Boolean,
    ready: Boolean,
    hasPlayer: Boolean,
    duration: Int,
    position: Int,
    seekPosition: Float?,
    error: String?,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit
) {
    val gmo = GmoTheme.colors
    val playLabel = when {
        playing -> "暂停"
        error != null -> "重试播放"
        else -> "播放"
    }
    val maxDuration = duration.coerceAtLeast(1).toFloat()
    val shownPos = (seekPosition ?: position.toFloat()).coerceIn(0f, maxDuration)
    val timeLabel = "${MediaPreviewPolicy.formatMediaTime(shownPos.toInt())} / ${MediaPreviewPolicy.formatMediaTime(duration)}"
    Column(
        Modifier.fillMaxSize().ownPanelScrollGestures(true).verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GmoSectionCard(contentSpacing = 8.dp, colors = gmo) {
            Text("音频预览", style = GmoTypography.rowLabel, color = gmo.textPrimary)
            Text(statusText, style = GmoTypography.hint, color = gmo.textSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GmoTonalButton(
                    onClick = onTogglePlay,
                    enabled = !preparing,
                    tone = GmoButtonTone.ACCENT_SOFT,
                    colors = gmo
                ) {
                    Text(playLabel)
                }
                GmoTonalButton(
                    onClick = onStop,
                    enabled = hasPlayer,
                    tone = GmoButtonTone.NEUTRAL,
                    colors = gmo
                ) {
                    Text("停止")
                }
            }
            GmoSlimSliderRow(
                label = "播放进度",
                value = shownPos,
                valueRange = 0f..maxDuration,
                valueText = timeLabel,
                step = 0f,
                showNudgeButtons = false,
                dragPeekEnabled = false,
                enabled = ready && duration > 0,
                onValueChange = onSeekChange,
                onValueChangeFinished = onSeekFinished,
                colors = gmo
            )
            error?.let {
                Text(it, color = gmo.destructive, style = GmoTypography.hint)
            }
        }
    }
}

internal enum class VideoPlayButtonAction {
    IGNORE_PREPARING,
    PAUSE,
    START_READY,
    PREPARE_AND_START
}

internal fun resolveVideoPlayButtonAction(
    playing: Boolean,
    preparing: Boolean,
    ready: Boolean
): VideoPlayButtonAction = when {
    preparing -> VideoPlayButtonAction.IGNORE_PREPARING
    playing -> VideoPlayButtonAction.PAUSE
    ready -> VideoPlayButtonAction.START_READY
    else -> VideoPlayButtonAction.PREPARE_AND_START
}

internal fun shouldStartPreparedVideo(
    windowContentVisible: Boolean,
    restoreAfterCollapse: Boolean,
    resumeAfterCollapse: Boolean,
    pendingStartAfterPrepare: Boolean
): Boolean {
    if (!windowContentVisible) return false
    return if (restoreAfterCollapse) resumeAfterCollapse else pendingStartAfterPrepare
}

@Suppress("CognitiveComplexMethod", "CyclomaticComplexMethod")
@Composable
private fun VideoFilePreview(preview: BrowserPreview.Media) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    var view by remember(preview.uri) { mutableStateOf<VideoView?>(null) }
    var ready by remember(preview.uri) { mutableStateOf(false) }
    var preparing by remember(preview.uri) { mutableStateOf(false) }
    var pendingStartAfterPrepare by remember(preview.uri) { mutableStateOf(false) }
    var playing by remember(preview.uri) { mutableStateOf(false) }
    var error by remember(preview.uri) { mutableStateOf<String?>(null) }
    val windowContentVisible = LocalFloatingWindowContentVisible.current
    val latestContentVisible by rememberUpdatedState(windowContentVisible)
    var lastContentVisible by remember(preview.uri) { mutableStateOf(windowContentVisible) }
    var restoreAfterCollapse by remember(preview.uri) { mutableStateOf(false) }
    var collapsedPosition by remember(preview.uri) { mutableIntStateOf(0) }
    var resumeAfterCollapse by remember(preview.uri) { mutableStateOf(false) }

    val videoAttributes = remember {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
    }
    val focusRequest = remember(preview.uri, audioManager) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(videoAttributes)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) {
                    mainHandler.post {
                        runCatchingCancellable { view?.pause() }
                        playing = false
                    }
                }
            }.build()
    }
    fun abandonFocus() {
        runCatchingCancellable { audioManager?.abandonAudioFocusRequest(focusRequest) }
    }
    fun startPreparedVideo(player: VideoView) {
        runCatchingCancellable {
            Android17CompatPolicy.resolveAudioPreviewVisibilityError(Build.VERSION.SDK_INT, latestContentVisible)?.let {
                error = it; playing = false; return
            }
            val manager = audioManager
            if (manager != null && manager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                error = Android17CompatPolicy.formatAudioFocusDeniedMessage(Build.VERSION.SDK_INT)
                playing = false
                return
            }
            player.start()
            playing = true
            error = null
        }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "VIDEO_PREVIEW_START_FAIL", err.message.orEmpty().take(80))
            abandonFocus()
            error = err.message ?: "无法播放，请使用其他应用打开"
            playing = false
        }
    }
    fun stop() {
        restoreAfterCollapse = false; resumeAfterCollapse = false; collapsedPosition = 0
        preparing = false; pendingStartAfterPrepare = false
        runCatchingCancellable { view?.stopPlayback() }
        abandonFocus()
        ready = false; playing = false
    }
    DisposableEffect(preview.uri, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) stop() }
        lifecycle.addObserver(observer)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { stop() }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            stop()
            lifecycle.removeObserver(observer)
            runCatchingCancellable { context.unregisterReceiver(receiver) }
        }
    }
    LaunchedEffect(preparing) {
        if (preparing) {
            delay(15_000)
            if (preparing) {
                AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "VIDEO_PREVIEW_TIMEOUT", "VideoView prepare 超过 15s")
                stop()
                error = "视频准备超时，请检查文件权限后重试"
            }
        }
    }
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (preview.video) "视频预览 · 播放能力取决于设备解码器" else "音频预览 · 播放能力取决于设备解码器",
            style = GmoTypography.hint,
            color = gmo.textSecondary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoTonalButton(
                tone = GmoButtonTone.ACCENT_SOFT,
                colors = gmo,
                enabled = !preparing,
                onClick = {
                    error = null
                    val player = view ?: return@GmoTonalButton
                    when (resolveVideoPlayButtonAction(playing, preparing, ready)) {
                        VideoPlayButtonAction.IGNORE_PREPARING -> Unit
                        VideoPlayButtonAction.PAUSE -> {
                            runCatchingCancellable { player.pause() }
                            playing = false
                            abandonFocus()
                        }
                        VideoPlayButtonAction.START_READY -> startPreparedVideo(player)
                        VideoPlayButtonAction.PREPARE_AND_START -> {
                            preparing = true
                            pendingStartAfterPrepare = true
                            runCatchingCancellable {
                                player.setVideoURI(preview.uri)
                            }.onFailure { err ->
                                AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "VIDEO_PREVIEW_PLAY_FAIL", err.message.orEmpty().take(80))
                                error = err.message ?: "无法播放，请使用其他应用打开"
                                stop()
                            }
                        }
                    }
                }
            ) { Text(if (preparing) "加载中…" else if (playing) "暂停" else "播放") }
            GmoTonalButton(tone = GmoButtonTone.NEUTRAL, colors = gmo, onClick = { stop() }) { Text("停止") }
            GmoTextButton(
                contentColor = gmo.accentText,
                onClick = {
                    view?.let { player ->
                        runCatchingCancellable {
                            player.seekTo(MediaPreviewPolicy.computeVideoSeekTargetMs(player.currentPosition, player.duration, -10_000))
                        }
                    }
                },
                enabled = ready && !preparing
            ) { Text("后退10秒") }
            GmoTextButton(
                contentColor = gmo.accentText,
                onClick = {
                    view?.let { player ->
                        runCatchingCancellable {
                            player.seekTo(MediaPreviewPolicy.computeVideoSeekTargetMs(player.currentPosition, player.duration, 10_000))
                        }
                    }
                },
                enabled = ready && !preparing
            ) { Text("前进10秒") }
        }
        error?.let { Text(it, color = gmo.destructive, style = GmoTypography.hint) }
        LaunchedEffect(windowContentVisible, view) {
            val player = view ?: return@LaunchedEffect
            if (lastContentVisible != windowContentVisible) {
                lastContentVisible = windowContentVisible
                if (!windowContentVisible) {
                    if (!restoreAfterCollapse) {
                        restoreAfterCollapse = ready || playing || pendingStartAfterPrepare
                        collapsedPosition = runCatchingCancellable { player.currentPosition }.getOrDefault(0).coerceAtLeast(0)
                        resumeAfterCollapse = playing || pendingStartAfterPrepare
                    }
                    preparing = false; pendingStartAfterPrepare = false
                    runCatchingCancellable { player.pause() }
                    abandonFocus()
                    ready = false; playing = false
                    player.clearFocus()
                } else if (restoreAfterCollapse) {
                    preparing = true
                    runCatchingCancellable { player.setVideoURI(preview.uri) }.onFailure { err ->
                        AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "VIDEO_PREVIEW_RESTORE_FAIL", err.message.orEmpty().take(80))
                        error = "视频恢复失败，请重新播放"
                        stop()
                    }
                }
            }
        }
        key(preview.uri) {
            AndroidView(
                update = { player ->
                    player.visibility = if (windowContentVisible) android.view.View.VISIBLE else android.view.View.INVISIBLE
                },
                factory = { ctx ->
                    VideoView(ctx).apply {
                        view = this
                        setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
                        setOnPreparedListener {
                            preparing = false
                            if (!latestContentVisible) {
                                runCatchingCancellable { pause() }
                                abandonFocus()
                                ready = false; playing = false; pendingStartAfterPrepare = false
                            } else {
                                ready = true
                                val wasRestoring = restoreAfterCollapse
                                val wantStart = shouldStartPreparedVideo(
                                    windowContentVisible = latestContentVisible,
                                    restoreAfterCollapse = wasRestoring,
                                    resumeAfterCollapse = resumeAfterCollapse,
                                    pendingStartAfterPrepare = pendingStartAfterPrepare
                                )
                                restoreAfterCollapse = false
                                pendingStartAfterPrepare = false
                                if (wasRestoring) seekTo(collapsedPosition)
                                if (wantStart) {
                                    startPreparedVideo(this)
                                } else {
                                    runCatchingCancellable { pause() }
                                    playing = false
                                }
                            }
                        }
                        setOnCompletionListener {
                            playing = false
                            abandonFocus()
                        }
                        setOnErrorListener { _, what, extra ->
                            AppRuntimeLogStore.warn(RuntimeLogCategory.FILE, "VIDEO_PREVIEW_MEDIA_ERROR", "what=$what extra=$extra")
                            error = "设备无法解码此媒体，请使用其他应用打开"
                            stop()
                            true
                        }
                    }
                },
                onRelease = { released ->
                    released.setOnPreparedListener(null)
                    released.setOnCompletionListener(null)
                    released.setOnErrorListener(null)
                    runCatchingCancellable { released.stopPlayback() }
                    abandonFocus()
                    if (view === released) {
                        view = null; ready = false; preparing = false; pendingStartAfterPrepare = false; playing = false
                    }
                },
                modifier = (if (preview.video) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(160.dp))
                    .ownPanelScrollGestures(true)
            )
        }
    }
}
