package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : CloudBackupTransport {

    override val provider: CloudBackupProvider = CloudBackupProvider.GOOGLE_DRIVE

    override suspend fun probe(): Result<CloudRemoteSnapshotMeta> = withContext(ioDispatcher) {
        val token = accessTokenProvider().getOrElse { return@withContext Result.failure(it) }
        runCatchingDrive { probeAppDataFile(token) }
    }

    override suspend fun upload(encryptedBytes: ByteArray): Result<CloudRemoteSnapshotMeta> =
        withContext(ioDispatcher) {
            require(encryptedBytes.isNotEmpty()) { "加密快照为空，无法上传" }
            val token = accessTokenProvider().getOrElse { return@withContext Result.failure(it) }
            runCatchingDrive {
                val existing = probeAppDataFile(token)
                if (existing.exists && existing.remoteId.isNotBlank()) {
                    updateExistingMedia(token, existing.remoteId, encryptedBytes)
                } else {
                    createMultipartAppDataFile(token, encryptedBytes)
                }
            }
        }

    override suspend fun download(): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>> =
        withContext(ioDispatcher) {
            val token = accessTokenProvider().getOrElse { return@withContext Result.failure(it) }
            runCatchingDrive {
                val meta = probeAppDataFile(token)
                if (!meta.exists || meta.remoteId.isBlank()) {
                    throw IllegalStateException("Google Drive 云端暂无加密备份快照")
                }
                downloadMediaBytes(token, meta.remoteId) to meta
            }
        }

    private fun probeAppDataFile(accessToken: String): CloudRemoteSnapshotMeta {
        val q = urlEncode("name='$SNAPSHOT_FILE_NAME' and trashed=false")
        val fields = urlEncode("nextPageToken,files(id,name,modifiedTime,size,md5Checksum)")
        val orderBy = urlEncode("modifiedTime desc")
        var pageToken = ""
        repeat(MAX_PROBE_PAGES) {
            val tokenPart = if (pageToken.isNotEmpty()) "&pageToken=${urlEncode(pageToken)}" else ""
            val url = "$driveApiBaseUrl/files?spaces=appDataFolder&q=$q&orderBy=$orderBy" +
                "&fields=$fields&pageSize=10$tokenPart"
            val root = driveJson.parseToJsonElement(executeJsonRequest(url, "GET", accessToken)).jsonObject
            val files = root["files"]?.jsonArray
            if (files != null && files.isNotEmpty()) {
                return parseFileMeta(files[0].jsonObject)
            }
            val next = root.optStr("nextPageToken")
            if (next.isEmpty()) return CloudRemoteSnapshotMeta(exists = false)
            pageToken = next
        }
        return CloudRemoteSnapshotMeta(exists = false)
    }

    private fun createMultipartAppDataFile(
        accessToken: String,
        encryptedBytes: ByteArray
    ): CloudRemoteSnapshotMeta {
        val boundary = "gmo_drive_boundary_${System.nanoTime()}"
        val metadataJson = buildJsonObject {
            put("name", SNAPSHOT_FILE_NAME)
            putJsonArray("parents") { add("appDataFolder") }
            put("mimeType", OCTET_STREAM)
        }.toString()
        val body = buildMultipartBody(boundary, metadataJson, encryptedBytes)
        val url = "$driveUploadBaseUrl/files?uploadType=multipart&fields=${urlEncode(FILE_FIELDS)}"
        val resp = executeBinaryRequest(url, "POST", accessToken, "multipart/related; boundary=$boundary", body)
        return parseFileMeta(driveJson.parseToJsonElement(resp).jsonObject)
    }

    private fun updateExistingMedia(
        accessToken: String,
        fileId: String,
        encryptedBytes: ByteArray
    ): CloudRemoteSnapshotMeta {
        val url = "$driveUploadBaseUrl/files/${urlEncode(fileId)}?uploadType=media&fields=${urlEncode(FILE_FIELDS)}"
        val resp = executeBinaryRequest(url, "POST", accessToken, OCTET_STREAM, encryptedBytes, methodOverride = "PATCH")
        return parseFileMeta(driveJson.parseToJsonElement(resp).jsonObject)
    }

    private fun downloadMediaBytes(accessToken: String, fileId: String): ByteArray {
        val url = "$driveApiBaseUrl/files/${urlEncode(fileId)}?alt=media"
        validateGoogleApiEndpoint(url)
        val conn = openAuthorizedConnection(url, "GET", accessToken)
        return try {
            val status = conn.responseCode
            if (status !in 200..299) {
                throw IOException(formatDriveHttpError("下载失败", status, readErrorSnippet(conn)))
            }
            readBoundedBytes(conn, CloudBackupArchiveHelper.MAX_ENCRYPTED_BYTES)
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
                throw IOException(formatDriveHttpError("请求失败", status, readErrorSnippet(conn)))
            }
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    @Suppress("LongParameterList")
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
                throw IOException(formatDriveHttpError("上传失败", status, readErrorSnippet(conn)))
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
        private const val FILE_FIELDS = "id,modifiedTime,size,md5Checksum"
        private const val OCTET_STREAM = "application/octet-stream"
        private const val TOKEN_REFRESH_LEAD_MS = 60_000L
        private const val MAX_PROBE_PAGES = 5

        internal fun validateGoogleApiEndpoint(rawUrl: String) {
            val parsed = URL(rawUrl)
            val host = parsed.host.lowercase(Locale.ROOT)
            val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
            if (!isLoopback) {
                require(parsed.protocol.equals("https", ignoreCase = true)) { "Google Drive 接口仅允许 HTTPS 连接" }
                val allowed = host == "www.googleapis.com" ||
                    host == "oauth2.googleapis.com" ||
                    host == "accounts.google.com"
                require(allowed) { "已拦截非 Google 官方域名的请求：$host" }
            }
        }

        @Suppress("LongParameterList")
        suspend fun exchangeAuthorizationCode(
            code: String,
            codeVerifier: String,
            clientId: String,
            redirectUri: String = GoogleDriveAuthStore.REDIRECT_URI,
            clientSecret: String = "",
            tokenEndpoint: String = GoogleDriveAuthStore.OAUTH_TOKEN_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<GoogleOAuthTokenResponse> = withContext(ioDispatcher) {
            runCatchingDrive {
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
        }

        suspend fun refreshAccessToken(
            refreshToken: String,
            clientId: String,
            clientSecret: String = "",
            tokenEndpoint: String = GoogleDriveAuthStore.OAUTH_TOKEN_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<GoogleOAuthTokenResponse> = withContext(ioDispatcher) {
            runCatchingDrive {
                require(refreshToken.isNotBlank()) { "缺少 Refresh Token，请重新授权 Google Drive" }
                val params = linkedMapOf(
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken,
                    "client_id" to clientId.trim()
                )
                if (clientSecret.isNotBlank()) params["client_secret"] = clientSecret.trim()
                postFormTokenRequest(tokenEndpoint, params)
            }
        }

        suspend fun ensureValidAccessToken(
            context: Context,
            config: GoogleDriveSyncConfig,
            nowMs: Long = System.currentTimeMillis(),
            tokenEndpoint: String = GoogleDriveAuthStore.OAUTH_TOKEN_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<String> {
            if (!config.isAuthorized) {
                return Result.failure(IllegalStateException("请先完成 Google Drive OAuth 授权"))
            }
            if (config.accessToken.isNotBlank() && config.accessTokenExpiresAtMs - TOKEN_REFRESH_LEAD_MS > nowMs) {
                return Result.success(config.accessToken)
            }
            return refreshAccessToken(
                config.refreshToken, config.clientId, config.clientSecret, tokenEndpoint, ioDispatcher
            ).map { resp ->
                val expiresAt = nowMs + resp.expiresInSeconds.coerceAtLeast(60L) * 1000L
                GoogleDriveAuthStore.saveTokens(context, resp.accessToken, expiresAt, resp.refreshToken)
                resp.accessToken
            }
        }

        suspend fun testConnection(
            context: Context,
            config: GoogleDriveSyncConfig,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<String> = GoogleDriveSyncClient(
            accessTokenProvider = { ensureValidAccessToken(context, config, ioDispatcher = ioDispatcher) },
            ioDispatcher = ioDispatcher
        ).probe().map { meta ->
            if (meta.exists) {
                "连接成功：已发现 appDataFolder 加密快照（${meta.sizeBytes.coerceAtLeast(0L) / 1024} KB）"
            } else {
                "连接成功：Google Drive appDataFolder 隔离区就绪（尚无远端快照）"
            }
        }

        suspend fun uploadEncryptedSnapshot(
            context: Context,
            repository: MinusOneRepository,
            config: GoogleDriveSyncConfig,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<String> = withContext(ioDispatcher) {
            if (!config.isReadyForSync) {
                return@withContext Result.failure(
                    IllegalArgumentException("请先完成 Google Drive 授权并设置至少 6 位端到端加密口令")
                )
            }
            val (payload, encrypted) = runCatchingDrive {
                CloudBackupArchiveHelper.captureAndEncryptSnapshot(context, repository, config.encryptionPassphrase)
            }.getOrElse { return@withContext Result.failure(it) }
            GoogleDriveSyncClient(
                accessTokenProvider = { ensureValidAccessToken(context, config, ioDispatcher = ioDispatcher) },
                ioDispatcher = ioDispatcher
            ).upload(encrypted).map { meta ->
                val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date())
                val cards = if (payload.customCardPackages.isNotEmpty()) {
                    " · ${payload.customCardPackages.size} 张自定义卡片"
                } else ""
                val summary = "$stamp 已上传（${payload.state.pages.size} 页$cards · ${encrypted.size / 1024} KB）"
                GoogleDriveAuthStore.updateLastSyncMetadata(context, summary, meta.validator, meta.remoteId)
                AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "GDRIVE_UPLOAD_OK", summary)
                summary
            }.onFailure { err ->
                AppRuntimeLogStore.error(
                    RuntimeLogCategory.WEBDAV, "GDRIVE_UPLOAD_FAIL", err.message ?: err.javaClass.simpleName
                )
            }
        }

        suspend fun downloadAndPreviewSnapshot(
            context: Context,
            config: GoogleDriveSyncConfig,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): Result<CloudDownloadPreview> = withContext(ioDispatcher) {
            if (!config.isReadyForSync) {
                return@withContext Result.failure(
                    IllegalArgumentException("请先完成 Google Drive 授权并输入端到端解密口令")
                )
            }
            val client = GoogleDriveSyncClient(
                accessTokenProvider = { ensureValidAccessToken(context, config, ioDispatcher = ioDispatcher) },
                ioDispatcher = ioDispatcher
            )
            val (encryptedBytes, meta) = client.download().getOrElse { return@withContext Result.failure(it) }
            runCatchingDrive {
                val decoded = CloudBackupArchiveHelper.decryptAndDecodeSnapshot(
                    encryptedBytes, config.encryptionPassphrase
                )
                CloudDownloadPreview(CloudBackupProvider.GOOGLE_DRIVE, decoded, meta)
            }
        }

        suspend fun revokeTokenBestEffort(
            token: String,
            revokeEndpoint: String = GoogleDriveAuthStore.OAUTH_REVOKE_ENDPOINT,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ) = withContext(ioDispatcher) {
            if (token.isBlank()) return@withContext
            runCatchingDrive {
                validateGoogleApiEndpoint(revokeEndpoint)
                val body = "token=${urlEncode(token)}".toByteArray(StandardCharsets.UTF_8)
                val conn = openFormPostConnection(revokeEndpoint, body.size)
                try {
                    conn.outputStream.use { it.write(body) }
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            }
        }

        private fun postFormTokenRequest(
            endpoint: String,
            params: Map<String, String>
        ): GoogleOAuthTokenResponse {
            validateGoogleApiEndpoint(endpoint)
            val encoded = params.entries.joinToString("&") { (k, v) -> "${urlEncode(k)}=${urlEncode(v)}" }
                .toByteArray(StandardCharsets.UTF_8)
            val conn = openFormPostConnection(endpoint, encoded.size)
            return try {
                conn.outputStream.use { it.write(encoded) }
                val status = conn.responseCode
                if (status !in 200..299) {
                    throw IOException(formatDriveHttpError("令牌请求失败", status, readErrorSnippet(conn)))
                }
                val rawText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val json = driveJson.parseToJsonElement(rawText).jsonObject
                val access = json.optStr("access_token")
                require(access.isNotEmpty()) { "Google OAuth 响应缺少 access_token" }
                val expiresIn = (json["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600L
                val refresh = json.optStr("refresh_token").takeIf { it.isNotEmpty() }
                GoogleOAuthTokenResponse(accessToken = access, expiresInSeconds = expiresIn, refreshToken = refresh)
            } finally {
                conn.disconnect()
            }
        }
    }
}

private val driveJson = Json { ignoreUnknownKeys = true }
private const val DRIVE_OCTET_STREAM = "application/octet-stream"
private const val DRIVE_CONNECT_TIMEOUT_MS = 15_000
private const val DRIVE_READ_TIMEOUT_MS = 30_000

private fun openFormPostConnection(url: String, contentLength: Int): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = DRIVE_CONNECT_TIMEOUT_MS
        readTimeout = DRIVE_READ_TIMEOUT_MS
        instanceFollowRedirects = false
        doOutput = true
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        setRequestProperty("Accept", "application/json")
        setFixedLengthStreamingMode(contentLength)
    }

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

private fun JsonObject.optStr(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

private fun parseFileMeta(obj: JsonObject): CloudRemoteSnapshotMeta {
    val id = obj.optStr("id")
    val modified = obj.optStr("modifiedTime")
    val md5 = obj.optStr("md5Checksum")
    val sizePrim = obj["size"] as? JsonPrimitive
    val size = sizePrim?.longOrNull ?: sizePrim?.contentOrNull?.toLongOrNull() ?: -1L
    val validator = listOf(id, modified, md5).filter { it.isNotEmpty() }.joinToString("|")
    return CloudRemoteSnapshotMeta(id.isNotEmpty(), validator, size, modified, id)
}

private fun readBoundedBytes(conn: HttpURLConnection, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0L
    conn.inputStream.use { input ->
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IllegalArgumentException("远端备份体积超出安全上限，已中止下载")
            out.write(buf, 0, read)
        }
    }
    return out.toByteArray()
}

private fun urlEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

private fun readErrorSnippet(conn: HttpURLConnection): String = try {
    conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText().take(240) }.orEmpty()
} catch (_: IOException) {
    ""
}

private fun formatDriveHttpError(action: String, status: Int, snippet: String): String = when (status) {
    401 -> "Google Drive 授权已失效（HTTP 401），请重新授权"
    403 -> "Google Drive 权限被拒绝或未启用 Drive API（HTTP 403）"
    404 -> "Google Drive 远端文件不存在（HTTP 404）"
    else -> {
        val detail = snippet.replace('\n', ' ').trim().take(120)
        if (detail.isNotEmpty()) "Google Drive $action（HTTP $status）：$detail"
        else "Google Drive $action（HTTP $status）"
    }
}

private inline fun <T> runCatchingDrive(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: IOException) {
    Result.failure(IllegalStateException(e.message ?: "Google Drive 网络请求失败", e))
} catch (e: SerializationException) {
    Result.failure(IllegalStateException("Google Drive 响应解析失败：${e.message}", e))
} catch (e: IllegalArgumentException) {
    Result.failure(e)
} catch (e: IllegalStateException) {
    Result.failure(e)
}
