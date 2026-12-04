package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentSessionSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

internal data class PendingSessionPersist(
    val sessionId: String,
    val messages: List<AgentChatUiMessage>,
    val ticket: Long
)

/**
 * Serializes session disk writes off the Main thread and drops stale queued snapshots
 * when a newer turn, confirmation, dismissal, or deletion has superseded them.
 */
internal object SelfAgentSessionPersistQueue {
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistMutex = Mutex()
    private val seqLock = Any()
    private val seqGen = AtomicLong(0L)
    private val latestTicketBySession = HashMap<String, Long>()

    fun nextTicket(sessionId: String): Long = synchronized(seqLock) {
        val next = seqGen.incrementAndGet()
        latestTicketBySession[sessionId] = next
        next
    }

    fun invalidateSession(sessionId: String) {
        synchronized(seqLock) {
            latestTicketBySession[sessionId] = seqGen.incrementAndGet()
        }
    }

    suspend fun persistOrdered(
        context: Context,
        sessionId: String,
        messages: List<AgentChatUiMessage>,
        ticket: Long,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) = withContext(ioDispatcher) {
        persistLocked(context.applicationContext, sessionId, messages, ticket, sessionsFlow)
    }

    fun enqueueOrdered(
        context: Context,
        sessionId: String,
        messages: List<AgentChatUiMessage>,
        ticket: Long,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>
    ) {
        val appCtx = context.applicationContext
        persistScope.launch {
            persistLocked(appCtx, sessionId, messages, ticket, sessionsFlow)
        }
    }

    suspend fun persistConfirmResult(
        context: Context,
        sessionId: String,
        notice: AgentChatUiMessage,
        foregroundPersist: PendingSessionPersist?,
        backgroundTicket: Long?,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        if (foregroundPersist != null) {
            persistOrdered(
                context, sessionId, foregroundPersist.messages, foregroundPersist.ticket, sessionsFlow, ioDispatcher
            )
        } else if (backgroundTicket != null) {
            appendNoticeToBackgroundSession(context, sessionId, notice, backgroundTicket, sessionsFlow, ioDispatcher)
        }
    }

    suspend fun appendNoticeToBackgroundSession(
        context: Context,
        sessionId: String,
        notice: AgentChatUiMessage,
        ticket: Long,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) = withContext(ioDispatcher) {
        val appCtx = context.applicationContext
        persistMutex.withLock {
            val isLatest = synchronized(seqLock) { latestTicketBySession[sessionId] == ticket }
            if (!isLatest) return@withLock
            runCatching {
                val (_, all) = SelfAgentSessionStore.loadState(appCtx)
                val target = all.firstOrNull { it.id == sessionId } ?: return@withLock
                val next = SelfAgentSessionStore.toUiMessages(target.messages) + notice
                val saved = SelfAgentSessionStore.saveSession(
                    appCtx, sessionId, next, updateActiveId = false
                )
                sessionsFlow.value = SelfAgentSessionStore.toSummaries(saved)
            }
        }
    }

    private suspend fun persistLocked(
        context: Context,
        sessionId: String,
        messages: List<AgentChatUiMessage>,
        ticket: Long,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>
    ) {
        persistMutex.withLock {
            val isLatest = synchronized(seqLock) { latestTicketBySession[sessionId] == ticket }
            if (!isLatest) return@withLock
            runCatching {
                val saved = SelfAgentSessionStore.saveSession(context, sessionId, messages)
                sessionsFlow.value = SelfAgentSessionStore.toSummaries(saved)
            }
        }
    }
}
