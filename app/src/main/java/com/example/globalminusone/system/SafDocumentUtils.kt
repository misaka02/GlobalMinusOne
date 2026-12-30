package com.example.globalminusone.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Shared read-only SAF document helpers kept in `system/` root so `system/file/` and `system/ai/`
 * never form cross-subdomain dependencies.
 */
internal fun fileAccessPickerFlags(): Int =
    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION

internal fun queryDocumentDisplayName(context: Context, uri: Uri, fallback: String): String {
    val queried = runCatchingCancellable {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.FILE,
            "SAF_DISPLAY_NAME_QUERY_FAIL",
            "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
        )
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: fallback
}

internal fun readBoundedStreamBytes(stream: InputStream, maxBytes: Int, limitLabel: String): ByteArray {
    require(maxBytes >= 0) { "无效的字节上限" }
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    stream.use { input ->
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (read == 0) continue
            total += read
            require(total <= maxBytes) { limitLabel }
            out.write(buf, 0, read)
        }
    }
    return out.toByteArray()
}

internal fun readBoundedDocumentBytes(context: Context, uri: Uri, maxBytes: Int, limitLabel: String): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选文件")
    return readBoundedStreamBytes(input, maxBytes, limitLabel)
}
