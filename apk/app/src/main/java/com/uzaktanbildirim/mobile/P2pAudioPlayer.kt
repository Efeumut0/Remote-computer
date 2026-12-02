package com.uzaktanbildirim.mobile

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.ArrayDeque

class P2pAudioPlayer {
    private companion object {
        private const val MAX_AUDIO_QUEUE_MS = 700
    }

    private val lock = Object()
    private val queue = ArrayDeque<ByteArray>()
    private var audioTrack: AudioTrack? = null
    private var playbackThread: Thread? = null
    private var sampleRate: Int = 0
    private var channels: Int = 0
    private var queuedBytes: Int = 0
    private var running = false

    fun playPcm16(bytes: ByteArray, incomingSampleRate: Int, incomingChannels: Int) {
        if (bytes.isEmpty()) {
            return
        }

        synchronized(lock) {
            ensureTrackLocked(incomingSampleRate, incomingChannels)
            val copy = bytes.copyOf()
            val maxQueuedBytes = sampleRate.coerceAtLeast(8000) *
                channels.coerceAtLeast(1) *
                2 *
                MAX_AUDIO_QUEUE_MS / 1000
            while (queuedBytes + copy.size > maxQueuedBytes && queue.isNotEmpty()) {
                queuedBytes -= queue.removeFirst().size
            }
            queue.addLast(copy)
            queuedBytes += copy.size
            lock.notifyAll()
        }
    }

    fun stop() {
        val threadToJoin: Thread?
        val trackToRelease: AudioTrack?
        synchronized(lock) {
            running = false
            queue.clear()
            queuedBytes = 0
            threadToJoin = playbackThread
            playbackThread = null
            trackToRelease = audioTrack
            audioTrack = null
            sampleRate = 0
            channels = 0
            lock.notifyAll()
        }

        runCatching { threadToJoin?.join(250) }
        runCatching { trackToRelease?.pause() }
        runCatching { trackToRelease?.flush() }
        runCatching { trackToRelease?.release() }
    }

    private fun ensureTrackLocked(incomingSampleRate: Int, incomingChannels: Int) {
        val resolvedSampleRate = incomingSampleRate.coerceAtLeast(8000)
        val resolvedChannels = incomingChannels.coerceAtLeast(1)
        if (audioTrack != null && sampleRate == resolvedSampleRate && channels == resolvedChannels) {
            ensureThreadLocked()
            return
        }

        val oldTrack = audioTrack
        audioTrack = null
        runCatching { oldTrack?.pause() }
        runCatching { oldTrack?.flush() }
        runCatching { oldTrack?.release() }

        sampleRate = resolvedSampleRate
        channels = resolvedChannels
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(sampleRate)
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuffer * 2)
            .build()
            .apply {
                if (state == AudioTrack.STATE_INITIALIZED) {
                    play()
                }
            }
        ensureThreadLocked()
    }

    private fun ensureThreadLocked() {
        if (running && playbackThread?.isAlive == true) {
            return
        }

        running = true
        playbackThread = Thread({ playbackLoop() }, "P2P-Audio-Player").apply {
            isDaemon = true
            start()
        }
    }

    private fun playbackLoop() {
        while (true) {
            val chunk: ByteArray
            val track: AudioTrack?
            synchronized(lock) {
                while (running && queue.isEmpty()) {
                    lock.wait()
                }
                if (!running) {
                    return
                }
                chunk = queue.removeFirst()
                queuedBytes -= chunk.size
                track = audioTrack
            }

            runCatching { track?.write(chunk, 0, chunk.size) }
        }
    }
}
