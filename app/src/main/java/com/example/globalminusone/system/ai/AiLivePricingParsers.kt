package com.example.globalminusone.system.ai

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiLiveModelMeta
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.util.Locale

private val liveParserJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val dateSuffixRegex = Regex("""-(?:20\d{6}|20\d{2}-\d{2}-\d{2}|\d{4})$""")

internal class AiFetchedModelsResult(
    val models: List<String>,
    val metadataByModel: Map<String, AiLiveModelMeta> = emptyMap()
)

internal fun normalizeModelKey(rawId: String): String = rawId.trim().lowercase(Locale.ROOT)

internal fun stripModelDateOrTagSuffix(shortId: String): String =
    shortId.substringBefore(':').replace(dateSuffixRegex, "")

internal fun encodeLivePricingTsv(snap: AiLivePricingCacheSnapshot): String {
    val sb = StringBuilder(4096)
    sb.append(snap.updatedAtMs).append('\t').append(snap.publicCatalogUpdatedAtMs).append('\t')
        .append(snap.sourceName.replace('\t', ' ').replace('\n', ' ')).append('\n')
    fun appendRows(tag: Char, map: Map<String, AiLiveModelMeta>) {
        fun b(v: Boolean?): String = when (v) { true -> "1"; false -> "0"; null -> "" }
        map.forEach { (k, m) ->
            sb.append(tag).append('\t').append(k.replace('\t', ' ')).append('\t')
                .append(m.inputPerMillion).append('\t').append(m.outputPerMillion).append('\t')
                .append(m.cacheReadPerMillion?.toString().orEmpty()).append('\t').append(m.currencySymbol).append('\t')
                .append(m.contextLength).append('\t').append(b(m.supportsVision)).append('\t')
                .append(b(m.supportsTools)).append('\t').append(b(m.supportsReasoning)).append('\t')
                .append(m.sourceLabel.replace('\t', ' ').replace('\n', ' ')).append('\n')
        }
    }
    appendRows('G', snap.entries)
    appendRows('P', snap.providerEntries)
    return sb.toString()
}

internal fun decodeLivePricingTsv(raw: String): AiLivePricingCacheSnapshot? {
    val lines = raw.lineSequence().iterator()
    if (!lines.hasNext()) return null
    val hdr = lines.next().split('\t')
    val updatedAt = hdr.getOrNull(0)?.toLongOrNull() ?: 0L
    val publicUpdatedAt = hdr.getOrNull(1)?.toLongOrNull() ?: 0L
    val src = hdr.getOrNull(2).orEmpty()
    val entries = LinkedHashMap<String, AiLiveModelMeta>()
    val provEntries = LinkedHashMap<String, AiLiveModelMeta>()
    fun b(s: String?): Boolean? = when (s) { "1" -> true; "0" -> false; else -> null }
    while (lines.hasNext()) {
        val p = lines.next().split('\t')
        if (p.size < 10) continue
        val meta = AiLiveModelMeta(
            inputPerMillion = p[2].toDoubleOrNull() ?: 0.0,
            outputPerMillion = p[3].toDoubleOrNull() ?: 0.0,
            cacheReadPerMillion = p[4].takeIf { it.isNotEmpty() }?.toDoubleOrNull(),
            currencySymbol = p[5].ifEmpty { "$" },
            contextLength = p[6].toIntOrNull() ?: 0,
            supportsVision = b(p[7]),
            supportsTools = b(p[8]),
            supportsReasoning = b(p[9]),
            sourceLabel = p.getOrNull(10).orEmpty()
        )
        if (p[0] == "P") provEntries[p[1]] = meta else entries[p[1]] = meta
    }
    return AiLivePricingCacheSnapshot(updatedAt, publicUpdatedAt, src, entries, provEntries)
}

