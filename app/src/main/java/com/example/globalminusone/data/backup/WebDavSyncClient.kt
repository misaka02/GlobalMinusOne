package com.example.globalminusone.data.backup

import android.content.Context
import android.os.Build
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.Android17CompatPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_ENCRYPTED_DOWNLOAD_BYTES = NativeBackupCodec.MAX_ARCHIVE_BYTES + 1024 * 1024

internal object WebDavSyncClient {

    suspend fun testConnection(
        config: WebDavSyncConfig,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<String> = withContext(ioDispatcher) {
        val baseUrl = WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(config.serverUrl, verifyDnsOnConnect = true)
            .getOrElse { return@withContext Result.failure(it) }
        WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(config.serverUrl, config.remotePath, true)
            .getOrElse { return@withContext Result.failure(it) }
        runCatchingIo(baseUrl.host) {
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
        expectedGeneration: Long? = null,
        expectedRemoteEtag: String? = null,
        expectedRemoteValidator: String? = null,
        overrideRemotePath: String? = null,
        expectedResolvedUrl: String? = null
    ): Result<WebDavUploadOutcome> = withContext(ioDispatcher) {
        val baseUrl = WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(config.serverUrl, verifyDnsOnConnect = true)
            .getOrElse { return@withContext Result.failure(it) }
        val copyPath = overrideRemotePath?.trim()?.takeIf { it.isNotEmpty() }
        val targetPath = copyPath ?: config.remotePath
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(config.serverUrl, targetPath, true)
            .getOrElse { return@withContext Result.failure(it) }
        val primaryUrl = if (copyPath != null) {
            WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(config.serverUrl, config.remotePath, false).getOrNull()
        } else null
        if (primaryUrl != null && canonicalWebDavUrlKey(targetUrl) == canonicalWebDavUrlKey(primaryUrl)) {
            return@withContext Result.failure(IllegalArgumentException("独立副本路径不能与主备份路径相同"))
        }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先设置至少 6 位端到端加密口令"))
        }
        runCatchingIo(targetUrl.host) {
            executeVerifiedUpload(
                context, repository, baseUrl, targetUrl, config, forceOverwrite, preCapturedSnapshot,
                expectedGeneration, expectedRemoteEtag, expectedRemoteValidator, copyPath,
                expectedResolvedUrl, primaryUrl?.let(::canonicalWebDavUrlKey)
            )
        }.onFailure { err ->
            CloudSyncErrorClassifier.logFailure(RuntimeLogCategory.WEBDAV, "UPLOAD_FAIL", err)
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
        expectedGeneration: Long? = null,
        expectedRemoteEtag: String? = null,
        expectedRemoteValidator: String? = null,
        standaloneCopyPath: String? = null,
        expectedResolvedUrl: String? = null,
        primaryCanonicalKey: String? = null
    ): WebDavUploadOutcome {
        val startGen = expectedGeneration ?: WebDavSyncCredentialsStore.currentConfigGeneration
        val (probe, preOutcome) = prepareUploadPrecondition(
            targetUrl, config, forceOverwrite, startGen, expectedRemoteEtag,
            expectedRemoteValidator, standaloneCopyPath, expectedResolvedUrl
        )
        if (preOutcome != null) return preOutcome
        val effectiveTarget = probe.resolvedUrl ?: targetUrl
        val encryptedPair = captureAndEncryptIfLive(
            context, repository, config.encryptionPassphrase, preCapturedSnapshot, startGen
        ) ?: return WebDavUploadOutcome.StaleConfig("WebDAV 配置在同步期间已变更，已放弃使用旧配置上传")
        return putAndValidateSnapshot(
            context, baseUrl, targetUrl, effectiveTarget, encryptedPair.first, encryptedPair.second,
            config, probe, forceOverwrite, startGen, expectedRemoteEtag, standaloneCopyPath,
            !expectedResolvedUrl.isNullOrBlank(), primaryCanonicalKey
        )
    }

    internal fun uploadAndRotateHistorySnapshots(
        baseUrl: URL,
        config: WebDavSyncConfig,
        encrypted: ByteArray,
        existingPaths: List<String>,
        keepCount: Int,
        stamp: String,
        verifyDnsOnConnect: Boolean = true,
        expectedGeneration: Long? = null
    ): Pair<List<String>, Int> {
        if (isConfigGenerationStale(expectedGeneration)) return existingPaths to 0
        val historyPath = buildWebDavHistorySnapshotPath(config.remotePath, stamp)
        val historyUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl, historyPath, verifyDnsOnConnect = verifyDnsOnConnect
        ).getOrThrow()
        var attempt = uploadBytesWithFinalUrl(historyUrl, encrypted, config)
        if (attempt.code == 404 || attempt.code == 409) {
            if (isConfigGenerationStale(expectedGeneration)) return existingPaths to 0
            val effectiveBase = resolveEffectiveBaseUrlForDirs(baseUrl, historyUrl, attempt.finalUrl)
            computeWebDavDirsAndMkcol(effectiveBase, attempt.finalUrl, config)
            if (isConfigGenerationStale(expectedGeneration)) return existingPaths to 0
            attempt = uploadBytesWithFinalUrl(attempt.finalUrl, encrypted, config)
        }
        require(attempt.code in 200..299) { formatHttpError("上传历史快照失败", attempt.code) }
        val rotation = computeWebDavHistoryRotation(existingPaths, historyPath, keepCount)
        var deletedCount = 0
        val failedDeletes = mutableListOf<String>()
        for (oldPath in rotation.expired) {
            if (isConfigGenerationStale(expectedGeneration)) {
                return existingPaths to deletedCount
            }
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
        val isPrimary = isSameWebDavSnapshotPath(config.serverUrl, targetUrl, effectivePath, primaryPath)
        runCatchingIo(targetUrl.host) {
            val (encrypted, validator) = downloadBoundedBytes(targetUrl, config)
            val plainZip = WebDavEncryptedArchiveCodec.decryptSnapshot(encrypted, config.encryptionPassphrase)
            val preview = NativeBackupStore(context, repository).preview(ByteArrayInputStream(plainZip))
            WebDavDownloadPreview(
                backup = preview,
                remoteValidator = validator,
                isPrimarySnapshot = isPrimary,
                configGeneration = startGen
            )
        }.onSuccess {
            AppRuntimeLogStore.info(
                RuntimeLogCategory.WEBDAV,
                "PULL_OK",
                "已拉取并解析远端快照：$effectivePath"
            )
        }.onFailure { err ->
            CloudSyncErrorClassifier.logFailure(RuntimeLogCategory.WEBDAV, "PULL_FAIL", err)
        }
    }

    internal fun isSameWebDavSnapshotPath(
        serverUrl: String,
        targetUrl: URL,
        effectivePath: String,
        primaryPath: String
    ): Boolean {
        val primaryUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            serverUrl,
            primaryPath,
            verifyDnsOnConnect = false
        ).getOrNull()
        return if (primaryUrl != null) {
            canonicalWebDavUrlKey(targetUrl) == canonicalWebDavUrlKey(primaryUrl)
        } else {
            effectivePath.trim('/') == primaryPath.trim('/')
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
                    resolvedUrl = finalUrl, contentLength = extractUncompressedPositiveLength(conn),
                    lastModified = extractLastModified(conn)
                )
                code == 404 || code == 410 -> RemoteProbe(
                    false, "", "", resolvedUrl = finalUrl, confirmedMissing = true
                )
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
                    RemoteProbe(
                        true, extractValidator(conn), extractEtag(conn), resolvedUrl = finalUrl,
                        contentLength = totalLen, lastModified = extractLastModified(conn)
                    )
                }
                code == 404 || code == 410 -> RemoteProbe(
                    false, "", "", resolvedUrl = finalUrl, confirmedMissing = true
                )
                else -> RemoteProbe(exists = true, validator = "", etag = "", uncertain = true, resolvedUrl = finalUrl)
            }
        }

    private fun extractEtag(conn: HttpURLConnection): String = conn.getHeaderField("ETag")?.trim().orEmpty()

    private fun extractLastModified(conn: HttpURLConnection): String =
        conn.getHeaderField("Last-Modified")?.trim().orEmpty()

    private fun extractValidator(conn: HttpURLConnection): String {
        val etag = extractEtag(conn)
        val modified = extractLastModified(conn)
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
                try {
                    NativeBackupCodec.readBounded(input, MAX_ENCRYPTED_DOWNLOAD_BYTES)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("远端备份体积超过安全限制", e)
                }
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
            verifyDnsOnConnect = true,
            expectedGeneration = expectedGeneration
        )
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.WEBDAV,
            "HISTORY_ARCHIVE_WARN",
            "历史快照归档或轮换失败：${err.message ?: err.javaClass.simpleName}"
        )
    }.getOrNull() ?: return " · 历史快照写入失败"
    if (isConfigGenerationStale(expectedGeneration)) return ""
    WebDavSyncCredentialsStore.updateHistorySnapshotPaths(context, archived.first, expectedGeneration = expectedGeneration)
    return " · 保留历史 ${archived.first.size} 份"
}

