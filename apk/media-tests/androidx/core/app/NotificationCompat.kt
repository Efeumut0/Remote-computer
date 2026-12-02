package androidx.core.app
import android.content.Context
object NotificationCompat {
    class Builder(context: Context, channel: String) {
        fun setSmallIcon(icon: Int)=this
        fun setContentTitle(title: String)=this
        fun setContentText(text: String)=this
        fun setContentIntent(intent: Any)=this
        fun setOngoing(value: Boolean)=this
        fun setOnlyAlertOnce(value: Boolean)=this
        fun addAction(icon: Int, title: String, action: Any)=this
        fun build()=Any()
    }
}
