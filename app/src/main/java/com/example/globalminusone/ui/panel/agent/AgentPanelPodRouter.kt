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
import com.example.globalminusone.ui.panel.browserDestination
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.rememberDirectClipboardTextAccess
import com.example.globalminusone.ui.panel.keyboard.FloatingPodKind
import com.example.globalminusone.ui.panel.keyboard.FunctionalPodOverlayState
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.LocalKeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.LocalPanelActiveSide
import com.example.globalminusone.ui.panel.tools.LiveSystemMonitorPod
import com.example.globalminusone.ui.panel.tools.TransferStashCardContent
import java.util.concurrent.atomic.AtomicLong

internal enum class PodDispatchStatus {
    SHOWN,
    QUEUED,
    REJECTED
}

internal data class PodDispatchResult(
    val status: PodDispatchStatus,
    val sessionToken: Long = 0L,
    val reason: String = ""
)

private val podRouterTokenGenerator = AtomicLong(0L)

@Composable
internal fun rememberAgentPanelPodLauncher(
    repository: MinusOneRepository,
    onClosePanel: () -> Unit,
    onPrepareHost: () -> Unit = {},
    onBeforeOpenGate: ((onApproved: () -> Unit, onRejected: () -> Unit) -> Unit)? = null,
    onAfterOpenSuccess: () -> Unit = {}
): (String) -> Boolean {
    val context = LocalContext.current
    val overlayHost = LocalKeyboardCandidateOverlayHost.current
    val panelActions = LocalPanelActions.current
    val palette = LocalPanelPalette.current
    val activeSide = LocalPanelActiveSide.current
    val ownerToken = remember { Any() }
    val latestClosePanel by rememberUpdatedState(onClosePanel)
    val latestPrepareHost by rememberUpdatedState(onPrepareHost)
    val latestBeforeOpenGate by rememberUpdatedState(onBeforeOpenGate)
    val latestAfterOpen by rememberUpdatedState(onAfterOpenSuccess)
    val latestActions by rememberUpdatedState(panelActions)
    val latestPalette by rememberUpdatedState(palette)
    return remember(context, overlayHost, repository, activeSide, ownerToken) {
        { target ->
            val token = podRouterTokenGenerator.incrementAndGet()
            dispatchAgentPanelPodTarget(
                context = context,
                repository = repository,
                overlayHost = overlayHost,
                panelActions = latestActions,
                palette = latestPalette,
                activeSide = activeSide,
                ownerToken = ownerToken,
                target = target,
                sessionToken = token,
                onPrepareHost = latestPrepareHost,
                onBeforeOpenGate = latestBeforeOpenGate,
                onAfterOpenSuccess = latestAfterOpen,
                onClosePanel = latestClosePanel
            )
        }
    }
}

internal fun dispatchAgentPanelPodTarget(
    context: Context,
    repository: MinusOneRepository,
    overlayHost: KeyboardCandidateOverlayHost?,
    panelActions: PanelActions,
    palette: PanelPalette,
    activeSide: TriggerSide,
    ownerToken: Any,
    target: String,
    sessionToken: Long = 0L,
    onPrepareHost: () -> Unit = {},
    onBeforeOpenGate: ((onApproved: () -> Unit, onRejected: () -> Unit) -> Unit)? = null,
    onAfterOpenSuccess: () -> Unit = {},
    onClosePanel: () -> Unit
): Boolean = dispatchAgentPanelPodDetailed(
    context = context,
    repository = repository,
    overlayHost = overlayHost,
    panelActions = panelActions,
    palette = palette,
    activeSide = activeSide,
    ownerToken = ownerToken,
    target = target,
    sessionToken = sessionToken,
    onPrepareHost = onPrepareHost,
    onBeforeOpenGate = onBeforeOpenGate,
    onAfterOpenSuccess = onAfterOpenSuccess,
    onClosePanel = onClosePanel
).status != PodDispatchStatus.REJECTED

