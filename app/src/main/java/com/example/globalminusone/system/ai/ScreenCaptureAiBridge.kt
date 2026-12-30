package com.example.globalminusone.system.ai

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

enum class AiCaptureMode(val label: String) {
    REGION_IMAGE("区域截屏发图"),
    REGION_OCR_TEXT("截屏 OCR 提字"),
    LOCAL_IMAGE("选择图片"),
    LOCAL_FILE("选择文件")
}

enum class AiCaptureReturnTarget {
    NONE,
    SETTINGS_AI,
    PANEL_AI_POD,
    PANEL_SUB_AI;

    val isPanelOverlayTarget: Boolean
        get() = this == PANEL_AI_POD || this == PANEL_SUB_AI
}

data class PendingAiCaptureRequest(
    val mode: AiCaptureMode,
    val returnTarget: AiCaptureReturnTarget,
    val createdAtMs: Long = System.currentTimeMillis(),
    val requestId: Long = 0L,
    val targetSessionId: String = ""
)

data class CapturedScreenAttachment(
    val id: Long,
    val capturedAtMs: Long,
    val sourceLabel: String,
    val ocrText: String,
    val imageBase64Jpeg: String,
    val width: Int,
    val height: Int,
    val engineUsed: String = "",
    val targetSessionId: String = "",
    val requestId: Long = 0L
)

data class PanelAiWindowState(
    val open: Boolean = false,
    val initialDiagnostics: Boolean = false,
    val prefillPrompt: String = "",
    val requestToken: Long = 0L
)

data class PendingPanelPodRequest(
    val target: String,
    val token: Long,
    val createdAtMs: Long
)

/**
 * Memory-safe in-process bridge connecting GlobalMinusOne's Region Screenshot / Screen Assistant OCR
 * with Self-Agent chat. Downscales JPEG previews synchronously before Bitmaps are recycled.
 */
internal object ScreenCaptureAiBridge {
    private const val REQUEST_TTL_MS = 90_000L
    private const val MAX_PREVIEW_DIM = 1024
    private const val JPEG_QUALITY = 78

    private val nextId = AtomicLong(1L)
    private val lock = Any()

    @Volatile
    private var pendingRequest: PendingAiCaptureRequest? = null

    @Volatile
    private var preservePanelContextUntilMs: Long = 0L

    private val _latestSnapshot = MutableStateFlow<CapturedScreenAttachment?>(null)
    val latestSnapshot: StateFlow<CapturedScreenAttachment?> = _latestSnapshot.asStateFlow()

    private val _deliveredAttachment = MutableStateFlow<CapturedScreenAttachment?>(null)
    val deliveredAttachment: StateFlow<CapturedScreenAttachment?> = _deliveredAttachment.asStateFlow()

    private val _reopenPanelPodRequested = MutableStateFlow(false)
    val reopenPanelPodRequested: StateFlow<Boolean> = _reopenPanelPodRequested.asStateFlow()

    private val _panelAiWindow = MutableStateFlow(PanelAiWindowState())
    val panelAiWindow: StateFlow<PanelAiWindowState> = _panelAiWindow.asStateFlow()

    private val _pendingPanelPod = MutableStateFlow<PendingPanelPodRequest?>(null)
    val pendingPanelPod: StateFlow<PendingPanelPodRequest?> = _pendingPanelPod.asStateFlow()

    fun requestCapture(
        mode: AiCaptureMode,
        returnTarget: AiCaptureReturnTarget,
        nowMs: Long = System.currentTimeMillis(),
        targetSessionId: String = ""
    ): PendingAiCaptureRequest = synchronized(lock) {
        val req = PendingAiCaptureRequest(
            mode = mode,
            returnTarget = returnTarget,
            createdAtMs = nowMs,
            requestId = nextId.getAndIncrement(),
            targetSessionId = targetSessionId
        )
        pendingRequest = req
        preservePanelContextUntilMs = if (returnTarget.isPanelOverlayTarget) nowMs + REQUEST_TTL_MS else 0L
        req
    }

    fun shouldPreservePanelContext(nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val valid = preservePanelContextUntilMs > nowMs
        if (!valid) preservePanelContextUntilMs = 0L
        valid
    }

    fun consumePreservePanelContext(nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val valid = preservePanelContextUntilMs > nowMs
        preservePanelContextUntilMs = 0L
        valid
    }

    fun peekPendingRequest(nowMs: Long = System.currentTimeMillis()): PendingAiCaptureRequest? = synchronized(lock) {
        val req = pendingRequest ?: return null
        if (nowMs - req.createdAtMs > REQUEST_TTL_MS) {
            pendingRequest = null
            null
        } else {
            req
        }
    }

