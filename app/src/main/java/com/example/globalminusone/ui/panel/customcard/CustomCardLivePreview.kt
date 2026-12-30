package com.example.globalminusone.ui.panel.customcard

import android.content.Context
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

private fun Long.toRgbHexString(): String =
    String.format(Locale.ROOT, "#%06X", (this and 0xFFFFFFL).toInt())

internal fun previewCardColors(isDark: Boolean, accent: Color): CardColorPalette {
    val tokens = resolveOverlayChromeTokens(isDark = isDark)
    return CardColorPalette(
        textPrimary = Color(tokens.textPrimaryArgb),
        textSecondary = Color(tokens.textSecondaryArgb),
        titleColor = Color(tokens.textPrimaryArgb),
        textPlaceholder = Color(tokens.textMutedArgb),
        iconBackground = Color(tokens.surfaceControlArgb),
        trackColor = Color(tokens.surfaceTrackArgb),
        accent = accent
    )
}

internal fun previewWebTokens(isDark: Boolean, accent: Color): WebCardThemeTokens {
    val tokens = resolveOverlayChromeTokens(isDark = isDark)
    val ac = String.format(
        Locale.ROOT, "rgba(%d,%d,%d,1.000)",
        (accent.red * 255f).roundToInt().coerceIn(0, 255),
        (accent.green * 255f).roundToInt().coerceIn(0, 255),
        (accent.blue * 255f).roundToInt().coerceIn(0, 255)
    )
    return WebCardThemeTokens(
        bgHex = tokens.surfaceCardArgb.toRgbHexString(),
        surfaceHex = tokens.surfaceWellArgb.toRgbHexString(),
        fgHex = tokens.textPrimaryArgb.toRgbHexString(),
        fgMutedHex = tokens.textSecondaryArgb.toRgbHexString(),
        accentHex = ac,
        borderHex = tokens.surfaceTrackArgb.toRgbHexString(),
        radiusDp = 14,
        isDark = isDark
    )
}

internal fun stageLoadedCardForPreview(loaded: LoadedCustomCard): StagedCustomCardPackage {
    val manifest = loaded.record.effectiveManifest()
    if (manifest.runtime == CustomCardRuntime.DECLARATIVE) return StagedCustomCardPackage(manifest, emptyMap(), loaded.spec)
    val files = linkedMapOf<String, ByteArray>()
    loaded.cardDir?.takeIf { it.isDirectory }?.let { dir -> collectPreviewFiles(dir, dir, files) }
    return StagedCustomCardPackage(manifest, files, null)
}

private fun collectPreviewFiles(root: File, cur: File, out: MutableMap<String, ByteArray>) {
    var total = out.values.sumOf { it.size }
    cur.listFiles().orEmpty().forEach { child ->
        if (child.isDirectory) {
            collectPreviewFiles(root, child, out)
            total = out.values.sumOf { it.size }
        } else if (child.isFile) {
            val rel = child.relativeTo(root).path.replace('\\', '/')
            val lower = rel.lowercase(Locale.ROOT)
            val skip = lower in setOf("meta.json", "storage.json", "manifest.json") || lower.endsWith(".tmp")
            val len = child.length()
            if (!skip && len <= MAX_SINGLE_CARD_ASSET_BYTES && total + len <= CustomCardPackageStore.MAX_PACKAGE_BYTES) {
                readBoundedCardAssetBytes(child)?.let { bytes ->
                    total += bytes.size; out[rel] = bytes
                }
            }
        }
    }
}

private val PRE_IMPORT_SAFE_PERMISSIONS = setOf(CustomCardPermission.STORAGE.key, CustomCardPermission.SYSTEM_METRICS.key)

internal fun sanitizeStagedForUntrustedPreview(staged: StagedCustomCardPackage): StagedCustomCardPackage {
    val safePerms = staged.manifest.permissions.filter { it in PRE_IMPORT_SAFE_PERMISSIONS }
    return staged.copy(manifest = staged.manifest.copy(permissions = safePerms, allowedDomains = emptyList()))
}

@Composable
internal fun CustomCardLivePreviewBox(
    staged: StagedCustomCardPackage,
    colors: CardColorPalette,
    webTokens: WebCardThemeTokens,
    modifier: Modifier = Modifier,
    repository: MinusOneRepository? = null,
    untrustedPreview: Boolean = false
) {
    val context = LocalContext.current
    val effectiveStaged = remember(staged, untrustedPreview) {
        if (untrustedPreview) sanitizeStagedForUntrustedPreview(staged) else staged
    }
    val effectiveRepo = if (untrustedPreview) null else repository
    val manifest = effectiveStaged.manifest
    var reloadNonce by remember(manifest.id, effectiveStaged.files.size) { mutableIntStateOf(0) }
    var diagnostic by remember(manifest.id, effectiveStaged.files.size, reloadNonce) { mutableStateOf<String?>(null) }
    val previewTokens = com.example.globalminusone.ui.panel.currentPanelOverlayTokens(isDark = webTokens.isDark)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = previewTokens.surfaceWell,
            modifier = Modifier.fillMaxWidth().height(190.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                PreviewHeaderBar(manifest, colors) { reloadNonce++ }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (manifest.runtime == CustomCardRuntime.WEBVIEW) {
                        PreviewWebViewSurface(effectiveStaged, webTokens, effectiveRepo, reloadNonce) { diagnostic = it }
                    } else {
                        PreviewDeclarativeSurface(
                            effectiveStaged, colors, effectiveRepo, untrustedPreview, reloadNonce
                        ) { diagnostic = it }
                    }
                }
            }
        }
        PreviewDiagnosticStrip(context, manifest, diagnostic)
    }
}

