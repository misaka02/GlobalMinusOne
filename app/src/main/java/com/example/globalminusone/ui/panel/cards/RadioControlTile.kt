package com.example.globalminusone.ui.panel.cards

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.GmoButtonTone
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.GmoTonalButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import com.example.globalminusone.system.media.RadioController
import com.example.globalminusone.system.media.RadioKind
import com.example.globalminusone.system.media.RadioState
import com.example.globalminusone.system.privilege.RootCommandResult
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.media.supportsPublicRadioToggle
import com.example.globalminusone.ui.panel.PanelAlertDialog

internal data class RadioAuthOutcome(
    val nextBackend: RadioController.Backend?,
    val message: String
)

internal fun resolveShizukuAuthOutcome(granted: Boolean): RadioAuthOutcome =
    if (granted) {
        RadioAuthOutcome(RadioController.Backend.SHIZUKU, "Shizuku 已授权并切换，下次点按直接操作")
    } else {
        RadioAuthOutcome(null, "Shizuku 尚未授权，保持当前控制方式")
    }

internal fun resolveRootAuthOutcome(result: RootCommandResult): RadioAuthOutcome =
    if (result.status == RootStatus.Granted) {
        RadioAuthOutcome(RadioController.Backend.ROOT, "Root 已授权并切换，下次点按直接操作")
    } else {
        RadioAuthOutcome(null, result.reason.ifBlank { "Root 未授权，保持当前控制方式" })
    }

private fun radioLabel(state: RadioState) = when (state) {
    RadioState.On -> "已开启"; RadioState.Off -> "已关闭"
    RadioState.TurningOn -> "正在开启"; RadioState.TurningOff -> "正在关闭"
    RadioState.Unsupported -> "设备不支持"; RadioState.Unknown -> "状态未确认"
}
private fun rootLabel(status: RootStatus) = when (status) {
    RootStatus.NotRequested -> "尚未请求本次Root授权"
    RootStatus.Granted -> "本次Root已授权"
    RootStatus.Unavailable -> "未找到可用Root"
    RootStatus.Denied -> "Root未授权"
    RootStatus.TimedOut -> "Root授权超时"
    RootStatus.Error -> "Root操作失败"
}

@Composable
internal fun RadioControlTileContent(kind: RadioKind, control: RadioCardControl, authorization: RadioAuthorizationActions,
    expandedState: () -> StateFlow<Boolean>, enabled: Boolean, onRequestClose: () -> Unit) {
    val state by (if (kind == RadioKind.WIFI) control.wifi else control.bluetooth).collectAsState()
    val backend by control.backend.collectAsState()
    val root by authorization.rootStatus.collectAsState()
    val expanded by expandedState().collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var opened by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Job?>(null) }
    val name = if (kind == RadioKind.WIFI) "Wi-Fi" else "蓝牙"
    val route = when (backend) { RadioController.Backend.PUBLIC -> "系统控制"; RadioController.Backend.SHIZUKU -> "Shizuku"; RadioController.Backend.ROOT -> "Root" }
    DisposableEffect(control, expanded) {
        if (expanded) control.startObserving()
        onDispose { if (expanded) control.stopObserving() }
    }
    LaunchedEffect(expanded, root, backend) { if (expanded) control.refresh(kind) }
    fun launchExclusive(block: suspend (Job?) -> Unit) {
        pending?.cancel()
        busy = true
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                block(currentJob)
            } finally {
                if (pending === currentJob) {
                    pending = null
                    busy = false
                }
            }
        }
        pending = launched
        launched.start()
    }
    fun toggle() {
        if (busy) return
        if ((backend == RadioController.Backend.ROOT && root != RootStatus.Granted) ||
            (backend == RadioController.Backend.SHIZUKU && !control.hasShizukuAuthorization())) { opened = true; return }
        if (backend == RadioController.Backend.PUBLIC && !supportsPublicRadioToggle(kind, Build.VERSION.SDK_INT,
                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED)) {
            if (control.openOfficialControl(kind)) onRequestClose() else { message = "系统控制界面不可用"; opened = true }
            return
        }
        launchExclusive { currentJob ->
            try {
                control.refresh(kind)
                if (pending !== currentJob) return@launchExclusive
                val actual = (if (kind == RadioKind.WIFI) control.wifi else control.bluetooth).value
                if (actual !in setOf(RadioState.On, RadioState.Off)) {
                    message = "系统状态尚未确认，请刷新后重试"; opened = true
                } else {
                    val result = control.setEnabled(kind, actual != RadioState.On)
                    if (pending !== currentJob) return@launchExclusive
                    message = result.message
                    if (!result.succeeded) opened = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (pending === currentJob) {
                    message = "操作未确认，请检查控制方式"; opened = true
                }
            }
        }
    }
    SwitchTileComponent(title = name, icon = if (kind == RadioKind.WIFI) Icons.Rounded.Wifi else Icons.Rounded.Bluetooth,
        active = state == RadioState.On, enabled = enabled && !busy,
        subtitle = if (busy) "正在切换…" else "$route · 点按切换", onClick = ::toggle)
    if (opened) PanelAlertDialog(onDismissRequest = { if (!busy) opened = false }, title = { Text("$name · 控制方式") },
        text = {
            val gmo = GmoTheme.colors
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${radioLabel(state)} · $route", color = gmo.textPrimary, fontSize = 13.sp)
                Text("选定方式后，点按卡片直接操作；也可在卡片属性中更换控制方式。", color = gmo.textSecondary, fontSize = 12.sp)
                if (message.isNotBlank()) Text(message, color = gmo.accentText, fontSize = 12.sp)
                RadioControlSettingsContent(control, authorization)
                if (busy) {
                    LinearProgressIndicator(color = gmo.accent, trackColor = gmo.surfaceTrack, modifier = Modifier.fillMaxWidth())
                    GmoTextButton(contentColor = gmo.destructive, onClick = { pending?.cancel(); pending = null; busy = false; message = "已取消本次等待" }) {
                        Text("取消操作")
                    }
                }
                GmoTextButton(
                    enabled = !busy,
                    contentColor = gmo.accentText,
                    onClick = {
                        if (busy) return@GmoTextButton
                        launchExclusive { currentJob ->
                            try {
                                control.refresh(kind)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                if (pending === currentJob) message = "刷新状态失败，请稍后重试"
                            }
                        }
                    }
                ) {
                    Text("刷新状态")
                }
            }
        },
        confirmButton = {
            GmoTonalButton(enabled = !busy, tone = GmoButtonTone.PRIMARY, onClick = { opened = false }) { Text("完成") }
        })
}

