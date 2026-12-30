package com.example.globalminusone.screenassistant

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.BreenoSystemProtocol
import com.example.globalminusone.data.policy.BreenoTilePolicy
import com.example.globalminusone.system.privilege.RootCommandResult
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.ShizukuPermissions
import com.example.globalminusone.system.privilege.ShizukuUserServiceClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ShizukuBreenoWireReply(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
)

/**
 * Manages the optional Shizuku UserService connection used to invoke verified OEM Breeno
 * recognition entry points without Root. Shares ShizukuUserServiceClient lifecycle guarantees.
 */
internal object ShizukuBreenoSession {
    private val gate = Mutex()
    private val client = ShizukuUserServiceClient(
        serviceClassName = ShizukuBreenoService::class.java.name,
        tag = "breeno-touch",
        processSuffix = "breeno",
        version = 1,
        connectTimeoutMs = 10_000L
    )

    fun serviceAvailable(): Boolean = ShizukuPermissions.isServiceAvailable()

    fun authorized(): Boolean = ShizukuPermissions.isAuthorized()

    suspend fun requestAuthorization(): Boolean = ShizukuPermissions.requestAuthorization(30_000L)

    internal fun parseReplyFields(
        hasExitInt: Boolean,
        readExit: () -> Int,
        hasStdout: () -> Boolean,
        readStdout: () -> String?,
        hasStderr: () -> Boolean,
        readStderr: () -> String?
    ): ShizukuBreenoWireReply {
        check(hasExitInt) { "Shizuku 小布识屏回复缺少退出码" }
        val exit = readExit()
        check(hasStdout()) { "Shizuku 小布识屏回复缺少 stdout 字段" }
        val stdout = readStdout().orEmpty()
        check(hasStderr()) { "Shizuku 小布识屏回复缺少 stderr 字段" }
        val stderr = readStderr().orEmpty()
        return ShizukuBreenoWireReply(exit, stdout, stderr)
    }

    private fun readParcelReply(output: Parcel): ShizukuBreenoWireReply = parseReplyFields(
        hasExitInt = output.dataAvail() >= 4,
        readExit = { output.readInt() },
        hasStdout = { output.dataAvail() >= 4 },
        readStdout = { output.readString() },
        hasStderr = { output.dataAvail() >= 4 },
        readStderr = { output.readString() }
    )

    suspend fun runBreenoDirectCommand(
        context: Context,
        installedPackages: List<String>,
        tileComponent: String? = null,
        serviceComponent: String? = null
    ): RootCommandResult {
        val app = context.applicationContext

        val direct = serviceComponent == BreenoSystemProtocol.component &&
            BreenoSystemProtocol.servicePackage in installedPackages &&
            tileComponent == null
        val validTile = !direct &&
            serviceComponent == null &&
            tileComponent != null &&
            BreenoTilePolicy.validComponent(tileComponent) &&
            tileComponent.substringBefore('/') in installedPackages

        if (!direct && !validTile) {
            return RootCommandResult(
                RootStatus.Error,
                null,
                "",
                "",
                "未找到已核对的小布识屏磁贴或系统服务入口；未执行猜测命令"
            )
        }

        if (!authorized()) {
            val detail = if (serviceAvailable()) {
                "Shizuku 尚未授予当前应用权限"
            } else {
                "Shizuku 服务未运行或未连接"
            }
            return RootCommandResult(RootStatus.Denied, null, "", detail, detail)
        }

        return gate.withLock {
            if (!authorized()) {
                return@withLock RootCommandResult(RootStatus.Denied, null, "", "", "Shizuku 权限已失效")
            }
            val remote = client.connect(app)
                ?: return@withLock RootCommandResult(RootStatus.Error, -1, "", "", "Shizuku 小布识屏服务连接失败")

            val target = checkNotNull(if (direct) serviceComponent else tileComponent)
            val op = if (direct) ShizukuBreenoService.OP_DIRECT_SERVICE else ShizukuBreenoService.OP_QS_TILE
            runCatchingCancellable {
                transactBreeno(remote, direct, op, target)
            }.getOrElse { error ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OCR,
                    "SHIZUKU_BREENO_FAIL",
                    error.message ?: error.javaClass.simpleName
                )
                withContext(NonCancellable + Dispatchers.Main.immediate) { close() }
                RootCommandResult(
                    RootStatus.Error,
                    null,
                    "",
                    error.message.orEmpty(),
                    error.message?.take(240)?.ifBlank { null } ?: "Shizuku 调用异常"
                )
            }
        }
    }

    private suspend fun transactBreeno(
        remote: IBinder,
        direct: Boolean,
        op: Int,
        target: String
    ): RootCommandResult = withContext(Dispatchers.IO) {
        check(authorized() && remote.isBinderAlive) { "Shizuku 会话已结束" }
        val input = Parcel.obtain()
        val output = Parcel.obtain()
        try {
            input.writeInterfaceToken(ShizukuBreenoService.DESCRIPTOR)
            input.writeInt(op)
            input.writeString(target)
            check(remote.transact(IBinder.FIRST_CALL_TRANSACTION, input, output, 0)) {
                "Shizuku 小布识屏通信不可用"
            }
            output.readException()
            val wire = readParcelReply(output)
            val sent = if (direct) {
                BreenoSystemProtocol.accepted(wire.exitCode, wire.stdout, wire.stderr)
            } else {
                BreenoTilePolicy.requestWasSent(wire.exitCode, wire.stdout, wire.stderr)
            }
            RootCommandResult(
                status = if (sent) RootStatus.Granted else RootStatus.Error,
                exitCode = if (sent) 0 else wire.exitCode.takeUnless { it == 0 },
                stdout = wire.stdout,
                stderr = wire.stderr,
                reason = if (sent) {
                    "已通过 Shizuku 发送系统小布识屏请求，等待系统界面响应"
                } else {
                    wire.stderr.trim().ifBlank { wire.stdout.trim() }.take(300)
                        .ifBlank { "Shizuku 调用系统小布识屏失败（退出码 ${wire.exitCode}）" }
                }
            )
        } finally {
            input.recycle()
            output.recycle()
        }
    }

    fun close() = client.close()
}
