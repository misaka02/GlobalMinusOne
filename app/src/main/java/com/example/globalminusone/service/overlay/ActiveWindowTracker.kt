package com.example.globalminusone.service.overlay

import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.compose.runtime.Immutable

@Immutable
data class ActiveWindowInfo(
    val packageName: String = "",
    val className: String = "",
    val updatedAtMs: Long = 0L
)

data class ActiveWindowSnapshot(
    val current: ActiveWindowInfo = ActiveWindowInfo(),
    val history: List<ActiveWindowInfo> = emptyList(),
    val transientOverlay: ActiveWindowInfo? = null,
    val foregroundAdopted: Boolean = true
)

private val NON_ACTIVITY_PREFIXES = listOf(
    "android.widget.",
    "android.view.",
    "android.inputmethodservice.",
    "androidx.compose.ui.window.",
    "com.android.internal.policy."
)

private val NON_ACTIVITY_EXACT = setOf(
    "android.app.Dialog",
    "android.app.AlertDialog"
)

internal fun isInputMethodPackageName(packageName: String): Boolean {
    val segments = packageName.lowercase(java.util.Locale.ROOT).split('.')
    return segments.any { seg ->
        seg == "ime" || seg.startsWith("ime_") || seg.endsWith("_ime") || seg.contains("inputmethod")
    }
}

internal fun isTrackableForegroundPackage(selfPackageName: String, pkg: String?): Boolean {
    if (pkg.isNullOrBlank()) return false
    if (pkg == selfPackageName || pkg == "com.android.systemui") return false
    return !isInputMethodPackageName(pkg)
}

internal fun isNonActivityWindowClass(rawClassName: String): Boolean {
    val trimmed = rawClassName.trim()
    if (trimmed.isEmpty()) return true
    if (trimmed in NON_ACTIVITY_EXACT) return true
    return NON_ACTIVITY_PREFIXES.any { trimmed.startsWith(it) }
}

internal fun isVerifiedActivityClass(
    packageManager: PackageManager,
    packageName: String,
    rawClassName: String,
    cache: MutableMap<String, Boolean>
): Boolean {
    if (isNonActivityWindowClass(rawClassName)) return false
    val key = "$packageName/$rawClassName"
    cache[key]?.let { return it }
    if (cache.size >= 128) cache.clear()
    val verified = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getActivityInfo(ComponentName(packageName, rawClassName), 0)
        true
    }.getOrDefault(false)
    cache[key] = verified
    return verified
}

/**
 * Tracks verified foreground Activities and a bounded recent history while preventing transient
 * non-Activity windows (dialogs, toasts, [android.widget.FrameLayout]) from clobbering the
 * last known Activity class name for the active package.
 */
internal class ActiveWindowTracker(private val maxHistory: Int = 8) {
    private var current = ActiveWindowInfo()
    private var lastTransientOverlay: ActiveWindowInfo? = null
    private val history = ArrayDeque<ActiveWindowInfo>()

    @Synchronized
    fun currentTrustedPackage(): String = current.packageName

    @Synchronized
    fun record(
        packageName: String,
        rawClassName: String,
        isVerifiedActivity: Boolean,
        nowMs: Long,
        trustRootFallback: Boolean = false
    ): ActiveWindowSnapshot {
        val cleanClass = if (isVerifiedActivity) rawClassName.trim() else ""
        val samePackage = current.packageName == packageName
        if (!isVerifiedActivity && !samePackage && !trustRootFallback) {
            val transient = ActiveWindowInfo(
                packageName = packageName,
                className = rawClassName.trim(),
                updatedAtMs = nowMs
            )
            lastTransientOverlay = transient
            return ActiveWindowSnapshot(
                current = current,
                history = history.toList(),
                transientOverlay = transient,
                foregroundAdopted = false
            )
        }
        val nextClass = when {
            cleanClass.isNotEmpty() -> cleanClass
            samePackage -> current.className
            else -> ""
        }
        val next = ActiveWindowInfo(packageName = packageName, className = nextClass, updatedAtMs = nowMs)
        current = next
        lastTransientOverlay = null
        pushHistory(next)
        return ActiveWindowSnapshot(current = current, history = history.toList(), transientOverlay = null)
    }

    private fun pushHistory(next: ActiveWindowInfo) {
        val head = history.firstOrNull()
        val sameEntry = head != null && head.packageName == next.packageName &&
            (head.className == next.className || head.className.isEmpty())
        if (sameEntry) {
            history.removeFirst()
            history.addFirst(next)
        } else if (next.packageName.isNotEmpty()) {
            history.addFirst(next)
            while (history.size > maxHistory) history.removeLast()
        }
    }

    @Synchronized
    fun clear(): ActiveWindowSnapshot {
        current = ActiveWindowInfo()
        lastTransientOverlay = null
        history.clear()
        return ActiveWindowSnapshot()
    }
}
