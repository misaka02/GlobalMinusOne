package com.example.globalminusone.service.capture

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.screenassistant.ScreenOcrCoordinator
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.PendingAiCaptureRequest
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object RegionAiLinkageHelper {
    private const val TAG = "RegionAiLinkage"
    internal const val REGION_IMAGE_ENRICH_TIMEOUT_MS = 250L
    internal const val REGION_OCR_ENRICH_TIMEOUT_MS = 450L

    private fun timestampToken(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    fun saveCroppedToMediaStore(context: Context, bitmap: Bitmap): Uri? {
        val fileName = "Screenshot_Region_${timestampToken()}.png"
        val resolver = context.contentResolver
        var insertedUri: Uri? = null
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.WIDTH, bitmap.width)
                put(MediaStore.Images.Media.HEIGHT, bitmap.height)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Screenshots")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            insertedUri = uri
            val ok = resolver.openOutputStream(uri)?.use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) } == true
            if (!ok) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                check(resolver.update(uri, done, null, null) > 0) { "Unable to publish screenshot" }
            }
            uri
        } catch (e: java.io.IOException) {
            insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "REGION_SAVE_IO_FAIL", e.message.orEmpty().take(120))
            null
        } catch (e: SecurityException) {
            insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "REGION_SAVE_PERM_FAIL", e.message.orEmpty().take(120))
            null
        } catch (e: IllegalStateException) {
            insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "REGION_SAVE_STATE_FAIL", e.message.orEmpty().take(120))
            null
        }
    }

    fun writeCroppedToShareCache(context: Context, bitmap: Bitmap): Uri? {
        var createdFile: File? = null
        return try {
            val dir = File(context.cacheDir, "region_screenshots").apply { mkdirs() }
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { runCatching { it.delete() } }
            val file = File(dir, "Region_${timestampToken()}.png")
            createdFile = file
            FileOutputStream(file).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Unable to encode screenshot" }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        } catch (e: java.io.IOException) {
            createdFile?.let { file -> runCatching { file.delete() } }
            AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "REGION_SHARE_IO_FAIL", e.message.orEmpty().take(120))
            null
        } catch (e: IllegalStateException) {
            createdFile?.let { file -> runCatching { file.delete() } }
            AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "REGION_SHARE_STATE_FAIL", e.message.orEmpty().take(120))
            null
        } catch (e: IllegalArgumentException) {
            createdFile?.let { file -> runCatching { file.delete() } }
            AppRuntimeLogStore.error(RuntimeLogCategory.OCR, "REGION_SHARE_ARG_FAIL", e.message.orEmpty().take(120))
            null
        }
    }

    fun dispatchCropToAi(
        context: Context,
        scope: CoroutineScope,
        bitmap: Bitmap,
        cropRect: Rect,
        snapshot: ScreenAssistantFrameSnapshot,
        pending: PendingAiCaptureRequest?,
        workerDispatcher: CoroutineDispatcher = Dispatchers.Default
    ) {
        val mode = pending?.mode ?: AiCaptureMode.REGION_OCR_TEXT
        val returnTarget = pending?.returnTarget ?: AiCaptureReturnTarget.SETTINGS_AI
        val appContext = context.applicationContext
        scope.launch(workerDispatcher) {
            try {
                val w = bitmap.width
                val h = bitmap.height
                val b64 = ScreenCaptureAiBridge.encodePreviewJpegBase64(bitmap)
                val timeoutMs = if (mode == AiCaptureMode.REGION_IMAGE) {
                    REGION_IMAGE_ENRICH_TIMEOUT_MS
                } else {
                    REGION_OCR_ENRICH_TIMEOUT_MS
                }
                val projected = resolveProjectedSnapshot(snapshot, cropRect, timeoutMs)
                val ocrText: String
                val engineUsed: String
                if (mode == AiCaptureMode.REGION_OCR_TEXT) {
                    val adv = MinusOneRepository.getInstance(appContext).state.value.advancedConfig
                    val res = ScreenOcrCoordinator.recognizeTextBlocks(
                        appContext,
                        bitmap,
                        projected,
                        adv.screenAssistantConfig,
                        adv.rootModeEnabled || adv.screenAssistantConfig.usePrivilegedCapture
                    )
                    ocrText = res.blocks.joinToString("\n") { it.text }.ifBlank { projected.textNodes.joinToString("\n") { it.text } }
                    engineUsed = res.engineUsed
                } else {
                    ocrText = projected.textNodes.joinToString("\n") { it.text }
                    engineUsed = mode.label
                }
                ScreenCaptureAiBridge.publishCapture(
                    sourceLabel = if (mode == AiCaptureMode.REGION_IMAGE) "区域截屏图片 ($w×$h)" else "区域截屏 OCR ($w×$h)",
                    ocrText = ocrText,
                    imageBase64Jpeg = b64,
                    width = w,
                    height = h,
                    engineUsed = engineUsed,
                    deliverToChat = true,
                    targetSessionId = pending?.targetSessionId.orEmpty(),
                    requestId = pending?.requestId ?: 0L
                )
                withContext(Dispatchers.Main) {
                    reopenAiHost(appContext, returnTarget, mode)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (expectedFailure: Exception) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "REGION_AI_DISPATCH_FAIL",
                    "${expectedFailure.javaClass.simpleName}: ${expectedFailure.message.orEmpty().take(120)}"
                )
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, "发送截屏到 AI 失败：${expectedFailure.message ?: "请重试"}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                snapshot.enriched?.cancel()
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    internal suspend fun resolveEnrichedSnapshot(
        snapshot: ScreenAssistantFrameSnapshot,
        enrichTimeoutMs: Long = REGION_OCR_ENRICH_TIMEOUT_MS
    ): AccessibilityScreenSnapshot {
        val deferred = snapshot.enriched ?: return snapshot.initial
        val enriched = withTimeoutOrNull(enrichTimeoutMs.coerceAtLeast(1L)) {
            runCatchingCancellable { deferred.await() }.getOrNull()
        }
        if (enriched == null) deferred.cancel()
        return enriched ?: snapshot.initial
    }

    internal suspend fun resolveProjectedSnapshot(
        snapshot: ScreenAssistantFrameSnapshot,
        cropRect: Rect,
        enrichTimeoutMs: Long = REGION_OCR_ENRICH_TIMEOUT_MS
    ): AccessibilityScreenSnapshot =
        ScreenCaptureHub.projectSnapshotToCrop(resolveEnrichedSnapshot(snapshot, enrichTimeoutMs), cropRect)

    private fun reopenAiHost(context: Context, target: AiCaptureReturnTarget, mode: AiCaptureMode) {
        val hint = if (mode == AiCaptureMode.REGION_IMAGE) "截图已附加到 AI 对话" else "截屏文字已提取并附加到 AI 对话"
        Toast.makeText(context, hint, Toast.LENGTH_SHORT).show()
        when (target) {
            AiCaptureReturnTarget.PANEL_AI_POD -> {
                ScreenCaptureAiBridge.requestReopenPanelPod()
                OverlayService.start(context, OverlayService.ACTION_OPEN_PANEL)
            }
            AiCaptureReturnTarget.PANEL_SUB_AI -> {
                OverlayService.start(context, OverlayService.ACTION_OPEN_PANEL)
            }
            AiCaptureReturnTarget.SETTINGS_AI,
            AiCaptureReturnTarget.NONE -> AppAndIntentLauncher.launchMainSettings(context, "AI_AGENT")
        }
    }
}
