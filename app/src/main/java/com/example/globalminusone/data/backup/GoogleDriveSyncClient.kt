package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal data class GoogleOAuthTokenResponse(
    val accessToken: String,
    val expiresInSeconds: Long,
    val refreshToken: String? = null
)

/**
 * Pure `HttpURLConnection` Google Drive REST API v3 client restricted exclusively to the
 * private `appDataFolder` space (`drive.appdata` scope). Zero GMS / Play Services SDK dependencies.
 */
internal class GoogleDriveSyncClient(
    private val accessTokenProvider: suspend () -> Result<String>,
    private val driveApiBaseUrl: String = DEFAULT_DRIVE_API_BASE,
    private val driveUploadBaseUrl: String = DEFAULT_DRIVE_UPLOAD_BASE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val forceRefreshTokenProvider: (suspend () -> Result<String>)? = null
) : CloudBackupTransport {

    override val provider: CloudBackupProvider = CloudBackupProvider.GOOGLE_DRIVE

    private suspend fun <T> withDriveToken(block: (String) -> T): Result<T> {
        val token = accessTokenProvider().getOrElse { return Result.failure(it) }
        val first = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") { block(token) }
        val refreshFn = forceRefreshTokenProvider
        val err = first.exceptionOrNull()
        if (err == null || refreshFn == null || err.cause !is DriveUnauthorizedException) return first
        val freshToken = refreshFn().getOrElse { return Result.failure(it) }
        return CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") { block(freshToken) }
    }

    override suspend fun probe(): Result<CloudRemoteSnapshotMeta> = withDriveToken { probeAppDataFile(it) }

    suspend fun listFiles(): Result<List<CloudRemoteFileEntry>> = withDriveToken { listAppDataFiles(it) }

    override suspend fun upload(encryptedBytes: ByteArray): Result<CloudRemoteSnapshotMeta> =
        uploadFile(SNAPSHOT_FILE_NAME, encryptedBytes, overwrite = true)

    suspend fun uploadFile(
        fileName: String,
        encryptedBytes: ByteArray,
        overwrite: Boolean,
        targetFileId: String = ""
    ): Result<CloudRemoteSnapshotMeta> {
        require(encryptedBytes.isNotEmpty()) { "加密快照为空，无法上传" }
        val safeName = CloudBackupArchiveHelper.sanitizeCloudFileName(fileName, SNAPSHOT_FILE_NAME)
        return withDriveToken { token ->
            val existing = listAppDataFiles(token)
            if (!overwrite) {
                if (existing.any { it.name.equals(safeName, ignoreCase = true) }) {
                    throw IllegalStateException(
                        "Google Drive 云端已存在同名文件「$safeName」，未覆盖旧文件；请改用新文件名或选择「覆盖已有文件」"
                    )
                }
                createMultipartAppDataFile(token, safeName, encryptedBytes)
            } else {
                val explicitId = targetFileId.trim()
                if (explicitId.isNotEmpty()) {
                    check(existing.any { it.remoteId == explicitId }) { "Google Drive 目标文件已不存在，请刷新文件列表后重试" }
                    updateExistingMedia(token, explicitId, encryptedBytes)
                } else {
                    val matchedId = existing.firstOrNull { it.name.equals(safeName, ignoreCase = true) }?.remoteId
                    if (matchedId != null) updateExistingMedia(token, matchedId, encryptedBytes)
                    else createMultipartAppDataFile(token, safeName, encryptedBytes)
                }
            }
        }
    }

    override suspend fun download(): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>> = withDriveToken { token ->
        val meta = probeAppDataFile(token)
        if (!meta.exists || meta.remoteId.isBlank()) throw IllegalStateException("Google Drive 云端暂无加密备份快照")
        downloadMediaBytes(token, meta.remoteId) to meta
    }

    suspend fun downloadFile(entry: CloudRemoteFileEntry): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>> =
        withDriveToken { token ->
            require(entry.remoteId.isNotBlank()) { "云端文件 ID 无效" }
            val bytes = downloadMediaBytes(token, entry.remoteId)
            val meta = CloudRemoteSnapshotMeta(true, entry.validator, entry.sizeBytes, entry.modifiedTime, entry.remoteId)
            bytes to meta
        }

    suspend fun deleteFile(fileId: String): Result<Unit> = withDriveToken { token ->
        val cleanId = fileId.trim()
        require(cleanId.isNotEmpty()) { "云端文件 ID 无效" }
        val url = "$driveApiBaseUrl/files/${CloudBackupArchiveHelper.urlEncode(cleanId)}"
        executeJsonRequest(url, "DELETE", token)
    }

    private fun probeAppDataFile(accessToken: String): CloudRemoteSnapshotMeta {
        val files = listAppDataFiles(accessToken)
        val picked = files.firstOrNull { it.name == SNAPSHOT_FILE_NAME } ?: files.firstOrNull()
            ?: return CloudRemoteSnapshotMeta(exists = false)
        return CloudRemoteSnapshotMeta(true, picked.validator, picked.sizeBytes, picked.modifiedTime, picked.remoteId)
    }

    private fun listAppDataFiles(accessToken: String): List<CloudRemoteFileEntry> {
        val q = CloudBackupArchiveHelper.urlEncode("trashed=false")
        val fields = CloudBackupArchiveHelper.urlEncode("nextPageToken,files(id,name,modifiedTime,size,md5Checksum)")
        val orderBy = CloudBackupArchiveHelper.urlEncode("modifiedTime desc")
        val out = ArrayList<CloudRemoteFileEntry>()
        var pageToken = ""
        repeat(MAX_PROBE_PAGES) {
            val tokenPart = if (pageToken.isNotEmpty()) "&pageToken=${CloudBackupArchiveHelper.urlEncode(pageToken)}" else ""
            val url = "$driveApiBaseUrl/files?spaces=appDataFolder&q=$q&orderBy=$orderBy" +
                "&fields=$fields&pageSize=100$tokenPart"
            val root = CloudBackupArchiveHelper.json.parseToJsonElement(executeJsonRequest(url, "GET", accessToken)).jsonObject
            root["files"]?.jsonArray?.forEach { el ->
                parseDriveFileEntry(el.jsonObject)?.let { entry ->
                    if (entry.name.endsWith(CloudBackupArchiveHelper.SNAPSHOT_EXT, ignoreCase = true)) {
                        out.add(entry)
                    }
                }
            }
            val next = CloudBackupArchiveHelper.optStr(root, "nextPageToken")
            if (next.isEmpty()) return out
            pageToken = next
        }
        throw IllegalStateException("Google Drive 隔离区文件过多，未能完整扫描文件列表")
    }

    private fun createMultipartAppDataFile(
        accessToken: String,
        fileName: String,
        encryptedBytes: ByteArray
    ): CloudRemoteSnapshotMeta {
        val boundary = "gmo_drive_boundary_${System.nanoTime()}"
        val metadataJson = buildJsonObject {
            put("name", fileName)
            putJsonArray("parents") { add("appDataFolder") }
            put("mimeType", OCTET_STREAM)
        }.toString()
        val body = buildMultipartBody(boundary, metadataJson, encryptedBytes)
        val url = "$driveUploadBaseUrl/files?uploadType=multipart&fields=${CloudBackupArchiveHelper.urlEncode(FILE_FIELDS)}"
        val resp = executeBinaryRequest(url, "POST", accessToken, "multipart/related; boundary=$boundary", body)
        return parseDriveFileMeta(CloudBackupArchiveHelper.json.parseToJsonElement(resp).jsonObject)
    }

    private fun updateExistingMedia(
        accessToken: String,
        fileId: String,
        encryptedBytes: ByteArray
    ): CloudRemoteSnapshotMeta {
        val encodedId = CloudBackupArchiveHelper.urlEncode(fileId)
        val url = "$driveUploadBaseUrl/files/$encodedId?uploadType=media&fields=${CloudBackupArchiveHelper.urlEncode(FILE_FIELDS)}"
        val resp = executeBinaryRequest(url, "POST", accessToken, OCTET_STREAM, encryptedBytes, methodOverride = "PATCH")
        return parseDriveFileMeta(CloudBackupArchiveHelper.json.parseToJsonElement(resp).jsonObject)
    }

    private fun downloadMediaBytes(accessToken: String, fileId: String): ByteArray {
        val url = "$driveApiBaseUrl/files/${CloudBackupArchiveHelper.urlEncode(fileId)}?alt=media"
        validateGoogleApiEndpoint(url)
        val conn = openAuthorizedConnection(url, "GET", accessToken)
        return try {
            val status = conn.responseCode
            if (status !in 200..299) {
                throw driveHttpException("下载失败", status, CloudBackupArchiveHelper.readErrorSnippet(conn))
            }
            CloudBackupArchiveHelper.readBoundedBytes(conn, CloudBackupArchiveHelper.MAX_ENCRYPTED_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun executeJsonRequest(url: String, method: String, accessToken: String): String {
        validateGoogleApiEndpoint(url)
        val conn = openAuthorizedConnection(url, method, accessToken)
        return try {
            val status = conn.responseCode
            if (status !in 200..299) {
                throw driveHttpException("请求失败", status, CloudBackupArchiveHelper.readErrorSnippet(conn))
            }
            if (status == 204) "" else conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun executeBinaryRequest(
        url: String,
        method: String,
        accessToken: String,
        contentType: String,
        payload: ByteArray,
        methodOverride: String? = null
    ): String {
        validateGoogleApiEndpoint(url)
        val conn = openAuthorizedConnection(url, method, accessToken).apply {
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            if (methodOverride != null) setRequestProperty("X-HTTP-Method-Override", methodOverride)
            setFixedLengthStreamingMode(payload.size)
        }
        return try {
            conn.outputStream.use { it.write(payload) }
            val status = conn.responseCode
            if (status !in 200..299) {
                throw driveHttpException("上传失败", status, CloudBackupArchiveHelper.readErrorSnippet(conn))
            }
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val DEFAULT_DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        const val DEFAULT_DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        const val SNAPSHOT_FILE_NAME = "gmo-snapshot-v1.gmo.enc"
        private const val FILE_FIELDS = "id,name,modifiedTime,size,md5Checksum"
        private const val OCTET_STREAM = "application/octet-stream"
        private const val TOKEN_REFRESH_LEAD_MS = 60_000L
        private const val MAX_PROBE_PAGES = 20

        private val ALLOWED_HOSTS = setOf("www.googleapis.com", "oauth2.googleapis.com", "accounts.google.com")

        internal fun validateGoogleApiEndpoint(rawUrl: String) =
            CloudBackupArchiveHelper.validateHttpsHost(rawUrl, ALLOWED_HOSTS, "Google Drive")

        suspend fun exchangeAuthorizationCode(
            code: String,
            codeVerifier: String,
            clientId: String,
            redirectUri: String = GoogleDriveAuthStore.REDIRECT_URI,
            clientSecret: String = "",
            tokenEndpoint: String = GoogleDriveAuthStore.OAUTH_TOKEN_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<GoogleOAuthTokenResponse> = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") {
            val params = linkedMapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "client_id" to clientId.trim(),
                "code_verifier" to codeVerifier,
                "redirect_uri" to redirectUri
            )
            if (clientSecret.isNotBlank()) params["client_secret"] = clientSecret.trim()
            postFormTokenRequest(tokenEndpoint, params)
        }

        suspend fun refreshAccessToken(
            refreshToken: String,
            clientId: String,
            clientSecret: String = "",
            tokenEndpoint: String = GoogleDriveAuthStore.OAUTH_TOKEN_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<GoogleOAuthTokenResponse> = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") {
            require(refreshToken.isNotBlank()) { "缺少 Refresh Token，请重新授权 Google Drive" }
            val params = linkedMapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to refreshToken,
                "client_id" to clientId.trim()
            )
            if (clientSecret.isNotBlank()) params["client_secret"] = clientSecret.trim()
            postFormTokenRequest(tokenEndpoint, params)
        }

        suspend fun ensureValidAccessToken(
            context: Context,
            config: GoogleDriveSyncConfig,
            nowMs: Long = System.currentTimeMillis(),
            tokenEndpoint: String = GoogleDriveAuthStore.OAUTH_TOKEN_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            forceRefresh: Boolean = false
        ): Result<String> {
            if (!config.isAuthorized) {
                return Result.failure(IllegalStateException("请先完成 Google Drive OAuth 授权"))
            }
            if (!forceRefresh && config.accessToken.isNotBlank() && config.accessTokenExpiresAtMs - TOKEN_REFRESH_LEAD_MS > nowMs) {
                return Result.success(config.accessToken)
            }
            val refreshed = refreshAccessToken(
                config.refreshToken,
                config.effectiveClientId(),
                config.effectiveClientSecret(),
                tokenEndpoint,
                ioDispatcher
            ).getOrElse { return Result.failure(it) }
            val expiresAt = nowMs + refreshed.expiresInSeconds.coerceAtLeast(60L) * 1000L
            withContext(ioDispatcher) {
                GoogleDriveAuthStore.saveTokens(context, refreshed.accessToken, expiresAt, refreshed.refreshToken)
            }
            return Result.success(refreshed.accessToken)
        }

        private fun createClient(context: Context, config: GoogleDriveSyncConfig, ioDispatcher: CoroutineDispatcher) =
            GoogleDriveSyncClient(
                accessTokenProvider = { ensureValidAccessToken(context, config, ioDispatcher = ioDispatcher) },
                ioDispatcher = ioDispatcher,
                forceRefreshTokenProvider = {
                    ensureValidAccessToken(context, config, ioDispatcher = ioDispatcher, forceRefresh = true)
                }
            )

        suspend fun listSnapshotFiles(
            context: Context, config: GoogleDriveSyncConfig, ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<List<CloudRemoteFileEntry>> = createClient(context, config, ioDispatcher).listFiles()

        suspend fun testConnection(
            context: Context, config: GoogleDriveSyncConfig, ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<String> = createClient(context, config, ioDispatcher).listFiles().map { files ->
            if (files.isNotEmpty()) {
                "连接成功：已发现 ${files.size} 份 appDataFolder 加密快照（最新：${files[0].name}）"
            } else {
                "连接成功：Google Drive appDataFolder 隔离区就绪（尚无远端快照）"
            }
        }

        suspend fun uploadEncryptedSnapshot(
            context: Context,
            repository: MinusOneRepository,
            config: GoogleDriveSyncConfig,
            fileName: String = SNAPSHOT_FILE_NAME,
            overwrite: Boolean = true,
            targetFileId: String = "",
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<String> {
            if (!config.isReadyForSync) {
                return Result.failure(IllegalArgumentException("请先完成 Google Drive 授权并设置至少 6 位端到端加密口令"))
            }
            val safeName = CloudBackupArchiveHelper.sanitizeCloudFileName(fileName, SNAPSHOT_FILE_NAME)
            val (payload, encrypted) = CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") {
                CloudBackupArchiveHelper.captureAndEncryptSnapshot(context, repository, config.encryptionPassphrase)
            }.getOrElse { return Result.failure(it) }
            val uploaded = createClient(context, config, ioDispatcher)
                .uploadFile(safeName, encrypted, overwrite, targetFileId)
            val meta = uploaded.getOrElse { err ->
                CloudSyncErrorClassifier.logFailure(RuntimeLogCategory.BACKUP, "GDRIVE_UPLOAD_FAIL", err)
                return Result.failure(err)
            }
            return CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") {
                val summary = "$safeName · ${CloudBackupArchiveHelper.formatUploadSummary(payload, encrypted.size)}"
                GoogleDriveAuthStore.updateLastSyncMetadata(context, summary, meta.validator, meta.remoteId)
                AppRuntimeLogStore.info(RuntimeLogCategory.BACKUP, "GDRIVE_UPLOAD_OK", summary)
                summary
            }.onFailure { err ->
                CloudSyncErrorClassifier.logFailure(RuntimeLogCategory.BACKUP, "GDRIVE_UPLOAD_FAIL", err)
            }
        }

        suspend fun downloadAndPreviewSnapshot(
            context: Context,
            config: GoogleDriveSyncConfig,
            targetFile: CloudRemoteFileEntry? = null,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<CloudDownloadPreview> {
            if (!config.isReadyForSync) {
                return Result.failure(IllegalArgumentException("请先完成 Google Drive 授权并输入端到端解密口令"))
            }
            val client = createClient(context, config, ioDispatcher)
            val downloaded = if (targetFile != null) client.downloadFile(targetFile) else client.download()
            val (encryptedBytes, meta) = downloaded.getOrElse { err ->
                CloudSyncErrorClassifier.logFailure(RuntimeLogCategory.BACKUP, "GDRIVE_PULL_FAIL", err)
                return Result.failure(err)
            }
            return CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") {
                val decoded = CloudBackupArchiveHelper.decryptAndDecodeSnapshot(
                    encryptedBytes, config.encryptionPassphrase
                )
                CloudDownloadPreview(CloudBackupProvider.GOOGLE_DRIVE, decoded, meta)
            }.onFailure { err ->
                CloudSyncErrorClassifier.logFailure(RuntimeLogCategory.BACKUP, "GDRIVE_DECODE_FAIL", err)
            }
        }

        suspend fun deleteSnapshotFile(
            context: Context, config: GoogleDriveSyncConfig, fileId: String,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<Unit> = createClient(context, config, ioDispatcher).deleteFile(fileId)

        suspend fun revokeTokenBestEffort(
            token: String,
            revokeEndpoint: String = GoogleDriveAuthStore.OAUTH_REVOKE_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ) {
            if (token.isBlank()) return
            CloudBackupArchiveHelper.runCloudIo(ioDispatcher, "Google Drive") {
                validateGoogleApiEndpoint(revokeEndpoint)
                val body = "token=${CloudBackupArchiveHelper.urlEncode(token)}".toByteArray(StandardCharsets.UTF_8)
                val conn = CloudBackupArchiveHelper.openFormPostConnection(revokeEndpoint, body.size)
                try {
                    conn.outputStream.use { it.write(body) }
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.BACKUP,
                    "GDRIVE_REVOKE_WARN",
                    "撤销 Google 令牌失败（已忽略）：${err.message ?: err.javaClass.simpleName}"
                )
            }
        }

        private fun postFormTokenRequest(endpoint: String, params: Map<String, String>): GoogleOAuthTokenResponse {
            validateGoogleApiEndpoint(endpoint)
            val encoded = params.entries.joinToString("&") { (k, v) ->
                "${CloudBackupArchiveHelper.urlEncode(k)}=${CloudBackupArchiveHelper.urlEncode(v)}"
            }.toByteArray(StandardCharsets.UTF_8)
            val conn = CloudBackupArchiveHelper.openFormPostConnection(endpoint, encoded.size)
            return try {
                conn.outputStream.use { it.write(encoded) }
                val status = conn.responseCode
                if (status !in 200..299) {
                    throw IOException(formatDriveHttpError("令牌请求失败", status, CloudBackupArchiveHelper.readErrorSnippet(conn)))
                }
                val rawText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val json = CloudBackupArchiveHelper.json.parseToJsonElement(rawText).jsonObject
                val access = CloudBackupArchiveHelper.optStr(json, "access_token")
                require(access.isNotEmpty()) { "Google OAuth 响应缺少 access_token" }
                val expiresIn = (json["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600L
                val refresh = CloudBackupArchiveHelper.optStr(json, "refresh_token").takeIf { it.isNotEmpty() }
                GoogleOAuthTokenResponse(accessToken = access, expiresInSeconds = expiresIn, refreshToken = refresh)
            } finally {
                conn.disconnect()
            }
        }
    }
}

private const val DRIVE_OCTET_STREAM = "application/octet-stream"
private const val DRIVE_CONNECT_TIMEOUT_MS = 15_000
private const val DRIVE_READ_TIMEOUT_MS = 30_000

private fun openAuthorizedConnection(url: String, method: String, accessToken: String): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = DRIVE_CONNECT_TIMEOUT_MS
        readTimeout = DRIVE_READ_TIMEOUT_MS
        instanceFollowRedirects = false
        setRequestProperty("Authorization", "Bearer $accessToken")
        setRequestProperty("Accept", "application/json")
    }

private fun buildMultipartBody(boundary: String, metadataJson: String, binaryPayload: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    val header = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" +
        "$metadataJson\r\n--$boundary\r\nContent-Type: $DRIVE_OCTET_STREAM\r\n\r\n"
    out.write(header.toByteArray(StandardCharsets.UTF_8))
    out.write(binaryPayload)
    out.write("\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
    return out.toByteArray()
}

private fun parseDriveFileMeta(obj: JsonObject): CloudRemoteSnapshotMeta {
    val id = CloudBackupArchiveHelper.optStr(obj, "id")
    val modified = CloudBackupArchiveHelper.optStr(obj, "modifiedTime")
    val md5 = CloudBackupArchiveHelper.optStr(obj, "md5Checksum")
    val sizePrim = obj["size"] as? JsonPrimitive
    val size = sizePrim?.longOrNull ?: sizePrim?.contentOrNull?.toLongOrNull() ?: -1L
    val validator = listOf(id, modified, md5).filter { it.isNotEmpty() }.joinToString("|")
    return CloudRemoteSnapshotMeta(id.isNotEmpty(), validator, size, modified, id)
}

private fun parseDriveFileEntry(obj: JsonObject): CloudRemoteFileEntry? {
    val name = CloudBackupArchiveHelper.optStr(obj, "name")
    val meta = parseDriveFileMeta(obj)
    return if (meta.exists && name.isNotEmpty()) {
        CloudRemoteFileEntry(name, meta.remoteId, meta.validator, meta.sizeBytes, meta.modifiedTime)
    } else null
}

private class DriveUnauthorizedException(message: String) : IOException(message)

private fun driveHttpException(action: String, status: Int, snippet: String): IOException {
    val msg = formatDriveHttpError(action, status, snippet)
    return if (status == 401) DriveUnauthorizedException(msg) else IOException(msg)
}

internal fun formatDriveHttpError(action: String, status: Int, snippet: String): String {
    val clean = snippet.replace('\n', ' ').trim()
    return when {
        clean.contains("invalid_grant", ignoreCase = true) ->
            "Google 授权已过期或被撤销（invalid_grant），请重新一键授权"
        clean.contains("redirect_uri_mismatch", ignoreCase = true) ->
            "OAuth 回调地址不匹配（redirect_uri_mismatch），请确认客户端已开启自定义 URI Scheme"
        clean.contains("access_denied", ignoreCase = true) ->
            "Google 拒绝访问（access_denied），请确认同意屏幕已发布或已加入测试用户"
        status == 401 -> "Google Drive 授权已失效（HTTP 401），请重新授权"
        status == 403 -> "Google Drive 权限被拒绝或未启用 Drive API（HTTP 403）"
        status == 404 -> "Google Drive 远端文件不存在（HTTP 404）"
        clean.isNotEmpty() -> "Google Drive $action（HTTP $status）：${clean.take(120)}"
        else -> "Google Drive $action（HTTP $status）"
    }
}
