package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.agent.SettingMeta
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 兼容旧版 `state_json_v5` 序列化格式的遗留外观与卡片模型。
 *
 * 除 `AppearanceConfig.useDynamicColor`、`customMotto` 与 `searchEngineUrl` 仍作为现行回退读取外，
 * 其余字段仅作备份/旧配置反序列化兼容壳，禁止修改字段名、类型或默认值。
 */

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
