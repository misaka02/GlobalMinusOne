package com.example.globalminusone.data.backup

import java.io.IOException
import java.net.URI
import java.net.URL
import java.util.Locale

internal class WebDavHttpException(val statusCode: Int, message: String) : IOException(message)

internal sealed interface WebDavUploadOutcome {
    data class Success(val summary: String) : WebDavUploadOutcome
    data class Conflict(
        val remoteValidator: String,
        val remoteEtag: String = "",
        val serverUrl: String = "",
        val remotePath: String = "",
        val configGeneration: Long = 0L,
        val resolvedUrl: String = ""
    ) : WebDavUploadOutcome
    data class StaleConfig(val reason: String, val primaryPutCompleted: Boolean = false) : WebDavUploadOutcome
}

internal data class WebDavDownloadPreview(
    val backup: DecodedNativeBackup,
    val remoteValidator: String,
    val isPrimarySnapshot: Boolean = true,
    val configGeneration: Long = 0L
)

internal data class RemoteProbe(
    val exists: Boolean,
    val validator: String,
    val etag: String,
    val uncertain: Boolean = false,
    val resolvedUrl: URL? = null,
    val contentLength: Long? = null,
    val lastModified: String = "",
    val confirmedMissing: Boolean = false
)

internal data class WebDavProviderPreset(
    val id: String,
    val label: String,
    val serverUrl: String,
    val remotePath: String,
    val hint: String
)

internal data class WebDavHistoryRotation(
    val kept: List<String>,
    val expired: List<String>
)

internal const val DEFAULT_WEB_DAV_REMOTE_PATH = "GlobalMinusOne/snapshot-v1.gmo.enc"
internal const val MAX_WEB_DAV_HISTORY_RETENTION = 5
internal const val MAX_WEB_DAV_TRACKED_HISTORY = MAX_WEB_DAV_HISTORY_RETENTION * 2
internal val WEB_DAV_RETENTION_OPTIONS = listOf(0, 3, 5)

internal val WEB_DAV_PROVIDER_PRESETS = listOf(
    WebDavProviderPreset(
        id = "jianguoyun",
        label = "坚果云",
        serverUrl = "https://dav.jianguoyun.com/dav",
        remotePath = DEFAULT_WEB_DAV_REMOTE_PATH,
        hint = "请在坚果云网页端「安全选项」生成第三方应用密码"
    ),
    WebDavProviderPreset(
        id = "alist",
        label = "Alist",
        serverUrl = "https://your-alist.example.com/dav",
        remotePath = DEFAULT_WEB_DAV_REMOTE_PATH,
        hint = "请替换为您的 Alist 域名，并确认账号已开启 WebDAV 读写权限"
    ),
    WebDavProviderPreset(
        id = "nextcloud",
        label = "Nextcloud",
        serverUrl = "https://your-nextcloud.example.com/remote.php/dav/files/USERNAME",
        remotePath = DEFAULT_WEB_DAV_REMOTE_PATH,
        hint = "请将 USERNAME 替换为 Nextcloud 账号并使用应用密码"
    ),
    WebDavProviderPreset(
        id = "synology",
        label = "群晖 NAS",
        serverUrl = "https://your-nas.example.com:5006",
        remotePath = DEFAULT_WEB_DAV_REMOTE_PATH,
        hint = "公网同步请开启 WebDAV Server HTTPS（默认 5006 端口）"
    )
)

internal fun sanitizeHistoryRetentionCount(count: Int): Int = count.coerceIn(0, MAX_WEB_DAV_HISTORY_RETENTION)

internal fun buildWebDavHistorySnapshotPath(remotePath: String, stamp: String): String {
    val cleanStamp = stamp.trim().replace(Regex("""[^0-9A-Za-z_-]"""), "").ifEmpty { "snapshot" }
    val normalized = remotePath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }.replace('\\', '/')
    val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
    require(segments.none { it == ".." }) { "远端路径不能包含上级目录跳转(..)" }
    val parentPrefix = if (segments.size > 1) segments.dropLast(1).joinToString("/") + "/" else ""
    return "${parentPrefix}history/snapshot-$cleanStamp.gmo.enc"
}

internal fun computeWebDavHistoryRotation(
    existingPaths: List<String>,
    newPath: String,
    keepCount: Int
): WebDavHistoryRotation {
    val cleanKeep = sanitizeHistoryRetentionCount(keepCount)
    val cleanNew = newPath.trim()
    val scopedDirPrefix = cleanNew.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
    val sanitizedExisting = existingPaths.map { it.trim() }
        .filter { it.isNotEmpty() && (scopedDirPrefix.isEmpty() || it.startsWith(scopedDirPrefix)) }
        .distinct()
    if (cleanKeep == 0) {
        return WebDavHistoryRotation(emptyList(), sanitizedExisting.filterNot { it == cleanNew })
    }
    val merged = (sanitizedExisting.filterNot { it == cleanNew } + cleanNew).filter { it.isNotEmpty() }
    val overflow = (merged.size - cleanKeep).coerceAtLeast(0)
    return WebDavHistoryRotation(merged.drop(overflow), merged.take(overflow))
}

