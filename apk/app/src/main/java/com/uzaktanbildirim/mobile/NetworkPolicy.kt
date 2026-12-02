package com.uzaktanbildirim.mobile

import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class NetworkCancelled : InterruptedIOException("Network operation cancelled")
class NetworkDeadlineExceeded : InterruptedIOException("Network operation deadline exceeded")
class NetworkHttpException(val statusCode: Int, message: String) : IOException(message)

/** Elapsed wall time, including DNS, dispatch, retries, backoff and result waits. */
class NetworkDeadline(timeoutMs: Long, private val clock: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }) {
    private val started = clock()
    private val duration = timeoutMs.coerceIn(1, 300_000)
    fun remainingMs(): Long = (duration - (clock() - started).coerceAtLeast(0)).also {
        if (it <= 0) throw NetworkDeadlineExceeded()
    }
}

/** One token per Activity operation/lifecycle; cancelling also aborts registered HTTP/socket calls. */
class NetworkCancellation {
    private val lock = Object()
    private var cancelled = false
    private val listeners = mutableSetOf<() -> Unit>()
    fun cancel() {
        val callbacks = synchronized(lock) {
            if (cancelled) return
            cancelled = true
            lock.notifyAll()
            listeners.toList().also { listeners.clear() }
        }
        callbacks.forEach { runCatching(it) }
    }
    fun check() {
        if (Thread.currentThread().isInterrupted || synchronized(lock) { cancelled }) throw NetworkCancelled()
    }
    fun onCancel(callback: () -> Unit): AutoCloseable {
        val callNow = synchronized(lock) { if (cancelled) true else { listeners.add(callback); false } }
        if (callNow) callback()
        return AutoCloseable { synchronized(lock) { listeners.remove(callback) } }
    }
    fun pause(milliseconds: Long, deadline: NetworkDeadline) {
        synchronized(lock) {
            check()
            try { lock.wait(minOf(milliseconds.coerceAtLeast(1), deadline.remainingMs())) }
            catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw NetworkCancelled() }
            check()
            deadline.remainingMs()
        }
    }
}

data class NetworkSnapshot(val requests: Long, val retries: Long, val socketMessages: Long, val socketConnections: Long)
class NetworkCounters {
    private val requests = AtomicLong()
    private val retries = AtomicLong()
    private val socketMessages = AtomicLong()
    private val socketConnections = AtomicLong()
    internal fun request() { requests.incrementAndGet() }
    internal fun retry() { retries.incrementAndGet() }
    internal fun socketMessage() { socketMessages.incrementAndGet() }
    internal fun socketConnection() { socketConnections.incrementAndGet() }
    fun snapshot() = NetworkSnapshot(requests.get(), retries.get(), socketMessages.get(), socketConnections.get())
}

internal object NetworkRetry {
    fun isRetryable(error: Throwable): Boolean = when (error) {
        is NetworkCancelled, is NetworkDeadlineExceeded, is InterruptedException -> false
        is NetworkHttpException -> error.statusCode == 408 || error.statusCode == 429 || error.statusCode in 500..599
        is IOException -> true
        else -> false
    }
    fun <T> execute(deadline: NetworkDeadline, cancellation: NetworkCancellation, counters: NetworkCounters,
                    safe: Boolean, action: (Int) -> T): T {
        val attempts = if (safe) 3 else 1
        repeat(attempts) { attempt ->
            cancellation.check(); deadline.remainingMs()
            if (attempt > 0) {
                cancellation.pause(if (attempt == 1) 250 else 700, deadline)
                counters.retry()
            }
            counters.request()
            try { return action(attempt) }
            catch (error: Exception) {
                cancellation.check(); deadline.remainingMs()
                if (!isRetryable(error) || attempt == attempts - 1) throw error
            }
        }
        error("Unreachable")
    }
}

/** Memory-only LRU, bounded by size and TTL; callers use hashed credentials in keys. */
internal class NetworkCache<T>(private val capacity: Int, private val ttlMs: Long,
                               private val clock: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }) {
    private val entries = LinkedHashMap<String, Pair<Long, T>>(16, .75f, true)
    @Synchronized fun get(key: String): T? {
        val entry = entries[key] ?: return null
        if (clock() - entry.first >= ttlMs) { entries.remove(key); return null }
        return entry.second
    }
    @Synchronized fun put(key: String, value: T) {
        entries.entries.removeAll { clock() - it.value.first >= ttlMs }
        entries[key] = clock() to value
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }
    @Synchronized fun clear() = entries.clear()
}

internal object CommandLifetime {
    fun defaultTtlMs(type: String): Long = when {
        type.startsWith("input-") -> 5_000L
        type == "p2p-start" || type == "camera-live-stop" -> 30_000L
        type.startsWith("file-") || type.startsWith("files-") -> 30L * 60_000L
        else -> 60_000L
    }
    fun remaining(expiresAt: Long, now: Long, operationLimitMs: Long): Long =
        if (expiresAt <= now) 0 else minOf(expiresAt - now, operationLimitMs.coerceIn(1, 300_000))
}

/** Coalesced invalidations avoid both lost wakeups and an unbounded per-message queue. */
internal class CommandEventSignal(private val pcId: String, private val commandId: String) {
    private val lock = Object()
    private var pending = false
    private var disconnected = false
    fun accept(type: String, command: String, pc: String) {
        if ((type == "command-updated" && command == commandId) || (type == "pc-state" && pc == pcId)) {
            synchronized(lock) { pending = true; lock.notifyAll() }
        }
    }
    fun disconnect() { synchronized(lock) { disconnected = true; lock.notifyAll() } }
    fun awaitChange(maxWaitMs: Long, deadline: NetworkDeadline, cancellation: NetworkCancellation): Boolean {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(minOf(maxWaitMs, deadline.remainingMs()))
        synchronized(lock) {
            while (!pending && !disconnected) {
                cancellation.check()
                val left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime())
                if (left <= 0) break
                try { lock.wait(minOf(100, left, deadline.remainingMs()).coerceAtLeast(1)) }
                catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw NetworkCancelled() }
            }
            cancellation.check(); deadline.remainingMs()
            pending = false
            return !disconnected
        }
    }
}
