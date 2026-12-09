package com.example.globalminusone.data.agent

import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator

internal data class AppSettingDocEntry(
    val section: String,
    val key: String,
    val title: String,
    val description: String,
    val valueType: String,
    val rangeOrOptions: String,
    val permissionRequired: String = ""
)

internal data class SettingsRouteDocEntry(
    val route: String,
    val tab: String,
    val description: String
)

private fun doc(
    section: String,
    key: String,
    title: String,
    desc: String,
    type: String,
    range: String,
    perm: String = ""
) = AppSettingDocEntry(section, key, title, desc, type, range, perm)

/** Single authoritative Chinese dictionary for settings, routes, and SDK capabilities. */
internal object AppSettingsDictionary {
    val entries: List<AppSettingDocEntry> = listOf(
        // theme
        doc("theme", "isDarkMode", "面板暗色模式", "控制负一屏明暗风格（followSystemDark=false时）", "Boolean", "true/false"),
        doc("theme", "followSystemDark", "面板跟随系统深色", "随系统夜间模式切换面板底色", "Boolean", "true/false"),
        doc("theme", "panelWidthPercent", "面板宽度百分比", "负一屏相对屏幕宽度的占比", "Int", "30..100"),
        doc("theme", "panelHeightPercent", "面板高度百分比", "负一屏相对屏幕高度的占比", "Int", "30..100"),
        doc("theme", "panelHorizontalOffsetPercent", "水平边缘偏移", "面板距离滑出侧边缘的间距", "Int", "0..50"),
        doc("theme", "panelVerticalPositionPercent", "垂直对齐位置", "非满高面板的纵向百分比锚点", "Int", "0..100"),
        doc("theme", "maskAlphaPercent", "背景遮罩透明度", "开启时底层遮罩暗角浓度", "Int", "0..100"),
        doc("theme", "pageTransition", "翻页动效", "左右滑动切页时的 3D/平移动画", "Enum", "TRANSLATION/STACK/SCALE/ROTATION/OUT_CUBE等"),
        doc("theme", "animationDurationMs", "面板开关动画时长", "滑入/滑出动画耗时(毫秒)", "Int", "80..600"),
        doc("theme", "backgroundBlurRadius", "背景模糊半径", "Android 12+ 实时高斯模糊强度", "Int", "0..60"),
        doc("theme", "cardBackground", "显示卡片底板", "卡片圆角底板开关", "Boolean", "true/false"),
        doc("theme", "cardCornerRadiusDp", "默认卡片圆角", "全局普通卡片圆角 dp", "Int", "0..32"),
        doc("theme", "cardSpacingDp", "线性卡片间距", "线性布局卡片垂直间距 dp", "Int", "-24..32"),
        doc("theme", "cardBgAlphaPercent", "卡片底板不透明度", "0=完全透明，100=完全实心", "Int", "0..100"),
        doc("theme", "dockBgAlphaPercent", "底部指示条透明度", "底部页面点与Dock栏透明度", "Int", "0..100"),
        doc("theme", "coverStatusBar", "覆盖状态栏", "面板顶部延伸到状态栏区域", "Boolean", "true/false"),

        // trigger
        doc("trigger", "serviceEnabled", "悬浮常驻服务总开关", "控制边栏触发与面板总开关", "Boolean", "true/false", "悬浮窗"),
        doc("trigger", "triggerWay", "唤出方式", "直滑/二次滑/侧下滑/悬浮球/无", "Enum", "SLIDE/SECOND_SLIDE/SIDE_PULLDOWN/SUSPENSION_BALL/NONE"),
        doc("trigger", "triggerPosition", "触发区位置", "左/右/双侧/顶部/底部边缘", "Enum", "LEFT/RIGHT/BOTH/TOP/BOTTOM"),
        doc("trigger", "defaultShowSide", "面板呼出方向", "跟随触发侧或固定左/右侧", "Enum", "FOLLOW_TRIGGER/LEFT/RIGHT"),
        doc("trigger", "touchWidthPercent", "侧滑热区宽度百分比", "触发条占用屏幕宽度的百分比", "Int", "1..20"),
        doc("trigger", "touchHeightPercent", "触发条高度百分比", "触发条占屏幕高度的百分比", "Int", "5..100"),
        doc("trigger", "touchOffsetPercent", "触发条垂直偏移", "0为顶部，100为底部", "Int", "0..100"),
        doc("trigger", "touchVisible", "显示可见触发条", "是否显示半透明边缘热区线", "Boolean", "true/false"),
        doc("trigger", "touchAlpha", "触发条透明度", "可见边缘触发条的不透明度", "Float", "0.0..1.0"),
        doc("trigger", "vibrate", "触发震动反馈", "滑动成功唤出或触发手势震动", "Boolean", "true/false"),
        doc("trigger", "useSystemVibrate", "跟随系统触感", "使用系统标准触觉反馈", "Boolean", "true/false"),
        doc("trigger", "avoidInputMethod", "输入法避让", "键盘弹出时隐藏或抬升触发条", "Boolean", "true/false"),
        doc("trigger", "minimumSwipeDistanceDp", "最小滑动判定距离", "防止轻触误触发的滑动 dp", "Int", "12..140"),
        doc("trigger", "autoStartOnBoot", "开机自启动常驻服务", "重启/更新后自动恢复悬浮窗", "Boolean", "true/false"),
        doc("trigger", "singleTapAction", "触发条单击动作", "边栏热区单击动作", "GestureAction", "见 gesture_actions"),
        doc("trigger", "doubleTapAction", "触发条双击动作", "边栏热区双击动作", "GestureAction", "见 gesture_actions"),
        doc("trigger", "longPressAction", "触发条长按动作", "边栏热区长按动作", "GestureAction", "见 gesture_actions"),
        doc("trigger", "swipeUpAction", "触发条上滑动作", "向上滑动触发动作", "GestureAction", "见 gesture_actions"),
        doc("trigger", "swipeDownAction", "触发条下滑动作", "向下滑动触发动作", "GestureAction", "见 gesture_actions"),
        doc("trigger", "swipeLeftAction", "触发条左滑动作", "向左滑动触发动作", "GestureAction", "见 gesture_actions"),
        doc("trigger", "swipeRightAction", "触发条右滑动作", "向右滑动触发动作", "GestureAction", "见 gesture_actions"),

        // ball
        doc("ball", "radiusDp", "悬浮球半径 dp", "悬浮球大小半径", "Int", "12..44"),
        doc("ball", "alpha", "悬浮球默认透明度", "未隐退时悬浮球不透明度", "Float", "0.15..1.0"),
        doc("ball", "breatheMode", "呼吸动画模式", "启用呼吸灯/透明度脉冲效果", "Boolean", "true/false"),
        doc("ball", "autoFadeSeconds", "自动隐退时间(秒)", "0=永不隐退，>0为空闲秒数", "Int", "0..30"),
        doc("ball", "mouseMode", "无障碍模拟鼠标", "拖控屏幕虚拟光标点击/滑动", "Boolean", "true/false", "无障碍"),
        doc("ball", "snapToEdge", "自动吸附边缘", "松手自动吸回左或右边缘", "Boolean", "true/false"),
        doc("ball", "positionLocked", "锁定悬浮球位置", "禁止拖动改变悬浮球坐标", "Boolean", "true/false"),
        doc("ball", "singleTapAction", "悬浮球单击动作", "悬浮球单击执行动作", "GestureAction", "见 gesture_actions"),
        doc("ball", "doubleTapAction", "悬浮球双击动作", "悬浮球双击执行动作", "GestureAction", "见 gesture_actions"),
        doc("ball", "longPressAction", "悬浮球长按动作", "悬浮球长按执行动作", "GestureAction", "见 gesture_actions"),

        // advanced
        doc("advanced", "iconClickBehavior", "桌面图标行为", "进设置或直接呼出负一屏", "Enum", "OPEN_SETTINGS/OPEN_NOS"),
        doc("advanced", "autoCloseInLandscape", "横屏自动关闭面板", "切入横屏时收起面板", "Boolean", "true/false"),
        doc("advanced", "autoCloseOnWidgetClick", "启动应用后关闭", "打开应用后自动收起面板", "Boolean", "true/false"),
        doc("advanced", "layoutLocked", "布局锁定保护", "禁止编辑/拖动/增删卡片", "Boolean", "true/false"),
        doc("advanced", "settingsDarkMode", "设置界面深色模式", "控制设置界面的明暗外观", "Boolean", "true/false"),
        doc("advanced", "settingsFollowSystemTheme", "设置界面跟随系统", "设置界面随系统夜间变化", "Boolean", "true/false"),
        doc("advanced", "rootModeEnabled", "实验性 Root 开关", "允许已授权 Root 会话辅助", "Boolean", "true/false", "Root"),
        doc("advanced", "autoJumpAccessibility", "打开设置检测无障碍", "进设置检测无障碍并提示自修", "Boolean", "true/false"),
        doc("advanced", "highestOverlayLevel", "无障碍最高层级", "改用 ACCESSIBILITY_OVERLAY", "Boolean", "true/false", "无障碍"),
        doc("advanced", "eyeProtectionEnabled", "全局护眼暖色滤镜", "降低屏幕蓝光刺激", "Boolean", "true/false"),
        doc("advanced", "autoCopyVerificationCode", "自动复制验证码", "提取通知 4-8 位验证码", "Boolean", "true/false", "无障碍"),
        doc("advanced", "panelOpenPageMode", "唤出默认页模式", "记住上次页或锁定启动页", "Enum", "LAST_VISITED/LOCKED_PAGE"),
        doc("advanced", "lockedOpenPageId", "锁定启动页 ID", "LOCKED_PAGE 时的默认页", "String", "PageConfig.id"),
        doc("advanced", "widgetSafeMode", "小部件安全模式", "停用所有 AppWidget 加载", "Boolean", "true/false"),
        doc("advanced", "batteryCurrentUnitMode", "电量电流单位", "适配 μA/mA 电流读数", "Enum", "AUTO/MICRO_AMP/MILLI_AMP"),
        doc("advanced", "accessibilityKeepAliveEnabled", "无障碍自愈保活", "重启/重装自动恢复自身无障碍", "Boolean", "true/false", "WRITE_SECURE_SETTINGS"),

        // screen_assistant
        doc("screen_assistant", "ocrEngine", "识屏 OCR 引擎", "默认识屏方案", "Enum", "AUTO/PPOCR_WASM/VISION_LLM等"),
        doc("screen_assistant", "translateEngine", "识屏翻译引擎", "内置/B站/LLM/词库", "Enum", "TRADITIONAL_FREE/LLM_API等"),
        doc("screen_assistant", "traditionalProvider", "传统翻译源", "Bing/Google/Libre", "Enum", "AUTO/BING_WEB/GOOGLE_WEB等"),
        doc("screen_assistant", "targetLanguage", "默认目标翻译语言", "BCP-47 语言代码", "String", "zh-CN / en / ja"),
        doc("screen_assistant", "usePrivilegedCapture", "Shizuku/Root 原画截屏", "特权截屏避免受保护页黑屏", "Boolean", "true/false", "Shizuku/Root"),
        doc("screen_assistant", "extractSubImagesEnabled", "智能提取子图", "识屏提取图内独立图标/照片", "Boolean", "true/false"),
        doc("screen_assistant", "breenoAutoFallbackToBuiltin", "小布失败转内置", "小布超时时回退内置识屏", "Boolean", "true/false"),
        doc("screen_assistant", "breenoUsePrivilegedShell", "特权拉起小布", "优先特权触发小布磁贴", "Boolean", "true/false", "Shizuku/Root"),

        // layout_card & browser
        doc(
            "update_panel_layout_and_cards", "appLaunchMode", "应用默认打开方式",
            "通过 update_panel_layout_and_cards(update_card/add_card) 修改，勿传给 update_app_settings；可选 NORMAL(普通)/FLOATING(面板小窗)",
            "Enum", "NORMAL/FLOATING", "Shizuku/Root"
        ),
        doc("browser", "searchEngine", "内置浏览器搜索引擎", "BING/BAIDU/GOOGLE/DUCKDUCKGO/SOGOU等", "String", "引擎枚举名"),
        doc("browser", "nightMode", "内置浏览器夜间模式", "强力暗色网页渲染", "Boolean", "true/false"),
        doc("browser", "adBlock", "内置浏览器广告拦截", "拦截常见网页广告请求", "Boolean", "true/false"),
        doc("browser", "bottomAddressBar", "内置浏览器底部地址栏", "地址栏置于小窗底部", "Boolean", "true/false"),
        doc("browser", "noImageMode", "内置浏览器无图模式", "省流不加载图片", "Boolean", "true/false"),
        doc("browser", "readerFontSp", "阅读模式字号 sp", "网页阅读器正文字号", "Int", "12..32")
    )

