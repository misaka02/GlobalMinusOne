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

internal class WebDavHttpException(val statusCode: Int, message: String) : IOException(message)

internal sealed interface WebDavUploadOutcome {
    data class Success(val summary: String) : WebDavUploadOutcome
    data class Conflict(val remoteValidator: String) : WebDavUploadOutcome
}

internal data class WebDavDownloadPreview(
    val backup: DecodedNativeBackup,
    val remoteValidator: String,
    val isPrimarySnapshot: Boolean = true,
    val configGeneration: Long = 0L
)

internal data class RemoteProbe(
    val exists: Boolean,
    val validator: String,
    val etag: String,
    val uncertain: Boolean = false,
    val resolvedUrl: URL? = null,
    val contentLength: Long? = null
)

internal object WebDavSyncClient {

    suspend fun testConnection(
        config: WebDavSyncConfig,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<String> = withContext(ioDispatcher) {
        val baseUrl = WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(config.serverUrl, verifyDnsOnConnect = true)
            .getOrElse { return@withContext Result.failure(it) }
        WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(config.serverUrl, config.remotePath, true)
            .getOrElse { return@withContext Result.failure(it) }
        runCatchingIo {
            val collectionUrl = ensureTrailingSlashUrl(baseUrl)
            val code = executeWithSameOriginRedirects(collectionUrl, "OPTIONS", config) { _, status, _ -> status }
            classifyOptionsStatus(code)
        }
    }

    suspend fun uploadEncryptedSnapshot(
        context: Context,
        repository: MinusOneRepository,
        config: WebDavSyncConfig,
        forceOverwrite: Boolean = false,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        preCapturedSnapshot: Pair<NativeBackupPayload, ByteArray>? = null,
        expectedGeneration: Long? = null
    ): Result<WebDavUploadOutcome> = withContext(ioDispatcher) {
        val baseUrl = WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(config.serverUrl, verifyDnsOnConnect = true)
            .getOrElse { return@withContext Result.failure(it) }
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(config.serverUrl, config.remotePath, true)
            .getOrElse { return@withContext Result.failure(it) }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先设置至少 6 位端到端加密口令"))
        }
        runCatchingIo {
            executeVerifiedUpload(
                context, repository, baseUrl, targetUrl, config, forceOverwrite, preCapturedSnapshot, expectedGeneration
            )
        }.onFailure { err ->
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.error(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.WEBDAV,
                "UPLOAD_FAIL",
                err.message ?: err.javaClass.simpleName
            )
        }
    }

    private fun executeVerifiedUpload(
        context: Context,
        repository: MinusOneRepository,
        baseUrl: URL,
        targetUrl: URL,
        config: WebDavSyncConfig,
        forceOverwrite: Boolean,
        preCapturedSnapshot: Pair<NativeBackupPayload, ByteArray>? = null,
        expectedGeneration: Long? = null
    ): WebDavUploadOutcome {
        val startGen = expectedGeneration ?: WebDavSyncCredentialsStore.currentConfigGeneration
        val probe = if (!forceOverwrite) probeRemoteValidator(targetUrl, config) else RemoteProbe(false, "", "")
        if (!forceOverwrite) {
            detectWebDavPreUploadConflict(config.lastRemoteValidator, probe)?.let { return it }
        }
        var effectiveTarget = probe.resolvedUrl ?: targetUrl
        val (payload, rawZipBytes) = preCapturedSnapshot ?: run {
            val baos = ByteArrayOutputStream()
            val exported = NativeBackupStore(context, repository).export(baos)
            exported to baos.toByteArray()
        }
        if (WebDavSyncCredentialsStore.currentConfigGeneration != startGen) {
            return WebDavUploadOutcome.Conflict("WebDAV 配置在同步期间已变更，已放弃使用旧配置上传")
        }
        val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(rawZipBytes, config.encryptionPassphrase)
        return putAndValidateSnapshot(
            context, baseUrl, targetUrl, effectiveTarget, payload, encrypted, config, probe, forceOverwrite, startGen
        )
    }

