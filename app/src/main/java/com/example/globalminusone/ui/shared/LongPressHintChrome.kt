package com.example.globalminusone.ui.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens
import kotlinx.coroutines.delay

internal const val DEFAULT_SETTINGS_MOTION_MS: Int = 200

/** Ambient modal/micro-hint animation duration provided by Settings workspace root. */
internal val LocalSettingsMotionMs = compositionLocalOf { DEFAULT_SETTINGS_MOTION_MS }

@Stable
internal class LongPressHintHostState {
    private val controller = LongPressHintController()
    var active by mutableStateOf<ActiveLongPressHint?>(null)
        private set

    fun show(rawHint: String?) {
        controller.show(rawHint)?.let { active = it }
    }

    fun dismissIfCurrent(nonce: Long) {
        if (controller.dismissIfCurrent(nonce)) active = null
    }

    fun dismiss() {
        controller.dismissNow()
        active = null
    }
}

@Composable
internal fun rememberLongPressHintState(): LongPressHintHostState {
    val state = remember { LongPressHintHostState() }
    val active = state.active
    LaunchedEffect(active?.nonce) {
        val current = active ?: return@LaunchedEffect
        delay(current.durationMs)
        state.dismissIfCurrent(current.nonce)
    }
    return state
}

/**
 * Binds click + optional long-press micro-hint with tactile feedback.
 * When [enabled] is false but a valid [hint] exists, taps remain no-op while long-press still
 * explains why the control is inactive or what mode it represents.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.clickableWithHint(
    hint: String?,
    onShowHint: (String) -> Unit,
    enabled: Boolean = true,
    hasExistingLongPress: Boolean = false,
    onClick: () -> Unit
): Modifier {
    val normalizedHint = normalizeHintText(hint)
    val behavior = resolveClickableHintBehavior(enabled, hasExistingLongPress, normalizedHint)
    if (!behavior.bindLongPressHint || normalizedHint == null) {
        return clickable(enabled = enabled, onClick = onClick)
    }
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val indication = if (behavior.showTapIndication) LocalIndication.current else null
    return this
        .combinedClickable(
            interactionSource = interactionSource,
            indication = indication,
            enabled = true,
            onLongClickLabel = normalizedHint,
            onClick = { if (behavior.invokeClickOnTap) onClick() },
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onShowHint(normalizedHint)
            }
        )
        .semantics {
            if (behavior.markSemanticsDisabled) disabled()
        }
}

/** Compact anchored small-text explanation pill that works cleanly inside both overlays and Settings. */
@Composable
internal fun MicroHintBanner(
    activeHint: ActiveLongPressHint?,
    animMs: Int,
    containerColor: Color,
    borderColor: Color,
    iconTint: Color,
    textColor: Color,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    var renderedText by remember { mutableStateOf("") }
    if (activeHint != null) renderedText = activeHint.text
    AnimatedVisibility(
        visible = activeHint != null,
        enter = MotionTokens.expandFadeEnter(animMs),
        exit = MotionTokens.shrinkFadeExit(animMs),
        modifier = modifier
    ) {
        Surface(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            shape = RoundedCornerShape(10.dp),
            color = containerColor,
            border = BorderStroke(0.75.dp, borderColor),
            shadowElevation = 2.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Info,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = renderedText,
                    color = textColor,
                    fontSize = 11.sp,
                    lineHeight = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun SettingsMicroHintBanner(
    hintState: LongPressHintHostState,
    animMs: Int = LocalSettingsMotionMs.current,
    modifier: Modifier = Modifier
) {
    MicroHintBanner(
        activeHint = hintState.active,
        animMs = animMs,
        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        iconTint = MaterialTheme.colorScheme.primary,
        textColor = MaterialTheme.colorScheme.onSecondaryContainer,
        onDismiss = hintState::dismiss,
        modifier = modifier
    )
}
