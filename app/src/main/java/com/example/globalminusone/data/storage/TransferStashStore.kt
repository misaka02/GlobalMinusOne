package com.example.globalminusone.data.storage

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val PREF_NAME = "gmo_transfer_stash_v1"
private const val KEY_ITEMS = "items_json"
private const val KEY_BURN = "burn_after_read"
private const val KEY_EXPIRE_DAYS = "auto_expire_days"

@Volatile private var stashLoaded = false
private val stashItemsFlow = MutableStateFlow<List<TransferStashItem>>(emptyList())
private val stashBurnAfterReadFlow = MutableStateFlow(false)
private val stashAutoExpireDaysFlow = MutableStateFlow(7)
private val stashPersistErrorFlow = MutableStateFlow<String?>(null)
private val stashStateLock = Any()
private var syncPersistInFlight = false
private var repruneAfterSyncCommit = false
private val stashPersistSeq = AtomicLong(0L)
private val stashBurnSeq = AtomicLong(0L)
private val stashExpireSeq = AtomicLong(0L)
private val stashPersistExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "GmoTransferStashPersist").apply { isDaemon = true }
}

internal fun resetTransferStashStoreForTest() {
    synchronized(stashStateLock) {
        stashLoaded = false
        stashItemsFlow.value = emptyList()
        stashBurnAfterReadFlow.value = false
        stashAutoExpireDaysFlow.value = TransferStashStore.DEFAULT_EXPIRE_DAYS
        stashPersistErrorFlow.value = null
        syncPersistInFlight = false
        repruneAfterSyncCommit = false
        StashArtifactCleanupCoordinator.clearInMemory()
        stashPersistSeq.incrementAndGet()
        stashBurnSeq.incrementAndGet()
        stashExpireSeq.incrementAndGet()
    }
}

internal fun clearTransferStashPersistError() {
    stashPersistErrorFlow.value = null
}

internal fun flushTransferStashPersistenceForTest() {
    stashPersistExecutor.submit { }.get(5, TimeUnit.SECONDS)
}

internal object TransferStashStore {
    private const val PREF_NAME = "gmo_transfer_stash_v1"
    private const val KEY_ITEMS = "items_json"
    private const val KEY_BURN = "burn_after_read"
    private const val KEY_EXPIRE_DAYS = "auto_expire_days"
    const val DEFAULT_EXPIRE_DAYS = 7

    val items: StateFlow<List<TransferStashItem>> = stashItemsFlow.asStateFlow()
    val burnAfterRead: StateFlow<Boolean> = stashBurnAfterReadFlow.asStateFlow()
    val autoExpireDays: StateFlow<Int> = stashAutoExpireDaysFlow.asStateFlow()
    val lastPersistError: StateFlow<String?> = stashPersistErrorFlow.asStateFlow()

    private val dropListeners = CopyOnWriteArrayList<(Set<String>) -> Unit>()

    init {
        com.example.globalminusone.data.backup.CompanionBackupRegistry.registerPostRestoreListener { ctx ->
            val wasLoaded = synchronized(stashStateLock) {
                val cur = stashLoaded
                if (cur) stashLoaded = false
                cur
            }
            if (wasLoaded) ensureLoaded(ctx)
        }
    }

    fun registerDropListener(listener: (Set<String>) -> Unit) {
        dropListeners.addIfAbsent(listener)
    }

    internal fun notifyDropListeners(droppedIds: Set<String>) {
        if (droppedIds.isEmpty()) return
        dropListeners.forEach { listener -> runCatching { listener(droppedIds) } }
    }

    @Synchronized
    fun ensureLoaded(context: Context, nowMs: Long = System.currentTimeMillis()) {
        if (stashLoaded) {
            pruneExpiredIfNeeded(context, nowMs)
            return
        }
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val rawList = TransferStashOperations.decode(prefs.getString(KEY_ITEMS, null))
        val expireDays = prefs.getInt(KEY_EXPIRE_DAYS, DEFAULT_EXPIRE_DAYS)
        val hasPendingCleanup = StashArtifactCleanupCoordinator.loadPersisted(
            prefs.getString(KEY_PENDING_CLEANUP, null)
        )
        val pruned = synchronized(stashStateLock) {
            stashItemsFlow.value = rawList
            stashBurnAfterReadFlow.value = prefs.getBoolean(KEY_BURN, false)
            stashAutoExpireDaysFlow.value = expireDays
            stashLoaded = true
            TransferStashOperations.pruneExpiredUnpinned(rawList, expireDays, nowMs)
        }
        if (pruned != rawList) {
            saveItems(context, pruned, nowMs)
        } else if (hasPendingCleanup) {
            val app = context.applicationContext
            stashPersistExecutor.execute {
                StashArtifactCleanupCoordinator.runCleanupPass(app, prefs, rawList, maxCommittedSeq = 0L)
            }
        }
    }

