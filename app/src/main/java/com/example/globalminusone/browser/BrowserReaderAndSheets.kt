package com.example.globalminusone.browser

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.ui.AppIcons

@Composable
internal fun BrowserAddressAndEngineBar(
    address: String,
    onAddressChange: (String) -> Unit,
    editingAddress: Boolean,
    onEditingChanged: (Boolean) -> Unit,
    url: String,
    privateMode: Boolean,
    incognitoMode: Boolean,
    nightMode: Boolean,
    progress: Int,
    selectedEngine: BrowserSearchEngine,
    onRequestHostInput: () -> Unit,
    onNavigate: (String, BrowserSearchEngine) -> Unit,
    onToggleNightMode: () -> Unit,
    onStopLoading: () -> Unit,
    onReload: () -> Unit,
    onSelectEngine: (BrowserSearchEngine) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp).height(46.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isHttps = url.startsWith("https://", ignoreCase = true)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = when {
                    privateMode || incognitoMode -> MaterialTheme.colorScheme.tertiaryContainer
                    isHttps -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    else -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                },
                modifier = Modifier.padding(end = 6.dp)
            ) {
                Text(
                    text = when {
                        privateMode -> "独立无痕"
                        incognitoMode -> "暂停历史"
                        isHttps -> "🔒"
                        else -> "⚠"
                    },
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            BrowserAddressField(
                address,
                onAddressChange,
                onRequestHostInput,
                { onNavigate(address, selectedEngine) },
                Modifier.weight(1f),
                onEditingChanged,
                placeholder = "使用 ${selectedEngine.label} 搜索或输入网址"
            )
            if (!editingAddress) {
                IconButton(
                    onClick = onToggleNightMode,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        AppIcons.DarkMode,
                        contentDescription = if (nightMode) "关闭夜间模式" else "开启夜间模式",
                        modifier = Modifier.size(18.dp),
                        tint = if (nightMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = {
                    if (editingAddress) onNavigate(address, selectedEngine)
                    else if (progress < 100) onStopLoading() else onReload()
                },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    if (editingAddress) AppIcons.ArrowForward else if (progress < 100) AppIcons.Close else AppIcons.Refresh,
                    contentDescription = if (editingAddress) "前往或搜索" else if (progress < 100) "停止加载" else "刷新",
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        if (editingAddress) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("引擎:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BrowserSearchEngine.entries.forEach { engine ->
                    val selected = selectedEngine == engine
                    Surface(
                        onClick = { onSelectEngine(engine) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Text(
                            text = engine.label,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserZoomSheet(
    pagePercent: Int,
    textZoom: Int,
    forcePageZoom: Boolean,
    onDismiss: () -> Unit,
    onTextZoomChange: (Int) -> Unit,
    onPageZoomRequest: (Int) -> Unit,
    onForcePageZoomChange: (Boolean) -> Unit
) {
    CompactBrowserPanel("字号与页面缩放 ($pagePercent%)", onDismiss) {
        Column(
            Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("网页文字大小 ${textZoom}%", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                BrowserTonalAction(
                    onClick = { onTextZoomChange((textZoom - 10).coerceAtLeast(50)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("A−") }
                Spacer(Modifier.width(6.dp))
                BrowserTextAction(
                    onClick = { onTextZoomChange(100) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) { Text("100%") }
                Spacer(Modifier.width(6.dp))
                BrowserTonalAction(
                    onClick = { onTextZoomChange((textZoom + 10).coerceAtMost(200)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("A＋") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            Text("整体画面比例（也可双指捏合缩放）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                BrowserTonalAction(onClick = { onPageZoomRequest((pagePercent - 25).coerceAtLeast(25)) }, modifier = Modifier.weight(1f)) { Text("−25%") }
                BrowserTonalAction(onClick = { onPageZoomRequest(100) }, modifier = Modifier.weight(1f)) { Text("重置 100%") }
                BrowserTonalAction(onClick = { onPageZoomRequest((pagePercent + 25).coerceAtMost(500)) }, modifier = Modifier.weight(1f)) { Text("＋25%") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("强制突破网页禁止缩放限制", Modifier.weight(1f), fontSize = 13.sp)
                BrowserCompactSwitch(checked = forcePageZoom, onCheckedChange = onForcePageZoomChange)
            }
        }
    }
}

@Composable
private fun BrowserCompactSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = tween(durationMillis = 150),
        label = "browser-switch-track"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 16.dp else 0.dp,
        animationSpec = tween(durationMillis = 150),
        label = "browser-switch-thumb"
    )
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 34.dp)
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = onCheckedChange
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = GmoMetricsDp.SWITCH_WIDTH.dp, height = GmoMetricsDp.SWITCH_HEIGHT.dp)
                .clip(CircleShape)
                .background(trackColor)
                .padding(3.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(16.dp)
                    .shadow(elevation = 1.dp, shape = CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
internal fun BrowserTabsSheet(
    session: IndependentBrowserSession,
    confirmCloseAll: Boolean = false,
    onConfirmCloseAllChange: (Boolean) -> Unit = {},
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    if (confirmCloseAll) {
        CompactBrowserPanel("关闭全部标签页？", { onConfirmCloseAllChange(false) }, footer = {
            BrowserTextAction(onClick = { onConfirmCloseAllChange(false) }, contentColor = scheme.onSurfaceVariant) { Text("取消") }
            BrowserTonalAction(onClick = {
                onConfirmCloseAllChange(false)
                session.closeAllTabs()
                onDismiss()
            }, destructive = true) {
                Text("确认关闭全部")
            }
        }) {
            Text("将关闭当前打开的全部 ${session.tabs.size} 个标签页，确定继续吗？", modifier = Modifier.padding(16.dp))
        }
        return
    }
    CompactBrowserPanel("标签页 ${session.tabs.size}/8", onDismiss, footer = {
        if (session.tabs.size > 1) {
            BrowserTextAction(onClick = { onConfirmCloseAllChange(true) }, contentColor = scheme.error) {
                Text("关闭全部")
            }
        }
        BrowserTonalAction(onClick = { if (session.openTab()) onDismiss() }, enabled = session.tabs.size < 8, emphasized = true) {
            Text("＋ 新标签页")
        }
    }) {
        LazyColumn(Modifier.heightIn(max = 340.dp).padding(horizontal = 8.dp)) {
            items(session.tabs, key = { it.id }) { entry ->
                val badges = buildList {
                    if (entry.desktop) add("桌面")
                    if (!entry.javascriptEnabled) add("禁JS")
                    if (entry.readerMode) add("阅读")
                    if (entry.blockedCount > 0) add("拦${entry.blockedCount}")
                }.joinToString(" · ")
                val active = entry.id == session.activeId
                Surface(
                    shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                    color = if (active) scheme.primaryContainer else scheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 46.dp)
                                .clickable { session.selectTab(entry.id); onDismiss() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                (if (active) "● " else "") + entry.title + (if (badges.isNotEmpty()) " [$badges]" else ""),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) scheme.onPrimaryContainer else scheme.onSurface
                            )
                            Text(
                                entry.url,
                                maxLines = 1,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { session.closeTab(entry.id) }, modifier = Modifier.size(44.dp)) {
                            Icon(AppIcons.Close, contentDescription = "关闭标签", tint = scheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserLibrarySheet(
    pane: String,
    entries: List<BrowserLink>,
    pendingRemoveBookmark: BrowserLink? = null,
    onPendingRemoveBookmarkChange: (BrowserLink?) -> Unit = {},
    onDismiss: () -> Unit,
    onRequestHistoryClear: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onRemoveBookmark: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    pendingRemoveBookmark?.let { target ->
        CompactBrowserPanel("移除书签？", { onPendingRemoveBookmarkChange(null) }, footer = {
            BrowserTextAction(onClick = { onPendingRemoveBookmarkChange(null) }, contentColor = scheme.onSurfaceVariant) { Text("取消") }
            BrowserTonalAction(onClick = {
                val url = target.url
                onPendingRemoveBookmarkChange(null)
                onRemoveBookmark(url)
            }, destructive = true) {
                Text("确认移除")
            }
        }) {
            Text("确定要从书签移除「${target.title.ifBlank { target.url }}」吗？", modifier = Modifier.padding(16.dp))
        }
        return
    }
    CompactBrowserPanel(
        pane,
        onDismiss,
        footer = if (pane == "历史" && entries.isNotEmpty()) ({
            BrowserTextAction(onClick = onRequestHistoryClear, contentColor = scheme.error) { Text("清空历史") }
        }) else null
    ) {
        if (entries.isEmpty()) {
            Text(
                if (pane == "书签") "还没有书签，可在菜单中收藏当前网页" else "还没有浏览记录",
                modifier = Modifier.padding(16.dp),
                color = scheme.onSurfaceVariant
            )
        } else LazyColumn(Modifier.heightIn(max = 340.dp)) {
            items(entries.distinctBy { it.url }, key = { it.url }) { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                            .clickable { onOpenUrl(entry.url) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = scheme.onSurface)
                        Text(entry.url, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
                    }
                    if (pane == "书签") {
                        BrowserTextAction(onClick = { onPendingRemoveBookmarkChange(entry) }, contentColor = scheme.error) {
                            Text("移除")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserClearHistoryDialog(
    historySize: Int,
    onDismiss: () -> Unit,
    onConfirmClear: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    CompactBrowserPanel("清空浏览历史？", onDismiss, footer = {
        BrowserTextAction(onClick = onDismiss, contentColor = scheme.onSurfaceVariant) { Text("取消") }
        BrowserTonalAction(onClick = onConfirmClear, enabled = historySize > 0, destructive = true) {
            Text("确认清空")
        }
    }) {
        Text("将删除独立浏览器的 $historySize 条浏览历史，无法撤销。", modifier = Modifier.padding(16.dp))
    }
}

@Composable
internal fun BrowserClearDataDialog(
    onDismiss: () -> Unit,
    onConfirmClear: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    CompactBrowserPanel("清理网页缓存与 Cookie？", onDismiss, footer = {
        BrowserTextAction(onClick = onDismiss, contentColor = scheme.onSurfaceVariant) { Text("取消") }
        BrowserTonalAction(onClick = onConfirmClear, destructive = true) {
            Text("确认清理")
        }
    }) {
        Text("将清除独立浏览器的缓存、表单、本地存储及全部网站 Cookie，无法撤销。\n保留项：书签、历史、标签与设置不会被删除。", modifier = Modifier.padding(16.dp))
    }
}

@Composable
internal fun ReaderModeOverlay(
    article: ReaderArticle?,
    loading: Boolean,
    javascriptEnabled: Boolean,
    paperTheme: ReaderPaperTheme,
    fontSp: Int,
    onSelectTheme: (ReaderPaperTheme) -> Unit,
    onDecreaseFont: () -> Unit,
    onIncreaseFont: () -> Unit,
    onEnableJsAndExtract: () -> Unit,
    onRefreshExtract: () -> Unit,
    onExit: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(paperTheme.bg)
    ) {
        Surface(
            color = paperTheme.text.copy(alpha = 0.06f),
            contentColor = paperTheme.text,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "阅读提纯",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = paperTheme.text,
                        maxLines = 1,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                    ReaderPaperTheme.entries.forEach { option ->
                        val selected = option == paperTheme
                        Surface(
                            onClick = { onSelectTheme(option) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) paperTheme.text.copy(alpha = 0.18f) else paperTheme.text.copy(alpha = 0.05f)
                        ) {
                            Text(
                                option.label,
                                fontSize = 11.sp,
                                color = paperTheme.text,
                                maxLines = 1,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    BrowserTextAction(
                        onClick = onDecreaseFont,
                        contentColor = paperTheme.text,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) { Text("A−", fontSize = 12.sp, maxLines = 1) }
                    BrowserTextAction(
                        onClick = onIncreaseFont,
                        contentColor = paperTheme.text,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) { Text("A＋", fontSize = 12.sp, maxLines = 1) }
                }
                BrowserTextAction(
                    onClick = onExit,
                    contentColor = paperTheme.text,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) { Text("退出", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }
        HorizontalDivider(color = paperTheme.muted.copy(alpha = 0.2f))

        when {
            loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp, color = paperTheme.text)
                        Text("正在提炼网页正文…", fontSize = 13.sp, color = paperTheme.muted)
                    }
                }
            }
            !javascriptEnabled -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("当前标签已关闭 JS 脚本，无法读取网页正文", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = paperTheme.text)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReaderPaperActionPill("开启 JS 并提取", paperTheme, emphasized = true, onClick = onEnableJsAndExtract)
                            ReaderPaperActionPill("返回原网页", paperTheme, emphasized = false, onClick = onExit)
                        }
                    }
                }
            }
            article == null || article.blocks.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("当前页面未检测到可提纯的长文段落", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = paperTheme.text)
                        Text("适用于新闻、博客、百科、技术文档等正文页面。", fontSize = 12.sp, color = paperTheme.muted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReaderPaperActionPill("重新提取", paperTheme, emphasized = false, onClick = onRefreshExtract)
                            ReaderPaperActionPill("返回原网页", paperTheme, emphasized = true, onClick = onExit)
                        }
                    }
                }
            }
            else -> {
                SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "reader-header") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = article.title,
                                    fontSize = (fontSp + 4).sp,
                                    lineHeight = (fontSp + 10).sp,
                                    fontWeight = FontWeight.Bold,
                                    color = paperTheme.text
                                )
                                if (article.site.isNotBlank()) {
                                    Text(
                                        text = "${article.site} · 共 ${article.blocks.size} 段",
                                        fontSize = 11.sp,
                                        color = paperTheme.muted
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(top = 6.dp),
                                    color = paperTheme.muted.copy(alpha = 0.25f)
                                )
                            }
                        }
                        items(article.blocks.size, key = { "rb-$it" }) { idx ->
                            val block = article.blocks[idx]
                            if (block.isHeading) {
                                Text(
                                    text = block.text,
                                    fontSize = (fontSp + 2).sp,
                                    lineHeight = (fontSp + 8).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = paperTheme.text,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            } else {
                                Text(
                                    text = block.text,
                                    fontSize = fontSp.sp,
                                    lineHeight = (fontSp * 1.72f).sp,
                                    color = paperTheme.text
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderPaperActionPill(
    label: String,
    paperTheme: ReaderPaperTheme,
    emphasized: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = paperTheme.text.copy(alpha = if (emphasized) 0.16f else 0.08f)
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
            color = paperTheme.text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

internal class BrowserTool(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val destructive: Boolean = false,
    val group: BrowserToolGroup = BrowserToolGroup.PAGE,
    val action: () -> Unit
)

@Composable
internal fun BrowserBarButton(label: String, icon: ImageVector, enabled: Boolean, modifier: Modifier, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled, modifier = modifier.height(48.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun BrowserNavigationButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    modifier: Modifier,
    active: Boolean = false,
    destructive: Boolean = false,
    action: () -> Unit
) {
    val containerColor = when {
        destructive && enabled -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
        active -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        destructive -> MaterialTheme.colorScheme.error
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = action,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = containerColor,
        modifier = modifier.heightIn(min = 58.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(5.dp))
            Text(
                label,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
internal fun BrowserFindField(
    value: String, onValueChange: (String) -> Unit, requestHostInput: () -> Unit,
    modifier: Modifier = Modifier, editorFocusRequester: androidx.compose.ui.focus.FocusRequester? = null
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    BrowserAddressField(
        value,
        onValueChange,
        requestHostInput,
        { keyboard?.hide(); focusManager.clearFocus() },
        modifier,
        placeholder = "查找网页正文",
        keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
        imeAction = ImeAction.Search,
        editorFocusRequester = editorFocusRequester
    )
}

/** Genuine Desktop Chrome User-Agent without Android '; wv' or 'Mobile' tokens so sites serve full desktop layouts. */
internal fun desktopAgent(agent: String): String {
    val chromeMatch = Regex("Chrome/[0-9.]+").find(agent)?.value ?: "Chrome/130.0.0.0"
    return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) $chromeMatch Safari/537.36"
}