internal fun dispatchAgentPanelPodDetailed(
    context: Context,
    repository: MinusOneRepository,
    overlayHost: KeyboardCandidateOverlayHost?,
    panelActions: PanelActions,
    palette: PanelPalette,
    activeSide: TriggerSide,
    ownerToken: Any,
    target: String,
    sessionToken: Long = 0L,
    isSessionActive: () -> Boolean = { true },
    onResult: (PodDispatchResult) -> Unit = {},
    isMainThread: () -> Boolean = { Looper.myLooper() == Looper.getMainLooper() },
    postToMain: (() -> Unit) -> Unit = ::postOnMainThread,
    onPrepareHost: () -> Unit = {},
    onBeforeOpenGate: ((onApproved: () -> Unit, onRejected: () -> Unit) -> Unit)? = null,
    onAfterOpenSuccess: () -> Unit = {},
    onClosePanel: () -> Unit
): PodDispatchResult {
    val clean = target.trim()
    val opener = resolvePodOpener(
        clean, context, repository, overlayHost, panelActions, palette, activeSide, ownerToken, onClosePanel
    ) ?: return PodDispatchResult(PodDispatchStatus.REJECTED, sessionToken, "invalid_or_unavailable")
        .also(onResult)

    fun performOpen(): PodDispatchResult {
        if (!isSessionActive()) {
            return PodDispatchResult(PodDispatchStatus.REJECTED, sessionToken, "session_inactive").also(onResult)
        }
        onPrepareHost()
        val opened = opener()
        return if (opened) {
            onAfterOpenSuccess()
            PodDispatchResult(PodDispatchStatus.SHOWN, sessionToken).also(onResult)
        } else {
            PodDispatchResult(PodDispatchStatus.REJECTED, sessionToken, "open_failed").also(onResult)
        }
    }

    fun runSwitch(): PodDispatchResult {
        if (!isSessionActive()) {
            return PodDispatchResult(PodDispatchStatus.REJECTED, sessionToken, "session_inactive").also(onResult)
        }
        val gate = onBeforeOpenGate ?: return performOpen()
        var immediateResult: PodDispatchResult? = null
        var settled = false
        gate(
            {
                if (!settled) {
                    settled = true
                    immediateResult = performOpen()
                }
            },
            {
                if (!settled) {
                    settled = true
                    immediateResult = PodDispatchResult(
                        PodDispatchStatus.REJECTED,
                        sessionToken,
                        "host_close_blocked"
                    ).also(onResult)
                }
            }
        )
        return immediateResult ?: PodDispatchResult(PodDispatchStatus.QUEUED, sessionToken)
    }

    return if (isMainThread()) {
        runSwitch()
    } else {
        postToMain { runSwitch() }
        PodDispatchResult(PodDispatchStatus.QUEUED, sessionToken)
    }
}

private fun resolvePodOpener(
    clean: String,
    context: Context,
    repository: MinusOneRepository,
    overlayHost: KeyboardCandidateOverlayHost?,
    panelActions: PanelActions,
    palette: PanelPalette,
    activeSide: TriggerSide,
    ownerToken: Any,
    onClosePanel: () -> Unit
): (() -> Boolean)? {
    val openBrowser = panelActions.openBrowser
    if (clean == POD_TARGET_BROWSER && openBrowser != null) return openBrowser
    if (clean.startsWith(POD_TARGET_BROWSER_PREFIX) && openBrowser != null) {
        val url = clean.removePrefix(POD_TARGET_BROWSER_PREFIX).trim()
        if (url.isNotBlank() && browserDestination(url) == null) return null
        return { if (url.isBlank()) openBrowser() else panelActions.openBrowserUrl(url) }
    }
    if (clean == POD_TARGET_FILE_BROWSER) return panelActions.openFileBrowser
    if ((clean == POD_TARGET_STASH || clean == POD_TARGET_MONITOR) && overlayHost != null) {
        return {
            publishQuickPanelPod(
                context, repository, overlayHost, palette, activeSide,
                ownerToken, isMonitor = clean == POD_TARGET_MONITOR, onClosePanel
            )
            true
        }
    }
    return null
}

private class QuickPodSpec(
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
                else TransferStashCardContent(rememberDirectClipboardTextAccess(context))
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
