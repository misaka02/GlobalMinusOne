package com.example.globalminusone.system.launch

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.net.URI
import java.util.Locale

/**
 * Validates quick-action URIs and resolved self-package components before launching them
 * so dangerous schemes (`file://`, `javascript:`) and unexported internal screens/providers
 * are blocked fail-closed while legitimate `http/https` URLs, third-party app schemes,
 * and public actions continue working.
 */
internal object QuickActionIntentGuard {
    private val BLOCKED_VIEW_SCHEMES = setOf("file", "javascript", "vbscript", "data", "blob")

    fun validateUriScheme(uri: String): String? {
        val trimmed = uri.trim()
        if (trimmed.startsWith("action:") || trimmed.startsWith("category:") || trimmed.startsWith("intent:")) {
            return null
        }
        val colonIdx = trimmed.indexOf(':')
        val scheme = if (colonIdx > 0) trimmed.substring(0, colonIdx).lowercase(Locale.ROOT) else ""
        if (scheme.isBlank() || scheme in BLOCKED_VIEW_SCHEMES) {
            return "不支持的危险链接协议"
        }
        return null
    }

    internal fun validateUriAndAuthority(
        ownPackageName: String,
        uri: String,
        dataScheme: String?,
        dataAuthority: String?
    ) {
        validateUriScheme(uri)?.let { throw IllegalArgumentException(it) }
        val resolvedScheme = dataScheme?.trim()?.lowercase(Locale.ROOT).orEmpty()
        require(resolvedScheme !in BLOCKED_VIEW_SCHEMES) { "不支持的危险链接协议" }
        val trimmed = uri.trim()
        val uriAuthority = if (trimmed.startsWith("content:", ignoreCase = true)) {
            runCatching { URI(trimmed).authority }.getOrNull()
        } else null
        val effAuthority = (dataAuthority?.takeIf { it.isNotBlank() } ?: uriAuthority)
            ?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (trimmed.startsWith("content:", ignoreCase = true) || resolvedScheme == "content") {
            val pkgLower = ownPackageName.lowercase(Locale.ROOT)
            val isOwnFileProvider = effAuthority == "$pkgLower.files" ||
                effAuthority == pkgLower ||
                effAuthority == "$pkgLower.fileprovider"
            require(!isOwnFileProvider) { "禁止访问本应用私有文件" }
        }
    }

    fun validateIntentTarget(context: Context, uri: String, intent: Intent) {
        validateSingleIntentTarget(context, uri, intent)
        val selector = intent.selector
        if (selector != null && selector !== intent) {
            validateSingleIntentTarget(context, selector.dataString ?: uri, selector)
        }
    }

    private fun validateSingleIntentTarget(context: Context, uri: String, intent: Intent) {
        val dataUri = intent.data
        validateUriAndAuthority(context.packageName, uri, dataUri?.scheme, dataUri?.authority)
        val trimmed = uri.trim()
        val isContentTarget = trimmed.startsWith("content:", true) || dataUri?.scheme.equals("content", true)
        if (isContentTarget) {
            val effAuth = (dataUri?.authority ?: runCatching { URI(trimmed).authority }.getOrNull())?.trim().orEmpty()
            if (effAuth.isNotEmpty()) {
                @Suppress("DEPRECATION")
                val ownProvider = runCatching {
                    context.packageManager.resolveContentProvider(effAuth, 0)?.packageName == context.packageName
                }.getOrDefault(false)
                require(!ownProvider) { "禁止访问本应用私有文件" }
            }
        }
        val resolved = intent.component?.let {
            @Suppress("DEPRECATION")
            runCatching { context.packageManager.getActivityInfo(it, 0) }.getOrNull()
        } ?: @Suppress("DEPRECATION") runCatching {
            context.packageManager.resolveActivity(intent, 0)?.activityInfo
        }.getOrNull()
        if (resolved != null && resolved.packageName == context.packageName) {
            val permOk = resolved.permission.isNullOrBlank() ||
                context.checkSelfPermission(resolved.permission) == PackageManager.PERMISSION_GRANTED
            require(resolved.exported && resolved.enabled && permOk) { "快捷方式目标未公开或无启动权限" }
        }
    }

    fun redactUriForLog(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching { URI(trimmed) }.getOrNull()
        val scheme = parsed?.scheme ?: trimmed.substringBefore(':', "")
        val auth = parsed?.authority?.takeIf { it.isNotBlank() }?.substringAfterLast('@')
        return when {
            scheme.isNotBlank() && auth != null -> "$scheme://$auth/..."
            scheme.isNotBlank() -> "$scheme:<redacted>"
            else -> "<redacted>"
        }
    }
}
