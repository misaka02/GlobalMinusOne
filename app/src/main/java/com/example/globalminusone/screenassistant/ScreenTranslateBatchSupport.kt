package com.example.globalminusone.screenassistant

import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val LLM_BATCH_CONCURRENCY = 2
internal const val FALLBACK_ITEM_CONCURRENCY = 3
internal const val FALLBACK_TOTAL_BUDGET_MS = 12_000L

internal data class ScreenTranslationOutput(
    val blocks: List<ScreenTextBlock>,
    val partialWarning: String? = null
)

internal data class DelimitedBatchResult(
    val items: List<String>,
    val timedOut: Boolean
)

internal data class HttpTextResponse(
    val code: Int,
    val body: String,
    val retryAfterMs: Long? = null
)

internal class TranslateHttpStatusException(
    val statusCode: Int,
    val retryAfterMs: Long?,
    message: String
) : IllegalStateException(message)

internal fun parseRetryAfterMs(header: String?): Long? {
    val secs = header?.trim()?.toLongOrNull() ?: return null
    if (secs <= 0L) return null
    return (secs * 1000L).coerceIn(15_000L, 300_000L)
}

internal fun isRateLimitError(error: Throwable?): Boolean {
    if (error is TranslateHttpStatusException && error.statusCode == 429) return true
    return error?.message?.contains("HTTP 429", ignoreCase = true) == true
}

internal class TraditionalProviderCooldowns(private val clockMs: () -> Long = System::currentTimeMillis) {
    private val cooldownUntilMs = ConcurrentHashMap<TraditionalTranslateProvider, Long>()

    fun isCoolingDown(provider: TraditionalTranslateProvider): Boolean =
        clockMs() < (cooldownUntilMs[provider] ?: 0L)

    fun markRateLimited(provider: TraditionalTranslateProvider, retryAfterMs: Long? = null) {
        val duration = (retryAfterMs ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS).coerceIn(15_000L, 300_000L)
        recordCooldown(provider, duration)
    }

    fun markUnreachable(provider: TraditionalTranslateProvider, durationMs: Long = UNREACHABLE_COOLDOWN_MS) {
        recordCooldown(provider, durationMs.coerceAtLeast(1_000L))
    }

    fun clear(provider: TraditionalTranslateProvider? = null) {
        if (provider == null) cooldownUntilMs.clear() else cooldownUntilMs.remove(provider)
    }

    private fun recordCooldown(provider: TraditionalTranslateProvider, durationMs: Long) {
        val targetUntil = clockMs() + durationMs
        cooldownUntilMs.merge(provider, targetUntil) { prev, next -> maxOf(prev, next) }
    }

    companion object {
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 60_000L
        const val UNREACHABLE_COOLDOWN_MS = 180_000L
    }
}

private val translateHttpThreadSeq = AtomicInteger(1)
private val translateHttpExecutor = Executors.newCachedThreadPool { task ->
    Thread(task, "GmoTranslateHttp-${translateHttpThreadSeq.getAndIncrement()}").apply { isDaemon = true }
}

internal suspend fun executeCancellableHttpRequest(
    url: String,
    method: String,
    headers: Map<String, String>,
    body: String? = null,
    connectMs: Int,
    readMs: Int,
    acceptNon2xx: Boolean = false,
    connectionOpener: ((URL) -> HttpURLConnection)? = null
): HttpTextResponse {
    currentCoroutineContext().ensureActive()
    return suspendCancellableCoroutine { cont ->
        val activeConn = AtomicReference<HttpURLConnection?>(null)
        val cancelled = AtomicBoolean(false)
        cont.invokeOnCancellation {
            cancelled.set(true)
            activeConn.getAndSet(null)?.let { conn -> runCatchingCancellable { conn.disconnect() } }
        }
        CancellableTranslateHttpClient.dispatch(cont, activeConn, cancelled) {
            CancellableTranslateHttpClient.executeBlocking(
                url, method, headers, body, connectMs, readMs, acceptNon2xx, connectionOpener, activeConn, cancelled
            )
        }
    }
}

