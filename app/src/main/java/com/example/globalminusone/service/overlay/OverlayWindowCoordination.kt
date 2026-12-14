package com.example.globalminusone.service.overlay

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Main-thread coordination only: the service still owns windows, animations and resources.
 * Authorization sources may overlap; only the aggregate edge hides/restores the host.
 * A teardown callback may update state, but must never recreate auxiliary windows.
 */
internal class OverlayWindowCoordination {
    enum class AuthorizationSource { APPLICATION_WINDOWS, SYSTEM_CONTROLS, PRIVILEGED_PROMPTS }

    private val authorizationSources = mutableSetOf<AuthorizationSource>()
    var panelClosing = false
        private set
    var remoteOwnsInput = false
        private set
    var authorizationPending = false
        private set
    var authorizationAlpha = 1f
        private set
    var destroying = false
        private set

    fun requestAuthorization(source: AuthorizationSource, pending: Boolean): Boolean {
        if (pending) authorizationSources.add(source) else authorizationSources.remove(source)
        return authorizationSources.isNotEmpty()
    }

    /** Returns true only on an aggregate edge. Never overwrite the saved alpha
     * when a second permission source joins an already hidden host. */
    fun transitionAuthorization(pending: Boolean, currentAlpha: Float): Boolean {
        if (authorizationPending == pending) return false
        authorizationPending = pending
        if (pending && !destroying) authorizationAlpha = currentAlpha
        return true
    }

    fun setRemoteInputOwner(ownsInput: Boolean) { remoteOwnsInput = ownsInput }
    fun beginOpening() { panelClosing = false }
    fun beginClosing() { panelClosing = true }
    fun beginDestroying() { destroying = true }

    fun canRestoreHostFocus(visible: Boolean, progress: Float): Boolean =
        !panelClosing && visible && progress > 0f
}

internal fun shouldSettlePanelOnScreenOff(
    openProgress: Float,
    panelClosing: Boolean,
    panelExpanded: Boolean,
    isAnimating: Boolean
): Boolean {
    if (panelClosing && (openProgress > 0f || isAnimating)) return true
    return openProgress > 0f && !panelExpanded
}

internal fun shouldResetGhostPanelProgress(
    openProgress: Float,
    panelVisibleNow: Boolean,
    panelClosing: Boolean,
    isAnimating: Boolean,
    anyEdgeDragging: Boolean
): Boolean {
    if (openProgress <= 0f) return false
    if (!panelVisibleNow) return true
    if (panelClosing && !isAnimating) return true
    return !isAnimating && !anyEdgeDragging && openProgress < 0.99f
}

/** Lightweight in-process trigger for running [OverlayService] to reconcile window attachment & ghost progress. */
internal object OverlayReconcileSignal {
    private val _requests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val requests: SharedFlow<String> = _requests.asSharedFlow()

    fun request(reason: String): Boolean = _requests.tryEmit(reason)
}

internal fun shouldAutoRestoreOverlayOnUnlock(
    serviceEnabled: Boolean,
    autoStartOnBoot: Boolean,
    canDrawOverlays: Boolean,
    isOverlayRunning: Boolean,
    configDegraded: Boolean
): Boolean = !configDegraded && serviceEnabled && autoStartOnBoot && canDrawOverlays && !isOverlayRunning

internal fun tryRestoreOverlayOnUnlock(
    context: Context,
    serviceEnabled: Boolean,
    autoStartOnBoot: Boolean,
    isOverlayRunning: Boolean,
    configDegraded: Boolean,
    startOverlay: () -> Boolean
): Boolean {
    val canRestore = shouldAutoRestoreOverlayOnUnlock(
        serviceEnabled, autoStartOnBoot, Settings.canDrawOverlays(context), isOverlayRunning, configDegraded
    )
    if (!canRestore || !startOverlay()) return false
    com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.info(
        com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
        "A11Y_UNLOCK_RESTORE",
        "解锁时检测到悬浮服务未运行，已尝试自动拉起"
    )
    return true
}

/** Replace only adjustment bits; preserve state and all other platform bits. */
internal fun replaceWindowInputAdjustment(current: Int, adjustmentMask: Int, adjustment: Int): Int =
    (current and adjustmentMask.inv()) or adjustment
