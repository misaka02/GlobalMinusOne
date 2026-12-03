package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.ui.panel.FloatingPanelWindow
import com.example.globalminusone.ui.panel.LocalPanelPalette

/**
 * Full-featured draggable, resizable, IME-capable Floating AI Agent window hosted inside
 * [MinusOnePanel] overlay root, keeping users in-panel instead of ejecting to Settings.
 */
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

    FloatingPanelWindow(
        windowId = "ai_agent",
        title = if (initialShowDiagnostics) "运行诊断与日志" else "AI 管家",
        initialWidthFraction = 0.92f,
        initialHeightFraction = 0.78f,
        initialXFraction = 0.04f,
        initialYFraction = 0.11f,
        minHeightDp = 300,
        onClose = onDismiss
    ) {
        MaterialTheme(colorScheme = scheme) {
            SelfAgentChatPanel(
                repository = repository,
                modifier = Modifier.fillMaxSize(),
                initialShowDiagnostics = initialShowDiagnostics,
                compact = true,
                returnTarget = AiCaptureReturnTarget.PANEL_AI_POD,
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
