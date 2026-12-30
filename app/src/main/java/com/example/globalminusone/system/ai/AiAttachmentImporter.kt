package com.example.globalminusone.system.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.widget.Toast
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.policy.BoundedImageInputStream
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.panelVisibilityRequests
import com.example.globalminusone.system.queryDocumentDisplayName
import com.example.globalminusone.system.readBoundedDocumentBytes
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

internal const val AI_ATTACHMENT_MAX_IMAGE_BYTES = 16 * 1024 * 1024
internal const val AI_ATTACHMENT_MAX_FILE_BYTES = 512 * 1024
internal const val AI_ATTACHMENT_MAX_TEXT_CHARS = 16_000
internal const val AI_ATTACHMENT_MAX_IMAGE_DIM = 1024
internal const val AI_ATTACHMENT_MAX_DECODED_PIXELS = 4_194_304L

private val TEXT_FILE_EXTENSIONS = setOf(
    "txt", "md", "markdown", "json", "jsonl", "html", "htm", "css", "js", "mjs",
    "ts", "tsx", "jsx", "kt", "kts", "java", "py", "xml", "yaml", "yml",
    "csv", "tsv", "log", "ini", "conf", "cfg", "properties", "sh", "bash",
    "sql", "toml", "gradle", "c", "cpp", "h", "hpp", "rs", "go", "dart", "svg"
)

private val TEXT_MIME_TYPES = setOf(
    "application/json",
    "application/ld+json",
    "application/xml",
    "application/xhtml+xml",
    "application/javascript",
    "application/x-javascript",
    "application/ecmascript",
    "application/x-yaml",
    "application/yaml",
    "application/csv",
    "application/sql"
)

private val BINARY_MAGIC_PREFIXES: List<ByteArray> = listOf(
    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
    byteArrayOf(0x47, 0x49, 0x46, 0x38),
    byteArrayOf(0x50, 0x4B, 0x03, 0x04),
    byteArrayOf(0x25, 0x50, 0x44, 0x46),
    byteArrayOf(0x7F, 0x45, 0x4C, 0x46),
    byteArrayOf(0x64, 0x65, 0x78, 0x0A)
)

private val RIFF_PREFIX = byteArrayOf(0x52, 0x49, 0x46, 0x46)
private val WEBP_TAG = byteArrayOf(0x57, 0x45, 0x42, 0x50)

private fun matchesAt(bytes: ByteArray, offset: Int, pattern: ByteArray): Boolean {
    if (bytes.size < offset + pattern.size) return false
    for (i in pattern.indices) {
        if (bytes[offset + i] != pattern[i]) return false
    }
    return true
}

private fun hasKnownBinaryMagic(bytes: ByteArray): Boolean =
    BINARY_MAGIC_PREFIXES.any { matchesAt(bytes, 0, it) } ||
        (matchesAt(bytes, 0, RIFF_PREFIX) && matchesAt(bytes, 8, WEBP_TAG))

private fun isSuspiciousControlByte(unsignedByte: Int): Boolean =
    unsignedByte < 0x20 && unsignedByte !in intArrayOf(0x09, 0x0A, 0x0D, 0x0C)

internal fun isTextLikeAiFile(fileName: String, mimeType: String?, sampleBytes: ByteArray): Boolean {
    if (hasKnownBinaryMagic(sampleBytes)) return false
    val normMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val allowedMeta = normMime.startsWith("text/") ||
        normMime in TEXT_MIME_TYPES ||
        normMime.endsWith("+json") ||
        normMime.endsWith("+xml") ||
        ext in TEXT_FILE_EXTENSIONS
    val checkLen = minOf(sampleBytes.size, 8192)
    if (checkLen == 0) return allowedMeta
    var suspicious = 0
    for (i in 0 until checkLen) {
        val b = sampleBytes[i].toInt() and 0xFF
        if (b == 0) return false
        if (isSuspiciousControlByte(b)) suspicious++
    }
    val controlRatio = suspicious.toFloat() / checkLen.toFloat()
    return if (allowedMeta) controlRatio < 0.05f else controlRatio < 0.02f
}

