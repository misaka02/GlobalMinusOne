package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.UUID
import com.example.globalminusone.data.agent.SettingMeta
import com.example.globalminusone.data.policy.DefaultPresets
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.containerIconSizeDp
import com.example.globalminusone.data.policy.containerPopupHeightDp
import com.example.globalminusone.data.policy.containerPopupWidthDp
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.PanelOpenPageMode

/** Sentinel meaning row gap inherits the horizontal item gap. */
const val ROW_GAP_INHERIT = -999
const val CURRENT_STATE_SCHEMA_VERSION = 2
const val MIN_GRID_GAP_DP = -24
const val MAX_GRID_GAP_DP = 48
const val MIN_CARD_SPACING_DP = -24
const val MAX_CARD_SPACING_DP = 32
const val MIN_ICON_LABEL_GAP_DP = -16
const val MAX_ICON_LABEL_GAP_DP = 48

@Immutable
@Serializable
data class NotificationPreferencesConfig(
    val reminderEnabled: Boolean = false,
    val vibrate: Boolean = false,
    val autoJumpEnabled: Boolean = false,
    val allowedPackages: Set<String> = emptySet()
)

/**
 * 12 种页面转场动画
 */
@Serializable
enum class PageTransition(val label: String) {
    TRANSLATION("平移"),
    STACK("堆叠"),
    STACK_SCALE("堆叠缩放"),
    SCALE("缩放"),
    PAGE("翻页"),
    TURN_TABLE("转盘"),
    ROTATION("旋转"),
    COMPRESS("压缩"),
    UP("上移"),
    DOWN("下移"),
    OUT_CUBE("外魔方"),
    IN_CUBE("内魔方")
}

/** 独立面板几何覆盖配置（用于横屏独立记忆及多呼出口独立尺寸/位置） */
@Immutable
@Serializable
data class PanelGeometryOverride(
    val panelWidthPercent: Int = 70,
    val panelHeightPercent: Int = 100,
    val panelHorizontalOffsetPercent: Int = 0,
    val panelVerticalPositionPercent: Int = 50,
    val edgeMarginPercent: Int = 2
) {
    fun normalized(): PanelGeometryOverride = copy(
        panelWidthPercent = panelWidthPercent.coerceIn(30, 100),
        panelHeightPercent = panelHeightPercent.coerceIn(30, 100),
        panelHorizontalOffsetPercent = panelHorizontalOffsetPercent.coerceIn(0, 100),
        panelVerticalPositionPercent = panelVerticalPositionPercent.coerceIn(0, 100),
        edgeMarginPercent = edgeMarginPercent.coerceIn(0, 20)
    )

    fun applyTo(theme: ThemeConfig): ThemeConfig = normalized().let { n ->
        theme.copy(
            panelWidthPercent = n.panelWidthPercent,
            panelHeightPercent = n.panelHeightPercent,
            panelHorizontalOffsetPercent = n.panelHorizontalOffsetPercent,
            panelVerticalPositionPercent = n.panelVerticalPositionPercent,
            edgeMarginPercent = n.edgeMarginPercent
        )
    }
}

