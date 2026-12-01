package com.example.globalminusone.data.backup

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

private const val MAX_PROXY_HEADER_LINE_BYTES = 8192
private const val MAX_PROXY_HEADER_LINES = 64

/**
 * Minimal zero-dependency HTTP/1.1 `MKCOL` sender for WebDAV parent collection creation.
 * Required because Android's `HttpURLConnection` (`com.android.okhttp`) rejects `"MKCOL"` with `ProtocolException`.
 */
internal object WebDavMkcolSocketClient {

    fun mkcol(
        dirUrl: URL,
        basicAuthHeader: String?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        proxySelector: ProxySelector? = ProxySelector.getDefault()
    ): Int {
        val scheme = dirUrl.protocol.lowercase()
        val host = dirUrl.host.trimStart('[').trimEnd(']')
        val port = dirUrl.port.takeIf { it > 0 } ?: if (scheme == "https") 443 else 80
        val rawPath = (dirUrl.toURI().rawPath ?: dirUrl.path).ifBlank { "/" }
        val hostHeader = formatHostHeader(dirUrl.host, dirUrl.port, scheme)
        val httpProxy = selectHttpProxy(dirUrl, proxySelector)

        val socket = openConnectedSocket(scheme, host, port, connectTimeoutMs, readTimeoutMs, httpProxy)
        val useAbsoluteProxyUri = httpProxy != null && scheme == "http"
        val requestTarget = if (useAbsoluteProxyUri) buildAbsoluteHttpUri(dirUrl, rawPath) else rawPath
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
            val statusLine = readAsciiLine(sock.getInputStream(), MAX_PROXY_HEADER_LINE_BYTES)
                ?: throw IOException("WebDAV MKCOL 无响应状态行")
            parseHttpStatusCode(statusLine)
        }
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

    private fun selectHttpProxy(dirUrl: URL, proxySelector: ProxySelector?): InetSocketAddress? {
        val proxies = runCatching { proxySelector?.select(dirUrl.toURI()) }.getOrNull() ?: return null
        return proxies
            .asSequence()
            .filter { it.type() == Proxy.Type.HTTP }
            .mapNotNull { it.address() as? InetSocketAddress }
            .firstOrNull { it.hostString.isNotBlank() && it.port > 0 }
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
        httpProxy: InetSocketAddress?
    ): Socket {
        val raw = Socket()
        return try {
            if (httpProxy != null) {
                raw.connect(InetSocketAddress(httpProxy.hostString, httpProxy.port), connectTimeoutMs)
                raw.soTimeout = readTimeoutMs
                if (scheme == "https") {
                    val bracketHost = if (':' in host) "[$host]" else host
                    establishProxyConnectTunnel(raw, "$bracketHost:$port")
                    upgradeToVerifiedTlsSocket(raw, host, port, readTimeoutMs)
                } else {
                    raw
                }
            } else {
                raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
                raw.soTimeout = readTimeoutMs
                if (scheme == "https") upgradeToVerifiedTlsSocket(raw, host, port, readTimeoutMs) else raw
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
        return buf.toString(Charsets.US_ASCII.name())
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
