package com.example.globalminusone.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.ui.AppIcons

/** Borderless text action button inside browser chrome (backed by host GlobalMinusOneTheme). */
@Composable
internal fun BrowserTextAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = MaterialTheme.colorScheme.tertiary,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) {
    val fg = if (enabled) contentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            ProvideTextStyle(TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = fg)) {
                content()
            }
        }
    }
}

/** Pure-elevation tonal action button inside browser chrome (zero hard gray outline borders). */
@Composable
internal fun BrowserTonalAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    destructive: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
    content: @Composable RowScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when {
        destructive -> scheme.error.copy(alpha = 0.14f) to scheme.error
        emphasized -> scheme.primaryContainer to scheme.onPrimaryContainer
        else -> scheme.surfaceVariant to scheme.onSurface
    }
    val resolvedFg = if (enabled) fg else scheme.onSurfaceVariant.copy(alpha = 0.5f)
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.48f)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        CompositionLocalProvider(LocalContentColor provides resolvedFg) {
            ProvideTextStyle(TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = resolvedFg)) {
                content()
            }
        }
    }
}

/** Recessed borderless well text field for browser JS prompt dialogs (zero M3 OutlinedTextField). */
@Composable
internal fun BrowserWellTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(shape)
            .background(scheme.surfaceContainerLow)
            .then(if (focused) Modifier.border(1.dp, scheme.primary.copy(alpha = 0.45f), shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = TextStyle(color = scheme.onSurface, fontSize = 13.5.sp),
            cursorBrush = SolidColor(scheme.primary),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        )
    }
}

/** Anchored to the actual browser window, with no Activity dialog or full-screen minimum size. */
@Composable
internal fun CompactBrowserPanel(
    title: String,
    onDismiss: () -> Unit,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val sheetTitle = title.ifEmpty { "工具菜单" }
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.36f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
        )
        Surface(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()
                .heightIn(max = maxHeight.coerceAtMost(380.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(topStart = GmoMetricsDp.SHEET_RADIUS.dp, topEnd = GmoMetricsDp.SHEET_RADIUS.dp),
            color = scheme.surface,
            contentColor = scheme.onSurface,
            shadowElevation = 8.dp
        ) {
            Column {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 2.dp)
                        .width(36.dp).height(4.dp).clip(CircleShape)
                        .background(scheme.outlineVariant)
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(sheetTitle, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(AppIcons.Close, "关闭$sheetTitle", Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = scheme.outlineVariant.copy(alpha = 0.35f))
                Box(Modifier.fillMaxWidth().weight(1f, fill = false)) { content() }
                footer?.let { actions ->
                    HorizontalDivider(thickness = 1.dp, color = scheme.outlineVariant.copy(alpha = 0.35f))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
            }
        }
    }
}

@Composable
internal fun CompactBrowserToolMenu(
    tools: List<BrowserTool>,
    onToolClick: (BrowserTool) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth < 176.dp -> 2
            maxWidth < 280.dp -> 3
            else -> 4
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BrowserToolGroup.entries.forEach { group ->
                val groupedTools = tools.filter { it.group == group }
                if (groupedTools.isNotEmpty()) {
                    Text(
                        group.label,
                        Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                groupedTools.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { tool ->
                            BrowserNavigationButton(
                                label = tool.label,
                                icon = tool.icon,
                                enabled = tool.enabled,
                                modifier = Modifier.weight(1f).heightIn(min = 62.dp),
                                active = tool.active,
                                destructive = tool.destructive
                            ) { onToolClick(tool) }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserPrivateExternalOpenDialog(
    url: String,
    onDismiss: () -> Unit,
    onConfirmOpen: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    CompactBrowserPanel("在外部普通浏览器打开？", onDismiss, footer = {
        BrowserTextAction(onClick = onDismiss, contentColor = scheme.onSurfaceVariant) { Text("取消") }
        BrowserTonalAction(onClick = onConfirmOpen, destructive = true) { Text("仍要在外部打开") }
    }) {
        Text(
            "外部浏览器不会继承本应用的无痕隔离配置，可能会在普通模式中保存浏览历史与 Cookie。\n目标链接：${url.take(160)}",
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}
