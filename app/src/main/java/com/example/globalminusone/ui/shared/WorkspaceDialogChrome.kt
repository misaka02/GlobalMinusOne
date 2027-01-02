package com.example.globalminusone.ui.shared

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.Android12WindowKeyGuard
import com.example.globalminusone.ui.AppIcons as Icons

/** Lightweight Activity Dialog wrapper in `ui/shared` for panel overlays falling back outside a panel modal host. */
@Composable
internal fun WorkspaceFallbackDialogHost(
    onDismissRequest: () -> Unit,
    dismissOnClickOutside: Boolean = true,
    dismissOnBackPress: Boolean = dismissOnClickOutside,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside,
            dismissOnBackPress = dismissOnBackPress
        ),
        content = content
    )
}

/** Shared modal dialog frame using Warm Matte Dark / Soft Fog Light elevation hierarchy. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceDialogFrame(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String = "",
    dismissOnClickOutside: Boolean = true,
    dismissOnBackPress: Boolean = dismissOnClickOutside,
    scrollableContent: Boolean = false,
    maxWidthDp: Float = 460f,
    widthFraction: Float = 0.92f,
    pinnedHeaderContent: (@Composable ColumnScope.() -> Unit)? = null,
    confirmButton: (@Composable FlowRowScope.() -> Unit)? = null,
    dismissButton: (@Composable FlowRowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.toFloat()
    val fontScale = LocalDensity.current.fontScale
    val colors = GmoTheme.colors
    val dialogBorder = if (colors.isDark) null else BorderStroke(0.5.dp, colors.cardBorder)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside,
            dismissOnBackPress = dismissOnBackPress
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (dismissOnClickOutside) onDismiss() }
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                val maxHeightDp = resolveWorkspaceDialogMaxHeightDp(
                    screenHeightDp = screenHeightDp,
                    availableHeightDp = maxHeight.value
                )
                val useScrollableChrome = scrollableContent &&
                    shouldUseScrollableWorkspaceDialogChrome(
                        dialogHeightDp = maxHeightDp,
                        fontScale = fontScale,
                        hasPinnedHeader = pinnedHeaderContent != null
                    )
                Surface(
                    modifier = Modifier
                        .widthIn(max = maxWidthDp.dp)
                        .fillMaxWidth(widthFraction.coerceIn(0.75f, 0.98f))
                        .heightIn(max = maxHeightDp.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {},
                    shape = RoundedCornerShape(GmoMetricsDp.SHEET_RADIUS.dp),
                    color = colors.sheetBg,
                    contentColor = colors.textPrimary,
                    border = dialogBorder,
                    shadowElevation = 12.dp
                ) {
                    WorkspaceDialogCardContent(
                        title = title,
                        subtitle = subtitle,
                        dismissEnabled = dismissOnBackPress,
                        scrollableContent = scrollableContent,
                        useScrollableChrome = useScrollableChrome,
                        pinnedHeaderContent = pinnedHeaderContent,
                        onDismiss = onDismiss,
                        confirmButton = confirmButton,
                        dismissButton = dismissButton,
                        content = content
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceDialogCardContent(
    title: String,
    subtitle: String,
    dismissEnabled: Boolean,
    scrollableContent: Boolean,
    useScrollableChrome: Boolean,
    pinnedHeaderContent: (@Composable ColumnScope.() -> Unit)?,
    onDismiss: () -> Unit,
    confirmButton: (@Composable FlowRowScope.() -> Unit)?,
    dismissButton: (@Composable FlowRowScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = GmoTheme.colors
    val chromeModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 12.dp)
        .then(if (useScrollableChrome) Modifier.verticalScroll(rememberScrollState()) else Modifier)
    Column(chromeModifier) {
        Android12WindowKeyGuard()
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 8.dp)
                .size(width = 32.dp, height = 3.5.dp)
                .clip(CircleShape)
                .background(colors.surfaceTrack)
        )
        WorkspaceDialogHeader(
            title = title,
            subtitle = subtitle,
            dismissEnabled = dismissEnabled,
            onDismiss = onDismiss
        )
        if (pinnedHeaderContent != null) {
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = pinnedHeaderContent
            )
        }
        Spacer(Modifier.height(10.dp))
        val bodyModifier = when {
            useScrollableChrome -> Modifier.fillMaxWidth()
            scrollableContent -> Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            else -> Modifier.weight(1f, fill = false)
        }
        Column(modifier = bodyModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
        if (confirmButton != null || dismissButton != null) {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = colors.hairline, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                dismissButton?.invoke(this)
                confirmButton?.invoke(this)
            }
        }
    }
}

@Composable
private fun WorkspaceDialogHeader(
    title: String,
    subtitle: String,
    dismissEnabled: Boolean,
    onDismiss: () -> Unit
) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = GmoTypography.sheetTitle,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Surface(
            onClick = onDismiss,
            enabled = dismissEnabled,
            shape = CircleShape,
            color = colors.surfaceCard,
            modifier = Modifier.size(30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "关闭", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceDialogChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = ""
) {
    val colors = GmoTheme.colors
    val bg = if (selected) colors.accentSoft else colors.surfaceCard
    val border = when {
        selected -> BorderStroke(1.dp, colors.accentRing)
        !colors.isDark -> BorderStroke(0.5.dp, colors.cardBorder)
        else -> null
    }
    val fg = if (selected) colors.accentText else colors.textPrimary
    val labelWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 42.dp),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = bg,
        border = border
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                Text(label, fontSize = 13.sp, fontWeight = labelWeight, color = fg)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, fontSize = 11.sp, color = colors.textSecondary)
                }
            }
            if (selected) {
                Icon(Icons.Rounded.Check, null, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}
