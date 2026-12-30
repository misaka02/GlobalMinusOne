package com.example.globalminusone.system.update

import com.example.globalminusone.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

enum class AppUpdateChannel(val label: String, val summary: String) {
    STABLE("稳定版（推荐）", "仅检查正式发布的 vX.Y.Z 版本"),
    PRERELEASE("抢先体验版", "同时检查 pre-vX.Y.Z 预发布测试版本")
}

data class AppUpdateRelease(
    val tagName: String,
    val versionName: String,
    val isPrerelease: Boolean,
    val title: String,
    val notes: String,
    val publishedAt: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String,
    val sha256SumsUrl: String,
    val htmlUrl: String
)

/**
 * Pure release-selection, SemVer comparison, SHA-256 parsing, and 4-layer APK security validator
 * for GitHub Releases online updates.
 */
object AppUpdatePolicy {
    const val MAX_APK_BYTES: Long = 25L * 1024 * 1024
    const val MAX_RELEASES_JSON_BYTES: Int = 2 * 1024 * 1024
    const val MAX_SHA256SUMS_BYTES: Int = 64 * 1024
    val EXPECTED_PACKAGE_NAME: String = BuildConfig.APPLICATION_ID
    const val EXPECTED_SIGNING_CERT_SHA256: String =
        "09810847f1f35a8ca6ff2f9ab901699fb25e04c870fc54bf03dd3a098441e007"
    const val SHA256SUMS_ASSET_NAME: String = "SHA256SUMS.txt"