@NonRestartableComposable
@Composable
private fun PreviewHeaderBar(manifest: CustomCardManifest, colors: CardColorPalette, onRefresh: () -> Unit) {
    val tag = if (manifest.runtime == CustomCardRuntime.WEBVIEW) "HTML/JS 实时预览" else "JSON 实时预览"
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "${manifest.name} · $tag",
            color = colors.textSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onRefresh, modifier = Modifier.size(22.dp)) {
            Icon(Icons.Rounded.Refresh, contentDescription = "刷新预览", tint = colors.textSecondary, modifier = Modifier.size(14.dp))
        }
    }
}

@Stable
private class PreviewWebHolder {
    var webView: WebView? = null
    var bridge: WebCardRuntimeBridge? = null
}

@Composable
private fun PreviewWebViewSurface(
    staged: StagedCustomCardPackage,
    webTokens: WebCardThemeTokens,
    repository: MinusOneRepository?,
    reloadNonce: Int,
    onDiagnostic: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestTheme by rememberUpdatedState(webTokens)
    val latestDiag by rememberUpdatedState(onDiagnostic)
    val memStorage = remember(staged.manifest.id, reloadNonce) { mutableMapOf<String, String>() }
    val holder = remember { PreviewWebHolder() }

    key(staged.manifest.id, staged.files.hashCode(), reloadNonce) {
        DisposableEffect(Unit) {
            onDispose {
                WebCustomCardViewFactory.teardownWebView(holder.webView, holder.bridge)
                holder.webView = null
                holder.bridge = null
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewCtx ->
                val cfg = WebCardMountConfig(
                    cardId = staged.manifest.id,
                    entry = staged.manifest.entry,
                    manifest = staged.manifest,
                    props = DeclarativeTemplateEvaluator.mergeProps(staged.manifest, ""),
                    repository = repository,
                    isPodView = true,
                    scope = scope,
                    themeProvider = { latestTheme },
                    inMemoryFiles = staged.files,
                    previewStorage = memStorage,
                    onDiagnostic = { latestDiag(it) }
                )
                val (wv, _) = WebCustomCardViewFactory.createWebView(viewCtx, cfg, webTokens.isDark)
                wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                val br = WebCardRuntimeBridge(context.applicationContext, wv, cfg)
                wv.addJavascriptInterface(br, "_gmoNative")
                WebCustomCardViewFactory.attachTouchHandler(wv, cfg.isPodView, br)
                holder.webView = wv
                holder.bridge = br
                wv.onResume()
                wv.loadUrl(CustomCardWebSecurity.cardBaseUrl(cfg.cardId, cfg.entry))
                wv
            }
        )
    }
}

@Composable
private fun PreviewDeclarativeSurface(
    staged: StagedCustomCardPackage,
    colors: CardColorPalette,
    repository: MinusOneRepository?,
    untrustedPreview: Boolean,
    reloadNonce: Int,
    onDiagnostic: (String?) -> Unit
) {
    val context = LocalContext.current
    val manifest = staged.manifest
    val spec = staged.declarativeSpec ?: run {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("缺少 spec 定义", color = colors.textSecondary, fontSize = 11.sp)
        }
        return
    }
    val memStorage = remember(manifest.id) { mutableStateMapOf<String, String>() }
    var hostMetrics by remember(manifest.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var remoteData by remember(manifest.id) { mutableStateOf<JsonElement?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val props = remember(manifest) { DeclarativeTemplateEvaluator.mergeProps(manifest, "") }
    val latestDiag by rememberUpdatedState(onDiagnostic)

    LaunchedEffect(manifest.id, untrustedPreview, reloadNonce, refreshTick) {
        val metrics = withContext(Dispatchers.IO) {
            CustomCardHostGateway.readHostMetrics(context, manifest) { repository?.currentForegroundPackage?.value.orEmpty() }
        }
        hostMetrics = metrics
        if (!untrustedPreview) {
            spec.dataSource?.let { src ->
                val ctx = DeclarativeEvalContext(props, memStorage.toMap(), metrics, remoteData)
                val url = DeclarativeTemplateEvaluator.renderText(src.url, ctx)
                CustomCardHostGateway.fetchHttpsJson(src, manifest, url)
                    .onSuccess { remoteData = it; latestDiag(null) }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        latestDiag("请求失败：${err.message ?: "未知错误"}")
                    }
            }
        }
    }

    val evalCtx = DeclarativeEvalContext(props, memStorage.toMap(), hostMetrics, remoteData)
    Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        DeclarativeNodeList(
            nodes = spec.body,
            ctx = evalCtx,
            colors = colors,
            isEditMode = false,
            onAction = { action, ctx ->
                handlePreviewDeclarativeAction(context, action, ctx, memStorage, { refreshTick++ }, onDiagnostic)
            },
            manifest = if (untrustedPreview) null else manifest
        )
    }
}