internal fun decodeBoundedAiTextFile(
    bytes: ByteArray,
    maxChars: Int = AI_ATTACHMENT_MAX_TEXT_CHARS
): Pair<String, Boolean> {
    if (bytes.isEmpty()) return "" to false
    var decoded = bytes.toString(Charsets.UTF_8)
    if (decoded.startsWith("\uFEFF")) decoded = decoded.substring(1)
    decoded = decoded.trimEnd('\u0000')
    val limit = maxChars.coerceAtLeast(128)
    return if (decoded.length > limit) {
        val suffix = "\n\n…[文件较长，已截断至前 $limit 字]"
        val headLimit = (limit - suffix.length).coerceAtLeast(64)
        (decoded.take(headLimit) + suffix) to true
    } else {
        decoded to false
    }
}

internal fun computeInSampleSize(
    srcW: Int,
    srcH: Int,
    maxDim: Int = AI_ATTACHMENT_MAX_IMAGE_DIM,
    maxPixels: Long = AI_ATTACHMENT_MAX_DECODED_PIXELS
): Int {
    if (srcW <= 0 || srcH <= 0 || maxDim <= 0) return 1
    var sample = 1
    while (srcW / sample > maxDim * 2 || srcH / sample > maxDim * 2 ||
        (srcW.toLong() / sample) * (srcH.toLong() / sample) > maxPixels
    ) {
        sample *= 2
    }
    return sample
}

internal fun exifOrientationTransform(orientation: Int): Pair<Float, Boolean> = when (orientation) {
    ExifInterface.ORIENTATION_ROTATE_90 -> 90f to false
    ExifInterface.ORIENTATION_ROTATE_180 -> 180f to false
    ExifInterface.ORIENTATION_ROTATE_270 -> 270f to false
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0f to true
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f to true
    ExifInterface.ORIENTATION_TRANSPOSE -> 90f to true
    ExifInterface.ORIENTATION_TRANSVERSE -> 270f to true
    else -> 0f to false
}

private fun openBoundedImageStream(context: Context, uri: Uri): InputStream {
    val raw = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选图片")
    return BoundedImageInputStream(raw, AI_ATTACHMENT_MAX_IMAGE_BYTES.toLong())
}

private fun ensureImageSizeWithinLimit(context: Context, uri: Uri) {
    val declaredSize = runCatchingCancellable {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }.getOrDefault(-1L)
    if (declaredSize > AI_ATTACHMENT_MAX_IMAGE_BYTES) throw IllegalArgumentException("图片超过 16 MB 大小上限")
}

private fun readExifOrientationQuietly(context: Context, uri: Uri): Int = try {
    openBoundedImageStream(context, uri).use { stream ->
        ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }
} catch (_: IOException) {
    ExifInterface.ORIENTATION_NORMAL
} catch (_: SecurityException) {
    ExifInterface.ORIENTATION_NORMAL
} catch (_: IllegalArgumentException) {
    ExifInterface.ORIENTATION_NORMAL
}

