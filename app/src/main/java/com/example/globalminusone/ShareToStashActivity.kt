package com.example.globalminusone

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import com.example.globalminusone.data.storage.TransferStashStore
import java.io.File
import java.util.UUID

/** Receives system share intents and stashes durable copies/URIs into [TransferStashStore]. */
class ShareToStashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val count = ingestShareIntent(intent)
        val msg = if (count > 0) "已暂存 $count 项到负一屏中转站" else "未检测到可持久访问的分享内容"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun ingestShareIntent(shareIntent: Intent?): Int {
        if (shareIntent == null) return 0
        var saved = 0
        shareIntent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.let { txt ->
            TransferStashStore.addText(this, txt)
            saved++
        }
        val mime = shareIntent.type.orEmpty()
        extractUris(shareIntent).take(10).forEach { uri ->
            if (persistOrCopySharedUri(shareIntent, uri, mime)) saved++
        }
        return saved
    }

    private fun persistOrCopySharedUri(shareIntent: Intent, uri: Uri, mime: String): Boolean {
        val displayName = queryDisplayName(uri)
        val cachedFile = copyUriToPrivateCache(uri, displayName)
        if (cachedFile != null) {
            val ownUri = FileProvider.getUriForFile(this, "${packageName}.files", cachedFile)
            TransferStashStore.addUri(this, ownUri.toString(), displayName, mime, cachedFile.absolutePath)
            return true
        }
        if ((shareIntent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
            val persisted = runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            }.getOrDefault(false)
            if (persisted) {
                TransferStashStore.addUri(this, uri.toString(), displayName, mime)
                return true
            }
        }
        return false
    }

    private fun copyUriToPrivateCache(uri: Uri, displayName: String): File? {
        val dir = TransferStashStore.stashCacheDir(this)
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._\\-\\u4E00-\\u9FFF]"), "_").take(40).ifBlank { "shared_file" }
        val outFile = File(dir, "${UUID.randomUUID().toString().take(8)}_$safeName")
        val ok = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> copyBounded(input, output) }
            } == true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { if (outFile.exists()) outFile.delete() }
            return null
        }
        return outFile
    }

    private fun copyBounded(input: java.io.InputStream, output: java.io.OutputStream): Boolean {
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) return true
            total += read
            if (total > MAX_STASH_COPY_BYTES) return false
            output.write(buf, 0, read)
        }
    }

    private fun extractUris(shareIntent: Intent): List<Uri> = when (shareIntent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                shareIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                shareIntent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        )
        Intent.ACTION_SEND_MULTIPLE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shareIntent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            shareIntent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
        else -> emptyList()
    }

    private fun queryDisplayName(uri: Uri): String {
        val queried = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty().ifBlank { "分享文件" }
    }

    companion object {
        private const val MAX_STASH_COPY_BYTES = 32L * 1024L * 1024L
    }
}
