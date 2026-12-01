package com.example.globalminusone.service.screenassistant

import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.globalminusone.data.storage.TransferStashStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal fun stashTextToTransfer(
    context: Context,
    rawText: String,
    feedback: ((String) -> Unit)? = null
) {
    val clean = rawText.trim()
    if (clean.isEmpty()) return
    TransferStashStore.addText(context, clean)
    val msg = "已暂存文字至中转站"
    if (feedback != null) feedback(msg) else Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

internal suspend fun stashScreenImageToTransfer(
    context: Context,
    image: ScreenAssistantImage,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
): Boolean = withContext(ioDispatcher) {
    val dir = TransferStashStore.stashCacheDir(context)
    val token = UUID.randomUUID().toString().take(8)
    when (image) {
        is ScreenAssistantImage.Extracted -> {
            val raw = image.image.rawEncodedBytes
            if (raw != null) {
                val ext = image.image.rawExtension.ifBlank { "png" }
                val mime = image.image.rawMimeType.ifBlank { "image/png" }
                writeBytesToStash(context, dir, "Extract_$token.$ext", mime, raw)
            } else {
                writeBitmapToStash(context, dir, "Extract_$token.png", image.bitmap)
            }
        }
        is ScreenAssistantImage.Screenshot ->
            writeBitmapToStash(context, dir, "Capture_$token.png", image.bitmap)
    }
}

private fun writeBytesToStash(
    context: Context,
    dir: File,
    fileName: String,
    mime: String,
    bytes: ByteArray
): Boolean {
    val outFile = File(dir, fileName)
    return try {
        FileOutputStream(outFile).use { it.write(bytes) }
        val ownUri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
        TransferStashStore.addUri(context, ownUri.toString(), fileName, mime, outFile.absolutePath)
        true
    } catch (cancelled: CancellationException) {
        runCatching { if (outFile.exists()) outFile.delete() }
        throw cancelled
    } catch (_: Exception) {
        runCatching { if (outFile.exists()) outFile.delete() }
        false
    }
}

private fun writeBitmapToStash(
    context: Context,
    dir: File,
    fileName: String,
    bitmap: Bitmap
): Boolean {
    if (bitmap.isRecycled) return false
    val safeBmp = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return false
    } else bitmap
    val outFile = File(dir, fileName)
    return try {
        val compressed = FileOutputStream(outFile).use { safeBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!compressed) {
            runCatching { if (outFile.exists()) outFile.delete() }
            return false
        }
        val ownUri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
        TransferStashStore.addUri(context, ownUri.toString(), fileName, "image/png", outFile.absolutePath)
        true
    } catch (cancelled: CancellationException) {
        runCatching { if (outFile.exists()) outFile.delete() }
        throw cancelled
    } catch (_: Exception) {
        runCatching { if (outFile.exists()) outFile.delete() }
        false
    } finally {
        if (safeBmp !== bitmap && !safeBmp.isRecycled) safeBmp.recycle()
    }
}