    fun consumePendingRequest(
        nowMs: Long = System.currentTimeMillis(),
        expectedRequestId: Long? = null,
        clearPreserveContext: Boolean = false
    ): PendingAiCaptureRequest? = synchronized(lock) {
        val req = peekPendingRequest(nowMs) ?: return null
        if (expectedRequestId != null && req.requestId != expectedRequestId) return null
        pendingRequest = null
        if (clearPreserveContext) preservePanelContextUntilMs = 0L
        req
    }

    fun publishCapture(
        sourceLabel: String,
        ocrText: String,
        imageBase64Jpeg: String,
        width: Int,
        height: Int,
        engineUsed: String = "",
        deliverToChat: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
        maxTextChars: Int = 6000,
        targetSessionId: String = "",
        requestId: Long = 0L
    ): CapturedScreenAttachment {
        val item = CapturedScreenAttachment(
            id = nextId.getAndIncrement(),
            capturedAtMs = nowMs,
            sourceLabel = sourceLabel,
            ocrText = ocrText.trim().take(maxTextChars.coerceIn(1000, 24000)),
            imageBase64Jpeg = imageBase64Jpeg,
            width = width,
            height = height,
            engineUsed = engineUsed,
            targetSessionId = targetSessionId,
            requestId = requestId
        )
        _latestSnapshot.value = item
        if (deliverToChat) _deliveredAttachment.value = item
        return item
    }

    fun consumeDeliveredAttachment(): CapturedScreenAttachment? = synchronized(lock) {
        val cur = _deliveredAttachment.value
        _deliveredAttachment.value = null
        cur
    }

    fun openPanelAiWindow(diagnostics: Boolean = false, prefillPrompt: String = "") {
        _panelAiWindow.value = PanelAiWindowState(
            open = true,
            initialDiagnostics = diagnostics,
            prefillPrompt = prefillPrompt,
            requestToken = nextId.getAndIncrement()
        )
    }

    fun closePanelAiWindow() {
        val cur = _panelAiWindow.value
        if (cur.open) _panelAiWindow.value = cur.copy(open = false, prefillPrompt = "")
    }

    fun consumePanelAiPrefill(): String = synchronized(lock) {
        val text = _panelAiWindow.value.prefillPrompt
        if (text.isNotEmpty()) _panelAiWindow.value = _panelAiWindow.value.copy(prefillPrompt = "")
        text
    }

    fun requestReopenPanelPod() {
        _reopenPanelPodRequested.value = true
        openPanelAiWindow(diagnostics = false)
    }

    fun consumeReopenPanelPodRequest(): Boolean = synchronized(lock) {
        val flag = _reopenPanelPodRequested.value
        _reopenPanelPodRequested.value = false
        flag
    }

    fun requestOpenPanelPod(target: String, nowMs: Long = System.currentTimeMillis()): Long = synchronized(lock) {
        val clean = target.trim()
        if (clean.isEmpty()) return@synchronized 0L
        val token = nextId.getAndIncrement()
        _pendingPanelPod.value = PendingPanelPodRequest(target = clean, token = token, createdAtMs = nowMs)
        token
    }

    fun consumePendingPanelPod(
        expectedToken: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): PendingPanelPodRequest? = synchronized(lock) {
        val cur = _pendingPanelPod.value ?: return@synchronized null
        if (nowMs - cur.createdAtMs > REQUEST_TTL_MS) {
            _pendingPanelPod.value = null
            return@synchronized null
        }
        if (expectedToken != null && cur.token != expectedToken) return@synchronized null
        _pendingPanelPod.value = null
        cur
    }

    fun clearPendingPanelPod(expectedToken: Long? = null) = synchronized(lock) {
        val cur = _pendingPanelPod.value ?: return@synchronized
        if (expectedToken == null || cur.token == expectedToken) {
            _pendingPanelPod.value = null
        }
    }

    fun clearDeliveredOnly() {
        _deliveredAttachment.value = null
    }

    fun clearAll() {
        synchronized(lock) {
            pendingRequest = null
            preservePanelContextUntilMs = 0L
            _latestSnapshot.value = null
            _deliveredAttachment.value = null
            _reopenPanelPodRequested.value = false
            _pendingPanelPod.value = null
        }
    }

    fun encodePreviewJpegBase64(bitmap: Bitmap): String {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return ""
        val longest = max(bitmap.width, bitmap.height)
        val scaled = if (longest > MAX_PREVIEW_DIM) {
            val ratio = MAX_PREVIEW_DIM.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }
}
