package com.example.globalminusone.data.backup

import com.example.globalminusone.data.CorruptStateBackup
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

private val corruptArchiveLocks = Array(16) { Any() }

private fun archiveLockFor(target: File): Any {
    val key = runCatching { target.canonicalFile.path }.getOrDefault(target.absolutePath)
    return corruptArchiveLocks[(key.hashCode() and 0x7fffffff) % corruptArchiveLocks.size]
}

/** Write and verify the original bytes, independently of the valid fallback configuration's ZIP. */
internal fun archiveCorruptStateRaw(directory: File, backup: CorruptStateBackup): File {
    check(directory.isDirectory || directory.mkdirs()) { "不能创建损坏配置原文恢复目录" }
    val bytes = backup.raw.toByteArray(Charsets.UTF_8)
    val hash = NativeBackupCodec.sha256(bytes)
    val target = File(directory, "corrupt-$hash.txt")
    synchronized(archiveLockFor(target)) {
        if (target.exists()) {
            check(isVerifiedArchiveFile(target, bytes.size.toLong(), hash)) { "损坏配置原文备份回读失败" }
            return target
        }

        val temporary = File(directory, ".corrupt-${UUID.randomUUID()}.tmp")
        var moved = false
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            check(isVerifiedArchiveFile(temporary, bytes.size.toLong(), hash)) { "损坏配置原文写入校验失败" }
            moved = commitCorruptArchiveCreateOnly(temporary, target)
            if (!moved) {
                check(target.exists() && isVerifiedArchiveFile(target, bytes.size.toLong(), hash)) {
                    "损坏配置原文备份提交失败"
                }
            }
        } finally {
            if (!moved) temporary.delete()
        }
        check(isVerifiedArchiveFile(target, bytes.size.toLong(), hash)) { "损坏配置原文备份回读失败" }
        return target
    }
}

private fun isVerifiedArchiveFile(file: File, expectedSize: Long, expectedHash: String): Boolean =
    file.isFile &&
        file.length() == expectedSize &&
        runCatching { NativeBackupCodec.sha256(file.readBytes()) == expectedHash }.getOrDefault(false)

/**
 * Atomically publishes [temporary] to [target] only if [target] does not already exist.
 * Never uses REPLACE_EXISTING so a mismatched existing archive file is strictly rejected.
 */
private fun commitCorruptArchiveCreateOnly(temporary: File, target: File): Boolean {
    try {
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        return true
    } catch (_: FileAlreadyExistsException) {
        return false
    } catch (_: AtomicMoveNotSupportedException) {
        // Fall through to non-atomic create-only move below.
    } catch (_: java.io.IOException) {
        if (target.exists()) return false
    }
    return try {
        Files.move(temporary.toPath(), target.toPath())
        true
    } catch (_: FileAlreadyExistsException) {
        false
    } catch (_: java.io.IOException) {
        false
    }
}