    @Synchronized
    fun pruneExpiredIfNeeded(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!stashLoaded) {
            ensureLoaded(context, nowMs)
            return true
        }
        val expireDays = stashAutoExpireDaysFlow.value
        if (expireDays <= 0 || stashItemsFlow.value.isEmpty()) return false
        val pruned = TransferStashOperations.pruneExpiredUnpinned(stashItemsFlow.value, expireDays, nowMs)
        if (pruned == stashItemsFlow.value) return false
        saveItems(context, pruned, nowMs)
        return true
    }

    @Synchronized
    fun setBurnAfterRead(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        stashBurnAfterReadFlow.value = enabled
        val app = context.applicationContext
        val seq = stashBurnSeq.incrementAndGet()
        stashPersistExecutor.execute {
            if (seq != stashBurnSeq.get()) return@execute
            val ok = runCatching {
                app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_BURN, enabled).commit()
            }.getOrDefault(false)
            if (!ok) stashPersistErrorFlow.value = "中转站设置保存失败，请检查存储空间"
        }
    }

    @Synchronized
    fun setAutoExpireDays(context: Context, days: Int) {
        ensureLoaded(context)
        val sanitized = days.coerceAtLeast(0)
        val app = context.applicationContext
        val (seq, expectedPersistSeq) = synchronized(stashStateLock) {
            stashExpireSeq.incrementAndGet() to stashPersistSeq.get()
        }
        stashPersistExecutor.execute {
            if (seq == stashExpireSeq.get()) commitAutoExpireDaysOnExecutor(app, sanitized, expectedPersistSeq, seq)
        }
    }

    @Synchronized fun addText(context: Context, text: String): Boolean =
        addTextToStashWithResult(context, text) == StashWriteOutcome.SAVED
    fun stashCacheDir(context: Context): File =
        File(context.applicationContext.filesDir, "transfer_stash").apply { mkdirs() }
    @Synchronized fun addUri(context: Context, uriString: String, title: String, mimeType: String = "",
        localCachePath: String = ""): Boolean =
        addUriToStashWithResult(context, uriString, title, mimeType, localCachePath) == StashWriteOutcome.SAVED
    @Synchronized fun togglePin(context: Context, id: String) {
        ensureLoaded(context); saveItems(context, TransferStashOperations.togglePin(stashItemsFlow.value, id))
    }
    @Synchronized fun remove(context: Context, id: String) {
        ensureLoaded(context); saveItems(context, TransferStashOperations.remove(stashItemsFlow.value, id))
    }
    @Synchronized fun clearUnpinned(context: Context) {
        ensureLoaded(context); saveItems(context, TransferStashOperations.clearUnpinned(stashItemsFlow.value))
    }
    @Synchronized fun restoreEncodedSnapshot(context: Context, encodedJson: String): Boolean {
        ensureLoaded(context); return commitTransferStashItemsSynchronously(context, TransferStashOperations.decode(encodedJson))
    }
    @Synchronized fun consumeAfterUse(context: Context, id: String) {
        ensureLoaded(context)
        val next = TransferStashOperations.consumeItem(stashItemsFlow.value, id, stashBurnAfterReadFlow.value)
        if (next != stashItemsFlow.value) saveItems(context, next)
    }

    private fun saveItems(context: Context, next: List<TransferStashItem>, nowMs: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        val dropped = synchronized(stashStateLock) {
            val cleaned = TransferStashOperations.pruneExpiredUnpinned(next, stashAutoExpireDaysFlow.value, nowMs)
            val diff = TransferStashOperations.droppedItems(stashItemsFlow.value, cleaned)
            enqueueItemsSaveUnderStateLock(app, cleaned, diff)
            diff
        }
        if (dropped.isNotEmpty()) notifyDropListeners(dropped.mapTo(HashSet(dropped.size)) { it.id })
    }
}

