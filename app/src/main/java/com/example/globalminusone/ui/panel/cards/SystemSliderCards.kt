package com.example.globalminusone.ui.panel.cards

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.contrastForegroundColor
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis

internal enum class SliderScrubPhase { WAITING, SCRUBBING, YIELDED }

/**
 * Axis-aware scrub arbiter shared by horizontal and vertical system sliders.
 * Never locks scrolling on DOWN: yields immediately when the user scrolls along the
 * cross axis (e.g. vertical page scroll over a horizontal volume bar) and prevents
 * short aborted cross-axis drags from tap-jumping the slider on finger lift.
 */
internal class SliderScrubTracker(
    private val isVertical: Boolean,
    touchSlopPx: Float,
    scrubSlopPx: Float
) {
    private val safeTouchSlop = touchSlopPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    private val safeScrubSlop = scrubSlopPx.takeIf { it.isFinite() && it >= 0f } ?: safeTouchSlop
    var phase: SliderScrubPhase = SliderScrubPhase.WAITING
        private set

    fun observeMove(dx: Float, dy: Float, isConsumed: Boolean): SliderScrubPhase {
        if (phase == SliderScrubPhase.YIELDED) return phase
        if (!dx.isFinite() || !dy.isFinite() || isConsumed) {
            phase = SliderScrubPhase.YIELDED
            return phase
        }
        if (phase == SliderScrubPhase.SCRUBBING) return phase
        val main = if (isVertical) abs(dy) else abs(dx)
        val cross = if (isVertical) abs(dx) else abs(dy)
        if (cross > safeTouchSlop && cross >= main) {
            phase = SliderScrubPhase.YIELDED
        } else if (main >= safeScrubSlop && main > cross * 1.25f) {
            phase = SliderScrubPhase.SCRUBBING
        }
        return phase
    }

    fun shouldTapJumpOnRelease(dx: Float, dy: Float, cancelled: Boolean): Boolean =
        phase == SliderScrubPhase.WAITING &&
            !cancelled &&
            dx.isFinite() &&
            dy.isFinite() &&
            hypot(dx, dy) <= safeTouchSlop
}

internal fun sanitizeSliderPercent(value: Float, fallback: Float = 0f): Float {
    val safeFallback = fallback.takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 0f
    return value.takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: safeFallback
}

internal fun resolveHorizontalSliderPercent(x: Float, trackWidthPx: Int, thumbRadiusPx: Float, fallback: Float = 0f): Float {
    if (!x.isFinite() || !thumbRadiusPx.isFinite() || trackWidthPx <= 0) return sanitizeSliderPercent(fallback)
    val safeRadius = thumbRadiusPx.coerceAtLeast(0f)
    val span = trackWidthPx - safeRadius * 2f
    if (span <= 0f) return sanitizeSliderPercent((x / trackWidthPx.toFloat()) * 100f, fallback)
    return sanitizeSliderPercent(((x - safeRadius) / span) * 100f, fallback)
}

internal const val SLIM_SYSTEM_SLIDER_TRACK_HEIGHT_DP: Int = GmoMetricsDp.SLIDER_TRACK_HEIGHT
internal const val SLIM_SYSTEM_SLIDER_THUMB_SIZE_DP: Int = GmoMetricsDp.SLIDER_THUMB_SIZE
internal const val VERTICAL_SYSTEM_SLIDER_SPLIT_MIN_HEIGHT_DP: Float = 96f

internal fun resolveVerticalSliderUseSplitLayout(maxHeightDp: Float): Boolean =
    maxHeightDp.isFinite() && maxHeightDp >= VERTICAL_SYSTEM_SLIDER_SPLIT_MIN_HEIGHT_DP

/**
 * Calibrates foreground color for compact vertical slider overlays against the active accent fill
 * instead of hardcoding `Color.White` (which loses contrast on lighter accents like Mist Blue/Amber).
 */
internal fun resolveVerticalSliderOverlayForeground(
    fraction: Float,
    threshold: Float,
    accentColor: Color,
    idleColor: Color
): Color = if (fraction.isFinite() && fraction > threshold) {
    contrastForegroundColor(accentColor)
} else {
    idleColor
}

internal fun resolveVerticalSliderPercent(y: Float, trackHeightPx: Int, fallback: Float = 0f): Float {
    if (!y.isFinite() || trackHeightPx <= 0) return sanitizeSliderPercent(fallback)
    return sanitizeSliderPercent((1f - (y / trackHeightPx.toFloat())) * 100f, fallback)
}

internal fun resolveVerticalSliderPercentWithInset(
    y: Float,
    trackHeightPx: Int,
    thumbRadiusPx: Float,
    fallback: Float = 0f
): Float {
    if (!y.isFinite() || !thumbRadiusPx.isFinite() || trackHeightPx <= 0) return sanitizeSliderPercent(fallback)
    val safeRadius = thumbRadiusPx.coerceAtLeast(0f)
    val span = trackHeightPx - safeRadius * 2f
    if (span <= 0f) return sanitizeSliderPercent((1f - (y / trackHeightPx.toFloat())) * 100f, fallback)
    return sanitizeSliderPercent((1f - ((y - safeRadius) / span)) * 100f, fallback)
}

