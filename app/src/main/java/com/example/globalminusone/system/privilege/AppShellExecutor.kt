package com.example.globalminusone.system.privilege

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.system.ShizukuShellService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal enum class ShellExecutionStatus {
    COMPLETED,
    NON_ZERO_EXIT,
    TIMED_OUT,
    OUTPUT_LIMIT_EXCEEDED,
    CANCELLED,
    ERROR
}

internal fun inferShellStatus(exitCode: Int?, timedOut: Boolean): ShellExecutionStatus = when {
    timedOut -> ShellExecutionStatus.TIMED_OUT
    exitCode == 0 -> ShellExecutionStatus.COMPLETED
    exitCode != null -> ShellExecutionStatus.NON_ZERO_EXIT
    else -> ShellExecutionStatus.ERROR
}

internal data class AppShellResult(
    val exitCode: Int?,
    val output: String,
    val timedOut: Boolean,
    val elapsedMs: Long = 0L,
    val modeUsed: ShellExecutionMode = ShellExecutionMode.NORMAL,
    val status: ShellExecutionStatus = inferShellStatus(exitCode, timedOut),
    val outputTruncated: Boolean = false
)

/**
 * Executes user-configured Shell command cards under the chosen privilege level:
 * - [ShellExecutionMode.NORMAL]: app UID `/system/bin/sh -c`
 * - [ShellExecutionMode.SHIZUKU]: bound ADB shell `ShizukuShellService` (requires explicit Shizuku grant)
 * - [ShellExecutionMode.ROOT]: serialized `UserRootSession` (requires explicit Root grant)
 */
internal object AppShellExecutor {
    internal const val LOCAL_OUTPUT_LIMIT_BYTES = 65_536
    internal const val LOCAL_DISPLAY_LIMIT_BYTES = 16_384
    private val shizukuGate = Mutex()

    private fun monotonicNowMs(): Long =
        runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
            .let { if (it > 0L) it else System.nanoTime() / 1_000_000L }

    suspend fun execute(
        context: Context,
        command: String,
        mode: ShellExecutionMode = ShellExecutionMode.NORMAL,
        timeoutSec: Int = 10
    ): AppShellResult {
        require(command.isNotBlank() && command.length <= 4096) { "命令需为1～4096字符" }
        val boundedSec = timeoutSec.coerceIn(2, 60)
        val startedAt = monotonicNowMs()
        return when (mode) {
            ShellExecutionMode.NORMAL -> executeLocal(command, boundedSec, startedAt)
            ShellExecutionMode.SHIZUKU -> executeViaShizuku(context.applicationContext, command, boundedSec, startedAt)
            ShellExecutionMode.ROOT -> executeViaRoot(command, boundedSec, startedAt)
        }
    }

    private suspend fun executeLocal(
        command: String,
        timeoutSec: Int,
        startedAt: Long
    ): AppShellResult = executeBoundedLocalProcess(
        commandArgs = listOf("/system/bin/sh", "-c", command),
        timeoutMs = timeoutSec * 1000L,
        startedAtMs = startedAt
    )

