package com.example.globalminusone.data.customcard

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal const val CUSTOM_CARD_SCHEMA_VERSION = 1

@Serializable
enum class CustomCardRuntime(val label: String) {
    DECLARATIVE("声明式 JSON"),
    WEBVIEW("HTML/JS 网页")
}

@Serializable
enum class CustomCardPermission(
    val key: String,
    val label: String,
    val description: String,
    val sensitive: Boolean = false
) {
    SYSTEM_METRICS(
        key = "system.metrics",
        label = "读取设备状态",
        description = "读取电量、内存、存储、网速与当前前台应用"
    ),
    CLIPBOARD_READ(
        key = "clipboard.read",
        label = "读取剪贴板",
        description = "仅在点击卡片动作时读取当前剪贴板文本",
        sensitive = true
    ),
    CLIPBOARD_WRITE(
        key = "clipboard.write",
        label = "写入剪贴板",
        description = "将卡片生成的内容复制到系统剪贴板"
    ),
    STASH_WRITE(
        key = "stash.write",
        label = "写入临时中转站",
        description = "将文本内容添加到负一屏临时中转站"
    ),
    OPEN_URI(
        key = "open.uri",
        label = "打开外部链接",
        description = "经安全校验后打开 https:// 或 http:// 链接"
    ),
    NETWORK(
        key = "network",
        label = "受限网络请求",
        description = "仅允许访问声明白名单内的精确 HTTPS 域名",
        sensitive = true
    ),
    STORAGE(
        key = "storage",
        label = "卡片私有存储",
        description = "读写该卡片独立的本地键值存储（上限 256 KB）"
    ),
    STASH_READ(
        key = "stash.read",
        label = "读取临时中转站",
        description = "读取负一屏临时中转站中的文本与条目列表",
        sensitive = true
    ),
    NOTES_READ(
        key = "notes.read",
        label = "读取便签与待办",
        description = "读取负一屏随手便签与待办事项列表"
    ),
    NOTES_WRITE(
        key = "notes.write",
        label = "更新便签与待办",
        description = "新增、勾选待办事项或更新随手便签内容"
    ),
    APPS_READ(
        key = "apps.read",
        label = "读取已安装应用",
        description = "获取本机应用名称与包名列表"
    ),
    APPS_LAUNCH(
        key = "apps.launch",
        label = "启动本机应用",
        description = "交互时按包名打开指定已安装应用"
    ),
    USAGE_READ(
        key = "usage.read",
        label = "读取今日使用统计",
        description = "在已授使用情况权限时读取今日屏幕时长与应用排行",
        sensitive = true
    ),
    MEDIA_CONTROL(
        key = "media.control",
        label = "读取与控制媒体播放",
        description = "读取播放状态与媒体音量，发送播放/暂停/切歌控制"
    ),
    SYSTEM_CONTROL(
        key = "system.control",
        label = "执行系统导航手势",
        description = "触发返回、桌面、最近任务、通知栏与快捷设置等全局无障碍动作",
        sensitive = true
    );

    companion object {
        fun fromKey(raw: String): CustomCardPermission? =
            entries.firstOrNull { it.key == raw.trim() }
    }
}

@Immutable
@Serializable
data class CustomCardPropField(
    val key: String,
    val label: String,
    val defaultValue: String = "",
    val placeholder: String = "",
    val secret: Boolean = false
)

@Immutable
@Serializable
data class CustomCardManifest(
    val schemaVersion: Int = CUSTOM_CARD_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val author: String = "",
    val description: String = "",
    val runtime: CustomCardRuntime = CustomCardRuntime.DECLARATIVE,
    val entry: String = "card.json",
    val defaultW: Int = 32,
    val defaultH: Int = 12,
    val minRefreshSec: Int = 0,
    val permissions: List<String> = emptyList(),
    val allowedDomains: List<String> = emptyList(),
    val propsSchema: List<CustomCardPropField> = emptyList()
) {
    fun parsedPermissions(): Set<CustomCardPermission> =
        permissions.mapNotNull { CustomCardPermission.fromKey(it) }.toSet()

    fun normalizedDomains(): Set<String> =
        allowedDomains.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
}

@Immutable
@Serializable
data class CustomCardInstallMeta(
    val enabled: Boolean = true,
    val installedAtMs: Long = 0L,
    val lastError: String = "",
    val revokedPermissions: List<String> = emptyList(),
    val publisherSignature: String = "",
    val installedVersion: String = "",
    val grantedPermissionsSnapshot: List<String> = emptyList()
)

@Immutable
data class CustomCardImportInspection(
    val existingRecord: CustomCardInstallRecord?,
    val isPublisherChanged: Boolean,
    val incomingPublisherSignature: String,
    val newlyRequestedPermissions: List<String>,
    val willIsolatePreviousStorage: Boolean
)

