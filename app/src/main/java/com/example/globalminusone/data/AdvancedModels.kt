package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.agent.SettingMeta
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import kotlinx.serialization.Serializable

/** 通知轻提示与白名单偏好配置 */
@Immutable
@Serializable
data class NotificationPreferencesConfig(
    val reminderEnabled: Boolean = false,
    val vibrate: Boolean = false,
    val autoJumpEnabled: Boolean = false,
    val allowedPackages: Set<String> = emptySet()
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
    val triggerProtection: ScenarioTriggerProtection = ScenarioTriggerProtection.NORMAL,
    val systemCondition: ScenarioSystemCondition = ScenarioSystemCondition.ANY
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
    // 兼容 state_json_v5 旧字段；运行时与 UI 均以 TriggerConfig.autoStartOnBoot 为唯一真相源，
    // 并在 TriggerConfig 更新时自动镜像同步。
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
    val privacyPolicyAcceptedVersion: Int = 0,
    val privacyPolicyAcceptedAtMs: Long = 0L,
    @SettingMeta("advanced", "小部件安全模式", "停用所有 AppWidget 加载", 'B')
    val widgetSafeMode: Boolean = false,
    val customSpotlightPrefixes: List<CustomSpotlightPrefix> = emptyList(),
    @SettingMeta("advanced", "电量电流单位", "适配 μA/mA 电流读数", 'E', enumCode = "BCU")
    val batteryCurrentUnitMode: BatteryCurrentUnitMode = BatteryCurrentUnitMode.AUTO
)
