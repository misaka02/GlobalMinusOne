package com.example.globalminusone.data.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal object CustomCardFileOps {
    fun hasZipMagic(raw: ByteArray): Boolean =
        raw.size >= 4 && raw[0] == 0x50.toByte() && raw[1] == 0x4B.toByte()

    fun extractZipEntriesSafely(rawBytes: ByteArray): Map<String, ByteArray> {
        val files = linkedMapOf<String, ByteArray>()
        val seenLower = mutableSetOf<String>()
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
                    require(seenLower.add(cleanName.lowercase(Locale.ROOT))) {
                        "压缩包包含重复或大小写冲突路径：$cleanName"
                    }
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
        require(':' !in rawName && rawName.none { it.code < 0x20 }) { "压缩包路径不安全：$rawName" }
        val normalized = rawName.replace('\\', '/')
        val segments = normalized.split('/')
        require(segments.isNotEmpty() && segments.all { it.isNotEmpty() && it != "." && it != ".." }) {
            "压缩包路径不安全：$rawName"
        }
        return segments.joinToString("/")
    }

    fun resolveContainedFile(dir: File, relativePath: String): File? {
        val candidate = File(dir, relativePath)
        val rootPath = dir.canonicalPath + File.separator
        return if (candidate.canonicalPath.startsWith(rootPath)) candidate else null
    }

    private val writeLocks = Array(32) { Any() }

    private fun writeLockFor(target: File): Any {
        val key = runCatchingCancellable { target.canonicalFile.path }.getOrDefault(target.absolutePath)
        return writeLocks[(key.hashCode() and 0x7fffffff) % writeLocks.size]
    }

    fun atomicWriteText(target: File, text: String) {
        atomicWriteBytes(target, text.toByteArray(Charsets.UTF_8))
    }

    fun atomicWriteBytes(target: File, bytes: ByteArray) {
        synchronized(writeLockFor(target)) {
            val parent = target.parentFile
            if (parent != null && !parent.isDirectory) {
                check(parent.mkdirs() || parent.isDirectory) { "无法创建目标父目录：${parent.path}" }
            }
            val tmp = File(parent, ".${target.name}.${UUID.randomUUID()}.tmp")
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
                if (!committed) runCatchingCancellable { tmp.delete() }
            }
        }
    }

    internal class CustomCardSwapRollbackIncompleteException(message: String) : IllegalStateException(message)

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
        val restored = if (hadExisting && backupDir.exists()) moveOrCopyDir(backupDir, targetDir) else true
        if (!restored) {
            throw CustomCardSwapRollbackIncompleteException("无法安装到目标卡片目录，已保留原卡包备份待自动恢复")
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
        val targetValid = targetDir.isDirectory && File(targetDir, CustomCardPackageStore.FILE_MANIFEST).isFile
        if (targetValid) {
            sorted.forEach { if (it.exists()) it.deleteRecursively() }
            return
        }
        val validBackup = sorted.firstOrNull { File(it, CustomCardPackageStore.FILE_MANIFEST).isFile } ?: return
        if (targetDir.exists()) targetDir.deleteRecursively()
        if (moveOrCopyDir(validBackup, targetDir)) {
            sorted.filter { it != validBackup }.forEach { if (it.exists()) it.deleteRecursively() }
        } else {
            targetDir.deleteRecursively()
        }
    }

    private fun moveOrCopyDir(source: File, dest: File): Boolean {
        if (source.renameTo(dest)) return true
        val copied = try {
            source.copyRecursively(dest, overwrite = true)
        } catch (_: IOException) {
            false
        }
        if (!copied) {
            dest.deleteRecursively()
            return false
        }
        source.deleteRecursively()
        return true
    }

    fun packCardDirectoryToZip(cardDir: File): ByteArray {
        val collected = collectCleanCardFiles(cardDir)
        require(CustomCardPackageStore.FILE_MANIFEST in collected) { "卡片包缺少 manifest.json" }
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            collected.forEach { (relPath, bytes) ->
                zos.putNextEntry(ZipEntry(relPath).apply { time = 0L })
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        val zipBytes = baos.toByteArray()
        require(zipBytes.size <= CustomCardPackageStore.MAX_PACKAGE_BYTES) { "导出卡片包超过 5 MB 上限" }
        return zipBytes
    }

    private fun collectCleanCardFiles(root: File): Map<String, ByteArray> {
        val files = sortedMapOf<String, ByteArray>()
        var total = 0L
        fun walk(dir: File) {
            dir.listFiles().orEmpty().sortedBy { it.name }.forEach { child ->
                if (child.isDirectory) {
                    walk(child)
                } else if (child.isFile) {
                    val rel = child.relativeTo(root).path.replace('\\', '/')
                    val lower = rel.lowercase(Locale.ROOT)
                    if (lower == CustomCardPackageStore.FILE_META ||
                        lower == CustomCardPackageStore.FILE_STORAGE ||
                        lower.endsWith(".tmp")
                    ) {
                        return@forEach
                    }
                    require(files.size < CustomCardPackageStore.MAX_ZIP_ENTRIES) {
                        "卡片内文件数量超过 ${CustomCardPackageStore.MAX_ZIP_ENTRIES} 个上限"
                    }
                    val bytes = child.readBytes()
                    total += bytes.size
                    require(total <= CustomCardPackageStore.MAX_EXTRACTED_BYTES) { "卡片解压总体积超过 16 MB 上限" }
                    files[rel] = bytes
                }
            }
        }
        walk(root)
        return files
    }
}

