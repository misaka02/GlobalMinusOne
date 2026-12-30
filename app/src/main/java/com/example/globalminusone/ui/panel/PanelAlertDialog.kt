package com.example.globalminusone.ui.panel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.motion.AnimatedOverlayTarget
import com.example.globalminusone.ui.motion.overlayDialogMotion
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.shared.ConfirmActionSingleFireGuard
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceFallbackDialogHost
import com.example.globalminusone.ui.shared.isDialogDismissAllowed
import com.example.globalminusone.ui.shared.resolvePanelDialogMaxHeightDp
import com.example.globalminusone.ui.shared.shouldBottomAlignDialog
import com.example.globalminusone.ui.shared.shouldUseScrollableDialogChrome

/** Render service modals in a true LIFO stack inside the existing full-size overlay, outside card/pager constraints. */
internal class PanelModalHostState {
    private val entries = mutableStateListOf<PanelModalEntry>()

    val entry: PanelModalEntry?
        get() = entries.lastOrNull()

    val depth: Int
        get() = entries.size

    fun show(value: PanelModalEntry) {
        val existingIdx = entries.indexOfFirst { it.owner === value.owner }
        if (existingIdx >= 0) {
            entries[existingIdx] = value
        } else {
            entries.add(value)
        }
    }

    /** Updates [dismissOnBackPress] in place without reordering the LIFO modal stack or re-adding removed owners. */
    fun updateDismissOnBackPress(owner: Any, dismissOnBackPress: Boolean): Boolean {
        val existingIdx = entries.indexOfFirst { it.owner === owner }
        if (existingIdx < 0) return false
        val current = entries[existingIdx]
        if (current.dismissOnBackPress == dismissOnBackPress) return true
        entries[existingIdx] = PanelModalEntry(
            owner = current.owner,
            onDismiss = current.onDismiss,
            dismissOnBackPress = dismissOnBackPress,
            content = current.content
        )
        return true
    }

    fun remove(owner: Any) {
        entries.removeAll { it.owner === owner }
    }

    fun dismiss(): Boolean {
        val current = entry ?: return false
        if (current.dismissOnBackPress) current.onDismiss()
        return true
    }

    /** Dismisses all dismissable entries from top to bottom when the hosting panel closes. */
    fun dismissAllOnClose() {
        val snapshot = entries.toList().asReversed()
        for (item in snapshot) {
            if (item.dismissOnBackPress) item.onDismiss()
        }
    }
}

internal class PanelModalEntry(
    val owner: Any,
    val onDismiss: () -> Unit,
    val dismissOnBackPress: Boolean = true,
    val content: @Composable () -> Unit
)
internal val LocalPanelModalHost = staticCompositionLocalOf<PanelModalHostState> { error("Panel modal host missing") }
internal val LocalPanelModalHostOrNull = staticCompositionLocalOf<PanelModalHostState?> { null }

@Composable
internal fun AnimatedPanelModalHostContent(entry: PanelModalEntry?) {
    val animMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    AnimatedOverlayTarget(targetState = entry, animMs = animMs, keyOf = { it.owner }) { active ->
        active.content()
    }
}

@Composable
internal fun PanelModalHost(state: PanelModalHostState) {
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_DIALOG,
        ownerKeyPrefix = "panel.modal_host"
    ) { state.dismiss() }
    AnimatedPanelModalHostContent(state.entry)
}

@Composable
internal fun PanelAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    allowScrollableChrome: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    dismissOnBackPress: Boolean = dismissOnClickOutside
) {
    val host = LocalPanelModalHostOrNull.current
    if (host == null) {
        val fallbackDark = GmoTheme.colors.isDark
        WorkspaceFallbackDialogHost(
            onDismissRequest = onDismissRequest,
            dismissOnClickOutside = dismissOnClickOutside,
            dismissOnBackPress = dismissOnBackPress
        ) {
            PanelDialogContent(
                dark = fallbackDark,
                onDismissRequest = onDismissRequest,
                dismissOnClickOutside = dismissOnClickOutside,
                title = title,
                text = text,
                confirmButton = confirmButton,
                dismissButton = dismissButton,
                allowScrollableChrome = allowScrollableChrome
            )
        }
        return
    }
    val owner = remember { Any() }
    val dark = LocalPanelPalette.current.isDark
    val latestDismiss by rememberUpdatedState(onDismissRequest)
    val latestContent by rememberUpdatedState<@Composable () -> Unit>({
        PanelDialogContent(
            dark = dark,
            onDismissRequest = onDismissRequest,
            dismissOnClickOutside = dismissOnClickOutside,
            title = title,
            text = text,
            confirmButton = confirmButton,
            dismissButton = dismissButton,
            allowScrollableChrome = allowScrollableChrome
        )
    })
    DisposableEffect(host, owner) {
        host.show(
            PanelModalEntry(
                owner = owner,
                onDismiss = { latestDismiss() },
                dismissOnBackPress = dismissOnBackPress
            ) { latestContent() }
        )
        onDispose { host.remove(owner) }
    }
    SideEffect {
        host.updateDismissOnBackPress(owner, dismissOnBackPress)
    }
}

