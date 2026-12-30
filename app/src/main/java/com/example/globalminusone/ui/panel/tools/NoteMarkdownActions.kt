package com.example.globalminusone.ui.panel.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.policy.formatMarkdownTemplateEntry
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.activityEntryRequestsOrNull
import com.example.globalminusone.data.policy.resolveBoundMarkdownLabel
import com.example.globalminusone.data.policy.resolveMarkdownDailyFileName
import com.example.globalminusone.data.policy.shouldPrefixLeadingNewline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.NonReadableChannelException
import java.nio.channels.NonWritableChannelException
import java.util.Date

private const val MAX_MARKDOWN_FILE_BYTES = 4L * 1024L * 1024L

internal fun triggerNoteMarkdownAppend(
    context: Context,
    scope: CoroutineScope,
    uriString: String,
    boundLabel: String,
    fileTemplate: String,
    entryTemplate: String,
    noteText: String,
    isAppending: Boolean,
    setAppending: (Boolean) -> Unit,
    onCleared: () -> Unit
) {
    if (noteText.isBlank()) {
        Toast.makeText(context, "请先输入便签内容再追加", Toast.LENGTH_SHORT).show()
        return
    }
    if (isAppending) return
    setAppending(true)
    scope.launch {
        val res = try {
            appendNoteToMarkdownUri(context, uriString, noteText, fileTemplate, entryTemplate)
        } finally {
            setAppending(false)
        }
        res.onSuccess { resolvedName ->
            onCleared()
            val label = resolvedName.ifBlank { boundLabel }
            Toast.makeText(context, "已追加至 $label", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            val msg = "追加失败：${err.message ?: "请检查写入权限"}"
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
}

internal suspend fun appendNoteToMarkdownUri(
    context: Context,
    uriString: String,
    rawNote: String,
    fileTemplate: String = "",
    entryTemplate: String = "",
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
): Result<String> = withContext(ioDispatcher) {
    val now = Date()
    val formatted = formatMarkdownTemplateEntry(rawNote, entryTemplate, now)
    if (formatted.isEmpty()) return@withContext Result.failure(IllegalArgumentException("便签内容为空"))
    val boundUri = runCatchingCancellable { Uri.parse(uriString) }.getOrNull()
        ?: return@withContext Result.failure(IllegalArgumentException("Markdown 文件地址无效"))
    runMarkdownIo {
        val (targetUri, resolvedName) = resolveTargetMarkdownDocument(context, boundUri, fileTemplate, now)
        try {
            writeAppendViaReadWriteChannel(context, targetUri, formatted)
        } catch (_: UnsupportedOperationException) {
            writeAppendViaAppendStream(context, targetUri, formatted)
        } catch (_: AppendModeFallbackException) {
            // Fall back to "wa" only when opening/seeking "rw" fails before any byte is written.
            writeAppendViaAppendStream(context, targetUri, formatted)
        }
        resolvedName
    }
}

private class AppendModeFallbackException(cause: Throwable) : IOException(cause)

private inline fun runMarkdownIo(block: () -> String): Result<String> = try {
    Result.success(block())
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

private fun resolveTargetMarkdownDocument(
    context: Context,
    boundUri: Uri,
    fileTemplate: String,
    date: Date
): Pair<Uri, String> {
    if (!DocumentsContract.isTreeUri(boundUri)) return boundUri to ""
    val targetFileName = resolveMarkdownDailyFileName(fileTemplate, date)
    val treeDocId = DocumentsContract.getTreeDocumentId(boundUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(boundUri, treeDocId)
    val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        while (cursor.moveToNext()) {
            if (cursor.getString(1) == targetFileName) {
                val docId = cursor.getString(0)
                return DocumentsContract.buildDocumentUriUsingTree(boundUri, docId) to targetFileName
            }
        }
    }
    val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(boundUri, treeDocId)
    val created = DocumentsContract.createDocument(context.contentResolver, parentDocUri, "text/markdown", targetFileName)
        ?: throw IOException("无法在绑定目录中创建 $targetFileName")
    return created to targetFileName
}

private fun openReadWriteDescriptor(context: Context, uri: Uri): android.os.ParcelFileDescriptor =
    try {
        context.contentResolver.openFileDescriptor(uri, "rw")
            ?: throw IOException("无法打开目标 Markdown 文件")
    } catch (e: IOException) {
        throw AppendModeFallbackException(e)
    }

private fun seekChannelToAppendEnd(channel: java.nio.channels.FileChannel): Long = try {
    channel.size().also { s ->
        if (s <= MAX_MARKDOWN_FILE_BYTES) channel.position(s)
    }
} catch (e: IOException) {
    throw AppendModeFallbackException(e)
}

private fun writeAppendViaReadWriteChannel(context: Context, uri: Uri, entry: String) {
    val (_, lastByte) = readFileLengthAndTailByte(context, uri)
    val needsNewline = shouldPrefixLeadingNewline(lastByte)
    openReadWriteDescriptor(context, uri).use { descriptor ->
        FileOutputStream(descriptor.fileDescriptor).use { out ->
            out.channel.use { channel ->
                val size = seekChannelToAppendEnd(channel)
                val payload = if (size > 0L && needsNewline && !entry.startsWith("\n")) "\n$entry" else entry
                val rawBytes = payload.toByteArray(Charsets.UTF_8)
                require(size + rawBytes.size <= MAX_MARKDOWN_FILE_BYTES) { "目标 Markdown 文件追加后超过 4 MB 安全上限" }
                val bytes = ByteBuffer.wrap(rawBytes)
                while (bytes.hasRemaining()) channel.write(bytes)
                channel.force(true)
            }
        }
    }
}

private fun readFileLengthAndTailByte(context: Context, uri: Uri): Pair<Long, Int?> =
    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
        FileInputStream(pfd.fileDescriptor).use { input ->
            input.channel.use { channel ->
                val len = channel.size()
                require(len <= MAX_MARKDOWN_FILE_BYTES) { "目标 Markdown 文件超过 4 MB 安全上限" }
                if (len <= 0L) return@use 0L to null
                val buf = ByteBuffer.allocate(1)
                val tail = if (channel.read(buf, len - 1L) == 1) buf.get(0).toInt() and 0xFF else null
                len to tail
            }
        }
    } ?: (0L to null)

private fun writeAppendViaAppendStream(context: Context, uri: Uri, entry: String) {
    val (fileSize, lastByte) = readFileLengthAndTailByte(context, uri)
    val payload = if (shouldPrefixLeadingNewline(lastByte) && !entry.startsWith("\n")) "\n$entry" else entry
    val rawBytes = payload.toByteArray(Charsets.UTF_8)
    require(fileSize + rawBytes.size <= MAX_MARKDOWN_FILE_BYTES) { "目标 Markdown 文件追加后超过 4 MB 安全上限" }
    val pfd = context.contentResolver.openFileDescriptor(uri, "wa") ?: throw IOException("无法写入目标 Markdown 文件")
    pfd.use { descriptor ->
        FileOutputStream(descriptor.fileDescriptor).use { out ->
            out.write(rawBytes)
            out.flush()
        }
    }
}

internal fun launchNoteMarkdownPicker(
    context: Context,
    pageId: String,
    componentId: String,
    pickDirectory: Boolean = false
) {
    val launched = context.activityEntryRequestsOrNull()?.openFileAccess(
        FileAccessRequest.PickNoteMarkdown(pageId, componentId, pickDirectory)
    ) == true
    if (!launched) {
        Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun NoteMarkdownBindingSection(
    pageId: String,
    componentId: String,
    pendingDraft: Boolean,
    boundUri: String,
    boundSubtitle: String,
    fileTemplate: String,
    entryTemplate: String,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onFileTemplateChange: (String) -> Unit,
    onEntryTemplateChange: (String) -> Unit,
    onClearBinding: () -> Unit
) {
    val context = LocalContext.current
    val boundLabel = resolveBoundMarkdownLabel(boundUri, boundSubtitle)
    val isBound = boundLabel.isNotEmpty()
    var confirmUnbind by remember(boundUri) { mutableStateOf(false) }
    val statusText = if (isBound) "已绑定：$boundLabel" else "未绑定 .md 文件或日记目录（适配 Obsidian/Logseq）"
    val statusColor = if (isBound) textPrimary else textSecondary
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = "绑定本地 Markdown 速记", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                com.example.globalminusone.ui.shared.GmoTextButton(
                    onClick = { confirmUnbind = true },
                    contentColor = textSecondary
                ) {
                    Text("解绑", fontSize = 11.sp)
                }
            }
            com.example.globalminusone.ui.shared.GmoTonalButton(
                onClick = { onPickMarkdownClick(context, pendingDraft, pageId, componentId, pickDirectory = false) },
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.ACCENT_SOFT,
                shape = RoundedCornerShape(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("选 .md", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            com.example.globalminusone.ui.shared.GmoTonalButton(
                onClick = { onPickMarkdownClick(context, pendingDraft, pageId, componentId, pickDirectory = true) },
                tone = com.example.globalminusone.ui.shared.GmoButtonTone.ACCENT_SOFT,
                shape = RoundedCornerShape(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("选目录", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (isBound) {
            NoteMarkdownTemplateFields(fileTemplate, entryTemplate, onFileTemplateChange, onEntryTemplateChange)
        }
    }
    if (confirmUnbind) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "解除 Markdown 绑定？",
                message = "确定要解除与「$boundLabel」的速记绑定吗？（不会删除本地文件）",
                confirmLabel = "确认解绑",
                destructive = true,
                onConfirm = onClearBinding
            ),
            onDismiss = { confirmUnbind = false }
        )
    }
}

@NonRestartableComposable
@Composable
private fun NoteMarkdownTemplateFields(
    fileTemplate: String,
    entryTemplate: String,
    onFileTemplateChange: (String) -> Unit,
    onEntryTemplateChange: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = fileTemplate,
            onValueChange = onFileTemplateChange,
            label = { Text("目录日记文件名模板（默认 yyyy-MM-dd.md）", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        com.example.globalminusone.ui.shared.GmoTextField(
            value = entryTemplate,
            onValueChange = onEntryTemplateChange,
            label = { Text("条目模板（支持 {{date}} {{time}} {{datetime}} {{content}}）", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private fun onPickMarkdownClick(
    context: Context,
    pendingDraft: Boolean,
    pageId: String,
    componentId: String,
    pickDirectory: Boolean
) {
    if (pendingDraft) {
        Toast.makeText(context, "请先保存卡片再绑定本地 Markdown", Toast.LENGTH_SHORT).show()
    } else {
        launchNoteMarkdownPicker(context, pageId, componentId, pickDirectory)
    }
}