    private val tagRegex = Regex("^(pre-)?v(\\d+\\.\\d+\\.\\d+)$")
    private val semVerRegex = Regex("^(?:pre-)?v?(\\d+)\\.(\\d+)\\.(\\d+)(?:[-+].*)?$")
    private val releaseApkRegex = Regex("^GlobalMinusOne-v\\d+\\.\\d+\\.\\d+-release-[A-Za-z0-9._-]+\\.apk$")
    private val digestRegex = Regex("^sha256:([0-9a-fA-F]{64})$")
    private val hex64Regex = Regex("^[0-9a-fA-F]{64}$")
    private val sha256LineRegex = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
    private val inlineHex64Regex = Regex("\\b([0-9a-fA-F]{64})\\b")
    private val atomEntryRegex = Regex("<entry\\b[^>]*>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val atomTagHrefRegex =
        Regex("href=\"${Regex.escape(GITHUB_OFFICIAL_RELEASES_BASE)}/tag/([^\"]+)\"")
    private val atomIdTagRegex = Regex("<id>[^<]*/([^/<]+)</id>")
    private val atomTitleRegex = Regex("<title[^>]*>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val atomUpdatedRegex = Regex("<updated[^>]*>(.*?)</updated>", RegexOption.DOT_MATCHES_ALL)
    private val atomContentRegex = Regex("<content[^>]*>(.*?)</content>", RegexOption.DOT_MATCHES_ALL)
    private val htmlTagRegex = Regex("<[^>]+>")
    private val blankLinesRegex = Regex("\n{3,}")

    internal class AtomReleaseCandidate(
        val tagName: String,
        val versionName: String,
        val isPrerelease: Boolean,
        val title: String,
        val notes: String,
        val publishedAt: String,
        val htmlUrl: String
    )

    fun parseSemVer(raw: String): List<Int>? {
        val m = semVerRegex.matchEntire(raw.trim()) ?: return null
        return listOf(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    }

    fun compareSemVer(a: String, b: String): Int {
        val pa = parseSemVer(a) ?: return 0
        val pb = parseSemVer(b) ?: return 0
        for (i in 0..2) {
            if (pa[i] != pb[i]) return pa[i].compareTo(pb[i])
        }
        return 0
    }

    fun isPrereleaseVersionName(rawVersion: String): Boolean {
        val clean = rawVersion.trim().lowercase()
        return clean.startsWith("pre-") ||
            clean.contains("-pre") ||
            clean.contains("-beta") ||
            clean.contains("-alpha") ||
            clean.contains("-rc")
    }

    fun isNewerVersion(
        candidateVersion: String,
        candidatePrerelease: Boolean,
        currentVersion: String,
        currentIsPrerelease: Boolean = isPrereleaseVersionName(currentVersion)
    ): Boolean {
        val cmp = compareSemVer(candidateVersion, currentVersion)
        return cmp > 0 || (cmp == 0 && currentIsPrerelease && !candidatePrerelease)
    }

    internal class ParsedReleasesPage(
        val rawItemCount: Int,
        val eligibleReleaseCount: Int,
        val bestNewerRelease: AppUpdateRelease?
    )

    internal fun parseReleasesPage(
        rawJson: String,
        channel: AppUpdateChannel,
        currentVersion: String,
        currentIsPrerelease: Boolean = isPrereleaseVersionName(currentVersion)
    ): ParsedReleasesPage {
        val arr = Json.parseToJsonElement(rawJson) as? JsonArray ?: error("无效的 GitHub Release 列表")
        val eligible = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            parseSingleRelease(obj, channel)
        }
        val best = eligible.filter { cand ->
            isNewerVersion(cand.versionName, cand.isPrerelease, currentVersion, currentIsPrerelease)
        }.maxWithOrNull(
            Comparator { a, b ->
                val cmp = compareSemVer(a.versionName, b.versionName)
                if (cmp != 0) cmp else compareValues(!a.isPrerelease, !b.isPrerelease)
            }
        )
        return ParsedReleasesPage(arr.size, eligible.size, best)
    }

    fun parseReleasesJson(
        rawJson: String,
        channel: AppUpdateChannel,
        currentVersion: String,
        currentIsPrerelease: Boolean = isPrereleaseVersionName(currentVersion)
    ): AppUpdateRelease? = parseReleasesPage(rawJson, channel, currentVersion, currentIsPrerelease).bestNewerRelease

    private fun parseSingleRelease(rel: JsonObject, channel: AppUpdateChannel): AppUpdateRelease? {
        if ((rel["draft"] as? JsonPrimitive)?.booleanOrNull != false) return null
        val tag = rel.str("tag_name")?.trim().orEmpty()
        if (tag.startsWith("ocr-", ignoreCase = true)) return null
        val tagMatch = tagRegex.matchEntire(tag) ?: return null
        val versionName = tagMatch.groupValues[2]
        val isPrerelease = tagMatch.groupValues[1].isNotEmpty() ||
            ((rel["prerelease"] as? JsonPrimitive)?.booleanOrNull == true)
        if (channel == AppUpdateChannel.STABLE && isPrerelease) return null
        val assets = (rel["assets"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return null
        val apkAsset = findOfficialReleaseApkAsset(assets, tag, versionName) ?: return null
        val apkName = apkAsset.str("name") ?: return null
        val apkSize = (apkAsset["size"] as? JsonPrimitive)?.longOrNull ?: return null
        val notes = rel.str("body").orEmpty()
        val digestSha = apkAsset.str("digest")?.let { digestRegex.matchEntire(it)?.groupValues?.get(1)?.lowercase() }
        val expectedSumsUrl = "$GITHUB_OFFICIAL_RELEASES_BASE/download/$tag/$SHA256SUMS_ASSET_NAME"
        val sumsUrl = assets.firstOrNull {
            it.str("name") == SHA256SUMS_ASSET_NAME &&
                it.str("state") == "uploaded" &&
                it.str("browser_download_url") == expectedSumsUrl
        }?.str("browser_download_url").orEmpty()

        return AppUpdateRelease(
            tagName = tag,
            versionName = tagMatch.groupValues[2],
            isPrerelease = isPrerelease,
            title = rel.str("name").orEmpty().ifBlank { "GlobalMinusOne $tag" },
            notes = notes,
            publishedAt = rel.str("published_at").orEmpty(),
            apkAssetName = apkName,
            apkDownloadUrl = "$GITHUB_OFFICIAL_RELEASES_BASE/download/$tag/$apkName",
            apkSizeBytes = apkSize,
            expectedSha256 = digestSha ?: parseSha256FromReleaseNotes(notes, apkName).orEmpty(),
            sha256SumsUrl = sumsUrl,
            htmlUrl = rel.str("html_url").orEmpty().ifBlank { "$GITHUB_OFFICIAL_RELEASES_BASE/tag/$tag" }
        )
    }

    private fun findOfficialReleaseApkAsset(
        assets: List<JsonObject>,
        tag: String,
        expectedVersion: String
    ): JsonObject? {
        val expectedPrefix = "GlobalMinusOne-v$expectedVersion-release-"
        return assets.firstOrNull { asset ->
            val name = asset.str("name").orEmpty()
            val size = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0L
            name.startsWith(expectedPrefix) &&
                releaseApkRegex.matches(name) &&
                asset.str("state") == "uploaded" &&
                size in 1L..MAX_APK_BYTES &&
                asset.str("browser_download_url") == "$GITHUB_OFFICIAL_RELEASES_BASE/download/$tag/$name"
        }
    }

    fun parseSha256Sums(content: String, assetName: String): String? {
        val target = assetName.trim()
        if (target.isEmpty()) return null
        return content.lineSequence().firstNotNullOfOrNull { rawLine ->
            val line = rawLine.trim()
            val m = if (line.isNotEmpty() && !line.startsWith("#")) sha256LineRegex.matchEntire(line) else null
            val file = m?.groupValues?.get(2)?.trim()?.substringAfterLast('/')?.substringAfterLast('\\')
            if (m != null && file == target) m.groupValues[1].lowercase() else null
        }
    }

    internal fun parseAtomReleasesXml(
        atomXml: String,
        channel: AppUpdateChannel,
        currentVersion: String,
        currentIsPrerelease: Boolean = isPrereleaseVersionName(currentVersion)
    ): List<AtomReleaseCandidate> {
        require(atomXml.contains("<feed", ignoreCase = true)) { "无效的 GitHub Releases Atom 响应" }
        return atomEntryRegex.findAll(atomXml).mapNotNull { match ->
        val body = match.groupValues[1]
        val tag = (atomTagHrefRegex.find(body) ?: atomIdTagRegex.find(body))?.groupValues?.get(1)?.trim().orEmpty()
        val tagMatch = if (tag.startsWith("ocr-", ignoreCase = true)) null else tagRegex.matchEntire(tag)
        if (tagMatch == null) return@mapNotNull null
        val versionName = tagMatch.groupValues[2]
        val isPrerelease = tagMatch.groupValues[1].isNotEmpty()
        if (channel == AppUpdateChannel.STABLE && isPrerelease) return@mapNotNull null
        if (!isNewerVersion(versionName, isPrerelease, currentVersion, currentIsPrerelease)) return@mapNotNull null
        val rawTitle = atomTitleRegex.find(body)?.groupValues?.get(1)?.trim().orEmpty()
        val rawContent = atomContentRegex.find(body)?.groupValues?.get(1).orEmpty()
        val decodedNotes = unescapeXmlEntities(htmlTagRegex.replace(unescapeXmlEntities(rawContent), "\n"))
            .lines().map { it.trim() }.joinToString("\n").replace(blankLinesRegex, "\n\n").trim()
        AtomReleaseCandidate(
            tagName = tag,
            versionName = versionName,
            isPrerelease = isPrerelease,
            title = unescapeXmlEntities(rawTitle).ifBlank { "GlobalMinusOne $tag" },
            notes = decodedNotes,
            publishedAt = atomUpdatedRegex.find(body)?.groupValues?.get(1)?.trim().orEmpty(),
            htmlUrl = "$GITHUB_OFFICIAL_RELEASES_BASE/tag/$tag"
        )
    }.sortedWith(
        Comparator { a, b ->
            val cmp = compareSemVer(b.versionName, a.versionName)
            if (cmp != 0) cmp else compareValues(!b.isPrerelease, !a.isPrerelease)
        }
    ).toList()
    }

    fun findOfficialApkAndSha(
        expectedVersion: String,
        sumsText: String? = null,
        notes: String = ""
    ): Pair<String, String>? {
        val expectedPrefix = "GlobalMinusOne-v$expectedVersion-release-"
        if (!sumsText.isNullOrBlank()) {
            sumsText.lineSequence().firstNotNullOfOrNull { rawLine ->
                val line = rawLine.trim()
                val m = if (line.isNotEmpty() && !line.startsWith("#")) sha256LineRegex.matchEntire(line) else null
                val file = m?.groupValues?.get(2)?.trim()?.substringAfterLast('/')?.substringAfterLast('\\')
                if (m != null && file != null && file.startsWith(expectedPrefix) && releaseApkRegex.matches(file)) {
                    file to m.groupValues[1].lowercase()
                } else null
            }?.let { return it }
        }
        if (notes.isNotBlank()) {
            val pattern = Regex("GlobalMinusOne-v${Regex.escape(expectedVersion)}-release-[A-Za-z0-9._-]+\\.apk")
            val apkName = pattern.find(notes)?.value?.takeIf { releaseApkRegex.matches(it) }
            val sha = apkName?.let { parseSha256FromReleaseNotes(notes, it) }
            if (apkName != null && sha != null) return apkName to sha
        }
        return null
    }

    fun parseSha256FromReleaseNotes(notes: String, assetName: String): String? {
        if (notes.isBlank() || assetName.isBlank()) return null
        val lines = notes.lines()
        for (i in lines.indices) {
            val line = lines[i]
            if (!line.contains(assetName, ignoreCase = true)) continue
            inlineHex64Regex.find(line)?.groupValues?.get(1)?.lowercase()?.let { return it }
            lines.getOrNull(i + 1)?.let { next ->
                inlineHex64Regex.find(next)?.groupValues?.get(1)?.lowercase()?.let { return it }
            }
        }
        return null
    }

    fun validateDownloadedApkMetadata(
        actualSha256: String,
        expectedSha256: String,
        archivePackageName: String?,
        archiveVersionCode: Long,
        currentVersionCode: Long,
        archiveSignerSha256s: Set<String>,
        expectedCertSha256: String = EXPECTED_SIGNING_CERT_SHA256,
        expectedPackageName: String = EXPECTED_PACKAGE_NAME
    ) {
        val normExpected = expectedSha256.trim().lowercase()
        val normActual = actualSha256.trim().lowercase()
        require(hex64Regex.matches(normExpected)) { "官方发布缺少有效的 APK SHA-256 校验值，已拒绝安装" }
        check(normActual == normExpected) { "安装包 SHA-256 校验失败，文件可能已损坏或被篡改" }
        check(archivePackageName == expectedPackageName) {
            "安装包应用 ID 不匹配（${archivePackageName ?: "未知"}，期望 $expectedPackageName），已拒绝安装"
        }
        check(archiveVersionCode > currentVersionCode) {
            "安装包版本号（$archiveVersionCode）不高于当前版本（$currentVersionCode），已阻止降级或重复安装"
        }
        val normCert = expectedCertSha256.trim().lowercase()
        val normSigners = archiveSignerSha256s.map { it.trim().lowercase() }.toSet()
        check(normSigners.size == 1 && normSigners.single() == normCert) {
            "安装包签名证书与本机已安装版本不一致，已拒绝安装"
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

private fun unescapeXmlEntities(raw: String): String = raw
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&amp;", "&")
