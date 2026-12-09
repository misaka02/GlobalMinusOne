package com.example.globalminusone.system.ai

import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiTokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.GeneralSecurityException
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume

data class AiToolCallChunk(val id: String, val name: String, val argumentsJson: String)

data class AiChatMessage(
    val role: String,
    val text: String = "",
    val imageBase64Jpeg: String? = null,
    val toolCalls: List<AiToolCallChunk> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val reasoningContent: String? = null
)

data class AiChatRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val messages: List<AiChatMessage>,
    val tools: JsonArray? = null,
    val temperature: Double = 0.2,
    val timeoutMs: Int = 90_000
)

data class AiChatResponse(
    val text: String, val toolCalls: List<AiToolCallChunk>, val rawBody: String,
    val reasoning: String = "", val usage: AiTokenUsage? = null
)

data class AiStreamDelta(val reasoning: String, val text: String, val isThinking: Boolean)

/**
 * Pure HttpURLConnection OpenAI-compatible client shared by Self-Agent, Screen Translation, and Vision OCR.
 * Supports dynamic `/models` discovery, native `tool_calls`, and multimodal base64 `image_url` payloads.
 */
internal object SharedAiLlmClient {
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchAvailableModels(
        baseUrl: String,
        apiKey: String,
        timeoutMs: Int = 12_000,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<List<String>> = withContext(ioDispatcher) {
        try {
            val endpoint = AiModelPoolPolicy.resolveModelsEndpoint(baseUrl)
            val parsed = AiModelPoolPolicy.validateEndpointForConnect(endpoint, resolver).getOrThrow()
            val raw = executeHttp(parsed, method = "GET", apiKey = apiKey, body = null, timeoutMs = timeoutMs).getOrThrow()
            Result.success(parseModelsResponse(raw))
        } catch (c: CancellationException) { throw c
        } catch (e: IOException) { Result.failure(e)
        } catch (e: IllegalStateException) { Result.failure(e)
        } catch (e: IllegalArgumentException) { Result.failure(e)
        } catch (e: SerializationException) { Result.failure(e) }
    }

    suspend fun chatCompletion(
        request: AiChatRequest,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<AiChatResponse> = withContext(ioDispatcher) {
        try {
            val endpoint = AiModelPoolPolicy.resolveChatCompletionsEndpoint(request.baseUrl)
            val parsed = AiModelPoolPolicy.validateEndpointForConnect(endpoint, resolver).getOrThrow()
            val payload = buildChatPayload(request, stream = false).toString()
            val raw = executeHttp(parsed, "POST", request.apiKey, payload, request.timeoutMs).getOrThrow()
            Result.success(parseChatResponse(raw))
        } catch (c: CancellationException) { throw c
        } catch (e: IOException) { Result.failure(e)
        } catch (e: IllegalStateException) { Result.failure(e)
        } catch (e: IllegalArgumentException) { Result.failure(e)
        } catch (e: SerializationException) { Result.failure(e) }
    }

    suspend fun chatCompletionStream(
        request: AiChatRequest,
        onDelta: (AiStreamDelta) -> Unit = {},
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<AiChatResponse> = withContext(ioDispatcher) {
        try {
            val endpoint = AiModelPoolPolicy.resolveChatCompletionsEndpoint(request.baseUrl)
            val parsed = AiModelPoolPolicy.validateEndpointForConnect(endpoint, resolver).getOrThrow()
            val tryUsage = AiClientCompatPolicy.shouldSendStreamOptions(request.baseUrl, request.model)
            val payload = buildChatPayload(request, stream = true, includeUsage = tryUsage).toString()
            val first = executeStreamingPost(parsed, request.apiKey, payload, request.timeoutMs, ioDispatcher, onDelta)
            if (tryUsage && first.isFailure && AiClientCompatPolicy.shouldRetryWithoutStreamOptions(first.exceptionOrNull())) {
                val noOpt = buildChatPayload(request, stream = true, includeUsage = false).toString()
                executeStreamingPost(parsed, request.apiKey, noOpt, request.timeoutMs, ioDispatcher, onDelta)
                    .onSuccess { AiClientCompatPolicy.markStreamOptionsUnsupported(request.baseUrl, request.model) }
            } else first
        } catch (c: CancellationException) { throw c
        } catch (e: IOException) { Result.failure(e)
        } catch (e: IllegalStateException) { Result.failure(e)
        } catch (e: IllegalArgumentException) { Result.failure(e)
        } catch (e: SerializationException) { Result.failure(e) }
    }

    internal fun parseModelsResponse(rawBody: String): List<String> {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val data = root["data"]?.jsonArray ?: root["models"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            when (el) {
                is JsonObject -> el["id"]?.jsonPrimitive?.contentOrNull ?: el["name"]?.jsonPrimitive?.contentOrNull
                is JsonPrimitive -> el.contentOrNull
                else -> null
            }?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct().sorted()
    }

    internal fun buildChatPayload(
        request: AiChatRequest, stream: Boolean = false, includeUsage: Boolean = false
    ): JsonObject = buildJsonObject {
        put("model", request.model)
        put("temperature", request.temperature)
        if (stream) { put("stream", true); if (includeUsage) put("stream_options", AiUsageParser.STREAM_OPTIONS_INCLUDE_USAGE) }
        put("messages", buildJsonArray { request.messages.forEach { add(encodeMessage(it, request.model)) } })
        request.tools?.takeIf { it.isNotEmpty() }?.let { put("tools", it) }
    }

    private fun encodeMessage(msg: AiChatMessage, model: String): JsonObject = buildJsonObject {
        put("role", msg.role)
        msg.toolCallId?.let { put("tool_call_id", it) }
        msg.toolName?.let { put("name", it) }
        if (!msg.imageBase64Jpeg.isNullOrBlank() && msg.role == "user") {
            put("content", buildJsonArray {
                if (msg.text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", msg.text) })
                add(buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,${msg.imageBase64Jpeg}") })
                })
            })
        } else {
            put("content", msg.text)
        }
        if (msg.role == "assistant") {
            AiClientCompatPolicy.sanitizeReasoningContentForRequest(model, msg.reasoningContent, msg.toolCalls.isNotEmpty())?.let {
                put("reasoning_content", it)
            }
        }
        if (msg.toolCalls.isNotEmpty()) {
            put("tool_calls", buildJsonArray {
                msg.toolCalls.forEach { tc ->
                    add(buildJsonObject {
                        put("id", tc.id)
                        put("type", "function")
                        put("function", buildJsonObject { put("name", tc.name); put("arguments", tc.argumentsJson) })
                    })
                }
            })
        }
    }

    internal fun parseChatResponse(rawBody: String): AiChatResponse {
        val root = json.parseToJsonElement(rawBody).jsonObject
        AiClientCompatPolicy.extractApiErrorMessage(root)?.let { throw IllegalStateException("模型接口错误：$it") }
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return AiChatResponse("", emptyList(), rawBody)
        val message = choice["message"]?.jsonObject ?: return AiChatResponse("", emptyList(), rawBody)
        val rawText = when (val c = message["content"]) {
            is JsonPrimitive -> c.contentOrNull.orEmpty()
            is JsonArray -> c.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("\n")
            else -> ""
        }
        val explicitReasoning = extractReasoningText(message)
        val (reasoning, cleanText) = AiReasoningStreamParser.splitStaticReasoningAndAnswer(rawText, explicitReasoning)
        val calls = extractToolCalls(message["tool_calls"]?.jsonArray)
        return AiChatResponse(cleanText, calls, rawBody, reasoning, AiUsageParser.parseUsageFromJson(root))
    }

    internal fun parseSseResponseForTest(rawSse: String): AiChatResponse =
        readSseCompletion(rawSse.byteInputStream(Charsets.UTF_8), json, {}) { true }

    private suspend fun executeStreamingPost(
        parsedUrl: URL,
        apiKey: String,
        body: String,
        timeoutMs: Int,
        ioDispatcher: CoroutineDispatcher,
        onDelta: (AiStreamDelta) -> Unit
    ): Result<AiChatResponse> {
        val connRef = AtomicReference<HttpURLConnection?>(null)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                val activeConn = connRef.getAndSet(null)
                if (activeConn != null) {
                    runCatching { ioDispatcher.dispatch(EmptyCoroutineContext, Runnable { runCatching { activeConn.disconnect() } }) }
                        .onFailure { runCatching { activeConn.disconnect() } }
                }
            }
            ioDispatcher.dispatch(EmptyCoroutineContext, Runnable {
                val res = executeStreamingBlocking(
                    parsedUrl, apiKey, body, timeoutMs, connRef, onDelta
                ) { cont.isActive }
                if (cont.isActive) cont.resume(res)
            })
        }
    }

    private fun executeStreamingBlocking(
        parsedUrl: URL,
        apiKey: String,
        body: String,
        timeoutMs: Int,
        connRef: AtomicReference<HttpURLConnection?>,
        onDelta: (AiStreamDelta) -> Unit,
        isStillActive: () -> Boolean
    ): Result<AiChatResponse> = try {
        val conn = openHttpConnection(
            parsedUrl, "POST", apiKey, timeoutMs,
            accept = "text/event-stream, application/json", hasBody = true
        )
        connRef.set(conn)
        if (!isStillActive()) throw CancellationException("Streaming cancelled")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = readBoundedUtf8(conn.errorStream)
            Result.failure(IllegalStateException("HTTP $code: ${err.take(220)}"))
        } else {
            val ctype = conn.contentType.orEmpty().lowercase(Locale.ROOT)
            val stream = conn.inputStream
            if (!ctype.contains("text/event-stream")) {
                val parsed = parseChatResponse(readBoundedUtf8(stream))
                onDelta(AiStreamDelta(parsed.reasoning, parsed.text, isThinking = false))
                Result.success(parsed)
            } else {
                Result.success(readSseCompletion(stream, json, onDelta, isStillActive))
            }
        }
    } catch (e: IOException) {
        Result.failure(e)
    } catch (e: SecurityException) {
        Result.failure(e)
    } catch (e: GeneralSecurityException) {
        Result.failure(e)
    } catch (e: IllegalArgumentException) {
        Result.failure(e)
    } catch (e: CancellationException) {
        Result.failure(e)
    } catch (e: SerializationException) {
        Result.failure(e)
    } catch (e: IllegalStateException) {
        Result.failure(e)
    } finally {
        runCatching { connRef.getAndSet(null)?.disconnect() }
    }

    private fun openHttpConnection(
        parsedUrl: URL,
        method: String,
        apiKey: String,
        timeoutMs: Int,
        accept: String,
        hasBody: Boolean
    ): HttpURLConnection = (parsedUrl.openConnection() as HttpURLConnection).apply {
        requestMethod = method
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = timeoutMs
        setRequestProperty("Accept", accept)
        if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
        if (hasBody) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
    }

    private fun executeHttp(
        parsedUrl: URL,
        method: String,
        apiKey: String,
        body: String?,
        timeoutMs: Int
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openHttpConnection(parsedUrl, method, apiKey, timeoutMs, "application/json", body != null)
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = readBoundedUtf8(stream)
            if (code !in 200..299) Result.failure(IllegalStateException("HTTP $code: ${text.take(220)}"))
            else Result.success(text)
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: SecurityException) {
            Result.failure(e)
        } catch (e: GeneralSecurityException) {
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream?): String = stream?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            require(out.size() + n <= MAX_RESPONSE_BYTES) { "响应体积超过 2 MiB 安全限制" }
            out.write(buf, 0, n)
        }
        out.toString("UTF-8")
    }.orEmpty()
}

