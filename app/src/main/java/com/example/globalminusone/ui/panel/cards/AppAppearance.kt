package com.example.globalminusone.ui.panel.cards

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.BoundedImageInputStream
import com.example.globalminusone.data.policy.computeBoundedImageSampleSize
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.BoundedMemoryLruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.panel.editor.CardDestinationPicker

internal data class AppMenuEnvironment(val actions: AppCardMenuActions, val destinationPicker: CardDestinationPicker, val pageId: String, val item: ComponentItem)
internal val LocalAppMenuEnvironment = staticCompositionLocalOf<AppMenuEnvironment?> { null }

/** Small user-selected icons only. Decode off the UI thread, sampled, with a bounded process cache. */
internal object UserIconCache {
    private val stripes = Array(8) { Mutex() }
    private val decodeSemaphore = Semaphore(12)
    private val bitmaps = BoundedMemoryLruCache<String, Bitmap>(512)
    private val imageBitmaps = BoundedMemoryLruCache<String, ImageBitmap>(512)
    private val missingUris = BoundedMemoryLruCache<String, Long>(256)
    private const val MISSING_URI_TTL_MS = 60_000L
    private const val TRANSIENT_FAILURE_TTL_MS = 10_000L

    @Volatile
    internal var clockMs: () -> Long = { System.nanoTime() / 1_000_000L }

    private fun cacheKey(uri: String, revision: Long): String = "$revision|${uri.trim()}"

    private fun isNegativeCached(key: String): Boolean {
        val expiresAt = missingUris.get(key) ?: return false
        if (clockMs() >= expiresAt) {
            missingUris.remove(key)
            return false
        }
        return true
    }

    internal fun recordFailure(uri: String, revision: Long, transient: Boolean) {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return
        val ttl = if (transient) TRANSIENT_FAILURE_TTL_MS else MISSING_URI_TTL_MS
        missingUris.put(cacheKey(trimmed, revision), clockMs() + ttl)
    }

    fun peek(uri: String, revision: Long): Bitmap? {
        if (uri.isBlank()) return null
        return bitmaps.get(cacheKey(uri, revision))
    }

    fun peekImageBitmap(uri: String, revision: Long): ImageBitmap? {
        if (uri.isBlank()) return null
        val key = cacheKey(uri, revision)
        imageBitmaps.get(key)?.let { return it }
        val bmp = bitmaps.get(key) ?: return null
        return runCatching { bmp.asImageBitmap() }.getOrNull()?.also { imageBitmaps.put(key, it) }
    }

    fun isKnownMissing(uri: String, revision: Long): Boolean {
        if (uri.isBlank()) return false
        return isNegativeCached(cacheKey(uri, revision))
    }

    fun trimMemory(clearAll: Boolean) {
        imageBitmaps.evictAll()
        if (clearAll) {
            bitmaps.evictAll()
            missingUris.evictAll()
        } else if (bitmaps.size() > 1) {
            bitmaps.trimToSize((bitmaps.size() / 2).coerceAtLeast(1))
        }
    }

    internal fun bitmapCacheCountForTest(): Int = bitmaps.size()

    internal fun seedBitmapForTest(uri: String, revision: Long, bitmap: Bitmap) {
        bitmaps.put(cacheKey(uri.trim(), revision), bitmap)
    }

    private fun decodeBitmap(context: Context, trimmed: String): Bitmap? {
        val parsed = Uri.parse(trimmed)
        when (parsed.scheme) {
            "content" -> Unit
            "file" -> {
                val file = java.io.File(requireNotNull(parsed.path)).canonicalFile
                require(file.isFile && file.toPath().startsWith(context.filesDir.canonicalFile.toPath()))
            }
            else -> error("Unsupported icon location")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(parsed)?.use {
            BitmapFactory.decodeStream(BoundedImageInputStream(it), null, bounds)
        }
        val sample = computeBoundedImageSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx = 192)
            ?: throw IllegalArgumentException("Icon dimensions exceed safe bounds")
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(parsed)?.use {
            BitmapFactory.decodeStream(BoundedImageInputStream(it), null, options)
        }
    }

