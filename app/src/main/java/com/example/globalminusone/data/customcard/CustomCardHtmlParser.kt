package com.example.globalminusone.data.customcard

import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal object CustomCardHtmlParser {
    private val SCRIPT_MANIFEST_REGEX = Regex(
        """<script\b[^>]*type\s*=\s*["']application/gmo-manifest\+json["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val ID_SCRIPT_MANIFEST_REGEX = Regex(
        """<script\b[^>]*id\s*=\s*["']gmo-manifest["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val COMMENT_MANIFEST_REGEX = Regex(
        """<!--\s*gmo-manifest\s*(\{.*?\})\s*-->""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val TITLE_REGEX = Regex(
        """<title\b[^>]*>(.*?)</title>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    fun looksLikeHtml(rawBytes: ByteArray, fileName: String): Boolean {
        val lowerName = fileName.lowercase(Locale.ROOT)
        if (lowerName.endsWith(".html") || lowerName.endsWith(".htm")) return true
        val head = rawBytes.copyOfRange(0, minOf(rawBytes.size, 512))
            .toString(Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .trimStart()
            .lowercase(Locale.ROOT)
        if (head.startsWith("{") || head.startsWith("[")) return false
        return head.startsWith("<!doctype html") ||
            head.startsWith("<html") ||
            head.startsWith("<!--") ||
            head.startsWith("<meta") ||
            head.startsWith("<style") ||
            head.startsWith("<div") ||
            head.startsWith("<script")
    }

    fun parseSingleHtml(
        rawBytes: ByteArray,
        fileName: String,
        json: Json,
        existingIds: Set<String> = emptySet()
    ): StagedCustomCardPackage {
        val html = rawBytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        require(html.isNotBlank()) { "HTML 卡片文件为空" }
        val embeddedRaw = extractEmbeddedManifestJson(html)
        val titleHint = extractTitleOrFileName(html, fileName)
        val manifest = if (embeddedRaw != null) {
            val obj = json.parseToJsonElement(embeddedRaw).jsonObject
            val normObj = CustomCardInputNormalizer.normalizeManifestJsonObject(obj, true, titleHint, rawBytes, existingIds)
            val normalized = json.encodeToString(JsonObject.serializer(), normObj)
            json.decodeFromString(CustomCardManifest.serializer(), normalized).also {
                require(it.runtime == CustomCardRuntime.WEBVIEW) {
                    "单文件 HTML 仅支持 WEBVIEW 运行时"
                }
            }
        } else {
            synthesizeDefaultManifest(rawBytes, fileName, html, existingIds)
        }
        val errors = CustomCardManifestValidator.validate(manifest)
        require(errors.isEmpty()) { errors.joinToString("\n") }
        val entryPath = manifest.entry.trim()
        val normalizedManifest = manifest.copy(entry = entryPath)
        val files = mapOf(
            CustomCardPackageStore.FILE_MANIFEST to json.encodeToString(CustomCardManifest.serializer(), normalizedManifest)
                .toByteArray(Charsets.UTF_8),
            entryPath to rawBytes
        )
        return StagedCustomCardPackage(normalizedManifest, files, declarativeSpec = null)
    }

    private fun extractEmbeddedManifestJson(html: String): String? {
        SCRIPT_MANIFEST_REGEX.find(html)?.let { match ->
            val candidate = match.groupValues[1].trim()
            if (candidate.isNotEmpty()) return candidate
        }
        ID_SCRIPT_MANIFEST_REGEX.find(html)?.let { match ->
            val candidate = match.groupValues[1].trim()
            if (candidate.isNotEmpty()) return candidate
        }
        COMMENT_MANIFEST_REGEX.find(html)?.let { match ->
            val candidate = match.groupValues[1].trim()
            if (candidate.isNotEmpty()) return candidate
        }
        return null
    }

    private fun extractTitleOrFileName(html: String, fileName: String): String {
        val rawStem = fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        val htmlTitle = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        return htmlTitle.ifBlank { rawStem.trim() }.ifBlank { "自定义网页卡片" }.take(48)
    }

    private fun synthesizeDefaultManifest(
        rawBytes: ByteArray,
        fileName: String,
        html: String,
        existingIds: Set<String> = emptySet()
    ): CustomCardManifest {
        val rawStem = fileName.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.')
        val cleanStem = rawStem.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9._-]+"), ".")
            .trim('.', '-', '_')
        val fallbackHash = shortHash(rawBytes)
        val candidateId = if (cleanStem.isNotEmpty()) "html.$cleanStem" else "html.card.$fallbackHash"
        val safeId = candidateId.take(64).trimEnd('.', '-', '_').ifEmpty { "html.card.$fallbackHash" }
        val baseId = if (CustomCardManifestValidator.ID_REGEX.matches(safeId)) safeId else "html.card.$fallbackHash"
        val finalId = disambiguateCardId(baseId, rawBytes, existingIds)

        val htmlTitle = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        val displayName = htmlTitle.ifBlank { rawStem.trim() }.ifBlank { "自定义网页卡片" }.take(48)

        return CustomCardManifest(
            schemaVersion = CUSTOM_CARD_SCHEMA_VERSION,
            id = finalId,
            name = displayName,
            version = "1.0.0",
            description = "独立 HTML/JS 卡片（未声明额外宿主权限）",
            runtime = CustomCardRuntime.WEBVIEW,
            entry = "index.html",
            defaultW = 32,
            defaultH = 16
        )
    }

    private fun shortHash(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.take(4).joinToString("") { b -> "%02x".format(Locale.ROOT, b.toInt() and 0xFF) }
    }
}
