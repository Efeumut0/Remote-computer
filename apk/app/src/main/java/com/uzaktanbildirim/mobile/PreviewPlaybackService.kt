package com.uzaktanbildirim.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat

/** User-started remote media only; never started by the boot receiver. */
class PreviewPlaybackService : Service() {
    private var cpuLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var stopping = false
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !requested) {
            stopPlayback()
            return START_NOT_STICKY
        }
        stopping = false
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Canli goruntu", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 4310, Intent(this, MainActivity::class.java).apply {
                this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 4311, Intent(this, PreviewPlaybackService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_app_brand_logo_v2_mono)
                .setContentTitle("Uzak medya baglantisi acik")
                .setContentText("Ses, ekran, kamera ve kayitlar arka planda devam ediyor.")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(R.drawable.ic_app_brand_logo_v2_mono, "Yayini durdur", stop).build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, notification)
            if (cpuLock == null) cpuLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UzaktanBildirim:RemoteMedia").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            // Keep the selected Wi-Fi path awake while the user is receiving media.
            if (wifiLock == null) wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "UzaktanBildirim:RemoteMedia").apply {
                    setReferenceCounted(false)
                    acquire()
                }
        } catch (error: Exception) {
            NotificationWorkFeedback.error(this, "Canli goruntu arka plan servisi baslatilamadi.", error)
            stopPlayback()
        }
        return START_NOT_STICKY
    }
    private fun stopPlayback() {
        if (stopping) return
        stopping = true
        requested = false
        try { onStopRequested?.invoke() }
        finally {
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
    private fun releaseLocks() {
        cpuLock?.let { if (it.isHeld) it.release() }; cpuLock = null
        wifiLock?.let { if (it.isHeld) it.release() }; wifiLock = null
    }
    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { stopPlayback(); super.onTaskRemoved(rootIntent) }
    companion object {
        private const val ID = 4310
        private const val CHANNEL = "preview_playback"
        private const val ACTION_STOP = "com.uzaktanbildirim.mobile.STOP_PREVIEW"
        var onStopRequested: (() -> Unit)? = null
        @Volatile private var requested = false
        fun start(context: Context) {
            if (requested) return
            requested = true
            // Caller must be a visible Activity responding to the user's Play action.
            try { context.startForegroundService(Intent(context, PreviewPlaybackService::class.java)) }
            catch (error: Exception) {
                requested = false
                NotificationWorkFeedback.error(context, "Canli baglanti servisi baslatilamadi.", error)
                onStopRequested?.invoke()
            }
        }
        fun stop(context: Context) {
            requested = false
            context.stopService(Intent(context, PreviewPlaybackService::class.java))
        }
    }
}
