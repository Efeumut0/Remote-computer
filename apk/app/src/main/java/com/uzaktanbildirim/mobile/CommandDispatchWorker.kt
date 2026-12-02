package com.uzaktanbildirim.mobile

import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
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
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

class CommandDispatchWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    data class Handle(
        val workId: UUID,
        val localId: String,
    )

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(
            FOREGROUND_CHANNEL, "Command dispatch", NotificationManager.IMPORTANCE_LOW,
        ))
        val notification = NotificationCompat.Builder(applicationContext, FOREGROUND_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Uzaktan Bildirim")
            .setContentText("Komut gonderiliyor")
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(FOREGROUND_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(FOREGROUND_NOTIFICATION_ID, notification)
    }

    override suspend fun doWork(): Result = cancellableNetworkWork { cancellation -> dispatchWork(cancellation) }

    private fun dispatchWork(cancellation: NetworkCancellation): Result {
        val store = DeviceStore(applicationContext)
        val api = WorkerApi(applicationContext)
        val localId = inputData.getString(KEY_LOCAL_ID).orEmpty().ifBlank { "cmd-$id" }
        val label = inputData.getString(KEY_LABEL).orEmpty().ifBlank { "Komut" }
        val workerUrl = inputData.getString(KEY_WORKER_URL).orEmpty().ifBlank { store.workerUrl }
        val ownerToken = inputData.getString(KEY_OWNER_TOKEN).orEmpty().ifBlank { store.ownerToken }
        val type = inputData.getString(KEY_TYPE).orEmpty()
        val awaitResult = inputData.getBoolean(KEY_AWAIT_RESULT, false)
        val timeoutMs = inputData.getLong(KEY_TIMEOUT_MS, DEFAULT_TIMEOUT_MS)
        val pollIntervalMs = inputData.getLong(KEY_POLL_INTERVAL_MS, DEFAULT_POLL_INTERVAL_MS)
        val payloadText = store.getDurableCommandPayload(localId).ifBlank {
            inputData.getString(KEY_PAYLOAD).orEmpty().ifBlank { "{}" }
        }
        val payload = runCatching { JSONObject(payloadText) }.getOrNull()
        val expiresAt = inputData.getLong(KEY_EXPIRES_AT, 0)
        val remainingMs = CommandLifetime.remaining(expiresAt, System.currentTimeMillis(), timeoutMs)

        if (remainingMs == 0L || payload == null) {
            store.removeDurableCommandPayload(localId)
            storeCommandFailure(store, localId, label, type,
                if (payload == null) "Komut verisi gecersiz." else "Komutun suresi doldu veya son kullanim zamani eksik.")
            return Result.failure(workDataOf(KEY_LOCAL_ID to localId))
        }

        if (workerUrl.isBlank() || ownerToken.isBlank() || type.isBlank()) {
            store.removeDurableCommandPayload(localId)
            storeCommandFailure(store, localId, label, type, "Worker URL, token veya komut tipi eksik.")
            return Result.failure()
        }

        return runCatching {
            api.withNetworkOperation(remainingMs, cancellation) {
            val pcId = resolvePcId(api, store, workerUrl, ownerToken)
            if (pcId.isBlank()) {
                throw IllegalStateException("PC kimligi henuz cozumlenemedi.")
            }
            val dispatch = api.sendCommand(
                workerUrl = workerUrl,
                ownerToken = ownerToken,
                pcId = pcId,
                type = type,
                payload = payload,
                clientCommandId = localId,
                expiresAt = expiresAt,
            )

            if (awaitResult) {
                val command = api.awaitCommandResult(workerUrl, ownerToken, pcId, dispatch.commandId,
                    remainingMs, pollIntervalMs, cancellation)
                storeCommandResult(store, localId, label, type, command)
            }
            }
        }.fold(
            onSuccess = {
                store.removeDurableCommandPayload(localId)
                Result.success(workDataOf(KEY_LOCAL_ID to localId))
            },
            onFailure = { error ->
                if (error is NetworkCancelled || error is kotlinx.coroutines.CancellationException) {
                    throw kotlinx.coroutines.CancellationException("Command dispatch cancelled", error)
                }
                if ((NetworkRetry.isRetryable(error) || error is NetworkDeadlineExceeded) && runAttemptCount < MAX_RETRY_ATTEMPTS &&
                    System.currentTimeMillis() + 15_000 < expiresAt) {
                    Result.retry()
                } else {
                    store.removeDurableCommandPayload(localId)
                    storeCommandFailure(store, localId, label, type, error.message ?: error.javaClass.simpleName)
                    Result.failure(workDataOf(KEY_LOCAL_ID to localId))
                }
            },
        )
    }

    private fun resolvePcId(api: WorkerApi, store: DeviceStore, workerUrl: String, ownerToken: String): String {
        inputData.getString(KEY_PC_ID).orEmpty().trim().takeIf { it.isNotBlank() }?.let { return it }
        store.pairedPcId.trim().takeIf { it.isNotBlank() }?.let { return it }

        val pcs = api.listPcs(workerUrl, ownerToken)
        if (pcs.length() == 0) {
            return ""
        }

        val pc = pcs.optJSONObject(0) ?: return ""
        val resolvedPcId = pc.optString("id", "")
        if (resolvedPcId.isNotBlank()) {
            store.pairedPcId = resolvedPcId
            store.pairedPcName = pc.optString("name", store.pairedPcName.ifBlank { "PC" })
        }
        return resolvedPcId
    }

    companion object {
        const val KEY_LOCAL_ID = "local_id"
        private const val KEY_WORKER_URL = "worker_url"
        private const val KEY_OWNER_TOKEN = "owner_token"
        private const val KEY_PC_ID = "pc_id"
        private const val KEY_TYPE = "type"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_LABEL = "label"
        private const val KEY_AWAIT_RESULT = "await_result"
        private const val KEY_TIMEOUT_MS = "timeout_ms"
        private const val KEY_POLL_INTERVAL_MS = "poll_interval_ms"
        private const val KEY_EXPIRES_AT = "expires_at"
        // Reserved for networking only; separate from persistent status/action notifications.
        const val FOREGROUND_NOTIFICATION_ID = 138_026
        private const val FOREGROUND_CHANNEL = "command_dispatch_network"
        private const val DEFAULT_TIMEOUT_MS = 20_000L
        private const val DEFAULT_POLL_INTERVAL_MS = 600L
        private const val MAX_RETRY_ATTEMPTS = 4
        private const val MAX_STORED_RESULT_BYTES = 350_000
        private const val MAX_STORED_STRING_CHARS = 8_000

        fun enqueue(
            context: Context,
            workerUrl: String,
            ownerToken: String,
            pcId: String,
            type: String,
            payload: JSONObject,
            label: String = type,
            awaitResult: Boolean = false,
            timeoutMs: Long = DEFAULT_TIMEOUT_MS,
            pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
            expiresAt: Long = System.currentTimeMillis() + CommandLifetime.defaultTtlMs(type),
        ): Handle {
            val localId = "cmd-${UUID.randomUUID()}"
            DeviceStore(context.applicationContext).putDurableCommandPayload(localId, payload.toString())

            val request = OneTimeWorkRequestBuilder<CommandDispatchWorker>()
                .setInputData(
                    workDataOf(
                        KEY_LOCAL_ID to localId,
                        KEY_WORKER_URL to workerUrl,
                        KEY_OWNER_TOKEN to ownerToken,
                        KEY_PC_ID to pcId,
                        KEY_TYPE to type,
                        KEY_LABEL to label,
                        KEY_AWAIT_RESULT to awaitResult,
                        KEY_TIMEOUT_MS to timeoutMs,
                        KEY_POLL_INTERVAL_MS to pollIntervalMs,
                        KEY_EXPIRES_AT to expiresAt,
                    ),
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueue(request)
            return Handle(request.id, localId)
        }

        private fun storeCommandResult(
            store: DeviceStore,
            localId: String,
            label: String,
            type: String,
            command: JSONObject,
        ) {
            store.putDurableCommandResult(
                localId,
                JSONObject()
                    .put("localId", localId)
                    .put("label", label)
                    .put("type", type)
                    .put("completedAt", System.currentTimeMillis())
                    .put("command", sanitizeCommandForStorage(command)),
            )
        }

        private fun storeCommandFailure(
            store: DeviceStore,
            localId: String,
            label: String,
            type: String,
            message: String,
        ) {
            val command = JSONObject()
                .put("type", type)
                .put("status", "failed")
                .put(
                    "result",
                    JSONObject()
                        .put("success", false)
                        .put("error", message)
                        .put("payload", JSONObject()),
                )
            storeCommandResult(store, localId, label, type, command)
        }

        private fun sanitizeCommandForStorage(command: JSONObject): JSONObject {
            val copy = JSONObject(command.toString())
            if (copy.toString().toByteArray(Charsets.UTF_8).size <= MAX_STORED_RESULT_BYTES) {
                return copy
            }

            redactLargeStrings(copy)
            if (copy.toString().toByteArray(Charsets.UTF_8).size <= MAX_STORED_RESULT_BYTES) {
                return copy
            }

            val result = copy.optJSONObject("result") ?: JSONObject()
            result.put("payload", JSONObject().put("omitted", true))
            copy.put("result", result)
            return copy
        }

        private fun redactLargeStrings(json: JSONObject) {
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                when (val value = json.opt(key)) {
                    is String -> {
                        if (value.length > MAX_STORED_STRING_CHARS) {
                            json.put(key, "<omitted:${value.length} chars>")
                        }
                    }
                    is JSONObject -> redactLargeStrings(value)
                }
            }
        }
    }
}
