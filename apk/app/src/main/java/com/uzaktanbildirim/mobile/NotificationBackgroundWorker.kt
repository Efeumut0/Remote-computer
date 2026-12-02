package com.uzaktanbildirim.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Bounded network jobs; FCM callbacks/boot receivers never keep a process or dataSync FGS alive. */
class NotificationBackgroundWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = NotificationWorkFeedback.foreground(applicationContext, id)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = DeviceStore(applicationContext)
        val clipboard = inputData.getBoolean("clipboard", false)
        val pcId = inputData.getString("pc_id").orEmpty()
        if (store.workerUrl.isBlank() || store.ownerToken.isBlank()) return@withContext Result.success()
        // A queued event must not cross accounts after the user changes server/owner settings.
        if (inputData.getString("account") != NotificationWorkStore.accountKey(store)) return@withContext Result.success()
        try {
            val api = WorkerApi(applicationContext)
            if (!clipboard) {
                // Boot can precede the first onNewToken callback. Resolve the current token instead of succeeding with no work.
                if (store.fcmToken.isBlank()) {
                    store.fcmToken = com.google.android.gms.tasks.Tasks.await(
                        com.google.firebase.messaging.FirebaseMessaging.getInstance().token, 10, TimeUnit.SECONDS,
                    )
                }
                ensureActive()
                if (inputData.getString("account") != NotificationWorkStore.accountKey(store)) return@withContext Result.success()
                if (store.fcmToken.isNotBlank()) {
                    api.registerToken(store.workerUrl, store.ownerToken, store.deviceName, store.fcmToken)
                }
            } else {
                val eventAt = inputData.getLong("event_at", 0)
                if (!store.getClipboardSyncEnabled(pcId) || eventAt <= store.getLastRemoteClipboardEventAt(pcId)) {
                    return@withContext Result.success()
                }
                val command = api.sendCommandAndAwaitResult(
                    workerUrl = store.workerUrl, ownerToken = store.ownerToken, pcId = pcId,
                    type = "clipboard-get", payload = JSONObject(), timeoutMs = 8_000, pollIntervalMs = 400,
                    clientCommandId = "clipboard-$id",
                )
                check(command.optString("status") == "completed" && command.optJSONObject("result")?.optBoolean("success", true) != false) {
                    "Pano komutu basarisiz."
                }
                ensureActive()
                val payload = command.optJSONObject("result")?.optJSONObject("payload")
                    ?: command.optJSONObject("payload") ?: JSONObject()
                val text = payload.optString("text", "")
                withContext(Dispatchers.Main) clipboardApply@ {
                    ensureActive()
                    if (!store.getClipboardSyncEnabled(pcId) || inputData.getString("account") != NotificationWorkStore.accountKey(store)) {
                        return@clipboardApply
                    }
                    val manager = applicationContext.getSystemService(ClipboardManager::class.java)
                    val current = manager.primaryClip?.getItemAt(0)?.coerceToText(applicationContext)?.toString().orEmpty()
                    // Preserve loop suppression before applying the incoming clipboard event.
                    store.markIncomingClipboardText(pcId, text)
                    if (text != current) manager.setPrimaryClip(ClipData.newPlainText("remote-clipboard", text))
                    store.setLastRemoteClipboardEventAt(pcId, eventAt)
                    store.setClipboardLastReceivedAt(pcId, System.currentTimeMillis())
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (clipboard) store.setClipboardLastErrorAt(pcId, System.currentTimeMillis())
            val message = if (clipboard) "Pano senkronizasyonu tamamlanamadi." else "FCM cihaz kaydi tamamlanamadi."
            NotificationWorkFeedback.error(applicationContext, message, error)
            if (runAttemptCount < 3) Result.retry() else Result.failure(workDataOf("error" to message))
        }
    }

    companion object {
        fun enqueueTokenRegistration(context: Context) {
            enqueue(context, null, 0, false)
        }

        fun enqueueClipboard(context: Context, pcId: String?, changedAt: Long?, expedited: Boolean) {
            val store = DeviceStore(context.applicationContext)
            val target = pcId?.takeIf { it.isNotBlank() } ?: store.pairedPcId.takeIf { it.isNotBlank() }
                ?: store.getEnabledClipboardSyncPcIds().singleOrNull() ?: return
            if (!store.getClipboardSyncEnabled(target)) return
            enqueue(context, target, changedAt ?: System.currentTimeMillis(), expedited)
        }

        private fun enqueue(context: Context, pcId: String?, eventAt: Long, expedited: Boolean) {
            try {
                val store = DeviceStore(context.applicationContext)
                val builder = OneTimeWorkRequestBuilder<NotificationBackgroundWorker>()
                    .setInputData(workDataOf("clipboard" to (pcId != null), "pc_id" to pcId,
                        "event_at" to eventAt, "account" to NotificationWorkStore.accountKey(store)))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                if (expedited) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                val operation = WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    if (pcId == null) "notification-token-registration" else "notification-clipboard-$pcId",
                    if (pcId == null) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,
                    builder.build())
                NotificationWorkFeedback.observeEnqueue(context.applicationContext, operation)
            } catch (error: Exception) {
                NotificationWorkFeedback.error(context, "Bildirim arka plan isi kuyruga alinamadi.", error)
            }
        }
    }
}
