package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentDeletedCardBackup
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.storage.TransferStashStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File

private const val MAX_TRACKED_UNDO_SESSIONS = 8
private const val AGENT_UNDO_STASH_ROOT = "agent_undo_stash"
internal const val ARG_RESOLVED_PAGE_ID = "resolvedPageId"
internal const val ARG_RESOLVED_TARGET_PAGE_ID = "resolvedTargetPageId"
internal const val ARG_STAGED_LAYOUT_REV = "stagedLayoutRev"

internal data class AgentUndoRestoreReport(
    val failedItems: List<String>
) {
    val isComplete: Boolean get() = failedItems.isEmpty()
}

/**
 * Cohesive lifecycle coordinator for Self-Agent undo snapshots (keyed per session and per
 * operationId), privacy-revocation history cutoffs, and stable page-ID binding on approved actions.
 */
internal object SelfAgentUndoAndApprovalSupport {
    private val lock = Any()
    private val snapshotsBySession = LinkedHashMap<String, AgentUndoSnapshot>()
    private val privacyContextCutoffBySession = LinkedHashMap<String, Long>()

    fun putSessionUndoSnapshot(
        context: Context,
        sessionId: String,
        snapshot: AgentUndoSnapshot
    ): AgentUndoSnapshot {
        val tagged = snapshot.copy(targetSessionId = sessionId)
        val evictedOps = ArrayList<String>(2)
        synchronized(lock) {
            snapshotsBySession.remove(sessionId)?.let { prev ->
                if (prev.operationId != tagged.operationId) evictedOps += prev.operationId
            }
            snapshotsBySession[sessionId] = tagged
            while (snapshotsBySession.size > MAX_TRACKED_UNDO_SESSIONS) {
                val oldestKey = snapshotsBySession.keys.firstOrNull() ?: break
                snapshotsBySession.remove(oldestKey)?.let { evictedOps += it.operationId }
            }
        }
        evictedOps.forEach { clearUndoStashForOperation(context, it) }
        return tagged
    }

    fun getSessionUndoSnapshot(sessionId: String): AgentUndoSnapshot? = synchronized(lock) {
        snapshotsBySession[sessionId]
    }

    fun removeSessionUndoSnapshot(
        context: Context,
        sessionId: String,
        onlyIfOperationId: String? = null
    ) {
        val removed = synchronized(lock) {
            val cur = snapshotsBySession[sessionId] ?: return@synchronized null
            if (onlyIfOperationId != null && cur.operationId != onlyIfOperationId) return@synchronized null
            snapshotsBySession.remove(sessionId)
        }
        removed?.let { clearUndoStashForOperation(context, it.operationId) }
    }

    fun recordPrivacyContextCutoff(sessionId: String, lastMessageId: Long) {
        if (sessionId.isBlank() || lastMessageId <= 0L) return
        synchronized(lock) {
            val prev = privacyContextCutoffBySession[sessionId] ?: 0L
            if (lastMessageId > prev) privacyContextCutoffBySession[sessionId] = lastMessageId
        }
    }

    fun getPrivacyContextCutoff(sessionId: String): Long = synchronized(lock) {
        privacyContextCutoffBySession[sessionId] ?: 0L
    }

    fun clearSessionCutoff(sessionId: String) {
        synchronized(lock) { privacyContextCutoffBySession.remove(sessionId) }
    }

    fun resetForTests() {
        synchronized(lock) {
            snapshotsBySession.clear()
            privacyContextCutoffBySession.clear()
        }
    }

    fun undoStashRootDir(context: Context): File =
        File(context.applicationContext.cacheDir, AGENT_UNDO_STASH_ROOT)

    fun undoStashDirForOperation(context: Context, operationId: String): File {
        val safeId = operationId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
        return File(undoStashRootDir(context), safeId)
    }

    fun clearUndoStashForOperation(context: Context, operationId: String) {
        if (operationId.isBlank()) return
        runCatching { undoStashDirForOperation(context, operationId).deleteRecursively() }
    }

