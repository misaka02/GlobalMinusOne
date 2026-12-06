package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentToolExecutionTrace
import com.example.globalminusone.data.agent.PersistedAgentMessage
import com.example.globalminusone.data.agent.PersistedAgentSession
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Persists multi-turn Self-Agent chat sessions (including reasoning chains and tool trace summaries)
 * in isolated SharedPreferences, stripping transient confirmation cards and raw capture bytes.
 */
internal object SelfAgentSessionStore {
    private const val PREFS_NAME = "gmo_ai_agent_sessions_v1"
    private const val KEY_SESSIONS = "sessions_json"
    private const val KEY_ACTIVE_ID = "active_session_id"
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
        return runCatching { json.decodeFromString<List<PersistedAgentSession>>(raw) }
            .getOrDefault(emptyList())
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_SESSIONS)
    }

    fun toPersistedMessages(messages: List<AgentChatUiMessage>): List<PersistedAgentMessage> =
        messages.filter { !it.isStreaming && (it.text.isNotBlank() || it.reasoning.isNotBlank() || it.traces.isNotEmpty()) }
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
                    actionsConfirmed = msg.actionsConfirmed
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
                traces = traces,
                isError = pm.isError,
                reasoning = pm.reasoning,
                thinkingDurationMs = pm.thinkingDurationMs,
                usage = pm.usage,
                costAmount = pm.costAmount,
                currencySymbol = pm.currencySymbol,
                costEstimated = pm.costEstimated,
                costUnknown = pm.costUnknown,
                actionsConfirmed = pm.actionsConfirmed
            )
        }

    fun deriveTitle(messages: List<AgentChatUiMessage>): String =
        messages.firstOrNull { it.role == AgentMessageRole.USER && it.text.isNotBlank() }
            ?.text?.lineSequence()?.firstOrNull()?.trim()?.take(24)
            ?.ifBlank { "新对话" }
            ?: "新对话"

    fun toSummaries(sessions: List<PersistedAgentSession>): List<AgentSessionSummary> =
        sessions.map { AgentSessionSummary(it.id, it.title, it.updatedAtMs, it.messages.size) }

    fun loadState(context: Context): Pair<String, List<PersistedAgentSession>> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        updateActiveId: Boolean = true
    ): List<PersistedAgentSession> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = decodeSessions(prefs.getString(KEY_SESSIONS, null)).toMutableList()
        val persistedMsgs = toPersistedMessages(messages)
        if (persistedMsgs.isEmpty()) {
            if (updateActiveId) prefs.edit().putString(KEY_ACTIVE_ID, sessionId).apply()
            return existing
        }
        val title = deriveTitle(messages)
        val updated = PersistedAgentSession(sessionId, title, nowMs, persistedMsgs)
        existing.removeAll { it.id == sessionId }
        existing.add(0, updated)
        val trimmed = existing.sortedByDescending { it.updatedAtMs }.take(MAX_SESSIONS)
        prefs.edit()
            .putString(KEY_SESSIONS, encodeSessions(trimmed))
            .apply { if (updateActiveId) putString(KEY_ACTIVE_ID, sessionId) }
            .apply()
        return trimmed
    }

    fun setActiveSessionId(context: Context, sessionId: String) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ACTIVE_ID, sessionId).apply()
    }

    fun deleteSession(context: Context, sessionId: String): List<PersistedAgentSession> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = decodeSessions(prefs.getString(KEY_SESSIONS, null)).filterNot { it.id == sessionId }
        prefs.edit().putString(KEY_SESSIONS, encodeSessions(next)).apply()
        return next
    }
}
