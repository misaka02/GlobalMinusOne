package com.example.globalminusone.service.screenassistant

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private val stashBridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun stashTextOutcomeMessage(outcome: StashWriteOutcome): String = when (outcome) {
    StashWriteOutcome.SAVED -> "已暂存文字至中转站"
    StashWriteOutcome.REJECTED_FULL -> "中转站已满（30 条均已置顶），无法继续暂存"
    StashWriteOutcome.PERSIST_FAILED -> "中转站落盘失败，请检查存储空间"
}

internal fun stashTextToTransfer(
    context: Context,
    rawText: String,
    feedback: ((String) -> Unit)? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main
) {
    val clean = rawText.trim()
    if (clean.isEmpty()) return
    val app = context.applicationContext
    stashBridgeScope.launch(ioDispatcher) {
        val outcome = addTextToStashWithResult(app, clean)
        val msg = stashTextOutcomeMessage(outcome)
        if (feedback != null) {
            withContext(mainDispatcher) { feedback(msg) }
        } else {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }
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
        val added = TransferStashStore.addUri(context, ownUri.toString(), fileName, mime, outFile.absolutePath)
        if (!added) runCatching { if (outFile.exists()) outFile.delete() }
        added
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
    val safeBmp = toSoftwareBitmapOrNull(bitmap) ?: return false
    val outFile = File(dir, fileName)
    return try {
        val compressed = FileOutputStream(outFile).use { safeBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val added = if (compressed) {
            val ownUri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
            TransferStashStore.addUri(context, ownUri.toString(), fileName, "image/png", outFile.absolutePath)
        } else false
        if (!added) deleteFileQuietly(outFile)
        added
    } catch (cancelled: CancellationException) {
        deleteFileQuietly(outFile)
        throw cancelled
    } catch (_: Exception) {
        deleteFileQuietly(outFile)
        false
    } finally {
        if (safeBmp !== bitmap && !safeBmp.isRecycled) safeBmp.recycle()
    }
}

private fun toSoftwareBitmapOrNull(bitmap: Bitmap): Bitmap? =
    if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap

private fun deleteFileQuietly(file: File) {
    runCatching { if (file.exists()) file.delete() }
}
