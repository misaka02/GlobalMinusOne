package com.example.globalminusone.system.file

import android.os.Bundle
import android.provider.DocumentsContract
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal object FileManagerConditionalOps {
    fun renameLocalWithoutOverwrite(source: File, dest: File) {
        val srcPath = source.toPath()
        val dstPath = dest.toPath()
        check(!Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) { "目标已有同名项目，未覆盖" }
        if (tryHardLinkReplace(srcPath, dstPath)) return
        check(!Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) { "目标已有同名项目，未覆盖" }
        try {
            Files.move(srcPath, dstPath)
        } catch (exists: FileAlreadyExistsException) {
            throw IllegalStateException("目标已有同名项目，未覆盖", exists)
        }
    }

    /** Same-volume fast move that refuses overwrite cleanly; supports regular files and directories. */
    fun trySameVolumeMoveWithoutOverwrite(source: File, dest: File): Boolean {
        val srcPath = source.toPath()
        val dstPath = dest.toPath()
        check(!Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) { "目标已有同名项目，未覆盖" }
        return when {
            Files.isRegularFile(srcPath, LinkOption.NOFOLLOW_LINKS) -> tryHardLinkReplace(srcPath, dstPath)
            Files.isDirectory(srcPath, LinkOption.NOFOLLOW_LINKS) -> {
                val dstParent = dstPath.parent
                val sameStore = dstParent != null &&
                    runCatchingCancellable { Files.getFileStore(srcPath) == Files.getFileStore(dstParent) }.getOrDefault(false)
                if (!sameStore) false else {
                    check(!Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) { "目标已有同名项目，未覆盖" }
                    tryDirectoryMoveWithoutOverwrite(srcPath, dstPath)
                }
            }
            else -> false
        }
    }

    private fun tryDirectoryMoveWithoutOverwrite(srcPath: Path, dstPath: Path): Boolean = try {
        Files.move(srcPath, dstPath)
        true
    } catch (exists: FileAlreadyExistsException) {
        throw IllegalStateException("目标已有同名项目，未覆盖", exists)
    } catch (notEmpty: DirectoryNotEmptyException) {
        throw IllegalStateException("目标已有同名项目，未覆盖", notEmpty)
    } catch (_: UnsupportedOperationException) {
        false
    } catch (_: IOException) {
        false
    }

    private fun tryHardLinkReplace(srcPath: Path, dstPath: Path): Boolean {
        if (!Files.isRegularFile(srcPath, LinkOption.NOFOLLOW_LINKS)) return false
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
        if (!linked) return false
        var deleted = false
        try {
            Files.delete(srcPath)
            deleted = true
            return true
        } finally {
            if (!deleted) {
                runCatchingCancellable { Files.deleteIfExists(dstPath) }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.FILE,
                        "HARDLINK_ROLLBACK_FAIL",
                        "${dstPath.fileName}: ${err.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun validateSafCursorComplete(isLoading: Boolean, errorMessage: String?) {
        if (isLoading) throw IOException("目录仍在加载中，列表尚不完整，请稍后重试")
        if (!errorMessage.isNullOrBlank()) throw IOException("目录提供方返回错误：$errorMessage")
    }

    fun validateSafCursorExtras(extras: Bundle?) {
        validateSafCursorComplete(
            isLoading = extras?.getBoolean(DocumentsContract.EXTRA_LOADING, false) == true,
            errorMessage = extras?.getString(DocumentsContract.EXTRA_ERROR)
        )
    }

    fun deleteEmptyLocalDirectoryOnly(file: File, title: String) {
        val path = file.toPath()
        check(!Files.isSymbolicLink(path) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            "目录「$title」已失效或不是普通目录，已跳过删除"
        }
        try {
            Files.delete(path)
        } catch (notEmpty: DirectoryNotEmptyException) {
            throw IllegalStateException("目录「$title」已不再为空，已跳过删除", notEmpty)
        } catch (missing: NoSuchFileException) {
            throw IllegalStateException("目录「$title」已不存在", missing)
        }
    }

    suspend fun deleteVerifiedEmptyDirectory(dirLocation: BrowserLocation, hasAllFilesAccess: Boolean) {
        when {
            dirLocation.rootAccess -> RootFileIo.delete(
                BrowserEntry(dirLocation, dirLocation.title, true, DocumentsContract.Document.MIME_TYPE_DIR, null, null)
            )
            dirLocation.path != null -> {
                val target = FileSymlinkDeleteHelper.resolveCheckedSharedDeleteTarget(
                    dirLocation.path, hasAllFilesAccess
                )
                check(!target.isSymlink) { "符号链接不作为空目录清理：${dirLocation.title}" }
                deleteEmptyLocalDirectoryOnly(target.file, dirLocation.title)
            }
            else -> error("SAF 提供方不支持原子空目录删除，已跳过「${dirLocation.title}」以防误删新文件")
        }
    }

    fun writeLocalTextConditionally(file: File, expectedFingerprint: String, bytes: ByteArray) {
        check(file.isFile) { "原文件不存在或已失效，已中止覆盖" }
        check(file.length() <= MAX_EDIT_TEXT_BYTES) { "文件在保存期间已超过编辑上限，已中止覆盖" }
        val temporary = File.createTempFile(".gmo-text-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temporary).use {
                it.write(bytes)
                it.fd.sync()
            }
            val currentBytes = readBoundedBytes(file, MAX_EDIT_TEXT_BYTES)
            check(textFingerprint(currentBytes) == expectedFingerprint) {
                "文件在保存期间已被外部修改，已中止覆盖"
            }
            commitTempReplacement(temporary, file)
        } finally {
            temporary.delete()
        }
    }

    private fun readBoundedBytes(file: File, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { src ->
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                if (out.size() + n > maxBytes) {
                    error("文件在保存期间已超过编辑上限，已中止覆盖")
                }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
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
        fallbackReplaceWithBackupImpl(temporary, file)
    }

    internal fun fallbackReplaceWithBackupImpl(
        temporary: File,
        file: File,
        copyOriginal: (Path, Path) -> Unit = { s, d ->
            Files.copy(s, d, StandardCopyOption.REPLACE_EXISTING)
        },
        moveReplacement: (Path, Path) -> Unit = { s, d ->
            Files.move(s, d, StandardCopyOption.REPLACE_EXISTING)
        }
    ) {
        val backup = File.createTempFile(".gmo-original-", ".tmp", file.parentFile)
        var backupReady = false
        var keepBackup = false
        var moved = false
        try {
            copyOriginal(file.toPath(), backup.toPath())
            backupReady = true
            moveReplacement(temporary.toPath(), file.toPath())
            moved = true
        } finally {
            if (backupReady && !moved) {
                val restoreRes = runCatchingCancellable {
                    Files.move(backup.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.FILE,
                        "TEXT_BACKUP_RESTORE_FAIL",
                        "${file.name}: ${err.javaClass.simpleName}"
                    )
                }
                if (restoreRes.isFailure) keepBackup = true
            }
            if (!keepBackup) backup.delete()
        }
    }
}
