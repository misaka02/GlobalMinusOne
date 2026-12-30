package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.agent.SettingMeta
import kotlinx.serialization.Serializable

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

const val PANEL_WIDTH_PERCENT_MIN = 30
const val PANEL_WIDTH_PERCENT_MAX = 100
const val PANEL_HEIGHT_PERCENT_MIN = 30
const val PANEL_HEIGHT_PERCENT_MAX = 100
const val PANEL_HORIZONTAL_OFFSET_PERCENT_MIN = 0
const val PANEL_HORIZONTAL_OFFSET_PERCENT_MAX = 100
const val PANEL_VERTICAL_POSITION_PERCENT_MIN = 0
const val PANEL_VERTICAL_POSITION_PERCENT_MAX = 100
const val PANEL_EDGE_MARGIN_PERCENT_MIN = 0
const val PANEL_EDGE_MARGIN_PERCENT_MAX = 15
const val DOCK_CORNER_RADIUS_DP_MAX = 28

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
        panelWidthPercent = panelWidthPercent.coerceIn(PANEL_WIDTH_PERCENT_MIN, PANEL_WIDTH_PERCENT_MAX),
        panelHeightPercent = panelHeightPercent.coerceIn(PANEL_HEIGHT_PERCENT_MIN, PANEL_HEIGHT_PERCENT_MAX),
        panelHorizontalOffsetPercent = panelHorizontalOffsetPercent.coerceIn(
            PANEL_HORIZONTAL_OFFSET_PERCENT_MIN,
            PANEL_HORIZONTAL_OFFSET_PERCENT_MAX
        ),
        panelVerticalPositionPercent = panelVerticalPositionPercent.coerceIn(
            PANEL_VERTICAL_POSITION_PERCENT_MIN,
            PANEL_VERTICAL_POSITION_PERCENT_MAX
        ),
        edgeMarginPercent = edgeMarginPercent.coerceIn(PANEL_EDGE_MARGIN_PERCENT_MIN, PANEL_EDGE_MARGIN_PERCENT_MAX)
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
    @SettingMeta("theme", "水平边缘偏移", "面板距离滑出侧边缘的间距", 'I', 0f, 100f)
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
    @SettingMeta("theme", "底部工具栏圆角", "底部 Dock 圆角 dp", 'I', 0f, 28f)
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
    /**
     * `state_json_v5` 兼容壁纸保留槽位（参与配置序列化与 `NativeBackupCodec` 资产映射；
     * 当前面板画布统一走颜色/模糊底框链路，不直接渲染壁纸位图）。
     */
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
