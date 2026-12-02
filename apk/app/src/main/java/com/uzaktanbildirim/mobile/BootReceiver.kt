package com.uzaktanbildirim.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager

/** Credential-protected settings are read only after unlock; boot uses scheduled jobs, never an FGS. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                ACTION_QUICKBOOT_POWERON, ACTION_HTC_QUICKBOOT_POWERON)) return
        val appContext = context.applicationContext
        if (appContext.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
        if (!DeviceStore(appContext).autoStartServiceEnabled) return
        // WorkManager can initialize its database on this path. Do not do that on the broadcast main thread.
        val pending = goAsync()
        Thread({
            try {
                BackgroundPermissionMonitorWorker.schedule(appContext)
                NotificationBackgroundWorker.enqueueTokenRegistration(appContext)
            } catch (error: Exception) {
                NotificationWorkFeedback.error(appContext, "Acilis sonrasi bildirim isi planlanamadi.", error)
            } finally { pending.finish() }
        }, "BootNotificationSetup").start()
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