@Immutable
data class CustomCardInstallRecord(
    val manifest: CustomCardManifest,
    val meta: CustomCardInstallMeta
) {
    fun revokedPermissionSet(): Set<CustomCardPermission> =
        meta.revokedPermissions.mapNotNullTo(linkedSetOf()) { CustomCardPermission.fromKey(it) }

    fun effectivePermissions(): Set<CustomCardPermission> =
        manifest.parsedPermissions() - revokedPermissionSet()

    fun effectiveManifest(): CustomCardManifest {
        val revoked = revokedPermissionSet()
        if (revoked.isEmpty()) return manifest
        val remainingPerms = manifest.parsedPermissions().filter { it !in revoked }
        val networkAllowed = CustomCardPermission.NETWORK in remainingPerms
        return manifest.copy(
            permissions = remainingPerms.map { it.key },
            allowedDomains = if (networkAllowed) manifest.allowedDomains else emptyList()
        )
    }
}

internal object CustomCardManifestValidator {
    internal val ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")
    internal val RESERVED_STORE_FILES = setOf("manifest.json", "meta.json", "storage.json")
    private val PROP_KEY_REGEX = Regex("^[a-zA-Z0-9_]{1,40}$")
    private val IPV4_REGEX = Regex("^\\d+(\\.\\d+){3}$")
    private val HOSTNAME_REGEX = Regex(
        "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$"
    )

    fun validate(manifest: CustomCardManifest): List<String> {
        val errors = mutableListOf<String>()
        validateIdentity(manifest, errors)
        validateEntryAndBounds(manifest, errors)
        validatePermissionsAndDomains(manifest, errors)
        validatePropsSchema(manifest, errors)
        return errors
    }

    private fun validateIdentity(manifest: CustomCardManifest, errors: MutableList<String>) {
        if (manifest.schemaVersion != CUSTOM_CARD_SCHEMA_VERSION) {
            errors += "不支持的 schemaVersion=${manifest.schemaVersion}，当前仅支持 $CUSTOM_CARD_SCHEMA_VERSION"
        }
        if (!ID_REGEX.matches(manifest.id) ||
            manifest.id.contains(".staging-") ||
            manifest.id.contains(".backup-")
        ) {
            errors += "卡片 id 必须匹配 ^[a-z0-9][a-z0-9._-]{1,63}$ 且不得包含 .staging- / .backup-"
        }
        val cleanName = manifest.name.trim()
        if (cleanName.isEmpty() || cleanName.length > 48) {
            errors += "卡片名称长度必须在 1..48 之间"
        }
    }

    private fun validateEntryAndBounds(manifest: CustomCardManifest, errors: MutableList<String>) {
        val entry = manifest.entry.trim()
        val lower = entry.lowercase()
        val badEntry = entry.isEmpty() ||
            entry.contains("..") ||
            entry.startsWith('/') ||
            entry.endsWith('/') ||
            entry.contains('\\') ||
            entry.any { it.code < 0x20 } ||
            lower in RESERVED_STORE_FILES ||
            lower.endsWith(".tmp")
        if (badEntry) {
            errors += "入口文件名不合法或与保留文件名冲突：${manifest.entry}"
        } else if (manifest.runtime == CustomCardRuntime.WEBVIEW &&
            !lower.endsWith(".html") &&
            !lower.endsWith(".htm")
        ) {
            errors += "WEBVIEW 运行时入口文件必须为 .html / .htm：${manifest.entry}"
        }
        if (manifest.defaultW !in 4..32 || manifest.defaultH !in 4..48) {
            errors += "默认宽高必须在 defaultW=4..32, defaultH=4..48 范围内"
        }
        if (manifest.minRefreshSec !in 0..86_400) {
            errors += "刷新间隔 minRefreshSec 必须在 0..86400 秒之间"
        }
    }

    private fun validatePermissionsAndDomains(manifest: CustomCardManifest, errors: MutableList<String>) {
        val parsedPerms = mutableSetOf<CustomCardPermission>()
        for (raw in manifest.permissions) {
            val resolved = CustomCardPermission.fromKey(raw)
            if (resolved == null) {
                errors += "不允许或未定义的权限：$raw"
            } else {
                parsedPerms += resolved
            }
        }
        for (rawDomain in manifest.allowedDomains) {
            val host = rawDomain.trim().lowercase()
            val invalidHost = host.contains('*') ||
                IPV4_REGEX.matches(host) ||
                !HOSTNAME_REGEX.matches(host) ||
                host == "localhost" ||
                host.endsWith(".local")
            if (invalidHost) {
                errors += "白名单域名必须是精确公共域名（禁止通配符/IP/端口）：$rawDomain"
            }
        }
        val hasDomains = manifest.normalizedDomains().isNotEmpty()
        val hasNetwork = CustomCardPermission.NETWORK in parsedPerms
        if (hasNetwork && !hasDomains) {
            errors += "声明 network 权限时必须提供非空 allowedDomains 域名白名单"
        }
        if (!hasNetwork && hasDomains) {
            errors += "提供 allowedDomains 时必须同时在 permissions 中声明 network"
        }
    }

    private fun validatePropsSchema(manifest: CustomCardManifest, errors: MutableList<String>) {
        val seen = mutableSetOf<String>()
        for (field in manifest.propsSchema) {
            if (!PROP_KEY_REGEX.matches(field.key)) {
                errors += "配置字段 key 不合法：${field.key}"
            }
            if (!seen.add(field.key)) {
                errors += "配置字段 key 重复：${field.key}"
            }
        }
    }
}
