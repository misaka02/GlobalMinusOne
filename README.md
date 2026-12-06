# GlobalMinusOne · 全局负一屏

> **项目来源说明 / Project Origin**  
> 本开源项目灵感与核心交互理念源自**已停更的原 Android 应用《全局负一屏》**（原闭源软件），为延续该工具在现代 Android 系统（`targetSdk 36`）上的可用性与可定制体验而独立重新实现并开源发布。本项目与原闭源软件、原作者及其历史分销渠道无任何隶属、授权或官方延续关系。

> **AI 开发声明 / AI-Developed Notice**  
> 本项目主要由 **AI 辅助与主导完成架构设计、功能开发、重构与测试编写（AI-Developed / AI-Assisted Project）**，由开发者维护并开源发布。请在启用无障碍、悬浮窗或 Root/Shizuku 能力前按需审阅相关源码。

- **开发者**：[`misaka02`](https://github.com/misaka02)
- **项目地址**：[`https://github.com/misaka02/GlobalMinusOne`](https://github.com/misaka02/GlobalMinusOne)
- **下载发布包**：[`Releases`](https://github.com/misaka02/GlobalMinusOne/releases)
- **问题反馈**：[`https://github.com/misaka02/GlobalMinusOne/issues`](https://github.com/misaka02/GlobalMinusOne/issues)
- **开源协议**：[Apache License 2.0](LICENSE)

基于 **Kotlin + Jetpack Compose** 构建的轻量级 Android 全局侧边负一屏与效率工具箱（`minSdk 26` / `targetSdk 36`），本地优先、无后台遥测、不包含任何广告或云端账号体系。

---

## 核心特性

- **临界阻尼物理动效与状态切片**：侧边唤出跟手弹簧、速度感知 VSYNC 驱动与多页首尾循环翻页，全面通过 `MinusOneStateSlices` 按需切片订阅与 `AtomicStateFileStore` 原子合并落盘，并内置 ART Baseline Profile 启动加速。
- **自定义卡片生态（声明式 JSON + 沙箱 HTML/JS，[SDK 文档](docs/CUSTOM_CARD_SDK.md)）**：内置纯 Kotlin 有界表达式引擎（数值比较、算术、三元、20+ 内置函数）、`toneIf` 动态着色、9 类原生组件（`card`/`box`/`image`/`tabs`/`chips`/`countdown`/`timer`/`sparkline`/`bar_chart`/`ring_progress`/`collapsible`）、50 条过滤排序列表、`actions` 顺序动作链 + `confirm` 弹窗 + 交互式 `http_request`、沙箱 `https://card.gmo.local/` + CSP 隔离及完整 `window.GMO` JS 宿主桥接。
- **三布局多页画布与拖入回收站**：支持线性流（Linear）、自由网格画布（Free）与规整网格（Grid），支持容器盒及弹窗式文件夹嵌套、自适应极简顶栏与 `92–1200dp` 宽度定制；三种布局均支持长按拖动至面板底部回收站胶囊一键移除卡片。
- **12+ 类「单图标弹出」浮舱 & 多样卡片**：
  - 支持单图标弹出的功能/内容卡片：应用抽屉、键盘快启（Spotlight 实时算术、时间戳/进制/单位离线换算、自定义搜索前缀与 12 项 `/` 本地动作含 `/ai` 与 `/log`）、最近运行、亮度条、音量条、媒体播控（支持可选通知使用权获取歌名/封面/进度条）、剪贴板、便签（支持 SAF 本地 Markdown 文件与日记目录模板追加）、桌面小部件（`AppWidget`）、电池详情、单图卡片、魔方相册（`Photo Cube`）、一言、临时中转站（支持跨应用拖拽与缩略图预览/自动清理）、以及内置 **AI 管家** 卡片/独立子面板/手势与面板内悬浮大窗（支持 SSE 流式思考链实时计时、Markdown 代码块与全文划选/复制、多会话持久化、截屏识图联动与一键离线自修诊断）；
  - 以及应用快捷方式、自定义 Intent、网站链接、文件快捷入口、Wi-Fi / 蓝牙 / 手电筒等状态磁贴与实时统计；
  - 面板内浮动文件浏览与文本/音视频/图片预览、内置轻量 WebView 浏览器（支持多标签与无痕 Profile 隔离清理），以及可选本地识屏工具。
- **独立子面板与工具生态**：支持独立文件管理器与独立内置浏览器子面板；提供实时活跃应用/功耗网速监控舱（支持 μA/mA 电流单位自适应与手动切换）、应用精确使用排行与本地解锁统计、以及带跨应用拖拽与缩略图缓存淘汰回收的临时中转站。
- **桌面小部件安全托管**：集成防崩溃 `AppWidgetHostView`、子列表/外层滚动方向仲裁与长按透传编辑。
- **边缘手势与悬浮球**：支持左/右/双侧/顶部/底部/悬浮球/小黑条等完全独立的参数配置档案（支持下滑顺手内滑接力与上滑回退进度）、二次防误触滑动、悬浮球呼吸/按压微缩/拖拽蓝光/触发波纹/7向手势橡皮筋与 Android 13+ 触感震动反馈，以及快速设置磁贴。
- **共享可切换 AI 管家、真实布局对接与脱敏运行诊断**：内置专属 `Self-Agent`（严格仅操作负一屏自身状态/日志/卡片；实时读取真实 `GRID` 行列坐标/容器嵌套、`AppSettingsDictionary` 全部设置项与应用目录，支持 1 键直达入口、单条 42dp 可拖移/收起/展开悬浮大窗、`+` 号快捷截屏与可搜索模型池切换）；支持无障碍 `WRITE_SECURE_SETTINGS` 掉权自恢复与断联自救（可选），以及离线零 AI 自检诊断面板。
- **备份与端到端同步**：原生配置快照（`state_json_v5` / ZIP 备份导入导出）、Panels 备份结构兼容导入，以及基于本地口令 PBKDF2 + AES-256-GCM 的可选端到端加密 WebDAV 同步（内置坚果云/Alist/Nextcloud/群晖预设、远端最近 3–5 份时间戳快照轮转、冲突提示、Wi-Fi 下静默自动同步、全方法同源重定向与 HTTP/HTTPS `MKCOL` 系统代理隧道）。
- **情景系统触发与快捷绑定**：支持按前台应用及系统条件（充电/蓝牙音频/横屏/夜间）自动调节音量/亮度并切换页面或防误触策略，控制中心支持一键绑定当前前台应用到当前页。

---

## 权限与隐私声明

本应用设计为**本地优先、无后台遥测、无广告与云端账号体系**工具，所有核心布局、应用索引、剪贴板与文件操作均在设备本地完成。仅在您主动触发或配置对应功能时产生以下明确出站网络请求（本地凭据均采用 AndroidKeyStore 加密隔离存储）：

| 功能模块 | 实际访问目的地 | 发送数据内容 | 触发方式 | 关闭 / 替代方式 |
|---|---|---|---|---|
| **识屏翻译（默认传统 AUTO）** | 默认优先 Bing/Edge，失败或未译时自动回退 Google / MyMemory | 仅发送当次 OCR 识别出的文本片段（不上传整张截图） | 用户主动触发「全局识屏翻译」 | 切换为自建 LibreTranslate、自配大模型，或不触发在线翻译 |
| **AI 管家 / 识屏大模型 / 用量评估** | 用户配置的模型服务商（公网强制 HTTPS，局域网/本机允许 HTTP） | 对话上下文、可选手动附加的截图/OCR 文本；用量评估默认匿名化前 10 应用时长（不含通知正文）并发送前展示目标模型 | 用户手动发送消息或点击「发送评估」 | 不配置或清空模型池；撤销隐私读取开关即停止后续读取并自动隔离历史（已发内容不可撤回） |
| **免安装 OCR 扩展与模型包** | GitHub Releases (`misaka02/GlobalMinusOne`) 及校验目录 | 仅拉取兼容版本清单与模型/扩展文件（不上传本机内容） | 用户在「全局识屏与翻译」手动点击检查/下载 | 使用本地导入离线包或不下载 OCR 扩展 |
| **端到端加密 WebDAV 同步** | 用户指定的 WebDAV 服务端（公网强制 HTTPS） | 用户勾选的同步模块快照，经本地口令 PBKDF2 + AES-256-GCM 加密后的密文 | 用户手动上传/拉取，或显式开启 Wi-Fi 静默自动同步 | 关闭 Wi-Fi 自动同步或清空 WebDAV 配置 |
| **自定义卡片白名单网络** | 仅卡片 `manifest.json` 声明且未被撤销的精确 HTTPS `allowedDomains` | 卡片声明的请求头/体（禁止私有网段与元数据地址） | 启用该卡片并授予 `network` 权限后刷新/交互 | 在卡片管理中撤销 `network` 权限或停用卡片 |
| **内置轻量浏览器** | 用户主动输入或点击访问的目标网页（支持主动访问 `http://` 与 `https://`） | 标准网页浏览请求；无痕模式使用独立 WebView Profile，外跳外部普通浏览器前二次确认 | 用户主动输入网址或点击网页卡片 | 不使用内置浏览器；无痕退出时销毁独立 Profile |

| 权限 | 用途说明 |
|---|---|
| `SYSTEM_ALERT_WINDOW` | 在屏幕上方渲染负一屏悬浮面板、边缘触发区与悬浮球。 |
| `BIND_ACCESSIBILITY_SERVICE` | 可选；日常仅监听前台应用切换事件以启用全屏/游戏防误触避让、情景自动切页及全局系统动作；仅在您主动触发「全局识屏」时按需临时读取可见界面节点，或在您显式开启「通知提醒 / 验证码自动复制」后仅对白名单应用读取通知内容。所有数据均在本地按需处理，不收集或后台上传隐私信息。 |
| `QUERY_ALL_PACKAGES` | 用于构建本地应用抽屉与快捷启动索引。 |
| `MANAGE_EXTERNAL_STORAGE` / SAF | 可选；面板内嵌文件浏览器浏览与管理本机文件（未授全局管理权限时也可单独授权 SAF 目录）。 |
| `WRITE_SETTINGS` / `MODIFY_AUDIO_SETTINGS` | 仅用于面板内亮度条与音量条卡片调节系统数值。 |
| `INTERNET` | 仅用于内置浏览器打开用户主动输入的网址、用户手动配置的 OCR/大模型/WebDAV 同步请求，以及自定义卡片经用户确认授权的白名单 HTTPS 域名请求（公网接口强制 HTTPS，本地凭据采用 AndroidKeyStore 加密隔离存储），无后台遥测、崩溃上报或账号体系。 |
| `moe.shizuku.manager.permission.API_V23` | 可选；仅在用户主动触发需 Shizuku 权限的系统/Shell/识屏操作时请求。 |

---

## 云端自动构建与本地编译

### GitHub Actions（构建与静态检查）
每次向 `main` 分支推送代码或提交 Pull Request 时，GitHub Actions（[`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml)）会自动在云端执行：
- JVM 全量单元测试（`:app:testDebugUnitTest`，`1,300+` 项）
- AndroidTest Kotlin 编译检查（`:app:compileDebugAndroidTestKotlin`）
- Detekt 与 Android Lint 静态检查（`:app:lintDebug`）
- Debug 与 R8 Release APK 构建（`:app:assembleDebug`、`:app:assembleRelease`）与 Workflow Artifacts 归档。

> GitHub Releases 中的安装包含兼容历史证书重签校验，由本地签发脚本经人工核验后上传；云端 CI 仅做构建与测试验证，不覆盖已签发的 Release 附件。

### 本地从源码构建
- **JDK**: Java 17
- **Android SDK**: `compileSdk 36` / `minSdk 26` / `targetSdk 36`
- **Gradle**: Wrapper 9.1.0 / AGP 9.0.1 / Kotlin 2.3.20

```bash
# 运行 JVM 单元测试（1,300+ 项）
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

> **提示**：第三方离线依赖 [re2j-1.8.jar](app/libs/re2j-1.8.jar)、`third_party/shizuku-13.1.5/` 及已合入稳定性补丁的 `third_party/libsu-6.0.0/` 均随源码提供溯源校验与完整许可证，详见 [NOTICE](NOTICE) 与 [third_party/ROOT_SHIZUKU_PREP.md](third_party/ROOT_SHIZUKU_PREP.md)。

### Release 签名与包名定制

1. **正式发版签名**：切勿将签名密钥或密码提交至 Git。请在项目根目录新建（已在 `.gitignore` 中忽略）`release-signing.properties`：
   ```properties
   storeFile=path/to/release.keystore
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=YOUR_KEY_ALIAS
   keyPassword=YOUR_KEY_PASSWORD
   ```
   或通过环境变量传入 `GMO_SIGNING_STORE_FILE`、`GMO_SIGNING_STORE_PASSWORD`、`GMO_SIGNING_KEY_ALIAS`、`GMO_SIGNING_KEY_PASSWORD`；本地调试兼容重签可通过 `GMO_COMPAT_DEBUG_KEYSTORE` 指定外部调试密钥库路径。
2. **自定义应用包名**：默认 `applicationId` 为 `com.example.globalminusone`（便于本地兼容既有安装）；若独立分发或上架商店 / F-Droid，请在 `app/build.gradle.kts` 中修改为你自己的反向域名包名。

---

## 开源协议

本项目基于 **[Apache License 2.0](LICENSE)** 协议开源；所集成的第三方组件协议与本地补丁说明请查阅 [NOTICE](NOTICE)。