private object CancellableTranslateHttpClient {
    fun dispatch(
        cont: kotlinx.coroutines.CancellableContinuation<HttpTextResponse>,
        activeConn: AtomicReference<HttpURLConnection?>,
        cancelled: AtomicBoolean,
        block: () -> HttpTextResponse
    ) {
        try {
            translateHttpExecutor.execute { runForContinuation(cont, cancelled, block) }
        } catch (rejected: RejectedExecutionException) {
            activeConn.set(null)
            if (cont.isActive && !cancelled.get()) cont.resumeWithException(rejected)
        }
    }

    private fun runForContinuation(
        cont: kotlinx.coroutines.CancellableContinuation<HttpTextResponse>,
        cancelled: AtomicBoolean,
        block: () -> HttpTextResponse
    ) {
        if (cancelled.get() || !cont.isActive) return
        val res = runCatchingCancellable(block)
        if (!cont.isActive || cancelled.get()) return
        res.fold(
            onSuccess = { cont.resume(it) },
            onFailure = { cont.resumeWithException(it) }
        )
    }

    fun executeBlocking(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        connectMs: Int,
        readMs: Int,
        acceptNon2xx: Boolean,
        connectionOpener: ((URL) -> HttpURLConnection)?,
        activeConn: AtomicReference<HttpURLConnection?>,
        cancelled: AtomicBoolean
    ): HttpTextResponse {
        val parsedUrl = URL(url)
        val conn = (connectionOpener?.invoke(parsedUrl) ?: parsedUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = connectMs
            readTimeout = readMs
            doOutput = body != null
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        activeConn.set(conn)
        if (cancelled.get()) {
            activeConn.getAndSet(null)?.let { runCatchingCancellable { it.disconnect() } }
            throw CancellationException("HTTP request cancelled")
        }
        return try {
            body?.let { conn.outputStream.use { out -> out.write(it.toByteArray(Charsets.UTF_8)) } }
            if (cancelled.get()) throw CancellationException("HTTP request cancelled")
            val code = conn.responseCode
            val retryAfterMs = parseRetryAfterMs(conn.getHeaderField("Retry-After"))
            if (!acceptNon2xx && code !in 200..299) {
                throw TranslateHttpStatusException(code, retryAfterMs, "HTTP $code ($url)")
            }
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            HttpTextResponse(code, readText(stream, cancelled), retryAfterMs)
        } finally {
            activeConn.set(null)
            runCatchingCancellable { conn.disconnect() }
        }
    }

    private fun readText(stream: java.io.InputStream, cancelled: AtomicBoolean): String = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            if (cancelled.get()) throw CancellationException("HTTP request cancelled")
            val n = input.read(buf)
            if (n < 0) break
            total += n
            require(total <= 2 * 1024 * 1024) { "翻译响应体积超过 2 MiB 安全上限" }
            out.write(buf, 0, n)
        }
        out.toString(Charsets.UTF_8.name())
    }
}

internal data class LlmBatchTranslateOutcome(
    val blocks: List<ScreenTextBlock>,
    val succeededBatches: Int,
    val failedBatches: Int,
    val firstError: Throwable?,
    val missingItems: Int = 0
)

internal fun buildLlmPartialWarning(outcome: LlmBatchTranslateOutcome, totalItems: Int): String? {
    if (outcome.failedBatches > 0) {
        val total = outcome.succeededBatches + outcome.failedBatches
        return "部分批次翻译失败（已保留 ${outcome.succeededBatches}/$total 批译文）"
    }
    if (outcome.missingItems > 0) {
        val kept = (totalItems - outcome.missingItems).coerceAtLeast(0)
        return "部分条目未返回译文（已保留 $kept/$totalItems 条译文）"
    }
    return null
}

internal val translateWireJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun urlEncodeUtf8(value: String): String = URLEncoder.encode(value, "UTF-8")

