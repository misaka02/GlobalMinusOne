package com.example.globalminusone.service.overlay

import android.content.Context
import android.provider.Settings
import android.view.WindowManager
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal enum class PanelWindowPhase {
    HIDDEN,
    EDGE_DRAGGING,
    OPENING,
    OPEN,
    CLOSING
}

/**
 * Pure, single-source-of-truth derivation of input/focus WindowManager flags for the fullscreen
 * panel host window. Preserves non-input/non-focus flags (layout, blur, hardware acceleration)
 * while guaranteeing:
 * 1. `authorizationPending` always forces non-touchable + non-focusable so system permission dialogs
 *    are never obscured or defocused.
 * 2. `HIDDEN` and `EDGE_DRAGGING` stay non-touchable + non-focusable so an in-flight edge trigger
 *    drag can never have its touch stream stolen by the panel window.
 * 3. `OPEN` grants focus to the Compose host unless `remoteOwnsInput` transfers focus/IME to Chrome
 *    (`FLAG_NOT_FOCUSABLE | FLAG_ALT_FOCUSABLE_IM`).
 */
internal fun resolveOverlayPanelWindowFlags(
    baseFlags: Int,
    phase: PanelWindowPhase,
    authorizationPending: Boolean,
    remoteOwnsInput: Boolean
): Int {
    val cleared = baseFlags and
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() and
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() and
        WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
    if (authorizationPending) {
        return cleared or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    }
    return when (phase) {
        PanelWindowPhase.HIDDEN,
        PanelWindowPhase.EDGE_DRAGGING -> cleared or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        PanelWindowPhase.CLOSING -> cleared or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (baseFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        PanelWindowPhase.OPENING -> cleared or
            if (remoteOwnsInput) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
        PanelWindowPhase.OPEN -> if (remoteOwnsInput) {
            cleared or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        } else {
            cleared
        }
    }
}

/** Main-thread coordination only: the service still owns windows, animations and resources.
 * Authorization sources may overlap; only the aggregate edge hides/restores the host.
 * A teardown callback may update state, but must never recreate auxiliary windows.
 */
internal class OverlayWindowCoordination {
    enum class AuthorizationSource { APPLICATION_WINDOWS, SYSTEM_CONTROLS, PRIVILEGED_PROMPTS }

    private val authorizationSources = mutableSetOf<AuthorizationSource>()
    var phase: PanelWindowPhase = PanelWindowPhase.HIDDEN
        private set
    val panelClosing: Boolean get() = phase == PanelWindowPhase.CLOSING
    val edgeDragging: Boolean get() = phase == PanelWindowPhase.EDGE_DRAGGING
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
    fun beginEdgeDrag() { phase = PanelWindowPhase.EDGE_DRAGGING }
    fun endEdgeDrag() {
        if (phase == PanelWindowPhase.EDGE_DRAGGING) phase = PanelWindowPhase.HIDDEN
    }
    fun beginOpening() { phase = PanelWindowPhase.OPENING }
    fun markOpen() {
        if (phase == PanelWindowPhase.OPENING || phase == PanelWindowPhase.EDGE_DRAGGING) {
            phase = PanelWindowPhase.OPEN
        }
    }
    fun beginClosing() { phase = PanelWindowPhase.CLOSING }
    fun markHidden() { phase = PanelWindowPhase.HIDDEN }
    fun restorePhase(targetPhase: PanelWindowPhase) { phase = targetPhase }
    fun beginDestroying() { destroying = true }

    fun canRestoreHostFocus(visible: Boolean, progress: Float): Boolean =
        (phase == PanelWindowPhase.OPEN || phase == PanelWindowPhase.OPENING) &&
            !authorizationPending && !destroying && visible && progress > 0f

    fun resolvePanelWindowFlags(baseFlags: Int): Int =
        resolveOverlayPanelWindowFlags(
            baseFlags = baseFlags,
            phase = phase,
            authorizationPending = authorizationPending,
            remoteOwnsInput = remoteOwnsInput
        )
}

/**
 * Guards [Flow.collect] emissions during the teardown window between `beginDestroying()` and
 * `serviceScope.cancel()` so queued collector continuations never touch destroying windows or
 * launch new background jobs.
 */
internal suspend inline fun <T> Flow<T>.collectWhileActive(
    crossinline isDestroying: () -> Boolean,
    crossinline action: suspend (T) -> Unit
) {
    collect { value ->
        if (isDestroying()) return@collect
        action(value)
    }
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

internal interface PanelFocusBlurSyncTarget {
    val hasView: Boolean
    val isAttached: Boolean
    val isViewVisible: Boolean
    val openProgress: Float
    var windowFlags: Int
    val supportsBlur: Boolean
    var blurBehindRadius: Int
    val hasFocus: Boolean
    fun applyBlurWithoutLayout(): Boolean
    fun updateLayout()
    fun requestFocus()
    fun onUpdateFailure(focusChanged: Boolean, failure: Throwable)
}

/**
 * Synchronizes host focusability and behind-window blur for an attached panel window.
 * Returns `false` without mutating flags, phase, or blur when the host view is missing or detached
 * so callers (such as [settlePanelOpenAnimationEnd] and browser input handback) can roll back cleanly.
 */
internal fun syncPanelFocusAndBlurState(
    coordination: OverlayWindowCoordination,
    target: PanelFocusBlurSyncTarget,
    updateFocus: Boolean = true,
    updateBlur: Boolean = true,
    forceLayoutUpdate: Boolean = false
): Boolean {
    if (!target.hasView || !target.isAttached) return false
    val previousFlags = target.windowFlags
    val previousPhase = coordination.phase
    val previousBlurRadius = if (target.supportsBlur) target.blurBehindRadius else 0
    val focusChanged = preparePanelFocusFlags(coordination, target, updateFocus, previousFlags)
    val blurChanged = if (updateBlur) target.applyBlurWithoutLayout() else false
    if (!(focusChanged || blurChanged || forceLayoutUpdate)) return true
    val updateErr = runCatchingCancellable { target.updateLayout() }.exceptionOrNull()
    if (updateErr != null) {
        rollbackPanelFocusAndBlurState(
            coordination, target, previousFlags, previousPhase, updateBlur, previousBlurRadius, focusChanged, updateErr
        )
        return false
    }
    if (focusChanged && !coordination.remoteOwnsInput && !target.hasFocus) {
        target.requestFocus()
    }
    return true
}

private fun preparePanelFocusFlags(
    coordination: OverlayWindowCoordination,
    target: PanelFocusBlurSyncTarget,
    updateFocus: Boolean,
    previousFlags: Int
): Boolean {
    if (!updateFocus || !coordination.canRestoreHostFocus(target.isViewVisible, target.openProgress)) {
        return false
    }
    if (!coordination.remoteOwnsInput) coordination.markOpen()
    val nextFlags = coordination.resolvePanelWindowFlags(previousFlags)
    if (nextFlags == previousFlags) return false
    target.windowFlags = nextFlags
    return true
}

private fun rollbackPanelFocusAndBlurState(
    coordination: OverlayWindowCoordination,
    target: PanelFocusBlurSyncTarget,
    previousFlags: Int,
    previousPhase: PanelWindowPhase,
    updateBlur: Boolean,
    previousBlurRadius: Int,
    focusChanged: Boolean,
    failure: Throwable
) {
    target.windowFlags = previousFlags
    coordination.restorePhase(previousPhase)
    if (updateBlur && target.supportsBlur) target.blurBehindRadius = previousBlurRadius
    target.onUpdateFailure(focusChanged, failure)
}

internal interface PanelHiddenResetTarget {
    val hasView: Boolean
    var windowFlags: Int
    val isViewVisible: Boolean
    fun clearFocusAndHideView()
    fun resetRefreshRateHint(): Boolean
    fun resetBlur(): Boolean
    fun commitLayout()
    fun onPowerGuardHidden()
}

/**
 * Transitions the panel window to a completely hidden, unfocused, non-touchable state so no
 * zombie visible layer or high-refresh/blur attribute can remain after close or open rollback.
 */
internal fun applyPanelHiddenWindowState(
    coordination: OverlayWindowCoordination,
    target: PanelHiddenResetTarget
) {
    target.onPowerGuardHidden()
    coordination.markHidden()
    if (!target.hasView) return
    val targetFlags = coordination.resolvePanelWindowFlags(target.windowFlags)
    val wasVisible = target.isViewVisible
    val flagsChanged = target.windowFlags != targetFlags
    target.windowFlags = targetFlags
    target.clearFocusAndHideView()
    val refreshChanged = target.resetRefreshRateHint()
    val blurChanged = target.resetBlur()
    if (flagsChanged || wasVisible || blurChanged || refreshChanged) {
        target.commitLayout()
    }
}

/**
 * Settles the end of a panel-open animation deterministically.
 * On host detach or focus/blur sync failure, rolls back via [rollbackToHidden] before notifying
 * expanded state and refreshing edge triggers so `isPanelVisible()` and `panelVisibleNow` are
 * already `false` when triggers recalculate visibility.
 */
internal fun settlePanelOpenAnimationEnd(
    coordination: OverlayWindowCoordination,
    panelReady: Boolean,
    syncFocusAndBlur: () -> Boolean,
    rollbackToHidden: () -> Unit,
    setPanelExpanded: (Boolean) -> Unit,
    onPowerGuardExpanded: (Boolean) -> Unit,
    updateTriggerViewsVisibility: () -> Unit
): Boolean {
    if (!panelReady || !syncFocusAndBlur()) {
        rollbackToHidden()
        setPanelExpanded(false)
        updateTriggerViewsVisibility()
        return false
    }
    coordination.markOpen()
    setPanelExpanded(true)
    onPowerGuardExpanded(true)
    updateTriggerViewsVisibility()
    return true
}
