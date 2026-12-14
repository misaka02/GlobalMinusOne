package com.example.globalminusone.system.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val GITHUB_REPO_API_BASE = "https://api.github.com/repos/misaka02/GlobalMinusOne"
internal const val GITHUB_OFFICIAL_RELEASES_BASE = "https://github.com/misaka02/GlobalMinusOne/releases"

internal class GitHubHttpResponse(val code: Int, val body: ByteArray)

internal class GitHubHttpException(val code: Int, message: String) : IOException(message)

internal fun interface GitHubHttpClient {
    fun get(url: String, accept: String?, maxBytes: Int): GitHubHttpResponse

    fun getWithAuth(
        url: String,
        accept: String?,
        maxBytes: Int,
        authorizationHeader: String?
    ): GitHubHttpResponse = get(url, accept, maxBytes)
}

/**
 * Shared lightweight HTTPS client & GitHub mirror/SHA-256 helpers used by both
 * OCR catalog/model downloads and online app update checking/downloading.
 */
internal object GitHubReleaseApiClient : GitHubHttpClient {

    private const val USER_AGENT = "GlobalMinusOne/2.42"
    private const val GITHUB_API_HOST = "api.github.com"

    override fun get(url: String, accept: String?, maxBytes: Int): GitHubHttpResponse =
        getWithAuth(url, accept, maxBytes, null)

    override fun getWithAuth(
        url: String,
        accept: String?,
        maxBytes: Int,
        authorizationHeader: String?
    ): GitHubHttpResponse {
        var current = url
        repeat(5) {
            val uri = URI(current)
            require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) { "仅支持 HTTPS 资源请求" }
            val conn = openGetConnection(current, uri, accept, authorizationHeader)
            try {
                val code = conn.responseCode
                if (code in 301..308 && code != 304 && code != 305) {
                    current = resolveRedirectLocation(uri, conn, code)
                    return@repeat
                }
                if (code >= 400) throw buildHttpError(code, conn)
                return GitHubHttpResponse(code, readBoundedBytes(conn, maxBytes))
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("HTTP 重定向次数过多")
    }

    private fun openGetConnection(
        current: String,
        uri: URI,
        accept: String?,
        authorizationHeader: String?
    ): HttpURLConnection = (URL(current).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = 12_000
        readTimeout = 15_000
        requestMethod = "GET"
        setRequestProperty("User-Agent", USER_AGENT)
        if (!accept.isNullOrBlank()) setRequestProperty("Accept", accept)
        if (!authorizationHeader.isNullOrBlank() && uri.host.equals(GITHUB_API_HOST, true)) {
            setRequestProperty("Authorization", authorizationHeader)
        }
    }

    private fun buildHttpError(code: Int, conn: HttpURLConnection): GitHubHttpException {
        val rateLimited = code == 429 ||
            (code == 403 && conn.getHeaderField("X-RateLimit-Remaining") == "0")
        val msg = if (rateLimited) "GitHub API 触发频率限制（HTTP $code）" else "HTTP $code"
        return GitHubHttpException(code, msg)
    }

    private fun resolveRedirectLocation(uri: URI, conn: HttpURLConnection, code: Int): String {
        val loc = conn.getHeaderField("Location").orEmpty().trim()
        if (loc.isEmpty()) throw GitHubHttpException(code, "Redirect missing Location")
        return uri.resolve(loc).toString()
    }

    private fun readBoundedBytes(conn: HttpURLConnection, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        (conn.inputStream ?: throw IOException("Empty HTTP body")).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) throw IOException("响应体超过最大限制 ($maxBytes bytes)")
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun <T> runCancellableHttps(
        initialUrl: String,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 20_000,
        maxRedirects: Int = 8,
        onResponse: (HttpURLConnection, AtomicBoolean) -> T
    ): T = suspendCancellableCoroutine { cont ->
        val activeConn = AtomicReference<HttpURLConnection?>(null)
        val cancelled = AtomicBoolean(false)
        val worker = CompletableFuture.runAsync({
            var curConn: HttpURLConnection? = null
            try {
                val finalConn = openFollowingHttpsRedirects(
                    initialUrl, connectTimeoutMs, readTimeoutMs, maxRedirects, cancelled, activeConn
                ) { curConn = it }
                val value = onResponse(finalConn, cancelled)
                if (cont.isActive) cont.resume(value)
            } catch (t: Throwable) {
                if (cont.isActive) cont.resumeWithException(t)
            } finally {
                activeConn.getAndSet(null)?.let { runCatching { it.disconnect() } }
                runCatching { curConn?.disconnect() }
            }
        }, Dispatchers.IO.asExecutor())
        cont.invokeOnCancellation {
            cancelled.set(true)
            Dispatchers.IO.asExecutor().execute { runCatching { activeConn.getAndSet(null)?.disconnect() } }
            worker.cancel(true)
        }
    }

    @Suppress("LongParameterList")
    private fun openFollowingHttpsRedirects(
        initialUrl: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        maxRedirects: Int,
        cancelled: AtomicBoolean,
        activeConn: AtomicReference<HttpURLConnection?>,
        onCurrent: (HttpURLConnection?) -> Unit
    ): HttpURLConnection {
        var target = URL(initialUrl.trim())
        for (redirect in 0..maxRedirects) {
            if (cancelled.get()) throw CancellationException("HTTP request cancelled")
            require(target.protocol.equals("https", true) && target.userInfo == null && target.host.isNotBlank()) {
                "网络请求必须使用不含账号密码的 HTTPS 地址"
            }
            val conn = (target.openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            onCurrent(conn)
            activeConn.set(conn)
            val status = conn.responseCode
            if (status in listOf(301, 302, 303, 307, 308)) {
                target = URL(target, conn.getHeaderField("Location") ?: error("重定向缺少目标地址"))
                activeConn.set(null)
                conn.disconnect()
                onCurrent(null)
                continue
            }
            if (cancelled.get()) throw CancellationException("HTTP request cancelled")
            return conn
        }
        error("网络请求重定向次数过多")
    }

    fun normalizeMirrorPrefix(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("加速前缀格式无效，请输入完整 https:// 地址")
        require(
            uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
        ) { "加速前缀必须为不含账号密码与查询参数的 HTTPS 地址" }
        return trimmed
    }

    fun applyMirrorPrefix(officialUrl: String, mirrorPrefix: String): String {
        val prefix = normalizeMirrorPrefix(mirrorPrefix)
        if (prefix.isEmpty()) return officialUrl
        val uri = runCatching { URI(officialUrl) }.getOrNull() ?: return officialUrl
        return if (uri.scheme.equals("https", true) && uri.host.equals("github.com", true)) {
            "$prefix/$officialUrl"
        } else {
            officialUrl
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Suppress("LongParameterList")
    fun copyStreamWithSha256(
        input: InputStream,
        dest: File,
        maxBytes: Long,
        exactBytes: Long? = null,
        label: String = "文件",
        onProgress: (Long) -> Unit = {}
    ): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var total = 0L
        var lastTick = -1L
        dest.outputStream().use { out ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                check(total <= maxBytes) { "$label 大于指定长度" }
                out.write(buf, 0, n)
                md.update(buf, 0, n)
                if (lastTick != total / 262144L) {
                    lastTick = total / 262144L
                    onProgress(total)
                }
            }
            if (exactBytes != null) check(total == exactBytes) { "$label 大小不匹配" }
            out.fd.sync()
        }
        val sha = md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return total to sha
    }
}
