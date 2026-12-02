package com.uzaktanbildirim.mobile

import okhttp3.OkHttpClient

/** A bounded, operation-owned connection. Closing/cancelling the operation always releases it. */
internal class CommandEventWaiter(
    client: OkHttpClient,
    workerUrl: String,
    ownerToken: String,
    private val pcId: String,
    private val commandId: String,
    private val deadline: NetworkDeadline,
    private val cancellation: NetworkCancellation,
    counters: NetworkCounters,
) : AutoCloseable {
    private val signal = CommandEventSignal(pcId, commandId)
    private val subscription = OwnerEventSubscription(
        client, workerUrl, ownerToken, pcId, deadline, cancellation, counters,
        onEvent = { signal.accept(it.type, it.commandId.orEmpty(), it.pcId.orEmpty()) },
        onUnavailable = { signal.disconnect() },
    )

    /** True also on reconciliation timeout; false means caller should use REST backoff. */
    fun awaitChange(maxWaitMs: Long): Boolean = signal.awaitChange(maxWaitMs, deadline, cancellation)
    override fun close() {
        subscription.close()
        signal.disconnect()
    }
}
