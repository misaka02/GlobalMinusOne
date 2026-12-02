package com.example.globalminusone.ui.panel.customcard

import android.content.Context
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import com.example.globalminusone.system.copyTextWithToast
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
    if (!isPodView) {
        remember(slotKey, slotMounted, isEditMode) {
            if (slotMounted && !isEditMode) WebCustomCardSlotRegistry.tryAcquire(slotKey)
            else WebCustomCardSlotRegistry.release(slotKey)
        }
        DisposableEffect(slotKey) {
            onDispose { WebCustomCardSlotRegistry.release(slotKey) }
        }
    }
    val activeSlots by WebCustomCardSlotRegistry.activeSlots.collectAsState()

    val cardDir = loaded.cardDir
    val manifest = loaded.record.manifest
    var crashCounter by remember(item.id, manifest.id) { mutableIntStateOf(0) }
    var renderCrashed by remember(item.id, manifest.id, reloadTrigger) { mutableStateOf(false) }
    var latestDiagnostic by remember(item.id, manifest.id, reloadTrigger) { mutableStateOf<String?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            isEditMode -> WebCardPlaceholderBox(manifest.name, "HTML/JS 卡片 · 编辑模式中已暂停交互（退出编辑后可用）")
            cardDir == null -> WebCardPlaceholderBox(manifest.name, "网页卡片安装目录不可用")
            renderCrashed -> WebCardCrashFallbackBox(manifest.name) { renderCrashed = false; crashCounter++ }
            !isPodView && !slotMounted -> WebCardPlaceholderBox(manifest.name, "HTML/JS 卡片 · 切至当前页后加载")
            !isPodView && slotKey !in activeSlots -> WebCardStandbyCover(
                title = manifest.name,
                description = manifest.description.ifBlank { "同屏活跃 Web 卡片已达上限，点击立即唤醒" },
                onWake = { WebCustomCardSlotRegistry.promote(slotKey) }
            )
            else -> {
                val props = remember(manifest, item.customCardPropsJson) {
                    DeclarativeTemplateEvaluator.mergeProps(manifest, item.customCardPropsJson)
                }
                key(
                    item.id,
                    manifest.id,
                    loaded.record.meta.installedAtMs,
                    loaded.record.meta.revokedPermissions,
                    reloadTrigger,
                    crashCounter,
                    isPodView
                ) {
                    SandboxedWebViewHost(
                        cardDir = cardDir, loaded = loaded, props = props, active = webActive,
                        isPodView = isPodView, store = store, repository = repository,
                        onExpandPod = onExpandPod, onCrash = { renderCrashed = true },
                        onDiagnostic = { latestDiagnostic = it }
                    )
                }
            }
        }
        latestDiagnostic?.let { diag ->
            WebCardDiagnosticPill(
                message = diag,
                onDismiss = { latestDiagnostic = null },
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
    val holder = remember { WebCardViewHolder() }
    val manifest = loaded.record.effectiveManifest()
    var firstFrameReady by remember { mutableStateOf(false) }
    val contentAlpha by animateFloatAsState(
        targetValue = if (firstFrameReady) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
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
                }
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

@Composable
private fun WebCardStandbyCover(title: String, description: String, onWake: () -> Unit) {
    val colors = LocalCardColors.current
    val palette = LocalPanelPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colors.iconBackground.copy(alpha = 0.72f),
        border = BorderStroke(0.8.dp, palette.cardBorder),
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
            FilledTonalButton(onClick = onWake) {
                Text("点击唤醒运行", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun WebCardCrashFallbackBox(title: String, onReload: () -> Unit) {
    val colors = LocalCardColors.current
    Box(modifier = Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("网页渲染进程已回收", color = colors.textSecondary, fontSize = 10.sp)
            TextButton(onClick = onReload) { Text("重新加载", color = colors.accent, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun WebCardDiagnosticPill(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xE67F1D1D), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = message,
            color = Color.White,
            fontSize = 10.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).clickable {
                copyTextWithToast(context, "gmo_card_err", message, "已复制报错信息")
            }
        )
        Text("复制", color = Color(0xFFFCA5A5), fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable { copyTextWithToast(context, "gmo_card_err", message, "已复制报错信息") })
        Text("✕", color = Color.White, fontSize = 11.sp, modifier = Modifier.clickable(onClick = onDismiss))
    }
}