    suspend fun load(context: Context, uri: String, revision: Long, notify: Boolean = true): Bitmap? {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return null
        val cacheKey = cacheKey(trimmed, revision)
        bitmaps.get(cacheKey)?.let { return it }
        if (isNegativeCached(cacheKey)) return null
        return withContext(Dispatchers.IO) {
            bitmaps.get(cacheKey)?.let { return@withContext it }
            if (isNegativeCached(cacheKey)) return@withContext null
            val stripe = stripes[(cacheKey.hashCode() and 0x7fffffff) % stripes.size]
            stripe.withLock {
                bitmaps.get(cacheKey)?.let { return@withLock it }
                if (isNegativeCached(cacheKey)) return@withLock null
                decodeSemaphore.withPermit {
                    var transientFailure = false
                    val decoded = try {
                        decodeBitmap(context, trimmed)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: java.io.FileNotFoundException) {
                        null
                    } catch (_: SecurityException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    } catch (_: IllegalStateException) {
                        null
                    } catch (_: java.io.IOException) {
                        transientFailure = true
                        null
                    } catch (_: OutOfMemoryError) {
                        transientFailure = true
                        null
                    }
                    if (decoded == null) {
                        recordFailure(trimmed, revision, transient = transientFailure)
                    } else {
                        missingUris.remove(cacheKey)
                        bitmaps.put(cacheKey, decoded)
                        runCatchingCancellable { imageBitmaps.put(cacheKey, decoded.asImageBitmap()) }
                        if (notify) AppAndIntentLauncher.notifyCacheUpdated()
                    }
                    decoded
                }
            }
        }
    }

    suspend fun prewarm(context: Context, uris: Collection<String>, revisions: Map<String, Long>) {
        val pending = uris.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filter { uri ->
                val rev = revisions[uri] ?: 0L
                val key = cacheKey(uri, rev)
                bitmaps.get(key) == null && !isNegativeCached(key)
            }
            .toList()
        if (pending.isEmpty()) return
        val appContext = context.applicationContext ?: context
        withContext(Dispatchers.IO) {
            coroutineScope {
                pending.forEach { uri ->
                    launch { load(appContext, uri, revisions[uri] ?: 0L, notify = false) }
                }
            }
        }
        AppAndIntentLauncher.notifyCacheUpdated()
    }
}

@Composable
internal fun rememberUserIconBitmap(context: Context, uri: String): ImageBitmap? {
    val trimmedUri = uri.trim()
    if (trimmedUri.isEmpty()) return null
    val revisions by remember(context) { MinusOneRepository.getInstance(context).imageAccessRevisions }.collectAsState()
    val cacheGen by AppAndIntentLauncher.cacheGeneration.collectAsState()
    val revision = revisions[trimmedUri] ?: 0L
    val cachedBitmap = remember(trimmedUri, revision, cacheGen) {
        UserIconCache.peekImageBitmap(trimmedUri, revision)
    }
    val panelOpen = LocalPanelOpen.current
    var loadedBitmap by remember(trimmedUri, revision) {
        mutableStateOf(cachedBitmap)
    }
    LaunchedEffect(context, trimmedUri, revision, panelOpen) {
        if (cachedBitmap == null && loadedBitmap == null && !UserIconCache.isKnownMissing(trimmedUri, revision)) {
            val loaded = UserIconCache.load(context.applicationContext ?: context, trimmedUri, revision, notify = false)
            loadedBitmap = UserIconCache.peekImageBitmap(trimmedUri, revision)
                ?: loaded?.let { runCatchingCancellable { it.asImageBitmap() }.getOrNull() }
        }
    }
    return cachedBitmap ?: loadedBitmap
}
