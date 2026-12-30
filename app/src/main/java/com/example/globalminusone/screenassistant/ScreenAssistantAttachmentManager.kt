package com.example.globalminusone.screenassistant

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

@Serializable
data class DownloadedLexiconAttachment(
    val id: String,
    val name: String,
    val fileName: String,
    val sourceUrl: String = "",
    val sizeBytes: Long = 0L,
    val entryCount: Int = 0,
    val sha256: String = "",
    val addedAtMs: Long = System.currentTimeMillis()
)

/**
 * Manages optional offline lexicons in filesDir/screen_assistant/attachments.
 */
internal object ScreenAssistantAttachmentManager {
    private const val DIR_NAME = "screen_assistant/attachments"
    private const val INDEX_FILE = "lexicons_index.json"
    private const val MAX_LEXICON_DECOMPRESSED_BYTES = 16L * 1024L * 1024L
    private val storeLock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private fun attachmentDir(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { mkdirs() }

    private fun indexFile(context: Context): File =
        File(attachmentDir(context), INDEX_FILE)

    fun listLexicons(context: Context): List<DownloadedLexiconAttachment> = synchronized(storeLock) {
        val f = indexFile(context)
        if (!f.exists()) return@synchronized emptyList()
        runCatchingCancellable {
            json.decodeFromString<List<DownloadedLexiconAttachment>>(f.readText(Charsets.UTF_8))
                .filter { File(attachmentDir(context), it.fileName).exists() }
        }.getOrElse { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OCR,
                "LEXICON_INDEX_CORRUPT",
                err.message ?: err.javaClass.simpleName
            )
            emptyList()
        }
    }