private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val (degrees, flipX) = exifOrientationTransform(orientation)
    if (degrees == 0f && !flipX) return bitmap
    val matrix = Matrix().apply {
        if (flipX) postScale(-1f, 1f)
        if (degrees != 0f) postRotate(degrees)
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun decodeStreamingCorrectedImage(context: Context, uri: Uri, name: String): Triple<Int, Int, String> {
    ensureImageSizeWithinLimit(context, uri)
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openBoundedImageStream(context, uri).use { BitmapFactory.decodeStream(it, null, boundsOpts) }
    val srcW = boundsOpts.outWidth
    val srcH = boundsOpts.outHeight
    require(srcW > 0 && srcH > 0) { "无法识别所选图片内容（$name）" }

    val orientation = readExifOrientationQuietly(context, uri)
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = computeInSampleSize(srcW, srcH, AI_ATTACHMENT_MAX_IMAGE_DIM, AI_ATTACHMENT_MAX_DECODED_PIXELS)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = openBoundedImageStream(context, uri).use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        ?: error("图片解码失败（$name）")
    var rotated: Bitmap? = null
    return try {
        val output = applyExifOrientation(decoded, orientation).also { rotated = it }
        Triple(output.width, output.height, ScreenCaptureAiBridge.encodePreviewJpegBase64(output))
    } finally {
        val outRef = rotated
        if (outRef != null && outRef !== decoded && !outRef.isRecycled) outRef.recycle()
        if (!decoded.isRecycled) decoded.recycle()
    }
}

internal fun importAiAttachmentFromUri(
    context: Context,
    uri: Uri,
    preferImage: Boolean,
    targetSessionId: String = "",
    requestId: Long = 0L
): Result<CapturedScreenAttachment> = runCatchingCancellable {
    require(uri.scheme == "content") { "系统返回的文件地址无效" }
    val name = queryDocumentDisplayName(context, uri, if (preferImage) "image.jpg" else "file.txt")
    val mime = context.contentResolver.getType(uri)
    if (preferImage || mime?.startsWith("image/") == true) {
        val (outW, outH, b64) = decodeStreamingCorrectedImage(context, uri, name)
        require(b64.isNotBlank()) { "图片编码失败（$name）" }
        ScreenCaptureAiBridge.publishCapture(
            sourceLabel = "本地图片：$name",
            ocrText = "",
            imageBase64Jpeg = b64,
            width = outW,
            height = outH,
            engineUsed = "LOCAL_IMAGE",
            targetSessionId = targetSessionId,
            requestId = requestId
        )
    } else {
        val bytes = readBoundedDocumentBytes(
            context = context,
            uri = uri,
            maxBytes = AI_ATTACHMENT_MAX_FILE_BYTES,
            limitLabel = "文件超过 512 KB 读取上限（暂支持文本/代码/JSON/HTML/日志类文件）"
        )
        require(isTextLikeAiFile(name, mime, bytes)) {
            "暂仅支持图片或文本/代码/JSON/HTML/日志类文件（$name）"
        }
        val (text, _) = decodeBoundedAiTextFile(bytes, AI_ATTACHMENT_MAX_TEXT_CHARS)
        ScreenCaptureAiBridge.publishCapture(
            sourceLabel = "本地文件：$name",
            ocrText = text,
            imageBase64Jpeg = "",
            width = 0,
            height = 0,
            engineUsed = "LOCAL_FILE",
            maxTextChars = AI_ATTACHMENT_MAX_TEXT_CHARS,
            targetSessionId = targetSessionId,
            requestId = requestId
        )
    }
}

internal fun launchAiAttachmentPicker(
    context: Context,
    isImage: Boolean,
    returnTarget: AiCaptureReturnTarget,
    targetSessionId: String = ""
): Boolean {
    val mode = if (isImage) AiCaptureMode.LOCAL_IMAGE else AiCaptureMode.LOCAL_FILE
    val req = ScreenCaptureAiBridge.requestCapture(mode, returnTarget, targetSessionId = targetSessionId)
    val requests = (context.applicationContext as? ActivityEntryRequestsOwner)?.activityEntryRequests
        ?: (context as? ActivityEntryRequestsOwner)?.activityEntryRequests
    val launched = if (requests != null) {
        runCatchingCancellable {
            requests.openFileAccess(
                FileAccessRequest.PickAiAttachment(
                    isImage = isImage,
                    returnTargetName = returnTarget.name
                )
            )
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AI_ATTACHMENT_PICKER_LAUNCH_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }.getOrDefault(false)
    } else {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.AI_AGENT,
            "AI_ATTACHMENT_PICKER_LAUNCH_FAIL",
            "ActivityEntryRequestsOwner 未绑定，无法打开 AI 附件选择器"
        )
        false
    }
    if (!launched) {
        ScreenCaptureAiBridge.consumePendingRequest(expectedRequestId = req.requestId, clearPreserveContext = true)
        if (returnTarget == AiCaptureReturnTarget.PANEL_AI_POD) {
            ScreenCaptureAiBridge.requestReopenPanelPod()
            runCatchingCancellable { context.panelVisibilityRequests().open(context) }
        } else if (returnTarget == AiCaptureReturnTarget.PANEL_SUB_AI) {
            runCatchingCancellable { context.panelVisibilityRequests().open(context) }
        }
        runCatchingCancellable {
            Toast.makeText(context.applicationContext ?: context, "无法打开系统选择器", Toast.LENGTH_SHORT).show()
        }
    }
    return launched
}