private fun enqueueItemsSaveUnderStateLock(
    app: Context,
    cleaned: List<TransferStashItem>,
    dropped: List<TransferStashItem>
) {
    val seq = stashPersistSeq.incrementAndGet()
    StashArtifactCleanupCoordinator.mergePending(dropped, seq)
    stashItemsFlow.value = cleaned
    val encoded = TransferStashOperations.encode(cleaned)
    stashPersistExecutor.execute {
        if (seq != stashPersistSeq.get()) return@execute
        val prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val pendingSnapshot = StashArtifactCleanupCoordinator.snapshotPendingUpTo(seq)
        val ed = prefs.edit().putString(KEY_ITEMS, encoded)
        StashArtifactCleanupCoordinator.applyPendingToEditor(ed, pendingSnapshot)
        val ok = runCatching { ed.commit() }.getOrDefault(false)
        if (!ok) {
            stashPersistErrorFlow.value = "中转站内容落盘失败，请检查存储空间"
        } else if (synchronized(stashStateLock) { seq == stashPersistSeq.get() }) {
            stashPersistErrorFlow.value = null
            StashArtifactCleanupCoordinator.runCleanupPass(app, prefs, cleaned, maxCommittedSeq = seq)
        }
    }
}

internal fun clearUnpinnedStashSynchronously(context: Context): Boolean = synchronized(TransferStashStore) {
    TransferStashStore.ensureLoaded(context)
    commitTransferStashItemsSynchronously(context, TransferStashOperations.clearUnpinned(stashItemsFlow.value))
}

internal fun addTextToStashWithResult(context: Context, text: String): StashWriteOutcome =
    synchronized(TransferStashStore) {
        TransferStashStore.ensureLoaded(context)
        val res = TransferStashOperations.addTextChecked(stashItemsFlow.value, text)
        if (!res.accepted) return@synchronized StashWriteOutcome.REJECTED_FULL
        if (commitTransferStashItemsSynchronously(context, res.items)) StashWriteOutcome.SAVED
        else StashWriteOutcome.PERSIST_FAILED
    }

internal fun addUriToStashWithResult(
    context: Context,
    uriString: String,
    title: String,
    mimeType: String = "",
    localCachePath: String = "",
    ownsPersistableUriGrant: Boolean = false
): StashWriteOutcome = synchronized(TransferStashStore) {
    TransferStashStore.ensureLoaded(context)
    val res = TransferStashOperations.addUriChecked(
        stashItemsFlow.value, uriString, title, mimeType, localCachePath = localCachePath,
        ownsPersistableUriGrant = ownsPersistableUriGrant
    )
    if (!res.accepted) {
        cleanupRejectedStashCacheFile(context.applicationContext, stashItemsFlow.value, localCachePath)
        return@synchronized StashWriteOutcome.REJECTED_FULL
    }
    if (commitTransferStashItemsSynchronously(context, res.items, localCachePath)) {
        StashWriteOutcome.SAVED
    } else {
        StashWriteOutcome.PERSIST_FAILED
    }
}

private fun commitAutoExpireDaysOnExecutor(
    app: Context,
    sanitized: Int,
    expectedPersistSeq: Long,
    expireSeq: Long
) {
    val (snapshotItems, seqMatchesAtStart) = synchronized(stashStateLock) {
        stashItemsFlow.value to (expectedPersistSeq == stashPersistSeq.get())
    }
    val pruned = TransferStashOperations.pruneExpiredUnpinned(snapshotItems, sanitized)
    val pruneActive = seqMatchesAtStart && pruned != snapshotItems
    val dropped = if (pruneActive) TransferStashOperations.droppedItems(snapshotItems, pruned) else emptyList()
    val pendingAfter = if (pruneActive) {
        StashArtifactCleanupCoordinator.previewMerged(dropped, expectedPersistSeq)
    } else emptyList()
    val prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    val committed = runCatching {
        val ed = prefs.edit().putInt(KEY_EXPIRE_DAYS, sanitized)
        if (pruneActive) {
            ed.putString(KEY_ITEMS, TransferStashOperations.encode(pruned))
            StashArtifactCleanupCoordinator.applyPendingToEditor(ed, pendingAfter)
        }
        ed.commit()
    }.getOrDefault(false)
    if (!committed) {
        stashPersistErrorFlow.value = "中转站设置保存失败，请检查存储空间"
        return
    }
    val (notifyDropped, runCleanupNow) = finalizeAutoExpireUnderStateLock(
        app, sanitized, expectedPersistSeq, expireSeq, pruneActive, pruned, dropped
    )
    if (notifyDropped.isNotEmpty()) TransferStashStore.notifyDropListeners(notifyDropped)
    if (runCleanupNow) StashArtifactCleanupCoordinator.runCleanupPass(app, prefs, pruned, expectedPersistSeq)
}

