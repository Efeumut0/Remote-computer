package com.uzaktanbildirim.mobile

import android.content.Context
import com.google.android.gms.net.CronetProviderInstaller
import com.google.android.gms.tasks.Tasks
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.TlsVersion
import okio.BufferedSink
import okio.buffer
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

class WorkerApi(context: Context) {
    private val appContext = context.applicationContext
    private data class Operation(val deadline: NetworkDeadline, val cancellation: NetworkCancellation)
    private val activeOperation = ThreadLocal<Operation>()

    /** Blocking API: invoke on a background thread. One deadline covers every nested API call. */
    fun <T> withNetworkOperation(
        timeoutMs: Long = 25_000,
        cancellation: NetworkCancellation = NetworkCancellation(),
        block: () -> T,
    ): T {
        val previous = activeOperation.get()
        val operation = Operation(NetworkDeadline(if (previous == null) timeoutMs else minOf(timeoutMs, previous.deadline.remainingMs())),
            previous?.cancellation ?: cancellation)
        val cancellationLink = if (previous != null && cancellation !== previous.cancellation)
            cancellation.onCancel { previous.cancellation.cancel() } else null
        activeOperation.set(operation)
        return try {
            operation.cancellation.check()
            block().also { operation.cancellation.check(); operation.deadline.remainingMs() }
        } finally {
            cancellationLink?.close()
            if (previous == null) activeOperation.remove() else activeOperation.set(previous)
        }
    }

    private fun operation(timeoutMs: Long = 25_000) =
        activeOperation.get() ?: Operation(NetworkDeadline(timeoutMs), NetworkCancellation())

    fun networkSnapshot(): NetworkSnapshot = networkCounters.snapshot()
    fun clearNetworkCaches() { healthCache.clear(); tokenCache.clear(); iceCache.clear() }

    /** Call on a background thread. Callbacks run on OkHttp threads; post UI changes to main.
     * Null means unsupported. Close the handle or cancel the lifecycle token onPause.
     * On disconnect, onUnavailable fires once; caller may fall back to its REST refresh cadence.
     */
    fun openOwnerEvents(
        workerUrl: String, ownerToken: String, pcId: String,
        cancellation: NetworkCancellation,
        onEvent: (OwnerNetworkEvent) -> Unit,
        onUnavailable: () -> Unit = {},
    ): AutoCloseable? = withNetworkOperation(5_000, cancellation) {
        if (getHealth(workerUrl).optJSONObject("capabilities")?.optBoolean("commandEvents", false) != true) {
            return@withNetworkOperation null
        }
        val op = operation()
        OwnerEventSubscription(eventClient, workerUrl, ownerToken, pcId, op.deadline, cancellation,
            networkCounters, onEvent, onUnavailable)
    }

    fun getHealth(workerUrl: String): JSONObject {
        val key = workerUrl.trimEnd('/')
        healthCache.get(key)?.let { return JSONObject(it) }
        return JSONObject(
            request(
                url = "$workerUrl/health",
                method = "GET",
            ),
        ).also { healthCache.put(key, it.toString()) }
    }

    fun pairDevice(
        workerUrl: String,
        deviceName: String,
        pairingCode: String,
        fcmToken: String,
        existingOwnerToken: String? = null,
    ): PairResult {
        val response = request(
            url = "$workerUrl/api/mobile/pair",
            method = "POST",
            bearerToken = existingOwnerToken,
            body = JSONObject()
                .put("pairingCode", pairingCode)
                .put("deviceName", deviceName)
                .put("fcmToken", fcmToken)
                .toString(),
            policy = RequestPolicy.ONE_SHOT,
        )

        val payload = JSONObject(response)
        val pc = payload.getJSONObject("pc")
        return PairResult(
            ownerToken = payload.getString("ownerToken"),
            pcId = pc.getString("id"),
            pcName = pc.optString("name", "PC"),
            status = pc.optString("status", "unknown"),
        )
    }

    /** Returns true only when this call sends a registration to the Worker. */
    fun registerToken(workerUrl: String, ownerToken: String, deviceName: String, fcmToken: String): Boolean {
        val cacheKey = cacheKey(workerUrl, "$ownerToken\n$deviceName\n$fcmToken")
        if (tokenCache.get(cacheKey) != null || !tokenRegistrations.add(cacheKey)) return false
        try {
            if (tokenCache.get(cacheKey) != null) return false
            request(
                url = "$workerUrl/api/mobile/token",
                method = "POST",
                bearerToken = ownerToken,
                body = JSONObject()
                    .put("deviceName", deviceName)
                    .put("fcmToken", fcmToken)
                    .toString(),
                policy = RequestPolicy.SAFE_MUTATION,
            )
            tokenCache.put(cacheKey, true)
            return true
        } finally {
            tokenRegistrations.remove(cacheKey)
        }
    }

