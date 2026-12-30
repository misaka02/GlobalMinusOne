package com.example.globalminusone.system.customcard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Safely decodes inline data URIs, package-local relative images, and whitelisted HTTPS URLs
 * for declarative custom cards using [CustomCardNetworkSecurity] SSRF guards and bounded LruCache.
 */
internal object CustomCardImageLoader {
    const val MAX_INLINE_IMAGE_BYTES = 256 * 1024
    const val MAX_LOCAL_IMAGE_BYTES = 1024 * 1024L
    const val MAX_REMOTE_IMAGE_BYTES = 1_536 * 1024
    const val MAX_DECODE_SIDE_PX = 1024
    const val MAX_DECODED_PIXELS_BUDGET = 1_048_576L // 1024 * 1024 (~4 MiB ARGB_8888)
    const val MAX_RAW_IMAGE_SIDE_PX = 8192
    const val MAX_RAW_IMAGE_PIXELS = 36_000_000L
    private const val MAX_REMOTE_CACHE_KB = 12 * 1024
    private const val MAX_CONCURRENT_PER_CARD = 2
    private const val MAX_GLOBAL_CONCURRENT_DECODES = 3
    private const val MAX_REQUESTS_PER_MINUTE = 12
    private const val RATE_WINDOW_MS = 60_000L
    internal const val REMOTE_CACHE_TTL_MS = 5 * 60_000L
    private const val HTTP_OK_START = 200
    private const val HTTP_OK_END = 299

    internal data class CachedRemoteBitmap(val bitmap: Bitmap, val cachedAtMs: Long) {
        fun isFresh(nowMs: Long = System.nanoTime() / 1_000_000L, ttlMs: Long = REMOTE_CACHE_TTL_MS): Boolean =
            isFreshTimestamp(cachedAtMs, nowMs, ttlMs)

        companion object {
            fun isFreshTimestamp(
                cachedAtMs: Long,
                nowMs: Long = System.nanoTime() / 1_000_000L,
                ttlMs: Long = REMOTE_CACHE_TTL_MS
            ): Boolean = (nowMs - cachedAtMs) in 0L until ttlMs
        }
    }

    private val globalDecodePermits = Semaphore(MAX_GLOBAL_CONCURRENT_DECODES)
    private val inFlightPermits = ConcurrentHashMap<String, Semaphore>()
    private val inFlightByKey = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()
    private val rateLock = Any()
    private val requestTimestampsByCard = HashMap<String, ArrayDeque<Long>>()
    private val cachedKeys = ConcurrentHashMap.newKeySet<String>()

    private val remoteCache = object : LruCache<String, CachedRemoteBitmap>(MAX_REMOTE_CACHE_KB) {
        override fun sizeOf(key: String, value: CachedRemoteBitmap): Int =
            (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)

        override fun entryRemoved(evicted: Boolean, key: String, oldValue: CachedRemoteBitmap, newValue: CachedRemoteBitmap?) {
            if (newValue == null) cachedKeys.remove(key)
        }
    }

    fun clearCache(cardId: String? = null) {
        val clean = cardId?.trim().orEmpty()
        if (clean.isEmpty()) {
            if (cardId == null) {
                cachedKeys.clear()
                remoteCache.evictAll()
            }
            return
        }
        val prefix = "$clean|"
        cachedKeys.filter { it.startsWith(prefix) }.forEach { key ->
            cachedKeys.remove(key)
            remoteCache.remove(key)
        }
    }

    internal fun computeSoftTrimTargetKb(currentKb: Int, entryCount: Int = 2): Int =
        if (entryCount <= 1 || currentKb <= 1) currentKb.coerceAtLeast(0) else (currentKb / 2).coerceAtLeast(1)

    fun trimMemory(clearAll: Boolean) {
        if (clearAll) {
            clearCache(null)
        } else {
            val snapshotCount = remoteCache.snapshot().size
            val currentKb = remoteCache.size()
            if (snapshotCount > 1 && currentKb > 1) {
                remoteCache.trimToSize(computeSoftTrimTargetKb(currentKb, snapshotCount))
            }
        }
    }

    internal fun resetRateLimitsForTest() {
        synchronized(rateLock) { requestTimestampsByCard.clear() }
        inFlightPermits.clear()
        inFlightByKey.clear()
    }

