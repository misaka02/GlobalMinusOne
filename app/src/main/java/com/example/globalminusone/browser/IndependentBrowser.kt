package com.example.globalminusone.browser

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val BROWSER_LOAD_TIMEOUT_MS: Long = 25_000L
internal const val BROWSER_READER_EXTRACT_TIMEOUT_MS: Long = 10_000L

internal enum class BrowserBackAction {
    HIDE_CUSTOM_VIEW,
    CANCEL_JS_DIALOG,
    DISMISS_EXTERNAL_OPEN_CONFIRM,
    DISMISS_DATA_CLEAR_CONFIRM,
    DISMISS_HISTORY_CLEAR_CONFIRM,
    DISMISS_CLOSE_ALL_TABS_CONFIRM,
    DISMISS_REMOVE_BOOKMARK_CONFIRM,
    DISMISS_MENU,
    DISMISS_ZOOM,
    DISMISS_TABS,
    DISMISS_LIBRARY,
    EXIT_READER_MODE,
    CLOSE_FIND,
    LEAVE_ADDRESS_EDITOR,
    WEB_BACK_OR_HOME
}

internal fun resolveBrowserBackAction(
    hasCustomView: Boolean,
    hasJsDialog: Boolean,
    hasPendingExternalOpen: Boolean,
    confirmDataClear: Boolean,
    confirmHistoryClear: Boolean,
    confirmCloseAllTabs: Boolean,
    hasPendingRemoveBookmark: Boolean,
    menuOpen: Boolean,
    zoomOpen: Boolean,
    tabsOpen: Boolean,
    hasLibraryPane: Boolean,
    readerModeActive: Boolean,
    findOpen: Boolean,
    editingAddress: Boolean
): BrowserBackAction = resolveBrowserModalBackAction(
    hasCustomView = hasCustomView,
    hasJsDialog = hasJsDialog,
    hasPendingExternalOpen = hasPendingExternalOpen,
    confirmDataClear = confirmDataClear,
    confirmHistoryClear = confirmHistoryClear,
    confirmCloseAllTabs = confirmCloseAllTabs,
    hasPendingRemoveBookmark = hasPendingRemoveBookmark
) ?: resolveBrowserChromeBackAction(
    menuOpen = menuOpen,
    zoomOpen = zoomOpen,
    tabsOpen = tabsOpen,
    hasLibraryPane = hasLibraryPane,
    readerModeActive = readerModeActive,
    findOpen = findOpen,
    editingAddress = editingAddress
)

private fun resolveBrowserModalBackAction(
    hasCustomView: Boolean,
    hasJsDialog: Boolean,
    hasPendingExternalOpen: Boolean,
    confirmDataClear: Boolean,
    confirmHistoryClear: Boolean,
    confirmCloseAllTabs: Boolean,
    hasPendingRemoveBookmark: Boolean
): BrowserBackAction? = when {
    hasCustomView -> BrowserBackAction.HIDE_CUSTOM_VIEW
    hasJsDialog -> BrowserBackAction.CANCEL_JS_DIALOG
    hasPendingExternalOpen -> BrowserBackAction.DISMISS_EXTERNAL_OPEN_CONFIRM
    confirmDataClear -> BrowserBackAction.DISMISS_DATA_CLEAR_CONFIRM
    confirmHistoryClear -> BrowserBackAction.DISMISS_HISTORY_CLEAR_CONFIRM
    confirmCloseAllTabs -> BrowserBackAction.DISMISS_CLOSE_ALL_TABS_CONFIRM
    hasPendingRemoveBookmark -> BrowserBackAction.DISMISS_REMOVE_BOOKMARK_CONFIRM
    else -> null
}

private fun resolveBrowserChromeBackAction(
    menuOpen: Boolean,
    zoomOpen: Boolean,
    tabsOpen: Boolean,
    hasLibraryPane: Boolean,
    readerModeActive: Boolean,
    findOpen: Boolean,
    editingAddress: Boolean
): BrowserBackAction = when {
    menuOpen -> BrowserBackAction.DISMISS_MENU
    zoomOpen -> BrowserBackAction.DISMISS_ZOOM
    tabsOpen -> BrowserBackAction.DISMISS_TABS
    hasLibraryPane -> BrowserBackAction.DISMISS_LIBRARY
    readerModeActive -> BrowserBackAction.EXIT_READER_MODE
    findOpen -> BrowserBackAction.CLOSE_FIND
    editingAddress -> BrowserBackAction.LEAVE_ADDRESS_EDITOR
    else -> BrowserBackAction.WEB_BACK_OR_HOME
}

