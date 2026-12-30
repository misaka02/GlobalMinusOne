package com.example.globalminusone.ui.panel.cards

import androidx.compose.foundation.clickable
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.editor.reserveHoldWhileFocused
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import com.example.globalminusone.ui.AppIcons as Icons
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ClipboardRecord
import kotlinx.coroutines.flow.StateFlow
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.policy.TEXT_LABEL_FONT_SIZE_SP
import com.example.globalminusone.data.policy.TEXT_LABEL_LINE_HEIGHT_SP
import com.example.globalminusone.data.policy.DefaultPresets
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.example.globalminusone.ui.panel.editor.ClipboardClearConfirmationContent
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior

internal fun formatClockForTimeZone(epochMillis: Long, timeZone: TimeZone): Pair<String, String> {
    val instant = Date(epochMillis)
    val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { this.timeZone = timeZone }
    val dateFormat = SimpleDateFormat("M月d日 EEEE", Locale.CHINESE).apply { this.timeZone = timeZone }
    return timeFormat.format(instant) to dateFormat.format(instant)
}

@Composable
internal fun HitokotoCardContent(customMotto: String, expandedState: () -> StateFlow<Boolean>, onMotto: (String) -> Unit) {
    val cardColors = LocalCardColors.current
    var calendar by remember { mutableStateOf(Calendar.getInstance()) }
    val panelExpanded by expandedState().collectAsState()

    LaunchedEffect(panelExpanded) {
        if (!panelExpanded) return@LaunchedEffect
        while (true) {
            calendar = Calendar.getInstance()
            // The UI displays HH:mm: tick at minute boundaries, and stop when hidden.
            delay(60_000L - System.currentTimeMillis().mod(60_000L))
        }
    }

    val timeZoneId = calendar.timeZone.id
    val (timeStr, dateStr) = remember(calendar.timeInMillis, timeZoneId) {
        formatClockForTimeZone(calendar.timeInMillis, calendar.timeZone)
    }

    Row(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(timeStr, color = cardColors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Light,
                fontFamily = FontFamily.SansSerif, lineHeight = 30.sp)
            Text(dateStr, color = cardColors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Row(
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable {
                val pool = DefaultPresets.builtInMottos
                val next = pool.filter { it != customMotto }.randomOrNull() ?: pool.random()
                onMotto(next)
            }.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.FormatQuote, null, tint = cardColors.accent, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(customMotto, color = cardColors.textSecondary, fontSize = 11.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun DebouncedCardTextEffect(
    itemId: String,
    currentText: String,
    lastCommitted: String,
    onCommit: (String) -> Unit
) {
    val latestText by rememberUpdatedState(currentText)
    val latestCommitted by rememberUpdatedState(lastCommitted)
    val latestOnCommit by rememberUpdatedState(onCommit)
    LaunchedEffect(itemId, currentText) {
        if (currentText == lastCommitted) return@LaunchedEffect
        delay(300L)
        if (latestText != latestCommitted) latestOnCommit(latestText)
    }
    DisposableEffect(itemId) {
        onDispose { if (latestText != latestCommitted) latestOnCommit(latestText) }
    }
}

/**
 * Returns true only when external state changed AND the local editor has no uncommitted draft
 * in flight (prevents external refreshes during the 300ms debounce window from overwriting edits).
 */
internal fun shouldSyncExternalCardText(
    incoming: String,
    localText: String,
    lastCommitted: String
): Boolean = localText == lastCommitted && incoming != lastCommitted

@Composable
internal fun NoteCardContent(item: ComponentItem, onTextChanged: (String) -> Unit) {
    val cardColors = LocalCardColors.current
    val isEditMode = LocalIsEditMode.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var noteField by remember(item.id) { mutableStateOf(TextFieldValue(item.textContent, TextRange(item.textContent.length))) }
    var lastCommitted by remember(item.id) { mutableStateOf(item.textContent) }
    LaunchedEffect(item.textContent) {
        if (shouldSyncExternalCardText(item.textContent, noteField.text, lastCommitted)) {
            lastCommitted = item.textContent
            noteField = TextFieldValue(item.textContent, TextRange(item.textContent.length))
        }
    }
    fun flushNote(text: String) {
        if (text != lastCommitted) { lastCommitted = text; onTextChanged(text) }
    }
    DebouncedCardTextEffect(item.id, noteField.text, lastCommitted, ::flushNote)
    var isAppending by remember(item.id) { mutableStateOf(false) }
    val boundMdUri = remember(item.markdownUri, item.intentUri) {
        com.example.globalminusone.data.policy.resolveNoteMarkdownUri(item.markdownUri, item.intentUri) }
    val boundMdLabel = remember(boundMdUri, item.subtitle) {
        com.example.globalminusone.data.policy.resolveBoundMarkdownLabel(boundMdUri, item.subtitle) }
    Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NoteCardTextArea(
            noteField = noteField, isEditMode = isEditMode, inputLocked = isAppending, cardColors = cardColors,
            onFocusAndFieldChange = { if (!isAppending) noteField = it }, onBlurFlush = { flushNote(noteField.text) },
            modifier = Modifier.weight(1f).fillMaxWidth()
        )
        if (boundMdLabel.isNotEmpty()) {
            NoteCardMarkdownAppendBar(boundMdLabel, isAppending, !isEditMode, cardColors.accent, cardColors.textSecondary) {
                val appendedSnapshot = noteField.text
                com.example.globalminusone.ui.panel.tools.triggerNoteMarkdownAppend(
                    context = context, scope = scope, uriString = boundMdUri, boundLabel = boundMdLabel,
                    fileTemplate = item.markdownFileTemplate, entryTemplate = item.markdownEntryTemplate,
                    noteText = appendedSnapshot, isAppending = isAppending, setAppending = { isAppending = it },
                    onCleared = {
                        if (noteField.text == appendedSnapshot) {
                            noteField = TextFieldValue("")
                            flushNote("")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun NoteCardTextArea(
    noteField: TextFieldValue, isEditMode: Boolean, inputLocked: Boolean, cardColors: CardColorPalette,
    onFocusAndFieldChange: (TextFieldValue) -> Unit, onBlurFlush: () -> Unit, modifier: Modifier = Modifier
) {
    val noteScroll = rememberScrollState()
    val scrollEnabled = !isEditMode
    val editable = !isEditMode && !inputLocked
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val tapInteraction = remember { MutableInteractionSource() }
    var isFocused by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier = modifier) {
        val minAreaHeight = maxHeight
        Box(
            modifier = Modifier.fillMaxSize()
                .ownPanelScrollGestures(enabled = scrollEnabled, axis = PanelGestureAxis.Vertical,
                    canScrollVertically = { dy -> if (dy < 0f) noteScroll.canScrollForward else noteScroll.canScrollBackward })
                .reserveHoldWhileFocused(editable && isFocused)
                .verticalScroll(noteScroll, enabled = scrollEnabled, flingBehavior = rememberPanelFlingBehavior())
                .clickable(enabled = editable, interactionSource = tapInteraction, indication = null) {
                    onFocusAndFieldChange(noteField.copy(selection = TextRange(noteField.text.length)))
                    focusRequester.requestFocus(); keyboardController?.show()
                }
        ) {
            BasicTextField(
                value = noteField, onValueChange = onFocusAndFieldChange, enabled = editable,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = minAreaHeight)
                    .focusRequester(focusRequester).onFocusChanged { isFocused = it.isFocused; if (!it.isFocused) onBlurFlush() },
                textStyle = TextStyle(color = cardColors.textPrimary, fontSize = 12.sp, lineHeight = 16.sp),
                cursorBrush = SolidColor(cardColors.accent),
                decorationBox = { inner ->
                    if (noteField.text.isEmpty()) Text("点击可输入便签...", color = cardColors.textPlaceholder, fontSize = 12.sp)
                    inner()
                }
            )
        }
    }
}

@Composable
private fun NoteCardMarkdownAppendBar(
    boundLabel: String, appending: Boolean, enabled: Boolean,
    accent: androidx.compose.ui.graphics.Color, textSecondary: androidx.compose.ui.graphics.Color, onAppend: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "MD · $boundLabel",
            color = textSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onAppend,
            enabled = enabled && !appending,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            modifier = Modifier.height(24.dp)
        ) {
            Text(if (appending) "写入中" else "追加", color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun TextLabelCardContent(item: ComponentItem, onTextChanged: (String) -> Unit) {
    val cardColors = LocalCardColors.current
    val isEditMode = LocalIsEditMode.current
    var textContent by remember(item.id) { mutableStateOf(item.textContent) }
    var lastCommitted by remember(item.id) { mutableStateOf(item.textContent) }
    LaunchedEffect(item.textContent) {
        if (shouldSyncExternalCardText(item.textContent, textContent, lastCommitted)) {
            lastCommitted = item.textContent
            textContent = item.textContent
        }
    }
    fun flushLabel(text: String) {
        if (text != lastCommitted) { lastCommitted = text; onTextChanged(text) }
    }
    DebouncedCardTextEffect(item.id, textContent, lastCommitted, ::flushLabel)

    Box(modifier = Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.CenterStart) {
        BasicTextField(
            value = textContent, onValueChange = { textContent = it }, enabled = !isEditMode,
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) flushLabel(textContent) },
            textStyle = TextStyle(color = cardColors.textPrimary, fontSize = TEXT_LABEL_FONT_SIZE_SP.sp,
                lineHeight = TEXT_LABEL_LINE_HEIGHT_SP.sp, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(cardColors.accent),
            decorationBox = { inner ->
                if (textContent.isEmpty()) {
                    Text("点击编辑文字...", color = cardColors.textPlaceholder,
                        fontSize = TEXT_LABEL_FONT_SIZE_SP.sp, lineHeight = TEXT_LABEL_LINE_HEIGHT_SP.sp)
                }
                inner()
            }
        )
    }
}

@Composable
internal fun ClipboardCardContent(records: List<ClipboardRecord>, history: ClipboardHistoryActions, clipboard: ClipboardTextAccess) {
    var clearRequest by remember { mutableStateOf<Set<String>?>(null) }
    var pendingDeletePinned by remember { mutableStateOf<ClipboardRecord?>(null) }
    clearRequest?.let { expected -> ClipboardClearConfirmationContent(expected, history) { clearRequest = null } }
    pendingDeletePinned?.let { target ->
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除置顶剪贴板记录？",
                message = "「${target.text.take(60)}」已置顶，删除后无法恢复。",
                confirmLabel = "确认删除",
                destructive = true,
                onConfirm = { history.deleteClipboardRecord(target.id) }
            ),
            onDismiss = { pendingDeletePinned = null }
        )
    }
    val cardColors = LocalCardColors.current
    val isEditMode = LocalIsEditMode.current
    val listState = rememberLazyListState()
    val scrollEnabled = !isEditMode
    val visibleRecords = remember(records) { records.take(5) }
    val hasUnpinnedRecords = remember(records) { records.any { !it.pinned } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "剪贴板",
                color = cardColors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row {
                FilledTonalButton(
                    onClick = {
                        recordCurrentClipboard(history, clipboard)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.height(24.dp)
                ) {
                    Text(text = "抓取", fontSize = 10.sp)
                }
                Spacer(modifier = Modifier.width(4.dp))
                TextButton(
                    onClick = { clearRequest = history.currentRecords.filterNot { it.pinned }.map { it.id }.toSet() },
                    enabled = hasUnpinnedRecords,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    modifier = Modifier.height(24.dp)
                ) {
                    Text(text = "清空", color = cardColors.textSecondary, fontSize = 10.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        if (records.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无剪贴板历史",
                    color = cardColors.textPlaceholder,
                    fontSize = 11.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                userScrollEnabled = scrollEnabled,
                flingBehavior = rememberPanelFlingBehavior(),
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .ownPanelScrollGestures(
                        enabled = scrollEnabled,
                        canScrollVertically = { dy -> if (dy < 0f) listState.canScrollForward else listState.canScrollBackward },
                        axis = PanelGestureAxis.Vertical
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(visibleRecords, key = { it.id }) { record ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { clipboard.copyToClipboard("剪贴板", record.text) },
                        shape = RoundedCornerShape(6.dp),
                        color = if (record.pinned) cardColors.accent.copy(alpha = 0.15f) else cardColors.iconBackground
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = record.text,
                                color = cardColors.textPrimary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val rowContext = androidx.compose.ui.platform.LocalContext.current
                            IconButton(
                                onClick = {
                                    val added = com.example.globalminusone.data.storage.TransferStashStore
                                        .addText(rowContext, record.text)
                                    val msg = if (added) "已推入中转站" else "中转站已满（30 条均已置顶）"
                                    android.widget.Toast.makeText(rowContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = "推入中转站",
                                    tint = cardColors.textSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            IconButton(
                                onClick = { history.togglePinClipboard(record.id) },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = "置顶",
                                    tint = if (record.pinned) cardColors.accent else cardColors.textSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (record.pinned) pendingDeletePinned = record
                                    else history.deleteClipboardRecord(record.id)
                                },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "删除此条记录",
                                    tint = cardColors.textSecondary.copy(alpha = 0.75f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NotificationCountContent(context: android.content.Context, expandedState: () -> StateFlow<Boolean>) {
    val statistics = remember(context) { com.example.globalminusone.data.ActivityStatisticsStore.get(context) }
    val counts by statistics.counts.collectAsState()
    val statsVisible by expandedState().collectAsState()
    LaunchedEffect(statistics, statsVisible) {
        if (!statsVisible) return@LaunchedEffect
        while (true) {
            statistics.refreshIfStale()
            kotlinx.coroutines.delay(30_000L)
        }
    }
    StatCountComponent("${counts.notifications}", "今日通知·已选应用", Icons.Rounded.Notifications)
}

@Composable
internal fun UnlockCountContent(context: android.content.Context, expandedState: () -> StateFlow<Boolean>) {
    val statistics = remember(context) { com.example.globalminusone.data.ActivityStatisticsStore.get(context) }
    val counts by statistics.counts.collectAsState()
    val statsVisible by expandedState().collectAsState()
    LaunchedEffect(statistics, statsVisible) {
        if (!statsVisible) return@LaunchedEffect
        while (true) {
            statistics.refreshIfStale()
            kotlinx.coroutines.delay(30_000L)
        }
    }
    StatCountComponent("${counts.unlocks}", "今日解锁·服务期间", Icons.Rounded.Lock)
}
