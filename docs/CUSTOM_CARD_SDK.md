# 全局负一屏自定义卡片 SDK (v2.22.0 / schemaVersion 1)

全局负一屏自定义卡片支持两种运行形态：

1. **声明式卡片 (`runtime: "DECLARATIVE"`)**：单文件 `.gmocard.json` 或卡片包 `manifest.json + spec.json`，原生 Jetpack Compose 渲染、零 WebView 内存占用。
2. **HTML/JS 增强卡片 (`runtime: "WEBVIEW"`)**：`manifest.json + index.html`（或单文件内联 `<script type="application/gmo-manifest+json">`），沙箱 WebView 隔离运行并通过 `window.GMO` 调用宿主能力。

---

## 一、权限清单 (`manifest.permissions`)

| 权限键 | 能力说明 |
| --- | --- |
| `storage` | 卡片私有持久键值存储 (`storage.*` / `GMO.storage`) |
| `clipboard.read` | 读取当前剪贴板文本与历史记录 (`host.clipboard` / `host.clipboardHistory`) |
| `clipboard.write` | 写入系统剪贴板 |
| `stash.read` / `stash.write` | 读写负一屏临时中转站条目 (`host.stash`) |
| `notes.read` / `notes.write` | 读写便签与待办列表 (`host.note` / `host.todos`) |
| `system.metrics` | 读取电量、温度、内存、存储、网络与当前应用 (`host.*`) |
| `apps.read` / `apps.launch` | 查询并启动已安装应用 |
| `usage.read` | 读取今日屏幕使用统计 (`host.usageTopApps` / `host.usageTotalMinutes`) |
| `media.control` | 读取音乐播放状态 (`host.mediaAvailable` / `host.mediaTitle` / `host.mediaArtist` / `host.mediaPackage` / `host.mediaPlaying` / `host.mediaPositionMs` / `host.mediaDurationMs`) 并发送播放/暂停/切歌指令 |
| `system.control` | 执行系统导航手势（`trigger_gesture`：返回、桌面、最近任务、通知栏、快捷设置；敏感权限） |
| `network` | 仅允许在 `allowedDomains` 白名单域名发起 HTTPS 请求 |
| `open.uri` | 打开 `http://` 或 `https://` 外部链接 |

---

## 二、声明式表达式与模板语法 (`{{ ... }}` / `visibleIf` / `toneIf` / `filterIf`)

所有 `{{ ... }}` 占位符以及 `visibleIf`、`toneIf[].if`、`filterIf`、`progress`、`action.when` 均运行在纯 Kotlin 有界表达式引擎中（深度上限 16、步数上限 256，支持括号与嵌套）：

- **字面量与变量**：数值（整数/小数）、字符串（`'...'` / `"..."`）、布尔（`true`/`false`）、`null`、`props.*`、`storage.*`、`host.*`、`data.*`、`item.*`、`input`、`index`（0-based）、`index1`（1-based）。
- **算术与拼接**：`+`、`-`、`*`、`/`、`%`（`+` 在任一侧为非数值字符串时自动按文本拼接）。
- **数值/文本比较**：`==`、`!=`、`>`、`>=`、`<`、`<=`（双方均可解析为数字时优先按数值大小比较，如 `10 > 2` 为 `true`）。
- **逻辑与三元**：`&&`、`||`、`!`、`cond ? a : b`。
- **内置函数**：
  - 数值：`round(x, digits?)`、`floor(x)`、`ceil(x)`、`abs(x)`、`min(a, b)`、`max(a, b)`、`clamp(x, lo, hi)`、`num(x)`、`fixed(x, digits?)`、`percent(part, total)`
  - 文本：`str(x)`、`len(x)`、`upper(s)`、`lower(s)`、`trim(s)`、`contains(s, sub)`、`replace(s, old, new)`
  - 格式化与时间：`fmttime(sec)`、`fmtbytes(bytes)`、`nowms()`、`elapsedsec(startMs)`、`daysuntil(targetMsOrIso)`、`countdownsec(targetMsOrIso)`

示例：
- `"{{num(host.batteryPct) <= 20 ? '低电量告警' : '电量正常'}}"`
- `"visibleIf": "num(storage.count || 0) >= 5 && host.network == 'WIFI'"`

---

## 三、声明式节点类型 (`spec.body` / `spec.expandedBody`)

### 1. 基础展示节点
- `text`：文本。支持 `fontSize`、`fontWeight`（`bold`/`medium`/`normal`）、`textAlign`（`start`/`center`/`end`）、`maxLines`、`tone`、`textColor`、`toneIf`。
- `metric`：指标标题 (`label`) + 主数值 (`value`) + 单位 (`unit`)。
- `badge` / `divider` / `spacer`（`height` / `width`）。
- `progress`：线性进度条，`progress` 支持 `0..1` 或 `0..100`（支持表达式）。
- `ring_progress`：环形仪表盘进度条，`progress` + `label` 居中显示，`height` 控制直径。
- `icon`：内置矢量图标（`icon` 可选 `battery`/`wifi`/`clipboard`/`note`/`todo`/`media`/`timer`/`star`/`bolt`/`heart`/`check`/`settings`/`ai`/`search`/`sync`/`refresh`/`copy`/`launch`/`folder`/`chart`）。
- `image`：支持安全 `https://`（需 `network` 权限与 `allowedDomains` 白名单）、卡片包相对路径或 `data:image/*`，`scale` 支持 `cover`/`fit`/`fill`。
- `countdown`：倒计时展示，`targetMs` 支持毫秒时间戳或 `yyyy-MM-dd`，超期后归零并显示 `已结束` 状态。
- `timer`：正计时秒表，`key` / `value` / `targetMs` 为起始时间戳（毫秒），每秒自动正计时刷新 `MM:SS` / `HH:MM:SS`。
- `sparkline` / `bar_chart`：原生 Canvas 迷你折线图与柱状图，`values` 支持 JSON 数组或逗号分隔数值字符串，可选 `height` 与 `tone`。

