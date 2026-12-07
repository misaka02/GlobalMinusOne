package com.example.globalminusone.data.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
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

@Volatile private var stashLoaded = false
private val stashItemsFlow = MutableStateFlow<List<TransferStashItem>>(emptyList())
private val stashBurnAfterReadFlow = MutableStateFlow(false)
private val stashAutoExpireDaysFlow = MutableStateFlow(7)
private val stashPersistErrorFlow = MutableStateFlow<String?>(null)
private val pendingArtifactCleanup = ArrayList<TransferStashItem>()
private val stashPersistSeq = AtomicLong(0L)
private val stashBurnSeq = AtomicLong(0L)
private val stashExpireSeq = AtomicLong(0L)
private val stashPersistExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "GmoTransferStashPersist").apply { isDaemon = true }
}

internal fun resetTransferStashStoreForTest() {
    stashLoaded = false
    stashItemsFlow.value = emptyList()
    stashBurnAfterReadFlow.value = false
    stashAutoExpireDaysFlow.value = TransferStashStore.DEFAULT_EXPIRE_DAYS
    stashPersistErrorFlow.value = null
    synchronized(pendingArtifactCleanup) { pendingArtifactCleanup.clear() }
    stashPersistSeq.incrementAndGet()
    stashBurnSeq.incrementAndGet()
    stashExpireSeq.incrementAndGet()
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
        val pruned = TransferStashOperations.pruneExpiredUnpinned(rawList, expireDays, nowMs)
        stashItemsFlow.value = rawList
        stashBurnAfterReadFlow.value = prefs.getBoolean(KEY_BURN, false)
        stashAutoExpireDaysFlow.value = expireDays
        stashLoaded = true
        if (pruned != rawList) saveItems(context, pruned, nowMs)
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
        stashAutoExpireDaysFlow.value = sanitized
        val app = context.applicationContext
        val seq = stashExpireSeq.incrementAndGet()
        stashPersistExecutor.execute {
            if (seq != stashExpireSeq.get()) return@execute
            val ok = runCatching {
                app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_EXPIRE_DAYS, sanitized).commit()
            }.getOrDefault(false)
            if (!ok) stashPersistErrorFlow.value = "中转站设置保存失败，请检查存储空间"
        }
        val pruned = TransferStashOperations.pruneExpiredUnpinned(stashItemsFlow.value, sanitized)
        if (pruned != stashItemsFlow.value) saveItems(context, pruned)
    }

    @Synchronized
    fun addText(context: Context, text: String): Boolean =
        addTextToStashWithResult(context, text) == StashWriteOutcome.SAVED

    fun stashCacheDir(context: Context): File =
        File(context.applicationContext.filesDir, "transfer_stash").apply { mkdirs() }

    @Synchronized
    fun addUri(
        context: Context,
        uriString: String,
        title: String,
        mimeType: String = "",
        localCachePath: String = ""
    ): Boolean = addUriToStashWithResult(context, uriString, title, mimeType, localCachePath) == StashWriteOutcome.SAVED

    @Synchronized
    fun togglePin(context: Context, id: String) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.togglePin(stashItemsFlow.value, id))
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.remove(stashItemsFlow.value, id))
    }

    @Synchronized
    fun clearUnpinned(context: Context) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.clearUnpinned(stashItemsFlow.value))
    }

    @Synchronized
    fun restoreEncodedSnapshot(context: Context, encodedJson: String): Boolean {
        ensureLoaded(context)
        return commitTransferStashItemsSynchronously(context, TransferStashOperations.decode(encodedJson))
    }

    @Synchronized
    fun consumeAfterUse(context: Context, id: String) {
        ensureLoaded(context)
        val next = TransferStashOperations.consumeItem(stashItemsFlow.value, id, stashBurnAfterReadFlow.value)
        if (next != stashItemsFlow.value) saveItems(context, next)
    }

    private fun saveItems(
        context: Context,
        next: List<TransferStashItem>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cleaned = TransferStashOperations.pruneExpiredUnpinned(next, stashAutoExpireDaysFlow.value, nowMs)
        val previous = stashItemsFlow.value
        val dropped = TransferStashOperations.droppedItems(previous, cleaned)
        stashItemsFlow.value = cleaned
        if (dropped.isNotEmpty()) {
            synchronized(pendingArtifactCleanup) { pendingArtifactCleanup.addAll(dropped) }
            notifyDropListeners(dropped.mapTo(HashSet(dropped.size)) { it.id })
        }
        val app = context.applicationContext
        val encoded = TransferStashOperations.encode(cleaned)
        val seq = stashPersistSeq.incrementAndGet()
        stashPersistExecutor.execute {
            if (seq == stashPersistSeq.get()) {
                val committed = runCatching {
                    app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                        .edit().putString(KEY_ITEMS, encoded).commit()
                }.getOrDefault(false)
                if (!committed) {
                    stashPersistErrorFlow.value = "中转站内容落盘失败，请检查存储空间"
                } else if (seq == stashPersistSeq.get()) {
                    stashPersistErrorFlow.value = null
                    val toClean = synchronized(pendingArtifactCleanup) {
                        pendingArtifactCleanup.toList().also { pendingArtifactCleanup.clear() }
                    }
                    if (toClean.isNotEmpty()) {
                        cleanupDroppedStashArtifacts(app, toClean, stashItemsFlow.value)
                    }
                }
            }
        }
    }
}

