package com.example.globalminusone.ui.panel.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.FileAccessActivity
import com.example.globalminusone.data.policy.formatMarkdownQuickEntry
import com.example.globalminusone.data.policy.resolveBoundMarkdownLabel
import com.example.globalminusone.data.policy.shouldPrefixLeadingNewline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.NonReadableChannelException
import java.nio.channels.NonWritableChannelException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_MARKDOWN_FILE_BYTES = 4L * 1024L * 1024L

internal suspend fun appendNoteToMarkdownUri(
    context: Context,
    uriString: String,
    rawNote: String,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
): Result<Unit> = withContext(ioDispatcher) {
    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
    val formatted = formatMarkdownQuickEntry(rawNote, stamp)
    if (formatted.isEmpty()) return@withContext Result.failure(IllegalArgumentException("便签内容为空"))
    val uri = runCatching { Uri.parse(uriString) }.getOrNull()
        ?: return@withContext Result.failure(IllegalArgumentException("Markdown 文件地址无效"))
    runMarkdownIo {
        try {
            writeAppendViaReadWriteChannel(context, uri, formatted)
        } catch (_: UnsupportedOperationException) {
            writeAppendViaAppendStream(context, uri, formatted)
        }
    }
}

private inline fun runMarkdownIo(block: () -> Unit): Result<Unit> = try {
    block()
    Result.success(Unit)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (e: IOException) {
    Result.failure(e)
} catch (e: SecurityException) {
    Result.failure(IllegalStateException("缺少该文件的写入权限，请重新绑定并授权", e))
} catch (e: IllegalArgumentException) {
    Result.failure(e)
} catch (e: IllegalStateException) {
    Result.failure(e)
} catch (e: NonReadableChannelException) {
    Result.failure(IOException("无法读取 Markdown 文件通道", e))
} catch (e: NonWritableChannelException) {
    Result.failure(IOException("Markdown 文件通道不可写", e))
}

private fun writeAppendViaReadWriteChannel(context: Context, uri: Uri, entry: String) {
    val lastByte = readTailByte(context, uri)
    val needsNewline = shouldPrefixLeadingNewline(lastByte)
    val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
        ?: throw IOException("无法打开目标 Markdown 文件")
    pfd.use { descriptor ->
        val channel = FileOutputStream(descriptor.fileDescriptor).channel
        val size = channel.size()
        require(size <= MAX_MARKDOWN_FILE_BYTES) { "目标 Markdown 文件超过 4 MB 安全上限" }
        val payload = if (size > 0L && needsNewline && !entry.startsWith("\n")) "\n$entry" else entry
        channel.position(size)
        val bytes = ByteBuffer.wrap(payload.toByteArray(Charsets.UTF_8))
        while (bytes.hasRemaining()) channel.write(bytes)
        channel.force(true)
    }
}

private fun readTailByte(context: Context, uri: Uri): Int? =
    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
        val channel = FileInputStream(pfd.fileDescriptor).channel
        val len = channel.size()
        require(len <= MAX_MARKDOWN_FILE_BYTES) { "目标 Markdown 文件超过 4 MB 安全上限" }
        if (len <= 0L) return@use null
        val buf = ByteBuffer.allocate(1)
        if (channel.read(buf, len - 1L) == 1) buf.get(0).toInt() and 0xFF else null
    }

private fun writeAppendViaAppendStream(context: Context, uri: Uri, entry: String) {
    val lastByte = readTailByte(context, uri)
    val payload = if (shouldPrefixLeadingNewline(lastByte) && !entry.startsWith("\n")) "\n$entry" else entry
    val pfd = context.contentResolver.openFileDescriptor(uri, "wa") ?: throw IOException("无法写入目标 Markdown 文件")
    pfd.use { descriptor ->
        FileOutputStream(descriptor.fileDescriptor).use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }
}

internal fun launchNoteMarkdownPicker(context: Context, pageId: String, componentId: String) {
    val intent = Intent(context, FileAccessActivity::class.java).apply {
        action = FileAccessActivity.ACTION_PICK_NOTE_MARKDOWN
        putExtra(FileAccessActivity.EXTRA_PAGE_ID, pageId)
        putExtra(FileAccessActivity.EXTRA_COMPONENT_ID, componentId)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

@Composable
internal fun NoteMarkdownBindingSection(
    pageId: String,
    componentId: String,
    pendingDraft: Boolean,
    boundUri: String,
    boundSubtitle: String,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onClearBinding: () -> Unit
) {
    val context = LocalContext.current
    val boundLabel = resolveBoundMarkdownLabel(boundUri, boundSubtitle)
    val isBound = boundLabel.isNotEmpty()
    val statusText = if (isBound) "已绑定：$boundLabel" else "未绑定 .md 文件（可选，追加至 Obsidian/Logseq 笔记）"
    val statusColor = if (isBound) textPrimary else textSecondary
    val pickText = if (isBound) "更换" else "选择 .md"
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = "绑定本地 Markdown 速记", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = statusText,
                color = statusColor,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isBound) {
                TextButton(onClick = onClearBinding, modifier = Modifier.height(30.dp)) {
                    Text("解绑", fontSize = 11.sp, color = textSecondary)
                }
            }
            FilledTonalButton(
                onClick = { onPickMarkdownClick(context, pendingDraft, pageId, componentId) },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(30.dp),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = track, contentColor = accent)
            ) {
                Text(pickText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun onPickMarkdownClick(context: Context, pendingDraft: Boolean, pageId: String, componentId: String) {
    if (pendingDraft) {
        Toast.makeText(context, "请先保存卡片再绑定本地 .md 文件", Toast.LENGTH_SHORT).show()
    } else {
        launchNoteMarkdownPicker(context, pageId, componentId)
    }
}
