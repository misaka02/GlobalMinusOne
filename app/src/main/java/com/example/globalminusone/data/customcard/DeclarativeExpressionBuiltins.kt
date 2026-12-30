package com.example.globalminusone.data.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

internal const val MAX_EXPR_RESULT_CHARS = 4096
private val EXPR_LEN_JSON = Json { isLenient = true }
private val DATE_TARGET_PATTERNS = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")

internal fun enforceExprTextLimit(text: String): String {
    if (text.length > MAX_EXPR_RESULT_CHARS) {
        throw ExprSyntaxException("表达式文本结果超过 $MAX_EXPR_RESULT_CHARS 字符上限")
    }
    return text
}

internal sealed interface ExprVal {
    data class Num(val value: Double) : ExprVal
    data class Bool(val value: Boolean) : ExprVal
    data class Str(val value: String) : ExprVal

    fun asDouble(): Double? = when (this) {
        is Num -> value.takeIf { it.isFinite() }
        is Bool -> if (value) 1.0 else 0.0
        is Str -> value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    fun asBoolean(): Boolean = when (this) {
        is Bool -> value
        is Num -> value.isFinite() && value != 0.0
        is Str -> {
            val clean = value.trim().lowercase(Locale.ROOT)
            clean.isNotEmpty() && clean !in FALSY_WORDS
        }
    }

    fun asText(): String = when (this) {
        is Str -> value
        is Bool -> value.toString()
        is Num -> formatExprNum(value)
    }
}

private val FALSY_WORDS = setOf("false", "0", "no", "null", "off")

internal fun formatExprNum(raw: Double): String {
    if (!raw.isFinite()) return "0"
    val rounded = raw.toLong()
    if (abs(raw - rounded.toDouble()) < 1e-9 && raw in -9e15..9e15) {
        return rounded.toString()
    }
    val text = String.format(Locale.US, "%.4f", raw)
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}

internal fun compareExprValues(left: ExprVal, right: ExprVal): Int {
    val lNum = left.asDouble()
    val rNum = right.asDouble()
    if (lNum != null && rNum != null) return lNum.compareTo(rNum)
    if (left is ExprVal.Bool && right is ExprVal.Bool) return left.value.compareTo(right.value)
    return left.asText().compareTo(right.asText(), ignoreCase = true)
}

internal fun exprValuesEqual(left: ExprVal, right: ExprVal): Boolean {
    if (left is ExprVal.Bool || right is ExprVal.Bool) {
        val l = left.asText().trim().lowercase(Locale.ROOT)
        val r = right.asText().trim().lowercase(Locale.ROOT)
        if ((l == "true" || l == "false") && (r == "true" || r == "false")) return l == r
    }
    val lNum = left.asDouble()
    val rNum = right.asDouble()
    if (lNum != null && rNum != null) return abs(lNum - rNum) < 1e-9
    return left.asText().equals(right.asText(), ignoreCase = true)
}

internal object DeclarativeExpressionBuiltins {
    val builtins: Map<String, (List<ExprVal>) -> ExprVal> = mapOf(
        "round" to { args ->
            val x = args.getOrNull(0)?.asDouble() ?: 0.0
            val d = (args.getOrNull(1)?.asDouble()?.toInt() ?: 0).coerceIn(0, 6)
            if (d == 0) ExprVal.Num(round(x))
            else {
                val factor = 10.0.pow(d.toDouble())
                ExprVal.Num(round(x * factor) / factor)
            }
        },
        "floor" to { args -> ExprVal.Num(floor(args.getOrNull(0)?.asDouble() ?: 0.0)) },
        "ceil" to { args -> ExprVal.Num(ceil(args.getOrNull(0)?.asDouble() ?: 0.0)) },
        "abs" to { args -> ExprVal.Num(abs(args.getOrNull(0)?.asDouble() ?: 0.0)) },
        "min" to { args -> ExprVal.Num(min(args.getOrNull(0)?.asDouble() ?: 0.0, args.getOrNull(1)?.asDouble() ?: 0.0)) },
        "max" to { args -> ExprVal.Num(max(args.getOrNull(0)?.asDouble() ?: 0.0, args.getOrNull(1)?.asDouble() ?: 0.0)) },
        "clamp" to { args ->
            val x = args.getOrNull(0)?.asDouble() ?: 0.0
            val lo = args.getOrNull(1)?.asDouble() ?: 0.0
            val hi = max(lo, args.getOrNull(2)?.asDouble() ?: 100.0)
            ExprVal.Num(x.coerceIn(lo, hi))
        },
        "num" to { args -> ExprVal.Num(args.getOrNull(0)?.asDouble() ?: 0.0) },
        "str" to { args -> ExprVal.Str(args.getOrNull(0)?.asText().orEmpty()) },
        "fixed" to { args ->
            val x = args.getOrNull(0)?.asDouble() ?: 0.0
            val d = (args.getOrNull(1)?.asDouble()?.toInt() ?: 2).coerceIn(0, 6)
            ExprVal.Str(String.format(Locale.US, "%.${d}f", x))
        },
        "percent" to { args ->
            val part = args.getOrNull(0)?.asDouble() ?: 0.0
            val total = args.getOrNull(1)?.asDouble() ?: 0.0
            ExprVal.Num(if (total == 0.0) 0.0 else (part / total) * 100.0)
        },
        "fmttime" to { args -> ExprVal.Str(formatDurationSec((args.getOrNull(0)?.asDouble() ?: 0.0).toLong())) },
        "fmtbytes" to { args -> ExprVal.Str(formatByteSize(args.getOrNull(0)?.asDouble() ?: 0.0)) },
        "len" to { args -> ExprVal.Num(computeLengthValue(args.getOrNull(0)?.asText().orEmpty()).toDouble()) },
        "upper" to { args -> ExprVal.Str(args.getOrNull(0)?.asText().orEmpty().uppercase(Locale.ROOT)) },
        "lower" to { args -> ExprVal.Str(args.getOrNull(0)?.asText().orEmpty().lowercase(Locale.ROOT)) },
        "trim" to { args -> ExprVal.Str(args.getOrNull(0)?.asText().orEmpty().trim()) },
        "contains" to { args ->
            val hay = args.getOrNull(0)?.asText().orEmpty()
            val needle = args.getOrNull(1)?.asText().orEmpty()
            ExprVal.Bool(hay.contains(needle, ignoreCase = true))
        },
        "replace" to { args ->
            val src = args.getOrNull(0)?.asText().orEmpty()
            val oldVal = args.getOrNull(1)?.asText().orEmpty()
            val newVal = args.getOrNull(2)?.asText().orEmpty()
            ExprVal.Str(safeBoundedReplace(src, oldVal, newVal))
        },
        "nowms" to { _ -> ExprVal.Num(System.currentTimeMillis().toDouble()) },
        "elapsedsec" to { args ->
            val startMs = args.getOrNull(0)?.asDouble()?.toLong() ?: 0L
            val diff = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
            ExprVal.Num(diff.toDouble())
        },
        "daysuntil" to { args ->
            val targetMs = parseTargetEpochMs(args.getOrNull(0)?.asText().orEmpty())
            val diffDays = if (targetMs <= 0L) 0.0 else ((targetMs - System.currentTimeMillis()) / 86_400_000.0)
            ExprVal.Num(ceil(diffDays))
        },
        "countdownsec" to { args ->
            val targetMs = parseTargetEpochMs(args.getOrNull(0)?.asText().orEmpty())
            val sec = if (targetMs <= 0L) 0L else ((targetMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            ExprVal.Num(sec.toDouble())
        }
    )
}

private fun formatDurationSec(rawSec: Long): String {
    val sec = rawSec.coerceAtLeast(0L)
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return if (h > 0L) String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}

private fun formatByteSize(bytes: Double): String {
    val b = bytes.coerceAtLeast(0.0)
    return when {
        b >= 1_073_741_824.0 -> String.format(Locale.US, "%.2f GB", b / 1_073_741_824.0)
        b >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB", b / 1_048_576.0)
        b >= 1024.0 -> String.format(Locale.US, "%.1f KB", b / 1024.0)
        else -> "${b.toLong()} B"
    }
}

private fun safeBoundedReplace(src: String, oldVal: String, newVal: String): String {
    if (oldVal.isEmpty()) return enforceExprTextLimit(src)
    val sb = StringBuilder(min(src.length, MAX_EXPR_RESULT_CHARS))
    var start = 0
    var idx = src.indexOf(oldVal, start)
    while (idx >= 0) {
        val tailLen = idx - start
        if (sb.length + tailLen + newVal.length > MAX_EXPR_RESULT_CHARS) {
            throw ExprSyntaxException("表达式文本结果超过 $MAX_EXPR_RESULT_CHARS 字符上限")
        }
        sb.append(src, start, idx).append(newVal)
        start = idx + oldVal.length
        idx = src.indexOf(oldVal, start)
    }
    val remLen = src.length - start
    if (sb.length + remLen > MAX_EXPR_RESULT_CHARS) {
        throw ExprSyntaxException("表达式文本结果超过 $MAX_EXPR_RESULT_CHARS 字符上限")
    }
    return sb.append(src, start, src.length).toString()
}

private fun computeLengthValue(raw: String): Int {
    val trimmed = raw.trim()
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
        val jsonSize = runCatchingCancellable { (EXPR_LEN_JSON.parseToJsonElement(trimmed) as? JsonArray)?.size }.getOrNull()
        if (jsonSize != null) return jsonSize
        val count = trimmed.removeSurrounding("[", "]").trim().let { inner ->
            if (inner.isEmpty()) 0 else inner.split(',').size
        }
        return count
    }
    return raw.length
}

internal fun parseTargetEpochMs(raw: String): Long {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0L
    trimmed.toLongOrNull()?.let { return it }
    trimmed.toDoubleOrNull()?.let { return it.toLong() }
    for (pattern in DATE_TARGET_PATTERNS) {
        val parsed = runCatchingCancellable {
            SimpleDateFormat(pattern, Locale.ROOT).apply { isLenient = false }.parse(trimmed)?.time
        }.getOrNull()
        if (parsed != null) return parsed
    }
    return 0L
}