private fun handlePreviewDeclarativeAction(
    context: Context,
    action: DeclarativeAction,
    ctx: DeclarativeEvalContext,
    memStorage: MutableMap<String, String>,
    onRefresh: () -> Unit,
    onDiagnostic: (String?) -> Unit
) {
    val type = action.type.trim().lowercase(Locale.ROOT)
    when (type) {
        "refresh" -> onRefresh()
        "toast" -> Toast.makeText(
            context,
            DeclarativeTemplateEvaluator.renderText(action.message, ctx).ifBlank { "提示" },
            Toast.LENGTH_SHORT
        ).show()
        "copy" -> copyTextWithToast(context, "preview_copy", DeclarativeTemplateEvaluator.renderText(action.value, ctx), "已复制")
        "storage_set", "storage_inc", "storage_toggle", "storage_list_add", "storage_list_remove" ->
            handlePreviewStorageAction(type, action, ctx, memStorage)
        "expand_pod" -> Toast.makeText(context, "正式添加到面板后可展开浮舱", Toast.LENGTH_SHORT).show()
        else -> onDiagnostic("预览模式仅模拟常规交互（动作 $type 将在正式运行生效）")
    }
}

private fun handlePreviewStorageAction(
    type: String,
    action: DeclarativeAction,
    ctx: DeclarativeEvalContext,
    memStorage: MutableMap<String, String>
) {
    val key = action.key.trim()
    if (key.isEmpty()) return
    when (type) {
        "storage_set" -> memStorage[key] = DeclarativeTemplateEvaluator.renderText(action.value, ctx)
        "storage_inc" -> {
            val prev = memStorage[key]?.toDoubleOrNull() ?: 0.0
            val next = prev + action.delta
            memStorage[key] = if (next % 1.0 == 0.0) next.toLong().toString() else next.toString()
        }
        "storage_toggle" -> {
            val prev = memStorage[key].orEmpty().trim().lowercase(Locale.ROOT)
            val next = prev !in setOf("true", "1", "yes", "on")
            memStorage[key] = next.toString()
        }
        "storage_list_add", "storage_list_remove" -> updatePreviewStorageList(type, key, action, ctx, memStorage)
    }
}

private fun updatePreviewStorageList(
    type: String,
    key: String,
    action: DeclarativeAction,
    ctx: DeclarativeEvalContext,
    memStorage: MutableMap<String, String>
) {
    val valueText = DeclarativeTemplateEvaluator.renderText(action.value, ctx).trim()
    val arr = com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
        .parseJsonList(memStorage[key]).toMutableList()
    if (type == "storage_list_add") {
        if (valueText.isEmpty()) return
        arr.add(kotlinx.serialization.json.JsonPrimitive(valueText))
    } else {
        val matchPos = arr.indexOfFirst { (it as? kotlinx.serialization.json.JsonPrimitive)?.content == valueText }
        if (matchPos >= 0) {
            arr.removeAt(matchPos)
        } else {
            val idx = valueText.toIntOrNull()
            if (idx != null && idx in arr.indices) arr.removeAt(idx)
        }
    }
    memStorage[key] = kotlinx.serialization.json.Json.encodeToString(
        kotlinx.serialization.json.JsonArray.serializer(),
        kotlinx.serialization.json.JsonArray(arr)
    )
}

@NonRestartableComposable
@Composable
private fun PreviewDiagnosticStrip(context: Context, manifest: CustomCardManifest, diagnostic: String?) {
    val gmo = GmoTheme.colors
    if (diagnostic.isNullOrBlank()) {
        val okColor = Color(resolveGmoAccentTokens(GmoAccentPreset.SAGE, isDark = gmo.isDark).textArgb)
        Text("✓ 渲染正常 · 实时交互已就绪", color = okColor, fontSize = 11.sp)
        return
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = gmo.destructiveSoft,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(diagnostic, color = gmo.destructive, fontSize = 11.sp, modifier = Modifier.weight(1f))
            com.example.globalminusone.ui.shared.GmoTextButton(
                contentColor = gmo.accentText,
                onClick = {
                    val prompt = "卡片 ${manifest.name}(${manifest.id}) 异常：$diagnostic\n" +
                        "permissions=${manifest.permissions}, allowedDomains=${manifest.allowedDomains}\n请修复后输出完整代码。"
                    copyTextWithToast(context, "gmo_diag", prompt, "已复制报错给 AI 修复")
                }
            ) { Text("复制给 AI", fontSize = 11.sp) }
        }
    }
}
