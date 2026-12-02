package com.uzaktanbildirim.mobile

import android.content.Context
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Serial, acknowledged execution; WorkRequest UUID and original step index are the remote IDs. */
class NotificationMacroWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = NotificationWorkFeedback.foreground(applicationContext, id)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = DeviceStore(applicationContext)
        val durable = NotificationWorkStore(applicationContext)
        val workId = id.toString()
        val workerUrl = store.workerUrl
        val ownerToken = store.ownerToken
        try {
            val snapshot = durable.read(workId)
            require(snapshot.getString("account") == NotificationWorkStore.accountKey(store)) { "Makro hesabi degisti; yeniden secin." }
            require(System.currentTimeMillis() - snapshot.getLong("createdAt") < NotificationWorkStore.MAX_AGE_MS) { "Makronun 24 saatlik suresi doldu." }
            val pcId = snapshot.getString("pcId")
            require(store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank() && pcId.isNotBlank()) { "PC eslestirmesi eksik." }
            val macro = NotificationMacro.fromJson(snapshot.getJSONObject("macro"))
            val steps = macro.steps
            require(macro.isUsable && steps.all { it.commandType.isNotBlank() }) { "Makro adimlari gecersiz." }
            val startedAt = SystemClock.elapsedRealtime()
            val api = WorkerApi(applicationContext)
            NotificationMacroExecution.run(workId, steps.map { it.delayAfterMs },
                load = { durable.progress(workId) }, save = { durable.checkpoint(workId, it) },
                now = { System.currentTimeMillis() },
                wait = { remaining ->
                    // Yield before WorkManager's execution limit, keeping the absolute delay checkpoint.
                    if (SystemClock.elapsedRealtime() - startedAt + remaining > 8 * 60_000L) throw DeferredMacro()
                    delay(remaining)
                },
                await = { index, commandId ->
                    ensureActive()
                    require(snapshot.getString("account") == NotificationWorkStore.accountKey(store)) { "Makro hesabi degisti; yeniden secin." }
                    if (SystemClock.elapsedRealtime() - startedAt > 8 * 60_000L) throw DeferredMacro()
                    val step = steps[index]
                    val command = api.sendCommandAndAwaitResult(
                        workerUrl = workerUrl, ownerToken = ownerToken, pcId = pcId,
                        type = step.commandType, payload = JSONObject(step.payloadJson),
                        timeoutMs = 30_000, pollIntervalMs = 600, clientCommandId = commandId,
                        expiresAt = snapshot.getLong("createdAt") + NotificationWorkStore.MAX_AGE_MS,
                    )
                    ensureActive()
                    command.optString("status") == "completed" && command.optJSONObject("result")?.optBoolean("success", true) != false
                })
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: DeferredMacro) {
            Result.retry()
        } catch (error: Exception) {
            val retryable = error !is NotificationMacroFailed && error !is IllegalArgumentException && error !is org.json.JSONException
            val attempts = if (retryable) runCatching { durable.recordError(workId) }.getOrDefault(4) else 4
            if (retryable && attempts < 4) {
                NotificationWorkFeedback.error(applicationContext, "Makro sonucu alinamadi; ayni komut kimligiyle yeniden denenecek.", error)
                Result.retry()
            } else {
                runCatching { durable.checkpoint(workId, durable.progress(workId).copy(failed = true)) }
                    .onFailure { NotificationWorkFeedback.error(applicationContext, "Makro durumu kaydedilemedi.", it) }
                val message = "Makro durduruldu; sonraki adimlar gonderilmedi."
                NotificationWorkFeedback.error(applicationContext, message, error)
                Result.failure(workDataOf("error" to message))
            }
        }
    }

    private class DeferredMacro : Exception()

    companion object {
        const val KEY_SLOT_INDEX = "slot_index"
        const val KEY_PC_ID = "pc_id"

        fun enqueue(context: Context, slotIndex: Int, pcId: String?): UUID {
            val store = DeviceStore(context.applicationContext)
            val macro = NotificationMacroStore.load(store).getOrNull(slotIndex) ?: error("Makro bulunamadi.")
            val target = pcId?.trim().orEmpty().ifBlank { store.pairedPcId }
            require(target.isNotBlank() && store.workerUrl.isNotBlank() && store.ownerToken.isNotBlank()) { "PC eslestirmesi eksik." }
            require(macro.steps.all { it.commandType.isNotBlank() }) { "Makro adimlari gecersiz." }
            macro.steps.forEach { JSONObject(it.payloadJson) }
            val request = OneTimeWorkRequestBuilder<NotificationMacroWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
            // Persist before enqueue; Worker input never re-reads mutable slot settings.
            NotificationWorkStore(context.applicationContext).create(request.id.toString(), macro, target, store)
            NotificationWorkFeedback.observeEnqueue(context.applicationContext,
                WorkManager.getInstance(context.applicationContext).enqueue(request))
            return request.id
        }
    }
}
