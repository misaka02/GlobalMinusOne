package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 25_000
private const val MAX_ENCRYPTED_DOWNLOAD_BYTES = NativeBackupCodec.MAX_ARCHIVE_BYTES + 1024 * 1024

internal sealed interface WebDavUploadOutcome {
    data class Success(val summary: String) : WebDavUploadOutcome
    data class Conflict(val remoteValidator: String) : WebDavUploadOutcome
}

internal data class WebDavDownloadPreview(
    val backup: DecodedNativeBackup,
    val remoteValidator: String
)

private data class RemoteProbe(
    val exists: Boolean,
    val validator: String,
    val etag: String,
    val uncertain: Boolean = false
)

internal object WebDavSyncClient {

    suspend fun testConnection(
        config: WebDavSyncConfig,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<String> = withContext(ioDispatcher) {
        val baseUrl = WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(config.serverUrl, verifyDnsOnConnect = true)
            .getOrElse { return@withContext Result.failure(it) }
        WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl,
            config.remotePath,
            verifyDnsOnConnect = true
        ).getOrElse { return@withContext Result.failure(it) }
        runCatchingIo {
            val collectionUrl = ensureTrailingSlashUrl(baseUrl)
            val code = executeOptionsWithSameOriginRedirects(collectionUrl, config)
            classifyOptionsStatus(code)
        }
    }

