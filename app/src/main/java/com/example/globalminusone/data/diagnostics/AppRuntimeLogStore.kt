package com.example.globalminusone.data.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@Serializable
enum class RuntimeLogLevel(val badge: String) {
    INFO("信息"),
    WARN("警告"),
    ERROR("错误")
}

@Serializable
enum class RuntimeLogCategory(val label: String) {
    OVERLAY("悬浮窗"),
    STORAGE("配置存储"),
    CUSTOM_CARD("自定义卡片"),
    WEBDAV("WebDAV同步"),
    SCENARIO("情景模式"),
    OCR("识屏OCR"),
    AI_AGENT("AI管家"),
    CRASH("崩溃快照"),
    FILE("文件工作区"),
    BROWSER("内置浏览器"),
    EMBEDDED("应用小窗"),
    BACKUP("备份同步"),
    PRIVILEGE("特权通道"),
    UPDATE("在线更新")
}

@Serializable
data class RuntimeLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: RuntimeLogLevel,
    val category: RuntimeLogCategory,
    val code: String,
    val message: String,
    val refId: String = ""
)

@Serializable
data class CrashSnapshot(
    val timestampMs: Long,
    val threadName: String,
    val summary: String,
    val redactedTrace: String
)

data class DiagnosticClearReceipt(
    val memoryCleared: Boolean,
    val diskConfirmed: Boolean,
    val diskError: String = ""
)

internal data class ProcessExitSnapshot(
    val timestampMs: Long,
    val reason: Int,
    val importance: Int,
    val pssKb: Long,
    val rssKb: Long,
    val description: String
)

private const val EXIT_REASON_SIGNALED = 2
private const val EXIT_REASON_LOW_MEMORY = 3
private const val EXIT_REASON_CRASH = 4
private const val EXIT_REASON_CRASH_NATIVE = 5
private const val EXIT_REASON_ANR = 6
private const val EXIT_REASON_EXCESSIVE_RESOURCE = 9
private const val EXIT_REASON_PACKAGE_UPDATED = 16

internal fun isAbnormalProcessExitReason(reason: Int): Boolean =
    reason >= EXIT_REASON_SIGNALED && reason != EXIT_REASON_PACKAGE_UPDATED

private val EXIT_REASON_NAMES = arrayOf(
    "UNKNOWN", "EXIT_SELF", "SIGNALED", "LOW_MEMORY",
    "CRASH", "CRASH_NATIVE", "ANR", "INITIALIZATION_FAILURE",
    "PERMISSION_CHANGE", "EXCESSIVE_RESOURCE_USAGE", "USER_REQUESTED", "USER_STOPPED",
    "DEPENDENCY_DIED", "OTHER", "FREEZER", "PACKAGE_STATE_CHANGE", "PACKAGE_UPDATED"
)

internal fun processExitReasonName(reason: Int): String =
    EXIT_REASON_NAMES.getOrNull(reason) ?: "REASON_$reason"

internal fun processImportanceName(importance: Int): String = when (importance) {
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "FOREGROUND(100)"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "FOREGROUND_SERVICE(125)"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "VISIBLE(200)"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "PERCEPTIBLE(230)"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "SERVICE(300)"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "CACHED(400)"
    else -> importance.toString()
}

internal fun pickLatestAbnormalExit(exits: List<ProcessExitSnapshot>): ProcessExitSnapshot? =
    exits.asSequence()
        .filter { it.timestampMs > 0L && isAbnormalProcessExitReason(it.reason) }
        .maxByOrNull { it.timestampMs }

internal fun formatProcessExitMessage(exit: ProcessExitSnapshot): String {
    val timeText = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(Date(exit.timestampMs))
    val pssMb = String.format(Locale.US, "%.1f", exit.pssKb.coerceAtLeast(0L) / 1024.0)
    val rssMb = String.format(Locale.US, "%.1f", exit.rssKb.coerceAtLeast(0L) / 1024.0)
    val cleanDesc = AgentLogRedactor.redact(exit.description, maxChars = 160)
    val descPart = if (cleanDesc.isNotBlank()) " desc=$cleanDesc" else ""
    return "上次进程退出 time=$timeText reason=${processExitReasonName(exit.reason)} " +
        "importance=${processImportanceName(exit.importance)} pss=${pssMb}MB rss=${rssMb}MB$descPart"
}

