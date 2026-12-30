package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.agent.SettingMeta
import com.example.globalminusone.data.policy.EdgeTriggerModeProfile
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import kotlinx.serialization.Serializable
import java.util.Locale

/** 触发方式 */
@Serializable
enum class TriggerWay(val label: String) {
    SLIDE("直接滑动"),
    SECOND_SLIDE("二次滑动"),
    SIDE_PULLDOWN("侧边下滑"),
    SUSPENSION_BALL("悬浮球"),
    NONE("无")
}

/** 触发位置 */
@Serializable
enum class TriggerPosition(val label: String) {
    LEFT("左侧"),
    RIGHT("右侧"),
    BOTH("左和右"),
    TOP("顶部"),
    BOTTOM("底部")
}

/** 面板呈现锚点 */
@Serializable
enum class PanelAnchor(val label: String) {
    LEFT("左侧滑出"),
    RIGHT("右侧滑出"),
    BOTTOM("底部上滑");

    fun toLegacyTriggerSide(fallback: TriggerSide = TriggerSide.LEFT): TriggerSide = when (this) {
        LEFT -> TriggerSide.LEFT
        RIGHT -> TriggerSide.RIGHT
        BOTTOM -> fallback
    }

    companion object {
        fun fromTriggerSide(side: TriggerSide): PanelAnchor = if (side == TriggerSide.RIGHT) RIGHT else LEFT
    }
}

/** 横屏触发行为策略 */
@Serializable
enum class LandscapeTriggerBehavior(val label: String) {
    HIDE("横屏隐藏"),
    SECOND_SLIDE("横屏二次滑动防误触"),
    ALLOW_DIRECT("横屏直接呼出"),
    CUSTOM_PER_SPOT("按呼出口单独设置")
}

/** 呼出方向 */
@Serializable
enum class ShowSideMode(val label: String) {
    FOLLOW_TRIGGER("跟随触发位置"),
    LEFT("总是从左边呼出"),
    RIGHT("总是从右边呼出"),
    BOTTOM("总是从底部上滑呼出")
}

/** 手势与按键动作定义 */
@Serializable
enum class GestureAction(val label: String) {
    NONE("无"),
    LEFT_OPEN_NOS("从左边呼出负一屏"),
    RIGHT_OPEN_NOS("从右边呼出负一屏"),
    BOTTOM_OPEN_NOS("从底部上滑呼出负一屏"),
    BACK("返回键"),
    HOME("返回桌面"),
    RECENT("最近任务"),
    LAST_APP("切换到上一个应用"),
    NOTIFICATION("下拉通知栏"),
    QUICK_SETTINGS("快捷设置面板"),
    LOCK("锁屏"),
    POWER("电源菜单"),
    SCREENSHOT("截屏"),
    REGION_SCREENSHOT("区域截屏"),
    SCREEN_ASSISTANT("全局识屏与翻译"),
    BREENO_TOUCH("小布识屏(ColorOS)"),
    AI_AGENT("唤起 AI 管家")
}

fun GestureAction.isOpenPanelAction(): Boolean =
    this == GestureAction.LEFT_OPEN_NOS ||
        this == GestureAction.RIGHT_OPEN_NOS ||
        this == GestureAction.BOTTOM_OPEN_NOS

/** 兼容旧版的触发侧枚举 */
@Serializable
enum class TriggerSide(val label: String) {
    LEFT("左侧"),
    RIGHT("右侧"),
    BOTH("左和右")
}

/** 兼容旧版的触发样式枚举 */
@Serializable
enum class TriggerStyle(val label: String) {
    EDGE_BAR("手势触发条"),
    FLOATING_BALL("悬浮球")
}

