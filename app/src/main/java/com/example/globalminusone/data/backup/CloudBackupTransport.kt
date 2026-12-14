package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import java.io.ByteArrayInputStream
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal enum class CloudBackupProvider(val displayName: String) {
    WEBDAV("WebDAV"),
    GOOGLE_DRIVE("Google Drive"),
    GITHUB("GitHub")
}

internal data class CloudRemoteSnapshotMeta(
    val exists: Boolean,
    val validator: String = "",
    val sizeBytes: Long = -1L,
    val modifiedTime: String = "",
    val remoteId: String = ""
)

internal data class CloudRemoteFileEntry(
    val name: String,
    val remoteId: String,
    val validator: String = "",
    val sizeBytes: Long = -1L,
    val modifiedTime: String = ""
)

internal data class CloudDownloadPreview(
    val provider: CloudBackupProvider,
    val backup: DecodedNativeBackup,
    val remoteMeta: CloudRemoteSnapshotMeta
)

/**
 * Unified encrypted cloud backup transport abstraction shared across WebDAV and Google Drive.
 * Both transports exclusively carry local `GMOE v1` AES-256-GCM encrypted archives produced by
 * [WebDavEncryptedArchiveCodec], so cloud providers never see plaintext configurations.
 */
internal interface CloudBackupTransport {
    val provider: CloudBackupProvider
    suspend fun probe(): Result<CloudRemoteSnapshotMeta>
    suspend fun upload(encryptedBytes: ByteArray): Result<CloudRemoteSnapshotMeta>
    suspend fun download(): Result<Pair<ByteArray, CloudRemoteSnapshotMeta>>
}

internal object CloudBackupArchiveHelper {
    const val MIN_PASSPHRASE_LENGTH = 6
    const val SNAPSHOT_EXT = ".gmo.enc"
    const val MAX_ENCRYPTED_BYTES = NativeBackupCodec.MAX_ARCHIVE_BYTES + 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_FILE_STEM_LEN = 56
    private val illegalFileChars = Regex("[\\\\/:*?\"<>|'\\r\\n\\t]")

    fun sanitizeCloudFileName(
        raw: String,
        fallback: String = GoogleDriveSyncClient.SNAPSHOT_FILE_NAME
    ): String {
        val cleaned = raw.replace(illegalFileChars, "").trim().trimStart('.')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
        val stem = stripSnapshotExt(cleaned).trim().trimEnd('.').take(MAX_FILE_STEM_LEN).trim()
        return if (stem.isEmpty()) fallback else "$stem$SNAPSHOT_EXT"
    }

    fun stripSnapshotExt(name: String): String =
        if (name.endsWith(SNAPSHOT_EXT, ignoreCase = true)) name.dropLast(SNAPSHOT_EXT.length) else name

    fun suggestNewFileName(
        existingNames: Collection<String>,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (existingNames.isEmpty()) return GoogleDriveSyncClient.SNAPSHOT_FILE_NAME
        fun taken(name: String) = existingNames.any { it.equals(name, ignoreCase = true) }
        val minStamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date(nowMs))
        val candidate = "backup-$minStamp$SNAPSHOT_EXT"
        if (!taken(candidate)) return candidate
        val secStamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(nowMs))
        val secCandidate = "backup-$secStamp$SNAPSHOT_EXT"
        if (!taken(secCandidate)) return secCandidate
        for (i in 2..99) {
            val numbered = "backup-$secStamp-$i$SNAPSHOT_EXT"
            if (!taken(numbered)) return numbered
        }
        return "backup-${nowMs}$SNAPSHOT_EXT"
    }

    fun openFormPostConnection(
        url: String,
        contentLength: Int,
        userAgent: String? = null
    ): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        instanceFollowRedirects = false
        doOutput = true
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        setRequestProperty("Accept", "application/json")
        if (!userAgent.isNullOrEmpty()) setRequestProperty("User-Agent", userAgent)
        setFixedLengthStreamingMode(contentLength)
    }

    fun captureAndEncryptSnapshot(
        context: Context,
        repository: MinusOneRepository,
        passphrase: String
    ): Pair<NativeBackupPayload, ByteArray> {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "请先设置至少 $MIN_PASSPHRASE_LENGTH 位端到端加密口令"
        }
        val backup = NativeBackupStore(context, repository).captureStrictForSync()
        val rawOut = ByteArrayOutputStream()
        NativeBackupCodec.write(rawOut, backup)
        val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(rawOut.toByteArray(), passphrase)
        return backup.payload to encrypted
    }

    fun decryptAndDecodeSnapshot(
        encryptedBytes: ByteArray,
        passphrase: String
    ): DecodedNativeBackup {
        require(encryptedBytes.size <= MAX_ENCRYPTED_BYTES) {
            "远端备份体积超过安全上限（${MAX_ENCRYPTED_BYTES / (1024 * 1024)} MB）"
        }
        val plainZip = WebDavEncryptedArchiveCodec.decryptSnapshot(encryptedBytes, passphrase)
        return NativeBackupCodec.read(ByteArrayInputStream(plainZip))
    }

    fun readBoundedBytes(conn: HttpURLConnection, maxBytes: Int = MAX_ENCRYPTED_BYTES): ByteArray {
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

    fun readErrorSnippet(conn: HttpURLConnection, maxChars: Int = 240): String = try {
        conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText().take(maxChars) }.orEmpty()
    } catch (_: IOException) {
        ""
    }

    fun urlEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    val json = Json { ignoreUnknownKeys = true }

    fun optStr(obj: JsonObject, key: String): String =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    fun validateHttpsHost(rawUrl: String, allowedHosts: Set<String>, label: String) {
        val parsed = URL(rawUrl)
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host != "127.0.0.1" && host != "localhost" && host != "::1") {
            require(parsed.protocol.equals("https", ignoreCase = true)) { "${label}仅允许 HTTPS 连接" }
            require(host in allowedHosts) { "已拦截非 $label 官方域名的请求：$host" }
        }
    }

    fun formatUploadSummary(payload: NativeBackupPayload, encryptedBytes: Int): String {
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date())
        val cards = if (payload.customCardPackages.isNotEmpty()) {
            " · ${payload.customCardPackages.size} 张自定义卡片"
        } else ""
        return "$stamp 已上传（${payload.state.pages.size} 页$cards · ${encryptedBytes / 1024} KB）"
    }

    suspend fun <T> runCloudIo(
        dispatcher: CoroutineDispatcher,
        label: String,
        block: () -> T
    ): Result<T> = withContext(dispatcher) {
        try {
            Result.success(block())
        } catch (e: IOException) {
            Result.failure(IllegalStateException(e.message ?: "$label 网络请求失败", e))
        } catch (e: SerializationException) {
            Result.failure(IllegalStateException("$label 响应解析失败：${e.message}", e))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: IllegalStateException) {
            Result.failure(e)
        }
    }
}