/** 主题外观配置模型 */
@Immutable
@Serializable
data class ThemeConfig(
    @SettingMeta("theme", "面板暗色模式", "控制负一屏明暗风格（followSystemDark=false时）", 'B')
    val isDarkMode: Boolean = false,
    @SettingMeta("theme", "面板跟随系统深色", "随系统夜间模式切换面板底色", 'B')
    val followSystemDark: Boolean = false,
    @SettingMeta("theme", "面板宽度百分比", "负一屏相对屏幕宽度的占比", 'I', 30f, 100f)
    val panelWidthPercent: Int = 70,
    @SettingMeta("theme", "面板高度百分比", "负一屏相对屏幕高度的占比", 'I', 30f, 100f)
    val panelHeightPercent: Int = 100,
    @SettingMeta("theme", "水平边缘偏移", "面板距离滑出侧边缘的间距", 'I', 0f, 50f)
    val panelHorizontalOffsetPercent: Int = 0,
    @SettingMeta("theme", "垂直对齐位置", "非满高面板的纵向百分比锚点", 'I', 0f, 100f)
    val panelVerticalPositionPercent: Int = 50,
    @SettingMeta("theme", "边距间隔百分比", "面板边缘到内容的内缩比例", 'I', 0f, 15f)
    val edgeMarginPercent: Int = 2,
    @SettingMeta("theme", "背景遮罩颜色", "开启面板时底层背景遮罩色调", 'C')
    val maskColorHex: Long = 0xFF000000,
    @SettingMeta("theme", "背景遮罩透明度", "开启时底层遮罩暗角浓度", 'I', 0f, 100f)
    val maskAlphaPercent: Int = 20,
    @SettingMeta("theme", "翻页动效", "左右滑动切页时的 3D/平移动画", 'E', enumCode = "PT")
    val pageTransition: PageTransition = PageTransition.TRANSLATION,
    @SettingMeta("theme", "面板开关动画时长", "滑入/滑出动画耗时(毫秒)", 'I', 80f, 600f)
    val animationDurationMs: Int = 260,
    @SettingMeta(
        "theme", "细分模块动画时长", "呼出/子面板/卡片/文件夹/弹窗各自动画耗时",
        'R', typeOverride = "Object", rangeOverride = "只读预览"
    )
    val moduleAnimations: ModuleAnimationConfig = ModuleAnimationConfig(),
    @SettingMeta("theme", "覆盖状态栏", "面板顶部延伸到状态栏区域", 'B')
    val coverStatusBar: Boolean = true,
    @SettingMeta("theme", "背景模糊半径", "Android 12+ 实时高斯模糊强度", 'I', 0f, 60f)
    val backgroundBlurRadius: Int = 25,
    @SettingMeta("theme", "显示卡片底板", "卡片圆角底板开关", 'B')
    val cardBackground: Boolean = true,
    @SettingMeta("theme", "默认卡片圆角", "全局普通卡片圆角 dp", 'I', 0f, 32f)
    val cardCornerRadiusDp: Int = 8,
    @SettingMeta("theme", "线性卡片间距", "线性布局卡片垂直间距 dp", 'I', -24f, 32f)
    val cardSpacingDp: Int = 8,
    @SettingMeta("theme", "面板底框背景色", "面板主底框填充颜色", 'C')
    val panelBgColorHex: Long = 0x00000000,
    @SettingMeta("theme", "面板底框透明度", "0=透明穿透，100=完全实心", 'I', 0f, 100f)
    val panelBgAlphaPercent: Int = 0,
    @SettingMeta("theme", "底部工具栏底色", "底部 Dock/指示条底色（空串跟随系统）", 'O')
    val dockBgColorHex: Long? = null,
    @SettingMeta("theme", "底部指示条透明度", "底部页面点与Dock栏透明度", 'I', 0f, 100f)
    val dockBgAlphaPercent: Int = 94,
    @SettingMeta("theme", "底部工具栏圆角", "底部 Dock 圆角 dp", 'I', 0f, 36f)
    val dockCornerRadiusDp: Int = 18,
    @SettingMeta("theme", "默认卡片背景色", "全局卡片默认背景色", 'C')
    val defaultCardBgColorHex: Long = 0xFFFFFFFF,
    @SettingMeta("theme", "卡片底板不透明度", "0=完全透明，100=完全实心", 'I', 0f, 100f)
    val cardBgAlphaPercent: Int = 100,
    @SettingMeta("theme", "默认正文文字色", "全局卡片正文颜色", 'C')
    val defaultTextColorHex: Long = 0xFF1F2329,
    @SettingMeta("theme", "正文文字不透明度", "正文颜色不透明度", 'I', 0f, 100f)
    val textAlphaPercent: Int = 100,
    @SettingMeta("theme", "卡片标题颜色", "卡片标题文字颜色（空串跟随正文）", 'O')
    val titleColorHex: Long? = null,
    @SettingMeta("theme", "标题文字不透明度", "卡片标题不透明度", 'I', 0f, 100f)
    val titleAlphaPercent: Int = 100,
    @SettingMeta("theme", "全局强调色", "按钮、选中高亮与主视觉强调色", 'C')
    val accentColorHex: Long = 0xFF2196F3,
    @SettingMeta("theme", "面板自定义背景图 URI", "由图片选择器授权的壁纸引用（只读）", 'R')
    val bgImageUri: String = "",
    @SettingMeta("theme", "背景图不透明度", "自定义壁纸不透明度", 'F', 0f, 1f)
    val bgImageAlpha: Float = 0.85f,
    @SettingMeta(
        "theme",
        "横屏自适应面板尺寸",
        "手机横屏时自动限宽并释放高度，底部抽屉居中限宽",
        'B',
        searchId = "theme_adapt_landscape_geometry",
        searchTarget = "THEME",
        searchGroup = "面板尺寸与位置",
        searchCategory = "外观布局",
        searchSubtitle = "手机横屏自动优化侧边与底部抽屉比例",
        searchKeywords = "横屏;自适应;面板;宽度;高度;底部"
    )
    val adaptLandscapeGeometry: Boolean = true,
    @SettingMeta(
        "theme",
        "大屏允许超宽面板",
        "关闭时平板/折叠屏自动限制侧边与底部面板最大物理宽度，开启后按设定百分比原样展开",
        'B',
        searchId = "theme_ignore_large_screen_width_cap",
        searchTarget = "THEME",
        searchGroup = "面板尺寸与位置",
        searchCategory = "外观布局",
        searchSubtitle = "允许平板或折叠屏突破大屏舒适宽度上限",
        searchKeywords = "大屏;平板;折叠屏;超宽;宽度上限;限制"
    )
    val ignoreLargeScreenWidthCap: Boolean = false,
    val landscapeGeometryOverride: PanelGeometryOverride? = null
)

