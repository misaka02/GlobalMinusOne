package com.example.globalminusone.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.policy.CARD_IMAGE_DECODE_TIMEOUT_MS
import com.example.globalminusone.data.policy.CARD_IMAGE_MAX_EDGE
import com.example.globalminusone.data.policy.EncodedImageStrategy
import com.example.globalminusone.data.policy.cardImageCacheKey
import com.example.globalminusone.data.policy.cardImageTargetSize
import com.example.globalminusone.data.policy.classifyEncodedImageLength
import com.example.globalminusone.data.policy.readCardImageBytes
import com.example.globalminusone.data.policy.runWithInterruptibleDecodeTimeout
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

private data class CachedCardImage(val bitmap: Bitmap, val imageBitmap: ImageBitmap)

private val imageDecodeSlots = Semaphore(2)
private val imageDecodeExecutor = ThreadPoolExecutor(
    6,
    6,
    30L,
    TimeUnit.SECONDS,
    LinkedBlockingQueue()
) { runnable ->
    Thread(runnable, "card-img-decode").apply { isDaemon = true }
}.apply { allowCoreThreadTimeOut(true) }
private val cardImageStripes = Array(8) { Mutex() }
private val cardImageMemoryCache = object : LruCache<String, CachedCardImage>(
    (Runtime.getRuntime().maxMemory() / 16L).coerceIn(8L * 1024 * 1024, 24L * 1024 * 1024).toInt()
) {
    override fun sizeOf(key: String, value: CachedCardImage): Int = value.bitmap.allocationByteCount.coerceAtLeast(1)
}

internal fun peekCardImageBitmap(rawUri: String, maxEdge: Int = CARD_IMAGE_MAX_EDGE, revision: Long = 0L): ImageBitmap? {
    val trimmed = rawUri.trim()
    if (trimmed.isEmpty()) return null
    return cardImageMemoryCache.get(cardImageCacheKey(trimmed, maxEdge, revision))?.imageBitmap
}

internal suspend fun loadCardImageBitmap(
    context: Context,
    rawUri: String,
    maxEdge: Int = CARD_IMAGE_MAX_EDGE,
    revision: Long = 0L
): ImageBitmap = loadCardImageEntry(context, rawUri, maxEdge, revision).imageBitmap

internal suspend fun loadCardImage(context: Context, rawUri: String, maxEdge: Int = CARD_IMAGE_MAX_EDGE): Bitmap =
    loadCardImageEntry(context, rawUri, maxEdge, revision = 0L).bitmap

private suspend fun loadCardImageEntry(context: Context, rawUri: String, maxEdge: Int, revision: Long): CachedCardImage {
    val key = cardImageCacheKey(rawUri, maxEdge, revision)
    cardImageMemoryCache.get(key)?.let { return it }
    val stripe = cardImageStripes[(key.hashCode() and 0x7fffffff) % cardImageStripes.size]
    return stripe.withLock {
        cardImageMemoryCache.get(key)?.let { return@withLock it }
        val entry = imageDecodeSlots.withPermit {
            val activeCloseable = AtomicReference<Closeable?>(null)
            try {
                val bitmap = runWithInterruptibleDecodeTimeout(
                    executor = imageDecodeExecutor,
                    timeoutMs = CARD_IMAGE_DECODE_TIMEOUT_MS,
                    activeCloseable = activeCloseable
                ) {
                    decodeCardImage(context, rawUri, maxEdge, activeCloseable)
                }
                CachedCardImage(bitmap = bitmap, imageBitmap = bitmap.asImageBitmap())
            } catch (_: TimeoutCancellationException) {
                throw IOException("图片读取超时")
            } finally {
                runCatchingCancellable { activeCloseable.getAndSet(null)?.close() }
            }
        }
        cardImageMemoryCache.put(key, entry)
        entry
    }
}

internal fun trimCardImageCache(clearAll: Boolean) {
    if (clearAll) {
        cardImageMemoryCache.evictAll()
    } else {
        cardImageMemoryCache.trimToSize((cardImageMemoryCache.maxSize() / 2).coerceAtLeast(1))
    }
}

private fun ensureDecodeNotInterrupted() {
    if (Thread.currentThread().isInterrupted) throw IOException("图片读取已取消")
}

private fun openRawCardStream(context: Context, uri: Uri, rawUri: String): java.io.InputStream {
    val stream = when (uri.scheme?.lowercase()) {
        null, "", "file" -> File(uri.path ?: rawUri).inputStream()
        "content", "android.resource" -> context.contentResolver.openInputStream(uri)
        else -> throw IOException("不支持的图片来源")
    }
    return stream ?: throw IOException("图片提供方未返回内容")
}

