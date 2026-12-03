package com.example.globalminusone.ui.panel.agent

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AiWindowGeometryPolicy
import com.example.globalminusone.data.agent.AiWindowGeometryState
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.FloatingPanelWindow
import com.example.globalminusone.ui.panel.LocalPanelPalette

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

    FloatingPanelWindow(
        windowId = "ai_agent",
        title = if (showDiagnostics) "运行诊断与日志" else "AI 管家",
        initialWidthFraction = geometry.widthFraction,
        initialHeightFraction = geometry.heightFraction,
        initialXFraction = geometry.xFraction,
        initialYFraction = geometry.yFraction,
        minHeightDp = 280,
        allowCollapse = true,
        headerHeightDp = 42,
        onGeometryCommitted = { w, h, x, y ->
            geometry = AiWindowGeometryPolicy.clamp(AiWindowGeometryState(w, h, x, y, isExpanded = false))
            saveAiWindowGeometry(context, geometry)
        },
        customHeader = { dragMod, collapsed, onToggleCollapse ->
            AiFloatingHeaderBar(
                isDark = panelPalette.isDark,
                accent = panelPalette.accent,
                showDiagnostics = showDiagnostics,
                isExpanded = geometry.isExpanded,
                collapsed = collapsed,
                onSelectMode = { showDiagnostics = it },
                onNewChat = {
                    showDiagnostics = false
                    activeOverlay = AgentActiveOverlay.NONE
                    SelfAgentOrchestrator.startNewSession(context)
                },
                onOpenOverlay = { t -> activeOverlay = if (activeOverlay == t) AgentActiveOverlay.NONE else t },
                onToggleExpand = { geometry = toggleExpandWindowGeometry(context, geometry) },
                onPopOutLarge = { onDismiss(); AppAndIntentLauncher.launchMainSettings(context, "AI_AGENT"); onClosePanel() },
                onToggleCollapse = onToggleCollapse,
                onClose = onDismiss,
                modifier = dragMod
            )
        },
        onClose = onDismiss
    ) {
        FloatingAiWindowBody(
            repository, scheme, initialShowDiagnostics, showDiagnostics, activeOverlay,
            onDiagnosticsChange = { showDiagnostics = it },
            onOverlayChange = { activeOverlay = it },
            onClosePanel = onClosePanel,
            onDismiss = onDismiss
        )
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
    onDiagnosticsChange: (Boolean) -> Unit,
    onOverlayChange: (AgentActiveOverlay) -> Unit,
    onClosePanel: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    MaterialTheme(colorScheme = scheme) {
        SelfAgentChatPanel(
            repository = repository,
            modifier = Modifier.fillMaxSize(),
            initialShowDiagnostics = initialShowDiagnostics,
            compact = true,
            returnTarget = AiCaptureReturnTarget.PANEL_AI_POD,
            hideTopBar = true,
            externalShowDiagnostics = showDiagnostics,
            onDiagnosticsChange = onDiagnosticsChange,
            externalOverlay = activeOverlay,
            onOverlayChange = onOverlayChange,
            callbacks = AgentChatCallbacks(
                onBeforeCaptureLaunch = { onClosePanel() },
                onPopOutLargeWindow = {
                    onDismiss()
                    AppAndIntentLauncher.launchMainSettings(context, "AI_AGENT")
                    onClosePanel()
                }
            )
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun RowScope.AiFloatingHeaderBar(
    isDark: Boolean,
    accent: Color,
    showDiagnostics: Boolean,
    isExpanded: Boolean,
    collapsed: Boolean,
    onSelectMode: (Boolean) -> Unit,
    onNewChat: () -> Unit,
    onOpenOverlay: (AgentActiveOverlay) -> Unit,
    onToggleExpand: () -> Unit,
    onPopOutLarge: () -> Unit,
    onToggleCollapse: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fg = if (isDark) Color(0xFFF1F3F4) else Color(0xFF1D222B)
    val pillBg = if (isDark) Color(0xFF2B313F) else Color(0xFFEAEFF7)
    Box(
        modifier = Modifier.weight(1f).fillMaxHeight().then(modifier).padding(start = 8.dp, end = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Surface(shape = RoundedCornerShape(999.dp), color = pillBg) {
            Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                HeaderModeTab("AI", !showDiagnostics, accent, fg, { onSelectMode(false) })
                HeaderModeTab("诊断", showDiagnostics, accent, fg, { onSelectMode(true) })
            }
        }
    }
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeaderIconAction(Icons.Rounded.Add, "新对话", fg, onNewChat)
        HeaderIconAction(Icons.Rounded.History, "历史对话", fg) { onOpenOverlay(AgentActiveOverlay.SESSIONS) }
        HeaderIconAction(Icons.Rounded.Shield, "隐私权限", fg) { onOpenOverlay(AgentActiveOverlay.PRIVACY) }
        HeaderIconAction(Icons.Rounded.Tune, "模型池", fg) { onOpenOverlay(AgentActiveOverlay.MODEL_POOL) }
        HeaderIconAction(if (isExpanded) Icons.Rounded.SwapVert else Icons.Rounded.GridView,
            if (isExpanded) "还原尺寸" else "展开窗口", fg, onToggleExpand)
        HeaderIconAction(Icons.Rounded.OpenInNew, "设置大窗", fg, onPopOutLarge)
        HeaderIconAction(if (collapsed) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
            if (collapsed) "展开内容" else "收起到标题栏", fg, onToggleCollapse)
        HeaderIconAction(Icons.Rounded.Close, "关闭 AI 管家", fg, onClose)
    }
}

@Composable
private fun HeaderModeTab(
    label: String,
    selected: Boolean,
    accent: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) accent else Color.Transparent
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else fg.copy(alpha = 0.78f),
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun HeaderIconAction(
    icon: ImageVector,
    desc: String,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(28.dp)) {
        Icon(icon, desc, Modifier.size(15.dp), tint = tint)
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
