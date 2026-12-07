package com.example.globalminusone.data.storage

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import java.io.File

internal const val KEY_PENDING_CLEANUP = "pending_cleanup_json"

internal object StashSharePolicy {
    fun isAcceptableShareUri(
        scheme: String?,
        authority: String?,
        hasExplicitReadGrant: Boolean
    ): Boolean = scheme == "content" && !authority.isNullOrBlank() && hasExplicitReadGrant

    fun isCacheFileStillReferenced(
        remaining: List<TransferStashItem>,
        candidate: File
    ): Boolean = remaining.any { item ->
        item.localCachePath.isNotBlank() &&
            runCatching { File(item.localCachePath).canonicalFile == candidate }.getOrDefault(false)
    }

    fun isExternalUriStillReferenced(
        remaining: List<TransferStashItem>,
        uriString: String
    ): Boolean = uriString.isNotBlank() && remaining.any {
        it.kind == TransferStashKind.URI && it.uriString == uriString
    }

    fun shouldReleaseExternalUriPermission(
        entry: TransferStashItem,
        remaining: List<TransferStashItem>,
        ownAuthority: String,
        parsedAuthority: String?
    ): Boolean = entry.ownsPersistableUriGrant &&
        entry.kind == TransferStashKind.URI &&
        entry.uriString.isNotBlank() &&
        parsedAuthority != ownAuthority &&
        !isExternalUriStillReferenced(remaining, entry.uriString)
}

internal object StashArtifactCleanupCoordinator {
    private data class PendingCleanupEntry(
        val item: TransferStashItem,
        val droppedAtSeq: Long
    )

    private val pending = ArrayList<PendingCleanupEntry>()

    @Synchronized
    fun clearInMemory() {
        pending.clear()
    }

    @Synchronized
    fun loadPersisted(raw: String?): Boolean {
        val loaded = TransferStashOperations.decode(raw)
        if (loaded.isEmpty()) return pending.isNotEmpty()
        val seenIds = pending.mapTo(HashSet(pending.size)) { it.item.id }
        loaded.forEach { if (seenIds.add(it.id)) pending.add(PendingCleanupEntry(it, 0L)) }
        return pending.isNotEmpty()
    }

    @Synchronized
    fun mergePending(dropped: List<TransferStashItem>, droppedAtSeq: Long = 0L): List<TransferStashItem> {
        if (dropped.isEmpty()) return pending.map { it.item }
        val seenIds = pending.mapTo(HashSet(pending.size + dropped.size)) { it.item.id }
        dropped.forEach { if (seenIds.add(it.id)) pending.add(PendingCleanupEntry(it, droppedAtSeq)) }
        return pending.map { it.item }
    }

    @Synchronized
    fun snapshotPendingUpTo(maxSeq: Long = Long.MAX_VALUE): List<TransferStashItem> =
        pending.filter { it.droppedAtSeq <= maxSeq }.map { it.item }

    @Synchronized
    fun previewMerged(dropped: List<TransferStashItem>, maxSeq: Long = Long.MAX_VALUE): List<TransferStashItem> {
        val base = snapshotPendingUpTo(maxSeq)
        if (dropped.isEmpty()) return base
        val merged = ArrayList<TransferStashItem>(base.size + dropped.size)
        val seenIds = HashSet<String>(base.size + dropped.size)
        base.forEach { if (seenIds.add(it.id)) merged.add(it) }
        dropped.forEach { if (seenIds.add(it.id)) merged.add(it) }
        return merged
    }

    fun applyPendingToEditor(editor: SharedPreferences.Editor, items: List<TransferStashItem>) {
        if (items.isEmpty()) editor.remove(KEY_PENDING_CLEANUP)
        else editor.putString(KEY_PENDING_CLEANUP, TransferStashOperations.encode(items))
    }

    fun runCleanupPass(
        appContext: Context,
        prefs: SharedPreferences,
        remaining: List<TransferStashItem>,
        maxCommittedSeq: Long = Long.MAX_VALUE
    ) {
        val batch = synchronized(this) {
            pending.filter { it.droppedAtSeq <= maxCommittedSeq }.map { it.item }
        }
        if (batch.isEmpty()) return
        val failedIds = cleanupDroppedStashArtifacts(appContext, batch, remaining).mapTo(HashSet()) { it.id }
        val batchIds = batch.mapTo(HashSet(batch.size)) { it.id }
        val persistedRetained = synchronized(this) {
            val retained = pending.filter { it.item.id in failedIds || it.item.id !in batchIds }
                .distinctBy { it.item.id }
            pending.clear()
            pending.addAll(retained)
            retained.filter { it.droppedAtSeq <= maxCommittedSeq }.map { it.item }
        }
        runCatching {
            val ed = prefs.edit()
            if (persistedRetained.isEmpty()) ed.remove(KEY_PENDING_CLEANUP)
            else ed.putString(KEY_PENDING_CLEANUP, TransferStashOperations.encode(persistedRetained))
            ed.commit()
        }
    }

    fun cleanupFile(rootDir: File, entry: TransferStashItem, remaining: List<TransferStashItem>): Boolean {
        val raw = entry.localCachePath.takeIf { it.isNotBlank() } ?: return true
        return runCatching {
            val f = File(raw).canonicalFile
            val canDelete = f.parentFile == rootDir && f.exists() &&
                !StashSharePolicy.isCacheFileStillReferenced(remaining, f)
            if (canDelete) f.delete() || !f.exists() else true
        }.getOrDefault(false)
    }

    fun cleanupUriGrant(
        appContext: Context,
        ownAuthority: String,
        entry: TransferStashItem,
        remaining: List<TransferStashItem>
    ): Boolean {
        val parsed = runCatching { Uri.parse(entry.uriString) }.getOrNull() ?: return true
        val need = StashSharePolicy.shouldReleaseExternalUriPermission(entry, remaining, ownAuthority, parsed.authority)
        if (!need) return true
        return runCatching {
            appContext.contentResolver.releasePersistableUriPermission(parsed, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        }.getOrElse {
            runCatching {
                appContext.contentResolver.persistedUriPermissions.none { it.uri == parsed && it.isReadPermission }
            }.getOrDefault(false)
        }
    }
}

internal fun cleanupDroppedStashArtifacts(
    appContext: Context,
    dropped: List<TransferStashItem>,
    remaining: List<TransferStashItem>
): List<TransferStashItem> {
    val ownAuthority = "${appContext.packageName}.files"
    val rootDir = File(appContext.filesDir, "transfer_stash").canonicalFile
    return dropped.filter { entry ->
        val fileOk = StashArtifactCleanupCoordinator.cleanupFile(rootDir, entry, remaining)
        val uriOk = StashArtifactCleanupCoordinator.cleanupUriGrant(appContext, ownAuthority, entry, remaining)
        !fileOk || !uriOk
    }
}

internal fun cleanupRejectedStashCacheFile(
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
