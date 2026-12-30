package com.example.globalminusone.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// ACTION_USER_UNLOCKED is dynamic-only per Android broadcast contract and is never delivered statically.
private val BOOT_RESTORE_ACTIONS = setOf(
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_MY_PACKAGE_REPLACED
)

internal fun isAcceptedBootIntent(action: String?, hasDataUri: Boolean): Boolean =
    action != null && action in BOOT_RESTORE_ACTIONS && !hasDataUri

internal fun shouldAutoStartOverlayOnBoot(
    serviceEnabled: Boolean,
    autoStartOnBoot: Boolean,
    canDrawOverlays: Boolean,
    configDegraded: Boolean
): Boolean = !configDegraded && serviceEnabled && autoStartOnBoot && canDrawOverlays

/**
 * 监听系统受保护开机、解锁与应用更新广播：
 * 1. 自动恢复全局负一屏常驻悬浮窗服务；
 * 2. 若用户已启用并授予 `WRITE_SECURE_SETTINGS`，自动恢复无障碍服务条目与假开启断连态。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (!isAcceptedBootIntent(action, intent?.data != null)) return
        val repo = MinusOneRepository.getInstance(context)
        val configDegraded = repo.isStartupConfigDegraded
        if (configDegraded) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "BOOT_SKIP_DEGRADED",
                "跳过开机自启：配置加载处于降级状态"
            )
            return
        }
        val triggerCfg = repo.state.value.triggerConfig
        if (shouldAutoStartOverlayOnBoot(
                triggerCfg.serviceEnabled,
                triggerCfg.autoStartOnBoot,
                Settings.canDrawOverlays(context),
                configDegraded = false
            )
        ) {
            Log.d("BootReceiver", "Auto-starting OverlayService on $action")
            OverlayService.start(context, silentOnReject = true)
        }
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    runCatchingCancellable {
                        AccessibilityKeepAliveManager.ensureAccessibilityAliveIfOptedIn(
                            context = appContext,
                            serviceEnabled = triggerCfg.serviceEnabled,
                            isConnected = { GlobalAccessibilityService.instance != null },
                            allowZombiePulse = true
                        )
                    }.onFailure { err ->
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.OVERLAY,
                            "BOOT_A11Y_KEEPALIVE_FAIL",
                            "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