    fun getNotificationSettings(workerUrl: String, ownerToken: String): JSONObject {
        val response = request(
            url = "$workerUrl/api/mobile/notification-settings",
            method = "GET",
            bearerToken = ownerToken,
        )

        return JSONObject(response).getJSONObject("settings")
    }

    fun updateNotificationSettings(workerUrl: String, ownerToken: String, settings: JSONObject): JSONObject {
        val response = request(
            url = "$workerUrl/api/mobile/notification-settings",
            method = "POST",
            bearerToken = ownerToken,
            body = settings.toString(),
            policy = RequestPolicy.SAFE_MUTATION,
        )

        return JSONObject(response).getJSONObject("settings")
    }

    fun getNotificationCenter(workerUrl: String, ownerToken: String, limit: Int = 40): JSONObject {
        return JSONObject(
            request(
                url = "$workerUrl/api/mobile/notification-center?limit=$limit",
                method = "GET",
                bearerToken = ownerToken,
            ),
        )
    }

    fun markNotificationRead(workerUrl: String, ownerToken: String, notificationId: String) {
        request(
            url = "$workerUrl/api/mobile/notification-center/read",
            method = "POST",
            bearerToken = ownerToken,
            body = JSONObject().put("notificationId", notificationId).toString(),
            policy = RequestPolicy.SAFE_MUTATION,
        )
    }

    fun markAllNotificationsRead(workerUrl: String, ownerToken: String) {
        request(
            url = "$workerUrl/api/mobile/notification-center/read",
            method = "POST",
            bearerToken = ownerToken,
            body = JSONObject().put("markAll", true).toString(),
            policy = RequestPolicy.SAFE_MUTATION,
        )
    }

    fun listPcs(workerUrl: String, ownerToken: String): JSONArray {
        val response = request(
            url = "$workerUrl/api/mobile/pcs",
            method = "GET",
            bearerToken = ownerToken,
        )

        return JSONObject(response).getJSONArray("pcs")
    }

    fun getUsageSummary(workerUrl: String, ownerToken: String): JSONObject {
        val response = request(
            url = "$workerUrl/api/mobile/usage-summary",
            method = "GET",
            bearerToken = ownerToken,
        )

        return JSONObject(response).getJSONObject("usage")
    }

    fun getP2pIceServers(workerUrl: String, ownerToken: String): JSONArray {
        val key = cacheKey(workerUrl, ownerToken)
        iceCache.get(key)?.let { return JSONArray(it) }
        val response = request(
            url = "$workerUrl/api/mobile/p2p/ice-servers",
            method = "GET",
            bearerToken = ownerToken,
        )

        return JSONObject(response).getJSONArray("iceServers").also { iceCache.put(key, it.toString()) }
    }

    fun unpairPc(workerUrl: String, ownerToken: String, pcId: String): JSONObject {
        val response = request(
            url = "$workerUrl/api/mobile/pc/unpair",
            method = "POST",
            bearerToken = ownerToken,
            body = JSONObject().put("pcId", pcId).toString(),
            policy = RequestPolicy.ONE_SHOT,
        )

        return JSONObject(response).getJSONObject("pc")
    }

    fun sendCommand(
        workerUrl: String,
        ownerToken: String,
        pcId: String,
        type: String,
        payload: JSONObject = JSONObject(),
        clientCommandId: String? = null,
        expiresAt: Long? = null,
    ): CommandDispatchResult {
        val effectiveClientCommandId = clientCommandId?.trim()?.takeIf { it.isNotBlank() }
            ?: "api-${UUID.randomUUID()}"
        val bodyJson = JSONObject()
            .put("pcId", pcId)
            .put("type", type)
            .put("payload", payload)
            .put("clientCommandId", effectiveClientCommandId)
        expiresAt?.let { bodyJson.put("expiresAt", it) }

        val response = request(
            url = "$workerUrl/api/mobile/commands",
            method = "POST",
            bearerToken = ownerToken,
            body = bodyJson.toString(),
            policy = RequestPolicy.SAFE_MUTATION,
        )

        val json = JSONObject(response)
        return CommandDispatchResult(
            commandId = json.getString("commandId"),
            status = json.optString("status", "queued"),
        )
    }

    fun getCommand(workerUrl: String, ownerToken: String, commandId: String): JSONObject {
        val response = request(
            url = "$workerUrl/api/mobile/commands/$commandId",
            method = "GET",
            bearerToken = ownerToken,
        )

        return JSONObject(response).getJSONObject("command")
    }

    fun sendCommandAndAwaitResult(
        workerUrl: String,
        ownerToken: String,
        pcId: String,
        type: String,
        payload: JSONObject = JSONObject(),
        timeoutMs: Long = 20_000,
        pollIntervalMs: Long = 600,
        clientCommandId: String? = null,
        cancellation: NetworkCancellation = NetworkCancellation(),
        expiresAt: Long? = null,
    ): JSONObject = withNetworkOperation(timeoutMs, cancellation) {
        val dispatch = sendCommand(workerUrl, ownerToken, pcId, type, payload, clientCommandId, expiresAt)
        awaitCommandResult(workerUrl, ownerToken, pcId, dispatch.commandId, timeoutMs, pollIntervalMs, cancellation)
    }

