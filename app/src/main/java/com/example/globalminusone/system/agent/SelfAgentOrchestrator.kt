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
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.SharedAiLlmClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-scoped Self-Agent coordinator managing conversation turns (8-turn window),
 * 4-step ReAct tool loops, 2-round custom-card self-repair, privacy gates, and 1-tap Undo.
 */
internal object SelfAgentOrchestrator {
    private const val PREFS_NAME = "gmo_ai_agent_prefs_v1"
    private const val MAX_TOOL_STEPS = 4
    private const val MAX_HISTORY_TURNS = 8
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val msgIdGen = AtomicLong(1L)
    private val turnMutex = Mutex()
    private val confirmLock = Any()

    private val _messages = MutableStateFlow<List<AgentChatUiMessage>>(emptyList())
    val messages: StateFlow<List<AgentChatUiMessage>> = _messages.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _privacy = MutableStateFlow(AgentPrivacySettings())
    val privacy: StateFlow<AgentPrivacySettings> = _privacy.asStateFlow()

    private val _undoSnapshot = MutableStateFlow<AgentUndoSnapshot?>(null)
    val undoSnapshot: StateFlow<AgentUndoSnapshot?> = _undoSnapshot.asStateFlow()

    @Volatile
    private var privacyLoaded = false

    fun loadPrivacy(context: Context): AgentPrivacySettings {
        if (privacyLoaded) return _privacy.value
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loaded = AgentPrivacySettings(
            allowReadNotes = p.getBoolean("allow_notes", false),
            allowReadClipboard = p.getBoolean("allow_clipboard", false),
            allowReadTodos = p.getBoolean("allow_todos", false),
            allowReadStash = p.getBoolean("allow_stash", false)
        )
        _privacy.value = loaded
        privacyLoaded = true
        return loaded
    }

    fun updatePrivacy(context: Context, next: AgentPrivacySettings) {
        _privacy.value = next
        privacyLoaded = true
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("allow_notes", next.allowReadNotes)
            .putBoolean("allow_clipboard", next.allowReadClipboard)
            .putBoolean("allow_todos", next.allowReadTodos)
            .putBoolean("allow_stash", next.allowReadStash)
            .apply()
    }

    fun clearConversation() {
        _messages.value = emptyList()
    }

