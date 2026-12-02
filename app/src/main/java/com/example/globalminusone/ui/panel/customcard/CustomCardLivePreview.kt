package com.example.globalminusone.ui.panel.customcard

import android.content.Context
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardHtmlParser
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.system.readPrimaryClipTextSafely
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

internal fun previewCardColors(isDark: Boolean, accent: Color): CardColorPalette = if (isDark) {
    CardColorPalette(
        Color(0xFFF3F6FA), Color(0xFFB3BCCB), Color(0xFFFFFFFF),
        Color(0xFF7B8596), Color(0xFF282E3A), Color(0xFF394150), accent
    )
} else {
    CardColorPalette(accent = accent)
}

internal fun previewWebTokens(isDark: Boolean, accent: Color): WebCardThemeTokens {
    val ac = String.format(
        Locale.ROOT, "rgba(%d,%d,%d,1.000)",
        (accent.red * 255).toInt(), (accent.green * 255).toInt(), (accent.blue * 255).toInt()
    )
    return if (isDark) WebCardThemeTokens("#1E222B", "#282E3A", "#F3F6FA", "#B3BCCB", ac, "#394150", 14, true)
    else WebCardThemeTokens("#FFFFFF", "#F2F3F5", "#1F2329", "#4E5969", ac, "#E5E6EB", 14, false)
}

internal fun stageLoadedCardForPreview(loaded: LoadedCustomCard): StagedCustomCardPackage {
    val manifest = loaded.record.manifest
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
            if (!skip && total + child.length() <= CustomCardPackageStore.MAX_PACKAGE_BYTES) {
                runCatching { child.readBytes() }.getOrNull()?.let { bytes ->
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
    val previewBg = if (webTokens.isDark) Color(0xFF1A1E26) else Color(0xFFF9FAFC)
    val borderCol = if (webTokens.isDark) Color(0xFF394150) else Color(0xFFDDE2EA)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp), color = previewBg, border = BorderStroke(1.dp, borderCol),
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
                    .onFailure { latestDiag("请求失败：${it.message ?: "未知错误"}") }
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
            }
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
        "storage_set" -> if (action.key.isNotBlank()) memStorage[action.key] = DeclarativeTemplateEvaluator.renderText(action.value, ctx)
        "storage_inc" -> if (action.key.isNotBlank()) {
            val prev = memStorage[action.key]?.toDoubleOrNull() ?: 0.0
            memStorage[action.key] = (prev + action.delta).let { v -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString() }
        }
        "expand_pod" -> Toast.makeText(context, "正式添加到面板后可展开浮舱", Toast.LENGTH_SHORT).show()
        else -> onDiagnostic("预览模式仅模拟常规交互（动作 $type 将在正式运行生效）")
    }
}

@Composable
private fun PreviewDiagnosticStrip(context: Context, manifest: CustomCardManifest, diagnostic: String?) {
    if (diagnostic.isNullOrBlank()) {
        Text("✓ 渲染正常 · 实时交互已就绪", color = Color(0xFF16A34A), fontSize = 11.sp)
        return
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0x18DC2626),
        border = BorderStroke(0.8.dp, Color(0x55DC2626)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(diagnostic, color = Color(0xFFDC2626), fontSize = 11.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val prompt = "卡片 ${manifest.name}(${manifest.id}) 异常：$diagnostic\n" +
                    "permissions=${manifest.permissions}, allowedDomains=${manifest.allowedDomains}\n请修复后输出完整代码。"
                copyTextWithToast(context, "gmo_diag", prompt, "已复制报错给 AI 修复")
            }) { Text("复制给 AI", fontSize = 11.sp) }
        }
    }
}

