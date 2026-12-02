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
    const val TOOL_INSPECT_CONTENT = "inspect_workspace_content"
    const val TOOL_GET_LATEST_CAPTURE = "get_latest_screen_capture"
    const val TOOL_MANAGE_CONTENT = "manage_workspace_content"
    const val TOOL_UPDATE_LAYOUT = "update_panel_layout_and_cards"
    const val TOOL_MANAGE_SCENARIO = "manage_scenario_rules"
    const val TOOL_BUILD_CUSTOM_CARD = "build_or_repair_custom_card"
    const val TOOL_INVOKE_FEATURE = "invoke_self_feature"
    const val TOOL_DELETE_ITEM = "delete_panel_item_or_page"
    const val TOOL_APPLY_PROFILE = "apply_config_profile"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val fallbackJsonFenceRegex = Regex("""```json\s*\r?\n(.*?)```""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    val specs: List<AgentToolSpec> = listOf(
        spec(TOOL_GET_HEALTH, AgentSafetyTier.READ_ONLY, "获取全局负一屏自身存活状态、悬浮层级、权限、内存、同步与卡片异常计数", objSchema(emptyMap(), emptyList())),
        spec(
            TOOL_QUERY_LOGS, AgentSafetyTier.READ_ONLY, "按级别和模块查询应用自身环形运行日志与上次未捕获崩溃快照",
            objSchema(
                mapOf(
                    "level" to strProp("可选：INFO / WARN / ERROR"),
                    "category" to strProp("可选：OVERLAY / STORAGE / CUSTOM_CARD / WEBDAV / SCENARIO / OCR / AI_AGENT / CRASH"),
                    "limit" to intProp("返回条数 1..100，默认 30")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_INSPECT_PANEL, AgentSafetyTier.READ_ONLY, "查看负一屏页面结构、子面板、卡片列表、主题、触发条与情景规则摘要",
            objSchema(mapOf("pageIndex" to intProp("可选页码索引（从 0 开始），不传则概览全部页面")), emptyList())
        ),
        spec(
            TOOL_INSPECT_CONTENT, AgentSafetyTier.READ_ONLY, "查看已授权的自身内容（待办/便签/剪贴板/中转站），未授权项会返回隐私拦截提示",
            objSchema(mapOf("scope" to strProp("all / todos / note / clipboard / stash")), emptyList())
        ),
        spec(TOOL_GET_LATEST_CAPTURE, AgentSafetyTier.READ_ONLY, "读取最近一次全局识屏或区域截屏提取的文字与元数据", objSchema(emptyMap(), emptyList())),
        spec(
            TOOL_MANAGE_CONTENT, AgentSafetyTier.WRITE_CONFIRM, "修改自身待办、便签或清理未置顶剪贴板与中转站",
            objSchema(
                mapOf(
                    "operation" to strProp("add_todo / toggle_todo / set_note / append_note / clear_unpinned"),
                    "text" to strProp("待办内容或便签正文"),
                    "todoId" to strProp("toggle_todo 必填的待办 ID")
                ),
                listOf("operation")
            )
        ),
        spec(
            TOOL_UPDATE_LAYOUT, AgentSafetyTier.WRITE_CONFIRM, "在负一屏当前或指定页添加内置卡片，或调整页面布局/列数/间距/主题/触发区",
            objSchema(
                mapOf(
                    "operation" to strProp("add_card / update_page / update_theme / update_trigger"),
                    "pageIndex" to intProp("目标页索引，默认当前页"),
                    "componentType" to strProp("ComponentType 枚举名，如 QUICK_NOTE / SYSTEM_VOLUME_SLIDER / TRANSFER_STASH"),
                    "title" to strProp("卡片标题或页面标题"),
                    "layoutType" to strProp("LINEAR / FREE / GRID"),
                    "gridColumns" to intProp("网格列数 2..8"),
                    "gridItemGapDp" to intProp("横向间距 0..48"),
                    "gridRowGapDp" to intProp("纵向间距 -1..48"),
                    "darkMode" to boolProp("面板是否暗色模式"),
                    "triggerWidthDp" to intProp("侧滑热区宽度 8..48")
                ),
                listOf("operation")
            )
        ),
        spec(
            TOOL_MANAGE_SCENARIO, AgentSafetyTier.WRITE_CONFIRM, "新增、切换或绑定情景规则（支持充电/蓝牙耳机/横屏/夜间条件与目标页面）",
            objSchema(
                mapOf(
                    "operation" to strProp("upsert / set_enabled / remove"),
                    "packageName" to strProp("应用包名或 * 表示通用系统条件规则"),
                    "appLabel" to strProp("规则显示名称"),
                    "condition" to strProp("ANY / CHARGING / BLUETOOTH_AUDIO / LANDSCAPE / NIGHT"),
                    "targetPageId" to strProp("命中时切换的页面 ID，可用 current 表示当前页"),
                    "volumePercent" to intProp("0..100 或 -1 不改"),
                    "brightnessPercent" to intProp("0..100 或 -1 不改"),
                    "enabled" to boolProp("启用开关")
                ),
                listOf("operation", "packageName")
            )
        ),
        spec(
            TOOL_BUILD_CUSTOM_CARD, AgentSafetyTier.WRITE_CONFIRM, "生成或修复自定义卡片（JSON 声明式或单文件 HTML/JS）并校验；校验通过后给用户预览并一键安装到面板",
            objSchema(
                mapOf(
                    "format" to strProp("json 或 html"),
                    "code" to strProp("完整卡片代码（JSON 声明式包或单文件 HTML）"),
                    "fileName" to strProp("可选文件名，如 card.json 或 card.html"),
                    "targetPageId" to strProp("可选目标页面 ID，可用 current 添加到当前页")
                ),
                listOf("code")
            )
        ),
        spec(
            TOOL_INVOKE_FEATURE, AgentSafetyTier.WRITE_CONFIRM, "调用负一屏自身功能：切页、进入编辑、打开中转站/实时监控浮舱、打开设置子页或 WebDAV 预检",
            objSchema(
                mapOf(
                    "feature" to strProp("switch_page / enter_edit / open_stash_pod / open_monitor_pod / open_settings / webdav_probe"),
                    "pageIndex" to intProp("switch_page 目标页码"),
                    "settingsScreen" to strProp("open_settings 目标路由，如 SCREEN_ASSISTANT / CONFIG / EXTEND / THEME")
                ),
                listOf("feature")
            )
        ),
        spec(
            TOOL_DELETE_ITEM, AgentSafetyTier.HIGH_RISK_CONFIRM, "高风险删除：删除负一屏整页、子面板或已安装的自定义卡片",
            objSchema(
                mapOf(
                    "target" to strProp("page / sub_panel / custom_card"),
                    "pageIndex" to intProp("target=page 时的页码"),
                    "id" to strProp("子面板 ID 或自定义卡片 ID")
                ),
                listOf("target")
            )
        ),
        spec(
            TOOL_APPLY_PROFILE, AgentSafetyTier.HIGH_RISK_CONFIRM, "高风险操作：切换或应用配置方案（会替换当前全部页面与设置）",
            objSchema(mapOf("profileId" to strProp("目标方案 ID")), listOf("profileId"))
        )
    )

    private val byName: Map<String, AgentToolSpec> = specs.associateBy { it.name }

    fun findSpec(name: String): AgentToolSpec? = byName[name.trim()]

    fun isAllowedTool(name: String): Boolean = name.trim() in byName

    fun buildOpenAiToolsArray(): JsonArray = buildJsonArray {
        specs.forEach { s ->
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
