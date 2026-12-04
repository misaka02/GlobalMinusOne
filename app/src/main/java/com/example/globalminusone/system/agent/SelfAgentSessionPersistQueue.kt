package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.PersistedAgentSession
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
 * Serializes session disk writes and deletions off the Main thread, drops stale or tombstoned
 * snapshots, and preserves background confirmation notices when foreground writes race with them.
 */
internal object SelfAgentSessionPersistQueue {
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistMutex = Mutex()
    private val seqLock = Any()
    private val seqGen = AtomicLong(0L)
    private val latestTicketBySession = HashMap<String, Long>()
    private val tombstonedSessions = LinkedHashSet<String>()
    private val backgroundNoticeIdsBySession = HashMap<String, MutableSet<Long>>()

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

    fun markTombstoned(sessionId: String) {
        synchronized(seqLock) {
            tombstonedSessions.add(sessionId)
            latestTicketBySession[sessionId] = seqGen.incrementAndGet()
            backgroundNoticeIdsBySession.remove(sessionId)
        }
    }

    fun clearTombstone(sessionId: String) {
        synchronized(seqLock) { tombstonedSessions.remove(sessionId) }
    }

    fun isTombstoned(sessionId: String): Boolean = synchronized(seqLock) { sessionId in tombstonedSessions }

    suspend fun deleteSessionOrdered(
        context: Context,
        sessionId: String,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): List<PersistedAgentSession> = withContext(ioDispatcher) {
        markTombstoned(sessionId)
        val appCtx = context.applicationContext
        persistMutex.withLock {
            val next = SelfAgentSessionStore.deleteSession(appCtx, sessionId)
            sessionsFlow.value = SelfAgentSessionStore.toSummaries(next)
            next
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

    @Suppress("LongParameterList")
    suspend fun persistConfirmResult(
        context: Context,
        sessionId: String,
        notice: AgentChatUiMessage,
        foregroundPersist: PendingSessionPersist?,
        appendToBackground: Boolean,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        rollbackConfirmedMessageId: Long? = null
    ) {
        if (foregroundPersist != null) {
            persistOrdered(
                context, sessionId, foregroundPersist.messages, foregroundPersist.ticket, sessionsFlow, ioDispatcher
            )
        } else if (appendToBackground) {
            appendNoticeToBackgroundSession(
                context, sessionId, notice, sessionsFlow, ioDispatcher, rollbackConfirmedMessageId
            )
        }
    }

    @Suppress("LongParameterList")
    suspend fun appendNoticeToBackgroundSession(
        context: Context,
        sessionId: String,
        notice: AgentChatUiMessage,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        rollbackConfirmedMessageId: Long? = null
    ) = withContext(ioDispatcher) {
        val appCtx = context.applicationContext
        persistMutex.withLock {
            if (isTombstoned(sessionId)) return@withLock
            synchronized(seqLock) {
                latestTicketBySession[sessionId] = seqGen.incrementAndGet()
                backgroundNoticeIdsBySession.getOrPut(sessionId) { LinkedHashSet() }.add(notice.id)
            }
            runCatching {
                val (_, all) = SelfAgentSessionStore.loadState(appCtx)
                val target = all.firstOrNull { it.id == sessionId } ?: return@withLock
                val base = SelfAgentSessionStore.toUiMessages(target.messages).map { msg ->
                    if (rollbackConfirmedMessageId != null && msg.id == rollbackConfirmedMessageId) {
                        msg.copy(actionsConfirmed = false)
                    } else msg
                }
                val next = if (base.any { it.id == notice.id }) base else base + notice
                val saved = SelfAgentSessionStore.saveSession(appCtx, sessionId, next, updateActiveId = false)
                sessionsFlow.value = SelfAgentSessionStore.toSummaries(saved)
            }
        }
    }

    internal fun mergeMessagesById(
        disk: List<AgentChatUiMessage>,
        incoming: List<AgentChatUiMessage>,
        preservedNoticeIds: Set<Long>
    ): List<AgentChatUiMessage> {
        val deduped = LinkedHashMap<Long, AgentChatUiMessage>(incoming.size)
        incoming.forEach { msg -> deduped[msg.id] = msg }
        val base = deduped.values.toList()
        if (preservedNoticeIds.isEmpty()) return base
        val extra = disk.filter { it.id in preservedNoticeIds && it.id !in deduped }.sortedBy { it.id }
        return if (extra.isEmpty()) base else base + extra
    }

    private suspend fun persistLocked(
        context: Context,
        sessionId: String,
        messages: List<AgentChatUiMessage>,
        ticket: Long,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>
    ) {
        persistMutex.withLock {
            val (shouldWrite, preservedIds) = synchronized(seqLock) {
                val ok = sessionId !in tombstonedSessions && latestTicketBySession[sessionId] == ticket
                val ids = backgroundNoticeIdsBySession[sessionId]?.toSet().orEmpty()
                ok to ids
            }
            if (!shouldWrite) return@withLock
            runCatching {
                val finalMsgs = if (preservedIds.isEmpty()) {
                    messages
                } else {
                    val diskMsgs = SelfAgentSessionStore.loadState(context).second
                        .firstOrNull { it.id == sessionId }
                        ?.let { SelfAgentSessionStore.toUiMessages(it.messages) }
                        .orEmpty()
                    mergeMessagesById(diskMsgs, messages, preservedIds)
                }
                val saved = SelfAgentSessionStore.saveSession(context, sessionId, finalMsgs, updateActiveId = false)
                sessionsFlow.value = SelfAgentSessionStore.toSummaries(saved)
            }
        }
    }
}