@Composable
internal fun CustomCardInspectAndPreviewPanel(
    store: CustomCardPackageStore,
    colors: CardColorPalette,
    webTokens: WebCardThemeTokens,
    confirmLabel: String,
    onCancel: () -> Unit,
    onConfirm: (StagedCustomCardPackage) -> Unit,
    modifier: Modifier = Modifier,
    initialStaged: StagedCustomCardPackage? = null
) {
    val context = LocalContext.current
    var rawCode by remember { mutableStateOf("") }
    var staged by remember(initialStaged) { mutableStateOf(initialStaged) }
    var inspectError by remember { mutableStateOf<String?>(null) }

    if (initialStaged == null) {
        LaunchedEffect(rawCode) {
            val trimmed = rawCode.trim()
            if (trimmed.isEmpty()) { staged = null; inspectError = null; return@LaunchedEffect }
            delay(320)
            val result = withContext(Dispatchers.IO) {
                val hint = if (CustomCardHtmlParser.looksLikeHtml(trimmed.toByteArray(Charsets.UTF_8), "pasted")) {
                    "pasted_card.html"
                } else {
                    "pasted_card.gmocard.json"
                }
                store.inspectPackage(trimmed.toByteArray(Charsets.UTF_8), hint)
            }
            result.onSuccess { staged = it; inspectError = null }
                .onFailure { staged = null; inspectError = it.message ?: "格式校验未通过" }
        }
    }

    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (initialStaged == null) {
            PasteCodeEditorSection(
                rawCode = rawCode,
                onCodeChange = { rawCode = it; staged = null; inspectError = null },
                onClear = { rawCode = ""; staged = null; inspectError = null }
            )
        }
        inspectError?.let { err -> InspectErrorBanner(err = err, rawCode = rawCode) }
        staged?.let { pkg ->
            CustomCardLivePreviewBox(
                staged = pkg,
                colors = colors,
                webTokens = webTokens,
                repository = null,
                untrustedPreview = true
            )
            PreviewPermissionSummary(pkg.manifest, colors)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("取消") }
            Spacer(modifier = Modifier.width(8.dp))
            Button(enabled = staged != null, onClick = { staged?.let(onConfirm) }) { Text(confirmLabel) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasteCodeEditorSection(
    rawCode: String,
    onCodeChange: (String) -> Unit,
    onClear: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = rawCode,
            onValueChange = onCodeChange,
            label = { Text("粘贴 AI 生成的 HTML 或 JSON 代码（自动实时预览）") },
            placeholder = { Text("<!doctype html>... 或 {\"manifest\":..., \"spec\":...}") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 160.dp),
            maxLines = 8
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = {
                val clip = readPrimaryClipTextSafely(context)
                if (clip.isBlank()) Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show() else onCodeChange(clip)
            }) { Text("粘贴剪贴板", fontSize = 12.sp) }
            if (rawCode.isNotEmpty()) TextButton(onClick = onClear) { Text("清空", fontSize = 12.sp) }
        }
    }
}

@Composable
private fun InspectErrorBanner(err: String, rawCode: String) {
    val context = LocalContext.current
    Surface(shape = RoundedCornerShape(8.dp), color = Color(0x18DC2626), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("校验未通过：$err", color = Color(0xFFDC2626), fontSize = 11.sp)
            TextButton(onClick = {
                val fixPrompt = "以下代码未通过 GlobalMinusOne 检查：$err\n请修复：\n$rawCode"
                copyTextWithToast(context, "gmo_fix", fixPrompt, "已复制错误与源码给 AI")
            }) { Text("复制错误给 AI 修复", fontSize = 11.sp) }
        }
    }
}

@Composable
private fun PreviewPermissionSummary(manifest: CustomCardManifest, colors: CardColorPalette) {
    val perms = manifest.parsedPermissions()
    val domains = manifest.normalizedDomains()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = if (perms.isEmpty()) "权限：无特殊宿主权限（纯本地渲染）"
            else "申请权限：" + perms.joinToString("、") { if (it.sensitive) "${it.label}(敏感)" else it.label },
            color = if (perms.any { it.sensitive }) Color(0xFFDC2626) else colors.textSecondary,
            fontSize = 11.sp
        )
        if (domains.isNotEmpty() || CustomCardPermission.NETWORK in perms) {
            Text("HTTPS 白名单：${domains.joinToString(", ").ifBlank { "无" }}", color = colors.textSecondary, fontSize = 11.sp)
        }
    }
}