    /** Event messages are invalidations; REST remains the authoritative result source. */
    fun awaitCommandResult(
        workerUrl: String, ownerToken: String, pcId: String, commandId: String,
        timeoutMs: Long = 20_000, pollIntervalMs: Long = 600,
        cancellation: NetworkCancellation = NetworkCancellation(),
    ): JSONObject = withNetworkOperation(timeoutMs, cancellation) {
        val op = operation()
        val initial = getCommand(workerUrl, ownerToken, commandId)
        if (initial.optString("status") in TERMINAL_COMMAND_STATES) return@withNetworkOperation initial
        val supportsEvents = try {
            getHealth(workerUrl).optJSONObject("capabilities")?.optBoolean("commandEvents", false) == true
        } catch (error: Exception) {
            if (error is NetworkCancelled || error is NetworkDeadlineExceeded ||
                (error is NetworkHttpException && error.statusCode in listOf(401, 403))) throw error
            false
        }
        val events = if (supportsEvents) CommandEventWaiter(
            eventClient, workerUrl, ownerToken, pcId, commandId, op.deadline, op.cancellation, networkCounters,
        ) else null
        try {
            var interval = pollIntervalMs.coerceIn(150, 5_000)
            while (true) {
                if (events == null || !events.awaitChange(5_000)) {
                    op.cancellation.pause(interval, op.deadline)
                    interval = (interval * 2).coerceAtMost(5_000)
                }
                val command = getCommand(workerUrl, ownerToken, commandId)
                if (command.optString("status") in TERMINAL_COMMAND_STATES) return@withNetworkOperation command
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        } finally { events?.close() }
    }

    fun reserveFile(workerUrl: String, ownerToken: String, pcId: String, direction: String, fileName: String): FileReservation {
        val response = request(
            url = "$workerUrl/api/mobile/files/reserve",
            method = "POST",
            bearerToken = ownerToken,
            body = JSONObject()
                .put("pcId", pcId)
                .put("direction", direction)
                .put("fileName", fileName)
                .toString(),
            policy = RequestPolicy.ONE_SHOT,
        )

        val payload = JSONObject(response)
        return FileReservation(
            objectKey = payload.getString("objectKey"),
            fileName = payload.optString("fileName", fileName),
            uploadUrl = payload.optString("uploadUrl", ""),
            downloadUrl = payload.optString("downloadUrl", ""),
        )
    }

    fun uploadReservedFile(
        workerUrl: String,
        ownerToken: String,
        objectKey: String,
        bytes: ByteArray,
        contentType: String,
        progressListener: ((Long, Long) -> Unit)? = null,
    ) {
        binaryRequest(
            url = "$workerUrl/api/mobile/files/object/${encodePath(objectKey)}",
            method = "PUT",
            bearerToken = ownerToken,
            contentType = contentType,
            body = bytes,
            progressListener = progressListener,
            policy = RequestPolicy.ONE_SHOT,
        )
    }

    fun downloadReservedFile(
        workerUrl: String,
        ownerToken: String,
        objectKey: String,
        progressListener: ((Long, Long) -> Unit)? = null,
    ): DownloadedObject {
        return binaryRequest(
            url = "$workerUrl/api/mobile/files/object/${encodePath(objectKey)}",
            method = "GET",
            bearerToken = ownerToken,
            progressListener = progressListener,
        )
    }

    fun deleteReservedFile(workerUrl: String, ownerToken: String, objectKey: String) {
        request(
            url = "$workerUrl/api/mobile/files/object/${encodePath(objectKey)}",
            method = "DELETE",
            bearerToken = ownerToken,
            policy = RequestPolicy.SAFE_MUTATION,
        )
    }

    private fun request(
        url: String,
        method: String,
        bearerToken: String? = null,
        body: String? = null,
        policy: RequestPolicy = RequestPolicy.IDEMPOTENT,
    ): String {
        val operation = operation()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Connection", "close")
            .header("User-Agent", APP_USER_AGENT)
            .apply {
                if (!bearerToken.isNullOrBlank()) {
                    header("Authorization", "Bearer $bearerToken")
                }
            }
            .apply {
                when {
                    body != null -> method(method, body.toRequestBody(JSON_MEDIA_TYPE))
                    method.equals("GET", ignoreCase = true) -> get()
                    else -> method(method, null)
                }
            }
            .build()

        val profiles = profilesForPolicy(textProfiles, policy)

        return try {
            withRetry(url, profiles, operation, policy.allowsRetry) { client ->
                executeCall(client, request, operation).use { response ->
                    val responseText = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw NetworkHttpException(response.code, buildFriendlyHttpError(response.code, responseText))
                    }
                    responseText
                }
            }
        } catch (error: Exception) {
            if (!policy.allowsCronetFallback || !NetworkRetry.isRetryable(error) || error is NetworkHttpException) {
                throw error
            }
            cronetTextRequest(
                url = url,
                method = method,
                bearerToken = bearerToken,
                body = body,
                policy = policy,
                operation = operation,
            )
        }
    }

