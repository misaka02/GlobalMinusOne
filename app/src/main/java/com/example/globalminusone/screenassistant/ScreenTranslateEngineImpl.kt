package com.example.globalminusone.screenassistant

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.security.ScreenAssistantSecretStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * Multi-engine screen text translation (Offline Lexicon, Bilibili Index-Translate,
 * OpenAI-compatible LLMs, and Edge/Google/MyMemory/Libre web translators).
 */
internal object ScreenTranslateEngineImpl {
    private const val TAG = "ScreenTranslateEngine"
    private const val EDGE_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Edg/128.0.0.0"

    @Volatile
    private var cachedEdgeToken: String = ""

    @Volatile
    private var cachedEdgeTokenAtMs: Long = 0L

    internal val providerCooldowns = TraditionalProviderCooldowns()

    private val edgeTokenMutex = Mutex()

    suspend fun translateBlocks(
        context: Context,
        blocks: List<ScreenTextBlock>,
        config: ScreenAssistantConfig
    ): Result<ScreenTranslationOutput> = withContext(Dispatchers.IO) {
        if (blocks.isEmpty()) return@withContext Result.success(ScreenTranslationOutput(emptyList()))
        val targetLang = config.targetLanguage.ifBlank { "zh-CN" }
        val targetIndices = blocks.indices.filter { ScreenAssistantPolicy.needsTranslation(blocks[it].text, targetLang) }
        if (targetIndices.isEmpty()) {
            return@withContext Result.success(ScreenTranslationOutput(blocks.map { it.copy(translatedText = it.text) }))
        }

        val subset = targetIndices.map { blocks[it] }
        val partial: Result<ScreenTranslationOutput> = when (config.translateEngine) {
            ScreenTranslateEngine.OFFLINE_LEXICON -> {
                val map = ScreenAssistantAttachmentManager.loadActiveLexiconMap(context, config.activeLexiconId)
                if (map.isEmpty()) {
                    Result.failure(IllegalStateException("尚未下载或导入离线词库，请到“全局识屏与翻译”设置中下载或导入词典包"))
                } else {
                    val out = ScreenAssistantPolicy.translateWithLexicon(subset.map { it.text }, map)
                    val mapped = subset.mapIndexed { i, b -> b.copy(translatedText = out.getOrElse(i) { b.text }) }
                    Result.success(ScreenTranslationOutput(mapped))
                }
            }
            ScreenTranslateEngine.BILIBILI_INDEX -> translateViaOpenAiChatEndpoint(
                subset,
                TranslateEndpointSpec(
                    context,
                    AiProviderProfile("bilibili_index_builtin", "B站公益翻译", ScreenAssistantPolicy.BILIBILI_INDEX_BASE_URL),
                    "${ScreenAssistantPolicy.BILIBILI_INDEX_BASE_URL}/chat/completions",
                    ScreenAssistantPolicy.BILIBILI_INDEX_MODEL,
                    "index", targetLang, 0.0, true, 30_000,
                    "B站公益翻译并发受限，请稍后重试或切换传统免费引擎"
                )
            )
            ScreenTranslateEngine.LLM_API -> translateViaLlm(context, subset, config, targetLang)
            ScreenTranslateEngine.TRADITIONAL_FREE -> translateViaTraditional(subset, config, targetLang)
        }
        finalizeMergedTranslation(blocks, targetIndices, partial, config, targetLang)
    }