@Suppress("LongParameterList", "ReturnCount")
private fun finalizeAutoExpireUnderStateLock(
    app: Context,
    sanitized: Int,
    expectedPersistSeq: Long,
    expireSeq: Long,
    pruneActive: Boolean,
    pruned: List<TransferStashItem>,
    dropped: List<TransferStashItem>
): Pair<Set<String>, Boolean> = synchronized(stashStateLock) {
    if (expireSeq == stashExpireSeq.get()) stashAutoExpireDaysFlow.value = sanitized
    if (!pruneActive) return@synchronized emptySet<String>() to false
    if (expectedPersistSeq == stashPersistSeq.get()) {
        stashItemsFlow.value = pruned
        stashPersistErrorFlow.value = null
        StashArtifactCleanupCoordinator.mergePending(dropped, expectedPersistSeq)
        return@synchronized dropped.mapTo(HashSet(dropped.size)) { it.id } to true
    }
    if (syncPersistInFlight) {
        repruneAfterSyncCommit = true
        return@synchronized emptySet<String>() to false
    }
    val cur = stashItemsFlow.value
    val rePruned = TransferStashOperations.pruneExpiredUnpinned(cur, sanitized)
    if (rePruned == cur) return@synchronized emptySet<String>() to false
    val reDropped = TransferStashOperations.droppedItems(cur, rePruned)
    enqueueItemsSaveUnderStateLock(app, rePruned, reDropped)
    reDropped.mapTo(HashSet(reDropped.size)) { it.id } to false
}

private fun commitTransferStashItemsSynchronously(
    context: Context,
    next: List<TransferStashItem>,
    rejectedCachePath: String = "",
    nowMs: Long = System.currentTimeMillis()
): Boolean {
    val app = context.applicationContext
    val prep = synchronized(stashStateLock) {
        syncPersistInFlight = true
        repruneAfterSyncCommit = false
        val prev = stashItemsFlow.value
        val cln = TransferStashOperations.pruneExpiredUnpinned(next, stashAutoExpireDaysFlow.value, nowMs)
        val drp = TransferStashOperations.droppedItems(prev, cln)
        val seq = stashPersistSeq.incrementAndGet()
        val pend = StashArtifactCleanupCoordinator.previewMerged(drp, seq)
        SyncStashCommitPrep(prev, cln, drp, pend, seq)
    }
    val encoded = TransferStashOperations.encode(prep.cleaned)
    val previousEncoded = TransferStashOperations.encode(prep.previous)
    // 0=QUEUED, 1=RUNNING, 2=ABORTED_BEFORE_START, 3=DONE_OK, 4=DONE_FAIL, 5=WAIT_EXPIRED
    val execState = AtomicInteger(0)
    val prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    val future = stashPersistExecutor.submit(Callable {
        if (!execState.compareAndSet(0, 1)) return@Callable false
        val ok = runCatching {
            val ed = prefs.edit().putString(KEY_ITEMS, encoded)
            StashArtifactCleanupCoordinator.applyPendingToEditor(ed, prep.pendingAfter)
            ed.commit()
        }.getOrDefault(false)
        if (!execState.compareAndSet(1, if (ok) 3 else 4)) {
            handleTimedOutStashWriteCompletion(app, prefs, previousEncoded, prep.opSeq, ok, rejectedCachePath)
        }
        ok
    })
    val (committed, asyncHandled) = awaitStashPersistFuture(future, execState, timeoutMs = 10_000L)
    if (!committed) {
        val extraDropped = synchronized(stashStateLock) {
            syncPersistInFlight = false
            triggerPendingRepruneLocked(app, stashItemsFlow.value)
        }
        if (extraDropped.isNotEmpty()) TransferStashStore.notifyDropListeners(extraDropped)
        if (!asyncHandled && rejectedCachePath.isNotBlank()) {
            cleanupRejectedStashCacheFile(app, prep.previous, rejectedCachePath)
        }
        stashPersistErrorFlow.value = "中转站内容落盘失败，请检查存储空间"
        return false
    }
    publishCommittedSyncStash(app, prefs, prep.cleaned, prep.dropped, prep.opSeq)
    return true
}