/** 触发设置配置模型 */
@Immutable
@Serializable
data class TriggerConfig(
    @SettingMeta("trigger", "悬浮常驻服务总开关", "控制边栏触发与面板总开关", 'B', permission = "悬浮窗")
    val serviceEnabled: Boolean = true,
    @SettingMeta("trigger", "唤出方式", "直滑/二次滑/侧下滑/悬浮球/无", 'E', enumCode = "TW")
    val triggerWay: TriggerWay = TriggerWay.SLIDE,
    @SettingMeta("trigger", "触发区位置", "左/右/双侧/顶部/底部边缘", 'E', enumCode = "TPO")
    val triggerPosition: TriggerPosition = TriggerPosition.LEFT,
    @SettingMeta("trigger", "面板呼出方向", "跟随触发侧或固定左/右侧", 'E', enumCode = "SSM")
    val defaultShowSide: ShowSideMode = ShowSideMode.FOLLOW_TRIGGER,
    @SettingMeta("trigger", "侧滑热区宽度百分比", "触发条占用屏幕宽度的百分比", 'I', 1f, 20f)
    val touchWidthPercent: Int = 3,
    @SettingMeta("trigger", "触发条高度百分比", "触发条占屏幕高度的百分比", 'I', 5f, 100f)
    val touchHeightPercent: Int = 15,
    @SettingMeta("trigger", "触发条垂直偏移", "0为顶部，100为底部", 'I', 0f, 100f)
    val touchOffsetPercent: Int = 70,
    @SettingMeta("trigger", "显示可见触发条", "是否显示半透明边缘热区线", 'B')
    val touchVisible: Boolean = true,
    @SettingMeta("trigger", "触发条透明度", "可见边缘触发条的不透明度", 'F', 0.05f, 1f)
    val touchAlpha: Float = 0.45f,
    @SettingMeta("trigger", "触发条指示颜色", "可见边缘触发条的颜色", 'C')
    val touchColorHex: Long = 0xFFDFDFDD,
    @SettingMeta("trigger", "触发震动反馈", "滑动成功唤出或触发手势震动", 'B')
    val vibrate: Boolean = true,
    @SettingMeta("trigger", "跟随系统触感", "使用系统标准触觉反馈", 'B')
    val useSystemVibrate: Boolean = false,
    @SettingMeta("trigger", "输入法避让", "键盘弹出时隐藏或抬升触发条", 'B')
    val avoidInputMethod: Boolean = true,
    @SettingMeta("trigger", "最小滑动判定距离", "防止轻触误触发的滑动 dp", 'I', 16f, 160f)
    val minimumSwipeDistanceDp: Int = 48,
    @SettingMeta("trigger", "二次滑出等待时间窗", "二次滑出模式有效等待毫秒", 'I', 400f, 4000f)
    val secondSlideTimeoutMs: Int = 1200,
    @SettingMeta("trigger", "侧边下滑水平距边距", "-1自动避让系统返回区或0..160 dp", 'I', -1f, 160f)
    val sidePullHorizontalOffsetDp: Int = -1,
    @SettingMeta("trigger", "触发条单击动作", "边栏热区单击动作", 'E', enumCode = "GA")
    val singleTapAction: GestureAction = GestureAction.NONE,
    @SettingMeta("trigger", "触发条双击动作", "边栏热区双击动作", 'E', enumCode = "GA")
    val doubleTapAction: GestureAction = GestureAction.NONE,
    @SettingMeta("trigger", "触发条长按动作", "边栏热区长按动作", 'E', enumCode = "GA")
    val longPressAction: GestureAction = GestureAction.NONE,
    @SettingMeta("trigger", "触发条上滑动作", "向上滑动触发动作", 'E', enumCode = "GA")
    val swipeUpAction: GestureAction = GestureAction.NONE,
    @SettingMeta("trigger", "触发条下滑动作", "向下滑动触发动作", 'E', enumCode = "GA")
    val swipeDownAction: GestureAction = GestureAction.NONE,
    @SettingMeta("trigger", "触发条左滑动作", "向左滑动触发动作", 'E', enumCode = "GA")
    val swipeLeftAction: GestureAction = GestureAction.RIGHT_OPEN_NOS,
    @SettingMeta("trigger", "触发条右滑动作", "向右滑动触发动作", 'E', enumCode = "GA")
    val swipeRightAction: GestureAction = GestureAction.LEFT_OPEN_NOS,
    val tempDisabledUntilMs: Long = 0L,
    // 以下 10 个字段仅用于旧版 state_json_v5 序列化/反序列化兼容；运行期读写规范字段并由 syncLegacyMirrors 派生。
    val enabled: Boolean = serviceEnabled,
    val side: TriggerSide = triggerPosition.toLegacyTriggerSide(),
    val style: TriggerStyle = triggerWay.toLegacyTriggerStyle(),
    val verticalPositionPercent: Float = touchOffsetPercent / 100f,
    val heightDp: Int = 140,
    val widthDp: Int = 10,
    val indicatorAlpha: Float = touchAlpha,
    val indicatorColorHex: String = "#DFDFDD",
    val vibrateOnTrigger: Boolean = vibrate,
    @SettingMeta("trigger", "横屏隐藏触发区", "横屏全屏游戏/视频时自动屏蔽侧边热区", 'B')
    val hideInLandscape: Boolean = true,
    @SettingMeta(
        "trigger",
        "横屏触发策略",
        "手机横屏时热区行为（隐藏/二次滑动防误触/直接呼出/按呼出口设置）",
        'E',
        enumCode = "LTB",
        searchId = "trigger_landscape_behavior",
        searchTarget = "OPERATION",
        searchGroup = "反馈与避让",
        searchCategory = "呼出方式",
        searchSubtitle = "手机横屏隐藏、二次滑动防误触或直接呼出",
        searchKeywords = "横屏;隐藏;二次滑动;防误触;游戏;视频"
    )
    val landscapeBehavior: LandscapeTriggerBehavior? = null,
    @SettingMeta("trigger", "开机自启动常驻服务", "重启/更新后自动恢复悬浮窗", 'B')
    val autoStartOnBoot: Boolean = true,
    // 兼容 state_json_v5 旧字段；运行时与 UI 均以 AdvancedConfig.blacklistPackages 为唯一真相源，
    // 并在 AdvancedConfig 更新及解码时自动镜像同步。
    val blacklistPackages: List<String> = emptyList(),
    val modeProfiles: Map<String, EdgeTriggerModeProfile> = emptyMap()
) {
    fun isTempDisabled(now: Long = System.currentTimeMillis()): Boolean = tempDisabledUntilMs > now

    fun resolvedLandscapeBehavior(): LandscapeTriggerBehavior =
        landscapeBehavior ?: if (hideInLandscape) LandscapeTriggerBehavior.HIDE else LandscapeTriggerBehavior.ALLOW_DIRECT

    fun withPosition(newPosition: TriggerPosition): TriggerConfig = when (newPosition) {
        TriggerPosition.BOTTOM -> copy(
            triggerPosition = newPosition,
            swipeUpAction = if (swipeUpAction == GestureAction.NONE) GestureAction.BOTTOM_OPEN_NOS else swipeUpAction,
            touchOffsetPercent = if (triggerPosition != TriggerPosition.BOTTOM && touchOffsetPercent in 25..75) {
                85
            } else {
                touchOffsetPercent
            }
        )
        else -> copy(triggerPosition = newPosition)
    }.syncLegacyMirrors()

    fun withTouchGeometry(
        offsetPercent: Int = touchOffsetPercent,
        heightPercent: Int = touchHeightPercent,
        widthPercent: Int = touchWidthPercent
    ): TriggerConfig = copy(
        touchOffsetPercent = offsetPercent.coerceIn(0, 100),
        touchHeightPercent = heightPercent.coerceIn(5, 100),
        touchWidthPercent = widthPercent.coerceIn(1, 20)
    ).syncLegacyMirrors()

    fun syncLegacyMirrors(): TriggerConfig = copy(
        enabled = serviceEnabled,
        side = triggerPosition.toLegacyTriggerSide(),
        style = triggerWay.toLegacyTriggerStyle(),
        verticalPositionPercent = touchOffsetPercent / 100f,
        indicatorAlpha = touchAlpha,
        indicatorColorHex = String.format(Locale.ROOT, "#%06X", touchColorHex and 0xFFFFFFL),
        vibrateOnTrigger = vibrate,
        hideInLandscape = landscapeBehavior?.let { it == LandscapeTriggerBehavior.HIDE } ?: hideInLandscape
    )
}

