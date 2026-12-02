package com.uzaktanbildirim.mobile

import kotlin.math.max

internal object PreviewRecorderGeometry {
    /** Pad outwards so no source pixels are lost to codec alignment. */
    fun alignedSize(width: Int, height: Int, widthAlignment: Int, heightAlignment: Int): Pair<Int, Int> {
        require(width > 0 && height > 0 && widthAlignment > 0 && heightAlignment > 0)
        fun align(value: Int, alignment: Int): Int {
            val multiple = max(2, alignment).toLong()
            val aligned = (value.toLong() + multiple - 1) / multiple * multiple
            require(aligned <= Int.MAX_VALUE)
            return aligned.toInt()
        }
        return align(width, widthAlignment) to align(height, heightAlignment)
    }
    fun fitScale(width: Int, height: Int, outputWidth: Int, outputHeight: Int): Pair<Float, Float> {
        val sourceAspect = width.toDouble() / height
        val outputAspect = outputWidth.toDouble() / outputHeight
        return if (sourceAspect > outputAspect) 1f to (outputAspect / sourceAspect).toFloat()
        else (sourceAspect / outputAspect).toFloat() to 1f
    }
}

/** One pending frame, plus the frame currently owned by the worker. */
internal class PreviewRecorderFrames<T>(frameRate: Int, private val dispose: (T) -> Unit) {
    data class Frame<T>(val value: T, val captureTimeNs: Long)
    private val lock = Object()
    private val intervalNs = 1_000_000_000L / frameRate.also { require(it in 1..60) }
    private var pending: Frame<T>? = null
    private var lastAcceptedNs: Long? = null
    private var closed = false

    fun offer(value: T, captureTimeNs: Long): Boolean = synchronized(lock) {
        val previous = lastAcceptedNs
        if (closed || (previous != null && captureTimeNs - previous < intervalNs)) {
            dispose(value)
            false
        } else {
            pending?.let { dispose(it.value) }
            pending = Frame(value, captureTimeNs)
            lastAcceptedNs = captureTimeNs
            lock.notifyAll()
            true
        }
    }

    fun take(timeoutMs: Long): Frame<T>? = synchronized(lock) {
        if (pending == null && !closed && timeoutMs > 0) lock.wait(timeoutMs)
        pending.also { pending = null }
    }

    val isDrained: Boolean get() = synchronized(lock) { closed && pending == null }

    fun close() = synchronized(lock) { closed = true; lock.notifyAll() }

    fun discard() = synchronized(lock) {
        closed = true
        pending?.let { dispose(it.value) }
        pending = null
        lock.notifyAll()
    }
}

internal class PreviewRecorderTimeline {
    private var originNs: Long? = null
    private var lastUs = -1L

    fun presentationTimeUs(captureTimeNs: Long): Long {
        val origin = originNs ?: captureTimeNs.also { originNs = it }
        return max(lastUs + 1, (captureTimeNs - origin) / 1_000).also { lastUs = it }
    }
}
