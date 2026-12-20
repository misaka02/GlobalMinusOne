package com.example.globalminusone.data.policy

import com.example.globalminusone.data.IconClickBehavior
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.URL
import java.util.Locale

internal object Android17CompatPolicy {
    const val ANDROID_17_API_LEVEL = 37
    const val MAX_WIDGET_REPORTED_SIDE_DP = 1600f

    private val LOOPBACK_NORMALIZED_HOSTS = setOf("localhost", "::1", "0:0:0:0:0:0:0:1")
    private val LOCAL_BLOCK_HINTS = listOf(
        "eperm",
        "eacces",
        "permission denied",
        "network is unreachable",
        "enetunreach",
        "ehostunreach",
        "local network"
    )

    fun shouldTriggerDirectOverlayOpen(
        isFreshCreate: Boolean,
        isPermissionRequest: Boolean,
        forceSettings: Boolean,
        iconClickBehavior: IconClickBehavior
    ): Boolean = isFreshCreate && !isPermissionRequest && !forceSettings && iconClickBehavior == IconClickBehavior.OPEN_NOS

    fun shouldTriggerDirectOverlayOpenOnNewIntent(
        isPermissionRequest: Boolean,
        forceSettings: Boolean,
        iconClickBehavior: IconClickBehavior
    ): Boolean = shouldTriggerDirectOverlayOpen(
        isFreshCreate = true,
        isPermissionRequest = isPermissionRequest,
        forceSettings = forceSettings,
        iconClickBehavior = iconClickBehavior
    )

    fun shouldRenderMainSettingsContent(awaitingDirectOpen: Boolean): Boolean = !awaitingDirectOpen

    fun isLanLocalNetworkHost(rawHost: String): Boolean {
        val normalized = normalizeHost(rawHost)
        if (normalized.isEmpty() || isLoopbackNormalizedHost(normalized)) return false
        val isMdnsLocal = normalized.endsWith(".local") && normalized.length > 6 && !normalized.startsWith(".")
        return EndpointUrlPolicy.isLoopbackOrPrivateLiteral(normalized) || isMdnsLocal
    }

    fun isLikelyLocalNetworkAccessError(sdkInt: Int, rawHost: String, error: Throwable?): Boolean {
        if (sdkInt < ANDROID_17_API_LEVEL || error == null || !isLanLocalNetworkHost(rawHost)) return false
        return matchesLocalNetworkError(error) || matchesLocalNetworkError(error.cause)
    }

    fun formatWebDavIoFailure(sdkInt: Int, rawHost: String, error: Throwable): String {
        val detail = error.localizedMessage?.takeIf { it.isNotBlank() } ?: "连接超时或服务器不可达"
        return if (isLikelyLocalNetworkAccessError(sdkInt, rawHost, error)) {
            "局域网连接被系统拦截或不可达（Android 17 请在系统应用权限中开启「访问本地网络」并确认处于同一局域网）：$detail"
        } else {
            "网络读写失败：$detail"
        }
    }

    fun formatBrowserMainFrameError(
        sdkInt: Int,
        rawUrl: String?,
        errorCode: Int,
        description: CharSequence?
    ): String {
        val base = "网页加载失败（$errorCode）：$description"
        if (sdkInt < ANDROID_17_API_LEVEL || rawUrl.isNullOrBlank()) return base
        val host = runCatching { URL(rawUrl).host.orEmpty() }.getOrDefault("")
        if (!isLanLocalNetworkHost(host)) return base
        val desc = description?.toString().orEmpty().uppercase(Locale.ROOT)
        val looksBlocked = errorCode == -2 || errorCode == -6 || errorCode == -8 ||
            desc.contains("ERR_ADDRESS_UNREACHABLE") ||
            desc.contains("ERR_ACCESS_DENIED") ||
            desc.contains("ERR_CONNECTION_REFUSED") ||
            desc.contains("ERR_NAME_NOT_RESOLVED")
        return if (looksBlocked) {
            "$base（Android 17 访问局域网地址请在系统应用权限中开启「访问本地网络」）"
        } else {
            base
        }
    }

    fun sanitizeWidgetReportedSizeDp(
        contentWidthPx: Int,
        contentHeightPx: Int,
        density: Float,
        maxSideDp: Float = MAX_WIDGET_REPORTED_SIDE_DP
    ): Pair<Float, Float>? {
        if (contentWidthPx <= 0 || contentHeightPx <= 0 || !density.isFinite() || density <= 0f) return null
        val widthDp = (contentWidthPx / density).coerceIn(1f, maxSideDp)
        val heightDp = (contentHeightPx / density).coerceIn(1f, maxSideDp)
        if (!widthDp.isFinite() || !heightDp.isFinite()) return null
        return widthDp to heightDp
    }

    fun resolveAudioPreviewVisibilityError(sdkInt: Int, windowVisible: Boolean): String? {
        if (windowVisible) return null
        return if (sdkInt >= ANDROID_17_API_LEVEL) {
            "面板已收起，Android 17 不允许后台播放音频，请展开面板后重试"
        } else {
            "面板已收起，请展开面板后播放音频"
        }
    }

    fun formatAudioFocusDeniedMessage(sdkInt: Int): String = if (sdkInt >= ANDROID_17_API_LEVEL) {
        "系统拒绝了音频播放焦点（Android 17 仅允许前台可见窗口播放），请保持面板展开后重试"
    } else {
        "暂时无法取得音频播放焦点，请稍后重试"
    }

    fun isSystemForcedResizableOnLargeScreen(
        hostSdk: Int,
        targetSdk: Int,
        smallestWidthDp: Int,
        isGame: Boolean = false
    ): Boolean = hostSdk >= ANDROID_17_API_LEVEL && targetSdk >= 36 && smallestWidthDp >= 600 && !isGame

    private fun normalizeHost(rawHost: String): String {
        val unbracketed = rawHost.trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
        val zoneIdx = unbracketed.indexOf('%')
        return if (zoneIdx >= 0) unbracketed.substring(0, zoneIdx) else unbracketed
    }

    private fun isLoopbackNormalizedHost(host: String): Boolean =
        host in LOOPBACK_NORMALIZED_HOSTS || host.startsWith("127.") || host.startsWith("::ffff:127.")

    private fun matchesLocalNetworkError(err: Throwable?): Boolean {
        if (err == null) return false
        if (err is SecurityException || err is ConnectException || err is NoRouteToHostException || err is SocketException) {
            return true
        }
        val msg = err.message.orEmpty().lowercase(Locale.ROOT)
        return LOCAL_BLOCK_HINTS.any { it in msg }
    }
}
