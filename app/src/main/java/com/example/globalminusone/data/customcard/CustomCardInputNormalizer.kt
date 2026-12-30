package com.example.globalminusone.data.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal object CustomCardInputNormalizer {
    private val FENCE_REGEX = Regex("""```[a-zA-Z0-9_-]*\s*\r?\n(.*?)```""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val HTML_TAG_REGEX = Regex(
        """(<!doctype\s+html\b|<html\b).*</html>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val STRING_NODE_KEYS = setOf("text", "label", "value", "unit", "progress")
    private val NODE_ALIAS_PAIRS = listOf("content" to "text", "onClick" to "action", "data" to "items", "template" to "itemTemplate")
    private val PERMISSION_ALIASES = mapOf(
        "metrics" to CustomCardPermission.SYSTEM_METRICS.key,
        "system_metrics" to CustomCardPermission.SYSTEM_METRICS.key,
        "device.metrics" to CustomCardPermission.SYSTEM_METRICS.key,
        "clipboard" to CustomCardPermission.CLIPBOARD_WRITE.key,
        "clipboard_write" to CustomCardPermission.CLIPBOARD_WRITE.key,
        "clipboard_read" to CustomCardPermission.CLIPBOARD_READ.key,
        "stash" to CustomCardPermission.STASH_WRITE.key,
        "stash_write" to CustomCardPermission.STASH_WRITE.key,
        "stash_read" to CustomCardPermission.STASH_READ.key,
        "open_uri" to CustomCardPermission.OPEN_URI.key,
        "openurl" to CustomCardPermission.OPEN_URI.key,
        "open.url" to CustomCardPermission.OPEN_URI.key,
        "net" to CustomCardPermission.NETWORK.key,
        "http" to CustomCardPermission.NETWORK.key,
        "https" to CustomCardPermission.NETWORK.key,
        "fetch" to CustomCardPermission.NETWORK.key,
        "kv" to CustomCardPermission.STORAGE.key,
        "store" to CustomCardPermission.STORAGE.key,
        "notes" to CustomCardPermission.NOTES_READ.key,
        "note" to CustomCardPermission.NOTES_READ.key,
        "notes_read" to CustomCardPermission.NOTES_READ.key,
        "notes_write" to CustomCardPermission.NOTES_WRITE.key,
        "todo.write" to CustomCardPermission.NOTES_WRITE.key,
        "apps" to CustomCardPermission.APPS_READ.key,
        "apps_read" to CustomCardPermission.APPS_READ.key,
        "apps_launch" to CustomCardPermission.APPS_LAUNCH.key,
        "usage" to CustomCardPermission.USAGE_READ.key,
        "usage_read" to CustomCardPermission.USAGE_READ.key,
        "media" to CustomCardPermission.MEDIA_CONTROL.key,
        "media_control" to CustomCardPermission.MEDIA_CONTROL.key,
        "system_control" to CustomCardPermission.SYSTEM_CONTROL.key,
        "gesture" to CustomCardPermission.SYSTEM_CONTROL.key,
        "system.gesture" to CustomCardPermission.SYSTEM_CONTROL.key,
        "accessibility" to CustomCardPermission.SYSTEM_CONTROL.key
    )

    fun stripMarkdownAndProse(rawText: String): String {
        val trimmed = rawText.removePrefix("\uFEFF").trim()
        val fenceMatch = FENCE_REGEX.findAll(trimmed)
            .map { it.groupValues[1].trim() }
            .filter { it.startsWith("<") || it.startsWith("{") }
            .maxByOrNull { it.length }
        if (!fenceMatch.isNullOrEmpty()) return fenceMatch
        val htmlMatch = HTML_TAG_REGEX.find(trimmed)?.value?.trim()
        if (!htmlMatch.isNullOrEmpty() && !trimmed.startsWith("{")) return htmlMatch
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace && !trimmed.startsWith("<")) {
            return trimmed.substring(firstBrace, lastBrace + 1).trim()
        }
        return trimmed
    }

    fun normalizeManifestJsonObject(
        rawObj: JsonObject,
        isHtml: Boolean,
        fallbackName: String,
        contentBytes: ByteArray,
        existingIds: Set<String> = emptySet()
    ): JsonObject {
        val out = rawObj.toMutableMap()
        if ("schemaVersion" !in out) out["schemaVersion"] = JsonPrimitive(CUSTOM_CARD_SCHEMA_VERSION)
        val rawId = (out["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        out["id"] = JsonPrimitive(sanitizeCardId(rawId, contentBytes, existingIds))
        val rawName = (out["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        out["name"] = JsonPrimitive(rawName.ifBlank { fallbackName }.ifBlank { "自定义卡片" }.take(48))
        val runtime = resolveRuntimeName((out["runtime"] as? JsonPrimitive)?.contentOrNull, isHtml)
        out["runtime"] = JsonPrimitive(runtime)
        val rawEntry = (out["entry"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        if (rawEntry.isEmpty()) {
            out["entry"] = JsonPrimitive(if (runtime == CustomCardRuntime.WEBVIEW.name) "index.html" else "card.json")
        }
        coerceIntBounds(out, "defaultW", 4..32, 32)
        coerceIntBounds(out, "defaultH", 4..48, if (runtime == CustomCardRuntime.WEBVIEW.name) 16 else 12)
        coerceIntBounds(out, "minRefreshSec", 0..86_400, 0)
        val domains = normalizeDomains(out["allowedDomains"])
        if (domains.isNotEmpty()) out["allowedDomains"] = JsonArray(domains.map(::JsonPrimitive))
        out["permissions"] = JsonArray(normalizePermissions(out["permissions"], domains.isNotEmpty()).map(::JsonPrimitive))
        out["propsSchema"]?.let { out["propsSchema"] = normalizePropsSchema(it) }
        return JsonObject(out)
    }

    fun normalizeDeclarativeBundleJson(
        rawText: String,
        json: Json,
        contentBytes: ByteArray,
        existingIds: Set<String> = emptySet()
    ): String {
        val root = json.parseToJsonElement(rawText).jsonObject
        val out = linkedMapOf<String, JsonElement>()
        val rawManifest = (root["manifest"] as? JsonObject) ?: JsonObject(
            buildMap {
                root["id"]?.let { put("id", it) }
                root["name"]?.let { put("name", it) }
                root["version"]?.let { put("version", it) }
                root["permissions"]?.let { put("permissions", it) }
                root["allowedDomains"]?.let { put("allowedDomains", it) }
            }
        )
        val fallbackName = (rawManifest["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        out["manifest"] = normalizeManifestJsonObject(rawManifest, false, fallbackName, contentBytes, existingIds)
        val rawSpec = (root["spec"] as? JsonObject) ?: if ("body" in root) {
            JsonObject(
                buildMap {
                    root["refreshSec"]?.let { put("refreshSec", it) }
                    root["dataSource"]?.let { put("dataSource", it) }
                    root["body"]?.let { put("body", it) }
                    root["expandedBody"]?.let { put("expandedBody", it) }
                }
            )
        } else {
            null
        }
        rawSpec?.let { out["spec"] = normalizeSpecObject(it) }
        return json.encodeToString(JsonObject.serializer(), JsonObject(out))
    }

    private fun sanitizeCardId(rawId: String, contentBytes: ByteArray, existingIds: Set<String>): String {
        val trimmed = rawId.trim()
        if (CustomCardManifestValidator.ID_REGEX.matches(trimmed) &&
            !trimmed.contains(".staging-") && !trimmed.contains(".backup-")
        ) {
            return trimmed
        }
        val cleaned = trimmed.lowercase(Locale.ROOT)
            .replace(".staging-", ".stg-")
            .replace(".backup-", ".bak-")
            .replace(Regex("[^a-z0-9._-]+"), ".")
            .replace(Regex("\\.{2,}"), ".")
            .trim('.', '-', '_')
        val digest = MessageDigest.getInstance("SHA-256").digest(contentBytes)
        val hash6 = digest.take(3).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xFF) }
        val base = if (cleaned.isNotEmpty()) "${cleaned.take(56).trimEnd('.', '-', '_')}.$hash6" else "user.card.$hash6"
        val validBase = if (CustomCardManifestValidator.ID_REGEX.matches(base)) base else "user.card.$hash6"
        return disambiguateCardId(validBase, contentBytes, existingIds, forceSuffixOnCollisionOnly = false)
    }

    private fun resolveRuntimeName(raw: String?, isHtml: Boolean): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "webview", "html", "web", "html/js", "h5" -> CustomCardRuntime.WEBVIEW.name
        "declarative", "json", "native", "compose" -> CustomCardRuntime.DECLARATIVE.name
        else -> if (isHtml) CustomCardRuntime.WEBVIEW.name else CustomCardRuntime.DECLARATIVE.name
    }

    private fun coerceIntBounds(map: MutableMap<String, JsonElement>, key: String, range: IntRange, fallback: Int) {
        val prim = map[key] as? JsonPrimitive ?: return
        val num = prim.intOrNull ?: prim.contentOrNull?.trim()?.toIntOrNull() ?: fallback
        map[key] = JsonPrimitive(num.coerceIn(range.first, range.last))
    }

    private fun normalizeDomains(element: JsonElement?): List<String> {
        val arr = element as? JsonArray ?: return emptyList()
        return arr.mapNotNull { elem ->
            val raw = (elem as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (raw.isEmpty()) return@mapNotNull null
            extractCleanHostOrKeepRaw(raw)
        }.distinct()
    }

    private fun extractCleanHostOrKeepRaw(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT).trimEnd('/')
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return lower
        val uri = runCatchingCancellable { URI(lower) }.getOrNull() ?: return lower
        val host = uri.host?.lowercase(Locale.ROOT) ?: return lower
        val safeUrl = uri.rawUserInfo == null && uri.port == -1 && !host.contains('*')
        return if (safeUrl) host else lower
    }

    private fun normalizePermissions(element: JsonElement?, hasDomains: Boolean): List<String> {
        val list = (element as? JsonArray)?.mapNotNull { elem ->
            val raw = (elem as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (raw.isEmpty()) null else raw.lowercase(Locale.ROOT).let { PERMISSION_ALIASES[it] ?: it }
        }?.toMutableList() ?: mutableListOf()
        if (hasDomains && CustomCardPermission.NETWORK.key !in list) {
            list += CustomCardPermission.NETWORK.key
        }
        return list.distinct()
    }

    private fun normalizePropsSchema(element: JsonElement): JsonArray {
        val items = when (element) {
            is JsonArray -> element.mapNotNull { normalizePropFieldElement(it, null) }
            is JsonObject -> element.entries.mapNotNull { (k, v) -> normalizePropFieldElement(v, k) }
            else -> emptyList()
        }
        return JsonArray(items)
    }

    private fun normalizePropFieldElement(elem: JsonElement, fallbackKey: String?): JsonObject? {
        if (elem is JsonPrimitive && fallbackKey != null) {
            val defVal = elem.contentOrNull ?: elem.toString()
            return JsonObject(
                mapOf(
                    "key" to JsonPrimitive(fallbackKey),
                    "label" to JsonPrimitive(fallbackKey),
                    "defaultValue" to JsonPrimitive(defVal)
                )
            )
        }
        val obj = elem as? JsonObject ?: return null
        val m = obj.toMutableMap()
        val key = (m["key"] as? JsonPrimitive)?.contentOrNull
            ?: (m["name"] as? JsonPrimitive)?.contentOrNull ?: fallbackKey ?: return null
        m["key"] = JsonPrimitive(key.trim())
        val label = (m["label"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        if (label.isEmpty()) m["label"] = JsonPrimitive(key.trim())
        if ("defaultValue" !in m && "default" in m) m["defaultValue"] = m.getValue("default")
        (m["defaultValue"] as? JsonPrimitive)?.let {
            m["defaultValue"] = if (it.isString) it else JsonPrimitive(it.booleanOrNull?.toString() ?: it.content)
        }
        return JsonObject(m)
    }

    private fun normalizeSpecObject(spec: JsonObject): JsonObject {
        val out = spec.toMutableMap()
        (out["body"] as? JsonArray)?.let { out["body"] = JsonArray(it.map(::normalizeNodeElement)) }
        (out["expandedBody"] as? JsonArray)?.let { out["expandedBody"] = JsonArray(it.map(::normalizeNodeElement)) }
        return JsonObject(out)
    }

    private fun normalizeNodeElement(elem: JsonElement): JsonElement {
        val obj = elem as? JsonObject ?: return elem
        val m = obj.toMutableMap()
        val typeLower = (m["type"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().lowercase(Locale.ROOT)
        NODE_ALIAS_PAIRS.forEach { (from, to) -> if (to !in m) m[from]?.let { m[to] = it } }
        if ("label" !in m && typeLower != "text") m["title"]?.let { m["label"] = it }
        normalizeNodePrimitives(m)
        (m["action"] as? JsonObject)?.let { m["action"] = normalizeActionObject(it) }
        (m["itemTemplate"] as? JsonObject)?.let { m["itemTemplate"] = normalizeNodeElement(it) }
        (m["children"] as? JsonArray)?.let { m["children"] = JsonArray(it.map(::normalizeNodeElement)) }
        return JsonObject(m)
    }

    private fun normalizeNodePrimitives(m: MutableMap<String, JsonElement>) {
        STRING_NODE_KEYS.forEach { key ->
            val prim = m[key] as? JsonPrimitive
            if (prim != null && !prim.isString) {
                m[key] = JsonPrimitive(prim.booleanOrNull?.toString() ?: prim.content)
            }
        }
        (m["maxItems"] as? JsonPrimitive)?.intOrNull?.let { m["maxItems"] = JsonPrimitive(it.coerceIn(1, 20)) }
    }

    private fun normalizeActionObject(action: JsonObject): JsonObject {
        val m = action.toMutableMap()
        val type = (m["type"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().lowercase(Locale.ROOT)
        if ("url" !in m) (m["href"] ?: m["link"])?.let { m["url"] = it }
        if ("message" !in m && type == "toast") (m["msg"] ?: m["text"])?.let { m["message"] = it }
        (m["value"] as? JsonPrimitive)?.let {
            m["value"] = if (it.isString) it else JsonPrimitive(it.booleanOrNull?.toString() ?: it.content)
        }
        return JsonObject(m)
    }
}

internal fun disambiguateCardId(
    baseId: String,
    contentBytes: ByteArray,
    existingIds: Set<String>,
    forceSuffixOnCollisionOnly: Boolean = true
): String {
    var candidate = baseId
    if (forceSuffixOnCollisionOnly && candidate in existingIds) {
        val digest = MessageDigest.getInstance("SHA-256").digest(contentBytes)
        val hash6 = digest.take(3).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xFF) }
        val hashed = "${baseId.take(56).trimEnd('.', '-', '_')}.$hash6"
        candidate = if (CustomCardManifestValidator.ID_REGEX.matches(hashed)) hashed else "user.card.$hash6"
    }
    var seq = 2
    while (candidate in existingIds) {
        val suffix = ".$seq"
        candidate = "${candidate.take(64 - suffix.length).trimEnd('.', '-', '_')}$suffix"
        seq++
    }
    return candidate
}