/** RFC 9110 strong ETag check: non-empty quoted entity-tag without `W/` weak prefix. */
internal fun isStrongWebDavEtag(etag: String): Boolean {
    val trimmed = etag.trim()
    return trimmed.length >= 2 &&
        !trimmed.startsWith("W/", ignoreCase = true) &&
        trimmed.startsWith("\"") &&
        trimmed.endsWith("\"")
}

internal fun normalizeWebDavServerUrlForIdentity(serverUrl: String): String {
    val raw = serverUrl.trim().trimEnd('/')
    if (raw.isEmpty()) return ""
    return runCatching {
        val uri = URI(raw)
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return@runCatching raw
        val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching raw
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val hostPart = if (':' in host && !host.startsWith("[")) "[$host]" else host
        val path = (uri.rawPath ?: "").trimEnd('/')
        "$scheme://$hostPart$port$path"
    }.getOrDefault(raw)
}

internal fun isWebDavEndpointOrAccountChanged(
    prevUrl: String,
    prevPath: String,
    prevUser: String,
    newUrl: String,
    newPath: String,
    newUser: String
): Boolean {
    val pUrl = normalizeWebDavServerUrlForIdentity(prevUrl)
    val nUrl = normalizeWebDavServerUrlForIdentity(newUrl)
    val pPath = prevPath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }.trimStart('/')
    val nPath = newPath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }.trimStart('/')
    return pUrl != nUrl || pPath != nPath || prevUser.trim() != newUser.trim()
}

internal fun detectWebDavPreUploadConflict(
    localValidator: String,
    probe: RemoteProbe,
    serverUrl: String = "",
    remotePath: String = "",
    configGeneration: Long = 0L
): WebDavUploadOutcome.Conflict? = when {
    probe.uncertain || WebDavSyncClient.hasRemoteConflict(localValidator, probe.exists, probe.validator) ->
        WebDavUploadOutcome.Conflict(
            remoteValidator = probe.validator.ifBlank { "远端存在较新或不可校验的备份" },
            remoteEtag = probe.etag,
            serverUrl = serverUrl,
            remotePath = remotePath,
            configGeneration = configGeneration,
            resolvedUrl = probe.resolvedUrl?.toString().orEmpty()
        )
    probe.exists && !isStrongWebDavEtag(probe.etag) ->
        WebDavUploadOutcome.Conflict(
            remoteValidator = "当前 WebDAV 服务端未提供强 ETag，为防止多端静默互盖请确认后手动覆盖",
            remoteEtag = probe.etag,
            serverUrl = serverUrl,
            remotePath = remotePath,
            configGeneration = configGeneration,
            resolvedUrl = probe.resolvedUrl?.toString().orEmpty()
        )
    else -> null
}

private val BLOCKING_SYNC_WARNING_MARKERS = listOf(
    "原配置损坏",
    "未打包",
    "私有存储损坏",
    "无法写入备份包"
)

internal fun findBlockingIncompleteSyncReason(backup: DecodedNativeBackup): String? {
    backup.incompleteDataReasons.firstOrNull { it.isNotBlank() }?.let { return it }
    return backup.payload.warnings.firstOrNull { warning ->
        BLOCKING_SYNC_WARNING_MARKERS.any { marker -> marker in warning }
    }
}

internal fun isConfigGenerationStale(expectedGeneration: Long?): Boolean =
    expectedGeneration != null && WebDavSyncCredentialsStore.currentConfigGeneration != expectedGeneration

internal fun conflictMatchesLiveConfig(
    conflict: WebDavUploadOutcome.Conflict,
    versioned: VersionedWebDavConfig
): Boolean =
    conflict.configGeneration == versioned.generation &&
        !isWebDavEndpointOrAccountChanged(
            conflict.serverUrl,
            conflict.remotePath,
            versioned.config.username,
            versioned.config.serverUrl,
            versioned.config.remotePath,
            versioned.config.username
        )

internal fun parseUncompressedPositiveLength(contentEncoding: String?, contentLength: Long): Long? {
    val enc = contentEncoding?.trim().orEmpty()
    val plain = enc.isEmpty() || enc.equals("identity", ignoreCase = true)
    return if (plain) contentLength.takeIf { it > 0L } else null
}

internal fun hasLengthConflict(expectedBytes: Long?, actualBytes: Long?): Boolean {
    val exp = expectedBytes ?: return false
    val act = actualBytes ?: return false
    return exp > 0L && act > 0L && act != exp
}

internal fun formatHttpError(prefix: String, code: Int): String = when (code) {
    401, 403 -> "$prefix：WebDAV 账号或密码认证失败（HTTP $code）"
    404 -> "$prefix：远端目录或文件不存在（HTTP 404）"
    else -> "$prefix（HTTP $code）"
}
