package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserPreview
import com.example.globalminusone.system.file.FileBrowserIo
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoCheckbox
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.shared.resolveCompactRowMinHeightDp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun FileEntryRow(
    entry: BrowserEntry,
    compact: Boolean = false,
    canModify: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onAction: (String) -> Unit,
    onMeasuredHeight: ((Int) -> Unit)? = null,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    val rowBg = if (selectionMode && isSelected) gmo.accentSoft else Color.Transparent
    val rowMinHeight = resolveCompactRowMinHeightDp(compact, LocalDensity.current.fontScale).dp
    val dividerStart = if (compact) 46.dp else 50.dp
    val menuSize = if (compact) 34.dp else 38.dp
    val rowClick = if (selectionMode) onToggle else onClick
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = rowMinHeight)
                .onSizeChanged { onMeasuredHeight?.invoke(it.height) }
                .background(rowBg)
                .combinedClickable(onClick = rowClick, onLongClick = { onAction("select") })
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FileEntryLeading(entry, compact, selectionMode, isSelected, onToggle)
            Spacer(Modifier.width(8.dp))
            FileEntryTextColumn(entry, compact, canModify, Modifier.weight(1f))
            if (!selectionMode) {
                IconButton(onClick = { onAction("menu") }, modifier = Modifier.size(menuSize)) {
                    Icon(Icons.MoreVert, "${entry.name} 的操作", Modifier.size(17.dp), tint = gmo.textSecondary)
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = dividerStart), color = gmo.hairline)
    }
}

@Composable
private fun FileEntryLeading(
    entry: BrowserEntry,
    compact: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit
) {
    Box(Modifier.size(if (compact) 32.dp else 36.dp), contentAlignment = Alignment.Center) {
        if (selectionMode) GmoCheckbox(isSelected, { onToggle() }, enabled = entry.blockedReason == null)
        else FileWorkspaceEntryGlyph(entry, compact = compact)
    }
}

private fun entryExtensionBadge(entry: BrowserEntry): String? =
    if (!entry.isDirectory && '.' in entry.name) {
        entry.name.substringAfterLast('.').uppercase(Locale.ROOT).take(4).takeIf { it.isNotEmpty() }
    } else null

private fun entrySubtitle(entry: BrowserEntry, canModify: Boolean): String {
    if (entry.blockedReason != null) return entry.blockedReason
    val sizeOrDir = if (entry.isDirectory) "文件夹" else formatFileSize(entry.size)
    val permBadge = if (canModify) "读写" else "只读"
    return listOfNotNull(sizeOrDir, formatFileDate(entry.modified), permBadge).joinToString(" · ")
}

@Composable
private fun FileEntryTextColumn(
    entry: BrowserEntry,
    compact: Boolean,
    canModify: Boolean,
    modifier: Modifier
) {
    val gmo = GmoTheme.colors
    val extBadge = entryExtensionBadge(entry)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                entry.name,
                color = gmo.textPrimary,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal
            )
            if (extBadge != null) {
                Surface(shape = RoundedCornerShape(4.dp), color = gmo.surfaceControl) {
                    Text(
                        text = extBadge,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = gmo.textSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
        Text(
            entrySubtitle(entry, canModify),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 10.5.sp,
            color = gmo.textSecondary
        )
    }
}

@Composable
internal fun BrowserMessage(text: String, loading: Boolean = false, action: String? = null, onAction: () -> Unit = {}) {
    val gmo = GmoTheme.colors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (loading) CircularProgressIndicator(Modifier.size(32.dp), color = gmo.accent)
            Text(text, color = gmo.textSecondary)
            if (action != null) GmoTextButton(onClick = onAction, contentColor = gmo.accentText) { Text(action) }
        }
    }
}

@Composable
internal fun FilePreviewContent(
    entry: BrowserEntry,
    preview: BrowserPreview?,
    loading: Boolean,
    error: String?,
    io: FileBrowserIo,
    active: Boolean,
    onCancel: () -> Unit,
    compact: Boolean = false
) {
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxSize()) {
        if (!compact) {
            Text(
                listOfNotNull(formatFileSize(entry.size), formatFileDate(entry.modified)).joinToString(" · "),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                style = GmoTypography.hint,
                color = gmo.textSecondary
            )
            HorizontalDivider(color = gmo.hairline)
        }
        when {
            !active -> Unit
            loading -> BrowserMessage("正在读取预览…", true, "取消预览", onCancel)
            preview is BrowserPreview.Pdf -> PdfFilePreview(preview, io)
            preview is BrowserPreview.Media -> MediaFilePreview(preview)
            preview is BrowserPreview.Summary -> {
                SelectionContainer(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .ownPanelScrollGestures(true)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    Text(preview.content, color = gmo.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
            }
            error != null -> BrowserMessage(error)
            preview is BrowserPreview.Image -> ImagePreviewDisposableHost(
                preview = preview,
                title = entry.name,
                gif = entry.name.endsWith(".gif", true) || entry.mimeType == "image/gif"
            )
            preview is BrowserPreview.Text -> {
                val banner = if (preview.truncated) {
                    "${preview.encoding} · 仅预览前 256 KB，内容已截断；可打开原文件查看全文"
                } else {
                    "${preview.encoding} 文本预览"
                }
                Text(
                    banner,
                    Modifier.fillMaxWidth().background(gmo.surfaceWell).padding(10.dp),
                    style = GmoTypography.hint,
                    color = gmo.textSecondary
                )
                SelectionContainer(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .ownPanelScrollGestures(true)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    Text(preview.content.ifEmpty { "（空文本文件）" }, color = gmo.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
            }
            else -> BrowserMessage("此类型请使用其他应用打开，也可分享原文件")
        }
    }
}

internal fun formatFileSize(size: Long?): String {
    if (size == null) return "大小未知"
    if (size < 1024) return "$size B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = size.toDouble() / 1024
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
}

internal fun formatFileDate(time: Long?): String? = time?.let {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
}
