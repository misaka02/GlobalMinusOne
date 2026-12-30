package com.example.globalminusone.screenassistant

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Coordinates the ARM64 `gmo-ocr-native` daemon over Root (`su -c` persistent daemon + `runBoundedCommand`
 * one-shot fallback) or Shizuku `ShizukuPrivilegedService`.
 */
internal object NativeOcrRunner {
    const val MAX_FRAME_SIDE_PX = 1440
    const val MAX_FRAME_PIXELS = 1_650_000L
    internal const val ROOT_RPC_TIMEOUT_MS = 12_000L
    internal const val ROOT_OUTER_TIMEOUT_MS = 18_000L
    internal const val SHIZUKU_ASSET_SYNC_TIMEOUT_MS = 45_000L
    internal const val SHIZUKU_FALLBACK_ASSET_SYNC_TIMEOUT_MS = 25_000L
    internal const val SHIZUKU_RPC_TIMEOUT_MS = 18_000L
    private const val ROOT_STAGE_DIR = NativeOcrStageCommand.ROOT_STAGE_DIR
    private val SHA256_RE = Regex("^[a-f0-9]{64}$")
    private val SAFE_PATH_RE = Regex("^[A-Za-z0-9_./:-]{1,256}$")

    internal val gate = Mutex()
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ioPool = ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "gmo-native-ocr-io").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val daemonLock = Any()
    private var activeDaemon: RootDaemonHandle? = null
    private var daemonGeneration: Long = 0L
    private var shutdownEpoch: Long = 0L
    private var stagedEpoch: Long = -1L
    private var stagedStamp: String = ""
    private var stagedShutdownEpoch: Long = -1L
    private val idleLock = Any()

    internal fun recordDiagnosticIfIdle(message: String): Boolean {
        if (!gate.tryLock()) return false
        return try {
            lastDiagnostic = message
            true
        } finally {
            gate.unlock()
        }
    }

    internal fun setTestStageState(epoch: Long, stamp: String, stageShutdownEpoch: Long = shutdownEpoch) {
        synchronized(daemonLock) {
            stagedEpoch = epoch
            stagedStamp = stamp
            stagedShutdownEpoch = stageShutdownEpoch
        }
    }

    internal fun currentTestStageStamp(): String = synchronized(daemonLock) { stagedStamp }

    @Volatile
    private var idleShutdownRunnable: Runnable? = null
    internal val idleEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    var lastDiagnostic: String = ""
        private set

    internal class RootDaemonHandle(
        val generation: Long,
        val epoch: Long,
        val shutdownEpoch: Long,
        val process: Process,
        val writer: BufferedWriter,
        val reader: BufferedReader,
        val diagSnapshot: () -> String
    ) {
        var revokeHandle: Closeable? = null
    }

    internal data class RootRpcOutcome(
        val reply: String? = null,
        val inferenceTimedOut: Boolean = false,
        val diagnostic: String = ""
    )

    internal data class FallbackRpcOutcome(
        val reply: String? = null,
        val usedShizuku: Boolean = false,
        val diagnostic: String = ""
    )

    data class NativeOcrRunResult(val blocks: List<ScreenTextBlock>, val engineUsed: String, val elapsedMs: Long)

    fun computeFrameDimensions(srcW: Int, srcH: Int): Pair<Int, Int> =
        OcrExtensionGeometry.computeScaledDimensions(srcW, srcH, MAX_FRAME_SIDE_PX, MAX_FRAME_PIXELS)

    fun encodeSkipBoxes(
        blocks: List<ScreenTextBlock>,
        srcWidth: Int,
        srcHeight: Int,
        frameWidth: Int,
        frameHeight: Int
    ): IntArray? {
        if (blocks.isEmpty() || minOf(srcWidth, srcHeight) <= 0 || minOf(frameWidth, frameHeight) < 2) return null
        val sx = frameWidth.toFloat() / srcWidth
        val sy = frameHeight.toFloat() / srcHeight
        val coords = ArrayList<Int>(minOf(blocks.size, 96) * 4)
        val maxL = (frameWidth - 2).coerceAtLeast(0)
        val maxT = (frameHeight - 2).coerceAtLeast(0)
        for (b in blocks) {
            if (coords.size >= 384) break
            val l = (b.leftPx * sx).toInt().coerceIn(0, maxL)
            val t = (b.topPx * sy).toInt().coerceIn(0, maxT)
            coords.add(l)
            coords.add(t)
            coords.add((b.rightPx * sx).toInt().coerceIn(minOf(l + 2, frameWidth), frameWidth))
            coords.add((b.bottomPx * sy).toInt().coerceIn(minOf(t + 2, frameHeight), frameHeight))
        }
        return if (coords.isEmpty()) null else coords.toIntArray()
    }

    fun isAvailable(context: Context, allowRootAutoConnect: Boolean): Boolean {
        if (OcrModelStore(context.applicationContext).resolveVerifiedNativeBinaries() == null) return false
        val rootStatus = UserRootSession.status.value
        val rootPossible = rootStatus == RootStatus.Granted || (allowRootAutoConnect && rootStatus == RootStatus.NotRequested)
        return rootPossible || ScreenCaptureHub.shizukuAuthorized()
    }

    fun prewarmAsync(context: Context, config: ScreenAssistantConfig, allowRootAutoConnect: Boolean) {
        if (gate.isLocked) return
        val app = context.applicationContext
        prewarmScope.launch {
            runCatchingCancellable {
                val store = OcrModelStore(app)
                val bins = store.resolveVerifiedNativeBinaries() ?: return@launch
                val packId = listOf(config.wasmOcrPackId, config.ppOcrLangPack)
                    .firstOrNull { it.isNotBlank() && store.isModelReady(it) }
                    ?: store.firstReadyModelId()
                    ?: return@launch
                val routes = store.resolveModelRoutes(packId) ?: return@launch
                if (!gate.tryLock()) return@launch
                var idleToken = idleEpoch.get()
                try {
                    idleToken = idleEpoch.incrementAndGet()
                    cancelIdleShutdown()
                    withTimeoutOrNull(8_000L) {
                        val priv = resolvePrivilege(allowRootAutoConnect) ?: return@withTimeoutOrNull
                        if (priv == PrivMode.ROOT) {
                            runRootRpc(
                                bins,
                                NativeOcrWireCodec.buildPrewarmJson(
                                    UUID.randomUUID().toString(),
                                    routes.detFile.absolutePath,
                                    routes.recFile.absolutePath,
                                    routes.dictFile?.absolutePath.orEmpty()
                                ),
                                6_000L
                            )
                        } else {
                            val synced = ensureShizukuAssets(app, bins, routes) ?: return@withTimeoutOrNull
                            ScreenCaptureHub.shizukuOcrRpc(
                                app,
                                null,
                                NativeOcrWireCodec.buildPrewarmJson(
                                    UUID.randomUUID().toString(),
                                    synced.first,
                                    synced.second,
                                    synced.third
                                )
                            )
                        }
                    }
                } finally {
                    scheduleIdleShutdown(idleToken)
                    gate.unlock()
                }
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OCR,
                    "NATIVE_OCR_PREWARM_FAIL",
                    err.message ?: err.javaClass.simpleName
                )
            }
        }
    }

    suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        packId: String,
        skipNativeBlocks: List<ScreenTextBlock> = emptyList(),
        allowRootAutoConnect: Boolean = false
    ): NativeOcrRunResult? {
        if (bitmap.isRecycled || !OcrModelStore.validModelId(packId)) {
            recordDiagnosticIfIdle("无效输入图像或模型 ID")
            return null
        }
        val app = context.applicationContext
        val (bins, routes) = withContext(Dispatchers.IO) {
            val store = OcrModelStore(app)
            store.resolveVerifiedNativeBinaries() to store.resolveModelRoutes(packId)
        }
        if (bins == null) {
            recordDiagnosticIfIdle("ARM64 原生加速包未安装或校验失败")
            return null
        }
        if (routes == null) {
            recordDiagnosticIfIdle("未检测到已就绪的模型 ($packId)")
            return null
        }

        return gate.withLock {
            lastDiagnostic = ""
            val idleToken = idleEpoch.incrementAndGet()
            cancelIdleShutdown()
            var activePriv = resolvePrivilege(allowRootAutoConnect) ?: run {
                lastDiagnostic = "Root/Shizuku 均未就绪(Root=${UserRootSession.status.value})"
                return@withLock null
            }
            val (frameW, frameH) = computeFrameDimensions(bitmap.width, bitmap.height)
            val skipBoxes = encodeSkipBoxes(skipNativeBlocks, bitmap.width, bitmap.height, frameW, frameH)
            val reqFile = File(app.cacheDir, "gmo_native_req_${UUID.randomUUID()}.raw")
            try {
                writeFrameToTempFile(bitmap, frameW, frameH, reqFile)
                currentCoroutineContext().ensureActive()
                val reqId = UUID.randomUUID().toString()
                var shizukuRoutes: Triple<String, String, String>? = null
                if (activePriv == PrivMode.SHIZUKU) {
                    shizukuRoutes = withTimeoutOrNull(SHIZUKU_ASSET_SYNC_TIMEOUT_MS) {
                        ensureShizukuAssets(app, bins, routes)
                    } ?: run {
                        lastDiagnostic = "Shizuku 同步 OCR 模型超时或失败"
                        return@withLock null
                    }
                }
                val rpcOutcome = executeRecognizeRpc(
                    app = app,
                    activePriv = activePriv,
                    bins = bins,
                    routes = routes,
                    shizukuRoutes = shizukuRoutes,
                    reqFile = reqFile,
                    reqId = reqId,
                    skipBoxes = skipBoxes
                )
                activePriv = rpcOutcome.usedPriv
                val replyLine = rpcOutcome.replyLine
                if (replyLine == null) {
                    lastDiagnostic = rpcOutcome.diagnostic.ifBlank { "原生 OCR 识别超时（18s）" }
                    AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "NATIVE_OCR_EMPTY", lastDiagnostic)
                    return@withLock null
                }

                val parsedRes = withContext(Dispatchers.Default) {
                    runCatchingCancellable {
                        NativeOcrWireCodec.parseResponseJson(replyLine, frameW, frameH, bitmap.width, bitmap.height)
                    }
                }
                val parsed = parsedRes.getOrElse { err ->
                    resetActiveDaemon(activePriv)
                    lastDiagnostic = err.message ?: "原生 OCR 响应解析失败"
                    AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "NATIVE_OCR_PARSE_FAIL", lastDiagnostic)
                    return@withLock null
                }
                if (parsed.id != reqId) {
                    resetActiveDaemon(activePriv)
                    lastDiagnostic = "原生 OCR 响应序号不匹配"
                    AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "NATIVE_OCR_SEQ_MISMATCH", lastDiagnostic)
                    return@withLock null
                }
                if (!parsed.ok) {
                    lastDiagnostic = "原生引擎错误: ${parsed.error}"
                    AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "NATIVE_OCR_ENGINE_ERR", lastDiagnostic)
                    return@withLock null
                }
                NativeOcrRunResult(
                    ScreenTextSelectionPolicy.inReadingOrder(parsed.blocks),
                    "原生加速 OCR (${parsed.engine}, ${parsed.elapsedMs}ms)",
                    parsed.elapsedMs
                )
            } finally {
                scheduleIdleShutdown(idleToken)
                withContext(NonCancellable + Dispatchers.IO) { reqFile.delete() }
            }
        }
    }

    private suspend fun writeFrameToTempFile(bitmap: Bitmap, frameW: Int, frameH: Int, reqFile: File) {
        withContext(Dispatchers.IO) {
            val target = if (frameW == bitmap.width && frameH == bitmap.height) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, frameW, frameH, true)
            }
            try {
                val px = IntArray(frameW * frameH).also {
                    target.getPixels(it, 0, frameW, 0, 0, frameW, frameH)
                }
                reqFile.outputStream().buffered(65536).use {
                    NativeOcrWireCodec.encodeGmorRgb24(px, frameW, frameH, it)
                }
                reqFile.setReadable(true, false)
            } finally {
                if (target !== bitmap && !target.isRecycled) target.recycle()
            }
        }
    }

    private data class RecognizeRpcOutcome(
        val replyLine: String?,
        val usedPriv: PrivMode,
        val diagnostic: String
    )

    private suspend fun executeRecognizeRpc(
        app: Context,
        activePriv: PrivMode,
        bins: OcrModelStore.VerifiedNativeBinaries,
        routes: OcrModelStore.ModelRoutes,
        shizukuRoutes: Triple<String, String, String>?,
        reqFile: File,
        reqId: String,
        skipBoxes: IntArray?
    ): RecognizeRpcOutcome {
        if (activePriv == PrivMode.ROOT) {
            val reqJson = NativeOcrWireCodec.buildRecognizeJson(
                reqId,
                reqFile.absolutePath,
                routes.detFile.absolutePath,
                routes.recFile.absolutePath,
                routes.dictFile?.absolutePath.orEmpty(),
                detMaxSide = 1024,
                skipBoxes = skipBoxes
            )
            val inferenceStarted = AtomicBoolean(false)
            val fallbackOutcome = executeRootWithShizukuFallback(
                shizukuAuthorized = ScreenCaptureHub::shizukuAuthorized,
                inferenceStarted = { inferenceStarted.get() },
                runRoot = { runRootRpc(bins, reqJson, ROOT_RPC_TIMEOUT_MS, inferenceStarted) },
                syncShizukuAssets = { ensureShizukuAssets(app, bins, routes) },
                runShizukuRpc = { sp ->
                    ScreenCaptureHub.shizukuOcrRpc(
                        app,
                        reqFile,
                        NativeOcrWireCodec.buildRecognizeJson(
                            reqId,
                            ScreenCaptureHub.shizukuWorkReqPath(),
                            sp.first,
                            sp.second,
                            sp.third,
                            detMaxSide = 1024,
                            skipBoxes = skipBoxes
                        )
                    )
                }
            )
            return RecognizeRpcOutcome(
                replyLine = fallbackOutcome.reply,
                usedPriv = if (fallbackOutcome.usedShizuku) PrivMode.SHIZUKU else PrivMode.ROOT,
                diagnostic = fallbackOutcome.diagnostic
            )
        }
        val sp = shizukuRoutes ?: return RecognizeRpcOutcome(null, PrivMode.SHIZUKU, "Shizuku OCR 模型路由缺失")
        val shizukuRes = withTimeoutOrNull(SHIZUKU_RPC_TIMEOUT_MS) {
            ScreenCaptureHub.shizukuOcrRpc(
                app,
                reqFile,
                NativeOcrWireCodec.buildRecognizeJson(
                    reqId,
                    ScreenCaptureHub.shizukuWorkReqPath(),
                    sp.first,
                    sp.second,
                    sp.third,
                    detMaxSide = 1024,
                    skipBoxes = skipBoxes
                )
            )
        } ?: return RecognizeRpcOutcome(null, PrivMode.SHIZUKU, "Shizuku OCR 识别超时（${SHIZUKU_RPC_TIMEOUT_MS / 1000}s）")
        val (sr, sd) = shizukuRes
        return RecognizeRpcOutcome(sr, PrivMode.SHIZUKU, if (sr == null) sd else "")
    }

    internal suspend fun executeRootWithShizukuFallback(
        rootOuterTimeoutMs: Long = ROOT_OUTER_TIMEOUT_MS,
        shizukuSyncTimeoutMs: Long = SHIZUKU_FALLBACK_ASSET_SYNC_TIMEOUT_MS,
        shizukuRpcTimeoutMs: Long = SHIZUKU_RPC_TIMEOUT_MS,
        shizukuAuthorized: () -> Boolean,
        inferenceStarted: () -> Boolean = { true },
        runRoot: suspend () -> RootRpcOutcome,
        syncShizukuAssets: suspend () -> Triple<String, String, String>?,
        runShizukuRpc: suspend (Triple<String, String, String>) -> Pair<String?, String>
    ): FallbackRpcOutcome {
        val rootOutcome = withTimeoutOrNull(rootOuterTimeoutMs) { runRoot() }
            ?: run {
                val duringInference = inferenceStarted()
                RootRpcOutcome(
                    reply = null,
                    inferenceTimedOut = duringInference,
                    diagnostic = if (duringInference) {
                        "Root 原生引擎识别超时(${rootOuterTimeoutMs / 1000}s)"
                    } else {
                        "Root 原生守护进程建连/部署超时(${rootOuterTimeoutMs / 1000}s)"
                    }
                )
            }
        if (rootOutcome.reply != null) {
            return FallbackRpcOutcome(reply = rootOutcome.reply, usedShizuku = false, diagnostic = rootOutcome.diagnostic)
        }
        val rootDiag = rootOutcome.diagnostic.ifBlank { "Root 原生守护进程无响应" }
        if (rootOutcome.inferenceTimedOut || !shizukuAuthorized()) {
            return FallbackRpcOutcome(reply = null, usedShizuku = false, diagnostic = rootDiag)
        }
        val sp = withTimeoutOrNull(shizukuSyncTimeoutMs) { syncShizukuAssets() }
            ?: return FallbackRpcOutcome(reply = null, usedShizuku = false, diagnostic = "$rootDiag；Shizuku 资源同步超时或失败")
        val shizukuRes = withTimeoutOrNull(shizukuRpcTimeoutMs) { runShizukuRpc(sp) }
            ?: return FallbackRpcOutcome(
                reply = null,
                usedShizuku = true,
                diagnostic = "$rootDiag；Shizuku OCR 识别超时（${shizukuRpcTimeoutMs / 1000}s）"
            )
        val (sr, sd) = shizukuRes
        val diag = if (sr == null) "$rootDiag；${sd.ifBlank { "Shizuku OCR 无响应" }}" else ""
        return FallbackRpcOutcome(reply = sr, usedShizuku = true, diagnostic = diag)
    }

    private fun resetActiveDaemon(mode: PrivMode) {
        if (mode == PrivMode.ROOT) destroyRootDaemon() else ScreenCaptureHub.shutdownShizuku()
    }

    fun shutdown() {
        cancelIdleShutdown()
        idleEpoch.incrementAndGet()
        val targetShutdownEpoch = synchronized(daemonLock) { ++shutdownEpoch }
        val onMain = runCatchingCancellable { Looper.getMainLooper()?.thread === Thread.currentThread() }.getOrDefault(false)
        if (!onMain && gate.tryLock()) {
            try {
                destroyRootDaemon(maxShutdownEpochExclusive = targetShutdownEpoch, clearStage = true)
                ScreenCaptureHub.shutdownShizuku()
            } finally {
                gate.unlock()
            }
            return
        }
        prewarmScope.launch(Dispatchers.IO) {
            gate.withLock {
                destroyRootDaemon(maxShutdownEpochExclusive = targetShutdownEpoch, clearStage = true)
                ScreenCaptureHub.shutdownShizuku()
            }
        }
    }

    suspend fun shutdownAndAwait() {
        cancelIdleShutdown()
        idleEpoch.incrementAndGet()
        val targetShutdownEpoch = synchronized(daemonLock) { ++shutdownEpoch }
        withContext(Dispatchers.IO) {
            gate.withLock {
                destroyRootDaemon(maxShutdownEpochExclusive = targetShutdownEpoch, clearStage = true)
                ScreenCaptureHub.shutdownShizuku()
            }
        }
    }

    private enum class PrivMode { ROOT, SHIZUKU }

    private suspend fun resolvePrivilege(allowRootAutoConnect: Boolean): PrivMode? {
        if (UserRootSession.authorizedEpoch() != null) return PrivMode.ROOT
        if (allowRootAutoConnect && ScreenCaptureHub.ensureRootAutoConnectedIfEnabled(true)) return PrivMode.ROOT
        if (ScreenCaptureHub.shizukuAuthorized()) return PrivMode.SHIZUKU
        return null
    }

    internal fun handshakeRootDaemon(
        reader: BufferedReader,
        writer: BufferedWriter,
        diagSnapshot: () -> String
    ): String? {
        writer.write("{\"id\":\"boot\",\"cmd\":\"ping\"}\n")
        writer.flush()
        val pong = reader.readLine() ?: return diagSnapshot().take(180).let {
            if (it.isNotBlank()) "守护进程退出(EOF): $it" else "守护进程无响应(EOF，可能缺依赖或被SELinux拒绝)"
        }
        if (!pong.contains("\"pong\"") && !pong.contains("\"ok\":true") && !pong.contains("\"ok\": true")) {
            return "握手返回异常: ${pong.take(120)}"
        }
        return null
    }

    private suspend fun ensureRootStaged(
        bins: OcrModelStore.VerifiedNativeBinaries,
        epoch: Long,
        forceRestage: Boolean
    ): Boolean {
        val stamp = "v2:${bins.execSha256}:${bins.ortSha256}"
        require(SHA256_RE.matches(bins.execSha256) && SHA256_RE.matches(bins.ortSha256))
        require(SAFE_PATH_RE.matches(bins.execFile.absolutePath) && SAFE_PATH_RE.matches(bins.ortLibFile.absolutePath))
        val alreadyStaged = synchronized(daemonLock) {
            !forceRestage && stagedEpoch == epoch && stagedStamp == stamp
        }
        if (alreadyStaged) return true
        val stageCmd = NativeOcrStageCommand.buildStageCommand(
            bins.execFile.absolutePath,
            bins.ortLibFile.absolutePath,
            bins.execSha256,
            bins.ortSha256,
            stamp
        )
        val res = UserRootSession.runBoundedCommand(stageCmd, 4096, 8_000L)
        if (!res.leaseCurrent || res.timedOut || res.exitCode != 0) {
            synchronized(daemonLock) {
                stagedEpoch = -1L
                stagedStamp = ""
                stagedShutdownEpoch = -1L
            }
            return false
        }
        synchronized(daemonLock) {
            stagedEpoch = epoch
            stagedStamp = stamp
            stagedShutdownEpoch = shutdownEpoch
        }
        return true
    }

    private data class BlockingIoOutcome<T>(val value: T?, val timedOut: Boolean, val error: Exception?)

    private suspend fun <T> awaitBlockingIoCancellable(
        timeoutMs: Long,
        onAbort: () -> Unit,
        block: () -> T
    ): BlockingIoOutcome<T> {
        currentCoroutineContext().ensureActive()
        val res = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Result<T>> { cont ->
                val cancelled = AtomicBoolean(false)
                cont.invokeOnCancellation {
                    cancelled.set(true)
                    onAbort()
                }
                dispatchBlockingIoTask(cont, cancelled, block)
            }
        }
        if (res == null) {
            onAbort()
            return BlockingIoOutcome(null, timedOut = true, error = null)
        }
        return res.fold(
            onSuccess = { BlockingIoOutcome(it, timedOut = false, error = null) },
            onFailure = { BlockingIoOutcome(null, timedOut = false, error = it as? Exception) }
        )
    }

    private fun <T> dispatchBlockingIoTask(
        cont: kotlinx.coroutines.CancellableContinuation<Result<T>>,
        cancelled: AtomicBoolean,
        block: () -> T
    ) {
        try {
            ioPool.execute {
                if (cancelled.get() || !cont.isActive) return@execute
                val result = runCatchingCancellable(block)
                if (cont.isActive && !cancelled.get()) cont.resume(result)
            }
        } catch (rejected: RejectedExecutionException) {
            if (cont.isActive && !cancelled.get()) cont.resume(Result.failure(rejected))
        }
    }

    private data class RootConnectResult(
        val handle: RootDaemonHandle? = null,
        val diagnostic: String = ""
    )

    private fun currentLiveRootDaemon(currentEpoch: Long): RootDaemonHandle? = synchronized(daemonLock) {
        activeDaemon?.takeIf { it.epoch == currentEpoch && isAlive(it.process) }
    }

    private suspend fun ensureRootDaemonConnected(
        bins: OcrModelStore.VerifiedNativeBinaries,
        currentEpoch: Long
    ): RootConnectResult {
        currentLiveRootDaemon(currentEpoch)?.let { return RootConnectResult(handle = it) }
        val errors = mutableListOf<String>()
        for (attemptIdx in 0..1) {
            currentCoroutineContext().ensureActive()
            val attempt = connectRootDaemonAttempt(bins, currentEpoch, useInteractive = attemptIdx == 0)
            if (attempt.handle != null) return attempt
            errors += attempt.diagnostic
        }
        val diag = "Root守护进程连接失败[${errors.joinToString(" | ")}]"
        AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "ROOT_OCR_CONNECT_FAIL", diag)
        return RootConnectResult(diagnostic = diag)
    }

    private suspend fun connectRootDaemonAttempt(
        bins: OcrModelStore.VerifiedNativeBinaries,
        currentEpoch: Long,
        useInteractive: Boolean
    ): RootConnectResult {
        destroyRootDaemon()
        val expectedShutdown = synchronized(daemonLock) { shutdownEpoch }
        if (!ensureRootStaged(bins, currentEpoch, forceRestage = !useInteractive)) {
            return RootConnectResult(diagnostic = "stage 失败")
        }
        val proc = openRootOcrProcess(useInteractive, currentEpoch)
            ?: return RootConnectResult(diagnostic = if (useInteractive) "su 启动返回空" else "su -c 启动返回空")
        val diagSnap = startRootStderrCapture(proc)
        val writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
        val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
        val handshake = performRootHandshake(proc, useInteractive, writer, reader, diagSnap)
        if (handshake == null && isAlive(proc)) {
            val installed = installRootDaemon(expectedShutdown, currentEpoch, proc, writer, reader, diagSnap)
            if (installed != null) return RootConnectResult(handle = installed)
            return RootConnectResult(diagnostic = "守护进程安装前已被关闭或会话撤销")
        }
        val snap = diagSnap().take(160)
        val label = if (useInteractive) "su" else "su -c"
        val err = "$label: ${handshake ?: "进程已退出"}${if (snap.isNotBlank()) " [$snap]" else ""}"
        terminateProcessNonBlocking(proc, writer, reader)
        return RootConnectResult(diagnostic = err)
    }

    private suspend fun openRootOcrProcess(useInteractive: Boolean, currentEpoch: Long): Process? =
        if (useInteractive) {
            UserRootSession.openInteractiveSuProcess(currentEpoch)
        } else {
            UserRootSession.openDirectSuProcess(NativeOcrStageCommand.buildDaemonExecCommand(), currentEpoch)
        }

    private fun startRootStderrCapture(proc: Process): () -> String {
        val stderrBuf = StringBuilder(256)
        Thread({
            runCatchingCancellable {
                BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).use { er ->
                    val buf = CharArray(256)
                    while (true) {
                        val n = er.read(buf)
                        if (n < 0) break
                        synchronized(stderrBuf) {
                            if (stderrBuf.length < 512) stderrBuf.append(buf, 0, minOf(n, 512 - stderrBuf.length))
                        }
                    }
                }
            }
        }, "gmo-root-ocr-err").apply {
            isDaemon = true
            start()
        }
        return { synchronized(stderrBuf) { stderrBuf.toString().replace('\n', ' ').trim() } }
    }

    private suspend fun performRootHandshake(
        proc: Process,
        useInteractive: Boolean,
        writer: BufferedWriter,
        reader: BufferedReader,
        diagSnap: () -> String
    ): String? {
        val outcome = awaitBlockingIoCancellable(
            timeoutMs = 4_000L,
            onAbort = { terminateProcessNonBlocking(proc, writer, reader) }
        ) {
            if (useInteractive) {
                prepareInteractiveShell(writer, reader, diagSnap)?.let { return@awaitBlockingIoCancellable it }
            }
            handshakeRootDaemon(reader, writer, diagSnap)
        }
        val snap = diagSnap().take(160)
        val suffix = if (snap.isNotBlank()) ": $snap" else ""
        return when {
            outcome.timedOut -> "握手超时(4s)$suffix"
            outcome.error != null -> "握手异常(${outcome.error.message ?: outcome.error.javaClass.simpleName})$suffix"
            else -> outcome.value
        }
    }

    private fun prepareInteractiveShell(
        writer: BufferedWriter,
        reader: BufferedReader,
        diagSnap: () -> String
    ): String? {
        writer.write(
            "cd $ROOT_STAGE_DIR\n" +
                "export LD_LIBRARY_PATH=$ROOT_STAGE_DIR\n" +
                "printf '__sh__\\n'\n" +
                "exec $ROOT_STAGE_DIR/gmo-ocr-native\n"
        )
        writer.flush()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.trim() == "__sh__") return null
        }
        val snap = diagSnap().take(180)
        return if (snap.isNotBlank()) "交互shell退出: $snap" else "交互shell无响应(EOF)"
    }

    private fun installRootDaemon(
        expectedShutdownEpoch: Long,
        currentEpoch: Long,
        proc: Process,
        writer: BufferedWriter,
        reader: BufferedReader,
        diagSnap: () -> String
    ): RootDaemonHandle? {
        val displaced: RootDaemonHandle?
        val installed: RootDaemonHandle?
        synchronized(daemonLock) {
            if (shutdownEpoch != expectedShutdownEpoch || UserRootSession.authorizedEpoch() != currentEpoch) {
                displaced = null
                installed = null
            } else {
                displaced = activeDaemon
                val gen = ++daemonGeneration
                val handle = RootDaemonHandle(gen, currentEpoch, expectedShutdownEpoch, proc, writer, reader, diagSnap)
                activeDaemon = handle
                installed = handle
            }
        }
        if (displaced != null) cleanupDaemonHandle(displaced)
        if (installed == null) {
            terminateProcessNonBlocking(proc, writer, reader)
            return null
        }
        val revoke = UserRootSession.registerRevocationListener {
            destroyRootDaemon(
                expectedGeneration = installed.generation,
                expectedEpoch = currentEpoch,
                clearStage = true
            )
        }
        val stillActive = synchronized(daemonLock) {
            if (activeDaemon === installed) {
                installed.revokeHandle = revoke
                true
            } else {
                false
            }
        }
        if (!stillActive) {
            runCatchingCancellable { revoke.close() }
            return null
        }
        return installed
    }

    internal fun installTestRootDaemon(
        epoch: Long,
        process: Process,
        writer: BufferedWriter,
        reader: BufferedReader,
        revokeHandle: Closeable? = null
    ): Long {
        val (gen, prev) = synchronized(daemonLock) {
            val old = activeDaemon
            val nextGen = ++daemonGeneration
            val handle = RootDaemonHandle(nextGen, epoch, shutdownEpoch, process, writer, reader) { "" }
            handle.revokeHandle = revokeHandle
            activeDaemon = handle
            nextGen to old
        }
        prev?.let { cleanupDaemonHandle(it) }
        return gen
    }

    internal fun activeRootDaemonGeneration(): Long? = synchronized(daemonLock) { activeDaemon?.generation }

    private suspend fun runRootRpc(
        bins: OcrModelStore.VerifiedNativeBinaries,
        jsonLine: String,
        timeoutMs: Long,
        inferenceStarted: AtomicBoolean = AtomicBoolean(false)
    ): RootRpcOutcome {
        var lastDaemonDiag = ""
        for (attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            val currentEpoch = UserRootSession.authorizedEpoch() ?: run {
                destroyRootDaemon()
                return RootRpcOutcome(diagnostic = "Root会话未授权(${UserRootSession.status.value})")
            }
            val hadLive = currentLiveRootDaemon(currentEpoch) != null
            val attemptRes = executeDaemonRpcOnce(bins, currentEpoch, jsonLine, timeoutMs, inferenceStarted)
            if (attemptRes.reply != null) return attemptRes
            if (attemptRes.diagnostic.isNotBlank()) lastDaemonDiag = attemptRes.diagnostic
            if (attemptRes.inferenceTimedOut) return attemptRes
            destroyRootDaemon()
            if (!hadLive) break
        }
        return runRootOneShotFallback(bins, jsonLine, timeoutMs, lastDaemonDiag, inferenceStarted)
    }

    private suspend fun executeDaemonRpcOnce(
        bins: OcrModelStore.VerifiedNativeBinaries,
        currentEpoch: Long,
        jsonLine: String,
        timeoutMs: Long,
        inferenceStarted: AtomicBoolean
    ): RootRpcOutcome {
        val conn = ensureRootDaemonConnected(bins, currentEpoch)
        val handle = conn.handle ?: return RootRpcOutcome(diagnostic = conn.diagnostic)
        inferenceStarted.set(true)
        val outcome = awaitBlockingIoCancellable(
            timeoutMs = timeoutMs,
            onAbort = { destroyRootDaemon(expectedGeneration = handle.generation) }
        ) {
            handle.writer.write(jsonLine)
            handle.writer.write("\n")
            handle.writer.flush()
            handle.reader.readLine()
        }
        return when {
            outcome.timedOut -> {
                val errTail = handle.diagSnapshot().take(120)
                val diag = "Root 原生引擎推理超时(${timeoutMs / 1000}s)${if (errTail.isNotBlank()) ": $errTail" else ""}"
                destroyRootDaemon(expectedGeneration = handle.generation)
                RootRpcOutcome(inferenceTimedOut = true, diagnostic = diag)
            }
            outcome.error != null -> {
                val diag = "Root RPC 异常(${outcome.error.message}): ${handle.diagSnapshot().take(160)}"
                destroyRootDaemon(expectedGeneration = handle.generation)
                RootRpcOutcome(diagnostic = diag)
            }
            else -> RootRpcOutcome(reply = outcome.value)
        }
    }

    private suspend fun runRootOneShotFallback(
        bins: OcrModelStore.VerifiedNativeBinaries,
        jsonLine: String,
        timeoutMs: Long,
        daemonDiag: String,
        inferenceStarted: AtomicBoolean
    ): RootRpcOutcome {
        val currentEpoch = UserRootSession.authorizedEpoch()
            ?: return RootRpcOutcome(diagnostic = daemonDiag.ifBlank { "Root会话未授权(${UserRootSession.status.value})" })
        if (!ensureRootStaged(bins, currentEpoch, forceRestage = false)) {
            return RootRpcOutcome(diagnostic = daemonDiag.ifBlank { "Root 临时部署失败" })
        }
        inferenceStarted.set(true)
        val quotedReq = "'" + jsonLine.replace("'", "'\"'\"'") + "'"
        val cmd = "cd $ROOT_STAGE_DIR && export LD_LIBRARY_PATH=$ROOT_STAGE_DIR && " +
            "{ printf '%s\\n' $quotedReq; printf '{\"id\":\"bye\",\"cmd\":\"quit\"}\\n'; } | " +
            "$ROOT_STAGE_DIR/gmo-ocr-native 2>&1"
        val res = UserRootSession.runBoundedCommand(cmd, 256 * 1024, timeoutMs, preserveSessionOnTimeout = true)
        val outText = res.bytes.toString(Charsets.UTF_8)
        val jsonLineOut = outText.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("{") && it.endsWith("}") }
        if (jsonLineOut != null) return RootRpcOutcome(reply = jsonLineOut)
        val oneShotDiag = res.diagnostic.ifBlank { outText.trim().take(200) }
        val mergedDiag = listOf(daemonDiag, oneShotDiag).filter { it.isNotBlank() }.distinct().joinToString(" | ")
        return RootRpcOutcome(inferenceTimedOut = res.timedOut, diagnostic = mergedDiag)
    }

    private suspend fun ensureShizukuAssets(
        app: Context,
        bins: OcrModelStore.VerifiedNativeBinaries,
        routes: OcrModelStore.ModelRoutes
    ): Triple<String, String, String>? {
        if (!syncIfNeeded(app, "", "gmo-ocr-native", bins.execSha256, true, bins.execFile)) return null
        if (!syncIfNeeded(app, "", "libonnxruntime.so", bins.ortSha256, false, bins.ortLibFile)) return null
        val detName = "det_${routes.pack.detAsset.sha256.take(12)}.onnx"
        val recName = "rec_${routes.pack.recAsset.sha256.take(12)}.onnx"
        if (!syncIfNeeded(app, "models", detName, routes.pack.detAsset.sha256, false, routes.detFile)) return null
        if (!syncIfNeeded(app, "models", recName, routes.pack.recAsset.sha256, false, routes.recFile)) return null
        val modelsBase = ScreenCaptureHub.shizukuWorkModelsDir()
        val dictRemote = if (routes.dictFile != null && routes.pack.dictAsset != null) {
            val dictName = "dict_${routes.pack.dictAsset.sha256.take(12)}.txt"
            if (!syncIfNeeded(app, "models", dictName, routes.pack.dictAsset.sha256, false, routes.dictFile)) return null
            "$modelsBase/$dictName"
        } else {
            ""
        }
        return Triple("$modelsBase/$detName", "$modelsBase/$recName", dictRemote)
    }

    private suspend fun syncIfNeeded(
        app: Context,
        subDir: String,
        name: String,
        sha256: String,
        exec: Boolean,
        file: File
    ): Boolean = ScreenCaptureHub.shizukuOcrHasFile(app, subDir, name, sha256) ||
        ScreenCaptureHub.shizukuOcrSyncFile(app, subDir, name, sha256, exec, file)

    internal fun terminateProcessNonBlocking(process: Process?, writer: Closeable?, reader: Closeable?) {
        runCatchingCancellable { process?.destroyForcibly() }
        runCatchingCancellable { writer?.close() }
        runCatchingCancellable { reader?.close() }
    }

    private fun clearStageLocked() {
        stagedEpoch = -1L
        stagedStamp = ""
        stagedShutdownEpoch = -1L
    }

    private fun matchesDaemonGuardsLocked(
        cur: RootDaemonHandle,
        expectedGeneration: Long?,
        expectedEpoch: Long?,
        maxShutdownEpochExclusive: Long?
    ): Boolean = (expectedGeneration == null || cur.generation == expectedGeneration) &&
        (expectedEpoch == null || cur.epoch == expectedEpoch) &&
        (maxShutdownEpochExclusive == null || cur.shutdownEpoch < maxShutdownEpochExclusive)

    internal fun destroyRootDaemon(
        expectedGeneration: Long? = null,
        expectedEpoch: Long? = null,
        maxShutdownEpochExclusive: Long? = null,
        clearStage: Boolean = false
    ): Boolean {
        val victim = synchronized(daemonLock) {
            val cur = activeDaemon
            if (cur == null) {
                val canClearIdleStage = clearStage &&
                    expectedGeneration == null &&
                    expectedEpoch == null &&
                    (maxShutdownEpochExclusive == null || stagedShutdownEpoch < maxShutdownEpochExclusive)
                if (canClearIdleStage) clearStageLocked()
                return@synchronized null
            }
            if (!matchesDaemonGuardsLocked(cur, expectedGeneration, expectedEpoch, maxShutdownEpochExclusive)) {
                return@synchronized null
            }
            if (clearStage) clearStageLocked()
            activeDaemon = null
            cur
        }
        if (victim == null) return false
        cleanupDaemonHandle(victim)
        return true
    }

    private fun cleanupDaemonHandle(handle: RootDaemonHandle) {
        val revoke = synchronized(daemonLock) {
            handle.revokeHandle.also { handle.revokeHandle = null }
        }
        terminateProcessNonBlocking(handle.process, handle.writer, handle.reader)
        runCatchingCancellable { revoke?.close() }
    }

    private fun isAlive(p: Process?): Boolean =
        p != null && try {
            p.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }

    private fun cancelIdleShutdown() {
        val prev = synchronized(idleLock) {
            idleShutdownRunnable.also { idleShutdownRunnable = null }
        }
        prev?.let { mainHandler.removeCallbacks(it) }
    }

    internal fun tryIdleShutdown(expectedEpoch: Long): Boolean {
        if (idleEpoch.get() != expectedEpoch) return false
        if (!gate.tryLock()) return false
        return try {
            if (idleEpoch.get() != expectedEpoch) {
                false
            } else {
                destroyRootDaemon()
                ScreenCaptureHub.shutdownShizuku()
                true
            }
        } finally {
            gate.unlock()
        }
    }

    private fun scheduleIdleShutdown(expectedEpoch: Long) {
        mainHandler.post {
            cancelIdleShutdown()
            if (idleEpoch.get() != expectedEpoch) return@post
            val t = Runnable {
                if (idleEpoch.get() == expectedEpoch) {
                    prewarmScope.launch(Dispatchers.IO) { tryIdleShutdown(expectedEpoch) }
                }
            }
            val old = synchronized(idleLock) {
                idleShutdownRunnable.also { idleShutdownRunnable = t }
            }
            old?.let { mainHandler.removeCallbacks(it) }
            mainHandler.postDelayed(t, 180_000L)
        }
    }
}
