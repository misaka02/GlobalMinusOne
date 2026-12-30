package com.example.globalminusone.service.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

internal interface EyeProtectionWindowBackend<V : Any> {
    fun createView(colorArgb: Int, visible: Boolean): V
    fun updateVisual(view: V, colorArgb: Int, visible: Boolean)
    fun isVisible(view: V): Boolean
    fun setVisible(view: V, visible: Boolean)
    fun updateLayout(view: V)
    fun removeImmediate(view: V)
    fun remove(view: V)
    fun add(view: V)
}

/**
 * Owns the fullscreen non-touchable eye-protection tint overlay window, keeping authorization
 * hiding, screenshot capture hiding, and idempotent teardown out of `OverlayService`.
 */
internal class OverlayEyeProtectionWindowHost<V : Any>(
    private val backend: EyeProtectionWindowBackend<V>,
    private val isDestroying: () -> Boolean,
    private val onFailure: (code: String, failure: Exception) -> Unit
) {
    private var activeView: V? = null
    private var destroyed = false

    val isAttached: Boolean get() = activeView != null

    fun sync(enabled: Boolean, colorArgb: Int, authorizationPending: Boolean) {
        if (destroyed || isDestroying() || !enabled) {
            removeActiveView()
            return
        }
        val visible = !authorizationPending
        activeView = ensureOverlayWindowRegistered(
            existing = activeView,
            create = { backend.createView(colorArgb, visible) },
            update = { backend.updateLayout(it) },
            remove = { backend.removeImmediate(it) },
            add = { backend.add(it) },
            onFailure = { failure -> onFailure("EYE_PROTECTION_FAIL", failure) }
        )
        activeView?.let { backend.updateVisual(it, colorArgb, visible) }
    }

    fun hideForCapture(): Boolean {
        val current = activeView ?: return false
        if (!backend.isVisible(current)) return false
        backend.setVisible(current, false)
        return true
    }

    fun restoreAfterCapture(enabled: Boolean, authorizationPending: Boolean) {
        if (destroyed || isDestroying() || !enabled) return
        activeView?.let { backend.setVisible(it, !authorizationPending) }
    }

    fun destroy() {
        destroyed = true
        removeActiveView()
    }

    private fun removeActiveView() {
        val current = activeView ?: return
        activeView = null
        val failure = runCatching { backend.remove(current) }.exceptionOrNull() ?: return
        if (failure is Error) throw failure
        if (failure is IllegalArgumentException) return
        if (failure is Exception) onFailure("EYE_PROTECTION_REMOVE_FAIL", failure)
    }
}

internal fun createAndroidEyeProtectionWindowHost(
    context: Context,
    windowManager: WindowManager,
    isDestroying: () -> Boolean
): OverlayEyeProtectionWindowHost<View> {
    fun buildLayoutParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        configureFullscreenCutout(this)
    }

    val backend = object : EyeProtectionWindowBackend<View> {
        override fun createView(colorArgb: Int, visible: Boolean): View = View(context).apply {
            setBackgroundColor(colorArgb)
            visibility = if (visible) View.VISIBLE else View.GONE
        }

        override fun updateVisual(view: View, colorArgb: Int, visible: Boolean) {
            view.setBackgroundColor(colorArgb)
            view.visibility = if (visible) View.VISIBLE else View.GONE
        }

        override fun isVisible(view: View): Boolean = view.visibility == View.VISIBLE

        override fun setVisible(view: View, visible: Boolean) {
            view.visibility = if (visible) View.VISIBLE else View.GONE
        }

        override fun updateLayout(view: View) = windowManager.updateViewLayout(view, buildLayoutParams())

        override fun removeImmediate(view: View) = windowManager.removeViewImmediate(view)

        override fun remove(view: View) = windowManager.removeView(view)

        override fun add(view: View) = windowManager.addView(view, buildLayoutParams())
    }

    return OverlayEyeProtectionWindowHost(
        backend = backend,
        isDestroying = isDestroying,
        onFailure = { code, failure ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                code,
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
        }
    )
}
