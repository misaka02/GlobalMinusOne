package com.example.globalminusone.service.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.example.globalminusone.service.WidgetHostManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Coordinates overlay power-saving across panel expand/collapse and screen on/off:
 * pauses AppWidgetHost binder updates when idle or screen-off (keeping cached views intact)
 * and suspends decorative animators while the display is off.
 */
internal class OverlayPowerGuard(
    private val context: Context,
    private val scope: CoroutineScope,
    private val widgetHostManager: WidgetHostManager?,
    private val hasWidgets: () -> Boolean,
    private val onScreenInteractiveChanged: (Boolean) -> Unit,
    private val readScreenInteractive: () -> Boolean = {
        (context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive != false
    },
    private val onPauseWidgets: () -> Unit = { widgetHostManager?.pauseListening() },
    private val onStartWidgets: () -> Unit = { widgetHostManager?.startListening() },
    private val onScreenOff: () -> Unit = {},
    private val onUserPresent: () -> Unit = {}
) {
    private var panelExpanded = false
    private var screenInteractive = true
    private var receiverRegistered = false
    private var idlePauseJob: Job? = null
    private var resumeWidgetsJob: Job? = null

    val isScreenInteractive: Boolean
        get() = screenInteractive

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    idlePauseJob?.cancel()
                    idlePauseJob = null
                    resumeWidgetsJob?.cancel()
                    resumeWidgetsJob = null
                    onPauseWidgets()
                    onScreenInteractiveChanged(false)
                    onScreenOff()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenInteractive = true
                    onScreenInteractiveChanged(true)
                    if (panelExpanded && hasWidgets()) {
                        scheduleWidgetResume()
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    onScreenInteractiveChanged(true)
                    if (panelExpanded && hasWidgets()) {
                        scheduleWidgetResume()
                    }
                    onUserPresent()
                }
            }
        }
    }

    fun register() {
        screenInteractive = runCatching { readScreenInteractive() }.getOrDefault(true)
        if (!receiverRegistered) {
            receiverRegistered = runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                true
            }.getOrDefault(false)
            // Re-read after registration to close any screen-off race across listener setup.
            screenInteractive = runCatching { readScreenInteractive() }.getOrDefault(screenInteractive)
        }
        onScreenInteractiveChanged(screenInteractive)
        if (!screenInteractive) {
            idlePauseJob?.cancel()
            idlePauseJob = null
            resumeWidgetsJob?.cancel()
            resumeWidgetsJob = null
            onPauseWidgets()
        } else if (panelExpanded && hasWidgets()) {
            scheduleWidgetResume()
        }
    }

    fun onPanelExpandedChanged(expanded: Boolean) {
        panelExpanded = expanded
        idlePauseJob?.cancel()
        idlePauseJob = null
        if (expanded) {
            if (screenInteractive && hasWidgets()) {
                scheduleWidgetResume()
            }
        } else {
            resumeWidgetsJob?.cancel()
            resumeWidgetsJob = null
            idlePauseJob = scope.launch {
                delay(IDLE_WIDGET_PAUSE_DELAY_MS)
                if (!panelExpanded) onPauseWidgets()
            }
        }
    }

    fun syncWidgetPresence() {
        if (!hasWidgets()) {
            idlePauseJob?.cancel()
            idlePauseJob = null
            resumeWidgetsJob?.cancel()
            resumeWidgetsJob = null
            onPauseWidgets()
        } else if (panelExpanded && screenInteractive) {
            scheduleWidgetResume()
        }
    }

    private fun scheduleWidgetResume() {
        resumeWidgetsJob?.cancel()
        resumeWidgetsJob = scope.launch {
            delay(RESUME_WIDGET_DELAY_MS)
            if (panelExpanded && screenInteractive && hasWidgets()) {
                onStartWidgets()
            }
        }
    }

    fun destroy() {
        idlePauseJob?.cancel()
        idlePauseJob = null
        resumeWidgetsJob?.cancel()
        resumeWidgetsJob = null
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    private companion object {
        const val IDLE_WIDGET_PAUSE_DELAY_MS = 15_000L
        const val RESUME_WIDGET_DELAY_MS = 120L
    }
}
