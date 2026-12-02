package com.uzaktanbildirim.mobile

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class P2pVideoFrameSink(
    private val jpegQuality: Int = 88,
    private val onJpegFrame: (ByteArray, Int, Int) -> Unit,
    private val onError: (Throwable) -> Unit = {},
) : VideoSink, AutoCloseable {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile private var nv21Buffer: ByteArray? = null
    @Volatile private var rowBuffer: ByteArray? = null
    private val jpegOutput = ByteArrayOutputStream(256 * 1024)

    override fun onFrame(frame: VideoFrame) {
        if (closed.get() || !busy.compareAndSet(false, true)) {
            return
        }

        frame.retain()
        executor.execute {
            try {
                runCatching {
                    val i420 = frame.buffer.toI420() ?: return@runCatching
                    try {
                        val width = i420.width
                        val height = i420.height
                        val requiredSize = width * height * 3 / 2
                        val nv21 = ensureNv21Buffer(requiredSize)
                        packI420ToNv21(
                            width = width,
                            height = height,
                            dataY = i420.dataY,
                            strideY = i420.strideY,
                            dataU = i420.dataU,
                            strideU = i420.strideU,
                            dataV = i420.dataV,
                            strideV = i420.strideV,
                            target = nv21,
                        )

                        jpegOutput.reset()
                        YuvImage(nv21, ImageFormat.NV21, width, height, null).compressToJpeg(
                            Rect(0, 0, width, height),
                            jpegQuality.coerceIn(45, 95),
                            jpegOutput,
                        )
                        if (!closed.get()) {
                            onJpegFrame(jpegOutput.toByteArray(), width, height)
                        }
                    } finally {
                        i420.release()
                    }
                }.onFailure { error ->
                    if (!closed.get()) {
                        onError(error)
                    }
                }
            } finally {
                frame.release()
                busy.set(false)
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            executor.shutdownNow()
            nv21Buffer = null
            rowBuffer = null
        }
    }

    private fun ensureNv21Buffer(requiredSize: Int): ByteArray {
        val existing = nv21Buffer
        if (existing != null && existing.size >= requiredSize) {
            return existing
        }
        val fresh = ByteArray(requiredSize)
        nv21Buffer = fresh
        return fresh
    }

    private fun ensureRowBuffer(requiredSize: Int): ByteArray {
        val existing = rowBuffer
        if (existing != null && existing.size >= requiredSize) {
            return existing
        }
        val fresh = ByteArray(requiredSize)
        rowBuffer = fresh
        return fresh
    }

    private fun packI420ToNv21(
        width: Int,
        height: Int,
        dataY: ByteBuffer,
        strideY: Int,
        dataU: ByteBuffer,
        strideU: Int,
        dataV: ByteBuffer,
        strideV: Int,
        target: ByteArray,
    ) {
        // Y plane — bulk row copy.
        if (strideY == width) {
            dataY.position(0)
            dataY.get(target, 0, width * height)
        } else {
            for (row in 0 until height) {
                dataY.position(row * strideY)
                dataY.get(target, row * width, width)
            }
        }

        // Interleaved VU plane (NV21 = V, U, V, U ...).
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        val chromaRowBuffer = ensureRowBuffer(chromaWidth)
        var outputOffset = width * height
        for (row in 0 until chromaHeight) {
            dataV.position(row * strideV)
            dataV.get(chromaRowBuffer, 0, chromaWidth)
            var writeIndex = outputOffset
            for (column in 0 until chromaWidth) {
                target[writeIndex] = chromaRowBuffer[column]
                writeIndex += 2
            }

            dataU.position(row * strideU)
            dataU.get(chromaRowBuffer, 0, chromaWidth)
            writeIndex = outputOffset + 1
            for (column in 0 until chromaWidth) {
                target[writeIndex] = chromaRowBuffer[column]
                writeIndex += 2
            }

            outputOffset += chromaWidth * 2
        }
    }
}
