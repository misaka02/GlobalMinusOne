package com.example.globalminusone.ui.panel.customcard

import android.content.Context
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import com.example.globalminusone.system.copyTextWithToast
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.globalminusone.browser.NightModeWebViewContext
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import java.io.File
import kotlinx.coroutines.delay

@Stable
private class WebCardViewHolder {
    var webView: WebView? = null
    var nightContext: NightModeWebViewContext? = null
    var bridge: WebCardRuntimeBridge? = null
    var lastActive: Boolean? = null
    var lastThemeTokens: WebCardThemeTokens? = null
}

@NonRestartableComposable
@Composable
internal fun WebCustomCardSurface(
    item: ComponentItem,
    loaded: LoadedCustomCard,
    slotMounted: Boolean,
    webActive: Boolean,
    store: CustomCardPackageStore,
    repository: MinusOneRepository,
    isEditMode: Boolean = false,
    isPodView: Boolean = false,
    reloadTrigger: Int = 0,
    onExpandPod: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val slotKey = "${item.id}:inline"
    LaunchedEffect(slotKey, slotMounted, isEditMode, isPodView) {
        if (!isPodView) {
            if (slotMounted && !isEditMode) WebCustomCardSlotRegistry.tryAcquire(slotKey)
            else WebCustomCardSlotRegistry.release(slotKey)
        }
    }
    DisposableEffect(slotKey, isPodView) {
        onDispose { if (!isPodView) WebCustomCardSlotRegistry.release(slotKey) }
    }
    val activeSlots by WebCustomCardSlotRegistry.activeSlots.collectAsState()

    val cardDir = loaded.cardDir
    val manifest = loaded.record.manifest
    var crashCounter by remember(item.id, manifest.id) { mutableIntStateOf(0) }
    var renderCrashed by remember(item.id, manifest.id, reloadTrigger) { mutableStateOf(false) }
    var diagnostics by remember(item.id, manifest.id, reloadTrigger) { mutableStateOf<List<String>>(emptyList()) }
    var diagnosticsExpanded by remember(item.id, manifest.id, reloadTrigger) { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            isEditMode -> WebCardPlaceholderBox(manifest.name, "HTML/JS 卡片 · 编辑模式中已暂停交互（退出编辑后可用）")
            cardDir == null -> WebCardPlaceholderBox(manifest.name, "网页卡片安装目录不可用")
            renderCrashed -> WebCardCrashFallbackBox(manifest.name) { renderCrashed = false; crashCounter++ }
            !isPodView && !slotMounted -> WebCardPlaceholderBox(manifest.name, "HTML/JS 卡片 · 切至当前页后加载")
            !isPodView && slotKey !in activeSlots -> WebCardStandbyCover(
                manifest.name, manifest.description.ifBlank { "同屏活跃 Web 卡片已达上限，点击立即唤醒" }
            ) { WebCustomCardSlotRegistry.promote(slotKey) }
            else -> {
                val props = remember(manifest, item.customCardPropsJson) {
                    DeclarativeTemplateEvaluator.mergeProps(manifest, item.customCardPropsJson)
                }
                val meta = loaded.record.meta
                key(
                    item.id, manifest.id, item.customCardPropsJson,
                    meta.installedAtMs, meta.revokedPermissions, reloadTrigger, crashCounter, isPodView
                ) {
                    SandboxedWebViewHost(
                        cardDir = cardDir, loaded = loaded, props = props, active = webActive,
                        isPodView = isPodView, store = store, repository = repository,
                        onExpandPod = onExpandPod, onCrash = { renderCrashed = true },
                        onDiagnostic = { msg -> diagnostics = appendWebCardDiagnostic(diagnostics, msg) }
                    )
                }
            }
        }
        if (diagnostics.isNotEmpty()) {
            WebCardDiagnosticPill(
                history = diagnostics,
                expanded = diagnosticsExpanded,
                onToggleExpand = { diagnosticsExpanded = !diagnosticsExpanded },
                onDismiss = { diagnostics = emptyList(); diagnosticsExpanded = false },
                modifier = Modifier.align(Alignment.BottomCenter).padding(4.dp)
            )
        }
    }
}

