package com.example.globalminusone.system.agent

import android.content.Context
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
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiStreamDelta
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal typealias AgentStreamExecutor = suspend (AiChatRequest, (AiStreamDelta) -> Unit) -> Result<AiChatResponse>

internal data class AgentStreamConfig(
    val context: Context,
    val repo: MinusOneRepository,
    val privacy: AgentPrivacySettings,
    val profile: AiProviderProfile,
    val model: String,
    val apiKey: String,
    val latestUserText: String,
    val attachment: CapturedScreenAttachment?
)

private data class AgentToolLoopState(
    val privacy: AgentPrivacySettings,
    val attachment: CapturedScreenAttachment?,
    val traces: MutableList<AgentToolExecutionTrace>,
    val stagedActions: MutableList<PendingAgentAction>
)

private class StreamTimingTracker(val reasoningAcc: StringBuilder = StringBuilder()) {
    var thinkStartMs: Long = System.currentTimeMillis()
    var finalThinkMs: Long = 0L

    fun onDelta(delta: AiStreamDelta, prior: String): Pair<String, Long> {
        val merged = joinReasoningSegments(prior, delta.reasoning)
        if (!delta.isThinking && delta.text.isNotEmpty() && finalThinkMs == 0L && merged.isNotEmpty()) {
            finalThinkMs = (System.currentTimeMillis() - thinkStartMs).coerceAtLeast(100L)
        }
        val elapsed = finalThinkMs.takeIf { it > 0L }
            ?: if (merged.isNotEmpty()) (System.currentTimeMillis() - thinkStartMs) else 0L
        return merged to elapsed
    }

    fun onStepCompleted(stepReasoning: String) {
        if (stepReasoning.isNotBlank()) {
            if (reasoningAcc.isNotEmpty()) reasoningAcc.append("\n\n")
            reasoningAcc.append(stepReasoning.trim())
        }
        if (finalThinkMs == 0L && reasoningAcc.isNotEmpty()) {
            finalThinkMs = (System.currentTimeMillis() - thinkStartMs).coerceAtLeast(100L)
        }
    }
}

private val streamArgsJson = Json { ignoreUnknownKeys = true; isLenient = true }
private const val STREAM_MAX_TOOL_STEPS = 4
private const val STREAM_MAX_HISTORY_TURNS = 8

internal suspend fun runStreamingAgentLoop(
    cfg: AgentStreamConfig,
    assistantId: Long,
    historySnapshot: List<AgentChatUiMessage>,
    streamExecutor: AgentStreamExecutor,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
) {
    val prompt = AgentPromptBuilder.buildSystemPrompt(
        cfg.attachment != null,
        AgentPromptBuilder.shouldIncludeCustomCardGuide(cfg.latestUserText)
    )
    val llmHistory = buildHistoryMessages(historySnapshot, prompt, cfg.attachment, cfg.profile.supportsVision, assistantId)
    val traces = mutableListOf<AgentToolExecutionTrace>()
    val stagedActions = mutableListOf<PendingAgentAction>()
    val loopState = AgentToolLoopState(cfg.privacy, cfg.attachment, traces, stagedActions)
    val toolsArray = if (cfg.profile.supportsTools) AgentToolRegistry.buildOpenAiToolsArray() else null
    val tracker = StreamTimingTracker()

    for (step in 0 until STREAM_MAX_TOOL_STEPS) {
        val resp = invokeStreamingStep(cfg, llmHistory, toolsArray, tracker, assistantId, streamExecutor, patchBubble)
            ?: return
        tracker.onStepCompleted(resp.reasoning)
        val parsedCalls = parseToolCalls(resp.toolCalls, resp.text)
        if (parsedCalls.isEmpty() || step == STREAM_MAX_TOOL_STEPS - 1) {
            finishLoopSuccess(assistantId, resp, parsedCalls.isNotEmpty(), tracker, traces, stagedActions, patchBubble)
            return
        }
        executeToolStep(cfg, llmHistory, resp.text, parsedCalls, tracker, assistantId, loopState, patchBubble)
    }
}

private suspend fun invokeStreamingStep(
    cfg: AgentStreamConfig,
    llmHistory: List<AiChatMessage>,
    toolsArray: kotlinx.serialization.json.JsonArray?,
    tracker: StreamTimingTracker,
    assistantId: Long,
    streamExecutor: AgentStreamExecutor,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
): AiChatResponse? {
    val priorReasoning = tracker.reasoningAcc.toString().trim()
    val req = AiChatRequest(cfg.profile.baseUrl, cfg.apiKey, cfg.model, llmHistory, tools = toolsArray)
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
        val safeErr = com.example.globalminusone.data.diagnostics.AgentLogRedactor.redact(
            err.message ?: "请求失败",
            240
        )
        AppRuntimeLogStore.error(RuntimeLogCategory.AI_AGENT, "LLM_ERR", safeErr)
        patchBubble(assistantId) {
            it.copy(text = "调用模型失败：$safeErr", isStreaming = false, isThinkingNow = false, streamingStatus = "", isError = true)
        }
        null
    }
}

private fun resolveStreamingStatus(isThinking: Boolean, answerText: String): String = when {
    isThinking -> "正在推理思考…"
    answerText.isEmpty() -> "正在等待工具/响应…"
    else -> ""
}

