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
请为 Android 负一屏应用 GlobalMinusOne 编写一个可直接导入的单文件 `.gmocard.json`，严格按下面精确契约生成：
【最小完整骨架】
{
  "manifest": {
    "schemaVersion": 1,
    "id": "user.my.card",
    "name": "卡片名称",
    "version": "1.0.0",
    "runtime": "DECLARATIVE",
    "entry": "card.json",
    "defaultW": 32,
    "defaultH": 12,
    "minRefreshSec": 0,
    "permissions": ["system.metrics"],
    "allowedDomains": [],
    "propsSchema": [{"key": "title", "label": "标题", "defaultValue": "默认", "placeholder": "提示", "secret": false}]
  },
  "spec": {
    "refreshSec": 60,
    "hideHeader": false,
    "dataSource": null,
    "body": [
      {"type": "row", "children": [
        {"type": "metric", "label": "电量", "value": "{{host.battery}}%", "tone": "accent"},
        {"type": "badge", "text": "{{host.charging}}"}
      ]},
      {"type": "progress", "label": "内存 {{host.ramPercent}}%", "progress": "{{host.ramPercent}}"},
      {"type": "button", "label": "刷新", "action": {"type": "refresh"}}
    ],
    "expandedBody": []
  }
}
【精确字段契约（严禁自创未列出字段或节点）】
1. permissions 可选集合（不声明则禁止调用）：
   "system.metrics", "storage", "clipboard.read", "clipboard.write", "stash.write", "stash.read",
   "notes.read", "notes.write", "apps.read", "apps.launch", "usage.read", "media.control", "open.uri", "network"。
   若使用网络请求，需设置 dataSource={"url":"https://example.com/api","method":"GET","headers":{},"body":"","timeoutSec":8} 并同时将 "network" 加入 permissions、把精确 HTTPS 域名放进 allowedDomains（禁止通配符 * 或私有 IP）。
2. dataSource.method 仅支持 "GET" 或 "POST"；占位符与列表路径支持：
   - {{props.<key>}}、{{storage.<key>}}、{{input}} / {{value}}（控件当前值）、{{data.<path.0>}}、{{item.<field>}}
   - {{host.*}}（基础含 time/timeSec/date/fullDate/weekday/timestampMs；声明 system.metrics 含 battery/charging/isCharging/batteryTemp/batteryVoltageMv/batteryCurrentMa/batteryPowerW/ramPercent/ramUsedGb/ramTotalGb/romPercent/romUsedGb/romTotalGb/rxSpeed/txSpeed/rxBytesPerSec/txBytesPerSec/activeApp/activeAppName/mediaVolume/ringVolume/ringerMode/brightness/isMusicActive/networkType/uptimeMinutes/uptimeText/notificationsToday/unlocksToday/deviceModel；声明 notes.read 额外含 note/todosCount/todosDoneCount；声明 usage.read 额外含 usageTotalMinutes/usageGranted）。
   - list.items 支持 "data.<path>"、"storage.<key>"（JSON 数组字符串）、"host.todos"（{id,content,done}）、"host.stash"（{id,kind,title,text}）、"host.clipboardHistory"（{id,text,pinned}）、"host.usageTopApps"（{packageName,label,minutes}）。
3. spec.hideHeader=true 可隐藏默认小顶栏；body / expandedBody 节点支持 16 种原生 Compose type（所有节点支持 visibleIf 条件表达式，如 "{{host.isCharging}}"、"{{storage.done}} != true"、"!{{host.note}}"）：
   - column / row / grid（grid 支持 columns 1..6，children）
   - text（text, tone, maxLines）
   - metric（label, value, unit, tone）
   - badge（text, tone）
   - icon（icon: note/check/todo/bolt/wifi/play/volume/mute/brightness/copy/paste/share/refresh/search/add/delete/settings/apps/clock/battery/folder/link/home/code/memory/storage, tone）
   - progress（label, progress 支持 0..1 或 0..100, tone）
   - divider
   - button（label, tone, action）
   - input / textarea（key, label, value, placeholder, maxLines, action；自动绑定 {{input}} 并调起键盘）
   - toggle / checkbox（key, label, checked, action）
   - slider（key, label, value, unit, min, max, step, action）
   - list（items, maxItems 1..20, itemTemplate 节点）
   tone 可选：default / accent / muted / warn / danger / ok。
