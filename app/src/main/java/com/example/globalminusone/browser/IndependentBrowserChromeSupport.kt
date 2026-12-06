package com.example.globalminusone.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.globalminusone.FileAccessActivity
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

    fun show(view: View, cb: WebChromeClient.CustomViewCallback?) {
        if (customView != null && customView !== view) {
            hide()
        }
        customView = view
        callback = cb
    }

    fun hide() {
        val cb = callback
        callback = null
        customView = null
        runCatching { cb?.onCustomViewHidden() }
    }
}

/** Relays WebChromeClient file upload callbacks safely through [FileAccessActivity]. */
internal object BrowserFileChooserBridge {
    private const val EXTRA_ACCEPT_TYPES = "browser_upload_accept_types"
    private const val EXTRA_ALLOW_MULTIPLE = "browser_upload_allow_multiple"

    private val lock = Any()
    private var pendingCallback: ValueCallback<Array<Uri>>? = null

    fun launch(
        context: Context,
        params: WebChromeClient.FileChooserParams?,
        callback: ValueCallback<Array<Uri>>
    ): Boolean {
        val previous = synchronized(lock) {
            val prev = pendingCallback
            pendingCallback = callback
            prev
        }
        previous?.let { runCatching { it.onReceiveValue(null) } }
        val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val acceptTypes = params?.acceptTypes.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
        val intent = Intent(context, FileAccessActivity::class.java).apply {
            action = FileAccessActivity.ACTION_PICK_BROWSER_UPLOAD
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(EXTRA_ALLOW_MULTIPLE, allowMultiple)
            putExtra(EXTRA_ACCEPT_TYPES, acceptTypes)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            cancelPending()
            false
        }
    }

    fun buildChooserIntent(source: Intent): Intent {
        val allowMultiple = source.getBooleanExtra(EXTRA_ALLOW_MULTIPLE, false)
        val rawAccepts = source.getStringArrayExtra(EXTRA_ACCEPT_TYPES).orEmpty()
            .filter { it.contains('/') }
            .distinct()
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = rawAccepts.singleOrNull() ?: "*/*"
            if (rawAccepts.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, rawAccepts.toTypedArray())
            }
            if (allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun completeFromActivityResult(resultCode: Int, data: Intent?) {
        val cb = synchronized(lock) { pendingCallback.also { pendingCallback = null } } ?: return
        val uris = if (resultCode != Activity.RESULT_OK || data == null) {
            null
        } else {
            val collected = ArrayList<Uri>()
            data.data?.let(collected::add)
            data.clipData?.let { clip ->
                for (idx in 0 until clip.itemCount) {
                    clip.getItemAt(idx)?.uri?.let(collected::add)
                }
            }
            collected.distinct().takeIf { it.isNotEmpty() }?.toTypedArray()
        }
        runCatching { cb.onReceiveValue(uris) }
    }

    fun cancelPending() {
        val cb = synchronized(lock) { pendingCallback.also { pendingCallback = null } } ?: return
        runCatching { cb.onReceiveValue(null) }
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
    gracePeriodSec: Int
): PrivateHideAction = when {
    visible || !privateMode -> PrivateHideAction.KEEP_ACTIVE
    gracePeriodSec <= 0 -> PrivateHideAction.CLEAR_IMMEDIATELY
    else -> PrivateHideAction.START_GRACE_TIMER
}

internal class PrivateGraceController {
    private var clearAtMs: Long? = null

    fun schedule(gracePeriodSec: Int, nowMs: Long): PrivateHideAction {
        if (gracePeriodSec <= 0) {
            clearAtMs = null
            return PrivateHideAction.CLEAR_IMMEDIATELY
        }
        clearAtMs = nowMs + gracePeriodSec * 1000L
        return PrivateHideAction.START_GRACE_TIMER
    }

    fun cancelOnVisible() {
        clearAtMs = null
    }

    fun isExpired(nowMs: Long): Boolean = clearAtMs?.let { nowMs >= it } ?: false
}

@Suppress("LongParameterList")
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
            confirm = { runCatching { safeResult.confirm() } },
            cancel = { runCatching { safeResult.cancel() } }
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
            confirm = { runCatching { safeResult.confirm() } },
            cancel = { runCatching { safeResult.cancel() } }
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
            confirm = { value -> runCatching { safeResult.confirm(value) } },
            cancel = { runCatching { safeResult.cancel() } }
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
            runCatching { cb.onReceiveValue(null) }
            return true
        }
        return BrowserFileChooserBridge.launch(context, fileChooserParams, cb)
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        val target = view ?: run {
            runCatching { callback?.onCustomViewHidden() }
            return
        }
        customViewState.show(target, callback)
    }

    override fun onHideCustomView() {
        customViewState.hide()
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
                    style = MaterialTheme.typography.bodyMedium
                )
                if (dialog is BrowserJsDialogState.Prompt) {
                    OutlinedTextField(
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
                        TextButton(onClick = { controller.cancel() }) {
                            Text("取消")
                        }
                    }
                    Button(onClick = { controller.confirm(promptText) }) {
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
