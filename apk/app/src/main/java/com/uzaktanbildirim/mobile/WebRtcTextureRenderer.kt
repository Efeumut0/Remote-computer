package com.uzaktanbildirim.mobile

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.RendererCommon
import org.webrtc.ThreadUtils
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch

/** TextureView keeps zoom/pan within parent clipping. Shared state is guarded by [stateLock]. */
class WebRtcTextureRenderer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : TextureView(context, attrs), VideoSink, TextureView.SurfaceTextureListener {
    private val eglRenderer = EglRenderer("PreviewTextureRenderer")
    private val layoutMeasure = RendererCommon.VideoLayoutMeasure()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private val frameGate = PreviewFrameGate()
    private var rendererEvents: RendererCommon.RendererEvents? = null
    private var firstFrameCallback: (() -> Unit)? = null
    private var initialized = false
    var onFramePresented: (() -> Unit)? = null
    private var surfaceCreated = false
    private var activeSurface: SurfaceTexture? = null
    private var contentGeometry: PreviewGeometry.Content? = null
    private var generation = 0L
    private data class Dimensions(val width: Int, val height: Int, val rotation: Int) {
        val rotatedWidth get() = if (rotation % 180 == 0) width else height
        val rotatedHeight get() = if (rotation % 180 == 0) height else width
    }
    private var dimensions = Dimensions(0, 0, 0)

    init {
        layoutMeasure.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        isOpaque = false
    }