internal fun parseModelsWithMetadata(rawBody: String, providerLabel: String = "接口"): AiFetchedModelsResult {
    val root = liveParserJson.parseToJsonElement(rawBody).jsonObject
    val data = (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray)
        ?: return AiFetchedModelsResult(emptyList())
    val ids = LinkedHashSet<String>()
    val metaMap = LinkedHashMap<String, AiLiveModelMeta>()
    val srcLabel = "$providerLabel /models"
    data.forEach { el ->
        when (el) {
            is JsonObject -> {
                val id = readJsonString(el, "id") ?: readJsonString(el, "name") ?: return@forEach
                ids += id
                extractOpenRouterEntryMeta(el, srcLabel)?.let { metaMap[id] = it }
            }
            is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { ids += it }
            else -> Unit
        }
    }
    return AiFetchedModelsResult(ids.sorted(), metaMap)
}

internal fun parseOpenRouterModelsMeta(rawBody: String): Map<String, AiLiveModelMeta> {
    val root = runCatchingCancellable { liveParserJson.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return emptyMap()
    val data = (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: return emptyMap()
    val result = LinkedHashMap<String, AiLiveModelMeta>()
    data.forEach { el ->
        val obj = el as? JsonObject ?: return@forEach
        val id = readJsonString(obj, "id") ?: readJsonString(obj, "name") ?: return@forEach
        val meta = extractOpenRouterEntryMeta(obj, "OpenRouter 在线价") ?: return@forEach
        val fullKey = normalizeModelKey(id)
        result[fullKey] = meta
        val shortKey = fullKey.substringAfterLast('/')
        if (shortKey.isNotEmpty() && shortKey !in result) result[shortKey] = meta
    }
    return result
}

internal fun extractOpenRouterEntryMeta(obj: JsonObject, sourceLabel: String): AiLiveModelMeta? {
    val pricing = obj["pricing"] as? JsonObject
    val inPerM = perTokenToPerMillion(pricing?.let { readJsonDouble(it, "prompt") })
    val outPerM = perTokenToPerMillion(pricing?.let { readJsonDouble(it, "completion") })
    val cachePerM = perTokenToPerMillion(pricing?.let { readJsonDouble(it, "input_cache_read") }).takeIf { it > 0.0 }
    val ctx = readOpenRouterContextLength(obj)
    val (vision, tools, reasoning) = readOpenRouterCapabilities(obj)
    val hasUseful = inPerM > 0.0 || outPerM > 0.0 || ctx > 0 || vision != null || tools != null || reasoning != null
    if (!hasUseful) return null
    return AiLiveModelMeta(inPerM, outPerM, cachePerM, "$", ctx, vision, tools, reasoning, sourceLabel)
}

private fun readOpenRouterContextLength(obj: JsonObject): Int =
    (readJsonInt(obj, "context_length")
        ?: (obj["top_provider"] as? JsonObject)?.let { readJsonInt(it, "context_length") }
        ?: 0).coerceAtLeast(0)

private fun readOpenRouterCapabilities(obj: JsonObject): Triple<Boolean?, Boolean?, Boolean?> {
    val vision = detectVisionFromArchitecture(obj["architecture"] as? JsonObject)
    val params = (obj["supported_parameters"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT) }
        ?.toSet()
        .orEmpty()
    val tools = if (params.isEmpty()) null else ("tools" in params || "tool_choice" in params)
    val reasoning = if (params.isEmpty()) null else ("reasoning" in params || "include_reasoning" in params)
    return Triple(vision, tools, reasoning)
}

internal fun parseModelsDevJson(rawBody: String): Map<String, AiLiveModelMeta> {
    val root = runCatchingCancellable { liveParserJson.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return emptyMap()
    val result = LinkedHashMap<String, AiLiveModelMeta>()
    root.entries.forEach { (providerId, provEl) ->
        val modelsObj = (provEl as? JsonObject)?.get("models") as? JsonObject ?: return@forEach
        val normProvider = normalizeModelKey(providerId)
        modelsObj.entries.forEach { (modelId, mEl) ->
            val meta = parseModelsDevEntry(mEl as? JsonObject) ?: return@forEach
            val shortKey = normalizeModelKey(modelId)
            result["$normProvider/$shortKey"] = meta
            if (shortKey !in result) result[shortKey] = meta
        }
    }
    return result
}

private fun parseModelsDevEntry(mObj: JsonObject?): AiLiveModelMeta? {
    val cost = mObj?.get("cost") as? JsonObject ?: return null
    val inM = readJsonDouble(cost, "input")?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val outM = readJsonDouble(cost, "output")?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    if (inM <= 0.0 && outM <= 0.0) return null
    val cacheM = readJsonDouble(cost, "cache_read")?.takeIf { it.isFinite() && it > 0.0 }
    val ctx = (mObj["limit"] as? JsonObject)?.let { readJsonInt(it, "context") } ?: 0
    val modIn = ((mObj["modalities"] as? JsonObject)?.get("input") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT) }
        .orEmpty()
    val vision = if (modIn.isEmpty()) null else ("image" in modIn)
    return AiLiveModelMeta(
        inputPerMillion = inM,
        outputPerMillion = outM,
        cacheReadPerMillion = cacheM,
        currencySymbol = "$",
        contextLength = ctx.coerceAtLeast(0),
        supportsVision = vision,
        supportsTools = (mObj["tool_call"] as? JsonPrimitive)?.booleanOrNull,
        supportsReasoning = (mObj["reasoning"] as? JsonPrimitive)?.booleanOrNull,
        sourceLabel = "models.dev 在线价"
    )
}

internal fun parseLiteLlmPricingJson(rawBody: String): Map<String, AiLiveModelMeta> {
    val root = runCatchingCancellable { liveParserJson.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return emptyMap()
    val result = LinkedHashMap<String, AiLiveModelMeta>()
    root.entries.forEach { (rawKey, el) ->
        if (rawKey == "sample_spec") return@forEach
        val obj = el as? JsonObject ?: return@forEach
        val mode = readJsonString(obj, "mode").orEmpty()
        if (mode.isNotEmpty() && mode != "chat" && mode != "responses") return@forEach
        val inM = perTokenToPerMillion(readJsonDouble(obj, "input_cost_per_token"))
        val outM = perTokenToPerMillion(readJsonDouble(obj, "output_cost_per_token"))
        if (inM <= 0.0 && outM <= 0.0) return@forEach
        val cacheM = perTokenToPerMillion(readJsonDouble(obj, "cache_read_input_token_cost")).takeIf { it > 0.0 }
        val ctx = readJsonInt(obj, "max_input_tokens") ?: readJsonInt(obj, "max_tokens") ?: 0
        val meta = AiLiveModelMeta(
            inputPerMillion = inM,
            outputPerMillion = outM,
            cacheReadPerMillion = cacheM,
            currencySymbol = "$",
            contextLength = ctx.coerceAtLeast(0),
            supportsVision = (obj["supports_vision"] as? JsonPrimitive)?.booleanOrNull,
            supportsTools = (obj["supports_function_calling"] as? JsonPrimitive)?.booleanOrNull,
            supportsReasoning = (obj["supports_reasoning"] as? JsonPrimitive)?.booleanOrNull,
            sourceLabel = "LiteLLM 在线价"
        )
        val fullKey = normalizeModelKey(rawKey)
        result[fullKey] = meta
        val shortKey = fullKey.substringAfterLast('/')
        if (shortKey.isNotEmpty() && shortKey !in result) result[shortKey] = meta
    }
    return result
}

private fun detectVisionFromArchitecture(arch: JsonObject?): Boolean? {
    if (arch == null) return null
    val inMods = (arch["input_modalities"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT) }
        .orEmpty()
    if (inMods.isNotEmpty()) return "image" in inMods
    val modality = readJsonString(arch, "modality")?.lowercase(Locale.ROOT).orEmpty()
    return if (modality.isNotEmpty()) modality.contains("image") else null
}

private fun perTokenToPerMillion(perToken: Double?): Double {
    val v = perToken?.takeIf { it.isFinite() && it > 0.0 } ?: return 0.0
    val scaled = v * 1_000_000.0
    return if (scaled > 10_000.0) 0.0 else scaled
}

private fun readJsonString(obj: JsonObject, key: String): String? =
    (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun readJsonDouble(obj: JsonObject, key: String): Double? {
    val p = obj[key] as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.contentOrNull?.trim()?.toDoubleOrNull()
}

private fun readJsonInt(obj: JsonObject, key: String): Int? {
    val p = obj[key] as? JsonPrimitive ?: return null
    return p.intOrNull ?: p.contentOrNull?.trim()?.toIntOrNull()
}
