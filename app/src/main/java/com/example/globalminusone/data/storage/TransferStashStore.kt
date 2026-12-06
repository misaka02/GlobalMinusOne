package com.example.globalminusone.data.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    fun addText(context: Context, text: String): Boolean {
        ensureLoaded(context)
        val res = TransferStashOperations.addTextChecked(stashItemsFlow.value, text)
        if (!res.accepted) return false
        saveItems(context, res.items)
        return true
    }

    fun stashCacheDir(context: Context): File =
        File(context.applicationContext.filesDir, "transfer_stash").apply { mkdirs() }

    @Synchronized
    fun addUri(
        context: Context,
        uriString: String,
        title: String,
        mimeType: String = "",
        localCachePath: String = ""
    ): Boolean {
        ensureLoaded(context)
        val res = TransferStashOperations.addUriChecked(
            stashItemsFlow.value, uriString, title, mimeType, localCachePath = localCachePath
        )
        if (!res.accepted) {
            cleanupRejectedStashCacheFile(context.applicationContext, stashItemsFlow.value, localCachePath)
            return false
        }
        saveItems(context, res.items)
        return true
    }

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
    fun restoreEncodedSnapshot(context: Context, encodedJson: String) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.decode(encodedJson))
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
