package com.example.globalminusone.browser

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.policy.Android17CompatPolicy
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private val DetachingWebViewClient = object : WebViewClient() {
    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean = true
}

internal class BrowserWebViewHostCallbacks(
    val onNativeChanged: (WebView?) -> Unit,
    val onNativeFrameChanged: (FrameLayout?) -> Unit,
    val onNativeNightContextChanged: (NightModeWebViewContext?) -> Unit,
    val onNavigationState: (WebView) -> Unit,
    val onProgressChanged: (Int) -> Unit,
    val progressProvider: () -> Int,
    val onErrorChanged: (String?) -> Unit,
    val errorProvider: () -> String?,
    val onMatchesChanged: (String) -> Unit,
    val onPagePercentChanged: (Int) -> Unit,
    val onProviderUnavailable: () -> Unit,
    val onHostInputRequested: () -> Unit,
    val onClearFocus: () -> Unit,
    val onSyncNightMode: (WebView?, FrameLayout?, NightModeWebViewContext?, Boolean) -> Unit,
    val onExtractReaderContent: (WebView?) -> Unit,
    val onCancelAndApplyZoom: (WebView, Long) -> Unit,
    val onCancelZoomOnly: () -> Unit,
    val isCurrentlyVisible: () -> Boolean,
    val onPrivateProfileFailure: (String) -> Unit,
    val onPrivateSessionEnded: () -> Unit
)

/**
 * Encapsulates the native [WebView] lifecycle inside [IndependentBrowser]:
 * factory construction, hardened WebSettings, [WebViewClient] / [WebChromeClient] wiring,
 * accessibility/pause updates, and deterministic `onRelease` teardown + private profile cleanup.
 */