private fun resolvePostUploadValidator(
    uploadValidator: String,
    targetUrl: URL,
    config: WebDavSyncConfig,
    expectedBytes: Long? = null
): String? {
    if (isStrongWebDavEtag(uploadValidator)) return uploadValidator
    val probed = runCatching { WebDavSyncClient.probeRemoteValidator(targetUrl, config) }
        .onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.WEBDAV,
                "POST_UPLOAD_PROBE_WARN",
                "上传后远端版本复查失败，回退响应头摘要：${err.message ?: err.javaClass.simpleName}"
            )
        }
        .getOrNull() ?: return uploadValidator
    if (hasLengthConflict(expectedBytes, probed.contentLength)) return null
    return probed.validator.takeIf { it.isNotBlank() } ?: uploadValidator
}

private data class PrimaryPutResult(
    val attempt: UploadAttempt?,
    val effectiveTarget: URL,
    val staleMessage: String? = null
)

private fun executePrimaryPutWithMkcol(
    baseUrl: URL,
    targetUrl: URL,
    startTarget: URL,
    encrypted: ByteArray,
    config: WebDavSyncConfig,
    ifMatch: String?,
    ifNoneMatch: Boolean,
    ifUnmodifiedSince: String?,
    startGen: Long,
    maxRedirectHops: Int,
    rejectRedirectTarget: ((URL) -> String?)?
): PrimaryPutResult {
    var effectiveTarget = startTarget
    var attempt = uploadBytesWithFinalUrl(
        effectiveTarget, encrypted, config, ifMatch, ifNoneMatch,
        ifUnmodifiedSince, maxRedirectHops, rejectRedirectTarget
    )
    effectiveTarget = attempt.finalUrl
    if (attempt.code != 404 && attempt.code != 409) return PrimaryPutResult(attempt, effectiveTarget)
    if (isConfigGenerationStale(startGen)) {
        return PrimaryPutResult(null, effectiveTarget, "WebDAV 配置在建目录重试前已变更，已中止上传")
    }
    computeWebDavDirsAndMkcol(resolveEffectiveBaseUrlForDirs(baseUrl, targetUrl, effectiveTarget), effectiveTarget, config)
    if (isConfigGenerationStale(startGen)) {
        return PrimaryPutResult(null, effectiveTarget, "WebDAV 配置在建目录后已变更，已中止上传")
    }
    attempt = uploadBytesWithFinalUrl(
        effectiveTarget, encrypted, config, ifMatch, ifNoneMatch,
        ifUnmodifiedSince, maxRedirectHops, rejectRedirectTarget
    )
    return PrimaryPutResult(attempt, attempt.finalUrl)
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
    startGen: Long,
    expectedRemoteEtag: String?,
    standaloneCopyPath: String?,
    lockBoundTarget: Boolean = false,
    primaryCanonicalKey: String? = null
): WebDavUploadOutcome {
    val ifMatch = resolveIfMatchHeader(standaloneCopyPath, forceOverwrite, expectedRemoteEtag, probe)
    val ifNoneMatch = resolveIfNoneMatchFlag(standaloneCopyPath, forceOverwrite, probe)
    val ifUnmodifiedSince = resolveIfUnmodifiedSinceHeader(
        standaloneCopyPath, forceOverwrite, ifMatch, ifNoneMatch, probe
    )
    val rejectCopyRedirect = buildCopyRedirectRejector(standaloneCopyPath, primaryCanonicalKey)
    val hops = if (lockBoundTarget) 0 else 2
    val putResult = executePrimaryPutWithMkcol(
        baseUrl, targetUrl, startTarget, encrypted, config,
        ifMatch, ifNoneMatch, ifUnmodifiedSince, startGen, hops, rejectCopyRedirect
    )
    putResult.staleMessage?.let { return WebDavUploadOutcome.StaleConfig(it) }
    val attempt = requireNotNull(putResult.attempt)
    if (attempt.code == 412) {
        return WebDavUploadOutcome.Conflict("远端快照在上传期间已更新（HTTP 412）", "", config.serverUrl, config.remotePath, startGen)
    }
    if (attempt.code !in 200..299) throw WebDavHttpException(attempt.code, formatHttpError("上传失败", attempt.code))
    if (isConfigGenerationStale(startGen)) {
        return WebDavUploadOutcome.StaleConfig("旧配置主快照已写入，但配置已切换，已跳过历史归档与同步记录更新", primaryPutCompleted = true)
    }
    return finalizePrimaryPut(
        context, baseUrl, putResult.effectiveTarget, payload, encrypted, config, attempt, startGen, standaloneCopyPath
    )
}

