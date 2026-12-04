package com.example.globalminusone.data.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

internal object TransferStashStore {
    private const val PREF_NAME = "gmo_transfer_stash_v1"
    private const val KEY_ITEMS = "items_json"
    private const val KEY_BURN = "burn_after_read"
    private const val KEY_EXPIRE_DAYS = "auto_expire_days"
    const val DEFAULT_EXPIRE_DAYS = 7

    @Volatile private var loaded = false
    private val _items = MutableStateFlow<List<TransferStashItem>>(emptyList())
    private val _burnAfterRead = MutableStateFlow(false)
    private val _autoExpireDays = MutableStateFlow(DEFAULT_EXPIRE_DAYS)

    val items: StateFlow<List<TransferStashItem>> = _items.asStateFlow()
    val burnAfterRead: StateFlow<Boolean> = _burnAfterRead.asStateFlow()
    val autoExpireDays: StateFlow<Int> = _autoExpireDays.asStateFlow()

    private val dropListeners = CopyOnWriteArrayList<(Set<String>) -> Unit>()

    fun registerDropListener(listener: (Set<String>) -> Unit) {
        dropListeners.addIfAbsent(listener)
    }

    internal fun notifyDropListeners(droppedIds: Set<String>) {
        if (droppedIds.isEmpty()) return
        dropListeners.forEach { listener -> runCatching { listener(droppedIds) } }
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val rawList = TransferStashOperations.decode(prefs.getString(KEY_ITEMS, null))
        val expireDays = prefs.getInt(KEY_EXPIRE_DAYS, DEFAULT_EXPIRE_DAYS)
        val pruned = TransferStashOperations.pruneExpiredUnpinned(rawList, expireDays)
        _items.value = rawList
        _burnAfterRead.value = prefs.getBoolean(KEY_BURN, false)
        _autoExpireDays.value = expireDays
        loaded = true
        if (pruned != rawList) saveItems(context, pruned)
    }

    @Synchronized
    fun setBurnAfterRead(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        _burnAfterRead.value = enabled
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BURN, enabled).apply()
    }

    @Synchronized
    fun setAutoExpireDays(context: Context, days: Int) {
        ensureLoaded(context)
        val sanitized = days.coerceAtLeast(0)
        _autoExpireDays.value = sanitized
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_EXPIRE_DAYS, sanitized).apply()
        val pruned = TransferStashOperations.pruneExpiredUnpinned(_items.value, sanitized)
        if (pruned != _items.value) saveItems(context, pruned)
    }

    @Synchronized
    fun addText(context: Context, text: String): Boolean {
        ensureLoaded(context)
        val res = TransferStashOperations.addTextChecked(_items.value, text)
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
            _items.value, uriString, title, mimeType, localCachePath = localCachePath
        )
        if (!res.accepted) {
            cleanupRejectedStashCacheFile(context.applicationContext, _items.value, localCachePath)
            return false
        }
        saveItems(context, res.items)
        return true
    }

    @Synchronized
    fun togglePin(context: Context, id: String) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.togglePin(_items.value, id))
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.remove(_items.value, id))
    }

    @Synchronized
    fun clearUnpinned(context: Context) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.clearUnpinned(_items.value))
    }

    @Synchronized
    fun restoreEncodedSnapshot(context: Context, encodedJson: String) {
        ensureLoaded(context)
        saveItems(context, TransferStashOperations.decode(encodedJson))
    }

    @Synchronized
    fun consumeAfterUse(context: Context, id: String) {
        ensureLoaded(context)
        val next = TransferStashOperations.consumeItem(_items.value, id, _burnAfterRead.value)
        if (next != _items.value) saveItems(context, next)
    }

    private fun saveItems(context: Context, next: List<TransferStashItem>) {
        val cleaned = TransferStashOperations.pruneExpiredUnpinned(next, _autoExpireDays.value)
        val dropped = TransferStashOperations.droppedItems(_items.value, cleaned)
        _items.value = cleaned
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, TransferStashOperations.encode(cleaned)).apply()
        cleanupDroppedArtifacts(context.applicationContext, dropped)
    }

    private fun cleanupDroppedArtifacts(appContext: Context, dropped: List<TransferStashItem>) {
        if (dropped.isNotEmpty()) {
            notifyDropListeners(dropped.mapTo(HashSet(dropped.size)) { it.id })
        }
        val ownAuthority = "${appContext.packageName}.files"
        val rootDir = File(appContext.filesDir, "transfer_stash").canonicalFile
        dropped.forEach { entry ->
            entry.localCachePath.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching {
                    val f = File(raw).canonicalFile
                    if (f.parentFile == rootDir && f.exists()) f.delete()
                }
            }
            if (entry.kind == TransferStashKind.URI && entry.uriString.isNotBlank()) {
                val parsed = runCatching { Uri.parse(entry.uriString) }.getOrNull()
                if (parsed != null && parsed.authority != ownAuthority) {
                    runCatching {
                        appContext.contentResolver.releasePersistableUriPermission(parsed, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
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
