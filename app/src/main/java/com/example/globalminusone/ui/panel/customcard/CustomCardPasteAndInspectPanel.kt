package com.example.globalminusone.ui.panel.customcard

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.customcard.CustomCardHtmlParser
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.system.readPrimaryClipTextSafely
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
private fun BindPasteInspectEffect(
    store: CustomCardPackageStore,
    rawCode: String,
    initialStaged: StagedCustomCardPackage?,
    initialError: String?,
    onResult: (StagedCustomCardPackage?, String?) -> Unit
) {
    val latestResult by rememberUpdatedState(onResult)
    if (initialStaged != null) return
    LaunchedEffect(rawCode, initialError) {
        val trimmed = rawCode.trim()
        if (trimmed.isEmpty()) {
            if (initialError == null) latestResult(null, null)
            return@LaunchedEffect
        }
        delay(320)
        val result = withContext(Dispatchers.IO) {
            val hint = if (CustomCardHtmlParser.looksLikeHtml(trimmed.toByteArray(Charsets.UTF_8), "pasted")) {
                "pasted_card.html"
            } else {
                "pasted_card.gmocard.json"
            }
            store.inspectPackage(trimmed.toByteArray(Charsets.UTF_8), hint)
        }
        result.onSuccess { latestResult(it, null) }
            .onFailure { latestResult(null, it.message ?: "格式校验未通过") }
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
    initialStaged: StagedCustomCardPackage? = null,
    initialRawCode: String = "",
    initialError: String? = null,
    initialFileName: String = ""
) {
    var rawCode by remember(initialStaged, initialRawCode, initialError) { mutableStateOf(initialRawCode) }
    var staged by remember(initialStaged, initialRawCode, initialError) { mutableStateOf(initialStaged) }
    var inspectError by remember(initialStaged, initialRawCode, initialError) { mutableStateOf(initialError) }

    BindPasteInspectEffect(store, rawCode, initialStaged, initialError) { nextStaged, nextErr ->
        staged = nextStaged
        inspectError = nextErr
    }

    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (initialFileName.isNotBlank()) {
            Text(
                text = "已选文件：$initialFileName",
                color = colors.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (initialStaged == null && (initialError == null || initialRawCode.isNotBlank())) {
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
@NonRestartableComposable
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

@NonRestartableComposable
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

@NonRestartableComposable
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
