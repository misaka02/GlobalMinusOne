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
    private const val JOURNAL_FILE = "restore-tx.journal"
    private const val PHASE_IN_PROGRESS = "IN_PROGRESS"
    private const val PHASE_ROLLBACK_FAILED = "ROLLBACK_FAILED"

    @Serializable
    data class Entry(
        val txId: String,
        val recoveryFileName: String,
        val assetDirName: String,
        val phase: String,
        val startedAtMs: Long,
        val detail: String = ""
    )

    private fun journalFile(filesDir: File): File = File(File(filesDir, JOURNAL_DIR), JOURNAL_FILE)

    fun begin(filesDir: File, recoveryFileName: String, assetDirName: String): Entry {
        val entry = Entry(
            txId = UUID.randomUUID().toString(),
            recoveryFileName = recoveryFileName,
            assetDirName = assetDirName,
            phase = PHASE_IN_PROGRESS,
            startedAtMs = System.currentTimeMillis()
        )
        writeAtomic(journalFile(filesDir), entry)
        return entry
    }

    fun markRollbackFailed(filesDir: File, entry: Entry, reason: String) {
        val updated = entry.copy(phase = PHASE_ROLLBACK_FAILED, detail = reason.take(200))
        writeAtomic(journalFile(filesDir), updated)
    }

    fun completeAndClear(filesDir: File, txId: String) {
        val file = journalFile(filesDir)
        if (!file.isFile) return
        val existing = readPending(filesDir)
        if (existing == null || existing.txId == txId) {
            file.delete()
        }
    }

    fun readPending(filesDir: File): Entry? {
        val file = journalFile(filesDir)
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
