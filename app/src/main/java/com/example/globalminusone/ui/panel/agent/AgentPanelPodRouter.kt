package com.example.globalminusone.ui.panel.agent

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntRect
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.data.policy.resolveKeyboardCardColors
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.agent.POD_TARGET_BROWSER
import com.example.globalminusone.system.agent.POD_TARGET_BROWSER_PREFIX
import com.example.globalminusone.system.agent.POD_TARGET_FILE_BROWSER
import com.example.globalminusone.system.agent.POD_TARGET_MONITOR
import com.example.globalminusone.system.agent.POD_TARGET_STASH
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelActions
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.rememberClipboardTextAccess
import com.example.globalminusone.ui.panel.keyboard.FloatingPodKind
import com.example.globalminusone.ui.panel.keyboard.FunctionalPodOverlayState
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.LocalKeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.LocalPanelActiveSide
import com.example.globalminusone.ui.panel.tools.LiveSystemMonitorPod
import com.example.globalminusone.ui.panel.tools.TransferStashCardContent

@Composable
internal fun rememberAgentPanelPodLauncher(
    repository: MinusOneRepository,
    onClosePanel: () -> Unit,
    onBeforeOpenPod: () -> Unit = {}
): (String) -> Boolean {
    val context = LocalContext.current
    val overlayHost = LocalKeyboardCandidateOverlayHost.current
    val panelActions = LocalPanelActions.current
    val palette = LocalPanelPalette.current
    val activeSide = LocalPanelActiveSide.current
    val ownerToken = remember { Any() }
    val latestClosePanel by rememberUpdatedState(onClosePanel)
    val latestBeforeOpen by rememberUpdatedState(onBeforeOpenPod)
    val latestActions by rememberUpdatedState(panelActions)
    val latestPalette by rememberUpdatedState(palette)
    return remember(context, overlayHost, repository, activeSide, ownerToken) {
        { target ->
            dispatchAgentPanelPodTarget(
                context = context,
                repository = repository,
                overlayHost = overlayHost,
                panelActions = latestActions,
                palette = latestPalette,
                activeSide = activeSide,
                ownerToken = ownerToken,
                target = target,
                onBeforeOpenPod = latestBeforeOpen,
                onClosePanel = latestClosePanel
            )
        }
    }
}

@Suppress("LongParameterList")
internal fun dispatchAgentPanelPodTarget(
    context: Context,
    repository: MinusOneRepository,
    overlayHost: KeyboardCandidateOverlayHost?,
    panelActions: PanelActions,
    palette: PanelPalette,
    activeSide: TriggerSide,
    ownerToken: Any,
    target: String,
    onBeforeOpenPod: () -> Unit,
    onClosePanel: () -> Unit
): Boolean {
    val clean = target.trim()
    val openBrowser = panelActions.openBrowser
    return when {
        clean == POD_TARGET_BROWSER && openBrowser != null -> {
            postOnMainThread { onBeforeOpenPod(); openBrowser() }
            true
        }
        clean.startsWith(POD_TARGET_BROWSER_PREFIX) && openBrowser != null -> {
            val url = clean.removePrefix(POD_TARGET_BROWSER_PREFIX).trim()
            postOnMainThread {
                onBeforeOpenPod()
                if (url.isBlank()) openBrowser() else panelActions.openBrowserUrl(url)
            }
            true
        }
        clean == POD_TARGET_FILE_BROWSER && panelActions.openFileBrowser != null -> {
            val openFileBrowser = panelActions.openFileBrowser
            postOnMainThread { onBeforeOpenPod(); openFileBrowser() }
            true
        }
        (clean == POD_TARGET_STASH || clean == POD_TARGET_MONITOR) && overlayHost != null -> {
            postOnMainThread {
                onBeforeOpenPod()
                publishQuickPanelPod(
                    context = context,
                    repository = repository,
                    host = overlayHost,
                    palette = palette,
                    activeSide = activeSide,
                    ownerToken = ownerToken,
                    isMonitor = clean == POD_TARGET_MONITOR,
                    onClosePanel = onClosePanel
                )
            }
            true
        }
        else -> false
    }
}

private data class QuickPodSpec(
    val tag: String,
    val type: ComponentType,
    val kind: FloatingPodKind,
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val widthDp: Float,
    val heightDp: Float
)

private val MONITOR_POD_SPEC = QuickPodSpec(
    POD_TARGET_MONITOR, ComponentType.STAT_BATTERY_BAR, FloatingPodKind.LIVE_MONITOR,
    "实时监控", Icons.Rounded.BatteryStd, 338f, 430f
)

private val STASH_POD_SPEC = QuickPodSpec(
    POD_TARGET_STASH, ComponentType.TRANSFER_STASH_CARD, FloatingPodKind.TRANSFER_STASH,
    "中转站", Icons.Rounded.SwapHoriz, 312f, 280f
)

@Suppress("LongParameterList")
private fun publishQuickPanelPod(
    context: Context,
    repository: MinusOneRepository,
    host: KeyboardCandidateOverlayHost,
    palette: PanelPalette,
    activeSide: TriggerSide,
    ownerToken: Any,
    isMonitor: Boolean,
    onClosePanel: () -> Unit
) {
    val iconBg = if (palette.isDark) Color.White.copy(alpha = 0.14f) else Color(0xFFF2F3F5)
    val trackCol = if (palette.isDark) Color.White.copy(alpha = 0.20f) else Color(0xFFE5E6EB)
    val cardColors = CardColorPalette(
        textPrimary = palette.textPrimary,
        textSecondary = palette.textSecondary,
        titleColor = palette.textPrimary,
        textPlaceholder = palette.textSecondary.copy(alpha = 0.65f),
        iconBackground = iconBg,
        trackColor = trackCol,
        accent = palette.accent
    )
    val kbdColors = resolveKeyboardCardColors(palette.textPrimary.toArgb(), palette.accent.toArgb(), palette.isDark)
    val spec = if (isMonitor) MONITOR_POD_SPEC else STASH_POD_SPEC
    host.publishFunctionalPod(
        FunctionalPodOverlayState(
            ownerToken = ownerToken,
            ownerCardId = "agent_pod:${spec.tag}",
            componentType = spec.type,
            kind = spec.kind,
            title = spec.title,
            icon = spec.icon,
            anchorBoundsInWindow = IntRect(0, 0, 1, 1),
            activeSide = activeSide,
            horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
            surfaceColor = palette.cardBackground,
            accentColor = palette.accent,
            kbdColors = kbdColors,
            cardColors = cardColors,
            appMenuEnv = null,
            widthDp = spec.widthDp,
            heightDp = spec.heightDp,
            onDismiss = { host.unregisterFunctionalPod(ownerToken) },
            content = {
                if (isMonitor) LiveSystemMonitorPod(repository, onClosePanel)
                else TransferStashCardContent(rememberClipboardTextAccess(remember(context) { SystemController(context) }))
            }
        )
    )
}

internal fun postOnMainThread(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block()
    } else {
        Handler(Looper.getMainLooper()).post(block)
    }
}
