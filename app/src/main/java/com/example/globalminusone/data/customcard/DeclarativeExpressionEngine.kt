package com.example.globalminusone.data.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

internal class ExprSyntaxException(message: String) : IllegalArgumentException(message)

private enum class TokKind { NUM, STR, BOOL, NULL, IDENT, OP, LPAREN, RPAREN, COMMA, EOF }

private data class ExprTok(val kind: TokKind, val text: String)

private val COMPARE_OPS = setOf("==", "!=", ">", ">=", "<", "<=", "contains", "startswith", "endswith")
private val ADD_OPS = setOf("+", "-")
private val MUL_OPS = setOf("*", "/", "%")
private val STRIP_BRACES_REGEX = Regex("\\{\\{(.*?)\\}\\}")
private val INFIX_WORD_OPS = setOf("contains", "startswith", "endswith")

/**
 * Pure-Kotlin, reflection-free bounded expression engine for declarative custom cards.
 * Supports ternary, nullish-coalesce, logical &&/||/!, numeric-first comparisons, arithmetic, and safe functions.
 */
internal object DeclarativeExpressionEngine {
    const val MAX_EXPR_LENGTH = 512
    const val MAX_RAW_EXPR_LENGTH = 1024
    const val MAX_AST_DEPTH = 16
    const val MAX_EVAL_STEPS = 256

    fun validateExpression(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.length > MAX_RAW_EXPR_LENGTH) return "表达式源码超过 $MAX_RAW_EXPR_LENGTH 字符上限"
        val normalized = normalizeConditionBraces(trimmed)
        if (normalized.isEmpty()) return null
        if (normalized.length > MAX_EXPR_LENGTH) return "表达式超过 $MAX_EXPR_LENGTH 字符上限"
        return runCatchingCancellable {
            val tokens = tokenize(normalized)
            val parser = ExprParser(tokens, DeclarativeEvalContext(), dryRun = true)
            parser.parseTernary(1)
            parser.expectEnd()
            null
        }.getOrElse { it.message ?: "表达式语法错误" }
    }

    fun evaluate(raw: String, ctx: DeclarativeEvalContext): ExprVal {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_RAW_EXPR_LENGTH) return ExprVal.Str("")
        val normalized = normalizeConditionBraces(trimmed)
        if (normalized.isEmpty() || normalized.length > MAX_EXPR_LENGTH) return ExprVal.Str("")
        return runCatchingCancellable {
            val tokens = tokenize(normalized)
            val parser = ExprParser(tokens, ctx, dryRun = false)
            val result = parser.parseTernary(1)
            parser.expectEnd()
            result
        }.getOrDefault(ExprVal.Str(""))
    }

    fun evaluateText(raw: String, ctx: DeclarativeEvalContext): String = evaluate(raw, ctx).asText()

    fun evaluateCondition(raw: String, ctx: DeclarativeEvalContext): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return true
        return evaluate(trimmed, ctx).asBoolean()
    }

    private fun normalizeConditionBraces(raw: String): String {
        if (!raw.contains("{{")) return raw
        return STRIP_BRACES_REGEX.replace(raw) { m ->
            val inner = m.groupValues[1].trim()
            if (raw.trim() == m.value) inner else "($inner)"
        }
    }
}

private fun tokenize(src: String): List<ExprTok> {
    val out = mutableListOf<ExprTok>()
    var i = 0
    val n = src.length
    while (i < n) {
        val ch = src[i]
        when {
            ch.isWhitespace() -> i++
            ch in SINGLE_PUNCT_TOKENS -> { out += SINGLE_PUNCT_TOKENS.getValue(ch); i++ }
            ch == '\'' || ch == '"' -> {
                val (lit, nextIdx) = readStringToken(src, i, ch)
                out += ExprTok(TokKind.STR, lit)
                i = nextIdx
            }
            ch.isDigit() -> {
                val end = readNumberEnd(src, i)
                out += ExprTok(TokKind.NUM, src.substring(i, end))
                i = end
            }
            ch.isLetter() || ch == '_' -> {
                val (tok, nextIdx) = readWordToken(src, i)
                out += tok
                i = nextIdx
            }
            else -> {
                val (tok, nextIdx) = readOperatorToken(src, i)
                out += tok
                i = nextIdx
            }
        }
    }
    out += ExprTok(TokKind.EOF, "")
    return out
}

