package com.example.globalminusone.data.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class AgentToolSpec(
    val name: String,
    val tier: AgentSafetyTier,
    val description: String,
    val parametersSchema: JsonObject
)

/**
 * Strict self-only tool allowlist for GlobalMinusOne Self-Agent.
 * Shell, Root, Shizuku, external storage/SAF, third-party app automation, and plaintext secret readers are strictly excluded.
 */
internal object AgentToolRegistry {
    const val TOOL_GET_HEALTH = "get_runtime_health"
    const val TOOL_QUERY_LOGS = "query_runtime_logs"
    const val TOOL_INSPECT_PANEL = "inspect_panel_structure"
    const val TOOL_INSPECT_ALL_SETTINGS = "inspect_all_settings"
    const val TOOL_LOOKUP_CATALOG = "lookup_app_catalog"
    const val TOOL_INSPECT_CONTENT = "inspect_workspace_content"
    const val TOOL_GET_LATEST_CAPTURE = "get_latest_screen_capture"
    const val TOOL_SEARCH_APPS = "search_installed_apps"
    const val TOOL_MANAGE_CONTENT = "manage_workspace_content"
    const val TOOL_UPDATE_LAYOUT = "update_panel_layout_and_cards"
    const val TOOL_UPDATE_SETTINGS = "update_app_settings"
    const val TOOL_MANAGE_SCENARIO = "manage_scenario_rules"
    const val TOOL_BUILD_CUSTOM_CARD = "build_or_repair_custom_card"
    const val TOOL_INVOKE_FEATURE = "invoke_self_feature"
    const val TOOL_DELETE_ITEM = "delete_panel_item_or_page"
    const val TOOL_APPLY_PROFILE = "apply_config_profile"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val fallbackJsonFenceRegex = Regex("""```json\s*\r?\n(.*?)```""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    val specs: List<AgentToolSpec> = listOf(
        spec(TOOL_GET_HEALTH, AgentSafetyTier.READ_ONLY, "读取存活状态、悬浮窗、权限、内存、同步与卡片异常计数", objSchema(emptyMap(), emptyList())),
        spec(
            TOOL_QUERY_LOGS, AgentSafetyTier.READ_ONLY, "按级别/模块查运行日志与崩溃快照",
            objSchema(
                mapOf(
                    "level" to strProp("INFO/WARN/ERROR"),
                    "category" to strProp("OVERLAY/STORAGE/CUSTOM_CARD/WEBDAV/SCENARIO/OCR/AI_AGENT/CRASH"),
                    "limit" to intProp("1..100，默认30")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_INSPECT_PANEL, AgentSafetyTier.READ_ONLY,
            "读取页面1-based视觉网格(visualGridRows/posText)、可用宽度、列数与容器子卡",
            objSchema(
                mapOf(
                    "pageIndex" to intProp("0-based页码"),
                    "subPanelId" to strProp("子面板ID"),
                    "includeChildren" to boolProp("展开容器子卡，默认true"),
                    "offset" to intProp("分页偏移，默认0"),
                    "limit" to intProp("1..120，默认60")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_INSPECT_ALL_SETTINGS, AgentSafetyTier.READ_ONLY,
            "读取分区设置、方案、情景与卡片源码（脱敏）",
            objSchema(
                mapOf(
                    "section" to strProp(
                        "all/theme/trigger/ball/advanced/screen_assistant/" +
                            "scenarios/profiles/sub_panels/webdav/browser/custom_cards"
                    ),
                    "targetId" to strProp("custom_cards可选卡片ID")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_LOOKUP_CATALOG, AgentSafetyTier.READ_ONLY,
            "查内置枚举/手势/设置字典/路由/卡片SDK",
            objSchema(
                mapOf(
                    "topic" to strProp("component_types/gesture_actions/settings_dictionary/settings_routes/custom_card_sdk"),
                    "query" to strProp("关键字过滤")
                ),
                listOf("topic")
            )
        ),
        spec(
            TOOL_INSPECT_CONTENT, AgentSafetyTier.READ_ONLY, "查已授权待办/便签/剪贴板/中转站",
            objSchema(mapOf("scope" to strProp("all/todos/note/clipboard/stash")), emptyList())
        ),
        spec(TOOL_GET_LATEST_CAPTURE, AgentSafetyTier.READ_ONLY, "读最近识屏/截屏文字与元数据", objSchema(emptyMap(), emptyList())),
        spec(
            TOOL_SEARCH_APPS, AgentSafetyTier.READ_ONLY, "搜索手机已安装应用名称与精确包名(添加APP_ICON或情景规则前先查)",
            objSchema(
                mapOf(
                    "query" to strProp("应用名或包名关键字，空则返回常用列表"),
                    "limit" to intProp("1..60，默认30")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_MANAGE_CONTENT, AgentSafetyTier.WRITE_CONFIRM, "改待办、便签或清未置顶剪贴板/中转站",
            objSchema(
                mapOf(
                    "operation" to strProp("add_todo/toggle_todo/delete_todo/set_note/append_note/clear_unpinned"),
                    "text" to strProp("内容或正文"),
                    "todoId" to strProp("toggle_todo/delete_todo待办ID")
                ),
                listOf("operation")
            )
        ),
        spec(
            TOOL_UPDATE_LAYOUT, AgentSafetyTier.WRITE_CONFIRM,
            "编辑页面、子面板、卡片布局与样式",
            objSchema(
                mapOf(
                    "operation" to strProp(
                        "add_card/update_card/batch_update_cards/reorder_card/delete_card/move_card/add_page/update_page/" +
                            "reorder_page/add_sub_panel/update_sub_panel/update_theme/update_trigger"
                    ),
                    "pageIndex" to intProp("0-based页码，默认当前页"),
                    "cardId" to strProp("卡片ID(update_card/reorder_card/delete_card/move_card必填)"),
                    "cardIds" to buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject { put("type", "string") })
                        put("description", "batch_update_cards批量目标卡片ID列表")
                    },
                    "targetIndex" to intProp("reorder_card页内目标序号(0起)"),
                    "containerId" to strProp("目标容器ID"),
                    "targetPageIndex" to intProp("move_card/reorder_page目标页(0起)"),
                    "targetContainerId" to strProp("move_card目标容器ID"),
                    "direction" to strProp("reorder_page方向 LEFT/RIGHT"),
                    "packageName" to strProp("APP_ICON应用包名"),
                    "appLaunchMode" to strProp("APP_ICON打开方式 NORMAL(普通)/FLOATING(面板小窗)"),
                    "componentType" to strProp("ComponentType枚举如APP_ICON/NOTE_CARD/VOLUME_BAR/TRANSFER_STASH_CARD"),
                    "title" to strProp("标题/名称"),
                    "layoutType" to strProp("LINEAR/FREE/GRID"),
                    "subPanelId" to strProp("子面板ID"),
                    "gridColumns" to intProp("0(自动)或1..12"),
                    "gridItemGapDp" to intProp("横距-24..48"),
                    "gridRowGapDp" to intProp("纵距-999(继承)或-24..48"),
                    "gridRowCount" to intProp("行数0(自动)..20"),
                    "gridAutoRows" to boolProp("随内容自动增减行"),
                    "gridFillGaps" to boolProp("网格回填前方空位"),
                    "gridIconSizeDp" to intProp("图标dp 0(自动)或16..192"),
                    "gridCol" to intProp("0-based列(-1自动)"),
                    "gridRow" to intProp("0-based行(-1自动)"),
                    "gridSpanX" to intProp("横跨列(0自动,99整行)"),
                    "gridSpanY" to intProp("纵跨行(0自动)"),
                    "x" to intProp("自由X格"),
                    "y" to intProp("自由Y格"),
                    "w" to intProp("自由宽格"),
                    "h" to intProp("自由高格"),
                    "autoHeight" to boolProp("线性页卡片是否自适应高度"),
                    "presentationMode" to strProp("INLINE_CARD/POPUP_ICON"),
                    "cornerRadiusDp" to intProp("圆角-1(默认)或0..32"),
                    "bgAlphaPercent" to intProp("底色alpha -1(默认)或0..100"),
                    "bgColorHex" to strProp("卡片背景色如#202530，空串恢复默认"),
                    "textColorHex" to strProp("卡片文字色如#FFFFFF，空串恢复默认"),
                    "containerLayout" to strProp("容器内部布局 GRID/FREE"),
                    "containerColumns" to intProp("容器列数0(自动)或1..8"),
                    "containerItemSizeDp" to intProp("容器图标dp 0(自动)或24..140"),
                    "containerItemGapDp" to intProp("容器间距-24..48"),
                    "darkMode" to boolProp("暗色模式"),
                    "touchWidthPercent" to intProp("热区宽1..20"),
                    "inheritGeometry" to boolProp("继承几何"),
                    "inheritAppearance" to boolProp("继承外观"),
                    "customCardProps" to buildJsonObject {
                        put("type", "object"); put("description", "自定义卡片props键值对")
                    }
                ),
                listOf("operation")
            )
        ),
        spec(
            TOOL_UPDATE_SETTINGS, AgentSafetyTier.WRITE_CONFIRM,
            "按区改设置(先查settings_dictionary确认键名)",
            objSchema(
                mapOf(
                    "section" to strProp("theme/trigger/ball/advanced/screen_assistant/browser"),
                    "patch" to buildJsonObject {
                        put("type", "object"); put("description", "设置键值patch，如{\"layoutLocked\":false}")
                    }
                ),
                listOf("section", "patch")
            )
        ),
        spec(
            TOOL_MANAGE_SCENARIO, AgentSafetyTier.WRITE_CONFIRM, "增改删情景规则(条件与动作)",
            objSchema(
                mapOf(
                    "operation" to strProp("upsert/set_enabled/remove"),
                    "packageName" to strProp("包名或*通用规则"),
                    "appLabel" to strProp("显示名"),
                    "condition" to strProp("ANY/CHARGING/BLUETOOTH_AUDIO/LANDSCAPE/NIGHT"),
                    "targetPageId" to strProp("目标页ID或current"),
                    "volumePercent" to intProp("0..100或-1不改"),
                    "brightnessPercent" to intProp("0..100或-1不改"),
                    "enabled" to boolProp("启用")
                ),
                listOf("operation", "packageName")
            )
        ),
        spec(
            TOOL_BUILD_CUSTOM_CARD, AgentSafetyTier.WRITE_CONFIRM, "生成/修复自定义卡片(JSON或HTML)并校验预览",
            objSchema(
                mapOf(
                    "format" to strProp("json/html"),
                    "code" to strProp("完整卡片源码"),
                    "fileName" to strProp("card.json或card.html"),
                    "targetPageId" to strProp("目标页ID或current")
                ),
                listOf("code")
            )
        ),
        spec(
            TOOL_INVOKE_FEATURE, AgentSafetyTier.WRITE_CONFIRM,
            "触发自身功能:切页/编辑/浮舱/浏览器/文件浏览/设置/WebDAV同步",
            objSchema(
                mapOf(
                    "feature" to strProp(
                        "switch_page/enter_edit/open_stash_pod/open_monitor_pod/" +
                            "open_browser/open_file_browser/open_settings/webdav_probe/webdav_upload"
                    ),
                    "pageIndex" to intProp("switch_page页码"),
                    "url" to strProp("open_browser可选http(s)链接"),
                    "settingsScreen" to strProp("open_settings路由如OVERVIEW/SCREEN_ASSISTANT/CONFIG/EXTEND/THEME")
                ),
                listOf("feature")
            )
        ),
        spec(
            TOOL_DELETE_ITEM, AgentSafetyTier.HIGH_RISK_CONFIRM, "高风险:删整页、子面板或自定义卡片",
            objSchema(
                mapOf(
                    "target" to strProp("page/sub_panel/custom_card"),
                    "pageIndex" to intProp("target=page页码"),
                    "id" to strProp("子面板/卡片ID")
                ),
                listOf("target")
            )
        ),
        spec(
            TOOL_APPLY_PROFILE, AgentSafetyTier.HIGH_RISK_CONFIRM,
            "保存当前配置为新方案(operation=save)或应用配置方案(替换全部页面与设置)",
            objSchema(
                mapOf(
                    "operation" to strProp("apply(默认)/save"),
                    "profileId" to strProp("apply方案ID或名称"),
                    "name" to strProp("save方案名称"),
                    "description" to strProp("save备注")
                ),
                emptyList()
            )
        )
    )

    private val byName: Map<String, AgentToolSpec> = specs.associateBy { it.name }

    fun findSpec(name: String): AgentToolSpec? = byName[name.trim()]

    fun isAllowedTool(name: String): Boolean = name.trim() in byName

    fun buildOpenAiToolsArray(includeCustomCardTool: Boolean = true): JsonArray = buildJsonArray {
        specs.forEach { s ->
            if (!includeCustomCardTool && s.name == TOOL_BUILD_CUSTOM_CARD) return@forEach
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", s.name)
                    put("description", s.description)
                    put("parameters", s.parametersSchema)
                })
            })
        }
    }

    /** Fallback parser when smaller OpenAI-compatible backends return ```json {"tool":...,"args":{...}}``` instead of tool_calls. */
    fun parseFallbackToolCalls(assistantText: String): List<AgentToolCall> {
        val candidates = fallbackJsonFenceRegex.findAll(assistantText).map { it.groupValues[1].trim() }.toList()
        val rawBlocks = candidates.ifEmpty {
            val trimmed = assistantText.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) listOf(trimmed) else emptyList()
        }
        return rawBlocks.mapIndexedNotNull { idx, raw ->
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
            val toolName = (obj["tool"] ?: obj["name"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!isAllowedTool(toolName)) return@mapIndexedNotNull null
            val args = (obj["args"] ?: obj["arguments"]) as? JsonObject ?: buildJsonObject {}
            AgentToolCall(id = "fallback_${idx}_$toolName", name = toolName, argumentsJson = args.toString())
        }
    }

    private fun spec(name: String, tier: AgentSafetyTier, desc: String, schema: JsonObject) =
        AgentToolSpec(name, tier, desc, schema)

    private fun objSchema(props: Map<String, JsonObject>, required: List<String>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { props.forEach { (k, v) -> put(k, v) } })
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    private fun strProp(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
    private fun intProp(desc: String) = buildJsonObject { put("type", "integer"); put("description", desc) }
    private fun boolProp(desc: String) = buildJsonObject { put("type", "boolean"); put("description", desc) }
}
