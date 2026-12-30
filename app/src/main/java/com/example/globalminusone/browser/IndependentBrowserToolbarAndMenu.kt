package com.example.globalminusone.browser

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.AppIcons

@Composable
internal fun BrowserFindBar(
    findText: String,
    matches: String,
    findFocusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onRequestHostInput: () -> Unit,
    onFindPrev: () -> Unit,
    onFindNext: () -> Unit,
    onCloseFind: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(46.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BrowserFindField(
            findText,
            onQueryChange,
            onRequestHostInput,
            Modifier.weight(1f),
            editorFocusRequester = findFocusRequester
        )
        Text(matches, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp))
        BrowserTextAction(
            onClick = onFindPrev,
            enabled = findText.isNotBlank(),
            modifier = Modifier.width(42.dp).heightIn(min = 44.dp),
            contentPadding = PaddingValues(2.dp)
        ) { Text("上个", fontSize = 12.sp) }
        BrowserTextAction(
            onClick = onFindNext,
            enabled = findText.isNotBlank(),
            modifier = Modifier.width(42.dp).heightIn(min = 44.dp),
            contentPadding = PaddingValues(2.dp)
        ) { Text("下个", fontSize = 12.sp) }
        IconButton(onClick = onCloseFind, modifier = Modifier.size(36.dp)) {
            Icon(AppIcons.Close, "关闭查找", Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun BrowserErrorBanner(errorMessage: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                errorMessage,
                Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                Icon(
                    AppIcons.Close,
                    "关闭错误提示",
                    Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@Composable
internal fun BrowserBottomNavigationBar(
    findOpen: Boolean,
    readerModeActive: Boolean,
    onBlankPage: Boolean,
    canForward: Boolean,
    tabCount: Int,
    privateMode: Boolean,
    incognitoMode: Boolean,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onTabsClick: () -> Unit,
    onMenuClick: () -> Unit
) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        BrowserBarButton(
            if (findOpen) "收起查找" else if (readerModeActive) "退出阅读" else "后退",
            AppIcons.KeyboardArrowLeft,
            findOpen || !onBlankPage,
            Modifier.weight(1f),
            onBackClick
        )
        BrowserBarButton("前进", AppIcons.KeyboardArrowRight, canForward, Modifier.weight(1f), onForwardClick)
        BrowserBarButton("主页", AppIcons.Home, true, Modifier.weight(1f), onHomeClick)
        IconButton(
            onClick = onTabsClick,
            enabled = !privateMode,
            modifier = Modifier.weight(1f).height(48.dp).semantics { contentDescription = "标签页 $tabCount" }
        ) {
            Box(
                Modifier.size(22.dp).border(
                    1.5.dp,
                    if (privateMode || incognitoMode) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    RoundedCornerShape(5.dp)
                ),
                contentAlignment = Alignment.Center
            ) {
                Text("$tabCount", style = MaterialTheme.typography.labelSmall)
            }
        }
        BrowserBarButton("菜单", AppIcons.Menu, true, Modifier.weight(1f), onMenuClick)
    }
}

internal class BrowserMenuContext(
    val context: Context,
    val session: IndependentBrowserSession,
    val tab: BrowserTab,
    val library: BrowserLibrary,
    val native: WebView?,
    val privateMode: Boolean,
    val privateAvailable: Boolean,
    val findOpen: Boolean,
    val progress: Int,
    val error: String?,
    val onAddressUpdated: (String) -> Unit,
    val onToggleNightMode: () -> Unit,
    val onTogglePrivateMode: () -> Unit,
    val onOpenTabs: () -> Unit,
    val onOpenLibrary: (String) -> Unit,
    val onOpenZoom: () -> Unit,
    val onToggleFind: () -> Unit,
    val onOpenExternal: (String) -> Unit,
    val onConfirmDataClear: () -> Unit,
    val onReloadOrStop: () -> Unit,
    val onShowFeedback: (String) -> Unit
)

internal fun buildBrowserTools(menu: BrowserMenuContext): List<BrowserTool> =
    buildDisplayTools(menu) + buildPrivacyTools(menu) + buildLibraryTools(menu) + buildPageActionTools(menu)

private fun buildDisplayTools(menu: BrowserMenuContext): List<BrowserTool> {
    val tab = menu.tab
    val session = menu.session
    val onPage = tab.url != "about:blank"
    return listOf(
        BrowserTool("夜间模式", AppIcons.DarkMode, active = session.nightMode, group = BrowserToolGroup.DISPLAY) {
            menu.onToggleNightMode()
        },
        BrowserTool("阅读提纯", AppIcons.EditNote, enabled = onPage, active = tab.readerMode, group = BrowserToolGroup.DISPLAY) {
            tab.readerMode = !tab.readerMode
        },
        BrowserTool("桌面网页", AppIcons.Language, active = tab.desktop, group = BrowserToolGroup.DISPLAY) {
            toggleDesktopMode(menu.context, tab, menu.native, menu.onAddressUpdated)
        },
        BrowserTool("字号缩放", AppIcons.Search, enabled = menu.native != null && onPage, group = BrowserToolGroup.DISPLAY) {
            menu.onOpenZoom()
        },
        BrowserTool(
            if (session.bottomAddressBar) "顶栏地址" else "底栏地址",
            AppIcons.SwapVert,
            active = session.bottomAddressBar,
            group = BrowserToolGroup.DISPLAY
        ) { session.bottomAddressBar = !session.bottomAddressBar }
    )
}

private fun buildPrivacyTools(menu: BrowserMenuContext): List<BrowserTool> {
    val context = menu.context
    val session = menu.session
    val tab = menu.tab
    val native = menu.native
    val onPage = tab.url != "about:blank"
    val privateLabel = when {
        menu.privateMode -> "关闭独立无痕"
        menu.privateAvailable -> "独立无痕"
        else -> "无痕不可用"
    }
    val adBlockLabel = when {
        !session.adBlockEnabled -> "广告拦截"
        tab.blockedCount > 99 -> "拦截99+"
        else -> "拦截(${tab.blockedCount})"
    }
    return listOf(
        BrowserTool("暂停本地历史", AppIcons.Shield, active = session.incognitoMode, group = BrowserToolGroup.PRIVACY) {
            session.incognitoMode = !session.incognitoMode
            Toast.makeText(
                context,
                if (session.incognitoMode) "已暂停本地历史；登录、Cookie 和网站数据仍共享" else "已恢复记录本地历史",
                Toast.LENGTH_SHORT
            ).show()
        },
        BrowserTool(
            privateLabel,
            AppIcons.Shield,
            enabled = menu.privateMode || menu.privateAvailable,
            active = menu.privateMode,
            group = BrowserToolGroup.PRIVACY
        ) { menu.onTogglePrivateMode() },
        BrowserTool(
            if (session.privateGracePeriodSec > 0) "无痕保留${session.privateGracePeriodSec}s" else "无痕收起即清",
            AppIcons.Shield,
            active = session.privateGracePeriodSec == 0,
            group = BrowserToolGroup.PRIVACY
        ) {
            session.privateGracePeriodSec =
                if (session.privateGracePeriodSec > 0) 0 else IndependentBrowserSession.DEFAULT_PRIVATE_GRACE_SEC
        },
        BrowserTool(adBlockLabel, AppIcons.Shield, active = session.adBlockEnabled, group = BrowserToolGroup.PRIVACY) {
            session.adBlockEnabled = !session.adBlockEnabled
            if (onPage) native?.reload()
            Toast.makeText(
                context,
                if (session.adBlockEnabled) "已开启广告与追踪器拦截" else "已关闭广告拦截",
                Toast.LENGTH_SHORT
            ).show()
        },
        BrowserTool("无图省流", AppIcons.Image, active = session.noImageMode, group = BrowserToolGroup.PRIVACY) {
            toggleNoImageMode(context, session, tab, native)
        },
        BrowserTool(
            if (tab.javascriptEnabled) "JS:开启" else "JS:已禁",
            AppIcons.Code,
            active = tab.javascriptEnabled,
            group = BrowserToolGroup.PRIVACY
        ) { toggleJavascriptMode(context, tab, native) },
        BrowserTool("清理数据…", AppIcons.Delete, enabled = !menu.privateMode, destructive = true, group = BrowserToolGroup.PRIVACY) {
            menu.onConfirmDataClear()
        }
    )
}

private fun buildLibraryTools(menu: BrowserMenuContext): List<BrowserTool> {
    val tab = menu.tab
    val bookmarked = menu.library.bookmarks.any { it.url == tab.url }
    val canBookmark = !menu.privateMode && tab.url != "about:blank" && menu.error == null
    return listOf(
        BrowserTool("新标签", AppIcons.Add, enabled = !menu.privateMode, group = BrowserToolGroup.LIBRARY) {
            if (!menu.session.openTab()) menu.onOpenTabs()
        },
        BrowserTool("书签", BrowserIcons.Bookmark, enabled = !menu.privateMode, group = BrowserToolGroup.LIBRARY) {
            menu.onOpenLibrary("书签")
        },
        BrowserTool("历史", AppIcons.History, enabled = !menu.privateMode, group = BrowserToolGroup.LIBRARY) {
            menu.onOpenLibrary("历史")
        },
        BrowserTool(
            if (bookmarked) "已收藏" else "添加收藏",
            BrowserIcons.Star,
            enabled = canBookmark,
            active = bookmarked,
            group = BrowserToolGroup.LIBRARY
        ) {
            if (bookmarked) {
                menu.library.removeBookmark(tab.url)
                menu.onShowFeedback("已取消收藏")
            } else {
                menu.library.bookmark(tab.title, tab.url)
                menu.onShowFeedback("已加入书签收藏")
            }
        }
    )
}

private fun buildPageActionTools(menu: BrowserMenuContext): List<BrowserTool> {
    val tab = menu.tab
    val onPage = tab.url != "about:blank"
    val loading = menu.progress < 100
    return listOf(
        BrowserTool("页内查找", AppIcons.Search, enabled = menu.native != null && onPage, active = menu.findOpen) {
            menu.onToggleFind()
        },
        BrowserTool("复制链接", AppIcons.ContentCopy, enabled = onPage) {
            copyTextWithToast(menu.context, tab.title, tab.url, "已复制当前网址")
        },
        BrowserTool(if (menu.privateMode) "外部打开(普通)" else "外部打开", AppIcons.OpenInNew, enabled = onPage) {
            menu.onOpenExternal(tab.url)
        },
        BrowserTool(
            if (loading) "停止加载" else "刷新页面",
            if (loading) AppIcons.Close else AppIcons.Refresh,
            enabled = onPage
        ) { menu.onReloadOrStop() }
    )
}

private fun toggleNoImageMode(
    context: Context,
    session: IndependentBrowserSession,
    tab: BrowserTab,
    native: WebView?
) {
    session.noImageMode = !session.noImageMode
    native?.let { view ->
        view.settings.loadsImagesAutomatically = true
        view.settings.blockNetworkImage = session.noImageMode
        if (!session.noImageMode && tab.url != "about:blank") view.reload()
    }
    Toast.makeText(
        context,
        if (session.noImageMode) "已开启无图省流（拦截网络图片）" else "已恢复加载网络图片",
        Toast.LENGTH_SHORT
    ).show()
}

private fun toggleJavascriptMode(context: Context, tab: BrowserTab, native: WebView?) {
    tab.javascriptEnabled = !tab.javascriptEnabled
    native?.let { view ->
        view.settings.javaScriptEnabled = tab.javascriptEnabled
        if (tab.url != "about:blank") view.reload()
    }
    Toast.makeText(
        context,
        if (tab.javascriptEnabled) "已允许当前标签执行 JS 脚本" else "已禁止当前标签执行 JS 脚本",
        Toast.LENGTH_SHORT
    ).show()
}

private fun toggleDesktopMode(
    context: Context,
    tab: BrowserTab,
    native: WebView?,
    onAddressUpdated: (String) -> Unit
) {
    tab.desktop = !tab.desktop
    tab.pageZoomTarget = null
    native?.let { view ->
        val baseUa = runCatchingCancellable { WebSettings.getDefaultUserAgent(context) }
            .getOrDefault(view.settings.userAgentString.orEmpty())
        view.settings.userAgentString = if (tab.desktop) desktopAgent(baseUa) else baseUa
        view.settings.useWideViewPort = true
        view.settings.loadWithOverviewMode = true
        if (tab.url != "about:blank") {
            val nextUrl = desktopPreferredUrl(tab.url, tab.desktop)
            if (nextUrl != tab.url) {
                tab.url = nextUrl
                onAddressUpdated(nextUrl)
                view.loadUrl(nextUrl)
            } else {
                if (!tab.desktop && tab.javascriptEnabled) {
                    runCatchingCancellable { view.evaluateJavascript(BrowserDomStyles.desktopViewportScript(false), null) }
                }
                view.reload()
            }
        }
    }
    Toast.makeText(context, if (tab.desktop) "已切换为桌面版网页" else "已恢复为手机版网页", Toast.LENGTH_SHORT).show()
}
