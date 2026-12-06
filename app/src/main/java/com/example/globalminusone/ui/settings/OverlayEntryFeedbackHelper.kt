@file:Suppress("MatchingDeclarationName")

package com.example.globalminusone.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.system.startActivitySafely

internal enum class PendingOverlayTransition {
    NONE,
    STARTING,
    OPENING_PANEL,
    STOPPING
}

internal fun resolveOverlayHeroLabels(
    isServiceRunning: Boolean,
    isPanelExpanded: Boolean,
    serviceEnabled: Boolean,
    canDrawOverlays: Boolean,
    pending: PendingOverlayTransition
): Triple<String, String, String> = when (pending) {
    PendingOverlayTransition.STARTING -> Triple("正在启动服务...", "等待悬浮窗窗口就绪确认", "正在启动...")
    PendingOverlayTransition.OPENING_PANEL -> Triple("正在呼出面板...", "等待面板视图显示回执", "正在呼出...")
    PendingOverlayTransition.STOPPING -> Triple("正在关闭服务...", "等待悬浮服务停止确认", "正在关闭...")
    PendingOverlayTransition.NONE -> when {
        isServiceRunning && isPanelExpanded -> Triple("负一屏面板已展开", "可直接在悬浮面板操作或点此再次切换", "切换负一屏面板")
        isServiceRunning -> Triple("面板服务运行中", "从屏幕边缘侧滑或点击悬浮球即可呼出", "呼出负一屏面板")
        serviceEnabled && canDrawOverlays -> Triple("服务未就绪", "点击下方按钮立即拉起服务并预览", "启动并呼出面板")
        serviceEnabled -> Triple("缺少悬浮窗权限", "授予悬浮窗权限后即可正常覆盖层展示", "前往授予悬浮窗权限")
        canDrawOverlays -> Triple("面板服务已停用", "开启右上角总开关以启用全局负一屏", "启动并呼出面板")
        else -> Triple("面板服务已停用", "开启右上角总开关以启用全局负一屏", "前往授予悬浮窗权限")
    }
}

internal fun evaluatePendingOverlayAck(
    pending: PendingOverlayTransition,
    isServiceRunning: Boolean,
    isPanelExpanded: Boolean
): Boolean = when (pending) {
    PendingOverlayTransition.NONE -> false
    PendingOverlayTransition.STARTING -> isServiceRunning
    PendingOverlayTransition.OPENING_PANEL -> isPanelExpanded
    PendingOverlayTransition.STOPPING -> !isServiceRunning
}

internal fun resolvePendingTimeoutMessage(pending: PendingOverlayTransition): String = when (pending) {
    PendingOverlayTransition.STARTING -> "服务未能完成窗口初始化，请检查后台与悬浮窗权限"
    PendingOverlayTransition.OPENING_PANEL -> "未能确认负一屏面板已展示，请检查悬浮窗与层级设置"
    PendingOverlayTransition.STOPPING -> "悬浮服务尚未确认停止，请稍候查看状态"
    PendingOverlayTransition.NONE -> ""
}

internal fun requestPrimaryOverlayPanelWithAck(
    context: Context,
    repository: MinusOneRepository,
    canDrawOverlays: Boolean,
    serviceEnabled: Boolean,
    onPendingChange: (PendingOverlayTransition) -> Unit
) {
    if (!canDrawOverlays) {
        toggleMainOverlayServiceWithAck(context, repository, false, enabled = true, onPendingChange)
        return
    }
    if (!serviceEnabled && !repository.updateTriggerConfig { it.copy(serviceEnabled = true) }) {
        Toast.makeText(context, "保存服务开关失败，请重试", Toast.LENGTH_SHORT).show()
        return
    }
    when (OverlayService.dispatch(context, OverlayService.ACTION_OPEN_PANEL)) {
        OverlayStartReceipt.ALREADY_SHOWN -> {
            onPendingChange(PendingOverlayTransition.NONE)
            Toast.makeText(context, "负一屏面板已处于展示状态", Toast.LENGTH_SHORT).show()
        }
        OverlayStartReceipt.REQUEST_ACCEPTED -> onPendingChange(PendingOverlayTransition.OPENING_PANEL)
        OverlayStartReceipt.MISSING_PERMISSION -> {
            onPendingChange(PendingOverlayTransition.NONE)
            Toast.makeText(context, "缺少悬浮窗权限，请先授权", Toast.LENGTH_SHORT).show()
        }
        OverlayStartReceipt.SERVICE_DISABLED,
        OverlayStartReceipt.REQUEST_REJECTED -> onPendingChange(PendingOverlayTransition.NONE)
    }
}

internal fun toggleMainOverlayServiceWithAck(
    context: Context,
    repository: MinusOneRepository,
    canDrawOverlays: Boolean,
    enabled: Boolean,
    onPendingChange: (PendingOverlayTransition) -> Unit
) {
    when {
        enabled && !canDrawOverlays -> {
            onPendingChange(PendingOverlayTransition.NONE)
            Toast.makeText(context, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            val pkgUri = Uri.parse("package:${context.packageName}")
            startActivitySafely(
                context = context,
                intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri),
                fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            )
        }
        enabled -> {
            if (!repository.updateTriggerConfig { it.copy(serviceEnabled = true) }) {
                Toast.makeText(context, "保存服务开关失败，请重试", Toast.LENGTH_SHORT).show()
                return
            }
            if (OverlayService.dispatch(context) == OverlayStartReceipt.REQUEST_ACCEPTED) {
                onPendingChange(PendingOverlayTransition.STARTING)
                Toast.makeText(context, "正在启动全局负一屏...", Toast.LENGTH_SHORT).show()
            } else {
                onPendingChange(PendingOverlayTransition.NONE)
            }
        }
        else -> {
            if (!repository.updateTriggerConfig { it.copy(serviceEnabled = false) }) {
                Toast.makeText(context, "保存服务开关失败，请重试", Toast.LENGTH_SHORT).show()
                return
            }
            onPendingChange(PendingOverlayTransition.STOPPING)
            OverlayService.stop(context)
            Toast.makeText(context, "正在关闭全局负一屏...", Toast.LENGTH_SHORT).show()
        }
    }
}
