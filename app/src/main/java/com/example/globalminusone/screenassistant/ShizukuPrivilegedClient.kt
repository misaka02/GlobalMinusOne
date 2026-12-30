package com.example.globalminusone.screenassistant

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.privilege.ShizukuPermissions
import com.example.globalminusone.system.privilege.ShizukuUserServiceClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Shizuku UserService IPC client for privileged screen capture, UiAutomation hierarchy dump,
 * and ARM64 native OCR daemon file-sync / RPC operations.
 */
internal object ShizukuPrivilegedClient {
    const val USER_SERVICE_VERSION = 12
    private const val SHIZUKU_WORK_DIR = "/data/local/tmp/gmo-ocr-v1"

    internal val shizukuGate = Mutex()
    internal val shizukuOcrGate = Mutex()
    private val leaseLock = Any()
    private var activeTransactions: Int = 0
    private val pipePool = Executors.newCachedThreadPool { r ->
        Thread(r, "gmo-shizuku-pipe").apply { isDaemon = true }
    }
    private val shizukuClient = ShizukuUserServiceClient(
        serviceClassName = ShizukuPrivilegedService::class.java.name,
        tag = "screen-assistant",
        processSuffix = "privileged",
        version = USER_SERVICE_VERSION,
        connectTimeoutMs = 4_500L,
        failureCooldownMs = 3_500L
    )

    fun shizukuAvailable(): Boolean = ShizukuPermissions.isServiceAvailable()

    fun shizukuAuthorized(): Boolean = ShizukuPermissions.isAuthorized()

    fun clearShizukuCooldown() {
        shizukuClient.clearCooldown()
    }

    suspend fun requestShizukuAuthorization(): Boolean = ShizukuPermissions.requestAuthorization(25_000L)

    fun shizukuWorkModelsDir(): String = "$SHIZUKU_WORK_DIR/models"

    fun shizukuWorkReqPath(): String = "$SHIZUKU_WORK_DIR/req.raw"

    fun isShizukuSharedBusy(): Boolean =
        shizukuGate.isLocked ||
            shizukuOcrGate.isLocked ||
            synchronized(leaseLock) { activeTransactions > 0 } ||
            shizukuClient.hasInFlightConnect()

    private suspend inline fun <T> withSharedTransactionLease(block: () -> T): T {
        synchronized(leaseLock) { activeTransactions++ }
        return try {
            block()
        } finally {
            synchronized(leaseLock) {
                activeTransactions = (activeTransactions - 1).coerceAtLeast(0)
            }
        }
    }

    suspend fun shizukuOcrHasFile(context: Context, subDir: String, name: String, sha256: String): Boolean =
        shizukuOcrGate.withLock {
            withSharedTransactionLease {
                val remote = connectShizuku(context.applicationContext) ?: return@withSharedTransactionLease false
                withContext(Dispatchers.IO) {
                    runCatchingCancellable {
                        val d = Parcel.obtain()
                        val r = Parcel.obtain()
                        try {
                            d.writeInterfaceToken(ShizukuPrivilegedService.DESCRIPTOR)
                            d.writeInt(ShizukuPrivilegedService.OP_OCR_HAS_FILE)
                            d.writeString(subDir)
                            d.writeString(name)
                            d.writeString(sha256)
                            remote.transact(IBinder.FIRST_CALL_TRANSACTION, d, r, 0) && run {
                                r.readException()
                                r.dataAvail() >= 4 && r.readInt() == 1
                            }
                        } finally {
                            d.recycle()
                            r.recycle()
                        }
                    }.getOrDefault(false)
                }
            }
        }

    suspend fun shizukuOcrSyncFile(
        context: Context,
        subDir: String,
        name: String,
        sha256: String,
        executable: Boolean,
        localFile: File
    ): Boolean {
        if (sha256.length != 64 || !localFile.isFile) return false
        return shizukuOcrGate.withLock {
            withSharedTransactionLease {
                val remote = connectShizuku(context.applicationContext) ?: return@withSharedTransactionLease false
                withContext(Dispatchers.IO) {
                    val pfd = openReadOnlyPfd(localFile) ?: return@withContext false
                    runCatchingCancellable {
                        val d = Parcel.obtain()
                        val r = Parcel.obtain()
                        try {
                            d.writeInterfaceToken(ShizukuPrivilegedService.DESCRIPTOR)
                            d.writeInt(ShizukuPrivilegedService.OP_OCR_SYNC_FILE)
                            d.writeString(subDir)
                            d.writeString(name)
                            d.writeString(sha256)
                            d.writeInt(if (executable) 1 else 0)
                            pfd.writeToParcel(d, 0)
                            check(remote.transact(IBinder.FIRST_CALL_TRANSACTION, d, r, 0))
                            r.readException()
                            true
                        } finally {
                            d.recycle()
                            r.recycle()
                            closePfdQuietly(pfd)
                        }
                    }.getOrDefault(false)
                }
            }
        }
    }