/** Shared high-risk confirmation dialog; uses panel overlay host when present, falling back to Activity dialog. */
@Composable
internal fun PanelConfirmDialog(
    spec: GmoConfirmSpec,
    busy: Boolean = false,
    onDismiss: () -> Unit
) {
    if (LocalPanelModalHostOrNull.current == null) {
        WorkspaceConfirmDialog(spec = spec, busy = busy, onDismiss = onDismiss)
        return
    }
    val colors = GmoTheme.colors
    val confirmGuard = remember(spec.title, spec.message, spec.confirmLabel, spec.destructive) {
        ConfirmActionSingleFireGuard()
    }
    val actionEnabled = !busy && !confirmGuard.hasFired
    val dismissOnOutside = isDialogDismissAllowed(busy = busy, dismissOnClickOutside = !spec.destructive) &&
        !confirmGuard.hasFired
    PanelAlertDialog(
        onDismissRequest = { if (actionEnabled) onDismiss() },
        dismissOnClickOutside = dismissOnOutside,
        dismissOnBackPress = actionEnabled,
        title = { Text(spec.title) },
        text = {
            Text(
                text = spec.message,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.textSecondary,
                modifier = Modifier
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
            )
        },
        dismissButton = {
            com.example.globalminusone.ui.shared.GmoTextButton(
                enabled = actionEnabled,
                contentColor = colors.textSecondary,
                onClick = { if (actionEnabled) onDismiss() }
            ) {
                Text(spec.cancelLabel)
            }
        },
        confirmButton = {
            com.example.globalminusone.ui.shared.GmoTonalButton(
                enabled = actionEnabled,
                tone = if (spec.destructive) {
                    com.example.globalminusone.ui.shared.GmoButtonTone.DESTRUCTIVE
                } else {
                    com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY
                },
                onClick = {
                    confirmGuard.tryFire(busy = busy, onDismiss = onDismiss, onConfirm = spec.onConfirm)
                }
            ) {
                Text(spec.confirmLabel)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelDialogContent(
    dark: Boolean,
    onDismissRequest: () -> Unit,
    dismissOnClickOutside: Boolean,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)?,
    allowScrollableChrome: Boolean
) {
    val configuration = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val bottomAligned = shouldBottomAlignDialog(
        screenWidthDp = configuration.screenWidthDp.toFloat(),
        screenHeightDp = configuration.screenHeightDp.toFloat()
    )
    val boxAlignment = if (bottomAligned) Alignment.BottomCenter else Alignment.Center
    val surfaceMotion = if (bottomAligned) {
        Modifier.overlaySheetMotion(slideDp = 28.dp)
    } else {
        Modifier.overlayDialogMotion()
    }
    GlobalMinusOneTheme(darkTheme = dark) {
        val colors = GmoTheme.colors
        val dialogBorder = if (colors.isDark) null else BorderStroke(0.5.dp, colors.cardBorder)
        Box(
            Modifier.fillMaxSize().overlayScrim(Color.Black, 0.36f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (dismissOnClickOutside) onDismissRequest() }
                )
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(vertical = 12.dp),
                contentAlignment = boxAlignment
            ) {
                val maxDialogWidth = TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(maxWidth.value).dp
                val dialogWidth = (maxWidth * .92f).coerceAtMost(maxDialogWidth)
                val dialogHeightDp = resolvePanelDialogMaxHeightDp(
                    availableHeightDp = maxHeight.value,
                    screenHeightDp = configuration.screenHeightDp.toFloat()
                )
                val useScrollableChrome = allowScrollableChrome &&
                    shouldUseScrollableDialogChrome(dialogHeightDp, fontScale)
                Surface(
                    modifier = Modifier.width(dialogWidth).heightIn(max = dialogHeightDp.dp)
                        .then(surfaceMotion)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                    shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
                    color = colors.sheetBg,
                    contentColor = colors.textPrimary,
                    border = dialogBorder,
                    shadowElevation = 14.dp
                ) {
                    PanelDialogSurfaceBody(
                        useScrollableChrome = useScrollableChrome,
                        title = title,
                        text = text,
                        confirmButton = confirmButton,
                        dismissButton = dismissButton
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelDialogSurfaceBody(
    useScrollableChrome: Boolean,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)?
) {
    val colors = GmoTheme.colors
    val chromeModifier = Modifier
        .padding(horizontal = 18.dp, vertical = 14.dp)
        .then(if (useScrollableChrome) Modifier.verticalScroll(rememberScrollState()) else Modifier)
    Column(chromeModifier) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp)
                .size(width = 32.dp, height = 3.5.dp).clip(CircleShape).background(colors.surfaceTrack)
        )
        ProvideTextStyle(GmoTypography.sheetTitle.copy(color = colors.textPrimary)) { title() }
        Spacer(Modifier.height(12.dp))
        val bodyModifier = if (useScrollableChrome) {
            Modifier.fillMaxWidth()
        } else {
            Modifier.fillMaxWidth().weight(1f, fill = false)
        }
        Box(bodyModifier) { text() }
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = colors.hairline, thickness = 1.dp)
        Spacer(Modifier.height(10.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            dismissButton?.invoke()
            confirmButton()
        }
    }
}
