package com.example.globalminusone.system.agent

import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.CapturedScreenAttachment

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

    fun rememberAttachment(
        cache: LinkedHashMap<Long, CapturedScreenAttachment>,
        id: Long,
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
}