    suspend fun uploadEncryptedSnapshot(
        context: Context,
        repository: MinusOneRepository,
        config: WebDavSyncConfig,
        forceOverwrite: Boolean = false,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<WebDavUploadOutcome> = withContext(ioDispatcher) {
        val baseUrl = WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(config.serverUrl, verifyDnsOnConnect = true)
            .getOrElse { return@withContext Result.failure(it) }
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl,
            config.remotePath,
            verifyDnsOnConnect = true
        ).getOrElse { return@withContext Result.failure(it) }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先设置至少 6 位端到端加密口令"))
        }
        runCatchingIo {
            executeVerifiedUpload(context, repository, baseUrl, targetUrl, config, forceOverwrite)
        }
    }

    private fun executeVerifiedUpload(
        context: Context,
        repository: MinusOneRepository,
        baseUrl: URL,
        targetUrl: URL,
        config: WebDavSyncConfig,
        forceOverwrite: Boolean
    ): WebDavUploadOutcome {
        val probe = if (!forceOverwrite) probeRemoteValidator(targetUrl, config) else RemoteProbe(false, "", "")
        if (!forceOverwrite && (probe.uncertain || hasRemoteConflict(config.lastRemoteValidator, probe.exists, probe.validator))) {
            return WebDavUploadOutcome.Conflict(probe.validator.ifBlank { "远端存在较新或不可校验的备份" })
        }
        val baos = ByteArrayOutputStream()
        val payload = NativeBackupStore(context, repository).export(baos)
        val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(baos.toByteArray(), config.encryptionPassphrase)
        val ifMatch = probe.etag.takeIf { probe.exists && !forceOverwrite }
        val ifNoneMatch = !probe.exists && !forceOverwrite
        var (putCode, putValidator) = uploadBytes(targetUrl, encrypted, config, ifMatch, ifNoneMatch)
        if (putCode == 404 || putCode == 409) {
            ensureParentDirectories(baseUrl, targetUrl, config)
            val retryResult = uploadBytes(targetUrl, encrypted, config, ifMatch, ifNoneMatch)
            putCode = retryResult.first
            putValidator = retryResult.second
        }
        if (putCode == 412) {
            return WebDavUploadOutcome.Conflict("远端快照在上传期间已更新（HTTP 412）")
        }
        require(putCode in 200..299) { formatHttpError("上传失败", putCode) }
        val resolvedValidator = putValidator.ifBlank { probeRemoteValidator(targetUrl, config).validator }
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date())
        val summary = "$stamp 已上传（${payload.state.pages.size} 页 · ${encrypted.size / 1024} KB）"
        WebDavSyncCredentialsStore.updateLastSyncMetadata(context, summary, resolvedValidator)
        return WebDavUploadOutcome.Success(summary)
    }

    suspend fun downloadAndPreviewSnapshot(
        context: Context,
        repository: MinusOneRepository,
        config: WebDavSyncConfig,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<WebDavDownloadPreview> = withContext(ioDispatcher) {
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl,
            config.remotePath,
            verifyDnsOnConnect = true
        ).getOrElse { return@withContext Result.failure(it) }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先填写至少 6 位端到端解密口令"))
        }
        runCatchingIo {
            val (encrypted, validator) = downloadBoundedBytes(targetUrl, config)
            val plainZip = WebDavEncryptedArchiveCodec.decryptSnapshot(encrypted, config.encryptionPassphrase)
            val preview = NativeBackupStore(context, repository).preview(ByteArrayInputStream(plainZip))
            WebDavDownloadPreview(preview, validator)
        }
    }

    internal fun isAcceptableMkcolStatus(code: Int): Boolean = code in 200..299 || code == 405

    internal fun hasRemoteConflict(localValidator: String, remoteExists: Boolean, remoteValidator: String): Boolean {
        if (!remoteExists) return false
        val local = localValidator.trim()
        val remote = remoteValidator.trim()
        if (local.isEmpty() || remote.isEmpty()) return true
        return remote != local
    }

    /** Computes intermediate directory URLs using raw encoded paths so spaces/non-ASCII segments match cleanly. */
    internal fun computeWebDavParentDirs(baseUrl: URL, targetUrl: URL): List<URL> {
        val basePath = (baseUrl.toURI().rawPath ?: baseUrl.path).trimEnd('/')
        val fullRawPath = targetUrl.toURI().rawPath ?: targetUrl.path
        val fullDirPath = fullRawPath.substringBeforeLast('/', "").trimEnd('/')
        if (fullDirPath.length <= basePath.length || !fullDirPath.startsWith(basePath)) return emptyList()
        val rel = fullDirPath.removePrefix(basePath).trim('/')
        if (rel.isEmpty()) return emptyList()
        var cur = basePath
        val prefix = "${targetUrl.protocol}://${targetUrl.authority}"
        return rel.split('/').filter { it.isNotEmpty() }.map { seg ->
            cur = "$cur/$seg"
            URL("$prefix$cur/")
        }
    }

    private fun probeRemoteValidator(targetUrl: URL, config: WebDavSyncConfig): RemoteProbe {
        val conn = openAuthedConnection(targetUrl, "HEAD", config)
        return try {
            val code = conn.responseCode
            when {
                code in 200..299 -> RemoteProbe(true, extractValidator(conn), extractEtag(conn))
                code == 404 || code == 410 -> RemoteProbe(false, "", "")
                code == 405 || code == 501 -> probeRemoteByRangeGet(targetUrl, config)
                else -> throw IllegalStateException(formatHttpError("校验远端版本失败", code))
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun probeRemoteByRangeGet(targetUrl: URL, config: WebDavSyncConfig): RemoteProbe {
        val conn = openAuthedConnection(targetUrl, "GET", config).apply {
            setRequestProperty("Range", "bytes=0-0")
        }
        return try {
            val code = conn.responseCode
            when {
                code == 200 || code == 206 -> RemoteProbe(true, extractValidator(conn), extractEtag(conn))
                code == 404 || code == 410 -> RemoteProbe(false, "", "")
                else -> RemoteProbe(exists = true, validator = "", etag = "", uncertain = true)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractEtag(conn: HttpURLConnection): String = conn.getHeaderField("ETag")?.trim().orEmpty()

    private fun extractValidator(conn: HttpURLConnection): String {
        val etag = extractEtag(conn)
        val modified = conn.getHeaderField("Last-Modified")?.trim().orEmpty()
        return etag.ifBlank { modified }
    }

    private fun ensureParentDirectories(baseUrl: URL, targetUrl: URL, config: WebDavSyncConfig) {
        val authHeader = buildBasicAuthHeader(config)
        computeWebDavParentDirs(baseUrl, targetUrl).forEach { dirUrl ->
            val code = WebDavMkcolSocketClient.mkcol(dirUrl, authHeader, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
            check(isAcceptableMkcolStatus(code)) { formatHttpError("创建远端目录失败", code) }
        }
    }

    private fun uploadBytes(
        targetUrl: URL,
        bytes: ByteArray,
        config: WebDavSyncConfig,
        ifMatchEtag: String? = null,
        ifNoneMatchAny: Boolean = false
    ): Pair<Int, String> {
        val conn = openAuthedConnection(targetUrl, "PUT", config).apply {
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Content-Type", "application/octet-stream")
            if (!ifMatchEtag.isNullOrBlank()) {
                setRequestProperty("If-Match", ifMatchEtag)
            } else if (ifNoneMatchAny) {
                setRequestProperty("If-None-Match", "*")
            }
        }
        return try {
            conn.outputStream.use { it.write(bytes) }
            conn.responseCode to extractValidator(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadBoundedBytes(targetUrl: URL, config: WebDavSyncConfig): Pair<ByteArray, String> {
        val conn = openAuthedConnection(targetUrl, "GET", config)
        return try {
            val code = conn.responseCode
            require(code in 200..299) { formatHttpError("拉取远端备份失败", code) }
            val validator = extractValidator(conn)
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_ENCRYPTED_DOWNLOAD_BYTES) { "远端备份体积超过安全限制" }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            bytes to validator
        } finally {
            conn.disconnect()
        }
    }
}

private fun buildBasicAuthHeader(config: WebDavSyncConfig): String? {
    if (config.username.isBlank() && config.password.isEmpty()) return null
    val token = Base64.getEncoder()
        .encodeToString("${config.username}:${config.password}".toByteArray(Charsets.UTF_8))
    return "Basic $token"
}

private fun ensureTrailingSlashUrl(url: URL): URL {
    val rawPath = url.toURI().rawPath ?: url.path
    if (rawPath.endsWith('/')) return url
    val portPart = if (url.port > 0) ":${url.port}" else ""
    val hostPart = if (':' in url.host && !url.host.startsWith("[")) "[${url.host}]" else url.host
    return URL("${url.protocol}://$hostPart$portPart$rawPath/")
}

private fun sameOrigin(a: URL, b: URL): Boolean {
    val portA = a.port.takeIf { it > 0 } ?: a.defaultPort
    val portB = b.port.takeIf { it > 0 } ?: b.defaultPort
    return a.protocol.equals(b.protocol, ignoreCase = true) &&
        a.host.equals(b.host, ignoreCase = true) &&
        portA == portB
}

private fun executeOptionsWithSameOriginRedirects(startUrl: URL, config: WebDavSyncConfig, maxHops: Int = 2): Int {
    var current = startUrl
    for (hop in 0..maxHops) {
        val conn = openAuthedConnection(current, "OPTIONS", config)
        try {
            val code = conn.responseCode
            if (code !in setOf(301, 302, 307, 308)) return code
            if (hop == maxHops) throw IllegalStateException("WebDAV 服务重定向次数过多（HTTP $code）")
            val location = conn.getHeaderField("Location")?.trim().orEmpty()
            require(location.isNotEmpty()) { "WebDAV 重定向缺少 Location 头（HTTP $code）" }
            val next = URL(current, location)
            check(sameOrigin(current, next)) { "已拦截 WebDAV 跨源重定向（不允许向第三方发送凭据）" }
            WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(next.toString(), verifyDnsOnConnect = true).getOrThrow()
            current = next
        } finally {
            conn.disconnect()
        }
    }
    throw IllegalStateException("WebDAV 连接测试失败")
}

private fun openAuthedConnection(url: URL, method: String, config: WebDavSyncConfig): HttpURLConnection =
    (url.openConnection() as HttpURLConnection).apply {
        requestMethod = method
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        buildBasicAuthHeader(config)?.let { setRequestProperty("Authorization", it) }
    }

private fun classifyOptionsStatus(code: Int): String = when {
    code in 200..299 -> "连接成功（HTTP $code）"
    code == 401 || code == 403 -> throw IllegalStateException("WebDAV 账号或应用密码认证失败（HTTP $code）")
    else -> throw IllegalStateException("服务器响应异常（HTTP $code）")
}

private fun formatHttpError(prefix: String, code: Int): String = when (code) {
    401, 403 -> "$prefix：WebDAV 账号或密码认证失败（HTTP $code）"
    404 -> "$prefix：远端目录或文件不存在（HTTP 404）"
    else -> "$prefix（HTTP $code）"
}

private inline fun <T> runCatchingIo(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: IOException) {
    Result.failure(IllegalStateException("网络读写失败：${e.localizedMessage ?: "连接超时或服务器不可达"}", e))
} catch (e: IllegalArgumentException) {
    Result.failure(e)
} catch (e: IllegalStateException) {
    Result.failure(e)
}
