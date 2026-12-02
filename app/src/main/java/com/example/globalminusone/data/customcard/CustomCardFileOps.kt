package com.example.globalminusone.data.customcard

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

internal object CustomCardFileOps {
    fun hasZipMagic(raw: ByteArray): Boolean =
        raw.size >= 4 && raw[0] == 0x50.toByte() && raw[1] == 0x4B.toByte()

    fun extractZipEntriesSafely(rawBytes: ByteArray): Map<String, ByteArray> {
        val files = linkedMapOf<String, ByteArray>()
        var totalSize = 0L
        ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
            var entry = zis.nextEntry
            var count = 0
            while (entry != null) {
                if (!entry.isDirectory) {
                    count++
                    require(count <= CustomCardPackageStore.MAX_ZIP_ENTRIES) {
                        "压缩包内文件数量超过 ${CustomCardPackageStore.MAX_ZIP_ENTRIES} 个上限"
                    }
                    val cleanName = sanitizeZipEntryPath(entry.name)
                    val entryBytes = readBoundedEntry(zis, totalSize)
                    totalSize += entryBytes.size
                    files[cleanName] = entryBytes
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return files
    }

    private fun readBoundedEntry(zis: ZipInputStream, currentTotal: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var runningTotal = currentTotal
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            runningTotal += read
            require(runningTotal <= CustomCardPackageStore.MAX_EXTRACTED_BYTES) {
                "压缩包解压总大小超过 16 MB 上限"
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun sanitizeZipEntryPath(rawName: String): String {
        require(!rawName.startsWith("/") && !rawName.startsWith("\\")) { "压缩包包含非法绝对路径：$rawName" }
        val normalized = rawName.replace('\\', '/')
        require(normalized.isNotEmpty() && !normalized.contains("..") && !normalized.contains(':')) {
            "压缩包路径不安全：$rawName"
        }
        return normalized
    }

    fun resolveContainedFile(dir: File, relativePath: String): File? {
        val candidate = File(dir, relativePath)
        val rootPath = dir.canonicalPath + File.separator
        return if (candidate.canonicalPath.startsWith(rootPath)) candidate else null
    }

    fun atomicWriteText(target: File, text: String) {
        atomicWriteBytes(target, text.toByteArray(Charsets.UTF_8))
    }

    fun atomicWriteBytes(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        var committed = false
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            committed = true
        } finally {
            if (!committed) runCatching { tmp.delete() }
        }
    }

    fun swapDirectorySafely(stagingDir: File, targetDir: File, backupDir: File) {
        if (backupDir.exists()) backupDir.deleteRecursively()
        val hadExisting = targetDir.exists()
        if (hadExisting) {
            check(moveOrCopyDir(targetDir, backupDir)) { "无法备份现有卡片目录，已取消替换" }
        }
        if (moveOrCopyDir(stagingDir, targetDir)) {
            if (hadExisting) backupDir.deleteRecursively()
            return
        }
        targetDir.deleteRecursively()
        if (hadExisting && backupDir.exists()) {
            moveOrCopyDir(backupDir, targetDir)
        }
        error("无法安装到目标卡片目录")
    }

    fun writeStagingContents(stagingDir: File, files: Map<String, ByteArray>, previousStorage: ByteArray?) {
        val stagingCanonical = stagingDir.canonicalPath
        for ((relPath, bytes) in files) {
            val target = resolveContainedFile(stagingDir, relPath) ?: error("路径越界：$relPath")
            check(target.canonicalPath.startsWith(stagingCanonical + File.separator)) { "路径越界：$relPath" }
            target.parentFile?.mkdirs()
            atomicWriteBytes(target, bytes)
        }
        if (previousStorage != null) {
            atomicWriteBytes(File(stagingDir, CustomCardPackageStore.FILE_STORAGE), previousStorage)
        }
    }

    private val STAGING_DIR_REGEX = Regex(
        """^(.+)\.staging-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"""
    )
    private val BACKUP_DIR_REGEX = Regex(
        """^(.+)\.backup-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"""
    )

    fun recoverOrphanedCardDirs(rootDir: File) {
        if (!rootDir.isDirectory) return
        val entries = rootDir.listFiles().orEmpty().filter { it.isDirectory }
        entries.filter { STAGING_DIR_REGEX.matches(it.name) }.forEach { it.deleteRecursively() }
        val backupsById = entries
            .mapNotNull { dir -> BACKUP_DIR_REGEX.matchEntire(dir.name)?.let { it.groupValues[1] to dir } }
            .groupBy({ it.first }, { it.second })
        backupsById.forEach { (cardId, dirs) -> restoreOrCleanBackupGroup(rootDir, cardId, dirs) }
    }

    private fun restoreOrCleanBackupGroup(rootDir: File, cardId: String, dirs: List<File>) {
        if (!CustomCardManifestValidator.ID_REGEX.matches(cardId)) {
            dirs.forEach { it.deleteRecursively() }
            return
        }
        val targetDir = File(rootDir, cardId)
        val sorted = dirs.sortedByDescending { it.lastModified() }
        if (!targetDir.isDirectory) {
            val newest = sorted.firstOrNull() ?: return
            if (moveOrCopyDir(newest, targetDir)) {
                sorted.drop(1).forEach { if (it.exists()) it.deleteRecursively() }
            } else {
                targetDir.deleteRecursively()
            }
            return
        }
        sorted.forEach { if (it.exists()) it.deleteRecursively() }
    }

    private fun moveOrCopyDir(source: File, dest: File): Boolean {
        if (source.renameTo(dest)) return true
        val copied = source.copyRecursively(dest, overwrite = true)
        if (!copied) {
            dest.deleteRecursively()
            return false
        }
        source.deleteRecursively()
        return true
    }
}