    internal fun tryAcquireCardImageQuota(cardId: String, nowMs: Long = System.nanoTime() / 1_000_000L): Boolean {
        val cleanId = cardId.trim().ifBlank { return false }
        synchronized(rateLock) {
            val history = requestTimestampsByCard.getOrPut(cleanId) { ArrayDeque() }
            while (history.isNotEmpty() && nowMs - history.first() >= RATE_WINDOW_MS) {
                history.removeFirst()
            }
            if (history.size >= MAX_REQUESTS_PER_MINUTE) return false
            history.addLast(nowMs)
            return true
        }
    }

    fun computeSafeImageSampleSize(
        width: Int,
        height: Int,
        maxSidePx: Int = MAX_DECODE_SIDE_PX,
        maxPixels: Long = MAX_RAW_IMAGE_PIXELS,
        maxDecodedPixels: Long = MAX_DECODED_PIXELS_BUDGET
    ): Int? {
        if (width <= 0 || height <= 0) return null
        if (maxOf(width, height) > MAX_RAW_IMAGE_SIDE_PX) return null
        if (width.toLong() * height.toLong() > maxPixels) return null
        var sample = 1
        while (maxOf(width / sample, height / sample) > maxSidePx ||
            (width / sample).toLong() * (height / sample).toLong() > maxDecodedPixels
        ) {
            sample *= 2
        }
        return sample
    }

    fun validateRemoteImageUrl(rawUrl: String, manifest: CustomCardManifest?): Result<URL> {
        if (manifest == null) {
            return Result.failure(IllegalStateException("缺少卡片清单，禁止加载网络图片"))
        }
        return CustomCardNetworkSecurity.validateHttpsUrlForCard(rawUrl, manifest)
    }

    suspend fun loadCardImage(
        rawSrc: String,
        cardDir: File?,
        manifest: CustomCardManifest?,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        forceRefresh: Boolean = false
    ): Bitmap? = withContext(ioDispatcher) {
        val trimmed = rawSrc.trim()
        if (trimmed.isEmpty()) return@withContext null
        when {
            trimmed.startsWith("data:image/", ignoreCase = true) -> decodeDataImageUri(trimmed)
            trimmed.startsWith("https://", ignoreCase = true) -> loadRemoteHttpsImage(trimmed, manifest, forceRefresh)
            trimmed.startsWith("http://", ignoreCase = true) -> null
            else -> loadLocalPackageImage(trimmed, cardDir)
        }
    }

    private suspend fun decodeDataImageUri(rawSrc: String): Bitmap? = runCatchingCancellable {
        val b64 = rawSrc.substringAfter("base64,", "")
        if (b64.isEmpty() || b64.length > MAX_INLINE_IMAGE_BYTES * 2) return@runCatchingCancellable null
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (bytes.size > MAX_INLINE_IMAGE_BYTES) return@runCatchingCancellable null
        globalDecodePermits.withPermit { decodeSampledImageBytes(bytes) }
    }.getOrNull()

    private suspend fun loadLocalPackageImage(rawSrc: String, cardDir: File?): Bitmap? = runCatchingCancellable {
        val dir = cardDir ?: return@runCatchingCancellable null
        val resolved = CustomCardFileOps.resolveContainedFile(dir, rawSrc) ?: return@runCatchingCancellable null
        if (!resolved.isFile || resolved.length() > MAX_LOCAL_IMAGE_BYTES) return@runCatchingCancellable null
        globalDecodePermits.withPermit { decodeSampledImageFile(resolved) }
    }.getOrNull()

