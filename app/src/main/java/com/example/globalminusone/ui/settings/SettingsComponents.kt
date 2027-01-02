package com.example.globalminusone.ui.settings

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.WorkspaceDialogChoiceRow
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import com.example.globalminusone.ui.shared.resolveSettingsRowMinHeightDp

internal val LocalEmbeddedSettingsTab = compositionLocalOf { false }

@NonRestartableComposable @Composable
internal fun SubPageTopBar(
    title: String,
    onBack: () -> Unit
) {
    if (LocalEmbeddedSettingsTab.current) return
    val colors = GmoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.sheetBg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(
                    imageVector = Icons.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 56.dp)
            )
        }
        GmoHairlineDivider(colors = colors)
    }
}

@NonRestartableComposable @Composable
internal fun PreferenceCategoryTitle(title: String) {
    val colors = GmoTheme.colors
    Text(
        text = title,
        style = GmoTypography.sectionCaption,
        color = colors.textSecondary,
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    )
}

@NonRestartableComposable @Composable
internal fun PreferenceItem(
    title: String,
    summary: String = "",
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val colors = GmoTheme.colors
    val rowMinHeight = resolveSettingsRowMinHeightDp(hasSwitch = false, fontScale = LocalDensity.current.fontScale).dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.textPrimary else colors.textMuted
            )
            if (summary.isNotBlank()) {
                Spacer(modifier = Modifier.height(1.5.dp))
                Text(
                    text = summary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.5.sp,
                    color = colors.textSecondary
                )
            }
        }
        if (enabled) {
            Icon(
                imageVector = Icons.KeyboardArrowRight,
                contentDescription = "进入",
                tint = colors.textMuted,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
internal fun PreferenceSwitchItem(
    title: String,
    summary: String = "",
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = GmoTheme.colors
    val rowMinHeight = resolveSettingsRowMinHeightDp(hasSwitch = true, fontScale = LocalDensity.current.fontScale).dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.textPrimary else colors.textMuted
            )
            if (summary.isNotBlank()) {
                Spacer(modifier = Modifier.height(1.5.dp))
                Text(
                    text = summary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.5.sp,
                    color = if (enabled) colors.textSecondary else colors.textMuted
                )
            }
        }
        GmoCompactSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = colors
        )
    }
}

internal class SliderDragThrottle(private val intervalMs: Long = 80L) {
    private var lastEmitMs: Long = 0L

    fun shouldEmit(nowMs: Long): Boolean {
        if (lastEmitMs != 0L && nowMs - lastEmitMs < intervalMs) return false
        lastEmitMs = nowMs
        return true
    }

    fun reset() {
        lastEmitMs = 0L
    }
}

internal fun resolveSettingsWriteFailureMessage(
    persistenceError: String?,
    layoutLocked: Boolean = false,
    defaultMessage: String = "保存设置失败，请检查存储空间或重试"
): String = when {
    !persistenceError.isNullOrBlank() -> "保存失败：$persistenceError"
    layoutLocked -> "当前布局已锁定，请先解锁后再修改"
    else -> defaultMessage
}

internal class SettingsWriteFeedback(
    private val context: Context,
    private val repository: MinusOneRepository,
    private val toastCooldownMs: Long = 1_500L
) {
    private var lastToastMs: Long = 0L

    fun reportIfFailed(
        saved: Boolean,
        throttled: Boolean = false,
        checkLayoutLocked: Boolean = false,
        defaultMessage: String = "保存设置失败，请检查存储空间或重试"
    ): Boolean {
        if (saved) return true
        val now = SystemClock.elapsedRealtime()
        if (throttled && lastToastMs != 0L && now - lastToastMs < toastCooldownMs) return false
        lastToastMs = now
        val err = repository.persistenceError.value
        if (err != null) repository.acknowledgePersistenceError()
        val msg = resolveSettingsWriteFailureMessage(
            persistenceError = err,
            layoutLocked = checkLayoutLocked && repository.state.value.advancedConfig.layoutLocked,
            defaultMessage = defaultMessage
        )
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        return false
    }
}

@Composable
internal fun rememberSettingsWriteFeedback(repository: MinusOneRepository): SettingsWriteFeedback {
    val context = LocalContext.current
    return remember(context, repository) { SettingsWriteFeedback(context, repository) }
}

@NonRestartableComposable @Composable
internal fun PreferenceDivider() {
    GmoHairlineDivider(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 1.dp)
    )
}

@NonRestartableComposable @Composable
internal fun SingleChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String = "点击选项立即生效"
) {
    val colors = GmoTheme.colors
    WorkspaceDialogFrame(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = colors.textSecondary)
            }
        }
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(options.size, key = { idx -> "$idx:${options[idx]}" }) { idx ->
                WorkspaceDialogChoiceRow(
                    label = options[idx],
                    selected = idx == selectedIndex,
                    onClick = { onSelect(idx) }
                )
            }
        }
    }
}

@NonRestartableComposable @Composable
internal fun GestureActionChoiceDialog(
    title: String,
    currentAction: GestureAction,
    onSelect: (GestureAction) -> Unit,
    onDismiss: () -> Unit
) {
    val actions = GestureAction.entries
    SingleChoiceDialog(
        title = title,
        options = actions.map { it.label },
        selectedIndex = actions.indexOf(currentAction),
        onSelect = { onSelect(actions[it]) },
        onDismiss = onDismiss,
        subtitle = "选择手势触发后的快捷动作"
    )
}
