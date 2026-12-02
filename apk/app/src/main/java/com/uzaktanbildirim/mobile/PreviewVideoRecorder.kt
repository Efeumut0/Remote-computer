package com.uzaktanbildirim.mobile

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records owned remote-preview snapshots as silent AVC/MP4. No view, decoder texture, Activity,
 * MediaProjection, permissions, audio, or SAF destination is retained by this component.
 *
 * Construction is cheap; the worker initializes the encoder from the first submitted bitmap.
 * [isRecording] includes this waiting-for-first-frame phase. Call [stop] on lifecycle/source
 * changes, then wait for [onFinished] before moving/copying/deleting the file. The callback is
 * delivered exactly once on the main thread, including asynchronous initialization/finalization
 * errors. Success means EOS was drained, the muxer closed, and MediaExtractor read AVC sample metadata.
 * The caller owns cleanup of the temporary file on failure (which may contain a partial MP4).
 * Stopping without any snapshots reports an error, never an empty successful recording.
 *
 * Input is capped at 10 fps with at most one pending bitmap plus one being encoded. Every
 * [submitBitmap] call transfers exclusive ownership, even after stop or if the frame is dropped;
 * do not reuse the bitmap or submit a drawable's shared backing bitmap. Use an ARGB_8888 copy.
 * Hardware/recycled bitmaps report an error. For TextureView, request a snapshot at the remote
 * content dimensions when available. The first bitmap fixes the output resolution; subsequent
 * aspect/size changes are fitted inside that canvas with black bars. Codec alignment adds padding
 * without reducing the source resolution. Unsupported initial resolutions fail explicitly.
 *
 * Example:
 * ```
 * val recorder = PreviewVideoRecorder(tempFile) { file, error -> /* parent copies to SAF */ }
 * recorder.submitBitmap(ownedSnapshot) // UI capture only; encoding is on the worker
 * recorder.stop()                      // nonblocking, safe to call repeatedly
 * ```
 */
