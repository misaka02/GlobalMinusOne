package com.example.globalminusone.data.policy

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.MalformedURLException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale

private const val HTTPS_SCHEME = "https"
private const val HTTP_SCHEME = "http"

/**
 * Shared endpoint URL guardrail for API / OCR / WebDAV clients:
 * - Public hosts must use HTTPS.
 * - Cleartext HTTP is allowed only for loopback, RFC-1918/link-local IPv4, and loopback/ULA/link-local IPv6.
 * - `.local` mDNS hostnames are NEVER trusted syntactically alone and require verified local/private DNS resolution.
 */
internal object EndpointUrlPolicy {

    fun validateSyntactic(
        rawUrl: String,
        invalidUrlMessage: String,
        publicHttpsMessage: String,
        trimTrailingSlash: Boolean = false
    ): Result<URL> {
        val candidate = rawUrl.trim().let { if (trimTrailingSlash) it.trimEnd('/') else it }
        val parsed = parseHttpOrHttpsUrl(candidate, invalidUrlMessage).getOrElse {
            return Result.failure(it)
        }
        val scheme = parsed.protocol.orEmpty().lowercase(Locale.ROOT)
        val host = parsed.host.orEmpty().trim()
        if (scheme == HTTP_SCHEME && !isLoopbackOrPrivateLiteral(host)) {
            return Result.failure(IllegalArgumentException(publicHttpsMessage))
        }
        return Result.success(parsed)
    }

    fun validateForConnect(
        rawUrl: String,
        invalidUrlMessage: String,
        publicHttpsMessage: String,
        trimTrailingSlash: Boolean = false,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<URL> {
        val candidate = rawUrl.trim().let { if (trimTrailingSlash) it.trimEnd('/') else it }
        val parsed = parseHttpOrHttpsUrl(candidate, invalidUrlMessage).getOrElse {
            return Result.failure(it)
        }
        return verifyForConnect(parsed, publicHttpsMessage, resolver)
    }

    fun verifyForConnect(
        parsed: URL,
        publicHttpsMessage: String,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<URL> {
        val scheme = parsed.protocol.orEmpty().lowercase(Locale.ROOT)
        if (scheme == HTTPS_SCHEME) return Result.success(parsed)
        val host = stripBracketsAndZone(parsed.host.orEmpty())
        if (!isLoopbackOrPrivateLiteral(host) && !isMdnsLocalHostname(host)) {
            return Result.failure(IllegalArgumentException(publicHttpsMessage))
        }
        val resolved = try {
            resolver(host)
        } catch (e: UnknownHostException) {
            return Result.failure(IllegalStateException("无法解析本地 HTTP 主机地址：$host", e))
        } catch (e: SecurityException) {
            return Result.failure(IllegalStateException("缺少校验本地主机地址的权限", e))
        }
        if (resolved.isEmpty() || !resolved.all(::isPrivateOrLocalInetAddress)) {
            return Result.failure(IllegalArgumentException(publicHttpsMessage))
        }
        return Result.success(parsed)
    }

    fun isLoopbackOrPrivateLiteral(rawHost: String): Boolean {
        val host = stripBracketsAndZone(rawHost)
        if (host.isEmpty()) return false
        if (host == "localhost") return true
        val ipv4 = parseIpv4BytesOrNull(host)
        if (ipv4 != null) return isPrivateOrLoopbackIpv4(ipv4)
        val ipv6 = parseIpv6BytesOrNull(host) ?: return false
        return isPrivateOrLoopbackIpv6(ipv6)
    }

    fun isPrivateOrLocalInetAddress(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> isPrivateOrLoopbackIpv4(address.address)
        is Inet6Address -> isPrivateOrLoopbackIpv6(address.address)
        else -> false
    }

    private fun parseHttpOrHttpsUrl(candidate: String, invalidUrlMessage: String): Result<URL> {
        val parsed = try {
            URL(candidate)
        } catch (e: MalformedURLException) {
            return Result.failure(IllegalArgumentException(invalidUrlMessage, e))
        }
        val scheme = parsed.protocol.orEmpty().lowercase(Locale.ROOT)
        val host = parsed.host.orEmpty().trim()
        if (host.isBlank() || (scheme != HTTPS_SCHEME && scheme != HTTP_SCHEME)) {
            return Result.failure(IllegalArgumentException(invalidUrlMessage))
        }
        return Result.success(parsed)
    }

    private fun isMdnsLocalHostname(host: String): Boolean =
        host.endsWith(".local") && host.length > ".local".length && !host.startsWith(".")

    private fun stripBracketsAndZone(rawHost: String): String {
        val unbracketed = rawHost.trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
        val zoneIdx = unbracketed.indexOf('%')
        return if (zoneIdx >= 0) unbracketed.substring(0, zoneIdx) else unbracketed
    }

    private fun isPrivateOrLoopbackIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return b0 == 127 || b0 == 10 ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 168) ||
            (b0 == 169 && b1 == 254)
    }

    private fun isPrivateOrLoopbackIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        val isLoopback = (0 until 15).all { bytes[it].toInt() == 0 } && (bytes[15].toInt() and 0xFF) == 1
        if (isLoopback) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val isLinkLocal = b0 == 0xFE && (b1 and 0xC0) == 0x80
        val isUniqueLocal = (b0 and 0xFE) == 0xFC
        val isIpv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF &&
            (bytes[11].toInt() and 0xFF) == 0xFF
        return isLinkLocal || isUniqueLocal || (isIpv4Mapped && isPrivateOrLoopbackIpv4(bytes.copyOfRange(12, 16)))
    }

    private fun parseIpv4BytesOrNull(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0..3) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun parseIpv6BytesOrNull(host: String): ByteArray? {
        if (!host.contains(':')) return null
        val normalized = normalizeMappedIpv6Tail(host) ?: return null
        val groups = expandIpv6Groups(normalized) ?: return null
        val out = ByteArray(16)
        for (i in groups.indices) {
            val g = groups[i]
            if (g.isEmpty() || g.length > 4) return null
            val v = g.toIntOrNull(16) ?: return null
            out[i * 2] = ((v ushr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (v and 0xFF).toByte()
        }
        return out
    }

    private fun expandIpv6Groups(normalized: String): List<String>? {
        val halves = normalized.split("::")
        if (halves.size > 2) return null
        val head = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val tail = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()
        val missing = if (halves.size == 2) 8 - (head.size + tail.size) else 0
        if ((halves.size == 1 && head.size != 8) || missing < 0) return null
        return (head + List(missing) { "0" } + tail).takeIf { it.size == 8 }
    }

    private fun normalizeMappedIpv6Tail(host: String): String? {
        if (!host.contains('.')) return host
        val lastColon = host.lastIndexOf(':')
        if (lastColon < 0) return null
        val v4 = parseIpv4BytesOrNull(host.substring(lastColon + 1)) ?: return null
        val hi = ((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF)
        val lo = ((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF)
        return host.substring(0, lastColon + 1) + "%x:%x".format(Locale.ROOT, hi, lo)
    }
}
