package com.example.globalminusone.data.customcard

import androidx.compose.runtime.Immutable
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.serialization.SerialName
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
data class DeclarativeToneRule(
    @SerialName("if") val condition: String = "",
    val tone: String = "",
    val textColor: String = "",
    val bgColor: String = ""
)

@Immutable
@Serializable
data class DeclarativeOptionItem(
    val label: String,
    val value: String
)

@Immutable
@Serializable
data class DeclarativeAction(
    val type: String,
    val key: String = "",
    val value: String = "",
    val delta: Double = 1.0,
    val url: String = "",
    val message: String = "",
    @SerialName("when") val whenExpr: String = "",
    val confirm: String = "",
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    val saveToKey: String = "",
    val responseMap: Map<String, String> = emptyMap(),
    val failMessage: String = "",
    val targetMode: String = "",
    val index: Int? = null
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
    val actions: List<DeclarativeAction> = emptyList(),
    val confirm: String = "",
    val items: String = "",
    val itemTemplate: DeclarativeNode? = null,
    val maxItems: Int = 6,
    val children: List<DeclarativeNode> = emptyList(),
    // Extended native layout & styling attributes
    val fontSize: Int = 0,
    val fontWeight: String = "",
    val textAlign: String = "",
    val align: String = "",
    val justify: String = "",
    val spacing: Int = -1,
    val padding: Int = -1,
    val paddingH: Int = -1,
    val paddingV: Int = -1,
    val weight: Float = 0f,
    val width: Int = 0,
    val height: Int = 0,
    val maxHeight: Int = 0,
    val cornerRadius: Int = -1,
    val bgColor: String = "",
    val textColor: String = "",
    val borderColor: String = "",
    val borderWidth: Float = 0f,
    val toneIf: List<DeclarativeToneRule> = emptyList(),
    val options: List<DeclarativeOptionItem> = emptyList(),
    val values: String = "",
    val emptyText: String = "",
    val filterIf: String = "",
    val sortBy: String = "",
    val sortDesc: Boolean = false,
    val scale: String = "cover",
    val targetMs: String = "",
    val expanded: String = ""
)

@Immutable
@Serializable
data class DeclarativeCardSpec(
    val refreshSec: Int = 0,
    val hideHeader: Boolean = false,
    val dataSource: DeclarativeHttpSource? = null,
    val body: List<DeclarativeNode> = emptyList(),
    val expandedBody: List<DeclarativeNode> = emptyList(),
    val onMount: List<DeclarativeAction> = emptyList(),
    val onPanelOpen: List<DeclarativeAction> = emptyList()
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
    val inputValue: String = "",
    val index: Int = -1,
    val sourceIndex: Int = -1
)

data class ResolvedDeclarativeListItem(val displayIndex: Int, val sourceIndex: Int, val value: JsonElement)

internal object DeclarativeTemplateEvaluator {
    private val PLACEHOLDER_REGEX = Regex("\\{\\{(.*?)\\}\\}")
    private val propsJson = Json { ignoreUnknownKeys = true; isLenient = true }

    fun renderText(template: String, ctx: DeclarativeEvalContext): String {
        if (!template.contains("{{")) return template
        return PLACEHOLDER_REGEX.replace(template) { match ->
            DeclarativeExpressionEngine.evaluateText(match.groupValues[1], ctx)
        }
    }

    fun evaluateCondition(expr: String, ctx: DeclarativeEvalContext): Boolean =
        DeclarativeExpressionEngine.evaluateCondition(expr, ctx)

    fun resolveProgress(expr: String, ctx: DeclarativeEvalContext): Float {
        val raw = expr.trim()
        if (raw.isEmpty()) return 0f
        val evaluated = DeclarativeExpressionEngine.evaluate(raw, ctx).asDouble()
            ?: renderText(raw, ctx).trim().toDoubleOrNull()
            ?: return 0f
        val normalized = if (evaluated > 1.0) evaluated / 100.0 else evaluated
        return normalized.toFloat().coerceIn(0f, 1f)
    }