private fun TriggerPosition.toLegacyTriggerSide(): TriggerSide = when (this) {
    TriggerPosition.RIGHT -> TriggerSide.RIGHT
    TriggerPosition.BOTH -> TriggerSide.BOTH
    TriggerPosition.LEFT, TriggerPosition.TOP, TriggerPosition.BOTTOM -> TriggerSide.LEFT
}

private fun TriggerWay.toLegacyTriggerStyle(): TriggerStyle = when (this) {
    TriggerWay.SUSPENSION_BALL -> TriggerStyle.FLOATING_BALL
    else -> TriggerStyle.EDGE_BAR
}

/** 悬浮球设置配置模型 */
@Immutable
@Serializable
data class SuspensionBallConfig(
    @SettingMeta("ball", "悬浮球半径 dp", "悬浮球大小半径", 'I', 12f, 44f)
    val radiusDp: Int = 22,
    @SettingMeta("ball", "悬浮球默认透明度", "未隐退时悬浮球不透明度", 'F', 0.15f, 1f)
    val alpha: Float = 0.75f,
    @SettingMeta("ball", "呼吸动画模式", "启用呼吸灯/透明度脉冲效果", 'B')
    val breatheMode: Boolean = false,
    @SettingMeta("ball", "自动隐退时间(秒)", "0=永不隐退，>0为空闲秒数", 'I', 0f, 30f)
    val autoFadeSeconds: Int = 3,
    @SettingMeta("ball", "无障碍模拟鼠标", "拖控屏幕虚拟光标点击/滑动", 'B', permission = "无障碍")
    val mouseMode: Boolean = false,
    @SettingMeta("ball", "悬浮球水平位置比", "屏幕宽度百分比坐标", 'F', 0.02f, 0.98f)
    val posXPercent: Float = 0.92f,
    @SettingMeta("ball", "悬浮球垂直位置比", "屏幕高度百分比坐标", 'F', 0.02f, 0.98f)
    val posYPercent: Float = 0.65f,
    @SettingMeta("ball", "悬浮球单击动作", "悬浮球单击执行动作", 'E', enumCode = "GA")
    val singleTapAction: GestureAction = GestureAction.LEFT_OPEN_NOS,
    @SettingMeta("ball", "悬浮球双击动作", "悬浮球双击执行动作", 'E', enumCode = "GA")
    val doubleTapAction: GestureAction = GestureAction.NONE,
    @SettingMeta("ball", "悬浮球长按动作", "悬浮球长按执行动作", 'E', enumCode = "GA")
    val longPressAction: GestureAction = GestureAction.NONE,
    @SettingMeta("ball", "悬浮球上滑动作", "悬浮球上滑执行动作", 'E', enumCode = "GA")
    val swipeUpAction: GestureAction = GestureAction.NONE,
    @SettingMeta("ball", "悬浮球下滑动作", "悬浮球下滑执行动作", 'E', enumCode = "GA")
    val swipeDownAction: GestureAction = GestureAction.NONE,
    @SettingMeta("ball", "悬浮球左滑动作", "悬浮球左滑执行动作", 'E', enumCode = "GA")
    val swipeLeftAction: GestureAction = GestureAction.NONE,
    @SettingMeta("ball", "悬浮球右滑动作", "悬浮球右滑执行动作", 'E', enumCode = "GA")
    val swipeRightAction: GestureAction = GestureAction.NONE,
    @SettingMeta("ball", "自动吸附边缘", "松手自动吸回左或右边缘", 'B')
    val snapToEdge: Boolean = false,
    @SettingMeta("ball", "显示球内图标", "是否在悬浮球中心绘制应用图标", 'B')
    val showIcon: Boolean = false,
    @SettingMeta("ball", "呼吸周期(秒)", "呼吸动画一次起伏秒数", 'I', 1f, 10f)
    val breatheFrequencySeconds: Int = 2,
    @SettingMeta("ball", "鼠标移动速度", "虚指针速度档位或名称", 'S', rangeOverride = "慢/一般/快")
    val mouseSpeed: String = "一般",
    @SettingMeta("ball", "鼠标触控映射比例", "悬浮球与屏幕指针位移放大比例", 'I', 10f, 120f)
    val mouseRange: Int = 40,
    @SettingMeta("ball", "悬浮球呼出方向", "点击悬浮球时面板弹出侧", 'E', enumCode = "SSM")
    val defaultShowSide: ShowSideMode = ShowSideMode.FOLLOW_TRIGGER,
    @SettingMeta("ball", "悬浮球独立震动", "操作悬浮球时震动反馈", 'B')
    val vibrate: Boolean = true,
    @SettingMeta("ball", "悬浮球跟随系统触感", "使用系统触觉反馈", 'B')
    val useSystemVibrate: Boolean = false,
    @SettingMeta("ball", "悬浮球防误触交互模式", "标准或极简防误触模式", 'E', enumCode = "SBI")
    val interactionMode: SuspensionBallInteractionMode = SuspensionBallInteractionMode.SIMPLE_TAP,
    @SettingMeta("ball", "锁定悬浮球位置", "禁止拖动改变悬浮球坐标", 'B')
    val positionLocked: Boolean = false
)

