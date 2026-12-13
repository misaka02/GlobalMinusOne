package com.example.globalminusone.ui.panel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence

internal class PortalLayer(
    val key: Any,
    val animated: Boolean = false,
    content: @Composable () -> Unit
) {
    var content by mutableStateOf(content)
    var visible by mutableStateOf(true)
}

/** Hosts floating folders, menus, and sheets in-window above cards with unified enter/exit motion. */
internal class PanelOverlayPortalState {
    private val _entries = mutableStateListOf<PortalLayer>()
    val entries: List<PortalLayer> get() = _entries
    val hasEntries: Boolean get() = _entries.isNotEmpty()
    var clearGeneration by mutableIntStateOf(0)
        private set

    fun contains(key: Any): Boolean = _entries.any { it.key == key }

    fun upsert(key: Any, content: @Composable () -> Unit) = upsert(key, animated = false, content = content)

    fun upsert(key: Any, animated: Boolean, content: @Composable () -> Unit) {
        val index = _entries.indexOfFirst { it.key == key }
        if (index >= 0) {
            val existing = _entries[index]
            if (existing.animated == animated) {
                existing.content = content
                existing.visible = true
            } else {
                _entries[index] = PortalLayer(key, animated, content)
            }
        } else {
            _entries.add(PortalLayer(key, animated, content))
        }
    }

    fun dismiss(key: Any) {
        val existing = _entries.firstOrNull { it.key == key } ?: return
        if (existing.animated) {
            existing.visible = false
        } else {
            _entries.removeAll { it.key == key }
        }
    }

    fun removeIfHidden(key: Any) {
        _entries.removeAll { it.key == key && !it.visible }
    }

    fun remove(key: Any) {
        _entries.removeAll { it.key == key }
    }

    fun clear() {
        _entries.clear()
        clearGeneration++
    }
}

internal val LocalPanelOverlayPortal = staticCompositionLocalOf<PanelOverlayPortalState?> { null }

@Composable
internal fun PanelOverlayPortalHost(state: PanelOverlayPortalState) {
    if (!state.hasEntries) return
    val modalAnimMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    Box(Modifier.fillMaxSize()) {
        state.entries.forEach { layer ->
            key(layer.key) {
                if (layer.animated) {
                    AnimatedOverlayPresence(
                        visible = layer.visible,
                        animMs = modalAnimMs,
                        onExitComplete = { state.removeIfHidden(layer.key) }
                    ) {
                        layer.content()
                    }
                } else {
                    layer.content()
                }
            }
        }
    }
}
