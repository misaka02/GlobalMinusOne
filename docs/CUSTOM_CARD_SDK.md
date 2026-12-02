# GlobalMinusOne 自定义卡片开发规范（SDK V3）

- **适用版本**：`v2.16.0+`（`schemaVersion = 1`，支持 **声明式 JSON** 与 **沙箱 HTML/JS 网页** 两种运行时）
- **导入与实时预览入口**：
  - 负一屏浮窗内：**「编辑 / + 添加组件 → 自定义卡片」** 点击 **「粘贴并预览」** 即可直接粘贴、实时预览渲染效果、查看诊断报错，并一键 **「导入并添加到面板」**；已安装列表每张卡片也支持点击 **「预览」** 展开实时预览；
  - 主应用设置内：**「工具 → 扩展功能 → 自定义卡片」** 支持 **文件导入** 与 **粘贴并预览**，自动剥离 AI 回复常见的 Markdown 代码块并容错规范化。

---

## 一、分发包格式与容错规范化

1. **单文件 JSON（`*.gmocard.json`）**：包含 `manifest` 与 `spec`（若缺少外层 `spec` 但含 `body` 时会自动兼容包装）。
2. **单文件 HTML（`*.html` / `*.htm`）**：
   - 在 `<head>` 内通过 `<script type="application/gmo-manifest+json">...</script>`（或 `<script id="gmo-manifest">` / `<!-- gmo-manifest {...} -->`）声明清单；
   - 无清单纯 `.html` 自动提取 `<title>` 生成零权限本地网页卡片。
3. **ZIP 压缩包（`*.gmocard.zip` / `*.gmocard`）**：根目录包含 `manifest.json`、入口文件及本地资产（单包上限 `5 MB`，解压上限 `16 MB`）。
4. **AI 输出兼容**：自动剥离 ` ```html ` / ` ```json ` 代码围栏及前后说明文字；支持 `runtime` 别名、自动从 `allowedDomains` 去除 `https://` 前缀并补全 `network` 权限、支持 `propsSchema` 对象/数组简写。仍严格拦截 `shell`/`root` 等越权声明与保留路径。

---

## 二、权限白名单（14 项最小权限）

| 权限 Key | 能力说明 |
| :--- | :--- |
| `system.metrics` | 电量/充电/温度/电压/电流/功率、内存、存储、网速、前台应用名、音量、亮度、媒体状态、网络类型、运行时间、今日通知/解锁计数 |
| `storage` | 读写卡片专属 `storage.json`（上限 `256 KB`，重装保留） |
| `clipboard.write` | 复制文本到系统剪贴板 |
| `clipboard.read` | 读取当前剪贴板文本与历史记录 (`clipboardHistory`) |
| `stash.write` | 将文本存入负一屏临时中转站 |
| `stash.read` | 读取临时中转站条目列表 (`stashList`) |
| `notes.read` | 读取随手便签与待办事项 (`notes.get`, `todos.list`) |
| `notes.write` | 更新随手便签、新增或切换待办状态 (`notes.set`, `todos.add`, `todos.toggle`) |
| `apps.read` | 读取已安装应用列表 (`apps.list`) |
| `apps.launch` | 按包名启动已安装应用 (`apps.launch`) |
| `usage.read` | 读取今日屏幕使用时长与排行（需系统已授使用情况权限） |
| `media.control` | 读取媒体状态并控制播放/暂停/切歌/音量步进 (`media.status`, `media.command`) |
| `open.uri` | 打开 `http://` / `https://` 外部链接 |
| `network` | 发起受控 HTTPS `GET` / `POST`（需配合精确 `allowedDomains`；兼容 Fake-IP 代理并阻断内网 SSRF，响应上限 `512 KB`） |

---

## 三、`window.GMO` 异步 API（全部返回 `Promise`）

- `GMO.capabilities()` / `GMO.getProps()` / `GMO.getTheme()` / `GMO.metrics()`
- `GMO.storage.get(key?)` / `set(key, val)` / `remove(key)`
- `GMO.fetch(url, { method?, headers?, body?, timeoutSec? })` -> `{ ok, status, text, body, json() }`
- `GMO.fetchJson(url, opts?)`
- `GMO.copy(text)` / `GMO.readClipboard()` / `GMO.clipboardHistory(limit?)`
- `GMO.stash(text)` / `GMO.stashList(limit?)`
- `GMO.notes.get()` / `GMO.notes.set(text)` / `GMO.todos.list()` / `GMO.todos.add(text)` / `GMO.todos.toggle(id)`
- `GMO.apps.list(query?, limit?)` / `GMO.apps.launch(packageName)`
- `GMO.usage.today(limit?)`
- `GMO.media.status()` / `GMO.media.command('play_pause'|'next'|'prev'|'volume_up'|'volume_down')`
- `GMO.openUri(url)` / `GMO.toast(msg)` / `GMO.expandPod()` / `GMO.onThemeChange(cb)`
- 主题 CSS 变量：`--gmo-bg`, `--gmo-surface`, `--gmo-fg`, `--gmo-fg-muted`, `--gmo-accent`, `--gmo-border`, `--gmo-radius`。
- 报错诊断：JS 未捕获异常、原生 `fetch()` 误用、桥接权限/域名拒绝会实时回显到预览诊断条与卡片底部浮条。

---

## 四、卡片运行时权限控制、一键分享与备份同步（`v2.17.0+`）

1. **单卡运行时权限开关**：在设置「自定义卡片 → 管理 → 权限」中可单独撤回或恢复任意声明权限（如 `network`、`clipboard.read`、`storage`），无需卸载重装，重装同 ID 卡片仍保留已撤回状态。
2. **一键分享 `.gmocard.zip`**：点击「分享」会打包 `manifest.json`、入口及本地静态资产，自动剔除 `meta.json` 与 `storage.json` 私有数据。
3. **本地 ZIP / WebDAV 全量同步**：本地分层备份导出可选包含自定义卡片包（可选是否携带 `storage.json`），WebDAV 端到端加密全量同步默认纳入自定义卡片与私有存储；浮窗内导入卡片文件或备份页面均直接在悬浮窗内完成预览与确认，不跳转主设置。

---

## 五、声明式 JSON 卡片交互与原生绑定能力（`v2.18.0+`）

- **Spec 顶栏控制**：`spec.hideHeader = true` 可隐藏默认卡片头，适合紧致或仿原生排版。
- **16 种原生 Compose 节点**：在原有 `column` / `row` / `text` / `metric` / `badge` / `progress` / `divider` / `button` / `list` 基础上，新增 `grid(columns 1..6)`、`icon`、`input`、`textarea`、`toggle`、`checkbox`、`slider`；所有节点均支持 `visibleIf` 条件表达式（支持 `==`、`!=`、`!` 及布尔真假判断）。
- **扩展模板与列表绑定**：`{{input}}` / `{{value}}` 引用当前输入值；`list.items` 支持 `storage.<key>` JSON 数组以及按权限暴露的 `host.todos`、`host.stash`、`host.clipboardHistory`、`host.usageTopApps`；`notes.read` 同时暴露 `{{host.note}}`、`{{host.todosCount}}`、`{{host.todosDoneCount}}`。
- **扩展交互动作**：在 `refresh` / `expand_pod` / `toast` / `copy` / `stash` / `open_uri` / `storage_set` / `storage_inc` / `clipboard_to_storage` 基础上，新增 `storage_toggle`、`storage_list_add`、`storage_list_remove`、`notes_set`、`todo_add`、`todo_toggle`、`launch_app`、`media_control`。