private fun finishLoopSuccess(
    assistantId: Long,
    resp: AiChatResponse,
    hitStepLimit: Boolean,
    tracker: StreamTimingTracker,
    traces: List<AgentToolExecutionTrace>,
    stagedActions: List<PendingAgentAction>,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
) {
    val fallback = if (hitStepLimit && stagedActions.isNotEmpty()) "已生成待确认方案，请确认下方预览内容："
    else if (hitStepLimit) "已完成工具调用。"
    else "已完成检查。"
    patchBubble(assistantId) {
        it.copy(
            reasoning = tracker.reasoningAcc.toString().trim(),
            thinkingDurationMs = tracker.finalThinkMs,
            text = resp.text.ifBlank { fallback },
            traces = traces.toList(),
            pendingActions = stagedActions.toList(),
            isStreaming = false,
            isThinkingNow = false,
            streamingStatus = ""
        )
    }
}

private fun executeToolStep(
    cfg: AgentStreamConfig,
    llmHistory: MutableList<AiChatMessage>,
    replyText: String,
    calls: List<AgentToolCall>,
    tracker: StreamTimingTracker,
    assistantId: Long,
    loopState: AgentToolLoopState,
    patchBubble: (Long, (AgentChatUiMessage) -> AgentChatUiMessage) -> Unit
) {
    llmHistory += AiChatMessage(
        role = "assistant",
        text = replyText,
        toolCalls = calls.map { AiToolCallChunk(it.id, it.name, it.argumentsJson) }
    )
    calls.forEach { call ->
        patchBubble(assistantId) {
            it.copy(
                reasoning = tracker.reasoningAcc.toString().trim(),
                traces = loopState.traces.toList(),
                streamingStatus = "正在执行 ${call.name}…"
            )
        }
        val out = dispatchToolCall(cfg.context, cfg.repo, call, loopState)
        llmHistory += AiChatMessage(role = "tool", text = out, toolCallId = call.id, toolName = call.name)
    }
}

internal fun buildUserAttachSummary(attachment: CapturedScreenAttachment?): AgentAttachedCaptureSummary? =
    attachment?.let {
        AgentAttachedCaptureSummary(it.sourceLabel, it.width, it.height, it.imageBase64Jpeg.isNotBlank(), it.ocrText.take(120))
    }

private fun buildHistoryMessages(
    allMessages: List<AgentChatUiMessage>,
    systemPrompt: String,
    latestAttachment: CapturedScreenAttachment?,
    supportsVision: Boolean,
    excludeMessageId: Long
): MutableList<AiChatMessage> {
    val list = mutableListOf(AiChatMessage("system", systemPrompt))
    val recent = allMessages
        .filter { it.id != excludeMessageId && it.role != AgentMessageRole.SYSTEM_NOTICE }
        .takeLast(STREAM_MAX_HISTORY_TURNS * 2)
    recent.forEachIndexed { idx, m ->
        val isLastUser = idx == recent.lastIndex && m.role == AgentMessageRole.USER
        if (isLastUser && latestAttachment != null) {
            val prefix = AgentPromptBuilder.buildAttachmentContextPrefix(
                latestAttachment.sourceLabel, latestAttachment.width, latestAttachment.height, latestAttachment.ocrText
            )
            val fullText = listOf(prefix, m.text).filter { it.isNotBlank() }.joinToString("\n\n")
            val img = latestAttachment.imageBase64Jpeg.takeIf { supportsVision && it.isNotBlank() }
            list += AiChatMessage("user", fullText, imageBase64Jpeg = img)
        } else {
            list += AiChatMessage(if (m.role == AgentMessageRole.USER) "user" else "assistant", m.text)
        }
    }
    return list
}

private fun joinReasoningSegments(prior: String, current: String): String = when {
    prior.isBlank() -> current.trimStart()
    current.isBlank() -> prior
    else -> "$prior\n\n$current"
}

private fun parseToolCalls(nativeCalls: List<AiToolCallChunk>, text: String): List<AgentToolCall> =
    if (nativeCalls.isNotEmpty()) nativeCalls.map { AgentToolCall(it.id, it.name, it.argumentsJson) }
    else AgentToolRegistry.parseFallbackToolCalls(text)

private fun dispatchToolCall(
    context: Context,
    repo: MinusOneRepository,
    call: AgentToolCall,
    loopState: AgentToolLoopState
): String {
    val spec = AgentToolRegistry.findSpec(call.name)
    if (spec == null) {
        loopState.traces += AgentToolExecutionTrace(call.name, "拒绝未在白名单内的工具", isError = true)
        return "{\"error\":\"拒绝执行未授权工具：${call.name}\"}"
    }
    val args = runCatching { streamArgsJson.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
    return if (spec.tier == AgentSafetyTier.READ_ONLY) {
        val res = SelfAgentReadTools.executeReadTool(context, repo, loopState.privacy, call.name, args, loopState.attachment)
        loopState.traces += AgentToolExecutionTrace(call.name, "已读取 (${res.length} chars)")
        res
    } else {
        val staged = SelfAgentWriteTools.stageWriteAction(context, repo, call.name, args)
        val action = staged.pendingAction
        if (action != null) {
            loopState.stagedActions += action
            loopState.traces += AgentToolExecutionTrace(call.name, "待确认：${action.title}")
        } else {
            loopState.traces += AgentToolExecutionTrace(call.name, "校验未通过，等待自修", isError = true)
        }
        staged.toolOutputJson
    }
}
