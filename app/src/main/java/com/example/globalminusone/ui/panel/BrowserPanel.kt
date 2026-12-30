package com.example.globalminusone.ui.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.example.globalminusone.browser.IndependentBrowser
import com.example.globalminusone.browser.resolveBrowserDestination
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.theme.SettingsTheme
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures

internal typealias BrowserTab = com.example.globalminusone.browser.BrowserTab
internal typealias IndependentBrowserSession = com.example.globalminusone.browser.IndependentBrowserSession

internal fun browserDestination(input: String): String? = resolveBrowserDestination(input)

@Composable
internal fun BrowserPanel(
    session: IndependentBrowserSession,
    visible: Boolean,
    onHostInputAllowed: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val useDarkChrome = session.nightMode
    var independentBack by remember { mutableStateOf<(() -> Boolean)?>(null) }
    val latestClose by rememberUpdatedState(onClose)
    val latestBack by rememberUpdatedState(independentBack)
    val latestHostInputAllowed by rememberUpdatedState(onHostInputAllowed)
    val closePanelForExternalApp = LocalPanelActions.current.closePanelForExternalApp
    DisposableEffect(visible) {
        if (!visible) latestHostInputAllowed(true)
        onDispose { latestHostInputAllowed(true) }
    }
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_BROWSER,
        ownerKeyPrefix = "panel.browser",
        enabled = visible
    ) {
        if (latestBack?.invoke() != true) latestClose()
        true
    }
    SettingsTheme(darkTheme = useDarkChrome) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            key(session.activeId) {
                IndependentBrowser(
                    session = session,
                    visible = visible,
                    onHostInputAllowed = { allowed ->
                        if (visible || allowed) latestHostInputAllowed(allowed)
                    },
                    onBackHandlerChanged = { independentBack = it },
                    modifier = Modifier.fillMaxSize(),
                    onClosePanelForExternalApp = closePanelForExternalApp,
                    webViewportModifier = Modifier.ownPanelScrollGestures(visible, lockFromDown = true)
                )
            }
        }
    }
}
