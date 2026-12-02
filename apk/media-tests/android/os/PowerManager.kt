package android.os
interface IBinder
class Looper { companion object { fun getMainLooper()=Looper() } }
class Handler(looper: Looper) { fun post(action: () -> Unit) { action() } }
object Build { object VERSION { var SDK_INT=35 } }
class PowerManager {
    companion object { const val PARTIAL_WAKE_LOCK=1 }
    val locks= mutableListOf<WakeLock>()
    fun newWakeLock(type: Int, tag: String) = WakeLock().also { locks.add(it) }
    class WakeLock {
        var isHeld=false
        var releases=0
        fun setReferenceCounted(value: Boolean) {}
        fun acquire() { check(!isHeld); isHeld=true }
        fun release() { check(isHeld); isHeld=false; releases++ }
    }
}
