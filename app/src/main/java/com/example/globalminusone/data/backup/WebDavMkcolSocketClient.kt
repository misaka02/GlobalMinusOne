package com.example.globalminusone.data.backup

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Minimal zero-dependency HTTP/1.1 `MKCOL` sender for WebDAV parent collection creation.
 * Required because Android's `HttpURLConnection` (`com.android.okhttp`) rejects `"MKCOL"` with `ProtocolException`.
 */
internal object WebDavMkcolSocketClient {

    fun mkcol(dirUrl: URL, basicAuthHeader: String?, connectTimeoutMs: Int, readTimeoutMs: Int): Int {
        val scheme = dirUrl.protocol.lowercase()
        val host = dirUrl.host.trimStart('[').trimEnd(']')
        val port = dirUrl.port.takeIf { it > 0 } ?: if (scheme == "https") 443 else 80
        val rawPath = (dirUrl.toURI().rawPath ?: dirUrl.path).ifBlank { "/" }
        val hostHeader = formatHostHeader(dirUrl.host, dirUrl.port, scheme)

        val socket = openConnectedSocket(scheme, host, port, connectTimeoutMs, readTimeoutMs)
        return socket.use { sock ->
            val request = buildString {
                append("MKCOL ").append(rawPath).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                if (!basicAuthHeader.isNullOrBlank()) {
                    append("Authorization: ").append(basicAuthHeader).append("\r\n")
                }
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n\r\n")
            }
            sock.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            val statusLine = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII)).readLine()
                ?: throw IOException("WebDAV MKCOL 无响应状态行")
            parseHttpStatusCode(statusLine)
        }
    }

    private fun openConnectedSocket(
        scheme: String,
        host: String,
        port: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Socket {
        val raw = Socket()
        return try {
            raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
            raw.soTimeout = readTimeoutMs
            if (scheme == "https") upgradeToVerifiedTlsSocket(raw, host, port, readTimeoutMs) else raw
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