    val routes: List<SettingsRouteDocEntry> = listOf(
        SettingsRouteDocEntry("OVERVIEW", "概览", "主概览页，含服务开关、权限与 AI 管家/诊断入口"),
        SettingsRouteDocEntry("OPERATION", "呼出 > 侧滑手势", "配置边缘热区位置、大小、防误触及各方向动作"),
        SettingsRouteDocEntry("SB_SETTINGS", "呼出 > 悬浮球", "配置悬浮球外观、呼吸、自动隐退及手势"),
        SettingsRouteDocEntry("ADVANCE", "呼出 > 启动与高级", "配置布局锁定、开机自启、黑名单、护眼与情景"),
        SettingsRouteDocEntry("THEME", "外观", "配置面板几何、亮暗模式、翻页动画与配色"),
        SettingsRouteDocEntry("SCREEN_ASSISTANT", "工具 > 识屏与 OCR", "配置识屏 OCR 引擎、翻译源与特权截图"),
        SettingsRouteDocEntry("AI_AGENT", "工具 > AI 管家", "内置 AI 管家对话、运行诊断与共享模型池"),
        SettingsRouteDocEntry("EXTEND", "工具 > 扩展功能", "自定义卡片仓库与扩展能力管理"),
        SettingsRouteDocEntry("CONFIG", "工具 > 配置与备份", "配置方案切换、ZIP 导入导出与 WebDAV 同步"),
        SettingsRouteDocEntry("PERMISSIONS", "概览 (权限列表)", "查看并申请悬浮窗、无障碍、保活与存储权限")
    )

