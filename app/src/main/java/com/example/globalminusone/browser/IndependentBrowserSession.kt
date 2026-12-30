package com.example.globalminusone.browser

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.storage.AppPrefs
import java.util.UUID

internal class BrowserTab(initialUrl: String = "about:blank") {
    val id = UUID.randomUUID().toString()
    var url by mutableStateOf(initialUrl)
    var title by mutableStateOf("新标签页")
    var state: Bundle? = null
    val callbacks = BrowserCallbackLease()
    var desktop by mutableStateOf(false)
    var javascriptEnabled by mutableStateOf(true)
    var readerMode by mutableStateOf(false)
    var blockedCount by mutableIntStateOf(0)
    var textZoom by mutableIntStateOf(100)
    var forcePageZoom by mutableStateOf(false)
    var pageZoomTarget: Int? = null
    var renderFailed by mutableStateOf(false)
    var restorationError by mutableStateOf<String?>(null)
}

/** Only the active tab owns a WebView. Suspended tabs keep navigation state, not native views. */
internal class IndependentBrowserSession(
    context: Context? = null,
    sharedPrefsOverride: SharedPreferences? = null
) {
    private val appContext: Context? = context?.applicationContext
    private val prefs: SharedPreferences? = sharedPrefsOverride
        ?: appContext?.let { AppPrefs.open(it, AppPrefs.BROWSER_SETTINGS) }
    val tabs = mutableStateListOf(BrowserTab())
    var activeId by mutableStateOf(tabs.first().id)

    private fun notifyBrowserPrefsChanged() {
        appContext?.let {
            com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.onExternalDataCommitted(
                context = it,
                replacePending = false
            )
        }
    }

    private fun readPersistedFloat(key: String, fallback: Float): Float {
        val p = prefs ?: return fallback
        if (!p.contains(key)) return fallback
        val v = runCatchingCancellable { p.getFloat(key, fallback) }.getOrDefault(fallback)
        return if (v.isFinite()) v else fallback
    }

    var windowWidthFraction by mutableFloatStateOf(
        readPersistedFloat(KEY_WINDOW_WIDTH, DEFAULT_WINDOW_WIDTH_FRACTION).coerceIn(0.20f, 1f)
    )
        private set
    var windowHeightFraction by mutableFloatStateOf(
        readPersistedFloat(KEY_WINDOW_HEIGHT, DEFAULT_WINDOW_HEIGHT_FRACTION).coerceIn(0.20f, 1f)
    )
        private set
    var windowXFraction by mutableFloatStateOf(
        readPersistedFloat(KEY_WINDOW_X, DEFAULT_WINDOW_X_FRACTION).coerceIn(0f, (1f - windowWidthFraction).coerceAtLeast(0f))
    )
        private set
    var windowYFraction by mutableFloatStateOf(
        readPersistedFloat(KEY_WINDOW_Y, DEFAULT_WINDOW_Y_FRACTION).coerceIn(0f, (1f - windowHeightFraction).coerceAtLeast(0f))
    )
        private set

    fun updateWindowGeometry(widthFraction: Float, heightFraction: Float, xFraction: Float, yFraction: Float) {
        if (!widthFraction.isFinite() || !heightFraction.isFinite() || !xFraction.isFinite() || !yFraction.isFinite()) return
        val w = widthFraction.coerceIn(0.20f, 1f)
        val h = heightFraction.coerceIn(0.20f, 1f)
        val x = xFraction.coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val y = yFraction.coerceIn(0f, (1f - h).coerceAtLeast(0f))
        windowWidthFraction = w
        windowHeightFraction = h
        windowXFraction = x
        windowYFraction = y
        prefs?.edit()
            ?.putFloat(KEY_WINDOW_WIDTH, w)
            ?.putFloat(KEY_WINDOW_HEIGHT, h)
            ?.putFloat(KEY_WINDOW_X, x)
            ?.putFloat(KEY_WINDOW_Y, y)
            ?.apply()
        notifyBrowserPrefsChanged()
    }

    private var _searchEngine by mutableStateOf(
        prefs?.getString("search_engine", null)?.let { saved ->
            BrowserSearchEngine.entries.firstOrNull { it.name == saved }
        } ?: BrowserSearchEngine.BAIDU
    )
    var searchEngine: BrowserSearchEngine
        get() = _searchEngine
        set(value) {
            _searchEngine = value
            prefs?.edit()?.putString("search_engine", value.name)?.apply()
            notifyBrowserPrefsChanged()
        }

    private var _nightMode by mutableStateOf(prefs?.getBoolean("night_mode", false) ?: false)
    var nightMode: Boolean
        get() = _nightMode
        set(value) {
            _nightMode = value
            prefs?.edit()?.putBoolean("night_mode", value)?.apply()
            notifyBrowserPrefsChanged()
        }

    @Volatile var adBlockVolatile: Boolean = prefs?.getBoolean("ad_block", true) ?: true
        private set
    private var _adBlockEnabled by mutableStateOf(adBlockVolatile)
    var adBlockEnabled: Boolean
        get() = _adBlockEnabled
        set(value) {
            adBlockVolatile = value
            _adBlockEnabled = value
            prefs?.edit()?.putBoolean("ad_block", value)?.apply()
            notifyBrowserPrefsChanged()
        }

    private var _bottomAddressBar by mutableStateOf(prefs?.getBoolean("bottom_bar", false) ?: false)
    var bottomAddressBar: Boolean
        get() = _bottomAddressBar
        set(value) {
            _bottomAddressBar = value
            prefs?.edit()?.putBoolean("bottom_bar", value)?.apply()
            notifyBrowserPrefsChanged()
        }

    @Volatile var noImageVolatile: Boolean = prefs?.getBoolean("no_image", false) ?: false
        private set
    private var _noImageMode by mutableStateOf(noImageVolatile)
    var noImageMode: Boolean
        get() = _noImageMode
        set(value) {
            noImageVolatile = value
            _noImageMode = value
            prefs?.edit()?.putBoolean("no_image", value)?.apply()
            notifyBrowserPrefsChanged()
        }

    var incognitoMode by mutableStateOf(false)
    var readerFontSp by mutableIntStateOf(prefs?.getInt("reader_font_sp", 17)?.coerceIn(13, 28) ?: 17)
    private var _privateGracePeriodSec by mutableIntStateOf(
        (prefs?.getInt(KEY_PRIVATE_GRACE_SEC, DEFAULT_PRIVATE_GRACE_SEC) ?: DEFAULT_PRIVATE_GRACE_SEC)
            .coerceIn(0, 300)
    )
    var privateGracePeriodSec: Int
        get() = _privateGracePeriodSec
        set(value) {
            val clamped = value.coerceIn(0, 300)
            _privateGracePeriodSec = clamped
            prefs?.edit()?.putInt(KEY_PRIVATE_GRACE_SEC, clamped)?.apply()
            notifyBrowserPrefsChanged()
        }

    var preferencesGeneration by mutableLongStateOf(0L)
        private set

    /** Reload committed backup preferences without discarding tabs or writing old caches back. */
    fun reloadSavedPreferences() {
        _searchEngine = prefs?.getString("search_engine", null)?.let { saved ->
            BrowserSearchEngine.entries.firstOrNull { it.name == saved }
        } ?: BrowserSearchEngine.BAIDU
        _nightMode = prefs?.getBoolean("night_mode", false) ?: false
        adBlockVolatile = prefs?.getBoolean("ad_block", true) ?: true
        _adBlockEnabled = adBlockVolatile
        _bottomAddressBar = prefs?.getBoolean("bottom_bar", false) ?: false
        noImageVolatile = prefs?.getBoolean("no_image", false) ?: false
        _noImageMode = noImageVolatile
        readerFontSp = prefs?.getInt("reader_font_sp", 17)?.coerceIn(13, 28) ?: 17
        _privateGracePeriodSec = (prefs?.getInt(KEY_PRIVATE_GRACE_SEC, DEFAULT_PRIVATE_GRACE_SEC)
            ?: DEFAULT_PRIVATE_GRACE_SEC).coerceIn(0, 300)
        windowWidthFraction = readPersistedFloat(KEY_WINDOW_WIDTH, DEFAULT_WINDOW_WIDTH_FRACTION).coerceIn(0.20f, 1f)
        windowHeightFraction = readPersistedFloat(KEY_WINDOW_HEIGHT, DEFAULT_WINDOW_HEIGHT_FRACTION).coerceIn(0.20f, 1f)
        windowXFraction = readPersistedFloat(KEY_WINDOW_X, DEFAULT_WINDOW_X_FRACTION)
            .coerceIn(0f, (1f - windowWidthFraction).coerceAtLeast(0f))
        windowYFraction = readPersistedFloat(KEY_WINDOW_Y, DEFAULT_WINDOW_Y_FRACTION)
            .coerceIn(0f, (1f - windowHeightFraction).coerceAtLeast(0f))
        preferencesGeneration++
    }

    fun updateReaderFontSp(value: Int) {
        val clamped = value.coerceIn(13, 28)
        readerFontSp = clamped
        prefs?.edit()?.putInt("reader_font_sp", clamped)?.apply()
        notifyBrowserPrefsChanged()
    }

    val active get() = tabs.firstOrNull { it.id == activeId } ?: tabs.first()
    fun openTab(url: String = "about:blank"): Boolean {
        if (tabs.size >= 8) return false
        val added = BrowserTab(url); tabs.add(added); activeId = added.id
        return true
    }
    fun selectTab(id: String): Boolean {
        if (tabs.none { it.id == id }) return false
        activeId = id; return true
    }
    fun closeTab(id: String): Boolean {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return false
        if (tabs.size == 1) tabs.add(BrowserTab())
        tabs.removeAt(index)
        if (activeId == id) activeId = tabs[(index - 1).coerceAtLeast(0).coerceAtMost(tabs.lastIndex)].id
        return true
    }
    fun closeAllTabs() {
        val fresh = BrowserTab()
        tabs.clear()
        tabs.add(fresh)
        activeId = fresh.id
    }

    companion object {
        const val KEY_WINDOW_WIDTH = "window_width_fraction"
        const val KEY_WINDOW_HEIGHT = "window_height_fraction"
        const val KEY_WINDOW_X = "window_x_fraction"
        const val KEY_WINDOW_Y = "window_y_fraction"
        const val KEY_PRIVATE_GRACE_SEC = "private_grace_period_sec"
        const val DEFAULT_PRIVATE_GRACE_SEC = 60
        const val DEFAULT_WINDOW_WIDTH_FRACTION = 0.88f
        const val DEFAULT_WINDOW_HEIGHT_FRACTION = 0.72f
        const val DEFAULT_WINDOW_X_FRACTION = 0.06f
        const val DEFAULT_WINDOW_Y_FRACTION = 0.10f
    }
}

