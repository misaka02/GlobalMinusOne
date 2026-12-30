package com.example.globalminusone.system

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.security.MessageDigest
import java.util.Locale

internal const val DEFAULT_SAFE_CLIPBOARD_MAX_CHARS = 64_000
private const val DEFAULT_COPY_FAILED_MESSAGE = "复制失败，请检查剪贴板权限"
private const val DEFAULT_ACTIVITY_FAILED_MESSAGE = "当前系统不支持打开此页面"
private const val SENSITIVE_CLIP_TTL_MS = 120_000L
private const val MAX_SENSITIVE_GUARD_ENTRIES = 16
internal const val EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"
internal const val EXTRA_GMO_SENSITIVE = "com.example.globalminusone.extra.IS_SENSITIVE"

internal enum class ClipboardCopyStatus { FULL, PARTIAL_TRUNCATED, FAILED }

private val sensitiveGuardLock = Any()
private val sensitiveClipboardDigests = LinkedHashMap<String, Long>()

internal fun monotonicClipboardNowMs(): Long = monotonicSystemNowMs()

private fun sha256ClipboardText(text: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(Locale.ROOT, it) }

internal fun recordSensitiveClipboardText(text: String, nowMs: Long = monotonicClipboardNowMs()) {
    if (text.isEmpty()) return
    val digest = sha256ClipboardText(text)
    val expiry = nowMs + SENSITIVE_CLIP_TTL_MS
    synchronized(sensitiveGuardLock) {
        val iter = sensitiveClipboardDigests.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value <= nowMs) iter.remove()
        }
        sensitiveClipboardDigests.remove(digest)
        sensitiveClipboardDigests[digest] = expiry
        while (sensitiveClipboardDigests.size > MAX_SENSITIVE_GUARD_ENTRIES) {
            val oldest = sensitiveClipboardDigests.keys.firstOrNull() ?: break
            sensitiveClipboardDigests.remove(oldest)
        }
    }
}

internal fun isLocallyRecordedSensitiveText(text: String, nowMs: Long = monotonicClipboardNowMs()): Boolean {
    if (text.isEmpty()) return false
    val digest = sha256ClipboardText(text)
    synchronized(sensitiveGuardLock) {
        val iter = sensitiveClipboardDigests.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value <= nowMs) iter.remove()
        }
        return (sensitiveClipboardDigests[digest] ?: 0L) > nowMs
    }
}

internal fun clearSensitiveClipboardGuardForTest() {
    synchronized(sensitiveGuardLock) { sensitiveClipboardDigests.clear() }
}

/**
 * Truncates clipboard payloads safely to avoid [android.os.TransactionTooLargeException]
 * without ever splitting a UTF-16 surrogate pair across the cut boundary.
 */
internal fun truncateForClipboard(
    text: String,
    maxChars: Int = DEFAULT_SAFE_CLIPBOARD_MAX_CHARS
): String {
    if (maxChars <= 0) return ""
    if (text.length <= maxChars) return text
    var end = maxChars
    if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
        end--
    }
    return text.substring(0, end)
}

internal fun resolveClipboardPayload(
    text: String,
    maxChars: Int = DEFAULT_SAFE_CLIPBOARD_MAX_CHARS,
    truncateOnOverflow: Boolean = true
): String? = if (!truncateOnOverflow && text.length > maxChars) {
    null
} else {
    truncateForClipboard(text, maxChars)
}

internal fun copyTextWithStatus(
    context: Context,
    label: CharSequence,
    text: String,
    sensitive: Boolean = false,
    maxChars: Int = DEFAULT_SAFE_CLIPBOARD_MAX_CHARS,
    truncateOnOverflow: Boolean = true
): ClipboardCopyStatus {
    val safeText = resolveClipboardPayload(text, maxChars, truncateOnOverflow)
        ?: return ClipboardCopyStatus.FAILED
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return ClipboardCopyStatus.FAILED
    val clip = ClipData.newPlainText(label, safeText)
    if (sensitive) {
        clip.description.extras = PersistableBundle().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            } else {
                putBoolean(EXTRA_IS_SENSITIVE_COMPAT, true)
            }
            putBoolean(EXTRA_GMO_SENSITIVE, true)
        }
    }
    val clipSet = runCatchingCancellable { cm.setPrimaryClip(clip) }
    if (clipSet.isFailure) {
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "CLIPBOARD_WRITE_FAIL", "写入剪贴板失败", clipSet.exceptionOrNull())
        return ClipboardCopyStatus.FAILED
    }
    if (sensitive) recordSensitiveClipboardText(safeText)
    return if (safeText.length == text.length) {
        ClipboardCopyStatus.FULL
    } else {
        ClipboardCopyStatus.PARTIAL_TRUNCATED
    }
}

