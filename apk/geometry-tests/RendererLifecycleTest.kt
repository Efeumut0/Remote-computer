package com.uzaktanbildirim.mobile

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import org.webrtc.*

private class Buffer(override val width: Int, override val height: Int) : VideoFrame.Buffer {
    var refs = 1
    var crops = 0
    val children = mutableListOf<Buffer>()
    override fun retain() { check(refs > 0); refs++ }
    override fun release() { check(refs > 0); refs-- }
    override fun cropAndScale(x: Int, y: Int, w: Int, h: Int, sw: Int, sh: Int): VideoFrame.Buffer {
        check(x == 0 && y == 0 && w == sw && h == sh)
        check(w <= width && h <= height)
        crops++
        return Buffer(w, h).also { children.add(it) }
    }
}

fun rendererLifecycleTests() {
    val renderer = WebRtcTextureRenderer(Context())
    renderer.width = 1000
    renderer.height = 1000
    val surface = SurfaceTexture()
    renderer.surfaceTexture = surface
    renderer.isAvailable = true
    var events = 0
    var callback = 0
    renderer.init(EglBase.Context(), object : RendererCommon.RendererEvents {
        override fun onFirstFrameRendered() { events++ }
        override fun onFrameResolutionChanged(w: Int, h: Int, r: Int) = Unit
    })
    val egl = EglRenderer.latest
    check(egl.presentationTime)
    check(surface.bufferWidth == 1000 && surface.bufferHeight == 1000)
    renderer.resetSession { callback++ }
    renderer.setContentGeometry(1920, 1080, 1920, 1088)
    val buffer = Buffer(1920, 1088)
    val frame = VideoFrame(buffer, 0, 1)
    renderer.onFrame(frame)
    frame.release()
    check(callback == 0 && events == 0) // Decode/submission cannot announce presentation.
    check(surface.bufferWidth == 1920 && surface.bufferHeight == 1080) // Before UI/layout runs.
    Handler.drain()
    check(buffer.crops == 1)
    check(buffer.children.single().refs == 0)
    check(buffer.refs == 0) // A single-output texture decoder must get its buffer back now.
    val firstToken = egl.lastTimestamp
    surface.timestamp = firstToken
    renderer.onSurfaceTextureUpdated(surface)
    renderer.onSurfaceTextureUpdated(surface)
    check(callback == 1 && events == 1)
    renderer.onSurfaceTextureDestroyed(surface)
    renderer.onSurfaceTextureAvailable(surface, 1000, 1000)
    surface.timestamp = egl.lastTimestamp
    renderer.onSurfaceTextureUpdated(surface)
    check(callback == 1 && events == 1) // Surface recreation is not a session reset.
    val point = renderer.imagePointToNormalized(500f, 500f)!!
    check(point == (0.5 to 0.5))
    check(renderer.imagePointToNormalized(500f, 0f) == null)

    renderer.setContentGeometry(1280, 720, 1280, 736) // Stale metadata, keep full decoder frame.
    Handler.drain()
    check(buffer.crops == 1) // Metadata does not retain or replay a decoder-owned texture.
    renderer.setContentGeometry(1920, 1080, 1920, 1088)
    Handler.drain()
    check(buffer.crops == 1 && surface.bufferHeight == 1080)

    renderer.resetSession { callback++ }
    check(buffer.refs == 0)
    surface.timestamp = firstToken
    renderer.onSurfaceTextureUpdated(surface)
    check(callback == 1)
    val full = Buffer(2560, 1440)
    val fullFrame = VideoFrame(full, 90, 1)
    renderer.onFrame(fullFrame)
    fullFrame.release()
    Handler.drain()
    check(surface.bufferWidth == 1440 && surface.bufferHeight == 2560)
    check(full.crops == 0) // resetSession cleared previous geometry.
    renderer.onSurfaceTextureDestroyed(surface)
    check(egl.surfaceReleases == 2)
    val replacement = SurfaceTexture()
    renderer.onSurfaceTextureAvailable(replacement, 1000, 1000)
    check(egl.surfaceCreates == 3)
    val next = VideoFrame(Buffer(2560, 1440), 90, 2)
    renderer.onFrame(next)
    next.release()
    replacement.timestamp = egl.lastTimestamp
    renderer.onSurfaceTextureUpdated(replacement)
    check(callback == 2 && events == 2)
    renderer.clearImage()
    check(full.refs == 0)
    renderer.release()
    renderer.release()
    renderer.init(EglBase.Context(), null)
    check(egl.surfaceCreates == 4) // release reset surfaceCreated even with texture still available.
    renderer.resetSession { callback++ }
    val queued = VideoFrame(Buffer(640, 360), 0, 1)
    renderer.onFrame(queued)
    queued.release()
    renderer.release()
    Handler.drain() // Posted resolution updates cannot revive a released renderer.

    renderer.init(EglBase.Context(), null)
    egl.failSubmission = true
    val failedBuffer = Buffer(1280, 720)
    val failedFrame = VideoFrame(failedBuffer, 0, 1)
    check(runCatching { renderer.onFrame(failedFrame) }.isFailure)
    failedFrame.release()
    renderer.clearImage()
    check(failedBuffer.refs == 0) // The wrapper's retained reference is released on failure too.
    egl.failSubmission = false
    val concurrentBuffers = java.util.Collections.synchronizedList(mutableListOf<Buffer>())
    val decodeError = java.util.concurrent.atomic.AtomicReference<Throwable?>()
    val decode = Thread {
        try {
        repeat(100) {
            val b = Buffer(640 + it, 360)
            concurrentBuffers.add(b)
            val f = VideoFrame(b, 0, it.toLong())
            renderer.onFrame(f)
            f.release()
        }
        } catch (error: Throwable) {
            decodeError.set(error)
        }
    }
    decode.start()
    repeat(20) { renderer.resetSession { callback++ } }
    renderer.release()
    decode.join()
    check(decodeError.get() == null) { "Concurrent decoder failed: ${decodeError.get()}" }
    Handler.drain()
    check(concurrentBuffers.all { it.refs == 0 })

    renderer.surfaceTexture = null
    renderer.isAvailable = false
    renderer.init(EglBase.Context(), null)
    val beforeSurface = Buffer(1920, 1088)
    val earlyFrame = VideoFrame(beforeSurface, 0, 3)
    renderer.onFrame(earlyFrame)
    earlyFrame.release()
    check(beforeSurface.refs == 0) { "Missing surface must not hold the decoder's only texture" }
    renderer.resetSession { }
    val zeroSizeSurface = SurfaceTexture()
    renderer.width = 0
    renderer.height = 0
    renderer.onSurfaceTextureAvailable(zeroSizeSurface, 0, 0)
    check(zeroSizeSurface.bufferWidth == 1 && zeroSizeSurface.bufferHeight == 1)
    renderer.release()
    println("PASS: renderer lifecycle, pre-layout buffer resize, crop guard, ownership, presentation, reinit")
}
