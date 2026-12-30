package com.example.globalminusone.ui.shared

internal const val DEFAULT_HINT_MAX_CHARS: Int = 96
internal const val MIN_HINT_DURATION_MS: Long = 2_200L
internal const val MAX_HINT_DURATION_MS: Long = 4_800L

private val MULTI_WHITESPACE_RE = Regex("\\s+")

/**
 * Normalizes a long-press explanation string into a compact single-paragraph label:
 * trims, collapses newlines/tabs/multiple spaces, returns `null` for blank inputs,
 * and truncates cleanly with an ellipsis when exceeding [maxChars].
 */
internal fun normalizeHintText(raw: String?, maxChars: Int = DEFAULT_HINT_MAX_CHARS): String? {
    if (raw == null || maxChars <= 0) return null
    val collapsed = raw.trim().replace(MULTI_WHITESPACE_RE, " ")
    if (collapsed.isEmpty()) return null
    if (collapsed.length <= maxChars) return collapsed
    if (maxChars == 1) return "…"
    return collapsed.take(maxChars - 1).trimEnd() + "…"
}

/** Scales auto-dismiss time smoothly by normalized hint length within readable bounds. */
internal fun resolveHintDisplayDurationMs(text: String): Long {
    val normalized = normalizeHintText(text) ?: return 0L
    return (1_800L + normalized.length * 65L).coerceIn(MIN_HINT_DURATION_MS, MAX_HINT_DURATION_MS)
}

/**
 * Hard conflict guard: never bind a long-press micro-hint on controls that already own
 * a functional long-press gesture (edit mode, drag, multi-select, or context menu).
 */
internal fun canBindLongPressHint(hasExistingLongPress: Boolean, hintText: String?): Boolean =
    !hasExistingLongPress && normalizeHintText(hintText) != null

internal data class ClickableHintBehavior(
    val bindLongPressHint: Boolean,
    val invokeClickOnTap: Boolean,
    val showTapIndication: Boolean,
    val markSemanticsDisabled: Boolean
)

/**
 * Resolves click, tap-indication, long-press hint, and accessibility disabled semantics together
 * so disabled controls with explanatory hints stay silent on tap yet remain explainable on long-press.
 */
internal fun resolveClickableHintBehavior(
    enabled: Boolean,
    hasExistingLongPress: Boolean,
    rawHint: String?
): ClickableHintBehavior = ClickableHintBehavior(
    bindLongPressHint = canBindLongPressHint(hasExistingLongPress, rawHint),
    invokeClickOnTap = enabled,
    showTapIndication = enabled,
    markSemanticsDisabled = !enabled
)

internal data class ActiveLongPressHint(
    val text: String,
    val nonce: Long,
    val durationMs: Long
)

/** Pure monotonic state controller preventing rapid long-presses from being clobbered by stale timers. */
internal class LongPressHintController(
    private val maxChars: Int = DEFAULT_HINT_MAX_CHARS
) {
    private var nextNonce: Long = 0L
    var current: ActiveLongPressHint? = null
        private set

    fun show(rawHint: String?): ActiveLongPressHint? {
        val normalized = normalizeHintText(rawHint, maxChars) ?: return null
        val entry = ActiveLongPressHint(
            text = normalized,
            nonce = ++nextNonce,
            durationMs = resolveHintDisplayDurationMs(normalized)
        )
        current = entry
        return entry
    }

    fun dismissIfCurrent(nonce: Long): Boolean {
        if (current?.nonce != nonce) return false
        current = null
        return true
    }

    fun dismissNow() {
        current = null
    }
}
