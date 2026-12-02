package com.uzaktanbildirim.mobile

import android.content.Context
import android.util.Base64
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.CandidatePairChangeEvent
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.IceCandidateErrorEvent
import org.webrtc.MediaStreamTrack
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class P2pClient(
    private val context: Context,
    private val store: DeviceStore,
    private val api: WorkerApi,
) {
    private val httpClient = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    fun startSession(
        feature: String,
        options: JSONObject = JSONObject(),
        callbacks: P2pSession.Callbacks = P2pSession.Callbacks(),
        timeoutMs: Long = 12_000,
    ): P2pSession {
        ensureFactory(context)
        val workerUrl = store.workerUrl.ifBlank { throw IllegalStateException("P2P icin Worker URL gerekli.") }
        val ownerToken = store.ownerToken.ifBlank { throw IllegalStateException("P2P icin eslesme gerekli.") }
        val pcId = store.pairedPcId.ifBlank { throw IllegalStateException("P2P icin PC secili olmali.") }
        val sessionId = "p2p-${UUID.randomUUID()}"
        val iceServers = api.getP2pIceServers(workerUrl, ownerToken)

        val startPayload = JSONObject()
            .put("sessionId", sessionId)
            .put("feature", feature)
            .put("options", options)
            .put("iceServers", iceServers)

        val command = api.sendCommandAndAwaitResult(
            workerUrl = workerUrl,
            ownerToken = ownerToken,
            pcId = pcId,
            type = "p2p-start",
            payload = startPayload,
            timeoutMs = 12_000,
            pollIntervalMs = 250,
        )
        val result = command.optJSONObject("result") ?: JSONObject()
        if (!result.optBoolean("success", false)) {
            throw IllegalStateException(result.optString("error", "PC P2P oturumunu baslatamadi."))
        }

        val session = P2pSession(
            sessionId = sessionId,
            feature = feature,
            workerUrl = workerUrl,
            ownerToken = ownerToken,
            pcId = pcId,
            iceServersJson = iceServers,
            options = options,
            httpClient = httpClient,
            callbacks = callbacks,
        )
        session.connect(timeoutMs)
        return session
    }

    fun uploadFile(
        remotePath: String,
        bytes: ByteArray,
        fileName: String,
        contentType: String,
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): JSONObject {
        startSession("file-transfer").use { session ->
            return session.uploadFile(remotePath, bytes, fileName, contentType, progress)
        }
    }

    fun downloadFile(
        path: String,
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): P2pDownloadedFile {
        startSession("file-transfer").use { session ->
            return session.downloadFile(path, progress)
        }
    }

    fun fetchProcessIcons(processIds: List<Int>): JSONArray {
        if (processIds.isEmpty()) {
            return JSONArray()
        }

        startSession("process-icons", timeoutMs = 8_000).use { session ->
            return session.requestProcessIcons(processIds)
        }
    }

    companion object {
        @Volatile
        private var factoryInitialized = false

        @Volatile
        private var peerConnectionFactory: PeerConnectionFactory? = null

        @Volatile
        private var eglBase: EglBase? = null

        fun factory(): PeerConnectionFactory {
            return peerConnectionFactory ?: throw IllegalStateException("WebRTC factory hazir degil.")
        }

        fun eglBaseContext(context: Context): EglBase.Context {
            ensureFactory(context)
            return eglBase?.eglBaseContext ?: throw IllegalStateException("WebRTC EGL context hazir degil.")
        }

        private fun ensureFactory(context: Context) {
            if (factoryInitialized && peerConnectionFactory != null) {
                return
            }

            synchronized(this) {
                if (factoryInitialized && peerConnectionFactory != null) {
                    return
                }

                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                        .setEnableInternalTracer(false)
                        .setFieldTrials("WebRTC-HideLocalIpsWithMdns/Disabled/")
                        .createInitializationOptions(),
                )
                val egl = EglBase.create()
                eglBase = egl
                val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
                val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)
                peerConnectionFactory = PeerConnectionFactory.builder()
                    .setVideoEncoderFactory(encoderFactory)
                    .setVideoDecoderFactory(decoderFactory)
                    .createPeerConnectionFactory()
                factoryInitialized = true
            }
        }
    }
}

