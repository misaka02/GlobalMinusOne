package com.example.globalminusone.data.policy

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val HEX_LITERAL_REGEX = Regex("""^0x([0-9a-fA-F]{1,16})$""", RegexOption.IGNORE_CASE)
private val BIN_LITERAL_REGEX = Regex("""^0b([01]{2,63})$""", RegexOption.IGNORE_CASE)
private val RADIX_CMD_REGEX = Regex("""^(hex|bin|oct)\s+([+-]?\d+)$""", RegexOption.IGNORE_CASE)
private val UNIT_CONV_REGEX = Regex("""^([+-]?\d+(?:\.\d+)?)\s*([a-zA-Z]+)\s*(?:to|->|=)\s*([a-zA-Z]+)$""", RegexOption.IGNORE_CASE)
private val EPOCH_INT_REGEX = Regex("""^-?\d{1,16}$""")
private val TS_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
private val DATE_ONLY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
private val DATE_MIN_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

private enum class ConvUnitGroup { LENGTH, MASS, DATA, TIME }

private data class ConvUnitDef(val group: ConvUnitGroup, val factor: Double, val display: String)

private val LINEAR_UNITS: Map<String, ConvUnitDef> = mapOf(
    "mm" to ConvUnitDef(ConvUnitGroup.LENGTH, 0.001, "mm"),
    "cm" to ConvUnitDef(ConvUnitGroup.LENGTH, 0.01, "cm"),
    "m" to ConvUnitDef(ConvUnitGroup.LENGTH, 1.0, "m"),
    "km" to ConvUnitDef(ConvUnitGroup.LENGTH, 1000.0, "km"),
    "in" to ConvUnitDef(ConvUnitGroup.LENGTH, 0.0254, "in"),
    "ft" to ConvUnitDef(ConvUnitGroup.LENGTH, 0.3048, "ft"),
    "mi" to ConvUnitDef(ConvUnitGroup.LENGTH, 1609.344, "mi"),
    "mg" to ConvUnitDef(ConvUnitGroup.MASS, 0.001, "mg"),
    "g" to ConvUnitDef(ConvUnitGroup.MASS, 1.0, "g"),
    "kg" to ConvUnitDef(ConvUnitGroup.MASS, 1000.0, "kg"),
    "oz" to ConvUnitDef(ConvUnitGroup.MASS, 28.349523125, "oz"),
    "lb" to ConvUnitDef(ConvUnitGroup.MASS, 453.59237, "lb"),
    "b" to ConvUnitDef(ConvUnitGroup.DATA, 1.0, "B"),
    "kb" to ConvUnitDef(ConvUnitGroup.DATA, 1024.0, "KB"),
    "mb" to ConvUnitDef(ConvUnitGroup.DATA, 1_048_576.0, "MB"),
    "gb" to ConvUnitDef(ConvUnitGroup.DATA, 1_073_741_824.0, "GB"),
    "tb" to ConvUnitDef(ConvUnitGroup.DATA, 1_099_511_627_776.0, "TB"),
    "ms" to ConvUnitDef(ConvUnitGroup.TIME, 0.001, "ms"),
    "s" to ConvUnitDef(ConvUnitGroup.TIME, 1.0, "s"),
    "min" to ConvUnitDef(ConvUnitGroup.TIME, 60.0, "min"),
    "h" to ConvUnitDef(ConvUnitGroup.TIME, 3600.0, "h"),
    "d" to ConvUnitDef(ConvUnitGroup.TIME, 86400.0, "d")
)

private val TEMP_DISPLAY = mapOf("c" to "°C", "f" to "°F", "k" to "K")

internal fun tryEvaluateSpotlightConverter(
    rawQuery: String,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): UnifiedSearchSourceItem? {
    val clean = rawQuery.trim()
    if (clean.length < 2) return null
    return tryEvaluateTimestamp(clean, nowMillis, zoneId)
        ?: tryEvaluateRadix(clean)
        ?: tryEvaluateUnitConversion(clean)
}

private fun tryEvaluateTimestamp(clean: String, nowMillis: Long, zoneId: ZoneId): UnifiedSearchSourceItem? {
    val lower = clean.lowercase(Locale.ROOT)
    if (lower == "ts" || lower == "ts now") {
        val sec = Math.floorDiv(nowMillis, 1000L)
        val formatted = Instant.ofEpochMilli(nowMillis).atZone(zoneId).format(TS_FORMATTER)
        return UnifiedSearchSourceItem(
            id = "calc:conv:ts",
            kind = QuickSearchResultKind.CALC,
            title = "时间戳 $sec",
            subtitle = "毫秒 $nowMillis · $formatted",
            payload = sec.toString(),
            pinned = true
        )
    }
    if (!lower.startsWith("ts ")) return null
    val arg = clean.substring(3).trim()
    if (arg.isEmpty()) return null
    if (EPOCH_INT_REGEX.matches(arg)) {
        val rawNum = arg.toLongOrNull() ?: return null
        val isMillis = arg.trimStart('-').length >= 12
        val instant = runCatching {
            if (isMillis) Instant.ofEpochMilli(rawNum) else Instant.ofEpochSecond(rawNum)
        }.getOrNull() ?: return null
        val formatted = instant.atZone(zoneId).format(TS_FORMATTER)
        return UnifiedSearchSourceItem(
            id = "calc:conv:ts",
            kind = QuickSearchResultKind.CALC,
            title = "= $formatted",
            subtitle = if (isMillis) "毫秒时间戳转换（点按复制）" else "秒级时间戳转换（点按复制）",
            payload = formatted,
            pinned = true
        )
    }
    val epochSec = parseDateTimeToEpochSeconds(arg, zoneId) ?: return null
    return UnifiedSearchSourceItem(
        id = "calc:conv:ts",
        kind = QuickSearchResultKind.CALC,
        title = "= $epochSec",
        subtitle = "秒级时间戳 · 毫秒 ${epochSec * 1000L}",
        payload = epochSec.toString(),
        pinned = true
    )
}

