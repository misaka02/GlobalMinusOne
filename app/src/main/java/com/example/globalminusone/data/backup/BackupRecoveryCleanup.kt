package com.example.globalminusone.data.backup

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import java.io.File
import java.util.zip.ZipFile

internal object BackupRecoveryCleanup {
    const val DEFAULT_KEEP_RECOVERY_COUNT = 5
    private val ASSET_DIR_REGEX = Regex("native-backup-assets[/\\\\]([^/\\\\]+)[/\\\\]")

    fun isReadableRecoveryZip(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return runCatching {
            ZipFile(file).use { zf ->
                val cfgEntry = zf.getEntry("configuration.json") ?: return@use false
                val manifestEntry = zf.getEntry("manifest.json") ?: return@use false
                if (cfgEntry.isDirectory || cfgEntry.size > 8_000_000L) return@use false
                val cfgBytes = zf.getInputStream(cfgEntry).use { NativeBackupCodec.readBounded(it, 8_000_000) }
                if (cfgBytes.isEmpty()) return@use false
                verifyManifestEntries(zf, manifestEntry, cfgBytes)
            }
        }.getOrDefault(false)
    }

    private fun verifyManifestEntries(
        zf: ZipFile,
        manifestEntry: java.util.zip.ZipEntry,
        cfgBytes: ByteArray
    ): Boolean {
        val manifest = decodeVerifiedManifest(zf, manifestEntry, cfgBytes) ?: return false
        val entryNames = LinkedHashSet<String>()
        var totalBytes = manifestEntry.size.coerceAtLeast(0L)
        var valid = true
        val entries = zf.entries()
        while (entries.hasMoreElements() && valid) {
            val entry = entries.nextElement()
            if (entry.isDirectory) {
                valid = false
            } else if (entry.name != "manifest.json") {
                val expectedHash = manifest.hashes[entry.name]
                val size = if (expectedHash != null) verifiedEntrySize(zf, entry, cfgBytes, expectedHash) else null
                totalBytes += size ?: 0L
                valid = size != null && totalBytes <= NativeBackupCodec.MAX_ARCHIVE_BYTES.toLong()
                if (valid) entryNames.add(entry.name)
            }
        }
        return valid && entryNames == manifest.hashes.keys
    }

    private fun decodeVerifiedManifest(
        zf: ZipFile,
        manifestEntry: java.util.zip.ZipEntry,
        cfgBytes: ByteArray
    ): BackupManifest? {
        if (manifestEntry.isDirectory || manifestEntry.size > 128_000L) return null
        val manifestBytes = zf.getInputStream(manifestEntry).use { NativeBackupCodec.readBounded(it, 128_000) }
        val manifestRaw = NativeBackupCodec.decodeStrictUtf8(manifestBytes)
        checkConfigurationJsonEnvelope(manifestRaw)
        val manifest = NativeBackupCodec.json.decodeFromString<BackupManifest>(manifestRaw)
        val expectedCfgHash = manifest.hashes["configuration.json"]
        val valid = manifest.format == "GlobalMinusOne" && manifest.version == 1 &&
            expectedCfgHash != null && NativeBackupCodec.sha256(cfgBytes) == expectedCfgHash
        return manifest.takeIf { valid }
    }

    private fun verifiedEntrySize(
        zf: ZipFile,
        entry: java.util.zip.ZipEntry,
        cfgBytes: ByteArray,
        expectedHash: String
    ): Long? {
        val limit = entrySizeLimit(entry.name) ?: return null
        val bytes = if (entry.name == "configuration.json") {
            cfgBytes
        } else {
            if (entry.size > limit.toLong()) return null
            zf.getInputStream(entry).use { NativeBackupCodec.readBounded(it, limit) }
        }
        return bytes.size.toLong().takeIf { NativeBackupCodec.sha256(bytes) == expectedHash }
    }

    private fun entrySizeLimit(name: String): Int? = when {
        name == "configuration.json" -> 8_000_000
        CustomCardBackupCodec.ENTRY_PATH_REGEX.matches(name) -> CustomCardBackupCodec.MAX_CUSTOM_CARD_ARCHIVE_BYTES
        else -> NativeBackupCodec.MAX_ASSET_BYTES
    }

    fun pruneOldRecoveryZips(
        filesDir: File,
        keepCount: Int = DEFAULT_KEEP_RECOVERY_COUNT,
        staleTmpAgeMs: Long = 5 * 60_000L
    ): List<File> = pruneOldRecoveryZipsInternal(filesDir, keepCount, staleTmpAgeMs).first

