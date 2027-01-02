package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.PersistedAgentSession
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val ticket: Long,
    val lastOutboundProviderKey: String? = null,
    val providerIsolationCutoffMessageId: Long? = null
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
    private var latestActiveSessionTicket = 0L
    private val latestTicketBySession = HashMap<String, Long>()
    private val tombstonedSessions = LinkedHashSet<String>()
    private val backgroundNoticeIdsBySession = HashMap<String, MutableSet<Long>>()
    private val rollbackConfirmedIdsBySession = HashMap<String, MutableSet<Long>>()

    fun nextTicket(sessionId: String): Long = synchronized(seqLock) {
        val next = seqGen.incrementAndGet()
        latestTicketBySession[sessionId] = next
        next
    }

    fun nextActiveSessionTicket(): Long = synchronized(seqLock) {
        val next = seqGen.incrementAndGet()
        latestActiveSessionTicket = next
        next
    }

    suspend fun persistActiveSessionIdOrdered(
        context: Context,
        sessionId: String,
        ticket: Long,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Boolean = withContext(ioDispatcher) {
        val appCtx = context.applicationContext ?: context
        persistMutex.withLock {
            val isLatest = synchronized(seqLock) { latestActiveSessionTicket == ticket }
            if (!isLatest) return@withLock true
            SelfAgentSessionStore.setActiveSessionId(appCtx, sessionId)
        }
    }

    fun enqueueActiveSessionId(
        context: Context,
        sessionId: String,
        ticket: Long,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        val appCtx = context.applicationContext ?: context
        persistScope.launch(ioDispatcher) {
            runCatchingCancellable {
                persistActiveSessionIdOrdered(appCtx, sessionId, ticket, ioDispatcher)
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_ACTIVE_ID_PERSIST_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
    }

    internal suspend fun awaitPendingEnqueuesForTest() {
        persistScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
        persistMutex.withLock { }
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
            rollbackConfirmedIdsBySession.remove(sessionId)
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
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        lastOutboundProviderKey: String? = null,
        providerIsolationCutoffMessageId: Long? = null
    ) = withContext(ioDispatcher) {
        persistMutex.withLock {
            persistUnderMutex(
                context.applicationContext, sessionId, messages, ticket, sessionsFlow,
                lastOutboundProviderKey, providerIsolationCutoffMessageId
            )
        }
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
            persistMutex.withLock { persistUnderMutex(appCtx, sessionId, messages, ticket, sessionsFlow) }
        }
    }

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
                context = context,
                sessionId = sessionId,
                messages = foregroundPersist.messages,
                ticket = foregroundPersist.ticket,
                sessionsFlow = sessionsFlow,
                ioDispatcher = ioDispatcher,
                lastOutboundProviderKey = foregroundPersist.lastOutboundProviderKey,
                providerIsolationCutoffMessageId = foregroundPersist.providerIsolationCutoffMessageId
            )
        } else if (appendToBackground) {
            appendNoticeToBackgroundSession(
                context, sessionId, notice, sessionsFlow, ioDispatcher, rollbackConfirmedMessageId
            )
        }
    }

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
            runCatchingCancellable {
                val next = mergeBackgroundNoticeOnDisk(appCtx, sessionId, notice, rollbackConfirmedMessageId) ?: return@withLock
                val saved = SelfAgentSessionStore.saveSession(appCtx, sessionId, next, updateActiveId = false)
                synchronized(seqLock) {
                    if (sessionId !in tombstonedSessions) {
                        backgroundNoticeIdsBySession.getOrPut(sessionId) { LinkedHashSet() }.add(notice.id)
                        if (rollbackConfirmedMessageId != null) {
                            rollbackConfirmedIdsBySession.getOrPut(sessionId) { LinkedHashSet() }.add(rollbackConfirmedMessageId)
                        }
                    }
                }
                sessionsFlow.value = SelfAgentSessionStore.toSummaries(saved)
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_SESSION_BG_NOTICE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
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

    suspend fun persistPrivacyPrefsOrdered(
        context: Context,
        next: com.example.globalminusone.data.agent.AgentPrivacySettings,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Boolean = withContext(ioDispatcher) {
        val appCtx = context.applicationContext ?: context
        persistMutex.withLock {
            saveAgentPrivacyPrefs(appCtx, next)
        }
    }

    fun enqueuePrivacyPrefsSave(
        context: Context,
        next: com.example.globalminusone.data.agent.AgentPrivacySettings,
        onCompleted: ((Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        persistScope.launch {
            val saved = runCatchingCancellable { persistPrivacyPrefsOrdered(appCtx, next) }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_PRIVACY_PREFS_SAVE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }.getOrDefault(false)
            onCompleted?.invoke(saved)
        }
    }

    fun enqueuePrivacyRevocation(
        context: Context,
        activeSessionId: String,
        activeLastMessageId: Long,
        pending: PendingSessionPersist?,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val appCtx = context.applicationContext ?: context
        persistScope.launch {
            runCatchingCancellable {
                recordPrivacyRevocationOrdered(appCtx, activeSessionId, activeLastMessageId, pending, sessionsFlow, nowMs)
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_PRIVACY_REVOKE_PERSIST_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
    }

    suspend fun recordPrivacyRevocationOrdered(
        context: Context,
        activeSessionId: String,
        activeLastMessageId: Long,
        pending: PendingSessionPersist?,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val appCtx = context.applicationContext ?: context
        return persistMutex.withLock {
            if (pending != null) {
                persistUnderMutex(
                    context = appCtx,
                    sessionId = pending.sessionId,
                    messages = pending.messages,
                    ticket = pending.ticket,
                    sessionsFlow = sessionsFlow,
                    lastOutboundProviderKey = pending.lastOutboundProviderKey,
                    providerIsolationCutoffMessageId = pending.providerIsolationCutoffMessageId
                )
            }
            val tombstoned = synchronized(seqLock) { tombstonedSessions.toSet() }
            val revokedAt = SelfAgentSessionStore.recordPrivacyRevocation(
                appCtx, activeSessionId, activeLastMessageId, nowMs, excludeSessionIds = tombstoned
            )
            val refreshed = runCatchingCancellable { SelfAgentSessionStore.loadState(appCtx).second }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.AI_AGENT,
                        "AGENT_SESSION_RELOAD_FAIL",
                        "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                    )
                }.getOrNull()
            if (refreshed != null) sessionsFlow.value = SelfAgentSessionStore.toSummaries(refreshed)
            revokedAt
        }
    }

    private fun persistUnderMutex(
        context: Context,
        sessionId: String,
        messages: List<AgentChatUiMessage>,
        ticket: Long,
        sessionsFlow: MutableStateFlow<List<AgentSessionSummary>>,
        lastOutboundProviderKey: String? = null,
        providerIsolationCutoffMessageId: Long? = null
    ) {
        val snapshotState = synchronized(seqLock) {
            val ok = sessionId !in tombstonedSessions && latestTicketBySession[sessionId] == ticket
            val ids = backgroundNoticeIdsBySession[sessionId]?.toSet().orEmpty()
            val rollbacks = rollbackConfirmedIdsBySession[sessionId]?.toSet().orEmpty()
            Triple(ok, ids, rollbacks)
        }
        val (shouldWrite, preservedIds, rolledBackIds) = snapshotState
        if (!shouldWrite) return
        runCatchingCancellable {
            val finalMsgs = resolveMessagesToPersist(context, sessionId, messages, preservedIds, rolledBackIds)
            val saved = SelfAgentSessionStore.saveSession(
                context = context,
                sessionId = sessionId,
                messages = finalMsgs,
                updateActiveId = false,
                lastOutboundProviderKey = lastOutboundProviderKey,
                providerIsolationCutoffMessageId = providerIsolationCutoffMessageId
            )
            prunePersistedIds(sessionId, finalMsgs, rolledBackIds)
            sessionsFlow.value = SelfAgentSessionStore.toSummaries(saved)
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AGENT_SESSION_PERSIST_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }
    }

    private fun prunePersistedIds(
        sessionId: String,
        finalMsgs: List<AgentChatUiMessage>,
        rolledBackIds: Set<Long>
    ) {
        val writtenIds = finalMsgs.mapTo(HashSet()) { it.id }
        synchronized(seqLock) {
            pruneSetMap(backgroundNoticeIdsBySession, sessionId, writtenIds)
            pruneSetMap(rollbackConfirmedIdsBySession, sessionId, rolledBackIds)
        }
    }
}

private fun pruneSetMap(map: MutableMap<String, MutableSet<Long>>, key: String, removeIds: Set<Long>) {
    if (removeIds.isEmpty()) return
    map[key]?.let { set ->
        set.removeAll(removeIds)
        if (set.isEmpty()) map.remove(key)
    }
}

private fun mergeBackgroundNoticeOnDisk(
    appCtx: Context,
    sessionId: String,
    notice: AgentChatUiMessage,
    rollbackConfirmedMessageId: Long?
): List<AgentChatUiMessage>? {
    val target = SelfAgentSessionStore.loadState(appCtx).second.firstOrNull { it.id == sessionId } ?: return null
    val base = SelfAgentSessionStore.toUiMessages(target.messages).map { msg ->
        if (rollbackConfirmedMessageId != null && msg.id == rollbackConfirmedMessageId) {
            msg.copy(actionsConfirmed = false)
        } else msg
    }
    return if (base.any { it.id == notice.id }) base else base + notice
}

private fun resolveMessagesToPersist(
    context: Context,
    sessionId: String,
    messages: List<AgentChatUiMessage>,
    preservedIds: Set<Long>,
    rolledBackIds: Set<Long>
): List<AgentChatUiMessage> {
    val adjusted = if (rolledBackIds.isEmpty()) messages else {
        messages.map { msg -> if (msg.id in rolledBackIds) msg.copy(actionsConfirmed = false) else msg }
    }
    if (preservedIds.isEmpty()) return adjusted
    val diskMsgs = SelfAgentSessionStore.loadState(context).second
        .firstOrNull { it.id == sessionId }
        ?.let { SelfAgentSessionStore.toUiMessages(it.messages) }
        .orEmpty()
    return SelfAgentSessionPersistQueue.mergeMessagesById(diskMsgs, adjusted, preservedIds)
}
