package com.example.globalminusone.service.overlay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.ui.platform.ComposeView
import com.example.globalminusone.browser.ChromeSurfaceView
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.OverlayMountHandle
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.style.ResolvedPanelStyle
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.SystemController

/**
 * Strongly-typed binding supplied by `EmbeddedApplicationWindowHost` when mounting an
 * embedded app panel into a WindowManager-owned `ComposeView`.
 */
data class EmbeddedAppPanelMountSpec(
    val repository: MinusOneRepository,
    val component: ComponentName,
    val minimizedProvider: () -> Boolean,
    val rootAuthorizer: ChromeSurfaceView.RootAuthorizer,
    val onPanelStyleChanged: (ResolvedPanelStyle) -> Unit,
    val onNativeViewChanged: (ChromeSurfaceView?) -> Unit,
    val onConnectionChanged: (Boolean) -> Unit,
    val onHostInputAllowed: (Boolean) -> Unit,
    val onExternalAuthorization: (Boolean) -> Unit,
    val onBackHandlerChanged: ((() -> Boolean)?) -> Unit
)

/**
 * Strongly-typed state & callback binding supplied by `OverlayService` when mounting the
 * Compose panel root into its WindowManager-owned `ComposeView`.
 */
data class OverlayPanelMountSpec(
    val repository: MinusOneRepository,
    val systemController: SystemController,
    val widgetHostManager: WidgetHostManager,
    val openProgressProvider: () -> Float,
    val activeSideProvider: () -> TriggerSide,
    val activeAnchorProvider: () -> PanelAnchor,
    val activeSessionProvider: () -> ActivePanelSession,
    val openSessionTokenProvider: () -> Int,
    val triggerZoneRequestTokenProvider: () -> Int = { 0 },
    val triggerZoneTargetSpotIdProvider: () -> String? = { null },
    val onConsumeTriggerZoneRequest: (Int) -> Unit = {},
    val onBindClearInputFocus: ((() -> Unit)?) -> Unit,
    val onDragCloseProgress: (Float) -> Unit,
    val onSettleDragClose: (shouldClose: Boolean, velocityProgressPerSec: Float) -> Unit,
    val onOpenEmbeddedApplication: (component: ComponentName, label: String) -> Unit,
    val onBrowserHostInputAllowed: (Boolean) -> Unit,
    val onFloatingWorkspaceInputMode: (Boolean) -> Unit,
    val onRequestClose: () -> Unit,
    val onOpenMainApp: () -> Unit,
    val onRequestBindWidget: (WidgetPickerRequest) -> Unit
)

/**
 * Layer-3 service host bridge implemented in Layer-5 (`GlobalMinusOneApplication`) so `service/`
 * never imports `ui/` packages or root Activities directly.
 */
interface OverlayHostBridge {
    fun mountMainPanel(
        composeView: ComposeView,
        spec: OverlayPanelMountSpec,
        backRegistry: OverlayBackRegistry
    ): OverlayMountHandle

    fun mountEmbeddedAppPanel(
        composeView: ComposeView,
        spec: EmbeddedAppPanelMountSpec
    ): OverlayMountHandle

    suspend fun prewarmUserIcons(
        context: Context,
        uris: Collection<String>,
        revisions: Map<String, Long>
    )

    fun createForceSettingsIntent(context: Context, openScreen: String? = null): Intent
}

interface OverlayHostBridgeOwner {
    val overlayHostBridge: OverlayHostBridge
}

internal fun Context.overlayHostBridgeOrNull(): OverlayHostBridge? =
    (applicationContext as? OverlayHostBridgeOwner)?.overlayHostBridge

internal fun Context.requireOverlayHostBridge(): OverlayHostBridge =
    checkNotNull(overlayHostBridgeOrNull()) { "Application must implement OverlayHostBridgeOwner" }

internal fun Context.activityEntryRequestsOrNull(): ActivityEntryRequests? =
    (applicationContext as? ActivityEntryRequestsOwner)?.activityEntryRequests
