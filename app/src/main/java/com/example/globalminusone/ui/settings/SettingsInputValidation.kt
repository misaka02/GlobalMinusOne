package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.backup.CloudBackupArchiveHelper
import com.example.globalminusone.data.operations.ConfigProfileOperations
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import java.net.URI
import java.util.Locale

private val GITHUB_REPO_NAME_REGEX = Regex("^[A-Za-z0-9._-]{1,100}$")
private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
private val WHITESPACE_REGEX = Regex("\\s")
private val ENCODED_UNSAFE_PATH_TOKEN_REGEX = Regex("%(?:2[eEfF]|5[cC]|00)")
internal const val MAX_CONFIG_PROFILE_NAME_LENGTH = ConfigProfileOperations.MAX_PROFILE_NAME_LENGTH

private fun containsControlOrWhitespace(raw: String): Boolean =
    raw.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }

private fun decodePercentTokensIteratively(raw: String, maxPasses: Int = 2): String {
    var current = raw
    repeat(maxPasses) {
        val next = decodePercentOnce(current)
        if (next == current) return current
        current = next
    }
    return current
}

private fun decodePercentOnce(raw: String): String {
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        if (raw[i] == '%' && i + 2 < raw.length) {
            val hi = raw[i + 1].digitToIntOrNull(16)
            val lo = raw[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                sb.append(((hi shl 4) or lo).toChar())
                i += 3
                continue
            }
        }
        sb.append(raw[i])
        i++
    }
    return sb.toString()
}

private fun hasEncodedOrRawPathTraversal(rawPath: String): Boolean {
    if (rawPath.isEmpty()) return false
    if (ENCODED_UNSAFE_PATH_TOKEN_REGEX.containsMatchIn(rawPath)) return true
    val decoded = decodePercentTokensIteratively(rawPath)
    if (decoded.any { it.code < 0x20 || it.code == 0x7F }) return true
    if (decoded.contains('\\')) return true
    if (decoded.count { it == '/' } != rawPath.count { it == '/' }) return true
    val rawSegments = rawPath.split('/', '\\')
    val decodedSegments = decoded.split('/', '\\')
    return rawSegments.any { it == "." || it == ".." } || decodedSegments.any { it == "." || it == ".." }
}

internal fun normalizeCloudRelativePath(raw: String): String = raw.trim().replace('\\', '/')

internal fun matchesSpotlightPrefix(a: String, b: String): Boolean =
    a.trim().equals(b.trim(), ignoreCase = true)

internal data class GoogleDriveValidationResult(
    val passphraseError: String? = null,
    val clientIdError: String? = null
) {
    val canSave: Boolean get() = passphraseError == null && clientIdError == null
    fun firstError(): String? = passphraseError ?: clientIdError
}

internal fun validateGoogleDriveConfigInput(
    clientId: String,
    builtInClientId: String,
    passphrase: String,
    requirePassphrase: Boolean = true
): GoogleDriveValidationResult {
    val cleanClientId = clientId.trim()
    val effectiveId = cleanClientId.ifBlank { builtInClientId.trim() }
    val clientErr = when {
        cleanClientId.isNotEmpty() && containsControlOrWhitespace(cleanClientId) ->
            "Client ID 不能包含空格、换行或控制字符"
        effectiveId.isBlank() ->
            "请填写 Google OAuth Client ID"
        else -> null
    }
    val passErr = when {
        requirePassphrase && passphrase.length < CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH ->
            "端到端加密口令至少需要 ${CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH} 位字符"
        !requirePassphrase && passphrase.isNotEmpty() && passphrase.length < CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH ->
            "端到端加密口令至少需要 ${CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH} 位字符（或先留空授权后再设）"
        else -> null
    }
    return GoogleDriveValidationResult(passphraseError = passErr, clientIdError = clientErr)
}

internal data class GitHubValidationResult(
    val passphraseError: String? = null,
    val repoNameError: String? = null,
    val snapshotPathError: String? = null,
    val normalizedSnapshotPath: String = ""
) {
    val canSave: Boolean get() = passphraseError == null && repoNameError == null && snapshotPathError == null
    fun firstError(): String? = passphraseError ?: repoNameError ?: snapshotPathError
}

