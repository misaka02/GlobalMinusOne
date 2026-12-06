package com.example.globalminusone.data.backup

import com.example.globalminusone.data.GlobalMinusOneState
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
                zf.getInputStream(cfgEntry).use { NativeBackupCodec.readBounded(it, 8_000_000) }
                if (zf.getEntry("manifest.json") != null) {
                    file.inputStream().use { NativeBackupCodec.read(it) }
                }
                true
            }
        }.getOrDefault(false)
    }

    fun pruneOldRecoveryZips(
        filesDir: File,
        keepCount: Int = DEFAULT_KEEP_RECOVERY_COUNT,
        staleTmpAgeMs: Long = 5 * 60_000L
    ): List<File> {
        val recoveryDir = File(filesDir, "native-backup-recovery")
        if (!recoveryDir.isDirectory) return emptyList()
        val nowMs = System.currentTimeMillis()
        val entries = recoveryDir.listFiles().orEmpty()
        entries.filter {
            it.isFile && it.name.startsWith("before-") && it.name.endsWith(".zip.tmp") &&
                (nowMs - it.lastModified() >= staleTmpAgeMs)
        }.forEach { tmp -> runCatching { tmp.delete() } }
        val archives = entries
            .filter { it.isFile && it.name.startsWith("before-") && it.extension == "zip" }
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
        val (readable, corrupt) = archives.partition(::isReadableRecoveryZip)
        val keepLimit = keepCount.coerceAtLeast(1)
        val kept = readable.take(keepLimit)
        readable.drop(keepLimit).forEach { oldZip ->
            runCatching { oldZip.delete() }
        }
        // Keep up to keepLimit unreadable zips untouched when present so recovery artifact checks remain fail-safe.
        corrupt.drop(keepLimit).forEach { oldBad ->
            runCatching { oldBad.delete() }
        }
        return kept
    }

    fun pruneOldRecoveryArtifacts(
        filesDir: File,
        currentState: GlobalMinusOneState,
        keepRecoveryCount: Int = DEFAULT_KEEP_RECOVERY_COUNT,
        protectedAssetDirs: Set<String> = emptySet()
    ) {
        val keptZips = pruneOldRecoveryZips(filesDir, keepRecoveryCount)
        val recoveryDir = File(filesDir, "native-backup-recovery")
        val hasCorruptArchive = recoveryDir.listFiles()
            ?.any { it.isFile && it.name.startsWith("before-") && it.extension == "zip" && !isReadableRecoveryZip(it) }
            ?: false
        if (hasCorruptArchive) return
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
                    runCatching { dir.deleteRecursively() }
                }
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
                    val payload = NativeBackupCodec.json.decodeFromString<NativeBackupPayload>(
                        bytes.toString(Charsets.UTF_8)
                    )
                    collectReferencedAssetDirNames(payload.state)
                }
            }.getOrNull() ?: return null
            dirs.addAll(extracted)
        }
        return dirs
    }
}