    private fun saveIndexLocked(context: Context, list: List<DownloadedLexiconAttachment>) {
        val target = indexFile(context)
        val tmp = File(target.parentFile, "$INDEX_FILE.tmp")
        try {
            tmp.writeText(json.encodeToString(list), Charsets.UTF_8)
            moveOrReplace(tmp, target)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun moveOrReplace(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Downloads a user-specified `.tsv`/`.txt`/`.json`/`.gz` lexicon URL into app-private attachments directory. */
    suspend fun downloadLexiconFromUrl(
        context: Context,
        rawUrl: String,
        displayName: String,
        expectedSha256: String = "",
        onProgressPercent: (Int) -> Unit = {}
    ): Result<DownloadedLexiconAttachment> = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val cleanUrl = rawUrl.trim()
        val parsedUrl = validateApiEndpointForConnect(cleanUrl).getOrElse {
            return@withContext Result.failure(it)
        }
        val dir = attachmentDir(context)
        val tmpFile = File(dir, "dl_${UUID.randomUUID()}.tmp")
        val activeConn = AtomicReference<HttpURLConnection?>(null)
        val cancelHook = currentCoroutineContext().job.invokeOnCompletion {
            activeConn.getAndSet(null)?.let { c -> runCatchingCancellable { c.disconnect() } }
        }
        try {
            runCatchingCancellable {
                val conn = openValidatedConnectionWithRedirects(parsedUrl, activeConn = activeConn)
                currentCoroutineContext().ensureActive()
                val code = conn.responseCode
                check(code in 200..299) { "下载失败 HTTP $code" }
                val total = conn.contentLengthLong.coerceAtLeast(0L)
                val shaHex = conn.inputStream.use { input ->
                    copyStreamWithSha256Bounded(input, tmpFile, 64L * 1024L * 1024L, "附件超过 64MB 安全上限") { copied ->
                        if (total > 0L) onProgressPercent(((copied * 100L) / total).toInt().coerceIn(0, 99))
                    }
                }
                if (expectedSha256.isNotBlank() && !shaHex.equals(expectedSha256.trim(), ignoreCase = true)) {
                    throw SecurityException("SHA-256 校验失败: $shaHex")
                }
                val entries = ScreenAssistantPolicy.parseLexiconContent(readMaybeGzipText(tmpFile, cleanUrl))
                require(entries.isNotEmpty()) { "未解析到有效词条（支持 JSON / TSV 制表符 / src|||tgt 格式）" }
                val attachment = commitNewLexicon(
                    context = context,
                    dir = dir,
                    entries = entries,
                    name = displayName.trim().ifBlank { cleanUrl.substringAfterLast('/').ifBlank { "在线离线词库" } },
                    sourceUrl = cleanUrl,
                    sha256 = shaHex
                )
                onProgressPercent(100)
                attachment
            }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "LEXICON_DOWNLOAD_FAIL", err.message ?: err.javaClass.simpleName)
            }
        } finally {
            cancelHook.dispose()
            activeConn.getAndSet(null)?.let { c -> runCatchingCancellable { c.disconnect() } }
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private suspend fun copyStreamWithSha256Bounded(
        input: InputStream,
        dest: File,
        maxBytes: Long,
        overflowMessage: String,
        onCopied: (Long) -> Unit = {}
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        FileOutputStream(dest).use { out ->
            val buf = ByteArray(16_384)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                copied += n
                check(copied <= maxBytes) { overflowMessage }
                out.write(buf, 0, n)
                digest.update(buf, 0, n)
                onCopied(copied)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Imports a user-selected local `.tsv`/`.txt`/`.json`/`.gz` lexicon via SAF Uri. */
    suspend fun importLexiconFromUri(context: Context, uri: Uri): Result<DownloadedLexiconAttachment> = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val dir = attachmentDir(context)
        val tmpFile = File(dir, "saf_${UUID.randomUUID()}.tmp")
        try {
            runCatchingCancellable {
                val displayName = resolveUriDisplayName(context, uri) ?: "本地导入词库"
                val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
                val shaHex = input.use { stream ->
                    copyStreamWithSha256Bounded(stream, tmpFile, 64L * 1024L * 1024L, "文件超过 64MB 上限")
                }
                val entries = ScreenAssistantPolicy.parseLexiconContent(readMaybeGzipText(tmpFile, displayName))
                require(entries.isNotEmpty()) { "文件中没有有效词条（支持 JSON / TSV / ||| 分隔）" }
                commitNewLexicon(
                    context = context,
                    dir = dir,
                    entries = entries,
                    name = displayName,
                    sourceUrl = "local://imported",
                    sha256 = shaHex
                )
            }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "LEXICON_IMPORT_FAIL", err.message ?: err.javaClass.simpleName)
            }
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private fun commitNewLexicon(
        context: Context,
        dir: File,
        entries: List<LexiconEntry>,
        name: String,
        sourceUrl: String,
        sha256: String
    ): DownloadedLexiconAttachment {
        val id = UUID.randomUUID().toString()
        val finalFileName = "lex_$id.tsv"
        val dest = File(dir, finalFileName)
        saveCanonicalLexiconTsv(dest, entries)
        val attachment = DownloadedLexiconAttachment(
            id = id,
            name = name,
            fileName = finalFileName,
            sourceUrl = sourceUrl,
            sizeBytes = dest.length(),
            entryCount = entries.size,
            sha256 = sha256
        )
        synchronized(storeLock) {
            saveIndexLocked(context, listLexicons(context) + attachment)
        }
        return attachment
    }

    /** Generates or appends entries to a local phrase cache pack so translations remain available offline. */
    suspend fun cacheTranslationPairsOffline(
        context: Context,
        pairs: List<Pair<String, String>>,
        packName: String = "本地翻译记忆词库"
    ): DownloadedLexiconAttachment? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val valid = pairs.filter { it.first.isNotBlank() && it.second.isNotBlank() && it.first.trim() != it.second.trim() }
        if (valid.isEmpty()) return@withContext null
        val dir = attachmentDir(context)
        synchronized(storeLock) {
            val existingList = listLexicons(context).toMutableList()
            val cacheItem = existingList.firstOrNull { it.sourceUrl == "local://memory-pack" }
            val existingMap = linkedMapOf<String, String>()
            if (cacheItem != null) {
                val file = File(dir, cacheItem.fileName)
                if (file.exists()) {
                    runCatchingCancellable { readBoundedUtf8File(file) }.getOrNull()?.let { text ->
                        ScreenAssistantPolicy.parseLexiconContent(text).forEach {
                            existingMap[it.source] = it.target
                        }
                    }
                }
            }
            valid.forEach { (s, t) -> existingMap[s.trim()] = t.trim() }
            val entries = existingMap.entries.map { LexiconEntry(it.key, it.value) }
            val id = cacheItem?.id ?: UUID.randomUUID().toString()
            val fileName = cacheItem?.fileName ?: "lex_$id.tsv"
            val dest = File(dir, fileName)
            saveCanonicalLexiconTsv(dest, entries)
            val updated = DownloadedLexiconAttachment(
                id = id,
                name = cacheItem?.name ?: packName,
                fileName = fileName,
                sourceUrl = "local://memory-pack",
                sizeBytes = dest.length(),
                entryCount = entries.size,
                sha256 = ""
            )
            existingList.removeAll { it.id == id }
            existingList.add(0, updated)
            saveIndexLocked(context, existingList)
            updated
        }
    }

    fun loadActiveLexiconMap(context: Context, lexiconId: String): Map<String, String> {
        val file = synchronized(storeLock) {
            val all = listLexicons(context)
            val chosen = all.firstOrNull { it.id == lexiconId } ?: all.firstOrNull() ?: return@synchronized null
            File(attachmentDir(context), chosen.fileName)
        } ?: return emptyMap()
        if (!file.isFile) return emptyMap()
        val text = runCatchingCancellable { readBoundedUtf8File(file) }.getOrNull() ?: return emptyMap()
        return ScreenAssistantPolicy.parseLexiconContent(text).associate { it.source to it.target }
    }

    internal fun readBoundedUtf8File(
        file: File,
        maxBytes: Long = MAX_LEXICON_DECOMPRESSED_BYTES
    ): String {
        val len = file.length()
        require(len in 0L..maxBytes) { "词库体积超过 16MB 安全上限" }
        return file.inputStream().use { readBoundedUtf8Stream(it, maxBytes) }
    }

    fun deleteLexicon(context: Context, lexiconId: String) = synchronized(storeLock) {
        val remaining = listLexicons(context).filter { item ->
            if (item.id == lexiconId) {
                runCatchingCancellable { File(attachmentDir(context), item.fileName).delete() }
                false
            } else {
                true
            }
        }
        saveIndexLocked(context, remaining)
    }

    internal fun readBoundedUtf8Stream(
        input: InputStream,
        maxBytes: Long = MAX_LEXICON_DECOMPRESSED_BYTES
    ): String = input.use { stream ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read < 0) break
            if (read == 0) continue
            total += read
            require(total <= maxBytes) { "词库解压后体积超过 16MB 安全上限" }
            out.write(buf, 0, read)
        }
        out.toString(Charsets.UTF_8.name())
    }