private val SINGLE_PUNCT_TOKENS = mapOf(
    '(' to ExprTok(TokKind.LPAREN, "("),
    ')' to ExprTok(TokKind.RPAREN, ")"),
    ',' to ExprTok(TokKind.COMMA, ",")
)

private fun readWordToken(src: String, start: Int): Pair<ExprTok, Int> {
    val end = readIdentEnd(src, start)
    val word = src.substring(start, end)
    val low = word.lowercase(Locale.ROOT)
    var look = end
    while (look < src.length && src[look].isWhitespace()) look++
    val isCall = look < src.length && src[look] == '('
    val tok = when {
        low == "true" || low == "false" -> ExprTok(TokKind.BOOL, low)
        low == "null" -> ExprTok(TokKind.NULL, "null")
        !isCall && low in INFIX_WORD_OPS -> ExprTok(TokKind.OP, low)
        else -> ExprTok(TokKind.IDENT, word)
    }
    return tok to end
}

private fun readOperatorToken(src: String, start: Int): Pair<ExprTok, Int> {
    val ch = src[start]
    val two = if (start + 1 < src.length) src.substring(start, start + 2) else ""
    val matched = two.takeIf { it in TWO_CHAR_OPS }
        ?: src.substring(start, start + 1).takeIf { ch in ONE_CHAR_OPS }
        ?: throw ExprSyntaxException("非法字符 '$ch'")
    return ExprTok(TokKind.OP, matched) to (start + matched.length)
}

private val TWO_CHAR_OPS = setOf("&&", "||", "==", "!=", ">=", "<=", "??")
private val ONE_CHAR_OPS = setOf('+', '-', '*', '/', '%', '>', '<', '!', '?', ':')

private fun readStringToken(src: String, start: Int, quote: Char): Pair<String, Int> {
    val sb = StringBuilder()
    var i = start + 1
    while (i < src.length) {
        val c = src[i]
        if (c == '\\' && i + 1 < src.length) {
            sb.append(src[i + 1]); i += 2
        } else if (c == quote) {
            return sb.toString() to (i + 1)
        } else {
            sb.append(c); i++
        }
    }
    throw ExprSyntaxException("未闭合的字符串字面量")
}

private fun readNumberEnd(src: String, start: Int): Int {
    var i = start
    var seenDot = false
    while (i < src.length) {
        val c = src[i]
        if (c.isDigit()) i++
        else if (c == '.' && !seenDot) { seenDot = true; i++ }
        else break
    }
    return i
}

private fun readIdentEnd(src: String, start: Int): Int {
    var i = start
    while (i < src.length) {
        val c = src[i]
        if (c.isLetterOrDigit() || c == '_' || c == '.') i++ else break
    }
    return i
}

