package com.example.globalminusone.system.privilege

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.ShizukuRadioService
import com.example.globalminusone.system.SystemDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Permission is checked, never requested as a side effect of a radio command. */
internal class ShizukuRadioSession(private val app: Context) {
    private val gate = Mutex()
    private val client = ShizukuUserServiceClient(
        serviceClassName = ShizukuRadioService::class.java.name,
        tag = "radio-control",
        processSuffix = "radios",
        version = 1,
        connectTimeoutMs = 10_000L
    )

    fun authorized(): Boolean = ShizukuPermissions.isAuthorized()

    suspend fun requestAuthorization(): Boolean = ShizukuPermissions.requestAuthorization(30_000L)

    suspend fun run(action: PrivilegeAction): Pair<Int, String> = gate.withLock {
        check(authorized()) { "请先明确授权 Shizuku；未请求 Root" }
        val remote = client.connect(app) ?: return@withLock (-1 to "Shizuku 控制服务连接失败")
        runCatchingCancellable {
            withContext(Dispatchers.IO) {
                check(authorized() && remote.isBinderAlive) { "Shizuku 会话已结束" }
                val input = Parcel.obtain()
                val output = Parcel.obtain()
                try {
                    input.writeInterfaceToken("com.example.globalminusone.Radio.v1")
                    input.writeInt(action.ordinal)
                    check(remote.transact(IBinder.FIRST_CALL_TRANSACTION, input, output, 0)) { "Shizuku radio protocol unavailable" }
                    output.readException()
                    parseShizukuRadioReply(output.asReplyReader())
                } finally {
                    input.recycle()
                    output.recycle()
                }
            }
        }.getOrElse { failure ->
            client.closeIfBinderMatches(remote)
            SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_RADIO_TRANSACT_FAIL", "Shizuku 无线命令($action)通信失败", failure)
            -1 to (failure.message ?: "Shizuku 控制服务已断开")
        }
    }

    fun close() = client.close()
}

internal fun parseShizukuRadioReply(reader: ShizukuReplyParcelReader): Pair<Int, String> {
    check(reader.dataAvail() >= 4) { "Shizuku 无线服务响应为空或已截断（缺少退出码）" }
    val exitCode = reader.readInt()
    check(reader.dataAvail() >= 4) { "Shizuku 无线服务响应已截断（缺少输出内容）" }
    val text = reader.readString() ?: error("Shizuku 无线服务响应缺少输出文本")
    return exitCode to text
}
