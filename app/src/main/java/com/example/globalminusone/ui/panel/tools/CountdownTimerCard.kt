package com.example.globalminusone.ui.panel.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.CountdownTimerController
import com.example.globalminusone.data.policy.CountdownTimerScheduler
import com.example.globalminusone.data.policy.GlobalCountdownTimer
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.panel.cards.LocalIsEditMode
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private val COUNTDOWN_PRESETS_MIN = listOf(1, 3, 5, 15, 25)
private val countdownRuntimeInitialized = AtomicBoolean(false)

internal fun initGlobalCountdownTimerRuntime(context: Context) {
    if (!countdownRuntimeInitialized.compareAndSet(false, true)) return
    val appCtx = context.applicationContext ?: context
    val mainHandler = Handler(Looper.getMainLooper())
    val scheduler = object : CountdownTimerScheduler {
        private var dueRunnable: Runnable? = null
        private var screenOnRegistered = false
        private val screenOnReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                GlobalCountdownTimer.controller.refresh()
            }
        }

        override fun schedule(delayMs: Long, onDue: () -> Unit) {
            mainHandler.post {
                dueRunnable?.let { mainHandler.removeCallbacks(it) }
                if (!screenOnRegistered) {
                    screenOnRegistered = runCatching {
                        ContextCompat.registerReceiver(
                            appCtx,
                            screenOnReceiver,
                            IntentFilter(Intent.ACTION_SCREEN_ON),
                            ContextCompat.RECEIVER_NOT_EXPORTED
                        )
                        true
                    }.getOrDefault(false)
                }
                val runnable = Runnable { onDue() }
                dueRunnable = runnable
                mainHandler.postDelayed(runnable, delayMs.coerceAtLeast(1L))
            }
        }

        override fun cancel() {
            mainHandler.post {
                dueRunnable?.let { mainHandler.removeCallbacks(it) }
                dueRunnable = null
                if (screenOnRegistered) {
                    screenOnRegistered = false
                    runCatching { appCtx.unregisterReceiver(screenOnReceiver) }
                }
            }
        }
    }
    GlobalCountdownTimer.controller.setOnFinishedListener {
        mainHandler.post {
            Toast.makeText(appCtx, "倒计时结束", Toast.LENGTH_SHORT).show()
        }
        true
    }
    GlobalCountdownTimer.controller.setScheduler(scheduler)
}

internal fun resolveCountdownTickDelayMs(running: Boolean, expanded: Boolean, remainingMs: Long): Long? = when {
    !running -> null
    expanded -> 400L
    remainingMs > 0L -> remainingMs.coerceAtLeast(50L)
    else -> 0L
}

@Composable
private fun CountdownTickEffects(
    controller: CountdownTimerController,
    running: Boolean,
    endElapsedMs: Long,
    isExpanded: Boolean
) {
    LaunchedEffect(isExpanded) { if (isExpanded) controller.refresh() }
    LaunchedEffect(running, endElapsedMs, isExpanded) {
        if (!running) return@LaunchedEffect
        if (isExpanded) {
            while (true) {
                controller.refresh()
                val nextDelay = resolveCountdownTickDelayMs(
                    running = controller.state.value.running,
                    expanded = true,
                    remainingMs = controller.state.value.remainingMs
                ) ?: break
                delay(nextDelay)
            }
        } else {
            val waitMs = resolveCountdownTickDelayMs(
                running = true,
                expanded = false,
                remainingMs = controller.state.value.remainingMs
            ) ?: return@LaunchedEffect
            if (waitMs > 0L) delay(waitMs)
            controller.refresh()
        }
    }
}

