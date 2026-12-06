package com.example.globalminusone.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal object RestoreTransactionJournal {
    private const val JOURNAL_DIR = "native-backup-recovery"
    private const val LEGACY_JOURNAL_FILE = "restore-tx.journal"
    private const val TX_FILE_PREFIX = "restore-tx-"
    private const val TX_FILE_SUFFIX = ".journal"
    const val PHASE_IN_PROGRESS = "IN_PROGRESS"
    const val PHASE_ROLLBACK_FAILED = "ROLLBACK_FAILED"

    @Serializable
    data class Entry(
        val txId: String,
        val recoveryFileName: String,
        val assetDirName: String,
        val phase: String,
        val startedAtMs: Long,
        val detail: String = ""
    )

    private fun journalDir(filesDir: File): File = File(filesDir, JOURNAL_DIR)

    private fun legacyJournalFile(filesDir: File): File = File(journalDir(filesDir), LEGACY_JOURNAL_FILE)

    private fun journalFileForTx(filesDir: File, txId: String): File {
        val safeId = txId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(journalDir(filesDir), "$TX_FILE_PREFIX$safeId$TX_FILE_SUFFIX")
    }

    fun begin(filesDir: File, recoveryFileName: String, assetDirName: String): Entry {
        val entry = Entry(
            txId = UUID.randomUUID().toString(),
            recoveryFileName = recoveryFileName,
            assetDirName = assetDirName,
            phase = PHASE_IN_PROGRESS,
            startedAtMs = System.currentTimeMillis()
        )
        writeAtomic(journalFileForTx(filesDir, entry.txId), entry)
        return entry
    }

    fun markRollbackFailed(filesDir: File, entry: Entry, reason: String) {
        val updated = entry.copy(phase = PHASE_ROLLBACK_FAILED, detail = reason.take(200))
        writeAtomic(journalFileForTx(filesDir, entry.txId), updated)
    }

    fun completeAndClear(filesDir: File, txId: String) {
        val txFile = journalFileForTx(filesDir, txId)
        if (txFile.isFile) txFile.delete()
        val legacy = legacyJournalFile(filesDir)
        if (legacy.isFile && decodeEntry(legacy)?.txId == txId) legacy.delete()
    }

    fun dismissUnresolved(filesDir: File, txId: String): Boolean {
        var removed = false
        val txFile = journalFileForTx(filesDir, txId)
        if (txFile.isFile) removed = txFile.delete() || removed
        val legacy = legacyJournalFile(filesDir)
        if (legacy.isFile && decodeEntry(legacy)?.txId == txId) removed = legacy.delete() || removed
        return removed
    }

    fun listUnresolved(filesDir: File): List<Entry> {
        val dir = journalDir(filesDir)
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { file ->
            file.isFile && (file.name == LEGACY_JOURNAL_FILE ||
                (file.name.startsWith(TX_FILE_PREFIX) && file.name.endsWith(TX_FILE_SUFFIX)))
        }.orEmpty()
        return files.mapNotNull(::decodeEntry)
            .sortedWith(compareByDescending<Entry> { it.startedAtMs }.thenBy { it.txId })
    }

    fun readPending(filesDir: File): Entry? = listUnresolved(filesDir).firstOrNull()

    fun recoveryFileForName(filesDir: File, fileName: String): File? {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty() || File(trimmed).name != trimmed) return null
        if (!trimmed.startsWith("before-") || !trimmed.endsWith(".zip")) return null
        return File(journalDir(filesDir), trimmed).takeIf { it.isFile }
    }

    private fun decodeEntry(file: File): Entry? {
        if (!file.isFile || file.length() > 65_536L) return null
        return try {
            val raw = file.readText(Charsets.UTF_8)
            NativeBackupCodec.json.decodeFromString<Entry>(raw)
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun writeAtomic(target: File, entry: Entry) {
        val parent = target.parentFile ?: error("无效日志目录")
        check(parent.isDirectory || parent.mkdirs()) { "无法创建恢复事务日志目录" }
        val tmp = File(parent, "${target.name}.tmp")
        val encoded = NativeBackupCodec.json.encodeToString(entry).toByteArray(Charsets.UTF_8)
        try {
            tmp.outputStream().use {
                it.write(encoded)
                it.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }
}