internal enum class BrowserDataClearStatus {
    COMPLETED,
    COMPLETED_NO_COOKIES,
    PARTIAL_NO_WEBVIEW,
    FAILED
}

internal data class BrowserDataClearReceipt(
    val status: BrowserDataClearStatus,
    val cacheCleared: Boolean,
    val formDataCleared: Boolean,
    val cookiesRemoved: Boolean?,
    val detailMessage: String,
    val webStorageCleared: Boolean = false
)

internal object BrowserDataCleaner {
    fun clearBrowserWebData(
        hasWebView: Boolean,
        clearCacheAction: () -> Unit,
        clearFormDataAction: () -> Unit,
        removeCookiesAsync: ((Boolean) -> Unit) -> Unit,
        flushCookies: () -> Unit,
        clearWebStorageAction: (() -> Unit)? = null,
        onResult: (BrowserDataClearReceipt) -> Unit
    ) {
        var cacheOk = false
        var formOk = false
        var webStorageOk = false
        var webViewError: String? = null
        if (hasWebView) {
            runCatchingCancellable { clearCacheAction(); cacheOk = true }.onFailure { err ->
                webViewError = err.message?.takeIf { it.isNotBlank() } ?: "缓存清理异常"
            }
            runCatchingCancellable { clearFormDataAction(); formOk = true }.onFailure { err ->
                if (webViewError == null) {
                    webViewError = err.message?.takeIf { it.isNotBlank() } ?: "表单清理异常"
                }
            }
        }
        if (clearWebStorageAction != null) {
            runCatchingCancellable { clearWebStorageAction(); webStorageOk = true }.onFailure { err ->
                if (webViewError == null) {
                    webViewError = err.message?.takeIf { it.isNotBlank() } ?: "本地存储清理异常"
                }
            }
        }
        val started = runCatchingCancellable {
            removeCookiesAsync { removed ->
                val flushErr = runCatchingCancellable { flushCookies() }.exceptionOrNull()?.let { err ->
                    err.message?.takeIf { it.isNotBlank() } ?: "Cookie 持久化失败"
                }
                onResult(buildReceipt(hasWebView, cacheOk, formOk, webStorageOk, removed, webViewError ?: flushErr))
            }
            true
        }
        if (started.isFailure) {
            val errMsg = started.exceptionOrNull()?.message ?: "Cookie 接口异常"
            onResult(
                BrowserDataClearReceipt(
                    status = BrowserDataClearStatus.FAILED,
                    cacheCleared = cacheOk,
                    formDataCleared = formOk,
                    cookiesRemoved = null,
                    detailMessage = "清理网页数据未完成：$errMsg",
                    webStorageCleared = webStorageOk
                )
            )
        }
    }