private fun parseDateTimeToEpochSeconds(text: String, zoneId: ZoneId): Long? {
    runCatching { LocalDateTime.parse(text, TS_FORMATTER) }.getOrNull()?.let {
        return it.atZone(zoneId).toInstant().epochSecond
    }
    runCatching { LocalDateTime.parse(text, DATE_MIN_FMT) }.getOrNull()?.let {
        return it.atZone(zoneId).toInstant().epochSecond
    }
    runCatching { LocalDate.parse(text, DATE_ONLY_FMT) }.getOrNull()?.let {
        return it.atStartOfDay(zoneId).toInstant().epochSecond
    }
    return null
}

private fun tryEvaluateRadix(clean: String): UnifiedSearchSourceItem? {
    HEX_LITERAL_REGEX.matchEntire(clean)?.let { m ->
        val value = m.groupValues[1].toLongOrNull(16) ?: return null
        return UnifiedSearchSourceItem(
            id = "calc:conv:radix",
            kind = QuickSearchResultKind.CALC,
            title = "= $value",
            subtitle = "HEX→DEC · BIN 0b${value.toString(2)}",
            payload = value.toString(),
            pinned = true
        )
    }
    BIN_LITERAL_REGEX.matchEntire(clean)?.let { m ->
        val value = m.groupValues[1].toLongOrNull(2) ?: return null
        return UnifiedSearchSourceItem(
            id = "calc:conv:radix",
            kind = QuickSearchResultKind.CALC,
            title = "= $value",
            subtitle = "BIN→DEC · HEX 0x${value.toString(16).uppercase(Locale.ROOT)}",
            payload = value.toString(),
            pinned = true
        )
    }
    RADIX_CMD_REGEX.matchEntire(clean)?.let { m ->
        val mode = m.groupValues[1].lowercase(Locale.ROOT)
        val value = m.groupValues[2].toLongOrNull() ?: return null
        val formatted = formatSignedRadix(value, mode)
        return UnifiedSearchSourceItem(
            id = "calc:conv:radix",
            kind = QuickSearchResultKind.CALC,
            title = "= $formatted",
            subtitle = "DEC $value → ${mode.uppercase(Locale.ROOT)}（点按复制）",
            payload = formatted,
            pinned = true
        )
    }
    return null
}

private fun formatSignedRadix(value: Long, mode: String): String {
    val (radix, prefix, upper) = when (mode) {
        "hex" -> Triple(16, "0x", true)
        "bin" -> Triple(2, "0b", false)
        else -> Triple(8, "0o", false)
    }
    val absText = BigInteger.valueOf(value).abs().toString(radix).let {
        if (upper) it.uppercase(Locale.ROOT) else it
    }
    return if (value < 0L) "-$prefix$absText" else "$prefix$absText"
}

private fun tryEvaluateUnitConversion(clean: String): UnifiedSearchSourceItem? {
    val match = UNIT_CONV_REGEX.matchEntire(clean) ?: return null
    val input = match.groupValues[1].toDoubleOrNull() ?: return null
    val fromKey = match.groupValues[2].lowercase(Locale.ROOT)
    val toKey = match.groupValues[3].lowercase(Locale.ROOT)
    val converted = convertTemperatureOrLinear(input, fromKey, toKey) ?: return null
    val (resultValue, targetLabel) = converted
    if (!resultValue.isFinite()) return null
    val formatted = formatConvertedNumber(resultValue)
    return UnifiedSearchSourceItem(
        id = "calc:conv:unit",
        kind = QuickSearchResultKind.CALC,
        title = "= $formatted $targetLabel",
        subtitle = "点按复制 · ${match.groupValues[1]} $fromKey → $toKey",
        payload = formatted,
        pinned = true
    )
}

private fun convertTemperatureOrLinear(value: Double, fromKey: String, toKey: String): Pair<Double, String>? {
    if (fromKey in TEMP_DISPLAY && toKey in TEMP_DISPLAY) {
        val celsius = when (fromKey) {
            "c" -> value
            "f" -> (value - 32.0) * 5.0 / 9.0
            else -> value - 273.15
        }
        val out = when (toKey) {
            "c" -> celsius
            "f" -> celsius * 9.0 / 5.0 + 32.0
            else -> celsius + 273.15
        }
        return out to (TEMP_DISPLAY[toKey] ?: toKey)
    }
    val fromDef = LINEAR_UNITS[fromKey] ?: return null
    val toDef = LINEAR_UNITS[toKey] ?: return null
    if (fromDef.group != toDef.group) return null
    return (value * fromDef.factor / toDef.factor) to toDef.display
}

private fun formatConvertedNumber(value: Double): String {
    if (value == 0.0) return "0"
    val bd = BigDecimal.valueOf(value)
    val rounded = if (abs(value) >= 0.01) {
        bd.setScale(4, RoundingMode.HALF_UP)
    } else {
        bd.round(MathContext(6, RoundingMode.HALF_UP))
    }
    return if (rounded.compareTo(BigDecimal.ZERO) == 0) "0" else rounded.stripTrailingZeros().toPlainString()
}
