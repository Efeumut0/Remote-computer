package com.uzaktanbildirim.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService

/**
 * Legacy, explicitly requested foreground indication on Android 26–34.
 * FCM delivery and scheduled work are independent; Android 35 uses jobs instead of a keepalive FGS.
 */
class RemoteBackgroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A dead legacy indication must not restart itself indefinitely or consume the dataSync budget.
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        try {
            startAsForeground()
        } catch (error: Exception) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            NotificationWorkFeedback.error(this, "Arka plan servisi baslatilamadi; bildirim isleri WorkManager ile devam eder.", error)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 allows only a few seconds to stop after the dataSync budget expires.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        NotificationWorkFeedback.error(this, "Arka plan servisi sure sinirina ulasti ve durduruldu.")
    }

    override fun onTimeout(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startAsForeground() {
        val manager = getSystemService<NotificationManager>() ?: error("Bildirim yoneticisi bulunamadi.")
        ensureChannel(manager)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            4201,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app_brand_logo_v2_mono)
            .setContentTitle("Uzaktan Bildirim arka planda aktif")
            .setContentText("Arka plan gostergesi acik. Bildirim isleri ayrica planlanir.")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Arka plan servisi",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Kullanici tarafindan acilan eski arka plan gostergesi."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "remote_background_service"
        private const val NOTIFICATION_ID = 4200

        /** Servisi baslatir (kullanici ozelligi actiysa). */
        fun start(context: Context) {
            if (Build.VERSION.SDK_INT >= 35) {
                // Also covers MainActivity's existing start call without changing its settings integration.
                try {
                    BackgroundPermissionMonitorWorker.schedule(context.applicationContext)
                    NotificationBackgroundWorker.enqueueTokenRegistration(context.applicationContext)
                } catch (error: Exception) {
                    NotificationWorkFeedback.error(context, "Bildirim arka plan isleri planlanamadi.", error)
                }
                return
            }
            val intent = Intent(context, RemoteBackgroundService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (error: Exception) {
                NotificationWorkFeedback.error(context, "Arka plan servisi baslatilamadi.", error)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, RemoteBackgroundService::class.java))
            } catch (error: Exception) {
                NotificationWorkFeedback.error(context, "Arka plan servisi durdurulamadi.", error)
            }
        }
    }
}