    private fun binaryRequest(
        url: String,
        method: String,
        bearerToken: String? = null,
        contentType: String? = null,
        body: ByteArray? = null,
        progressListener: ((Long, Long) -> Unit)? = null,
        policy: RequestPolicy = RequestPolicy.IDEMPOTENT,
    ): DownloadedObject {
        val operation = operation(65_000)
        val requestBody = when {
            body == null -> null
            else -> ProgressRequestBody(
                bytes = body,
                mediaType = (contentType ?: "application/octet-stream").toMediaType(),
                progressListener = progressListener,
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("Accept", "*/*")
            .header("Connection", "close")
            .header("User-Agent", APP_USER_AGENT)
            .apply {
                if (!bearerToken.isNullOrBlank()) {
                    header("Authorization", "Bearer $bearerToken")
                }
            }
            .apply {
                when {
                    requestBody != null -> method(method, requestBody)
                    method.equals("GET", ignoreCase = true) -> get()
                    else -> method(method, null)
                }
            }
            .build()

        val profiles = profilesForPolicy(binaryProfiles, policy)
        return withRetry(url, profiles, operation, policy.allowsRetry) { client ->
            executeCall(client, request, operation).use { response ->
                val responseBody = response.body
                val contentLength = responseBody?.contentLength() ?: -1L
                val responseBytes = responseBody?.byteStream()?.use { input ->
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var read = input.read(chunk)
                    var totalRead = 0L
                    while (read >= 0) {
                        if (read > 0) {
                            buffer.write(chunk, 0, read)
                            totalRead += read
                            progressListener?.invoke(totalRead, contentLength)
                        }
                        read = input.read(chunk)
                    }
                    buffer.toByteArray()
                } ?: ByteArray(0)

                if (!response.isSuccessful) {
                    val errorText = responseBytes.toString(Charsets.UTF_8)
                    throw NetworkHttpException(response.code, buildFriendlyHttpError(response.code, errorText))
                }

                DownloadedObject(
                    bytes = responseBytes,
                    contentType = responseBody?.contentType()?.toString() ?: "application/octet-stream",
                )
            }
        }
    }

    private fun encodePath(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
        .replace("+", "%20")

    private fun <T> withRetry(
        url: String,
        profiles: List<TransportProfile>,
        operation: Operation,
        safe: Boolean,
        action: (OkHttpClient) -> T,
    ): T = NetworkRetry.execute(operation.deadline, operation.cancellation, networkCounters, safe) { attempt ->
        val profile = profiles[attempt.coerceAtMost(profiles.lastIndex)]
        try { action(profile.client) }
        catch (error: Exception) { throw decorateTransportError(url, profile.label, error) }
    }

    private fun executeCall(client: OkHttpClient, request: Request, operation: Operation): okhttp3.Response {
        operation.cancellation.check()
        val call = client.newCall(request)
        call.timeout().timeout(operation.deadline.remainingMs(), TimeUnit.MILLISECONDS)
        val latch = CountDownLatch(1)
        val responseRef = java.util.concurrent.atomic.AtomicReference<okhttp3.Response?>()
        val failureRef = java.util.concurrent.atomic.AtomicReference<IOException?>()
        val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
        val registration = operation.cancellation.onCancel { call.cancel(); latch.countDown() }
        // Registration must survive response headers: cancelling a download also cancels body reads.
        try {
            // Async DNS ensures a slow platform resolver cannot hold the caller past its deadline.
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, error: IOException) { failureRef.set(error); latch.countDown() }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    responseRef.set(response)
                    if (abandoned.get()) response.close()
                    latch.countDown()
                }
            })
            while (!latch.await(minOf(100, operation.deadline.remainingMs()), TimeUnit.MILLISECONDS)) {
                operation.cancellation.check()
            }
            operation.cancellation.check()
            operation.deadline.remainingMs()
            failureRef.get()?.let { throw it }
            val response = responseRef.get() ?: throw IOException("No HTTP response")
            val body = response.body
            if (body == null) { registration.close(); return response }
            val source = object : okio.ForwardingSource(body.source()) {
                override fun close() { try { super.close() } finally { registration.close() } }
            }
            return response.newBuilder().body(object : okhttp3.ResponseBody() {
                private val wrapped = source.buffer()
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source() = wrapped
            }).build()
        } catch (error: Exception) {
            abandoned.set(true)
            responseRef.get()?.close()
            call.cancel()
            registration.close()
            if (error is InterruptedException) { Thread.currentThread().interrupt(); throw NetworkCancelled() }
            throw error
        }
    }

    private fun decorateTransportError(url: String, routeLabel: String, error: Exception): Exception {
        if (error is IllegalStateException || error is NetworkHttpException || error is NetworkCancelled || error is NetworkDeadlineExceeded) {
            return error
        }

        val message = error.message?.trim().takeUnless { it.isNullOrBlank() } ?: error.javaClass.simpleName
        if (message.contains("[endpoint=", ignoreCase = true) && message.contains("[route=", ignoreCase = true)) {
            return error
        }

        return IOException("$message [endpoint=${describeEndpoint(url)}] [route=$routeLabel]", error)
    }

    private fun describeEndpoint(url: String): String = runCatching {
        val parsed = URI(url)
        val host = parsed.host?.trim().orEmpty()
        val path = parsed.rawPath?.trim().orEmpty().ifBlank { "/" }
        if (host.isBlank()) path else "$host$path"
    }.getOrDefault(url)

    private fun isTransientTransportError(error: Exception): Boolean {
        if (error is IllegalStateException) {
            return false
        }

        var current: Throwable? = error
        while (current != null) {
            if (current is SSLException
                || current is EOFException
                || current is SocketException
                || current is SocketTimeoutException
                || current is IOException
            ) {
                return true
            }
            current = current.cause
        }

        return false
    }

    private fun buildFriendlyHttpError(responseCode: Int, response: String): String {
        val trimmed = response.trim()
        if (trimmed.isBlank()) {
            return "HTTP $responseCode"
        }

        val parsed = runCatching { JSONObject(trimmed) }.getOrNull()
        if (parsed != null) {
            val errorCode = parsed.optInt("error_code", -1)
            val title = parsed.optString("title")

            return when {
                errorCode == 1101 ->
                    "Worker hatasi (1101): backend kurulumunda eksik adim olabilir. d1-tablolari-onar-yardimcisi.bat calistirip Worker'i yeniden deploy et."
                responseCode == 401 || responseCode == 403 ->
                    "Yetki hatasi: oturum bilgisi gecersiz veya sure dolmus olabilir. PC ile yeniden esles."
                responseCode == 404 ->
                    "Kaynak bulunamadi: Worker URL, secili PC veya ilgili veri eksik olabilir."
                title.isNotBlank() ->
                    "$title (HTTP $responseCode)"
                else ->
                    "HTTP $responseCode"
            }
        }

        return when (responseCode) {
            401, 403 -> "Yetki hatasi: oturum bilgisi gecersiz veya sure dolmus olabilir. PC ile yeniden esles."
            404 -> "Kaynak bulunamadi: Worker URL, secili PC veya ilgili veri eksik olabilir."
            in 500..599 -> "Worker tarafinda sunucu hatasi var. Backend kurulumunu ve deploy adimlarini kontrol et."
            else -> trimmed
        }
    }

    private fun cronetTextRequest(
        url: String,
        method: String,
        bearerToken: String? = null,
        body: String? = null,
        policy: RequestPolicy,
        operation: Operation,
    ): String {
        operation.cancellation.check()
        operation.deadline.remainingMs()
        networkCounters.retry()
        networkCounters.request()
        return executeCronetTextRequest(
                    url = url,
                    method = method,
                    bearerToken = bearerToken,
                    body = body,
                    operation = operation,
                )
    }

    private fun executeCronetTextRequest(
        url: String,
        method: String,
        bearerToken: String? = null,
        body: String? = null,
        operation: Operation,
    ): String {
        val responseBuffer = ByteArrayOutputStream()
        val result = CronetTextResult()
        val latch = CountDownLatch(1)
        val requestCallback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                result.failure = NetworkHttpException(info.httpStatusCode, "Unexpected redirect")
                request.cancel()
                latch.countDown()
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                result.responseInfo = info
                request.read(ByteBuffer.allocateDirect(CRONET_BUFFER_SIZE))
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                byteBuffer.flip()
                val chunk = ByteArray(byteBuffer.remaining())
                byteBuffer.get(chunk)
                responseBuffer.write(chunk)
                byteBuffer.clear()
                request.read(byteBuffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                result.responseInfo = info
                latch.countDown()
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: CronetException) {
                result.responseInfo = info
                result.failure = error
                latch.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                result.responseInfo = info
                if (result.failure == null) result.failure = IOException("Cronet istegi iptal edildi.")
                latch.countDown()
            }
        }

        val requestBuilder = getOrCreateCronetEngine(operation)
            .newUrlRequestBuilder(url, requestCallback, cronetExecutor)
            .setHttpMethod(method.uppercase(Locale.ROOT))
            .addHeader("Accept", "application/json")
            .addHeader("Connection", "close")
            .addHeader("User-Agent", APP_USER_AGENT)

        if (!bearerToken.isNullOrBlank()) {
            requestBuilder.addHeader("Authorization", "Bearer $bearerToken")
        }

        val bodyBytes = body?.toByteArray(Charsets.UTF_8)
        if (bodyBytes != null) {
            requestBuilder.addHeader("Content-Type", JSON_MEDIA_TYPE.toString())
            requestBuilder.setUploadDataProvider(ByteArrayCronetUploadProvider(bodyBytes), cronetExecutor)
        }

        val request = requestBuilder.build()
        val registration = operation.cancellation.onCancel { request.cancel(); latch.countDown() }
        try {
            operation.cancellation.check()
            request.start()
            if (!latch.await(operation.deadline.remainingMs(), TimeUnit.MILLISECONDS)) throw NetworkDeadlineExceeded()
            operation.cancellation.check()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw NetworkCancelled()
        } finally {
            request.cancel()
            registration.close()
        }

        result.failure?.let { throw it }
        val responseInfo = result.responseInfo ?: throw IOException("Cronet yanit bilgisi alinamadi.")
        val responseText = responseBuffer.toString(Charsets.UTF_8.name())
        if (responseInfo.httpStatusCode !in 200..299) {
            throw NetworkHttpException(responseInfo.httpStatusCode, buildFriendlyHttpError(responseInfo.httpStatusCode, responseText))
        }
        return responseText
    }

    private fun getOrCreateCronetEngine(operation: Operation): CronetEngine {
        sharedCronetEngine?.let { return it }

        while (!cronetLock.tryLock(minOf(100, operation.deadline.remainingMs()), TimeUnit.MILLISECONDS)) {
            operation.cancellation.check()
        }
        try {
            sharedCronetEngine?.let { return it }

            val engine = buildCronetEngine(appContext, operation)
            sharedCronetEngine = engine
            return engine
        } finally { cronetLock.unlock() }
    }

    private fun buildCronetEngine(context: Context, operation: Operation): CronetEngine {
        if (!CronetProviderInstaller.isInstalled()) {
            val install = CronetProviderInstaller.installProvider(context)
            val installDeadline = NetworkDeadline(minOf(12_000, operation.deadline.remainingMs()))
            try {
                while (!install.isComplete) {
                    operation.cancellation.check()
                    try {
                        Tasks.await(install, minOf(100, operation.deadline.remainingMs(), installDeadline.remainingMs()), TimeUnit.MILLISECONDS)
                    } catch (_: TimeoutException) { /* Check cancellation/deadline before waiting again. */ }
                }
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw NetworkCancelled()
            } catch (_: ExecutionException) {
            } catch (_: NetworkDeadlineExceeded) {
                operation.deadline.remainingMs()
            }
        }

        operation.cancellation.check()
        operation.deadline.remainingMs()

        return CronetEngine.Builder(context)
            .enableBrotli(true)
            .enableHttp2(true)
            .enableQuic(false)
            .build()
    }

    data class PairResult(
        val ownerToken: String,
        val pcId: String,
        val pcName: String,
        val status: String,
    )

    data class CommandDispatchResult(
        val commandId: String,
        val status: String,
    )

    data class FileReservation(
        val objectKey: String,
        val fileName: String,
        val uploadUrl: String,
        val downloadUrl: String,
    )

    data class DownloadedObject(
        val bytes: ByteArray,
        val contentType: String,
    )

    private data class TransportProfile(
        val label: String,
        val client: OkHttpClient,
    )

    private enum class RequestPolicy(val allowsRetry: Boolean, val allowsCronetFallback: Boolean) {
        IDEMPOTENT(allowsRetry = true, allowsCronetFallback = true),
        SAFE_MUTATION(allowsRetry = true, allowsCronetFallback = true),
        ONE_SHOT(allowsRetry = false, allowsCronetFallback = false),
    }

    private data class CronetTextResult(
        var responseInfo: UrlResponseInfo? = null,
        var failure: Exception? = null,
    )

    private class ProgressRequestBody(
        private val bytes: ByteArray,
        private val mediaType: okhttp3.MediaType,
        private val progressListener: ((Long, Long) -> Unit)? = null,
    ) : RequestBody() {
        override fun contentType() = mediaType

        override fun contentLength(): Long = bytes.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            val chunkSize = 16 * 1024
            var written = 0
            val total = bytes.size.toLong()
            while (written < bytes.size) {
                val nextChunkSize = minOf(chunkSize, bytes.size - written)
                sink.write(bytes, written, nextChunkSize)
                written += nextChunkSize
                progressListener?.invoke(written.toLong(), total)
            }
        }
    }

    private class ByteArrayCronetUploadProvider(
        private val bytes: ByteArray,
    ) : org.chromium.net.UploadDataProvider() {
        private var position = 0

        override fun getLength(): Long = bytes.size.toLong()

        override fun read(uploadDataSink: org.chromium.net.UploadDataSink, byteBuffer: ByteBuffer) {
            val remaining = bytes.size - position
            if (remaining <= 0) {
                uploadDataSink.onReadSucceeded(true)
                return
            }

            val chunkSize = minOf(byteBuffer.remaining(), remaining)
            byteBuffer.put(bytes, position, chunkSize)
            position += chunkSize
            uploadDataSink.onReadSucceeded(position >= bytes.size)
        }

        override fun rewind(uploadDataSink: org.chromium.net.UploadDataSink) {
            position = 0
            uploadDataSink.onRewindSucceeded()
        }
    }

    companion object {
        private val networkCounters = NetworkCounters()
        private val healthCache = NetworkCache<String>(16, 300_000)
        private val tokenCache = NetworkCache<Boolean>(16, 300_000)
        private val tokenRegistrations = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val iceCache = NetworkCache<String>(16, 30_000)
        private val TERMINAL_COMMAND_STATES = setOf("completed", "failed", "cancelled", "expired")
        private val eventClient = OkHttpClient.Builder().retryOnConnectionFailure(false)
            .followRedirects(false).followSslRedirects(false).readTimeout(0, TimeUnit.MILLISECONDS).build()
        private fun cacheKey(workerUrl: String, identity: String): String = workerUrl.trimEnd('/') + ":" +
            java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val APP_USER_AGENT = "UzaktanBildirimAndroid"
        private val RETRY_DELAYS_MS = longArrayOf(0L, 250L, 700L, 1400L)
        private const val CRONET_BUFFER_SIZE = 64 * 1024
        private const val CRONET_TIMEOUT_SECONDS = 25L
        private const val CRONET_PROVIDER_TIMEOUT_SECONDS = 12L
        private val ipv4FirstDns = ReorderedDns(preferIpv4 = true)
        private val ipv6FirstDns = ReorderedDns(preferIpv4 = false)
        private val dohIpv4Dns = JsonDohDns(preferIpv4 = true)
        private val tls12OnlySpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .allEnabledCipherSuites()
            .tlsVersions(TlsVersion.TLS_1_2)
            .build()
        private val cronetExecutor: ExecutorService = Executors.newCachedThreadPool()
        private val cronetLock = java.util.concurrent.locks.ReentrantLock()
        @Volatile
        private var sharedCronetEngine: CronetEngine? = null
        private val textProfiles = listOf(
            TransportProfile(
                label = "default",
                client = newHttpClient(
                    connectTimeoutSeconds = 15L,
                    readTimeoutSeconds = 15L,
                    writeTimeoutSeconds = 15L,
                    callTimeoutSeconds = 20L,
                ),
            ),
            TransportProfile(
                label = "ipv4-first",
                client = newHttpClient(
                    connectTimeoutSeconds = 15L,
                    readTimeoutSeconds = 15L,
                    writeTimeoutSeconds = 15L,
                    callTimeoutSeconds = 20L,
                    dns = ipv4FirstDns,
                ),
            ),
            TransportProfile(
                label = "ipv6-first",
                client = newHttpClient(
                    connectTimeoutSeconds = 15L,
                    readTimeoutSeconds = 15L,
                    writeTimeoutSeconds = 15L,
                    callTimeoutSeconds = 20L,
                    dns = ipv6FirstDns,
                ),
            ),
            TransportProfile(
                label = "doh-ipv4",
                client = newHttpClient(
                    connectTimeoutSeconds = 15L,
                    readTimeoutSeconds = 15L,
                    writeTimeoutSeconds = 15L,
                    callTimeoutSeconds = 20L,
                    dns = dohIpv4Dns,
                ),
            ),
            TransportProfile(
                label = "tls12-ipv4",
                client = newHttpClient(
                    connectTimeoutSeconds = 15L,
                    readTimeoutSeconds = 15L,
                    writeTimeoutSeconds = 15L,
                    callTimeoutSeconds = 20L,
                    dns = ipv4FirstDns,
                    connectionSpecs = listOf(tls12OnlySpec, ConnectionSpec.CLEARTEXT),
                ),
            ),
        )
        private val binaryProfiles = listOf(
            TransportProfile(
                label = "default",
                client = newHttpClient(
                    connectTimeoutSeconds = 30L,
                    readTimeoutSeconds = 30L,
                    writeTimeoutSeconds = 30L,
                    callTimeoutSeconds = 65L,
                ),
            ),
            TransportProfile(
                label = "ipv4-first",
                client = newHttpClient(
                    connectTimeoutSeconds = 30L,
                    readTimeoutSeconds = 30L,
                    writeTimeoutSeconds = 30L,
                    callTimeoutSeconds = 65L,
                    dns = ipv4FirstDns,
                ),
            ),
            TransportProfile(
                label = "doh-ipv4",
                client = newHttpClient(
                    connectTimeoutSeconds = 30L,
                    readTimeoutSeconds = 30L,
                    writeTimeoutSeconds = 30L,
                    callTimeoutSeconds = 65L,
                    dns = dohIpv4Dns,
                ),
            ),
            TransportProfile(
                label = "tls12-ipv4",
                client = newHttpClient(
                    connectTimeoutSeconds = 30L,
                    readTimeoutSeconds = 30L,
                    writeTimeoutSeconds = 30L,
                    callTimeoutSeconds = 65L,
                    dns = ipv4FirstDns,
                    connectionSpecs = listOf(tls12OnlySpec, ConnectionSpec.CLEARTEXT),
                ),
            ),
        )

        private fun profilesForPolicy(
            profiles: List<TransportProfile>,
            policy: RequestPolicy,
        ): List<TransportProfile> {
            return if (policy.allowsRetry) {
                profiles
            } else {
                listOf(profiles.first())
            }
        }

        private fun newHttpClient(
            connectTimeoutSeconds: Long,
            readTimeoutSeconds: Long,
            writeTimeoutSeconds: Long,
            callTimeoutSeconds: Long,
            dns: Dns = Dns.SYSTEM,
            connectionSpecs: List<ConnectionSpec> = listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT),
        ): OkHttpClient {
            return OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
                .callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
                .proxy(Proxy.NO_PROXY)
                .protocols(listOf(Protocol.HTTP_1_1))
                .dns(dns)
                .connectionSpecs(connectionSpecs)
                .build()
        }

        private class ReorderedDns(private val preferIpv4: Boolean) : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.size <= 1) {
                    return addresses
                }

                val preferred = mutableListOf<InetAddress>()
                val secondary = mutableListOf<InetAddress>()
                addresses.forEach { address ->
                    val isPreferred = if (preferIpv4) {
                        address is Inet4Address
                    } else {
                        address is Inet6Address
                    }
                    if (isPreferred) {
                        preferred += address
                    } else {
                        secondary += address
                    }
                }

                return preferred + secondary
            }
        }

        private class JsonDohDns(private val preferIpv4: Boolean) : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname.isBlank()) {
                    throw UnknownHostException("Hostname bos.")
                }

                val addresses = linkedMapOf<String, InetAddress>()
                DOH_ENDPOINTS.forEach { endpoint ->
                    DNS_TYPES.forEach { type ->
                        lookupWithEndpoint(endpoint, hostname, type).forEach { address ->
                            val key = address.hostAddress ?: address.toString()
                            addresses[key] = address
                        }
                    }
                    if (addresses.isNotEmpty()) {
                        return reorder(addresses.values.toList())
                    }
                }

                throw UnknownHostException("DNS-over-HTTPS adres bulamadi: $hostname")
            }

            private fun lookupWithEndpoint(endpoint: String, hostname: String, type: String): List<InetAddress> {
                val url = URL("$endpoint?name=${URLEncoder.encode(hostname, Charsets.UTF_8.name())}&type=$type")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = DOH_TIMEOUT_MS
                    readTimeout = DOH_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/dns-json")
                    setRequestProperty("User-Agent", APP_USER_AGENT)
                }

                return try {
                    val status = connection.responseCode
                    if (status !in 200..299) {
                        return emptyList()
                    }

                    val responseText = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val payload = JSONObject(responseText)
                    if (payload.optInt("Status", -1) != 0) {
                        return emptyList()
                    }

                    val answers = payload.optJSONArray("Answer") ?: return emptyList()
                    val expectedType = if (type == "A") DNS_TYPE_A else DNS_TYPE_AAAA
                    val resolved = mutableListOf<InetAddress>()
                    for (index in 0 until answers.length()) {
                        val answer = answers.optJSONObject(index) ?: continue
                        if (answer.optInt("type", -1) != expectedType) {
                            continue
                        }

                        val data = answer.optString("data").trim().trimEnd('.')
                        if (data.isBlank()) {
                            continue
                        }

                        runCatching { InetAddress.getByName(data) }
                            .onSuccess { resolved += it }
                    }
                    resolved
                } catch (_: Exception) {
                    emptyList()
                } finally {
                    connection.disconnect()
                }
            }

            private fun reorder(addresses: List<InetAddress>): List<InetAddress> {
                if (addresses.size <= 1) {
                    return addresses
                }

                val preferred = mutableListOf<InetAddress>()
                val secondary = mutableListOf<InetAddress>()
                addresses.forEach { address ->
                    val isPreferred = if (preferIpv4) {
                        address is Inet4Address
                    } else {
                        address is Inet6Address
                    }
                    if (isPreferred) {
                        preferred += address
                    } else {
                        secondary += address
                    }
                }
                return preferred + secondary
            }
        }

        private val DOH_ENDPOINTS = listOf(
            "https://dns.google/resolve",
            "https://cloudflare-dns.com/dns-query",
        )
        private val DNS_TYPES = listOf("A", "AAAA")
        private const val DNS_TYPE_A = 1
        private const val DNS_TYPE_AAAA = 28
        private const val DOH_TIMEOUT_MS = 4500
    }
}