internal fun validateGitHubConfigInput(
    repoName: String,
    snapshotPath: String,
    passphrase: String
): GitHubValidationResult {
    val cleanRepo = repoName.trim()
    val rawTrimmedPath = snapshotPath.trim()
    val cleanPath = normalizeCloudRelativePath(snapshotPath)
    val passErr = if (passphrase.length < CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH) {
        "端到端加密口令至少需要 ${CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH} 位字符"
    } else {
        null
    }
    val repoErr = when {
        cleanRepo.isEmpty() -> "仓库名不能为空"
        cleanRepo == "." || cleanRepo == ".." || !GITHUB_REPO_NAME_REGEX.matches(cleanRepo) ->
            "仓库名仅支持字母、数字、点、下划线和连字符（1~100 字符）"
        else -> null
    }
    val pathErr = validateRelativeCloudPath(
        rawInput = snapshotPath,
        trimmedInput = rawTrimmedPath,
        normalizedPath = cleanPath,
        allowEmpty = false,
        emptyMessage = "快照路径不能为空",
        relativeHintMessage = "快照路径需填写相对文件路径（如 snapshots/gmo-snapshot-v1.gmo.enc）",
        label = "快照路径"
    )
    return GitHubValidationResult(
        passphraseError = passErr,
        repoNameError = repoErr,
        snapshotPathError = pathErr,
        normalizedSnapshotPath = cleanPath
    )
}

internal data class WebDavValidationResult(
    val serverUrlError: String? = null,
    val remotePathError: String? = null,
    val passphraseError: String? = null,
    val normalizedRemotePath: String = ""
) {
    val canTest: Boolean get() = serverUrlError == null && remotePathError == null
    val canSave: Boolean get() = serverUrlError == null && remotePathError == null && passphraseError == null
    fun firstError(): String? = serverUrlError ?: remotePathError ?: passphraseError
}

internal fun validateWebDavConfigInput(
    serverUrl: String,
    remotePath: String,
    passphrase: String
): WebDavValidationResult {
    val urlErr = validateWebDavServerUrl(serverUrl)
    val rawTrimmedPath = remotePath.trim()
    val cleanPath = normalizeCloudRelativePath(remotePath)
    val pathErr = validateRelativeCloudPath(
        rawInput = remotePath,
        trimmedInput = rawTrimmedPath,
        normalizedPath = cleanPath,
        allowEmpty = true,
        emptyMessage = "",
        relativeHintMessage = "远端路径需填写相对文件路径（如 GlobalMinusOne/snapshot-v1.gmo.enc）",
        label = "远端路径"
    )
    val passErr = if (passphrase.length < CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH) {
        "端到端加密口令至少需要 ${CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH} 位字符"
    } else {
        null
    }
    return WebDavValidationResult(
        serverUrlError = urlErr,
        remotePathError = pathErr,
        passphraseError = passErr,
        normalizedRemotePath = cleanPath
    )
}

private fun validateRelativeCloudPath(
    rawInput: String,
    trimmedInput: String,
    normalizedPath: String,
    allowEmpty: Boolean,
    emptyMessage: String,
    relativeHintMessage: String,
    label: String
): String? {
    if (rawInput.any { it.code < 0x20 || it.code == 0x7F }) {
        return "$label 不能包含换行或控制字符"
    }
    if (trimmedInput.isEmpty()) {
        return if (allowEmpty) null else emptyMessage
    }
    if (containsControlOrWhitespace(trimmedInput)) {
        return "$label 不能包含空格、换行或控制字符"
    }
    if (normalizedPath.startsWith("/") || normalizedPath.endsWith("/")) {
        return relativeHintMessage
    }
    val segments = normalizedPath.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
        return "$label 不能包含空段或相对跳转（./ 或 ../）"
    }
    if (hasEncodedOrRawPathTraversal(normalizedPath)) {
        return "$label 不能包含编码路径跳转或非法分隔符"
    }
    return null
}

