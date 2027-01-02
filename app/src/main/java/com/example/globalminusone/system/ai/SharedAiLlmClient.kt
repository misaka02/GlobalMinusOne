package com.example.globalminusone.system.ai

import com.example.globalminusone.core.async.CancellableHttpDisconnect
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiGenerationParams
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.GeneralSecurityException
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
    val timeoutMs: Int = 90_000,
    val generationParams: AiGenerationParams = AiGenerationParams()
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
    ): Result<List<String>> = fetchAvailableModelsWithMetadata(baseUrl, apiKey, "接口", timeoutMs, ioDispatcher, resolver)
        .map { it.models }

    suspend fun fetchAvailableModelsWithMetadata(
        baseUrl: String,
        apiKey: String,
        providerLabel: String = "接口",
        timeoutMs: Int = 12_000,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<AiFetchedModelsResult> = withContext(ioDispatcher) {
        try {
            val endpoint = AiModelPoolPolicy.resolveModelsEndpoint(baseUrl)
            val parsed = AiModelPoolPolicy.validateEndpointForConnect(endpoint, resolver).getOrThrow()
            val raw = executeHttp(parsed, method = "GET", apiKey = apiKey, body = null, timeoutMs = timeoutMs, ioDispatcher = ioDispatcher)
                .getOrThrow()
            Result.success(parseModelsWithMetadata(raw, providerLabel))
        } catch (c: CancellationException) { throw c
        } catch (e: IOException) { Result.failure(e)
        } catch (e: SecurityException) { Result.failure(e)
        } catch (e: GeneralSecurityException) { Result.failure(e)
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
            executeWithCompatRetry(request) { flags ->
                val payload = buildChatPayload(request, stream = false, flags = flags).toString()
                executeHttp(parsed, "POST", request.apiKey, payload, request.timeoutMs, ioDispatcher).map(::parseChatResponse)
            }
        } catch (c: CancellationException) { throw c
        } catch (e: IOException) { Result.failure(e)
        } catch (e: SecurityException) { Result.failure(e)
        } catch (e: GeneralSecurityException) { Result.failure(e)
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
            executeWithCompatRetry(request) { flags ->
                val payload = buildChatPayload(request, stream = true, includeUsage = flags.sendStreamOptions, flags = flags).toString()
                executeStreamingPost(parsed, request.apiKey, payload, request.timeoutMs, ioDispatcher, onDelta)
            }
        } catch (c: CancellationException) { throw c
        } catch (e: IOException) { Result.failure(e)
        } catch (e: SecurityException) { Result.failure(e)
        } catch (e: GeneralSecurityException) { Result.failure(e)
        } catch (e: IllegalStateException) { Result.failure(e)
        } catch (e: IllegalArgumentException) { Result.failure(e)
        } catch (e: SerializationException) { Result.failure(e) }
    }

    internal suspend fun executeWithCompatRetry(
        request: AiChatRequest,
        attempt: suspend (AiRequestCompatFlags) -> Result<AiChatResponse>
    ): Result<AiChatResponse> {
        val hasExplicitTemp = request.generationParams.sanitized().temperature != null
        var flags = AiClientCompatPolicy.resolveCompatFlags(request.baseUrl, request.model).let {
            if (hasExplicitTemp) it.copy(sendTemperature = true) else it
        }
        val droppedKinds = ArrayList<AiRejectedParamKind>(3)
        var lastResult: Result<AiChatResponse>? = null
        repeat(MAX_COMPAT_ATTEMPTS) { attemptIndex ->
            val res = attempt(flags)
            if (res.isSuccess) {
                droppedKinds.forEach { AiClientCompatPolicy.markParamUnsupported(request.baseUrl, request.model, it) }
                return res
            }
            lastResult = res
            if (attemptIndex == MAX_COMPAT_ATTEMPTS - 1) return res
            val rejected = AiClientCompatPolicy.detectRejectedParamKind(res.exceptionOrNull()) ?: return res
            val nextFlags = applyRejectedParamFallback(flags, rejected, hasExplicitTemp) ?: return res
            droppedKinds += rejected
            flags = nextFlags
        }
        return lastResult ?: Result.failure(IllegalStateException("模型请求未执行"))
    }

    private const val MAX_COMPAT_ATTEMPTS = 4

    internal fun parseModelsResponse(rawBody: String): List<String> = parseModelsWithMetadata(rawBody).models

    internal fun buildChatPayload(
        request: AiChatRequest,
        stream: Boolean = false,
        includeUsage: Boolean = false,
        flags: AiRequestCompatFlags = AiRequestCompatFlags(
            sendStreamOptions = includeUsage,
            useMaxCompletionTokens = prefersMaxCompletionTokens(request.model)
        )
    ): JsonObject = buildJsonObject {
        put("model", request.model)
        appendGenerationParamsToPayload(request.baseUrl, request.model, request.temperature, request.generationParams, flags)
        if (stream) {
            put("stream", true)
            if (includeUsage && flags.sendStreamOptions) put("stream_options", AiUsageParser.STREAM_OPTIONS_INCLUDE_USAGE)
        }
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

    private suspend fun <T> executeCancellableHttp(
        ioDispatcher: CoroutineDispatcher,
        block: (connRef: AtomicReference<HttpURLConnection?>, isStillActive: () -> Boolean) -> Result<T>
    ): Result<T> {
        val connRef = AtomicReference<HttpURLConnection?>(null)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                val activeConn = connRef.getAndSet(null) ?: return@invokeOnCancellation
                CancellableHttpDisconnect.disconnectAsync(activeConn)
            }
            val task = Runnable { deliverCancellableHttpOutcome(cont, connRef, block) }
            if (ioDispatcher.isDispatchNeeded(EmptyCoroutineContext)) {
                ioDispatcher.dispatch(EmptyCoroutineContext, task)
            } else {
                task.run()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun <T> deliverCancellableHttpOutcome(
        cont: kotlinx.coroutines.CancellableContinuation<Result<T>>,
        connRef: AtomicReference<HttpURLConnection?>,
        block: (connRef: AtomicReference<HttpURLConnection?>, isStillActive: () -> Boolean) -> Result<T>
    ) {
        try {
            val res = block(connRef) { cont.isActive }
            if (cont.isActive) cont.resume(res)
        } catch (c: CancellationException) {
            if (cont.isActive) cont.cancel(c)
        } catch (err: Throwable) {
            // Bridge fatal Errors and unexpected Throwables back to the suspended caller coroutine
            // instead of leaving suspendCancellableCoroutine hung on the IO worker thread.
            if (cont.isActive) cont.resumeWithException(err)
        }
    }

    private fun <T> runBlockingHttpCall(
        connRef: AtomicReference<HttpURLConnection?>,
        isStillActive: () -> Boolean,
        cancelLabel: String,
        body: () -> Result<T>
    ): Result<T> = try {
        body()
    } catch (c: CancellationException) {
        throw c
    } catch (e: IOException) {
        if (!isStillActive()) throw CancellationException(cancelLabel, e)
        Result.failure(e)
    } catch (e: SecurityException) {
        Result.failure(e)
    } catch (e: GeneralSecurityException) {
        Result.failure(e)
    } catch (e: IllegalArgumentException) {
        Result.failure(e)
    } catch (e: SerializationException) {
        Result.failure(e)
    } catch (e: IllegalStateException) {
        Result.failure(e)
    } finally {
        runCatchingCancellable { connRef.getAndSet(null)?.disconnect() }
    }

    private suspend fun executeStreamingPost(
        parsedUrl: URL,
        apiKey: String,
        body: String,
        timeoutMs: Int,
        ioDispatcher: CoroutineDispatcher,
        onDelta: (AiStreamDelta) -> Unit
    ): Result<AiChatResponse> = executeCancellableHttp(ioDispatcher) { connRef, isStillActive ->
        executeStreamingBlocking(parsedUrl, apiKey, body, timeoutMs, connRef, onDelta, isStillActive)
    }

    private fun executeStreamingBlocking(
        parsedUrl: URL,
        apiKey: String,
        body: String,
        timeoutMs: Int,
        connRef: AtomicReference<HttpURLConnection?>,
        onDelta: (AiStreamDelta) -> Unit,
        isStillActive: () -> Boolean
    ): Result<AiChatResponse> = runBlockingHttpCall(connRef, isStillActive, "Streaming cancelled") {
        val conn = openHttpConnection(
            parsedUrl, "POST", apiKey, timeoutMs,
            accept = "text/event-stream, application/json", hasBody = true
        )
        connRef.set(conn)
        if (!isStillActive()) throw CancellationException("Streaming cancelled")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val ctype = conn.contentType.orEmpty()
        if (code !in 200..299) {
            Result.failure(classifyAiHttpFailure(code, readBoundedUtf8(conn.errorStream), ctype))
        } else {
            val stream = conn.inputStream
            if (!ctype.lowercase(Locale.ROOT).contains("text/event-stream")) {
                val raw = readBoundedUtf8(stream)
                ensureJsonBodyNotHtml(raw, ctype)
                val parsed = parseChatResponse(raw)
                onDelta(AiStreamDelta(parsed.reasoning, parsed.text, isThinking = false))
                Result.success(parsed)
            } else {
                Result.success(readSseCompletion(stream, json, onDelta, isStillActive))
            }
        }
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

    private suspend fun executeHttp(
        parsedUrl: URL,
        method: String,
        apiKey: String,
        body: String?,
        timeoutMs: Int,
        ioDispatcher: CoroutineDispatcher
    ): Result<String> = executeCancellableHttp(ioDispatcher) { connRef, isStillActive ->
        executeHttpBlocking(parsedUrl, method, apiKey, body, timeoutMs, connRef, isStillActive)
    }

    private fun executeHttpBlocking(
        parsedUrl: URL,
        method: String,
        apiKey: String,
        body: String?,
        timeoutMs: Int,
        connRef: AtomicReference<HttpURLConnection?>,
        isStillActive: () -> Boolean
    ): Result<String> = runBlockingHttpCall(connRef, isStillActive, "HTTP request cancelled") {
        val conn = openHttpConnection(parsedUrl, method, apiKey, timeoutMs, "application/json", body != null)
        connRef.set(conn)
        if (!isStillActive()) throw CancellationException("HTTP request cancelled")
        if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val ctype = conn.contentType.orEmpty()
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = readBoundedUtf8(stream)
        if (code !in 200..299) {
            Result.failure(classifyAiHttpFailure(code, text, ctype))
        } else {
            ensureJsonBodyNotHtml(text, ctype)
            Result.success(text)
        }
    }

    internal fun classifyAiHttpFailure(
        code: Int,
        rawBody: String,
        contentType: String? = null
    ): IllegalStateException {
        val statusHint = aiHttpStatusHint(code)
        val detail = extractHttpFailureDetail(rawBody.trim(), contentType)
        val bodyPart = when {
            statusHint.isNotEmpty() && detail.isNotEmpty() -> "$statusHint（$detail）"
            statusHint.isNotEmpty() -> statusHint
            else -> detail
        }
        return IllegalStateException("HTTP $code: $bodyPart")
    }

    private fun aiHttpStatusHint(code: Int): String = when (code) {
        401 -> "鉴权失败，请检查 API Key"
        403 -> "拒绝访问，请检查权限或地区/代理限制"
        404 -> "接口路径或模型不存在"
        429 -> "请求过于频繁或额度不足"
        in 500..599 -> "服务端暂时不可用"
        else -> ""
    }

    private fun extractHttpFailureDetail(cleanBody: String, contentType: String?): String {
        val isHtml = contentType?.contains("text/html", ignoreCase = true) == true || looksLikeHtmlDocument(cleanBody)
        if (isHtml) {
            val title = extractHtmlTitle(cleanBody)
            return if (title.isNotEmpty()) "代理/网关返回 HTML 错误页（$title）" else "代理/网关返回 HTML 错误页"
        }
        if (cleanBody.startsWith("{")) {
            val apiErr = runCatchingCancellable {
                val obj = json.parseToJsonElement(cleanBody) as? JsonObject
                obj?.let { AiClientCompatPolicy.extractApiErrorMessage(it) }
            }.getOrNull()
            if (apiErr != null) return apiErr
        }
        return cleanBody.take(220)
    }

    internal fun ensureJsonBodyNotHtml(rawBody: String, contentType: String? = null) {
        val trimmed = rawBody.trimStart()
        val isHtml = contentType?.contains("text/html", ignoreCase = true) == true || looksLikeHtmlDocument(trimmed)
        if (isHtml) {
            val title = extractHtmlTitle(trimmed)
            val suffix = if (title.isNotEmpty()) "（$title）" else ""
            throw IllegalStateException("接口返回了 HTML 网页而非 JSON$suffix，请检查接口地址、代理或认证配置")
        }
    }

    private fun extractHtmlTitle(html: String): String {
        val match = HTML_TITLE_REGEX.find(html) ?: return ""
        return match.groupValues[1].replace(Regex("\\s+"), " ").trim().take(80)
    }

    private val HTML_TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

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