class PreviewVideoRecorder(
    private val outputFile: File,
    private val onFinished: (File?, Throwable?) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stopRequested = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    @Volatile private var stopTimeNs: Long? = null
    private val frames = PreviewRecorderFrames<Bitmap>(FRAME_RATE) { if (!it.isRecycled) it.recycle() }

    val isRecording: Boolean get() = !stopRequested.get() && !finished.get()

    init {
        Thread({ record() }, "PreviewVideoRecorder").start()
    }

    /** Consumes [bitmap] on every path. Timestamp must use the System.nanoTime() time base. */
    fun submitBitmap(bitmap: Bitmap, captureTimeNs: Long = System.nanoTime()) {
        frames.offer(bitmap, captureTimeNs)
    }

    /** Stops accepting input immediately, encodes the last pending snapshot, then finalizes MP4. */
    fun stop() {
        stopTimeNs = stopTimeNs ?: System.nanoTime()
        stopRequested.set(true)
        frames.close()
    }

    private fun record() {
        var encoder: Encoder? = null
        var failure: Throwable? = null
        try {
            val timeline = PreviewRecorderTimeline()
            while (true) {
                val frame = frames.take(20)
                if (frame != null) {
                    val bitmap = frame.value
                    try {
                        check(!bitmap.isRecycled) { "Submitted preview bitmap is already recycled" }
                        require(bitmap.config != Bitmap.Config.HARDWARE) {
                            "Submit a software ARGB_8888 snapshot, not a hardware bitmap"
                        }
                        val current = encoder ?: Encoder().also {
                            encoder = it // Release partial initialization on every failure.
                            it.open(bitmap.width, bitmap.height)
                        }
                        current.drain(false)
                        current.draw(bitmap, timeline.presentationTimeUs(frame.captureTimeNs))
                        current.drain(false)
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                } else {
                    encoder?.drain(false)
                }
                if (frames.isDrained) break
            }
            val current = encoder ?: throw IOException("No preview frames were recorded")
            current.finish(timeline.presentationTimeUs(stopTimeNs ?: System.nanoTime()))
        } catch (error: Throwable) {
            failure = error
        } finally {
            stopRequested.set(true)
            frames.discard()
            failure = encoder?.release(failure) ?: failure
        }
        if (failure == null) {
            try {
                verifyFinalizedFile()
            } catch (error: Throwable) {
                failure = error
            }
        }
        finished.set(true)
        val resultError = failure
        mainHandler.post { onFinished(if (resultError == null) outputFile else null, resultError) }
    }

    private fun verifyFinalizedFile() {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(outputFile.absolutePath)
            check(extractor.trackCount == 1) { "Finalized preview MP4 has no unique video track" }
            val format = extractor.getTrackFormat(0)
            check(format.getString(MediaFormat.KEY_MIME) == MIME) { "Finalized MP4 is not AVC video" }
            extractor.selectTrack(0)
            check(extractor.sampleTime >= 0 && extractor.sampleTrackIndex == 0) {
                "Finalized preview MP4 contains no readable video sample"
            }
            if (Build.VERSION.SDK_INT >= 28) check(extractor.sampleSize > 0) { "Empty AVC sample" }
        } finally {
            extractor.release()
        }
    }

    private inner class Encoder {
        private var codec: MediaCodec? = null
        private var codecStarted = false
        private var muxer: MediaMuxer? = null
        private var muxerStarted = false
        private var track = -1
        private var samples = 0L
        private var lastWrittenUs = -1L
        private var lastInputUs = -1L
        private var inputSurface: Surface? = null
        private var gl: BitmapSurface? = null
        private val info = MediaCodec.BufferInfo()
        private var width = 0
        private var height = 0

        fun open(sourceWidth: Int, sourceHeight: Int) {
            require(!outputFile.exists() || (outputFile.isFile && outputFile.length() == 0L)) {
                "Preview output must be a new or empty temporary file"
            }
            var lastError: Throwable? = null
            for (candidate in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (!candidate.isEncoder || !candidate.supportedTypes.any { it.equals(MIME, true) }) continue
                var attempted: MediaCodec? = null
                var surface: Surface? = null
                try {
                    val caps = candidate.getCapabilitiesForType(MIME)
                    if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats) continue
                    val video = caps.videoCapabilities ?: continue
                    val size = PreviewRecorderGeometry.alignedSize(
                        sourceWidth, sourceHeight, video.widthAlignment, video.heightAlignment,
                    )
                    if (!video.areSizeAndRateSupported(size.first, size.second, FRAME_RATE.toDouble())) continue
                    val format = MediaFormat.createVideoFormat(MIME, size.first, size.second).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        val bitrate = (size.first.toLong() * size.second * FRAME_RATE / 3)
                            .coerceIn(256_000L, 20_000_000L).toInt()
                        setInteger(MediaFormat.KEY_BIT_RATE, video.bitrateRange.clamp(bitrate))
                        setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                        // Baseline prevents frame reordering and is widely playable, including API 26.
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                        if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                    }
                    attempted = MediaCodec.createByCodecName(candidate.name)
                    attempted.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    surface = attempted.createInputSurface()
                    attempted.start()
                    codec = attempted
                    codecStarted = true
                    inputSurface = surface
                    width = size.first
                    height = size.second
                    break
                } catch (error: Exception) {
                    lastError = error
                    runCatching { surface?.release() }.exceptionOrNull()?.let { error.addSuppressed(it) }
                    runCatching { attempted?.release() }.exceptionOrNull()?.let { error.addSuppressed(it) }
                }
            }
            if (codec == null) throw IOException(
                "No AVC surface encoder supports ${sourceWidth}x$sourceHeight at $FRAME_RATE fps; resolution was not reduced",
                lastError,
            )
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            gl = BitmapSurface()
            checkNotNull(gl).open(checkNotNull(inputSurface))
        }

        fun draw(bitmap: Bitmap, presentationTimeUs: Long) {
            checkNotNull(gl).draw(bitmap, width, height, presentationTimeUs * 1_000)
            lastInputUs = presentationTimeUs
        }

        fun drain(endOfStream: Boolean) {
            val codec = checkNotNull(codec)
            val deadlineNs = System.nanoTime() + EOS_TIMEOUT_NS
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted) { "AVC encoder changed its format after MP4 start" }
                        track = checkNotNull(muxer).addTrack(codec.outputFormat)
                        checkNotNull(muxer).start()
                        muxerStarted = true
                    }
                    index >= 0 -> {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        try {
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0) {
                                check(muxerStarted) { "AVC encoder produced data before its format" }
                                check(info.presentationTimeUs > lastWrittenUs) { "AVC timestamps are out of order" }
                                val data = checkNotNull(codec.getOutputBuffer(index))
                                data.position(info.offset)
                                data.limit(info.offset + info.size)
                                checkNotNull(muxer).writeSampleData(track, data, info)
                                lastWrittenUs = info.presentationTimeUs
                                samples++
                            }
                        } finally {
                            codec.releaseOutputBuffer(index, false)
                        }
                        if (eos) {
                            check(endOfStream) { "AVC encoder ended before stop was requested" }
                            return
                        }
                    }
                }
                if (System.nanoTime() >= deadlineNs) throw IOException("Timed out draining the AVC encoder")
            }
        }

        fun finish(endTimeUs: Long) {
            checkNotNull(codec).signalEndOfInputStream()
            drain(true)
            check(samples > 0) { "AVC encoder produced no video samples" }
            // Define the last frame duration explicitly, including a stalled preview until stop.
            // Give single-frame recordings at least one nominal frame's duration.
            info.set(0, 0, maxOf(endTimeUs, lastInputUs + 1_000_000L / FRAME_RATE), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            checkNotNull(muxer).writeSampleData(track, ByteBuffer.allocate(0), info)
        }

        /** Cleanup attempts every resource; muxer.stop/release failures must reach the parent. */
        fun release(original: Throwable?): Throwable? {
            var failure = original
            fun attempt(action: () -> Unit) {
                try { action() } catch (error: Throwable) {
                    if (failure == null) failure = error else if (failure !== error) failure?.addSuppressed(error)
                }
            }
            // Closing the muxer writes the MP4 moov atom before the completion callback.
            if (muxerStarted) attempt { muxer?.stop() }
            attempt { muxer?.release() }
            attempt { gl?.release() }
            if (codecStarted) attempt { codec?.stop() }
            attempt { codec?.release() }
            attempt { inputSurface?.release() }
            return failure
        }
    }

    /** Private EGL context: bitmap pixels are uploaded, never decoder-owned GL textures. */
    private class BitmapSurface {
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var program = 0
        private var texture = 0
        private var position = -1
        private var uv = -1
        private var scale = -1
        private val vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            // Bitmap row zero is the top; map it to the top of the encoded frame.
            put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f))
            position(0)
        }

        fun open(input: Surface) {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY) { "No EGL display for preview recorder" }
            check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)) { "Cannot initialize EGL" }
            val attributes = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) {
                "No recordable EGL config"
            }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "Cannot create recorder EGL context" }
            surface = EGL14.eglCreateWindowSurface(display, configs[0], input, intArrayOf(EGL14.EGL_NONE), 0)
            check(surface != EGL14.EGL_NO_SURFACE) { "Cannot create encoder EGL surface" }
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "Cannot activate recorder EGL context" }
            val vertex = shader(GLES20.GL_VERTEX_SHADER, """
                attribute vec2 aPosition;
                attribute vec2 aUv;
                uniform vec2 uScale;
                varying vec2 vUv;
                void main() { gl_Position = vec4(aPosition * uScale, 0.0, 1.0); vUv = aUv; }
            """.trimIndent())
            var fragment = 0
            try {
                fragment = shader(GLES20.GL_FRAGMENT_SHADER, """
                    precision mediump float;
                    uniform sampler2D uTexture;
                    varying vec2 vUv;
                    void main() { gl_FragColor = texture2D(uTexture, vUv); }
                """.trimIndent())
                program = GLES20.glCreateProgram()
                GLES20.glAttachShader(program, vertex)
                GLES20.glAttachShader(program, fragment)
                GLES20.glLinkProgram(program)
                val status = IntArray(1)
                GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
                check(status[0] == GLES20.GL_TRUE) { "Recorder shader link failed: ${GLES20.glGetProgramInfoLog(program)}" }
            } finally {
                GLES20.glDeleteShader(vertex)
                if (fragment != 0) GLES20.glDeleteShader(fragment)
            }
            position = GLES20.glGetAttribLocation(program, "aPosition")
            uv = GLES20.glGetAttribLocation(program, "aUv")
            scale = GLES20.glGetUniformLocation(program, "uScale")
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            texture = textures[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            checkGl()
        }

        fun draw(bitmap: Bitmap, width: Int, height: Int, presentationTimeNs: Long) {
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
            val fit = PreviewRecorderGeometry.fitScale(bitmap.width, bitmap.height, width, height)
            GLES20.glUniform2f(scale, fit.first, fit.second)
            vertices.position(0)
            GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 16, vertices)
            GLES20.glEnableVertexAttribArray(position)
            vertices.position(2)
            GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, vertices)
            GLES20.glEnableVertexAttribArray(uv)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            checkGl()
            check(EGLExt.eglPresentationTimeANDROID(display, surface, presentationTimeNs)) { "Cannot timestamp encoder frame" }
            check(EGL14.eglSwapBuffers(display, surface)) { "Cannot submit encoder frame" }
        }

        fun release() {
            if (display == EGL14.EGL_NO_DISPLAY) return
            if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) {
                if (EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
                    if (program != 0) GLES20.glDeleteProgram(program)
                }
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }

        private fun shader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            try {
                GLES20.glShaderSource(shader, source)
                GLES20.glCompileShader(shader)
                val status = IntArray(1)
                GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
                check(status[0] == GLES20.GL_TRUE) { "Recorder shader compilation failed: ${GLES20.glGetShaderInfoLog(shader)}" }
                return shader
            } catch (error: Throwable) {
                GLES20.glDeleteShader(shader)
                throw error
            }
        }

        private fun checkGl() {
            val error = GLES20.glGetError()
            check(error == GLES20.GL_NO_ERROR) { "Preview recorder GL error: 0x${error.toString(16)}" }
        }
    }

    private companion object {
        const val MIME = "video/avc"
        const val FRAME_RATE = 10
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val EOS_TIMEOUT_NS = 10_000_000_000L
    }
}