    suspend fun sendUserMessage(
        context: Context,
        repository: MinusOneRepository,
        userText: String,
        attachment: CapturedScreenAttachment? = null,
        llmDispatcher: CoroutineDispatcher = Dispatchers.IO,
        chatExecutor: suspend (AiChatRequest) -> Result<com.example.globalminusone.system.ai.AiChatResponse> = { req ->
            SharedAiLlmClient.chatCompletion(req, ioDispatcher = llmDispatcher)
        }
    ) = turnMutex.withLock {
        val cleanText = userText.trim()
        if (cleanText.isEmpty() && attachment == null) return@withLock
        val priv = loadPrivacy(context)
        val saCfg = repository.state.value.advancedConfig.screenAssistantConfig
        val resolved = AiModelPoolStore.resolveCredentialedTarget(context, AiUsageSlot.AGENT, saCfg)
        if (resolved == null) {
            appendErrorPair(cleanText, attachment, "尚未配置 AI 模型，请先点击顶部「切换模型 / 接口」完成配置。")
            return@withLock
        }
        val (target, apiKey) = resolved
        if (apiKey.isBlank() && !target.profile.baseUrl.contains("127.0.0.1") && !target.profile.baseUrl.contains("localhost")) {
            appendErrorPair(cleanText, attachment, "当前模型接口「${target.profile.name}」尚未填写 API Key。")
            return@withLock
        }
        val userSummary = attachment?.let {
            AgentAttachedCaptureSummary(it.sourceLabel, it.width, it.height, it.imageBase64Jpeg.isNotBlank(), it.ocrText.take(120))
        }
        val userMsg = AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.USER, cleanText, attachment = userSummary)
        _messages.value = _messages.value + userMsg
        _isBusy.value = true
        try {
            val reply = runAgentLoop(context, repository, priv, target.profile, target.model, apiKey, cleanText, attachment, chatExecutor)
            _messages.value = _messages.value + reply
        } finally {
            _isBusy.value = false
        }
    }

    suspend fun confirmMessageActions(
        context: Context,
        repository: MinusOneRepository,
        messageId: Long,
        onOpenPanelPod: (String) -> Unit
    ) {
        val actionsToRun = synchronized(confirmLock) {
            val msg = _messages.value.firstOrNull { it.id == messageId } ?: return@synchronized null
            if (msg.actionsResolved || msg.pendingActions.isEmpty()) return@synchronized null
            _messages.value = _messages.value.map {
                if (it.id == messageId) it.copy(actionsResolved = true, actionsConfirmed = true) else it
            }
            msg.pendingActions
        } ?: return
        val res = SelfAgentActionRunner.executeConfirmedBatch(context, repository, actionsToRun, onOpenPanelPod)
        res.undoSnapshot?.let { _undoSnapshot.value = it }
        synchronized(confirmLock) {
            val updated = if (res.succeededCount > 0) {
                _messages.value
            } else {
                _messages.value.map { if (it.id == messageId) it.copy(actionsConfirmed = false) else it }
            }
            _messages.value = updated + AgentChatUiMessage(
                msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE, "已执行：${res.summary}"
            )
        }
    }

    fun dismissMessageActions(messageId: Long) {
        _messages.value = _messages.value.map {
            if (it.id == messageId) it.copy(actionsResolved = true, actionsConfirmed = false) else it
        }
    }

    fun undoLastMutation(context: Context, repository: MinusOneRepository): Result<String> {
        val snap = _undoSnapshot.value ?: return Result.failure(IllegalStateException("暂无可撤销的操作快照"))
        val res = SelfAgentActionRunner.undoSnapshot(context, repository, snap)
        if (res.isSuccess) {
            _undoSnapshot.value = null
            _messages.value = _messages.value + AgentChatUiMessage(
                msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE, res.getOrThrow()
            )
        }
        return res
    }

    private suspend fun runAgentLoop(
        context: Context,
        repo: MinusOneRepository,
        privacy: AgentPrivacySettings,
        profile: com.example.globalminusone.data.ai.AiProviderProfile,
        model: String,
        apiKey: String,
        latestUserText: String,
        attachment: CapturedScreenAttachment?,
        chatExecutor: suspend (AiChatRequest) -> Result<com.example.globalminusone.system.ai.AiChatResponse>
    ): AgentChatUiMessage {
        val prompt = AgentPromptBuilder.buildSystemPrompt(
            attachment != null,
            AgentPromptBuilder.shouldIncludeCustomCardGuide(latestUserText)
        )
        val llmHistory = buildHistoryMessages(prompt, attachment, profile.supportsVision)
        val traces = mutableListOf<AgentToolExecutionTrace>()
        val stagedActions = mutableListOf<PendingAgentAction>()
        val loopState = AgentToolLoopState(privacy, attachment, traces, stagedActions)
        val toolsArray = if (profile.supportsTools) AgentToolRegistry.buildOpenAiToolsArray() else null
        var finalReply = ""

        for (step in 0 until MAX_TOOL_STEPS) {
            val req = AiChatRequest(profile.baseUrl, apiKey, model, llmHistory, tools = toolsArray)
            val resp = chatExecutor(req).getOrElse { err ->
                AppRuntimeLogStore.error(RuntimeLogCategory.AI_AGENT, "LLM_ERR", err.message ?: "请求失败")
                val errMsg = "调用模型失败：${err.message}"
                return AgentChatUiMessage(
                    msgIdGen.getAndIncrement(), AgentMessageRole.ASSISTANT, errMsg, modelLabel = model, traces = traces, isError = true
                )
            }
            val parsedCalls = parseToolCalls(resp.toolCalls, resp.text)
            if (parsedCalls.isEmpty()) {
                finalReply = resp.text.ifBlank { "已完成检查。" }
                break
            }
            llmHistory += AiChatMessage(
                role = "assistant",
                text = resp.text,
                toolCalls = parsedCalls.map { AiToolCallChunk(it.id, it.name, it.argumentsJson) }
            )
            parsedCalls.forEach { call ->
                val out = dispatchToolCall(context, repo, call, loopState)
                llmHistory += AiChatMessage(role = "tool", text = out, toolCallId = call.id, toolName = call.name)
            }
            if (step == MAX_TOOL_STEPS - 1) {
                finalReply = resp.text.ifBlank {
                    if (stagedActions.isNotEmpty()) "已生成待确认方案，请确认下方预览内容：" else "已完成工具调用。"
                }
            }
        }
        return AgentChatUiMessage(
            id = msgIdGen.getAndIncrement(),
            role = AgentMessageRole.ASSISTANT,
            text = finalReply,
            modelLabel = model,
            traces = traces,
            pendingActions = stagedActions
        )
    }

    private data class AgentToolLoopState(
        val privacy: AgentPrivacySettings,
        val attachment: CapturedScreenAttachment?,
        val traces: MutableList<AgentToolExecutionTrace>,
        val stagedActions: MutableList<PendingAgentAction>
    )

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
        val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        return if (spec.tier == AgentSafetyTier.READ_ONLY) {
            val res = SelfAgentReadTools.executeReadTool(
                context, repo, loopState.privacy, call.name, args, loopState.attachment
            )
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

    private fun buildHistoryMessages(
        systemPrompt: String,
        latestAttachment: CapturedScreenAttachment?,
        supportsVision: Boolean
    ): MutableList<AiChatMessage> {
        val list = mutableListOf(AiChatMessage("system", systemPrompt))
        val recent = _messages.value.filter { it.role != AgentMessageRole.SYSTEM_NOTICE }.takeLast(MAX_HISTORY_TURNS * 2)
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

    private fun parseToolCalls(nativeCalls: List<AiToolCallChunk>, text: String): List<AgentToolCall> =
        if (nativeCalls.isNotEmpty()) nativeCalls.map { AgentToolCall(it.id, it.name, it.argumentsJson) }
        else AgentToolRegistry.parseFallbackToolCalls(text)

    private fun appendErrorPair(userText: String, attachment: CapturedScreenAttachment?, errText: String) {
        val att = attachment?.let {
            AgentAttachedCaptureSummary(it.sourceLabel, it.width, it.height, it.imageBase64Jpeg.isNotBlank(), it.ocrText.take(120))
        }
        _messages.value = _messages.value +
            AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.USER, userText, attachment = att) +
            AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.ASSISTANT, errText, isError = true)
    }
}
