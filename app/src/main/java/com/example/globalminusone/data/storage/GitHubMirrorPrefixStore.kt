package com.example.globalminusone.data.storage

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import java.net.URI

/**
 * Pure URL normalization and rewriting policy for optional HTTPS GitHub mirror prefixes.
 * Shared by OCR catalog/model downloads, online app updates, and AI live pricing sync.
 */
internal object GitHubMirrorPrefixPolicy {
    fun normalizeMirrorPrefix(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val uri = runCatchingCancellable { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("加速前缀格式无效，请输入完整 https:// 地址")
        require(
            uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
        ) { "加速前缀必须为不含账号密码与查询参数的 HTTPS 地址" }
        return trimmed
    }

    fun applyMirrorPrefix(officialUrl: String, mirrorPrefix: String): String {
        val prefix = normalizeMirrorPrefix(mirrorPrefix)
        if (prefix.isEmpty()) return officialUrl
        val uri = runCatchingCancellable { URI(officialUrl) }.getOrNull() ?: return officialUrl
        return if (uri.scheme.equals("https", true) && uri.host.equals("github.com", true)) {
            "$prefix/$officialUrl"
        } else {
            officialUrl
        }
    }
}

/**
 * Persistent store for the user's optional GitHub mirror prefix in [AppPrefs.OCR_EXTENSION].
 * Kept in `data/storage` so both `screenassistant/` and `system/ai/` can read it without a cycle.
 */
internal object GitHubMirrorPrefixStore {
    internal const val KEY_MIRROR_PREFIX = "github_mirror_prefix"

    fun getMirrorPrefix(context: Context): String = runCatchingCancellable {
        GitHubMirrorPrefixPolicy.normalizeMirrorPrefix(
            AppPrefs.open(context, AppPrefs.OCR_EXTENSION).getString(KEY_MIRROR_PREFIX, "").orEmpty()
        )
    }.getOrDefault("")

    fun saveMirrorPrefix(context: Context, rawPrefix: String): String =
        GitHubMirrorPrefixPolicy.normalizeMirrorPrefix(rawPrefix).also { norm ->
            AppPrefs.open(context, AppPrefs.OCR_EXTENSION)
                .edit().putString(KEY_MIRROR_PREFIX, norm).apply()
        }
}
