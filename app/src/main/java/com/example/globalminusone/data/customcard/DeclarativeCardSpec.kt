package com.example.globalminusone.data.customcard

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

@Immutable
@Serializable
data class DeclarativeHttpSource(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val timeoutSec: Int = 8,
    val body: String = ""
)

@Immutable
@Serializable
data class DeclarativeAction(
    val type: String,
    val key: String = "",
    val value: String = "",
    val delta: Double = 1.0,
    val url: String = "",
    val message: String = ""
)

@Immutable
@Serializable
data class DeclarativeNode(
    val type: String,
    val text: String = "",
    val label: String = "",
    val value: String = "",
    val unit: String = "",
    val tone: String = "default",
    val progress: String = "",
    val key: String = "",
    val placeholder: String = "",
    val checked: String = "",
    val min: Double = 0.0,
    val max: Double = 100.0,
    val step: Double = 1.0,
    val columns: Int = 2,
    val icon: String = "",
    val visibleIf: String = "",
    val maxLines: Int = 0,
    val action: DeclarativeAction? = null,
    val items: String = "",
    val itemTemplate: DeclarativeNode? = null,
    val maxItems: Int = 6,
    val children: List<DeclarativeNode> = emptyList()
)

@Immutable
@Serializable
data class DeclarativeCardSpec(
    val refreshSec: Int = 0,
    val hideHeader: Boolean = false,
    val dataSource: DeclarativeHttpSource? = null,
    val body: List<DeclarativeNode> = emptyList(),
    val expandedBody: List<DeclarativeNode> = emptyList()
)

@Serializable
data class SingleFileCustomCardBundle(
    val manifest: CustomCardManifest,
    val spec: DeclarativeCardSpec? = null
)

data class DeclarativeEvalContext(
    val props: Map<String, String> = emptyMap(),
    val storage: Map<String, String> = emptyMap(),
    val host: Map<String, String> = emptyMap(),
    val data: JsonElement? = null,
    val item: JsonElement? = null,
    val hostLists: Map<String, JsonArray> = emptyMap(),
    val inputValue: String = ""
)

internal object DeclarativeTemplateEvaluator {
    private val PLACEHOLDER_REGEX = Regex("\\{\\{\\s*([a-zA-Z0-9_.-]+)\\s*\\}\\}")
    private val FALSY_VALUES = setOf("false", "0", "no", "null", "off")
    private val propsJson = Json { ignoreUnknownKeys = true; isLenient = true }

    fun renderText(template: String, ctx: DeclarativeEvalContext): String {
        if (!template.contains("{{")) return template
        return PLACEHOLDER_REGEX.replace(template) { match ->
            resolveToken(match.groupValues[1], ctx)
        }
    }

    fun evaluateCondition(expr: String, ctx: DeclarativeEvalContext): Boolean {
        val raw = expr.trim()
        if (raw.isEmpty()) return true
        val neqIdx = raw.indexOf("!=")
        if (neqIdx >= 0) {
            val left = renderText(raw.substring(0, neqIdx).trim(), ctx).trim()
            val right = renderText(raw.substring(neqIdx + 2).trim(), ctx).trim()
            return !left.equals(right, ignoreCase = true)
        }
        val eqIdx = raw.indexOf("==")
        if (eqIdx >= 0) {
            val left = renderText(raw.substring(0, eqIdx).trim(), ctx).trim()
            val right = renderText(raw.substring(eqIdx + 2).trim(), ctx).trim()
            return left.equals(right, ignoreCase = true)
        }
        if (raw.startsWith("!")) {
            return !isTruthy(renderText(raw.removePrefix("!").trim(), ctx).trim())
        }
        return isTruthy(renderText(raw, ctx).trim())
    }

    private fun isTruthy(rendered: String): Boolean =
        rendered.isNotEmpty() && rendered.lowercase(Locale.ROOT) !in FALSY_VALUES

    fun resolveProgress(expr: String, ctx: DeclarativeEvalContext): Float {
        val rendered = renderText(expr, ctx).trim().toDoubleOrNull() ?: return 0f
        val normalized = if (rendered > 1.0) rendered / 100.0 else rendered
        return normalized.toFloat().coerceIn(0f, 1f)
    }

