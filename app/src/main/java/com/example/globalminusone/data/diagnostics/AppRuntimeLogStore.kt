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
import java.io.File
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
    CRASH("崩溃快照")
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
    val relevantCategory = entry.category == RuntimeLogCategory.OVERLAY ||
        entry.category == RuntimeLogCategory.AI_AGENT ||
        entry.category == RuntimeLogCategory.CRASH
    if (!relevantCategory) return false
    return entry.level == RuntimeLogLevel.WARN || entry.level == RuntimeLogLevel.ERROR
}

/**
 * In-process runtime event ring buffer + sanitized persistent crash/error diagnostics.
 * Works completely offline with zero AI API configuration required.
 */
internal object AppRuntimeLogStore {
    const val MAX_RING_ENTRIES = 300
    internal const val MAX_PERSISTED_RECENT_EVENTS = 30
    private const val MAX_RECENT_EVENTS_BYTES = 24 * 1024L
    private const val MAX_ERROR_LOG_BYTES = 128 * 1024L
    private const val DIAGNOSTICS_DIR = "diagnostics"
    private const val FILE_LAST_CRASH = "last_crash.json"
    private const val FILE_ERROR_LOG = "errors.log"
    internal const val FILE_RECENT_EVENTS = "recent_events.jsonl"
    internal const val FILE_LAST_EXIT_TS = "last_exit_ts.txt"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ringLock = Any()
    private val diskLock = Any()
    private val ring = ArrayDeque<RuntimeLogEntry>(MAX_RING_ENTRIES)
    private val nextId = AtomicLong(1L)
    private val clearEpoch = AtomicLong(0L)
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

