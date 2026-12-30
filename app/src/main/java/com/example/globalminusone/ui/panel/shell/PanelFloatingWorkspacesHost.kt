package com.example.globalminusone.ui.panel.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.example.globalminusone.browser.IndependentBrowserSession
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.storage.UiAppearanceStore
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.panel.BrowserPanel
import com.example.globalminusone.ui.panel.FloatingPanelWindow
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.agent.FloatingAiAgentWindow
import com.example.globalminusone.ui.panel.file.FloatingFileBrowser
import com.example.globalminusone.ui.panel.layout.resolveTransitionCompositingStrategy

internal fun resolveBrowserWindowPalette(
    palette: PanelPalette,
    darkBrowser: Boolean,
    accentPreset: GmoAccentPreset = UiAppearanceStore.currentAccentPreset()
): PanelPalette {
    val tokens = resolveOverlayChromeTokens(isDark = darkBrowser, accentPreset = accentPreset)
    return palette.copy(
        isDark = darkBrowser,
        cardBackground = Color(tokens.sheetBgArgb),
        cardBorder = Color(tokens.hairlineArgb),
        textPrimary = Color(tokens.textPrimaryArgb),
        textSecondary = Color(tokens.textSecondaryArgb),
        accent = Color(tokens.accent.accentArgb),
        onAccent = Color(tokens.accent.fgArgb)
    )
}

/**
 * Full-overlay host for independent floating workspaces (Browser, File Browser, and AI Self-Agent),
 * kept outside the panel's clipped/offset column.
 */
@Composable
internal fun PanelFloatingWorkspacesHost(
    repository: MinusOneRepository,
    pages: List<PageConfig>,
    palette: PanelPalette,
    browserSession: IndependentBrowserSession,
    showBrowser: Boolean,
    showFileBrowser: Boolean,
    fileBrowserOpenToken: Int = 0,
    showAiAgent: Boolean,
    aiOpenToken: Int = 0,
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
    val accentPreset by UiAppearanceStore.accentPreset.collectAsState()
    val browserWindowPalette = remember(palette, darkBrowser, accentPreset) {
        resolveBrowserWindowPalette(palette, darkBrowser, accentPreset)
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
                    visible = showBrowser,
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
            val initialTarget = pages.firstNotNullOfOrNull {
                it.components.findComponent(previewFileShortcut?.id.orEmpty())
            } ?: previewFileShortcut
            FloatingFileBrowser(
                repository = repository,
                visible = showFileBrowser,
                openGeneration = fileBrowserOpenToken,
                onContentVisibilityChanged = onFileContentVisibilityChange,
                initialFile = initialTarget,
                onDismiss = onCloseFileBrowser
            )
        }
        AnimatedOverlayPresence(visible = showAiAgent, animMs = containerAnimMs) {
            FloatingAiAgentWindow(
                repository = repository,
                initialShowDiagnostics = aiInitialDiagnostics,
                visible = showAiAgent,
                openGeneration = aiOpenToken,
                onClosePanel = onClosePanel,
                onDismiss = { ScreenCaptureAiBridge.closePanelAiWindow() }
            )
        }
    }
}
