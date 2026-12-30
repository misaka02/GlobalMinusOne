package com.example.globalminusone.data.backup

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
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
    const val PHASE_CORRUPT_JOURNAL = "CORRUPT_JOURNAL"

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

    private fun isJournalFileName(name: String): Boolean =
        name == LEGACY_JOURNAL_FILE || (name.startsWith(TX_FILE_PREFIX) && name.endsWith(TX_FILE_SUFFIX))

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

    fun completeAndClear(filesDir: File, txId: String): Boolean {
        val txFile = journalFileForTx(filesDir, txId)
        if (txFile.isFile) txFile.delete()
        val legacy = legacyJournalFile(filesDir)
        if (legacy.isFile && decodeEntry(legacy)?.txId == txId) legacy.delete()
        return !txFile.exists() && !(legacy.isFile && decodeEntry(legacy)?.txId == txId)
    }

    fun dismissUnresolved(filesDir: File, txId: String): Boolean {
        val targets = LinkedHashSet<File>()
        val txFile = journalFileForTx(filesDir, txId)
        if (txFile.isFile) targets.add(txFile)
        val trimmed = txId.trim()
        if (File(trimmed).name == trimmed && isJournalFileName(trimmed)) {
            val namedFile = File(journalDir(filesDir), trimmed)
            if (namedFile.isFile) targets.add(namedFile)
        }
        val legacy = legacyJournalFile(filesDir)
        if (legacy.isFile && (decodeEntry(legacy)?.txId == txId || txId == LEGACY_JOURNAL_FILE)) targets.add(legacy)
        if (targets.isEmpty()) return false
        return targets.all { file -> file.delete() || !file.exists() }
    }

    fun listUnresolved(filesDir: File): List<Entry> {
        val dir = journalDir(filesDir)
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { file -> file.isFile && isJournalFileName(file.name) }.orEmpty()
        return files.map { file ->
            decodeEntry(file) ?: Entry(
                txId = file.name,
                recoveryFileName = "",
                assetDirName = "",
                phase = PHASE_CORRUPT_JOURNAL,
                startedAtMs = file.lastModified(),
                detail = "恢复事务日志损坏或无法读取：${file.name}"
            )
        }.sortedWith(compareByDescending<Entry> { it.startedAtMs }.thenBy { it.txId })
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
        } catch (e: IOException) {
            logCorruptJournal(file.name, e)
            null
        } catch (e: SerializationException) {
            logCorruptJournal(file.name, e)
            null
        } catch (e: IllegalArgumentException) {
            logCorruptJournal(file.name, e)
            null
        }
    }

    private fun logCorruptJournal(fileName: String, err: Throwable) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.BACKUP,
            "RESTORE_JOURNAL_CORRUPT",
            "恢复事务日志 $fileName 无法解析：${err.message ?: err.javaClass.simpleName}"
        )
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
