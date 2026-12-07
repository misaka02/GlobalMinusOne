package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import java.io.ByteArrayOutputStream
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

internal fun captureStrictSnapshotBytes(
    context: Context,
    repository: MinusOneRepository
): Pair<NativeBackupPayload, ByteArray> {
    val strict = NativeBackupStore(context, repository).captureStrictForSync()
    val baos = ByteArrayOutputStream().also { NativeBackupCodec.write(it, strict) }
    return strict.payload to baos.toByteArray()
}

@Suppress("LongParameterList")
internal fun prepareUploadPrecondition(
    targetUrl: URL,
    config: WebDavSyncConfig,
    forceOverwrite: Boolean,
    startGen: Long,
    expectedRemoteEtag: String?,
    expectedRemoteValidator: String?,
    standaloneCopyPath: String?,
    expectedResolvedUrl: String? = null
): Pair<RemoteProbe, WebDavUploadOutcome?> {
    if (isConfigGenerationStale(startGen)) {
        return RemoteProbe(false, "", "", resolvedUrl = targetUrl) to
            WebDavUploadOutcome.StaleConfig("WebDAV 配置在同步前已变更，已放弃使用旧配置上传")
    }
    if (standaloneCopyPath != null) {
        return RemoteProbe(exists = false, validator = "", etag = "", resolvedUrl = targetUrl) to null
    }
    return resolveUploadPrecondition(
        targetUrl, config, forceOverwrite, startGen, expectedRemoteEtag, expectedRemoteValidator, expectedResolvedUrl
    )
}

internal fun captureAndEncryptIfLive(
    context: Context,
    repository: MinusOneRepository,
    passphrase: String,
    preCapturedSnapshot: Pair<NativeBackupPayload, ByteArray>?,
    startGen: Long
): Pair<NativeBackupPayload, ByteArray>? {
    if (isConfigGenerationStale(startGen)) return null
    val captured = preCapturedSnapshot ?: captureStrictSnapshotBytes(context, repository)
    if (isConfigGenerationStale(startGen)) return null
    val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(captured.second, passphrase)
    return if (isConfigGenerationStale(startGen)) null else captured.first to encrypted
}

internal fun canonicalWebDavUrlKey(url: URL): String {
    val port = url.port.takeIf { it > 0 } ?: url.defaultPort
    val host = url.host.orEmpty().trim().trimStart('[').trimEnd(']').lowercase()
    val rawPath = (runCatching { url.toURI().rawPath }.getOrNull() ?: url.path).ifEmpty { "/" }
    return "${url.protocol.lowercase()}://$host:$port$rawPath"
}

@Suppress("LongParameterList", "ReturnCount", "CyclomaticComplexMethod")
private fun resolveUploadPrecondition(
    targetUrl: URL,
    config: WebDavSyncConfig,
    forceOverwrite: Boolean,
    startGen: Long,
    expectedRemoteEtag: String?,
    expectedRemoteValidator: String?,
    expectedResolvedUrl: String? = null
): Pair<RemoteProbe, WebDavUploadOutcome?> {
    if (!forceOverwrite) {
        val probe = WebDavSyncClient.probeRemoteValidator(targetUrl, config)
        return probe to detectWebDavPreUploadConflict(
            config.lastRemoteValidator, probe, config.serverUrl, config.remotePath, startGen
        )
    }
    val boundUrl = expectedResolvedUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
        runCatching { URL(raw) }.getOrNull()
    }
    if (!expectedRemoteEtag.isNullOrBlank() && isStrongWebDavEtag(expectedRemoteEtag)) {
        return resolveStrongEtagOverwrite(targetUrl, config, startGen, expectedRemoteEtag, boundUrl)
    }
    if (!expectedRemoteValidator.isNullOrBlank()) {
        return resolveValidatorOverwrite(targetUrl, config, startGen, expectedRemoteValidator, boundUrl)
    }
    return RemoteProbe(exists = false, validator = "", etag = "") to null
}

