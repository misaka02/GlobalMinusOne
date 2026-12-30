package com.example.globalminusone.service.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

internal interface BrightnessWindowBackend<V : Any> {
    fun canDrawOverlays(): Boolean
    fun createView(hidden: Boolean): V
    fun setHidden(view: V, hidden: Boolean)
    fun update(view: V, brightness: Float, hidden: Boolean)
    fun add(view: V, brightness: Float, hidden: Boolean)
    fun removeImmediate(view: V)
    fun remove(view: V)
    fun registerScreenOffReceiver(receiver: BroadcastReceiver)
    fun unregisterScreenOffReceiver(receiver: BroadcastReceiver)
}

/**
 * Owns the lightweight `1x1` transparent `TYPE_APPLICATION_OVERLAY` window used to enforce a
 * panel-requested `screenBrightness` override over foreground video apps (e.g. Bilibili),
 * together with `ACTION_SCREEN_OFF` cleanup.
 */
internal class OverlayBrightnessWindowHost<V : Any>(
    private val backend: BrightnessWindowBackend<V>,
    private val isDestroying: () -> Boolean,
    private val isAuthorizationPending: () -> Boolean,
    private val syncPanelBrightness: (Float) -> Unit,
    private val onScreenOff: () -> Unit,
    private val onFailure: (code: String, failure: Exception) -> Unit = { code, failure ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            code,
            "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
        )
    }
) {
    private var overrideView: V? = null
    private var screenOffRegistered = false
    private var destroyed = false

    val isAttached: Boolean get() = overrideView != null
    val isDestroyed: Boolean get() = destroyed
    val isScreenOffRegistered: Boolean get() = screenOffRegistered

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            handleScreenOffBroadcast(intent?.action)
        }
    }

    internal fun handleScreenOffBroadcast(action: String?) {
        if (destroyed || isDestroying()) return
        if (action == Intent.ACTION_SCREEN_OFF) onScreenOff()
    }

    fun registerScreenOff() {
        if (destroyed || isDestroying() || screenOffRegistered) return
        val failure = runCatching { backend.registerScreenOffReceiver(screenOffReceiver) }.exceptionOrNull()
        if (failure == null) {
            screenOffRegistered = true
        } else {
            if (failure is Error) throw failure
            if (failure is Exception) onFailure("BRIGHTNESS_RECEIVER_REGISTER_FAIL", failure)
        }
    }

    fun apply(brightness: Float) {
        if (destroyed || isDestroying()) {
            removeOverrideView()
            return
        }
        val normalized = normalizeBrightnessOverride(brightness)
        syncPanelBrightness(normalized)
        if (normalized >= 0f && backend.canDrawOverlays()) {
            val hidden = isAuthorizationPending()
            overrideView = ensureOverlayWindowRegistered(
                existing = overrideView,
                create = { backend.createView(hidden) },
                update = { backend.update(it, normalized, hidden) },
                remove = { backend.removeImmediate(it) },
                add = { backend.add(it, normalized, hidden) },
                onFailure = { failure -> onFailure("BRIGHTNESS_REGISTER_FAIL", failure) }
            )
            overrideView?.let { backend.setHidden(it, hidden) }
        } else {
            removeOverrideView()
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        if (screenOffRegistered) {
            screenOffRegistered = false
            val failure = runCatching { backend.unregisterScreenOffReceiver(screenOffReceiver) }.exceptionOrNull()
            if (failure != null) {
                if (failure is Error) throw failure
                if (failure !is IllegalArgumentException && failure is Exception) {
                    onFailure("BRIGHTNESS_RECEIVER_UNREGISTER_FAIL", failure)
                }
            }
        }
        removeOverrideView()
    }

    private fun removeOverrideView() {
        val current = overrideView ?: return
        overrideView = null
        val failure = runCatching { backend.remove(current) }.exceptionOrNull() ?: return
        if (failure is Error) throw failure
        if (failure is IllegalArgumentException) return
        if (failure is Exception) onFailure("BRIGHTNESS_REMOVE_FAIL", failure)
    }

    companion object {
        const val BRIGHTNESS_OVERRIDE_NONE: Float = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

        internal fun normalizeBrightnessOverride(brightness: Float): Float = when {
            !brightness.isFinite() -> BRIGHTNESS_OVERRIDE_NONE
            brightness < 0f -> BRIGHTNESS_OVERRIDE_NONE
            else -> brightness.coerceIn(0f, 1f)
        }
    }
}

internal fun createAndroidBrightnessWindowHost(
    context: Context,
    windowManager: WindowManager,
    isDestroying: () -> Boolean,
    isAuthorizationPending: () -> Boolean,
    syncPanelBrightness: (Float) -> Unit,
    onScreenOff: () -> Unit
): OverlayBrightnessWindowHost<View> {
    fun buildLayoutParams(brightness: Float): WindowManager.LayoutParams = WindowManager.LayoutParams(
        1,
        1,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        alpha = 1f
        screenBrightness = brightness
    }

    val backend = object : BrightnessWindowBackend<View> {
        override fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)
        override fun createView(hidden: Boolean): View = View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = if (hidden) View.GONE else View.VISIBLE
        }
        override fun setHidden(view: View, hidden: Boolean) {
            view.visibility = if (hidden) View.GONE else View.VISIBLE
        }
        override fun update(view: View, brightness: Float, hidden: Boolean) {
            windowManager.updateViewLayout(view, buildLayoutParams(brightness))
        }
        override fun add(view: View, brightness: Float, hidden: Boolean) {
            windowManager.addView(view, buildLayoutParams(brightness))
        }
        override fun removeImmediate(view: View) = windowManager.removeViewImmediate(view)
        override fun remove(view: View) = windowManager.removeView(view)
        override fun registerScreenOffReceiver(receiver: BroadcastReceiver) {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        override fun unregisterScreenOffReceiver(receiver: BroadcastReceiver) {
            context.unregisterReceiver(receiver)
        }
    }
    return OverlayBrightnessWindowHost(
        backend = backend,
        isDestroying = isDestroying,
        isAuthorizationPending = isAuthorizationPending,
        syncPanelBrightness = syncPanelBrightness,
        onScreenOff = onScreenOff
    )
}
