package com.example.globalminusone.ui.shared

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.theme.GmoTheme

/** Immutable specification for high-risk or irreversible user confirmation dialogs. */
@Immutable
internal data class GmoConfirmSpec(
    val title: String,
    val message: String,
    val confirmLabel: String = "确认删除",
    val cancelLabel: String = "取消",
    val destructive: Boolean = true,
    val onConfirm: () -> Unit,
    val instanceKey: Any? = null
)

/**
 * Stable dialog identity decoupled from ephemeral callback lambdas so parent recomposition
 * during a slow dismiss never resets [ConfirmActionSingleFireGuard], while replacing a dialog
 * with new text or an explicit [instanceKey] cleanly creates a fresh guard.
 */
internal data class ConfirmGuardIdentity(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val cancelLabel: String,
    val destructive: Boolean,
    val instanceKey: Any?
)

internal fun confirmGuardIdentityOf(spec: GmoConfirmSpec): ConfirmGuardIdentity =
    ConfirmGuardIdentity(
        title = spec.title,
        message = spec.message,
        confirmLabel = spec.confirmLabel,
        cancelLabel = spec.cancelLabel,
        destructive = spec.destructive,
        instanceKey = spec.instanceKey
    )

/** Single-fire confirmation guard preventing duplicate execution on rapid double taps or slow close animations. */
@Stable
internal class ConfirmActionSingleFireGuard {
    var hasFired by mutableStateOf(false)
        private set

    fun tryFire(busy: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit): Boolean {
        if (busy || hasFired) return false
        hasFired = true
        onDismiss()
        onConfirm()
        return true
    }
}

@Composable
internal fun rememberConfirmSingleFireGuard(spec: GmoConfirmSpec): ConfirmActionSingleFireGuard {
    val identity = confirmGuardIdentityOf(spec)
    return remember(identity) { ConfirmActionSingleFireGuard() }
}

/** Evaluates whether a modal dialog may dismiss via outside tap or back press. */
internal fun isDialogDismissAllowed(busy: Boolean, dismissOnClickOutside: Boolean): Boolean =
    !busy && dismissOnClickOutside

/** Shared confirmation dialog for Settings / Activity dialogs built on [WorkspaceDialogFrame]. */
@Composable
internal fun WorkspaceConfirmDialog(
    spec: GmoConfirmSpec,
    busy: Boolean = false,
    onDismiss: () -> Unit
) {
    val colors = GmoTheme.colors
    val confirmGuard = rememberConfirmSingleFireGuard(spec)
    val actionEnabled = !busy && !confirmGuard.hasFired
    val dismissOutsideAllowed = isDialogDismissAllowed(busy = busy, dismissOnClickOutside = !spec.destructive) &&
        !confirmGuard.hasFired
    WorkspaceDialogFrame(
        title = spec.title,
        onDismiss = { if (actionEnabled) onDismiss() },
        dismissOnClickOutside = dismissOutsideAllowed,
        dismissOnBackPress = actionEnabled,
        dismissButton = {
            GmoTextButton(
                enabled = actionEnabled,
                contentColor = colors.textSecondary,
                onClick = { if (actionEnabled) onDismiss() }
            ) {
                Text(spec.cancelLabel)
            }
        },
        confirmButton = {
            GmoTonalButton(
                enabled = actionEnabled,
                tone = if (spec.destructive) GmoButtonTone.DESTRUCTIVE else GmoButtonTone.PRIMARY,
                onClick = {
                    confirmGuard.tryFire(busy = busy, onDismiss = onDismiss, onConfirm = spec.onConfirm)
                }
            ) {
                Text(spec.confirmLabel)
            }
        }
    ) {
        Text(
            text = spec.message,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = colors.textSecondary,
            modifier = Modifier
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState())
        )
    }
}

/** Shared unsaved-changes guard dialog for draft-based Settings / Activity editors. */
@NonRestartableComposable
@Composable
internal fun WorkspaceUnsavedChangesDialog(
    title: String = "放弃未保存的修改？",
    message: String = "当前表单仍有尚未保存的改动，关闭后将丢失这些输入。",
    discardLabel: String = "放弃更改",
    keepEditingLabel: String = "继续编辑",
    instanceKey: Any? = null,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit
) {
    WorkspaceConfirmDialog(
        spec = GmoConfirmSpec(
            title = title,
            message = message,
            confirmLabel = discardLabel,
            cancelLabel = keepEditingLabel,
            destructive = true,
            onConfirm = onDiscard,
            instanceKey = instanceKey
        ),
        onDismiss = onKeepEditing
    )
}
