package com.uzaktanbildirim.mobile

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

/** Standalone JVM regressions; no Android stubs, network, or additional Gradle dependencies. */
fun main() = runBlocking {
    var state = NotificationMacroProgress()
    var now = 1_000L
    val events = mutableListOf<String>()
    val firstResult = CompletableDeferred<Boolean>()
    val running = async {
        NotificationMacroExecution.run("work-123", listOf(500L, 0L),
            load = { state }, save = { state = it }, now = { now },
            wait = { events += "wait:$it"; now += it },
            await = { step, id ->
                events += "send:$step:$id"
                if (step == 0) firstResult.await() else true
            })
    }
    yield()
    check(events == listOf("send:0:macro-work-123-step-0")) { "Must await completion before delay or next send: $events" }
    firstResult.complete(true)
    running.await()
    check(events == listOf("send:0:macro-work-123-step-0", "wait:500", "send:1:macro-work-123-step-1"))
    check(state.nextStep == 2)

    state = NotificationMacroProgress()
    events.clear()
    val failure = runCatching {
        NotificationMacroExecution.run("failed", listOf(300L, 0L), { state }, { state = it }, { now },
            { events += "wait" }, { index, _ -> events += "send:$index"; false })
    }.exceptionOrNull()
    check(failure is NotificationMacroFailed)
    check(events == listOf("send:0") && state.failed) { "Failure must stop without delay or later commands" }
    runCatching {
        NotificationMacroExecution.run("failed", listOf(300L, 0L), { state }, { state = it }, { now },
            {}, { _, _ -> error("Persisted failure must never resend") })
    }.onSuccess { error("Failure must survive restart") }

    state = NotificationMacroProgress(nextStep = 1, readyAtMs = now + 400)
    events.clear()
    NotificationMacroExecution.run("resume", listOf(800L, 0L), { state }, { state = it }, { now },
        { events += "wait:$it"; now += it }, { index, id -> events += "$index:$id"; true })
    check(events == listOf("wait:400", "1:macro-resume-step-1")) { "Resume must skip success and retain outstanding delay" }

    state = NotificationMacroProgress()
    val ids = mutableListOf<String>()
    repeat(2) {
        runCatching {
            NotificationMacroExecution.run("ambiguous", listOf(0L), { state }, { state = it }, { now }, {},
                { _, id -> ids += id; throw java.io.IOException("response lost") })
        }
    }
    check(ids.size == 2 && ids.distinct().size == 1 && state.nextStep == 0) { "Ambiguous retry must reuse ID" }

    // Loss of a local checkpoint after a remote success must retry the identical remote command.
    state = NotificationMacroProgress()
    ids.clear()
    runCatching {
        NotificationMacroExecution.run("disk-full", listOf(0L), { state }, { throw java.io.IOException("disk full") },
            { now }, {}, { _, id -> ids += id; true })
    }.onSuccess { error("Checkpoint write failure must propagate") }
    NotificationMacroExecution.run("disk-full", listOf(0L), { state }, { state = it },
        { now }, {}, { _, id -> ids += id; true })
    check(ids == listOf("macro-disk-full-step-0", "macro-disk-full-step-0"))

    // A cancelled worker must propagate cancellation without advancing the cursor or the next step.
    state = NotificationMacroProgress()
    events.clear()
    val cancelled = runCatching {
        NotificationMacroExecution.run("cancel", listOf(0L, 0L), { state }, { state = it }, { now }, {},
            { index, _ -> events += "send:$index"; throw CancellationException("stopped") })
    }.exceptionOrNull()
    check(cancelled is CancellationException && state.nextStep == 0 && events == listOf("send:0"))

    // Expired pauses do not add a second delay, and a final step has no successor to delay.
    state = NotificationMacroProgress(nextStep = 1, readyAtMs = now - 1)
    NotificationMacroExecution.run("elapsed", listOf(300_000L, 300_000L), { state }, { state = it },
        { now }, { error("No remaining delay") }, { index, _ -> check(index == 1); true })
    check(state.nextStep == 2 && state.readyAtMs == 0L)

    // Exhaust every sparse slot configuration; shutdown + direct macros + overflow never exceeds three.
    for (mask in 0..7) {
        val slots = (0..2).filter { mask and (1 shl it) != 0 }
        val direct = NotificationActionLayout.slots(slots)
        val more = NotificationActionLayout.needsMore(slots)
        check(1 + direct.size + (if (more) 1 else 0) <= 3)
        check(if (more) slots == listOf(0, 1, 2) && direct == listOf(0) else direct == slots)
    }

    check(NotificationActionLayout.slots(listOf(0, 1, 2)) == listOf(0))
    check(NotificationActionLayout.needsMore(listOf(0, 1, 2)))
    check(NotificationActionLayout.slots(listOf(0, 2)) == listOf(0, 2))
    check(!NotificationActionLayout.needsMore(listOf(0, 2)))
    check(NotificationActionLayout.slots(emptyList()).isEmpty())
    println("PASS: serial await, success delay, terminal/persisted failure, restart cursor/delay, stable retry IDs, checkpoint failure, cancellation, elapsed/final delay, all 8 slot layouts")
}