/**
 * Writes plain text to the system clipboard with oversize truncation and exception protection.
 * Returns `false` if the clipboard service is unavailable, [truncateOnOverflow] is `false` on an
 * oversize payload, or the ROM blocks the write.
 */
internal fun copyTextSafely(
    context: Context,
    label: CharSequence,
    text: String,
    sensitive: Boolean = false,
    maxChars: Int = DEFAULT_SAFE_CLIPBOARD_MAX_CHARS,
    truncateOnOverflow: Boolean = true
): Boolean = copyTextWithStatus(
    context = context,
    label = label,
    text = text,
    sensitive = sensitive,
    maxChars = maxChars,
    truncateOnOverflow = truncateOnOverflow
) != ClipboardCopyStatus.FAILED

/**
 * Copies [text] safely and displays the corresponding short [Toast] feedback.
 */
internal fun copyTextWithToast(
    context: Context,
    label: CharSequence,
    text: String,
    successMessage: String,
    failureMessage: String = DEFAULT_COPY_FAILED_MESSAGE,
    sensitive: Boolean = false,
    maxChars: Int = DEFAULT_SAFE_CLIPBOARD_MAX_CHARS,
    truncateOnOverflow: Boolean = true
): Boolean {
    val copied = copyTextSafely(
        context = context,
        label = label,
        text = text,
        sensitive = sensitive,
        maxChars = maxChars,
        truncateOnOverflow = truncateOnOverflow
    )
    val message = if (copied) successMessage else failureMessage
    if (message.isNotEmpty()) {
        runCatchingCancellable { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
    return copied
}

internal fun hasSensitiveClipMarker(
    readBooleanExtra: (String) -> Boolean
): Boolean = readBooleanExtra(EXTRA_IS_SENSITIVE_COMPAT) || readBooleanExtra(EXTRA_GMO_SENSITIVE)

/** Checks Android 13+ and pre-13 compatible sensitive clipboard markers (passwords, OTP codes). */
internal fun isSensitiveClipDescription(
    description: ClipDescription?,
    @Suppress("UNUSED_PARAMETER") sdkInt: Int = Build.VERSION.SDK_INT
): Boolean {
    val extras = description?.extras ?: return false
    return hasSensitiveClipMarker { key -> extras.getBoolean(key, false) }
}

/**
 * Safely reads primary clipboard text, guarding against sensitive clips, null clips, empty item lists, and ROM exceptions.
 */
internal fun readPrimaryClipTextSafely(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    return runCatchingCancellable {
        val clip = cm.primaryClip ?: return@runCatchingCancellable ""
        if (isSensitiveClipDescription(clip.description) || clip.itemCount <= 0) return@runCatchingCancellable ""
        val text = clip.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (isLocallyRecordedSensitiveText(text)) "" else text
    }.getOrElse { failure ->
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "CLIPBOARD_SAFE_READ_FAIL", "安全读取剪贴板失败", failure)
        ""
    }
}

/**
 * Launches [intent] safely (adding [Intent.FLAG_ACTIVITY_NEW_TASK] when needed), falling back to
 * [fallbackIntent] if provided and reporting failure via [Toast] when [failureMessage] is non-blank.
 */
internal fun startActivitySafely(
    context: Context,
    intent: Intent,
    fallbackIntent: Intent? = null,
    failureMessage: String? = DEFAULT_ACTIVITY_FAILED_MESSAGE
): Boolean {
    if (launchPreparedIntent(context, intent)) return true
    if (fallbackIntent != null && launchPreparedIntent(context, fallbackIntent)) return true
    if (!failureMessage.isNullOrBlank()) {
        runCatchingCancellable { Toast.makeText(context, failureMessage, Toast.LENGTH_SHORT).show() }
    }
    return false
}

private fun launchPreparedIntent(context: Context, intent: Intent): Boolean {
    val prepared = if (context is Activity) {
        intent
    } else {
        Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatchingCancellable { context.startActivity(prepared) }.onFailure { failure ->
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "SAFE_ACTIVITY_LAUNCH_FAIL", "启动页面失败", failure)
    }.isSuccess
}