    internal suspend fun executeBoundedLocalProcess(
        commandArgs: List<String>,
        timeoutMs: Long,
        outputLimitBytes: Int = LOCAL_OUTPUT_LIMIT_BYTES,
        displayLimitBytes: Int = LOCAL_DISPLAY_LIMIT_BYTES,
        startedAtMs: Long = monotonicNowMs()
    ): AppShellResult = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(commandArgs).redirectErrorStream(true).start()
        val displayBuffer = ByteArrayOutputStream(minOf(displayLimitBytes, 8192))
        val totalBytes = AtomicLong(0L)
        val limitExceeded = AtomicBoolean(false)
        val reader = startBoundedReaderThread(
            process, displayBuffer, totalBytes, limitExceeded, outputLimitBytes, displayLimitBytes
        )
        var hitTimeout = false
        try {
            hitTimeout = awaitProcessWithTimeout(process, startedAtMs, timeoutMs, limitExceeded)
            reader.join(500)
            if (reader.isAlive) {
                runCatching { process.inputStream.close() }
                reader.join(200)
            }
            buildBoundedLocalResult(
                process = process,
                bytes = synchronized(displayBuffer) { displayBuffer.toByteArray() },
                totalRead = totalBytes.get(),
                hitOutputLimit = limitExceeded.get(),
                hitTimeout = hitTimeout,
                elapsedMs = (monotonicNowMs() - startedAtMs).coerceAtLeast(0L)
            )
        } finally {
            withContext(NonCancellable) {
                if (process.isAlive) process.destroyForcibly()
                runCatching { process.inputStream.close() }
                reader.join(200)
            }
        }
    }

    private fun startBoundedReaderThread(
        process: Process,
        displayBuffer: ByteArrayOutputStream,
        totalBytes: AtomicLong,
        limitExceeded: AtomicBoolean,
        outputLimitBytes: Int,
        displayLimitBytes: Int
    ): Thread = Thread({
        val chunk = ByteArray(4096)
        try {
            process.inputStream.use { input ->
                var read = input.read(chunk)
                while (read > 0 && !limitExceeded.get()) {
                    appendChunkWithLimit(chunk, read, displayBuffer, displayLimitBytes)
                    if (totalBytes.addAndGet(read.toLong()) > outputLimitBytes) {
                        limitExceeded.set(true)
                        process.destroyForcibly()
                    } else {
                        read = input.read(chunk)
                    }
                }
            }
        } catch (_: IOException) {
            // Stream closed on timeout or limit abort.
        }
    }, "gmo-shell-reader").apply {
        isDaemon = true
        start()
    }

    private fun appendChunkWithLimit(
        chunk: ByteArray,
        read: Int,
        displayBuffer: ByteArrayOutputStream,
        displayLimitBytes: Int
    ) {
        synchronized(displayBuffer) {
            val remaining = displayLimitBytes - displayBuffer.size()
            if (remaining > 0) displayBuffer.write(chunk, 0, minOf(read, remaining))
        }
    }

    private suspend fun awaitProcessWithTimeout(
        process: Process,
        startedAtMs: Long,
        timeoutMs: Long,
        limitExceeded: AtomicBoolean
    ): Boolean {
        while (!limitExceeded.get()) {
            currentCoroutineContext().ensureActive()
            if (process.waitFor(50L, TimeUnit.MILLISECONDS)) return false
            if (monotonicNowMs() - startedAtMs >= timeoutMs) {
                process.destroyForcibly()
                process.waitFor(500L, TimeUnit.MILLISECONDS)
                return true
            }
        }
        process.destroyForcibly()
        process.waitFor(500L, TimeUnit.MILLISECONDS)
        return false
    }

    private fun buildBoundedLocalResult(
        process: Process,
        bytes: ByteArray,
        totalRead: Long,
        hitOutputLimit: Boolean,
        hitTimeout: Boolean,
        elapsedMs: Long
    ): AppShellResult {
        val truncatedByDisplay = totalRead > bytes.size
        val suffix = when {
            hitOutputLimit -> "\n（输出超过 64 KB 上限已停止并截断）"
            truncatedByDisplay -> "\n（输出已截断）"
            else -> ""
        }
        val finishedNormally = !hitTimeout && !hitOutputLimit && !process.isAlive
        val code = if (finishedNormally) process.exitValue() else null
        val status = when {
            hitOutputLimit -> ShellExecutionStatus.OUTPUT_LIMIT_EXCEEDED
            hitTimeout -> ShellExecutionStatus.TIMED_OUT
            code == 0 -> ShellExecutionStatus.COMPLETED
            code != null -> ShellExecutionStatus.NON_ZERO_EXIT
            else -> ShellExecutionStatus.ERROR
        }
        return AppShellResult(
            exitCode = code,
            output = decodeUtf8Bounded(bytes, truncated = hitOutputLimit || truncatedByDisplay) + suffix,
            timedOut = hitTimeout || hitOutputLimit,
            elapsedMs = elapsedMs,
            modeUsed = ShellExecutionMode.NORMAL,
            status = status,
            outputTruncated = hitOutputLimit || truncatedByDisplay
        )
    }

    internal fun decodeUtf8Bounded(bytes: ByteArray, truncated: Boolean): String {
        if (bytes.isEmpty()) return ""
        if (!truncated) return bytes.toString(Charsets.UTF_8)
        var end = bytes.size
        var contCount = 0
        while (end > 0 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
            end--
            contCount++
            if (contCount >= 3) break
        }
        if (end > 0) {
            val lead = bytes[end - 1].toInt() and 0xFF
            val expectedTotal = when {
                lead and 0xE0 == 0xC0 -> 2
                lead and 0xF0 == 0xE0 -> 3
                lead and 0xF8 == 0xF0 -> 4
                else -> 1
            }
            if (expectedTotal > 1 && contCount + 1 < expectedTotal) end-- else end += contCount
        }
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    private suspend fun executeViaRoot(
        command: String,
        timeoutSec: Int,
        startedAt: Long
    ): AppShellResult {
        val result = UserRootSession.runShellCardCommand(command, timeoutSec * 1000L)
        val combinedOutput = buildString {
            if (result.stdout.isNotBlank()) append(result.stdout.trimEnd())
            if (result.stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(result.stderr.trimEnd())
            }
            if (isEmpty() && result.reason.isNotBlank()) {
                append(result.reason)
            }
        }
        return AppShellResult(
            exitCode = result.exitCode,
            output = combinedOutput,
            timedOut = result.status == RootStatus.TimedOut,
            elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
            modeUsed = ShellExecutionMode.ROOT
        )
    }

    private suspend fun executeViaShizuku(
        appContext: Context,
        command: String,
        timeoutSec: Int,
        startedAt: Long
    ): AppShellResult = shizukuGate.withLock {
        if (!ShizukuPermissions.isServiceAvailable()) {
            return@withLock AppShellResult(
                exitCode = null,
                output = "Shizuku 服务未运行：请先启动 Shizuku 并授权本应用后重试。",
                timedOut = false,
                elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
                modeUsed = ShellExecutionMode.SHIZUKU
            )
        }
        val granted = ShizukuPermissions.requestAuthorization(25_000L)
        if (!granted) {
            return@withLock AppShellResult(
                exitCode = null,
                output = "尚未授予 Shizuku 权限：请在弹窗中允许后重试。",
                timedOut = false,
                elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
                modeUsed = ShellExecutionMode.SHIZUKU
            )
        }

        val client = ShizukuUserServiceClient(
            serviceClassName = ShizukuShellService::class.java.name,
            tag = "shell-card",
            processSuffix = "shellcard",
            version = 2,
            connectTimeoutMs = 10_000L
        )
        client.withOneShotBinder(appContext) { remote ->
            if (remote == null || !remote.isBinderAlive) {
                return@withOneShotBinder AppShellResult(
                    exitCode = null,
                    output = "连接 Shizuku Shell 子服务失败，请确认 Shizuku 正在运行。",
                    timedOut = false,
                    elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
                    modeUsed = ShellExecutionMode.SHIZUKU
                )
            }
            withContext(Dispatchers.IO) { transactShizukuShell(remote, command, timeoutSec, startedAt) }
        }
    }
}

private fun transactShizukuShell(
    remote: IBinder,
    command: String,
    timeoutSec: Int,
    startedAt: Long
): AppShellResult {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
        data.writeInterfaceToken("com.example.globalminusone.ShellCard.v1")
        data.writeString(command)
        data.writeInt(timeoutSec)
        val ok = remote.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
        check(ok) { "Shizuku shell card transact failed" }
        reply.readException()
        val timedOut = reply.readInt() == 1
        val exit = reply.readInt()
        val text = reply.readString().orEmpty()
        val truncated = if (reply.dataAvail() > 0) reply.readInt() == 1 else text.endsWith("\n（输出已截断）")
        val effectiveTimedOut = timedOut && !truncated
        val resolvedExit = if (effectiveTimedOut || truncated) null else exit
        AppShellResult(
            exitCode = resolvedExit,
            output = text,
            timedOut = effectiveTimedOut,
            elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
            modeUsed = ShellExecutionMode.SHIZUKU,
            status = if (truncated) {
                ShellExecutionStatus.OUTPUT_LIMIT_EXCEEDED
            } else {
                inferShellStatus(resolvedExit, effectiveTimedOut)
            }
        )
    } finally {
        data.recycle()
        reply.recycle()
    }
}
