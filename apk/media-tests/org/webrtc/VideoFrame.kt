package org.webrtc
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
interface VideoSink { fun onFrame(frame: VideoFrame) }
class VideoFrame(val buffer: Buffer, val rotation: Int) {
    val refs=AtomicInteger(1)
    fun retain() { check(refs.incrementAndGet()>1) }
    fun release() { check(refs.decrementAndGet()>=1) }
    interface Buffer { fun toI420(): I420Buffer? }
    interface I420Buffer {
        val width: Int; val height: Int
        val dataY: ByteBuffer; val dataU: ByteBuffer; val dataV: ByteBuffer
        val strideY: Int; val strideU: Int; val strideV: Int
        fun release()
    }
}