    private fun buildReceipt(
        hasWebView: Boolean,
        cacheOk: Boolean,
        formOk: Boolean,
        webStorageOk: Boolean,
        cookiesRemoved: Boolean,
        error: String?
    ): BrowserDataClearReceipt {
        if (error != null) {
            return BrowserDataClearReceipt(
                BrowserDataClearStatus.FAILED, cacheOk, formOk, cookiesRemoved,
                "清理网页数据部分失败：$error", webStorageOk
            )
        }
        val storageSuffix = if (webStorageOk) "与本地存储" else ""
        if (!hasWebView) {
            val cookieHint = when {
                cookiesRemoved -> "已清理 Cookie$storageSuffix"
                webStorageOk -> "已清理本地存储（当前无待清理的 Cookie）"
                else -> "当前无待清理的 Cookie"
            }
            return BrowserDataClearReceipt(
                BrowserDataClearStatus.PARTIAL_NO_WEBVIEW, false, false, cookiesRemoved,
                "$cookieHint（当前无活跃网页视图，缓存与表单数据未确认清理）", webStorageOk
            )
        }
        return if (cookiesRemoved) {
            BrowserDataClearReceipt(
                BrowserDataClearStatus.COMPLETED, cacheOk, formOk, true,
                "已清理网页缓存、表单数据$storageSuffix 与 Cookie", webStorageOk
            )
        } else {
            BrowserDataClearReceipt(
                BrowserDataClearStatus.COMPLETED_NO_COOKIES, cacheOk, formOk, false,
                "已清理网页缓存、表单数据$storageSuffix（当前无待清理的 Cookie）", webStorageOk
            )
        }
    }
}

internal fun shouldRequireExternalOpenPrivacyConfirm(privateMode: Boolean, url: String): Boolean {
    if (!privateMode) return false
    val safe = resolveBrowserDestination(url) ?: return false
    return safe != "about:blank" && (safe.startsWith("https://") || safe.startsWith("http://"))
}
