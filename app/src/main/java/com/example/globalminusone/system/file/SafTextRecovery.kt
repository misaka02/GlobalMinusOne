package com.example.globalminusone.system.file

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.UUID

data class SafTextRecovery(val id: String, val targetKey: String, val targetName: String,
    val createdAt: Long, val originalHash: String)
data class SafTextRestoreReview(val recovery: SafTextRecovery, val currentHash: String, val currentPreview: String)
data class OrphanSafRecovery(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val reason: String
)

/** Bounded, persistent originals. Provider writes are never claimed to be atomic. */
internal class SafTextRecoveryStore(private val directory: File,
    private val maxBytes: Long = 8L * 1024 * 1024, private val maxRecords: Int = 8) {
    companion object {
        private val lock = Any()
        private val UUID_REGEX = Regex("[a-f0-9-]{36}")
    }
    private fun part(id: String, suffix: String): File {
        require(UUID_REGEX.matches(id))
        return File(directory, "$id.$suffix")
    }
    private fun records(): List<SafTextRecovery> = directory.listFiles().orEmpty()
        .filter { it.extension == "properties" }
        .mapNotNull(::parseRecordSafely)

    private fun parseRecordSafely(file: File): SafTextRecovery? {
        if (file.length() > 16_384L) {
            AppRuntimeLogStore.warn(RuntimeLogCategory.STORAGE, "SAF_RECOVERY_CORRUPT", "跳过超大原文备份记录: ${file.name}")
            return null
        }
        return runCatchingCancellable {
            val p = Properties().apply { file.inputStream().use { load(it) } }
            val target = p.getProperty("target")?.takeIf { it.isNotBlank() }
                ?: error("缺少 target")
            val name = p.getProperty("name")?.takeIf { it.isNotBlank() }
                ?: error("缺少 name")
            val created = p.getProperty("created")?.toLongOrNull()
                ?: error("created 字段无效")
            val sha = p.getProperty("sha256")?.takeIf { it.isNotBlank() }
                ?: error("缺少 sha256")
            SafTextRecovery(file.nameWithoutExtension, target, name, created, sha)
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.STORAGE,
                "SAF_RECOVERY_CORRUPT",
                "跳过损坏原文备份记录 ${file.name}: ${err.message ?: "格式异常"}"
            )
        }.getOrNull()
    }
    fun pending(target: String): SafTextRecovery? = synchronized(lock) {
        records().filter { it.targetKey == target }.maxByOrNull { it.createdAt }
    }
    fun original(record: SafTextRecovery): File = synchronized(lock) {
        check(records().any { it == record }) { "原文备份记录已变化" }
        part(record.id, "txt").also {
            check(it.isFile && it.length() <= MAX_EDIT_TEXT_BYTES && textFingerprint(it.readBytes()) == record.originalHash) {
                "原文备份损坏；未覆盖目标"
            }
        }
    }
    private fun prepare(target: String, name: String, bytes: ByteArray): SafTextRecovery {
        check(bytes.size <= MAX_EDIT_TEXT_BYTES)
        check(target.length <= 4096 && name.length <= 512)
        check(directory.isDirectory || directory.mkdirs()) { "无法建立原文备份目录；未写入目标" }
        check(pending(target) == null) { "此文件有未完成原文备份，请先核对恢复；未写入目标" }
        val files = directory.listFiles() ?: error("无法检查备份容量；未写入目标")
        // Count orphan originals too. Never evict an unsuccessful save to make space.
        check(files.count { it.extension == "txt" } < maxRecords &&
            files.sumOf { it.length() } + bytes.size + 16_384 <= maxBytes) {
            "原文备份已满；未写入目标，请先处理未完成备份"
        }
        val record = SafTextRecovery(UUID.randomUUID().toString(), target, name, System.currentTimeMillis(), textFingerprint(bytes))
        val data = part(record.id, "txt")
        val metadata = part(record.id, "properties")
        val metadataTmp = part(record.id, "properties.tmp")
        try {
            FileOutputStream(data).use { it.write(bytes); it.fd.sync() }
            val p = Properties().apply {
                setProperty("target", target); setProperty("name", name)
                setProperty("created", record.createdAt.toString()); setProperty("sha256", record.originalHash)
            }
            FileOutputStream(metadataTmp).use { p.store(it, "GMO original text recovery"); it.fd.sync() }
            try {
                Files.move(
                    metadataTmp.toPath(),
                    metadata.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(metadataTmp.toPath(), metadata.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            original(record) // Verify persisted bytes before opening the provider for truncation.
        } catch (e: Exception) {
            metadataTmp.delete(); metadata.delete(); data.delete() // The provider has not been touched.
            throw e
        }
        return record
    }
    fun listOrphans(): List<OrphanSafRecovery> = synchronized(lock) {
        if (!directory.isDirectory) return@synchronized emptyList()
        val knownIds = records().mapTo(HashSet()) { it.id }
        directory.listFiles().orEmpty()
            .filter {
                it.isFile && it.extension == "txt" &&
                    UUID_REGEX.matches(it.nameWithoutExtension) &&
                    it.nameWithoutExtension !in knownIds
            }
            .map { txtFile ->
                val id = txtFile.nameWithoutExtension
                val reason = if (part(id, "properties").isFile) {
                    "元数据损坏，无法自动关联原目标"
                } else {
                    "缺少目标元数据"
                }
                OrphanSafRecovery(id, txtFile.name, txtFile.length(), txtFile.lastModified(), reason)
            }
            .sortedByDescending { it.lastModifiedMs }
    }
    fun orphanFile(orphan: OrphanSafRecovery): File = synchronized(lock) {
        part(orphan.id, "txt").also {
            check(it.isFile && it.length() <= MAX_EDIT_TEXT_BYTES) {
                "未关联原文备份不存在或超出编辑上限"
            }
        }
    }
    fun dismissOrphan(orphan: OrphanSafRecovery): Boolean = synchronized(lock) {
        part(orphan.id, "properties.tmp").delete()
        part(orphan.id, "properties").delete()
        part(orphan.id, "txt").delete()
        !part(orphan.id, "txt").exists()
    }
    private fun complete(record: SafTextRecovery) {
        // Metadata first: a crash leaves at worst a quota-counted orphan original, never a false recovery record.
        check(part(record.id, "properties").delete()) { "内容已核对，但备份记录清理失败" }
        part(record.id, "txt").delete()
    }
    fun save(target: String, name: String, original: ByteArray, replacement: ByteArray,
        read: () -> ByteArray, replace: (ByteArray) -> Unit) = synchronized(lock) {
        val record = prepare(target, name, original)
        try {
            requireUnchangedText(read(), record.originalHash)
            replace(replacement)
            check(textFingerprint(read()) == textFingerprint(replacement)) { "提供方写后读回内容不一致" }
            complete(record)
        } catch (e: Exception) {
            // A partial provider write cannot be distinguished from an external edit. Never
            // silently overwrite it with a rollback; retain the original for explicit review.
            throw IOException("保存未确认：${e.message}；原文备份已保留，请核对恢复或分享原文备份", e)
        }
    }
    fun restore(record: SafTextRecovery, expectedCurrentHash: String, read: () -> ByteArray,
        replace: (ByteArray) -> Unit) = synchronized(lock) {
        val bytes = original(record).readBytes()
        requireUnchangedText(read(), expectedCurrentHash)
        try {
            replace(bytes)
            check(textFingerprint(read()) == record.originalHash) { "恢复后读回内容不一致" }
            complete(record)
        } catch (e: Exception) {
            throw IOException("恢复未确认：${e.message}；原文备份仍保留，可分享取回", e)
        }
    }
}