internal fun <T> findTrackedSliderPointer(changes: List<T>, trackedId: Long, idOf: (T) -> Long): T? =
    changes.firstOrNull { idOf(it) == trackedId }

/**
 * Monotonic generation gate that cancels stale async slider commit callbacks when a newer
 * drag, gesture cancellation, panel collapse, lifecycle pause, or disposal occurs.
 */
internal class SliderCommitGate {
    var generation: Int = 0
        private set

    fun invalidate(): Int = ++generation

    fun beginCommit(): Int = ++generation

    fun isCurrent(expectedGeneration: Int): Boolean = expectedGeneration == generation
}

internal const val SLIDER_COMMIT_TIMEOUT_MS: Long = 2_500L
internal const val SLIDER_POST_COMMIT_SETTLE_MS: Long = 800L
internal const val BRIGHTNESS_COMMIT_TIMEOUT_MS: Long = SLIDER_COMMIT_TIMEOUT_MS
internal const val VOLUME_COMMIT_TIMEOUT_MS: Long = SLIDER_COMMIT_TIMEOUT_MS

internal data class BrightnessPostCommitValues(
    val sliderValue: Float,
    val lastAppliedPercent: Int
)

internal fun resolveBrightnessPostCommitValues(
    committedPercent: Int,
    succeeded: Boolean,
    externalPercent: Int?
): BrightnessPostCommitValues = if (succeeded) {
    val confirmed = committedPercent.coerceIn(0, 100)
    BrightnessPostCommitValues(sliderValue = confirmed.toFloat(), lastAppliedPercent = confirmed)
} else {
    val fallback = externalPercent?.coerceIn(0, 100)
    BrightnessPostCommitValues(sliderValue = fallback?.toFloat() ?: 0f, lastAppliedPercent = fallback ?: -1)
}

/**
 * Shared drag/commit lock for [BrightnessBarContent] and [VolumeBarContent] so stale external
 * emissions never bounce the thumb backward while an async system commit is in flight, while
 * self-healing via [timeoutCommit] if a platform callback is dropped and suppressing 1-frame stale
 * post-commit echo emissions via [shouldAcceptExternalUpdate].
 */
internal class SliderCommitSyncController {
    private val commitGate = SliderCommitGate()
    var adjusting: Boolean by mutableStateOf(false)
        private set
    var committing: Boolean by mutableStateOf(false)
        private set
    var activeCommitGeneration: Int? by mutableStateOf(null)
        private set
    var settleGuardGeneration: Int? by mutableStateOf(null)
        private set
    private var settledCommittedPercent: Int? = null
    private var settledStaleExternalPercent: Int? = null

    val shouldSyncExternal: Boolean
        get() = !adjusting && !committing

    private fun clearSettlementState() {
        settleGuardGeneration = null
        settledCommittedPercent = null
        settledStaleExternalPercent = null
    }

    fun beginDrag() {
        adjusting = true
        committing = false
        activeCommitGeneration = null
        clearSettlementState()
        commitGate.invalidate()
    }

    fun finishDrag(): Int? {
        val wasAdjusting = adjusting
        adjusting = false
        if (!wasAdjusting) return null
        committing = true
        clearSettlementState()
        val gen = commitGate.beginCommit()
        activeCommitGeneration = gen
        return gen
    }

    fun completeCommit(
        expectedGeneration: Int,
        confirmedPercent: Int? = null,
        staleExternalPercent: Int? = null
    ): Boolean {
        if (!commitGate.isCurrent(expectedGeneration) || adjusting) return false
        committing = false
        activeCommitGeneration = null
        if (confirmedPercent != null && staleExternalPercent != null && staleExternalPercent != confirmedPercent) {
            settledCommittedPercent = confirmedPercent.coerceIn(0, 100)
            settledStaleExternalPercent = staleExternalPercent.coerceIn(0, 100)
            settleGuardGeneration = expectedGeneration
        } else {
            clearSettlementState()
        }
        return true
    }

    fun shouldAcceptExternalUpdate(externalPercent: Int?): Boolean {
        if (!shouldSyncExternal) return false
        val committed = settledCommittedPercent ?: return true
        val staleBaseline = settledStaleExternalPercent
        if (externalPercent != null && staleBaseline != null && externalPercent == staleBaseline && externalPercent != committed) {
            return false
        }
        clearSettlementState()
        return true
    }

    fun clearSettlementGuard(expectedGeneration: Int? = null) {
        if (expectedGeneration == null || settleGuardGeneration == expectedGeneration) {
            clearSettlementState()
        }
    }

    fun timeoutCommit(expectedGeneration: Int): Boolean {
        if (!committing || !commitGate.isCurrent(expectedGeneration) || adjusting) return false
        committing = false
        activeCommitGeneration = null
        clearSettlementState()
        commitGate.invalidate()
        return true
    }

    fun resetExternal() {
        adjusting = false
        committing = false
        activeCommitGeneration = null
        clearSettlementState()
        commitGate.invalidate()
    }
}

internal typealias BrightnessCommitSyncController = SliderCommitSyncController

private fun runOnSliderMainThread(action: () -> Unit) {
    val mainLooper = Looper.getMainLooper()
    if (mainLooper == null || Looper.myLooper() == mainLooper) {
        action()
    } else {
        Handler(mainLooper).post(action)
    }
}

