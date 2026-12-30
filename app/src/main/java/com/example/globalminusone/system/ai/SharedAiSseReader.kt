package com.example.globalminusone.system.ai

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiTokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

private const val MAX_STREAM_CHARS = 2 * 1024 * 1024
private const val STREAM_EMIT_INTERVAL_MS = 80L

private class StreamToolBuilder(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())

private class SseEmitThrottle(var lastEmitMs: Long = 0L, var lastThinking: Boolean = false)

private class SseReadCounters(
    var validPayloads: Int = 0,
    var malformedPayloads: Int = 0,
    val throttle: SseEmitThrottle = SseEmitThrottle(),
    var usage: AiTokenUsage? = null,
    var finishReason: String? = null
)

internal fun extractReasoningText(obj: JsonObject): String =
    obj["reasoning_content"]?.jsonPrimitiveOrNull()?.contentOrNull
        ?: obj["reasoning"]?.jsonPrimitiveOrNull()?.contentOrNull
        ?: ""

internal fun extractToolCalls(arr: JsonArray?): List<AiToolCallChunk> = arr?.mapNotNull { el ->
    val obj = el as? JsonObject ?: return@mapNotNull null
    val fn = obj["function"] as? JsonObject ?: return@mapNotNull null
    val name = fn["name"]?.jsonPrimitiveOrNull()?.contentOrNull?.trim().orEmpty()
    if (name.isEmpty()) return@mapNotNull null
    val id = obj["id"]?.jsonPrimitiveOrNull()?.contentOrNull?.ifBlank { null } ?: "call_$name"
    val args = when (val a = fn["arguments"]) {
        is JsonPrimitive -> a.contentOrNull ?: "{}"
        is JsonObject -> a.toString()
        else -> "{}"
    }
    AiToolCallChunk(id = id, name = name, argumentsJson = args)
}.orEmpty()

internal fun readSseCompletion(
    inputStream: InputStream,
    json: Json,
    onDelta: (AiStreamDelta) -> Unit,
    isStillActive: () -> Boolean
): AiChatResponse {
    val parser = AiReasoningStreamParser()
    val toolBuilders = LinkedHashMap<Int, StreamToolBuilder>()
    val counters = SseReadCounters()
    var totalChars = 0
    BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
        var done = false
        var line = AiClientCompatPolicy.readBoundedSseLine(reader, MAX_STREAM_CHARS - totalChars)
        while (line != null && !done) {
            if (!isStillActive()) throw CancellationException("Streaming cancelled")
            totalChars += line.length + 1
            require(totalChars <= MAX_STREAM_CHARS) { "流式响应超出安全上限" }
            done = consumeSseLine(line, json, parser, toolBuilders, counters, onDelta)
            if (!done) line = AiClientCompatPolicy.readBoundedSseLine(reader, MAX_STREAM_CHARS - totalChars)
        }
        check(counters.validPayloads > 0 || counters.malformedPayloads == 0) {
            "流式响应解析失败（收到 ${counters.malformedPayloads} 条异常数据块）"
        }
        check(done || counters.finishReason != null) {
            if (counters.validPayloads > 0) {
                "流式响应中途意外中断（已收到 ${counters.validPayloads} 个分块，但未收到结束信号）"
            } else {
                "流式响应意外中断（未收到有效数据块）"
            }
        }
    }
    parser.flush()
    val finalReasoning = parser.currentReasoning().trim()
    val finalAnswer = parser.currentAnswer().trim()
    onDelta(AiStreamDelta(finalReasoning, finalAnswer, isThinking = false))
    return AiChatResponse(finalAnswer, buildStreamToolCalls(toolBuilders), "", finalReasoning, counters.usage)
}

