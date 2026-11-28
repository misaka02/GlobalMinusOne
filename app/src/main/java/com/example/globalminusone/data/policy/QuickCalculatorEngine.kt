package com.example.globalminusone.data.policy

import java.math.BigDecimal
import java.math.RoundingMode

internal data class CalcHistoryEntry(val expression: String, val result: String)

/** Pure-Kotlin arithmetic expression evaluator (zero Android framework dependencies). */
internal object QuickCalculatorEngine {

    private const val MAX_EXPR_LENGTH = 80
    private val OPERATORS = setOf('+', '-', '*', '/', '×', '÷', '%')

    fun appendToken(current: String, token: String): String = when (token) {
        "C" -> ""
        "⌫" -> current.dropLast(1)
        "( )" -> appendParenthesis(current)
        in setOf("+", "-", "×", "÷", "*", "/", "%") -> appendOperator(current, token[0])
        "." -> appendDot(current)
        else -> if (current.length < MAX_EXPR_LENGTH) current + token else current
    }

    private fun appendOperator(current: String, op: Char): String {
        if (current.length >= MAX_EXPR_LENGTH) return current
        if (current.isEmpty()) return if (op == '-') "-" else ""
        val last = current.last()
        if (last in OPERATORS) return current.dropLast(1) + op
        if (last == '(' && op != '-') return current
        return current + op
    }

    private fun appendDot(current: String): String {
        if (current.length >= MAX_EXPR_LENGTH) return current
        val segment = current.takeLastWhile { it.isDigit() || it == '.' }
        if ('.' in segment) return current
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

    fun formatResult(value: Double): String? {
        if (!value.isFinite()) return null
        val normalized = if (value == 0.0) 0.0 else value
        val bd = BigDecimal.valueOf(normalized)
            .setScale(10, RoundingMode.HALF_UP)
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
            var hasDot = false
            while (pos < src.length) {
                val ch = src[pos]
                if (ch.isDigit()) pos++
                else if (ch == '.' && !hasDot) { hasDot = true; pos++ }
                else break
            }
            if (pos == start) return null
            val slice = src.substring(start, pos)
            if (slice == ".") return null
            return slice.toDoubleOrNull()
        }
    }
}