    fun restoreSecondaryUndoState(
        context: Context,
        snapshot: AgentUndoSnapshot
    ): AgentUndoRestoreReport {
        val failures = ArrayList<String>()
        restoreStashBackupFiles(snapshot.preTransferStashFilePaths, failures)
        snapshot.preTransferStashJson?.let { raw ->
            runCatching { TransferStashStore.restoreEncodedSnapshot(context, raw) }
                .onFailure { failures += "中转站条目清单" }
        }
        if (snapshot.deletedCards.isNotEmpty()) {
            restoreDeletedCardBackups(context, snapshot.deletedCards, failures)
        }
        snapshot.preAccessibilityKeepAlive?.let { prev ->
            runCatching {
                com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore.setEnabled(context, prev)
            }.onFailure { failures += "无障碍保活开关" }
        }
        if (snapshot.installedCardIdsToRemove.isNotEmpty()) {
            val store = CustomCardPackageStore.forAppFilesDir(context.filesDir)
            snapshot.installedCardIdsToRemove.forEach { cardId ->
                val ok = runCatching { store.deleteCard(cardId) }.getOrDefault(false)
                if (!ok) failures += "卸载新增卡片($cardId)"
            }
        }
        if (failures.none { it.startsWith("中转站附件") }) {
            clearUndoStashForOperation(context, snapshot.operationId)
        }
        return AgentUndoRestoreReport(failures)
    }

    fun attachStablePageBindings(
        repo: MinusOneRepository,
        args: JsonObject,
        includeTargetPage: Boolean = false
    ): JsonObject {
        val state = repo.state.value
        val pages = state.pages
        val extra = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        val srcIdx = (args["pageIndex"] as? JsonPrimitive)?.intOrNull ?: state.currentPageIndex
        if (srcIdx in pages.indices && (args[ARG_RESOLVED_PAGE_ID] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) {
            extra[ARG_RESOLVED_PAGE_ID] = JsonPrimitive(pages[srcIdx].id)
        }
        if (includeTargetPage) {
            val tgtIdx = (args["targetPageIndex"] as? JsonPrimitive)?.intOrNull ?: srcIdx
            if (tgtIdx in pages.indices &&
                (args[ARG_RESOLVED_TARGET_PAGE_ID] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()
            ) {
                extra[ARG_RESOLVED_TARGET_PAGE_ID] = JsonPrimitive(pages[tgtIdx].id)
            }
        }
        extra[ARG_STAGED_LAYOUT_REV] = JsonPrimitive(pages.joinToString(",") { it.id })
        return if (extra.isEmpty()) args else JsonObject(args + extra)
    }

    fun resolveBoundPageIndex(
        repo: MinusOneRepository,
        args: JsonObject,
        idKey: String = ARG_RESOLVED_PAGE_ID,
        indexKey: String = "pageIndex",
        fallbackIndex: Int? = null
    ): Int {
        val pages = repo.state.value.pages
        val boundId = (args[idKey] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (boundId.isNotEmpty()) {
            val idx = pages.indexOfFirst { it.id == boundId }
            check(idx in pages.indices) { "批准时绑定的页面已不存在或已变更：$boundId" }
            return idx
        }
        val rawIdx = (args[indexKey] as? JsonPrimitive)?.intOrNull ?: fallbackIndex
        check(rawIdx != null && rawIdx in pages.indices) { "页码越界：${rawIdx ?: "缺失"}" }
        return rawIdx
    }

    private fun restoreStashBackupFiles(
        backupPaths: Map<String, String>,
        failures: MutableList<String>
    ) {
        backupPaths.forEach { (origPath, backupPath) ->
            val backupFile = File(backupPath)
            if (!backupFile.isFile) {
                failures += "中转站附件(${File(origPath).name} 缓存已缺失)"
                return@forEach
            }
            val ok = runCatching {
                val target = File(origPath).apply { parentFile?.mkdirs() }
                backupFile.inputStream().use { input -> target.outputStream().use { out -> input.copyTo(out) } }
                backupFile.delete()
                true
            }.getOrDefault(false)
            if (!ok) failures += "中转站附件(${File(origPath).name})"
        }
    }

    private fun restoreDeletedCardBackups(
        context: Context,
        backups: List<AgentDeletedCardBackup>,
        failures: MutableList<String>
    ) {
        val store = CustomCardPackageStore.forAppFilesDir(context.filesDir)
        backups.forEach { backup ->
            val ok = runCatching {
                val staged = store.inspectPackage(backup.zipBytes, "${backup.cardId}.zip").getOrThrow()
                store.commitImport(staged).getOrThrow()
                if (backup.storage.isNotEmpty()) {
                    store.writeStorage(backup.cardId, backup.storage).getOrThrow()
                }
                check(
                    store.updateInstallMeta(backup.cardId) { meta ->
                        meta.copy(enabled = backup.enabled, revokedPermissions = backup.revokedPermissions)
                    }
                ) { "meta update failed" }
                true
            }.getOrDefault(false)
            if (!ok) failures += "自定义卡片(${backup.cardId})"
        }
    }
}
