package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.example.globalminusone.browser.IndependentBrowserSession
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.panel.BrowserPanel
import com.example.globalminusone.ui.panel.FloatingPanelWindow
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.agent.FloatingAiAgentWindow
import com.example.globalminusone.ui.panel.file.FloatingFileBrowser
import com.example.globalminusone.ui.panel.layout.resolveTransitionCompositingStrategy

internal fun resolveBrowserWindowPalette(palette: PanelPalette, darkBrowser: Boolean): PanelPalette =
    palette.copy(
        isDark = darkBrowser,
        cardBackground = Color(if (darkBrowser) 0xFF181B22 else 0xFFFFFFFF),
        cardBorder = Color(if (darkBrowser) 0xFF3E4756 else 0xFFDDE2EA),
        textPrimary = Color(if (darkBrowser) 0xFFF2F5FA else 0xFF1F2329),
        textSecondary = Color(if (darkBrowser) 0xFFB5BFCE else 0xFF606975),
        accent = Color(if (darkBrowser) 0xFF8AB4F8 else 0xFF246BCC)
    )

/**
 * Full-overlay host for independent floating workspaces (Browser, File Browser, and AI Self-Agent),
 * kept outside the panel's clipped/offset column.
 */
@Suppress("LongParameterList")
@Composable
internal fun PanelFloatingWorkspacesHost(
    repository: MinusOneRepository,
    state: GlobalMinusOneState,
    palette: PanelPalette,
    browserSession: IndependentBrowserSession,
    showBrowser: Boolean,
    showFileBrowser: Boolean,
    showAiAgent: Boolean,
    aiInitialDiagnostics: Boolean,
    previewFileShortcut: ComponentItem?,
    isPanelOpen: Boolean,
    containerAnimMs: Int,
    latestOpenProgress: () -> Float,
    onBrowserHostInputAllow: (Boolean) -> Unit,
    onFileContentVisibilityChange: (Boolean) -> Unit,
    onCloseBrowser: () -> Unit,
    onCloseFileBrowser: () -> Unit,
    onClosePanel: () -> Unit
) {
    val darkBrowser = browserSession.nightMode
    val browserWindowPalette = remember(palette, darkBrowser) {
        resolveBrowserWindowPalette(palette, darkBrowser)
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val windowAlpha = latestOpenProgress().coerceIn(0f, 1f)
            alpha = windowAlpha
            compositingStrategy = resolveTransitionCompositingStrategy(windowAlpha)
        }
    ) {
        AnimatedOverlayPresence(visible = showBrowser, animMs = containerAnimMs) {
            CompositionLocalProvider(LocalPanelPalette provides browserWindowPalette) {
                FloatingPanelWindow(
                    windowId = "chrome",
                    title = "浏览器",
                    initialWidthFraction = browserSession.windowWidthFraction,
                    initialHeightFraction = browserSession.windowHeightFraction,
                    initialXFraction = browserSession.windowXFraction,
                    initialYFraction = browserSession.windowYFraction,
                    onClose = onCloseBrowser,
                    onGeometryCommitted = { w, h, x, y ->
                        browserSession.updateWindowGeometry(w, h, x, y)
                    }
                ) {
                    BrowserPanel(
                        browserSession,
                        visible = isPanelOpen,
                        onHostInputAllowed = onBrowserHostInputAllow,
                        onClose = onCloseBrowser
                    )
                }
            }
        }
        AnimatedOverlayPresence(visible = showFileBrowser, animMs = containerAnimMs) {
            val initialTarget = state.pages.firstNotNullOfOrNull {
                it.components.findComponent(previewFileShortcut?.id.orEmpty())
            } ?: previewFileShortcut
            FloatingFileBrowser(
                repository = repository,
                onContentVisibilityChanged = onFileContentVisibilityChange,
                initialFile = initialTarget,
                onDismiss = onCloseFileBrowser
            )
        }
        AnimatedOverlayPresence(visible = showAiAgent, animMs = containerAnimMs) {
            FloatingAiAgentWindow(
                repository = repository,
                initialShowDiagnostics = aiInitialDiagnostics,
                onClosePanel = onClosePanel,
                onDismiss = { ScreenCaptureAiBridge.closePanelAiWindow() }
            )
        }
    }
}