@Composable
internal fun BrightnessBarContent(
    control: BrightnessCardControl,
    panelExpansion: (Context) -> StateFlow<Boolean>,
    onBrightnessAdjusting: (Boolean) -> Unit,
    orientation: ComponentOrientation = ComponentOrientation.AUTO
) {
    val cardColors = LocalCardColors.current
    val actual by control.brightness.collectAsState()
    var brightness by remember { mutableFloatStateOf(actual.percent?.toFloat() ?: 0f) }
    var lastAppliedPercent by remember { mutableIntStateOf(actual.percent ?: -1) }
    val commitSync = remember { BrightnessCommitSyncController() }
    val brightnessInteraction = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val panelExpanded by remember(context) {
        panelExpansion(context)
    }.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnAdjusting by rememberUpdatedState(onBrightnessAdjusting)
    fun syncFromExternal(percent: Int? = control.brightness.value.percent) {
        brightness = percent?.toFloat() ?: 0f
        lastAppliedPercent = percent ?: -1
    }
    fun cancelBrightnessDrag() {
        commitSync.resetExternal()
        syncFromExternal()
        currentOnAdjusting(false)
        control.refreshBrightness()
    }
    LaunchedEffect(actual) {
        if (commitSync.shouldAcceptExternalUpdate(actual.percent)) {
            syncFromExternal(actual.percent)
        }
    }
    LaunchedEffect(commitSync.settleGuardGeneration) {
        val settleGen = commitSync.settleGuardGeneration ?: return@LaunchedEffect
        delay(SLIDER_POST_COMMIT_SETTLE_MS)
        commitSync.clearSettlementGuard(settleGen)
    }
    LaunchedEffect(commitSync.activeCommitGeneration) {
        val pendingGen = commitSync.activeCommitGeneration ?: return@LaunchedEffect
        delay(BRIGHTNESS_COMMIT_TIMEOUT_MS)
        if (commitSync.timeoutCommit(pendingGen)) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "BRIGHTNESS_COMMIT_TIMEOUT",
                "亮度异步提交超时未回调(${BRIGHTNESS_COMMIT_TIMEOUT_MS}ms)，已自动释放外部同步锁"
            )
            syncFromExternal()
            control.refreshBrightness()
        }
    }
    LaunchedEffect(brightnessInteraction) {
        brightnessInteraction.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel) {
                cancelBrightnessDrag()
            }
        }
    }
    LaunchedEffect(panelExpanded) {
        commitSync.resetExternal()
        syncFromExternal()
        currentOnAdjusting(false)
        if (panelExpanded) control.refreshBrightness()
    }
    LaunchedEffect(actual.canWrite) {
        if (!actual.canWrite) {
            commitSync.resetExternal()
            syncFromExternal(actual.percent)
            currentOnAdjusting(false)
        }
    }
    DisposableEffect(control, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_PAUSE) {
                commitSync.resetExternal()
                syncFromExternal()
                currentOnAdjusting(false)
                control.refreshBrightness()
            }
        }
        lifecycle.addObserver(observer)
        control.refreshBrightness()
        onDispose {
            commitSync.resetExternal()
            lifecycle.removeObserver(observer)
            currentOnAdjusting(false)
        }
    }

    // A disabled track used most of the row while hiding the reason in a tiny trailing button.
    // Keep the explanation itself as the explicit, full-row action within a normal 48dp card.
    if (!actual.canWrite) {
        val status = when {
            !actual.permitted -> "需修改系统设置权限"
            !actual.modeKnown -> "亮度模式未知"
            actual.percent == null -> "亮度范围未知"
            else -> "自动亮度 · 改为手动"
        }
        val compactVerticalStatus = when {
            !actual.permitted -> "授权设置"
            !actual.modeKnown -> "模式未知"
            actual.percent == null -> "范围未知"
            else -> "切手动"
        }
        val isEditMode = LocalIsEditMode.current
        val actionable = !isEditMode && (!actual.permitted || (actual.automatic && actual.percent != null))
        fun onAction() {
            if (isEditMode) return
            if (!actual.permitted) control.requestWriteSettingsPermission()
            else if (!control.useManualBrightness())
                Toast.makeText(context, "未切换亮度模式", Toast.LENGTH_SHORT).show()
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isVerticalPrompt = when (orientation) {
                ComponentOrientation.VERTICAL -> true
                ComponentOrientation.HORIZONTAL -> false
                ComponentOrientation.AUTO -> maxHeight > maxWidth * 1.15f
            }
            if (isVerticalPrompt) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp))
                        .then(if (actionable) Modifier.clickable(onClick = ::onAction) else Modifier)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Rounded.BrightnessMedium, contentDescription = "亮度", tint = cardColors.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = compactVerticalStatus,
                        color = if (actionable) cardColors.accent else cardColors.textPrimary,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.BrightnessMedium, contentDescription = "亮度", tint = cardColors.accent, modifier = Modifier.size(18.dp))
                    if (actionable) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = ::onAction)
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                status,
                                color = cardColors.textPrimary,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(status, color = cardColors.textPrimary, fontSize = 13.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
        return
    }

    SystemSliderRow(
            icon = Icons.Rounded.BrightnessMedium,
            title = "亮度",
            value = brightness,
            interactionSource = brightnessInteraction,
            onValueChange = {
                brightness = it
                commitSync.beginDrag()
                currentOnAdjusting(true)
                val targetPercent = it.roundToInt().coerceIn(0, 100)
                if (targetPercent != lastAppliedPercent) {
                    lastAppliedPercent = targetPercent
                    control.setBrightnessPercentAsync(targetPercent)
                }
            },
            onValueChangeFinished = {
                val finalPercent = brightness.roundToInt().coerceIn(0, 100)
                lastAppliedPercent = finalPercent
                val expectedGen = commitSync.finishDrag()
                currentOnAdjusting(false)
                if (expectedGen != null) {
                    control.commitBrightnessPercentAsync(finalPercent) { ok ->
                        runOnSliderMainThread {
                            val staleExternal = control.brightness.value.percent
                            if (commitSync.completeCommit(
                                    expectedGeneration = expectedGen,
                                    confirmedPercent = if (ok) finalPercent else null,
                                    staleExternalPercent = if (ok) staleExternal else null
                                )
                            ) {
                                val resolved = resolveBrightnessPostCommitValues(
                                    committedPercent = finalPercent,
                                    succeeded = ok,
                                    externalPercent = staleExternal
                                )
                                brightness = resolved.sliderValue
                                lastAppliedPercent = resolved.lastAppliedPercent
                                if (!ok) {
                                    Toast.makeText(context, "未修改亮度，请检查权限、模式与设备范围", Toast.LENGTH_SHORT).show()
                                    control.refreshBrightness()
                                }
                            }
                        }
                    }
                }
            },
            onValueChangeCancelled = ::cancelBrightnessDrag,
            orientation = orientation
    )
}

