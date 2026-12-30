package com.example.globalminusone.system.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.SystemDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

internal object ImageClipboard {
    private val publication = Mutex()

    /** Caller keeps [bitmap] alive until this returns. It is never recycled here. */
    suspend fun copy(context: Context, bitmap: Bitmap) = publication.withLock {
        val app = context.applicationContext
        val files = ImageClipboardFiles(File(app.filesDir, "image_clipboard"))
        var staged: File? = null
        var published = false
        try {
            // Assign inside IO so cancellation on dispatcher return cannot leak an unpublished PNG.
            withContext(Dispatchers.IO) {
                staged = files.stage { file ->
                    file.outputStream().use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Cannot encode clipboard image" }
                    }
                }
            }
            coroutineContext.ensureActive()
            val file = checkNotNull(staged)
            withContext(Dispatchers.Main.immediate) {
                coroutineContext.ensureActive()
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
                val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                // Android grants URI access to eligible clipboard readers; do not grant all packages.
                clipboard.setPrimaryClip(ClipData.newUri(app.contentResolver, "图片", uri))
                published = true
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                staged?.let { file ->
                    if (published) {
                        // If marker IO fails, retain all images rather than break a published URI.
                        runCatchingCancellable { files.retainPublished(file) }
                            .onFailure {
                                SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "CLIPBOARD_IMAGE_RETAIN_FAIL", "更新剪贴板图片保留标记失败", it)
                            }
                    } else file.delete()
                }
            }
        }
    }
}