/** 全局识屏 OCR 识别引擎选项（Shizuku + Root 原生引擎 / 无障碍节点树 / 视觉大模型 / 自定义 HTTP） */
@Serializable
enum class ScreenOcrEngine(val label: String, val description: String) {
    AUTO(
        "智能优先 (推荐)",
        "优先结合无障碍界面树与 Shizuku / Root 本地原生 OCR，按需补充视觉大模型"
    ),
    // Keep legacy enum names so existing state_json_v5 backups decode cleanly.
    MLKIT_UNBUNDLED(
        "已并入本地原生 OCR",
        "已统一切换至 Shizuku / Root 本地原生 PP-OCR 推理链路"
    ),
    PPOCR_ONNX(
        "百度系 PP-OCR（本地原生加速）",
        "使用本地下载的 PP-OCRv6 / v5 模型，通过 Root 或 Shizuku 原生引擎高速识别"
    ),
    ACCESSIBILITY_TREE(
        "无障碍界面树 (纯离线零模型)",
        "无需下载任何模型，直接提取当前界面原生控件文字与精确位置（不适用于图片内文字）"
    ),
    VISION_LLM(
        "视觉大模型 OCR (需配置 API)",
        "上传屏幕或框选区域给多模态大模型识别文字与边界坐标，适合复杂图片与手写体"
    ),
    CUSTOM_HTTP_OCR(
        "自定义 HTTP OCR 接口",
        "接入局域网自建的 RapidOCR / Umi-OCR 或云端 HTTP JSON 识别服务"
    ),
    PPOCR_WASM(
        "本地离线原生 OCR（PP-OCR）",
        "通过 Root 或 Shizuku 原生常驻引擎运行本地 PP-OCRv6 / v5 及自定义 ONNX 模型"
    );

