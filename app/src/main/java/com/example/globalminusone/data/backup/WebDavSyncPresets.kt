package com.example.globalminusone.data.backup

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
