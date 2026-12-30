package com.example.globalminusone.ui.panel.tools

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.net.Uri
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.policy.BoundedImageInputStream
import com.example.globalminusone.data.policy.computeBoundedImageSampleSize
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.data.storage.clearTransferStashPersistError
import com.example.globalminusone.system.ClipboardCopyStatus
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.cards.ClipboardTextAccess
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalIsEditMode
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import androidx.compose.foundation.gestures.Orientation
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import java.io.File
import java.io.InputStream
import kotlin.math.roundToInt

private const val STASH_THUMBNAIL_PX = 96
private const val STASH_THUMB_DECODE_MAX_EDGE_PX = STASH_THUMBNAIL_PX * 2
private const val MAX_STASH_THUMB_CACHE_BYTES = 2 * 1024 * 1024

@Composable
internal fun TransferStashCardContent(clipboardAccess: ClipboardTextAccess) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope(); val hostView = LocalView.current
    val palette = LocalCardColors.current
    val collapsePanel = LocalPanelActions.current.closePanelForExternalApp
    val items by TransferStashStore.items.collectAsState()
    val burnAfterRead by TransferStashStore.burnAfterRead.collectAsState()
    val autoExpireDays by TransferStashStore.autoExpireDays.collectAsState()
    val persistError by TransferStashStore.lastPersistError.collectAsState()

    LaunchedEffect(persistError) {
        persistError?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            clearTransferStashPersistError()
        }
    }

    LaunchedEffect(context, autoExpireDays) {
        withContext(Dispatchers.IO) { TransferStashStore.ensureLoaded(context) }
        while (autoExpireDays > 0) {
            kotlinx.coroutines.delay(60L * 60_000L)
            withContext(Dispatchers.IO) { TransferStashStore.pruneExpiredIfNeeded(context) }
        }
    }
    var confirmClearUnpinned by remember { mutableStateOf(false) }
    var pendingDeletePinned by remember { mutableStateOf<TransferStashItem?>(null) }
    val unpinnedCount = remember(items) { items.count { !it.pinned } }

    Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StashHeaderActions(
            burnAfterRead = burnAfterRead, autoExpireDays = autoExpireDays,
            hasItems = unpinnedCount > 0, accent = palette.accent, textPrimary = palette.textPrimary,
            onGrabClipboard = { grabClipboardIntoStash(context, clipboardAccess, scope) },
            onToggleBurn = { TransferStashStore.setBurnAfterRead(context, !burnAfterRead) },
            onCycleExpire = { TransferStashStore.setAutoExpireDays(context, nextExpireDays(autoExpireDays)) },
            onClear = { confirmClearUnpinned = true }
        )
        if (items.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = "可通过系统分享、剪贴板/识屏「暂存」收录内容；点按复制或长按拖拽跨应用",
                    color = palette.textSecondary, fontSize = 11.sp, textAlign = TextAlign.Center
                )
            }
        } else {
            val stashListState = rememberLazyListState()
            LazyColumn(
                state = stashListState,
                userScrollEnabled = true,
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .ownPanelScrollGestures(
                        enabled = true,
                        axis = PanelGestureAxis.Vertical,
                        canScrollVertically = { dy ->
                            if (dy < 0f) stashListState.canScrollForward else stashListState.canScrollBackward
                        }
                    ),
                flingBehavior = rememberPanelFlingBehavior(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                items(items, key = { it.id }) { entry ->
                    TransferStashRow(
                        entry = entry, accent = palette.accent,
                        textPrimary = palette.textPrimary, textSecondary = palette.textSecondary,
                        onUse = { dispatchStashEntry(context, entry, clipboardAccess) },
                        onLongPressDrag = { startStashCrossAppDrag(hostView, context, entry, collapsePanel) },
                        onPin = { TransferStashStore.togglePin(context, entry.id) },
                        onDelete = {
                            if (entry.pinned) pendingDeletePinned = entry
                            else TransferStashStore.remove(context, entry.id)
                        }
                    )
                }
            }
        }
    }
    if (confirmClearUnpinned) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "清空未置顶中转站条目？",
                message = "将删除 $unpinnedCount 条未置顶内容，已钉住的条目会保留。",
                confirmLabel = "确认清空",
                destructive = true,
                onConfirm = { TransferStashStore.clearUnpinned(context) }
            ),
            onDismiss = { confirmClearUnpinned = false }
        )
    }
    pendingDeletePinned?.let { target ->
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "移除已置顶中转站条目？",
                message = "「${target.title.take(60)}」处于已钉住状态，确定要移除吗？",
                confirmLabel = "确认移除",
                destructive = true,
                onConfirm = { TransferStashStore.remove(context, target.id) }
            ),
            onDismiss = { pendingDeletePinned = null }
        )
    }
}