internal fun chunkTextsByLimits(
    texts: List<String>,
    maxCount: Int,
    maxChars: Int,
    overheadPerItem: Int
): List<List<String>> {
    val chunks = ArrayList<List<String>>()
    var cur = ArrayList<String>()
    var chars = 0
    for (t in texts) {
        if (cur.isNotEmpty() && (cur.size >= maxCount || chars + t.length > maxChars)) {
            chunks += cur; cur = ArrayList(); chars = 0
        }
        cur += t; chars += t.length + overheadPerItem
    }
    if (cur.isNotEmpty()) chunks += cur
    return chunks
}

internal suspend fun callMyMemoryWebTranslate(text: String, targetLang: String): String {
    val src = ScreenAssistantPolicy.inferMyMemorySourceLang(text, targetLang)
    val tgt = if (targetLang.equals("zh", true) || targetLang.equals("zh-CN", true)) "zh-CN" else targetLang
    if (src.equals(tgt, true)) return text
    val bounded = text.take(480)
    val url = "https://api.mymemory.translated.net/get?q=${urlEncodeUtf8(bounded)}&langpair=$src|$tgt"
    val resp = executeCancellableHttpRequest(url, "GET", emptyMap(), connectMs = 8000, readMs = 10000)
    return parseMyMemoryResponse(resp.body, text)
}

