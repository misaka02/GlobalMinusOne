package com.example.globalminusone.system.launch

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.Locale

/**
 * Validates quick-action URIs and resolved self-package components before launching them
 * so dangerous schemes (`file://`, `javascript:`) and unexported internal screens are blocked
 * while legitimate `http/https` URLs, third-party app schemes, and public actions continue working.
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

    fun validateIntentTarget(context: Context, uri: String, intent: Intent) {
        validateUriScheme(uri)?.let { throw IllegalArgumentException(it) }
        val trimmed = uri.trim()
        if (trimmed.startsWith("content:", ignoreCase = true) &&
            intent.data?.authority.equals("${context.packageName}.fileprovider", ignoreCase = true)
        ) {
            throw IllegalArgumentException("禁止访问本应用私有文件")
        }
        if (trimmed.startsWith("intent:")) return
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
}