### 2. 交互输入与容器节点
- `button`：按钮，支持 `label`、`tone`、`confirm` 及 `action` / `actions`。
- `toggle`（兼容别名 `switch`）：开关 (`label`, `key` / `checked`)，切换时写入 `storage[key]` 或触发 `action`。
- `checkbox`：复选框 (`label`, `key` / `checked`)，点击切换布尔状态或触发 `action`。
- `slider`：滑块 (`label`, `key`, `min`, `max`, `step`, `value`)。
- `input` / `textarea`：单行或多行文本输入 (`key`, `placeholder`, `value`)。
- `tabs` / `chips`：原生分段标签与选项胶囊组（`options: [{"label": "...", "value": "..."}]`，点击写入 `storage[key]` 或触发动作）。
- `collapsible`：可折叠容器（`label`、`expanded`、`children`），内置展开/收起状态。
- `row` / `column` / `grid` / `card` / `box`：容器节点（上限总节点 80、嵌套深度 6 层）。支持 `spacing`、`padding`、`paddingH`、`paddingV`、`weight`、`width`、`height`、`maxHeight`、`cornerRadius`、`bgColor`、`textColor`、`borderColor`、`borderWidth`、`align`、`justify`，并可绑定 `action`/`actions` 整块点击。
- `list`：数据列表（最多 50 条），绑定 `items`（如 `data.items`、`host.todos`、`host.clipboardHistory`、`host.stash`、`host.usageTopApps`、`storage.myList`），支持 `filterIf`、`sortBy`、`sortDesc`、`emptyText`、`maxHeight` 与 `itemTemplate`（内部可用 `{{item.*}}`、`{{index}}`、`{{index1}}`）。

### 3. 生命周期与动态样式 (`onMount` / `onPanelOpen` / `toneIf`)
- 声明式 `spec` 支持可选 `onMount` 与 `onPanelOpen` 动作数组（上限 16 步）：卡片首次有效加载执行 `onMount`，面板每次切为显示状态执行 `onPanelOpen`。
- 任意节点可配置 `toneIf` 数组，按顺序命中首条条件为真的规则后覆盖 `tone` / `textColor` / `bgColor`：
```json
"toneIf": [
  { "if": "num(host.batteryPct) <= 20", "tone": "danger" },
  { "if": "num(host.batteryTempC) >= 40", "tone": "warn", "bgColor": "#33FF9800" }
]
```

---

## 四、声明式动作系统 (`action` / `actions`)

除单个 `action` 外，任何可交互节点都支持 `actions: [...]` 顺序动作链；任意动作均可带 `when` 条件表达式与 `confirm` 二次确认弹窗：

- 存储操作：`storage_set`、`storage_inc`、`storage_toggle`、`storage_remove`、`storage_clear`、`storage_list_add` / `storage_push`、`storage_list_remove` / `storage_remove_at`、`storage_list_update`、`clipboard_to_storage`
- 宿主交互：`copy`、`stash`、`toast`、`haptic`、`expand_pod`、`refresh`、`open_uri`、`open_panel_page`、`open_ai`、`open_app` / `launch_app`、`trigger_gesture`
- 便签与待办：`notes_set`、`todo_add`、`todo_toggle`、`todo_delete`
- 媒体控制：`media_control`（`play_pause` / `next` / `previous`）
- 交互网络请求：`http_request`（支持 `url`、`method`、`headers`、`body`、`saveToKey`、`responseMap` 将响应 JSON 路径批量映射写入 `storage`、自定义 `failMessage`，受 `allowedDomains` 白名单保护）

---

## 五、WebView 卡片 `window.GMO` JS 桥接 API

所有方法均返回 `Promise`（除 `onThemeChange` 注册主题监听器外）：

- `GMO.capabilities()` / `GMO.getProps()` / `GMO.getTheme()` / `GMO.metrics()`
- `GMO.storage.get(key?)` / `GMO.storage.set(key, value)` / `GMO.storage.remove(key)` / `GMO.storage.clear()`
- `GMO.copy(text)` / `GMO.readClipboard()` / `GMO.clipboardHistory(limit?)`
- `GMO.stash(text)` / `GMO.stashList(limit?)`
- `GMO.notes.get()` / `GMO.notes.set(text)`
- `GMO.todos.list()` / `GMO.todos.add(text)` / `GMO.todos.toggle(id)` / `GMO.todos.delete(id)`
- `GMO.apps.list(query?, limit?)` / `GMO.apps.launch(packageName)` / `GMO.usage.today(limit?)`
- `GMO.media.status()` / `GMO.media.track()` / `GMO.media.command(cmd)`
- `GMO.fetch(url, { method, headers, body, timeoutSec })` / `GMO.fetchJson(url, opts)`
- `GMO.panel.openAi(prompt?)` / `GMO.panel.openPage(target)` / `GMO.openUri(url)` / `GMO.toast(msg)` / `GMO.haptic()` / `GMO.expandPod()`
- `GMO.onThemeChange(fn)`