internal data class BrowserTransientChromeState(
    val readerArticle: ReaderArticle? = null,
    val readerLoading: Boolean = false,
    val error: String? = null,
    val progress: Int = 100,
    val findOpen: Boolean = false,
    val findText: String = "",
    val matches: String = "0 / 0",
    val confirmCloseAllTabs: Boolean = false,
    val pendingRemoveBookmark: BrowserLink? = null
)

internal fun resetBrowserTransientChromeForContextSwitch(
    restorationError: String? = null
): BrowserTransientChromeState = BrowserTransientChromeState(
    readerArticle = null,
    readerLoading = false,
    error = restorationError,
    progress = 100,
    findOpen = false,
    findText = "",
    matches = "0 / 0",
    confirmCloseAllTabs = false,
    pendingRemoveBookmark = null
)

internal fun shouldTriggerBrowserLoadTimeout(progress: Int, url: String): Boolean =
    progress in 1..99 && url != "about:blank"

@Composable
internal fun IndependentBrowser(
    session: IndependentBrowserSession,
    visible: Boolean,
    onHostInputAllowed: (Boolean) -> Unit,
    onBackHandlerChanged: ((() -> Boolean)?) -> Unit,
    modifier: Modifier,
    onClosePanelForExternalApp: (() -> Unit)? = null,
    webViewportModifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val feedback = remember { SnackbarHostState() }
    val feedbackScope = rememberCoroutineScope()
    fun showFeedback(message: String) {
        feedback.currentSnackbarData?.dismiss()
        feedbackScope.launch { feedback.showSnackbar(message, duration = SnackbarDuration.Short) }
    }

    val library = remember(context) { BrowserLibrary(context.applicationContext) }
    val privateProfile = remember(context) { PrivateWebProfile(context.applicationContext) }
    val privateAvailable = remember(privateProfile) { privateProfile.supported() }
    var privateMode by remember { mutableStateOf(false) }
    var privateTab by remember { mutableStateOf(BrowserTab()) }
    LaunchedEffect(session.preferencesGeneration) { library.reload() }
    val tab = if (privateMode) privateTab else remember(session.activeId) { session.active }

    var native by remember { mutableStateOf<WebView?>(null) }
    var nativeFrame by remember { mutableStateOf<FrameLayout?>(null) }
    var nativeNightContext by remember { mutableStateOf<NightModeWebViewContext?>(null) }

    var address by remember { mutableStateOf(tab.url.takeUnless { it == "about:blank" }.orEmpty()) }
    var editingAddress by remember { mutableStateOf(false) }
    val jsDialogs = remember { BrowserJsDialogController() }
    val customViewState = remember { BrowserCustomViewState() }
    val browserOwnerId = remember { java.util.UUID.randomUUID().toString() }
    val privateUploadActive = BrowserFileChooserBridge.privateUploadOwner.collectAsState().value == browserOwnerId
    var holdPrivateForUploadReturn by remember { mutableStateOf(false) }
    val privateGrace = remember { PrivateGraceController() }
    val currentlyVisible by rememberUpdatedState(visible)
    DisposableEffect(privateMode) {
        val modeSnapshot = privateMode
        onDispose { if (modeSnapshot) privateProfile.finishIfUnbound() }
    }
    var progress by remember { mutableIntStateOf(100) }
    var canForward by remember { mutableStateOf(false) }
    var tabsOpen by remember { mutableStateOf(false) }
    var confirmCloseAllTabs by remember { mutableStateOf(false) }
    var libraryPane by remember { mutableStateOf<String?>(null) }
    var pendingRemoveBookmark by remember { mutableStateOf<BrowserLink?>(null) }
    var confirmHistoryClear by remember { mutableStateOf(false) }
    var confirmDataClear by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var zoomOpen by remember { mutableStateOf(false) }
    var cancelZoom by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pagePercent by remember { mutableIntStateOf(100) }
    var error by remember { mutableStateOf(tab.restorationError) }
    var providerAvailable by remember { mutableStateOf(true) }
    var findOpen by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf("0 / 0") }
    val findFocusRequester = remember { FocusRequester() }

    var readerArticle by remember { mutableStateOf<ReaderArticle?>(null) }
    var readerLoading by remember { mutableStateOf(false) }
    var readerTheme by remember { mutableStateOf(if (session.nightMode) ReaderPaperTheme.NIGHT else ReaderPaperTheme.SEPIA) }
    var pendingExternalOpenUrl by remember { mutableStateOf<String?>(null) }

    fun resetTransientChrome(restorationError: String? = null) {
        val clean = resetBrowserTransientChromeForContextSwitch(restorationError)
        readerArticle = clean.readerArticle
        readerLoading = clean.readerLoading
        error = clean.error
        progress = clean.progress
        findOpen = clean.findOpen
        findText = clean.findText
        matches = clean.matches
        confirmCloseAllTabs = clean.confirmCloseAllTabs
        pendingRemoveBookmark = clean.pendingRemoveBookmark
    }

    LaunchedEffect(visible, privateMode, session.privateGracePeriodSec, privateUploadActive) {
        if (visible || !privateMode) {
            holdPrivateForUploadReturn = false
            privateGrace.cancelOnVisible()
            return@LaunchedEffect
        }
        if (privateUploadActive) {
            holdPrivateForUploadReturn = true
            privateGrace.cancelOnVisible()
            return@LaunchedEffect
        }
        if (holdPrivateForUploadReturn) {
            delay(800L)
            holdPrivateForUploadReturn = false
            val keep = currentlyVisible || !privateMode || BrowserFileChooserBridge.isPreservingPrivate(browserOwnerId)
            if (keep) {
                privateGrace.cancelOnVisible()
                return@LaunchedEffect
            }
        }
        val hideAction = privateGrace.resolveForHide(session.privateGracePeriodSec, SystemClock.elapsedRealtime())
        if (hideAction == PrivateHideAction.START_GRACE_TIMER) {
            while (!privateGrace.isExpired(SystemClock.elapsedRealtime())) {
                val waitMs = privateGrace.remainingDelayMs(SystemClock.elapsedRealtime()) ?: break
                delay(waitMs.coerceAtLeast(1L))
            }
        }
        if (hideAction != PrivateHideAction.KEEP_ACTIVE &&
            !currentlyVisible &&
            privateMode &&
            !BrowserFileChooserBridge.isPreservingPrivate(browserOwnerId)
        ) {
            BrowserFileChooserBridge.cancelForOwner(browserOwnerId)
            privateGrace.cancelOnVisible()
            privateMode = false
            privateTab = BrowserTab()
            editingAddress = false
            address = session.active.url.takeUnless { it == "about:blank" }.orEmpty()
            resetTransientChrome(session.active.restorationError)
        }
    }

    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val hostInput by rememberUpdatedState(onHostInputAllowed)

    fun syncNightMode(view: WebView?, frame: FrameLayout?, nightCtx: NightModeWebViewContext?, syncDom: Boolean) {
        BrowserWebViewDarkController.syncWebViewNightMode(
            view = view,
            frame = frame,
            nightCtx = nightCtx,
            nightMode = session.nightMode,
            url = tab.url,
            javascriptEnabled = tab.javascriptEnabled,
            syncDom = syncDom,
            isCurrentSessionTarget = { targetView, expectedNight ->
                native === targetView && session.nightMode == expectedNight
            }
        )
    }

    fun toggleNightModeWithFeedback() {
        val next = !session.nightMode
        session.nightMode = next
        if (next) readerTheme = ReaderPaperTheme.NIGHT
        else if (readerTheme == ReaderPaperTheme.NIGHT) readerTheme = ReaderPaperTheme.SEPIA
        syncNightMode(native, nativeFrame, nativeNightContext, syncDom = true)
        Toast.makeText(context, if (next) "已开启网页夜间模式" else "已关闭网页夜间模式", Toast.LENGTH_SHORT).show()
    }

    fun zoom(requested: Int? = null) {
        if (requested != null) tab.pageZoomTarget = requested.coerceIn(25, 500)
        val view = native ?: return
        cancelZoom?.invoke()
        if (!tab.javascriptEnabled && requested != null) {
            val current = BrowserPageZoom.percent(view.scale, view.resources.displayMetrics.density)
            view.zoomBy(BrowserPageZoom.factor(current, requested))
            cancelZoom = null
            return
        }
        cancelZoom = view.applyPageZoom(tab.forcePageZoom, requested, { native === view && !tab.renderFailed }) { error = it }
    }

    fun navigationState(view: WebView) { canForward = view.canGoForward() }
    fun leaveEditor() { keyboard?.hide(); focus.clearFocus(); editingAddress = false }

    fun togglePrivateMode() {
        leaveEditor()
        if (privateMode) {
            BrowserFileChooserBridge.cancelForOwner(browserOwnerId)
            val deletion = privateProfile.finishIfUnbound()
            privateMode = false
            privateTab = BrowserTab()
            address = session.active.url.takeUnless { it == "about:blank" }.orEmpty()
            showFeedback(
                when (deletion) {
                    true -> "独立无痕网站数据已删除"
                    false -> "独立无痕数据删除未确认；下次启动将重试"
                    null -> "已关闭无痕窗口；正在删除独立网站数据"
                }
            )
        } else {
            val started = runCatchingCancellable { privateProfile.start() }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.BROWSER,
                    "BROWSER_PRIVATE_START_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }.getOrDefault(false)
            if (!started) {
                showFeedback("当前网页组件不支持独立无痕存储")
                return
            }
            privateGrace.cancelOnVisible()
            privateTab = BrowserTab()
            privateMode = true
            address = ""
            showFeedback("已进入独立无痕窗口")
        }
        tabsOpen = false; libraryPane = null; confirmDataClear = false; confirmHistoryClear = false; pendingExternalOpenUrl = null
        resetTransientChrome(if (privateMode) null else session.active.restorationError)
    }

    fun extractReaderContent(view: WebView?) {
        val targetView = view ?: return
        if (!tab.readerMode || tab.url == "about:blank") return
        if (!tab.javascriptEnabled) {
            readerArticle = ReaderArticle(tab.title, "", emptyList()); readerLoading = false; return
        }
        if (progress < 100) { readerLoading = true; return }
        readerLoading = true
        val pToken = tab.callbacks.currentPageToken()
        val vToken = (targetView.tag as? Long) ?: -1L
        runCatchingCancellable {
            targetView.evaluateJavascript(BrowserDomStyles.extractReaderArticleScript()) { raw ->
                if (native === targetView && tab.callbacks.acceptsPage(vToken, pToken)) {
                    readerArticle = parseReaderArticleJson(raw, tab.title) ?: ReaderArticle(tab.title, "", emptyList())
                    readerLoading = false
                }
            }
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BROWSER,
                "BROWSER_READER_EXTRACT_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
            readerArticle = ReaderArticle(tab.title, "", emptyList())
            readerLoading = false
        }
    }

    LaunchedEffect(session.nightMode, native, nativeFrame, tab.javascriptEnabled) {
        if (session.nightMode) readerTheme = ReaderPaperTheme.NIGHT
        else if (readerTheme == ReaderPaperTheme.NIGHT) readerTheme = ReaderPaperTheme.SEPIA
        syncNightMode(native, nativeFrame, nativeNightContext, syncDom = true)
    }

    LaunchedEffect(tab.readerMode, native, tab.url, tab.javascriptEnabled) {
        if (tab.readerMode && tab.url != "about:blank") extractReaderContent(native)
        else { readerArticle = null; readerLoading = false }
    }

    LaunchedEffect(progress, tab.id, privateMode, tab.url) {
        if (shouldTriggerBrowserLoadTimeout(progress, tab.url)) {
            delay(BROWSER_LOAD_TIMEOUT_MS)
            if (shouldTriggerBrowserLoadTimeout(progress, tab.url)) {
                runCatchingCancellable { native?.stopLoading() }
                progress = 100
                readerLoading = false
                error = "页面加载超时，请检查网络后重试"
            }
        }
    }

    LaunchedEffect(readerLoading, progress, tab.id, privateMode, tab.url) {
        if (readerLoading && progress >= 100 && tab.readerMode && tab.url != "about:blank") {
            delay(BROWSER_READER_EXTRACT_TIMEOUT_MS)
            if (readerLoading) {
                readerArticle = ReaderArticle(tab.title, "", emptyList())
                readerLoading = false
            }
        }
    }

    LaunchedEffect(session.noImageMode, native) {
        native?.settings?.let { ws ->
            ws.loadsImagesAutomatically = true
            if (ws.blockNetworkImage != session.noImageMode) {
                ws.blockNetworkImage = session.noImageMode
            }
        }
    }

    LaunchedEffect(findOpen) {
        if (findOpen) {
            hostInput(true)
            runCatchingCancellable { findFocusRequester.requestFocus() }
            if (findText.isNotEmpty()) native?.findAllAsync(findText)
        }
    }

    fun navigate(value: String, engine: BrowserSearchEngine = session.searchEngine) {
        val resolved = resolveBrowserDestination(value, engine)
        if (resolved == null) {
            error = "网址无效：仅支持 http/https，或输入搜索词"
            return
        }
        val target = desktopPreferredUrl(resolved, tab.desktop)
        leaveEditor(); jsDialogs.dismissAll(); customViewState.hide()
        error = null; tab.restorationError = null; findOpen = false; findText = ""; matches = "0 / 0"; tab.blockedCount = 0
        readerArticle = null
        if (target == "about:blank") {
            tab.readerMode = false
            readerLoading = false
            progress = 100
        } else {
            readerLoading = tab.readerMode
        }
        if (native != null && !tab.renderFailed) {
            tab.callbacks.advancePage()
            tab.url = target
            syncNightMode(native, nativeFrame, nativeNightContext, syncDom = false)
            native?.loadUrl(target)
        } else {
            tab.callbacks.advancePage()
            tab.state = null
            tab.url = target
            tab.renderFailed = false
            providerAvailable = true
        }
        address = target.takeUnless { it == "about:blank" }.orEmpty()
    }

    fun launchExternalBrowserIntent(safeUrl: String) {
        runCatchingCancellable {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onSuccess {
            leaveEditor()
            Toast.makeText(context, "已交给外部浏览器打开", Toast.LENGTH_SHORT).show()
            onClosePanelForExternalApp?.invoke()
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BROWSER,
                "BROWSER_EXTERNAL_OPEN_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
            val message = "无法启动外部浏览器：${err.message ?: "未找到可用浏览器"}"
            error = message; showFeedback(message)
        }
    }

    fun openInExternalBrowser(url: String) {
        val safeUrl = resolveBrowserDestination(url)?.takeIf {
            it != "about:blank" && (it.startsWith("https://") || it.startsWith("http://"))
        } ?: run { error = "仅支持在外部浏览器打开有效的 http/https 网页"; return }
        if (shouldRequireExternalOpenPrivacyConfirm(privateMode, safeUrl)) {
            pendingExternalOpenUrl = safeUrl
        } else launchExternalBrowserIntent(safeUrl)
    }

    LaunchedEffect(tab.url, editingAddress) {
        if (!editingAddress) address = tab.url.takeUnless { it == "about:blank" }.orEmpty()
    }
    DisposableEffect(visible, native, tab.url == "about:blank") {
        val view = native
        if (visible && tab.url != "about:blank") view?.onResume() else {
            cancelZoom?.invoke(); cancelZoom = null
            if (!visible) view?.clearFocus()
            view?.onPause()
        }
        onDispose { runCatchingCancellable { view?.onPause() } }
    }
    LaunchedEffect(visible) {
        if (!visible) {
            jsDialogs.dismissAll(); customViewState.hide()
            menuOpen = false; zoomOpen = false; tabsOpen = false; confirmCloseAllTabs = false
            libraryPane = null; pendingRemoveBookmark = null
            confirmHistoryClear = false; confirmDataClear = false; pendingExternalOpenUrl = null
            leaveEditor()
        }
    }
    LaunchedEffect(tab.id, privateMode) {
        jsDialogs.dismissAll()
        customViewState.hide()
        findOpen = false
        findText = ""
        matches = "0 / 0"
        confirmCloseAllTabs = false
        pendingRemoveBookmark = null
        readerArticle = null
        error = tab.restorationError
    }
    DisposableEffect(Unit) {
        hostInput(true)
        onDispose {
            jsDialogs.dismissAll(); customViewState.hide()
            BrowserFileChooserBridge.cancelForOwner(browserOwnerId); hostInput(true)
        }
    }

    val back by rememberUpdatedState<() -> Boolean>({
        when (
            resolveBrowserBackAction(
                hasCustomView = customViewState.customView != null,
                hasJsDialog = jsDialogs.activeDialog != null,
                hasPendingExternalOpen = pendingExternalOpenUrl != null,
                confirmDataClear = confirmDataClear,
                confirmHistoryClear = confirmHistoryClear,
                confirmCloseAllTabs = confirmCloseAllTabs,
                hasPendingRemoveBookmark = pendingRemoveBookmark != null,
                menuOpen = menuOpen,
                zoomOpen = zoomOpen,
                tabsOpen = tabsOpen,
                hasLibraryPane = libraryPane != null,
                readerModeActive = tab.readerMode && tab.url != "about:blank",
                findOpen = findOpen,
                editingAddress = editingAddress
            )
        ) {
            BrowserBackAction.HIDE_CUSTOM_VIEW -> { customViewState.hide(); true }
            BrowserBackAction.CANCEL_JS_DIALOG -> { jsDialogs.cancel(); true }
            BrowserBackAction.DISMISS_EXTERNAL_OPEN_CONFIRM -> { pendingExternalOpenUrl = null; true }
            BrowserBackAction.DISMISS_DATA_CLEAR_CONFIRM -> { confirmDataClear = false; true }
            BrowserBackAction.DISMISS_HISTORY_CLEAR_CONFIRM -> { confirmHistoryClear = false; true }
            BrowserBackAction.DISMISS_CLOSE_ALL_TABS_CONFIRM -> { confirmCloseAllTabs = false; true }
            BrowserBackAction.DISMISS_REMOVE_BOOKMARK_CONFIRM -> { pendingRemoveBookmark = null; true }
            BrowserBackAction.DISMISS_MENU -> { menuOpen = false; true }
            BrowserBackAction.DISMISS_ZOOM -> { zoomOpen = false; true }
            BrowserBackAction.DISMISS_TABS -> { tabsOpen = false; true }
            BrowserBackAction.DISMISS_LIBRARY -> { libraryPane = null; true }
            BrowserBackAction.EXIT_READER_MODE -> { tab.readerMode = false; true }
            BrowserBackAction.CLOSE_FIND -> { findOpen = false; native?.clearMatches(); leaveEditor(); true }
            BrowserBackAction.LEAVE_ADDRESS_EDITOR -> { leaveEditor(); true }
            BrowserBackAction.WEB_BACK_OR_HOME -> handleBrowserPageBack(
                tab.url,
                { native?.canGoBack() == true },
                { native?.goBack() },
                { navigate("about:blank") }
            )
        }
    })
    DisposableEffect(visible) {
        var registered = visible
        onBackHandlerChanged(if (visible) ({ if (registered) back() else false }) else null)
        onDispose { registered = false; onBackHandlerChanged(null) }
    }

    @Composable
    fun renderTopOrBottomAddressBar() {
        if (!findOpen && tab.url != "about:blank") {
            BrowserAddressAndEngineBar(
                address = address,
                onAddressChange = { address = it },
                editingAddress = editingAddress,
                onEditingChanged = { editingAddress = it },
                url = tab.url,
                privateMode = privateMode,
                incognitoMode = session.incognitoMode,
                nightMode = session.nightMode,
                progress = progress,
                selectedEngine = session.searchEngine,
                onRequestHostInput = { hostInput(true) },
                onNavigate = { target, engine -> navigate(target, engine) },
                onToggleNightMode = { toggleNightModeWithFeedback() },
                onStopLoading = { leaveEditor(); error = null; native?.stopLoading(); progress = 100; readerLoading = false },
                onReload = { leaveEditor(); error = null; readerArticle = null; native?.reload() },
                onSelectEngine = { engine -> session.searchEngine = engine }
            )
        }
    }

    val webViewCallbacks = remember(tab, session, privateMode) {
        BrowserWebViewHostCallbacks(
            onNativeChanged = { native = it },
            onNativeFrameChanged = { nativeFrame = it },
            onNativeNightContextChanged = { nativeNightContext = it },
            onNavigationState = ::navigationState,
            onProgressChanged = { progress = it },
            progressProvider = { progress },
            onErrorChanged = { error = it },
            errorProvider = { error },
            onMatchesChanged = { matches = it },
            onPagePercentChanged = { pagePercent = it },
            onProviderUnavailable = { providerAvailable = false },
            onHostInputRequested = { hostInput(true) },
            onClearFocus = { focus.clearFocus() },
            onSyncNightMode = ::syncNightMode,
            onExtractReaderContent = ::extractReaderContent,
            onCancelAndApplyZoom = { web, token ->
                cancelZoom?.invoke()
                cancelZoom = web.applyPageZoom(tab.forcePageZoom, tab.pageZoomTarget, { tab.callbacks.accepts(token) }) { error = it }
            },
            onCancelZoomOnly = {
                runCatchingCancellable { cancelZoom?.invoke() }
                cancelZoom = null
            },
            isCurrentlyVisible = { currentlyVisible },
            onPrivateProfileFailure = ::showFeedback,
            onPrivateSessionEnded = {
                BrowserFileChooserBridge.cancelForOwner(browserOwnerId)
                privateMode = false
                privateTab = BrowserTab()
                editingAddress = false
                address = session.active.url.takeUnless { it == "about:blank" }.orEmpty()
                resetTransientChrome(session.active.restorationError)
            }
        )
    }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxSize()) {
                if (!session.bottomAddressBar) renderTopOrBottomAddressBar()
                if (findOpen) {
                    BrowserFindBar(
                        findText = findText,
                        matches = matches,
                        findFocusRequester = findFocusRequester,
                        onQueryChange = { query ->
                            findText = query
                            if (query.isEmpty()) {
                                matches = "0 / 0"
                                native?.clearMatches()
                            } else {
                                native?.findAllAsync(query)
                            }
                        },
                        onRequestHostInput = { hostInput(true) },
                        onFindPrev = { native?.findNext(false) },
                        onFindNext = { native?.findNext(true) },
                        onCloseFind = { findOpen = false; native?.clearMatches(); leaveEditor() }
                    )
                }
                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp)
                    )
                }
                error?.let { BrowserErrorBanner(errorMessage = it, onDismiss = { error = null }) }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (providerAvailable && !tab.renderFailed && (tab.url != "about:blank" || native != null || tab.state != null)) {
                        IndependentBrowserWebViewHost(
                            context = context,
                            tab = tab,
                            session = session,
                            library = library,
                            privateProfile = privateProfile,
                            privateMode = privateMode,
                            visible = visible,
                            browserOwnerId = browserOwnerId,
                            jsDialogs = jsDialogs,
                            customViewState = customViewState,
                            callbacks = webViewCallbacks,
                            webViewportModifier = webViewportModifier
                        )
                    } else if (tab.url != "about:blank") {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                if (tab.renderFailed) "网页渲染进程已退出" else "系统网页组件不可用",
                                style = MaterialTheme.typography.titleMedium
                            )
                            BrowserTonalAction(
                                onClick = { tab.renderFailed = false; providerAvailable = true; tab.state = null; error = null },
                                emphasized = true
                            ) {
                                Text("重新加载当前网页")
                            }
                        }
                    }

                    if (tab.readerMode && tab.url != "about:blank") {
                        ReaderModeOverlay(
                            article = readerArticle,
                            loading = readerLoading,
                            javascriptEnabled = tab.javascriptEnabled,
                            paperTheme = readerTheme,
                            fontSp = session.readerFontSp,
                            onSelectTheme = { readerTheme = it },
                            onDecreaseFont = { session.updateReaderFontSp(session.readerFontSp - 2) },
                            onIncreaseFont = { session.updateReaderFontSp(session.readerFontSp + 2) },
                            onEnableJsAndExtract = {
                                tab.javascriptEnabled = true
                                native?.settings?.javaScriptEnabled = true
                                extractReaderContent(native)
                            },
                            onRefreshExtract = { extractReaderContent(native) },
                            onExit = { tab.readerMode = false }
                        )
                    }

                    if (tab.url == "about:blank") {
                        BrowserHome(
                            query = address,
                            onQueryChange = { address = it },
                            requestHostInput = { hostInput(true) },
                            onSearch = { navigate(address) },
                            onEditingChanged = { editingAddress = it },
                            bookmarks = if (privateMode) emptyList() else library.bookmarks,
                            onOpen = { navigate(it) },
                            onBookmarks = { if (!privateMode) { leaveEditor(); libraryPane = "书签" } },
                            selectedEngine = session.searchEngine,
                            onSelectEngine = { session.searchEngine = it },
                            nightMode = session.nightMode,
                            onToggleNightMode = { toggleNightModeWithFeedback() },
                            incognitoMode = session.incognitoMode,
                            onToggleIncognito = {
                                session.incognitoMode = !session.incognitoMode
                                Toast.makeText(
                                    context,
                                    if (session.incognitoMode) "已暂停本地历史；登录、Cookie 和网站数据仍共享" else "已恢复记录本地历史",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            privateMode = privateMode,
                            privateAvailable = privateMode || privateAvailable,
                            onTogglePrivate = { togglePrivateMode() }
                        )
                    }
                }

                if (session.bottomAddressBar) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f))
                    renderTopOrBottomAddressBar()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .35f))
                BrowserBottomNavigationBar(
                    findOpen = findOpen,
                    readerModeActive = tab.readerMode && tab.url != "about:blank",
                    onBlankPage = tab.url == "about:blank",
                    canForward = canForward,
                    tabCount = session.tabs.size,
                    privateMode = privateMode,
                    incognitoMode = session.incognitoMode,
                    onBackClick = {
                        leaveEditor()
                        when {
                            findOpen -> { findOpen = false; native?.clearMatches() }
                            tab.readerMode && tab.url != "about:blank" -> tab.readerMode = false
                            else -> handleBrowserPageBack(
                                tab.url,
                                { native?.canGoBack() == true },
                                { native?.goBack() },
                                { navigate("about:blank") }
                            )
                        }
                    },
                    onForwardClick = { leaveEditor(); native?.goForward() },
                    onHomeClick = { navigate("about:blank") },
                    onTabsClick = { leaveEditor(); tabsOpen = true },
                    onMenuClick = { leaveEditor(); menuOpen = true }
                )
            }

            if (menuOpen) {
                val commonTools = buildBrowserTools(
                    BrowserMenuContext(
                        context = context,
                        session = session,
                        tab = tab,
                        library = library,
                        native = native,
                        privateMode = privateMode,
                        privateAvailable = privateAvailable,
                        findOpen = findOpen,
                        progress = progress,
                        error = error,
                        onAddressUpdated = { address = it },
                        onToggleNightMode = ::toggleNightModeWithFeedback,
                        onTogglePrivateMode = ::togglePrivateMode,
                        onOpenTabs = { tabsOpen = true },
                        onOpenLibrary = { libraryPane = it },
                        onOpenZoom = { zoomOpen = true },
                        onToggleFind = {
                            findOpen = !findOpen
                            if (!findOpen) {
                                native?.clearMatches()
                                leaveEditor()
                            }
                        },
                        onOpenExternal = ::openInExternalBrowser,
                        onConfirmDataClear = { confirmDataClear = true },
                        onReloadOrStop = {
                            error = null
                            if (progress < 100) { native?.stopLoading(); progress = 100 } else native?.reload()
                        },
                        onShowFeedback = ::showFeedback
                    )
                )
                CompactBrowserPanel("", { menuOpen = false }) {
                    CompactBrowserToolMenu(commonTools) { tool ->
                        menuOpen = false
                        tool.action()
                    }
                }
            }

            if (zoomOpen) {
                BrowserZoomSheet(
                    pagePercent = pagePercent, textZoom = tab.textZoom, forcePageZoom = tab.forcePageZoom,
                    onDismiss = { zoomOpen = false },
                    onTextZoomChange = { nextZoom -> tab.textZoom = nextZoom; native?.settings?.textZoom = nextZoom },
                    onPageZoomRequest = { req -> zoom(req) },
                    onForcePageZoomChange = { checked -> tab.forcePageZoom = checked; zoom() }
                )
            }
            if (tabsOpen) BrowserTabsSheet(
                session = session,
                confirmCloseAll = confirmCloseAllTabs,
                onConfirmCloseAllChange = { confirmCloseAllTabs = it },
                onDismiss = { confirmCloseAllTabs = false; tabsOpen = false }
            )
            libraryPane?.let { pane ->
                BrowserLibrarySheet(
                    pane = pane, entries = if (pane == "书签") library.bookmarks else library.history,
                    pendingRemoveBookmark = pendingRemoveBookmark,
                    onPendingRemoveBookmarkChange = { pendingRemoveBookmark = it },
                    onDismiss = { pendingRemoveBookmark = null; libraryPane = null },
                    onRequestHistoryClear = { confirmHistoryClear = true },
                    onOpenUrl = { url -> pendingRemoveBookmark = null; libraryPane = null; navigate(url) },
                    onRemoveBookmark = { url -> library.removeBookmark(url) }
                )
            }

            if (confirmHistoryClear) {
                BrowserClearHistoryDialog(
                    historySize = library.history.size,
                    onDismiss = { confirmHistoryClear = false },
                    onConfirmClear = { library.clearHistory(); confirmHistoryClear = false }
                )
            }

            if (confirmDataClear) {
                BrowserClearDataDialog(
                    onDismiss = { confirmDataClear = false },
                    onConfirmClear = {
                        confirmDataClear = false
                        val viewSnapshot = native
                        BrowserDataCleaner.clearBrowserWebData(
                            hasWebView = viewSnapshot != null,
                            clearCacheAction = { viewSnapshot?.clearCache(true) },
                            clearFormDataAction = { viewSnapshot?.clearFormData() },
                            removeCookiesAsync = { cb -> CookieManager.getInstance().removeAllCookies { cb(it) } },
                            flushCookies = { CookieManager.getInstance().flush() },
                            clearWebStorageAction = { WebStorage.getInstance().deleteAllData() },
                            onResult = { receipt -> Toast.makeText(context, receipt.detailMessage, Toast.LENGTH_SHORT).show() }
                        )
                    }
                )
            }

            pendingExternalOpenUrl?.let { targetUrl ->
                BrowserPrivateExternalOpenDialog(
                    url = targetUrl,
                    onDismiss = { pendingExternalOpenUrl = null },
                    onConfirmOpen = { pendingExternalOpenUrl = null; launchExternalBrowserIntent(targetUrl) }
                )
            }

            BrowserFullscreenVideoOverlay(customViewState); BrowserJsDialogOverlay(jsDialogs)
            SnackbarHost(feedback, Modifier.align(Alignment.BottomCenter).imePadding().padding(12.dp))
        }
    }
}