private class ExprParser(
    private val tokens: List<ExprTok>,
    private val ctx: DeclarativeEvalContext,
    private val dryRun: Boolean
) {
    private var pos = 0
    private var steps = 0

    private fun peek(): ExprTok = tokens.getOrElse(pos) { tokens.last() }
    private fun next(): ExprTok = tokens.getOrElse(pos++) { tokens.last() }
    private fun step(depth: Int) {
        if (depth > DeclarativeExpressionEngine.MAX_AST_DEPTH) throw ExprSyntaxException("表达式嵌套深度超限")
        if (++steps > DeclarativeExpressionEngine.MAX_EVAL_STEPS) throw ExprSyntaxException("表达式求值步数超限")
    }

    fun expectEnd() {
        if (peek().kind != TokKind.EOF) throw ExprSyntaxException("多余语法符号 '${peek().text}'")
    }

    fun parseTernary(depth: Int): ExprVal {
        step(depth)
        val cond = parseCoalesce(depth)
        if (peek().kind == TokKind.OP && peek().text == "?") {
            next()
            val tVal = parseTernary(depth + 1)
            if (peek().kind != TokKind.OP || peek().text != ":") throw ExprSyntaxException("三元表达式缺少 ':'")
            next()
            val fVal = parseTernary(depth + 1)
            return if (dryRun) tVal else if (cond.asBoolean()) tVal else fVal
        }
        return cond
    }

    private fun parseCoalesce(depth: Int): ExprVal {
        var left = parseOr(depth)
        while (peek().kind == TokKind.OP && peek().text == "??") {
            next()
            val right = parseOr(depth)
            left = if (dryRun) left else if (left.asText().isNotEmpty()) left else right
        }
        return left
    }

    private fun parseOr(depth: Int): ExprVal {
        var left = parseAnd(depth)
        while (peek().kind == TokKind.OP && peek().text == "||") {
            next()
            val right = parseAnd(depth)
            left = ExprVal.Bool(left.asBoolean() || right.asBoolean())
        }
        return left
    }

    private fun parseAnd(depth: Int): ExprVal {
        var left = parseComparison(depth)
        while (peek().kind == TokKind.OP && peek().text == "&&") {
            next()
            val right = parseComparison(depth)
            left = ExprVal.Bool(left.asBoolean() && right.asBoolean())
        }
        return left
    }

    private fun parseComparison(depth: Int): ExprVal {
        var left = parseAdditive(depth)
        while (peek().kind == TokKind.OP && peek().text in COMPARE_OPS) {
            val op = next().text
            val right = parseAdditive(depth)
            left = evalCompare(op, left, right)
        }
        return left
    }

    private fun parseAdditive(depth: Int): ExprVal {
        var left = parseMultiplicative(depth)
        while (peek().kind == TokKind.OP && peek().text in ADD_OPS) {
            val op = next().text
            val right = parseMultiplicative(depth)
            left = evalAddSub(op, left, right)
        }
        return left
    }

    private fun parseMultiplicative(depth: Int): ExprVal {
        var left = parseUnary(depth)
        while (peek().kind == TokKind.OP && peek().text in MUL_OPS) {
            val op = next().text
            val right = parseUnary(depth)
            val l = left.asDouble() ?: 0.0
            val r = right.asDouble() ?: 0.0
            left = when (op) {
                "*" -> ExprVal.Num(l * r)
                "/" -> ExprVal.Num(if (r == 0.0) 0.0 else l / r)
                else -> ExprVal.Num(if (r == 0.0) 0.0 else l % r)
            }
        }
        return left
    }

    private fun parseUnary(depth: Int): ExprVal {
        step(depth)
        val t = peek()
        if (t.kind == TokKind.OP && (t.text == "!" || t.text == "-" || t.text == "+")) {
            next()
            val v = parseUnary(depth + 1)
            return when (t.text) {
                "!" -> ExprVal.Bool(!v.asBoolean())
                "-" -> ExprVal.Num(-(v.asDouble() ?: 0.0))
                else -> ExprVal.Num(v.asDouble() ?: 0.0)
            }
        }
        return parsePrimary(depth)
    }

    private fun parsePrimary(depth: Int): ExprVal {
        val tok = next()
        return when (tok.kind) {
            TokKind.NUM -> ExprVal.Num(tok.text.toDoubleOrNull() ?: 0.0)
            TokKind.STR -> ExprVal.Str(tok.text)
            TokKind.BOOL -> ExprVal.Bool(tok.text == "true")
            TokKind.NULL -> ExprVal.Str("")
            TokKind.LPAREN -> {
                val inner = parseTernary(depth + 1)
                if (peek().kind != TokKind.RPAREN) throw ExprSyntaxException("括号未闭合")
                next()
                inner
            }
            TokKind.IDENT -> {
                if (peek().kind == TokKind.LPAREN) parseCall(tok.text, depth + 1)
                else if (dryRun) ExprVal.Str("") else resolveContextPath(tok.text, ctx)
            }
            else -> throw ExprSyntaxException("意外符号 '${tok.text}'")
        }
    }

    private fun parseCall(name: String, depth: Int): ExprVal {
        next() // '('
        val fn = DeclarativeExpressionBuiltins.builtins[name.lowercase(Locale.ROOT)]
            ?: throw ExprSyntaxException("未知函数 '$name'")
        val args = mutableListOf<ExprVal>()
        if (peek().kind != TokKind.RPAREN) {
            while (true) {
                args += parseTernary(depth + 1)
                if (peek().kind == TokKind.COMMA) next() else break
            }
        }
        if (peek().kind != TokKind.RPAREN) throw ExprSyntaxException("函数 $name 缺少右括号")
        next()
        return if (dryRun) ExprVal.Str("") else fn(args)
    }
}