    fun resolveList(path: String, ctx: DeclarativeEvalContext, maxItems: Int): List<JsonElement> {
        val trimmed = path.trim()
        val limit = maxItems.coerceIn(1, 20)
        if (trimmed.startsWith("host.")) {
            val arr = ctx.hostLists[trimmed.removePrefix("host.")] ?: return emptyList()
            return arr.take(limit)
        }
        if (trimmed.startsWith("storage.")) {
            val raw = ctx.storage[trimmed.removePrefix("storage.")].orEmpty().trim()
            val arr = runCatching { propsJson.parseToJsonElement(raw) as? JsonArray }.getOrNull()
                ?: return emptyList()
            return arr.take(limit)
        }
        val clean = trimmed.removePrefix("data.")
        val target = resolveJsonPath(ctx.data, clean)
        val array = target as? JsonArray ?: return emptyList()
        return array.take(limit)
    }

    fun mergeProps(manifest: CustomCardManifest, rawPropsJson: String): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        manifest.propsSchema.forEach { field -> merged[field.key] = field.defaultValue }
        if (rawPropsJson.isBlank()) return merged
        val parsed = runCatching { propsJson.parseToJsonElement(rawPropsJson).jsonObject }.getOrNull()
            ?: return merged
        // Only overwrite keys explicitly declared by the installed manifest's propsSchema.
        for (field in manifest.propsSchema) {
            val primitive = parsed[field.key] as? JsonPrimitive ?: continue
            merged[field.key] = primitive.contentOrNull ?: primitive.toString()
        }
        return merged
    }

    fun encodeProps(values: Map<String, String>): String {
        val obj = JsonObject(values.mapValues { (_, v) -> JsonPrimitive(v) })
        return propsJson.encodeToString(JsonObject.serializer(), obj)
    }

    private fun resolveToken(token: String, ctx: DeclarativeEvalContext): String {
        val parts = token.split('.', limit = 2)
        val root = parts[0]
        val rest = parts.getOrNull(1).orEmpty()
        return when (root) {
            "props" -> ctx.props[rest].orEmpty()
            "storage" -> ctx.storage[rest].orEmpty()
            "host" -> ctx.host[rest].orEmpty()
            "input", "value" -> ctx.inputValue
            "data" -> elementToText(resolveJsonPath(ctx.data, rest))
            "item" -> elementToText(if (rest.isEmpty()) ctx.item else resolveJsonPath(ctx.item, rest))
            else -> ""
        }
    }

    private fun resolveJsonPath(root: JsonElement?, path: String): JsonElement? {
        if (root == null) return null
        if (path.isBlank()) return root
        var cursor: JsonElement? = root
        for (segment in path.split('.')) {
            cursor = stepJsonElement(cursor, segment)
            if (cursor == null) return null
        }
        return cursor
    }

    private fun stepJsonElement(element: JsonElement?, segment: String): JsonElement? = when (element) {
        is JsonObject -> element[segment]
        is JsonArray -> segment.toIntOrNull()?.let { idx -> element.getOrNull(idx) }
        else -> null
    }

    private fun elementToText(element: JsonElement?): String {
        val primitive = element as? JsonPrimitive ?: return ""
        return if (primitive.isString) primitive.content else primitive.toString()
    }
}

internal object DeclarativeSpecValidator {
    const val MAX_TOTAL_NODES = 80
    const val MAX_TREE_DEPTH = 6
    const val MAX_CHILDREN_PER_NODE = 24

    fun validate(spec: DeclarativeCardSpec) {
        require(spec.body.isNotEmpty()) { "声明式卡片 body 不能为空" }
        var totalNodes = 0
        fun visit(node: DeclarativeNode, depth: Int) {
            require(depth <= MAX_TREE_DEPTH) { "声明式布局嵌套层级超过 $MAX_TREE_DEPTH 层上限" }
            totalNodes++
            require(totalNodes <= MAX_TOTAL_NODES) { "声明式布局节点总数超过 $MAX_TOTAL_NODES 个上限" }
            require(node.children.size <= MAX_CHILDREN_PER_NODE) { "单容器子节点超过 $MAX_CHILDREN_PER_NODE 个上限" }
            require(node.maxItems in 1..20) { "list 节点 maxItems 必须在 1..20 之间" }
            require(node.columns in 1..6) { "grid 节点 columns 必须在 1..6 之间" }
            require(node.max >= node.min) { "slider 节点 max 不能小于 min" }
            node.itemTemplate?.let { visit(it, depth + 1) }
            node.children.forEach { child -> visit(child, depth + 1) }
        }
        spec.body.forEach { visit(it, 1) }
        spec.expandedBody.forEach { visit(it, 1) }
    }
}
