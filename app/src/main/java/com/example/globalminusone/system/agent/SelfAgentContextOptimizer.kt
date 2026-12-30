package com.example.globalminusone.system.agent

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.ai.AiHistoryContextTier
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Context and schema budget helpers for [SelfAgentStreamingRunner]:
 * mounts the heavy custom card tool only on demand, caps older turn text,
 * and drops multimodal image payloads after Step 0 of a tool loop.
 */
internal object SelfAgentContextOptimizer {
    const val RECENT_FULL_MESSAGES = 4
    const val OLD_HISTORY_MAX_CHARS = 700
    private const val MAX_CACHED_ATTACHMENTS = 12
    private const val TRUNCATE_HEAD_RATIO = 0.65f
    private val argsJson = Json { ignoreUnknownKeys = true; isLenient = true }

    fun hasStagedLayoutUnlock(actions: List<PendingAgentAction>): Boolean =
        actions.any { action ->
            if (action.toolName != AgentToolRegistry.TOOL_UPDATE_SETTINGS) return@any false
            val obj = runCatchingCancellable { argsJson.parseToJsonElement(action.argumentsJson).jsonObject }.getOrNull() ?: return@any false
            val sec = (obj["section"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val locked = (obj["patch"] as? JsonObject)?.get("layoutLocked") as? JsonPrimitive
            sec.equals("advanced", ignoreCase = true) && locked?.booleanOrNull == false
        }

    fun buildHistoryMessages(
        allMessages: List<AgentChatUiMessage>,
        systemPrompt: String,
        latestAttachment: CapturedScreenAttachment?,
        supportsVision: Boolean,
        excludeMessageId: Long,
        historyCutoffMessageId: Long = 0L,
        contextTier: AiHistoryContextTier = AiHistoryContextTier.STANDARD
    ): MutableList<AiChatMessage> {
        val list = mutableListOf(AiChatMessage("system", systemPrompt))
        val recent = allMessages
            .filter { it.id != excludeMessageId && it.id > historyCutoffMessageId }
            .takeLast(contextTier.maxTurns * 2)
        val fullFromIdx = (recent.size - contextTier.recentFullMessages).coerceAtLeast(0)
        val lastUserIdx = recent.indexOfLast { it.role == AgentMessageRole.USER }
        recent.forEachIndexed { idx, m ->
            val isLastUser = idx == lastUserIdx
            list += formatHistoryTurnMessage(
                m = m,
                isLastUser = isLastUser,
                truncateOlder = idx < fullFromIdx,
                latestAttachment = latestAttachment,
                supportsVision = supportsVision,
                oldMsgMaxChars = contextTier.oldMsgMaxChars
            )
        }
        return list
    }

    fun shouldMountCustomCardTool(
        latestUserText: String,
        historySnapshot: List<AgentChatUiMessage>
    ): Boolean {
        if (AgentPromptBuilder.shouldIncludeCustomCardGuide(latestUserText)) return true
        return historySnapshot.any { msg ->
            msg.traces.any { it.toolName == AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD } ||
                msg.pendingActions.any {
                    it.toolName == AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD || it.stagedCustomCard != null
                }
        }
    }

    fun truncateOlderHistoryText(
        text: String,
        maxChars: Int = OLD_HISTORY_MAX_CHARS
    ): String {
        val safeMax = maxChars.coerceAtLeast(64)
        if (text.length <= safeMax) return text
        val omitted = text.length - safeMax
        val marker = "\n…[已省略 $omitted 字]…\n"
        val budget = (safeMax - marker.length).coerceAtLeast(24)
        val headLen = (budget * TRUNCATE_HEAD_RATIO).toInt().coerceAtLeast(12)
        val tailLen = (budget - headLen).coerceAtLeast(8)
        return text.take(headLen) + marker + text.takeLast(tailLen)
    }

    fun stripHistoryImages(messages: MutableList<AiChatMessage>) {
        for (i in messages.indices) {
            val cur = messages[i]
            if (cur.imageBase64Jpeg != null) {
                messages[i] = cur.copy(imageBase64Jpeg = null)
            }
        }
    }

    fun isPrivacyTightened(prev: AgentPrivacySettings, next: AgentPrivacySettings): Boolean =
        (prev.allowReadNotes && !next.allowReadNotes) ||
            (prev.allowReadClipboard && !next.allowReadClipboard) ||
            (prev.allowReadTodos && !next.allowReadTodos) ||
            (prev.allowReadStash && !next.allowReadStash)

    fun <K> rememberAttachment(
        cache: LinkedHashMap<K, CapturedScreenAttachment>,
        id: K,
        attachment: CapturedScreenAttachment
    ) {
        cache[id] = attachment
        while (cache.size > MAX_CACHED_ATTACHMENTS) {
            val oldest = cache.keys.firstOrNull() ?: break
            cache.remove(oldest)
        }
    }

    fun finalizeInterruptedList(
        messages: List<AgentChatUiMessage>,
        assistantId: Long
    ): List<AgentChatUiMessage> = messages.map { cur ->
        if (cur.id != assistantId || !cur.isStreaming) cur
        else {
            val suffix = if (cur.text.isBlank()) "（已停止生成）" else "${cur.text.trimEnd()}\n\n（已停止生成）"
            cur.copy(text = suffix, isStreaming = false, isThinkingNow = false, streamingStatus = "")
        }
    }

    fun formatHistoryTurnMessage(
        m: AgentChatUiMessage,
        isLastUser: Boolean,
        truncateOlder: Boolean,
        latestAttachment: CapturedScreenAttachment?,
        supportsVision: Boolean,
        oldMsgMaxChars: Int = OLD_HISTORY_MAX_CHARS
    ): AiChatMessage {
        if (m.role == AgentMessageRole.SYSTEM_NOTICE) {
            return AiChatMessage("user", "[系统执行回执] ${truncateOlderHistoryText(m.text.trim(), 320)}")
        }
        if (isLastUser && latestAttachment != null) {
            return buildAttachedUserHistoryMessage(m.text, latestAttachment, supportsVision)
        }
        val raw = resolvePlainHistoryBody(m)
        val baseBody = if (truncateOlder) truncateOlderHistoryText(raw, oldMsgMaxChars) else raw
        val bodyText = appendAssistantHistoryExtras(m, baseBody)
        return AiChatMessage(if (m.role == AgentMessageRole.USER) "user" else "assistant", bodyText)
    }

    private fun buildAttachedUserHistoryMessage(
        userText: String,
        att: CapturedScreenAttachment,
        supportsVision: Boolean
    ): AiChatMessage {
        val prefix = AgentPromptBuilder.buildAttachmentContextPrefix(att.sourceLabel, att.width, att.height, att.ocrText)
        val fullText = listOf(prefix, userText).filter { it.isNotBlank() }.joinToString("\n\n")
        val img = att.imageBase64Jpeg.takeIf { supportsVision && it.isNotBlank() }
        return AiChatMessage("user", fullText, imageBase64Jpeg = img)
    }

    private fun resolvePlainHistoryBody(m: AgentChatUiMessage): String {
        val att = m.attachment
        if (m.text.isNotBlank() || att == null) return m.text
        val preview = att.ocrPreview.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
        return "[已附带${att.sourceLabel}$preview]"
    }

    private fun appendAssistantHistoryExtras(m: AgentChatUiMessage, baseBody: String): String {
        if (m.role != AgentMessageRole.ASSISTANT) return baseBody
        val extras = ArrayList<String>(2)
        if (m.traces.isNotEmpty()) {
            val summary = m.traces.take(5).joinToString("；") { "${it.toolName}(${it.summary.take(32)})" }
            extras += "[工具摘要: $summary]"
        }
        if (m.pendingActions.isNotEmpty()) {
            val statusLabel = when {
                !m.actionsResolved -> "待用户确认"
                m.actionsConfirmed -> "用户已确认执行"
                else -> "用户已取消"
            }
            extras += "[操作状态: $statusLabel (${m.pendingActions.joinToString("、") { it.title }})]"
        }
        return if (extras.isEmpty()) baseBody else "$baseBody\n${extras.joinToString("\n")}"
    }
}
