package org.webrtc
import android.graphics.SurfaceTexture
import android.graphics.Point
import java.util.concurrent.CountDownLatch
class EglBase { class Context; companion object { val CONFIG_PLAIN=intArrayOf() } }
class GlRectDrawer
interface VideoSink { fun onFrame(frame: VideoFrame) }
class VideoFrame(val buffer: Buffer, val rotation: Int, val timestampNs: Long) {
    interface Buffer {
        val width: Int
        val height: Int
        fun retain()
        fun release()
        fun cropAndScale(x: Int, y: Int, w: Int, h: Int, sw: Int, sh: Int): Buffer
    }
    fun retain()=buffer.retain()
    fun release()=buffer.release()
}
class RendererCommon {
    enum class ScalingType { SCALE_ASPECT_FIT }
    interface RendererEvents { fun onFirstFrameRendered(); fun onFrameResolutionChanged(w: Int,h: Int,r: Int) }
    class VideoLayoutMeasure {
        fun setScalingType(type: ScalingType) {}
        fun measure(w: Int,h: Int,fw: Int,fh: Int)=Point(w,h)
    }
}
class EglRenderer(name: String) {
    companion object { lateinit var latest: EglRenderer }
    init { latest=this }
    var surfaceCreates=0; var surfaceReleases=0; var lastTimestamp=0L
    var presentationTime=false
    var failSubmission=false
    fun init(context: EglBase.Context, config: IntArray, drawer: GlRectDrawer, timestamps: Boolean) { presentationTime=timestamps }
    fun createEglSurface(surface: SurfaceTexture) { surfaceCreates++ }
    fun releaseEglSurface(done: () -> Unit) { surfaceReleases++; done() }
    fun release() {}
    fun clearImage() {}
    fun setLayoutAspectRatio(ratio: Float) {}
    fun onFrame(frame: VideoFrame) {
        if (failSubmission) throw IllegalStateException("test submission failure")
        lastTimestamp=frame.timestampNs
        frame.retain()
        frame.release()
    }
}
object ThreadUtils { fun awaitUninterruptibly(latch: CountDownLatch) { latch.await() } }
