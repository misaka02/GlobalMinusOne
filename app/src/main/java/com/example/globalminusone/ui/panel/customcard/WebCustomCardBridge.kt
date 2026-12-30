package com.example.globalminusone.ui.panel.customcard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.annotation.Keep
import androidx.compose.ui.graphics.Color
import androidx.webkit.WebViewAssetLoader
import com.example.globalminusone.browser.BrowserWebViewDarkController
import com.example.globalminusone.browser.NightModeWebViewContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardManifestValidator
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.customcard.CustomCardBridgeGuard
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.system.readPrimaryClipTextSafely
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val MAX_SINGLE_CARD_ASSET_BYTES = CustomCardPackageStore.MAX_EXTRACTED_BYTES.toLong()

internal fun readBoundedCardAssetBytes(file: File, maxBytes: Long = MAX_SINGLE_CARD_ASSET_BYTES): ByteArray? {
    if (!file.isFile) return null
    val len = file.length()
    if (len < 0L || len > maxBytes) return null
    return runCatchingCancellable {
        file.inputStream().use { input ->
            val out = java.io.ByteArrayOutputStream(len.toInt().coerceIn(0, 65_536))
            val buf = ByteArray(16_384)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return@use null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }.getOrNull()
}

internal class WebCardMountConfig(
    val cardId: String,
    val entry: String,
    val cardDir: File? = null,
    val manifest: CustomCardManifest,
    val props: Map<String, String>,
    val store: CustomCardPackageStore? = null,
    val repository: MinusOneRepository? = null,
    val isPodView: Boolean,
    val scope: CoroutineScope,
    val themeProvider: () -> WebCardThemeTokens,
    val onExpandPod: () -> Unit = {},
    val onRenderCrashed: () -> Unit = {},
    val inMemoryFiles: Map<String, ByteArray>? = null,
    val previewStorage: MutableMap<String, String>? = null,
    val onDiagnostic: (String) -> Unit = {},
    val onFirstFrameReady: () -> Unit = {},
    val onPageLoaded: () -> Unit = {},
    val mountedRevision: Long = -1L,
    val propsProvider: () -> Map<String, String> = { props },
    val onClosePanelForExternal: () -> Unit = {}
)

@Keep
internal class WebCardRuntimeBridge(
    private val appContext: Context,
    private val webView: WebView,
    private val config: WebCardMountConfig
) {
    @Volatile
    private var disposed = false
    private val bridgeJob = SupervisorJob(config.scope.coroutineContext[Job])
    private val bridgeScope = CoroutineScope(config.scope.coroutineContext + bridgeJob)
    private val bridgeGuard = CustomCardBridgeGuard()

    fun recordUserInteraction() {
        if (disposed) return
        bridgeGuard.recordUserInteraction()
    }

    @JavascriptInterface
    fun invoke(requestId: String, method: String, payloadJson: String) {
        if (disposed) return
        webView.post {
            if (disposed) return@post
            val currentUrl = webView.url
            if (!CustomCardWebSecurity.isAllowedCardDocumentUrl(currentUrl, config.cardId)) {
                sendBridgeResultAsync(requestId, Result.failure(IllegalStateException("拒绝跨源桥接调用")))
                return@post
            }
            bridgeScope.launch {
                val res = runGuardedDispatch(method, payloadJson)
                res.onFailure { err ->
                    val safeMsg = AgentLogRedactor.redact("桥接[$method]: ${err.message ?: "调用失败"}", maxChars = 240)
                    if (!disposed) config.onDiagnostic(safeMsg)
                }
                if (!disposed && CustomCardWebSecurity.isAllowedCardDocumentUrl(webView.url, config.cardId)) {
                    sendBridgeResultAsync(requestId, res)
                }
            }
        }
    }

    private suspend fun runGuardedDispatch(method: String, payloadJson: String): Result<JsonElement> {
        if (disposed) return Result.failure(IllegalStateException("卡片会话已释放"))
        val liveManifest = resolveLiveManifestForBridge().getOrElse { return Result.failure(it) }
        val guardResult = bridgeGuard.checkAndConsume(method)
        if (guardResult.isFailure) return Result.failure(guardResult.exceptionOrNull() ?: IllegalStateException("调用受限"))
        val exec: suspend () -> Result<JsonElement> = {
            CustomCardWebBridgeHandler.dispatch(
                method = method, payloadJson = payloadJson, manifest = liveManifest, props = config.propsProvider(),
                store = config.store, callbacks = buildHostCallbacks(), context = appContext,
                previewStorage = config.previewStorage
            )
        }
        return if (method.trim() == "fetch") runCatchingCancellable { bridgeGuard.withFetchSlot { exec().getOrThrow() } }
        else exec()
    }

    private suspend fun resolveLiveManifestForBridge(): Result<CustomCardManifest> {
        val store = config.store ?: return Result.success(config.manifest)
        if (config.mountedRevision >= 0L &&
            CustomCardStoreRegistry.currentCardRevision(config.cardId) != config.mountedRevision
        ) {
            return Result.failure(IllegalStateException("卡片版本或权限已变更，已中止过时桥接调用"))
        }
        val live = withContext(Dispatchers.IO) { store.loadCard(config.cardId) }
            ?: return Result.failure(IllegalStateException("卡片已卸载"))
        if (!live.record.meta.enabled) return Result.failure(IllegalStateException("卡片已停用"))
        return Result.success(live.record.effectiveManifest())
    }

    @JavascriptInterface
    fun reportDiagnostic(message: String) {
        if (disposed) return
        val clean = AgentLogRedactor.redact(message, maxChars = 240)
        if (clean.isEmpty()) return
        webView.post {
            if (disposed) return@post
            config.onDiagnostic(clean)
            config.store?.let { store ->
                bridgeScope.launch(Dispatchers.IO) { store.recordError(config.cardId, clean) }
            }
        }
    }

    fun markDisposed() {
        disposed = true
        bridgeJob.cancel()
    }

    private fun buildHostCallbacks(): WebCardHostCallbacks {
        val shared = buildDeclarativeHostCallbacks(config.repository)
        val raw = object : WebCardHostCallbacks {
            override fun readActivePackage(): String = config.repository?.currentForegroundPackage?.value.orEmpty()
            override fun readThemeJson(): JsonObject = config.themeProvider().toJsonObject()
            override fun showToast(message: String) = Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
            override fun copyText(text: String) {
                copyTextWithToast(appContext, "custom_web_card", text, "已复制卡片内容")
            }
            override fun readClipboard(): String = readPrimaryClipTextSafely(appContext)
            override fun writeStash(text: String): Boolean {
                val added = TransferStashStore.addText(appContext, text)
                val msg = if (added) "已存入临时中转站" else "中转站已满（30 条均已置顶）"
                bridgeScope.launch(Dispatchers.Main) {
                    if (!disposed) Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                }
                return added
            }
            override fun openUri(url: String): Boolean =
                startActivitySafely(appContext, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            override fun onExternalNavigationLaunched() = config.onClosePanelForExternal()
            override fun requestExpandPod() = config.onExpandPod()
            override fun readClipboardHistory(limit: Int): JsonArray = shared.readClipboardHistory(limit)
            override fun readNoteText(): String = shared.readNoteText()
            override fun writeNoteText(text: String): Boolean = shared.writeNoteText(text)
            override fun readTodos(): JsonArray = shared.readTodos()
            override fun addTodo(content: String): Boolean = shared.addTodo(content)
            override fun toggleTodo(id: String): Boolean = shared.toggleTodo(id)
            override fun deleteTodo(id: String): Boolean = shared.deleteTodo(id)
            override fun openAiWindow(prompt: String): Boolean = shared.openAiWindow(prompt)
            override fun openPanelPage(target: String): Boolean = shared.openPanelPage(target)
            override fun performHaptic() {
                runCatchingCancellable {
                    webView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                }
            }
        }
        return GuardedWebCardHostCallbacks(
            delegate = raw,
            isDisposed = { disposed },
            runOnMain = { block ->
                if (!disposed) {
                    bridgeScope.launch(Dispatchers.Main) {
                        if (!disposed) block()
                    }
                }
            }
        )
    }

    private fun sendBridgeResultAsync(requestId: String, result: Result<JsonElement>) {
        if (disposed) return
        val idNum = requestId.trim().toLongOrNull() ?: return
        bridgeScope.launch(Dispatchers.Default) {
            if (disposed) return@launch
            val jsScript = result.fold(
                onSuccess = { elem ->
                    val rawJson = Json.encodeToString(JsonElement.serializer(), elem)
                    val quoted = CustomCardWebSecurity.quoteJsString(rawJson)
                    "window.__gmoResolve($idNum,true,$quoted,'');"
                },
                onFailure = { err ->
                    val quotedErr = CustomCardWebSecurity.quoteJsString(err.message ?: "桥接调用失败")
                    "window.__gmoResolve($idNum,false,'null',$quotedErr);"
                }
            )
            withContext(Dispatchers.Main) {
                if (!disposed) webView.evaluateJavascript(jsScript, null)
            }
        }
    }
}

/**
 * Enforces post-dispose silence and main-thread dispatch for UI side-effects on [WebCardHostCallbacks].
 */
internal class GuardedWebCardHostCallbacks(
    private val delegate: WebCardHostCallbacks,
    private val isDisposed: () -> Boolean,
    private val runOnMain: (() -> Unit) -> Unit
) : WebCardHostCallbacks {
    override fun readActivePackage(): String = if (isDisposed()) "" else delegate.readActivePackage()
    override fun readThemeJson(): JsonObject = if (isDisposed()) JsonObject(emptyMap()) else delegate.readThemeJson()
    override fun showToast(message: String) {
        if (isDisposed()) return
        runOnMain { if (!isDisposed()) delegate.showToast(message) }
    }
    override fun copyText(text: String) {
        if (isDisposed()) return
        runOnMain { if (!isDisposed()) delegate.copyText(text) }
    }
    override fun readClipboard(): String = if (isDisposed()) "" else delegate.readClipboard()
    override fun writeStash(text: String): Boolean = if (isDisposed()) false else delegate.writeStash(text)
    override fun openUri(url: String): Boolean = if (isDisposed()) false else delegate.openUri(url)
    override fun onExternalNavigationLaunched() {
        if (isDisposed()) return
        runOnMain { if (!isDisposed()) delegate.onExternalNavigationLaunched() }
    }
    override fun requestExpandPod() {
        if (isDisposed()) return
        runOnMain { if (!isDisposed()) delegate.requestExpandPod() }
    }
    override fun readClipboardHistory(limit: Int): JsonArray =
        if (isDisposed()) JsonArray(emptyList()) else delegate.readClipboardHistory(limit)
    override fun readNoteText(): String = if (isDisposed()) "" else delegate.readNoteText()
    override fun writeNoteText(text: String): Boolean = if (isDisposed()) false else delegate.writeNoteText(text)
    override fun readTodos(): JsonArray = if (isDisposed()) JsonArray(emptyList()) else delegate.readTodos()
    override fun addTodo(content: String): Boolean = if (isDisposed()) false else delegate.addTodo(content)
    override fun toggleTodo(id: String): Boolean = if (isDisposed()) false else delegate.toggleTodo(id)
    override fun deleteTodo(id: String): Boolean = if (isDisposed()) false else delegate.deleteTodo(id)
    override fun openAiWindow(prompt: String): Boolean = if (isDisposed()) false else delegate.openAiWindow(prompt)
    override fun openPanelPage(target: String): Boolean = if (isDisposed()) false else delegate.openPanelPage(target)
    override fun performHaptic() {
        if (isDisposed()) return
        runOnMain { if (!isDisposed()) delegate.performHaptic() }
    }
}

internal object WebCustomCardViewFactory {
    fun buildWebCardTokens(
        panelPalette: PanelPalette,
        cardColors: CardColorPalette,
        radiusDp: Int
    ): WebCardThemeTokens = WebCardThemeTokens(
        bgHex = panelPalette.cardBackground.toCssRgba(),
        surfaceHex = cardColors.iconBackground.toCssRgba(),
        fgHex = cardColors.textPrimary.toCssRgba(),
        fgMutedHex = cardColors.textSecondary.toCssRgba(),
        accentHex = cardColors.accent.toCssRgba(),
        borderHex = panelPalette.cardBorder.toCssRgba(),
        radiusDp = radiusDp.coerceIn(4, 32),
        isDark = panelPalette.isDark
    )

    fun createWebView(
        baseContext: Context,
        config: WebCardMountConfig,
        initialNight: Boolean
    ): Pair<WebView, NightModeWebViewContext> {
        val nightCtx = NightModeWebViewContext(baseContext, initialNight)
        val view = WebView(nightCtx)
        configureWebSettings(view, config.isPodView)
        val assetLoader = buildAssetLoader(config)
        view.webViewClient = createWebViewClient(config, assetLoader)
        view.webChromeClient = createChromeClient(config)
        return view to nightCtx
    }

    fun teardownWebView(view: WebView?, bridge: WebCardRuntimeBridge?) {
        bridge?.markDisposed()
        val wv = view ?: return
        wv.setOnTouchListener(null)
        wv.webChromeClient = null
        wv.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean = true
        }
        teardownStep("removeJsInterface") { wv.removeJavascriptInterface("_gmoNative") }
        teardownStep("stopLoading") { wv.stopLoading() }
        teardownStep("onPause") { wv.onPause() }
        teardownStep("detachParent") { (wv.parent as? android.view.ViewGroup)?.removeView(wv) }
        teardownStep("destroy") { wv.destroy() }
    }

    private fun teardownStep(step: String, action: () -> Unit) {
        runCatchingCancellable(action).onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.CUSTOM_CARD,
                "WEB_CARD_TEARDOWN_FAIL",
                "$step: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(100)}"
            )
        }
    }

    fun attachTouchHandler(view: WebView, isPodView: Boolean, bridge: WebCardRuntimeBridge) {
        val touchSlop = android.view.ViewConfiguration.get(view.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    v.parent?.requestDisallowInterceptTouchEvent(isPodView)
                    bridge.recordUserInteraction()
                    if (!v.hasFocus()) v.requestFocus()
                }
                android.view.MotionEvent.ACTION_MOVE ->
                    resolveTouchDisallowIntercept(v, isPodView, ev.x - downX, ev.y - downY, touchSlop)
                        ?.let { disallow -> v.parent?.requestDisallowInterceptTouchEvent(disallow) }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) bridge.recordUserInteraction()
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }
    }

    private fun resolveTouchDisallowIntercept(
        view: android.view.View,
        isPodView: Boolean,
        dx: Float,
        dy: Float,
        touchSlop: Int
    ): Boolean? {
        if (isPodView) return true
        val isVerticalDrag = kotlin.math.abs(dy) > touchSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx)
        return if (isVerticalDrag) view.canScrollVertically(if (dy < 0f) 1 else -1) else null
    }

    private fun configureWebSettings(view: WebView, isPodView: Boolean) {
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = isPodView
        view.isHorizontalScrollBarEnabled = false
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        BrowserWebViewDarkController.setWebViewAlgorithmicDarkening(view, false)
    }

    private fun buildAssetLoader(config: WebCardMountConfig): WebViewAssetLoader =
        WebViewAssetLoader.Builder()
            .setDomain(CustomCardWebSecurity.VIRTUAL_HOST)
            .addPathHandler("/cards/${config.cardId}/") { relPath ->
                serveCardAsset(relPath, config)
            }
            .build()

    private fun serveCardAsset(relPath: String, config: WebCardMountConfig): WebResourceResponse {
        val clean = relPath.trimStart('/')
        val lower = clean.lowercase(Locale.ROOT)
        val blocked = clean.isEmpty() ||
            clean.contains("..") ||
            lower in CustomCardManifestValidator.RESERVED_STORE_FILES ||
            lower.endsWith(".tmp")
        if (blocked) return emptyStatusResponse(404, "Not Found")
        val rawBytes = readAssetBytes(clean, config) ?: return emptyStatusResponse(404, "Not Found")
        val mime = CustomCardWebSecurity.guessMimeType(clean)
        val bodyBytes = if (mime == "text/html") {
            CustomCardWebSecurity.injectBootstrapIntoHtml(
                rawBytes.toString(Charsets.UTF_8),
                config.themeProvider()
            ).toByteArray(Charsets.UTF_8)
        } else {
            rawBytes
        }
        val headers = mapOf(
            "Content-Security-Policy" to CustomCardWebSecurity.buildCspHeader(),
            "X-Content-Type-Options" to "nosniff",
            "Cache-Control" to "no-store"
        )
        return WebResourceResponse(mime, "utf-8", 200, "OK", headers, ByteArrayInputStream(bodyBytes))
    }

    private fun readAssetBytes(cleanPath: String, config: WebCardMountConfig): ByteArray? {
        config.inMemoryFiles?.let { mem ->
            val raw = mem[cleanPath] ?: mem.entries.firstOrNull { it.key.equals(cleanPath, ignoreCase = true) }?.value
            return raw?.takeIf { it.size.toLong() <= MAX_SINGLE_CARD_ASSET_BYTES }
        }
        val dir = config.cardDir ?: return null
        val target = CustomCardFileOps.resolveContainedFile(dir, cleanPath) ?: return null
        return readBoundedCardAssetBytes(target)
    }

    private fun createWebViewClient(
        config: WebCardMountConfig,
        assetLoader: WebViewAssetLoader
    ): WebViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val reqUrl = request?.url
            val url = reqUrl?.toString()
            if (reqUrl == null || !CustomCardWebSecurity.isAllowedCardDocumentUrl(url, config.cardId)) {
                return emptyStatusResponse(403, "Forbidden")
            }
            return assetLoader.shouldInterceptRequest(reqUrl) ?: emptyStatusResponse(404, "Not Found")
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            super.onPageCommitVisible(view, url)
            config.onFirstFrameReady()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            config.onFirstFrameReady()
            config.onPageLoaded()
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            config.store?.let { store ->
                config.scope.launch(Dispatchers.IO) { store.recordError(config.cardId, "网页渲染进程被系统回收") }
            }
            config.onDiagnostic("网页渲染进程被系统回收")
            config.onRenderCrashed()
            return true
        }
    }

    private fun createChromeClient(config: WebCardMountConfig): WebChromeClient = object : WebChromeClient() {
        override fun onJsAlert(v: WebView?, u: String?, m: String?, r: android.webkit.JsResult?): Boolean {
            r?.cancel()
            return true
        }
        override fun onJsConfirm(v: WebView?, u: String?, m: String?, r: android.webkit.JsResult?): Boolean {
            r?.cancel()
            return true
        }
        override fun onJsPrompt(
            v: WebView?,
            u: String?,
            m: String?,
            d: String?,
            r: android.webkit.JsPromptResult?
        ): Boolean {
            r?.cancel()
            return true
        }
        override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
            if (msg?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                val text = AgentLogRedactor.redact("JS: ${msg.message().orEmpty()}", maxChars = 240)
                config.onDiagnostic(text)
                config.store?.let { store ->
                    config.scope.launch(Dispatchers.IO) { store.recordError(config.cardId, text) }
                }
            }
            return true
        }
    }

    private fun emptyStatusResponse(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", code, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun Color.toCssRgba(): String = String.format(
        Locale.ROOT,
        "rgba(%d,%d,%d,%.3f)",
        (red * 255f).toInt().coerceIn(0, 255),
        (green * 255f).toInt().coerceIn(0, 255),
        (blue * 255f).toInt().coerceIn(0, 255),
        alpha.coerceIn(0f, 1f)
    )
}
