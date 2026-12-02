package com.uzaktanbildirim.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Looper
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dependency-free real-device smoke check. Invoked by PreviewRecorderInstrumentation on its
 * instrumentation worker (never the main thread). Only writes
 * temporary files in that host's cache. Does not access a camera, screen, microphone, or SAF.
 * Tests real AVC encode, MP4 finalization/extraction, decode, colors/orientation, native size,
 * stalled-frame duration, duplicate stop, post-stop bitmap ownership, and empty-session errors.
 */
object PreviewVideoRecorderDeviceCheck {
    fun run(context: Context): String {
        val odd = recordAndVerify(context, 321, 181, 12)
        val large = recordAndVerify(context, 2560, 1440, 24)
        return "$odd\n$large"
    }

    private fun recordAndVerify(context: Context, sourceWidth: Int, sourceHeight: Int, frameCount: Int): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Run device check off the main thread" }
        val output = File.createTempFile("preview-recorder-check-", ".mp4", context.cacheDir)
        val empty = File.createTempFile("preview-recorder-empty-", ".mp4", context.cacheDir)
        try {
            val done = CountDownLatch(1)
            val callbacks = AtomicInteger()
            var saved: File? = null
            var failure: Throwable? = null
            val recorder = PreviewVideoRecorder(output) { file, error ->
                check(Looper.myLooper() == Looper.getMainLooper())
                callbacks.incrementAndGet()
                saved = file
                failure = error
                done.countDown()
            }
            try {
                repeat(frameCount) { index ->
                    val bitmap = Bitmap.createBitmap(sourceWidth, sourceHeight, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.scale(sourceWidth / 320f, sourceHeight / 181f)
                    val paint = Paint()
                    paint.color = Color.RED
                    canvas.drawRect(0f, 0f, 320f, 90f, paint)
                    paint.color = Color.BLUE
                    canvas.drawRect(0f, 90f, 320f, 181f, paint)
                    paint.color = Color.GREEN
                    canvas.drawRect(0f, 0f, 32f, 181f, paint)
                    paint.color = Color.WHITE
                    canvas.drawRect(250f + index, 70f, 270f + index, 110f, paint)
                    recorder.submitBitmap(bitmap)
                    Thread.sleep(110)
                }
                Thread.sleep(450) // Last frame should remain on screen through this stall.
            } finally {
                recorder.stop()
                recorder.stop()
            }
            check(!recorder.isRecording)
            val late = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            recorder.submitBitmap(late)
            check(late.isRecycled)
            check(done.await(30, TimeUnit.SECONDS)) { "Recorder completion timed out" }
            failure?.let { throw AssertionError("Real device encode failed", it) }
            check(saved == output && callbacks.get() == 1 && output.length() > 0)

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(output.absolutePath)
                check(extractor.trackCount == 1)
                val format = extractor.getTrackFormat(0)
                check(format.getString(MediaFormat.KEY_MIME) == "video/avc")
                val width = format.getInteger(MediaFormat.KEY_WIDTH)
                val height = format.getInteger(MediaFormat.KEY_HEIGHT)
                check(width >= sourceWidth && height >= sourceHeight && width % 2 == 0 && height % 2 == 0)
                check(format.getLong(MediaFormat.KEY_DURATION) >= 1_500_000L)
                extractor.selectTrack(0)
                var previousUs = -1L
                var samples = 0
                while (extractor.sampleTime >= 0) {
                    check(extractor.sampleTime > previousUs)
                    previousUs = extractor.sampleTime
                    samples++
                    if (!extractor.advance()) break
                }
                check(samples >= 2) { "Expected multiple playable frames" }
            } finally {
                extractor.release()
            }

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(output.absolutePath)
                val decoded = checkNotNull(retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
                try {
                    val top = decoded.getPixel(decoded.width / 2, decoded.height / 4)
                    val bottom = decoded.getPixel(decoded.width / 2, decoded.height * 3 / 4)
                    val left = decoded.getPixel(decoded.width / 20, decoded.height / 2)
                    check(Color.red(top) > 150 && Color.blue(top) < 100) { "Top red marker was flipped or recolored" }
                    check(Color.blue(bottom) > 150 && Color.red(bottom) < 100) { "Bottom blue marker was flipped or recolored" }
                    check(Color.green(left) > 150 && Color.red(left) < 100) { "Left marker was mirrored or recolored" }
                } finally {
                    decoded.recycle()
                }
            } finally {
                retriever.release()
            }

            val emptyDone = CountDownLatch(1)
            var emptyError: Throwable? = null
            PreviewVideoRecorder(empty) { file, error ->
                check(file == null)
                emptyError = error
                emptyDone.countDown()
            }.stop()
            check(emptyDone.await(15, TimeUnit.SECONDS) && emptyError != null)
            return "PASS ${sourceWidth}x$sourceHeight: AVC MP4 encode/extract/decode, colors/orientation, native size, duration, stop and ownership"
        } finally {
            output.delete()
            empty.delete()
        }
    }
}
