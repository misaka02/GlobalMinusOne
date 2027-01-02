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

internal enum class PortalLayerTier {
    /** Anchored folders and container popups: above panel cards, below editor modals. */
    CONTAINER_POPUP,
    /** Context action sheets and inspector sheets: above open folders and editor sheets. */
    FLOATING_OVERLAY
}

internal class PortalLayer(
    val key: Any,
    val animated: Boolean = false,
    val tier: PortalLayerTier = PortalLayerTier.CONTAINER_POPUP,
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

    fun hasEntriesForTier(tier: PortalLayerTier): Boolean = _entries.any { it.tier == tier }

    fun upsert(
        key: Any,
        content: @Composable () -> Unit
    ) = upsert(key, animated = false, tier = PortalLayerTier.CONTAINER_POPUP, content = content)

    fun upsert(
        key: Any,
        animated: Boolean,
        tier: PortalLayerTier = PortalLayerTier.CONTAINER_POPUP,
        bringToFront: Boolean = false,
        content: @Composable () -> Unit
    ) {
        val index = _entries.indexOfFirst { it.key == key }
        if (index >= 0) {
            val existing = _entries[index]
            val shouldPromote = bringToFront || !existing.visible || existing.tier != tier
            val target = if (existing.animated == animated && existing.tier == tier) {
                existing.content = content
                existing.visible = true
                existing
            } else {
                PortalLayer(key, animated, tier, content)
            }
            if (shouldPromote && index != _entries.lastIndex) {
                _entries.removeAt(index)
                _entries.add(target)
            } else if (target !== existing) {
                _entries[index] = target
            }
        } else {
            _entries.add(PortalLayer(key, animated, tier, content))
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
internal fun PanelOverlayPortalHost(
    state: PanelOverlayPortalState,
    tier: PortalLayerTier? = null
) {
    val hasVisible = if (tier == null) state.hasEntries else state.hasEntriesForTier(tier)
    if (!hasVisible) return
    val modalAnimMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    Box(Modifier.fillMaxSize()) {
        state.entries.forEach { layer ->
            if (tier != null && layer.tier != tier) return@forEach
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