private fun consumeSseLine(
    line: String,
    json: Json,
    parser: AiReasoningStreamParser,
    toolBuilders: LinkedHashMap<Int, StreamToolBuilder>,
    counters: SseReadCounters,
    onDelta: (AiStreamDelta) -> Unit
): Boolean {
    val payload = extractSseDataLine(line) ?: run {
        if (counters.validPayloads == 0) {
            if (looksLikeHtmlDocument(line)) {
                throw IllegalStateException("流式接口返回了 HTML 网页而非事件流，请检查接口地址或代理配置")
            }
            AiClientCompatPolicy.checkInitialSseErrorLine(line, json)
        }
        return false
    }
    if (payload == "[DONE]") return true
    if (applySsePayloadChunk(payload, json, parser, toolBuilders, counters)) {
        counters.validPayloads++
        emitThrottledSseDelta(parser, counters.throttle, onDelta)
    } else {
        counters.malformedPayloads++
    }
    return false
}

private fun emitThrottledSseDelta(
    parser: AiReasoningStreamParser,
    throttle: SseEmitThrottle,
    onDelta: (AiStreamDelta) -> Unit
) {
    val thinking = isStreamCurrentlyThinking(parser)
    val now = System.currentTimeMillis()
    if (thinking != throttle.lastThinking || now - throttle.lastEmitMs >= STREAM_EMIT_INTERVAL_MS) {
        throttle.lastThinking = thinking
        throttle.lastEmitMs = now
        onDelta(AiStreamDelta(parser.currentReasoning(), parser.currentAnswer(), thinking))
    }
}

private fun extractSseDataLine(line: String): String? {
    if (!line.startsWith("data:")) return null
    return line.removePrefix("data:").trim().takeIf { it.isNotEmpty() }
}

private fun isStreamCurrentlyThinking(parser: AiReasoningStreamParser): Boolean =
    parser.isInThinkTag() || (parser.currentReasoning().isNotEmpty() && parser.currentAnswer().isEmpty())

private fun buildStreamToolCalls(toolBuilders: LinkedHashMap<Int, StreamToolBuilder>): List<AiToolCallChunk> =
    toolBuilders.values.mapNotNull { tb ->
        val cleanName = tb.name.trim()
        if (cleanName.isEmpty()) null
        else AiToolCallChunk(tb.id.ifBlank { "call_$cleanName" }, cleanName, tb.args.toString().ifBlank { "{}" })
    }

private fun applySsePayloadChunk(
    data: String,
    json: Json,
    parser: AiReasoningStreamParser,
    toolBuilders: LinkedHashMap<Int, StreamToolBuilder>,
    counters: SseReadCounters
): Boolean {
    val root = runCatchingCancellable { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return false
    AiClientCompatPolicy.extractApiErrorMessage(root)?.let { throw IllegalStateException("模型接口错误：$it") }
    AiUsageParser.parseUsageFromJson(root)?.let { counters.usage = it }
    val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return true
    (choice["finish_reason"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.contentOrNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { counters.finishReason = it }
    val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject) ?: return true
    extractReasoningText(delta).takeIf { it.isNotEmpty() }?.let(parser::appendReasoning)
    (delta["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let(parser::appendContent)
    (delta["tool_calls"] as? JsonArray)?.forEachIndexed { idx, el ->
        (el as? JsonObject)?.let { appendToolCallDelta(it, idx, toolBuilders) }
    }
    return true
}

private fun appendToolCallDelta(
    tc: JsonObject,
    fallbackIdx: Int,
    toolBuilders: LinkedHashMap<Int, StreamToolBuilder>
) {
    val idx = (tc["index"] as? JsonPrimitive)?.intOrNull ?: fallbackIdx
    val b = toolBuilders.getOrPut(idx) { StreamToolBuilder() }
    (tc["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { b.id = it }
    val fn = tc["function"] as? JsonObject ?: return
    (fn["name"] as? JsonPrimitive)?.contentOrNull?.let { b.name += it }
    val argText = when (val args = fn["arguments"]) {
        is JsonPrimitive -> args.contentOrNull
        is JsonObject -> args.toString()
        else -> null
    }
    argText?.let { b.args.append(it) }
}

private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? = this as? JsonPrimitive

internal fun looksLikeHtmlDocument(raw: String): Boolean {
    val trimmed = raw.trimStart().lowercase(java.util.Locale.ROOT)
    return trimmed.startsWith("<!doctype html") ||
        trimmed.startsWith("<html") ||
        trimmed.startsWith("<head") ||
        trimmed.startsWith("<body")
}