/** 兼容旧版预设主题 */
@Serializable
enum class ThemePreset(val label: String, val description: String) {
    DARK_GLASS("深色磨砂", "深色毛玻璃质感"),
    LIGHT_GLASS("浅色磨砂", "浅色毛玻璃卡片"),
    PURE_BLACK("纯黑底色", "深色纯黑背景"),
    CYBER_NEON("深蓝配色", "经典暗夜蓝紫配色")
}

/** 兼容旧版外观配置模型 */
@Immutable
@Serializable
data class AppearanceConfig(
    @SettingMeta("appearance", "兼容外观预设", "预设外观风格", 'E', enumCode = "TP")
    val themePreset: ThemePreset = ThemePreset.DARK_GLASS,
    @SettingMeta("appearance", "兼容面板宽比例", "旧版比例宽度", 'F', 0.3f, 1.0f)
    val panelWidthFraction: Float = 0.78f,
    @SettingMeta("appearance", "外观预设圆角", "预设卡片圆角 dp", 'I', 0f, 32f)
    val cardCornerRadiusDp: Int = 12,
    @SettingMeta("appearance", "外观卡片不透明度", "预设卡片透明度", 'F', 0f, 1f)
    val cardAlpha: Float = 0.85f,
    @SettingMeta("appearance", "外观预设间距", "预设卡片间距 dp", 'I', -24f, 32f)
    val cardSpacingDp: Int = 8,
    @SettingMeta("appearance", "外观模糊半径", "预设背景模糊半径", 'I', 0f, 60f)
    val backgroundBlurRadius: Int = 25,
    @SettingMeta("appearance", "外观背景压暗比", "背景压暗透明度", 'F', 0f, 1f)
    val backgroundDimAlpha: Float = 0.45f,
    @SettingMeta("appearance", "设置页主题色", "设置主界面强调色十六进制", 'H')
    val accentColorHex: String = "#2196F3",
    @SettingMeta("appearance", "应用图标列数", "兼容网格列数", 'I', 2f, 8f)
    val appGridColumns: Int = 4,
    @SettingMeta("appearance", "显示应用名称标签", "应用图标下方是否显示标题", 'B')
    val showAppLabels: Boolean = true,
    @SettingMeta("appearance", "个性化签名语", "首页/工具标语文本", 'S')
    val customMotto: String = "全局负一屏",
    @SettingMeta("appearance", "默认搜索引擎名", "兼容搜索名称", 'S')
    val searchEngineName: String = "Baidu",
    @SettingMeta("appearance", "自定义搜索 URL 模板", "兼容搜索地址模板（含 %s）", 'S')
    val searchEngineUrl: String = "https://www.baidu.com/s?wd=%s",
    @SettingMeta("appearance", "Material You 壁纸取色", "Android 12+ 设置界面随系统壁纸动态取色", 'B')
    val useDynamicColor: Boolean = false
)

/** 图标点击行为 */
@Serializable
enum class IconClickBehavior(val label: String) {
    OPEN_SETTINGS("进入设置界面"),
    OPEN_NOS("直接呼出负一屏")
}

/** 情景模式单项应用配置 */
@Immutable
@Serializable
data class ScenarioModeItem(
    val packageName: String,
    val appLabel: String,
    val volumePercent: Int = -1,
    val brightnessPercent: Int = -1,
    val enabled: Boolean = true,
    val targetPageId: String = "",
    val targetPodComponentId: String = "",
    val triggerProtection: com.example.globalminusone.data.policy.ScenarioTriggerProtection =
        com.example.globalminusone.data.policy.ScenarioTriggerProtection.NORMAL,
    val systemCondition: com.example.globalminusone.data.policy.ScenarioSystemCondition =
        com.example.globalminusone.data.policy.ScenarioSystemCondition.ANY
)

/** 电池电流单位模式（自动识别 OEM μA/mA 或手动指定） */
@Serializable
enum class BatteryCurrentUnitMode(val label: String) { AUTO("自动"), MICRO_AMP("μA"), MILLI_AMP("mA") }

