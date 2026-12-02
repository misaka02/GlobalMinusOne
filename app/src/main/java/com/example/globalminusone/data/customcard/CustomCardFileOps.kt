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
        val normalized = rawName.replace('\\', '/').trimStart('/')
        require(rawName == normalized) { "压缩包包含非法绝对路径：$rawName" }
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