internal fun addTextToStashWithResult(context: Context, text: String): StashWriteOutcome = synchronized(TransferStashStore) {
    TransferStashStore.ensureLoaded(context)
    val res = TransferStashOperations.addTextChecked(stashItemsFlow.value, text)
    if (!res.accepted) return@synchronized StashWriteOutcome.REJECTED_FULL
    if (commitTransferStashItemsSynchronously(context, res.items)) {
        StashWriteOutcome.SAVED
    } else {
        StashWriteOutcome.PERSIST_FAILED
    }
}

internal fun addUriToStashWithResult(
    context: Context,
    uriString: String,
    title: String,
    mimeType: String = "",
    localCachePath: String = ""
): StashWriteOutcome = synchronized(TransferStashStore) {
    TransferStashStore.ensureLoaded(context)
    val res = TransferStashOperations.addUriChecked(
        stashItemsFlow.value, uriString, title, mimeType, localCachePath = localCachePath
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

private fun commitTransferStashItemsSynchronously(
    context: Context,
    next: List<TransferStashItem>,
    rejectedCachePath: String = "",
    nowMs: Long = System.currentTimeMillis()
): Boolean {
    val previous = stashItemsFlow.value
    val cleaned = TransferStashOperations.pruneExpiredUnpinned(next, stashAutoExpireDaysFlow.value, nowMs)
    val app = context.applicationContext
    val encoded = TransferStashOperations.encode(cleaned)
    val previousEncoded = TransferStashOperations.encode(previous)
    val opSeq = stashPersistSeq.incrementAndGet()
    // 0=QUEUED, 1=RUNNING, 2=ABORTED_BEFORE_START, 3=DONE_OK, 4=DONE_FAIL, 5=WAIT_EXPIRED
    val execState = AtomicInteger(0)
    val prefs = app.getSharedPreferences("gmo_transfer_stash_v1", Context.MODE_PRIVATE)
    val future = stashPersistExecutor.submit(Callable {
        if (!execState.compareAndSet(0, 1)) return@Callable false
        val ok = runCatching { prefs.edit().putString("items_json", encoded).commit() }.getOrDefault(false)
        if (!execState.compareAndSet(1, if (ok) 3 else 4)) {
            handleTimedOutStashWriteCompletion(app, prefs, previousEncoded, opSeq, ok, rejectedCachePath)
        }
        ok
    })
    val (committed, asyncHandled) = awaitStashPersistFuture(future, execState, timeoutMs = 10_000L)
    if (!committed) {
        if (!asyncHandled && rejectedCachePath.isNotBlank()) {
            cleanupRejectedStashCacheFile(app, previous, rejectedCachePath)
        }
        stashPersistErrorFlow.value = "中转站内容落盘失败，请检查存储空间"
        return false
    }
    val dropped = TransferStashOperations.droppedItems(previous, cleaned)
    stashItemsFlow.value = cleaned
    stashPersistErrorFlow.value = null
    if (dropped.isNotEmpty()) {
        TransferStashStore.notifyDropListeners(dropped.mapTo(HashSet(dropped.size)) { it.id })
    }
    val toClean = synchronized(pendingArtifactCleanup) {
        if (dropped.isNotEmpty()) pendingArtifactCleanup.addAll(dropped)
        pendingArtifactCleanup.toList().also { pendingArtifactCleanup.clear() }
    }
    if (toClean.isNotEmpty()) {
        stashPersistExecutor.execute { cleanupDroppedStashArtifacts(app, toClean, cleaned) }
    }
    return true
}

private fun cleanupDroppedStashArtifacts(
    appContext: Context,
    dropped: List<TransferStashItem>,
    remaining: List<TransferStashItem>
) {
    val ownAuthority = "${appContext.packageName}.files"
    val rootDir = File(appContext.filesDir, "transfer_stash").canonicalFile
    dropped.forEach { entry ->
        entry.localCachePath.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                val f = File(raw).canonicalFile
                if (f.parentFile == rootDir && f.exists() &&
                    !StashSharePolicy.isCacheFileStillReferenced(remaining, f)
                ) {
                    f.delete()
                }
            }
        }
        if (entry.kind == TransferStashKind.URI && entry.uriString.isNotBlank() &&
            !StashSharePolicy.isExternalUriStillReferenced(remaining, entry.uriString)
        ) {
            val parsed = runCatching { Uri.parse(entry.uriString) }.getOrNull()
            if (parsed != null && parsed.authority != ownAuthority) {
                runCatching {
                    appContext.contentResolver.releasePersistableUriPermission(parsed, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }
}

private fun cleanupRejectedStashCacheFile(
    appContext: Context,
    items: List<TransferStashItem>,
    rawPath: String
) {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty()) return
    val rootDir = File(appContext.filesDir, "transfer_stash").canonicalFile
    runCatching {
        val f = File(trimmed).canonicalFile
        val stillReferenced = items.any { it.localCachePath.isNotBlank() && File(it.localCachePath).canonicalFile == f }
        if (f.parentFile == rootDir && !stillReferenced && f.exists()) f.delete()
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