private fun grabClipboardIntoStash(context: Context, clipboardAccess: ClipboardTextAccess, scope: CoroutineScope) {
    val txt = clipboardAccess.readCurrentClipboardText()?.trim().orEmpty()
    if (txt.isEmpty()) { Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show(); return }
    scope.launch {
        val msg = when (withContext(Dispatchers.IO) { addTextToStashWithResult(context, txt) }) {
            StashWriteOutcome.SAVED -> "已收入临时中转站"
            StashWriteOutcome.REJECTED_FULL -> "中转站已满（30 条均已置顶）"
            StashWriteOutcome.PERSIST_FAILED -> "中转站落盘失败，请检查存储空间"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}

private fun nextExpireDays(current: Int): Int = when (current) {
    7 -> 30
    30 -> 0
    0 -> 1
    1 -> 3
    else -> 7
}

private class StashCapsuleDragShadowBuilder(
    label: String,
    density: Float
) : View.DragShadowBuilder() {
    private val widthPx = (164f * density).roundToInt().coerceAtLeast(120)
    private val heightPx = (40f * density).roundToInt().coerceAtLeast(36)
    private val radius = heightPx / 2f
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6222831.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = 0x99FFFFFF.toInt()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 12f * density
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF(1f, 1f, widthPx - 1f, heightPx - 1f)
    private val clippedLabel = if (label.length > 12) "${label.take(11)}…" else label
    private val textY = heightPx / 2f - (textPaint.descent() + textPaint.ascent()) / 2f

    override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
        outShadowSize.set(widthPx, heightPx)
        outShadowTouchPoint.set(widthPx / 2, heightPx / 2)
    }

    override fun onDrawShadow(canvas: Canvas) {
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
        canvas.drawText(clippedLabel, widthPx / 2f, textY, textPaint)
    }
}

private fun startStashCrossAppDrag(
    view: View,
    context: Context,
    entry: TransferStashItem,
    collapsePanel: (() -> Unit)?
) {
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
    val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
    val shadow = StashCapsuleDragShadowBuilder(entry.title.ifBlank { "中转站条目" }, density)
    val started = try {
        view.startDragAndDrop(clipData, shadow, null, flags)
    } catch (_: IllegalStateException) {
        false
    } catch (_: SecurityException) {
        false
    }
    if (started) {
        collapsePanel?.invoke()
    } else {
        Toast.makeText(context, "当前悬浮窗环境不支持跨应用拖拽，请点按复制或分享", Toast.LENGTH_SHORT).show()
    }
}

internal fun dispatchStashTextCopyStatus(
    copyAction: () -> ClipboardCopyStatus,
    onFull: () -> Unit,
    onTruncated: () -> Unit,
    onFailed: () -> Unit
): ClipboardCopyStatus {
    val status = copyAction()
    when (status) {
        ClipboardCopyStatus.FULL -> onFull()
        ClipboardCopyStatus.PARTIAL_TRUNCATED -> onTruncated()
        ClipboardCopyStatus.FAILED -> onFailed()
    }
    return status
}

private fun dispatchStashEntry(
    context: Context,
    entry: TransferStashItem,
    clipboardAccess: ClipboardTextAccess
) {
    if (entry.kind == TransferStashKind.TEXT) {
        dispatchStashTextCopyStatus(
            copyAction = { clipboardAccess.copyToClipboardStatus(entry.title, entry.textPayload) },
            onFull = {
                Toast.makeText(context, "已复制并准备粘贴", Toast.LENGTH_SHORT).show()
                TransferStashStore.consumeAfterUse(context, entry.id)
            },
            onTruncated = {
                Toast.makeText(context, "内容超长已截断复制，原条目已保留（未阅后即焚）", Toast.LENGTH_LONG).show()
            },
            onFailed = {
                Toast.makeText(context, "复制失败，请检查剪贴板权限", Toast.LENGTH_SHORT).show()
            }
        )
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
    autoExpireDays: Int,
    hasItems: Boolean,
    accent: Color,
    textPrimary: Color,
    onGrabClipboard: () -> Unit,
    onToggleBurn: () -> Unit,
    onCycleExpire: () -> Unit,
    onClear: () -> Unit
) {
    val headerScroll = rememberScrollState()
    val isEditMode = LocalIsEditMode.current
    val canScrollHeader = shouldEnableChildHorizontalScroll(!isEditMode, headerScroll.maxValue)
    Row(
        modifier = Modifier.fillMaxWidth()
            .ownPanelScrollGestures(enabled = canScrollHeader, axis = PanelGestureAxis.Horizontal)
            .horizontalScroll(
                headerScroll,
                enabled = canScrollHeader,
                flingBehavior = rememberPanelFlingBehavior(Orientation.Horizontal)
            ),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        StashChip("收剪贴板", accent.copy(alpha = 0.16f), accent, onGrabClipboard)
        StashChip(
            label = if (burnAfterRead) "文本即焚:开" else "文本即焚:关",
            bg = if (burnAfterRead) accent.copy(alpha = 0.22f) else textPrimary.copy(alpha = 0.08f),
            fg = if (burnAfterRead) accent else textPrimary,
            onClick = onToggleBurn
        )
        StashChip(
            label = if (autoExpireDays > 0) "${autoExpireDays}天清理" else "不自动清",
            bg = textPrimary.copy(alpha = 0.08f),
            fg = textPrimary,
            onClick = onCycleExpire
        )
        if (hasItems) StashChip("清未置顶", textPrimary.copy(alpha = 0.08f), textPrimary, onClear)
    }
}

@Composable
private fun StashChip(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.heightIn(min = 40.dp).widthIn(min = 40.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label, color = fg, fontSize = 10.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

private data class CachedStashThumb(val bitmap: Bitmap, val imageBitmap: ImageBitmap)

private val stashThumbCache = object : android.util.LruCache<String, CachedStashThumb>(MAX_STASH_THUMB_CACHE_BYTES) {
    override fun sizeOf(key: String, value: CachedStashThumb): Int =
        value.bitmap.allocationByteCount.coerceAtLeast(1)
}

private val stashDropListenerRegistered: Boolean by lazy {
    com.example.globalminusone.data.storage.TransferStashStore.registerDropListener { ids ->
        evictTransferStashThumbnails(ids)
    }
    true
}

internal fun trimTransferStashThumbCache(clearAll: Boolean) {
    if (clearAll) {
        stashThumbCache.evictAll()
    } else {
        stashThumbCache.trimToSize((stashThumbCache.maxSize() / 2).coerceAtLeast(1))
    }
}

internal fun evictTransferStashThumbnails(droppedIds: Set<String>) {
    if (droppedIds.isEmpty()) return
    val keys = stashThumbCache.snapshot().keys
    keys.forEach { key ->
        val id = key.substringBefore(':')
        if (id in droppedIds) stashThumbCache.remove(key)
    }
}

@Composable
private fun rememberStashThumbnail(entry: TransferStashItem): ImageBitmap? {
    stashDropListenerRegistered
    val context = LocalContext.current
    val isImage = entry.kind == TransferStashKind.URI && (
        entry.mimeType.startsWith("image/", ignoreCase = true) ||
            entry.title.endsWith(".png", true) || entry.title.endsWith(".jpg", true) ||
            entry.title.endsWith(".jpeg", true) || entry.title.endsWith(".webp", true)
        )
    val cacheKey = "${entry.id}:${entry.localCachePath}:${entry.uriString}:$STASH_THUMBNAIL_PX"
    val thumb by produceState<ImageBitmap?>(initialValue = stashThumbCache.get(cacheKey)?.imageBitmap, cacheKey) {
        if (!isImage) {
            value = null
            return@produceState
        }
        val cached = stashThumbCache.get(cacheKey)
        if (cached != null) {
            value = cached.imageBitmap
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) { decodeSampledThumbnail(context, entry) }
        val wrapped = decoded?.let { bmp ->
            runCatchingCancellable { CachedStashThumb(bmp, bmp.asImageBitmap()) }.getOrNull()
        }
        if (wrapped != null) stashThumbCache.put(cacheKey, wrapped)
        value = wrapped?.imageBitmap
    }
    return thumb
}

private fun decodeSampledThumbnail(context: Context, entry: TransferStashItem): Bitmap? = runCatchingCancellable {
    fun openSource(): InputStream? {
        val local = entry.localCachePath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        if (local != null) return BoundedImageInputStream(local.inputStream())
        val uri = runCatching { Uri.parse(entry.uriString) }.getOrNull() ?: return null
        return context.contentResolver.openInputStream(uri)?.let { BoundedImageInputStream(it) }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openSource()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return@runCatchingCancellable null
    val sample = computeBoundedImageSampleSize(bounds.outWidth, bounds.outHeight, STASH_THUMB_DECODE_MAX_EDGE_PX)
        ?: return@runCatchingCancellable null
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    openSource()?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
}.getOrNull()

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
    val thumbnail = rememberStashThumbnail(entry)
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
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = entry.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(5.dp))
            )
        } else {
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
        }
        Text(
            text = entry.title,
            color = textPrimary,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TransferStashRowActions(entry.pinned, accent, textSecondary, onPin, onDelete)
    }
}

@Composable
private fun TransferStashRowActions(
    pinned: Boolean,
    accent: Color,
    textSecondary: Color,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.sizeIn(minWidth = 36.dp, minHeight = 40.dp).clickable(onClick = onPin),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (pinned) "已钉" else "钉住",
                color = if (pinned) accent else textSecondary,
                fontSize = 10.sp,
                modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp)
            )
        }
        Box(
            modifier = Modifier.sizeIn(minWidth = 36.dp, minHeight = 40.dp).clickable(onClick = onDelete),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "移除",
                tint = textSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}