@Composable
internal fun IndependentBrowserWebViewHost(
    context: Context,
    tab: BrowserTab,
    session: IndependentBrowserSession,
    library: BrowserLibrary,
    privateProfile: PrivateWebProfile,
    privateMode: Boolean,
    visible: Boolean,
    browserOwnerId: String,
    jsDialogs: BrowserJsDialogController,
    customViewState: BrowserCustomViewState,
    callbacks: BrowserWebViewHostCallbacks,
    webViewportModifier: Modifier
) {
    key(tab.id, privateMode) {
        AndroidView(
            factory = { androidContext ->
                createBrowserWebViewContainer(
                    androidContext = androidContext,
                    composeContext = context,
                    tab = tab,
                    session = session,
                    library = library,
                    privateProfile = privateProfile,
                    privateMode = privateMode,
                    browserOwnerId = browserOwnerId,
                    jsDialogs = jsDialogs,
                    customViewState = customViewState,
                    callbacks = callbacks
                )
            },
            update = { frame ->
                val targetA11y = if (visible && tab.url != "about:blank") {
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
                if (frame.importantForAccessibility != targetA11y) {
                    frame.importantForAccessibility = targetA11y
                }
                if (!visible) {
                    (frame.getChildAt(0) as? WebView)?.onPause()
                }
            },
            onRelease = { frame ->
                releaseBrowserWebViewContainer(
                    frame = frame,
                    tab = tab,
                    session = session,
                    privateProfile = privateProfile,
                    privateMode = privateMode,
                    browserOwnerId = browserOwnerId,
                    jsDialogs = jsDialogs,
                    customViewState = customViewState,
                    callbacks = callbacks
                )
            },
            modifier = Modifier.fillMaxSize().then(webViewportModifier)
        )
    }
}

@Suppress("TooGenericExceptionCaught")
private fun createBrowserWebViewContainer(
    androidContext: Context,
    composeContext: Context,
    tab: BrowserTab,
    session: IndependentBrowserSession,
    library: BrowserLibrary,
    privateProfile: PrivateWebProfile,
    privateMode: Boolean,
    browserOwnerId: String,
    jsDialogs: BrowserJsDialogController,
    customViewState: BrowserCustomViewState,
    callbacks: BrowserWebViewHostCallbacks
): FrameLayout = FrameLayout(androidContext).apply {
    tag = if (privateMode) privateProfile.activeName else null
    var creating: WebView? = null
    try {
        val hostFrame = this
        val defaultUa = runCatchingCancellable { WebSettings.getDefaultUserAgent(androidContext) }.getOrNull()
        val initialNight = session.nightMode
        val nightCtx = NightModeWebViewContext(androidContext, initialNight)
        val view = (runCatchingCancellable { WebView(nightCtx) }.getOrElse { WebView(androidContext) }).also { creating = it }
        if (privateMode) privateProfile.bind(view)
        callbacks.onNativeNightContextChanged(nightCtx)
        callbacks.onNativeFrameChanged(hostFrame)
        val token = tab.callbacks.attach()
        val blockedCounter = AtomicInteger(tab.blockedCount)
        val blockedUiSyncPending = AtomicBoolean(false)
        val nightStageSynced = AtomicInteger(0)
        view.tag = token
        configureWebViewSettings(view, tab, session, defaultUa)
        PrivateWebProfile.configureThirdPartyCookies(view, privateProfile, privateMode)
        BrowserWebViewDarkController.applyNativeWebViewDarkSettings(view, hostFrame, nightCtx, initialNight)
        bindWebViewAuxiliaryListeners(view, tab, token, callbacks)
        view.webViewClient = buildBrowserWebViewClient(
            tab = tab,
            token = token,
            session = session,
            library = library,
            hostFrame = hostFrame,
            nightCtx = nightCtx,
            blockedCounter = blockedCounter,
            blockedUiSyncPending = blockedUiSyncPending,
            nightStageSynced = nightStageSynced,
            callbacks = callbacks
        )
        view.webChromeClient = createBrowserWebChromeClient(
            composeContext, tab, token, session, nightCtx, hostFrame,
            jsDialogs, customViewState, callbacks.progressProvider,
            callbacks.onProgressChanged, callbacks.onNavigationState, browserOwnerId, privateMode
        ) { w, f, nCtx, v ->
            syncNightStageIfNeeded(w, f, nCtx, v, nightStageSynced, callbacks.onSyncNightMode)
        }
        addView(view, FrameLayout.LayoutParams(-1, -1))
        callbacks.onNativeChanged(view)
        if (tab.state?.let { view.restoreState(it) } == null) view.loadUrl(tab.url)
        callbacks.onNavigationState(view)
    } catch (failure: Exception) {
        handleWebViewCreationFailure(
            hostFrame = this,
            creating = creating,
            tab = tab,
            privateProfile = privateProfile,
            privateMode = privateMode,
            failure = failure,
            callbacks = callbacks
        )
    }
}

private fun configureWebViewSettings(
    view: WebView,
    tab: BrowserTab,
    session: IndependentBrowserSession,
    defaultUa: String?
) {
    val resolvedDefaultUa = defaultUa ?: view.settings.userAgentString.orEmpty()
    view.settings.apply {
        javaScriptEnabled = tab.javascriptEnabled
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        runCatchingCancellable {
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
        }
        @Suppress("DEPRECATION")
        saveFormData = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        useWideViewPort = true
        loadWithOverviewMode = true
        loadsImagesAutomatically = true
        blockNetworkImage = session.noImageVolatile
        textZoom = tab.textZoom
        userAgentString = if (tab.desktop) desktopAgent(resolvedDefaultUa) else resolvedDefaultUa
    }
}

private fun bindWebViewAuxiliaryListeners(
    view: WebView,
    tab: BrowserTab,
    token: Long,
    callbacks: BrowserWebViewHostCallbacks
) {
    view.setDownloadListener { downloadUrl, _, _, _, _ ->
        if (tab.callbacks.accepts(token)) {
            val safeDownload = resolveBrowserDestination(downloadUrl)
            callbacks.onErrorChanged(
                if (safeDownload != null && safeDownload != "about:blank") {
                    "已拦截自动下载请求，如需下载请在菜单选择「外部打开」"
                } else {
                    "已拦截不安全的下载请求"
                }
            )
        }
    }
    view.setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            callbacks.onHostInputRequested()
            callbacks.onClearFocus()
        }
        false
    }
    view.setFindListener { index, count, _ ->
        if (tab.callbacks.accepts(token)) {
            callbacks.onMatchesChanged(if (count == 0) "0 / 0" else "${index + 1} / $count")
        }
    }
}

