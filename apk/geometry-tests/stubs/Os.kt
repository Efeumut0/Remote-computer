package android.os
class Looper {
    companion object {
        private val main=Looper()
        private val thread=Thread.currentThread()
        fun getMainLooper()=main
        fun myLooper(): Looper? = if (Thread.currentThread() === thread) main else null
    }
}
class Handler(looper: Looper) {
    fun post(action: () -> Unit): Boolean { synchronized(queue) { queue.add(action) }; return true }
    companion object {
        private val queue=java.util.ArrayDeque<() -> Unit>()
        fun drain() { while(true) { val action=synchronized(queue) { queue.poll() } ?: return; action() } }
    }
}