internal fun shouldPersistRecentEvent(entry: RuntimeLogEntry): Boolean {
    if (entry.code == "OVERLAY_DESTROY") return true
    if (entry.level == RuntimeLogLevel.ERROR) return true
    if (entry.level != RuntimeLogLevel.WARN) return false
    return entry.category == RuntimeLogCategory.OVERLAY ||
        entry.category == RuntimeLogCategory.STORAGE ||
        entry.category == RuntimeLogCategory.PRIVILEGE ||
        entry.category == RuntimeLogCategory.BACKUP ||
        entry.category == RuntimeLogCategory.AI_AGENT ||
        entry.category == RuntimeLogCategory.CRASH
}

/**
 * In-process runtime event ring buffer + sanitized persistent crash/error diagnostics.
 *
 * Guarantees:
 * - Zero caller-thread disk I/O on [initDiskPersistence];
 * - Dual clear epochs (`clearEpoch` + `crashClearEpoch`) prevent cleared entries or crash snapshots
 *   from resurrecting when asynchronous startup replay races with user clear actions;
 * - Strict bounded reads for all diagnostic files and atomic temp-then-move writes;
 * - Second-pass redaction on report export to protect legacy disk records.
 */
internal object AppRuntimeLogStore {
    const val MAX_RING_ENTRIES = 300
    internal const val MAX_PERSISTED_RECENT_EVENTS = 30
    private const val MAX_RECENT_EVENTS_BYTES = 24 * 1024L
    internal const val MAX_RECENT_EVENTS_READ_BYTES = 64 * 1024L
    internal const val MAX_CRASH_FILE_BYTES = 64 * 1024L
    private const val MAX_ERROR_LOG_BYTES = 128 * 1024L
    private const val MAX_EXIT_TS_FILE_BYTES = 128L
    private const val DIAGNOSTICS_DIR = "diagnostics"
    internal const val FILE_LAST_CRASH = "last_crash.json"
    private const val FILE_ERROR_LOG = "errors.log"
    internal const val FILE_RECENT_EVENTS = "recent_events.jsonl"
    internal const val FILE_LAST_EXIT_TS = "last_exit_ts.txt"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val ringLock = Any()
    private val crashLock = Any()
    private val diskLock = Any()
    private val ring = ArrayDeque<RuntimeLogEntry>(MAX_RING_ENTRIES)
    private val nextId = AtomicLong(1L)
    private val clearEpoch = AtomicLong(0L)
    private val crashClearEpoch = AtomicLong(0L)
    private val diskInitDone = AtomicBoolean(false)
    private val ioDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "gmo-diag-log").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var diagnosticsDir: File? = null

    private val _entries = MutableStateFlow<List<RuntimeLogEntry>>(emptyList())
    val entries: StateFlow<List<RuntimeLogEntry>> = _entries.asStateFlow()

    private val _lastCrash = MutableStateFlow<CrashSnapshot?>(null)
    val lastCrash: StateFlow<CrashSnapshot?> = _lastCrash.asStateFlow()

    /**
     * Configures the diagnostics directory and crash handler on the caller thread without performing
     * any blocking disk I/O; directory creation and historical replay run asynchronously on [ioScope].
     */
    fun initDiskPersistence(context: Context) {
        val app = context.applicationContext
        val dir = File(app.filesDir, DIAGNOSTICS_DIR)
        diagnosticsDir = dir
        if (!diskInitDone.compareAndSet(false, true)) return
        val initLogEpoch = clearEpoch.get()
        val initCrashEpoch = crashClearEpoch.get()
        installUncaughtCrashHook(dir)
        ioScope.launch {
            runCatching { dir.mkdirs() }
            loadRecentEventsFromDir(dir, initLogEpoch)
            loadLastCrashFromDir(dir, initCrashEpoch, initLogEpoch)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val exits = collectHistoricalProcessExitsApi30(app)
                recordHistoricalProcessExitIfNew(dir, exits, initLogEpoch)
            }
        }
    }

    fun record(
        level: RuntimeLogLevel,
        category: RuntimeLogCategory,
        code: String,
        message: String,
        refId: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val entry = buildEntry(level, category, code, message, refId, timestampMs) ?: return
        val epoch = appendEntryToRing(entry)
        scheduleDiskPersist(entry, epoch)
    }

    private fun buildEntry(
        level: RuntimeLogLevel,
        category: RuntimeLogCategory,
        code: String,
        message: String,
        refId: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): RuntimeLogEntry? {
        val cleanMsg = AgentLogRedactor.redact(message)
        if (cleanMsg.isBlank()) return null
        return RuntimeLogEntry(
            id = nextId.getAndIncrement(),
            timestampMs = timestampMs,
            level = level,
            category = category,
            code = code.trim().take(48).ifBlank { "EVENT" },
            message = cleanMsg,
            refId = AgentLogRedactor.redact(refId, maxChars = 64)
        )
    }

    private fun recordIfEpochMatches(
        expectedEpoch: Long,
        level: RuntimeLogLevel,
        category: RuntimeLogCategory,
        code: String,
        message: String,
        timestampMs: Long,
        skipIfPresent: (ArrayDeque<RuntimeLogEntry>) -> Boolean = { false }
    ): Boolean {
        val entry = buildEntry(level, category, code, message, timestampMs = timestampMs) ?: return false
        val recordedEpoch = synchronized(ringLock) {
            if (clearEpoch.get() != expectedEpoch || skipIfPresent(ring)) return@synchronized null
            if (ring.size >= MAX_RING_ENTRIES) ring.removeFirst()
            ring.addLast(entry)
            _entries.value = ring.toList()
            expectedEpoch
        } ?: return false
        scheduleDiskPersist(entry, recordedEpoch)
        return true
    }

    private fun scheduleDiskPersist(entry: RuntimeLogEntry, epoch: Long) {
        val dir = diagnosticsDir ?: return
        val persistError = entry.level == RuntimeLogLevel.ERROR
        val persistRecent = shouldPersistRecentEvent(entry)
        if (persistError || persistRecent) {
            ioScope.launch {
                if (persistError) appendErrorLine(dir, entry, epoch)
                if (persistRecent) appendRecentEvent(dir, entry, epoch)
            }
        }
    }

    private fun appendEntryToRing(entry: RuntimeLogEntry): Long = synchronized(ringLock) {
        if (ring.size >= MAX_RING_ENTRIES) ring.removeFirst()
        ring.addLast(entry)
        _entries.value = ring.toList()
        clearEpoch.get()
    }

    fun info(category: RuntimeLogCategory, code: String, message: String, refId: String = "") {
        record(RuntimeLogLevel.INFO, category, code, message, refId)
    }

    fun warn(category: RuntimeLogCategory, code: String, message: String, refId: String = "") {
        record(RuntimeLogLevel.WARN, category, code, message, refId)
    }

    fun error(category: RuntimeLogCategory, code: String, message: String, refId: String = "") {
        record(RuntimeLogLevel.ERROR, category, code, message, refId)
    }

    fun query(
        level: RuntimeLogLevel? = null,
        category: RuntimeLogCategory? = null,
        limit: Int = 50
    ): List<RuntimeLogEntry> {
        val cap = limit.coerceIn(1, MAX_RING_ENTRIES)
        return _entries.value
            .asReversed()
            .asSequence()
            .filter { (level == null || it.level == level) && (category == null || it.category == category) }
            .take(cap)
            .toList()
    }

    fun clearLogs() {
        synchronized(ringLock) {
            clearEpoch.incrementAndGet()
            ring.clear()
            _entries.value = emptyList()
        }
        diagnosticsDir?.let { dir ->
            ioScope.launch { deleteLogFilesLocked(dir) }
        }
    }

    suspend fun clearLogsAndVerifyDisk(): DiagnosticClearReceipt {
        synchronized(ringLock) {
            clearEpoch.incrementAndGet()
            ring.clear()
            _entries.value = emptyList()
        }
        val dir = diagnosticsDir ?: return DiagnosticClearReceipt(memoryCleared = true, diskConfirmed = true)
        return withContext(ioDispatcher) {
            val err = deleteLogFilesLocked(dir)
            DiagnosticClearReceipt(memoryCleared = true, diskConfirmed = err == null, diskError = err.orEmpty())
        }
    }

    fun clearLastCrash() {
        synchronized(crashLock) { crashClearEpoch.incrementAndGet() }
        val dir = diagnosticsDir
        if (dir == null) {
            synchronized(crashLock) { _lastCrash.value = null }
            return
        }
        ioScope.launch {
            if (deleteCrashFilesLocked(dir) == null) {
                synchronized(crashLock) { _lastCrash.value = null }
            }
        }
    }

    suspend fun clearLastCrashAndVerifyDisk(): DiagnosticClearReceipt {
        synchronized(crashLock) { crashClearEpoch.incrementAndGet() }
        val dir = diagnosticsDir
        if (dir == null) {
            synchronized(crashLock) { _lastCrash.value = null }
            return DiagnosticClearReceipt(memoryCleared = true, diskConfirmed = true)
        }
        return withContext(ioDispatcher) {
            val err = deleteCrashFilesLocked(dir)
            if (err == null) {
                synchronized(crashLock) { _lastCrash.value = null }
            }
            DiagnosticClearReceipt(
                memoryCleared = err == null,
                diskConfirmed = err == null,
                diskError = err.orEmpty()
            )
        }
    }

    internal fun initDiskDirForTest(dir: File?) {
        diagnosticsDir = dir
    }

    internal fun currentLogClearEpochForTest(): Long = clearEpoch.get()

    internal fun currentCrashClearEpochForTest(): Long = crashClearEpoch.get()

    internal suspend fun flushDiskIoForTest() {
        withContext(ioDispatcher) { Unit }
    }

    internal fun loadRecentEventsFromDir(dir: File, expectedEpoch: Long = clearEpoch.get()) {
        if (clearEpoch.get() != expectedEpoch) return
        val rawText = synchronized(diskLock) {
            if (clearEpoch.get() != expectedEpoch) return@synchronized ""
            readTailUtf8(File(dir, FILE_RECENT_EVENTS), MAX_RECENT_EVENTS_READ_BYTES)
        }
        if (rawText.isBlank()) return
        val restored = rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> runCatching { json.decodeFromString(RuntimeLogEntry.serializer(), line) }.getOrNull() }
            .toList()
            .takeLast(MAX_PERSISTED_RECENT_EVENTS)
        if (restored.isEmpty()) return
        synchronized(ringLock) {
            if (clearEpoch.get() != expectedEpoch) return
            restored.forEach { old ->
                val cleanMsg = AgentLogRedactor.redact(old.message)
                if (cleanMsg.isBlank()) return@forEach
                val replayed = old.copy(
                    id = nextId.getAndIncrement(),
                    code = old.code.trim().take(48).ifBlank { "EVENT" },
                    message = cleanMsg,
                    refId = AgentLogRedactor.redact(old.refId, maxChars = 64)
                )
                if (ring.size >= MAX_RING_ENTRIES) ring.removeFirst()
                ring.addLast(replayed)
            }
            _entries.value = ring.toList()
        }
    }

    internal fun loadLastCrashFromDir(
        dir: File,
        expectedCrashEpoch: Long = crashClearEpoch.get(),
        expectedLogEpoch: Long = clearEpoch.get()
    ) {
        if (crashClearEpoch.get() != expectedCrashEpoch) return
        val raw = synchronized(diskLock) {
            if (crashClearEpoch.get() != expectedCrashEpoch) return@synchronized null
            readBoundedUtf8Strict(File(dir, FILE_LAST_CRASH), MAX_CRASH_FILE_BYTES)
        } ?: return
        val parsed = runCatching { json.decodeFromString(CrashSnapshot.serializer(), raw) }.getOrNull() ?: return
        val sanitized = parsed.copy(
            threadName = AgentLogRedactor.redact(parsed.threadName, maxChars = 64).ifBlank { "unknown" },
            summary = AgentLogRedactor.redact(parsed.summary, maxChars = 240),
            redactedTrace = AgentLogRedactor.redact(parsed.redactedTrace, maxChars = 1200)
        )
        val published = synchronized(crashLock) {
            if (crashClearEpoch.get() != expectedCrashEpoch) return@synchronized false
            _lastCrash.value = sanitized
            true
        }
        if (!published) return
        recordIfEpochMatches(
            expectedEpoch = expectedLogEpoch,
            level = RuntimeLogLevel.ERROR,
            category = RuntimeLogCategory.CRASH,
            code = "PREVIOUS_CRASH",
            message = "检测到上次崩溃：${sanitized.summary}",
            timestampMs = sanitized.timestampMs,
            skipIfPresent = { existing ->
                existing.any { it.code == "PREVIOUS_CRASH" && it.timestampMs == sanitized.timestampMs }
            }
        )
    }

    internal fun persistCrashSnapshotAtomically(dir: File, snapshot: CrashSnapshot) {
        val sanitized = snapshot.copy(
            threadName = AgentLogRedactor.redact(snapshot.threadName, maxChars = 64).ifBlank { "unknown" },
            summary = AgentLogRedactor.redact(snapshot.summary, maxChars = 240),
            redactedTrace = AgentLogRedactor.redact(snapshot.redactedTrace, maxChars = 1200)
        )
        val payload = json.encodeToString(CrashSnapshot.serializer(), sanitized)
        writeTextAtomically(File(dir, FILE_LAST_CRASH), payload)
    }

    internal fun recordHistoricalProcessExitIfNew(
        dir: File,
        exits: List<ProcessExitSnapshot>,
        expectedEpoch: Long = clearEpoch.get()
    ): Boolean {
        if (clearEpoch.get() != expectedEpoch) return false
        val latest = pickLatestAbnormalExit(exits) ?: return false
        val isNew = synchronized(diskLock) {
            if (clearEpoch.get() != expectedEpoch) return@synchronized false
            val marker = File(dir, FILE_LAST_EXIT_TS)
            val previousTs = readBoundedUtf8Strict(marker, MAX_EXIT_TS_FILE_BYTES)?.trim()?.toLongOrNull()
            if (previousTs == latest.timestampMs) return@synchronized false
            runCatching { writeTextAtomically(marker, latest.timestampMs.toString()) }
            true
        }
        if (!isNew) return false
        val level = when (latest.reason) {
            EXIT_REASON_LOW_MEMORY,
            EXIT_REASON_CRASH,
            EXIT_REASON_CRASH_NATIVE,
            EXIT_REASON_ANR,
            EXIT_REASON_EXCESSIVE_RESOURCE -> RuntimeLogLevel.ERROR
            else -> RuntimeLogLevel.WARN
        }
        return recordIfEpochMatches(
            expectedEpoch = expectedEpoch,
            level = level,
            category = RuntimeLogCategory.CRASH,
            code = "LAST_PROCESS_EXIT",
            message = formatProcessExitMessage(latest),
            timestampMs = latest.timestampMs
        )
    }

    fun formatSanitizedReport(healthSummary: String, limit: Int = 60): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT)
        val sb = StringBuilder()
        sb.appendLine("=== GlobalMinusOne 脱敏运行诊断报告 ===")
        sb.appendLine(AgentLogRedactor.redact(healthSummary, maxChars = 1600))
        _lastCrash.value?.let { crash ->
            sb.appendLine("\n--- 上次未捕获异常 (${fmt.format(Date(crash.timestampMs))}) ---")
            sb.appendLine("线程: ${AgentLogRedactor.redact(crash.threadName, maxChars = 64)}")
            sb.appendLine("摘要: ${AgentLogRedactor.redact(crash.summary, maxChars = 240)}")
            sb.appendLine(AgentLogRedactor.redact(crash.redactedTrace, maxChars = 1200))
        }
        val logs = query(limit = limit)
        sb.appendLine("\n--- 最近事件 (${logs.size} 条) ---")
        logs.forEach { e ->
            val safeCode = AgentLogRedactor.redact(e.code, maxChars = 48).ifBlank { "EVENT" }
            val safeRef = AgentLogRedactor.redact(e.refId, maxChars = 64)
            val safeMsg = AgentLogRedactor.redact(e.message, maxChars = 400)
            val ref = if (safeRef.isNotBlank()) " [$safeRef]" else ""
            sb.appendLine("${fmt.format(Date(e.timestampMs))} [${e.level.badge}/${e.category.label}] $safeCode$ref: $safeMsg")
        }
        return sb.toString().trimEnd()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun collectHistoricalProcessExitsApi30(context: Context): List<ProcessExitSnapshot> = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching emptyList()
        am.getHistoricalProcessExitReasons(context.packageName, 0, 5).map { info: ApplicationExitInfo ->
            ProcessExitSnapshot(
                timestampMs = info.timestamp,
                reason = info.reason,
                importance = info.importance,
                pssKb = info.pss,
                rssKb = info.rss,
                description = info.description.orEmpty()
            )
        }
    }.getOrDefault(emptyList())

    private fun deleteLogFilesLocked(dir: File): String? {
        val errs = listOf(
            FILE_ERROR_LOG,
            "$FILE_ERROR_LOG.tmp",
            FILE_RECENT_EVENTS,
            "$FILE_RECENT_EVENTS.tmp"
        ).mapNotNull { name -> deleteDiagnosticFileLocked(diskLock, File(dir, name)) }
        return errs.joinToString("; ").ifBlank { null }
    }

    private fun deleteCrashFilesLocked(dir: File): String? {
        val errs = listOf(FILE_LAST_CRASH, "$FILE_LAST_CRASH.tmp")
            .mapNotNull { name -> deleteDiagnosticFileLocked(diskLock, File(dir, name)) }
        return errs.joinToString("; ").ifBlank { null }
    }

    private fun appendRecentEvent(dir: File, entry: RuntimeLogEntry, epoch: Long) {
        synchronized(diskLock) {
            if (clearEpoch.get() != epoch) return
            runCatching {
                val file = File(dir, FILE_RECENT_EVENTS)
                val existing = readTailUtf8(file, MAX_RECENT_EVENTS_READ_BYTES)
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toMutableList()
                existing += json.encodeToString(RuntimeLogEntry.serializer(), entry)
                val trimmed = existing.takeLast(MAX_PERSISTED_RECENT_EVENTS).toMutableList()
                var payload = trimmed.joinToString("\n", postfix = "\n")
                while (trimmed.size > 1 && payload.toByteArray(Charsets.UTF_8).size > MAX_RECENT_EVENTS_BYTES) {
                    trimmed.removeAt(0)
                    payload = trimmed.joinToString("\n", postfix = "\n")
                }
                if (payload.toByteArray(Charsets.UTF_8).size > MAX_RECENT_EVENTS_BYTES) return
                writeTextAtomically(file, payload)
            }
        }
    }

    private fun installUncaughtCrashHook(dir: File) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val snapshot = CrashSnapshot(
                    timestampMs = System.currentTimeMillis(),
                    threadName = thread.name.take(64),
                    summary = AgentLogRedactor.redact("${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}", 240),
                    redactedTrace = AgentLogRedactor.redactStackTrace(throwable)
                )
                persistCrashSnapshotAtomically(dir, snapshot)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun appendErrorLine(dir: File, entry: RuntimeLogEntry, epoch: Long) {
        synchronized(diskLock) {
            if (clearEpoch.get() != epoch) return
            runCatching {
                dir.mkdirs()
                val file = File(dir, FILE_ERROR_LOG)
                if (file.isFile && file.length() > MAX_ERROR_LOG_BYTES) {
                    val tailLines = readTailUtf8(file, MAX_ERROR_LOG_BYTES)
                        .lineSequence()
                        .filter { it.isNotEmpty() }
                        .toList()
                        .takeLast(120)
                    writeTextAtomically(file, tailLines.joinToString("\n", postfix = "\n"))
                }
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(entry.timestampMs))
                val ref = if (entry.refId.isNotBlank()) " [${entry.refId}]" else ""
                file.appendText("$fmt [${entry.category.name}] ${entry.code}$ref ${entry.message}\n")
            }
        }
    }
}

