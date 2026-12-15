package com.example.globalminusone.data.agent

import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import kotlinx.serialization.Serializable

enum class AgentSafetyTier(val label: String) {
    READ_ONLY("只读诊断"),
    WRITE_CONFIRM("待确认操作"),
    HIGH_RISK_CONFIRM("高风险二次确认")
}

data class AgentPrivacySettings(
    val allowReadNotes: Boolean = false,
    val allowReadClipboard: Boolean = false,
    val allowReadTodos: Boolean = false,
    val allowReadStash: Boolean = false
)

data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AgentToolExecutionTrace(
    val toolName: String,
    val summary: String,
    val isError: Boolean = false
)

internal data class PendingAgentAction(
    val actionId: String,
    val toolName: String,
    val title: String,
    val summary: String,
    val tier: AgentSafetyTier,
    val argumentsJson: String,
    val stagedCustomCard: StagedCustomCardPackage? = null,
    val targetPageId: String? = null
)

internal data class AgentDeletedCardBackup(
    val cardId: String,
    val zipBytes: ByteArray,
    val storage: Map<String, String>,
    val enabled: Boolean = true,
    val revokedPermissions: List<String> = emptyList()
)

internal data class AgentUndoSnapshot(
    val description: String,
    val preMutationConfigJson: String,
    val installedCardIdsToRemove: List<String> = emptyList(),
    val hadPreviousLayoutLock: Boolean = false,
    val postMutationConfigHash: String = "",
    val preTransferStashJson: String? = null,
    val preTransferStashFilePaths: Map<String, String> = emptyMap(),
    val stashBinarySkippedCount: Int = 0,
    val deletedCards: List<AgentDeletedCardBackup> = emptyList(),
    val preAccessibilityKeepAlive: Boolean? = null,
    val operationId: String = java.util.UUID.randomUUID().toString(),
    val targetSessionId: String = "",
    val postMutationStashHash: String = "",
    val primaryConfigRestored: Boolean = false
)

enum class AgentMessageRole {
    USER,
    ASSISTANT,
    SYSTEM_NOTICE
}

@Serializable
data class AgentAttachedCaptureSummary(
    val sourceLabel: String,
    val width: Int,
    val height: Int,
    val hasImage: Boolean,
    val ocrPreview: String
)

internal data class AgentChatUiMessage(
    val id: Long,
    val role: AgentMessageRole,
    val text: String,
    val modelLabel: String = "",
    val attachment: AgentAttachedCaptureSummary? = null,
    val traces: List<AgentToolExecutionTrace> = emptyList(),
    val pendingActions: List<PendingAgentAction> = emptyList(),
    val actionsResolved: Boolean = false,
    val actionsConfirmed: Boolean = false,
    val isError: Boolean = false,
    val reasoning: String = "",
    val thinkingDurationMs: Long = 0L,
    val isStreaming: Boolean = false,
    val isThinkingNow: Boolean = false,
    val streamingStatus: String = "",
    val usage: AiTokenUsage? = null,
    val costAmount: Double = 0.0,
    val currencySymbol: String = "¥",
    val costEstimated: Boolean = false,
    val costUnknown: Boolean = false,
    val costSource: AiCostSource? = null,
    val createdAtMs: Long = 0L
)

internal enum class AgentReaderTab(val label: String) {
    ANSWER("回复正文"),
    REASONING("思考过程"),
    CODE("代码块")
}

internal class AgentReaderTarget(
    val messageId: Long,
    val initialTab: AgentReaderTab = AgentReaderTab.ANSWER
)

internal data class AgentBubbleActions(
    val onConfirmActions: (Long) -> Unit,
    val onDismissActions: (Long) -> Unit,
    val onRegenerateLast: () -> Unit,
    val isLastAssistant: Boolean,
    val isBusy: Boolean,
    val onEditPrompt: (String) -> Unit = {},
    val onOpenReader: (Long, AgentReaderTab) -> Unit = { _, _ -> }
)

