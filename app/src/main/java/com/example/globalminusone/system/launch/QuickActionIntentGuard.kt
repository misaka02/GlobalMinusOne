package com.example.globalminusone.system.launch

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.example.globalminusone.core.async.runCatchingCancellable
import java.net.URI
import java.util.Locale

/**
 * Validates quick-action URIs, search engine templates, and resolved self-package components
 * before launching them so dangerous schemes (`file://`, `javascript:`), control characters,
 * empty action/category/intent payloads, and unexported internal screens/providers are blocked
 * fail-closed while legitimate `http/https` URLs, third-party app schemes, and public actions continue working.
 */
internal sealed interface ParsedQuickActionUri {
    val canonicalUri: String

    data class Action(val action: String) : ParsedQuickActionUri {
        override val canonicalUri: String get() = "action:$action"
    }

    data class Category(val category: String) : ParsedQuickActionUri {
        override val canonicalUri: String get() = "category:$category"
    }

    data class IntentScheme(val uri: String) : ParsedQuickActionUri {
        override val canonicalUri: String get() = uri
    }

    data class ViewUri(val uri: String, val scheme: String) : ParsedQuickActionUri {
        override val canonicalUri: String get() = uri
    }
}

internal object QuickActionIntentGuard {
    private val BLOCKED_VIEW_SCHEMES = setOf("file", "javascript", "vbscript", "data", "blob")
    private val ALLOWED_SEARCH_SCHEMES = setOf("http", "https")

    fun hasControlChars(raw: String): Boolean = raw.any { it.code < 32 || it.code == 127 }

    /**
     * Canonicalizes prefix case (`action:`, `category:`, `intent:`) and trims whitespace after `:`
     * so guard validation and intent construction always observe the exact same target semantics.
     */
    fun parseQuickActionUri(uri: String): ParsedQuickActionUri? {
        val trimmed = uri.trim()
        if (trimmed.isEmpty() || hasControlChars(trimmed)) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("action:") -> trimmed.substring("action:".length).trim()
                .takeIf { it.isNotEmpty() }?.let(ParsedQuickActionUri::Action)
            lower.startsWith("category:") -> trimmed.substring("category:".length).trim()
                .takeIf { it.isNotEmpty() }?.let(ParsedQuickActionUri::Category)
            lower.startsWith("intent:") -> trimmed.substring("intent:".length).trim()
                .takeIf { it.isNotEmpty() }?.let { ParsedQuickActionUri.IntentScheme("intent:$it") }
            else -> parseViewUri(trimmed)
        }
    }

    private fun parseViewUri(trimmed: String): ParsedQuickActionUri.ViewUri? {
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return null
        val scheme = trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
        return if (scheme.isBlank() || scheme in BLOCKED_VIEW_SCHEMES) null
        else ParsedQuickActionUri.ViewUri(trimmed, scheme)
    }

    fun validateUriScheme(uri: String): String? {
        val trimmed = uri.trim()
        if (trimmed.isEmpty() || hasControlChars(trimmed)) {
            return "快捷方式链接为空或包含非法字符"
        }
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("action:") || lower.startsWith("category:") || lower.startsWith("intent:")) {
            return if (parseQuickActionUri(trimmed) == null) "快捷方式目标为空" else null
        }
        return if (parseQuickActionUri(trimmed) == null) "不支持的危险链接协议" else null
    }

    fun validateSearchEngineUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || hasControlChars(trimmed)) return false
        val probe = trimmed.replace("%s", "q")
        val parsed = runCatchingCancellable { URI(probe) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase(Locale.ROOT).orEmpty()
        return scheme in ALLOWED_SEARCH_SCHEMES && !parsed.host.isNullOrBlank()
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
            runCatchingCancellable { URI(trimmed).authority }.getOrNull()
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
            val effAuth = (dataUri?.authority ?: runCatchingCancellable { URI(trimmed).authority }.getOrNull())?.trim().orEmpty()
            if (effAuth.isNotEmpty()) {
                @Suppress("DEPRECATION")
                val ownProvider = runCatchingCancellable {
                    context.packageManager.resolveContentProvider(effAuth, 0)?.packageName == context.packageName
                }.getOrDefault(false)
                require(!ownProvider) { "禁止访问本应用私有文件" }
            }
        }
        val resolved = intent.component?.let {
            @Suppress("DEPRECATION")
            runCatchingCancellable { context.packageManager.getActivityInfo(it, 0) }.getOrNull()
        } ?: @Suppress("DEPRECATION") runCatchingCancellable {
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
        val parsed = runCatchingCancellable { URI(trimmed) }.getOrNull()
        val scheme = parsed?.scheme ?: trimmed.substringBefore(':', "")
        val auth = parsed?.authority?.takeIf { it.isNotBlank() }?.substringAfterLast('@')
        return when {
            scheme.isNotBlank() && auth != null -> "$scheme://$auth/..."
            scheme.isNotBlank() -> "$scheme:<redacted>"
            else -> "<redacted>"
        }
    }
}