    fun isInstallFreeEngine(): Boolean =
        this == PPOCR_WASM || this == PPOCR_ONNX || this == MLKIT_UNBUNDLED

    companion object {
        val selectableEntries: List<ScreenOcrEngine>
            get() = listOf(AUTO, PPOCR_WASM, ACCESSIBILITY_TREE, VISION_LLM, CUSTOM_HTTP_OCR)
    }
}

/** 识屏翻译引擎选项 */
@Serializable
enum class ScreenTranslateEngine(val label: String, val description: String) {
    TRADITIONAL_FREE(
        "传统免费翻译引擎",
        "内置 Bing 网页 / Google 网页 / MyMemory / 自定义 LibreTranslate 等引擎"
    ),
    BILIBILI_INDEX(
        "B站免费 Index-Translate",
        "哔哩哔哩开放免费神经翻译接口 (Index-Translate-35B-A3B)，无需 API Key"
    ),
    LLM_API(
        "大语言模型 API 翻译",
        "调用 OpenAI 兼容接口（支持 DeepSeek 等）批量理解上下文并原位替换"
    ),
    OFFLINE_LEXICON(
        "本地离线词库",
        "使用软件内按需下载或导入的离线词典包进行纯离线快速翻译"
    )
}

/** 传统免费翻译源选项 */
@Serializable
enum class TraditionalTranslateProvider(val label: String) {
    AUTO("自动切换 (Bing 优先，失败自动回退)"),
    BING_WEB("微软 Bing 翻译"),
    GOOGLE_WEB("Google 网页翻译"),
    MY_MEMORY("MyMemory 公开词句翻译"),
    CUSTOM_LIBRE("自定义 LibreTranslate / HTTP 接口")
}

