package com.uzaktanbildirim.mobile

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest

/** Immutable enqueue snapshot and synchronous checkpoints, outside WorkManager's 10 KiB Data limit. */
internal class NotificationWorkStore(context: Context) {
    private val preferences = context.getSharedPreferences("notification_work", Context.MODE_PRIVATE)

    fun create(id: String, macro: NotificationMacro, pcId: String, store: DeviceStore) {
        val now = System.currentTimeMillis()
        val editor = preferences.edit()
        preferences.all.forEach { (key, value) ->
            if (key.startsWith("macro-") && value is String) {
                val created = runCatching { JSONObject(value).optLong("createdAt") }.getOrDefault(0)
                if (now - created > RETENTION_MS) editor.remove(key)
            }
        }
        val snapshot = JSONObject().put("macro", macro.toJson()).put("pcId", pcId)
            .put("account", accountKey(store)).put("createdAt", now)
        check(editor.putString("macro-$id", snapshot.toString()).commit()) { "Makro kaydedilemedi." }
    }

    fun read(id: String): JSONObject = JSONObject(
        preferences.getString("macro-$id", null) ?: error("Makro kopyasi bulunamadi; yeniden secin."),
    )

    fun progress(id: String): NotificationMacroProgress {
        val data = read(id)
        return NotificationMacroProgress(data.optInt("nextStep"), data.optLong("readyAt"), data.optBoolean("failed"))
    }

    fun checkpoint(id: String, progress: NotificationMacroProgress) {
        write(id, read(id).put("nextStep", progress.nextStep).put("readyAt", progress.readyAtMs)
            .put("failed", progress.failed).put("attempts", 0))
    }

    fun recordError(id: String): Int {
        val data = read(id)
        val attempts = data.optInt("attempts") + 1
        write(id, data.put("attempts", attempts))
        return attempts
    }

    private fun write(id: String, data: JSONObject) {
        check(preferences.edit().putString("macro-$id", data.toString()).commit()) { "Makro ilerlemesi kaydedilemedi." }
    }

    companion object {
        const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
        private const val RETENTION_MS = 7 * MAX_AGE_MS

        // Refuse to replay an old account's queued commands after sign-in/server changes.
        fun accountKey(store: DeviceStore): String = MessageDigest.getInstance("SHA-256")
            .digest("${store.workerUrl}\n${store.ownerToken}".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
