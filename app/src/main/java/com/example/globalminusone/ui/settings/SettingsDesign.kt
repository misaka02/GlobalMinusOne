package com.example.globalminusone.ui.settings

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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.GmoHairlineDivider

internal fun toggleExpandedGroup(current: Set<String>, group: String): Set<String> =
    if (group in current) current - group else current + group

@Composable
internal fun rememberExpandedGroups(
    initialGroup: String,
    defaultGroup: String = ""
): MutableState<Set<String>> {
    val initialKey = initialGroup.ifBlank { defaultGroup }
    val rawList = rememberSaveable {
        mutableStateOf(if (initialKey.isNotBlank()) listOf(initialKey) else emptyList())
    }
    return remember(rawList) {
        object : MutableState<Set<String>> {
            override var value: Set<String>
                get() = rawList.value.toSet()
                set(v) {
                    rawList.value = v.toList()
                }

            override fun component1(): Set<String> = value
            override fun component2(): (Set<String>) -> Unit = { value = it }
        }
    }
}

private class SurfaceGroupLazyListScope(
    private val delegate: LazyListScope
) : LazyListScope by delegate {
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        delegate.item(key = key, contentType = contentType) {
            SurfaceGroupChildContainer { content() }
        }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit
    ) {
        delegate.items(count = count, key = key, contentType = contentType) { index ->
            SurfaceGroupChildContainer { itemContent(index) }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SurfaceGroupChildContainer(content: @Composable () -> Unit) {
    val colors = GmoTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp)
            .background(colors.surfaceCard)
    ) {
        content()
    }
}

/**
 * Multi-expand grouped section rendered via pure `surfaceCard` elevation and internal `hairline`
 * separation (zero outer gray border strokes).
 */
internal fun LazyListScope.settingsGroup(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    item(key = "settings-group-$title") {
        SettingsGroupHeader(title = title, summary = summary, expanded = expanded, onToggle = onToggle)
    }
    if (expanded) {
        SurfaceGroupLazyListScope(this).content()
        item(key = "settings-group-footer-$title") {
            SettingsGroupFooterCap()
        }
    }
}

@NonRestartableComposable
@Composable
private fun SettingsGroupHeader(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val colors = GmoTheme.colors
    val radius = GmoMetricsDp.CARD_RADIUS.dp
    val shape = if (expanded) {
        RoundedCornerShape(topStart = radius, topEnd = radius)
    } else {
        RoundedCornerShape(radius)
    }
    val outerPad = if (expanded) {
        Modifier.padding(
            start = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp,
            end = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp,
            top = 5.dp
        )
    } else {
        Modifier.padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 5.dp)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(outerPad)
            .clip(shape)
            .background(colors.surfaceCard)
    ) {
        SettingsGroupHeaderRow(title = title, summary = summary, expanded = expanded, onToggle = onToggle)
        if (expanded) {
            GmoHairlineDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                colors = colors
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SettingsGroupHeaderRow(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(
                role = Role.Button,
                onClickLabel = if (expanded) "收起分组" else "展开分组",
                onClick = onToggle
            )
            .heightIn(min = 50.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            Text(
                text = summary,
                fontSize = 11.5.sp,
                lineHeight = 15.5.sp,
                color = colors.textSecondary
            )
        }
        Icon(
            Icons.KeyboardArrowRight,
            contentDescription = null,
            tint = if (expanded) colors.accent else colors.textSecondary,
            modifier = Modifier.size(20.dp).rotate(if (expanded) 90f else 0f)
        )
    }
}

@NonRestartableComposable
@Composable
private fun SettingsGroupFooterCap() {
    val colors = GmoTheme.colors
    val radius = GmoMetricsDp.CARD_RADIUS.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(bottomStart = radius, bottomEnd = radius))
                .background(colors.surfaceCard)
        )
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@NonRestartableComposable
@Composable
internal fun SettingsHint(text: String) {
    val colors = GmoTheme.colors
    Text(
        text = text,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = colors.textMuted,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
    )
}