    fun buildSdkSummaryMap(): Map<String, Any> = mapOf(
        "permissions" to CustomCardPermission.entries.map { "${it.key}: ${it.label}" },
        "nodes" to DeclarativeSpecValidator.ALLOWED_NODE_TYPES.sorted(),
        "expressions" to "支持 ?:, ??, ||, &&, == != > >= < <= (数值优先如 \"9\" < \"10\"), " +
            "contains/startsWith/endsWith, + - * / %, !, 函数 round/floor/ceil/abs/min/max/clamp/" +
            "num/str/fixed/percent/fmtTime/fmtBytes/len/upper/lower/trim/replace/nowMs/elapsedSec",
        "actions" to listOf(
            "storage_set/inc/toggle/push/remove_at/remove/clear/list_update",
            "todo_add/toggle/delete", "notes_set", "clipboard_copy", "trigger_gesture",
            "open_url/open_app/open_panel_page/open_ai", "haptic", "http_request", "actions链(when+confirm)"
        ),
        "webApi" to "HTML卡须含 <script id=\"gmo-manifest\" type=\"application/json\">，可调用 Promise API：" +
            "window.GMO.{capabilities(),getProps(),getTheme(),metrics()," +
            "storage.{get(key?),set(k,v),remove(k),clear()},fetch(url,opts),fetchJson(url,opts)," +
            "copy(text),readClipboard(),clipboardHistory(limit?),stash(text),stashList(limit?)," +
            "notes.{get(),set(text)},todos.{list(),add(text),toggle(id),delete(id)}," +
            "apps.{list(query?,limit?),launch(pkg)},usage.today(limit?)," +
            "media.{status(),track(),command(cmd)},panel.{openAi(prompt?),openPage(target)}," +
            "openUri(url),toast(msg),haptic(),expandPod(),onThemeChange(fn)}"
    )
}
