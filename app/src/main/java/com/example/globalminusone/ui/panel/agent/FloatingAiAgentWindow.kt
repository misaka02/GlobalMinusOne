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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AiWindowGeometryPolicy
import com.example.globalminusone.data.agent.AiWindowGeometryState
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.FloatingPanelWindow
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelModalBackHandler
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen

private const val PREFS_AI_WINDOW = "gmo_ai_window_prefs"
private const val KEY_W = "wFrac"
private const val KEY_H = "hFrac"
private const val KEY_X = "xFrac"
private const val KEY_Y = "yFrac"
private const val KEY_EXPANDED = "isExpanded"
private const val KEY_RESTORE_W = "restoreW"
private const val KEY_RESTORE_H = "restoreH"
private const val KEY_RESTORE_X = "restoreX"
private const val KEY_RESTORE_Y = "restoreY"

@Composable
internal fun FloatingAiAgentWindow(
    repository: MinusOneRepository,
    initialShowDiagnostics: Boolean,
    onClosePanel: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val panelPalette = LocalPanelPalette.current
    val scheme = buildOpaqueAiColorScheme(panelPalette.isDark, panelPalette.accent)
    var geometry by remember(context) { mutableStateOf(loadAiWindowGeometry(context)) }
    var showDiagnostics by remember(initialShowDiagnostics) { mutableStateOf(initialShowDiagnostics) }
    var activeOverlay by remember { mutableStateOf(AgentActiveOverlay.NONE) }
    AiFloatingBackEffect(LocalPanelOpen.current, onDismiss)

    FloatingPanelWindow(
        windowId = "ai_agent",
        title = if (showDiagnostics) "运行诊断" else "AI 管家",
        initialWidthFraction = geometry.widthFraction,
        initialHeightFraction = geometry.heightFraction,
        initialXFraction = geometry.xFraction,
        initialYFraction = geometry.yFraction,
        minHeightDp = 280,
        allowCollapse = true,
        headerHeightDp = 38,
        onGeometryCommitted = { w, h, x, y ->
            geometry = AiWindowGeometryPolicy.clamp(AiWindowGeometryState(w, h, x, y, isExpanded = false))
            saveAiWindowGeometry(context, geometry)
        },
        customHeader = { dragMod, collapsed, onToggleCollapse ->
            AiFloatingHeaderBar(
                isDark = panelPalette.isDark,
                title = if (showDiagnostics) "运行诊断与日志" else "AI 管家",
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse,
                onClose = onDismiss,
                modifier = dragMod
            )
        },
        onClose = onDismiss
    ) {
        FloatingAiWindowBody(
            repository = repository,
            scheme = scheme,
            initialShowDiagnostics = initialShowDiagnostics,
            showDiagnostics = showDiagnostics,
            activeOverlay = activeOverlay,
            windowActions = AgentWindowChromeActions(
                isExpanded = geometry.isExpanded,
                onToggleExpand = { geometry = toggleExpandWindowGeometry(context, geometry) },
                onPopOutLarge = { onDismiss(); AppAndIntentLauncher.launchMainSettings(context, "AI_AGENT"); onClosePanel() }
            ),
            onDiagnosticsChange = { showDiagnostics = it },
            onOverlayChange = { activeOverlay = it },
            onDismissAiWindow = onDismiss,
            onClosePanel = onClosePanel
        )
    }
}

@Composable
private fun AiFloatingBackEffect(panelOpen: Boolean, onDismiss: () -> Unit) {
    val backOwner = remember { Any() }
    val latestDismiss by rememberUpdatedState(onDismiss)
    DisposableEffect(panelOpen) {
        if (panelOpen) {
            PanelModalBackHandler.register(backOwner, PanelModalBackHandler.PRIORITY_DIALOG - 2) {
                latestDismiss()
                true
            }
        } else {
            PanelModalBackHandler.unregister(backOwner)
        }
        onDispose { PanelModalBackHandler.unregister(backOwner) }
    }
}

@Suppress("LongParameterList")
@Composable
private fun FloatingAiWindowBody(
    repository: MinusOneRepository,
    scheme: ColorScheme,
    initialShowDiagnostics: Boolean,
    showDiagnostics: Boolean,
    activeOverlay: AgentActiveOverlay,
    windowActions: AgentWindowChromeActions,
    onDiagnosticsChange: (Boolean) -> Unit,
    onOverlayChange: (AgentActiveOverlay) -> Unit,
    onDismissAiWindow: () -> Unit,
    onClosePanel: () -> Unit
) {
    val onOpenPanelPod = rememberAgentPanelPodLauncher(
        repository = repository,
        onClosePanel = onClosePanel,
        onAfterOpenSuccess = onDismissAiWindow
    )
    MaterialTheme(colorScheme = scheme) {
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
            callbacks = AgentChatCallbacks(
                onOpenPanelPod = onOpenPanelPod,
                onBeforeCaptureLaunch = { onClosePanel() }
            )
        )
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
    val fg = if (isDark) Color(0xFFF1F3F4) else Color(0xFF1D222B)
    Row(
        modifier = Modifier.weight(1f).fillMaxHeight().then(modifier).padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.DragHandle, null, Modifier.size(16.dp), tint = fg.copy(alpha = 0.6f))
        Spacer(Modifier.width(6.dp))
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
    IconButton(onClick = onToggleCollapse, modifier = Modifier.size(36.dp)) {
        Icon(
            if (collapsed) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
            if (collapsed) "展开内容" else "收起到标题栏",
            Modifier.size(18.dp),
            tint = fg
        )
    }
    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
        Icon(Icons.Rounded.Close, "关闭 AI 管家", Modifier.size(18.dp), tint = fg)
    }
}

private fun loadAiWindowGeometry(context: Context): AiWindowGeometryState {
    val sp = context.getSharedPreferences(PREFS_AI_WINDOW, Context.MODE_PRIVATE)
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
    context.getSharedPreferences(PREFS_AI_WINDOW, Context.MODE_PRIVATE).edit()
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
    val sp = context.getSharedPreferences(PREFS_AI_WINDOW, Context.MODE_PRIVATE)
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

private fun buildOpaqueAiColorScheme(isDark: Boolean, accent: Color): ColorScheme =
    if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.24f),
            onPrimaryContainer = Color(0xFFEAF2FF),
            surface = Color(0xFF1A1E26),
            onSurface = Color(0xFFF1F3F4),
            onSurfaceVariant = Color(0xFFB4BAC4),
            surfaceContainerLowest = Color(0xFF14171E),
            surfaceContainerLow = Color(0xFF202530),
            surfaceContainerHigh = Color(0xFF2B313F),
            surfaceContainerHighest = Color(0xFF333A4A),
            outlineVariant = Color(0xFF3B4354)
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.13f),
            onPrimaryContainer = Color(0xFF132238),
            surface = Color(0xFFFDFEFE),
            onSurface = Color(0xFF1D222B),
            onSurfaceVariant = Color(0xFF5D6675),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF4F6FA),
            surfaceContainerHigh = Color(0xFFEAEFF7),
            surfaceContainerHighest = Color(0xFFE2E8F2),
            outlineVariant = Color(0xFFD6DEE9)
        )
    }
