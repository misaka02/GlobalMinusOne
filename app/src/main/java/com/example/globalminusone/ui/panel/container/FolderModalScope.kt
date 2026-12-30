package com.example.globalminusone.ui.panel.container

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.ui.panel.AnimatedPanelModalHostContent
import com.example.globalminusone.ui.panel.LocalPanelModalHost
import com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelModalHostState

/** One full-window Compose host inside the existing folder Popup. Later children
 * cover properties/menus without creating a second focusable Android window. */
@Composable
internal fun FolderModalScope(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val host = remember { PanelModalHostState() }
    val latestDismiss by rememberUpdatedState(onDismiss)
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_DIALOG,
        ownerKeyPrefix = "folder.dialog"
    ) { host.dismiss() }
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_FOLDER_BASE,
        ownerKeyPrefix = "folder.base"
    ) { latestDismiss(); true }
    CompositionLocalProvider(LocalPanelModalHost provides host, LocalPanelModalHostOrNull provides host) {
        Box(Modifier.fillMaxSize()) {
            content()
            AnimatedPanelModalHostContent(host.entry)
        }
    }
}