/** 全局识屏与翻译配置（API 密钥单独保存在本地隐私偏好，不写入可分享配置码） */
@Immutable
@Serializable
data class ScreenAssistantConfig(
    @SettingMeta("screen_assistant", "识屏 OCR 引擎", "默认识屏方案", 'E', enumCode = "SOE")
    val ocrEngine: ScreenOcrEngine = ScreenOcrEngine.AUTO,
    @SettingMeta("screen_assistant", "离线 PP-OCR 语言包", "多语种离线模型标识", 'S')
    val ppOcrLangPack: String = "ch_v5",
    @SettingMeta("screen_assistant", "识屏翻译引擎", "内置/B站/LLM/词库", 'E', enumCode = "STE")
    val translateEngine: ScreenTranslateEngine = ScreenTranslateEngine.TRADITIONAL_FREE,
    @SettingMeta("screen_assistant", "传统翻译源", "Bing/Google/Libre", 'E', enumCode = "TTP")
    val traditionalProvider: TraditionalTranslateProvider = TraditionalTranslateProvider.AUTO,
    @SettingMeta("screen_assistant", "默认目标翻译语言", "BCP-47 语言代码", 'N', rangeOverride = "zh-CN/en/ja")
    val targetLanguage: String = "zh-CN",
    @SettingMeta("screen_assistant", "自定义 LibreTranslate URL", "自建传统翻译地址", 'S')
    val traditionalCustomUrl: String = "",
    val llmBaseUrl: String = "https://api.openai.com/v1",
    val llmModel: String = "gpt-4o-mini",
    val visionLlmBaseUrl: String = "https://api.openai.com/v1",
    val visionLlmModel: String = "gpt-4o-mini",
    @SettingMeta("screen_assistant", "自定义 HTTP OCR URL", "局域网或自建 OCR 地址", 'S')
    val customOcrUrl: String = "",
    /** Legacy v5 deserialization slot; Breeno and built-in Screen Assistant stay strictly independent. */
    val breenoAutoFallbackToBuiltin: Boolean = false,
    @SettingMeta("screen_assistant", "特权拉起小布", "优先特权触发小布磁贴", 'B', permission = "Shizuku/Root")
    val breenoUsePrivilegedShell: Boolean = false,
    @SettingMeta("screen_assistant", "Shizuku/Root 原画截屏", "特权截屏避免受保护页黑屏", 'B', permission = "Shizuku/Root")
    val usePrivilegedCapture: Boolean = false,
    @SettingMeta("screen_assistant", "智能提取子图", "识屏提取图内独立图标/照片", 'B')
    val extractSubImagesEnabled: Boolean = true,
    @SettingMeta("screen_assistant", "LSPosed 视图抽取", "配合模块直接抽取受保护层图片与文本", 'B')
    val lsposedViewCaptureEnabled: Boolean = false,
    @SettingMeta("screen_assistant", "当前离线词库 ID", "当前生效的双语词典标识", 'R')
    val activeLexiconId: String = "",
    @SettingMeta("screen_assistant", "当前离线词库名称", "当前生效的双语词典显示名", 'R')
    val activeLexiconName: String = "",
    @SettingMeta("screen_assistant", "离线运行时扩展包 ID", "免安装离线 OCR 扩展包选择", 'S')
    val wasmOcrPackId: String = "ch_v5",
    val fabXFraction: Float = 0.88f,
    val fabYFraction: Float = 0.62f
)
