package com.example.globalminusone.ui.panel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.SettingsTheme
import com.example.globalminusone.ui.motion.AnimatedOverlayTarget
import com.example.globalminusone.ui.motion.overlayDialogMotion
import com.example.globalminusone.ui.motion.overlayScrim

/** Render service modals in the existing full-size overlay, outside card/pager constraints. */
internal class PanelModalHostState {
    var entry by mutableStateOf<PanelModalEntry?>(null)
        private set
    fun show(value: PanelModalEntry) { entry = value }
    fun remove(owner: Any) { if (entry?.owner === owner) entry = null }
    fun dismiss(): Boolean {
        val current = entry ?: return false
        current.onDismiss()
        return true
    }
}

internal class PanelModalEntry(val owner: Any, val onDismiss: () -> Unit, val content: @Composable () -> Unit)
internal val LocalPanelModalHost = staticCompositionLocalOf<PanelModalHostState> { error("Panel modal host missing") }
@Suppress("CompositionLocalAllowlist")
internal val LocalPanelModalHostOrNull = staticCompositionLocalOf<PanelModalHostState?> { null }

internal object PanelModalBackHandler {
    const val PRIORITY_FOLDER_BASE = 10
    const val PRIORITY_FOLDER_INNER = 20
    const val PRIORITY_PROPERTY_MODAL = 30
    const val PRIORITY_DIALOG = 40

    private data class BackRegistration(
        val owner: Any,
        val priority: Int,
        val order: Long,
        val callback: () -> Boolean
    )

    private var sequence = 0L
    private val registrations = mutableListOf<BackRegistration>()
    private val legacyOwner = Any()

    var handler: (() -> Boolean)?
        get() = registrations.lastOrNull { it.owner === legacyOwner }?.callback
        set(value) {
            if (value == null) unregister(legacyOwner) else register(legacyOwner, PRIORITY_DIALOG, value)
        }

    fun register(owner: Any, priority: Int = PRIORITY_DIALOG, callback: () -> Boolean) {
        registrations.removeAll { it.owner === owner }
        registrations.add(BackRegistration(owner, priority, ++sequence, callback))
    }

    fun unregister(owner: Any) {
        registrations.removeAll { it.owner === owner }
    }

    fun clearForTest() {
        registrations.clear()
        sequence = 0L
    }

    fun handleBack(): Boolean {
        val snapshot = registrations.sortedWith(
            compareByDescending<BackRegistration> { it.priority }.thenByDescending { it.order }
        )
        return snapshot.any { it.callback() }
    }
}

@Composable
internal fun AnimatedPanelModalHostContent(entry: PanelModalEntry?) {
    val animMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    AnimatedOverlayTarget(targetState = entry, animMs = animMs, keyOf = { it.owner }) { active ->
        active.content()
    }
}

@Composable
internal fun PanelModalHost(state: PanelModalHostState) {
    val owner = remember(state) { Any() }
    DisposableEffect(state, owner) {
        PanelModalBackHandler.register(owner, PanelModalBackHandler.PRIORITY_DIALOG) { state.dismiss() }
        onDispose { PanelModalBackHandler.unregister(owner) }
    }
    AnimatedPanelModalHostContent(state.entry)
}

@Composable
internal fun PanelAlertDialog(onDismissRequest: () -> Unit, title: @Composable () -> Unit,
    text: @Composable () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null) {
    val host = LocalPanelModalHost.current
    val owner = remember { Any() }
    val dark = LocalPanelPalette.current.isDark
    val latestDismiss by rememberUpdatedState(onDismissRequest)
    val latestContent by rememberUpdatedState<@Composable () -> Unit>({
        PanelDialogContent(dark, onDismissRequest, title, text, confirmButton, dismissButton)
    })
    DisposableEffect(host, owner) {
        host.show(PanelModalEntry(owner, { latestDismiss() }) { latestContent() })
        onDispose { host.remove(owner) }
    }
}

@Composable
private fun PanelDialogContent(dark: Boolean, onDismissRequest: () -> Unit, title: @Composable () -> Unit,
    text: @Composable () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)?) {
    val configuration = LocalConfiguration.current
    val tokens = panelOverlayTokens(LocalPanelPalette.current)
    val maxDialogWidth = TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(configuration.screenWidthDp.toFloat()).dp
    val dialogWidth = (configuration.screenWidthDp.dp * .92f).coerceAtMost(maxDialogWidth)
    val dialogHeight = configuration.screenHeightDp.dp * .86f
    SettingsTheme(darkTheme = dark) {
        Box(
            Modifier.fillMaxSize().imePadding().overlayScrim(Color.Black, 0.36f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismissRequest),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.width(dialogWidth).heightIn(min = 120.dp, max = dialogHeight)
                    .overlayDialogMotion()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
                color = tokens.elevatedSurface,
                contentColor = tokens.textPrimary,
                border = BorderStroke(1.dp, tokens.border),
                shadowElevation = 12.dp
            ) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp)
                        .size(width = 32.dp, height = 3.5.dp).clip(CircleShape).background(tokens.handle))
                    ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(color = tokens.textPrimary)) { title() }
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().heightIn(max = (dialogHeight - 168.dp).coerceAtLeast(60.dp))) { text() }
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = tokens.divider, thickness = 0.6.dp)
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
