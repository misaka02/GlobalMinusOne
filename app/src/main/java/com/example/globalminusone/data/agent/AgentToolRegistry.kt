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
            TOOL_INSPECT_PANEL, AgentSafetyTier.READ_ONLY,
            "精确读取页面按视觉行组织的 1-based 行列矩阵(visualGridRows/visualRows)、每张卡片的 row1Based/col1Based/posText、实测可用宽度、有效网格列数与容器子项",
            objSchema(
                mapOf(
                    "pageIndex" to intProp("可选页码索引（从 0 开始）"),
                    "subPanelId" to strProp("可选子面板 ID 过滤"),
                    "includeChildren" to boolProp("是否递归展开容器/文件夹子卡片，默认 true"),
                    "offset" to intProp("卡片分页起始偏移，默认 0"),
                    "limit" to intProp("单页最多返回卡片数 1..120，默认 60")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_INSPECT_ALL_SETTINGS, AgentSafetyTier.READ_ONLY,
            "读取全部或指定分区的真实设置值与配置方案/情景/卡片源码（自动脱敏密钥）",
            objSchema(
                mapOf(
                    "section" to strProp(
                        "all / theme / trigger / ball / advanced / screen_assistant / " +
                            "scenarios / profiles / sub_panels / webdav / browser / custom_cards"
                    ),
                    "targetId" to strProp("section=custom_cards 时可选指定卡片 ID 查看 manifest/源码/props/storage/lastError")
                ),
                emptyList()
            )
        ),
        spec(
            TOOL_LOOKUP_CATALOG, AgentSafetyTier.READ_ONLY,
            "查询内置组件枚举(component_types)、手势动作(gesture_actions)、设置字典(settings_dictionary)或卡片SDK",
            objSchema(
                mapOf(
                    "topic" to strProp("component_types / gesture_actions / settings_dictionary / settings_routes / custom_card_sdk"),
                    "query" to strProp("可选过滤关键字（如 音量 / grid / 锁定）")
                ),
                listOf("topic")
            )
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
            TOOL_UPDATE_LAYOUT, AgentSafetyTier.WRITE_CONFIRM,
            "编辑负一屏页面、子面板与卡片（增改删单卡/容器子卡、新建页/子面板、调整网格行列/间距/主题/触发区）",
            objSchema(
                mapOf(
                    "operation" to strProp(
                        "add_card / update_card / delete_card / add_page / update_page / " +
                            "add_sub_panel / update_sub_panel / update_theme / update_trigger"
                    ),
                    "pageIndex" to intProp("目标页索引（从 0 开始），默认当前页"),
                    "cardId" to strProp("update_card / delete_card 必填卡片 ID"),
                    "containerId" to strProp("add_card 可选目标容器或文件夹 ID"),
                    "componentType" to strProp("ComponentType 真实枚举名，如 NOTE_CARD / VOLUME_BAR / TRANSFER_STASH_CARD"),
                    "title" to strProp("卡片标题、页面标题或子面板名称"),
                    "layoutType" to strProp("LINEAR / FREE / GRID"),
                    "subPanelId" to strProp("子面板 ID（add_page 或 update_sub_panel 使用）"),
                    "gridColumns" to intProp("网格列数 0(自动) 或 1..12"),
                    "gridItemGapDp" to intProp("横向间距 -24..48"),
                    "gridRowGapDp" to intProp("纵向间距 -999(继承) 或 -24..48"),
                    "gridRowCount" to intProp("手动网格行数 0(自动)..20"),
                    "gridAutoRows" to boolProp("是否随内容自动增减网格行数"),
                    "gridFillGaps" to boolProp("网格排布是否回填前方空位"),
                    "gridIconSizeDp" to intProp("网格图标尺寸 0(自动) 或 16..192 dp"),
                    "gridCol" to intProp("网格卡片列下标(0-based, -1自动)"),
                    "gridRow" to intProp("网格卡片行下标(0-based, -1自动)"),
                    "gridSpanX" to intProp("网格横向跨列(0自动, 99整行)"),
                    "gridSpanY" to intProp("网格纵向跨行(0自动)"),
                    "x" to intProp("自由布局 X 网格格数"),
                    "y" to intProp("自由布局 Y 网格格数"),
                    "w" to intProp("自由布局宽度格数"),
                    "h" to intProp("自由布局高度格数"),
                    "presentationMode" to strProp("INLINE_CARD / POPUP_ICON"),
                    "cornerRadiusDp" to intProp("单卡圆角 -1(默认) 或 0..32"),
                    "bgAlphaPercent" to intProp("单卡底色不透明度 -1(默认) 或 0..100"),
                    "darkMode" to boolProp("面板是否暗色模式"),
                    "touchWidthPercent" to intProp("侧滑热区宽度百分比 1..20"),
                    "inheritGeometry" to boolProp("子面板是否继承主面板几何"),
                    "inheritAppearance" to boolProp("子面板是否继承主面板外观"),
                    "customCardProps" to buildJsonObject {
                        put("type", "object"); put("description", "update_card 可选传入自定义卡片配置键值对")
                    }
                ),
                listOf("operation")
            )
        ),
        spec(
            TOOL_UPDATE_SETTINGS, AgentSafetyTier.WRITE_CONFIRM,
            "按分区批量修改应用设置（需先通过 lookup_app_catalog(topic=\"settings_dictionary\") 确认键名与范围）",
            objSchema(
                mapOf(
                    "section" to strProp("theme / trigger / ball / advanced / screen_assistant"),
                    "patch" to buildJsonObject {
                        put("type", "object"); put("description", "键名到新值的 JSON 对象，如 {\"layoutLocked\":false}")
                    }
                ),
                listOf("section", "patch")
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
