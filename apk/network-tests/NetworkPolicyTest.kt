package com.uzaktanbildirim.mobile

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private inline fun <reified T:Throwable> fails(block:()->Unit) {
    try { block(); error("Expected ${T::class.java.simpleName}") } catch (e:Throwable) { check(e is T) { "Unexpected $e" } }
}
fun main() {
    var clock=0L
    val deadline=NetworkDeadline(100) {clock}
    clock=99; check(deadline.remainingMs()==1L)
    clock=100; fails<NetworkDeadlineExceeded> {deadline.remainingMs()}
    val permanent=NetworkCounters(); var tries=0
    fails<NetworkHttpException> {
        NetworkRetry.execute(NetworkDeadline(2000),NetworkCancellation(),permanent,true) {
            tries++; throw NetworkHttpException(401,"Unauthorized")
        }
    }
    check(tries==1 && permanent.snapshot().retries==0L)
    val counters=NetworkCounters(); tries=0
    val value=NetworkRetry.execute(NetworkDeadline(3000),NetworkCancellation(),counters,true) {
        tries++; if(tries<3) throw IOException("transient") else "done"
    }
    check(value=="done" && tries==3 && counters.snapshot().requests==3L && counters.snapshot().retries==2L)
    tries=0
    fails<IOException> {
        NetworkRetry.execute(NetworkDeadline(2000),NetworkCancellation(),NetworkCounters(),false) {
            tries++; throw IOException("uncertain one-shot mutation")
        }
    }
    check(tries==1)
    val cancellation=NetworkCancellation(); var callbacks=0
    cancellation.onCancel {callbacks++}; cancellation.cancel(); cancellation.cancel()
    check(callbacks==1); fails<NetworkCancelled> {cancellation.check()}
    cancellation.onCancel {callbacks++}; check(callbacks==2)
    var now=0L; val cache=NetworkCache<String>(2,100) {now}
    cache.put("a","A"); cache.put("b","B"); check(cache.get("a")=="A"); cache.put("c","C")
    check(cache.get("b")==null); now=100; check(cache.get("a")==null)
    val signal=CommandEventSignal("pc","cmd")
    signal.accept("command-updated","cmd","")
    check(signal.awaitChange(1000,NetworkDeadline(2000),NetworkCancellation()))
    signal.disconnect(); check(!signal.awaitChange(1000,NetworkDeadline(2000),NetworkCancellation()))
    val waiting=CommandEventSignal("pc","cmd"); val token=NetworkCancellation(); val entered=CountDownLatch(1)
    var wasCancelled=false
    val thread=Thread { entered.countDown(); try {waiting.awaitChange(10000,NetworkDeadline(11000),token)} catch (_:NetworkCancelled) {wasCancelled=true} }
    thread.start(); check(entered.await(2,TimeUnit.SECONDS)); token.cancel(); thread.join(2000)
    check(!thread.isAlive && wasCancelled)
    check(CommandLifetime.remaining(100,100,1000)==0L)
    check(CommandLifetime.remaining(200,100,1000)==100L)
    check(CommandLifetime.defaultTtlMs("input-mouse")==5000L)
    check(CommandLifetime.defaultTtlMs("p2p-start")==30000L)
    check(CommandLifetime.defaultTtlMs("files-import")==1800000L)
    println("PASS network deadlines, permanent/transient/one-shot retries, cancellation, TTL/LRU, event wakeup and command expiry")
}
