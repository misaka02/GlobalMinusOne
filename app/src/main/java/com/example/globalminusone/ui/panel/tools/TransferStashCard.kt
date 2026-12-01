package com.example.globalminusone.ui.panel.tools

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.ClipboardTextAccess
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior

@Composable
internal fun TransferStashCardContent(clipboardAccess: ClipboardTextAccess) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val palette = LocalCardColors.current
    val items by TransferStashStore.items.collectAsState()
    val burnAfterRead by TransferStashStore.burnAfterRead.collectAsState()

    LaunchedEffect(context) { TransferStashStore.ensureLoaded(context) }

    Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StashHeaderActions(
            burnAfterRead = burnAfterRead,
            hasItems = items.isNotEmpty(),
            accent = palette.accent,
            textPrimary = palette.textPrimary,
            onGrabClipboard = {
                val txt = clipboardAccess.readCurrentClipboardText()?.trim().orEmpty()
                if (txt.isEmpty()) Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                else {
                    TransferStashStore.addText(context, txt)
                    Toast.makeText(context, "已收入临时中转站", Toast.LENGTH_SHORT).show()
                }
            },
            onToggleBurn = { TransferStashStore.setBurnAfterRead(context, !burnAfterRead) },
            onClear = { TransferStashStore.clearUnpinned(context) }
        )
        if (items.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = "可通过系统分享、剪贴板/识屏「暂存」收录内容；点按复制或长按拖拽跨应用",
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .ownPanelScrollGestures(enabled = true, axis = PanelGestureAxis.Vertical),
                flingBehavior = rememberPanelFlingBehavior(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                items(items, key = { it.id }) { entry ->
                    TransferStashRow(
                        entry = entry,
                        accent = palette.accent,
                        textPrimary = palette.textPrimary,
                        textSecondary = palette.textSecondary,
                        onUse = { dispatchStashEntry(context, entry, clipboardAccess) },
                        onLongPressDrag = { startStashCrossAppDrag(hostView, context, entry) },
                        onPin = { TransferStashStore.togglePin(context, entry.id) },
                        onDelete = { TransferStashStore.remove(context, entry.id) }
                    )
                }
            }
        }
    }
}

private fun startStashCrossAppDrag(view: View, context: Context, entry: TransferStashItem) {
    val clipData: ClipData
    val flags: Int
    if (entry.kind == TransferStashKind.TEXT) {
        clipData = ClipData.newPlainText(entry.title.ifBlank { "中转站文本" }, entry.textPayload)
        flags = View.DRAG_FLAG_GLOBAL
    } else {
        val uri = runCatching { Uri.parse(entry.uriString) }.getOrNull() ?: return
        clipData = ClipData.newUri(context.contentResolver, entry.title.ifBlank { "中转站文件" }, uri)
        flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
    }
    val started = try {
        view.startDragAndDrop(clipData, View.DragShadowBuilder(view), null, flags)
    } catch (_: IllegalStateException) {
        false
    } catch (_: SecurityException) {
        false
    }
    if (!started) {
        Toast.makeText(context, "当前悬浮窗环境不支持跨应用拖拽，请点按复制或分享", Toast.LENGTH_SHORT).show()
    }
}

private fun dispatchStashEntry(
    context: Context,
    entry: TransferStashItem,
    clipboardAccess: ClipboardTextAccess
) {
    if (entry.kind == TransferStashKind.TEXT) {
        clipboardAccess.copyToClipboard(entry.title, entry.textPayload)
        Toast.makeText(context, "已复制并准备粘贴", Toast.LENGTH_SHORT).show()
        TransferStashStore.consumeAfterUse(context, entry.id)
        return
    }
    val uri = runCatching { Uri.parse(entry.uriString) }.getOrNull() ?: return
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = entry.mimeType.ifBlank { "*/*" }
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "转发或打开「${entry.title}」")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (!runCatching { context.startActivity(chooser); true }.getOrDefault(false)) {
        Toast.makeText(context, "无法分享此资源，可能原应用权限已过期", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun StashHeaderActions(
    burnAfterRead: Boolean,
    hasItems: Boolean,
    accent: Color,
    textPrimary: Color,
    onGrabClipboard: () -> Unit,
    onToggleBurn: () -> Unit,
    onClear: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        StashChip("收剪贴板", accent.copy(alpha = 0.16f), accent, onGrabClipboard)
        StashChip(
            label = if (burnAfterRead) "阅后即焚:开" else "阅后即焚:关",
            bg = if (burnAfterRead) accent.copy(alpha = 0.22f) else textPrimary.copy(alpha = 0.08f),
            fg = if (burnAfterRead) accent else textPrimary,
            onClick = onToggleBurn
        )
        if (hasItems) StashChip("清未置顶", textPrimary.copy(alpha = 0.08f), textPrimary, onClear)
    }
}

@Composable
private fun StashChip(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Text(
        text = label,
        color = fg,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TransferStashRow(
    entry: TransferStashItem,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onUse: () -> Unit,
    onLongPressDrag: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(textPrimary.copy(alpha = 0.07f))
            .border(0.6.dp, textPrimary.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onUse, onLongClick = onLongPressDrag)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = if (entry.kind == TransferStashKind.URI) "文件" else "文本",
            color = accent,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(accent.copy(alpha = 0.15f))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
        Text(
            text = entry.title,
            color = textPrimary,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = if (entry.pinned) "已钉" else "钉住",
            color = if (entry.pinned) accent else textSecondary,
            fontSize = 10.sp,
            modifier = Modifier.clickable(onClick = onPin).padding(horizontal = 3.dp, vertical = 2.dp)
        )
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "移除",
            tint = textSecondary,
            modifier = Modifier.size(15.dp).clickable(onClick = onDelete)
        )
    }
}
