package com.uzaktanbildirim.mobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class P2pMicrophoneStreamer(
    private val sampleRate: Int = 16000,
    private val onAudioPacket: (ByteArray, Int, Int) -> Boolean,
    private val onStats: (Long, Long) -> Unit = { _, _ -> },
    private val onStopped: (String) -> Unit = {},
    private val onError: (Throwable) -> Unit = {},
) : AutoCloseable {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) {
            return
        }

        executor.execute {
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val packetBytes = sampleRate / 25 * 2
            val bufferBytes = maxOf(minBuffer, packetBytes * 4)
            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
            audioRecord = record

            try {
                record.startRecording()
                val buffer = ByteArray(packetBytes)
                var packets = 0L
                var bytesSent = 0L
                while (running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        val packet = buffer.copyOf(read)
                        if (!onAudioPacket(packet, sampleRate, 1)) {
                            onStopped("P2P DataChannel kapali veya telefon mikrofonu paketi gonderilemedi.")
                            break
                        }
                        packets += 1
                        bytesSent += packet.size
                        if (packets % 25L == 0L) {
                            onStats(packets, bytesSent)
                        }
                    }
                }
            } catch (error: Throwable) {
                onError(error)
            } finally {
                runCatching { record.stop() }
                record.release()
                audioRecord = null
                running.set(false)
                onStopped("Telefon mikrofonu kaydi durdu.")
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { audioRecord?.stop() }
        executor.shutdownNow()
    }
}