    fun resolveList(path: String, ctx: DeclarativeEvalContext, maxItems: Int): List<JsonElement> =
        resolveRawArray(path, ctx).take(maxItems.coerceIn(1, 50))

    fun resolveListItems(node: DeclarativeNode, ctx: DeclarativeEvalContext): List<ResolvedDeclarativeListItem> {
        var list = resolveRawArray(node.items, ctx).mapIndexed { origIdx, elem -> IndexedValue(origIdx, elem) }
        if (node.filterIf.isNotBlank()) {
            list = list.filter { e ->
                evaluateCondition(node.filterIf, ctx.copy(item = e.value, index = e.index, sourceIndex = e.index))
            }
        }
        if (node.sortBy.isNotBlank()) {
            val field = node.sortBy.trim().removePrefix("item.")
            list = list.sortedWith { a, b ->
                val av = ExprVal.Str(resolveJsonPathText(a.value, field))
                val bv = ExprVal.Str(resolveJsonPathText(b.value, field))
                compareExprValues(av, bv)
            }
            if (node.sortDesc) list = list.asReversed()
        }
        return list.take(node.maxItems.coerceIn(1, 50)).mapIndexed { displayIdx, entry ->
            ResolvedDeclarativeListItem(displayIdx, entry.index, entry.value)
        }
    }

    fun resolveListFilteredSorted(
        node: DeclarativeNode,
        ctx: DeclarativeEvalContext
    ): List<IndexedValue<JsonElement>> =
        resolveListItems(node, ctx).map { IndexedValue(it.displayIndex, it.value) }

    private fun resolveRawArray(path: String, ctx: DeclarativeEvalContext): List<JsonElement> {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("host.")) {
            return ctx.hostLists[trimmed.removePrefix("host.")] ?: emptyList()
        }
        if (trimmed.startsWith("storage.")) {
            val raw = ctx.storage[trimmed.removePrefix("storage.")].orEmpty().trim()
            return (runCatchingCancellable { propsJson.parseToJsonElement(raw) as? JsonArray }.getOrNull()) ?: emptyList()
        }
        val clean = trimmed.removePrefix("data.")
        return (stepJsonPath(ctx.data, clean) as? JsonArray)?.toList() ?: emptyList()
    }

    fun resolveNumericSeries(expr: String, ctx: DeclarativeEvalContext): List<Float> {
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return emptyList()
        val arrayCand = resolveRawArray(trimmed, ctx)
        if (arrayCand.isNotEmpty()) {
            return arrayCand.mapNotNull { el ->
                (el as? JsonPrimitive)?.contentOrNull?.trim()?.toFloatOrNull()
                    ?: (el as? JsonPrimitive)?.toString()?.toFloatOrNull()
            }.filter { it.isFinite() }.take(64)
        }
        val text = renderText(trimmed, ctx)
        val parsedJson = runCatchingCancellable { propsJson.parseToJsonElement(text) as? JsonArray }.getOrNull()
        if (parsedJson != null) {
            return parsedJson.mapNotNull { el ->
                (el as? JsonPrimitive)?.contentOrNull?.trim()?.toFloatOrNull()
            }.filter { it.isFinite() }.take(64)
        }
        return text.split(',', ' ', ';', '|')
            .mapNotNull { it.trim().toFloatOrNull() }
            .filter { it.isFinite() }
            .take(64)
    }

    fun mergeProps(manifest: CustomCardManifest, rawPropsJson: String): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        manifest.propsSchema.forEach { field -> merged[field.key] = field.defaultValue }
        if (rawPropsJson.isBlank()) return merged
        val parsed = runCatchingCancellable { propsJson.parseToJsonElement(rawPropsJson).jsonObject }.getOrNull()
            ?: return merged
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
}