internal data class AgentSessionSummary(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val messageCount: Int,
    val lastPreview: String = "",
    val searchBlob: String = ""
)

@Serializable
internal data class PersistedAgentMessage(
    val id: Long,
    val role: AgentMessageRole,
    val text: String,
    val modelLabel: String = "",
    val reasoning: String = "",
    val thinkingDurationMs: Long = 0L,
    val tracesSummary: List<String> = emptyList(),
    val isError: Boolean = false,
    val usage: AiTokenUsage? = null,
    val costAmount: Double = 0.0,
    val currencySymbol: String = "¥",
    val costEstimated: Boolean = false,
    val costUnknown: Boolean = false,
    val actionsConfirmed: Boolean = false,
    val costSource: AiCostSource? = null,
    val createdAtMs: Long = 0L,
    val attachment: AgentAttachedCaptureSummary? = null
)

@Serializable
internal data class PersistedAgentSession(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val messages: List<PersistedAgentMessage> = emptyList(),
    val privacyCutoffMessageId: Long = 0L,
    val lastOutboundProviderKey: String = "",
    val providerIsolationCutoffMessageId: Long = 0L
)

internal enum class AgentNoticeTone { INFO, SUCCESS, ERROR }

internal fun shouldRenderNoticeAsCard(text: String): Boolean =
    text.contains('\n') || text.length > 28

internal fun classifyNoticeTone(trimmed: String): AgentNoticeTone = when {
    listOf("失败", "异常", "未恢复", "拒绝").any { it in trimmed } -> AgentNoticeTone.ERROR
    trimmed.startsWith("已执行") || trimmed.startsWith("已恢复") -> AgentNoticeTone.SUCCESS
    else -> AgentNoticeTone.INFO
}

internal fun formatNoticeCollapsedSummary(text: String): String {
    val lines = text.trim().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.isEmpty()) return ""
    val first = lines.first()
    return if (lines.size == 1) {
        if (first.length <= 36) first else first.take(35) + "…"
    } else {
        val actionLines = lines.drop(1).size
        val head = if (first.length <= 24) first.trimEnd(':', '：') else first.take(24) + "…"
        if (first.startsWith("已执行")) "$head · 共 $actionLines 项详情" else "$head (+${actionLines}行)"
    }
}

internal fun shouldAutoScrollOnSessionOpen(
    sessionId: String,
    anchoredSessionId: String?,
    messageCount: Int
): Boolean = messageCount > 0 && sessionId != anchoredSessionId

internal fun filterAndGroupAgentSessions(
    sessions: List<AgentSessionSummary>,
    query: String,
    nowMs: Long = System.currentTimeMillis()
): List<Pair<String, List<AgentSessionSummary>>> {
    val cleanQuery = query.trim().lowercase(java.util.Locale.ROOT)
    val matched = if (cleanQuery.isEmpty()) sessions else sessions.filter { s ->
        s.title.lowercase(java.util.Locale.ROOT).contains(cleanQuery) ||
            s.lastPreview.lowercase(java.util.Locale.ROOT).contains(cleanQuery) ||
            s.searchBlob.lowercase(java.util.Locale.ROOT).contains(cleanQuery)
    }
    if (matched.isEmpty()) return emptyList()
    val cal = java.util.Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val todayStartMs = cal.timeInMillis
    val weekStartMs = todayStartMs - 6L * 86_400_000L
    val today = matched.filter { it.updatedAtMs >= todayStartMs }
    val recent = matched.filter { it.updatedAtMs in weekStartMs until todayStartMs }
    val earlier = matched.filter { it.updatedAtMs < weekStartMs }
    return buildList {
        if (today.isNotEmpty()) add("今天" to today)
        if (recent.isNotEmpty()) add("近 7 天" to recent)
        if (earlier.isNotEmpty()) add("更早" to earlier)
    }
}
