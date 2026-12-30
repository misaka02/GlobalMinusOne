package com.example.globalminusone.data.policy

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

internal const val CARD_IMAGE_MAX_ENCODED_BYTES = 32 * 1024 * 1024
internal const val CARD_IMAGE_MAX_EDGE = 1440
internal const val CARD_IMAGE_DECODE_TIMEOUT_MS = 10_000L
internal const val DEFAULT_MAX_RAW_IMAGE_SIDE_PX = 16_384
internal const val DEFAULT_MAX_RAW_IMAGE_PIXELS = 64_000_000L

/**
 * Computes a power-of-two `inSampleSize` so the longest decoded edge does not exceed [maxEdgePx]
 * (including panoramic images), while rejecting invalid dimensions or decompression-bomb sizes.
 */
internal fun computeBoundedImageSampleSize(
    outWidth: Int,
    outHeight: Int,
    maxEdgePx: Int,
    maxRawSidePx: Int = DEFAULT_MAX_RAW_IMAGE_SIDE_PX,
    maxRawPixels: Long = DEFAULT_MAX_RAW_IMAGE_PIXELS
): Int? {
    if (outWidth <= 0 || outHeight <= 0 || maxEdgePx <= 0) return null
    if (maxOf(outWidth, outHeight) > maxRawSidePx) return null
    if (outWidth.toLong() * outHeight.toLong() > maxRawPixels) return null
    var sample = 1
    while (outWidth / sample > maxEdgePx || outHeight / sample > maxEdgePx) {
        if (sample >= Int.MAX_VALUE / 2) break
        sample *= 2
    }
    return sample
}

/** Caps total bytes read from a provider stream during two-pass BitmapFactory decoding. */
internal class BoundedImageInputStream(
    delegate: InputStream,
    private val maxBytes: Long = CARD_IMAGE_MAX_ENCODED_BYTES.toLong()
) : FilterInputStream(delegate) {
    private var readBytes = 0L
    private var markedBytes = 0L
    private var hasMark = false

    init {
        require(maxBytes >= 0L) { "maxBytes must be non-negative" }
    }

    override fun read(): Int {
        if (readBytes > maxBytes) throw IOException("图片流超过大小上限")
        val value = super.read()
        if (value < 0) return -1
        if (readBytes >= maxBytes) {
            readBytes++
            throw IOException("图片流超过大小上限")
        }
        readBytes++
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || len > b.size - off) {
            throw IndexOutOfBoundsException("Invalid offset=$off length=$len for buffer size=${b.size}")
        }
        if (len == 0) return 0
        if (readBytes > maxBytes) throw IOException("图片流超过大小上限")
        val remaining = maxBytes - readBytes
        if (remaining == 0L) {
            val extra = super.read()
            if (extra < 0) return -1
            readBytes++
            throw IOException("图片流超过大小上限")
        }
        val allowed = minOf(len.toLong(), remaining).toInt()
        val count = super.read(b, off, allowed)
        if (count > 0) readBytes += count
        return count
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        if (readBytes > maxBytes) throw IOException("图片流超过大小上限")
        val remaining = maxBytes - readBytes
        if (remaining == 0L) {
            val extra = super.read()
            if (extra < 0) return 0L
            readBytes++
            throw IOException("图片流超过大小上限")
        }
        val allowed = minOf(n, remaining)
        val skipped = super.skip(allowed).coerceAtLeast(0L)
        if (skipped > 0L) {
            readBytes += skipped
            if (readBytes > maxBytes) throw IOException("图片流超过大小上限")
        }
        if (readBytes == maxBytes && n > skipped && skipped == remaining) {
            val extra = super.read()
            if (extra >= 0) {
                readBytes++
                throw IOException("图片流超过大小上限")
            }
        }
        return skipped
    }

    @Synchronized
    override fun mark(readlimit: Int) {
        super.mark(readlimit)
        if (super.markSupported()) {
            markedBytes = readBytes
            hasMark = true
        }
    }

    @Synchronized
    override fun reset() {
        super.reset()
        readBytes = if (hasMark) markedBytes else 0L
    }
}

internal suspend fun <T> runWithInterruptibleDecodeTimeout(
    executor: ExecutorService,
    timeoutMs: Long,
    activeCloseable: AtomicReference<Closeable?>,
    block: () -> T
): T = withTimeout(timeoutMs) {
    suspendCancellableCoroutine { cont ->
        val future = executor.submit {
            executeInterruptibleDecodeTask(cont, block)
        }
        cont.invokeOnCancellation {
            closeQuietlyOnCancel(activeCloseable)
            future.cancel(true)
        }
    }
}

@Suppress("TooGenericExceptionCaught")
private fun <T> executeInterruptibleDecodeTask(
    cont: kotlinx.coroutines.CancellableContinuation<T>,
    block: () -> T
) {
    try {
        val result = block()
        if (cont.isActive) cont.resume(result)
    } catch (err: Throwable) {
        if (err is InterruptedException) Thread.currentThread().interrupt()
        if (cont.isActive) cont.resumeWithException(err)
    }
}

@Suppress("TooGenericExceptionCaught")
private fun closeQuietlyOnCancel(activeCloseable: AtomicReference<Closeable?>) {
    try {
        activeCloseable.getAndSet(null)?.close()
    } catch (_: Throwable) {
        // Best-effort close so cancellation/timeout always interrupts the worker future.
    }
}

internal enum class EncodedImageStrategy { DIRECT_DECODE, READ_BOUNDED }

internal fun classifyEncodedImageLength(
    lengthBytes: Long,
    limit: Int = CARD_IMAGE_MAX_ENCODED_BYTES
): EncodedImageStrategy {
    if (lengthBytes > limit.toLong()) error("图片文件超过 32 MiB，请选择较小图片")
    return if (lengthBytes >= 0L) EncodedImageStrategy.DIRECT_DECODE else EncodedImageStrategy.READ_BOUNDED
}

internal fun cardImageCacheKey(rawUri: String, maxEdge: Int, revision: Long): String =
    "$revision|$maxEdge|${rawUri.trim()}"

/** Cap decoded allocation without enlarging small images or changing their aspect ratio. */
internal fun cardImageTargetSize(width: Int, height: Int, maxEdge: Int = CARD_IMAGE_MAX_EDGE): Pair<Int, Int> {
    require(width > 0 && height > 0 && maxEdge > 0) { "图片尺寸无效" }
    val ratio = minOf(1.0, maxEdge.toDouble() / maxOf(width, height))
    return (width * ratio).roundToInt().coerceAtLeast(1) to
        (height * ratio).roundToInt().coerceAtLeast(1)
}

/** One bounded read also supports providers that return pipes or short reads. Caller owns the stream. */
internal fun readCardImageBytes(input: InputStream, limit: Int = CARD_IMAGE_MAX_ENCODED_BYTES): ByteArray {
    require(limit > 0)
    val output = ByteArrayOutputStream(minOf(limit, 16 * 1024))
    val buffer = ByteArray(16 * 1024)
    while (true) {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("图片读取已取消")
        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), limit.toLong() - output.size() + 1).toInt())
        if (count < 0) return output.toByteArray()
        if (count == 0) {
            val single = input.read()
            if (single < 0) return output.toByteArray()
            check(output.size() < limit) { "图片文件超过 32 MiB，请选择较小图片" }
            output.write(single)
        } else {
            check(count <= limit - output.size()) { "图片文件超过 32 MiB，请选择较小图片" }
            output.write(buffer, 0, count)
        }
    }
}
