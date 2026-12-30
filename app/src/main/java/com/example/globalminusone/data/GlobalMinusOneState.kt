package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.DefaultPresets
import com.example.globalminusone.data.policy.TriggerSpotConfig
import kotlinx.serialization.Serializable

const val CURRENT_STATE_SCHEMA_VERSION = 2

/**
 * 全局负一屏 `state_json_v5` 顶层持久化状态根模型。
 *
 * 严禁修改字段名、顺序语义、类型或默认值，以确保跨版本配置与备份 100% 线格式兼容。
 */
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
    components = components.map { it.migrateLegacyRowGaps() }
)

/** Upgrades pre-v2 JSON states where `-1` meant inherit row gap to `ROW_GAP_INHERIT`. */
fun GlobalMinusOneState.migrateLegacyRowGapSentinels(): GlobalMinusOneState = copy(
    schemaVersion = CURRENT_STATE_SCHEMA_VERSION,
    pages = pages.map { it.migrateRowGaps() },
    subPanelLibrary = subPanelLibrary.map { it.copy(pages = it.pages.map { p -> p.migrateRowGaps() }) }
)
