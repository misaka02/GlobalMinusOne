package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentAttachedCaptureSummary
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolCall
import com.example.globalminusone.data.agent.AgentToolExecutionTrace
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.ai.AiCostResult
import com.example.globalminusone.data.ai.AiGenerationParams
import com.example.globalminusone.data.ai.AiPriceConfidence
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.resolveEffectiveCapabilities
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiStreamDelta
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File

internal typealias AgentStreamExecutor = suspend (AiChatRequest, (AiStreamDelta) -> Unit) -> Result<AiChatResponse>

internal class AgentStreamConfig(
    val context: Context?,
    val repo: MinusOneRepository,
    val privacy: AgentPrivacySettings,
    val profile: AiProviderProfile,
    val model: String,
    val apiKey: String,
    val latestUserText: String,
    val attachment: CapturedScreenAttachment?,
    val customCardFilesDir: File? = null,
    val readToolExecutor: ((String, JsonObject, AgentPrivacySettings, CapturedScreenAttachment?) -> String)? = null,
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val privacyProvider: () -> AgentPrivacySettings = { privacy },
    val historyCutoffMessageId: Long = 0L,
    val generationParams: AiGenerationParams = AiGenerationParams()
)

private data class AgentToolLoopState(
    val attachment: CapturedScreenAttachment?,
    val traces: MutableList<AgentToolExecutionTrace>,
    val stagedActions: MutableList<PendingAgentAction>
)

private class StreamTimingTracker(val reasoningAcc: StringBuilder = StringBuilder()) {
    var thinkStartMs: Long = System.currentTimeMillis()
    var finalThinkMs: Long = 0L
    var usageAcc: AiTokenUsage? = null
    var usageRecorded: Boolean = false
    var apiCallCount: Int = 0
    private var inFlightMessages: List<AiChatMessage>? = null
    private var inFlightTools: kotlinx.serialization.json.JsonArray? = null
    private var inFlightReasoning: String = ""
    private var inFlightText: String = ""

    fun beginStep(messages: List<AiChatMessage>, tools: kotlinx.serialization.json.JsonArray?) {
        inFlightMessages = messages.toList()
        inFlightTools = tools
        inFlightReasoning = ""
        inFlightText = ""
    }

    fun recordStepUsage(step: AiTokenUsage) {
        inFlightMessages = null
        inFlightTools = null
        apiCallCount++
        usageAcc = usageAcc?.plus(step) ?: step
    }

    fun onDelta(delta: AiStreamDelta, prior: String): Pair<String, Long> {
        inFlightReasoning = delta.reasoning
        inFlightText = delta.text
        val merged = joinReasoningSegments(prior, delta.reasoning)
        if (!delta.isThinking && delta.text.isNotEmpty() && finalThinkMs == 0L && merged.isNotEmpty()) {
            finalThinkMs = (System.currentTimeMillis() - thinkStartMs).coerceAtLeast(100L)
        }
        val elapsed = finalThinkMs.takeIf { it > 0L }
            ?: if (merged.isNotEmpty()) (System.currentTimeMillis() - thinkStartMs) else 0L
        return merged to elapsed
    }

    fun flushInFlightEstimateIfAny(model: String) {
        val msgs = inFlightMessages ?: return
        inFlightMessages = null
        val tools = inFlightTools
        inFlightTools = null
        if (inFlightReasoning.isBlank() && inFlightText.isBlank()) return
        val est = AiUsageParser.estimateUsageForRequest(
            msgs, inFlightReasoning, inFlightText, tools = tools, model = model
        )
        apiCallCount++
        usageAcc = usageAcc?.plus(est) ?: est
    }

    fun onStepCompleted(stepReasoning: String, hasAnswerText: Boolean) {
        if (stepReasoning.isNotBlank()) {
            if (reasoningAcc.isNotEmpty()) reasoningAcc.append("\n\n")
            reasoningAcc.append(stepReasoning.trim())
        }
        if (hasAnswerText && finalThinkMs == 0L && reasoningAcc.isNotEmpty()) {
            finalThinkMs = (System.currentTimeMillis() - thinkStartMs).coerceAtLeast(100L)
        }
    }