@Composable
private fun SandboxedWebViewHost(
    cardDir: File,
    loaded: LoadedCustomCard,
    props: Map<String, String>,
    active: Boolean,
    isPodView: Boolean,
    store: CustomCardPackageStore,
    repository: MinusOneRepository,
    onExpandPod: () -> Unit,
    onCrash: () -> Unit,
    onDiagnostic: (String) -> Unit
) {
    val context = LocalContext.current
    val panelPalette = LocalPanelPalette.current
    val cardColors = LocalCardColors.current
    val scope = rememberCoroutineScope()
    val themeTokens = WebCustomCardViewFactory.buildWebCardTokens(
        panelPalette, cardColors, panelPalette.themeConfig.cardCornerRadiusDp
    )
    val latestTheme by rememberUpdatedState(themeTokens)
    val latestActive by rememberUpdatedState(active)
    val latestExpand by rememberUpdatedState(onExpandPod)
    val latestCrash by rememberUpdatedState(onCrash)
    val latestDiag by rememberUpdatedState(onDiagnostic)
    val latestProps by rememberUpdatedState(props)
    val latestClosePanel by rememberUpdatedState(LocalPanelActions.current.closePanelForExternalApp)
    val holder = remember { WebCardViewHolder() }
    val manifest = loaded.record.effectiveManifest()
    var firstFrameReady by remember { mutableStateOf(false) }
    val animMs = panelPalette.themeConfig.resolvedModalMenuMs()
    val contentAlpha by animateFloatAsState(
        targetValue = if (firstFrameReady) 1f else 0f,
        animationSpec = MotionTokens.quickFadeSpec(animMs),
        label = "webCardFade"
    )
    LaunchedEffect(Unit) {
        delay(450L)
        firstFrameReady = true
    }

    BindWebCardEffects(active = active, themeTokens = themeTokens, holder = holder)

    AndroidView(
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = contentAlpha },
        factory = { viewCtx ->
            val mountConfig = WebCardMountConfig(
                cardId = manifest.id, entry = manifest.entry, cardDir = cardDir,
                manifest = manifest, props = props, store = store, repository = repository,
                isPodView = isPodView, scope = scope, themeProvider = { latestTheme },
                onExpandPod = { latestExpand() }, onRenderCrashed = { latestCrash() },
                onDiagnostic = { latestDiag(it) }, onFirstFrameReady = { firstFrameReady = true },
                onPageLoaded = {
                    if (!latestActive) {
                        holder.webView?.onPause()
                        holder.webView?.evaluateJavascript(
                            "window.dispatchEvent(new CustomEvent('gmo:visibilitychange',{detail:{visible:false}}));",
                            null
                        )
                    }
                },
                mountedRevision = com.example.globalminusone.data.customcard.CustomCardStoreRegistry.currentCardRevision(manifest.id),
                propsProvider = { latestProps },
                onClosePanelForExternal = { latestClosePanel?.invoke() }
            )
            mountWebCardIntoHolder(viewCtx, context.applicationContext, mountConfig, holder, active)
        }
    )
}

@Composable
private fun BindWebCardEffects(
    active: Boolean,
    themeTokens: WebCardThemeTokens,
    holder: WebCardViewHolder
) {
    LaunchedEffect(active) {
        val wv = holder.webView ?: return@LaunchedEffect
        if (holder.lastActive == active) return@LaunchedEffect
        holder.lastActive = active
        if (active) {
            wv.onResume()
        } else {
            wv.clearFocus()
            val imm = wv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(wv.windowToken, 0)
            wv.onPause()
        }
        wv.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('gmo:visibilitychange',{detail:{visible:$active}}));",
            null
        )
    }
    LaunchedEffect(themeTokens) {
        holder.nightContext?.nightMode = themeTokens.isDark
        if (holder.lastThemeTokens == themeTokens) return@LaunchedEffect
        holder.lastThemeTokens = themeTokens
        holder.webView?.evaluateJavascript(CustomCardWebSecurity.buildThemeCssScript(themeTokens), null)
    }
    DisposableEffect(Unit) {
        onDispose {
            WebCustomCardViewFactory.teardownWebView(holder.webView, holder.bridge)
            holder.webView = null
            holder.bridge = null
            holder.nightContext = null
            holder.lastActive = null
            holder.lastThemeTokens = null
        }
    }
}

private fun mountWebCardIntoHolder(
    viewCtx: Context,
    appContext: Context,
    mountConfig: WebCardMountConfig,
    holder: WebCardViewHolder,
    active: Boolean
): WebView {
    val initialTheme = mountConfig.themeProvider()
    val (wv, nightCtx) = WebCustomCardViewFactory.createWebView(viewCtx, mountConfig, initialTheme.isDark)
    wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    val bridge = WebCardRuntimeBridge(appContext, wv, mountConfig)
    wv.addJavascriptInterface(bridge, "_gmoNative")
    WebCustomCardViewFactory.attachTouchHandler(wv, mountConfig.isPodView, bridge)
    holder.webView = wv
    holder.nightContext = nightCtx
    holder.bridge = bridge
    holder.lastActive = active
    holder.lastThemeTokens = initialTheme
    if (active) wv.onResume() else wv.onPause()
    wv.loadUrl(CustomCardWebSecurity.cardBaseUrl(mountConfig.cardId, mountConfig.entry))
    return wv
}

