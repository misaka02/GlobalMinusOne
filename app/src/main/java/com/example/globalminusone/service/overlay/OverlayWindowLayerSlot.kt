package com.example.globalminusone.service.overlay

import android.content.Context
import android.view.View
import android.view.WindowManager
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

internal interface IntentionalDetachAware {
    fun markIntentionalRemove()
}

internal fun isOverlayWindowAttachedState(isAttachedToWindow: Boolean, hasParent: Boolean): Boolean =
    isAttachedToWindow || hasParent

internal fun View.isOverlayWindowAttached(): Boolean =
    isOverlayWindowAttachedState(isAttachedToWindow = isAttachedToWindow, hasParent = parent != null)

internal class AndroidManagedOverlaySlot<V : View>(
    private val defaultContext: Context,
    private val defaultManager: WindowManager,
    private val onBeforeRemove: (V) -> Unit = {}
) {
    private val slot = ManagedOverlaySlot<V, WindowManager>(defaultManager)
    private val markAndBeforeRemove: (V) -> Unit = { v ->
        (v as? IntentionalDetachAware)?.markIntentionalRemove()
        onBeforeRemove(v)
    }
    val view: V? get() = slot.view
    val registeredType: Int? get() = slot.registeredType
    val lastAccessibilityError: String? get() = slot.lastAccessibilityError

    fun resetAccessibilityFailure() = slot.resetAccessibilityFailure()

    fun sync(
        highestOverlay: Boolean,
        accessibilityTarget: AccessibilityWindowTarget?,
        params: WindowManager.LayoutParams,
        createView: (Context) -> V,
        onAfterUpdate: (V) -> Unit = {},
        onFailure: (Throwable) -> Unit
    ): V? = slot.sync(
        highestOverlay = highestOverlay,
        accessibilityAvailable = accessibilityTarget != null,
        resolveAccessibilityManager = { accessibilityTarget?.windowManager },
        createView = { mgr ->
            val ctx = if (accessibilityTarget != null && mgr === accessibilityTarget.windowManager) {
                accessibilityTarget.context
            } else {
                defaultContext
            }
            createView(ctx)
        },
        add = { mgr, v, targetType ->
            mgr.addView(v, cloneLayoutParamsForFreshAttach(params, targetType))
        },
        update = { mgr, v, targetType ->
            preserveAttachedTokenForUpdate(v, params, targetType)
            mgr.updateViewLayout(v, params)
            onAfterUpdate(v)
        },
        removeImmediate = { mgr, v -> mgr.removeViewImmediate(v) },
        isAttached = { v -> v.isOverlayWindowAttached() },
        onBeforeRemove = markAndBeforeRemove,
        onFailure = onFailure
    )

    fun updateLayout(view: View, params: WindowManager.LayoutParams) {
        @Suppress("UNCHECKED_CAST")
        val typed = view as? V
        if (typed != null && slot.view === typed) {
            slot.updateLayout(typed) { mgr, v, regType ->
                preserveAttachedTokenForUpdate(v, params, regType)
                mgr.updateViewLayout(v, params)
            }
        } else {
            defaultManager.updateViewLayout(view, params)
        }
    }

    fun remove(): Boolean = slot.remove(onBeforeRemove = markAndBeforeRemove) { mgr, v -> mgr.removeViewImmediate(v) }
}

/**
 * Tracks a single floating auxiliary window (`EdgeTriggerView` / `SuspensionBallView`) across
 * `TYPE_APPLICATION_OVERLAY` and `TYPE_ACCESSIBILITY_OVERLAY`, recreating Views on layer switches
 * so each WindowManager owns a View built with matching Context and token-free LayoutParams.
 */
