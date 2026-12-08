package com.example.globalminusone.data.policy

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

internal data class CalcHistoryEntry(val expression: String, val result: String)

/** Pure-Kotlin arithmetic expression evaluator (zero Android framework dependencies). */
internal object QuickCalculatorEngine {

    private const val MAX_EXPR_LENGTH = 80
    private val OPERATORS = setOf('+', '-', '*', '/', '×', '÷', '%')
    private val MUL_DIV_MOD = setOf('*', '/', '×', '÷', '%')

    fun appendToken(current: String, token: String): String = when (token) {
        "C" -> ""
        "⌫" -> current.dropLast(1)
        "( )" -> appendParenthesis(current)
        in setOf("+", "-", "×", "÷", "*", "/", "%") -> appendOperator(current, token[0])
        "." -> appendDot(current)
        else -> if (current.length < MAX_EXPR_LENGTH) current + token else current
    }

    private fun isProtectedUnaryMinus(s: String): Boolean =
        s == "-" || (s.length >= 2 && s.last() == '-' && s[s.length - 2] == '(')

    private fun endsWithBinaryThenMinus(s: String): Boolean =
        s.length >= 2 && s.last() == '-' && s[s.length - 2] in MUL_DIV_MOD

    private fun appendOperator(current: String, op: Char): String {
        if (current.length >= MAX_EXPR_LENGTH) return current
        if (current.isEmpty()) return if (op == '-') "-" else ""
        val last = current.last()
        return when {
            last == '(' -> if (op == '-') "$current-" else current
            last in MUL_DIV_MOD && op == '-' -> "$current-"
            isProtectedUnaryMinus(current) -> current
            endsWithBinaryThenMinus(current) -> if (op == '-') current else current.dropLast(2) + op
            last in OPERATORS -> current.dropLast(1) + op
            else -> current + op
        }
    }

    private fun hasScientificExponentPrefix(current: String, segLen: Int): Boolean {
        val idx = current.length - segLen - 1
        if (idx < 0) return false
        val ch = current[idx]
        if (ch == 'E' || ch == 'e') return true
        val isSign = ch == '+' || ch == '-'
        return isSign && idx >= 1 && (current[idx - 1] == 'E' || current[idx - 1] == 'e')
    }

    private fun appendDot(current: String): String {
        if (current.length >= MAX_EXPR_LENGTH) return current
        val segment = current.takeLastWhile { it.isDigit() || it == '.' }
        if ('.' in segment || hasScientificExponentPrefix(current, segment.length)) return current
        return if (segment.isEmpty()) "${current}0." else "$current."
    }

    private fun appendParenthesis(current: String): String {
        if (current.length >= MAX_EXPR_LENGTH) return current
        val openCount = current.count { it == '(' }
        val closeCount = current.count { it == ')' }
        val last = current.lastOrNull()
        val canClose = openCount > closeCount && last != null && (last.isDigit() || last == ')')
        return if (canClose) "$current)" else {
            val needMul = last != null && (last.isDigit() || last == ')')
            if (needMul) "$current×(" else "$current("
        }
    }

    fun evaluate(rawExpression: String): String? {
        val cleaned = rawExpression.trim()
            .replace('×', '*')
            .replace('÷', '/')
            .filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        return Parser(cleaned).parseAll()?.let(::formatResult)
    }

    fun commitExpression(rawExpression: String): String? {
        val cleaned = rawExpression.trim()
            .replace('×', '*')
            .replace('÷', '/')
            .filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        return Parser(cleaned).parseAll()?.let { formatDouble(it, precisionDigits = 14) }
    }

    fun formatResult(value: Double): String? = formatDouble(value, precisionDigits = 12)

    private fun formatDouble(value: Double, precisionDigits: Int): String? {
        if (!value.isFinite()) return null
        val normalized = if (value == 0.0) 0.0 else value
        val bd = BigDecimal.valueOf(normalized)
            .round(MathContext(precisionDigits, RoundingMode.HALF_UP))
            .stripTrailingZeros()
        val plain = bd.toPlainString()
        return if (plain.length <= 16) plain else bd.toString()
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseAll(): Double? {
            val v = parseExpression() ?: return null
            return if (pos == src.length) v else null
        }

        private fun parseExpression(): Double? {
            var left = parseTerm() ?: return null
            while (pos < src.length) {
                val op = src[pos]
                if (op != '+' && op != '-') break
                pos++
                val right = parseTerm() ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun parseTerm(): Double? {
            var left = parseFactor() ?: return null
            while (pos < src.length) {
                val op = src[pos]
                if (op != '*' && op != '/' && op != '%') break
                pos++
                val right = parseFactor() ?: return null
                if ((op == '/' || op == '%') && right == 0.0) return null
                left = when (op) {
                    '*' -> left * right
                    '/' -> left / right
                    else -> left % right
                }
            }
            return left
        }

        private fun parseFactor(): Double? {
            if (pos >= src.length) return null
            return when (src[pos]) {
                '+' -> { pos++; parseFactor() }
                '-' -> { pos++; parseFactor()?.let { -it } }
                '(' -> {
                    pos++
                    val inside = parseExpression() ?: return null
                    if (pos >= src.length || src[pos] != ')') return null
                    pos++
                    inside
                }
                else -> parseNumber()
            }
        }

        private fun parseNumber(): Double? {
            val start = pos
            var hasDigit = false
            var hasDot = false
            while (pos < src.length) {
                val ch = src[pos]
                when {
                    ch.isDigit() -> { hasDigit = true; pos++ }
                    ch == '.' && !hasDot -> { hasDot = true; pos++ }
                    else -> break
                }
            }
            if (!hasDigit || !consumeExponentIfPresent()) return null
            return src.substring(start, pos).toDoubleOrNull()
        }

        private fun consumeExponentIfPresent(): Boolean {
            if (pos >= src.length || (src[pos] != 'e' && src[pos] != 'E')) return true
            val expMarker = pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            val expDigitsStart = pos
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos == expDigitsStart) {
                pos = expMarker
                return false
            }
            return true
        }
    }
}
