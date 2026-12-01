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
            val code = openAuthedConnection(baseUrl, "OPTIONS", config).run {
                try {
                    responseCode
                } finally {
                    disconnect()
                }
            }
            classifyOptionsStatus(code)
        }
    }

    suspend fun uploadEncryptedSnapshot(
        context: Context,
        repository: MinusOneRepository,
        config: WebDavSyncConfig,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<String> = withContext(ioDispatcher) {
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl,
            config.remotePath,
            verifyDnsOnConnect = true
        ).getOrElse { return@withContext Result.failure(it) }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先设置至少 6 位端到端加密口令"))
        }
        runCatchingIo {
            val baos = ByteArrayOutputStream()
            val payload = NativeBackupStore(context, repository).export(baos)
            val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(baos.toByteArray(), config.encryptionPassphrase)
            ensureParentDirectories(config.serverUrl, targetUrl, config)
            val putCode = uploadBytes(targetUrl, encrypted, config)
            require(putCode in 200..299) { formatHttpError("上传失败", putCode) }
            val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date())
            val summary = "$stamp 已上传（${payload.state.pages.size} 页 · ${encrypted.size / 1024} KB）"
            WebDavSyncCredentialsStore.updateLastSyncSummary(context, summary)
            summary
        }
    }

    suspend fun downloadAndPreviewSnapshot(
        context: Context,
        repository: MinusOneRepository,
        config: WebDavSyncConfig,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<DecodedNativeBackup> = withContext(ioDispatcher) {
        val targetUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            config.serverUrl,
            config.remotePath,
            verifyDnsOnConnect = true
        ).getOrElse { return@withContext Result.failure(it) }
        if (config.encryptionPassphrase.length < 6) {
            return@withContext Result.failure(IllegalArgumentException("请先填写至少 6 位端到端解密口令"))
        }
        runCatchingIo {
            val encrypted = downloadBoundedBytes(targetUrl, config)
            val plainZip = WebDavEncryptedArchiveCodec.decryptSnapshot(encrypted, config.encryptionPassphrase)
            NativeBackupStore(context, repository).preview(ByteArrayInputStream(plainZip))
        }
    }

    internal fun isAcceptableMkcolStatus(code: Int): Boolean = code in 200..299 || code == 405

    private fun ensureParentDirectories(baseUrlStr: String, targetUrl: URL, config: WebDavSyncConfig) {
        val basePath = URL(baseUrlStr.trim().trimEnd('/')).path.trimEnd('/')
        val fullDirPath = targetUrl.path.substringBeforeLast('/', "")
        if (fullDirPath.length <= basePath.length) return
        val rel = fullDirPath.removePrefix(basePath).trim('/')
        if (rel.isEmpty()) return
        var cur = basePath
        val prefix = "${targetUrl.protocol}://${targetUrl.authority}"
        rel.split('/').filter { it.isNotEmpty() }.forEach { seg ->
            cur = "$cur/$seg"
            val code = openAuthedConnection(URL("$prefix$cur/"), "MKCOL", config).run {
                try {
                    responseCode
                } finally {
                    disconnect()
                }
            }
            check(isAcceptableMkcolStatus(code)) { formatHttpError("创建远端目录失败", code) }
        }
    }

    private fun uploadBytes(targetUrl: URL, bytes: ByteArray, config: WebDavSyncConfig): Int {
        val conn = openAuthedConnection(targetUrl, "PUT", config).apply {
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Content-Type", "application/octet-stream")
        }
        return try {
            conn.outputStream.use { it.write(bytes) }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadBoundedBytes(targetUrl: URL, config: WebDavSyncConfig): ByteArray {
        val conn = openAuthedConnection(targetUrl, "GET", config)
        return try {
            val code = conn.responseCode
            require(code in 200..299) { formatHttpError("拉取远端备份失败", code) }
            conn.inputStream.use { input ->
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
        } finally {
            conn.disconnect()
        }
    }

    private fun openAuthedConnection(url: URL, method: String, config: WebDavSyncConfig): HttpURLConnection =
        (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            if (config.username.isNotBlank() || config.password.isNotEmpty()) {
                val token = Base64.getEncoder()
                    .encodeToString("${config.username}:${config.password}".toByteArray(Charsets.UTF_8))
                setRequestProperty("Authorization", "Basic $token")
            }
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
}
