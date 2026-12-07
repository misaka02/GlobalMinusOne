package com.example.globalminusone.service

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.globalminusone.R
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.overlay.OverlayStartOutcomeBus
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.service.overlay.OverlayTileSnapshot
import com.example.globalminusone.service.overlay.TileCollapseStrategy
import com.example.globalminusone.service.overlay.awaitOverlayStartReady
import com.example.globalminusone.service.overlay.buildForceSettingsIntent
import com.example.globalminusone.service.overlay.resolveOverlayTileSnapshot
import com.example.globalminusone.service.overlay.resolveTileCollapseStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 下拉通知栏/控制中心快捷磁贴服务。
 * 支持一键呼出/收起全局负一屏，若未授予悬浮窗权限或服务启动被拦截则自动引导至配置主界面。
 */
class MinusOneTileService : TileService() {

    private var listeningScope: CoroutineScope? = null
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pendingClickJob: Job? = null
    private var lastSnapshot: OverlayTileSnapshot? = null

    override fun onStartListening() {
        super.onStartListening()
        listeningScope?.cancel()
        lastSnapshot = null
        val repo = MinusOneRepository.getInstance(this)
        applyTileSnapshot(currentSnapshot(repo))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listeningScope = scope
        scope.launch {
            combine(
                repo.state.map { it.triggerConfig.serviceEnabled }.distinctUntilChanged(),
                repo.isOverlayServiceRunning,
                repo.isPanelExpanded
            ) { enabled, running, expanded ->
                resolveOverlayTileSnapshot(
                    overlayGranted = Settings.canDrawOverlays(this@MinusOneTileService),
                    serviceEnabled = enabled,
                    isServiceRunning = running,
                    isPanelExpanded = expanded
                )
            }.distinctUntilChanged().collectLatest { snapshot ->
                applyTileSnapshot(snapshot)
            }
        }
    }

    override fun onStopListening() {
        listeningScope?.cancel()
        listeningScope = null
        lastSnapshot = null
        super.onStopListening()
    }

    override fun onDestroy() {
        listeningScope?.cancel()
        listeningScope = null
        tileScope.cancel()
        super.onDestroy()
    }

    private fun currentSnapshot(repo: MinusOneRepository): OverlayTileSnapshot = resolveOverlayTileSnapshot(
        overlayGranted = Settings.canDrawOverlays(this),
        serviceEnabled = repo.state.value.triggerConfig.serviceEnabled,
        isServiceRunning = repo.isOverlayServiceRunning.value,
        isPanelExpanded = repo.isPanelExpanded.value
    )

    private fun applyTileSnapshot(snapshot: OverlayTileSnapshot) {
        if (snapshot == lastSnapshot) return
        val tile = qsTile ?: return
        lastSnapshot = snapshot
        tile.state = if (snapshot.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = snapshot.subtitle
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        pendingClickJob?.cancel()
        val baselineSeq = OverlayStartOutcomeBus.currentSequence()
        val receipt = OverlayService.dispatch(this, OverlayService.ACTION_TOGGLE_PANEL)
        if (receipt == OverlayStartReceipt.ALREADY_SHOWN) {
            collapseNotificationShade()
            return
        }
        if (receipt == OverlayStartReceipt.REQUEST_ACCEPTED) {
            pendingClickJob = tileScope.launch {
                val repo = MinusOneRepository.getInstance(this@MinusOneTileService)
                val ready = awaitOverlayStartReady(
                    receipt = receipt,
                    baselineSequence = baselineSeq,
                    isAlreadyReady = { repo.isOverlayServiceRunning.value },
                    outcomeFlow = OverlayStartOutcomeBus.outcome,
                    timeoutMs = 1_500L
                )
                if (ready) {
                    collapseNotificationShade()
                } else {
                    Toast.makeText(
                        this@MinusOneTileService,
                        "悬浮服务未能就绪，请回到设置重试",
                        Toast.LENGTH_SHORT
                    ).show()
                    openMainSettingsAndCollapse()
                }
            }
            return
        }
        val hint = when (receipt) {
            OverlayStartReceipt.MISSING_PERMISSION -> "请先授予悬浮窗权限"
            OverlayStartReceipt.SERVICE_DISABLED -> "请先开启全局负一屏服务"
            OverlayStartReceipt.REQUEST_REJECTED -> "系统未允许启动悬浮服务，请回到设置重试"
            else -> "无法呼出全局负一屏"
        }
        Toast.makeText(this, hint, Toast.LENGTH_SHORT).show()
        openMainSettingsAndCollapse()
    }

    private fun collapseNotificationShade() {
        val accessibility = GlobalAccessibilityService.instance
        val strategy = resolveTileCollapseStrategy(Build.VERSION.SDK_INT, accessibility != null)
        if (strategy == TileCollapseStrategy.ACCESSIBILITY_GLOBAL_ACTION &&
            accessibility?.dismissNotificationShade() == true
        ) {
            return
        }
        val trampoline = Intent(this, CollapseActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        launchActivityAndCollapse(trampoline, requestCode = 1)
    }

    private fun openMainSettingsAndCollapse() {
        launchActivityAndCollapse(buildForceSettingsIntent(this), requestCode = 0)
    }

    private fun launchActivityAndCollapse(intent: Intent, requestCode: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                requestCode,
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

    /** Zero-UI translucent trampoline solely used to collapse Quick Settings when accessibility is offline. */
    class CollapseActivity : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            finish()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }
}