private fun triggerPendingRepruneLocked(app: Context, baseItems: List<TransferStashItem>): Set<String> {
    if (!repruneAfterSyncCommit) return emptySet()
    repruneAfterSyncCommit = false
    val rePruned = TransferStashOperations.pruneExpiredUnpinned(baseItems, stashAutoExpireDaysFlow.value)
    if (rePruned == baseItems) return emptySet()
    val reDropped = TransferStashOperations.droppedItems(baseItems, rePruned)
    enqueueItemsSaveUnderStateLock(app, rePruned, reDropped)
    return reDropped.mapTo(HashSet(reDropped.size)) { it.id }
}

private data class SyncStashCommitPrep(
    val previous: List<TransferStashItem>,
    val cleaned: List<TransferStashItem>,
    val dropped: List<TransferStashItem>,
    val pendingAfter: List<TransferStashItem>,
    val opSeq: Long
)

private fun publishCommittedSyncStash(
    app: Context,
    prefs: android.content.SharedPreferences,
    cleaned: List<TransferStashItem>,
    dropped: List<TransferStashItem>,
    opSeq: Long
) {
    val (mergedPending, extraDropped) = synchronized(stashStateLock) {
        syncPersistInFlight = false
        stashItemsFlow.value = cleaned
        stashPersistErrorFlow.value = null
        val pend = StashArtifactCleanupCoordinator.mergePending(dropped, opSeq)
        pend to triggerPendingRepruneLocked(app, cleaned)
    }
    val allNotified = dropped.mapTo(HashSet(dropped.size + extraDropped.size)) { it.id }.apply { addAll(extraDropped) }
    if (allNotified.isNotEmpty()) TransferStashStore.notifyDropListeners(allNotified)
    if (mergedPending.isNotEmpty()) {
        stashPersistExecutor.execute {
            StashArtifactCleanupCoordinator.runCleanupPass(app, prefs, cleaned, maxCommittedSeq = opSeq)
        }
    }
}

internal fun awaitStashPersistFuture(
    future: Future<Boolean>,
    execState: AtomicInteger,
    timeoutMs: Long
): Pair<Boolean, Boolean> = try {
    future.get(timeoutMs, TimeUnit.MILLISECONDS) to false
} catch (_: InterruptedException) {
    Thread.currentThread().interrupt()
    handleStashWaitTimeoutOrInterrupt(future, execState)
} catch (_: ExecutionException) {
    false to false
} catch (_: TimeoutException) {
    handleStashWaitTimeoutOrInterrupt(future, execState)
}

private fun handleStashWaitTimeoutOrInterrupt(
    future: Future<Boolean>,
    execState: AtomicInteger
): Pair<Boolean, Boolean> {
    future.cancel(false)
    if (execState.compareAndSet(0, 2)) return false to false
    if (execState.compareAndSet(1, 5)) return false to true
    return (execState.get() == 3) to false
}

@Suppress("LongParameterList")
private fun handleTimedOutStashWriteCompletion(
    app: Context,
    prefs: android.content.SharedPreferences,
    previousEncoded: String,
    opSeq: Long,
    ok: Boolean,
    rejectedCachePath: String
) {
    val safeToClean = !ok || (
        opSeq == stashPersistSeq.get() &&
            runCatching { prefs.edit().putString("items_json", previousEncoded).commit() }.getOrDefault(false)
        )
    if (safeToClean && rejectedCachePath.isNotBlank()) {
        cleanupRejectedStashCacheFile(app, stashItemsFlow.value, rejectedCachePath)
    }
}
