package com.example.globalminusone.service.overlay

import android.content.Context
import android.os.Build
import android.os.IBinder
import android.view.KeyEvent
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy

internal interface PanelInputHost {
    val remoteOwnsInput: Boolean
    val authorizationPending: Boolean
    fun hideHostIme(windowToken: IBinder?)
    fun clearComposeInputFocus()
    fun handleContentBack(): Boolean
    fun animateClosePanel()
}

/** The IME back sequence survives pre-IME dispatch until its corresponding UP. */
internal class PanelImeBackState {
    private var imeBackDownTime: Long? = null

    fun recordDown(repeatCount: Int, imeDownTime: () -> Long?) {
        if (repeatCount == 0) imeBackDownTime = imeDownTime()
    }

    fun matches(downTime: Long): Boolean = imeBackDownTime == downTime

    fun consumeUp(downTime: Long): Boolean {
        val fromIme = imeBackDownTime == downTime
        imeBackDownTime = null
        return fromIme
    }

    fun reset() {
        imeBackDownTime = null
    }
}

internal class PanelKeyInputController(
    private val host: PanelInputHost,
    private val imeBackState: PanelImeBackState = PanelImeBackState()
) {
    private fun handleHostImeBack(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        downTime: Long,
        isCanceled: Boolean,
        isImeVisible: () -> Boolean,
        windowToken: () -> IBinder?
    ): Boolean {
        if (!TabletAdaptiveUiPolicy.isDismissKeyCode(keyCode)) return false
        if (host.remoteOwnsInput || host.authorizationPending) {
            imeBackState.reset()
            return false
        }
        when (action) {
            KeyEvent.ACTION_DOWN -> {
                imeBackState.recordDown(repeatCount) {
                    // Remember the IME before it can hide during pre-IME dispatch.
                    // Keep focus until UP, so that UP cannot reach the underlying app.
                    if (isImeVisible()) downTime else null
                }
                return imeBackState.matches(downTime)
            }
            KeyEvent.ACTION_UP -> {
                val fromIme = imeBackState.consumeUp(downTime)
                if (!fromIme) return false
                if (!isCanceled) {
                    host.hideHostIme(windowToken())
                    host.clearComposeInputFocus()
                }
                return true
            }
        }
        return false
    }

    fun dispatchKeyEventPreIme(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        downTime: Long,
        isCanceled: Boolean,
        isImeVisible: () -> Boolean,
        windowToken: () -> IBinder?,
        dispatchSuper: () -> Boolean
    ): Boolean {
        if (handleHostImeBack(keyCode, action, repeatCount, downTime, isCanceled, isImeVisible, windowToken)) {
            return true
        }
        return dispatchSuper()
    }

    fun dispatchKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        downTime: Long,
        isCanceled: Boolean,
        sdkInt: Int,
        isImeVisible: () -> Boolean,
        windowToken: () -> IBinder?,
        dispatchSuper: () -> Boolean
    ): Boolean {
        if (handleHostImeBack(keyCode, action, repeatCount, downTime, isCanceled, isImeVisible, windowToken)) {
            return true
        }
        val blocked = host.remoteOwnsInput || host.authorizationPending
        if (dispatchWithCallFallbackGuard(sdkInt, keyCode, action, dispatchSuper)) {
            return true
        }
        val isActionDown = action == KeyEvent.ACTION_DOWN
        if (TabletAdaptiveUiPolicy.shouldConsumeEscapeKeyDown(keyCode, isActionDown, blocked)) return true
        if (!blocked && TabletAdaptiveUiPolicy.isDismissKeyCode(keyCode) && action == KeyEvent.ACTION_UP) {
            if (isCanceled) return true
            if (keyCode == KeyEvent.KEYCODE_ESCAPE) host.clearComposeInputFocus()
            if (!host.handleContentBack()) host.animateClosePanel()
            return true
        }
        return false
    }
}

internal class PanelInputFrameLayout(context: Context, host: PanelInputHost) : FrameLayout(context) {
    private val controller = PanelKeyInputController(host)

    private fun isImeVisible(): Boolean =
        ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean =
        controller.dispatchKeyEventPreIme(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            downTime = event.downTime,
            isCanceled = event.isCanceled,
            isImeVisible = ::isImeVisible,
            windowToken = ::getWindowToken,
            dispatchSuper = { super.dispatchKeyEventPreIme(event) }
        )

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        controller.dispatchKeyEvent(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            downTime = event.downTime,
            isCanceled = event.isCanceled,
            sdkInt = Build.VERSION.SDK_INT,
            isImeVisible = ::isImeVisible,
            windowToken = ::getWindowToken,
            dispatchSuper = { super.dispatchKeyEvent(event) }
        )
}
