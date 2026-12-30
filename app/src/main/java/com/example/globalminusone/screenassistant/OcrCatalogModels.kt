package com.example.globalminusone.screenassistant

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.system.update.GitHubHttpException
import com.example.globalminusone.system.update.GitHubReleaseApiClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean

internal const val MAX_OCR_METADATA_BYTES = 256 * 1024

internal data class CatalogHttpResponse(val code: Int, val body: ByteArray)

internal class CatalogHttpException(val code: Int, message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun interface CatalogHttp {
    fun get(url: String, accept: String?, maxBytes: Int): CatalogHttpResponse
}

internal object OcrCatalogNetwork : CatalogHttp {
    override fun get(url: String, accept: String?, maxBytes: Int): CatalogHttpResponse = try {
        GitHubReleaseApiClient.get(url, accept, maxBytes).let { CatalogHttpResponse(it.code, it.body) }
    } catch (e: GitHubHttpException) {
        throw CatalogHttpException(e.code, e.message ?: "HTTP ${e.code}", e)
    }
}

internal object OcrCatalogPolicy {
    private val atomEntryRegex = Regex(
        "<entry\\b[^>]*>(.*?)</entry>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val atomUpdatedRegex = Regex("<updated\\b[^>]*>([^<]+)</updated>", RegexOption.IGNORE_CASE)
    private val atomHrefRegex = Regex(
        """href\s*=\s*["']([^"']*?/misaka02/GlobalMinusOne/releases/tag/([^"/?#<]+))["']""",
        RegexOption.IGNORE_CASE
    )

    fun parseAtomReleaseTags(atomXml: String): List<String> {
        require(atomXml.contains("<feed", ignoreCase = true)) { "在线更新源返回了非目录内容" }
        data class Entry(val updated: String, val order: Int, val tag: String)
        return atomEntryRegex.findAll(atomXml).mapIndexedNotNull { index, match ->
            val block = match.groupValues[1]
            val rawTag = atomHrefRegex.find(block)?.groupValues?.get(2) ?: return@mapIndexedNotNull null
            val tag = runCatchingCancellable { URLDecoder.decode(rawTag, "UTF-8") }.getOrDefault(rawTag).trim()
            val invalid = !tag.startsWith("ocr-", true) || tag.isEmpty() || tag == "." || tag == ".." ||
                tag.any { it == '/' || it == '\\' || it.isISOControl() }
            if (invalid) null else Entry(
                atomUpdatedRegex.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty(),
                index,
                tag
            )
        }.sortedWith(compareByDescending<Entry> { it.updated }.thenBy { it.order }).map { it.tag }.distinct().toList()
    }

    fun normalizeMirrorPrefix(raw: String): String = GitHubReleaseApiClient.normalizeMirrorPrefix(raw)

    fun applyMirrorPrefix(officialUrl: String, mirrorPrefix: String): String =
        GitHubReleaseApiClient.applyMirrorPrefix(officialUrl, mirrorPrefix)
}

internal object OcrCancellableHttp {
    suspend fun <T> run(
        initialUrl: String,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 20_000,
        maxRedirects: Int = 8,
        onResponse: (HttpURLConnection, AtomicBoolean) -> T
    ): T = GitHubReleaseApiClient.runCancellableHttps(
        initialUrl, connectTimeoutMs, readTimeoutMs, maxRedirects, onResponse
    )
}

@Serializable
internal data class OcrFileAsset(val name: String, val url: String, val sha256: String, val bytes: Long) {
    init {
        require(sha256.matches(Regex("[a-f0-9]{64}")) && bytes in 1L..(112L * 1024 * 1024))
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null && uri.rawFragment == null)
        require(name.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,119}")))
    }
}

@Serializable
internal data class OcrModelPack(
    val id: String,
    val title: String,
    val detAsset: OcrFileAsset,
    val recAsset: OcrFileAsset,
    val dictAsset: OcrFileAsset? = null,
    val isCustom: Boolean = false
) {
    val files: List<OcrFileAsset>
        get() = listOfNotNull(detAsset, recAsset, dictAsset)
}

internal class NativeOcrReleaseIndexUnavailable(
    cause: Exception,
    message: String = "无法读取原生 OCR 引擎发布目录"
) : IOException(message, cause)

@Serializable
internal data class NativeOcrMember(
    val name: String,
    val executable: Boolean = false,
    val bytes: Long,
    val sha256: String
) {
    init {
        require(name in REQUIRED_MEMBERS) { "原生 OCR 包内包含未受支持的文件: $name" }
        require(bytes in 1L..(64L * 1024 * 1024)) { "原生 OCR 文件大小无效" }
        require(SHA256_RE.matches(sha256)) { "原生 OCR 文件 SHA-256 格式无效" }
    }

    companion object {
        val REQUIRED_MEMBERS = setOf("gmo-ocr-native", "libonnxruntime.so")
        private val SHA256_RE = Regex("[a-f0-9]{64}")
    }
}

internal class NativeOcrCatalog(jsonStr: String) {
    @Serializable
    private data class Manifest(
        val schemaVersion: Int,
        val revision: Long,
        val minAppVersionCode: Long,
        val abi: String,
        val version: String,
        val ortVersion: String,
        val revoked: Boolean = false,
        val archive: OcrFileAsset? = null,
        val files: List<NativeOcrMember> = emptyList(),
        val noticesUrl: String = "",
        val issuesUrl: String = ""
    )

    private val manifest = parser.decodeFromString<Manifest>(jsonStr)
    val revision: Long = manifest.revision
    val minAppVersionCode: Long = manifest.minAppVersionCode
    val abi: String = manifest.abi
    val version: String = manifest.version
    val ortVersion: String = manifest.ortVersion
    val revoked: Boolean = manifest.revoked
    val archive: OcrFileAsset? = manifest.archive
    val files: List<NativeOcrMember> = manifest.files

    init {
        require(manifest.schemaVersion == 1 && revision > 0 && minAppVersionCode > 0) { "原生 OCR 目录版本无效" }
        require(abi == "arm64-v8a") { "原生 OCR 仅支持 arm64-v8a" }
        require(VERSION_RE.matches(version)) { "原生 OCR 版本号无效" }
        if (revoked) {
            require(archive == null && files.isEmpty()) { "已撤回目录不可包含可执行文件" }
        } else {
            val arc = requireNotNull(archive) { "原生 OCR 目录缺少归档信息" }
            require(arc.name.endsWith(".zip")) { "原生 OCR 归档必须为 .zip" }
            require(files.map { it.name }.toSet() == NativeOcrMember.REQUIRED_MEMBERS && files.size == 2) {
                "原生 OCR 成员列表不完整"
            }
            require(files.single { it.name == "gmo-ocr-native" }.executable) { "缺少可执行标记" }
        }
    }

    companion object {
        private val VERSION_RE = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        private val parser = Json { ignoreUnknownKeys = true }
    }
}