    private suspend fun loadRemoteHttpsImage(
        rawUrl: String,
        manifest: CustomCardManifest?,
        forceRefresh: Boolean = false
    ): Bitmap? = runCatchingCancellable {
        val safeManifest = manifest ?: return@runCatchingCancellable null
        val validated = validateRemoteImageUrl(rawUrl, safeManifest).getOrThrow()
        val perms = safeManifest.parsedPermissions().map { it.key }.sorted().joinToString(",")
        val domains = safeManifest.normalizedDomains().sorted().joinToString(",")
        val cacheKey = "${safeManifest.id}|$perms|$domains|$rawUrl"
        if (forceRefresh) remoteCache.remove(cacheKey)
        val lookup: (String) -> Bitmap? = { k ->
            if (forceRefresh) null
            else remoteCache.get(k)?.takeIf { !it.bitmap.isRecycled && it.isFresh() }?.bitmap
        }
        lookup(cacheKey) ?: fetchDeduplicated(cacheKey, safeManifest.id, cachedLookup = lookup) {
            if (!tryAcquireCardImageQuota(safeManifest.id)) return@fetchDeduplicated null
            val bytes = fetchRemoteImageBytes(validated, safeManifest) ?: return@fetchDeduplicated null
            val bmp = globalDecodePermits.withPermit { decodeSampledImageBytes(bytes) } ?: return@fetchDeduplicated null
            if (bmp.allocationByteCount <= MAX_REMOTE_CACHE_KB * 512) {
                cachedKeys.add(cacheKey)
                remoteCache.put(cacheKey, CachedRemoteBitmap(bmp, System.nanoTime() / 1_000_000L))
            }
            bmp
        }
    }.getOrNull()

    internal suspend fun fetchDeduplicated(
        cacheKey: String,
        cardId: String,
        cachedLookup: (String) -> Bitmap? = { remoteCache.get(it)?.bitmap },
        fetcher: suspend () -> Bitmap?
    ): Bitmap? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val mine = CompletableDeferred<Bitmap?>()
            val existing = inFlightByKey.putIfAbsent(cacheKey, mine)
            if (existing != null) {
                try {
                    return existing.await()?.takeUnless { it.isRecycled }
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            var result: Bitmap? = null
            var cancelledByLeader: CancellationException? = null
            try {
                val sem = inFlightPermits.getOrPut(cardId) { Semaphore(MAX_CONCURRENT_PER_CARD) }
                result = sem.withPermit {
                    cachedLookup(cacheKey)?.takeUnless { it.isRecycled } ?: fetcher()
                }
                return result
            } catch (cancelled: CancellationException) {
                cancelledByLeader = cancelled
                throw cancelled
            } finally {
                inFlightByKey.remove(cacheKey, mine)
                if (cancelledByLeader != null) mine.cancel(cancelledByLeader) else mine.complete(result)
            }
        }
    }

    private fun fetchRemoteImageBytes(initialUrl: URL, manifest: CustomCardManifest): ByteArray? {
        var currentUrl = initialUrl
        var source = DeclarativeHttpSource(url = initialUrl.toString(), method = "GET")
        var hops = 0
        while (true) {
            val addresses = CustomCardNetworkSecurity.verifyAndListPublicAddresses(currentUrl.host)
            val conn = CustomCardNetworkSecurity.openPinnedGetWithFallback(currentUrl, addresses, source)
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    hops++
                    require(hops <= CustomCardNetworkSecurity.MAX_REDIRECT_HOPS) { "图片重定向次数过多" }
                    val (nextUrl, nextSource) = CustomCardNetworkSecurity.resolveRedirectStep(
                        currentUrl, code, conn.getHeaderField("Location").orEmpty(), source, manifest
                    )
                    currentUrl = nextUrl
                    source = nextSource
                    continue
                }
                if (code !in HTTP_OK_START..HTTP_OK_END) return null
                return readCappedBytes(conn.inputStream, MAX_REMOTE_IMAGE_BYTES)
            } finally {
                conn.disconnect()
            }
        }
    }

    internal fun readCappedBytes(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        var zeroReads = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) {
                    zeroReads++
                    require(zeroReads <= 64) { "图片响应流连续空读异常" }
                    continue
                }
                zeroReads = 0
                total += n
                require(total <= maxBytes) { "图片响应体超过字节上限" }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun decodeSampledImageBytes(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeSafeImageSampleSize(bounds.outWidth, bounds.outHeight) ?: return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return clampDecodedBitmapDimensions(decoded)
    }

    private fun decodeSampledImageFile(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = computeSafeImageSampleSize(bounds.outWidth, bounds.outHeight) ?: return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return clampDecodedBitmapDimensions(decoded)
    }

    private fun clampDecodedBitmapDimensions(src: Bitmap): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= MAX_DECODE_SIDE_PX) return src
        val ratio = MAX_DECODE_SIDE_PX.toFloat() / maxSide.toFloat()
        val dstW = (src.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (src.height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, dstW, dstH, true)
        if (scaled !== src && !src.isRecycled) src.recycle()
        return scaled
    }
}