private fun validateWebDavServerUrl(rawInput: String): String? {
    if (rawInput.any { it.code < 0x20 || it.code == 0x7F }) return "服务器地址不能包含换行或控制字符"
    val raw = rawInput.trim()
    if (raw.isEmpty()) return "请输入 WebDAV 服务器地址"
    if (containsControlOrWhitespace(raw)) return "服务器地址不能包含空格或控制字符"
    val parsed = runCatching { URI(raw) }.getOrNull() ?: return "服务器地址格式无效"
    val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return "服务器地址需以 https:// 开头"
    if (parsed.rawUserInfo != null) return "服务器地址不能包含账号密码信息，请在下方账号栏填写"
    if (parsed.rawQuery != null || parsed.rawFragment != null) return "服务器地址不能包含查询参数或锚点片段"
    val host = parsed.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return "服务器地址缺少有效域名或主机"
    if (hasEncodedOrRawPathTraversal(parsed.rawPath.orEmpty())) {
        return "服务器地址路径不能包含相对跳转（..）或编码斜杠"
    }
    if (scheme == "https") return null
    if (scheme == "http" && isLocalOrLanHost(host)) return null
    return "公网地址必须使用 https://（仅局域网或本机允许 http://）"
}

private fun isLocalOrLanHost(host: String): Boolean =
    EndpointUrlPolicy.isLoopbackOrPrivateLiteral(host) || EndpointUrlPolicy.isMdnsLocalHostname(host)

internal fun validateHttpEndpointUrl(
    raw: String,
    allowEmpty: Boolean,
    httpsOnly: Boolean = false
): String? {
    if (raw.any { it.code < 0x20 || it.code == 0x7F }) return "接口地址不能包含换行或控制字符"
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return if (allowEmpty) null else "接口地址不能为空"
    if (WHITESPACE_REGEX.containsMatchIn(trimmed)) return "接口地址不能包含空格"
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "接口地址格式无效"
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return "地址需以 http:// 或 https:// 开头"
    if (httpsOnly && scheme != "https") return "下载地址必须使用 https://"
    if (scheme != "http" && scheme != "https") return "仅支持 http:// 或 https:// 协议"
    if (uri.rawUserInfo != null) return "地址不能内嵌账号或密码信息"
    if (uri.host.isNullOrBlank()) return "地址缺少有效主机名"
    if (hasEncodedOrRawPathTraversal(uri.rawPath.orEmpty())) {
        return "地址路径不能包含相对跳转（..）或编码斜杠"
    }
    return null
}

internal fun validateOptionalSha256(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return if (SHA256_HEX_REGEX.matches(trimmed)) null else "SHA-256 需为 64 位十六进制字符（留空可跳过）"
}

internal data class SpotlightPrefixValidationResult(
    val normalizedPrefix: String = "",
    val prefixError: String? = null,
    val labelError: String? = null,
    val templateError: String? = null
) {
    val isValid: Boolean get() = prefixError == null && labelError == null && templateError == null
}

internal fun validateSpotlightPrefixInput(
    prefixInput: String,
    labelInput: String,
    templateInput: String,
    existing: List<CustomSpotlightPrefix>,
    editingOriginalPrefix: String? = null
): SpotlightPrefixValidationResult {
    val rawPrefix = prefixInput.trim()
    val normalizedPrefix = if (rawPrefix.isEmpty()) "" else "$rawPrefix "
    val prefixErr = when {
        rawPrefix.isEmpty() -> "前缀不能为空"
        containsControlOrWhitespace(rawPrefix) -> "前缀不能包含中间空格或控制字符"
        existing.any {
            matchesSpotlightPrefix(it.prefix, rawPrefix) &&
                (editingOriginalPrefix == null || !matchesSpotlightPrefix(it.prefix, editingOriginalPrefix))
        } -> "已存在同名搜索前缀「$rawPrefix」"
        else -> null
    }
    val labelErr = if (labelInput.trim().isEmpty()) "显示名称不能为空" else null
    val trimmedTemplate = templateInput.trim()
    val urlErr = validateHttpEndpointUrl(trimmedTemplate.replace("{q}", "test"), allowEmpty = false)
    val templateErr = when {
        trimmedTemplate.isEmpty() -> "模板 URL 不能为空"
        urlErr != null -> urlErr
        !trimmedTemplate.contains("{q}") -> "模板 URL 必须包含 {q} 关键词占位符"
        else -> null
    }
    return SpotlightPrefixValidationResult(
        normalizedPrefix = normalizedPrefix,
        prefixError = prefixErr,
        labelError = labelErr,
        templateError = templateErr
    )
}

internal fun validateConfigProfileName(
    rawName: String,
    existingProfiles: List<ConfigProfile>,
    excludingProfileId: String? = null
): String? = ConfigProfileOperations.validateProfileName(rawName, existingProfiles, excludingProfileId)
