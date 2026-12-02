package com.uzaktanbildirim.mobile

/** SDP installation is asynchronous; early host candidates must survive until it completes. */
internal class RemoteIceQueue<T>(private val limit: Int = 128) {
    private val pending = ArrayDeque<T>()
    private var ready = false
    private var closed = false
    @Synchronized fun offer(candidate: T, add: (T) -> Unit): Boolean {
        if (closed) return false
        if (ready) add(candidate)
        else {
            if (pending.size >= limit) return false
            pending.addLast(candidate)
        }
        return true
    }
    @Synchronized fun descriptionReady(add: (T) -> Unit) {
        if (closed) return
        ready = true
        while (pending.isNotEmpty()) add(pending.removeFirst())
    }
    @Synchronized fun close() { closed = true; pending.clear() }
}
