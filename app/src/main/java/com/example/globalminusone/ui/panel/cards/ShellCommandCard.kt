package com.example.globalminusone.ui.panel.cards

import android.content.Context
import android.widget.Toast
import com.example.globalminusone.system.copyTextWithToast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.example.globalminusone.ui.AppIcons as Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.system.privilege.AppShellExecutor
import com.example.globalminusone.system.privilege.AppShellResult
import com.example.globalminusone.system.privilege.ShellExecutionStatus
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTonalButton
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.example.globalminusone.ui.panel.PanelAlertDialog

internal fun clearPendingJobIfCurrent(currentPending: Job?, finishedJob: Job?): Job? =
    if (currentPending === finishedJob) null else currentPending

internal fun isShellExecutionSuccess(result: AppShellResult?): Boolean =
    result?.status == ShellExecutionStatus.COMPLETED && result.exitCode == 0 && !result.timedOut

internal fun formatShellExecutionStatus(result: AppShellResult): String = when (result.status) {
    ShellExecutionStatus.COMPLETED -> when {
        isShellExecutionSuccess(result) -> "执行成功 · 退出码 0 (${result.elapsedMs}ms)"
        result.timedOut -> "执行超时 (${result.elapsedMs}ms)"
        result.exitCode != null -> "退出码 ${result.exitCode} (${result.elapsedMs}ms)"
        else -> "未能完成执行"
    }
    ShellExecutionStatus.NON_ZERO_EXIT -> "退出码 ${result.exitCode} (${result.elapsedMs}ms)"
    ShellExecutionStatus.TIMED_OUT -> "执行超时 (${result.elapsedMs}ms)"
    ShellExecutionStatus.OUTPUT_LIMIT_EXCEEDED -> "输出超限已中止 (${result.elapsedMs}ms)"
    ShellExecutionStatus.CANCELLED -> "已取消执行"
    ShellExecutionStatus.ERROR -> "未能完成执行"
}

