# GlobalMinusOne · 全局负一屏

> **项目来源说明 / Project Origin**  
> 本开源项目灵感与核心交互理念源自**已停更的原 Android 应用《全局负一屏》**（原闭源软件），为延续该工具在现代 Android 系统（`targetSdk 37`）上的可用性与可定制体验而独立重新实现并开源发布。本项目与原闭源软件、原作者及其历史分销渠道无任何隶属、授权或官方延续关系。

> **AI 开发声明 / AI-Developed Notice**  
> 本项目主要由 **AI 辅助与主导完成架构设计、功能开发、重构与测试编写（AI-Developed / AI-Assisted Project）**，由开发者维护并开源发布。请在启用无障碍、悬浮窗或 Root/Shizuku 能力前按需审阅相关源码。

- **开发者**：[`misaka02`](https://github.com/misaka02)
- **项目地址**：[`https://github.com/misaka02/GlobalMinusOne`](https://github.com/misaka02/GlobalMinusOne)
- **下载发布包**：[`Releases`](https://github.com/misaka02/GlobalMinusOne/releases)
- **问题反馈**：[`https://github.com/misaka02/GlobalMinusOne/issues`](https://github.com/misaka02/GlobalMinusOne/issues)
- **关键文档**：[架构文档](docs/ARCHITECTURE.md) · [自定义卡片 SDK](docs/CUSTOM_CARD_SDK.md) · [隐私政策](PRIVACY_POLICY.md) · [安全政策](SECURITY.md) · [贡献指南](CONTRIBUTING.md)
- **开源协议**：[Apache License 2.0](LICENSE)

基于 **Kotlin + Jetpack Compose** 构建的轻量级 Android 全局侧边负一屏与效率工具箱（`minSdk 26` / `targetSdk 37`），本地优先、无后台遥测、不包含任何广告或自建云端账号体系。

---

## 核心特性

- **临界阻尼物理动效、细粒度状态切片与统一样式管线**：侧边唤出跟手弹簧、速度感知动效与多页首尾循环翻页；通过 `MinusOneStateSlices` 按需切片订阅与 `AtomicStateFileStore` 原子合并落盘隔离主面板重组与 I/O；通过 `ThemeStyleResolver` 统一全局 → 子面板 → 页面 → 容器 → 单卡五级亮暗与透明分层，并内置 ART Baseline Profile 启动加速。
- **自定义卡片生态（声明式 JSON + 沙箱 HTML/JS，[SDK 文档](docs/CUSTOM_CARD_SDK.md)）**：内置纯 Kotlin 有界表达式引擎（数值比较、算术、三元、20+ 内置函数）、`toneIf` 动态着色、丰富原生声明式节点（文本/指标/进度、原生 Canvas 图表 `sparkline`/`bar_chart`/`ring_progress`、交互控件 `tabs`/`chips`/`toggle`/`checkbox`/`slider`/`collapsible`、计时与倒计时、最多 50 条过滤排序列表）、`actions` 顺序动作链 + `confirm` 确认弹窗 + 交互式 `http_request`、沙箱 `https://card.gmo.local/` + CSP 隔离及完整 `window.GMO` JS 宿主桥接。
- **三布局多页画布与拖入回收站**：支持线性流（Linear）、自由画布（Free）与规整网格（Grid），支持容器盒及弹窗式文件夹任意嵌套（弹窗支持 `92–1200dp` 宽度与 `160–1200dp` 高度精细调节）、自适应极简顶栏与多呼出口独立几何记忆；三种布局均支持长按拖动至面板底部回收站胶囊一键移除卡片。
- **66 种内置卡片与单图标弹出浮舱**：
  - 支持单图标弹出的功能/内容卡片：应用抽屉、键盘快启（Spotlight 实时算术、时间戳/进制/单位离线换算、自定义搜索前缀与 12 项 `/` 本地动作含 `/ai`、`/log`、`/ocr`、`/shot`、`/stash`、`/sync` 等）、最近运行、亮度条、音量条、媒体播控（支持可选通知使用权获取歌名/封面/进度条）、剪贴板、便签（支持 SAF 本地 Markdown 文件与日记目录模板追加）、桌面小部件（`AppWidget`）、电池详情、单图卡片、魔方相册（`Photo Cube`）、一言、临时中转站（支持跨应用拖拽、分享暂存与缩略图缓存裁剪）、以及内置 **AI 管家** 卡片/独立子面板/手势与面板内悬浮大窗（支持 SSE 流式思考链实时计时、Markdown 代码块与全文划选/复制、多会话持久化、截屏识图联动与一键离线自修诊断）；
  - 以及应用快捷方式、自定义 Intent、Shell 命令、网站链接、文件快捷入口、Wi-Fi / 蓝牙 / 手电筒 / 全局护眼等状态磁贴与实时统计；
  - 面板内独立双窗浮动文件浏览（本地 / SAF / 可选 Root）与文本编辑/音视频/图片预览、内置轻量 WebView 浏览器（支持多标签与无痕 Profile 隔离清理），以及外置按需下载的离线识屏与翻译工具。
- **独立子面板、工具生态与 4 标签设置中心**：支持独立文件管理器、独立内置浏览器与独立 AI 管家子面板；提供实时活跃应用/功耗网速监控舱（支持 μA/mA 电流单位自适应与手动切换）、应用精确使用排行与本地解锁统计；设置中心采用「概览 / 呼出 / 外观 / 工具」4 标签结构，支持全局设置搜索索引与一等直达离线诊断日志页（14 类运行态日志筛选、复制与 SAF 脱敏导出）。
- **桌面小部件安全托管**：集成防崩溃 `AppWidgetHostView`、子列表/外层滚动方向仲裁与长按透传编辑。
- **边缘手势与悬浮球**：支持左/右/双侧/顶部/底部/悬浮球/小黑条等完全独立的参数配置档案（支持下滑顺手内滑接力与上滑回退进度）、二次防误触滑动、悬浮球呼吸/按压微缩/拖拽高亮/触发波纹/多向手势与触感震动反馈，以及快速设置磁贴。
- **共享可切换 AI 管家、真实布局对接与脱敏运行诊断**：内置专属 `Self-Agent`（严格仅操作负一屏自身状态/日志/卡片；实时读取真实 `GRID` 行列坐标/容器嵌套、`AppSettingsDictionary` 全部设置项与应用目录，支持 1 键直达入口、可拖移/收起/展开悬浮大窗、`+` 号快捷截屏与可搜索模型池切换）；支持无障碍 `WRITE_SECURE_SETTINGS` 掉权自恢复与断联自救（可选），以及离线零 AI 自检诊断面板。
- **零内置模型的离线 OCR 与识屏翻译**：主 APK 不打包任何 OCR 模型与原生推理库；用户可在「识屏与 OCR」按需从 GitHub Releases 下载外置 ARM64 原生 ORT 运行时，并从 ModelScope 或本地离线导入 RapidOCR（PP-OCRv6 / PP-OCRv5）模型，经 Root / Shizuku 执行本地识别（支持最新空目录撤回已下架资源），亦可按需切换自配多模态大模型识图；支持传统自动翻译链路或自配大模型翻译。
- **原生备份与多云端端到端加密同步**：原生配置快照（`state_json_v5` / ZIP 备份导入导出、跨形态设备适配）、Panels 备份结构兼容导入，以及基于本地口令 PBKDF2 + AES-256-GCM 加密封装（`GMOE v1`，零第三方云 SDK / 零 GMS）的三种可选云同步通道：
  - **WebDAV**：内置坚果云 / Alist / Nextcloud / 群晖 NAS 预设、远端最近 3–5 份时间戳快照轮转、冲突提示、Wi-Fi 静默自动同步与 HTTP/HTTPS `MKCOL` 代理隧道；
  - **GitHub 私有仓库**：OAuth Device Flow 授权同步至用户个人私有仓库（默认 `globalminusone-sync`）；
  - **Google Drive**：OAuth 2.0 PKCE 授权，严格限定非敏感 `drive.appdata` 应用隐藏空间。
- **情景系统触发与快捷绑定**：支持按前台应用及系统条件（充电/蓝牙音频/横屏/夜间）自动调节音量/亮度并切换页面或防误触策略，控制中心支持一键绑定当前前台应用到当前页。

---

## 权限与隐私声明

本应用设计为**本地优先、无后台遥测、无广告与自建云端账号体系**工具，所有核心布局、应用索引、剪贴板与文件操作均在设备本地完成。仅在您主动触发或配置对应功能时产生以下明确出站网络请求（本地凭据与同步口令均采用 AndroidKeyStore 加密隔离存储，不随配置明文导出，详见 [`PRIVACY_POLICY.md`](PRIVACY_POLICY.md)）：

| 功能模块 | 实际访问目的地 | 发送数据内容 | 触发方式 | 关闭 / 替代方式 |
|---|---|---|---|---|
| **识屏翻译（默认传统 AUTO）** | 默认优先 Bing/Edge，失败或未译时自动回退 Google / MyMemory | 仅发送当次 OCR 识别出的文本片段（不上传整张截图），首次联网前弹出隐私确认 | 用户主动触发「全局识屏翻译」 | 切换为自配大模型翻译，或不触发在线翻译 |
| **AI 管家 / 识屏大模型 / 用量评估** | 用户配置的模型服务商（公网强制 HTTPS，局域网/本机允许 HTTP） | 对话上下文、可选手动附加的截图/OCR 文本；用量评估默认匿名化前 10 应用时长（不含通知正文）并发送前展示目标模型 | 用户手动发送消息或点击「发送评估」 | 不配置或清空模型池；撤销隐私读取开关即停止后续读取并自动隔离历史（已发内容不可撤回） |
| **离线 OCR 运行时、模型与可选更新检查** | GitHub Releases (`misaka02/GlobalMinusOne`) 与 ModelScope RapidOCR 模型源（支持用户自配镜像前缀） | 仅拉取版本清单、ARM64 原生运行时、ONNX 模型或安装包校验信息（不上传本机内容）；应用更新强制 HTTPS、体积上限、SHA-256 与同签名防降级校验 | 用户在「识屏与 OCR」或「检查更新」手动触发（或显式开启每日更新检查） | 使用本地离线包导入、关闭每日检查，或不下载 OCR 资源 |
| **端到端加密云同步（WebDAV / GitHub / Google Drive）** | 用户指定的 WebDAV 服务端、GitHub API（私有库）或 Google Drive API（`drive.appdata`） | 用户勾选的同步模块快照，经本地口令 PBKDF2 + AES-256-GCM 加密后的密文（`GMOE v1`） | 用户手动上传/拉取，或显式开启 Wi-Fi 静默自动同步 | 关闭自动同步、退出登录或清空同步配置 |
| **自定义卡片白名单网络** | 仅卡片 `manifest.json` 声明且未被撤销的精确 HTTPS `allowedDomains` | 卡片声明的请求头/体（禁止私有网段与元数据地址） | 启用该卡片并授予 `network` 权限后刷新/交互 | 在卡片管理中撤销 `network` 权限或停用卡片 |
| **内置轻量浏览器** | 用户主动输入或点击访问的目标网页（支持主动访问 `http://` 与 `https://`） | 标准网页浏览请求；无痕模式使用独立 WebView Profile，外跳外部普通浏览器前二次确认 | 用户主动输入网址或点击网页卡片 | 不使用内置浏览器；无痕退出时销毁独立 Profile |

| 权限 | 用途说明 |
|---|---|
| `SYSTEM_ALERT_WINDOW` | 在屏幕上方渲染负一屏悬浮面板、边缘触发区与悬浮球。 |
| `BIND_ACCESSIBILITY_SERVICE` | 可选；日常仅监听前台应用切换事件以启用全屏/游戏防误触避让、情景自动切页及全局系统动作；仅在您主动触发「全局识屏」时按需临时读取可见界面节点，或在您显式开启「通知提醒 / 验证码自动复制」后仅对白名单应用读取通知内容。所有数据均在本地按需处理，不收集或后台上传隐私信息。 |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | 可选；仅在用户手动开启通知使用权后，为媒体播控卡片提供当前播放歌名、封面与进度信息。 |
| `QUERY_ALL_PACKAGES` | 用于构建本地应用抽屉与快捷启动索引。 |
| `MANAGE_EXTERNAL_STORAGE` / SAF | 可选；面板内嵌文件浏览器浏览与管理本机文件（未授全局管理权限时也可单独授权 SAF 目录）。 |
| `PACKAGE_USAGE_STATS` | 可选；用于应用使用时长排行与最近运行卡片统计。 |
| `WRITE_SETTINGS` / `MODIFY_AUDIO_SETTINGS` | 仅用于面板内亮度条与音量条卡片调节系统数值。 |
| `WRITE_SECURE_SETTINGS` | 可选（需 ADB / Root / Shizuku 授予）；用于无障碍服务掉权自恢复保活。 |
| `REQUEST_INSTALL_PACKAGES` | 可选；仅用于用户主动确认安装应用更新或离线扩展 APK。 |
| `INTERNET` / `ACCESS_LOCAL_NETWORK` | 仅用于上述明确列出的主动联网功能（含 Android 17 / API 37+ 局域网 WebDAV 同步与内网网页浏览），无后台遥测、崩溃上报或自建账号体系。 |
| `moe.shizuku.manager.permission.API_V23` | 可选；仅在用户主动触发需 Shizuku 权限的系统/Shell/识屏/小窗操作时请求。 |

---

## 云端自动构建与本地编译

### GitHub Actions（构建与静态检查）
每次向 `main` 分支推送代码或提交 Pull Request 时，GitHub Actions（[`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml)）会自动在云端执行：
- 架构依赖边界门禁（`tools/dev-toolkit/check_architecture.py`）、离线依赖 SHA-256 校验（`verify_vendored_dependencies.py`）与 Detekt 静态分析
- JVM 全量单元测试（`:app:testDebugUnitTest`，`2,200+` 项；当前 `357` 测试套件 / `2,232` 用例）
- AndroidTest Kotlin 编译检查（`:app:compileDebugAndroidTestKotlin`）
- Android Lint 静态检查（`:app:lintDebug`）
- Debug 与 R8 Release APK 构建与 Workflow Artifacts 归档。

> GitHub Releases 中的安装包含兼容历史证书重签校验，由签发流程经核验后上传；云端普通提交/PR CI 仅做构建与测试验证，不覆盖已签发的 Release 附件。

### 本地从源码构建
- **JDK**: Java 17
- **Android SDK**: `compileSdk 37` / `minSdk 26` / `targetSdk 37`
- **Gradle**: Wrapper `9.1.0` / AGP `9.0.1` / Kotlin `2.3.20`

```bash
# 运行架构边界检查
python tools/dev-toolkit/check_architecture.py

# 运行 JVM 单元测试（2,000+ 项）
./gradlew testDebugUnitTest

# 检查 AndroidTest 源码编译
./gradlew compileDebugAndroidTestKotlin

# 运行 Android Lint 静态检查
./gradlew lintDebug

# 编译 Debug APK
./gradlew assembleDebug

# 编译 Release APK（若未配置签名属性，默认回退为 debug 签名）
./gradlew assembleRelease
```

> **Windows 开发者受控门禁**：本仓提供受资源与离线缓存保护的一键入口 [`tools/dev-toolkit/Run-BuildGate.ps1`](tools/dev-toolkit/Run-BuildGate.ps1)（支持 `Offline` / `FastCheck` / `TestsOnly` / `LintOnly` / `Gate1` / `ReleaseOnly` 模式），详见 [架构文档 §6](docs/ARCHITECTURE.md#6-本地验证与受控研发入口)。
>
> **第三方依赖溯源**：离线依赖 [re2j-1.8.jar](app/libs/re2j-1.8.jar)、`third_party/shizuku-13.1.5/`、已合入稳定性补丁的 `third_party/libsu-6.0.0/` 以及仅编译期使用的 `app/libs/xposed-api-82-stub.jar`（不打入 APK）均提供完整溯源校验与许可证说明，详见 [NOTICE](NOTICE) 与 [third_party/ROOT_SHIZUKU_PREP.md](third_party/ROOT_SHIZUKU_PREP.md)。

### Release 签名与包名定制

1. **正式发版签名**：切勿将签名密钥或密码提交至 Git。请在项目根目录新建（已在 `.gitignore` 中忽略）`release-signing.properties`：
   ```properties
   storeFile=path/to/release.keystore
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=YOUR_KEY_ALIAS
   keyPassword=YOUR_KEY_PASSWORD
   ```
   或通过环境变量传入 `GMO_SIGNING_STORE_FILE`、`GMO_SIGNING_STORE_PASSWORD`、`GMO_SIGNING_KEY_ALIAS`、`GMO_SIGNING_KEY_PASSWORD`；本地调试兼容重签可通过 `GMO_COMPAT_DEBUG_KEYSTORE` 指定外部调试密钥库路径。
2. **正式包名与可选共存开关**：主干默认 `applicationId` 为正式包名 `com.example.globalminusone`（`gradle.properties` 中 `gmo.applicationIdSuffix=` 置空，便于本地兼容既有安装）；若需在独立开发/重构分支与主力版同机共存，可通过该单一开关临时设置为 `.dev`（合并回 `main` 前须重新置空）。若独立分发或上架商店 / F-Droid，请在 `app/build.gradle.kts` 中修改为你自己的反向域名包名。

---

## 开源协议

本项目基于 **[Apache License 2.0](LICENSE)** 协议开源；所集成的第三方组件协议与本地补丁说明请查阅 [NOTICE](NOTICE)。
