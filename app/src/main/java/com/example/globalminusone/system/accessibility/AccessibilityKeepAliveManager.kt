package com.example.globalminusone.system.accessibility

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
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

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isEnabledInSettings(context: Context): Boolean {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val full = buildFullComponentEntry(context.packageName)
        val short = buildShortComponentEntry(context.packageName)
        return raw.split(':').any { it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true) }
    }

    fun adbGrantCommand(context: Context): String =
        "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"

    suspend fun ensureAccessibilityAliveIfOptedIn(
        context: Context,
        serviceEnabled: Boolean,
        isConnected: Boolean,
        allowZombiePulse: Boolean,
        forceManualPulse: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): KeepAliveCheckResult = healMutex.withLock {
        runAliveCheckLocked(
            app = context.applicationContext,
            serviceEnabled = serviceEnabled,
            isConnected = isConnected,
            allowZombiePulse = allowZombiePulse,
            forceManualPulse = forceManualPulse,
            nowMs = nowMs
        )
    }

    private suspend fun runAliveCheckLocked(
        app: Context,
        serviceEnabled: Boolean,
        isConnected: Boolean,
        allowZombiePulse: Boolean,
        forceManualPulse: Boolean,
        nowMs: Long
    ): KeepAliveCheckResult {
        if (!forceManualPulse && (!serviceEnabled || !AccessibilityKeepAliveStore.isEnabled(app))) {
            return KeepAliveCheckResult.SKIP_DISABLED
        }
        if (!hasWriteSecureSettings(app)) {
            AccessibilityKeepAliveStore.recordAttempt(app, "未授予 WRITE_SECURE_SETTINGS", incrementFailure = false, nowMs = nowMs)
            return KeepAliveCheckResult.SKIP_NO_PERMISSION
        }
        if (!isEnabledInSettings(app)) return restoreMissingEntry(app, nowMs)
        if (isConnected) {
            AccessibilityKeepAliveStore.resetPulseFailures(app)
            return KeepAliveCheckResult.ALREADY_CONNECTED
        }
        if (!allowZombiePulse && !forceManualPulse) return KeepAliveCheckResult.PULSE_COOLDOWN
        return pulseZombieService(app, forceManualPulse, nowMs)
    }

    private fun restoreMissingEntry(app: Context, nowMs: Long): KeepAliveCheckResult {
        val cr = app.contentResolver
        val existing = runCatching { Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull()
        val full = buildFullComponentEntry(app.packageName)
        val short = buildShortComponentEntry(app.packageName)
        val merged = mergeAccessibilityServiceEntry(existing, full, short)
        val written = runCatching {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged) &&
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }.getOrDefault(false)
        return if (written) {
            val msg = "检测到重启或更新后无障碍关闭，已自动恢复"
            AccessibilityKeepAliveStore.recordAttempt(app, msg, incrementFailure = false, nowMs = nowMs)
            AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "A11Y_RESTORED", msg)
            KeepAliveCheckResult.RESTORED_MISSING
        } else {
            AccessibilityKeepAliveStore.recordAttempt(app, "写入无障碍系统设置被拒绝", incrementFailure = true, nowMs = nowMs)
            KeepAliveCheckResult.FAILED
        }
    }

    private suspend fun pulseZombieService(app: Context, force: Boolean, nowMs: Long): KeepAliveCheckResult {
        val lastMs = AccessibilityKeepAliveStore.lastAutoAttemptMs(app)
        val failures = AccessibilityKeepAliveStore.consecutivePulseFailures(app)
        if (!force && (failures >= MAX_PULSE_FAILURES || nowMs - lastMs < MIN_PULSE_INTERVAL_MS)) {
            val msg = if (failures >= MAX_PULSE_FAILURES) {
                "系统已多次断开无障碍服务，请检查系统电池/自启动/后台锁定策略"
            } else {
                "重连脉冲冷却中（20秒内不重复触发）"
            }
            AccessibilityKeepAliveStore.recordAttempt(app, msg, incrementFailure = false, nowMs = nowMs)
            return KeepAliveCheckResult.PULSE_COOLDOWN
        }
        val cr = app.contentResolver
        val full = buildFullComponentEntry(app.packageName)
        val short = buildShortComponentEntry(app.packageName)
        val cur = runCatching { Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull()
        val stripped = removeAccessibilityServiceEntry(cur, full, short)
        val step1Ok = runCatching {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, stripped)
        }.getOrDefault(false)
        var step2Ok = false
        try {
            delay(PULSE_REBIND_DELAY_MS)
        } finally {
            step2Ok = withContext(NonCancellable) {
                val latestCur = runCatching {
                    Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                }.getOrNull() ?: stripped
                val merged = mergeAccessibilityServiceEntry(latestCur, full, short)
                runCatching {
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged) &&
                        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                }.getOrDefault(false)
            }
        }
        return if (step1Ok && step2Ok) {
            val msg = "检测到无障碍假开启断连，已触发系统重绑脉冲"
            AccessibilityKeepAliveStore.recordAttempt(app, msg, incrementFailure = true, nowMs = nowMs)
            AppRuntimeLogStore.warn(RuntimeLogCategory.OVERLAY, "A11Y_PULSE_REBIND", msg)
            KeepAliveCheckResult.PULSED_REBIND
        } else {
            AccessibilityKeepAliveStore.recordAttempt(app, "无障碍重绑写入失败", incrementFailure = true, nowMs = nowMs)
            KeepAliveCheckResult.FAILED
        }
    }

    suspend fun tryGrantWriteSecureSettingsViaPrivilegedChannel(context: Context): Result<String> {
        val app = context.applicationContext
        if (hasWriteSecureSettings(app)) return Result.success("已拥有 WRITE_SECURE_SETTINGS 权限")
        val cmd = "pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS"
        if (UserRootSession.authorizedEpoch() != null) {
            UserRootSession.runBoundedCommand(cmd, maxBytes = 8192, timeoutMs = 8_000L)
            if (hasWriteSecureSettings(app)) {
                AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "A11Y_PERM_ROOT", "已通过 Root 授予 WRITE_SECURE_SETTINGS")
                return Result.success("已通过 Root 一键授予 WRITE_SECURE_SETTINGS")
            }
        }
        var shizukuOut = ""
        if (ShizukuPermissions.isServiceAvailable()) {
            shizukuOut = AppShellExecutor.execute(app, cmd, ShellExecutionMode.SHIZUKU, timeoutSec = 10).output.trim()
            if (hasWriteSecureSettings(app)) {
                AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "A11Y_PERM_SHIZUKU", "已通过 Shizuku 授予 WRITE_SECURE_SETTINGS")
                return Result.success("已通过 Shizuku 一键授予 WRITE_SECURE_SETTINGS")
            }
        }
        if (UserRootSession.authorizedEpoch() == null && UserRootSession.requestAuthorization().succeeded) {
            UserRootSession.runBoundedCommand(cmd, maxBytes = 8192, timeoutMs = 8_000L)
            if (hasWriteSecureSettings(app)) {
                AppRuntimeLogStore.info(RuntimeLogCategory.OVERLAY, "A11Y_PERM_ROOT", "已通过 Root 授予 WRITE_SECURE_SETTINGS")
                return Result.success("已通过 Root 一键授予 WRITE_SECURE_SETTINGS")
            }
        }
        val errMsg = if (shizukuOut.isNotEmpty()) {
            "Shizuku 授权未生效：$shizukuOut\n备用 ADB：${adbGrantCommand(app)}"
        } else {
            "未检测到已授权的 Root 或 Shizuku 服务。请在电脑连接 ADB 执行：\n${adbGrantCommand(app)}"
        }
        return Result.failure(IllegalStateException(errMsg))
    }
}
