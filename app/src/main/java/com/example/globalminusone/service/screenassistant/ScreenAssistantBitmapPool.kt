package com.example.globalminusone.service.screenassistant

import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import com.example.globalminusone.screenassistant.SubImageResult
import java.util.IdentityHashMap

/**
 * Ownership-safe lease counter for shared Bitmaps read by UI drawing and background
 * OCR/inpaint/export workers. Retiring a lease defers recycling until active readers drop to zero.
 */
internal class ManagedBitmapLease<T>(
    val value: T,
    private val onRecycle: (T) -> Unit
) {
    private val lock = Any()
    private var activeReaders = 0
    private var retired = false
    private var recycled = false

    val isRecycled: Boolean get() = synchronized(lock) { recycled }

    fun tryAcquire(): Boolean = synchronized(lock) {
        if (retired || recycled) return@synchronized false
        activeReaders++
        true
    }

    fun release() {
        var recycleNow = false
        synchronized(lock) {
            if (activeReaders > 0) activeReaders--
            if (retired && activeReaders == 0 && !recycled) {
                recycled = true
                recycleNow = true
            }
        }
        if (recycleNow) onRecycle(value)
    }

    fun retire() {
        var recycleNow = false
        synchronized(lock) {
            if (!retired) retired = true
            if (activeReaders == 0 && !recycled) {
                recycled = true
                recycleNow = true
            }
        }
        if (recycleNow) onRecycle(value)
    }

    inline fun <R> useIfAlive(block: (T) -> R): R? {
        if (!tryAcquire()) return null
        return try {
            block(value)
        } finally {
            release()
        }
    }
}

internal class MidPixelSample(val pixels: IntArray, val width: Int, val height: Int)

internal class ScreenAssistantBitmapTracker(source: Bitmap) {
    val sourceLease: ManagedBitmapLease<Bitmap> = ManagedBitmapLease(source) { bmp ->
        if (!bmp.isRecycled) bmp.recycle()
    }
    private val lock = Any()
    private val subImageLeases = IdentityHashMap<Bitmap, ManagedBitmapLease<Bitmap>>()

    fun replaceSubImages(next: List<SubImageResult>) {
        val nextSet = IdentityHashMap<Bitmap, Unit>(next.size)
        next.forEach { nextSet[it.bitmap] = Unit }
        val toRetire = ArrayList<ManagedBitmapLease<Bitmap>>()
        synchronized(lock) {
            val it = subImageLeases.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (!nextSet.containsKey(entry.key)) {
                    toRetire += entry.value
                    it.remove()
                }
            }
            for (sub in next) {
                val bmp = sub.bitmap
                if (bmp !== sourceLease.value && !subImageLeases.containsKey(bmp)) {
                    subImageLeases[bmp] = ManagedBitmapLease(bmp) { b -> if (!b.isRecycled) b.recycle() }
                }
            }
        }
        toRetire.forEach { it.retire() }
    }

    fun leaseFor(bitmap: Bitmap): ManagedBitmapLease<Bitmap>? =
        if (bitmap === sourceLease.value) sourceLease else synchronized(lock) { subImageLeases[bitmap] }

    fun sampleSourceMidPixels(maxW: Int = 360): MidPixelSample? = sourceLease.useIfAlive { src ->
        if (src.isRecycled || src.width < 16 || src.height < 16) return@useIfAlive null
        val bw = src.width
        val bh = src.height
        val mw = minOf(maxW, bw)
        val mh = ((bh.toFloat() / bw) * mw).toInt().coerceIn(36, 960)
        val scaled = if (bw == mw && bh == mh) src else Bitmap.createScaledBitmap(src, mw, mh, true)
        try {
            if (scaled.isRecycled) null
            else MidPixelSample(IntArray(mw * mh).also { scaled.getPixels(it, 0, mw, 0, 0, mw, mh) }, mw, mh)
        } finally {
            if (scaled !== src && !scaled.isRecycled) scaled.recycle()
        }
    }

    fun recycleDetachedBitmap(bmp: Bitmap?) {
        if (bmp != null && bmp !== sourceLease.value && !bmp.isRecycled) {
            bmp.recycle()
        }
    }

    fun swapInpaintedBitmap(view: View?, previous: Bitmap?) {
        if (previous == null || previous === sourceLease.value) return
        if (view != null) {
            view.post { recycleDetachedBitmap(previous) }
        } else {
            recycleDetachedBitmap(previous)
        }
    }

    fun retireAllAfterViewRemoved(blurred: Bitmap?, inpainted: Bitmap?) {
        recycleDetachedBitmap(blurred)
        recycleDetachedBitmap(inpainted)
        val subLeases = synchronized(lock) {
            subImageLeases.values.toList().also { subImageLeases.clear() }
        }
        subLeases.forEach { it.retire() }
        sourceLease.retire()
    }
}

internal class LeaseAwareImageExportPort(
    private val delegate: ScreenAssistantImageActions.Port<ScreenAssistantImage, Uri>,
    private val tracker: ScreenAssistantBitmapTracker
) : ScreenAssistantImageActions.Port<ScreenAssistantImage, Uri> {
    private suspend inline fun <R> withBitmapLease(image: ScreenAssistantImage, crossinline block: suspend () -> R): R {
        val lease = tracker.leaseFor(image.bitmap)
        if (lease != null) {
            check(lease.tryAcquire()) { "图片已释放" }
            return try {
                block()
            } finally {
                lease.release()
            }
        }
        check(!image.bitmap.isRecycled) { "图片已释放" }
        return block()
    }

    override suspend fun copy(image: ScreenAssistantImage) = withBitmapLease(image) { delegate.copy(image) }
    override suspend fun save(image: ScreenAssistantImage): Boolean = withBitmapLease(image) { delegate.save(image) }
    override suspend fun stash(image: ScreenAssistantImage): Boolean = withBitmapLease(image) { delegate.stash(image) }
    override suspend fun prepareShare(image: ScreenAssistantImage): Uri? =
        withBitmapLease(image) { delegate.prepareShare(image) }

    override fun discardPreparedShare(prepared: Uri) = delegate.discardPreparedShare(prepared)
    override fun share(image: ScreenAssistantImage, prepared: Uri) = delegate.share(image, prepared)
    override fun feedback(message: String) = delegate.feedback(message)
}