private fun resolveStrongEtagOverwrite(
    targetUrl: URL,
    config: WebDavSyncConfig,
    startGen: Long,
    expectedRemoteEtag: String,
    boundUrl: URL?
): Pair<RemoteProbe, WebDavUploadOutcome.Conflict?> {
    if (boundUrl != null) {
        val probe = WebDavSyncClient.probeRemoteValidator(targetUrl, config)
        val resolved = probe.resolvedUrl ?: targetUrl
        if (canonicalWebDavUrlKey(resolved) != canonicalWebDavUrlKey(boundUrl)) {
            return probe to WebDavUploadOutcome.Conflict(
                "远端路径已重定向至其他资源，请重新确认后再覆盖", probe.etag,
                config.serverUrl, config.remotePath, startGen, resolved.toString()
            )
        }
        if (probe.exists && probe.etag.isNotBlank() && probe.etag != expectedRemoteEtag) {
            return probe to WebDavUploadOutcome.Conflict(
                probe.validator.ifBlank { "远端快照在确认覆盖期间再次变化" },
                probe.etag, config.serverUrl, config.remotePath, startGen, resolved.toString()
            )
        }
    }
    val effective = boundUrl ?: targetUrl
    return RemoteProbe(true, expectedRemoteEtag, expectedRemoteEtag, resolvedUrl = effective) to null
}

@Suppress("ReturnCount")
private fun resolveValidatorOverwrite(
    targetUrl: URL,
    config: WebDavSyncConfig,
    startGen: Long,
    expectedRemoteValidator: String,
    boundUrl: URL?
): Pair<RemoteProbe, WebDavUploadOutcome.Conflict?> {
    val probe = WebDavSyncClient.probeRemoteValidator(targetUrl, config)
    val resolvedUrl = probe.resolvedUrl ?: targetUrl
    val resolvedStr = resolvedUrl.toString()
    if (boundUrl != null && canonicalWebDavUrlKey(resolvedUrl) != canonicalWebDavUrlKey(boundUrl)) {
        return probe to WebDavUploadOutcome.Conflict(
            "远端路径已重定向至其他资源，请重新确认后再覆盖", probe.etag,
            config.serverUrl, config.remotePath, startGen, resolvedStr
        )
    }
    if (probe.uncertain) {
        return probe to WebDavUploadOutcome.Conflict(
            "无法可靠校验远端版本状态，请重新检查或另存独立副本",
            probe.etag, config.serverUrl, config.remotePath, startGen, resolvedStr
        )
    }
    val validatorMismatch = probe.validator.isNotBlank() && probe.validator != expectedRemoteValidator
    if (probe.exists && (isStrongWebDavEtag(probe.etag) || validatorMismatch || probe.validator.isBlank())) {
        return probe to WebDavUploadOutcome.Conflict(
            probe.validator.ifBlank { "远端快照在确认覆盖期间再次变化" },
            probe.etag, config.serverUrl, config.remotePath, startGen, resolvedStr
        )
    }
    if (probe.exists && probe.lastModified.isBlank()) {
        return probe to WebDavUploadOutcome.Conflict(
            "服务端仅返回弱 ETag 且缺少 Last-Modified，无法在 PUT 阶段加锁防覆盖，请改用「另存独立副本」",
            probe.etag, config.serverUrl, config.remotePath, startGen, resolvedStr
        )
    }
    return probe to null
}

internal fun resolveIfNoneMatchFlag(standaloneCopyPath: String?, forceOverwrite: Boolean, probe: RemoteProbe): Boolean =
    standaloneCopyPath != null || (!probe.exists && (!forceOverwrite || probe.confirmedMissing))

internal fun resolveIfUnmodifiedSinceHeader(
    standaloneCopyPath: String?,
    forceOverwrite: Boolean,
    ifMatch: String?,
    ifNoneMatch: Boolean,
    probe: RemoteProbe
): String? = if (standaloneCopyPath == null && forceOverwrite && ifMatch == null && !ifNoneMatch) {
    probe.lastModified.takeIf { it.isNotBlank() }
} else null

internal fun buildCopyRedirectRejector(
    standaloneCopyPath: String?,
    primaryCanonicalKey: String?
): ((URL) -> String?)? = if (standaloneCopyPath != null && primaryCanonicalKey != null) {
    { next ->
        if (canonicalWebDavUrlKey(next) == primaryCanonicalKey) "独立副本路径重定向到了主备份位置，已中止写入以保护主备份" else null
    }
} else null
