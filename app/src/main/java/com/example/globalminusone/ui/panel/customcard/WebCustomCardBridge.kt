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
import androidx.compose.ui.graphics.Color
import androidx.webkit.WebViewAssetLoader
import com.example.globalminusone.browser.BrowserWebViewDarkController
import com.example.globalminusone.browser.NightModeWebViewContext
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardManifestValidator
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.system.readPrimaryClipTextSafely
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class WebCardMountConfig(
    val cardId: String,
    val entry: String,
    val cardDir: File,
    val manifest: CustomCardManifest,
    val props: Map<String, String>,
    val store: CustomCardPackageStore,
    val repository: MinusOneRepository,
    val isPodView: Boolean,
    val scope: CoroutineScope,
    val themeProvider: () -> WebCardThemeTokens,
    val onExpandPod: () -> Unit,
    val onRenderCrashed: () -> Unit
)

internal class WebCardRuntimeBridge(
    private val appContext: Context,
    private val webView: WebView,
    private val config: WebCardMountConfig
) {
    @Volatile
    private var disposed = false

    @JavascriptInterface
    fun invoke(requestId: String, method: String, payloadJson: String) {
        webView.post {
            if (disposed) return@post
            val currentUrl = webView.url
            if (!CustomCardWebSecurity.isAllowedCardDocumentUrl(currentUrl, config.cardId)) {
                sendBridgeResult(requestId, Result.failure(IllegalStateException("拒绝跨源桥接调用")))
                return@post
            }
            config.scope.launch {
                val res = CustomCardWebBridgeHandler.dispatch(
                    method = method,
                    payloadJson = payloadJson,
                    manifest = config.manifest,
                    props = config.props,
                    store = config.store,
                    callbacks = buildHostCallbacks(),
                    context = appContext
                )
                if (!disposed && CustomCardWebSecurity.isAllowedCardDocumentUrl(webView.url, config.cardId)) {
                    sendBridgeResult(requestId, res)
                }
            }
        }
    }

    fun markDisposed() {
        disposed = true
    }

    private fun buildHostCallbacks(): WebCardHostCallbacks = object : WebCardHostCallbacks {
        override fun readActivePackage(): String = config.repository.currentForegroundPackage.value
        override fun readThemeJson(): JsonObject = config.themeProvider().toJsonObject()
        override fun showToast(message: String) {
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
        override fun copyText(text: String) {
            copyTextWithToast(appContext, "custom_web_card", text, "已复制卡片内容")
        }
        override fun readClipboard(): String = readPrimaryClipTextSafely(appContext)
        override fun writeStash(text: String) {
            TransferStashStore.addText(appContext, text)
            Toast.makeText(appContext, "已存入临时中转站", Toast.LENGTH_SHORT).show()
        }
        override fun openUri(url: String): Boolean =
            startActivitySafely(appContext, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        override fun requestExpandPod() = config.onExpandPod()
    }

    private fun sendBridgeResult(requestId: String, result: Result<JsonElement>) {
        val idNum = requestId.trim().toLongOrNull() ?: return
        result.onSuccess { elem ->
            val rawJson = Json.encodeToString(JsonElement.serializer(), elem)
            val quoted = CustomCardWebSecurity.quoteJsString(rawJson)
            webView.evaluateJavascript("window.__gmoResolve($idNum,true,$quoted,'');", null)
        }.onFailure { err ->
            val quotedErr = CustomCardWebSecurity.quoteJsString(err.message ?: "桥接调用失败")
            webView.evaluateJavascript("window.__gmoResolve($idNum,false,'null',$quotedErr);", null)
        }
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
        wv.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean = true
        }
        runCatching { wv.removeJavascriptInterface("_gmoNative") }
        runCatching { wv.stopLoading() }
        runCatching { wv.onPause() }
        (wv.parent as? android.view.ViewGroup)?.removeView(wv)
        runCatching { wv.destroy() }
    }

    private fun configureWebSettings(view: WebView, isPodView: Boolean) {
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = isPodView
        view.isHorizontalScrollBarEnabled = false
        view.isFocusable = isPodView
        view.isFocusableInTouchMode = isPodView
        if (isPodView) {
            view.setOnTouchListener { v, _ ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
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
        val target = if (blocked) null else CustomCardFileOps.resolveContainedFile(config.cardDir, clean)
        if (target == null || !target.isFile) {
            return emptyStatusResponse(404, "Not Found")
        }
        val mime = CustomCardWebSecurity.guessMimeType(clean)
        val bodyBytes = if (mime == "text/html") {
            CustomCardWebSecurity.injectBootstrapIntoHtml(
                target.readText(Charsets.UTF_8),
                config.themeProvider()
            ).toByteArray(Charsets.UTF_8)
        } else {
            target.readBytes()
        }
        val headers = mapOf(
            "Content-Security-Policy" to CustomCardWebSecurity.buildCspHeader(),
            "X-Content-Type-Options" to "nosniff",
            "Cache-Control" to "no-store"
        )
        return WebResourceResponse(mime, "utf-8", 200, "OK", headers, ByteArrayInputStream(bodyBytes))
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

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            config.scope.launch(Dispatchers.IO) { config.store.recordError(config.cardId, "网页渲染进程被系统回收") }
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
                val text = "JS: ${msg.message().orEmpty().take(240)}"
                config.scope.launch(Dispatchers.IO) { config.store.recordError(config.cardId, text) }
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