private fun registerVolumeChangedReceiver(
    context: Context,
    onChanged: () -> Unit
): () -> Unit {
    val receiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: android.content.Intent?) = onChanged()
    }
    val registered = runCatching {
        androidx.core.content.ContextCompat.registerReceiver(
            context, receiver,
            android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        true
    }.onFailure { failure ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            "VOLUME_RECEIVER_REGISTER_FAIL",
            "注册系统音量变化广播失败: ${failure.javaClass.simpleName}: ${failure.message.orEmpty()}"
        )
    }.getOrDefault(false)
    return {
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }.onFailure { failure ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "VOLUME_RECEIVER_UNREGISTER_FAIL",
                    "注销系统音量变化广播失败: ${failure.javaClass.simpleName}: ${failure.message.orEmpty()}"
                )
            }
        }
    }
}

@Composable
private fun VolumeBarLifecycleSync(
    context: Context,
    control: VolumeCardControl,
    panelExpanded: Boolean,
    volumeInteraction: MutableInteractionSource,
    isIdle: () -> Boolean,
    onResetForExternalEvent: (reload: Boolean) -> Unit,
    onExternalBroadcast: () -> Unit
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestIsIdle by rememberUpdatedState(isIdle)
    val latestReset by rememberUpdatedState(onResetForExternalEvent)
    val latestBroadcast by rememberUpdatedState(onExternalBroadcast)

    LaunchedEffect(control) {
        latestBroadcast()
    }
    LaunchedEffect(volumeInteraction) {
        volumeInteraction.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel) latestReset(true)
        }
    }
    LaunchedEffect(panelExpanded) {
        latestReset(panelExpanded)
    }
    DisposableEffect(context, control, lifecycle, panelExpanded) {
        if (!panelExpanded) {
            onDispose { latestReset(false) }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_PAUSE) {
                    latestReset(true)
                }
            }
            lifecycle.addObserver(observer)
            val unregisterReceiver = registerVolumeChangedReceiver(context) {
                if (latestIsIdle()) latestBroadcast()
            }
            onDispose {
                latestReset(false)
                lifecycle.removeObserver(observer)
                unregisterReceiver()
            }
        }
    }
}