    internal fun uploadAndRotateHistorySnapshots(
        baseUrl: URL,
        config: WebDavSyncConfig,
        encrypted: ByteArray,
        existingPaths: List<String>,
        keepCount: Int,
        stamp: String,
        verifyDnsOnConnect: Boolean = true
    ): Pair<List<String>, Int> {
        val historyPath = buildWebDavHistorySnapshotPath(config.remotePath, stamp)
        val historyUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl, historyPath, verifyDnsOnConnect = verifyDnsOnConnect
        ).getOrThrow()
        var attempt = uploadBytesWithFinalUrl(historyUrl, encrypted, config)
        if (attempt.code == 404 || attempt.code == 409) {
            val effectiveBase = resolveEffectiveBaseUrlForDirs(baseUrl, historyUrl, attempt.finalUrl)
            computeWebDavDirsAndMkcol(effectiveBase, attempt.finalUrl, config)
            attempt = uploadBytesWithFinalUrl(attempt.finalUrl, encrypted, config)
        }
        require(attempt.code in 200..299) { formatHttpError("上传历史快照失败", attempt.code) }
        val rotation = computeWebDavHistoryRotation(existingPaths, historyPath, keepCount)
        var deletedCount = 0
        val failedDeletes = mutableListOf<String>()
        rotation.expired.forEach { oldPath ->
            val oldUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
                config.serverUrl, oldPath, verifyDnsOnConnect = verifyDnsOnConnect
            ).getOrNull()
            val ok = oldUrl != null && runCatching {
                executeWithSameOriginRedirects(oldUrl, "DELETE", config) { _, code, _ ->
                    code in 200..299 || code == 404 || code == 410
                }
            }.getOrDefault(false)
            if (ok) deletedCount++ else failedDeletes += oldPath
        }
        val tracked = (failedDeletes + rotation.kept).distinct().takeLast(MAX_WEB_DAV_TRACKED_HISTORY)
        return tracked to deletedCount
    }

    suspend fun downloadAndPreviewSnapshot(
        context: Context,
        repository: MinusOneRepository,
        config: WebDavSyncConfig,
        targetRemotePath: String = config.remotePath,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        expectedGeneration: Long? = null
    ): Result<WebDavDownloadPreview> = withContext(ioDispatcher) {
        val startGen = expectedGeneration ?: WebDavSyncCredentialsStore.currentConfigGeneration
        val effectivePath = targetRemotePath.trim().ifBlank { config.remotePath }
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl,
            effectivePath,
            verifyDnsOnConnect = true
        ).getOrElse { return@withContext Result.failure(it) }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先填写至少 6 位端到端解密口令"))
        }
        val primaryPath = config.remotePath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }
        runCatchingIo {
            val (encrypted, validator) = downloadBoundedBytes(targetUrl, config)
            val plainZip = WebDavEncryptedArchiveCodec.decryptSnapshot(encrypted, config.encryptionPassphrase)
            val preview = NativeBackupStore(context, repository).preview(ByteArrayInputStream(plainZip))
            WebDavDownloadPreview(
                backup = preview,
                remoteValidator = validator,
                isPrimarySnapshot = effectivePath == primaryPath,
                configGeneration = startGen
            )
        }.onSuccess {
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.info(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.WEBDAV,
                "PULL_OK",
                "已拉取并解析远端快照：$effectivePath"
            )
        }.onFailure { err ->
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.error(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.WEBDAV,
                "PULL_FAIL",
                err.message ?: err.javaClass.simpleName
            )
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

    internal fun probeRemoteValidator(targetUrl: URL, config: WebDavSyncConfig): RemoteProbe =
        executeWithSameOriginRedirects(
            targetUrl, "HEAD", config,
            configure = { setRequestProperty("Accept-Encoding", "identity") }
        ) { conn, code, finalUrl ->
            when {
                code in 200..299 -> RemoteProbe(
                    exists = true, validator = extractValidator(conn), etag = extractEtag(conn),
                    resolvedUrl = finalUrl, contentLength = extractUncompressedPositiveLength(conn)
                )
                code == 404 || code == 410 -> RemoteProbe(false, "", "", resolvedUrl = finalUrl)
                code == 405 || code == 501 -> probeRemoteByRangeGet(finalUrl, config)
                else -> throw IllegalStateException(formatHttpError("校验远端版本失败", code))
            }
        }

    private fun probeRemoteByRangeGet(targetUrl: URL, config: WebDavSyncConfig): RemoteProbe =
        executeWithSameOriginRedirects(
            targetUrl, "GET", config,
            configure = { setRequestProperty("Range", "bytes=0-0"); setRequestProperty("Accept-Encoding", "identity") }
        ) { conn, code, finalUrl ->
            when {
                code == 200 || code == 206 -> {
                    val totalLen = conn.getHeaderField("Content-Range")
                        ?.substringAfter('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
                        ?: if (code == 200) extractUncompressedPositiveLength(conn) else null
                    RemoteProbe(true, extractValidator(conn), extractEtag(conn), resolvedUrl = finalUrl, contentLength = totalLen)
                }
                code == 404 || code == 410 -> RemoteProbe(false, "", "", resolvedUrl = finalUrl)
                else -> RemoteProbe(exists = true, validator = "", etag = "", uncertain = true, resolvedUrl = finalUrl)
            }
        }

    private fun extractEtag(conn: HttpURLConnection): String = conn.getHeaderField("ETag")?.trim().orEmpty()

    private fun extractValidator(conn: HttpURLConnection): String {
        val etag = extractEtag(conn)
        val modified = conn.getHeaderField("Last-Modified")?.trim().orEmpty()
        return etag.ifBlank { modified }
    }

    internal fun uploadBytes(
        targetUrl: URL,
        bytes: ByteArray,
        config: WebDavSyncConfig,
        ifMatchEtag: String? = null,
        ifNoneMatchAny: Boolean = false
    ): Pair<Int, String> = uploadBytesWithFinalUrl(targetUrl, bytes, config, ifMatchEtag, ifNoneMatchAny).let {
        it.code to it.validator
    }

    internal fun downloadBoundedBytes(targetUrl: URL, config: WebDavSyncConfig): Pair<ByteArray, String> =
        executeWithSameOriginRedirects(targetUrl, "GET", config) { conn, code, _ ->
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
        }
}

private fun archiveRollingHistoryIfEnabled(
    context: Context,
    baseUrl: URL,
    config: WebDavSyncConfig,
    encrypted: ByteArray,
    expectedGeneration: Long? = null
): String {
    val keepCount = sanitizeHistoryRetentionCount(config.historyRetentionCount)
    if (keepCount <= 0) return ""
    val stampId = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())
    val archived = runCatching {
        WebDavSyncClient.uploadAndRotateHistorySnapshots(
            baseUrl = baseUrl,
            config = config,
            encrypted = encrypted,
            existingPaths = config.historySnapshotPaths,
            keepCount = keepCount,
            stamp = stampId,
            verifyDnsOnConnect = true
        )
    }.getOrNull() ?: return " · 历史快照写入失败"
    WebDavSyncCredentialsStore.updateHistorySnapshotPaths(context, archived.first, expectedGeneration = expectedGeneration)
    return " · 保留历史 ${archived.first.size} 份"
}