internal data class ImportCommitPlan(
    val previousStorage: ByteArray?,
    val meta: CustomCardInstallMeta
)

internal fun CustomCardPackageStore.inspectImportTransition(
    staged: StagedCustomCardPackage,
    sourceHint: String = ""
): CustomCardImportInspection {
    val existing = listInstalled().firstOrNull { it.manifest.id == staged.manifest.id }
    val incomingSig = CustomCardPackageStore.computePublisherSignature(staged.manifest, sourceHint)
    if (existing == null) {
        return CustomCardImportInspection(
            existingRecord = null, isPublisherChanged = false,
            incomingPublisherSignature = incomingSig,
            newlyRequestedPermissions = staged.manifest.permissions.distinct().sorted(),
            willIsolatePreviousStorage = false
        )
    }
    val prevSig = existing.meta.publisherSignature.ifBlank {
        CustomCardPackageStore.computePublisherSignature(existing.manifest)
    }
    val publisherChanged = existing.manifest.runtime != staged.manifest.runtime || prevSig != incomingSig
    val prevGranted = existing.meta.grantedPermissionsSnapshot.ifEmpty { existing.manifest.permissions }.toSet()
    val newlyRequested = staged.manifest.permissions.filter { it !in prevGranted }.distinct().sorted()
    return CustomCardImportInspection(
        existingRecord = existing, isPublisherChanged = publisherChanged,
        incomingPublisherSignature = incomingSig,
        newlyRequestedPermissions = newlyRequested, willIsolatePreviousStorage = publisherChanged
    )
}

internal fun ensureRootReadyForImport(store: CustomCardPackageStore, rootDir: File) {
    if (!rootDir.exists() && !rootDir.mkdirs() && !rootDir.isDirectory) {
        error("无法创建自定义卡片目录：${rootDir.path}")
    }
    if (!store.recoveryAttempted) {
        store.recoveryAttempted = true
        CustomCardFileOps.recoverOrphanedCardDirs(rootDir)
    }
}

internal fun buildImportCommitPlan(
    store: CustomCardPackageStore,
    targetDir: File,
    staged: StagedCustomCardPackage,
    overrideMeta: CustomCardInstallMeta?,
    sourceHint: String,
    preserveStorageOnPublisherChange: Boolean
): ImportCommitPlan {
    val transition = store.inspectImportTransition(staged, sourceHint)
    val previousMeta = transition.existingRecord?.meta
    val keepStorage = !transition.isPublisherChanged || preserveStorageOnPublisherChange || overrideMeta != null
    val previousStorage = if (keepStorage) {
        File(targetDir, CustomCardPackageStore.FILE_STORAGE).takeIf { it.isFile }?.readBytes()
    } else null
    val baseRevoked = when {
        overrideMeta != null -> overrideMeta.revokedPermissions
        transition.isPublisherChanged ->
            previousMeta?.revokedPermissions.orEmpty() +
                staged.manifest.parsedPermissions().filter { it.sensitive }.map { it.key }
        else -> previousMeta?.revokedPermissions.orEmpty()
    }
    val preservedRevoked = baseRevoked.filter { CustomCardPermission.fromKey(it) != null }.distinct().sorted()
    // Preserving the user's prior disabled flag and revocations prevents an author-field change from re-enabling access.
    val resolvedEnabled = overrideMeta?.enabled ?: (previousMeta?.enabled ?: true)
    val resolvedSig = overrideMeta?.publisherSignature?.ifBlank { transition.incomingPublisherSignature }
        ?: transition.incomingPublisherSignature
    val meta = CustomCardInstallMeta(
        enabled = resolvedEnabled, installedAtMs = System.currentTimeMillis(), lastError = "",
        revokedPermissions = preservedRevoked, publisherSignature = resolvedSig,
        installedVersion = staged.manifest.version,
        grantedPermissionsSnapshot = staged.manifest.permissions.filterNot { it in preservedRevoked }.distinct().sorted()
    )
    return ImportCommitPlan(previousStorage, meta)
}

internal fun commitPreparedImport(
    cardId: String,
    targetDir: File,
    rootDir: File,
    staged: StagedCustomCardPackage,
    plan: ImportCommitPlan,
    json: kotlinx.serialization.json.Json
): CustomCardInstallRecord {
    val stagingDir = File(rootDir, "$cardId.staging-${java.util.UUID.randomUUID()}")
    val backupDir = File(rootDir, "$cardId.backup-${java.util.UUID.randomUUID()}")
    var swapped = false
    var preserveBackup = false
    try {
        check(stagingDir.mkdirs()) { "无法创建临时安装目录" }
        CustomCardFileOps.writeStagingContents(stagingDir, staged.files, plan.previousStorage)
        CustomCardFileOps.atomicWriteText(
            File(stagingDir, CustomCardPackageStore.FILE_META),
            json.encodeToString(CustomCardInstallMeta.serializer(), plan.meta)
        )
        CustomCardFileOps.swapDirectorySafely(stagingDir, targetDir, backupDir)
        swapped = true
        return CustomCardInstallRecord(staged.manifest, plan.meta)
    } catch (e: CustomCardFileOps.CustomCardSwapRollbackIncompleteException) {
        preserveBackup = true
        throw e
    } finally {
        if (!swapped) {
            stagingDir.deleteRecursively()
            if (!preserveBackup) backupDir.deleteRecursively()
        }
    }
}
