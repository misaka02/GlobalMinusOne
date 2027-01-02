package com.example.globalminusone.ui.panel.agent

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AiWindowGeometryPolicy
import com.example.globalminusone.data.agent.AiWindowGeometryState
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.FloatingPanelWindow
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens

private const val KEY_W = "wFrac"
private const val KEY_H = "hFrac"
private const val KEY_X = "xFrac"
private const val KEY_Y = "yFrac"
private const val KEY_EXPANDED = "isExpanded"
private const val KEY_RESTORE_W = "restoreW"
private const val KEY_RESTORE_H = "restoreH"
private const val KEY_RESTORE_X = "restoreX"
private const val KEY_RESTORE_Y = "restoreY"

internal fun resolveCommittedAiWindowGeometry(
    current: AiWindowGeometryState,
    widthFraction: Float,
    heightFraction: Float,
    xFraction: Float,
    yFraction: Float
): AiWindowGeometryState {
    val safeW = widthFraction.takeIf { it.isFinite() } ?: current.widthFraction
    val safeH = heightFraction.takeIf { it.isFinite() } ?: current.heightFraction
    val safeX = xFraction.takeIf { it.isFinite() } ?: current.xFraction
    val safeY = yFraction.takeIf { it.isFinite() } ?: current.yFraction
    val sizeChanged = kotlin.math.abs(safeW - current.widthFraction) > 0.01f ||
        kotlin.math.abs(safeH - current.heightFraction) > 0.01f
    val keepExpanded = current.isExpanded && !sizeChanged
    return AiWindowGeometryPolicy.clamp(
        AiWindowGeometryState(
            widthFraction = safeW,
            heightFraction = safeH,
            xFraction = safeX,
            yFraction = safeY,
            isExpanded = keepExpanded
        )
    )
}

@Composable
internal fun FloatingAiAgentWindow(
    repository: MinusOneRepository,
    initialShowDiagnostics: Boolean,
    visible: Boolean = true,
    openGeneration: Int = 0,
    onClosePanel: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val panelPalette = LocalPanelPalette.current
    var geometry by remember(context) { mutableStateOf(loadAiWindowGeometry(context)) }
    var showDiagnostics by remember(initialShowDiagnostics) { mutableStateOf(initialShowDiagnostics) }
    var activeOverlay by remember { mutableStateOf(AgentActiveOverlay.NONE) }
    val hostCloseBridge = remember { AgentHostCloseBridge() }
    val guardedDismiss: () -> Unit = { hostCloseBridge.requestHostClose(onDismiss) }
    AiFloatingBackEffect(
        panelOpen = LocalPanelOpen.current,
        visible = visible,
        onDismiss = guardedDismiss
    )

    FloatingPanelWindow(
        windowId = "ai_agent",
        title = if (showDiagnostics) "运行诊断" else "AI 管家",
        initialWidthFraction = geometry.widthFraction,
        initialHeightFraction = geometry.heightFraction,
        initialXFraction = geometry.xFraction,
        initialYFraction = geometry.yFraction,
        minHeightDp = 280,
        allowCollapse = true,
        visible = visible,
        openGeneration = openGeneration,
        headerHeightDp = 38,
        onGeometryCommitted = { w, h, x, y ->
            geometry = resolveCommittedAiWindowGeometry(geometry, w, h, x, y)
            saveAiWindowGeometry(context, geometry)
        },
        customHeader = { dragMod, collapsed, onToggleCollapse ->
            AiFloatingHeaderBar(
                isDark = panelPalette.isDark,
                title = if (showDiagnostics) "运行诊断与日志" else "AI 管家",
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse,
                onClose = guardedDismiss,
                modifier = dragMod
            )
        },
        onClose = guardedDismiss
    ) {
        FloatingAiWindowBody(
            repository = repository,
            visible = visible,
            isDark = panelPalette.isDark,
            initialShowDiagnostics = initialShowDiagnostics,
            showDiagnostics = showDiagnostics,
            activeOverlay = activeOverlay,
            hostCloseBridge = hostCloseBridge,
            windowActions = AgentWindowChromeActions(
                isExpanded = geometry.isExpanded,
                onToggleExpand = { geometry = toggleExpandWindowGeometry(context, geometry) },
                onPopOutLarge = {
                    hostCloseBridge.requestHostClose {
                        onDismiss()
                        AppAndIntentLauncher.launchMainSettings(context, "AI_AGENT")
                        onClosePanel()
                    }
                }
            ),
            onDiagnosticsChange = { showDiagnostics = it },
            onOverlayChange = { activeOverlay = it },
            onDismissAiWindow = onDismiss,
            onClosePanel = onClosePanel
        )
    }
}

@Composable
private fun AiFloatingBackEffect(panelOpen: Boolean, visible: Boolean, onDismiss: () -> Unit) {
    val latestDismiss by rememberUpdatedState(onDismiss)
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_AGENT_WINDOW,
        ownerKeyPrefix = "panel.ai_window",
        enabled = panelOpen && visible
    ) {
        latestDismiss()
        true
    }
}

