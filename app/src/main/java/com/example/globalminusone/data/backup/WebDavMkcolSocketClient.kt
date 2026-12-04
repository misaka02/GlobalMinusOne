package com.example.globalminusone.data.backup

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

private const val MAX_PROXY_HEADER_LINE_BYTES = 8192
private const val MAX_PROXY_HEADER_LINES = 64
private const val MAX_MKCOL_REDIRECTS = 3
private val MKCOL_REDIRECT_STATUSES = setOf(301, 302, 307, 308)

/**
 * Minimal zero-dependency HTTP/1.1 `MKCOL` sender for WebDAV parent collection creation.
 * Required because Android's `HttpURLConnection` (`com.android.okhttp`) rejects `"MKCOL"` with `ProtocolException`.
 */
internal object WebDavMkcolSocketClient {

    internal sealed interface SelectedProxy {
        data object Direct : SelectedProxy
        data class Http(val address: InetSocketAddress) : SelectedProxy
        data class Socks(val proxy: Proxy) : SelectedProxy
    }

    private data class MkcolResponse(val code: Int, val location: String?)

    fun mkcol(
        dirUrl: URL,
        basicAuthHeader: String?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        proxySelector: ProxySelector? = ProxySelector.getDefault()
    ): Int {
        var currentUrl = dirUrl
        repeat(MAX_MKCOL_REDIRECTS + 1) { hop ->
            val response = executeSingleMkcol(currentUrl, basicAuthHeader, connectTimeoutMs, readTimeoutMs, proxySelector)
            val location = response.location
            if (response.code !in MKCOL_REDIRECT_STATUSES || location.isNullOrBlank()) {
                return response.code
            }
            if (hop == MAX_MKCOL_REDIRECTS) {
                throw IOException("WebDAV MKCOL 重定向次数过多")
            }
            currentUrl = resolveSameOriginMkcolRedirect(currentUrl, location)
        }
        throw IOException("WebDAV MKCOL 重定向次数过多")
    }

    private fun executeSingleMkcol(
        dirUrl: URL,
        basicAuthHeader: String?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        proxySelector: ProxySelector?
    ): MkcolResponse {
        val scheme = dirUrl.protocol.lowercase()
        val host = dirUrl.host.trimStart('[').trimEnd(']')
        val port = dirUrl.port.takeIf { it > 0 } ?: if (scheme == "https") 443 else 80
        val hostHeader = formatHostHeader(dirUrl.host, dirUrl.port, scheme)
        val selectedProxy = selectProxy(dirUrl, proxySelector)

        val socket = openConnectedSocket(scheme, host, port, connectTimeoutMs, readTimeoutMs, selectedProxy)
        val useAbsoluteProxyUri = selectedProxy is SelectedProxy.Http && scheme == "http"
        val requestTarget = buildAsciiRequestTarget(dirUrl, useAbsoluteProxyUri)
        return socket.use { sock ->
            val request = buildString {
                append("MKCOL ").append(requestTarget).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                if (!basicAuthHeader.isNullOrBlank()) {
                    append("Authorization: ").append(basicAuthHeader).append("\r\n")
                }
                append("Content-Length: 0\r\n")
                if (useAbsoluteProxyUri) append("Proxy-Connection: close\r\n")
                append("Connection: close\r\n\r\n")
            }
            sock.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            readMkcolResponse(sock.getInputStream())
        }
    }

    private fun readMkcolResponse(input: InputStream): MkcolResponse {
        val statusLine = readAsciiLine(input, MAX_PROXY_HEADER_LINE_BYTES)
            ?: throw IOException("WebDAV MKCOL 无响应状态行")
        val code = parseHttpStatusCode(statusLine)
        if (code !in MKCOL_REDIRECT_STATUSES) return MkcolResponse(code, null)
        var location: String? = null
        var headerCount = 0
        var line = readAsciiLine(input, MAX_PROXY_HEADER_LINE_BYTES)
        while (headerCount < MAX_PROXY_HEADER_LINES && !line.isNullOrEmpty()) {
            if (location == null) {
                val colon = line.indexOf(':')
                if (colon > 0 && line.substring(0, colon).trim().equals("Location", ignoreCase = true)) {
                    location = line.substring(colon + 1).trim().takeIf { it.isNotEmpty() }
                }
            }
            headerCount++
            line = readAsciiLine(input, MAX_PROXY_HEADER_LINE_BYTES)
        }
        return MkcolResponse(code, location)
    }