@NonRestartableComposable
@Composable
private fun WebCardPlaceholderBox(title: String, subtitle: String) {
    val colors = LocalCardColors.current
    Box(modifier = Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(subtitle, color = colors.textSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@NonRestartableComposable
@Composable
private fun WebCardStandbyCover(title: String, description: String, onWake: () -> Unit) {
    val colors = LocalCardColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colors.iconBackground.copy(alpha = 0.72f),
        modifier = Modifier.fillMaxSize().padding(4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(modifier = Modifier.height(3.dp))
            Text(description, color = colors.textSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.height(6.dp))
            com.example.globalminusone.ui.shared.GmoTonalButton(
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.ACCENT_SOFT,
                onClick = onWake
            ) {
                Text("点击唤醒运行", fontSize = 11.sp)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun WebCardCrashFallbackBox(title: String, onReload: () -> Unit) {
    val colors = LocalCardColors.current
    Box(modifier = Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("网页渲染进程已回收", color = colors.textSecondary, fontSize = 10.sp)
            com.example.globalminusone.ui.shared.GmoTextButton(onClick = onReload, contentColor = colors.accent) {
                Text("重新加载", fontSize = 11.sp)
            }
        }
    }
}

internal const val MAX_WEB_CARD_DIAGNOSTICS = 10

internal fun appendWebCardDiagnostic(
    history: List<String>,
    message: String,
    maxEntries: Int = MAX_WEB_CARD_DIAGNOSTICS
): List<String> {
    val clean = message.trim()
    if (clean.isEmpty() || maxEntries <= 0) return history
    return (history + clean).takeLast(maxEntries)
}

@NonRestartableComposable
@Composable
private fun WebCardDiagnosticPill(
    history: List<String>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val latest = history.lastOrNull().orEmpty()
    val allText = history.mapIndexed { idx, line -> "${idx + 1}. $line" }.joinToString("\n")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xE67F1D1D), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (expanded) {
            WebCardDiagnosticHistoryPanel(
                history = history,
                onCopyAll = { copyTextWithToast(context, "gmo_card_err_all", allText, "已复制全部 ${history.size} 条报错") },
                onCollapse = onToggleExpand,
                onClear = onDismiss
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (history.size > 1) "[${history.size}] $latest" else latest,
                color = Color.White,
                fontSize = 10.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clickable(onClick = onToggleExpand)
            )
            Text(
                text = if (expanded) "收起" else "历史(${history.size})",
                color = Color(0xFFFEE2E2),
                fontSize = 10.sp,
                modifier = Modifier.clickable(onClick = onToggleExpand)
            )
            Text("复制", color = Color(0xFFFCA5A5), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { copyTextWithToast(context, "gmo_card_err", latest, "已复制报错信息") })
            Text("✕", color = Color.White, fontSize = 11.sp, modifier = Modifier.clickable(onClick = onDismiss))
        }
    }
}

@Composable
private fun WebCardDiagnosticHistoryPanel(
    history: List<String>,
    onCopyAll: () -> Unit,
    onCollapse: () -> Unit,
    onClear: () -> Unit
) {
    val context = LocalContext.current
    val historyScroll = rememberScrollState()
    val gestureOwnership = LocalPanelGestureOwnership.current
    val canScrollHistory = historyScroll.canScrollForward || historyScroll.canScrollBackward
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 132.dp)
                .ownPanelScrollGestures(
                    enabled = canScrollHistory,
                    axis = PanelGestureAxis.Vertical,
                    canScrollVertically = { dy -> if (dy < 0f) historyScroll.canScrollForward else historyScroll.canScrollBackward }
                )
                .verticalScroll(
                    historyScroll,
                    enabled = canScrollHistory && !gestureOwnership.exclusiveVerticalActive,
                    flingBehavior = rememberPanelFlingBehavior()
                ),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            history.forEachIndexed { idx, entry ->
                Text(
                    text = "${idx + 1}. $entry",
                    color = Color(0xFFFEE2E2),
                    fontSize = 9.5.sp,
                    modifier = Modifier.fillMaxWidth().clickable {
                        copyTextWithToast(context, "gmo_card_err_item", entry, "已复制第 ${idx + 1} 条报错")
                    }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("复制全部", color = Color(0xFFFCA5A5), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(onClick = onCopyAll))
            Text("收起", color = Color.White, fontSize = 10.sp, modifier = Modifier.clickable(onClick = onCollapse))
            Text("清空", color = Color(0xFFFEE2E2), fontSize = 10.sp, modifier = Modifier.clickable(onClick = onClear))
        }
    }
}
