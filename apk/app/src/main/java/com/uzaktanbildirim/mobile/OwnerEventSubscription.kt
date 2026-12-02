package com.uzaktanbildirim.mobile

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class OwnerNetworkEvent(val type: String, val commandId: String? = null, val pcId: String? = null)

/** Single connection, no autonomous reconnect; Activity owns foreground lifetime and fallback. */
internal class OwnerEventSubscription(
    client: OkHttpClient, workerUrl: String, ownerToken: String, pcId: String,
    deadline: NetworkDeadline, cancellation: NetworkCancellation, counters: NetworkCounters,
    onEvent: (OwnerNetworkEvent) -> Unit, onUnavailable: () -> Unit,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    private val socket: WebSocket
    private lateinit var registration: AutoCloseable
    init {
        cancellation.check()
        val url = (workerUrl.trimEnd('/') + "/api/mobile/events").toHttpUrl().newBuilder()
            .addQueryParameter("pcId", pcId).build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $ownerToken").build()
        counters.socketConnection()
        socket = client.newBuilder()
            .connectTimeout(minOf(2_000, deadline.remainingMs()), TimeUnit.MILLISECONDS)
            .callTimeout(deadline.remainingMs(), TimeUnit.MILLISECONDS)
            .build().newWebSocket(request, object : WebSocketListener() {
                private fun unavailable() {
                    if (closed.compareAndSet(false, true)) runCatching(onUnavailable)
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    counters.socketMessage()
                    if (closed.get() || text.length > 16_384) return
                    val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                    val parsed = when (event.optString("type")) {
                        "command-updated" -> event.optString("commandId").takeIf { it.isNotBlank() }
                            ?.let { OwnerNetworkEvent("command-updated", commandId = it) }
                        "pc-state" -> event.optString("pcId").takeIf { it == pcId }
                            ?.let { OwnerNetworkEvent("pc-state", pcId = it) }
                        else -> null
                    } ?: return
                    if (!closed.get()) runCatching { onEvent(parsed) }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { unavailable() }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, null); unavailable()
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { unavailable() }
            })
        registration = cancellation.onCancel { close() }
    }
    override fun close() {
        closed.set(true)
        socket.cancel()
        // A token already cancelled at construction invokes close before registration is assigned.
        if (::registration.isInitialized) registration.close()
    }
}
