package com.uzaktanbildirim.mobile

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.os.Bundle
import android.widget.Toast

/** Launched directly by the notification PendingIntent; no notification trampoline. */
class NotificationMacroSelectionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val macros = NotificationMacroStore.load(DeviceStore(applicationContext))
            .mapIndexedNotNull { slot, macro -> macro?.takeIf { it.isUsable }?.let { slot to it } }
        if (macros.isEmpty()) {
            Toast.makeText(this, "Tanimli makro yok.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        AlertDialog.Builder(this).setTitle("Bildirim makrolari")
            .setItems(macros.map { it.second.label }.toTypedArray()) { _, selected ->
                try {
                    NotificationMacroWorker.enqueue(applicationContext, macros[selected].first,
                        intent.getStringExtra(NotificationActionReceiver.EXTRA_PC_ID))
                    val notificationId = intent.getIntExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, -1)
                    if (notificationId >= 0) getSystemService(NotificationManager::class.java).cancel(notificationId)
                    Toast.makeText(this, "${macros[selected].second.label} kuyruga alindi.", Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    NotificationWorkFeedback.error(applicationContext, "Makro kuyruga alinamadi.", error)
                    Toast.makeText(this, "Makro kuyruga alinamadi.", Toast.LENGTH_LONG).show()
                }
                finish()
            }
            .setNegativeButton("Vazgec") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}
