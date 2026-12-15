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
    private val strictEnumDescRegex = Regex("""^[A-Za-z0-9_]+(?:/[A-Za-z0-9_]+)+$""")

    val specs: List<AgentToolSpec> by lazy { parseToolSpecs() }

    private val byName: Map<String, AgentToolSpec> by lazy { specs.associateBy { it.name } }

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

    private fun parseToolSpecs(): List<AgentToolSpec> {
        val raw = checkNotNull(
            AgentToolRegistry::class.java.getResourceAsStream("/gmo_catalog/catalog.tsv")
        ) { "Missing /gmo_catalog/catalog.tsv" }.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return raw.split('\u001C')[3].lineSequence().mapNotNull(::parseToolLine).toList()
    }

    private fun parseToolLine(line: String): AgentToolSpec? {
        if (line.isEmpty()) return null
        val cols = line.split('\t')
        if (cols.size < 4) return null
        val tier = when (cols[1]) {
            "R" -> AgentSafetyTier.READ_ONLY
            "W" -> AgentSafetyTier.WRITE_CONFIRM
            else -> AgentSafetyTier.HIGH_RISK_CONFIRM
        }
        val req = if (cols[3].isEmpty()) emptyList() else cols[3].split(',')
        val schema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                cols.drop(4).forEach { entry ->
                    val parts = entry.split('~', limit = 3)
                    if (parts.size == 3) put(parts[0], buildPropSchema(parts[1], parts[2]))
                }
            })
            if (req.isNotEmpty()) put("required", buildJsonArray { req.forEach { add(JsonPrimitive(it)) } })
        }
        return AgentToolSpec(cols[0], tier, cols[2], schema)
    }

    private fun buildPropSchema(code: String, desc: String): JsonObject = buildJsonObject {
        val typeName = when (code) {
            "i" -> "integer"
            "b" -> "boolean"
            "o" -> "object"
            "a" -> "array"
            else -> "string"
        }
        put("type", typeName)
        if (code == "a") put("items", buildJsonObject { put("type", "string") })
        if (code == "s" && strictEnumDescRegex.matches(desc.trim())) {
            val values = desc.trim().split('/').filter { it.isNotEmpty() }.distinct()
            if (values.size >= 2) {
                put("enum", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
            }
        }
        put("description", desc)
    }
}
