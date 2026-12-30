package com.example.globalminusone.system.file

import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.FileBrowserSortOrder
import java.io.File
import java.util.Locale

/** Only collapse /sdcard when Android supplies this process's emulated public-storage root. */
private val emulatedPublicRootPattern = Regex("/storage/emulated/[0-9]+")

internal fun normalizePublicStoragePath(path: String, externalRootPath: String?): String {
    val root = externalRootPath?.removeSuffix("/")
    if (root == null || !emulatedPublicRootPattern.matches(root)) return path
    return when {
        path == "/sdcard" -> root
        path.startsWith("/sdcard/") -> root + path.removePrefix("/sdcard")
        else -> path
    }
}

private val processPublicStorageRoot: String? by lazy {
    @Suppress("DEPRECATION")
    runCatchingCancellable { Environment.getExternalStorageDirectory().absolutePath }.getOrNull()
}

data class BrowserLocation(
    val title: String,
    val rootUri: String? = null,
    val documentId: String? = null,
    val path: String? = null,
    val singleDocumentUri: String? = null,
    val rootAccess: Boolean = false
) {
    val key: String
        get() = if (rootAccess) {
            "root:$path"
        } else {
            path?.let {
                if (it == "/sdcard" || it.startsWith("/sdcard/")) {
                    normalizePublicStoragePath(it, processPublicStorageRoot)
                } else {
                    it
                }
            } ?: singleDocumentUri ?: "$rootUri|$documentId"
        }
}

data class BrowserEntry(
    val location: BrowserLocation,
    val name: String,
    val isDirectory: Boolean,
    val mimeType: String,
    val size: Long?,
    val modified: Long?,
    val blockedReason: String? = null,
    val parentLocation: BrowserLocation? = null
)

fun sortBrowserEntries(
    entries: List<BrowserEntry>,
    order: FileBrowserSortOrder,
    reverse: Boolean = false
): List<BrowserEntry> {
    val names = compareBy<BrowserEntry> { it.name.lowercase(Locale.ROOT) }
        .thenBy { it.name }
        .thenBy { it.location.key }
    val valueOrder = when (order) {
        FileBrowserSortOrder.NAME -> if (reverse) names.reversed() else names
        FileBrowserSortOrder.MODIFIED -> if (reverse) {
            compareBy<BrowserEntry> { it.modified == null }
                .thenBy { it.modified ?: Long.MAX_VALUE }
                .then(names)
        } else {
            compareByDescending<BrowserEntry> { it.modified ?: -1L }.then(names)
        }
        FileBrowserSortOrder.SIZE -> if (reverse) {
            compareBy<BrowserEntry> { it.size == null }
                .thenBy { it.size ?: Long.MAX_VALUE }
                .then(names)
        } else {
            compareByDescending<BrowserEntry> { it.size ?: -1L }.then(names)
        }
    }
    return entries.sortedWith(compareByDescending<BrowserEntry> { it.isDirectory }.then(valueOrder))
}

sealed interface BrowserPreview {
    data class Text(val content: String, val truncated: Boolean, val encoding: String) : BrowserPreview
    data class Image(val bitmap: Bitmap) : BrowserPreview
    data class Pdf(val entry: BrowserEntry, val pages: Int, val cacheFile: File) : BrowserPreview
    data class Media(val uri: Uri, val video: Boolean) : BrowserPreview
    data class Summary(val content: String) : BrowserPreview
    data object Other : BrowserPreview
}
