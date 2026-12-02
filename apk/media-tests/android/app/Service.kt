package android.app
import android.content.Context
import android.content.Intent
import android.os.IBinder
open class Service: Context() {
    companion object { const val START_NOT_STICKY=2; const val STOP_FOREGROUND_REMOVE=1 }
    var foreground=false
    var selfStopped=false
    open fun onBind(intent: Intent?): IBinder? = null
    open fun onStartCommand(intent: Intent?, flags: Int, startId: Int)=0
    open fun onTaskRemoved(intent: Intent?) {}
    open fun onDestroy() {}
    fun startForeground(id: Int, notification: Any, type: Int=0) { foreground=true }
    fun stopForeground(flags: Int) { foreground=false }
    fun stopSelf() { selfStopped=true }
}
class NotificationChannel(id: String, name: String, importance: Int)
class NotificationManager {
    companion object { const val IMPORTANCE_LOW=2 }
    fun createNotificationChannel(channel: NotificationChannel) {}
}
object PendingIntent {
    const val FLAG_UPDATE_CURRENT=1
    const val FLAG_IMMUTABLE=2
    fun getActivity(context: Context, id: Int, intent: Intent, flags: Int)=Any()
    fun getService(context: Context, id: Int, intent: Intent, flags: Int)=Any()
}