private fun evalCompare(op: String, left: ExprVal, right: ExprVal): ExprVal = ExprVal.Bool(
    when (op) {
        "==" -> exprValuesEqual(left, right)
        "!=" -> !exprValuesEqual(left, right)
        ">" -> compareExprValues(left, right) > 0
        ">=" -> compareExprValues(left, right) >= 0
        "<" -> compareExprValues(left, right) < 0
        "<=" -> compareExprValues(left, right) <= 0
        "contains" -> left.asText().contains(right.asText(), ignoreCase = true)
        "startswith" -> left.asText().startsWith(right.asText(), ignoreCase = true)
        "endswith" -> left.asText().endsWith(right.asText(), ignoreCase = true)
        else -> false
    }
)

private fun evalAddSub(op: String, left: ExprVal, right: ExprVal): ExprVal {
    if (op == "-") return ExprVal.Num((left.asDouble() ?: 0.0) - (right.asDouble() ?: 0.0))
    val lNum = left.asDouble()
    val rNum = right.asDouble()
    return if (lNum != null && rNum != null) {
        ExprVal.Num(lNum + rNum)
    } else {
        val lText = left.asText()
        val rText = right.asText()
        if (lText.length + rText.length > MAX_EXPR_RESULT_CHARS) {
            throw ExprSyntaxException("表达式文本结果超过 $MAX_EXPR_RESULT_CHARS 字符上限")
        }
        ExprVal.Str(lText + rText)
    }
}

internal fun resolveContextPath(path: String, ctx: DeclarativeEvalContext): ExprVal {
    val parts = path.split('.', limit = 2)
    val root = parts[0]
    val rest = parts.getOrNull(1).orEmpty()
    val raw: String = when (root) {
        "props" -> ctx.props[rest].orEmpty()
        "storage" -> ctx.storage[rest].orEmpty()
        "host" -> resolveHostValue(rest, ctx)
        "data" -> resolveJsonPathText(ctx.data, rest)
        "item" -> resolveItemPathText(rest, ctx)
        else -> resolveScalarContextRoot(root, ctx)
    }
    return ExprVal.Str(raw)
}

private fun resolveHostValue(rest: String, ctx: DeclarativeEvalContext): String =
    if (rest.isNotEmpty() && ctx.hostLists.containsKey(rest) && !ctx.host.containsKey(rest)) {
        ctx.hostLists[rest].toString()
    } else {
        ctx.host[rest].orEmpty()
    }

private fun resolveItemPathText(rest: String, ctx: DeclarativeEvalContext): String =
    resolveJsonPathText(if (rest.isEmpty()) ctx.item else stepJsonPath(ctx.item, rest), "")

private fun resolveScalarContextRoot(root: String, ctx: DeclarativeEvalContext): String = when (root) {
    "input", "value" -> ctx.inputValue
    "index" -> if (ctx.index >= 0) ctx.index.toString() else "0"
    "index1" -> if (ctx.index >= 0) (ctx.index + 1).toString() else "1"
    "sourceIndex" -> (if (ctx.sourceIndex >= 0) ctx.sourceIndex else ctx.index).coerceAtLeast(0).toString()
    "props", "storage", "host", "data", "item" -> ""
    else -> root
}

internal fun resolveJsonPathText(root: JsonElement?, path: String): String {
    val el = if (path.isBlank()) root else stepJsonPath(root, path)
    return when (el) {
        is JsonPrimitive -> if (el.isString) el.content else el.toString()
        is JsonArray, is JsonObject -> el.toString()
        null -> ""
    }
}

internal fun stepJsonPath(root: JsonElement?, path: String): JsonElement? {
    if (root == null) return null
    if (path.isBlank()) return root
    var cursor: JsonElement? = root
    for (seg in path.split('.')) {
        cursor = when (cursor) {
            is JsonObject -> cursor[seg]
            is JsonArray -> seg.toIntOrNull()?.let { cursor.getOrNull(it) }
            else -> null
        }
        if (cursor == null) return null
    }
    return cursor
}
