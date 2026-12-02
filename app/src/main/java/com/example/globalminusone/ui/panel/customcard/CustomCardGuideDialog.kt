package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.panel.PanelAlertDialog

internal val AI_JSON_CARD_PROMPT = """
请帮我编写一个可导入 GlobalMinusOne（全局负一屏）的自定义卡片 `.gmocard.json`，严格遵守 schemaVersion = 1：
1. 顶层结构：{"manifest": {...}, "spec": {...}}
2. manifest 必填：id（仅小写字母/数字/._-，2..64位）、name、version、runtime="DECLARATIVE"、entry="card.json"、defaultW(4..32)、defaultH(4..48)、minRefreshSec、permissions（仅可从 system.metrics, clipboard.read, clipboard.write, stash.write, open.uri, network, storage 中选）、allowedDomains（若用 network 则必须填精确 HTTPS 域名数组，禁止 * 或 IP）、propsSchema。
3. spec 字段：refreshSec、可选 dataSource({"url":"https://...","method":"GET","headers":{},"timeoutSec":8})、body（组件节点数组）、可选 expandedBody（弹出大窗扩展节点）。
4. 支持节点 type：column / row / text / metric / progress / badge / button / divider / list；占位符 {{props.*}} / {{storage.*}} / {{host.*}} / {{data.*}} / {{item.*}}；button.action 支持 refresh / expand_pod / toast / copy / stash / open_uri / storage_set / storage_inc / clipboard_to_storage。
只输出纯 JSON，不要多余解释。
""".trimIndent()

internal val AI_HTML_CARD_PROMPT = """
请帮我编写一个单文件 HTML 自定义卡片（可保存为 `.html` 或直接粘贴导入 GlobalMinusOne）：
1. 在 <head> 中嵌入清单：
   <script type="application/gmo-manifest+json">
   {"schemaVersion":1,"id":"user.my.card","name":"卡片名","version":"1.0.0","runtime":"WEBVIEW","entry":"index.html","defaultW":32,"defaultH":16,"permissions":["storage","clipboard.write"],"allowedDomains":[]}
   </script>
   （permissions 仅可选 system.metrics, clipboard.read, clipboard.write, stash.write, open.uri, network, storage；若用 network 必须填 allowedDomains 精确 HTTPS 域名。）
2. 主题适配使用 CSS 变量：var(--gmo-bg), var(--gmo-surface), var(--gmo-fg), var(--gmo-fg-muted), var(--gmo-accent), var(--gmo-border), var(--gmo-radius)。
3. 宿主能力通过 async Promise API window.GMO 调用（严禁直接浏览器 fetch 外网）：
   GMO.getProps(), GMO.getTheme(), GMO.metrics(), GMO.storage.get(k?), GMO.storage.set(k,v), GMO.storage.remove(k), GMO.fetch(url), GMO.copy(text), GMO.readClipboard(), GMO.stash(text), GMO.openUri(url), GMO.toast(msg), GMO.expandPod()。
4. 监听 visibility：`window.addEventListener('gmo:visibilitychange', e => e.detail.visible)`。
只输出完整单文件 HTML，不要多余解释。
""".trimIndent()

@Composable
internal fun CustomCardPanelGuideDialog(
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义卡片开发与导入指南", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                CustomCardGuideContent(onInstallSamples = onInstallSamples)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

@Composable
internal fun CustomCardSettingsGuideDialog(
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("自定义卡片开发与导入指南", style = MaterialTheme.typography.titleMedium)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    CustomCardGuideContent(onInstallSamples = onInstallSamples)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCardGuideContent(
    onInstallSamples: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("一、快速开始（3 步导入）", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "1. 复制下方「JSON / HTML 提示词」发给 AI，或自己编写 `.gmocard.json` / `.html` / `.gmocard.zip`；\n" +
                "2. 在设置「工具 → 扩展功能 → 自定义卡片」选择「导入文件」或「粘贴代码」，确认权限审查弹窗；\n" +
                "3. 回到负一屏「添加组件 → 自定义卡片」点击刚导入的卡片即可加入面板。",
            fontSize = 12.sp
        )
        Text("二、两种卡片格式", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "• 声明式 JSON（.gmocard.json）：零 WebView 内存占用，适合电量/网速监控、打卡计数、API 探针；\n" +
                "• HTML/JS 网页（.html / .gmocard.zip）：完整 Canvas/表单/JS 交互，点击卡片右上角「展开」可打开浮舱并唤起系统键盘输入；\n" +
                "• 无清单纯 HTML：直接导入普通单文件 `.html` 也能自动生成零权限只读卡片（安全沙箱运行）。",
            fontSize = 12.sp
        )
        Text("三、HTML 清单与 window.GMO API", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "在 <head> 放入 <script type=\"application/gmo-manifest+json\"> 声明 id/name/permissions/allowedDomains。\n" +
                "配色 CSS 变量：--gmo-bg, --gmo-surface, --gmo-fg, --gmo-fg-muted, --gmo-accent, --gmo-border, --gmo-radius。\n" +
                "常用 JS 接口：GMO.getProps() / GMO.getTheme() / GMO.metrics() / GMO.storage.get/set() / " +
                "GMO.fetch(url) / GMO.copy(text) / GMO.stash(text) / GMO.openUri(url) / GMO.toast(msg) / GMO.expandPod()。",
            fontSize = 12.sp
        )
        Text("四、沙箱边界", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "卡片数据独立存于 custom_cards/<id>/，绝不污染 state_v5.json；默认禁止 shell/root 与非白名单网络；" +
                "Web 卡片运行于虚拟域 https://card.gmo.local/，外部请求须通过 GMO.fetch() 经 HTTPS 白名单代理。",
            fontSize = 12.sp
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalButton(onClick = {
                copyTextWithToast(context, "gmo_json_prompt", AI_JSON_CARD_PROMPT, "已复制 JSON 卡片 AI 提示词")
            }) { Text("复制 JSON 提示词", fontSize = 11.sp) }
            FilledTonalButton(onClick = {
                copyTextWithToast(context, "gmo_html_prompt", AI_HTML_CARD_PROMPT, "已复制 HTML 卡片 AI 提示词")
            }) { Text("复制 HTML 提示词", fontSize = 11.sp) }
            OutlinedButton(onClick = onInstallSamples) {
                Text("安装官方示例 (5张)", fontSize = 11.sp)
            }
        }
    }
}