private fun readBoundedUtf8Strict(file: File, maxBytes: Long): String? {
    if (!file.isFile || maxBytes <= 0L) return null
    return runCatching {
        if (file.length() > maxBytes) return@runCatching null
        val cap = maxBytes.toInt()
        val out = ByteArrayOutputStream(minOf(cap, 4096))
        val buf = ByteArray(4096)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size().toLong() + n > maxBytes) return@runCatching null
                out.write(buf, 0, n)
            }
        }
        out.toString(Charsets.UTF_8.name())
    }.getOrNull()
}

private fun readTailUtf8(file: File, maxBytes: Long): String {
    if (!file.isFile || maxBytes <= 0L) return ""
    return runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len <= 0L) return@runCatching ""
            val start = (len - maxBytes).coerceAtLeast(0L)
            val toRead = (len - start).toInt()
            raf.seek(start)
            val bytes = ByteArray(toRead)
            raf.readFully(bytes)
            val text = String(bytes, Charsets.UTF_8)
            if (start == 0L) text else text.substringAfter('\n', missingDelimiterValue = "")
        }
    }.getOrDefault("")
}

private fun writeTextAtomically(target: File, content: String) {
    target.parentFile?.let { parent ->
        if (!parent.exists()) parent.mkdirs()
    }
    val tmp = File(target.parentFile, "${target.name}.tmp")
    val bytes = content.toByteArray(Charsets.UTF_8)
    try {
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.io.IOException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (tmp.exists()) {
            runCatching { tmp.delete() }
        }
    }
}

private fun deleteDiagnosticFileLocked(diskLock: Any, target: File): String? = synchronized(diskLock) {
    if (!target.exists()) return@synchronized null
    val deleted = runCatching { target.delete() }.getOrElse { return@synchronized (it.message ?: "删除异常") }
    if (deleted && !target.exists()) null else "无法删除磁盘文件 ${target.name}"
}