/** 高级设置与扩展功能配置模型 */
@Immutable
@Serializable
data class AdvancedConfig(
    val notificationPreferences: NotificationPreferencesConfig = NotificationPreferencesConfig(),
    @SettingMeta("advanced", "桌面图标行为", "进设置或直接呼出负一屏", 'E', enumCode = "ICB")
    val iconClickBehavior: IconClickBehavior = IconClickBehavior.OPEN_SETTINGS,
    @SettingMeta("advanced", "横屏自动关闭面板", "切入横屏时收起面板", 'B')
    val autoCloseInLandscape: Boolean = true,
    @SettingMeta("advanced", "启动应用后关闭", "打开应用后自动收起面板", 'B')
    val autoCloseOnWidgetClick: Boolean = true,
    @SettingMeta("advanced", "开机自启服务", "系统重启后恢复常驻面板服务", 'B')
    val autoStartOnBoot: Boolean = true,
    @SettingMeta("advanced", "自由画布逻辑列数", "自由布局画布等分总列数", 'I', 8f, 64f)
    val gridColumns: Int = 32,
    @SettingMeta("advanced", "自由画布单位行高", "0=自动自适应，1..48 dp", 'I', 0f, 48f)
    val heightUnitDp: Int = 0,
    @SettingMeta("advanced", "布局锁定保护", "禁止编辑/拖动/增删卡片", 'B')
    val layoutLocked: Boolean = false,
    @SettingMeta("advanced", "设置界面深色模式", "控制设置界面的明暗外观", 'B')
    val settingsDarkMode: Boolean = false,
    @SettingMeta("advanced", "设置界面跟随系统", "设置界面随系统夜间变化", 'B')
    val settingsFollowSystemTheme: Boolean = false,
    @SettingMeta("advanced", "实验性 Root 开关", "允许已授权 Root 会话辅助", 'B', permission = "Root")
    val rootModeEnabled: Boolean = false,
    @SettingMeta("advanced", "打开设置检测无障碍", "进设置检测无障碍并提示自修", 'B')
    val autoJumpAccessibility: Boolean = true,
    @SettingMeta("advanced", "无障碍最高层级", "改用 ACCESSIBILITY_OVERLAY", 'B', permission = "无障碍")
    val highestOverlayLevel: Boolean = false,
    @SettingMeta("advanced", "全局应用黑名单", "在这些应用前台时禁用负一屏呼出", 'L')
    val blacklistPackages: Set<String> = emptySet(),
    @SettingMeta("advanced", "全局护眼暖色滤镜", "降低屏幕蓝光刺激", 'B')
    val eyeProtectionEnabled: Boolean = false,
    @SettingMeta("advanced", "全局护眼滤镜颜色", "护眼蒙层色值", 'C')
    val eyeProtectionColorHex: Long = 0x26FFB100,
    @SettingMeta("advanced", "自动复制验证码", "提取通知 4-8 位验证码", 'B', permission = "无障碍")
    val autoCopyVerificationCode: Boolean = false,
    val scenarioModes: List<ScenarioModeItem> = emptyList(),
    val screenAssistantConfig: ScreenAssistantConfig = ScreenAssistantConfig(),
    @SettingMeta("advanced", "唤出默认页模式", "记住上次页或锁定启动页", 'E', enumCode = "POP")
    val panelOpenPageMode: PanelOpenPageMode = PanelOpenPageMode.LAST_VISITED,
    @SettingMeta("advanced", "锁定启动页 ID", "LOCKED_PAGE 时的默认页", 'S', rangeOverride = "PageConfig.id")
    val lockedOpenPageId: String = "",
    @SettingMeta("advanced", "小部件安全模式", "停用所有 AppWidget 加载", 'B')
    val widgetSafeMode: Boolean = false,
    val customSpotlightPrefixes: List<CustomSpotlightPrefix> = emptyList(),
    @SettingMeta("advanced", "电量电流单位", "适配 μA/mA 电流读数", 'E', enumCode = "BCU")
    val batteryCurrentUnitMode: BatteryCurrentUnitMode = BatteryCurrentUnitMode.AUTO
)

/** 页面布局类型（0: 线性布局，1: 自由布局，2: 网格布局） */
@Serializable
enum class PageLayoutType(val code: Int, val label: String) {
    LINEAR(0, "线性布局"),
    FREE(1, "自由布局"),
    GRID(2, "网格布局")
}

