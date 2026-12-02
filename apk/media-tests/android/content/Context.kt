package android.content
import android.os.PowerManager
import android.net.wifi.WifiManager
import android.app.NotificationManager
open class Context {
    companion object { const val WIFI_SERVICE = "wifi" }
    val applicationContext get() = this
    var starts = 0
    var stops = 0
    var failStart = false
    val power = PowerManager()
    val wifi = WifiManager()
    fun <T> getSystemService(type: Class<T>): T = type.cast(if (type == PowerManager::class.java) power else NotificationManager())
    fun getSystemService(name: String): Any = wifi
    fun startForegroundService(intent: Intent) { if (failStart) error("Denied"); starts++ }
    fun stopService(intent: Intent) { stops++ }
}
class Intent(context: Context? = null, type: Class<*>? = null) {
    companion object { const val FLAG_ACTIVITY_SINGLE_TOP=1; const val FLAG_ACTIVITY_CLEAR_TOP=2 }
    var flags = 0
    var action: String? = null
    fun setAction(value: String) = apply { action=value }
}