    fun initDiskPersistence(context: Context) {
        val app = context.applicationContext
        val dir = File(app.filesDir, DIAGNOSTICS_DIR).apply { mkdirs() }
        diagnosticsDir = dir
        if (!diskInitDone.compareAndSet(false, true)) return
        loadRecentEventsFromDir(dir)
        loadLastCrashFromDir(dir)
        installUncaughtCrashHook(dir)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ioScope.launch {
                val exits = collectHistoricalProcessExitsApi30(app)
                recordHistoricalProcessExitIfNew(dir, exits)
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
        val cleanMsg = AgentLogRedactor.redact(message)
        if (cleanMsg.isBlank()) return
        val entry = RuntimeLogEntry(
            id = nextId.getAndIncrement(),
            timestampMs = timestampMs,
            level = level,
            category = category,
            code = code.trim().take(48).ifBlank { "EVENT" },
            message = cleanMsg,
            refId = AgentLogRedactor.redact(refId, maxChars = 64)
        )
        val epoch = appendEntryToRing(entry)
        val dir = diagnosticsDir ?: return
        val persistError = level == RuntimeLogLevel.ERROR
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
        val dir = diagnosticsDir
        if (dir == null) {
            _lastCrash.value = null
            return
        }
        ioScope.launch {
            if (deleteDiagnosticFileLocked(diskLock, File(dir, FILE_LAST_CRASH)) == null) {
                _lastCrash.value = null
            }
        }
    }

    suspend fun clearLastCrashAndVerifyDisk(): DiagnosticClearReceipt {
        val dir = diagnosticsDir
        if (dir == null) {
            _lastCrash.value = null
            return DiagnosticClearReceipt(memoryCleared = true, diskConfirmed = true)
        }
        return withContext(ioDispatcher) {
            val err = deleteDiagnosticFileLocked(diskLock, File(dir, FILE_LAST_CRASH))
            if (err == null) _lastCrash.value = null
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

    internal suspend fun flushDiskIoForTest() {
        withContext(ioDispatcher) { Unit }
    }

    internal fun loadRecentEventsFromDir(dir: File) {
        val rawLines = synchronized(diskLock) {
            val file = File(dir, FILE_RECENT_EVENTS)
            if (!file.isFile) return@synchronized emptyList()
            runCatching { file.readLines() }.getOrDefault(emptyList())
        }
        if (rawLines.isEmpty()) return
        val restored = rawLines.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> runCatching { json.decodeFromString(RuntimeLogEntry.serializer(), line) }.getOrNull() }
            .toList()
            .takeLast(MAX_PERSISTED_RECENT_EVENTS)
        if (restored.isEmpty()) return
        synchronized(ringLock) {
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

    internal fun recordHistoricalProcessExitIfNew(dir: File, exits: List<ProcessExitSnapshot>): Boolean {
        val latest = pickLatestAbnormalExit(exits) ?: return false
        val isNew = synchronized(diskLock) {
            val marker = File(dir, FILE_LAST_EXIT_TS)
            val previousTs = if (marker.isFile) runCatching { marker.readText().trim().toLongOrNull() }.getOrNull() else null
            if (previousTs == latest.timestampMs) return@synchronized false
            runCatching { marker.writeText(latest.timestampMs.toString()) }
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
        record(
            level = level,
            category = RuntimeLogCategory.CRASH,
            code = "LAST_PROCESS_EXIT",
            message = formatProcessExitMessage(latest),
            timestampMs = latest.timestampMs
        )
        return true
    }

    fun formatSanitizedReport(healthSummary: String, limit: Int = 60): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT)
        val sb = StringBuilder()
        sb.appendLine("=== GlobalMinusOne 脱敏运行诊断报告 ===")
        sb.appendLine(AgentLogRedactor.redact(healthSummary, maxChars = 1600))
        _lastCrash.value?.let { crash ->
            sb.appendLine("\n--- 上次未捕获异常 (${fmt.format(Date(crash.timestampMs))}) ---")
            sb.appendLine("线程: ${crash.threadName}")
            sb.appendLine("摘要: ${crash.summary}")
            sb.appendLine(crash.redactedTrace)
        }
        val logs = query(limit = limit)
        sb.appendLine("\n--- 最近事件 (${logs.size} 条) ---")
        logs.forEach { e ->
            val ref = if (e.refId.isNotBlank()) " [${e.refId}]" else ""
            sb.appendLine("${fmt.format(Date(e.timestampMs))} [${e.level.badge}/${e.category.label}] ${e.code}$ref: ${e.message}")
        }
        return sb.toString().trimEnd()
    }

    private fun loadLastCrashFromDir(dir: File) {
        val file = File(dir, FILE_LAST_CRASH)
        if (!file.isFile) return
        val parsed = runCatching { json.decodeFromString(CrashSnapshot.serializer(), file.readText()) }.getOrNull()
        if (parsed != null) {
            _lastCrash.value = parsed
            val alreadyInRing = synchronized(ringLock) {
                ring.any { it.code == "PREVIOUS_CRASH" && it.timestampMs == parsed.timestampMs }
            }
            if (!alreadyInRing) {
                record(
                    level = RuntimeLogLevel.ERROR,
                    category = RuntimeLogCategory.CRASH,
                    code = "PREVIOUS_CRASH",
                    message = "检测到上次崩溃：${parsed.summary}",
                    timestampMs = parsed.timestampMs
                )
            }
        }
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
        val errs = listOf(FILE_ERROR_LOG, FILE_RECENT_EVENTS, "$FILE_RECENT_EVENTS.tmp")
            .mapNotNull { name -> deleteDiagnosticFileLocked(diskLock, File(dir, name)) }
        return errs.joinToString("; ").ifBlank { null }
    }

    private fun appendRecentEvent(dir: File, entry: RuntimeLogEntry, epoch: Long) {
        synchronized(diskLock) {
            if (clearEpoch.get() != epoch) return
            runCatching {
                val file = File(dir, FILE_RECENT_EVENTS)
                val existing = if (file.isFile) {
                    runCatching { file.readLines() }.getOrDefault(emptyList())
                        .map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                } else mutableListOf()
                existing += json.encodeToString(RuntimeLogEntry.serializer(), entry)
                val trimmed = existing.takeLast(MAX_PERSISTED_RECENT_EVENTS).toMutableList()
                var payload = trimmed.joinToString("\n", postfix = "\n")
                while (trimmed.size > 1 && payload.toByteArray(Charsets.UTF_8).size > MAX_RECENT_EVENTS_BYTES) {
                    trimmed.removeAt(0)
                    payload = trimmed.joinToString("\n", postfix = "\n")
                }
                if (payload.toByteArray(Charsets.UTF_8).size > MAX_RECENT_EVENTS_BYTES) return
                val tmp = File(dir, "$FILE_RECENT_EVENTS.tmp")
                tmp.writeText(payload)
                if (!tmp.renameTo(file)) { file.writeText(payload); runCatching { tmp.delete() } }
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
                File(dir, FILE_LAST_CRASH).writeText(json.encodeToString(CrashSnapshot.serializer(), snapshot))
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun appendErrorLine(dir: File, entry: RuntimeLogEntry, epoch: Long) {
        synchronized(diskLock) {
            if (clearEpoch.get() != epoch) return
            runCatching {
                val file = File(dir, FILE_ERROR_LOG)
                if (file.exists() && file.length() > MAX_ERROR_LOG_BYTES) {
                    val tail = file.readLines().takeLast(120).joinToString("\n", postfix = "\n")
                    file.writeText(tail)
                }
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(entry.timestampMs))
                val ref = if (entry.refId.isNotBlank()) " [${entry.refId}]" else ""
                file.appendText("$fmt [${entry.category.name}] ${entry.code}$ref ${entry.message}\n")
            }
        }
    }
}

private fun deleteDiagnosticFileLocked(diskLock: Any, target: File): String? = synchronized(diskLock) {
    if (!target.exists()) return@synchronized null
    val deleted = runCatching { target.delete() }.getOrElse { return@synchronized (it.message ?: "删除异常") }
    if (deleted && !target.exists()) null else "无法删除磁盘文件 ${target.name}"
}
