# 安全策略 · Security Policy

- **项目仓库**：[https://github.com/misaka02/GlobalMinusOne](https://github.com/misaka02/GlobalMinusOne)
- **维护者**：[misaka02](https://github.com/misaka02)

## 安全边界说明

GlobalMinusOne 运行于悬浮窗与可选的高权限辅助场景中（且主要由 AI 辅助与主导开发），核心安全边界包括：

1. **本地持久化与跨应用传输**：面板配置与剪贴板/待办记录仅存储于应用私有目录；通过 `FileProvider` 共享文件前需校验规范路径边界。
2. **外部配置 / Panels 备份导入**：解析压缩包与 JSON 时执行单文件/总解压上限、嵌套深度上限及路径穿越/符号链接检查，防止恶意畸形档案触发 OOM 或任意文件覆盖。
3. **内置 WebView 与明文流量边界**：普通浏览与无痕模式（当系统 WebView Provider 支持 `MULTI_PROFILE` 时）隔离 Profile 与 Cookie，退出/重启残留标记仅清理专用无痕 Profile。`AndroidManifest.xml` 中启用 `android:usesCleartextTraffic="true"` 仅用于内置浏览器访问用户主动输入的局域网设备管理页或 HTTP 网页；所有应用内置网络请求（WebDAV 同步、大模型/OCR API、离线词库下载）均通过 `EndpointUrlPolicy` 强制公网使用 `HTTPS`，仅允许回环与私有局域网使用 `HTTP`。
4. **WebDAV 端到端加密与防凭据泄露**：WebDAV 备份使用本地口令 PBKDF2-HMAC-SHA256 + AES-256-GCM 加密；仅允许同源重定向并在重定向与 `MKCOL` 代理链路中禁止向跨源第三方或内网穿透目标转发 `Authorization` 凭据。
5. **自定义卡片沙箱与宿主桥接隔离**：Web 卡片通过 `WebViewAssetLoader` 仅可读挂载在独立虚拟域 `https://card.gmo.local/cards/<cardId>/`（禁用 `file://` 与系统 `localStorage`，注入 `connect-src 'none'` CSP 与原生 `shouldInterceptRequest` 严格拦截 403，禁止读取 `manifest.json`/`meta.json`/`storage.json`）；卡片外网请求仅限 manifest 白名单精确 HTTPS 域名并执行 Pinned IP/SNI 防重绑定与私网 SSRF 拦截；剪贴板、外链打开与启动应用等敏感桥接调用强制近期真实用户触控门控与速率/并发限制（含单卡 `fetch` 滑动窗口频控）；支持单卡运行时细粒度权限撤回（`revokedPermissions` 跨重装保留）；未确认导入代码预览处于无敏感权限只读沙箱中。
6. **系统广播与特权接口收敛**：所有仅监听受保护系统动作的动态接收器均显式声明 `RECEIVER_NOT_EXPORTED`，不响应可由普通三方应用伪造的非标准开机广播；Shizuku / Root 能力仅在用户明确配置的快捷操作或开关触发时使用，不对外导出无权限校验的执行接口。
7. **内置 AI 管家（Built-in Self-Agent）最小权限与秘钥隔离**：Self-Agent 严格受白名单工具集约束（仅读写本应用自身页面、卡片、设置、运行日志与经用户显式授权的隐私模块），严禁调用任意 Shell/Root 命令或跨应用读写；笔记、剪贴板、待办、中转站读取开关默认全关；大模型 API Key 通过 AndroidKeyStore AES-256-GCM 独立加密存放（不写入面板配置或 WebDAV/原生备份）；清空中转站的撤销备份限定在 `cacheDir/agent_undo_stash` 16 MiB 磁盘上限内并随新回合或撤消自动清理；`AgentLogRedactor` 自动掩码 Bearer/Basic、OpenAI (`sk-`)、Gemini (`AIza`)、GitHub Token / PAT 与键值口令字段；局部/无密钥局域网端点仅按严格 `URI.host` 校验生效。
8. **可选媒体通知监听（Optional `NotificationListenerService`）**：`MediaSessionNotificationListener` 默认不启用且不主动弹窗索权；仅在用户主动在系统设置开启并授权后读取系统 `MediaSession` 播放曲目信息，撤权后即刻清空内存曲目状态。
9. **可选 `WRITE_SECURE_SETTINGS` 无障碍保活**：应用声明可选 `WRITE_SECURE_SETTINGS`（需用户通过 ADB/Shizuku/Root 显式授予，且需用户在设置内主动开启无障碍保活开关）用于在系统重启或覆盖安装后保留/恢复本应用自身 `GlobalAccessibilityService` 条目；写回 `ENABLED_ACCESSIBILITY_SERVICES` 时严格保留并原样拼接所有第三方无障碍服务条目，绝不清空或覆盖其它无障碍应用。

## 漏洞报告方式

如果您发现潜在安全隐患（如权限绕过、路径穿越、Intent 注入、WebView 越权或提权风险）：

- **请勿**在公开 Issue 中直接披露可被立即利用的 PoC 细节；
- 请通过 [GitHub Security Advisories](https://github.com/misaka02/GlobalMinusOne/security/advisories) 私密提交，或在 [Issues](https://github.com/misaka02/GlobalMinusOne/issues) 发起标题为 `[Security] ...` 的简要说明以联系维护者建立私密沟通渠道；
- 报告中请尽可能包含受影响的版本号、复现步骤与影响范围分析。