/** Worker-thread decoder. Never retain a provider stream or an activity after decoding. */
private fun decodeCardImage(
    context: Context,
    rawUri: String,
    maxEdge: Int,
    activeCloseable: AtomicReference<Closeable?>
): Bitmap {
    require(maxEdge in 1..CARD_IMAGE_MAX_EDGE)
    val cleanRawUri = rawUri.trim()
    if (cleanRawUri.isEmpty()) throw IOException("图片地址为空")
    val uri = Uri.parse(cleanRawUri)
    fun openStream(): java.io.InputStream {
        ensureDecodeNotInterrupted()
        val stream = openRawCardStream(context, uri, cleanRawUri)
        activeCloseable.getAndSet(stream)?.let { prev -> runCatchingCancellable { prev.close() } }
        if (Thread.currentThread().isInterrupted) {
            runCatchingCancellable { stream.close() }
            throw IOException("图片读取已取消")
        }
        return stream
    }

    if (Build.VERSION.SDK_INT >= 28) {
        try {
            val source = createApi28ImageSource(context, cleanRawUri, uri, activeCloseable, ::openStream)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val (width, height) = cardImageTargetSize(info.size.width, info.size.height, maxEdge)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(width, height)
            }
        } catch (denied: SecurityException) {
            throw denied
        } catch (_: IOException) {
            // Providers with non-seekable descriptors can still offer an ordinary stream.
        }
    }
    val bytes = openStream().use { readCardImageBytes(it) }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "图片格式无法解码或内容不完整" }
    val options = BitmapFactory.Options().apply {
        var sample = 1
        while (bounds.outWidth / sample > maxEdge || bounds.outHeight / sample > maxEdge) sample *= 2
        inSampleSize = sample
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw IOException("图片格式无法解码或内容不完整")
}

@androidx.annotation.RequiresApi(28)
private fun createApi28ImageSource(
    context: Context,
    rawUri: String,
    uri: Uri,
    activeCloseable: AtomicReference<Closeable?>,
    openStream: () -> java.io.InputStream
): ImageDecoder.Source {
    ensureDecodeNotInterrupted()
    fun boundedSource() = ImageDecoder.createSource(ByteBuffer.wrap(openStream().use { readCardImageBytes(it) }))
    return when (uri.scheme?.lowercase()) {
        null, "", "file" -> {
            val file = File(uri.path ?: rawUri)
            val len = if (file.isFile) file.length() else -1L
            if (classifyEncodedImageLength(len) == EncodedImageStrategy.DIRECT_DECODE) {
                ImageDecoder.createSource(file)
            } else boundedSource()
        }
        "content" -> createApi28ContentSource(context, uri, activeCloseable, ::boundedSource)
        "android.resource" -> ImageDecoder.createSource(context.contentResolver, uri)
        else -> throw IOException("不支持的图片来源")
    }
}

@androidx.annotation.RequiresApi(28)
private fun createApi28ContentSource(
    context: Context,
    uri: Uri,
    activeCloseable: AtomicReference<Closeable?>,
    boundedSource: () -> ImageDecoder.Source
): ImageDecoder.Source {
    val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
    if (afd != null) activeCloseable.getAndSet(afd)?.let { prev -> runCatchingCancellable { prev.close() } }
    ensureDecodeNotInterrupted()
    val strategy = classifyEncodedImageLength(afd?.length ?: -1L)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && afd != null && strategy == EncodedImageStrategy.DIRECT_DECODE) {
        return createApi29CallableContentSource(context, uri, afd, activeCloseable)
    }
    if (afd != null) {
        activeCloseable.compareAndSet(afd, null)
        runCatchingCancellable { afd.close() }
    }
    return boundedSource()
}

@androidx.annotation.RequiresApi(29)
private fun createApi29CallableContentSource(
    context: Context,
    uri: Uri,
    initialDescriptor: android.content.res.AssetFileDescriptor,
    activeCloseable: AtomicReference<Closeable?>
): ImageDecoder.Source {
    var initialAfd: android.content.res.AssetFileDescriptor? = initialDescriptor
    return ImageDecoder.createSource {
        ensureDecodeNotInterrupted()
        val current = initialAfd ?: context.contentResolver.openAssetFileDescriptor(uri, "r")
            ?: throw IOException("图片提供方未返回内容")
        initialAfd = null
        activeCloseable.getAndSet(current)?.let { prev ->
            if (prev !== current) runCatchingCancellable { prev.close() }
        }
        ensureDecodeNotInterrupted()
        current
    }
}