    fun finalizeDuration() {
        if (finalThinkMs == 0L && reasoningAcc.isNotEmpty()) {
            finalThinkMs = (System.currentTimeMillis() - thinkStartMs).coerceAtLeast(100L)
        }
    }

    suspend fun recordUsage(cfg: AgentStreamConfig): AiCostResult? {
        val usage = usageAcc ?: return null
        usageRecorded = true
        return if (cfg.context != null) {
            withContext(cfg.ioDispatcher) {
                AiUsageStatsStore.recordUsage(
                    cfg.context, AiUsageSlot.AGENT, cfg.profile, cfg.model, usage,
                    apiCalls = apiCallCount.coerceAtLeast(1)
                )
            }
        } else {
            AiPricingCatalog.computeCost(cfg.profile, cfg.model, usage)
        }
    }

    fun applyCost(msg: AgentChatUiMessage, cost: AiCostResult?, defaultCurrency: String): AgentChatUiMessage = msg.copy(
        usage = usageAcc,
        costAmount = cost?.totalCost ?: 0.0,
        currencySymbol = cost?.currencySymbol ?: defaultCurrency.ifBlank { "¥" },
        costEstimated = cost?.isEstimatedPrice ?: false,
        costUnknown = cost?.priceConfidence == AiPriceConfidence.UNKNOWN,
        costSource = cost?.costSource
    )

    suspend fun recordOnCancel(
        cfg: AgentStreamConfig,
        assistantId: Long,
        loopState: AgentToolLoopState,
        patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
    ) {
        if (usageRecorded) return
        flushInFlightEstimateIfAny(cfg.model)
        if (usageAcc == null) return
        finalizeDuration()
        val cost = withContext(NonCancellable + cfg.ioDispatcher) { recordUsage(cfg) }
        patchBubble(assistantId) { cur ->
            applyCost(
                cur.copy(
                    reasoning = reasoningAcc.toString().trim().ifBlank { cur.reasoning },
                    thinkingDurationMs = finalThinkMs.takeIf { it > 0L } ?: cur.thinkingDurationMs,
                    traces = loopState.traces.toList(),
                    pendingActions = loopState.stagedActions.toList()
                ),
                cost, cfg.profile.currencySymbol
            )
        }
    }
}

