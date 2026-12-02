package android.net.wifi
class WifiManager {
    companion object { const val WIFI_MODE_FULL_HIGH_PERF=3 }
    val locks= mutableListOf<WifiLock>()
    fun createWifiLock(mode: Int, tag: String) = WifiLock().also { locks.add(it) }
    class WifiLock {
        var isHeld=false
        var releases=0
        fun setReferenceCounted(value: Boolean) {}
        fun acquire() { check(!isHeld); isHeld=true }
        fun release() { check(isHeld); isHeld=false; releases++ }
    }
}
