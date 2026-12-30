package com.example.globalminusone.system.accessibility

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.system.privilege.AppShellExecutor
import com.example.globalminusone.system.privilege.ShizukuPermissions
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class KeepAliveCheckResult(val label: String) {
    SKIP_DISABLED("保活未开启或总开关关闭"),
    SKIP_NO_PERMISSION("缺少 WRITE_SECURE_SETTINGS 权限"),
    ALREADY_CONNECTED("无障碍服务运行正常"),
    RESTORED_MISSING("已自动补写并恢复无障碍开关"),
    PULSED_REBIND("已触发无障碍服务重连脉冲"),
    PULSE_COOLDOWN("重连冷却或已达上限，需系统页手动复核"),
    FAILED("写入系统设置失败")
}

internal interface AccessibilityKeepAliveEnv {
    val packageName: String
    val isKeepAliveEnabled: () -> Boolean
    val hasWriteSecureSettings: () -> Boolean
    val readEnabledServices: () -> Result<String?>
    val writeEnabledServices: (String) -> Boolean
    val lastAutoAttemptMs: () -> Long
    val consecutivePulseFailures: () -> Int
    val recordAttempt: (status: String, failureUpdate: FailureCounterUpdate, updateAttemptTimestamp: Boolean, nowMs: Long) -> Unit
    val resetPulseFailures: () -> Unit
    val delayPulse: suspend (Long) -> Unit
}

/**
 * Restores and self-heals [GlobalAccessibilityService] across reboots, app updates, and OEM zombie states
 * when explicitly enabled and authorized with `WRITE_SECURE_SETTINGS`.
 * Never directly references service classes to respect `system/` -> `service/` isolation.
 */
internal object AccessibilityKeepAliveManager {
    const val ACCESSIBILITY_SERVICE_CLASS = "com.example.globalminusone.service.GlobalAccessibilityService"
    private const val ACCESSIBILITY_SERVICE_SHORT = ".service.GlobalAccessibilityService"
    private const val MAX_PULSE_FAILURES = 2
    private const val MIN_PULSE_INTERVAL_MS = 20_000L
    private const val PULSE_REBIND_DELAY_MS = 180L

    private val healMutex = Mutex()

    fun buildFullComponentEntry(packageName: String): String = "$packageName/$ACCESSIBILITY_SERVICE_CLASS"

    fun buildShortComponentEntry(packageName: String): String = "$packageName/$ACCESSIBILITY_SERVICE_SHORT"