    private fun readMaybeGzipText(file: File, nameHint: String): String {
        val isGz = nameHint.endsWith(".gz", ignoreCase = true) || runCatchingCancellable {
            file.inputStream().use { ins -> ins.read() == 0x1f && ins.read() == 0x8b }
        }.getOrDefault(false)
        val stream: InputStream = if (isGz) GZIPInputStream(file.inputStream()) else file.inputStream()
        return readBoundedUtf8Stream(stream, MAX_LEXICON_DECOMPRESSED_BYTES)
    }

    private fun saveCanonicalLexiconTsv(file: File, entries: List<LexiconEntry>) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
                entries.forEach { e ->
                    writer.write(e.source.replace('\t', ' ').replace('\n', ' '))
                    writer.write('\t'.code)
                    writer.write(e.target.replace('\t', ' ').replace('\n', ' '))
                    writer.newLine()
                }
            }
            moveOrReplace(tmp, file)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun resolveUriDisplayName(context: Context, uri: Uri): String? = runCatchingCancellable {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}

private fun openValidatedConnectionWithRedirects(
    startUrl: java.net.URL,
    maxHops: Int = 5,
    activeConn: AtomicReference<HttpURLConnection?>? = null
): HttpURLConnection = openValidatedHttpConnection(startUrl, maxHops, activeConn)

internal fun openValidatedHttpConnection(
    startUrl: java.net.URL,
    maxHops: Int = 5,
    activeConn: AtomicReference<HttpURLConnection?>? = null
): HttpURLConnection {
    var current = startUrl
    for (hop in 0..maxHops) {
        val conn = (current.openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 25_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "GlobalMinusOne/2.10 ScreenAssistant")
        }
        activeConn?.set(conn)
        var disconnectOnExit = true
        try {
            val code = conn.responseCode
            if (code !in setOf(301, 302, 303, 307, 308)) {
                disconnectOnExit = false
                return conn
            }
            val location = conn.getHeaderField("Location")?.trim().orEmpty()
            require(hop < maxHops) { "下载重定向次数超过上限" }
            require(location.isNotEmpty()) { "下载重定向缺少目标地址（HTTP $code）" }
            val next = java.net.URL(current, location)
            com.example.globalminusone.data.policy.EndpointUrlPolicy.verifyRedirectTarget(
                originUrl = startUrl,
                targetUrl = next,
                publicHttpsMessage = "远程下载地址必须使用 HTTPS（仅局域网或本机服务允许明文 HTTP）"
            ).getOrThrow()
            current = next
        } finally {
            if (disconnectOnExit) {
                activeConn?.compareAndSet(conn, null)
                runCatchingCancellable { conn.disconnect() }
            }
        }
    }
    error("下载连接失败")
}