    fun init(sharedContext: EglBase.Context, events: RendererCommon.RendererEvents?) {
        checkMainThread()
        synchronized(stateLock) {
            if (initialized) return
            // Carry a local token to SurfaceTexture; source timestamps need not be unique across tracks.
            eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer(), true)
            rendererEvents = events
            initialized = true
            surfaceTextureListener = this
            if (isAvailable) surfaceTexture?.let { createSurfaceLocked(it, width, height) }
        }
    }

    fun release() {
        checkMainThread()
        synchronized(stateLock) {
            generation++
            firstFrameCallback = null
            rendererEvents = null
            contentGeometry = null
            dimensions = Dimensions(0, 0, 0)
            frameGate.reset()
            surfaceTextureListener = null
            activeSurface = null
            surfaceCreated = false
            if (!initialized) return
            initialized = false
            eglRenderer.release()
        }
    }

    /** Call on main before adding this sink on EVERY attach, including reused renderers. */
    fun resetSession(onFirstFrameRendered: () -> Unit) {
        checkMainThread()
        synchronized(stateLock) {
            generation++
            contentGeometry = null
            dimensions = Dimensions(0, 0, 0)
            frameGate.reset()
            firstFrameCallback = onFirstFrameRendered
            if (initialized) eglRenderer.clearImage()
            updateSurfaceGeometryLocked()
        }
        requestLayout()
    }

    /** Unrotated decoder coordinates; content begins at (0,0), padding is right/bottom. */
    fun setContentGeometry(contentWidth: Int, contentHeight: Int, encodedWidth: Int, encodedHeight: Int) {
        synchronized(stateLock) {
            contentGeometry = PreviewGeometry.content(contentWidth, contentHeight, encodedWidth, encodedHeight)
            // Apply to the next frame. Holding a decoder texture until another frame arrives
            // deadlocks decoders which can expose only one texture at a time.
        }
    }

    fun setScalingType(scalingType: RendererCommon.ScalingType) {
        checkMainThread()
        synchronized(stateLock) { layoutMeasure.setScalingType(scalingType) }
        requestLayout()
    }

    fun clearImage() {
        synchronized(stateLock) {
            frameGate.discardPending()
            if (initialized) eglRenderer.clearImage()
        }
    }

    override fun onFrame(frame: VideoFrame) {
        synchronized(stateLock) {
            if (!initialized) return
            // EGL owns only its pending draw reference and releases it after drawing.
            // Never keep a second source-frame reference in this view.
            renderFrameLocked(frame)
        }
    }

    private fun renderFrameLocked(frame: VideoFrame) {
        val buffer = frame.buffer
        val crop = contentGeometry?.takeIf { it.matches(buffer.width, buffer.height) }
        val w = crop?.width ?: buffer.width
        val h = crop?.height ?: buffer.height
        if (w <= 0 || h <= 0) return
        val next = Dimensions(w, h, frame.rotation)
        if (next != dimensions) {
            dimensions = next
            // SurfaceTexture's native buffer operation is thread-safe. Do it before enqueueing
            // this frame, so even the first frame at a new resolution uses its native aspect.
            activeSurface?.setDefaultBufferSize(next.rotatedWidth, next.rotatedHeight)
            eglRenderer.setLayoutAspectRatio(next.rotatedWidth.toFloat() / next.rotatedHeight)
            val session = generation
            uiHandler.post {
                synchronized(stateLock) {
                    if (!initialized || session != generation || dimensions != next) return@post
                    // Resolution can change without changing the measured view's layout.
                    updateSurfaceGeometryLocked()
                    rendererEvents?.onFrameResolutionChanged(w, h, next.rotation)
                    requestLayout()
                }
            }
        }
        if (!surfaceCreated) return
        val ownedBuffer = if (crop != null && (w != buffer.width || h != buffer.height)) {
            buffer.cropAndScale(0, 0, w, h, w, h)
        } else {
            buffer.retain()
            buffer
        }
        val rendered = VideoFrame(ownedBuffer, frame.rotation, frameGate.submit())
        try {
            eglRenderer.onFrame(rendered) // EGL retains its pending reference.
        } finally {
            rendered.release()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        synchronized(stateLock) {
            if (dimensions.width == 0 || dimensions.height == 0) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            } else {
                val size = layoutMeasure.measure(widthMeasureSpec, heightMeasureSpec,
                    dimensions.rotatedWidth, dimensions.rotatedHeight)
                setMeasuredDimension(size.x, size.y)
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        synchronized(stateLock) { updateSurfaceGeometryLocked() }
    }

    /** Local view coordinates, after Android has inverted external scale/translation properties. */
    fun imagePointToNormalized(x: Float, y: Float): Pair<Double, Double>? = synchronized(stateLock) {
        val rect = PreviewGeometry.fit(width, height, dimensions.rotatedWidth, dimensions.rotatedHeight)
            ?: return@synchronized null
        PreviewGeometry.normalized(rect, x, y)
    }

    private fun updateSurfaceGeometryLocked(fallbackWidth: Int = width, fallbackHeight: Int = height) {
        val w = dimensions.rotatedWidth.takeIf { it > 0 } ?: fallbackWidth.coerceAtLeast(1)
        val h = dimensions.rotatedHeight.takeIf { it > 0 } ?: fallbackHeight.coerceAtLeast(1)
        activeSurface?.setDefaultBufferSize(w, h)
        if (initialized) eglRenderer.setLayoutAspectRatio(w.toFloat() / h)
        val rect = PreviewGeometry.fit(width, height, w, h) ?: return
        val matrix = Matrix()
        matrix.setScale(rect.width / width, rect.height / height)
        matrix.postTranslate(rect.left, rect.top)
        setTransform(matrix)
    }

    private fun createSurfaceLocked(surface: SurfaceTexture, width: Int, height: Int) {
        if (!initialized || surfaceCreated) return
        activeSurface = surface
        updateSurfaceGeometryLocked(width, height)
        eglRenderer.createEglSurface(surface)
        surfaceCreated = true
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(stateLock) { createSurfaceLocked(surface, width, height) }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(stateLock) {
            if (activeSurface === surface) updateSurfaceGeometryLocked(width, height)
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        synchronized(stateLock) {
            if (activeSurface !== surface) return true
            frameGate.discardPending()
            activeSurface = null
            if (surfaceCreated) {
                surfaceCreated = false
                val latch = CountDownLatch(1)
                eglRenderer.releaseEglSurface { latch.countDown() }
                // Do not hand the texture back to Android while EGL still owns its surface.
                ThreadUtils.awaitUninterruptibly(latch)
            }
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        checkMainThread()
        if (synchronized(stateLock) { initialized && activeSurface === surface }) onFramePresented?.invoke()
        val notification = synchronized(stateLock) {
            if (!initialized || activeSurface !== surface || !frameGate.updated(surface.timestamp)) return
            val callback = firstFrameCallback
            firstFrameCallback = null
            Triple(generation, rendererEvents, callback)
        }
        notification.second?.onFirstFrameRendered()
        // Event handlers may reenter release/reset; suppress the previous session's callback then.
        if (synchronized(stateLock) { initialized && generation == notification.first }) {
            notification.third?.invoke()
        }
    }

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Renderer lifecycle must run on the main thread" }
    }
}
