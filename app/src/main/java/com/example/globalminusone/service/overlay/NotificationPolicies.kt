package com.example.globalminusone.service.overlay

/** Only a number adjacent to an OTP label is eligible; unrelated order/phone digits are ignored. */
internal fun extractNotificationVerificationCode(text: String): String? {
    val label = "(?:验证码|校验码|verification\\s+code|security\\s+code|one[ -]time\\s+(?:code|password))"
    // Allow common separators/phrases, not arbitrary intervening words such as "订单号".
    val after = Regex("$label(?:[\\s:：#-]|为|是|is){0,8}(?<!\\d)(\\d{4,8})(?!\\d)", RegexOption.IGNORE_CASE)
    val before = Regex("(?<!\\d)(\\d{4,8})(?!\\d)(?:[\\s:：#-]|是您的){0,8}$label", RegexOption.IGNORE_CASE)
    return after.find(text)?.groupValues?.get(1) ?: before.find(text)?.groupValues?.get(1)
}

/** Matches OTP digits within individual notification fields so separated title + body do not fuse falsely. */
internal fun extractNotificationVerificationCodeFromFields(fields: Iterable<CharSequence>): String? {
    for (field in fields) {
        val text = field.toString().trim()
        if (text.isEmpty()) continue
        extractNotificationVerificationCode(text)?.let { return it }
    }
    return null
}

/** Bounded, process-local notification deduplication; never retains notification text. */
class NotificationEventGate {
    private val recent = LinkedHashMap<Int, Long>()
    fun accept(key: Int, now: Long): Boolean {
        recent.entries.removeAll { now - it.value >= 30_000L || now < it.value }
        if (recent.containsKey(key)) return false
        if (recent.size >= 128) recent.remove(recent.keys.first())
        recent[key] = now
        return true
    }
    fun clear() = recent.clear()
}