class P2pSession(
    private val sessionId: String,
    private val feature: String,
    private val workerUrl: String,
    private val ownerToken: String,
    private val pcId: String,
    private val iceServersJson: JSONArray,
    private val options: JSONObject,
    private val httpClient: OkHttpClient,
    private val callbacks: Callbacks,
) : AutoCloseable {
    data class Callbacks(
        val onStatus: (String) -> Unit = {},
        val onFrame: (ByteArray, JSONObject) -> Unit = { _, _ -> },
        val onVideoTrack: (VideoTrack) -> Unit = {},
        val onVideoGeometry: (JSONObject) -> Unit = {},
        val onAudio: (ByteArray, Int, Int) -> Unit = { _, _, _ -> },
        val onSystemInfo: (JSONObject) -> Unit = {},
        val onError: (String) -> Unit = {},
    )

    private val openLatch = CountDownLatch(1)
    private val uploadReadyLatch = CountDownLatch(1)
    private val uploadCompleteLatch = CountDownLatch(1)
    private val downloadCompleteLatch = CountDownLatch(1)
    private val processIconsLatch = CountDownLatch(1)
    private val closed = AtomicBoolean(false)
    private val statsHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val statsRunnable = object : Runnable {
        override fun run() {
            if (closed.get()) return
            peerConnection?.getStats { report ->
                report.statsMap.values.filter { it.type == "inbound-rtp" &&
                    (it.members["kind"] == "video" || it.members["mediaType"] == "video") }.forEach { stats ->
                    val m = stats.members
                    callbacks.onStatus("Video alim: paket=${m["packetsReceived"] ?: 0}, kayip=${m["packetsLost"] ?: 0}, " +
                        "kare=${m["framesReceived"] ?: 0}, decode=${m["framesDecoded"] ?: 0}, keyframe=${m["keyFramesDecoded"] ?: 0}")
                    val decoded = (m["framesDecoded"] as? Number)?.toLong() ?: 0L
                    val packets = (m["packetsReceived"] as? Number)?.toLong() ?: 0L
                    if (packets > 0 && decoded == 0L) sendJson(JSONObject().put("kind", "request-keyframe"))
                }
            }
            if (!closed.get()) statsHandler.postDelayed(this, 3_000L)
        }
    }
    private val chunks = java.util.concurrent.ConcurrentHashMap<String, ChunkState>()

    private var webSocket: WebSocket? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    @Volatile private var lastError: String? = null
    private var uploadResult: JSONObject? = null
    private var downloadedFile: P2pDownloadedFile? = null
    private var processIconsResult: JSONObject? = null
    private var pendingBinaryFrameMetadata: JSONObject? = null
    private var pendingBinaryFrameSize = 0
    private val loggedLocalIceCandidates = Collections.synchronizedSet(mutableSetOf<String>())
    private val loggedRemoteIceCandidates = Collections.synchronizedSet(mutableSetOf<String>())
    private val handledVideoTrackIds = Collections.synchronizedSet(mutableSetOf<String>())
    private var lastDeliveredFrameIndex = 0L
    private val remoteIce = RemoteIceQueue<IceCandidate>()

    fun connect(timeoutMs: Long) {
        try {
            val rtcConfig = PeerConnection.RTCConfiguration(parseIceServers(iceServersJson)).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                iceTransportsType = PeerConnection.IceTransportsType.ALL
                candidateNetworkPolicy = PeerConnection.CandidateNetworkPolicy.ALL
                networkPreference = PeerConnection.AdapterType.WIFI
                tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            }
            peerConnection = P2pClient.factory().createPeerConnection(rtcConfig, PeerObserver())
                ?: throw IllegalStateException("WebRTC peer connection olusturulamadi.")
            callbacks.onStatus("P2P ICE: lokal ag adaylari tercih ediliyor.")
            if (feature.endsWith("-video-track")) {
                val transceiver = peerConnection!!.addTransceiver(
                    MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY),
                )
                preferVp8VideoCodec(transceiver)
            }

            dataChannel = peerConnection!!.createDataChannel(
                "uzaktanbildirim-control",
                DataChannel.Init().apply {
                    ordered = true
                },
            )
            dataChannel!!.registerObserver(ChannelObserver())

            val request = Request.Builder()
                .url(buildP2pUrl())
                .header("Authorization", "Bearer $ownerToken")
                .build()
            webSocket = httpClient.newWebSocket(request, SignalListener())

            if (!openLatch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                val message = lastError ?: "P2P DataChannel zamaninda acilmadi."
                throw IllegalStateException(message)
            }

            ensureSessionRunning()
            requireSend(
                JSONObject()
                    .put("kind", "start")
                    .put("feature", feature)
                    .put("options", options),
            )
            if (feature.endsWith("video-track")) statsHandler.postDelayed(statsRunnable, 3_000L)
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun sendInput(commandType: String, payload: JSONObject): Boolean {
        return sendJson(
            JSONObject()
                .put("kind", "input")
                .put("commandType", commandType)
                .put("payload", payload),
        )
    }

    fun sendPhoneAudio(bytes: ByteArray, sampleRate: Int = 16000, channels: Int = 1): Boolean {
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN || channel.bufferedAmount() > AUDIO_SEND_MAX_BUFFERED_BYTES) {
            return false
        }

        return sendJson(
            JSONObject()
                .put("kind", "phone-audio")
                .put("source", "phone")
                .put("sampleRate", sampleRate)
                .put("channels", channels)
                .put("encoding", "pcm16")
                .put("base64Content", Base64.encodeToString(bytes, Base64.NO_WRAP)),
        )
    }

    fun isOpen(): Boolean = !closed.get() && lastError == null && dataChannel?.state() == DataChannel.State.OPEN

    private fun ensureSessionRunning() {
        lastError?.let { throw IllegalStateException(it) }
        check(!closed.get()) { "P2P oturumu kapandi." }
    }

    private fun requireSend(message: JSONObject) {
        ensureSessionRunning()
        check(sendJson(message)) { "P2P DataChannel veriyi kabul etmedi." }
    }

    fun uploadFile(
        remotePath: String,
        bytes: ByteArray,
        fileName: String,
        contentType: String,
        progress: (Long, Long) -> Unit,
    ): JSONObject {
        val transferId = "upload-${UUID.randomUUID()}"
        requireSend(
            JSONObject()
                .put("kind", "file-upload-start")
                .put("transferId", transferId)
                .put("remotePath", remotePath)
                .put("fileName", fileName)
                .put("contentType", contentType)
                .put("size", bytes.size)
                .put("sha256", sha256(bytes)),
        )
        if (!uploadReadyLatch.await(8, TimeUnit.SECONDS)) {
            throw IllegalStateException(lastError ?: "P2P dosya yukleme hazir olmadi.")
        }
        ensureSessionRunning()

        var sent = 0
        var index = 0
        while (sent < bytes.size) {
            val length = minOf(CHUNK_SIZE, bytes.size - sent)
            val chunk = bytes.copyOfRange(sent, sent + length)
            waitForUploadBuffer()
            requireSend(
                JSONObject()
                    .put("kind", "file-upload-chunk")
                    .put("transferId", transferId)
                    .put("index", index)
                    .put("base64Content", Base64.encodeToString(chunk, Base64.NO_WRAP)),
            )
            sent += length
            index += 1
            progress(sent.toLong(), bytes.size.toLong())
        }

        requireSend(JSONObject().put("kind", "file-upload-complete").put("transferId", transferId))
        if (!uploadCompleteLatch.await(20, TimeUnit.SECONDS)) {
            throw IllegalStateException(lastError ?: "P2P dosya yukleme tamamlanmadi.")
        }

        ensureSessionRunning()
        return uploadResult ?: error("PC, P2P yuklemenin tamamlandigini onaylamadi.")
    }

    private fun waitForUploadBuffer() {
        val deadline = SystemClock.elapsedRealtime() + FILE_STALL_TIMEOUT_MS
        while (true) {
            ensureSessionRunning()
            val channel = dataChannel ?: error("P2P DataChannel kapandi.")
            check(channel.state() == DataChannel.State.OPEN) { "P2P DataChannel kapandi." }
            if (channel.bufferedAmount() <= 512 * 1024L) return
            check(SystemClock.elapsedRealtime() < deadline) { "P2P yukleme kuyrugu ilerlemiyor." }
            Thread.sleep(25)
        }
    }

    fun downloadFile(path: String, progress: (Long, Long) -> Unit): P2pDownloadedFile {
        val transferId = "download-${UUID.randomUUID()}"
        callbacks.onStatus("P2P dosya indirimi baslatiliyor.")
        requireSend(
            JSONObject()
                .put("kind", "file-download-request")
                .put("transferId", transferId)
                .put("path", path),
        )

        var lastProgressAt = SystemClock.elapsedRealtime()
        var receivedBytes = 0L
        while (!downloadCompleteLatch.await(250, TimeUnit.MILLISECONDS)) {
            ensureSessionRunning()
            val state = chunks.values.firstOrNull { it.kindPrefix == "file-download" }
            val bytes = state?.receivedBytes ?: 0L
            if (state != null && bytes > receivedBytes) {
                receivedBytes = bytes
                lastProgressAt = SystemClock.elapsedRealtime()
                progress(bytes, state.size.toLong())
            }
            check(SystemClock.elapsedRealtime() - lastProgressAt < FILE_STALL_TIMEOUT_MS) {
                "P2P dosya indirimi ilerlemiyor."
            }
        }

        ensureSessionRunning()
        return downloadedFile ?: throw IllegalStateException("P2P dosya verisi alinamadi.")
    }

    fun requestProcessIcons(processIds: List<Int>, timeoutMs: Long = 8_000): JSONArray {
        val requestId = "icons-${UUID.randomUUID()}"
        val processIdsJson = JSONArray().apply {
            processIds.distinct().forEach { processId -> put(processId) }
        }
        callbacks.onStatus("P2P process ikonlari isteniyor: ${processIdsJson.length()}.")
        sendJson(
            JSONObject()
                .put("kind", "process-icons-request")
                .put("requestId", requestId)
                .put("processIds", processIdsJson),
        )
        if (!processIconsLatch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw IllegalStateException(lastError ?: "P2P process ikonlari zamaninda gelmedi.")
        }

        val result = processIconsResult ?: throw IllegalStateException("P2P process ikon sonucu alinamadi.")
        if (!result.optBoolean("success", false)) {
            throw IllegalStateException(result.optString("error", "P2P process ikonlari alinamadi."))
        }

        val payload = result.optJSONObject("payload") ?: JSONObject()
        return payload.optJSONArray("icons") ?: JSONArray()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }
        statsHandler.removeCallbacksAndMessages(null)
        remoteIce.close()
        releaseWaiters()

        runCatching { sendJson(JSONObject().put("kind", "stop")) }
        runCatching { dataChannel?.close() }
        runCatching { peerConnection?.close() }
        runCatching { webSocket?.close(1000, "closed") }
        runCatching { dataChannel?.dispose() }
        runCatching { peerConnection?.dispose() }
        dataChannel = null
        peerConnection = null
        webSocket = null
    }

    private fun sendJson(payload: JSONObject): Boolean {
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) {
            return false
        }

        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    private fun buildP2pUrl(): String {
        val base = workerUrl.trimEnd('/')
        val wsBase = when {
            base.startsWith("https://", ignoreCase = true) -> "wss://${base.removePrefix("https://")}"
            base.startsWith("http://", ignoreCase = true) -> "ws://${base.removePrefix("http://")}"
            else -> base
        }
        return "$wsBase/api/mobile/p2p/connect?pcId=${encode(pcId)}&sessionId=${encode(sessionId)}&feature=${encode(feature)}"
    }

    private fun handleSignal(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (message.optString("type")) {
            "welcome" -> callbacks.onStatus("P2P sinyal odasina baglandi.")
            "waiting-for-peer" -> callbacks.onStatus("P2P karsi taraf bekleniyor.")
            "ready" -> createOffer()
            "signal" -> {
                when (message.optString("signalType")) {
                    "description" -> {
                        val description = message.optJSONObject("description") ?: return
                        val type = if (description.optString("type") == "answer") {
                            SessionDescription.Type.ANSWER
                        } else {
                            SessionDescription.Type.OFFER
                        }
                        val remoteSdp = description.optString("sdp")
                        if (feature.endsWith("-video-track")) {
                            callbacks.onStatus("P2P video remote SDP: ${summarizeVideoOfferSdp(remoteSdp)}")
                        }
                        peerConnection?.setRemoteDescription(
                            object : SdpObserver {
                                override fun onCreateSuccess(description: SessionDescription) = Unit
                                override fun onSetSuccess() {
                                    remoteIce.descriptionReady { peerConnection?.addIceCandidate(it) }
                                }
                                override fun onCreateFailure(error: String) = Unit
                                override fun onSetFailure(error: String) {
                                    fail("Remote SDP kabul edilmedi: $error")
                                }
                            },
                            SessionDescription(type, remoteSdp),
                        )
                    }
                    "ice" -> {
                        val candidate = message.optJSONObject("candidate") ?: return
                        logRemoteIceCandidate(candidate.optString("candidate"))
                        val accepted = remoteIce.offer(IceCandidate(
                                candidate.optString("sdpMid", "0"),
                                candidate.optInt("sdpMLineIndex", 0),
                                candidate.optString("candidate"),
                            )) { peerConnection?.addIceCandidate(it) }
                        if (!accepted && !closed.get()) fail("P2P ICE aday kuyrugu doldu.")
                    }
                }
            }
            "peer-left", "peer-unavailable" -> fail("P2P karsi taraf baglantisi kapandi.")
            "error" -> fail(message.optString("message", "P2P sinyal hatasi."))
        }
    }

    private fun logLocalIceCandidate(candidateText: String) {
        val summary = summarizeIceCandidate(candidateText)
        if (summary.isNotBlank() && loggedLocalIceCandidates.add(summary)) {
            callbacks.onStatus("P2P ICE yerel aday: $summary")
        }
    }

    private fun logRemoteIceCandidate(candidateText: String) {
        val summary = summarizeIceCandidate(candidateText)
        if (summary.isNotBlank() && loggedRemoteIceCandidates.add(summary)) {
            callbacks.onStatus("P2P ICE karsi aday: $summary")
        }
    }

    private fun preferVp8VideoCodec(transceiver: RtpTransceiver) {
        val codecs = P2pClient.factory()
            .getRtpReceiverCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)
            .codecs
        if (codecs.isNullOrEmpty()) {
            return
        }

        val orderedCodecs = codecs.sortedWith(
            compareByDescending<org.webrtc.RtpCapabilities.CodecCapability> {
                it.name.equals("VP8", ignoreCase = true) || it.mimeType.orEmpty().equals("video/VP8", ignoreCase = true)
            }.thenBy { it.name },
        )
        val result = transceiver.setCodecPreferences(orderedCodecs)
        if (!result.isSuccess) {
            callbacks.onStatus("P2P video codec tercihi uygulanamadi: ${result.error()?.message.orEmpty()}")
        } else {
            callbacks.onStatus("P2P video codec tercihi: VP8 oncelikli.")
        }
    }

    private fun createOffer() {
        peerConnection?.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) {
                val localDescription = if (feature.endsWith("-video-track")) {
                    val preparedSdp = prepareVideoOfferSdp(description.description)
                    if (isRejectedVideoMLine(preparedSdp)) {
                        fail("Android WebRTC video SDP aktif video m-line uretmedi: ${summarizeVideoOfferSdp(preparedSdp)}")
                        return
                    }
                    SessionDescription(description.type, preparedSdp)
                } else {
                    description
                }
                if (localDescription.description != description.description) {
                    callbacks.onStatus("P2P video SDP: yalniz VP8 codec ile teklif hazirlandi.")
                }
                peerConnection?.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        sendSignal(
                            JSONObject()
                                .put("signalType", "description")
                                .put(
                                    "description",
                                    JSONObject()
                                        .put("type", "offer")
                                        .put("sdp", localDescription.description),
                                ),
                        )
                    }

                    override fun onSetFailure(error: String) {
                        fail(error)
                    }

                    override fun onCreateSuccess(description: SessionDescription) = Unit
                    override fun onCreateFailure(error: String) = Unit
                }, localDescription)
            }

            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String) {
                fail(error)
            }
            override fun onSetFailure(error: String) = Unit
        }, MediaConstraints())
    }

    private fun prepareVideoOfferSdp(sdp: String): String {
        callbacks.onStatus("P2P video yerel SDP: ${summarizeVideoOfferSdp(sdp)}")
        val rewritten = restrictVideoOfferToVp8(sdp)
        if (rewritten != sdp) {
            callbacks.onStatus("P2P video SDP VP8 ile daraltildi: ${summarizeVideoOfferSdp(rewritten)}")
        }
        return rewritten
    }

    private fun restrictVideoOfferToVp8(sdp: String): String {
        val lines = sdp.replace("\r\n", "\n").split('\n').filter { it.isNotEmpty() }
        val videoStart = lines.indexOfFirst { it.startsWith("m=video ") }
        if (videoStart < 0) {
            return sdp
        }

        val videoEnd = lines
            .drop(videoStart + 1)
            .indexOfFirst { it.startsWith("m=") }
            .let { if (it >= 0) videoStart + 1 + it else lines.size }
        val videoLines = lines.subList(videoStart, videoEnd)
        val vp8Payloads = videoLines
            .mapNotNull { line ->
                Regex("""^a=rtpmap:(\d+)\s+VP8/90000""", RegexOption.IGNORE_CASE)
                    .find(line)
                    ?.groupValues
                    ?.getOrNull(1)
            }
            .toSet()
        if (vp8Payloads.isEmpty()) {
            return sdp
        }

        val mParts = videoLines.first().split(' ')
        if (mParts.size <= 3) {
            return sdp
        }
        if (mParts.getOrNull(1) == "0") {
            return sdp
        }
        val keptPayloads = mParts.drop(3).filter { it in vp8Payloads }.ifEmpty { vp8Payloads.toList() }.toSet()
        if (keptPayloads.isEmpty()) {
            return sdp
        }

        val rewritten = ArrayList<String>(lines.size)
        rewritten.addAll(lines.subList(0, videoStart))
        rewritten.add((mParts.take(3) + mParts.drop(3).filter { it in keptPayloads }).joinToString(" "))
        videoLines.drop(1).forEach { line ->
            val payload = Regex("""^a=(?:rtpmap|fmtp|rtcp-fb):(\d+)""").find(line)?.groupValues?.getOrNull(1)
            if (payload == null || payload in keptPayloads) {
                rewritten.add(line)
            }
        }
        rewritten.addAll(lines.subList(videoEnd, lines.size))
        return rewritten.joinToString("\r\n") + "\r\n"
    }

    private fun isRejectedVideoMLine(sdp: String): Boolean {
        val mLine = sdp.replace("\r\n", "\n")
            .lineSequence()
            .firstOrNull { it.startsWith("m=video ") }
            ?: return false
        return mLine.split(' ').getOrNull(1) == "0"
    }

    private fun summarizeVideoOfferSdp(sdp: String): String {
        val lines = sdp.replace("\r\n", "\n").split('\n').filter { it.isNotBlank() }
        val videoStart = lines.indexOfFirst { it.startsWith("m=video ") }
        if (videoStart < 0) {
            return "m=video yok"
        }

        val videoEnd = lines
            .drop(videoStart + 1)
            .indexOfFirst { it.startsWith("m=") }
            .let { if (it >= 0) videoStart + 1 + it else lines.size }
        val videoLines = lines.subList(videoStart, videoEnd)
        val rtpMaps = videoLines
            .filter { it.startsWith("a=rtpmap:", ignoreCase = true) }
            .take(8)
            .joinToString("; ") { it.removePrefix("a=rtpmap:") }
            .ifBlank { "-" }
        val direction = videoLines.firstOrNull {
            it == "a=sendrecv" || it == "a=sendonly" || it == "a=recvonly" || it == "a=inactive"
        } ?: "-"
        return "${videoLines.first()}; $direction; rtpmap=$rtpMaps"
    }

    private fun sendSignal(payload: JSONObject) {
        payload.put("type", "signal")
        webSocket?.send(payload.toString())
    }

    private fun fail(message: String) {
        if (closed.get()) {
            return
        }
        lastError = message
        releaseWaiters()
        callbacks.onError(message)
    }

    private fun releaseWaiters() {
        openLatch.countDown()
        uploadReadyLatch.countDown()
        uploadCompleteLatch.countDown()
        downloadCompleteLatch.countDown()
        processIconsLatch.countDown()
    }

    private fun handleChannelText(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (message.optString("kind")) {
            "pc-ready", "session-started" -> callbacks.onStatus("P2P DataChannel acik, veri akisi bekleniyor.")
            "status" -> callbacks.onStatus(message.optString("message", "P2P durumu guncellendi."))
            "video-geometry" -> callbacks.onVideoGeometry(message)
            "error" -> fail(message.optString("message", "P2P hatasi."))
            "audio" -> {
                val bytes = Base64.decode(message.optString("base64Content"), Base64.DEFAULT)
                callbacks.onAudio(bytes, message.optInt("sampleRate", 16000), message.optInt("channels", 1))
            }
            "system-info" -> callbacks.onSystemInfo(message.optJSONObject("payload") ?: JSONObject())
            "frame-binary" -> {
                val metadata = message.optJSONObject("metadata") ?: JSONObject()
                if (shouldDropIncomingFrame(metadata)) {
                    pendingBinaryFrameMetadata = null
                    pendingBinaryFrameSize = 0
                } else {
                    pendingBinaryFrameMetadata = metadata
                    pendingBinaryFrameSize = message.optInt("size", 0)
                }
            }
            "frame-start", "frame-chunk", "file-download-start", "file-download-chunk" -> handleChunkMessage(message)
            "file-upload-ready" -> uploadReadyLatch.countDown()
            "file-upload-complete" -> {
                uploadResult = message
                uploadCompleteLatch.countDown()
            }
            "process-icons-result" -> {
                processIconsResult = message
                processIconsLatch.countDown()
            }
            "input-result" -> {
                if (!message.optBoolean("success", false)) {
                    callbacks.onStatus(message.optString("error", "P2P input fallback gerekli."))
                }
            }
        }
    }

    private fun handleBinaryMessage(bytes: ByteArray) {
        if (handleSelfContainedBinaryFrame(bytes)) {
            return
        }

        val metadata = pendingBinaryFrameMetadata ?: return
        val expectedSize = pendingBinaryFrameSize
        pendingBinaryFrameMetadata = null
        pendingBinaryFrameSize = 0

        if (expectedSize > 0 && expectedSize != bytes.size) {
            callbacks.onStatus("P2P JPEG binary boyut uyarisi: beklenen=$expectedSize, gelen=${bytes.size}.")
        }
        if (shouldDropIncomingFrame(metadata)) {
            return
        }

        lastDeliveredFrameIndex = maxOf(lastDeliveredFrameIndex, metadata.optLong("frameIndex", 0L))
        callbacks.onFrame(bytes, metadata)
    }

    private fun handleSelfContainedBinaryFrame(packet: ByteArray): Boolean {
        if (packet.size < 8
            || packet[0] != 'U'.code.toByte()
            || packet[1] != 'B'.code.toByte()
            || packet[2] != 'J'.code.toByte()
            || packet[3] != 'F'.code.toByte()
        ) {
            return false
        }

        val headerSize = ByteBuffer.wrap(packet, 4, 4)
            .order(ByteOrder.BIG_ENDIAN)
            .int
        if (headerSize <= 0 || headerSize > packet.size - 8) {
            callbacks.onStatus("P2P JPEG binary paket basligi gecersiz: $headerSize.")
            return true
        }

        val headerText = packet.copyOfRange(8, 8 + headerSize).toString(Charsets.UTF_8)
        val header = runCatching { JSONObject(headerText) }.getOrNull()
        if (header == null || header.optString("kind") != "frame-binary-v2") {
            callbacks.onStatus("P2P JPEG binary paket basligi okunamadi.")
            return true
        }

        val expectedSize = header.optInt("size", 0)
        val frameBytes = packet.copyOfRange(8 + headerSize, packet.size)
        if (expectedSize > 0 && expectedSize != frameBytes.size) {
            callbacks.onStatus("P2P JPEG binary boyut uyarisi: beklenen=$expectedSize, gelen=${frameBytes.size}.")
        }

        val metadata = header.optJSONObject("metadata") ?: JSONObject()
        if (shouldDropIncomingFrame(metadata)) {
            return true
        }

        lastDeliveredFrameIndex = maxOf(lastDeliveredFrameIndex, metadata.optLong("frameIndex", 0L))
        callbacks.onFrame(frameBytes, metadata)
        return true
    }

    private fun handleChunkMessage(message: JSONObject) {
        val kind = message.optString("kind")
        cleanupChunkStates()
        if (kind.endsWith("-start")) {
            val id = message.getString("id")
            val kindPrefix = kind.removeSuffix("-start")
            val metadata = message.optJSONObject("metadata") ?: JSONObject()
            if (kindPrefix == "frame" && shouldDropIncomingFrame(metadata)) {
                chunks.remove(id)
                return
            }
            chunks[id] = ChunkState(
                id = id,
                kindPrefix = kindPrefix,
                totalChunks = message.optInt("totalChunks", 1).coerceAtLeast(1),
                size = message.optInt("size", 0),
                metadata = metadata,
            )
            trimPendingFrameChunks()
            return
        }

        if (!kind.endsWith("-chunk")) {
            return
        }

        val id = message.getString("id")
        val state = chunks[id] ?: return
        val bytes = Base64.decode(message.optString("base64Content"), Base64.DEFAULT)
        state.buffer.write(bytes)
        state.receivedChunks += 1
        state.receivedBytes += bytes.size
        if (state.receivedChunks < state.totalChunks) {
            return
        }

        chunks.remove(id)
        val completed = state.buffer.toByteArray()
        if (state.kindPrefix == "frame") {
            if (shouldDropIncomingFrame(state.metadata)) {
                return
            }
            lastDeliveredFrameIndex = maxOf(lastDeliveredFrameIndex, state.metadata.optLong("frameIndex", 0L))
            callbacks.onFrame(completed, state.metadata)
        } else if (state.kindPrefix == "file-download") {
            val expectedHash = state.metadata.optString("sha256")
            if (expectedHash.isNotBlank() && expectedHash != sha256(completed)) {
                fail("P2P dosya hash eslesmedi.")
                return
            }
            downloadedFile = P2pDownloadedFile(
                fileName = state.metadata.optString("fileName", "dosya.bin"),
                bytes = completed,
            )
            downloadCompleteLatch.countDown()
        }
    }

    private fun shouldDropIncomingFrame(metadata: JSONObject): Boolean {
        val frameIndex = metadata.optLong("frameIndex", 0L)
        if (frameIndex > 0L && frameIndex <= lastDeliveredFrameIndex) {
            return true
        }
        return false
    }

    private fun cleanupChunkStates() {
        val now = SystemClock.elapsedRealtime()
        val staleIds = chunks
            .filter { (_, state) ->
                state.kindPrefix == "frame" && now - state.startedAtElapsedMs > CHUNK_STATE_MAX_AGE_MS
            }
            .map { it.key }
        staleIds.forEach(chunks::remove)
    }

    private fun trimPendingFrameChunks() {
        val frameStates = chunks.values
            .filter { it.kindPrefix == "frame" }
            .sortedBy { it.startedAtElapsedMs }
        val overflow = frameStates.size - MAX_PENDING_FRAME_STATES
        if (overflow <= 0) {
            return
        }

        frameStates.take(overflow).forEach { chunks.remove(it.id) }
    }

    private inner class SignalListener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            callbacks.onStatus("P2P sinyal baglantisi acildi.")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleSignal(text)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (closed.get()) {
                return
            }
            fail(t.message ?: "P2P sinyal baglantisi koptu.")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!closed.get()) {
                fail("P2P sinyal baglantisi kapandi: $code $reason")
            }
        }
    }

    private inner class PeerObserver : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) {
            logLocalIceCandidate(candidate.sdp)
            sendSignal(
                JSONObject()
                    .put("signalType", "ice")
                    .put(
                        "candidate",
                        JSONObject()
                            .put("candidate", candidate.sdp)
                            .put("sdpMid", candidate.sdpMid)
                            .put("sdpMLineIndex", candidate.sdpMLineIndex),
                    ),
            )
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            callbacks.onStatus("P2P durum: $newState")
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onSelectedCandidatePairChanged(event: CandidatePairChangeEvent) {
            val local = summarizeIceCandidate(event.local.sdp)
            val remote = summarizeIceCandidate(event.remote.sdp)
            if (local.isNotBlank() || remote.isNotBlank()) {
                callbacks.onStatus("P2P ICE secilen yol: $local -> $remote")
            }
        }

        override fun onIceCandidateError(event: IceCandidateErrorEvent) {
            callbacks.onStatus("P2P ICE aday hatasi: ${event.errorText}")
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            callbacks.onStatus("P2P ICE durum: $state")
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            callbacks.onStatus("P2P ICE aday toplama: $state")
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: org.webrtc.MediaStream) = Unit
        override fun onRemoveStream(stream: org.webrtc.MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: org.webrtc.RtpReceiver, streams: Array<out org.webrtc.MediaStream>) {
            handleRemoteVideoTrack(receiver.track(), "onAddTrack")
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            handleRemoteVideoTrack(transceiver.receiver?.track(), "onTrack")
        }

        private fun handleRemoteVideoTrack(track: MediaStreamTrack?, source: String) {
            val videoTrack = track as? VideoTrack ?: return
            if (!handledVideoTrackIds.add(videoTrack.id())) {
                return
            }
            callbacks.onStatus("P2P video track alindi ($source): id=${videoTrack.id()}, state=${videoTrack.state()}")
            callbacks.onVideoTrack(videoTrack)
        }
    }

    private inner class ChannelObserver : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) = Unit
        override fun onStateChange() {
            when (dataChannel?.state()) {
                DataChannel.State.OPEN -> {
                    callbacks.onStatus("P2P DataChannel acildi.")
                    openLatch.countDown()
                }
                DataChannel.State.CLOSED -> fail("P2P DataChannel kapandi.")
                else -> Unit
            }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            val bytes = ByteArray(buffer.data.remaining())
            buffer.data.get(bytes)
            if (buffer.binary) {
                handleBinaryMessage(bytes)
                return
            }

            handleChannelText(bytes.toString(Charsets.UTF_8))
        }
    }

    private data class ChunkState(
        val id: String,
        val kindPrefix: String,
        val totalChunks: Int,
        val size: Int,
        val metadata: JSONObject,
        val buffer: ByteArrayOutputStream = ByteArrayOutputStream(size.coerceAtLeast(1024)),
        val startedAtElapsedMs: Long = SystemClock.elapsedRealtime(),
        var receivedChunks: Int = 0,
        @Volatile var receivedBytes: Long = 0,
    )

    companion object {
        private const val CHUNK_SIZE = 24 * 1024
        private const val FILE_STALL_TIMEOUT_MS = 30_000L
        private const val AUDIO_SEND_MAX_BUFFERED_BYTES = 256 * 1024L
        private const val CHUNK_STATE_MAX_AGE_MS = 3_000L
        private const val MAX_PENDING_FRAME_STATES = 3

        private fun parseIceServers(iceServersJson: JSONArray): List<PeerConnection.IceServer> {
            val servers = mutableListOf<PeerConnection.IceServer>()
            for (index in 0 until iceServersJson.length()) {
                val server = iceServersJson.optJSONObject(index) ?: continue
                val urls = server.opt("urls")
                val urlList = when (urls) {
                    is JSONArray -> buildList {
                        for (urlIndex in 0 until urls.length()) {
                            urls.optString(urlIndex).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                    is String -> listOf(urls)
                    else -> emptyList()
                }
                if (urlList.isEmpty()) {
                    continue
                }
                servers += PeerConnection.IceServer.builder(urlList)
                    .setUsername(server.optString("username", ""))
                    .setPassword(server.optString("credential", ""))
                    .createIceServer()
            }
            return servers.ifEmpty {
                listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
            }
        }

        private fun encode(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
            .replace("+", "%20")

        private fun summarizeIceCandidate(candidateText: String): String {
            if (candidateText.isBlank()) {
                return ""
            }

            val parts = candidateText.trim().split(Regex("\\s+"))
            val typeIndex = parts.indexOf("typ")
            val type = parts.getOrNull(typeIndex + 1) ?: "unknown"
            val protocol = parts.getOrNull(2)?.lowercase() ?: "?"
            val address = parts.getOrNull(4) ?: "?"
            val port = parts.getOrNull(5) ?: "?"
            val route = when {
                type.equals("host", ignoreCase = true) && address.endsWith(".local", ignoreCase = true) -> "host-mdns"
                type.equals("host", ignoreCase = true) -> "host-lan"
                type.equals("srflx", ignoreCase = true) -> "stun"
                type.equals("relay", ignoreCase = true) -> "turn"
                else -> type
            }
            return "$route/$protocol $address:$port"
        }

        private fun sha256(bytes: ByteArray): String {
            return MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
        }
    }
}

data class P2pDownloadedFile(
    val fileName: String,
    val bytes: ByteArray,
)
