package com.example.globalminusone.system.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

internal object CustomCardNetworkSecurity {
    const val MAX_HTTP_REQUEST_BYTES = 64 * 1024
    const val MAX_HTTP_RESPONSE_BYTES = 512 * 1024
    const val MAX_REDIRECT_HOPS = 2
    private val blockedHeaders = setOf("host", "connection", "content-length", "transfer-encoding")
    private val crossOriginSafeHeaders = setOf("accept", "accept-language", "user-agent", "cache-control")

    fun isDisallowedAddress(address: InetAddress): Boolean {
        val basicBlocked = address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress
        if (basicBlocked || address.isSiteLocalAddress || address.isMulticastAddress) return true
        val bytes = address.address
        val ipv4 = unwrapIpv4Bytes(bytes)
        if (ipv4 != null) return isDisallowedIpv4(ipv4)
        if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val isUniqueLocal = (b0 and 0xFE) == 0xFC
            val isLinkLocal = b0 == 0xFE && (b1 and 0xC0) == 0x80
            return isUniqueLocal || isLinkLocal
        }
        return false
    }

    fun validateHttpsUrlForCard(url: String, manifest: CustomCardManifest): Result<URL> = runCatchingCancellable {
        require(CustomCardPermission.NETWORK in manifest.parsedPermissions()) {
            "卡片未声明 network 权限"
        }
        val uri = URI(url.trim())
        require(uri.scheme.equals("https", ignoreCase = true)) { "仅允许使用 https:// 地址" }
        require(uri.rawUserInfo.isNullOrBlank()) { "禁止在 URL 中携带凭据信息" }
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')
        require(!host.isNullOrBlank()) { "请求地址缺少有效域名" }
        require(host in manifest.normalizedDomains()) { "域名 $host 不在卡片白名单内" }
        uri.toURL()
    }

    fun isSameOrigin(first: URL, second: URL): Boolean {
        val portA = if (first.port > 0) first.port else first.defaultPort
        val portB = if (second.port > 0) second.port else second.defaultPort
        return first.protocol.equals(second.protocol, ignoreCase = true) &&
            first.host.equals(second.host, ignoreCase = true) &&
            portA == portB
    }

    fun sanitizeRedirectHeaders(
        fromUrl: URL,
        toUrl: URL,
        headers: Map<String, String>
    ): Map<String, String> {
        if (headers.isEmpty() || isSameOrigin(fromUrl, toUrl)) return headers
        return headers.filterKeys { key ->
            key.trim().lowercase(Locale.ROOT) in crossOriginSafeHeaders
        }
    }

    fun resolveRedirectStep(
        currentUrl: URL,
        responseCode: Int,
        location: String,
        source: DeclarativeHttpSource,
        manifest: CustomCardManifest
    ): Pair<URL, DeclarativeHttpSource> {
        require(location.isNotBlank()) { "重定向缺少 Location" }
        val nextRaw = currentUrl.toURI().resolve(location).toString()
        val nextUrl = validateHttpsUrlForCard(nextRaw, manifest).getOrThrow()
        val sameOrigin = isSameOrigin(currentUrl, nextUrl)
        val downgradeMethod = !sameOrigin || (responseCode in setOf(301, 302, 303) && source.method == "POST")
        val safeHeaders = sanitizeRedirectHeaders(currentUrl, nextUrl, source.headers)
        val nextSource = source.copy(
            method = if (downgradeMethod) "GET" else source.method,
            body = if (downgradeMethod) "" else source.body,
            headers = safeHeaders
        )
        return nextUrl to nextSource
    }

    fun verifyAndListPublicAddresses(host: String): List<InetAddress> =
        filterAndOrderPublicAddresses(InetAddress.getAllByName(host))

    fun filterAndOrderPublicAddresses(addresses: Array<InetAddress>): List<InetAddress> {
        require(addresses.isNotEmpty()) { "无法解析域名" }
        for (addr in addresses) {
            require(!isDisallowedAddress(addr)) { "已拦截内网或保留地址访问：${addr.hostAddress}" }
        }
        val ipv4 = addresses.filterIsInstance<Inet4Address>()
        val others = addresses.filterNot { it is Inet4Address }
        return ipv4 + others
    }

    fun openPinnedGetWithFallback(
        originalUrl: URL,
        addresses: List<InetAddress>,
        source: DeclarativeHttpSource
    ): HttpsURLConnection = openPinnedRequestWithFallback(originalUrl, addresses, source)

    fun openPinnedRequestWithFallback(
        originalUrl: URL,
        addresses: List<InetAddress>,
        source: DeclarativeHttpSource
    ): HttpsURLConnection {
        val postBytes = preparePostBodyBytes(source)
        var lastError: IOException? = null
        for (addr in addresses) {
            val conn = openPinnedConnection(originalUrl, addr, source)
            var connected = false
            try {
                conn.connect()
                connected = true
                if (postBytes != null) {
                    conn.outputStream.use { os ->
                        os.write(postBytes)
                        os.flush()
                    }
                }
                return conn
            } catch (ex: IOException) {
                conn.disconnect()
                if (connected && postBytes != null) throw ex
                lastError = ex
            }
        }
        throw (lastError ?: IOException("无法连接目标服务器"))
    }

    internal fun preparePostBodyBytes(source: DeclarativeHttpSource): ByteArray? {
        if (!source.method.trim().equals("POST", ignoreCase = true) || source.body.isEmpty()) return null
        val bytes = source.body.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_HTTP_REQUEST_BYTES) { "POST 请求体超过 64 KB 上限" }
        return bytes
    }

    fun buildPinnedIpUrl(originalUrl: URL, pinned: InetAddress): URL {
        val rawIp = pinned.hostAddress?.substringBefore('%').orEmpty()
        val formattedHost = if (pinned is Inet6Address) "[$rawIp]" else rawIp
        val pathAndQuery = originalUrl.file.ifEmpty { "/" }
        return URL("https", formattedHost, originalUrl.port, pathAndQuery)
    }

    fun openPinnedConnection(
        originalUrl: URL,
        pinnedAddress: InetAddress,
        source: DeclarativeHttpSource
    ): HttpsURLConnection {
        val timeoutMs = source.timeoutSec.coerceIn(2, 12) * 1000
        val pinnedUrl = buildPinnedIpUrl(originalUrl, pinnedAddress)
        val originalHost = originalUrl.host
        val hostHeader = if (originalUrl.port > 0) "$originalHost:${originalUrl.port}" else originalHost
        val methodName = if (source.method.trim().equals("POST", ignoreCase = true)) "POST" else "GET"
        val hasContentType = source.headers.keys.any { it.trim().equals("Content-Type", ignoreCase = true) }
        return (pinnedUrl.openConnection() as HttpsURLConnection).apply {
            requestMethod = methodName
            doOutput = methodName == "POST"
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            sslSocketFactory = PinnedSniSslSocketFactory(HttpsURLConnection.getDefaultSSLSocketFactory(), originalHost)
            hostnameVerifier = HostnameVerifier { _, session ->
                HttpsURLConnection.getDefaultHostnameVerifier().verify(originalHost, session)
            }
            setRequestProperty("Host", hostHeader)
            setRequestProperty("User-Agent", "GlobalMinusOne-CustomCard/1.0")
            if (methodName == "POST" && !hasContentType) {
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            for ((k, v) in source.headers) {
                val cleanKey = k.replace("\r", "").replace("\n", "").trim()
                val cleanVal = v.replace("\r", "").replace("\n", "").trim()
                if (cleanKey.isNotEmpty() && cleanKey.lowercase(Locale.ROOT) !in blockedHeaders) {
                    setRequestProperty(cleanKey, cleanVal)
                }
            }
        }
    }

    fun readCappedUtf8(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                require(total <= MAX_HTTP_RESPONSE_BYTES) { "响应体超过 512 KB 上限" }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    private fun unwrapIpv4Bytes(bytes: ByteArray): ByteArray? {
        if (bytes.size == 4) return bytes
        val isMapped = bytes.size == 16 &&
            (0..9).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        return if (isMapped) bytes.copyOfRange(12, 16) else null
    }

    private fun isDisallowedIpv4(bytes: ByteArray): Boolean {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val isCgnat = b0 == 100 && b1 in 64..127
        // Keep 198.18.0.0/15 allowed so TUN Fake-IP proxies (Clash/Mihomo/Sing-box) can route HTTPS normally.
        return b0 == 0 ||
            b0 == 10 ||
            b0 == 127 ||
            (b0 == 169 && b1 == 254) ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 168) ||
            b0 >= 224 ||
            isCgnat
    }
}