    internal fun buildAsciiRequestTarget(dirUrl: URL, useAbsoluteProxyUri: Boolean): String {
        val asciiUri = toEncodedAsciiUri(dirUrl)
        val pathPart = (asciiUri.rawPath ?: "/").ifBlank { "/" }
        val rawPath = asciiUri.rawQuery?.let { "$pathPart?$it" } ?: pathPart
        return if (useAbsoluteProxyUri) buildAbsoluteHttpUri(dirUrl, rawPath) else rawPath
    }

    private fun toEncodedAsciiUri(url: URL): URI {
        val uri = runCatching { url.toURI() }.getOrElse {
            URI(url.protocol, url.userInfo, url.host, url.port, url.path, url.query, null)
        }
        return URI(uri.toASCIIString())
    }

    private fun resolveSameOriginMkcolRedirect(origin: URL, rawLocation: String): URL {
        val next = runCatching {
            val base = toEncodedAsciiUri(origin)
            val resolved = runCatching { base.resolve(rawLocation.trim()) }.getOrElse {
                toEncodedAsciiUri(URL(origin, rawLocation.trim()))
            }
            toEncodedAsciiUri(resolved.toURL()).toURL()
        }.getOrElse {
            throw IOException("WebDAV MKCOL 重定向地址无效: $rawLocation", it)
        }
        return WebDavEncryptedArchiveCodec.verifySameOriginRedirect(origin, next).getOrThrow()
    }

    internal fun establishProxyConnectTunnel(raw: Socket, authorityHostPort: String) {
        val connectReq = "CONNECT $authorityHostPort HTTP/1.1\r\n" +
            "Host: $authorityHostPort\r\n" +
            "Proxy-Connection: keep-alive\r\n\r\n"
        raw.getOutputStream().apply {
            write(connectReq.toByteArray(Charsets.US_ASCII))
            flush()
        }
        val input = raw.getInputStream()
        val statusLine = readAsciiLine(input, MAX_PROXY_HEADER_LINE_BYTES)
            ?: throw IOException("WebDAV 代理 CONNECT 隧道无响应")
        val code = parseHttpStatusCode(statusLine)
        if (code !in 200..299) {
            throw IOException("WebDAV 代理 CONNECT 隧道建立失败（HTTP $code）")
        }
        drainProxyConnectHeaders(input)
    }

    private fun drainProxyConnectHeaders(input: InputStream) {
        var headerCount = 0
        while (headerCount < MAX_PROXY_HEADER_LINES) {
            val line = readAsciiLine(input, MAX_PROXY_HEADER_LINE_BYTES)
                ?: throw IOException("WebDAV 代理 CONNECT 响应头意外中断")
            if (line.isEmpty()) return
            headerCount++
        }
        throw IOException("WebDAV 代理 CONNECT 响应头过多")
    }

    internal fun selectProxy(dirUrl: URL, proxySelector: ProxySelector?): SelectedProxy {
        val proxies = runCatching { proxySelector?.select(dirUrl.toURI()) }.getOrNull() ?: return SelectedProxy.Direct
        for (proxy in proxies) {
            when (proxy.type()) {
                Proxy.Type.DIRECT -> return SelectedProxy.Direct
                Proxy.Type.HTTP -> {
                    val addr = (proxy.address() as? InetSocketAddress)?.takeIf { it.hostString.isNotBlank() && it.port > 0 }
                    if (addr != null) return SelectedProxy.Http(addr)
                }
                Proxy.Type.SOCKS -> {
                    val addr = (proxy.address() as? InetSocketAddress)?.takeIf { it.hostString.isNotBlank() && it.port > 0 }
                    if (addr != null) return SelectedProxy.Socks(proxy)
                }
            }
        }
        return SelectedProxy.Direct
    }

