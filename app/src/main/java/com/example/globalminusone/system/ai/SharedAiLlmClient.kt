package com.example.globalminusone.system.ai

import com.example.globalminusone.data.ai.AiModelPoolPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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

data class AiToolCallChunk(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AiChatMessage(
    val role: String,
    val text: String = "",
    val imageBase64Jpeg: String? = null,
    val toolCalls: List<AiToolCallChunk> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null
)

data class AiChatRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val messages: List<AiChatMessage>,
    val tools: JsonArray? = null,
    val temperature: Double = 0.2,
    val timeoutMs: Int = 35_000
)

data class AiChatResponse(
    val text: String,
    val toolCalls: List<AiToolCallChunk>,
    val rawBody: String
)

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
        } catch (c: CancellationException) {
            throw c
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: SerializationException) {
            Result.failure(e)
        }
    }

    suspend fun chatCompletion(
        request: AiChatRequest,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<AiChatResponse> = withContext(ioDispatcher) {
        try {
            val endpoint = AiModelPoolPolicy.resolveChatCompletionsEndpoint(request.baseUrl)
            val parsed = AiModelPoolPolicy.validateEndpointForConnect(endpoint, resolver).getOrThrow()
            val payload = buildChatPayload(request).toString()
            val raw = executeHttp(parsed, "POST", request.apiKey, payload, request.timeoutMs).getOrThrow()
            Result.success(parseChatResponse(raw))
        } catch (c: CancellationException) {
            throw c
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: SerializationException) {
            Result.failure(e)
        }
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

    internal fun buildChatPayload(request: AiChatRequest): JsonObject = buildJsonObject {
        put("model", request.model)
        put("temperature", request.temperature)
        put("messages", buildJsonArray { request.messages.forEach { add(encodeMessage(it)) } })
        request.tools?.takeIf { it.isNotEmpty() }?.let { put("tools", it) }
    }

    private fun encodeMessage(msg: AiChatMessage): JsonObject = buildJsonObject {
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
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return AiChatResponse("", emptyList(), rawBody)
        val message = choice["message"]?.jsonObject ?: return AiChatResponse("", emptyList(), rawBody)
        val rawText = when (val c = message["content"]) {
            is JsonPrimitive -> c.contentOrNull.orEmpty()
            is JsonArray -> c.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("\n")
            else -> ""
        }
        val cleanText = stripReasoningTags(rawText)
        val calls = message["tool_calls"]?.jsonArray?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val fn = obj["function"]?.jsonObject ?: return@mapNotNull null
            val name = fn["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "call_${name}"
            val args = when (val a = fn["arguments"]) {
                is JsonPrimitive -> a.contentOrNull ?: "{}"
                is JsonObject -> a.toString()
                else -> "{}"
            }
            AiToolCallChunk(id = id, name = name, argumentsJson = args)
        }.orEmpty()
        return AiChatResponse(text = cleanText, toolCalls = calls, rawBody = rawBody)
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
            conn = (parsedUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
            }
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

    private fun stripReasoningTags(raw: String): String =
        raw.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
}
