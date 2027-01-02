package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.agent.PersistedAgentSession
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private val msgIdGen = AtomicLong(1L)
private val sessionMutationSeq = AtomicLong(0L)
private val sessionIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val turnMutex = Mutex()
private val confirmLock = Any()
private val _messages = MutableStateFlow<List<AgentChatUiMessage>>(emptyList())
private val _isBusy = MutableStateFlow(false)
private val _privacy = MutableStateFlow(AgentPrivacySettings())
private val _undoSnapshot = MutableStateFlow<AgentUndoSnapshot?>(null)
private val _sessions = MutableStateFlow<List<AgentSessionSummary>>(emptyList())
private val _activeSessionId = MutableStateFlow(UUID.randomUUID().toString())

@Volatile private var privacyLoaded = false
private val _sessionsReady = MutableStateFlow(false)
@Volatile private var activeJob: Job? = null

private val turnAttachments = LinkedHashMap<Pair<String, Long>, CapturedScreenAttachment>()
private val deletedSessions = LinkedHashSet<String>()
private val regenerateGuard = AtomicBoolean(false)
private var detachedTurnMessages: Pair<String, List<AgentChatUiMessage>>? = null

internal enum class AgentSendOutcome {
    SUCCEEDED,
    FAILED_CREDENTIAL,
    FAILED_PRECONDITION,
    FAILED_STREAM
}

internal data class AgentSendResult(
    val outcome: AgentSendOutcome,
    val acceptedIntoConversation: Boolean,
    val errorMessage: String? = null
) {
    val succeeded: Boolean get() = outcome == AgentSendOutcome.SUCCEEDED
}

/**
 * Process-scoped Self-Agent coordinator managing sessions, privacy gates, concurrency locks,
 * stop/regenerate controls, and 1-tap Undo snapshots.
 */
internal object SelfAgentOrchestrator {
    val messages: StateFlow<List<AgentChatUiMessage>> = _messages.asStateFlow()
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()
    val privacy: StateFlow<AgentPrivacySettings> = _privacy.asStateFlow()
    val undoSnapshot: StateFlow<AgentUndoSnapshot?> = _undoSnapshot.asStateFlow()
    val sessions: StateFlow<List<AgentSessionSummary>> = _sessions.asStateFlow()
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()
    val sessionsReady: StateFlow<Boolean> = _sessionsReady.asStateFlow()

    init {
        com.example.globalminusone.data.backup.CompanionBackupRegistry.registerPostRestoreListener {
            reloadAgentFromBackupRestore(it)
        }
    }

    suspend fun ensureSessionsLoaded(context: Context, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
        if (_sessionsReady.value) return
        val seq = sessionMutationSeq.get()
        val (activeId, all) = withContext(ioDispatcher) { SelfAgentSessionStore.loadState(context) }
        synchronized(confirmLock) {
            if (_sessionsReady.value || seq != sessionMutationSeq.get()) return
            _activeSessionId.value = activeId
            _sessions.value = SelfAgentSessionStore.toSummaries(all)
            val globalMaxId = all.maxOfOrNull { s -> s.messages.maxOfOrNull { it.id } ?: 0L } ?: 0L
            msgIdGen.updateAndGet { cur -> maxOf(cur, globalMaxId + 1L) }
            val active = all.firstOrNull { it.id == activeId }
            _messages.value = active?.let { SelfAgentSessionStore.toUiMessages(it.messages) } ?: emptyList()
            if (active == null) _undoSnapshot.value = null
            _sessionsReady.value = true
        }
    }

    fun startNewSession(context: Context, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
        activeJob?.cancel()
        val (nextId, activeTicket) = synchronized(confirmLock) {
            sessionMutationSeq.incrementAndGet()
            if (_isBusy.value) detachedTurnMessages = _activeSessionId.value to _messages.value
            val createdId = UUID.randomUUID().toString()
            deletedSessions.remove(createdId)
            SelfAgentSessionPersistQueue.clearTombstone(createdId)
            _sessionsReady.value = true
            _activeSessionId.value = createdId
            _messages.value = emptyList()
            _undoSnapshot.value = null
            createdId to SelfAgentSessionPersistQueue.nextActiveSessionTicket()
        }
        SelfAgentSessionPersistQueue.enqueueActiveSessionId(context, nextId, activeTicket, ioDispatcher)
    }

