package com.example.globalminusone.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.globalminusone.MainActivity
import com.example.globalminusone.R
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.service.overlay.resolveOverlayTileSnapshot

/**
 * 下拉通知栏/控制中心快捷磁贴服务。
 * 支持一键呼出/收起全局负一屏，若未授予悬浮窗权限或服务启动被拦截则自动引导至配置主界面。
 */
class MinusOneTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val repo = MinusOneRepository.getInstance(this)
        val snapshot = resolveOverlayTileSnapshot(
            overlayGranted = Settings.canDrawOverlays(this),
            serviceEnabled = repo.state.value.triggerConfig.serviceEnabled,
            isServiceRunning = repo.isOverlayServiceRunning.value,
            isPanelExpanded = repo.isPanelExpanded.value
        )
        tile.state = if (snapshot.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = snapshot.subtitle
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val receipt = OverlayService.dispatch(this, OverlayService.ACTION_TOGGLE_PANEL)
        if (!receipt.accepted) {
            val hint = when (receipt) {
                OverlayStartReceipt.MISSING_PERMISSION -> "请先授予悬浮窗权限"
                OverlayStartReceipt.SERVICE_DISABLED -> "请先开启全局负一屏服务"
                OverlayStartReceipt.REQUEST_REJECTED -> "系统未允许启动悬浮服务，请回到设置重试"
                else -> "无法呼出全局负一屏"
            }
            Toast.makeText(this, hint, Toast.LENGTH_SHORT).show()
            openMainSettingsAndCollapse()
        }
    }

    private fun openMainSettingsAndCollapse() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            startActivityAndCollapseBefore34(intent)
        }
    }

    // PendingIntent overload exists only since 34. The Intent overload remains
    // the platform contract on 26..33; the dedicated lint rule ignores SDK guards.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startActivityAndCollapseBefore34(intent: Intent) {
        check(Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        startActivityAndCollapse(intent)
    }
}
