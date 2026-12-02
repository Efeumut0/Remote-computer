package com.uzaktanbildirim.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** One conversion in flight, no pending textures. [onBitmap] consumes exclusive bitmap ownership.
 * The source frame is released before delivery. Closing drains the accepted worker so every
 * retained decoder buffer is released even when close races with executor submission.
 */
class RecordingFrameSink(
    private val onBitmap: (Bitmap) -> Unit,
    private val onError: (Throwable) -> Unit = {},
) : VideoSink, AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private var closed = false
    private var busy = false
    private var lastAcceptedNs: Long? = null
    @Volatile private var contentSize = 0 to 0
    private var pixels = IntArray(0) // worker-owned scratch only

    fun setContentSize(width: Int, height: Int) { contentSize = width to height }

    private fun accept(): Boolean = synchronized(lock) {
        val now = System.nanoTime()
        if (closed || busy || lastAcceptedNs?.let { now - it < 100_000_000L } == true) false
        else { busy = true; lastAcceptedNs = now; true }
    }

    override fun onFrame(frame: VideoFrame) {
        if (!accept()) return
        frame.retain()
        try {
            executor.execute {
                var bitmap: Bitmap? = null
                try {
                    try {
                        val i420 = frame.buffer.toI420() ?: error("Video karesi I420'ye donusturulemedi")
                        try {
                            val size = contentSize
                            val hasCrop = size.first in 1..i420.width && size.second in 1..i420.height
                            val width = if (hasCrop) size.first else i420.width
                            val height = if (hasCrop) size.second else i420.height
                            if (pixels.size < width * height) pixels = IntArray(width * height)
                            RecordingPixels.convert(i420.dataY, i420.strideY, i420.dataU, i420.strideU,
                                i420.dataV, i420.strideV, width, height, frame.rotation, pixels)
                            val rotated = frame.rotation % 180 != 0
                            bitmap = Bitmap.createBitmap(pixels, if (rotated) height else width,
                                if (rotated) width else height, Bitmap.Config.ARGB_8888)
                        } finally { i420.release() }
                    } finally { frame.release() }
                    deliver(bitmap)
                    bitmap = null
                } catch (error: Throwable) { report(error) }
                finally { bitmap?.recycle(); synchronized(lock) { busy = false } }
            }
        } catch (_: RejectedExecutionException) {
            frame.release()
            synchronized(lock) { busy = false }
        }
    }

    fun submitJpeg(bytes: ByteArray, width: Int, height: Int) {
        if (bytes.isEmpty() || !accept()) return
        try {
            executor.execute {
                var bitmap: Bitmap? = null
                try {
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
                        ?: error("Kayit JPEG karesi acilamadi")
                    deliver(bitmap)
                    bitmap = null
                } catch (error: Throwable) { report(error) }
                finally { bitmap?.recycle(); synchronized(lock) { busy = false } }
            }
        } catch (_: RejectedExecutionException) { synchronized(lock) { busy = false } }
    }

    private fun deliver(bitmap: Bitmap?) {
        if (bitmap == null) return
        synchronized(lock) {
            if (closed) bitmap.recycle() else onBitmap(bitmap)
        }
    }
    private fun report(error: Throwable) { synchronized(lock) { if (!closed) onError(error) } }
    override fun close() {
        synchronized(lock) { if (closed) return; closed = true }
        // Do not shutdownNow: an already accepted task owns a retained decoder frame.
        executor.shutdown()
    }
}
