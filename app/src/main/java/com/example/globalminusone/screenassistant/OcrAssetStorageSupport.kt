package com.example.globalminusone.screenassistant

import android.content.Context
import android.net.Uri
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.system.update.GitHubReleaseApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Low-level content-addressed storage, SHA-256 verification, ELF64 header checking,
 * and atomic staging helpers for downloaded/imported OCR models and native binaries.
 */
internal object OcrAssetStorageSupport {
    const val LOCAL_IMPORT_ORIGIN = "https://local-import.invalid/"

    private data class VerifiedFileStamp(val absolutePath: String, val bytes: Long, val lastModified: Long)
    private val verifiedStamps = ConcurrentHashMap<String, VerifiedFileStamp>()

    fun evictStamp(sha256: String) {
        verifiedStamps.remove(sha256)
    }

    fun isElf64AArch64Header(h: ByteArray): Boolean =
        h.size >= 20 &&
            h[0] == 0x7F.toByte() && h[1] == 'E'.code.toByte() && h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte() &&
            h[4] == 2.toByte() && h[5] == 1.toByte() &&
            (((h[18].toInt() and 0xFF) or ((h[19].toInt() and 0xFF) shl 8)) == 183)

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun createTempFileIn(dir: File): File {
        check(dir.isDirectory || dir.mkdirs()) { "无法建立 OCR 本地目录" }
        return File.createTempFile("ocr-", ".tmp", dir)
    }