private fun buildBrowserWebViewClient(
    tab: BrowserTab,
    token: Long,
    session: IndependentBrowserSession,
    library: BrowserLibrary,
    hostFrame: FrameLayout,
    nightCtx: NightModeWebViewContext,
    blockedCounter: AtomicInteger,
    blockedUiSyncPending: AtomicBoolean,
    nightStageSynced: AtomicInteger,
    callbacks: BrowserWebViewHostCallbacks
): WebViewClient = object : WebViewClient() {
    override fun shouldInterceptRequest(web: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (!request.isForMainFrame &&
            BrowserAdBlocker.shouldBlockRequest(request.url?.toString(), session.adBlockVolatile)
        ) {
            val latestCount = blockedCounter.incrementAndGet()
            if (blockedUiSyncPending.compareAndSet(false, true)) {
                web.postDelayed({
                    blockedUiSyncPending.set(false)
                    if (tab.callbacks.accepts(token)) {
                        tab.blockedCount = blockedCounter.get()
                    }
                }, 250L)
            } else if (latestCount == 1) {
                web.post {
                    if (tab.callbacks.accepts(token)) tab.blockedCount = blockedCounter.get()
                }
            }
            return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
        }
        return super.shouldInterceptRequest(web, request)
    }

    override fun shouldOverrideUrlLoading(web: WebView, request: WebResourceRequest): Boolean {
        val allowed = request.url.scheme?.lowercase() in setOf("http", "https") ||
            request.url.toString() == "about:blank"
        if (!allowed && request.isForMainFrame && tab.callbacks.accepts(token)) {
            callbacks.onErrorChanged("已拦截打开外部应用的请求，留在当前浏览器")
        }
        return !allowed
    }

    override fun onPageStarted(web: WebView, url: String, icon: Bitmap?) {
        if (!tab.callbacks.accepts(token)) return
        val pageToken = tab.callbacks.advancePage()
        blockedCounter.set(0)
        nightStageSynced.set(0)
        tab.blockedCount = 0
        tab.url = url
        callbacks.onErrorChanged(null)
        callbacks.onProgressChanged(5)
        callbacks.onNavigationState(web)
        val needImmediateFilter = session.nightMode && !tab.javascriptEnabled && url != "about:blank"
        BrowserWebViewDarkController.applyCspColorFilterFallback(web, hostFrame, needImmediateFilter, session.nightMode)
        BrowserWebViewDarkController.applyNativeWebViewDarkSettings(web, hostFrame, nightCtx, session.nightMode)
        if (session.nightMode && tab.javascriptEnabled && url != "about:blank") {
            web.postDelayed({
                if (tab.callbacks.acceptsPage(token, pageToken)) {
                    callbacks.onSyncNightMode(web, hostFrame, nightCtx, true)
                }
            }, 90L)
        }
    }

    override fun onPageFinished(web: WebView, url: String) {
        if (!tab.callbacks.accepts(token)) return
        val pageToken = tab.callbacks.currentPageToken()
        tab.url = web.url ?: url
        tab.blockedCount = blockedCounter.get()
        callbacks.onProgressChanged(100)
        callbacks.onNavigationState(web)
        if (callbacks.errorProvider() == null && !session.incognitoMode && hostFrame.tag !is String) {
            library.visit(web.title.orEmpty(), tab.url)
        }
        if (tab.javascriptEnabled && tab.url != "about:blank") {
            runCatchingCancellable {
                web.evaluateJavascript(BrowserDomStyles.desktopViewportScript(tab.desktop), null)
            }
        }
        callbacks.onSyncNightMode(web, hostFrame, nightCtx, true)
        if (tab.url != "about:blank") {
            web.postDelayed({
                if (tab.callbacks.acceptsPage(token, pageToken)) {
                    callbacks.onSyncNightMode(web, hostFrame, nightCtx, true)
                }
            }, 300L)
        }
        if (tab.readerMode && tab.url != "about:blank") {
            callbacks.onExtractReaderContent(web)
        }
        callbacks.onCancelZoomOnly()
        if (callbacks.isCurrentlyVisible() && tab.url != "about:blank" && (tab.forcePageZoom || tab.pageZoomTarget != null)) {
            callbacks.onCancelAndApplyZoom(web, token)
        }
    }

    override fun onScaleChanged(web: WebView, oldScale: Float, newScale: Float) {
        if (tab.callbacks.accepts(token)) {
            callbacks.onPagePercentChanged(BrowserPageZoom.percent(newScale, web.resources.displayMetrics.density))
        }
    }

    override fun onReceivedError(web: WebView, request: WebResourceRequest, problem: WebResourceError) {
        if (request.isForMainFrame && tab.callbacks.accepts(token)) {
            callbacks.onErrorChanged(
                Android17CompatPolicy.formatBrowserMainFrameError(
                    Build.VERSION.SDK_INT, request.url?.toString(),
                    problem.errorCode, problem.description
                )
            )
            callbacks.onProgressChanged(100)
        }
    }

    override fun onReceivedHttpError(web: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame && tab.callbacks.accepts(token)) {
            callbacks.onErrorChanged("服务器返回 HTTP ${response.statusCode}")
        }
    }

    override fun onReceivedSslError(web: WebView, handler: SslErrorHandler, problem: android.net.http.SslError) {
        handler.cancel()
        if (tab.callbacks.accepts(token)) {
            callbacks.onErrorChanged("网站证书验证失败，已停止加载")
            callbacks.onProgressChanged(100)
        }
    }

    override fun onRenderProcessGone(web: WebView, detail: RenderProcessGoneDetail): Boolean {
        if (tab.callbacks.accepts(token)) {
            tab.renderFailed = true
            tab.state = null
            callbacks.onProgressChanged(100)
            callbacks.onErrorChanged("网页渲染进程已退出")
        }
        return true
    }
}