@Composable
internal fun CountdownTimerCardContent(expandedState: (() -> StateFlow<Boolean>)? = null) {
    val context = LocalContext.current
    val palette = LocalCardColors.current
    val controller = GlobalCountdownTimer.controller
    LaunchedEffect(context) { initGlobalCountdownTimerRuntime(context) }
    val timerState by controller.state.collectAsState()
    val isExpanded = if (expandedState != null) expandedState().collectAsState().value else true
    var confirmResetRunning by remember { mutableStateOf(false) }

    CountdownTickEffects(controller, timerState.running, timerState.endElapsedMs, isExpanded)
    LaunchedEffect(timerState.finished) {
        if (timerState.finished) { Toast.makeText(context, "倒计时结束", Toast.LENGTH_SHORT).show(); controller.clearFinishedFlag() }
    }
    val progress = if (timerState.durationMs > 0L) (timerState.remainingMs.toFloat() / timerState.durationMs).coerceIn(0f, 1f) else 0f
    Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = CountdownTimerController.formatCountdown(timerState.remainingMs),
                color = palette.textPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            CountdownActionButtons(
                running = timerState.running,
                accent = palette.accent,
                textPrimary = palette.textPrimary,
                onAdjustMinus = { controller.adjustSeconds(-60) },
                onAdjustPlus = { controller.adjustSeconds(60) },
                onToggleRun = { if (timerState.running) controller.pause() else controller.startOrResume() },
                onReset = {
                    if (timerState.running) confirmResetRunning = true
                    else controller.reset()
                }
            )
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
            color = palette.accent,
            trackColor = palette.textPrimary.copy(alpha = 0.12f)
        )
        CountdownPresetsRow(
            durationMs = timerState.durationMs,
            accent = palette.accent,
            textPrimary = palette.textPrimary,
            onSelectMinutes = { controller.selectPresetSeconds(it * 60) }
        )
    }
    if (confirmResetRunning) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "重置运行中的倒计时？",
                message = "倒计时正在进行中（剩余 ${CountdownTimerController.formatCountdown(timerState.remainingMs)}），确定要重置吗？",
                confirmLabel = "确认重置",
                destructive = true,
                onConfirm = { controller.reset() }
            ),
            onDismiss = { confirmResetRunning = false }
        )
    }
}

@Composable
private fun CountdownPresetsRow(
    durationMs: Long,
    accent: Color,
    textPrimary: Color,
    onSelectMinutes: (Int) -> Unit
) {
    val scroll = rememberScrollState()
    val scrollEnabled = shouldEnableChildHorizontalScroll(!LocalIsEditMode.current, scroll.maxValue)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .ownPanelScrollGestures(scrollEnabled, axis = PanelGestureAxis.Horizontal)
            .horizontalScroll(scroll, enabled = scrollEnabled),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        COUNTDOWN_PRESETS_MIN.forEach { mins ->
            val selected = durationMs == mins * 60_000L
            val bg = if (selected) accent.copy(alpha = 0.2f) else textPrimary.copy(alpha = 0.08f)
            val border = if (selected) accent else textPrimary.copy(alpha = 0.16f)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg)
                    .border(0.6.dp, border, RoundedCornerShape(8.dp))
                    .clickable { onSelectMinutes(mins) }
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${mins}分",
                    color = if (selected) accent else textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CountdownActionButtons(
    running: Boolean,
    accent: Color,
    textPrimary: Color,
    onAdjustMinus: () -> Unit,
    onAdjustPlus: () -> Unit,
    onToggleRun: () -> Unit,
    onReset: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        CountdownSmallBtn("-1m", textPrimary.copy(alpha = 0.08f), textPrimary, onAdjustMinus)
        CountdownSmallBtn("+1m", textPrimary.copy(alpha = 0.08f), textPrimary, onAdjustPlus)
        CountdownSmallBtn(
            label = if (running) "暂停" else "开始",
            bg = accent.copy(alpha = 0.88f),
            fg = Color.White,
            onClick = onToggleRun
        )
        CountdownSmallBtn("重置", textPrimary.copy(alpha = 0.08f), textPrimary, onReset)
    }
}

@NonRestartableComposable
@Composable
private fun CountdownSmallBtn(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