/** Explicit permission choices, shared by card properties and the first-use prompt. */
@Composable
internal fun RadioControlSettings(system: SystemController) {
    RadioControlSettingsContent(rememberRadioCardControl(system), rememberRadioAuthorizationActions(system))
}

@Composable
internal fun RadioControlSettingsContent(control: RadioCardControl, authorization: RadioAuthorizationActions) {
    val gmo = GmoTheme.colors
    val backend by control.backend.collectAsState()
    val root by authorization.rootStatus.collectAsState()
    val authorizationPending by authorization.externalAuthorizationPending.collectAsState()
    var pending by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var authRequestToken by remember { mutableLongStateOf(0L) }
    val waiting = busy || authorizationPending
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "控制方式对 Wi-Fi 和蓝牙共同生效。系统控制无需 Root；新系统的面板内直接切换可使用 Shizuku 或 Root。已有授权会复用。",
            color = gmo.textSecondary,
            fontSize = 12.sp
        )
        GmoTonalButton(
            enabled = !waiting,
            tone = if (backend == RadioController.Backend.PUBLIC) GmoButtonTone.ACCENT_SOFT else GmoButtonTone.NEUTRAL,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                authRequestToken += 1L
                control.selectBackend(RadioController.Backend.PUBLIC)
                message = "已选择系统控制"
            }
        ) { Text(if (backend == RadioController.Backend.PUBLIC) "✓ 系统控制 · 无需 Root" else "系统控制 · 无需 Root") }
        GmoTonalButton(
            enabled = !waiting,
            tone = if (backend == RadioController.Backend.SHIZUKU) GmoButtonTone.ACCENT_SOFT else GmoButtonTone.NEUTRAL,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (control.hasShizukuAuthorization()) {
                    authRequestToken += 1L
                    control.selectBackend(RadioController.Backend.SHIZUKU)
                    message = "已复用 Shizuku 授权"
                } else {
                    val token = ++authRequestToken
                    busy = true
                    pending = authorization.requestShizukuAuthorization { granted ->
                        if (token != authRequestToken) return@requestShizukuAuthorization
                        busy = false
                        pending = null
                        val outcome = resolveShizukuAuthOutcome(granted)
                        outcome.nextBackend?.let(control::selectBackend)
                        message = outcome.message
                    }
                }
            }
        ) { Text(if (backend == RadioController.Backend.SHIZUKU) "✓ Shizuku · 无需 Root" else "Shizuku · 无需 Root") }
        GmoTonalButton(
            enabled = !waiting,
            tone = if (backend == RadioController.Backend.ROOT) GmoButtonTone.ACCENT_SOFT else GmoButtonTone.NEUTRAL,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (root == RootStatus.Granted) {
                    authRequestToken += 1L
                    control.selectBackend(RadioController.Backend.ROOT)
                    message = "已复用 Root 会话"
                } else {
                    val token = ++authRequestToken
                    busy = true
                    pending = authorization.requestRootAuthorization { result ->
                        if (token != authRequestToken) return@requestRootAuthorization
                        busy = false
                        pending = null
                        val outcome = resolveRootAuthOutcome(result)
                        outcome.nextBackend?.let(control::selectBackend)
                        message = outcome.message
                    }
                }
            }
        ) { Text(if (backend == RadioController.Backend.ROOT) "✓ Root" else "Root") }
        if (waiting) {
            LinearProgressIndicator(color = gmo.accent, trackColor = gmo.surfaceTrack, modifier = Modifier.fillMaxWidth())
            GmoTextButton(contentColor = gmo.destructive, onClick = {
                authRequestToken += 1L
                pending?.cancel()
                pending = null
                busy = false
                message = "已取消本次等待"
            }) {
                Text("取消等待")
            }
        }
        if (root == RootStatus.Granted) {
            GmoTextButton(enabled = !waiting, contentColor = gmo.destructive, onClick = {
                authorization.cancelRootAuthorization()
                control.selectBackend(RadioController.Backend.PUBLIC)
                message = "Root 会话已结束"
            }) { Text("结束 Root 会话") }
        }
        if (message.isNotBlank()) Text(message, color = gmo.accentText, fontSize = 12.sp)
    }
}