    private fun buildAbsoluteHttpUri(dirUrl: URL, rawPath: String): String {
        val portSuffix = if (dirUrl.port > 0 && dirUrl.port != 80) ":${dirUrl.port}" else ""
        val hostPart = if (':' in dirUrl.host && !dirUrl.host.startsWith("[")) "[${dirUrl.host}]" else dirUrl.host
        return "http://$hostPart$portSuffix$rawPath"
    }

    private fun openConnectedSocket(
        scheme: String,
        host: String,
        port: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        selectedProxy: SelectedProxy
    ): Socket {
        val raw = if (selectedProxy is SelectedProxy.Socks) Socket(selectedProxy.proxy) else Socket()
        return try {
            when (selectedProxy) {
                is SelectedProxy.Http -> {
                    raw.connect(InetSocketAddress(selectedProxy.address.hostString, selectedProxy.address.port), connectTimeoutMs)
                    raw.soTimeout = readTimeoutMs
                    if (scheme == "https") {
                        val bracketHost = if (':' in host) "[$host]" else host
                        establishProxyConnectTunnel(raw, "$bracketHost:$port")
                        upgradeToVerifiedTlsSocket(raw, host, port, readTimeoutMs)
                    } else {
                        raw
                    }
                }
                SelectedProxy.Direct -> {
                    raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
                    raw.soTimeout = readTimeoutMs
                    if (scheme == "https") upgradeToVerifiedTlsSocket(raw, host, port, readTimeoutMs) else raw
                }
                is SelectedProxy.Socks -> {
                    raw.connect(InetSocketAddress.createUnresolved(host, port), connectTimeoutMs)
                    raw.soTimeout = readTimeoutMs
                    if (scheme == "https") upgradeToVerifiedTlsSocket(raw, host, port, readTimeoutMs) else raw
                }
            }
        } catch (e: IOException) {
            runCatching { raw.close() }
            throw e
        }
    }

    private fun upgradeToVerifiedTlsSocket(raw: Socket, host: String, port: Int, readTimeoutMs: Int): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val sslSock = factory.createSocket(raw, host, port, true) as SSLSocket
        return try {
            sslSock.soTimeout = readTimeoutMs
            sslSock.sslParameters = sslSock.sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
            }
            sslSock.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, sslSock.session)) {
                throw SSLPeerUnverifiedException("WebDAV HTTPS 主机名校验失败: $host")
            }
            sslSock
        } catch (e: IOException) {
            runCatching { sslSock.close() }
            throw e
        }
    }

    private fun readAsciiLine(input: InputStream, maxLen: Int): String? {
        val buf = ByteArrayOutputStream(128)
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (buf.size() >= maxLen) throw IOException("HTTP 响应行过长")
                buf.write(b)
            }
            b = input.read()
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    private fun formatHostHeader(rawHost: String, explicitPort: Int, scheme: String): String {
        val bracketed = if (':' in rawHost && !rawHost.startsWith("[")) "[$rawHost]" else rawHost
        val defaultPort = if (scheme == "https") 443 else 80
        return if (explicitPort > 0 && explicitPort != defaultPort) "$bracketed:$explicitPort" else bracketed
    }

    private fun parseHttpStatusCode(statusLine: String): Int {
        val parts = statusLine.trim().split(' ')
        if (parts.size < 2 || !parts[0].startsWith("HTTP/")) {
            throw IOException("非法 HTTP 状态行: $statusLine")
        }
        return parts[1].toIntOrNull() ?: throw IOException("无法解析 HTTP 状态码: $statusLine")
    }
}
