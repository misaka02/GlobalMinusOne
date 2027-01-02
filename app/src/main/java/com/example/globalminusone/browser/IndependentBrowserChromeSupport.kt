package com.example.globalminusone.browser

import android.content.Context
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.ui.AppIcons
import kotlin.math.abs

internal sealed interface BrowserJsDialogState {
    val url: String
    val message: String

    data class Alert(override val url: String, override val message: String) : BrowserJsDialogState
    data class Confirm(override val url: String, override val message: String) : BrowserJsDialogState
    data class Prompt(
        override val url: String,
        override val message: String,
        val defaultValue: String
    ) : BrowserJsDialogState
}

/** Ensures every WebView JsResult / JsPromptResult finishes cleanly without freezing WebView. */
internal class BrowserJsDialogController {
    var activeDialog by mutableStateOf<BrowserJsDialogState?>(null)
        private set

    private var onConfirmCb: ((String?) -> Unit)? = null
    private var onCancelCb: (() -> Unit)? = null
    private var resolved = true

    fun showAlert(url: String, message: String, confirm: () -> Unit, cancel: () -> Unit) {
        replaceActive(BrowserJsDialogState.Alert(url, message), { _ -> confirm() }, cancel)
    }

    fun showConfirm(url: String, message: String, confirm: () -> Unit, cancel: () -> Unit) {
        replaceActive(BrowserJsDialogState.Confirm(url, message), { _ -> confirm() }, cancel)
    }

    fun showPrompt(
        url: String,
        message: String,
        defaultValue: String,
        confirm: (String) -> Unit,
        cancel: () -> Unit
    ) {
        replaceActive(BrowserJsDialogState.Prompt(url, message, defaultValue), { input -> confirm(input.orEmpty()) }, cancel)
    }

    fun confirm(promptInput: String? = null) {
        if (resolved) return
        val cb = onConfirmCb
        clearCallbacks()
        cb?.invoke(promptInput)
    }

    fun cancel() {
        if (resolved) return
        val cb = onCancelCb
        clearCallbacks()
        cb?.invoke()
    }

    fun dismissAll() {
        cancel()
    }

    private fun replaceActive(
        next: BrowserJsDialogState,
        confirm: (String?) -> Unit,
        cancel: () -> Unit
    ) {
        if (!resolved) this.cancel()
        onConfirmCb = confirm
        onCancelCb = cancel
        resolved = false
        activeDialog = next
    }

    private fun clearCallbacks() {
        resolved = true
        activeDialog = null
        onConfirmCb = null
        onCancelCb = null
    }
}

internal class BrowserCustomViewState {
    var customView by mutableStateOf<View?>(null)
        private set
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var ownerToken: Long? = null

    fun show(view: View, cb: WebChromeClient.CustomViewCallback?, ownerToken: Long? = null) {
        if (customView != null && customView !== view) {
            hide()
        }
        customView = view
        attachCallback(cb, ownerToken)
    }

    internal fun attachCallback(cb: WebChromeClient.CustomViewCallback?, ownerToken: Long? = null) {
        if (callback != null && callback !== cb) {
            hide()
        }
        callback = cb
        this.ownerToken = ownerToken
    }

    fun hide(expectedOwnerToken: Long? = null) {
        if (expectedOwnerToken != null && ownerToken != null && ownerToken != expectedOwnerToken) return
        val cb = callback
        ownerToken = null
        callback = null
        customView = null
        runCatchingCancellable { cb?.onCustomViewHidden() }
    }
}

internal enum class PrivateHideAction {
    KEEP_ACTIVE,
    CLEAR_IMMEDIATELY,
    START_GRACE_TIMER
}

internal fun resolvePrivateHideAction(
    visible: Boolean,
    privateMode: Boolean,
    gracePeriodSec: Int,
    suspendClear: Boolean = false
): PrivateHideAction = when {
    visible || !privateMode || suspendClear -> PrivateHideAction.KEEP_ACTIVE
    gracePeriodSec <= 0 -> PrivateHideAction.CLEAR_IMMEDIATELY
    else -> PrivateHideAction.START_GRACE_TIMER
}

internal class PrivateGraceController {
    private var clearAtMs: Long? = null

    val isScheduled: Boolean
        get() = clearAtMs != null

    fun schedule(gracePeriodSec: Int, nowMs: Long): PrivateHideAction {
        if (gracePeriodSec <= 0) {
            clearAtMs = null
            return PrivateHideAction.CLEAR_IMMEDIATELY
        }
        clearAtMs = nowMs + gracePeriodSec * 1000L
        return PrivateHideAction.START_GRACE_TIMER
    }

    /**
     * Resolves hide behavior without resetting an already active grace deadline on recomposition;
     * if the user shortens [gracePeriodSec], tightens the deadline accordingly.
     */
    fun resolveForHide(gracePeriodSec: Int, nowMs: Long): PrivateHideAction {
        if (gracePeriodSec <= 0) {
            clearAtMs = null
            return PrivateHideAction.CLEAR_IMMEDIATELY
        }
        val targetDeadline = nowMs + gracePeriodSec * 1000L
        val existing = clearAtMs
        clearAtMs = if (existing != null) minOf(existing, targetDeadline) else targetDeadline
        return PrivateHideAction.START_GRACE_TIMER
    }

    fun remainingDelayMs(nowMs: Long): Long? = clearAtMs?.let { (it - nowMs).coerceAtLeast(0L) }

    fun cancelOnVisible() {
        clearAtMs = null
    }

    fun isExpired(nowMs: Long): Boolean = clearAtMs?.let { nowMs >= it } ?: false
}