/** 组件添加分类 */
@Serializable
enum class ComponentCategory(val label: String) {
    SWITCH("通知栏开关"),
    SYSTEM_ACTION("操作栏与按键"),
    SHORTCUT("快捷方式"),
    APP("应用"),
    CONTAINER("容器"),
    APP_DRAWER("应用抽屉"),
    RECENT_APPS("最近运行"),
    WIDGET("小部件"),
    SLIDER("亮度与音量条"),
    STATISTICS("电量与使用统计"),
    HITOKOTO("一言"),
    NOTE("便签与文字"),
    IMAGE("图片与魔方"),
    WEBSITE("网站与搜索"),
    FILES("文件浏览")
}

/**
 * 组件类型枚举（涵盖系统与桌面核心组件及布局参数）
 */
@Serializable
enum class ComponentType(
    val cnum: Int,
    val label: String,
    val category: ComponentCategory,
    val defaultW: Int,
    val defaultH: Int
) {
    // 通知栏开关类
    SWITCH_WIFI(18, "WiFi", ComponentCategory.SWITCH, 8, 6),
    SWITCH_BLUETOOTH(3, "蓝牙", ComponentCategory.SWITCH, 8, 6),
    SWITCH_TORCH(15, "手电筒", ComponentCategory.SWITCH, 8, 6),
    SWITCH_RINGER(17, "声音模式", ComponentCategory.SWITCH, 8, 6),
    SWITCH_MUTE(14, "静音", ComponentCategory.SWITCH, 8, 6),
    SWITCH_VIBRATE(11, "震动", ComponentCategory.SWITCH, 8, 6),
    SWITCH_AUTO_BRIGHTNESS(2, "自动亮度", ComponentCategory.SWITCH, 8, 6),
    SWITCH_AUTO_ROTATE(4, "自动旋转", ComponentCategory.SWITCH, 8, 6),
    SWITCH_KEEP_AWAKE(5, "屏幕常亮", ComponentCategory.SWITCH, 8, 6),
    SWITCH_LOCATION(7, "位置信息", ComponentCategory.SWITCH, 8, 6),
    SWITCH_HOTSPOT(8, "便携热点", ComponentCategory.SWITCH, 8, 6),
    SWITCH_NFC(13, "NFC", ComponentCategory.SWITCH, 8, 6),
    SWITCH_AIRPLANE(1, "飞行模式", ComponentCategory.SWITCH, 8, 6),
    SWITCH_EYE_CARE(6, "全局护眼", ComponentCategory.SWITCH, 8, 6),

    // 系统操作栏与按键类
    ACTION_LOCK(19, "锁屏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_HOME(20, "桌面", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_BACK(21, "返回", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_RECENTS(22, "最近任务", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_NOTIFICATIONS(23, "通知栏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_SPLIT_SCREEN(27, "分屏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_SCREENSHOT(28, "截屏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_VOICE_ASSIST(30, "语音助手", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_WECHAT_SCAN(31, "微信扫一扫", ComponentCategory.SYSTEM_ACTION, 8, 6),
    OPERATION_BAR(60, "操作栏", ComponentCategory.SYSTEM_ACTION, 32, 5),

    // 快捷方式与直达类
    CUSTOM_SHORTCUT(25, "快捷方式", ComponentCategory.SHORTCUT, 8, 6),
    SHELL_COMMAND(24, "Shell命令", ComponentCategory.SHORTCUT, 8, 6),
    STATIC_SHORTCUT(29, "静态快捷方式", ComponentCategory.SHORTCUT, 8, 6),

    // 应用与容器类
    APP_ICON(42, "应用", ComponentCategory.APP, 8, 7),
    CONTAINER_BOX(48, "容器", ComponentCategory.CONTAINER, 32, 12),
    FOLDER(64, "文件夹", ComponentCategory.CONTAINER, 8, 8),
    APP_DRAWER_CARD(43, "应用抽屉", ComponentCategory.APP_DRAWER, 32, 40),
    APP_KEYBOARD_LAUNCHER(68, "键盘快启", ComponentCategory.APP_DRAWER, 32, 34),
    RECENT_APPS_CARD(54, "最近运行", ComponentCategory.RECENT_APPS, 32, 8),

    // 桌面小部件
    APP_WIDGET(44, "小部件", ComponentCategory.WIDGET, 32, 14),

    // 调节滑条类
    BRIGHTNESS_BAR(46, "亮度条", ComponentCategory.SLIDER, 32, 5),
    VOLUME_BAR(58, "音量条", ComponentCategory.SLIDER, 32, 5),

    // 统计与硬件状态卡片类
    STAT_BATTERY_BAR(34, "剩余电量", ComponentCategory.STATISTICS, 10, 6),
    STAT_BATTERY_DETAIL(45, "电量详情", ComponentCategory.STATISTICS, 32, 9),
    STAT_RAM(36, "内存占用", ComponentCategory.STATISTICS, 11, 6),
    STAT_ROM(37, "存储占用", ComponentCategory.STATISTICS, 11, 6),
    STAT_UPTIME(33, "开机时间", ComponentCategory.STATISTICS, 16, 6),
    STAT_SCREEN_TIME(38, "使用统计", ComponentCategory.STATISTICS, 16, 6),
    STAT_APP_COUNT(32, "可启动应用", ComponentCategory.STATISTICS, 16, 6),
    STAT_NOTIF_COUNT(35, "通知统计", ComponentCategory.STATISTICS, 16, 6),
    STAT_DATA_TRAFFIC(39, "本次开机流量", ComponentCategory.STATISTICS, 16, 6),
    STAT_UNLOCK_COUNT(40, "今日解锁", ComponentCategory.STATISTICS, 16, 6),

    // 文本、一言、便签、图片、网站
    HITOKOTO_CARD(53, "一言", ComponentCategory.HITOKOTO, 32, 7),
    NOTE_CARD(52, "便签", ComponentCategory.NOTE, 32, 12),
    TEXT_LABEL(57, "文字", ComponentCategory.NOTE, 32, 5),
    CLIPBOARD_CARD(61, "剪贴板", ComponentCategory.NOTE, 32, 11),
    SINGLE_IMAGE(41, "图片", ComponentCategory.IMAGE, 16, 12),
    PHOTO_CUBE(50, "图片魔方", ComponentCategory.IMAGE, 16, 12),
    WEBSITE_LINK(59, "网站与搜索", ComponentCategory.WEBSITE, 32, 6),
    FILE_BROWSER(62, "文件浏览", ComponentCategory.FILES, 32, 8),
    FILE_SHORTCUT(63, "文件", ComponentCategory.FILES, 32, 7),
    ACTION_REGION_SCREENSHOT(65, "区域截屏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_SCREEN_ASSISTANT(66, "全局识屏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    ACTION_BREENO_TOUCH(67, "小布识屏", ComponentCategory.SYSTEM_ACTION, 8, 6),
    SUB_PANEL_ENTRY(69, "子面板", ComponentCategory.CONTAINER, 8, 8),
    CALCULATOR_CARD(70, "计算器", ComponentCategory.NOTE, 32, 16),
    COUNTDOWN_CARD(71, "倒计时", ComponentCategory.NOTE, 32, 11),
    QR_CODE_CARD(72, "二维码", ComponentCategory.NOTE, 32, 16),
    TRANSFER_STASH_CARD(73, "临时中转站", ComponentCategory.FILES, 32, 14),
    MEDIA_CONTROL_CARD(74, "媒体播控", ComponentCategory.SLIDER, 32, 12),
    CUSTOM_CARD(75, "自定义卡片", ComponentCategory.NOTE, 32, 12),
    AI_AGENT_CARD(76, "AI 管家", ComponentCategory.NOTE, 32, 10);

    companion object {
        fun fromCnum(cnum: Int): ComponentType? = values().firstOrNull { it.cnum == cnum }
    }
}

fun ComponentType.isContainerType(): Boolean = this == ComponentType.CONTAINER_BOX || this == ComponentType.FOLDER

@Serializable
enum class ContainerLayoutType { FREE, GRID }

@Serializable
enum class AppLaunchMode { NORMAL, FLOATING }

/**
 * 快捷方式项（通用实体）
 */
@Immutable
@Serializable
data class QuickActionItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val subtitle: String = "",
    val iconName: String = "bolt",
    val colorHex: String = "#2196F3",
    val intentUri: String,
    val packageName: String = "",
    // Optional folder-local dp geometry. Null preserves the original grid fallback.
    val xDp: Int? = null,
    val yDp: Int? = null,
    val wDp: Int? = null,
    val hDp: Int? = null,
    // 2D cell coordinates inside GRID containers (-1 uses sequential fallback).
    val gridCol: Int = -1,
    val gridRow: Int = -1
)

/**
 * 自由布局与线性布局通用组件实体
 */
@Immutable
@Serializable
data class ComponentItem(
    val id: String = UUID.randomUUID().toString(),
    val type: ComponentType,
    val title: String = type.label,
    val subtitle: String = "",
    val showTitle: Boolean = false,

    // 自由布局网格坐标与跨度（默认 32 列网格）
    val x: Int = 0,
    val y: Int = 0,
    val w: Int = type.defaultW,
    val h: Int = type.defaultH,

    // 组件样式
    val bgColorHex: Long? = null,
    val bgAlphaPercent: Int = -1,
    val textColorHex: Long? = null,
    val textAlphaPercent: Int = -1,
    val cornerRadiusDp: Int = -1,
    val rotationDeg: Int = 0,
    val paddingTopDp: Int = 6,
    val paddingBottomDp: Int = 6,
    val paddingLeftDp: Int = 8,
    val paddingRightDp: Int = 8,
    val marginTopDp: Int = 2,
    val marginBottomDp: Int = 2,
    val marginLeftDp: Int = 2,
    val marginRightDp: Int = 2,

    // 组件专用数据字段
    val packageName: String = "",
    val appLaunchMode: AppLaunchMode = AppLaunchMode.NORMAL,
    val orientation: ComponentOrientation = ComponentOrientation.AUTO,
    val intentUri: String = "",
    val markdownUri: String = "",
    val markdownFileTemplate: String = "",
    val markdownEntryTemplate: String = "",
    val iconName: String = "",
    val iconUri: String = "",
    val colorHex: Long = 0xFF2196F3,
    val textContent: String = "",
    val imageUri: String = "",
    val photoCubeUris: List<String> = emptyList(),
    val photoCubeIntervalSeconds: Int = 5,
    val widgetId: Int = -1,
    val containerActions: List<QuickActionItem> = emptyList(),
    // Real child cards. Legacy actions remain readable without a destructive migration.
    val containerComponents: List<ComponentItem> = emptyList(),
    val containerColumns: Int = 4,
    val containerCompact: Boolean = false,
    val containerLayout: ContainerLayoutType =
        if (type == ComponentType.FOLDER) ContainerLayoutType.GRID else ContainerLayoutType.FREE,
    // Zero preserves automatic sizing for configurations saved before these options existed.
    val containerPopupWidthDp: Int = 0,
    val containerPopupHeightDp: Int = 0,
    val containerItemSizeDp: Int = 0,
    val containerItemGapDp: Int = 0,
    // ROW_GAP_INHERIT (-999) inherits horizontal gap; -24..48 sets explicit vertical row gap in dp.
    val containerRowGapDp: Int = ROW_GAP_INHERIT,
    val containerItemPaddingVerticalDp: Int = 0,
    val containerIconLabelGapDp: Int = 2,
    // 网格布局占格跨度（0 表示按组件类型默认跨度，99 表示占满当前整行）
    val gridSpanX: Int = 0,
    val gridSpanY: Int = 0,
    // 网格布局显式 2D 单元格坐标（-1 表示自动顺位流式排列，>= 0 表示自由摆放到指定列/行）
    val gridCol: Int = -1,
    val gridRow: Int = -1,
    val autoHeight: Boolean = type in setOf(ComponentType.CONTAINER_BOX, ComponentType.OPERATION_BAR,
        ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT),
    // Actual rendered icon dp. Zero preserves legacy cell-size-derived appearance.
    val containerIconSizeDp: Int = 0,
    val subPanelId: String = "",
    val customCardId: String = "",
    val customCardPropsJson: String = ""
)

/**
 * 屏幕单页配置
 * 网格可自动推导列数，也可固定列数；新字段零值兼容旧配置。
 */
@Immutable
@Serializable
data class PageConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val layoutType: PageLayoutType = PageLayoutType.FREE,
    val bgColorHex: Long? = null,
    val bgImageUri: String = "",
    val bgImageAlpha: Float = 0.85f,
    val gridItemSizeDp: Int = 58,
    val gridItemGapDp: Int = 8,
    // ROW_GAP_INHERIT (-999) preserves effective horizontal gap; -24..48 sets explicit row gap in dp.
    val gridRowGapDp: Int = ROW_GAP_INHERIT,
    val components: List<ComponentItem> = emptyList(),
    val gridColumnCount: Int = 0,
    val gridIconSizeDp: Int = 0,
    // Panels reading order must not be changed by backfilling holes ahead of earlier cards.
    val gridFillGaps: Boolean = true,
    // Manual grid row count (0 = automatic) & adaptive shrink/grow row toggle.
    val gridRowCount: Int = 0,
    val gridAutoRows: Boolean = true,
    // Empty = belongs to main panel; non-empty = belongs to SubPanelConfig.id.
    val subPanelId: String = ""
)

/** 配置文件方案元数据 */
@Immutable
@Serializable
data class ConfigProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val author: String = "默认",
    val description: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val stateJson: String = ""
)

/** 待办事项 */
@Immutable
@Serializable
data class TodoItem(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/** 剪贴板记录 */
@Immutable
@Serializable
data class ClipboardRecord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val pinned: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

/** 组件方向样式：自动随宽高适配，或固定横排 / 竖排 */
@Serializable
enum class ComponentOrientation(val label: String) {
    AUTO("自动"),
    HORIZONTAL("横排"),
    VERTICAL("竖排")
}

/**
 * 绑定的小部件信息
 */
@Immutable
@Serializable
data class BoundWidgetInfo(
    val appWidgetId: Int,
    val providerPackage: String,
    val providerClass: String,
    val label: String,
    val heightDp: Int = 180
)

/**
 * 兼容旧版的卡片类型
 */
@Serializable
enum class CardType(val defaultTitle: String, val description: String) {
    HEADER_GLANCE("时间与搜索", "顶部时间、日期、一言与聚合搜索框"),
    QUICK_ACTIONS("快捷方式", "微信、支付宝等快捷方式与扫码"),
    SYSTEM_CONTROL("控制中心", "音量、屏幕亮度、手电筒、锁屏等快捷开关"),
    APP_GRID("常用应用", "常用应用网格"),
    TODO_NOTES("便签与待办", "记录便签与待办事项"),
    CLIPBOARD("剪贴板", "记录复制历史与常用短语"),
    SYSTEM_MONITOR("系统状态", "运行内存、存储空间与电池信息"),
    APP_WIDGET("桌面小部件", "嵌入桌面小部件"),
    CUSTOM_IMAGE("图片", "添加自定义图片")
}

/**
 * 兼容旧版的卡片配置
 */
@Immutable
@Serializable
data class CardConfig(
    val id: String = UUID.randomUUID().toString(),
    val type: CardType,
    val title: String = type.defaultTitle,
    val enabled: Boolean = true,
    val collapsed: Boolean = false,
    val order: Int = 0,
    val widgetId: Int? = null,
    val customImageUri: String? = null,
    val customImageHeightDp: Int = 200
)

@Immutable @Serializable
data class AppAppearanceOverride(val displayName: String = "", val iconUri: String = "")

@Immutable
@Serializable
data class GlobalMinusOneState(
    val schemaVersion: Int = CURRENT_STATE_SCHEMA_VERSION,
    val triggerConfig: TriggerConfig = TriggerConfig(),
    val triggerSpots: List<TriggerSpotConfig> = emptyList(),
    val suspensionBallConfig: SuspensionBallConfig = SuspensionBallConfig(),
    val themeConfig: ThemeConfig = ThemeConfig(),
    val advancedConfig: AdvancedConfig = AdvancedConfig(),
    val pages: List<PageConfig> = DefaultPresets.defaultPages(),
    val currentPageIndex: Int = 0,
    val editMode: Boolean = false,
    val selectedComponentId: String? = null,
    val profiles: List<ConfigProfile> = DefaultPresets.defaultProfiles(),
    val activeProfileId: String = "default",
    val favoriteApps: List<String> = emptyList(),
    val appAppearanceOverrides: Map<String, AppAppearanceOverride> = emptyMap(),
    val todos: List<TodoItem> = DefaultPresets.defaultTodos(),
    val clipboardHistory: List<ClipboardRecord> = DefaultPresets.defaultClipboard(),
    val fileBrowserConfig: FileBrowserConfig = FileBrowserConfig(),
    val boundWidgets: List<BoundWidgetInfo> = emptyList(),
    val subPanels: List<SubPanelConfig> = emptyList(),
    val subPanelLibrary: List<SubPanelTemplate> = emptyList(),
    val noteText: String = "在任意界面从屏幕边缘向内滑动即可呼出负一屏。",
    // 兼容旧版视图字段
    val appearanceConfig: AppearanceConfig = AppearanceConfig(),
    val cards: List<CardConfig> = DefaultPresets.defaultCards(),
    val quickActions: List<QuickActionItem> = DefaultPresets.defaultQuickActions()
)

private fun ComponentItem.migrateLegacyRowGaps(): ComponentItem = copy(
    containerRowGapDp = if (containerRowGapDp == -1) ROW_GAP_INHERIT else containerRowGapDp,
    containerComponents = containerComponents.map { it.migrateLegacyRowGaps() }
)

private fun PageConfig.migrateRowGaps(): PageConfig = copy(
    gridRowGapDp = if (gridRowGapDp == -1) ROW_GAP_INHERIT else gridRowGapDp,
    components = components.map { it.migrateLegacyRowGaps() })
/** Upgrades pre-v2 JSON states where `-1` meant inherit row gap to `ROW_GAP_INHERIT`. */
fun GlobalMinusOneState.migrateLegacyRowGapSentinels(): GlobalMinusOneState = copy(
    schemaVersion = CURRENT_STATE_SCHEMA_VERSION,
    pages = pages.map { it.migrateRowGaps() },
    subPanelLibrary = subPanelLibrary.map { it.copy(pages = it.pages.map { p -> p.migrateRowGaps() }) }
)