    internal fun finalizeMergedTranslation(
        blocks: List<ScreenTextBlock>,
        targetIndices: List<Int>,
        partial: Result<ScreenTranslationOutput>,
        config: ScreenAssistantConfig,
        targetLang: String,
        onFailureLog: (String) -> Unit = { msg ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "TRANSLATE_FAIL", msg)
        }
    ): Result<ScreenTranslationOutput> {
        val mergedResult = partial.fold(
            onSuccess = { output ->
                runCatchingCancellable {
                    val byIdx = HashMap<Int, String>(targetIndices.size)
                    targetIndices.forEachIndexed { pos, origIdx ->
                        byIdx[origIdx] = output.blocks.getOrNull(pos)?.translatedText?.takeIf { it.isNotBlank() }
                            ?: blocks[origIdx].text
                    }
                    val merged = blocks.mapIndexed { idx, orig -> orig.copy(translatedText = byIdx[idx] ?: orig.text) }
                    check(!ScreenAssistantPolicy.hasOnlyUntranslatedOutput(merged, targetLang)) {
                        if (config.translateEngine == ScreenTranslateEngine.OFFLINE_LEXICON) {
                            "离线词库未匹配到译文"
                        } else {
                            "当前翻译引擎未返回有效译文"
                        }
                    }
                    ScreenTranslationOutput(merged, output.partialWarning)
                }
            },
            onFailure = { err ->
                if (err is CancellationException) throw err
                if (err is Error) throw err
                Result.failure(err)
            }
        )
        return mergedResult.onFailure { err ->
            onFailureLog(err.message ?: "翻译失败")
        }
    }

    private suspend fun translateViaLlm(
        context: Context,
        blocks: List<ScreenTextBlock>,
        config: ScreenAssistantConfig,
        targetLang: String
    ): Result<ScreenTranslationOutput> {
        val poolTarget = AiModelPoolStore.resolveCredentialedTarget(context, AiUsageSlot.TRANSLATE, config)
            ?.takeIf { (target, key) ->
                key.isNotBlank() ||
                    ScreenAssistantPolicy.isBilibiliIndexEndpoint(target.profile.baseUrl) ||
                    AiModelPoolPolicy.isLocalHostUrl(target.profile.baseUrl)
            }
        val baseUrl = (poolTarget?.first?.profile?.baseUrl ?: config.llmBaseUrl).trim().trimEnd('/').ifBlank { "https://api.openai.com/v1" }
        val isBilibili = ScreenAssistantPolicy.isBilibiliIndexEndpoint(baseUrl)
        val rawKey = poolTarget?.second ?: ScreenAssistantSecretStore.getLlmApiKey(context)
        val apiKey = if (isBilibili && rawKey.isBlank()) "index" else rawKey
        if (apiKey.isBlank() && !AiModelPoolPolicy.isLocalHostUrl(baseUrl)) {
            return Result.failure(IllegalStateException("尚未配置翻译大模型 API Key"))
        }
        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        val model = (poolTarget?.first?.model ?: config.llmModel).ifBlank {
            if (isBilibili) ScreenAssistantPolicy.BILIBILI_INDEX_MODEL else "gpt-4o-mini"
        }
        return translateViaOpenAiChatEndpoint(
            blocks,
            TranslateEndpointSpec(
                context, poolTarget?.first?.profile, endpoint, model, apiKey, targetLang,
                if (isBilibili) 0.0 else 0.2, isBilibili, if (isBilibili) 30_000 else 25_000,
                if (isBilibili) "B站公益翻译并发受限，请稍后重试或切换引擎" else "大模型 API 请求受限或额度不足，请稍后重试"
            )
        )
    }

    private class TranslateEndpointSpec(
        val context: Context, val profile: AiProviderProfile?, val endpoint: String, val model: String,
        val apiKey: String, val targetLanguage: String, val temperature: Double,
        val disableThinking: Boolean, val timeoutMs: Int, val rateLimitHint: String
    )

    private suspend fun translateViaOpenAiChatEndpoint(
        blocks: List<ScreenTextBlock>,
        spec: TranslateEndpointSpec
    ): Result<ScreenTranslationOutput> = withContext(Dispatchers.IO) {
        val langDesc = when {
            spec.targetLanguage.equals("zh-TW", true) || spec.targetLanguage.contains("Hant", true) -> "Traditional Chinese"
            spec.targetLanguage.startsWith("zh", true) -> "Simplified Chinese"
            else -> spec.targetLanguage
        }
        val sysPrompt = "Translate each numbered text value naturally into $langDesc keeping concise UI tone. " +
            "Return ONLY a JSON object mapping string index keys to translated strings, e.g. {\"0\":\"...\",\"1\":\"...\"}."

        val outcome = translateLlmBatchesConcurrently(blocks, batchSize = 24) { batch ->
            translateOpenAiBatch(batch, sysPrompt, spec)
        }
        if (outcome.succeededBatches == 0) {
            return@withContext Result.failure(outcome.firstError ?: IllegalStateException("大模型翻译失败"))
        }
        val warning = buildLlmPartialWarning(outcome, blocks.size)
        if (warning != null) {
            AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "TRANSLATE_PARTIAL", warning)
        }
        Result.success(ScreenTranslationOutput(outcome.blocks, warning))
    }

    private suspend fun translateOpenAiBatch(
        batch: List<ScreenTextBlock>,
        sysPrompt: String,
        spec: TranslateEndpointSpec
    ): Result<List<ScreenTextBlock>> {
        val itemsPayload = buildJsonObject { batch.forEachIndexed { idx, b -> put(idx.toString(), b.text) } }
        val req = buildJsonObject {
            put("model", spec.model); put("temperature", spec.temperature)
            if (spec.disableThinking) put("chat_template_kwargs", buildJsonObject { put("enable_thinking", false) })
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", sysPrompt) })
                add(buildJsonObject { put("role", "user"); put("content", itemsPayload.toString()) })
            })
        }
        val postRes = ScreenOcrCoordinator.postJsonWithAuthCancellable(
            spec.endpoint, spec.apiKey, req.toString(), spec.timeoutMs
        )
        return mapOpenAiBatchResponse(
            postResult = postRes,
            batch = batch,
            rateLimitHint = spec.rateLimitHint
        ) { body, rawContent ->
            val usage = AiUsageParser.parseOrEstimateFromRawJson(body, "$sysPrompt\n$itemsPayload", rawContent)
            AiUsageStatsStore.recordUsage(spec.context, AiUsageSlot.TRANSLATE, spec.profile, spec.model, usage)
        }
    }

    internal fun mapOpenAiBatchResponse(
        postResult: Result<String>,
        batch: List<ScreenTextBlock>,
        rateLimitHint: String,
        recordUsage: (body: String, rawContent: String) -> Unit
    ): Result<List<ScreenTextBlock>> {
        val parsed = postResult.fold(
            onSuccess = { body ->
                runCatchingCancellable { parseOpenAiBatchBody(body, batch, recordUsage) }
            },
            onFailure = { err ->
                rethrowFatalOrCancellation(err)
                Result.failure(err)
            }
        )
        return parsed.fold(
            onSuccess = { Result.success(it) },
            onFailure = { err ->
                rethrowFatalOrCancellation(err)
                Result.failure(mapOpenAiRateLimitError(err, rateLimitHint))
            }
        )
    }

    private fun rethrowFatalOrCancellation(err: Throwable) {
        if (err is CancellationException) throw err
        if (err is Error) throw err
    }

    private fun parseOpenAiBatchBody(
        body: String,
        batch: List<ScreenTextBlock>,
        recordUsage: (body: String, rawContent: String) -> Unit
    ): List<ScreenTextBlock> {
        val rawContent = ScreenOcrCoordinator.extractOpenAiContent(body)
        runCatchingCancellable {
            recordUsage(body, rawContent)
        }.onFailure { statsErr ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OCR,
                "TRANSLATE_USAGE_STATS_FAIL",
                statsErr.message ?: statsErr.javaClass.simpleName
            )
        }
        val stripped = ScreenAssistantPolicy.stripThinkingTags(rawContent)
        val mapping = ScreenAssistantPolicy.parseBatchTranslationJson(stripped, batch.size)
        if (mapping.isEmpty()) {
            val plainSingle = batch.size == 1 &&
                stripped.isNotBlank() &&
                !stripped.startsWith("{") &&
                !stripped.startsWith("[")
            if (plainSingle) {
                return listOf(batch[0].copy(translatedText = stripped.removeSurrounding("```").trim()))
            }
            error("大模型返回格式异常，未能解析译文映射")
        }
        return batch.mapIndexed { idx, b -> b.copy(translatedText = mapping[idx]?.takeIf { it.isNotBlank() }) }
    }

    private fun mapOpenAiRateLimitError(err: Throwable, rateLimitHint: String): Throwable {
        val msg = err.message.orEmpty()
        return if (msg.startsWith("HTTP 429") || msg.contains("rate limit", true)) {
            IllegalStateException("$rateLimitHint ($msg)", err)
        } else {
            err
        }
    }

    private data class TraditionalAttempt(
        val immediate: ScreenTranslationOutput? = null,
        val fallback: ScreenTranslationOutput? = null,
        val error: Throwable? = null
    )

    private suspend fun attemptTraditionalProvider(
        provider: TraditionalTranslateProvider,
        texts: List<String>,
        blocks: List<ScreenTextBlock>,
        config: ScreenAssistantConfig,
        targetLang: String
    ): TraditionalAttempt {
        val attempt = runCatchingCancellable {
            runProvider(provider, texts, targetLang, config.traditionalCustomUrl.trim())
        }
        if (attempt.isFailure) {
            val err = attempt.exceptionOrNull()
            if (isRateLimitError(err)) {
                providerCooldowns.markRateLimited(provider, (err as? TranslateHttpStatusException)?.retryAfterMs)
            }
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OCR,
                "TRANSLATE_PROVIDER_FAIL",
                "$provider: ${err?.message ?: err?.javaClass?.simpleName ?: "unknown"}"
            )
            return TraditionalAttempt(error = err)
        }
        val res = attempt.getOrThrow()
        val outList = res.items.toMutableList()
        val fallbackTimedOut = fallbackUntranslated(provider, texts, outList, targetLang)
        val warning = if (res.timedOut || fallbackTimedOut) "部分文本翻译超时，已保留原文" else null
        val mapped = blocks.mapIndexed { i, b -> b.copy(translatedText = outList.getOrElse(i) { b.text }) }
        val output = ScreenTranslationOutput(mapped, warning)
        val anyChanged = texts.indices.any { !texts[it].trim().equals(outList.getOrElse(it) { texts[it] }.trim(), true) }
        val acceptDirectly = anyChanged ||
            texts.none { ScreenAssistantPolicy.needsTranslation(it, targetLang) } ||
            config.traditionalProvider != TraditionalTranslateProvider.AUTO
        return if (acceptDirectly) {
            TraditionalAttempt(immediate = output)
        } else {
            TraditionalAttempt(fallback = output, error = IllegalStateException("$provider 返回原文未译，尝试下一引擎"))
        }
    }

    private fun resolveTraditionalProviders(config: ScreenAssistantConfig): List<TraditionalTranslateProvider> =
        if (config.traditionalProvider == TraditionalTranslateProvider.AUTO) {
            listOf(TraditionalTranslateProvider.BING_WEB, TraditionalTranslateProvider.GOOGLE_WEB, TraditionalTranslateProvider.MY_MEMORY)
        } else {
            listOf(config.traditionalProvider)
        }

    private suspend fun translateViaTraditional(
        blocks: List<ScreenTextBlock>,
        config: ScreenAssistantConfig,
        targetLang: String
    ): Result<ScreenTranslationOutput> {
        val texts = blocks.map { it.text }
        val order = resolveTraditionalProviders(config)
        val activeProviders = order.filterNot { providerCooldowns.isCoolingDown(it) }
        if (activeProviders.isEmpty()) {
            return Result.failure(IllegalStateException("传统翻译接口均处于限流或网络冷却期，请稍后重试或切换引擎"))
        }
        var lastError: Throwable? = null
        var bestFallback: ScreenTranslationOutput? = null
        for (provider in activeProviders) {
            currentCoroutineContext().ensureActive()
            val res = attemptTraditionalProvider(provider, texts, blocks, config, targetLang)
            res.immediate?.let { return Result.success(it) }
            bestFallback = res.fallback ?: bestFallback
            lastError = res.error ?: lastError
        }
        bestFallback?.let { return Result.success(it) }
        return Result.failure(lastError ?: IllegalStateException("传统翻译接口暂不可用，请检查网络或切换大模型 API"))
    }

    private suspend fun runProvider(
        provider: TraditionalTranslateProvider,
        texts: List<String>,
        targetLang: String,
        customUrl: String
    ): DelimitedBatchResult = when (provider) {
        TraditionalTranslateProvider.BING_WEB ->
            DelimitedBatchResult(batchTranslateViaEdgeArray(texts, resolveMicrosoftTargetLang(targetLang), targetLang), false)
        TraditionalTranslateProvider.GOOGLE_WEB ->
            batchTranslateViaDelimited(texts, targetLang) { q, sl -> callGoogleWebTranslate(q, targetLang, sl) }
        TraditionalTranslateProvider.MY_MEMORY ->
            batchTranslateViaDelimited(texts, targetLang, 8, 420) { q, _ -> callMyMemoryWebTranslate(q, targetLang) }
        TraditionalTranslateProvider.CUSTOM_LIBRE -> {
            validateApiEndpointForConnect(customUrl).getOrThrow()
            batchTranslateViaDelimited(texts, targetLang, 8, 1200) { q, _ ->
                callLibreWebTranslate(customUrl, q, targetLang)
            }
        }
        TraditionalTranslateProvider.AUTO -> DelimitedBatchResult(texts, false)
    }

    private fun pickFallbackProvider(primary: TraditionalTranslateProvider): TraditionalTranslateProvider? =
        listOf(
            TraditionalTranslateProvider.GOOGLE_WEB,
            TraditionalTranslateProvider.MY_MEMORY,
            TraditionalTranslateProvider.BING_WEB
        ).firstOrNull { it != primary && !providerCooldowns.isCoolingDown(it) }

    private suspend fun fallbackUntranslated(
        primary: TraditionalTranslateProvider,
        texts: List<String>,
        outList: MutableList<String>,
        targetLang: String
    ): Boolean {
        val missingIdx = texts.indices.filter { ScreenAssistantPolicy.isLikelyForeignUntranslated(texts[it], outList.getOrElse(it) { texts[it] }, targetLang) }
        if (missingIdx.isEmpty()) return false
        val fallbackProvider = pickFallbackProvider(primary) ?: return false
        val missing = missingIdx.map { texts[it] }
        val repaired = runCatchingCancellable { runProvider(fallbackProvider, missing, targetLang, "") }
            .onFailure { err ->
                if (isRateLimitError(err)) {
                    providerCooldowns.markRateLimited(fallbackProvider, (err as? TranslateHttpStatusException)?.retryAfterMs)
                }
            }.getOrNull() ?: return false
        missingIdx.forEachIndexed { pos, origIdx ->
            val cand = repaired.items.getOrNull(pos)
            if (!cand.isNullOrBlank() && !cand.trim().equals(texts[origIdx].trim(), true)) outList[origIdx] = cand
        }
        return repaired.timedOut
    }

    private fun detectBatchExplicitSourceLang(batch: List<String>, targetLang: String): String? {
        if (batch.isEmpty()) return null
        if (targetLang.startsWith("zh", true) && batch.any { t -> t.any { it.code in 0x4E00..0x9FFF } }) return null
        val langs = batch.map { ScreenAssistantPolicy.inferMyMemorySourceLang(it, targetLang) }.distinct()
        return langs.singleOrNull()?.takeUnless { it.equals(targetLang.substringBefore('-'), true) }
    }

    private suspend fun batchTranslateViaEdgeArray(texts: List<String>, bingTo: String, targetLang: String): List<String> {
        val out = ArrayList<String>(texts.size)
        for (batch in chunkTextsByLimits(texts, maxCount = 24, maxChars = 2600, overheadPerItem = 0)) {
            currentCoroutineContext().ensureActive()
            val explicitFrom = detectBatchExplicitSourceLang(batch, targetLang).orEmpty()
            val resolved = callMicrosoftEdgeBatch(batch, bingTo, explicitFrom).toMutableList()
            if (explicitFrom.isEmpty()) {
                val missedByLang = LinkedHashMap<String, MutableList<Int>>()
                for (i in batch.indices) {
                    if (ScreenAssistantPolicy.isLikelyForeignUntranslated(batch[i], resolved[i], targetLang)) {
                        missedByLang.getOrPut(ScreenAssistantPolicy.inferMyMemorySourceLang(batch[i], targetLang)) { ArrayList() }.add(i)
                    }
                }
                for ((srcLang, idxs) in missedByLang) {
                    currentCoroutineContext().ensureActive()
                    val slice = idxs.take(24)
                    val retry = runCatchingCancellable {
                        callMicrosoftEdgeBatch(slice.map { batch[it] }, bingTo, srcLang)
                    }.getOrNull()
                    if (retry != null) slice.forEachIndexed { p, orig -> retry.getOrNull(p)?.takeIf { it.isNotBlank() }?.let { resolved[orig] = it } }
                }
            }
            out.addAll(resolved)
        }
        return out
    }

    internal suspend fun batchTranslateViaDelimited(
        texts: List<String>,
        targetLang: String,
        maxChunkSize: Int = 14,
        maxChunkChars: Int = 1500,
        fallbackMaxConcurrency: Int = FALLBACK_ITEM_CONCURRENCY,
        fallbackBudgetMs: Long = FALLBACK_TOTAL_BUDGET_MS,
        singleCall: suspend (text: String, sourceLang: String) -> String
    ): DelimitedBatchResult {
        val out = ArrayList<String>(texts.size)
        val fallbackBudget = FallbackRequestBudget(fallbackBudgetMs)
        var anyTimedOut = false
        for (chunk in chunkTextsByLimits(texts, maxChunkSize, maxChunkChars, overheadPerItem = 12)) {
            currentCoroutineContext().ensureActive()
            val explicitFrom = detectBatchExplicitSourceLang(chunk, targetLang) ?: "auto"
            val joined = chunk.mapIndexed { i, txt -> "||G$i|| ${txt.replace("\n", " ")}" }.joinToString("\n")
            val parsed = ScreenAssistantPolicy.splitDelimitedBatch(singleCall(joined, explicitFrom), chunk)
            if (parsed != null) {
                val fixed = parsed.toMutableList()
                val missedIdx = chunk.indices.filter {
                    ScreenAssistantPolicy.isLikelyForeignUntranslated(chunk[it], fixed[it], targetLang)
                }
                if (missedIdx.isNotEmpty()) {
                    val repair = translateChunkWithRequestBudget(
                        missedIdx.map { chunk[it] }, fallbackMaxConcurrency, fallbackBudget
                    ) { single ->
                        singleCall(single, ScreenAssistantPolicy.inferMyMemorySourceLang(single, targetLang))
                    }
                    missedIdx.forEachIndexed { pos, origIdx ->
                        repair.items.getOrNull(pos)?.takeIf { it.isNotBlank() }?.let { fixed[origIdx] = it }
                    }
                    if (repair.timedOut) anyTimedOut = true
                }
                out.addAll(fixed)
            } else {
                val fallback = translateChunkWithRequestBudget(chunk, fallbackMaxConcurrency, fallbackBudget) { single ->
                    singleCall(single, ScreenAssistantPolicy.inferMyMemorySourceLang(single, targetLang))
                }
                if (fallback.timedOut) anyTimedOut = true
                out.addAll(fallback.items)
            }
        }
        return DelimitedBatchResult(out, anyTimedOut)
    }

    private suspend fun callGoogleWebTranslate(text: String, targetLang: String, sourceLang: String = "auto"): String {
        if (providerCooldowns.isCoolingDown(TraditionalTranslateProvider.GOOGLE_WEB)) {
            error("Google translate temporarily cooling down")
        }
        val sl = if (sourceLang.isBlank() || sourceLang == "auto") "auto" else sourceLang
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=" +
            "${urlEncodeUtf8(sl)}&tl=${urlEncodeUtf8(targetLang)}&dt=t&q=${urlEncodeUtf8(text)}"
        val resp = try {
            executeCancellableHttpRequest(url, "GET", mapOf("User-Agent" to "Mozilla/5.0"), connectMs = 2500, readMs = 4000)
        } catch (err: IOException) {
            providerCooldowns.markUnreachable(TraditionalTranslateProvider.GOOGLE_WEB)
            throw err
        }
        return parseGoogleWebTranslateResponse(resp.body, text)
    }

    internal fun parseGoogleWebTranslateResponse(rawBody: String, fallbackOriginal: String): String {
        val root = runCatchingCancellable { translateWireJson.parseToJsonElement(rawBody) }.getOrNull() as? JsonArray
            ?: throw IllegalStateException("Google 翻译返回非 JSON 数组")
        val sentences = root.getOrNull(0) as? JsonArray
            ?: throw IllegalStateException("Google 翻译响应缺少译文段落")
        return buildString {
            for (el in sentences) {
                (el as? JsonArray)?.getOrNull(0)?.jsonPrimitive?.contentOrNull?.let(::append)
            }
        }.ifBlank { fallbackOriginal }
    }

    private fun resolveMicrosoftTargetLang(targetLang: String): String = when {
        targetLang.equals("zh-TW", true) || targetLang.contains("Hant", true) -> "zh-Hant"
        targetLang.startsWith("zh", true) -> "zh-Hans"
        else -> targetLang
    }

    private suspend fun fetchEdgeTranslatorJwt(): String {
        val now = System.currentTimeMillis()
        cachedEdgeToken.takeIf { it.isNotBlank() && now - cachedEdgeTokenAtMs < 8 * 60_000L }?.let { return it }
        return edgeTokenMutex.withLock {
            val freshNow = System.currentTimeMillis()
            cachedEdgeToken.takeIf { it.isNotBlank() && freshNow - cachedEdgeTokenAtMs < 8 * 60_000L }?.let { return@withLock it }
            val resp = executeCancellableHttpRequest(
                "https://edge.microsoft.com/translate/auth", "GET", mapOf("User-Agent" to EDGE_UA), connectMs = 6000, readMs = 7000
            )
            val jwt = resp.body.trim().also { require(it.isNotBlank()) { "Edge auth empty token" } }
            cachedEdgeToken = jwt
            cachedEdgeTokenAtMs = System.currentTimeMillis()
            jwt
        }
    }

    private suspend fun callMicrosoftEdgeBatch(texts: List<String>, bingTo: String, fromLang: String = ""): List<String> {
        if (texts.isEmpty()) return emptyList()
        var jwt = fetchEdgeTranslatorJwt()
        repeat(2) { attempt ->
            val fromParam = if (fromLang.isBlank() || fromLang == "auto") "" else urlEncodeUtf8(fromLang)
            val url = "https://api-edge.cognitive.microsofttranslator.com/translate" +
                "?from=$fromParam&to=${urlEncodeUtf8(bingTo)}&api-version=3.0&includeSentenceLength=true"
            val bodyJson = buildJsonArray { texts.forEach { t -> add(buildJsonObject { put("Text", t) }) } }.toString()
            val resp = executeCancellableHttpRequest(
                url, "POST",
                mapOf("Authorization" to "Bearer $jwt", "Content-Type" to "application/json; charset=UTF-8", "User-Agent" to EDGE_UA),
                bodyJson, connectMs = 7000, readMs = 10000, acceptNon2xx = true
            )
            if (resp.code == 401 && attempt == 0) { cachedEdgeToken = ""; jwt = fetchEdgeTranslatorJwt(); return@repeat }
            if (resp.code !in 200..299) {
                throw TranslateHttpStatusException(resp.code, resp.retryAfterMs, "Edge HTTP ${resp.code}")
            }
            return parseMicrosoftEdgeBatchResponse(resp.body, texts)
        }
        error("Edge translate retries exhausted")
    }

    internal fun parseMicrosoftEdgeBatchResponse(rawBody: String, originals: List<String>): List<String> {
        val arr = runCatchingCancellable { translateWireJson.parseToJsonElement(rawBody) }.getOrNull() as? JsonArray
            ?: throw IllegalStateException("Edge 翻译返回非 JSON 数组")
        return originals.mapIndexed { idx, orig ->
            val itemObj = arr.getOrNull(idx) as? JsonObject
            val translations = itemObj?.get("translations") as? JsonArray
            val firstObj = translations?.firstOrNull() as? JsonObject
            firstObj?.get("text")?.jsonPrimitive?.contentOrNull?.ifBlank { orig } ?: orig
        }
    }
}