    fun switchSession(context: Context, sessionId: String, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
        if (sessionId == _activeSessionId.value) return
        activeJob?.cancel()
        val seq = sessionMutationSeq.incrementAndGet()
        sessionIoScope.launch(ioDispatcher) {
            runCatchingCancellable {
                val (_, all) = SelfAgentSessionStore.loadState(context)
                val target = all.firstOrNull { it.id == sessionId } ?: return@runCatchingCancellable
                val activePersist = synchronized(confirmLock) {
                    if (seq != sessionMutationSeq.get()) return@synchronized null
                    if (_isBusy.value) detachedTurnMessages = _activeSessionId.value to _messages.value
                    activateLoadedSessionLocked(target)
                    target.id to SelfAgentSessionPersistQueue.nextActiveSessionTicket()
                }
                if (activePersist != null) {
                    SelfAgentSessionPersistQueue.persistActiveSessionIdOrdered(
                        context, activePersist.first, activePersist.second, ioDispatcher
                    )
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AGENT_SESSION_SWITCH_FAIL", "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}")
            }
        }
    }

    fun deleteSession(context: Context, sessionId: String, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
        if (sessionId == _activeSessionId.value) activeJob?.cancel()
        val seq = sessionMutationSeq.incrementAndGet()
        SelfAgentSessionPersistQueue.markTombstoned(sessionId)
        val freshId = UUID.randomUUID().toString()
        synchronized(confirmLock) { cleanupDeletedSessionLocked(sessionId, freshId) }
        sessionIoScope.launch(ioDispatcher) {
            runCatchingCancellable {
                SelfAgentUndoAndApprovalSupport.removeSessionUndoSnapshot(context, sessionId)
                val next = SelfAgentSessionPersistQueue.deleteSessionOrdered(context, sessionId, _sessions, ioDispatcher)
                val activePersist = synchronized(confirmLock) {
                    if (seq != sessionMutationSeq.get() || _activeSessionId.value != freshId) return@synchronized null
                    val fallback = next.firstOrNull()
                    val resolvedActiveId = if (fallback != null) {
                        activateLoadedSessionLocked(fallback)
                        fallback.id
                    } else {
                        freshId
                    }
                    resolvedActiveId to SelfAgentSessionPersistQueue.nextActiveSessionTicket()
                }
                if (activePersist != null) {
                    SelfAgentSessionPersistQueue.persistActiveSessionIdOrdered(
                        context, activePersist.first, activePersist.second, ioDispatcher
                    )
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AGENT_SESSION_DELETE_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        }
    }

    private fun cleanupDeletedSessionLocked(sessionId: String, freshId: String) {
        if (_isBusy.value && _activeSessionId.value == sessionId) detachedTurnMessages = sessionId to _messages.value
        deletedSessions.add(sessionId)
        turnAttachments.keys.removeAll { it.first == sessionId }
        SelfAgentUndoAndApprovalSupport.clearSessionCutoff(sessionId)
        if (_undoSnapshot.value?.targetSessionId == sessionId) _undoSnapshot.value = null
        if (_activeSessionId.value == sessionId) {
            _activeSessionId.value = freshId
            _messages.value = emptyList()
        }
    }

    fun loadPrivacy(context: Context): AgentPrivacySettings {
        if (privacyLoaded) return _privacy.value
        return loadAgentPrivacyPrefs(context).also { _privacy.value = it; privacyLoaded = true }
    }

    fun updatePrivacy(context: Context, next: AgentPrivacySettings) {
        val prev = _privacy.value
        _privacy.value = next
        privacyLoaded = true
        if (SelfAgentContextOptimizer.isPrivacyTightened(prev, next)) {
            if (_isBusy.value) activeJob?.cancel()
            var revokedSessionId = ""
            var revokedLastMsgId = 0L
            val pending = synchronized(confirmLock) {
                sessionMutationSeq.incrementAndGet()
                turnAttachments.clear()
                val cur = _messages.value; val sid = _activeSessionId.value; val lastId = cur.lastOrNull()?.id ?: 0L
                revokedSessionId = sid; revokedLastMsgId = lastId
                if (lastId > 0L) {
                    SelfAgentUndoAndApprovalSupport.recordPrivacyContextCutoff(sid, lastId)
                    val tip = AgentChatUiMessage(
                        msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE,
                        "已撤回模块读取授权：此前已发送给模型的内容无法撤回；后续请求已停止读取该模块，并自动隔离撤权前历史上下文。"
                    )
                    val updated = cur + tip; _messages.value = updated
                    PendingSessionPersist(sid, updated, SelfAgentSessionPersistQueue.nextTicket(sid))
                } else null
            }
            SelfAgentSessionPersistQueue.enqueuePrivacyRevocation(context, revokedSessionId, revokedLastMsgId, pending, _sessions)
        }
        SelfAgentSessionPersistQueue.enqueuePrivacyPrefsSave(context, next)
    }

    fun clearConversation() {
        activeJob?.cancel()
        synchronized(confirmLock) {
            sessionMutationSeq.incrementAndGet()
            val sid = _activeSessionId.value
            turnAttachments.keys.removeAll { it.first == sid }
            _messages.value = emptyList()
        }
    }

    fun stopActiveGeneration() { activeJob?.cancel() }

    suspend fun sendUserMessage(
        context: Context, repository: MinusOneRepository, userText: String,
        attachment: CapturedScreenAttachment? = null, llmDispatcher: CoroutineDispatcher = Dispatchers.IO,
        streamExecutor: AgentStreamExecutor = { req, onDelta ->
            SharedAiLlmClient.chatCompletionStream(req, onDelta = onDelta, ioDispatcher = llmDispatcher)
        },
        credentialResolver: suspend (Context, MinusOneRepository) -> Result<Triple<AiProviderProfile, String, String>> = { ctx, repo ->
            resolveAgentTurnCredential(ctx, repo)
        },
        onTurnAccepted: () -> Unit = {}
    ): AgentSendResult = turnMutex.withLock {
        runSendUserMessageLocked(
            context, repository, userText, attachment, llmDispatcher, streamExecutor,
            credentialResolver = credentialResolver,
            onTurnAccepted = onTurnAccepted
        )
    }

    suspend fun regenerateLastReply(
        context: Context,
        repository: MinusOneRepository,
        llmDispatcher: CoroutineDispatcher = Dispatchers.IO,
        credentialResolver: suspend (Context, MinusOneRepository) -> Result<Triple<AiProviderProfile, String, String>> = { ctx, repo ->
            resolveAgentTurnCredential(ctx, repo)
        },
        onBeforeTrimmedResend: suspend () -> Unit = {},
        streamExecutor: AgentStreamExecutor = { req, onDelta ->
            SharedAiLlmClient.chatCompletionStream(req, onDelta = onDelta, ioDispatcher = llmDispatcher)
        }
    ) {
        if (!regenerateGuard.compareAndSet(false, true)) return
        try {
            if (_isBusy.value || !turnMutex.tryLock()) return
            try {
                runRegenerateLastReplyLocked(
                    context, repository, llmDispatcher, streamExecutor, credentialResolver, onBeforeTrimmedResend
                )
            } finally { turnMutex.unlock() }
        } finally { regenerateGuard.set(false) }
    }

    fun launchConfirmMessageActions(
        context: Context, repository: MinusOneRepository, messageId: Long,
        onOpenPanelPod: (String) -> Boolean, ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Job = sessionIoScope.launch(ioDispatcher) {
        confirmMessageActions(context.applicationContext, repository, messageId, onOpenPanelPod, ioDispatcher)
    }

    suspend fun confirmMessageActions(
        context: Context, repository: MinusOneRepository, messageId: Long,
        onOpenPanelPod: (String) -> Boolean, ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        val (originId, actionsToRun) = beginMessageActionConfirm(messageId) ?: return
        withContext(NonCancellable + ioDispatcher) {
            val res = SelfAgentActionRunner.executeConfirmedBatch(context, repository, actionsToRun, onOpenPanelPod)
            val notice = AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE, "已执行：${res.summary}")
            val (pendingPersist, bgAppend) = finishMessageActionConfirm(context, originId, messageId, res, notice)
            if (!bgAppend && pendingPersist == null && res.undoSnapshot != null) {
                SelfAgentActionRunner.clearUndoStashCache(context, res.undoSnapshot.operationId)
            }
            SelfAgentSessionPersistQueue.persistConfirmResult(
                context, originId, notice, pendingPersist, bgAppend, _sessions, ioDispatcher,
                rollbackConfirmedMessageId = messageId.takeIf { res.succeededCount == 0 }
            )
        }
    }
    fun dismissMessageActions(messageId: Long, context: Context? = null) {
        val (activeId, nextMsgs, ticket) = synchronized(confirmLock) {
            val next = _messages.value.map {
                if (it.id == messageId) it.copy(actionsResolved = true, actionsConfirmed = false) else it
            }
            _messages.value = next; val sid = _activeSessionId.value
            Triple(sid, next, SelfAgentSessionPersistQueue.nextTicket(sid))
        }
        context?.applicationContext?.let { SelfAgentSessionPersistQueue.enqueueOrdered(it, activeId, nextMsgs, ticket, _sessions) }
    }
    fun trimMemoryCaches() = synchronized(confirmLock) { turnAttachments.clear() }
    suspend fun undoLastMutation(
        context: Context, repository: MinusOneRepository, ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<String> {
        val (snap, targetId, mismatch) = synchronized(confirmLock) {
            val activeId = _activeSessionId.value
            val s = _undoSnapshot.value ?: SelfAgentUndoAndApprovalSupport.getSessionUndoSnapshot(activeId)
            val sid = s?.targetSessionId?.ifBlank { null } ?: activeId
            Triple(s, sid, s != null && s.targetSessionId.isNotBlank() && s.targetSessionId != activeId)
        }
        if (snap == null) return Result.failure(IllegalStateException("暂无可撤销的操作快照"))
        if (mismatch) return Result.failure(IllegalStateException("撤销快照属于其他会话，请先切换回原会话"))
        val res = withContext(NonCancellable + ioDispatcher) { SelfAgentActionRunner.undoSnapshot(context, repository, snap) }
        if (res.isSuccess) {
            val notice = AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE, res.getOrThrow())
            SelfAgentUndoAndApprovalSupport.removeSessionUndoSnapshot(context, targetId, onlyIfOperationId = snap.operationId)
            val fgPersist: PendingSessionPersist? = synchronized(confirmLock) {
                if (_undoSnapshot.value?.operationId == snap.operationId) _undoSnapshot.value = null
                if (_activeSessionId.value == targetId) {
                    val next = _messages.value + notice; _messages.value = next
                    PendingSessionPersist(targetId, next, SelfAgentSessionPersistQueue.nextTicket(targetId))
                } else null
            }
            val bgAppend = fgPersist == null && synchronized(confirmLock) { !deletedSessions.contains(targetId) }
            SelfAgentSessionPersistQueue.persistConfirmResult(
                context, targetId, notice, fgPersist, bgAppend, _sessions, ioDispatcher
            )
        } else (res.exceptionOrNull() as? AgentUndoPartialException)?.let { partial ->
            val stored = SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(
                context, targetId, partial.retrySnapshot, snap.operationId
            )
            synchronized(confirmLock) { if (stored != null && _activeSessionId.value == targetId) _undoSnapshot.value = stored }
        }
        return res
    }
}

private fun isSessionActiveAndUnchangedLocked(expectedSid: String, expectedSeq: Long): Boolean =
    sessionMutationSeq.get() == expectedSeq &&
        _activeSessionId.value == expectedSid &&
        expectedSid !in deletedSessions &&
        !SelfAgentSessionPersistQueue.isTombstoned(expectedSid)

private fun seedSessionTurnState(
    expectedSid: String, expectedSeq: Long,
    modelLabel: String, cleanText: String, attachment: CapturedScreenAttachment?, assistantId: Long,
    switchNotice: String? = null
): Pair<String, List<AgentChatUiMessage>>? = synchronized(confirmLock) {
    if (!isSessionActiveAndUnchangedLocked(expectedSid, expectedSeq)) return@synchronized null
    val now = System.currentTimeMillis()
    val noticeMsg = switchNotice?.let {
        AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE, it, createdAtMs = now)
    }
    val userMsg = AgentChatUiMessage(
        msgIdGen.getAndIncrement(), AgentMessageRole.USER, cleanText,
        attachment = buildUserAttachSummary(attachment), createdAtMs = now
    )
    if (attachment != null) SelfAgentContextOptimizer.rememberAttachment(turnAttachments, expectedSid to userMsg.id, attachment)
    val placeholder = AgentChatUiMessage(
        id = assistantId, role = AgentMessageRole.ASSISTANT, text = "", modelLabel = modelLabel,
        isStreaming = true, isThinkingNow = true, streamingStatus = "正在连接 $modelLabel…", createdAtMs = now
    )
    sessionMutationSeq.incrementAndGet()
    val seed = _messages.value + listOfNotNull(noticeMsg, userMsg, placeholder)
    _messages.value = seed
    expectedSid to seed
}

private fun applyTurnDelta(
    runSessionId: String, current: List<AgentChatUiMessage>, id: Long,
    transform: (AgentChatUiMessage) -> AgentChatUiMessage
): List<AgentChatUiMessage> = synchronized(confirmLock) {
    val base = if (_activeSessionId.value == runSessionId) _messages.value else current
    val next = base.map { if (it.id == id) transform(it) else it }
    if (_activeSessionId.value == runSessionId) _messages.value = next
    next
}

private fun completeSessionTurnState(
    runSessionId: String, current: List<AgentChatUiMessage>, assistantId: Long
): PendingSessionPersist? = synchronized(confirmLock) {
    val base = when {
        _activeSessionId.value == runSessionId -> _messages.value
        detachedTurnMessages?.first == runSessionId -> detachedTurnMessages!!.second
        else -> current
    }
    if (detachedTurnMessages?.first == runSessionId) detachedTurnMessages = null
    val finalized = SelfAgentContextOptimizer.finalizeInterruptedList(base, assistantId)
    if (_activeSessionId.value == runSessionId) _messages.value = finalized
    activeJob = null; _isBusy.value = false
    if (deletedSessions.contains(runSessionId)) null
    else PendingSessionPersist(runSessionId, finalized, SelfAgentSessionPersistQueue.nextTicket(runSessionId))
}

private fun sessionSwitchedSendResult(): AgentSendResult = AgentSendResult(
    AgentSendOutcome.FAILED_PRECONDITION,
    acceptedIntoConversation = false,
    errorMessage = "当前会话已切换，已保留草稿"
)

private suspend fun resolveTurnCredentialOrAbort(
    context: Context,
    repository: MinusOneRepository,
    snapSid: String,
    snapSeq: Long,
    preResolvedCred: Triple<AiProviderProfile, String, String>?,
    llmDispatcher: CoroutineDispatcher,
    credentialResolver: suspend (Context, MinusOneRepository) -> Result<Triple<AiProviderProfile, String, String>>
): Pair<Triple<AiProviderProfile, String, String>?, AgentSendResult?> {
    if (preResolvedCred != null) return preResolvedCred to null
    val completedRef = java.util.concurrent.atomic.AtomicReference<Result<Triple<AiProviderProfile, String, String>>?>(null)
    val credResult = try {
        withContext(llmDispatcher) {
            credentialResolver(context, repository).also { completedRef.set(it) }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        completedRef.get() ?: throw cancelled
    }
    return credResult.fold(
        onSuccess = { it to null },
        onFailure = { err ->
            val sessionSwitched = synchronized(confirmLock) { !isSessionActiveAndUnchangedLocked(snapSid, snapSeq) }
            val result = if (sessionSwitched) {
                sessionSwitchedSendResult()
            } else {
                AgentSendResult(
                    AgentSendOutcome.FAILED_CREDENTIAL,
                    acceptedIntoConversation = false,
                    errorMessage = err.message ?: "模型配置无效"
                )
            }
            null to result
        }
    )
}

private fun resolveTurnSessionSnapshot(expectedSessionSnapshot: Pair<String, Long>?): Pair<String, Long> =
    expectedSessionSnapshot ?: synchronized(confirmLock) {
        _activeSessionId.value to sessionMutationSeq.get()
    }

private suspend fun runSendUserMessageLocked(
    context: Context, repository: MinusOneRepository, userText: String,
    attachment: CapturedScreenAttachment? = null, llmDispatcher: CoroutineDispatcher = Dispatchers.IO,
    streamExecutor: AgentStreamExecutor, preResolvedCred: Triple<AiProviderProfile, String, String>? = null,
    expectedSessionSnapshot: Pair<String, Long>? = null,
    credentialResolver: suspend (Context, MinusOneRepository) -> Result<Triple<AiProviderProfile, String, String>> = { ctx, repo ->
        resolveAgentTurnCredential(ctx, repo)
    },
    onTurnAccepted: () -> Unit = {}
): AgentSendResult {
    val cleanText = userText.trim()
    if (cleanText.isEmpty() && attachment == null) {
        return AgentSendResult(AgentSendOutcome.FAILED_PRECONDITION, acceptedIntoConversation = false)
    }
    _isBusy.value = true; activeJob = currentCoroutineContext()[Job]
    var seededTurn: Pair<String, List<AgentChatUiMessage>>? = null
    var guardMeta: TurnGuardResolution? = null
    var assistantId = 0L
    try {
        SelfAgentOrchestrator.ensureSessionsLoaded(context, llmDispatcher)
        val (snapSid, snapSeq) = resolveTurnSessionSnapshot(expectedSessionSnapshot)
        assistantId = msgIdGen.getAndIncrement()
        val (cred, credFailure) = resolveTurnCredentialOrAbort(
            context, repository, snapSid, snapSeq, preResolvedCred, llmDispatcher, credentialResolver
        )
        if (cred == null) return credFailure ?: sessionSwitchedSendResult()
        val (profile, model, apiKey) = cred
        val priv = withContext(llmDispatcher) { SelfAgentOrchestrator.loadPrivacy(context) }
        val snapMsgs = synchronized(confirmLock) {
            if (isSessionActiveAndUnchangedLocked(snapSid, snapSeq)) _messages.value else null
        } ?: return sessionSwitchedSendResult()
        val guard = withContext(llmDispatcher) {
            resolveTurnGuardState(context, snapSid, profile.baseUrl, snapMsgs, profile.id, apiKey)
        }
        val seeded = seedSessionTurnState(snapSid, snapSeq, model, cleanText, attachment, assistantId, guard.switchNotice)
            ?: return sessionSwitchedSendResult()
        guardMeta = guard; seededTurn = seeded
        onTurnAccepted()
        var streamError: String? = null
        runCatchingCancellable {
            val cutoff = maxOf(
                guard.effectiveHistoryCutoffId,
                SelfAgentUndoAndApprovalSupport.getPrivacyContextCutoff(seeded.first)
            )
            val cfg = AgentStreamConfig(
                context, repository, priv, profile, model, apiKey, cleanText, attachment,
                ioDispatcher = llmDispatcher,
                privacyProvider = { _privacy.value }, historyCutoffMessageId = cutoff,
                generationParams = com.example.globalminusone.system.ai.AiModelPoolStore.config.value.generationParams
            )
            runStreamingAgentLoop(cfg, assistantId, seeded.second, streamExecutor) { id, transform ->
                seededTurn = seededTurn!!.first to applyTurnDelta(seeded.first, seededTurn!!.second, id, transform)
            }
        }.onFailure { err ->
            streamError = err.message ?: err.javaClass.simpleName
            seededTurn = seeded.first to applyTurnDelta(seeded.first, seededTurn!!.second, assistantId) {
                logAndBuildCrashBubble(it, err)
            }
        }
        val finalAssistant = seededTurn?.second?.firstOrNull { it.id == assistantId }
        val failed = streamError != null || finalAssistant?.isError == true
        return if (failed) {
            AgentSendResult(
                outcome = AgentSendOutcome.FAILED_STREAM,
                acceptedIntoConversation = true,
                errorMessage = streamError ?: finalAssistant?.text
            )
        } else {
            AgentSendResult(AgentSendOutcome.SUCCEEDED, acceptedIntoConversation = true)
        }
    } finally {
        val pending = seededTurn?.let { completeSessionTurnState(it.first, it.second, assistantId) }
            ?: synchronized(confirmLock) { activeJob = null; _isBusy.value = false; null }
        if (pending != null) withContext(NonCancellable + llmDispatcher) {
            SelfAgentSessionPersistQueue.persistOrdered(
                context, pending.sessionId, pending.messages, pending.ticket, _sessions, llmDispatcher,
                guardMeta?.targetProviderKey, guardMeta?.isolationCutoffId
            )
        }
    }
}

private fun activateLoadedSessionLocked(session: PersistedAgentSession) {
    deletedSessions.remove(session.id); SelfAgentSessionPersistQueue.clearTombstone(session.id)
    _sessionsReady.value = true; _activeSessionId.value = session.id
    val uiMsgs = SelfAgentSessionStore.toUiMessages(session.messages); _messages.value = uiMsgs
    msgIdGen.updateAndGet { cur -> maxOf(cur, (uiMsgs.maxOfOrNull { it.id } ?: 0L) + 1L) }
    _undoSnapshot.value = SelfAgentUndoAndApprovalSupport.getSessionUndoSnapshot(session.id)
}

private const val REGEN_MISSING_IMAGE_NOTICE =
    "原消息仅含图片且缓存已失效，已保留会话，请重新附加截图后再试"

private data class RegenCandidateSnapshot(
    val sessionId: String,
    val mutationSeq: Long,
    val targetUser: AgentChatUiMessage?,
    val missingNotice: String?
)

private sealed interface RegenTrimOutcome {
    data object Skipped : RegenTrimOutcome
    data class MissingAttachment(val notice: String) : RegenTrimOutcome
    data class Trimmed(
        val userMessage: AgentChatUiMessage,
        val attachment: CapturedScreenAttachment?,
        val mutationSeq: Long
    ) : RegenTrimOutcome
}

private suspend fun runRegenerateLastReplyLocked(
    context: Context,
    repository: MinusOneRepository,
    llmDispatcher: CoroutineDispatcher,
    streamExecutor: AgentStreamExecutor,
    credentialResolver: suspend (Context, MinusOneRepository) -> Result<Triple<AiProviderProfile, String, String>>,
    onBeforeTrimmedResend: suspend () -> Unit
) {
    SelfAgentOrchestrator.ensureSessionsLoaded(context, llmDispatcher)
    val snap = inspectRegenCandidateSnapshot()
    if (snap.missingNotice != null) {
        enqueueRegenNoticeIfUnchanged(context, snap.sessionId, snap.mutationSeq, snap.missingNotice)
        return
    }
    if (snap.targetUser == null) return
    val cred = withContext(llmDispatcher) { credentialResolver(context, repository) }.getOrElse { err ->
        enqueueRegenNoticeIfUnchanged(
            context, snap.sessionId, snap.mutationSeq,
            "无法重新生成：${err.message ?: "模型配置无效"}（已保留原有回复）"
        )
        return
    }
    when (val trim = trimLastUserTurnForRegenIfUnchanged(snap.sessionId, snap.mutationSeq)) {
        RegenTrimOutcome.Skipped -> Unit
        is RegenTrimOutcome.MissingAttachment ->
            enqueueRegenNoticeIfUnchanged(context, snap.sessionId, snap.mutationSeq, trim.notice)
        is RegenTrimOutcome.Trimmed -> {
            onBeforeTrimmedResend()
            runSendUserMessageLocked(
                context = context,
                repository = repository,
                userText = trim.userMessage.text,
                attachment = trim.attachment,
                llmDispatcher = llmDispatcher,
                streamExecutor = streamExecutor,
                preResolvedCred = cred,
                expectedSessionSnapshot = snap.sessionId to trim.mutationSeq
            )
        }
    }
}

private fun inspectRegenCandidateSnapshot(): RegenCandidateSnapshot = synchronized(confirmLock) {
    val sid = _activeSessionId.value
    val seq = sessionMutationSeq.get()
    val cur = _messages.value
    val idx = cur.indexOfLast { it.role == AgentMessageRole.USER }
    if (idx < 0) return@synchronized RegenCandidateSnapshot(sid, seq, null, null)
    val lastUser = cur[idx]
    val cached = turnAttachments[sid to lastUser.id]
    if (lastUser.text.trim().isEmpty() && cached == null) {
        return@synchronized RegenCandidateSnapshot(sid, seq, null, REGEN_MISSING_IMAGE_NOTICE)
    }
    RegenCandidateSnapshot(sid, seq, lastUser, null)
}

private fun enqueueRegenNoticeIfUnchanged(context: Context, expectedSid: String, expectedSeq: Long, message: String) {
    val p = synchronized(confirmLock) {
        if (!isSessionActiveAndUnchangedLocked(expectedSid, expectedSeq)) return@synchronized null
        val next = _messages.value + AgentChatUiMessage(msgIdGen.getAndIncrement(), AgentMessageRole.SYSTEM_NOTICE, message)
        _messages.value = next
        PendingSessionPersist(expectedSid, next, SelfAgentSessionPersistQueue.nextTicket(expectedSid))
    } ?: return
    SelfAgentSessionPersistQueue.enqueueOrdered(context, p.sessionId, p.messages, p.ticket, _sessions)
}

private fun trimLastUserTurnForRegenIfUnchanged(
    expectedSid: String,
    expectedSeq: Long
): RegenTrimOutcome = synchronized(confirmLock) {
    if (!isSessionActiveAndUnchangedLocked(expectedSid, expectedSeq)) return@synchronized RegenTrimOutcome.Skipped
    val cur = _messages.value
    val idx = cur.indexOfLast { it.role == AgentMessageRole.USER }
    if (idx < 0) return@synchronized RegenTrimOutcome.Skipped
    val lastUser = cur[idx]
    val cached = turnAttachments[expectedSid to lastUser.id]
    if (lastUser.text.trim().isEmpty() && cached == null) {
        return@synchronized RegenTrimOutcome.MissingAttachment(REGEN_MISSING_IMAGE_NOTICE)
    }
    turnAttachments.remove(expectedSid to lastUser.id)
    _messages.value = cur.take(idx)
    val trimmedSeq = sessionMutationSeq.incrementAndGet()
    RegenTrimOutcome.Trimmed(lastUser, cached, trimmedSeq)
}

private fun beginMessageActionConfirm(
    messageId: Long
): Pair<String, List<com.example.globalminusone.data.agent.PendingAgentAction>>? = synchronized(confirmLock) {
    val msg = _messages.value.firstOrNull { it.id == messageId } ?: return@synchronized null
    if (msg.actionsResolved || msg.pendingActions.isEmpty()) return@synchronized null
    _messages.value = _messages.value.map { if (it.id == messageId) it.copy(actionsResolved = true, actionsConfirmed = true) else it }
    _activeSessionId.value to msg.pendingActions
}

private fun finishMessageActionConfirm(
    context: Context, originId: String, messageId: Long, res: AgentBatchCommitResult, notice: AgentChatUiMessage
): Pair<PendingSessionPersist?, Boolean> = synchronized(confirmLock) {
    val isDeleted = deletedSessions.contains(originId)
    if (!isDeleted) {
        res.undoSnapshot?.let { snap ->
            val stored = SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(context, originId, snap)
            if (_activeSessionId.value == originId) _undoSnapshot.value = stored
        }
    }
    if (_activeSessionId.value != originId) return@synchronized null to !isDeleted
    val updated = if (res.succeededCount > 0) _messages.value
    else _messages.value.map { if (it.id == messageId) it.copy(actionsConfirmed = false) else it }
    val next = updated + notice; _messages.value = next
    PendingSessionPersist(originId, next, SelfAgentSessionPersistQueue.nextTicket(originId)) to false
}

private fun reloadAgentFromBackupRestore(context: Context) {
    if (privacyLoaded) _privacy.value = loadAgentPrivacyPrefs(context)
    val shouldReload = synchronized(confirmLock) {
        if (!_sessionsReady.value) false else {
            activeJob?.cancel(); sessionMutationSeq.incrementAndGet(); _sessionsReady.value = false; true
        }
    }
    if (shouldReload) sessionIoScope.launch {
        runCatchingCancellable { SelfAgentOrchestrator.ensureSessionsLoaded(context) }.onFailure { err ->
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AGENT_SESSION_RESTORE_FAIL", "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}")
        }
    }
}

internal suspend fun awaitSelfAgentSessionIoForTest() {
    sessionIoScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
    SelfAgentSessionPersistQueue.awaitPendingEnqueuesForTest()
}

internal fun resetSelfAgentColdStartForTest() = synchronized(confirmLock) {
    _sessionsReady.value = false; _messages.value = emptyList(); msgIdGen.set(1L)
}
