package com.uzaktanbildirim.mobile
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.webrtc.VideoFrame

private fun CountDownLatch.waitForTest() { check(await(3,TimeUnit.SECONDS)) { "Worker timed out" } }
private class Buffer(private val block: (() -> Unit)? = null): VideoFrame.Buffer, VideoFrame.I420Buffer {
    override val width=4; override val height=2
    override val strideY=6; override val strideU=3; override val strideV=3
    override val dataY=ByteBuffer.wrap(byteArrayOf(16,80,145.toByte(),235.toByte(),7,7,235.toByte(),145.toByte(),80,16,7,7))
    override val dataU=ByteBuffer.wrap(byteArrayOf(128.toByte(),128.toByte(),7))
    override val dataV=ByteBuffer.wrap(byteArrayOf(128.toByte(),128.toByte(),7))
    val released=CountDownLatch(1)
    override fun toI420(): VideoFrame.I420Buffer { block?.invoke(); return this }
    override fun release() { released.countDown() }
}
fun runRecordingChecks() {
    val buffer=Buffer()
    val plain=IntArray(6)
    RecordingPixels.convert(buffer.dataY,6,buffer.dataU,3,buffer.dataV,3,3,2,0,plain)
    check(plain[0]==0xff000000.toInt() && plain[3]==0xffffffff.toInt())
    for (rotation in listOf(90,180,270)) {
        val rotated=IntArray(6)
        RecordingPixels.convert(buffer.dataY,6,buffer.dataU,3,buffer.dataV,3,3,2,rotation,rotated)
        val expected=when(rotation) { 90 -> intArrayOf(3,0,4,1,5,2); 180 -> intArrayOf(5,4,3,2,1,0); else -> intArrayOf(2,5,1,4,0,3) }
        check(rotated.contentEquals(expected.map { plain[it] }.toIntArray()))
    }
    val color=IntArray(2)
    RecordingPixels.convert(ByteBuffer.wrap(byteArrayOf(82,82)),2,ByteBuffer.wrap(byteArrayOf(90)),1,
        ByteBuffer.wrap(byteArrayOf(240.toByte())),1,2,1,0,color)
    check((color[0] ushr 16 and 255)>250 && (color[0] ushr 8 and 255)<4 && (color[0] and 255)<4)
    println("PASS recording I420 color/strides/content crop/90-180-270 rotation")
    val frame=VideoFrame(buffer,90)
    val delivered=CountDownLatch(1)
    val sink=RecordingFrameSink(onBitmap={ bitmap ->
        check(frame.refs.get()==1) { "Decoder texture must be released before encoder delivery" }
        check(bitmap.width==2 && bitmap.height==3)
        bitmap.recycle(); delivered.countDown()
    },onError={ throw AssertionError(it) })
    sink.setContentSize(3,2); sink.onFrame(frame); delivered.waitForTest(); sink.close()
    check(frame.refs.get()==1)
    // Hold the conversion worker while more decoder frames arrive, then close it.
    val entered=CountDownLatch(1); val release=CountDownLatch(1)
    val blocked=Buffer { entered.countDown(); release.waitForTest() }
    val pending=VideoFrame(blocked,0)
    val closed=RecordingFrameSink(onBitmap={ error("Closed recording delivered a frame") })
    closed.onFrame(pending); entered.waitForTest()
    val dropped=VideoFrame(Buffer(),0)
    repeat(100) { closed.onFrame(dropped) }
    check(dropped.refs.get()==1 && pending.refs.get()==2)
    closed.close(); closed.close(); release.countDown(); blocked.released.waitForTest()
    val until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3)
    while(pending.refs.get()!=1 && System.nanoTime()<until) Thread.yield()
    check(pending.refs.get()==1)
    val jpegDone=CountDownLatch(1)
    val jpeg=RecordingFrameSink(onBitmap={ it.recycle(); jpegDone.countDown() })
    jpeg.submitJpeg(byteArrayOf(1),2,2); jpegDone.waitForTest(); jpeg.close()
    println("PASS recording without View: decoder ownership, bounded in-flight, close drain, JPEG input")
}
fun runIceChecks() {
    val queue=RemoteIceQueue<String>(2)
    val added=mutableListOf<String>()
    check(queue.offer("host-wifi",added::add))
    check(queue.offer("stun",added::add))
    check(added.isEmpty())
    check(!queue.offer("overflow",added::add))
    queue.descriptionReady(added::add)
    check(added==listOf("host-wifi","stun"))
    queue.offer("later",added::add); queue.descriptionReady(added::add)
    check(added==listOf("host-wifi","stun","later"))
    queue.close(); check(!queue.offer("stale",added::add))
    val cancelled=RemoteIceQueue<String>()
    cancelled.offer("host",added::add); cancelled.close(); cancelled.descriptionReady { error("Cancelled SDP installed ICE") }
    println("PASS early Wi-Fi ICE survives asynchronous SDP; ordered/once/bounded/cancelled")
}
