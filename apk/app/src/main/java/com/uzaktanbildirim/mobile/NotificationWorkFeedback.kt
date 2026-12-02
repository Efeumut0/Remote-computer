package com.uzaktanbildirim.mobile

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import androidx.work.Operation
import java.util.UUID

internal object NotificationWorkFeedback {
    private const val CHANNEL = "notification_work"

    private fun builder(context: Context): NotificationCompat.Builder {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Bildirim islemleri", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(context, 4202, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_app_brand_logo_v2_mono)
            .setContentIntent(open).setContentTitle("Uzaktan Bildirim")
    }

    fun foreground(context: Context, id: UUID): ForegroundInfo {
        val notification = builder(context).setContentText("Bildirim komutu calistiriliyor.")
            .setOngoing(true).setPriority(NotificationCompat.PRIORITY_LOW).build()
        val notificationId = 10_000 + (id.hashCode() and 0x0fffffff)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(notificationId, notification)
    }

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun observeEnqueue(context: Context, operation: Operation) {
        operation.result.addListener({
            try {
                operation.result.get()
            } catch (failure: Exception) {
                error(context, "Bildirim isi WorkManager tarafindan kaydedilemedi.", failure)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun error(context: Context, message: String, error: Throwable? = null) {
        // Do not persist exception details: network exceptions can contain URLs or credentials.
        Log.e("NotificationWork", message, error)
        context.getSharedPreferences("notification_work_errors", Context.MODE_PRIVATE).edit()
            .putString("last_error", message.take(500)).putLong("last_error_at", System.currentTimeMillis()).apply()
        if (!canNotify(context)) return
        try {
            context.getSystemService(NotificationManager::class.java).notify(4203,
                builder(context).setContentTitle("Bildirim islemi tamamlanamadi")
                    .setContentText(message.take(300)).setStyle(NotificationCompat.BigTextStyle().bigText(message.take(500)))
                    .setAutoCancel(true).build())
        } catch (denied: SecurityException) {
            Log.e("NotificationWork", "Hata bildirimi icin izin yok.", denied)
        }
    }
}