private data class UploadAttempt(val code: Int, val validator: String, val finalUrl: URL)

private fun uploadBytesWithFinalUrl(
    targetUrl: URL,
    bytes: ByteArray,
    config: WebDavSyncConfig,
    ifMatchEtag: String? = null,
    ifNoneMatchAny: Boolean = false
): UploadAttempt = executeWithSameOriginRedirects(
    targetUrl,
    "PUT",
    config,
    configure = {
        doOutput = true
        setFixedLengthStreamingMode(bytes.size)
        setRequestProperty("Content-Type", "application/octet-stream")
        if (!ifMatchEtag.isNullOrBlank()) {
            setRequestProperty("If-Match", ifMatchEtag)
        } else if (ifNoneMatchAny) {
            setRequestProperty("If-None-Match", "*")
        }
    },
    writeBody = { it.outputStream.use { out -> out.write(bytes) } }
) { conn, code, finalUrl ->
    val etag = conn.getHeaderField("ETag")?.trim().orEmpty()
    val validator = etag.ifBlank { conn.getHeaderField("Last-Modified")?.trim().orEmpty() }
    UploadAttempt(code, validator, finalUrl)
}

internal fun resolveEffectiveBaseUrlForDirs(baseUrl: URL, targetUrl: URL, finalTargetUrl: URL): URL {
    val basePath = (baseUrl.toURI().rawPath ?: baseUrl.path).trimEnd('/')
    val finalDir = (finalTargetUrl.toURI().rawPath ?: finalTargetUrl.path).substringBeforeLast('/', "").trimEnd('/')
    if (finalDir.startsWith(basePath) &&
        (finalDir.length == basePath.length || finalDir.getOrNull(basePath.length) == '/')
    ) {
        return baseUrl
    }
    val origRelCount = WebDavSyncClient.computeWebDavParentDirs(baseUrl, targetUrl).size
    val finalSegments = finalDir.split('/').filter { it.isNotEmpty() }
    val prefixCount = (finalSegments.size - origRelCount).coerceAtLeast(0)
    val newBasePath = if (prefixCount == 0) "" else "/" + finalSegments.take(prefixCount).joinToString("/")
    val portPart = if (finalTargetUrl.port > 0) ":${finalTargetUrl.port}" else ""
    val hostPart = if (':' in finalTargetUrl.host && !finalTargetUrl.host.startsWith("[")) {
        "[${finalTargetUrl.host}]"
    } else finalTargetUrl.host
    return URL("${finalTargetUrl.protocol}://$hostPart$portPart$newBasePath")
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

private fun <T> executeWithSameOriginRedirects(
    startUrl: URL,
    method: String,
    config: WebDavSyncConfig,
    maxHops: Int = 2,
    configure: HttpURLConnection.() -> Unit = {},
    writeBody: ((HttpURLConnection) -> Unit)? = null,
    onFinalResponse: (HttpURLConnection, Int, URL) -> T
): T {
    var current = startUrl
    for (hop in 0..maxHops) {
        val conn = openAuthedConnection(current, method, config).apply(configure)
        try {
            writeBody?.invoke(conn)
            val code = conn.responseCode
            if (code !in setOf(301, 302, 307, 308)) {
                return onFinalResponse(conn, code, current)
            }
            if (hop == maxHops) throw IllegalStateException("WebDAV 服务重定向次数过多（HTTP $code）")
            val location = conn.getHeaderField("Location")?.trim().orEmpty()
            require(location.isNotEmpty()) { "WebDAV 重定向缺少 Location 头（HTTP $code）" }
            val next = URL(current, location)
            WebDavEncryptedArchiveCodec.verifySameOriginRedirect(current, next).getOrThrow()
            current = next
        } finally {
            conn.disconnect()
        }
    }
    throw IllegalStateException("WebDAV 请求重定向超出限制")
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

private fun extractUncompressedPositiveLength(conn: HttpURLConnection): Long? =
    parseUncompressedPositiveLength(conn.getHeaderField("Content-Encoding"), conn.contentLengthLong)

private fun resolvePostUploadValidator(
    uploadValidator: String,
    targetUrl: URL,
    config: WebDavSyncConfig,
    expectedBytes: Long? = null
): String? {
    if (isStrongWebDavEtag(uploadValidator)) return uploadValidator
    val probed = runCatching { WebDavSyncClient.probeRemoteValidator(targetUrl, config) }.getOrNull() ?: return uploadValidator
    if (hasLengthConflict(expectedBytes, probed.contentLength)) return null
    return probed.validator.takeIf { it.isNotBlank() } ?: uploadValidator
}

private fun putAndValidateSnapshot(
    context: Context,
    baseUrl: URL,
    targetUrl: URL,
    startTarget: URL,
    payload: NativeBackupPayload,
    encrypted: ByteArray,
    config: WebDavSyncConfig,
    probe: RemoteProbe,
    forceOverwrite: Boolean,
    startGen: Long
): WebDavUploadOutcome {
    var effectiveTarget = startTarget
    val ifMatch = probe.etag.takeIf { probe.exists && !forceOverwrite }
    val ifNoneMatch = !probe.exists && !forceOverwrite
    var attempt = uploadBytesWithFinalUrl(effectiveTarget, encrypted, config, ifMatch, ifNoneMatch)
    effectiveTarget = attempt.finalUrl
    if (attempt.code == 404 || attempt.code == 409) {
        computeWebDavDirsAndMkcol(resolveEffectiveBaseUrlForDirs(baseUrl, targetUrl, effectiveTarget), effectiveTarget, config)
        attempt = uploadBytesWithFinalUrl(effectiveTarget, encrypted, config, ifMatch, ifNoneMatch)
        effectiveTarget = attempt.finalUrl
    }
    if (attempt.code == 412) return WebDavUploadOutcome.Conflict("远端快照在上传期间已更新（HTTP 412）")
    if (attempt.code !in 200..299) throw WebDavHttpException(attempt.code, formatHttpError("上传失败", attempt.code))
    val validator = resolvePostUploadValidator(attempt.validator, effectiveTarget, config, encrypted.size.toLong())
        ?: return WebDavUploadOutcome.Conflict("远端快照在上传后校验大小不一致，可能已被其他设备修改")
    val hist = archiveRollingHistoryIfEnabled(context, baseUrl, config, encrypted, startGen)
    val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date())
    val cards = if (payload.customCardPackages.isNotEmpty()) " · ${payload.customCardPackages.size} 张自定义卡片" else ""
    val summary = "$stamp 已上传（${payload.state.pages.size} 页$cards · ${encrypted.size / 1024} KB$hist）"
    WebDavSyncCredentialsStore.updateLastSyncMetadata(context, summary, validator, clearConflict = true, expectedGeneration = startGen)
    com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.info(
        com.example.globalminusone.data.diagnostics.RuntimeLogCategory.WEBDAV, "UPLOAD_OK", summary
    )
    return WebDavUploadOutcome.Success(summary)
}

private fun computeWebDavDirsAndMkcol(baseUrl: URL, targetUrl: URL, config: WebDavSyncConfig) {
    val authHeader = buildBasicAuthHeader(config)
    WebDavSyncClient.computeWebDavParentDirs(baseUrl, targetUrl).forEach { dirUrl ->
        val code = WebDavMkcolSocketClient.mkcol(dirUrl, authHeader, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        check(WebDavSyncClient.isAcceptableMkcolStatus(code)) { formatHttpError("创建远端目录失败", code) }
    }
}
private inline fun <T> runCatchingIo(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: WebDavHttpException) { Result.failure(e) } catch (e: IOException) {
    Result.failure(IllegalStateException("网络读写失败：${e.localizedMessage ?: "连接超时或服务器不可达"}", e))
} catch (e: IllegalArgumentException) { Result.failure(e) } catch (e: IllegalStateException) { Result.failure(e) }