@Composable
internal fun ShellCommandCard(item: ComponentItem, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cardColors = LocalCardColors.current
    val spec = remember(item.intentUri, item.textContent) { ShellCommandSpec.fromComponent(item) }
    val highRisk = remember(spec.command) { ShellCommandSpec.isHighRiskCommand(spec.command) }
    val mustConfirm = spec.requireConfirm || highRisk
    val isCompactTile = LocalContainerGridIconCell.current || spec.preferCompactTile || (item.w <= 10 && item.h <= 8)

    var showOutputDialog by remember(item.id) { mutableStateOf(false) }
    var showConfirmDialog by remember(item.id) { mutableStateOf(false) }
    var lastResult by remember(item.id) { mutableStateOf<AppShellResult?>(null) }
    var lastStatus by remember(item.id) { mutableStateOf("") }
    var lastOutput by remember(item.id) { mutableStateOf("") }
    var pending by remember(item.id) { mutableStateOf<Job?>(null) }
    DisposableEffect(item.id) {
        onDispose { pending?.cancel() }
    }

    fun launchExecution(openDialog: Boolean = spec.showOutputDialog || !isCompactTile) {
        if (spec.command.isBlank()) {
            lastResult = null
            lastStatus = "尚未配置命令"
            lastOutput = "请进入编辑模式点选此卡片并打开底部「属性」，或长按卡片选择「编辑 Shell 命令卡片」填写命令。"
            showOutputDialog = true
            return
        }
        pending?.cancel()
        lastResult = null
        if (openDialog) showOutputDialog = true
        lastStatus = "正在以 ${spec.mode.label} 执行…"
        lastOutput = ""
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val res = runCatchingCancellable {
                    AppShellExecutor.execute(
                        context = context,
                        command = spec.command,
                        mode = spec.mode,
                        timeoutSec = spec.timeoutSec
                    )
                }.getOrElse { err ->
                    AppShellResult(
                        exitCode = null,
                        output = "执行失败或已取消：${err.message.orEmpty()}",
                        timedOut = false,
                        modeUsed = spec.mode,
                        status = ShellExecutionStatus.ERROR
                    )
                }
                if (pending !== currentJob) return@launch
                lastResult = res
                lastStatus = formatShellExecutionStatus(res)
                lastOutput = res.output.ifBlank { "（无标准输出）" }
                if (!openDialog) {
                    if (isShellExecutionSuccess(res)) {
                        val firstLine = res.output.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
                        Toast.makeText(
                            context,
                            if (firstLine != null) "${item.title}: $firstLine" else "${item.title} 执行完成",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        showOutputDialog = true
                    }
                }
            } finally {
                pending = clearPendingJobIfCurrent(pending, currentJob)
            }
        }
        pending = launched
        launched.start()
    }

    fun triggerAction() {
        if (!enabled) return
        if (spec.command.isBlank()) {
            launchExecution(openDialog = true)
        } else if (mustConfirm) {
            showConfirmDialog = true
        } else {
            launchExecution(openDialog = spec.showOutputDialog)
        }
    }

    fun cancelExecution() {
        pending?.cancel()
        pending = null
        lastResult = null
        lastStatus = "已取消执行"
    }

    val modeTint = when (spec.mode) {
        ShellExecutionMode.NORMAL -> Color(0xFF1E88E5)
        ShellExecutionMode.SHIZUKU -> Color(0xFFFF8F00)
        ShellExecutionMode.ROOT -> Color(0xFFD32F2F)
    }

    if (isCompactTile) {
        Box(modifier = Modifier.fillMaxSize()) {
            CustomShortcutComponent(
                item = item,
                enabled = enabled,
                fallbackIcon = Icons.Rounded.Bolt,
                onClick = ::triggerAction
            )
            if (spec.mode != ShellExecutionMode.NORMAL) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = modeTint.copy(alpha = 0.88f)
                ) {
                    Text(
                        text = if (spec.mode == ShellExecutionMode.SHIZUKU) "S" else "R",
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
    } else {
        AppContextMenuTarget(
            packageName = "",
            label = item.title.ifBlank { "Shell 命令" },
            enabled = enabled,
            onClick = {
                if (lastStatus.isNotBlank() || lastOutput.isNotBlank() || pending != null) {
                    showOutputDialog = true
                }
            },
            modifier = Modifier.fillMaxSize(),
            editLabel = "编辑 Shell 命令卡片"
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = modeTint.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = spec.mode.badge,
                        color = modeTint,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = item.title.ifBlank { "Shell 命令" },
                    color = cardColors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (highRisk) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = Color(0xFFD32F2F).copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "高危",
                            color = Color(0xFFD32F2F),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                if (lastOutput.isNotBlank() && enabled) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = cardColors.accent.copy(alpha = 0.14f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                copyTextWithToast(context, item.title, lastOutput, "已复制命令输出")
                            }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制输出",
                            tint = cardColors.accent,
                            modifier = Modifier.padding(5.dp).size(13.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (pending != null) Color(0xFFD32F2F).copy(alpha = 0.16f) else cardColors.accent.copy(alpha = 0.18f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = enabled) {
                            if (pending != null) {
                                cancelExecution()
                            } else {
                                triggerAction()
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = if (pending != null) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                            contentDescription = if (pending != null) "取消" else "执行",
                            tint = if (pending != null) Color(0xFFD32F2F) else cardColors.accent,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (pending != null) "停止" else "执行",
                            color = if (pending != null) Color(0xFFD32F2F) else cardColors.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(cardColors.trackColor.copy(alpha = 0.45f))
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (spec.command.isBlank()) "未配置命令 · 长按卡片或进入编辑态属性设置" else "$ ${spec.command}",
                    color = if (spec.command.isBlank()) cardColors.textSecondary else cardColors.textPrimary.copy(alpha = 0.9f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (lastStatus.isNotBlank() || lastOutput.isNotBlank()) {
                val ok = isShellExecutionSuccess(lastResult)
                val preview = lastOutput.lineSequence().firstOrNull { it.isNotBlank() }?.take(72).orEmpty()
                Text(
                    text = if (preview.isNotBlank()) "$lastStatus · $preview" else lastStatus,
                    color = if (lastResult == null) cardColors.textSecondary else if (ok) Color(0xFF2E7D32) else Color(0xFFD32F2F),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(enabled = enabled) { showOutputDialog = true }
                )
            }
        }
        }
    }

    if (showConfirmDialog) {
        PanelAlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = {
                Text(if (highRisk) "高危命令执行确认 · ${item.title}" else "确认执行 · ${item.title}")
            },
            text = {
                val gmo = GmoTheme.colors
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (highRisk) {
                            "警告：检测到可能修改或破坏系统/数据的敏感关键字！请仔细核对后再执行："
                        } else {
                            "将以「${spec.mode.label}」执行以下脚本（超时 ${spec.timeoutSec}s）："
                        },
                        color = if (highRisk) gmo.destructive else gmo.textPrimary,
                        fontSize = 12.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = gmo.surfaceWell
                    ) {
                        Text(
                            text = spec.command,
                            color = gmo.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                GmoTonalButton(
                    tone = if (highRisk) GmoButtonTone.DESTRUCTIVE else GmoButtonTone.PRIMARY,
                    onClick = {
                        showConfirmDialog = false
                        launchExecution(openDialog = spec.showOutputDialog)
                    }
                ) {
                    Text("确认执行")
                }
            },
            dismissButton = {
                GmoTextButton(contentColor = GmoTheme.colors.textSecondary, onClick = { showConfirmDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showOutputDialog) {
        PanelAlertDialog(
            onDismissRequest = { showOutputDialog = false },
            title = {
                val gmo = GmoTheme.colors
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.title.ifBlank { "Shell 命令" })
                    if (lastStatus.isNotBlank()) {
                        Text(
                            text = "${spec.mode.badge} · $lastStatus",
                            fontSize = 11.sp,
                            color = gmo.textSecondary
                        )
                    }
                    Text(
                        text = spec.mode.outputLimitDescription(),
                        fontSize = 10.sp,
                        color = gmo.textMuted
                    )
                }
            },
            text = {
                val gmo = GmoTheme.colors
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (spec.command.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = gmo.surfaceCard
                        ) {
                            Text(
                                text = "$ ${spec.command}",
                                color = gmo.textSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier.fillMaxWidth().padding(8.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = gmo.surfaceWell
                    ) {
                        Text(
                            text = lastOutput.ifBlank { if (pending != null) "正在等待命令输出…" else "点击下方执行命令" },
                            color = gmo.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (lastOutput.isNotBlank()) {
                        GmoTextButton(onClick = {
                            copyTextWithToast(context, item.title, lastOutput, "已复制命令输出")
                        }) {
                            Text("复制结果")
                        }
                    }
                    GmoTonalButton(
                        enabled = pending == null && spec.command.isNotBlank(),
                        tone = GmoButtonTone.PRIMARY,
                        onClick = {
                            if (mustConfirm) {
                                showOutputDialog = false
                                showConfirmDialog = true
                            } else {
                                launchExecution(openDialog = true)
                            }
                        }
                    ) {
                        Text(if (lastOutput.isBlank()) "执行命令" else "重新执行")
                    }
                }
            },
            dismissButton = {
                val gmo = GmoTheme.colors
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (pending != null) {
                        GmoTextButton(contentColor = gmo.destructive, onClick = ::cancelExecution) {
                            Text("停止执行")
                        }
                    }
                    GmoTextButton(contentColor = gmo.textSecondary, onClick = { showOutputDialog = false }) {
                        Text(if (pending != null) "后台运行" else "关闭")
                    }
                }
            }
        )
    }
}