@Composable
internal fun VolumeBarContent(
    control: VolumeCardControl,
    panelExpansion: (Context) -> StateFlow<Boolean>,
    orientation: ComponentOrientation = ComponentOrientation.AUTO
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val panelExpanded by remember(context) {
        panelExpansion(context)
    }.collectAsState()
    var volume by remember { mutableFloatStateOf(0f) }
    val commitSync = remember { SliderCommitSyncController() }
    var lastAppliedPercent by remember { mutableIntStateOf(-1) }
    var lastExternalPercent by remember { mutableStateOf<Int?>(null) }
    var readJob by remember { mutableStateOf<Job?>(null) }
    val volumeInteraction = remember { MutableInteractionSource() }

    fun cancelPendingRead() {
        readJob?.cancel()
        readJob = null
    }

    fun readCurrentVolume() {
        cancelPendingRead()
        readJob = scope.launch {
            val current = withContext(Dispatchers.IO) { control.getMediaVolumePercent() }
            if (commitSync.shouldAcceptExternalUpdate(current)) {
                volume = current.toFloat()
                lastAppliedPercent = current
                lastExternalPercent = current
            }
        }
    }

    VolumeCommitWatchers(
        commitSync = commitSync,
        onTimeout = ::readCurrentVolume
    )

    VolumeBarLifecycleSync(
        context = context,
        control = control,
        panelExpanded = panelExpanded,
        volumeInteraction = volumeInteraction,
        isIdle = { commitSync.shouldSyncExternal },
        onResetForExternalEvent = { reload ->
            commitSync.resetExternal()
            if (reload) readCurrentVolume() else cancelPendingRead()
        },
        onExternalBroadcast = ::readCurrentVolume
    )

    SystemSliderRow(
        icon = Icons.Rounded.VolumeUp,
        title = "音量",
        value = volume,
        interactionSource = volumeInteraction,
        onIconClick = { control.openSystemVolumePanel() },
        onValueChange = {
            cancelPendingRead()
            commitSync.beginDrag()
            volume = it
            val targetPercent = it.roundToInt().coerceIn(0, 100)
            if (targetPercent != lastAppliedPercent) {
                lastAppliedPercent = targetPercent
                control.setMediaVolumePercentAsync(targetPercent)
            }
        },
        onValueChangeFinished = {
            cancelPendingRead()
            val finalPercent = volume.roundToInt().coerceIn(0, 100)
            val staleExternal = lastExternalPercent
            lastAppliedPercent = finalPercent
            val expectedGen = commitSync.finishDrag() ?: return@SystemSliderRow
            control.commitMediaVolumePercentAsync(finalPercent) { result ->
                runOnSliderMainThread {
                    val committed = result.actualPercent.coerceIn(0, 100)
                    val completed = commitSync.completeCommit(
                        expectedGeneration = expectedGen,
                        confirmedPercent = if (result.succeeded) committed else null,
                        staleExternalPercent = if (result.succeeded) staleExternal else null
                    )
                    if (!completed) return@runOnSliderMainThread
                    volume = committed.toFloat()
                    lastAppliedPercent = committed
                    if (result.succeeded) lastExternalPercent = committed
                    if (!result.succeeded && result.reason.isNotBlank()) {
                        Toast.makeText(context, result.reason, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        },
        onValueChangeCancelled = {
            commitSync.resetExternal()
            readCurrentVolume()
        },
        orientation = orientation
    )
}

@Composable
private fun VolumeCommitWatchers(
    commitSync: SliderCommitSyncController,
    onTimeout: () -> Unit
) {
    val latestOnTimeout by rememberUpdatedState(onTimeout)
    LaunchedEffect(commitSync.settleGuardGeneration) {
        val settleGen = commitSync.settleGuardGeneration ?: return@LaunchedEffect
        delay(SLIDER_POST_COMMIT_SETTLE_MS)
        commitSync.clearSettlementGuard(settleGen)
    }
    LaunchedEffect(commitSync.activeCommitGeneration) {
        val pendingGen = commitSync.activeCommitGeneration ?: return@LaunchedEffect
        delay(VOLUME_COMMIT_TIMEOUT_MS)
        if (commitSync.timeoutCommit(pendingGen)) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "VOLUME_COMMIT_TIMEOUT",
                "音量异步提交超时未回调(${VOLUME_COMMIT_TIMEOUT_MS}ms)，已自动释放外部同步锁"
            )
            latestOnTimeout()
        }
    }
}

internal class SliderScrubSession(
    private val axis: PanelGestureAxis,
    private val ownership: com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership,
    private val sliderOwner: Any,
    private val interactionSource: MutableInteractionSource,
    private val percentAt: (Offset) -> Float,
    private val onChange: (Float) -> Unit,
    private val onFinished: () -> Unit,
    private val onCancelled: () -> Unit = {},
    private val onDragActiveChange: (Boolean) -> Unit = {}
) {
    private var activeDrag: DragInteraction.Start? = null

    fun onScrubStarted(position: Offset) {
        ownership.acquire(sliderOwner, axis)
        val startEvt = DragInteraction.Start()
        activeDrag = startEvt
        interactionSource.tryEmit(startEvt)
        onDragActiveChange(true)
        onChange(percentAt(position))
    }

    fun onScrubMoved(position: Offset, moved: Boolean) {
        if (moved) onChange(percentAt(position))
    }

    fun onReleased(
        tracker: SliderScrubTracker,
        pointer: androidx.compose.ui.input.pointer.PointerInputChange,
        dx: Float,
        dy: Float
    ) {
        val cancelled = pointer.isConsumed
        if (tracker.phase == SliderScrubPhase.SCRUBBING && !cancelled) {
            pointer.consume()
            activeDrag?.let { interactionSource.tryEmit(DragInteraction.Stop(it)) }
            activeDrag = null
            onDragActiveChange(false)
            onFinished()
        } else if (tracker.shouldTapJumpOnRelease(dx, dy, cancelled)) {
            pointer.consume()
            onChange(percentAt(pointer.position))
            onFinished()
        }
    }

    fun onMove(
        tracker: SliderScrubTracker,
        pointer: androidx.compose.ui.input.pointer.PointerInputChange,
        dx: Float,
        dy: Float
    ): Boolean {
        val prevPhase = tracker.phase
        return when (tracker.observeMove(dx, dy, pointer.isConsumed)) {
            SliderScrubPhase.YIELDED -> false
            SliderScrubPhase.SCRUBBING -> {
                if (prevPhase != SliderScrubPhase.SCRUBBING) {
                    onScrubStarted(pointer.position)
                } else {
                    onScrubMoved(pointer.position, pointer.positionChange() != Offset.Zero)
                }
                pointer.consume()
                true
            }
            SliderScrubPhase.WAITING -> true
        }
    }

    fun cleanup() {
        ownership.release(sliderOwner)
        val pendingDrag = activeDrag
        activeDrag = null
        onDragActiveChange(false)
        if (pendingDrag != null) {
            interactionSource.tryEmit(DragInteraction.Cancel(pendingDrag))
            onCancelled()
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.trackSliderScrubGesture(
    isVertical: Boolean,
    minScrubSlopPx: Float,
    scrubSlopTouchSlopFactor: Float,
    session: SliderScrubSession
) {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (!down.position.x.isFinite() || !down.position.y.isFinite()) return

    val touchSlop = viewConfiguration.touchSlop
    val tracker = SliderScrubTracker(
        isVertical = isVertical,
        touchSlopPx = touchSlop,
        scrubSlopPx = maxOf(minScrubSlopPx, touchSlop * scrubSlopTouchSlopFactor)
    )
    val startX = down.position.x
    val startY = down.position.y
    try {
        while (true) {
            val event = awaitPointerEvent()
            val pointer = findTrackedSliderPointer(event.changes, down.id.value) { it.id.value } ?: break
            if (!pointer.position.x.isFinite() || !pointer.position.y.isFinite()) break
            val dx = pointer.position.x - startX
            val dy = pointer.position.y - startY
            if (!pointer.pressed) {
                session.onReleased(tracker, pointer, dx, dy)
                break
            }
            if (!session.onMove(tracker, pointer, dx, dy)) break
        }
    } finally {
        session.cleanup()
    }
}

@Composable
private fun Modifier.systemSliderScrubInput(
    enabled: Boolean,
    title: String,
    isVertical: Boolean,
    ownership: com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership,
    sliderOwner: Any,
    interactionSource: MutableInteractionSource,
    minScrubSlopPx: Float,
    scrubSlopTouchSlopFactor: Float,
    percentAt: (Offset) -> Float,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
    onCancelled: () -> Unit = {},
    onDragActiveChange: (Boolean) -> Unit = {}
): Modifier {
    if (!enabled) return this
    val latestPercentAt by rememberUpdatedState(percentAt)
    val latestOnChange by rememberUpdatedState(onChange)
    val latestOnFinished by rememberUpdatedState(onFinished)
    val latestOnCancelled by rememberUpdatedState(onCancelled)
    val latestOnDragActive by rememberUpdatedState(onDragActiveChange)
    val axis = if (isVertical) PanelGestureAxis.Vertical else PanelGestureAxis.Horizontal
    return pointerInput(title, isVertical, ownership, sliderOwner) {
        awaitEachGesture {
            val session = SliderScrubSession(
                axis = axis,
                ownership = ownership,
                sliderOwner = sliderOwner,
                interactionSource = interactionSource,
                percentAt = { latestPercentAt(it) },
                onChange = { latestOnChange(it) },
                onFinished = { latestOnFinished() },
                onCancelled = { latestOnCancelled() },
                onDragActiveChange = { latestOnDragActive(it) }
            )
            trackSliderScrubGesture(isVertical, minScrubSlopPx, scrubSlopTouchSlopFactor, session)
        }
    }
}

@Composable
private fun SystemSliderRow(
    icon: ImageVector,
    title: String,
    value: Float,
    interactionSource: MutableInteractionSource,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onValueChangeCancelled: () -> Unit = {},
    orientation: ComponentOrientation = ComponentOrientation.AUTO,
    onIconClick: (() -> Unit)? = null
) {
    val cardColors = LocalCardColors.current
    val isEditMode = LocalIsEditMode.current
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val safeValue = sanitizeSliderPercent(value)
    val latestValue by rememberUpdatedState(safeValue)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    val latestOnCancelled by rememberUpdatedState(onValueChangeCancelled)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isVertical = when (orientation) {
            ComponentOrientation.VERTICAL -> true
            ComponentOrientation.HORIZONTAL -> false
            ComponentOrientation.AUTO -> maxHeight > maxWidth * 1.15f
        }
        if (isVertical) {
            VerticalSystemSliderPill(
                icon, title, safeValue, isEditMode, interactionSource,
                latestOnChange, latestOnFinished, latestOnCancelled, onIconClick
            )
            return@BoxWithConstraints
        }
        val ownership = LocalPanelGestureOwnership.current
        val sliderOwner = remember { Any() }
        DisposableEffect(ownership, sliderOwner, isEditMode) { onDispose { ownership.release(sliderOwner) } }
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp)
        ) {
        val availableRowWidth = this@BoxWithConstraints.maxWidth
        // At narrow widths or large font scales the icon identifies the control; preserve
        // the readable percentage and useful track length instead of squeezing an 11sp label.
        val compact = availableRowWidth < (240f * fontScale).dp
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            val iconClickable = !isEditMode && onIconClick != null
            Box(
                modifier = if (iconClickable) {
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onIconClick!!)
                } else {
                    Modifier.size(24.dp)
                },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = cardColors.accent,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (compact) "${safeValue.roundToInt()}%" else "$title ${safeValue.roundToInt()}%",
                color = cardColors.textPrimary,
                style = GmoTypography.numericValue,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = availableRowWidth * 0.42f)
            )
            Spacer(Modifier.width(8.dp))
            var trackWidthPx by remember { mutableIntStateOf(0) }
            var scrubbing by remember { mutableStateOf(false) }
            val thumbRadiusPx = with(density) { (SLIM_SYSTEM_SLIDER_THUMB_SIZE_DP.dp / 2).toPx() }
            val trackHeightPx = with(density) { SLIM_SYSTEM_SLIDER_TRACK_HEIGHT_DP.dp.toPx() }
            val ringWidthPx = with(density) { 2.dp.toPx() }
            val haloExpandPx = with(density) { 5.dp.toPx() }
            val minScrubSlopPx = with(density) { 6.dp.toPx() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .onSizeChanged { trackWidthPx = it.width }
                    .semantics {
                        contentDescription = title
                        stateDescription = "${safeValue.roundToInt()}%"
                        progressBarRangeInfo = ProgressBarRangeInfo(safeValue, 0f..100f)
                        if (!isEditMode) setProgress { requested ->
                            val target = sanitizeSliderPercent(requested, fallback = latestValue)
                            latestOnChange(target)
                            latestOnFinished()
                            true
                        }
                    }
                    .systemSliderScrubInput(
                        enabled = !isEditMode,
                        title = title,
                        isVertical = false,
                        ownership = ownership,
                        sliderOwner = sliderOwner,
                        interactionSource = interactionSource,
                        minScrubSlopPx = minScrubSlopPx,
                        scrubSlopTouchSlopFactor = 0.75f,
                        percentAt = { pos -> resolveHorizontalSliderPercent(pos.x, trackWidthPx, thumbRadiusPx, fallback = latestValue) },
                        onChange = latestOnChange,
                        onFinished = latestOnFinished,
                        onCancelled = latestOnCancelled,
                        onDragActiveChange = { scrubbing = it }
                    ),
                contentAlignment = Alignment.Center
            ) {
                val fraction = (safeValue / 100f).coerceIn(0f, 1f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val centerY = size.height / 2f
                    val trackStart = thumbRadiusPx
                    val trackEnd = (size.width - thumbRadiusPx).coerceAtLeast(trackStart)
                    val usableWidth = (trackEnd - trackStart).coerceAtLeast(0f)
                    val thumbCenterX = trackStart + usableWidth * fraction
                    val corner = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)

                    drawRoundRect(
                        color = cardColors.trackColor,
                        topLeft = Offset(trackStart, centerY - trackHeightPx / 2f),
                        size = Size(usableWidth, trackHeightPx),
                        cornerRadius = corner
                    )
                    if (thumbCenterX > trackStart) {
                        drawRoundRect(
                            color = cardColors.accent,
                            topLeft = Offset(trackStart, centerY - trackHeightPx / 2f),
                            size = Size(thumbCenterX - trackStart, trackHeightPx),
                            cornerRadius = corner
                        )
                    }
                    if (scrubbing) {
                        drawCircle(
                            color = cardColors.accent.copy(alpha = 0.20f),
                            radius = thumbRadiusPx + haloExpandPx,
                            center = Offset(thumbCenterX, centerY)
                        )
                    }
                    val activeRadius = if (scrubbing) thumbRadiusPx * 1.08f else thumbRadiusPx
                    drawCircle(
                        color = Color.White,
                        radius = activeRadius - ringWidthPx / 2f,
                        center = Offset(thumbCenterX, centerY)
                    )
                    drawCircle(
                        color = cardColors.accent,
                        radius = activeRadius - ringWidthPx / 2f,
                        center = Offset(thumbCenterX, centerY),
                        style = Stroke(width = ringWidthPx)
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun VerticalSystemSliderPill(
    icon: ImageVector,
    title: String,
    value: Float,
    isEditMode: Boolean,
    interactionSource: MutableInteractionSource,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onValueChangeCancelled: () -> Unit = {},
    onIconClick: (() -> Unit)? = null
) {
    val cardColors = LocalCardColors.current
    val density = LocalDensity.current
    val safeValue = sanitizeSliderPercent(value)
    val latestValue by rememberUpdatedState(safeValue)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    val latestOnCancelled by rememberUpdatedState(onValueChangeCancelled)
    val fraction = (safeValue / 100f).coerceIn(0f, 1f)

    val ownership = LocalPanelGestureOwnership.current
    val sliderOwner = remember { Any() }
    DisposableEffect(ownership, sliderOwner, isEditMode) { onDispose { ownership.release(sliderOwner) } }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        val useSplitLayout = resolveVerticalSliderUseSplitLayout(maxHeight.value)
        val minScrubSlopPx = with(density) { 6.dp.toPx() }
        val thumbRadiusPx = with(density) { (SLIM_SYSTEM_SLIDER_THUMB_SIZE_DP.dp / 2).toPx() }
        val trackWidthVisualPx = with(density) { 6.dp.toPx() }
        val ringWidthPx = with(density) { 2.dp.toPx() }
        val haloExpandPx = with(density) { 5.dp.toPx() }
        var trackHeightPx by remember { mutableIntStateOf(0) }
        var scrubbing by remember { mutableStateOf(false) }

        if (useSplitLayout) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${safeValue.roundToInt()}%",
                    color = cardColors.textPrimary,
                    style = GmoTypography.numericValueCompact,
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .onSizeChanged { trackHeightPx = it.height }
                        .semantics {
                            contentDescription = "$title 竖排"
                            stateDescription = "${safeValue.roundToInt()}%"
                            progressBarRangeInfo = ProgressBarRangeInfo(safeValue, 0f..100f)
                            if (!isEditMode) setProgress { requested ->
                                latestOnChange(sanitizeSliderPercent(requested, fallback = latestValue))
                                latestOnFinished()
                                true
                            }
                        }
                        .systemSliderScrubInput(
                            enabled = !isEditMode,
                            title = title,
                            isVertical = true,
                            ownership = ownership,
                            sliderOwner = sliderOwner,
                            interactionSource = interactionSource,
                            minScrubSlopPx = minScrubSlopPx,
                            scrubSlopTouchSlopFactor = 1f,
                            percentAt = { pos ->
                                resolveVerticalSliderPercentWithInset(pos.y, trackHeightPx, thumbRadiusPx, fallback = latestValue)
                            },
                            onChange = latestOnChange,
                            onFinished = latestOnFinished,
                            onCancelled = latestOnCancelled,
                            onDragActiveChange = { scrubbing = it }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val centerX = size.width / 2f
                        val trackTop = thumbRadiusPx
                        val trackBottom = (size.height - thumbRadiusPx).coerceAtLeast(trackTop)
                        val usableHeight = (trackBottom - trackTop).coerceAtLeast(0f)
                        val thumbCenterY = trackBottom - usableHeight * fraction
                        val corner = CornerRadius(trackWidthVisualPx / 2f, trackWidthVisualPx / 2f)

                        drawRoundRect(
                            color = cardColors.trackColor,
                            topLeft = Offset(centerX - trackWidthVisualPx / 2f, trackTop),
                            size = Size(trackWidthVisualPx, usableHeight),
                            cornerRadius = corner
                        )
                        if (trackBottom > thumbCenterY) {
                            drawRoundRect(
                                color = cardColors.accent,
                                topLeft = Offset(centerX - trackWidthVisualPx / 2f, thumbCenterY),
                                size = Size(trackWidthVisualPx, trackBottom - thumbCenterY),
                                cornerRadius = corner
                            )
                        }
                        if (scrubbing) {
                            drawCircle(
                                color = cardColors.accent.copy(alpha = 0.20f),
                                radius = thumbRadiusPx + haloExpandPx,
                                center = Offset(centerX, thumbCenterY)
                            )
                        }
                        val activeRadius = if (scrubbing) thumbRadiusPx * 1.08f else thumbRadiusPx
                        drawCircle(
                            color = Color.White,
                            radius = activeRadius - ringWidthPx / 2f,
                            center = Offset(centerX, thumbCenterY)
                        )
                        drawCircle(
                            color = cardColors.accent,
                            radius = activeRadius - ringWidthPx / 2f,
                            center = Offset(centerX, thumbCenterY),
                            style = Stroke(width = ringWidthPx)
                        )
                    }
                }
                val iconClickable = !isEditMode && onIconClick != null
                Box(
                    modifier = if (iconClickable) {
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onIconClick!!)
                    } else {
                        Modifier.size(24.dp)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = cardColors.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            return@BoxWithConstraints
        }

        val pillWidth = minOf(maxWidth, 64.dp).coerceAtLeast(30.dp)
        Box(
            modifier = Modifier
                .width(pillWidth)
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp))
                .onSizeChanged { trackHeightPx = it.height }
                .semantics {
                    contentDescription = "$title 竖排"
                    stateDescription = "${safeValue.roundToInt()}%"
                    progressBarRangeInfo = ProgressBarRangeInfo(safeValue, 0f..100f)
                    if (!isEditMode) setProgress { requested ->
                        latestOnChange(sanitizeSliderPercent(requested, fallback = latestValue))
                        latestOnFinished()
                        true
                    }
                }
                .systemSliderScrubInput(
                    enabled = !isEditMode,
                    title = title,
                    isVertical = true,
                    ownership = ownership,
                    sliderOwner = sliderOwner,
                    interactionSource = interactionSource,
                    minScrubSlopPx = minScrubSlopPx,
                    scrubSlopTouchSlopFactor = 1f,
                    percentAt = { pos -> resolveVerticalSliderPercent(pos.y, trackHeightPx, fallback = latestValue) },
                    onChange = latestOnChange,
                    onFinished = latestOnFinished,
                    onCancelled = latestOnCancelled
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRoundRect(
                    color = cardColors.trackColor,
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                )
                val fillH = (size.height * fraction).coerceIn(0f, size.height)
                if (fillH > 0.5f) {
                    drawRoundRect(
                        color = cardColors.accent,
                        topLeft = Offset(0f, size.height - fillH),
                        size = Size(size.width, fillH),
                        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 6.dp, horizontal = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${safeValue.roundToInt()}%",
                    color = resolveVerticalSliderOverlayForeground(fraction, 0.86f, cardColors.accent, cardColors.textPrimary),
                    style = GmoTypography.numericValueCompact,
                    maxLines = 1
                )
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = resolveVerticalSliderOverlayForeground(fraction, 0.22f, cardColors.accent, cardColors.textSecondary),
                    modifier = if (!isEditMode && onIconClick != null) {
                        Modifier.size(18.dp).clickable(onClick = onIconClick)
                    } else Modifier.size(18.dp)
                )
            }
        }
    }
}
