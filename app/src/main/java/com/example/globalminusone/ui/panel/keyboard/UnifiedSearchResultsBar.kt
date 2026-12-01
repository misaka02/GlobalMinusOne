package com.example.globalminusone.ui.panel.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.IndexedSearchApp
import com.example.globalminusone.data.policy.KeyboardCardColorTokens
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.UnifiedSearchSourceItem
import com.example.globalminusone.data.policy.collectUnifiedSearchSources
import com.example.globalminusone.data.policy.indexUnifiedSources
import com.example.globalminusone.data.policy.matchUnifiedExtras
import com.example.globalminusone.ui.PlatformPinyinProvider
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberUnifiedSearchIndex(): List<IndexedSearchApp<UnifiedSearchSourceItem>> {
    val context = LocalContext.current
    val repository = remember(context) { MinusOneRepository.getInstance(context) }
    val state by repository.state.collectAsState()
    val indexed by produceState<List<IndexedSearchApp<UnifiedSearchSourceItem>>>(
        initialValue = emptyList(),
        key1 = state.pages,
        key2 = state.clipboardHistory,
        key3 = "${state.noteText.hashCode()}|${state.todos.hashCode()}"
    ) {
        value = withContext(Dispatchers.Default) {
            indexUnifiedSources(collectUnifiedSearchSources(state), PlatformPinyinProvider.instance)
        }
    }
    return indexed
}

internal fun dispatchUnifiedSearchResult(
    context: Context,
    item: UnifiedSearchSourceItem,
    openBrowserUrl: (String) -> Unit,
    openFileShortcut: (ComponentItem) -> Unit
) {
    when (item.kind) {
        QuickSearchResultKind.COMMAND,
        QuickSearchResultKind.WEBSITE -> openBrowserUrl(item.payload)
        QuickSearchResultKind.FILE -> item.sourceComponent?.let(openFileShortcut)
        QuickSearchResultKind.CALC,
        QuickSearchResultKind.NOTE,
        QuickSearchResultKind.CLIPBOARD,
        QuickSearchResultKind.TODO -> {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(item.kind.badge, item.payload))
            val feedback = if (item.kind == QuickSearchResultKind.CALC) {
                "已复制计算结果: ${item.payload}"
            } else {
                "已复制${item.kind.badge}内容"
            }
            Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
internal fun UnifiedSearchResultsStrip(
    overlay: KeyboardCandidateOverlayState,
    modifier: Modifier = Modifier
) {
    UnifiedSearchResultsStrip(
        extraResults = overlay.extraResults,
        kbdColors = overlay.kbdColors,
        accentColor = overlay.accentColor,
        onSelect = overlay.onSelectExtraResult,
        modifier = modifier
    )
}

@Composable
internal fun UnifiedSearchResultsStrip(
    extraResults: List<UnifiedSearchSourceItem>,
    kbdColors: KeyboardCardColorTokens,
    accentColor: Color,
    onSelect: (UnifiedSearchSourceItem) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .ownPanelScrollGestures(enabled = true, axis = PanelGestureAxis.Horizontal),
        flingBehavior = rememberPanelFlingBehavior(),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(items = extraResults, key = { it.id }) { entry ->
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .widthIn(min = 68.dp, max = 180.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(kbdColors.chipBg))
                    .border(0.6.dp, Color(kbdColors.chipBorder), RoundedCornerShape(8.dp))
                    .clickable { onSelect(entry) }
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(accentColor.copy(alpha = 0.16f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = entry.kind.badge,
                        color = accentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Text(
                    text = entry.title,
                    color = Color(kbdColors.keyText),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
