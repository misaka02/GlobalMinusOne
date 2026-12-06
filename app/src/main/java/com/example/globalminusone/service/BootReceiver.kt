package com.example.globalminusone.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import com.example.globalminusone.data.MinusOneRepository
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

/**
 * 监听系统受保护开机、解锁与应用更新广播：
 * 1. 自动恢复全局负一屏常驻悬浮窗服务；
 * 2. 若用户已启用并授予 `WRITE_SECURE_SETTINGS`，自动恢复无障碍服务条目与假开启断连态。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in BOOT_RESTORE_ACTIONS) return
        val repo = MinusOneRepository.getInstance(context)
        val triggerCfg = repo.state.value.triggerConfig
        if (triggerCfg.serviceEnabled && triggerCfg.autoStartOnBoot && Settings.canDrawOverlays(context)) {
            Log.d("BootReceiver", "Auto-starting OverlayService on $action")
            OverlayService.start(context, silentOnReject = true)
        }
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    runCatching {
                        AccessibilityKeepAliveManager.ensureAccessibilityAliveIfOptedIn(
                            context = appContext,
                            serviceEnabled = triggerCfg.serviceEnabled,
                            isConnected = GlobalAccessibilityService.instance != null,
                            allowZombiePulse = true
                        )
                    }.onFailure { err ->
                        Log.w("BootReceiver", "Accessibility keep-alive failed", err)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