private const val MAX_STREAM_CHARS = 2 * 1024 * 1024
private const val STREAM_EMIT_INTERVAL_MS = 80L

private class StreamToolBuilder(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())

private fun extractReasoningText(obj: JsonObject): String =
    obj["reasoning_content"]?.jsonPrimitive?.contentOrNull
        ?: obj["reasoning"]?.jsonPrimitive?.contentOrNull
        ?: ""

private fun extractToolCalls(arr: JsonArray?): List<AiToolCallChunk> = arr?.mapNotNull { el ->
    val obj = el as? JsonObject ?: return@mapNotNull null
    val fn = obj["function"]?.jsonObject ?: return@mapNotNull null
    val name = fn["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    if (name.isEmpty()) return@mapNotNull null
    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "call_$name"
    val args = when (val a = fn["arguments"]) {
        is JsonPrimitive -> a.contentOrNull ?: "{}"
        is JsonObject -> a.toString()
        else -> "{}"
    }
    AiToolCallChunk(id = id, name = name, argumentsJson = args)
}.orEmpty()

private class SseEmitThrottle(var lastEmitMs: Long = 0L, var lastThinking: Boolean = false)

private class SseReadCounters(
    var validPayloads: Int = 0, var malformedPayloads: Int = 0,
    val throttle: SseEmitThrottle = SseEmitThrottle(), var usage: AiTokenUsage? = null
)

private fun readSseCompletion(
    inputStream: java.io.InputStream,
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
    }
    check(counters.validPayloads > 0 || counters.malformedPayloads == 0) {
        "流式响应解析失败（收到 ${counters.malformedPayloads} 条异常数据块）"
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
        if (counters.validPayloads == 0) AiClientCompatPolicy.checkInitialSseErrorLine(line, json)
        return false
    }
    if (payload == "[DONE]") return true
    if (applySsePayloadChunk(payload, json, parser, toolBuilders) { counters.usage = it }) {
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
    onUsage: (AiTokenUsage) -> Unit
): Boolean {
    val root = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return false
    AiClientCompatPolicy.extractApiErrorMessage(root)?.let { throw IllegalStateException("模型接口错误：$it") }
    AiUsageParser.parseUsageFromJson(root)?.let(onUsage)
    val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return true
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
