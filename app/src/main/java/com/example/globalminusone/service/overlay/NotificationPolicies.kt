package com.example.globalminusone.service.overlay

/** Only a number adjacent to an OTP label is eligible; unrelated order/phone digits are ignored. */
internal fun extractNotificationVerificationCode(text: String): String? {
    val label = "(?:验证码|校验码|verification\\s+code|security\\s+code|one[ -]time\\s+(?:code|password))"
    // Allow common separators/phrases, not arbitrary intervening words such as "订单号".
    val after = Regex("$label(?:[\\s:：#-]|为|是|is){0,8}(?<!\\d)(\\d{4,8})(?!\\d)", RegexOption.IGNORE_CASE)
    val before = Regex("(?<!\\d)(\\d{4,8})(?!\\d)(?:[\\s:：#-]|是您的){0,8}$label", RegexOption.IGNORE_CASE)
    return after.find(text)?.groupValues?.get(1) ?: before.find(text)?.groupValues?.get(1)
}

private val OTP_LABEL_REGEX = Regex(
    "(?:验证码|校验码|verification\\s+code|security\\s+code|one[ -]time\\s+(?:code|password))",
    RegexOption.IGNORE_CASE
)
private val NON_OTP_NOISE_REGEX = Regex(
    "(?:订单|运单|快递|物流|账单|发票|手机|电话|尾号|卡号|金额|余额|消费|支付成功|order|tracking|invoice|phone|account)",
    RegexOption.IGNORE_CASE
)
private val STANDALONE_CODE_REGEX = Regex(
    "^(?:(?:为|是|code|otp)?[\\s:：#\\-【\\[(（]*)?(\\d{4,8})(?![\\d年/\\-.])(?:[\\s,，。!！;；)）】\\]]|$|有效|分钟|秒|内|valid|expire)",
    RegexOption.IGNORE_CASE
)

/** Matches OTP digits within individual notification fields, with guarded cross-field support without digit fusion. */
internal fun extractNotificationVerificationCodeFromFields(fields: Iterable<CharSequence>): String? {
    val normalized = fields.map { it.toString().trim() }.filter { it.isNotEmpty() }
    normalized.firstNotNullOfOrNull(::extractNotificationVerificationCode)?.let { return it }
    val labelIndices = normalized.indices.filter { OTP_LABEL_REGEX.containsMatchIn(normalized[it]) }
    if (labelIndices.isEmpty()) return null
    return normalized.withIndex()
        .filter { (idx, text) ->
            labelIndices.any { it != idx } && !NON_OTP_NOISE_REGEX.containsMatchIn(text)
        }
        .firstNotNullOfOrNull { (_, text) -> STANDALONE_CODE_REGEX.find(text)?.groupValues?.get(1) }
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