4. action.type 支持：
   refresh | expand_pod | toast(message) | copy(value) | stash(value) | open_uri(url) |
   storage_set(key,value) | storage_inc(key,delta) | storage_toggle(key) | storage_list_add(key,value) | storage_list_remove(key,value) |
   clipboard_to_storage(key) | notes_set(value) | todo_add(value) | todo_toggle(value) | launch_app(value) | media_control(value)。
只输出纯 JSON，不要任何 Markdown 说明。
""".trimIndent()

internal val AI_HTML_CARD_PROMPT = """
请为 Android 负一屏应用 GlobalMinusOne 编写一个可直接导入的单文件 `.html` 交互卡片，严格遵守以下唯一可信契约：
【最小完整骨架】
<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>卡片名</title>
<script type="application/gmo-manifest+json">
{
  "schemaVersion": 1,
  "id": "user.my.htmlcard",
  "name": "卡片名",
  "version": "1.0.0",
  "runtime": "WEBVIEW",
  "entry": "index.html",
  "defaultW": 32,
  "defaultH": 16,
  "permissions": ["system.metrics", "storage"],
  "allowedDomains": []
}
</script>
<style>
  *{box-sizing:border-box}
  body{padding:10px;color:var(--gmo-fg);font-size:12px}
  button{background:var(--gmo-accent);color:#fff;border:0;border-radius:8px;padding:6px 10px}
</style>
</head>
<body>
  <div id="out">加载中...</div>
  <script>
    async function init(){
      const m = await GMO.metrics();
      document.getElementById('out').textContent = m.battery + '% · ' + m.activeAppName;
    }
    init().catch(e => { document.getElementById('out').textContent = '异常: ' + e.message; });
    window.addEventListener('gmo:visibilitychange', e => { if(e.detail.visible) init(); });
  </script>
</body>
</html>
【重要禁令（防止空壳与报错）】
- 严禁调用原生 fetch() / XMLHttpRequest 请求外部网址（CSP 已被拦截），联网必须用 `await GMO.fetch(url, opts)` 或 `await GMO.fetchJson(url, opts)`！
- GMO.fetch(url, {method:'GET'|'POST', headers:{}, body:'', timeoutSec:8}) 返回 `{ok, status, text, body, json()}`（注意 `res.text` 是字符串，`await res.json()` 解析 JSON）。
- 若用 GMO.fetch 必须声明 `"network"` 权限并把精确 HTTPS 域名放进 `allowedDomains`。
- 所有敏感/宿主权限按需写入 permissions，仅限：
  "system.metrics", "storage", "clipboard.read", "clipboard.write", "stash.write", "stash.read",
  "notes.read", "notes.write", "apps.read", "apps.launch", "usage.read", "media.control", "open.uri", "network"。
【window.GMO 完整异步 API（全部返回 Promise，严禁编造其他未列出 API）】
- GMO.capabilities() -> {permissions: string[], allowedDomains: string[]}
- GMO.getProps() -> Record<string, string>
- GMO.getTheme() -> {bg, surface, fg, fgMuted, accent, border, radiusDp, isDark}
- GMO.metrics() -> 包含 time, timeSec, date, fullDate, weekday, timestampMs, deviceModel；声明 system.metrics 后额外包含：
  battery, charging, isCharging, batteryTemp, batteryVoltageMv, batteryCurrentMa, batteryPowerW,
  ramPercent, ramUsedGb, ramTotalGb, romPercent, romUsedGb, romTotalGb, rxSpeed, txSpeed, rxBytesPerSec, txBytesPerSec,
  activeApp, activeAppName, mediaVolume, ringVolume, ringerMode, brightness, isMusicActive, networkType,
  uptimeMinutes, uptimeText, notificationsToday, unlocksToday。
- GMO.storage.get(key?) / set(key, val) / remove(key)（需 storage，持久化 256KB）
- GMO.copy(text)（需 clipboard.write） | GMO.readClipboard() -> string（需 clipboard.read）
- GMO.clipboardHistory(limit=20) -> [{id,text,pinned,timestamp}]（需 clipboard.read）
- GMO.stash(text)（需 stash.write） | GMO.stashList(limit=20) -> [{id,kind,title,text,pinned,createdAtMs}]（需 stash.read）
- GMO.notes.get() / notes.set(text)（需 notes.read / notes.write）
- GMO.todos.list() -> [{id,content,done,createdAt}] / todos.add(text) / todos.toggle(id)
- GMO.apps.list(query?, limit=60) -> [{packageName,label}] / apps.launch(packageName)（需 apps.read / apps.launch）
- GMO.usage.today(limit=10) -> {granted, totalMinutes, topApps:[{packageName,label,minutes}]}（需 usage.read）
- GMO.media.status() -> {isPlaying,volumePercent,ringerMode} / media.command('play_pause'|'next'|'prev'|'volume_up'|'volume_down')
- GMO.openUri(httpsUrl)（需 open.uri） | GMO.toast(msg) | GMO.expandPod()（展开为独立大浮舱；卡片内 `<input>`/`<textarea>` 已支持直接聚焦弹键盘输入）
- 主题 CSS 变量：--gmo-bg, --gmo-surface, --gmo-fg, --gmo-fg-muted, --gmo-accent, --gmo-border, --gmo-radius。
【界面要求】所有异步调用必须加 try/catch 并在界面展示错误信息；只输出完整单文件 HTML，不要多余解释。
""".trimIndent()

@Composable
internal fun CustomCardPanelGuideDialog(
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false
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
                CustomCardGuideContent(onInstallSamples = onInstallSamples, busy = busy)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

@Composable
internal fun CustomCardSettingsGuideDialog(
    onInstallSamples: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false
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
                    CustomCardGuideContent(onInstallSamples = onInstallSamples, busy = busy)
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
    modifier: Modifier = Modifier,
    busy: Boolean = false
) {
    val context = LocalContext.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("一、快速开始（所见即所得）", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "1. 复制下方新版防幻觉提示词发给 AI（已完整列出 14 项权限与全部 GMO 接口）；\n" +
                "2. 在负一屏「添加组件 → 自定义卡片 → 粘贴并预览」直接粘贴（支持 Markdown 代码块），立即查看实时效果与报错诊断；\n" +
                "3. 确认无误后点击「导入并添加到面板」，一步完成导入与上屏。",
            fontSize = 12.sp
        )
        Text("二、常用宿主能力一览", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "• 硬件与系统：电量/温度/电压/电流/功率、内存、存储、实时网速、当前应用名、亮度、音量、今日解锁与通知计数；\n" +
                "• 个人数据与交互：剪贴板历史、临时中转站列表、随手便签与待办事项、已安装应用启动、今日使用时长、媒体播控；\n" +
                "• 受控联网：GMO.fetch / fetchJson（GET & POST，支持 res.json()），自动兼容 Fake-IP 代理。",
            fontSize = 12.sp
        )
        Text("三、安全沙箱边界", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "卡片数据独立存于 custom_cards/<id>/；默认禁止 shell/root；Web 卡片运行于虚拟域 https://card.gmo.local/，" +
                "外部请求统一走 GMO.fetch() 并由卡片下方诊断条实时汇报 JS/权限/网络异常。",
            fontSize = 12.sp
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalButton(onClick = {
                copyTextWithToast(context, "gmo_html_prompt", AI_HTML_CARD_PROMPT, "已复制 HTML 卡片 AI 提示词")
            }) { Text("复制 HTML 提示词", fontSize = 11.sp) }
            FilledTonalButton(onClick = {
                copyTextWithToast(context, "gmo_json_prompt", AI_JSON_CARD_PROMPT, "已复制 JSON 卡片 AI 提示词")
            }) { Text("复制 JSON 提示词", fontSize = 11.sp) }
            OutlinedButton(enabled = !busy, onClick = onInstallSamples) {
                Text("安装官方示例 (5张)", fontSize = 11.sp)
            }
        }
    }
}
