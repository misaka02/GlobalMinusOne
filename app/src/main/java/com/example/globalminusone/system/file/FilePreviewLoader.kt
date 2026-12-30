package com.example.globalminusone.system.file

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.globalminusone.data.FileBrowserPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.math.sqrt

internal class FilePreviewLoader(
    private val cacheDir: File,
    private val openStream: suspend (BrowserEntry) -> InputStream,
    private val resolveMediaUri: (BrowserEntry) -> Uri,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(
        context: Context,
        openStream: suspend (BrowserEntry) -> InputStream,
        resolveMediaUri: (BrowserEntry) -> Uri,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(context.applicationContext.cacheDir, openStream, resolveMediaUri, ioDispatcher)

    suspend fun preview(entry: BrowserEntry, onPdfCacheCreated: (File) -> Unit): BrowserPreview =
        withContext(ioDispatcher) {
            check(!entry.isDirectory && entry.blockedReason == null) { entry.blockedReason ?: "无法预览目录" }
            currentCoroutineContext().ensureActive()
            if (isBlockedRootMedia(entry)) {
                return@withContext BrowserPreview.Summary(
                    "root媒体流暂不支持内嵌播放；未导出受保护文件到其它应用。普通SAF/共享媒体播放仍可用。"
                )
            }
            val kind = FilePreviewFormats.kind(entry.name, entry.mimeType)
            when {
                kind == "pdf" -> loadPdfPreview(entry, onPdfCacheCreated)
                kind == "audio" || kind == "video" -> BrowserPreview.Media(resolveMediaUri(entry), kind == "video")
                kind in ARCHIVE_SUMMARY_KINDS -> withPreviewFile(entry) {
                    BrowserPreview.Summary(FilePreviewFormats.summary(it, kind))
                }
                kind == "svg" -> error("SVG 矢量图片请使用其他应用打开")
                isImageEntry(entry, kind) -> loadImagePreview(entry)
                isTextEntry(entry) -> loadTextPreview(entry)
                else -> BrowserPreview.Other
            }
        }

    private suspend fun loadPdfPreview(entry: BrowserEntry, onPdfCacheCreated: (File) -> Unit): BrowserPreview.Pdf =
        withPreviewFile(entry, keepFile = true, onCreated = onPdfCacheCreated) { file ->
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    check(renderer.pageCount > 0) { "PDF 没有可预览页面，请使用其他应用打开" }
                    BrowserPreview.Pdf(entry, renderer.pageCount, file)
                }
            }
        }

    private suspend fun loadImagePreview(entry: BrowserEntry): BrowserPreview.Image {
        check(entry.size == null || entry.size <= FileBrowserPolicy.IMAGE_INPUT_BYTES) {
            "图片超过 32 MB 预览上限，请使用其他应用打开"
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream(entry).use { BitmapFactory.decodeStream(LimitedImageStream(it), null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法识别此图片，请使用其他应用打开" }
        currentCoroutineContext().ensureActive()
        val options = BitmapFactory.Options().apply {
            inSampleSize = FileBrowserPolicy.imageSampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = openStream(entry).use { BitmapFactory.decodeStream(LimitedImageStream(it), null, options) }
            ?: throw IOException("图片解码失败，请使用其他应用打开")
        try {
            currentCoroutineContext().ensureActive()
        } catch (cancelled: CancellationException) {
            if (!bitmap.isRecycled) bitmap.recycle()
            throw cancelled
        }
        return BrowserPreview.Image(bitmap)
    }

    private suspend fun loadTextPreview(entry: BrowserEntry): BrowserPreview.Text {
        val limit = FileBrowserPolicy.TEXT_PREVIEW_BYTES
        val bytes = openStream(entry).use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (output.size() <= limit) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(buffer, 0, minOf(buffer.size, limit + 1 - output.size()))
                if (count < 0) break
                if (count > 0) output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        val truncated = bytes.size > limit
        val contentBytes = if (truncated) bytes.copyOf(limit) else bytes
        val (text, encoding) = FilePreviewFormats.decodeText(contentBytes, truncated)
        return BrowserPreview.Text(text, truncated, encoding)
    }

    /** PDF copies are registered with the caller before any cancellable work; other copies are operation-local. */
    private suspend fun <T> withPreviewFile(
        entry: BrowserEntry,
        keepFile: Boolean = false,
        onCreated: (File) -> Unit = {},
        block: (File) -> T
    ): T {
        check(entry.size == null || entry.size <= FilePreviewFormats.DOCUMENT_BYTES) {
            "文件超过 64 MB 预览上限，请使用其他应用打开"
        }
        val file = File.createTempFile("file-preview-", ".tmp", cacheDir)
        var success = false
        try {
            onCreated(file)
            copyEntryToPreviewFile(entry, file)
            currentCoroutineContext().ensureActive()
            return block(file).also { success = true }
        } finally {
            if (!keepFile || !success) file.delete()
        }
    }

    private suspend fun copyEntryToPreviewFile(entry: BrowserEntry, file: File) {
        openStream(entry).use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(32768)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    check(total <= FilePreviewFormats.DOCUMENT_BYTES) {
                        "文件超过 64 MB 预览上限，请使用其他应用打开"
                    }
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    suspend fun renderPdfPage(preview: BrowserPreview.Pdf, index: Int): Bitmap = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()
        ParcelFileDescriptor.open(preview.cacheFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                check(index in 0 until renderer.pageCount) { "PDF 页码超出范围" }
                renderer.openPage(index).use { page -> renderOpenedPdfPage(page) }
            }
        }
    }

    private suspend fun renderOpenedPdfPage(page: PdfRenderer.Page): Bitmap {
        val (targetW, targetH) = computePdfRenderDimensions(page.width, page.height)
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        var rendered = false
        try {
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            currentCoroutineContext().ensureActive()
            rendered = true
            return bitmap
        } finally {
            if (!rendered && !bitmap.isRecycled) bitmap.recycle()
        }
    }

    private class LimitedImageStream(input: InputStream) : FilterInputStream(input) {
        private var consumed = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) checkCount(1L)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = `in`.read(buffer, offset, length)
            if (count > 0) checkCount(count.toLong())
            return count
        }

        override fun skip(count: Long): Long {
            val skipped = `in`.skip(count)
            if (skipped > 0) checkCount(skipped)
            return skipped
        }

        private fun checkCount(count: Long) {
            consumed += count
            if (consumed > FileBrowserPolicy.IMAGE_INPUT_BYTES) {
                throw IOException("图片超过 32 MB 预览上限")
            }
        }
    }

    companion object {
        private val ARCHIVE_SUMMARY_KINDS = setOf("zip", "docx", "xlsx", "pptx")
        private val IMAGE_KINDS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")
        private val TEXT_MIME_TYPES = setOf(
            "application/json", "application/xml", "application/javascript", "application/x-sh"
        )
        private val TEXT_EXTENSIONS = setOf(
            "txt", "md", "log", "json", "xml", "csv", "tsv", "yaml", "yml", "ini", "conf", "cfg",
            "kt", "java", "js", "ts", "css", "html", "htm", "py", "sh", "c", "cpp", "h", "sql",
            "toml", "properties"
        )

        private fun isBlockedRootMedia(entry: BrowserEntry): Boolean =
            entry.location.rootAccess &&
                (entry.mimeType.startsWith("audio/") || entry.mimeType.startsWith("video/"))

        private fun isImageEntry(entry: BrowserEntry, kind: String): Boolean =
            entry.mimeType.startsWith("image/") || kind in IMAGE_KINDS

        internal fun isTextEntry(entry: BrowserEntry): Boolean =
            entry.mimeType.startsWith("text/") ||
                entry.mimeType in TEXT_MIME_TYPES ||
                entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in TEXT_EXTENSIONS

        internal fun computePdfRenderDimensions(pageWidth: Int, pageHeight: Int): Pair<Int, Int> {
            check(pageWidth > 0 && pageHeight > 0) { "PDF 页面尺寸无效，请使用其他应用打开" }
            val area = pageWidth.toDouble() * pageHeight.toDouble()
            val scale = minOf(
                1.5,
                1600.0 / maxOf(pageWidth, pageHeight).toDouble(),
                sqrt(2_000_000.0 / area)
            ).takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            return maxOf(1, (pageWidth * scale).toInt()) to maxOf(1, (pageHeight * scale).toInt())
        }
    }
}
