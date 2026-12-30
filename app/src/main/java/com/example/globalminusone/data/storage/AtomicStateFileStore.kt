package com.example.globalminusone.data.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Persists raw v5 JSON in an atomic file (`targetFile`) using write-sync-move semantics
 * and single-thread debounce coalescing while exposing synchronous cache + flush controls.
 */
internal class AtomicStateFileStore(
    private val targetFile: File,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val executor: ScheduledExecutorService = createDefaultExecutor(),
    private val onWriteCommitted: () -> Unit = {},
    private val onRevisionCommitted: (Long) -> Unit = {},
    private val onWriteFailed: (IOException) -> Unit = {},
    private val onRevisionWriteFailed: (Long, IOException) -> Unit = { _, io -> onWriteFailed(io) }
) {
    private val stateLock = Any()
    private val ioLock = Any()
    private val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
    private val backupFile = File(targetFile.parentFile, "${targetFile.name}.bak")
    private val diskWriteCounter = AtomicLong(0L)

    private var cachedRaw: String? = null
    private var hasCachedRaw = false
    private var pendingRaw: String? = null
    private var pendingRevision = 0L
    private var committedRevision = 0L
    private var scheduledTask: ScheduledFuture<*>? = null

    val diskWriteCount: Long
        get() = diskWriteCounter.get()

    val committedDiskRevision: Long
        get() = synchronized(stateLock) { committedRevision }

    fun readRaw(): String? {
        synchronized(stateLock) {
            if (hasCachedRaw) return cachedRaw
        }
        return synchronized(ioLock) {
            synchronized(stateLock) {
                if (hasCachedRaw) return@synchronized cachedRaw
            }
            if (!targetFile.exists() && backupFile.exists()) {
                Files.move(
                    backupFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            val raw = if (targetFile.exists()) targetFile.readText(Charsets.UTF_8) else null
            synchronized(stateLock) {
                if (!hasCachedRaw) {
                    cachedRaw = raw
                    hasCachedRaw = true
                }
                cachedRaw
            }
        }
    }

    fun readDiskRawDirectly(): String? = synchronized(ioLock) {
        if (!targetFile.exists()) return@synchronized null
        targetFile.readText(Charsets.UTF_8)
    }

    fun scheduleWrite(raw: String) {
        scheduleWriteWithRevision(raw)
    }

    fun scheduleWriteWithRevision(raw: String, beforeSchedule: (Long) -> Unit = {}): Long {
        return synchronized(stateLock) {
            cachedRaw = raw
            hasCachedRaw = true
            pendingRaw = raw
            val rev = ++pendingRevision
            beforeSchedule(rev)
            scheduledTask?.cancel(false)
            scheduledTask = executor.schedule(
                { flushRevision(rev) },
                debounceMs.coerceAtLeast(0L),
                TimeUnit.MILLISECONDS
            )
            rev
        }
    }

    /** Accelerates any pending debounced write on the background I/O executor without blocking callers. */
    fun flushAsync(): Long {
        return synchronized(stateLock) {
            val rev = pendingRevision
            if (pendingRaw != null) {
                scheduledTask?.cancel(false)
                scheduledTask = executor.schedule({ flushRevision(rev) }, 0L, TimeUnit.MILLISECONDS)
            }
            rev
        }
    }

    fun flushBlocking(): Boolean {
        synchronized(stateLock) {
            scheduledTask?.cancel(false)
            scheduledTask = null
        }
        return synchronized(ioLock) {
            while (true) {
                val snap = synchronized(stateLock) { pendingRaw?.let { it to pendingRevision } } ?: break
                try {
                    writeAtomically(snap.first)
                } catch (io: IOException) {
                    onRevisionWriteFailed(snap.second, io)
                    return@synchronized false
                }
                synchronized(stateLock) {
                    if (pendingRevision == snap.second) pendingRaw = null
                    if (snap.second > committedRevision) committedRevision = snap.second
                }
                onRevisionCommitted(snap.second)
                onWriteCommitted()
            }
            true
        }
    }

    fun writeSync(raw: String, notifyCommitted: Boolean = true): Boolean = synchronized(ioLock) {
        val revBefore = synchronized(stateLock) { pendingRevision }
        var publishedRev = 0L
        try {
            writeAtomically(raw)
        } catch (io: IOException) {
            onRevisionWriteFailed(revBefore + 1L, io)
            return@synchronized false
        }
        synchronized(stateLock) {
            if (pendingRevision == revBefore) {
                scheduledTask?.cancel(false)
                scheduledTask = null
                pendingRaw = null
                publishedRev = ++pendingRevision
                if (publishedRev > committedRevision) committedRevision = publishedRev
                cachedRaw = raw
                hasCachedRaw = true
            }
        }
        if (notifyCommitted) {
            if (publishedRev > 0L) onRevisionCommitted(publishedRev)
            onWriteCommitted()
        }
        true
    }

    fun deleteSync(): Boolean = synchronized(ioLock) {
        val revBefore = synchronized(stateLock) { pendingRevision }
        val tmpGone = !tempFile.exists() || tempFile.delete()
        val bakGone = !backupFile.exists() || backupFile.delete()
        val tgtGone = !targetFile.exists() || targetFile.delete()
        if (!tmpGone || !bakGone || !tgtGone) return@synchronized false
        synchronized(stateLock) {
            if (pendingRevision == revBefore) {
                scheduledTask?.cancel(false)
                scheduledTask = null
                pendingRaw = null
                pendingRevision++
                cachedRaw = null
                hasCachedRaw = false
            }
        }
        true
    }

    private fun flushRevision(expectedRevision: Long) {
        synchronized(ioLock) {
            val payload = synchronized(stateLock) {
                val raw = pendingRaw ?: return
                if (pendingRevision != expectedRevision) return
                raw
            }
            var writeFailure: IOException? = null
            try {
                writeAtomically(payload)
            } catch (io: IOException) {
                writeFailure = io
            }
            if (writeFailure == null) {
                synchronized(stateLock) {
                    if (pendingRevision == expectedRevision) pendingRaw = null
                    if (expectedRevision > committedRevision) committedRevision = expectedRevision
                }
                onRevisionCommitted(expectedRevision)
                onWriteCommitted()
            } else {
                onRevisionWriteFailed(expectedRevision, writeFailure)
            }
        }
    }

    private fun writeAtomically(raw: String) {
        targetFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("Cannot create state directory: ${parent.absolutePath}")
            }
        }
        val bytes = raw.toByteArray(Charsets.UTF_8)
        try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            moveIntoPlace()
            diskWriteCounter.incrementAndGet()
        } catch (io: IOException) {
            quietDelete(tempFile)
            throw io
        }
    }

    private fun moveIntoPlace() {
        val tempPath = tempFile.toPath()
        val targetPath = targetFile.toPath()
        try {
            Files.move(tempPath, targetPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            quietDelete(backupFile)
        } catch (_: AtomicMoveNotSupportedException) {
            fallbackReplaceWithBackup(tempPath, targetPath)
        } catch (_: IOException) {
            if (!tempFile.exists()) throw IOException("Temporary state file missing before move")
            fallbackReplaceWithBackup(tempPath, targetPath)
        }
    }

    private fun fallbackReplaceWithBackup(tempPath: java.nio.file.Path, targetPath: java.nio.file.Path) {
        val backupPath = backupFile.toPath()
        val hadTarget = targetFile.exists()
        if (hadTarget) {
            Files.move(targetPath, backupPath, StandardCopyOption.REPLACE_EXISTING)
        }
        try {
            Files.move(tempPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
            quietDelete(backupFile)
        } catch (io: IOException) {
            if (hadTarget && !targetFile.exists() && backupFile.exists()) {
                try {
                    Files.move(backupPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: IOException) {
                    // Leave backupFile in place for next readRaw() recovery.
                }
            }
            throw io
        }
    }

    private fun quietDelete(file: File) {
        if (file.exists()) {
            file.delete()
        }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 300L

        private fun createDefaultExecutor(): ScheduledExecutorService =
            ScheduledThreadPoolExecutor(1) { runnable ->
                Thread(runnable, "gmo-state-io").apply { isDaemon = true }
            }.apply {
                removeOnCancelPolicy = true
            }
    }
}