internal fun parseMyMemoryResponse(rawBody: String, fallbackOriginal: String): String {
    val root = runCatchingCancellable { translateWireJson.parseToJsonElement(rawBody) }.getOrNull() as? JsonObject
        ?: throw IllegalStateException("MyMemory 翻译返回非 JSON 对象")
    val statusVal = root["responseStatus"]?.jsonPrimitive?.intOrNull
        ?: root["responseStatus"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
    val details = root["responseDetails"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val translated = (root["responseData"] as? JsonObject)
        ?.get("translatedText")?.jsonPrimitive?.contentOrNull.orEmpty()
    val rateLimited = statusVal == 429 ||
        details.contains("MYMEMORY WARNING", ignoreCase = true) ||
        translated.contains("MYMEMORY WARNING", ignoreCase = true)
    if (rateLimited) {
        throw TranslateHttpStatusException(429, null, "MyMemory 免费额度受限")
    }
    return translated.ifBlank { fallbackOriginal }
}

internal suspend fun callLibreWebTranslate(endpoint: String, text: String, targetLang: String): String {
    val tgt = if (targetLang.startsWith("zh")) "zh" else targetLang
    val payload = buildJsonObject {
        put("q", text)
        put("source", "auto")
        put("target", tgt)
        put("format", "text")
    }
    val body = ScreenOcrCoordinator.postJsonWithAuthCancellable(
        endpoint, "", payload.toString(), timeoutMs = 10_000
    ).getOrThrow()
    return parseLibreTranslateResponse(body, text)
}

internal fun parseLibreTranslateResponse(rawBody: String, fallbackOriginal: String): String {
    val obj = runCatchingCancellable { translateWireJson.parseToJsonElement(rawBody) }.getOrNull() as? JsonObject
        ?: throw IllegalStateException("LibreTranslate 返回非 JSON 对象")
    return obj["translatedText"]?.jsonPrimitive?.contentOrNull
        ?: obj["translation"]?.jsonPrimitive?.contentOrNull
        ?: fallbackOriginal
}

internal data class BoundedFallbackOutcome(
    val items: List<String>,
    val timedOut: Boolean
)

internal class FallbackRequestBudget(totalBudgetMs: Long = FALLBACK_TOTAL_BUDGET_MS) {
    private var remainingMs: Long = totalBudgetMs.coerceAtLeast(1L)

    fun remainingBudgetMs(): Long = remainingMs

    fun consumeElapsed(elapsedMs: Long, timedOut: Boolean) {
        remainingMs = if (timedOut) 0L else (remainingMs - elapsedMs.coerceAtLeast(1L)).coerceAtLeast(0L)
    }
}

internal suspend fun translateChunkWithRequestBudget(
    chunk: List<String>,
    maxConcurrency: Int,
    budget: FallbackRequestBudget,
    translateSingle: suspend (String) -> String
): BoundedFallbackOutcome {
    val rem = budget.remainingBudgetMs()
    if (rem <= 0L) return BoundedFallbackOutcome(chunk, timedOut = true)
    val t0 = System.nanoTime()
    val outcome = translateItemsWithBoundedFallback(chunk, maxConcurrency, rem, translateSingle)
    budget.consumeElapsed((System.nanoTime() - t0) / 1_000_000L, outcome.timedOut)
    return outcome
}

/**
 * Translates text block chunks concurrently up to [maxConcurrency] while preserving input order
 * and retaining already-translated chunks if another chunk fails.
 */
internal suspend fun translateLlmBatchesConcurrently(
    blocks: List<ScreenTextBlock>,
    batchSize: Int = 24,
    maxConcurrency: Int = LLM_BATCH_CONCURRENCY,
    translateBatch: suspend (List<ScreenTextBlock>) -> Result<List<ScreenTextBlock>>
): LlmBatchTranslateOutcome {
    if (blocks.isEmpty()) return LlmBatchTranslateOutcome(emptyList(), 0, 0, null)
    val batches = blocks.chunked(batchSize.coerceAtLeast(1))
    val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    val outcomes = coroutineScope {
        batches.map { batch ->
            async {
                semaphore.withPermit {
                    runCatchingCancellable { translateBatch(batch) }
                        .getOrElse { Result.failure(it) }
                }
            }
        }.awaitAll()
    }
    return mergeLlmBatchOutcomes(blocks.size, batches, outcomes)
}

private fun mergeLlmBatchOutcomes(
    totalCount: Int,
    batches: List<List<ScreenTextBlock>>,
    outcomes: List<Result<List<ScreenTextBlock>>>
): LlmBatchTranslateOutcome {
    val merged = ArrayList<ScreenTextBlock>(totalCount)
    var succeeded = 0
    var failed = 0
    var missingItems = 0
    var firstError: Throwable? = null
    outcomes.forEachIndexed { idx, res ->
        val origBatch = batches[idx]
        val translated = res.getOrNull()
        if (translated != null) {
            succeeded++
            origBatch.forEachIndexed { pos, b ->
                val item = translated.getOrNull(pos)
                if (item == null || item.translatedText.isNullOrBlank()) missingItems++
                merged.add(item ?: b)
            }
        } else {
            failed++
            if (firstError == null) firstError = res.exceptionOrNull()
            merged.addAll(origBatch)
        }
    }
    return LlmBatchTranslateOutcome(merged, succeeded, failed, firstError, missingItems)
}

/**
 * Fallback per-item translator capped by [maxConcurrency] and bounded by [totalBudgetMs].
 * Any item that fails or misses the time budget retains its original text.
 */
internal suspend fun translateItemsWithBoundedFallback(
    items: List<String>,
    maxConcurrency: Int = FALLBACK_ITEM_CONCURRENCY,
    totalBudgetMs: Long = FALLBACK_TOTAL_BUDGET_MS,
    translateSingle: suspend (String) -> String
): BoundedFallbackOutcome {
    if (items.isEmpty()) return BoundedFallbackOutcome(emptyList(), timedOut = false)
    val results = items.toMutableList()
    val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    val completed = withTimeoutOrNull(totalBudgetMs.coerceAtLeast(1L)) {
        coroutineScope {
            items.mapIndexed { idx, item ->
                async {
                    semaphore.withPermit {
                        translateSingleFallback(item, translateSingle)?.let { results[idx] = it }
                    }
                }
            }.awaitAll()
        }
        true
    }
    return BoundedFallbackOutcome(results.toList(), timedOut = completed == null)
}

private suspend fun translateSingleFallback(
    item: String,
    translateSingle: suspend (String) -> String
): String? = runCatchingCancellable { translateSingle(item) }
    .getOrNull()
    ?.takeIf { it.isNotBlank() }
