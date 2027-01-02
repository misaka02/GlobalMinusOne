package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentToolExecutionTrace
import com.example.globalminusone.data.agent.PersistedAgentMessage
import com.example.globalminusone.data.agent.PersistedAgentSession
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Persists multi-turn Self-Agent chat sessions (including reasoning chains and tool trace summaries)
 * in isolated SharedPreferences, stripping transient confirmation cards and raw capture bytes.
 */
internal object SelfAgentSessionStore {
    private const val KEY_SESSIONS = "sessions_json"
    private const val KEY_ACTIVE_ID = "active_session_id"
    private const val KEY_PRIVACY_REVOCATION_AT_MS = "privacy_revocation_at_ms"
    const val MAX_SESSIONS = 20
    const val MAX_MESSAGES_PER_SESSION = 40
    private const val MAX_REASONING_CHARS = 8_000
    private const val MAX_TEXT_CHARS = 16_000

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encodeSessions(sessions: List<PersistedAgentSession>): String = json.encodeToString(
        sessions.sortedByDescending { it.updatedAtMs }.take(MAX_SESSIONS)
    )

    fun decodeSessions(raw: String?): List<PersistedAgentSession> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatchingCancellable { json.decodeFromString<List<PersistedAgentSession>>(raw) }
            .onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_SESSION_DECODE_FAIL",
                    "历史会话列表解析失败(${err.javaClass.simpleName})，已安全回退为空列表"
                )
            }
            .getOrDefault(emptyList())
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_SESSIONS)
    }

    fun toPersistedMessages(messages: List<AgentChatUiMessage>): List<PersistedAgentMessage> =
        messages.filter {
            !it.isStreaming && (it.text.isNotBlank() || it.attachment != null || it.reasoning.isNotBlank() || it.traces.isNotEmpty())
        }
            .takeLast(MAX_MESSAGES_PER_SESSION)
            .map { msg ->
                PersistedAgentMessage(
                    id = msg.id,
                    role = msg.role,
                    text = msg.text.take(MAX_TEXT_CHARS),
                    modelLabel = msg.modelLabel.take(64),
                    reasoning = msg.reasoning.take(MAX_REASONING_CHARS),
                    thinkingDurationMs = msg.thinkingDurationMs,
                    tracesSummary = msg.traces.take(8).map { "${it.toolName}:${it.summary}".take(120) },
                    isError = msg.isError,
                    usage = msg.usage,
                    costAmount = msg.costAmount,
                    currencySymbol = msg.currencySymbol,
                    costEstimated = msg.costEstimated,
                    costUnknown = msg.costUnknown,
                    actionsConfirmed = msg.actionsConfirmed,
                    costSource = msg.costSource,
                    createdAtMs = msg.createdAtMs,
                    attachment = msg.attachment?.let { att ->
                        att.copy(sourceLabel = att.sourceLabel.take(64), ocrPreview = att.ocrPreview.take(120))
                    }
                )
            }

    fun toUiMessages(persisted: List<PersistedAgentMessage>): List<AgentChatUiMessage> =
        persisted.map { pm ->
            val traces = pm.tracesSummary.map { raw ->
                val colon = raw.indexOf(':')
                if (colon > 0) AgentToolExecutionTrace(raw.substring(0, colon), raw.substring(colon + 1))
                else AgentToolExecutionTrace("tool", raw)
            }
            AgentChatUiMessage(
                id = pm.id,
                role = pm.role,
                text = pm.text,
                modelLabel = pm.modelLabel,
                attachment = pm.attachment,
                traces = traces,
                isError = pm.isError,
                reasoning = pm.reasoning,
                thinkingDurationMs = pm.thinkingDurationMs,
                usage = pm.usage,
                costAmount = pm.costAmount,
                currencySymbol = pm.currencySymbol,
                costEstimated = pm.costEstimated,
                costUnknown = pm.costUnknown,
                actionsConfirmed = pm.actionsConfirmed,
                costSource = pm.costSource,
                createdAtMs = pm.createdAtMs
            )
        }

    fun deriveTitle(messages: List<AgentChatUiMessage>): String =
        messages.firstOrNull { it.role == AgentMessageRole.USER && it.text.isNotBlank() }
            ?.text?.lineSequence()?.firstOrNull()?.trim()?.take(24)
            ?.ifBlank { null }
            ?: messages.firstOrNull { it.role == AgentMessageRole.USER && it.attachment != null }
                ?.attachment?.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { "[图片] $it".take(24) }
            ?: "新对话"

    fun toSummaries(sessions: List<PersistedAgentSession>): List<AgentSessionSummary> =
        sessions.map { s ->
            val chatTexts = s.messages
                .asSequence()
                .filter { it.role != AgentMessageRole.SYSTEM_NOTICE && it.text.isNotBlank() }
                .map { it.text.replace('\n', ' ').trim() }
                .filter { it.isNotEmpty() }
                .toList()
            val preview = chatTexts.lastOrNull()?.take(60).orEmpty()
            val blob = chatTexts.joinToString(" ").take(1500)
            AgentSessionSummary(s.id, s.title, s.updatedAtMs, s.messages.size, preview, blob)
        }

    fun loadState(context: Context): Pair<String, List<PersistedAgentSession>> {
        val prefs = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
        val sessions = decodeSessions(prefs.getString(KEY_SESSIONS, null))
        val activeId = prefs.getString(KEY_ACTIVE_ID, "").orEmpty()
            .takeIf { id -> sessions.any { it.id == id } }
            ?: sessions.firstOrNull()?.id
            ?: UUID.randomUUID().toString()
        return activeId to sessions
    }

    fun saveSession(
        context: Context,
        sessionId: String,
        messages: List<AgentChatUiMessage>,
        nowMs: Long = System.currentTimeMillis(),
        updateActiveId: Boolean = true,
        privacyCutoffMessageId: Long? = null,
        lastOutboundProviderKey: String? = null,
        providerIsolationCutoffMessageId: Long? = null
    ): List<PersistedAgentSession> {
        val prefs = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
        val existing = decodeSessions(prefs.getString(KEY_SESSIONS, null)).toMutableList()
        val persistedMsgs = toPersistedMessages(messages)
        if (persistedMsgs.isEmpty()) {
            if (updateActiveId && !prefs.edit().putString(KEY_ACTIVE_ID, sessionId).commit()) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_ACTIVE_ID_COMMIT_FAIL",
                    "更新当前会话 ID 落盘失败"
                )
                throw java.io.IOException("更新当前会话 ID 落盘失败")
            }
            return existing
        }
        val prev = existing.firstOrNull { it.id == sessionId }
        val title = deriveTitle(messages)
        val mergedPrivacyCutoff = maxOf(prev?.privacyCutoffMessageId ?: 0L, privacyCutoffMessageId ?: 0L)
        val mergedIsolationCutoff = maxOf(
            prev?.providerIsolationCutoffMessageId ?: 0L,
            providerIsolationCutoffMessageId ?: 0L
        )
        val mergedProviderKey = lastOutboundProviderKey?.takeIf { it.isNotBlank() }
            ?: prev?.lastOutboundProviderKey.orEmpty()
        val updated = PersistedAgentSession(
            id = sessionId,
            title = title,
            updatedAtMs = nowMs,
            messages = persistedMsgs,
            privacyCutoffMessageId = mergedPrivacyCutoff,
            lastOutboundProviderKey = mergedProviderKey,
            providerIsolationCutoffMessageId = mergedIsolationCutoff
        )
        existing.removeAll { it.id == sessionId }
        existing.add(0, updated)
        val trimmed = existing.sortedByDescending { it.updatedAtMs }.take(MAX_SESSIONS)
        val committed = prefs.edit()
            .putString(KEY_SESSIONS, encodeSessions(trimmed))
            .apply { if (updateActiveId) putString(KEY_ACTIVE_ID, sessionId) }
            .commit()
        if (!committed) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AGENT_SESSION_COMMIT_FAIL",
                "AI 会话列表同步写盘失败"
            )
            throw java.io.IOException("AI 会话落盘失败")
        }
        return trimmed
    }

    fun readPrivacyRevocationAtMs(context: Context): Long {
        val prefs = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
        return prefs.getLong(KEY_PRIVACY_REVOCATION_AT_MS, 0L).coerceAtLeast(0L)
    }

    fun recordPrivacyRevocation(
        context: Context,
        activeSessionId: String = "",
        activeLastMessageId: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        excludeSessionIds: Set<String> = emptySet()
    ): Long {
        val prefs = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
        val nextAtMs = maxOf(prefs.getLong(KEY_PRIVACY_REVOCATION_AT_MS, 0L), nowMs.coerceAtLeast(1L))
        val existing = decodeSessions(prefs.getString(KEY_SESSIONS, null))
        val filtered = if (excludeSessionIds.isEmpty()) existing else existing.filterNot { it.id in excludeSessionIds }
        val updated = filtered.map { session ->
            val maxMsgId = session.messages.maxOfOrNull { it.id } ?: 0L
            val targetFloor = if (session.id == activeSessionId) activeLastMessageId else 0L
            val nextCutoff = maxOf(session.privacyCutoffMessageId, maxMsgId, targetFloor)
            if (nextCutoff == session.privacyCutoffMessageId) session
            else session.copy(privacyCutoffMessageId = nextCutoff)
        }
        val committed = prefs.edit()
            .putLong(KEY_PRIVACY_REVOCATION_AT_MS, nextAtMs)
            .apply {
                if (existing.isNotEmpty()) putString(KEY_SESSIONS, encodeSessions(updated))
            }
            .commit()
        if (!committed) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AGENT_PRIVACY_REVOKE_COMMIT_FAIL",
                "隐私撤回时间戳与截断点同步写盘失败"
            )
            throw java.io.IOException("隐私撤回记录落盘失败")
        }
        return nextAtMs
    }

    fun setActiveSessionId(context: Context, sessionId: String): Boolean {
        val committed = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
            .edit().putString(KEY_ACTIVE_ID, sessionId).commit()
        if (!committed) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AGENT_ACTIVE_ID_COMMIT_FAIL",
                "切换当前会话 ID 同步写盘失败"
            )
        }
        return committed
    }

    fun deleteSession(context: Context, sessionId: String): List<PersistedAgentSession> {
        val prefs = AppPrefs.open(context, AppPrefs.AI_SESSIONS)
        val next = decodeSessions(prefs.getString(KEY_SESSIONS, null)).filterNot { it.id == sessionId }
        val committed = prefs.edit().putString(KEY_SESSIONS, encodeSessions(next)).commit()
        if (!committed) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AGENT_SESSION_DELETE_COMMIT_FAIL",
                "删除 AI 会话同步写盘失败"
            )
            throw java.io.IOException("删除 AI 会话落盘失败")
        }
        return next
    }
}
