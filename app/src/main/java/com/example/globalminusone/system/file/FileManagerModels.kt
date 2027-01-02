package com.example.globalminusone.system.file

import com.example.globalminusone.data.FileBrowserBookmark
import java.util.Locale

fun BrowserLocation.bookmark(directory: Boolean = true, mime: String = "application/octet-stream") =
    FileBrowserBookmark(title, rootUri, documentId, path, singleDocumentUri, directory, mime, rootAccess)

fun FileBrowserBookmark.location() =
    BrowserLocation(title, rootUri, documentId, path, singleDocumentUri, rootAccess)

fun FileBrowserBookmark.entry() =
    BrowserEntry(location(), title, directory, mimeType, null, null)

enum class FileCategory(val label: String) {
    ALL("全部"),
    DIRECTORY("目录"),
    IMAGE("图片"),
    AUDIO("音频"),
    VIDEO("视频"),
    DOCUMENT("文档"),
    ARCHIVE("压缩包"),
    OTHER("其它");

    companion object {
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg")
        private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "aac", "m4a", "ogg", "flac", "opus")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp")
        private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
        private val DOCUMENT_EXTENSIONS = setOf(
            "pdf", "txt", "md", "json", "csv", "xml", "html", "htm",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "rtf", "log"
        )

        fun of(entry: BrowserEntry): FileCategory {
            if (entry.isDirectory) return DIRECTORY
            val extension = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when {
                entry.mimeType.startsWith("image/") || extension in IMAGE_EXTENSIONS -> IMAGE
                entry.mimeType.startsWith("audio/") || extension in AUDIO_EXTENSIONS -> AUDIO
                entry.mimeType.startsWith("video/") || extension in VIDEO_EXTENSIONS -> VIDEO
                extension in ARCHIVE_EXTENSIONS -> ARCHIVE
                entry.mimeType.startsWith("text/") || extension in DOCUMENT_EXTENSIONS -> DOCUMENT
                else -> OTHER
            }
        }
    }
}

data class FileCategoryUsage(val files: Long = 0, val knownBytes: Long = 0, val unknownSizes: Long = 0)

data class FileScanResult(
    val groups: Map<FileCategory, FileCategoryUsage>,
    val directories: Long,
    val completedAt: Long,
    val inaccessibleDirectories: Long = 0,
    val largeFiles: List<BrowserEntry> = emptyList(),
    val apkFiles: List<BrowserEntry> = emptyList(),
    val emptyDirectories: List<BrowserLocation> = emptyList(),
    val categoryFiles: Map<FileCategory, List<BrowserEntry>> = emptyMap()
) {
    val knownBytes get() = groups.values.sumOf { it.knownBytes }
    val files get() = groups.values.sumOf { it.files }
    val unknownSizes get() = groups.values.sumOf { it.unknownSizes }
}

data class DuplicateFileGroup(
    val sizeBytes: Long,
    val sha256: String,
    val entries: List<BrowserEntry>
) {
    val wastedBytes: Long get() = if (entries.size <= 1) 0L else sizeBytes * (entries.size - 1)
}

data class DuplicateScanResult(
    val groups: List<DuplicateFileGroup>,
    val truncated: Boolean = false,
    val truncationReasons: List<String> = emptyList()
)

@ConsistentCopyVisibility
data class FileSearchCursor internal constructor(
    internal val rootKey: String,
    internal val permissions: String,
    internal val query: String,
    internal val category: FileCategory,
    internal val pending: List<BrowserLocation>,
    internal val seen: Set<String>,
    internal val rows: List<BrowserEntry>,
    internal val index: Int,
    internal val visited: Int,
    internal val directories: Int,
    internal val skippedDirectories: Int,
    internal val includeSubdirectories: Boolean = true,
    internal val regex: Boolean = false
)

data class FileSearchResult(
    val entries: List<BrowserEntry>,
    val continuation: FileSearchCursor?,
    val skippedDirectories: Int,
    val limitReason: String? = null
) {
    val limited get() = continuation != null
}

data class FileScanProgress(val visited: Int, val directories: Int, val current: String)

data class StorageVolumeInfo(val title: String, val removable: Boolean, val total: Long?, val available: Long?)

data class FileProperties(
    val title: String,
    val type: String,
    val size: Long?,
    val modified: Long?,
    val writable: Boolean,
    val location: String
)