    /** Pure colon-list merger that preserves every existing third-party accessibility service in order. */
    fun mergeAccessibilityServiceEntry(existingRaw: String?, fullEntry: String, shortEntry: String): String {
        val entries = existingRaw.orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(fullEntry, ignoreCase = true) && !it.equals(shortEntry, ignoreCase = true) }
        return (entries + fullEntry).distinct().joinToString(":")
    }

    /** Pure colon-list remover that removes ONLY this app's service entries while keeping third-party entries intact. */
    fun removeAccessibilityServiceEntry(existingRaw: String?, fullEntry: String, shortEntry: String): String =
        existingRaw.orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(fullEntry, ignoreCase = true) && !it.equals(shortEntry, ignoreCase = true) }
            .joinToString(":")

    internal fun isEntryPresentInRaw(raw: String?, fullEntry: String, shortEntry: String): Boolean =
        raw.orEmpty().split(':').any { it.equals(fullEntry, ignoreCase = true) || it.equals(shortEntry, ignoreCase = true) }

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isEnabledInSettings(context: Context): Boolean {
        val raw = runCatchingCancellable {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull() ?: return false
        return isEntryPresentInRaw(raw, buildFullComponentEntry(context.packageName), buildShortComponentEntry(context.packageName))
    }

    fun adbGrantCommand(context: Context): String =
        "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"

    suspend fun ensureAccessibilityAliveIfOptedIn(
        context: Context,
        serviceEnabled: Boolean,
        isConnected: () -> Boolean,
        allowZombiePulse: Boolean,
        forceManualPulse: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): KeepAliveCheckResult {
        val app = context.applicationContext
        val env = object : AccessibilityKeepAliveEnv {
            override val packageName: String = app.packageName
            override val isKeepAliveEnabled: () -> Boolean = { AccessibilityKeepAliveStore.isEnabled(app) }
            override val hasWriteSecureSettings: () -> Boolean = { hasWriteSecureSettings(app) }
            override val readEnabledServices: () -> Result<String?> = {
                runCatchingCancellable {
                    Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                }
            }
            override val writeEnabledServices: (String) -> Boolean = { value ->
                runCatchingCancellable {
                    Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value) &&
                        Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                }.getOrDefault(false)
            }
            override val lastAutoAttemptMs: () -> Long = { AccessibilityKeepAliveStore.lastAutoAttemptMs(app) }
            override val consecutivePulseFailures: () -> Int = { AccessibilityKeepAliveStore.consecutivePulseFailures(app) }
            override val recordAttempt: (String, FailureCounterUpdate, Boolean, Long) -> Unit =
                { status, failureUpdate, updateAttemptTimestamp, attemptNowMs ->
                    AccessibilityKeepAliveStore.recordAttempt(app, status, failureUpdate, updateAttemptTimestamp, attemptNowMs)
                }
            override val resetPulseFailures: () -> Unit = { AccessibilityKeepAliveStore.resetPulseFailures(app) }
            override val delayPulse: suspend (Long) -> Unit = { ms -> delay(ms) }
        }
        return ensureAccessibilityAliveWithEnv(serviceEnabled, isConnected, allowZombiePulse, forceManualPulse, nowMs, env)
    }

    internal suspend fun ensureAccessibilityAliveWithEnv(
        serviceEnabled: Boolean,
        isConnected: () -> Boolean,
        allowZombiePulse: Boolean,
        forceManualPulse: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        env: AccessibilityKeepAliveEnv
    ): KeepAliveCheckResult = healMutex.withLock {
        runAliveCheckLocked(serviceEnabled, isConnected, allowZombiePulse, forceManualPulse, nowMs, env)
    }

    private suspend fun runAliveCheckLocked(
        serviceEnabled: Boolean,
        isConnected: () -> Boolean,
        allowZombiePulse: Boolean,
        forceManualPulse: Boolean,
        nowMs: Long,
        env: AccessibilityKeepAliveEnv
    ): KeepAliveCheckResult {
        val earlyResult = when {
            !forceManualPulse && (!serviceEnabled || !env.isKeepAliveEnabled()) -> KeepAliveCheckResult.SKIP_DISABLED
            !env.hasWriteSecureSettings() -> {
                env.recordAttempt("未授予 WRITE_SECURE_SETTINGS", FailureCounterUpdate.KEEP, false, nowMs)
                KeepAliveCheckResult.SKIP_NO_PERMISSION
            }
            else -> null
        }
        if (earlyResult != null) return earlyResult
        val full = buildFullComponentEntry(env.packageName)
        val short = buildShortComponentEntry(env.packageName)
        val enabledServices = env.readEnabledServices()
        return when {
            enabledServices.isFailure -> {
                env.recordAttempt("读取系统无障碍列表失败，已跳过写入以保护其他服务", FailureCounterUpdate.KEEP, false, nowMs)
                KeepAliveCheckResult.FAILED
            }
            !isEntryPresentInRaw(enabledServices.getOrNull(), full, short) -> restoreMissingEntry(env, full, short, nowMs)
            isConnected() -> {
                env.resetPulseFailures()
                KeepAliveCheckResult.ALREADY_CONNECTED
            }
            !allowZombiePulse && !forceManualPulse -> KeepAliveCheckResult.PULSE_COOLDOWN
            else -> pulseZombieService(env, isConnected, forceManualPulse, nowMs)
        }
    }

    private fun restoreMissingEntry(
        env: AccessibilityKeepAliveEnv,
        full: String,
        short: String,
        nowMs: Long
    ): KeepAliveCheckResult {
        val existingResult = env.readEnabledServices()
        if (existingResult.isFailure) {
            env.recordAttempt("读取系统无障碍列表失败，已跳过恢复以保护其他服务", FailureCounterUpdate.KEEP, false, nowMs)
            return KeepAliveCheckResult.FAILED
        }
        val merged = mergeAccessibilityServiceEntry(existingResult.getOrNull(), full, short)
        return if (env.writeEnabledServices(merged)) {
            val msg = "检测到重启或更新后无障碍关闭，已自动恢复"
            env.recordAttempt(msg, FailureCounterUpdate.KEEP, true, nowMs)
            AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "A11Y_RESTORED", msg)
            KeepAliveCheckResult.RESTORED_MISSING
        } else {
            env.recordAttempt("写入无障碍系统设置被拒绝", FailureCounterUpdate.INCREMENT, true, nowMs)
            KeepAliveCheckResult.FAILED
        }
    }

    private suspend fun pulseZombieService(
        env: AccessibilityKeepAliveEnv,
        isConnected: () -> Boolean,
        force: Boolean,
        nowMs: Long
    ): KeepAliveCheckResult {
        val lastMs = env.lastAutoAttemptMs()
        val failures = env.consecutivePulseFailures()
        val withinCooldown = lastMs > 0L && nowMs >= lastMs && (nowMs - lastMs) < MIN_PULSE_INTERVAL_MS
        val earlyResult = when {
            !force && (failures >= MAX_PULSE_FAILURES || withinCooldown) -> {
                val msg = if (failures >= MAX_PULSE_FAILURES) {
                    "系统已多次断开无障碍服务，请检查系统电池/自启动/后台锁定策略"
                } else {
                    "重连脉冲冷却中（20秒内不重复触发）"
                }
                env.recordAttempt(msg, FailureCounterUpdate.KEEP, false, nowMs)
                KeepAliveCheckResult.PULSE_COOLDOWN
            }
            isConnected() -> {
                env.resetPulseFailures()
                KeepAliveCheckResult.ALREADY_CONNECTED
            }
            else -> null
        }
        if (earlyResult != null) return earlyResult
        val curResult = env.readEnabledServices()
        val preWriteAbort = when {
            curResult.isFailure -> {
                env.recordAttempt("读取系统无障碍列表失败，已跳过重绑以保护其他服务", FailureCounterUpdate.KEEP, false, nowMs)
                KeepAliveCheckResult.FAILED
            }
            isConnected() -> {
                env.resetPulseFailures()
                KeepAliveCheckResult.ALREADY_CONNECTED
            }
            else -> null
        }
        return preWriteAbort ?: executePulseRebind(env, curResult.getOrNull(), nowMs)
    }

    private suspend fun executePulseRebind(
        env: AccessibilityKeepAliveEnv,
        currentServicesRaw: String?,
        nowMs: Long
    ): KeepAliveCheckResult {
        val full = buildFullComponentEntry(env.packageName)
        val short = buildShortComponentEntry(env.packageName)
        val stripped = removeAccessibilityServiceEntry(currentServicesRaw, full, short)
        val step1Ok = env.writeEnabledServices(stripped)
        var step2Ok: Boolean
        try {
            env.delayPulse(PULSE_REBIND_DELAY_MS)
        } finally {
            step2Ok = withContext(NonCancellable) {
                val latestResult = env.readEnabledServices()
                if (latestResult.isSuccess) {
                    val merged = mergeAccessibilityServiceEntry(latestResult.getOrNull(), full, short)
                    env.writeEnabledServices(merged)
                } else {
                    false
                }
            }
        }
        return if (step1Ok && step2Ok) {
            val msg = "检测到无障碍假开启断连，已触发系统重绑脉冲"
            env.recordAttempt(msg, FailureCounterUpdate.INCREMENT, true, nowMs)
            AppRuntimeLogStore.warn(RuntimeLogCategory.OVERLAY, "A11Y_PULSE_REBIND", msg)
            KeepAliveCheckResult.PULSED_REBIND
        } else {
            env.recordAttempt("无障碍重绑写入失败", FailureCounterUpdate.INCREMENT, true, nowMs)
            KeepAliveCheckResult.FAILED
        }
    }

    suspend fun tryGrantWriteSecureSettingsViaPrivilegedChannel(context: Context): Result<String> {
        val app = context.applicationContext
        val cmd = "pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS"
        return resolveWriteSecureSettingsGrant(
            hasPermission = { hasWriteSecureSettings(app) },
            hasActiveRoot = { UserRootSession.authorizedEpoch() != null },
            runActiveRootGrant = { UserRootSession.runBoundedCommand(cmd, maxBytes = 8192, timeoutMs = 8_000L) },
            isShizukuAvailable = { ShizukuPermissions.isServiceAvailable() },
            runShizukuGrant = { AppShellExecutor.execute(app, cmd, ShellExecutionMode.SHIZUKU, timeoutSec = 10).output.trim() },
            requestRootAuthorization = { UserRootSession.requestAuthorization().succeeded },
            adbCommand = adbGrantCommand(app)
        )
    }

    internal suspend fun resolveWriteSecureSettingsGrant(
        hasPermission: () -> Boolean,
        hasActiveRoot: () -> Boolean,
        runActiveRootGrant: suspend () -> Unit,
        isShizukuAvailable: () -> Boolean,
        runShizukuGrant: suspend () -> String,
        requestRootAuthorization: suspend () -> Boolean,
        adbCommand: String
    ): Result<String> {
        if (hasPermission()) return Result.success("已拥有 WRITE_SECURE_SETTINGS 权限")
        val hadActiveRoot = runCatchingCancellable { hasActiveRoot() }
            .onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_ROOT_CHECK_FAIL", "检查活跃 Root 状态失败: ${err.message.orEmpty().take(120)}")
            }
            .getOrDefault(false)
        if (hadActiveRoot) {
            runCatchingCancellable { runActiveRootGrant() }.onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_ROOT_FAIL", "活跃 Root 授权命令失败，继续尝试降级通道: ${err.message.orEmpty().take(120)}")
            }
            if (hasPermission()) {
                AppRuntimeLogStore.info(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_ROOT", "已通过 Root 授予 WRITE_SECURE_SETTINGS")
                return Result.success("已通过 Root 一键授予 WRITE_SECURE_SETTINGS")
            }
        }
        var shizukuOut = ""
        val shizukuReady = runCatchingCancellable { isShizukuAvailable() }
            .onFailure { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_SHIZUKU_CHECK_FAIL", "检查 Shizuku 可用性失败: ${err.message.orEmpty().take(120)}")
            }
            .getOrDefault(false)
        if (shizukuReady) {
            shizukuOut = runCatchingCancellable { runShizukuGrant().trim() }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_SHIZUKU_FAIL", "Shizuku 授权命令失败，继续尝试降级通道: ${err.message.orEmpty().take(120)}")
                }
                .getOrElse { err -> err.message?.trim().orEmpty().ifBlank { err.javaClass.simpleName } }
            if (hasPermission()) {
                AppRuntimeLogStore.info(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_SHIZUKU", "已通过 Shizuku 授予 WRITE_SECURE_SETTINGS")
                return Result.success("已通过 Shizuku 一键授予 WRITE_SECURE_SETTINGS")
            }
        }
        if (!hadActiveRoot) {
            val rootGranted = runCatchingCancellable { requestRootAuthorization() }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_ROOT_AUTH_FAIL", "申请 Root 授权失败，降级为 ADB 指引: ${err.message.orEmpty().take(120)}")
                }
                .getOrDefault(false)
            if (rootGranted) {
                runCatchingCancellable { runActiveRootGrant() }.onFailure { err ->
                    AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_ROOT_FAIL", "申请 Root 后执行授权命令失败: ${err.message.orEmpty().take(120)}")
                }
                if (hasPermission()) {
                    AppRuntimeLogStore.info(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_ROOT", "已通过 Root 授予 WRITE_SECURE_SETTINGS")
                    return Result.success("已通过 Root 一键授予 WRITE_SECURE_SETTINGS")
                }
            }
        }
        val errMsg = if (shizukuOut.isNotEmpty()) {
            "Shizuku 授权未生效：$shizukuOut\n备用 ADB：$adbCommand"
        } else {
            "未检测到已授权的 Root 或 Shizuku 服务。请在电脑连接 ADB 执行：\n$adbCommand"
        }
        AppRuntimeLogStore.warn(RuntimeLogCategory.PRIVILEGE, "A11Y_PERM_GRANT_FALLBACK", errMsg.lineSequence().firstOrNull().orEmpty())
        return Result.failure(IllegalStateException(errMsg))
    }
}