@Composable
private fun FloatingAiWindowBody(
    repository: MinusOneRepository,
    visible: Boolean,
    isDark: Boolean,
    initialShowDiagnostics: Boolean,
    showDiagnostics: Boolean,
    activeOverlay: AgentActiveOverlay,
    hostCloseBridge: AgentHostCloseBridge,
    windowActions: AgentWindowChromeActions,
    onDiagnosticsChange: (Boolean) -> Unit,
    onOverlayChange: (AgentActiveOverlay) -> Unit,
    onDismissAiWindow: () -> Unit,
    onClosePanel: () -> Unit
) {
    val guardedClosePanel: () -> Unit = { hostCloseBridge.requestHostClose(onClosePanel) }
    val onOpenPanelPod = rememberAgentPanelPodLauncher(
        repository = repository,
        onClosePanel = guardedClosePanel,
        onBeforeOpenGate = { onApproved, onRejected ->
            hostCloseBridge.requestHostClose(onApproved, onRejected)
        },
        onAfterOpenSuccess = onDismissAiWindow
    )
    GlobalMinusOneTheme(darkTheme = isDark) {
        val gmo = GmoTheme.colors
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = gmo.sheetBg,
            contentColor = gmo.textPrimary
        ) {
            SelfAgentChatPanel(
                repository = repository,
                modifier = Modifier.fillMaxSize(),
                initialShowDiagnostics = initialShowDiagnostics,
                compact = true,
                returnTarget = AiCaptureReturnTarget.PANEL_AI_POD,
                windowActions = windowActions,
                externalShowDiagnostics = showDiagnostics,
                onDiagnosticsChange = onDiagnosticsChange,
                externalOverlay = activeOverlay,
                onOverlayChange = onOverlayChange,
                hostCloseBridge = hostCloseBridge,
                hostVisible = visible,
                callbacks = AgentChatCallbacks(
                    onOpenPanelPod = onOpenPanelPod,
                    onBeforeCaptureLaunch = guardedClosePanel
                )
            )
        }
    }
}

@Composable
private fun RowScope.AiFloatingHeaderBar(
    isDark: Boolean,
    title: String,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = currentPanelOverlayTokens(isDark = isDark)
    Row(
        modifier = Modifier.weight(1f).fillMaxHeight().then(modifier).padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.DragHandle, null, Modifier.size(16.dp), tint = tokens.textSecondary)
        Spacer(Modifier.width(6.dp))
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
    }
    IconButton(onClick = onToggleCollapse, modifier = Modifier.size(36.dp)) {
        Icon(
            if (collapsed) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
            if (collapsed) "展开内容" else "收起到标题栏",
            Modifier.size(18.dp),
            tint = tokens.textPrimary
        )
    }
    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
        Icon(Icons.Rounded.Close, "关闭 AI 管家", Modifier.size(18.dp), tint = tokens.textPrimary)
    }
}

private fun loadAiWindowGeometry(context: Context): AiWindowGeometryState {
    val sp = AppPrefs.open(context, AppPrefs.AI_WINDOW)
    val def = AiWindowGeometryPolicy.DEFAULT
    val raw = AiWindowGeometryState(
        widthFraction = sp.getFloat(KEY_W, def.widthFraction),
        heightFraction = sp.getFloat(KEY_H, def.heightFraction),
        xFraction = sp.getFloat(KEY_X, def.xFraction),
        yFraction = sp.getFloat(KEY_Y, def.yFraction),
        isExpanded = sp.getBoolean(KEY_EXPANDED, false)
    )
    return AiWindowGeometryPolicy.clamp(raw)
}

private fun saveAiWindowGeometry(context: Context, state: AiWindowGeometryState) {
    val clamped = AiWindowGeometryPolicy.clamp(state)
    AppPrefs.open(context, AppPrefs.AI_WINDOW).edit()
        .putFloat(KEY_W, clamped.widthFraction)
        .putFloat(KEY_H, clamped.heightFraction)
        .putFloat(KEY_X, clamped.xFraction)
        .putFloat(KEY_Y, clamped.yFraction)
        .putBoolean(KEY_EXPANDED, clamped.isExpanded)
        .apply()
}

private fun toggleExpandWindowGeometry(
    context: Context,
    current: AiWindowGeometryState
): AiWindowGeometryState {
    val sp = AppPrefs.open(context, AppPrefs.AI_WINDOW)
    return if (!current.isExpanded) {
        sp.edit()
            .putFloat(KEY_RESTORE_W, current.widthFraction)
            .putFloat(KEY_RESTORE_H, current.heightFraction)
            .putFloat(KEY_RESTORE_X, current.xFraction)
            .putFloat(KEY_RESTORE_Y, current.yFraction)
            .apply()
        AiWindowGeometryPolicy.EXPANDED.also { saveAiWindowGeometry(context, it) }
    } else {
        val def = AiWindowGeometryPolicy.DEFAULT
        val restored = AiWindowGeometryPolicy.clamp(
            AiWindowGeometryState(
                widthFraction = sp.getFloat(KEY_RESTORE_W, def.widthFraction),
                heightFraction = sp.getFloat(KEY_RESTORE_H, def.heightFraction),
                xFraction = sp.getFloat(KEY_RESTORE_X, def.xFraction),
                yFraction = sp.getFloat(KEY_RESTORE_Y, def.yFraction),
                isExpanded = false
            )
        )
        restored.also { saveAiWindowGeometry(context, it) }
    }
}
