package com.uzaktanbildirim.mobile

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import org.json.JSONObject

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val pcId = intent.getStringExtra(EXTRA_PC_ID)?.takeIf { it.isNotBlank() }

        try {
            val queued = when (action) {
                ACTION_FORCE_SHUTDOWN -> handleForceShutdown(context, pcId)
                ACTION_RUN_MACRO -> handleRunMacro(context, pcId, intent.getIntExtra(EXTRA_SLOT_INDEX, -1))
                else -> return
            }
            if (!queued) return
        } catch (error: Exception) {
            NotificationWorkFeedback.error(context, "Bildirim komutu kuyruga alinamadi.", error)
            Toast.makeText(context, "Komut kuyruga alinamadi.", Toast.LENGTH_LONG).show()
            return
        }

        if (notificationId >= 0) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(notificationId)
        }
    }

    private fun handleForceShutdown(context: Context, pcIdOverride: String?): Boolean {
        val store = DeviceStore(context.applicationContext)
        val workerUrl = store.workerUrl
        val ownerToken = store.ownerToken
        val pcId = pcIdOverride ?: store.pairedPcId
        if (workerUrl.isBlank() || ownerToken.isBlank() || pcId.isBlank()) {
            Toast.makeText(
                context,
                "Zorla kapat gonderilemedi: PC eslestirmesi eksik.",
                Toast.LENGTH_LONG,
            ).show()
            return false
        }

        CommandDispatchWorker.enqueue(
            context = context.applicationContext,
            workerUrl = workerUrl,
            ownerToken = ownerToken,
            pcId = pcId,
            type = "shutdown",
            payload = JSONObject(),
            label = "Bildirimden zorla kapat",
            awaitResult = false,
        )
        Toast.makeText(context, "Zorla kapat komutu kuyruga alindi.", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun handleRunMacro(context: Context, pcIdOverride: String?, slotIndex: Int): Boolean {
        if (slotIndex !in 0 until NotificationMacroStore.SLOT_COUNT) {
            return false
        }

        val store = DeviceStore(context.applicationContext)
        val workerUrl = store.workerUrl
        val ownerToken = store.ownerToken
        val pcId = pcIdOverride ?: store.pairedPcId
        if (workerUrl.isBlank() || ownerToken.isBlank() || pcId.isBlank()) {
            Toast.makeText(
                context,
                "Buton calistirilamadi: PC eslestirmesi eksik.",
                Toast.LENGTH_LONG,
            ).show()
            return false
        }

        val macro = NotificationMacroStore.load(store).getOrNull(slotIndex)
        if (macro == null || !macro.isUsable) {
            Toast.makeText(context, "Bu makro artik tanimli degil.", Toast.LENGTH_LONG).show()
            return false
        }

        NotificationMacroWorker.enqueue(context.applicationContext, slotIndex, pcId)
        Toast.makeText(context, "${macro.label} kuyruga alindi.", Toast.LENGTH_SHORT).show()
        return true
    }

    companion object {
        const val ACTION_FORCE_SHUTDOWN = "com.uzaktanbildirim.mobile.ACTION_FORCE_SHUTDOWN"
        const val ACTION_RUN_MACRO = "com.uzaktanbildirim.mobile.ACTION_RUN_MACRO"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        const val EXTRA_PC_ID = "pc_id"
        const val EXTRA_SLOT_INDEX = "slot_index"
    }
}
