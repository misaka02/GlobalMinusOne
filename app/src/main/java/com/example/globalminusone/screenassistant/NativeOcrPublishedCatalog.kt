package com.example.globalminusone.screenassistant

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.system.update.GITHUB_OFFICIAL_RELEASES_BASE
import com.example.globalminusone.system.update.GITHUB_REPO_API_BASE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException

/**
 * Verifies, caches, and monotonically refreshes the published ARM64 native OCR catalog
 * from the official GitHub Releases API (anti-rollback + revocation enforced).
 */
internal class NativeOcrPublishedCatalog(
    directory: File,
    private val appVersionCode: Long,
    private val http: CatalogHttp = OcrCatalogNetwork,
    private val mirrorPrefixProvider: () -> String = { "" }
) {
    private val accepted = File(directory, "published-native-catalog-v1.json")

    fun cached(): NativeOcrCatalog? =
        if (accepted.exists()) {
            runCatchingCancellable { parse(OcrAssetStorageSupport.readMetadata(accepted)) }.getOrNull()
        } else {
            null
        }

    private fun parse(raw: String) = NativeOcrCatalog(raw).also {
        check(it.minAppVersionCode <= appVersionCode) { "原生 OCR 引擎需要更新主程序" }
    }

    suspend fun refresh(): NativeOcrCatalog? = withContext(Dispatchers.IO) {
        refreshGate.withLock {
            val known = cached()
            val mirror = runCatchingCancellable {
                OcrCatalogPolicy.normalizeMirrorPrefix(mirrorPrefixProvider())
            }.getOrDefault("")
            val source = resolveLatestSource() ?: run {
                check(known == null) { "原生 OCR 更新目录暂不可用，已保留现有校验状态" }
                return@withLock null
            }
            val resp = downloadCatalogWithFallback(source.url, mirror)
            verifyAndCommitCatalog(source, resp, known)
        }
    }

    private fun resolveLatestSource(): ReleaseSource? = try {
        fetchApi(http)
    } catch (err: NativeOcrReleaseIndexUnavailable) {
        throw NativeOcrReleaseIndexUnavailable(
            err,
            "无法从官方 GitHub API 获取可信校验摘要，已拒绝从未认证来源更新原生 OCR"
        )
    }

    private fun downloadCatalogWithFallback(officialUrl: String, mirror: String): CatalogHttpResponse {
        val urls = buildList {
            if (mirror.isNotEmpty()) add(OcrCatalogPolicy.applyMirrorPrefix(officialUrl, mirror))
            add(officialUrl)
        }.distinct()
        var lastErr: Throwable? = null
        for (url in urls) {
            val attempt = runCatchingCancellable { http.get(url, null, MAX_OCR_METADATA_BYTES) }
            val resp = attempt.getOrNull()
            if (resp != null && resp.code == 200) return resp
            lastErr = if (resp != null) CatalogHttpException(resp.code, "HTTP ${resp.code}") else attempt.exceptionOrNull()
        }
        throw (lastErr ?: IOException("原生 OCR 目录下载失败"))
    }

    private fun verifyAndCommitCatalog(
        source: ReleaseSource,
        resp: CatalogHttpResponse,
        known: NativeOcrCatalog?
    ): NativeOcrCatalog {
        check(resp.body.size.toLong() == source.size) { "原生 OCR 目录下载不完整" }
        check(OcrAssetStorageSupport.sha256Hex(resp.body) == source.sha256) { "原生 OCR 目录校验值不匹配" }
        val raw = resp.body.decodeToString(throwOnInvalidSequence = true)
        val incoming = parse(raw)
        check(incoming.revision == source.revision) { "原生 OCR 目录修订号与发布标签不一致" }
        if (!incoming.revoked) {
            val arc = requireNotNull(incoming.archive)
            check(arc.url == "$OFFICIAL_RELEASES/download/${source.tag}/${arc.name}") {
                "原生 OCR 下载地址不属于当前官方发布"
            }
        }
        if (known != null) {
            check(incoming.revision >= known.revision) { "已拒绝回退到旧版原生 OCR 目录" }
            if (incoming.revision == known.revision) {
                check(raw == OcrAssetStorageSupport.readMetadata(accepted)) { "同版本原生 OCR 目录内容发生篡改" }
                return known
            }
        }
        OcrAssetStorageSupport.writeMetadata(accepted, raw)
        return incoming
    }

    private data class ReleaseSource(
        val revision: Long,
        val tag: String,
        val url: String,
        val size: Long,
        val sha256: String
    )

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun fetchApi(http: CatalogHttp): ReleaseSource? {
        val (rev, rel) = findLatestNativeRelease(http) ?: return null
        return parseReleaseSource(rev, rel)
    }

    private fun findLatestNativeRelease(http: CatalogHttp): Pair<Long, JsonObject>? {
        var latest: Pair<Long, JsonObject>? = null
        for (page in 1..4) {
            val resp = try {
                http.get("$GITHUB_API/releases?per_page=100&page=$page", null, 2 * 1024 * 1024)
            } catch (e: CatalogHttpException) {
                throw NativeOcrReleaseIndexUnavailable(e)
            } catch (e: IOException) {
                throw NativeOcrReleaseIndexUnavailable(e)
            }
            check(resp.code == 200) { "无法检查在线原生 OCR 发布" }
            val arr = Json.parseToJsonElement(resp.body.decodeToString(throwOnInvalidSequence = true)) as? JsonArray
                ?: error("无效的 GitHub 发布列表")
            latest = pickHigherNativeRelease(arr, latest)
            if (arr.size < 100) break
        }
        return latest
    }

    private fun pickHigherNativeRelease(
        arr: JsonArray,
        current: Pair<Long, JsonObject>?
    ): Pair<Long, JsonObject>? {
        var latest = current
        for (item in arr) {
            val rel = item as? JsonObject ?: continue
            val isDraft = (rel["draft"] as? JsonPrimitive)?.booleanOrNull != false
            val isPrerelease = (rel["prerelease"] as? JsonPrimitive)?.booleanOrNull != false
            if (isDraft || isPrerelease) continue
            val tag = rel.str("tag_name") ?: continue
            val rev = TAG.matchEntire(tag)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            if (rev > (latest?.first ?: 0L)) latest = rev to rel
        }
        return latest
    }

    private fun parseReleaseSource(rev: Long, rel: JsonObject): ReleaseSource {
        val tag = requireNotNull(rel.str("tag_name"))
        val assets = rel["assets"] as? JsonArray ?: error("原生 OCR 发布缺少附件")
        val cat = assets.filterIsInstance<JsonObject>().singleOrNull { it.str("name") == CATALOG_NAME }
            ?: error("原生 OCR 发布缺少目录文件")
        val size = (cat["size"] as? JsonPrimitive)?.longOrNull ?: 0L
        val sum = cat.str("digest")?.takeIf { DIGEST.matches(it) }?.removePrefix("sha256:")
            ?: error("原生 OCR 目录缺少 SHA-256")
        val url = "$OFFICIAL_RELEASES/download/$tag/$CATALOG_NAME"
        val validMeta = cat.str("state") == "uploaded" &&
            cat.str("browser_download_url") == url &&
            size in 1L..MAX_OCR_METADATA_BYTES.toLong()
        check(validMeta) { "原生 OCR 目录发布元数据无效" }
        return ReleaseSource(rev, tag, url, size, sum)
    }

    companion object {
        private const val GITHUB_API = GITHUB_REPO_API_BASE
        private const val OFFICIAL_RELEASES = GITHUB_OFFICIAL_RELEASES_BASE
        private const val CATALOG_NAME = "native-ocr-catalog-v1.json"
        private val DIGEST = Regex("sha256:[0-9a-f]{64}")
        private val TAG = Regex("ocr-native-arm64-v([1-9][0-9]{0,17})")
        private val refreshGate = Mutex()
    }
}