private val streamArgsJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val fallbackCardFenceRegex = Regex(
    """```(?:json|html)?\s*\r?\n(.*?)```""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private const val STREAM_MAX_TOOL_STEPS = 12
private const val IMAGE_RETAIN_UNTIL_STEP = 3

internal suspend fun runStreamingAgentLoop(
    cfg: AgentStreamConfig,
    assistantId: Long,
    historySnapshot: List<AgentChatUiMessage>,
    streamExecutor: AgentStreamExecutor,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
) {
    val includeCustomCard = SelfAgentContextOptimizer.shouldMountCustomCardTool(cfg.latestUserText, historySnapshot)
    val caps = resolveEffectiveCapabilities(cfg.profile, cfg.model)
    val prompt = AgentPromptBuilder.buildSystemPrompt(cfg.attachment != null, includeCustomCard)
    val llmHistory = SelfAgentContextOptimizer.buildHistoryMessages(
        historySnapshot, prompt, cfg.attachment, caps.supportsVision, assistantId,
        cfg.historyCutoffMessageId, cfg.generationParams.contextTier
    )
    val traces = mutableListOf<AgentToolExecutionTrace>()
    val stagedActions = mutableListOf<PendingAgentAction>()
    val loopState = AgentToolLoopState(cfg.attachment, traces, stagedActions)
    val toolsArray = if (caps.supportsTools) AgentToolRegistry.buildOpenAiToolsArray(includeCustomCard) else null
    val tracker = StreamTimingTracker()

    try {
        for (step in 0 until STREAM_MAX_TOOL_STEPS) {
            if (step >= IMAGE_RETAIN_UNTIL_STEP) SelfAgentContextOptimizer.stripHistoryImages(llmHistory)
            tracker.beginStep(llmHistory, toolsArray)
            val resp = invokeStreamingStep(
                cfg, llmHistory, toolsArray, tracker, loopState, assistantId, streamExecutor, patchBubble
            ) ?: return
            val stepUsage = resp.usage ?: AiUsageParser.estimateUsageForRequest(
                llmHistory, resp.reasoning, resp.text, resp.toolCalls, toolsArray, model = cfg.model
            )
            tracker.recordStepUsage(stepUsage)
            tracker.onStepCompleted(resp.reasoning, hasAnswerText = resp.text.isNotBlank())
            val parsedCalls = parseToolCalls(resp.toolCalls, resp.text)
            if (parsedCalls.isEmpty()) {
                if (shouldAttemptFallbackCardExtraction(cfg.latestUserText, stagedActions.isNotEmpty())) {
                    tryStageFallbackCardFromReply(cfg, resp.text, loopState)
                }
                tracker.finalizeDuration()
                finishLoopSuccess(cfg, assistantId, resp, hitStepLimit = false, tracker, traces, stagedActions, patchBubble)
                return
            }
            executeToolStep(
                cfg, llmHistory, resp.text, resp.reasoning, parsedCalls, tracker, assistantId, loopState, patchBubble
            )
            if (step == STREAM_MAX_TOOL_STEPS - 1) {
                tracker.finalizeDuration()
                finishLoopSuccess(cfg, assistantId, resp, hitStepLimit = true, tracker, traces, stagedActions, patchBubble)
                return
            }
        }
    } catch (c: CancellationException) {
        tracker.recordOnCancel(cfg, assistantId, loopState, patchBubble)
        throw c
    }
}

private suspend fun invokeStreamingStep(
    cfg: AgentStreamConfig,
    llmHistory: List<AiChatMessage>,
    toolsArray: kotlinx.serialization.json.JsonArray?,
    tracker: StreamTimingTracker,
    loopState: AgentToolLoopState,
    assistantId: Long,
    streamExecutor: AgentStreamExecutor,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
): AiChatResponse? {
    val priorReasoning = tracker.reasoningAcc.toString().trim()
    val req = AiChatRequest(
        cfg.profile.baseUrl, cfg.apiKey, cfg.model, llmHistory,
        tools = toolsArray, generationParams = cfg.generationParams
    )
    return streamExecutor(req) { delta ->
        val (merged, elapsed) = tracker.onDelta(delta, priorReasoning)
        val status = resolveStreamingStatus(delta.isThinking, delta.text)
        patchBubble(assistantId) { cur ->
            cur.copy(
                reasoning = merged,
                text = delta.text,
                isThinkingNow = delta.isThinking && merged.isNotEmpty(),
                thinkingDurationMs = elapsed,
                streamingStatus = status
            )
        }
    }.getOrElse { err ->
        tracker.flushInFlightEstimateIfAny(cfg.model)
        tracker.finalizeDuration()
        val recordedCost = withContext(NonCancellable + cfg.ioDispatcher) { tracker.recordUsage(cfg) }
        val safeErr = AgentLogRedactor.redact(err.message ?: "请求失败", 240)
        AppRuntimeLogStore.error(RuntimeLogCategory.AI_AGENT, "LLM_ERR", safeErr)
        val keepActions = loopState.stagedActions.isNotEmpty()
        patchBubble(assistantId) { cur ->
            tracker.applyCost(
                cur.copy(
                    reasoning = tracker.reasoningAcc.toString().trim().ifBlank { cur.reasoning },
                    thinkingDurationMs = tracker.finalThinkMs.takeIf { it > 0L } ?: cur.thinkingDurationMs,
                    traces = loopState.traces.toList(),
                    pendingActions = loopState.stagedActions.toList(),
                    text = if (keepActions) "后续模型请求异常（$safeErr），已保留已生成的卡片预览与待确认方案："
                    else "调用模型失败：$safeErr",
                    isStreaming = false,
                    isThinkingNow = false,
                    streamingStatus = "",
                    isError = !keepActions
                ),
                recordedCost, cfg.profile.currencySymbol
            )
        }
        null
    }
}

private fun resolveStreamingStatus(isThinking: Boolean, answerText: String): String = when {
    isThinking -> "正在推理思考…"
    answerText.isEmpty() -> "正在等待工具/响应…"
    else -> ""
}

private suspend fun finishLoopSuccess(
    cfg: AgentStreamConfig,
    assistantId: Long,
    resp: AiChatResponse,
    hitStepLimit: Boolean,
    tracker: StreamTimingTracker,
    traces: List<AgentToolExecutionTrace>,
    stagedActions: List<PendingAgentAction>,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
) {
    val fallback = when {
        stagedActions.isNotEmpty() -> "已生成待确认方案与实时预览，请查看下方卡片并确认执行："
        hitStepLimit -> "已达到单轮工具调用上限，如需继续请回复「继续」。"
        else -> "已完成检查。"
    }
    val cost = tracker.recordUsage(cfg)
    patchBubble(assistantId) {
        tracker.applyCost(
            it.copy(
                reasoning = tracker.reasoningAcc.toString().trim(),
                thinkingDurationMs = tracker.finalThinkMs,
                text = resp.text.ifBlank { fallback },
                traces = traces.toList(),
                pendingActions = stagedActions.toList(),
                isStreaming = false,
                isThinkingNow = false,
                streamingStatus = ""
            ),
            cost, cfg.profile.currencySymbol
        )
    }
}

private suspend fun executeToolStep(
    cfg: AgentStreamConfig,
    llmHistory: MutableList<AiChatMessage>,
    replyText: String,
    stepReasoning: String,
    calls: List<AgentToolCall>,
    tracker: StreamTimingTracker,
    assistantId: Long,
    loopState: AgentToolLoopState,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
) {
    llmHistory += AiChatMessage(
        role = "assistant",
        text = replyText,
        toolCalls = calls.map { AiToolCallChunk(it.id, it.name, it.argumentsJson) },
        reasoningContent = stepReasoning.takeIf { it.isNotBlank() }
    )
    calls.forEach { call ->
        patchBubble(assistantId) {
            it.copy(
                reasoning = tracker.reasoningAcc.toString().trim(),
                isThinkingNow = false,
                traces = loopState.traces.toList(),
                pendingActions = loopState.stagedActions.toList(),
                streamingStatus = "正在执行 ${call.name}…"
            )
        }
        val out = dispatchToolCall(cfg, call, loopState)
        llmHistory += AiChatMessage(role = "tool", text = out, toolCallId = call.id, toolName = call.name)
        patchBubble(assistantId) {
            it.copy(
                traces = loopState.traces.toList(),
                pendingActions = loopState.stagedActions.toList()
            )
        }
    }
}

internal fun buildUserAttachSummary(attachment: CapturedScreenAttachment?): AgentAttachedCaptureSummary? =
    attachment?.let {
        AgentAttachedCaptureSummary(it.sourceLabel, it.width, it.height, it.imageBase64Jpeg.isNotBlank(), it.ocrText.take(120))
    }

private fun joinReasoningSegments(prior: String, current: String): String = when {
    prior.isBlank() -> current.trimStart()
    current.isBlank() -> prior
    else -> "$prior\n\n$current"
}

private fun parseToolCalls(nativeCalls: List<AiToolCallChunk>, text: String): List<AgentToolCall> =
    if (nativeCalls.isNotEmpty()) nativeCalls.map { AgentToolCall(it.id, it.name, it.argumentsJson) }
    else AgentToolRegistry.parseFallbackToolCalls(text)

private suspend fun dispatchToolCall(
    cfg: AgentStreamConfig,
    call: AgentToolCall,
    loopState: AgentToolLoopState
): String {
    val spec = AgentToolRegistry.findSpec(call.name)
    if (spec == null) {
        loopState.traces += AgentToolExecutionTrace(call.name, "拒绝未在白名单内的工具", isError = true)
        return "{\"error\":\"拒绝执行未授权工具：${call.name}\"}"
    }
    val args = parseToolArgsObject(call.argumentsJson)
    if (args == null) {
        loopState.traces += AgentToolExecutionTrace(call.name, "工具参数 JSON 不完整或格式错误", isError = true)
        return "{\"error\":\"工具参数不是合法 JSON 对象（可能被截断），请重新输出完整 JSON 参数\"}"
    }
    return runCatchingCancellable {
        if (spec.tier == AgentSafetyTier.READ_ONLY) {
            val currentPrivacy = cfg.privacyProvider()
            val res = withContext(cfg.ioDispatcher) {
                cfg.readToolExecutor?.invoke(call.name, args, currentPrivacy, loopState.attachment)
                    ?: SelfAgentReadTools.executeReadTool(
                        checkNotNull(cfg.context) { "缺少 Context" },
                        cfg.repo,
                        currentPrivacy,
                        call.name,
                        args,
                        loopState.attachment
                    )
            }
            loopState.traces += AgentToolExecutionTrace(call.name, "已读取 (${res.length} chars)")
            res
        } else {
            val stagedUnlocksLayout = SelfAgentContextOptimizer.hasStagedLayoutUnlock(loopState.stagedActions)
            val staged = withContext(cfg.ioDispatcher) {
                val filesDir = cfg.customCardFilesDir ?: checkNotNull(cfg.context) { "缺少 Context" }.filesDir
                SelfAgentWriteTools.stageWriteAction(
                    filesDir, cfg.repo, call.name, args, cfg.context,
                    stagedUnlocksLayout = stagedUnlocksLayout
                )
            }
            val action = staged.pendingAction
            if (action != null) {
                loopState.stagedActions += action
                loopState.traces += AgentToolExecutionTrace(call.name, "待确认：${action.title}")
            } else {
                val reason = extractToolErrorSummary(staged.toolOutputJson)
                loopState.traces += AgentToolExecutionTrace(call.name, reason, isError = true)
            }
            staged.toolOutputJson
        }
    }.getOrElse { err ->
        val safeErr = AgentLogRedactor.redact(err.message ?: "工具执行异常", 180)
        loopState.traces += AgentToolExecutionTrace(call.name, "执行异常：$safeErr", isError = true)
        buildJsonObject { put("error", safeErr) }.toString()
    }
}

private fun parseToolArgsObject(raw: String): JsonObject? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return JsonObject(emptyMap())
    return runCatchingCancellable { streamArgsJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
}

private fun extractToolErrorSummary(outputJson: String): String {
    val obj = runCatchingCancellable { streamArgsJson.parseToJsonElement(outputJson) as? JsonObject }.getOrNull()
    val err = (obj?.get("error") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    return err.take(80).ifBlank { "校验未通过，等待自修" }
}

internal fun shouldAttemptFallbackCardExtraction(userText: String, hasStagedActions: Boolean): Boolean =
    !hasStagedActions && AgentPromptBuilder.shouldIncludeCustomCardGuide(userText)

private suspend fun tryStageFallbackCardFromReply(
    cfg: AgentStreamConfig,
    replyText: String,
    loopState: AgentToolLoopState
) {
    if (replyText.isBlank()) return
    val blocks = fallbackCardFenceRegex.findAll(replyText).map { it.groupValues[1].trim() }.toList().ifEmpty {
        val trimmed = replyText.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) listOf(trimmed) else emptyList()
    }
    val action = blocks.firstNotNullOfOrNull { block -> stageFallbackCardBlock(cfg, block) } ?: return
    loopState.stagedActions += action
    loopState.traces += AgentToolExecutionTrace(
        AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD,
        "已从正文代码块提取预览：${action.title}"
    )
}

private suspend fun stageFallbackCardBlock(cfg: AgentStreamConfig, block: String): PendingAgentAction? {
    val isHtml = block.contains("gmo-manifest", ignoreCase = true)
    val obj = if (!isHtml) runCatchingCancellable { streamArgsJson.parseToJsonElement(block) as? JsonObject }.getOrNull() else null
    val isCardJson = obj != null && obj["manifest"] is JsonObject && (obj["spec"] != null || obj["runtime"] != null)
    if (!isHtml && !isCardJson) return null
    val args = buildJsonObject {
        put("code", block)
        put("format", if (isHtml) "html" else "json")
    }
    return withContext(cfg.ioDispatcher) {
        val filesDir = cfg.customCardFilesDir ?: checkNotNull(cfg.context) { "缺少 Context" }.filesDir
        SelfAgentWriteTools.stageWriteAction(filesDir, cfg.repo, AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD, args)
            .pendingAction
    }
}
