package com.uzaktanbildirim.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.UUID

class RemoteFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val store = DeviceStore(applicationContext)
        store.fcmToken = token

        if (store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank()) {
            NotificationBackgroundWorker.enqueueTokenRegistration(applicationContext)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val dataType = message.data["type"]
        if (dataType == "clipboard-sync") {
            val changedAt = message.data["changedAt"]?.toLongOrNull()
                ?: message.sentTime.takeIf { it > 0L }
            NotificationBackgroundWorker.enqueueClipboard(applicationContext, message.data["pcId"], changedAt,
                message.priority == RemoteMessage.PRIORITY_HIGH)
            return
        }

        ensureChannel()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val actionIdentity = UUID.randomUUID().toString()
        val notificationId = actionIdentity.hashCode() and Int.MAX_VALUE
        // Mesaj data-only geldigi icin baslik/metni once data'dan oku (notification alani null olabilir).
        val title = message.data["title"] ?: message.notification?.title ?: "Uzaktan Bildirim"
        val body = message.data["body"] ?: message.notification?.body ?: "Yeni bir olay alindi."
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app_brand_logo_v2_mono)
            .setLargeIcon(createLogoBitmap())
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)

        if (dataType == "startup") {
            val pcId = message.data["pcId"]?.takeIf { it.isNotBlank() }
                ?: DeviceStore(applicationContext).pairedPcId.takeIf { it.isNotBlank() }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            // 1. sira: her zaman "Zorla Kapat" (sabit, sol ust).
            val forceShutdownIntent = Intent(this, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_FORCE_SHUTDOWN
                data = Uri.parse("uzaktanbildirim://notification/$actionIdentity/shutdown")
                putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                if (pcId != null) putExtra(NotificationActionReceiver.EXTRA_PC_ID, pcId)
            }
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_app_brand_logo_v2_mono,
                    "Zorla Kapat",
                    PendingIntent.getBroadcast(this, notificationId * 10, forceShutdownIntent, pendingFlags),
                ).build(),
            )

            // 2. ve 3. sira: kullanicinin tanimladigi ozel butonlar (makrolar).
            val macros = NotificationMacroStore.load(DeviceStore(applicationContext))
            val usableSlots = macros.indices.filter { macros[it]?.isUsable == true }
            NotificationActionLayout.slots(usableSlots).forEach { slotIndex ->
                val macro = requireNotNull(macros[slotIndex])
                val macroIntent = Intent(this, NotificationActionReceiver::class.java).apply {
                    action = NotificationActionReceiver.ACTION_RUN_MACRO
                    data = Uri.parse("uzaktanbildirim://notification/$actionIdentity/macro/$slotIndex")
                    putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(NotificationActionReceiver.EXTRA_SLOT_INDEX, slotIndex)
                    if (pcId != null) putExtra(NotificationActionReceiver.EXTRA_PC_ID, pcId)
                }
                builder.addAction(
                    NotificationCompat.Action.Builder(
                        R.drawable.ic_app_brand_logo_v2_mono,
                        macro.label,
                        PendingIntent.getBroadcast(
                            this,
                            notificationId * 10 + slotIndex + 1,
                            macroIntent,
                            pendingFlags,
                        ),
                    ).build(),
                )
            }
            if (NotificationActionLayout.needsMore(usableSlots)) {
                val moreIntent = Intent(this, NotificationMacroSelectionActivity::class.java).apply {
                    data = Uri.parse("uzaktanbildirim://notification/$actionIdentity/more")
                    putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    if (pcId != null) putExtra(NotificationActionReceiver.EXTRA_PC_ID, pcId)
                }
                builder.addAction(R.drawable.ic_app_brand_logo_v2_mono, "Diğer",
                    PendingIntent.getActivity(this, notificationId, moreIntent, pendingFlags))
            }
        }

        if (NotificationWorkFeedback.canNotify(this)) {
            try {
                manager.notify(notificationId, builder.build())
            } catch (error: SecurityException) {
                NotificationWorkFeedback.error(this, "Bildirim izni olmadigi icin olay gosterilemedi.", error)
            }
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Remote Notifications",
            NotificationManager.IMPORTANCE_HIGH,
        )
        manager.createNotificationChannel(channel)
    }

    private fun createLogoBitmap(): Bitmap? {
        val drawable = ContextCompat.getDrawable(this, R.drawable.ic_app_brand_logo_v3) ?: return null
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 96
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 96
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    companion object {
        private const val CHANNEL_ID = "remote_notifications"
    }
}
