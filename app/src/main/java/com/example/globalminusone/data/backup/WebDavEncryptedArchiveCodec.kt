package com.example.globalminusone.data.backup

import com.example.globalminusone.data.policy.EndpointUrlPolicy
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val INVALID_WEBDAV_URL_MSG = "请输入有效的 WebDAV http/https 服务器地址"
private const val PUBLIC_WEBDAV_HTTPS_MSG = "为保护 WebDAV 凭据安全，公网服务仅支持 https://（仅本机/已解析局域网允许 http://）"

/**
 * Pure-Kotlin end-to-end encryption envelope ("GMOE" v1: PBKDF2-HMAC-SHA256 + AES-256-GCM)
 * and WebDAV endpoint validator (remote HTTPS enforced; local LAN/loopback HTTP allowed).
 */
internal object WebDavEncryptedArchiveCodec {
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'M'.code.toByte(), 'O'.code.toByte(), 'E'.code.toByte())
    private const val FORMAT_VERSION: Byte = 1
    private const val DEFAULT_ITERATIONS = 120_000
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 1_000_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + IV_BYTES
    private const val AES_KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val MIN_PASSPHRASE_LENGTH = 6
    private const val DEFAULT_REMOTE_PATH = "GlobalMinusOne/snapshot-v1.gmo.enc"

    fun isEncryptedSnapshot(bytes: ByteArray): Boolean =
        bytes.size > HEADER_BYTES && bytes.sliceArray(0 until 4).contentEquals(MAGIC)

    fun encryptSnapshot(
        plainZipBytes: ByteArray,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom()
    ): ByteArray {
        require(plainZipBytes.isNotEmpty()) { "备份内容为空，无法加密" }
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) { "加密口令至少需要 $MIN_PASSPHRASE_LENGTH 个字符" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "加密迭代次数超出安全范围" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val header = ByteBuffer.allocate(HEADER_BYTES).apply {
            put(MAGIC)
            put(FORMAT_VERSION)
            putInt(iterations)
            put(salt)
            put(iv)
        }.array()
        val key = deriveAesKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            updateAAD(header)
        }
        val cipherText = cipher.doFinal(plainZipBytes)
        return ByteArray(header.size + cipherText.size).apply {
            System.arraycopy(header, 0, this, 0, header.size)
            System.arraycopy(cipherText, 0, this, header.size, cipherText.size)
        }
    }

    fun decryptSnapshot(encryptedBytes: ByteArray, passphrase: String): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) { "请输入完整的解密口令" }
        require(isEncryptedSnapshot(encryptedBytes)) { "远端文件不是有效的 WebDAV 加密备份格式" }
        val buf = ByteBuffer.wrap(encryptedBytes)
        val magic = ByteArray(4).also { buf.get(it) }
        val version = buf.get()
        val iterations = buf.int
        require(magic.contentEquals(MAGIC) && version == FORMAT_VERSION) { "不支持的加密备份版本" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "备份头部的密钥参数异常" }
        val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
        val iv = ByteArray(IV_BYTES).also { buf.get(it) }
        val header = encryptedBytes.copyOfRange(0, HEADER_BYTES)
        val cipherBytes = encryptedBytes.copyOfRange(HEADER_BYTES, encryptedBytes.size)
        val key = deriveAesKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                updateAAD(header)
            }
            cipher.doFinal(cipherBytes)
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("解密失败：口令错误或远端备份已被损坏", e)
        }
    }

    fun resolveWebDavRemoteFileUrl(
        baseUrl: String,
        remotePath: String,
        verifyDnsOnConnect: Boolean = false,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<URL> {
        val baseResult = validateWebDavBaseUrl(baseUrl, verifyDnsOnConnect, resolver)
        val base = baseResult.getOrNull() ?: return Result.failure(
            baseResult.exceptionOrNull() ?: IllegalArgumentException("WebDAV 地址无效")
        )
        val rawPath = remotePath.trim().ifBlank { DEFAULT_REMOTE_PATH }.replace('\\', '/')
        val segments = rawPath.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty() || segments.any { it == ".." }) {
            return Result.failure(IllegalArgumentException("远端路径不合法：不能包含空路径或上级目录跳转(..)"))
        }
        val basePath = base.path.trimEnd('/')
        val encodedSegments = segments.joinToString("/") { encodePathSegment(it) }
        val combinedPath = if (basePath.isEmpty()) "/$encodedSegments" else "$basePath/$encodedSegments"
        val portSuffix = if (base.port > 0) ":${base.port}" else ""
        val hostPart = if (':' in base.host && !base.host.startsWith("[")) "[${base.host}]" else base.host
        return Result.success(URL("${base.protocol}://$hostPart$portSuffix$combinedPath"))
    }

    fun validateWebDavBaseUrl(
        baseUrl: String,
        verifyDnsOnConnect: Boolean = false,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<URL> = if (verifyDnsOnConnect) {
        EndpointUrlPolicy.validateForConnect(
            rawUrl = baseUrl,
            invalidUrlMessage = INVALID_WEBDAV_URL_MSG,
            publicHttpsMessage = PUBLIC_WEBDAV_HTTPS_MSG,
            trimTrailingSlash = true,
            rejectUserInfoAndQuery = true,
            resolver = resolver
        )
    } else {
        EndpointUrlPolicy.validateSyntactic(
            rawUrl = baseUrl,
            invalidUrlMessage = INVALID_WEBDAV_URL_MSG,
            publicHttpsMessage = PUBLIC_WEBDAV_HTTPS_MSG,
            trimTrailingSlash = true,
            rejectUserInfoAndQuery = true
        )
    }

    fun verifySameOriginRedirect(
        origin: URL,
        next: URL,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<URL> {
        val portA = origin.port.takeIf { it > 0 } ?: origin.defaultPort
        val portB = next.port.takeIf { it > 0 } ?: next.defaultPort
        val hostA = origin.host.orEmpty().trim().trimStart('[').trimEnd(']')
        val hostB = next.host.orEmpty().trim().trimStart('[').trimEnd(']')
        if (!origin.protocol.equals(next.protocol, ignoreCase = true) ||
            !hostA.equals(hostB, ignoreCase = true) ||
            portA != portB
        ) {
            return Result.failure(IllegalStateException("已拦截 WebDAV 跨源重定向（不允许向第三方发送凭据）"))
        }
        if (!next.userInfo.isNullOrBlank()) {
            return Result.failure(IllegalStateException("已拦截含凭据的 WebDAV 重定向地址"))
        }
        return EndpointUrlPolicy.verifyForConnect(next, PUBLIC_WEBDAV_HTTPS_MSG, resolver)
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, AES_KEY_BITS)
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun encodePathSegment(segment: String): String =
        URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
}