private fun handleWebViewCreationFailure(
    hostFrame: FrameLayout,
    creating: WebView?,
    tab: BrowserTab,
    privateProfile: PrivateWebProfile,
    privateMode: Boolean,
    failure: Exception,
    callbacks: BrowserWebViewHostCallbacks
) {
    var deletion: Boolean? = null
    creating?.let { view ->
        (view.tag as? Long)?.let(tab.callbacks::detach)
        runCatchingCancellable { hostFrame.removeView(view) }
        if (runCatchingCancellable { view.destroy() }.isSuccess && privateMode) {
            deletion = privateProfile.onViewDestroyed(view)
        }
        callbacks.onNativeChanged(null)
    }
    if (privateMode) {
        deletion = deletion ?: privateProfile.finishIfUnbound()
        callbacks.onPrivateSessionEnded()
        if (deletion == false) callbacks.onPrivateProfileFailure("独立无痕数据删除未确认；下次启动将重试")
    }
    callbacks.onProviderUnavailable()
    callbacks.onErrorChanged("无法创建系统网页组件：${failure.message ?: failure.javaClass.simpleName}")
}

@Suppress("TooGenericExceptionCaught")
private fun releaseBrowserWebViewContainer(
    frame: FrameLayout,
    tab: BrowserTab,
    session: IndependentBrowserSession,
    privateProfile: PrivateWebProfile,
    privateMode: Boolean,
    browserOwnerId: String,
    jsDialogs: BrowserJsDialogController,
    customViewState: BrowserCustomViewState,
    callbacks: BrowserWebViewHostCallbacks
) {
    val view = frame.getChildAt(0) as? WebView ?: return
    val token = view.tag as? Long
    val wasPrivate = frame.tag is String
    try {
        saveTabNavigationState(view, tab, token, wasPrivate)
    } finally {
        runCatchingCancellable {
            BrowserWebViewDarkController.applyCspColorFilterFallback(view, frame, false, session.nightMode)
        }
        callbacks.onCancelZoomOnly()
        callbacks.onNativeNightContextChanged(null)
        callbacks.onNativeFrameChanged(null)
        try {
            detachWebViewRuntime(view, browserOwnerId, jsDialogs, customViewState)
        } finally {
            runCatchingCancellable { frame.removeView(view) }
            val destroyed = runCatchingCancellable { view.destroy() }.isSuccess
            callbacks.onNativeChanged(null)
            if (wasPrivate) {
                finalizePrivateProfileTeardown(view, destroyed, privateProfile, privateMode, callbacks)
            }
        }
    }
}

@Suppress("TooGenericExceptionCaught")
private fun saveTabNavigationState(view: WebView, tab: BrowserTab, token: Long?, wasPrivate: Boolean) {
    try {
        if (token != null && tab.callbacks.detach(token) && !tab.renderFailed && !wasPrivate) {
            if (tab.url != "about:blank") {
                tab.pageZoomTarget = BrowserPageZoom.percent(view.scale, view.resources.displayMetrics.density)
            }
            tab.state = Bundle().also { view.saveState(it) }
        }
    } catch (failure: Exception) {
        tab.state = null
        tab.restorationError = "标签导航状态未能保存：${failure.message ?: failure.javaClass.simpleName}"
    }
}

private fun detachWebViewRuntime(
    view: WebView,
    browserOwnerId: String,
    jsDialogs: BrowserJsDialogController,
    customViewState: BrowserCustomViewState
) {
    runCatchingCancellable { view.setLayerType(View.LAYER_TYPE_NONE, null) }
    runCatchingCancellable { view.setOnTouchListener(null); view.setFindListener(null); view.setDownloadListener(null) }
    runCatchingCancellable { view.webChromeClient = null; view.webViewClient = DetachingWebViewClient }
    jsDialogs.dismissAll()
    customViewState.hide()
    BrowserFileChooserBridge.cancelForOwner(browserOwnerId)
    runCatchingCancellable { view.stopLoading(); view.onPause() }
}

private fun finalizePrivateProfileTeardown(
    view: WebView,
    destroyed: Boolean,
    privateProfile: PrivateWebProfile,
    privateMode: Boolean,
    callbacks: BrowserWebViewHostCallbacks
) {
    val deleted = if (destroyed) privateProfile.onViewDestroyed(view) else null
    if (deleted != null) {
        callbacks.onPrivateProfileFailure(
            if (deleted) "独立无痕网站数据已删除" else "独立无痕数据删除未确认；下次启动将重试"
        )
    } else if (!destroyed) {
        callbacks.onPrivateProfileFailure("独立无痕窗口销毁未确认；下次启动将重试清理")
    }
    if (privateMode) callbacks.onPrivateSessionEnded()
}
