package com.example.globalminusone.ui.panel.cards

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.ui.panel.editor.CardDestinationPicker
import com.example.globalminusone.ui.panel.editor.CardPropertyEditors
import com.example.globalminusone.ui.panel.editor.rememberCardDestinationPicker
import com.example.globalminusone.ui.panel.editor.rememberCardPropertyEditors

/**
 * Shared panel-scoped capability bundle created once per panel host rather than re-allocating
 * per-card [CardStateStreams] and capability adapters on every rendered component.
 */
@Stable
internal class CardRuntimeCapabilities(
    val layoutActions: CardLayoutActions,
    val menuActions: AppCardMenuActions,
    val destinationPicker: CardDestinationPicker,
    val propertyEditors: CardPropertyEditors,
    val legacyActions: LegacyContainerActions,
    val switchControls: SwitchCardControls,
    val systemActionCommands: SystemActionCardCommands,
    val radioControl: RadioCardControl,
    val radioAuthActions: RadioAuthorizationActions,
    val brightnessControl: BrightnessCardControl,
    val volumeControl: VolumeCardControl,
    val clipboardHistoryActions: ClipboardHistoryActions,
    val clipboardTextAccess: ClipboardTextAccess,
    val widgetFactory: WidgetCardViewFactory
)

internal val LocalCardRuntimeCapabilities = staticCompositionLocalOf<CardRuntimeCapabilities?> { null }

@Composable
internal fun rememberCardRuntimeCapabilities(
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    context: Context = LocalContext.current
): CardRuntimeCapabilities {
    val layoutActions = rememberCardLayoutActions(repository)
    val menuActions = rememberAppCardMenuActions(repository)
    val destinationPicker = rememberCardDestinationPicker(repository)
    val propertyEditors = rememberCardPropertyEditors(repository, systemController)
    val legacyActions = rememberLegacyContainerActions(repository, systemController)
    val switchControls = rememberSwitchCardControls(systemController)
    val systemActionCommands = rememberSystemActionCardCommands(systemController, context)
    val radioControl = rememberRadioCardControl(systemController)
    val radioAuthActions = rememberRadioAuthorizationActions(systemController)
    val brightnessControl = rememberBrightnessCardControl(systemController)
    val volumeControl = rememberVolumeCardControl(systemController)
    val clipboardHistoryActions = rememberClipboardHistoryActions(repository)
    val clipboardTextAccess = rememberClipboardTextAccess(systemController)
    val widgetFactory = rememberWidgetCardViewFactory(widgetHostManager)
    return remember(
        layoutActions,
        menuActions,
        destinationPicker,
        propertyEditors,
        legacyActions,
        switchControls,
        systemActionCommands,
        radioControl,
        radioAuthActions,
        brightnessControl,
        volumeControl,
        clipboardHistoryActions,
        clipboardTextAccess,
        widgetFactory
    ) {
        CardRuntimeCapabilities(
            layoutActions = layoutActions,
            menuActions = menuActions,
            destinationPicker = destinationPicker,
            propertyEditors = propertyEditors,
            legacyActions = legacyActions,
            switchControls = switchControls,
            systemActionCommands = systemActionCommands,
            radioControl = radioControl,
            radioAuthActions = radioAuthActions,
            brightnessControl = brightnessControl,
            volumeControl = volumeControl,
            clipboardHistoryActions = clipboardHistoryActions,
            clipboardTextAccess = clipboardTextAccess,
            widgetFactory = widgetFactory
        )
    }
}