internal fun createBrowserWebChromeClient(
    context: Context,
    tab: BrowserTab,
    token: Long,
    session: IndependentBrowserSession,
    nightCtx: NightModeWebViewContext,
    hostFrame: FrameLayout,
    jsDialogs: BrowserJsDialogController,
    customViewState: BrowserCustomViewState,
    progressProvider: () -> Int,
    onProgressUpdate: (Int) -> Unit,
    onNavigationUpdate: (WebView) -> Unit,
    browserOwnerId: String = "",
    isPrivate: Boolean = false,
    onNightStageSync: (WebView, FrameLayout, NightModeWebViewContext, Int) -> Unit
): WebChromeClient = object : WebChromeClient() {
    override fun onProgressChanged(web: WebView, value: Int) {
        if (!tab.callbacks.accepts(token)) return
        if (value == 100 || value == 0 || abs(value - progressProvider()) >= 6) {
            onProgressUpdate(value)
        }
        onNavigationUpdate(web)
        if (session.nightMode && tab.javascriptEnabled && tab.url != "about:blank") {
            onNightStageSync(web, hostFrame, nightCtx, value)
        }
    }

    override fun onReceivedTitle(web: WebView, title: String?) {
        if (!tab.callbacks.accepts(token)) return
        tab.title = if (tab.url == "about:blank") "新标签页" else title?.takeIf { it.isNotBlank() } ?: "网页"
    }

    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
        val safeResult = result ?: return false
        if (!tab.callbacks.accepts(token)) {
            safeResult.cancel()
            return true
        }
        jsDialogs.showAlert(
            url.orEmpty(),
            message.orEmpty(),
            confirm = { runCatchingCancellable { safeResult.confirm() } },
            cancel = { runCatchingCancellable { safeResult.cancel() } }
        )
        return true
    }

    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
        val safeResult = result ?: return false
        if (!tab.callbacks.accepts(token)) {
            safeResult.cancel()
            return true
        }
        jsDialogs.showConfirm(
            url.orEmpty(),
            message.orEmpty(),
            confirm = { runCatchingCancellable { safeResult.confirm() } },
            cancel = { runCatchingCancellable { safeResult.cancel() } }
        )
        return true
    }

    override fun onJsPrompt(
        view: WebView?,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult?
    ): Boolean {
        val safeResult = result ?: return false
        if (!tab.callbacks.accepts(token)) {
            safeResult.cancel()
            return true
        }
        jsDialogs.showPrompt(
            url.orEmpty(),
            message.orEmpty(),
            defaultValue.orEmpty(),
            confirm = { value -> runCatchingCancellable { safeResult.confirm(value) } },
            cancel = { runCatchingCancellable { safeResult.cancel() } }
        )
        return true
    }

    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        val cb = filePathCallback ?: return false
        if (!tab.callbacks.accepts(token)) {
            runCatchingCancellable { cb.onReceiveValue(null) }
            return true
        }
        return BrowserFileChooserBridge.launch(context, fileChooserParams, cb, browserOwnerId, isPrivate)
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        val target = view ?: run {
            runCatchingCancellable { callback?.onCustomViewHidden() }
            return
        }
        if (!tab.callbacks.accepts(token)) {
            runCatchingCancellable { callback?.onCustomViewHidden() }
            return
        }
        customViewState.show(target, callback, ownerToken = token)
    }

    override fun onHideCustomView() {
        if (!tab.callbacks.accepts(token)) return
        customViewState.hide(expectedOwnerToken = token)
    }
}

@Composable
internal fun BrowserJsDialogOverlay(controller: BrowserJsDialogController) {
    val dialog = controller.activeDialog ?: return
    var promptText by remember(dialog) {
        mutableStateOf((dialog as? BrowserJsDialogState.Prompt)?.defaultValue.orEmpty())
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = interaction, indication = null) { controller.cancel() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .clickable(interactionSource = interaction, indication = null) { }
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = dialog.url.ifBlank { "网页提示" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dialog.message.ifBlank { "网页请求交互确认" },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState())
                )
                if (dialog is BrowserJsDialogState.Prompt) {
                    BrowserWellTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    if (dialog !is BrowserJsDialogState.Alert) {
                        BrowserTextAction(
                            onClick = { controller.cancel() },
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ) {
                            Text("取消")
                        }
                    }
                    BrowserTonalAction(onClick = { controller.confirm(promptText) }, emphasized = true) {
                        Text("确定")
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserFullscreenVideoOverlay(state: BrowserCustomViewState) {
    val activeView = state.customView ?: return
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx -> FrameLayout(ctx) },
            update = { container ->
                if (container.childCount != 1 || container.getChildAt(0) !== activeView) {
                    container.removeAllViews()
                    (activeView.parent as? ViewGroup)?.removeView(activeView)
                    container.addView(
                        activeView,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            },
            onRelease = { container -> container.removeAllViews() },
            modifier = Modifier.fillMaxSize()
        )
        IconButton(
            onClick = { state.hide() },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .size(40.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
        ) {
            Icon(AppIcons.Close, contentDescription = "退出全屏", tint = Color.White)
        }
    }
}

internal fun syncNightStageIfNeeded(
    web: WebView,
    frame: FrameLayout,
    nightCtx: NightModeWebViewContext,
    progressValue: Int,
    stageAtomic: java.util.concurrent.atomic.AtomicInteger,
    syncNightMode: (WebView, FrameLayout, NightModeWebViewContext, Boolean) -> Unit
) {
    val stage = when {
        progressValue >= 70 -> 2
        progressValue >= 25 -> 1
        else -> 0
    }
    if (stage > stageAtomic.get() && stageAtomic.compareAndSet(stageAtomic.get(), stage)) {
        syncNightMode(web, frame, nightCtx, true)
    }
}