private fun resolveIfMatchHeader(
    standaloneCopyPath: String?,
    forceOverwrite: Boolean,
    expectedRemoteEtag: String?,
    probe: RemoteProbe
): String? = when {
    standaloneCopyPath != null -> null
    !forceOverwrite -> probe.etag.takeIf { probe.exists }
    !expectedRemoteEtag.isNullOrBlank() && isStrongWebDavEtag(expectedRemoteEtag) -> expectedRemoteEtag
    else -> probe.etag.takeIf { probe.exists && isStrongWebDavEtag(it) }
}

private fun finalizePrimaryPut(
    context: Context,
    baseUrl: URL,
    effectiveTarget: URL,
    payload: NativeBackupPayload,
    encrypted: ByteArray,
    config: WebDavSyncConfig,
    attempt: UploadAttempt,
    startGen: Long,
    standaloneCopyPath: String?
): WebDavUploadOutcome {
    if (standaloneCopyPath != null) {
        return WebDavUploadOutcome.Success("已另存独立副本：$standaloneCopyPath（未覆盖主备份）")
    }
    val validator = resolvePostUploadValidator(attempt.validator, effectiveTarget, config, encrypted.size.toLong())
        ?: return WebDavUploadOutcome.Conflict(
            "远端快照在上传后校验大小不一致，可能已被其他设备修改", "", config.serverUrl, config.remotePath, startGen
        )
    val hist = archiveRollingHistoryIfEnabled(context, baseUrl, config, encrypted, startGen)
    if (isConfigGenerationStale(startGen)) {
        return WebDavUploadOutcome.StaleConfig("WebDAV 配置在归档期间已变更，已跳过更新当前配置同步记录", primaryPutCompleted = true)
    }
    val summary = CloudBackupArchiveHelper.formatUploadSummary(payload, encrypted.size, suffix = hist)
    WebDavSyncCredentialsStore.updateLastSyncMetadata(context, summary, validator, clearConflict = true, expectedGeneration = startGen)
    AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "UPLOAD_OK", summary)
    return WebDavUploadOutcome.Success(summary)
}

private inline fun <T> runCatchingIo(host: String = "", block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: WebDavHttpException) {
    Result.failure(e)
} catch (e: IOException) {
    val msg = Android17CompatPolicy.formatWebDavIoFailure(Build.VERSION.SDK_INT, host, e)
    Result.failure(IllegalStateException(msg, e))
} catch (e: SerializationException) {
    Result.failure(IllegalStateException("WebDAV 备份配置解析失败：${e.message}", e))
} catch (e: GeneralSecurityException) {
    Result.failure(IllegalArgumentException("WebDAV 备份解密或校验失败：${e.message}", e))
} catch (e: IllegalArgumentException) {
    Result.failure(e)
} catch (e: IllegalStateException) {
    Result.failure(e)
}
