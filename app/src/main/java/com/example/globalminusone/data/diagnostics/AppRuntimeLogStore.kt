package com.example.globalminusone.data.diagnostics

import android.content.Context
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

/**
 * In-process runtime event ring buffer + sanitized persistent crash/error diagnostics.
 * Works completely offline with zero AI API configuration required.
 */
internal object AppRuntimeLogStore {
    const val MAX_RING_ENTRIES = 300
    private const val MAX_ERROR_LOG_BYTES = 128 * 1024L
    private const val DIAGNOSTICS_DIR = "diagnostics"
    private const val FILE_LAST_CRASH = "last_crash.json"
    private const val FILE_ERROR_LOG = "errors.log"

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
        val dir = File(context.applicationContext.filesDir, DIAGNOSTICS_DIR).apply { mkdirs() }
        diagnosticsDir = dir
        if (!diskInitDone.compareAndSet(false, true)) return
        loadLastCrashFromDir(dir)
        installUncaughtCrashHook(dir)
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
        val epoch = synchronized(ringLock) {
            if (ring.size >= MAX_RING_ENTRIES) ring.removeFirst()
            ring.addLast(entry)
            _entries.value = ring.toList()
            clearEpoch.get()
        }
        if (level == RuntimeLogLevel.ERROR) {
            diagnosticsDir?.let { dir ->
                ioScope.launch {
                    appendErrorLine(dir, entry, epoch)
                }
            }
        }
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
            ioScope.launch { deleteDiagnosticFileLocked(diskLock, File(dir, FILE_ERROR_LOG)) }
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
            val err = deleteDiagnosticFileLocked(diskLock, File(dir, FILE_ERROR_LOG))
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
            record(
                level = RuntimeLogLevel.ERROR,
                category = RuntimeLogCategory.CRASH,
                code = "PREVIOUS_CRASH",
                message = "检测到上次崩溃：${parsed.summary}",
                timestampMs = parsed.timestampMs
            )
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
