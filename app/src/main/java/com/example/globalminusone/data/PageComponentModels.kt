package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.UUID

/** Sentinel meaning row gap inherits the horizontal item gap. */
const val ROW_GAP_INHERIT = -999
const val MIN_GRID_GAP_DP = -24
const val MAX_GRID_GAP_DP = 48
const val MIN_CARD_SPACING_DP = -24
const val MAX_CARD_SPACING_DP = 32
const val MIN_ICON_LABEL_GAP_DP = -16
const val MAX_ICON_LABEL_GAP_DP = 48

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
        fun fromCnum(cnum: Int): ComponentType? = entries.firstOrNull { it.cnum == cnum }
    }
}

fun ComponentType.isContainerType(): Boolean = this == ComponentType.CONTAINER_BOX || this == ComponentType.FOLDER

@Serializable
enum class ContainerLayoutType { FREE, GRID }

@Serializable
enum class AppLaunchMode { NORMAL, FLOATING }

/** 组件方向样式：自动随宽高适配，或固定横排 / 竖排 */
@Serializable
enum class ComponentOrientation(val label: String) {
    AUTO("自动"),
    HORIZONTAL("横排"),
    VERTICAL("竖排")
}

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
 * 自由布局、网格布局与线性布局通用组件实体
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
    val autoHeight: Boolean = type in setOf(
        ComponentType.CONTAINER_BOX,
        ComponentType.OPERATION_BAR,
        ComponentType.APP_ICON,
        ComponentType.CUSTOM_SHORTCUT,
        ComponentType.STATIC_SHORTCUT
    ),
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
    /**
     * `state_json_v5` 兼容保留槽位：
     * - [bgColorHex]：非空时由 `ThemeStyleResolver.resolvePageStyle` 作为 Level 3 单页底色上下文消费（默认 `null` 透明继承面板底框）。
     * - [bgImageUri] / [bgImageAlpha]：兼容壁纸保留槽位，参与 `state_json_v5` 序列化与 `NativeBackupCodec` 资产映射，当前面板画布不直接渲染。
     */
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