    suspend fun shizukuOcrRpc(context: Context, reqFile: File?, jsonLine: String): Pair<String?, String> =
        shizukuOcrGate.withLock {
            withSharedTransactionLease {
                val remote = connectShizuku(context.applicationContext)
                    ?: return@withSharedTransactionLease null to "Shizuku OCR 服务连接失败"
                withContext(Dispatchers.IO) {
                    executeOcrRpcTransaction(remote, reqFile, jsonLine)
                }
            }
        }

    private fun executeOcrRpcTransaction(remote: IBinder, reqFile: File?, jsonLine: String): Pair<String?, String> {
        val pfd = reqFile?.let(::openReadOnlyPfd)
        if (reqFile != null && pfd == null) return null to "无法打开 OCR 图像帧文件"
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        return runCatchingCancellable {
            d.writeInterfaceToken(ShizukuPrivilegedService.DESCRIPTOR)
            d.writeInt(ShizukuPrivilegedService.OP_OCR_RPC)
            d.writeInt(if (pfd != null) 1 else 0)
            pfd?.writeToParcel(d, 0)
            d.writeString(jsonLine)
            check(remote.transact(IBinder.FIRST_CALL_TRANSACTION, d, r, 0)) { "Shizuku OCR Binder 事务返回失败" }
            r.readException()
            check(r.dataAvail() >= 4) { "Shizuku OCR 回复 Parcel 截断" }
            r.readString() to ""
        }.getOrElse { ex ->
            if (!remote.isBinderAlive || ex is RemoteException) shizukuClient.closeIfBinderMatches(remote)
            val detail = ex.message ?: ex.javaClass.simpleName
            AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "SHIZUKU_OCR_RPC_FAIL", detail)
            null to "Shizuku OCR RPC 失败($detail)"
        }.also {
            d.recycle()
            r.recycle()
            closePfdQuietly(pfd)
        }
    }

    internal data class ShutdownOutcome(val sentOcrShutdown: Boolean, val unboundService: Boolean)

    fun shutdownShizuku(unbindSharedService: Boolean = false) {
        performShutdown(
            unbindSharedService = unbindSharedService,
            peekBinder = shizukuClient::peekLiveBinder,
            hasInFlightConnect = shizukuClient::hasInFlightConnect,
            sendOcrShutdown = ::sendOcrShutdownOneway,
            closeMatchingBinder = { shizukuClient.closeIfBinderMatches(it) },
            closeSharedClient = shizukuClient::close
        )
    }

    internal fun performShutdown(
        unbindSharedService: Boolean,
        peekBinder: () -> IBinder?,
        hasInFlightConnect: () -> Boolean,
        sendOcrShutdown: (IBinder) -> Boolean,
        closeMatchingBinder: (IBinder) -> Unit,
        closeSharedClient: () -> Unit
    ): ShutdownOutcome {
        val ocrLocked = shizukuOcrGate.tryLock()
        if (!ocrLocked) return ShutdownOutcome(sentOcrShutdown = false, unboundService = false)
        var pipeLocked = false
        var sentOcrShutdown = false
        var unboundService = false
        try {
            val remote = peekBinder()
            if (remote != null && remote.isBinderAlive) {
                val ok = sendOcrShutdown(remote)
                sentOcrShutdown = ok
                if (!ok || !remote.isBinderAlive) closeMatchingBinder(remote)
            }
            if (unbindSharedService) {
                pipeLocked = shizukuGate.tryLock()
                if (pipeLocked) {
                    val canUnbind = synchronized(leaseLock) { activeTransactions == 0 } && !hasInFlightConnect()
                    if (canUnbind) {
                        closeSharedClient()
                        unboundService = true
                    }
                }
            }
            return ShutdownOutcome(sentOcrShutdown = sentOcrShutdown, unboundService = unboundService)
        } finally {
            if (pipeLocked) shizukuGate.unlock()
            shizukuOcrGate.unlock()
        }
    }

    private fun sendOcrShutdownOneway(remote: IBinder): Boolean {
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        return runCatchingCancellable {
            d.writeInterfaceToken(ShizukuPrivilegedService.DESCRIPTOR)
            d.writeInt(ShizukuPrivilegedService.OP_OCR_SHUTDOWN)
            remote.transact(IBinder.FIRST_CALL_TRANSACTION, d, r, IBinder.FLAG_ONEWAY)
        }.getOrDefault(false).also {
            d.recycle()
            r.recycle()
        }
    }

    suspend fun transactPipe(context: Context, op: Int, maxBytes: Int): ByteArray? =
        shizukuGate.withLock {
            withSharedTransactionLease {
                val remote = connectShizuku(context.applicationContext) ?: return@withSharedTransactionLease null
                withContext(Dispatchers.IO) {
                    executePipeTransaction(remote, op, maxBytes)
                }
            }
        }

    private suspend fun executePipeTransaction(remote: IBinder, op: Int, maxBytes: Int): ByteArray? {
        val pipe = runCatchingCancellable { ParcelFileDescriptor.createPipe() }.getOrNull() ?: return null
        val readPfd = pipe[0]
        val writePfd = pipe[1]
        val fut = CompletableFuture.supplyAsync({
            readPfd.use { pfd -> readBoundedStream(ParcelFileDescriptor.AutoCloseInputStream(pfd), maxBytes) }
        }, pipePool)
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        return try {
            val statusInt = sendPipeRequest(remote, op, writePfd, d, r)
            if (!isPipeStatusSuccessful(op, statusInt)) {
                fut.cancel(true)
                closePfdQuietly(readPfd)
                null
            } else {
                awaitPipeFuture(fut, readPfd)
            }
        } catch (cancelled: CancellationException) {
            fut.cancel(true)
            closePfdQuietly(readPfd)
            throw cancelled
        } finally {
            d.recycle()
            r.recycle()
            closePfdQuietly(writePfd)
        }
    }

    private fun sendPipeRequest(
        remote: IBinder,
        op: Int,
        writePfd: ParcelFileDescriptor,
        d: Parcel,
        r: Parcel
    ): Int? = runCatchingCancellable {
        d.writeInterfaceToken(ShizukuPrivilegedService.DESCRIPTOR)
        d.writeInt(op)
        writePfd.writeToParcel(d, 0)
        closePfdQuietly(writePfd)
        check(remote.transact(IBinder.FIRST_CALL_TRANSACTION, d, r, 0))
        r.readException()
        check(r.dataAvail() >= 4) { "Shizuku 管道回复截断" }
        r.readInt()
    }.getOrElse { ex ->
        if (!remote.isBinderAlive || ex is RemoteException) shizukuClient.closeIfBinderMatches(remote)
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OCR,
            "SHIZUKU_PIPE_FAIL",
            "op=$op err=${ex.message ?: ex.javaClass.simpleName}"
        )
        null
    }

    internal fun isPipeStatusSuccessful(op: Int, statusInt: Int?): Boolean = when {
        statusInt == null -> false
        op == ShizukuPrivilegedService.OP_CAPTURE_SCREEN -> statusInt == 0
        op == ShizukuPrivilegedService.OP_DUMP_UI_TREE -> statusInt > 0
        else -> statusInt >= 0
    }

    private suspend fun connectShizuku(app: Context): IBinder? {
        if (!shizukuAuthorized()) return null
        return shizukuClient.connect(app)
    }

    private fun openReadOnlyPfd(file: File): ParcelFileDescriptor? =
        runCatchingCancellable { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()

    private fun closePfdQuietly(pfd: ParcelFileDescriptor?) {
        if (pfd != null) runCatchingCancellable { pfd.close() }
    }

    private fun readBoundedStream(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var total = 0
        input.use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) break
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private suspend fun awaitPipeFuture(
        fut: CompletableFuture<ByteArray?>,
        readPfd: ParcelFileDescriptor
    ): ByteArray? = withTimeoutOrNull(4_500L) {
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                fut.cancel(true)
                closePfdQuietly(readPfd)
            }
            fut.whenComplete { bytes, err ->
                if (!cont.isActive) return@whenComplete
                if (err != null) cont.resume(null) else cont.resume(bytes)
            }
        }
    } ?: run {
        fut.cancel(true)
        closePfdQuietly(readPfd)
        null
    }
}