    fun readMetadata(file: File): String = file.inputStream().use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            check(out.size() + n <= MAX_OCR_METADATA_BYTES) { "OCR 元数据超出安全上限" }
            out.write(buf, 0, n)
        }
        out.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }

    private fun moveAtomicallyOrReplace(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun writeMetadata(file: File, value: String) {
        val bytes = value.encodeToByteArray()
        require(bytes.size in 1..MAX_OCR_METADATA_BYTES)
        val temp = createTempFileIn(requireNotNull(file.parentFile))
        try {
            temp.outputStream().use { s ->
                s.write(bytes)
                s.fd.sync()
            }
            moveAtomicallyOrReplace(temp, file)
        } finally {
            temp.delete()
        }
    }

    fun checkedAssetFile(dir: File, asset: OcrFileAsset): File? {
        val stored = File(dir, asset.sha256)
        if (!stored.isFile || stored.length() != asset.bytes) {
            verifiedStamps.remove(asset.sha256)
            return null
        }
        val mtime = stored.lastModified()
        val cached = verifiedStamps[asset.sha256]
        if (cached != null && cached.absolutePath == stored.absolutePath && cached.bytes == asset.bytes && cached.lastModified == mtime) {
            return stored
        }
        val valid = stored.inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(65536)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > asset.bytes) return@use false
                md.update(buf, 0, n)
            }
            total == asset.bytes && md.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == asset.sha256
        }
        if (!valid) {
            verifiedStamps.remove(asset.sha256)
            return null
        }
        verifiedStamps[asset.sha256] = VerifiedFileStamp(stored.absolutePath, asset.bytes, mtime)
        return stored
    }

    suspend fun copyUriBoundedToTemp(
        context: Context,
        uri: Uri,
        dest: File,
        maxBytes: Long,
        readErr: String,
        sizeErr: String
    ) {
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { readErr }
        input.use { stream ->
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = stream.read(buf)
                    if (n < 0) break
                    total += n
                    check(total <= maxBytes) { sizeErr }
                    out.write(buf, 0, n)
                }
            }
        }
    }

    suspend fun importLocalFile(dir: File, name: String, input: InputStream, maxBytes: Long): OcrFileAsset {
        val clean = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").trimStart('.', '_', '-').take(110).ifBlank { "custom.bin" }
        val temp = createTempFileIn(dir)
        try {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            var total = 0L
            temp.outputStream().use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    check(total <= maxBytes) { "$clean 超过大小限制" }
                    out.write(buf, 0, n)
                    md.update(buf, 0, n)
                }
                check(total > 0L) { "$clean 文件为空" }
                out.fd.sync()
            }
            val asset = OcrFileAsset(
                clean,
                "$LOCAL_IMPORT_ORIGIN$clean",
                md.digest().joinToString("") { "%02x".format(it.toInt() and 255) },
                total
            )
            val dest = File(dir, asset.sha256)
            moveAtomicallyOrReplace(temp, dest)
            verifiedStamps[asset.sha256] = VerifiedFileStamp(dest.absolutePath, asset.bytes, dest.lastModified())
            return asset
        } finally {
            temp.delete()
        }
    }

    suspend fun installFiles(
        dir: File,
        assets: List<OcrFileAsset>,
        onProgress: (String, Long, Long) -> Unit,
        mirrorPrefix: String
    ) {
        val staged = mutableListOf<Pair<OcrFileAsset, File>>()
        try {
            for (asset in assets.distinctBy { it.sha256 }) {
                currentCoroutineContext().ensureActive()
                if (checkedAssetFile(dir, asset) != null) continue
                val tmp = createTempFileIn(dir)
                staged += asset to tmp
                downloadAsset(asset, tmp, onProgress, mirrorPrefix)
            }
            publish(dir, staged)
        } finally {
            staged.forEach { (_, p) -> p.delete() }
        }
    }

    suspend fun installArchive(dir: File, archive: File, assets: List<OcrFileAsset>) {
        val expected = assets.associateBy { it.name }
        check(expected.size == assets.size) { "OCR 扩展文件列表重复" }
        val staged = mutableListOf<Pair<OcrFileAsset, File>>()
        val ctx = currentCoroutineContext()
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries().asSequence().toList()
                check(zip.size() == assets.size && entries.size == assets.size && entries.map { it.name }.toSet() == expected.keys) {
                    "OCR 扩展归档内容不匹配"
                }
                for (entry in entries) {
                    ctx.ensureActive()
                    val asset = expected.getValue(entry.name)
                    check(!entry.isDirectory && entry.size == asset.bytes) { "${asset.name} 大小不匹配" }
                    val tmp = createTempFileIn(dir)
                    staged += asset to tmp
                    zip.getInputStream(entry).use { copyVerified(it, tmp, asset) { ctx.ensureActive() } }
                }
            }
            publish(dir, staged)
        } finally {
            staged.forEach { (_, p) -> p.delete() }
        }
    }

    suspend fun downloadAsset(
        asset: OcrFileAsset,
        destination: File,
        onProgress: (String, Long, Long) -> Unit,
        mirrorPrefix: String
    ) {
        check(!asset.url.startsWith(LOCAL_IMPORT_ORIGIN)) { "本地导入模型请重新选择文件" }
        val urls = buildList {
            val trim = mirrorPrefix.trim()
            if (trim.isNotBlank() && asset.url.startsWith("https://github.com/")) {
                add(OcrCatalogPolicy.applyMirrorPrefix(asset.url, trim))
            }
            add(asset.url)
        }.distinct()
        var lastErr: Throwable? = null
        for (u in urls) {
            currentCoroutineContext().ensureActive()
            val attempt = runCatchingCancellable {
                OcrCancellableHttp.run(u, 12_000, 28_000) { conn, cancel ->
                    check(conn.responseCode == 200) { "${asset.name} 下载失败（HTTP ${conn.responseCode}）" }
                    conn.inputStream.use {
                        copyVerified(it, destination, asset, isCancelled = { cancel.get() }) { count ->
                            if (cancel.get()) throw CancellationException()
                            onProgress(asset.name, count, asset.bytes)
                        }
                    }
                }
            }
            if (attempt.isSuccess) return
            lastErr = attempt.exceptionOrNull()
            destination.delete()
        }
        throw (lastErr ?: IllegalStateException("${asset.name} 下载失败"))
    }

    private suspend fun publish(dir: File, staged: List<Pair<OcrFileAsset, File>>) {
        currentCoroutineContext().ensureActive()
        for ((asset, tmp) in staged) {
            val dest = File(dir, asset.sha256)
            moveAtomicallyOrReplace(tmp, dest)
            verifiedStamps[asset.sha256] = VerifiedFileStamp(dest.absolutePath, asset.bytes, dest.lastModified())
        }
    }

    private fun copyVerified(
        input: InputStream,
        dest: File,
        asset: OcrFileAsset,
        isCancelled: () -> Boolean = { false },
        onRead: (Long) -> Unit
    ) {
        val (_, actualSha) = GitHubReleaseApiClient.copyStreamWithSha256(
            input = input,
            dest = dest,
            maxBytes = asset.bytes,
            exactBytes = asset.bytes,
            label = asset.name,
            isCancelled = isCancelled,
            onProgress = onRead
        )
        check(actualSha == asset.sha256) { "${asset.name} 校验失败" }
    }
}