internal class ManagedOverlaySlot<V : Any, M : Any>(
    private val defaultManager: M
) {
    var view: V? = null
        private set
    var registeredManager: M? = null
        private set
    var registeredType: Int? = null
        private set
    var lastAccessibilityError: String? = null
        private set
    private var accessibilityFailed = false

    fun resetAccessibilityFailure() {
        accessibilityFailed = false
        lastAccessibilityError = null
    }

    fun sync(
        highestOverlay: Boolean,
        accessibilityAvailable: Boolean,
        resolveAccessibilityManager: () -> M?,
        createView: (M) -> V,
        add: (M, V, Int) -> Unit,
        update: (M, V, Int) -> Unit,
        removeImmediate: (M, V) -> Unit,
        isAttached: (V) -> Boolean = { true },
        onBeforeRemove: (V) -> Unit = {},
        onFailure: (Throwable) -> Unit = {}
    ): V? {
        val accManager = if (highestOverlay && accessibilityAvailable && !accessibilityFailed) {
            resolveAccessibilityManager()
        } else null
        val useAccessibility = accManager != null
        val desiredType = if (useAccessibility) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        val desiredManager = accManager ?: defaultManager

        val currentView = view
        if (currentView != null && (registeredType != desiredType || registeredManager !== desiredManager)) {
            val detachErr = detachFromCurrentManager(currentView, onBeforeRemove, removeImmediate)
            if (detachErr != null) {
                onFailure(detachErr)
                return null
            }
            view = null
        }

        val existingSameLayer = view
        if (existingSameLayer != null && registeredManager === desiredManager && registeredType == desiredType) {
            val updated = runCatching {
                check(isAttached(existingSameLayer)) { "View detached from window" }
                update(desiredManager, existingSameLayer, desiredType)
            }
            if (updated.isSuccess) {
                if (useAccessibility) lastAccessibilityError = null
                return existingSameLayer
            }
            val updateErr = updated.exceptionOrNull()
            if (updateErr is Error) throw updateErr
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "SLOT_REATTACH",
                "type=$desiredType reason=${updateErr?.let(::formatOverlayFailureReason) ?: "unknown"}"
            )
            val detachErr = detachFromCurrentManager(existingSameLayer, onBeforeRemove, removeImmediate)
            if (detachErr != null) {
                onFailure(detachErr)
                return null
            }
            view = null
        }

        val activeView = createView(desiredManager)
        val added = runCatching { add(desiredManager, activeView, desiredType) }
        if (added.isSuccess) {
            view = activeView
            registeredManager = desiredManager
            registeredType = desiredType
            if (useAccessibility) lastAccessibilityError = null
            return activeView
        }

        val err = added.exceptionOrNull()!!
        if (err is Error) throw err
        onFailure(err)
        cleanupFailedAddView(desiredManager, activeView, onBeforeRemove, removeImmediate)
        if (!useAccessibility) {
            view = null
            registeredManager = null
            registeredType = null
            return null
        }

        accessibilityFailed = true
        lastAccessibilityError = formatOverlayFailureReason(err)
        val fallbackType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val fallbackView = createView(defaultManager)
        val fallbackAdded = runCatching { add(defaultManager, fallbackView, fallbackType) }
        if (fallbackAdded.isSuccess) {
            view = fallbackView
            registeredManager = defaultManager
            registeredType = fallbackType
            return fallbackView
        }
        val fallbackErr = fallbackAdded.exceptionOrNull()
        if (fallbackErr is Error) throw fallbackErr
        fallbackErr?.let(onFailure)
        cleanupFailedAddView(defaultManager, fallbackView, onBeforeRemove, removeImmediate)
        view = null
        registeredManager = null
        registeredType = null
        return null
    }

    fun updateLayout(
        target: V,
        update: (M, V, Int) -> Unit
    ) {
        if (view !== target) return
        val regType = registeredType ?: WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        update(registeredManager ?: defaultManager, target, regType)
    }

    fun remove(
        onBeforeRemove: (V) -> Unit = {},
        removeImmediate: (M, V) -> Unit
    ): Boolean {
        val current = view ?: return true
        if (detachFromCurrentManager(current, onBeforeRemove, removeImmediate) != null) {
            return false
        }
        view = null
        return true
    }

    private fun cleanupFailedAddView(
        manager: M,
        target: V,
        onBeforeRemove: (V) -> Unit,
        removeImmediate: (M, V) -> Unit
    ): Throwable? {
        val beforeErr = runCatching { onBeforeRemove(target) }.exceptionOrNull()
        if (beforeErr is Error) throw beforeErr
        if (beforeErr != null) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "SLOT_BEFORE_REMOVE_FAIL",
                formatOverlayFailureReason(beforeErr).orEmpty()
            )
        }
        val removeErr = runCatching { removeImmediate(manager, target) }.exceptionOrNull()
        if (removeErr is Error) throw removeErr
        if (removeErr != null && removeErr !is IllegalArgumentException) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "SLOT_ROLLBACK_REMOVE_FAIL",
                formatOverlayFailureReason(removeErr).orEmpty()
            )
            return removeErr
        }
        return null
    }

    private fun detachFromCurrentManager(
        current: V,
        onBeforeRemove: (V) -> Unit,
        removeImmediate: (M, V) -> Unit
    ): Throwable? {
        val activeManager = registeredManager ?: defaultManager
        val removeErr = cleanupFailedAddView(activeManager, current, onBeforeRemove, removeImmediate)
        if (removeErr != null) return removeErr
        registeredManager = null
        registeredType = null
        return null
    }
}
