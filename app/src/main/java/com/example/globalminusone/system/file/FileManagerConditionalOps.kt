package com.example.globalminusone.system.file

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

internal object FileManagerConditionalOps {
    fun renameLocalWithoutOverwrite(source: File, dest: File) {
        check(!dest.exists()) { "目标已有同名项目，未覆盖" }
        val srcPath = source.toPath()
        val dstPath = dest.toPath()
        if (Files.isRegularFile(srcPath, LinkOption.NOFOLLOW_LINKS)) {
            val linked = try {
                Files.createLink(dstPath, srcPath)
                true
            } catch (exists: FileAlreadyExistsException) {
                throw IllegalStateException("目标已有同名项目，未覆盖", exists)
            } catch (_: UnsupportedOperationException) {
                false
            } catch (_: IOException) {
                false
            }
            if (linked) {
                var deleted = false
                try {
                    Files.delete(srcPath)
                    deleted = true
                    return
                } finally {
                    if (!deleted) runCatching { Files.deleteIfExists(dstPath) }
                }
            }
        }
        check(!dest.exists()) { "目标已有同名项目，未覆盖" }
        try {
            Files.move(srcPath, dstPath)
        } catch (exists: FileAlreadyExistsException) {
            throw IllegalStateException("目标已有同名项目，未覆盖", exists)
        }
    }

    fun writeLocalTextConditionally(file: File, expectedFingerprint: String, bytes: ByteArray) {
        val temporary = File.createTempFile(".gmo-text-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temporary).use {
                it.write(bytes)
                it.fd.sync()
            }
            val currentBytes = file.readBytes()
            check(textFingerprint(currentBytes) == expectedFingerprint) {
                "文件在保存期间已被外部修改，已中止覆盖"
            }
            commitTempReplacement(temporary, file)
        } finally {
            temporary.delete()
        }
    }

    private fun commitTempReplacement(temporary: File, file: File) {
        try {
            Files.move(
                temporary.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            fallbackReplaceWithBackup(temporary, file)
        }
    }

    private fun fallbackReplaceWithBackup(temporary: File, file: File) {
        val backup = File.createTempFile(".gmo-original-", ".tmp", file.parentFile)
        var keepBackup = false
        var moved = false
        try {
            Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            moved = true
        } finally {
            if (!moved) {
                val restoreRes = runCatching {
                    Files.move(backup.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                if (restoreRes.isFailure) keepBackup = true
            }
            if (!keepBackup) backup.delete()
        }
    }
}
