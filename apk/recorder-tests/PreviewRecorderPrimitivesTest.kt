package com.uzaktanbildirim.mobile

/** Run with run-tests.ps1; no Android runtime or test dependencies required. */
fun main() {
    // Catch distortion/unsupported odd sizes and ignored hardware alignment.
    check(PreviewRecorderGeometry.alignedSize(1920, 1080, 2, 2) == (1920 to 1080))
    check(PreviewRecorderGeometry.alignedSize(1081, 1921, 16, 16) == (1088 to 1936))
    check(PreviewRecorderGeometry.alignedSize(1, 1, 2, 2) == (2 to 2))
    check(runCatching { PreviewRecorderGeometry.alignedSize(0, 10, 2, 2) }.isFailure)
    check(runCatching { PreviewRecorderGeometry.alignedSize(Int.MAX_VALUE, 10, 2, 2) }.isFailure)
    check(PreviewRecorderGeometry.fitScale(1920, 1080, 1000, 1000) == (1f to 0.5625f))
    check(PreviewRecorderGeometry.fitScale(1080, 1920, 1000, 1000) == (0.5625f to 1f))

    // Catch unbounded backlog, ownership leaks, rate-limit errors, and loss on stop.
    val disposed = mutableListOf<Int>()
    val frames = PreviewRecorderFrames<Int>(10) { disposed.add(it) }
    check(frames.offer(1, 1_000_000_000))
    check(!frames.offer(2, 1_050_000_000))
    check(frames.offer(3, 1_100_000_000))
    check(disposed == listOf(2, 1))
    check(frames.take(0) == PreviewRecorderFrames.Frame(3, 1_100_000_000))
    check(!frames.offer(4, 1_099_000_000))
    check(frames.offer(5, 1_900_000_000))
    frames.close()
    check(!frames.offer(6, 2_000_000_000))
    check(!frames.isDrained)
    check(frames.take(0)?.value == 5)
    check(frames.isDrained)
    frames.close()
    check(disposed == listOf(2, 1, 4, 6))

    val discarded = PreviewRecorderFrames<Int>(12) { disposed.add(it) }
    discarded.offer(7, 0)
    discarded.discard()
    check(discarded.isDrained && disposed.last() == 7)

    // Catch synthetic fixed-fps timestamps that speed up a stalled remote stream.
    val timeline = PreviewRecorderTimeline()
    check(timeline.presentationTimeUs(-10_000_000) == 0L)
    check(timeline.presentationTimeUs(90_000_000) == 100_000L)
    check(timeline.presentationTimeUs(1_490_000_000) == 1_500_000L)
    check(timeline.presentationTimeUs(1_490_000_000) == 1_500_001L)

    // Catch a lost wakeup on stop and races that dispose or consume a frame twice.
    val recycled = java.util.Collections.synchronizedList(mutableListOf<Int>())
    val consumed = java.util.Collections.synchronizedList(mutableListOf<Int>())
    val concurrent = PreviewRecorderFrames<Int>(10) { recycled.add(it) }
    val consumer = Thread {
        while (!concurrent.isDrained) concurrent.take(1)?.let { consumed.add(it.value) }
    }
    consumer.start()
    repeat(1_000) { concurrent.offer(it, it * 100_000_000L) }
    concurrent.close()
    consumer.join(2_000)
    check(!consumer.isAlive)
    check((recycled + consumed).sorted() == (0 until 1_000).toList())
    val waiting = PreviewRecorderFrames<Int>(10) { error("No frame should be disposed") }
    val waitEntered = java.util.concurrent.CountDownLatch(1)
    val waiter = Thread { waitEntered.countDown(); check(waiting.take(10_000) == null) }
    waiter.start()
    check(waitEntered.await(1, java.util.concurrent.TimeUnit.SECONDS))
    waiting.close()
    waiter.join(2_000)
    check(!waiter.isAlive)
    println("PASS: aligned sizes, aspect fit, bounded ownership, pacing, stop drain, monotonic capture timestamps")
}
