package com.uzaktanbildirim.mobile
import android.content.Context
import android.content.Intent
import android.os.Build
class MainActivity
object R { object drawable { const val ic_app_brand_logo_v2_mono=1 } }
object NotificationWorkFeedback {
    var errors=0
    fun error(context: Context, message: String, error: Exception) { errors++ }
}
fun main() {
    runRecordingChecks()
    runIceChecks()
    var stopped = 0
    PreviewPlaybackService.onStopRequested = { stopped++ }
    for (api in listOf(26,30,35)) {
        Build.VERSION.SDK_INT=api
        val context=Context()
        PreviewPlaybackService.start(context)
        PreviewPlaybackService.start(context)
        check(context.starts==1) { "Repeated media starts must be coalesced" }
        val service=PreviewPlaybackService()
        service.onStartCommand(Intent(),0,1)
        service.onStartCommand(Intent(),0,2)
        check(service.foreground && !service.selfStopped)
        check(service.power.locks.size==1 && service.power.locks.single().isHeld) { "CPU must remain awake for screen-off playback" }
        check(service.wifi.locks.size==1 && service.wifi.locks.single().isHeld)
        val before=stopped
        service.onTaskRemoved(null)
        check(stopped==before+1 && !service.foreground && service.selfStopped)
        service.onTaskRemoved(null)
        service.onDestroy()
        check(stopped==before+1) { "Task removal must stop sessions exactly once" }
        check(service.power.locks.single().releases==1 && service.wifi.locks.single().releases==1)
        check(!service.power.locks.single().isHeld && !service.wifi.locks.single().isHeld)
        println("PASS API $api start/coalesce/screen-off locks/task-remove/release")
    }
    val context=Context()
    PreviewPlaybackService.start(context)
    PreviewPlaybackService.stop(context) // Last media ended before the queued service start ran.
    val late=PreviewPlaybackService()
    late.onStartCommand(Intent(),0,1)
    check(!late.foreground && late.selfStopped && late.power.locks.isEmpty())
    println("PASS cancelled pending start cannot leave an orphan foreground service")
    context.failStart=true
    val before=stopped
    PreviewPlaybackService.start(context)
    check(stopped==before+1 && NotificationWorkFeedback.errors==1)
    println("PASS foreground start rejection stops media and reports the failure")
    PreviewPlaybackService.start(Context())
    val notification=PreviewPlaybackService()
    notification.onStartCommand(Intent(),0,1)
    notification.onStartCommand(Intent().setAction("com.uzaktanbildirim.mobile.STOP_PREVIEW"),0,2)
    check(!notification.foreground && notification.power.locks.single().releases==1)
    println("PASS notification Stop releases playback and locks")
}