    private fun pruneOldRecoveryZipsInternal(
        filesDir: File,
        keepCount: Int = DEFAULT_KEEP_RECOVERY_COUNT,
        staleTmpAgeMs: Long = 5 * 60_000L
    ): Pair<List<File>, Boolean> {
        val recoveryDir = File(filesDir, "native-backup-recovery")
        if (!recoveryDir.isDirectory) return emptyList<File>() to false
        val nowMs = System.currentTimeMillis()
        val entries = recoveryDir.listFiles().orEmpty()
        entries.filter {
            it.isFile && it.name.startsWith("before-") && it.name.endsWith(".zip.tmp") &&
                (nowMs - it.lastModified() >= staleTmpAgeMs)
        }.forEach { tmp -> deleteBestEffort(tmp, "清理过期恢复临时文件") }
        val archives = entries
            .filter { it.isFile && it.name.startsWith("before-") && it.extension == "zip" }
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
        val unresolved = RestoreTransactionJournal.listUnresolved(filesDir)
        val hasCorruptJournal = unresolved.any {
            it.phase == RestoreTransactionJournal.PHASE_CORRUPT_JOURNAL || it.recoveryFileName.isBlank()
        }
        val protectedZipNames = if (hasCorruptJournal) {
            archives.mapTo(HashSet()) { it.name }
        } else {
            unresolved.mapTo(HashSet()) { it.recoveryFileName }
        }
        val (readable, corrupt) = archives.partition(::isReadableRecoveryZip)
        val keepLimit = keepCount.coerceAtLeast(1)
        val kept = readable.take(keepLimit)
        readable.drop(keepLimit).forEach { oldZip ->
            if (oldZip.name !in protectedZipNames) deleteBestEffort(oldZip, "清理过期恢复包")
        }
        // Keep up to keepLimit unreadable zips untouched when present so recovery artifact checks remain fail-safe.
        corrupt.drop(keepLimit).forEach { oldBad ->
            if (oldBad.name !in protectedZipNames) deleteBestEffort(oldBad, "清理损坏历史恢复包")
        }
        return kept to corrupt.isNotEmpty()
    }

    fun pruneOldRecoveryArtifacts(
        filesDir: File,
        currentState: GlobalMinusOneState,
        keepRecoveryCount: Int = DEFAULT_KEEP_RECOVERY_COUNT,
        protectedAssetDirs: Set<String> = emptySet()
    ) {
        val unresolved = RestoreTransactionJournal.listUnresolved(filesDir)
        val (keptZips, hasCorruptArchive) = pruneOldRecoveryZipsInternal(filesDir, keepRecoveryCount)
        if (hasCorruptArchive || unresolved.isNotEmpty()) return
        val assetsRoot = File(filesDir, "native-backup-assets")
        if (!assetsRoot.isDirectory) return
        // Fail-safe: abort asset cleanup if any retained recovery snapshot cannot be parsed.
        val recoveryReferencedDirs = collectAssetDirsFromRecoveryArchives(keptZips) ?: return
        val referenced = collectReferencedAssetDirNames(currentState) +
            recoveryReferencedDirs +
            protectedAssetDirs
        assetsRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.forEach { dir ->
                if (dir.name !in referenced) {
                    runCatching { dir.deleteRecursively() }.onFailure { err ->
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.BACKUP,
                            "RECOVERY_ASSET_PRUNE_WARN",
                            "清理过期备份图片目录 ${dir.name} 失败：${err.message ?: err.javaClass.simpleName}"
                        )
                    }
                }
            }
    }

    private fun deleteBestEffort(file: File, action: String) {
        runCatching { file.delete() }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BACKUP,
                "RECOVERY_CLEANUP_WARN",
                "$action ${file.name} 失败：${err.message ?: err.javaClass.simpleName}"
            )
        }
    }

    private fun collectReferencedAssetDirNames(state: GlobalMinusOneState): Set<String> =
        NativeBackupCodec.collectImageReferences(state)
            .mapNotNullTo(HashSet()) { extractAssetDirName(it) }

    private fun extractAssetDirName(ref: String): String? =
        ASSET_DIR_REGEX.find(ref)
            ?.groupValues
            ?.getOrNull(1)
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }

    private fun collectAssetDirsFromRecoveryArchives(archives: List<File>): Set<String>? {
        val dirs = HashSet<String>()
        for (zipFile in archives) {
            val extracted = runCatching {
                ZipFile(zipFile).use { zf ->
                    val entry = zf.getEntry("configuration.json") ?: return@use null
                    val bytes = zf.getInputStream(entry).use {
                        NativeBackupCodec.readBounded(it, 8_000_000)
                    }
                    val rawJson = NativeBackupCodec.decodeStrictUtf8(bytes)
                    checkConfigurationJsonEnvelope(rawJson)
                    val payload = NativeBackupCodec.json.decodeFromString<NativeBackupPayload>(rawJson)
                    collectReferencedAssetDirNames(payload.state)
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.BACKUP,
                    "RECOVERY_ARCHIVE_SCAN_WARN",
                    "解析保留恢复包 ${zipFile.name} 失败，已跳过旧资源清理以保护资产：${err.message ?: err.javaClass.simpleName}"
                )
            }.getOrNull() ?: return null
            dirs.addAll(extracted)
        }
        return dirs
    }
}
